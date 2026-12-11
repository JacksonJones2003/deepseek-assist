package com.deepseek.assist;

import android.Manifest;
import android.app.AlarmManager;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.media.AudioManager;
import android.provider.MediaStore;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.AlarmClock;
import android.provider.ContactsContract;
import android.view.KeyEvent;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.List;
import java.util.Locale;

/** The small set of device actions the model can ask for. */
public final class Tools {
    private Tools() {
    }

    public static final class Result {
        public String content = "";
        public String chip;
        public Intent intent;
        public java.util.List<String> choices;
        public java.util.List<String> choiceNumbers;
    }

    public static JSONArray definitions() {
        JSONArray arr = new JSONArray();
        try {
            arr.put(fn("open_app",
                    "Open an app that is installed on the user's phone. Use this whenever the user asks to open or launch an app.",
                    obj("app", "string", "The app name as the user said it, e.g. YouTube, Maps, Spotify."),
                    new String[]{"app"}));
            arr.put(fn("open_url",
                    "Open a web page on the phone. Use for links the user asked to open.",
                    obj("url", "string", "Absolute http(s) URL."),
                    new String[]{"url"}));
            arr.put(fn("web_search",
                    "Search the live web for current facts, news, prices, weather or anything you are unsure about. Returns titles, URLs and summaries.",
                    obj("query", "string", "Search query, 1-128 characters."),
                    new String[]{"query"}));
            arr.put(fn("get_time",
                    "Get the phone's current local date and time.",
                    new JSONObject().put("type", "object").put("properties", new JSONObject()),
                    new String[]{}));
            JSONObject mediaProps = new JSONObject();
            JSONArray actions = new JSONArray().put("play").put("pause").put("toggle")
                    .put("next").put("previous");
            mediaProps.put("action", new JSONObject().put("type", "string")
                    .put("description", "What to do with the active media player.")
                    .put("enum", actions));
            arr.put(fn("media_control",
                    "Play, pause, resume, or skip the music that is currently playing (Apple Music, YouTube Music, Spotify, ...).",
                    new JSONObject().put("type", "object").put("properties", mediaProps),
                    new String[]{"action"}));
            JSONObject musicProps = new JSONObject();
            musicProps.put("query", new JSONObject().put("type", "string")
                    .put("description", "What to play. For a song, always add the artist if you know it, "
                            + "e.g. 'In the Air Tonight by Phil Collins'."));
            musicProps.put("app", new JSONObject().put("type", "string")
                    .put("enum", new JSONArray().put("apple_music").put("youtube_music"))
                    .put("description", "Only if the user named an app (e.g. 'on YouTube Music'); "
                            + "otherwise omit and their default app is used."));
            arr.put(fn("play_music",
                    "Start playing a specific song, artist, album or playlist in Apple Music or YouTube Music "
                            + "by search query.",
                    new JSONObject().put("type", "object").put("properties", musicProps),
                    new String[]{"query"}));
            JSONObject queueProps = new JSONObject();
            queueProps.put("action", new JSONObject().put("type", "string")
                    .put("enum", new JSONArray().put("play_next").put("add").put("list").put("remove").put("clear"))
                    .put("description", "play_next: right after the current song. add: at the end of the "
                            + "queue. list: what's queued. remove: take one song out. clear: empty the queue."));
            queueProps.put("query", new JSONObject().put("type", "string")
                    .put("description", "The song (with its artist if you know it) for play_next, add or remove."));
            queueProps.put("app", new JSONObject().put("type", "string")
                    .put("enum", new JSONArray().put("apple_music").put("youtube_music"))
                    .put("description", "Only if the user named an app."));
            arr.put(fn("music_queue",
                    "The user's song queue: play a song next, add one to the queue, say what's queued, "
                            + "remove a song or clear the queue. Queued songs start when the current song ends.",
                    new JSONObject().put("type", "object").put("properties", queueProps),
                    new String[]{"action"}));
            JSONObject timerProps = new JSONObject();
            timerProps.put("seconds", new JSONObject().put("type", "integer")
                    .put("description", "Timer length in seconds. Convert minutes/hours yourself."));
            timerProps.put("label", new JSONObject().put("type", "string")
                    .put("description", "Optional short label, e.g. 'pasta'."));
            arr.put(fn("set_timer",
                    "Set a countdown timer in the phone's clock app.",
                    new JSONObject().put("type", "object").put("properties", timerProps),
                    new String[]{"seconds"}));
            JSONObject alarmProps = new JSONObject();
            alarmProps.put("hour", new JSONObject().put("type", "integer")
                    .put("description", "Hour in 24-hour time (0-23)."));
            alarmProps.put("minute", new JSONObject().put("type", "integer")
                    .put("description", "Minute (0-59)."));
            alarmProps.put("label", new JSONObject().put("type", "string")
                    .put("description", "Optional alarm label."));
            arr.put(fn("set_alarm",
                    "Create an alarm in the phone's clock app for a specific time.",
                    new JSONObject().put("type", "object").put("properties", alarmProps),
                    new String[]{"hour", "minute"}));
            JSONObject cancelAlarmProps = new JSONObject();
            cancelAlarmProps.put("which", new JSONObject().put("type", "string")
                    .put("description", "time (use hour+minute), next, or all."));
            cancelAlarmProps.put("hour", new JSONObject().put("type", "integer")
                    .put("description", "Hour in 24-hour time, when which=time."));
            cancelAlarmProps.put("minute", new JSONObject().put("type", "integer")
                    .put("description", "Minute, when which=time."));
            arr.put(fn("cancel_alarm",
                    "Cancel (dismiss) an alarm in the clock app: one at a given time, the next one, or all upcoming alarms.",
                    new JSONObject().put("type", "object").put("properties", cancelAlarmProps),
                    new String[]{"which"}));
            arr.put(fn("cancel_timer",
                    "Cancel the running timer(s) in the clock app, and stop one that is ringing.",
                    new JSONObject().put("type", "object").put("properties", new JSONObject()),
                    new String[]{}));
            arr.put(fn("list_alarms",
                    "List the alarms in the phone's clock app (which are on, when they ring, which are off).",
                    new JSONObject().put("type", "object").put("properties", new JSONObject()),
                    new String[]{}));
            arr.put(fn("list_timers",
                    "List the timers currently running in the clock app and how much time is left on each.",
                    new JSONObject().put("type", "object").put("properties", new JSONObject()),
                    new String[]{}));
            JSONObject homeProps = new JSONObject();
            homeProps.put("device", new JSONObject().put("type", "string")
                    .put("description", "The device, room or group as the user said it, e.g. 'bedroom lights', "
                            + "'desk lamp', 'kitchen plug', 'lights' (all lights). Empty with action=status "
                            + "to report every device."));
            homeProps.put("action", new JSONObject().put("type", "string")
                    .put("enum", new JSONArray().put("on").put("off").put("toggle").put("brightness").put("status").put("connect"))
                    .put("description", "on, off, toggle, brightness (needs value), status (report on/off), or "
                            + "connect (re-open Google's screen to share more devices)."));
            homeProps.put("value", new JSONObject().put("type", "integer")
                    .put("description", "Brightness percent 1-100, for action=brightness."));
            arr.put(fn("smart_home",
                    "Control the user's Google Home smart-home devices (lights, lamps, plugs, switches, fans, TVs, "
                            + "TV/streaming boxes like Chromecast or Shield, game consoles like Xbox): turn a device or a "
                            + "room's lights on or off, dim them, or say which are on. "
                            + "Works in the background through the Google Home APIs.",
                    new JSONObject().put("type", "object").put("properties", homeProps),
                    new String[]{"action"}));
            arr.put(fn("get_location",
                    "Get the user's current location (coordinates and city/state). Use before answering anything location-dependent.",
                    new JSONObject().put("type", "object").put("properties", new JSONObject()),
                    new String[]{}));
            JSONObject weatherProps = new JSONObject();
            weatherProps.put("city", new JSONObject().put("type", "string")
                    .put("description", "Optional city. Leave empty to use the user's current location."));
            arr.put(fn("get_weather",
                    "Get current conditions and the 3-day forecast for the user's location or a named city.",
                    new JSONObject().put("type", "object").put("properties", weatherProps),
                    new String[]{}));
            arr.put(fn("navigate",
                    "Start turn-by-turn navigation to a destination in Google Maps.",
                    obj("destination", "string", "Address or place name."),
                    new String[]{"destination"}));
            arr.put(fn("call",
                    "Call a contact by name or dial a phone number. The call is placed immediately.",
                    obj("target", "string", "Contact name such as 'Mom', or a phone number."),
                    new String[]{"target"}));
            JSONObject textProps = new JSONObject();
            textProps.put("target", new JSONObject().put("type", "string")
                    .put("description", "Contact name or phone number."));
            textProps.put("message", new JSONObject().put("type", "string")
                    .put("description", "The message body to send."));
            JSONObject deviceProps = new JSONObject();
            deviceProps.put("action", new JSONObject().put("type", "string")
                    .put("description", "flashlight_on, flashlight_off, dnd_on, dnd_off, volume (with value), volume_up, volume_down, mute, unmute, ringer_normal (ringer on), ringer_vibrate, ringer_silent, brightness (with value), brightness_up, brightness_down, screen_off (turn the display off / lock / put the phone to sleep)"));
            deviceProps.put("stream", new JSONObject().put("type", "string")
                    .put("description", "For volume actions: media (default), ring, notification, alarm or call."));
            deviceProps.put("value", new JSONObject().put("type", "integer")
                    .put("description", "Optional absolute percentage for volume or brightness (0-100)."));
            deviceProps.put("by", new JSONObject().put("type", "number")
                    .put("description", "For *_up/*_down: change by this many percentage points."));
            deviceProps.put("factor", new JSONObject().put("type", "number")
                    .put("description", "For *_up/*_down: multiply the current level, e.g. 0.5 for 'down by half', 2 for 'double'."));
            arr.put(fn("device_control",
                    "Control phone toggles: flashlight, do not disturb, volume levels, ringer mode (ring/vibrate/silent), brightness, and turning the screen off.",
                    new JSONObject().put("type", "object").put("properties", deviceProps),
                    new String[]{"action"}));
            arr.put(fn("send_text",
                    "Send an SMS text message to a contact or number.",
                    new JSONObject().put("type", "object").put("properties", textProps),
                    new String[]{"target", "message"}));
        } catch (Exception ignored) {
        }
        return arr;
    }

    private static JSONObject obj(String name, String type, String desc) throws Exception {
        JSONObject props = new JSONObject();
        props.put(name, new JSONObject().put("type", type).put("description", desc));
        return new JSONObject().put("type", "object").put("properties", props);
    }

    private static JSONObject fn(String name, String desc, JSONObject params, String[] required) throws Exception {
        JSONObject f = new JSONObject();
        f.put("name", name);
        f.put("description", desc);
        f.put("parameters", params);
        JSONArray req = new JSONArray();
        for (String r : required) req.put(r);
        params.put("required", req);
        return new JSONObject().put("type", "function").put("function", f);
    }

    public static Result run(Context ctx, Prefs prefs, String name, JSONObject args) {
        if (privateTool(name) && locked(ctx)) {
            Result blocked = new Result();
            blocked.content = "Unlock your phone to use messages, calls, or personal info.";
            return blocked;
        }
        Result r = new Result();
        try {
            switch (name) {
                case "open_app":
                    return openApp(ctx, args);
                case "open_url":
                    return openUrl(ctx, args);
                case "web_search":
                    return search(prefs, args);
                case "get_time":
                    r.content = new SimpleDateFormat("EEEE, MMMM d, yyyy h:mm a zzzz (XXX)", Locale.US)
                            .format(new Date());
                    return r;
                case "media_control":
                    return mediaControl(ctx, args);
                case "play_music":
                    return playMusic(ctx, args);
                case "music_queue":
                    return musicQueue(ctx, args);
                case "set_timer":
                    return setTimer(ctx, args);
                case "list_alarms":
                    r.content = listAlarms(ctx);
                    return r;
                case "list_timers":
                    r.content = listTimers(ctx);
                    return r;
                case "cancel_alarm":
                    return cancelAlarm(ctx, args);
                case "cancel_timer":
                    return cancelTimer(ctx);
                case "set_alarm":
                    return setAlarm(ctx, args);
                case "call":
                    return call(ctx, args);
                case "send_text":
                    r.content = Sms.send(ctx, args.optString("target", ""), args.optString("message", ""));
                    return r;
                case "device_control":
                    return deviceControl(ctx, args);
                case "smart_home":
                    return smartHome(ctx, args);
                case "get_location":
                    return location(ctx);
                case "get_weather":
                    return weather(ctx, args);
                case "navigate":
                    return navigate(ctx, args);
                default:
                    r.content = "Unknown tool: " + name;
                    return r;
            }
        } catch (Exception e) {
            r.content = "Tool failed: " + e.getMessage();
            return r;
        }
    }

    public static String setVolumePercent(Context ctx, int percent) {
        return Volume.set(ctx, android.media.AudioManager.STREAM_MUSIC, percent);
    }

    private static boolean privateTool(String name) {
        if (name == null) return false;
        switch (name) {
            case "call":
            case "send_text":
            case "get_location":
            case "navigate":
            case "calendar":
            case "add_reminder":
            case "read_messages":
            case "read_notifications":
                return true;
            default:
                return false;
        }
    }

    private static boolean locked(Context ctx) {
        try {
            KeyguardManager keyguard = (KeyguardManager) ctx.getSystemService(Context.KEYGUARD_SERVICE);
            return keyguard != null && (keyguard.isDeviceLocked() || keyguard.isKeyguardLocked());
        } catch (Throwable t) {
            return false;
        }
    }

