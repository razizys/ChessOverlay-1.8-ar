package com.anan.chessoverlay;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Wrapper UCI Stockfish 19 native dari nativeLibraryDir/libstockfish.so.
 * Semua nilai centipawn/mate otomatis dinormalisasi ke sudut pandang Putih.
 * Engine restart otomatis jika stream mati; tidak ada fallback ilegal.
 */
public class EngineClient {
    public interface Listener {
        void onReady();
        void onEval(String evalText, String bestMoveUci, int depth);
        void onBestMove(String bestMoveUci);
        void onError(String message);
        default void onAdvice(String bestUci, String ponderUci,
                              java.util.List<String> pvLine, String evalText) {}
    }

    private static final Pattern DEPTH_PAT = Pattern.compile("\\bdepth (\\d+)");
    private static final Pattern CP_PAT = Pattern.compile("\\bscore cp (-?\\d+)");
    private static final Pattern MATE_PAT = Pattern.compile("\\bscore mate (-?\\d+)");
    private static final Pattern PV_PAT = Pattern.compile("\\bpv ((?:[a-h][1-8][a-h][1-8][qrbn]?\\s*)+)");

    private final Context context;
    private final Listener listener;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private Process process;
    private BufferedWriter stdin;
    private Thread readerThread;
    private volatile boolean running = false;
    private volatile boolean ready = false;
    private volatile char currentSideToMove = 'w';
    private volatile String activeFen = "";
    private volatile String lastPvMove = "";
    private volatile java.util.List<String> lastPvLine = java.util.Collections.emptyList();
    private volatile String lastEvalText = "";
    private volatile int activeEpoch = 0;
    private volatile int activeDepth = 20;
    private volatile int restartCount = 0;
    private volatile boolean intentionalShutdown = false;
    private volatile boolean lastSearchCompleted = false;
    private volatile boolean searchInFlight = false;
    private volatile boolean staleBestmovePending = false;

