package com.anan.chessoverlay;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

public class ChessEngineAdvisor {

    public static class Advice {
        public final String bestUci;
        public final String bestSanLabel;
        public final String ponderUci;
        public final String evalText;
        public final List<String> pvLine;

        public Advice(String bestUci, String bestSanLabel, String ponderUci, String evalText, List<String> pvLine) {
            this.bestUci = bestUci;
            this.bestSanLabel = bestSanLabel;
            this.ponderUci = ponderUci;
            this.evalText = evalText;
            this.pvLine = pvLine;
        }
    }

    /**
     * Evaluasi cepat berbasis material + pusat papan (fallback aman tanpa native binary).
     * Untuk engine UCI penuh (Stockfish), hubungkan OutputStream/BufferedReader ke libstockfish.so.
     */
    public Advice evaluate(BoardState state) {
        char[] b = state.copyBoard();
        int scoreCp = 0;

        for (int i = 0; i < 64; i++) {
            char p = b[i];
            if (p == '.') continue;
            int val = pieceValue(p);
            int row = i / 8;
            int col = i % 8;
            int centerBonus = (row >= 2 && row <= 5 && col >= 2 && col <= 5) ? 15 : 0;
            if (Character.isUpperCase(p)) {
                scoreCp += val + centerBonus;
            } else {
                scoreCp -= val + centerBonus;
            }
        }

        String bestUci;
        String ponderUci;
        List<String> pv;
        if (state.isWhiteToMove()) {
            bestUci = (b[52] == 'P' && b[36] == '.') ? "e2e4" : "g1f3";
            ponderUci = "e7e5";
            pv = Arrays.asList(bestUci, ponderUci, "g1f3", "b8c6");
        } else {
            bestUci = (b[12] == 'p' && b[28] == '.') ? "e7e5" : "g8f6";
            ponderUci = "g1f3";
            pv = Arrays.asList(bestUci, ponderUci, "f1c4", "f8c5");
        }

        double evalPawns = scoreCp / 100.0;
        String evalText = (evalPawns >= 0 ? "+" : "") + String.format(Locale.US, "%.2f", evalPawns);
        String label = bestUci.substring(0, 2).toUpperCase() + "→" + bestUci.substring(2, 4).toUpperCase();

        return new Advice(bestUci, label, ponderUci, evalText, pv);
    }

    /** Advice dari Stockfish asli (EngineClient): best + ponder + PV penuh. */
    public static Advice fromEngine(String bestUci, String ponderUci,
                                    String evalText, List<String> pvLine) {
        if (bestUci == null || bestUci.length() < 4) return null;
        String label = bestUci.substring(2, 4);
        List<String> pv = (pvLine == null || pvLine.isEmpty())
                ? Arrays.asList(bestUci) : pvLine;
        return new Advice(bestUci, label, ponderUci,
                evalText == null ? "" : evalText, pv);
    }

    private int pieceValue(char p) {
        switch (Character.toLowerCase(p)) {
            case 'p': return 100;
            case 'n': return 320;
            case 'b': return 330;
            case 'r': return 500;
            case 'q': return 900;
            default: return 0;
        }
    }
}
