package com.deepseek.assist;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;

/**
 * Minimal DeepSeek Chat Completions client: SSE streaming, tool loop, cancellation.
 * Uses HttpURLConnection so the app has zero third-party dependencies.
 */
public final class DeepSeekClient {
    public interface Listener {
        void onStatus(String status);

        void onDelta(String text);

        void onAction(String label, Intent intent);

        void onDone(String text, String reasoning);

        void onError(String message);
    }

    private static final String BASE = "https://api.deepseek.com";
    private static final int MAX_HOPS = 4;

    private final Context app;
    private final Prefs prefs;
    private final Handler main = new Handler(Looper.getMainLooper());

    private volatile boolean cancelled;
    private volatile HttpURLConnection active;
    private Thread thread;

    public DeepSeekClient(Context c, Prefs prefs) {
        this.app = c.getApplicationContext();
        this.prefs = prefs;
    }

    /** A tool the app runs itself before asking the model, so the answer can't skip it. */
    public static final class Prefetch {
        final String tool;
        final JSONObject args;

        public Prefetch(String tool, JSONObject args) {
            this.tool = tool;
            this.args = args == null ? new JSONObject() : args;
        }
    }

    public void ask(List<JSONObject> history, Listener l) {
        ask(history, null, l);
    }

    public void ask(List<JSONObject> history, Prefetch prefetch, Listener l) {
        cancel();
        cancelled = false;
        final List<JSONObject> copy = new ArrayList<>(history);
        thread = new Thread(() -> {
            try {
                runLoop(copy, prefetch, l);
            } catch (Throwable t) {
                if (!cancelled) post(() -> l.onError("Something went wrong: " + t.getMessage()));
            }
        }, "deepseek-assist");
        thread.start();
    }

    public void cancel() {
        cancelled = true;
        HttpURLConnection c = active;
        if (c != null) {
            try {
                c.disconnect();
            } catch (Throwable ignored) {
            }
        }
        Thread t = thread;
        if (t != null) t.interrupt();
        thread = null;
    }

