# Pemulihan perangkat, diagnostik storage, dan sensor vending

## 1. Perangkat dihapus atau dipasang ulang

- Uninstall tidak dapat memberi tahu server. Setelah heartbeat berhenti, perangkat tetap ada di inventaris dan berubah menjadi **Offline**.
- Admin membuka detail mesin, lalu memilih **Buat kode instal ulang (30 menit)**. Kode ini hanya ditampilkan sekali dan langsung memblokir token instalasi lama.
- Pasang/buka ulang VendGuard, masukkan kode tersebut dan nama mesin. Server memakai ulang ID perangkat dan lokasinya, merotasi token, lalu kode hanya bisa dipakai sekali.
- Kode lama yang belum dipakai dicabut ketika admin membuat kode pengganti. Perangkat offline tidak dihapus otomatis supaya riwayat dan audit tidak hilang.
- Endpoint: `POST /api/v1/devices/{id}/recovery-code` (ADMIN) dan endpoint enrollment yang sudah ada.
- Pembuatan kode mengakhiri sesi MediaProjection melalui relay VendGuard, membatalkan aksi yang masih tertunda, dan memblokir autentikasi token lama sebelum kode dipakai.

## 2. Kesehatan eMMC

Pada halaman detail perangkat, kartu **Kesehatan eMMC** menampilkan data pemeriksaan terakhir. Operator di perangkat perlu menekan **Cek kesehatan eMMC (perlu akses root/OEM)**. Pembacaan memakai atribut kernel standar `/sys/block/mmcblk0/device/life_time` dan `pre_eol_info`; tidak mengakses controller vending.

- Root: jika driver menyediakan atribut dan manajer root mengizinkan `su`, sumber tercatat `SYSFS_ROOT`. Persetujuan root Android/manajer root mungkin tetap muncul saat pertama kali.
- Non-root: atribut yang memang dapat dibaca tercatat `SYSFS_USER`; jika tidak ada akses, web menampilkan `–` dan sumber **Tidak tersedia**. Tidak dibuat estimasi wear dari RAM, ruang kosong, atau suhu.
- `life_time` adalah pita 10% standar eMMC, bukan nilai wear presisi. `pre_eol_info` 1/2/3 dipetakan ke Normal/Perhatian/Kritis.
- Banyak perangkat memakai UFS, nama block berbeda, atau tidak mengekspor atribut ini. Untuk kondisi tersebut VendGuard sengaja tidak mengarang health score.

API perangkat: `POST /api/v1/device/diagnostics/storage`, menggunakan token perangkat. Hasil terakhir disimpan satu baris per mesin.

## 3. Sensor pintu dan suhu FASTMART

FASTMART Box saat ini menerima event `CMD_READ_DOOR_STATUS` dan `TEMPERATURE_INFO` dari listener TCN yang sudah dipakai aplikasi. VendGuard menyediakan `VendGuardAgent.updateMachineTelemetry(...)`; panggil dari callback yang sama setelah nilai diterima. Jangan membuat `TcnVendIF` kedua atau meminta pembacaan serial tambahan.

Contoh pemetaan di sisi aplikasi FASTMART (nama variabel sesuaikan dengan listener setempat):

```kotlin
import com.vendguard.sdk.model.VendGuardMachineTelemetry

vendGuardAgent?.updateMachineTelemetry(
    VendGuardMachineTelemetry(
        doorStatus = when (event.m_lParam1) {
            TcnVendEventResultID.DO_OPEN -> "OPEN"
            TcnVendEventResultID.DO_CLOSE -> "CLOSED"
            else -> "UNKNOWN"
        },
    ),
)
```

Untuk `TEMPERATURE_INFO`, teruskan string tampilan yang sudah dipakai FASTMART tanpa menafsirkan ulang formatnya:

```kotlin
val display = event.m_lParam4.toString().let { raw ->
    if (raw.length > 2) raw.substring(2) else raw
}
vendGuardAgent?.updateMachineTelemetry(
    VendGuardMachineTelemetry(temperatureDisplay = display),
)
```

Callback pintu dan suhu dapat datang terpisah; properti yang tidak diberikan mempertahankan pembacaan terakhir di server. `VendGuardAgent` hanya mengirim snapshot callback melalui heartbeat. Contoh source FASTMART tidak diubah oleh perubahan VendGuard ini; integrasikan panggilan di callback aplikasi host saat membangun aplikasi host dengan SDK.

## 4. Video

Remote layar Android yang sudah ada tetap menampilkan layar aplikasi melalui izin MediaProjection Android. Pemeriksaan source FASTMART menemukan kamera scanner barcode, bukan feed kamera interior mesin, RTSP, atau ONVIF. Karena itu kartu **Kamera mesin** menyatakan sumber belum tersedia dan tidak menampilkan video palsu atau membuka scanner yang dipakai transaksi.

Untuk video interior seperti konsep, tentukan dulu kamera mesin dan protokol feed (mis. ONVIF/RTSP dari kamera IP). Setelah itu perlu adapter streaming web yang kompatibel browser, kredensial terpisah, dan uji jaringan. Ini belum aktif di implementasi sekarang.
