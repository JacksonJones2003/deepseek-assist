package com.deepseek.assist;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Writes adb test results to Download/DeepSeekAssist/<name> (readable over adb), because Vivo
 * sometimes drops all of this app's log lines. Owner builds only.
 */
final class TestReport {
    private TestReport() {
    }

    static void write(Context c, String name, String text) {
        writeBytes(c, name, "text/plain", text.getBytes(StandardCharsets.UTF_8));
    }

    /** 16 kHz mono 16-bit PCM as a WAV file in Download/DeepSeekAssist. */
    static void writeWav(Context c, String name, byte[] pcm) {
        java.nio.ByteBuffer h = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        h.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(36 + pcm.length).put("WAVE".getBytes(StandardCharsets.US_ASCII));
        h.put("fmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16).putShort((short) 1).putShort((short) 1)
                .putInt(16000).putInt(32000).putShort((short) 2).putShort((short) 16);
        h.put("data".getBytes(StandardCharsets.US_ASCII)).putInt(pcm.length);
        byte[] all = new byte[44 + pcm.length];
        System.arraycopy(h.array(), 0, all, 0, 44);
        System.arraycopy(pcm, 0, all, 44, pcm.length);
        writeBytes(c, name, "audio/wav", all);
    }

    static void writeBytes(Context c, String name, String mime, byte[] data) {
        if (!BuildConfig.OWNER_BUILD) return;
        try {
            ContentResolver cr = c.getContentResolver();
            Uri collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
            String dir = Environment.DIRECTORY_DOWNLOADS + "/DeepSeekAssist/";
            Uri uri = null;
            try (Cursor cur = cr.query(collection, new String[]{MediaStore.MediaColumns._ID},
                    MediaStore.MediaColumns.DISPLAY_NAME + "=? AND " + MediaStore.MediaColumns.RELATIVE_PATH + "=?",
                    new String[]{name, dir}, null)) {
                if (cur != null && cur.moveToFirst()) {
                    uri = Uri.withAppendedPath(collection, Long.toString(cur.getLong(0)));
                }
            }
            if (uri == null) {
                ContentValues v = new ContentValues();
                v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, dir);
                uri = cr.insert(collection, v);
            }
            if (uri == null) return;
            try (OutputStream os = cr.openOutputStream(uri, "wt")) {
                if (os != null) os.write(data);
            }
        } catch (Throwable t) {
            android.util.Log.w("TestReport", "couldn't write " + name, t);
        }
    }
}
