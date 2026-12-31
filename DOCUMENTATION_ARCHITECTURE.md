# VendGuard 2.0 — Dokumentasi Arsitektur & Teknis Lengkap

**Tipe Project:** Fullstack Monorepo — Backend (Go) · Web Admin (Next.js / TypeScript) · Mobile (Android Native Kotlin/Java SDK + Agent + Demo)  
**Module / App IDs:**  
- **Backend:** `vendguard/backend` (Go `1.26.0`, PostgreSQL `17.6`)  
- **Web Admin:** `vendguard-admin` (Next.js `16.3.0`, React `19.2.0`, TypeScript `5.9.2`, App Router + BFF Proxy)  
- **Android SDK & Apps:** `com.vendguard.sdk` (AAR), `com.vendguard.agent` (Agent), `com.vendguard.demo.compose` (Jetpack Compose), `com.vendguard.demo.xml` (XML Views)  
**Platform Target Android:** `minSdk 24` (Android 7.0+) · `targetSdk 36` / `compileSdk 36` · Gradle AGP `9.0.1` · Kotlin `2.4.10`  
**Tanggal Dokumentasi:** Desember 2026  
**Versi:** `2.0.0` (Android `versionCode: 1`)

> **Dokumen ini adalah panduan arsitektur resmi untuk seluruh ekosistem VendGuard 2.0.**  
> Mencakup struktur folder, fungsi setiap file dan method kunci, skema database PostgreSQL (migrasi `001`–`009`), mekanisme komunikasi lintas komponen, panduan deploy cloud, integrasi Vending Machine **Fastmart Box App (TCN)**, serta alur kerja detail Mobile Android, Web Admin, dan Backend Go.

---

## 🏗️ 1. Arsitektur Global & Cara Aplikasi Berkomunikasi

VendGuard 2.0 adalah platform manajemen armada (*fleet management*), telemetri kesehatan perangkat keras (termasuk keausan eMMC/UFS & checkup hardware), aksi jarak jauh berbasis *allowlist*, serta *remote screen & input* untuk perangkat kiosk/vending machine Android.

### 1.1 Diagram Arsitektur Sistem

```mermaid
flowchart LR
    subgraph Android["Perangkat Android (Kiosk / Vending)"]
        Host["Host App: vendguard-agent / demo-compose / demo-xml"]
        SDK["vendguard-sdk (Agent, Telemetry, StorageHealth, Diagnostics)"]
        Screen["Remote Screen Engine (Tier 1: Root app_process / Tier 2: MediaProjection + Accessibility)"]
        Store["SecureRegistrationStore (AndroidKeyStore AES-GCM)"]
        Host --> SDK
        SDK --> Screen
        SDK --> Store
    end

    subgraph Edge["Reverse Proxy & TLS"]
        Caddy["Caddy 2.10 (HTTPS / HTTP3)"]
    end

    subgraph Backend["Backend Go (Port 8080)"]
        API["REST & SSE API (net/http ServeMux)"]
        Relay["screenRelay In-Memory (H.264 / JPEG + Input Stream)"]
        Scrcpy["scrcpyRelay Opsional"]
        API --- Relay
        API --- Scrcpy
    end

    subgraph Data["Database"]
        PG["PostgreSQL 17.6 (14 Tabel, Migrasi 001-009)"]
    end

    subgraph Web["Web Admin Next.js (Port 3000)"]
        BFF["BFF Proxy (/api/auth/* & /api/backend/*)"]
        UI["React App Router UI + H264Player WebCodecs"]
        UI --> BFF
    end

    Operator["Browser Operator / Admin"] --> Caddy
    Android -->|"HTTPS /api/v1/device/* & /health/*"| Caddy
    Caddy -->|"/api/v1/device/*, /health/*, /remote-display/*"| API
    Caddy -->|"Rute Web Lainnya"| Web
    BFF -->|"HTTP Internal + Bearer JWT"| API
    API -->|"pgxpool SQL"| PG
```

### 1.2 Pola & Protokol Komunikasi Utama

| Jalur Komunikasi | Arah | Protokol & Format | Autentikasi | Tujuan |
|---|---|---|---|---|
| **Login Operator** | Browser → Next.js → Go | `POST /api/auth/login` → `POST /api/v1/auth/login` (JSON) | Username + password (`bcrypt` cost 12) | Menerbitkan JWT HS256 yang disimpan Next.js pada cookie `vendguard_session` (`HttpOnly`, `SameSite=Strict`) |
| **API Web Admin** | Browser → Next.js BFF → Go | REST JSON + SSE via `/api/backend/[...path]` | Cookie `vendguard_session` diterjemahkan BFF menjadi `Authorization: Bearer <jwt>` | Mencegah token JWT terekspos ke JavaScript browser & menyaring rute dengan *allowlist regex* |
| **Realtime Presence** | Android → Go → Browser | Android `POST /api/v1/device/presence` tiap 2 dtk; Web SSE `GET /api/v1/devices/presence` | Device Bearer Token (Android) & JWT (Web) | Memperbarui status online/offline secara cepat (~6 detik window) terpisah dari heartbeat utama |
| **Enrollment & Recovery** | Android → Go | `POST /api/v1/device/enroll` (JSON) | Kode enrollment/recovery sekali pakai (SHA-256 di DB) | Mendaftarkan mesin baru atau memulihkan identitas mesin lama (`target_device_id`) dan menerbitkan `deviceToken` |
| **Heartbeat & Aksi** | Android → Go | `POST /api/v1/device/heartbeat`, `POST /api/v1/device/actions/poll`, `POST /api/v1/device/actions/{id}/result` | `X-Device-Id` + `Authorization: Bearer <deviceToken>` | Mengirim telemetri RAM/storage/suhu/readiness, mengambil antrean aksi allowlist, dan melaporkan hasil |
| **Diagnostik Storage & Checkup** | Android → Go | `POST /api/v1/device/diagnostics/storage` & `POST /api/v1/device/diagnostics/checkup` | `X-Device-Id` + Device Bearer Token | Mengirim hasil keausan eMMC/UFS JEDEC (setiap 6 jam / on-demand) dan laporan checkup hardware interaktif |
| **Remote Video Stream** | Android → Go `screenRelay` → Browser | H.264 Annex-B chunked (`POST/GET .../h264`) atau MJPEG/JPEG (`.../frame`, `.../stream`) | Device Bearer Token (pengirim) & JWT `OPERATOR`/`ADMIN` (penonton) | Relay video langsung di memori Go (tanpa menulis frame ke disk/DB) menuju `H264Player` (WebCodecs) atau `<img>` |
| **Remote Input (Sentuh & Keyboard)** | Browser → Go `screenRelay` → Android | Web `POST .../input` (JSON); Android long-stream `GET .../input/stream` atau poll `GET .../input` | JWT (Web) & Device Bearer Token (Android) | Mengirim tap, swipe/drag kontinu, teks, dan keycode (Back/Home/Recents/Enter/Backspace) |
| **IPC Internal Tier 1 (Root)** | `PrivilegedScreenService` ↔ `VendGuardPrivilegedServer` | Unix Abstract `LocalServerSocket` (`vg_priv_<hex>`) | Dijalankan via `su` + `app_process` oleh SDK | Menangkap layar tanpa dialog sistem & menyuntikkan `MotionEvent`/`KeyEvent` lintas aplikasi di Android |

### 1.3 Alur Komunikasi End-to-End (Sequence)

```mermaid
sequenceDiagram
    participant Op as Browser Operator
    participant Web as Next.js BFF
    participant Go as Go Backend API
    participant DB as PostgreSQL
    participant Dev as Android SDK / Agent

    Note over Op,Dev: 1. Enrollment & Heartbeat Berkala
    Op->>Web: Buat kode pendaftaran (/setup)
    Web->>Go: POST /api/v1/enrollment-codes (JWT ADMIN)
    Go->>DB: Simpan hash SHA-256 kode
    Dev->>Go: POST /api/v1/device/enroll (kode + installationId)
    Go->>DB: Buat/pulihkan devices + simpan hash deviceToken
    Go-->>Dev: deviceId + deviceToken (disimpan AES-GCM Keystore)
    loop Setiap 15-120 dtk (Heartbeat) & 2 dtk (Presence)
        Dev->>Go: POST /api/v1/device/heartbeat + /presence
        Go->>DB: Update last_seen, telemetry, remote_readiness, device_presence
        Go-->>Dev: nextHeartbeatSeconds + action (jika ada)
    end

    Note over Op,Dev: 2. Sesi Remote Screen (Tier 1 Root / Tier 2 Device Owner)
    Op->>Web: Klik "Minta sesi layar" (720p/1080p, 30/60 FPS, H.264/JPEG)
    Web->>Go: POST /api/v1/devices/{id}/screen
    Go-->>Web: sessionId (status: REQUESTED di screenRelay RAM)
    Dev->>Go: GET /api/v1/device/screen/request (MonitorService)
    Go-->>Dev: Request aktif (sessionId, quality, fps, codec)
    alt Tier 1 Root Siap
        Dev->>Dev: Jalankan app_process VendGuardPrivilegedServer (tanpa popup)
    else Tier 2 Non-Root
        Dev->>Dev: Buka ScreenShareActivity + auto-consent Accessibility
    end
    Dev->>Go: POST /api/v1/device/screen/{session}/start
    par Video Stream
        Dev->>Go: POST /api/v1/device/screen/{session}/h264 (paket Annex-B)
        Go-->>Web: GET .../screen/{session}/h264 (streaming)
        Web-->>Op: Decode WebCodecs VideoDecoder ke Canvas
    and Input Stream
        Op->>Web: Tap / Swipe / Ketik teks / Tombol navigasi
        Web->>Go: POST .../screen/{session}/input
        Go-->>Dev: GET .../screen/{session}/input/stream
        Dev->>Dev: Suntik input (InputManager root / AccessibilityService)
    end
```

---

## 🛠️ 2. Tech Stack & Dependensi Utama

| Layer | Teknologi / Library | Versi | Peran Utama |
|---|---|---|---|
| **Backend** | Go (`vendguard/backend`) | `1.26.0` | HTTP server standar `net/http` (Go 1.22+ method routing), `log/slog`, konkurensi relay memori |
| **Backend DB Driver** | `github.com/jackc/pgx/v5` | `v5.9.1` | Connection pooling (`pgxpool`), transaksi, advisory lock migrasi |
| **Backend Auth & ID** | `github.com/golang-jwt/jwt/v5` | `v5.3.1` | Pembuatan & verifikasi JWT HS256 untuk operator/admin |
| **Backend Crypto** | `golang.org/x/crypto` (`bcrypt`) | `v0.50.0` | Hashing password user (`bcrypt` cost 12) |
| **Backend UUID** | `github.com/google/uuid` | `v1.6.0` | Generasi dan parsing UUID v4 |
| **Database** | PostgreSQL (`postgres:17.6-alpine`) | `17.6` | Penyimpanan relasional + JSONB (`remote_readiness`, `audit_logs`, `hardware_checkups`) |
| **Web Frontend** | Next.js (App Router + Turbopack) | `16.3.0` | UI operasi & server-side BFF API proxy |
| **Web UI Runtime** | React & React DOM | `19.2.0` | Komponen klien (`atoms` / `molecules` / `organisms`), WebCodecs `H264Player` |
| **Web Bahasa** | TypeScript | `5.9.2` | Type safety penuh (`tsc --noEmit`), tanpa framework CSS eksternal (custom CSS design system) |
| **Android Build** | Android Gradle Plugin / Kotlin | `9.0.1` / `2.4.10` | JDK 17 toolchain, `compileSdk 36`, `minSdk 24`, `targetSdk 36` |
| **Android Networking** | `com.squareup.okhttp3:okhttp` | `5.1.0` | HTTP client untuk REST, streaming H.264, dan input stream |
| **Android Serialization** | `kotlinx-serialization-json` | `1.9.0` | Encoding/decoding kontrak JSON ketat antara Android ↔ Backend Go |
| **Android Async** | `kotlinx-coroutines-android` | `1.10.2` | Loop heartbeat, presence 2 detik, polling aksi, relay stream & root shell |
| **Android UI** | `androidx.appcompat` (`1.7.1`) & Jetpack Compose (di `demo-compose`) | `1.7.1` / Compose BOM | UI XML ringan untuk `vendguard-agent` & `demo-xml`, Compose untuk `demo-compose` |
| **Reverse Proxy** | Caddy (`caddy:2.10-alpine`) | `2.10` | Terminasi HTTPS/TLS otomatis, routing `/api/v1/device/*` ke Go dan UI ke Next.js |

---

## 🗂️ 3. Struktur Folder Proyek Lengkap

