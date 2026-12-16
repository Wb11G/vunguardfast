# VendGuard 2.0 · Audit antarmuka Fastmart

16 Desember 2026 · Cabang `codex/fastmart-ui-20261216` · Basis `b782312` beserta perubahan lokal yang sudah ada.

**Hasil** — Web produksi berhasil dibangun. Aplikasi Compose dan XML berhasil dibangun serta dijalankan pada emulator Android 13. Jalur pendaftaran Compose dan pemakaian ulang registrasi lulus dengan server simulasi. Kesiapan perangkat fisik dan streaming langsung masih perlu pengujian tersendiri.

[Buka galeri perbandingan](bukti-ui-fastmart/galeri.html) · [Konfigurasi Android](CONFIGURATION.md#3-hubungkan-android) · [Audit kemampuan remote](AUDIT-IMPLEMENTASI-REMOTE.md)

## Perbandingan

Arsip kiri berasal dari pilot sebelumnya. Data, tema, perangkat dan resolusi berbeda. Perbandingan ini menunjukkan perubahan struktur layar dan tidak digunakan untuk mengukur kesetaraan piksel.

| Layar | Arsip pilot | Implementasi Fastmart |
|---|---|---|
| Armada | ![Armada sebelumnya](bukti-ui-fastmart/arsip-armada.png) | ![Armada setelah perubahan](bukti-ui-fastmart/armada.png) |
| Status Android | ![Tampilan Redmi pada pilot lama](bukti-ui-fastmart/arsip-status.png) | ![Status aplikasi di emulator](bukti-ui-fastmart/android-status.png) |

## Perubahan dan temuan yang ditangani

| Area | Hasil audit dan perbaikan | Acuan |
|---|---|---|
| Navigasi | Bilah samping dengan teks dan ikon beralih ke menu pada lebar ≤800 px. Ruang kosong berlebih di bawah header pada 390 dan 768 px sudah diperbaiki serta diperiksa ulang. | [Navigasi](../admin/components/AdminShell.tsx), [gaya](../admin/app/fastmart.css) |
| Armada | Filter Semua, Online dan Offline menyertakan jumlah. Pencarian mencakup nama, toko dan lokasi. Ringkasan suhu dan ruang kosong tetap tersedia. Pada layar kecil buka detail untuk melihat seluruh metrik. | [Armada](../admin/app/page.tsx), [tablet](bukti-ui-fastmart/tablet.png), [ponsel](bukti-ui-fastmart/armada-mobile.png) |
| Detail | Ringkasan memisahkan kesiapan remote dan kondisi Android. Status monitor dan izin notifikasi dilaporkan terpisah. Tab Telemetri menampilkan eMMC, sensor dan keterangan ketersediaan kamera. | [Detail](../admin/app/devices/%5Bid%5D/page.tsx), [ringkasan](bukti-ui-fastmart/ringkasan.png), [telemetri](bukti-ui-fastmart/telemetri.png) |
| Remote layar | Konsol gelap, kontrol di luar gambar, pengaturan kualitas dan FPS, aksi terakhir serta penanda sesi terbuka saat berpindah tab. Pindah tab tetap mempertahankan komponen sesi. Untuk menutupnya gunakan Hentikan sesi layar. | [Komponen](../admin/components/ScreenSession.tsx), [desktop](bukti-ui-fastmart/remote.png), [ponsel](bukti-ui-fastmart/remote-mobile.png) |
| Formulir dan audit | Nama kolom tetap terlihat setelah diisi. Jejak audit pada ponsel menampilkan setiap peristiwa sebagai pasangan label dan nilai. | [Masuk](bukti-ui-fastmart/login.png), [inventaris](bukti-ui-fastmart/inventory.png), [akun](bukti-ui-fastmart/users.png), [audit ponsel](bukti-ui-fastmart/audit-mobile.png) |
| Android Compose | Setup menjadi tampilan awal unit baru. Status menunjukkan nama registrasi, koneksi agen dan metrik lokal saat layar aktif. Lokasi dan waktu heartbeat tidak dibuat-buat. Tombol eMMC terhubung ke fungsi yang ada. Perubahan tema sempat membuka kembali diagnostik. Sesudah perbaikan tab Dukungan bertahan. | [Compose](../android/demo-compose/src/main/java/com/vendguard/demo/compose/DesignPilot.kt), [Setup](bukti-ui-fastmart/android-setup.png), [diagnostik](bukti-ui-fastmart/android-diagnostik.png), [dukungan](bukti-ui-fastmart/android-dukungan.png), [gelap](bukti-ui-fastmart/android-dark.png) |
| Android XML | Satu halaman gulir dengan registrasi dan dukungan. URL disuplai saat build. Tombol pendaftaran mencegah ketukan berulang saat pengiriman. Tema XML tetap terang. | [Layout](../android/demo-xml/src/main/res/layout/activity_main.xml), [tangkapan layar](bukti-ui-fastmart/android-xml.png) |

## Pengujian yang dilakukan

- Web dari folder `admin` lulus `pnpm exec tsc --noEmit --incremental false` dan `pnpm build`. Chrome menjalankan build produksi pada localhost dengan respons API simulasi untuk data uji. Tidak ada akun produksi yang digunakan.
- [Hasil uji web](bukti-ui-fastmart/web-validation.json) mencatat uji pencarian lokasi, filter offline, menu ponsel, pemilihan 1080p dan 60 FPS, permintaan sesi, perpindahan tab saat menunggu persetujuan, penghentian sesi, dan tampilan Viewer. Tidak ada luapan horizontal halaman armada pada 11 lebar uji 320–1366 px. Pemeriksaan otomatis tidak menemukan input atau select tanpa label pada halaman yang ditangkap.
- Gradle 9.1.0 menjalankan `:vendguard-sdk:testDebugUnitTest --rerun :demo-compose:assembleDebug :demo-xml:assembleDebug` secara offline. Tiga tes kebijakan dan verifikasi URL lulus, tanpa tes terlewat. Pengujian UI terpisah dari tiga tes SDK ini.
- [Hasil uji Android](bukti-ui-fastmart/android-validation.json) menggunakan emulator API 33 terisolasi dan API simulasi pada komputer lokal. Pengujian awal memakai APK dengan URL uji. Pengujian pembaruan memasang APK standar di atas registrasi tersebut dan menerima dua heartbeat tanpa pendaftaran ulang. Dukungan tetap tampil setelah mode gelap diaktifkan. XML diuji sampai layar pendaftaran. System UI emulator sempat berhenti merespons pada percobaan awal dan pengujian diulang setelah pemulihan.
- Pemeriksaan warna utama `#101579` pada putih memberi rasio sekitar 14,9:1. Keadaan koneksi memiliki teks. Uji pembaca layar penuh, font ekstrem, dan performa pada perangkat kelas rendah masih diperlukan.

## Batas validasi dan tindakan sebelum rilis

1. **Konfirmasi alamat server.** Kedua APK standar memakai alamat ngrok lama dari proyek bila `vendguardBaseUrl` tidak diberikan. Kepemilikan dan keterjangkauan alamat itu belum diverifikasi. Gunakan URL HTTPS yang dikelola organisasi sebelum distribusi. Konfigurasi yang disematkan di APK tetap bisa dibaca. Hindari rahasia di URL.
2. **Uji perangkat sasaran.** Belum ada pengujian HP fisik, Rockchip, Android 7–12 atau 14+, ketahanan setelah mati listrik, hasil eMMC hardware, maupun seluruh alur XML. Tanda garis pada eMMC berarti belum ada nilai terbaca. Kamera internal belum terhubung dan sensor membutuhkan data dari aplikasi host.
3. **Uji integrasi di lingkungan pengujian.** Status lokal, respons simulasi dan target FPS tidak membuktikan sesi video, input sentuh, kinerja jaringan, atau izin backend yang sebenarnya. Lakukan uji terpisah dengan perangkat yang disetujui, termasuk dialog Android, penghentian sesi, latensi dan rotasi layar. Alur persetujuan tetap berlaku.
4. **Distribusi.** Build APK adalah debug. Stack Docker aktif dan deployment cloud tidak diperbarui dalam pekerjaan ini. Untuk stack lokal standar lihat [konfigurasi](CONFIGURATION.md). Gunakan nama project dan file override Compose yang sedang dipakai saat membangun ulang layanan admin.

## Lingkup dan pemulihan

Perubahan ini terbatas pada UI admin, kedua demo Android, konfigurasi build demo dan dokumentasi. Tidak ada perubahan baru pada backend, kontrak API, SDK, database, atau alur pemberian izin. Perubahan lokal yang mendahului pekerjaan ini tetap ada. Cabang kerja belum di-commit. Salinan awal dan patch selisih UI disimpan di ruang kerja lokal, terpisah dari repositori. Pemeriksaan balik patch dengan `git apply --reverse --check` berhasil tanpa menerapkan pembatalan. Jika ada perubahan berikutnya, periksa ulang patch sebelum pemulihan.