    private static Result deviceControl(Context ctx, JSONObject args) {
        Result r = new Result();
        String action = args.optString("action", "").trim().toLowerCase(Locale.US);
        int value = args.optInt("value", -1);
        try {
            if ("flashlight_on".equals(action) || "flashlight_off".equals(action)) {
                boolean on = "flashlight_on".equals(action);
                android.hardware.camera2.CameraManager cm =
                        (android.hardware.camera2.CameraManager) ctx.getSystemService(Context.CAMERA_SERVICE);
                for (String id : cm.getCameraIdList()) {
                    android.hardware.camera2.CameraCharacteristics ch = cm.getCameraCharacteristics(id);
                    Boolean flash = ch.get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE);
                    if (Boolean.TRUE.equals(flash)) {
                        cm.setTorchMode(id, on);
                        r.content = "Flashlight " + (on ? "on" : "off") + ".";
                        return r;
                    }
                }
                r.content = "No flashlight was found.";
                return r;
            }
            if ("dnd_on".equals(action) || "dnd_off".equals(action)) {
                android.app.NotificationManager nm =
                        (android.app.NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
                if (nm == null) {
                    r.content = "No notification service.";
                    return r;
                }
                if (!nm.isNotificationPolicyAccessGranted()) {
                    try {
                        ctx.startActivity(new Intent(android.provider.Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    } catch (Exception ignored) {
                    }
                    r.content = "Grant Do Not Disturb access to DeepSeek Assist, then try again.";
                    return r;
                }
                boolean on = "dnd_on".equals(action);
                nm.setInterruptionFilter(on
                        ? android.app.NotificationManager.INTERRUPTION_FILTER_NONE
                        : android.app.NotificationManager.INTERRUPTION_FILTER_ALL);
                r.content = "Do Not Disturb " + (on ? "on" : "off") + ".";
                return r;
            }
            if ("screen_off".equals(action)) {
                final Context app = ctx.getApplicationContext();
                new Handler(Looper.getMainLooper()).postDelayed(PlaybackService::lockScreen, 600);
                r.content = "Turning the screen off.";
                return r;
            }
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) {
                r.content = "No audio service.";
                return r;
            }
            if ("screen_off".equals(action) || "lock".equals(action) || "sleep".equals(action)) {
                r.content = screenOff(ctx);
                return r;
            }
            if ("ringer_normal".equals(action) || "ringer_vibrate".equals(action)
                    || "ringer_silent".equals(action)) {
                r.content = Volume.ringer(ctx, "ringer_vibrate".equals(action)
                        ? AudioManager.RINGER_MODE_VIBRATE
                        : "ringer_silent".equals(action) ? AudioManager.RINGER_MODE_SILENT
                        : AudioManager.RINGER_MODE_NORMAL);
                return r;
            }
            if ("volume_up".equals(action) || "volume_down".equals(action) || "mute".equals(action)
                    || "unmute".equals(action) || "volume".equals(action)) {
                int stream = Volume.stream(args.optString("stream", "media"));
                if ("mute".equals(action)) {
                    am.adjustStreamVolume(stream, AudioManager.ADJUST_MUTE, 0);
                    r.content = Volume.label(stream) + " muted.";
                    return r;
                }
                if ("unmute".equals(action)) {
                    am.adjustStreamVolume(stream, AudioManager.ADJUST_UNMUTE, 0);
                    if (am.getStreamVolume(stream) == 0) {
                        r.content = Volume.set(ctx, stream, 40);
                    } else {
                        r.content = Volume.label(stream) + " unmuted, "
                                + Math.round(Volume.percent(ctx, stream)) + "%.";
                    }
                    return r;
                }
                float target;
                if (value >= 0) {
                    target = value;
                } else {
                    float current = Volume.percent(ctx, stream);
                    double factor = args.optDouble("factor", Double.NaN);
                    double by = args.optDouble("by", 10);
                    boolean up = "volume_up".equals(action);
                    if (!Double.isNaN(factor) && factor > 0) {
                        if (!up && factor > 1) factor = 1 / factor;
                        if (up && factor < 1) factor = 1 / factor;
                        // "Double it" from silence still has to make some sound.
                        target = (float) Math.max(current * factor, up ? 10 : 0);
                    } else {
                        target = (float) (current + (up ? by : -by));
                    }
                    android.util.Log.i("Tools", "volume " + action + " " + stream + " from " + current
                            + "% -> " + target + "%");
                }
                r.content = Volume.set(ctx, stream, target);
                return r;
            }
            if ("brightness_up".equals(action) || "brightness_down".equals(action) || "brightness".equals(action)) {
                float target;
                if (value >= 0) {
                    target = value;
                    // Only the user's own words ("minimum brightness") may black the screen out;
                    // a near-zero value chosen by the model is raised to a readable 5%.
                    if (target < 5 && !args.optBoolean("explicit", false)) target = 5;
                } else {
                    float current = Brightness.percent(ctx);
                    if (current < 0) current = 50;
                    double factor = args.optDouble("factor", Double.NaN);
                    double by = args.optDouble("by", 15);
                    boolean up = "brightness_up".equals(action);
                    if (!Double.isNaN(factor) && factor > 0) {
                        // "down by half" -> 0.5 even if the model sends 2 with brightness_down.
                        if (!up && factor > 1) factor = 1 / factor;
                        if (up && factor < 1) factor = 1 / factor;
                        target = (float) (current * factor);
                    } else {
                        target = (float) (current + (up ? by : -by));
                    }
                    android.util.Log.i("Tools", "brightness " + action + " from " + current
                            + "% -> " + target + "% (factor " + factor + ", by " + by + ")");
                }
                r.content = Brightness.set(ctx, target);
                return r;
            }
            r.content = "Unknown device action: " + action;
        } catch (SecurityException e) {
            r.content = "Permission needed: " + e.getMessage();
        } catch (Throwable t) {
            r.content = "Couldn't change that setting: " + t.getMessage();
        }
        return r;
    }

    private static Result openApp(Context ctx, JSONObject args) {
        Result r = new Result();
        String query = args.optString("app", "").trim();
        if (query.isEmpty()) {
            r.content = "No app name was provided.";
            return r;
        }
        PackageManager pm = ctx.getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> all = pm.queryIntentActivities(main, 0);
        ResolveInfo best = null;
        int bestScore = 0;
        for (ResolveInfo ri : all) {
            String label;
            try {
                label = ri.loadLabel(pm).toString();
            } catch (Exception e) {
                continue;
            }
            int score = score(query, label, ri.activityInfo.packageName);
            if (score > bestScore) {
                bestScore = score;
                best = ri;
            }
        }
        if (best == null || bestScore < 45) {
            r.content = "No installed app matched \"" + query + "\". Ask the user which app they mean or offer to search the web.";
            return r;
        }
        String label;
        try {
            label = best.loadLabel(pm).toString();
        } catch (Exception e) {
            label = best.activityInfo.packageName;
        }
        r.intent = new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setClassName(best.activityInfo.packageName, best.activityInfo.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        r.chip = "Open " + label;
        r.content = "A tappable button \"Open " + label + "\" is now on screen. Tell the user in one short sentence to tap it.";
        return r;
    }

    private static Result mediaControl(Context ctx, JSONObject args) {
        Result r = new Result();
        String action = args.optString("action", "toggle").toLowerCase(Locale.US);
        int code;
        switch (action) {
            case "play":
                code = KeyEvent.KEYCODE_MEDIA_PLAY;
                break;
            case "pause":
                code = KeyEvent.KEYCODE_MEDIA_PAUSE;
                break;
            case "next":
                code = KeyEvent.KEYCODE_MEDIA_NEXT;
                break;
            case "previous":
                code = KeyEvent.KEYCODE_MEDIA_PREVIOUS;
                break;
            default:
                action = "toggle";
                code = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
                break;
        }
        if (!"pause".equals(action)) markMusic();
        if ("next".equals(action) && MusicQueue.skip(ctx)) {
            r.content = "Skipping to the next song in your queue.";
            return r;
        }
        // Prefer driving the right player's session directly: a bare media key goes to
        // whichever app last held the media button, which is often not Apple Music.
        android.media.session.MediaController target = mediaTarget(ctx);
        if (target != null) {
            try {
                android.media.session.MediaController.TransportControls tc = target.getTransportControls();
                android.media.session.PlaybackState st = target.getPlaybackState();
                boolean playing = st != null
                        && st.getState() == android.media.session.PlaybackState.STATE_PLAYING;
                switch (action) {
                    case "play": tc.play(); break;
                    case "pause": tc.pause(); break;
                    case "next": tc.skipToNext(); break;
                    case "previous": tc.skipToPrevious(); break;
                    default:
                        if (playing) tc.pause(); else tc.play();
                        break;
                }
                android.util.Log.i("Tools", "media " + action + " -> " + target.getPackageName());
                r.content = mediaLine(action);
                return r;
            } catch (Throwable t) {
                android.util.Log.i("Tools", "session control failed: " + t);
            }
        }
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) {
                r.content = "No audio service available.";
                return r;
            }
            am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
            am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
            r.content = mediaLine(action);
        } catch (Exception e) {
            r.content = "Couldn't control playback: " + e.getMessage();
        }
        return r;
    }

    /**
     * Turns the display off a moment from now, so the reply can show and start speaking first.
     * Shizuku's sleep key behaves exactly like a power-button press (the phone's own lock
     * timing applies); the accessibility service's lock-screen action is the fallback.
     */
    static String screenOff(Context ctx) {
        boolean shizuku = ShizukuShell.ready() && ShizukuShell.granted();
        if (!shizuku && !PlaybackService.ready()) {
            return "I can't turn the screen off yet: enable DeepSeek Assist under Accessibility "
                    + "(or allow it in Shizuku), then ask again.";
        }
        StatusToast.working(ctx, "Turning the screen off…");
        new Handler(Looper.getMainLooper()).postDelayed(() -> new Thread(() -> {
            StatusToast.hide();
            boolean done = false;
            if (ShizukuShell.ready() && ShizukuShell.granted()) {
                String out = ShizukuShell.run("input keyevent 223");
                done = !out.toLowerCase(Locale.US).contains("fail");
                android.util.Log.i("Tools", "screen off via sleep key " + (done ? "ok" : out));
            }
            if (!done) {
                done = PlaybackService.lockScreen();
                android.util.Log.i("Tools", "screen off via accessibility lock: " + done);
            }
        }, "screen-off").start(), 1200);
        return "Turning the screen off.";
    }

    private static String mediaLine(String action) {
        switch (action) {
            case "play": return "Resuming.";
            case "pause": return "Paused.";
            case "next": return "Skipping.";
            case "previous": return "Going back.";
            default: return "Done.";
        }
    }

    /** The session to control: whatever is playing, else Apple Music, else the newest session. */
    private static android.media.session.MediaController mediaTarget(Context ctx) {
        try {
            android.media.session.MediaSessionManager manager =
                    (android.media.session.MediaSessionManager)
                            ctx.getSystemService(Context.MEDIA_SESSION_SERVICE);
            if (manager == null) return null;
            List<android.media.session.MediaController> sessions = manager.getActiveSessions(
                    new android.content.ComponentName(ctx, MessageListener.class));
            // Nothing playing ("resume"): prefer their default music app's paused session.
            String preferred = "youtube".equals(new Prefs(ctx).musicApp()) ? YT_MUSIC : APPLE_MUSIC;
            android.media.session.MediaController apple = null;
            for (android.media.session.MediaController c : sessions) {
                if (ctx.getPackageName().equals(c.getPackageName())) continue;
                android.media.session.PlaybackState st = c.getPlaybackState();
                if (st != null && (st.getState() == android.media.session.PlaybackState.STATE_PLAYING
                        || st.getState() == android.media.session.PlaybackState.STATE_BUFFERING)) {
                    return c;
                }
                if (apple == null && preferred.equals(c.getPackageName())) apple = c;
            }
            if (apple != null) return apple;
            for (android.media.session.MediaController c : sessions) {
                if (!ctx.getPackageName().equals(c.getPackageName())) return c;
            }
        } catch (Throwable t) {
            android.util.Log.i("Tools", "session lookup failed: " + t);
        }
        return null;
    }

    static final String APPLE_MUSIC = "com.apple.android.music";
    private static volatile long lastMusicAt;

    private static void markMusic() {
        lastMusicAt = android.os.SystemClock.uptimeMillis();
    }

    /**
     * True for a short while after the assistant started or resumed music. The sheet uses it
     * to end the hands-free loop instead of reopening the mic, which used to pause the song
     * that had just started.
     */
    public static boolean musicStartedRecently() {
        long at = lastMusicAt;
        return at != 0 && android.os.SystemClock.uptimeMillis() - at < 20000;
    }

    /** Off the UI thread, and not the bridge's own looper (send() waits on that). */
    private static final Handler MUSIC;

    static {
        android.os.HandlerThread t = new android.os.HandlerThread("music-control");
        t.start();
        MUSIC = new Handler(t.getLooper());
    }

    static final String YT_MUSIC = "com.google.android.apps.youtube.music";

    private static Result musicQueue(Context ctx, JSONObject args) throws Exception {
        Result r = new Result();
        String action = args.optString("action", "list").toLowerCase(Locale.US);
        String query = args.optString("query", "").trim();
        String asked = args.optString("app", "");
        switch (action) {
            case "play_next":
            case "next":
            case "add": {
                if (query.isEmpty()) {
                    r.content = "Which song should I queue?";
                    return r;
                }
                boolean youtube = queueApp(ctx, asked);
                if (!playerRunning(ctx, youtube)) {
                    // Nothing playing to queue it after: just play it.
                    JSONObject play = new JSONObject().put("query", query)
                            .put("app", youtube ? "youtube_music" : "apple_music");
                    return playMusic(ctx, play);
                }
                r.content = MusicQueue.add(ctx, query, youtube, !"add".equals(action));
                return r;
            }
            case "remove":
                r.content = MusicQueue.remove(ctx, query);
                return r;
            case "clear":
                r.content = MusicQueue.clear(ctx);
                return r;
            default:
                r.content = MusicQueue.list(ctx);
                return r;
        }
    }

