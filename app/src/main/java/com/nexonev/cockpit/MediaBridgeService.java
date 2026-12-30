package com.nexonev.cockpit;

import android.app.Notification;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.webkit.WebView;

import org.json.JSONObject;

import java.lang.ref.WeakReference;

public class MediaBridgeService extends NotificationListenerService {

    private static WeakReference<WebView> webViewRef;

    public static void attachWebView(WebView wv) {
        webViewRef = new WeakReference<>(wv);
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null || sbn.getNotification() == null) return;
        String pkg = sbn.getPackageName();
        if (!pkg.contains("spotify") && !pkg.contains("music") && !pkg.contains("youtube")) return;

        Bundle extras = sbn.getNotification().extras;
        if (extras == null) return;
        CharSequence title = extras.getCharSequence(Notification.EXTRA_TITLE);
        CharSequence text = extras.getCharSequence(Notification.EXTRA_TEXT);
        if (title == null) return;

        WebView wv = webViewRef != null ? webViewRef.get() : null;
        if (wv == null) return;
        try {
            JSONObject obj = new JSONObject();
            obj.put("title", title.toString());
            obj.put("artist", text != null ? text.toString() : pkg);
            obj.put("playing", true);
            String payload = JSONObject.quote(obj.toString());
            wv.post(() -> wv.evaluateJavascript("window.onNativeMediaUpdate && window.onNativeMediaUpdate(" + payload + ");", null));
        } catch (Exception ignored) {}
    }
}
