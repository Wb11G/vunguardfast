# Rancangan kontrol kiosk dari browser

Jalur kontrol dasar VendGuard dapat dijalankan di Windows, macOS, Linux, atau Andronix; lihat [konfigurasi](CONFIGURATION.md) dan [panduan Andronix](ANDRONIX.md). Integrasi scrcpy yang dibahas di halaman ini bergantung pada layanan/container dan ADB privat, sehingga tidak tersedia pada jalur Andronix tanpa Docker.

VendGuard dapat membuka tampilan scrcpy di bingkai perangkat untuk satu unit yang dipasangkan secara eksplisit ke ADB. Implementasi mengikuti alur **Layar Nyata** di proyek `remote-1`. Caddy meneruskan sambungan browser yang satu origin, backend Go memeriksa akun dan perangkat, dan container menampilkan scrcpy resmi melalui noVNC. Gunakan [panduan setup kontrol scrcpy](SCRCPY_DASHBOARD.md) untuk menjalankan integrasi.

Untuk menguji video serta input scrcpy di browser lokal, gunakan [pilot Docker scrcpy](SCRCPY_BROWSER_PILOT.md). Pilot memakai scrcpy resmi dan noVNC melalui WebSocket serta memiliki login tersendiri.

## Jalur yang dijelaskan panduan lama

| Komponen lama | Fungsi | Bukti di panduan |
|---|---|---|
| Armada Kiosk | APK mendaftar, mengirim status, dan menjalankan aksi host. | Diagnostik berjalan dari web di LAN dan tidak bergantung pada ADB. |
| Sesi LAN | APK mengirim JPEG setelah persetujuan MediaProjection. Dengan Kendali sentuh VendGuard diaktifkan saat provisioning, browser juga mengirim klik dan geser pada gambar. | Pengiriman gambar diuji setelah ADB dilepas. Klik dan geser melalui aksesibilitas masih perlu diuji pada unit fisik. |
| `ws-scrcpy` | Tombol **Layar Nyata** pada `RemoteViewportModal.tsx` membuat iframe berdasarkan serial perangkat. Container memakai ADB di komputer host. | Source ZIP memuat pemilihan serial dan tampilan web. Jalur cloud masih perlu diuji di lingkungan target. |
| FRP dan TURN | FRP meneruskan koneksi, sedangkan TURN merelay media WebRTC ketika diperlukan. | Panduan menyebut APK uji tanpa `libfrpc.so` dan SDK belum memakai WebRTC secara end-to-end. |

## Jalur komunikasi di VendGuard 2.0

```mermaid
flowchart LR
    browser["Browser operator"] -->|"HTTPS dan input sesi WSS"| proxy["Caddy"]
    proxy --> web["Next.js"]
    proxy --> go["Backend Go"]
    go --> db["PostgreSQL dan audit"]
    android["Android kiosk"] -->|"HTTPS enrollment dan heartbeat"| go
    go -->|"Sesi operator terotorisasi"| bridge["Layanan scrcpy privat"]
    bridge <-->|"ADB yang sudah diotorisasi lewat LAN atau rute VPN"| android
```

**SDK Android** tetap memakai URL VendGuard untuk enrollment, heartbeat, telemetri, dan aksi kiosk. Status **Android online** berarti heartbeat diterima. Kesiapan scrcpy diperiksa terpisah setelah operator menekan tombol **Mulai kontrol scrcpy**.

**Docker** menjalankan satu layanan scrcpy pada jaringan privat khusus dengan backend. Admin mengaitkan satu ID perangkat VendGuard dengan endpoint serta serial firmware unit melalui konfigurasi Compose. Backend memverifikasi akses operator sebelum memulai sesi. Browser tidak memperoleh endpoint ADB.

**Next.js** menampilkan noVNC di bingkai HP yang sudah ada. Tombol **Mulai kontrol scrcpy** membuka sesi. Bingkai harus terhubung dalam 45 detik pertama. Setelah terhubung, sesi berjalan selama sambungan kontrol dan akses operator masih aktif. Klik atau fokuskan bingkai untuk mengirim mouse dan keyboard. Aksi host seperti **Diagnostik** tetap memakai antrean VendGuard.

