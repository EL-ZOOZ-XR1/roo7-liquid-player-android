package com.zeyadmousa.roo7player;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.graphics.drawable.Icon;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaMetadataRetriever;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.audiofx.Equalizer;
import android.media.audiofx.LoudnessEnhancer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.Log;
import android.view.KeyEvent;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Random;

/** MediaSession + notification so Roo7 appears in the Android notification shade. */
public class Roo7MediaService extends Service {
    private static final String TAG = "Roo7Media";
    private static final String CHANNEL_ID = "roo7_playback";
    private static final int NOTIFICATION_ID = 7707;

    static final String ACTION_UPDATE = "com.zeyadmousa.roo7player.UPDATE";
    static final String ACTION_META = "com.zeyadmousa.roo7player.META";
    static final String ACTION_STOP = "com.zeyadmousa.roo7player.STOP";
    static final String ACTION_CONTROL = "com.zeyadmousa.roo7player.CONTROL";
    static final String ACTION_PROGRESS = "com.zeyadmousa.roo7player.PROGRESS";
    static final String ACTION_PLAYBACK_LOAD = "com.zeyadmousa.roo7player.PLAYBACK_LOAD";
    static final String ACTION_PLAYBACK_COMMAND = "com.zeyadmousa.roo7player.PLAYBACK_COMMAND";
    static final String ACTION_PLAYBACK_SEEK = "com.zeyadmousa.roo7player.PLAYBACK_SEEK";
    static final String ACTION_PLAYBACK_EQ = "com.zeyadmousa.roo7player.PLAYBACK_EQ";
    static final String ACTION_PLAYBACK_VOLUME = "com.zeyadmousa.roo7player.PLAYBACK_VOLUME";
    static final String ACTION_PLAYBACK_CROSSFADE = "com.zeyadmousa.roo7player.PLAYBACK_CROSSFADE";
    static final String EXTRA_JSON = "json";
    static final String EXTRA_COMMAND = "command";
    static final String EXTRA_MS = "ms";
    static final String EXTRA_PERCENT = "percent";
    static final String EXTRA_TITLE = "title";
    static final String EXTRA_ARTIST = "artist";
    static final String EXTRA_ALBUM_ID = "albumId";
    static final String EXTRA_MEDIA_ID = "mediaId";
    static final String EXTRA_PLAYING = "playing";
    static final String EXTRA_CONTROL = "control";
    static final String EXTRA_FAVORITE = "favorite";
    static final String EXTRA_POSITION = "position";
    static final String EXTRA_DURATION = "duration";

    private MediaSession mediaSession;
    private String title = "Roo7 Liquid Player";
    private String artist = "Offline music";
    private long albumId = 0;
    private long mediaId = 0;
    private boolean playing = false;
    private boolean favorite = false;
    private long position = 0;
    private long duration = 0;
    private Bitmap cachedArt;
    private long cachedAlbumId = -1;
    private long cachedMediaId = -1;
    private Notification lastNotification;
    private boolean foregroundPosted;
    private boolean notificationDismissed = false;   // user tapped the notification X; stays hidden until a new song plays

    /* Phase 1: the native MediaPlayer owns the audio. The WebView only sends
       commands and draws the UI from the events below. */
    private MediaPlayer player;
    private Equalizer equalizer;
    private LoudnessEnhancer loudness;
    private AudioManager audioManager;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Random random = new Random();
    private final int[] eqLevels = { 0, 0, 0, 0, 0 };
    private int volumePercent = 100;
    private boolean prepared;
    private boolean pendingPlay;
    private boolean resumeOnFocusGain;
    private boolean playRequested;
    private int rampToken;
    private String trackKey = "";
    private long lastSpectrumPost;
    private long lastStatePost;
    private int rampInMs = 260;
    private int rampOutMs = 180;
    private int crossfadeMs = 0;
    private boolean endFadeStarted;
    private boolean ducked;
    private boolean buffering;

