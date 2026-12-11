package com.deepseek.assist;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.AutomaticGainControl;
import android.media.audiofx.NoiseSuppressor;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Records a single utterance and transcribes it with an OpenAI-compatible
 * /audio/transcriptions endpoint (Groq, OpenAI, ...). A prompt primes the model for
 * phone numbers and names, which is where offline Vosk struggles.
 */
public final class CloudStt {
    public interface Callback {
        void onReady();

        void onPartial(String text);

        void onFinal(String text);

        void onError(String message);
    }

    private static final String TAG = "CloudStt";
    /**
     * Whisper treats the prompt as the transcript that came before the audio, so it works
     * best as natural example speech (vocabulary + punctuation style), not as instructions.
     * Instructions get echoed back or ignored.
     */
    private static final String PROMPT =
            "Hey GLaDOS, play In the Air Tonight by Phil Collins on Apple Music. Pause the music. "
                    + "Skip this song. Set a timer for 10 minutes. Cancel my 7:30 alarm. "
                    + "Text Mom I'm on my way. Call 877-342-7270. What's the weather tomorrow?";

    /** Phrases Whisper invents for silence or noise; never real commands on their own. */
    private static final java.util.Set<String> HALLUCINATIONS = new java.util.HashSet<>(
            java.util.Arrays.asList("", "you", "thank you", "thank you very much",
                    "thanks for watching", "thank you for watching", "so", "uh", "um", "hmm",
                    "the end", "subtitles by the amaraorg community", "please subscribe",
                    "music", "applause", "silence", "blank audio"));

    // Speech detection thresholds (RMS of 16-bit audio). Low enough that normal speech at arm's
    // length counts; the noise-relative terms (floor x N) keep a loud room from triggering it.
    private static final int ONSET_FLOOR = 170;
    private static final int HOLD_FLOOR = 110;
    private static final double ONSET_OVER_NOISE = 2.2;
    private static final double HOLD_OVER_NOISE = 1.4;
    private static final long END_SILENCE_MS = 1400;
    private static final long MAX_UTTERANCE_MS = 20000;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicBoolean running = new AtomicBoolean(false);
    private AudioRecord audio;
    private Callback cb;
    private Prefs prefs;
    private NoiseSuppressor suppressor;
    private AcousticEchoCanceler echoCanceler;
    private AutomaticGainControl gainControl;
    private volatile long ignoreUntil;
    private volatile long onsetTimeoutMs = 5000;
    private volatile boolean backgroundChanged;

    /** The room just got quieter (e.g. the TV was paused): re-measure it if they haven't started. */
    public void backgroundChanged() {
        backgroundChanged = true;
    }
    private volatile boolean finishing;

    /**
     * The user tapped the mic again: stop now and transcribe what they said (unlike stop(),
     * which throws the recording away). Works even if the noise hid the start of their speech.
     */
    public void finish() {
        finishing = true;
    }

    private volatile String hint = "";
    /** Audio captured before this recorder opened (the request said right after "Gladys"). */
    private volatile byte[] carried;
    /** Skip the cloud and transcribe on the phone (no key, or the endpoint is unreachable). */
    private volatile boolean onDevice;

    public void start(Context context, Prefs prefs, Callback callback) {
        start(context, prefs, callback, 0, 5000);
    }

    /**
     * @param ignoreUntil   SystemClock.uptimeMillis() before which audio is discarded (the
     *                      "listening" chime is still playing and must not trigger capture).
     * @param onsetTimeoutMs how long to wait for the user to start talking.
     */
    public void start(Context context, Prefs prefs, Callback callback, long ignoreUntil,
                      long onsetTimeoutMs) {
        stop();
        this.ignoreUntil = ignoreUntil;
        this.onsetTimeoutMs = onsetTimeoutMs;
        this.prefs = prefs;
        this.cb = callback;
        this.finishing = false;
        this.running.set(true);
        final Context app = context.getApplicationContext();
        new Thread(() -> run(app), "cloud-stt").start();
    }

    /** Starts the recording with audio that already holds the beginning of the request. */
    public void setPreRoll(byte[] pcm) {
        carried = pcm;
    }

    /** Transcribe with the on-device model instead of the cloud endpoint. */
    public void useOnDevice() {
        onDevice = true;
    }

    /** Short context (e.g. the assistant's last question) to bias the transcription. */
    public void setHint(String hint) {
        this.hint = hint == null ? "" : hint.trim();
    }

