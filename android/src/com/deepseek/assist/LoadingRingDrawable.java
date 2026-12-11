package com.deepseek.assist;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.SweepGradient;
import android.graphics.drawable.Drawable;
import android.view.animation.LinearInterpolator;

/** Rotating blue/purple ring drawn around the input bar while the model is working. */
public class LoadingRingDrawable extends Drawable {
    private static final int[] COLORS = {
            0x004D6BFE, 0xFF4D6BFE, 0xFF8B5CF6, 0xFFA78BFA, 0x004D6BFE};

    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;
    private final float radius;
    private float angle;
    private ValueAnimator animator;
    private boolean active;

    public LoadingRingDrawable(float radiusPx) {
        density = 1f;
        radius = radiusPx;
        glow.setStyle(Paint.Style.STROKE);
        line.setStyle(Paint.Style.STROKE);
    }

    public void setActive(boolean value) {
        if (active == value) return;
        active = value;
        if (active) start(); else stop();
        invalidateSelf();
    }

    private void start() {
        if (animator != null) return;
        animator = ValueAnimator.ofFloat(0f, 360f);
        animator.setDuration(1400);
        animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(a -> {
            angle = (float) a.getAnimatedValue();
            invalidateSelf();
        });
        animator.start();
    }

    private void stop() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
    }

    @Override
    public void draw(Canvas canvas) {
        if (!active) return;
        RectF bounds = new RectF(getBounds());
        if (bounds.width() <= 0 || bounds.height() <= 0) return;
        float inset = 2.5f * getBounds().width() / 400f;
        bounds.inset(inset, inset);
        float cx = getBounds().centerX();
        float cy = getBounds().centerY();
        SweepGradient gradient = new SweepGradient(cx, cy, COLORS, null);
        Matrix matrix = new Matrix();
        matrix.setRotate(angle, cx, cy);
        gradient.setLocalMatrix(matrix);

        glow.setShader(gradient);
        glow.setStrokeWidth(10f);
        glow.setAlpha(90);
        canvas.drawRoundRect(bounds, radius - inset, radius - inset, glow);

        line.setShader(gradient);
        line.setStrokeWidth(2.8f);
        line.setAlpha(255);
        canvas.drawRoundRect(bounds, radius - inset, radius - inset, line);
    }

    @Override
    public void setAlpha(int alpha) {
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
