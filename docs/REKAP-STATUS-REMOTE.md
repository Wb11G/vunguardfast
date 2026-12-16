# Rekap status remote VendGuard 2.0

16 Desember 2026 · Cabang lokal `codex/fastmart-ui-20261216` · [Target awal](../implementation_plan.md) · [Rencana per fase](RENCANA-REMOTE-PER-FASE.md)

> **Pembaruan setelah implementasi.** Aksi aplikasi melalui web lulus dua reboot emulator Android 13. Lihat [setup dan hasil uji terbaru](REMOTE-SETELAH-BOOT.md). Bagian di bawah merekam kondisi sebelum perubahan untuk perbandingan.

**Kedua tier belum memenuhi target satu kali setup dan kendali penuh dari web setelah mati listrik tanpa petugas.** Untuk uji lokal tanpa Docker, jalur SDK sudah menyediakan permintaan layar dari web, tayangan setelah persetujuan Android, serta sentuhan dan navigasi terbatas.

## 1. Hasil per jenis mesin

| Target pengguna | Tier 1 · Root / custom ROM | Tier 2 · Stock non-root |
|---|---|---|
| Registrasi satu kali di gudang | Ada. Pemasangan dan pengaturan izin masih terpisah. | Sama. Device Owner dan pengaturan layanan masih perlu disiapkan. |
| Kembali online setelah listrik pulih | Ada mekanisme pemulihan agen dan pemantau. Belum terbukti pada mesin fisik. | Sama. Perlu uji pada setiap firmware. |
| Mulai sesi baru dari web tanpa petugas | Belum. Integrasi enterprise masih berupa kerangka. | Belum. Jalur standar menunggu persetujuan Android. |
| Tanpa popup atau dialog hanya berkedip 0,2–0,5 detik | Belum ada jalur OEM yang terbukti tanpa popup. | Tidak ada klik otomatis dialog sistem. Durasi tersebut hanya asumsi rencana awal. |
| Bangunkan layar yang mati dari web | Belum ada pada jalur SDK. | Belum ada pada jalur SDK. |
| Kontrol seluruh Android dengan mouse dan keyboard | Sebagian. Tap, swipe dan enam tombol pada sesi yang aktif. | Sama, selama layanan sentuh diaktifkan dan tersambung. |
| Video 30/60 FPS stabil lewat internet | Pilihan tersedia. FPS aktual belum dibuktikan. | Sama. |

**Cara membaca status.** “Ada” berarti terdapat implementasi di kode. “Sebagian” berarti hanya sebagian alur yang tersedia. “Belum” berarti fitur belum tersedia pada jalur SDK yang ditinjau. “Belum diuji” berarti belum ada bukti untuk kondisi yang diminta.

## 2. Sudah tersedia

| Fase | Fitur | Cakupan dan bukti |
|---|---|---|
| 0 | Setup awal dan pemulihan | [Daftar tanpa toko atau lokasi](SETUP-AWAL-PENYIMPANAN.md), penempatan kemudian, serta [kode pemulihan ADMIN](RECOVERY-DIAGNOSTICS-MACHINE-VIDEO.md) setelah instal ulang. Perlu kode untuk mendaftar ulang. |
| 0 | Data kesiapan dasar | [Go](../backend/devices.go) dan [penyimpanan JSONB](../backend/migrations/004_remote_readiness.sql) memuat API Android, Device Owner, izin sentuh, pengecualian baterai, notifikasi, pemantau dan kunci perangkat. |
| 1 | Bantuan instalasi di gudang | [Skrip PowerShell](../scripts/Provision-VendGuardKiosk.ps1) mendukung simulasi `-WhatIf`, deteksi USB, verifikasi paket, pemasangan atau pembaruan APK dan opsi membuka aplikasi. |
| 2–3 | Reboot terkelola | [Perintah reboot](../android/vendguard-sdk/src/main/java/com/vendguard/sdk/device/DeviceOwnerRebooter.kt) tersedia jika aplikasi menjadi Device Owner. Ini berbeda dari memulai sesi layar setelah boot. |
| 2–3 | Permintaan dan video | [Konsol web](../admin/components/ScreenSession.tsx) dan [layanan Android](../android/vendguard-sdk/src/main/java/com/vendguard/sdk/screen/ScreenShareService.kt) mendukung permintaan, persetujuan sistem, H.264, JPEG cadangan, 420p/720p/1080p, target 30/60 FPS dan penghentian sesi. |
| 4 | Sentuhan dan navigasi | [Layanan kendali](../android/vendguard-sdk/src/main/java/com/vendguard/sdk/screen/ScreenInputService.kt) menangani tap, swipe, Home, Back, Recent, volume naik, volume turun dan kunci jika didukung. |
| 4 | Input dan masa aktif sesi | [Go](../backend/screen.go) mendukung SSE dan polling cadangan. Permintaan menunggu hingga 2 menit. Masa aktif penonton 90 detik diperbarui selama web terus menghubungi server. Tidak ada pemutusan tetap pada menit ke-10 di jalur SDK ini. |

## 3. Baru sebagian

