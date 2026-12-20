package com.anan.chessoverlay;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.hardware.input.InputManager;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.nio.ByteBuffer;

public class OverlayService extends Service {
    public enum OverlayMode {
        PANEL_CONFIG,
        AR_PLAYING,
        HIDDEN
    }

    public static final String ACTION_START_PANEL = "com.anan.chessoverlay.START_PANEL";
    public static final String ACTION_START_SCAN = "com.anan.chessoverlay.START_SCAN";
    public static final String ACTION_OPEN_PANEL = "com.anan.chessoverlay.OPEN_PANEL";
    public static final String ACTION_STOP = "com.anan.chessoverlay.STOP";

    public static final String EXTRA_RESULT_CODE = "result_code";
    public static final String EXTRA_RESULT_DATA = "result_data";
    public static final String EXTRA_FEN = "fen";
    public static final String EXTRA_FLIPPED = "flipped";

    public static final String PREFS_NAME = "chess_overlay_prefs";
    public static final String KEY_BOARD_DP = "overlay_board_dp";
    public static final String KEY_HIDE_CHIP = "hide_mini_chip";

    public static final int BOARD_MIN_DP = 140;
    public static final int BOARD_MAX_DP = 340;
    public static final int BOARD_DEFAULT_DP = 200;

    private static final String CHANNEL_ID = "chess_overlay_channel";
    private static final int NOTIF_ID = 1001;
    private static final long SCAN_INTERVAL_MS = 450L;
    private static final int ENGINE_DEPTH = 20;

    private WindowManager wm;
    private SharedPreferences prefs;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private OverlayMode currentMode = OverlayMode.HIDDEN;
    private boolean viewsAttached = false;

    private ArHintOverlayView arHintView;
    private LinearLayout controlPanelView;
    private TextView miniChipView;

    private WindowManager.LayoutParams arParams;
    private WindowManager.LayoutParams panelParams;
    private WindowManager.LayoutParams chipParams;

    private BoardView panelBoardView;
    private TextView evalTextView;
    private TextView statusTextView;
    private LinearLayout sliderContainer;
    private TextView sizeLabelView;

    private final ChessGame game = new ChessGame();
    private final BoardState boardState = new BoardState();
    private OverlayRendererView rendererView;
    private ChessEngineAdvisor.Advice lastAdvice;
    private final BoardScanner scanner = new BoardScanner();
    private EngineClient engine;

    private MediaProjection mediaProjection;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;
    private boolean scanRunning = false;
    private int screenW = 1080;
    private int screenH = 2400;
    private int screenDpi = 420;
    private float[] lastCorners = null;
    private int stableDetectCount = 0;
    private boolean autoLockPending = false;
    private String pendingClassifiedFen = null;
    private int classifiedStableCount = 0;
    private String lastBestMove = "";

    private String lastAnalyzedFen = "";
    private String lastEvalShown = "";

    private final Runnable scanLoopRunnable = new Runnable() {
        @Override
        public void run() {
            if (!scanRunning) return;
            processLatestFrame();
            mainHandler.postDelayed(this, SCAN_INTERVAL_MS);
        }
    };

