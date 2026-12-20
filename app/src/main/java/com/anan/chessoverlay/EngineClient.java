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
 */
public class EngineClient {
    public interface Listener {
        void onReady();
        void onEval(String evalText, String bestMoveUci, int depth);
        void onBestMove(String bestMoveUci);
        void onError(String message);
    }

    private static final Pattern DEPTH_PAT = Pattern.compile("\\bdepth (\\d+)");
    private static final Pattern CP_PAT = Pattern.compile("\\bscore cp (-?\\d+)");
    private static final Pattern MATE_PAT = Pattern.compile("\\bscore mate (-?\\d+)");
    private static final Pattern PV_PAT = Pattern.compile("\\bpv ([a-h][1-8][a-h][1-8][qrbn]?)");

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
    private volatile int activeEpoch = 0;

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
        if (!running) {
            start();
        }
        if (fen == null || fen.isEmpty()) return;
        activeEpoch++;
        activeFen = fen;
        currentSideToMove = sideToMove;
        lastPvMove = "";
        sendRaw("stop");
        sendRaw("position fen " + fen);
        sendRaw("go depth " + Math.max(8, Math.min(24, depth)));
    }

    public synchronized void stopSearch() {
        if (!running) return;
        activeEpoch++;
        sendRaw("stop");
    }

    public synchronized void shutdown() {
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
            notifyError("Gagal mengirim perintah engine: " + e.getMessage());
        }
    }

    private void readLoop() {
        try (BufferedReader br = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
            String line;
            while (running && (line = br.readLine()) != null) {
                if (line.equals("readyok")) {
                    ready = true;
                    mainHandler.post(listener::onReady);
                } else if (line.startsWith("info ") && line.contains(" score ")) {
                    int depth = parseDepth(line);
                    String pv = parsePvMove(line);
                    if (!pv.isEmpty()) {
                        lastPvMove = pv;
                    }
                    String formatted = formatEval(line, currentSideToMove);
                    if (!formatted.isEmpty()) {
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
                    String[] parts = line.split("\\s+");
                    if (parts.length >= 2 && !parts[1].equals("(none)")) {
                        final String bm = parts[1];
                        final int epochSnap = activeEpoch;
                        mainHandler.post(() -> {
                            if (epochSnap == activeEpoch) {
                                listener.onBestMove(bm);
                            }
                        });
                    }
                }
            }
        } catch (IOException e) {
            if (running) {
                notifyError("Koneksi Stockfish terputus: " + e.getMessage());
            }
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

    private static String parsePvMove(String infoLine) {
        Matcher m = PV_PAT.matcher(infoLine);
        return m.find() ? m.group(1) : "";
    }

    /**
     * Format ringkas sesuai spesifikasi:
     *   "Eval +0.20 (Putih) Depth 20"
     *   "Eval -1.45 (Hitam) Depth 18"
     *   "Eval M3 (Putih) Depth 16"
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