    /** True while a recording is in progress. */
    public boolean isRunning() {
        return running.get();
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

    private void run(Context app) {
        ByteArrayOutputStream pcm = new ByteArrayOutputStream();
        try {
            AudioRecord ar = openRecorder();
            audio = ar;
            if (ar == null || ar.getState() != AudioRecord.STATE_INITIALIZED) {
                error("Couldn't open the microphone.");
                return;
            }
            // No noise suppression / AGC: their artifacts hurt Whisper more than room noise does.
            ar.startRecording();
            Log.i(TAG, "recording source=" + ar.getAudioSource());
            main.post(() -> {
                if (cb != null) cb.onReady();
            });

            // 50 ms frames: the end of speech is noticed sooner and the waveform moves smoothly.
            byte[] buf = new byte[1600];
            ArrayDeque<byte[]> preRoll = new ArrayDeque<>();
            double[] ambient = AmbientNoise.recent();
            Endpointer ep = new Endpointer((int) Math.min(Integer.MAX_VALUE, onsetTimeoutMs), ambient);
            if (ambient != null) Log.i(TAG, "room from wake listener: " + ep.describe());
            backgroundChanged = false;
            long nextReport = android.os.SystemClock.uptimeMillis() + 2000;
            // Everything since the chime, in case they tap to finish before speech was detected.
            ByteArrayOutputStream sinceStart = new ByteArrayOutputStream();
            long softMs = 0;
            VoiceSignal voice = prefs == null ? null : VoiceSignal.forSession(app, prefs);
            // A recognised voice can take ~1.5 s to confirm, so keep more audio from before it.
            int preRollFrames = voice != null ? 40 : 20;
            StringBuilder timeline = new StringBuilder();
            double slotMax = 0;
            int slotFrames = 0;
            String outcome = "stopped";
            byte[] carry = carried;
            carried = null;
            if (carry != null && carry.length > 0) {
                // The user is mid-sentence: keep what the wake listener heard and go straight on.
                pcm.write(carry, 0, carry.length);
                double carryLevel = level(carry, carry.length);
                ep.startActive(carryLevel * 0.25, carryLevel);
                ignoreUntil = 0;
                Log.i(TAG, "continuing from wake word with " + (carry.length / 32) + "ms of audio");
            }
            int zeroReads = 0;
            int sourceIndex = 0;
            int[] sources = {
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    MediaRecorder.AudioSource.MIC};

            while (running.get()) {
                if (finishing) {
                    outcome = "tapped to finish";
                    break;
                }
                int n = ar.read(buf, 0, buf.length);
                if (n <= 0) {
                    zeroReads++;
                    if (zeroReads >= 8 && sourceIndex < sources.length - 1) {
                        sourceIndex++;
                        try {
                            ar.stop();
                            ar.release();
                        } catch (Throwable ignored) {
                        }
                        int min = AudioRecord.getMinBufferSize(16000,
                                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
                        ar = build(sources[sourceIndex], Math.max(min, 4096));
                        audio = ar;
                        if (ar == null || ar.getState() != AudioRecord.STATE_INITIALIZED) {
                            error("Couldn't open the microphone.");
                            return;
                        }
                        ar.startRecording();
                        zeroReads = 0;
                        Log.i(TAG, "no audio; switched source to " + sources[sourceIndex]);
                    } else if (zeroReads > 60) {
                        error("The microphone is busy or blocked. Close other voice apps and try again.");
                        return;
                    }
                    continue;
                }
                zeroReads = 0;
                if (android.os.SystemClock.uptimeMillis() < ignoreUntil) {
                    // The listening chime is still playing; don't let it start a capture.
                    AudioLevel.set(0f);
                    continue;
                }
                if (backgroundChanged) {
                    backgroundChanged = false;
                    ep.resetBackground();
                    Log.i(TAG, "background changed (TV paused?); re-measuring the room");
                }
                double level = level(buf, n);
                boolean wasActive = ep.active();
                Boolean user = voice == null ? null : voice.feed(buf, n);
                int event = ep.feed(level, Math.max(1, n / 32), user);
                AudioLevel.set(ep.displayLevel());
                slotMax = Math.max(slotMax, level);
                if (++slotFrames == 5) { // one number per 250 ms for the session report
                    if (timeline.length() < 400) timeline.append((int) slotMax).append(' ');
                    slotMax = 0;
                    slotFrames = 0;
                }
                if (sinceStart.size() < 30 * 32000) sinceStart.write(buf, 0, n);
                // Soft sound above the room (for a tap-to-finish before speech was detected).
                if (level > Math.max(ep.floor() * 1.6, 90)) softMs += Math.max(1, n / 32);
                if (!wasActive && android.os.SystemClock.uptimeMillis() > nextReport) {
                    nextReport = android.os.SystemClock.uptimeMillis() + 2000;
                    Log.i(TAG, "waiting for speech: " + ep.describe());
                }
                if (!wasActive) {
                    if (event == Endpointer.ONSET) {
                        Log.i(TAG, "onset level=" + (int) level + " " + ep.describe());
                        // Started by loudness: they began just before, keep 0.4 s. Started by voice
                        // match (~1.2 s to confirm): keep 1.5 s so the first words aren't lost. More
                        // would bring in whatever the background was saying before they spoke.
                        int keep = voice != null && ep.onsetByVoice() ? 30 : (voice != null ? 8 : 20);
                        int drop = Math.max(0, preRoll.size() - keep);
                        for (byte[] frame : preRoll) {
                            if (drop-- > 0) continue;
                            pcm.write(frame, 0, frame.length);
                        }
                        preRoll.clear();
                        pcm.write(buf, 0, n);
                    } else {
                        preRoll.addLast(Arrays.copyOf(buf, n));
                        if (preRoll.size() > preRollFrames) preRoll.removeFirst();
                        if (event == Endpointer.TIMEOUT) {
                            Log.i(TAG, "no speech heard: " + ep.describe());
                            outcome = "no speech heard";
                            break;
                        }
                    }
                } else {
                    pcm.write(buf, 0, n);
                    if (event == Endpointer.END) {
                        Log.i(TAG, "end of speech: " + ep.describe());
                        outcome = "end of speech";
                        break;
                    }
                }
            }
            AudioLevel.set(0f);
            boolean tapped = finishing;
            boolean active = ep.active();
            long voicedMs = ep.voicedMs();
            if (tapped && !active && sinceStart.size() >= 16000 && softMs >= 300) {
                // The noise kept the start of their speech from being detected; they told us
                // they're done, so transcribe everything since the chime.
                pcm = sinceStart;
                active = true;
                voicedMs = Math.max(voicedMs, softMs);
            }
            if (voice != null) voice.release();
            sessionInfo = (carry != null ? "after Gladys" : "mic/auto") + ", soft sound " + softMs + "ms"
                    + (voice != null ? ", " + voice.describe() : ", voice match off")
                    + (ambient != null ? ", room known in advance" : "") + " | " + outcome
                    + " | " + ep.describe() + " | levels/250ms: " + timeline.toString().trim();
            releaseRecorder();

            byte[] data = pcm.toByteArray();
            Log.i(TAG, "captured " + data.length + " bytes active=" + active);
            if (data.length == 0 && !active) {
                // Nobody spoke before the timeout: that's "no reply", not a broken microphone.
                // (Treating it as an error used to start a second, offline listening round.)
                recordSession(app, "");
                postFinal("");
                return;
            }
            if (!active || data.length < 3200) {
                recordSession(app, "");
                postFinal("");
                return;
            }
            data = normalize(data);
            String text = transcribe(app, data);
            String key = text.toLowerCase(java.util.Locale.US).replaceAll("[^a-z ]", "").trim();
            // Only when almost nothing was actually voiced (the gate fired on noise), so a real
            // short reply like "thank you" still gets through.
            if (HALLUCINATIONS.contains(key) && voicedMs < 500) {
                Log.i(TAG, "dropped likely hallucination: '" + text + "' voicedMs=" + voicedMs);
                text = "";
            }
            Log.i(TAG, "final: '" + text + "' voicedMs=" + voicedMs);
            recordSession(app, text);
            postFinal(Numbers.normalize(text));
        } catch (Throwable t) {
            Log.w(TAG, "cloud stt failed", t);
            error("Transcription failed: " + t.getMessage());
        } finally {
            releaseRecorder();
        }
    }

    private AudioRecord openRecorder() {
        int min = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT);
        int bufSize = Math.max(min * 4, 64000);
        // VOICE_RECOGNITION is the capture path tuned for speech recognisers: no call-style
        // band-limiting or compression, which noticeably improves transcription accuracy.
        AudioRecord ar = build(MediaRecorder.AudioSource.VOICE_RECOGNITION, bufSize);
        if (ar == null || ar.getState() != AudioRecord.STATE_INITIALIZED) {
            if (ar != null) ar.release();
            ar = build(MediaRecorder.AudioSource.VOICE_COMMUNICATION, bufSize);
        }
        return ar;
    }

    private AudioRecord build(int source, int bufSize) {
        try {
            return new AudioRecord(source, 16000, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, bufSize);
        } catch (Throwable t) {
            return null;
        }
    }

    private void enableEffects(AudioRecord ar) {
        try {
            int session = ar.getAudioSessionId();
            if (NoiseSuppressor.isAvailable()) {
                suppressor = NoiseSuppressor.create(session);
                if (suppressor != null) suppressor.setEnabled(true);
            }
            if (AcousticEchoCanceler.isAvailable()) {
                echoCanceler = AcousticEchoCanceler.create(session);
                if (echoCanceler != null) echoCanceler.setEnabled(true);
            }
            if (AutomaticGainControl.isAvailable()) {
                gainControl = AutomaticGainControl.create(session);
                if (gainControl != null) gainControl.setEnabled(true);
            }
        } catch (Throwable ignored) {
        }
    }

    private void releaseRecorder() {
        if (audio != null) {
            try {
                audio.stop();
            } catch (Throwable ignored) {
            }
            try {
                audio.release();
            } catch (Throwable ignored) {
            }
            audio = null;
        }
        if (suppressor != null) {
            try {
                suppressor.release();
            } catch (Throwable ignored) {
            }
            suppressor = null;
        }
        if (echoCanceler != null) {
            try {
                echoCanceler.release();
            } catch (Throwable ignored) {
            }
            echoCanceler = null;
        }
        if (gainControl != null) {
            try {
                gainControl.release();
            } catch (Throwable ignored) {
            }
            gainControl = null;
        }
    }

    /**
     * Cloud first when configured; if it fails (no signal, outage, rate limit) the same
     * recording is transcribed on the phone, so the user never has to repeat themselves.
     */
    private String transcribe(Context app, byte[] pcm) throws Exception {
        boolean local = LocalAsr.available(app);
        if (!onDevice) {
            postPartial("Transcribing…");
            try {
                long t0 = System.currentTimeMillis();
                String text = upload(pcm);
                Log.i(TAG, "cloud ok in " + (System.currentTimeMillis() - t0) + "ms");
                return text;
            } catch (Exception e) {
                Log.w(TAG, "cloud transcription failed: " + e.getMessage());
                if (!local) throw e;
            }
        }
        if (!local) throw new IllegalStateException("No speech engine available.");
        postPartial("Transcribing on device…");
        return LocalAsr.transcribe(app, pcm);
    }

    private String upload(byte[] pcm) throws Exception {
        String base = prefs.sttBase().trim();
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        String model = prefs.sttModel().trim();
        String key = prefs.sttKey().trim();
        if (base.isEmpty() || model.isEmpty() || key.isEmpty()) {
            throw new IllegalStateException("Cloud speech-to-text is not configured.");
        }

        byte[] wav = wav(pcm);
        String boundary = "----DeepSeekAssist" + System.nanoTime();
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        writePart(body, boundary, "model", model);
        writePart(body, boundary, "response_format", "json");
        writePart(body, boundary, "language", "en");
        writePart(body, boundary, "temperature", "0");
        String h = hint;
        String prompt = h.isEmpty() ? PROMPT
                : PROMPT + " " + (h.length() > 200 ? h.substring(h.length() - 200) : h);
        writePart(body, boundary, "prompt", prompt);
        body.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(("Content-Disposition: form-data; name=\"file\"; filename=\"speech.wav\"\r\n")
                .getBytes(StandardCharsets.UTF_8));
        body.write("Content-Type: audio/wav\r\n\r\n".getBytes(StandardCharsets.UTF_8));
        body.write(wav);
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));

