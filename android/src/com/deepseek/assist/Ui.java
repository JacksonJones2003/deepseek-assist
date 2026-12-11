package com.deepseek.assist;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.TextView;

/** Tiny programmatic-UI helpers (no support library, no XML layouts). */
public final class Ui {
    public static final int BRAND = 0xFF4D6BFE;
    public static final int INK = 0xFF17181C;
    public static final int MUTED = 0xFF6B7280;
    public static final int CHIP_BG = 0xFFF2F3F7;

    private Ui() {
    }

    public static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    public static GradientDrawable round(int color, int radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(color);
        d.setCornerRadius(radiusPx);
        return d;
    }

    public static GradientDrawable stroke(int fill, int strokeColor, int strokePx, int radiusPx) {
        GradientDrawable d = round(fill, radiusPx);
        d.setStroke(strokePx, strokeColor);
        return d;
    }

    public static TextView chip(Context c, String text, int textColor, int bgColor) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextSize(13);
        t.setTextColor(textColor);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setPadding(dp(c, 14), dp(c, 8), dp(c, 14), dp(c, 8));
        t.setBackground(round(bgColor, dp(c, 18)));
        t.setSingleLine(true);
        t.setClickable(true);
        t.setFocusable(true);
        return t;
    }

    public static ViewGroup.LayoutParams lp(int w, int h) {
        return new ViewGroup.LayoutParams(w, h);
    }

    public static int alpha(int color, float a) {
        int r = Color.red(color), g = Color.green(color), b = Color.blue(color);
        return Color.argb(Math.round(255 * a), r, g, b);
    }
}
