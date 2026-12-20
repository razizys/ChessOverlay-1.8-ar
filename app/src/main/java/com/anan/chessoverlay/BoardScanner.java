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
 * 4. Debounce frame stabil berturut-turut dan mencocokkan occupancy + diff dengan langkah legal ChessGame.
 */
public class BoardScanner {
    public static final class DetectionResult {
        public final float[] screenCorners; // TL, TR, BR, BL dalam koordinat layar asli
        public final float confidence;
        public final boolean bottomIsWhite;
        public final float[] cellSignature; // 64 nilai kecerahan + 64 energi tepi (total 128)
        public final float[][] cellPatches; // 64 patch 12x12 ternormalisasi + 1 brightness (145 nilai)

        public DetectionResult(float[] screenCorners, float confidence,
                               boolean bottomIsWhite, float[] cellSignature, float[][] cellPatches) {
            this.screenCorners = screenCorners;
            this.confidence = confidence;
            this.bottomIsWhite = bottomIsWhite;
            this.cellSignature = cellSignature;
            this.cellPatches = cellPatches;
        }
    }

    public static final int PATCH = 12;
    private static final float OCCUPANCY_STD_THRESHOLD = 20f;

    private float[] lockedCorners = null;
    private float[] stableRefSig = null;
    private float[] pendingSig = null;
    private int pendingStableCount = 0;
    private boolean[] pendingOccupancy = null;
    private int occupancyStableCount = 0;

    private boolean calibrated = false;
    private float refTopRowMean = 0f;
    private float refBottomRowMean = 0f;

    private final java.util.List<java.util.Map<Character, float[]>> templateSets =
            new java.util.ArrayList<>();

    public void resetAll() {
        lockedCorners = null;
        calibrated = false;
        resetTracking();
    }

    public void resetTracking() {
        stableRefSig = null;
        pendingSig = null;
        pendingStableCount = 0;
        pendingOccupancy = null;
        occupancyStableCount = 0;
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
        pendingOccupancy = null;
        occupancyStableCount = 0;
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

    private static boolean isPinkArPixel(int r, int g, int b) {
        // Mask lebih ketat untuk neon pink AR overlay (alpha <= 0.8 di atas berbagai warna papan)
        return r > 190 && g < 125 && b > 75 && (r - g) > 85;
    }

    public DetectionResult scanFrame(Bitmap frame, int originalScreenW, int originalScreenH) {
        if (frame == null || frame.isRecycled()) return null;
        int fw = frame.getWidth();
        int fh = frame.getHeight();
        if (fw < 80 || fh < 80) return null;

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
            return new DetectionResult(lockedCorners.clone(), 1.0f, bottomWhite, sig,
                    sampleBoardPatches(frame, scaledCorners));
        }

        int sw = Math.min(240, fw);
        int sh = Math.max(80, Math.round(fh * (sw / (float) fw)));
        Bitmap small = Bitmap.createScaledBitmap(frame, sw, sh, true);
        int[] px = new int[sw * sh];
        small.getPixels(px, 0, sw, 0, 0, sw, sh);
        if (small != frame) small.recycle();

        float[] gray = new float[sw * sh];
        for (int i = 0; i < px.length; i++) {
            int c = px[i];
            int r = Color.red(c);
            int g = Color.green(c);
            int b = Color.blue(c);
            if (isPinkArPixel(r, g, b)) {
                gray[i] = 128f;
            } else {
                gray[i] = 0.299f * r + 0.587f * g + 0.114f * b;
            }
        }

        double[] integral = new double[(sw + 1) * (sh + 1)];
        for (int y = 0; y < sh; y++) {
            double rowSum = 0;
            for (int x = 0; x < sw; x++) {
                rowSum += gray[y * sw + x];
                integral[(y + 1) * (sw + 1) + x + 1] =
                        integral[y * (sw + 1) + x + 1] + rowSum;
            }
        }

        float bestScore = -1f;
        int bestLeft = -1, bestTop = -1, bestSize = -1;
        int minSize = (int) (sw * 0.78f);
        for (int size = minSize; size <= sw; size += 3) {
            for (int left = 0; left + size <= sw; left += 3) {
                for (int top = 0; top + size <= sh; top += 3) {
                    float score = checkerContrast(integral, sw, left, top, size)
                            * (float) Math.sqrt((double) size / sw);
                    if (score > bestScore) {
                        bestScore = score;
                        bestLeft = left;
                        bestTop = top;
                        bestSize = size;
                    }
                }
            }
        }
        if (bestSize < 0 || bestScore < 30f) return null;

        for (int size = Math.max(minSize, bestSize - 3); size <= Math.min(sw, bestSize + 3); size++) {
            for (int left = Math.max(0, bestLeft - 3); left <= Math.min(sw - size, bestLeft + 3); left++) {
                for (int top = Math.max(0, bestTop - 3); top <= Math.min(sh - size, bestTop + 3); top++) {
                    float score = checkerContrast(integral, sw, left, top, size)
                            * (float) Math.sqrt((double) size / sw);
                    if (score > bestScore) {
                        bestScore = score;
                        bestLeft = left;
                        bestTop = top;
                        bestSize = size;
                    }
                }
            }
        }

        float fx = (float) fw / sw;
        float fy = (float) fh / sh;
        int[] refined = refineToGrid(frame, Math.round(bestLeft * fx),
                Math.round(bestTop * fy), Math.round(bestSize * fx));
        int fLeft = refined[0], fTop = refined[1], fSize = refined[2];

        float invX = (float) originalScreenW / fw;
        float invY = (float) originalScreenH / fh;
        float[] screenCorners = new float[]{
                fLeft * invX, fTop * invY,
                (fLeft + fSize) * invX, fTop * invY,
                (fLeft + fSize) * invX, (fTop + fSize) * invY,
                fLeft * invX, (fTop + fSize) * invY
        };
        float[] frameCorners = new float[]{
                fLeft, fTop, fLeft + fSize, fTop,
                fLeft + fSize, fTop + fSize, fLeft, fTop + fSize
        };
        float[] sig = sampleBoardSignature(frame, frameCorners);
        boolean bottomWhite = estimateBottomIsWhite(sig);
        return new DetectionResult(screenCorners, Math.min(1f, bestScore / 90f), bottomWhite, sig,
                sampleBoardPatches(frame, frameCorners));
    }

