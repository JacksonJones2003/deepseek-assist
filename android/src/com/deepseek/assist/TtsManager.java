package com.deepseek.assist;

import android.content.Context;
import android.content.res.AssetManager;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.util.Log;

import com.k2fsa.sherpa.onnx.GeneratedAudio;
import com.k2fsa.sherpa.onnx.OfflineTts;
import com.k2fsa.sherpa.onnx.OfflineTtsConfig;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayDeque;

/** In-app offline TTS. Loads tts/voice.onnx + tts/tokens.txt + tts/espeak-ng-data from assets. */
public final class TtsManager {
    public interface Callback {
        void onDone(boolean played);
    }

    private static final String TAG = "TtsManager";
    private static final String MODEL = "tts/voice.onnx";
    private static final String TOKENS = "tts/tokens.txt";
    private static final String ESPEAK = "tts/espeak-ng-data";

    private static volatile TtsManager instance;

    private final Context context;
    private final ArrayDeque<Item> queue = new ArrayDeque<>();
    private volatile boolean ready;
    private volatile boolean failed;
    private int generation; // guarded by queue
    private final Object trackLock = new Object();
    private OfflineTts engine;
    private Thread worker; // guarded by queue
    private Thread initThread;
    private volatile AudioTrack track;
    private static volatile float volume = 0.7f;

    public static void setVolume(float value) {
        volume = Math.max(0f, Math.min(1f, value));
    }

    private static final class Item {
        final String text;
        final Callback callback;
        final int generation;

        Item(String text, Callback callback, int generation) {
            this.text = text;
            this.callback = callback;
            this.generation = generation;
        }
    }

    private TtsManager(Context context) {
        this.context = context.getApplicationContext();
        init();
    }

    public static TtsManager get(Context context) {
        if (instance == null) {
            synchronized (TtsManager.class) {
                if (instance == null) instance = new TtsManager(context);
            }
        }
        return instance;
    }

    public boolean hasAssets() {
        try {
            AssetManager assets = context.getAssets();
            String[] files = assets.list("tts");
            if (files == null) return false;
            boolean model = false;
            boolean tokens = false;
            for (String name : files) {
                if (name.equals("voice.onnx")) model = true;
                if (name.equals("tokens.txt")) tokens = true;
            }
            return model && tokens;
        } catch (Throwable t) {
            return false;
        }
    }

    public boolean isConfigured() {
        return hasAssets();
    }

    public boolean isReady() {
        return ready;
    }

    public int sampleRate() {
        return engine != null ? engine.sampleRate() : 22050;
    }

    private void debug(String message) {
        try {
            File file = new File(context.getExternalFilesDir(null), "tts-debug.log");
            try (FileOutputStream out = new FileOutputStream(file, true)) {
                out.write((new java.util.Date() + " " + message + "\n").getBytes("UTF-8"));
            }
        } catch (Throwable ignored) {
        }
    }

    private void init() {
        initThread = new Thread(() -> {
            debug("init start");
            try {
                VoiceStore.Voice voice = new VoiceStore(context).selected();
                File model;
                File tokens;
                File espeak;
                if (!VoiceStore.BUNDLED.equals(voice.id)) {
                    model = voice.model;
                    tokens = voice.tokens;
                    espeak = voice.espeak != null && new File(voice.espeak, "phondata").isFile()
                            ? voice.espeak : sharedEspeak();
                    debug("voice " + voice.label + " " + model);
                } else {
                    File base = new File(context.getFilesDir(), "tts");
                    Prefs prefs = new Prefs(context);
                    if (!"amy-low-1".equals(prefs.ttsVersion())) {
                        deleteTree(base);
                        prefs.setTtsVersion("amy-low-1");
                    }
                    model = new File(base, "voice.onnx");
                    tokens = new File(base, "tokens.txt");
                    espeak = sharedEspeak();
                    copyAsset("tts/voice.onnx", model);
                    debug("model copied " + model.length());
                    copyAsset("tts/tokens.txt", tokens);
                    debug("bundled voice");
                }
                OfflineTtsConfig config = new OfflineTtsConfig();
                config.getModel().getVits().setModel(model.getAbsolutePath());
                config.getModel().getVits().setTokens(tokens.getAbsolutePath());
                config.getModel().getVits().setDataDir(espeak.getAbsolutePath());
                config.getModel().setNumThreads(2);
                try {
                    engine = new OfflineTts(null, config);
                } catch (Throwable noAssets) {
                    engine = new OfflineTts(context.getAssets(), config);
                }
                ready = true;
                Log.i(TAG, "loaded " + MODEL + " @" + engine.sampleRate());
            } catch (Throwable t) {
                failed = true;
                debug("init failed " + t);
                Log.e(TAG, "init failed", t);
            }
        }, "tts-init");
        initThread.start();
    }

    private File sharedEspeak() {
        File espeak = new File(context.getFilesDir(), "tts/espeak-ng-data");
        if (!new File(espeak, "phondata").isFile()) {
            copyAssets("tts/espeak-ng-data", espeak);
        }
        return espeak;
    }

