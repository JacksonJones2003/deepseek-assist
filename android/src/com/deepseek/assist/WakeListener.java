package com.deepseek.assist;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONObject;
import org.vosk.Recognizer;

import java.io.ByteArrayOutputStream;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Always-on "Gladys" detector for while the sheet is open, including while the assistant is
 * talking.
 *
 * How it decides:
 *  - A cheap energy detector watches the mic. Whenever someone talks, the on-device Parakeet
 *    model transcribes the last ~2 s (at the end of each burst of speech, and every 1.2 s during
 *    long speech) and looks for the name. Parakeet recognised "Gladys" from real use every time
 *    it was asked; the small Vosk grammar recognizer that used to go first missed the user for
 *    up to 45 s at a time.
 *  - Until Parakeet has loaded (a few seconds after the sheet first opens) the Vosk grammar
 *    recognizer stands in, so the name works immediately.
 *  - If the user kept talking after the name ("Gladys, what's the weather"), the audio is handed
 *    on as the start of the request instead of being lost while the chime plays.
 *  - One continuous VOICE_RECOGNITION recording (full mic sensitivity, no restarts).
 */
public final class WakeListener {
    public interface Callback {
        /** @param carry audio that already holds the start of the request, or null. */
        void onWake(byte[] carry);
    }

    private static final String TAG = "WakeListener";
    static final String[] NAMES = {"gladys", "gladis"};
    /** Vosk fallback grammar: the name plus look-alike decoys ("glad", "ladies", "glass"...). */
    private static final String GRAMMAR = "[\"gladys\", \"gladis\", \"hey gladys\", "
            + "\"okay gladys\", "
            + "\"glad\", \"gladly\", \"glad it's\", \"glad to\", \"glass\", \"glasses\", "
            + "\"lady\", \"ladies\", \"lad\", \"class\", \"gas\", \"grass\", \"glide\", "
            + "\"gladiator\", \"daddy\", \"lettuce\", \"the\", \"is\", \"it's\", \"[unk]\"]";

    private static final int CHUNK = 1600;            // 50 ms of 16 kHz 16-bit mono
    private static final int RING_CHUNKS = 48;        // 2.4 s kept
    private static final int WINDOW_CHUNKS = 44;      // 2.2 s transcribed per check
    private static final int END_SILENCE_CHUNKS = 6;  // 300 ms of quiet ends a burst
    private static final int RECHECK_CHUNKS = 24;     // during long speech, check every 1.2 s
    private static final int MIN_SPEECH_CHUNKS = 4;   // ignore clicks shorter than 200 ms

    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile AudioRecord audio;
    private Thread thread;

    public boolean isRunning() {
        return running.get();
    }

    public void start(Context context, Callback callback) {
        if (running.getAndSet(true)) return;
        final Context app = context.getApplicationContext();
        thread = new Thread(() -> run(app, callback), "wake-listener");
        thread.start();
    }

    public void stop() {
        running.set(false);
        AudioRecord a = audio;
        if (a != null) {
            try {
                a.stop();
            } catch (Throwable ignored) {
            }
        }
    }

