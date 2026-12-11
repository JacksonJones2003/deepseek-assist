package com.deepseek.assist;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/** Original aurora-and-orb intro inspired by assistant flyouts (no vendor assets). */
public class FlyoutView extends View {
    private static final int[] COLORS = {
            0xFF3D7BFF, 0xFF8B5CFF, 0xFF2FD3FF, 0xFFFF5CA8, 0xFF57E0C0};
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float progress;
    private Runnable done;

    public FlyoutView(Context context) {
        super(context);
        setLayerType(LAYER_TYPE_SOFTWARE, null);
    }

    public void start(Runnable onDone) {
        done = onDone;
        ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(1500);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(a -> {
            progress = (float) a.getAnimatedValue();
            invalidate();
        });
        animator.addListener(new AnimatorListenerAdapter() {
            private boolean cancelled;

            @Override
            public void onAnimationEnd(Animator animation) {
                if (cancelled) return;
                animate().alpha(0f).setDuration(260).withEndAction(() -> {
                    if (done != null) done.run();
                }).start();
            }

            @Override
            public void onAnimationCancel(Animator animation) {
                cancelled = true;
            }
        });
        animator.start();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w == 0 || h == 0) return;
        float reveal = Math.min(1f, progress * 2.4f);

        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.BLACK);
        paint.setAlpha((int) (238 * reveal));
        canvas.drawRect(0, 0, w, h, paint);

        for (int i = 0; i < COLORS.length; i++) {
            float phase = progress * 6.283f + i * 1.15f;
            float y = h * (0.34f + 0.07f * i) + (float) Math.sin(phase) * h * 0.09f;
            Path path = new Path();
            path.moveTo(-w * 0.25f, y);
            path.cubicTo(w * 0.15f, y - h * 0.20f, w * 0.55f, y + h * 0.22f, w * 1.25f, y - h * 0.04f);
            paint.setShader(new LinearGradient(0, 0, w, 0,
                    new int[]{0x00FFFFFF, COLORS[i], 0x00FFFFFF},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(h * (0.09f + 0.015f * i));
            paint.setAlpha((int) (80 * reveal));
            paint.setMaskFilter(new BlurMaskFilter(70, BlurMaskFilter.Blur.NORMAL));
            canvas.drawPath(path, paint);
        }
        paint.setMaskFilter(null);

        float cx = w / 2f;
        float cy = h * 0.60f;
        float radius = Math.min(w, h) * (0.10f + 0.05f * progress);
        paint.setShader(new RadialGradient(cx, cy, radius * 3.4f,
                new int[]{0xFFFFFFFF, COLORS[0], COLORS[1], 0x00000000},
                new float[]{0f, 0.16f, 0.42f, 1f}, Shader.TileMode.CLAMP));
        paint.setStyle(Paint.Style.FILL);
        paint.setAlpha((int) (255 * reveal));
        canvas.drawCircle(cx, cy, radius * 3.4f, paint);

        paint.setShader(null);
        for (int i = 0; i < 44; i++) {
            double angle = i * 2.399 + progress * 4.2;
            float dist = Math.min(w, h) * (0.13f + 0.11f * (i % 7) / 7f) * (1f + 0.18f * progress);
            float x = cx + (float) Math.cos(angle) * dist;
            float yy = cy + (float) Math.sin(angle) * dist * 0.68f;
            paint.setColor(COLORS[i % COLORS.length]);
            paint.setAlpha((int) (130 * reveal * (0.35f + 0.65f * (i % 5) / 5f)));
            canvas.drawCircle(x, yy, w * 0.0055f, paint);
        }
        paint.setAlpha(255);
    }
}
