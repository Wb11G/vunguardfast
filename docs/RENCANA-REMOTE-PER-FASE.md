# VendGuard 2.0 · Rencana remote per fase

16 Desember 2026 · Draf untuk persetujuan · Web, Go, PostgreSQL, Android XML dan Compose

Acuan utama [implementation_plan.md](../implementation_plan.md) dan kondisi lokal cabang `codex/fastmart-ui-20261216`. Dokumen ini memetakan semua fase. Status **ada** berarti ditemukan di kode. Hasil lapangan perlu bukti terpisah untuk setiap model, versi Android dan firmware. Belum ada perubahan aplikasi atau pengujian baru pada tahap perencanaan ini.

## Keputusan yang paling menentukan

**Uji pertama adalah menyalakan kembali satu mesin root dan satu mesin non-root tanpa USB, lalu meminta sesi baru dari browser melalui internet.** Ukur kapan agen online, kapan permintaan diterima, kapan gambar pertama muncul dan kapan sentuhan pertama berhasil. Catat semua tindakan yang masih harus dilakukan di mesin. Lakukan ini sebelum mengoptimalkan 60 FPS.

Target utama tetap satu kali setup di gudang, tanpa PC di toko, tanpa akses masuk dari internet ke Android. VendGuard mengelola web, server dan aplikasi sendiri. Kemampuan tiap mesin harus terlihat sebelum operator meminta sesi.

| Jalur | Setelah listrik kembali | Kemampuan yang bisa dijanjikan setelah lulus uji |
|---|---|---|
| Aplikasi Fastmart yang kita kelola | Agen dan aplikasi host kembali aktif sesuai kebijakan kiosk | Tanpa petugas untuk tindakan yang disetujui saat setup, misalnya cek status, buka pemeliharaan atau kembali ke beranda Fastmart. Cakupan terbatas pada fungsi aplikasi. |
| Perangkat dengan API enterprise resmi produsen (OEM) | Verifikasi otorisasi, status layar dan kesiapan integrasi, lalu tunggu permintaan operator | Sesi layar baru tanpa petugas hanya untuk model dan firmware yang terbukti mendukungnya. Uji melihat layar, membangunkan layar dan kendali lintas aplikasi secara terpisah. |
| Android standar, termasuk unit root tanpa integrasi resmi | Pulihkan agen dan pemantau permintaan. Sesi layar sebelumnya berakhir. | Permintaan dari web, persetujuan Android untuk sesi baru, lalu tayangan dan kendali sesuai izin. Jika tidak ada petugas, fitur aplikasi yang diizinkan tetap dapat digunakan selama agen terhubung. |

**Kriteria pengadaan.** Jika kendali seluruh Android tanpa petugas wajib untuk setiap unit, hanya kombinasi model dan firmware yang lulus jalur OEM boleh ditandai memenuhi syarat. Minta nomor model papan, versi firmware, dokumentasi API, persyaratan penandatanganan aplikasi dan bukti hak penggunaan dari pemasok Rockchip. Di proyek saat ini [integrasi enterprise](../android/vendguard-sdk/src/main/java/com/vendguard/sdk/screen/ScreenShareConsent.kt) masih berupa antarmuka dengan implementasi kosong. Belum ada bukti dukungan unit tertentu.

