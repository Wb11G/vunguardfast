# Uji VendGuard di Windows tanpa Docker

Peluncur ini khusus untuk komputer dan folder kerja saat ini. Proyek sumber ada di `D:\fastmart vanguard\VendGuard-2.0`. Peluncur memakai Go, Node.js, hasil build Next.js, cache Go, serta PostgreSQL portabel di folder kerja Codex yang sudah ada. Peluncur yang disalin ke dalam proyek akan memakai folder kerja Codex pada komputer ini jika folder relatif tidak berisi PostgreSQL. Gunakan `-WorkDirectory` untuk menunjuk lokasi lain yang sudah menampung `pg17-qa` dan cache Go.

## Build production dari PowerShell

Hentikan peluncur yang sedang berjalan agar Next.js tidak membaca hasil build yang berubah.

```powershell
Set-Location 'D:\fastmart vanguard\VendGuard-2.0\admin'
# Jalankan instalasi ini hanya jika node_modules belum ada atau dependensi berubah.
# pnpm install --frozen-lockfile
pnpm build
if ($LASTEXITCODE -ne 0) { throw 'Build Next.js gagal' }
Get-Item .next\BUILD_ID

Set-Location ..
.\VendGuard-Tanpa-Docker\Mulai.cmd
```

Next.js menyimpan build di `admin\.next`. Launcher membangun `vendguard.exe` dari source Go saat mulai dan menyimpannya di `work\vendguard-lokal`. PostgreSQL memakai distribusi portabel sehingga tidak perlu dibangun ulang.

## Mulai dari komputer

1. Klik dua kali **Mulai.cmd** di folder ini. Biarkan jendela terbuka.
2. Tunggu tulisan **Siap**. Buka [halaman masuk lokal](http://127.0.0.1:3100/login). Gunakan nama pengguna `admin` dan kata sandi acak yang muncul di jendela. Hindari membagikan tangkapan layar berisi kata sandi ini.
3. Buka **Setup awal** untuk membuat kode sekali pakai tanpa toko atau lokasi. Kode baru diperlukan untuk setiap mesin baru. Setelah registrasi Android, unit muncul di **Belum ditempatkan**.
4. Buka **Penyimpanan** untuk melihat kapasitas. Untuk mengirim laporan eMMC pertama, gunakan **Buka diagnostik → Cek kesehatan eMMC** di Android Compose. Data yang tidak disediakan perangkat akan tetap kosong.
5. Saat selesai, kembali ke jendela peluncur dan tekan **Enter**. Penutupan teratur ini menghentikan web, API dan PostgreSQL. Data pendaftaran tetap disimpan untuk pengujian berikutnya.

| Komponen | Alamat bawaan |
|---|---|
| Web admin | http://127.0.0.1:3100/login |
| API | http://127.0.0.1:8180/health/ready |
| PostgreSQL lokal | `127.0.0.1:55432` |

Tidak perlu menjalankan Docker atau menyalin berkas `.env`. Peluncur memakai database terpisah dan tidak mengimpor data dari Docker. Akun, kredensial dan mesin dari database lain tidak otomatis tersedia. Saat server dimulai ulang, masuk kembali ke web.

## Uji dari HP fisik pada Wi-Fi privat

Secara bawaan server hanya dapat diakses dari komputer. Untuk uji HP fisik, hentikan peluncur dengan Enter, buka PowerShell dari folder ini, lalu jalankan `ipconfig`. Ganti IP contoh dengan IPv4 komputer untuk adaptor yang terhubung ke Wi-Fi pengujian.

```powershell
.\VendGuard-Lokal.ps1 -AlamatApi 192.168.1.20
```

Hanya API yang menggunakan IP LAN tersebut. Web dan PostgreSQL tetap lokal. Dari browser HP buka `http://192.168.1.20:8180/health/ready` dan periksa bahwa respons berisi `ready`. Gunakan jaringan privat tepercaya karena mode debug ini memakai HTTP. Hindari meneruskan port ke internet.

Untuk APK uji Compose, buka terminal kedua. Ganti IP contoh dengan IP yang sama.

```powershell
Set-Location 'D:\fastmart vanguard\VendGuard-2.0\android'
.\gradlew.bat ":demo-compose:assembleDebug" "-PvendguardBaseUrl=http://192.168.1.20:8180"
```

APK berada di `demo-compose\build\outputs\apk\debug\demo-compose-debug.apk`. Untuk XML ganti nama modul menjadi `demo-xml`. Untuk emulator standar Android Studio, gunakan mode lokal bawaan di komputer dan URL build `http://10.0.2.2:8180`.

Gunakan instalasi Android khusus uji yang belum terikat ke server lain. APK baru tidak menimpa pendaftaran yang sudah tersimpan. Jika perangkat operasional sudah terdaftar pada database Docker atau cloud, pertahankan instalasinya dan gunakan unit uji lain.

## Jika ada kendala

- Untuk memeriksa kesiapan saja, jalankan `.\VendGuard-Lokal.ps1 -Uji` dari PowerShell di folder ini. Mode ini menguji login dan rute web, lalu mematikan ketiga layanan secara otomatis.
- Jika port sedang digunakan, hentikan sesi uji sebelumnya atau gunakan misalnya `.\VendGuard-Lokal.ps1 -PortWeb 3101 -PortApi 8181 -PortDb 55433`. Jika port API berubah, sesuaikan URL build Android.
- Data dan log lokal berada di `vendguard-lokal` di dalam direktori `work` yang dipilih peluncur. Kata sandi disimpan melalui ekspor kredensial Windows untuk akun ini. Pertahankan folder tersebut beserta berkas XML, jangan bagikan isinya. Peluncur memakai biner PostgreSQL dari `pg17-qa\bin` di dalam direktori `work`, dengan direktori data sendiri.
- Jika tampilan web belum mengikuti perubahan source, hentikan peluncur, buka folder `D:\fastmart vanguard\VendGuard-2.0\admin`, lalu jalankan `pnpm build`. Bila dependensi belum tersedia, jalankan `pnpm install --frozen-lockfile` terlebih dahulu.
- Backend dibangun ulang dari source setiap peluncuran. Jika cache Go belum lengkap, jalankan dari folder peluncur di terminal baru dengan akses internet yang disetujui.

```powershell
$work = 'C:\Users\USER\Documents\Codex\2026-12-03\referenced-chatgpt-conversation-this-is-an\work'
$env:GOMODCACHE = Join-Path $work 'vg-gomodcache'
Set-Location 'D:\fastmart vanguard\VendGuard-2.0\backend'
go mod download
```