    private static float checkerContrast(double[] integral, int sw,
                                         int left, int top, int size) {
        float sq = size / 8f;
        double light = 0, dark = 0;
        for (int r = 0; r < 8; r++) {
            for (int c = 0; c < 8; c++) {
                int x0 = (int) (left + (c + 0.25f) * sq);
                int x1 = Math.max(x0 + 1, (int) (left + (c + 0.75f) * sq));
                int y0 = (int) (top + (r + 0.25f) * sq);
                int y1 = Math.max(y0 + 1, (int) (top + (r + 0.75f) * sq));
                double sum = integral[y1 * (sw + 1) + x1] - integral[y0 * (sw + 1) + x1]
                        - integral[y1 * (sw + 1) + x0] + integral[y0 * (sw + 1) + x0];
                double mean = sum / ((x1 - x0) * (y1 - y0));
                if ((r + c) % 2 == 0) light += mean;
                else dark += mean;
            }
        }
        return (float) ((light - dark) / 32.0);
    }

    private static int[] refineToGrid(Bitmap frame, int left0, int top0, int size0) {
        int fw = frame.getWidth(), fh = frame.getHeight();
        int[] px = new int[fw * fh];
        frame.getPixels(px, 0, fw, 0, 0, fw, fh);
        float[] gray = new float[fw * fh];
        for (int i = 0; i < px.length; i++) {
            int r = Color.red(px[i]), g = Color.green(px[i]), b = Color.blue(px[i]);
            gray[i] = isPinkArPixel(r, g, b) ? 128f
                    : 0.299f * r + 0.587f * g + 0.114f * b;
        }
        int range = Math.max(6, size0 / 25);
        int bestL = left0, bestT = top0, bestS = size0;
        double bestScore = -1;
        for (int size = Math.max(80, size0 - range); size <= size0 + range; size += 2) {
            for (int left = Math.max(0, left0 - range); left <= Math.min(fw - size, left0 + range); left += 2) {
                for (int top = Math.max(0, top0 - range); top <= Math.min(fh - size, top0 + range); top += 2) {
                    double score = gridEdgeScore(gray, fw, fh, left, top, size);
                    if (score > bestScore) {
                        bestScore = score;
                        bestL = left;
                        bestT = top;
                        bestS = size;
                    }
                }
            }
        }
        return new int[]{bestL, bestT, bestS};
    }

