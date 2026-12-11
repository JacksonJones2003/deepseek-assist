package com.deepseek.assist;

import java.util.Calendar;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Small natural-time parser for "remind me ..." phrases. */
public final class TimeParser {
    public static final class Parsed {
        public final long epoch;
        public final String text;

        Parsed(long epoch, String text) {
            this.epoch = epoch;
            this.text = text;
        }
    }

    private TimeParser() {
    }

    public static Parsed parse(String input) {
        if (input == null || input.trim().isEmpty()) return null;
        long now = System.currentTimeMillis();
        String lower = input.toLowerCase(Locale.US);

        Matcher relative = Pattern.compile("\\bin\\s+(\\d{1,3})\\s*(minutes?|mins?|hours?|hrs?)\\b")
                .matcher(lower);
        if (relative.find()) {
            int amount = Integer.parseInt(relative.group(1));
            long delta = relative.group(2).startsWith("h") ? amount * 3600_000L : amount * 60_000L;
            return new Parsed(now + delta, cleanup(input));
        }

        int dayOffset = -1;
        if (lower.matches(".*\\btomorrow\\b.*")) {
            dayOffset = 1;
        } else if (lower.matches(".*\\btoday\\b.*") || lower.matches(".*\\btonight\\b.*")) {
            dayOffset = 0;
        } else {
            Matcher weekday = Pattern.compile(
                    "\\b(monday|tuesday|wednesday|thursday|friday|saturday|sunday)\\b").matcher(lower);
            if (weekday.find()) {
                int target = dayIndex(weekday.group(1));
                Calendar c = Calendar.getInstance();
                int current = c.get(Calendar.DAY_OF_WEEK) - 1;
                int delta = (target - current + 7) % 7;
                dayOffset = delta == 0 ? 7 : delta;
            }
        }

        int hour = -1;
        int minute = 0;
        Matcher at = Pattern.compile("\\bat\\s+(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)?\\b").matcher(lower);
        Matcher colon = Pattern.compile("\\b(\\d{1,2}):(\\d{2})\\s*(am|pm)?\\b").matcher(lower);
        Matcher suffix = Pattern.compile("\\b(\\d{1,2})\\s*(am|pm)\\b").matcher(lower);
        if (at.find()) {
            hour = Integer.parseInt(at.group(1));
            minute = at.group(2) == null ? 0 : Integer.parseInt(at.group(2));
            hour = applyMeridiem(hour, at.group(3));
        } else if (colon.find()) {
            hour = Integer.parseInt(colon.group(1));
            minute = Integer.parseInt(colon.group(2));
            hour = applyMeridiem(hour, colon.group(3));
        } else if (suffix.find()) {
            hour = Integer.parseInt(suffix.group(1));
            hour = applyMeridiem(hour, suffix.group(2));
        } else if (lower.contains("noon")) {
            hour = 12;
        } else if (lower.contains("midnight")) {
            hour = 0;
        }
        if (hour < 0) return null;

        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, hour);
        cal.set(Calendar.MINUTE, minute);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        if (dayOffset >= 0) cal.add(Calendar.DAY_OF_YEAR, dayOffset);
        long epoch = cal.getTimeInMillis();
        if (epoch <= now + 30_000L) {
            cal.add(Calendar.DAY_OF_YEAR, 1);
            epoch = cal.getTimeInMillis();
        }
        return new Parsed(epoch, cleanup(input));
    }

    private static int applyMeridiem(int hour, String meridiem) {
        if (meridiem != null) {
            String m = meridiem.replace(".", "");
            if (m.equals("pm") && hour < 12) return hour + 12;
            if (m.equals("am") && hour == 12) return 0;
            return hour;
        }
        if (hour >= 1 && hour <= 6) return hour + 12;
        return hour;
    }

    private static int dayIndex(String name) {
        switch (name) {
            case "monday": return 1;
            case "tuesday": return 2;
            case "wednesday": return 3;
            case "thursday": return 4;
            case "friday": return 5;
            case "saturday": return 6;
            default: return 0;
        }
    }

    private static String cleanup(String input) {
        String s = input
                .replaceAll("(?i)\\bin\\s+\\d{1,3}\\s*(minutes?|mins?|hours?|hrs?)\\b", " ")
                .replaceAll("(?i)\\bat\\s+\\d{1,2}(:\\d{2})?\\s*(am|pm)?\\b", " ")
                .replaceAll("(?i)\\b\\d{1,2}:\\d{2}\\s*(am|pm)?\\b", " ")
                .replaceAll("(?i)\\b\\d{1,2}\\s*(am|pm)\\b", " ")
                .replaceAll("(?i)\\b(tomorrow|today|tonight|noon|midnight)\\b", " ")
                .replaceAll("(?i)\\b(on\\s+)?(monday|tuesday|wednesday|thursday|friday|saturday|sunday)\\b", " ")
                .replaceAll("\\s+", " ")
                .trim();
        return s.replaceAll("^[-,:;\\s]+|[-,:;\\s]+$", "");
    }
}
