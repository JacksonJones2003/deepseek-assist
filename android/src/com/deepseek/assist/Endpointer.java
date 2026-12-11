package com.deepseek.assist;

import java.util.Arrays;

/**
 * Decides when the user starts and stops talking, from the loudness (RMS) of short audio frames.
 *
 * The background noise is measured continuously, including while the user talks (the quietest
 * moments between words), so a TV, music or a fan raises the bar for "still talking" and the
 * end of speech is still noticed. The user's own loudness is tracked too: a sound much quieter
 * than their voice doesn't keep the microphone open. Pure Java so it can be tested off the phone.
 */
final class Endpointer {
    static final int NONE = 0;
    static final int ONSET = 1;
    static final int END = 2;
    static final int TIMEOUT = 3;

    // Absolute floors (RMS of 16-bit audio) so a silent room still needs real speech.
    private static final double ONSET_FLOOR = 170;
    private static final double HOLD_FLOOR = 110;
    private static final double ONSET_OVER_NOISE = 2.2;
    private static final double ONSET_OVER_NOISY = 1.65;
    private static final double HOLD_OVER_NOISE = 1.5;
    /** Below this fraction of the user's own speaking level, a sound isn't them talking. */
    private static final double HOLD_OF_PEAK = 0.3;
    private static final double HOLD_OF_PEAK_LOUD_ROOM = 0.42;
    private static final int ONSET_RUN_MS = 120;
    /** Quiet needed after a full sentence, and after only a word or two (people pause to think). */
    private static final int END_MS_LONG = 1000;
    private static final int END_MS_SHORT = 1350;
    private static final int END_MS_VOICE = 800;
    private static final int SHORT_SPEECH_MS = 1000;
    private static final int MAX_UTTERANCE_MS = 15000;
    private static final int NOISE_WINDOW = 64;

    private final int onsetTimeoutMs;
    private double floor = -1;
    private double peak;
    private boolean active;
    private int loudRunMs;
    private int sinceStartMs;
    private int roomMs;
    private int sinceOnsetMs;
    private int sinceVoiceMs;
    private int voicedMs;
    private final double[] window = new double[NOISE_WINDOW];
    private int windowCount;
    private int windowPos;
    private double lastLevel;
    /** Recent levels before they started talking (~1.5 s): a TV's loud moments show up here. */
    private final double[] before = new double[30];
    private int beforeCount;
    private int beforePos;
    /** The background's loud moments, fixed when they start talking. */
    private double backgroundPeak;
    private double maxSeen;
    private boolean voiceAware;
    private int voiceRunMs;
    private boolean onsetByVoice;

    Endpointer(int onsetTimeoutMs) {
        this(onsetTimeoutMs, null);
    }

    /**
     * @param ambient recent room levels heard just before (e.g. by the wake-word listener), so a
     *                TV that's already playing is known from the first frame. May be null.
     */
    Endpointer(int onsetTimeoutMs, double[] ambient) {
        this.onsetTimeoutMs = onsetTimeoutMs;
        if (ambient != null && ambient.length >= 10) {
            for (double a : ambient) rememberBefore(a);
            double[] sorted = Arrays.copyOf(ambient, ambient.length);
            Arrays.sort(sorted);
            floor = sorted[(int) (sorted.length * 0.2)];
        }
    }

    /** The room changed (e.g. the TV was just paused): measure it afresh, unless they're talking. */
    void resetBackground() {
        if (active) return;
        floor = -1;
        beforeCount = 0;
        beforePos = 0;
        loudRunMs = 0;
        roomMs = 0;
    }

    /** Already mid-sentence (speech carried over from the wake word). */
    void startActive(double assumedFloor, double speechLevel) {
        active = true;
        floor = assumedFloor;
        peak = speechLevel;
        voicedMs = 600;
    }

    boolean active() {
        return active;
    }

    /**
     * True if it started because voice match recognised them (which takes ~1.2 s of their speech),
     * rather than because they were louder than the room. Decides how much earlier audio to keep.
     */
    boolean onsetByVoice() {
        return onsetByVoice;
    }

    int voicedMs() {
        return voicedMs;
    }

    double floor() {
        return floor;
    }

    double holdThreshold() {
        double noise = Math.min(noiseEstimate(), peak * 0.6);
        // In a loud room (TV gaps well above a quiet room), only sound near their own loudness
        // counts as them; their loud syllables come every few hundred ms, so that's enough.
        boolean loudRoom = noiseEstimate() > 200 || backgroundPeak > 600;
        double ofPeak = loudRoom ? HOLD_OF_PEAK_LOUD_ROOM : HOLD_OF_PEAK;
        double hold = Math.max(Math.max(HOLD_FLOOR, noise * HOLD_OVER_NOISE), peak * ofPeak);
        // The TV's loud moments aren't them still talking (as long as they're louder than it).
        return Math.max(hold, Math.min(backgroundPeak * 1.3, peak * 0.6));
    }

    /** One line for the log: why it did or didn't hear them. */
    String describe() {
        return "floor=" + (int) floor + " bgPeak=" + (int) (active ? backgroundPeak : beforePeak())
                + " onsetAt=" + (int) onsetThreshold() + " hold=" + (int) holdThreshold()
                + " peak=" + (int) peak + " maxSeen=" + (int) maxSeen + " voiced=" + voicedMs + "ms";
    }

    /** 90th percentile of the recent background: the loud moments of a TV or music. */
    private double beforePeak() {
        if (beforeCount < 6) return 0;
        double[] copy = Arrays.copyOf(before, beforeCount);
        Arrays.sort(copy);
        return copy[(int) (beforeCount * 0.9)];
    }

