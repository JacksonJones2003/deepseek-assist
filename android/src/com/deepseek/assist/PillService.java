package com.deepseek.assist;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.PixelFormat;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.IBinder;
import android.provider.Settings;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.TextView;

/**
 * Floating "minimized" pill. A foreground service with a TYPE_APPLICATION_OVERLAY window,
 * which is also what lets it launch the sheet from the background on Android 10+.
 */
public class PillService extends Service {
    private static final String CHANNEL = "assist_pill";
    private static final int NOTIF_ID = 7;

    private WindowManager wm;
    private TextView pill;
    private WindowManager.LayoutParams lp;
    private float downRawY;
    private int startY;
    private boolean moved;
    private boolean added;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "hide".equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        startForegroundCompat();
        showPill();
        return START_STICKY;
    }

    private void startForegroundCompat() {
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null && nm.getNotificationChannel(CHANNEL) == null) {
                NotificationChannel ch = new NotificationChannel(CHANNEL,
                        getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW);
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
            b = new Notification.Builder(this, CHANNEL);
        } else {
            b = new Notification.Builder(this);
        }

        Intent open = new Intent(this, AssistActivity.class)
                .putExtra("mode", "voice")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent hide = new Intent(this, PillService.class).setAction("hide");
        PendingIntent hidePi = PendingIntent.getService(this, 1, hide,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification n = b.setSmallIcon(R.drawable.ic_spark_white)
                .setContentTitle(getString(R.string.notif_title))
                .setContentText(getString(R.string.notif_text))
                .setContentIntent(pi)
                .addAction(new Notification.Action.Builder(
                        Icon.createWithResource(this, R.drawable.ic_spark_white),
                        getString(R.string.notif_hide), hidePi).build())
                .setOngoing(true)
                .build();

        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIF_ID, n);
        }
    }

    private void showPill() {
        if (added) return;
        if (!Settings.canDrawOverlays(this)) {
            stopSelf();
            return;
        }
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        if (wm == null) {
            stopSelf();
            return;
        }

        pill = new TextView(this);
        pill.setText("✦  Ask DeepSeek");
        pill.setTextSize(14);
        pill.setTextColor(Ui.INK);
        pill.setGravity(Gravity.CENTER);
        pill.setPadding(dp(18), dp(11), dp(18), dp(11));
        pill.setBackground(Ui.stroke(0xFFFFFFFF, 0x1F000000, dp(1), dp(26)));
        pill.setElevation(dp(12));

        lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        lp.y = dp(72);

        pill.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    downRawY = e.getRawY();
                    startY = lp.y;
                    moved = false;
                    return true;
                case android.view.MotionEvent.ACTION_MOVE:
                    float dy = downRawY - e.getRawY();
                    if (Math.abs(dy) > dp(6)) moved = true;
                    if (moved) {
                        lp.y = (int) Math.max(dp(16), startY + dy);
                        try {
                            wm.updateViewLayout(v, lp);
                        } catch (Exception ignored) {
                        }
                    }
                    return true;
                case android.view.MotionEvent.ACTION_UP:
                    if (!moved) openAssistant();
                    return true;
                default:
                    return false;
            }
        });

        try {
            wm.addView(pill, lp);
            added = true;
        } catch (Exception e) {
            stopSelf();
        }
    }

    private void openAssistant() {
        try {
            startActivity(new Intent(this, AssistActivity.class)
                    .setAction("com.deepseek.assist.SHOW")
                    .putExtra("mode", "voice")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception ignored) {
        }
        stopSelf();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (added && pill != null && wm != null) {
            try {
                wm.removeView(pill);
            } catch (Exception ignored) {
            }
            added = false;
        }
    }

    private int dp(float v) {
        return Ui.dp(this, v);
    }
}