    public EngineClient(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    public static boolean isBinaryPresent(Context ctx) {
        File bin = new File(ctx.getApplicationInfo().nativeLibraryDir, "libstockfish.so");
        return bin.exists() && bin.length() > 100_000;
    }

    public synchronized void start() {
        if (running) return;
        File bin = new File(context.getApplicationInfo().nativeLibraryDir, "libstockfish.so");
        if (!bin.exists()) {
            notifyError("Binary Stockfish tidak ditemukan. Aplikasi ini khusus Android arm64.");
            return;
        }
        try {
            if (!bin.canExecute()) {
                bin.setExecutable(true, false);
            }
            process = new ProcessBuilder(bin.getAbsolutePath())
                    .redirectErrorStream(true)
                    .start();
            stdin = new BufferedWriter(new OutputStreamWriter(process.getOutputStream()));
            running = true;
            lastSearchCompleted = false;
            searchInFlight = false;
            staleBestmovePending = false;
            lastPvMove = "";
            lastPvLine = java.util.Collections.emptyList();
            lastEvalText = "";

            readerThread = new Thread(this::readLoop, "stockfish-reader");
            readerThread.start();

            sendRaw("uci");
            sendRaw("setoption name Threads value 2");
            sendRaw("setoption name Hash value 64");
            sendRaw("setoption name MultiPV value 1");
            sendRaw("isready");
        } catch (IOException e) {
            running = false;
            notifyError("Stockfish gagal dijalankan: " + e.getMessage());
        }
    }

    public synchronized void analyzeFen(String fen, char sideToMove, int depth) {
        if (!running) start();
        if (fen == null || fen.isEmpty()) return;
        if (!running) return; // Still not running, skip

        activeEpoch++;
        activeFen = fen;
        activeDepth = depth;
        currentSideToMove = sideToMove;
        lastPvMove = "";
        lastPvLine = java.util.Collections.emptyList();
        lastEvalText = "";
        lastSearchCompleted = false;
        // Search lama yang belum selesai akan mengeluarkan bestmove basi;
        // tandai agar bestmove + info berikutnya dibuang, bukan ditampilkan.
        if (searchInFlight) staleBestmovePending = true;
        sendRaw("stop");
        sendRaw("position fen " + fen);
        searchInFlight = true;
        sendRaw("go depth " + Math.max(8, Math.min(24, depth)));
    }

    public synchronized void stopSearch() {
        if (!running) return;
        activeEpoch++;
        lastSearchCompleted = false;
        sendRaw("stop");
    }

    public synchronized void shutdown() {
        intentionalShutdown = true;
        running = false;
        ready = false;
        try {
            if (stdin != null) {
                stdin.write("quit\n");
                stdin.flush();
            }
        } catch (IOException ignored) {}
        try {
            if (process != null) {
                process.destroy();
            }
        } catch (Exception ignored) {}
        stdin = null;
        process = null;
    }

    private synchronized void sendRaw(String cmd) {
        if (stdin == null) return;
        try {
            stdin.write(cmd);
            stdin.newLine();
            stdin.flush();
        } catch (IOException e) {
            restartEngine();
        }
    }

    private void restartEngine() {
        if (intentionalShutdown) return;
        if (++restartCount > 5) {
            notifyError("Stockfish berulang kali berhenti. Tutup lalu buka lagi overlay.");
            return;
        }
        synchronized (this) {
            running = false;
            ready = false;
            try { if (process != null) process.destroy(); } catch (Exception ignored) {}
            stdin = null;
            process = null;
        }
        mainHandler.postDelayed(() -> {
            synchronized (EngineClient.this) {
                if (intentionalShutdown || running) return;
                start();
            }
            if (!activeFen.isEmpty() && running) {
                // Re-analyze after restart
                analyzeFen(activeFen, currentSideToMove, activeDepth);
            }
        }, 500);
    }

    private void readLoop() {
        try (BufferedReader br = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
            String line;
            while (running && (line = br.readLine()) != null) {
                if (line.equals("readyok")) {
                    ready = true;
                    restartCount = 0;
                    mainHandler.post(listener::onReady);
                } else if (line.startsWith("info ") && line.contains(" score ") && !staleBestmovePending) {
                    int depth = parseDepth(line);
                    java.util.List<String> pvLine = parsePvLine(line);
                    if (!pvLine.isEmpty()) {
                        lastPvLine = pvLine;
                        lastPvMove = pvLine.get(0);
                    }
                    String formatted = formatEval(line, currentSideToMove);
                    if (!formatted.isEmpty()) {
                        lastEvalText = formatted;
                        final String evalOut = formatted;
                        final String mvOut = lastPvMove;
                        final int dOut = depth;
                        final int epochSnap = activeEpoch;
                        mainHandler.post(() -> {
                            if (epochSnap == activeEpoch) {
                                listener.onEval(evalOut, mvOut, dOut);
                            }
                        });
                    }
                } else if (line.startsWith("bestmove ")) {
                    if (staleBestmovePending) {
                        staleBestmovePending = false;
                        continue;
                    }
                    searchInFlight = false;
                    lastSearchCompleted = true;
                    String[] parts = line.split("\\s+");
                    if (parts.length >= 2 && !parts[1].equals("(none)")) {
                        final String bm = parts[1];
                        String ponder = "";
                        for (int i = 2; i + 1 < parts.length; i++) {
                            if ("ponder".equals(parts[i])) ponder = parts[i + 1];
                        }
                        if (ponder.isEmpty() && lastPvLine.size() > 1) {
                            ponder = lastPvLine.get(1);
                        }
                        final String ponderOut = ponder;
                        final java.util.List<String> pvOut = lastPvLine;
                        final String evalOut = lastEvalText;
                        final int epochSnap = activeEpoch;
                        mainHandler.post(() -> {
                            if (epochSnap == activeEpoch) {
                                listener.onBestMove(bm);
                                listener.onAdvice(bm, ponderOut, pvOut, evalOut);
                            }
                        });
                    }
                }
            }
        } catch (IOException e) {
            if (running && !intentionalShutdown) {
                restartEngine();
            }
        }
        if (running && !intentionalShutdown) {
            // Process died unexpectedly
            restartEngine();
        }
    }

    private void notifyError(String msg) {
        mainHandler.post(() -> listener.onError(msg));
    }

    private static int parseDepth(String infoLine) {
        Matcher m = DEPTH_PAT.matcher(infoLine);
        if (m.find()) {
            try { return Integer.parseInt(m.group(1)); } catch (NumberFormatException ignored) {}
        }
        return 0;
    }

    private static java.util.List<String> parsePvLine(String infoLine) {
        Matcher m = PV_PAT.matcher(infoLine);
        if (!m.find()) return java.util.Collections.emptyList();
        return java.util.Arrays.asList(m.group(1).trim().split("\\s+"));
    }

    /**
     * Format ringkas sesuai spesifikasi:
     *   "Eval +0.20 (Putih) Depth 20"
     */
    public static String formatEval(String infoLine, char sideToMove) {
        int depth = parseDepth(infoLine);
        if (depth <= 0) return "";

        Matcher mateM = MATE_PAT.matcher(infoLine);
        if (mateM.find()) {
            int rawMate = Integer.parseInt(mateM.group(1));
            int whiteMate = sideToMove == 'w' ? rawMate : -rawMate;
            String side = whiteMate >= 0 ? "Putih" : "Hitam";
            return "Eval M" + Math.abs(whiteMate) + " (" + side + ") Depth " + depth;
        }

        Matcher cpM = CP_PAT.matcher(infoLine);
        if (cpM.find()) {
            int rawCp = Integer.parseInt(cpM.group(1));
            int whiteCp = sideToMove == 'w' ? rawCp : -rawCp;
            String sign = whiteCp > 0 ? "+" : (whiteCp < 0 ? "-" : "");
            String val = String.format(Locale.US, "%s%.2f", sign, Math.abs(whiteCp) / 100.0);
            String side = whiteCp > 0 ? "Putih" : (whiteCp < 0 ? "Hitam" : "Seimbang");
            return "Eval " + val + " (" + side + ") Depth " + depth;
        }
        return "";
    }
}
