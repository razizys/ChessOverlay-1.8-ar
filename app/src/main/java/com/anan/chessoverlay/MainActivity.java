package com.anan.chessoverlay;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Layar utama Chess Overlay 1.8:
 * izin overlay, notifikasi, mulai panel analisis, mulai Scan Live AR, impor/ekspor FEN.
 */
public class MainActivity extends Activity {
    private static final int REQ_MEDIA_PROJECTION = 2001;
    private static final int REQ_NOTIF = 2002;

    private final ChessGame previewGame = new ChessGame();
    private BoardView previewBoard;
    private TextView statusPerm;
    private TextView statusEngine;
    private TextView statusSize;
    private CheckBox cbHideChip;
    private SharedPreferences prefs;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(OverlayService.PREFS_NAME, MODE_PRIVATE);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.BG_DARK);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 16);
        root.setPadding(p, Ui.dp(this, 24), p, p);
        scroll.addView(root);

        // Header
        TextView title = Ui.makeText(this, "Chess Overlay 1.8 AR", Ui.TEXT_PRIMARY, 22f, true);
        TextView subtitle = Ui.makeText(this,
                "Stockfish 19 native arm64 • Saran petak pink AR tembus ketukan (2D & 3D)",
                Ui.TEXT_MUTED, 12.5f, false);
        subtitle.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 14));
        root.addView(title);
        root.addView(subtitle);

        // Status Card
        LinearLayout card = makeCard();
        statusPerm = Ui.makeText(this, "", Ui.TEXT_PRIMARY, 12.5f, false);
        statusEngine = Ui.makeText(this, "", Ui.TEXT_PRIMARY, 12.5f, false);
        statusSize = Ui.makeText(this, "", Ui.TEXT_MUTED, 12f, false);
        card.addView(statusPerm);
        card.addView(statusEngine);
        card.addView(statusSize);
        root.addView(card);

        // Action buttons
        Button btnOverlayPerm = Ui.makeButton(this, "1. Izinkan Tampil di Atas Aplikasi", Ui.BG_CARD, Ui.TEXT_PRIMARY, 13f);
        btnOverlayPerm.setOnClickListener(v -> requestOverlayPermission());
        root.addView(btnOverlayPerm, fullBtnLp());

        Button btnStartPanel = Ui.makeButton(this, "2. Mulai Panel Analisis", Ui.ACCENT_GREEN, Color.WHITE, 13.5f);
        btnStartPanel.setOnClickListener(v -> startPanelOnly());
        root.addView(btnStartPanel, fullBtnLp());

        Button btnStartAr = Ui.makeButton(this, "3. Mulai Scan Live AR (Petak Pink)", Ui.ACCENT_PINK, Color.WHITE, 13.5f);
        btnStartAr.setOnClickListener(v -> requestScreenCaptureForAr());
        root.addView(btnStartAr, fullBtnLp());

        Button btnStop = Ui.makeButton(this, "Hentikan Overlay / Scan", Ui.ACCENT_RED, Color.WHITE, 12.5f);
        btnStop.setOnClickListener(v -> stopService(new Intent(this, OverlayService.class).setAction(OverlayService.ACTION_STOP)));
        root.addView(btnStop, fullBtnLp());

        cbHideChip = new CheckBox(this);
        cbHideChip.setText("Sembunyikan tombol kecil 'AR' saat main (buka ulang via notifikasi)");
        cbHideChip.setTextColor(Ui.TEXT_MUTED);
        cbHideChip.setChecked(prefs.getBoolean(OverlayService.KEY_HIDE_CHIP, false));
        cbHideChip.setOnCheckedChangeListener((buttonView, isChecked) ->
                prefs.edit().putBoolean(OverlayService.KEY_HIDE_CHIP, isChecked).apply());
        LinearLayout.LayoutParams cbLp = fullBtnLp();
        root.addView(cbHideChip, cbLp);

        // Board preview & FEN tools
        LinearLayout boardCard = makeCard();
        boardCard.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView pTitle = Ui.makeText(this, "Posisi Awal / Tengah Partai (FEN)", Ui.TEXT_PRIMARY, 13f, true);
        pTitle.setPadding(0, 0, 0, Ui.dp(this, 8));
        boardCard.addView(pTitle);

        previewBoard = new BoardView(this);
        previewBoard.setGame(previewGame);
        int bSize = Ui.dp(this, 240);
        boardCard.addView(previewBoard, new LinearLayout.LayoutParams(bSize, bSize));

        LinearLayout fenRow = new LinearLayout(this);
        fenRow.setOrientation(LinearLayout.HORIZONTAL);
        fenRow.setPadding(0, Ui.dp(this, 10), 0, 0);
        Button btnImport = Ui.makeButton(this, "Impor FEN", Ui.BG_DARK, Ui.TEXT_PRIMARY, 12f);
        Button btnFlip = Ui.makeButton(this, "Balik", Ui.BG_DARK, Ui.TEXT_PRIMARY, 12f);
        Button btnReset = Ui.makeButton(this, "Reset", Ui.BG_DARK, Ui.TEXT_PRIMARY, 12f);
        LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        fLp.setMargins(Ui.dp(this, 3), 0, Ui.dp(this, 3), 0);
        fenRow.addView(btnImport, fLp);
        fenRow.addView(btnFlip, fLp);
        fenRow.addView(btnReset, fLp);
        boardCard.addView(fenRow, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        btnImport.setOnClickListener(v -> showImportFenDialog());
        btnFlip.setOnClickListener(v -> previewBoard.setFlipped(!previewBoard.isFlipped()));
        btnReset.setOnClickListener(v -> {
            previewGame.reset();
            previewBoard.invalidate();
        });
        root.addView(boardCard);

        // Info Card
        LinearLayout noteCard = makeCard();
        TextView note = Ui.makeText(this,
                "Tips Android 14+: saat dialog rekam layar muncul, pilih \"Rekam satu aplikasi\" lalu pilih aplikasi catur agar overlay pink tidak ikut terekam.\n" +
                "Untuk latihan/analisis pribadi. Aplikasi target dengan FLAG_SECURE tidak dapat dipindai.",
                Ui.TEXT_MUTED, 11.5f, false);
        noteCard.addView(note);
        root.addView(noteCard);

        setContentView(scroll);
        maybeRequestNotificationPermission();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatus();
    }

    private void refreshStatus() {
        boolean hasOverlay = Settings.canDrawOverlays(this);
        boolean hasSf = EngineClient.isBinaryPresent(this);
        int savedDp = prefs.getInt(OverlayService.KEY_BOARD_DP, OverlayService.BOARD_DEFAULT_DP);
        statusPerm.setText("Izin Overlay: " + (hasOverlay ? "Aktif" : "Belum diizinkan"));
        statusEngine.setText("Stockfish 19 (arm64): " + (hasSf ? "Tersedia" : "Tidak ditemukan"));
        statusSize.setText("Ukuran panel tersimpan: " + savedDp + " dp (rentang 140-340 dp)");
    }

    private void maybeRequestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
            }
        }
    }

    private void requestOverlayPermission() {
        if (Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Izin overlay sudah aktif.", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + getPackageName()));
        startActivity(i);
    }

    private void startPanelOnly() {
        if (!Settings.canDrawOverlays(this)) {
            requestOverlayPermission();
            return;
        }
        Intent i = new Intent(this, OverlayService.class)
                .setAction(OverlayService.ACTION_START_PANEL)
                .putExtra(OverlayService.EXTRA_FEN, previewGame.toFen())
                .putExtra(OverlayService.EXTRA_FLIPPED, previewBoard.isFlipped());
        startForegroundService(i);
        moveTaskToBack(true);
    }

    private void requestScreenCaptureForAr() {
        if (!Settings.canDrawOverlays(this)) {
            requestOverlayPermission();
            return;
        }
        MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        if (mpm == null) {
            Toast.makeText(this, "Perangkat tidak mendukung MediaProjection.", Toast.LENGTH_SHORT).show();
            return;
        }
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_MEDIA_PROJECTION);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_MEDIA_PROJECTION) {
            if (resultCode == RESULT_OK && data != null) {
                Intent svc = new Intent(this, OverlayService.class)
                        .setAction(OverlayService.ACTION_START_SCAN)
                        .putExtra(OverlayService.EXTRA_RESULT_CODE, resultCode)
                        .putExtra(OverlayService.EXTRA_RESULT_DATA, data)
                        .putExtra(OverlayService.EXTRA_FEN, previewGame.toFen())
                        .putExtra(OverlayService.EXTRA_FLIPPED, previewBoard.isFlipped());
                startForegroundService(svc);
                moveTaskToBack(true);
            } else {
                Toast.makeText(this, "Izin tangkapan layar dibatalkan.", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void showImportFenDialog() {
        EditText et = new EditText(this);
        et.setHint("Tempel FEN di sini");
        et.setText(previewGame.toFen());
        new AlertDialog.Builder(this)
                .setTitle("Impor FEN")
                .setView(et)
                .setPositiveButton("Terapkan", (d, w) -> {
                    try {
                        previewGame.loadFen(et.getText().toString());
                        previewBoard.invalidate();
                        Toast.makeText(this, "FEN berhasil diimpor.", Toast.LENGTH_SHORT).show();
                    } catch (IllegalArgumentException e) {
                        Toast.makeText(this, "FEN tidak valid: " + e.getMessage(), Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private LinearLayout makeCard() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(this, 12);
        l.setPadding(pad, pad, pad, pad);
        l.setBackground(Ui.roundRect(Ui.BG_CARD, Ui.dp(this, 12), Ui.BORDER, Ui.dp(this, 1)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Ui.dp(this, 12);
        l.setLayoutParams(lp);
        return l;
    }

    private LinearLayout.LayoutParams fullBtnLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Ui.dp(this, 8);
        return lp;
    }
}