    private void rememberBefore(double level) {
        before[beforePos] = level;
        beforePos = (beforePos + 1) % before.length;
        if (beforeCount < before.length) beforeCount++;
    }

    /** The level a sound must pass to count as them starting to talk. */
    double onsetThreshold() {
        // In a noisy room (TV, music) a voice stands out less, so ask for a smaller margin...
        double over = floor > 150 ? ONSET_OVER_NOISY : ONSET_OVER_NOISE;
        // ...but it must beat the background's loud moments (a TV's dialogue), not just its gaps.
        return Math.max(Math.max(floor * over, ONSET_FLOOR), beforePeak() * 1.15);
    }

    /** Feeds one frame; returns ONSET, END, TIMEOUT or NONE. */
    int feed(double level, int frameMs) {
        return feed(level, frameMs, null);
    }

    /**
     * @param user voice match for this frame: TRUE = it's them talking, FALSE = clearly someone
     *             else (a video, a TV), null = unknown (then loudness alone decides, as before)
     */
    int feed(double level, int frameMs, Boolean user) {
        // A voice check judges the last 1.2 s of talking, so right after they start it can still
        // be judging the video. Sound far louder than the background is them, whatever it says.
        if (Boolean.FALSE.equals(user)) {
            double bg = active ? backgroundPeak : beforePeak();
            double clearlyLouder = bg > 0 ? bg * 2.0 : Math.max((floor < 0 ? 100 : floor) * 4, 400);
            if (level > clearlyLouder) user = null;
        }
        lastLevel = level;
        sinceStartMs += frameMs;
        roomMs += frameMs;
        maxSeen = Math.max(maxSeen, level);
        if (floor < 0) floor = Math.min(level, 400); // first frame: a quick guess at the room
        if (!active) {
            // Their recognised voice can start it even when it's no louder than the background.
            boolean loudEnough = level > onsetThreshold();
            boolean loud = loudEnough
                    || (Boolean.TRUE.equals(user) && level > Math.max(floor * 1.2, HOLD_FLOOR));
            if (loud && !loudEnough) voiceRunMs += frameMs;
            if (Boolean.FALSE.equals(user)) loud = false; // someone else talking never starts it
            if (loud) {
                loudRunMs += frameMs;
                if (loudRunMs >= ONSET_RUN_MS) {
                    active = true;
                    onsetByVoice = voiceRunMs > 0;
                    peak = level;
                    backgroundPeak = beforePeak();
                    sinceVoiceMs = 0;
                    voicedMs = loudRunMs;
                    remember(floor);
                    return ONSET;
                }
            } else {
                loudRunMs = 0;
                voiceRunMs = 0;
                // Adapt fast at first (the room is unknown), then settle.
                double rate = roomMs < 600 ? 0.3 : 0.08;
                floor = floor * (1 - rate) + level * rate;
                rememberBefore(level);
            }
            if (sinceStartMs > onsetTimeoutMs) return TIMEOUT;
            return NONE;
        }

        sinceOnsetMs += frameMs;
        remember(level);
        boolean voiced = Boolean.FALSE.equals(user) ? false // someone else: doesn't keep it open
                : Boolean.TRUE.equals(user) ? level > HOLD_FLOOR // them, even if soft
                : level > holdThreshold();
        if (voiced) {
            // Their speaking level: follows them while they talk, never sinks to the background.
            if (!Boolean.FALSE.equals(user)) peak = Math.max(peak * Math.pow(0.99, frameMs / 50.0), level);
            sinceVoiceMs = 0;
            voicedMs += frameMs;
        } else {
            sinceVoiceMs += frameMs;
        }
        if (user != null) voiceAware = true;
        // With voice match the speech detector tells real silence from a pause, so end sooner.
        int endMs = voicedMs < SHORT_SPEECH_MS ? END_MS_SHORT : (voiceAware ? END_MS_VOICE : END_MS_LONG);
        if (sinceVoiceMs >= endMs) return END;
        if (sinceOnsetMs >= MAX_UTTERANCE_MS) return END;
        return NONE;
    }

    /**
     * 0..1 for animations: how far the current sound is above the room's noise, so silence (or a
     * TV in the background) sits near zero and the user's voice moves it.
     */
    float displayLevel() {
        double base = Math.max(floor < 0 ? 0 : floor, active ? noiseEstimate() : 0) * 1.15;
        // A TV's dialogue isn't them talking: only sound above its loud moments moves the wave.
        base = Math.max(base, (active ? backgroundPeak : beforePeak()) * 0.9);
        double range = Math.max(500, (active ? peak : 900) - base);
        double v = (lastLevel - base) / range;
        if (v <= 0) return 0f;
        return (float) Math.min(1.0, Math.sqrt(v));
    }

    /** The quiet end of the last ~3 s: the gaps between words, i.e. the background noise. */
    private double noiseEstimate() {
        if (windowCount == 0) return Math.max(0, floor);
        double[] copy = Arrays.copyOf(window, windowCount);
        Arrays.sort(copy);
        double low = copy[(int) (windowCount * 0.2)];
        // Never below what was measured before they started talking.
        return Math.max(low, Math.max(0, floor));
    }

    private void remember(double level) {
        window[windowPos] = level;
        windowPos = (windowPos + 1) % NOISE_WINDOW;
        if (windowCount < NOISE_WINDOW) windowCount++;
    }
}
