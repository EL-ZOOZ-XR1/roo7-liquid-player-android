package com.zeyadmousa.roo7player;

import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.media.AudioManager;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.util.Base64;
import android.util.LruCache;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.util.Locale;

/** Native bridge exposed to the offline WebView as window.Roo7Android. */
public class Roo7Bridge {
    private final MainActivity activity;
    private final WebView webView;
    private final LruCache<Long, String> coverCache = new LruCache<>(20);
    private final LruCache<Long, String[]> metadataCache = new LruCache<>(64);
    private static Roo7Bridge active;
    private boolean destroyed;
    private Uri sharedAudioUri;
    private Boolean pendingPermissionResult = null;

    Roo7Bridge(MainActivity activity, WebView webView) {
        this.activity = activity;
        this.webView = webView;
        active = this;
    }

    /** Forward notification / media-button controls back into the WebView UI. */
    static void sendControl(final String action) {
        final Roo7Bridge bridge = active;
        if (bridge == null || bridge.destroyed || action == null) return;
        final String safe = JSONObject.quote(action);
        try {
            bridge.webView.post(new Runnable() {
                @Override public void run() {
                    if (bridge.destroyed) return;
                    try {
                        bridge.webView.evaluateJavascript(
                            "window.roo7MediaControl && window.roo7MediaControl(" + safe + ");", null);
                    } catch (Throwable ignored) {}
                }
            });
        } catch (Throwable ignored) {}
    }

    /** Native playback service -> WebView: typed state/event (Phase 1). */
    static void sendPlaybackEvent(final String json) {
        final Roo7Bridge bridge = active;
        if (bridge == null || bridge.destroyed || json == null) return;
        final String safe = JSONObject.quote(json);
        try {
            bridge.webView.post(new Runnable() {
                @Override public void run() {
                    if (bridge.destroyed) return;
                    try {
                        bridge.webView.evaluateJavascript(
                            "window.roo7PlaybackEvent && window.roo7PlaybackEvent(" + safe + ");", null);
                    } catch (Throwable ignored) {}
                }
            });
        } catch (Throwable ignored) {}
    }

    /** Native playback service -> WebView: 48-band visualiser levels. */
    static void sendSpectrum(final String json) {
        final Roo7Bridge bridge = active;
        if (bridge == null || bridge.destroyed || json == null) return;
        final String safe = JSONObject.quote(json);
        try {
            bridge.webView.post(new Runnable() {
                @Override public void run() {
                    if (bridge.destroyed) return;
                    try {
                        bridge.webView.evaluateJavascript(
                            "window.roo7Spectrum && window.roo7Spectrum(" + safe + ");", null);
                    } catch (Throwable ignored) {}
                }
            });
        } catch (Throwable ignored) {}
    }

    /** Called when the hosting WebView is torn down. */
    void destroy() {
        destroyed = true;
        if (active == this) active = null;
    }

    /** Keep the Android notification shade in sync with the WebView player. */
    @JavascriptInterface
    public void notifyMedia(String json) {
        try {
            JSONObject o = new JSONObject(json == null ? "{}" : json);
            Roo7MediaService.update(activity,
                o.optString("title"), o.optString("artist"),
                o.optLong("albumId", 0), o.optLong("mediaId", 0),
                o.optBoolean("playing", false), o.optBoolean("favorite", false),
                o.optLong("position", 0), o.optLong("duration", 0));
        } catch (Exception ignored) {}
    }

    /** Lightweight progress tick so the notification bar moves without a full rebuild. */
    @JavascriptInterface
    public void notifyProgress(long position, long duration) {
        try { Roo7MediaService.progress(activity, position, duration); } catch (Exception ignored) {}
    }

    /* ---- Native Phase 1 control plane ---------------------------------- */

    /** JS -> native: hand one track to the service-owned MediaPlayer. */
    @JavascriptInterface
    public void playbackLoad(String json) {
        try { Roo7MediaService.load(activity, json); } catch (Exception ignored) {}
    }