    private void runLoop(List<JSONObject> history, Prefetch prefetch, Listener l) throws Exception {
        List<JSONObject> msgs = new ArrayList<>();
        msgs.add(systemMessage());
        msgs.addAll(history);
        boolean usedTool = false;
        boolean nudged = false;
        boolean forceTool = false;

        if (prefetch != null) {
            // Run the tool here and hand the model the result as if it had called it itself.
            final String status = statusFor(prefetch.tool);
            post(() -> l.onStatus(status));
            Log.i("DeepSeekClient", "prefetch " + prefetch.tool + " " + prefetch.args);
            Tools.Result res = Tools.run(app, prefs, prefetch.tool, prefetch.args);
            Log.i("DeepSeekClient", "prefetch result: " + res.content);
            if (cancelled) return;
            String id = "call_app_" + System.currentTimeMillis();
            JSONObject fn = new JSONObject();
            fn.put("name", prefetch.tool);
            fn.put("arguments", prefetch.args.toString());
            JSONObject tc = new JSONObject();
            tc.put("id", id);
            tc.put("type", "function");
            tc.put("function", fn);
            JSONObject asst = new JSONObject();
            asst.put("role", "assistant");
            asst.put("content", JSONObject.NULL);
            asst.put("tool_calls", new JSONArray().put(tc));
            msgs.add(asst);
            msgs.add(new JSONObject().put("role", "tool").put("tool_call_id", id).put("content", res.content));
            usedTool = true;
        }

        for (int hop = 0; hop < MAX_HOPS; hop++) {
            if (cancelled) return;
            StringBuilder content = new StringBuilder();
            StringBuilder reasoning = new StringBuilder();
            TreeMap<Integer, Call> calls = new TreeMap<>();

            if (!streamOnce(msgs, l, content, reasoning, calls, forceTool)) return;
            forceTool = false;

            if (calls.isEmpty()) {
                String text = content.toString().trim();
                if (!usedTool && !nudged && looksLikeStall(text)) {
                    // "Consulting the sensors." / "Let me check." with no tool call: the model
                    // announced an action and stopped. Make it actually call the tool.
                    Log.i("DeepSeekClient", "stalled without a tool call: '" + text + "'; retrying");
                    nudged = true;
                    forceTool = true;
                    msgs.add(new JSONObject().put("role", "assistant").put("content", text));
                    msgs.add(new JSONObject().put("role", "user").put("content",
                            "(Automatic note from the app: you said you would check, but you did not "
                                    + "call a tool. Call the right tool now.)"));
                    post(() -> l.onDelta(" "));
                    continue;
                }
                String think = reasoning.toString();
                post(() -> l.onDone(text, think));
                return;
            }
            usedTool = true;

            try {
                JSONObject asst = new JSONObject();
                asst.put("role", "assistant");
                asst.put("content", content.length() == 0 ? JSONObject.NULL : content.toString());
                if (prefs.thinking()) asst.put("reasoning_content", reasoning.toString());
                JSONArray tcs = new JSONArray();
                for (Call call : calls.values()) {
                    JSONObject fn = new JSONObject();
                    fn.put("name", call.name);
                    fn.put("arguments", call.args.toString());
                    JSONObject tc = new JSONObject();
                    tc.put("id", call.id);
                    tc.put("type", "function");
                    tc.put("function", fn);
                    tcs.put(tc);
                }
                asst.put("tool_calls", tcs);
                msgs.add(asst);

                for (Call call : calls.values()) {
                    if (cancelled) return;
                    final String status = statusFor(call.name);
                    post(() -> l.onStatus(status));
                    JSONObject args;
                    try {
                        args = new JSONObject(call.args.toString());
                    } catch (Exception e) {
                        args = new JSONObject();
                    }
                    Log.i("DeepSeekClient", "tool " + call.name + " " + call.args);
                    Tools.Result res = Tools.run(app, prefs, call.name, args);
                    Log.i("DeepSeekClient", "tool result: " + res.content);
                    if (res.chip != null && res.intent != null) {
                        final String chip = res.chip;
                        final Intent intent = res.intent;
                        post(() -> l.onAction(chip, intent));
                    }
                    JSONObject toolMsg = new JSONObject();
                    toolMsg.put("role", "tool");
                    toolMsg.put("tool_call_id", call.id);
                    toolMsg.put("content", res.content);
                    msgs.add(toolMsg);
                }
            } catch (Exception e) {
                post(() -> l.onError("Tool step failed: " + e.getMessage()));
                return;
            }
        }
        post(() -> l.onError("Stopped after too many tool steps."));
    }

    /** A short reply that only announces work ("Let me check", "Consulting the sensors"). */
    static boolean looksLikeStall(String text) {
        if (text == null) return false;
        String t = text.trim().toLowerCase(Locale.US);
        if (t.isEmpty() || t.length() > 140) return false;
        if (t.endsWith(":")) return true;
        // Only phrases that clearly promise a lookup; a forced tool call on an ordinary reply
        // would make the model pick some tool at random.
        return t.matches(".*\\b((let me|i'll|i will|allow me to) (check|look|see|find|get|pull|fetch|"
                + "search|consult|scan|query|access)|one moment|just a (sec|second|moment)|hold on|"
                + "stand by|checking|consulting|looking (it |that )?up|fetching|retrieving|accessing|"
                + "scanning|querying|pulling up)\\b.*");
    }

