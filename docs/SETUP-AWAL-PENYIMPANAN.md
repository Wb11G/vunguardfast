# Setup awal dan kesehatan penyimpanan

Mesin bisa disiapkan di gudang sebelum lokasi pemasangan ditentukan. Satu mesin memakai satu kode setup. Android tetap meminta nama mesin dan kode pendaftaran.

## Memperbarui instalasi lokal

Perbarui layanan backend dan admin bersama. Migrasi [005](../backend/migrations/005_unassigned_devices.sql) berjalan saat backend mulai dan mengizinkan lokasi kosong pada kode pendaftaran serta perangkat. Lokasi yang sudah ada dan relasi ke tabel lokasi dipertahankan. Gunakan volume PostgreSQL lama. Untuk instalasi Docker lokal standar, jalankan dari folder proyek.

```powershell
docker compose -f docker-compose.yml -f docker-compose.local.yml up -d --build --wait backend admin
```

Gunakan kombinasi file Compose dan nama proyek yang sama dengan instalasi berjalan jika berbeda. Untuk kedua menu ini, aplikasi Android yang sudah mendukung pendaftaran dan pengiriman diagnostik tidak perlu dibangun ulang. APK lama yang belum memiliki pemeriksaan eMMC perlu diperbarui untuk mengirim hasilnya.

## Di gudang

1. Masuk sebagai **ADMIN**, buka **Setup awal** dan pilih masa berlaku kode. Pilihan awal satu jam.
2. Pilih **Buat kode sekali pakai**. Salin kode dan simpan hanya selama diperlukan. Menyembunyikan kode tidak membatalkannya.
3. Di Android, masukkan nama unik seperti `VM-0121` dan kode tersebut. Pilih **Daftarkan perangkat**. Untuk unit yang sudah terdaftar sebelum instalasi ulang, gunakan kode pemulihan mesin lama agar riwayatnya tetap terhubung.
4. Lihat unit di **Setup awal → Belum ditempatkan** atau **Armada**. Daftar diperbarui setiap 15 detik saat halaman aktif. Pilih **Segarkan** untuk memuat segera. Pemeriksaan kondisi dan heartbeat dapat berjalan sebelum penempatan.

## Saat pemasangan

1. Buat toko dan lokasi di **Toko & lokasi** jika tujuan belum tercatat.
2. Buka **Setup awal**. Cari nama mesin atau ID. Cocokkan ID dan model jika beberapa mesin memakai nama yang sama.
3. Pilih toko dan lokasi tujuan, lalu pilih **Tempatkan**. Mesin berpindah dari daftar tunggu dan tetap ada di Armada. Token dan ID perangkat tetap sama. Android tidak perlu mendaftar kembali.
4. Cek lokasi pada ringkasan perangkat. Riwayat tindakan admin tersedia di **Audit**. Penempatan berlaku satu kali. Perpindahan antar toko setelah penempatan berada di luar fitur ini.

![Penempatan pertama](bukti-setup/setup.png)

## Membaca kesehatan penyimpanan

**Penyimpanan** tersedia untuk admin, operator, dan viewer. Menu ini memuat pembacaan terbaru dari setiap mesin, termasuk unit yang belum ditempatkan. Pilih nama mesin untuk membuka Telemetri.

| Indikator | Interpretasi |
|---|---|
| Ruang bebas | Kapasitas dari heartbeat Android. Sisa di bawah 10% masuk filter ruang rendah. |
| Pre-EOL eMMC | Indikator kondisi dari perangkat. Perhatian dan Kritis masuk filter peringatan eMMC. |
| A dan B | Perkiraan porsi umur pakai yang sudah digunakan. Angka ini berbeda dari persentase ruang terisi. |
| Belum diperiksa | Server belum menerima laporan diagnostik. |
| Tidak tersedia | Perangkat melaporkan data tidak dapat dibaca, misalnya karena batas akses atau driver. |
| Pre-EOL kosong | Laporan diterima tetapi nilai Pre-EOL tidak tersedia. |
| Waktu pemeriksaan | Waktu laporan eMMC terakhir diterima, terpisah dari heartbeat. |

Di Android Compose pilih **Status → Buka diagnostik → Cek kesehatan eMMC**. Di XML gunakan tombol cek kesehatan eMMC di daftar dukungan. Perangkat tertentu memerlukan dukungan OEM atau akses root yang sudah diotorisasi. **Segarkan** di web hanya mengambil data yang diterima server. Hasil dapat tetap lama saat perangkat offline. Tidak ada angka kesehatan buatan untuk mesin tanpa data.

![Daftar penyimpanan](bukti-setup/penyimpanan.png)

## Verifikasi 16 Desember 2026

- Build Next.js dan pemeriksaan TypeScript berhasil. Tes Go dan `go vet` lulus. Integrasi PostgreSQL 17.6 lulus untuk skema baru dan lama termasuk pendaftaran, pemulihan, verifikasi hak akses, penempatan ganda, audit, dan retensi diagnostik. Tes unit SDK Android lulus.
- Uji Chrome memakai web produksi lokal, backend Go, PostgreSQL terpisah dan permintaan dari lima perangkat simulasi. Kode pertama dibuat sebelum ada toko atau lokasi. Sesudah penempatan, server menerima heartbeat dari token semula. Uji mencakup lima kondisi eMMC, pencarian lokasi, filter peringatan, tautan Telemetri, serta audit.
- Halaman Armada, Setup awal dan Penyimpanan diuji pada lebar 320, 390, 768, 900, 1024 dan 1440 piksel. [Hasil pengujian](bukti-setup/hasil-uji.json), [setup di ponsel](bukti-setup/setup-mobile.png), [penyimpanan di ponsel](bukti-setup/penyimpanan-mobile.png).
- Pembacaan chip pada mesin fisik dan deployment operasional belum diuji pada perubahan ini. Lihat [kontrak API](API.md#setup-awal-dan-penempatan).
