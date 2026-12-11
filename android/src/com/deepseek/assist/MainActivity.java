package com.deepseek.assist;

import android.Manifest;
import android.app.Activity;
import android.app.role.RoleManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.app.AlertDialog;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.content.res.Configuration;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.widget.EditText;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

/** Setup, permissions and triggers. */
public class MainActivity extends Activity {
    private Prefs prefs;
    private TextView micState;
    private TextView overlayState;
    private TextView roleState;
    private TextView callState;
    private TextView contactsState;
    private TextView accessibilityState;
    private TextView locationState;
    private EditText sttBaseField;
    private EditText sttKeyField;
    private EditText sttModelField;
    private EditText keyField;
    private EditText geminiKeyField;
    private TextView voiceLabel;
    private String pendingVoiceId;
    private Uri importOnnx;
    private Uri importTokens;
    private Uri importEspeak;
    private TextView onnxStatus;
    private TextView tokensStatus;
    private TextView espeakStatus;
    private TextView onnxCheck;
    private TextView tokensCheck;
    private TextView espeakCheck;
    private Button importVoiceButton;
    private boolean builtDark;
    private LinearLayout voiceListContainer;
    private Switch speakSwitch;
    private Switch thinkSwitch;
    private TextView homeState;
    private TextView voiceState;
    private Switch voiceSwitch;
    private Button forgetVoice;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = new Prefs(this);
        publishShortcuts();
        builtDark = dark();
        buildUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (builtDark != dark()) {
            recreate();
            return;
        }
        refresh();
        refreshHome();
        refreshVoice();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (builtDark != dark()) {
            recreate();
        }
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(bg());
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(22), dp(28), dp(22), dp(36));
        scroll.addView(root);

        TextView title = new TextView(this);
        title.setText("DeepSeek Assist");
        title.setTextSize(28);
        title.setTextColor(ink());
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("A voice-first assistant popup for Android — speak, read the answer, tap a button to open an app.");
        sub.setTextSize(14);
        sub.setTextColor(muted());
        sub.setPadding(0, dp(6), 0, dp(18));
        root.addView(sub);

        root.addView(section("DeepSeek API key"));
        keyField = new EditText(this);
        keyField.setHint("sk-…");
        keyField.setText(prefs.apiKey());
        keyField.setTextSize(15);
        keyField.setSingleLine(true);
        keyField.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        keyField.setBackground(Ui.round(chipBg(), dp(14)));
        keyField.setPadding(dp(14), dp(10), dp(14), dp(10));
        root.addView(keyField);

        Button save = button("Save key");
        save.setOnClickListener(v -> {
            prefs.setApiKey(keyField.getText().toString());
            Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show();
        });
        root.addView(save);
        root.addView(note("Stored locally on this phone. Get one at platform.deepseek.com."));

        if (BuildConfig.OWNER_BUILD) {
            switchRow(root, "Use DeepSeek Harness token", prefs.harnessAuth(), v -> prefs.setHarnessAuth(v));
            root.addView(note("Paste the token from ~/.dsh/.credentials.yaml on your Mac "
                    + "(deepseek-account-platform/default → payload.token). It is sent as the "
                    + "x-dsh-auth-token header instead of a Bearer API key."));
        }

        root.addView(section("Music app"));
        android.widget.RadioGroup musicGroup = new android.widget.RadioGroup(this);
        musicGroup.setOrientation(LinearLayout.HORIZONTAL);
        android.widget.RadioButton appleBtn = new android.widget.RadioButton(this);
        appleBtn.setText("Apple Music");
        appleBtn.setTextColor(ink());
        appleBtn.setTextSize(16);
        appleBtn.setButtonTintList(android.content.res.ColorStateList.valueOf(Ui.BRAND));
        appleBtn.setId(View.generateViewId());
        android.widget.RadioButton ytBtn = new android.widget.RadioButton(this);
        ytBtn.setText("YouTube Music");
        ytBtn.setTextColor(ink());
        ytBtn.setTextSize(16);
        ytBtn.setButtonTintList(android.content.res.ColorStateList.valueOf(Ui.BRAND));
        ytBtn.setId(View.generateViewId());
        musicGroup.addView(appleBtn);
        LinearLayout.LayoutParams ytLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ytLp.leftMargin = dp(18);
        musicGroup.addView(ytBtn, ytLp);
        musicGroup.check("youtube".equals(prefs.musicApp()) ? ytBtn.getId() : appleBtn.getId());
        musicGroup.setOnCheckedChangeListener((g, id) -> prefs.setMusicApp(id == ytBtn.getId() ? "youtube" : "apple"));
        root.addView(musicGroup);
        root.addView(note("Plays songs when you say \"play …\". To use the other app just once, add "
                + "\"on YouTube Music\" or \"on Apple Music\"."));

        root.addView(section("Speech-to-text"));
        switchRow(root, "Use cloud speech-to-text", prefs.sttCloud(), v -> prefs.setSttCloud(v));
        root.addView(note("Offline Vosk works everywhere but mixes up digits. Cloud transcription is much "
                + "more accurate and is primed to write phone numbers as digits."));
        sttBaseField = editField(root, prefs.sttBase(), "Endpoint");
        sttKeyField = editField(root, prefs.sttKey(), "Speech-to-text API key");
        hideSecret(sttKeyField);
        sttModelField = editField(root, prefs.sttModel(), "Model");
        Button saveStt = button("Save speech settings");
        saveStt.setOnClickListener(v -> {
            prefs.setSttBase(sttBaseField.getText().toString());
            prefs.setSttKey(sttKeyField.getText().toString());
            prefs.setSttModel(sttModelField.getText().toString());
            Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show();
        });
        root.addView(saveStt);
        root.addView(note("Groq (free key at console.groq.com): https://api.groq.com/openai/v1, "
                + "model whisper-large-v3-turbo. OpenAI: https://api.openai.com/v1, "
                + "model gpt-4o-mini-transcribe."));

        root.addView(section("Offline voices"));
        voiceLabel = new TextView(this);
        voiceLabel.setTextSize(14);
        voiceLabel.setPadding(0, dp(6), 0, dp(6));
        voiceLabel.setText("Current: " + new VoiceStore(this).selected().label);
        root.addView(voiceLabel);
        Button chooseVoice = button("Choose voice");
        chooseVoice.setOnClickListener(v -> showVoiceChooser());
        root.addView(chooseVoice);
        root.addView(note("Import a voice: choose all three files below, then tap Import."));

        LinearLayout importForm = new LinearLayout(this);
        importForm.setOrientation(LinearLayout.VERTICAL);
        importForm.setBackground(Ui.round(chipBg(), dp(16)));
        importForm.setPadding(dp(12), dp(10), dp(12), dp(10));

        onnxCheck = checkView();
        onnxStatus = statusView();
        importForm.addView(importRow("1. Voice model (.onnx file)",
                "Pick the .onnx file — e.g. voice.onnx", onnxCheck, onnxStatus, this::pickVoiceModel));

        tokensCheck = checkView();
        tokensStatus = statusView();
        importForm.addView(importRow("2. Token list (tokens.txt file)",
                "Pick the tokens.txt that came with the model", tokensCheck, tokensStatus, this::pickVoiceTokens));

        espeakCheck = checkView();
        espeakStatus = statusView();
        importForm.addView(importRow("3. eSpeak data (folder)",
                "Open the espeak-ng-data folder, then tap Use this folder", espeakCheck, espeakStatus, this::pickVoiceEspeak));

        importVoiceButton = button("Import voice");
        importVoiceButton.setEnabled(false);
        importVoiceButton.setAlpha(0.5f);
        importVoiceButton.setOnClickListener(v -> startVoiceImport());
        LinearLayout.LayoutParams importLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        importLp.topMargin = dp(8);
        importForm.addView(importVoiceButton, importLp);
        root.addView(importForm);
        root.addView(note("Files are copied into app storage. Pronunciation uses the chosen eSpeak data. "
                + "Falls back to the phone voice if no model is loaded."));

        voiceListContainer = new LinearLayout(this);
        voiceListContainer.setOrientation(LinearLayout.VERTICAL);
        voiceListContainer.setPadding(0, dp(8), 0, 0);
        root.addView(voiceListContainer);
        refreshVoiceList();

        root.addView(section("Voice volume"));
        LinearLayout voiceVolumeRow = new LinearLayout(this);
        voiceVolumeRow.setOrientation(LinearLayout.HORIZONTAL);
        voiceVolumeRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        android.widget.SeekBar voiceVolumeBar = new android.widget.SeekBar(this);
        voiceVolumeBar.setMax(100);
        voiceVolumeBar.setProgress(Math.round(prefs.voiceVolume() * 100));
        LinearLayout.LayoutParams voiceBarLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        voiceVolumeRow.addView(voiceVolumeBar, voiceBarLp);
        TextView voiceVolumePct = new TextView(this);
        voiceVolumePct.setTextSize(13);
        voiceVolumePct.setText(Math.round(prefs.voiceVolume() * 100) + "%");
        voiceVolumePct.setPadding(dp(10), 0, 0, 0);
        voiceVolumeRow.addView(voiceVolumePct);
        voiceVolumeBar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(android.widget.SeekBar bar, int progress, boolean fromUser) {
                prefs.setVoiceVolume(progress / 100f);
                TtsManager.setVolume(progress / 100f);
                voiceVolumePct.setText(progress + "%");
            }

            @Override
            public void onStartTrackingTouch(android.widget.SeekBar bar) { }

            @Override
            public void onStopTrackingTouch(android.widget.SeekBar bar) { }
        });
        root.addView(voiceVolumeRow);
        root.addView(note("Loudness of the assistant's spoken replies. Independent of the media volume."));

        root.addView(section("Circle to Search (Gemini)"));
        geminiKeyField = editField(root, prefs.geminiKey(), "Gemini API key");
        hideSecret(geminiKeyField);
        Button saveGemini = button("Save Gemini key");
        saveGemini.setOnClickListener(v -> {
            prefs.setGeminiKey(geminiKeyField.getText().toString().trim());
            Toast.makeText(this, "Gemini key saved", Toast.LENGTH_SHORT).show();
        });
        root.addView(saveGemini);
        root.addView(note("Create a free key at aistudio.google.com. It is used only for the Circle "
                + "to Search image questions and stays on this phone."));

        root.addView(section("Voice match"));
        voiceState = row(root, "Learn my voice", "Train",
                () -> startActivity(new Intent(this, VoiceTrainActivity.class)));
        voiceSwitch = switchRow(root, "Only my voice keeps the mic open", prefs.voiceMatchOn(),
                v -> prefs.setVoiceMatchOn(v));
        root.addView(note("When on, other voices (a video on your computer, a TV, someone else talking) don't "
                + "keep the assistant listening after you've finished, and your voice can start it even when "
                + "it's quieter than the background. It never cuts out your words, and tapping the mic again "
                + "always finishes. Your voiceprint stays on this phone."));
        forgetVoice = button("Forget my voice");
        forgetVoice.setOnClickListener(v -> {
            VoiceMatch.saveVoiceprint(prefs, null);
            prefs.setVoiceMatchOn(false);
            prefs.setVoiceMatchSummary("");
            refreshVoice();
            Toast.makeText(this, "Voiceprint deleted", Toast.LENGTH_SHORT).show();
        });
        root.addView(forgetVoice);

        root.addView(section("Google Home"));
        homeState = row(root, "Smart-home control", "Connect",
                () -> HomeSetupActivity.start(this, null, true));
        root.addView(note("Lets the assistant switch and dim your Google Home lights and plugs in the "
                + "background (\"turn off the bedroom lights\"). Tap Connect, sign in, and pick the "
                + "devices to share. Tap it again any time to share more or fewer."));
        root.addView(note("First time: Google only lets this copy of the app in after it's registered "
                + "in your own Google Cloud project (free, about 10 minutes, nothing to install):"));
        root.addView(note("1. Open the Google Cloud console (button below), sign in with the Google account "
                + "your Google Home uses, and create a project (any name)."));
        root.addView(note("2. Google Auth Platform → Get started: any app name, your email, Audience: "
                + "External, your email as contact → Create. Then Audience → Test users → Add users: "
                + "add your own Gmail."));
        root.addView(note("3. Clients → Create client → Application type: Android. Paste the package name "
                + "and SHA-1 below (Copy buttons) → Create."));
        root.addView(note("4. Wait a few minutes, then tap Connect above and pick your devices. If Google "
                + "says access is blocked, the client isn't active yet or your Gmail isn't a test user."));
        String sha1 = signingSha1();
        copyRow(root, "Package name", getPackageName());
        copyRow(root, "SHA-1 certificate fingerprint", sha1);
        Button cloud = button("Open Google Cloud console");
        cloud.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW,
                        Uri.parse("https://console.cloud.google.com/auth/overview")));
            } catch (Exception e) {
                Toast.makeText(this, "Open console.cloud.google.com in a browser", Toast.LENGTH_LONG).show();
            }
        });
        root.addView(cloud);

        root.addView(section("Permissions"));
        micState = row(root, "Microphone", "Grant", this::askMic);
        overlayState = row(root, "Display over other apps", "Open", this::openOverlay);
        roleState = row(root, "Digital assistant app", "Choose", this::requestRole);
        callState = row(root, "Phone calls", "Grant", this::askCall);
        contactsState = row(root, "Contacts (call by name)", "Grant", this::askContacts);
        locationState = row(root, "Location", "Grant", this::askLocation);
        accessibilityState = row(root, "Playback automation", "Enable", this::openAccessibility);
        root.addView(note("Lets the assistant press Play in Apple Music after opening a song. "
                + "Enable \"DeepSeek Assist\" under Installed apps in Accessibility settings."));
        root.addView(note("The overlay permission is only needed for the floating \"Minimize\" pill. "
                + "The assistant sheet itself needs just the microphone."));

        root.addView(section("Behavior"));
        speakSwitch = switchRow(root, "Speak answers aloud", prefs.speak(), v -> prefs.setSpeak(v));
        thinkSwitch = switchRow(root, "Deep thinking (slower, smarter)", prefs.thinking(), v -> prefs.setThinking(v));
        switchRow(root, "GLaDOS-style voice and mannerisms", prefs.glados(), v -> prefs.setGlados(v));
        switchRow(root, "Robot voice filter", prefs.robotVoice(), v -> prefs.setRobotVoice(v));
        root.addView(note("Ring-modulated synthetic voice, generated on the phone. No external service."));
        root.addView(note("Calm, deadpan delivery with a lower, drier voice and a politely menacing tone."));

        switchRow(root, "Announce incoming texts", prefs.readSms(), v -> prefs.setReadSms(v));
        root.addView(note("Reads new texts aloud with the sender's name. When it's off, texts stay silent, "
                + "but you can still say \"reply\" to answer the last one."));

        switchRow(root, "Hands-free conversation", prefs.continuous(), v -> prefs.setContinuous(v));
        root.addView(note("After the answer finishes, the mic reopens with a chime so you can keep "
                + "talking without touching the screen."));

        switchRow(root, "Listen as soon as it opens", prefs.autoListen(), v -> prefs.setAutoListen(v));
        root.addView(note("Off by default: in a room with a TV, the assistant listens only after you tap the mic."));

        switchRow(root, "On-device speech (Vosk)", prefs.onDeviceStt(), v -> prefs.setOnDeviceStt(v));
        root.addView(note("Records inside the app and transcribes on the phone — no Google prompt and "
                + "no extra key. The 128 MB model is unpacked on first use."));

        switchRow(root, "Use Google voice input screen", prefs.voiceScreen(), v -> prefs.setVoiceScreen(v));
        root.addView(note("Vivo/OriginOS blocks in-app speech recognition, so this opens Google's "
                + "voice prompt instead. Turn it off to use the inline recognizer."));

        switchRow(root, "Continue in DeepSeek app", prefs.handoff(), v -> prefs.setHandoff(v));
        switchRow(root, "Send the whole thread", prefs.handoffFull(), v -> prefs.setHandoffFull(v));
        root.addView(note("The chip opens the DeepSeek app with your whole conversation — questions and "
                + "the assistant's answers — already in the composer, so DeepSeek continues with full "
                + "context and the thread ends up in your history there."));

        root.addView(section("Try it"));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button voice = button("Ask by voice");
        voice.setOnClickListener(v -> openAssist("voice"));
        Button type = button("Type instead");
        type.setOnClickListener(v -> openAssist("text"));
        row.addView(voice, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(type, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(row);

        root.addView(section("Key Mapper"));
        root.addView(note("In Key Mapper, add an action → Launch app shortcut → DeepSeek Assist → "
                + "\"Ask DeepSeek\". That opens the sheet instantly, listening.\n\n"
                + "Power user route: Key Mapper action → Intent → Activity, action "
                + "\"com.deepseek.assist.SHOW\", extra mode=voice, target "
                + "com.deepseek.assist/.AssistActivity.\n\n"
                + "You can also set this app as the system digital assistant, if your phone allows it."));

        root.addView(section("Conversation"));
        Button clear = button("Clear conversation");
        clear.setOnClickListener(v -> {
            Session.clear(this);
            Toast.makeText(this, "Cleared", Toast.LENGTH_SHORT).show();
        });
        root.addView(clear);

        TextView footer = new TextView(this);
        footer.setText("DeepSeek Assist 0.1 · model " + prefs.model()
                + "\nNot affiliated with Google Gemini.");
        footer.setTextSize(12);
        footer.setTextColor(muted());
        footer.setPadding(0, dp(26), 0, 0);
        root.addView(footer);

        setContentView(scroll);
    }





    private void refreshVoiceList() {
        if (voiceListContainer == null) return;
        voiceListContainer.removeAllViews();
        java.util.List<VoiceStore.Voice> voices = new VoiceStore(this).list();
        boolean any = false;
        for (VoiceStore.Voice voice : voices) {
            if (VoiceStore.BUNDLED.equals(voice.id)) continue;
            any = true;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(6), 0, dp(6));
            TextView name = new TextView(this);
            name.setText(voice.label);
            name.setTextSize(14);
            name.setTextColor(ink());
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            row.addView(name, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView rename = Ui.chip(this, "Rename", 0xFFFFFFFF, Ui.BRAND);
            rename.setTextSize(12);
            rename.setPadding(dp(10), dp(6), dp(10), dp(6));
            rename.setOnClickListener(v -> renameVoice(voice));
            row.addView(rename);
            TextView remove = Ui.chip(this, "Remove", 0xFFFFFFFF, 0xFFB3261E);
            remove.setTextSize(12);
            remove.setPadding(dp(10), dp(6), dp(10), dp(6));
            remove.setOnClickListener(v -> removeVoice(voice));
            LinearLayout.LayoutParams removeLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            removeLp.leftMargin = dp(8);
            row.addView(remove, removeLp);
            voiceListContainer.addView(row);
        }
        if (!any) {
            TextView none = new TextView(this);
            none.setText("No imported voices yet.");
            none.setTextSize(12);
            none.setTextColor(muted());
            voiceListContainer.addView(none);
        }
    }

    private void renameVoice(VoiceStore.Voice voice) {
        EditText input = new EditText(this);
        input.setText(voice.label);
        input.setSingleLine(true);
        new AlertDialog.Builder(this)
                .setTitle("Rename voice")
                .setView(input)
                .setPositiveButton("Save", (dialog, which) -> {
                    new VoiceStore(this).rename(voice.id, input.getText().toString());
                    refreshVoiceList();
                    updateVoiceLabel();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void removeVoice(VoiceStore.Voice voice) {
        new AlertDialog.Builder(this)
                .setTitle("Remove voice")
                .setMessage("Delete \"" + voice.label + "\"?")
                .setPositiveButton("Remove", (dialog, which) -> {
                    new VoiceStore(this).delete(voice.id);
                    TtsManager.get(this).reload();
                    refreshVoiceList();
                    updateVoiceLabel();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private boolean dark() {
        return (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }

    private int bg() {
        return dark() ? 0xFF0B0D12 : 0xFFFFFFFF;
    }

    private int ink() {
        return dark() ? 0xFFF2F4F8 : Ui.INK;
    }

    private int muted() {
        return dark() ? 0xFF9AA1AC : Ui.MUTED;
    }

    private int chipBg() {
        return dark() ? 0xFF1E222B : Ui.CHIP_BG;
    }

    private int softBg() {
        return dark() ? 0xFF1B2450 : 0xFFEDF1FF;
    }

    private TextView checkView() {
        TextView view = new TextView(this);
        view.setText("○");
        view.setTextSize(18);
        view.setTextColor(muted());
        view.setWidth(dp(28));
        view.setGravity(android.view.Gravity.CENTER);
        return view;
    }

    private TextView statusView() {
        TextView view = new TextView(this);
        view.setText("Not selected");
        view.setTextSize(12);
        view.setTextColor(muted());
        view.setSingleLine(true);
        view.setEllipsize(android.text.TextUtils.TruncateAt.END);
        return view;
    }

    private LinearLayout importRow(String title, String hint, TextView check, TextView status, Runnable choose) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(6), 0, dp(6));
        row.addView(check);
        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        TextView label = new TextView(this);
        label.setText(title);
        label.setTextSize(14);
        label.setTextColor(ink());
        text.addView(label);
        TextView hintView = new TextView(this);
        hintView.setText(hint);
        hintView.setTextSize(11);
        hintView.setTextColor(muted());
        hintView.setSingleLine(true);
        hintView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        text.addView(hintView);
        text.addView(status);
        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textLp.leftMargin = dp(4);
        row.addView(text, textLp);
        TextView chooseChip = Ui.chip(this, "Choose", 0xFFFFFFFF, Ui.BRAND);
        chooseChip.setTextSize(12);
        chooseChip.setPadding(dp(12), dp(6), dp(12), dp(6));
        chooseChip.setOnClickListener(v -> choose.run());
        row.addView(chooseChip);
        return row;
    }

    private String fileName(Uri uri) {
        try (android.database.Cursor cursor = getContentResolver().query(uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                if (index >= 0) {
                    String name = cursor.getString(index);
                    if (name != null && !name.isEmpty()) return name;
                }
            }
        } catch (Throwable ignored) {
        }
        String last = uri.getLastPathSegment();
        return last == null ? "Selected" : last;
    }

    private void refreshImport() {
        boolean ready = importOnnx != null && importTokens != null && importEspeak != null;
        if (importVoiceButton != null) {
            importVoiceButton.setEnabled(ready);
            importVoiceButton.setAlpha(ready ? 1f : 0.5f);
        }
    }

    private void startVoiceImport() {
        if (importOnnx == null || importTokens == null || importEspeak == null) return;
        final Uri onnx = importOnnx;
        final Uri tokens = importTokens;
        final Uri espeak = importEspeak;
        Toast.makeText(this, "Importing voice…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                VoiceStore store = new VoiceStore(this);
                String id = store.importModel(onnx);
                store.importTokens(tokens, id);
                store.importEspeak(espeak, id);
                store.select(id);
                TtsManager.get(this).reload();
                runOnUiThread(() -> {
                    importOnnx = null;
                    importTokens = null;
                    importEspeak = null;
                    onnxStatus.setText("Not selected");
                    tokensStatus.setText("Not selected");
                    espeakStatus.setText("Not selected");
                    onnxCheck.setText("○");
                    tokensCheck.setText("○");
                    espeakCheck.setText("○");
                    onnxCheck.setTextColor(muted());
                    tokensCheck.setTextColor(muted());
                    espeakCheck.setTextColor(muted());
                    refreshImport();
                    refreshVoiceList();
                    updateVoiceLabel();
                    Toast.makeText(this, "Voice imported", Toast.LENGTH_SHORT).show();
                });
            } catch (Throwable t) {
                runOnUiThread(() -> Toast.makeText(this,
                        "Import failed: " + t.getMessage(), Toast.LENGTH_LONG).show());
            }
        }, "voice-import").start();
    }

    private void publishShortcuts() {
        if (android.os.Build.VERSION.SDK_INT < 25) return;
        try {
            ShortcutManager manager = getSystemService(ShortcutManager.class);
            if (manager == null) return;
            Intent voice = new Intent(this, AssistActivity.class)
                    .setAction("com.deepseek.assist.SHOW")
                    .putExtra("mode", "voice")
                    .putExtra("intro", true);
            manager.pushDynamicShortcut(new ShortcutInfo.Builder(this, "ask_voice_dynamic")
                    .setShortLabel("Ask DeepSeek")
                    .setLongLabel("Open DeepSeek Assist and listen")
                    .setIcon(Icon.createWithResource(this, R.drawable.ic_spark_brand))
                    .setIntent(voice)
                    .build());
            Intent type = new Intent(this, AssistActivity.class)
                    .setAction("com.deepseek.assist.SHOW")
                    .putExtra("mode", "text")
                    .putExtra("intro", true);
            manager.pushDynamicShortcut(new ShortcutInfo.Builder(this, "ask_type_dynamic")
                    .setShortLabel("Type to DeepSeek")
                    .setLongLabel("Open DeepSeek Assist with the keyboard")
                    .setIcon(Icon.createWithResource(this, R.drawable.ic_spark_brand))
                    .setIntent(type)
                    .build());
        } catch (Throwable ignored) {
        }
    }

    private void pickVoiceModel() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        startActivityForResult(intent, 301);
    }

    private void pickVoiceTokens() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        startActivityForResult(intent, 302);
    }

    private void pickVoiceEspeak() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivityForResult(intent, 303);
    }

    private void showVoiceChooser() {
        VoiceStore store = new VoiceStore(this);
        java.util.List<VoiceStore.Voice> voices = store.list();
        CharSequence[] labels = new CharSequence[voices.size()];
        for (int i = 0; i < voices.size(); i++) labels[i] = voices.get(i).label;
        new AlertDialog.Builder(this)
                .setTitle("Voice")
                .setItems(labels, (dialog, which) -> {
                    store.select(voices.get(which).id);
                    TtsManager.get(this).reload();
                    updateVoiceLabel();
                    Toast.makeText(this, "Voice: " + voices.get(which).label, Toast.LENGTH_SHORT).show();
                })
                .show();
    }

    private void updateVoiceLabel() {
        if (voiceLabel != null) {
            voiceLabel.setText("Current: " + new VoiceStore(this).selected().label);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        if (requestCode == 301) {
            importOnnx = data.getData();
            onnxStatus.setText(fileName(importOnnx));
            onnxCheck.setText("✓");
            onnxCheck.setTextColor(0xFF22C55E);
            refreshImport();
        } else if (requestCode == 302) {
            importTokens = data.getData();
            tokensStatus.setText(fileName(importTokens));
            tokensCheck.setText("✓");
            tokensCheck.setTextColor(0xFF22C55E);
            refreshImport();
        } else if (requestCode == 303) {
            importEspeak = data.getData();
            espeakStatus.setText("Folder selected");
            espeakCheck.setText("✓");
            espeakCheck.setTextColor(0xFF22C55E);
            refreshImport();
        }
    }

    /** API keys show as dots, like the DeepSeek key, so they aren't on screen when the phone is shared. */
    private static void hideSecret(EditText e) {
        e.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
    }

    /** Label, value, and a Copy button (for values the user has to type into Google Cloud). */
    private void copyRow(LinearLayout parent, String label, String value) {
        LinearLayout line = new LinearLayout(this);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setPadding(0, dp(10), 0, 0);
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView name = new TextView(this);
        name.setText(label);
        name.setTextSize(13);
        name.setTextColor(muted());
        texts.addView(name);
        TextView v = new TextView(this);
        v.setText(value);
        v.setTextSize(14);
        v.setTextColor(ink());
        v.setTypeface(android.graphics.Typeface.MONOSPACE);
        v.setTextIsSelectable(true);
        texts.addView(v);
        line.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button b = new Button(this);
        b.setText("Copy");
        b.setAllCaps(false);
        b.setTextSize(13);
        b.setTextColor(Ui.BRAND);
        b.setBackground(Ui.round(softBg(), dp(14)));
        b.setOnClickListener(x -> {
            android.content.ClipboardManager cm =
                    (android.content.ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText(label, value));
            Toast.makeText(this, label + " copied", Toast.LENGTH_SHORT).show();
        });
        line.addView(b);
        parent.addView(line);
    }

    /** SHA-1 of the certificate this installed copy is signed with, as Google Cloud wants it. */
    private String signingSha1() {
        try {
            android.content.pm.PackageInfo info = getPackageManager().getPackageInfo(getPackageName(),
                    PackageManager.GET_SIGNING_CERTIFICATES);
            android.content.pm.Signature[] signers = info.signingInfo.getApkContentsSigners();
            byte[] d = java.security.MessageDigest.getInstance("SHA-1").digest(signers[0].toByteArray());
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < d.length; i++) {
                if (i > 0) sb.append(':');
                sb.append(String.format(java.util.Locale.US, "%02X", d[i]));
            }
            return sb.toString();
        } catch (Exception e) {
            return "unavailable";
        }
    }

    /** Voice match row: trained or not, and whether the switch can be used. */
    private void refreshVoice() {
        if (voiceState == null) return;
        boolean trained = VoiceMatch.voiceprint(prefs) != null;
        String summary = trained ? prefs.voiceMatchSummary() : "";
        voiceState.setText(trained ? (summary.isEmpty() ? "Trained" : summary) : "Not trained yet");
        voiceState.setTextColor(trained ? 0xFF1B8E3C : muted());
        voiceSwitch.setEnabled(trained);
        voiceSwitch.setChecked(prefs.voiceMatchOn());
        voiceSwitch.setAlpha(trained ? 1f : 0.5f);
        forgetVoice.setVisibility(trained ? View.VISIBLE : View.GONE);
        // The action button on the row says Retrain once trained.
        ViewGroup line = (ViewGroup) voiceState.getParent().getParent();
        View action = line.getChildAt(line.getChildCount() - 1);
        if (action instanceof Button) ((Button) action).setText(trained ? "Retrain" : "Train");
    }

    /** Checks the Google Home connection off the UI thread and shows it on the settings row. */
    private void refreshHome() {
        if (homeState == null) return;
        homeState.setText("Checking…");
        homeState.setTextColor(muted());
        new Thread(() -> {
            String perm = HomeApi.permission(this);
            String text;
            int color;
            if ("granted".equals(perm)) {
                int switchable = 0;
                java.util.List<HomeApi.Dev> devs = HomeApi.devices(this);
                for (HomeApi.Dev d : devs) {
                    if (d.switchable) switchable++;
                }
                text = "Connected · " + devs.size() + (devs.size() == 1 ? " device, " : " devices, ")
                        + switchable + " can be switched";
                color = 0xFF1B8E3C;
            } else if ("not_granted".equals(perm)) {
                text = "Not connected";
                color = 0xFFB3261E;
            } else {
                text = "Unavailable (" + perm.replaceFirst("^error: ", "") + "). Update Google Play services.";
                color = 0xFFB3261E;
            }
            runOnUiThread(() -> {
                homeState.setText(text);
                homeState.setTextColor(color);
            });
        }, "home-status").start();
    }

    private TextView section(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(13);
        t.setLetterSpacing(0.1f);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setTextColor(muted());
        t.setPadding(0, dp(24), 0, dp(10));
        return t;
    }

    private TextView note(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(13);
        t.setTextColor(muted());
        t.setLineSpacing(dp(3), 1f);
        t.setPadding(0, dp(8), 0, 0);
        return t;
    }

    private EditText editField(LinearLayout parent, String value, String hint) {
        EditText e = new EditText(this);
        e.setText(value);
        e.setHint(hint);
        e.setTextSize(14);
        e.setSingleLine(true);
        e.setBackground(Ui.round(chipBg(), dp(14)));
        e.setTextColor(ink());
        e.setHintTextColor(muted());
        e.setPadding(dp(14), dp(10), dp(14), dp(10));
        parent.addView(e);
        return e;
    }

    private Button button(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(15);
        b.setTextColor(0xFFFFFFFF);
        b.setBackground(Ui.round(Ui.BRAND, dp(16)));
        b.setPadding(dp(18), dp(10), dp(18), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        b.setLayoutParams(lp);
        return b;
    }

    private TextView row(LinearLayout parent, String label, String action, Runnable onClick) {
        LinearLayout line = new LinearLayout(this);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setPadding(0, dp(8), 0, dp(8));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView name = new TextView(this);
        name.setText(label);
        name.setTextSize(16);
        name.setTextColor(ink());
        texts.addView(name);
        TextView state = new TextView(this);
        state.setTextSize(13);
        state.setTextColor(muted());
        texts.addView(state);
        line.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button b = new Button(this);
        b.setText(action);
        b.setAllCaps(false);
        b.setTextSize(13);
        b.setTextColor(Ui.BRAND);
        b.setBackground(Ui.round(softBg(), dp(14)));
        b.setOnClickListener(v -> onClick.run());
        line.addView(b);

        parent.addView(line);
        return state;
    }

    private Switch switchRow(LinearLayout parent, String label, boolean value,
                             java.util.function.Consumer<Boolean> onChange) {
        Switch s = new Switch(this);
        s.setText(label);
        s.setTextSize(16);
        s.setTextColor(ink());
        s.setChecked(value);
        s.setPadding(0, dp(8), 0, dp(8));
        s.setOnCheckedChangeListener((v, checked) -> onChange.accept(checked));
        parent.addView(s);
        return s;
    }

    private void refresh() {
        boolean mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        micState.setText(mic ? "Granted" : "Not granted");
        micState.setTextColor(mic ? 0xFF1B8E3C : 0xFFB3261E);

        boolean overlay = Settings.canDrawOverlays(this);
        overlayState.setText(overlay ? "Allowed" : "Not allowed");
        overlayState.setTextColor(overlay ? 0xFF1B8E3C : 0xFFB3261E);

        boolean held = false;
        if (Build.VERSION.SDK_INT >= 29) {
            RoleManager rm = (RoleManager) getSystemService(Context.ROLE_SERVICE);
            held = rm != null && rm.isRoleHeld(RoleManager.ROLE_ASSISTANT);
        }
        roleState.setText(held ? "This app is the assistant" : "Not set");
        roleState.setTextColor(held ? 0xFF1B8E3C : muted());

        boolean call = checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED;
        callState.setText(call ? "Granted" : "Not granted");
        callState.setTextColor(call ? 0xFF1B8E3C : 0xFFB3261E);

        boolean contacts = checkSelfPermission(Manifest.permission.READ_CONTACTS)
                == PackageManager.PERMISSION_GRANTED;
        contactsState.setText(contacts ? "Granted" : "Not granted");
        contactsState.setTextColor(contacts ? 0xFF1B8E3C : 0xFFB3261E);

        boolean loc = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
        locationState.setText(loc ? "Granted" : "Not granted");
        locationState.setTextColor(loc ? 0xFF1B8E3C : 0xFFB3261E);

        boolean acc = isAccessibilityEnabled();
        accessibilityState.setText(acc ? "Enabled" : "Not enabled");
        accessibilityState.setTextColor(acc ? 0xFF1B8E3C : muted());
    }

    private void askLocation() {
        requestPermissions(new String[]{
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION}, 24);
    }

    private boolean isAccessibilityEnabled() {
        String enabled = Settings.Secure.getString(getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (enabled == null) return false;
        String me = getPackageName() + "/" + PlaybackService.class.getName();
        return enabled.contains(me);
    }

    private void openAccessibility() {
        try {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        } catch (Exception e) {
            Toast.makeText(this, "Open Settings > Accessibility", Toast.LENGTH_LONG).show();
        }
    }

    private void askCall() {
        requestPermissions(new String[]{Manifest.permission.CALL_PHONE}, 22);
    }

    private void askContacts() {
        requestPermissions(new String[]{Manifest.permission.READ_CONTACTS}, 23);
    }

    private void askMic() {
        requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 21);
    }

    private void openOverlay() {
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
            Toast.makeText(this, "Open Settings → Apps → Special access", Toast.LENGTH_LONG).show();
        }
    }

    private void requestRole() {
        if (Build.VERSION.SDK_INT >= 29) {
            RoleManager rm = (RoleManager) getSystemService(Context.ROLE_SERVICE);
            if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_ASSISTANT)
                    && !rm.isRoleHeld(RoleManager.ROLE_ASSISTANT)) {
                try {
                    startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT), 31);
                    return;
                } catch (Exception ignored) {
                }
            }
        }
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS));
        } catch (Exception e) {
            Toast.makeText(this, "Settings → Apps → Default apps", Toast.LENGTH_LONG).show();
        }
    }

    private void openAssist(String mode) {
        Intent i = new Intent(this, AssistActivity.class);
        i.setAction("com.deepseek.assist.SHOW");
        i.putExtra("mode", mode);
        startActivity(i);
    }

    private int dp(float v) {
        return Ui.dp(this, v);
    }
}
