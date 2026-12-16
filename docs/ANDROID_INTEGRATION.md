# Integrasi Android VendGuard 2.0

Untuk memulihkan aksi aplikasi setelah reboot, ikuti [setup beranda, uji dua reboot dan pemulihan](REMOTE-SETELAH-BOOT.md). Aplikasi host dapat mengisi `VendGuardAgent.currentView` dengan nilai `KioskView` pada thread utama. Laporkan nama layar saja. Pada awal proses aplikasi, panggil `EnrollmentRecovery.restore` seperti di kedua DemoApplication untuk memulihkan agen ketika kunci tersedia.

## Pemeriksaan provisioning di gudang

Mulai dari root repo dengan `adb.exe` tersedia di PATH. Hubungkan satu perangkat USB yang telah mengotorisasi komputer, lalu jalankan:

```powershell
.\scripts\Provision-VendGuardKiosk.ps1 -PackageName com.vendguard.demo.compose
```

Ganti nama paket dengan paket APK yang dipasang. Skrip memeriksa model, API Android, firmware dan paket aplikasi, lalu mencetak langkah provisioning. Untuk instalasi atau pembaruan, tambahkan `-ApkPath` dengan file APK yang sudah ditandatangani. Skrip memakai Android SDK Build Tools untuk memastikan nama paket dalam APK sama dengan `-PackageName` sebelum pemasangan. Tambahkan `-OpenApp` untuk membuka launcher VendGuard atau `-WhatIf` untuk melihat aksi pemasangan dan pembukaan tanpa melakukannya. Lakukan pengaturan Device Owner melalui alur Android Enterprise yang tersedia pada firmware. Izinkan notifikasi, pengecualian baterai jika diperlukan, dan kendali sentuh melalui Pengaturan Android.

Setelah enrollment, buka **Kesiapan remote layar** pada detail perangkat di web. Status monitor dan izin muncul setelah heartbeat dengan laporan kesiapan diterima. Uji dengan melepas USB, melakukan reboot, dan meminta sesi dari web ketika memakai koneksi internet terpisah. Setelah perangkat siap menerima permintaan, persetujuan MediaProjection untuk sesi baru diberikan pada Android. Uji putus sambung internet dan pastikan operator dapat mengakhiri sesi.

Dalam sesi yang sudah aktif, APK terbaru menerima input lewat satu koneksi SSE HTTPS. Backend tetap menyediakan polling dan long polling sebagai cadangan untuk APK lama atau apabila proxy tidak mendukung SSE. Input tetap terbatas pada tap, geser, dan tombol yang sudah didukung. Aliran berakhir saat sesi dihentikan atau dihapus.

## Platform kerja

SDK dan demo berjalan pada perangkat Android. APK dapat dibangun dari Windows, macOS, atau Linux dengan JDK 17 dan Android SDK 36. Andronix dapat menjalankan backend VendGuard secara native, tetapi bukan jalur yang disarankan untuk build APK; lihat [panduan Andronix](ANDRONIX.md) untuk server dan [konfigurasi](CONFIGURATION.md) untuk host lain.

## Dukungan versi

- Minimum API 24 atau Android 7.0.
- Compile dan target API 36.
- JVM dan toolchain JDK 17.
- API yang tidak tersedia pada versi lama tidak dipanggil tanpa pemeriksaan dukungan.

## Lifecycle

`VendGuardAgent` memakai coroutine pada scope yang diberikan host. Demo XML dan Compose memulihkan agent di `Application.onCreate()`. Setelah enrollment, demo menjalankan `ScreenRequestMonitorService` sebagai foreground service dengan notifikasi tetap. Layanan memeriksa permintaan layar dari server setiap sekitar 2 detik, termasuk ketika halaman demo ditutup dengan tombol Home. Layanan memakai `START_STICKY`. Receiver `BOOT_COMPLETED`/`MY_PACKAGE_REPLACED` memulihkan monitor jika perangkat sudah terdaftar. `JobScheduler` menjadwalkan pemeriksaan pemulihan persisten setiap sekitar 15 menit; Android dapat menundanya sesuai kondisi baterai dan kebijakan sistem. Pekerjaan ini menghidupkan kembali monitor yang terlihat bila Android mengizinkan dan proses aplikasi baru saja dibuang dari RAM. Force-stop dari Pengaturan memerlukan pembukaan aplikasi manual lagi.