```text
VendGuard-2.0/
├── AGENTS.md                          # Panduan pengembangan & batasan proyek
├── DESIGN.md                          # Standar sistem desain Fastmart (warna #101579, tipografi, layout)
├── README.md                          # Ringkasan instalasi & pengenalan proyek
├── SECURITY.md                        # Kebijakan keamanan & kredensial
├── DOCUMENTATION_ARCHITECTURE.md      # Dokumen arsitektur teknis ini
├── docker-compose.yml                 # Stack inti: postgres, backend, admin
├── docker-compose.local.yml           # Override ekspos port lokal (5432, 8080, 3000)
├── docker-compose.cloud.yml           # Override produksi dengan Caddy HTTPS (80, 443)
├── docker-compose.scrcpy*.yml         # Override layanan opsional scrcpy browser pilot
│
├── backend/                           # Layanan API Go & Migrasi PostgreSQL
│   ├── Dockerfile                     # Multi-stage build biner statis Go
│   ├── go.mod / go.sum                # Dependensi modul Go
│   ├── main.go                        # Entry point, startup DB, migrasi, bootstrap admin, graceful shutdown
│   ├── config.go                      # Parsing & validasi environment variables
│   ├── database.go                    # Konfigurasi pgxpool, runner migrasi 001-008, bootstrap ADMIN
│   ├── routes.go                      # Pendaftaran seluruh route HTTP & middleware RBAC
│   ├── http.go                        # Struct server/user/httpError, helper readJSON/writeJSON/endpoint
│   ├── auth.go                        # Login, verifikasi JWT, ranking role, SHA-256 & secret generator
│   ├── devices.go                     # Enroll, heartbeat, storage diagnostic, action poll/create/result, daftar/detail mesin
│   ├── device_type.go                 # Pengubahan tipe perangkat (KIOSK/VENDING) & deteksi penghapusan saat heartbeat
│   ├── device_deletion.go             # Penghapusan perangkat offline + pencatatan kredensial terhapus
│   ├── hardware_checkup.go            # Validasi & penyimpanan laporan checkup hardware interaktif
│   ├── presence.go                    # Pulse presence ringan & SSE stream realtime ke web admin
│   ├── inventory.go                   # CRUD users, stores, locations, enrollment/recovery code, assign location, audit logs
│   ├── screen.go                      # Engine relay layar in-memory (H.264/JPEG) + antrean/stream input
│   ├── scrcpy.go                      # Relay opsional menuju kontainer scrcpy-pilot (1 perangkat)
│   ├── server_test.go / scrcpy_test.go# Unit test & integration test PostgreSQL
│   └── migrations/                    # Skema SQL tertanam (go:embed)
│       ├── 001_initial.sql            # 8 tabel inti (users, stores, locations, enrollment_codes, devices, telemetry, device_actions, audit_logs)
│       ├── 002_kiosk_navigation.sql   # Perluasan CHECK device_actions (KIOSK_HOME, KIOSK_BACK, KIOSK_DIAGNOSTICS)
│       ├── 003_recovery_diagnostics.sql # Kolom recovery + tabel device_storage_diagnostics & device_machine_telemetry
│       ├── 004_remote_readiness.sql   # Kolom JSONB devices.remote_readiness
│       ├── 005_unassigned_devices.sql # Mengizinkan enrollment_codes & devices tanpa location_id awal
│       ├── 006_device_type.sql        # Kolom devices.device_type + tabel deleted_device_credentials
│       ├── 007_hardware_checkup.sql   # Kolom telemetry suhu CPU & baterai + tabel device_hardware_checkups
│       └── 008_device_presence.sql    # Tabel device_presence untuk sinyal online realtime
│
├── admin/                             # Panel Admin Web Next.js 16 (App Router + TypeScript)
│   ├── Dockerfile / next.config.ts / package.json / tsconfig.json
│   ├── app/
│   │   ├── layout.tsx / globals.css / fastmart.css / operations.css / design-pilot.css
│   │   ├── page.tsx                   # Beranda Armada (daftar mesin, status realtime, filter, ringkasan)
│   │   ├── login/page.tsx             # Halaman masuk operator/admin
│   │   ├── devices/[id]/page.tsx      # Detail mesin: ringkasan, telemetri, remote layar, aksi, eMMC/UFS, checkup, recovery
│   │   ├── setup/page.tsx             # Pembuatan kode pendaftaran awal (tanpa wajib lokasi)
│   │   ├── storage/page.tsx           # Pemantauan kapasitas penyimpanan & kesehatan eMMC/UFS armada
│   │   ├── inventory/page.tsx         # Manajemen toko (stores) & lokasi (locations)
│   │   ├── users/page.tsx             # Manajemen akun pengguna & peran RBAC (ADMIN)
│   │   ├── audit/page.tsx             # Log audit aksi operator & admin (ADMIN)
│   │   ├── design-playground/page.tsx # Playground UI khusus development
│   │   └── api/
│   │       ├── auth/login/route.ts    # BFF Login: set HttpOnly cookie vendguard_session
│   │       ├── auth/logout/route.ts   # BFF Logout: hapus cookie sesi
│   │       └── backend/[...path]/route.ts # BFF Proxy terfilter regex + injeksi Bearer JWT
│   ├── components/
│   │   ├── AdminShell.tsx             # Kerangka navigasi & sesi aplikasi
│   │   ├── ScreenSession.tsx          # Orkestrator remote layar (H.264/JPEG/scrcpy, sentuh, drag, keyboard, aksi)
│   │   ├── H264Player.tsx             # Dekoder H.264 Annex-B berbasis WebCodecs VideoDecoder + Canvas
│   │   ├── MetricBar.tsx / DesignPlayground.tsx
│   │   ├── useSession.ts / useFleetData.ts / useLivePresence.ts / useScrcpy.ts / useDesignPilot.ts
│   │   ├── atoms/                     # Choice, ColorField, DateTimeField, Mark, MetricTrack, SelectField
│   │   ├── molecules/                 # AdminNavigation, ConfirmDialog, PageHeader, ValidatedForm
│   │   └── organisms/                 # HardwareCheckupPanel, LoginForm
│   └── lib/
│       ├── api.ts                     # Wrapper fetch ke BFF, ApiError, formatBytes, relativeTime
│       ├── types.ts                   # Definisi tipe TypeScript selaras kontrak Go
│       ├── device-presence.ts         # Penggabungan snapshot presence SSE ke objek Device
│       ├── remote-status.ts           # Klasifikasi tier capture, status kesiapan remote & format uptime
│       ├── storage-health.ts          # Parser label chip eMMC/UFS, rentang keausan JEDEC 10%, status Pre-EOL
│       ├── telemetry.ts               # Format tampilan baterai, suhu CPU/SoC & ambang peringatan 80°C
│       ├── hardware-checkup.ts        # Pemetaan status & ringkasan laporan checkup hardware
│       └── design-pilot.ts            # Pengaturan tema/variasi pilot desain
│
├── android/                           # Multi-module Proyek Android (Gradle Kotlin DSL)
│   ├── build.gradle.kts / settings.gradle.kts / gradle.properties
│   ├── vendguard-sdk/                 # Library SDK Inti (AAR) — dipakai oleh semua aplikasi Android
│   │   └── src/main/java/com/vendguard/sdk/
│   │       ├── VendGuardAgent.kt      # Mesin utama: heartbeat, presence, action poll, storage health, checkup sync
│   │       ├── VendGuardConfig.kt     # Konfigurasi URL & UrlPolicy (HTTPS wajib kecuali LAN privat)
│   │       ├── VendGuardEnrollment.kt # Pendaftaran, penyimpanan aman, updateBaseUrl & navigasi kiosk
│   │       ├── EnrollmentRecovery.kt  # Pemulihan otomatis pasca-boot jika Keystore tertunda
│   │       ├── VendGuardTelemetryCollector.kt      # Pengumpul RAM, storage, baterai & suhu CPU/SoC
│   │       ├── VendGuardStorageHealthCollector.kt  # Pembaca sysfs eMMC & UFS 1.0–4.0 (user & root su)
│   │       ├── internal/              # HttpClient, InstallationIdentity, SecureRegistrationStore
│   │       ├── model/                 # Models.kt (seluruh DTO kotlinx.serialization)
│   │       ├── device/                # DeviceOwnerRebooter, DevicePresenceMonitor, DeviceThermalCollector, DeviceBatteryPresence, KioskHome, UninstallProtection, ProtectedStorageActivity, VendGuardDeviceAdminReceiver
│   │       ├── diagnostics/           # DeviceDiagnosticsActivity, DiagnosticHardware, DiagnosticModels, DiagnosticReportStore, DiagnosticReportSync, DiagnosticTouchViews
│   │       ├── maintenance/           # VendGuardMaintenanceActivity, VendGuardMaintenanceScreen
│   │       ├── privileged/            # PrivilegedCaptureBridge, PrivilegedScreenService, VendGuardPrivilegedServer.java (Tier 1 Root)
│   │       └── screen/                # ScreenRequestMonitorService, ScreenShareActivity, ScreenShareService, ScreenShareConsent, ScreenInputService, ScreenRelayClient, ScreenMonitorBootReceiver, BackgroundReliability
│   ├── vendguard-agent/               # APK Mode Agen / Service Latar Belakang (com.vendguard.agent)
│   ├── demo-compose/                  # APK Demo Kiosk Jetpack Compose (com.vendguard.demo.compose)
│   └── demo-xml/                      # APK Demo Kiosk XML Views (com.vendguard.demo.xml)
│
├── infra/                             # Reverse proxy & sidecar scrcpy-pilot
│   ├── Caddyfile                      # Routing produksi HTTPS
│   └── scrcpy-pilot/                  # Dockerfile, Caddyfile*, run.sh, session.py (lifecycle ws-scrcpy)
├── scripts/                           # Skrip otomasi operasional Windows PowerShell
│   ├── Provision-VendGuardKiosk.ps1   # Install APK, izin, Device Owner, promosi App Sistem, & -UninstallFromSystem
│   ├── Test-VendGuardBoot.ps1         # Pengujian pemulihan otomatis pasca-reboot
│   ├── Connect-VendGuardUsbLan.ps1    # Mengaktifkan ADB over Wi-Fi/LAN privat dari USB
│   └── Open-VendGuardScrcpy.ps1       # Membuka sesi scrcpy lokal via USB/ADB
├── VendGuard-Tanpa-Docker/            # Peluncur lokal Windows tanpa Docker (Go + Next.js + PG17 portabel)
│   ├── Mulai.cmd / VendGuard-Lokal.ps1 / PANDUAN.md
└── docs/                              # Dokumentasi operasional, API, skema SQL/PDF, & bukti uji UI
```

---

## 🗄️ 4. Skema Database PostgreSQL (Migrasi `001` – `009`)

