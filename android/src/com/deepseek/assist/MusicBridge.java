package com.deepseek.assist;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.media.browse.MediaBrowser;
import android.media.session.MediaController;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.Log;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Drives Apple Music through its exported MediaBrowserService so playback can start
 * without bringing the app's UI to the foreground.
 */
public final class MusicBridge {
    private static final String APPLE = "com.apple.android.music";
    private static final ComponentName SERVICE = new ComponentName(
            APPLE, APPLE + ".player.MediaPlaybackService");
    private static final String VOICE_ACTION = "app.originisland.applemusic.action.PLAY_FROM_SEARCH";
    private static final String VOICE_RECEIVER = "app.originisland.extension.AppleMusicVoiceRequestReceiver";

    /**
     * MediaBrowser delivers its callbacks on the looper it was created on. Creating it on the
     * main thread and then waiting for the callback (as send() does) deadlocked whenever send()
     * itself ran on the main thread: every request waited the full 3 s, was declared a
     * timeout, fell back to the broadcast, and then the late connection ALSO sent the request,
     * so Apple Music got two competing play commands. A dedicated looper fixes all of that.
     */
    private static final android.os.HandlerThread THREAD = new android.os.HandlerThread("music-bridge");
    private static final Handler BRIDGE;

    static {
        THREAD.start();
        BRIDGE = new Handler(THREAD.getLooper());
    }

    private MusicBridge() {
    }

    /** Handler on the bridge thread, for callers that want to sequence music work off the UI. */
    public static Handler handler() {
        return BRIDGE;
    }

    public static boolean available(Context ctx) {
        try {
            return ctx.getPackageManager().resolveService(
                    new Intent("android.media.browse.MediaBrowserService").setComponent(SERVICE), 0) != null;
        } catch (Throwable t) {
            return false;
        }
    }

    /** action is play, pause, next, previous; query may be null. Returns "ok" on success. */
    public static String send(Context ctx, String action, String query) {
        return send(ctx, action, query, null, null);
    }

    /** YouTube Music's media service (the same background "play X" path as Apple Music's). */
    public static final ComponentName YT_MUSIC_SERVICE = new ComponentName(
            "com.google.android.apps.youtube.music",
            "com.google.android.apps.youtube.music.mediabrowser.MusicBrowserService");

    public static String send(Context ctx, String action, String query, String title, String artist) {
        return send(ctx, SERVICE, action, query, title, artist);
    }