        HttpURLConnection c = (HttpURLConnection) new URL(base + "/audio/transcriptions").openConnection();
        c.setRequestMethod("POST");
        // Short: on a bad connection we'd rather fall back to the on-device model quickly.
        c.setConnectTimeout(4000);
        c.setReadTimeout(10000);
        c.setDoOutput(true);
        c.setFixedLengthStreamingMode(body.size());
        c.setRequestProperty("Authorization", "Bearer " + key);
        c.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
        try (OutputStream os = c.getOutputStream()) {
            body.writeTo(os);
        }
        int code = c.getResponseCode();
        InputStream is = code >= 400 ? c.getErrorStream() : c.getInputStream();
        String text = read(is);
        c.disconnect();
        if (code >= 400) throw new IllegalStateException("HTTP " + code + ": " + text);
        JSONObject o = new JSONObject(text);
        return o.optString("text", "").trim();
    }

    private static void writePart(ByteArrayOutputStream out, String boundary, String name, String value)
            throws Exception {
        out.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(("Content-Disposition: form-data; name=\"" + name + "\"\r\n\r\n")
                .getBytes(StandardCharsets.UTF_8));
        out.write((value + "\r\n").getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] wav(byte[] pcm) {
        int sampleRate = 16000;
        int channels = 1;
        int bits = 16;
        int dataLen = pcm.length;
        int byteRate = sampleRate * channels * bits / 8;
        byte[] header = new byte[44];
        header[0] = 'R';
        header[1] = 'I';
        header[2] = 'F';
        header[3] = 'F';
        putInt(header, 4, 36 + dataLen);
        header[8] = 'W';
        header[9] = 'A';
        header[10] = 'V';
        header[11] = 'E';
        header[12] = 'f';
        header[13] = 'm';
        header[14] = 't';
        header[15] = ' ';
        putInt(header, 16, 16);
        putShort(header, 20, 1);
        putShort(header, 22, channels);
        putInt(header, 24, sampleRate);
        putInt(header, 28, byteRate);
        putShort(header, 32, channels * bits / 8);
        putShort(header, 34, bits);
        header[36] = 'd';
        header[37] = 'a';
        header[38] = 't';
        header[39] = 'a';
        putInt(header, 40, dataLen);
        byte[] out = new byte[44 + dataLen];
        System.arraycopy(header, 0, out, 0, 44);
        System.arraycopy(pcm, 0, out, 44, dataLen);
        return out;
    }

    private static void putInt(byte[] b, int off, int v) {
        b[off] = (byte) (v & 0xFF);
        b[off + 1] = (byte) ((v >> 8) & 0xFF);
        b[off + 2] = (byte) ((v >> 16) & 0xFF);
        b[off + 3] = (byte) ((v >> 24) & 0xFF);
    }

    private static void putShort(byte[] b, int off, int v) {
        b[off] = (byte) (v & 0xFF);
        b[off + 1] = (byte) ((v >> 8) & 0xFF);
    }

    private static String read(InputStream is) throws Exception {
        if (is == null) return "";
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
        return bos.toString("UTF-8");
    }

    /**
     * Software gain for quiet (far-away) speech: scales the recording so its loudest part sits
     * near full scale, capped at 12x so silence and hiss aren't blown up. Replaces the
     * hardware AGC, which distorted speech enough to hurt recognition.
     */
    static byte[] normalize(byte[] pcm) {
        int peak = 1;
        int n = pcm.length / 2;
        for (int i = 0; i < n; i++) {
            int s = Math.abs((short) ((pcm[2 * i] & 0xff) | (pcm[2 * i + 1] << 8)));
            if (s > peak) peak = s;
        }
        double gain = Math.min(12.0, 29000.0 / peak);
        if (gain <= 1.15) return pcm;
        byte[] out = new byte[pcm.length];
        for (int i = 0; i < n; i++) {
            short s = (short) ((pcm[2 * i] & 0xff) | (pcm[2 * i + 1] << 8));
            int v = (int) Math.round(s * gain);
            v = Math.max(-32768, Math.min(32767, v));
            out[2 * i] = (byte) (v & 0xff);
            out[2 * i + 1] = (byte) ((v >> 8) & 0xff);
        }
        Log.i(TAG, String.format(java.util.Locale.US, "gain x%.1f (peak %d)", gain, peak));
        return out;
    }

    private static double level(byte[] data, int len) {
        long sum = 0;
        int samples = 0;
        for (int i = 0; i + 1 < len; i += 2) {
            int s = (data[i] & 0xFF) | (data[i + 1] << 8);
            sum += (long) s * s;
            samples++;
        }
        return samples == 0 ? 0 : Math.sqrt((double) sum / samples);
    }

    private void postPartial(String text) {
        main.post(() -> {
            if (cb != null) cb.onPartial(text);
        });
    }

    /** One line about the current session for Download/DeepSeekAssist/voice-sessions.txt. */
    private volatile String sessionInfo;
    private static final java.util.ArrayDeque<String> SESSIONS = new java.util.ArrayDeque<>();

    /** Keeps the last 15 sessions in a file readable over adb (Vivo drops this app's logs). */
    private void recordSession(Context app, String text) {
        String info = sessionInfo;
        sessionInfo = null;
        if (info == null || !BuildConfig.OWNER_BUILD) return;
        String line = new java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.US).format(new java.util.Date())
                + " | " + info + " | heard: '" + text + "'";
        String all;
        synchronized (SESSIONS) {
            SESSIONS.addFirst(line);
            while (SESSIONS.size() > 15) SESSIONS.removeLast();
            all = String.join("\n\n", SESSIONS) + "\n";
        }
        Log.i(TAG, "session: " + line);
        new Thread(() -> TestReport.write(app, "voice-sessions.txt", all), "session-report").start();
    }

    private void postFinal(String text) {
        main.post(() -> {
            if (cb != null) cb.onFinal(text);
        });
    }

    private void error(String message) {
        main.post(() -> {
            if (cb != null) cb.onError(message);
        });
    }
}
