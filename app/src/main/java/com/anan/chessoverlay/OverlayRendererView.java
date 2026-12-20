package com.anan.chessoverlay;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

public class OverlayRendererView extends View {

    private final Paint boardBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint lightSqPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint darkSqPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint highlightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arrowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ponderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint piecePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private boolean hintOnly = false;
    private BoardState boardState = new BoardState();
    private ChessEngineAdvisor.Advice advice;

    // Kalibrasi ROI papan di atas layar game (0..1)
    private float boardTopRatio = 0.30f;
    private float boardBottomRatio = 0.75f;

    public OverlayRendererView(Context context) {
        super(context);
        init();
    }

    public OverlayRendererView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        boardBgPaint.setColor(Color.parseColor("#CC18181B"));
        lightSqPaint.setColor(Color.parseColor("#55E5D3B3"));
        darkSqPaint.setColor(Color.parseColor("#557A6248"));

        highlightPaint.setStyle(Paint.Style.STROKE);
        highlightPaint.setStrokeWidth(7f);
        highlightPaint.setColor(Color.parseColor("#EEEC4899"));

        arrowPaint.setStyle(Paint.Style.STROKE);
        arrowPaint.setStrokeWidth(16f);
        arrowPaint.setStrokeCap(Paint.Cap.ROUND);
        arrowPaint.setColor(Color.parseColor("#D9D946EF"));

        ponderPaint.setStyle(Paint.Style.STROKE);
        ponderPaint.setStrokeWidth(9f);
        ponderPaint.setColor(Color.parseColor("#AA38BDF8"));

        pillPaint.setColor(Color.parseColor("#E6581C87"));

        textPaint.setColor(Color.WHITE);
        textPaint.setTextSize(36f);
        textPaint.setTextAlign(Paint.Align.CENTER);

