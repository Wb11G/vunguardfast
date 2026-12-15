# Kontrak API VendGuard 2.0

Kontrak HTTP ini sama di semua host. Jalankan Go backend dengan PostgreSQL di Windows, macOS, atau Linux; untuk Andronix gunakan PostgreSQL Dev Pack dan [panduan native tanpa Docker](ANDRONIX.md). Rute dashboard browser melewati Next.js, sedangkan rute perangkat dan health dapat diteruskan langsung oleh Caddy.

Base path admin dan perangkat adalah `/api/v1`. Data terstruktur memakai JSON UTF-8. Gambar layar memakai `image/jpeg`.

## Autentikasi

Admin mengirim `Authorization: Bearer <JWT>`. Android mengirim dua header:

- `X-Device-Id: <UUID>`
- `Authorization: Bearer <device-token>`

Token perangkat hanya dikembalikan sekali saat enrollment. Backend menyimpan SHA-256 token acak 32 byte, bukan token mentah.

## Endpoint publik

### POST /api/v1/auth/login

Request:

```json
{"username":"admin","password":"kata-sandi"}
```

Response 200 berisi JWT, waktu kedaluwarsa, dan profil pengguna. Admin Next.js menahan JWT di sisi server dan mengubahnya menjadi cookie HttpOnly.

### POST /api/v1/device/enroll

Request:

```json
{
  "enrollmentCode": "VG-rahasia",
  "profile": {
    "name": "Vending Lobby A",
    "installationId": "bd343deb-5b70-4cf5-a406-75436aa4e412"
  },
  "sdkVersion": "2.0.0",
  "androidVersion": "13",
  "model": "Vendor Model",
  "allowedActions": ["OPEN_MAINTENANCE", "REFRESH_STATUS"]
}
```

Response 201:

```json
{
  "deviceId": "uuid",
  "deviceToken": "secret",
  "locationId": "uuid"
}
```

Installation ID hanya dapat didaftarkan sekali. SDK memakai kembali registrasi lokal ketika tersedia. Jika respons enrollment hilang sebelum registrasi tersimpan, petugas harus memulai instalasi baru dan meminta kode baru. Kode enrollment tidak dapat mengganti token perangkat lama.

### POST /api/v1/device/heartbeat

Memerlukan kredensial perangkat.

```json
{
  "sdkVersion": "2.0.0",
  "androidVersion": "13",
  "model": "Vendor Model",
  "allowedActions": ["OPEN_MAINTENANCE", "REFRESH_STATUS"],
  "telemetry": {
    "memoryFreeBytes": 1000000,
    "memoryTotalBytes": 2000000,
    "storageFreeBytes": 3000000,
    "storageTotalBytes": 4000000,
    "batteryLevelPercent": 82,
    "batteryTemperatureC": 34.1,
    "charging": true
  }
}
```

Response selalu membawa interval heartbeat dan paling banyak satu aksi:

```json
{
  "serverTime": "2026-12-03T10:00:00Z",
  "nextHeartbeatSeconds": 30,
  "action": {
    "id": "uuid",
    "type": "OPEN_MAINTENANCE",
    "expiresAt": "2026-12-03T10:02:00Z"
  }
}
```

### POST /api/v1/device/actions/{actionId}/result

```json
{"success":true,"message":"Layar pemeliharaan dibuka"}
```

### POST /api/v1/device/actions/poll

Setelah navigasi diaktifkan saat setup, SDK baru mengirim header `X-VendGuard-Action-Poll: 1` pada heartbeat. Backend dapat menambahkan `nextActionPollSeconds: 2` pada respons klien yang meminta kemampuan ini. SDK lalu memakai `POST /api/v1/device/actions/poll` dengan token perangkat yang sama.

Respons 200 memuat satu aksi dengan `id`, `type`, dan `expiresAt`. Respons 204 berarti antrean kosong, perintah sudah diambil, atau navigasi belum aktif. Heartbeat dan polling menggunakan antrean yang sama dan satu perintah hanya ditandai terkirim sekali. Polling aksi tidak memperbarui telemetri atau status online. Jika server tidak menawarkan interval, SDK memakai heartbeat biasa.

## Endpoint admin

| Metode | Path | Role minimum | Fungsi |
|---|---|---|---|
| GET | `/me` | VIEWER | Profil sesi |
| GET, POST | `/users` | ADMIN | Daftar dan buat akun |
| GET | `/stores` | VIEWER | Daftar toko |
| POST | `/stores` | ADMIN | Buat toko |
| GET | `/locations` | VIEWER | Daftar lokasi |
| POST | `/locations` | ADMIN | Buat lokasi |
| POST | `/enrollment-codes` | ADMIN | Buat kode enrollment |
| GET | `/devices` | VIEWER | Daftar perangkat dan metrik terbaru |
| GET | `/devices/{id}` | VIEWER | Detail perangkat |
| POST | `/devices/{id}/actions` | OPERATOR | Antrekan aksi allowlist |
| POST | `/devices/{id}/screen` | OPERATOR | Body `{"quality":420|720|1080,"codec":"jpeg"|"h264","fps":30|60}`; default 720/JPEG/30. Buat atau ambil sesi untuk perangkat online. Respons menyertakan ID, kualitas, codec, dan target FPS. |
| GET | `/devices/{id}/screen/{session}` | OPERATOR pemilik sesi | Ambil `{"state":"PENDING","expiresAt":"2026-12-08T08:00:00Z","sequence":0}` dan perbarui masa aktif penonton. Status lainnya `ACTIVE`. |
| GET | `/devices/{id}/screen/{session}/frame` | OPERATOR pemilik sesi | 200 JPEG terbaru atau 204 bila gambar segar belum tersedia. |
| GET | `/devices/{id}/screen/{session}/stream` | OPERATOR pemilik sesi | Aliran `multipart/x-mixed-replace` JPEG dengan satu koneksi sampai sesi berakhir. |
| GET | `/devices/{id}/screen/{session}/h264` | OPERATOR pemilik sesi | Aliran paket H.264 Annex B biner dengan satu koneksi panjang. Setiap paket: panjang 4 byte big-endian, flag keyframe 1 byte, lalu payload. |
| POST | `/devices/{id}/screen/{session}/stop` | OPERATOR pemilik sesi | Hapus sesi dan gambar. Respons 204. |
| POST | `/devices/{id}/screen/{session}/input` | OPERATOR pemilik sesi | Saat sesi aktif dan gambar tersedia, antrekan `tap`, `swipe`, atau tombol perangkat terbatas. Respons 202. |
| GET | `/audit` | ADMIN | Audit terbaru |