    /** JS -> native: play / pause / toggle. Queue-aware actions stay in JS. */
    @JavascriptInterface
    public void playbackCommand(String command) {
        try { Roo7MediaService.command(activity, command); } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public void playbackSeek(long ms) {
        try { Roo7MediaService.seek(activity, ms); } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public void playbackEq(String json) {
        try { Roo7MediaService.setEq(activity, json); } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public void playbackVolume(int percent) {
        try { Roo7MediaService.setVolume(activity, percent); } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public void playbackCrossfade(int ms) {
        try { Roo7MediaService.setCrossfade(activity, ms); } catch (Exception ignored) {}
    }

    /** Metadata-only refresh (favorite/title/duration); never touches playback. */
    @JavascriptInterface
    public void notifyMeta(String json) {
        try { Roo7MediaService.meta(activity, json); } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public String getAppInfo() {
        try {
            JSONObject o = new JSONObject();
            o.put("name", "Roo7 Liquid Player");
            o.put("version", "1.2.0");
            o.put("platform", "ANDROID 11+");
            o.put("offline", true);
            return o.toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    /**
     * 100% in Roo7 means 100% of this phone's music stream. Above 100% the
     * Web Audio boost takes over and the device stream stays at maximum.
     */
    @JavascriptInterface
    public void setDeviceVolume(int percent) {
        try {
            AudioManager am = (AudioManager) activity.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            int level = Math.round(max * Math.max(0, Math.min(100, percent)) / 100f);
            am.setStreamVolume(AudioManager.STREAM_MUSIC, level, 0);
        } catch (Exception ignored) {}
    }

    /** Opens the system image picker used by Rename / Edit cover. */
    @JavascriptInterface
    public void pickImage() {
        try {
            activity.runOnUiThread(new Runnable() {
                @Override public void run() { activity.pickCoverImage(); }
            });
        } catch (Exception ignored) {}
    }

    /** Opens the picker for the Settings > Backdrop from phone row. */
    @JavascriptInterface
    public void pickBackdropImage() {
        try {
            activity.runOnUiThread(new Runnable() {
                @Override public void run() { activity.pickBackdropImage(); }
            });
        } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public boolean hasAudioPermission() {
        return activity.hasAudioPermission();
    }

    @JavascriptInterface
    public void closeApp() {
        activity.runOnUiThread(new Runnable() {
            @Override public void run() { activity.finish(); }
        });
    }

    @JavascriptInterface
    public void requestStoragePermission() {
        activity.runOnUiThread(new Runnable() {
            @Override public void run() { activity.requestAudioPermission(); }
        });
    }

    @JavascriptInterface
    public void openAppSettings() {
        activity.runOnUiThread(new Runnable() {
            @Override public void run() {
                try {
                    Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                    i.setData(Uri.parse("package:" + activity.getPackageName()));
                    activity.startActivity(i);
                } catch (Exception ignored) {}
            }
        });
    }

    /** MIUI and other skins need this screen to allow a media notification. */
    @JavascriptInterface
    public void openNotificationSettings() {
        activity.runOnUiThread(new Runnable() {
            @Override public void run() {
                try {
                    Intent i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
                    i.putExtra(Settings.EXTRA_APP_PACKAGE, activity.getPackageName());
                    activity.startActivity(i);
                } catch (Throwable t) {
                    try {
                        Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                        i.setData(Uri.parse("package:" + activity.getPackageName()));
                        activity.startActivity(i);
                    } catch (Exception ignored) {}
                }
            }
        });
    }

    void setSharedAudio(Uri uri) {
        this.sharedAudioUri = uri;
        String safe = JSONObject.quote(uri.toString());
        webView.evaluateJavascript(
            "window.roo7OnOpenAudio && window.roo7OnOpenAudio(" + safe + ");", null);
    }

    @JavascriptInterface
    public String getSharedAudioUri() {
        return sharedAudioUri == null ? "" : sharedAudioUri.toString();
    }

    @JavascriptInterface
    public String getSharedAudioName() {
        if (sharedAudioUri == null) return "";
        String name = "";
        try (Cursor c = activity.getContentResolver().query(sharedAudioUri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) name = c.getString(idx);
            }
        } catch (Exception ignored) {}
        if (name.isEmpty() && sharedAudioUri.getLastPathSegment() != null) name = sharedAudioUri.getLastPathSegment();
        return name.isEmpty() ? "Shared song" : name;
    }

    /** Called by MainActivity after the permission dialog closes. */
    void notifyPermissionResult(boolean granted) {
        // Store the result too: the WebView may not have finished parsing its
        // script when the permission dialog is dismissed, so evaluateJavascript
        // alone can lose the event.
        pendingPermissionResult = granted;
        webView.evaluateJavascript(
            "window.roo7OnPermissionResult && window.roo7OnPermissionResult(" + granted + ");", null);
    }

    /** Consumed once by the mobile UI during startup. */
    @JavascriptInterface
    public String consumePermissionResult() {
        Boolean value = pendingPermissionResult;
        pendingPermissionResult = null;
        if (value == null) return "";
        try {
            JSONObject o = new JSONObject();
            o.put("granted", value);
            return o.toString();
        } catch (Exception e) {
            return "";
        }
    }

    @JavascriptInterface
    public String getAudioLibrary() {
        JSONArray result = new JSONArray();
        String[] projection = new String[] {
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.RELATIVE_PATH,
            MediaStore.Audio.Media.DATE_ADDED,
            MediaStore.Audio.Media.IS_MUSIC,
            MediaStore.Audio.Media.IS_RINGTONE,
            MediaStore.Audio.Media.IS_NOTIFICATION,
            MediaStore.Audio.Media.IS_ALARM
        };

        // Only real music. WhatsApp/Telegram voice notes are audio files but
        // are not marked as music; they also live in messaging folders.
        String selection =
            "is_music = 1" +
            " AND COALESCE(duration,0) >= 15000" +
            " AND COALESCE(is_ringtone,0) = 0" +
            " AND COALESCE(is_notification,0) = 0" +
            " AND COALESCE(is_alarm,0) = 0";

        // Folder exclusions are applied in Java on RELATIVE_PATH. Pushing 13
        // LIKE clauses into MediaStore made the very first scan painfully slow
        // on large libraries; is_music + duration already do the heavy filter.
        String[] args = null;

        Cursor cursor = null;
        try {
            cursor = activity.getContentResolver().query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                args,
                MediaStore.Audio.Media.DATE_ADDED + " DESC"
            );
            if (cursor == null) return result.toString();

            int idxId = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID);
            int idxTitle = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE);
            int idxArtist = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST);
            int idxDisplay = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME);
            int idxAlbum = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID);
            int idxDuration = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION);
            int idxRel = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.RELATIVE_PATH);
            String[] excludedFolders = new String[] {
                "whatsapp", "telegram", "messenger", "signal", "viber",
                "discord", "voice notes", "voice audio", "recordings",
                "ringtones", "notifications", "alarms", "sounds"
            };
            int idxAdded = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED);