    /** Which app a queued song is for: the one they named, else the one playing, else their default. */
    private static boolean queueApp(Context ctx, String asked) {
        String a = asked == null ? "" : asked.toLowerCase(Locale.US);
        if (a.contains("youtube") || a.contains("apple")) return useYouTubeMusic(ctx, a);
        if (sessionPlaying(ctx, YT_MUSIC)) return true;
        if (sessionPlaying(ctx, APPLE_MUSIC)) return false;
        // Both paused (or closed): the one used most recently.
        long yt = lastActive(ctx, YT_MUSIC);
        long apple = lastActive(ctx, APPLE_MUSIC);
        if (yt > 0 || apple > 0) return yt >= apple;
        return useYouTubeMusic(ctx, "");
    }

    /** When the app's player last changed state (0 if it isn't running). */
    private static long lastActive(Context ctx, String pkg) {
        android.media.session.MediaController c = session(ctx, pkg);
        android.media.session.PlaybackState st = c == null ? null : c.getPlaybackState();
        return st == null || c.getMetadata() == null ? 0 : st.getLastPositionUpdateTime();
    }

    /** The app's player is playing or paused on a song (so a queued song has something to follow). */
    static boolean playerRunning(Context ctx, boolean youtube) {
        android.media.session.MediaController c = session(ctx, youtube ? YT_MUSIC : APPLE_MUSIC);
        android.media.session.PlaybackState st = c == null ? null : c.getPlaybackState();
        if (st == null || c.getMetadata() == null) return false;
        int s = st.getState();
        return s == android.media.session.PlaybackState.STATE_PLAYING
                || s == android.media.session.PlaybackState.STATE_PAUSED
                || s == android.media.session.PlaybackState.STATE_BUFFERING;
    }

    /**
     * True when the phone is locked and the music app's player isn't running yet: starting a
     * song then means opening the app, which can't happen over the lock screen. (A running
     * player takes the song directly, locked or not.)
     */
    public static boolean musicNeedsUnlock(Context ctx, JSONObject args) {
        if (!locked(ctx)) return false;
        boolean youtube = useYouTubeMusic(ctx, args == null ? "" : args.optString("app", ""));
        return youtube ? session(ctx, YT_MUSIC) == null : !appleSessionActive(ctx);
    }

    /** A queue request that has to start the song now (nothing playing) while the phone is locked. */
    public static boolean queueNeedsUnlock(Context ctx, JSONObject args) {
        if (!locked(ctx)) return false;
        boolean youtube = queueApp(ctx, args == null ? "" : args.optString("app", ""));
        if (playerRunning(ctx, youtube)) return false;
        return youtube ? session(ctx, YT_MUSIC) == null : !appleSessionActive(ctx);
    }

    public static String musicAppName(Context ctx, JSONObject args) {
        return useYouTubeMusic(ctx, args == null ? "" : args.optString("app", "")) ? "YouTube Music" : "Apple Music";
    }

    private static Result playMusic(Context ctx, JSONObject args) {
        Result r = new Result();
        String query = args.optString("query", "").trim();
        if (query.isEmpty()) {
            r.content = "No song was named.";
            return r;
        }
        if (musicNeedsUnlock(ctx, args)) {
            r.content = "Unlock your phone first. " + musicAppName(ctx, args)
                    + " isn't running, and it can't open over the lock screen.";
            return r;
        }
        MusicQueue.songRequested(ctx);
        markMusic();
        final Context app = ctx.getApplicationContext();
        final boolean youtube = useYouTubeMusic(ctx, args.optString("app", ""));
        r.content = "Playing " + query.replaceAll("[.!?]+$", "") + (youtube ? " on YouTube Music." : " on Apple Music.");
        MUSIC.post(() -> {
            // Work out which song (and so which artist) they mean first: titles alone pick covers.
            Song song = null;
            try {
                song = findSong(query);
            } catch (Exception e) {
                android.util.Log.i("Tools", "song lookup failed: " + e);
            }
            if (youtube) {
                startYouTubeMusic(app, query, song);
                return;
            }
            JSONObject track = null;
            try {
                // Apple's catalogue search, with the artist named so it doesn't pick a cover.
                if (song != null && song.matched) {
                    track = itunesTrack(song.coreTitle() + " by " + song.artist, true);
                    // Apple's web search misses some originals (Radiohead's "Creep"): look in the
                    // artist's catalogue for it (its id plays exactly that song), and failing that
                    // let Apple Music search for the title and artist itself.
                    if (track == null) {
                        try {
                            track = itunesArtistTrack(song.coreTitle(), song.artist);
                        } catch (Exception e) {
                            android.util.Log.i("Tools", "itunes artist lookup failed: " + e);
                        }
                    }
                    if (track == null) {
                        track = new JSONObject().put("trackName", song.coreTitle()).put("artistName", song.artist);
                    }
                }
                if (track == null) track = itunesTrack(query, false);
            } catch (Exception e) {
                android.util.Log.i("Tools", "itunes lookup failed: " + e);
            }
            startMusic(app, query, track);
        });
        return r;
    }

    /** Which app plays: what they asked for ("on YouTube Music"), else their default; must be installed. */
    static boolean useYouTubeMusic(Context ctx, String asked) {
        String a = asked == null ? "" : asked.toLowerCase(Locale.US);
        boolean youtube = a.contains("youtube") ? true
                : a.contains("apple") ? false
                : "youtube".equals(new Prefs(ctx).musicApp());
        if (youtube && !isInstalled(ctx, YT_MUSIC) && isInstalled(ctx, APPLE_MUSIC)) return false;
        if (!youtube && !isInstalled(ctx, APPLE_MUSIC) && isInstalled(ctx, YT_MUSIC)) return true;
        return youtube;
    }

    /**
     * YouTube Music doesn't take "play X" requests from other apps (its media service refuses
     * them and play-from-search only opens the home screen), but it reliably plays a song's
     * watch link. So: find the song's audio track (not the music video), open music.youtube.com/watch?v=ID in
     * YouTube Music, confirm it's playing, then step back out of the app.
     */
    static void startYouTubeMusic(Context ctx, String query, Song song) {
        String searchQuery = query.replaceAll("[.!?]+$", "").trim();
        String wantTrack = song != null ? song.title : searchQuery.replaceAll("(?i)\\s+by\\s+.*$", "").trim();
        String before = sessionTitle(ctx, YT_MUSIC);
        long t0 = android.os.SystemClock.uptimeMillis();
        StringBuilder trace = new StringBuilder("youtube music: '" + searchQuery + "' (was playing '" + before + "')\n");

        StatusToast.working(ctx, "Finding " + searchQuery + " on YouTube Music…");
        String videoId = song != null ? song.videoId : null;
        if (song != null) {
            trace.append("song: '").append(song.title).append("' by ").append(song.artist).append(" (")
                    .append(song.plays).append(" plays, ").append(song.matched ? "best match" : "top result")
                    .append(")\n");
        } else {
            try {
                videoId = youtubeSearchVideoId(searchQuery);
            } catch (Exception e) {
                android.util.Log.i("Tools", "youtube lookup failed: " + e);
            }
        }
        trace.append("video id: ").append(videoId).append(" after ")
                .append(android.os.SystemClock.uptimeMillis() - t0).append(" ms\n");
        // YouTube Music already running: its live player takes "play this" directly, like
        // Apple Music's does, so nothing appears on screen.
        android.media.session.MediaController live = session(ctx, YT_MUSIC);
        if (live != null) {
            if (videoId != null) {
                StatusToast.working(ctx, "Asking YouTube Music to play " + searchQuery + "…");
                try {
                    live.getTransportControls().playFromUri(
                            Uri.parse("https://music.youtube.com/watch?v=" + videoId), null);
                    trace.append("sent play-from-link to the running player\n");
                    if (waitForSessionTrack(ctx, YT_MUSIC, wantTrack, before, 5000)) {
                        playingInBackground(ctx, trace, t0, "link");
                        return;
                    }
                } catch (Throwable t) {
                    trace.append("play-from-link failed: ").append(t).append('\n');
                }
            }
            try {
                Bundle extras = new Bundle();
                extras.putString(MediaStore.EXTRA_MEDIA_FOCUS, MediaStore.Audio.Media.ENTRY_CONTENT_TYPE);
                live.getTransportControls().playFromSearch(searchQuery, extras);
                trace.append("sent play-from-search to the running player\n");
                if (waitForSessionTrack(ctx, YT_MUSIC, wantTrack, before, 5000)) {
                    playingInBackground(ctx, trace, t0, "search");
                    return;
                }
            } catch (Throwable t) {
                trace.append("play-from-search failed: ").append(t).append('\n');
            }
            trace.append("running player didn't switch songs (now '").append(sessionTitle(ctx, YT_MUSIC))
                    .append("'); opening the app\n");
        } else {
            trace.append("YouTube Music not running; opening the app\n");
        }
        try {
            Uri uri = videoId != null
                    ? Uri.parse("https://music.youtube.com/watch?v=" + videoId)
                    : Uri.parse("https://music.youtube.com/search?q=" + Uri.encode(searchQuery));
            ctx.startActivity(new Intent(Intent.ACTION_VIEW, uri).setPackage(YT_MUSIC)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable t) {
            android.util.Log.w("Tools", "couldn't open youtube music", t);
            StatusToast.error(ctx, "Couldn't open YouTube Music");
            return;
        }
        if (videoId == null) {
            // No match found: leave them on the search results to pick one.
            StatusToast.done(ctx, "Opened YouTube Music search for " + searchQuery);
            trace.append("no video found; opened search\n");
            TestReport.write(ctx, "music-test.txt", trace.toString());
            return;
        }
        StatusToast.working(ctx, "Starting " + searchQuery + " in YouTube Music…");
        boolean playing = waitForSessionTrack(ctx, YT_MUSIC, wantTrack, before, 9000);
        String now = sessionTitle(ctx, YT_MUSIC);
        if (playing) {
            markMusic();
            StatusToast.done(ctx, "Playing " + (now.isEmpty() ? searchQuery : now));
        } else {
            StatusToast.error(ctx, "YouTube Music didn't start " + searchQuery);
        }
        trace.append(playing ? "PLAYING" : "NOT playing").append(" after ")
                .append(android.os.SystemClock.uptimeMillis() - t0).append(" ms: '").append(now).append("'\n");
        trace.append("front window before leaving: ").append(PlaybackService.activePackage()).append('\n');
        // Step back out of YouTube Music (playback continues) so the user isn't left in it.
        leaveApp(ctx, YT_MUSIC);
        sleepQuietly(500);
        trace.append("front window after leaving: ").append(PlaybackService.activePackage()).append('\n');
        TestReport.write(ctx, "music-test.txt", trace.toString());
    }

    private static void playingInBackground(Context ctx, StringBuilder trace, long t0, String how) {
        markMusic();
        String now = sessionTitle(ctx, YT_MUSIC);
        StatusToast.done(ctx, "Playing " + now);
        trace.append("PLAYING in the background (").append(how).append(") after ")
                .append(android.os.SystemClock.uptimeMillis() - t0).append(" ms: '").append(now).append("'\n");
        TestReport.write(ctx, "music-test.txt", trace.toString());
    }

    /** A song on YouTube Music: its album-track video id, title, artist and play count. */
    static final class Song {
        String videoId;
        String title;
        String artist;
        long plays;
        /** True when its title (plus artist) is what they said, not just YouTube's top result. */
        boolean matched;

        String coreTitle() {
            String core = coreTitleOf(title);
            return core.isEmpty() ? title : core;
        }
    }

    private static final java.util.Set<String> FILLER_WORDS = new java.util.HashSet<>(java.util.Arrays.asList(
            "by", "song", "the", "track", "from", "feat", "ft", "featuring", "and", "a"));
    /** Other versions of a song: only picked when they asked for one ("acoustic creep"). */
    private static final java.util.Set<String> VERSION_WORDS = new java.util.HashSet<>(java.util.Arrays.asList(
            "live", "remix", "mix", "acoustic", "sped", "slowed", "reverb", "karaoke", "instrumental",
            "cover", "nightcore", "lofi", "piano", "demo", "unplugged"));

    /**
     * The song they mean, from YouTube Music's search filtered to Songs (album tracks, not music
     * videos). Of the results whose title is what they said, with anything else they said being
     * the artist's name, it takes the most played: "dreams" is Fleetwood Mac, not "Bad Dreams"
     * by someone else, and "hurt by nine inch nails" is theirs, not Johnny Cash's. If nothing
     * fits that well (a misheard title, an artist's name), YouTube Music's top result.
     */
    static Song findSong(String query) throws Exception {
        String q = query.replaceAll("[.!?]+$", "").trim();
        if (q.isEmpty()) return null;
        HttpURLConnection c = (HttpURLConnection) new URL(
                "https://music.youtube.com/youtubei/v1/search?prettyPrint=false").openConnection();
        c.setConnectTimeout(6000);
        c.setReadTimeout(8000);
        c.setDoOutput(true);
        c.setRequestMethod("POST");
        c.setRequestProperty("Content-Type", "application/json");
        c.setRequestProperty("Origin", "https://music.youtube.com");
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                + "(KHTML, like Gecko) Chrome/130.0 Safari/537.36");
        JSONObject client = new JSONObject().put("clientName", "WEB_REMIX")
                .put("clientVersion", "1.20241106.01.00").put("hl", "en").put("gl", "US");
        JSONObject body = new JSONObject()
                .put("context", new JSONObject().put("client", client))
                .put("query", q)
                .put("params", "EgWKAQIIAWoMEA4QChADEAQQCRAF"); // filter: Songs
        JSONObject response;
        try {
            try (OutputStream out = c.getOutputStream()) {
                out.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
            if (c.getResponseCode() != 200) return null;
            response = new JSONObject(read(c.getInputStream()));
        } finally {
            c.disconnect();
        }
        List<Song> songs = new ArrayList<>();
        collectSongs(response, songs);
        if (songs.isEmpty()) return null;
        java.util.Set<String> said = songWords(q);
        Song best = null;
        for (Song s : songs) {
            if (!matchesRequest(s.title, s.artist, said)) continue;
            if (best == null || s.plays > best.plays) best = s;
        }
        if (best != null) {
            best.matched = true;
            return best;
        }
        return songs.get(0);
    }

    /** True if the title is what they asked for and every other word they said is the artist's. */
    private static boolean matchesRequest(String title, String artist, java.util.Set<String> said) {
        java.util.Set<String> core = songWords(coreTitleOf(title));
        java.util.Set<String> full = songWords(title);
        if (core.isEmpty()) core = full;
        if (core.isEmpty() || !said.containsAll(core)) return false;
        java.util.Set<String> by = songWords(artist);
        for (String w : said) {
            if (!core.contains(w) && !full.contains(w) && !by.contains(w) && !FILLER_WORDS.contains(w)) return false;
        }
        for (String v : VERSION_WORDS) {
            if (full.contains(v) && !said.contains(v)) return false;
        }
        return true;
    }

    /** The title without "(2004 Remaster)", "[feat. X]" or " - Single Edit". */
    private static String coreTitleOf(String title) {
        if (title == null) return "";
        return title.replaceAll("\\([^)]*\\)|\\[[^\\]]*\\]", " ").replaceAll("\\s+-\\s+.*$", "")
                .replaceAll("\\s+", " ").trim();
    }

    static java.util.Set<String> songWords(String s) {
        java.util.Set<String> out = new java.util.HashSet<>();
        if (s == null) return out;
        for (String w : s.toLowerCase(Locale.US).replace("'", "").replace("\u2019", "")
                .split("[^\\p{L}\\p{N}]+")) {
            if (!w.isEmpty()) out.add(w);
        }
        return out;
    }

    /** The song rows of a YouTube Music search response, in order (at most 10). */
    private static void collectSongs(Object o, List<Song> out) {
        if (out.size() >= 10) return;
        if (o instanceof JSONObject) {
            JSONObject j = (JSONObject) o;
            JSONObject row = j.optJSONObject("musicResponsiveListItemRenderer");
            if (row != null) {
                Song s = songFrom(row);
                if (s != null) out.add(s);
                return;
            }
            java.util.Iterator<String> keys = j.keys();
            while (keys.hasNext()) collectSongs(j.opt(keys.next()), out);
        } else if (o instanceof JSONArray) {
            JSONArray a = (JSONArray) o;
            for (int i = 0; i < a.length(); i++) collectSongs(a.opt(i), out);
        }
    }

    /** One result row: columns are title, "Artist • Album • 4:55" and "3.5B plays". */
    private static Song songFrom(JSONObject row) {
        JSONObject item = row.optJSONObject("playlistItemData");
        String id = item == null ? "" : item.optString("videoId", "");
        JSONArray cols = row.optJSONArray("flexColumns");
        if (id.length() != 11 || cols == null || cols.length() < 2) return null;
        List<String> text = new ArrayList<>();
        for (int i = 0; i < cols.length(); i++) {
            StringBuilder sb = new StringBuilder();
            JSONObject col = cols.optJSONObject(i);
            JSONObject renderer = col == null ? null : col.optJSONObject("musicResponsiveListItemFlexColumnRenderer");
            JSONObject t = renderer == null ? null : renderer.optJSONObject("text");
            JSONArray runs = t == null ? null : t.optJSONArray("runs");
            for (int k = 0; runs != null && k < runs.length(); k++) {
                JSONObject run = runs.optJSONObject(k);
                if (run != null) sb.append(run.optString("text", ""));
            }
            text.add(sb.toString());
        }
        Song s = new Song();
        s.videoId = id;
        s.title = text.get(0).trim();
        s.artist = text.get(1).split(" \u2022 ")[0].trim();
        s.plays = text.size() > 2 ? parsePlays(text.get(2)) : 0;
        return s.title.isEmpty() ? null : s;
    }

    private static long parsePlays(String s) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("([\\d.]+)\\s*([KMB]?)\\s+plays?").matcher(s);
        if (!m.find()) return 0;
        try {
            double v = Double.parseDouble(m.group(1));
            String unit = m.group(2);
            return (long) (v * ("B".equals(unit) ? 1e9 : "M".equals(unit) ? 1e6 : "K".equals(unit) ? 1e3 : 1));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** First video for the search on YouTube (no API key; reads the results page). */
    private static String youtubeSearchVideoId(String query) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL("https://www.youtube.com/results?search_query="
                + java.net.URLEncoder.encode(query + " official audio", "UTF-8")).openConnection();
        c.setConnectTimeout(6000);
        c.setReadTimeout(8000);
        // Desktop page: its results are plain JSON (the mobile page escapes them).
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                + "(KHTML, like Gecko) Chrome/130.0 Safari/537.36");
        c.setRequestProperty("Accept-Language", "en-US,en;q=0.9");
        try (InputStream in = c.getInputStream()) {
            byte[] buf = new byte[64 * 1024];
            StringBuilder sb = new StringBuilder();
            java.util.regex.Pattern p = java.util.regex.Pattern.compile(
                    "(?:\"videoId\":\"|\\\\x22videoId\\\\x22:\\\\x22)([A-Za-z0-9_-]{11})");
            int n;
            while ((n = in.read(buf)) > 0 && sb.length() < 2_000_000) {
                sb.append(new String(buf, 0, n, StandardCharsets.UTF_8));
                java.util.regex.Matcher m = p.matcher(sb);
                if (m.find()) return m.group(1);
            }
        } finally {
            c.disconnect();
        }
        return null;
    }

