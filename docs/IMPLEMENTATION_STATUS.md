# Status Implementasi dan Validasi

Dokumen ini mencatat status fitur, bukan langkah instalasi. Cara menjalankan server menurut platform ada di [konfigurasi Windows/macOS/Linux](CONFIGURATION.md), [panduan Andronix tanpa Docker](ANDRONIX.md), dan [panduan tunnel ngrok](NGROK.md).

Validasi awal Android dan admin dilakukan pada 3 Desember 2026, diikuti migrasi Go pada 7 Desember 2026. Validasi khusus fitur layar langsung dicatat pada bagian di bawah.

## Diimplementasikan

| Area | Status |
|---|---|
| SDK min API 24, AAR, XML demo, Compose demo | Diimplementasikan |
| Enrollment per instalasi dan token perangkat | Diimplementasikan |
| Enkripsi registrasi dengan Android Keystore | Diimplementasikan |
| Telemetri RAM, storage, baterai, suhu baterai | Diimplementasikan |
| Heartbeat, retry backoff, status online | Diimplementasikan |
| Allowlist tindakan aplikasi | Diimplementasikan di SDK dan backend |
| Layar pemeliharaan terlihat dan timeout | Diimplementasikan |
| Reboot Device Owner dengan API resmi | Diimplementasikan, hanya diiklankan bila didukung |
| Toko, lokasi, perangkat, metrik | Diimplementasikan |
| RBAC ADMIN/OPERATOR/VIEWER | Diimplementasikan di API dan UI |
| Audit operasional | Diimplementasikan |
| PostgreSQL dan inisialisasi skema Go | Diimplementasikan. Skema asli VendGuard 2.0 dapat dipakai kembali. |
| Docker Compose lokal/cloud dan HTTPS Caddy | Konfigurasi diimplementasikan |
| Berbagi layar Android ke dashboard | Sesi MediaProjection dengan persetujuan lokal per sesi dan relay JPEG lewat LAN atau HTTPS |
| Panel Remote kiosk | Bingkai HP dan shortcut Beranda, Kembali, Diagnostik. Demo baru mengaktifkan shortcut pada saat enrollment. |
| Permintaan layar dari web | Demo XML dan Compose memeriksa permintaan saat aktivitas kiosk tampil, lalu membuka dialog MediaProjection sistem secara otomatis. |
| Kontrol scrcpy | Tersedia sebagai overlay Compose opsional untuk satu perangkat yang ADB-nya sudah diotorisasi. Mouse dan keyboard bekerja melalui bingkai dashboard. |

## Stub atau belum diimplementasikan

| Area | Status |
|---|---|
| Integrasi OEM enterprise | Interface tersedia, implementasi vendor belum ada |
| Input tap dan swipe dari sesi layar | Diimplementasikan melalui Accessibility Service yang diaktifkan manual satu kali saat provisioning. Perintah hanya diproses selama sesi layar aktif. |
| Keyboard lintas aplikasi melalui SDK | Belum diimplementasikan. Gunakan integrasi scrcpy yang ADB-nya telah diotorisasi. |
| Push/WebSocket ke Android | Belum; agent memakai polling HTTPS |
| Background resurrection setelah force-stop | Tidak dapat dilakukan SDK biasa |
| Multi-region/HA dan partition tenant | Belum |
| Revocation UI dan rotasi token massal | Belum |

## Validasi yang benar-benar dijalankan

| Pemeriksaan | Hasil |
|---|---|
| Backend `go test` | Lulus untuk unit dan integrasi PostgreSQL |
| Backend `go vet` dan build Linux | Lulus |
| Android `testDebugUnitTest assembleDebug` | Lulus, 2 unit test SDK dan kedua APK debug |
| Publikasi Maven lokal | Lulus, AAR release beserta metadata Maven |
| Admin `pnpm typecheck` | Lulus |
| Admin `pnpm build` | Lulus; build produksi Next.js |
| Sintaks YAML Compose | Lulus parse untuk file utama, lokal, dan cloud |
| Docker Compose runtime | Tidak dijalankan karena Docker tidak tersedia di host validasi |
| Integrasi Go dengan PostgreSQL 17.6 lokal | Lulus pada skema baru dan fixture skema lama. Mencakup login dan token perangkat lama, toko/lokasi, enrollment sekali pakai, heartbeat, RBAC, allowlist, hasil aksi, dan audit. |
| Emulator/perangkat Android | Belum dijalankan |
| Device Owner reboot pada hardware | Belum dijalankan |
| Deployment cloud dan sertifikat publik | Belum dijalankan |

