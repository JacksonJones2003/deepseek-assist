# Giving DeepSeek Assist to someone else

A copy you give away is fully independent of your accounts. It has its own signing key, their own
API keys, and Google Home access through **their own** Google Cloud project. Nothing in it touches
your Google account, your Cloud project or your keys.

## For you (making their copy)

1. Build a copy just for them (any simple name):

   ```bash
   cd deepseek-assist/android
   ./build.sh --for alice
   ```

   The first time, this creates `android/keys/alice.keystore`, a signing key only their copy uses.
   It also prints the copy's SHA-1.
2. Send them `android/build/DeepSeekAssist-alice.apk` and this guide.
3. Keep `keys/alice.keystore`. Updates for them must be built the same way (`--for alice`), or
   their phone will refuse the update.

Never hand out the plain `build/DeepSeekAssist.apk`. It's signed with your key, which is registered
to your Google Cloud project.

Shared copies also leave out your personal extras: the adb test shortcuts (so other apps on their
phone can't trigger them) and the DeepSeek Harness login switch.

## For them (setting it up)

1. **Install** the APK (allow installing from this source when the phone asks).
2. **Open DeepSeek Assist** and fill in the settings. Every key is your own and stays on your phone:
   - **DeepSeek API key** (required): create one at platform.deepseek.com, paste it, tap **Save key**.
   - **Speech-to-text** (recommended): a free key from console.groq.com. Keep the address
     `https://api.groq.com/openai/v1` and the model `whisper-large-v3-turbo`, then tap
     **Save speech settings**.
   - **Circle to Search (Gemini)** (optional): a free key from aistudio.google.com.
   - **Permissions**: grant Microphone, then turn on whichever others you want: display over
     other apps, calls, contacts, location, and **Playback automation** (Accessibility).
3. **Google Home** (optional, for "turn off the bedroom lights"). Register your copy in your own
   Google Cloud project. It's free, takes about 10 minutes, and the app's Google Home section has
   the same steps with Copy buttons:
   1. Go to [console.cloud.google.com](https://console.cloud.google.com), sign in with the Google
      account your Google Home uses, and create a project (any name).
   2. **Google Auth Platform → Get started**: any app name, your email, **Audience: External**,
      your email as the contact, accept the policy → **Create**.
   3. **Audience → Test users → Add users**: add your own Gmail and save.
   4. **Clients → Create client → Application type: Android**. Paste the **Package name** and
      **SHA-1** from the app's Google Home section → **Create**.
   5. Wait a few minutes (Google says it can take up to a few hours). Then tap **Connect** in the
      app, sign in, and pick the devices to share.

   The row then shows **Connected · N devices**. Tap **Connect** again (or say "reconnect Google
   Home") to share more or fewer devices. Lights and plugs can be switched and dimmed. TVs and
   speakers show up, but Google doesn't let apps switch them on or off.
