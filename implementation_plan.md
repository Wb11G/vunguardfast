# Rencana Implementasi Unattended Remote Control (30/60 FPS, Cloud-Only, Tahan Reboot)

Dokumen ini merancang peningkatan **VendGuard 2.0** agar operator web dapat langsung me-remote unit vending/kiosk Android (7–13+) melalui internet cloud **tanpa popup manual**, **tetap aktif setelah mati listrik/reboot**, dan mendukung **kontrol penuh 30/60 FPS** pada armada yang berisi **kombinasi unit root dan non-root**.

---

## Ringkasan Arsitektur: Adaptive 2-Tier Outbound Engine

Karena server berada di cloud internet tanpa LAN/VPN, **seluruh koneksi video dan input bersifat outbound** (Android → Backend Go Cloud). Karena unit di lapangan ada yang **root (`su`)** dan **non-root**, SDK memilih jalur terbaik secara otomatis:

```mermaid
flowchart TD
    Req["Operator klik Minta Sesi di Web"] --> Mon["ScreenRequestMonitorService / Agent"]
    Mon --> Check{"Cek kapabilitas unit"}
    Check -->|"Tier 1: Ada su / priv-app / ADB loopback permanen"| T1["Privileged Capture & Input Daemon<br/>(SurfaceControl + MediaCodec + InputManager)<br/>0 Popup · Full Keyboard · Bangunkan Layar"]
    Check -->|"Tier 2: Non-Root (Device Owner + Accessibility)"| T2["Auto-Launch + Auto-Consent MediaProjection<br/>(DeviceOwner BAL Exempt + Auto-Tap SystemUI)<br/>Tahan Reboot · H.264 30/60 FPS"]
    Check -->|"Tier 3: Darurat Android 11+"| T3["AccessibilityService.takeScreenshot<br/>(~2-3 FPS fallback)"]
    T1 --> Stream["Outbound HTTPS H.264 + WebSocket Input<br/>Backend Go -> H264Player Web"]
    T2 --> Stream
    T3 --> Stream
```

> [!IMPORTANT]
> **Kompromi jujur per tier:**
> - **Tier 1 (Unit Root / Custom ROM / Persistent ADB):** 100% **tanpa popup sedikit pun**, selamat setelah mati listrik, dan mendukung keyboard/mouse penuh lintas aplikasi.
> - **Tier 2 (Unit Stock Non-Root):** Selamat setelah mati listrik jika sudah di-provisioning 1× (Device Owner + Accessibility + Battery Exempt), namun pada ROM tertentu dialog sistem Android masih **sempat berkedip sekilas (~0,2–0,5 detik)** sebelum diklik otomatis oleh Accessibility Service, dan layar kiosk tidak boleh terkunci PIN.

---

## Rencana Bertahap

### Fase 0 — Kesiapan Perangkat & Perbaikan Proxy Recovery
Menambahkan visibilitas kesiapan remote pada armada dan memperbaiki bug whitelist route yang ditemukan saat audit kode.

