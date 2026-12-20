package com.anan.chessoverlay;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PointF;
import android.view.View;

/**
 * View transparan layar penuh (click-through) yang menggambar saran langkah
 * berupa petak neon pink menyala langsung di atas papan asli, baik 2D maupun 3D miring.
 */
public class ArHintOverlayView extends View {
    private final Paint fromFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint toFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arrowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arrowHeadPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint framePreviewPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Matrix boardMatrix = new Matrix();
    private final Path cellPath = new Path();
    private final Path boardOutlinePath = new Path();
    private final Path arrowHeadPath = new Path();

    private final float[] corners = new float[8]; // TL, TR, BR, BL relatif terhadap origin view ini
    private boolean hasBoard = false;
    private boolean showCalibrationOutline = false;

    private int fromCol = -1, fromRow = -1;
    private int toCol = -1, toRow = -1;

    public ArHintOverlayView(Context context) {
        super(context);
        setWillNotDraw(false);
        setBackgroundColor(Color.TRANSPARENT);

        fromFillPaint.setStyle(Paint.Style.FILL);
        fromFillPaint.setColor(Color.argb(105, 255, 64, 129));

        toFillPaint.setStyle(Paint.Style.FILL);
        toFillPaint.setColor(Color.argb(135, 255, 20, 147));

        glowPaint.setStyle(Paint.Style.STROKE);
        glowPaint.setStrokeWidth(14f);
        glowPaint.setColor(Color.argb(95, 255, 46, 136));

        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(5f);
        borderPaint.setColor(Color.argb(255, 255, 20, 147));

        arrowPaint.setStyle(Paint.Style.STROKE);
        arrowPaint.setStrokeWidth(10f);
        arrowPaint.setStrokeCap(Paint.Cap.ROUND);
        arrowPaint.setColor(Color.argb(215, 255, 105, 180));

        arrowHeadPaint.setStyle(Paint.Style.FILL);
        arrowHeadPaint.setColor(Color.argb(235, 255, 20, 147));

        framePreviewPaint.setStyle(Paint.Style.STROKE);
        framePreviewPaint.setStrokeWidth(4f);
        framePreviewPaint.setColor(Color.argb(150, 255, 105, 180));
    }

    public void setShowCalibrationOutline(boolean show) {
        if (this.showCalibrationOutline != show) {
            this.showCalibrationOutline = show;
            postInvalidate();
        }
    }

    public void updateBoardCorners(float[] screenCorners) {
        if (screenCorners == null || screenCorners.length != 8) return;
        int[] origin = new int[2];
        getLocationOnScreen(origin);
        for (int i = 0; i < 4; i++) {
            corners[i * 2] = screenCorners[i * 2] - origin[0];
            corners[i * 2 + 1] = screenCorners[i * 2 + 1] - origin[1];
        }
        float[] src = new float[]{0f, 0f, 8f, 0f, 8f, 8f, 0f, 8f};
        boardMatrix.setPolyToPoly(src, 0, corners, 0, 4);
        hasBoard = true;
        postInvalidate();
    }

    public void updateHint(float[] screenCorners, String uciMove, boolean bottomIsWhite) {
        if (screenCorners != null && screenCorners.length == 8) {
            updateBoardCorners(screenCorners);
        }
        if (uciMove == null || uciMove.length() < 4) {
            clearHint();
            return;
        }
        int ff = uciMove.charAt(0) - 'a';
        int fr = uciMove.charAt(1) - '1';
        int tf = uciMove.charAt(2) - 'a';
        int tr = uciMove.charAt(3) - '1';
        if (ff < 0 || ff > 7 || fr < 0 || fr > 7 || tf < 0 || tf > 7 || tr < 0 || tr > 7) {
            clearHint();
            return;
        }
        if (bottomIsWhite) {
            fromCol = ff;
            fromRow = 7 - fr;
            toCol = tf;
            toRow = 7 - tr;
        } else {
            fromCol = 7 - ff;
            fromRow = fr;
            toCol = 7 - tf;
            toRow = tr;
        }
        postInvalidate();
    }

    public void clearHint() {
        fromCol = -1;
        fromRow = -1;
        toCol = -1;
        toRow = -1;
        postInvalidate();
    }

    public void clearAll() {
        hasBoard = false;
        fromCol = -1;
        fromRow = -1;
        toCol = -1;
        toRow = -1;
        postInvalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (!hasBoard) return;

        if (showCalibrationOutline) {
            boardOutlinePath.reset();
            boardOutlinePath.moveTo(corners[0], corners[1]);
            boardOutlinePath.lineTo(corners[2], corners[3]);
            boardOutlinePath.lineTo(corners[4], corners[5]);
            boardOutlinePath.lineTo(corners[6], corners[7]);
            boardOutlinePath.close();
            canvas.drawPath(boardOutlinePath, framePreviewPaint);
        }

        if (fromCol >= 0 && fromRow >= 0 && toCol >= 0 && toRow >= 0) {
            drawCell(canvas, fromCol, fromRow, fromFillPaint);
            drawCell(canvas, toCol, toRow, toFillPaint);
            drawArrow(canvas, fromCol + 0.5f, fromRow + 0.5f, toCol + 0.5f, toRow + 0.5f);
        }
    }

    private void drawCell(Canvas canvas, int col, int row, Paint fill) {
        float pad = 0.04f;
        float[] pts = new float[]{
                col + pad, row + pad,
                col + 1f - pad, row + pad,
                col + 1f - pad, row + 1f - pad,
                col + pad, row + 1f - pad
        };
        boardMatrix.mapPoints(pts);
        cellPath.reset();
        cellPath.moveTo(pts[0], pts[1]);
        cellPath.lineTo(pts[2], pts[3]);
        cellPath.lineTo(pts[4], pts[5]);
        cellPath.lineTo(pts[6], pts[7]);
        cellPath.close();
        canvas.drawPath(cellPath, fill);
        canvas.drawPath(cellPath, glowPaint);
        canvas.drawPath(cellPath, borderPaint);
    }

    private void drawArrow(Canvas canvas, float sx, float sy, float ex, float ey) {
        float[] pts = new float[]{sx, sy, ex, ey};
        boardMatrix.mapPoints(pts);
        float x1 = pts[0], y1 = pts[1], x2 = pts[2], y2 = pts[3];
        float dx = x2 - x1;
        float dy = y2 - y1;
        float len = (float) Math.hypot(dx, dy);
        if (len < 12f) return;

        float ux = dx / len;
        float uy = dy / len;
        float headLen = Math.min(28f, len * 0.34f);
        float headHalf = headLen * 0.55f;

        float shaftEndX = x2 - ux * (headLen * 0.65f);
        float shaftEndY = y2 - uy * (headLen * 0.65f);
        canvas.drawLine(x1, y1, shaftEndX, shaftEndY, arrowPaint);

        PointF p1 = new PointF(x2, y2);
        PointF p2 = new PointF(x2 - ux * headLen - uy * headHalf, y2 - uy * headLen + ux * headHalf);
        PointF p3 = new PointF(x2 - ux * headLen + uy * headHalf, y2 - uy * headLen - ux * headHalf);
        arrowHeadPath.reset();
        arrowHeadPath.moveTo(p1.x, p1.y);
        arrowHeadPath.lineTo(p2.x, p2.y);
        arrowHeadPath.lineTo(p3.x, p3.y);
        arrowHeadPath.close();
        canvas.drawPath(arrowHeadPath, arrowHeadPaint);
    }
}
