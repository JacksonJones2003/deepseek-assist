package com.deepseek.assist;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.AutomaticGainControl;
import android.media.audiofx.NoiseSuppressor;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONObject;
import org.vosk.LibVosk;
import org.vosk.LogLevel;
import org.vosk.Model;
import org.vosk.Recognizer;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * On-device speech recognition with Vosk. Recording happens inside this app (which is
 * foreground, so Vivo's audio policy allows it) and never leaves the device.
 *
 * Noise handling: the call-audio pipeline (VOICE_COMMUNICATION) plus the platform echo
 * canceller / noise suppressor, and an adaptive noise gate so only speech louder than the
 * room is fed to the recognizer.
 */
public final class VoskStt {
    public interface Callback {
        void onReady();

        void onPartial(String text);

        void onFinal(String text);

        void onError(String message);
    }

    private static final String TAG = "VoskStt";
    private static final Object MODEL_LOCK = new Object();
    private static Model model;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicBoolean running = new AtomicBoolean(false);
    private AudioRecord audio;
    private Recognizer recognizer;
    private Thread thread;
    private Callback cb;
    private NoiseSuppressor suppressor;
    private AcousticEchoCanceler echoCanceler;
    private AutomaticGainControl gainControl;
    private volatile long ignoreUntil;
    private volatile long onsetTimeoutMs = 5000;

    public static boolean available(Context c) {
        boolean arm64 = false;
        for (String abi : android.os.Build.SUPPORTED_ABIS) {
            if ("arm64-v8a".equals(abi)) arm64 = true;
        }
        if (!arm64) return false;
        try (InputStream in = c.getAssets().open("model.zip")) {
            return in != null;
        } catch (Exception e) {
            return false;
        }
    }

    public static File modelDir(Context c) {
        return new File(new File(c.getFilesDir(), "model"), "vosk-model-en-us-0.22-lgraph");
    }

    public void start(Context context, Callback callback) {
        start(context, callback, 0, 5000);
    }

    /** Unpacks (once) and loads the shared Vosk model. Blocking; call off the main thread. */
    static Model sharedModel(Context app) throws Exception {
        new VoskStt().prepareModel(app.getApplicationContext());
        synchronized (MODEL_LOCK) {
            if (model == null) {
                LibVosk.setLogLevel(LogLevel.WARNINGS);
                model = new Model(modelDir(app).getAbsolutePath());
            }
            return model;
        }
    }

    /**
     * @param ignoreUntil    SystemClock.uptimeMillis() before which audio is discarded.
     * @param onsetTimeoutMs how long to wait for speech to begin.
     */
    public void start(Context context, Callback callback, long ignoreUntil, long onsetTimeoutMs) {
        stop();
        this.ignoreUntil = ignoreUntil;
        this.onsetTimeoutMs = onsetTimeoutMs;
        cb = callback;
        running.set(true);
        final Context app = context.getApplicationContext();
        thread = new Thread(() -> run(app), "vosk-stt");
        thread.start();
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
        try {
            prepareModel(app);

            Model m;
            synchronized (MODEL_LOCK) {
                if (model == null) {
                    LibVosk.setLogLevel(LogLevel.WARNINGS);
                    model = new Model(modelDir(app).getAbsolutePath());
                }
                m = model;
            }
            if (!running.get()) return;
            post(cb::onReady);

            Recognizer rec = new Recognizer(m, 16000.0f);
            rec.setWords(false);
            recognizer = rec;

            AudioRecord ar = openRecorder();
            audio = ar;
            if (ar == null || ar.getState() != AudioRecord.STATE_INITIALIZED) {
                error("Couldn't open the microphone.");
                return;
            }
            preferHeadset(app, ar);
            enableEffects(ar);
            ar.startRecording();
            Log.i(TAG, "recording source=" + ar.getAudioSource() + " effects="
                    + (suppressor != null) + "/" + (echoCanceler != null) + "/" + (gainControl != null));

            byte[] buf = new byte[1600]; // 50 ms @ 16 kHz mono 16-bit
            ArrayDeque<byte[]> preRoll = new ArrayDeque<>();
            Endpointer ep = new Endpointer((int) Math.min(Integer.MAX_VALUE, onsetTimeoutMs), AmbientNoise.recent());
            // Vosk ends a segment at every ~0.5 s pause; keep collecting segments until the
            // speaker has really stopped, so "play X ... by Y" isn't cut after "X".
            StringBuilder said = new StringBuilder();

            while (running.get()) {
                int n = ar.read(buf, 0, buf.length);
                if (n <= 0) continue;
                if (android.os.SystemClock.uptimeMillis() < ignoreUntil) {
                    AudioLevel.set(0f);
                    continue;
                }
                double level = level(buf, n);
                boolean wasActive = ep.active();
                int event = ep.feed(level, Math.max(1, n / 32));
                AudioLevel.set(ep.displayLevel());

                if (!wasActive) {
                    if (event == Endpointer.ONSET) {
                        Log.i(TAG, "onset level=" + (int) level + " floor=" + (int) ep.floor());
                        preRoll.addLast(Arrays.copyOf(buf, n));
                        for (byte[] frame : preRoll) {
                            if (rec.acceptWaveForm(frame, frame.length)) {
                                append(said, text(rec.getResult(), "text"));
                            }
                        }
                        preRoll.clear();
                    } else {
                        preRoll.addLast(Arrays.copyOf(buf, n));
                        if (preRoll.size() > 20) preRoll.removeFirst();
                        if (event == Endpointer.TIMEOUT) break;
                    }
                } else {
                    if (rec.acceptWaveForm(buf, n)) {
                        append(said, text(rec.getResult(), "text"));
                    } else {
                        String partial = text(rec.getPartialResult(), "partial");
                        if (!partial.isEmpty()) {
                            final String p = (said.length() > 0 ? said + " " : "") + partial;
                            post(() -> {
                                if (cb != null) cb.onPartial(p);
                            });
                        }
                    }
                    if (event == Endpointer.END) break;
                }
            }
            AudioLevel.set(0f);
            boolean active = ep.active();

            if (active) append(said, text(rec.getFinalResult(), "text"));
            String result = said.toString().trim();
            Log.i(TAG, "final: '" + result + "' active=" + active);
            final String out = result;
            post(() -> {
                if (cb != null) cb.onFinal(out);
            });
        } catch (Throwable t) {
            Log.w(TAG, "recognition failed", t);
            error("Speech engine failed: " + t.getMessage());
        } finally {
            release();
        }
    }

    private AudioRecord openRecorder() {
        int min = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT);
        int bufSize = Math.max(min * 4, 64000);
        AudioRecord ar = build(MediaRecorder.AudioSource.VOICE_RECOGNITION, bufSize);
        if (ar == null || ar.getState() != AudioRecord.STATE_INITIALIZED) {
            if (ar != null) ar.release();
            ar = build(MediaRecorder.AudioSource.MIC, bufSize);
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

    private void preferHeadset(Context app, AudioRecord ar) {
        try {
            if (android.os.Build.VERSION.SDK_INT < 31) return;
            AudioManager am = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            AudioDeviceInfo dev = am.getCommunicationDevice();
            if (dev == null) return;
            int type = dev.getType();
            if (type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                    || type == AudioDeviceInfo.TYPE_BLE_HEADSET
                    || type == AudioDeviceInfo.TYPE_WIRED_HEADSET
                    || type == AudioDeviceInfo.TYPE_USB_HEADSET) {
                ar.setPreferredDevice(dev);
                Log.i(TAG, "preferred mic type=" + type);
            }
        } catch (Throwable t) {
            Log.w(TAG, "preferHeadset failed", t);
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
        } catch (Throwable t) {
            Log.w(TAG, "audio effects unavailable", t);
        }
    }

    private void release() {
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
        if (recognizer != null) {
            try {
                recognizer.close();
            } catch (Throwable ignored) {
            }
            recognizer = null;
        }
    }

    private void prepareModel(Context app) throws Exception {
        File dir = modelDir(app);
        if (new File(dir, "am/final.mdl").exists()) return;
        File parent = new File(app.getFilesDir(), "model");
        parent.mkdirs();
        File[] old = parent.listFiles();
        if (old != null) {
            for (File f : old) {
                if (f.isDirectory() && !f.getName().equals(dir.getName())) deleteRecursive(f);
            }
        }
        post(() -> {
            if (cb != null) cb.onPartial("Preparing speech model…");
        });
        long started = System.currentTimeMillis();
        try (ZipInputStream zis = new ZipInputStream(app.getAssets().open("model.zip"))) {
            ZipEntry entry;
            byte[] buf = new byte[65536];
            while ((entry = zis.getNextEntry()) != null) {
                File out = new File(parent, entry.getName());
                if (entry.isDirectory()) {
                    out.mkdirs();
                    continue;
                }
                File p = out.getParentFile();
                if (p != null) p.mkdirs();
                try (FileOutputStream fos = new FileOutputStream(out)) {
                    int n;
                    while ((n = zis.read(buf)) > 0) fos.write(buf, 0, n);
                }
            }
        }
        Log.i(TAG, "model unpacked in " + (System.currentTimeMillis() - started) + "ms");
    }

    private static void deleteRecursive(File f) {
        File[] children = f.listFiles();
        if (children != null) {
            for (File c : children) deleteRecursive(c);
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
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

    private static void append(StringBuilder out, String piece) {
        if (piece == null || piece.isEmpty()) return;
        if (out.length() > 0) out.append(' ');
        out.append(piece);
    }

    private static String text(String json, String key) {
        if (json == null) return "";
        try {
            return new JSONObject(json).optString(key, "").trim();
        } catch (Exception e) {
            return "";
        }
    }

    private void error(String message) {
        post(() -> {
            if (cb != null) cb.onError(message);
        });
    }

    private void post(Runnable r) {
        main.post(r);
    }
}
