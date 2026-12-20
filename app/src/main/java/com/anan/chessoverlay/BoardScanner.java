package com.anan.chessoverlay;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Matrix;

import java.util.List;

/**
 * Scanner layar realtime murni Java:
 * 1. Melewati piksel neon pink milik AR overlay (mencegah self-capture feedback loop).
 * 2. Mendeteksi area papan 8x8 otomatis dan menyempurnakan 4 sudut trapesium (2D maupun 3D miring).
 * 3. Membedakan sisi Putih/Hitam di bawah secara otomatis.
 * 4. Debounce 2 frame stabil berturut-turut dan mencocokkan diff 64 petak dengan langkah legal ChessGame.
 */
public class BoardScanner {
    public static final class DetectionResult {
        public final float[] screenCorners; // TL, TR, BR, BL dalam koordinat layar asli
        public final float confidence;
        public final boolean bottomIsWhite;
        public final float[] cellSignature; // 64 nilai kecerahan + 64 energi tepi (total 128)

        public DetectionResult(float[] screenCorners, float confidence,
                               boolean bottomIsWhite, float[] cellSignature) {
            this.screenCorners = screenCorners;
            this.confidence = confidence;
            this.bottomIsWhite = bottomIsWhite;
            this.cellSignature = cellSignature;
        }
    }

    private float[] lockedCorners = null;
    private float[] stableRefSig = null;
    private float[] pendingSig = null;
    private int pendingStableCount = 0;

    // Kalibrasi rata-rata warna petak kosong/putih/hitam (opsional dari posisi awal)
    private boolean calibrated = false;
    private float refTopRowMean = 0f;
    private float refBottomRowMean = 0f;

    public void resetTracking() {
        stableRefSig = null;
        pendingSig = null;
        pendingStableCount = 0;
    }

    public void setManualCorners(float[] corners) {
        if (corners != null && corners.length == 8) {
            lockedCorners = corners.clone();
        } else {
            lockedCorners = null;
        }
    }

    public float[] getLockedCorners() {
        return lockedCorners == null ? null : lockedCorners.clone();
    }

    public void calibrateStartPosition(DetectionResult res) {
        if (res == null) return;
        lockedCorners = res.screenCorners.clone();
        stableRefSig = res.cellSignature.clone();
        pendingSig = null;
        pendingStableCount = 0;
        float topMean = 0f;
        float botMean = 0f;
        for (int c = 0; c < 8; c++) {
            topMean += res.cellSignature[c] + res.cellSignature[8 + c];
            botMean += res.cellSignature[48 + c] + res.cellSignature[56 + c];
        }
        refTopRowMean = topMean / 16f;
        refBottomRowMean = botMean / 16f;
        calibrated = true;
    }

    public boolean isCalibrated() {
        return calibrated;
    }

