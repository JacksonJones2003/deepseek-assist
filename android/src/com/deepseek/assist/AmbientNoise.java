package com.deepseek.assist;

import android.os.SystemClock;

/**
 * The room's recent loudness (50 ms RMS levels), recorded by the always-on "Gladys" listener, so
 * the main recognizer already knows about a playing TV when the user starts a request.
 */
final class AmbientNoise {
    private static final int SIZE = 40;          // 2 s of 50 ms levels
    private static final long FRESH_MS = 1500;   // older than this: the room may have changed

    private static final double[] levels = new double[SIZE];
    private static int count;
    private static int pos;
    private static long lastAt;

    private AmbientNoise() {
    }

    static synchronized void add(double level) {
        long now = SystemClock.uptimeMillis();
        if (now - lastAt > FRESH_MS) {
            count = 0; // a gap: start over rather than mix in an old room
            pos = 0;
        }
        levels[pos] = level;
        pos = (pos + 1) % SIZE;
        if (count < SIZE) count++;
        lastAt = now;
    }

    /** The last up-to-2 s of levels, oldest first, or null if nothing recent was heard. */
    static synchronized double[] recent() {
        if (count < 10 || SystemClock.uptimeMillis() - lastAt > FRESH_MS) return null;
        double[] out = new double[count];
        int start = (pos - count + SIZE) % SIZE;
        for (int i = 0; i < count; i++) out[i] = levels[(start + i) % SIZE];
        return out;
    }

    /** Forget the room (e.g. the TV was just paused). */
    static synchronized void clear() {
        count = 0;
        pos = 0;
    }
}
