package com.deepseek.assist;

import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.provider.Settings;
import android.util.Log;

import java.util.Locale;

/**
 * Volume levels (as percentages) and ringer mode.
 *
 * Levels are set directly with setStreamVolume and read back. The old approach pressed the
 * volume keys through Shizuku up to 40 times with a pause after each, flashing the volume
 * panel the whole way, and without Shizuku it moved a single step.
 */
final class Volume {
    private static final String TAG = "Volume";

    private Volume() {
    }

    /** "media" (default), "ring", "notification", "alarm" or "call" -> AudioManager stream. */
    static int stream(String name) {
        if (name == null) return AudioManager.STREAM_MUSIC;
        switch (name.toLowerCase(Locale.US)) {
            case "ring":
            case "ringer":
            case "ringtone":
                return AudioManager.STREAM_RING;
            case "notification":
            case "notifications":
                return AudioManager.STREAM_NOTIFICATION;
            case "alarm":
            case "alarms":
                return AudioManager.STREAM_ALARM;
            case "call":
            case "voice":
                return AudioManager.STREAM_VOICE_CALL;
            default:
                return AudioManager.STREAM_MUSIC;
        }
    }

    static String label(int stream) {
        switch (stream) {
            case AudioManager.STREAM_RING: return "Ringer volume";
            case AudioManager.STREAM_NOTIFICATION: return "Notification volume";
            case AudioManager.STREAM_ALARM: return "Alarm volume";
            case AudioManager.STREAM_VOICE_CALL: return "Call volume";
            default: return "Volume";
        }
    }

    static float percent(Context c, int stream) {
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return -1;
        int max = Math.max(1, am.getStreamMaxVolume(stream));
        return am.getStreamVolume(stream) * 100f / max;
    }

    /** Sets a stream to a percentage, verifies it, and returns a short sentence for the user. */
    static synchronized String set(Context c, int stream, float percent) {
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return "No audio service.";
        float target = Math.max(0f, Math.min(100f, percent));
        int max = am.getStreamMaxVolume(stream);
        int min = am.getStreamMinVolume(stream);
        int wanted = Math.max(min, Math.min(max, Math.round(max * target / 100f)));
        try {
            if (wanted > 0 && am.isStreamMute(stream)) {
                am.adjustStreamVolume(stream, AudioManager.ADJUST_UNMUTE, 0);
            }
            am.setStreamVolume(stream, wanted, 0);
        } catch (SecurityException e) {
            // Lowering the ringer to 0 can mean "silent", which needs Do Not Disturb access.
            return needDndAccess(c);
        } catch (Throwable t) {
            Log.w(TAG, "setStreamVolume failed", t);
        }
        int now = am.getStreamVolume(stream);
        if (now != wanted) {
            // Vivo ignores app volume changes unless the user is touching the screen (the
            // slider works, a spoken command doesn't). The shell's audio command is honoured,
            // so go through Shizuku: one call, no volume-key presses, no flashing panel.
            if (ShizukuShell.ready() && ShizukuShell.granted()) {
                ShizukuShell.run("cmd audio set-volume " + stream + " " + wanted);
                now = am.getStreamVolume(stream);
                Log.i(TAG, "via shizuku -> " + now);
            } else if (ShizukuShell.ready()) {
                ShizukuShell.request(79);
            }
        }
        if (now != wanted && Math.abs(now - wanted) > max / 50) {
            Log.w(TAG, "volume change refused: wanted " + wanted + ", still " + now);
            return "Your phone blocked that volume change. Make sure Shizuku is running and allowed for DeepSeek Assist.";
        }
        int shown = Math.round(now * 100f / Math.max(1, max));
        Log.i(TAG, label(stream) + " " + target + "% -> index " + now + "/" + max);
        return label(stream) + " " + shown + "%.";
    }

    /** RINGER_MODE_NORMAL, _VIBRATE or _SILENT. */
    static String ringer(Context c, int mode) {
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return "No audio service.";
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        boolean dndAccess = nm != null && nm.isNotificationPolicyAccessGranted();
        if (mode == AudioManager.RINGER_MODE_SILENT && !dndAccess) return needDndAccess(c);
        try {
            am.setRingerMode(mode);
        } catch (SecurityException e) {
            return needDndAccess(c);
        }
        int now = am.getRingerMode();
        if (mode == AudioManager.RINGER_MODE_NORMAL && now == AudioManager.RINGER_MODE_NORMAL
                && am.getStreamVolume(AudioManager.STREAM_RING) == 0) {
            // "Ringer on" with the ring volume at zero would still be silent.
            set(c, AudioManager.STREAM_RING, 50);
        }
        Log.i(TAG, "ringer mode " + mode + " -> " + now);
        if (now != mode) return "The phone didn't switch ringer mode.";
        switch (now) {
            case AudioManager.RINGER_MODE_VIBRATE: return "Vibrate on.";
            case AudioManager.RINGER_MODE_SILENT: return "Silent mode on.";
            default:
                return "Ringer on, at " + Math.round(percent(c, AudioManager.STREAM_RING)) + "%.";
        }
    }

    private static String needDndAccess(Context c) {
        try {
            c.startActivity(new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable ignored) {
        }
        return "Silent mode needs Do Not Disturb access. Turn it on for DeepSeek Assist, then ask again.";
    }
}