    /**
     * Memindai 1 frame layar untuk menemukan papan catur (2D atau 3D perspektif ringan).
     * Mengembalikan null jika belum menemukan grid 8x8 yang meyakinkan.
     */
    public DetectionResult scanFrame(Bitmap frame, int originalScreenW, int originalScreenH) {
        if (frame == null || frame.isRecycled()) return null;
        int fw = frame.getWidth();
        int fh = frame.getHeight();
        if (fw < 80 || fh < 80) return null;

        // Jika sudah terkunci, langsung ekstrak signature dari 4 sudut tersebut (sangat cepat!)
        if (lockedCorners != null) {
            float[] scaledCorners = new float[8];
            float sx = (float) fw / originalScreenW;
            float sy = (float) fh / originalScreenH;
            for (int i = 0; i < 4; i++) {
                scaledCorners[i * 2] = lockedCorners[i * 2] * sx;
                scaledCorners[i * 2 + 1] = lockedCorners[i * 2 + 1] * sy;
            }
            float[] sig = sampleBoardSignature(frame, scaledCorners);
            boolean bottomWhite = estimateBottomIsWhite(sig);
            return new DetectionResult(lockedCorners.clone(), 1.0f, bottomWhite, sig);
        }

        // Downscale ke lebar ~240 px untuk deteksi papan cepat
        int sw = Math.min(240, fw);
        int sh = Math.max(80, Math.round(fh * (sw / (float) fw)));
        Bitmap small = Bitmap.createScaledBitmap(frame, sw, sh, true);
        int[] px = new int[sw * sh];
        small.getPixels(px, 0, sw, 0, 0, sw, sh);
        if (small != frame) small.recycle();

        float[] gray = new float[sw * sh];
        boolean[] isPinkOverlay = new boolean[sw * sh];
        for (int i = 0; i < px.length; i++) {
            int c = px[i];
            int r = Color.red(c);
            int g = Color.green(c);
            int b = Color.blue(c);
            // Mask piksel pink AR overlay agar tidak merusak deteksi tepi
            if (r > 205 && g < 115 && b > 85) {
                isPinkOverlay[i] = true;
                gray[i] = 128f;
            } else {
                gray[i] = 0.299f * r + 0.587f * g + 0.114f * b;
            }
        }

        // Hitung energi gradien horizontal & vertikal per baris/kolom
        float[] rowEdge = new float[sh];
        float[] colEdge = new float[sw];
        for (int y = 1; y < sh - 1; y++) {
            int rowOff = y * sw;
            for (int x = 1; x < sw - 1; x++) {
                int idx = rowOff + x;
                if (isPinkOverlay[idx]) continue;
                float gx = Math.abs(gray[idx + 1] - gray[idx - 1]);
                float gy = Math.abs(gray[idx + sw] - gray[idx - sw]);
                if (gx > 18f) rowEdge[y] += 1f;
                if (gy > 18f) colEdge[x] += 1f;
            }
        }

        // Cari pita vertikal papan utama (paling aktif secara tepi kotak-kotak)
        float maxRow = 0f;
        for (float v : rowEdge) if (v > maxRow) maxRow = v;
        if (maxRow < 12f) return null;

        float rowThr = maxRow * 0.34f;
        int bestTop = -1, bestBot = -1, curStart = -1;
        for (int y = 0; y < sh; y++) {
            if (rowEdge[y] >= rowThr) {
                if (curStart < 0) curStart = y;
            } else if (curStart >= 0) {
                if (y - curStart > bestBot - bestTop) {
                    bestTop = curStart;
                    bestBot = y - 1;
                }
                curStart = -1;
            }
        }
        if (curStart >= 0 && sh - curStart > bestBot - bestTop) {
            bestTop = curStart;
            bestBot = sh - 1;
        }
        if (bestBot - bestTop < sh * 0.18f) return null;

        // Perbaiki batas kiri-kanan di baris ATAS dan baris BAWAH secara terpisah
        // agar papan 3D miring/trapesium terdeteksi dengan benar!
        int bandH = Math.max(8, (bestBot - bestTop) / 5);
        int[] topLR = findHorizontalSpan(gray, isPinkOverlay, sw, sh, bestTop, bestTop + bandH);
        int[] botLR = findHorizontalSpan(gray, isPinkOverlay, sw, sh, bestBot - bandH, bestBot);
        if (topLR == null || botLR == null) {
            return null;
        }

        float topW = topLR[1] - topLR[0];
        float botW = botLR[1] - botLR[0];
        float hSpan = bestBot - bestTop;
        if (botW < sw * 0.35f || topW < sw * 0.25f) return null;
        if (hSpan < Math.min(topW, botW) * 0.55f || hSpan > Math.max(topW, botW) * 1.45f) return null;

        float[] candSmall = new float[]{
                topLR[0], bestTop,
                topLR[1], bestTop,
                botLR[1], bestBot,
                botLR[0], bestBot
        };

        // Skor pola papan catur 8x8 (alternasi terang-gelap)
        float checkerScore = evaluateCheckerboard(gray, sw, sh, candSmall);
        if (checkerScore < 0.28f) return null;

        float invX = (float) originalScreenW / sw;
        float invY = (float) originalScreenH / sh;
        float[] screenCorners = new float[]{
                candSmall[0] * invX, candSmall[1] * invY,
                candSmall[2] * invX, candSmall[3] * invY,
                candSmall[4] * invX, candSmall[5] * invY,
                candSmall[6] * invX, candSmall[7] * invY
        };

        float[] frameCorners = new float[]{
                candSmall[0] * ((float) fw / sw), candSmall[1] * ((float) fh / sh),
                candSmall[2] * ((float) fw / sw), candSmall[3] * ((float) fh / sh),
                candSmall[4] * ((float) fw / sw), candSmall[5] * ((float) fh / sh),
                candSmall[6] * ((float) fw / sw), candSmall[7] * ((float) fh / sh)
        };
        float[] sig = sampleBoardSignature(frame, frameCorners);
        boolean bottomWhite = estimateBottomIsWhite(sig);
        return new DetectionResult(screenCorners, checkerScore, bottomWhite, sig);
    }

