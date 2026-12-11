package com.deepseek.assist;

import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.provider.CalendarContract;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/** Reads upcoming calendar events, including Vivo's to-dos when they live in the calendar. */
public final class CalendarHelper {
    private CalendarHelper() {
    }

    public static String addReminder(Context ctx, String title, long epoch) {
        try {
            long calendarId = -1;
            String[] projection = {
                    CalendarContract.Calendars._ID,
                    CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL,
                    CalendarContract.Calendars.VISIBLE,
                    CalendarContract.Calendars.ACCOUNT_NAME,
                    CalendarContract.Calendars.ACCOUNT_TYPE,
                    CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
                    CalendarContract.Calendars.IS_PRIMARY};
            try (Cursor c = ctx.getContentResolver().query(CalendarContract.Calendars.CONTENT_URI,
                    projection, null, null, CalendarContract.Calendars.VISIBLE + " DESC")) {
                long vivo = -1;
                long googlePrimary = -1;
                long fallback = -1;
                while (c != null && c.moveToNext()) {
                    if (c.getInt(2) != 1) continue;
                    if (c.getInt(1) < CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR) continue;
                    long id = c.getLong(0);
                    if (fallback < 0) fallback = id;
                    String account = c.getString(3);
                    String type = c.getString(4);
                    String display = c.getString(5);
                    boolean primary = c.getInt(6) == 1;
                    if (display != null && display.equalsIgnoreCase("vivo work")
                            || account != null && account.equalsIgnoreCase("vivo Default")) {
                        vivo = id;
                        break;
                    }
                    if ("com.google".equals(type) && primary) googlePrimary = id;
                }
                if (vivo > 0) calendarId = vivo;
                else if (googlePrimary > 0) calendarId = googlePrimary;
                else calendarId = fallback;
            }
            if (calendarId < 0) return "No writable calendar was found.";
            ContentValues event = new ContentValues();
            event.put(CalendarContract.Events.CALENDAR_ID, calendarId);
            event.put(CalendarContract.Events.TITLE, title);
            event.put(CalendarContract.Events.DTSTART, epoch);
            event.put(CalendarContract.Events.DTEND, epoch + 30 * 60 * 1000L);
            event.put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().getID());
            event.put(CalendarContract.Events.HAS_ALARM, 1);
            Uri uri = ctx.getContentResolver().insert(CalendarContract.Events.CONTENT_URI, event);
            if (uri == null) return "Couldn't create the reminder.";
            long eventId = ContentUris.parseId(uri);
            ContentValues reminder = new ContentValues();
            reminder.put(CalendarContract.Reminders.EVENT_ID, eventId);
            reminder.put(CalendarContract.Reminders.MINUTES, 0);
            reminder.put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT);
            ctx.getContentResolver().insert(CalendarContract.Reminders.CONTENT_URI, reminder);
            SimpleDateFormat format = new SimpleDateFormat("EEE MMM d 'at' h:mm a", Locale.getDefault());
            return "Reminder set for " + format.format(new Date(epoch)) + ": " + title;
        } catch (Throwable t) {
            return "Couldn't create the reminder: " + t.getMessage();
        }
    }

    public static String upcoming(Context ctx, int days) {
        long now = System.currentTimeMillis();
        long end = now + days * 86400000L;
        Uri uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
                .appendPath(String.valueOf(now))
                .appendPath(String.valueOf(end))
                .build();
        String[] projection = {
                CalendarContract.Instances.TITLE,
                CalendarContract.Instances.BEGIN,
                CalendarContract.Instances.ALL_DAY};
        StringBuilder out = new StringBuilder();
        SimpleDateFormat day = new SimpleDateFormat("EEE MMM d", Locale.getDefault());
        SimpleDateFormat time = new SimpleDateFormat("h:mm a", Locale.getDefault());
        try (Cursor c = ctx.getContentResolver().query(uri, projection, null, null,
                CalendarContract.Instances.BEGIN + " ASC")) {
            int count = 0;
            while (c != null && c.moveToNext() && count < 12) {
                String title = c.getString(0);
                long begin = c.getLong(1);
                boolean allDay = c.getInt(2) != 0;
                if (title == null || title.trim().isEmpty()) continue;
                out.append(day.format(new Date(begin)));
                if (!allDay) out.append(" ").append(time.format(new Date(begin)));
                out.append(" - ").append(title.trim()).append("\n");
                count++;
            }
        } catch (Throwable t) {
            return "Couldn't read the calendar: " + t.getMessage();
        }
        if (out.length() == 0) return "Nothing on your calendar in the next " + days + " days.";
        return "Next " + days + " days:\n" + out.toString().trim();
    }
}