| Poin | Yang sudah berjalan di kode | Yang masih kurang |
|---|---|---|
| Kesiapan di web | [Heartbeat](../android/vendguard-sdk/src/main/java/com/vendguard/sdk/VendGuardAgent.kt) melaporkan kondisi dasar. | Status online, pemantau berhasil menerima permintaan, layanan sentuh terhubung dan gambar aktif belum dibedakan sepenuhnya. |
| Provisioning satu kali | Skrip memasang APK dan menampilkan panduan. | Pendaftaran, pengaturan Device Owner, aksesibilitas, notifikasi dan baterai masih memerlukan langkah manual. |
| Setelah reboot atau pembaruan | [Penerima boot](../android/vendguard-sdk/src/main/java/com/vendguard/sdk/screen/ScreenMonitorBootReceiver.kt) mencoba menjalankan pemantau kembali. | Sesi video lama berakhir. Belum ada bukti bahwa registrasi, koneksi, tayangan baru dan sentuhan berhasil setelah mati daya tanpa USB. |
| Permintaan saat Home atau aplikasi lain | [Pemantau](../android/vendguard-sdk/src/main/java/com/vendguard/sdk/screen/ScreenRequestMonitorService.kt) mencoba membuka permintaan langsung sebelum Android 10. Pada Android 10+ jalur latar belakang menggunakan notifikasi. | Dialog belum otomatis muncul di semua kondisi. Sesi berhenti bila layar mati atau terkunci. |
| Respons kontrol | Input dikirim melalui SSE. | Android masih menunggu setidaknya 150 ms setelah tiap input. Antrean Go dibatasi 16 perintah. Dampaknya pada kendali perlu diukur terpisah dari FPS. |
| Akses cloud | [Caddy](../infra/Caddyfile) menyediakan rute HTTPS untuk perangkat dan web. | Ketahanan koneksi internet, perpindahan jaringan, pemulihan serta sesi panjang pada mesin fisik belum terverifikasi. |

## 4. Belum tersedia atau di luar cakupan jalur standar

- **Fase 0.** Belum ada `captureTier`, `hasRoot` dan label kemampuan tanpa petugas yang tervalidasi per firmware.
- **Fase 2.** Belum ada implementasi [adapter enterprise OEM](../android/vendguard-sdk/src/main/java/com/vendguard/sdk/screen/ScreenShareConsent.kt) untuk memulai sesi baru tanpa interaksi lokal. Status root saja belum membuktikan kemampuan tersebut.
- **Fase 3.** Klik otomatis dialog Android dan pengambilan gambar setelah izin ditolak tidak diterapkan. [Konfigurasi layanan sentuh](../android/vendguard-sdk/src/main/res/xml/vendguard_screen_input.xml) tidak membaca isi jendela. JPEG cadangan tetap memerlukan sesi yang diizinkan.
- **Fase 4.** Belum ada drag kontinu mengikuti kursor, input teks, keyboard virtual VendGuard dan dukungan tombol lengkap lintas aplikasi pada jalur SDK. Pintasan navigasi web hanya menjalankan tombol tertentu.

**Catatan scrcpy.** [Integrasi dashboard scrcpy](SCRCPY_DASHBOARD.md) sudah ada sebagai jalur terpisah. Konfigurasi yang didokumentasikan memerlukan Docker Compose dan koneksi ADB privat yang telah diotorisasi. [Pilot sebelumnya](SCRCPY_BROWSER_PILOT.md) mencatat gambar dan input pada emulator Android 13. Hasil tersebut belum membuktikan akses melalui internet tanpa ADB atau PC di lokasi.

## 5. Yang masih perlu dibuktikan di lapangan

| Urutan | Uji pada satu unit root dan satu non-root | Bukti keberhasilan |
|---|---|---|
| 1 | Setup di gudang, lepas USB, matikan dan nyalakan kembali unit uji. | ID mesin tetap, heartbeat kembali, pemantau berhasil menerima permintaan. Catat waktu dan kebutuhan membuka kunci pertama. |
| 2 | Minta sesi baru dari jaringan berbeda ketika kiosk berada di Home atau aplikasi lain. | Catat gambar pertama, tap pertama dan jumlah tindakan lokal. Hanya nol tindakan lokal dengan tayangan serta kendali berhasil yang memenuhi target tanpa petugas. |
| 3 | Uji 720p/30 dan 720p/60 pada tampilan bergerak, lalu 420p dan 1080p. | Catat FPS aktual di browser, jeda gambar, waktu respons sentuhan, suhu dan kondisi jaringan per profil. |
| 4 | Jalankan sesi lebih dari 10 menit, putuskan jaringan, hentikan sesi dan keluar dari akun. | Periksa pemulihan koneksi, status web yang akurat serta tidak ada input tersisa setelah sesi dihentikan. |

**Batas pemeriksaan.** Rekap ini berdasarkan peninjauan kode dan [hasil audit terdahulu](AUDIT-IMPLEMENTASI-REMOTE.md). Tidak ada build, pengujian mesin fisik atau deployment cloud baru saat membuat rekap.
