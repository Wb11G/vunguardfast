# Sesi dukungan scrcpy di jaringan privat

Skrip otomatis pada halaman ini ditulis untuk Windows PowerShell. Di macOS/Linux, pasang scrcpy dan Android Platform-Tools dari paket OS lalu jalankan `adb`/`scrcpy` secara manual pada PC operator. Andronix tidak menjadi host ADB dalam panduan ini; untuk server VendGuard Andronix tanpa scrcpy, lihat [panduan Andronix](ANDRONIX.md).

VendGuard menyediakan skrip Windows untuk membuka scrcpy resmi pada satu perangkat yang sudah diotorisasi. Jendela scrcpy berjalan di PC operator dan mendukung tampilan, mouse, dan keyboard jika firmware mengizinkannya. Sesinya di luar dashboard web. Alat ini berjalan tanpa akun atau server SaaS.

Untuk pembagian tugas Docker, SDK dan browser, lihat [rancangan kontrol kiosk dari browser](REMOTE_BROWSER.md).

## Siapkan perangkat uji

1. Gunakan perangkat armada yang boleh dikelola. Instal scrcpy dari [rilis Genymobile](https://github.com/Genymobile/scrcpy/releases) dan siapkan [Android SDK Platform-Tools](https://developer.android.com/tools/releases/platform-tools).
2. Untuk menghubungkan PC operator, gunakan USB saat perangkat ada di meja setup, atau Wireless Debugging resmi jika tersedia. Android 11+ mendukung pairing nirkabel pada perangkat yang mendukung fitur itu. Android 7–10 memakai USB untuk mengotorisasi komputer dan memulai koneksi Wi-Fi melalui alur debug lama. Terima dialog RSA atau pairing di unit saat penyiapan. [Panduan ADB Android](https://developer.android.com/tools/adb#connect-to-a-device-over-wi-fi).
3. Gunakan segmen jaringan privat yang hanya dapat diakses PC operator yang ditunjuk. Untuk lintas lokasi, PC/server milikmu harus sudah punya rute privat ke jaringan manajemen perangkat, misalnya lewat VPN yang dikelola sendiri. Saat pairing nirkabel, ikuti syarat jaringan Android dan uji apakah IP dan port perangkat dapat dijangkau melalui rute privat setelah pairing. Hindari port forwarding publik untuk port debug atau server ADB.
4. Setelah perangkat terlihat oleh ADB, ambil nilai serial dari kolom pertama hasil `adb devices -l`. Nilainya dapat berupa serial USB atau identitas koneksi jaringan. Skrip hanya menggunakan koneksi yang sudah aktif dan memilih tepat satu unit.

## Buka scrcpy dari PowerShell

Jalankan dari folder utama VendGuard. Ganti path dengan lokasi scrcpy resmi dan nilai serial dengan target yang sudah diotorisasi.

```powershell
.\scripts\Open-VendGuardScrcpy.ps1 -Serial '<serial-ADB>' -ScrcpyPath 'C:\tools\scrcpy\scrcpy.exe' -CheckOnly
.\scripts\Open-VendGuardScrcpy.ps1 -Serial '<serial-ADB>' -ScrcpyPath 'C:\tools\scrcpy\scrcpy.exe'
```

Jika instalasi Platform-Tools berada di lokasi lain, sertakan `-AdbPath` dengan path lengkap ke `adb.exe`. Tutup jendela scrcpy ketika selesai. Dukungan tombol dan input bergantung pada firmware perangkat.

## Setup USB ke LAN pada unit non-root

Gunakan skrip ini untuk alur ADB lama pada unit milikmu, terutama Android 7–10. Untuk Android 11+ yang mendukung Wireless Debugging, utamakan pairing resmi Android. Jalankan setup pada jaringan manajemen yang membatasi akses dari perangkat lain. Alur TCP lama dapat membuka ADB pada antarmuka jaringan Android. Alamat IP privat saja tidak mengisolasi port.

1. Aktifkan **USB debugging** dari opsi pengembang, sambungkan kabel data, lalu setujui dialog RSA pada Android untuk PC pemasangan. Di PowerShell, jalankan `adb devices -l` dan salin serial USB. Buka informasi jaringan di Android dan ambil alamat IPv4 unit.
2. Dari folder utama VendGuard, ganti serial dan IPv4 pada contoh. Jalankan baris pertama untuk memeriksa serial dan alamat tanpa mengaktifkan mode TCP. Jika sudah cocok, jalankan baris kedua. Biarkan kabel terpasang sampai verifikasi selesai.

   ```powershell
   .\scripts\Connect-VendGuardUsbLan.ps1 -UsbSerial 'SERIAL_USB' -DeviceIp '192.168.1.20' -WhatIf
   $target = .\scripts\Connect-VendGuardUsbLan.ps1 -UsbSerial 'SERIAL_USB' -DeviceIp '192.168.1.20'
   ```

3. Setelah skrip mengembalikan alamat seperti `192.168.1.20:5555`, lepas kabel dan jalankan scrcpy dengan target tersebut. Verifikasi bahwa klik di scrcpy mengubah tampilan perangkat yang dimaksud.

   ```powershell
   .\scripts\Open-VendGuardScrcpy.ps1 -Serial $target -ScrcpyPath 'C:\tools\scrcpy\scrcpy.exe'
   ```

4. Setelah uji selesai, kembalikan unit ke mode USB dengan `adb -s $target usb` atau matikan **USB debugging** pada unit. Jika ADB belum mendeteksi perangkat, cek dukungan kabel data, driver USB, dan dialog RSA. Jika pemeriksaan alamat gagal, pakai IPv4 yang tampil di unit.

Alur ini menyiapkan satu target ADB. Koneksi ulang setelah reboot bergantung pada firmware. Penghubung scrcpy ke browser dan koneksi cloud tetap memerlukan integrasi serta rute jaringan privat.

## Uji setelah listrik mati

Root saja belum memastikan perangkat membuka koneksi ADB yang sudah diotorisasi saat boot. Untuk Android 7–10, setup debug melalui USB hanya membuktikan koneksi berjalan saat diuji. Setelah reboot, perangkat dapat memerlukan setup USB lagi. Pada Android 11+ versi firmware, jaringan, dan pengaturan Wireless Debugging menentukan apakah sesi dapat tersambung kembali. Jika perangkat hilang dari `adb devices` setelah restart, unit itu belum memenuhi target dukungan tanpa teknisi.

Uji dari jaringan berbeda memakai rute privat, putus dan sambungkan kembali listrik unit yang memang disiapkan untuk pilot, lalu pastikan layar tampil dan coba input pada fungsi diagnostik. Dashboard VendGuard tetap menyediakan aksi aplikasi dan berbagi layar dengan persetujuan Android. Penampil scrcpy di browser memerlukan integrasi tambahan.

## Hasil uji lokal

Scrcpy 3.3.1 ditinjau dengan checksum resmi. Skrip memilih emulator Android 13 yang sudah terhubung, menolak serial yang tidak terdaftar, menampilkan gambar, dan meneruskan klik mouse yang membuka aplikasi pada emulator. Uji ini memakai koneksi ADB emulator pada satu PC. Perangkat fisik Rockchip, pairing nirkabel melalui VPN, dan sambung kembali setelah reboot unit belum diuji.

Skrip setup USB diuji dengan simulasi ADB untuk otorisasi, mode `-WhatIf`, IP keliru, verifikasi identitas, dan pemulihan ke USB saat koneksi gagal. Setup pada unit non-root fisik masih perlu diuji.