    private void run(Context app, Callback callback) {
        AudioRecord ar = null;
        AcousticEchoCanceler aec = null;
        Detector detector = new Detector(app);
        WakeRecorder recorder = null;
        try {
            if (!LocalAsr.isLoaded()) detector.openFallback();
            if (!running.get()) return;
            int min = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT);
            int size = Math.max(min * 4, 32000);
            ar = open(MediaRecorder.AudioSource.VOICE_RECOGNITION, size);
            if (ar == null) ar = open(MediaRecorder.AudioSource.MIC, size);
            if (ar == null) {
                Log.w(TAG, "no microphone");
                return;
            }
            audio = ar;
            if (AcousticEchoCanceler.isAvailable()) {
                aec = AcousticEchoCanceler.create(ar.getAudioSessionId());
                if (aec != null) aec.setEnabled(true);
            }
            ar.startRecording();
            Log.i(TAG, "listening source=" + ar.getAudioSource()
                    + " mode=" + (LocalAsr.isLoaded() ? "parakeet" : "grammar until parakeet loads"));

            // Voice match (if trained and on): skip transcribing other voices, be lenient with theirs.
            detector.voice = VoiceSignal.forSession(app, new Prefs(app));
            detector.spotter = NameSpotter.open(app);
            byte[] buf = new byte[CHUNK];
            long lastLog = System.currentTimeMillis();
            recorder = WakeRecorder.ifEnabled(app);
            double peak = 0;
            while (running.get()) {
                int n = ar.read(buf, 0, buf.length);
                if (n <= 0) continue;
                peak = Math.max(peak, rms(buf, n));
                if (recorder != null) recorder.add(buf, n);
                Hit hit = detector.feed(buf, n);
                if (hit != null) {
                    if (running.getAndSet(false)) main.post(() -> callback.onWake(hit.carry));
                    break;
                }
                long now = System.currentTimeMillis();
                if (now - lastLog > 5000) {
                    Log.i(TAG, "alive peak=" + (int) peak + " floor=" + (int) detector.floor);
                    lastLog = now;
                    peak = 0;
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "wake listener failed", t);
        } finally {
            running.set(false);
            audio = null;
            if (ar != null) {
                try {
                    ar.stop();
                } catch (Throwable ignored) {
                }
                ar.release();
            }
            if (aec != null) aec.release();
            if (detector.voice != null) detector.voice.release();
            if (detector.spotter != null) detector.spotter.release();
            detector.flushReport();
            if (recorder != null) recorder.flush();
            detector.close();
        }
    }

    static final class Hit {
        final byte[] carry;
        final String text;

        Hit(byte[] carry, String text) {
            this.carry = carry;
            this.text = text;
        }
    }

    /** Energy-gated Parakeet checks, with the Vosk grammar as a stand-in while Parakeet loads. */
    static final class Detector {
        private final Context app;
        private final ArrayDeque<byte[]> ring = new ArrayDeque<>();
        double floor = 60;
        private int loudRun;
        private boolean inSpeech;
        private int speechChunks;
        private int silentChunks;
        private int sinceCheck;
        private Recognizer vosk;
        private int voskSinceReset;
        String log = "";
        VoiceSignal voice;
        NameSpotter spotter;
        /** A keyword-spotter hit waiting 300 ms to see whether they keep talking. */
        private String pendingName;
        private double pendingPeak;
        private int pendingChunks;
        private boolean pendingContinuing;
        /** Recent levels (3 s) for the background's typical loudness. */
        private final double[] recent = new double[60];
        private int recentCount;
        private int recentPos;
        private long chunkIndex;
        private long userSeenAt = -1000;
        private double burstMax;
        // A "foreground" burst: talking clearly louder than a busy background (them, near the phone).
        private boolean fgActive;
        private int fgRun;
        private int fgQuiet;
        private int fgChunks;
        private int skipped;
        private final java.util.ArrayDeque<String> report = new java.util.ArrayDeque<>();
        private long lastReportWrite;

        Detector(Context app) {
            this.app = app;
        }

        void openFallback() {
            try {
                vosk = new Recognizer(VoskStt.sharedModel(app), 16000f, GRAMMAR);
            } catch (Throwable t) {
                Log.w(TAG, "grammar fallback unavailable", t);
            }
        }

        void close() {
            if (vosk != null) {
                try {
                    vosk.close();
                } catch (Throwable ignored) {
                }
                vosk = null;
            }
        }