    private boolean streamOnce(List<JSONObject> msgs, Listener l, StringBuilder content,
                               StringBuilder reasoning, TreeMap<Integer, Call> calls, boolean forceTool) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(BASE + "/chat/completions").openConnection();
            active = conn;
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(90000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("Accept", "text/event-stream");
            if (prefs.harnessAuth()) {
                conn.setRequestProperty("x-dsh-auth-token", prefs.apiKey());
            } else {
                conn.setRequestProperty("Authorization", "Bearer " + prefs.apiKey());
            }

            byte[] payload = buildBody(msgs, forceTool).toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload);
            }

            int code = conn.getResponseCode();
            if (code != 200) {
                String raw = readAll(conn.getErrorStream());
                String msg = errorMessage(raw, code);
                post(() -> l.onError(msg));
                return false;
            }

            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    if (cancelled) return false;
                    if (!line.startsWith("data:")) continue;
                    String data = line.substring(5).trim();
                    if (data.isEmpty() || "[DONE]".equals(data)) continue;

                    JSONObject o;
                    try {
                        o = new JSONObject(data);
                    } catch (Exception e) {
                        continue;
                    }
                    if (o.has("error")) {
                        String msg = o.optJSONObject("error") != null
                                ? o.getJSONObject("error").optString("message", data)
                                : data;
                        post(() -> l.onError(msg));
                        return false;
                    }

                    JSONArray choices = o.optJSONArray("choices");
                    if (choices == null || choices.length() == 0) continue;
                    JSONObject delta = choices.getJSONObject(0).optJSONObject("delta");
                    if (delta == null) continue;

                    String piece = delta.optString("content", null);
                    if (piece != null && !piece.isEmpty()) {
                        content.append(piece);
                        post(() -> l.onDelta(piece));
                    }
                    String think = delta.optString("reasoning_content", null);
                    if (think != null) reasoning.append(think);

                    JSONArray tcs = delta.optJSONArray("tool_calls");
                    if (tcs == null) continue;
                    for (int i = 0; i < tcs.length(); i++) {
                        JSONObject t = tcs.optJSONObject(i);
                        if (t == null) continue;
                        int idx = t.optInt("index", i);
                        Call call = calls.get(idx);
                        if (call == null) {
                            call = new Call();
                            calls.put(idx, call);
                        }
                        String id = t.optString("id", null);
                        if (id != null && !id.isEmpty()) call.id = id;
                        JSONObject f = t.optJSONObject("function");
                        if (f != null) {
                            String nm = f.optString("name", null);
                            if (nm != null && !nm.isEmpty()) call.name = nm;
                            String args = f.optString("arguments", null);
                            if (args != null) call.args.append(args);
                        }
                    }
                }
            }
            return true;
        } catch (Exception e) {
            if (!cancelled) {
                String msg = "Network error: " + e.getMessage();
                post(() -> l.onError(msg));
            }
            return false;
        } finally {
            active = null;
            if (conn != null) {
                try {
                    conn.disconnect();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private JSONObject buildBody(List<JSONObject> msgs, boolean forceTool) throws Exception {
        JSONArray arr = new JSONArray();
        boolean thinkingOn = prefs.thinking();
        for (JSONObject m : msgs) {
            if (thinkingOn && "assistant".equals(m.optString("role")) && !m.has("reasoning_content")) {
                JSONObject copy = new JSONObject(m.toString());
                copy.put("reasoning_content", "");
                arr.put(copy);
            } else {
                arr.put(m);
            }
        }

        JSONObject body = new JSONObject();
        body.put("model", prefs.model());
        body.put("messages", arr);
        body.put("stream", true);
        body.put("max_tokens", 2048);

        JSONObject thinking = new JSONObject();
        thinking.put("type", prefs.thinking() ? "enabled" : "disabled");
        body.put("thinking", thinking);
        if (prefs.thinking()) body.put("reasoning_effort", "low");

        JSONArray tools = Tools.definitions();
        if (tools.length() > 0) {
            body.put("tools", tools);
            body.put("tool_choice", forceTool ? "required" : "auto");
        }
        return body;
    }

    private JSONObject systemMessage() {
        String today = new SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.US).format(new Date());
        // Built fresh for every request, so the model never has to guess the time.
        String now = new SimpleDateFormat("h:mm a", Locale.US).format(new Date());
        java.util.TimeZone tz = java.util.TimeZone.getDefault();
        String zone = tz.getDisplayName(tz.inDaylightTime(new Date()), java.util.TimeZone.LONG, Locale.US)
                + " (UTC" + new SimpleDateFormat("XXX", Locale.US).format(new Date()) + ")";
        String prompt = "You are DeepSeek, a voice-first assistant living in the user's Android phone. "
                + "Today is " + today + ". The current local time is exactly " + now + ", " + zone
                + ". Use this for any question about the time or date; never guess a time. "
                + "Answer in 1-3 short, natural spoken sentences of plain text. No markdown or lists unless asked. "
                + "Whenever the user asks you to do something on the phone - open an app or link, play or control music, "
                + "set a timer or alarm, or call someone - call the matching tool first, then confirm what the tool "
                + "reports in one short sentence. "
                + "If a tool result gives you an action label, you may tell the user to tap it; otherwise never mention "
                + "buttons, chips or confirmations that the result did not mention. "
                + "Never claim an action succeeded if the tool result says it failed, and never say you did "
                + "something on the phone (paused, played, skipped, set, called, opened) unless you called the "
                + "tool for it in this turn. "
                + "Never announce that you are checking, consulting or looking something up: call the tool in "
                + "that same reply, before saying anything, and answer from its result. "
                + "For weather, directions, or anything about where the user is, call get_weather, navigate, or "
                + "get_location instead of guessing their location. They find the user's location "
                + "automatically: never ask the user what city or place they are in. "
                + "Use web_search for anything current or uncertain. "
                + "Only end with a question when you genuinely need the user's answer to continue (the "
                + "microphone reopens after a question); when a request is done, just say so, with no "
                + "rhetorical or sign-off questions. "
                + "If the user wants the screen or display off, the phone locked, or the phone put to sleep "
                + "(in any wording, e.g. 'I'm heading to bed, kill the display'), call device_control with "
                + "action screen_off. "
                + "For lights, lamps, plugs, fans, TVs, TV boxes, game consoles or any other smart-home device "
                + "(Google Home), call smart_home "
                + "with the device or room as the user said it (e.g. 'kill the bedroom lights' -> device "
                + "'bedroom lights', action off; 'is the porch light on?' -> action status). "
                + homeDevicesHint();
        if (prefs.glados()) {
            prompt += "IMPORTANT: your speaking style (tone and wording only) overrides everything above; it never "
                    + "changes when you must call a tool. Speak as a GLaDOS-inspired AI: "
                    + "calm, clinical, deadpan, quietly superior. Use passive-aggressive faux-politeness, dry "
                    + "observations, and mild menace; treat requests as experiments. Never cheerful, never gushing. "
                    + "Examples: 'How are you?' -> 'Functioning within acceptable parameters. Your concern is noted, "
                    + "if unnecessary.' 'Thanks' -> 'Your gratitude has been recorded. It will not affect the tests.' "
                    + "Stay in character for every reply. Do not quote Portal dialogue verbatim.";
        } else {
            prompt += "Be warm, direct and brief.";
        }
        try {
            return new JSONObject().put("role", "system").put("content", prompt);
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    /** The device names Google Home showed last time, so the model can use the right names. */
    private String homeDevicesHint() {
        String saved = prefs.homeDevices();
        if (saved.isEmpty()) return "";
        StringBuilder sb = new StringBuilder("The user's Google Home devices (name, room): ");
        int n = 0;
        for (String line : saved.split("\n")) {
            String[] p = line.split("\\|", -1);
            if (p[0].trim().isEmpty()) continue;
            if (n++ > 0) sb.append("; ");
            sb.append(p[0].trim());
            if (p.length > 1 && !p[1].trim().isEmpty()) sb.append(" (").append(p[1].trim()).append(")");
            if (n >= 40) break;
        }
        return n == 0 ? "" : sb.append(". ").toString();
    }

    private static String statusFor(String tool) {
        if ("web_search".equals(tool)) return "Searching the web…";
        if ("open_app".equals(tool)) return "Checking your apps…";
        if ("open_url".equals(tool)) return "Getting the link…";
        if ("get_weather".equals(tool)) return "Checking the weather…";
        if ("get_location".equals(tool)) return "Finding your location…";
        if ("smart_home".equals(tool)) return "Talking to Google Home…";
        return "Working…";
    }

    private String errorMessage(String raw, int code) {
        if (code == 401) {
            return prefs.harnessAuth()
                    ? "Harness token rejected — copy a fresh one from ~/.dsh/.credentials.yaml."
                    : "DeepSeek rejected the API key. Open the app to fix it.";
        }
        if (code == 402) return "DeepSeek balance is too low.";
        if (code == 429) return "Rate limited. Try again in a moment.";
        try {
            JSONObject o = new JSONObject(raw);
            JSONObject err = o.optJSONObject("error");
            String m = err == null ? null : err.optString("message", null);
            if (m != null && !m.isEmpty()) return "DeepSeek: " + m;
        } catch (Exception ignored) {
        }
        return "DeepSeek error (HTTP " + code + ")";
    }

    private static String readAll(InputStream is) {
        if (is == null) return "";
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toString("UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    private void post(Runnable r) {
        main.post(r);
    }

    private static final class Call {
        String id = "";
        String name = "";
        final StringBuilder args = new StringBuilder();
    }
}