Migrasi dieksekusi otomatis saat backend mulai melalui `migrate()` di [database.go](file:///D:/fastmart%20vanguard/VendGuard-2.0/backend/database.go) menggunakan PostgreSQL *advisory lock* (`34500719`) sehingga aman terhadap *race condition* multi-instance.

### 4.1 Diagram Entity-Relationship (ERD)

```mermaid
erDiagram
    users ||--o{ enrollment_codes : "created_by"
    users ||--o{ device_actions : "requested_by"
    users ||--o{ audit_logs : "actor_user_id"
    stores ||--o{ locations : "store_id"
    locations ||--o{ enrollment_codes : "location_id (nullable)"
    locations ||--o{ devices : "location_id (nullable)"
    devices ||--o{ enrollment_codes : "target_device_id (recovery)"
    devices ||--o{ telemetry : "device_id"
    devices ||--o{ device_actions : "device_id"
    devices ||--o| device_storage_diagnostics : "device_id (1:1)"
    devices ||--o| device_machine_telemetry : "device_id (1:1)"
    devices ||--o| device_hardware_checkups : "device_id (1:1)"
    devices ||--o| device_presence : "device_id (1:1)"

    users {
        uuid id PK
        varchar username UK
        varchar password_hash
        varchar role "ADMIN|OPERATOR|VIEWER"
        boolean active
        timestamptz created_at
    }
    stores {
        uuid id PK
        varchar code UK
        varchar name
        varchar address
        varchar timezone
        timestamptz created_at
    }
    locations {
        uuid id PK
        uuid store_id FK
        varchar code
        varchar name
        varchar description
        timestamptz created_at
    }
    enrollment_codes {
        uuid id PK
        uuid location_id FK "nullable"
        uuid target_device_id FK "nullable (recovery)"
        char code_hash UK "SHA-256"
        timestamptz expires_at
        int max_uses
        int used_count
        timestamptz revoked_at
        uuid created_by FK
        timestamptz created_at
    }
    devices {
        uuid id PK
        uuid installation_id UK
        uuid location_id FK "nullable"
        varchar name
        text device_type "UNSPECIFIED|KIOSK|VENDING"
        char device_token_hash "SHA-256"
        varchar sdk_version
        varchar android_version
        varchar model
        text_array allowed_actions
        jsonb remote_readiness
        boolean recovery_pending
        timestamptz last_seen
        timestamptz enrolled_at
        timestamptz revoked_at
    }
    telemetry {
        bigserial id PK
        uuid device_id FK
        timestamptz recorded_at
        bigint memory_free_bytes
        bigint memory_total_bytes
        bigint storage_free_bytes
        bigint storage_total_bytes
        int battery_level_percent
        double battery_temperature_c
        boolean charging
        boolean battery_present
        double cpu_temperature_c
        text cpu_temperature_source
    }
    device_actions {
        uuid id PK
        uuid device_id FK
        varchar action_type "6 aksi allowlist"
        uuid requested_by FK
        timestamptz requested_at
        timestamptz expires_at
        timestamptz delivered_at
        timestamptz completed_at
        varchar status "PENDING|DELIVERED|SUCCEEDED|FAILED|EXPIRED"
        varchar result_message
    }
    device_storage_diagnostics {
        uuid device_id PK,FK
        timestamptz checked_at
        varchar source "SYSFS_ROOT|SYSFS_USER|UNAVAILABLE"
        smallint life_time_a_used_percent "0..100"
        smallint life_time_b_used_percent "0..100"
        smallint pre_eol_info "1..3"
        varchar detail "max 160"
    }
    device_machine_telemetry {
        uuid device_id PK,FK
        timestamptz recorded_at
        varchar source "HOST_CALLBACK"
        varchar door_status "OPEN|CLOSED|UNKNOWN"
        varchar temperature_display
    }
    device_hardware_checkups {
        uuid device_id PK,FK
        uuid report_id
        timestamptz received_at
        jsonb results "JSON array"
    }
    device_presence {
        uuid device_id PK,FK
        timestamptz last_seen
    }
    deleted_device_credentials {
        uuid device_id PK
        text token_hash
    }
    audit_logs {
        bigserial id PK
        uuid actor_user_id FK
        varchar action
        varchar target_type
        varchar target_id
        jsonb details
        timestamptz created_at
    }
```

### 4.2 Detail Tabel & Migrasi

| Tabel | Migrasi | Fungsi Utama | Index & Constraint Kunci |
|---|---|---|---|
| `users` | `001` | Akun panel web & role RBAC | `UNIQUE (lower(username))`; `role IN ('ADMIN','OPERATOR','VIEWER')` |
| `stores` | `001` | Master toko/cabang Fastmart | `code` unik, default timezone `Asia/Bangkok` |
| `locations` | `001` | Titik penempatan mesin di dalam toko | `UNIQUE (store_id, code)`, `ON DELETE CASCADE` dari `stores` |
| `enrollment_codes` | `001`, `003`, `005` | Kode pendaftaran mesin baru atau kode pemulihan mesin lama | `code_hash` SHA-256 unik; `max_uses` 1–1000; `location_id` & `target_device_id` opsional |
| `devices` | `001`, `003`–`006` | Identitas mesin Android terdaftar, kemampuan aksi, & kesiapan remote | `installation_id` unik; `device_type IN ('UNSPECIFIED','KIOSK','VENDING')`; index `location_id` & `last_seen DESC` |
| `telemetry` | `001`, `007` | Riwayat metrik RAM, storage, baterai, & suhu CPU/SoC | Index `(device_id, recorded_at DESC)` |
| `device_actions` | `001`, `002` | Antrean & riwayat perintah jarak jauh (allowlist) | `action_type` terbatas pada 6 enum; index `(device_id, status, requested_at)` |
| `device_storage_diagnostics` | `003` | Snapshot terakhir kesehatan chip eMMC / UFS (1 baris per mesin) | `source IN ('SYSFS_ROOT','SYSFS_USER','UNAVAILABLE')`; `life_time_*` 0–100; `pre_eol_info` 1–3; `detail <= 160` |
| `device_machine_telemetry` | `003`, `009` | Telemetry mesin vending dari Fastmart Box (suhu kulkas °C, pintu, cooler/LED/heater, serial board, peta jalur JSONB, & dispense terakhir) | `source = 'HOST_CALLBACK'`; `door_status IN ('OPEN','CLOSED','UNKNOWN')`; indeks per `device_id` |
| `vending_commands` | `009` | Antrean & riwayat perintah kontroler vending Fase 2 (`QUERY_ALL_SLOTS`, `QUERY_SLOT`, `TEST_SLOT`, `SET_COOLER`, `SET_LED`, `SET_GLASS_HEATER`, `SYNC_SNAPSHOT`) | `status IN ('PENDING','DELIVERED','SUCCEEDED','FAILED','EXPIRED')`; indeks `(device_id, status, requested_at)` |
| `device_hardware_checkups` | `007` | Hasil uji hardware interaktif terakhir dari layar diagnostik Android | `jsonb_typeof(results) = 'array'` |
| `device_presence` | `008` | Timestamp detak konektivitas ringan (setiap 2 detik) untuk indikator online realtime | Dianggap realtime jika `dp.last_seen >= now() - interval '6 seconds'` |
| `deleted_device_credentials` | `006` | Menyimpan hash token mesin offline yang sudah dihapus agar heartbeat lamanya dibalas `410 Gone` | Membuat SDK otomatis menghentikan koneksi dan membersihkan registrasi lama (`DELETED`) |
| `audit_logs` | `001` | Jejak audit seluruh tindakan administratif dan operasional | Index `created_at DESC`; detail tersimpan sebagai `JSONB` |

---

## ⚙️ 5. Cara Kerja & Dokumentasi Backend (Go)

### 5.1 Cara Kerja Backend
1. **Startup ([main.go](file:///D:/fastmart%20vanguard/VendGuard-2.0/backend/main.go)):** `loadConfig()` memvalidasi env (termasuk `JWT_SECRET` minimal 32 byte dan tidak boleh default `ganti-*`), membuka pool `pgxpool` (maks 12 koneksi), menjalankan `migrate()` (`001`–`008`), dan menjalankan `bootstrap()` untuk membuat akun `ADMIN` awal jika belum ada.
2. **Routing & RBAC ([routes.go](file:///D:/fastmart%20vanguard/VendGuard-2.0/backend/routes.go)):** Menggunakan `http.ServeMux` standar dengan wrapper `endpoint()` untuk pemetaan error konsisten dan closure `admin(pattern, role, handler)` untuk memverifikasi JWT & tingkatan peran (`VIEWER=1`, `OPERATOR=2`, `ADMIN=3`).
3. **Autentikasi Perangkat (`deviceAuth` di [devices.go](file:///D:/fastmart%20vanguard/VendGuard-2.0/backend/devices.go)):** Membaca header `X-Device-Id` dan `Authorization: Bearer <token>`, lalu membandingkan `SHA-256(token)` dengan `devices.device_token_hash` secara *constant-time* (`subtle.ConstantTimeCompare`).
4. **Relay Layar In-Memory ([screen.go](file:///D:/fastmart%20vanguard/VendGuard-2.0/backend/screen.go)):** `screenRelay` menyimpan sesi aktif di RAM (`map[uuid.UUID]*screenSession`) dengan kunci `sync.Mutex`. Sesi otomatis kedaluwarsa jika viewer web berhenti memperpanjang lease (`renewViewer`). Video H.264 dikirim melalui channel buffered per-sesi (`uploadVideo` → `videoStream`), sedangkan JPEG memakai buffer frame terbaru + expiry timer (`upload` → `download`/`stream`). Input web diantrekan ke perangkat melalui `sendInput` → `streamInput` (streaming) atau `nextInput` (polling).

### 5.2 Daftar Endpoint API Backend

| Grup | Method & Path | Akses | Handler | Fungsi |
|---|---|---|---|---|
| **Health** | `GET /health/live`, `GET /health/ready` | Publik | Inline di `routes.go` | Liveness & cek koneksi PostgreSQL |
| **Auth** | `POST /api/v1/auth/login` | Publik | `s.login` | Validasi kredensial & terbitkan JWT |
| **Device** | `POST /api/v1/device/enroll` | Kode Enrollment | `s.enroll` | Registrasi mesin baru / pemulihan mesin |
| **Device** | `POST /api/v1/device/heartbeat` | Device Token | `s.heartbeatWithDeletion` | Kirim telemetri, readiness, cek penghapusan (`410`), klaim aksi |
| **Device** | `POST /api/v1/device/presence` | Device Token | `s.devicePresence` | Update sinyal online realtime (tiap 2 dtk) |
| **Device** | `POST /api/v1/device/diagnostics/storage` | Device Token | `s.storageDiagnostic` | Simpan kesehatan eMMC / UFS |
| **Device** | `POST /api/v1/device/diagnostics/checkup` | Device Token | `s.hardwareCheckup` | Simpan laporan checkup hardware interaktif |
| **Device** | `POST /api/v1/device/actions/poll` | Device Token | `s.pollAction` | Polling aksi allowlist antar-heartbeat |
| **Device** | `POST /api/v1/device/actions/{id}/result` | Device Token | `s.actionResult` | Melaporkan sukses/gagal eksekusi aksi |
| **Device Screen** | `GET /api/v1/device/screen/request` | Device Token | `screen.pending` | Ambil permintaan sesi layar aktif untuk mesin |
| **Device Screen** | `POST /api/v1/device/screen/{session}/start` | Device Token | `screen.start` | Tandai sesi layar mulai berjalan |
| **Device Screen** | `POST .../frame` · `POST .../h264` | Device Token | `screen.upload` · `screen.uploadVideo` | Unggah frame JPEG atau stream H.264 Annex-B |
| **Device Screen** | `GET .../input` · `GET .../input/stream` | Device Token | `screen.nextInput` · `screen.streamInput` | Terima input sentuh/keyboard dari web |
| **Device Screen** | `POST /api/v1/device/screen/{session}/stop` | Device Token | `screen.stopDevice` | Hentikan sesi dari sisi perangkat |
| **Admin Fleet** | `GET /api/v1/me`, `/stores`, `/locations`, `/devices`, `/devices/{id}`, `/devices/presence` | `VIEWER` (1+) | `s.stores`, `s.locations`, `s.devices`, `s.deviceDetail`, `s.presenceEvents` | Lihat profil, inventori, daftar/detail armada & SSE presence |
| **Admin Ops** | `POST /api/v1/devices/{id}/actions` | `OPERATOR` (2+) | `s.createAction` | Kirim aksi allowlist ke mesin |
| **Admin Screen** | `POST /api/v1/devices/{id}/screen`, `GET .../{session}`, `GET .../frame`, `GET .../stream`, `GET .../h264`, `POST .../input`, `POST .../stop` | `OPERATOR` (2+) | `screen.request`, `status`, `download`, `stream`, `videoStream`, `sendInput`, `stopWeb` | Mulai sesi layar, tonton video, kirim sentuh/teks/tombol, hentikan sesi |
| **Admin Scrcpy** | `GET/POST /api/v1/devices/{id}/scrcpy*`, `GET /remote-display/{session}/{asset...}` | `OPERATOR` (2+) / Token | `relay.start`, `status`, `stop`, `display` | Opsional bila `VENDGUARD_SCRCPY_DEVICE_ID` dikonfigurasi |
| **Admin Mgmt** | `GET/POST /api/v1/users`, `POST /stores`, `POST /locations`, `POST /enrollment-codes`, `POST /devices/{id}/location`, `POST /devices/{id}/type`, `POST /devices/{id}/recovery-code`, `DELETE /devices/{id}`, `GET /api/v1/audit` | `ADMIN` (3) | `s.users`, `createUser`, `createStore`, `createLocation`, `createEnrollment`, `assignLocation`, `changeDeviceType`, `createRecoveryCode`, `deleteOfflineDevice`, `audit` | Administrasi penuh armada, pengguna, pemulihan, penghapusan, & audit |

### 5.3 Dokumentasi Fungsi per File Backend

| File | Fungsi / Struct Kunci | Deskripsi |
|---|---|---|
| [main.go](file:///D:/fastmart%20vanguard/VendGuard-2.0/backend/main.go) | `main()`, `run()` | Inisialisasi konfigurasi, `pgxpool`, migrasi, bootstrap admin, `http.Server` (timeout ketat), dan graceful shutdown `SIGINT`/`SIGTERM`. |
| [config.go](file:///D:/fastmart%20vanguard/VendGuard-2.0/backend/config.go) | `config`, `loadConfig()`, `env()`, `boundedInt()` | Memuat env (`PORT`, `JWT_SECRET`, `JWT_TTL_MINUTES`, `DEVICE_ONLINE_WINDOW_SECONDS`, `ACTION_TTL_SECONDS`) dengan validasi rentang. |
| [database.go](file:///D:/fastmart%20vanguard/VendGuard-2.0/backend/database.go) | `databaseConfig()`, `migrate()`, `bootstrap()` | Menanam 8 file SQL via `//go:embed`, mengunci migrasi dengan `pg_advisory_xact_lock`, dan membuat admin awal via `bcrypt`. |
| [http.go](file:///D:/fastmart%20vanguard/VendGuard-2.0/backend/http.go) | `server`, `user`, `httpError`, `readJSON()`, `writeJSON()`, `endpoint()` | Wrapper handler HTTP terstandar dengan batas body ketat, `DisallowUnknownFields`, dan format respons error JSON seragam. |
| [routes.go](file:///D:/fastmart%20vanguard/VendGuard-2.0/backend/routes.go) | `(s *server) routes()` | Mendeklarasikan semua rute endpoint, RBAC middleware, `screenRelay`, dan opsional `scrcpyRelay`. |
| [auth.go](file:///D:/fastmart%20vanguard/VendGuard-2.0/backend/auth.go) | `login()`, `authenticateUser()`, `roleRank()`, `bearer()`, `validText()`, `validPassword()`, `hashSecret()`, `randomSecret()` | Autentikasi operator (bcrypt + JWT HS256), validasi input teks/password (12–72 byte), dan utilitas kriptografi. |
| [devices.go](file:///D:/fastmart%20vanguard/VendGuard-2.0/backend/devices.go) | `enroll()`, `heartbeat()`, `deviceAuth()`, `storageDiagnostic()`, `pollAction()`, `claimAction()`, `expireActions()`, `actionResult()`, `createAction()`, `devices()`, `deviceDetail()` | Inti lifecycle perangkat: pendaftaran/recovery, validasi telemetri & diagnostik eMMC/UFS (`storageDiagnostic.valid()`), leasing aksi atomik, serta query ringkasan/detail mesin. |
| [device_type.go](file:///D:/fastmart%20vanguard/VendGuard-2.0/backend/device_type.go) | `validDeviceType()`, `changeDeviceType()`, `deviceDeleted()`, `heartbeatWithDeletion()` | Validasi & perubahan tipe mesin (`KIOSK`/`VENDING`) serta intersepsi heartbeat agar mesin yang sudah dihapus menerima HTTP `410`. |
| [device_deletion.go](file:///D:/fastmart%20vanguard/VendGuard-2.0/backend/device_deletion.go) | `deleteOfflineDevice()` | Menghapus perangkat yang sedang offline secara aman, mencatat hash token ke `deleted_device_credentials`, dan menulis log audit. |
| [hardware_checkup.go](file:///D:/fastmart%20vanguard/VendGuard-2.0/backend/hardware_checkup.go) | `checkupEntry`, `hardwareCheckupReport`, `validProcessorTemperature()`, `hardwareCheckup()` | Validasi suhu CPU/SoC dan penyimpanan array hasil uji hardware interaktif ke `device_hardware_checkups`. |
| [presence.go](file:///D:/fastmart%20vanguard/VendGuard-2.0/backend/presence.go) | `devicePresence()`, `presenceSnapshot()`, `presenceEvents()` | Menyimpan detak 2 detik ke `device_presence` dan menyiarkan perubahan status online seluruh armada via Server-Sent Events (durasi koneksi 15 dtk, auto-reconnect). |
| [inventory.go](file:///D:/fastmart%20vanguard/VendGuard-2.0/backend/inventory.go) | `users()`, `createUser()`, `stores()`, `createStore()`, `locations()`, `createLocation()`, `createEnrollment()`, `createRecoveryCode()`, `assignLocation()`, `audit()`, `recordAudit()`, `transaction()` | Pengelolaan data master toko/lokasi/pengguna, pembuatan kode enrollment/recovery (sekaligus menghentikan sesi layar saat recovery), penempatan mesin, dan audit trail. |
| [screen.go](file:///D:/fastmart%20vanguard/VendGuard-2.0/backend/screen.go) | `screenRelay`, `screenSession`, `request()`, `pending()`, `start()`, `upload()`, `uploadVideo()`, `download()`, `stream()`, `videoStream()`, `sendInput()`, `nextInput()`, `streamInput()`, `stopWeb()`, `stopDevice()` | Relay layar real-time di RAM untuk H.264 & JPEG, sinkronisasi viewer lease, pembersihan sesi kedaluwarsa, dan kanal input bidireksional. |
| [scrcpy.go](file:///D:/fastmart%20vanguard/VendGuard-2.0/backend/scrcpy.go) | `newScrcpyRelay()`, `start()`, `status()`, `stop()`, `display()` | Mengontrol sidecar `scrcpy-pilot` (`:6081`) dan memproksikan tampilan WebSocket/HTTP `:6080` ke browser operator. |

---

## 🌐 6. Cara Kerja & Dokumentasi Web Admin (Next.js)

### 6.1 Cara Kerja Web Admin
1. **Pola BFF (Backend-for-Frontend) Proxy:** Browser **tidak pernah** mengakses Go API langsung atau menyimpan JWT di `localStorage`. Saat login ([api/auth/login/route.ts](file:///D:/fastmart%20vanguard/VendGuard-2.0/admin/app/api/auth/login/route.ts)), Next.js meneruskan kredensial ke Go lalu membungkus JWT dalam cookie `vendguard_session` (`HttpOnly`, `SameSite=Strict`). Setiap panggilan `api()` di [lib/api.ts](file:///D:/fastmart%20vanguard/VendGuard-2.0/admin/lib/api.ts) melewati [api/backend/[...path]/route.ts](file:///D:/fastmart%20vanguard/VendGuard-2.0/admin/app/api/backend/%5B...path%5D/route.ts) yang memeriksa kecocokan rute terhadap *regex allowlist* (`GET`, `POST`, `DELETE`) dan menyisipkan header `Authorization: Bearer <token>`.
2. **Pemantauan Armada Realtime:** [useFleetData.ts](file:///D:/fastmart%20vanguard/VendGuard-2.0/admin/components/useFleetData.ts) memuat daftar perangkat secara periodik, lalu [useLivePresence.ts](file:///D:/fastmart%20vanguard/VendGuard-2.0/admin/components/useLivePresence.ts) membuka `EventSource` ke `/api/backend/api/v1/devices/presence` dan menggabungkan status online realtime ke kartu/tabel perangkat melalui `withDevicePresence()`.
3. **Pemutar Remote Layar & Input ([ScreenSession.tsx](file:///D:/fastmart%20vanguard/VendGuard-2.0/admin/components/ScreenSession.tsx) + [H264Player.tsx](file:///D:/fastmart%20vanguard/VendGuard-2.0/admin/components/H264Player.tsx)):**
   - Operator memilih resolusi (`720p`/`1080p`), FPS (`30`/`60`), dan codec (`H.264` via WebCodecs `VideoDecoder` atau `JPEG` fallback).
   - `H264Player` membaca stream chunked Annex-B, mengekstrak profil codec dari NAL unit SPS (`codecFromAnnexB`), dan merender frame langsung ke `<canvas>` dengan pengukuran FPS aktual.
   - Interaksi pointer (tap, swipe, drag kontinu) dikonversi menjadi koordinat ternormalisasi (`0.0`–`1.0`) lalu dikirim ke `POST .../input`, bersama tombol navigasi (Back, Home, Recents) dan input keyboard/teks.

### 6.2 Dokumentasi File Halaman (`admin/app/`)

| File | Komponen / Ekspor | Deskripsi Fungsi |
|---|---|---|
| [layout.tsx](file:///D:/fastmart%20vanguard/VendGuard-2.0/admin/app/layout.tsx) | `RootLayout`, `metadata` | Root HTML layout, memuat stylesheet sistem desain (`globals.css`, `fastmart.css`, `operations.css`, `design-pilot.css`). |
| [page.tsx](file:///D:/fastmart%20vanguard/VendGuard-2.0/admin/app/page.tsx) | `FleetPage` | Dashboard **Armada**: statistik ringkas online/offline/perhatian, filter toko/tipe/status, dan tabel seluruh mesin dengan pembaruan presence realtime. |
| [login/page.tsx](file:///D:/fastmart%20vanguard/VendGuard-2.0/admin/app/login/page.tsx) | `LoginPage` | Halaman masuk operator/admin yang merender `LoginForm`. |
| [devices/[id]/page.tsx](file:///D:/fastmart%20vanguard/VendGuard-2.0/admin/app/devices/%5Bid%5D/page.tsx) | Halaman Detail Mesin | Pusat kontrol 1 perangkat: tab **Ringkasan** (kesiapan pasca-boot, lokasi, tipe, recovery, hapus offline), **Telemetri & Diagnostik** (RAM, storage, suhu CPU/baterai, eMMC/UFS + tombol *Cek kesehatan sekarang*, `HardwareCheckupPanel`), dan **Remote layar** (`ScreenSession` + aksi tanpa video). |
| [setup/page.tsx](file:///D:/fastmart%20vanguard/VendGuard-2.0/admin/app/setup/page.tsx) | `SetupPage` | Alur **Setup awal**: membuat kode enrollment 1× pakai (dengan atau tanpa lokasi) dan menampilkan daftar mesin yang belum ditempatkan. |
| [storage/page.tsx](file:///D:/fastmart%20vanguard/VendGuard-2.0/admin/app/storage/page.tsx) | `StoragePage` | Ringkasan **Penyimpanan & Kesehatan eMMC/UFS** seluruh armada: kapasitas bebas, tipe chip (`eMMC` / `UFS X.Y`), rentang keausan JEDEC 10%, dan status Pre-EOL. |
| [inventory/page.tsx](file:///D:/fastmart%20vanguard/VendGuard-2.0/admin/app/inventory/page.tsx) | `InventoryPage` | Pengelolaan daftar toko (`stores`) dan lokasi penempatan (`locations`). |
| [users/page.tsx](file:///D:/fastmart%20vanguard/VendGuard-2.0/admin/app/users/page.tsx) | `UsersPage` | Daftar akun pengguna dan form pembuatan akun baru (`ADMIN` / `OPERATOR` / `VIEWER`). |
| [audit/page.tsx](file:///D:/fastmart%20vanguard/VendGuard-2.0/admin/app/audit/page.tsx) | `AuditPage` | Tabel log audit historis seluruh aksi yang dilakukan pengguna. |
| [design-playground/page.tsx](file:///D:/fastmart%20vanguard/VendGuard-2.0/admin/app/design-playground/page.tsx) | `PlaygroundPage` | Galeri pratinjau komponen dengan data fixture (dibatasi hanya untuk build development). |
| [api/auth/login/route.ts](file:///D:/fastmart%20vanguard/VendGuard-2.0/admin/app/api/auth/login/route.ts) | `POST` | Proxy login ke Go + pemasangan cookie `vendguard_session` (`HttpOnly`, `SameSite=Strict`). |
| [api/auth/logout/route.ts](file:///D:/fastmart%20vanguard/VendGuard-2.0/admin/app/api/auth/logout/route.ts) | `POST` | Menghapus cookie sesi `vendguard_session`. |
| [api/backend/[...path]/route.ts](file:///D:/fastmart%20vanguard/VendGuard-2.0/admin/app/api/backend/%5B...path%5D/route.ts) | `GET`, `POST`, `DELETE` | BFF proxy dengan validasi regex whitelist, penerusan stream (`X-Accel-Buffering: no`), dan injeksi Bearer JWT. |

### 6.3 Dokumentasi Komponen, Hooks & Utilitas (`admin/components/` & `admin/lib/`)

| File | Simbol Ekspor | Deskripsi Fungsi |
|---|---|---|
| [AdminShell.tsx](file:///D:/fastmart%20vanguard/VendGuard-2.0/admin/components/AdminShell.tsx) | `AdminShell` | Layout navigasi samping/atas dengan identitas Fastmart (`#101579`), info peran user, dan tombol keluar. |
| [ScreenSession.tsx](file:///D:/fastmart%20vanguard/VendGuard-2.0/admin/components/ScreenSession.tsx) | `ScreenSession` | Panel kendali remote layar (mode gelap untuk tampilan video Android): permintaan sesi, indikator Tier 1/Tier 2, `H264Player`/JPEG, input sentuh/keyboard, & integrasi `useScrcpy`. |
| [H264Player.tsx](file:///D:/fastmart%20vanguard/VendGuard-2.0/admin/components/H264Player.tsx) | `H264Player` | Dekoder video H.264 Annex-B via WebCodecs `VideoDecoder`, deteksi SPS codec, render canvas, dan pelaporan FPS. |
| [MetricBar.tsx](file:///D:/fastmart%20vanguard/VendGuard-2.0/admin/components/MetricBar.tsx) | `MetricBar` | Visualisasi batang penggunaan RAM/penyimpanan. |
| [DesignPlayground.tsx](file:///D:/fastmart%20vanguard/VendGuard-2.0/admin/components/DesignPlayground.tsx) | `DesignPlayground` | Antarmuka uji variasi tema/komponen di mode dev. |
| [useSession.ts](file:///D:/fastmart%20vanguard/VendGuard-2.0/admin/components/useSession.ts) | `useSession` | Memuat profil user aktif (`/me`) dan mengarahkan ke `/login` jika sesi tidak valid. |
| [useFleetData.ts](file:///D:/fastmart%20vanguard/VendGuard-2.0/admin/components/useFleetData.ts) | `useFleetData` | Mengambil & menyegarkan daftar `devices`, `stores`, dan opsional `locations`. |
| [useLivePresence.ts](file:///D:/fastmart%20vanguard/VendGuard-2.0/admin/components/useLivePresence.ts) | `useLivePresence` | Berlangganan stream SSE `/devices/presence` dengan fallback reconnect otomatis. |
| [useScrcpy.ts](file:///D:/fastmart%20vanguard/VendGuard-2.0/admin/components/useScrcpy.ts) | `useScrcpy` | Mengecek ketersediaan, memulai, dan menghentikan sesi opsional `scrcpy` untuk perangkat terkonfigurasi. |
| [useDesignPilot.ts](file:///D:/fastmart%20vanguard/VendGuard-2.0/admin/components/useDesignPilot.ts) | `useDesignPilot` | Membaca dan menerapkan preferensi variasi pilot UI. |
| `components/atoms/*` | `Choice`, `ColorField`, `DateTimeField`, `Mark`, `MetricTrack`, `SelectField` | Elemen dasar UI reusable (kontrol input, indikator status, track progres). |
| `components/molecules/*` | `AdminNavigation`, `ConfirmDialog`, `PageHeader`, `ValidatedForm` | Gabungan komponen UI (menu berbasis role, dialog konfirmasi destruktif, header halaman, validasi form). |
| `components/organisms/*` | `HardwareCheckupPanel`, `LoginForm` | Panel hasil checkup hardware interaktif & formulir login tervalidasi. |
| [lib/api.ts](file:///D:/fastmart%20vanguard/VendGuard-2.0/admin/lib/api.ts) | `ApiError`, `api()`, `formatBytes()`, `relativeTime()` | Klien HTTP ke BFF proxy (auto-redirect 401), pemformat ukuran byte & waktu relatif bahasa Indonesia. |
| [lib/types.ts](file:///D:/fastmart%20vanguard/VendGuard-2.0/admin/lib/types.ts) | `User`, `Store`, `Location`, `Device`, `Telemetry`, `StorageDiagnostic`, `HardwareCheckup`, `DeviceAction`, `AuditEntry`, dll. | Kontrak tipe data TypeScript yang sejajar dengan payload JSON Go backend. |
| [lib/device-presence.ts](file:///D:/fastmart%20vanguard/VendGuard-2.0/admin/lib/device-presence.ts) | `isConnectionOnline()`, `withDevicePresence()` | Menggabungkan status presence SSE dengan objek `Device`. |
| [lib/remote-status.ts](file:///D:/fastmart%20vanguard/VendGuard-2.0/admin/lib/remote-status.ts) | `captureTierLabel()`, `remoteStatus()`, `uptime()` | Menerjemahkan `remoteReadiness` menjadi ringkasan kesiapan remote (Tier 1 / Tier 2 / Standar) dan uptime. |
| [lib/storage-health.ts](file:///D:/fastmart%20vanguard/VendGuard-2.0/admin/lib/storage-health.ts) | `storageChipLabel()`, `storageWearBracket()`, `storageSourceLabel()`, `storagePreEolStatus()` | Memformat jenis chip (`eMMC` / `UFS X.Y`), rentang keausan JEDEC (`0–10%` s.d. `>100%`), sumber baca, dan status Pre-EOL. |
| [lib/telemetry.ts](file:///D:/fastmart%20vanguard/VendGuard-2.0/admin/lib/telemetry.ts) | `CPU_WARNING_C`, `batteryDisplay()`, `cpuTemperatureDisplay()`, `cpuTemperatureSource()` | Menampilkan metrik baterai (termasuk perangkat tanpa baterai) & suhu CPU/SoC dengan ambang `80 °C`. |
| [lib/hardware-checkup.ts](file:///D:/fastmart%20vanguard/VendGuard-2.0/admin/lib/hardware-checkup.ts) | `checkupStatusLabels`, `checkupRows()`, `checkupSummary()`, `checkupLabel()` | Mengolah entri laporan checkup hardware menjadi ringkasan lulus/gagal/tidak tersedia. |
| [lib/design-pilot.ts](file:///D:/fastmart%20vanguard/VendGuard-2.0/admin/lib/design-pilot.ts) | `pilotEnabled`, `readSettings()`, `pilotAttrs()`, `pilotHref()` | Konfigurasi & penyimpanan lokal untuk variasi pilot tampilan. |

---

## 🤖 7. Cara Kerja & Dokumentasi Mobile (Android)

### 7.1 Modularisasi Gradle
- **`:vendguard-sdk`** (`com.vendguard.sdk` — AAR): Seluruh mesin jaringan, enkripsi kredensial, telemetri, kesehatan eMMC/UFS, checkup hardware, remote screen Tier 1 & Tier 2, serta perlindungan anti-uninstall/anti-clear-data.
- **`:vendguard-agent`** (`com.vendguard.agent` — APK): Aplikasi mode agen/service ringan yang berjalan di latar belakang mendampingi aplikasi kiosk produksi (mis. FASTMART Box).
- **`:demo-compose`** (`com.vendguard.demo.compose` — APK): Aplikasi demo kiosk berbasis Jetpack Compose (mendukung tab katalog, diagnostik, dukungan, & mode beranda/launcher).
- **`:demo-xml`** (`com.vendguard.demo.xml` — APK): Aplikasi demo kiosk berbasis XML Views.

### 7.2 Alur Kerja Utama Mobile Android
1. **Boot & Pemulihan Registrasi Tanpa Intervensi:**
   - Saat mesin menyala (`BOOT_COMPLETED`, `USER_UNLOCKED`, atau `MY_PACKAGE_REPLACED`), `ScreenMonitorBootReceiver` memanggil `ScreenShareConsent.startBackgroundMonitoring()`.
   - Pada `Application.onCreate()`, `EnrollmentRecovery.restore()` membaca `SecureRegistrationStore` (AES-256-GCM di `AndroidKeyStore`). Bila Keystore belum siap tepat sesaat setelah boot, registrasi **tidak dihapus**; SDK melakukan retry eksponensial (1 dtk → 60 dtk) sampai berhasil lalu menghidupkan `VendGuardAgent`.
   - `BackgroundReliability` menjadwalkan `ScreenMonitorRecoveryJob` (persisted `JobScheduler` tiap 15 menit) sebagai jaring pengaman.
2. **Loop Agen Aktif (`VendGuardAgent.start`):**
   - Menjalankan loop **Heartbeat** (15–120 dtk), **Action Poll** (2–15 dtk jika navigasi aktif), **Presence Monitor** (tiap 2 dtk ke `/api/v1/device/presence`), **Storage Health Monitor** (tiap 6 jam ke `/api/v1/device/diagnostics/storage` & otomatis saat `REFRESH_STATUS`), dan **DiagnosticReportSync** (sinkronisasi laporan checkup hardware lokal).
   - Bila server membalas HTTP `410` (mesin dihapus dari web saat offline), agen masuk state `DELETED` dan membersihkan registrasi.
3. **Remote Screen & Input Dual-Tier:**
   - `ScreenRequestMonitorService` (Foreground Service `specialUse`) memantau `GET /api/v1/device/screen/request`.
   - **Tier 1 (Unit Root — Tanpa Popup, 30/60 FPS):** Jika `PrivilegedCaptureBridge.isRootReady()` bernilai `true`, monitor meluncurkan `PrivilegedScreenService` yang menjalankan `VendGuardPrivilegedServer.java` lewat `su` + `app_process`. Server privilese ini menangkap layar langsung via `SurfaceControl`/virtual display ke encoder H.264/JPEG melalui Unix `LocalSocket` serta menyuntikkan sentuh/teks/keycode via `InputManager` lintas aplikasi tanpa popup Android.
   - **Tier 2 (Unit Stock Non-Root — Device Owner + Accessibility):** Monitor membuka `ScreenShareActivity` (memanfaatkan `Device Owner` atau izin overlay untuk peluncuran dari latar belakang), mempersenjatai `ScreenInputService.armAutoConsent()`, lalu `ScreenInputService` (AccessibilityService) menyetujui dialog `MediaProjection` SystemUI secara terukur sebelum `ScreenShareService` menyiarkan H.264/JPEG ke server dan `ScreenInputService` menyuntikkan gestur sentuh/teks.
4. **Kesehatan Penyimpanan eMMC & UFS 1.0–4.0 (`VendGuardStorageHealthCollector`):**
   - Membaca node sysfs eMMC (`/sys/block/mmcblk*/device/{life_time,pre_eol_info}`, `/sys/class/mmc_host/...`) dan UFS (`/sys/bus/platform/drivers/ufshcd/*/health_descriptor/...` + `device_descriptor/specification_version`) baik secara langsung (`SYSFS_USER`) maupun via `su` (`SYSFS_ROOT`).
   - Memetakan nilai JEDEC `0x01..0x0A` ke rentang 10% (`0–10%` hingga `90–100%`), `0x0B` sebagai `>100%`, mengabaikan `0x00`/`0xFF`, dan memetakan Pre-EOL `1/2/3` (`Normal` / `Perhatian (80%+)` / `Kritis (90%+)`).
5. **Perlindungan Anti-Uninstall & Kunci Cache/Penyimpanan (`UninstallProtection` + `ProtectedStorageActivity`):**
   - **Device Owner:** `enforceDeviceOwnerProtection()` mengaktifkan `setUninstallBlocked(admin, pkg, true)` dan `addUserRestriction(admin, DISALLOW_APPS_CONTROL)` sehingga tombol Uninstall, Paksa Berhenti, Hapus Cache, dan Hapus Penyimpanan terkunci di Android Settings.
   - **App Sistem via Root:** `installAsSystemAppViaRoot()` menyalin APK (dan `lib/` bila ada) ke `/system/app/<Folder>/` atau membuat modul sistemless Magisk di `/data/adb/modules/vendguard_system_app/`.
   - **Manifest & Kelola Ruang:** Seluruh manifest aplikasi memakai `android:allowClearUserData="false"` dan `android:manageSpaceActivity="com.vendguard.sdk.device.ProtectedStorageActivity"` agar hapus data dari Settings diarahkan ke layar perlindungan yang hanya bisa menghapus cache sementara tanpa menghapus registrasi.

### 7.3 Dokumentasi File & Fungsi `vendguard-sdk`

| Paket / File | Kelas / Object & Fungsi Kunci | Deskripsi |
|---|---|---|
| [VendGuardAgent.kt](file:///D:/fastmart%20vanguard/VendGuard-2.0/android/vendguard-sdk/src/main/java/com/vendguard/sdk/VendGuardAgent.kt) | `VendGuardAgent` (`start`, `stop`, `updateMachineTelemetry`, `checkAndUploadStorageHealth`, `readiness`, `waitForHeartbeat`, `execute`), `KioskView` | Orkestrator komunikasi utama perangkat dengan backend Go. |
| [VendGuardConfig.kt](file:///D:/fastmart%20vanguard/VendGuard-2.0/android/vendguard-sdk/src/main/java/com/vendguard/sdk/VendGuardConfig.kt) | `VendGuardConfig`, `UrlPolicy.validate()` | Memvalidasi URL backend: mewajibkan HTTPS kecuali alamat IP privat LAN saat `allowInsecureLan = true`. |
| [VendGuardEnrollment.kt](file:///D:/fastmart%20vanguard/VendGuard-2.0/android/vendguard-sdk/src/main/java/com/vendguard/sdk/VendGuardEnrollment.kt) | `VendGuardEnrollment` (`register`, `load`, `updateBaseUrl`, `clear`, `setKioskNavigation`, `verifyDeviceBaseUrl`) | Mengelola registrasi awal, penggantian Base URL aman (cek `/health/ready` & verifikasi kredensial), serta konfigurasi allowlist navigasi. |
| [EnrollmentRecovery.kt](file:///D:/fastmart%20vanguard/VendGuard-2.0/android/vendguard-sdk/src/main/java/com/vendguard/sdk/EnrollmentRecovery.kt) | `EnrollmentRecovery.restore()` | Memulihkan sesi dari penyimpanan terenkripsi secara aman setelah reboot walau Keystore tertunda. |
| [VendGuardTelemetryCollector.kt](file:///D:/fastmart%20vanguard/VendGuard-2.0/android/vendguard-sdk/src/main/java/com/vendguard/sdk/VendGuardTelemetryCollector.kt) | `VendGuardTelemetryCollector.collect()` | Mengumpulkan RAM bebas/total, penyimpanan bebas/total, status & suhu baterai, keberadaan baterai, serta suhu CPU/SoC. |
| [VendGuardStorageHealthCollector.kt](file:///D:/fastmart%20vanguard/VendGuard-2.0/android/vendguard-sdk/src/main/java/com/vendguard/sdk/VendGuardStorageHealthCollector.kt) | `collect()`, `collectAutomatically()`, `readEmmcDirectory()`, `readUfsDirectory()`, `parseEmmcValues()`, `parseUfsValues()`, `parseRootProbeOutput()`, `jedecWearBracket()`, `preEolLabel()`, `storageChipLabel()`, `isExceeded()` | Pembaca & parser spesifikasi JEDEC eMMC dan UFS 1.0–4.0 (user-space & root probe). |
| `internal/HttpClient.kt` | `HttpClient`, `VendGuardHttpException` | Pembungkus OkHttp dengan timeout, retry terkendali, dan parsing pesan error backend. |
| `internal/InstallationIdentity.kt` | `InstallationIdentity.get()` | Menghasilkan dan menyimpan `installation_id` (UUID persisten) per instalasi. |
| `internal/SecureRegistrationStore.kt` | `SecureRegistrationStore` (`save`, `load`, `hasSavedRegistration`, `clear`) | Enkripsi AES/GCM/NoPadding menggunakan kunci di `AndroidKeyStore` (`vendguard.registration.aes`). |
| `model/Models.kt` | `VendGuardActionType`, `VendGuardRegistration`, `VendGuardTelemetry`, `VendGuardStorageDiagnostic`, `VendGuardMachineTelemetry`, `HeartbeatRequest`, `HeartbeatResponse`, `RemoteReadiness`, `VendGuardConnectionState` | Seluruh DTO serialisasi JSON SDK. |
| `device/DevicePresenceMonitor.kt` | `DevicePresenceMonitor.run()` | Mengirim detak ringan ke `/api/v1/device/presence` tiap 2 detik. |
| `device/DeviceThermalCollector.kt` | `DeviceThermalCollector` (`collect`, `classify`, `readThermalZones`, `parseZoneTemperature`) | Membaca `/sys/class/thermal/thermal_zone*` untuk mengekstrak suhu CPU/SoC valid. |
| `device/DeviceBatteryPresence.kt` | `DeviceBatteryPresence` (`detect`, `resolve`, `readKernelPresence`) | Mendeteksi apakah papan kiosk memiliki baterai fisik atau bertenaga AC langsung. |
| `device/DeviceOwnerRebooter.kt` | `DeviceOwnerRebooter` (`isSupported`, `schedule`) | Mengecek status Device Owner dan menjadwalkan `DevicePolicyManager.reboot()`. |
| `device/KioskHome.kt` | `KioskHome` (`isDefault`, `choose`, `applyPendingWake`, `resumeManaged`) | Mengecek/memilih launcher beranda Android dan membangunkan layar kiosk saat diperlukan. |
| `device/UninstallProtection.kt` | `UninstallProtection` (`status`, `enforceDeviceOwnerProtection`, `installAsSystemAppViaRoot`, `rebootWithRoot`, `openDeviceAdminActivation`, `buildRootSystemAppScript`, `parseSystemAppOutput`), `ProtectionStatus` | Mengunci uninstall & data/cache (Device Owner + promosi `/system/app` atau Magisk via root). |
| `device/ProtectedStorageActivity.kt` | `ProtectedStorageActivity` | Layar pengganti *Kelola Ruang* di Settings agar pengguna hanya bisa menghapus cache sementara tanpa menghapus data/registrasi. |
| `device/VendGuardDeviceAdminReceiver.kt` | `VendGuardDeviceAdminReceiver` (`onEnabled`, `onProfileProvisioningComplete`, `onDisableRequested`) | Receiver Device Admin / Device Owner yang langsung mengaktifkan perlindungan saat provisioned. |
| `diagnostics/*` | `DeviceDiagnosticsActivity`, `DiagnosticHardware`, `DiagnosticModels`, `DiagnosticReportStore`, `DiagnosticReportSync`, `DiagnosticTouchViews` | Suite uji hardware interaktif di layar (layar warna, sentuh grid, multitouch, speaker, sensor, baterai, konektivitas), penyimpanan lokal, dan sinkronisasi ke backend (`/api/v1/device/diagnostics/checkup`). |
| `maintenance/*` | `VendGuardMaintenanceScreen`, `VendGuardMaintenanceActivity` | Layar overlay mode pemeliharaan berhitung mundur (15–300 dtk) yang dapat dipicu jarak jauh. |
| `privileged/PrivilegedCaptureBridge.kt` | `PrivilegedCaptureBridge` (`hasSuBinary`, `isRootReady`, `verifyRoot`, `markRootConfirmed`), `PrivilegedDaemonSession` | Mendeteksi/menyimpan izin `su` serta mengelola proses `app_process` dan koneksi `LocalServerSocket` untuk Tier 1. |
| `privileged/PrivilegedScreenService.kt` | `PrivilegedScreenService` | Foreground service Tier 1 yang menjembatani paket video/input antara `PrivilegedDaemonSession` dan `ScreenRelayClient`. |
| `privileged/VendGuardPrivilegedServer.java` | `main()`, `exemptHiddenApis()`, `streamH264Session()`, `streamJpegSession()`, `runInputLoop()`, `injectMotion()`, `injectKeyCode()`, `injectText()` | Proses mandiri yang dijalankan dengan hak root (`app_process`) untuk screen capture H.264/JPEG tanpa popup & injeksi input sistem penuh. |
| `screen/ScreenRequestMonitorService.kt` | `ScreenRequestMonitorService` (`startTier1Session`, `showRequest`, `notifyRequest`, `canAutoLaunchFromBackground`) | Foreground service pemantau permintaan layar dari server; memilih jalur Tier 1, Tier 2, atau notifikasi standar. |
| `screen/ScreenShareConsent.kt` | `ScreenShareConsent` (`startBackgroundMonitoring`, `verifyRootMode`, `prepareLocalPermissions`, `createSystemConsentIntent`) | Fasad utama kontrol izin lokal, notifikasi, baterai, & mulai layanan monitor. |
| `screen/ScreenShareActivity.kt` | `ScreenShareActivity` | Activity transparan untuk meminta izin `MediaProjection` (dan memicu `ScreenInputService.armAutoConsent()` di Tier 2). |
| `screen/ScreenShareService.kt` | `ScreenShareService` (`createEncoder`, `prepareVideo`, `nextVideoPacket`, `annexB`, `encode`) | Foreground service `mediaProjection` untuk encoding layar ke H.264 Annex-B (`MediaCodec`) atau JPEG. |
| `screen/ScreenInputService.kt` | `ScreenInputService` (`onAccessibilityEvent`, `armAutoConsent`, `dispatch`, `perform`, `insertTextOnFocus`) | `AccessibilityService` untuk menyuntikkan tap/swipe/teks/navigasi serta auto-consent dialog `MediaProjection` di Tier 2. |
| `screen/ScreenRelayClient.kt` | `ScreenRelayClient` (`pending`, `start`, `upload`, `uploadVideo`, `inputEvents`, `stop`) | Klien HTTP/streaming khusus sesi layar menuju endpoint `/api/v1/device/screen/*`. |
| `screen/ScreenMonitorBootReceiver.kt` | `ScreenMonitorBootReceiver` | BroadcastReceiver untuk `BOOT_COMPLETED`, `USER_UNLOCKED`, dan `MY_PACKAGE_REPLACED`. |
| `screen/BackgroundReliability.kt` | `BackgroundReliability`, `ScreenMonitorRecoveryJob` | Pengecualian optimasi baterai dan penjadwalan `JobService` persisten tiap 15 menit. |

### 7.4 Dokumentasi File Aplikasi Host Android (`vendguard-agent`, `demo-compose`, `demo-xml`)

| Modul & File | Kelas / Fungsi Utama | Deskripsi |
|---|---|---|
| `vendguard-agent/.../AgentApplication.kt` | `AgentApplication` (`onCreate`, `startAgent`, `refreshHealthNow`) | Memaksa perlindungan Device Owner saat start, memulihkan registrasi, menjalankan `VendGuardAgent` (aksi `OPEN_MAINTENANCE`, `REFRESH_STATUS`, `DEVICE_OWNER_REBOOT`) & `ScreenRequestMonitorService`. |
| `vendguard-agent/.../AgentActivity.kt` | `AgentActivity` (`refreshStatusCards`, `handleSystemAppProtection`, `promptRebootForSystemApp`, `showNonRootProtectionDialog`) | Layar setup sekali pakai, tombol mundur ke latar belakang, kartu status kesiapan remote + kesehatan eMMC/UFS + perlindungan uninstall/cache, serta tombol promosi App Sistem & cek kesehatan. |
| `demo-compose/.../DemoApplication.kt` | `DemoApplication` (`onCreate`, `startAgent`, `toggleNavigation`, `showDiagnostics`, `navigate`) | Host aplikasi Compose dengan seluruh 6 aksi allowlist (termasuk `KIOSK_HOME`, `KIOSK_BACK`, `KIOSK_DIAGNOSTICS`). |
| `demo-compose/.../MainActivity.kt` | `MainActivity`, `serverConfig()` | Entry point Compose, menerima wake-up `KioskHome`, dan merender `VendGuardDesignPilot`. |
| `demo-compose/.../DesignPilot.kt`, `PilotAtoms.kt`, `PilotColors.kt`, `PilotDataPanel.kt` | `VendGuardDesignPilot`, `PilotHeading`, `PilotAction`, `DataPanel` | UI kiosk Jetpack Compose (tab Beranda, Diagnostik eMMC/UFS & Checkup Hardware, Dukungan & pilih beranda Android). |
| `demo-xml/.../DemoApplication.kt` & `MainActivity.kt` | `DemoApplication`, `MainActivity` | Versi referensi host kiosk dengan Android XML Views (layout `activity_main.xml`, `enrollment_form.xml`, `vendguard_brand.xml`). |

---

## 🐳 8. Infrastruktur, Skrip Provisioning & Cara Menjalankan

### 8.1 File Infrastruktur & Skrip Operasional

| File | Fungsi |
|---|---|
| [docker-compose.yml](file:///D:/fastmart%20vanguard/VendGuard-2.0/docker-compose.yml) | Orkestrasi layanan inti: `postgres` (17.6), `backend` (Go :8080), dan `admin` (Next.js :3000) dalam jaringan `internal`. |
| [docker-compose.local.yml](file:///D:/fastmart%20vanguard/VendGuard-2.0/docker-compose.local.yml) | Mengekspos port lokal ke host (`5432`, `8080`, `3000`) untuk pengembangan/LAN. |
| [docker-compose.cloud.yml](file:///D:/fastmart%20vanguard/VendGuard-2.0/docker-compose.cloud.yml) & [infra/Caddyfile](file:///D:/fastmart%20vanguard/VendGuard-2.0/infra/Caddyfile) | Menambahkan reverse proxy `caddy:2.10-alpine` (HTTPS otomatis pada port 80/443), mengarahkan `/api/v1/device/*`, `/health/*`, `/remote-display/*` ke `backend:8080` dan sisanya ke `admin:3000`. |
| `docker-compose.scrcpy*.yml` & `infra/scrcpy-pilot/*` | Sidecar opsional (`Dockerfile`, `run.sh`, `session.py` di `:6081`) untuk mengendalikan sesi `ws-scrcpy` (`:6080`) bagi satu perangkat uji. |
| [scripts/Provision-VendGuardKiosk.ps1](file:///D:/fastmart%20vanguard/VendGuard-2.0/scripts/Provision-VendGuardKiosk.ps1) | Provisioning USB via ADB: instalasi APK (cek `aapt`), `-ConfigurePermissions` (Accessibility, `PROJECT_MEDIA`, `SYSTEM_ALERT_WINDOW`, whitelist baterai, `POST_NOTIFICATIONS`), `-SetDeviceOwner`, `-InstallAsSystemApp` (`/system/app` atau Magisk), `-ProtectUninstall`, `-UninstallFromSystem`, `-Reboot`, `-DryRun`. |
| [scripts/Test-VendGuardBoot.ps1](file:///D:/fastmart%20vanguard/VendGuard-2.0/scripts/Test-VendGuardBoot.ps1) | Login ke panel web dan memverifikasi pemulihan otomatis perangkat setelah reboot (uptime baru, monitor aktif, dan opsional uji aksi `-CheckAction`). |
| [scripts/Connect-VendGuardUsbLan.ps1](file:///D:/fastmart%20vanguard/VendGuard-2.0/scripts/Connect-VendGuardUsbLan.ps1) | Mengaktifkan koneksi ADB ke IP privat perangkat uji dari sambungan USB awal. |
| [scripts/Open-VendGuardScrcpy.ps1](file:///D:/fastmart%20vanguard/VendGuard-2.0/scripts/Open-VendGuardScrcpy.ps1) | Membuka sesi `scrcpy.exe` lokal yang terlihat untuk satu perangkat ADB yang sudah diotorisasi. |
| `VendGuard-Tanpa-Docker/` (`Mulai.cmd`, `VendGuard-Lokal.ps1`) | Peluncur uji lokal Windows tanpa Docker (menjalankan PG17 portabel, build biner Go `vendguard.exe`, dan Next.js di port `3100`/`8180`/`55432`). |

### 8.2 Perintah Build, Jalankan & Uji

**1. Menjalankan Full Stack via Docker (Lokal / Cloud)**
```powershell
# Mode lokal
docker compose -f docker-compose.yml -f docker-compose.local.yml up -d --build

# Mode produksi/cloud dengan Caddy HTTPS (butuh DOMAIN & kredensial di .env)
docker compose -f docker-compose.yml -f docker-compose.cloud.yml up -d --build
```

**2. Verifikasi Backend Go**
```powershell
Set-Location 'D:\fastmart vanguard\VendGuard-2.0\backend'
go vet ./...
go test -v ./...
# Untuk menjalankan TestFleetPostgres, set $env:VENDGUARD_TEST_DATABASE_URL terlebih dahulu
```

**3. Verifikasi & Build Web Admin Next.js**
```powershell
Set-Location 'D:\fastmart vanguard\VendGuard-2.0\admin'
pnpm exec tsc --noEmit --incremental false
pnpm build
```

**4. Build & Unit Test Android (SDK + Agent + Demo)**
```powershell
Set-Location 'D:\fastmart vanguard\VendGuard-2.0\android'
.\gradlew.bat "-PvendguardBaseUrl=https://DOMAIN-ANDA/" testDebugUnitTest assembleDebug
```

**5. Provisioning & Uninstall App Sistem via USB**
```powershell
# Pasang Agent + aktifkan izin + proteksi anti-uninstall/cache + promosi App Sistem + reboot
.\scripts\Provision-VendGuardKiosk.ps1 -PackageName com.vendguard.agent -ApkPath .\android\vendguard-agent\build\outputs\apk\debug\vendguard-agent-debug.apk -ConfigurePermissions -ProtectUninstall -Reboot

# Hapus Agent yang sudah ditanam ke /system/app atau modul Magisk + reboot
.\scripts\Provision-VendGuardKiosk.ps1 -PackageName com.vendguard.agent -UninstallFromSystem -Reboot
```

---

## ☁️ 9. Panduan Setup & Deploy ke Cloud (Web, Backend & Database)

Bagian ini menjelaskan langkah lengkap untuk men-deploy **Web Admin Next.js**, **Backend Go API**, dan **PostgreSQL 17** ke server cloud produksi menggunakan HTTPS, baik secara *all-in-one* di VPS Linux (Docker Compose + Caddy — jalur utama resmi) maupun secara terpisah (*split deploy* / native / Managed PostgreSQL).

### 9.1 Topologi Cloud & Prasyarat Server

Pada topologi produksi resmi (`docker-compose.yml` + `docker-compose.cloud.yml`), **hanya Caddy (`:80`, `:443`)** yang terbuka ke internet. Seluruh layanan inti (`postgres:5432`, `backend:8080`, `admin:3000`) terisolasi di dalam jaringan internal Docker.

- **Spesifikasi Minimal VPS Linux:** Ubuntu 22.04/24.04 atau Debian 12 (64-bit), 2 vCPU, 2–4 GB RAM, SSD minimal 20 GB, sinkronisasi waktu NTP aktif.
- **Software Server:** Docker Engine + Docker Compose v2 (`docker compose version`).
- **DNS:** Buat *A record* (dan *AAAA record* jika IPv6) pada domain produksi Anda, misalnya `vendguard.domainanda.com` → IP publik VPS, sebelum menyalakan Caddy agar penerbitan sertifikat TLS otomatis berhasil.
- **Aturan Firewall (Inbound):**
  - **Buka:** `80/tcp` (ACME challenge & redirect HTTPS), `443/tcp` & `443/udp` (HTTPS / HTTP3), serta `22/tcp` (SSH **hanya** dari IP admin / VPN).
  - **Blokir Publik:** `3000` (Next.js), `5432` (PostgreSQL), `8080` (Go API), `5037`, `5555` (ADB), dan seluruh port debug/internal.

```bash
# Contoh konfigurasi UFW di Ubuntu/Debian (sesuaikan IP admin SSH)
sudo ufw default deny incoming
sudo ufw default allow outgoing
sudo ufw allow 80/tcp
sudo ufw allow 443/tcp
sudo ufw allow 443/udp
sudo ufw allow from <IP-ADMIN-ATAU-VPN> to any port 22 proto tcp
sudo ufw enable
sudo ufw status verbose
```

### 9.2 Konfigurasi Environment Produksi (`.env`)

Salin `.env.example` menjadi `.env` di direktori root proyek pada server cloud, batasi izin berkasnya (`chmod 600 .env`), dan jangan pernah menyimpan `.env` ke Git.

| Variabel | Wajib | Nilai Produksi / Keterangan |
|---|---|---|
| `DOMAIN` | **Ya (Cloud)** | Hostname publik tanpa `https://` atau path, mis. `vendguard.domainanda.com`. |
| `POSTGRES_DB`, `POSTGRES_USER`, `POSTGRES_PASSWORD` | **Ya (Docker)** | Nama DB (`vendguard`), user, dan password unik yang panjang. **Jangan diubah** setelah volume terbuat tanpa migrasi role DB. |
| `DATABASE_URL` | **Ya (Managed DB)** | Alternatif `PGHOST`/`PG*` untuk PostgreSQL eksternal: `postgresql://user:pass@host:5432/vendguard?sslmode=verify-full` (tanpa awalan `jdbc:`). |
| `JWT_SECRET` | **Ya** | Kunci acak minimal 32 byte (tidak boleh diawali `ganti-`). Mengubahnya memaksa seluruh operator login ulang. |
| `BOOTSTRAP_ADMIN_USERNAME`, `BOOTSTRAP_ADMIN_PASSWORD` | **Ya (Awal)** | Akun `ADMIN` pertama (password 12–72 byte). Hanya dipakai saat tabel `users` belum memiliki `ADMIN` aktif. |
| `JWT_ISSUER`, `JWT_AUDIENCE`, `JWT_TTL_MINUTES` | Opsional | Default `vendguard-api`, `vendguard-admin`, `480` menit (rentang 1–1440). |
| `DEVICE_ONLINE_WINDOW_SECONDS`, `ACTION_TTL_SECONDS` | Opsional | Default `90` dtk dan `120` dtk (rentang 35–3600). |
| `BACKEND_INTERNAL_URL` | **Ya (Web)** | Alamat internal backend yang diakses BFF Next.js. Default Docker: `http://backend:8080`. |

```bash
# 1. Buat file .env dari template dan batasi hak akses
cp .env.example .env
chmod 600 .env

# 2. Generate secret acak untuk JWT_SECRET dan password DB/Admin
openssl rand -base64 36   # salin ke JWT_SECRET
openssl rand -base64 24   # salin ke POSTGRES_PASSWORD
openssl rand -base64 18   # salin ke BOOTSTRAP_ADMIN_PASSWORD (12-72 byte)
```

> **Catatan Compose:** Jika password/secret mengandung karakter `$` atau spasi, bungkus dengan tanda kutip tunggal (`'...'`) di dalam `.env` agar Docker Compose membacanya secara literal.

### 9.3 Deploy Cloud All-in-One (Docker Compose + Caddy HTTPS — Direkomendasikan)

1. **Siapkan source di server Linux** (clone repo atau unggah rilis):
   ```bash
   git clone <URL-REPO-ANDA> /opt/vendguard
   cd /opt/vendguard
   ```
2. **Edit `.env`** dengan `DOMAIN`, `POSTGRES_*`, `JWT_SECRET`, dan `BOOTSTRAP_ADMIN_*` yang unik. Pastikan **tidak** memakai `docker-compose.local.yml` di server cloud agar port `3000/5432/8080` tidak terekspos.
3. **Validasi komposisi & jalankan stack cloud:**
   ```bash
   docker compose -f docker-compose.yml -f docker-compose.cloud.yml config --quiet
   docker compose -f docker-compose.yml -f docker-compose.cloud.yml up -d --build --wait
   docker compose -f docker-compose.yml -f docker-compose.cloud.yml ps
   ```
4. **Verifikasi kesehatan API, HTTPS, dan Web Admin:**
   ```bash
   curl -fsS https://vendguard.domainanda.com/health/ready
   # Harus menghasilkan: {"status":"ready"}
   docker compose -f docker-compose.yml -f docker-compose.cloud.yml logs --tail 50 caddy backend admin
   ```
   Buka `https://vendguard.domainanda.com/login` di browser, masuk memakai akun bootstrap, lalu segera buat akun operasional masing-masing sesuai prinsip *least privilege* (`VIEWER`, `OPERATOR`, `ADMIN`).
5. **Hubungkan APK Android ke server cloud:**
   Build APK (`vendguard-agent`, `demo-compose`, atau `demo-xml`) dengan properti `-PvendguardBaseUrl` mengarah ke domain HTTPS cloud (tanpa `/api/v1` atau `/login`):
   ```powershell
   Set-Location 'D:\fastmart vanguard\VendGuard-2.0\android'
   .\gradlew.bat "-PvendguardBaseUrl=https://vendguard.domainanda.com/" :vendguard-agent:assembleDebug
   ```
   *(Untuk rilis produksi, gunakan varian `assembleRelease` yang ditandatangani keystore organisasi dengan URL `https://`.)*

### 9.4 Opsi Deploy Terpisah (Web, Backend & DB di Layanan/Server Berbeda)

Jika Anda ingin memisahkan hosting **Backend Go** (mis. VPS / Cloud Run / Kubernetes), **Web Admin Next.js** (mis. VPS / container terpisah), dan **Managed PostgreSQL** (mis. RDS / Cloud SQL / Neon):

1. **Deploy Backend Go (`backend/`):**
   - Build image dari [backend/Dockerfile](file:///D:/fastmart%20vanguard/VendGuard-2.0/backend/Dockerfile) (`golang:1.27.4-alpine` → `alpine:3.23`, user non-root `vendguard`, ekspos `8080`) atau kompilasi biner statis Linux (`CGO_ENABLED=0 GOOS=linux go build -trimpath -o vendguard .`).
   - Set environment `DATABASE_URL=postgresql://...` (gunakan TLS `sslmode=verify-full`), `PORT=8080`, `JWT_SECRET`, `BOOTSTRAP_ADMIN_USERNAME`, dan `BOOTSTRAP_ADMIN_PASSWORD`.
   - Saat container start, `migrate()` otomatis menjalankan seluruh migrasi `001`–`008` secara aman dengan advisory lock.
   - **Wajib untuk Reverse Proxy Backend (Nginx / Caddy / Cloud LB):** matikan buffering response (`proxy_buffering off;`, hormati header `X-Accel-Buffering: no`) dan atur read/send timeout panjang agar stream SSE `/api/v1/devices/presence`, video `/h264`, serta `/input/stream` tidak terputus.
2. **Deploy Web Admin Next.js (`admin/`):**
   - Build image dari [admin/Dockerfile](file:///D:/fastmart%20vanguard/VendGuard-2.0/admin/Dockerfile) (`node:22-alpine` + `pnpm@10.15.0`, ekspos `3000`, menjalankan `./node_modules/.bin/next start`).
   - Set `NODE_ENV=production` dan `BACKEND_INTERNAL_URL` ke URL privat/internal Backend Go (mis. `http://10.0.1.10:8080` atau `https://api.domainanda.com`).
   - Pastikan reverse proxy di depan Next.js mengirim header `X-Forwarded-Proto: https`, karena [api/auth/login/route.ts](file:///D:/fastmart%20vanguard/VendGuard-2.0/admin/app/api/auth/login/route.ts) menetapkan flag `Secure` pada cookie `vendguard_session` berdasarkan header tersebut.
3. **Konfigurasi URL Android pada Deploy Terpisah:**
   - Arahkan `vendguardBaseUrl` pada APK ke domain publik yang meneruskan `/api/v1/device/*` dan `/health/ready` ke Backend Go (bisa memakai satu domain dengan gateway Caddy seperti [infra/Caddyfile](file:///D:/fastmart%20vanguard/VendGuard-2.0/infra/Caddyfile), atau subdomain khusus API seperti `https://api.domainanda.com/`).

### 9.5 Backup Database, Upgrade Aman & Checklist Go-Live

- **Backup PostgreSQL harian** (jangan mengandalkan volume Docker sebagai satu-satunya backup):
  ```bash
  # Dump terkompresi dari container postgres
  docker compose -f docker-compose.yml -f docker-compose.cloud.yml exec -T postgres \
    sh -c 'pg_dump -U "$POSTGRES_USER" -d "$POSTGRES_DB" --format=custom' \
    > "/var/backups/vendguard-$(date +%F-%H%M).dump"
  ```
- **Upgrade versi tanpa menghapus data:**
  ```bash
  # 1. Backup database terlebih dahulu (perintah di atas)
  # 2. Ambil kode terbaru, build ulang, dan recreate container tanpa menghapus volume
  git pull
  docker compose -f docker-compose.yml -f docker-compose.cloud.yml config --quiet
  docker compose -f docker-compose.yml -f docker-compose.cloud.yml up -d --build --wait
  # HINDARI `docker compose down -v` karena menghapus volume PostgreSQL!
  ```
- **Checklist Sebelum Operasional (Go-Live):**
  - Hanya port `80/tcp`, `443/tcp`, `443/udp` (dan SSH terbatas IP/VPN) yang terbuka di firewall cloud.
  - `https://<DOMAIN>/health/ready` mengembalikan `{"status":"ready"}` dengan sertifikat TLS valid.
  - Semua secret di `.env` unik (bukan nilai template `ganti-*`) dan `chmod 600 .env` diterapkan.
  - Backup `pg_dump` terjadwal otomatis dan sudah diuji restore pada database terpisah.
  - Satu unit Android uji sudah didaftarkan dari jaringan toko/seluler berbeda, lolos uji reboot (pulih otomatis), uji cek kesehatan eMMC/UFS, dan uji sesi remote layar.

---

## 🧊 10. Integrasi Vending Machine (VendGuard 2.0 ↔ Fastmart Box App · Fase 2)

Integrasi pada branch **`integrasi`** menghubungkan **VendGuard 2.0** (`com.vendguard.agent`, Backend Go, PostgreSQL, Web Admin Next.js) dengan aplikasi kasir/vending **Fastmart Box App** (`E:\data kerja\FASTRATA_BUANA_PROJECT\V2\fastmart-box-app`, package `id.co.fastmart.box`) untuk memantau **suhu kulkas**, **status pintu**, **peta jalur/slot interaktif (indikator 3 warna)**, **status koneksi serial board TCN**, serta menjalankan **perintah kontroler jarak jauh (Fase 2)**.

### 10.1 Arsitektur IPC Companion Bridge (Zero Serial & Zero Dependency Conflict)

```mermaid
flowchart LR
    Box["Fastmart Box App (id.co.fastmart.box · Kotlin 1.7 · TCN SDK)"] -->|"IPC Broadcast VENDING_TELEMETRY"| Agent["VendGuard Agent (com.vendguard.agent · App Sistem)"]
    Agent -->|"IPC Broadcast VENDGUARD_COMMAND"| Box
    Agent -->|"HTTPS /api/v1/device/vending/*"| Go["Backend Go + PostgreSQL (Migrasi 009)"]
    Go -->|"BFF Proxy + VendingMachinePanel"| Web["Web Admin Next.js (Peta Kabinet & Kontrol Fase 2)"]
```

- **Alasan Memilih IPC Antar-APK (Bukan Menanam AAR Langsung):**
  - `fastmart-box-app` memakai **AGP `7.3.1`**, **Kotlin `1.7.10`**, **Java 8**, **`compileSdk 33`**, **`okhttp 3.10.0`**, dan `libs/tcn_springboard-release.aar`.
  - `VendGuard 2.0` memakai **AGP `9.0.1`**, **Kotlin `2.4.10`**, **Java 17**, **`compileSdk 36`**, dan **`okhttp 5.1.0`**.
  - Dengan IPC Companion Bridge, `fastmart-box-app` **tidak perlu menambah dependency Gradle apa pun** dan tetap menjadi **pemilik tunggal port serial `/dev/ttyS*`** (`VendService` + `TcnVendIF`).
- **Kontrak IPC & Verifikasi Keamanan Pengirim:**
  - **Fastmart Box → VendGuard Agent (`com.vendguard.action.VENDING_TELEMETRY`):** broadcast eksplisit ke `com.vendguard.agent/.vending.VendingTelemetryReceiver` membawa `payload_json` dan token `PendingIntent` (`EXTRA_CALLER_IDENTITY`). Receiver hanya menerima paket jika `creatorPackage == "id.co.fastmart.box"`.
  - **VendGuard Agent → Fastmart Box (`id.co.fastmart.box.action.VENDGUARD_COMMAND`):** broadcast eksplisit ke `id.co.fastmart.box/.feature.admin.ui.VendGuardCommandReceiver` dengan verifikasi `creatorPackage == "com.vendguard.agent"`.
  - **Pengaman Transaksi Pelanggan (*Checkout Safety Guard*):** `ActivityOrderCheckOut` menyetel `VendGuardVendingBridge.setCheckoutActive(true/false)`. Saat pelanggan sedang checkout, perintah kontroler fisik (`TEST_SLOT`, `SET_COOLER`, `QUERY_*`, `SET_LED`, `SET_GLASS_HEATER`) otomatis ditolak dengan aman agar tidak mengganggu transaksi.
  - **Fastmart Box → VendGuard Agent (`com.vendguard.action.VENDING_COMMAND_RESULT`):** mengembalikan status eksekusi (`command_id`, `success`, `message`) yang diteruskan Agent ke `POST /api/v1/device/vending/commands/{id}/result`.

### 10.2 Pemetaan Suhu Kulkas, Indikator Jalur 3 Warna & Kode Error TCN

- **Ambang Suhu Kulkas (Normal `< 23 °C`):**
  - **Normal / Dingin (`< 23 °C`):** indikator hijau pada kabinet virtual, inspector, dan daftar Armada.
  - **Panas / Peringatan (`≥ 23 °C`):** alert merah **"Panas · Minuman tidak dingin"** pada detail mesin dan badge peringatan di daftar Armada.
  - **Sensor Error (`err` / `temperatureSensorOk = false`):** alert merah agar teknisi memeriksa sensor NTC / kabel board.
- **Klasifikasi Indikator Warna Jalur (Konsisten di Android, Backend Go & Web Admin):**

| Indikator | Kode Health | Kondisi Penentuan | Arti Operasional |
|---|---|---|---|
| **Merah** | `RED` | `successCount == 0` dan (`failureCount > 0` atau `boardStatus` error non-0/255) | **Tidak jatuh sama sekali** — jalur gagal terus atau bermasalah pada motor/board; prioritas perbaikan. |
| **Kuning** | `YELLOW` | `successCount > 0` dan (`failureCount > 0` atau `boardStatus` error non-0/255) | **Pernah tidak jatuh** — jalur pernah berhasil tetapi juga pernah gagal jatuh / intermiten. |
| **Hijau** | `GREEN` | `successCount > 0`, `failureCount == 0`, dan `boardStatus == 0` | **Selalu jatuh** — riwayat dispense/uji pada jalur ini 100% berhasil. |
| **Abu-abu** | `UNKNOWN` | `successCount == 0`, `failureCount == 0`, dan `boardStatus` normal/belum dicek | **Belum ada riwayat** — belum ada catatan transaksi atau uji jalur sejak integrasi aktif. |

- **Statistik Persisten & Detail Waktu per Jalur:** `VendGuardVendingBridge` menyimpan `successCount`, `failureCount`, `lastSuccessAt`, `lastFailureAt`, `lastEventAt`, `lastErrCode`, `productName`, dan `stock` (dari Planogram) ke `SharedPreferences("vendguard_vending_bridge")` agar riwayat jatuh tidak hilang saat mesin reboot.
- **Kode Error TCN Utama yang Diterjemahkan Otomatis:** `0` (Normal), `1–3` (Gangguan sensor fotoelektrik), `4` (Barang tidak terdeteksi jatuh oleh drop sensor), `22–25` / `50–53` (Short circuit P-MOS / N-MOS), `72–81` (Motor korsleting/short), `100–103` (Motor putus/open circuit), `128–132` (Motor timeout / board tidak merespons / checksum), `134` / `255` (Jalur tidak tersedia), `144` (Motor berputar tetapi barang tidak jatuh).

### 10.3 Endpoint API & Perintah Kontroler Fase 2

| Endpoint / Perintah | Akses | Parameter & Fungsi |
|---|---|---|
| `POST /api/v1/device/vending/telemetry` | Device Token | Menyimpan snapshot kulkas, pintu, serial board, peta jalur (maks 200 slot), & dispense terakhir ke `device_machine_telemetry`. |
| `POST /api/v1/device/vending/commands/poll` | Device Token | Mengklaim 1 perintah `PENDING` (`FOR UPDATE SKIP LOCKED`) untuk dieksekusi di `fastmart-box-app`. |
| `POST /api/v1/device/vending/commands/{id}/result` | Device Token | Melaporkan hasil eksekusi (`SUCCEEDED`/`FAILED` + pesan) dan mencatat ke `audit_logs`. |
| `POST /api/v1/devices/{id}/vending/commands` | `OPERATOR` / `ADMIN` | Mengantrekan perintah Fase 2 (khusus `device_type = 'VENDING'`) dan mencatat ke `audit_logs`. |
| `QUERY_ALL_SLOTS` · `QUERY_SLOT` | Fase 2 (`slotNo`: 1–300) | Memindai seluruh jalur (1–60) atau 1 jalur spesifik via `TcnVendIF.reqQuerySlotStatus()`. |
| `TEST_SLOT` | Fase 2 (`slotNo`: 1–300) | Menjalankan uji putar motor/spiral jalur terpilih (`TcnVendIF.reqShipTest()`) dengan dialog konfirmasi di Web Admin. |
| `SET_COOLER` | Fase 2 (`targetTempC`: 0–25) | Mengatur target suhu pendingin kulkas via `TcnVendIF.reqOpenCoolSpring(-1, target, 0, 2)`. |
| `SET_LED` · `SET_GLASS_HEATER` | Fase 2 (`enabled`: bool) | Menyalakan/mematikan lampu LED kabinet (`reqSetLedOpen`) atau pemanas kaca anti-embun (`reqSetGlassHeatEnable`). |
| `SYNC_SNAPSHOT` | Fase 2 (tanpa param) | Meminta `fastmart-box-app` segera mengirim ulang snapshot telemetri & peta jalur terbaru. |

### 10.4 Peta File Integrasi (Branch `integrasi` di Kedua Repositori)

| Repositori & File | Peran Utama |
|---|---|
| `VendGuard-2.0/backend/migrations/009_vending_telemetry.sql` | Menambah kolom telemetri kulkas/jalur pada `device_machine_telemetry` dan tabel `vending_commands`. |
| `VendGuard-2.0/backend/vending.go` | Validasi payload vending, `classifySlotHealth()`, validasi perintah Fase 2, serta handler REST device & admin. |
| `VendGuard-2.0/android/vendguard-sdk/.../model/VendingModels.kt` | DTO `VendGuardVendingTelemetry`, `VendGuardVendingSlot`, `VendGuardVendingCommand`, kontrak IPC & pemetaan error TCN. |
| `VendGuard-2.0/android/vendguard-agent/.../vending/VendingTelemetryReceiver.kt` & `VendingCommandDispatcher.kt` | Penerima broadcast terverifikasi dari `id.co.fastmart.box` dan pengirim perintah Fase 2 dengan timeout 25 detik. |
| `VendGuard-2.0/admin/components/organisms/VendingMachinePanel.tsx` & `admin/lib/vending.ts` | Visual interaktif kabinet **Fastmart Vending Machine** (5–8 rak × 10 jalur, kotak `PUSH`, filter 3 warna), inspector detail waktu/error per jalur, alert suhu `≥ 23 °C`, dan tombol kontrol Fase 2 pada tab **Vending & Jalur**. |
| `fastmart-box-app/.../utils/VendGuardVendingBridge.kt` | Bridge *zero-dependency* penyimpan statistik jatuh persisten, parser suhu/error TCN, dan pengirim broadcast IPC ter-throttle. |
| `fastmart-box-app/.../feature/admin/ui/VendGuardCommandReceiver.kt` | Penerima & eksekutor perintah Fase 2 ke `TcnVendIF` dengan verifikasi paket `com.vendguard.agent` & *checkout safety guard*. |
| `fastmart-box-app` (`VendIF.java`, `BaseActivity.kt`, `ActivityOrderCheckOut.kt`, `PlanogramActivity.kt`, `App.kt`, `AndroidManifest.xml`) | Hook pasif callback TCN, sinkronisasi nama produk/stok Planogram, penanda transaksi aktif, dan pendaftaran `<queries>` + receiver. |

---

## 🔒 11. Keamanan, Pengujian & Standar Pengembangan

### 11.1 Ringkasan Kontrol Keamanan
- **RBAC 3 Tingkat:** `VIEWER` (baca armada/inventori/presence), `OPERATOR` (kirim aksi allowlist & remote layar), `ADMIN` (kelola user, toko, lokasi, enrollment/recovery code, ubah tipe, hapus perangkat offline, audit log).
- **Isolasi Kredensial:** JWT web disimpan di cookie `HttpOnly` (`SameSite=Strict`) via BFF proxy; password di-hash dengan `bcrypt` (cost 12); kode enrollment & `deviceToken` hanya disimpan dalam bentuk hash SHA-256 di PostgreSQL dan terenkripsi AES-GCM `AndroidKeyStore` di Android.
- **Prinsip Allowlist:** Perangkat hanya mengeksekusi aksi yang dideklarasikan saat enrollment dan cocok dengan enum backend (`OPEN_MAINTENANCE`, `REFRESH_STATUS`, `DEVICE_OWNER_REBOOT`, `KIOSK_HOME`, `KIOSK_BACK`, `KIOSK_DIAGNOSTICS`); BFF Next.js hanya meneruskan rute yang cocok dengan regex whitelist.
- **Privasi Sesi Layar:** Frame video hanya melewati RAM `screenRelay` Go dengan masa hidup singkat dan tidak pernah ditulis ke database atau disk.

### 11.2 Cakupan Pengujian Otomatis
- **Backend Go (`backend/*_test.go`):** `TestValidation` (validasi input, hierarki role, payload `storageDiagnostic`, validasi telemetri vending, klasifikasi 3 warna jalur & perintah Fase 2), `TestScreenSessionFollowsViewer` (manajemen viewer lease relay layar), `TestFleetPostgres` (end-to-end PostgreSQL bila `VENDGUARD_TEST_DATABASE_URL` diisi), serta `scrcpy_test.go`.
- **Android SDK (`android/vendguard-sdk/src/test/...`):** 8 kelas unit test (27 test): `BaseUrlVerificationTest`, `DeviceThermalCollectorTest`, `DiagnosticModelsTest`, `RecoveryProtocolTest`, `StorageHealthCollectorTest`, `UninstallProtectionTest`, `UrlPolicyTest`, dan `VendingTelemetryTest`.
- **Web Admin:** Pemeriksaan tipe statis `tsc --noEmit --incremental false` dan validasi production build `next build` (belum ada runner unit/e2e JS terpisah).
- **Fastmart Box App:** Verifikasi kompilasi Kotlin 1.7.10 + Java 8 (`:app:compileLocalDebugKotlin :app:compileLocalDebugJavaWithJavac`) pada branch `integrasi`.

### 11.3 Standar Coding & Desain (`AGENTS.md` & `DESIGN.md`)
- Pertahankan kontrak Go API, skema PostgreSQL, RBAC, enrollment, konsen/capture, input remote, dan allowlist aksi saat mengubah UI.
- Gunakan warna merek **Fastmart navy (`#101579`)** untuk aksi utama; pertahankan area kerja operasi pada tema terang dan tampilan layar video Android pada latar gelap.
- Jaga `/design-playground` terbatas hanya pada build development dengan data fixture.
- Simpan URL server Android melalui properti build Gradle (`vendguardBaseUrl`) dan jangan pernah mengekspos token bearer atau rahasia enrollment di luar alur resmi.
