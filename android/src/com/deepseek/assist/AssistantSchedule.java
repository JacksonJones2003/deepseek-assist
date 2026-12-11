package com.deepseek.assist;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/** Tracks alarms and timers set through the assistant so they can be listed back. */
public final class AssistantSchedule {
    private static final String PREFS = "assistant_schedule";
    private static final String ALARMS = "alarms";
    private static final String TIMERS = "timers";

    private AssistantSchedule() {
    }

    public static void saveAlarm(Context ctx, int hour, int minute, String label) {
        try {
            Calendar calendar = Calendar.getInstance();
            calendar.set(Calendar.HOUR_OF_DAY, hour);
            calendar.set(Calendar.MINUTE, minute);
            calendar.set(Calendar.SECOND, 0);
            calendar.set(Calendar.MILLISECOND, 0);
            if (calendar.getTimeInMillis() <= System.currentTimeMillis()) {
                calendar.add(Calendar.DAY_OF_YEAR, 1);
            }
            JSONArray alarms = read(ctx, ALARMS);
            alarms.put(new JSONObject()
                    .put("time", calendar.getTimeInMillis())
                    .put("label", label == null ? "" : label));
            write(ctx, ALARMS, alarms);
        } catch (Throwable ignored) {
        }
    }

    public static void saveTimer(Context ctx, int seconds, String label) {
        try {
            JSONArray timers = read(ctx, TIMERS);
            timers.put(new JSONObject()
                    .put("end", System.currentTimeMillis() + seconds * 1000L)
                    .put("label", label == null ? "" : label));
            write(ctx, TIMERS, timers);
        } catch (Throwable ignored) {
        }
    }

    /** Forget alarms the user cancelled: a specific time, or all when hour < 0. */
    public static void removeAlarms(Context ctx, int hour, int minute) {
        try {
            JSONArray alarms = read(ctx, ALARMS);
            JSONArray keep = new JSONArray();
            Calendar c = Calendar.getInstance();
            for (int i = 0; i < alarms.length(); i++) {
                JSONObject a = alarms.getJSONObject(i);
                c.setTimeInMillis(a.optLong("time"));
                boolean match = hour < 0 || (c.get(Calendar.HOUR_OF_DAY) == hour && c.get(Calendar.MINUTE) == minute);
                if (!match) keep.put(a);
            }
            write(ctx, ALARMS, keep);
        } catch (Throwable ignored) {
        }
    }

    public static void clearTimers(Context ctx) {
        write(ctx, TIMERS, new JSONArray());
    }

    public static String describe(Context ctx) {
        try {
            long now = System.currentTimeMillis();
            JSONArray alarms = prune(read(ctx, ALARMS), "time", now);
            JSONArray timers = prune(read(ctx, TIMERS), "end", now);
            write(ctx, ALARMS, alarms);
            write(ctx, TIMERS, timers);

            StringBuilder out = new StringBuilder(Alarms.describe(ctx));
            SimpleDateFormat clock = new SimpleDateFormat("h:mm a, EEEE", Locale.getDefault());
            if (alarms.length() > 0) {
                out.append(" Alarms you set:");
                for (int i = 0; i < alarms.length(); i++) {
                    JSONObject alarm = alarms.getJSONObject(i);
                    out.append(" ").append(clock.format(new Date(alarm.optLong("time"))));
                    String label = alarm.optString("label", "");
                    if (!label.isEmpty()) out.append(" (").append(label).append(")");
                    out.append(";");
                }
            }
            if (timers.length() > 0) {
                out.append(" Timers running:");
                for (int i = 0; i < timers.length(); i++) {
                    JSONObject timer = timers.getJSONObject(i);
                    long left = Math.max(0, timer.optLong("end") - now) / 1000L;
                    out.append(" ").append(left / 60).append("m ").append(left % 60).append("s");
                    String label = timer.optString("label", "");
                    if (!label.isEmpty()) out.append(" (").append(label).append(")");
                    out.append(";");
                }
            }
            return out.toString().replaceAll(";\\s*$", ".").trim();
        } catch (Throwable t) {
            return "Couldn't read alarms: " + t.getMessage();
        }
    }

    public static String describeTimers(Context ctx) {
        try {
            long now = System.currentTimeMillis();
            JSONArray timers = prune(read(ctx, TIMERS), "end", now);
            write(ctx, TIMERS, timers);
            if (timers.length() == 0) return "No timers are running.";
            StringBuilder out = new StringBuilder("Timers running:");
            for (int i = 0; i < timers.length(); i++) {
                JSONObject timer = timers.getJSONObject(i);
                long left = Math.max(0, timer.optLong("end") - now) / 1000L;
                out.append(" ").append(left / 60).append("m ").append(left % 60).append("s");
                String label = timer.optString("label", "");
                if (!label.isEmpty()) out.append(" (").append(label).append(")");
                out.append(";");
            }
            return out.toString().replaceAll(";\\s*$", ".");
        } catch (Throwable t) {
            return "Couldn't read timers: " + t.getMessage();
        }
    }

    private static JSONArray read(Context ctx, String key) {
        try {
            SharedPreferences prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            return new JSONArray(prefs.getString(key, "[]"));
        } catch (Throwable t) {
            return new JSONArray();
        }
    }

    private static void write(Context ctx, String key, JSONArray value) {
        try {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putString(key, value.toString()).apply();
        } catch (Throwable ignored) {
        }
    }

    private static JSONArray prune(JSONArray input, String field, long now) {
        JSONArray out = new JSONArray();
        for (int i = 0; i < input.length(); i++) {
            try {
                JSONObject item = input.getJSONObject(i);
                if (item.optLong(field) > now) out.put(item);
            } catch (Throwable ignored) {
            }
        }
        return out;
    }
}
