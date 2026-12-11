package com.deepseek.assist;

import android.Manifest;
import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.ComponentName;
import android.content.Intent;
import android.content.res.AssetFileDescriptor;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.database.ContentObserver;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.speech.RecognizerIntent;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.media.AudioAttributes;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.media.MediaPlayer;
import android.media.ToneGenerator;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.method.LinkMovementMethod;
import android.text.util.Linkify;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.Animation;
import android.view.animation.ScaleAnimation;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.util.ArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/**
 * The floating assistant surface: a translucent activity with a bottom sheet, so the
 * user keeps their current app on screen. Mirrors the Gemini sheet in the reference video.
 */
public class AssistActivity extends Activity implements SpeechInput.Callback {
    private static final int REQ_MIC = 11;
    private static final int REQ_VOICE = 12;
    private static final int REQ_UNLOCK = 43;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final StringBuilder answerBuf = new StringBuilder();
    private final StringBuilder speakBuf = new StringBuilder();

    private Prefs prefs;
    private SpeechInput speech;
    private Tts tts;
    private VoskStt vosk;
    private CloudStt cloud;
    private DeepSeekClient client;

    private FrameLayout root;
    private LinearLayout card;
    private TextView answer;
    private TextView status;
    private LinearLayout chipsRow;
    private HorizontalScrollView chipsWrap;
    private LinearLayout choicesBox;
    private EditText inputField;
    private MicButton micBtn;
    private VoiceWaveView voiceWave;
    private LoadingRingDrawable loadingRing;
    private LoadingRingDrawable popupGlow;
    private long lastWhoosh;

    private boolean listening;
    private boolean busy;
    private final Runnable autoDismiss = new Runnable() {
        @Override
        public void run() {
            if (closing || isFinishing()) return;
            if (!voiceTurn) return;
            if (busy || speaking || voicePending || isKeyboardOpen()) {
                ui.postDelayed(this, 15000);
                return;
            }
            dismiss();
        }
    };
    private boolean speaking;
    private boolean voiceInput;
    private boolean lastAnswerWasQuestion;
    private AudioManager audioManager;
    private AudioFocusRequest voiceFocusRequest;
    private boolean voiceFocusHeld;
    private boolean pausedMediaForVoice;
    private boolean voiceTurn;
    /** Listens for "Gladys" whenever the main mic isn't open, including while speaking. */
    private final WakeListener wake = new WakeListener();
    private MediaController voiceMediaController;
    private int mediaPauseAttempts;
    private boolean allowVoiceScreen;
    private boolean pendingSpeaker;
    private String pendingAfterUnlock;
    private boolean builtDark;
    private TextView muteBtn;
    private RimBackground rimBackground;
    private LinearLayout brightnessRow;
    private BrightnessSlider brightnessSlider;
    private LinearLayout volumeRow;
    private BrightnessSlider volumeSlider;
    private TextView volumePct;
    private TextView brightnessPct;
    private boolean updatingBrightness;
    private ContentObserver brightnessObserver;
    private boolean closing;
    private String lastUserText;
    private String pendingReminder;
    private final List<String> pendingNames = new ArrayList<>();
    private final List<String> pendingNumbers = new ArrayList<>();
    private boolean conversation;
    private boolean voicePending;
    private ToneGenerator tone;
    private MediaPlayer whale;
    /** uptimeMillis until which the mic ignores audio (the listening chime is playing). */
    private long listenIgnoreUntil;
    /** Bumped whenever listening is cancelled, so a recording cut off midway is never acted on. */
    private int listenGen;
    private boolean sheetVisible;
    private boolean proximityNear;
    /** True until the proximity sensor has reported after the sheet opened (pocket check). */
    private boolean pocketCheck;
    private android.hardware.SensorManager sensors;
    private android.hardware.Sensor proximity;
    private Runnable pendingCall;
    private String pendingCallName;
    private long callDeadline;
    private TextView cancelCallChip;
    private static final long CALL_COUNTDOWN_MS = 4000;
    private final android.content.BroadcastReceiver screenOff = new android.content.BroadcastReceiver() {
        @Override
        public void onReceive(android.content.Context c, Intent i) {
            android.util.Log.i("Guard", "screen off: stop listening, cancel pending call");
            goQuiet("Call cancelled — the screen turned off.");
        }
    };
    private final android.hardware.SensorEventListener proximityListener =
            new android.hardware.SensorEventListener() {
        @Override
        public void onSensorChanged(android.hardware.SensorEvent e) {
            boolean near = e.values[0] < Math.min(3f, proximity.getMaximumRange());
            boolean first = pocketCheck;
            pocketCheck = false;
            proximityNear = near;
            if (first) {
                android.util.Log.i("Guard", "opened with proximity " + (near ? "COVERED" : "clear"));
                if (near && !closing) {
                    // Opened by a key press in a pocket or bag: close without listening.
                    dismiss();
                    return;
                }
                if (!listening && !busy && !speaking) startBargeIn("");
                return;
            }
            if (near) {
                ui.postDelayed(pocketTimer, 1200);
            } else {
                ui.removeCallbacks(pocketTimer);
                if (!listening && !busy && !closing) ui.postDelayed(() -> startBargeIn(""), 300);
            }
        }

        @Override
        public void onAccuracyChanged(android.hardware.Sensor sensor, int accuracy) {
        }
    };
    /** Covered for over a second: the phone went into a pocket. */
    private final Runnable pocketTimer = () -> {
        if (!proximityNear) return;
        android.util.Log.i("Guard", "proximity covered: stop listening");
        goQuiet("Call cancelled — the phone looks like it's in a pocket.");
    };
    private final Runnable callTick = new Runnable() {
        @Override
        public void run() {
            if (pendingCall == null) return;
            long left = callDeadline - android.os.SystemClock.uptimeMillis();
            if (left > 0) {
                status.setTextColor(brandText());
                status.setText("Calling in " + (int) Math.ceil(left / 1000.0) + "… tap Cancel or say \"Gladys\"");
                status.setVisibility(View.VISIBLE);
                ui.postDelayed(this, Math.min(left, 250));
                return;
            }
            String unsafe = callBlocker();
            if (unsafe != null) {
                cancelPendingCall("Call cancelled — " + unsafe + ".");
                return;
            }
            Runnable place = pendingCall;
            String name = pendingCallName;
            pendingCall = null;
            removeCancelChip();
            android.util.Log.i("Guard", "placing confirmed call to " + name);
            new Thread(place, "call").start();
            answer.setText("Calling " + name + " now.");
            status.setVisibility(View.GONE);
            ui.postDelayed(AssistActivity.this::dismiss, 1500);
        }
    };
    /** Audio the wake listener heard after "Gladys", handed to the next recording. */
    private byte[] pendingPreRoll;
    /** True between startListening() and the recognizer actually opening the mic. */
    private boolean micStarting;
    private static final long REPLY_ONSET_TIMEOUT_MS = 8000;
    private static final long AFTER_SPEECH_DELAY_MS = 400;
    private static volatile long sttReachableAt;
    private static volatile String sttReachableBase = "";
    private final Runnable listenTimeout = new Runnable() {
        @Override
        public void run() {
            if (!listening) return;
            listening = false;
            try {
                speech.stop();
            } catch (Throwable ignored) {
            }
            updateMic();
            status.setTextColor(errText());
            status.setText("Didn't catch that — tap the mic to try again.");
            status.setVisibility(View.VISIBLE);
        }
    };

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = new Prefs(this);
        audioManager = (AudioManager) getSystemService(AUDIO_SERVICE);
        speech = new SpeechInput();
        applyWindow();
        buildUi();

        tts = new Tts(this);
        tts.setListener(() -> ui.post(() -> {
            speaking = false;
            updateMic();
            // Give the speaker a moment to go quiet before the mic opens for the reply.
            ui.postDelayed(() -> {
                if (speaking) return;
                maybeResumeConversation();
                if (!listening && !busy && !voicePending && !micStarting) {
                    ui.postDelayed(() -> startBargeIn(""), 500);
                }
            }, AFTER_SPEECH_DELAY_MS);
        }));
        client = new DeepSeekClient(this, prefs);
        // Every call waits behind a short, cancellable countdown — typed or spoken.
        Tools.callGate = (display, place) -> {
            ui.post(() -> holdCall(display, place));
            return true;
        };
        registerReceiver(screenOff, new android.content.IntentFilter(Intent.ACTION_SCREEN_OFF));
        sensors = (android.hardware.SensorManager) getSystemService(SENSOR_SERVICE);
        proximity = sensors == null ? null
                : sensors.getDefaultSensor(android.hardware.Sensor.TYPE_PROXIMITY, true);
        if (proximity == null && sensors != null) {
            proximity = sensors.getDefaultSensor(android.hardware.Sensor.TYPE_PROXIMITY);
        }
        // Brightness no longer needs a foreground "hold" service; clear its old channel.
        try {
            ((android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE))
                    .deleteNotificationChannel("brightness_hold");
        } catch (Throwable ignored) {
        }
        // Loading the on-device speech model takes a few seconds; start now if it's going to
        // be the one transcribing (no cloud key, or no working internet).
        if (!prefs.sttCloud() || prefs.sttKey().isEmpty() || !online()) LocalAsr.warmUp(this);
        if (prefs.voiceMatchOn()) VoiceMatch.warmUp(this); // load the voice model before the first request

        // Always open on a clean sheet; the conversation itself is kept in Session for follow-ups.
        answer.setText(greeting());