            while (cursor.moveToNext()) {
                long id = cursor.getLong(idxId);
                long albumId = cursor.getLong(idxAlbum);
                long durationMs = cursor.getLong(idxDuration);
                String rel = cursor.getString(idxRel);
                if (rel == null) rel = "";
                String lowerRel = rel.toLowerCase(java.util.Locale.ROOT);
                boolean excluded = false;
                for (String folder : excludedFolders) {
                    if (lowerRel.contains(folder)) { excluded = true; break; }
                }
                if (excluded) continue;
                String displayName = idxDisplay >= 0 ? cursor.getString(idxDisplay) : "";
                // MediaStore tags first; embedded ID3 fallback is deferred until
                // a song is actually opened (see readTags()), so startup stays quick.
                String title = stripTrackNumber(firstNonEmpty(cursor.getString(idxTitle), displayName));
                String artist = clean(cursor.getString(idxArtist));
                if (artist.isEmpty() || artist.equalsIgnoreCase("unknown") || artist.equals("<unknown>")) {
                    artist = "Unknown artist";
                }
                if (rel.trim().isEmpty()) rel = "Phone Music";

                Uri mediaUri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id);
                // Always play through MediaStore's content:// URI. A raw file path
                // is unreliable on Android 11+ scoped storage and can be blocked
                // when the WebView loads from file:///android_asset/.
                String playUrl = mediaUri.toString();

