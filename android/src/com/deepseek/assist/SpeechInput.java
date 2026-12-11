package com.deepseek.assist;

import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.content.ComponentName;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Streaming speech-to-text with partial results (device recognizer when available). */
public final class SpeechInput {
    public interface Callback {
        void onPartial(String text);

        void onFinal(String text);

        void onError(int code);
    }

    private static final String TAG = "SpeechInput";

    private SpeechRecognizer sr;
    private Callback cb;
    private String bestPartial = "";
    private boolean active;

    public boolean start(Context c, Callback callback) {
        stop();
        if (sr != null) {
            try {
                sr.destroy();
            } catch (Throwable ignored) {
            }
            sr = null;
        }
        cb = callback;
        bestPartial = "";
        if (!SpeechRecognizer.isRecognitionAvailable(c)) return false;

        // Prefer Google's recognizer: some OEMs (Vivo/OriginOS) make their own copilot the
        // default RecognitionService, and it captures audio without ever returning results
        // to third-party callers.
        ComponentName google = findGoogleService(c);
        if (google != null) {
            try {
                sr = SpeechRecognizer.createSpeechRecognizer(c, google);
                Log.i(TAG, "engine=" + google.flattenToShortString());
            } catch (Throwable t) {
                sr = null;
            }
        }
        if (sr == null) {
            try {
                if (Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(c)) {
                    sr = SpeechRecognizer.createOnDeviceSpeechRecognizer(c);
                    Log.i(TAG, "engine=on-device");
                }
            } catch (Throwable ignored) {
                sr = null;
            }
        }
        if (sr == null) {
            try {
                sr = SpeechRecognizer.createSpeechRecognizer(c);
                Log.i(TAG, "engine=default");
            } catch (Throwable t) {
                return false;
            }
        }

        sr.setRecognitionListener(new RecognitionListener() {
            @Override
            public void onReadyForSpeech(Bundle params) {
            }

            @Override
            public void onBeginningOfSpeech() {
            }

            @Override
            public void onRmsChanged(float rmsdB) {
            }

            @Override
            public void onBufferReceived(byte[] buffer) {
            }

            @Override
            public void onEndOfSpeech() {
            }

            @Override
            public void onError(int error) {
                active = false;
                Log.w(TAG, "onError " + error);
                Callback c = cb;
                if (c == null) return;
                if (!bestPartial.isEmpty() && (error == SpeechRecognizer.ERROR_NO_MATCH
                        || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)) {
                    c.onFinal(bestPartial);
                } else {
                    c.onError(error);
                }
            }

            @Override
            public void onResults(Bundle results) {
                active = false;
                String text = first(results);
                Callback c = cb;
                if (c == null) return;
                if (text.isEmpty()) text = bestPartial;
                Log.i(TAG, "final: " + text);
                if (text.isEmpty()) {
                    c.onError(SpeechRecognizer.ERROR_NO_MATCH);
                } else {
                    c.onFinal(text);
                }
            }

            @Override
            public void onPartialResults(Bundle partialResults) {
                String text = first(partialResults);
                if (text.isEmpty()) return;
                bestPartial = text;
                Log.i(TAG, "partial: " + text);
                Callback c = cb;
                if (c != null) c.onPartial(text);
            }

            @Override
            public void onEvent(int eventType, Bundle params) {
            }
        });

        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toString());
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1400L);
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 800L);

        try {
            sr.startListening(i);
            active = true;
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public boolean isActive() {
        return active;
    }

    public void stop() {
        active = false;
        if (sr != null) {
            try {
                sr.stopListening();
            } catch (Throwable ignored) {
            }
        }
    }

    public void destroy() {
        active = false;
        cb = null;
        if (sr != null) {
            try {
                sr.destroy();
            } catch (Throwable ignored) {
            }
            sr = null;
        }
    }

    private static ComponentName findGoogleService(Context c) {
        try {
            List<ResolveInfo> list = c.getPackageManager().queryIntentServices(
                    new Intent("android.speech.RecognitionService"), 0);
            ComponentName googleApp = null;
            for (ResolveInfo ri : list) {
                ServiceInfo si = ri.serviceInfo;
                if (si == null) continue;
                ComponentName cn = new ComponentName(si.packageName, si.name);
                if ("com.google.android.tts".equals(si.packageName)) return cn;
                if ("com.google.android.googlequicksearchbox".equals(si.packageName)) googleApp = cn;
            }
            return googleApp;
        } catch (Throwable t) {
            return null;
        }
    }

    private static String first(Bundle b) {
        if (b == null) return "";
        ArrayList<String> list = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (list == null || list.isEmpty()) return "";
        String s = list.get(0);
        return s == null ? "" : s.trim();
    }
}
