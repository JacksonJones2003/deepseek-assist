package com.deepseek.assist;

import android.content.Context;
import android.util.Log;

import com.k2fsa.sherpa.onnx.SileroVadModelConfig;
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor;
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig;
import com.k2fsa.sherpa.onnx.OnlineStream;
import com.k2fsa.sherpa.onnx.TenVadModelConfig;
import com.k2fsa.sherpa.onnx.Vad;
import com.k2fsa.sherpa.onnx.VadModelConfig;

/**
 * On-device "voice match": a speaker-embedding model (TitaNet) that says how much a stretch of
 * audio sounds like the user, plus a neural speech detector (Silero VAD). Used only so a video
 * or someone else talking nearby doesn't keep the microphone open; it never deletes audio.
 * Trained in settings (VoiceTrainActivity). Models live in assets/voice.
 */
final class VoiceMatch {
    private static final String TAG = "VoiceMatch";
    static final int RATE = 16000;
    // NVIDIA TitaNet-small (via sherpa-onnx): consistent on 1-2 s snippets, unlike the CAM++
    // models tried first (see backups/2026-11-14-voice-match-experiment).
    private static final String SPEAKER_MODEL = "voice/speaker_titanet_small.onnx";
    private static final String VAD_MODEL = "voice/silero_vad.onnx";
    static final int VAD_WINDOW = 512; // 32 ms at 16 kHz

    private static final Object LOCK = new Object();
    private static SpeakerEmbeddingExtractor extractor;

    private VoiceMatch() {
    }

