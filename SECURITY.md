# Kebijakan Keamanan

Kontrol keamanan berlaku pada semua host. Untuk server Windows, macOS, atau Linux, bind database/backend/admin ke localhost bila hanya dipublikasikan lewat Caddy dan ngrok. Untuk Andronix, gunakan [panduan native tanpa Docker](docs/ANDRONIX.md); jangan buka PostgreSQL atau backend langsung ke internet. Jalur deployment Compose/cloud dijelaskan di [deployment](docs/DEPLOYMENT.md).

Laporkan kerentanan melalui kanal privat organisasi yang mengoperasikan deployment. Jangan memasukkan token, password, data toko, identitas perangkat, atau log produksi ke issue publik.

## Batas keamanan

- Tidak menerima fitur untuk bypass permission dialog.
- Tidak menerima capture atau kontrol layar tersembunyi.
- Tidak menerima layar hitam untuk menyamarkan sesi.
- Tidak menerima exploit root, `su`, public ADB, atau shell jarak jauh.
- Reboot harus melalui Device Owner resmi.
- Screen sharing harus memakai consent Android per sesi atau integrasi OEM enterprise yang terdokumentasi dan diotorisasi.

## Respons awal

Sertakan versi, komponen, langkah reproduksi aman, dampak, dan saran mitigasi. Putar secret yang mungkin bocor, cabut enrollment code aktif, dan simpan bukti audit sebelum perubahan besar.