    private final MediaProjection.Callback projectionCallback = new MediaProjection.Callback() {
        @Override
        public void onStop() {
            mainHandler.post(() -> {
                stopScanCapture();
                if (statusTextView != null) {
                    statusTextView.setText("Tangkapan layar dihentikan sistem.");
                }
                Toast.makeText(OverlayService.this,
                        "Tangkapan layar dihentikan sistem. Scan Live mati.", Toast.LENGTH_SHORT).show();
            });
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        scanner.deserializeTemplates(prefs.getString("piece_templates_v1", ""));
        readDisplayMetrics();
        createNotificationChannel();

        engine = new EngineClient(this, new EngineClient.Listener() {
            @Override
            public void onReady() {
                if (statusTextView != null) {
                    statusTextView.setText("Stockfish 19 siap.");
                }
                analyzeCurrentPosition();
            }

            @Override
            public void onEval(String evalText, String bestMoveUci, int depth) {
                if (evalTextView != null && !evalText.equals(lastEvalShown)) {
                    lastEvalShown = evalText;
                    evalTextView.setText(evalText);
                }
                if (isValidSuggestedMove(bestMoveUci) && !bestMoveUci.equals(lastBestMove)) {
                    lastBestMove = bestMoveUci;
                    if (panelBoardView != null) panelBoardView.setBestMove(bestMoveUci);
                    if (arHintView != null && lastCorners != null && currentMode == OverlayMode.AR_PLAYING) {
                        arHintView.updateHint(lastCorners, bestMoveUci, !panelBoardView.isFlipped());
                    }
                }
            }

            @Override
            public void onBestMove(String bestMoveUci) {
                if (!isValidSuggestedMove(bestMoveUci)) return;
                lastBestMove = bestMoveUci;
                if (panelBoardView != null) panelBoardView.setBestMove(bestMoveUci);
                if (arHintView != null && lastCorners != null && currentMode == OverlayMode.AR_PLAYING) {
                    arHintView.updateHint(lastCorners, bestMoveUci, !panelBoardView.isFlipped());
                }
            }

            @Override
            public void onAdvice(String bestUci, String ponderUci,
                                 java.util.List<String> pvLine, String evalText) {
                if (!isValidSuggestedMove(bestUci)) return;
                lastAdvice = ChessEngineAdvisor.fromEngine(bestUci, ponderUci, evalText, pvLine);
                refreshRenderer();
            }

            @Override
            public void onError(String message) {
                if (statusTextView != null) {
                    statusTextView.setText(message + " Menyalakan ulang engine...");
                }
            }
        });
    }

    /**
     * Validasi tiga lapis: langkah legal, bidak asal milik sendiri,
     * dan petak tujuan BUKAN bidak sendiri (mencegah saran makan bidak sendiri).
     */
    private boolean isValidSuggestedMove(String uci) {
        return isLegalMove(uci) && isOwnPieceAtSource(uci) && !isOwnPieceAtTarget(uci);
    }

    private boolean isOwnPieceAtSource(String uci) {
        if (uci == null || uci.length() < 4) return false;
        int ff = uci.charAt(0) - 'a';
        int fr = uci.charAt(1) - '1';
        if (ff < 0 || ff > 7 || fr < 0 || fr > 7) return false;
        char piece = game.getPiece(ff, fr);
        if (piece == 0) return false;
        return (game.getSideToMove() == 'w') == Character.isUpperCase(piece);
    }

    private boolean isOwnPieceAtTarget(String uci) {
        if (uci == null || uci.length() < 4) return false;
        int tf = uci.charAt(2) - 'a';
        int tr = uci.charAt(3) - '1';
        if (tf < 0 || tf > 7 || tr < 0 || tr > 7) return false;
        char target = game.getPiece(tf, tr);
        if (target == 0) return false;
        return (game.getSideToMove() == 'w') == Character.isUpperCase(target);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) return START_NOT_STICKY;
        String action = intent.getAction();
        if (ACTION_STOP.equals(action)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Izin overlay belum diberikan.", Toast.LENGTH_SHORT).show();
            stopSelf();
            return START_NOT_STICKY;
        }

        boolean wantsScan = ACTION_START_SCAN.equals(action);
        int rc = wantsScan ? intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED) : Activity.RESULT_CANCELED;
        Intent data = wantsScan ? getParcelableIntentExtra(intent, EXTRA_RESULT_DATA) : null;
        boolean canScan = wantsScan && rc == Activity.RESULT_OK && data != null;
        startAsForeground(canScan || scanRunning);

        String fen = intent.getStringExtra(EXTRA_FEN);
        if (fen != null && !fen.trim().isEmpty()) {
            try {
                game.loadFen(fen);
            } catch (IllegalArgumentException ignored) {}
        }

        if (!viewsAttached) {
            buildWindows();
            attachWindows();
        }

        if (intent.hasExtra(EXTRA_FLIPPED)) {
            boolean flip = intent.getBooleanExtra(EXTRA_FLIPPED, false);
            panelBoardView.setFlipped(flip);
        }

        if (ACTION_OPEN_PANEL.equals(action)) {
            setMode(OverlayMode.PANEL_CONFIG);
        } else if (canScan) {
            startScanCapture(rc, data);
            setMode(OverlayMode.AR_PLAYING);
        } else if (wantsScan) {
            Toast.makeText(this, "Data izin tangkapan layar kosong.", Toast.LENGTH_SHORT).show();
            setMode(OverlayMode.PANEL_CONFIG);
        } else {
            setMode(OverlayMode.PANEL_CONFIG);
        }