[Dokumentasi MediaProjection](https://developer.android.com/media/grow/media-projection#user-consent) mensyaratkan persetujuan setiap sesi. Android 14+ menerapkan batas penggunaan token sekali. Untuk aplikasi yang menargetkan Android 15+ pada sistem terkait, [layanan proyeksi tidak boleh dimulai langsung dari penerima boot](https://developer.android.com/develop/background-work/services/fgs/service-types#media-projection). Kedua demo saat ini menargetkan API 36. Device Owner, aksesibilitas, pengecualian baterai dan status root tidak memberikan persetujuan permanen pada jalur standar.

## Urutan pengerjaan setelah persetujuan

1. **Buktikan kelayakan perangkat.** Ambil data dua unit pilot, periksa dukungan OEM, ukur kondisi awal setelah boot dan identifikasi tahap yang gagal. Jika dukungan OEM belum ada, lanjutkan perbaikan bersama untuk semua unit. Catat target kendali penuh tanpa petugas sebagai belum terpenuhi.
2. **Fase 0 dan 1.** Perbaiki diagnosis, ketahanan registrasi dan setup gudang. Ulangi uji boot hingga kegagalan bisa dijelaskan melalui web.
3. **Fase 2 dan 3.** Uji satu alur lengkap dari permintaan di web sampai gambar dan satu tap pada 720p/30. Kembangkan jalur aplikasi Fastmart secara terpisah agar tugas rutin tidak bergantung pada sesi video.
4. **Fase 4.** Perbaiki respons input, lalu ukur 30 dan 60 FPS melalui HTTPS. Uji pengoperasian lama, pemutusan sesi dan gangguan jaringan.
5. **Rilis terbatas.** Catat hasil per firmware, mulai dari satu mesin uji per kelompok, lalu satu lokasi pilot sebelum memperluas pemasangan.

## Pemetaan ke dokumen asli

### Fase 0 · Pemulihan dan kesiapan

| Poin | Kondisi sekarang | Pekerjaan dan bukti selesai |
|---|---|---|
| 0.1 Kode pemulihan | **Ada** di [proxy Next.js](../admin/app/api/backend/%5B...path%5D/route.ts) dan [detail mesin](../admin/app/devices/%5Bid%5D/page.tsx). | Uji ADMIN pada perangkat offline setelah instal ulang. Kode hanya berlaku sekali, token lama ditolak, ID, riwayat dan lokasi tetap. Uji juga OPERATOR dan VIEWER ditolak. |
| 0.2 Data kemampuan | **Sebagian.** [Migrasi 004](../backend/migrations/004_remote_readiness.sql) dan [Go](../backend/devices.go) sudah menyimpan JSONB. | Pertahankan `deviceOwner` dan `touchEnabled` sebagai padanan `isDeviceOwner` dan `accessibilityEnabled`. Pertahankan `apiLevel`, `batteryExempt`, `notificationsEnabled`, `monitorRunning` dan `deviceLocked`. Tambahkan `captureTier` dan `hasRoot` opsional. Status root dari inventaris resmi bisa tidak diketahui. Jangan meminta akses istimewa setiap heartbeat. |
| 0.3 Pemeriksaan aktual | **Sebagian.** [Agen Android](../android/vendguard-sdk/src/main/java/com/vendguard/sdk/VendGuardAgent.kt) menunggu negosiasi heartbeat. Pemantau bisa aktif ketika koneksi gagal. | Bedakan izin sentuh dari layanan terhubung, catat waktu permintaan terakhir yang berhasil diperiksa, kondisi layar dan kanal notifikasi permintaan serta sesi. Data kosong atau kedaluwarsa tampil sebagai “Belum diketahui” dengan waktu pembaruan terakhir. |
| 0.4 Detail dan daftar mesin | **Sebagian.** Belum ada klasifikasi jalur yang terverifikasi. | Tampilkan empat hal terpisah, yaitu koneksi, penerimaan permintaan, tayangan dan kendali. Tampilkan alasan serta tindakan berikutnya. Label “Tanpa petugas” perlu hasil uji firmware dan otorisasi aktif. |

Gunakan versi kemampuan baru yang dinegosiasikan antara server dan SDK agar klien lama tetap berfungsi. Uji server baru dengan APK lama dan sebaliknya. Pertahankan migrasi 004 dan [005](../backend/migrations/005_unassigned_devices.sql). Gunakan migrasi tambahan hanya jika JSONB yang tersedia tidak mencukupi.

### Fase 1 · Satu kali persiapan di gudang

[Skrip provisioning](../scripts/Provision-VendGuardKiosk.ps1) sudah mendukung `-WhatIf`, identifikasi perangkat USB, verifikasi paket, pemasangan atau pembaruan APK dan opsi membuka aplikasi.

| Poin | Rencana |
|---|---|
| 1.1 Identifikasi | Pertahankan simulasi tanpa perubahan. Tolak target ambigu atau paket salah. Catat model, API, firmware, versi APK dan lingkungan server yang dipilih saat build. |
| 1.2 Profil perangkat | Catat bukti pengelolaan dan kemampuan resmi. Bila status root belum diketahui, simpan “—”. Pemilihan jalur mengikuti kemampuan yang teruji. |
| 1.3 Device Owner | Periksa pemilik yang sudah ada dan kelayakan provisioning terkelola. Beri petunjuk jika proses resmi belum selesai. Jangan mereset mesin atau menghapus akun secara otomatis. |
| 1.4 Kendali | Teknisi mengaktifkan layanan sentuh secara manual satu kali bila diperlukan. Verifikasi layanan terhubung dan satu tap berhasil pada sesi uji yang disetujui. |
| 1.5 Izin dan daya | Periksa notifikasi Android 13+, kanal permintaan, kebijakan baterai dan autostart vendor. Gunakan pengaturan resmi. Hindari pemberian izin overlay atau rekam layar secara massal. |
| 1.6 Serah terima | Daftarkan unit dengan kode sekali pakai meski toko dan lokasi masih kosong. Jalankan ulang tanpa membuat perangkat ganda. Cetak ringkasan lulus, perlu tindakan atau tidak didukung tanpa token. Lepas USB dan uji setelah mati daya. |

Pertahankan [alur setup awal dan kesehatan penyimpanan](SETUP-AWAL-PENYIMPANAN.md). Saat lokasi ditambahkan kemudian, ID, kredensial dan riwayat harus tetap. URL server tetap berasal dari `vendguardBaseUrl` pada kedua demo.

### Fase 2 · Sesi tanpa petugas pada perangkat yang mendukung

| Poin | Kondisi dan keputusan |
|---|---|
| 2.1 Layar dan kendali penuh | **Bersyarat.** Ganti usulan daemon istimewa dengan adapter enterprise yang diotorisasi, indikator sesi terlihat, pencatatan operator dan tombol berhenti. Uji hak melihat dan mengendalikan secara terpisah. Jika dukungan vendor hanya melihat layar, matikan kontrol. |
| 2.2 Video | **Sebagian.** Gunakan kembali [relay Android](../android/vendguard-sdk/src/main/java/com/vendguard/sdk/screen/ScreenRelayClient.kt), H.264 Annex-B dan rute `/api/v1/device/screen/{session}/h264`. Uji 420p, 720p, 1080p pada 30 dan 60 FPS. Adapter wajib menghasilkan format yang cocok atau menyatakan profil tidak didukung. |
| 2.3 Layar redup, mati atau terkunci | **Belum terbukti.** Bangunkan hanya melalui fungsi resmi yang didukung dan diizinkan. Pertahankan kunci perangkat. Tampilkan “Layar terkunci” jika sesi tidak bisa dimulai. |
| 2.4 Permintaan saat aplikasi di latar belakang | **Bersyarat.** Pastikan operator berwenang, perangkat terdaftar, kebijakan masih berlaku dan sesi terlihat. Jika adapter menolak, tampilkan alasannya. Jangan memulai sesi alternatif secara diam-diam. |
| 2.5 Boot, pembaruan dan jaringan kembali | **Sebagian.** [Penerima boot](../android/vendguard-sdk/src/main/java/com/vendguard/sdk/screen/ScreenMonitorBootReceiver.kt) dan [pemulihan pemantau](../android/vendguard-sdk/src/main/java/com/vendguard/sdk/screen/BackgroundReliability.kt) sudah ada. Uji proses dihentikan OS, internet terlambat, pembaruan APK, serta permintaan kedaluwarsa. Jangan memutar ulang input lama. |

**Risiko kehilangan registrasi.** [Penyimpanan terenkripsi](../android/vendguard-sdk/src/main/java/com/vendguard/sdk/internal/SecureRegistrationStore.kt) saat ini menghapus data saat pembacaan gagal. Bedakan kunci sementara belum tersedia setelah boot dari data rusak permanen. Untuk gangguan sementara, tunda pembacaan, pertahankan data terenkripsi dan uji ulang. Untuk kegagalan permanen, gunakan pemulihan oleh ADMIN. Uji tanpa membuka akses ketika verifikasi gagal.

### Fase 3 · Android standar dan operasi tanpa video

| Poin | Kondisi dan keputusan |
|---|---|
| 3.1 Permintaan saat Home atau di aplikasi lain | **Sebagian.** [Pemantau](../android/vendguard-sdk/src/main/java/com/vendguard/sdk/screen/ScreenRequestMonitorService.kt) sudah memakai notifikasi. Uji pembukaan layar permintaan saat diizinkan oleh [aturan aktivitas latar belakang](https://developer.android.com/guide/components/activities/secure-bal). Bila tidak diizinkan, gunakan notifikasi dan laporkan jika kanal diblokir. |
| 3.2 Persetujuan otomatis | **Tidak dimasukkan.** Jangan klik otomatis dialog sistem, memilih cakupan layar atas nama pengguna atau menganggap dialog singkat sebagai bukti keberhasilan. Tampilkan “Menunggu persetujuan Android”, “Ditolak” atau “Kedaluwarsa”. Uji bahasa Indonesia dan Inggris serta pilihan cakupan berbagi pada Android 14+. |
| 3.3 Keyboard | **Belum ada.** Mulai dari kolom biasa di aplikasi Fastmart saat sesi kendali aktif dan diizinkan. Evaluasi keyboard tambahan yang dipilih secara sadar hanya jika diperlukan. Blokir input pada PIN, kata sandi, OTP dan bidang yang keamanannya tidak dapat dipastikan. Isi ketikan tidak masuk log. |
| 3.4 Cadangan Android 11+ | **Target tayangan darurat 2–3 FPS belum terpenuhi.** Setelah izin ditolak atau dicabut, hentikan gambar dan input layar. Tawarkan telemetri serta aksi host. Cadangan JPEG hanya berlaku selama sesi yang diizinkan ketika H.264 tidak tersedia. |

**Jalur aplikasi Fastmart.** Usulan untuk pekerjaan rutin tanpa petugas di unit standar. Gunakan aksi yang diizinkan saat pendaftaran, respons berhasil atau gagal dari host dan riwayat audit. Untuk suhu dan pintu, gunakan [callback TCN yang sudah digunakan Fastmart Box](RECOVERY-DIAGNOSTICS-MACHINE-VIDEO.md). Hindari membuka koneksi kedua ke pengendali mesin. Jika aplikasi host tidak terhubung, tampilkan waktu data terakhir. Jalur ini tidak dihitung sebagai keberhasilan remote lintas aplikasi.

### Fase 4 · Respons sentuh, keyboard dan video

1. **Ukur jalur yang sudah ada.** [Go](../backend/screen.go) menyediakan [rute](../backend/http.go) `/input/stream` melalui SSE dengan sinyal koneksi tiap 4 detik serta `/input` untuk klien lama. Android membuka koneksi keluar dan menerima perintah melalui respons SSE. Browser mengirim input melalui Next.js. Pertahankan arsitektur ini selama hasil pengukuran memadai.
2. **Pisahkan waktu tunggu.** [Layanan Android](../android/vendguard-sdk/src/main/java/com/vendguard/sdk/screen/ScreenShareService.kt) menunggu minimal 150 ms setelah setiap input. Go membatasi antrean 16 dan mencatat audit per input. Ukur waktu browser, antrean, penerapan gestur dan hasil di layar. Uji pemulihan SSE setelah gangguan tanpa mengirim perintah dua kali.
3. **Perluas kontrak bertahap.** Pertahankan `tap`, `swipe`, `key`. Negosiasikan dukungan `touch` dengan fase tekan, gerak, lepas dan batal, `text` serta `keycode` terbatas. Gabungkan gerakan berlebih, jaga urutan dan akhiri sentuhan jika koneksi putus. Audit satu gestur utuh. Perangkat lama tetap memakai tap dan swipe.
4. **Perbaiki web.** Pada [konsol](../admin/components/ScreenSession.tsx) dan [pemutar video](../admin/components/H264Player.tsx), dukung drag, pembatalan, rotasi serta pemetaan koordinat sesuai bagian video yang tampak. Keyboard aktif hanya ketika bingkai fokus. Hindari benturan pintasan angka dengan kolom teks. Tampilkan mode sesi, FPS aktual, kendala dan tombol berhenti. Pertahankan navigasi di luar video.
5. **Buktikan jalur cloud.** Periksa [Caddy](../infra/Caddyfile), Next.js dan Go melalui HTTPS dengan jaringan operator berbeda dari mesin. Uji buffering, koneksi lama, jaringan lambat, browser tanpa dekoder H.264 dan server yang dimulai ulang. Pilot gunakan satu instans Go karena sesi berada di memori. Scrcpy privat tetap terpisah dari uji cloud tanpa PC, LAN, VPN atau ADB publik.
6. **Kendalikan sesi.** Pertahankan ADMIN dan OPERATOR sesuai hak yang ada, satu pemilik sesi dan penolakan VIEWER. Saat operator aktif, uji lebih dari 10 menit. Bedakan batas menunggu permintaan 2 menit dari masa aktif penonton 90 detik yang diperbarui. Saat logout, akses dicabut atau sesi dihentikan, putuskan kendali. Jika browser hilang, hentikan saat masa aktif habis.

## Uji penerimaan

### Pengujian otomatis yang direncanakan

| Lokasi | Perintah | Bukti yang disimpan |
|---|---|---|
| `backend/` | `go test ./...` dan `go vet ./...` | Isi `VENDGUARD_TEST_DATABASE_URL` dengan PostgreSQL khusus pengujian. Pastikan tes integrasi benar-benar berjalan. Uji skema baru dan lama, RBAC, kode sekali pakai, heartbeat lama, antrean, penghentian dan duplikasi input. |
| `android/` | `.\gradlew.bat testDebugUnitTest assembleDebug` | Hasil tes SDK dan kedua APK. Tambah tes kondisi monitor, gangguan kunci, perubahan kapabilitas dan penghentian input. |
| `admin/` | `pnpm exec tsc --noEmit --incremental false` dan `pnpm build` | Hasil build disertai uji interaksi browser untuk fokus, drag, rotasi, status lama, izin dan kehilangan koneksi. |
| `scripts/` | Simulasi `-WhatIf`, lalu unit khusus uji | Tidak berubah saat simulasi, target salah ditolak, eksekusi ulang tidak menggandakan data. |

### Uji fisik dan cloud

Mulai lokal tanpa Docker dengan PostgreSQL uji, Go dan Next.js. Gunakan alamat API yang dapat dijangkau mesin saat build. Uji akhir memakai domain HTTPS stabil pada jaringan yang berbeda. Pisahkan data uji dari produksi.

| Uji | Cara menentukan hasil |
|---|---|
| A. Setup dan listrik | Mulai dari satu root dan satu non-root. Lakukan tiga siklus mati daya pada unit uji tanpa transaksi aktif, lalu hidupkan tanpa USB. Pastikan ID tetap, catat jika mesin memerlukan buka kunci pertama, ukur waktu sampai online dan siap menerima permintaan. |
| B. Sesi baru | Dari cloud, klik **Minta sesi layar** setelah setiap siklus. Catat jumlah interaksi lokal. Klaim tanpa petugas hanya lulus jika tidak ada interaksi lokal, gambar baru terlihat dan aksi berhasil. Pada jalur standar, persetujuan yang berfungsi hanya meluluskan uji dengan petugas. |
| C. Situasi lapangan | Ulangi saat aplikasi di depan, Home, aplikasi lain, layar redup, mati, terkunci, setelah pembaruan dan setelah jaringan terputus. Uji notifikasi global aktif dengan kanal permintaan diblokir. Pastikan web menjelaskan kegagalan. |
| D. Kendali | Uji tap di sudut dan tengah, geser, tahan, drag, teks biasa, Home, Back, Recent, volume dan kunci sesuai dukungan. Uji layar potret serta lanskap. Periksa sesi kedua, operator lain, izin ditolak, berhenti dan logout. |
| E. Performa | Gunakan konten bergerak yang sama selama 15 menit per profil. Catat FPS yang tampil di browser, jeda panjang, latensi kontrol, bitrate, suhu dan perubahan kualitas. Ulangi sesi 60 menit serta uji diam semalam sebelum pilot toko. |
| F. Cakupan | Perluas ke Android 7–9, 10–12, 13, 14 dan 15+ sesuai armada. Catat model, firmware dan versi APK per hasil. Uji ulang saat firmware atau versi aplikasi berubah. |

**Ambang usulan untuk disetujui.** Mulai dari 720p/30. Target minimal 27 FPS pada 95% interval satu detik selama konten bergerak. Untuk label 60 FPS, gunakan minimal 54 FPS dengan metode sama. Target awal latensi dari sentuhan hingga perubahan terlihat adalah maksimal 300 ms pada persentil ke-95 di jaringan uji yang dicatat. Laporkan 420p dan 1080p terpisah. Angka ini merupakan sasaran pengujian, belum hasil terukur.

**Format bukti per mesin**

| Model dan firmware | Android dan APK | Mode | Boot berhasil | Interaksi lokal | Detik ke gambar pertama | FPS aktual | Latensi p95 | Hasil dan kendala |
|---|---|---|---|---|---|---|---|---|
| Unit root | — | Belum ditentukan | — | — | — | — | — | Belum diuji |
| Unit non-root | — | Belum ditentukan | — | — | — | — | — | Belum diuji |

## Persetujuan dan pemulihan

- Setujui dulu cakupan pilot dua unit dan kriteria lulus. Pisahkan hasil “aplikasi saja”, “layar dengan petugas”, “lihat saja” dan “kendali penuh tanpa petugas”.
- Aktifkan kemampuan baru per kelompok perangkat. Jika ada regresi, matikan fitur baru, pertahankan jalur lama dan pulihkan versi layanan sebelumnya yang kompatibel. Jaga data registrasi, inventaris, riwayat, audit dan izin yang sudah ada.
- Hentikan perluasan jika registrasi hilang saat boot, input salah sasaran, kendali masih aktif setelah sesi berakhir, atau hasil pada firmware yang sama tidak konsisten.

Catatan [audit sebelumnya](AUDIT-IMPLEMENTASI-REMOTE.md) menjadi bahan pembanding. Semua pemeriksaan lapangan dalam dokumen ini masih menunggu pelaksanaan.
