# Deployment dan Hardening VendGuard 2.0

Panduan cloud utama di halaman ini memakai Docker Compose pada Linux. Untuk stack native tanpa Docker di Andronix, gunakan [panduan Andronix](ANDRONIX.md). Di Windows dan macOS gunakan Docker Compose lokal untuk uji coba, atau proses native dari [panduan konfigurasi](CONFIGURATION.md); untuk uji akses publik satu endpoint, lihat [panduan ngrok](NGROK.md).

## Topologi cloud

Caddy adalah satu-satunya service yang dipublikasikan di konfigurasi cloud. Rute perangkat dan health diteruskan ke backend Go. Halaman admin menuju Next.js. PostgreSQL, Go, dan Next.js terhubung lewat jaringan Docker.

## Firewall

Inbound:

- TCP 80 untuk challenge dan redirect HTTPS.
- TCP/UDP 443 untuk HTTPS.
- SSH hanya dari IP administrasi atau VPN.

Tolak akses publik ke 3000, 5432, 8080, 5037, 5555, dan seluruh port debug/vendor.

## Secret

- Jangan commit `.env`.
- Gunakan nilai berbeda per environment.
- JWT secret minimal 32 byte acak.
- Password bootstrap hanya dipakai membuat akun pertama; rotasi akun melalui prosedur operasional.
- Batasi permission file secret.
- Untuk platform cloud, gunakan secret manager dan inject saat container start.

## TLS

Caddy menggunakan domain dari `DOMAIN` dan memperoleh sertifikat publik otomatis. DNS harus sudah menunjuk host. HSTS aktif. Untuk staging tanpa DNS publik, gunakan CA internal terkontrol dan instal trust hanya pada perangkat uji.

## Backup

Backup minimal:

- `pg_dump --format=custom` harian;
- snapshot volume terenkripsi;
- retensi harian, mingguan, dan bulanan;
- uji restore berkala ke database terpisah.

Jangan menganggap volume Docker sebagai backup.

## Logging dan audit

Log aplikasi ditulis ke stdout. Kirim ke platform log terpusat, atur retensi, dan lindungi akses. Audit database mencatat login, pembuatan inventaris, kode enrollment, akun, antrean aksi, enrollment perangkat, dan hasil aksi.

## Upgrade

1. Backup database.
2. Build image dengan tag immutable.
3. Uji migrasi di staging.
4. Jalankan `docker compose ... config`.
5. Pull/build image baru.
6. Recreate satu service tanpa menghapus volume.
7. Periksa health dan audit.

Backend Go memakai skema awal PostgreSQL yang sama dengan VendGuard 2.0 lama. Pertahankan volume dan kredensial database. Lihat prosedur [migrasi dan konfigurasi](CONFIGURATION.md) sebelum mengganti image.

## Checklist pilot

- DNS, TLS, dan waktu sistem benar.
- Hanya port 80/443 terbuka.
- Secret bukan nilai contoh.
- Backup dan restore teruji.
- Akun menggunakan role minimum.
- Enrollment code singkat umur dan sedikit pemakaian.
- Satu perangkat diuji dari jaringan toko yang berbeda.
- Force-stop, restart, kehilangan jaringan, dan token salah diuji.
- Reboot diuji hanya pada hardware Device Owner yang disetujui.
- Tidak ada ADB publik atau akun root dalam jalur produksi.

Untuk pilot, batasi akses admin melalui VPN atau pembatasan jaringan pada jalur masuk. Sebelum membuka admin ke Internet, siapkan pembatasan laju login dan pemantauan percobaan autentikasi. Provisioning dan peran pada versi ini berlaku untuk satu armada dalam satu deployment.

