package com.deepseek.assist;

import android.content.Context;
import android.graphics.Bitmap;
import android.util.Base64;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Answers questions about a circled part of the screen.
 *
 * Groq first: its Llama 4 vision models are free with the same Groq key the app already uses
 * for speech, and the free tier has daily limits rather than "model overloaded" rejections.
 * Gemini (if a key is set) is the fallback. The model is picked from Groq's live model list,
 * so a renamed or retired model doesn't break the feature.
 */
public final class VisionClient {
    public interface Callback {
        void onResult(String text);
    }

    private static final String TAG = "VisionClient";
    private static volatile String groqModel;

    private VisionClient() {
    }

    public static void ask(Context context, Bitmap image, String prompt, Callback callback) {
        Context app = context.getApplicationContext();
        new Thread(() -> callback.onResult(plain(request(app, image, prompt))), "vision").start();
    }

    /** The panel shows plain text, so drop markdown emphasis and headings the models add. */
    static String plain(String text) {
        if (text == null) return "";
        return text.replace("**", "").replace("__", "")
                .replaceAll("(?m)^#{1,6}\\s*", "")
                .replaceAll("(?m)^\\s*[-*]\\s+", "• ")
                .trim();
    }

    private static String request(Context c, Bitmap image, String prompt) {
        Prefs prefs = new Prefs(c);
        String jpeg;
        try {
            jpeg = encode(image);
        } catch (Throwable t) {
            return "Couldn't prepare the image: " + t.getMessage();
        }
        String groqKey = groqKey(prefs);
        String groqError = null;
        if (!groqKey.isEmpty()) {
            try {
                String answer = groq(groqKey, jpeg, prompt);
                if (!answer.isEmpty()) return answer;
                groqError = "Groq returned an empty answer.";
            } catch (Throwable t) {
                groqError = t.getMessage();
                Log.w(TAG, "groq failed: " + groqError);
            }
        }
        if (!prefs.apiKey().isEmpty()) {
            try {
                String answer = deepseek(prefs, jpeg, prompt);
                if (!answer.isEmpty()) return answer;
            } catch (Throwable t) {
                Log.w(TAG, "deepseek failed: " + t.getMessage());
                if (groqError == null) groqError = t.getMessage();
            }
        }
        String geminiKey = prefs.geminiKey();
        if (geminiKey != null && !geminiKey.trim().isEmpty()) {
            final String[] out = {null};
            GeminiVision.askSync(c, image, prompt, text -> out[0] = text);
            if (out[0] != null && !out[0].startsWith("Gemini") && !out[0].startsWith("Add a Gemini")) {
                return out[0];
            }
            if (groqError == null) return out[0];
        }
        if (groqKey.isEmpty()) {
            return "Add a free Groq key in Settings → Speech-to-text (console.groq.com) to ask "
                    + "about the selection, or tap Lens to search it.";
        }
        return "Couldn't read the selection right now (" + groqError + "). Tap Lens to search it instead.";
    }

    /** DeepSeek itself (same account as the assistant), with the image as an image_url part. */
    private static String deepseek(Prefs prefs, String jpeg, String prompt) throws Exception {
        JSONArray content = new JSONArray()
                .put(new JSONObject().put("type", "text").put("text", prompt))
                .put(new JSONObject().put("type", "image_url").put("image_url",
                        new JSONObject().put("url", "data:image/jpeg;base64," + jpeg)));
        JSONObject body = new JSONObject()
                .put("model", prefs.model())
                .put("stream", false)
                .put("max_tokens", 700)
                .put("thinking", new JSONObject().put("type", "disabled"))
                .put("messages", new JSONArray()
                        .put(new JSONObject().put("role", "system").put("content", SYSTEM))
                        .put(new JSONObject().put("role", "user").put("content", content)));
        HttpURLConnection c = (HttpURLConnection) new URL("https://api.deepseek.com/chat/completions").openConnection();
        try {
            c.setConnectTimeout(10000);
            c.setReadTimeout(45000);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            if (prefs.harnessAuth()) {
                c.setRequestProperty("x-dsh-auth-token", prefs.apiKey());
            } else {
                c.setRequestProperty("Authorization", "Bearer " + prefs.apiKey());
            }
            byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
            c.setFixedLengthStreamingMode(bytes.length);
            try (OutputStream os = c.getOutputStream()) {
                os.write(bytes);
            }
            int code = c.getResponseCode();
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            if (in != null) {
                byte[] b = new byte[8192];
                int n;
                while ((n = in.read(b)) > 0) buf.write(b, 0, n);
            }
            String text = buf.toString("UTF-8");
            if (code >= 400) {
                throw new IllegalStateException("HTTP " + code + ": "
                        + text.replaceAll("\\s+", " ").substring(0, Math.min(200, text.length())));
            }
            JSONArray choices = new JSONObject(text).optJSONArray("choices");
            if (choices == null || choices.length() == 0) return "";
            Log.i(TAG, "answered by deepseek " + prefs.model());
            return choices.getJSONObject(0).getJSONObject("message").optString("content", "").trim();
        } finally {
            c.disconnect();
        }
    }

