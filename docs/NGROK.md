# Akses VendGuard dari internet dengan ngrok

Gunakan panduan ini untuk uji dari luar Wi-Fi kantor tanpa memindahkan Docker atau membuka port di router. Host yang menjalankan VendGuard dan agen ngrok harus tetap menyala, terhubung ke internet, dan tidak masuk mode tidur.

Satu URL HTTPS melayani dashboard dan Android. Caddy meneruskan `/api/v1/device/*` serta `/health/*` ke backend Go. Halaman dashboard dan API browser diteruskan ke Next.js. PostgreSQL dan ADB tetap di luar tunnel.

## Pilih tempat menjalankan ngrok

| Lingkungan | Menjalankan stack VendGuard | Menjalankan ngrok | Catatan |
|---|---|---|---|
| Windows | Docker Desktop | Windows | Jalur yang dijelaskan lengkap pada panduan ini. |
| macOS/Linux | Docker | Host yang sama | Gunakan padanan shell dan pasang ngrok sesuai OS. |
| Andronix di Android | Bukan Docker di Andronix | Windows/host yang menjalankan Docker | Andronix memakai PRoot; Docker tidak didukung di sana. Ngrok di Andronix hanya berguna untuk meneruskan layanan yang memang berjalan dan dapat dijangkau dari lingkungan Andronix. |

Untuk VendGuard yang berjalan di Docker Desktop Windows, jalankan ngrok di Windows juga. Perintah `ngrok http http://127.0.0.1:8787` harus dijalankan pada host yang sama dengan gateway. `127.0.0.1` di Andronix menunjuk ke lingkungan Android/Andronix, bukan ke Windows, sehingga tidak akan mencapai gateway Windows.

