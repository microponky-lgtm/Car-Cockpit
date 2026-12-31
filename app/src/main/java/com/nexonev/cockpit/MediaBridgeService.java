package com.nexonev.cockpit;

import android.app.Notification;
import android.content.ComponentName;
import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.os.SystemClock;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Base64;
import android.webkit.WebView;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.lang.ref.WeakReference;
import java.util.List;

public class MediaBridgeService extends NotificationListenerService {

    private static WeakReference<WebView> webViewRef;
    private static WeakReference<MediaBridgeService> instanceRef;
    private static String lastMediaJson = null;
    private static String lastTrackTitle = "";
    private static String cachedArtTitle = "";
    private static String cachedArtDataUri = "";

    private MediaController activeController;

    public static void attachWebView(WebView wv) {
        webViewRef = (wv != null) ? new WeakReference<>(wv) : null;
        if (wv == null) return;
        if (lastMediaJson != null) {
            final String payload = JSONObject.quote(lastMediaJson);
            wv.postDelayed(() -> {
                WebView target = webViewRef != null ? webViewRef.get() : null;
                if (target != null) {
                    target.evaluateJavascript("window.onNativeMediaUpdate && window.onNativeMediaUpdate(" + payload + ");", null);
                }
            }, 500);
        }
        forcePoll();
    }

    public static void forcePoll() {
        MediaBridgeService svc = instanceRef != null ? instanceRef.get() : null;
        if (svc != null) svc.bindActiveSession();
    }

