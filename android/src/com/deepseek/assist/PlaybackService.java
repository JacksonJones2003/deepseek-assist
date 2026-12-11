package com.deepseek.assist;

import android.accessibilityservice.AccessibilityService;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.graphics.Bitmap;
import android.hardware.HardwareBuffer;
import android.os.Build;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.Locale;

/**
 * Small accessibility service whose only job is pressing Play in a media app after we
 * deep-link to a song. Apple Music has no intent that starts playback, so this is the
 * only reliable way to satisfy "play <song>".
 */
public class PlaybackService extends AccessibilityService {
    private static volatile PlaybackService instance;
    private static volatile String wantTrack;

    public static boolean ready() {
        return instance != null;
    }

    public interface CaptureCallback {
        void onCaptured(Bitmap bitmap);
    }

    public static void capture(CaptureCallback callback) {
        PlaybackService service = instance;
        if (service == null || Build.VERSION.SDK_INT < 30) {
            callback.onCaptured(null);
            return;
        }
        try {
            service.takeScreenshot(Display.DEFAULT_DISPLAY, service.getMainExecutor(),
                    new TakeScreenshotCallback() {
                        @Override
                        public void onSuccess(ScreenshotResult result) {
                            Bitmap bitmap = null;
                            HardwareBuffer buffer = result.getHardwareBuffer();
                            try {
                                Bitmap wrapped = Bitmap.wrapHardwareBuffer(buffer, result.getColorSpace());
                                if (wrapped != null) {
                                    bitmap = wrapped.copy(Bitmap.Config.ARGB_8888, false);
                                }
                            } catch (Throwable ignored) {
                            }
                            try {
                                buffer.close();
                            } catch (Throwable ignored) {
                            }
                            callback.onCaptured(bitmap);
                        }

                        @Override
                        public void onFailure(int errorCode) {
                            callback.onCaptured(null);
                        }
                    });
        } catch (Throwable t) {
            callback.onCaptured(null);
        }
    }

    public static void setTrack(String track) {
        wantTrack = track;
    }

