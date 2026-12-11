package com.deepseek.assist;

import android.content.Context;
import android.content.SharedPreferences;

/** Small typed wrapper over SharedPreferences. */
public final class Prefs {
    private final SharedPreferences sp;

    public Prefs(Context c) {
        sp = c.getApplicationContext().getSharedPreferences("assist", Context.MODE_PRIVATE);
    }

    public String apiKey() {
        return sp.getString("api_key", "").trim();
    }

    public void setApiKey(String key) {
        sp.edit().putString("api_key", key == null ? "" : key.trim()).apply();
    }

    public String model() {
        return sp.getString("model", "deepseek-flash");
    }

    public void setModel(String model) {
        sp.edit().putString("model", model).apply();
    }

    public float voiceVolume() {
        return sp.getFloat("voice_volume", 0.7f);
    }

    public void setVoiceVolume(float value) {
        sp.edit().putFloat("voice_volume", Math.max(0f, Math.min(1f, value))).apply();
    }

    public String ttsVersion() {
        return sp.getString("ttsVersion", "");
    }

    public void setTtsVersion(String v) {
        sp.edit().putString("ttsVersion", v).apply();
    }

    public String voiceId() {
        return sp.getString("voiceId", "bundled");
    }

    public void setVoiceId(String v) {
        sp.edit().putString("voiceId", v).apply();
    }

    public boolean glados() {
        return sp.getBoolean("glados", true);
    }

    public void setGlados(boolean v) {
        sp.edit().putBoolean("glados", v).apply();
    }

    public String piperModel() {
        return sp.getString("piperModel", "models/voice.onnx");
    }

    public void setPiperModel(String v) {
        sp.edit().putString("piperModel", v).apply();
    }

    public boolean robotVoice() {
        return sp.getBoolean("robotVoice", true);
    }

    public void setRobotVoice(boolean v) {
        sp.edit().putBoolean("robotVoice", v).apply();
    }

    public boolean gladosVoice() {
        return sp.getBoolean("gladosVoice", true);
    }

    public void setGladosVoice(boolean v) {
        sp.edit().putBoolean("gladosVoice", v).apply();
    }

    public boolean speak() {
        return sp.getBoolean("speak", true);
    }

    public void setSpeak(boolean v) {
        sp.edit().putBoolean("speak", v).apply();
    }

    public boolean readSms() {
        return sp.getBoolean("readSms", true);
    }

    public void setReadSms(boolean v) {
        sp.edit().putBoolean("readSms", v).apply();
    }

    public String lastSmsFrom() {
        return sp.getString("lastSmsFrom", "");
    }

    public void setLastSmsFrom(String v) {
        sp.edit().putString("lastSmsFrom", v).apply();
    }

    public String lastSmsFromName() {
        return sp.getString("lastSmsFromName", "");
    }

    public void setLastSmsFromName(String v) {
        sp.edit().putString("lastSmsFromName", v).apply();
    }

    public String lastSmsTo() {
        return sp.getString("lastSmsTo", "");
    }

    public void setLastSmsTo(String v) {
        sp.edit().putString("lastSmsTo", v).apply();
    }

    public String lastSmsToName() {
        return sp.getString("lastSmsToName", "");
    }

    public void setLastSmsToName(String v) {
        sp.edit().putString("lastSmsToName", v).apply();
    }

    public String lastMsgKey() {
        return sp.getString("lastMsgKey", "");
    }

    public void setLastMsgKey(String v) {
        sp.edit().putString("lastMsgKey", v).apply();
    }

    public String lastMsgPackage() {
        return sp.getString("lastMsgPackage", "");
    }

    public void setLastMsgPackage(String v) {
        sp.edit().putString("lastMsgPackage", v).apply();
    }

    public long lastMsgAt() {
        return sp.getLong("lastMsgAt", 0L);
    }

    public void setLastMsgAt(long v) {
        sp.edit().putLong("lastMsgAt", v).apply();
    }

    public String lastSmsBody() {
        return sp.getString("lastSmsBody", "");
    }

    public void setLastSmsBody(String v) {
        sp.edit().putString("lastSmsBody", v).apply();
    }

    public String geminiKey() {
        return sp.getString("geminiKey", "");
    }

    public void setGeminiKey(String v) {
        sp.edit().putString("geminiKey", v).apply();
    }

    public boolean muted() {
        return sp.getBoolean("muted", false);
    }

    public void setMuted(boolean v) {
        sp.edit().putBoolean("muted", v).apply();
    }

    public boolean handoff() {
        return sp.getBoolean("handoff", true);
    }

    public void setHandoff(boolean v) {
        sp.edit().putBoolean("handoff", v).apply();
    }

    public boolean handoffFull() {
        return sp.getBoolean("handoff_full", true);
    }