    public static boolean controlMedia(String action) {
        MediaBridgeService svc = instanceRef != null ? instanceRef.get() : null;
        if (svc == null) return false;
        MediaController mc = svc.activeController;
        if (mc == null) {
            svc.bindActiveSession();
            mc = svc.activeController;
        }
        if (mc == null) return false;
        try {
            MediaController.TransportControls tc = mc.getTransportControls();
            if (tc == null) return false;
            if ("next".equals(action)) {
                tc.skipToNext();
            } else if ("prev".equals(action)) {
                tc.skipToPrevious();
            } else {
                PlaybackState st = mc.getPlaybackState();
                boolean isPlaying = st != null && (st.getState() == PlaybackState.STATE_PLAYING
                        || st.getState() == PlaybackState.STATE_BUFFERING);
                if (isPlaying) tc.pause();
                else tc.play();
            }
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    public static boolean seekToSec(int sec) {
        MediaBridgeService svc = instanceRef != null ? instanceRef.get() : null;
        if (svc == null || svc.activeController == null) return false;
        try {
            MediaController.TransportControls tc = svc.activeController.getTransportControls();
            if (tc == null) return false;
            tc.seekTo(Math.max(0L, sec * 1000L));
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    private final MediaController.Callback mediaCallback = new MediaController.Callback() {
        @Override
        public void onMetadataChanged(MediaMetadata metadata) {
            emitFromController(activeController, true);
        }

        @Override
        public void onPlaybackStateChanged(PlaybackState state) {
            emitFromController(activeController, false);
        }

        @Override
        public void onSessionDestroyed() {
            activeController = null;
            bindActiveSession();
        }
    };

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        instanceRef = new WeakReference<>(this);
        bindActiveSession();
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        instanceRef = new WeakReference<>(this);
        bindActiveSession();
        // Only fall back to notification extras when NO live MediaController session is bound;
        // otherwise we would clobber paused state and live position!
        if (activeController != null) return;
        if (sbn == null || sbn.getNotification() == null) return;
        Bundle extras = sbn.getNotification().extras;
        if (extras == null) return;
        if (Notification.CATEGORY_TRANSPORT.equals(sbn.getNotification().category)) {
            CharSequence title = extras.getCharSequence(Notification.EXTRA_TITLE);
            CharSequence text = extras.getCharSequence(Notification.EXTRA_TEXT);
            if (title != null && title.length() > 0) {
                pushMedia(title.toString(), text != null ? text.toString() : "", true, 0, -1, "");
            }
        }
    }

    private void bindActiveSession() {
        try {
            MediaSessionManager msm = (MediaSessionManager) getSystemService(Context.MEDIA_SESSION_SERVICE);
            if (msm == null) return;
            List<MediaController> ctrls = msm.getActiveSessions(new ComponentName(this, MediaBridgeService.class));
            if (ctrls == null || ctrls.isEmpty()) return;

            MediaController chosen = ctrls.get(0);
            for (MediaController mc : ctrls) {
                PlaybackState ps = mc.getPlaybackState();
                if (ps != null && (ps.getState() == PlaybackState.STATE_PLAYING
                        || ps.getState() == PlaybackState.STATE_BUFFERING)) {
                    chosen = mc;
                    break;
                }
            }
            if (activeController != chosen) {
                if (activeController != null) {
                    try { activeController.unregisterCallback(mediaCallback); } catch (Exception ignored) {}
                }
                activeController = chosen;
                activeController.registerCallback(mediaCallback);
            }
            emitFromController(activeController, false);
        } catch (Exception ignored) {}
    }

    private void emitFromController(MediaController mc, boolean fromMetadataChange) {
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

            boolean trackChanged = !title.equals(lastTrackTitle);
            long posMs = 0L;
            if (st != null) {
                posMs = Math.max(0L, st.getPosition());
                if (playing && st.getLastPositionUpdateTime() > 0) {
                    long delta = Math.max(0L, SystemClock.elapsedRealtime() - st.getLastPositionUpdateTime());
                    float speed = st.getPlaybackSpeed() > 0f ? st.getPlaybackSpeed() : 1.0f;
                    posMs += (long) (delta * speed);
                }
            }
            // When metadata changes on track skip, Android often fires onMetadataChanged BEFORE
            // PlaybackState resets position to 0, leaking the previous track's elapsed seconds.
            if (trackChanged && fromMetadataChange) {
                posMs = 0L;
            }
            if (durMs > 0 && posMs > durMs) {
                posMs = durMs;
            }
            lastTrackTitle = title;

            String artUri = extractArtworkCached(title, meta);
            int durSec = (int) Math.min(Integer.MAX_VALUE, durMs / 1000L);
            int posSec = (int) Math.min(Integer.MAX_VALUE, posMs / 1000L);
            pushMedia(title, artist != null ? artist : "", playing, durSec, posSec, artUri);
        } catch (Exception ignored) {}
    }

    private String extractArtworkCached(String title, MediaMetadata meta) {
        if (title.equals(cachedArtTitle) && !cachedArtDataUri.isEmpty()) {
            return cachedArtDataUri;
        }
        Bitmap bmp = meta.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (bmp == null) bmp = meta.getBitmap(MediaMetadata.METADATA_KEY_ART);
        if (bmp == null) bmp = meta.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
        if (bmp == null) {
            cachedArtTitle = title;
            cachedArtDataUri = "";
            return "";
        }
        Bitmap scaled = null;
        try {
            scaled = Bitmap.createScaledBitmap(bmp, 72, 72, true);
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            scaled.compress(Bitmap.CompressFormat.JPEG, 72, baos);
            cachedArtTitle = title;
            cachedArtDataUri = "data:image/jpeg;base64," + Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);
            return cachedArtDataUri;
        } catch (Exception ignored) {
            return "";
        } finally {
            if (scaled != null && scaled != bmp) {
                try { scaled.recycle(); } catch (Exception ignored) {}
            }
        }
    }

    public static void pushMedia(String title, String artist, boolean playing) {
        pushMedia(title, artist, playing, 0, -1, "");
    }

    public static void pushMedia(String title, String artist, boolean playing, int durationSec, int posSec, String artUri) {
        try {
            JSONObject obj = new JSONObject();
            obj.put("title", title);
            obj.put("artist", artist);
            obj.put("playing", playing);
            if (durationSec > 0) obj.put("duration", durationSec);
            if (posSec >= 0) obj.put("pos", posSec);
            if (artUri != null && !artUri.isEmpty()) obj.put("art", artUri);
            else obj.put("art", "");
            lastMediaJson = obj.toString();
            WebView wv = webViewRef != null ? webViewRef.get() : null;
            if (wv == null) return;
            String payload = JSONObject.quote(lastMediaJson);
            wv.post(() -> {
                WebView target = webViewRef != null ? webViewRef.get() : null;
                if (target != null) {
                    target.evaluateJavascript("window.onNativeMediaUpdate && window.onNativeMediaUpdate(" + payload + ");", null);
                }
            });
        } catch (Exception ignored) {}
    }

    @Override
    public void onDestroy() {
        if (activeController != null) {
            try { activeController.unregisterCallback(mediaCallback); } catch (Exception ignored) {}
            activeController = null;
        }
        super.onDestroy();
    }
}
