package com.deepseek.assist;

import android.app.Notification;
import android.app.RemoteInput;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;

/**
 * Reads Google Messages notifications (SMS and RCS) aloud and replies through the
 * notification's Direct Reply action, which keeps RCS replies inside the RCS thread.
 */
public class MessageListener extends NotificationListenerService {
    private static volatile MessageListener instance;

    /** TRUE/FALSE if Google Clock has (no) running-timer notification; null if unknown. */
    public static Boolean clockTimerRunning() {
        MessageListener service = instance;
        if (service == null) return null;
        try {
            for (StatusBarNotification sbn : service.getActiveNotifications()) {
                if (!"com.google.android.deskclock".equals(sbn.getPackageName())) continue;
                String channel = sbn.getNotification().getChannelId();
                if (channel != null && channel.toLowerCase(java.util.Locale.US).contains("timer")) return true;
            }
            return false;
        } catch (Throwable t) {
            return null;
        }
    }

    @Override
    public void onListenerConnected() {
        instance = this;
        MusicQueue.resume(this);
    }

    @Override
    public void onListenerDisconnected() {
        instance = null;
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null || sbn.getNotification() == null) return;
        String pkg = sbn.getPackageName();
        if (!"com.google.android.apps.messaging".equals(pkg)
                && !"com.samsung.android.messaging".equals(pkg)) {
            return;
        }
        Notification notification = sbn.getNotification();
        if ((notification.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;
        Bundle extras = notification.extras;
        if (extras == null) return;
        CharSequence title = extras.getCharSequence(Notification.EXTRA_TITLE);
        CharSequence text = extras.getCharSequence(Notification.EXTRA_TEXT);
        if (TextUtils.isEmpty(text)) text = extras.getCharSequence(Notification.EXTRA_BIG_TEXT);
        if (TextUtils.isEmpty(title) || TextUtils.isEmpty(text)) return;
        String body = text.toString().trim();
        if (body.isEmpty() || body.length() > 500) return;

        Prefs prefs = new Prefs(this);
        if (body.equals(prefs.lastSmsBody()) && sbn.getKey().equals(prefs.lastMsgKey())) return;
        prefs.setLastMsgKey(sbn.getKey());
        prefs.setLastMsgPackage(pkg);
        prefs.setLastMsgAt(System.currentTimeMillis());
        Sms.announce(this, title.toString(), body, null);
    }

    /** Returns a confirmation string when the direct reply was sent, otherwise null. */
    public static String replyToLast(Context ctx, String text) {
        MessageListener service = instance;
        if (service == null) return null;
        Prefs prefs = new Prefs(ctx);
        String key = prefs.lastMsgKey();
        if (TextUtils.isEmpty(key)) return null;
        if (System.currentTimeMillis() - prefs.lastMsgAt() > 10 * 60 * 1000L) return null;
        try {
            StatusBarNotification[] active = service.getActiveNotifications();
            if (active == null) return null;
            for (StatusBarNotification sbn : active) {
                if (sbn == null || !key.equals(sbn.getKey())) continue;
                Notification.Action[] actions = sbn.getNotification().actions;
                if (actions == null) continue;
                for (Notification.Action action : actions) {
                    if (action == null) continue;
                    RemoteInput[] inputs = action.getRemoteInputs();
                    if (inputs == null || inputs.length == 0) continue;
                    Intent intent = new Intent();
                    Bundle results = new Bundle();
                    for (RemoteInput input : inputs) {
                        results.putCharSequence(input.getResultKey(), text);
                    }
                    RemoteInput.addResultsToIntent(inputs, intent, results);
                    action.actionIntent.send(ctx, 0, intent);
                    return "Replied: " + text;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }
}
