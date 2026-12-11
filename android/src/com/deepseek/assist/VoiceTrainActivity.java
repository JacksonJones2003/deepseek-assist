package com.deepseek.assist;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Teaches voice match the user's voice: they read a passage, then (optionally) the app listens
 * to their usual background — a video, a TV — to check it can tell the two apart, and sets the
 * user's personal threshold from that. Opened from settings.
 */
public class VoiceTrainActivity extends Activity {
    private static final String PASSAGE = "Hey Gladys, turn off the bedroom lights. What's the weather going to be "
            + "like tomorrow afternoon? Set a timer for ten minutes, and remind me to call Mom when I get home. "
            + "Play some music I like. The quick brown fox jumps over the lazy dog, while five wizards box quickly. "
            + "I'm teaching my assistant what my voice sounds like, so it can hear me even when a video is "
            + "playing nearby.";
    private static final int REQ_MIC = 7;
    private static final int MIN_READ_MS = 10000;
    private static final int MAX_READ_MS = 45000;
    private static final int BACKGROUND_MS = 8000;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final AtomicBoolean recording = new AtomicBoolean(false);
    private Prefs prefs;
    private TextView title;
    private TextView body;
    private TextView passage;
    private TextView status;
    private VoiceWaveView wave;
    private Button primary;
    private Button secondary;
    private byte[] voicePcm;
    private VoiceMatch.Training training;
    private long recordStart;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = new Prefs(this);
        buildUi();
        showIntro();
        VoiceMatch.warmUp(this);
    }

    @Override
    protected void onDestroy() {
        recording.set(false);
        super.onDestroy();
    }

    // ---- steps ----

    private void showIntro() {
        title.setText("Teach it your voice");
        body.setText("You'll read a short passage (about 30 seconds). Hold the phone the way you normally do "
                + "when you talk to the assistant. Then, if you like, play a video so it can check it tells "
                + "you apart from it. Your voiceprint stays on this phone.");
        passage.setVisibility(View.GONE);
        status.setText("");
        wave.setActive(false);
        primary.setText("Start reading");
        primary.setEnabled(true);
        primary.setOnClickListener(v -> startReading());
        secondary.setVisibility(View.VISIBLE);
        secondary.setText("Cancel");
        secondary.setOnClickListener(v -> finish());
    }

    private void startReading() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            return;
        }
        title.setText("Read this aloud");
        body.setText("Read at your normal speed and volume. Tap Done when you reach the end.");
        passage.setVisibility(View.VISIBLE);
        passage.setText(PASSAGE);
        primary.setText("Done");
        primary.setEnabled(false);
        secondary.setText("Cancel");
        secondary.setOnClickListener(v -> {
            recording.set(false);
            showIntro();
        });
        wave.setActive(true);
        record(MAX_READ_MS, pcm -> {
            voicePcm = pcm;
            analyzeReading();
        });
        primary.setOnClickListener(v -> recording.set(false));
        tickReading();
    }

    private void tickReading() {
        if (!recording.get()) return;
        long ms = System.currentTimeMillis() - recordStart;
        status.setText("Listening… " + (ms / 1000) + " s");
        if (ms >= MIN_READ_MS) primary.setEnabled(true);
        ui.postDelayed(this::tickReading, 250);
    }

    private void analyzeReading() {
        wave.setActive(false);
        title.setText("Learning your voice…");
        body.setText("");
        passage.setVisibility(View.GONE);
        status.setText("This takes a few seconds.");
        primary.setEnabled(false);
        secondary.setVisibility(View.GONE);
        new Thread(() -> {
            VoiceMatch.Training t = VoiceMatch.train(this, voicePcm);
            ui.post(() -> {
                if (isFinishing()) return;
                if (t.error != null) {
                    title.setText("Let's try that again");
                    body.setText(t.error);
                    status.setText("");
                    primary.setText("Try again");
                    primary.setEnabled(true);
                    primary.setOnClickListener(v -> startReading());
                    secondary.setVisibility(View.VISIBLE);
                    secondary.setText("Cancel");
                    secondary.setOnClickListener(v -> finish());
                    return;
                }
                training = t;
                showBackgroundPrompt();
            });
        }, "voice-train").start();
    }

    private void showBackgroundPrompt() {
        title.setText("Now the background check");
        body.setText("Play a video with people talking, the way it usually is when you use the assistant "
                + "(for example on your computer), then tap Start and stay quiet for 8 seconds. This shows "
                + "whether it can tell you apart from it.");
        status.setText(String.format(java.util.Locale.US, "Your voice: matched itself at %.2f (lowest %.2f), "
                + "from %d s of speech.", training.userMid, training.userLow, training.speechMs / 1000));
        primary.setText("Start background check");
        primary.setEnabled(true);
        primary.setOnClickListener(v -> startBackground());
        secondary.setVisibility(View.VISIBLE);
        secondary.setText("Skip");
        secondary.setOnClickListener(v -> finishTraining(null));
    }

    private void startBackground() {
        title.setText("Stay quiet…");
        body.setText("Listening to the background for 8 seconds.");
        primary.setEnabled(false);
        secondary.setVisibility(View.GONE);
        wave.setActive(true);
        record(BACKGROUND_MS, pcm -> {
            wave.setActive(false);
            status.setText("Checking…");
            new Thread(() -> {
                List<byte[]> speech = VoiceMatch.speechFrames(this, pcm);
                List<Double> sims = VoiceMatch.windowSims(this, speech, training.voiceprint);
                ui.post(() -> {
                    if (isFinishing()) return;
                    if (sims.isEmpty()) {
                        title.setText("I didn't hear anyone talking");
                        body.setText("Turn the video up a little (or move it closer) and try again, or skip "
                                + "the check.");
                        status.setText("Heard " + (speech.size() * 50 / 1000.0) + " s of speech in the background.");
                        primary.setText("Try again");
                        primary.setEnabled(true);
                        primary.setOnClickListener(v -> startBackground());
                        secondary.setVisibility(View.VISIBLE);
                        secondary.setText("Skip");
                        secondary.setOnClickListener(v -> finishTraining(null));
                        return;
                    }
                    finishTraining(sims);
                });
            }, "voice-train-bg").start();
        });
        tickBackground();
    }

    private void tickBackground() {
        if (!recording.get()) return;
        long left = BACKGROUND_MS - (System.currentTimeMillis() - recordStart);
        status.setText("Stay quiet… " + Math.max(0, (left + 999) / 1000) + " s");
        ui.postDelayed(this::tickBackground, 250);
    }

    /** Saves the voiceprint and threshold, and says how well it can tell the user apart. */
    private void finishTraining(List<Double> backgroundSims) {
        VoiceMatch.Training t = training;
        double threshold;
        boolean on;
        String verdict;
        String summary;
        String date = new java.text.SimpleDateFormat("MMM d", java.util.Locale.US).format(new java.util.Date());
        if (backgroundSims == null) {
            threshold = t.userLow - 0.05;
            on = false;
            verdict = "Trained, but not checked against your background. Turn voice match on below if you want "
                    + "to try it; run the background check later for a reliable setting.";
            summary = String.format(java.util.Locale.US, "Trained %s · you %.2f · background not checked", date, t.userMid);
        } else {
            double bgHigh = VoiceMatch.percentile(backgroundSims, 0.9);
            double gap = t.userLow - bgHigh;
            threshold = (t.userLow + bgHigh) / 2;
            if (gap >= 0.10) {
                on = true;
                verdict = "It can clearly tell you apart from that background, so voice match is on.";
                summary = String.format(java.util.Locale.US, "Trained %s · you %.2f, background %.2f · reliable",
                        date, t.userLow, bgHigh);
            } else if (gap > 0) {
                on = false;
                verdict = "It can only just tell you apart from that background, so I've left voice match off. "
                        + "You can still turn it on, but it may sometimes mistake the video for you or stop early.";
                summary = String.format(java.util.Locale.US, "Trained %s · you %.2f, background %.2f · borderline",
                        date, t.userLow, bgHigh);
            } else {
                on = false;
                verdict = "That background sounds too much like you to the voice model, so I've left voice match "
                        + "off. Retraining closer to the phone may help.";
                summary = String.format(java.util.Locale.US, "Trained %s · you %.2f, background %.2f · can't tell apart",
                        date, t.userLow, bgHigh);
            }
            TestReport.write(this, "voice-training.txt", String.format(java.util.Locale.US,
                    "%s\nspeech %d ms\nuser windows: low(10%%) %.3f mid %.3f\nbackground windows (%d): high(90%%) %.3f "
                            + "mid %.3f max %.3f\nthreshold %.3f gap %.3f on=%s\n",
                    summary, t.speechMs, t.userLow, t.userMid, backgroundSims.size(), bgHigh,
                    VoiceMatch.percentile(backgroundSims, 0.5), VoiceMatch.percentile(backgroundSims, 1.0),
                    threshold, gap, on));
        }
        threshold = Math.max(0.15, Math.min(0.9, threshold));
        VoiceMatch.saveVoiceprint(prefs, t.voiceprint);
        prefs.setVoiceMatchThreshold((float) threshold);
        prefs.setVoiceMatchSummary(summary);
        prefs.setVoiceMatchOn(on);

        title.setText(on ? "Voice match is ready" : "Voice learned");
        body.setText(verdict);
        passage.setVisibility(View.GONE);
        status.setText(summary);
        primary.setText("Done");
        primary.setEnabled(true);
        primary.setOnClickListener(v -> finish());
        secondary.setVisibility(View.GONE);
    }

    // ---- recording ----

    private interface Done {
        void run(byte[] pcm);
    }

    /** Records 16 kHz mono until maxMs or until recording is set false, then calls back on the UI thread. */
    private void record(int maxMs, Done done) {
        recording.set(true);
        recordStart = System.currentTimeMillis();
        new Thread(() -> {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            AudioRecord ar = null;
            try {
                int min = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
                // Same capture mode as the assistant, so the voiceprint matches what it hears later.
                ar = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000, AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT, Math.max(min * 4, 64000));
                ar.startRecording();
                byte[] buf = new byte[1600];
                while (recording.get() && System.currentTimeMillis() - recordStart < maxMs) {
                    int n = ar.read(buf, 0, buf.length);
                    if (n <= 0) continue;
                    out.write(buf, 0, n);
                    double sum = 0;
                    for (int i = 0; i + 1 < n; i += 2) {
                        int s = (buf[i] & 0xFF) | (buf[i + 1] << 8);
                        sum += (double) s * s;
                    }
                    AudioLevel.set((float) Math.sqrt(Math.min(1.0, Math.sqrt(sum / (n / 2)) / 1500.0)));
                }
            } catch (Throwable t) {
                android.util.Log.w("VoiceTrain", "recording failed", t);
            } finally {
                if (ar != null) {
                    try {
                        ar.stop();
                    } catch (Throwable ignored) {
                    }
                    ar.release();
                }
                AudioLevel.set(0f);
                recording.set(false);
            }
            byte[] pcm = out.toByteArray();
            ui.post(() -> {
                if (!isFinishing()) done.run(pcm);
            });
        }, "voice-train-rec").start();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == REQ_MIC && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
            startReading();
        }
    }

    // ---- layout ----

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(dark() ? 0xFF0B0D12 : 0xFFFFFFFF);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(22), dp(36), dp(22), dp(36));
        scroll.addView(root);

        title = text(26, ink(), true);
        root.addView(title);
        body = text(15, muted(), false);
        body.setPadding(0, dp(10), 0, dp(14));
        root.addView(body);

        passage = text(20, ink(), false);
        passage.setLineSpacing(dp(6), 1f);
        passage.setBackground(Ui.round(dark() ? 0xFF1E222B : Ui.CHIP_BG, dp(18)));
        passage.setPadding(dp(18), dp(16), dp(18), dp(16));
        root.addView(passage);

        wave = new VoiceWaveView(this);
        wave.setVisibility(View.GONE);
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(70));
        wlp.topMargin = dp(14);
        root.addView(wave, wlp);

        status = text(14, Ui.BRAND, false);
        status.setPadding(0, dp(12), 0, dp(6));
        root.addView(status);

        primary = button(true);
        root.addView(primary);
        secondary = button(false);
        root.addView(secondary);
        setContentView(scroll);
    }

    private TextView text(float size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setTextSize(size);
        t.setTextColor(color);
        if (bold) t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        return t;
    }

    private Button button(boolean main) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setTextSize(15);
        b.setTextColor(main ? 0xFFFFFFFF : Ui.BRAND);
        b.setBackground(Ui.round(main ? Ui.BRAND : (dark() ? 0xFF1B2450 : 0xFFEDF1FF), dp(16)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        b.setLayoutParams(lp);
        b.setGravity(Gravity.CENTER);
        return b;
    }

    private boolean dark() {
        return (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }

    private int ink() {
        return dark() ? 0xFFF2F4F8 : Ui.INK;
    }

    private int muted() {
        return dark() ? 0xFF9AA1AC : Ui.MUTED;
    }

    private int dp(float v) {
        return Ui.dp(this, v);
    }
}