        piecePaint.setColor(Color.WHITE);
        piecePaint.setTextAlign(Paint.Align.CENTER);
    }

    public void updateState(BoardState state, ChessEngineAdvisor.Advice advice) {
        this.boardState = state;
        this.advice = advice;
        invalidate();
    }

    /** Mode panel: hanya pill saran + strip PV, tanpa mini-board. */
    public void setHintOnly(boolean hintOnly) {
        this.hintOnly = hintOnly;
        invalidate();
    }

    public void setBoardBoundsRatio(float top, float bottom) {
        this.boardTopRatio = top;
        this.boardBottomRatio = bottom;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();

        if (hintOnly) {
            drawHintStrip(canvas, w, h);
            return;
        }
        float boardSize = Math.min(w * 0.96f, (boardBottomRatio - boardTopRatio) * h);
        float left = (w - boardSize) / 2f;
        float top = h * boardTopRatio;
        float sq = boardSize / 8f;

        // Pill saran realtime di atas papan
        if (advice != null) {
            String pillText = "Terbaik: " + advice.bestSanLabel + " (" + advice.bestUci + ") • Eval " + advice.evalText;
            RectF pillRect = new RectF(w * 0.10f, top - 96f, w * 0.90f, top - 20f);
            canvas.drawRoundRect(pillRect, 28f, 28f, pillPaint);
            canvas.drawText(pillText, w / 2f, top - 46f, textPaint);
        }

        // Panel latar belakang papan 8x8 + sinkronisasi bidak
        canvas.drawRoundRect(new RectF(left - 8f, top - 8f, left + boardSize + 8f, top + boardSize + 8f), 14f, 14f, boardBgPaint);
        char[] cells = boardState.copyBoard();
        piecePaint.setTextSize(sq * 0.62f);

        for (int r = 0; r < 8; r++) {
            for (int c = 0; c < 8; c++) {
                float x1 = left + c * sq;
                float y1 = top + r * sq;
                canvas.drawRect(x1, y1, x1 + sq, y1 + sq, ((r + c) % 2 == 0) ? lightSqPaint : darkSqPaint);

                int idx = boardState.isBoardFlipped() ? (63 - (r * 8 + c)) : (r * 8 + c);
                char piece = cells[idx];
                if (piece != '.') {
                    piecePaint.setColor(Character.isUpperCase(piece) ? Color.WHITE : Color.parseColor("#111827"));
                    canvas.drawText(pieceGlyph(piece), x1 + sq / 2f, y1 + sq * 0.72f, piecePaint);
                }
            }
        }

        // Panah langkah terbaik + highlight petak
        if (advice != null && advice.bestUci != null && advice.bestUci.length() >= 4) {
            drawMoveArrow(canvas, left, top, sq, advice.bestUci, arrowPaint, true);
        }
        if (advice != null && advice.ponderUci != null && advice.ponderUci.length() >= 4) {
            drawMoveArrow(canvas, left, top, sq, advice.ponderUci, ponderPaint, false);
        }

        // Strip PV lanjutan di bawah papan
        if (advice != null && advice.pvLine != null && !advice.pvLine.isEmpty()) {
            String pvText = "PV: " + String.join(" → ", advice.pvLine);
            RectF pvRect = new RectF(left, top + boardSize + 16f, left + boardSize, top + boardSize + 74f);
            canvas.drawRoundRect(pvRect, 18f, 18f, boardBgPaint);
            textPaint.setTextSize(28f);
            canvas.drawText(pvText, w / 2f, top + boardSize + 55f, textPaint);
            textPaint.setTextSize(36f);
        }
    }

    private void drawHintStrip(Canvas canvas, float w, float h) {
        if (advice == null) return;
        String evalShort = advice.evalText == null ? ""
                : advice.evalText.replace("Eval ", "").replaceAll(" Depth \\d+", "");
        String pillText = "Terbaik: " + advice.bestSanLabel + " (" + advice.bestUci + ")"
                + (evalShort.isEmpty() ? "" : " \u2022 " + evalShort);
        textPaint.setTextSize(34f);
        float pillWidth = textPaint.measureText(pillText);
        if (pillWidth > w - 32f) {
            textPaint.setTextSize(34f * (w - 32f) / pillWidth);
        }
        canvas.drawRoundRect(new RectF(4f, 4f, w - 4f, h * 0.52f), 24f, 24f, pillPaint);
        canvas.drawText(pillText, w / 2f, h * 0.36f, textPaint);
        if (advice.pvLine != null && !advice.pvLine.isEmpty()) {
            String pvText = "PV: " + String.join(" \u2192 ", advice.pvLine);
            if (pvText.length() > 46) pvText = pvText.substring(0, 46) + "\u2026";
            textPaint.setTextSize(Math.min(26f, w / 22f));
            canvas.drawRoundRect(new RectF(4f, h * 0.58f, w - 4f, h - 4f), 18f, 18f, boardBgPaint);
            canvas.drawText(pvText, w / 2f, h * 0.86f, textPaint);
        }
        textPaint.setTextSize(36f);
    }

    private void drawMoveArrow(Canvas canvas, float left, float top, float sq, String uci, Paint paint, boolean highlightSquares) {
        int fromIdx = BoardState.algebraToIndex(uci.substring(0, 2));
        int toIdx = BoardState.algebraToIndex(uci.substring(2, 4));
        if (fromIdx < 0 || toIdx < 0) return;

        int dFrom = boardState.isBoardFlipped() ? 63 - fromIdx : fromIdx;
        int dTo = boardState.isBoardFlipped() ? 63 - toIdx : toIdx;

        float x1 = left + (dFrom % 8 + 0.5f) * sq;
        float y1 = top + (dFrom / 8 + 0.5f) * sq;
        float x2 = left + (dTo % 8 + 0.5f) * sq;
        float y2 = top + (dTo / 8 + 0.5f) * sq;

        if (highlightSquares) {
            canvas.drawRect(left + (dFrom % 8) * sq + 4f, top + (dFrom / 8) * sq + 4f,
                    left + (dFrom % 8 + 1) * sq - 4f, top + (dFrom / 8 + 1) * sq - 4f, highlightPaint);
            canvas.drawRect(left + (dTo % 8) * sq + 4f, top + (dTo / 8) * sq + 4f,
                    left + (dTo % 8 + 1) * sq - 4f, top + (dTo / 8 + 1) * sq - 4f, highlightPaint);
        }
        canvas.drawLine(x1, y1, x2, y2, paint);
        canvas.drawCircle(x2, y2, sq * 0.14f, paint);
    }

    private String pieceGlyph(char p) {
        switch (p) {
            case 'K': return "♔";
            case 'Q': return "♕";
            case 'R': return "♖";
            case 'B': return "♗";
            case 'N': return "♘";
            case 'P': return "♙";
            case 'k': return "♚";
            case 'q': return "♛";
            case 'r': return "♜";
            case 'b': return "♝";
            case 'n': return "♞";
            case 'p': return "♟";
            default: return "";
        }
    }
}
