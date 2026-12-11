# DeepSeek Assist 1.0

A GLaDOS-style voice assistant for Android, backed by the DeepSeek API.

## Download

**DeepSeekAssist-1.0.0.apk** (Android 8.0+, arm64)

## Install

1. Download the APK and allow installing from this source.
2. Open **DeepSeek Assist**.
3. Add your own keys — nothing is shared and no account is bundled:
   - **DeepSeek API key** (required): platform.deepseek.com
   - **Groq speech key** (recommended): console.groq.com — address `https://api.groq.com/openai/v1`, model `whisper-large-v3-turbo`
   - **Gemini key** (optional, Circle to Search): aistudio.google.com
4. Grant Microphone, then enable the permissions/features you want:
   display over other apps, calls, contacts, location, and **Playback automation** (Accessibility).
5. Trigger it from Key Mapper, the assistant gesture, a shortcut, or the floating pill it leaves when minimized.

## Highlights in 1.0

- Wake word **“Gladys”**; GLaDOS persona; voice replies
- DeepSeek chat with tools and tappable actions
- Apple Music playback by voice (with the included Morphe/Origin Island patch)
- Calls with a 4-second **Cancel call** countdown, screen-off and pocket guards
- Speakerphone calls, contact-name dialing
- Alarms and timers through Google Clock
- Open installed apps by name
- Volume, brightness, vibrate/ringer, flashlight, Do Not Disturb
- “Turn off the display/screen” and lock-screen commands
- Circle to Search (Gemini vision) and screen-aware follow-ups
- Google Home smart-device control (optional; use your own Google Cloud project)

## Notes

- **Google Home:** this build is signed with SHA-1 `28:A9:70:F2:3D:AC:78:A8:A4:0A:77:2C:BA:92:E9:DD:DD:B6:51:40`. Register it in **your own** Google Cloud project — see `GIVING-IT-TO-SOMEONE.md` for the 10-minute steps.
- The bundled Parakeet/Vosk speech models make the APK large and are not tracked in git. The release APK is complete.
- Source builds: `cd android && ./build.sh` (requires the speech model assets).
- The Morphe patch for the Apple Music voice receiver is included as `apple-music-deepseek.mpp` / `.patch`.