    /** Sends a media command to the given app's media service; "ok" on success. */
    public static String send(Context ctx, ComponentName service, String action, String query, String title,
                              String artist) {
        final Bundle searchExtras = new Bundle();
        if (title != null && !title.trim().isEmpty()) {
            searchExtras.putString(MediaStore.EXTRA_MEDIA_TITLE, title.trim());
            searchExtras.putString(MediaStore.EXTRA_MEDIA_FOCUS,
                    MediaStore.Audio.Media.ENTRY_CONTENT_TYPE);
            if (artist != null && !artist.trim().isEmpty()) {
                searchExtras.putString(MediaStore.EXTRA_MEDIA_ARTIST, artist.trim());
            }
        }
        final CountDownLatch done = new CountDownLatch(1);
        final String[] result = {"timeout"};
        final java.util.concurrent.atomic.AtomicBoolean claimed =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        final MediaBrowser[] holder = new MediaBrowser[1];
        final Handler bridge = BRIDGE;
        bridge.post(() -> {
            try {
                holder[0] = new MediaBrowser(ctx, service, new MediaBrowser.ConnectionCallback() {
                    @Override
                    public void onConnected() {
                        Log.i("MusicBridge", "connected");
                        if (!claimed.compareAndSet(false, true)) {
                            // The caller timed out and claimed the request for another path; don't double-play.
                            Log.i("MusicBridge", "late connection ignored");
                            holder[0].disconnect();
                            return;
                        }
                        try {
                            MediaController controller = new MediaController(ctx, holder[0].getSessionToken());
                            MediaController.TransportControls controls = controller.getTransportControls();
                            if ("playFromSearch".equals(action)) {
                                controls.playFromSearch(query == null ? "" : query, searchExtras.isEmpty() ? null : searchExtras);
                            } else if ("playFromMediaId".equals(action)) {
                                controls.playFromMediaId(query == null ? "" : query, null);
                            } else if ("pause".equals(action)) {
                                controls.pause();
                            } else if ("next".equals(action)) {
                                controls.skipToNext();
                            } else if ("previous".equals(action)) {
                                controls.skipToPrevious();
                            } else if (query != null && !query.trim().isEmpty()) {
                                controls.playFromSearch(query.trim(), searchExtras.isEmpty() ? null : searchExtras);
                            } else {
                                controls.play();
                            }
                            result[0] = "ok";
                            Log.i("MusicBridge", "sent " + action + " query=" + query);
                        } catch (Throwable t) {
                            result[0] = "error:" + t.getMessage();
                        } finally {
                            done.countDown();
                            bridge.postDelayed(() -> holder[0].disconnect(), 2500);
                        }
                    }

                    @Override
                    public void onConnectionFailed() {
                        Log.i("MusicBridge", "connection failed");
                        result[0] = "failed";
                        done.countDown();
                    }

                    @Override
                    public void onConnectionSuspended() {
                        Log.i("MusicBridge", "connection suspended");
                        result[0] = "suspended";
                        done.countDown();
                    }
                }, null);
                holder[0].connect();
            } catch (Throwable t) {
                result[0] = "error:" + t.getMessage();
                done.countDown();
            }
        });
        boolean finished = false;
        if (Looper.myLooper() == THREAD.getLooper()) {
            Log.w("MusicBridge", "send() called on the bridge thread; not waiting");
        } else {
            try {
                finished = done.await(3, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
            }
        }
        if (!finished && !claimed.compareAndSet(false, true)) {
            // The connection claimed the request just as we timed out; let it finish.
            try {
                finished = done.await(1, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
            }
        } else if (!finished) {
            bridge.post(() -> {
                try {
                    if (holder[0] != null) holder[0].disconnect();
                } catch (Throwable ignored) {
                }
            });
        }
        // Not for a catalogue id: the receiver only searches, and would search for the number.
        if (!"ok".equals(result[0]) && SERVICE.equals(service) && !"playFromMediaId".equals(action)
                && sendToPatchedReceiver(ctx, action, query, title, artist, null)) {
            return "broadcast";
        }
        return result[0];
    }

    /** Sends only through the patched in-app receiver. Returns false if it isn't installed. */
    public static boolean broadcast(Context ctx, String action, String query, String title, String artist) {
        return sendToPatchedReceiver(ctx, action, query, title, artist, null);
    }

    /**
     * Same, with the song's catalogue id as extra "trackId": for a receiver that plays by id
     * instead of searching. Today's receiver uses trackId only for queue commands and searches.
     */
    public static boolean broadcast(Context ctx, String action, String query, String title, String artist,
                                    String trackId) {
        return sendToPatchedReceiver(ctx, action, query, title, artist, trackId);
    }

    /** The patched receiver's answer to a queue request. */
    public static final int QUEUE_NO_ANSWER = 0;  // its Apple Music doesn't take queue requests
    public static final int QUEUE_QUEUED = 1;     // the song is in Apple Music's own queue
    public static final int QUEUE_NOT_SEEN = 2;   // sent, but it didn't show up in the queue
    public static final int QUEUE_FAILED = 3;     // couldn't be sent (player not running, bad id)
    public static final int QUEUE_TIMED_OUT = -1; // no answer in time, or the broadcast couldn't go out

    public static final class QueueAnswer {
        public final int code;
        public final String detail;

        QueueAnswer(int code, String detail) {
            this.code = code;
            this.detail = detail == null ? "" : detail;
        }

        @Override
        public String toString() {
            return code + (detail.isEmpty() ? "" : " (" + detail + ")");
        }
    }

    /**
     * Puts a catalogue song into Apple Music's own queue (its Up Next), the way its Play Next
     * does: right after the current song (next) or after what's already queued there. Only the
     * patched Apple Music can do it, through its in-app receiver, which answers this ordered
     * broadcast once the song shows up in the queue. Blocks up to timeoutMs; don't call it on
     * the main thread or the bridge thread.
     */
    public static QueueAnswer queueInAppleMusic(Context ctx, String trackId, String title, String artist,
                                                boolean next, long timeoutMs) {
        Intent intent = queueRequest(next ? "play_next" : "add_to_queue", title);
        intent.putExtra("trackId", trackId);
        if (artist != null && !artist.trim().isEmpty()) intent.putExtra("artist", artist.trim());
        return askAppleMusic(ctx, intent, timeoutMs);
    }

    /**
     * Takes a song (by Apple's title for it) out of Apple Music's own queue; QUEUE_QUEUED once
     * it's gone from it. Blocks like queueInAppleMusic.
     */
    public static QueueAnswer removeFromAppleQueue(Context ctx, String title, long timeoutMs) {
        return askAppleMusic(ctx, queueRequest("remove_from_queue", title), timeoutMs);
    }

    /**
     * Empties Apple Music's Playing Next (what its queue's Clear button does); QUEUE_QUEUED with
     * detail "N removed" once it's empty. Blocks like queueInAppleMusic.
     */
    public static QueueAnswer clearAppleQueue(Context ctx, long timeoutMs) {
        return askAppleMusic(ctx, queueRequest("clear_queue", null), timeoutMs);
    }

    private static Intent queueRequest(String command, String title) {
        Intent intent = new Intent(VOICE_ACTION);
        intent.setComponent(new ComponentName(APPLE, VOICE_RECEIVER));
        intent.putExtra("command", command);
        if (title != null && !title.trim().isEmpty()) intent.putExtra("title", title.trim());
        return intent;
    }

    /** Sends a queue request to the patched receiver as an ordered broadcast and waits for its answer. */
    private static QueueAnswer askAppleMusic(Context ctx, Intent intent, long timeoutMs) {
        try {
            if (ctx.getPackageManager().queryBroadcastReceivers(intent, 0).isEmpty()) {
                return new QueueAnswer(QUEUE_NO_ANSWER, "receiver not installed");
            }
            intent.addFlags(Intent.FLAG_RECEIVER_FOREGROUND | Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
            final CountDownLatch answered = new CountDownLatch(1);
            final QueueAnswer[] answer = {null};
            android.content.BroadcastReceiver onAnswer = new android.content.BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent i) {
                    answer[0] = new QueueAnswer(getResultCode(), getResultData());
                    answered.countDown();
                }
            };
            Bundle options = null;
            if (android.os.Build.VERSION.SDK_INT >= 34) {
                // The receiver only trusts requests whose sender it can see (getSentFromPackage()).
                android.app.BroadcastOptions o = android.app.BroadcastOptions.makeBasic();
                o.setShareIdentityEnabled(true);
                options = o.toBundle();
            }
            ctx.sendOrderedBroadcast(intent, null, options, onAnswer, BRIDGE, QUEUE_NO_ANSWER, null, null);
            Log.i("MusicBridge", "sent queue request " + intent.getStringExtra("command"));
            if (!answered.await(timeoutMs, TimeUnit.MILLISECONDS)) {
                return new QueueAnswer(QUEUE_TIMED_OUT, "no answer in " + timeoutMs + " ms");
            }
            return answer[0];
        } catch (Throwable t) {
            Log.i("MusicBridge", "queue request failed: " + t);
            return new QueueAnswer(QUEUE_TIMED_OUT, String.valueOf(t));
        }
    }

    /**
     * Second path: the patched Apple Music's own voice receiver, which plays internally.
     * Requires the Origin Island patch that trusts com.deepseek.assist.
     */
    private static boolean sendToPatchedReceiver(Context ctx, String action, String query,
                                                 String title, String artist, String trackId) {
        try {
            Intent intent = new Intent(VOICE_ACTION);
            intent.setComponent(new ComponentName(APPLE, VOICE_RECEIVER));
            if ("play".equals(action) || "pause".equals(action)
                    || "next".equals(action) || "previous".equals(action)) {
                intent.putExtra("command", action);
            } else if (query != null && !query.trim().isEmpty()) {
                intent.putExtra("query", query.trim());
                if (title != null && !title.trim().isEmpty()) intent.putExtra("title", title.trim());
                if (artist != null && !artist.trim().isEmpty()) intent.putExtra("artist", artist.trim());
                if (trackId != null && !trackId.trim().isEmpty()) intent.putExtra("trackId", trackId.trim());
            } else {
                intent.putExtra("command", "play");
            }
            if (ctx.getPackageManager().queryBroadcastReceivers(intent, 0).isEmpty()) {
                return false;
            }
            // Same as the Jovi stand-in: deliver now even while Apple Music is closed, and share
            // our identity. The patched receiver checks getSentFromPackage(), which is only set
            // when the sender opts in; without it every request was silently ignored.
            intent.addFlags(Intent.FLAG_RECEIVER_FOREGROUND | Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
            if (android.os.Build.VERSION.SDK_INT >= 34) {
                android.app.BroadcastOptions options = android.app.BroadcastOptions.makeBasic();
                options.setShareIdentityEnabled(true);
                ctx.sendBroadcast(intent, null, options.toBundle());
            } else {
                ctx.sendBroadcast(intent);
            }
            Log.i("MusicBridge", "sent broadcast " + action + " query=" + query);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }
}
