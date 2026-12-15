# Uji scrcpy di browser melalui Docker

Pilot khusus ini memerlukan Docker dan ditujukan untuk Windows, macOS, atau Linux yang menjalankan Docker Desktop/Engine. Andronix/PRoot tidak menjalankan Docker; VendGuard standar tanpa fitur scrcpy tetap dapat dijalankan native melalui [panduan Andronix](ANDRONIX.md).

Pilot ini menampilkan scrcpy resmi di browser supaya operator bisa memakai mouse, drag, dan keyboard pada satu Android yang sudah diotorisasi ADB. scrcpy berjalan pada layar virtual milik container. noVNC membawa video dan input lewat WebSocket. Caddy meminta login pada halaman dan koneksi WebSocket. VendGuard, SDK, dan database yang sedang berjalan dapat dipakai seperti biasa.

Pilot lokal dibuka dari PC yang menjalankan Docker. Ini merupakan langkah pengujian sebelum integrasi ke bingkai HP dan akun VendGuard. Container mulai menangkap layar saat pilot dijalankan. Jalankan hanya saat sesi dukungan memang dimulai pada perangkat uji yang telah disiapkan. Sesi berakhir setelah browser pertama terputus, setelah 45 detik tanpa penonton, atau setelah 10 menit.

## Persiapan

1. Pakai unit uji dan segmen LAN privat. Otorisasi ADB satu kali pada Android untuk kunci komputer pemasangan. Buka [panduan scrcpy privat](SCRCPY_PRIVATE.md) untuk Wireless Debugging atau jalur USB ke LAN pada unit non-root lama. Pastikan Docker dapat menjangkau alamat Android. Jangan menambahkan port forwarding publik pada router.
2. Catat endpoint ADB yang sudah online dan serial firmware. Dari PC pemasangan, ambil serial dengan `adb -s '<endpoint>' shell getprop ro.serialno`. Gunakan kunci privat milik komputer yang sudah diotorisasi. Untuk uji armada, gunakan kunci khusus pengujian. Kunci ini biasanya ada pada `%USERPROFILE%\.android\adbkey`.
3. Buat hash password dengan `docker run --rm -it caddy:2.10-alpine caddy hash-password`. Simpan nilai hash dalam file lokal `.env.scrcpy-pilot` pada folder VendGuard. Tambahkan tanda kutip tunggal di sekeliling hash agar Compose mempertahankan karakter dolar. Gunakan password yang berbeda dari password akun VendGuard.

```dotenv
SCRCPY_TARGET=192.168.1.20:5555
SCRCPY_DEVICE_SERIAL=SERIAL_FIRMWARE_UNIT_UJI
SCRCPY_ADB_KEY_FILE=C:/Users/USER/.android/adbkey
SCRCPY_BROWSER_PASSWORD_HASH='<hash keluaran Caddy>'
```

Gunakan port ADB yang tampil pada Android jika memakai Wireless Debugging. Port untuk koneksi berbeda dari port pairing. Pilot memeriksa IPv4 privat serta serial sebelum membuka layar. Simpan file pengaturan dan kunci ADB secara privat.

## Uji sesi

1. Dari folder proyek, jalankan build terlebih dahulu agar waktu menunggu browser dimulai setelah build selesai.

   ```powershell
   docker compose --env-file .env.scrcpy-pilot -f docker-compose.scrcpy-pilot.yml build
   docker compose --env-file .env.scrcpy-pilot -f docker-compose.scrcpy-pilot.yml up
   ```

2. Dalam 45 detik setelah scrcpy siap, buka [scrcpy di browser lokal](http://localhost:3080/vnc.html?autoconnect=1&resize=scale&path=websockify). Masuk sebagai `operator` dengan password yang dipakai untuk membuat hash.
3. Pastikan layar Android yang benar tampil. Coba klik satu tombol di aplikasi kiosk, drag pada daftar, lalu ketik pada kolom pencarian uji. Tutup tab untuk mengakhiri sesi dan hentikan Compose.

   ```powershell
   docker compose --env-file .env.scrcpy-pilot -f docker-compose.scrcpy-pilot.yml down
   ```

Jika halaman memuat tetapi layar tidak muncul, cek log `scrcpy-pilot`. Koneksi ADB yang belum diotorisasi, serial yang tidak cocok, atau rute LAN yang tidak dapat dijangkau akan menghentikan bridge. Gunakan `docker compose --env-file .env.scrcpy-pilot -f docker-compose.scrcpy-pilot.yml logs scrcpy-pilot` untuk membaca sebabnya.

## Integrasi VendGuard dan cloud

Untuk memakai bingkai HP VendGuard, berikutnya diperlukan pengikatan ID perangkat serta akun operator VendGuard ke hidup-mati sesi scrcpy. Pilot ini memakai akun terpisah dan port loopback. Untuk cloud, server juga memerlukan rute privat ke unit dan pemeriksaan otorisasi sesi di pintu HTTPS. Android dengan heartbeat HTTPS aktif masih dapat berada di jaringan yang tidak dapat dijangkau ADB. Lihat [rancangan integrasi VendGuard](REMOTE_BROWSER.md).

## Validasi

Image Docker berhasil dibangun dengan scrcpy resmi 3.3.1. Di emulator Android 13, pengujian menerima gambar lewat WebSocket terautentikasi, membuka aplikasi Kamera dari klik pengujian, lalu kembali ke beranda lewat tombol Escape. Pemeriksaan Caddy menolak akses tanpa login dan origin WebSocket asing. Uji input memakai klien protokol WebSocket/RFB. Uji interaksi browser pada mesin Rockchip fisik dan akses cloud belum dilakukan.