    private static int[] findHorizontalSpan(float[] gray, boolean[] pink, int sw, int sh, int y0, int y1) {
        y0 = Math.max(1, y0);
        y1 = Math.min(sh - 2, y1);
        int left = sw;
        int right = 0;
        for (int y = y0; y <= y1; y++) {
            int rowOff = y * sw;
            int rowHits = 0;
            int rowL = sw, rowR = 0;
            for (int x = 2; x < sw - 2; x++) {
                int idx = rowOff + x;
                if (pink[idx]) continue;
                float diff = Math.abs(gray[idx + 1] - gray[idx - 1]);
                if (diff > 20f) {
                    if (x < rowL) rowL = x;
                    if (x > rowR) rowR = x;
                    rowHits++;
                }
            }
            if (rowHits >= 6) {
                if (rowL < left) left = rowL;
                if (rowR > right) right = rowR;
            }
        }
        if (right <= left + sw * 0.25f) return null;
        return new int[]{left, right};
    }

    private static float evaluateCheckerboard(float[] gray, int sw, int sh, float[] corners) {
        Matrix m = new Matrix();
        m.setPolyToPoly(new float[]{0, 0, 8, 0, 8, 8, 0, 8}, 0, corners, 0, 4);
        float[] pt = new float[2];
        float[] cellMean = new float[64];
        for (int r = 0; r < 8; r++) {
            for (int c = 0; c < 8; c++) {
                float sum = 0f;
                int cnt = 0;
                for (float dy = 0.2f; dy <= 0.8f; dy += 0.3f) {
                    for (float dx = 0.2f; dx <= 0.8f; dx += 0.3f) {
                        pt[0] = c + dx;
                        pt[1] = r + dy;
                        m.mapPoints(pt);
                        int xi = Math.round(pt[0]);
                        int yi = Math.round(pt[1]);
                        if (xi >= 0 && xi < sw && yi >= 0 && yi < sh) {
                            sum += gray[yi * sw + xi];
                            cnt++;
                        }
                    }
                }
                cellMean[r * 8 + c] = cnt > 0 ? sum / cnt : 128f;
            }
        }
        // Hitung persentase tetangga horizontal/vertikal yang berbeda terang/gelap (di tengah papan juga)
        int pairs = 0;
        int alternating = 0;
        for (int r = 0; r < 8; r++) {
            for (int c = 0; c < 7; c++) {
                float a = cellMean[r * 8 + c];
                float b = cellMean[r * 8 + c + 1];
                float delta = Math.abs(a - b);
                pairs++;
                if (delta > 16f) alternating++;
            }
        }
        for (int r = 0; r < 7; r++) {
            for (int c = 0; c < 8; c++) {
                float a = cellMean[r * 8 + c];
                float b = cellMean[(r + 1) * 8 + c];
                float delta = Math.abs(a - b);
                pairs++;
                if (delta > 16f) alternating++;
            }
        }
        return pairs == 0 ? 0f : (float) alternating / pairs;
    }

    /**
     * Mengambil signature 64 petak (64 rata-rata luminansi + 64 deviasi/energi tepi),
     * mengabaikan piksel pink neon AR overlay agar langkah tetap terbaca saat saran tampil.
     */
    private static float[] sampleBoardSignature(Bitmap frame, float[] frameCorners) {
        int fw = frame.getWidth();
        int fh = frame.getHeight();
        Matrix m = new Matrix();
        m.setPolyToPoly(new float[]{0, 0, 8, 0, 8, 8, 0, 8}, 0, frameCorners, 0, 4);
        float[] sig = new float[128];
        float[] pt = new float[2];

        for (int row = 0; row < 8; row++) {
            for (int col = 0; col < 8; col++) {
                float sum = 0f;
                float sumSq = 0f;
                int cnt = 0;
                for (float dy = 0.22f; dy <= 0.78f; dy += 0.14f) {
                    for (float dx = 0.22f; dx <= 0.78f; dx += 0.14f) {
                        pt[0] = col + dx;
                        pt[1] = row + dy;
                        m.mapPoints(pt);
                        int xi = Math.round(pt[0]);
                        int yi = Math.round(pt[1]);
                        if (xi >= 0 && xi < fw && yi >= 0 && yi < fh) {
                            int p = frame.getPixel(xi, yi);
                            int r = Color.red(p), g = Color.green(p), b = Color.blue(p);
                            if (r > 205 && g < 115 && b > 85) continue; // skip pink AR highlight
                            float lum = 0.299f * r + 0.587f * g + 0.114f * b;
                            sum += lum;
                            sumSq += lum * lum;
                            cnt++;
                        }
                    }
                }
                int idx = row * 8 + col;
                if (cnt > 0) {
                    float mean = sum / cnt;
                    float var = Math.max(0f, (sumSq / cnt) - mean * mean);
                    sig[idx] = mean;
                    sig[64 + idx] = (float) Math.sqrt(var);
                } else {
                    sig[idx] = 128f;
                    sig[64 + idx] = 0f;
                }
            }
        }
        return sig;
    }

