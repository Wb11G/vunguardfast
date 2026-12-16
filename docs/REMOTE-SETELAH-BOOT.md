# Remote setelah listrik menyala · Panduan setup dan hasil uji

16 Desember 2026 · VendGuard 2.0 · Go, Next.js, PostgreSQL, Android XML dan Compose

## Yang dapat digunakan sekarang

**Aksi tanpa video** tersedia di **Armada → pilih mesin → Remote layar**. Agen menerima perintah yang disetujui saat pendaftaran tanpa meminta persetujuan video. Untuk demo VendGuard yang menjadi beranda Android, operator bisa memeriksa status, membuka diagnostik, kembali ke beranda serta membuka dan menutup pemeliharaan setelah Android siap. Web menampilkan hasil terakhir dari aplikasi. Tampilan terakhir dapat tertinggal satu heartbeat dari konfirmasi perintah.

**Layar penuh** menggunakan [persetujuan MediaProjection](https://developer.android.com/media/grow/media-projection#user-consent) untuk setiap sesi baru. Saat izin ditolak, APK mencoba menutup permintaan di server. Jika jaringan terputus, permintaan akan kedaluwarsa. Videonya tidak dilanjutkan setelah reboot.

| Profil | Sesudah boot | Batas saat ini |
|---|---|---|
| Tier 1 · Root atau ROM kustom | Jalur perintah aplikasi yang sama, asalkan registrasi dan koneksi pulih. | Belum ada implementasi OEM yang mengotorisasi kendali seluruh sistem tanpa orang di mesin. Belum diuji pada papan root. |
| Tier 2 · Stock non-root | Aplikasi yang dipilih sebagai beranda bisa tampil saat Android siap. Teruji pada emulator API 33 tanpa Device Owner. | Perlu tindakan lokal jika firmware meminta buka kunci pertama, menahan aplikasi, atau perlu persetujuan layar. |
| Device Owner dengan VendGuard sebagai beranda | Saat navigasi diizinkan, Beranda aplikasi atau Diagnostik mencoba menampilkan kembali kiosk yang berada di latar belakang. | Pada Android 8.1+ aplikasi dapat meminta [layar menyala ketika aktivitas tampil](https://developer.android.com/reference/android/app/Activity#setTurnScreenOn(boolean)). Tidak membuka kunci. Jalur ini masih memerlukan uji perangkat terkelola. |

## Setup pertama di gudang

1. Perbarui backend Go dan admin Next.js, lalu pasang APK baru. PostgreSQL tetap memakai kolom JSONB yang sudah ada. Kontrak versi lama tetap diterima. Untuk pengujian tanpa Docker, jalankan layanan lokal seperti biasa. Pastikan URL API dapat dijangkau dari Android.
2. Dari folder proyek, buat APK uji di PowerShell. Contoh ini untuk emulator dengan port API lokal 8180. Untuk mesin fisik, gunakan alamat LAN yang dapat dijangkau saat uji atau domain HTTPS milik deployment. Nilai bawaan proyek tidak divalidasi sebagai server yang aktif.

   ```powershell
   Set-Location 'D:\fastmart vanguard\VendGuard-2.0\android'
   .\gradlew.bat "-PvendguardBaseUrl=http://10.0.2.2:8180" testDebugUnitTest assembleDebug
   Set-Location ..
   ```

3. Di web buka **Setup awal** dan buat kode satu kali. Lokasi boleh kosong. Jika memperbarui instalasi yang sudah terdaftar, gunakan paket dan tanda tangan APK yang sama. Hindari menghapus aplikasi atau mengosongkan data. Untuk pindah alamat server gunakan alur lokal **Terapkan konfigurasi build**.
4. Pilih satu demo. Contoh XML di bawah menjalankan simulasi terlebih dahulu. Untuk pemasangan nyata, jalankan lagi tanpa `-DryRun` pada satu unit uji yang terhubung melalui USB.

   ```powershell
   .\scripts\Provision-VendGuardKiosk.ps1 -PackageName com.vendguard.demo.xml -ApkPath .\android\demo-xml\build\outputs\apk\debug\demo-xml-debug.apk -OpenApp -DryRun
   ```

   Untuk Compose gunakan `com.vendguard.demo.compose` dan `android\demo-compose\build\outputs\apk\debug\demo-compose-debug.apk`.

5. Masukkan nama dan kode pendaftaran bila instalasi baru. Pastikan **Navigasi dari web** aktif. Tinjau izin notifikasi dan pengaturan baterai sesuai kebijakan toko. Untuk mengendalikan sentuhan saat berbagi layar, teknisi mengaktifkan layanan sentuh di pengaturan Android.
6. **Khusus unit demo**, buka **Dukungan → Pilih beranda Android** di Compose atau **Pilih beranda Android** di XML. Pilih demo yang terpasang di pengaturan sistem. Tombol ini baru mendaftarkan kandidat beranda setelah dipilih secara lokal. [Android dapat membuka aplikasi beranda saat perangkat mulai](https://developer.android.com/work/dpc/dedicated-devices/cookbook#home-app).
7. **Jika mesin sudah menjalankan Fastmart Box sebagai beranda, pertahankan pilihan itu.** Pasang SDK ke aplikasi host beserta handler yang diizinkan. Perubahan di sini hanya mencakup repo VendGuard. Demo terpisah tidak dapat mengendalikan menu Fastmart Box. Baca [integrasi sensor melalui callback yang ada](RECOVERY-DIAGNOSTICS-MACHINE-VIDEO.md).
8. Buka **Ringkasan → Kesiapan setelah boot**. Periksa status beranda, waktu sejak boot, status pemantau, aplikasi, notifikasi permintaan dan layanan sentuh. Lepas USB sebelum uji lapangan.

## Uji tanpa petugas

Lakukan saat tidak ada transaksi di mesin. Gunakan unit uji yang memang dapat menyala otomatis setelah listrik pulih. Android tidak dapat menyalakan papan yang tetap mati. Gunakan web dari jaringan berbeda untuk uji cloud.

1. Sebelum mematikan unit, catat ID dari URL halaman detail. Opsional, jalankan pemantau berikut di PC operator. Gunakan alamat web Next.js, bukan port Go. Skrip tidak mengirim reboot. Opsi `-CheckAction` menambahkan permintaan status sesudah boot dan memerlukan hak OPERATOR atau ADMIN.

   ```powershell
   $id = [guid](Read-Host 'ID perangkat dari halaman detail')
   .\scripts\Test-VendGuardBoot.ps1 -WebUrl http://localhost:3100 -DeviceId $id -Credential (Get-Credential) -CheckAction
   ```

2. Sesudah pesan siap, mulai ulang unit atau lakukan siklus daya yang diizinkan pada papan uji. Jangan membuka aplikasi secara manual. Skrip membandingkan perkiraan waktu boot melalui waktu server dan uptime Android. Tunggu laporan baru dengan pemantau tersambung. Ini indikator berbasis waktu, bukan bukti keberhasilan streaming.
3. Pastikan ID tetap sama. Di **Remote layar → Aksi tanpa video** jalankan **Diagnostik**, **Beranda aplikasi**, **Buka pemeliharaan**, **Kembali aplikasi**, lalu **Perbarui status**. Tunggu hasil masing-masing. Jika pemantau belum mengirim laporan, periksa heartbeat berikutnya.
4. Uji video secara terpisah dengan **Minta sesi layar** dan persetujuan di Android. Bandingkan FPS aktual pada 720p/30 dan 720p/60. Lintasan geser dikirim ketika dilepas. Dengan fokus pada bingkai, Home dan Esc menjalankan Home dan Back. Tombol 3 membuka Recent. Belum ada pengetikan lintas aplikasi atau drag kontinu pada jalur SDK.

## Bukti pengujian lokal

Uji memakai mesin simulasi VG-REBOOT-13, aplikasi XML debug, Android 13 API 33, PostgreSQL sementara, backend Go dan proxy web Next.js tanpa Docker. Permintaan dikirim melalui API web dengan sesi admin uji. Pemilihan beranda dan pendaftaran dilakukan sekali. Tidak ada interaksi di layar setelah perintah reboot. ADB hanya digunakan untuk penyiapan dan memulai reboot emulator. Perintah aplikasi dikirim lewat web.

| Uji | Waktu sejak boot pada laporan yang diamati | Hasil |
|---|---:|---|
| Reboot pertama | 76 detik | ID sama, HOME, monitor aktif. Diagnostik, Beranda dan Perbarui status berhasil. |
| Pembaruan APK lalu reboot kedua | 57 detik | ID sama, HOME. Diagnostik, Beranda, Buka pemeliharaan, Kembali dan Perbarui status berhasil. Pemeriksaan permintaan terakhir berusia 0 detik pada uptime 75 detik. |

Angka di atas adalah uptime pada sampel yang diterima. Waktu sambung pertama tidak diukur. Pada kedua uji, Device Owner, kendali sentuh, pengecualian baterai, notifikasi dan video tidak aktif. Hasil berlaku untuk aksi host. Perbaikan terakhir khusus permintaan menyalakan layar Device Owner hanya menjalani build dan tes otomatis.

- Go dan `go vet` lulus. Tes memakai PostgreSQL skema baru dan lama, termasuk data versi baru, validasi input dan pembatasan peran.
- Pemeriksaan TypeScript dan build Next.js lulus. Enam tes unit SDK lulus dan kedua APK debug berhasil dibuat. Compose belum diuji saat reboot. Skrip pemeriksaan boot diuji memakai respons simulasi.
- Belum diuji pada mesin fisik, root, kondisi listrik putus, ROM Rockchip, jaringan cloud, sesi video panjang, lintasan sentuh fisik atau FPS stabil. Redmi yang terdeteksi tidak diubah.

## Pemulihan dan pembatalan

Jika kunci enkripsi belum tersedia, SDK menyimpan data terenkripsi, menunda pembacaan dan mencoba lagi. Data rusak permanen memerlukan pemulihan identitas melalui ADMIN, sesuai [panduan pemulihan](RECOVERY-DIAGNOSTICS-MACHINE-VIDEO.md). Jika perangkat terkunci atau dihentikan paksa, periksa kebijakan sistem setempat.

Untuk kembali ke launcher semula, pilih beranda lama di pengaturan Android sebelum menghapus atau mengganti demo. Nonaktifkan navigasi dari web di aplikasi bila tidak diperlukan. Untuk rollback server, kembalikan APK serta web terlebih dahulu lalu backend. Perubahan ini tidak menambah migrasi database.