    private static double gridEdgeScore(float[] gray, int fw, int fh,
                                        int left, int top, int size) {
        float sq = size / 8f;
        double score = 0;
        int step = Math.max(2, size / 120);
        for (int i = 0; i <= 8; i++) {
            int x = Math.min(fw - 2, Math.max(1, Math.round(left + i * sq)));
            int y = Math.min(fh - 2, Math.max(1, Math.round(top + i * sq)));
            double vSum = 0, hSum = 0;
            int cnt = 0;
            for (int yy = top; yy < top + size; yy += step) {
                vSum += Math.abs(gray[yy * fw + x + 1] - gray[yy * fw + x - 1]);
                cnt++;
            }
            for (int xx = left; xx < left + size; xx += step) {
                hSum += Math.abs(gray[(y + 1) * fw + xx] - gray[(y - 1) * fw + xx]);
            }
            score += (vSum + hSum) / Math.max(1, cnt);
        }
        return score;
    }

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
                            if (isPinkArPixel(r, g, b)) continue;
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

    private static float[][] sampleBoardPatches(Bitmap frame, float[] frameCorners) {
        int fw = frame.getWidth();
        int fh = frame.getHeight();
        Matrix m = new Matrix();
        m.setPolyToPoly(new float[]{0, 0, 8, 0, 8, 8, 0, 8}, 0, frameCorners, 0, 4);
        float[][] patches = new float[64][PATCH * PATCH + 1];
        float[] pt = new float[2];
        for (int row = 0; row < 8; row++) {
            for (int col = 0; col < 8; col++) {
                float[] patch = patches[row * 8 + col];
                float sum = 0f;
                for (int py = 0; py < PATCH; py++) {
                    for (int px = 0; px < PATCH; px++) {
                        pt[0] = col + 0.14f + 0.72f * (px + 0.5f) / PATCH;
                        pt[1] = row + 0.14f + 0.72f * (py + 0.5f) / PATCH;
                        m.mapPoints(pt);
                        int xi = Math.round(pt[0]);
                        int yi = Math.round(pt[1]);
                        float lum = 128f;
                        if (xi >= 0 && xi < fw && yi >= 0 && yi < fh) {
                            int pix = frame.getPixel(xi, yi);
                            int r = Color.red(pix), g = Color.green(pix), b = Color.blue(pix);
                            if (!isPinkArPixel(r, g, b)) {
                                lum = 0.299f * r + 0.587f * g + 0.114f * b;
                            }
                        }
                        patch[py * PATCH + px] = lum;
                        sum += lum;
                    }
                }
                float mean = sum / (PATCH * PATCH);
                float var = 0f;
                for (int i = 0; i < PATCH * PATCH; i++) var += (patch[i] - mean) * (patch[i] - mean);
                float std = (float) Math.sqrt(var / (PATCH * PATCH));
                for (int i = 0; i < PATCH * PATCH; i++) {
                    patch[i] = std > 1f ? (patch[i] - mean) / std : 0f;
                }
                patch[PATCH * PATCH] = (mean - 128f) / 12f;
            }
        }
        return patches;
    }

    public boolean hasAllPieceTemplates() {
        for (java.util.Map<Character, float[]> set : templateSets) {
            if (set.size() >= 12) return true;
        }
        return false;
    }

    public int templateCount() {
        int max = 0;
        for (java.util.Map<Character, float[]> set : templateSets) {
            max = Math.max(max, set.size());
        }
        return max;
    }

    private double knownBoardDistance(java.util.Map<Character, float[]> set,
                                      float[][] patches, ChessGame game, boolean bottomIsWhite) {
        double total = 0;
        int count = 0;
        for (int screenRow = 0; screenRow < 8; screenRow++) {
            for (int screenCol = 0; screenCol < 8; screenCol++) {
                int file = bottomIsWhite ? screenCol : (7 - screenCol);
                int rank = bottomIsWhite ? (7 - screenRow) : screenRow;
                char piece = game.getPiece(file, rank);
                if (piece == 0) continue;
                float[] tpl = set.get(piece);
                if (tpl == null) return Double.MAX_VALUE;
                float[] patch = patches[screenRow * 8 + screenCol];
                double d = 0;
                for (int i = 0; i < patch.length; i++) {
                    double diff = patch[i] - tpl[i];
                    d += diff * diff;
                }
                total += d;
                count++;
            }
        }
        return count == 0 ? Double.MAX_VALUE : total / count;
    }

