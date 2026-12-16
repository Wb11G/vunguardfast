# Konfigurasi VendGuard 2.0

Panduan Docker di bawah menjalankan PostgreSQL, backend Go, dan dashboard Next.js melalui Compose. Untuk menjalankan seluruh stack langsung di Andronix tanpa Docker, gunakan [panduan Andronix](ANDRONIX.md). Untuk jalur Compose, Go dan Node.js tidak perlu dipasang di Windows. Android Studio, JDK 17 dan Android SDK 36 diperlukan bila ingin membuat APK demo sendiri.

## Jalur menurut platform

| Platform | Jalur yang disarankan untuk menjalankan VendGuard | Detail |
|---|---|---|
| Windows | Docker Compose; native juga tersedia | Bagian lokal Compose di bawah atau proses PowerShell pada [bagian tanpa Docker](#6-jalankan-tanpa-docker). |
| macOS | Docker Compose atau proses native di Terminal | Perintah Compose sama; native memakai Go, PostgreSQL, Node.js, dan pnpm yang terpasang di macOS. |
| Linux | Docker Compose atau proses native di shell | Perintah Compose sama; native memakai Go, PostgreSQL, Node.js, dan pnpm dari distro. |
| Andronix | Native tanpa Docker | Ikuti [panduan Andronix](ANDRONIX.md); PostgreSQL harus dijalankan melalui helper Dev Pack. |

Untuk satu URL publik, jalankan Caddy sebagai gateway dan arahkan satu endpoint ngrok ke gateway tersebut. Andronix memakai prosedur lengkap di [panduan Andronix](ANDRONIX.md); Compose Windows dijelaskan pada [panduan ngrok](NGROK.md).

## 1. Siapkan pengaturan

Buka PowerShell. Untuk folder proyek Windows ini:

```powershell
Set-Location 'D:\fastmart vanguard\VendGuard-2.0'
if (-not (Test-Path -LiteralPath .env)) {
    Copy-Item -LiteralPath .env.example -Destination .env
}
notepad .env
```

`.env.example` adalah template. Docker Compose memakai `.env` sebagai sumber nilai pengaturan. Jika `.env` sudah ada, pertahankan file itu dan tambahkan opsi yang memang diperlukan. Simpan di folder utama dengan nama persis `.env`, tanpa ekstensi `.txt`. Simpan nilai asli secara privat.

Untuk menghasilkan kunci JWT acak di PowerShell, jalankan blok berikut dan salin hasilnya ke `JWT_SECRET`:

```powershell
$bytes = New-Object byte[] 32
$rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
try {
    $rng.GetBytes($bytes)
    [Convert]::ToBase64String($bytes)
} finally {
    $rng.Dispose()
}
```

Simpan alamat dan nama basis data sebagai nilai biasa. Untuk secret yang mengandung tanda dolar atau spasi, gunakan tanda kutip tunggal pada file `.env` agar Compose membaca nilainya secara literal.

| Variabel | Kapan diisi | Fungsi |
|---|---|---|
| `POSTGRES_DB`, `POSTGRES_USER`, `POSTGRES_PASSWORD` | Wajib untuk Docker | Database dan akun koneksi. Untuk volume lama, pakai nilai yang sudah bekerja. |
| `JWT_SECRET` | Wajib | Kunci yang menandatangani sesi admin. Minimal 32 byte acak. Menggantinya memaksa login ulang. |
| `BOOTSTRAP_ADMIN_USERNAME`, `BOOTSTRAP_ADMIN_PASSWORD` | Masukkan pada konfigurasi Docker | Akun pertama jika belum ada ADMIN aktif. Password 12–72 byte. Mengeditnya kemudian tidak mengatur ulang akun. |
| `JWT_ISSUER`, `JWT_AUDIENCE`, `JWT_TTL_MINUTES` | Opsional | Default `vendguard-api`, `vendguard-admin`, dan 480 menit. Pertahankan saat migrasi bila sesi lama harus tetap berlaku. |
| `DEVICE_ONLINE_WINDOW_SECONDS`, `ACTION_TTL_SECONDS` | Opsional | Default 90 dan 120 detik. Keduanya menerima 35–3600 detik. Heartbeat normal setiap 30 detik. |
| `BACKEND_INTERNAL_URL` | Biasanya biarkan default | Gunakan `http://backend:8080` di Docker. Dashboard menggunakan ini dari dalam container. |
| `LOCAL_API_BIND` | Opsional untuk lokal | Default `127.0.0.1`. Pakai IPv4 LAN komputer hanya jika perlu akses dari perangkat fisik. |
| `LOCAL_API_PORT`, `LOCAL_ADMIN_PORT`, `LOCAL_DB_PORT` | Opsional untuk lokal | Default 8080, 3000, 5432. Nilai ini adalah port di komputer. |
| `DOMAIN` | Wajib untuk cloud | Nama host DNS, misalnya `kiosk.example.com`. Isi tanpa `https://` atau path. |

## 2. Jalankan lokal

Nyalakan Docker Desktop dan pastikan `docker compose version` berhasil. Dari folder utama:

```powershell
docker compose -f docker-compose.yml -f docker-compose.local.yml config --quiet
docker compose -f docker-compose.yml -f docker-compose.local.yml up -d --build
docker compose -f docker-compose.yml -f docker-compose.local.yml ps
Invoke-RestMethod 'http://127.0.0.1:8080/health/ready'
```

Tes di atas memakai bind dan port default. Jika `LOCAL_API_BIND` atau `LOCAL_API_PORT` sudah diatur, pakai IP dan port tersebut. Lihat [langkah koneksi HP melalui Wi-Fi](#hubungkan-hp-melalui-wi-fi).

Pada port default, buka [dashboard lokal](http://localhost:3000). Untuk database baru, masuk dengan akun bootstrap. Jika database sudah berisi akun, gunakan kredensialnya.

Jika toko dan lokasi belum diketahui, buka **Setup awal → Buat kode sekali pakai**. Untuk unit yang sudah memiliki tujuan, buka **Toko & lokasi**, buat toko dan lokasi lalu buat kode enrollment untuk lokasi tersebut. Lihat [setup awal dan penempatan](SETUP-AWAL-PENYIMPANAN.md). Untuk percobaan, pakai satu pemakaian dan waktu kedaluwarsa singkat. Salin kode saat muncul.

## 3. Hubungkan Android

**URL dasar diatur saat build** untuk kedua aplikasi standar, Compose dan XML. Dari folder utama proyek, jalankan contoh PowerShell berikut setelah mengganti URL dengan alamat API yang sudah diuji dari perangkat.

```powershell
Set-Location android
.\gradlew.bat "-PvendguardBaseUrl=http://192.168.1.20:8080" :demo-compose:assembleDebug :demo-xml:assembleDebug
Set-Location ..
```

Untuk Android Studio, isi `vendguardBaseUrl=https://kiosk.example.com` di `android/gradle.properties` dengan alamat sendiri lalu sinkronkan Gradle. Hindari menyimpan URL lingkungan lokal ke Git. Parameter `-P` mengesampingkan nilai tersebut. Jika properti kosong atau tidak diatur, periksa konfigurasi di `demo-compose/build.gradle.kts` dan `demo-xml/build.gradle.kts`. Tanpa properti, kedua modul memakai alamat ngrok lama dari proyek. Pastikan alamat itu masih dikuasai organisasi sebelum pendaftaran. Jangan sertakan token, `/api/v1`, `/login`, atau `/health/ready`. Alamat yang disematkan tetap dapat dibaca dari APK.

Pasang salah satu APK sesuai paket aplikasi. Untuk instalasi baru masukkan **Nama mesin** dan **Kode pendaftaran**. Untuk mengganti alamat pada server dan basis data yang sama, pasang pembaruan dengan ID paket dan tanda tangan yang sama lalu pilih **Terapkan konfigurasi build → Periksa dan simpan** di Setup Compose atau halaman utama XML. Mengganti URL saat build saja tidak menimpa registrasi tersimpan. Mode uji terpisah `vendguardDesignPilot=true` pada Compose memakai `vendguardPilotBaseUrl`.

APK berada di folder `build/outputs/apk/debug` milik masing-masing modul.

| Perangkat | Nilai `vendguardBaseUrl` saat build |
|---|---|
| Emulator Android Studio | `http://10.0.2.2:8080` |
| Perangkat fisik pada Wi-Fi yang sama | `http://IP-LAN-KOMPUTER:8080` |
| Cloud lewat Caddy | `https://kiosk.example.com` dengan domain milikmu |

Jika hanya memakai emulator Android Studio, `LOCAL_API_BIND` boleh tidak dicantumkan. Compose memakai `127.0.0.1` sebagai default, dan aplikasi di emulator memakai `http://10.0.2.2:8080`.

### Hubungkan HP melalui Wi-Fi

1. Buka PowerShell di folder utama proyek dan jalankan `ipconfig`. Pakai IPv4 dari adaptor Wi-Fi atau Ethernet yang aktif dan terhubung ke jaringan yang dipakai HP. Contoh di bawah memakai `192.168.1.20` sebagai IP komputer.
2. Buka `.env` dengan `notepad .env`. Tambahkan pengaturan yang belum ada atau ubah baris yang sudah ada. Simpan satu baris untuk setiap pengaturan. Jika memakai port lain, sesuaikan semua URL dan perintah uji di bawah.

   ```dotenv
   LOCAL_API_BIND=192.168.1.20
   LOCAL_API_PORT=8080
   ```

3. Terapkan perubahan. Contoh berikut memakai Compose lokal standar. Jika stack aktif memakai nama proyek atau file override tambahan, gunakan nama proyek dan urutan file yang sama seperti saat stack dijalankan. Cek dengan `docker compose ls`.

   ```powershell
   $vg = @('-f', 'docker-compose.yml', '-f', 'docker-compose.local.yml')
   docker compose @vg up -d --wait
   docker compose @vg ps backend
   Invoke-RestMethod 'http://192.168.1.20:8080/health/ready'
   ```

   Backend harus berstatus `healthy`. Contoh kolom **PORTS** adalah `192.168.1.20:8080->8080/tcp` dan hasil permintaan dari komputer harus menampilkan `status` bernilai `ready`.
4. Sambungkan HP ke Wi-Fi yang sama. Pastikan HP dan komputer masing-masing tetap memakai alamat IP sendiri. Buka `http://192.168.1.20:8080/health/ready` di browser HP. Jika muncul `{"status":"ready"}`, build APK debug dengan `-PvendguardBaseUrl=http://192.168.1.20:8080`. Pakai URL dasar tersebut tanpa `/health/ready`.

### Atasi HP gagal terhubung lewat Wi-Fi

1. **Komputer juga gagal membuka endpoint.** Jika backend sehat tetapi kolom **PORTS** hanya menampilkan `8080/tcp` atau masih menunjukkan IP lama, cek `LOCAL_API_BIND` dan `LOCAL_API_PORT`. Dari PowerShell yang sama, buat ulang container backend untuk memasang ulang port. Perintah ini memakai image yang sudah ada dan me-restart backend saja.

   ```powershell
   docker compose @vg config --quiet
   docker compose @vg up -d --no-deps --no-build --force-recreate --wait backend
   docker compose @vg ps backend
   Invoke-RestMethod 'http://192.168.1.20:8080/health/ready'
   ```

   Jika backend belum sehat, periksa log dengan `docker compose @vg logs --tail 50 backend`. Lanjut ke tes HP setelah endpoint di komputer menampilkan `ready`.
2. **Komputer mendapat `ready`, tetapi browser HP gagal.** Periksa Wi-Fi HP. Jaringan Guest atau jaringan dengan isolasi perangkat dapat memblokir akses antarperangkat. Gunakan jaringan privat tepercaya yang mengizinkan koneksi antarperangkat. Di Windows, cek nama adaptor dan profil jaringan dengan `Get-NetConnectionProfile`.
3. **Jika Windows Firewall memblokir koneksi di jaringan privat**, buka PowerShell sebagai Administrator. Masukkan IPv4 HP dari detail Wi-Fi, lalu sesuaikan IP komputer, port, dan nama adaptor berdasarkan hasil pemeriksaan. Aturan ini hanya mengizinkan koneksi dari IP HP ke port API pada profil **Private**.

   ```powershell
   $ipHp = Read-Host 'Masukkan IPv4 HP'
   $ipPc = '192.168.1.20'
   $port = 8080
   $adaptor = 'WiFi'
   New-NetFirewallRule -Name 'VendGuard-API-LAN-HP' -DisplayName 'VendGuard API dari HP uji' `
     -Direction Inbound -Action Allow -Protocol TCP -LocalPort $port `
     -LocalAddress $ipPc -RemoteAddress $ipHp -InterfaceAlias $adaptor -Profile Private
   ```

   Uji ulang dari browser HP. Jika IP HP berubah, perbarui aturan itu dengan `Set-NetFirewallRule -Name 'VendGuard-API-LAN-HP' -RemoteAddress $ipHp` setelah mengisi ulang `$ipHp`.
4. **Browser HP mendapat `ready`, tetapi aplikasi gagal.** Gunakan URL dasar yang sama untuk `vendguardBaseUrl` saat build dan pastikan APK yang terpasang adalah varian **debug** untuk pengujian HTTP lokal. Untuk APK **release**, gunakan URL HTTPS.

### Daftarkan perangkat

Masukkan nama perangkat dan kode. Pertahankan aplikasi demo terbuka sampai dashboard menampilkan perangkat online. Coba **Perbarui status**, lalu cek hasilnya di detail perangkat. Android release menggunakan HTTPS.

### Uji navigasi kiosk dari web

1. Perbarui kedua image dan pasang APK terbaru. Untuk lokal, jalankan `docker compose -f docker-compose.yml -f docker-compose.local.yml up -d --build --wait`. Untuk cloud, gunakan file override cloud dan URL HTTPS.
2. Dari Android, daftarkan perangkat jika baru. APK terbaru mengaktifkan navigasi kiosk pada saat pendaftaran. Jika memasang pembaruan dengan ID paket dan tanda tangan yang sama, registrasi sebelumnya tetap dipakai. Perangkat lama yang navigasinya belum aktif dapat menekan **Aktifkan navigasi dari web** satu kali.
3. Biarkan aplikasi kiosk tampil. Masuk ke dashboard sebagai ADMIN atau OPERATOR, lalu buka perangkat yang sudah online. Di **Remote layar → Aksi aplikasi**, klik **Diagnostik** dan cek hasil di dashboard serta tampilan aplikasi. Gunakan **Kembali aplikasi** untuk menutup pemeliharaan atau kembali dari diagnostik, dan **Beranda aplikasi** untuk membersihkan tampilan diagnostik.
4. Untuk akses keyboard, gunakan Tab sampai fokus berada di salah satu tombol navigasi. Saat sesi aktif dan gambar sudah tampil, tombol `1` menjalankan **Home**, `2` menjalankan **Back**, dan `3` menjalankan **Recent**. Tunggu hasil di bagian **Aksi terakhir** sebelum mengirim perintah lain. Dengan server dan APK terbaru, agen memeriksa antrean setiap 2 detik setelah navigasi aktif. Dashboard memeriksa hasil sekitar sekali per detik. Heartbeat telemetri tetap setiap 30 detik. Jika kanal cepat gagal, agen kembali memakai heartbeat.
5. Untuk mencabut akses navigasi, ketuk **Nonaktifkan navigasi dari web** pada unit. Aplikasi memulai heartbeat baru dan backend membatalkan perintah navigasi yang masih menunggu pengiriman.

Langkah ini menguji kontrol fungsi aplikasi kiosk. Berbagi tampilan seluruh layar melalui Android memakai alur terpisah di bawah.

Untuk memeriksa pemulihan, putuskan Wi-Fi sebentar, sambungkan kembali, dan pastikan perangkat kembali online sebelum mencoba **Diagnostik**. Untuk uji setelah restart, pastikan launcher kiosk atau EMM sudah disetel untuk membuka aplikasi host saat boot. Pada unit cloud, ulangi uji dari browser di jaringan berbeda dengan Android. Jalur aksi memakai HTTPS yang sama dengan enrollment.

Untuk membuka kontrol scrcpy dari bingkai detail perangkat, ikuti [setup scrcpy dashboard untuk lokal atau cloud](SCRCPY_DASHBOARD.md). Untuk menguji jalur ADB sebelum menyalakan integrasi, lihat [panduan scrcpy di jaringan privat](SCRCPY_PRIVATE.md).

### Uji layar langsung

1. Dari folder utama, perbarui image lokal dengan `docker compose -f docker-compose.yml -f docker-compose.local.yml up -d --build --wait`. Untuk cloud, jalankan perintah di bagian [cloud HTTPS](#5-jalankan-di-cloud-dengan-https).
2. Pasang APK terbaru pada Android. Jika memperbarui aplikasi dengan ID paket dan tanda tangan yang sama melalui Android Studio, registrasi yang sudah tersimpan tetap dipakai selama URL server dan database tetap sama. Untuk server cloud baru, daftarkan perangkat ke server itu dengan kode enrollment untuk lokasi yang benar.
3. Di dashboard, masuk sebagai ADMIN atau OPERATOR. Buka perangkat yang online, pilih **Remote layar → Pengaturan sesi**, pilih kualitas **420p**, **720p**, atau **1080p**, lalu klik **Minta sesi layar**. Pertahankan halaman ini terbuka. Ubah kualitas dengan memulai sesi baru; default 720p.
4. Jika aplikasi kiosk sedang terbuka, permintaan diperiksa otomatis setiap sekitar 2 detik. Jika di Home, Android 10+ menampilkan notifikasi permintaan yang perlu diketuk. Izinkan notifikasi saat setup, lalu setujui dialog berbagi layar bawaan Android untuk sesi tersebut.
5. Pastikan gambar bergerak di browser dan lihat angka FPS saat layar berubah. Uji 420p dan 720p pada jaringan yang dipakai mesin, lalu 1080p bila jaringan dan perangkat memadai. Uji **Hentikan sesi layar** dari web dan dari notifikasi Android pada dua sesi terpisah. Pastikan gambar hilang saat sesi selesai.

Dashboard lokal pada pengaturan bawaan dibuka di komputer yang menjalankan Docker. Android fisik mengirim gambar ke alamat LAN pada `LOCAL_API_BIND`. Jika memakai HTTP debug, pakai jaringan privat tepercaya. Untuk operator di luar jaringan lokal, gunakan URL HTTPS cloud. Aliran gambar memakai koneksi HTTP yang sama melalui proxy admin; reverse proxy cloud perlu mengizinkan streaming tanpa buffering. Tidak ada port tambahan khusus untuk gambar layar.

Jika tombol web sudah ada tetapi perangkat belum menampilkan **Berbagi layar ke dashboard**, perbarui APK. Jika dashboard berhenti di **Menunggu persetujuan**, periksa registrasi, aplikasi Android, koneksi ke URL dasarnya, dan dialog MediaProjection. Sesi baru memerlukan persetujuan baru pada perangkat.

### Batas alur sekali konfigurasi

Untuk klik dan geser pada **Layar langsung**, aktifkan **Kendali sentuh VendGuard** secara manual satu kali melalui **Dukungan → Buka pengaturan kendali sentuh** di Compose atau **Aktifkan kendali sentuh sekali** di APK terbaru. Setelah operator meminta sesi dari web dan dialog berbagi layar Android disetujui, klik atau geser gambar pada bingkai HP. Jika gambar terlihat tetapi input tidak bekerja, cek apakah layanan tersebut aktif di Pengaturan Aksesibilitas. [Panduan SDK dan kendali sentuh](ANDROID_INTEGRATION.md#klik-dan-geser-pada-layar-langsung).

Setelah enrollment, SDK menyimpan URL server dan token perangkat, lalu memulai kembali agen saat aplikasi kiosk dibuka. Shortcut aplikasi di web aktif tanpa langkah kedua. Permintaan layar dari web dipantau selama aktivitas kiosk tampil di depan. Android tetap meminta persetujuan sistem pada setiap sesi MediaProjection. Klik dan geser pada gambar memakai layanan aksesibilitas yang diaktifkan saat provisioning. Untuk keyboard seluruh perangkat, gunakan [integrasi scrcpy dashboard](SCRCPY_DASHBOARD.md) pada perangkat yang telah diotorisasi melalui ADB dan jaringan privat. Integrasi scrcpy saat ini memasangkan satu perangkat per stack Compose. Jangkauan dari cloud bergantung pada rute privat ke endpoint ADB unit.

## 4. Ganti backend pada instalasi yang sudah pernah berjalan

1. Buat dan verifikasi cadangan PostgreSQL sebelum upgrade. Catat metode Compose, nama proyek dan volume yang sedang dipakai dari `docker compose ls` dan `docker compose ps`.
2. Pertahankan `.env`, nama proyek Compose, dan volume PostgreSQL yang sama. Pertahankan domain atau URL dasar perangkat. Jika perangkat fisik sudah memakai IP komputer, isi `LOCAL_API_BIND` dengan IP itu sebelum upgrade. Backend Go menjalankan skema awal bila kosong dan memakai skema lama yang sudah lengkap bila ada.
3. Dari folder utama, build dan ganti hanya backend. Untuk cloud, pakai file override cloud di kedua perintah ini.

   ```powershell
   docker compose -f docker-compose.yml -f docker-compose.local.yml build backend
   docker compose -f docker-compose.yml -f docker-compose.local.yml up -d --wait backend
   ```

4. Cek `/health/ready`, login admin lama, dan pastikan perangkat yang sudah terdaftar kembali mengirim heartbeat. Perangkat memakai token lama selama data dan URL dasarnya tetap sama.

Jika perlu rollback, pakai konfigurasi dan image backend lama dengan volume yang sama. Hindari `docker compose down -v` karena opsi itu menghapus volume database.

## 5. Jalankan di cloud dengan HTTPS

Untuk uji dashboard dan Android dari luar LAN memakai komputer Windows yang sudah menjalankan VendGuard, ikuti [panduan ngrok](NGROK.md).

Siapkan server dengan Docker, arahkan DNS ke server, isi `DOMAIN` dan secret produksi, lalu buka TCP 80 dan 443. UDP 443 opsional untuk HTTP/3. Gunakan file override cloud saja agar PostgreSQL, backend, dan dashboard tetap tanpa port host. Untuk pengaturan firewall dan backup, lihat [panduan deployment](DEPLOYMENT.md).

```bash
docker compose -f docker-compose.yml -f docker-compose.cloud.yml config --quiet
docker compose -f docker-compose.yml -f docker-compose.cloud.yml up -d --build --wait
curl -fsS https://kiosk.example.com/health/ready
```

Ganti `kiosk.example.com` dengan domain sendiri. Caddy menerima lalu lintas publik, mengarahkan HTTP ke HTTPS, dan meminta sertifikat. Gunakan domain yang sama pada dashboard dan formulir Android. Jika server sebelumnya memakai override lokal, pastikan port 3000, 5432 dan 8080 sudah tidak dipublikasikan.

## 6. Jalankan tanpa Docker

Untuk Andronix ARM64 dengan PostgreSQL Dev Pack, Caddy, dan satu tunnel ngrok, ikuti [panduan lengkap Andronix tanpa Docker](ANDRONIX.md). Untuk Windows gunakan PowerShell; untuk macOS/Linux gunakan shell. Siapkan PostgreSQL lokal dan database bernama `vendguard` dengan role yang memiliki hak membuat tabel.

Siapkan PostgreSQL 17 dan buat database serta akun dengan hak membuat tabel pada skema yang dipakai. Untuk pengembangan Windows, set environment proses di PowerShell. Nilai contoh di bawah harus diganti sebelum menjalankan.

```powershell
Set-Location 'D:\fastmart vanguard\VendGuard-2.0\backend'
$env:PGHOST = '127.0.0.1'
$env:PGPORT = '5432'
$env:PGDATABASE = 'vendguard'
$env:PGUSER = 'vendguard'
$env:PGPASSWORD = '<kata sandi database>'
$env:PGSSLMODE = 'disable'
$env:LISTEN_HOST = '127.0.0.1'
$env:PORT = '8080'
$env:JWT_SECRET = '<hasil kunci acak>'
$env:BOOTSTRAP_ADMIN_USERNAME = 'admin'
$env:BOOTSTRAP_ADMIN_PASSWORD = '<kata sandi admin awal>'
go test ./...
go run .
```

Bila memakai URL, set `DATABASE_URL=postgresql://...` sebagai pengganti konfigurasi koneksi. Gunakan TLS dengan verifikasi sertifikat dan nama host jika basis data berada di luar host. Format lama `jdbc:postgresql://...` digunakan oleh Kotlin. Backend Go memakai `postgresql://...`.

Buka terminal PowerShell kedua untuk dashboard:

```powershell
Set-Location 'D:\fastmart vanguard\VendGuard-2.0\admin'
$env:BACKEND_INTERNAL_URL = 'http://127.0.0.1:8080'
pnpm install --frozen-lockfile
pnpm build
pnpm start
```

### macOS dan Linux

Pasang Go 1.26+, PostgreSQL 17+, Node.js 22, dan pnpm 10.15. Buat role dan database PostgreSQL lokal sebelum menjalankan backend. Buka terminal backend:

```bash
cd backend
export PGHOST=127.0.0.1
export PGPORT=5432
export PGDATABASE=vendguard
export PGUSER=vendguard
export PGPASSWORD='sdiqbwfoqwhfuiqhfuiqhfquihwdquidhqidxcz'
export PGSSLMODE=disable
export LISTEN_HOST=127.0.0.1
export PORT=8080
export JWT_SECRET="$(openssl rand -hex 32)"
export BOOTSTRAP_ADMIN_USERNAME=admin
export BOOTSTRAP_ADMIN_PASSWORD='Werty12345678@'
go run .
```

Buka terminal kedua untuk dashboard:

```bash
cd admin
export BACKEND_INTERNAL_URL=http://127.0.0.1:8080
pnpm install --frozen-lockfile
pnpm build
pnpm start
```

Perintah ini dijalankan dari folder utama proyek. Ganti nilai password secara lokal dan jangan masukkan secret ke chat atau repository. Untuk mengekspos kedua layanan pada satu URL, gunakan gateway Caddy dan ngrok pada [panduan ngrok](NGROK.md). Di Andronix, ikuti langkah khususnya karena PostgreSQL memakai helper Dev Pack.

## 7. Periksa masalah yang umum

| Gejala | Yang perlu dicek |
|---|---|
| Compose bilang variabel wajib kosong | Jalankan dari folder utama dan pastikan file bernama `.env`, tanpa `.txt`. |
| Port sudah digunakan | Ubah port lokal yang bentrok dan sesuaikan URL yang dipakai browser atau Android. |
| Backend gagal autentikasi PostgreSQL setelah edit `.env` | Pertahankan password database yang terkait volume lama. Edit file tidak mengubah password role PostgreSQL yang sudah tersimpan. |
| Dashboard menolak password bootstrap baru | Gunakan password akun yang sudah ada. Bootstrap hanya membuat akun awal. |
| Android offline | Periksa alamat server, firewall, koneksi Wi-Fi, dan aplikasi masih berjalan. Pastikan perangkat dapat menghubungi API. |
| Kode enrollment ditolak | Periksa kedaluwarsa, sisa kuota, dan lokasi yang dipilih. Ambil kode baru bila diperlukan. |
| HTTPS gagal | Periksa DNS, firewall, log Caddy dan kemungkinan port 80/443 sedang dipakai. |

Perintah cek log:

```powershell
docker compose -f docker-compose.yml -f docker-compose.local.yml logs --tail 80 backend postgres admin
```

Untuk cloud, ganti nama override menjadi `docker-compose.cloud.yml` dan tambahkan layanan `caddy`. Jangan bagikan isi `.env`, token perangkat, atau kode enrollment aktif saat meminta bantuan.