Build lulus tidak membuktikan perilaku hardware, kebijakan vendor, atau jaringan lapangan. Jalankan checklist pilot sebelum penggunaan produksi.

## Pembaruan alur sekali konfigurasi

Pada 9 Desember 2026, kedua APK debug berhasil dibangun setelah perubahan enrollment dan layar. Demo baru menyimpan aktivasi shortcut saat enrollment. SDK menambahkan pemeriksaan permintaan layar setiap sekitar 2 detik selama aktivitas kiosk sedang tampil. Aktivitas persetujuan memeriksa kembali ID sesi, lalu membuka dialog MediaProjection bawaan Android tanpa dialog aplikasi tambahan. Permintaan yang ditolak tidak ditampilkan berulang untuk ID sesi yang sama. Alur baru ini belum diuji pada perangkat fisik. Android membatasi pembukaan aktivitas dari latar belakang, sehingga popup otomatis memerlukan aplikasi kiosk tampil di depan. Untuk kontrol seluruh layar tanpa ketukan di perangkat setelah provisioning, overlay scrcpy tetap memerlukan ADB privat yang sudah diotorisasi, dan pemasangan yang tersedia mencakup satu perangkat per stack.

## Validasi layar langsung

Pada 8 Desember 2026, build produksi Next.js di Docker, build kedua APK debug, dan tes SDK Android berhasil. Backend dan dashboard lokal telah diperbarui. Docker menampilkan ketiga layanan sehat, dan tombol **Minta sesi layar** terlihat pada detail perangkat.

- Tes Go dan PostgreSQL lulus pada skema baru serta skema lama. Tes mencakup hak akses, permintaan, mulai, pengiriman JPEG, penghentian, dan audit sesi.
- Stack Docker uji meneruskan JPEG sintetis melalui proxy Next.js dengan autentikasi dan `Cache-Control: no-store`. Penghentian dari dashboard mengembalikan 204.
- Demo XML pada emulator Android 13 terdaftar dan online. Sesi melewati dialog MediaProjection sistem, mengirim JPEG 17.518 byte melalui backend dan proxy Next.js, lalu dihentikan dari web. Permintaan gambar setelah penghentian ditolak dengan 410.
- Konfigurasi Docker Compose lokal dan cloud lolos `config --quiet`. Akses perangkat fisik dan sertifikat domain cloud belum diuji.

## Validasi navigasi kiosk

Build produksi Next.js, kedua APK debug, tes SDK Android, tes Go dengan PostgreSQL, dan `go vet` lulus. Pada emulator Android 13, demo XML menerima **Diagnostik**, **Kembali**, dan **Beranda** melalui proxy dashboard setelah aktivasi lokal. Pengujian memeriksa status hasil, perubahan tampilan kiosk, serta penolakan aksi sesudah akses dinonaktifkan. Panel dan tombol diverifikasi di browser pada dashboard lokal yang diperbarui. Perangkat fisik dan deployment cloud publik belum diuji untuk fitur ini.

### Polling aksi cepat

Tes Go pada skema baru dan lama memverifikasi autentikasi, kompatibilitas heartbeat, pencabutan, dan pengiriman satu kali melalui antrean bersama. Build dua APK, tes SDK, typecheck, dan build produksi Docker lulus. Pada emulator Android 13, delapan perintah melalui proxy dashboard selesai. Tujuh selesai dalam 0,26–2,64 detik menurut database dan satu aksi **Beranda** membutuhkan 17,13 detik. Interval polling 2 detik bukan jaminan waktu respons. Compose cloud lolos pemeriksaan konfigurasi. Koneksi cloud publik dan unit fisik belum diuji.

## Validasi klik dan geser layar