    public boolean learnTemplates(float[][] patches, ChessGame game, boolean bottomIsWhite) {
        if (patches == null) return false;
        java.util.Map<Character, float[]> bestSet = null;
        double bestDist = Double.MAX_VALUE;
        for (java.util.Map<Character, float[]> set : templateSets) {
            double d = knownBoardDistance(set, patches, game, bottomIsWhite);
            if (d < bestDist) {
                bestDist = d;
                bestSet = set;
            }
        }
        boolean learnedNew = false;
        if (bestSet == null || bestDist > 100.0) {
            bestSet = new java.util.HashMap<>();
            templateSets.add(bestSet);
            if (templateSets.size() > 4) templateSets.remove(0);
            learnedNew = true;
        }
        for (int screenRow = 0; screenRow < 8; screenRow++) {
            for (int screenCol = 0; screenCol < 8; screenCol++) {
                int file = bottomIsWhite ? screenCol : (7 - screenCol);
                int rank = bottomIsWhite ? (7 - screenRow) : screenRow;
                char piece = game.getPiece(file, rank);
                if (piece == 0) continue;
                float[] patch = patches[screenRow * 8 + screenCol];
                float[] tpl = bestSet.get(piece);
                if (tpl == null) {
                    bestSet.put(piece, patch.clone());
                    learnedNew = true;
                } else {
                    float alpha = 0.15f;
                    for (int i = 0; i < tpl.length; i++) {
                        tpl[i] += alpha * (patch[i] - tpl[i]);
                    }
                }
            }
        }
        return learnedNew;
    }

    public char[] classifyBoard(float[] sig, float[][] patches, boolean bottomIsWhite) {
        if (patches == null || !hasAllPieceTemplates()) return null;
        boolean[] occ = occupancyOf(sig, bottomIsWhite);
        char[] bestBoard = null;
        double bestAvgDist = Double.MAX_VALUE;

        for (java.util.Map<Character, float[]> set : templateSets) {
            if (set.size() < 12) continue;

            // Hitung ambang kecerahan relatif Putih vs Hitam dari set template tema ini
            float whiteLumSum = 0f, blackLumSum = 0f;
            int wCnt = 0, bCnt = 0;
            for (java.util.Map.Entry<Character, float[]> e : set.entrySet()) {
                float lum = e.getValue()[PATCH * PATCH];
                if (Character.isUpperCase(e.getKey())) {
                    whiteLumSum += lum;
                    wCnt++;
                } else {
                    blackLumSum += lum;
                    bCnt++;
                }
            }
            float colorMidpoint = (wCnt > 0 && bCnt > 0)
                    ? ((whiteLumSum / wCnt) + (blackLumSum / bCnt)) * 0.5f : 0f;

            char[] board = new char[64];
            int whiteKings = 0, blackKings = 0, whitePawns = 0, blackPawns = 0, total = 0;
            double distSum = 0;
            int badColorCount = 0;

            for (int screenRow = 0; screenRow < 8; screenRow++) {
                for (int screenCol = 0; screenCol < 8; screenCol++) {
                    int file = bottomIsWhite ? screenCol : (7 - screenCol);
                    int rank = bottomIsWhite ? (7 - screenRow) : screenRow;
                    int idx = rank * 8 + file;
                    if (!occ[idx]) {
                        board[idx] = 0;
                        continue;
                    }
                    float[] patch = patches[screenRow * 8 + screenCol];
                    float patchBrightness = patch[PATCH * PATCH];

                    char best = 0;
                    double bestDist = Double.MAX_VALUE;
                    for (java.util.Map.Entry<Character, float[]> e : set.entrySet()) {
                        float[] tpl = e.getValue();
                        double d = 0;
                        for (int i = 0; i < patch.length; i++) {
                            double diff = patch[i] - tpl[i];
                            d += diff * diff;
                        }
                        if (d < bestDist) {
                            bestDist = d;
                            best = e.getKey();
                        }
                    }

                    if (best != 0) {
                        boolean expectedWhite = Character.isUpperCase(best);
                        boolean patchLooksWhite = patchBrightness >= colorMidpoint;
                        if (expectedWhite != patchLooksWhite && Math.abs(patchBrightness - colorMidpoint) > 0.6f) {
                            char opposite = (char) (best ^ 0x20);
                            float[] oppTpl = set.get(opposite);
                            if (oppTpl != null) {
                                double oppDist = 0;
                                for (int i = 0; i < patch.length; i++) {
                                    double diff = patch[i] - oppTpl[i];
                                    oppDist += diff * diff;
                                }
                                if (oppDist < bestDist * 1.45) {
                                    bestDist = oppDist;
                                    best = opposite;
                                } else {
                                    badColorCount++;
                                }
                            } else {
                                badColorCount++;
                            }
                        }
                    }

                    board[idx] = best;
                    distSum += bestDist;
                    total++;
                    if (best == 'K') whiteKings++;
                    else if (best == 'k') blackKings++;
                    else if (best == 'P') whitePawns++;
                    else if (best == 'p') blackPawns++;
                }
            }

            if (whiteKings != 1 || blackKings != 1 || whitePawns > 8 || blackPawns > 8) continue;
            if (total > 32 || total < 2) continue;
            if (total > 4 && badColorCount > total * 0.25) continue;

            String fen = boardToFen(board, 'w');
            ChessGame tempGame = new ChessGame();
            try {
                tempGame.loadFen(fen);
            } catch (Exception e) {
                continue;
            }

            double avg = total == 0 ? Double.MAX_VALUE : distSum / total;
            if (avg < bestAvgDist) {
                bestAvgDist = avg;
                bestBoard = board;
            }
        }
        return bestBoard;
    }