Jika hanya ingin memasang agen ngrok di Andronix, gunakan distro ARM64 yang sesuai dengan perangkat, unduh binary Linux ARM64 dari [halaman resmi ngrok untuk Raspberry Pi/Linux ARM64](https://ngrok.com/download/raspberry-pi), lalu jalankan `ngrok config add-authtoken` dan `ngrok http <port-lokal>`. Perintah itu hanya mengekspos layanan pada port yang bisa diakses dari Andronix; itu tidak menjalankan stack VendGuard. Jangan mencoba memasang Docker di Andronix/PRoot karena lingkungan tersebut tidak menyediakan dukungan kernel yang dibutuhkan.

## 1. Jalankan VendGuard lokal

Buka Docker Desktop dan PowerShell. Gunakan proyek dan `.env` yang sudah ada. Jika pemasangan masih baru, selesaikan [setup lokal](CONFIGURATION.md) dulu. Pakai kata sandi akun VendGuard yang kuat dan unik sebelum mengaktifkan URL internet.

```powershell
Set-Location 'D:\fastmart vanguard\VendGuard-2.0'
$vg = @('-f', 'docker-compose.yml', '-f', 'docker-compose.local.yml')
docker compose @vg up -d --wait
docker compose @vg ps
```

Pastikan `postgres`, `backend`, dan `admin` berstatus `healthy`. Biarkan `BACKEND_INTERNAL_URL=http://backend:8080`. `LOCAL_API_BIND` cukup `127.0.0.1` jika seluruh koneksi Android memakai tunnel. Pertahankan IP LAN yang sudah dipakai jika masih ada perangkat yang mengakses backend lewat LAN.

## 2. Siapkan gateway lokal untuk ngrok

Jalankan blok PowerShell berikut. Ini membuat konfigurasi Caddy khusus ngrok di folder sementara, lalu menjalankan container yang hanya dapat diakses dari komputer yang sama melalui `127.0.0.1:8787`. Port tersebut dapat diganti jika sudah terpakai. Jika proyek Docker menggunakan nama selain `vendguard`, sesuaikan `vendguard_internal` dengan nama jaringan yang tampil pada `docker network ls`.

```powershell
$ngrokGateway = Join-Path $env:TEMP 'vendguard-ngrok.Caddyfile'
@'
:8080 {
    @device path /api/v1/device/* /health/*
    handle @device {
        reverse_proxy backend:8080
    }

    handle {
        reverse_proxy admin:3000 {
            header_up X-Forwarded-Proto https
        }
    }
}
'@ | Set-Content -LiteralPath $ngrokGateway -Encoding ascii

docker run -d --rm --name vendguard-ngrok-gateway `
  --network vendguard_internal `
  --publish '127.0.0.1:8787:8080' `
  --mount "type=bind,source=$ngrokGateway,target=/etc/caddy/Caddyfile,readonly" `
  caddy:2.10-alpine

curl.exe -fsS http://127.0.0.1:8787/health/ready
curl.exe -fsS -o NUL -w 'Dashboard HTTP %{http_code}\n' http://127.0.0.1:8787/login
```

Hasil yang diharapkan adalah `{"status":"ready"}` dan `Dashboard HTTP 200`. Gateway memberi tahu Next.js bahwa akses publik memakai HTTPS sehingga cookie login diberi atribut `Secure`. Untuk login lokal biasa, gunakan port admin `3000` atau port yang sudah diatur pada `.env`. [Dokumentasi reverse proxy Caddy](https://caddyserver.com/docs/caddyfile/directives/reverse_proxy)

## 3. Pasang ngrok dan mulai tunnel HTTPS

1. Buat akun ngrok, catat **Dev Domain** dari dashboard ngrok, lalu salin **Authtoken** untuk komputer ini. Simpan token hanya di konfigurasi agen dan jangan bagikan lewat chat atau `.env` VendGuard. [Unduh ngrok untuk Windows](https://ngrok.com/download/windows) · [Dashboard ngrok](https://dashboard.ngrok.com/)
2. Pasang ngrok dengan PowerShell. Jika `ngrok` belum ditemukan setelah instalasi, buka PowerShell baru.

   ```powershell
   winget install ngrok -s msstore
   ngrok version
   ngrok config add-authtoken 'GANTI_DENGAN_AUTHTOKEN_ANDA'
   ngrok config check
   ```

3. Simpan pembatasan percobaan login berikut. Aturan contoh ini membatasi `POST /api/auth/login` hingga 10 permintaan per menit per IP. Heartbeat, enrollment, dan aliran video memakai rute lain. [Contoh rate limit ngrok](https://ngrok.com/docs/gateway/traffic-policy/examples/rate-limit-requests)

   ```powershell
   $ngrokPolicy = Join-Path $env:TEMP 'vendguard-ngrok-policy.yml'
   @'
   on_http_request:
     - expressions:
         - "req.method == 'POST' && req.url.path == '/api/auth/login'"
       actions:
         - type: rate-limit
           config:
             name: VendGuard login per IP
             algorithm: sliding_window
             capacity: 10
             rate: 60s
             bucket_key:
               - conn.client_ip
   '@ | Set-Content -LiteralPath $ngrokPolicy -Encoding ascii
   ```

4. Ganti URL contoh dengan **URL HTTPS Dev Domain** dari akun sendiri. Biarkan terminal ini terbuka selama akses jarak jauh diperlukan. Opsi `--inspect=false` menonaktifkan inspeksi HTTP di agen lokal.

   ```powershell
   $publicUrl = 'https://GANTI-DENGAN-DOMAIN-ANDA.ngrok-free.app'
   ngrok http 'http://127.0.0.1:8787' --url $publicUrl --inspect=false --traffic-policy-file $ngrokPolicy
   ```

Domain pengembangan gratis terikat ke akun dan dapat dipakai ulang saat agen dimulai kembali. Gunakan alamat yang benar-benar tampil pada baris **Forwarding**. [Dokumentasi CLI ngrok](https://ngrok.com/docs/gateway/agent/cli) · [Batas paket gratis](https://ngrok.com/docs/pricing-limits/free-plan-limits)

## 4. Uji dashboard dan Android dari jaringan lain

1. Dari perangkat lain, matikan Wi-Fi kantor atau pakai data seluler. Buka `https://DOMAIN-ANDA/health/ready`. Jika layar peringatan ngrok muncul, pilih **Visit Site** setelah memastikan domainnya benar. Respons yang diharapkan `{"status":"ready"}`. [Peringatan browser ngrok](https://ngrok.com/docs/faq/browser-warning)
2. Buka `https://DOMAIN-ANDA/login` dan masuk dengan akun VendGuard. Gunakan domain HTTPS yang sama selama membuka dashboard dan sesi remote.
3. Jika operator saja yang berada di luar jaringan, Android yang sudah terdaftar boleh tetap memakai URL LAN selama perangkat bisa mencapai komputer Docker. Untuk perangkat baru yang juga berada di luar jaringan, buat kode enrollment lalu masukkan URL HTTPS ngrok pada kolom **Base URL VendGuard**. Masukkan domain lengkap dengan `https://`, tanpa `/login` atau `/api/v1`.
4. Jika demo Android sudah terdaftar pada URL LAN, pasang APK terbaru dan buka aplikasi. Ganti **Base URL VendGuard** dengan URL HTTPS ngrok milikmu, pilih **Simpan Base URL**, lalu **Periksa dan simpan**. Pakai tunnel yang menuju server VendGuard dan database yang sama. Setelah perangkat terverifikasi, aplikasi menyimpan alamat baru dan menyambungkan kembali agen dengan identitas yang sama. Jika pemeriksaan gagal, alamat lama tetap tersimpan. Untuk pindah ke deployment dengan database lain, daftarkan unit ulang melalui alur provisioning.
5. Pastikan perangkat tampil **Online**. Buka **Remote kiosk**, minta sesi layar, lalu setujui dialog berbagi layar Android. Uji gambar dan input dari jaringan berbeda. Mulai dengan **420p** atau **720p** untuk mengukur koneksi seluler.

Paket gratis cocok untuk pilot singkat. Periksa jumlah permintaan dan kuota transfer di akun ngrok karena polling perangkat dan video memakai kuota meski operator tidak sedang mengklik. Untuk penggunaan rutin, lihat [deployment cloud dengan HTTPS](CONFIGURATION.md#5-jalankan-di-cloud-dengan-https). [Kuota ngrok](https://ngrok.com/docs/pricing-limits/free-plan-limits)

## Jika gagal terhubung

| Gejala | Yang diperiksa |
|---|---|
| ngrok melaporkan upstream gagal | Jalankan `curl.exe -fsS http://127.0.0.1:8787/health/ready`. Periksa `docker logs vendguard-ngrok-gateway` dan pastikan target ngrok memakai port `8787`. |
| Dashboard muncul tetapi health memberi 404 | Tunnel mungkin diarahkan langsung ke Next.js. Gunakan gateway Caddy yang meneruskan `/health/*` dan `/api/v1/device/*` ke Go. |
| Login kembali ke halaman login | Buka URL publik lewat HTTPS, cek batas login bila menerima `429`, dan gunakan akun VendGuard yang sudah ada di database. |
| Android tetap offline | Pastikan perangkat bisa membuka `/health/ready` dari jaringannya. Cek URL dasar HTTPS yang tersimpan, kode enrollment, lalu pantau log `backend` dari `docker compose @vg logs --tail 100 backend`. |
| Video tersendat atau tunnel berhenti | Cek pemakaian kuota ngrok, koneksi internet kedua sisi, dan apakah PC masuk mode tidur. |

## Hentikan akses publik

Tekan `Ctrl+C` pada terminal ngrok. Jika gateway juga sudah selesai dipakai, hentikan container tersebut. Stack dan database VendGuard tetap berjalan.

```powershell
docker stop vendguard-ngrok-gateway
```
