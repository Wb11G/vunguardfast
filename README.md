# VendGuard 2.0

VendGuard 2.0 mengelola aplikasi kiosk dan vending pada Android 7.0 atau lebih baru. Sistem menggunakan backend Go, admin Next.js, PostgreSQL, dan SDK Kotlin Android dengan demo XML dan Compose. Docker Compose tersedia untuk setup lokal/cloud; untuk menjalankan seluruh stack langsung di Andronix tanpa Docker, ikuti [panduan Andronix](docs/ANDRONIX.md). Lihat [panduan konfigurasi lengkap](docs/CONFIGURATION.md) untuk setup Windows, LAN, cloud HTTPS, atau pindah dari backend lama.

Tampilan Fastmart aktif secara bawaan di admin web dan kedua aplikasi Android. Lihat [hasil audit dan screenshot](docs/AUDIT-UI-FASTMART.md) serta [konfigurasi URL saat build](docs/CONFIGURATION.md#3-hubungkan-android).

## Jalur cepat menurut platform

| Platform | Jalur menjalankan server | Panduan |
|---|---|---|
| Windows | Docker Compose atau proses native PowerShell | [Konfigurasi](docs/CONFIGURATION.md) dan [ngrok](docs/NGROK.md) |
| macOS | Docker Compose atau proses native di Terminal | [Konfigurasi](docs/CONFIGURATION.md) dan [ngrok](docs/NGROK.md) |
| Linux | Docker Compose atau proses native di shell | [Konfigurasi](docs/CONFIGURATION.md) dan [deployment](docs/DEPLOYMENT.md) |
| Andronix/Android ARM64 | Native tanpa Docker: PostgreSQL Dev Pack, Go, Next.js, Caddy, dan ngrok | [Panduan Andronix](docs/ANDRONIX.md) |

Petunjuk build APK berlaku di Windows, macOS, atau Linux yang memiliki JDK 17 dan Android SDK. Andronix digunakan untuk server native; build Android besar dilakukan di komputer pengembangan.

Konfigurasi standar mengelola tindakan yang didaftarkan aplikasi host. Untuk mengendalikan satu unit kiosk melalui bingkai dashboard, gunakan [kontrol scrcpy opsional](docs/SCRCPY_DASHBOARD.md) setelah perangkat mengotorisasi kunci ADB di jaringan privat.

Untuk pemulihan setelah uninstall, diagnosa eMMC, jembatan data sensor FASTMART, dan status dukungan kamera, lihat [panduan perangkat dan sensor](docs/RECOVERY-DIAGNOSTICS-MACHINE-VIDEO.md).

## Yang tersedia

- Enrollment per instalasi dengan kode terbatas pemakaian dan kedaluwarsa.
- Registrasi tersimpan dipakai kembali saat aplikasi dibuka. Setelah uninstall, mesin tetap tercatat offline; admin dapat membuat kode pemulihan sekali pakai yang merotasi token dan memakai ulang identitas perangkat.
- Token perangkat acak yang hanya disimpan sebagai hash di backend.
- Penyimpanan registrasi Android terenkripsi dengan Android Keystore.
- Heartbeat dan telemetri RAM, storage, baterai, suhu baterai, model, dan versi Android.
- Diagnostik eMMC manual berbasis sysfs untuk perangkat yang menyediakan data; perangkat non-root/OEM yang tidak membuka data ditampilkan `–`, tanpa perkiraan palsu.
- SDK menerima snapshot suhu/pintu dari callback host FASTMART yang sudah berjalan; VendGuard tidak membuat pembacaan serial atau perintah vending baru.
- Allowlist tindakan aplikasi: layar pemeliharaan terlihat, refresh status, dan reboot Device Owner.
- Reboot memakai API resmi DevicePolicyManager dan hanya diiklankan jika aplikasi sudah menjadi Device Owner.
- Layar pemeliharaan yang terlihat, dapat ditutup, dan berakhir otomatis.
- Layar langsung di dashboard lokal atau HTTPS cloud, dengan persetujuan MediaProjection untuk setiap sesi.
- Kontrol scrcpy opsional di detail perangkat untuk akun operator atau admin, melalui ADB yang sudah diotorisasi.
- Inventaris toko, lokasi, perangkat, status online, metrik, akun, RBAC, dan audit.
- PostgreSQL dengan inisialisasi skema dari backend Go.
- Docker Compose untuk lokal dan cloud, serta Caddy untuk HTTPS otomatis.

## Arsitektur

```text
Android host app
  └─ VendGuard SDK ── HTTPS/JSON ── Go API ── PostgreSQL
                                           └── Next.js admin
                                                    └── operator browser
```

Pada konfigurasi standar, SDK Android memulai koneksi keluar dan operator dapat mengantrekan tindakan yang diiklankan aplikasi host. Pada konfigurasi scrcpy opsional, layanan internal Docker menghubungi endpoint ADB privat yang telah dikaitkan dengan satu unit VendGuard. Sesi layar dan input browser memakai pintu dashboard yang sama.

## Struktur monorepo

```text
android/
  vendguard-sdk/   library AAR min API 24
  demo-xml/        demo Views/XML
  demo-compose/    demo Jetpack Compose
backend/           Go, net/http, pgx, PostgreSQL
admin/             Next.js App Router dan proxy sesi HttpOnly
infra/             konfigurasi Caddy
docs/              kontrak API, integrasi, deployment, status
docker-compose.yml
docker-compose.local.yml
docker-compose.cloud.yml
```

## Prasyarat

Untuk jalur Docker lokal:

- Docker Engine/Desktop dengan Docker Compose v2.
- Port 3000, 5432, dan 8080 tersedia.

Untuk build tanpa Docker:

- JDK 17.
- Android SDK Platform 36 dan Build Tools 36 untuk proyek Android.
- Node.js 22 dan pnpm 10.15 untuk admin.
- Go 1.26+ dan PostgreSQL 17 untuk backend. Container memakai Go 1.27.4.

## Menjalankan lokal dengan Docker

1. Salin konfigurasi contoh.

   Windows PowerShell:

   ```powershell
   if (-not (Test-Path -LiteralPath .env)) { Copy-Item .env.example .env }
   ```

   Linux atau macOS:

   ```bash
   test -e .env || cp .env.example .env
   ```

2. Edit `.env`. Ganti semua nilai contoh. Gunakan minimal 32 byte acak untuk `JWT_SECRET`, password database yang unik, dan password bootstrap admin minimal 12 karakter.

3. Validasi konfigurasi dan jalankan layanan.

   ```bash
   docker compose -f docker-compose.yml -f docker-compose.local.yml config --quiet
   docker compose -f docker-compose.yml -f docker-compose.local.yml up --build
   ```

4. Buka `http://localhost:3000`. Pada database baru, gunakan kredensial bootstrap. Pada database yang sudah punya admin aktif, login dengan akun yang tersimpan di database.

5. Pilih alur pendaftaran di web admin.

   - **Setup awal** untuk mesin tanpa toko dan lokasi. Buat kode sekali pakai, daftarkan perangkat di Android lalu tentukan lokasi saat pemasangan. Mesin tampil sebagai **Belum ditempatkan** hingga lokasi dipilih.
   - **Toko & lokasi** untuk mesin yang sudah memiliki tujuan. Buat toko, lokasi, lalu kode enrollment dengan masa berlaku dan batas pemakaian.
   - Salin kode saat ditampilkan. Untuk memeriksa kapasitas dan laporan eMMC seluruh mesin, buka **Penyimpanan**. Lihat [panduan setup awal dan kesehatan penyimpanan](docs/SETUP-AWAL-PENYIMPANAN.md).

6. Untuk menghentikan stack:

   ```bash
   docker compose -f docker-compose.yml -f docker-compose.local.yml down
   ```

Jangan menambahkan opsi volume removal saat data PostgreSQL masih diperlukan.

## Build Android

Masukkan URL dasar server milik organisasi saat build. Dari folder `android` gunakan misalnya `.\gradlew.bat "-PvendguardBaseUrl=https://kiosk.example.com" :demo-compose:assembleDebug :demo-xml:assembleDebug` setelah mengganti domain contoh. Pengaturan ini berlaku untuk kedua demo standar. Layar pendaftaran hanya meminta nama mesin dan kode.

Di Windows:

```powershell
cd android
.\gradlew.bat testDebugUnitTest assembleDebug
```

Di Linux atau macOS:

```bash
cd android
sh ./gradlew testDebugUnitTest assembleDebug
```

Hasil utama:

- `android/demo-xml/build/outputs/apk/debug/demo-xml-debug.apk`
- `android/demo-compose/build/outputs/apk/debug/demo-compose-debug.apk`
- `android/vendguard-sdk/build/outputs/aar/vendguard-sdk-debug.aar`

Alamat backend untuk emulator Android adalah `http://10.0.2.2:8080`. Untuk perangkat fisik, atur `LOCAL_API_BIND` ke IP LAN komputer dan gunakan IP itu di Android, misalnya `http://192.168.1.20:8080`. HTTP hanya untuk build debug di LAN tepercaya. Build release memakai HTTPS.

### Menerbitkan AAR lokal

```powershell
cd android
.\gradlew.bat :vendguard-sdk:publishReleasePublicationToLocalVendGuardRepository
```

Artefak Maven dibuat di `android/vendguard-sdk/build/repository`. Untuk produksi, pindahkan artefak ke repositori Maven privat dan gunakan checksum serta kontrol akses.

### Pemakaian SDK ringkas

```kotlin
val enrollment = VendGuardEnrollment(
    applicationContext,
    VendGuardConfig("https://vendguard.example.com"),
)

val registration = enrollment.register(
    VendGuardProfile("Vending Lobby A"),
    enrollmentCode,
    setOf(
        VendGuardActionType.OPEN_MAINTENANCE,
        VendGuardActionType.REFRESH_STATUS,
    ),
)

val agent = VendGuardAgent(
    applicationContext,
    registration,
    mapOf(
        VendGuardActionType.OPEN_MAINTENANCE to {
            VendGuardMaintenanceScreen.open(
                applicationContext,
                "Pemeriksaan oleh operator.",
                timeoutSeconds = 60,
            )
            VendGuardActionResult.success("Layar pemeliharaan dibuka")
        },
        VendGuardActionType.REFRESH_STATUS to {
            VendGuardActionResult.success("Status diperbarui")
        },
    ),
)
agent.start(applicationScope)
```

Semua aksi yang didaftarkan saat enrollment harus memiliki handler. Agen berjalan selama proses aplikasi dan scope host masih aktif. Untuk kiosk unattended, integrasikan lifecycle agent dengan proses kiosk utama, kebijakan autostart resmi, atau layanan OEM/EMM yang sesuai.

## Reboot Device Owner

Reboot tersedia mulai API 24 melalui `DevicePolicyManager.reboot()`. VendGuard tidak mencoba root, `su`, shell, atau perintah vendor yang tidak terdokumentasi.

Sebelum aksi diiklankan:

1. perangkat harus milik organisasi dan berada dalam kondisi provisioning;
2. aplikasi host harus dipasang sebagai Device Owner melalui alur Android Enterprise yang didukung, misalnya QR provisioning, zero-touch, NFC, atau EMM;
3. komponen admin adalah `com.vendguard.sdk.device.VendGuardDeviceAdminReceiver` di dalam package aplikasi host;
4. lakukan enrollment VendGuard setelah provisioning agar allowlist server mencerminkan kemampuan Device Owner.

Reboot dapat ditolak sistem saat perangkat tidak memenuhi syarat, termasuk ketika ada panggilan aktif. Detail provisioning ada di [docs/ANDROID_INTEGRATION.md](docs/ANDROID_INTEGRATION.md).

## Berbagi layar

Panel **Remote kiosk** menampilkan seluruh layar perangkat dengan rasio gambar asli, viewport gelap, tombol perbesar, serta toolbar **Home**, **Back**, **Recent**, volume, **Lock**, dan **Reboot** seperti referensi `remote-1.zip`. Tombol perangkat memerlukan sesi layar aktif dan layanan aksesibilitas VendGuard yang diaktifkan saat setup; Reboot memerlukan Device Owner. Pada demo XML atau Compose, daftarkan perangkat dan pilih **Aktifkan navigasi dari web** sekali. Aksi **Beranda aplikasi**, **Kembali aplikasi**, dan **Diagnostik** berada di panel kanan dan dapat dijalankan tanpa sesi layar. Agen memeriksa antrean setiap 2 detik dengan heartbeat sebagai cadangan.

Pilih kualitas **420p**, **720p**, atau **1080p** dan target **30/60 FPS** sebelum meminta sesi layar. Pada browser yang mendukung WebCodecs melalui HTTPS atau `localhost`, APK terbaru memakai encoder H.264 Android dan pemutar video canvas; JPEG tetap tersedia sebagai cadangan untuk browser atau perangkat tanpa dukungan H.264. Kursor di atas layar berbentuk panah. Angka FPS di web saat H.264 adalah frame yang benar-benar didekode browser, bukan janji FPS tetap. Mulai dari 720p/30 FPS; coba 60 FPS hanya bila perangkat dan jaringan sanggup. Perangkat harus memasang APK terbaru dan server harus diperbarui bersama.

1. Perbarui backend, dashboard, dan APK sesuai [konfigurasi lokal atau cloud](docs/CONFIGURATION.md#uji-layar-langsung).
2. Masuk sebagai operator atau admin. Buka perangkat yang online, lalu klik **Remote kiosk → Layar langsung → Minta sesi layar**.
3. APK baru menjalankan pemantau dengan notifikasi tetap setelah enrollment. Saat aplikasi di Home, Android 7–9 mencoba membuka persetujuan langsung; Android 10+ menampilkan notifikasi **Permintaan berbagi layar VendGuard**. Ketuk notifikasi, periksa operator, lalu setujui dialog Android. Izin notifikasi Android 13+ perlu disetujui sekali saat setup.
4. Lihat layar di dashboard. Klik, geser, dan tombol perangkat di bawah gambar tersedia jika **Kendali sentuh VendGuard** telah diaktifkan sekali di Pengaturan Aksesibilitas. Perintah aplikasi tersedia di panel **Aksi aplikasi**. Hentikan sesi dari web, tombol lokal, atau notifikasi Android.

Setelah disetujui, sesi layar berjalan selama halaman detail perangkat tetap terhubung dan akun operator masih valid, termasuk ketika perangkat Android berada di Home. Jika halaman berhenti memperbarui status, backend menutup sesi setelah sekitar 90 detik. Sesi juga berakhir bila dihentikan dari web atau Android, atau bila Android menghentikan MediaProjection. Setiap sesi baru memerlukan dialog Android. [Langkah uji latar belakang dan batasan Android](docs/ANDROID_INTEGRATION.md#uji-permintaan-saat-aplikasi-di-belakang).

Untuk menjaga koneksi setelah aplikasi masuk ke latar belakang, demo meminta pengecualian optimasi baterai Android sekali saat setup, menyediakan tombol untuk mengulangnya, serta menjadwalkan pemulihan monitor sekitar setiap 15 menit bila proses dibuang sistem. Setelah memasang APK baru, buka aplikasi sekali dan pastikan status optimasi baterai **sudah dikecualikan** serta notifikasi tetap VendGuard terlihat. Android dan firmware dapat menunda pekerjaan pemulihan; **Paksa berhenti** tetap memerlukan pembukaan aplikasi manual. [Langkah setup lengkap](docs/ANDROID_INTEGRATION.md#setup-agar-koneksi-latar-belakang-lebih-tahan).

```mermaid
flowchart LR
    A["Operator meminta sesi di web"] --> B["Monitor Android menerima permintaan"]
    B --> G["Notifikasi atau Activity persetujuan"]
    G --> C{"Dialog Android disetujui?"}
    C -->|Ya| D["Android mengirim JPEG ke backend Go"]
    D --> E["Dashboard menampilkan layar"]
    C -->|Batal| F["Sesi berhenti atau kedaluwarsa"]
    E --> F
```

## Menjalankan komponen tanpa Docker

Untuk menjalankan PostgreSQL Dev Pack, backend, dashboard, Caddy, dan ngrok langsung di Andronix, ikuti [panduan Andronix tanpa Docker](docs/ANDRONIX.md). Bagian berikut menjelaskan proses native pada Windows, macOS, dan Linux.

### Backend

Siapkan PostgreSQL dan variabel proses sesuai [panduan konfigurasi](docs/CONFIGURATION.md).

```powershell
cd backend
go test ./...
go run .
```

Backend mendengarkan port 8080 secara default. Untuk tes integrasi, gunakan database uji dan set `VENDGUARD_TEST_DATABASE_URL` ke URL PostgreSQL tanpa awalan `jdbc:`. Akun pengujian perlu hak membuat skema.

### Admin

```bash
cd admin
pnpm install --frozen-lockfile
pnpm typecheck
pnpm build
BACKEND_INTERNAL_URL=http://127.0.0.1:8080 pnpm start
```

Browser tidak menerima JWT backend. Next.js menyimpan token dalam cookie HttpOnly, SameSite Strict, dan Secure saat berada di belakang HTTPS.

## Deployment cloud dengan HTTPS

Untuk membuka dashboard dan API Android dari luar jaringan lokal saat uji coba, gunakan satu URL HTTPS melalui [panduan ngrok di Windows](docs/NGROK.md).

1. Sediakan VM Linux dengan Docker, storage persisten, DNS A/AAAA, dan backup.
2. Arahkan `DOMAIN` ke IP VM.
3. Buka inbound hanya port 80 dan 443. Jangan buka 5432, 8080, ADB 5037/5555, atau port debug Android.
4. Isi `.env` menggunakan secret manager atau file yang hanya dapat dibaca akun deployment.
5. Jalankan:

   ```bash
   docker compose -f docker-compose.yml -f docker-compose.cloud.yml config --quiet
   docker compose -f docker-compose.yml -f docker-compose.cloud.yml up -d --build
   ```

6. Caddy memperoleh dan memperbarui sertifikat publik otomatis. Periksa `https://domain-anda/health/ready`.
7. Jadwalkan backup `pg_dump`, uji pemulihan, pantau expiry sertifikat, dan kirim log ke penyimpanan terpusat.

Panduan hardening dan rollback ada di [docs/DEPLOYMENT.md](docs/DEPLOYMENT.md).

## RBAC

- `ADMIN`: inventaris, enrollment code, akun, audit, dan tindakan perangkat.
- `OPERATOR`: membaca inventaris/perangkat dan menjalankan tindakan allowlist.
- `VIEWER`: hanya membaca inventaris dan perangkat.

Akun bootstrap dibuat bila belum ada admin aktif. Buat akun berikutnya di halaman Akun. Password disimpan menggunakan bcrypt cost 12.

## Kontrak dan pengujian

- Kontrak REST: [docs/API.md](docs/API.md)
- Integrasi Android: [docs/ANDROID_INTEGRATION.md](docs/ANDROID_INTEGRATION.md)
- Deployment dan keamanan: [docs/DEPLOYMENT.md](docs/DEPLOYMENT.md)
- Implemented vs stub dan hasil validasi: [docs/IMPLEMENTATION_STATUS.md](docs/IMPLEMENTATION_STATUS.md)
- Pelaporan keamanan: [SECURITY.md](SECURITY.md)

Perintah pemeriksaan lengkap:

```powershell
cd backend
go test ./...
cd ..\android
.\gradlew.bat testDebugUnitTest assembleDebug
cd ..\admin
pnpm typecheck
pnpm build
```

## Batasan penting

- Agen heartbeat bukan MDM dan tidak dapat menghidupkan proses yang di-force-stop oleh Android.
- Start activity dari background tunduk pada pembatasan Android; mode kiosk/lock task dan lifecycle aplikasi host harus dikonfigurasi resmi.
- Suhu yang tersedia secara umum adalah suhu baterai. Sensor vendor lain tidak dijamin ada.
- Status online adalah hasil jendela heartbeat, bukan bukti bahwa layar atau proses bisnis vending sedang sehat.
- Input sentuh dan keyboard lintas aplikasi, adaptor OEM yang berfungsi, notifikasi push, dan HA multi-region tersedia sebagai pekerjaan lanjutan.
- Tidak ada jalur khusus untuk perangkat root. Perangkat root tidak memperoleh kemampuan tambahan dan sebaiknya dianggap berisiko lebih tinggi.

## Referensi platform

- [Android Device control dan reboot Device Owner](https://developer.android.com/work/dpc/device-management)
- [Android MediaProjection dan consent per sesi](https://developer.android.com/media/grow/media-projection)
- [Dokumentasi Go](https://go.dev/doc/)
- [Next.js support policy](https://nextjs.org/support-policy)
- [Docker Compose production](https://docs.docker.com/compose/how-tos/production/)

