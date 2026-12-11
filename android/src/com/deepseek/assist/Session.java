package com.deepseek.assist;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/** In-memory conversation, persisted as JSON so the sheet can be reopened. */
public final class Session {
    private static final Object LOCK = new Object();
    private static final int MAX = 40;

    private static List<JSONObject> messages;
    private static File file;

    private Session() {
    }

    public static List<JSONObject> messages(Context c) {
        synchronized (LOCK) {
            ensure(c);
            return messages;
        }
    }

    public static List<JSONObject> snapshot(Context c) {
        synchronized (LOCK) {
            ensure(c);
            return new ArrayList<>(messages);
        }
    }

    public static void save(Context c) {
        synchronized (LOCK) {
            ensure(c);
            try {
                JSONArray arr = new JSONArray();
                int start = Math.max(0, messages.size() - MAX);
                for (int i = start; i < messages.size(); i++) {
                    arr.put(messages.get(i));
                }
                try (FileOutputStream fos = new FileOutputStream(file)) {
                    fos.write(arr.toString().getBytes(StandardCharsets.UTF_8));
                }
            } catch (Exception ignored) {
            }
        }
    }

    public static void clear(Context c) {
        synchronized (LOCK) {
            ensure(c);
            messages.clear();
            save(c);
        }
    }

    public static String lastAssistant(Context c) {
        synchronized (LOCK) {
            ensure(c);
            for (int i = messages.size() - 1; i >= 0; i--) {
                JSONObject m = messages.get(i);
                if ("assistant".equals(m.optString("role"))) {
                    String t = m.optString("content", "");
                    if (!t.isEmpty()) return t;
                }
            }
            return null;
        }
    }

    /** User/assistant turns as a readable transcript, trimmed to the newest maxChars. */
    public static String transcript(Context c, int maxChars) {
        synchronized (LOCK) {
            ensure(c);
            List<String> lines = new ArrayList<>();
            for (JSONObject m : messages) {
                String role = m.optString("role");
                String content = m.optString("content", "").trim();
                if (content.isEmpty()) continue;
                if ("user".equals(role)) lines.add("User: " + content);
                else if ("assistant".equals(role)) lines.add("Assistant: " + content);
            }
            StringBuilder sb = new StringBuilder();
            for (int i = lines.size() - 1; i >= 0; i--) {
                String block = lines.get(i) + "\n\n";
                if (sb.length() + block.length() > maxChars) break;
                sb.insert(0, block);
            }
            return sb.toString().trim();
        }
    }

    public static String lastUser(Context c) {
        synchronized (LOCK) {
            ensure(c);
            for (int i = messages.size() - 1; i >= 0; i--) {
                JSONObject m = messages.get(i);
                if ("user".equals(m.optString("role"))) {
                    String t = m.optString("content", "");
                    if (!t.isEmpty()) return t;
                }
            }
            return null;
        }
    }

    private static void ensure(Context c) {
        if (messages != null) return;
        file = new File(c.getApplicationContext().getFilesDir(), "session.json");
        messages = new ArrayList<>();
        try {
            if (file.exists()) {
                String json = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
                JSONArray arr = new JSONArray(json);
                for (int i = 0; i < arr.length(); i++) {
                    messages.add(arr.getJSONObject(i));
                }
            }
        } catch (Exception ignored) {
        }
    }
}
