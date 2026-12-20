package com.anan.chessoverlay;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

/**
 * Papan catur interaktif mini untuk panel konfigurasi dan MainActivity.
 */
public class BoardView extends View {
    public interface MoveListener {
        void onMove(String uciMove);
    }

    private static final int LIGHT_SQ = Color.parseColor("#EEEED2");
    private static final int DARK_SQ = Color.parseColor("#769656");
    private static final int SELECTED_SQ = Color.argb(140, 255, 215, 64);
    private static final int HINT_FROM_SQ = Color.argb(135, 255, 64, 129);
    private static final int HINT_TO_SQ = Color.argb(175, 255, 20, 147);

    private final Paint sqPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pieceFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pieceStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint coordPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arrowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private ChessGame game;
    private MoveListener listener;
    private boolean flipped = false; // false = Putih di bawah, true = Hitam di bawah
    private int selFile = -1, selRank = -1;
    private String bestMoveUci = "";

    public BoardView(Context context) {
        super(context);
        pieceFill.setTextAlign(Paint.Align.CENTER);
        pieceFill.setTypeface(Typeface.DEFAULT_BOLD);

        pieceStroke.setTextAlign(Paint.Align.CENTER);
        pieceStroke.setTypeface(Typeface.DEFAULT_BOLD);
        pieceStroke.setStyle(Paint.Style.STROKE);

        coordPaint.setTypeface(Typeface.DEFAULT_BOLD);
        arrowPaint.setStyle(Paint.Style.STROKE);
        arrowPaint.setStrokeCap(Paint.Cap.ROUND);
        arrowPaint.setColor(Color.argb(220, 255, 20, 147));
    }

    public void setGame(ChessGame game) {
        this.game = game;
        selFile = -1;
        selRank = -1;
        invalidate();
    }

    public void setMoveListener(MoveListener listener) {
        this.listener = listener;
    }

    public void setFlipped(boolean flipped) {
        this.flipped = flipped;
        invalidate();
    }

    public boolean isFlipped() {
        return flipped;
    }