    /** adb test hook: runs one provider ("groq", "deepseek", "gemini") and logs the outcome. */
    static String testProvider(Context c, Bitmap image, String provider) {
        Prefs prefs = new Prefs(c);
        try {
            String jpeg = encode(image);
            String prompt = "What is in this image? One sentence.";
            switch (provider) {
                case "groq": return groq(groqKey(prefs), jpeg, prompt);
                case "deepseek": return deepseek(prefs, jpeg, prompt);
                default:
                    final String[] out = {null};
                    GeminiVision.askSync(c, image, prompt, t -> out[0] = t);
                    return out[0];
            }
        } catch (Throwable t) {
            return "FAILED: " + t.getMessage();
        }
    }

    private static final String SYSTEM = "You are looking at part of the user's phone screen that they "
            + "circled. Identify what it shows (objects, text, products, places, UI) and answer the "
            + "user's question helpfully and concisely in plain text.";

    /** The speech-to-text key, when that key is a Groq key. */
    private static String groqKey(Prefs prefs) {
        String base = prefs.sttBase();
        String key = prefs.sttKey();
        if (key == null || key.isEmpty()) return "";
        return base != null && base.contains("groq.com") ? key : (key.startsWith("gsk_") ? key : "");
    }

    private static String encode(Bitmap source) throws Exception {
        Bitmap bitmap = source;
        int max = Math.max(source.getWidth(), source.getHeight());
        if (max > 1280) {
            float scale = 1280f / max;
            bitmap = Bitmap.createScaledBitmap(source, Math.max(1, Math.round(source.getWidth() * scale)),
                    Math.max(1, Math.round(source.getHeight() * scale)), true);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        bitmap.compress(Bitmap.CompressFormat.JPEG, 88, out);
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
    }

    private static String groq(String key, String jpeg, String prompt) throws Exception {
        String model = groqModel;
        if (model == null) {
            model = pickGroqModel(key);
            groqModel = model;
        }
        JSONArray content = new JSONArray()
                .put(new JSONObject().put("type", "text").put("text", prompt))
                .put(new JSONObject().put("type", "image_url").put("image_url",
                        new JSONObject().put("url", "data:image/jpeg;base64," + jpeg)));
        JSONObject body = new JSONObject()
                .put("model", model)
                .put("temperature", 0.3)
                .put("max_completion_tokens", 700)
                .put("messages", new JSONArray()
                        .put(new JSONObject().put("role", "system").put("content", SYSTEM))
                        .put(new JSONObject().put("role", "user").put("content", content)));
        String raw = http("https://api.groq.com/openai/v1/chat/completions", key, body.toString());
        JSONObject o = new JSONObject(raw);
        JSONArray choices = o.optJSONArray("choices");
        if (choices == null || choices.length() == 0) return "";
        Log.i(TAG, "answered by groq " + model);
        return choices.getJSONObject(0).getJSONObject("message").optString("content", "").trim();
    }

    /** Prefers Llama 4 Scout (fast, generous free limits), then Maverick, then any vision model. */
    private static String pickGroqModel(String key) {
        String fallback = "meta-llama/llama-4-scout-17b-16e-instruct";
        try {
            JSONArray data = new JSONObject(http("https://api.groq.com/openai/v1/models", key, null))
                    .optJSONArray("data");
            if (data == null) return fallback;
            StringBuilder all = new StringBuilder();
            for (int i = 0; i < data.length(); i++) all.append(data.getJSONObject(i).optString("id")).append(' ');
            Log.i(TAG, "groq models: " + all);
            String best = null;
            int bestRank = 99;
            for (int i = 0; i < data.length(); i++) {
                String id = data.getJSONObject(i).optString("id", "");
                String lower = id.toLowerCase(java.util.Locale.US);
                int rank = lower.contains("llama-4-scout") ? 0
                        : lower.contains("llama-4-maverick") ? 1
                        : lower.contains("vision") || lower.contains("-vl") || lower.contains("llava") ? 2
                        : lower.matches(".*qwen3\\.[5-9].*") ? 3 : 99;
                if (rank < bestRank) {
                    bestRank = rank;
                    best = id;
                }
            }
            Log.i(TAG, "groq vision model: " + best);
            return best != null ? best : fallback;
        } catch (Throwable t) {
            Log.w(TAG, "model list failed: " + t.getMessage());
            return fallback;
        }
    }

    private static String http(String url, String key, String json) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(10000);
            c.setReadTimeout(40000);
            c.setRequestProperty("Authorization", "Bearer " + key);
            if (json != null) {
                c.setRequestMethod("POST");
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
                c.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream os = c.getOutputStream()) {
                    os.write(bytes);
                }
            }
            int code = c.getResponseCode();
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            if (in != null) {
                byte[] b = new byte[8192];
                int n;
                while ((n = in.read(b)) > 0) buf.write(b, 0, n);
            }
            String text = buf.toString("UTF-8");
            if (code >= 400) {
                String message = text;
                try {
                    message = new JSONObject(text).getJSONObject("error").optString("message", text);
                } catch (Throwable ignored) {
                }
                if (code == 404 || message.contains("model")) groqModel = null; // re-pick next time
                throw new IllegalStateException("HTTP " + code + ": "
                        + message.replaceAll("\\s+", " ").substring(0, Math.min(160, message.length())));
            }
            return text;
        } finally {
            c.disconnect();
        }
    }
}