## Endpoint perangkat untuk sesi layar

Semua rute di tabel ini memakai token yang terikat ID perangkat. SDK memanggil `/start` hanya setelah petugas menyetujui dialog Android.

| Metode | Path | Respons |
|---|---|---|
| GET | `/device/screen/request` | 200 `{"id":"uuid","operator":"nama-akun"}` atau 204. `?quality=1` menambah kualitas; `?video=1` menambah codec dan target FPS, sehingga APK lama tetap kompatibel. |
| POST | `/device/screen/{session}/start` | Body `{"codec":"jpeg"|"h264"}`; 204 setelah status menjadi aktif. APK lama tanpa codec dianggap JPEG. Perangkat boleh turun dari H.264 ke JPEG bila encoder tidak tersedia. |
| POST | `/device/screen/{session}/frame` | 204. Body JPEG biner, maksimum 2 MiB, lebar dan tinggi maksimum 1920 piksel. |
| POST | `/device/screen/{session}/h264` | Unggah panjang `application/octet-stream` berisi paket H.264 Annex B dengan format panjang/flag/payload di atas; maksimum 1 MiB per paket. |
| POST | `/device/screen/{session}/stop` | 204 dan hapus sesi. |

Permintaan awal kedaluwarsa setelah 2 menit. Setelah disetujui, pemeriksaan status oleh operator memperpanjang `expiresAt` sebesar 90 detik. Sesi aktif berakhir ketika pemeriksaan berhenti, operator atau perangkat menghentikan sesi, atau akses dicabut. Gambar JPEG yang lebih lama dari 5 detik tidak disajikan. Setiap perangkat memiliki maksimal satu sesi. Server mengizinkan hingga 16 sesi bersamaan dan mengembalikan 503 saat penuh. Sesi yang sudah berakhir mengembalikan 410 pada rute status dan gambar. Audit menyimpan peristiwa permintaan, mulai, dan penghentian eksplisit. Gambar tidak masuk database atau log aplikasi.

APK dan pemutar terbaru menambahkan `?keepalive=1` pada jalur H.264. Selama layar diam, paket dengan panjang dan flag nol menjaga koneksi tetap aktif tanpa menaikkan penghitung frame. `GET /device/screen/request?keepalive=1` menegosiasikan dukungan itu. `GET /device/screen/{session}/input?watch=1` memeriksa sesi tanpa mengambil input.

Input web `POST /devices/{id}/screen/{session}/input` menerima gestur `{"kind":"tap","x":0.5,"y":0.5,"endX":0.5,"endY":0.5,"durationMs":60}` atau `swipe` dengan koordinat ternormalisasi 0–1. Untuk toolbar perangkat, kirim `{"kind":"key","key":"HOME"}`. Nilai `key` yang diterima hanya `HOME`, `BACK`, `APP_SWITCH`, `VOLUME_UP`, `VOLUME_DOWN`, dan `LOCK`. Perintah ini hanya diantrekan ketika sesi aktif dan gambar tersedia; layanan aksesibilitas Android yang diaktifkan saat provisioning melaksanakannya. `LOCK` tersedia mulai Android API 28 dan menghentikan tampilan sesi ketika layar terkunci. Semua perintah dicatat dalam audit `SCREEN_INPUT`. Reboot tetap memakai aksi `DEVICE_OWNER_REBOOT` terpisah.

## Aksi yang dikenali

- `OPEN_MAINTENANCE`
- `REFRESH_STATUS`
- `DEVICE_OWNER_REBOOT`
- `KIOSK_HOME` membawa antarmuka aplikasi kiosk ke beranda.
- `KIOSK_BACK` menutup satu tampilan aplikasi kiosk, misalnya pemeliharaan atau diagnostik.
- `KIOSK_DIAGNOSTICS` menampilkan informasi diagnostik yang disediakan host.

Backend menolak aksi yang tidak sedang ada dalam `allowedActions` perangkat, perangkat offline, atau perangkat yang masih memiliki aksi aktif.

Heartbeat terautentikasi menyinkronkan tiga aksi navigasi kiosk dari `allowedActions`. Tiga aksi lama tetap berpatokan pada allowlist enrollment. Saat navigasi dicabut di perangkat, backend memberi status `FAILED` pada perintah navigasi perangkat tersebut yang masih `PENDING`.

## Error

```json
{"error":"invalid_request","message":"Penjelasan aman untuk klien"}
```

Status utama mencakup 400 untuk input tidak valid, 401 untuk kredensial, 403 untuk peran tanpa hak, 404 untuk objek yang tidak ada, 409 untuk konflik state, dan 500 untuk error internal.

