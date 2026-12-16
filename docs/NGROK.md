# Akses VendGuard dari internet dengan ngrok

Gunakan panduan ini untuk uji dari luar Wi-Fi tanpa membuka port di router. Host yang menjalankan VendGuard dan agen ngrok harus tetap menyala, terhubung ke internet, dan tidak masuk mode tidur.

Satu URL HTTPS melayani dashboard dan Android. Caddy meneruskan `/api/v1/device/*` serta `/health/*` ke backend Go. Halaman dashboard dan API browser diteruskan ke Next.js. PostgreSQL dan ADB tetap di luar tunnel.

## Pilih tempat menjalankan ngrok

| Lingkungan | Menjalankan stack VendGuard | Menjalankan ngrok | Catatan |
|---|---|---|---|
| Windows | Docker Compose atau native Go/Node/PostgreSQL | Windows | Langkah Docker ada di bawah; konfigurasi native ada di [panduan konfigurasi](CONFIGURATION.md#6-jalankan-tanpa-docker). |
| macOS | Docker Compose atau native Go/Node/PostgreSQL | macOS | Gunakan Terminal dan ngrok CLI macOS; gateway Caddy tetap menyatukan dashboard dan API. |
| Linux | Docker Compose atau native Go/Node/PostgreSQL | Linux | Gunakan shell distro; gateway Caddy tetap menyatukan dashboard dan API. |
| Andronix di Android | Go, Next.js, dan PostgreSQL Dev Pack native | Andronix | Ikuti [panduan Andronix tanpa Docker](ANDRONIX.md); Caddy menyatukan frontend dan API pada satu port untuk satu tunnel. |

Untuk VendGuard yang berjalan di Docker Desktop Windows, jalankan ngrok di Windows juga. Perintah `ngrok http http://127.0.0.1:8787` harus dijalankan pada host yang sama dengan gateway. `127.0.0.1` di Andronix menunjuk ke lingkungan Android/Andronix, bukan ke Windows, sehingga tidak akan mencapai gateway Windows.

Andronix memakai PRoot sehingga Docker tidak digunakan. Dev Pack Andronix menyediakan Go, Node.js, dan PostgreSQL beserta helper database; Caddy dan ngrok berjalan sebagai proses biasa. Lihat [panduan lengkap menjalankan stack Andronix tanpa Docker](ANDRONIX.md). PostgreSQL Dev Pack menggunakan helper karena layanan systemd standar tidak tersedia di Andronix. [Dokumentasi Dev Pack](https://docs.andronix.app/use/dev-packs#postgresql)

## Satu tunnel untuk stack native di Windows, macOS, dan Linux

Jalankan backend dan dashboard native mengikuti [konfigurasi tanpa Docker](CONFIGURATION.md#6-jalankan-tanpa-docker). Andronix memakai [panduan khususnya](ANDRONIX.md), yang juga menjalankan Caddy dan ngrok native.

Pasang Caddy dan ngrok pada host yang sama dengan backend/admin. Gunakan paket resmi OS atau binary statis Caddy; pada macOS dapat memakai `brew install caddy`. [Metode instalasi Caddy](https://caddyserver.com/docs/install) dan [unduhan ngrok](https://ngrok.com/download).

Simpan konfigurasi berikut sebagai `Caddyfile.ngrok` di folder proyek pada semua OS:

```caddyfile
{
    admin off
}

127.0.0.1:8787 {
    @device path /api/v1/device/* /health/*
    handle @device {
        reverse_proxy 127.0.0.1:8080
    }

    handle {
        reverse_proxy 127.0.0.1:3000 {
            header_up X-Forwarded-Proto https
        }
    }
}
```

Jalankan Caddy di terminal tersendiri. Perintah ini sama untuk PowerShell, macOS, dan Linux jika Caddy ada di `PATH`:

```sh
caddy validate --config Caddyfile.ngrok
caddy run --config Caddyfile.ngrok
```

Di terminal lain, masukkan Authtoken sekali saja, lalu buka satu endpoint ngrok ke Caddy:

```sh
ngrok config add-authtoken 'AUTHTOKEN_DI_TERMINAL'
ngrok http 127.0.0.1:8787 --inspect=false
```

Gunakan URL HTTPS yang tampil untuk dashboard dan Base URL Android. Jangan buka port `3000`, `5432`, atau `8080` ke internet. Jika memakai Dev Domain tetap, tambahkan `--url https://DOMAIN-ANDA.ngrok-free.app` pada perintah ngrok. Perintah ngrok dan flag `--url` mengikuti [CLI resmi](https://ngrok.com/docs/gateway/agent/cli).

## 1. Jalankan VendGuard lokal di Windows (Docker Compose)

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
3. Jika operator saja yang berada di luar jaringan, Android yang sudah terdaftar boleh tetap memakai URL LAN selama perangkat bisa mencapai komputer Docker. Untuk perangkat baru yang juga berada di luar jaringan, [build APK dengan properti `vendguardBaseUrl`](CONFIGURATION.md#3-hubungkan-android) berisi URL HTTPS ngrok lalu gunakan kode pendaftaran. Masukkan domain lengkap dengan `https://`, tanpa `/login` atau `/api/v1`.
4. Jika demo Android sudah terdaftar pada URL LAN, pasang APK dengan alamat ngrok yang baru dan buka aplikasi. Pilih **Terapkan konfigurasi build**, lalu **Periksa dan simpan**. Pakai tunnel yang menuju server VendGuard dan database yang sama. Setelah perangkat terverifikasi, aplikasi menyimpan alamat baru dan menyambungkan kembali agen dengan identitas yang sama. Jika pemeriksaan gagal, alamat lama tetap tersimpan. Untuk pindah ke deployment dengan database lain, daftarkan unit ulang melalui alur provisioning.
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