        Hit feed(byte[] buf, int n) throws Exception {
            byte[] chunk = Arrays.copyOf(buf, n);
            ring.addLast(chunk);
            if (ring.size() > RING_CHUNKS) ring.removeFirst();
            double level = rms(chunk, n);
            AmbientNoise.add(level);
            double background = typicalLevel();
            rememberLevel(level);
            chunkIndex++;

            Hit spotted = feedSpotter(chunk, n, level, background);
            if (spotted != null) return spotted;

            if (!LocalAsr.isLoaded()) return feedGrammar(chunk, n);
            if (vosk != null) {
                Log.i(TAG, "parakeet ready; switching from grammar");
                close();
            }

            Boolean user = voice == null ? null : voice.feed(chunk, n);
            if (Boolean.TRUE.equals(user)) userSeenAt = chunkIndex;
            burstMax = Math.max(burstMax, level);

            // Busy background (a video, music): also watch for talking clearly louder than it, and
            // check just that stretch, so the name isn't drowned by the video around it.
            boolean busy = background > Math.max(floor * 1.8, 90);
            if (busy) {
                boolean fg = level > Math.max(background * 2.5, 250);
                if (fg) {
                    if (fgActive) {
                        fgChunks++;
                        fgQuiet = 0;
                    } else if (++fgRun >= 3) {
                        fgActive = true;
                        fgChunks = fgRun;
                        fgQuiet = 0;
                    }
                } else {
                    fgRun = 0;
                    if (fgActive && ++fgQuiet >= 5) {
                        fgActive = false;
                        if (fgChunks >= 4) {
                            sinceCheck = 0;
                            Hit h = check("louder than background", Math.min(RING_CHUNKS, fgChunks + fgQuiet + 8),
                                    true, background);
                            if (h != null) return h;
                        }
                    }
                }
            } else {
                fgActive = false;
                fgRun = 0;
            }

            boolean loud = level > Math.max(floor * 2.5, 120);
            if (!inSpeech) {
                floor = floor * 0.97 + Math.min(level, floor * 4 + 50) * 0.03;
                loudRun = loud ? loudRun + 1 : 0;
                if (loudRun >= 2) {
                    inSpeech = true;
                    speechChunks = loudRun;
                    silentChunks = 0;
                    sinceCheck = 0;
                }
                return null;
            }
            sinceCheck++;
            if (loud) {
                speechChunks++;
                silentChunks = 0;
            } else {
                silentChunks++;
            }
            boolean burstOver = silentChunks >= END_SILENCE_CHUNKS;
            boolean longSpeech = sinceCheck >= RECHECK_CHUNKS;
            if (!burstOver && !longSpeech) return null;
            if (burstOver) inSpeech = false;
            if (speechChunks < MIN_SPEECH_CHUNKS) return null;
            sinceCheck = 0;
            boolean theirs = chunkIndex - userSeenAt <= 30; // their voice in the last 1.5 s
            if (Boolean.FALSE.equals(user) && !theirs && burstMax < Math.max(background, 1) * 2) {
                // Clearly someone else (the video) and no louder than usual: don't transcribe it.
                skipped++;
                burstMax = 0;
                return null;
            }
            burstMax = 0;
            return check(burstOver ? "end of talking" : "long talking", WINDOW_CHUNKS, theirs, background);
        }

        private Hit check(String why, int chunks, boolean lenient, double background) {
            int take = Math.min(chunks, ring.size());
            ByteArrayOutputStream window = new ByteArrayOutputStream();
            int skip = ring.size() - take;
            for (byte[] c : ring) {
                if (skip-- > 0) continue;
                window.write(c, 0, c.length);
            }
            byte[] audio = window.toByteArray();
            String text;
            try {
                text = LocalAsr.transcribe(app, CloudStt.normalize(audio));
            } catch (Throwable t) {
                Log.w(TAG, "check failed", t);
                return null;
            }
            int after = wordsAfterName(text, lenient);
            log = "heard '" + text + "'";
            note(why + (lenient ? ", lenient" : "") + (chunkIndex - userSeenAt <= 30 ? ", voice match: you" : "") + ", bg " + (int) background + ", " + (take * 50) + "ms"
                    + (skipped > 0 ? ", skipped " + skipped + " video checks" : "") + " -> '" + text + "'"
                    + (after >= 0 ? "  NAME" : ""));
            skipped = 0;
            if (after < 0) return null;
            Log.i(TAG, "wake: '" + text + "' (" + after + " words after the name)");
            flushReport();
            // Two or more words after the name: the user is already saying the request.
            boolean continuing = after >= 2 || (after >= 1 && inSpeech);
            return new Hit(continuing ? audio : null, text);
        }