        engine.start();
        analyzeCurrentPosition();
        return START_NOT_STICKY;
    }

    @SuppressWarnings("deprecation")
    private static Intent getParcelableIntentExtra(Intent src, String key) {
        if (Build.VERSION.SDK_INT >= 33) {
            return src.getParcelableExtra(key, Intent.class);
        }
        return src.getParcelableExtra(key);
    }

    private void startAsForeground(boolean withMediaProjection) {
        Notification n = buildNotification(withMediaProjection);
        if (Build.VERSION.SDK_INT >= 34) {
            int type = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE;
            if (withMediaProjection) {
                type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION;
            }
            startForeground(NOTIF_ID, n, type);
        } else if (Build.VERSION.SDK_INT >= 29 && withMediaProjection) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(NOTIF_ID, n);
        }
    }

    private void readDisplayMetrics() {
        DisplayMetrics dm = new DisplayMetrics();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            screenW = wm.getCurrentWindowMetrics().getBounds().width();
            screenH = wm.getCurrentWindowMetrics().getBounds().height();
            screenDpi = getResources().getDisplayMetrics().densityDpi;
        } else {
            wm.getDefaultDisplay().getRealMetrics(dm);
            screenW = dm.widthPixels;
            screenH = dm.heightPixels;
            screenDpi = dm.densityDpi;
        }
    }

    private void buildWindows() {
        arHintView = new ArHintOverlayView(this);
        arParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
        );
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            InputManager im = getSystemService(InputManager.class);
            float maxAlpha = im != null ? im.getMaximumObscuringOpacityForTouch() : 0.8f;
            arParams.alpha = Math.min(0.75f, maxAlpha);
        } else {
            arParams.alpha = 0.75f;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            arParams.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }

        controlPanelView = buildControlPanel();
        panelParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
        );
        panelParams.gravity = Gravity.TOP | Gravity.START;
        panelParams.x = Ui.dp(this, 12);
        panelParams.y = Ui.dp(this, 56);

        miniChipView = Ui.makeText(this, "AR", Color.WHITE, 12, true);
        miniChipView.setGravity(Gravity.CENTER);
        miniChipView.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8));
        miniChipView.setBackground(Ui.roundRect(Color.argb(210, 255, 46, 136), Ui.dp(this, 16),
                Color.WHITE, Ui.dp(this, 1)));
        miniChipView.setOnClickListener(v -> setMode(OverlayMode.PANEL_CONFIG));
        chipParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
        );
        chipParams.gravity = Gravity.TOP | Gravity.END;
        chipParams.x = Ui.dp(this, 8);
        chipParams.y = Ui.dp(this, 150);
    }

    private LinearLayout buildControlPanel() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(this, 8);
        root.setPadding(pad, pad, pad, pad);
        root.setBackground(Ui.roundRect(Ui.BG_PANEL, Ui.dp(this, 12), Ui.BORDER, Ui.dp(this, 1)));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = Ui.makeText(this, "Chess Overlay 3.2", Ui.TEXT_PRIMARY, 12.5f, true);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        header.addView(title, titleLp);

        Button btnClose = Ui.makeButton(this, "\u2715", Ui.ACCENT_RED, Color.WHITE, 11f);
        btnClose.setOnClickListener(v -> stopSelf());
        header.addView(btnClose, Ui.lp(Ui.dp(this, 30), Ui.dp(this, 26)));

        attachDragListener(header);
        root.addView(header);

        evalTextView = Ui.makeText(this, "Eval +0.00 (Seimbang) Depth 0", Ui.ACCENT_PINK, 11.5f, true);
        evalTextView.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 2));
        root.addView(evalTextView);

        statusTextView = Ui.makeText(this, "Menyiapkan Stockfish 19...", Ui.TEXT_MUTED, 10f, false);
        statusTextView.setPadding(0, 0, 0, Ui.dp(this, 4));
        root.addView(statusTextView);

        panelBoardView = new BoardView(this);
        panelBoardView.setGame(game);
        panelBoardView.setMoveListener(uci -> {
            scanner.resetTracking();
            analyzeCurrentPosition();
        });
        int savedDp = clampBoardDp(prefs.getInt(KEY_BOARD_DP, BOARD_DEFAULT_DP));
        int px = Ui.dp(this, savedDp);
        root.addView(panelBoardView, new LinearLayout.LayoutParams(px, px));

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setPadding(0, Ui.dp(this, 6), 0, 0);

        Button btnSize = Ui.makeButton(this, "Ukuran", Ui.BG_CARD, Ui.TEXT_PRIMARY, 10.5f);
        Button btnFlip = Ui.makeButton(this, "Balik", Ui.BG_CARD, Ui.TEXT_PRIMARY, 10.5f);
        Button btnUndo = Ui.makeButton(this, "Undo", Ui.BG_CARD, Ui.TEXT_PRIMARY, 10.5f);
        Button btnReset = Ui.makeButton(this, "Reset", Ui.BG_CARD, Ui.TEXT_PRIMARY, 10.5f);

        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        btnLp.setMargins(Ui.dp(this, 2), 0, Ui.dp(this, 2), 0);
        row1.addView(btnSize, btnLp);
        row1.addView(btnFlip, btnLp);
        row1.addView(btnUndo, btnLp);
        row1.addView(btnReset, btnLp);
        btnSize.setSingleLine(true);
        btnFlip.setSingleLine(true);
        btnUndo.setSingleLine(true);
        btnReset.setSingleLine(true);
        root.addView(row1);

        sliderContainer = new LinearLayout(this);
        sliderContainer.setOrientation(LinearLayout.HORIZONTAL);
        sliderContainer.setGravity(Gravity.CENTER_VERTICAL);
        sliderContainer.setVisibility(View.GONE);
        sliderContainer.setPadding(0, Ui.dp(this, 6), 0, 0);

        SeekBar seekBar = new SeekBar(this);
        seekBar.setMax(BOARD_MAX_DP - BOARD_MIN_DP);
        seekBar.setProgress(savedDp - BOARD_MIN_DP);
        sizeLabelView = Ui.makeText(this, savedDp + " dp", Ui.TEXT_PRIMARY, 10.5f, true);
        sliderContainer.addView(seekBar, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        sliderContainer.addView(sizeLabelView);
        root.addView(sliderContainer);

        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                int dpVal = BOARD_MIN_DP + progress;
                applyBoardSize(dpVal);
                prefs.edit().putInt(KEY_BOARD_DP, dpVal).apply();
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });

        btnSize.setOnClickListener(v -> {
            sliderContainer.setVisibility(
                    sliderContainer.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
            if (controlPanelView.isAttachedToWindow()) {
                wm.updateViewLayout(controlPanelView, panelParams);
            }
        });
        btnFlip.setOnClickListener(v -> {
            panelBoardView.setFlipped(!panelBoardView.isFlipped());
            if (lastCorners != null && !lastBestMove.isEmpty() && currentMode == OverlayMode.AR_PLAYING) {
                arHintView.updateHint(lastCorners, lastBestMove, !panelBoardView.isFlipped());
            }
        });
        btnUndo.setOnClickListener(v -> {
            if (game.undo()) {
                scanner.resetTracking();
                lastAnalyzedFen = "";
                lastBestMove = "";
                panelBoardView.setBestMove("");
                if (arHintView != null) arHintView.clearHint();
                panelBoardView.invalidate();
                analyzeCurrentPosition();
            }
        });
        btnReset.setOnClickListener(v -> {
            game.reset();
            scanner.resetTracking();
            lastAnalyzedFen = "";
            lastBestMove = "";
            panelBoardView.setBestMove("");
            if (arHintView != null) arHintView.clearHint();
            panelBoardView.invalidate();
            analyzeCurrentPosition();
        });

        rendererView = new OverlayRendererView(this);
        rendererView.setHintOnly(true);
        LinearLayout.LayoutParams rendererLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 58));
        rendererLp.setMargins(0, Ui.dp(this, 6), 0, 0);
        root.addView(rendererView, rendererLp);

        LinearLayout rowSync = new LinearLayout(this);
        rowSync.setOrientation(LinearLayout.HORIZONTAL);
        rowSync.setPadding(0, Ui.dp(this, 6), 0, 0);
        Button btnApplyBest = Ui.makeButton(this, "Sync Best", Ui.BG_CARD, Ui.TEXT_PRIMARY, 10.5f);
        Button btnSwapTurn = Ui.makeButton(this, "Turn", Ui.BG_CARD, Ui.TEXT_PRIMARY, 10.5f);
        LinearLayout.LayoutParams syncLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.3f);
        syncLp.setMargins(Ui.dp(this, 2), 0, Ui.dp(this, 2), 0);
        rowSync.addView(btnApplyBest, syncLp);
        LinearLayout.LayoutParams turnLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        turnLp.setMargins(Ui.dp(this, 2), 0, Ui.dp(this, 2), 0);
        rowSync.addView(btnSwapTurn, turnLp);
        root.addView(rowSync);

        btnApplyBest.setOnClickListener(v -> {
            if (scanRunning) {
                statusTextView.setText("Scan aktif: posisi tersinkron otomatis, main saja di papan.");
                return;
            }
            String best = lastAdvice != null ? lastAdvice.bestUci : lastBestMove;
            if (best != null && !best.isEmpty() && game.makeMoveUci(best)) {
                scanner.resetTracking();
                lastAnalyzedFen = "";
                lastBestMove = "";
                panelBoardView.setBestMove("");
                panelBoardView.invalidate();
                analyzeCurrentPosition();
            }
        });
        btnSwapTurn.setOnClickListener(v -> {
            game.setSideToMove(game.getSideToMove() == 'w' ? 'b' : 'w');
            scanner.resetTracking();
            lastAnalyzedFen = "";
            lastBestMove = "";
            panelBoardView.setBestMove("");
            if (arHintView != null) arHintView.clearHint();
            statusTextView.setText("Giliran: " + (game.getSideToMove() == 'w' ? "Putih" : "Hitam"));
            analyzeCurrentPosition();
        });

        Button btnRefresh = Ui.makeButton(this, "Refresh Sync (Baca Ulang Papan)", Ui.ACCENT_GREEN, Color.WHITE, 10.5f);
        LinearLayout.LayoutParams refLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        refLp.setMargins(Ui.dp(this, 2), Ui.dp(this, 6), Ui.dp(this, 2), 0);
        root.addView(btnRefresh, refLp);
        btnRefresh.setOnClickListener(v -> refreshSync());

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setPadding(0, Ui.dp(this, 6), 0, 0);

        Button btnArPlay = Ui.makeButton(this, "Mulai AR (Sembunyi Panel)", Ui.ACCENT_PINK, Color.WHITE, 10.5f);
        Button btnCalib = Ui.makeButton(this, "Kunci", Ui.ACCENT_GREEN, Color.WHITE, 10.5f);

        LinearLayout.LayoutParams arLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 2f);
        arLp.setMargins(Ui.dp(this, 2), 0, Ui.dp(this, 2), 0);
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        cLp.setMargins(Ui.dp(this, 2), 0, Ui.dp(this, 2), 0);

        row2.addView(btnArPlay, arLp);
        row2.addView(btnCalib, cLp);
        root.addView(row2);

        btnArPlay.setOnClickListener(v -> {
            setMode(OverlayMode.AR_PLAYING);
            if (!lastBestMove.isEmpty() && lastCorners != null && isValidSuggestedMove(lastBestMove)) {
                arHintView.updateHint(lastCorners, lastBestMove, !panelBoardView.isFlipped());
            }
        });

        btnCalib.setOnClickListener(v -> {
            if (!scanRunning) {
                statusTextView.setText("Aktifkan Scan Live dulu dari aplikasi.");
                return;
            }
            lockBoardNow();
        });

        return root;
    }

    private void attachDragListener(View handle) {
        handle.setOnTouchListener(new View.OnTouchListener() {
            private int startX, startY;
            private float touchX, touchY;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                if (e.getAction() == MotionEvent.ACTION_DOWN) {
                    startX = panelParams.x;
                    startY = panelParams.y;
                    touchX = e.getRawX();
                    touchY = e.getRawY();
                    return true;
                } else if (e.getAction() == MotionEvent.ACTION_MOVE) {
                    panelParams.x = startX + Math.round(e.getRawX() - touchX);
                    panelParams.y = startY + Math.round(e.getRawY() - touchY);
                    if (controlPanelView.isAttachedToWindow()) {
                        wm.updateViewLayout(controlPanelView, panelParams);
                    }
                    return true;
                }
                return false;
            }
        });
    }

    private void applyBoardSize(int dpVal) {
        int clamped = clampBoardDp(dpVal);
        int px = Ui.dp(this, clamped);
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) panelBoardView.getLayoutParams();
        lp.width = px;
        lp.height = px;
        panelBoardView.setLayoutParams(lp);
        if (sizeLabelView != null) sizeLabelView.setText(clamped + " dp");
        if (controlPanelView.isAttachedToWindow()) {
            wm.updateViewLayout(controlPanelView, panelParams);
        }
    }

    private static int clampBoardDp(int dpVal) {
        return Math.max(BOARD_MIN_DP, Math.min(BOARD_MAX_DP, dpVal));
    }

    private void attachWindows() {
        wm.addView(arHintView, arParams);
        wm.addView(controlPanelView, panelParams);
        wm.addView(miniChipView, chipParams);
        viewsAttached = true;
    }

    private void setMode(OverlayMode next) {
        currentMode = next;
        if (!viewsAttached) return;
        boolean hideChip = prefs.getBoolean(KEY_HIDE_CHIP, false);
        switch (next) {
            case PANEL_CONFIG:
                controlPanelView.setVisibility(View.VISIBLE);
                miniChipView.setVisibility(View.GONE);
                arHintView.setVisibility(View.GONE);
                break;
            case AR_PLAYING:
                controlPanelView.setVisibility(View.GONE);
                miniChipView.setVisibility(hideChip ? View.GONE : View.VISIBLE);
                arHintView.setVisibility(View.VISIBLE);
                if (lastCorners != null && !lastBestMove.isEmpty() && isValidSuggestedMove(lastBestMove)) {
                    final float[] cornersSnap = lastCorners.clone();
                    final String moveSnap = lastBestMove;
                    final boolean bottomWhite = !panelBoardView.isFlipped();
                    arHintView.post(() -> arHintView.updateHint(cornersSnap, moveSnap, bottomWhite));
                }
                break;
            case HIDDEN:
                controlPanelView.setVisibility(View.GONE);
                miniChipView.setVisibility(View.GONE);
                arHintView.setVisibility(View.GONE);
                break;
        }
    }

    private void startScanCapture(int resultCode, Intent data) {
        stopScanCapture();
        MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        if (mpm == null) {
            Toast.makeText(this, "Perangkat ini tidak mendukung tangkapan layar.", Toast.LENGTH_SHORT).show();
            return;
        }
        mediaProjection = mpm.getMediaProjection(resultCode, data);
        if (mediaProjection == null) {
            Toast.makeText(this, "Scan Live gagal: MediaProjection tidak tersedia.", Toast.LENGTH_SHORT).show();
            return;
        }
        mediaProjection.registerCallback(projectionCallback, mainHandler);

        readDisplayMetrics();
        int capW = Math.max(360, screenW / 2);
        int capH = Math.max(640, screenH / 2);
        imageReader = ImageReader.newInstance(capW, capH, PixelFormat.RGBA_8888, 2);
        virtualDisplay = mediaProjection.createVirtualDisplay(
                "chess-scan-capture",
                capW, capH, screenDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                imageReader.getSurface(), null, mainHandler
        );
        scanner.resetAll();
        stableDetectCount = 0;
        autoLockPending = false;
        lastCorners = null;
        scanRunning = true;
        mainHandler.removeCallbacks(scanLoopRunnable);
        mainHandler.postDelayed(scanLoopRunnable, SCAN_INTERVAL_MS);
        statusTextView.setText("Scan realtime aktif.");
    }

    private void stopScanCapture() {
        scanRunning = false;
        mainHandler.removeCallbacks(scanLoopRunnable);
        if (virtualDisplay != null) {
            virtualDisplay.release();
            virtualDisplay = null;
        }
        if (imageReader != null) {
            imageReader.close();
            imageReader = null;
        }
        if (mediaProjection != null) {
            try {
                mediaProjection.unregisterCallback(projectionCallback);
                mediaProjection.stop();
            } catch (Exception ignored) {}
            mediaProjection = null;
        }
    }

    private Bitmap acquireSingleBitmap() {
        if (imageReader == null) return null;
        Image img = imageReader.acquireLatestImage();
        if (img == null) return null;
        try {
            int w = img.getWidth();
            int h = img.getHeight();
            Image.Plane plane = img.getPlanes()[0];
            ByteBuffer buf = plane.getBuffer();
            int pixelStride = plane.getPixelStride();
            int rowStride = plane.getRowStride();
            if (pixelStride <= 0 || rowStride < pixelStride * w) return null;
            int rowPadding = rowStride - pixelStride * w;
            Bitmap padded = Bitmap.createBitmap(w + rowPadding / pixelStride, h, Bitmap.Config.ARGB_8888);
            padded.copyPixelsFromBuffer(buf);
            if (rowPadding == 0) return padded;
            Bitmap cropped = Bitmap.createBitmap(padded, 0, 0, w, h);
            padded.recycle();
            return cropped;
        } catch (Exception e) {
            return null;
        } finally {
            img.close();
        }
    }

    private void processLatestFrame() {
        Bitmap bmp = acquireSingleBitmap();
        if (bmp == null) return;
        try {
            BoardScanner.DetectionResult det = scanner.scanFrame(bmp, screenW, screenH);
            if (det == null) {
                stableDetectCount = 0;
                if (!scanner.isCalibrated() && statusTextView != null) {
                    statusTextView.setText("Papan belum terdeteksi, mencari...");
                }
                return;
            }

            lastCorners = det.screenCorners;
            if (!scanner.isCalibrated()) {
                panelBoardView.setFlipped(!det.bottomIsWhite);
                statusTextView.setText("Papan terdeteksi (" + (det.bottomIsWhite ? "Putih" : "Hitam")
                        + " di bawah), mengunci...");
                if (++stableDetectCount >= 3 && !autoLockPending) {
                    autoLockPending = true;
                    mainHandler.post(this::lockBoardNow);
                }
            }
            arHintView.updateBoardCorners(lastCorners);

            // Jangan melacak saat panel terbuka (panel menutupi papan asli)
            if (currentMode != OverlayMode.AR_PLAYING) return;

            boolean bottomWhite = !panelBoardView.isFlipped();
            String detectedMove = scanner.detectConfirmedMove(det.cellSignature, game, bottomWhite);
            if (detectedMove == null && scanner.matchesGame(det.cellSignature, game, bottomWhite)) {
                if (scanner.learnTemplates(det.cellPatches, game, bottomWhite)) {
                    prefs.edit().putString("piece_templates_v1", scanner.serializeTemplates()).apply();
                }
                pendingClassifiedFen = null;
                classifiedStableCount = 0;
            } else if (detectedMove == null) {
                char[] classified = scanner.classifyBoard(det.cellSignature, det.cellPatches, bottomWhite);
                if (classified != null) {
                    String fen = BoardScanner.boardToFen(classified, game.getSideToMove());
                    String boardPart = fen.substring(0, fen.indexOf(' '));
                    String gameBoardPart = game.toFen().substring(0, game.toFen().indexOf(' '));
                    if (!boardPart.equals(gameBoardPart)) {
                        if (fen.equals(pendingClassifiedFen)) {
                            if (++classifiedStableCount >= 3) {
                                try {
                                    game.loadFen(fen);
                                    panelBoardView.invalidate();
                                    statusTextView.setText("Posisi dikenali dari jenis bidak, panel tersinkron. "
                                            + game.statusSummary());
                                    analyzeCurrentPosition();
                                } catch (Exception ignored) {
                                }
                                pendingClassifiedFen = null;
                                classifiedStableCount = 0;
                            }
                        } else {
                            pendingClassifiedFen = fen;
                            classifiedStableCount = 1;
                        }
                    }
                }
            }
            if (detectedMove != null && game.makeMoveUci(detectedMove)) {
                panelBoardView.invalidate();
                statusTextView.setText("Terbaca: " + detectedMove + " \u2022 " + game.statusSummary());
                analyzeCurrentPosition();
            }
            // Verifikasi jenis bidak SETIAP frame, bukan hanya saat langkah
            // tidak terbaca: panel bisa cocok pola terisi/kosongnya tetapi
            // salah jenis bidak (mis. ratu karangan). Kalau bacaan stabil
            // 2 frame dan beda dari panel, panel dipaksa sama dengan papan.
            {
                char[] verified = scanner.classifyBoard(det.cellSignature, det.cellPatches, bottomWhite);
                if (verified != null) {
                    String vFen = BoardScanner.boardToFen(verified, game.getSideToMove());
                    String vBoard = vFen.substring(0, vFen.indexOf(' '));
                    String gBoard = game.toFen().substring(0, game.toFen().indexOf(' '));
                    if (!vBoard.equals(gBoard)) {
                        if (vBoard.equals(pendingClassifiedFen)) {
                            if (++classifiedStableCount >= 2) {
                                if (adoptClassifiedBoard(verified)) {
                                    statusTextView.setText("Panel diluruskan ke papan asli. "
                                            + game.statusSummary());
                                    analyzeCurrentPosition();
                                }
                                pendingClassifiedFen = null;
                                classifiedStableCount = 0;
                            }
                        } else {
                            pendingClassifiedFen = vBoard;
                            classifiedStableCount = 1;
                        }
                    } else {
                        pendingClassifiedFen = null;
                        classifiedStableCount = 0;
                    }
                }
            }
            if (!lastBestMove.isEmpty() && currentMode == OverlayMode.AR_PLAYING
                    && isValidSuggestedMove(lastBestMove)) {
                arHintView.updateHint(lastCorners, lastBestMove, !panelBoardView.isFlipped());
            }
        } finally {
            bmp.recycle();
        }
    }

    /**
     * Adopsi posisi hasil bacaan jenis bidak. Giliran disimpulkan dari skak:
     * raja yang sedang diskak adalah pihak yang harus jalan; selain itu
     * giliran panel dipertahankan. Posisi kedua raja diskak ditolak.
     */
    private boolean adoptClassifiedBoard(char[] classified) {
        String boardPart = BoardScanner.boardToFen(classified, 'w');
        boardPart = boardPart.substring(0, boardPart.indexOf(' '));
        char turn = game.getSideToMove();
        try {
            ChessGame probe = game.copy();
            probe.loadFen(boardPart + " w - - 0 1");
            boolean whiteCheck = probe.isKingInCheck('w');
            boolean blackCheck = probe.isKingInCheck('b');
            if (whiteCheck && blackCheck) return false;
            if (whiteCheck) turn = 'w';
            else if (blackCheck) turn = 'b';
            game.loadFen(boardPart + " " + turn + " - - 0 1");
        } catch (Exception e) {
            return false;
        }
        scanner.resetTracking();
        lastAnalyzedFen = "";
        panelBoardView.invalidate();
        return true;
    }

    private void refreshSync() {
        if (!scanRunning) {
            statusTextView.setText("Aktifkan Scan Live dulu dari aplikasi.");
            return;
        }
        setMode(OverlayMode.AR_PLAYING);
        Toast.makeText(this, "Membaca ulang papan...", Toast.LENGTH_SHORT).show();
        mainHandler.postDelayed(() -> {
            Bitmap snap = acquireSingleBitmap();
            BoardScanner.DetectionResult res = snap == null ? null
                    : scanner.scanFrame(snap, screenW, screenH);
            if (snap != null) snap.recycle();
            if (res == null) {
                statusTextView.setText("Refresh gagal: papan belum terdeteksi.");
                setMode(OverlayMode.PANEL_CONFIG);
                return;
            }
            scanner.calibrateStartPosition(res);
            lastCorners = res.screenCorners;
            panelBoardView.setFlipped(!res.bottomIsWhite);
            arHintView.updateBoardCorners(lastCorners);
            char[] classified = scanner.classifyBoard(res.cellSignature, res.cellPatches, res.bottomIsWhite);
            if (classified == null) {
                statusTextView.setText("Refresh gagal: bidak belum dikenali ("
                        + scanner.templateCount() + "/12 template). Mulai Scan Live dari posisi awal sekali.");
                setMode(OverlayMode.PANEL_CONFIG);
                return;
            }
            try {
                game.loadFen(BoardScanner.boardToFen(classified, game.getSideToMove()));
            } catch (Exception e) {
                statusTextView.setText("Refresh gagal: posisi hasil bacaan tidak valid.");
                setMode(OverlayMode.PANEL_CONFIG);
                return;
            }
            scanner.resetTracking();
            pendingClassifiedFen = null;
            classifiedStableCount = 0;
            lastAnalyzedFen = "";
            panelBoardView.invalidate();
            statusTextView.setText("Sinkron ulang selesai. " + game.statusSummary());
            Toast.makeText(this, "Sinkron ulang selesai", Toast.LENGTH_SHORT).show();
            analyzeCurrentPosition();
        }, 900);
    }

    private void lockBoardNow() {
        if (!scanRunning) {
            autoLockPending = false;
            if (statusTextView != null) {
                statusTextView.setText("Aktifkan Scan Live dulu dari aplikasi.");
            }
            return;
        }
        setMode(OverlayMode.AR_PLAYING);
        mainHandler.postDelayed(() -> {
            autoLockPending = false;
            Bitmap snap = acquireSingleBitmap();
            BoardScanner.DetectionResult res = snap == null ? null
                    : scanner.scanFrame(snap, screenW, screenH);
            if (snap != null) snap.recycle();
            if (res != null) {
                scanner.calibrateStartPosition(res);
                char[] locked = scanner.classifyBoard(res.cellSignature, res.cellPatches, res.bottomIsWhite);
                if (locked != null) {
                    String fen = BoardScanner.boardToFen(locked, game.getSideToMove());
                    if (!fen.substring(0, fen.indexOf(' '))
                            .equals(game.toFen().substring(0, game.toFen().indexOf(' ')))) {
                        try {
                            game.loadFen(fen);
                            scanner.resetTracking();
                            lastAnalyzedFen = "";
                            panelBoardView.invalidate();
                        } catch (Exception ignored) {
                        }
                    }
                }
                stableDetectCount = 0;
                lastCorners = res.screenCorners;
                panelBoardView.setFlipped(!res.bottomIsWhite);
                statusTextView.setText("Papan terkunci (" + (res.bottomIsWhite ? "Putih" : "Hitam")
                        + " di bawah). Main saja, saran pink mengikuti.");
                arHintView.updateBoardCorners(lastCorners);
                if (!lastBestMove.isEmpty() && isValidSuggestedMove(lastBestMove)) {
                    arHintView.updateHint(lastCorners, lastBestMove, !panelBoardView.isFlipped());
                }
                analyzeCurrentPosition();
            } else {
                statusTextView.setText("Papan belum terdeteksi, panel dibuka lagi.");
                setMode(OverlayMode.PANEL_CONFIG);
            }
        }, 800);
    }

    private void syncBoardState() {
        boardState.loadFen(game.toFen());
        if (panelBoardView != null) {
            boardState.setBoardFlipped(panelBoardView.isFlipped());
        }
    }

    private void refreshRenderer() {
        syncBoardState();
        if (rendererView != null) {
            rendererView.updateState(boardState, lastAdvice);
        }
    }

    public boolean onDetectedMove(String uciMove) {
        if (uciMove != null && game.makeMoveUci(uciMove)) {
            if (panelBoardView != null) panelBoardView.invalidate();
            analyzeCurrentPosition();
            return true;
        }
        return false;
    }

    private boolean isLegalMove(String uci) {
        if (uci == null || uci.length() < 4) return false;
        for (ChessGame.Move m : game.generateLegalMoves()) {
            if (m.toUci().equals(uci)) return true;
        }
        return false;
    }

    private void analyzeCurrentPosition() {
        String fen = game.toFen();
        if (fen.equals(lastAnalyzedFen)) return;
        lastAnalyzedFen = fen;
        lastBestMove = "";
        lastAdvice = null;
        if (panelBoardView != null) panelBoardView.setBestMove("");
        if (arHintView != null) arHintView.clearHint();
        syncBoardState();
        refreshRenderer();
        if (engine != null) {
            engine.analyzeFen(fen, game.getSideToMove(), ENGINE_DEPTH);
        }
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "Chess Overlay Service", NotificationManager.IMPORTANCE_LOW);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private Notification buildNotification(boolean scanActive) {
        Intent openIntent = new Intent(this, OverlayService.class).setAction(ACTION_OPEN_PANEL);
        PendingIntent piOpen = PendingIntent.getService(
                this, 1, openIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent stopIntent = new Intent(this, OverlayService.class).setAction(ACTION_STOP);
        PendingIntent piStop = PendingIntent.getService(
                this, 2, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle(scanActive ? "Chess Overlay \u2014 Scan Live AR" : "Chess Overlay aktif")
                .setContentText("Ketuk Buka Panel untuk mengatur ukuran/posisi, atau Hentikan.")
                .setOngoing(true)
                .setContentIntent(piOpen)
                .addAction(new Notification.Action.Builder(
                        android.R.drawable.ic_menu_view, "Buka Panel", piOpen).build())
                .addAction(new Notification.Action.Builder(
                        android.R.drawable.ic_menu_close_clear_cancel, "Hentikan", piStop).build())
                .build();
    }

    @Override
    public void onDestroy() {
        stopScanCapture();
        if (engine != null) engine.shutdown();
        if (viewsAttached) {
            try { wm.removeView(arHintView); } catch (Exception ignored) {}
            try { wm.removeView(controlPanelView); } catch (Exception ignored) {}
            try { wm.removeView(miniChipView); } catch (Exception ignored) {}
            viewsAttached = false;
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