    private final AudioManager.OnAudioFocusChangeListener focusListener =
        new AudioManager.OnAudioFocusChangeListener() {
            @Override public void onAudioFocusChange(int change) {
                if (change == AudioManager.AUDIOFOCUS_LOSS) {
                    resumeOnFocusGain = false;
                    ducked = false;
                    pausePlayback();
                } else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                    resumeOnFocusGain = playRequested;
                    ducked = false;
                    pausePlayback();
                } else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
                    // Notification sounds: keep playing quietly, do not stop.
                    ducked = true;
                    rampVolume(1f, 0.22f, 180);
                } else if (change == AudioManager.AUDIOFOCUS_GAIN) {
                    boolean shouldResume = resumeOnFocusGain;
                    resumeOnFocusGain = false;
                    if (ducked) {
                        ducked = false;
                        rampVolume(0.22f, 1f, 200);
                    }
                    if (shouldResume) startPlayback();
                }
            }
        };

    /**
     * Small metadata-only intent. The old version put the full base64 cover in
     * the extras; a 1024px JPEG exceeded the binder transaction and crashed the
     * app the moment a song started. The service resolves artwork itself.
     */
    static void update(Context context, String title, String artist, long albumId, long mediaId,
                       boolean playing, boolean favorite, long position, long duration) {
        try {
            Intent i = new Intent(context, Roo7MediaService.class);
            i.setAction(ACTION_UPDATE);
            i.putExtra(EXTRA_TITLE, title == null ? "" : title);
            i.putExtra(EXTRA_ARTIST, artist == null ? "" : artist);
            i.putExtra(EXTRA_ALBUM_ID, albumId);
            i.putExtra(EXTRA_MEDIA_ID, mediaId);
            i.putExtra(EXTRA_PLAYING, playing);
            i.putExtra(EXTRA_FAVORITE, favorite);
            i.putExtra(EXTRA_POSITION, Math.max(0, position));
            i.putExtra(EXTRA_DURATION, Math.max(0, duration));
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(i);
            else context.startService(i);
        } catch (Exception ignored) {
            // Background start restrictions: the notification will appear the
            // next time the app is visible and calls update again.
        }
    }

    /** JS -> native: metadata-only refresh (Favorites, edited titles, duration).
        It never touches playing state: the MediaPlayer owns that in Phase 1. */
    static void meta(Context context, String json) {
        try {
            Intent i = new Intent(context, Roo7MediaService.class);
            i.setAction(ACTION_META);
            i.putExtra(EXTRA_JSON, json == null ? "{}" : json);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(i);
            else context.startService(i);
        } catch (Exception ignored) {}
    }

    /** Cheap progress-only tick; does not rebuild metadata or decode the cover. */
    static void progress(Context context, long position, long duration) {
        try {
            Intent i = new Intent(context, Roo7MediaService.class);
            i.setAction(ACTION_PROGRESS);
            i.putExtra(EXTRA_POSITION, Math.max(0, position));
            i.putExtra(EXTRA_DURATION, Math.max(0, duration));
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(i);
            else context.startService(i);
        } catch (Exception ignored) {}
    }

    static void stop(Context context) {
        try {
            Intent i = new Intent(context, Roo7MediaService.class);
            i.setAction(ACTION_STOP);
            context.startService(i);
        } catch (Exception ignored) {}
    }

    private static void bridgeCommand(Context context, String action, Intent intent) {
        try {
            intent.setAction(action);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent);
            else context.startService(intent);
        } catch (Exception ignored) {}
    }

    /** WebView -> native: load one track and optionally start it. */
    static void load(Context context, String json) {
        Intent i = new Intent(context, Roo7MediaService.class);
        i.putExtra(EXTRA_JSON, json == null ? "{}" : json);
        bridgeCommand(context, ACTION_PLAYBACK_LOAD, i);
    }

    /** WebView -> native: play, pause or toggle. */
    static void command(Context context, String command) {
        Intent i = new Intent(context, Roo7MediaService.class);
        i.putExtra(EXTRA_COMMAND, command == null ? "" : command);
        bridgeCommand(context, ACTION_PLAYBACK_COMMAND, i);
    }

    static void seek(Context context, long ms) {
        Intent i = new Intent(context, Roo7MediaService.class);
        i.putExtra(EXTRA_MS, Math.max(0, ms));
        bridgeCommand(context, ACTION_PLAYBACK_SEEK, i);
    }

    static void setEq(Context context, String json) {
        Intent i = new Intent(context, Roo7MediaService.class);
        i.putExtra(EXTRA_JSON, json == null ? "[]" : json);
        bridgeCommand(context, ACTION_PLAYBACK_EQ, i);
    }

    static void setVolume(Context context, int percent) {
        Intent i = new Intent(context, Roo7MediaService.class);
        i.putExtra(EXTRA_PERCENT, percent);
        bridgeCommand(context, ACTION_PLAYBACK_VOLUME, i);
    }

    /** Live Crossfade slider sync; no track reload needed. */
    static void setCrossfade(Context context, int ms) {
        Intent i = new Intent(context, Roo7MediaService.class);
        i.putExtra(EXTRA_MS, ms);
        bridgeCommand(context, ACTION_PLAYBACK_CROSSFADE, i);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        createChannel();
        mediaSession = new MediaSession(this, "Roo7LiquidPlayer");
        mediaSession.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        mediaSession.setSessionActivity(openAppPendingIntent());
        mediaSession.setMediaButtonReceiver(mediaButtonPendingIntent());
        mediaSession.setCallback(new MediaSession.Callback() {
            // The WebView owns the queue and the play/pause flag. Routing these
            // through it keeps the notification, lock screen and app on one
            // state, instead of toggling a stale native flag and restarting.
            @Override public void onPlay() { Roo7Bridge.sendControl("play"); }
            @Override public void onPause() { Roo7Bridge.sendControl("pause"); }
            @Override public void onPlayFromMediaId(String mediaId, android.os.Bundle extras) { Roo7Bridge.sendControl("play"); }
            @Override public void onSkipToNext() { control("next"); }
            @Override public void onSkipToPrevious() { control("prev"); }
            @Override public void onSeekTo(long pos) { control("seek:" + Math.max(0, pos)); }
            @Override public void onStop() { control("pause"); stopSelf(); }
            @Override public void onCustomAction(String action, android.os.Bundle extras) {
                control(action);
                // "close" only hides the notification; it never stops the service
                // or the app (see the control() branch below).
            }
        });
        mediaSession.setActive(true);
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "Roo7 playback", NotificationManager.IMPORTANCE_LOW);
        ch.setDescription("Music playing in Roo7 Liquid Player");
        ch.setShowBadge(false);
        ch.enableVibration(false);
        ch.setSound(null, null);
        ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        nm.createNotificationChannel(ch);
    }

    private PendingIntent openAppPendingIntent() {
        Intent i = new Intent(this, MainActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(this, 1, i,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private PendingIntent controlPendingIntent(String tag, String control) {
        Intent i = new Intent(this, Roo7MediaService.class);
        i.setAction("stop".equals(tag) ? ACTION_STOP : ACTION_CONTROL);
        i.putExtra(EXTRA_CONTROL, control);
        return PendingIntent.getService(this, tag.hashCode(), i,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private PendingIntent mediaButtonPendingIntent() {
        Intent i = new Intent(this, Roo7MediaService.class);
        i.setAction(Intent.ACTION_MEDIA_BUTTON);
        return PendingIntent.getService(this, 99, i,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** Phase 1 dispatch: transport lives here; queue-aware actions stay in JS. */
    private void control(String action) {
        if (action == null) return;
        // JS uses this when it falls back to the compatible HTML audio path:
        // the service must stop owning a failed player before the UI takes over.
        if ("release".equals(action)) {
            releasePlayer();
            updatePlaybackState();
            safeRefresh();
            return;
        }
        if (action.startsWith("seek:")) {
            try { seekTo(Long.parseLong(action.substring(5))); }
            catch (NumberFormatException ignored) {}
            return;
        }
        if ("play".equals(action)) { startPlayback(); return; }
        if ("pause".equals(action)) { pausePlayback(); return; }
        // The notification's Play/Pause button must follow the app's own flag;
        // a native-only toggle used to resume from 0 when the two disagreed.
        if ("playpause".equals(action)) { Roo7Bridge.sendControl("playpause"); return; }
        // Only the WebView knows the captured playlist / folder / shuffle scope,
        // Favorites and the close-stack, so those keep the existing bridge.
        if ("close".equals(action)) {
            // Remove the notification only; playback and the app keep running.
            // The card reappears when the next song starts playing.
            notificationDismissed = true;
            try { stopForeground(STOP_FOREGROUND_REMOVE); }
            catch (Throwable ignored) {}
            foregroundPosted = false;
            return;
        }
        Roo7Bridge.sendControl(action);
    }

    private boolean requestFocus() {
        if (audioManager == null) return true;
        try {
            return audioManager.requestAudioFocus(focusListener,
                AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        } catch (Throwable t) {
            return true;
        }
    }

    private void startPlayback() {
        // A new song starts: bring the notification card back if the user
        // dismissed it earlier.
        notificationDismissed = false;
        foregroundPosted = false;
        if (player == null) {
            // The process was reclaimed while Roo7 sat in the background: the
            // service owns no player, so a "play" would be silently ignored.
            // Ask the WebView to hand the current song over again.
            sendEvent("{\"type\":\"reload\",\"id\":\"" + safe(trackKey) +
                "\",\"position\":" + Math.max(0, position) +
                ",\"duration\":" + Math.max(0, duration) + "}");
            return;
        }
        if (!prepared) { pendingPlay = true; return; }
        if (!requestFocus()) {
            sendPlaybackError("Audio focus denied", "focus");
            return;
        }
        try {
            player.start();
            playing = true;
            playRequested = true;
            ducked = false;
            endFadeStarted = false;
            rampVolume(0.12f, 1f, rampInMs);
            updatePlaybackState();
            safeRefresh();
            sendState("state");
        } catch (Throwable t) {
            Log.e(TAG, "native play failed", t);
            sendPlaybackError("Playback failed", "start");
        }
    }

    private void pausePlayback() {
        playRequested = false;
        endFadeStarted = false;
        if (player != null && prepared) {
            // Freeze the exact MediaPlayer clock so the lock-screen counter
            // settles on the real position instead of an old 240 ms tick.
            try { position = Math.max(0, player.getCurrentPosition()); } catch (Throwable ignored) {}
            try { player.pause(); } catch (Throwable ignored) {}
            rampVolume(1f, 0.12f, rampOutMs);
        }
        playing = false;
        updatePlaybackState();
        safeRefresh();
        sendState("state");
    }

    private void rampVolume(final float from, final float to, final int ms) {
        final int token = ++rampToken;
        final long start = SystemClock.uptimeMillis();
        main.post(new Runnable() {
            @Override public void run() {
                if (token != rampToken || player == null) return;
                float p = Math.min(1f, (SystemClock.uptimeMillis() - start) / (float) Math.max(1, ms));
                float v = from + (to - from) * p;
                try { player.setVolume(Math.max(0.001f, v), Math.max(0.001f, v)); } catch (Throwable ignored) {}
                if (p < 1f) main.postDelayed(this, 30);
            }
        });
    }

    private void seekTo(long ms) {
        position = Math.max(0, ms);
        if (player != null && prepared) {
            try {
                int max = Math.max(0, player.getDuration() - 200);
                player.seekTo((int) Math.min(position, max));
            } catch (Throwable ignored) {}
        }
        // A user seek cancels the automatic end-fade; restore a normal level.
        if (endFadeStarted && position + crossfadeMs + 300 < duration) {
            endFadeStarted = false;
            if (!ducked) rampVolume(0.12f, 1f, 160);
        }
        updatePlaybackState();
        safeRefresh();
        sendState("state");
    }

    /** WebView -> native: one small JSON object, no file data over the bridge. */
    private void loadTrack(String json) {
        try {
            JSONObject o = new JSONObject(json == null ? "{}" : json);
            long mediaIdFromJs = o.optLong("mediaId", 0);
            String uriText = o.optString("uri", "");
            trackKey = o.optString("id", "");
            title = o.optString("title", "Roo7 Liquid Player");
            artist = o.optString("artist", "Offline music");
            albumId = o.optLong("albumId", 0);
            mediaId = mediaIdFromJs;
            favorite = o.optBoolean("favorite", false);
            position = o.optLong("position", 0);
            duration = o.optLong("duration", 0);
            volumePercent = o.optInt("volume", volumePercent);
            rampInMs = Math.max(120, Math.min(1100, o.optInt("fadeIn", rampInMs)));
            rampOutMs = Math.max(100, Math.min(600, o.optInt("fadeOut", rampOutMs)));
            crossfadeMs = Math.max(0, Math.min(12000, o.optInt("crossfade", crossfadeMs)));
            JSONArray eq = o.optJSONArray("eq");
            if (eq != null) for (int i = 0; i < Math.min(5, eq.length()); i++) eqLevels[i] = eq.optInt(i, eqLevels[i]);

            releasePlayer();
            // Set the intent AFTER releasePlayer(): it clears pendingPlay when
            // it tears down the previous MediaPlayer. Clearing it here used to
            // make every new song load silently instead of auto-playing.
            playing = o.optBoolean("playing", false);
            pendingPlay = playing;
            playRequested = playing;
            player = new MediaPlayer();
            try { player.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK); } catch (Throwable ignored) {}
            player.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build());
            player.setVolume(0.12f, 0.12f);
            buffering = true;
            player.setOnPreparedListener(mp -> {
                prepared = true;
                buffering = false;
                duration = Math.max(duration, mp.getDuration());
                applyEffects();
                setVolumePercent(volumePercent);
                if (position > 0 && position < mp.getDuration()) mp.seekTo((int) position);
                updateSession();
                safeRefresh();
                sendState("ready");
                if (pendingPlay) { pendingPlay = false; startPlayback(); }
            });
            player.setOnCompletionListener(mp -> {
                playing = false;
                playRequested = false;
                buffering = false;
                position = 0;
                updatePlaybackState();
                safeRefresh();
                sendEvent("{\"type\":\"ended\"}");
            });
            player.setOnErrorListener((mp, what, extra) -> {
                Log.e(TAG, "MediaPlayer error " + what + "/" + extra);
                playing = false;
                playRequested = false;
                buffering = false;
                sendPlaybackError("This song cannot be played", what + "/" + extra);
                return true;
            });

            Uri source;
            if (mediaId > 0) {
                source = android.content.ContentUris.withAppendedId(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, mediaId);
            } else if (uriText != null && uriText.length() > 0) {
                source = Uri.parse(uriText);
            } else {
                buffering = false;
                sendPlaybackError("Missing song source", "source");
                return;
            }
            player.setDataSource(this, source);
            player.prepareAsync();
            updateSession();
            safeRefresh();
            startProgressTicker();
        } catch (Throwable t) {
            Log.e(TAG, "native load failed", t);
            buffering = false;
            sendPlaybackError("Could not load this song", "load");
        }
    }

    private void applyEffects() {
        releaseEffects();
        if (player == null) return;
        int session = player.getAudioSessionId();
        try {
            equalizer = new Equalizer(0, session);
            equalizer.setEnabled(true);
            short min = equalizer.getBandLevelRange()[0];
            short max = equalizer.getBandLevelRange()[1];
            int bands = Math.min(5, equalizer.getNumberOfBands());
            for (int i = 0; i < bands; i++) {
                int mb = Math.max(min, Math.min(max, eqLevels[i] * 100));
                equalizer.setBandLevel((short) i, (short) mb);
            }
        } catch (Throwable t) {
            equalizer = null;
        }
        if (volumePercent > 100 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            try {
                loudness = new LoudnessEnhancer(session);
                loudness.setEnabled(true);
                loudness.setTargetGain((volumePercent - 100) * 12);
            } catch (Throwable t) {
                loudness = null;
            }
        }
    }

    private void releaseEffects() {
        try { if (equalizer != null) equalizer.release(); } catch (Throwable ignored) {}
        try { if (loudness != null) loudness.release(); } catch (Throwable ignored) {}
        equalizer = null;
        loudness = null;
    }

    private void setEqFromJson(String json) {
        try {
            JSONArray a = new JSONArray(json == null ? "[]" : json);
            for (int i = 0; i < Math.min(5, a.length()); i++) eqLevels[i] = a.optInt(i, eqLevels[i]);
            if (equalizer != null) {
                short min = equalizer.getBandLevelRange()[0];
                short max = equalizer.getBandLevelRange()[1];
                int bands = Math.min(5, equalizer.getNumberOfBands());
                for (int i = 0; i < bands; i++) {
                    equalizer.setBandLevel((short) i,
                        (short) Math.max(min, Math.min(max, eqLevels[i] * 100)));
                }
            }
        } catch (Throwable ignored) {}
    }

    private void setVolumePercent(int percent) {
        volumePercent = Math.max(0, Math.min(200, percent));
        if (audioManager != null) {
            try {
                int max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                int level = Math.round(max * Math.min(100, volumePercent) / 100f);
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, level, 0);
            } catch (Throwable ignored) {}
        }
        if (volumePercent > 100 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            try {
                if (loudness == null && player != null) {
                    loudness = new LoudnessEnhancer(player.getAudioSessionId());
                }
                if (loudness != null) {
                    loudness.setEnabled(true);
                    loudness.setTargetGain((volumePercent - 100) * 12);
                }
            } catch (Throwable ignored) {}
        } else if (loudness != null) {
            try { loudness.setEnabled(false); } catch (Throwable ignored) {}
        }
    }

    private void releasePlayer() {
        main.removeCallbacksAndMessages(null);
        rampToken++;
        releaseEffects();
        if (player != null) {
            try { player.reset(); } catch (Throwable ignored) {}
            try { player.release(); } catch (Throwable ignored) {}
            player = null;
        }
        prepared = false;
        pendingPlay = false;
        playing = false;
        playRequested = false;
        buffering = false;
        endFadeStarted = false;
        ducked = false;
    }

    private void sendEvent(String json) {
        Roo7Bridge.sendPlaybackEvent(json);
    }

    /** Error events carry the id + code so the UI can name the exact failure
        and, if needed, switch that session to the compatible audio path. */
    private void sendPlaybackError(String message, String code) {
        sendEvent("{\"type\":\"error\",\"id\":\"" + safe(trackKey) +
            "\",\"message\":\"" + safe(message) +
            "\",\"code\":\"" + safe(code == null ? "-" : code) + "\",\"fallback\":true}");
    }

    private void sendState(String type) {
        long pos = position;
        long dur = duration;
        if (player != null && prepared) {
            try {
                pos = Math.max(0, player.getCurrentPosition());
                position = pos;
                dur = Math.max(dur, player.getDuration());
                duration = dur;
            } catch (Throwable ignored) {}
        }
        sendEvent("{\"type\":\"" + type + "\",\"id\":\"" + safe(trackKey) +
            "\",\"position\":" + pos + ",\"duration\":" + dur +
            ",\"playing\":" + (playing ? "true" : "false") + "}");
    }

    private static String safe(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    /** A light synthetic spectrum keeps the mirrored wave alive without asking
        for RECORD_AUDIO. It is driven by the real playing state. */
    private void postSpectrum() {
        long now = SystemClock.uptimeMillis();
        if (now - lastSpectrumPost < 55 || !playing) return;
        lastSpectrumPost = now;
        StringBuilder sb = new StringBuilder(220);
        sb.append("{\"type\":\"spectrum\",\"levels\":[");
        double t = now / 1000.0;
        for (int i = 0; i < 48; i++) {
            double tilt = 0.85 - 0.55 * (i / 47.0);
            double wave = 0.5 + 0.5 * Math.sin(t * (2.1 + i * 0.07) + i * 0.63);
            double fine = 0.5 + 0.5 * Math.sin(t * 7.3 + i * 1.7);
            int v = (int) Math.max(8, Math.min(235,
                255 * tilt * (0.35 + 0.45 * wave + 0.2 * fine + random.nextDouble() * 0.12)));
            if (i > 0) sb.append(',');
            sb.append(v);
        }
        sb.append("]}");
        Roo7Bridge.sendSpectrum(sb.toString());
    }

    private final Runnable progressTick = new Runnable() {
        @Override public void run() {
            if (player != null && prepared && playing) {
                try {
                    position = Math.max(0, player.getCurrentPosition());
                    duration = Math.max(duration, player.getDuration());
                } catch (Throwable ignored) {}
                // Native equivalent of the old Web Audio end-of-track fade:
                // the service fades its own MediaPlayer over the final seconds
                // of the Crossfade setting; JS still decides what plays next.
                long remaining = duration - position;
                if (crossfadeMs > 0 && remaining > 60 && remaining <= crossfadeMs && !endFadeStarted) {
                    endFadeStarted = true;
                    if (!ducked) rampVolume(1f, 0.001f, (int) remaining);
                } else if (endFadeStarted && remaining > crossfadeMs + 300) {
                    endFadeStarted = false;
                    if (!ducked) rampVolume(0.12f, 1f, 160);
                }
                updatePlaybackState();
                long now = SystemClock.uptimeMillis();
                if (now - lastStatePost > 900) {
                    lastStatePost = now;
                    sendState("progress");
                    if (now - lastNotificationPost > 2000) {
                        lastNotificationPost = now;
                        safeRefresh();
                    }
                }
                postSpectrum();
            }
            main.postDelayed(this, 240);
        }
    };
    private long lastNotificationPost;

    private void startProgressTicker() {
        main.removeCallbacks(progressTick);
        main.postDelayed(progressTick, 240);
    }

    /**
     * One notification post per update. Posting a bare notification first and
     * the real MediaStyle card a moment later made MIUI rebuild (and sometimes
     * drop) the card every two seconds.
     */
    private void postForeground(Notification n) {
        if (n == null) return;
        try {
            if (!foregroundPosted) {
                startForeground(NOTIFICATION_ID, n);
                foregroundPosted = true;
            } else {
                NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                if (nm != null) nm.notify(NOTIFICATION_ID, n);
            }
            lastNotification = n;
        } catch (Throwable t) {
            Log.e(TAG, "post notification failed", t);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // Fulfil the foreground-service contract before doing ANY artwork or
        // MediaSession work. If a later step throws, Android already saw the
        // notification and will not kill the app for a missed start.
        if (!foregroundPosted) {
            postForeground(lastNotification != null ? lastNotification : baseBuilder(null).build());
        }

        if (intent != null) {
            String action = intent.getAction();
            if (ACTION_STOP.equals(action)) {
                // pausePlayback() already reports the new state to JS. Sending a
                // second JS pause here made the UI call playbackCommand("pause")
                // back into this service and could relaunch it after stopSelf().
                pausePlayback();
                stopSelf();
                return START_NOT_STICKY;
            }
            if (ACTION_CONTROL.equals(action)) {
                String cmd = intent.getStringExtra(EXTRA_CONTROL);
                control(cmd);
                if ("close".equals(cmd)) {
                    stopSelf();
                    return START_NOT_STICKY;
                }
                safeRefresh();
                return START_STICKY;
            }
            // Phase 1 control plane from the WebView. All payloads stay small:
            // metadata, IDs, numbers — never base64 cover art.
            if (ACTION_PLAYBACK_LOAD.equals(action)) {
                loadTrack(intent.getStringExtra(EXTRA_JSON));
                return START_STICKY;
            }
            if (ACTION_PLAYBACK_COMMAND.equals(action)) {
                control(intent.getStringExtra(EXTRA_COMMAND));
                return START_STICKY;
            }
            if (ACTION_PLAYBACK_SEEK.equals(action)) {
                seekTo(intent.getLongExtra(EXTRA_MS, 0));
                return START_STICKY;
            }
            if (ACTION_PLAYBACK_EQ.equals(action)) {
                setEqFromJson(intent.getStringExtra(EXTRA_JSON));
                return START_STICKY;
            }
            if (ACTION_PLAYBACK_VOLUME.equals(action)) {
                setVolumePercent(intent.getIntExtra(EXTRA_PERCENT, volumePercent));
                return START_STICKY;
            }
            if (ACTION_PLAYBACK_CROSSFADE.equals(action)) {
                crossfadeMs = Math.max(0, Math.min(12000, intent.getIntExtra(EXTRA_MS, crossfadeMs)));
                if (endFadeStarted && crossfadeMs == 0) {
                    endFadeStarted = false;
                    if (!ducked) rampVolume(0.12f, 1f, 160);
                }
                return START_STICKY;
            }
            if (ACTION_META.equals(action)) {
                applyMetaJson(intent.getStringExtra(EXTRA_JSON));
                safeRefresh();
                return START_STICKY;
            }
            if (ACTION_PROGRESS.equals(action)) {
                position = intent.getLongExtra(EXTRA_POSITION, 0);
                duration = intent.getLongExtra(EXTRA_DURATION, 0);
                try { updatePlaybackState(); } catch (Throwable ignored) {}
                postForeground(buildNotification());
                return START_STICKY;
            }
            if (Intent.ACTION_MEDIA_BUTTON.equals(action)) {
                KeyEvent key = intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
                if (key != null && mediaSession != null) {
                    try { mediaSession.getController().dispatchMediaButtonEvent(key); }
                    catch (Throwable ignored) {}
                }
                return START_STICKY;
            }
            if (ACTION_UPDATE.equals(action)) {
                title = intent.getStringExtra(EXTRA_TITLE);
                artist = intent.getStringExtra(EXTRA_ARTIST);
                albumId = intent.getLongExtra(EXTRA_ALBUM_ID, 0);
                mediaId = intent.getLongExtra(EXTRA_MEDIA_ID, 0);
                playing = intent.getBooleanExtra(EXTRA_PLAYING, false);
                favorite = intent.getBooleanExtra(EXTRA_FAVORITE, false);
                position = intent.getLongExtra(EXTRA_POSITION, 0);
                duration = intent.getLongExtra(EXTRA_DURATION, 0);
                if (title == null || title.isEmpty()) title = "Roo7 Liquid Player";
                if (artist == null || artist.isEmpty()) artist = "Offline music";
            }
        }
        safeRefresh();
        return START_STICKY;
    }

    /** Metadata-only: never flips playing, so notification sync cannot fight
        the real MediaPlayer state after a Favorites or title edit. */
    private void applyMetaJson(String json) {
        try {
            JSONObject o = new JSONObject(json == null ? "{}" : json);
            String id = o.optString("id", "");
            if (!id.isEmpty()) trackKey = id;
            title = o.optString("title", title);
            artist = o.optString("artist", artist);
            albumId = o.optLong("albumId", albumId);
            mediaId = o.optLong("mediaId", mediaId);
            favorite = o.optBoolean("favorite", favorite);
            // Once prepared, MediaPlayer is the only clock. A favourite/title
            // edit arrives with a JS position mirror that can be ~1 s stale;
            // accepting it made the lock-screen seek bar jump backwards.
            if (player == null || !prepared) {
                long p = o.optLong("position", -1);
                if (p >= 0) position = p;
                long d = o.optLong("duration", -1);
                if (d > 0) duration = d;
            }
            if (title == null || title.isEmpty()) title = "Roo7 Liquid Player";
            if (artist == null || artist.isEmpty()) artist = "Offline music";
            updateSession();
        } catch (Throwable ignored) {}
    }

    /** Never let artwork/MetaData errors escape into the main thread. */
    private void safeRefresh() {
        if (notificationDismissed) return;   // user dismissed the card; stay quiet until a new song plays
        try {
            updateSession();
            postForeground(buildNotification());
        } catch (Throwable t) {
            Log.e(TAG, "notification refresh failed", t);
            try { postForeground(baseBuilder(null).build()); }
            catch (Throwable ignored) {}
        }
    }

    private void updateSession() {
        updateMetadata();
        updatePlaybackState();
    }

    private void updateMetadata() {
        if (mediaSession == null) return;
        MediaMetadata.Builder meta = new MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, artist)
            .putString(MediaMetadata.METADATA_KEY_ALBUM, "Roo7 Liquid Player")
            .putString(MediaMetadata.METADATA_KEY_MEDIA_ID,
                (trackKey == null || trackKey.isEmpty()) ? String.valueOf(mediaId) : trackKey)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, Math.max(0, duration))
            .setBitmapDimensionLimit(256);
        Bitmap artBitmap = currentArt();
        if (artBitmap != null) {
            meta.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, artBitmap);
        } else if (albumId > 0) {
            Uri art = android.content.ContentUris.withAppendedId(
                MediaStore.Audio.Albums.EXTERNAL_CONTENT_URI, albumId);
            meta.putString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI, art.toString());
        }
        mediaSession.setMetadata(meta.build());
    }

    /** Cheap state update so the lock-screen progress follows the song. */
    private void updatePlaybackState() {
        if (mediaSession == null) return;
        long actions = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE |
            PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT |
            PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_STOP |
            PlaybackState.ACTION_SEEK_TO;
        PlaybackState.Builder state = new PlaybackState.Builder()
            .setActions(actions)
            // Give the system an update time so it extrapolates the lock-screen
            // clock/seek bar between our lightweight progress ticks.
            .setState(buffering ? PlaybackState.STATE_BUFFERING
                    : (playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED),
                position, 1f, SystemClock.elapsedRealtime());
        state.addCustomAction(new PlaybackState.CustomAction.Builder(
            "favorite", favorite ? "Unlike" : "Like",
            favorite ? R.drawable.ic_stat_heart_filled : R.drawable.ic_stat_heart).build());
        state.addCustomAction(new PlaybackState.CustomAction.Builder(
            "close", "Close Roo7", R.drawable.ic_stat_close).build());
        mediaSession.setPlaybackState(state.build());
    }

    /** Decode artwork natively, once per song; never carried over the JS bridge. */
    private Bitmap currentArt() {
        if (cachedArt != null && cachedAlbumId == albumId && cachedMediaId == mediaId) return cachedArt;
        cachedAlbumId = albumId;
        cachedMediaId = mediaId;
        cachedArt = null;
        if (albumId > 0) {
            try {
                Uri uri = android.content.ContentUris.withAppendedId(
                    MediaStore.Audio.Albums.EXTERNAL_CONTENT_URI, albumId);
                Bitmap bm = ImageDecoder.decodeBitmap(
                    ImageDecoder.createSource(getContentResolver(), uri),
                    (decoder, info, src) -> {
                        int w = info.getSize().getWidth();
                        int h = info.getSize().getHeight();
                        if (w > ART_MAX || h > ART_MAX) {
                            double scale = Math.min((double) ART_MAX / w, (double) ART_MAX / h);
                            decoder.setTargetSize(
                                Math.max(1, (int) (w * scale)),
                                Math.max(1, (int) (h * scale)));
                        }
                        decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                    });
                cachedArt = scaleCover(bm);
            } catch (Throwable t) {
                Log.e(TAG, "album art decode failed", t);
            }
        }
        if (cachedArt == null && mediaId > 0) {
            MediaMetadataRetriever retriever = new MediaMetadataRetriever();
            try {
                Uri uri = android.content.ContentUris.withAppendedId(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, mediaId);
                retriever.setDataSource(this, uri);
                byte[] picture = retriever.getEmbeddedPicture();
                if (picture != null) {
                    BitmapFactory.Options bounds = new BitmapFactory.Options();
                    bounds.inJustDecodeBounds = true;
                    BitmapFactory.decodeByteArray(picture, 0, picture.length, bounds);
                    BitmapFactory.Options options = new BitmapFactory.Options();
                    options.inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight);
                    Bitmap bm = BitmapFactory.decodeByteArray(picture, 0, picture.length, options);
                    if (bm != null) cachedArt = scaleCover(bm);
                }
            } catch (Throwable t) {
                Log.e(TAG, "embedded art decode failed", t);
            } finally {
                try { retriever.release(); } catch (Throwable ignored) {}
            }
        }
        return cachedArt;
    }

    private static final int ART_MAX = 256;

    private static int sampleSize(int w, int h) {
        if (w <= 0 || h <= 0) return 1;
        int n = (int) Math.floor(Math.min((double) w / ART_MAX, (double) h / ART_MAX));
        return Math.max(1, n);
    }

    private static Bitmap scaleCover(Bitmap bm) {
        int w = bm.getWidth();
        int h = bm.getHeight();
        if (w <= ART_MAX && h <= ART_MAX) return bm;
        double scale = Math.min((double) ART_MAX / w, (double) ART_MAX / h);
        return Bitmap.createScaledBitmap(bm,
            Math.max(1, (int) (w * scale)), Math.max(1, (int) (h * scale)), true);
    }

    private Notification.Builder baseBuilder(Bitmap art) {
        Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
            ? new Notification.Builder(this, CHANNEL_ID)
            : new Notification.Builder(this);
        b.setSmallIcon(R.drawable.ic_stat_roo7)
            .setContentTitle(title)
            .setContentText(artist)
            .setContentIntent(openAppPendingIntent())
            .setDeleteIntent(controlPendingIntent("close", "close"))
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            // Xiaomi/Samsung/OnePlus draw their own media card when we expose a
            // plain MediaStyle + MediaSession. Forcing a colour here made MIUI
            // repaint it incorrectly, so Roo7 supplies metadata only.
            .setOnlyAlertOnce(true)
            .setAutoCancel(false)
            // A media foreground notification must never be swipe-dismissible;
            // that is the main reason it "disappeared" on MIUI while paused.
            .setOngoing(true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        } else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            b.setPriority(Notification.PRIORITY_HIGH);
        }
        if (art != null) b.setLargeIcon(art);
        return b;
    }

    /**
     * Plain MediaStyle notification. No RemoteViews: Samsung, Xiaomi, OnePlus,
     * Pixel and every other OEM themes this themselves, so the card matches the
     * phone instead of fighting it. Standard actions also keep the lock-screen
     * controls and headset buttons working.
     */
    private Notification buildNotification() {
        Notification.Builder b = null;
        try {
            b = baseBuilder(currentArt());
            b.addAction(new Notification.Action.Builder(
                Icon.createWithResource(this, R.drawable.ic_stat_prev), "Previous",
                controlPendingIntent("prev", "prev")).build());
            b.addAction(new Notification.Action.Builder(
                Icon.createWithResource(this, playing ? R.drawable.ic_stat_pause : R.drawable.ic_stat_play),
                playing ? "Pause" : "Play",
                controlPendingIntent("playpause", "playpause")).build());
            b.addAction(new Notification.Action.Builder(
                Icon.createWithResource(this, R.drawable.ic_stat_next), "Next",
                controlPendingIntent("next", "next")).build());
            b.addAction(new Notification.Action.Builder(
                Icon.createWithResource(this, favorite ? R.drawable.ic_stat_heart_filled : R.drawable.ic_stat_heart),
                favorite ? "Unlike" : "Like",
                controlPendingIntent("favorite", "favorite")).build());
            b.addAction(new Notification.Action.Builder(
                Icon.createWithResource(this, R.drawable.ic_stat_close), "Close Roo7",
                controlPendingIntent("close", "close")).build());
            b.setStyle(new Notification.MediaStyle()
                .setMediaSession(mediaSession == null ? null : mediaSession.getSessionToken())
                .setShowActionsInCompactView(0, 1, 2));
            return b.build();
        } catch (Throwable t) {
            Log.e(TAG, "notification build failed", t);
            try { return baseBuilder(null).build(); }
            catch (Throwable ignored) { return null; }
        }
    }

    @Override
    public void onDestroy() {
        main.removeCallbacksAndMessages(null);
        releasePlayer();
        if (audioManager != null) {
            try { audioManager.abandonAudioFocus(focusListener); } catch (Throwable ignored) {}
        }
        if (mediaSession != null) {
            mediaSession.setActive(false);
            mediaSession.release();
            mediaSession = null;
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
