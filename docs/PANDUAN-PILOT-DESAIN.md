# Meninjau pilot desain VendGuard

Pilot ini mengikuti arah **Operasi Terang dengan konsol video gelap**. Aplikasi sehari-hari tetap membuka UI yang berlaku saat ini. Cabang lokal `codex/vendguard-ui-pilot` memiliki titik acuan `codex/vendguard-ui-baseline` di commit `54b86fcf174334db4a44a4061323d6aeea303b99`.

## Web

Jalankan dari direktori `admin` dalam worktree pilot. Gunakan Node dan pengelola paket sesuai standar repositori.

```powershell
pnpm install --frozen-lockfile
$env:NEXT_PUBLIC_VENDGUARD_DESIGN_PILOT = '1'
$env:BACKEND_INTERNAL_URL = 'http://127.0.0.1:8080'
pnpm dev --hostname 127.0.0.1 -p 3015
```

Sesuaikan `BACKEND_INTERNAL_URL` dengan alamat dan port yang bisa dijangkau oleh proses Next.js. Jika Docker memetakan API ke IPv4 LAN Windows, gunakan alamat tersebut. Playground bisa dibuka saat backend mati. Pilot yang memakai data asli memerlukan backend dan login VendGuard.

1. Buka [Playground](http://127.0.0.1:3015/design-playground), pilih variasi, lalu coba tema, komponen, dan ukuran pratinjau. Setelan tersimpan di browser tersebut.
2. Untuk pilot yang terhubung backend, masuk melalui [Login](http://127.0.0.1:3015/login) di tab lain. Dari Playground, buka **Pilot Armada** atau **Pilot Inventaris**.
3. Di Armada, gunakan pencarian atau filter status dan pilih perangkat untuk membuka konsol. Tindakan di pilot ini menggunakan perangkat dan data dari backend yang dipilih.
4. Pilih **Lihat UI lama** di halaman pilot untuk membandingkan rute yang sama. Di Playground, **Atur ulang** memulihkan setelan awal.

Rute pilot terhubung backend adalah `/?ui=pilot`, `/devices/<id>?ui=pilot`, dan `/inventory?ui=pilot`. Akun dan Audit menampilkan UI yang berlaku saat ini. Contoh pada Playground berjalan di memori browser. Perubahan lokasi dan kode contoh berlaku di pratinjau tersebut.

## Android

Gunakan JDK 17 dan Android SDK sebagaimana dijelaskan di README. Buat build debug terpisah dari direktori `android`.

```powershell
.\gradlew.bat :demo-compose:assembleDebug "-PvendguardDesignPilot=true" "-PvendguardPilotBaseUrl=https://vendguard.example.com"
adb devices
adb -s SERIAL_PERANGKAT install -r .\demo-compose\build\outputs\apk\debug\demo-compose-debug.apk
```

Masukkan alamat HTTPS backend yang dijangkau perangkat sebagai nilai build. Untuk uji LAN dengan build debug, aturan URL privat SDK yang berlaku tetap digunakan. Alamat tersimpan dalam artefak debug sehingga siapa pun yang memiliki APK dapat memeriksanya. Gunakan kredensial enrollment terpisah untuk otorisasi. Tanpa alamat build, halaman Setup menampilkan pesan konfigurasi dan menonaktifkan pendaftaran.

APK tampil sebagai **VendGuard Pilot** dengan ID `com.vendguard.demo.compose.uipilot` dan penyimpanan sendiri. Buka **Setup**, isi nama mesin serta kode enrollment dari lokasi uji, lalu periksa **Status** dan **Dukungan**. Dukungan memanggil telemetri, pemeliharaan, pengaturan aksesibilitas dan baterai, serta layar berbagi yang sudah ada. Jika APK pilot diperbarui dengan alamat baru untuk deployment yang sama, buka **Setup**, pilih **Terapkan konfigurasi build**, lalu konfirmasi pemeriksaan. Layar dialog dan tema aplikasi yang dibawa SDK mengikuti implementasi saat ini.

Mode perangkat Android mengikuti pilihan terang atau gelap sistem. Opsi Glass dan variasi tipografi di Playground merupakan eksplorasi Web.

## Mengembalikan tampilan dan menguji build standar

- **Web**. Set `NEXT_PUBLIC_VENDGUARD_DESIGN_PILOT=0` pada proses pengembangan dan jalankan ulang, atau hapus `?ui=pilot` untuk satu halaman.
- **Android**. Jalankan `.\gradlew.bat :demo-compose:assembleDebug` tanpa kedua properti pilot untuk APK debug standar. APK pilot dapat dikelola sebagai aplikasi terpisah dari pengaturan Android.
- **Git**. Gunakan checkout `Development` yang sudah ada untuk baseline. Tag lokal menjadikan versi pembanding mudah diperiksa dengan `git show codex/vendguard-ui-baseline`. Pilot ini belum perlu digabung ke `Development`.

## Peta desain dan pemeriksaan

| Area | Perlakuan pilot | Sumber |
| --- | --- | --- |
| Armada | Pencarian lokal, filter koneksi, hasil dan kartu telemetri | `admin/app/page.tsx` |
| Detail dan Remote | Tata letak pilot, kanvas gelap, aksi dan sesi yang sama | `admin/app/devices/[id]/page.tsx`, `admin/components/ScreenSession.tsx` |
| Inventaris | Permukaan dan jarak form terkelompok, alur data yang sama | `admin/app/inventory/page.tsx`, `admin/app/design-pilot.css` |
| Playground | Variasi, tema dan kontrol visual, simulasi Web dan Android | `admin/components/DesignPlayground.tsx`, `admin/lib/design-pilot.ts` |
| Android Compose | Status, Setup, Dukungan dengan warna Material dan tema sistem | `android/demo-compose/src/main/java/com/vendguard/demo/compose/DesignPilot.kt` |
| Android XML | Tampilan standar untuk pembanding platform | `android/demo-xml` |

Gunakan `pnpm exec tsc --noEmit --incremental false` untuk cek tipe Web dan `.\gradlew.bat :vendguard-sdk:testDebugUnitTest :demo-compose:assembleDebug :demo-xml:assembleDebug` untuk pengecekan Android standar.
