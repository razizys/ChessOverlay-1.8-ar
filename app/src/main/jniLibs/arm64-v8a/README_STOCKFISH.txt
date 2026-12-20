Folder ini tempat binary native Stockfish 19 (libstockfish.so).
Saat build lewat GitHub Actions (.github/workflows/build-apk.yml), file ini
otomatis diunduh dari rilis resmi sf_19 dan diverifikasi SHA-256-nya.

Untuk build manual di Android Studio:
1. Ekstrak lib/arm64-v8a/libstockfish.so dari "Chess Overlay 1.7 Scan.apk" lama Anda
   (atau unduh stockfish-android-arm64-universal.tar.gz dari rilis sf_19).
2. Letakkan sebagai: app/src/main/jniLibs/arm64-v8a/libstockfish.so
