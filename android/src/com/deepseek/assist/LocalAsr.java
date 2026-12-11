package com.deepseek.assist;

import android.content.Context;
import android.util.Log;

import com.k2fsa.sherpa.onnx.OfflineModelConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizerResult;
import com.k2fsa.sherpa.onnx.OfflineStream;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/**
 * Fully on-device speech recognition: NVIDIA Parakeet TDT 0.6B v2 (int8) running in
 * sherpa-onnx. No server, no account, no network. It is far more accurate than Vosk and
 * writes punctuation and capitals itself.
 *
 * The model ships in assets/asr (stored uncompressed) and is copied to app storage once,
 * so onnxruntime can memory-map it instead of holding a second copy in RAM.
 */
public final class LocalAsr {
    private static final String TAG = "LocalAsr";
    private static final String ASSET_DIR = "asr";
    private static final String[] FILES = {
            "encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt"};
    private static final String VERSION = "parakeet-tdt-0.6b-v2-int8";

    private static final Object LOCK = new Object();
    private static volatile OfflineRecognizer recognizer;
    private static final java.util.concurrent.atomic.AtomicBoolean loading =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    private static Boolean available;

    private LocalAsr() {
    }

    /** True when the model is bundled with this build. Cheap; does not load anything. */
    public static boolean available(Context c) {
        Boolean a = available;
        if (a != null) return a;
        boolean ok = false;
        try {
            String[] list = c.getAssets().list(ASSET_DIR);
            if (list != null) {
                int found = 0;
                for (String name : list) {
                    for (String want : FILES) if (want.equals(name)) found++;
                }
                ok = found == FILES.length;
            }
        } catch (Throwable ignored) {
        }
        available = ok;
        return ok;
    }

    /** Loads the model in the background so the first transcription doesn't wait for it. */
    public static void warmUp(Context c) {
        // Lock-free: callers include the UI thread, which must never wait on a model load.
        if (recognizer != null || !available(c)) return;
        if (!loading.compareAndSet(false, true)) return; // one loader at a time
        final Context app = c.getApplicationContext();
        new Thread(() -> {
            try {
                get(app);
            } catch (Throwable t) {
                Log.w(TAG, "warm-up failed", t);
            } finally {
                loading.set(false);
            }
        }, "asr-warmup").start();
    }

    /** True once the model is in memory (transcribe() won't have to load it). */
    public static boolean isLoaded() {
        return recognizer != null;
    }

    /** Loads the model now. Blocking. */
    public static void ensureLoaded(Context c) throws Exception {
        get(c.getApplicationContext());
    }

    /** Transcribes 16 kHz mono 16-bit PCM. Blocking; call off the main thread. */
    public static String transcribe(Context c, byte[] pcm) throws Exception {
        OfflineRecognizer rec = get(c.getApplicationContext());
        int n = pcm.length / 2;
        float[] samples = new float[n];
        for (int i = 0; i < n; i++) {
            short s = (short) ((pcm[2 * i] & 0xff) | (pcm[2 * i + 1] << 8));
            samples[i] = s / 32768f;
        }
        long t0 = System.currentTimeMillis();
        OfflineStream stream = rec.createStream();
        try {
            stream.acceptWaveform(samples, 16000);
            synchronized (LOCK) {
                rec.decode(stream);
            }
            OfflineRecognizerResult result = rec.getResult(stream);
            String text = result.getText() == null ? "" : result.getText().trim();
            Log.i(TAG, "decoded " + (n / 16) + "ms of audio in "
                    + (System.currentTimeMillis() - t0) + "ms: '" + text + "'");
            return text;
        } finally {
            stream.release();
        }
    }

    private static OfflineRecognizer get(Context app) throws Exception {
        synchronized (LOCK) {
            if (recognizer != null) return recognizer;
            long t0 = System.currentTimeMillis();
            File dir = prepare(app);
            OfflineModelConfig model = new OfflineModelConfig();
            model.getTransducer().setEncoder(new File(dir, "encoder.int8.onnx").getAbsolutePath());
            model.getTransducer().setDecoder(new File(dir, "decoder.int8.onnx").getAbsolutePath());
            model.getTransducer().setJoiner(new File(dir, "joiner.int8.onnx").getAbsolutePath());
            model.setTokens(new File(dir, "tokens.txt").getAbsolutePath());
            model.setModelType("nemo_transducer");
            model.setNumThreads(4);
            model.setProvider("cpu");
            model.setDebug(false);
            OfflineRecognizerConfig config = new OfflineRecognizerConfig();
            config.setModelConfig(model);
            config.setDecodingMethod("greedy_search");
            recognizer = new OfflineRecognizer(null, config);
            Log.i(TAG, "loaded " + VERSION + " in " + (System.currentTimeMillis() - t0) + "ms");
            return recognizer;
        }
    }

    /** Copies the model out of the APK once per version. */
    private static File prepare(Context app) throws Exception {
        File root = new File(app.getFilesDir(), "asr");
        File dir = new File(root, VERSION);
        File marker = new File(dir, ".complete");
        if (marker.isFile()) return dir;
        File[] old = root.listFiles();
        if (old != null) {
            for (File f : old) if (!f.getName().equals(VERSION)) deleteTree(f);
        }
        dir.mkdirs();
        long t0 = System.currentTimeMillis();
        byte[] buf = new byte[1 << 20];
        for (String name : FILES) {
            File out = new File(dir, name);
            try (InputStream in = app.getAssets().open(ASSET_DIR + "/" + name);
                 FileOutputStream fos = new FileOutputStream(out)) {
                int r;
                while ((r = in.read(buf)) > 0) fos.write(buf, 0, r);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        marker.createNewFile();
        Log.i(TAG, "model copied in " + (System.currentTimeMillis() - t0) + "ms");
        return dir;
    }

    private static void deleteTree(File f) {
        File[] children = f.listFiles();
        if (children != null) for (File c : children) deleteTree(c);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }
}