Host yang memakai SDK sendiri harus memanggil `ScreenShareConsent.startBackgroundMonitoring(context)` setelah enrollment dari Activity yang terlihat dan memulihkan `VendGuardAgent` saat proses aplikasi dibuat. Pemanggilan ini juga memasang pekerjaan pemulihan. Saat provisioning, panggil `BackgroundReliability.requestOnce(activity)` untuk membuka permintaan pengecualian optimasi baterai Android sekali; tampilkan `BackgroundReliability.isBatteryExempt(context)` dan tombol yang memanggil `openBatterySettings(activity)` agar petugas bisa mengulang bila belum disetujui. Panggil juga `ScreenShareConsent.requestNotificationPermissionOnce(activity)` supaya permintaan di latar belakang terlihat pada Android 13+. Urutkan kedua dialog tersebut, seperti pada demo. Foreground service `specialUse` menyatakan kegunaan pemantauan kiosk di manifest; jika aplikasi didistribusikan lewat Google Play, deklarasi ini perlu ditinjau sesuai kebijakan Play.

### Setup agar koneksi latar belakang lebih tahan

1. Perbarui APK dan buka aplikasinya sekali setelah instalasi. Enrollment lama tetap tersimpan saat memakai tanda tangan APK yang sama.
2. Pada permintaan **optimasi baterai** Android, pilih **Izinkan** agar VendGuard dikecualikan. Bila permintaan tidak muncul, ketuk **Izinkan berjalan di latar belakang** pada demo. Pastikan teks berubah menjadi **sudah dikecualikan** setelah kembali ke aplikasi. Pengecualian ini diberikan oleh sistem saat provisioning, bukan oleh APK secara diam-diam.
3. Pada Android 13+, izinkan notifikasi VendGuard. Periksa notifikasi tetap **VendGuard siap menerima permintaan layar**. Untuk firmware Rockchip/OPPO/Xiaomi yang memiliki pengaturan tambahan, izinkan *autostart* dan aktivitas latar belakang pada menu baterai aplikasi sesuai nama menu di firmware tersebut.
4. Tekan Home lalu tunggu beberapa menit. Pastikan perangkat masih online di dashboard. Setelah reboot, tunggu layanan pulih dan periksa notifikasi tetap. Jangan gunakan **Paksa berhenti** untuk uji pemulihan biasa; tindakan itu sengaja menghentikan pekerjaan aplikasi sampai dibuka lagi.

Tidak ada izin umum yang membuat aplikasi kebal dari penghentian pada semua Android. Kondisi memori rendah, mode hemat daya, kebijakan vendor, penghentian oleh pengguna, atau pembatasan Android 12+ tetap dapat menunda pemulihan. `JobScheduler` bukan pemantau real-time. Jika proses mati saat MediaProjection aktif, sesi layar tersebut berakhir dan sesi baru tetap memerlukan persetujuan Android.

## Penyimpanan identitas

- Installation ID disimpan privat per instalasi.
- Device token dan registrasi dienkripsi AES-GCM.
- Kunci AES dibuat non-exportable di Android Keystore.
- Demo menonaktifkan Android backup agar ciphertext tidak dipulihkan tanpa kunci perangkat.
- Menghapus data aplikasi menghapus identitas; enrollment berikutnya menjadi instalasi baru.

Host produksi juga harus mengecualikan preference VendGuard dari backup bila backup aplikasi tetap diaktifkan.

### Ganti Base URL perangkat yang sudah terdaftar

