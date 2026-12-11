package com.deepseek.assist;

import android.content.Context;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Songs the user queued ("play X next", "add X to the queue").
 *
 * Apple Music: the patched Apple Music takes the song into its own queue (its Up Next), the way
 * its Play Next does (MusicBridge.queueInAppleMusic). Those songs are kept here only to list
 * them ("inPlayer"); Apple Music plays them itself.
 *
 * Everything else (YouTube Music, which won't let other apps add to its queue, or an Apple Music
 * that didn't take the song) the assistant keeps itself: it watches the player and, the moment
 * the current song ends (or they skip it), starts the next queued song in the background. Songs
 * in Apple Music's own queue always come first, so the list is kept as [in Apple Music's queue...,
 * ours...]. Survives the app's process being restarted (kept in Prefs).
 */
final class MusicQueue {
    private static final String YOUTUBE = "youtube";
    private static final String APPLE = "apple";
    /** Start the queued song this close to the end of the current one. */
    private static final long END_MS = 600;
    /** How long Apple Music's receiver gets to say the song is in its queue. */
    private static final long APPLE_QUEUE_WAIT_MS = 12000;
    /** Taking songs out of it needs no lookup: its receiver answers within 5 s. */
    private static final long APPLE_REMOVE_WAIT_MS = 8000;

    static final class Item {
        String app;
        String query;
        String title;
        String artist;
        String videoId;
        String trackUrl;
        /** Apple's catalogue id and title for the song, for Apple Music's own queue. */
        String trackId;
        String trackName;
        /** In Apple Music's own queue, which plays it; listed here, never started by us. */
        boolean inPlayer;

        String label() {
            return title + (artist == null || artist.isEmpty() ? "" : " by " + artist);
        }

        /** The title Apple Music shows for it. */
        String playerKey() {
            return Tools.matchKey(trackName == null || trackName.isEmpty() ? title : trackName);
        }

        JSONObject toJson() throws Exception {
            return new JSONObject().put("app", app).put("query", query).put("title", title)
                    .put("artist", artist == null ? "" : artist).put("videoId", videoId == null ? "" : videoId)
                    .put("trackUrl", trackUrl == null ? "" : trackUrl)
                    .put("trackId", trackId == null ? "" : trackId)
                    .put("trackName", trackName == null ? "" : trackName)
                    .put("inPlayer", inPlayer);
        }

        static Item fromJson(JSONObject o) {
            Item it = new Item();
            it.app = o.optString("app", APPLE);
            it.query = o.optString("query", "");
            it.title = o.optString("title", it.query);
            it.artist = o.optString("artist", "");
            it.videoId = o.optString("videoId", "");
            it.trackUrl = o.optString("trackUrl", "");
            it.trackId = o.optString("trackId", "");
            it.trackName = o.optString("trackName", "");
            it.inPlayer = o.optBoolean("inPlayer", false);
            return it;
        }
    }

    private static final Object LOCK = new Object();
    private static final List<Item> items = new ArrayList<>();
    private static boolean loaded;
    private static Context app;
    private static Handler handler;

    // Watching the player (handler thread only).
    private static MediaController watched;
    private static MediaController.Callback callback;
    private static String baseTitle = "";      // the song playing now (matchKey of its title)
    private static String playerNextTitle = ""; // what the player itself would play after it
    private static long lastRemaining = Long.MAX_VALUE;
    private static volatile long startingUntil;        // a song we (or "play X") started is coming in
    private static final StringBuilder log = new StringBuilder();

    private static final Runnable TICK = MusicQueue::tick;

    private MusicQueue() {
    }

    private static void init(Context c) {
        synchronized (LOCK) {
            if (app == null) app = c.getApplicationContext();
            if (handler == null) {
                HandlerThread t = new HandlerThread("music-queue");
                t.start();
                handler = new Handler(t.getLooper());
            }
            if (!loaded) {
                loaded = true;
                try {
                    JSONArray a = new JSONArray(new Prefs(app).musicQueue());
                    for (int i = 0; i < a.length(); i++) items.add(Item.fromJson(a.getJSONObject(i)));
                } catch (Exception ignored) {
                }
            }
        }
    }