Pada 9 Desember 2026, kedua APK debug, build Docker backend dan admin, serta TypeScript berhasil. Tes Go pada PostgreSQL QA lulus untuk skema baru dan lama. Tes itu mencakup penolakan Viewer, operator lain, token perangkat yang salah, koordinat di luar layar, pengiriman satu kali, dan penolakan setelah sesi ditutup. Backend dan admin lokal telah diperbarui. Klik dan geser melalui Accessibility Service belum diuji langsung pada unit fisik atau emulator, sehingga hasil pada firmware target masih perlu diverifikasi.

## Preset kualitas dan aliran gambar

Pada 9 Desember 2026, pilihan 420p/720p/1080p dan aliran JPEG berkelanjutan telah diimplementasikan. Build produksi Next.js, build kedua APK debug, tes SDK, dan tes Go dengan PostgreSQL lulus. Tes integrasi Go menerima dua frame berurutan pada satu koneksi `multipart/x-mixed-replace`, memeriksa kualitas 1080p pada permintaan perangkat, dan menolak nilai kualitas di luar daftar. Image admin dan backend Docker lokal diperbarui dan ketiga layanan sehat. APK demo XML baru terpasang pada OPPO CPH1933 (API 30) tanpa menghapus data. FPS nyata, kestabilan 1080p pada perangkat target, serta jalur cloud belum diukur karena sesi MediaProjection memerlukan persetujuan sistem di perangkat saat uji langsung. Aliran ini masih JPEG, bukan codec video H.264.

## Jalur H.264 untuk target 30/60 FPS

Encoder H.264 berbasis `MediaCodec` dan permukaan `MediaProjection`, unggahan biner panjang Android→Go, antrean terbatas Go→web, serta decoder WebCodecs di browser telah ditambahkan. Web memilih H.264 hanya pada browser yang mendukung WebCodecs di HTTPS atau `localhost`; JPEG tetap menjadi cadangan. Target FPS dapat dipilih 30 atau 60, dan indikator H.264 menghitung frame yang didekode browser. Pada 9 Desember 2026, tes Go/PostgreSQL skema baru dan lama lulus untuk paket H.264 sintetis, pilihan 60 FPS, dan kompatibilitas JPEG; kedua APK debug dan typecheck lulus; build Docker admin/backend lulus dan ketiga container sehat. APK demo XML terbaru terpasang di OPPO CPH1933; layanan monitor kembali aktif dan perangkat online. Proxy web meneruskan rute H.264 yang terautentikasi. FPS nyata, latensi, dan beban perangkat selama gerakan layar belum diukur karena sesi MediaProjection memerlukan persetujuan sistem di perangkat. Hasil 60 FPS tidak dijamin pada semua perangkat Android 7–13+.

Untuk uji langsung, buka dashboard di Chrome/Edge melalui `http://127.0.0.1:3000` atau HTTPS, pilih **720p / 30 FPS**, minta sesi layar OPPO, lalu setujui dialog Android. Gerakkan tampilan selama 10–20 detik dan catat label `H264`, FPS aktual, serta latensi klik/geser. Ulangi pada 60 FPS dan 420p/1080p. Bila label masih `JPEG`, encoder perangkat atau WebCodecs browser tidak dipakai; kirim model perangkat, versi browser, dan pesan di panel agar penyebabnya dapat ditelusuri. Layar yang diam dapat menunjukkan FPS rendah karena encoder tidak menerima gambar baru.

## Ketahanan layanan Android di latar belakang

Pada 9 Desember 2026, kedua demo meminta pengecualian optimasi baterai melalui layar resmi Android sekali setelah enrollment, menampilkan status pengecualian, dan menyediakan tombol untuk membuka pengaturan ulang. SDK menjadwalkan `JobScheduler` persisten dengan interval minimum sekitar 15 menit untuk mencoba memulihkan foreground monitor setelah proses dibuang sistem. Penerima boot dan update aplikasi serta `START_STICKY` tetap digunakan. Tes unit SDK dan build debug kedua APK lulus; manifest hasil gabungan memuat permission baterai, boot, dan JobService. Uji pada perangkat fisik belum dijalankan karena perangkat ADB yang sebelumnya tersambung tidak terdeteksi saat pemasangan APK. Pengecualian baterai tetap harus dipilih pada Android; pemulihan dapat ditunda firmware dan tidak dapat menghidupkan aplikasi yang di-force-stop dari Pengaturan.

