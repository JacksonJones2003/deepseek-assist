package com.deepseek.assist;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;

/**
 * Live voice waveform shown while the assistant listens (like Gemini's): three layered waves
 * whose height follows the microphone level, tapering to nothing at the edges. When the user is
 * quiet it settles to a thin, slowly moving line.
 */
final class VoiceWaveView extends View {
    private static final int[][] COLORS = {
            {0xFF4D6BFE, 0xFF8E6CFF, 0xFF4D6BFE},   // brand blue → violet
            {0xFF38C8F0, 0xFF4D6BFE, 0xFFB06CFF},   // cyan → blue → purple
            {0xFFB06CFF, 0xFF38C8F0, 0xFF8E6CFF},
    };
    private static final float[] FREQ = {1.35f, 2.1f, 2.9f};
    private static final float[] SPEED = {2.4f, -3.2f, 4.1f};
    private static final float[] AMP = {1.0f, 0.72f, 0.5f};
    private static final int[] ALPHA = {255, 190, 140};

    private final Paint[] line = new Paint[3];
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final float density;
    private float level;
    private float phase;
    private float visibility;
    private boolean active;
    private long lastFrame;
    private int shaderWidth = -1;

    VoiceWaveView(Context context) {
        super(context);
        density = context.getResources().getDisplayMetrics().density;
        for (int i = 0; i < line.length; i++) {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setStrokeWidth(density * (i == 0 ? 3f : i == 1 ? 2.2f : 1.6f));
            line[i] = p;
        }
        glow.setStyle(Paint.Style.STROKE);
        glow.setStrokeCap(Paint.Cap.ROUND);
        glow.setStrokeWidth(density * 9f);
        setWillNotDraw(false);
    }

    /** Show (and animate) while listening; fades out when switched off. */
    void setActive(boolean on) {
        if (active == on) return;
        active = on;
        if (on) setVisibility(VISIBLE);
        lastFrame = 0;
        postInvalidateOnAnimation();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        shaderWidth = -1;
    }

    private void buildShaders(int w) {
        for (int i = 0; i < line.length; i++) {
            int[] c = COLORS[i];
            line[i].setShader(new LinearGradient(0, 0, w, 0,
                    new int[]{c[0] & 0x00FFFFFF, c[0], c[1], c[2], c[2] & 0x00FFFFFF},
                    new float[]{0f, 0.18f, 0.5f, 0.82f, 1f}, Shader.TileMode.CLAMP));
        }
        glow.setShader(new LinearGradient(0, 0, w, 0,
                new int[]{0x004D6BFE, 0x554D6BFE, 0x558E6CFF, 0x004D6BFE},
                new float[]{0f, 0.3f, 0.7f, 1f}, Shader.TileMode.CLAMP));
        shaderWidth = w;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w == 0 || h == 0) return;
        if (shaderWidth != w) buildShaders(w);

        long now = SystemClock.uptimeMillis();
        float dt = lastFrame == 0 ? 0.016f : Math.min(0.05f, (now - lastFrame) / 1000f);
        lastFrame = now;

        // Rise quickly with the voice, fall back gently, so it reads as speech, not flicker.
        float target = active ? AudioLevel.get() : 0f;
        level += (target - level) * (target > level ? 0.42f : 0.12f);
        visibility += ((active ? 1f : 0f) - visibility) * 0.18f;
        phase += dt * (1.0f + 3.0f * level);

        float cy = h / 2f;
        float maxAmp = h * 0.44f;
        float amp = maxAmp * (0.06f + 0.94f * level);
        float step = Math.max(2f, 3f * density);

        for (int i = line.length - 1; i >= 0; i--) {
            path.reset();
            for (float x = 0; x <= w + 0.5f; x += step) {
                float t = x / w;
                float env = (float) Math.pow(Math.sin(Math.PI * t), 1.6);
                float y = cy + amp * AMP[i] * env
                        * (float) Math.sin(2 * Math.PI * FREQ[i] * t + phase * SPEED[i] + i * 1.3f);
                if (x == 0) path.moveTo(x, y);
                else path.lineTo(x, y);
            }
            if (i == 0) {
                glow.setAlpha((int) (255 * visibility * (0.35f + 0.65f * level)));
                canvas.drawPath(path, glow);
            }
            line[i].setAlpha((int) (ALPHA[i] * visibility));
            canvas.drawPath(path, line[i]);
        }

        if (active || visibility > 0.02f) {
            postInvalidateOnAnimation();
        } else {
            visibility = 0f;
            level = 0f;
            setVisibility(GONE);
        }
    }
}
