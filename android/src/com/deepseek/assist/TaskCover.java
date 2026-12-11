package com.deepseek.assist;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

/**
 * A full-screen overlay that hides another app (the clock) while the assistant operates it
 * through accessibility, then turns into a confirmation popup and fades away.
 *
 * It is neither focusable nor touchable: the clock underneath stays the "active window", so
 * accessibility actions keep working, and a stray tap can't land on our overlay.
 */
final class TaskCover {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static View view;
    private static ProgressBar spinner;
    private static TextView mark;
    private static TextView label;

    private TaskCover() {
    }

    static boolean available(Context c) {
        try {
            return Settings.canDrawOverlays(c);
        } catch (Throwable t) {
            return false;
        }
    }

    /** Covers the screen with a "working" card. Safe to call from any thread. */
    static void show(Context context, String message) {
        Context app = context.getApplicationContext();
        MAIN.post(() -> {
            try {
                if (view == null) add(app);
                spinner.setVisibility(View.VISIBLE);
                mark.setVisibility(View.GONE);
                label.setText(message);
                view.animate().cancel();
                view.setAlpha(1f);
            } catch (Throwable ignored) {
            }
        });
    }

    /** Swaps the card to a result (check mark or "!") and fades out after holdMs. */
    static void done(String message, boolean ok, long holdMs) {
        MAIN.post(() -> {
            if (view == null) return;
            spinner.setVisibility(View.GONE);
            mark.setVisibility(View.VISIBLE);
            mark.setText(ok ? "✓" : "!");
            mark.setBackground(Ui.round(ok ? Ui.BRAND : 0xFFD93025, dp(view.getContext(), 22)));
            label.setText(message);
            mark.setScaleX(0.6f);
            mark.setScaleY(0.6f);
            mark.animate().scaleX(1f).scaleY(1f).setDuration(220).start();
            MAIN.postDelayed(TaskCover::hide, holdMs);
        });
    }

    static void hide() {
        MAIN.post(() -> {
            View v = view;
            if (v == null) return;
            v.animate().alpha(0f).setDuration(220).withEndAction(() -> {
                try {
                    ((WindowManager) v.getContext().getSystemService(Context.WINDOW_SERVICE)).removeView(v);
                } catch (Throwable ignored) {
                }
                if (view == v) view = null;
            }).start();
        });
    }

    private static void add(Context c) {
        FrameLayout root = new FrameLayout(c);
        root.setBackgroundColor(0xF2101114);

        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(dp(c, 28), dp(c, 26), dp(c, 28), dp(c, 24));
        card.setBackground(Ui.round(0xFF1E1F24, dp(c, 26)));
        card.setElevation(dp(c, 12));

        spinner = new ProgressBar(c);
        spinner.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(Ui.BRAND));
        card.addView(spinner, new LinearLayout.LayoutParams(dp(c, 44), dp(c, 44)));

        mark = new TextView(c);
        mark.setTextColor(Color.WHITE);
        mark.setTextSize(22);
        mark.setTypeface(Typeface.DEFAULT_BOLD);
        mark.setGravity(Gravity.CENTER);
        mark.setVisibility(View.GONE);
        card.addView(mark, new LinearLayout.LayoutParams(dp(c, 44), dp(c, 44)));

        label = new TextView(c);
        label.setTextColor(0xFFE8EAF0);
        label.setTextSize(17);
        label.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        labelLp.topMargin = dp(c, 14);
        card.addView(label, labelLp);

        FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        root.addView(card, cardLp);

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        ((WindowManager) c.getSystemService(Context.WINDOW_SERVICE)).addView(root, lp);
        root.setAlpha(0f);
        root.animate().alpha(1f).setDuration(150).start();
        view = root;
    }

    private static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }
}
