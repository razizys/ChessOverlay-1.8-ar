# Chess Overlay 1.8 AR — Proyek Siap Build APK

Proyek Android murni Java (`com.anan.chessoverlay`, `minSdk 26`, `targetSdk 34`, tanpa dependensi Maven eksternal) ini sudah dilengkapi **GitHub Actions workflow** sehingga Anda bisa mendapatkan file **`Chess-Overlay-1.8-AR.apk` siap install** dalam beberapa menit langsung dari browser tanpa perlu menginstal Android Studio.

## Cara Mendapatkan File `.apk` Siap Install (via GitHub Actions)

1. Buat repository baru di GitHub (misalnya `chess-overlay-1.8-ar`).
2. Ekstrak seluruh isi file ZIP ini lalu unggah (`git push`) ke branch `main` repository tersebut — **pastikan folder `.github/workflows/build-apk.yml` ikut terunggah**.
   *(Tips: untuk unggah via CLI, jalankan `git init && git add . && git commit -m "v1.8 AR" && git branch -M main && git remote add origin <URL_REPO> && git push -u origin main`.)*
3. Buka tab **Actions** di repository GitHub Anda. Workflow **Build Chess Overlay 1.8 APK** akan berjalan otomatis (mengunduh Stockfish 19 resmi `sf_19` dan memverifikasi SHA-256 `ebb24051aa4a222b4daaf049b882ecf1163d370c128fe02316602643f4d5e426`, mengompilasi proyek, lalu menandatangani APK).
4. Setelah centang hijau, klik run tersebut dan unduh Artifact **`Chess-Overlay-1.8-AR`** → ekstrak → pasang **`Chess-Overlay-1.8-AR.apk`** di ponsel Android arm64 Anda.

## Build Lokal (Opsional via Android Studio)

1. Ekstrak `lib/arm64-v8a/libstockfish.so` dari APK v1.7 lama Anda (atau rilis resmi Stockfish `sf_19`).
2. Salin ke `app/src/main/jniLibs/arm64-v8a/libstockfish.so`.
3. Buka folder ini di Android Studio, lalu pilih **Build → Build Bundle(s)/APK(s) → Build APK(s)**.

## Ringkasan 8 Perbaikan di Versi 1.8 AR

1. **Realtime live scan (`MediaProjection` + `ImageReader`)** di atas aplikasi catur lain (tanpa root & tanpa login, selama target tidak memakai `FLAG_SECURE`).
2. **Slider ukuran papan live (`140–340 dp`, default `200 dp`)** yang langsung tersimpan di `SharedPreferences`.
3. **Format evaluasi ringkas**: contoh `Eval +0.20 (Putih) Depth 20`.
4. **Pemisahan 3 jendela `WindowManager`** (`arHintView`, `controlPanelView`, `miniChipView`) + state machine `OverlayMode` sehingga panel **hilang total saat main** dan tidak muncul-hilang/berkedip sendiri.
5. **Petak saran pink AR menyala** (`ArHintOverlayView`) memakai `Matrix.setPolyToPoly` sehingga presisi pada papan **2D datar maupun papan 3D perspektif/trapesium**.
6. **Ketukan 100% tembus di Android 12+**: `FLAG_NOT_TOUCHABLE` dan `alpha <= 0.75f` mengikuti `maximumObscuringOpacityForTouch`.
7. **Auto-detect papan, sisi Hitam/Putih, dan sinkronisasi langkah berjalan**: filter piksel pink agar tidak terjadi *self-capture*, debounce 2 frame stabil (~450 ms), serta pencocokan perubahan petak terhadap langkah legal (`normal`, `capture`, `en passant`, `rokade`).
8. **Native Stockfish 19 (`sf_19`)**: dieksekusi langsung dari `nativeLibraryDir/libstockfish.so` dengan `useLegacyPackaging = true`.

## Catatan Penggunaan

- Pada **Android 14+**, pilih mode **"Rekam satu aplikasi"** saat izin tangkapan layar muncul agar overlay pink tidak ikut terekam.
- Untuk tema papan 3D sudut miring ekstrem atau bidak artistik, tekan tombol **Kunci** sekali saat posisi awal terlihat agar sistem mengunci 4 sudut dan arah Putih/Hitam secara akurat.
- Gunakan hanya untuk analisis dan latihan pribadi sesuai aturan fair play platform catur.
