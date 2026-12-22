# Lumina Cam

Aplikasi kamera Android orisinal (Kotlin, Jetpack Compose, CameraX).

## Fitur
- Mode: Video, Foto, Potret, Malam hari
- Pilihan lensa dalam mm, terhubung ke ID kamera perangkat (mis. 0, 1, 2, 4, 5)
- Flash: Mati, Nyala, Auto, Senter (torch)
- HDR, AI (penajam warna), Gaya warna (Noir, Hitam putih, Vivid, Murni, Jernih, Sinema, Retro, Hangat, Dingin, Matte)
- Potret: slider kekuatan bokeh (nilai f), 7 gaya bokeh (Klasik, Lembut, Kilau, Cincin, Pusaran, Hati, Bintang)
- Ketuk untuk fokus, cubit untuk zoom, grid, pratinjau galeri

## Cara build: GitHub Actions
Setiap push ke `main` menjalankan workflow **Build APK**. Buka tab **Actions**, tunggu hijau, lalu unduh artefak **LuminaCam-APK** (isinya file .apk).

## Update tanpa hapus aplikasi
Agar APK baru bisa menimpa yang lama, tiga hal ini harus sama/naik:
1. **Kunci penanda tangan SAMA.** Buat sekali, simpan sebagai rahasia repositori
   (Settings > Secrets and variables > Actions): `KEYSTORE_B64` (isi file .jks dalam base64)
   dan `KEYSTORE_PASSWORD`. Kunci TIDAK ikut diunggah ke repositori. Simpan cadangannya;
   jika hilang, aplikasi harus dihapus dulu sebelum bisa diganti versi baru.
   Tanpa rahasia itu, workflow memakai kunci sementara (cukup untuk mencoba build).
2. **applicationId SAMA**: `id.lumina.cam`.
3. **versionCode NAIK**: otomatis (1000 + nomor run GitHub Actions).

## Catatan
- Aplikasi memakai ML Kit untuk memisahkan orang dari latar pada mode Potret (model diunduh/disertakan lewat Google Play services).
- Beberapa HP (termasuk Xiaomi) menyembunyikan ID kamera fisik dari aplikasi pihak ketiga. Kalau satu lensa tidak bisa dibuka lewat ID-nya, aplikasi otomatis memakai zoom pada kamera utama untuk mendekati mm yang sama.
