package com.deepseek.assist;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.util.ArrayDeque;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Chunked TTS with an optional local ring-modulated robot voice. */
public final class Tts implements TextToSpeech.OnInitListener {
    public interface Listener {
        void onIdle();
    }

    private final Context app;
    private final TtsManager inbuilt;
    private final TextToSpeech tts;
    private final Prefs prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ArrayDeque<String> queue = new ArrayDeque<>();
    private final Map<String, CountDownLatch> synthWait = new ConcurrentHashMap<>();
    private volatile boolean ready;
    /** Sentences queued in the current generation that have not finished playing yet. */
    private final java.util.concurrent.atomic.AtomicInteger pending =
            new java.util.concurrent.atomic.AtomicInteger();
    private volatile int seq;
    private final java.util.concurrent.atomic.AtomicInteger generation =
            new java.util.concurrent.atomic.AtomicInteger();
    private volatile boolean stopped;
    private volatile AudioTrack track;
    private Thread worker;
    private Listener listener;

    public Tts(Context c) {
        app = c.getApplicationContext();
        prefs = new Prefs(app);
        inbuilt = TtsManager.get(app);
        TtsManager.setVolume(prefs.voiceVolume());
        tts = new TextToSpeech(app, this);
    }

    @Override
    public void onInit(int status) {
        if (status != TextToSpeech.SUCCESS) return;
        try {
            int res = tts.setLanguage(Locale.US);
            if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts.setLanguage(Locale.getDefault());
            }
            if (prefs.glados() && prefs.robotVoice()) {
                tts.setSpeechRate(0.9f);
                tts.setPitch(0.95f);
                try {
                    Voice chosen = null;
                    java.util.Set<Voice> voices = tts.getVoices();
                    if (voices != null) {
                        for (Voice voice : voices) {
                            String name = voice.getName().toLowerCase();
                            if (voice.getLocale().getLanguage().equals("en")
                                    && (name.contains("female") || name.contains("sfg")
                                    || name.contains("tpf"))) {
                                chosen = voice;
                                break;
                            }
                        }
                    }
                    if (chosen != null) tts.setVoice(chosen);
                } catch (Throwable ignored) {
                }
            } else {
                tts.setSpeechRate(1.03f);
                tts.setPitch(1.0f);
            }
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override
                public void onStart(String utteranceId) {
                }

                @Override
                public void onDone(String utteranceId) {
                    finished(utteranceId);
                }

                @Override
                public void onError(String utteranceId) {
                    finished(utteranceId);
                }
            });
            ready = true;
        } catch (Throwable ignored) {
        }
    }

    private void finished(String id) {
        if (id != null && id.startsWith("s")) {
            CountDownLatch latch = synthWait.remove(id);
            if (latch != null) latch.countDown();
            return;
        }
        // Utterance ids carry their generation ("u<gen>_<n>"); ignore ones from before a stop().
        if (id != null && id.startsWith("u")) {
            int bar = id.indexOf('_');
            try {
                int gen = Integer.parseInt(id.substring(1, bar));
                if (gen != generation.get()) return;
            } catch (Throwable ignored) {
            }
        }
        done(generation.get());
    }

    public void setListener(Listener l) {
        listener = l;
    }

    public boolean ready() {
        return ready;
    }

    public void speak(String text) {
        if (text == null || text.trim().isEmpty()) return;
        final String spoken = text.trim();
        // The generation only changes on stop(), so every sentence of one answer shares it and
        // the listener fires once, after the last sentence has really finished playing.
        final int gen = generation.get();
        if (inbuilt.isConfigured()) {
            pending.incrementAndGet();
            inbuilt.speak(spoken, played -> {
                if (gen != generation.get()) return;
                if (!played) android.util.Log.i("Tts", "inbuilt voice did not play");
                done(gen);
            });
            return;
        }
        if (prefs.glados() && prefs.robotVoice()) {
            synchronized (queue) {
                stopped = false;
                pending.incrementAndGet();
                queue.add(spoken);
                if (worker == null) {
                    worker = new Thread(this::loop, "robot-voice");
                    worker.start();
                }
            }
            return;
        }
        pending.incrementAndGet();
        if (!ready) {
            done(gen);
            return;
        }
        try {
            android.os.Bundle params = new android.os.Bundle();
            params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, prefs.voiceVolume());
            tts.speak(spoken, TextToSpeech.QUEUE_ADD, params, "u" + gen + "_" + (seq++));
        } catch (Throwable t) {
            done(gen);
        }
    }

    private void loop() {
        while (true) {
            String text;
            synchronized (queue) {
                if (stopped || queue.isEmpty()) {
                    worker = null;
                    return;
                }
                text = queue.poll();
            }
            int gen = generation.get();
            File wave = synthesize(text);
            if (wave != null && !stopped) {
                playRobot(wave);
                wave.delete();
                done(gen);
            } else if (!stopped) {
                fallback(text);
            }
        }
    }

    private File synthesize(String text) {
        if (!ready) return null;
        String id = "s" + (seq++);
        File file = new File(app.getCacheDir(), id + ".wav");
        CountDownLatch latch = new CountDownLatch(1);
        synthWait.put(id, latch);
        try {
            int result = tts.synthesizeToFile(text, null, file, id);
            if (result != TextToSpeech.SUCCESS) {
                synthWait.remove(id);
                return null;
            }
            boolean done = latch.await(25, TimeUnit.SECONDS);
            synthWait.remove(id);
            return done && file.length() > 44 ? file : null;
        } catch (Throwable t) {
            synthWait.remove(id);
            return null;
        }
    }

    private void fallback(String text) {
        android.util.Log.i("Tts", "fallback: " + text);
        try {
            android.os.Bundle params = new android.os.Bundle();
            params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, prefs.voiceVolume());
            tts.speak(text, TextToSpeech.QUEUE_ADD, params, "u" + generation.get() + "_" + (seq++));
        } catch (Throwable t) {
            done(generation.get());
        }
    }

    private void playRobot(File file) {
        try {
            byte[] wave = read(file);
            if (wave.length < 44) return;
            int sampleRate = 22050;
            int channels = 1;
            int bits = 16;
            int dataStart = 44;
            int dataLength = wave.length - 44;
            for (int i = 12; i + 8 < wave.length; ) {
                String chunk = new String(wave, i, 4, "US-ASCII");
                int size = readInt(wave, i + 4);
                if (chunk.equals("fmt ") && i + 16 < wave.length) {
                    channels = readShort(wave, i + 10);
                    sampleRate = readInt(wave, i + 12);
                    bits = readShort(wave, i + 22);
                } else if (chunk.equals("data")) {
                    dataStart = i + 8;
                    dataLength = Math.min(size, wave.length - dataStart);
                    break;
                }
                i += 8 + size + (size & 1);
            }
            if (bits != 16) return;
            int frames = dataLength / 2;
            short[] pcm = new short[frames];
            double phase = 0;
            double step = 2 * Math.PI * 42 / sampleRate;
            float lp = 0;
            for (int i = 0; i < frames; i++) {
                short sample = (short) ((wave[dataStart + i * 2] & 0xff)
                        | (wave[dataStart + i * 2 + 1] << 8));
                float filtered = lp + 0.35f * (sample - lp);
                lp = filtered;
                float mod = 0.82f + 0.18f * (float) Math.sin(phase);
                phase += step;
                if (phase > Math.PI * 2) phase -= Math.PI * 2;
                pcm[i] = (short) Math.max(-32768, Math.min(32767, filtered * mod));
            }
            int channelMask = channels == 2 ? AudioFormat.CHANNEL_OUT_STEREO : AudioFormat.CHANNEL_OUT_MONO;
            int min = AudioTrack.getMinBufferSize(sampleRate, channelMask, AudioFormat.ENCODING_PCM_16BIT);
            AudioTrack player = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build())
                    .setAudioFormat(new AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(channelMask)
                            .build())
                    .setBufferSizeInBytes(Math.max(min, 16384))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build();
            track = player;
            player.play();
            int written = 0;
            while (written < pcm.length && !stopped) {
                int count = Math.min(4096, pcm.length - written);
                player.write(pcm, written, count);
                written += count;
            }
            try {
                player.stop();
            } catch (Throwable ignored) {
            }
            player.release();
            track = null;
        } catch (Throwable ignored) {
        }
    }

    private static byte[] read(File file) throws Exception {
        try (FileInputStream in = new FileInputStream(file);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[16384];
            int count;
            while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
            return out.toByteArray();
        }
    }

    private static int readInt(byte[] data, int at) {
        return (data[at] & 0xff) | ((data[at + 1] & 0xff) << 8)
                | ((data[at + 2] & 0xff) << 16) | ((data[at + 3] & 0xff) << 24);
    }

    private static int readShort(byte[] data, int at) {
        return (data[at] & 0xff) | ((data[at + 1] & 0xff) << 8);
    }

    /**
     * Silences everything. Deliberately does NOT fire the idle listener: callers that stop
     * speech manage their own state, and a stray "idle" here used to reopen the microphone
     * right on top of the next answer.
     */
    public void stop() {
        stopped = true;
        generation.incrementAndGet();
        pending.set(0);
        synchronized (queue) {
            queue.clear();
        }
        for (CountDownLatch latch : synthWait.values()) latch.countDown();
        synthWait.clear();
        AudioTrack player = track;
        if (player != null) {
            try {
                player.stop();
            } catch (Throwable ignored) {
            }
            try {
                player.release();
            } catch (Throwable ignored) {
            }
            track = null;
        }
        try {
            inbuilt.stop();
        } catch (Throwable ignored) {
        }
        try {
            tts.stop();
        } catch (Throwable ignored) {
        }
    }

    public boolean isSpeaking() {
        return pending.get() > 0;
    }

    public void shutdown() {
        stop();
        try {
            inbuilt.stop();
        } catch (Throwable ignored) {
        }
        try {
            tts.shutdown();
        } catch (Throwable ignored) {
        }
    }

    private void done(int gen) {
        if (gen != generation.get()) return;
        int left = pending.decrementAndGet();
        if (left > 0) return;
        pending.set(0);
        main.post(() -> {
            // Skip if speech was stopped, or more was queued, after this was posted.
            if (gen != generation.get() || pending.get() > 0) return;
            final Listener l = listener;
            if (l != null) l.onIdle();
        });
    }
}
