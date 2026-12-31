package com.nexonev.cockpit;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.GeolocationPermissions;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;

public class MainActivity extends Activity {

    private FrameLayout rootLayout;
    private WebView mainWebView;
    private FrameLayout overlayContainer;
    private WebView overlayWebView;
    private CockpitBridge bridge;
    private TreelBleScanner treelScanner;
    private final Handler mediaPollHandler = new Handler(Looper.getMainLooper());
    private final Runnable mediaPollRunnable = new Runnable() {
        @Override
        public void run() {
            MediaBridgeService.forcePoll();
            mediaPollHandler.postDelayed(this, 3000);
        }
    };

    private final BroadcastReceiver mediaReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            if (i == null) return;
            String track = i.getStringExtra("track");
            String artist = i.getStringExtra("artist");
            boolean playing = i.getBooleanExtra("playing", true);
            if (track != null && !track.isEmpty()) {
                MediaBridgeService.pushMedia(track, artist != null ? artist : "", playing);
            }
        }
    };

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        enableImmersiveMode();

        rootLayout = new FrameLayout(this);
        rootLayout.setBackgroundColor(Color.BLACK);

        mainWebView = new WebView(this);
        mainWebView.setBackgroundColor(Color.BLACK);
        WebSettings ws = mainWebView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setMediaPlaybackRequiresUserGesture(false);
        ws.setGeolocationEnabled(true);
        ws.setAllowFileAccess(false);
        ws.setAllowContentAccess(false);
        ws.setAllowFileAccessFromFileURLs(false);
        ws.setAllowUniversalAccessFromFileURLs(false);

        mainWebView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback callback) {
                callback.invoke(origin, true, false);
            }
        });
        mainWebView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String url = request.getUrl().toString();
                if (url.startsWith("https://")) {
                    openOverlayWebView(url);
                }
                return true;
            }
        });

        bridge = new CockpitBridge(this, mainWebView);
        mainWebView.addJavascriptInterface(bridge, "AndroidCockpit");

        rootLayout.addView(mainWebView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        setContentView(rootLayout);
        mainWebView.loadUrl("file:///android_asset/cockpit.html");

        requestRuntimePermissions();
        MediaBridgeService.attachWebView(mainWebView);
        IntentFilter mf = new IntentFilter();
        mf.addAction("com.android.music.metachanged");
        mf.addAction("com.android.music.playstatechanged");
        mf.addAction("com.spotify.music.metadatachanged");
        mf.addAction("com.spotify.music.playbackstatechanged");
        try {
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(mediaReceiver, mf, Context.RECEIVER_EXPORTED);
            else registerReceiver(mediaReceiver, mf);
        } catch (Exception ignored) {}

        treelScanner = new TreelBleScanner(this, json -> runOnUiThread(() -> {
            if (!isFinishing() && !isDestroyed() && mainWebView != null) {
                mainWebView.evaluateJavascript("window.onTreelUpdate && window.onTreelUpdate(" + org.json.JSONObject.quote(json) + ");", null);
            }
        }));
        bridge.setTreelScanner(treelScanner);
        treelScanner.start();
    }

    private boolean isAllowedOverlayUrl(String url) {
        try {
            Uri uri = Uri.parse(url);
            if (!"https".equalsIgnoreCase(uri.getScheme())) return false;
            String host = uri.getHost();
            return host != null && !host.isEmpty();
        } catch (Exception e) {
            return false;
        }
    }

    /** Isolated, lazy-created, zero-JS-bridge WebView for HTTPS EV PWAs (destroyed on close). */
    @SuppressLint("SetJavaScriptEnabled")
    public void openOverlayWebView(final String url) {
        if (!isAllowedOverlayUrl(url)) return;
        final String expectedOrigin;
        try {
            Uri u = Uri.parse(url);
            expectedOrigin = "https://" + u.getHost();
        } catch (Exception e) {
            return;
        }
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            closeOverlayWebView();
            overlayContainer = new FrameLayout(this);
            overlayContainer.setBackgroundColor(Color.BLACK);

            overlayWebView = new WebView(this);
            WebSettings ws = overlayWebView.getSettings();
            ws.setJavaScriptEnabled(true);
            ws.setDomStorageEnabled(true);
            ws.setGeolocationEnabled(true);
            ws.setAllowFileAccess(false);
            ws.setAllowContentAccess(false);
            ws.setAllowFileAccessFromFileURLs(false);
            ws.setAllowUniversalAccessFromFileURLs(false);

            overlayWebView.setWebChromeClient(new WebChromeClient() {
                @Override
                public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback callback) {
                    boolean allowed = origin != null && origin.startsWith(expectedOrigin);
                    callback.invoke(origin, allowed, false);
                }
            });
            overlayWebView.setWebViewClient(new WebViewClient() {
                @Override
                public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                    return !"https".equalsIgnoreCase(request.getUrl().getScheme());
                }
            });

            overlayContainer.addView(overlayWebView, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            Button closeBtn = new Button(this);
            closeBtn.setText("✕ Back to Cockpit");
            closeBtn.setTextColor(Color.WHITE);
            closeBtn.setBackgroundColor(0xDD14161B);
            closeBtn.setPadding(28, 12, 28, 12);
            closeBtn.setOnClickListener(v -> closeOverlayWebView());
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP | Gravity.END);
            lp.setMargins(0, 16, 16, 0);
            overlayContainer.addView(closeBtn, lp);

            rootLayout.addView(overlayContainer, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            overlayWebView.loadUrl(url);
        });
    }

    public void closeOverlayWebView() {
        runOnUiThread(() -> {
            if (overlayContainer != null && rootLayout != null) {
                rootLayout.removeView(overlayContainer);
                overlayContainer.removeAllViews();
                overlayContainer = null;
            }
            if (overlayWebView != null) {
                overlayWebView.stopLoading();
                overlayWebView.loadUrl("about:blank");
                overlayWebView.removeAllViews();
                overlayWebView.destroy();
                overlayWebView = null;
            }
        });
    }

    @Override
    public void onBackPressed() {
        if (overlayWebView != null) {
            if (overlayWebView.canGoBack()) overlayWebView.goBack();
            else closeOverlayWebView();
        }
    }

    private void requestRuntimePermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            java.util.List<String> req = new java.util.ArrayList<>();
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                req.add(Manifest.permission.ACCESS_FINE_LOCATION);
                req.add(Manifest.permission.ACCESS_COARSE_LOCATION);
            }
            if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission("android.permission.BLUETOOTH_SCAN") != PackageManager.PERMISSION_GRANTED) {
                req.add("android.permission.BLUETOOTH_SCAN");
            }
            if (!req.isEmpty()) requestPermissions(req.toArray(new String[0]), 101);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 101 && treelScanner != null) {
            treelScanner.start();
        }
    }

    private void enableImmersiveMode() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (mainWebView != null) mainWebView.onResume();
        if (overlayWebView != null) overlayWebView.onResume();
        MediaBridgeService.forcePoll();
        mediaPollHandler.removeCallbacks(mediaPollRunnable);
        mediaPollHandler.postDelayed(mediaPollRunnable, 2500);
        if (mainWebView != null) {
            mainWebView.postDelayed(() -> {
                if (!isFinishing() && !isDestroyed() && mainWebView != null) {
                    mainWebView.evaluateJavascript("window.onAppResumed && window.onAppResumed();", null);
                }
            }, 350);
        }
    }

    @Override
    protected void onPause() {
        mediaPollHandler.removeCallbacks(mediaPollRunnable);
        if (overlayWebView != null) overlayWebView.onPause();
        if (mainWebView != null) mainWebView.onPause();
        super.onPause();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) enableImmersiveMode();
    }

    @Override
    protected void onDestroy() {
        mediaPollHandler.removeCallbacks(mediaPollRunnable);
        try { unregisterReceiver(mediaReceiver); } catch (Exception ignored) {}
        MediaBridgeService.attachWebView(null);
        if (treelScanner != null) treelScanner.stop();
        if (bridge != null) bridge.shutdown();
        closeOverlayWebView();
        if (mainWebView != null) {
            if (rootLayout != null) rootLayout.removeView(mainWebView);
            mainWebView.removeJavascriptInterface("AndroidCockpit");
            mainWebView.stopLoading();
            mainWebView.loadUrl("about:blank");
            mainWebView.removeAllViews();
            mainWebView.destroy();
            mainWebView = null;
        }
        super.onDestroy();
    }
}
