# Kontrol scrcpy dari dashboard VendGuard

Kontrol scrcpy dashboard memerlukan layanan scrcpy dan ADB privat pada host Windows, macOS, atau Linux dengan Docker Compose. Fitur ini tidak termasuk jalur Andronix tanpa Docker; server VendGuard standar tetap dapat berjalan di Andronix mengikuti [panduan ini](ANDRONIX.md).

Setelah perangkat didaftarkan ke VendGuard dan diotorisasi melalui ADB resmi, operator bisa membuka tampilan scrcpy langsung pada detail perangkat. VendGuard mencatat siapa yang memulai dan mengakhiri sesi. Konfigurasi pertama dibatasi untuk satu perangkat dan satu sesi bersamaan.

## Persiapan satu unit

1. Gunakan satu unit uji yang sudah tampil di inventaris. Salin UUID dari URL halaman detail perangkat.
2. Pastikan PC pemasangan bisa membuka perangkat dengan [skrip scrcpy privat](SCRCPY_PRIVATE.md) dan kunci ADB untuk unit itu telah disetujui pada Android. Gunakan kunci yang dikelola sendiri. Simpan kunci pada komputer pemasangan atau server secara privat.
3. Catat endpoint ADB privat dan serial firmware dari `adb -s '<endpoint>' shell getprop ro.serialno`. ADB di container harus menjangkau endpoint itu. Koneksi TCP lama setelah USB tetap mengikuti aturan firmware setelah reboot.
4. Tambahkan pengaturan berikut ke `.env` pada instalasi VendGuard yang sudah ada. Ganti nilainya dengan data unit sendiri. Jangan pakai berkas kunci dari ZIP proyek lama.

```dotenv
VENDGUARD_SCRCPY_DEVICE_ID=<UUID dari URL detail perangkat>
SCRCPY_TARGET=192.168.1.20:5555
SCRCPY_DEVICE_SERIAL=<serial firmware Android>
SCRCPY_ADB_KEY_FILE=C:/Users/USER/.android/adbkey
```

Pada Docker Linux, pakai path Linux ke file kunci. Proses scrcpy di container berjalan sebagai pengguna non-root dan harus bisa membaca file yang dipasang. Image scrcpy yang dipakai dibangun untuk host Docker `linux/amd64`. Arsitektur host Docker berbeda dari arsitektur Android yang dikontrol.

## Jalankan lokal

Jalankan dari folder utama VendGuard. Override scrcpy menambahkan satu container internal. Override lokal scrcpy menambahkan pintu dashboard pada loopback.

```powershell
$vg = @('-f', 'docker-compose.yml', '-f', 'docker-compose.local.yml', '-f', 'docker-compose.scrcpy.yml', '-f', 'docker-compose.scrcpy.local.yml')
docker compose @vg config --quiet
docker compose @vg up -d --build --wait
```

Buka [dashboard dengan kontrol scrcpy](http://localhost:3000) dan masuk dengan akun biasa. Pilih perangkat yang dipasangkan, lalu **Remote kiosk → Mulai kontrol scrcpy**. Klik di dalam bingkai setelah gambar tampil, lalu uji klik, drag, dan keyboard. Gunakan **Hentikan kontrol** untuk mengakhiri sesi. Pada mode lokal, Caddy mengambil alih port dashboard yang sama agar video, input, dan login memakai satu origin.

## Jalankan cloud

Setel `DOMAIN`, DNS, dan sertifikat sesuai [panduan cloud VendGuard](CONFIGURATION.md#5-jalankan-di-cloud-dengan-https). Server cloud perlu rute privat ke Android, misalnya melalui VPN di router toko. ADB dan noVNC berada di jaringan pengelola. Caddy menjadi pintu HTTPS bagi operator.

```sh
docker compose -f docker-compose.yml -f docker-compose.cloud.yml -f docker-compose.scrcpy.yml config --quiet
docker compose -f docker-compose.yml -f docker-compose.cloud.yml -f docker-compose.scrcpy.yml up -d --build --wait
```

Masuk lewat domain HTTPS. Uji lagi dari jaringan berbeda dan setelah reboot unit. Konfigurasi cloud perlu diuji pada jaringan dan firmware milikmu.

## Hasil pengujian

- Docker Compose lokal, Caddy, login VendGuard, dan scrcpy diuji bersama memakai emulator Android 13. Layar tampil langsung di bingkai perangkat. Klik membuka layar pencarian Pengaturan, drag membuka panel notifikasi, dan huruf dari keyboard browser muncul di pencarian Android.
- Pengujian backend memeriksa penolakan akun Viewer, akun operator lain, dan sambungan tanpa login.
- Konfigurasi Compose cloud lolos pemeriksaan konfigurasi. Kiosk fisik, koneksi cloud dari luar jaringan, dan sambungan setelah reboot firmware masih perlu diuji.

## Jika gagal

- Tombol tidak muncul. Cek UUID, role ADMIN atau OPERATOR, dan jalankan ulang Compose dengan override scrcpy.
- Tombol muncul tetapi berhenti di **Menyambung** atau sesi berakhir. Cek `docker compose @vg logs --tail 60 scrcpy`, rute jaringan, otorisasi ADB, serial, dan izin baca kunci. Log bisa memuat nama model atau alamat perangkat.
- Gambar muncul tetapi input tidak bekerja. Klik bingkai untuk memberi fokus. Cek apakah firmware mengizinkan input melalui sesi ADB yang sudah disetujui.
- Perangkat online setelah reboot tetapi scrcpy gagal. Heartbeat VendGuard dan ADB terpisah. Periksa apakah ADB di unit kembali membuka koneksi privat setelah restart.

Untuk menonaktifkan integrasi, hentikan layanan tambahan dan jalankan Compose utama dengan konfigurasi lokal atau cloud sebelumnya. Volume PostgreSQL tetap dipakai.