    /** After the process restarts: pick up watching again if songs are still queued. */
    static void resume(Context c) {
        init(c);
        handler.post(MusicQueue::arm);
    }

    /** Songs we start ourselves are queued (not counting those in Apple Music's own queue). */
    private static boolean hasOwnItems(Context c) {
        init(c);
        return firstOwn() != null;
    }

    /**
     * Queues a song for the given app (next = right after the current song, else at the end of
     * what they've queued). Looking it up takes a moment, so it happens in the background and a
     * toast confirms which song was queued; returns what to say right away.
     */
    static String add(Context c, String query, boolean youtube, boolean next) {
        init(c);
        String q = query.replaceAll("[.!?]+$", "").trim();
        handler.post(() -> {
            Item it = resolve(q, youtube);
            if (!youtube && queueInAppleMusic(it, next)) return;
            int position;
            synchronized (LOCK) {
                // Asking again for a song that's already queued moves it rather than doubling it.
                removeMatching(it.title);
                // Ours play after the songs in Apple Music's own queue.
                if (next) items.add(playerCount(), it);
                else items.add(it);
                position = items.indexOf(it) + 1;
                save();
            }
            note("queued " + (next ? "next" : "#" + position) + ": " + it.label() + " (" + it.app + ")");
            StatusToast.done(app, (position == 1 ? "Up next: " : "Queued #" + position + ": ") + it.label());
            arm();
        });
        return next ? "Playing " + q + " next." : "Added " + q + " to the queue.";
    }

    /**
     * Apple Music: puts the song into its own queue through the patched receiver. True if it's
     * there (and listed here as inPlayer); false to keep it in our own queue instead.
     */
    private static boolean queueInAppleMusic(Item it, boolean next) {
        if (it.trackId == null || it.trackId.isEmpty()) {
            note("no catalogue id for " + it.label() + ", so it stays in our queue");
            return false;
        }
        if (!Tools.playerRunning(app, false)) return false;
        String key = it.playerKey();
        int before = countInAppleQueue(key);
        MusicBridge.QueueAnswer a = MusicBridge.queueInAppleMusic(app, it.trackId, it.trackName, it.artist,
                next, APPLE_QUEUE_WAIT_MS);
        boolean queued = a.code == MusicBridge.QUEUE_QUEUED;
        if (!queued && (a.code == MusicBridge.QUEUE_NOT_SEEN || a.code == MusicBridge.QUEUE_TIMED_OUT)) {
            // It may still be on its way (a slow catalogue lookup): look at its queue ourselves.
            for (int i = 0; i < 12 && !queued; i++) {
                SystemClock.sleep(250);
                queued = before >= 0 && countInAppleQueue(key) > before;
            }
        }
        note("apple queue " + (next ? "play next " : "add ") + it.label() + " [" + it.trackId + "] -> "
                + a + (queued ? ", in its queue" : ", keeping it in ours"));
        if (!queued) return false;
        it.inPlayer = true;
        int position;
        synchronized (LOCK) {
            // A copy of it still in our own queue would play it a second time.
            removeMatching(it.title);
            // Play next goes right after the current song, before what's already in its queue.
            int at = next ? 0 : playerCount();
            items.add(at, it);
            position = at + 1;
            save();
        }
        StatusToast.done(app, (position == 1 ? "Up next in Apple Music: " : "Added to Apple Music's queue: ")
                + it.label());
        return true;
    }

    static String list(Context c) {
        init(c);
        prunePlayer();
        List<Item> copy;
        synchronized (LOCK) {
            copy = new ArrayList<>(items);
        }
        if (copy.isEmpty()) {
            String upNext = playerUpNext(c);
            return upNext == null ? "Your queue is empty." : "Your queue is empty. The player's next song is " + upNext + ".";
        }
        StringBuilder sb = new StringBuilder(copy.size() == 1 ? "One song queued: " : copy.size() + " songs queued: ");
        for (int i = 0; i < copy.size(); i++) {
            if (i > 0) sb.append(i == copy.size() - 1 ? ", then " : ", ");
            sb.append(copy.get(i).label());
        }
        return sb.append('.').toString();
    }

