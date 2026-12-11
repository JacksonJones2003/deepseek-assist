package com.deepseek.assist;

import android.content.Context;
import android.util.Log;

import com.k2fsa.sherpa.onnx.Vad;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Per-listening-session voice match. For each 50 ms frame it says whether the talking heard
 * right now is the user (TRUE), clearly someone else (FALSE), or unknown (null: not talking, not
 * checked yet, or not sure). The Endpointer uses it only to ignore other voices; it never removes
 * audio. Voice checks run on a background thread so capture is never held up.
 */
final class VoiceSignal {
    private static final String TAG = "VoiceSignal";
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "voice-signal");
        t.setDaemon(true);
        return t;
    });
    private static final int LOOKBACK = 60;     // frames searched for speech (3 s)
    private static final int CHECK_EVERY = 3;   // frames (150 ms)
    private static final int STALE = 8;         // a verdict only covers the next 400 ms

    private final Context ctx;
    private final float[] print;
    private final double threshold;
    private final Vad vad;
    private final ArrayDeque<byte[]> recent = new ArrayDeque<>();
    private final ArrayDeque<Boolean> recentSpeech = new ArrayDeque<>();
    private float[] vadCarry = new float[0];
    private int frame;
    private volatile boolean busy;
    private volatile double lastSim = Double.NaN;
    private volatile int lastCheckFrame = -1000;
    private volatile int notYouStreak;
    private int checks;
    private int youChecks;
    private int notYouChecks;

    /** Null when voice match is off, untrained or its models are missing. */
    static VoiceSignal forSession(Context c, Prefs prefs) {
        if (!prefs.voiceMatchOn() || !VoiceMatch.available(c)) return null;
        float[] print = VoiceMatch.voiceprint(prefs);
        if (print == null) return null;
        try {
            return new VoiceSignal(c, print, prefs.voiceMatchThreshold());
        } catch (Throwable t) {
            Log.w(TAG, "voice match unavailable", t);
            return null;
        }
    }

    private VoiceSignal(Context c, float[] print, double threshold) {
        this.ctx = c.getApplicationContext();
        this.print = print;
        this.threshold = threshold;
        this.vad = VoiceMatch.newVad(ctx);
    }

    /**
     * Feeds one 50 ms frame (1600 bytes); returns TRUE (them talking), FALSE (not them: someone
     * else's voice, or no speech at all) or null (talking, but not judged yet).
     */
    Boolean feed(byte[] buf, int n) {
        byte[] f = Arrays.copyOf(buf, n);
        boolean speech = isSpeech(f);
        recent.addLast(f);
        recentSpeech.addLast(speech);
        if (recent.size() > LOOKBACK) {
            recent.removeFirst();
            recentSpeech.removeFirst();
        }
        frame++;
        if (frame % CHECK_EVERY == 0 && !busy) maybeCheck();
        // Not speech at all (music, clatter, a fan): whatever it is, it isn't them talking.
        if (!speech) return Boolean.FALSE;
        if (frame - lastCheckFrame > STALE || Double.isNaN(lastSim)) return null;
        if (lastSim >= threshold) return Boolean.TRUE;
        return notYouStreak >= 2 ? Boolean.FALSE : null;
    }

    /** Compares the latest 1.2 s of talking with the voiceprint, off the capture thread. */
    private void maybeCheck() {
        List<byte[]> talk = new ArrayList<>();
        java.util.Iterator<byte[]> fi = recent.descendingIterator();
        java.util.Iterator<Boolean> si = recentSpeech.descendingIterator();
        while (fi.hasNext() && talk.size() < VoiceMatch.CHECK_FRAMES) {
            byte[] f = fi.next();
            if (si.next()) talk.add(0, f);
        }
        if (talk.size() < VoiceMatch.CHECK_FRAMES) return;
        busy = true;
        final int at = frame;
        WORKER.execute(() -> {
            try {
                float[] e = VoiceMatch.embedFrames(ctx, talk);
                if (e == null) return;
                double sim = VoiceMatch.cosine(e, print);
                lastSim = sim;
                lastCheckFrame = at;
                checks++;
                if (sim >= threshold) {
                    youChecks++;
                    notYouStreak = 0;
                } else {
                    notYouChecks++;
                    notYouStreak++;
                }
            } catch (Throwable t) {
                Log.w(TAG, "check failed", t);
            } finally {
                busy = false;
            }
        });
    }

    String describe() {
        return String.format(java.util.Locale.US, "voice checks=%d you=%d other=%d last=%.2f threshold=%.2f",
                checks, youChecks, notYouChecks, Double.isNaN(lastSim) ? -1 : lastSim, threshold);
    }

    void release() {
        WORKER.execute(() -> {
            try {
                vad.release();
            } catch (Throwable ignored) {
            }
        });
    }

    private boolean isSpeech(byte[] f) {
        float[] samples = VoiceMatch.toFloat(f, 0, f.length);
        float[] all = new float[vadCarry.length + samples.length];
        System.arraycopy(vadCarry, 0, all, 0, vadCarry.length);
        System.arraycopy(samples, 0, all, vadCarry.length, samples.length);
        float best = 0f;
        int pos = 0;
        while (pos + VoiceMatch.VAD_WINDOW <= all.length) {
            try {
                best = Math.max(best, vad.compute(Arrays.copyOfRange(all, pos, pos + VoiceMatch.VAD_WINDOW)));
            } catch (Throwable t) {
                return false;
            }
            pos += VoiceMatch.VAD_WINDOW;
        }
        vadCarry = Arrays.copyOfRange(all, pos, all.length);
        return best >= 0.5f;
    }
}
