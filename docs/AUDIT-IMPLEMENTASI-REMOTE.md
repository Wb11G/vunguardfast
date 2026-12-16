# Audit implementasi remote VendGuard

Audit ini membandingkan [rencana implementasi](../implementation_plan.md) dengan source pada working tree branch `Development` per 15 Desember 2026. Status **Ada di source** berarti kode ditemukan di proyek lokal. Hasil build, uji fisik, dan penerapan ke cloud dicatat terpisah.

## Status per fase

| Fase | Ada di source | Belum diterapkan atau belum terverifikasi |
| --- | --- | --- |
| **0. Pemulihan dan kesiapan** | Proxy Next.js meneruskan pembuatan kode pemulihan ke endpoint Go khusus admin. Recovery memblokir token lama, membatalkan aksi yang masih tertunda, dan menutup sesi MediaProjection di relay VendGuard. Pendaftaran ulang dengan kode sekali pakai mempertahankan ID dan lokasi. Migrasi 004 dan heartbeat mendukung laporan API Android, Device Owner, kendali sentuh, pengecualian baterai, notifikasi, status monitor, dan status kunci. Web menampilkan laporan di detail perangkat. | Deteksi root untuk memilih jalur remote dan pemilihan Tier 1/2/3 otomatis. Label kesiapan belum menjamin notifikasi permintaan benar-benar tampil di Android. |
| **1. Provisioning gudang** | `Provision-VendGuardKiosk.ps1` memeriksa perangkat USB yang telah mengotorisasi ADB, model, firmware, versi API, dan paket. `-ApkPath` memasang atau memperbarui APK setelah memeriksa nama paket. `-OpenApp` membuka launcher. `-WhatIf` menampilkan aksi pemasangan dan pembukaan tanpa menjalankannya. | Pengaturan Device Owner, aksesibilitas, notifikasi, dan pengecualian baterai masih melalui Android atau jalur enterprise yang didukung OEM. Instalasi USB baru divalidasi dengan simulasi perintah. |
| **2. Tier 1 root** | Jalur MediaProjection yang sudah ada menggunakan H.264 jika didukung, dengan preset 420p, 720p, dan 1080p serta target 30 atau 60 FPS. | Tidak ada daemon root terintegrasi untuk capture, input, atau membangunkan layar. FPS aktual melalui cloud belum diukur pada unit fisik. |
| **3. Tier 2 non-root dan boot** | Receiver boot dan update aplikasi mencoba memulihkan monitor permintaan. Pada Android 10+ ketika VendGuard di latar belakang, permintaan dibuka dari notifikasi. Sesi memakai persetujuan MediaProjection Android. Setelah persetujuan, kendali sentuh dapat digunakan jika telah diaktifkan pada perangkat. | Tidak ada persetujuan otomatis, tangkapan layar cadangan melalui aksesibilitas, atau pemulihan sesi layar tanpa petugas setelah mati listrik. Perilaku boot dan pemulihan jaringan belum diverifikasi pada perangkat fisik. |
| **4. Input real-time** | Go dan SDK Android memakai SSE untuk tap, satu gestur geser, dan tombol yang sudah didukung. Polling dan long polling tersedia sebagai cadangan. Sesi mengikat input ke operator dan perangkat yang berwenang. Kanal berakhir ketika sesi dihentikan. | Drag kontinu dan keyboard penuh lintas aplikasi belum tersedia pada jalur MediaProjection. Latensi SSE melalui cloud belum diukur. |

## Referensi source

- **Recovery dan kesiapan** — [proxy Next.js](../admin/app/api/backend/%5B...path%5D/route.ts), [handler recovery](../backend/inventory.go), [heartbeat dan pendaftaran ulang](../backend/devices.go), [migrasi 004](../backend/migrations/004_remote_readiness.sql), [detail perangkat](../admin/app/devices/%5Bid%5D/page.tsx).
- **Provisioning** — [skrip PowerShell](../scripts/Provision-VendGuardKiosk.ps1) dan [panduan integrasi Android](ANDROID_INTEGRATION.md).
- **Boot, persetujuan dan video** — [receiver boot](../android/vendguard-sdk/src/main/java/com/vendguard/sdk/screen/ScreenMonitorBootReceiver.kt), [monitor permintaan](../android/vendguard-sdk/src/main/java/com/vendguard/sdk/screen/ScreenRequestMonitorService.kt), [alur persetujuan](../android/vendguard-sdk/src/main/java/com/vendguard/sdk/screen/ScreenShareConsent.kt), [layanan berbagi layar](../android/vendguard-sdk/src/main/java/com/vendguard/sdk/screen/ScreenShareService.kt).
- **SSE** — [rute Go](../backend/http.go), [relay dan antrean input](../backend/screen.go), [klien Android](../android/vendguard-sdk/src/main/java/com/vendguard/sdk/screen/ScreenRelayClient.kt), [tes integrasi](../backend/server_test.go).

## Validasi dan risiko operasional

| Pemeriksaan | Hasil terakhir yang tercatat |
| --- | --- |
| Backend Go dan PostgreSQL | Tes integrasi lulus pada skema baru dan lama. Cakupan termasuk recovery, kredensial lama, autentikasi SSE, pengiriman input, dan penghentian aliran. `go vet` lulus. |
| Admin Next.js | TypeScript dan build produksi lulus pada perubahan recovery dan panel kesiapan. Pembaruan SSE berikutnya berada di Go dan SDK Android. |
| Android | Tes unit SDK dan build APK debug Compose serta XML lulus setelah perubahan SSE. |
| Skrip gudang | Simulasi lulus untuk `-WhatIf`, pemasangan, pembukaan aplikasi, dan penolakan nama paket yang tidak cocok. Pelaksanaan pada perangkat fisik belum diuji. |
| Perangkat fisik dan cloud | ADB tidak mendeteksi perangkat pada percobaan validasi terakhir. Belum ada bukti uji setelah mati listrik, akses tanpa petugas, FPS aktual, maupun penerapan build ini ke cloud. |

Panel **Siap menerima permintaan** membaca status monitor dan izin notifikasi tingkat aplikasi. Kanal khusus permintaan berbagi layar masih bisa dibisukan secara terpisah. Pastikan notifikasi tersebut benar-benar muncul sebelum menyatakan unit siap.

Untuk lokasi tanpa petugas, status **lulus** memerlukan uji sesi baru dan kendali setelah reboot serta pemulihan jaringan pada kombinasi model dan firmware yang akan dipakai. Jika jalur tanpa petugas diperlukan, verifikasi dokumentasi API enterprise resmi dari produsen untuk unit tersebut. Pada jalur Android stok, persetujuan MediaProjection berlaku untuk setiap sesi baru. [Dokumentasi MediaProjection](https://developer.android.com/media/grow/media-projection#user-consent)