    public static String boardToFen(char[] board, char fallbackTurn) {
        StringBuilder fen = new StringBuilder();
        for (int rank = 7; rank >= 0; rank--) {
            int empty = 0;
            for (int file = 0; file < 8; file++) {
                char c = board[rank * 8 + file];
                if (c == 0) {
                    empty++;
                } else {
                    if (empty > 0) { fen.append(empty); empty = 0; }
                    fen.append(c);
                }
            }
            if (empty > 0) fen.append(empty);
            if (rank > 0) fen.append('/');
        }
        fen.append(' ').append(fallbackTurn).append(" - - 0 1");
        return fen.toString();
    }

    public String serializeTemplates() {
        StringBuilder sb = new StringBuilder();
        for (java.util.Map<Character, float[]> set : templateSets) {
            for (java.util.Map.Entry<Character, float[]> e : set.entrySet()) {
                sb.append(e.getKey());
                for (float v : e.getValue()) {
                    sb.append(',').append(Math.round(v * 1000f));
                }
                sb.append(';');
            }
            sb.append('#');
        }
        return sb.toString();
    }

    public void deserializeTemplates(String data) {
        if (data == null || data.isEmpty()) return;
        try {
            for (String setData : data.split("#")) {
                if (setData.isEmpty()) continue;
                java.util.Map<Character, float[]> set = new java.util.HashMap<>();
                for (String part : setData.split(";")) {
                    if (part.length() < 2) continue;
                    char piece = part.charAt(0);
                    String[] nums = part.substring(2).split(",");
                    if (nums.length != PATCH * PATCH + 1) continue;
                    float[] tpl = new float[PATCH * PATCH + 1];
                    for (int i = 0; i < tpl.length; i++) tpl[i] = Integer.parseInt(nums[i]) / 1000f;
                    set.put(piece, tpl);
                }
                if (!set.isEmpty()) templateSets.add(set);
            }
        } catch (Exception ignored) {
        }
    }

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