- **Admin Next.js**
  - Perbaiki whitelist `allowed.POST` pada [route.ts](file:///d:/fastmart%20vanguard/VendGuard-2.0/admin/app/api/backend/%5B...path%5D/route.ts#L7) agar mencakup `recovery-code`, sehingga tombol kode pemulihan di [page.tsx](file:///d:/fastmart%20vanguard/VendGuard-2.0/admin/app/devices/%5Bid%5D/page.tsx#L67) berfungsi.
  - Tampilkan status kesiapan remote di halaman detail perangkat (misalnya `Tier 1 (Root Daemon)`, `Tier 2 (Device Owner + Auto-Consent)`, atau `Manual Consent`).
- **Backend Go & PostgreSQL**
  - Tambahkan migrasi `004_unattended_remote.sql` (atau kolom JSONB kapabilitas pada `devices`) untuk menyimpan laporan kapabilitas remote terbaru (`captureTier`, `hasRoot`, `isDeviceOwner`, `accessibilityEnabled`, `batteryExempt`, `notificationsEnabled`).
  - Perbarui struct heartbeat dan `deviceSelect` di [devices.go](file:///d:/fastmart%20vanguard/VendGuard-2.0/backend/devices.go).
- **Android SDK**
  - Tambahkan probe ringan di [VendGuardAgent.kt](file:///d:/fastmart%20vanguard/VendGuard-2.0/android/vendguard-sdk/src/main/java/com/vendguard/sdk/VendGuardAgent.kt) untuk melaporkan status `DeviceOwnerRebooter.isSupported()`, `ScreenInputService.isEnabled()`, `BackgroundReliability.isBatteryExempt()`, dan ketersediaan `su` saat heartbeat.

---

### Fase 1 — Skrip Provisioning 1-Klik di Gudang (`scripts/`)
Menyiapkan skrip PowerShell untuk unit baru sebelum dikirim ke toko (cukup 1× colok kabel USB ADB):

- Buat `scripts/Provision-VendGuardKiosk.ps1` dengan langkah otomatis (dan mode `-DryRun` / `-WhatIf`):
  1. Deteksi target USB ADB dan verifikasi package aplikasi host terpasang.
  2. Cek apakah `su` tersedia pada unit tersebut.
  3. Coba set Device Owner (`dpm set-device-owner <pkg>/com.vendguard.sdk.device.VendGuardDeviceAdminReceiver`) jika belum ada akun di perangkat.
  4. Aktifkan `ScreenInputService` lewat `settings put secure enabled_accessibility_services` + `accessibility_enabled 1`.
  5. Berikan permission `PROJECT_MEDIA allow`, `SYSTEM_ALERT_WINDOW allow`, `POST_NOTIFICATIONS` (Android 13+), dan `dumpsys deviceidle whitelist +<pkg>`.

---

### Fase 2 — Tier 1: Zero-Popup Privileged Daemon untuk Unit Root (`su`)
Membuat unit yang sudah root (atau persistent local ADB) berjalan sepenuhnya tanpa dialog sistem dan tetap hidup setelah reboot.

- **Android SDK (`android/vendguard-sdk/`)**
  - Buat modul local privileged runner yang dijalankan melalui `su` (atau loopback ADB jika tersedia) menggunakan `app_process` + `SurfaceControl` / `DisplayManager` + `MediaCodec` (`video/avc`, 420p/720p/1080p, 30/60 FPS) dan `InputManager.injectInputEvent()`.
  - Hubungkan daemon ke proses aplikasi via local UNIX abstract socket, lalu teruskan stream Annex-B H.264 langsung melalui [ScreenRelayClient.kt](file:///d:/fastmart%20vanguard/VendGuard-2.0/android/vendguard-sdk/src/main/java/com/vendguard/sdk/screen/ScreenRelayClient.kt) ke `/api/v1/device/screen/{session}/h264`.
  - Tambahkan dukungan **wake screen** (`KEYCODE_WAKEUP`) dari daemon saat operator memulai sesi sementara layar unit dalam kondisi redup/mati.
  - Pastikan [ScreenShareService.kt](file:///d:/fastmart%20vanguard/VendGuard-2.0/android/vendguard-sdk/src/main/java/com/vendguard/sdk/screen/ScreenShareService.kt) (atau service relay khusus tanpa `mediaProjection` FGS type bila memakai daemon Tier 1) dapat berjalan langsung dari `ScreenRequestMonitorService` tanpa memanggil `ScreenShareActivity`.
  - Pastikan [ScreenMonitorBootReceiver.kt](file:///d:/fastmart%20vanguard/VendGuard-2.0/android/vendguard-sdk/src/main/java/com/vendguard/sdk/screen/ScreenMonitorBootReceiver.kt) dan [BackgroundReliability.kt](file:///d:/fastmart%20vanguard/VendGuard-2.0/android/vendguard-sdk/src/main/java/com/vendguard/sdk/screen/BackgroundReliability.kt) memulihkan monitor setelah boot/update aplikasi.

---

### Fase 3 — Tier 2: Zero-Touch Auto-Consent & Ketahanan Boot untuk Unit Non-Root
Menjamin unit stock non-root tetap bisa di-remote tanpa bantuan manusia setelah mati listrik.

- **Background Activity Launch Android 10–14+**
  - Perbarui [ScreenRequestMonitorService.kt](file:///d:/fastmart%20vanguard/VendGuard-2.0/android/vendguard-sdk/src/main/java/com/vendguard/sdk/screen/ScreenRequestMonitorService.kt#L98-L108): selain `< API 29`, izinkan peluncuran langsung [ScreenShareActivity.kt](file:///d:/fastmart%20vanguard/VendGuard-2.0/android/vendguard-sdk/src/main/java/com/vendguard/sdk/screen/ScreenShareActivity.kt) ketika perangkat berstatus `Device Owner` atau memiliki `Settings.canDrawOverlays(context)` (Android 10–13). Notifikasi tetap dipertahankan sebagai cadangan.
- **Scoped Auto-Consent Dialog**
  - Aktifkan `android:canRetrieveWindowContent="true"` pada [vendguard_screen_input.xml](file:///d:/fastmart%20vanguard/VendGuard-2.0/android/vendguard-sdk/src/main/res/xml/vendguard_screen_input.xml) dan batasi di [ScreenInputService.kt](file:///d:/fastmart%20vanguard/VendGuard-2.0/android/vendguard-sdk/src/main/java/com/vendguard/sdk/screen/ScreenInputService.kt) agar inspeksi node **hanya aktif ketika `packageName == "com.android.systemui"` dan ada token permintaan sesi aktif** (timeout 10 detik).
  - Tambahkan matcher multi-bahasa (Indonesia/Inggris) & Android 14+ spinner (*"Entire screen" / "Seluruh layar"*) untuk mengetuk tombol persetujuan otomatis saat `MediaProjectionPermissionActivity` muncul.
- **Input Teks & Cadangan Darurat**
  - Tambah dukungan `AccessibilityNodeInfo.ACTION_SET_TEXT` pada kolom fokus + opsi **VendGuard Virtual Keyboard (`InputMethodService`)** untuk pengetikan penuh pada unit non-root.
  - Tambah cadangan Tier 3 (`AccessibilityService.takeScreenshot()` pada API 30+) jika `MediaProjection` gagal karena kebijakan vendor.

---

### Fase 4 — Kanal Input Real-Time & Dukungan Keyboard di Backend + Web
Menghilangkan jeda polling 150 ms agar kontrol terasa responsif pada 30/60 FPS dan mendukung ketikan keyboard dari browser.

- **Backend Go ([screen.go](file:///d:/fastmart%20vanguard/VendGuard-2.0/backend/screen.go), [http.go](file:///d:/fastmart%20vanguard/VendGuard-2.0/backend/http.go))**
  - Perluas struct `screenInput` untuk mendukung event `touch` (`down`/`move`/`up`), `text`, dan `keycode` di samping `tap`, `swipe`, dan `key`.
  - Tambah endpoint streaming input outbound (`/api/v1/device/screen/{session}/input/stream` via chunked JSON/SSE atau WebSocket) agar perintah dari web langsung terkirim ke perangkat tanpa menunggu interval polling `150 ms` (tetap jaga `/input` lama untuk kompatibilitas mundur).
  - Pastikan header keepalive & proxy pada [Caddyfile](file:///d:/fastmart%20vanguard/VendGuard-2.0/infra/Caddyfile) aman untuk stream dua arah jangka panjang.
- **Admin Next.js ([ScreenSession.tsx](file:///d:/fastmart%20vanguard/VendGuard-2.0/admin/components/ScreenSession.tsx))**
  - Kirim event pointer `down/move/up` dan event keyboard (`onKeyDown` / input teks) saat bingkai HP sedang fokus.
  - Tampilkan indikator tier & kesiapan unit (mis. `Zero-Popup (Tier 1)` / `Auto-Consent (Tier 2)`).

---

## Rencana Verifikasi & Uji Lapangan

### Validasi Otomatis (Setiap Fase)
- **Backend:** `go test ./...` dan `go vet ./...` di `backend/` (unit + integrasi PostgreSQL untuk schema baru, heartbeat capability, input keyboard/touch stream, dan RBAC).
- **Android:** `.\gradlew.bat testDebugUnitTest assembleDebug` di `android/` (memvalidasi unit test SDK dan kedua APK demo).
- **Admin Web:** `pnpm exec tsc --noEmit --incremental false` dan `pnpm build` di `admin/`.

### Uji Unit Fisik (Root & Non-Root, Android 7–12 & 13+)
1. Jalankan skrip provisioning gudang pada 1 unit root dan 1 unit non-root.
2. **Simulasi mati listrik:** cabut daya unit, nyalakan kembali tanpa kabel USB/ADB terhubung.
3. Tunggu unit kembali online di dashboard cloud (internet-only), lalu klik **Minta sesi layar** (720p/30 FPS dan 60 FPS):
   - Unit Root (Tier 1): pastikan 0 popup, stream H.264 langsung jalan, klik/drag/ketik keyboard berhasil.
   - Unit Non-Root (Tier 2): pastikan auto-launch + auto-accept berjalan tanpa sentuhan teknisi, stream H.264 jalan, klik/drag/teks berhasil.
4. Uji setelah unit berada di **Home / background / aplikasi lain** selama beberapa menit untuk memastikan monitor & layanan aksesibilitas tidak dibunuh oleh sistem/OEM.