                JSONObject o = new JSONObject();
                o.put("id", "ms-" + id);
                o.put("mediaId", id);
                o.put("albumId", albumId);
                o.put("title", clean(title));
                o.put("artist", clean(artist));
                o.put("folder", clean(folderFromPath(rel)));
                o.put("relativePath", rel);
                o.put("durationMs", durationMs);
                // Covers are fetched lazily by getCoverArt() so a large library
                // does not push megabytes of base64 through the bridge at once.
                o.put("playUrl", playUrl);
                o.put("addedAt", cursor.getLong(idxAdded) * 1000L);
                result.put(o);
            }
        } catch (Exception ignored) {
        } finally {
            if (cursor != null) cursor.close();
        }
        return result.toString();
    }

    @JavascriptInterface
    public String getCoverArt(String albumIdText) {
        try {
            long albumId = Long.parseLong(albumIdText);
            return getCoverDataUri(albumId);
        } catch (Exception e) {
            return "";
        }
    }

    /** Fallback for songs whose album has no MediaStore album-art entry. */
    @JavascriptInterface
    public String getEmbeddedCover(String mediaIdText) {
        long id;
        try { id = Long.parseLong(mediaIdText); } catch (Exception e) { return ""; }
        if (id <= 0) return "";
        String cached = coverCache.get(-id);
        if (cached != null) return cached;
        String result = "";
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            Uri uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id);
            retriever.setDataSource(activity, uri);
            byte[] picture = retriever.getEmbeddedPicture();
            if (picture != null) {
                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(picture, 0, picture.length, bounds);
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inSampleSize = coverSampleSize(bounds.outWidth, bounds.outHeight);
                Bitmap bitmap = BitmapFactory.decodeByteArray(picture, 0, picture.length, options);
                if (bitmap != null) {
                    bitmap = scaleCover(bitmap);
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 82, out);
                    result = "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
                    bitmap.recycle();
                }
            }
        } catch (Throwable ignored) {
        } finally {
            try { retriever.release(); } catch (Throwable ignored) {}
        }
        coverCache.put(-id, result);
        return result;
    }

    private static final int COVER_MAX = 640;

    private static int coverSampleSize(int w, int h) {
        if (w <= 0 || h <= 0) return 1;
        int n = (int) Math.floor(Math.min((double) w / COVER_MAX, (double) h / COVER_MAX));
        return Math.max(1, n);
    }

    private static Bitmap scaleCover(Bitmap bm) {
        int w = bm.getWidth();
        int h = bm.getHeight();
        if (w <= COVER_MAX && h <= COVER_MAX) return bm;
        double scale = Math.min((double) COVER_MAX / w, (double) COVER_MAX / h);
        return Bitmap.createScaledBitmap(bm,
            Math.max(1, (int) (w * scale)), Math.max(1, (int) (h * scale)), true);
    }

    private String getCoverDataUri(long albumId) {
        if (albumId <= 0) return "";
        String cached = coverCache.get(albumId);
        if (cached != null) return cached;

        String result = "";
        try {
            Uri uri = ContentUris.withAppendedId(MediaStore.Audio.Albums.EXTERNAL_CONTENT_URI, albumId);
            ImageDecoder.Source source = ImageDecoder.createSource(activity.getContentResolver(), uri);
            Bitmap bitmap = ImageDecoder.decodeBitmap(source, (decoder, info, src) -> {
                int w = info.getSize().getWidth();
                int h = info.getSize().getHeight();
                if (w > COVER_MAX || h > COVER_MAX) {
                    double scale = Math.min((double) COVER_MAX / w, (double) COVER_MAX / h);
                    decoder.setTargetSize(Math.max(1, (int) (w * scale)), Math.max(1, (int) (h * scale)));
                }
                decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            });
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            bitmap.compress(Bitmap.CompressFormat.JPEG, 82, out);
            result = "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
            bitmap.recycle();
        } catch (Throwable ignored) {
        }
        coverCache.put(albumId, result);
        return result;
    }

    /** MediaStore often stores the file name as TITLE; prefer embedded tags. */
    private String[] readTags(long id) {
        String[] cached = metadataCache.get(id);
        if (cached != null) return cached;
        String title = "";
        String artist = "";
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            Uri uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id);
            retriever.setDataSource(activity, uri);
            title = nullToEmpty(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE));
            artist = nullToEmpty(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST));
        } catch (Exception ignored) {
        } finally {
            try { retriever.release(); } catch (Exception ignored) {}
        }
        String[] out = new String[] { title, artist };
        metadataCache.put(id, out);
        return out;
    }

    private String resolveTitle(String mediaTitle, String displayName, long id) {
        String title = stripTrackNumber(firstNonEmpty(mediaTitle, displayName));
        if (title.isEmpty() || looksLikeFilename(title)) {
            String tagged = stripTrackNumber(readTags(id)[0]);
            if (!tagged.isEmpty() && !looksLikeFilename(tagged)) title = tagged;
        }
        return clean(title.isEmpty() ? "Untitled" : title);
    }

    private String resolveArtist(String mediaArtist, long id) {
        String artist = clean(mediaArtist);
        if (artist.isEmpty() || artist.equalsIgnoreCase("unknown") || artist.equals("<unknown>")) {
            artist = clean(readTags(id)[1]);
        }
        if (artist.isEmpty() || artist.equalsIgnoreCase("unknown") || artist.equals("<unknown>")) {
            artist = "Unknown artist";
        }
        return artist;
    }

    private static String stripTrackNumber(String s) {
        String v = clean(s).replaceFirst("(?i)\\.(mp3|m4a|aac|flac|ogg|wav|opus|wma|ape|alac)$", "");
        return clean(v.replaceFirst("^[0-9٠-٩]{1,3}[\\s\\-._\\)]+", ""));
    }

    private static boolean looksLikeFilename(String s) {
        String v = clean(s);
        if (v.isEmpty()) return true;
        if (v.matches("^[0-9٠-٩]{1,3}[\\s\\-._\\)]+.*$")) return true;
        if (v.matches("(?i).*\\.(mp3|m4a|aac|flac|ogg|wav|opus|wma|ape|alac)$")) return true;
        return v.contains("_") || v.contains(" - ");
    }

    private static String firstNonEmpty(String... values) {
        for (String v : values) if (v != null && !v.trim().isEmpty()) return v;
        return "";
    }

    private static String nullToEmpty(String s) { return s == null ? "" : s; }

    private static String clean(String s) {
        if (s == null) return "";
        return s.replace("<", "").replace(">", "").replace("\n", " ").trim();
    }

    private static String folderFromPath(String relativePath) {
        String p = relativePath == null ? "" : relativePath.replace('\\', '/');
        String[] parts = p.split("/");
        if (parts.length >= 2 && !parts[parts.length - 2].trim().isEmpty()) return parts[parts.length - 2];
        if (parts.length == 1 && !parts[0].trim().isEmpty()) return parts[0];
        return "Phone Music";
    }

    private static String formatDuration(long ms) {
        if (ms <= 0) return "--:--";
        long total = ms / 1000;
        long mins = total / 60;
        long secs = total % 60;
        return String.format(Locale.US, "%d:%02d", mins, secs);
    }
}