**Caddy** meneruskan HTTPS dan WebSocket sesi yang sudah diautentikasi. Port ADB hanya dapat dijangkau dari layanan pengelola di jaringan privat. Browser mendapat stream dan input sesi perangkat terpilih. Server mengaudit waktu mulai, waktu berhenti, akun operator, dan ID perangkat. [WebSocket pada Caddy](https://caddyserver.com/docs/caddyfile/directives/reverse_proxy#streaming).

Gunakan prototipe `ws-scrcpy` lama sebagai referensi alur. Upstream mendokumentasikan bahwa prototipe tersebut tidak menyediakan otorisasi bawaan. Browser produksi memerlukan pemeriksaan akses VendGuard, termasuk pada saat sambungan WebSocket dibuat, sebelum bisa mengirim input. [Peringatan keamanan ws-scrcpy](https://github.com/NetrisTV/ws-scrcpy#security-warning).

## Otomatisasi lokal dan cloud

1. **Provisioning pertama.** Daftarkan APK ke server VendGuard. Otorisasi ADB pada unit melalui dialog resmi Android. Untuk Android 7–10, jalur debugging melalui Wi-Fi dimulai dengan USB. Untuk Android 11+ gunakan Wireless Debugging jika tersedia pada firmware. Catat versi Android, firmware, dan ID perangkat saat memasangkannya. [Dokumentasi ADB Android](https://developer.android.com/tools/adb#connect-to-a-device-over-wi-fi).
2. **Lokal.** Jalankan Compose di PC pengelola. PC dan Android harus saling bisa menjangkau dari jaringan manajemen. Verifikasi dulu scrcpy resmi dengan [skrip yang sudah ada](SCRCPY_PRIVATE.md#buka-scrcpy-dari-powershell). Lalu uji bahwa proses scrcpy di lingkungan yang dipakai Docker juga bisa menjangkau unit yang sama.
3. **Cloud.** Jalankan Compose dan Caddy pada server sendiri. Pastikan cloud punya rute privat ke jaringan toko, misalnya melalui VPN yang ditangani router toko yang sudah ada. Android dan browser mengakses domain VendGuard melalui HTTPS. Jika Android hanya bisa membuat koneksi HTTPS keluar, heartbeat tetap berfungsi tetapi ADB di server tidak otomatis menjangkau unit. TURN dan Caddy tidak membuat rute tersebut.
4. **Operasi.** Setelah setup, Docker dapat menjalankan layanan dan menyambung ulang ke target yang sudah diotorisasi dan masih dapat dijangkau. Hilangnya rute, perubahan port, atau hilangnya otorisasi membuat status berubah ke **Kontrol layar tidak siap**. Setelah restart Android, ukur apakah setiap firmware benar-benar kembali tanpa USB atau dialog.

Mulai dengan satu perangkat uji LAN. Ulangi pengujian dari jaringan berbeda sebelum memakai konfigurasi cloud. Android yang sudah online tetap bisa menerima aksi kiosk ketika kanal scrcpy belum siap.

## Kriteria pilot

- Unit tampil pada inventaris dengan status heartbeat dan status kontrol yang terpisah.
- Akun operator yang berhak dapat membuka bingkai, melihat layar, memakai mouse serta keyboard, lalu menghentikan sesi. Akun Viewer dan percobaan akses ke ID perangkat lain ditolak.
- Kontrol dari jaringan luar toko bekerja lewat server sendiri dan rute privat. Port debug tidak dapat diakses dari Internet.
- Setelah kabel daya diputus dan unit kembali menyala, sesi baru bisa dibuka tanpa bantuan di mesin. Catat hasil per model dan firmware. Perangkat yang memerlukan pairing ulang belum memenuhi target tanpa teknisi.
