package com.deepseek.assist;

import android.content.Context;
import android.util.Log;

import com.k2fsa.sherpa.onnx.FeatureConfig;
import com.k2fsa.sherpa.onnx.KeywordSpotter;
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig;
import com.k2fsa.sherpa.onnx.KeywordSpotterResult;
import com.k2fsa.sherpa.onnx.OnlineModelConfig;
import com.k2fsa.sherpa.onnx.OnlineStream;
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig;

/**
 * A dedicated "Gladys" keyword spotter (sherpa-onnx, GigaSpeech zipformer, ~6 MB). Unlike
 * transcribing short clips, it listens continuously for the name's sounds, so it still hears
 * "Gladys" said over a talking video. Tuned on the user's own recordings: it caught every try
 * there, with no false alarms over 8 minutes of other people's speech. Keywords are in
 * assets/kws/keywords.txt (gladys, gladis, gladdis, glad is, hey gladys).
 */
final class NameSpotter {
    private static final String TAG = "NameSpotter";
    private static final Object LOCK = new Object();
    private static KeywordSpotter spotter;

    private final OnlineStream stream;

    private NameSpotter(OnlineStream stream) {
        this.stream = stream;
    }

    /** A spotter for one listening session, or null if the model can't be loaded. */
    static NameSpotter open(Context c) {
        synchronized (LOCK) {
            try {
                if (spotter == null) {
                    long t0 = System.currentTimeMillis();
                    FeatureConfig feat = new FeatureConfig();
                    feat.setSampleRate(16000);
                    feat.setFeatureDim(80);
                    OnlineTransducerModelConfig t = new OnlineTransducerModelConfig();
                    t.setEncoder("kws/encoder.int8.onnx");
                    t.setDecoder("kws/decoder.onnx");
                    t.setJoiner("kws/joiner.int8.onnx");
                    OnlineModelConfig model = new OnlineModelConfig();
                    model.setTransducer(t);
                    model.setTokens("kws/tokens.txt");
                    model.setNumThreads(1);
                    model.setProvider("cpu");
                    model.setDebug(false);
                    KeywordSpotterConfig cfg = new KeywordSpotterConfig();
                    cfg.setFeatConfig(feat);
                    cfg.setModelConfig(model);
                    cfg.setMaxActivePaths(4);
                    cfg.setKeywordsFile("kws/keywords.txt");
                    cfg.setKeywordsScore(2.5f);
                    cfg.setKeywordsThreshold(0.05f);
                    cfg.setNumTrailingBlanks(1);
                    spotter = new KeywordSpotter(c.getApplicationContext().getAssets(), cfg);
                    Log.i(TAG, "keyword spotter loaded in " + (System.currentTimeMillis() - t0) + "ms");
                }
                return new NameSpotter(spotter.createStream(""));
            } catch (Throwable t) {
                Log.w(TAG, "keyword spotter unavailable", t);
                return null;
            }
        }
    }

    /** Feeds 16 kHz PCM; returns the keyword heard ("GLADYS", "GLAD_IS"...) or null. */
    String feed(byte[] pcm, int n) {
        synchronized (LOCK) {
            stream.acceptWaveform(VoiceMatch.toFloat(pcm, 0, n), 16000);
            String found = null;
            while (spotter.isReady(stream)) {
                spotter.decode(stream);
                KeywordSpotterResult r = spotter.getResult(stream);
                if (r != null && r.getKeyword() != null && !r.getKeyword().isEmpty()) {
                    found = r.getKeyword();
                    spotter.reset(stream);
                }
            }
            return found;
        }
    }

    void release() {
        synchronized (LOCK) {
            try {
                stream.release();
            } catch (Throwable ignored) {
            }
        }
    }
}
