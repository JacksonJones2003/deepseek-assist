package com.deepseek.assist;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.NoiseSuppressor;
import android.util.Log;

/**
 * adb test: records a few seconds with each microphone mode while something plays nearby, and
 * reports how loud it came through and what the on-device recognizer could make of it. Shows
 * which capture mode keeps background speech out best.
 */
final class MicTest {
    private static final String TAG = "MicTest";

    private MicTest() {
    }

    static void run(Context c, int seconds) {
        StringBuilder report = new StringBuilder();
        int[] sources = {MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                MediaRecorder.AudioSource.MIC, MediaRecorder.AudioSource.UNPROCESSED};
        String[] names = {"VOICE_RECOGNITION(raw)", "VOICE_COMMUNICATION(+NS+AEC)", "MIC", "UNPROCESSED"};
        for (int k = 0; k < sources.length; k++) {
            AudioRecord ar = null;
            NoiseSuppressor ns = null;
            AcousticEchoCanceler aec = null;
            try {
                int min = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
                ar = new AudioRecord(sources[k], 16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                        Math.max(min * 4, 64000));
                if (ar.getState() != AudioRecord.STATE_INITIALIZED) {
                    Log.i(TAG, names[k] + ": couldn't open");
                    report.append(names[k]).append(": couldn't open\n");
                    continue;
                }
                if (sources[k] == MediaRecorder.AudioSource.VOICE_COMMUNICATION) {
                    if (NoiseSuppressor.isAvailable()) {
                        ns = NoiseSuppressor.create(ar.getAudioSessionId());
                        if (ns != null) ns.setEnabled(true);
                    }
                    if (AcousticEchoCanceler.isAvailable()) {
                        aec = AcousticEchoCanceler.create(ar.getAudioSessionId());
                        if (aec != null) aec.setEnabled(true);
                    }
                }
                ar.startRecording();
                byte[] all = new byte[seconds * 32000];
                int got = 0;
                // Skip the first 300 ms (effects settling).
                byte[] skip = new byte[9600];
                ar.read(skip, 0, skip.length);
                while (got < all.length) {
                    int r = ar.read(all, got, Math.min(3200, all.length - got));
                    if (r <= 0) break;
                    got += r;
                }
                ar.stop();
                double sum = 0;
                int peaks = 0;
                double[] frameRms = new double[got / 1600];
                for (int f = 0; f < frameRms.length; f++) {
                    double s = 0;
                    for (int i = f * 1600; i + 1 < f * 1600 + 1600; i += 2) {
                        int v = (all[i] & 0xFF) | (all[i + 1] << 8);
                        s += (double) v * v;
                    }
                    frameRms[f] = Math.sqrt(s / 800);
                    sum += frameRms[f];
                }
                java.util.Arrays.sort(frameRms);
                String text;
                try {
                    text = LocalAsr.transcribe(c, java.util.Arrays.copyOf(all, got));
                } catch (Throwable t) {
                    text = "(asr failed: " + t.getMessage() + ")";
                }
                String line = String.format(java.util.Locale.US, "%s ns=%s: avg %.0f, median %.0f, loud(90%%) %.0f  heard: '%s'",
                        names[k], ns != null ? "on" : "-", sum / Math.max(1, frameRms.length),
                        frameRms[frameRms.length / 2], frameRms[(int) (frameRms.length * 0.9)], text);
                Log.i(TAG, line);
                report.append(line).append('\n');
            } catch (Throwable t) {
                Log.w(TAG, names[k] + " failed", t);
                report.append(names[k]).append(" failed: ").append(t).append('\n');
            } finally {
                if (ns != null) ns.release();
                if (aec != null) aec.release();
                if (ar != null) ar.release();
            }
        }
        Log.i(TAG, "done");
        report.append("done\n");
        TestReport.write(c, "mictest.txt", report.toString());
    }
}
