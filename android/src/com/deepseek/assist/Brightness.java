package com.deepseek.assist;

import android.content.Context;
import android.provider.Settings;
import android.util.Log;

/**
 * Screen brightness in the same units as the system brightness slider (0-100).
 *
 * On this phone (Vivo/OriginOS) the backlight follows Settings.System.SCREEN_BRIGHTNESS
 * (0-255, linear with the Control Center slider). Android's DisplayManager brightness
 * ("cmd display set-brightness") is ignored by the panel, and shell/Shizuku writes to the
 * brightness setting are refused, so the app writes the setting itself (WRITE_SETTINGS).
 */
final class Brightness {
    private static final String TAG = "Brightness";

    private Brightness() {
    }

    /** Current brightness as the slider shows it (0-100), or -1 if unknown. */
    static float percent(Context c) {
        try {
            int raw = Settings.System.getInt(c.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, -1);
            return raw < 0 ? -1 : raw * 100f / 255f;
        } catch (Throwable t) {
            return -1;
        }
    }

    /** Sets brightness to a slider percentage and returns a short sentence for the user. */
    static String set(Context c, float percent) {
        float target = Math.max(0f, Math.min(100f, percent));
        if (!Settings.System.canWrite(c)) {
            try {
                c.startActivity(new android.content.Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS,
                        android.net.Uri.parse("package:" + c.getPackageName()))
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Throwable ignored) {
            }
            return "I need permission to modify system settings to change brightness.";
        }
        int raw = Math.max(1, Math.min(255, Math.round(255 * target / 100f)));
        android.content.ContentResolver cr = c.getContentResolver();
        Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
        Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, raw);
        try {
            // The slider keeps a float copy; apps usually may not write it, but try.
            Settings.System.putFloat(cr, "screen_brightness_float", raw / 255f);
        } catch (Throwable t) {
            Log.i(TAG, "float copy not writable: " + t.getMessage());
        }
        Log.i(TAG, "set " + target + "% raw=" + raw + " -> now "
                + Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, -1));
        return "Brightness " + Math.round(target) + "%.";
    }
}
