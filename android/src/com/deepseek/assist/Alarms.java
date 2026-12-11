package com.deepseek.assist;

import android.app.AlarmManager;
import android.content.Context;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** The clock app exposes only the next scheduled alarm to other apps. */
public final class Alarms {
    private Alarms() {
    }

    public static String describe(Context ctx) {
        try {
            AlarmManager manager = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            AlarmManager.AlarmClockInfo info = manager == null ? null : manager.getNextAlarmClock();
            if (info == null) return "No alarm is set.";
            SimpleDateFormat format = new SimpleDateFormat("h:mm a, EEEE", Locale.getDefault());
            return "Next alarm: " + format.format(new Date(info.getTriggerTime())) + ".";
        } catch (Throwable t) {
            return "Couldn't read alarms: " + t.getMessage();
        }
    }
}
