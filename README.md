# DeepSeek Assist (Android)

A GLaDOS-style voice assistant for Android, backed by the DeepSeek API.

**Download the prebuilt app:** [Releases](https://github.com/JacksonJones2003/deepseek-assist/releases/latest) — the APK includes the speech models.

Trigger it from a key (Key Mapper), the assistant gesture, a shortcut, or the floating pill it leaves behind when minimized. The spoken wake word is **“Gladys”**.

The release APK is complete; the large speech-model assets are not tracked in git. To build from source, place the required models under `android/assets/` and run `cd android && ./build.sh`.

---

## Screenshots (API 36 emulator)

| Setup | The sheet over the launcher |
|---|---|
| ![Setup](screenshots/setup.jpg) | ![Sheet](screenshots/sheet.jpg) |

| Answer with a tappable app action | Minimized floating pill |
|---|---|
| ![Answer](screenshots/answer-and-action.jpg) | ![Pill](screenshots/pill.jpg) |

Handoff chip on the phone: ![Handoff](screenshots/handoff.jpg)

---

## 1. What the reference video actually does

The recording is a 45-second demo of the Gemini assistant surface on a Vivo phone.
Broken down by state:

| Time | What happens | Android mechanism behind it |
|---|---|---|
| 0:08 | "Ask Gemini" pill slides up from the bottom over the launcher; a "Share screen with Live" chip appears | Assistant activity with a translucent, bottom-anchored window |
| 0:10–0:15 | User speaks; dots animate; sheet expands with "Hey Jackson! How can I help you today?", Minimize chip, pause button | `SpeechRecognizer` partial results + streaming text update |
| 0:15–0:17 | Full answer card with feedback icons and disclaimer | Assistant UI rendering a message |
| 0:17 | Tapping the answer opens the full Gemini app with the same conversation | Activity expansion into the full app, shared conversation store |
| 0:20–0:26 | Sheet dismissed back to launcher; pill returns behind the dock | Translucent activity finishing; overlay pill remains |
| 0:29 | "Searching the web" status appears inside the sheet | Tool call / grounding step before generation |
| 0:32–0:39 | Rich weather card (tabs, hourly strip) appears inline; spoken summary underneath with a mute button | Structured card rendering + TTS |
| 0:41–0:45 | Tapping the card opens the full app again | Deep link / intent into the full experience |

The important architectural read: **it is not one window.** It is a transparent activity
(the expanded sheet, which owns the microphone) plus a small overlay window (the minimized
pill, which can float over other apps), both driven by a shared conversation.

---

## 2. What this MVP implements

| Capability | Status |
|---|---|
| Assistant surface over the current app (translucent bottom sheet) | Done |
| Registered `ACTION_ASSIST` / `ACTION_VOICE_COMMAND` target + role request | Done |
| Key Mapper trigger (static shortcut + explicit intent + broadcast) | Done |
| Streaming speech-to-text with partial results | Done |
| DeepSeek chat with SSE streaming | Done |
| Tool calls: `open_app`, `open_url`, `web_search`, `get_time` | Done |
| Tappable "Open <app>" / "Open link" buttons in the answer | Done |
| Sentence-by-sentence TTS while the answer streams | Done |
| Minimize → floating pill (overlay), tap to reopen | Done |
| "Continue in DeepSeek" chip → sends the whole thread into the official app, so history lives there | Done |
| Media control (play/pause/next/previous) via media keys | Done |
| "Play <song>" search-handoff to Apple Music | Done |
| Timers and alarms via the system clock app | Done |
| Calls by contact name or number (direct `ACTION_CALL`) | Done |
| Conversation persistence across sheet opens | Done |
| Rich cards (weather / search / link preview) | Not yet — phase 2 |
| "Continue in full app" chat screen | Not yet — phase 2 |
| Screen context ("Share screen with Live") | Not yet — phase 3 |
| Always-listening / hotword | Deliberately not included |

---

## 3. Build & install

Requirements: Android SDK platform 36 + build-tools 36.0.0, Gradle 9 (Homebrew; the build uses AGP 9.5 + Kotlin 2.4),
JDK 17, `adb`.

```bash
cd deepseek-assist/android
./build.sh                 # builds build/DeepSeekAssist.apk
./build.sh <device-serial> # optionally installs it
```

Manual install:

```bash
adb install -r build/DeepSeekAssist.apk
```

The APK is debug-signed, ~880 MB (the Vosk and Parakeet speech models are bundled), minSdk 26, targetSdk 36.

---

## 4. First-run setup (3 minutes)

1. Open **DeepSeek Assist** from the launcher.
2. Paste a DeepSeek API key (`platform.deepseek.com` → API keys) and tap **Save key**.
3. Tap **Microphone → Grant**.
4. Optional, for the floating pill: **Display over other apps → Open**, enable it.
5. Optional: **Digital assistant app → Choose** and pick DeepSeek Assist. On many OEM
   ROMs (including OriginOS) this entry is missing or locked to the vendor assistant —
   the Key Mapper trigger below always works regardless.

---

## 5. Triggers

### Key Mapper (the no-hotword path)

1. Key Mapper → **Add key map** → choose your side key / volume key / floating button.
2. Action → **Launch app shortcut** → **DeepSeek Assist** → **Ask DeepSeek**.
   This opens the sheet already listening.
3. Alternative: Action → **Intent** → **Activity**, action `com.deepseek.assist.SHOW`,
   component `com.deepseek.assist/.AssistActivity`, extra `mode=voice`.

If Key Mapper cannot launch it on OriginOS, enable for Key Mapper:
"Display pop-up windows while running in the background" (the same workaround Key Mapper
documents for Xiaomi).

### adb / Tasker

```bash
# Open the sheet, listening
adb shell am start -a com.deepseek.assist.SHOW \
  -n com.deepseek.assist/.AssistActivity --es mode voice

# Same via broadcast (Tasker, Key Mapper "Broadcast" action)
adb shell am broadcast -a com.deepseek.assist.TRIGGER \
  -n com.deepseek.assist/.TriggerReceiver
```

### Assistant gesture

If the app is selected as the digital assistant, long-press home / the assistant gesture
starts `AssistActivity` with `ACTION_ASSIST`; the app auto-starts listening.

---

## 6. How it is put together

```
                 ┌──────────────────────────────────────────────┐
 Key Mapper ───▶ │ AssistActivity (translucent, bottom sheet)   │
 assistant  ───▶ │  · SpeechInput (partial STT)                 │
 shortcut   ───▶ │  · DeepSeekClient (SSE + tool loop)          │
 broadcast  ───▶ │  · Tts (sentence chunking)                   │
                 │  · chips that launch intents                 │
                 └───────────────┬──────────────────────────────┘
                                 │ Minimize
                                 ▼
                 ┌──────────────────────────────────────────────┐
                 │ PillService (FGS + TYPE_APPLICATION_OVERLAY) │
                 │  · draggable "Ask DeepSeek" pill              │
                 │  · tapping it reopens AssistActivity          │
                 └──────────────────────────────────────────────┘
```

Key files:

| File | Role |
|---|---|
| `AssistActivity.java` | The sheet: UI state machine, mic, streaming render, TTS, chips |
| `DeepSeekClient.java` | `/chat/completions` SSE parsing, tool loop, cancellation |
| `Tools.java` | App/URL/search actions and action chips |
| `SpeechInput.java` | `SpeechRecognizer` wrapper, partials, on-device recognizer |
| `Tts.java` | Sentence-chunked speech |
| `PillService.java` | Overlay pill + foreground service |
| `Session.java` | Persisted conversation |
| `MainActivity.java` | Setup, permissions, role request |
| `TriggerReceiver.java` | Broadcast trigger |

### Why a translucent activity (and not only an overlay)

- The expanded sheet must own the microphone. An activity is unambiguously foreground,
  so `RECORD_AUDIO` is allowed and `SpeechRecognizer` works without the while-in-use
  restrictions that apply to background apps.
- The minimized pill is an overlay window. Android exempts apps holding
  `SYSTEM_ALERT_WINDOW` from background-activity-start restrictions, which is exactly
  what lets the pill reopen the sheet over another app.
  (Verified in AOSP `BackgroundActivityStartController`: "SYSTEM_ALERT_WINDOW permission
  is granted" is a background-activity-start exemption.)
- Android 15 narrows the *foreground-service* exemption to apps with a visible overlay
  window; this app starts the service from the foreground activity, so the restriction
  does not bite.

### Using the Harness account token instead of an API key

If this app runs next to DeepSeek Harness on the same machine, you can authenticate with
the harness's own account token instead of a platform API key. The harness sends that
token to `api.deepseek.com` in the `x-dsh-auth-token` header; the app does the same when
the stored key looks like a harness token (64 characters, no `sk-` prefix) or when
**Use DeepSeek Harness token** is switched on. A normal `sk-...` key still uses
`Authorization: Bearer`.

Copy the token on the Mac:

```bash
awk '/deepseek-account-platform\/default:/{f=1} f&&/token:/{print $2; exit}' \
  ~/.dsh/.credentials.yaml
```

Paste it into the app's key field. No platform key or separate billing is involved — it
uses the same account and quota as the harness.

Two caveats: the harness can rotate this token (a 401 then reads "Harness token rejected",
so copy a fresh one), and it is an account credential, not an API key — treat it like a
password and only use it on your own device.

### Handoff to the official DeepSeek app

After each answer the sheet shows an outlined **Continue in DeepSeek** chip (two toggles in
Settings: "Continue in DeepSeek app" and "Send the whole thread"). It starts
`ACTION_PROCESS_TEXT` on `com.deepseek.chat/.ShareProxyActivity`, which the app handles by
opening a new chat with text already in the composer:

```
I'm continuing a conversation I had in DeepSeek Assist (a voice assistant on my phone).
Use this context and continue from my last message below.

User: what's the weather outside?
Assistant: It is currently sunny and 62°F in Texas with northwest winds at 6 mph.

User: and tomorrow?
Assistant: ...

Continue from here.
```

Tap send and DeepSeek continues with the full context; the thread becomes part of your
normal DeepSeek history. The transcript keeps the newest turns up to 6,000 characters.

**It lands as one message, not as separate bubbles.** The app has no import API — the only
doors are `PROCESS_TEXT` and `ACTION_SEND`, and anything they deliver is text in the
composer, which the app then sends as a user message. There is no way to insert assistant
turns without modifying the app itself. Both intents also **insert at the cursor**, so if
DeepSeek already holds a draft the transcript is appended to it; clear the draft first for
a pristine chat. `dpsk://chat/new?q=...` ignores the parameter entirely.

### Device actions

| Tool | What it does |
|---|---|
| `media_control` | Dispatches play/pause/next/previous media keys; controls whatever player is active, including Apple Music |
| `play_music` | Plays a song in Apple Music or YouTube Music (settings choice, or "on YouTube Music"). Picks the right artist's album track via YouTube Music's song search (most-played title match), plays in the background when the player is running, asks to unlock first when locked and the app must open |
| `music_queue` | "Play X next", "add X to the queue", "what's in the queue", "remove X from the queue", "clear the queue". The assistant keeps the queue (`MusicQueue`) and starts the next queued song when the current one ends or on "skip" |
| `set_timer` | `AlarmClock.ACTION_SET_TIMER` with `EXTRA_SKIP_UI` |
| `set_alarm` | `AlarmClock.ACTION_SET_ALARM`, 24-hour time, skip UI |
| `call` | Resolves a contact via `ContactsContract` (or a number) and starts `ACTION_CALL`, falling back to the dialer without `CALL_PHONE` |

Permissions: `com.android.alarm.permission.SET_ALARM`, `CALL_PHONE`, `READ_CONTACTS`
(the latter two are runtime grants in the setup screen).

### Speech-to-text accuracy

The bundled Vosk model is the larger English 0.22-lgraph model (128 MB), offline. It is
much better than the small model but can still confuse digit pairs ("two" vs "to").
Two mitigations are built in:

1. **Digit repair** (`Numbers.normalize`): runs totalling 7+ digits are rewritten, so
   "call eight seven seven three four two seven two seven oh" becomes
   "call 877-342-7270". Ordinary sentences are left untouched.
2. **Optional cloud STT**: Settings → Speech-to-text accepts an OpenAI-compatible
   `/audio/transcriptions` endpoint (Groq `https://api.groq.com/openai/v1` with
   `whisper-large-v3-turbo`, or OpenAI `https://api.openai.com/v1` with
   `gpt-4o-mini-transcribe`). Recordings are uploaded with a prompt that primes phone
   numbers and names, which is markedly better than the offline model. Audio leaves the
   device only when this is enabled.

**On-device fallback (no server, no account).** The APK bundles NVIDIA Parakeet TDT 0.6B v2
(int8, `assets/asr/`, stored uncompressed via `aapt2 -0 onnx`) running in sherpa-onnx
(`LocalAsr.java`). It is used when no cloud key is set, when the endpoint is unreachable, and
when a cloud request fails, in which case the *same* recording is re-transcribed on the phone,
so you never repeat yourself. On the Dimensity 9500 it decodes 7 s of speech in ~0.9 s; loading
the model takes ~7 s once per process, so the sheet preloads it when it will be needed (no key
or no validated network). Vosk is now only the wake-word listener and a last resort.

Test hook: push a 16 kHz mono WAV to `Android/data/com.deepseek.assist/files/asr-test.wav`,
then `adb shell am broadcast -n com.deepseek.assist/.TriggerReceiver -a com.deepseek.assist.ASR_TEST`
and read the `AsrTest` log tag.

### Speech capture and noise

Recording happens in-app with the `VOICE_RECOGNITION` source (the path Android tunes for
speech recognisers) and **no** noise suppressor or AGC for cloud STT, since their artifacts
hurt Whisper more than room noise does. Capture uses an adaptive two-level gate (onset needs
two loud 100 ms frames; quieter syllables keep it open), 1 s of pre-roll, 1.4 s of trailing
silence and a 20 s cap. Audio during the "listening" chime is discarded so the chime can't
start a capture. Whisper requests send `language=en`, `temperature=0` and an example-speech
prompt (plus the assistant's last question when you're answering one), and common silence
hallucinations ("Thank you.", "you") are dropped for very short captures.

Voice is **hands-free once started**: tap the mic once, talk, and after the answer has
been spoken the app plays a short chime and reopens the microphone so you can reply
without touching the screen. Tapping the mic while it is listening ends the loop.
"Hands-free conversation" is on in Settings; "Listen as soon as it opens" is off, so a TV
in the room can't start a session on its own.

### DeepSeek specifics

- Model: `deepseek-flash` (vision-capable, fast, cheap). `deepseek-v4-pro` is available
  by changing `Prefs.model()`, but has no vision.
- Thinking is **disabled by default** for voice latency; the "Deep thinking" switch
  enables it with `reasoning_effort: low`.
- When thinking is on and tools are sent, `reasoning_content` is persisted with each
  assistant turn because the API requires it to be passed back.
- Web answers use the dedicated Search API (`POST /v1/tools/search`), which is what the
  "Searching the web…" status corresponds to.
- Tool calls follow the OpenAI-compatible schema; the loop allows up to 4 hops.

### Google Home (smart_home)

"Turn off bedroom lights", "dim the lamps to 30%", "what lights are on?" run headlessly through
Google's **Home APIs** (Play services), with no app opening and the screen able to stay off.

- `AssistActivity.smartHomeArgs` parses common phrasings; anything else reaches the model's
  `smart_home` tool. `HomeMatch` resolves names ("bedroom lights" = every light in the Bedroom),
  `HomeControl` decides and words the reply, `HomeApi.kt` talks to the SDK.
- First use opens Google's consent screen (`HomeSetupActivity.kt`) where you pick the devices to
  share; the waiting request then runs. Say "reconnect Google Home" to share more devices later.
- The SDK isn't on public Maven: it lives in `android/libs/home-sdk-repo` (from
  `home.android.sdk_1_11_1.zip`, Google Home Developers). Access needs the Google Cloud project
  `deepseek-assist` (OAuth consent screen in testing mode with your account as a test user, plus an
  Android OAuth client for `com.deepseek.assist` and the debug key's SHA-1). Signing the APK with
  a different key needs a new client.
- adb test hooks: `am broadcast -n com.deepseek.assist/.TriggerReceiver -a com.deepseek.assist.HOME_TEST --es q "turn off bedroom lights"`.
- Giving the app to someone else: build their own copy with `./build.sh --for NAME` and send
  them [GIVING-IT-TO-SOMEONE.md](GIVING-IT-TO-SOMEONE.md). That copy has its own signing key, so
  they register it in their own Google Cloud project (the app's settings show the package name
  and SHA-1 with Copy buttons). It leaves out the adb test hooks and the Harness login, so it's
  fully independent of your accounts.

---

## 7. Constraints and known issues

- **No hotword.** Deliberate. A key press is the trigger, like the user asked.
- **OEM assistant lock-in.** OriginOS may not expose a third-party assistant selector;
  Key Mapper is the reliable path. The app also exposes a static shortcut, so Key Mapper
  does not need root/Shizuku.
- **Speech recognition availability.** `SpeechRecognizer` depends on a recognition
  service on the device (usually the Google app). The app tries the on-device recognizer
  first (API 31+) and falls back to the network recognizer. On Vivo/OriginOS the
  recognition *service* runs as a background app and the system audio policy rejects its
  microphone access — the mic indicator lights up but only silence reaches the recognizer.
  The app therefore defaults to Google's foreground voice prompt on Vivo (`Settings →
  "Use Google voice input screen"`), which records normally; the transcript comes back
  into the sheet. Turn the switch off on other devices.
- **Tested on an emulator and on a Vivo foldable (V2545A).** Emulator (API 36 arm64):
  setup UI, sheet rendering, IME insets, 401 handling, mock-SSE streaming, tool call →
  "Open YouTube" chip → intent launch, minimize → overlay pill → reopen, role
  registration. Phone: install, sheet width cap on the inner display, and the
  "Continue in DeepSeek" chip → DeepSeek opens a new chat with the question prefilled.
  Not exercised: real speech recognition (the emulator lacks the en-US recognizer),
  audible TTS, and live DeepSeek generation with a real key.
- **Rich cards are plain text for now.** The weather card in the video is a custom view
  fed by a weather provider; phase 2 adds card types.
- **Battery/latency.** First audio typically starts after STT finalization + first model
  sentence; use `deepseek-flash` and non-thinking mode for the snappiest feel.

---

## 8. Roadmap

**Phase 2 — parity polish**
- Rich answer cards: weather (Open-Meteo), search results, link preview.
- "Continue in app" full chat activity sharing `Session`.
- Markdown-lite rendering (bold, code, lists) instead of plain text.
- Barge-in: pause TTS when the user starts speaking (needs echo-aware VAD or a tap).
- Quick Settings tile + app widget.

**Phase 3 — Gemini Live parity**
- "Share screen": `MediaProjection` screenshot → `deepseek-flash` vision (one tap consent).
- Screen context without screenshots: `AssistStructure` when launched as the assistant.
- Continuous conversation mode with server VAD-style turn detection.
- Optional on-device hotword (openWakeWord / Porcupine) if a key press ever feels slow.