    public void setBestMove(String uci) {
        this.bestMoveUci = uci == null ? "" : uci;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int size = Math.min(getWidth(), getHeight());
        if (size <= 0) return;
        float sq = size / 8f;

        int bf = -1, br = -1, tf = -1, tr = -1;
        if (bestMoveUci.length() >= 4) {
            bf = bestMoveUci.charAt(0) - 'a';
            br = bestMoveUci.charAt(1) - '1';
            tf = bestMoveUci.charAt(2) - 'a';
            tr = bestMoveUci.charAt(3) - '1';
        }

        pieceFill.setTextSize(sq * 0.72f);
        pieceStroke.setTextSize(sq * 0.72f);
        pieceStroke.setStrokeWidth(Math.max(1.5f, sq * 0.045f));
        coordPaint.setTextSize(Math.max(10f, sq * 0.22f));

        Paint.FontMetrics fm = pieceFill.getFontMetrics();
        float textCenterOffset = -(fm.ascent + fm.descent) / 2f;

        for (int row = 0; row < 8; row++) {
            for (int col = 0; col < 8; col++) {
                int file = flipped ? (7 - col) : col;
                int rank = flipped ? row : (7 - row);
                boolean light = ((file + rank) & 1) == 1;

                float x = col * sq;
                float y = row * sq;
                sqPaint.setColor(light ? LIGHT_SQ : DARK_SQ);
                canvas.drawRect(x, y, x + sq, y + sq, sqPaint);

                if (file == selFile && rank == selRank) {
                    sqPaint.setColor(SELECTED_SQ);
                    canvas.drawRect(x, y, x + sq, y + sq, sqPaint);
                } else if (file == bf && rank == br) {
                    sqPaint.setColor(HINT_FROM_SQ);
                    canvas.drawRect(x, y, x + sq, y + sq, sqPaint);
                } else if (file == tf && rank == tr) {
                    sqPaint.setColor(HINT_TO_SQ);
                    canvas.drawRect(x, y, x + sq, y + sq, sqPaint);
                }

                if (col == 0) {
                    coordPaint.setColor(light ? DARK_SQ : LIGHT_SQ);
                    canvas.drawText(String.valueOf(rank + 1), x + sq * 0.08f, y + sq * 0.25f, coordPaint);
                }
                if (row == 7) {
                    coordPaint.setColor(light ? DARK_SQ : LIGHT_SQ);
                    canvas.drawText(String.valueOf((char) ('a' + file)),
                            x + sq * 0.80f, y + sq * 0.92f, coordPaint);
                }

                if (game != null) {
                    char p = game.getPiece(file, rank);
                    if (p != 0) {
                        String glyph = pieceGlyph(p);
                        float cx = x + sq * 0.5f;
                        float cy = y + sq * 0.5f + textCenterOffset;
                        boolean white = ChessGame.isWhite(p);
                        pieceStroke.setColor(white ? Color.parseColor("#222222") : Color.parseColor("#F5F5F5"));
                        pieceFill.setColor(white ? Color.WHITE : Color.parseColor("#181818"));
                        canvas.drawText(glyph, cx, cy, pieceStroke);
                        canvas.drawText(glyph, cx, cy, pieceFill);
                    }
                }
            }
        }

        if (bf >= 0 && bf <= 7 && br >= 0 && br <= 7 && tf >= 0 && tf <= 7 && tr >= 0 && tr <= 7) {
            int sc = flipped ? (7 - bf) : bf;
            int sr = flipped ? br : (7 - br);
            int ec = flipped ? (7 - tf) : tf;
            int er = flipped ? tr : (7 - tr);
            arrowPaint.setStrokeWidth(Math.max(3f, sq * 0.14f));
            canvas.drawLine((sc + 0.5f) * sq, (sr + 0.5f) * sq,
                    (ec + 0.5f) * sq, (er + 0.5f) * sq, arrowPaint);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (game == null || event.getAction() != MotionEvent.ACTION_DOWN) return true;
        int size = Math.min(getWidth(), getHeight());
        if (size <= 0) return true;
        float sq = size / 8f;
        int col = (int) (event.getX() / sq);
        int row = (int) (event.getY() / sq);
        if (col < 0 || col > 7 || row < 0 || row > 7) return true;

        int file = flipped ? (7 - col) : col;
        int rank = flipped ? row : (7 - row);

        if (selFile >= 0 && (selFile != file || selRank != rank)) {
            String uci = "" + (char) ('a' + selFile) + (char) ('1' + selRank)
                    + (char) ('a' + file) + (char) ('1' + rank);
            if (game.makeMoveUci(uci)) {
                selFile = -1;
                selRank = -1;
                bestMoveUci = "";
                invalidate();
                if (listener != null) listener.onMove(uci);
                return true;
            }
        }
        char p = game.getPiece(file, rank);
        if (p != 0) {
            boolean whitePiece = ChessGame.isWhite(p);
            if ((whitePiece && game.getSideToMove() == 'w') || (!whitePiece && game.getSideToMove() == 'b')) {
                selFile = file;
                selRank = rank;
                invalidate();
                return true;
            }
        }
        selFile = -1;
        selRank = -1;
        invalidate();
        return true;
    }

    private static String pieceGlyph(char p) {
        switch (p) {
            case 'K': return "\u2654";
            case 'Q': return "\u2655";
            case 'R': return "\u2656";
            case 'B': return "\u2657";
            case 'N': return "\u2658";
            case 'P': return "\u2659";
            case 'k': return "\u265A";
            case 'q': return "\u265B";
            case 'r': return "\u265C";
            case 'b': return "\u265D";
            case 'n': return "\u265E";
            case 'p': return "\u265F";
            default: return "";
        }
    }
}