    static boolean available(Context c) {
        try {
            c.getAssets().openFd(SPEAKER_MODEL).close();
            c.getAssets().openFd(VAD_MODEL).close();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** The user's stored voiceprint, or null if they haven't taught it their voice. */
    /** Voiceprints are tagged with the model that made them; others (older models) don't count. */
    static final String MODEL_TAG = "titanet-small:";

    static float[] voiceprint(Prefs prefs) {
        String s = prefs.voiceprint();
        if (!s.startsWith(MODEL_TAG)) return null;
        String[] parts = s.substring(MODEL_TAG.length()).split(",");
        float[] v = new float[parts.length];
        try {
            for (int i = 0; i < parts.length; i++) v[i] = Float.parseFloat(parts[i]);
        } catch (NumberFormatException e) {
            return null;
        }
        return v;
    }

    static void saveVoiceprint(Prefs prefs, float[] v) {
        if (v == null) {
            prefs.setVoiceprint("");
            return;
        }
        StringBuilder sb = new StringBuilder(MODEL_TAG);
        for (int i = 0; i < v.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(v[i]);
        }
        prefs.setVoiceprint(sb.toString());
    }

    /** Unit-length embedding of the audio (16 kHz floats in -1..1), or null if too short. */
    static float[] embed(Context c, float[] samples) {
        if (samples == null || samples.length < RATE * 45 / 100) return null;
        synchronized (LOCK) {
            try {
                SpeakerEmbeddingExtractor ex = extractor(c);
                OnlineStream stream = ex.createStream();
                try {
                    stream.acceptWaveform(samples, RATE);
                    stream.inputFinished();
                    if (!ex.isReady(stream)) return null;
                    return normalize(ex.compute(stream));
                } finally {
                    stream.release();
                }
            } catch (Throwable t) {
                Log.w(TAG, "embedding failed", t);
                return null;
            }
        }
    }

    /** Loads the speaker model ahead of time so the first request isn't slowed down. */
    static void warmUp(Context c) {
        new Thread(() -> {
            synchronized (LOCK) {
                try {
                    extractor(c);
                } catch (Throwable t) {
                    Log.w(TAG, "warm-up failed", t);
                }
            }
        }, "voice-match-warmup").start();
    }

    private static SpeakerEmbeddingExtractor extractor(Context c) {
        if (extractor == null) {
            long t0 = System.currentTimeMillis();
            extractor = new SpeakerEmbeddingExtractor(c.getApplicationContext().getAssets(),
                    new SpeakerEmbeddingExtractorConfig(SPEAKER_MODEL, 2, false, "cpu"));
            Log.i(TAG, "speaker model loaded in " + (System.currentTimeMillis() - t0) + "ms, dim=" + extractor.dim());
        }
        return extractor;
    }

    /** A fresh speech detector for one listening session (it keeps internal state). */
    static Vad newVad(Context c) {
        SileroVadModelConfig silero = new SileroVadModelConfig();
        silero.setModel(VAD_MODEL);
        silero.setThreshold(0.5f);
        silero.setMinSilenceDuration(0.25f);
        silero.setMinSpeechDuration(0.1f);
        silero.setWindowSize(VAD_WINDOW);
        silero.setMaxSpeechDuration(30f);
        VadModelConfig cfg = new VadModelConfig();
        cfg.setSileroVadModelConfig(silero);
        cfg.setTenVadModelConfig(new TenVadModelConfig());
        cfg.setSampleRate(RATE);
        cfg.setNumThreads(1);
        cfg.setProvider("cpu");
        cfg.setDebug(false);
        return new Vad(c.getApplicationContext().getAssets(), cfg);
    }

    static double cosine(float[] a, float[] b) {
        if (a == null || b == null || a.length != b.length) return -1;
        double dot = 0;
        for (int i = 0; i < a.length; i++) dot += a[i] * b[i];
        return dot; // both are unit length
    }

    static float[] normalize(float[] v) {
        if (v == null) return null;
        double n = 0;
        for (float x : v) n += x * x;
        n = Math.sqrt(n);
        if (n == 0) return v;
        float[] out = new float[v.length];
        for (int i = 0; i < v.length; i++) out[i] = (float) (v[i] / n);
        return out;
    }

    /** 16-bit little-endian PCM to floats in -1..1. */
    static float[] toFloat(byte[] pcm, int off, int len) {
        float[] out = new float[len / 2];
        for (int i = 0; i < out.length; i++) {
            int s = (pcm[off + 2 * i] & 0xFF) | (pcm[off + 2 * i + 1] << 8);
            out[i] = s / 32768f;
        }
        return out;
    }

    // ---- training ----

    /** Speech per voice check: 1.2 s of talking (24 frames of 50 ms). Training uses the same. */
    static final int CHECK_FRAMES = 24;
    static final int FRAME_BYTES = 1600;

    /** The 50 ms frames of the recording that contain speech. */
    static java.util.List<byte[]> speechFrames(Context c, byte[] pcm) {
        java.util.List<byte[]> out = new java.util.ArrayList<>();
        Vad vad = newVad(c);
        try {
            float[] carry = new float[0];
            for (int off = 0; off + FRAME_BYTES <= pcm.length; off += FRAME_BYTES) {
                float[] f = toFloat(pcm, off, FRAME_BYTES);
                float[] all = new float[carry.length + f.length];
                System.arraycopy(carry, 0, all, 0, carry.length);
                System.arraycopy(f, 0, all, carry.length, f.length);
                float best = 0;
                int pos = 0;
                while (pos + VAD_WINDOW <= all.length) {
                    best = Math.max(best, vad.compute(java.util.Arrays.copyOfRange(all, pos, pos + VAD_WINDOW)));
                    pos += VAD_WINDOW;
                }
                carry = java.util.Arrays.copyOfRange(all, pos, all.length);
                if (best >= 0.5f) out.add(java.util.Arrays.copyOfRange(pcm, off, off + FRAME_BYTES));
            }
        } finally {
            vad.release();
        }
        return out;
    }

    static float[] embedFrames(Context c, java.util.List<byte[]> frames) {
        java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
        for (byte[] f : frames) b.write(f, 0, f.length);
        byte[] pcm = b.toByteArray();
        return embed(c, toFloat(pcm, 0, pcm.length));
    }

    /** Similarity of each 1.2 s stretch of speech (stepping 0.5 s) to the voiceprint. */
    static java.util.List<Double> windowSims(Context c, java.util.List<byte[]> speech, float[] print) {
        java.util.List<Double> sims = new java.util.ArrayList<>();
        for (int i = 0; i + CHECK_FRAMES <= speech.size(); i += 10) {
            float[] e = embedFrames(c, speech.subList(i, i + CHECK_FRAMES));
            if (e != null) sims.add(cosine(e, print));
        }
        return sims;
    }

    static double percentile(java.util.List<Double> v, double p) {
        if (v.isEmpty()) return Double.NaN;
        java.util.List<Double> s = new java.util.ArrayList<>(v);
        java.util.Collections.sort(s);
        return s.get((int) Math.min(s.size() - 1, Math.floor(p * s.size())));
    }

    /** Mean of the 1.2 s snippet embeddings (stepping 0.5 s), normalised. */
    static float[] averagePrint(Context c, java.util.List<byte[]> speech) {
        float[] sum = null;
        int n = 0;
        for (int i = 0; i + CHECK_FRAMES <= speech.size(); i += 10) {
            float[] e = embedFrames(c, speech.subList(i, i + CHECK_FRAMES));
            if (e == null) continue;
            if (sum == null) sum = new float[e.length];
            for (int k = 0; k < e.length; k++) sum[k] += e[k];
            n++;
        }
        return n == 0 ? null : normalize(sum);
    }

    /** Result of reading the training passage. */
    static final class Training {
        float[] voiceprint;
        int speechMs;
        /** How the user's own 1.2 s stretches scored (cross-checked between the two halves). */
        double userLow;
        double userMid;
        String error;
    }

    /** Builds the voiceprint from the user reading aloud, and measures how consistently they match. */
    static Training train(Context c, byte[] voicePcm) {
        Training t = new Training();
        java.util.List<byte[]> speech = speechFrames(c, voicePcm);
        t.speechMs = speech.size() * 50;
        if (speech.size() < 160) { // 8 s
            t.error = "I only heard " + (t.speechMs / 1000) + " seconds of speech. Read the whole passage, "
                    + "a little closer to the phone.";
            return t;
        }
        int half = speech.size() / 2;
        java.util.List<byte[]> a = speech.subList(0, half);
        java.util.List<byte[]> b = speech.subList(half, speech.size());
        // Voiceprints are averages of 1.2 s snippets, the same length the live checks use.
        float[] printA = averagePrint(c, a);
        float[] printB = averagePrint(c, b);
        float[] whole = averagePrint(c, speech);
        if (printA == null || printB == null || whole == null) {
            t.error = "The voice model couldn't read that recording. Try again.";
            return t;
        }
        java.util.List<Double> sims = new java.util.ArrayList<>(windowSims(c, b, printA));
        sims.addAll(windowSims(c, a, printB));
        t.voiceprint = whole;
        t.userLow = percentile(sims, 0.1);
        t.userMid = percentile(sims, 0.5);
        return t;
    }
}
