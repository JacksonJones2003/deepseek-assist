package com.deepseek.assist;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/** Lets Key Mapper / Tasker / adb trigger the sheet with a broadcast. */
public class TriggerReceiver extends BroadcastReceiver {
    private static void log(Context context, String line) {
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(
                new java.io.File(context.getFilesDir(), "headless.log"), true)) {
            out.write((new java.util.Date() + " " + line + "\n").getBytes());
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        String mode = "voice";
        if (action != null && action.equals("com.deepseek.assist.CIRCLE")) {
            PlaybackService.capture(bitmap -> {
                if (bitmap != null) CircleActivity.start(context, bitmap);
            });
            return;
        }
        // adb test hooks below are for the owner's own build only. In a shared copy any app on the
        // phone could send these (switch lights, play music, dump the screen), so they're ignored.
        if (!BuildConfig.OWNER_BUILD && action != null && action.startsWith("com.deepseek.assist.")
                && !action.equals("com.deepseek.assist.TRIGGER") && !action.equals("com.deepseek.assist.CIRCLE")) {
            Log.w("TriggerReceiver", "ignored test hook in a shared copy: " + action);
            return;
        }
        if (action != null && action.equals("com.deepseek.assist.TTS_TEST")) {
            TtsManager manager = TtsManager.get(context);
            Log.i("TtsTest", "assets=" + manager.hasAssets() + " ready=" + manager.isReady());
            manager.speak("Hello. This is an offline test of the inbuilt voice.",
                    played -> Log.i("TtsTest", "played=" + played));
            return;
        }
        if (action != null && action.equals("com.deepseek.assist.ASR_TEST")) {
            // adb push a 16 kHz mono 16-bit WAV to Android/data/com.deepseek.assist/files/asr-test.wav
            final PendingResult pending = goAsync();
            final Context app = context.getApplicationContext();
            new Thread(() -> {
                try {
                    java.io.File f = new java.io.File(app.getExternalFilesDir(null), "asr-test.wav");
                    byte[] wav = java.nio.file.Files.readAllBytes(f.toPath());
                    int at = 12;
                    int start = 44;
                    int len = wav.length - 44;
                    while (at + 8 <= wav.length) {
                        String id = new String(wav, at, 4, "US-ASCII");
                        int size = (wav[at + 4] & 0xff) | ((wav[at + 5] & 0xff) << 8)
                                | ((wav[at + 6] & 0xff) << 16) | ((wav[at + 7] & 0xff) << 24);
                        if (id.equals("data")) {
                            start = at + 8;
                            len = Math.min(size, wav.length - start);
                            break;
                        }
                        at += 8 + size + (size & 1);
                    }
                    byte[] pcm = java.util.Arrays.copyOfRange(wav, start, start + len);
                    for (int i = 0; i < 2; i++) {
                        long t0 = System.currentTimeMillis();
                        String text = LocalAsr.transcribe(app, pcm);
                        Log.i("AsrTest", "run " + i + " " + (System.currentTimeMillis() - t0)
                                + "ms: " + text);
                    }
                } catch (Throwable t) {
                    Log.e("AsrTest", "failed", t);
                } finally {
                    pending.finish();
                }
            }, "asr-test").start();
            return;
        }
        if (action != null && action.equals("com.deepseek.assist.WAKE_FILE_TEST")) {
            // Same WAV location as ASR_TEST; logs what the "Gladys" grammar hears.
            final PendingResult pending = goAsync();
            final Context app = context.getApplicationContext();
            new Thread(() -> {
                try {
                    String name = intent.getStringExtra("file");
                    java.io.File f = new java.io.File(app.getExternalFilesDir(null), name == null ? "asr-test.wav" : name);
                    byte[] wav = java.nio.file.Files.readAllBytes(f.toPath());
                    byte[] pcm = java.util.Arrays.copyOfRange(wav, 44, wav.length);
                    long t0 = System.currentTimeMillis();
                    String heard = WakeListener.decode(app, pcm);
                    String line = f.getName() + ": " + heard + " (" + (System.currentTimeMillis() - t0) + " ms for "
                            + (pcm.length / 32000) + " s of audio)";
                    Log.i("WakeTest", line);
                    TestReport.write(app, "wake-replay.txt", line + "\n");
                } catch (Throwable t) {
                    Log.e("WakeTest", "failed", t);
                } finally {
                    pending.finish();
                }
            }, "wake-test").start();
            return;
        }
        if (action != null && action.equals("com.deepseek.assist.VISION_TEST")) {
            // adb push a PNG/JPEG to Android/data/com.deepseek.assist/files/vision-test.png first.
            final PendingResult pending = goAsync();
            final Context app = context.getApplicationContext();
            final String provider = intent.getStringExtra("provider");
            new Thread(() -> {
                try {
                    android.graphics.Bitmap bmp = android.graphics.BitmapFactory.decodeFile(
                            new java.io.File(app.getExternalFilesDir(null), "vision-test.png").getPath());
                    long t0 = System.currentTimeMillis();
                    String out = VisionClient.testProvider(app, bmp, provider == null ? "groq" : provider);
                    Log.i("VisionTest", provider + " " + (System.currentTimeMillis() - t0) + "ms: " + out);
                } catch (Throwable t) {
                    Log.e("VisionTest", "failed", t);
                } finally {
                    pending.finish();
                }
            }, "vision-test").start();
            return;
        }
        if (action != null && action.equals("com.deepseek.assist.MUSIC_TEST")) {
            // adb: --es q "song" [--es app youtube_music|apple_music]; steps go to music-test.txt
            try {
                org.json.JSONObject args = new org.json.JSONObject().put("query", intent.getStringExtra("q"));
                String app = intent.getStringExtra("app");
                if (app != null) args.put("app", app);
                Tools.Result r = Tools.run(context.getApplicationContext(), new Prefs(context), "play_music", args);
                Log.i("MusicTest", r.content);
            } catch (Throwable t) {
                Log.e("MusicTest", "failed", t);
            }
            return;
        }
        if (action != null && action.equals("com.deepseek.assist.QUEUE_TEST")) {
            // adb: --es do play_next|add|list|remove|clear|seek_end|skip|state [--es q "song"];
            // the answer and the queue's log go to queue-test.txt / queue-log.txt
            final PendingResult pending = goAsync();
            final Context app = context.getApplicationContext();
            final String what = intent.getStringExtra("do");
            final String q = intent.getStringExtra("q");
            new Thread(() -> {
                try {
                    String said;
                    if ("seek_end".equals(what)) {
                        MusicQueue.seekNearEnd(app, 6000);
                        said = "seeking";
                    } else if ("skip".equals(what)) {
                        said = Tools.run(app, new Prefs(app), "media_control",
                                new org.json.JSONObject().put("action", "next")).content;
                    } else if ("state".equals(what)) {
                        said = "";
                    } else {
                        org.json.JSONObject args = new org.json.JSONObject().put("action", what);
                        if (q != null) args.put("query", q);
                        said = Tools.run(app, new Prefs(app), "music_queue", args).content;
                    }
                    try {
                        // Apple Music's own queue answers once it has looked the song up.
                        boolean adding = "add".equals(what) || "play_next".equals(what) || "next".equals(what);
                        Thread.sleep(adding ? 16000 : 3000);
                    } catch (InterruptedException ignored) {
                    }
                    TestReport.write(app, "queue-test.txt", "said: " + said + "\n" + MusicQueue.describe(app));
                } catch (Throwable t) {
                    Log.e("QueueTest", "failed", t);
                } finally {
                    pending.finish();
                }
            }, "queue-test").start();
            return;
        }
        if (action != null && action.equals("com.deepseek.assist.WAKE_RECORD")) {
            // adb: --ez on true|false. Takes effect the next time the Gladys listener starts.
            WakeRecorder.setEnabled(context, intent.getBooleanExtra("on", false));
            Log.i("WakeRecorder", "recording " + (intent.getBooleanExtra("on", false) ? "on (10 min)" : "off"));
            return;
        }
        if (action != null && action.equals("com.deepseek.assist.MIC_TEST")) {
            final PendingResult pending = goAsync();
            final Context app = context.getApplicationContext();
            final int secs = intent.getIntExtra("secs", 4);
            new Thread(() -> {
                try {
                    MicTest.run(app, secs);
                } finally {
                    pending.finish();
                }
            }, "mic-test").start();
            return;
        }
        if (action != null && action.equals("com.deepseek.assist.HOME_RAW")) {
            // adb: --es name "Bedroom light 1" --ez on false  -> sends the command even if it's already in that state
            final PendingResult pending = goAsync();
            final Context app = context.getApplicationContext();
            final String name = intent.getStringExtra("name");
            final boolean on = intent.getBooleanExtra("on", false);
            new Thread(() -> {
                try {
                    for (HomeApi.Dev d : HomeApi.devices(app)) {
                        if (!d.name.equalsIgnoreCase(name)) continue;
                        long t0 = System.currentTimeMillis();
                        String r = HomeApi.setOn(app, d.id, on);
                        Log.i("HomeTest", "raw " + d.name + " on=" + on + " -> " + r + " in "
                                + (System.currentTimeMillis() - t0) + "ms");
                    }
                } catch (Throwable t) {
                    Log.e("HomeTest", "raw failed", t);
                } finally {
                    pending.finish();
                }
            }, "home-raw").start();
            return;
        }
        if (action != null && action.equals("com.deepseek.assist.HOME_TEST")) {
            // adb: --es q "turn off bedroom lights"  (or --es device X --es act on|off|status)
            final PendingResult pending = goAsync();
            final Context app = context.getApplicationContext();
            final String q = intent.getStringExtra("q");
            final String device = intent.getStringExtra("device");
            final String act = intent.getStringExtra("act");
            new Thread(() -> {
                try {
                    Prefs prefs = new Prefs(app);
                    org.json.JSONObject args = q != null ? AssistActivity.smartHomeArgs(q, prefs.homeDevices())
                            : new org.json.JSONObject().put("device", device == null ? "" : device)
                                    .put("action", act == null ? "status" : act);
                    Log.i("HomeTest", "q=" + q + " args=" + args);
                    if (args == null) return;
                    long t0 = System.currentTimeMillis();
                    Tools.Result r = Tools.run(app, prefs, "smart_home", args);
                    Log.i("HomeTest", (System.currentTimeMillis() - t0) + "ms: " + r.content);
                } catch (Throwable t) {
                    Log.e("HomeTest", "failed", t);
                } finally {
                    pending.finish();
                }
            }, "home-test").start();
            return;
        }
        if (action != null && action.equals("com.deepseek.assist.A11Y_DUMP")) {
            PlaybackService.dumpWindow();
            return;
        }
        if (action != null && action.equals("com.deepseek.assist.HEADLESS")) {
            String cmd = intent.getStringExtra("cmd");
            String query = intent.getStringExtra("query");
            log(context, "start " + cmd + " q=" + query);
            String result = MusicBridge.send(context, cmd == null ? "playFromSearch" : cmd, query);
            log(context, "result " + result);
            Log.i("HeadlessTest", (cmd == null ? "playFromSearch" : cmd)
                    + " query=" + query + " -> " + result);
            return;
        }
        if (action != null && action.equals(Intent.ACTION_VOICE_COMMAND)) mode = "voice";
        try {
            Intent open = new Intent(context, AssistActivity.class);
            open.setAction("com.deepseek.assist.SHOW");
            open.putExtra("mode", mode);
            open.putExtra("intro", true);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            context.startActivity(open);
        } catch (Exception ignored) {
        }
    }
}
