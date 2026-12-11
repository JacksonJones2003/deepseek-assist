package com.deepseek.assist;

import android.content.Context;
import android.graphics.Bitmap;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Sends a cropped screen image to Gemini for description or questions. */
public final class GeminiVision {
    public interface Callback {
        void onResult(String text);
    }

    private static final String[] MODELS = {
            "gemini-3.6-flash", "gemini-3.5-flash", "gemini-flash-latest", "gemini-3.7-flash"};

    private GeminiVision() {
    }

    /** Same as ask() but on the calling thread (VisionClient uses it as a fallback). */
    public static void askSync(Context context, Bitmap source, String prompt, Callback callback) {
        callback.onResult(request(context, source, prompt));
    }

    public static void ask(Context context, Bitmap source, String prompt, Callback callback) {
        new Thread(() -> callback.onResult(request(context, source, prompt)), "gemini-vision").start();
    }

    private static String request(Context context, Bitmap source, String prompt) {
        String key = new Prefs(context).geminiKey();
        if (key == null || key.isEmpty()) return "Add a Gemini API key in Settings → Circle to Search.";
        Bitmap bitmap = source;
        try {
            int max = Math.max(source.getWidth(), source.getHeight());
            if (max > 1100) {
                float scale = 1100f / max;
                bitmap = Bitmap.createScaledBitmap(source,
                        Math.max(1, Math.round(source.getWidth() * scale)),
                        Math.max(1, Math.round(source.getHeight() * scale)), true);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            bitmap.compress(Bitmap.CompressFormat.JPEG, 88, out);
            String base64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);

            JSONObject inline = new JSONObject()
                    .put("mime_type", "image/jpeg")
                    .put("data", base64);
            JSONArray parts = new JSONArray()
                    .put(new JSONObject().put("text", prompt))
                    .put(new JSONObject().put("inline_data", inline));
            JSONObject body = new JSONObject().put("contents",
                    new JSONArray().put(new JSONObject().put("parts", parts)));

            String lastError = "Gemini didn't answer.";
            for (String model : MODELS) {
                HttpURLConnection connection = null;
                try {
                    URL url = new URL("https://generativelanguage.googleapis.com/v1beta/models/"
                            + model + ":generateContent");
                    connection = (HttpURLConnection) url.openConnection();
                    connection.setRequestMethod("POST");
                    connection.setConnectTimeout(12000);
                    connection.setReadTimeout(45000);
                    connection.setRequestProperty("x-goog-api-key", key);
                    connection.setRequestProperty("Content-Type", "application/json");
                    connection.setDoOutput(true);
                    try (OutputStream os = connection.getOutputStream()) {
                        os.write(body.toString().getBytes("UTF-8"));
                    }
                    int code = connection.getResponseCode();
                    InputStream stream = code == 200 ? connection.getInputStream() : connection.getErrorStream();
                    StringBuilder text = new StringBuilder();
                    if (stream != null) {
                        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream))) {
                            String line;
                            while ((line = reader.readLine()) != null) text.append(line);
                        }
                    }
                    if (code == 200) {
                        JSONObject response = new JSONObject(text.toString());
                        JSONArray candidates = response.optJSONArray("candidates");
                        if (candidates != null && candidates.length() > 0) {
                            JSONObject content = candidates.getJSONObject(0).optJSONObject("content");
                            JSONArray responseParts = content == null ? null : content.optJSONArray("parts");
                            if (responseParts != null && responseParts.length() > 0) {
                                String answer = responseParts.getJSONObject(0).optString("text", "").trim();
                                if (!answer.isEmpty()) return answer;
                            }
                        }
                        lastError = "Gemini returned an empty answer.";
                    } else {
                        lastError = "Gemini error " + code + ": "
                                + text.toString().replaceAll("\\s+", " ").trim();
                    }
                } catch (Throwable t) {
                    lastError = "Gemini request failed: " + t.getMessage();
                } finally {
                    if (connection != null) connection.disconnect();
                }
            }
            return lastError;
        } catch (Throwable t) {
            return "Couldn't send the image: " + t.getMessage();
        }
    }
}