    public void reload() {
        stop();
        try {
            if (engine != null) engine.release();
        } catch (Throwable ignored) {
        }
        engine = null;
        ready = false;
        failed = false;
        init();
    }

    private void deleteTree(File file) {
        if (file == null || !file.exists()) return;
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) deleteTree(child);
        }
        file.delete();
    }

    private void copyAsset(String assetPath, File target) {
        if (target.isFile() && target.length() > 0) return;
        try {
            target.getParentFile().mkdirs();
            try (InputStream in = context.getAssets().open(assetPath);
                 FileOutputStream out = new FileOutputStream(target)) {
                byte[] buffer = new byte[65536];
                int count;
                while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
            }
        } catch (Throwable t) {
            Log.e(TAG, "copy failed " + assetPath, t);
        }
    }

    private void copyAssets(String assetPath, File target) {
        try {
            String[] children = context.getAssets().list(assetPath);
            if (children == null || children.length == 0) {
                copyAsset(assetPath, target);
                return;
            }
            target.mkdirs();
            for (String child : children) {
                copyAssets(assetPath + "/" + child, new File(target, child));
            }
        } catch (Throwable t) {
            Log.e(TAG, "asset dir failed " + assetPath, t);
        }
    }

    public void speak(String text) {
        speak(text, null);
    }

    /**
     * Queues a sentence. Items are played strictly in order by one persistent worker, so a
     * stop() followed by new speech can never leave two workers playing over each other.
     */
    public void speak(String text, Callback callback) {
        if (text == null || text.trim().isEmpty()) {
            if (callback != null) callback.onDone(false);
            return;
        }
        synchronized (queue) {
            queue.add(new Item(text.trim(), callback, generation));
            if (worker == null) {
                worker = new Thread(this::loop, "tts-worker");
                worker.setDaemon(true);
                worker.start();
            }
            queue.notifyAll();
        }
    }

    /** Drops everything queued and cuts the sentence that is playing. */
    public void stop() {
        java.util.List<Item> dropped;
        synchronized (queue) {
            generation++;
            dropped = new java.util.ArrayList<>(queue);
            queue.clear();
            queue.notifyAll();
        }
        for (Item item : dropped) {
            if (item.callback != null) item.callback.onDone(false);
        }
        synchronized (trackLock) {
            AudioTrack current = track;
            if (current != null) {
                try {
                    current.pause();
                    current.flush();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private int currentGeneration() {
        synchronized (queue) {
            return generation;
        }
    }

    private void loop() {
        while (true) {
            Item item;
            synchronized (queue) {
                while (queue.isEmpty()) {
                    try {
                        queue.wait();
                    } catch (InterruptedException e) {
                        return;
                    }
                }
                item = queue.poll();
            }
            boolean played = false;
            if (item.generation == currentGeneration() && waitForEngine(item.generation)) {
                try {
                    GeneratedAudio audio = engine.generate(item.text, 0, 1.0f);
                    if (item.generation == currentGeneration()) {
                        played = play(audio, item.generation);
                    }
                } catch (Throwable t) {
                    Log.e(TAG, "generate failed", t);
                }
            }
            if (item.callback != null) {
                try {
                    item.callback.onDone(played);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private boolean waitForEngine(int gen) {
        for (int i = 0; i < 600 && gen == currentGeneration(); i++) {
            if (ready) return true;
            if (failed) return false;
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                return false;
            }
        }
        return ready;
    }

    /**
     * Plays one sentence and returns only once it has actually been heard. Waiting for the
     * playback head (instead of releasing right after the last write) keeps the end of each
     * sentence from being cut off and keeps the "done" signal honest, so the microphone is
     * never reopened while the voice is still coming out of the speaker.
     */
    private boolean play(GeneratedAudio audio, int gen) {
        float[] samples = audio.getSamples();
        int rate = sampleRate();
        if (samples == null || samples.length == 0 || rate <= 0) return false;
        int min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_FLOAT);
        AudioTrack player = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build())
                .setAudioFormat(new AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                        .setSampleRate(rate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build())
                .setBufferSizeInBytes(Math.max(min, 16384))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build();
        synchronized (trackLock) {
            track = player;
        }
        try {
            player.setVolume(volume);
            player.play();
            int written = 0;
            while (written < samples.length && gen == currentGeneration()) {
                int count = Math.min(2048, samples.length - written);
                int n = player.write(samples, written, count, AudioTrack.WRITE_BLOCKING);
                if (n <= 0) break;
                written += n;
            }
            if (gen != currentGeneration()) return false;
            long deadline = System.currentTimeMillis()
                    + (samples.length * 1000L) / rate + 1500;
            while (gen == currentGeneration() && System.currentTimeMillis() < deadline) {
                int head = player.getPlaybackHeadPosition();
                if (head >= written) break;
                try {
                    Thread.sleep(15);
                } catch (InterruptedException e) {
                    break;
                }
            }
            return gen == currentGeneration();
        } catch (Throwable t) {
            Log.e(TAG, "playback failed", t);
            return false;
        } finally {
            synchronized (trackLock) {
                track = null;
                try {
                    player.stop();
                } catch (Throwable ignored) {
                }
                player.release();
            }
        }
    }
}