    /**
     * Estimasi sisi papan bawah:
     * Membandingkan luminansi 2 baris bawah (index 48..63) vs 2 baris atas (index 0..15).
     * Di posisi awal atau awal-tengah permainan, bidak Putih rata-rata jauh lebih terang dari Hitam.
     */
    private boolean estimateBottomIsWhite(float[] sig) {
        if (calibrated && Math.abs(refBottomRowMean - refTopRowMean) > 6f) {
            return refBottomRowMean > refTopRowMean;
        }
        float topSum = 0f;
        float botSum = 0f;
        for (int i = 0; i < 16; i++) {
            topSum += sig[i];
            botSum += sig[48 + i];
        }
        return botSum >= topSum;
    }

    /**
     * Memproses debounce 2 frame stabil dan mencari langkah legal ChessGame
     * yang paling cocok dengan petak yang berubah di layar.
     * Mengembalikan UCI move (mis. "e2e4") atau null jika tidak ada langkah baru yang terkonfirmasi.
     */
    public String detectConfirmedMove(float[] currentSig, ChessGame game, boolean bottomIsWhite) {
        if (currentSig == null || currentSig.length != 128) return null;

        if (stableRefSig == null) {
            stableRefSig = currentSig.clone();
            pendingSig = null;
            pendingStableCount = 0;
            return null;
        }

        float diffFromRef = meanDiff(currentSig, stableRefSig);
        if (diffFromRef < 4.5f) {
            // Tidak ada perubahan berarti dari posisi stabil terakhir
            pendingSig = null;
            pendingStableCount = 0;
            return null;
        }

        // Pastikan frame benar-benar stabil 2x berturut-turut (mencegah salah baca saat animasi drag)
        if (pendingSig == null || meanDiff(currentSig, pendingSig) > 5.0f) {
            pendingSig = currentSig.clone();
            pendingStableCount = 1;
            return null;
        }
        pendingStableCount++;
        if (pendingStableCount < 2) {
            return null;
        }

        // Hitung skor perubahan tiap petak dalam indeks internal game (rank*8 + file)
        float[] changeScore = new float[64];
        int changedCount = 0;
        for (int screenRow = 0; screenRow < 8; screenRow++) {
            for (int screenCol = 0; screenCol < 8; screenCol++) {
                int sIdx = screenRow * 8 + screenCol;
                float dLum = Math.abs(currentSig[sIdx] - stableRefSig[sIdx]);
                float dStd = Math.abs(currentSig[64 + sIdx] - stableRefSig[64 + sIdx]);
                float score = dLum + dStd * 1.15f;

                int file = bottomIsWhite ? screenCol : (7 - screenCol);
                int rank = bottomIsWhite ? (7 - screenRow) : screenRow;
                changeScore[rank * 8 + file] = score;
                if (score > 16f) changedCount++;
            }
        }

        if (changedCount < 2 || changedCount > 8) {
            // Terlalu sedikit atau papan berganti total (mis. partai baru)
            if (changedCount > 16) {
                stableRefSig = currentSig.clone();
                pendingSig = null;
                pendingStableCount = 0;
            }
            return null;
        }

        // Cari langkah legal dengan kecocokan tertinggi pada petak berubah
        List<ChessGame.Move> legal = game.generateLegalMoves();
        ChessGame.Move bestMove = null;
        float bestScore = Float.NEGATIVE_INFINITY;

        for (ChessGame.Move m : legal) {
            int[] mask = game.changedSquareMaskForMove(m);
            float insideSum = 0f;
            int insideCnt = 0;
            float outsideSum = 0f;
            int outsideCnt = 0;
            for (int i = 0; i < 64; i++) {
                if (mask[i] == 1) {
                    insideSum += changeScore[i];
                    insideCnt++;
                } else {
                    outsideSum += changeScore[i];
                    outsideCnt++;
                }
            }
            if (insideCnt == 0) continue;
            float insideAvg = insideSum / insideCnt;
            float outsideAvg = outsideCnt > 0 ? outsideSum / outsideCnt : 0f;
            float metric = insideAvg - outsideAvg * 1.35f;
            if (metric > bestScore) {
                bestScore = metric;
                bestMove = m;
            }
        }

        stableRefSig = currentSig.clone();
        pendingSig = null;
        pendingStableCount = 0;

        if (bestMove != null && bestScore > 12f) {
            return bestMove.toUci();
        }
        return null;
    }

    private static float meanDiff(float[] a, float[] b) {
        float sum = 0f;
        for (int i = 0; i < 64; i++) {
            sum += Math.abs(a[i] - b[i]) + 0.6f * Math.abs(a[64 + i] - b[64 + i]);
        }
        return sum / 64f;
    }
}
