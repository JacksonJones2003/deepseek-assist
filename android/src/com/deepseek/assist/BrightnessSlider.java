package com.deepseek.assist;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.View;

/** Minimal gradient slider that matches the sheet's look. */
public class BrightnessSlider extends View {
    public interface Listener {
        void onProgress(int percent);
    }

    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumb = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;
    private final int trackColor;
    private int fillStart;
    private int fillEnd;
    private final int thumbColor;
    private int progress = 50;
    private Listener listener;

    public BrightnessSlider(Context context, boolean dark) {
        super(context);
        density = getResources().getDisplayMetrics().density;
        trackColor = dark ? 0xFF2A2F3A : 0xFFE7E9F0;
        fillStart = 0xFF4F6BFF;
        fillEnd = 0xFF9B5CFF;
        thumbColor = dark ? 0xFF14161C : 0xFFFFFFFF;
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(2f * density);
        ring.setColor(0xFF7C8CFF);
        halo.setColor(0x554F6BFF);
        setClickable(true);
    }

    public void setColors(int start, int end) {
        fillStart = start;
        fillEnd = end;
        invalidate();
    }

    public void setProgress(int percent) {
        progress = Math.max(0, Math.min(100, percent));
        invalidate();
    }

    public int getProgress() {
        return progress;
    }

    public void setListener(Listener value) {
        listener = value;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float cy = getHeight() / 2f;
        float start = 10f * density;
        float end = getWidth() - 10f * density;
        if (end <= start) return;
        float half = 2.5f * density;
        RectF bar = new RectF(start, cy - half, end, cy + half);

        track.setColor(trackColor);
        canvas.drawRoundRect(bar, half, half, track);

        float x = start + (end - start) * progress / 100f;
        fill.setShader(new LinearGradient(start, 0, end, 0, fillStart, fillEnd, Shader.TileMode.CLAMP));
        if (x > start) {
            canvas.drawRoundRect(new RectF(start, cy - half, x, cy + half), half, half, fill);
        }

        float r = 9f * density;
        halo.setAlpha(70);
        canvas.drawCircle(x, cy, r + 4f * density, halo);
        thumb.setColor(thumbColor);
        canvas.drawCircle(x, cy, r, thumb);
        canvas.drawCircle(x, cy, r, ring);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) return false;
        if (event.getAction() == MotionEvent.ACTION_DOWN
                || event.getAction() == MotionEvent.ACTION_MOVE) {
            float start = 10f * density;
            float end = getWidth() - 10f * density;
            float ratio = (event.getX() - start) / Math.max(1f, end - start);
            progress = Math.max(0, Math.min(100, Math.round(ratio * 100f)));
            invalidate();
            if (listener != null) listener.onProgress(progress);
            return true;
        }
        if (event.getAction() == MotionEvent.ACTION_UP) {
            performClick();
            return true;
        }
        return super.onTouchEvent(event);
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }
}
