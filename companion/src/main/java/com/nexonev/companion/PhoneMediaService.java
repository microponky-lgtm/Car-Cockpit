package com.nexonev.companion;

import android.content.ComponentName;
import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.SystemClock;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Base64;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.lang.ref.WeakReference;
import java.util.List;

/**
 * Captures live Android Auto / YouTube Music / Spotify track metadata, extrapolated position,
 * play/pause state, and cached 72x72 JPEG album art on the phone, plus executes Play/Pause/Next/Prev from TBox.
 */
public class PhoneMediaService extends NotificationListenerService {

    private static WeakReference<PhoneMediaService> instanceRef;
    private static volatile JSONObject latestMediaJson;
    private static volatile String lastTitle = "";
    private static volatile String cachedArtTitle = "";
    private static volatile String cachedArtUri = "";

    private MediaController activeController;

    public static JSONObject getLatestMediaSnapshot() {
        PhoneMediaService svc = instanceRef != null ? instanceRef.get() : null;
        if (svc != null) svc.bindAndRead(false);
        return latestMediaJson;
    }

    public static boolean executeRemoteCommand(String cmd) {
        PhoneMediaService svc = instanceRef != null ? instanceRef.get() : null;
        if (svc == null) return false;
        if (svc.activeController == null) svc.bindAndRead(false);
        MediaController mc = svc.activeController;
        if (mc == null) return false;
        try {
            MediaController.TransportControls tc = mc.getTransportControls();
            if (tc == null) return false;
            if ("next".equals(cmd)) tc.skipToNext();
            else if ("prev".equals(cmd)) tc.skipToPrevious();
            else {
                PlaybackState st = mc.getPlaybackState();
                boolean playing = st != null && (st.getState() == PlaybackState.STATE_PLAYING
                        || st.getState() == PlaybackState.STATE_BUFFERING);
                if (playing) tc.pause();
                else tc.play();
            }
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    private final MediaController.Callback cb = new MediaController.Callback() {
        @Override
        public void onMetadataChanged(MediaMetadata metadata) {
            emitFrom(activeController, true);
        }

        @Override
        public void onPlaybackStateChanged(PlaybackState state) {
            emitFrom(activeController, false);
        }

        @Override
        public void onSessionDestroyed() {
            activeController = null;
            bindAndRead(false);
        }
    };

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        instanceRef = new WeakReference<>(this);
        bindAndRead(false);
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        instanceRef = new WeakReference<>(this);
        bindAndRead(false);
    }

    private void bindAndRead(boolean fromMeta) {
        try {
            MediaSessionManager msm = (MediaSessionManager) getSystemService(Context.MEDIA_SESSION_SERVICE);
            if (msm == null) return;
            List<MediaController> list = msm.getActiveSessions(new ComponentName(this, PhoneMediaService.class));
            if (list == null || list.isEmpty()) {
                if (latestMediaJson != null) {
                    try { latestMediaJson.put("playing", false); } catch (Exception ignored) {}
                }
                CompanionRelayService.liveSongPill = "No audio";
                return;
            }

            MediaController chosen = list.get(0);
            for (MediaController mc : list) {
                PlaybackState ps = mc.getPlaybackState();
                if (ps != null && (ps.getState() == PlaybackState.STATE_PLAYING
                        || ps.getState() == PlaybackState.STATE_BUFFERING)) {
                    chosen = mc;
                    break;
                }
            }
            if (activeController != chosen) {
                if (activeController != null) {
                    try { activeController.unregisterCallback(cb); } catch (Exception ignored) {}
                }
                activeController = chosen;
                activeController.registerCallback(cb);
            }
            emitFrom(activeController, fromMeta);
        } catch (Exception ignored) {}
    }

    private void emitFrom(MediaController mc, boolean fromMeta) {
        if (mc == null) return;
        try {
            MediaMetadata meta = mc.getMetadata();
            PlaybackState st = mc.getPlaybackState();
            if (meta == null) return;
            String title = meta.getString(MediaMetadata.METADATA_KEY_TITLE);
            if (title == null || title.isEmpty()) return;
            String artist = meta.getString(MediaMetadata.METADATA_KEY_ARTIST);
            if (artist == null || artist.isEmpty()) {
                artist = meta.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
            }
            long durMs = Math.max(0L, meta.getLong(MediaMetadata.METADATA_KEY_DURATION));
            boolean playing = st != null && (st.getState() == PlaybackState.STATE_PLAYING
                    || st.getState() == PlaybackState.STATE_BUFFERING);
            long posMs = 0L;
            if (st != null) {
                posMs = Math.max(0L, st.getPosition());
                if (playing && st.getLastPositionUpdateTime() > 0) {
                    long delta = Math.max(0L, SystemClock.elapsedRealtime() - st.getLastPositionUpdateTime());
                    float speed = st.getPlaybackSpeed() > 0f ? st.getPlaybackSpeed() : 1.0f;
                    posMs += (long) (delta * speed);
                }
            }
            if (!title.equals(lastTitle) && fromMeta) posMs = 0L;
            if (durMs > 0 && posMs > durMs) posMs = durMs;
            lastTitle = title;

            String art = extractArtCached(title, meta);
            JSONObject obj = new JSONObject();
            obj.put("title", title);
            obj.put("artist", artist != null ? artist : "");
            obj.put("playing", playing);
            if (durMs > 0) obj.put("duration", (int) (durMs / 1000L));
            obj.put("pos", (int) (posMs / 1000L));
            obj.put("art", art);
            latestMediaJson = obj;
            CompanionRelayService.notifyMediaChanged();
        } catch (Exception ignored) {}
    }

    private String extractArtCached(String title, MediaMetadata meta) {
        if (title.equals(cachedArtTitle) && !cachedArtUri.isEmpty()) return cachedArtUri;
        Bitmap bmp = meta.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (bmp == null) bmp = meta.getBitmap(MediaMetadata.METADATA_KEY_ART);
        if (bmp == null) bmp = meta.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
        if (bmp == null) {
            cachedArtTitle = title;
            cachedArtUri = "";
            return "";
        }
        Bitmap scaled = null;
        try {
            scaled = Bitmap.createScaledBitmap(bmp, 72, 72, true);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            scaled.compress(Bitmap.CompressFormat.JPEG, 72, out);
            cachedArtTitle = title;
            cachedArtUri = "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
            return cachedArtUri;
        } catch (Exception ignored) {
            return "";
        } finally {
            if (scaled != null && scaled != bmp) {
                try { scaled.recycle(); } catch (Exception ignored) {}
            }
        }
    }

    @Override
    public void onDestroy() {
        if (activeController != null) {
            try { activeController.unregisterCallback(cb); } catch (Exception ignored) {}
            activeController = null;
        }
        super.onDestroy();
    }
}
