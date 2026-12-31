package com.nexonev.cockpit;

import android.app.Notification;
import android.content.ComponentName;
import android.content.Context;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.webkit.WebView;

import org.json.JSONObject;

import java.lang.ref.WeakReference;
import java.util.List;

public class MediaBridgeService extends NotificationListenerService {

    private static WeakReference<WebView> webViewRef;
    private static WeakReference<MediaBridgeService> instanceRef;
    private static String lastMediaJson = null;
    private MediaController activeController;

    public static void attachWebView(WebView wv) {
        webViewRef = new WeakReference<>(wv);
        if (lastMediaJson != null && wv != null) {
            final String payload = JSONObject.quote(lastMediaJson);
            wv.postDelayed(() -> wv.evaluateJavascript("window.onNativeMediaUpdate && window.onNativeMediaUpdate(" + payload + ");", null), 600);
        }
        forcePoll();
    }

    public static void forcePoll() {
        MediaBridgeService svc = instanceRef != null ? instanceRef.get() : null;
        if (svc != null) svc.bindActiveSession();
    }

    private final MediaController.Callback mediaCallback = new MediaController.Callback() {
        @Override
        public void onMetadataChanged(MediaMetadata metadata) {
            emitFromController(activeController);
        }

        @Override
        public void onPlaybackStateChanged(PlaybackState state) {
            emitFromController(activeController);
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
        if (sbn == null || sbn.getNotification() == null) return;
        Bundle extras = sbn.getNotification().extras;
        if (extras == null) return;
        if (Notification.CATEGORY_TRANSPORT.equals(sbn.getNotification().category)) {
            CharSequence title = extras.getCharSequence(Notification.EXTRA_TITLE);
            CharSequence text = extras.getCharSequence(Notification.EXTRA_TEXT);
            if (title != null && title.length() > 0) {
                pushMedia(title.toString(), text != null ? text.toString() : "", true, 0, 0);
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
                if (ps != null && ps.getState() == PlaybackState.STATE_PLAYING) {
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
            emitFromController(activeController);
        } catch (Exception ignored) {}
    }

    private void emitFromController(MediaController mc) {
        if (mc == null) return;
        try {
            MediaMetadata meta = mc.getMetadata();
            PlaybackState st = mc.getPlaybackState();
            if (meta == null) return;
            String title = meta.getString(MediaMetadata.METADATA_KEY_TITLE);
            String artist = meta.getString(MediaMetadata.METADATA_KEY_ARTIST);
            long durMs = meta.getLong(MediaMetadata.METADATA_KEY_DURATION);
            long posMs = st != null ? st.getPosition() : 0;
            boolean playing = st != null && st.getState() == PlaybackState.STATE_PLAYING;
            if (title != null && !title.isEmpty()) {
                pushMedia(title, artist != null ? artist : "", playing, (int)(durMs / 1000), (int)(posMs / 1000));
            }
        } catch (Exception ignored) {}
    }

    public static void pushMedia(String title, String artist, boolean playing) {
        pushMedia(title, artist, playing, 0, 0);
    }

    public static void pushMedia(String title, String artist, boolean playing, int durationSec, int posSec) {
        try {
            JSONObject obj = new JSONObject();
            obj.put("title", title);
            obj.put("artist", artist);
            obj.put("playing", playing);
            if (durationSec > 0) obj.put("duration", durationSec);
            if (posSec >= 0) obj.put("pos", posSec);
            lastMediaJson = obj.toString();
            WebView wv = webViewRef != null ? webViewRef.get() : null;
            if (wv == null) return;
            String payload = JSONObject.quote(lastMediaJson);
            wv.post(() -> wv.evaluateJavascript("window.onNativeMediaUpdate && window.onNativeMediaUpdate(" + payload + ");", null));
        } catch (Exception ignored) {}
    }

    @Override
    public void onDestroy() {
        if (activeController != null) {
            try { activeController.unregisterCallback(mediaCallback); } catch (Exception ignored) {}
        }
        super.onDestroy();
    }
}