        /**
         * The keyword spotter: a hit counts if something clearly louder than the room was said in
         * the last 1.2 s (their "Gladys"), then waits 300 ms to see if they're still talking.
         */
        private Hit feedSpotter(byte[] chunk, int n, double level, double background) {
            if (spotter == null) return null;
            String kw;
            try {
                kw = spotter.feed(chunk, n);
            } catch (Throwable t) {
                Log.w(TAG, "keyword spotter failed", t);
                spotter = null;
                return null;
            }
            if (kw != null && pendingName == null) {
                double peak = recentMax(24);
                double gate = Math.max(2.0 * background, 300);
                if (peak > gate) {
                    pendingName = kw;
                    pendingPeak = peak;
                    pendingChunks = 0;
                    pendingContinuing = false;
                } else {
                    note("keyword spotter: " + kw + " ignored (loudest " + (int) peak + ", needs " + (int) gate + ")");
                }
                return null;
            }
            if (pendingName == null) return null;
            // "Still talking" is only trustworthy in a quiet room; over a video, the video's words
            // would be carried into the request, so there they get the chime and a fresh listen.
            if (level >= 0.5 * pendingPeak && background < 150) pendingContinuing = true;
            if (++pendingChunks < 6) return null;
            byte[] carry = null;
            if (pendingContinuing) {
                // "Gladys, what time is it": hand over the name and what followed (the request).
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                int skip = Math.max(0, ring.size() - 40);
                for (byte[] c : ring) {
                    if (skip-- > 0) continue;
                    b.write(c, 0, c.length);
                }
                carry = b.toByteArray();
            }
            note("keyword spotter: " + pendingName + "  NAME (loudest " + (int) pendingPeak + ", room "
                    + (int) background + (pendingContinuing ? ", still talking" : "") + ")");
            flushReport();
            Log.i(TAG, "wake (keyword spotter): " + pendingName + (pendingContinuing ? " + more" : ""));
            Hit hit = new Hit(carry, pendingName);
            pendingName = null;
            return hit;
        }

        private double recentMax(int chunks) {
            double m = 0;
            for (int i = 0; i < Math.min(chunks, recentCount); i++) {
                m = Math.max(m, recent[(recentPos - 1 - i + recent.length) % recent.length]);
            }
            return m;
        }

        private double typicalLevel() {
            if (recentCount < 10) return 0;
            double[] c = Arrays.copyOf(recent, recentCount);
            Arrays.sort(c);
            return c[recentCount / 2];
        }

        private void rememberLevel(double level) {
            recent[recentPos] = level;
            recentPos = (recentPos + 1) % recent.length;
            if (recentCount < recent.length) recentCount++;
        }

        /** Keeps the last 30 checks for Download/DeepSeekAssist/wake-checks.txt (owner builds). */
        private void note(String line) {
            if (!BuildConfig.OWNER_BUILD) return;
            report.addFirst(new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(new java.util.Date())
                    + "  " + line);
            while (report.size() > 30) report.removeLast();
            if (System.currentTimeMillis() - lastReportWrite > 10000) flushReport();
        }

        void flushReport() {
            if (report.isEmpty() || !BuildConfig.OWNER_BUILD) return;
            lastReportWrite = System.currentTimeMillis();
            final String text = String.join("\n", report) + "\n";
            new Thread(() -> TestReport.write(app, "wake-checks.txt", text), "wake-report").start();
        }

        private Hit feedGrammar(byte[] chunk, int n) {
            if (vosk == null) return null;
            String heard;
            if (vosk.acceptWaveForm(chunk, n)) {
                heard = field(vosk.getResult(), "text");
                voskSinceReset = 0;
            } else {
                heard = field(vosk.getPartialResult(), "partial");
                if (++voskSinceReset > 200) { // keep Vosk's lattice from growing without bound
                    vosk.reset();
                    voskSinceReset = 0;
                }
            }
            if (!containsName(heard)) return null;
            log = "grammar '" + heard + "' (parakeet still loading)";
            Log.i(TAG, "wake " + log);
            return new Hit(null, heard);
        }
    }

    /** Runs the detector over a recording; used by the adb test hook. */
    static String decode(Context app, byte[] pcm) throws Exception {
        LocalAsr.ensureLoaded(app);
        Detector d = new Detector(app);
        d.spotter = NameSpotter.open(app);
        byte[] padded = Arrays.copyOf(pcm, pcm.length + 19200); // 0.6 s of silence
        StringBuilder wakes = new StringBuilder();
        try {
            // Replays the whole recording, listing every wake (the live listener stops at the first).
            for (int i = 0; i + CHUNK <= padded.length; i += CHUNK) {
                Hit hit = d.feed(Arrays.copyOfRange(padded, i, i + CHUNK), CHUNK);
                if (hit != null) {
                    wakes.append(String.format(java.util.Locale.US, "%.1fs %s%s; ", (i + CHUNK) / 32000.0,
                            hit.text, hit.carry != null ? " +request" : ""));
                }
            }
        } finally {
            if (d.spotter != null) d.spotter.release();
        }
        return wakes.length() > 0 ? "WAKE at " + wakes : "no wake (" + d.log + ")";
    }

