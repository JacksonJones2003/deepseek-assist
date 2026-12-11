package com.deepseek.assist;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;

/**
 * The sheet's round mic/send/stop button, drawn and animated in one place.
 *
 * Everything is time-based and runs off a single frame loop, so state changes never restart
 * an animation (the old button cancelled and restarted its pulse on every UI update, which is
 * what made it stutter). Listening shows rings rippling outward plus a glow that follows the
 * voice level; tapping gives an immediate squeeze-and-spring with a haptic tick.
 */
public class MicButton extends View {
    public enum Mode { IDLE, SEND, STARTING, LISTENING, THINKING, SPEAKING }

    private static final int BRAND = 0xFF4D6BFE;
    private static final int LISTEN = 0xFF3550E0;
    private static final int THINK = 0xFF8C9BF0;
    private static final int RING = 0xFF7C8CFF;
    private static final int RING_BRIGHT = 0xFF9FB0FF;

    private final float density;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final ArgbEvaluator argb = new ArgbEvaluator();
    private final Drawable micIcon;
    private final Drawable stopIcon;
    private final Drawable sendIcon;

    private Mode mode = Mode.IDLE;
    private long modeChangedAt;
    private int colorFrom = BRAND;
    private int colorTo = BRAND;
    private Drawable icon;
    private Drawable previousIcon;
    private float pressScale = 1f;
    private ValueAnimator pressAnimator;
    private float level;

    public MicButton(Context context) {
        super(context);
        density = getResources().getDisplayMetrics().density;
        micIcon = context.getDrawable(R.drawable.ic_mic).mutate();
        stopIcon = context.getDrawable(R.drawable.ic_stop).mutate();
        sendIcon = context.getDrawable(R.drawable.ic_send).mutate();
        icon = micIcon;
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeCap(Paint.Cap.ROUND);
        setClickable(true);
        setFocusable(true);
        setContentDescription("Speak");
    }

    public Mode mode() {
        return mode;
    }

    /** Idempotent: calling it with the current mode does nothing, so it never stutters. */
    public void setMode(Mode next) {
        if (next == mode) return;
        colorFrom = currentColor(SystemClock.uptimeMillis());
        colorTo = colorFor(next);
        Drawable nextIcon = iconFor(next);
        if (nextIcon != icon) {
            previousIcon = icon;
            icon = nextIcon;
        }
        mode = next;
        modeChangedAt = SystemClock.uptimeMillis();
        setContentDescription(next == Mode.SEND ? "Send"
                : next == Mode.LISTENING || next == Mode.STARTING || next == Mode.SPEAKING
                ? "Stop" : "Speak");
        postInvalidateOnAnimation();
    }

    private static int colorFor(Mode m) {
        switch (m) {
            case STARTING:
            case LISTENING: return LISTEN;
            case THINKING: return THINK;
            default: return BRAND;
        }
    }

    private Drawable iconFor(Mode m) {
        switch (m) {
            case SEND: return sendIcon;
            case STARTING:
            case LISTENING:
            case SPEAKING: return stopIcon;
            default: return micIcon;
        }
    }

    private int currentColor(long now) {
        float f = Math.min(1f, (now - modeChangedAt) / 220f);
        return (int) argb.evaluate(ease(f), colorFrom, colorTo);
    }

    private static float ease(float f) {
        return 1f - (1f - f) * (1f - f);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!isEnabled()) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                animatePress(0.86f, 90, new DecelerateInterpolator());
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                return true;
            case MotionEvent.ACTION_UP:
                animatePress(1f, 380, new OvershootInterpolator(3.2f));
                if (e.getX() >= 0 && e.getX() <= getWidth() && e.getY() >= 0 && e.getY() <= getHeight()) {
                    performClick();
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                animatePress(1f, 200, new DecelerateInterpolator());
                return true;
            default:
                return true;
        }
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    private void animatePress(float to, long ms, android.animation.TimeInterpolator interpolator) {
        if (pressAnimator != null) pressAnimator.cancel();
        pressAnimator = ValueAnimator.ofFloat(pressScale, to);
        pressAnimator.setDuration(ms);
        pressAnimator.setInterpolator(interpolator);
        pressAnimator.addUpdateListener(a -> {
            pressScale = (float) a.getAnimatedValue();
            invalidate();
        });
        pressAnimator.start();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        long now = SystemClock.uptimeMillis();
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f;
        float r = Math.min(getWidth(), getHeight()) / 2f;
        boolean animating = false;

        // Smooth the live mic level so the glow breathes instead of flickering.
        float target = (mode == Mode.LISTENING) ? AudioLevel.get() : 0f;
        level += (target - level) * 0.25f;

        if (mode == Mode.STARTING || mode == Mode.LISTENING) {
            // Rings rippling outward, three at a time.
            ring.setStrokeWidth(3.5f * density);
            for (int i = 0; i < 3; i++) {
                float phase = ((now % 1400L) / 1400f + i / 3f) % 1f;
                float rr = r * (1f + 1.05f * phase);
                ring.setColor(RING_BRIGHT);
                ring.setAlpha((int) (235 * (1f - phase)));
                canvas.drawCircle(cx, cy, rr, ring);
            }
            // Glow that grows with the voice.
            glow.setColor(RING_BRIGHT);
            glow.setAlpha(95);
            canvas.drawCircle(cx, cy, r * (1.08f + 0.5f * level), glow);
            animating = true;
        } else if (mode == Mode.THINKING) {
            ring.setStrokeWidth(3f * density);
            ring.setColor(RING);
            ring.setAlpha(230);
            float pad = 4f * density;
            RectF arc = new RectF(cx - r - pad, cy - r - pad, cx + r + pad, cy + r + pad);
            float start = (now % 1100L) / 1100f * 360f;
            canvas.drawArc(arc, start, 110f, false, ring);
            animating = true;
        } else if (mode == Mode.SPEAKING) {
            float breathe = 0.5f + 0.5f * (float) Math.sin(now / 420.0);
            glow.setColor(RING);
            glow.setAlpha((int) (40 + 50 * breathe));
            canvas.drawCircle(cx, cy, r * (1.06f + 0.10f * breathe), glow);
            animating = true;
        }

        float scale = pressScale * (mode == Mode.LISTENING ? 1f + 0.07f * level : 1f);
        fill.setColor(currentColor(now));
        canvas.drawCircle(cx, cy, r * scale, fill);

        // Cross-fade the icon when it changes.
        float f = Math.min(1f, (now - modeChangedAt) / 160f);
        int size = (int) (22 * density * scale);
        int left = (int) (cx - size / 2f);
        int top = (int) (cy - size / 2f);
        if (previousIcon != null && f < 1f) {
            previousIcon.setBounds(left, top, left + size, top + size);
            previousIcon.setAlpha((int) (255 * (1f - f)));
            previousIcon.draw(canvas);
        }
        icon.setBounds(left, top, left + size, top + size);
        icon.setAlpha((int) (255 * (previousIcon != null ? f : 1f)));
        icon.draw(canvas);
        if (f >= 1f) previousIcon = null;

        if (animating || f < 1f || now - modeChangedAt < 240) postInvalidateOnAnimation();
    }
}
