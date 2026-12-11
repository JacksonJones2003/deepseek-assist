package com.deepseek.assist;

import android.content.Context;

import java.io.ByteArrayOutputStream;

/**
 * Debug aid (owner builds only, off by default): records what the "Gladys" listener hears into
 * 30 s WAV files in Download/DeepSeekAssist (8 rotating slots = the last 4 minutes), so missed
 * wake words can be analysed. Switched on over adb (WAKE_RECORD) and off again after 10 minutes.
 */
final class WakeRecorder {
    private static final int SLOT_BYTES = 30 * 32000;
    private static final int SLOTS = 8;
    private static final long MAX_ON_MS = 10 * 60 * 1000;

    private final Context app;
    private final ByteArrayOutputStream buf = new ByteArrayOutputStream();
    private long slotStart = System.currentTimeMillis();

    private WakeRecorder(Context app) {
        this.app = app;
    }

    static WakeRecorder ifEnabled(Context c) {
        if (!BuildConfig.OWNER_BUILD) return null;
        long since = c.getSharedPreferences("assist", Context.MODE_PRIVATE).getLong("wake_record_since", 0);
        if (since == 0 || System.currentTimeMillis() - since > MAX_ON_MS) return null;
        return new WakeRecorder(c.getApplicationContext());
    }

    static void setEnabled(Context c, boolean on) {
        c.getSharedPreferences("assist", Context.MODE_PRIVATE).edit()
                .putLong("wake_record_since", on ? System.currentTimeMillis() : 0).apply();
    }

    void add(byte[] b, int n) {
        buf.write(b, 0, n);
        if (buf.size() >= SLOT_BYTES) flush();
    }

    /** Writes the current audio to the next slot, with its start time in the index. */
    void flush() {
        if (buf.size() < 32000) return; // under a second: not worth a file
        final byte[] pcm = buf.toByteArray();
        final long start = slotStart;
        buf.reset();
        slotStart = System.currentTimeMillis();
        new Thread(() -> {
            android.content.SharedPreferences sp = app.getSharedPreferences("assist", Context.MODE_PRIVATE);
            int slot = sp.getInt("wake_record_slot", 0) % SLOTS + 1;
            sp.edit().putInt("wake_record_slot", slot).apply();
            String name = "wake-audio-" + slot + ".wav";
            TestReport.writeWav(app, name, pcm);
            String stamp = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(new java.util.Date(start));
            String index = sp.getString("wake_record_index", "");
            index = (name + " starts " + stamp + " (" + (pcm.length / 32000) + " s)\n" + index);
            String[] lines = index.split("\n");
            StringBuilder trimmed = new StringBuilder();
            for (int i = 0; i < Math.min(lines.length, 16); i++) trimmed.append(lines[i]).append('\n');
            sp.edit().putString("wake_record_index", trimmed.toString()).apply();
            TestReport.write(app, "wake-audio-index.txt", trimmed.toString());
        }, "wake-recorder").start();
    }
}