    public String detectConfirmedMove(float[] currentSig, ChessGame game, boolean bottomIsWhite) {
        if (currentSig == null || currentSig.length != 128) return null;

        boolean[] observed = occupancyOf(currentSig, bottomIsWhite);
        if (pendingOccupancy == null || !java.util.Arrays.equals(observed, pendingOccupancy)) {
            pendingOccupancy = observed;
            occupancyStableCount = 1;
            return null;
        }
        if (++occupancyStableCount < 2) return null;

        int mismatchNow = occupancyMismatch(game, observed);
        if (mismatchNow == 0) {
            stableRefSig = currentSig.clone();
            pendingSig = null;
            pendingStableCount = 0;
            return null;
        }

        // Utama: resync BFS maks 4 ply berbasis kecocokan occupancy penuh (mm == 0)
        String resync = findResyncMove(game, observed, 4);
        if (resync != null) {
            stableRefSig = currentSig.clone();
            pendingSig = null;
            pendingStableCount = 0;
            return resync;
        }

        // Jika occupancy tidak cocok persis, hindari mengarang langkah dari diff lemah.
        if (stableRefSig == null) {
            stableRefSig = currentSig.clone();
            pendingSig = null;
            pendingStableCount = 0;
            return null;
        }

        float diffFromRef = meanDiff(currentSig, stableRefSig);
        if (diffFromRef < 5.5f) {
            pendingSig = null;
            pendingStableCount = 0;
            return null;
        }

        if (pendingSig == null || meanDiff(currentSig, pendingSig) > 4.5f) {
            pendingSig = currentSig.clone();
            pendingStableCount = 1;
            return null;
        }
        pendingStableCount++;
        if (pendingStableCount < 2) {
            return null;
        }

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
                if (score > 18f) changedCount++;
            }
        }

        if (changedCount < 2 || changedCount > 6) {
            if (changedCount > 16) {
                stableRefSig = currentSig.clone();
                pendingSig = null;
                pendingStableCount = 0;
            }
            return null;
        }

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
            float metric = insideAvg - outsideAvg * 1.5f;
            if (metric > bestScore) {
                bestScore = metric;
                bestMove = m;
            }
        }

        stableRefSig = currentSig.clone();
        pendingSig = null;
        pendingStableCount = 0;

        if (bestMove != null && bestScore > 16f) {
            // Validasi akhir: langkah kandidat tidak boleh memperburuk mismatch occupancy
            ChessGame sim = game.copy();
            if (sim.applyMove(bestMove, false) && occupancyMismatch(sim, observed) <= 1) {
                return bestMove.toUci();
            }
        }
        return null;
    }

    private static boolean[] occupancyOf(float[] sig, boolean bottomIsWhite) {
        boolean[] occ = new boolean[64];
        for (int screenRow = 0; screenRow < 8; screenRow++) {
            for (int screenCol = 0; screenCol < 8; screenCol++) {
                int sIdx = screenRow * 8 + screenCol;
                int file = bottomIsWhite ? screenCol : (7 - screenCol);
                int rank = bottomIsWhite ? (7 - screenRow) : screenRow;
                occ[rank * 8 + file] = sig[64 + sIdx] > OCCUPANCY_STD_THRESHOLD;
            }
        }
        return occ;
    }

    public boolean matchesGame(float[] sig, ChessGame game, boolean bottomIsWhite) {
        return occupancyMismatch(game, occupancyOf(sig, bottomIsWhite)) == 0;
    }

    private static int occupancyMismatch(ChessGame game, boolean[] observed) {
        int mismatch = 0;
        for (int rank = 0; rank < 8; rank++) {
            for (int file = 0; file < 8; file++) {
                boolean occupied = game.getPiece(file, rank) != 0;
                if (occupied != observed[rank * 8 + file]) mismatch++;
            }
        }
        return mismatch;
    }

    private static String findResyncMove(ChessGame game, boolean[] observed, int maxDepth) {
        final int maxNodes = 6000;
        int nodes = 0;
        java.util.Queue<Object[]> queue = new java.util.LinkedList<>();
        queue.add(new Object[]{game, null, 0});
        while (!queue.isEmpty() && nodes < maxNodes) {
            Object[] entry = queue.poll();
            ChessGame current = (ChessGame) entry[0];
            String firstMove = (String) entry[1];
            int depth = (Integer) entry[2];
            if (depth >= maxDepth) continue;
            for (ChessGame.Move m1 : current.generateLegalMoves()) {
                if (++nodes > maxNodes) break;
                ChessGame after1 = current.copy();
                if (!after1.applyMove(m1, false)) continue;
                String first = firstMove != null ? firstMove : m1.toUci();
                if (occupancyMismatch(after1, observed) == 0) {
                    return first;
                }
                if (depth + 1 < maxDepth) {
                    queue.add(new Object[]{after1, first, depth + 1});
                }
            }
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
