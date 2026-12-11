package com.deepseek.assist;

import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.provider.ContactsContract;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.telephony.SmsManager;
import android.text.TextUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Sending texts and announcing incoming ones. */
public final class Sms {
    private static TextToSpeech tts;

    private Sms() {
    }

    public static String send(Context ctx, String target, String body) {
        if (TextUtils.isEmpty(body) || body.trim().isEmpty()) return "What should the text say?";
        if (TextUtils.isEmpty(target)) return "Who should I text?";
        String digits = target.replaceAll("[^0-9]", "");
        if (digits.length() >= 7) {
            return sendTo(ctx, target.replaceAll("[^+0-9]", ""), target.trim(), body.trim());
        }
        Tools.Match match = Tools.bestContact(ctx, target);
        if (match == null) return "No contact matched \"" + target + "\".";
        if (match.tiedNames.size() > 1 && match.score < 100) {
            return "I found " + join(match.tiedNames) + " - which one?";
        }
        return sendTo(ctx, match.number, match.name, body.trim());
    }

    public static String sendTo(Context ctx, String number, String display, String body) {
        try {
            SmsManager manager = SmsManager.getDefault();
            ArrayList<String> parts = manager.divideMessage(body);
            manager.sendMultipartTextMessage(number, null, parts, null, null);
            Prefs prefs = new Prefs(ctx);
            prefs.setLastSmsTo(number);
            prefs.setLastSmsToName(display);
            return "Texted " + display + ": " + body;
        } catch (Throwable t) {
            return "Couldn't send the text: " + t.getMessage();
        }
    }

    /** Stores the sender and, unless muted or disabled, reads the message aloud. */
    public static void announce(Context ctx, String from, String body, Runnable done) {
        Prefs prefs = new Prefs(ctx);
        String name = displayName(ctx, from);
        prefs.setLastSmsFrom(from == null ? "" : from);
        prefs.setLastSmsFromName(name);
        prefs.setLastSmsBody(body == null ? "" : body);
        if (!prefs.readSms() || prefs.muted() || TextUtils.isEmpty(body)) {
            if (done != null) done.run();
            return;
        }
        String line = "Text from " + name + ": " + body;
        tts = new TextToSpeech(ctx.getApplicationContext(), status -> {
            if (status != TextToSpeech.SUCCESS) {
                if (done != null) done.run();
                return;
            }
            tts.setLanguage(Locale.getDefault());
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override
                public void onStart(String utteranceId) {
                }

                @Override
                public void onDone(String utteranceId) {
                    if (done != null) done.run();
                    shutdown();
                }

                @Override
                public void onError(String utteranceId) {
                    if (done != null) done.run();
                    shutdown();
                }
            });
            Bundle params = new Bundle();
            tts.speak(line, TextToSpeech.QUEUE_FLUSH, params, "sms-" + System.currentTimeMillis());
        });
    }

    private static void shutdown() {
        try {
            if (tts != null) tts.shutdown();
        } catch (Throwable ignored) {
        }
        tts = null;
    }

    private static String displayName(Context ctx, String number) {
        if (TextUtils.isEmpty(number)) return "unknown";
        try (android.database.Cursor c = ctx.getContentResolver().query(
                Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number)),
                new String[]{ContactsContract.PhoneLookup.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getString(0);
        } catch (Throwable ignored) {
        }
        return number;
    }

    private static String join(List<String> names) {
        if (names.size() == 1) return names.get(0);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < names.size(); i++) {
            if (i > 0) sb.append(i == names.size() - 1 ? " and " : ", ");
            sb.append(names.get(i));
        }
        return sb.toString();
    }
}