    static String clear(Context c) {
        init(c);
        prunePlayer();
        // Apple Music's own Playing Next too (as its queue's Clear button does), when it's running.
        MusicBridge.QueueAnswer apple = Tools.playerRunning(app, false)
                ? MusicBridge.clearAppleQueue(app, APPLE_REMOVE_WAIT_MS) : null;
        boolean appleCleared = apple != null && apple.code == MusicBridge.QUEUE_QUEUED;
        int appleRemoved = appleCleared ? leadingNumber(apple.detail) : 0;
        int n;
        int left;
        synchronized (LOCK) {
            n = items.size();
            // Songs still in Apple Music's queue stay listed (they'll play).
            left = appleCleared ? 0 : playerCount();
            items.subList(left, items.size()).clear();
            save();
        }
        handler.post(MusicQueue::disarm);
        note("cleared " + n + ", apple: " + (apple == null ? "not running" : apple.toString()));
        if (n == 0 && appleRemoved == 0) return "The queue was already empty.";
        if (left == 0) return "Cleared the queue.";
        return "Cleared my queue, but " + (left == 1 ? "one song is" : left + " songs are")
                + " still in Apple Music's Up Next. Clear " + (left == 1 ? "it" : "them") + " in Apple Music.";
    }

    /** Removes a queued song by name, or "next"/"first" and "last"/"that"/"it". */
    static String remove(Context c, String what) {
        init(c);
        String w = what == null ? "" : what.toLowerCase(Locale.US).replaceAll("[.!?]+$", "").trim()
                .replaceAll("^(?:the|that|this)\\s+(?=(?:next|first|last)\\b)", "");
        prunePlayer();
        Item gone;
        synchronized (LOCK) {
            if (items.isEmpty()) return "There's nothing in the queue.";
            int pick = -1;
            if (w.matches("^(?:next|first)(?: (?:song|one|track))?$")) {
                pick = 0;
            } else if (w.matches("^(?:last|that|it|this|that song|this song|the last one|last (?:song|one|track))$")) {
                pick = items.size() - 1;
            } else {
                Set<String> said = Tools.songWords(w);
                int bestScore = 0;
                for (int i = 0; i < items.size(); i++) {
                    Set<String> words = Tools.songWords(items.get(i).label() + " " + items.get(i).query);
                    int score = 0;
                    for (String s : said) if (words.contains(s)) score++;
                    if (score > bestScore) {
                        bestScore = score;
                        pick = i;
                    }
                }
            }
            if (pick < 0) return "I couldn't find " + what + " in the queue.";
            gone = items.get(pick);
        }
        if (gone.inPlayer) {
            // In Apple Music's own queue: only it can take the song out.
            MusicBridge.QueueAnswer a = MusicBridge.removeFromAppleQueue(app,
                    gone.trackName == null || gone.trackName.isEmpty() ? gone.title : gone.trackName,
                    APPLE_REMOVE_WAIT_MS);
            note("apple queue remove " + gone.label() + " -> " + a);
            if (a.code != MusicBridge.QUEUE_QUEUED) {
                return "I couldn't take " + gone.label() + " out of Apple Music's Up Next. Remove it there.";
            }
        }
        synchronized (LOCK) {
            items.remove(gone);
            save();
        }
        note("removed " + gone.label());
        handler.post(MusicQueue::arm);
        return "Removed " + gone.label() + " from the queue.";
    }

