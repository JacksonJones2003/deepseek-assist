package com.deepseek.assist;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.MediaPlayer;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayDeque;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Plays answers through the fan GLaDOS voice generator at glados.c-net.org. */
public final class GladosVoice {
    public interface Callback {
        void onDone(boolean played);
    }

    private static final String ENDPOINT = "https://glados.c-net.org/generate?text=";

    private final Context context;
    private final ArrayDeque<Item> queue = new ArrayDeque<>();
    private Thread worker;
    private volatile boolean stopped;
    private volatile MediaPlayer player;

    private static final class Item {
        final String text;
        final Callback callback;

        Item(String text, Callback callback) {
            this.text = text;
            this.callback = callback;
        }
    }

    public GladosVoice(Context context) {
        this.context = context.getApplicationContext();
    }

    public void speak(String text, Callback callback) {
        if (text == null || text.trim().isEmpty()) {
            callback.onDone(false);
            return;
        }
        synchronized (queue) {
            stopped = false;
            queue.add(new Item(text.trim(), callback));
            if (worker == null) {
                worker = new Thread(this::loop, "glados-voice");
                worker.start();
            }
        }
    }

    public void stop() {
        stopped = true;
        synchronized (queue) {
            for (Item item : queue) item.callback.onDone(false);
            queue.clear();
            worker = null;
        }
        MediaPlayer current = player;
        if (current != null) {
            try {
                current.stop();
            } catch (Throwable ignored) {
            }
            try {
                current.release();
            } catch (Throwable ignored) {
            }
            player = null;
        }
    }

    private void loop() {
        while (true) {
            Item item;
            synchronized (queue) {
                if (stopped || queue.isEmpty()) {
                    worker = null;
                    return;
                }
                item = queue.poll();
            }
            File file = fetch(item.text);
            boolean played = false;
            if (file != null && !stopped) {
                played = play(file);
                file.delete();
            }
            item.callback.onDone(played);
        }
    }

    private File fetch(String text) {
        String clipped = text.length() > 250 ? text.substring(0, 250) : text;
        for (int attempt = 0; attempt < 5 && !stopped; attempt++) {
            HttpURLConnection connection = null;
            try {
                URL url = new URL(ENDPOINT + URLEncoder.encode(clipped, "UTF-8"));
                connection = (HttpURLConnection) url.openConnection();
                connection.setConnectTimeout(15000);
                connection.setReadTimeout(90000);
                connection.setInstanceFollowRedirects(true);
                int code = connection.getResponseCode();
                if (code == 200) {
                    byte[] data = read(connection.getInputStream());
                    if (data.length > 44 && data[0] == 'R' && data[1] == 'I'
                            && data[2] == 'F' && data[3] == 'F') {
                        File file = File.createTempFile("glados", ".wav", context.getCacheDir());
                        try (FileOutputStream out = new FileOutputStream(file)) {
                            out.write(data);
                        }
                        return file;
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                if (connection != null) connection.disconnect();
            }
            try {
                Thread.sleep(4000);
            } catch (InterruptedException e) {
                return null;
            }
        }
        return null;
    }

    private byte[] read(InputStream stream) throws Exception {
        try (InputStream in = stream; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[16384];
            int count;
            while ((count = in.read(buffer)) != -1 && out.size() < 4 * 1024 * 1024) {
                out.write(buffer, 0, count);
            }
            return out.toByteArray();
        }
    }

    private boolean play(File file) {
        MediaPlayer mp = new MediaPlayer();
        player = mp;
        final CountDownLatch latch = new CountDownLatch(1);
        try {
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build());
            mp.setDataSource(file.getAbsolutePath());
            mp.setOnCompletionListener(p -> latch.countDown());
            mp.setOnErrorListener((p, what, extra) -> {
                latch.countDown();
                return true;
            });
            mp.prepare();
            mp.start();
            latch.await(90, TimeUnit.SECONDS);
            return true;
        } catch (Throwable t) {
            return false;
        } finally {
            try {
                mp.release();
            } catch (Throwable ignored) {
            }
            player = null;
        }
    }
}