    /** Turns the display off. Accessibility lock is preferred; Shizuku power key is the fallback. */
    public static boolean lockScreen() {
        PlaybackService service = instance;
        if (service != null && Build.VERSION.SDK_INT >= 28) {
            try {
                return service.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN);
            } catch (Throwable ignored) {
            }
        }
        if (ShizukuShell.ready() && ShizukuShell.granted()) {
            ShizukuShell.run("/system/bin/input keyevent 26");
            return true;
        }
        return false;
    }

    public static void enableSpeaker() {
        PlaybackService service = instance;
        android.util.Log.i("Speaker", "enableSpeaker requested");
        if (service == null) return;
        new android.os.Handler(android.os.Looper.getMainLooper())
                .postDelayed(() -> service.clickSpeaker(0), 5000);
    }

    private void clickSpeaker(int attempt) {
        try {
            for (android.view.accessibility.AccessibilityWindowInfo window : getWindows()) {
                AccessibilityNodeInfo root = window.getRoot();
                if (root == null) continue;
                CharSequence pkg = root.getPackageName();
                android.util.Log.i("Speaker", "attempt " + attempt + " window=" + pkg);
                if (pkg != null) {
                    String name = pkg.toString();
                    if (name.contains("dialer") || name.contains("incallui")
                            || name.contains("incall") || name.contains("phone")) {
                        if (clickSpeakerNode(root)) return;
                    }
                }
            }
            AccessibilityNodeInfo active = getRootInActiveWindow();
            if (active != null && clickSpeakerNode(active)) return;
        } catch (Throwable ignored) {
        }
        if (attempt < 10) {
            int next = attempt + 1;
            new android.os.Handler(android.os.Looper.getMainLooper())
                    .postDelayed(() -> clickSpeaker(next), 2000);
        }
    }

    private boolean clickSpeakerNode(AccessibilityNodeInfo node) {
        if (node == null) return false;
        CharSequence text = node.getText();
        CharSequence desc = node.getContentDescription();
        String label = ((text == null ? "" : text.toString()) + " "
                + (desc == null ? "" : desc.toString())).toLowerCase(Locale.US);
        CharSequence cls = node.getClassName();
        boolean button = cls != null && (cls.toString().contains("Button")
                || cls.toString().contains("ImageButton")
                || cls.toString().contains("Toggle"));
        boolean speakerLabel = label.contains("speaker") || label.contains("loudspeaker")
                || label.contains("hands-free") || label.contains("handsfree");
        if (speakerLabel) {
            android.util.Log.i("Speaker", "candidate " + cls + " label=" + label
                    + " clickable=" + node.isClickable());
        }
        if ((button || node.isClickable()) && speakerLabel) {
            if (node.isCheckable() && node.isChecked()) return true;
            if (node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true;
            AccessibilityNodeInfo parent = node.getParent();
            while (parent != null) {
                if (parent.isClickable()
                        && parent.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    return true;
                }
                parent = parent.getParent();
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            if (clickSpeakerNode(node.getChild(i))) return true;
        }
        return false;
    }

    public static void pressClockStart() {
        PlaybackService service = instance;
        if (service == null) return;
        new android.os.Handler(android.os.Looper.getMainLooper())
                .postDelayed(() -> service.clickClockStart(0), 1000);
    }

    private void clickClockStart(int attempt) {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root != null && clickStartButton(root)) return;
        } catch (Throwable ignored) {
        }
        if (attempt < 5) {
            int next = attempt + 1;
            new android.os.Handler(android.os.Looper.getMainLooper())
                    .postDelayed(() -> clickClockStart(next), 500);
        }
    }

    private boolean clickStartButton(AccessibilityNodeInfo node) {
        if (node == null) return false;
        CharSequence cls = node.getClassName();
        CharSequence desc = node.getContentDescription();
        CharSequence text = node.getText();
        boolean button = cls != null && cls.toString().contains("Button");
        if (button && ((desc != null && "Start".contentEquals(desc))
                || (text != null && "Start".contentEquals(text)))) {
            return node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            if (clickStartButton(node.getChild(i))) return true;
        }
        return false;
    }

    public static void setClockTimer(int totalSeconds) {
        PlaybackService service = instance;
        if (service == null) return;
        new android.os.Handler(android.os.Looper.getMainLooper())
                .postDelayed(() -> service.applyClockTimer(totalSeconds, 0), 1200);
    }

    private void applyClockTimer(int totalSeconds, int attempt) {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            int h = totalSeconds / 3600;
            int m = (totalSeconds % 3600) / 60;
            int sec = totalSeconds % 60;
            boolean wheels = root != null;
            if (wheels) {
                wheels = setWheel(root, "H", h) && setWheel(root, "M", m) && setWheel(root, "S", sec);
            }
            boolean started = wheels && clickTimerStart(root);
            if (!started && attempt < 5) {
                int next = attempt + 1;
                new android.os.Handler(android.os.Looper.getMainLooper())
                        .postDelayed(() -> applyClockTimer(totalSeconds, next), 600);
            }
        } catch (Throwable ignored) {
        }
    }

    private boolean setWheel(AccessibilityNodeInfo node, String suffix, int value) {
        AccessibilityNodeInfo wheel = findWheel(node, suffix);
        if (wheel == null) return false;
        android.os.Bundle args = new android.os.Bundle();
        args.putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, value);
        return wheel.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.getId(), args);
    }

    private AccessibilityNodeInfo findWheel(AccessibilityNodeInfo node, String suffix) {
        if (node == null) return null;
        CharSequence desc = node.getContentDescription();
        CharSequence cls = node.getClassName();
        if (desc != null && cls != null && cls.toString().contains("SeekBar")
                && desc.toString().endsWith(suffix)) {
            return node;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo found = findWheel(node.getChild(i), suffix);
            if (found != null) return found;
        }
        return null;
    }

    private boolean clickTimerStart(AccessibilityNodeInfo node) {
        if (node == null) return false;
        CharSequence text = node.getText();
        CharSequence desc = node.getContentDescription();
        if ((text != null && "Start".contentEquals(text))
                || (desc != null && "Start".contentEquals(desc))) {
            return node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            if (clickTimerStart(node.getChild(i))) return true;
        }
        return false;
    }

    private static final String GOOGLE_APP = "com.google.android.googlequicksearchbox";
    private static volatile String lensQuery;
    private static volatile long lensDeadline;
    private boolean lensBoxTapped;
    private long lensTappedAt;
    private final android.os.Handler lensHandler = new android.os.Handler(android.os.Looper.getMainLooper());

    /**
     * After the circled image is shared to Google Lens, type the user's question into Lens's
     * "Ask about this image" box (it ignores text sent with the share). Fills, doesn't submit.
     */
    public static boolean fillLensWhenOpen(String text) {
        PlaybackService s = instance;
        if (s == null || text == null || text.trim().isEmpty()) return false;
        lensQuery = text.trim();
        lensDeadline = android.os.SystemClock.uptimeMillis() + 15000;
        s.lensHandler.post(() -> {
            s.lensBoxTapped = false;
            s.lensHandler.removeCallbacks(s.lensStep);
            s.lensHandler.postDelayed(s.lensStep, 400);
        });
        return true;
    }

    private final Runnable lensStep = new Runnable() {
        @Override
        public void run() {
            String text = lensQuery;
            if (text == null) return;
            if (android.os.SystemClock.uptimeMillis() > lensDeadline) {
                android.util.Log.i("Lens", "gave up filling the Lens box");
                StatusToast.hide();
                lensQuery = null;
                keyboardHidden(false);
                return;
            }
            try {
                AccessibilityNodeInfo root = getRootInActiveWindow();
                if (root != null && root.getPackageName() != null
                        && GOOGLE_APP.contentEquals(root.getPackageName())) {
                    AccessibilityNodeInfo edit = findEditable(root);
                    if (edit != null) {
                        android.os.Bundle args = new android.os.Bundle();
                        args.putCharSequence(
                                AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
                        if (edit.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                            android.util.Log.i("Lens", "filled Lens box: " + text);
                            StatusToast.done(PlaybackService.this, "Searching Lens: \"" + text + "\"");
                            lensQuery = null;
                            lensHandler.postDelayed(PlaybackService.this::submitLens, 250);
                            return;
                        }
                    } else if (!lensBoxTapped
                            || android.os.SystemClock.uptimeMillis() - lensTappedAt > 1500) {
                        // Lens may still be loading its own results and close the box again:
                        // if no input appeared within 1.5 s of a tap, tap again.
                        java.util.List<AccessibilityNodeInfo> box = root.findAccessibilityNodeInfosByViewId(
                                GOOGLE_APP + ":id/lensient_searchbox_searchresults_text_view");
                        if (box == null || box.isEmpty()) box = root.findAccessibilityNodeInfosByText("Ask about this image");
                        if (box == null || box.isEmpty()) box = root.findAccessibilityNodeInfosByText("Add to your search");
                        if (box != null) {
                            // Keep the keyboard from flashing up while we type into Lens for the user.
                        if (box != null && !box.isEmpty()) keyboardHidden(true);
                        for (AccessibilityNodeInfo n : box) {
                                AccessibilityNodeInfo target = n;
                                while (target != null && !target.isClickable()) target = target.getParent();
                                if (target != null && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                                    lensBoxTapped = true;
                                    lensTappedAt = android.os.SystemClock.uptimeMillis();
                                    android.util.Log.i("Lens", "opened the Lens question box");
                                    break;
                                }
                            }
                        }
                    }
                }
            } catch (Throwable t) {
                android.util.Log.w("Lens", "fill step failed: " + t);
            }
            lensHandler.postDelayed(this, 300);
        }
    };

    /** Presses Lens's search: the field's IME action, else Enter via Shizuku. */
    private void submitLens() {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            AccessibilityNodeInfo edit = root == null ? null : findEditable(root);
            boolean done = false;
            if (edit != null && Build.VERSION.SDK_INT >= 30) {
                done = edit.performAction(
                        AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId());
            }
            if (!done && ShizukuShell.ready() && ShizukuShell.granted()) {
                ShizukuShell.run("input keyevent 66");
                done = true;
            }
            android.util.Log.i("Lens", "submitted Lens search: " + done);
        } catch (Throwable t) {
            android.util.Log.w("Lens", "submit failed: " + t);
        }
        // Give Lens a moment to drop focus, then let the keyboard work normally again.
        lensHandler.postDelayed(() -> keyboardHidden(false), 800);
    }

    /** Temporarily suppresses the on-screen keyboard (accessibility soft-keyboard control). */
    private void keyboardHidden(boolean hidden) {
        try {
            boolean ok = getSoftKeyboardController().setShowMode(hidden
                    ? SHOW_MODE_HIDDEN : SHOW_MODE_AUTO);
            android.util.Log.i("Lens", "keyboard " + (hidden ? "suppressed" : "restored") + ": " + ok);
        } catch (Throwable t) {
            android.util.Log.w("Lens", "keyboard control failed: " + t);
        }
    }

    private static AccessibilityNodeInfo findEditable(AccessibilityNodeInfo node) {
        if (node == null) return null;
        if (node.isEditable() && node.isVisibleToUser()) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo found = findEditable(node.getChild(i));
            if (found != null) return found;
        }
        return null;
    }

    /** adb test hook: logs the active window's labelled nodes (works on animating screens). */
    public static void dumpWindow() {
        PlaybackService s = instance;
        if (s == null) {
            android.util.Log.i("A11yDump", "service not running");
            return;
        }
        s.lensHandler.post(() -> {
            AccessibilityNodeInfo root = s.getRootInActiveWindow();
            android.util.Log.i("A11yDump", "window " + (root == null ? "null" : root.getPackageName()));
            dumpNode(root, 0);
        });
    }

    private static void dumpNode(AccessibilityNodeInfo n, int depth) {
        if (n == null || depth > 40) return;
        CharSequence t = n.getText();
        CharSequence d = n.getContentDescription();
        String id = n.getViewIdResourceName();
        CharSequence st = Build.VERSION.SDK_INT >= 30 ? n.getStateDescription() : null;
        AccessibilityNodeInfo.RangeInfo range = n.getRangeInfo();
        if ((t != null && t.length() > 0) || (d != null && d.length() > 0) || n.isClickable()
                || (st != null && st.length() > 0) || range != null || n.isCheckable() || n.isScrollable()) {
            android.graphics.Rect r = new android.graphics.Rect();
            n.getBoundsInScreen(r);
            StringBuilder acts = new StringBuilder();
            for (AccessibilityNodeInfo.AccessibilityAction a : n.getActionList()) {
                if (a.getId() == AccessibilityNodeInfo.ACTION_FOCUS || a.getId() == AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS
                        || a.getId() == AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS
                        || a.getId() == AccessibilityNodeInfo.ACTION_SELECT || a.getId() == AccessibilityNodeInfo.ACTION_CLEAR_SELECTION) {
                    continue;
                }
                acts.append(a.getLabel() != null ? a.getLabel() : Integer.toHexString(a.getId())).append('/');
            }
            android.util.Log.i("A11yDump", depth + " " + n.getClassName() + " id=" + id + " text=" + t
                    + " desc=" + d + (st != null ? " state=" + st : "")
                    + (range != null ? " range=" + range.getMin() + ".." + range.getMax() + "@" + range.getCurrent() : "")
                    + " click=" + n.isClickable() + (n.isCheckable() ? " checked=" + n.isChecked() : "")
                    + (n.isSelected() ? " selected" : "") + (n.isScrollable() ? " scroll" : "")
                    + " acts=" + acts + " " + r);
        }
        for (int i = 0; i < n.getChildCount(); i++) dumpNode(n.getChild(i), depth + 1);
    }

    /**
     * If the clock app is in front, press Back so it closes and the previous screen (the
     * assistant, or whatever the user was in) returns. Returns true if it pressed Back.
     */
    public static boolean closeClock() {
        return closeApp("com.google.android.deskclock");
    }

    /** Package of the active (front) window as accessibility sees it, or "" (for diagnostics). */
    public static String activePackage() {
        PlaybackService s = instance;
        if (s == null) return "(service not running)";
        try {
            AccessibilityNodeInfo root = s.getRootInActiveWindow();
            return root == null || root.getPackageName() == null ? "(no active window)" : root.getPackageName().toString();
        } catch (Throwable t) {
            return "(" + t.getClass().getSimpleName() + ")";
        }
    }

    /** True if the given app's window is the active (front) one. */
    public static boolean isFront(String pkg) {
        PlaybackService s = instance;
        if (s == null) return false;
        try {
            AccessibilityNodeInfo root = s.getRootInActiveWindow();
            return root != null && root.getPackageName() != null && pkg.contentEquals(root.getPackageName());
        } catch (Throwable t) {
            return false;
        }
    }

    /** Presses Back if the given app is in front (its screen closes; music etc. keeps going). */
    public static boolean closeApp(String pkg) {
        PlaybackService s = instance;
        if (s == null) return false;
        try {
            AccessibilityNodeInfo root = s.getRootInActiveWindow();
            if (root != null && root.getPackageName() != null && pkg.contentEquals(root.getPackageName())) {
                return s.performGlobalAction(GLOBAL_ACTION_BACK);
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    public interface Lines {
        /** null if the clock screen couldn't be read. */
        void done(java.util.List<String> lines);
    }

    /**
     * Reads Google Clock's alarm cards ("Alarm Today 6:45 AM Alarm is currently enabled.") or
     * running timers ("label|14 minutes 33 seconds remaining"), scrolling long alarm lists.
     * The caller has already opened the right Clock screen.
     */
    public static void readClock(boolean alarms, Lines callback) {
        PlaybackService s = instance;
        if (s == null) {
            callback.done(null);
            return;
        }
        java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<>();
        s.lensHandler.postDelayed(() -> s.readClockStep(alarms, callback, seen, 0,
                android.os.SystemClock.uptimeMillis() + 6000), 600);
    }

    private void readClockStep(boolean alarms, Lines callback, java.util.LinkedHashSet<String> seen,
                               int scrolls, long deadline) {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            boolean inClock = root != null && root.getPackageName() != null
                    && "com.google.android.deskclock".contentEquals(root.getPackageName());
            if (inClock) {
                if (alarms) {
                    int before = seen.size();
                    collectAlarms(root, seen);
                    AccessibilityNodeInfo list = findScrollable(root);
                    if (list != null && scrolls < 8 && (seen.size() > before || scrolls == 0)
                            && list.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) {
                        lensHandler.postDelayed(() -> readClockStep(true, callback, seen, scrolls + 1, deadline), 450);
                        return;
                    }
                    if (!seen.isEmpty() || findByLabel(root, "(?i)^(add alarm|no alarms.*)$") != null) {
                        callback.done(new java.util.ArrayList<>(seen));
                        return;
                    }
                } else {
                    java.util.List<String> remaining = new java.util.ArrayList<>();
                    java.util.List<String> labels = new java.util.ArrayList<>();
                    collectTimers(root, remaining, labels);
                    boolean keypad = findByLabel(root, "(?i)^start$") != null
                            && findByLabel(root, "(?i)^(\\+\\s?1:00|add one minute.*)$") == null;
                    if (!remaining.isEmpty() || keypad) {
                        java.util.List<String> out = new java.util.ArrayList<>();
                        for (int i = 0; i < remaining.size(); i++) {
                            out.add((i < labels.size() ? labels.get(i) : "") + "|" + remaining.get(i));
                        }
                        callback.done(out);
                        return;
                    }
                }
            }
        } catch (Throwable t) {
            android.util.Log.w("ClockRead", "read failed: " + t);
        }
        if (android.os.SystemClock.uptimeMillis() > deadline) {
            callback.done(alarms && !seen.isEmpty() ? new java.util.ArrayList<>(seen) : null);
            return;
        }
        lensHandler.postDelayed(() -> readClockStep(alarms, callback, seen, scrolls, deadline), 350);
    }

    private static void collectAlarms(AccessibilityNodeInfo n, java.util.Set<String> out) {
        if (n == null) return;
        CharSequence d = n.getContentDescription();
        if (d != null && d.toString().startsWith("Alarm ") && d.toString().contains("currently")) {
            out.add(d.toString().trim());
        }
        for (int i = 0; i < n.getChildCount(); i++) collectAlarms(n.getChild(i), out);
    }

    private static void collectTimers(AccessibilityNodeInfo n, java.util.List<String> remaining,
                                      java.util.List<String> labels) {
        if (n == null) return;
        CharSequence d = n.getContentDescription();
        if (d != null) {
            String s = d.toString().trim();
            if (s.matches("(?i).*\\b(remaining|paused)$")) remaining.add(s);
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("(?i)^(?:pause|resume|start) (.+)$").matcher(s);
            if (m.matches()) labels.add(m.group(1).equalsIgnoreCase("timer") ? "" : m.group(1));
        }
        for (int i = 0; i < n.getChildCount(); i++) collectTimers(n.getChild(i), remaining, labels);
    }

    private static AccessibilityNodeInfo findScrollable(AccessibilityNodeInfo n) {
        if (n == null) return null;
        if (n.isScrollable() && n.isVisibleToUser()) return n;
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo f = findScrollable(n.getChild(i));
            if (f != null) return f;
        }
        return null;
    }

    public interface Count {
        void done(int count);
    }

    /**
     * Presses the delete (X) button of each running timer on Google Clock's timers screen.
     * A running timer's card has a "+1:00" button; its X sits above that, which keeps us off
     * the new-timer keypad's backspace (also labelled "Delete"). Reports how many were deleted.
     */
    public static void deleteClockTimers(Count callback) {
        PlaybackService s = instance;
        if (s == null) {
            callback.done(-1);
            return;
        }
        s.lensHandler.postDelayed(() -> s.deleteTimerStep(callback, 0, 0,
                android.os.SystemClock.uptimeMillis() + 8000), 700);
    }

    private void deleteTimerStep(Count callback, int deleted, int idleSteps, long deadline) {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            boolean inClock = root != null && root.getPackageName() != null
                    && "com.google.android.deskclock".contentEquals(root.getPackageName());
            if (inClock) {
                AccessibilityNodeInfo addMinute = findByLabel(root, "(?i)^(\\+\\s?1:00|add 1 minute|\\+1 minute)$");
                if (addMinute == null) {
                    // No running timer card on screen (empty keypad or all deleted).
                    if (idleSteps >= 2 || deleted > 0) {
                        android.util.Log.i("Timers", "deleted " + deleted + " timer(s)");
                        callback.done(deleted);
                        return;
                    }
                    lensHandler.postDelayed(() -> deleteTimerStep(callback, deleted, idleSteps + 1, deadline), 400);
                    return;
                }
                android.graphics.Rect plus = new android.graphics.Rect();
                addMinute.getBoundsInScreen(plus);
                AccessibilityNodeInfo x = findDeleteAbove(root, plus.top);
                if (x != null && x.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    android.util.Log.i("Timers", "pressed delete on a timer");
                    int count = deleted + 1;
                    lensHandler.postDelayed(() -> deleteTimerStep(callback, count, 0, deadline), 650);
                    return;
                }
                android.util.Log.w("Timers", "running timer found but no delete button");
            }
        } catch (Throwable t) {
            android.util.Log.w("Timers", "delete step failed: " + t);
        }
        if (android.os.SystemClock.uptimeMillis() > deadline) {
            callback.done(deleted > 0 ? deleted : -1);
            return;
        }
        lensHandler.postDelayed(() -> deleteTimerStep(callback, deleted, idleSteps, deadline), 400);
    }

    private static AccessibilityNodeInfo findByLabel(AccessibilityNodeInfo n, String regex) {
        if (n == null) return null;
        CharSequence t = n.getText();
        CharSequence d = n.getContentDescription();
        if ((t != null && t.toString().trim().matches(regex)) || (d != null && d.toString().trim().matches(regex))) {
            return n;
        }
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo f = findByLabel(n.getChild(i), regex);
            if (f != null) return f;
        }
        return null;
    }

    private static AccessibilityNodeInfo findDeleteAbove(AccessibilityNodeInfo n, int limitY) {
        if (n == null) return null;
        CharSequence t = n.getText();
        CharSequence d = n.getContentDescription();
        String id = n.getViewIdResourceName();
        String label = ((d != null ? d : "") + " " + (t != null ? t : "")).trim().toLowerCase(Locale.US);
        // Google Clock labels it "Delete <timer name>" ("Delete dstest", "Delete timer").
        boolean looksDelete = label.matches("(delete|remove|close|dismiss|cancel)\\b.*")
                || (id != null && id.toLowerCase(Locale.US).matches(".*(delete|remove|close).*"));
        if (looksDelete && n.isClickable()) {
            android.graphics.Rect r = new android.graphics.Rect();
            n.getBoundsInScreen(r);
            if (r.bottom <= limitY) return n;
        }
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo f = findDeleteAbove(n.getChild(i), limitY);
            if (f != null) return f;
        }
        return null;
    }

    public static void clickPlay() {
        PlaybackService s = instance;
        if (s != null) s.doClickPlay();
    }

    @Override
    public void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        keyboardHidden(false); // never leave the keyboard suppressed from an earlier run
        startKeeper();
    }

    private void startKeeper() {
        try {
            NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (manager != null) {
                NotificationChannel channel = new NotificationChannel(
                        "accessibility_active", "Accessibility active",
                        NotificationManager.IMPORTANCE_LOW);
                channel.setDescription("Keeps accessibility available while the assistant runs.");
                manager.createNotificationChannel(channel);
            }
            Notification notification = new Notification.Builder(this, "accessibility_active")
                    .setSmallIcon(R.drawable.ic_mic)
                    .setContentTitle("DeepSeek Assist is active")
                    .setContentText("Accessibility is on for Circle to Search and media control.")
                    .setOngoing(true)
                    .build();
            startForeground(77, notification);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public void onDestroy() {
        keyboardHidden(false);
        instance = null;
        try {
            stopForeground(true);
        } catch (Throwable ignored) {
        }
        super.onDestroy();
    }

    private void doClickPlay() {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root != null) click(root, 0);
        } catch (Throwable ignored) {
        }
    }

    private boolean click(AccessibilityNodeInfo node, int depth) {
        if (node == null || depth > 30) return false;
        if (wantTrack != null) {
            if (matchesTrack(node.getText()) || matchesTrack(node.getContentDescription())) {
                AccessibilityNodeInfo target = node;
                while (target != null && !target.isClickable()) target = target.getParent();
                if (target != null && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true;
                if (node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true;
            }
            for (int i = 0; i < node.getChildCount(); i++) {
                if (click(node.getChild(i), depth + 1)) return true;
            }
            return false;
        }
        if (isPlay(node.getText()) || isPlay(node.getContentDescription())) {
            AccessibilityNodeInfo target = node;
            while (target != null && !target.isClickable()) target = target.getParent();
            if (target != null && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true;
            if (node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            if (click(node.getChild(i), depth + 1)) return true;
        }
        return false;
    }

    private static boolean matchesTrack(CharSequence text) {
        if (text == null || wantTrack == null) return false;
        String t = text.toString().toLowerCase(Locale.US).replaceAll("[^a-z0-9 ]", " ").replaceAll("\\s+", " ").trim();
        String w = wantTrack.toLowerCase(Locale.US).replaceAll("[^a-z0-9 ]", " ").replaceAll("\\s+", " ").trim();
        if (t.isEmpty() || w.isEmpty()) return false;
        return t.equals(w) || (w.length() > 4 && t.contains(w));
    }

    private static boolean isPlay(CharSequence text) {
        if (text == null) return false;
        String t = text.toString().trim().toLowerCase(Locale.US);
        return t.equals("play") || t.equals("play song") || t.equals("play music");
    }
}
