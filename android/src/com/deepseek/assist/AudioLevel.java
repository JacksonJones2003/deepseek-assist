package com.deepseek.assist;

/** Latest microphone loudness, shared with the rim animation. */
public final class AudioLevel {
    private static volatile float level;

    private AudioLevel() {
    }

    public static void set(float value) {
        level = Math.max(0f, Math.min(1f, value));
    }

    public static float get() {
        return level;
    }
}