    public void setHandoffFull(boolean v) {
        sp.edit().putBoolean("handoff_full", v).apply();
    }

    public boolean harnessAuth() {
        if (sp.getBoolean("harness_auth", false)) return true;
        // Harness account tokens are 64-char opaque strings, not sk-... platform keys.
        String k = apiKey();
        return k.length() == 64 && !k.startsWith("sk-");
    }

    public void setHarnessAuth(boolean v) {
        sp.edit().putBoolean("harness_auth", v).apply();
    }

    public boolean holdToTalk() {
        return sp.getBoolean("hold_to_talk", true);
    }

    public void setHoldToTalk(boolean v) {
        sp.edit().putBoolean("hold_to_talk", v).apply();
    }

    public boolean sttCloud() {
        return sp.getBoolean("stt_cloud", false);
    }

    public void setSttCloud(boolean v) {
        sp.edit().putBoolean("stt_cloud", v).apply();
    }

    public String sttBase() {
        return sp.getString("stt_base", "https://api.groq.com/openai/v1");
    }

    public void setSttBase(String v) {
        sp.edit().putString("stt_base", v == null ? "" : v.trim()).apply();
    }

    public String sttKey() {
        return sp.getString("stt_key", "").trim();
    }

    public void setSttKey(String v) {
        sp.edit().putString("stt_key", v == null ? "" : v.trim()).apply();
    }

    public String sttModel() {
        return sp.getString("stt_model", "whisper-large-v3-turbo");
    }

    public void setSttModel(String v) {
        sp.edit().putString("stt_model", v == null ? "" : v.trim()).apply();
    }

    public boolean continuous() {
        return sp.getBoolean("continuous", true);
    }

    public void setContinuous(boolean v) {
        sp.edit().putBoolean("continuous", v).apply();
    }

    public boolean autoListen() {
        return sp.getBoolean("auto_listen", false);
    }

    public void setAutoListen(boolean v) {
        sp.edit().putBoolean("auto_listen", v).apply();
    }

    public boolean onDeviceStt() {
        return sp.getBoolean("ondevice_stt", true);
    }

    public void setOnDeviceStt(boolean v) {
        sp.edit().putBoolean("ondevice_stt", v).apply();
    }

    public boolean voiceScreen() {
        return sp.getBoolean("voice_screen", isVivo());
    }

    public void setVoiceScreen(boolean v) {
        sp.edit().putBoolean("voice_screen", v).apply();
    }

    private static boolean isVivo() {
        String m = android.os.Build.MANUFACTURER;
        m = m == null ? "" : m.toLowerCase(java.util.Locale.US);
        return m.contains("vivo") || m.contains("bbk") || m.contains("oppo");
    }

    public boolean thinking() {
        return sp.getBoolean("thinking", false);
    }

    public void setThinking(boolean v) {
        sp.edit().putBoolean("thinking", v).apply();
    }

    /** Google Home devices from the last scan, one "name|room" per line. */
    public String homeDevices() {
        return sp.getString("homeDevices", "");
    }

    public void setHomeDevices(String v) {
        sp.edit().putString("homeDevices", v == null ? "" : v).apply();
    }

    /** Voice match: the user's voiceprint (comma-separated floats), or "" if not trained. */
    public String voiceprint() {
        return sp.getString("voiceprint", "");
    }

    public void setVoiceprint(String v) {
        sp.edit().putString("voiceprint", v == null ? "" : v).apply();
    }

    public boolean voiceMatchOn() {
        return sp.getBoolean("voice_match_on", false) && voiceprint().startsWith(VoiceMatch.MODEL_TAG);
    }

    public void setVoiceMatchOn(boolean v) {
        sp.edit().putBoolean("voice_match_on", v).apply();
    }

    /** Similarity at or above which speech counts as the user (set by training). */
    public float voiceMatchThreshold() {
        return sp.getFloat("voice_match_threshold", 0.5f);
    }

    public void setVoiceMatchThreshold(float v) {
        sp.edit().putFloat("voice_match_threshold", v).apply();
    }

    /** One line about the last training, shown in settings. */
    public String voiceMatchSummary() {
        return sp.getString("voice_match_summary", "");
    }

    public void setVoiceMatchSummary(String v) {
        sp.edit().putString("voice_match_summary", v == null ? "" : v).apply();
    }

    /** Default music app for "play X": "apple" or "youtube". */
    public String musicApp() {
        return sp.getString("music_app", "apple");
    }

    public void setMusicApp(String v) {
        sp.edit().putString("music_app", "youtube".equals(v) ? "youtube" : "apple").apply();
    }

    /** Songs the user queued (JSON array), see MusicQueue. */
    public String musicQueue() {
        return sp.getString("music_queue", "[]");
    }

    public void setMusicQueue(String v) {
        sp.edit().putString("music_queue", v == null ? "[]" : v).apply();
    }
}
