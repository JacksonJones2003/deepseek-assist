package com.deepseek.assist;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.SweepGradient;
import android.graphics.drawable.Drawable;
import android.view.animation.LinearInterpolator;

/** White sheet fill with a flowing colored light along its rim. */
public class RimBackground extends Drawable {
    public enum Mode { IDLE, LISTENING, THINKING, SPEAKING, MUTED }

    private static final int[] IDLE = {
            0xFF4D6BFE, 0xFF8B5CF6, 0xFF4D6BFE};
    private static final int[] LISTENING = {
            0xFF3B82F6, 0xFF8B5CF6, 0xFF60A5FA, 0xFF3B82F6};
    private static final int[] THINKING = {
            0xFF6366F1, 0xFF8B5CF6, 0xFFA78BFA, 0xFF6366F1};
    private static final int[] SPEAKING = {
            0xFF60A5FA, 0xFFA78BFA, 0xFF818CF8, 0xFF60A5FA};
    private static final int[] MUTED = {
            0xFF7C8496, 0xFF9AA1AC, 0xFF7C8496};
    private static final int IDLE_TINT = 0xFFFFFFFF;
    private static final int LISTENING_TINT = 0xFFEEF2FF;
    private static final int THINKING_TINT = 0xFFF3EEFF;
    private static final int SPEAKING_TINT = 0xFFF1F0FF;
    private static final int MUTED_TINT = 0xFFF4F5F7;
    private static final int IDLE_TINT_DARK = 0xFF14161C;
    private static final int LISTENING_TINT_DARK = 0xFF131A2E;
    private static final int THINKING_TINT_DARK = 0xFF1A1530;
    private static final int SPEAKING_TINT_DARK = 0xFF171430;
    private static final int MUTED_TINT_DARK = 0xFF1A1D23;
    private boolean dark;
    private volatile Mode mode = Mode.IDLE;
    private float smoothed;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float radius;
    private final float density;
    private ValueAnimator animator;
    private float angle;

    public RimBackground(Context context, float radius) {
        this.radius = radius;
        this.density = context.getResources().getDisplayMetrics().density;
        fill.setColor(Color.WHITE);
        fill.setStyle(Paint.Style.FILL);
        glow.setStyle(Paint.Style.STROKE);
        line.setStyle(Paint.Style.STROKE);
        glow.setMaskFilter(new BlurMaskFilter(9 * density, BlurMaskFilter.Blur.NORMAL));
    }

    public void setMode(Mode value) {
        mode = value;
    }

    public void setDark(boolean value) {
        dark = value;
    }

    public void start() {
        if (animator != null && animator.isRunning()) return;
        animator = ValueAnimator.ofFloat(0f, 360f);
        animator.setDuration(3200);
        animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(a -> {
            angle = (float) a.getAnimatedValue();
            invalidateSelf();
        });
        animator.start();
    }

    public void stop() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
    }

    @Override
    public void draw(Canvas canvas) {
        Rect b = getBounds();
        if (b.isEmpty()) return;
        RectF r = new RectF(b);
        float inset = 2.2f * density;
        r.inset(inset, inset);
        Path clip = new Path();
        clip.addRoundRect(new RectF(b), radius, radius, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(clip);
        int tint;
        if (dark) {
            switch (mode) {
                case LISTENING: tint = LISTENING_TINT_DARK; break;
                case THINKING: tint = THINKING_TINT_DARK; break;
                case SPEAKING: tint = SPEAKING_TINT_DARK; break;
                case MUTED: tint = MUTED_TINT_DARK; break;
                default: tint = IDLE_TINT_DARK; break;
            }
        } else {
            switch (mode) {
                case LISTENING: tint = LISTENING_TINT; break;
                case THINKING: tint = THINKING_TINT; break;
                case SPEAKING: tint = SPEAKING_TINT; break;
                case MUTED: tint = MUTED_TINT; break;
                default: tint = IDLE_TINT; break;
            }
        }
        fill.setColor(tint);
        canvas.drawRoundRect(r, radius, radius, fill);

        float cx = r.centerX();
        float cy = r.centerY();
        float time = System.currentTimeMillis() / 1000f;
        if (mode == Mode.THINKING) {
            drawThinking(canvas, r, cx, cy, time);
            canvas.restore();
            return;
        }
        int[] palette;
        float level;
        switch (mode) {
            case LISTENING:
                palette = LISTENING;
                level = AudioLevel.get();
                break;
            case THINKING:
                palette = THINKING;
                level = 0.55f + 0.45f * (float) Math.sin(time * 4.5f);
                break;
            case SPEAKING:
                palette = SPEAKING;
                level = 0.45f + 0.30f * (float) Math.sin(time * 6.0f);
                break;
            case MUTED:
                palette = MUTED;
                level = 0.18f;
                break;
            default:
                palette = IDLE;
                level = 0.30f + 0.12f * (float) Math.sin(time * 1.5f);
                break;
        }
        level = Math.max(0f, Math.min(1f, level));
        smoothed += (level - smoothed) * 0.35f;
        float shaped = 0.15f + 0.85f * smoothed;
        float rotate = mode == Mode.THINKING ? angle * 1.8f : angle;
        SweepGradient gradient = new SweepGradient(cx, cy, palette, null);
        Matrix matrix = new Matrix();
        matrix.setRotate(rotate, cx, cy);
        gradient.setLocalMatrix(matrix);

        glow.setShader(gradient);
        glow.setStrokeWidth((10 + 30 * shaped) * density);
        glow.setAlpha((int) (90 + 160 * shaped));
        canvas.drawRoundRect(r, radius, radius, glow);

        line.setShader(gradient);
        line.setStrokeWidth((2f + 2.6f * shaped) * density);
        line.setAlpha((int) (160 + 95 * shaped));
        canvas.drawRoundRect(r, radius, radius, line);

        float pulseInset = (4 + 12 * shaped) * density;
        RectF pulse = new RectF(r);
        pulse.inset(pulseInset, pulseInset);
        glow.setStrokeWidth(1.6f * density);
        glow.setAlpha((int) (110 * shaped));
        canvas.drawRoundRect(pulse, Math.max(2f, radius - pulseInset), Math.max(2f, radius - pulseInset), glow);
        canvas.restore();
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

    private void drawThinking(Canvas canvas, RectF r, float cx, float cy, float time) {
        float pulse = 0.5f + 0.5f * (float) Math.sin(time * 5.5f);
        float cometAngle = (angle * 2.6f) % 360f;

        glow.setShader(null);
        glow.setStyle(Paint.Style.STROKE);
        glow.setStrokeWidth(2 * density);
        glow.setColor(0xFFA855F7);
        glow.setAlpha((int) (45 + 35 * pulse));
        glow.setMaskFilter(null);
        canvas.drawRoundRect(r, radius, radius, glow);

        SweepGradient comet = new SweepGradient(cx, cy,
                new int[]{0xFFFFFFFF, 0xFFA78BFA, 0xFF6366F1, 0x006366F1},
                new float[]{0f, 0.10f, 0.24f, 0.46f});
        Matrix matrix = new Matrix();
        matrix.setRotate(cometAngle, cx, cy);
        comet.setLocalMatrix(matrix);

        glow.setShader(comet);
        glow.setStrokeWidth((12 + 8 * pulse) * density);
        glow.setAlpha((int) (150 + 90 * pulse));
        canvas.drawRoundRect(r, radius, radius, glow);

        line.setShader(comet);
        line.setStrokeWidth(3f * density);
        line.setAlpha(255);
        canvas.drawRoundRect(r, radius, radius, line);
    }

}
