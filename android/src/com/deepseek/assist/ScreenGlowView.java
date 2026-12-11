package com.deepseek.assist;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.os.Build;
import android.view.View;
import android.view.RoundedCorner;
import android.view.WindowInsets;
import android.view.animation.LinearInterpolator;

/** Blue/purple light running around the screen edge in circle mode. */
public class ScreenGlowView extends View {
    private static final int[] COLORS = {
            0xFF4D6BFE, 0xFF8B5CF6, 0xFFA78BFA, 0xFF4D6BFE};
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;
    private float angle;
    private ValueAnimator animator;

    public ScreenGlowView(Context context) {
        super(context);
        density = context.getResources().getDisplayMetrics().density;
        setClickable(false);
        setFocusable(false);
        glow.setStyle(Paint.Style.STROKE);
        line.setStyle(Paint.Style.STROKE);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (animator != null) return;
        animator = ValueAnimator.ofFloat(0f, 360f);
        animator.setDuration(4200);
        animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(a -> {
            angle = (float) a.getAnimatedValue();
            invalidate();
        });
        animator.start();
    }

    @Override
    protected void onDetachedFromWindow() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
        super.onDetachedFromWindow();
    }

    private Path screenPath(int w, int h) {
        float inset = 3f * density;
        Path path = new Path();
        if (Build.VERSION.SDK_INT >= 31) {
            WindowInsets insets = getRootWindowInsets();
            if (insets != null) {
                RoundedCorner tl = insets.getRoundedCorner(
                        RoundedCorner.POSITION_TOP_LEFT);
                RoundedCorner tr = insets.getRoundedCorner(
                        RoundedCorner.POSITION_TOP_RIGHT);
                RoundedCorner br = insets.getRoundedCorner(
                        RoundedCorner.POSITION_BOTTOM_RIGHT);
                RoundedCorner bl = insets.getRoundedCorner(
                        RoundedCorner.POSITION_BOTTOM_LEFT);
                if (tl != null && tr != null && br != null && bl != null) {
                    float tlR = Math.max(2f, tl.getRadius() - inset);
                    float trR = Math.max(2f, tr.getRadius() - inset);
                    float brR = Math.max(2f, br.getRadius() - inset);
                    float blR = Math.max(2f, bl.getRadius() - inset);
                    path.moveTo(tl.getCenter().x, inset);
                    path.lineTo(tr.getCenter().x, inset);
                    path.arcTo(corner(tr, trR), -90, 90, false);
                    path.lineTo(w - inset, br.getCenter().y);
                    path.arcTo(corner(br, brR), 0, 90, false);
                    path.lineTo(bl.getCenter().x, h - inset);
                    path.arcTo(corner(bl, blR), 90, 90, false);
                    path.lineTo(inset, tl.getCenter().y);
                    path.arcTo(corner(tl, tlR), 180, 90, false);
                    path.close();
                    return path;
                }
            }
        }
        path.addRoundRect(new RectF(inset, inset, w - inset, h - inset),
                28f * density, 28f * density, Path.Direction.CW);
        return path;
    }

    private RectF corner(RoundedCorner corner, float radius) {
        float cx = corner.getCenter().x;
        float cy = corner.getCenter().y;
        return new RectF(cx - radius, cy - radius, cx + radius, cy + radius);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w == 0 || h == 0) return;
        Path path = screenPath(w, h);

        SweepGradient gradient = new SweepGradient(w / 2f, h / 2f, COLORS, null);
        Matrix matrix = new Matrix();
        matrix.setRotate(angle, w / 2f, h / 2f);
        gradient.setLocalMatrix(matrix);

        glow.setShader(gradient);
        glow.setStrokeWidth(22f * density);
        glow.setAlpha(70);
        glow.setMaskFilter(null);
        canvas.drawPath(path, glow);

        line.setShader(gradient);
        line.setStrokeWidth(3f * density);
        line.setAlpha(235);
        line.setMaskFilter(null);
        canvas.drawPath(path, line);
    }
}