    /**
     * Index-free check: -1 if no word sounds like the name, else how many words follow it.
     * Accepts spellings and accents of "Gladys" (gladys, gladis, gladdis, glattis, lattice),
     * but not "ladies", "glad is" or "GLaDOS".
     */
    static int wordsAfterName(String text) {
        return wordsAfterName(text, false);
    }

    /**
     * @param lenient it's their voice (voice match, or clearly louder than the background), so
     *                near-misses count too: "glad is", "gladdy", "glades", "clydes"...
     */
    static int wordsAfterName(String text, boolean lenient) {
        if (text == null) return -1;
        String[] words = text.toLowerCase(java.util.Locale.US).replace("'", "").split("[^a-z]+");
        int found = -1;
        int count = 0;
        String prev = "";
        for (String w : words) {
            if (w.isEmpty()) continue;
            if (found >= 0) {
                count++;
            } else if (isName(w) || (lenient && (nearName(w)
                    || (prev.equals("glad") && w.matches("is|as|us|es|ys|iz|this"))))) {
                found = 0;
            }
            prev = w;
        }
        return found < 0 ? -1 : count;
    }

    /** Common mishearings of "Gladys" (single words, or two words run together like "glad is"). */
    private static final java.util.Set<String> NEAR_NAMES = new java.util.HashSet<>(java.util.Arrays.asList(
            "gladdy", "glady", "gladdys", "gladdis", "gladiss", "gladus", "gladiz", "gladyz", "glaidys",
            "glaydis", "gladeys", "gladice", "gladdie", "gladdies", "gladis", "gladies",
            "gladis", "gladas", "gladus", "glades", "gladiz", "gladyss"));
    /** Real words one or two letters off the name that people say to the phone. */
    private static final java.util.Set<String> NOT_NAMES = new java.util.HashSet<>(java.util.Arrays.asList(
            "gladly", "glass", "glasses", "grades", "gladness", "glands", "glaze", "blades", "ladies", "lads"));

    /** One letter off "gladys", or a known mishearing ("gladdy", "glad is"); never a real word. */
    static boolean nearName(String w) {
        if (w.length() < 5 || w.length() > 8 || NOT_NAMES.contains(w)) return false;
        if (NEAR_NAMES.contains(w)) return true;
        if (!(w.startsWith("gl") || w.startsWith("cl"))) return false;
        return editDistance(w, "gladys") <= 1;
    }

    private static int editDistance(String a, String b) {
        int[] prev = new int[b.length() + 1];
        int[] cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] t = prev;
            prev = cur;
            cur = t;
        }
        return prev[b.length()];
    }

    static boolean isName(String w) {
        return w.matches("g?la(d|dd|t|tt)(y|i|e|u)(s|ss|ce|se)") || w.equals("lattice");
    }

    static boolean containsName(String text) {
        if (text == null || text.isEmpty()) return false;
        String lower = text.toLowerCase(java.util.Locale.US);
        for (String name : NAMES) {
            if (lower.matches(".*\\b" + name + "\\b.*")) return true;
        }
        return false;
    }

    private static AudioRecord open(int source, int size) {
        try {
            AudioRecord ar = new AudioRecord(source, 16000, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, size);
            if (ar.getState() == AudioRecord.STATE_INITIALIZED) return ar;
            ar.release();
        } catch (Throwable ignored) {
        }
        return null;
    }

    static double rms(byte[] b, int n) {
        long sum = 0;
        int count = 0;
        for (int i = 0; i + 1 < n; i += 2) {
            int s = (b[i] & 0xff) | (b[i + 1] << 8);
            sum += (long) s * s;
            count++;
        }
        return count == 0 ? 0 : Math.sqrt((double) sum / count);
    }

    private static String field(String json, String key) {
        if (json == null) return "";
        try {
            return new JSONObject(json).optString(key, "").trim();
        } catch (Exception e) {
            return "";
        }
    }
}
