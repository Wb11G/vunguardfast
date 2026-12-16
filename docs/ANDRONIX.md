# VendGuard di Andronix tanpa Docker

Panduan ini menjalankan PostgreSQL, backend Go, dashboard Next.js, Caddy, dan ngrok langsung di Ubuntu Andronix. Tidak ada Docker container. Jalur ini untuk uji coba; Andronix harus tetap berjalan dan Android dapat menghentikan proses latar belakang.

## Prasyarat

- Andronix Ubuntu 26.04 pada perangkat ARM64.
- Proyek VendGuard sudah diekstrak di folder home, misalnya `~/vunguardfast-Development`.
- Paket Dev Pack Andronix `go`, `node`, dan `db`.
- ngrok sudah dipasang dan akun ngrok memiliki Authtoken.

Tambahkan Dev Pack jika belum ada:

```sh
sudo andronix pack add go node db
```

Dev Pack `db` menyediakan helper PostgreSQL khusus Andronix. Gunakan helper tersebut; jangan jalankan `initdb`, `pg_createcluster`, atau service systemd secara manual di PRoot.

## 1. Siapkan PostgreSQL

```sh
sudo andronix-postgres start
sudo andronix-postgres status
psql -c 'select current_user, current_database();'
```

Pada start pertama, helper membuat cluster, role PostgreSQL, dan database dengan nama pengguna Linux saat ini. Backend VendGuard membuat tabel saat dijalankan. Jika `psql` gagal, cek status dengan `sudo andronix-postgres status` dan ikuti [dokumentasi PostgreSQL Dev Pack Andronix](https://docs.andronix.app/use/dev-packs#postgresql).

## 2. Siapkan pnpm dan Caddy

Proyek mengunci pnpm `10.15.0` di `package.json`. Dari folder admin, jalankan Corepack langsung:

```sh
cd "$HOME/vunguardfast-Development/admin"
corepack pnpm --version
```

Jika `corepack` tidak tersedia:

```sh
npm install --global pnpm@10.15.0
pnpm --version
```

Unduh binary Caddy ARM64 resmi. Ini menghindari pemasangan service systemd yang tidak digunakan di Andronix:

```sh
curl -fsSL 'https://caddyserver.com/api/download?os=linux&arch=arm64' -o "$HOME/caddy"
chmod 700 "$HOME/caddy"
"$HOME/caddy" version
```

Jalankan binary ini langsung dengan konfigurasi di bawah; tidak perlu memasangnya sebagai service. [Panduan binary statis Caddy](https://caddyserver.com/docs/install#static-binaries)

## 3. Jalankan backend Go

Buka terminal Andronix baru. Pastikan PostgreSQL Dev Pack berstatus aktif. Database dan role default Dev Pack memakai nama pengguna Linux saat ini.

```sh
cd "$HOME/vunguardfast-Development/backend"
export PGHOST=/var/run/postgresql
export PGPORT=5432
export PGDATABASE="$(id -un)"
export PGUSER="$(id -un)"
export PGSSLMODE=disable
export LISTEN_HOST=127.0.0.1
export PORT=8080
export JWT_SECRET="$(openssl rand -hex 32)"
export BOOTSTRAP_ADMIN_USERNAME=admin
read -rsp 'Password admin awal (12-72 karakter): ' BOOTSTRAP_ADMIN_PASSWORD; echo
export BOOTSTRAP_ADMIN_PASSWORD
go run .
```

Biarkan terminal ini terbuka. Backend membuat skema VendGuard saat startup. Kunci JWT berlaku untuk sesi shell ini; bila backend dijalankan ulang di sesi baru, buat kunci baru dan login kembali.

## 4. Jalankan dashboard Next.js

Buka terminal Andronix baru:

```sh
cd "$HOME/vunguardfast-Development/admin"
export BACKEND_INTERNAL_URL=http://127.0.0.1:8080
corepack pnpm install --frozen-lockfile
corepack pnpm dev --hostname 127.0.0.1 --port 3000
```
cd /home/agent/Documents/fastremote/vunguardfast/admin

rm -rf .next

export BACKEND_INTERNAL_URL=http://127.0.0.1:8080

corepack pnpm dev --webpack --hostname 127.0.0.1 --port 3000

Mode `dev` cocok untuk percobaan awal tanpa membuat build produksi. Biarkan terminal ini terbuka.

Jika error gunakan mode prod di next jsnya
cd /home/agent/Documents/fastremote/vunguardfast/admin

rm -rf .next

export BACKEND_INTERNAL_URL=http://127.0.0.1:8080
export NEXT_TELEMETRY_DISABLED=1

corepack pnpm exec next build --webpack

seteleh itu jalankan 
corepack pnpm exec next start \
  --hostname 127.0.0.1 \
  --port 3000

## 5. Satukan dashboard dan API melalui Caddy

Buka terminal baru di folder utama proyek:

```sh
cd "$HOME/vunguardfast-Development"
cat > Caddyfile.andronix <<'EOF'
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
EOF

"$HOME/caddy" validate --config ./Caddyfile.andronix
"$HOME/caddy" run --config ./Caddyfile.andronix
```
jika error https
cd /home/agent/Documents/fastremote/vunguardfast

cp Caddyfile.andronix Caddyfile.andronix.bak

cat > Caddyfile.andronix <<'EOF'
{
    admin off
    auto_https off
}

http://:8787 {
    bind 127.0.0.1

    log

    @device path /api/v1/device/* /health /health/*

    handle @device {
        reverse_proxy 127.0.0.1:8080
    }

    handle {
        reverse_proxy 127.0.0.1:3000 {
            header_up X-Forwarded-Proto https
        }
    }
}
EOF

caddy fmt --overwrite Caddyfile.andronix

caddy validate --config Caddyfile.andronix --adapter caddyfile && \
caddy run --config Caddyfile.andronix --adapter caddyfile

Caddy meneruskan `/api/v1/device/*` dan `/health/*` ke Go. Halaman dashboard dan rute admin lainnya diteruskan ke Next.js. Next.js memakai `BACKEND_INTERNAL_URL` untuk berbicara dengan backend, sedangkan header HTTPS dari Caddy membuat cookie login memiliki atribut `Secure`.

Di terminal lain, uji gateway:

```sh
curl -fsS http://127.0.0.1:8787/health/ready
curl -I http://127.0.0.1:8787/login
```

Health check diharapkan mengembalikan `{"status":"ready"}`; halaman login seharusnya memberi HTTP 200. Jangan lanjut ke tunnel sebelum backend dan dashboard berjalan.

## 6. Buka satu tunnel ngrok

Tambahkan Authtoken langsung di terminal Andronix. Jangan kirim token lewat chat atau menyimpannya di source proyek:

```sh
ngrok config add-authtoken 'TEMPEL_AUTHTOKEN_DI_TERMINAL'
```

Mulai satu tunnel ke Caddy:

```sh
ngrok http 127.0.0.1:8787 --inspect=false
```

Jika akun menyediakan Dev Domain tetap, tambahkan `--url https://DOMAIN-ANDA.ngrok-free.app`. Gunakan URL HTTPS ngrok untuk dashboard dan [properti build `vendguardBaseUrl` di Android](CONFIGURATION.md#3-hubungkan-android). Jangan tambahkan `/login` atau `/api/v1`. [Dokumentasi endpoint ngrok](https://ngrok.com/docs/gateway/agent/cli).

## Keamanan dan batasan

- Ganti password admin awal dengan password unik sebelum membuka tunnel.
- Database, Go, dan Next.js hanya bind ke localhost. Jangan membuka port PostgreSQL `5432`, backend `8080`, atau dashboard `3000` langsung ke internet.
- Ngrok dan Andronix harus tetap berjalan. Android dapat menghentikan aplikasi latar belakang atau membatasi jaringan saat hemat baterai.
- Hentikan tunnel, Caddy, Next.js, dan backend dengan `Ctrl+C` di terminal masing-masing. PostgreSQL Dev Pack dapat dihentikan dengan `sudo andronix-postgres stop`.
- Untuk penggunaan rutin, pindahkan stack ke host yang selalu aktif dan siapkan backup serta pemantauan.