    /** Polls until the given app plays the wanted track (or a new track, if titles differ). */
    private static boolean waitForSessionTrack(Context ctx, String pkg, String wantTrack, String before,
                                               long timeoutMs) {
        long deadline = android.os.SystemClock.uptimeMillis() + timeoutMs;
        String want = matchKey(wantTrack);
        while (android.os.SystemClock.uptimeMillis() < deadline) {
            if (sessionPlaying(ctx, pkg)) {
                String now = sessionTitle(ctx, pkg);
                String key = matchKey(now);
                if (want.isEmpty() || key.isEmpty()) return true;
                if (key.contains(want) || want.contains(key)) return true;
                if (before != null && !before.equals(now) && !now.isEmpty()) return true;
            }
            sleepQuietly(300);
        }
        return false;
    }

    static android.media.session.MediaController session(Context ctx, String pkg) {
        try {
            android.media.session.MediaSessionManager manager =
                    (android.media.session.MediaSessionManager) ctx.getSystemService(Context.MEDIA_SESSION_SERVICE);
            if (manager == null) return null;
            for (android.media.session.MediaController c : manager.getActiveSessions(
                    new android.content.ComponentName(ctx, MessageListener.class))) {
                if (pkg.equals(c.getPackageName())) return c;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static boolean sessionPlaying(Context ctx, String pkg) {
        android.media.session.MediaController c = session(ctx, pkg);
        android.media.session.PlaybackState state = c == null ? null : c.getPlaybackState();
        if (state == null) return false;
        int s = state.getState();
        return s == android.media.session.PlaybackState.STATE_PLAYING
                || s == android.media.session.PlaybackState.STATE_BUFFERING
                || s == android.media.session.PlaybackState.STATE_CONNECTING;
    }

    private static String sessionTitle(Context ctx, String pkg) {
        android.media.session.MediaController c = session(ctx, pkg);
        android.media.MediaMetadata md = c == null ? null : c.getMetadata();
        String t = md == null ? null : md.getString(android.media.MediaMetadata.METADATA_KEY_TITLE);
        return t == null ? "" : t;
    }

    /**
     * Runs on the music-control thread. Order: Apple Music's media session (silent, no UI),
     * then the patched voice receiver, and only then opening the app. Success means the
     * requested song is playing, not merely that something is playing.
     *
     * With the song's catalogue id (Apple's trackId, from the iTunes lookup) Apple Music is
     * asked to play exactly that song (playExact). Its own search, given "Hey Jude The Beatles",
     * can play a different song altogether ("Hey" by Fatima Rainey), and it plays nothing at all
     * while several sources are in its queue (it won't replace the queue without asking). From a
     * closed Apple Music the receiver's search still has to start the player; then the song it
     * chose is checked and replaced by the exact one if it's wrong. Each step goes to
     * Download/DeepSeekAssist/apple-music-test.txt.
     */
    static void startMusic(Context ctx, String query, JSONObject track) {
        boolean apple = isInstalled(ctx, APPLE_MUSIC);
        String trackUrl = track == null ? null : track.optString("trackViewUrl", null);
        String trackTitle = track == null ? null : track.optString("trackName", null);
        String trackArtist = track == null ? null : track.optString("artistName", null);
        // A known title (from the lookups): then only that song counts as playing.
        boolean exact = trackTitle != null && !trackTitle.isEmpty();
        long id = track == null ? 0 : track.optLong("trackId", 0);
        String trackId = id > 0 && exact ? String.valueOf(id) : null;
        boolean triedId = false;
        String wantTrack = exact
                ? trackTitle : query.replaceAll("(?i)\\s+by\\s+.*$", "").replaceAll("[.!?]+$", "").trim();
        String searchQuery = exact
                ? (trackTitle + (trackArtist == null || trackArtist.isEmpty()
                        ? "" : " " + trackArtist))
                : query.replaceAll("[.!?]+$", "");
        String song = wantTrack + (trackArtist == null || trackArtist.isEmpty() ? "" : " by " + trackArtist);
        if (!apple) {
            StatusToast.done(ctx, "Opening " + song);
            openTrack(ctx, query, trackUrl, false);
            return;
        }
        appleTrace = new StringBuilder();
        String before = appleTitle(ctx);
        boolean running = appleSessionActive(ctx);
        appleTrace(ctx, "apple music: '" + query + "' -> '" + trackTitle + "' by " + trackArtist + " (id " + trackId
                + "), " + (running ? "running, playing '" + before + "'" : "not running"));
        if (!running) {
            StatusToast.working(ctx, "Starting Apple Music in the background…");
            // Apple Music isn't running: vivo won't let us connect to its player, so go straight
            // to the patched in-app receiver (what the Jovi stand-in does), which starts it and
            // has it search. The id goes along for a receiver that can play by id instead.
            long t0 = android.os.SystemClock.uptimeMillis();
            boolean sent = MusicBridge.broadcast(ctx, "playFromSearch", searchQuery, trackTitle, trackArtist, trackId);
            // Its player takes a few seconds to come up (about 5 s on 2026-11-16). vivo skips
            // broadcasts to a fully closed app unless Apple Music may auto-start; then it never
            // comes up, and opening the app is the way.
            boolean woke = false;
            for (int i = 0; sent && i < 32 && !woke; i++) {
                sleepQuietly(250);
                woke = appleSessionActive(ctx);
            }
            appleTrace(ctx, "receiver " + (sent ? "sent" : "missing") + "; player " + (woke
                    ? "up after " + (android.os.SystemClock.uptimeMillis() - t0) + " ms" : "not up after 8 s"));
            if (woke && trackId != null) {
                // Apple Music chose a song with its own search, or (with several songs in its
                // saved queue) refused to and resumed the saved one. Check, and switch to the
                // exact song if it's not the one.
                if (settlesOnSong(ctx, trackTitle, trackArtist, 6000)) {
                    appleTrace(ctx, "its search played it: '" + appleTitle(ctx) + "' by " + appleArtist(ctx));
                    markMusic();
                    StatusToast.done(ctx, "Playing " + song);
                    return;
                }
                appleTrace(ctx, "it's on '" + appleTitle(ctx) + "' by " + appleArtist(ctx)
                        + (isApplePlaying(ctx) ? "" : " (not playing)") + "; playing the exact song");
                triedId = true;
                if (playExact(ctx, trackId, trackTitle, trackArtist)) {
                    // In case its search was still going and lands on top of it.
                    sleepQuietly(1500);
                    if (!sameTitle(appleTitle(ctx), trackTitle)) {
                        appleTrace(ctx, "then it switched to '" + appleTitle(ctx) + "'; once more");
                        playExact(ctx, trackId, trackTitle, trackArtist);
                    }
                    markMusic();
                    StatusToast.done(ctx, "Playing " + song);
                    return;
                }
            } else if (woke && waitForTrack(ctx, wantTrack, before, 6000, exact)) {
                appleTrace(ctx, "its search played '" + appleTitle(ctx) + "' by " + appleArtist(ctx));
                markMusic();
                StatusToast.done(ctx, "Playing " + song);
                return;
            }
            if (!woke) {
                // Closed and not allowed to auto-start: the player connection would fail too, so
                // open Apple Music right away instead of waiting on attempts that can't work.
                fallbackPlay(ctx, query, searchQuery, trackUrl, wantTrack, trackTitle, trackArtist, before, trackId);
                return;
            }
        }
        StatusToast.working(ctx, "Asking Apple Music to play " + song + "…");
        if (trackId != null && !triedId) {
            if (playExact(ctx, trackId, trackTitle, trackArtist)) {
                markMusic();
                StatusToast.done(ctx, "Playing " + song);
                return;
            }
            appleTrace(ctx, "the exact song didn't start; asking Apple Music to search");
        }
        String bridged = MusicBridge.send(ctx, "playFromSearch", searchQuery, trackTitle, trackArtist);
        if (waitForTrack(ctx, wantTrack, before, 5000, exact)) {
            appleTrace(ctx, "its search (" + bridged + ") played '" + appleTitle(ctx) + "' by " + appleArtist(ctx));
            markMusic();
            StatusToast.done(ctx, "Playing " + song);
            return;
        }
        if ("ok".equals(bridged)) {
            // The session accepted it but nothing started (e.g. the player process was cold).
            // Try the patched in-app voice receiver, which plays from inside Apple Music.
            boolean second = MusicBridge.broadcast(ctx, "playFromSearch", searchQuery,
                    trackTitle, trackArtist, trackId);
            if (waitForTrack(ctx, wantTrack, before, 3500, exact)) {
                appleTrace(ctx, "its search (receiver " + second + ") played '" + appleTitle(ctx) + "'");
                markMusic();
                StatusToast.done(ctx, "Playing " + song);
                return;
            }
        }
        appleTrace(ctx, "Apple Music didn't start it ('" + appleTitle(ctx) + "'); opening it and retrying");
        fallbackPlay(ctx, query, searchQuery, trackUrl, wantTrack, trackTitle, trackArtist, before, trackId);
    }

    private static void fallbackPlay(Context ctx, String query, String searchQuery,
                                     String trackUrl, String wantTrack, String title,
                                     String artist, String before, String trackId) {
        boolean exact = title != null && !title.isEmpty();
        appleTrace(ctx, "opening Apple Music " + (trackUrl != null ? "on the song's page" : "on a search"));
        StatusToast.working(ctx, "Opening Apple Music…");
        openTrack(ctx, query, trackUrl, true);
        MUSIC.postDelayed(() -> {
            // Send as soon as Apple Music's player session is up rather than after a fixed delay.
            for (int i = 0; i < 16 && !appleSessionActive(ctx); i++) sleepQuietly(200);
            String how = null;
            if (trackId != null) {
                // Opening the song's page can start it by itself (it did on 2026-11-16).
                if (settlesOnSong(ctx, title, artist, 2500)) how = "its page";
                else if (playExact(ctx, trackId, title, artist)) how = "the exact song";
            }
            if (how == null) {
                StatusToast.working(ctx, "Asking Apple Music to play " + wantTrack + "…");
                String retry = MusicBridge.send(ctx, "playFromSearch", searchQuery, title, artist);
                if (waitForTrack(ctx, wantTrack, before, 4000, exact)) how = "its search (" + retry + ")";
            }
            if (how != null) {
                appleTrace(ctx, "playing '" + appleTitle(ctx) + "' by " + appleArtist(ctx) + " via " + how);
                markMusic();
                StatusToast.done(ctx, "Playing " + wantTrack + (artist == null || artist.isEmpty() ? "" : " by " + artist));
                // Close Apple Music's screen (playback continues) so the user isn't left in it.
                leaveApp(ctx, APPLE_MUSIC);
            } else {
                appleTrace(ctx, "still not it ('" + appleTitle(ctx) + "'); pressing play on its screen");
                StatusToast.working(ctx, "Pressing play in Apple Music…");
                new Handler(Looper.getMainLooper()).post(() -> clickPlayAndMinimize(ctx, wantTrack));
            }
        }, 300);
    }

    /**
     * Polls until Apple Music plays the wanted track. exact: only a song with that title (see
     * sameTitle); otherwise (a title guessed from what they said) anything close, or any new song.
     */
    private static boolean waitForTrack(Context ctx, String wantTrack, String before, long timeoutMs,
                                        boolean exact) {
        long deadline = android.os.SystemClock.uptimeMillis() + timeoutMs;
        String want = matchKey(wantTrack);
        while (android.os.SystemClock.uptimeMillis() < deadline) {
            if (isApplePlaying(ctx)) {
                String now = appleTitle(ctx);
                if (exact) {
                    if (sameTitle(now, wantTrack)) return true;
                } else {
                    String key = matchKey(now);
                    if (want.isEmpty() || key.isEmpty()) return true;
                    if (key.contains(want) || want.contains(key)) return true;
                    if (before != null && !before.equals(now) && !now.isEmpty()) return true;
                }
            }
            try {
                Thread.sleep(300);
            } catch (InterruptedException e) {
                return false;
            }
        }
        return false;
    }

    /**
     * Plays the exact catalogue song: by its id, and if Apple Music ignores that, by putting it
     * next in Apple Music's queue and skipping to it. Needs Apple Music's player running.
     */
    private static boolean playExact(Context ctx, String trackId, String title, String artist) {
        return playById(ctx, trackId, title) || playNextAndSkip(ctx, trackId, title, artist);
    }

    /**
     * Plays one catalogue song by its id through Apple Music's player: its "play this item"
     * (as when a song is picked in Android Auto), which looks nothing up. True once that song
     * plays. Normally it does within a second.
     */
    private static boolean playById(Context ctx, String trackId, String title) {
        long t0 = android.os.SystemClock.uptimeMillis();
        String sent = MusicBridge.send(ctx, "playFromMediaId", trackId);
        if (!"ok".equals(sent)) {
            appleTrace(ctx, "play by id " + trackId + ": " + sent);
            return false;
        }
        if (waitForTitle(ctx, title, 4000)) {
            appleTrace(ctx, "play by id " + trackId + ": playing '" + appleTitle(ctx) + "' by " + appleArtist(ctx)
                    + " after " + (android.os.SystemClock.uptimeMillis() - t0) + " ms");
            return true;
        }
        appleTrace(ctx, "play by id " + trackId + ": ignored, still '" + appleTitle(ctx) + "' after 4 s");
        return false;
    }

    /**
     * Apple Music sometimes ignores "play this id" (seen on 2026-11-16 right after a cold start,
     * with several songs left in its saved queue), while its Play Next still works there. So:
     * put the song right after the current one through the patched receiver, then skip to it.
     * The rest of its queue stays.
     */
    private static boolean playNextAndSkip(Context ctx, String trackId, String title, String artist) {
        long t0 = android.os.SystemClock.uptimeMillis();
        MusicBridge.QueueAnswer a = MusicBridge.queueInAppleMusic(ctx, trackId, title, artist, true, 8000);
        appleTrace(ctx, "play next " + trackId + ": " + a);
        // Not seen = sent, but the receiver didn't spot the title arrive; it may still be there.
        if (a.code != MusicBridge.QUEUE_QUEUED && a.code != MusicBridge.QUEUE_NOT_SEEN) return false;
        String skipped = MusicBridge.send(ctx, "next", null);
        if (waitForTitle(ctx, title, 5000)) {
            appleTrace(ctx, "skipped to it (" + skipped + "): playing '" + appleTitle(ctx) + "' by "
                    + appleArtist(ctx) + " after " + (android.os.SystemClock.uptimeMillis() - t0) + " ms");
            return true;
        }
        appleTrace(ctx, "skipped (" + skipped + ") but it's playing '" + appleTitle(ctx) + "'");
        return false;
    }

    /** Polls until Apple Music plays a song with this title (see sameTitle). */
    private static boolean waitForTitle(Context ctx, String title, long timeoutMs) {
        long deadline = android.os.SystemClock.uptimeMillis() + timeoutMs;
        while (android.os.SystemClock.uptimeMillis() < deadline) {
            if (isApplePlaying(ctx) && sameTitle(appleTitle(ctx), title)) return true;
            sleepQuietly(250);
        }
        return false;
    }

    /** What startMusic did with Apple Music, for tests (Download/DeepSeekAssist/apple-music-test.txt). */
    private static StringBuilder appleTrace = new StringBuilder();

    private static void appleTrace(Context ctx, String line) {
        android.util.Log.i("Tools", line);
        appleTrace.append(line).append('\n');
        TestReport.write(ctx, "apple-music-test.txt", appleTrace.toString());
    }

    /**
     * Waits for Apple Music to start playing; true if it's the song asked for. A wrong song gets
     * a moment in case the player's title lags behind the song it just started.
     */
    private static boolean settlesOnSong(Context ctx, String title, String artist, long timeoutMs) {
        long deadline = android.os.SystemClock.uptimeMillis() + timeoutMs;
        long wrongSince = -1;
        while (android.os.SystemClock.uptimeMillis() < deadline) {
            if (isApplePlaying(ctx)) {
                if (sameSong(appleTitle(ctx), appleArtist(ctx), title, artist)) return true;
                long now = android.os.SystemClock.uptimeMillis();
                if (wrongSince < 0) wrongSince = now;
                else if (now - wrongSince >= 1200) return false;
            }
            sleepQuietly(250);
        }
        return false;
    }

    /**
     * The same song: the same title, allowing for "(Remastered 2009)" or " - Single Edit", by the
     * same artist (when both are known). Not a song whose title merely starts or ends the same:
     * "Hey" isn't "Hey Jude".
     */
    static boolean sameSong(String nowTitle, String nowArtist, String title, String artist) {
        if (!sameTitle(nowTitle, title)) return false;
        String want = matchKey(artist);
        String now = matchKey(nowArtist);
        return want.isEmpty() || now.isEmpty() || now.contains(want) || want.contains(now);
    }

    static boolean sameTitle(String nowTitle, String title) {
        String want = titleKey(coreTitleOf(title));
        String now = titleKey(coreTitleOf(nowTitle));
        if (want.isEmpty() || now.isEmpty()) return false;
        // "Creep (Acoustic)" isn't the "Creep" they asked for.
        if (otherVersion(nowTitle, songWords(title))) return false;
        return now.equals(want) || titleKey(nowTitle).equals(titleKey(title));
    }

    /** Letters and digits of any script, lower case (matchKey drops non-Latin titles entirely). */
    private static String titleKey(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
    }

    private static String appleArtist(Context ctx) {
        android.media.session.MediaController c = session(ctx, APPLE_MUSIC);
        android.media.MediaMetadata md = c == null ? null : c.getMetadata();
        String a = md == null ? null : md.getString(android.media.MediaMetadata.METADATA_KEY_ARTIST);
        return a == null ? "" : a;
    }

    /** True if Apple Music is running with a media session (so its player accepts connections). */
    static boolean appleSessionActive(Context ctx) {
        try {
            android.media.session.MediaSessionManager manager =
                    (android.media.session.MediaSessionManager)
                            ctx.getSystemService(Context.MEDIA_SESSION_SERVICE);
            if (manager == null) return false;
            for (android.media.session.MediaController c : manager.getActiveSessions(
                    new android.content.ComponentName(ctx, MessageListener.class))) {
                if (APPLE_MUSIC.equals(c.getPackageName())) return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static String appleTitle(Context ctx) {
        try {
            android.media.session.MediaSessionManager manager =
                    (android.media.session.MediaSessionManager)
                            ctx.getSystemService(Context.MEDIA_SESSION_SERVICE);
            if (manager == null) return "";
            for (android.media.session.MediaController c : manager.getActiveSessions(
                    new android.content.ComponentName(ctx, MessageListener.class))) {
                if (!APPLE_MUSIC.equals(c.getPackageName())) continue;
                android.media.MediaMetadata md = c.getMetadata();
                if (md == null) return "";
                String t = md.getString(android.media.MediaMetadata.METADATA_KEY_TITLE);
                return t == null ? "" : t;
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    private static void clickPlayAndMinimize(Context ctx, String wantTrack) {
        Handler handler = new Handler(Looper.getMainLooper());
        if (PlaybackService.ready()) {
            PlaybackService.setTrack(wantTrack);
            handler.postDelayed(PlaybackService::clickPlay, 1200);
        }
        handler.postDelayed(() -> MUSIC.post(() -> leaveApp(ctx, APPLE_MUSIC)), 2600);
    }

    private static void minimizeAssistant(Context ctx) {
        try {
            ctx.startActivity(new Intent(ctx, AssistActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                            | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
        } catch (Throwable ignored) {
        }
    }

    private static void openTrack(Context ctx, String query, String trackUrl, boolean apple) {
        try {
            Intent view = new Intent(Intent.ACTION_VIEW,
                    Uri.parse(trackUrl != null ? trackUrl
                            : "https://music.apple.com/us/search?term=" + Uri.encode(query)))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (apple) {
                view.setClassName("com.apple.android.music",
                        "com.apple.android.music.common.MainActivity");
            }
            ctx.startActivity(view);
        } catch (Throwable ignored) {
        }
    }

    private static boolean isApplePlaying(Context ctx) {
        try {
            android.media.session.MediaSessionManager manager =
                    (android.media.session.MediaSessionManager)
                            ctx.getSystemService(Context.MEDIA_SESSION_SERVICE);
            if (manager != null) {
                for (android.media.session.MediaController controller :
                        manager.getActiveSessions(new android.content.ComponentName(
                                ctx, MessageListener.class))) {
                    if ("com.apple.android.music".equals(controller.getPackageName())) {
                        android.media.session.PlaybackState state = controller.getPlaybackState();
                        if (state == null) return false;
                        int playback = state.getState();
                        return playback == android.media.session.PlaybackState.STATE_PLAYING
                                || playback == android.media.session.PlaybackState.STATE_BUFFERING
                                || playback == android.media.session.PlaybackState.STATE_CONNECTING;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /** strict: only the right title by the right artist (not another version), else null. */
    static JSONObject itunesTrack(String query, boolean strict) throws Exception {
        String title = query == null ? "" : query.trim();
        String artist = null;
        int by = title.toLowerCase(Locale.US).lastIndexOf(" by ");
        if (by > 0) {
            artist = title.substring(by + 4).trim();
            title = title.substring(0, by).trim();
        }
        String term = matchKey(title) + (artist == null ? "" : " " + matchKey(artist));
        String json = get("https://itunes.apple.com/search?term=" + Uri.encode(term)
                + "&entity=song&limit=25");
        JSONObject o = new JSONObject(json);
        JSONArray arr = o.optJSONArray("results");
        if (arr == null || arr.length() == 0) return null;
        String wantTitle = matchKey(title);
        String wantArtist = matchKey(artist);
        java.util.Set<String> said = songWords(query);
        // Best: the exact title (ignoring "(2011 Remaster)") by the right artist, and not a
        // remix, live or acoustic version they didn't ask for.
        for (int i = 0; i < arr.length() && !wantTitle.isEmpty(); i++) {
            JSONObject t = arr.getJSONObject(i);
            String an = matchKey(t.optString("artistName"));
            boolean artistMatch = wantArtist.isEmpty() || an.contains(wantArtist) || wantArtist.contains(an);
            if (artistMatch && matchKey(coreTitleOf(t.optString("trackName"))).equals(wantTitle)
                    && !otherVersion(t.optString("trackName"), said)) {
                android.util.Log.i("Tools", "itunes exact match " + title + " / " + artist
                        + " -> " + t.optString("trackName") + " / " + t.optString("artistName"));
                return t;
            }
        }
        JSONObject fallback = null;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject t = arr.getJSONObject(i);
            String tn = matchKey(t.optString("trackName"));
            String an = matchKey(t.optString("artistName"));
            if (wantTitle.isEmpty()) continue;
            boolean titleMatch = tn.equals(wantTitle) || tn.contains(wantTitle) || wantTitle.contains(tn);
            boolean artistMatch = wantArtist.isEmpty() || an.contains(wantArtist) || wantArtist.contains(an);
            if (titleMatch && artistMatch && !otherVersion(t.optString("trackName"), said)) {
                android.util.Log.i("Tools", "itunes match " + title + " / " + artist
                        + " -> " + t.optString("trackName") + " / " + t.optString("artistName"));
                return t;
            }
            if (fallback == null && titleMatch) fallback = t;
        }
        if (strict) return null;
        JSONObject first = arr.getJSONObject(0);
        android.util.Log.i("Tools", "itunes fallback for " + query + " -> "
                + first.optString("trackName") + " / " + first.optString("artistName"));
        return fallback != null ? fallback : first;
    }

    /**
     * The song in the artist's own catalogue, for when Apple's web search leaves the original
     * out (searching Radiohead's "Creep" only finds the acoustic version). Takes the album
     * version over an EP or single. Null if the artist or the title isn't found.
     */
    static JSONObject itunesArtistTrack(String title, String artist) throws Exception {
        String wantTitle = matchKey(coreTitleOf(title));
        String wantArtist = matchKey(artist);
        if (wantTitle.isEmpty() || wantArtist.isEmpty()) return null;
        JSONArray artists = new JSONObject(get("https://itunes.apple.com/search?term=" + Uri.encode(artist)
                + "&entity=musicArtist&limit=5")).optJSONArray("results");
        long artistId = 0;
        for (int i = 0; artists != null && i < artists.length() && artistId == 0; i++) {
            JSONObject a = artists.getJSONObject(i);
            if (matchKey(a.optString("artistName")).equals(wantArtist)) artistId = a.optLong("artistId");
        }
        if (artistId == 0) return null;
        JSONArray songs = new JSONObject(get("https://itunes.apple.com/lookup?id=" + artistId
                + "&entity=song&limit=200")).optJSONArray("results");
        java.util.Set<String> said = songWords(title);
        JSONObject single = null;
        for (int i = 0; songs != null && i < songs.length(); i++) {
            JSONObject t = songs.getJSONObject(i);
            if (!"track".equals(t.optString("wrapperType"))) continue;
            String name = t.optString("trackName");
            if (!matchKey(coreTitleOf(name)).equals(wantTitle) || otherVersion(name, said)) continue;
            String album = t.optString("collectionName");
            if (!album.endsWith(" - EP") && !album.endsWith(" - Single")) {
                android.util.Log.i("Tools", "itunes artist match " + title + " / " + artist
                        + " -> " + name + " (" + album + ")");
                return t;
            }
            if (single == null) single = t;
        }
        return single;
    }

    /** A remix, live, acoustic... version that they didn't ask for. */
    private static boolean otherVersion(String title, java.util.Set<String> said) {
        java.util.Set<String> words = songWords(title);
        for (String v : VERSION_WORDS) {
            if (words.contains(v) && !said.contains(v)) return true;
        }
        return false;
    }

    static String matchKey(String s) {
        return s == null ? "" : s.toLowerCase(Locale.US).replaceAll("[^a-z0-9]", "");
    }

    private static String get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(10000);
        try {
            int code = c.getResponseCode();
            if (code != 200) throw new IllegalStateException("HTTP " + code);
            return read(c.getInputStream());
        } finally {
            c.disconnect();
        }
    }

    private static Result setTimer(Context ctx, JSONObject args) {
        Result r = new Result();
        int seconds = args.optInt("seconds", 0);
        if (seconds <= 0) {
            r.content = "No valid duration was given.";
            return r;
        }
        String label = args.optString("label", "").trim();
        try {
            boolean google = isInstalled(ctx, "com.google.android.deskclock");
            Intent intent = new Intent(AlarmClock.ACTION_SET_TIMER)
                    .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    .putExtra(AlarmClock.EXTRA_MESSAGE, label)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (google) intent.setPackage("com.google.android.deskclock");
            if (intent.resolveActivity(ctx.getPackageManager()) == null) {
                r.content = "No clock app can set a timer.";
                return r;
            }
            StatusToast.working(ctx, "Opening Clock to start your " + duration(seconds) + " timer…");
            ctx.startActivity(intent);
            Handler handler = new Handler(Looper.getMainLooper());
            if (google) {
                final String started = "Timer started: " + duration(seconds);
                handler.postDelayed(() -> StatusToast.done(ctx, started), 2700);
                AssistantSchedule.saveTimer(ctx, seconds, label);
                PlaybackService.pressClockStart();
                handler.postDelayed(() -> {
                    try {
                        ctx.startActivity(new Intent(ctx, AssistActivity.class)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                                        | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
                    } catch (Throwable ignored) {
                    }
                }, 2600);
                r.content = "Timer set for " + duration(seconds) + ".";
            } else {
                handler.postDelayed(() -> {
                    try {
                        ctx.startActivity(new Intent(ctx, AssistActivity.class)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                                        | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
                    } catch (Throwable ignored) {
                    }
                }, 1200);
                r.content = "The Vivo Clock doesn't accept timers remotely; opened it for you.";
            }
        } catch (Exception e) {
            r.content = "Couldn't set the timer: " + e.getMessage();
        }
        return r;
    }

    private static long triggerMillis(int hour, int minute) {
        Calendar calendar = Calendar.getInstance();
        calendar.set(Calendar.HOUR_OF_DAY, hour);
        calendar.set(Calendar.MINUTE, minute);
        calendar.set(Calendar.SECOND, 0);
        calendar.set(Calendar.MILLISECOND, 0);
        if (calendar.getTimeInMillis() <= System.currentTimeMillis()) {
            calendar.add(Calendar.DAY_OF_YEAR, 1);
        }
        return calendar.getTimeInMillis();
    }

    public static String setAlarmAt(Context ctx, int hour, int minute, String label) {
        if (hour < 0 || hour > 23 || minute < 0 || minute > 59) {
            return "That alarm time isn't valid.";
        }
        try {
            boolean google = isInstalled(ctx, "com.google.android.deskclock");
            Intent i = new Intent(AlarmClock.ACTION_SET_ALARM)
                    .putExtra(AlarmClock.EXTRA_HOUR, hour)
                    .putExtra(AlarmClock.EXTRA_MINUTES, minute)
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    .putExtra(AlarmClock.EXTRA_MESSAGE, label == null ? "" : label)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (google) i.setPackage("com.google.android.deskclock");
            if (i.resolveActivity(ctx.getPackageManager()) == null) {
                return "No clock app can set an alarm.";
            }
            ctx.startActivity(i);
            if (google) {
                String formatted = new SimpleDateFormat("h:mm a", Locale.getDefault())
                        .format(new java.util.Date(triggerMillis(hour, minute)));
                String message = "Alarm set for " + formatted + ".";
                AssistantSchedule.saveAlarm(ctx, hour, minute, label);
                StatusToast.done(ctx, "Alarm set in Clock for " + formatted);
                return message;
            }
            AlarmManager manager = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            for (int attempt = 0; attempt < 8; attempt++) {
                try {
                    Thread.sleep(250);
                } catch (InterruptedException e) {
                    break;
                }
                AlarmManager.AlarmClockInfo info = manager == null ? null : manager.getNextAlarmClock();
                if (info == null) continue;
                Calendar calendar = Calendar.getInstance();
                calendar.setTimeInMillis(info.getTriggerTime());
                if (calendar.get(Calendar.HOUR_OF_DAY) == hour && calendar.get(Calendar.MINUTE) == minute) {
                    return "Alarm set for " + new SimpleDateFormat("h:mm a", Locale.getDefault())
                            .format(calendar.getTime()) + ".";
                }
            }
            String formatted = new SimpleDateFormat("h:mm a", Locale.getDefault())
                    .format(new java.util.Date(triggerMillis(hour, minute)));
            try {
                ctx.startActivity(new Intent(AlarmClock.ACTION_SHOW_ALARMS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Throwable ignored) {
            }
            return "I couldn't set it silently. I opened the clock — add " + formatted
                    + " and save; it will show on the Origin Island.";
        } catch (Throwable t) {
            return "Couldn't set the alarm: " + t.getMessage();
        }
    }

    private static final String GOOGLE_CLOCK = "com.google.android.deskclock";

    /** Dismisses alarms through the clock app's public API (no accessibility needed). */
    private static Result cancelAlarm(Context ctx, JSONObject args) {
        Result r = new Result();
        int hour = args.optInt("hour", -1);
        int minute = Math.max(0, args.optInt("minute", 0));
        String which = args.optString("which", hour >= 0 ? "time" : "next").toLowerCase(Locale.US);
        if ("time".equals(which) && (hour < 0 || hour > 23)) which = "next";
        Intent i = new Intent(AlarmClock.ACTION_DISMISS_ALARM).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (isInstalled(ctx, GOOGLE_CLOCK)) i.setPackage(GOOGLE_CLOCK);
        String what;
        switch (which) {
            case "all":
                i.putExtra(AlarmClock.EXTRA_ALARM_SEARCH_MODE, AlarmClock.ALARM_SEARCH_MODE_ALL);
                what = "all your upcoming alarms";
                break;
            case "time":
                i.putExtra(AlarmClock.EXTRA_ALARM_SEARCH_MODE, AlarmClock.ALARM_SEARCH_MODE_TIME)
                        .putExtra(AlarmClock.EXTRA_HOUR, hour)
                        .putExtra(AlarmClock.EXTRA_MINUTES, minute);
                what = "your " + new SimpleDateFormat("h:mm a", Locale.US)
                        .format(new java.util.Date(triggerMillis(hour, minute))) + " alarm";
                break;
            default: {
                AlarmManager manager = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
                AlarmManager.AlarmClockInfo next = manager == null ? null : manager.getNextAlarmClock();
                if (next == null) {
                    r.content = "You don't have any alarms coming up.";
                    return r;
                }
                Calendar c = Calendar.getInstance();
                c.setTimeInMillis(next.getTriggerTime());
                hour = c.get(Calendar.HOUR_OF_DAY);
                minute = c.get(Calendar.MINUTE);
                i.putExtra(AlarmClock.EXTRA_ALARM_SEARCH_MODE, AlarmClock.ALARM_SEARCH_MODE_NEXT);
                what = "your next alarm, " + new SimpleDateFormat("h:mm a", Locale.US).format(c.getTime());
                which = "time";
            }
        }
        if (i.resolveActivity(ctx.getPackageManager()) == null) {
            r.content = "Your clock app doesn't let other apps cancel alarms.";
            return r;
        }
        boolean either = "time".equals(which) && args.optBoolean("either", false);
        if (either) what = "your " + new SimpleDateFormat("h:mm", Locale.US)
                .format(new java.util.Date(triggerMillis(hour, minute))) + " alarm";
        boolean covered = TaskCover.available(ctx);
        if (covered) {
            // Hide the clock while it works; the user just sees a popup.
            TaskCover.show(ctx, "Opening Clock to cancel " + what + "…");
            sleepQuietly(250);
        }
        try {
            ctx.startActivity(i);
            if (either) {
                // The clock matches exact 24-hour times, so also dismiss the other half of the day.
                int other = (hour + 12) % 24;
                Thread.sleep(700);
                ctx.startActivity(new Intent(i).putExtra(AlarmClock.EXTRA_HOUR, other));
                AssistantSchedule.removeAlarms(ctx, other, minute);
            }
            AssistantSchedule.removeAlarms(ctx, "all".equals(which) ? -1 : hour, minute);
            r.content = "Cancelled " + what + ".";
            if (covered) {
                sleepQuietly(1200);
                leaveClock(ctx);
                TaskCover.done(r.content, true, 1400);
            } else {
                backToAssistant(ctx, 1500);
            }
        } catch (Throwable t) {
            r.content = "Couldn't cancel the alarm: " + t.getMessage();
            if (covered) TaskCover.done(r.content, false, 1800);
        }
        return r;
    }

    /** Reads the real alarm list from Google Clock (behind the popup). Blocking. */
    static String listAlarms(Context ctx) {
        if (!PlaybackService.ready() || !isInstalled(ctx, GOOGLE_CLOCK)) return AssistantSchedule.describe(ctx);
        java.util.List<String> cards = readClockScreen(ctx, true, "Opening Clock to check your alarms…");
        if (cards == null) return AssistantSchedule.describe(ctx);
        java.util.regex.Pattern p = java.util.regex.Pattern.compile(
                "^Alarm (.*?)\\s*(\\d{1,2}:\\d{2}\\s*[AaPp][Mm])\\s+Alarm is currently (enabled|disabled).*$");
        java.util.List<String> on = new java.util.ArrayList<>();
        int off = 0;
        int unparsed = 0;
        for (String raw : cards) {
            // Android writes "6:45\u202FAM" (narrow no-break space); make it a plain space.
            String card = raw.replace('\u202F', ' ').replace('\u00A0', ' ').replaceAll("\\s+", " ").trim();
            java.util.regex.Matcher m = p.matcher(card);
            if (!m.matches()) {
                unparsed++;
                android.util.Log.w("ClockRead", "unparsed alarm card: " + card);
                continue;
            }
            if (!"enabled".equals(m.group(3))) {
                off++;
                continue;
            }
            String when = m.group(1).trim()
                    .replaceAll("^Today", "today").replaceAll("^Tomorrow", "tomorrow")
                    .replace("Monday to Friday", "weekdays").replace("Every day", "every day");
            on.add(m.group(2).toUpperCase(Locale.US).replaceAll("\\s+", " ") + (when.isEmpty() ? "" : " " + when));
        }
        if (on.isEmpty() && off == 0 && unparsed > 0) {
            // Unknown card format: read them out rather than claim there are none.
            java.util.List<String> plain = new java.util.ArrayList<>();
            for (String raw : cards) plain.add(raw.replace('\u202F', ' ').replaceAll("^Alarm\\s+", "").trim());
            return "Your alarms: " + String.join("; ", plain);
        }
        String offText = off == 0 ? "" : " " + off + (off == 1 ? " other is" : " others are") + " turned off.";
        if (on.isEmpty()) {
            return (off == 0 ? "You don't have any alarms." : "You don't have any alarms on." + offText);
        }
        return "You have " + on.size() + (on.size() == 1 ? " alarm" : " alarms") + " on: "
                + joinList(on) + "." + offText;
    }

    /** Running timers and time left, read from Google Clock. Blocking. */
    static String listTimers(Context ctx) {
        Boolean running = MessageListener.clockTimerRunning();
        if (Boolean.FALSE.equals(running)) return "You don't have any timers running.";
        if (!PlaybackService.ready() || !isInstalled(ctx, GOOGLE_CLOCK)) return AssistantSchedule.describeTimers(ctx);
        java.util.List<String> timers = readClockScreen(ctx, false, "Opening Clock to check your timers…");
        if (timers == null) return AssistantSchedule.describeTimers(ctx);
        if (timers.isEmpty()) return "You don't have any timers running.";
        java.util.List<String> parts = new java.util.ArrayList<>();
        for (String t : timers) {
            String[] kv = t.split("\\|", 2);
            String left = kv.length > 1 ? kv[1].replaceAll("(?i)\\s*remaining$", " left") : t;
            parts.add((kv[0].isEmpty() ? "" : kv[0] + ", ") + left);
        }
        return "You have " + timers.size() + (timers.size() == 1 ? " timer" : " timers") + " running: "
                + String.join("; ", parts) + ".";
    }

    private static java.util.List<String> readClockScreen(Context ctx, boolean alarms, String status) {
        boolean covered = TaskCover.available(ctx);
        if (covered) {
            TaskCover.show(ctx, status);
            sleepQuietly(250);
        }
        try {
            ctx.startActivity(new Intent(alarms ? AlarmClock.ACTION_SHOW_ALARMS : AlarmClock.ACTION_SHOW_TIMERS)
                    .setPackage(GOOGLE_CLOCK).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable t) {
            if (covered) TaskCover.hide();
            return null;
        }
        final java.util.List<java.util.List<String>> box = new java.util.ArrayList<>();
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        PlaybackService.readClock(alarms, lines -> {
            box.add(lines);
            latch.countDown();
        });
        try {
            latch.await(8, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
        }
        leaveClock(ctx);
        if (covered) TaskCover.hide();
        return box.isEmpty() ? null : box.get(0);
    }

    private static String joinList(java.util.List<String> items) {
        if (items.size() == 1) return items.get(0);
        return String.join(", ", items.subList(0, items.size() - 1)) + " and " + items.get(items.size() - 1);
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
        }
    }

    /**
     * Running timers have no public cancel API: stop a ringing one with DISMISS_TIMER, then open
     * the timers screen and press each running timer's delete (X) button via accessibility.
     * Blocking (up to ~8 s); call off the UI thread.
     */
    static Result cancelTimer(Context ctx) {
        Result r = new Result();
        boolean google = isInstalled(ctx, GOOGLE_CLOCK);
        // With accessibility on, the clock is driven behind a popup instead of being shown.
        boolean covered = PlaybackService.ready() && TaskCover.available(ctx);
        if (covered) {
            TaskCover.show(ctx, "Opening Clock to cancel your timer…");
            sleepQuietly(250);
        }
        try {
            Intent dismiss = new Intent(AlarmClock.ACTION_DISMISS_TIMER).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (google) dismiss.setPackage(GOOGLE_CLOCK);
            if (dismiss.resolveActivity(ctx.getPackageManager()) != null) ctx.startActivity(dismiss);
            Thread.sleep(500);
            Intent show = new Intent(AlarmClock.ACTION_SHOW_TIMERS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (google) show.setPackage(GOOGLE_CLOCK);
            ctx.startActivity(show);
        } catch (Throwable t) {
            r.content = "Couldn't open your timers: " + t.getMessage();
            if (covered) TaskCover.done(r.content, false, 1800);
            return r;
        }
        if (!PlaybackService.ready()) {
            r.content = "I opened your timers; tap the X to cancel. Turn DeepSeek Assist on under "
                    + "Settings > Accessibility and I can do it for you.";
            return r;
        }
        final int[] deleted = {-1};
        final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        PlaybackService.deleteClockTimers(n -> {
            deleted[0] = n;
            done.countDown();
        });
        try {
            done.await(9, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
        }
        AssistantSchedule.clearTimers(ctx);
        if (deleted[0] < 0) {
            r.content = "I opened your timers but couldn't find the cancel button; tap the X to cancel.";
            if (covered) TaskCover.hide(); // leave the clock visible so the user can do it
            return r;
        }
        r.content = deleted[0] == 0 ? "You don't have a timer running."
                : deleted[0] == 1 ? "Timer cancelled." : "Cancelled " + deleted[0] + " timers.";
        if (covered) {
            leaveClock(ctx);
            TaskCover.done(r.content, true, 1400);
        } else {
            backToAssistant(ctx, 0);
        }
        return r;
    }

    /**
     * Smart-home control through the Google Home APIs, fully in the background (no app opens).
     * The first time, Google's consent screen opens so the user can pick which devices to share;
     * the request then runs as soon as access is granted. Blocking; call off the UI thread.
     */
    static Result smartHome(Context ctx, JSONObject args) {
        Result r = new Result();
        String device = args.optString("device", "").trim();
        String action = args.optString("action", "").trim().toLowerCase(Locale.US);
        int value = args.optInt("value", -1);
        if (action.matches("turn_?on|switch_?on|power_?on")) action = "on";
        if (action.matches("turn_?off|switch_?off|power_?off")) action = "off";
        if (action.matches("dim|level|set_brightness")) action = "brightness";
        if (action.matches("list|state|query|check")) action = "status";
        if (action.matches("connect|reconnect|setup|set_up|link")) action = "connect";
        if (!action.matches("on|off|toggle|brightness|status|connect")) {
            r.content = "Say whether to turn it on or off.";
            return r;
        }
        if ("brightness".equals(action) && (value < 0 || value > 100)) {
            r.content = "What brightness, in percent?";
            return r;
        }
        if ("brightness".equals(action) && value == 0) action = "off";
        if (device.isEmpty() && action.matches("on|off|toggle|brightness")) {
            r.content = "Which device?";
            return r;
        }
        if ("connect".equals(action)) {
            if (locked(ctx)) {
                r.content = "Unlock your phone first, then I'll open the Google Home access screen.";
                return r;
            }
            HomeSetupActivity.start(ctx, null, true);
            r.content = "Pick the devices to share on the Google screen that just opened.";
            return r;
        }
        String perm = HomeApi.permission(ctx);
        if ("not_granted".equals(perm)) {
            if (locked(ctx)) {
                r.content = "Unlock your phone once so I can connect to Google Home.";
                return r;
            }
            HomeSetupActivity.start(ctx, args, false);
            r.content = "First I need access to Google Home. Pick your devices on the Google screen that just "
                    + "opened, and I'll carry on as soon as you approve.";
            return r;
        }
        if (!"granted".equals(perm)) {
            r.content = "Google Home isn't reachable right now (" + perm.replaceFirst("^error: ", "") + ").";
            return r;
        }
        String what = device.isEmpty() ? "your devices" : device;
        StatusToast.working(ctx, "status".equals(action) ? "Checking " + what + "…"
                : "brightness".equals(action) ? "Setting " + what + " to " + value + "%…"
                : "toggle".equals(action) ? "Switching " + what + "…"
                : "Turning " + action + " " + what + "…");
        long t0 = System.currentTimeMillis();
        HomeControl.Outcome out = HomeControl.control(ctx, device, action, value);
        android.util.Log.i("Tools", "smart_home " + action + " '" + device + "' -> ok=" + out.ok + " in "
                + (System.currentTimeMillis() - t0) + "ms: " + out.message);
        if (!out.devices.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (HomeApi.Dev d : out.devices) sb.append(d.name).append('|').append(d.room).append('\n');
            new Prefs(ctx).setHomeDevices(sb.toString().trim());
        }
        r.content = out.message;
        if (out.ok) StatusToast.done(ctx, out.message);
        else StatusToast.error(ctx, out.message);
        return r;
    }

    /**
     * Backs out of an app we opened (e.g. Apple Music on a song's page needs more than one Back)
     * until it is no longer in front, then makes sure the assistant is showing. Blocking.
     */
    private static void leaveApp(Context ctx, String pkg) {
        int presses = 0;
        while (presses < 4 && PlaybackService.isFront(pkg) && PlaybackService.closeApp(pkg)) {
            presses++;
            sleepQuietly(450);
        }
        boolean stillThere = PlaybackService.isFront(pkg);
        android.util.Log.i("Tools", "left " + pkg + " after " + presses + " back presses, still front=" + stillThere);
        if (stillThere || !PlaybackService.ready()) minimizeAssistant(ctx);
    }

    /** Closes the clock (Back) so the previous screen returns, not the clock; falls back to reopening the sheet. */
    private static void leaveClock(Context ctx) {
        for (int i = 0; i < 3; i++) {
            if (!PlaybackService.closeClock()) break;
            sleepQuietly(350);
        }
        if (!PlaybackService.ready()) backToAssistant(ctx, 0);
        sleepQuietly(350);
    }

    private static void backToAssistant(Context ctx, long delayMs) {
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            try {
                ctx.startActivity(new Intent(ctx, AssistActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
            } catch (Throwable ignored) {
            }
        }, delayMs);
    }

    private static Result setAlarm(Context ctx, JSONObject args) {
        Result r = new Result();
        int hour = args.optInt("hour", -1);
        int minute = args.optInt("minute", -1);
        r.content = setAlarmAt(ctx, hour, minute, args.optString("label", "").trim());
        return r;
    }

    private static Result call(Context ctx, JSONObject args) {
        Result r = new Result();
        String target = args.optString("target", "").trim();
        boolean speaker = args.optBoolean("speaker", false)
                || target.matches("(?i).*\\b(speaker|speakerphone|loudspeaker)\\b.*");
        if (speaker) {
            target = target.replaceAll("(?i)\\s+(?:on\\s+)?(?:speaker\\s*phone|speakerphone|speaker|loudspeaker).*$", "").trim();
        }
        android.util.Log.i("Call", "target=" + target + " speaker=" + speaker);
        if (target.isEmpty()) {
            r.content = "No contact or number was given.";
            return r;
        }
        String number = null;
        String display = target;
        if (target.replaceAll("[^0-9]", "").length() >= 3) {
            number = target.replaceAll("[^+0-9]", "");
        } else if (ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS)
                == PackageManager.PERMISSION_GRANTED) {
            Match match = bestContact(ctx, target);
            android.util.Log.i("Call", "match=" + (match == null ? "null"
                    : (match.name + " " + match.score + " tied=" + match.tiedNames.size())));
            if (match == null) {
                r.content = "No contact matched \"" + target + "\". Ask which number to dial.";
                return r;
            }
            if (match.tiedNames.size() > 1 && match.score < 100) {
                r.choices = new ArrayList<>(match.tiedNames);
                r.choiceNumbers = new ArrayList<>();
                for (String candidate : r.choices) {
                    r.choiceNumbers.add(match.numbers.get(candidate));
                }
                r.content = "I found " + joinNames(match.tiedNames) + " - which one should I call?";
                return r;
            }
            number = match.number;
            display = match.name;
        }
        if (number == null) {
            r.content = "No contact matched \"" + target + "\". Ask which number to dial or whether to grant contacts access.";
            return r;
        }
        boolean canCall = ctx.checkSelfPermission(Manifest.permission.CALL_PHONE)
                == PackageManager.PERMISSION_GRANTED;
        final String dialNumber = number;
        final String who = display;
        final boolean onSpeaker = speaker;
        final Context app = ctx.getApplicationContext();
        Runnable place = () -> startCall(app, dialNumber, who, canCall, onSpeaker, new Result());
        CallGate gate = callGate;
        if (canCall && gate != null && !args.optBoolean("confirmed", false) && gate.hold(who, place)) {
            // A spoken request: the sheet shows "Calling ..." with Cancel for a few seconds first.
            r.content = "Calling " + who + " in 4 seconds unless you cancel.";
            return r;
        }
        return startCall(app, dialNumber, who, canCall, onSpeaker, r);
    }

    /** Lets the sheet hold a spoken call behind a short, cancellable countdown. */
    public interface CallGate {
        /** @return true if the gate took the call (it will run place itself, or cancel). */
        boolean hold(String display, Runnable place);
    }

    public static volatile CallGate callGate;

    private static Result startCall(Context ctx, String number, String display, boolean canCall,
                                    boolean speaker, Result r) {
        Intent i = new Intent(canCall ? Intent.ACTION_CALL : Intent.ACTION_DIAL,
                Uri.parse("tel:" + Uri.encode(number))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            android.util.Log.i("Call", "starting " + (canCall ? "CALL" : "DIAL")
                    + " for " + number);
            ctx.startActivity(i);
            if (canCall && speaker) {
                PlaybackService.enableSpeaker();
                try {
                    android.media.AudioManager am = (android.media.AudioManager)
                            ctx.getSystemService(Context.AUDIO_SERVICE);
                    Handler handler = new Handler(Looper.getMainLooper());
                    Runnable onSpeaker = () -> {
                        try {
                            am.setSpeakerphoneOn(true);
                            android.util.Log.i("Speaker", "setSpeakerphoneOn(true)");
                        } catch (Throwable ignored) {
                        }
                    };
                    handler.postDelayed(onSpeaker, 1500);
                    handler.postDelayed(onSpeaker, 3500);
                } catch (Throwable ignored) {
                }
            }
            r.content = canCall ? "Calling " + display + (speaker ? " on speaker." : " now.")
                    : "Opened the dialer for " + display + ".";
        } catch (Exception e) {
            try {
                Intent dial = new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(number)))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(dial);
                r.content = "Opened the dialer for " + display + " - tap call.";
            } catch (Exception e2) {
                r.content = "Couldn't start the call: " + e2.getMessage();
            }
        }
        return r;
    }

    static final class Match {
        String name;
        String number;
        int score;
        boolean mobile;
        final List<String> tiedNames = new ArrayList<>();
        final java.util.LinkedHashMap<String, String> numbers = new java.util.LinkedHashMap<>();
    }

    static Match bestContact(Context ctx, String target) {
        String wanted = normalizeName(target);
        if (wanted.isEmpty()) return null;
        Match best = null;
        java.util.LinkedHashMap<String, String> numbers = new java.util.LinkedHashMap<>();
        java.util.Set<String> tied = new java.util.LinkedHashSet<>();
        try (Cursor c = ctx.getContentResolver().query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                new String[]{
                        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                        ContactsContract.CommonDataKinds.Phone.NUMBER,
                        ContactsContract.CommonDataKinds.Phone.TYPE},
                null, null,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC")) {
            if (c == null) return null;
            while (c.moveToNext()) {
                String name = c.getString(0);
                String number = c.getString(1);
                if (name == null || number == null || number.trim().isEmpty()) continue;
                int score = nameScore(normalizeName(name), wanted);
                if (score <= 0) continue;
                boolean mobile = c.getInt(2) == ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE;
                if (best == null || score > best.score) {
                    best = new Match();
                    best.name = name;
                    best.number = number;
                    best.score = score;
                    best.mobile = mobile;
                    tied.clear();
                    tied.add(name);
                    numbers.clear();
                    numbers.put(name, number);
                } else if (score == best.score) {
                    tied.add(name);
                    String existing = numbers.get(name);
                    if (existing == null || mobile) numbers.put(name, number);
                    if (name.equals(best.name) && mobile && !best.mobile) {
                        best.number = number;
                        best.mobile = true;
                    }
                }
            }
        } catch (Exception ignored) {
            return null;
        }
        if (best == null) return null;
        best.tiedNames.addAll(tied);
        best.numbers.putAll(numbers);
        return best;
    }

    private static int nameScore(String name, String wanted) {
        if (name.equals(wanted)) return 100;
        if (name.startsWith(wanted)) return 85;
        String[] tokens = wanted.split(" ");
        boolean all = true;
        boolean any = false;
        for (String token : tokens) {
            if (token.isEmpty()) continue;
            if (name.contains(token)) any = true;
            else all = false;
        }
        if (all) return 70;
        if (any) return 50;
        return 0;
    }

    private static String normalizeName(String value) {
        String s = java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFD)
                .replaceAll("[^a-zA-Z0-9 ]", " ")
                .toLowerCase(Locale.US)
                .replaceAll("\\s+", " ")
                .trim();
        return s;
    }

    private static String joinNames(List<String> names) {
        if (names.size() == 1) return names.get(0);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < names.size(); i++) {
            if (i > 0) sb.append(i == names.size() - 1 ? " and " : ", ");
            sb.append(names.get(i));
        }
        return sb.toString();
    }

    private static boolean isInstalled(Context ctx, String pkg) {
        try {
            ctx.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static String duration(int seconds) {
        if (seconds % 3600 == 0) return (seconds / 3600) + (seconds == 3600 ? " hour" : " hours");
        if (seconds % 60 == 0) return (seconds / 60) + (seconds == 60 ? " minute" : " minutes");
        return seconds + " seconds";
    }

    private static Result location(Context ctx) {
        Result r = new Result();
        if (!LocationHelper.hasPermission(ctx)) {
            r.content = "Location permission is not granted. Ask the user to grant it in the app.";
            return r;
        }
        LocationHelper.Fix fix = LocationHelper.get(ctx);
        if (fix == null) {
            r.content = "Location is unavailable right now.";
            return r;
        }
        r.content = "The user is at " + fix.describe() + ".";
        return r;
    }

    private static Result weather(Context ctx, JSONObject args) {
        Result r = new Result();
        String city = args.optString("city", "").trim();
        double lat;
        double lon;
        String label;
        if (!city.isEmpty()) {
            double[] geo = geocodeCity(city);
            if (geo != null) {
                lat = geo[0];
                lon = geo[1];
                label = city;
            } else {
                // Not a place we can find: answer for where the user is rather than failing.
                android.util.Log.i("Tools", "no place called '" + city + "', using current location");
                city = "";
                lat = 0;
                lon = 0;
                label = null;
            }
        } else {
            lat = 0;
            lon = 0;
            label = null;
        }
        if (label == null) {
            LocationHelper.Fix fix = LocationHelper.get(ctx);
            if (fix == null) {
                r.content = LocationHelper.hasPermission(ctx)
                        ? "The phone couldn't get a location fix (location may be switched off). "
                                + "Tell the user to turn on Location; don't ask for a city."
                        : "DeepSeek Assist doesn't have location permission. Tell the user to allow "
                                + "it in the app's settings; don't ask for a city.";
                return r;
            }
            lat = fix.lat;
            lon = fix.lon;
            label = fix.place != null ? fix.place : "Your current location";
        }
        try {
            String url = "https://api.open-meteo.com/v1/forecast?latitude=" + lat
                    + "&longitude=" + lon
                    + "&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code,wind_speed_10m"
                    + "&daily=weather_code,temperature_2m_max,temperature_2m_min,"
                    + "apparent_temperature_max,apparent_temperature_min,precipitation_probability_max"
                    + "&timezone=auto&forecast_days=3&temperature_unit=fahrenheit&wind_speed_unit=mph";
            JSONObject o = new JSONObject(get(url));
            JSONObject cur = o.getJSONObject("current");
            JSONObject daily = o.getJSONObject("daily");
            int code = cur.optInt("weather_code", 0);
            double temp = cur.optDouble("temperature_2m", 0);
            double feels = cur.optDouble("apparent_temperature", 0);
            double wind = cur.optDouble("wind_speed_10m", 0);
            double hum = cur.optDouble("relative_humidity_2m", 0);
            StringBuilder sb = new StringBuilder(String.format(Locale.US,
                    "%s, right now: %s, %.0fF (feels like %.0fF), humidity %.0f%%, wind %.0f mph.",
                    label, wmo(code), temp, feels, hum, wind));
            // Today plus the next two days, so "tomorrow" / "this weekend" can be answered.
            JSONArray days = daily.optJSONArray("time");
            String[] names = {"Today", "Tomorrow", null};
            for (int d = 0; days != null && d < days.length() && d < 3; d++) {
                String name = names[d];
                if (name == null) {
                    try {
                        name = new SimpleDateFormat("EEEE", Locale.US).format(
                                new SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(days.getString(d)));
                    } catch (Exception e) {
                        name = days.optString(d);
                    }
                }
                sb.append(String.format(Locale.US,
                        " %s: %s, high %.0fF, low %.0fF (feels like %.0fF to %.0fF), rain chance %.0f%%.",
                        name,
                        wmo(daily.optJSONArray("weather_code").optInt(d)),
                        daily.optJSONArray("temperature_2m_max").optDouble(d),
                        daily.optJSONArray("temperature_2m_min").optDouble(d),
                        daily.optJSONArray("apparent_temperature_min").optDouble(d),
                        daily.optJSONArray("apparent_temperature_max").optDouble(d),
                        daily.optJSONArray("precipitation_probability_max").optDouble(d)));
            }
            r.content = sb.toString();
        } catch (Exception e) {
            r.content = "Weather lookup failed: " + e.getMessage();
        }
        return r;
    }

    private static Result navigate(Context ctx, JSONObject args) {
        Result r = new Result();
        String destination = args.optString("destination", "").trim();
        if (destination.isEmpty()) {
            r.content = "No destination was given.";
            return r;
        }
        try {
            Intent i = new Intent(Intent.ACTION_VIEW,
                    Uri.parse("google.navigation:q=" + Uri.encode(destination)))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (i.resolveActivity(ctx.getPackageManager()) == null) {
                i = new Intent(Intent.ACTION_VIEW,
                        Uri.parse("geo:0,0?q=" + Uri.encode(destination)))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            }
            StatusToast.done(ctx, "Opening Google Maps: directions to " + destination);
            ctx.startActivity(i);
            r.content = "Starting navigation to " + destination + ".";
        } catch (Exception e) {
            r.content = "Couldn't open Maps: " + e.getMessage();
        }
        return r;
    }

    private static double[] geocodeCity(String city) {
        try {
            String json = get("https://geocoding-api.open-meteo.com/v1/search?name="
                    + Uri.encode(city) + "&count=1&language=en&format=json");
            JSONObject o = new JSONObject(json);
            JSONArray arr = o.optJSONArray("results");
            if (arr == null || arr.length() == 0) return null;
            JSONObject g = arr.getJSONObject(0);
            return new double[]{g.getDouble("latitude"), g.getDouble("longitude")};
        } catch (Exception e) {
            return null;
        }
    }

    private static String wmo(int code) {
        if (code == 0) return "clear";
        if (code <= 3) return "partly cloudy";
        if (code == 45 || code == 48) return "foggy";
        if (code >= 51 && code <= 57) return "drizzle";
        if (code >= 61 && code <= 67) return "rain";
        if (code >= 71 && code <= 77) return "snow";
        if (code >= 80 && code <= 82) return "rain showers";
        if (code >= 85 && code <= 86) return "snow showers";
        if (code >= 95) return "thunderstorms";
        return "cloudy";
    }

    private static Result openUrl(Context ctx, JSONObject args) {
        Result r = new Result();
        String url = args.optString("url", "").trim();
        if (url.isEmpty()) {
            r.content = "No URL was provided.";
            return r;
        }
        if (!url.startsWith("http://") && !url.startsWith("https://")) url = "https://" + url;
        r.intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        r.chip = "Open link";
        r.content = "A tappable button \"Open link\" is now on screen. Tell the user in one short sentence to tap it.";
        return r;
    }

    private static Result search(Prefs prefs, JSONObject args) {
        Result r = new Result();
        String query = args.optString("query", "").trim();
        if (query.isEmpty()) {
            r.content = "No search query was provided.";
            return r;
        }
        if (prefs.apiKey().isEmpty()) {
            r.content = "No API key configured, cannot search.";
            return r;
        }
        try {
            JSONObject body = new JSONObject();
            body.put("query", query);
            body.put("count", 5);
            String raw = post("https://api.deepseek.com/v1/tools/search", prefs, body.toString());
            JSONObject o = new JSONObject(raw);
            JSONArray results = o.optJSONArray("results");
            if (results == null || results.length() == 0) {
                r.content = "No search results for \"" + query + "\".";
                return r;
            }
            StringBuilder sb = new StringBuilder();
            sb.append("Search results for: ").append(query).append("\n");
            for (int i = 0; i < results.length(); i++) {
                JSONObject it = results.getJSONObject(i);
                sb.append("\n[").append(i + 1).append("] ").append(it.optString("title"));
                sb.append("\nURL: ").append(it.optString("url"));
                String summary = it.optString("summary");
                if (summary.isEmpty()) summary = it.optString("snippet");
                if (!summary.isEmpty()) sb.append("\n").append(summary);
                sb.append("\n");
            }
            String out = sb.toString();
            r.content = out.length() > 6000 ? out.substring(0, 6000) : out;
        } catch (Exception e) {
            r.content = "Search failed: " + e.getMessage();
        }
        return r;
    }

    private static int score(String query, String label, String pkg) {
        String q = norm(query);
        String l = norm(label);
        String p = norm(pkg);
        if (q.isEmpty()) return 0;
        if (q.equals(l)) return 100;
        if (l.startsWith(q)) return 88;
        if (q.startsWith(l)) return 82;
        if (q.contains(l) && l.length() > 2) return 74;
        if (l.contains(q)) return 66;
        if (p.equals(q) || p.endsWith(q)) return 60;
        return 0;
    }

    private static String norm(String s) {
        String out = s.toLowerCase(Locale.US).replaceAll("[^a-z0-9]", "");
        if (out.endsWith("app") && out.length() > 4) out = out.substring(0, out.length() - 3);
        return out;
    }

    private static String post(String url, Prefs prefs, String body) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod("POST");
        c.setConnectTimeout(15000);
        c.setReadTimeout(25000);
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json");
        if (prefs.harnessAuth()) {
            c.setRequestProperty("x-dsh-auth-token", prefs.apiKey());
        } else {
            c.setRequestProperty("Authorization", "Bearer " + prefs.apiKey());
        }
        try (OutputStream os = c.getOutputStream()) {
            os.write(body.getBytes(StandardCharsets.UTF_8));
        }
        int code = c.getResponseCode();
        InputStream is = code >= 400 ? c.getErrorStream() : c.getInputStream();
        String text = read(is);
        c.disconnect();
        if (code >= 400) throw new IllegalStateException("HTTP " + code + ": " + text);
        return text;
    }

    private static String read(InputStream is) throws Exception {
        if (is == null) return "";
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
        return bos.toString("UTF-8");
    }
}
