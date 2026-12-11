package com.deepseek.assist;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

/**
 * A small status bubble at the top of the screen that says what the assistant is doing while
 * it works in another app or in the background ("Opening Clock…", "✓ Playing Billie Jean").
 * It floats over whatever app is in front, never takes touches, and updates in place.
 */
final class StatusToast {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final long WORKING_MAX_MS = 12000;
    private static final long DONE_MS = 2200;

    private static LinearLayout view;
    private static ProgressBar spinner;
    private static TextView mark;
    private static TextView label;
    private static final Runnable HIDE = StatusToast::hideNow;

    private StatusToast() {
    }

    /** Spinner + text; stays until replaced (or 12 s). */
    static void working(Context c, String text) {
        show(c, text, 0, WORKING_MAX_MS);
    }

    /** Check mark + text, then fades out. */
    static void done(Context c, String text) {
        show(c, text, 1, DONE_MS);
    }

    /** "!" + text, then fades out. */
    static void error(Context c, String text) {
        show(c, text, 2, DONE_MS + 800);
    }

    static void hide() {
        MAIN.post(StatusToast::hideNow);
    }

    private static void show(Context context, String text, int kind, long holdMs) {
        Context app = context.getApplicationContext();
        MAIN.post(() -> {
            try {
                if (!Settings.canDrawOverlays(app)) {
                    if (kind != 0) Toast.makeText(app, text, Toast.LENGTH_SHORT).show();
                    return;
                }
                boolean fresh = view == null;
                if (fresh) add(app);
                spinner.setVisibility(kind == 0 ? View.VISIBLE : View.GONE);
                mark.setVisibility(kind == 0 ? View.GONE : View.VISIBLE);
                mark.setText(kind == 2 ? "!" : "✓");
                mark.setBackground(Ui.round(kind == 2 ? 0xFFD93025 : Ui.BRAND, dp(app, 11)));
                label.setText(text);
                view.animate().cancel();
                if (fresh) {
                    view.setAlpha(0f);
                    view.setTranslationY(-dp(app, 24));
                }
                view.animate().alpha(1f).translationY(0).setDuration(180).start();
                MAIN.removeCallbacks(HIDE);
                MAIN.postDelayed(HIDE, holdMs);
            } catch (Throwable ignored) {
            }
        });
    }

    private static void hideNow() {
        View v = view;
        if (v == null) return;
        MAIN.removeCallbacks(HIDE);
        v.animate().alpha(0f).translationY(-dp(v.getContext(), 16)).setDuration(220).withEndAction(() -> {
            try {
                ((WindowManager) v.getContext().getSystemService(Context.WINDOW_SERVICE)).removeView(v);
            } catch (Throwable ignored) {
            }
            if (view == v) view = null;
        }).start();
    }

    private static void add(Context c) {
        LinearLayout pill = new LinearLayout(c);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(c, 12), dp(c, 9), dp(c, 16), dp(c, 9));
        pill.setBackground(Ui.stroke(0xF21E1F24, 0x554D6BFE, dp(c, 1), dp(c, 22)));
        pill.setElevation(dp(c, 8));

        spinner = new ProgressBar(c);
        spinner.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(Ui.BRAND));
        pill.addView(spinner, new LinearLayout.LayoutParams(dp(c, 22), dp(c, 22)));

        mark = new TextView(c);
        mark.setTextColor(Color.WHITE);
        mark.setTextSize(12);
        mark.setTypeface(Typeface.DEFAULT_BOLD);
        mark.setGravity(Gravity.CENTER);
        pill.addView(mark, new LinearLayout.LayoutParams(dp(c, 22), dp(c, 22)));

        label = new TextView(c);
        label.setTextColor(0xFFE8EAF0);
        label.setTextSize(14);
        label.setMaxLines(2);
        label.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        labelLp.leftMargin = dp(c, 10);
        pill.addView(label, labelLp);
        label.setMaxWidth(c.getResources().getDisplayMetrics().widthPixels - dp(c, 110));

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.y = dp(c, 44);
        ((WindowManager) c.getSystemService(Context.WINDOW_SERVICE)).addView(pill, lp);
        view = pill;
    }

    private static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }
}
