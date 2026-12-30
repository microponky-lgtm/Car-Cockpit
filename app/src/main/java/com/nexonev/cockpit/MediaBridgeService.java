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

    public static void attachWebView(WebView wv) {
        webViewRef = new WeakReference<>(wv);
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        pollActiveSessions();
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        pollActiveSessions();
        if (sbn == null || sbn.getNotification() == null) return;
        Bundle extras = sbn.getNotification().extras;
        if (extras == null) return;
        if (sbn.getNotification().category != null && sbn.getNotification().category.equals(Notification.CATEGORY_TRANSPORT)) {
            CharSequence title = extras.getCharSequence(Notification.EXTRA_TITLE);
            CharSequence text = extras.getCharSequence(Notification.EXTRA_TEXT);
            if (title != null) pushMedia(title.toString(), text != null ? text.toString() : "", true);
        }
    }

    private void pollActiveSessions() {
        try {
            MediaSessionManager msm = (MediaSessionManager) getSystemService(Context.MEDIA_SESSION_SERVICE);
            if (msm == null) return;
            List<MediaController> ctrls = msm.getActiveSessions(new ComponentName(this, MediaBridgeService.class));
            for (MediaController mc : ctrls) {
                MediaMetadata meta = mc.getMetadata();
                PlaybackState st = mc.getPlaybackState();
                if (meta != null) {
                    String title = meta.getString(MediaMetadata.METADATA_KEY_TITLE);
                    String artist = meta.getString(MediaMetadata.METADATA_KEY_ARTIST);
                    if (title != null && !title.isEmpty()) {
                        boolean playing = st != null && st.getState() == PlaybackState.STATE_PLAYING;
                        pushMedia(title, artist != null ? artist : "", playing);
                        return;
                    }
                }
            }
        } catch (Exception ignored) {}
    }

    public static void pushMedia(String title, String artist, boolean playing) {
        WebView wv = webViewRef != null ? webViewRef.get() : null;
        if (wv == null) return;
        try {
            JSONObject obj = new JSONObject();
            obj.put("title", title);
            obj.put("artist", artist);
            obj.put("playing", playing);
            String payload = JSONObject.quote(obj.toString());
            wv.post(() -> wv.evaluateJavascript("window.onNativeMediaUpdate && window.onNativeMediaUpdate(" + payload + ");", null));
        } catch (Exception ignored) {}
    }
}