    /** "3 removed" -> 3; 0 if it doesn't start with a number. */
    private static int leadingNumber(String s) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^\\d+").matcher(s == null ? "" : s);
        return m.find() ? Integer.parseInt(m.group()) : 0;
    }

    /**
     * "Skip" with songs queued: start the next queued song now. False if nothing is queued, or
     * if Apple Music's own queue has our songs next (its own skip plays them).
     */
    static boolean skip(Context c) {
        if (!hasOwnItems(c)) return false;
        if (applePlaysOursFirst()) return false;
        handler.post(() -> playNext("skip"));
        return true;
    }

    /** A new song was asked for ("play X"): it's coming in, so don't treat that as the end of a song. */
    static void songRequested(Context c) {
        init(c);
        startingUntil = SystemClock.uptimeMillis() + 15000;
    }

    /** For tests: what the queue and watcher are doing. */
    static String describe(Context c) {
        init(c);
        StringBuilder sb = new StringBuilder();
        sb.append(list(c)).append('\n');
        synchronized (LOCK) {
            for (Item it : items) {
                sb.append(it.inPlayer ? "  [in Apple Music's queue] " : "  [ours] ").append(it.label())
                        .append(" (").append(it.app)
                        .append(it.trackId == null || it.trackId.isEmpty() ? "" : " " + it.trackId).append(")\n");
            }
        }
        MediaController appleMc = Tools.session(c, Tools.APPLE_MUSIC);
        List<MediaSession.QueueItem> appleQueue = appleMc == null ? null : appleMc.getQueue();
        if (appleQueue != null) {
            PlaybackState st = appleMc.getPlaybackState();
            long active = st == null ? -1 : st.getActiveQueueItemId();
            sb.append("Apple Music's queue:");
            for (MediaSession.QueueItem q : appleQueue) {
                sb.append(q.getQueueId() == active ? " [" : " ").append(q.getDescription().getTitle())
                        .append(q.getQueueId() == active ? "]" : "").append(';');
            }
            sb.append('\n');
        }
        sb.append("watching: ").append(watched == null ? "nothing" : watched.getPackageName())
                .append(", now='").append(baseTitle).append("', player next='").append(playerNextTitle)
                .append("', remaining=").append(lastRemaining == Long.MAX_VALUE ? "?" : lastRemaining + "ms").append('\n');
        for (String pkg : new String[]{Tools.YT_MUSIC, Tools.APPLE_MUSIC}) {
            MediaController mc = Tools.session(c, pkg);
            if (mc == null) continue;
            PlaybackState st = mc.getPlaybackState();
            MediaMetadata md = mc.getMetadata();
            sb.append(pkg).append(": state=").append(st == null ? "?" : st.getState())
                    .append(" pos=").append(st == null ? "?" : st.getPosition())
                    .append(" speed=").append(st == null ? "?" : st.getPlaybackSpeed())
                    .append(" duration=").append(md == null ? "?" : md.getLong(MediaMetadata.METADATA_KEY_DURATION))
                    .append(" queue=").append(mc.getQueue() == null ? 0 : mc.getQueue().size()).append('\n');
        }
        synchronized (log) {
            sb.append(log);
        }
        return sb.toString();
    }

    /** For tests: jump to a few seconds before the end of the current song. */
    static void seekNearEnd(Context c, long beforeEndMs) {
        init(c);
        handler.post(() -> {
            arm();
            if (watched == null) return;
            MediaMetadata md = watched.getMetadata();
            long dur = md == null ? 0 : md.getLong(MediaMetadata.METADATA_KEY_DURATION);
            if (dur > beforeEndMs) watched.getTransportControls().seekTo(dur - beforeEndMs);
            note("seek to " + (dur - beforeEndMs) + "/" + dur);
            handler.postDelayed(MusicQueue::tick, 400);
        });
    }

    // ---- looking songs up ----

    private static Item resolve(String query, boolean youtube) {
        Item it = new Item();
        it.app = youtube ? YOUTUBE : APPLE;
        it.query = query;
        it.title = query;
        it.artist = "";
        Tools.Song song = null;
        try {
            song = Tools.findSong(query);
        } catch (Exception e) {
            note("song lookup failed: " + e);
        }
        if (song != null) {
            it.videoId = song.videoId;
            if (youtube || song.matched) {
                it.title = song.coreTitle();
                it.artist = song.artist;
            }
        }
        if (!youtube) {
            try {
                JSONObject t = song != null && song.matched
                        ? Tools.itunesTrack(song.coreTitle() + " by " + song.artist, true)
                        : Tools.itunesTrack(query, false);
                // Apple's search leaves out some originals (Radiohead's "Creep"): look through
                // the artist's catalogue, since Apple Music's own queue needs the catalogue id.
                if (t == null && song != null && song.matched) {
                    t = Tools.itunesArtistTrack(song.coreTitle(), song.artist);
                }
                if (t != null) {
                    it.trackUrl = t.optString("trackViewUrl", "");
                    long id = t.optLong("trackId", 0);
                    it.trackId = id > 0 ? String.valueOf(id) : "";
                    it.trackName = t.optString("trackName", "");
                    if (song == null || !song.matched) {
                        it.title = t.optString("trackName", it.title);
                        it.artist = t.optString("artistName", "");
                    }
                }
            } catch (Exception e) {
                note("itunes lookup failed: " + e);
            }
        }
        return it;
    }

    // ---- watching the player (handler thread) ----

    private static void arm() {
        Item first = firstOwn();
        if (first == null) {
            disarm();
            return;
        }
        String pkg = YOUTUBE.equals(first.app) ? Tools.YT_MUSIC : Tools.APPLE_MUSIC;
        MediaController c = Tools.session(app, pkg);
        if (c == null) {
            // Its player isn't running (closed, or the phone restarted): look again later.
            disarm();
            handler.removeCallbacks(TICK);
            handler.postDelayed(TICK, 30000);
            return;
        }
        if (watched == null || !watched.getSessionToken().equals(c.getSessionToken())) {
            disarm();
            watched = c;
            callback = new MediaController.Callback() {
                @Override
                public void onMetadataChanged(MediaMetadata metadata) {
                    tick();
                }

                @Override
                public void onPlaybackStateChanged(PlaybackState state) {
                    tick();
                }

                @Override
                public void onQueueChanged(List<MediaSession.QueueItem> queue) {
                    // YouTube Music moves its queue on a moment before it reports the new song:
                    // keep "what comes after the current song" tied to the song we know.
                    if (titleKey(watched).equals(baseTitle)) {
                        String next = playerNextTitle(watched);
                        if (!next.isEmpty()) playerNextTitle = next;
                    }
                }

                @Override
                public void onSessionDestroyed() {
                    note("player closed");
                    disarm();
                }
            };
            c.registerCallback(callback, handler);
            baseTitle = titleKey(c);
            playerNextTitle = playerNextTitle(c);
            lastRemaining = Long.MAX_VALUE;
            note("watching " + pkg + " now='" + baseTitle + "'");
        }
        tick();
    }

    private static void disarm() {
        handler.removeCallbacks(TICK);
        if (watched != null && callback != null) {
            try {
                watched.unregisterCallback(callback);
            } catch (Throwable ignored) {
            }
        }
        watched = null;
        callback = null;
    }

    private static void tick() {
        handler.removeCallbacks(TICK);
        if (watched == null) {
            if (hasOwnItems(app)) arm();
            return;
        }
        if (!hasOwnItems(app)) {
            disarm();
            return;
        }
        String now = titleKey(watched);
        if (!now.equals(baseTitle) && !now.isEmpty()) {
            onSongChanged(now);
            return;
        }
        PlaybackState st = watched.getPlaybackState();
        MediaMetadata md = watched.getMetadata();
        long dur = md == null ? 0 : md.getLong(MediaMetadata.METADATA_KEY_DURATION);
        if (st == null || dur <= 0) {
            handler.postDelayed(TICK, 5000);
            return;
        }
        boolean playing = st.getState() == PlaybackState.STATE_PLAYING;
        long pos = st.getPosition();
        if (playing && st.getLastPositionUpdateTime() > 0) {
            pos += (long) ((SystemClock.elapsedRealtime() - st.getLastPositionUpdateTime()) * st.getPlaybackSpeed());
        }
        long remaining = dur - pos;
        lastRemaining = remaining;
        if (!playing) {
            // Paused: a playback-state change wakes us; this is just a safety net.
            handler.postDelayed(TICK, 30000);
            return;
        }
        if (remaining <= END_MS && SystemClock.uptimeMillis() > startingUntil) {
            if (Tools.APPLE_MUSIC.equals(watched.getPackageName()) && applePlaysOursFirst()) {
                // Apple Music moves on to the songs we put in its own queue; ours come after.
                handler.postDelayed(TICK, 1000);
                return;
            }
            playNext("song ended");
            return;
        }
        long delay = remaining > 6000 ? Math.min(remaining - 4000, 20000) : Math.max(50, Math.min(200, remaining - END_MS));
        handler.postDelayed(TICK, delay);
    }

    private static void onSongChanged(String now) {
        String was = baseTitle;
        baseTitle = now;
        boolean ours = SystemClock.uptimeMillis() < startingUntil;
        Item started = takeStarted(now);
        if (started != null) {
            // A queued song is playing already (Apple Music got to one we put in its queue).
            note("song changed '" + was + "' -> '" + now + "' (queued song started: " + started.label() + ")");
            playerNextTitle = playerNextTitle(watched);
            lastRemaining = Long.MAX_VALUE;
            tick();
            return;
        }
        // The player moved on by itself (the song ended a moment before we caught it) or they
        // pressed next (it went to the player's own next song): play the queued song instead.
        boolean advanced = !ours && (lastRemaining < 3000
                || (!playerNextTitle.isEmpty() && now.equals(playerNextTitle)));
        note("song changed '" + was + "' -> '" + now + "'" + (ours ? " (requested)" : advanced ? " (advanced)" : " (they picked it)"));
        playerNextTitle = playerNextTitle(watched);
        lastRemaining = Long.MAX_VALUE;
        if (advanced && !(Tools.APPLE_MUSIC.equals(watched.getPackageName()) && applePlaysOursFirst())) {
            playNext("player moved on");
            return;
        }
        // A song they picked themselves: the queue simply follows it.
        tick();
    }

    private static void playNext(String why) {
        Item it;
        synchronized (LOCK) {
            int at = playerCount();
            if (at >= items.size()) return;
            it = items.remove(at);
            save();
        }
        note("playing queued (" + why + "): " + it.label());
        startingUntil = SystemClock.uptimeMillis() + 15000;
        try {
            if (YOUTUBE.equals(it.app)) {
                Tools.Song s = null;
                if (it.videoId != null && !it.videoId.isEmpty()) {
                    s = new Tools.Song();
                    s.videoId = it.videoId;
                    s.title = it.title;
                    s.artist = it.artist;
                    s.matched = true;
                }
                Tools.startYouTubeMusic(app, it.query, s);
            } else {
                // Apple's own name for the song when known: it's what Apple Music shows playing.
                String name = it.trackName != null && !it.trackName.isEmpty() ? it.trackName : it.title;
                JSONObject track = new JSONObject().put("trackName", name).put("artistName", it.artist);
                if (it.trackUrl != null && !it.trackUrl.isEmpty()) track.put("trackViewUrl", it.trackUrl);
                // The catalogue id plays exactly this song; Apple Music's search can pick another.
                if (it.trackId != null && !it.trackId.isEmpty()) track.put("trackId", it.trackId);
                Tools.startMusic(app, it.query, track);
            }
        } catch (Throwable t) {
            note("couldn't start it: " + t);
        }
        // Whatever is playing now is the new "current song"; the rest of the queue follows it.
        disarm();
        startingUntil = SystemClock.uptimeMillis() + 2000;
        arm();
    }

    // ---- helpers ----

    private static String titleKey(MediaController c) {
        MediaMetadata md = c == null ? null : c.getMetadata();
        return md == null ? "" : Tools.matchKey(md.getString(MediaMetadata.METADATA_KEY_TITLE));
    }

    /**
     * The title of the song the player itself would play after the current one, from its own
     * queue: the entry after the current song (found by title, since the player's "active item"
     * can already point at the next one).
     */
    private static String playerNextTitle(MediaController c) {
        try {
            List<MediaSession.QueueItem> queue = c == null ? null : c.getQueue();
            PlaybackState st = c == null ? null : c.getPlaybackState();
            String current = titleKey(c);
            if (queue == null || st == null || current.isEmpty()) return "";
            long active = st.getActiveQueueItemId();
            int at = -1;
            for (int i = 0; i < queue.size(); i++) {
                if (!current.equals(itemKey(queue.get(i)))) continue;
                if (at < 0 || queue.get(i).getQueueId() == active) at = i;
            }
            if (at >= 0 && at + 1 < queue.size()) return itemKey(queue.get(at + 1));
        } catch (Throwable ignored) {
        }
        return "";
    }

    private static String itemKey(MediaSession.QueueItem item) {
        CharSequence t = item == null ? null : item.getDescription().getTitle();
        return t == null ? "" : Tools.matchKey(t.toString());
    }

    /** "Song by Artist" the player would play next (for "what's next" with nothing queued). */
    private static String playerUpNext(Context c) {
        // Only the app that's playing, if one is (Apple Music's own queue is often just the
        // current song, and the other app's next song would be misleading).
        String[] order = playing(c, Tools.APPLE_MUSIC) ? new String[]{Tools.APPLE_MUSIC}
                : playing(c, Tools.YT_MUSIC) ? new String[]{Tools.YT_MUSIC}
                : new String[]{Tools.YT_MUSIC, Tools.APPLE_MUSIC};
        for (String pkg : order) {
            MediaController mc = Tools.session(c, pkg);
            if (mc == null) continue;
            try {
                List<MediaSession.QueueItem> queue = mc.getQueue();
                PlaybackState st = mc.getPlaybackState();
                if (queue == null || st == null) continue;
                long active = st.getActiveQueueItemId();
                for (int i = 0; i + 1 < queue.size(); i++) {
                    if (queue.get(i).getQueueId() == active) {
                        android.media.MediaDescription d = queue.get(i + 1).getDescription();
                        String t = d.getTitle() == null ? "" : d.getTitle().toString();
                        String a = d.getSubtitle() == null ? "" : d.getSubtitle().toString();
                        if (!t.isEmpty()) return t + (a.isEmpty() ? "" : " by " + a);
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static boolean playing(Context c, String pkg) {
        MediaController mc = Tools.session(c, pkg);
        PlaybackState st = mc == null ? null : mc.getPlaybackState();
        return st != null && st.getState() == PlaybackState.STATE_PLAYING;
    }

    /** Of our own songs (not those in Apple Music's queue), the ones matching the title. LOCK held. */
    private static void removeMatching(String title) {
        String key = Tools.matchKey(title);
        for (int i = items.size() - 1; i >= 0; i--) {
            if (!items.get(i).inPlayer && Tools.matchKey(items.get(i).title).equals(key)) items.remove(i);
        }
    }

    /** How many songs at the front of the list are in Apple Music's own queue. LOCK held. */
    private static int playerCount() {
        int n = 0;
        while (n < items.size() && items.get(n).inPlayer) n++;
        return n;
    }

    /** The next song we start ourselves. */
    private static Item firstOwn() {
        synchronized (LOCK) {
            int at = playerCount();
            return at < items.size() ? items.get(at) : null;
        }
    }

    /**
     * Songs we put in Apple Music's own queue are still to come, and our next song is for Apple
     * Music too: then Apple Music plays those first and ours waits.
     */
    private static boolean applePlaysOursFirst() {
        prunePlayer();
        Item first = firstOwn();
        synchronized (LOCK) {
            return playerCount() > 0 && (first == null || APPLE.equals(first.app));
        }
    }

    /** A queued song that is playing now: taken off the list (it's under way). */
    private static Item takeStarted(String nowKey) {
        if (nowKey == null || nowKey.isEmpty()) return null;
        Item started = null;
        synchronized (LOCK) {
            int own = playerCount();
            for (int i = 0; i < items.size() && started == null; i++) {
                Item it = items.get(i);
                // Any of Apple Music's (it plays them in its own order); of ours only the next.
                boolean match = it.inPlayer ? it.playerKey().equals(nowKey)
                        : i == own && Tools.matchKey(it.title).equals(nowKey);
                if (match) started = items.remove(i);
            }
            if (started != null) save();
        }
        return started;
    }

    /**
     * Forgets songs we put in Apple Music's queue once they've played or are gone from it (it's
     * their only record of being there). Only the part of its queue after the current song counts.
     */
    private static void prunePlayer() {
        synchronized (LOCK) {
            if (playerCount() == 0) return;
        }
        // Not running: it can't be checked (Apple Music keeps its queue for when it's back).
        List<String> upcoming = upcomingInApple(Tools.session(app, Tools.APPLE_MUSIC));
        if (upcoming == null) return;
        List<String> gone = new ArrayList<>();
        synchronized (LOCK) {
            for (int i = playerCount() - 1; i >= 0; i--) {
                Item it = items.get(i);
                if (!upcoming.remove(it.playerKey())) gone.add(items.remove(i).label());
            }
            if (!gone.isEmpty()) save();
        }
        for (String label : gone) note("no longer in Apple Music's queue: " + label);
    }

    /** Titles (match keys) in Apple Music's queue after the current song; null if unknown. */
    private static List<String> upcomingInApple(MediaController mc) {
        try {
            List<MediaSession.QueueItem> queue = mc == null ? null : mc.getQueue();
            PlaybackState st = mc == null ? null : mc.getPlaybackState();
            if (queue == null || st == null) return null;
            long active = st.getActiveQueueItemId();
            int at = -1;
            for (int i = 0; i < queue.size() && at < 0; i++) {
                if (queue.get(i).getQueueId() == active) at = i;
            }
            if (at < 0) {
                String current = titleKey(mc);
                for (int i = 0; i < queue.size() && at < 0; i++) {
                    if (!current.isEmpty() && current.equals(itemKey(queue.get(i)))) at = i;
                }
            }
            if (at < 0) return null;
            List<String> keys = new ArrayList<>();
            for (int i = at + 1; i < queue.size(); i++) keys.add(itemKey(queue.get(i)));
            return keys;
        } catch (Throwable t) {
            return null;
        }
    }

    /** How often the title is in Apple Music's queue (anywhere); -1 if it can't be read. */
    private static int countInAppleQueue(String key) {
        try {
            MediaController mc = Tools.session(app, Tools.APPLE_MUSIC);
            List<MediaSession.QueueItem> queue = mc == null ? null : mc.getQueue();
            if (queue == null) return -1;
            int n = 0;
            for (MediaSession.QueueItem q : queue) if (key.equals(itemKey(q))) n++;
            return n;
        } catch (Throwable t) {
            return -1;
        }
    }

    private static void save() {
        try {
            JSONArray a = new JSONArray();
            for (Item it : items) a.put(it.toJson());
            new Prefs(app).setMusicQueue(a.toString());
        } catch (Exception ignored) {
        }
    }

    private static void note(String line) {
        synchronized (log) {
            log.append(new java.text.SimpleDateFormat("HH:mm:ss", Locale.US).format(new java.util.Date()))
                    .append(' ').append(line).append('\n');
            if (log.length() > 6000) log.delete(0, log.indexOf("\n", log.length() - 5000) + 1);
        }
        android.util.Log.i("MusicQueue", line);
        if (app != null) TestReport.write(app, "queue-log.txt", log.toString());
    }
}