Gunakan pengaturan ini saat mengganti alamat LAN dengan domain HTTPS atau [URL ngrok](NGROK.md) untuk deployment VendGuard yang sama. Pada demo XML atau Compose, [build APK dengan properti `vendguardBaseUrl`](CONFIGURATION.md#3-hubungkan-android), pasang pembaruannya lalu pilih **Terapkan konfigurasi build → Periksa dan simpan**. Gunakan skema dan host, serta port jika diperlukan. Contohnya `https://nama-anda.ngrok-free.app` atau `http://192.168.1.20:8080` untuk build debug di LAN. Selesaikan sesi berbagi layar aktif sebelum mengganti alamat.

Host yang memakai SDK memanggil `VendGuardEnrollment(context, VendGuardConfig(url)).updateBaseUrl()` dari pengaturan provisioning yang hanya bisa diakses petugas. Gunakan URL yang dikendalikan organisasi karena pemeriksaan registrasi mengirim kredensial perangkat ke alamat itu. SDK mengecek health dan akses perangkat sebelum menyimpan. Setelah berhasil, hentikan agen lama, buat dan mulai agen dari registrasi yang dikembalikan, lalu panggil `ScreenShareConsent.startBackgroundMonitoring(context)` dari Activity yang terlihat. Demo menjalankan langkah tersebut otomatis. ID, token, lokasi, dan daftar aksi perangkat tetap memakai registrasi yang sudah ada.

## XML

Lihat `demo-xml`. Activity membaca konfigurasi server dari build, kode pendaftaran, dan nama mesin, lalu memanggil API SDK. UI, validasi tombol ganda, dan pesan operasional tetap tanggung jawab aplikasi host.

## Compose

Lihat `demo-compose`. API SDK sama; hanya lapisan UI yang berbeda.

## Device Owner

Receiver yang ikut digabung melalui manifest library:

```text
com.vendguard.sdk.device.VendGuardDeviceAdminReceiver
```

Gunakan provisioning Android Enterprise yang didukung ketika perangkat baru atau setelah factory reset. Pilihan umum adalah QR provisioning, zero-touch enrollment, NFC, atau EMM vendor. Package aplikasi host dan checksum APK harus dikunci dalam profil provisioning.

`DeviceOwnerRebooter.isSupported()` memeriksa `isDeviceOwnerApp()`. Demo hanya menambahkan `DEVICE_OWNER_REBOOT` ke allowlist bila pemeriksaan ini berhasil saat enrollment. Reboot dijadwalkan lima detik setelah handler mengembalikan acknowledgement. Hasil pada dashboard menandakan penjadwalan. Untuk memverifikasi reboot benar-benar terjadi, periksa perangkat dan pantau heartbeat setelah perangkat kembali.

## Mode kiosk

VendGuard tidak otomatis mengambil alih role launcher atau mengaktifkan lock task. Host/EMM harus mengonfigurasi:

- aplikasi yang diizinkan dalam lock task;
- launcher/home yang sesuai;
- autostart setelah boot sesuai kebijakan vendor;
- update APK bertanda tangan sama;
- kebijakan jaringan dan sertifikat.

## Navigasi kiosk dari web

Untuk menyediakan **Beranda**, **Kembali**, dan **Diagnostik** tanpa persetujuan layar per sesi, daftarkan handler `KIOSK_HOME`, `KIOSK_BACK`, dan `KIOSK_DIAGNOSTICS` pada `VendGuardAgent`. Implementasikan setiap handler dengan fungsi navigasi aplikasi host. Saat provisioning lokal selesai, panggil `VendGuardEnrollment.setKioskNavigation(context, true)` dan mulai ulang agen dengan registrasi hasil pemanggilan itu. Demo XML dan Compose melakukan langkah ini otomatis sesudah enrollment baru. Untuk mencabutnya, gunakan `false` dan mulai ulang agen kembali. Demo menjalankan handler navigasi saat layar utama atau layar pemeliharaan VendGuard aktif.

## Berbagi layar

Ketika Activity kiosk tampil, `ScreenShareConsent.checkAndPrompt(activity)` membuka dialog MediaProjection setelah operator meminta sesi. Demo tetap memeriksa setiap sekitar 2 detik selama Activity berstatus `RESUMED`. Ketika aplikasi berada di belakang, monitor menerima permintaan tanpa membuka aplikasi terlebih dahulu. Android 7–9 mencoba membuka Activity persetujuan secara langsung; Android 10+ menampilkan notifikasi permintaan yang dapat diketuk untuk membuka dialog sistem, sesuai pembatasan peluncuran Activity dari latar belakang. Aktifkan notifikasi VendGuard saat setup. `ScreenShareConsent.open(activity)` tersedia untuk pemeriksaan manual. Persetujuan MediaProjection diminta untuk tiap sesi baru; izin sesi lama tidak dapat disimpan untuk memulai sesi baru tanpa dialog.

Foreground service bertipe `mediaProjection` menampilkan notifikasi dengan tombol **Hentikan**. SDK memakai satu token untuk satu virtual display dan membuang token setelah selesai. Pengiriman berakhir saat layar dikunci atau dimatikan. Notifikasi aplikasi harus aktif. Di Android 13+, aplikasi yang menargetkan API modern perlu persetujuan izin notifikasi. Android versi baru dapat menawarkan berbagi satu aplikasi.

Layar dikirim sebagai JPEG tanpa audio. Tampilan dapat memiliki bidang kosong atau berubah skala jika orientasi atau ukuran aplikasi berubah. Jika posisi tampilan mengganggu, mulai sesi baru setelah perangkat berada pada orientasi yang diinginkan. Konten dengan `FLAG_SECURE` atau kebijakan perangkat yang melarang tangkapan mengikuti pembatasan Android. Jika mode kiosk memblokir dialog persetujuan, petugas harus menggunakan alur pemeliharaan yang diizinkan oleh EMM atau vendor sebelum meminta sesi.

Dashboard menyediakan preset **420p**, **720p** (default), dan **1080p**, serta target **30/60 FPS** sebelum sesi diminta. Profil membatasi sisi panjang gambar masing-masing hingga 750, 1280, dan 1920 piksel sambil mempertahankan rasio perangkat; gambar tidak diperbesar bila layar fisik lebih kecil. Pilihan terkunci selama sesi agar token MediaProjection tidak dipakai ulang. Pada browser WebCodecs di konteks aman (HTTPS atau `localhost`), APK terbaru menghubungkan permukaan MediaProjection langsung ke encoder H.264 Android. Paket H.264 lewat satu unggahan panjang dan satu unduhan panjang, lalu didekode pada canvas browser. Jika browser tidak mendukung WebCodecs atau encoder perangkat tidak tersedia, sesi memakai JPEG berkelanjutan. FPS H.264 yang tampil dihitung dari frame yang benar-benar didekode browser. Layar diam dapat menghasilkan FPS rendah karena Android tidak perlu mengodekan gambar yang tidak berubah. Target 60 FPS dan 1080p memerlukan kemampuan encoder, CPU/GPU, dan jaringan yang memadai; hasil tidak dijamin pada semua perangkat. Mulai uji dari 720p/30 FPS.

Pengamatan layar memakai MediaProjection. Aksi kiosk tetap memakai allowlist host. Klik dan geser pada sesi layar memakai layanan aksesibilitas yang diaktifkan saat provisioning. [Integrasi scrcpy opsional](SCRCPY_DASHBOARD.md) menyediakan keyboard dan kontrol lengkap setelah ADB diotorisasi. Dengan APK, backend, dan dashboard terbaru, sesi MediaProjection tetap berjalan di Home selama halaman detail perangkat mengirim pemeriksaan status terautentikasi. Sesi ditutup setelah 90 detik tanpa pemeriksaan status, atau ketika dihentikan dari web atau Android, layar dikunci, atau sistem menghentikan MediaProjection.

### Uji permintaan saat aplikasi di belakang

1. Pasang APK baru dan buka aplikasi sekali. Jika sudah terdaftar, pastikan notifikasi **VendGuard siap menerima permintaan layar** muncul. Pada Android 13+, setujui izin notifikasi saat diminta.
2. Tekan Home, biarkan perangkat menyala dan terhubung ke server. Di web, buka perangkat lalu klik **Minta sesi layar**.
3. Android 7–9: Activity persetujuan muncul. Android 10+: ketuk notifikasi **Permintaan berbagi layar VendGuard**. Setujui dialog berbagi layar Android. Setelah itu sesi tetap berjalan saat kembali ke Home dan kontrol web dapat dipakai jika layanan aksesibilitas sudah aktif.
4. Jika tidak ada notifikasi, periksa izin notifikasi dan kategori **Permintaan berbagi layar**, status layanan depan, koneksi server dari perangkat, serta pembatasan baterai/autostart firmware Rockchip. Pengujian harus dilakukan pada perangkat fisik karena firmware vendor dapat berbeda.

## Klik dan geser pada layar langsung

Saat pemasangan awal pada perangkat, buka **Aktifkan kendali sentuh sekali** di demo lalu pilih **Kendali sentuh VendGuard** pada Pengaturan Aksesibilitas Android. Aktifkan layanan itu secara manual. Setelahnya, operator ADMIN atau OPERATOR dapat membuka **Minta sesi layar** di web, menyetujui dialog MediaProjection sistem di perangkat, kemudian klik atau geser gambar di bingkai HP. Perintah dikirim hanya selama sesi layar aktif dan dicatat di audit. Layanan aksesibilitas tidak membaca isi jendela atau teks aplikasi.

Frame web menyesuaikan rasio gambar layar sehingga seluruh gambar tetap terlihat, termasuk saat perangkat diputar. Toolbar di bawah frame menyediakan **Home**, **Back**, **Recent**, **Vol +**, **Vol −**, dan **Lock** saat sesi layar aktif dan layanan aksesibilitas siap. Lock memerlukan Android API 28 atau lebih baru dan mengakhiri sesi ketika layar terkunci. Tombol **Reboot** hanya aktif pada perangkat Device Owner yang mengiklankan aksi reboot. Navigasi **Beranda aplikasi**, **Kembali aplikasi**, dan **Diagnostik** di panel kanan tetap memakai handler host dan dapat digunakan tanpa sesi layar.

APK lama perlu diperbarui ke build terbaru. Pembatasan dari firmware, pengaturan aksesibilitas perangkat, orientasi layar, dan kebijakan kiosk perlu diuji pada unit fisik. Tombol **Hentikan sesi layar** di web atau notifikasi Android menutup jalur input sesi tersebut. Integrasi scrcpy tetap menjadi opsi untuk keyboard dan kontrol lengkap setelah ADB privat diotorisasi.