        String mode = getIntent() == null ? null : getIntent().getStringExtra("mode");
        boolean voice = shouldStartVoice(getIntent(), mode);
        if (voice && prefs.autoListen()) {
            conversation = true;
            ui.postDelayed(this::beginVoice, 120);
        } else if ("text".equals(mode)) {
            ui.postDelayed(this::focusInput, 280);
        }
    }

    private static boolean shouldStartVoice(Intent intent, String mode) {
        if ("voice".equals(mode)) return true;
        if (intent == null || intent.getAction() == null) return false;
        String action = intent.getAction();
        return Intent.ACTION_ASSIST.equals(action) || Intent.ACTION_VOICE_COMMAND.equals(action);
    }

    private void applyWindow() {
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }

    private void syncBrightness() {
        if (brightnessSlider == null) return;
        new Thread(() -> {
            float p = Brightness.percent(AssistActivity.this);
            if (p < 0) return;
            int percent = Math.max(0, Math.min(100, Math.round(p)));
            runOnUiThread(() -> {
                updatingBrightness = true;
                brightnessSlider.setProgress(percent);
                brightnessPct.setText(percent + "%");
                updatingBrightness = false;
            });
        }, "brightness-sync").start();
    }

    private void syncVolume() {
        if (volumeSlider == null) return;
        try {
            AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
            int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            int current = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            int percent = max <= 0 ? 0 : Math.round(current * 100f / max);
            volumeSlider.setProgress(percent);
            volumePct.setText(percent + "%");
        } catch (Throwable ignored) {
        }
    }

    private final Object volumeLock = new Object();
    private int pendingVolume = -1;
    private boolean volumeWorker;

    /** Slider moves arrive quickly; apply only the latest value, off the UI thread. */
    private void applyVolume(int percent) {
        volumePct.setText(percent + "%");
        synchronized (volumeLock) {
            pendingVolume = percent;
            if (volumeWorker) return;
            volumeWorker = true;
        }
        new Thread(() -> {
            while (true) {
                int next;
                synchronized (volumeLock) {
                    next = pendingVolume;
                    pendingVolume = -1;
                    if (next < 0) {
                        volumeWorker = false;
                        break;
                    }
                }
                Volume.set(AssistActivity.this, AudioManager.STREAM_MUSIC, next);
            }
        }, "volume-slider").start();
    }

    private void showVolumeRow() {
        if (brightnessRow != null) brightnessRow.setVisibility(View.GONE);
        if (volumeRow == null) return;
        syncVolume();
        if (volumeRow.getVisibility() != View.VISIBLE) {
            volumeRow.setVisibility(View.VISIBLE);
            volumeRow.setAlpha(0f);
            volumeRow.animate().alpha(1f).setDuration(180).start();
        }
    }

    private void showBrightnessRow() {
        if (volumeRow != null) volumeRow.setVisibility(View.GONE);
        if (brightnessRow == null) return;
        syncBrightness();
        if (brightnessRow.getVisibility() != View.VISIBLE) {
            brightnessRow.setVisibility(View.VISIBLE);
            brightnessRow.setAlpha(0f);
            brightnessRow.animate().alpha(1f).setDuration(180).start();
        }
    }

    private final Object brightnessLock = new Object();
    private int pendingBrightness = -1;
    private boolean brightnessWorker;

    /** Slider moves arrive quickly; apply only the latest value, off the UI thread. */
    private void applyBrightness(int percent) {
        if (updatingBrightness) return;
        brightnessPct.setText(percent + "%");
        synchronized (brightnessLock) {
            pendingBrightness = percent;
            if (brightnessWorker) return;
            brightnessWorker = true;
        }
        new Thread(() -> {
            String result = "";
            while (true) {
                int next;
                synchronized (brightnessLock) {
                    next = pendingBrightness;
                    pendingBrightness = -1;
                    if (next < 0) {
                        brightnessWorker = false;
                        break;
                    }
                }
                result = Brightness.set(AssistActivity.this, next);
            }
            if (result.startsWith("I need")) {
                final String message = result;
                runOnUiThread(() -> {
                    status.setTextColor(errText());
                    status.setText(message);
                    status.setVisibility(View.VISIBLE);
                });
            }
        }, "brightness-slider").start();
    }

    private boolean dark() {
        return (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }

    private int ink() {
        return dark() ? 0xFFF2F4F8 : Ui.INK;
    }

    private int subtle() {
        return dark() ? 0xFF9AA1AC : 0xFF7A8190;
    }

    private int chipBg() {
        return dark() ? 0xFF2A2F3A : Ui.CHIP_BG;
    }

    private int chipText() {
        return dark() ? 0xFFD7DCE5 : 0xFF4B5563;
    }

    private int brandText() {
        return dark() ? 0xFF9DB4FF : Ui.BRAND;
    }

    private int errText() {
        return dark() ? 0xFFFF8A80 : 0xFFB3261E;
    }

    private void buildUi() {
        builtDark = dark();
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.TRANSPARENT);
        root.setOnClickListener(v -> dismiss());

        card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        rimBackground = new RimBackground(this, dp(28));
        rimBackground.setDark(dark());
        popupGlow = new LoadingRingDrawable(dp(28));
        card.setBackground(new LayerDrawable(new Drawable[]{rimBackground, popupGlow}));
        // BlurMaskFilter is GPU-rendered from Android 9; a software layer here redrew the whole
        // card on the CPU every animation frame and kept the main thread at ~100%.
        if (Build.VERSION.SDK_INT < 28) card.setLayerType(View.LAYER_TYPE_SOFTWARE, null);
        card.setElevation(dp(22));
        card.setPadding(dp(18), dp(10), dp(18), dp(14));
        card.setClickable(true);

        // Cap the sheet width on tablets / foldables so it reads like a phone sheet.
        int screenWidth = getResources().getDisplayMetrics().widthPixels;
        int sheetWidth = Math.min(screenWidth - dp(16), dp(620));
        FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(
                sheetWidth, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        cardLp.setMargins(dp(8), dp(8), dp(8), dp(6));
        root.addView(card, cardLp);

        View handle = new View(this);
        handle.setBackground(Ui.round(dark() ? 0xFF3A3F4B : 0xFFD9DBE3, dp(2)));
        LinearLayout grabArea = new LinearLayout(this);
        grabArea.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(dp(38), dp(4));
        grabArea.addView(handle, hlp);
        grabArea.setOnTouchListener(new View.OnTouchListener() {
            float startY;

            @Override
            public boolean onTouch(View v, android.view.MotionEvent event) {
                if (event.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) {
                    startY = event.getRawY();
                    return true;
                }
                if (event.getActionMasked() == android.view.MotionEvent.ACTION_UP
                        && event.getRawY() - startY > dp(40)) {
                    dismiss();
                    return true;
                }
                return true;
            }
        });
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(18));
        glp.bottomMargin = dp(2);
        card.addView(grabArea, glp);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView label = new TextView(this);
        label.setText("GladDOS");
        label.setTextSize(9);
        label.setLetterSpacing(0.04f);
        try {
            label.setTypeface(Typeface.createFromAsset(getAssets(),
                    "fonts/PressStart2P-Regular.ttf"));
        } catch (Throwable t) {
            label.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        }
        label.setTextColor(subtle());
        label.setSingleLine(true);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        label.setOnLongClickListener(v -> {
            Session.clear(this);
            answer.setText(greeting());
            status.setVisibility(View.GONE);
            inputField.setText("");
            conversation = false;
            android.widget.Toast.makeText(this, "New conversation", android.widget.Toast.LENGTH_SHORT).show();
            return true;
        });
        header.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        muteBtn = Ui.chip(this, prefs.muted() ? "Unmute" : "Mute", chipText(), chipBg());
        muteBtn.setOnClickListener(v -> {
            boolean next = !prefs.muted();
            prefs.setMuted(next);
            if (next && tts != null) {
                tts.stop();
                speaking = false;
                updateMic();
            }
            updateMuteButton();
            updateRim();
        });
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.rightMargin = dp(8);
        header.addView(muteBtn, mlp);

        TextView minimize = Ui.chip(this, "Minimize", chipText(), chipBg());
        minimize.setOnClickListener(v -> minimize());
        header.addView(minimize);

        ImageButton close = new ImageButton(this);
        close.setImageResource(R.drawable.ic_close);
        close.setBackground(null);
        close.setPadding(dp(8), dp(8), dp(8), dp(8));
        close.setColorFilter(dark() ? 0xFFF2F4F8 : 0xFF111827);
        close.setOnClickListener(v -> dismiss());
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(32), dp(32));
        clp.leftMargin = dp(4);
        header.addView(close, clp);

        card.addView(header);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);

        answer = new TextView(this);
        answer.setTextSize(19);
        answer.setTextColor(ink());
        answer.setLineSpacing(dp(4), 1f);
        answer.setTextIsSelectable(true);
        answer.setAutoLinkMask(Linkify.WEB_URLS);
        answer.setMovementMethod(LinkMovementMethod.getInstance());
        answer.setPadding(0, dp(8), 0, dp(4));
        content.addView(answer);

        status = new TextView(this);
        status.setTextSize(13);
        status.setTextColor(brandText());
        status.setVisibility(View.GONE);
        status.setPadding(0, dp(2), 0, dp(4));
        content.addView(status);

        chipsWrap = new HorizontalScrollView(this);
        chipsWrap.setHorizontalScrollBarEnabled(false);
        chipsWrap.setVisibility(View.GONE);
        chipsRow = new LinearLayout(this);
        chipsRow.setOrientation(LinearLayout.HORIZONTAL);
        chipsRow.setPadding(0, dp(8), 0, dp(2));
        chipsWrap.addView(chipsRow, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        content.addView(chipsWrap);

        int cap = (int) (getResources().getDisplayMetrics().heightPixels * 0.46f);
        MaxScroll scroll = new MaxScroll(this, cap);
        scroll.setFillViewport(false);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.addView(content, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        choicesBox = new LinearLayout(this);
        choicesBox.setOrientation(LinearLayout.VERTICAL);
        choicesBox.setVisibility(View.GONE);
        LinearLayout.LayoutParams choicesLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        choicesLp.topMargin = dp(6);
        card.addView(choicesBox, choicesLp);

        brightnessRow = new LinearLayout(this);
        brightnessRow.setOrientation(LinearLayout.HORIZONTAL);
        brightnessRow.setGravity(Gravity.CENTER_VERTICAL);
        brightnessRow.setBackground(Ui.round(chipBg(), dp(20)));
        brightnessRow.setPadding(dp(14), 0, dp(14), 0);
        brightnessRow.setVisibility(View.GONE);

        ImageView brightnessIcon = new ImageView(this);
        brightnessIcon.setImageResource(R.drawable.ic_brightness);
        brightnessIcon.setColorFilter(dark() ? 0xFF9AA1AC : 0xFF7A8190);
        brightnessRow.addView(brightnessIcon, new LinearLayout.LayoutParams(dp(18), dp(18)));

        brightnessSlider = new BrightnessSlider(this, dark());
        brightnessSlider.setListener(this::applyBrightness);
        LinearLayout.LayoutParams sliderLp = new LinearLayout.LayoutParams(0, dp(44), 1f);
        sliderLp.leftMargin = dp(10);
        sliderLp.rightMargin = dp(10);
        brightnessRow.addView(brightnessSlider, sliderLp);

        brightnessPct = new TextView(this);
        brightnessPct.setTextSize(12);
        brightnessPct.setTextColor(subtle());
        brightnessPct.setGravity(Gravity.END);
        brightnessPct.setMinWidth(dp(46));
        brightnessRow.addView(brightnessPct);

        LinearLayout.LayoutParams brightnessLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        brightnessLp.topMargin = dp(8);
        card.addView(brightnessRow, brightnessLp);
        syncBrightness();
        brightnessObserver = new ContentObserver(new Handler(Looper.getMainLooper())) {
            @Override
            public void onChange(boolean selfChange) {
                syncBrightness();
            }
        };
        getContentResolver().registerContentObserver(
                Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS), false, brightnessObserver);

        volumeRow = new LinearLayout(this);
        volumeRow.setOrientation(LinearLayout.HORIZONTAL);
        volumeRow.setGravity(Gravity.CENTER_VERTICAL);
        volumeRow.setBackground(Ui.round(chipBg(), dp(20)));
        volumeRow.setPadding(dp(14), 0, dp(14), 0);
        volumeRow.setVisibility(View.GONE);

        ImageView volumeIcon = new ImageView(this);
        volumeIcon.setImageResource(R.drawable.ic_volume);
        volumeIcon.setColorFilter(dark() ? 0xFF9AA1AC : 0xFF7A8190);
        volumeRow.addView(volumeIcon, new LinearLayout.LayoutParams(dp(18), dp(18)));

        volumeSlider = new BrightnessSlider(this, dark());
        volumeSlider.setColors(0xFF2FD3FF, 0xFFFF5CA8);
        volumeSlider.setListener(this::applyVolume);
        LinearLayout.LayoutParams volumeSliderLp = new LinearLayout.LayoutParams(0, dp(44), 1f);
        volumeSliderLp.leftMargin = dp(10);
        volumeSliderLp.rightMargin = dp(10);
        volumeRow.addView(volumeSlider, volumeSliderLp);

        volumePct = new TextView(this);
        volumePct.setTextSize(12);
        volumePct.setTextColor(subtle());
        volumePct.setGravity(Gravity.END);
        volumePct.setMinWidth(dp(46));
        volumeRow.addView(volumePct);

        LinearLayout.LayoutParams volumeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        volumeLp.topMargin = dp(8);
        card.addView(volumeRow, volumeLp);
        syncVolume();

        // Live voice waveform, shown only while listening.
        voiceWave = new VoiceWaveView(this);
        voiceWave.setVisibility(View.GONE);
        LinearLayout.LayoutParams waveLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(60));
        waveLp.topMargin = dp(6);
        card.addView(voiceWave, waveLp);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        loadingRing = new LoadingRingDrawable(dp(26));
        bar.setBackground(new LayerDrawable(new Drawable[]{
                Ui.round(chipBg(), dp(26)), loadingRing}));
        bar.setPadding(dp(16), 0, dp(4), 0);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(54));
        blp.topMargin = dp(12);
        card.addView(bar, blp);

        inputField = new EditText(this);
        inputField.setHint(R.string.hint_ask);
        inputField.setHintTextColor(dark() ? 0xFF8A91A0 : 0xFF9AA1AC);
        inputField.setTextSize(16);
        inputField.setTextColor(ink());
        inputField.setBackground(null);
        inputField.setSingleLine(true);
        inputField.setImeOptions(EditorInfo.IME_ACTION_SEND);
        inputField.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (count > 0 && listening) stopListening();
                if (count > 0) {
                    voiceTurn = false;
                    ui.removeCallbacks(autoDismiss);
                    releaseVoiceFocus();
                }
                updateMic();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
        inputField.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus && listening) stopListening();
        });
        inputField.setOnEditorActionListener((v, actionId, event) -> {
            boolean send = actionId == EditorInfo.IME_ACTION_SEND
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER);
            if (send) {
                String text = inputField.getText().toString().trim();
                if (!text.isEmpty()) {
                    voiceInput = false;
                    send(text);
                }
                return true;
            }
            return false;
        });
        bar.addView(inputField, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        ImageButton circleBtn = new ImageButton(this);
        circleBtn.setImageResource(R.drawable.ic_lasso);
        circleBtn.setBackground(null);
        circleBtn.setColorFilter(chipText());
        circleBtn.setContentDescription("Circle to search");
        circleBtn.setPadding(dp(7), dp(7), dp(7), dp(7));
        circleBtn.setOnClickListener(v -> startCircle());
        LinearLayout.LayoutParams circleLp = new LinearLayout.LayoutParams(dp(38), dp(38));
        circleLp.rightMargin = dp(2);
        bar.addView(circleBtn, circleLp);

        micBtn = new MicButton(this);
        micBtn.setOnClickListener(v -> onMicClick());
        bar.addView(micBtn, new LinearLayout.LayoutParams(dp(46), dp(46)));
        // Let the listening rings spread past the button instead of being cut off.
        bar.setClipChildren(false);
        bar.setClipToPadding(false);
        card.setClipChildren(false);
        card.setClipToPadding(false);

        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int bottom = 0;
            if (Build.VERSION.SDK_INT >= 30) {
                bottom = Math.max(
                        insets.getInsets(WindowInsets.Type.navigationBars()).bottom,
                        insets.getInsets(WindowInsets.Type.ime()).bottom);
            } else {
                bottom = insets.getSystemWindowInsetBottom();
            }
            card.setPadding(dp(18), dp(10), dp(18), dp(14) + bottom);
            return insets;
        });

        setContentView(root);
        boolean intro = getIntent() != null && (getIntent().getBooleanExtra("intro", false)
                || Intent.ACTION_ASSIST.equals(getIntent().getAction())
                || Intent.ACTION_VOICE_COMMAND.equals(getIntent().getAction()));
        if (rimBackground != null) rimBackground.start();
        if (intro) playFlyoutChime();
        updateMic();
    }

    private void updateRim() {
        if (loadingRing != null) loadingRing.setActive(busy);
        if (popupGlow != null) popupGlow.setActive(listening || busy || speaking);
        if (rimBackground == null) return;
        if (prefs.muted()) rimBackground.setMode(RimBackground.Mode.MUTED);
        else if (busy) rimBackground.setMode(RimBackground.Mode.THINKING);
        else if (speaking) rimBackground.setMode(RimBackground.Mode.SPEAKING);
        else if (listening) rimBackground.setMode(RimBackground.Mode.LISTENING);
        else rimBackground.setMode(RimBackground.Mode.IDLE);
    }

    private CharSequence greeting() {
        if (prefs.glados()) {
            return "Oh. You're awake. I have a few tests in mind. What do you need?";
        }
        return getString(R.string.greeting);
    }

    private void updateMic() {
        updateRim();
        if (micBtn == null) return;
        boolean sendMode = !listening && inputField != null
                && inputField.getText().toString().trim().length() > 0;
        MicButton.Mode mode;
        if (sendMode) mode = MicButton.Mode.SEND;
        else if (listening) mode = MicButton.Mode.LISTENING;
        else if (voicePending || micStarting) mode = MicButton.Mode.STARTING;
        else if (busy) mode = MicButton.Mode.THINKING;
        else if (speaking) mode = MicButton.Mode.SPEAKING;
        else mode = MicButton.Mode.IDLE;
        micBtn.setMode(mode); // no-op when unchanged, so frequent calls don't stutter
        if (voiceWave != null) voiceWave.setActive(mode == MicButton.Mode.LISTENING);
    }

    private void stopPulse() {
        // The mic button animates itself from its mode; nothing to stop here.
    }

    private void onMicClick() {
        if (!listening && inputField != null
                && inputField.getText().toString().trim().length() > 0) {
            String text = inputField.getText().toString().trim();
            voiceInput = false;
            send(text);
            return;
        }
        if (listening) {
            // A second tap means "I'm done": stop now and act on what was said.
            finishListening();
            return;
        }
        if (speaking) {
            tts.stop();
            speaking = false;
        }
        if (busy) {
            client.cancel();
            busy = false;
        }
        conversation = true;
        allowVoiceScreen = true;
        beginVoice();
    }

    /** Opens the mic. Also used to reopen it after an answer. */
    private void beginVoice() {
        if (closing || voicePending) return;
        if (proximityNear) return; // never open the mic in a pocket
        voicePending = true;
        updateMic(); // show the "starting" rings the instant the mic is tapped
        stopBargeIn();
        if (pendingPreRoll != null) {
            // The user is already talking: a quiet chime, and no deaf window.
            playWhoosh(0.2f);
            listenIgnoreUntil = 0;
        } else if (playWhoosh(0.45f)) {
            // whoosh.mp3 is ~730 ms; the recognizer drops audio until it has finished.
            listenIgnoreUntil = android.os.SystemClock.uptimeMillis() + 780;
        }
        ui.postDelayed(() -> {
            voicePending = false;
            if (conversation && !closing) startListening();
        }, 60);
    }

    private void startCircle() {
        if (!PlaybackService.ready()) {
            answer.setText("Enable DeepSeek Assist under Accessibility so I can capture the screen.");
            return;
        }
        moveTaskToBack(true);
        ui.postDelayed(() -> PlaybackService.capture(bitmap -> runOnUiThread(() -> {
            if (bitmap == null) {
                answer.setText("Couldn't capture the screen.");
                return;
            }
            CircleActivity.start(this, bitmap);
        })), 450);
    }

    private void playFlyoutChime() {
        playWhoosh(0.9f);
    }

    private boolean playWhoosh(float volume) {
        if (prefs.muted()) return false;
        long now = System.currentTimeMillis();
        if (now - lastWhoosh < 600) return false;
        lastWhoosh = now;
        try {
            if (whale != null) {
                whale.release();
                whale = null;
            }
            MediaPlayer player = new MediaPlayer();
            player.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build());
            AssetFileDescriptor afd = getResources().openRawResourceFd(R.raw.whoosh);
            player.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
            afd.close();
            player.setVolume(volume, volume);
            player.setOnCompletionListener(mp -> {
                mp.release();
                if (whale == mp) whale = null;
            });
            player.prepare();
            player.start();
            whale = player;
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void chime() {
        if (prefs.muted()) return;
        try {
            if (tone == null) tone = new ToneGenerator(AudioManager.STREAM_MUSIC, 75);
            tone.startTone(ToneGenerator.TONE_PROP_BEEP2, 160);
        } catch (Throwable ignored) {
        }
    }

    /** Reopen the mic once the answer has been spoken, for hands-free back-and-forth. */
    private void maybeResumeConversation() {
        if (!conversation || closing || busy || listening || voicePending || micStarting) return;
        if (Tools.musicStartedRecently()) {
            // The user asked for music; reopening the mic would pause it again.
            conversation = false;
            pausedMediaForVoice = false;
            return;
        }
        if (!expectsReply()) {
            // A finished request ("play X", "what's 9 plus 10"): no chime, no listening.
            // "Gladys" still works; the wake listener is separate.
            conversation = false;
            android.util.Log.i("Wake", "turn complete, not reopening the mic");
            return;
        }
        beginVoice();
    }

    /** True when the reply needs an answer: a question, or a pending choice/time. */
    private boolean expectsReply() {
        if (!pendingNames.isEmpty() || pendingReminder != null) return true;
        CharSequence shown = answer == null ? null : answer.getText();
        String t = shown == null ? "" : shown.toString().trim();
        int q = t.lastIndexOf('?');
        return q >= 0 && t.length() - q <= 80; // a question in the last sentence or so
    }

    /** The mic was tapped again while listening: end the recording now and use it. */
    private void finishListening() {
        ui.removeCallbacks(listenTimeout);
        if (cloud != null && cloud.isRunning()) {
            cloud.finish();
            status.setTextColor(brandText());
            status.setText("Got it…");
            status.setVisibility(View.VISIBLE);
            return;
        }
        if (vosk != null && vosk.isRunning()) {
            vosk.stop(); // still delivers what it recognised so far
            return;
        }
        stopListening();
    }

    /** Stops microphone capture the moment the user switches to typing. */
    private void stopListening() {
        listenGen++;
        conversation = false;
        voicePending = false;
        micStarting = false;
        ui.removeCallbacks(listenTimeout);
        if (vosk != null) vosk.stop();
        if (cloud != null) cloud.stop();
        if (speech != null) speech.stop();
        listening = false;
        status.setVisibility(View.GONE);
        updateMic();
    }

    private void startListening() {
        if (closing) return;
        stopBargeIn();
        requestVoiceFocus();
        mediaPauseAttempts = 0;
        pauseMediaForVoice();
        if (prefs.sttCloud() && !prefs.sttKey().isEmpty()) {
            final String base = prefs.sttBase();
            // Reuse a recent successful probe so a reply doesn't wait on a TCP handshake.
            if (base.equals(sttReachableBase)
                    && android.os.SystemClock.uptimeMillis() - sttReachableAt < 60000) {
                startCloud();
                return;
            }
            micStarting = true;
            updateMic();
            new Thread(() -> {
                boolean up = reachable(base);
                if (up) {
                    sttReachableBase = base;
                    sttReachableAt = android.os.SystemClock.uptimeMillis();
                }
                ui.post(() -> {
                    micStarting = false;
                    if (closing || !conversation) return;
                    if (up) {
                        startCloud();
                    } else if (LocalAsr.available(AssistActivity.this)) {
                        // No signal: same recorder, transcribed by the on-device model.
                        startCloud(true);
                    } else if (prefs.onDeviceStt() && VoskStt.available(AssistActivity.this)) {
                        status.setTextColor(brandText());
                        status.setText("Cloud speech unreachable — using offline");
                        status.setVisibility(View.VISIBLE);
                        startVosk();
                    } else {
                        startCloud();
                    }
                });
            }, "stt-reachability").start();
            return;
        }
        if (LocalAsr.available(this)) {
            // No cloud key configured: everything stays on the phone.
            startCloud(true);
            return;
        }
        if (VoskStt.available(this)) {
            startVosk();
            return;
        }
        startInlineListening();
    }

    private void startVosk() {
        if (closing) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            return;
        }
        ui.removeCallbacks(listenTimeout);
        stopBargeIn();
        micStarting = false;
        client.cancel();
        busy = false;
        tts.stop();
        speaking = false;
        answerBuf.setLength(0);
        speakBuf.setLength(0);
        chipsRow.removeAllViews();
        chipsWrap.setVisibility(View.GONE);
        if (answer.getText().length() == 0) answer.setText(greeting());
        answer.setTextColor(ink());
        status.setTextColor(brandText());
        status.setText(R.string.listening);
        status.setVisibility(View.VISIBLE);
        listening = true;
        updateMic();

        pendingPreRoll = null;
        final int voskGen = listenGen;
        vosk = new VoskStt();
        vosk.start(this, new VoskStt.Callback() {
            @Override
            public void onReady() {
            }

            @Override
            public void onPartial(String text) {
                if (closing) return;
                answer.setText(text);
            }

            @Override
            public void onFinal(String text) {
                if (closing || voskGen != listenGen) return; // listening was cancelled
                listening = false;
                updateMic();
                if (text == null || text.trim().isEmpty()) {
                    conversation = false;
                    status.setTextColor(errText());
                    status.setText("Didn't catch that — say \"Gladys\" or tap the mic.");
                    status.setVisibility(View.VISIBLE);
                    startBargeIn("");
                    return;
                }
                String clean = Numbers.normalize(text);
                String rest = wakeRemainder(clean);
                if (rest != null) {
                    if (rest.isEmpty()) {
                        listening = false;
                        conversation = true;
                        updateMic();
                        beginVoice();
                        return;
                    }
                    clean = rest;
                }
                answer.setText(clean);
                voiceInput = true;
                send(clean);
            }

            @Override
            public void onError(String message) {
                if (closing) return;
                listening = false;
                updateMic();
                status.setTextColor(errText());
                status.setText(message);
                status.setVisibility(View.VISIBLE);
            }
        }, listenIgnoreUntil, REPLY_ONSET_TIMEOUT_MS);
    }

    private boolean online() {
        try {
            android.net.ConnectivityManager cm =
                    (android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            android.net.NetworkCapabilities caps = cm.getNetworkCapabilities(cm.getActiveNetwork());
            return caps != null
                    && caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        } catch (Throwable t) {
            return true;
        }
    }

    private static boolean reachable(String base) {
        try {
            URL url = new URL(base);
            int port = url.getPort();
            if (port <= 0) port = "https".equals(url.getProtocol()) ? 443 : 80;
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(url.getHost(), port), 1200);
                return true;
            }
        } catch (Throwable t) {
            return false;
        }
    }

    private void startCloud() {
        startCloud(false);
    }

    private void startCloud(boolean onDevice) {
        if (closing) return;
        if (onDevice) LocalAsr.warmUp(this);
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            return;
        }
        ui.removeCallbacks(listenTimeout);
        stopBargeIn();
        micStarting = false;
        client.cancel();
        busy = false;
        tts.stop();
        speaking = false;
        // When replying to a question, give Whisper the question as context
        // ("Which Jackson?" makes a spoken name far easier to get right).
        String hint = lastAnswerWasQuestion && answer.getText() != null
                ? answer.getText().toString() : "";
        answerBuf.setLength(0);
        speakBuf.setLength(0);
        chipsRow.removeAllViews();
        chipsWrap.setVisibility(View.GONE);
        if (answer.getText().length() == 0) answer.setText(greeting());
        answer.setTextColor(ink());
        status.setTextColor(brandText());
        status.setText(R.string.listening);
        status.setVisibility(View.VISIBLE);
        listening = true;
        updateMic();

        cloud = new CloudStt();
        cloud.setHint(hint);
        if (pendingPreRoll != null) {
            cloud.setPreRoll(pendingPreRoll);
            pendingPreRoll = null;
        }
        if (onDevice) cloud.useOnDevice();
        final int cloudGen = listenGen;
        cloud.start(this, prefs, new CloudStt.Callback() {
            @Override
            public void onReady() {
            }

            @Override
            public void onPartial(String text) {
                if (!closing && listening) status.setText(text);
            }

            @Override
            public void onFinal(String text) {
                if (closing || cloudGen != listenGen) return; // listening was cancelled
                listening = false;
                updateMic();
                String clean = Numbers.normalize(text);
                String rest = wakeRemainder(clean);
                if (rest != null) {
                    if (rest.isEmpty()) {
                        conversation = true;
                        beginVoice();
                        return;
                    }
                    clean = rest;
                }
                if (clean.isEmpty()) {
                    conversation = false;
                    status.setTextColor(errText());
                    status.setText("Didn't catch that — say \"Gladys\" or tap the mic.");
                    status.setVisibility(View.VISIBLE);
                    startBargeIn("");
                    return;
                }
                answer.setText(clean);
                voiceInput = true;
                send(clean);
            }

            @Override
            public void onError(String message) {
                if (closing) return;
                listening = false;
                updateMic();
                sttReachableAt = 0;
                if (VoskStt.available(AssistActivity.this)) {
                    status.setTextColor(brandText());
                    status.setText("Cloud speech failed — using offline");
                    status.setVisibility(View.VISIBLE);
                    startVosk();
                    return;
                }
                status.setTextColor(errText());
                status.setText(message);
                status.setVisibility(View.VISIBLE);
            }
        }, listenIgnoreUntil, REPLY_ONSET_TIMEOUT_MS);
    }

    private void startVoiceScreen() {
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toString());
        i.putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to DeepSeek");
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3);
        try {
            startActivityForResult(i, REQ_VOICE);
        } catch (Exception e) {
            startInlineListening();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_UNLOCK) {
            String pending = pendingAfterUnlock;
            pendingAfterUnlock = null;
            if (resultCode == RESULT_OK && pending != null) {
                sendNow(pending);
            } else {
                answer.setText("Unlock to use messages, calls, or personal info.");
            }
            return;
        }
        if (requestCode != REQ_VOICE) return;
        if (resultCode == RESULT_OK && data != null) {
            ArrayList<String> results = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (results != null && !results.isEmpty() && !results.get(0).trim().isEmpty()) {
                String text = results.get(0).trim();
                String rest = wakeRemainder(text);
                if (rest != null) {
                    if (rest.isEmpty()) {
                        conversation = true;
                        beginVoice();
                        return;
                    }
                    text = rest;
                }
                answer.setText(text);
                voiceInput = true;
                send(text);
                return;
            }
        }
        status.setTextColor(errText());
        status.setText("Didn't catch that — tap the mic to try again.");
        status.setVisibility(View.VISIBLE);
    }

    private void startInlineListening() {
        if (closing) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            return;
        }
        client.cancel();
        busy = false;
        tts.stop();
        speaking = false;
        answerBuf.setLength(0);
        speakBuf.setLength(0);
        chipsRow.removeAllViews();
        chipsWrap.setVisibility(View.GONE);
        if (answer.getText().length() == 0) answer.setText(greeting());
        answer.setTextColor(ink());
        status.setTextColor(brandText());
        status.setText(R.string.listening);
        status.setVisibility(View.VISIBLE);

        listening = speech.start(this, this);
        ui.removeCallbacks(listenTimeout);
        if (listening) ui.postDelayed(listenTimeout, 15000);
        if (!listening) {
            status.setTextColor(errText());
            status.setText("Speech recognition isn't available on this device.");
        }
        updateMic();
    }

    private void send(String text) {
        if (text == null || text.trim().isEmpty()) return;
        android.util.Log.i("Call", "send text=" + text + " locked=" + isLocked());
        if (isLocked() && needsUnlock(text)) {
            android.util.Log.i("Call", "unlock gate");
            pendingAfterUnlock = text;
            promptUnlock();
            return;
        }
        sendNow(text);
    }

    private boolean isLocked() {
        try {
            KeyguardManager keyguard = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
            return keyguard != null && (keyguard.isDeviceLocked() || keyguard.isKeyguardLocked());
        } catch (Throwable t) {
            return false;
        }
    }

    private boolean needsUnlock(String text) {
        String t = text.toLowerCase();
        if (t.contains("where am i") || t.contains("my number") || t.contains("my email")
                || t.contains("my name") || t.contains("who am i") || t.contains("my contacts")
                || t.contains("my calendar") || t.contains("my messages") || t.contains("my location")) {
            return true;
        }
        return t.matches(".*\\b(text|message|messages|sms|rcs|whatsapp|reply|send|tell|call|"
                + "phone|dial|contact|contacts|location|address|calendar|reminder|reminders|"
                + "event|events|email|notification|notifications|unread|name)\\b.*");
    }

    private void promptUnlock() {
        try {
            KeyguardManager keyguard = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
            if (keyguard == null || !keyguard.isKeyguardLocked()) {
                String pending = pendingAfterUnlock;
                pendingAfterUnlock = null;
                if (pending != null) sendNow(pending);
                return;
            }
            Intent intent = null;
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                intent = keyguard.createConfirmDeviceCredentialIntent(
                        "Unlock to continue",
                        "Messages, calls, contacts, location, and calendar need your phone unlocked.");
            }
            if (intent == null) {
                String pending = pendingAfterUnlock;
                pendingAfterUnlock = null;
                if (pending != null) sendNow(pending);
                return;
            }
            answer.setText("Unlock your phone to use messages, calls, or personal info.");
            startActivityForResult(intent, REQ_UNLOCK);
        } catch (Throwable t) {
            String pending = pendingAfterUnlock;
            pendingAfterUnlock = null;
            if (pending != null) sendNow(pending);
        }
    }

    /** Set while re-running a song request right after unlocking, so it isn't gated again. */
    private boolean skipMusicUnlock;

    private void promptUnlockForMusic(String text, String app) {
        String line = "Unlock your phone first. " + app + " isn't running, and it can't open over the lock screen.";
        answer.setText(line);
        status.setVisibility(View.GONE);
        if (shouldSpeak()) {
            tts.stop();
            tts.speak(line);
            speaking = true;
            updateMic();
        }
        KeyguardManager keyguard = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
        if (keyguard == null || android.os.Build.VERSION.SDK_INT < 26) return;
        keyguard.requestDismissKeyguard(this, new KeyguardManager.KeyguardDismissCallback() {
            @Override
            public void onDismissSucceeded() {
                ui.post(() -> {
                    skipMusicUnlock = true;
                    try {
                        sendNow(text);
                    } finally {
                        skipMusicUnlock = false;
                    }
                });
            }

            @Override
            public void onDismissCancelled() {
                answer.setText("Still locked. Unlock your phone, then ask again.");
            }

            @Override
            public void onDismissError() {
                answer.setText("Unlock your phone, then ask again.");
            }
        });
    }

    private void sendNow(String text) {
        if (text == null || text.trim().isEmpty()) return;
        if (isDismissPhrase(text.trim())) {
            dismiss();
            return;
        }
        // From here until the mic reopens, "Gladys" can interrupt.
        ui.post(() -> startBargeIn(""));
        voiceTurn = voiceInput;
        lastAnswerWasQuestion = false;
        if (!voiceInput) conversation = false;
        if (pendingReminder != null) {
            TimeParser.Parsed parsed = TimeParser.parse(text);
            if (parsed != null) {
                String title = pendingReminder;
                pendingReminder = null;
                showTextResult(CalendarHelper.addReminder(this, title, parsed.epoch), text);
                return;
            }
            pendingReminder = null;
        }
        inputField.setText("");
        hideKeyboard();
        if (resolvePendingChoice(text.trim())) return;
        if (handleDirectCommand(text.trim())) return;
        if (prefs.apiKey().isEmpty()) {
            needKey();
            return;
        }
        lastUserText = text.trim();

        List<JSONObject> messages = Session.messages(this);
        try {
            messages.add(new JSONObject().put("role", "user").put("content", text.trim()));
        } catch (Exception ignored) {
        }
        Session.save(this);

        answerBuf.setLength(0);
        speakBuf.setLength(0);
        answer.setText("");
        chipsRow.removeAllViews();
        chipsWrap.setVisibility(View.GONE);
        status.setTextColor(brandText());
        status.setText(R.string.thinking);
        status.setVisibility(View.VISIBLE);

        busy = true;
        listening = false;
        updateMic();
        // Weather is fetched by the app itself and handed to the model, so the answer can't
        // stop at "Consulting the sensors." without ever looking.
        JSONObject weather = weatherArgs(text.trim());
        if (weather != null) {
            client.ask(messages, new DeepSeekClient.Prefetch("get_weather", weather), streamListener);
        } else {
            client.ask(messages, streamListener);
        }
    }

    /** Arguments for get_weather when the text is a weather question, else null. */
    static JSONObject weatherArgs(String text) {
        String t = text.toLowerCase(Locale.US);
        if (!t.matches(".*\\b(weather|forecast|temperature|degrees outside|how (hot|cold|warm|chilly)"
                + "|is it (hot|cold|warm|chilly|humid|windy|sunny|nice) (out|outside)"
                + "|(going to|gonna|supposed to|will it) (be )?(rain|snow|storm|hot|cold|warm|sunny)"
                + "|is it (going to |gonna )?(rain|snow|storm)|will it (rain|snow|storm)"
                + "|feel like outside|need an umbrella|need a jacket)\\b.*")) {
            return null;
        }
        JSONObject args = new JSONObject();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "(?i)\\b(?:in|for|at|near)\\s+([a-z][a-z .'-]{1,40}?)"
                        + "(?:\\s+(?:today|tonight|tomorrow|now|right now|this week|this weekend|later))?"
                        + "[?.!]*$").matcher(text.trim());
        if (m.find()) {
            String city = m.group(1).trim();
            // "weather for tomorrow", "for tomorrow supposed to feel like" are times, not places.
            boolean notAPlace = city.toLowerCase(Locale.US).matches(".*\\b(today|tonight|tomorrow|now|"
                    + "week|weekend|morning|afternoon|evening|night|later|day|days|hour|hours|"
                    + "monday|tuesday|wednesday|thursday|friday|saturday|sunday|"
                    + "supposed|going|gonna|feel|like|be|look|outside|here|there|it|me|my|us|"
                    + "the area|this area|town)\\b.*");
            if (!notAPlace) {
                try {
                    args.put("city", city);
                } catch (Exception ignored) {
                }
            }
        }
        return args;
    }

    /** Calls and dials are executed directly so they cannot be lost to model hesitation. */
    /** "What time is it?" -> the phone's clock, or null if it isn't a local-time question. */
    static String localTimeAnswer(String text) {
        String t = text.toLowerCase(Locale.US).replaceAll("[?.!,]", " ").replaceAll("\\s+", " ").trim();
        boolean asks = t.matches(".*\\b(what time is it|what'?s the (current )?time|what is the (current )?time"
                + "|tell me the time|got the time|the time right now|current time|time is it( now| right now)?"
                + "|what time it is)\\b.*") || t.matches("(the )?time( please| now)?");
        if (!asks) return null;
        // Other places or events ("in Tokyo", "my alarm", "does it open") need the model.
        if (t.matches(".*\\btime (is it )?(in|at|for|over in|back in) .*")
                || t.matches(".*\\b(alarm|timer|meeting|appointment|game|open|close|sunset|sunrise)\\b.*")) {
            return null;
        }
        return "It's " + new java.text.SimpleDateFormat("h:mm a", Locale.US).format(new java.util.Date()) + ".";
    }

    private boolean handleDirectCommand(String text) {
        String clock = localTimeAnswer(text);
        if (clock != null) {
            showTextResult(clock, text);
            return true;
        }
        if (handleDarkModeCommand(text)) return true;
        if (handleSmartHomeCommand(text)) return true;
        if (handleDeviceCommand(text)) return true;
        if (handleCancelCommand(text)) return true;
        if (handleAlarmCommand(text)) return true;
        if (handleTimerCommand(text)) return true;
        java.util.regex.Matcher reminder = java.util.regex.Pattern
                .compile("(?i)^(?:remind me to|remind me|set a reminder to|set a reminder|add a reminder to|add reminder to|add reminder)\\s+(.+)$")
                .matcher(text);
        if (reminder.matches()) {
            String rest = reminder.group(1).trim();
            TimeParser.Parsed parsed = TimeParser.parse(rest);
            if (parsed == null) {
                pendingReminder = rest;
                answer.setText("When should I remind you about " + rest + "?");
                return true;
            }
            String title = parsed.text == null || parsed.text.isEmpty() ? rest : parsed.text;
            showTextResult(CalendarHelper.addReminder(this, title, parsed.epoch), text);
            return true;
        }
        String lower = text.toLowerCase(Locale.US);
        boolean askAlarms = lower.matches(".*\\balarms?\\b.*")
                && !lower.matches(".*\\b(set|create|make|wake|cancel|delete|turn off|remove|add)\\b.*");
        boolean askTimers = (lower.matches(".*\\btimers?\\b.*")
                && !lower.matches(".*\\b(set|start|cancel|delete|stop|turn off|add|remove)\\b.*"))
                || lower.matches(".*\\b(how much time is left|how long is left|time left on)\\b.*");
        if (askAlarms || askTimers) {
            final String tool = askTimers && !askAlarms ? "list_timers" : "list_alarms";
            status.setTextColor(brandText());
            status.setText(tool.equals("list_timers") ? "Checking your timers…" : "Checking your alarms…");
            status.setVisibility(View.VISIBLE);
            new Thread(() -> {
                Tools.Result result = Tools.run(this, prefs, tool, new JSONObject());
                runOnUiThread(() -> showTextResult(result.content, text));
            }, "clock-read").start();
            return true;
        }
        if ((lower.contains("calendar") || lower.contains("reminder") || lower.contains("to-do")
                || lower.contains("todo") || lower.contains("to do"))
                && !lower.matches(".*(add|create|set|new|delete|remove).*")) {
            showTextResult(CalendarHelper.upcoming(this, 30), text);
            return true;
        }
        if (handleOpenAppCommand(text)) return true;
        if (handleTextCommand(text)) return true;
        if (handleMusicCommand(text)) return true;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?i)^(?:call|dial|phone)\\s+(.+)$").matcher(text);
        if (!m.matches()) return false;
        String rawTarget = m.group(1).trim();
        boolean speaker = rawTarget.matches("(?i).*\\b(speaker|speakerphone|loudspeaker)\\b.*");
        String target = rawTarget.replaceAll("(?i)\\s+(?:on|using|with|via)\\s+.*$", "").trim();
        if (speaker) {
            target = rawTarget.replaceAll("(?i)\\s+(?:on\\s+)?(?:speaker\\s*phone|speakerphone|speaker|loudspeaker).*$", "").trim();
        }
        if (target.isEmpty()) return false;
        android.util.Log.i("Call", "direct target=" + target + " speaker=" + speaker);
        pendingSpeaker = speaker;
        client.cancel();
        busy = false;
        listening = false;
        updateMic();
        status.setVisibility(View.GONE);
        try {
            Tools.Result res = Tools.run(this, prefs, "call",
                    new JSONObject().put("target", target).put("speaker", speaker));
            if (res.choices != null && res.choices.size() > 1) {
                pendingNames.clear();
                pendingNumbers.clear();
                pendingNames.addAll(res.choices);
                pendingNumbers.addAll(res.choiceNumbers);
                showChoices(res.choices, res.choiceNumbers);
            }
            answer.setText(res.content);
            if (res.chip != null && res.intent != null) addChip(res.chip, res.intent);
            List<JSONObject> messages = Session.messages(this);
            messages.add(new JSONObject().put("role", "user").put("content", text));
            messages.add(new JSONObject().put("role", "assistant").put("content", res.content));
            Session.save(this);
            if (shouldSpeak()) {
                tts.stop();
                tts.speak(res.content);
                speaking = true;
                updateMic();
            }
        } catch (Exception e) {
            answer.setText("Couldn't place the call: " + e.getMessage());
        }
        return true;
    }

    private boolean handleDarkModeCommand(String text) {
        String t = text.toLowerCase(Locale.US).trim();
        boolean mentions = t.contains("dark mode") || t.contains("dark theme")
                || t.contains("light mode") || t.contains("night mode");
        if (!mentions) return false;
        boolean on;
        if (t.contains("light mode") || t.matches(".*\\b(off|disable|turn off)\\b.*")) {
            on = false;
        } else if (t.matches(".*\\b(on|enable|turn on)\\b.*")) {
            on = true;
        } else {
            return false;
        }
        if (!ShizukuShell.ready()) {
            answer.setText("Shizuku isn't running, so I can't change system dark mode.");
            return true;
        }
        if (!ShizukuShell.granted()) {
            ShizukuShell.request(77);
            answer.setText("Approve Shizuku access for DeepSeek Assist, then say the command again.");
            return true;
        }
        String output = ShizukuShell.run("cmd uimode night " + (on ? "yes" : "no"));
        showTextResult((on ? "Dark mode on." : "Dark mode off.")
                + (output.isEmpty() || output.startsWith("Shizuku") ? " " + output : ""), text);
        return true;
    }

    /** "Turn off bedroom lights", "kitchen plug on", "dim the lamps to 30%"... straight to Google Home. */
    private boolean handleSmartHomeCommand(String text) {
        JSONObject args = smartHomeArgs(text, prefs.homeDevices());
        if (args == null) return false;
        status.setTextColor(brandText());
        status.setText("Talking to Google Home…");
        status.setVisibility(View.VISIBLE);
        new Thread(() -> {
            Tools.Result result = Tools.run(this, prefs, "smart_home", args);
            runOnUiThread(() -> showTextResult(result.content, text));
        }, "smart-home").start();
        return true;
    }

    private static final String HOME_NOUN = "\\b(lights?|lamps?|bulbs?|lighting|leds?|light ?strips?|led strips?|sconces?"
            + "|chandeliers?|plugs?|outlets?|sockets?|switch(es)?|fans?|heaters?|space heater|a/?c|air ?con\\w*"
            + "|air purifiers?|purifiers?|humidifiers?|dehumidifiers?|christmas tree|tree lights|kettle|coffee maker"
            + "|diffuser|fireplace|porch|patio|tvs?|television|telly|tv box|streaming box|streamer|chromecast"
            + "|shield|roku|fire ?stick|apple tv|google tv|android tv|xbox|playstation|ps[45]|nintendo|consoles?"
            + "|game console|soundbar|projector|receiver)\\b";
    private static final String PHONE_THING = ".*\\b(screen|display|phone|flash ?light|torch|wi-?fi|wi fi|bluetooth"
            + "|hotspot|hot spot|mobile data|data|airplane|aeroplane|flight mode|location|gps|nfc|dnd|do not disturb"
            + "|volume|ringer|ring|sound|music|song|songs|audio|podcast|alarms?|timers?|brightness|dark mode|light mode"
            + "|night light|night mode|eye comfort|blue light|mode|notifications?|vibrat\\w*|silent|mic|microphone"
            + "|keyboard|rotation|auto ?rotate|battery|power sav\\w*|assistant|gladys|glados|yourself|you|it|that"
            + "|this|them|everything|camera|reminders?|calendar|call|voicemail|caption\\w*|subtitles?|app)\\b.*";

    /**
     * Parses a smart-home request into smart_home tool args, or null. Only fires for things that
     * are clearly home devices (a light/plug/fan word, or a device/room name Google Home showed
     * before), never for phone settings like the flashlight, screen or Wi-Fi.
     */
    static JSONObject smartHomeArgs(String text, String knownDevices) {
        if (text == null) return null;
        String t = text.toLowerCase(Locale.US).replaceAll("[.!?,]", " ").replaceAll("\\s+", " ").trim();
        t = t.replaceAll("^(hey |ok |okay )?(gladys|glados|gladis)\\s+", "")
                .replaceAll("^(please |can you |could you |would you |will you |go ahead and |i want you to "
                        + "|i need you to |i'd like you to |just |quickly )+", "")
                .replaceAll("( please| for me| now| right now| thanks| thank you| real quick)+$", "").trim();
        if (t.matches("^(?:connect|reconnect|re-connect|link|relink|set up|setup) (?:to )?(?:my )?(?:google home|"
                + "smart home|home devices)(?: devices| access| again)*$")
                || t.matches("^(?:share|add) (?:more )?devices (?:with|to) (?:you|google home)$")) {
            try {
                return new JSONObject().put("device", "").put("action", "connect");
            } catch (Exception e) {
                return null;
            }
        }
        String action = null;
        String target = null;
        int value = -1;
        String det = "(?:the |my |all (?:of )?(?:the |my )?|both (?:of )?(?:the )?)?";
        String verb = "(?:turn|switch|power|shut|flip|put)";
        java.util.regex.Matcher m;
        if ((m = java.util.regex.Pattern.compile("^" + verb + " (on|off) " + det + "(.+)$").matcher(t)).matches()) {
            action = m.group(1);
            target = m.group(2);
        } else if ((m = java.util.regex.Pattern.compile("^" + verb + " " + det + "(.+?) (on|off)$").matcher(t)).matches()) {
            target = m.group(1);
            action = m.group(2);
        } else if ((m = java.util.regex.Pattern.compile("^(?:lights?|lamps?) (on|off) in " + det + "(.+)$").matcher(t)).matches()) {
            action = m.group(1);
            target = m.group(2) + " lights";
        } else if ((m = java.util.regex.Pattern.compile("^(?:kill|cut) " + det + "(.+)$").matcher(t)).matches()) {
            action = "off";
            target = m.group(1);
        } else if ((m = java.util.regex.Pattern.compile("^(?:dim|brighten|set|turn up|turn down|put) " + det
                + "(.+?) (?:to|at) (\\d{1,3})(?: ?%| percent)?(?: brightness)?$").matcher(t)).matches()) {
            action = "brightness";
            target = m.group(1).replaceAll(" brightness$", "");
            value = Integer.parseInt(m.group(2));
        } else if ((m = java.util.regex.Pattern.compile("^dim " + det + "(.+)$").matcher(t)).matches()) {
            action = "brightness";
            target = m.group(1);
            value = 30;
        } else if ((m = java.util.regex.Pattern.compile("^(?:is|are) " + det + "(.+?) (?:still )?(on|off)$").matcher(t)).matches()) {
            action = "status";
            target = m.group(1);
        } else if ((m = java.util.regex.Pattern.compile("^(?:what|which) (lights?|lamps?|devices?|plugs?)(?: are| is)? "
                + "(?:still )?(?:on|turned on|left on)(?: in " + det + "(.+?))?$").matcher(t)).matches()) {
            action = "status";
            target = (m.group(2) == null ? "" : m.group(2) + " ") + (m.group(1).startsWith("device") ? "" : m.group(1));
            target = target.trim();
        } else if ((m = java.util.regex.Pattern.compile("^" + det + "(.+?) (on|off)$").matcher(t)).matches()) {
            target = m.group(1);
            action = m.group(2);
        }
        if (action == null || target == null) return null;
        target = target.replaceAll("^(the|my) ", "").trim();
        // "lights in the bedroom" -> "bedroom lights"
        java.util.regex.Matcher in = java.util.regex.Pattern
                .compile("^(.+?) (?:in|on|at|by) (?:the |my )?(.+)$").matcher(target);
        if (in.matches() && in.group(1).matches(".*" + HOME_NOUN + ".*")) {
            target = in.group(2) + " " + in.group(1);
        }
        if (target.matches(PHONE_THING)) return null;
        boolean homeWord = target.matches(".*" + HOME_NOUN + ".*")
                || ("status".equals(action) && target.isEmpty());
        if (!homeWord && !knowsDevice(target, knownDevices)) return null;
        try {
            JSONObject args = new JSONObject().put("device", target).put("action", action);
            if (value >= 0) args.put("value", value);
            return args;
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean knowsDevice(String target, String knownDevices) {
        if (knownDevices == null || knownDevices.trim().isEmpty() || target.isEmpty()) return false;
        List<HomeMatch.Device> devices = new java.util.ArrayList<>();
        for (String line : knownDevices.split("\n")) {
            String[] p = line.split("\\|", -1);
            if (!p[0].trim().isEmpty()) devices.add(new HomeMatch.Device(p[0], p.length > 1 ? p[1] : "", ""));
        }
        return !HomeMatch.pick(target, devices).devices.isEmpty();
    }

    private boolean handleDeviceCommand(String text) {
        String t = text.toLowerCase(Locale.US).trim();
        String action = null;
        int value = -1;
        JSONObject extra = null;
        if (isScreenOffRequest(t)) {
            action = "screen_off";
            conversation = false; // don't reopen the mic as the display goes off
        } else if (t.matches(".*\\bflashlight\\b.*")) {
            boolean on = !t.matches(".*\\b(off|disable|turn off)\\b.*");
            action = on ? "flashlight_on" : "flashlight_off";
        } else if (t.matches(".*\\b(do not disturb|dnd)\\b.*")) {
            boolean on = !t.matches(".*\\b(off|disable|turn off)\\b.*");
            action = on ? "dnd_on" : "dnd_off";
        } else if (ringerAction(t) != null) {
            action = ringerAction(t);
        } else if (t.matches(".*\\b(volume|mute|unmute|louder|quieter|softer|sound|ringer|ring)\\b.*")) {
            JSONObject vol = volumeArgs(t);
            if (vol != null) {
                action = vol.optString("action");
                value = vol.optInt("value", -1);
                extra = vol;
            }
        } else if (t.matches(".*\\b(turn|shut|switch|power|black|blank|darken|kill|cut)\\s+off\\s+(the\\s+)?(screen|display)\\b.*")
                || t.matches(".*\\b(turn|shut|switch|power|black|blank|darken|kill|cut)\\b.*\\b(screen|display)\\b.*\\b(off|out|down|black|dark)\\b.*")
                || t.matches(".*\\b(screen|display)\\b\\s*(off|out|black|down)\\b.*")
                || t.matches(".*\\block\\b.*\\b(screen|display|phone|device)\\b.*")
                || t.matches(".*\\b(screen|display)\\b.*\\b(sleep|asleep)\\b.*")
                || t.matches(".*\\b(go to sleep|blank the screen)\\b.*")) {
            action = "screen_off";
        } else if (t.matches(".*\\b(brightness|brighter|dimmer|dim|darker)\\b.*")
                || (t.contains("screen") && t.matches(".*\\b(dim|brighter|bright|darker)\\b.*"))) {
            JSONObject brightness = brightnessArgs(t);
            if (brightness != null) {
                action = brightness.optString("action");
                value = brightness.optInt("value", -1);
                extra = brightness;
            }
        }
        if (action == null) return false;
        if (action.startsWith("brightness")) showBrightnessRow();
        if ((action.startsWith("volume") || action.endsWith("mute"))
                && (extra == null || "media".equals(extra.optString("stream", "media")))) {
            showVolumeRow();
        }
        final String deviceAction = action;
        final int deviceValue = value;
        final JSONObject deviceExtra = extra;
        new Thread(() -> {
            try {
                JSONObject args = new JSONObject().put("action", deviceAction).put("explicit", true);
                if (deviceValue >= 0) args.put("value", deviceValue);
                if (deviceExtra != null) {
                    if (deviceExtra.has("by")) args.put("by", deviceExtra.getDouble("by"));
                    if (deviceExtra.has("factor")) args.put("factor", deviceExtra.getDouble("factor"));
                    if (deviceExtra.has("stream")) args.put("stream", deviceExtra.getString("stream"));
                }
                Tools.Result result = Tools.run(AssistActivity.this, prefs, "device_control", args);
                runOnUiThread(() -> {
                    showTextResult(result.content, text);
                    if (deviceAction.startsWith("volume")) syncVolume();
                    else if (deviceAction.startsWith("brightness")) syncBrightness();
                });
            } catch (Exception e) {
                runOnUiThread(() -> answer.setText("Couldn't change that setting: " + e.getMessage()));
            }
        }, "device-control").start();
        return true;
    }

    /** "Turn off the screen", "lock my phone", "put it to sleep", "kill the display"... */
    static boolean isScreenOffRequest(String t) {
        t = t.replaceAll("[.!?,]", " ").replaceAll("\\s+", " ").trim();
        if (t.matches(".*\\b(screen ?time|screenshot|screen ?shot|screen record|recording|timeout|time out|rotation|reader|saver|brightness|dim|dimmer)\\b.*")) {
            return false;
        }
        String thing = "(?:the |my |this )?(?:phone |phone's )?(?:screen|display)";
        return t.matches(".*\\b(?:turn|switch|shut|power|flip|click) (?:off|down) " + thing + "\\b.*")
                || t.matches(".*\\b(?:turn|switch|shut|power) " + thing + " (?:off|down)\\b.*")
                || t.matches(".*\\b(?:screen|display) off\\b.*")
                || t.matches(".*\\b(?:kill|blank|black out|close|sleep|darken) " + thing + "\\b.*")
                || t.matches(".*\\block (?:the |my |this )?(?:phone|screen|device)\\b.*")
                || t.matches(".*\\b(?:put|send) (?:the |my |this )?(?:phone|screen|display|device|it) to sleep\\b.*")
                || t.matches("(?:go to sleep|sleep mode|go dark|lights out|lock it)(?: please| now)?");
    }

    /** "Put my phone on vibrate", "turn on the ringer", "silent mode" -> ringer action, else null. */
    static String ringerAction(String t) {
        t = t.replaceAll("[.!?,]", "").trim();
        if (t.matches(".*\\b(volume|louder|quieter|softer|up|down|raise|lower|increase|decrease|percent|half|max|maximum)\\b.*")
                || t.matches(".*\\d.*")) {
            return null; // "turn the ringer up" is a ring-volume change
        }
        String phone = "(?:it|my phone|the phone|phone)";
        if (t.matches(".*\\b(?:(?:off|out of) (?:vibrate|silent)|(?:turn|switch) off (?:the )?(?:vibrate|vibration|silent)(?: mode)?"
                + "|unsilence|un-silence|take " + phone + " off (?:vibrate|silent)|stop vibrating)\\b.*")) {
            return "ringer_normal";
        }
        if (t.matches(".*\\b(?:(?:on|to|in) vibrate|vibrate mode|vibrate only|vibration mode|(?:turn|switch) on vibrat(?:e|ion))\\b.*")
                || t.matches("(?:set |put )?(?:" + phone + " )?(?:on |to )?vibrate(?: mode)?(?: please)?")) {
            return "ringer_vibrate";
        }
        if (t.matches(".*\\b(?:(?:on|to|in) silent|silent mode|(?:silence|mute) " + phone + "|make " + phone + " silent)\\b.*")
                || t.matches("(?:go |set |put )?(?:" + phone + " )?(?:on |to )?silent(?: mode)?(?: please)?")) {
            return "ringer_silent";
        }
        if (t.matches(".*\\b(?:(?:turn|switch) off (?:the |my )?ringer|ringer off|(?:turn|switch) (?:the |my )?ringer off)\\b.*")) {
            return "ringer_vibrate";
        }
        if (t.matches(".*\\b(?:(?:turn|switch|put) on (?:the |my )?ringer|(?:turn|switch|put) (?:the |my )?ringer (?:back )?on"
                + "|ringer on|ringer back on|ring mode|normal mode|sound mode|(?:turn|switch) on (?:the |my )?(?:sound|ringtone))\\b.*")) {
            return "ringer_normal";
        }
        return null;
    }

    /** Volume request -> device_control args (stream, absolute level, factor or step). */
    static JSONObject volumeArgs(String t) {
        try {
            JSONObject a = new JSONObject();
            String stream = t.matches(".*\\b(ring|ringer|ringtone)\\b.*") ? "ring"
                    : t.matches(".*\\bnotifications?\\b.*") ? "notification"
                    : t.matches(".*\\balarms?\\b.*") ? "alarm"
                    : t.matches(".*\\b(call|in-call|phone call)\\s+volume\\b.*") ? "call" : "media";
            a.put("stream", stream);
            if (t.matches(".*\\bunmute\\b.*")) return a.put("action", "unmute");
            if (t.matches(".*\\bmute\\b.*")) return a.put("action", "mute");
            boolean down = t.matches(".*\\b(down|lower|decrease|reduce|quieter|softer|less|turn it down)\\b.*");
            boolean up = t.matches(".*\\b(up|raise|increase|louder|more|boost)\\b.*") && !down;
            if (t.matches(".*\\b(min|minimum|lowest|quietest|zero|all the way down|bottom)\\b.*")) {
                return a.put("action", "volume").put("value", 0);
            }
            if (t.matches(".*\\b(max|maximum|all the way up|full|loudest|highest|top)\\b.*")) {
                return a.put("action", "volume").put("value", 100);
            }
            java.util.regex.Matcher by = java.util.regex.Pattern
                    .compile("\\b(?:by|up|down|lower|raise|decrease|increase|reduce)\\s+(?:by\\s+)?(\\d{1,3})\\b")
                    .matcher(t);
            java.util.regex.Matcher to = java.util.regex.Pattern.compile("(\\d{1,3})").matcher(t);
            Double factor = null;
            if (t.matches(".*\\b(half|halfway|in half)\\b.*")) factor = 0.5;
            else if (t.matches(".*\\b(a third|one third)\\b.*")) factor = down ? 2 / 3.0 : 4 / 3.0;
            else if (t.matches(".*\\b(a quarter|one quarter|a fourth)\\b.*")) factor = down ? 0.75 : 1.25;
            else if (t.matches(".*\\b(double|twice)\\b.*")) factor = 2.0;
            if (factor != null) {
                boolean goingUp = factor > 1 || (up && !down);
                if (goingUp && factor < 1) factor = 1 + factor;
                return a.put("action", goingUp ? "volume_up" : "volume_down").put("factor", factor);
            }
            if ((up || down) && by.find()) {
                return a.put("action", up ? "volume_up" : "volume_down").put("by", Integer.parseInt(by.group(1)));
            }
            if (to.find()) {
                return a.put("action", "volume").put("value", Math.min(100, Integer.parseInt(to.group(1))));
            }
            if (up || down) {
                double step = t.matches(".*\\b(a little|a bit|slightly|a touch|a tad)\\b.*") ? 6
                        : t.matches(".*\\b(a lot|way|much|significantly|a bunch)\\b.*") ? 25 : 12;
                return a.put("action", up ? "volume_up" : "volume_down").put("by", step);
            }
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Brightness request -> device_control args. Understands absolute levels ("to 40%", "max"),
     * fractions ("down by half", "up by a third", "double it") and steps ("down 20", "a little").
     */
    static JSONObject brightnessArgs(String t) {
        try {
            JSONObject a = new JSONObject();
            boolean down = t.matches(".*\\b(down|lower|decrease|reduce|dim|dimmer|darker|less)\\b.*");
            boolean up = t.matches(".*\\b(up|raise|increase|brighter|more|boost)\\b.*") && !down;
            if (t.matches(".*\\b(min|minimum|lowest|dimmest|darkest|zero|all the way down|bottom)\\b.*")) {
                return a.put("action", "brightness").put("value", 0);
            }
            if (t.matches(".*\\b(max|maximum|all the way up|full|brightest|highest|top)\\b.*")) {
                return a.put("action", "brightness").put("value", 100);
            }
            java.util.regex.Matcher by = java.util.regex.Pattern
                    .compile("\\b(?:by|up|down|lower|raise|decrease|increase|reduce)\\s+(?:by\\s+)?(\\d{1,3})\\b")
                    .matcher(t);
            java.util.regex.Matcher to = java.util.regex.Pattern.compile("(\\d{1,3})").matcher(t);
            Double factor = null;
            if (t.matches(".*\\b(half|halfway|in half|50 ?%? less)\\b.*")) factor = 0.5;
            else if (t.matches(".*\\b(a third|one third)\\b.*")) factor = down ? 2 / 3.0 : 4 / 3.0;
            else if (t.matches(".*\\b(a quarter|one quarter|a fourth)\\b.*")) factor = down ? 0.75 : 1.25;
            else if (t.matches(".*\\b(double|twice)\\b.*")) factor = 2.0;
            if (factor != null) {
                boolean goingUp = factor > 1 || (up && !down);
                if (goingUp && factor < 1) factor = 1 + factor; // "up by half" -> x1.5
                return a.put("action", goingUp ? "brightness_up" : "brightness_down").put("factor", factor);
            }
            if ((up || down) && by.find()) {
                return a.put("action", up ? "brightness_up" : "brightness_down")
                        .put("by", Integer.parseInt(by.group(1)));
            }
            if (to.find()) {
                int v = Integer.parseInt(to.group(1));
                return a.put("action", "brightness").put("value", v <= 1 ? 0 : Math.min(100, v));
            }
            if (up || down) {
                double step = t.matches(".*\\b(a little|a bit|slightly|a touch|a tad)\\b.*") ? 8
                        : t.matches(".*\\b(a lot|way|much|significantly|a bunch)\\b.*") ? 30 : 15;
                return a.put("action", up ? "brightness_up" : "brightness_down").put("by", step);
            }
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    /** "Cancel my 7:30 alarm", "turn off my alarm", "delete all alarms", "stop the timer"... */
    private boolean handleCancelCommand(String text) {
        String t = text.toLowerCase(Locale.US).replaceAll("[.!?,]", " ").replaceAll("\\s+", " ").trim();
        if (!t.matches(".*\\b(cancel|delete|remove|turn off|switch off|shut off|dismiss|stop|disable|"
                + "get rid of|clear|kill|end|scrap)\\b.*")) {
            return false;
        }
        boolean timer = t.matches(".*\\btimers?\\b.*");
        boolean alarm = t.matches(".*\\balarms?\\b.*");
        if (!timer && !alarm) return false;
        JSONObject args = new JSONObject();
        String tool;
        try {
            if (timer && !alarm) {
                tool = "cancel_timer";
            } else {
                tool = "cancel_alarm";
                if (t.matches(".*\\b(all|every|each)\\b.*")) {
                    args.put("which", "all");
                } else {
                    int[] time = t.matches(".*\\d.*") ? parseAlarmTime(t) : null;
                    if (time != null) {
                        args.put("which", "time").put("hour", time[0]).put("minute", time[1]);
                        // No am/pm said: match the alarm at that time whichever half of the day it's in.
                        boolean explicit = t.matches(".*\\d\\s*(am|pm|a m|p m)\\b.*")
                                || t.matches(".*\\b(morning|afternoon|evening|night|tonight|noon|midnight)\\b.*");
                        if (!explicit) args.put("either", true);
                    } else {
                        args.put("which", "next");
                    }
                }
            }
        } catch (Exception e) {
            return false;
        }
        status.setTextColor(brandText());
        status.setText(tool.equals("cancel_timer") ? "Cancelling your timer…" : "Cancelling your alarm…");
        status.setVisibility(View.VISIBLE);
        final String call = tool;
        new Thread(() -> {
            Tools.Result result = Tools.run(this, prefs, call, args);
            runOnUiThread(() -> showTextResult(result.content, text));
        }, "cancel").start();
        return true;
    }

    /** Timers go straight to the clock app so they never depend on model tool use. */
    private boolean handleAlarmCommand(String text) {
        String t = text.toLowerCase(java.util.Locale.US).trim();
        if (!t.matches(".*\\b(alarm|wake me|wake up)\\b.*")) return false;
        if (t.matches(".*\\b(cancel|delete|remove|turn off|stop|dismiss)\\b.*")) return false;
        if (t.matches(".*\\b(what|which|when|next|show|list|do i have)\\b.*")
                && !t.matches(".*\\b(set|create|make|add|schedule)\\b.*")) {
            return false;
        }
        int[] time = parseAlarmTime(t);
        if (time == null) {
            showTextResult("What time should I set the alarm for?", text);
            return true;
        }
        final int hour = time[0];
        final int minute = time[1];
        new Thread(() -> {
            String result = Tools.setAlarmAt(this, hour, minute, "");
            runOnUiThread(() -> showTextResult(result, text));
        }, "alarm").start();
        return true;
    }

    private int[] parseAlarmTime(String text) {
        Matcher relative = Pattern.compile("in\\s+(\\d{1,3})\\s*(hour|hr|minute|min)s?").matcher(text);
        if (relative.find()) {
            int amount = Integer.parseInt(relative.group(1));
            Calendar calendar = Calendar.getInstance();
            if (relative.group(2).startsWith("h")) {
                calendar.add(Calendar.HOUR_OF_DAY, amount);
            } else {
                calendar.add(Calendar.MINUTE, amount);
            }
            return new int[]{calendar.get(Calendar.HOUR_OF_DAY), calendar.get(Calendar.MINUTE)};
        }
        Matcher matcher = Pattern.compile("\\b(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm|a\\.m\\.|p\\.m\\.)?\\b").matcher(text);
        int hour = -1;
        int minute = 0;
        String meridiem = null;
        while (matcher.find()) {
            int candidate = Integer.parseInt(matcher.group(1));
            int minutes = matcher.group(2) == null ? 0 : Integer.parseInt(matcher.group(2));
            if (candidate > 23 || minutes > 59) continue;
            hour = candidate;
            minute = minutes;
            meridiem = matcher.group(3);
            break;
        }
        if (hour < 0) return null;
        if (meridiem != null) {
            boolean pm = meridiem.startsWith("p");
            if (pm && hour < 12) hour += 12;
            if (!pm && hour == 12) hour = 0;
            return new int[]{hour, minute};
        }
        boolean morning = text.contains("morning") || text.contains("wake");
        boolean evening = text.contains("evening") || text.contains("afternoon") || text.contains("night");
        if (hour <= 12) {
            if (morning && !evening) return new int[]{hour % 12, minute};
            if (evening && !morning) return new int[]{(hour % 12) + 12, minute};
            Calendar now = Calendar.getInstance();
            int nowMinutes = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE);
            int am = (hour % 12) * 60 + minute;
            int pm = (hour % 12 + 12) * 60 + minute;
            int untilAm = (am - nowMinutes + 1440) % 1440;
            int untilPm = (pm - nowMinutes + 1440) % 1440;
            if (untilAm == 0) untilAm = 1440;
            if (untilPm == 0) untilPm = 1440;
            int chosen = untilAm <= untilPm ? am : pm;
            return new int[]{chosen / 60, chosen % 60};
        }
        return new int[]{hour, minute};
    }

    private boolean handleTimerCommand(String text) {
        String t = text.trim();
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?i)^(?:(?:set|start)\\s+(?:a\\s+)?timer\\s+for|timer\\s+for)\\s+(\\d+)\\s*(seconds?|secs?|minutes?|mins?|hours?|hrs?)\\b(.*)$")
                .matcher(t);
        if (!m.matches()) {
            m = java.util.regex.Pattern.compile("(?i)^(\\d+)\\s*(second|minute|hour)s?\\s+timer$").matcher(t);
        }
        if (!m.matches()) return false;
        try {
            int amount = Integer.parseInt(m.group(1));
            String unit = m.group(2).toLowerCase(Locale.US);
            int seconds = unit.startsWith("h") ? amount * 3600
                    : unit.startsWith("m") ? amount * 60 : amount;
            Tools.Result result = Tools.run(this, prefs, "set_timer",
                    new JSONObject().put("seconds", seconds));
            showTextResult(result.content, text);
        } catch (Exception e) {
            answer.setText("Couldn't set the timer: " + e.getMessage());
        }
        return true;
    }

    private boolean handleOpenAppCommand(String text) {
        String t = text.trim().replaceAll("[.?!]+$", "");
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?i)^(?:open|launch|start|run)\\s+(.+?)(?:\\s+(?:app|please))?$")
                .matcher(t);
        if (!m.matches()) return false;
        String query = m.group(1).trim();
        String want = appKey(query);
        if (want.isEmpty()) return false;
        PackageManager pm = getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        java.util.List<ResolveInfo> apps = pm.queryIntentActivities(main, 0);
        String bestPackage = null;
        String bestActivity = null;
        String bestLabel = null;
        int bestScore = 0;
        for (ResolveInfo info : apps) {
            if (info.activityInfo == null) continue;
            String label = info.loadLabel(pm).toString();
            String key = appKey(label);
            int score = 0;
            if (key.equals(want)) score = 100;
            else if (key.startsWith(want)) score = 90;
            else if (key.contains(want)) score = 80;
            else if (appTokens(label, query)) score = 70;
            if (score > bestScore) {
                bestScore = score;
                bestPackage = info.activityInfo.packageName;
                bestActivity = info.activityInfo.name;
                bestLabel = label;
            }
        }
        if (bestScore < 70) {
            showTextResult("I couldn't find an app called " + query + ".", text);
            return true;
        }
        try {
            StatusToast.done(this, "Opening " + bestLabel);
            startActivity(new Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                    .setComponent(new android.content.ComponentName(bestPackage, bestActivity))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            showTextResult("Opening " + bestLabel + ".", text);
        } catch (Throwable e) {
            showTextResult("Couldn't open " + bestLabel + ": " + e.getMessage(), text);
        }
        return true;
    }

    private static String appKey(String value) {
        return value == null ? "" : value.toLowerCase(Locale.US).replaceAll("[^a-z0-9]", "");
    }

    private static boolean appTokens(String label, String query) {
        String key = appKey(label);
        for (String token : query.toLowerCase(Locale.US).split("\\s+")) {
            String part = appKey(token);
            if (!part.isEmpty() && !key.contains(part)) return false;
        }
        return true;
    }

    /** Texts are resolved and sent directly, like calls. */
    private boolean handleTextCommand(String text) {
        java.util.regex.Matcher send = java.util.regex.Pattern
                .compile("(?i)^(?:text|message|sms)\\s+(.+)$").matcher(text);
        if (send.matches()) {
            String rest = send.group(1).trim();
            java.util.regex.Matcher number = java.util.regex.Pattern
                    .compile("^(\\+?[0-9][0-9\\-\\s().]{5,})\\s+(.+)$").matcher(rest);
            if (number.matches()) {
                return sendTextResult(number.group(1).trim(), number.group(1).trim(),
                        stripQuotes(number.group(2).trim()), text);
            }
            String[] words = rest.split("\\s+");
            for (int i = words.length - 1; i >= 1; i--) {
                StringBuilder name = new StringBuilder();
                for (int j = 0; j < i; j++) {
                    if (j > 0) name.append(' ');
                    name.append(words[j]);
                }
                Tools.Match match = Tools.bestContact(this, name.toString());
                if (match != null && match.score >= 85 && match.tiedNames.size() == 1) {
                    StringBuilder body = new StringBuilder();
                    for (int j = i; j < words.length; j++) {
                        if (j > i) body.append(' ');
                        body.append(words[j]);
                    }
                    return sendTextResult(match.number, match.name, stripQuotes(body.toString()), text);
                }
            }
            Tools.Match whole = Tools.bestContact(this, rest);
            if (whole != null && whole.score >= 85) {
                if (whole.tiedNames.size() > 1) {
                    answer.setText("I found " + android.text.TextUtils.join(", ", whole.tiedNames)
                            + " - which one?");
                } else {
                    answer.setText("What should I say to " + whole.name + "?");
                }
            } else {
                answer.setText("Who should I text, and what should it say?");
            }
            return true;
        }
        java.util.regex.Matcher reply = java.util.regex.Pattern
                .compile("(?i)^(?:reply|respond(?:\\s+with)?|tell\\s+(?:them|him|her))\\s+(.+)$")
                .matcher(text);
        if (reply.matches()) {
            String body = stripQuotes(reply.group(1).trim());
            if (body.isEmpty()) {
                answer.setText("What should I reply?");
                return true;
            }
            String direct = MessageListener.replyToLast(this, body);
            if (direct != null) {
                showTextResult(direct, text);
                return true;
            }
            String to = prefs.lastSmsFrom();
            String name = prefs.lastSmsFromName();
            if (to == null || to.isEmpty()) {
                answer.setText("No recent text to reply to.");
                return true;
            }
            return sendTextResult(to, name == null || name.isEmpty() ? to : name, body, text);
        }
        return false;
    }

    private boolean sendTextResult(String number, String display, String body, String original) {
        if (body == null || body.trim().isEmpty()) {
            answer.setText("What should I say to " + display + "?");
            return true;
        }
        String result = Sms.sendTo(this, number, display, body);
        showTextResult(result, original);
        return true;
    }

    private void showTextResult(String result, String original) {
        answer.setText(result);
        lastAnswerWasQuestion = result != null && result.trim().endsWith("?");
        status.setVisibility(View.GONE);
        try {
            List<JSONObject> messages = Session.messages(this);
            messages.add(new JSONObject().put("role", "user").put("content", original));
            messages.add(new JSONObject().put("role", "assistant").put("content", result));
            Session.save(this);
        } catch (Exception ignored) {
        }
        if (shouldSpeak()) {
            tts.stop();
            tts.speak(result);
            speaking = true;
            updateMic();
        } else if (voiceInput) {
            maybeResumeConversation();
        }
    }

    private static String stripQuotes(String value) {
        if (value.length() >= 2) {
            char first = value.charAt(0);
            char last = value.charAt(value.length() - 1);
            if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
                return value.substring(1, value.length() - 1).trim();
            }
        }
        return value;
    }

    private static java.util.regex.Pattern ci(String regex) {
        return java.util.regex.Pattern.compile(regex, java.util.regex.Pattern.CASE_INSENSITIVE);
    }

    /**
     * Song-queue requests: {action, song} for "play X next", "add X to the queue", "what's in
     * the queue", "remove X from the queue", "clear the queue"... or null.
     */
    static String[] queueCommand(String text) {
        String t = text.trim().replaceAll("[.!?,]+$", "");
        String l = t.toLowerCase(Locale.US).replace('\u2019', '\'');
        String next = "(?:to\\s+)?(?:play\\s+)?(?:next|up next|right after this(?:\\s+(?:song|one|track))?"
                + "|after this(?:\\s+(?:song|one|track))?|after the current (?:song|track)"
                + "|when this (?:song|one) (?:ends|is over|finishes))";
        java.util.regex.Matcher m;
        // "play X next", "queue up X next", "put on X after this song", "add X to play next"
        m = ci("^(?:play|queue(?:\\s+up)?|put(?:\\s+on)?|add|stick)\\s+(.+?)\\s+(?:(?:in|on) the queue\\s+)?" + next + "$").matcher(t);
        if (m.matches()) return new String[]{"play_next", m.group(1).trim()};
        // "after this, play X", "up next, play X", "when this song ends play X"
        m = ci("^(?:after this(?:\\s+(?:song|one|track))?|up next|next up|when this (?:song|one) (?:ends|is over|finishes))"
                + ",?\\s+(?:play|queue|put on)\\s+(.+)$").matcher(t);
        if (m.matches()) return new String[]{"play_next", m.group(1).trim()};
        // "add X to the queue", "put X in my queue", "add X to the end of the queue", "add X to up next"
        m = ci("^(?:add|put|stick|throw|pop)\\s+(.+?)\\s+(?:to|in|into|on|onto|at)\\s+(?:the end of\\s+)?(?:the\\s+|my\\s+)?"
                + "(?:queue|up next|play queue|playing queue|music queue|song queue)$").matcher(t);
        if (m.matches()) return new String[]{"add", m.group(1).trim()};
        // "queue X", "queue up X"
        m = ci("^queue(?:\\s+up)?\\s+(.+)$").matcher(t);
        if (m.matches() && !m.group(1).matches("(?i)^(?:is|has|list|status)\\b.*")) return new String[]{"add", m.group(1).trim()};
        // "clear the queue", "remove everything from the queue"
        if (l.matches("^(?:clear|empty|cancel|delete|wipe|reset|erase)\\s+(?:out\\s+)?(?:the\\s+|my\\s+)?(?:whole\\s+|entire\\s+)?"
                + "(?:queue|up next|queued songs|song queue|music queue)$")
                || l.matches("^(?:remove|delete|take) (?:everything|all(?: the)? songs|all) (?:from|off|out of) (?:the|my) queue$")) {
            return new String[]{"clear", ""};
        }
        // "remove X from the queue", "take X off the queue"
        m = ci("^(?:remove|delete|take|drop|unqueue|cancel)\\s+(.+?)\\s+(?:from|off|out of)\\s+(?:the\\s+|my\\s+)?(?:queue|up next)$").matcher(t);
        if (m.matches()) return new String[]{"remove", m.group(1).trim()};
        // "what's in the queue", "show me my queue", "how many songs are queued", "what's up next", "what song is next"
        if (l.matches("^(?:what(?:'s|s| is| are)|show(?: me)?|list|read(?: me)?|tell me|how many songs are|what songs are|which songs are)"
                + "\\b.*\\b(?:queue|queued|up next)\\b.*$")
                || l.matches("^(?:what(?:'s|s| is)(?: the)?|what song is|which song is|what plays|what's playing)\\s+(?:up\\s+)?next"
                + "(?:\\s+(?:song|track|in the queue))?$")
                || l.matches("^what(?:'s|s| is) the next (?:song|track)$")) {
            return new String[]{"list", ""};
        }
        return null;
    }

    /** Music commands are executed directly so playback does not depend on model tool use. */
    private boolean handleMusicCommand(String text) {
        // Whisper adds punctuation and people add politeness: "Can you pause the music, please?"
        String cmd = text.trim()
                .replaceAll("[.!?]+$", "")
                .replaceAll("(?i)^(?:hey |ok |okay )?(?:glados|gladys|gladis)[,.!]?\\s*", "")
                .replaceAll("(?i)^(?:(?:can|could|would|will) you\\s+)?(?:please\\s+)?", "")
                .replaceAll("(?i)[,\\s]+(?:please|for me|now)$", "")
                .replaceAll("[.!?,]+$", "")
                .trim();
        String lower = cmd.toLowerCase(Locale.US);
        String tool = null;
        JSONObject args = null;
        String media = "(?:\\s+(?:the\\s+|this\\s+|my\\s+)?(?:music|song|track|playback|audio|it|apple music))?";
        String[] queued = queueCommand(cmd.replaceAll(
                "(?i)\\s+(?:on|in|using|with|from)\\s+(?:apple\\s*music|youtube(?:\\s*music)?)\\b", " ")
                .replaceAll("\\s+", " ").trim());
        String namedApp = lower.matches(".*\\s(?:on|in|using|with|from)\\s+youtube(?:\\s*music)?\\b.*") ? "youtube_music"
                : lower.matches(".*\\s(?:on|in|using|with|from)\\s+apple\\s*music\\b.*") ? "apple_music" : null;
        if (queued != null) {
            tool = "music_queue";
            try {
                args = new JSONObject().put("action", queued[0]);
                if (!queued[1].isEmpty()) args.put("query", queued[1]);
                if (namedApp != null) args.put("app", namedApp);
            } catch (Exception ignored) {
            }
        } else if (lower.startsWith("play ") && !lower.matches("^play\\s+(?:it|music|the music)$")) {
            String app = namedApp;
            String query = cmd.substring(5).trim()
                    .replaceAll("(?i)\\s+(?:on|in|using|with|from)\\s+(?:apple\\s*music|spotify|youtube(?:\\s*music)?).*$", "")
                    .trim();
            if (!query.isEmpty()) {
                tool = "play_music";
                try {
                    args = new JSONObject().put("query", query);
                    if (app != null) args.put("app", app);
                } catch (Exception ignored) {
                }
            }
        } else if (lower.matches("^play(?:\\s+(?:it|music|the music))?$")) {
            tool = "media_control";
        } else if (lower.matches("^(?:pause|stop|hold on)" + media + "$")) {
            tool = "media_control";
        } else if (lower.matches("^(?:resume|unpause|continue playing)" + media + "$")) {
            tool = "media_control";
        } else if (lower.matches("^(?:next|skip)(?:\\s+(?:this|the))?(?:\\s+(?:song|track|one))?$")
                || lower.matches("^next song$|^skip (?:it|ahead)$")) {
            tool = "media_control";
        } else if (lower.matches("^(?:previous|go back a track|back a track|last song|previous song|previous track)$")) {
            tool = "media_control";
        }
        if (tool == null) return false;
        boolean startsSong = "play_music".equals(tool) || ("music_queue".equals(tool)
                && args.optString("action").matches("play_next|add") && Tools.queueNeedsUnlock(this, args));
        if (startsSong && !skipMusicUnlock && ("music_queue".equals(tool) || Tools.musicNeedsUnlock(this, args))) {
            // Locked, and the music app isn't running: it has to open, which needs the phone
            // unlocked. Ask now and carry on with the same request once it is.
            promptUnlockForMusic(text, Tools.musicAppName(this, args));
            return true;
        }
        try {
            if (args == null) {
                String action = lower.matches("^(pause|stop|hold on).*") ? "pause"
                        : lower.startsWith("play") || lower.matches("^(resume|unpause|continue playing).*") ? "play"
                        : lower.matches("^(next|skip).*") ? "next" : "previous";
                args = new JSONObject().put("action", action);
            }
            // The user is now in charge of playback: don't auto-resume whatever we paused for
            // the mic, and don't reopen the mic (that would pause the song again). Queue
            // requests are the exception: the song we paused for the mic carries on after.
            if (!"music_queue".equals(tool)) pausedMediaForVoice = false;
            conversation = false;
            Tools.Result res = Tools.run(this, prefs, tool, args);
            answer.setText(res.content);
            status.setVisibility(View.GONE);
            List<JSONObject> messages = Session.messages(this);
            messages.add(new JSONObject().put("role", "user").put("content", text));
            messages.add(new JSONObject().put("role", "assistant").put("content", res.content));
            Session.save(this);
            if (shouldSpeak()) {
                tts.stop();
                tts.speak(res.content);
                speaking = true;
                updateMic();
            }
        } catch (Exception e) {
            answer.setText("Playback failed: " + e.getMessage());
        }
        return true;
    }

    /** Renders one tappable row per candidate directly above the input bar. */
    private void showChoices(List<String> names, List<String> numbers) {
        if (choicesBox == null || names == null || names.isEmpty()) return;
        choicesBox.removeAllViews();
        choicesBox.setVisibility(View.VISIBLE);
        for (int i = 0; i < names.size(); i++) {
            final String name = names.get(i);
            final String number = numbers != null && i < numbers.size() ? numbers.get(i) : null;
            TextView button = new TextView(this);
            button.setText(name);
            button.setTextSize(15);
            button.setTextColor(brandText());
            button.setTypeface(Typeface.DEFAULT_BOLD);
            button.setGravity(Gravity.CENTER_VERTICAL);
            button.setPadding(dp(16), dp(12), dp(16), dp(12));
            button.setBackground(Ui.round(dark() ? 0xFF232A38 : 0xFFEDF1FF, dp(14)));
            button.setClickable(true);
            button.setFocusable(true);
            button.setOnClickListener(v -> placeChosenCall(name, number));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(6);
            choicesBox.addView(button, lp);
        }
    }

    private void placeChosenCall(String name, String number) {
        if (number == null) return;
        pendingNames.clear();
        pendingNumbers.clear();
        if (choicesBox != null) choicesBox.setVisibility(View.GONE);
        try {
            // A tap on the contact is an explicit choice: call straight away.
            Tools.run(this, prefs, "call", new JSONObject().put("target", number)
                    .put("speaker", pendingSpeaker).put("confirmed", true));
            pendingSpeaker = false;
            String line = "Calling " + name + " now.";
            answer.setText(line);
            status.setVisibility(View.GONE);
            if (shouldSpeak()) {
                tts.stop();
                tts.speak(line);
            }
            ui.postDelayed(this::dismiss, 1500);
        } catch (Exception e) {
            answer.setText("Couldn't place the call: " + e.getMessage());
        }
    }

    /** When the assistant asked "which one?", the next utterance picks a contact. */
    private boolean resolvePendingChoice(String text) {
        if (pendingNames.isEmpty()) return false;
        int index = pickChoice(text);
        if (index < 0) {
            pendingNames.clear();
            pendingNumbers.clear();
            return false;
        }
        String name = pendingNames.get(index);
        String number = pendingNumbers.get(index);
        pendingNames.clear();
        pendingNumbers.clear();
        if (number == null) return false;
        try {
            Tools.run(this, prefs, "call",
                    new JSONObject().put("target", number).put("speaker", pendingSpeaker));
            pendingSpeaker = false;
            String line = "Calling " + name + " now.";
            answer.setText(line);
            status.setVisibility(View.GONE);
            List<JSONObject> messages = Session.messages(this);
            messages.add(new JSONObject().put("role", "user").put("content", text));
            messages.add(new JSONObject().put("role", "assistant").put("content", line));
            Session.save(this);
            if (shouldSpeak()) {
                tts.stop();
                tts.speak(line);
                speaking = true;
                updateMic();
            }
        } catch (Exception e) {
            answer.setText("Couldn't place the call: " + e.getMessage());
        }
        return true;
    }

    private int pickChoice(String text) {
        String t = text.toLowerCase(Locale.US).replaceAll("[^a-z0-9 ]", " ")
                .replaceAll("\\s+", " ").trim();
        if (t.equals("first") || t.equals("one") || t.equals("1")) return 0;
        if (t.equals("second") || t.equals("two") || t.equals("2"))
            return pendingNames.size() > 1 ? 1 : -1;
        if (t.equals("third") || t.equals("three") || t.equals("3"))
            return pendingNames.size() > 2 ? 2 : -1;
        if (t.isEmpty()) return -1;
        int bestIndex = -1;
        int bestScore = 0;
        for (int i = 0; i < pendingNames.size(); i++) {
            String name = pendingNames.get(i).toLowerCase(Locale.US)
                    .replaceAll("[^a-z0-9 ]", " ").replaceAll("\\s+", " ").trim();
            int score = 0;
            if (name.equals(t)) {
                score = 100;
            } else if (t.length() >= 3 && name.contains(t)) {
                score = 80;
            } else {
                for (String token : t.split(" ")) {
                    if (token.length() >= 3 && name.endsWith(token)) {
                        score = 70;
                        break;
                    }
                }
            }
            if (score > bestScore) {
                bestScore = score;
                bestIndex = i;
            }
        }
        return bestScore >= 70 ? bestIndex : -1;
    }

    private final DeepSeekClient.Listener streamListener = new DeepSeekClient.Listener() {
        @Override
        public void onStatus(String s) {
            ui.post(() -> {
                if (closing) return;
                status.setTextColor(brandText());
                status.setText(s);
                status.setVisibility(View.VISIBLE);
            });
        }

        @Override
        public void onDelta(String s) {
            ui.post(() -> {
                if (closing) return;
                answerBuf.append(s);
                answer.setText(answerBuf.toString());
                feedTts(s);
            });
        }

        @Override
        public void onAction(String label, Intent intent) {
            ui.post(() -> {
                if (!closing) addChip(label, intent);
            });
        }

        @Override
        public void onDone(String text, String reasoning) {
            ui.post(() -> finishTurn(text, reasoning));
        }

        @Override
        public void onError(String message) {
            ui.post(() -> failTurn(message));
        }
    };

    private void finishTurn(String text, String reasoning) {
        if (closing) return;
        busy = false;
        if (!shouldSpeak()) speaking = false;

        String shown = text != null && !text.isEmpty() ? text : answerBuf.toString();
        if (shown.isEmpty() && chipsRow.getChildCount() == 0) shown = "…";
        answer.setText(shown);
        answer.setTextColor(ink());
        status.setVisibility(View.GONE);
        lastAnswerWasQuestion = shown.trim().endsWith("?");
        updateMic();

        List<JSONObject> messages = Session.messages(this);
        try {
            JSONObject m = new JSONObject().put("role", "assistant").put("content", shown);
            if (prefs.thinking()) m.put("reasoning_content", reasoning == null ? "" : reasoning);
            messages.add(m);
        } catch (Exception ignored) {
        }
        Session.save(this);
        addHandoffChip();
        if (Tools.musicStartedRecently()) {
            conversation = false;
            pausedMediaForVoice = false;
        }

        if (shouldSpeak()) {
            flushTts();
            final String spokenAnswer = shown;
            if (voiceInput) ui.postDelayed(() -> startBargeIn(spokenAnswer), 350);
        }
        if (!speaking && voiceInput) maybeResumeConversation();
        if (!speaking && !listening && !busy) ui.postDelayed(() -> startBargeIn(""), 500);
    }

    /** A secondary chip that moves the current question into the DeepSeek app's history. */
    private void addHandoffChip() {
        if (!prefs.handoff() || !Handoff.available(this)) return;
        String question = lastUserText;
        if (question == null || question.isEmpty()) question = Session.lastUser(this);
        if (question == null || question.isEmpty()) return;

        String text = question;
        if (prefs.handoffFull()) {
            String transcript = Session.transcript(this, 6000);
            if (!transcript.isEmpty()) text = Handoff.thread(transcript);
        }
        final String payload = text;
        TextView chip = Ui.chip(this, "Continue in DeepSeek", Ui.BRAND, Color.WHITE);
        chip.setBackground(Ui.stroke(Color.WHITE, Ui.BRAND, dp(1), dp(18)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(8);
        chip.setLayoutParams(lp);
        chip.setOnClickListener(v -> {
            if (Handoff.send(this, payload)) {
                dismiss();
            } else {
                Toast.makeText(this, "Couldn't open DeepSeek", Toast.LENGTH_SHORT).show();
            }
        });
        chipsWrap.setVisibility(View.VISIBLE);
        chipsRow.addView(chip);
    }

    private void failTurn(String message) {
        if (closing) return;
        conversation = false;
        busy = false;
        stopPulse();
        updateMic();
        status.setTextColor(errText());
        status.setText(message);
        status.setVisibility(View.VISIBLE);
        answer.setTextColor(ink());
        if (answer.getText().length() == 0) answer.setText(greeting());
    }

    private boolean shouldSpeak() {
        return prefs.speak() && !prefs.muted() && voiceInput;
    }

    private void updateMuteButton() {
        if (muteBtn != null) muteBtn.setText(prefs.muted() ? "Unmute" : "Mute");
    }

    private void feedTts(String delta) {
        if (!shouldSpeak() || tts == null) return;
        speakBuf.append(delta);
        int cut;
        while ((cut = firstSentenceEnd(speakBuf)) > 0) {
            String sentence = speakBuf.substring(0, cut).trim();
            speakBuf.delete(0, cut);
            if (sentence.length() > 1) {
                tts.speak(sentence);
                speaking = true;
            }
        }
        updateMic();
    }

    private void flushTts() {
        if (tts == null) return;
        if (!shouldSpeak()) {
            speakBuf.setLength(0);
            speaking = false;
            updateMic();
            return;
        }
        String rest = speakBuf.toString().trim();
        speakBuf.setLength(0);
        if (!rest.isEmpty()) {
            tts.speak(rest);
            speaking = true;
        }
        updateMic();
    }

    /** Earliest sentence boundary once we have at least a short clause to speak. */
    private static int firstSentenceEnd(CharSequence s) {
        for (int i = 20; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '.' || c == '!' || c == '?' || c == '\n') return i + 1;
        }
        return -1;
    }

    private void addChip(String label, Intent intent) {
        chipsWrap.setVisibility(View.VISIBLE);
        TextView chip = Ui.chip(this, label, Color.WHITE, Ui.BRAND);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(8);
        chip.setLayoutParams(lp);
        chip.setOnClickListener(v -> {
            try {
                StatusToast.done(this, label.startsWith("Open") ? label.replaceFirst("^Open", "Opening") : label);
                startActivity(intent);
                dismiss();
            } catch (Exception e) {
                Toast.makeText(this, "Couldn't open that", Toast.LENGTH_SHORT).show();
            }
        });
        chipsRow.addView(chip);
    }

    private void needKey() {
        status.setTextColor(errText());
        status.setText("Add your DeepSeek API key to start.");
        status.setVisibility(View.VISIBLE);
        addChip("Open settings", new Intent(this, MainActivity.class));
    }

    private void minimize() {
        stopListening();
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Allow \"Display over other apps\" to keep the floating pill",
                    Toast.LENGTH_LONG).show();
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception ignored) {
            }
            return;
        }
        try {
            startForegroundService(new Intent(this, PillService.class));
        } catch (Exception ignored) {
        }
        dismiss();
    }

    private void focusInput() {
        inputField.requestFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.showSoftInput(inputField, InputMethodManager.SHOW_IMPLICIT);
    }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(inputField.getWindowToken(), 0);
    }

    private void scheduleAutoDismiss() {
        if (ui == null) return;
        ui.removeCallbacks(autoDismiss);
        if (!voiceTurn) return;
        if (!closing && !isFinishing()) {
            ui.postDelayed(autoDismiss, 15000);
        }
    }

    private boolean isKeyboardOpen() {
        try {
            Rect rect = new Rect();
            getWindow().getDecorView().getWindowVisibleDisplayFrame(rect);
            int height = getWindow().getDecorView().getRootView().getHeight();
            return height > 0 && (height - rect.bottom) > height * 0.15;
        } catch (Throwable t) {
            return false;
        }
    }

    @Override
    public void onUserInteraction() {
        super.onUserInteraction();
        scheduleAutoDismiss();
    }

    private boolean isDismissPhrase(String text) {
        String t = text.toLowerCase(java.util.Locale.US).trim().replaceAll("[\\s.!?,]+$", "");
        return t.matches("(go away|disappear|vanish|dismiss|close( the)?( popup| window| sheet)?"
                + "|hide( the)?( popup)?|exit|quit|goodbye|bye|never ?mind|get lost|leave me alone"
                + "|that'?s all)( please)?( now)?");
    }

    private boolean findPlayingMedia() {
        try {
            MediaSessionManager manager = (MediaSessionManager) getSystemService(MEDIA_SESSION_SERVICE);
            if (manager != null) {
                List<MediaController> sessions = manager.getActiveSessions(
                        new ComponentName(this, MessageListener.class));
                for (MediaController controller : sessions) {
                    PlaybackState state = controller.getPlaybackState();
                    if (state != null && (state.getState() == PlaybackState.STATE_PLAYING
                            || state.getState() == PlaybackState.STATE_BUFFERING)) {
                        voiceMediaController = controller;
                        android.util.Log.i("MediaPause", "playing session "
                                + controller.getPackageName());
                        return true;
                    }
                }
            }
        } catch (Throwable t) {
            android.util.Log.i("MediaPause", "session lookup failed: " + t);
        }
        // No isMusicActive() fallback: our own chime/voice counts as "music", and pausing
        // (then later "resuming") with a blind media key could start an unrelated app.
        voiceMediaController = null;
        return false;
    }

    private void pauseMediaForVoice() {
        if (closing || pausedMediaForVoice) return;
        if (Tools.musicStartedRecently()) return;
        if (!findPlayingMedia()) {
            if (mediaPauseAttempts++ < 3) ui.postDelayed(this::pauseMediaForVoice, 700);
            return;
        }
        try {
            if (voiceMediaController != null) {
                voiceMediaController.getTransportControls().pause();
                pausedMediaForVoice = true;
            }
        } catch (Throwable ignored) {
        }
    }

    private void resumeMediaForVoice() {
        if (!pausedMediaForVoice) return;
        pausedMediaForVoice = false;
        mediaPauseAttempts = 99;
        try {
            if (voiceMediaController != null) {
                voiceMediaController.getTransportControls().play();
            }
        } catch (Throwable ignored) {
        }
    }

    private void requestVoiceFocus() {
        if (voiceFocusHeld || audioManager == null) return;
        try {
            AudioAttributes attributes = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build();
            AudioFocusRequest request = new AudioFocusRequest.Builder(
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(attributes)
                    .setWillPauseWhenDucked(true)
                    .build();
            int result = audioManager.requestAudioFocus(request);
            voiceFocusRequest = request;
            voiceFocusHeld = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        } catch (Throwable ignored) {
        }
    }

    private void releaseVoiceFocus() {
        resumeMediaForVoice();
        if (!voiceFocusHeld || audioManager == null || voiceFocusRequest == null) return;
        try {
            audioManager.abandonAudioFocusRequest(voiceFocusRequest);
        } catch (Throwable ignored) {
        }
        voiceFocusHeld = false;
        voiceFocusRequest = null;
    }

    /** Starts the "Gladys" listener (idempotent). The argument is unused, kept for callers. */
    private void startBargeIn(String unused) {
        if (closing || listening || voicePending || micStarting) return;
        if (pocketCheck || proximityNear || !sheetVisible) return;
        if (wake.isRunning()) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return;
        if (!VoskStt.available(this)) return;
        android.util.Log.i("Wake", "wake listener on speaking=" + speaking + " busy=" + busy);
        LocalAsr.warmUp(this); // enables the second-stage check that filters look-alike words
        wake.start(this, this::onWakeWord);
    }

    private void stopBargeIn() {
        wake.stop();
    }

    /** "Gladys": cut the voice (and any answer still streaming), chime, and listen. */
    private void onWakeWord(byte[] carry) {
        // The listener's recent audio is the user saying the name, not the room: don't use it
        // as the background level for the request that follows.
        AmbientNoise.clear();
        if (closing || listening || voicePending || micStarting) return;
        android.util.Log.i("Wake", "Gladys heard speaking=" + speaking + " busy=" + busy);
        if (pendingCall != null) {
            cancelPendingCall("Call cancelled.");
            return;
        }
        if (speaking || (tts != null && tts.isSpeaking())) {
            tts.stop();
            speaking = false;
        }
        if (busy) {
            client.cancel();
            busy = false;
        }
        conversation = true;
        voiceInput = true;
        pendingPreRoll = carry;
        lastWhoosh = 0; // the chime must play even if one just did
        beginVoice();
    }

    /** Returns null when no wake word is present, else the text after it. */
    private String wakeRemainder(String text) {
        if (text == null) return null;
        // The name may come after a word or two of leftover audio ("so, Gladys, what's...").
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("[A-Za-z']+").matcher(text);
        int words = 0;
        while (m.find() && words++ < 4) {
            String w = m.group().toLowerCase(java.util.Locale.US).replace("'", "");
            if (WakeListener.isName(w) || w.equals("glados") || w.equals("gladdos")) {
                return text.substring(m.end()).replaceAll("^[,\\.!?\\s]+", "").trim();
            }
        }
        return null;
    }

    private void dismiss() {
        if (closing) return;
        closing = true;
        conversation = false;
        stopBargeIn();
        releaseVoiceFocus();
        pendingNames.clear();
        pendingNumbers.clear();
        ui.removeCallbacks(listenTimeout);
        if (vosk != null) vosk.stop();
        if (cloud != null) cloud.stop();
        if (client != null) client.cancel();
        if (speech != null) speech.destroy();
        if (tts != null) tts.shutdown();
        if (rimBackground != null) rimBackground.stop();
        if (brightnessObserver != null) {
            try {
                getContentResolver().unregisterContentObserver(brightnessObserver);
            } catch (Throwable ignored) {
            }
        }
        finish();
        overridePendingTransition(0, R.anim.sheet_down);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (builtDark != dark()) {
            recreate();
            return;
        }
        scheduleAutoDismiss();
        sheetVisible = true;
        android.util.Log.i("Wake", "resume listening=" + listening + " busy=" + busy
                + " speaking=" + speaking);
        if (proximity != null && sensors != null) {
            // Wait for the proximity reading before opening the mic (pocket check).
            pocketCheck = true;
            sensors.registerListener(proximityListener, proximity,
                    android.hardware.SensorManager.SENSOR_DELAY_NORMAL);
            ui.postDelayed(() -> {
                if (pocketCheck) { // sensor never reported: don't block the assistant
                    pocketCheck = false;
                    if (!listening && !busy && !speaking) startBargeIn("");
                }
            }, 800);
        } else if (!listening && !busy && !speaking) {
            ui.postDelayed(() -> startBargeIn(""), 800);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        try {
            android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null && !pm.isInteractive()) {
                goQuiet("Call cancelled — the screen turned off.");
            }
        } catch (Throwable ignored) {
        }
        if (sensors != null) sensors.unregisterListener(proximityListener);
        ui.removeCallbacks(pocketTimer);
        proximityNear = false;
    }

    /** Screen off, sheet hidden or phone pocketed: mic off, nothing pending may run. */
    private void goQuiet(String callMessage) {
        if (pendingCall != null) cancelPendingCall(callMessage);
        stopListening();
        conversation = false;
        voicePending = false;
        micStarting = false;
        if (speech != null) speech.stop();
        stopBargeIn();
    }

    /** Why a call must not be placed right now, or null if it's fine. */
    private String callBlocker() {
        try {
            android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null && !pm.isInteractive()) return "the screen is off";
        } catch (Throwable ignored) {
        }
        if (!sheetVisible) return "the assistant was closed";
        if (proximityNear) return "the phone looks like it's in a pocket";
        if (isLocked()) return "the phone is locked";
        return null;
    }

    private void holdCall(String display, Runnable place) {
        if (closing) return;
        cancelPendingCall(null);
        String unsafe = callBlocker();
        if (unsafe != null) {
            android.util.Log.i("Guard", "refused call to " + display + ": " + unsafe);
            answer.setText("I didn't call " + display + " because " + unsafe + ".");
            return;
        }
        pendingCall = place;
        pendingCallName = display;
        callDeadline = android.os.SystemClock.uptimeMillis() + CALL_COUNTDOWN_MS;
        conversation = false; // don't reopen the mic over the call
        android.util.Log.i("Guard", "holding call to " + display);
        answer.setText("Calling " + display + "…");
        cancelCallChip = Ui.chip(this, "Cancel call", Color.WHITE, 0xFFD93025);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(8);
        cancelCallChip.setLayoutParams(lp);
        cancelCallChip.setOnClickListener(v -> cancelPendingCall("Call cancelled."));
        chipsWrap.setVisibility(View.VISIBLE);
        chipsRow.addView(cancelCallChip, 0);
        ui.post(callTick);
        startBargeIn(""); // "Gladys" cancels
    }

    private void cancelPendingCall(String message) {
        ui.removeCallbacks(callTick);
        boolean had = pendingCall != null;
        pendingCall = null;
        removeCancelChip();
        if (had) {
            android.util.Log.i("Guard", "call to " + pendingCallName + " cancelled");
            if (message != null && answer != null) {
                answer.setText(message);
                status.setVisibility(View.GONE);
                if (tts != null) tts.stop();
                speaking = false;
            }
        }
    }

    private void removeCancelChip() {
        if (cancelCallChip != null && chipsRow != null) chipsRow.removeView(cancelCallChip);
        cancelCallChip = null;
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (builtDark != dark()) {
            recreate();
        }
    }

    @Override
    public void onBackPressed() {
        dismiss();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        String mode = intent == null ? null : intent.getStringExtra("mode");
        if (shouldStartVoice(intent, mode)) {
            startListening();
        } else if ("text".equals(mode)) {
            focusInput();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_MIC) return;
        if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            startListening();
        } else {
            status.setTextColor(errText());
            status.setText("Microphone permission is needed for voice.");
            status.setVisibility(View.VISIBLE);
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        // Not visible any more: no listening and no pending call (a pocket press can't dial).
        sheetVisible = false;
        goQuiet("Call cancelled — the assistant was closed.");
        if (isFinishing() && tts != null) {
            tts.shutdown();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        cancelPendingCall(null);
        if (Tools.callGate != null) Tools.callGate = null;
        try {
            unregisterReceiver(screenOff);
        } catch (Throwable ignored) {
        }
        releaseVoiceFocus();
        if (ui != null) ui.removeCallbacks(autoDismiss);
        closing = true;
        conversation = false;
        stopBargeIn();
        releaseVoiceFocus();
        pendingNames.clear();
        pendingNumbers.clear();
        ui.removeCallbacks(listenTimeout);
        if (vosk != null) vosk.stop();
        if (cloud != null) cloud.stop();
        if (client != null) client.cancel();
        if (speech != null) speech.destroy();
        if (tts != null) tts.shutdown();
        if (rimBackground != null) rimBackground.stop();
        if (brightnessObserver != null) {
            try {
                getContentResolver().unregisterContentObserver(brightnessObserver);
            } catch (Throwable ignored) {
            }
        }
        if (tone != null) {
            try {
                tone.release();
            } catch (Throwable ignored) {
            }
            tone = null;
        }
    }

    // SpeechInput.Callback

    @Override
    public void onPartial(String text) {
        if (!listening) return;
        answer.setText(text);
        answer.setTextColor(ink());
    }

    @Override
    public void onFinal(String text) {
        listening = false;
        ui.removeCallbacks(listenTimeout);
        updateMic();
        if (text == null || text.trim().isEmpty()) {
            status.setTextColor(errText());
            status.setText("Didn't catch that — tap the mic to try again.");
            return;
        }
        String clean = Numbers.normalize(text);
        String rest = wakeRemainder(clean);
        if (rest != null) {
            if (rest.isEmpty()) {
                conversation = true;
                beginVoice();
                return;
            }
            clean = rest;
        }
        if (clean.isEmpty()) {
            status.setTextColor(errText());
            status.setText("Didn't catch that — tap the mic to try again.");
            return;
        }
        answer.setText(clean);
        voiceInput = true;
        send(clean);
    }

    @Override
    public void onError(int code) {
        listening = false;
        ui.removeCallbacks(listenTimeout);
        updateMic();
        String message;
        if (code == 7 || code == 6) message = "Didn't catch that — tap the mic to try again.";
        else if (code == 9) message = "Microphone permission is needed.";
        else if (code == 2) message = "Speech recognition needs a network connection.";
        else message = "Speech error (" + code + "). Tap the mic to retry.";
        status.setTextColor(errText());
        status.setText(message);
        status.setVisibility(View.VISIBLE);
    }

    private int dp(float v) {
        return Ui.dp(this, v);
    }

    /** ScrollView that never grows past the sheet's usable height. */
    private static final class MaxScroll extends ScrollView {
        private final int maxHeight;

        MaxScroll(Context c, int maxHeight) {
            super(c);
            this.maxHeight = maxHeight;
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST));
        }
    }
}
