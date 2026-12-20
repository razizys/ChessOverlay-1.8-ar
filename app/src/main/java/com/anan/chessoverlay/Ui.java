package com.anan.chessoverlay;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

public final class Ui {
    public static final int BG_DARK = Color.parseColor("#0F1419");
    public static final int BG_CARD = Color.parseColor("#18212A");
    public static final int BG_PANEL = Color.parseColor("#EE141B22");
    public static final int BORDER = Color.parseColor("#2E3B47");
    public static final int TEXT_PRIMARY = Color.parseColor("#F0F4F8");
    public static final int TEXT_MUTED = Color.parseColor("#9FB0C0");
    public static final int ACCENT_PINK = Color.parseColor("#FF2E88");
    public static final int ACCENT_GREEN = Color.parseColor("#769656");
    public static final int ACCENT_BLUE = Color.parseColor("#3B82F6");
    public static final int ACCENT_RED = Color.parseColor("#D94854");

    private Ui() {}

    public static int dp(Context ctx, float value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, ctx.getResources().getDisplayMetrics()));
    }

    public static GradientDrawable roundRect(int fillColor, int radiusPx, int strokeColor, int strokePx) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(fillColor);
        d.setCornerRadius(radiusPx);
        if (strokePx > 0) {
            d.setStroke(strokePx, strokeColor);
        }
        return d;
    }

    public static Button makeButton(Context ctx, String label, int bgColor, int textColor, float textSp) {
        Button b = new Button(ctx);
        b.setAllCaps(false);
        b.setText(label);
        b.setTextColor(textColor);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setMinimumHeight(0);
        b.setMinHeight(0);
        b.setMinimumWidth(0);
        b.setMinWidth(0);
        int ph = dp(ctx, 10);
        int pv = dp(ctx, 6);
        b.setPadding(ph, pv, ph, pv);
        b.setBackground(roundRect(bgColor, dp(ctx, 8), BORDER, dp(ctx, 1)));
        b.setGravity(Gravity.CENTER);
        return b;
    }

    public static TextView makeText(Context ctx, String text, int color, float sp, boolean bold) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(color);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        if (bold) {
            tv.setTypeface(Typeface.DEFAULT_BOLD);
        }
        return tv;
    }

    public static LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(w, h);
    }
}
