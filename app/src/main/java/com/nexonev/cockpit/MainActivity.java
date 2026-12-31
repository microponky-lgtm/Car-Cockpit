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
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity {

    private static final Pattern ARCGIS_TILE_PATTERN = Pattern.compile(
            "https://services\\.arcgisonline\\.com/ArcGIS/rest/services/(?:Canvas/)?([A-Za-z0-9_]+)/MapServer/tile/(\\d+)/(\\d+)/(\\d+)"
    );
    private static final long MAX_TILE_CACHE_BYTES = 150L * 1024L * 1024L;

    private FrameLayout rootLayout;
    private WebView mainWebView;
    private FrameLayout overlayContainer;
    private WebView overlayWebView;
    private CockpitBridge bridge;
    private TreelBleScanner treelScanner;
    private File tileCacheRoot;
    private File vendorCacheRoot;
    private boolean keepAliveStarted = false;
    private ValueCallback<Uri[]> fileUploadCallback;
    private static final int FILE_CHOOSER_REQ = 404;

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
            if ("com.android.music.playbackcomplete".equals(i.getAction())) {
                playing = false;
            }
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

        tileCacheRoot = new File(getFilesDir(), "map_tiles");
        if (!tileCacheRoot.exists()) tileCacheRoot.mkdirs();
        vendorCacheRoot = new File(getFilesDir(), "vendor_cache");
        if (!vendorCacheRoot.exists()) vendorCacheRoot.mkdirs();
        new Thread(this::trimTileCacheIfNeeded).start();

        rootLayout = new FrameLayout(this);
        rootLayout.setBackgroundColor(Color.BLACK);

        mainWebView = new WebView(this);
        mainWebView.setBackgroundColor(Color.BLACK);
        mainWebView.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        WebSettings ws = mainWebView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setCacheMode(WebSettings.LOAD_CACHE_ELSE_NETWORK);
        ws.setMediaPlaybackRequiresUserGesture(false);
        ws.setGeolocationEnabled(true);
        ws.setAllowFileAccess(false);
        ws.setAllowContentAccess(false);
        ws.setAllowFileAccessFromFileURLs(false);
        ws.setAllowUniversalAccessFromFileURLs(false);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            ws.setOffscreenPreRaster(false);
        }

        mainWebView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback callback) {
                callback.invoke(origin, true, false);
            }

            @Override
            public boolean onShowFileChooser(WebView webView, ValueCallback<Uri[]> filePathCallback, FileChooserParams fileChooserParams) {
                if (fileUploadCallback != null) {
                    fileUploadCallback.onReceiveValue(null);
                }
                fileUploadCallback = filePathCallback;
                try {
                    Intent pick = new Intent(Intent.ACTION_GET_CONTENT);
                    pick.addCategory(Intent.CATEGORY_OPENABLE);
                    pick.setType("image/*");
                    startActivityForResult(Intent.createChooser(pick, "Select Car PNG / Image"), FILE_CHOOSER_REQ);
                    return true;
                } catch (Exception e) {
                    fileUploadCallback = null;
                    return false;
                }
            }
        });
        mainWebView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                if (!keepAliveStarted) {
                    keepAliveStarted = true;
                    mediaPollHandler.postDelayed(() -> {
                        if (!isFinishing() && !isDestroyed()) {
                            LauncherKeepAliveService.start(MainActivity.this);
                        }
                    }, 1500);
                }
            }

            @Override
            public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                if (view == mainWebView) {
                    try {
                        if (rootLayout != null) rootLayout.removeView(mainWebView);
                        mainWebView.destroy();
                    } catch (Exception ignored) {}
                    mainWebView = null;
                    recreate();
                    return true;
                }
                return false;
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                if (request != null && request.getUrl() != null) {
                    String url = request.getUrl().toString();
                    if (url.startsWith("https://unpkg.com/leaflet@1.9.4/dist/leaflet.")) {
                        String fname = url.endsWith(".css") ? "leaflet.css" : "leaflet.js";
                        String mime = url.endsWith(".css") ? "text/css" : "application/javascript";
                        return serveOrCacheVendorAsset(url, fname, mime);
                    }
                    Matcher m = ARCGIS_TILE_PATTERN.matcher(url);
                    if (m.find()) {
                        return serveOrCacheMapTile(url, m.group(1), m.group(2), m.group(3), m.group(4));
                    }
                }
                return super.shouldInterceptRequest(view, request);
            }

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
        boolean showWelcome = BootWelcomeGate.consumeWelcomeForThisBoot(this);
        mainWebView.loadUrl("file:///android_asset/cockpit.html?welcome=" + (showWelcome ? "1" : "0"));

        requestRuntimePermissions();
        MediaBridgeService.attachWebView(mainWebView);
        bridge.startRelayListener();

        IntentFilter mf = new IntentFilter();
        mf.addAction("com.android.music.metachanged");
        mf.addAction("com.android.music.playstatechanged");
        mf.addAction("com.android.music.playbackcomplete");
        mf.addAction("com.spotify.music.metadatachanged");
        mf.addAction("com.spotify.music.playbackstatechanged");
        mf.addAction("android.bluetooth.avrcp-controller.profile.action.TRACK_EVENT");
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
        // Defer BLE start +350ms so initial WebView layout on Allwinner A133 stays 60fps
        mediaPollHandler.postDelayed(() -> {
            if (!isFinishing() && !isDestroyed() && treelScanner != null) {
                treelScanner.start();
            }
        }, 350);
    }

    /** Cache-first local flash cache for Leaflet JS/CSS (< 5ms offline load after first visit). */
    private WebResourceResponse serveOrCacheVendorAsset(String urlStr, String fileName, String mimeType) {
        File f = new File(vendorCacheRoot, fileName);
        try {
            if (f.exists() && f.length() > 1000) {
                return new WebResourceResponse(mimeType, "UTF-8", new FileInputStream(f));
            }
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(urlStr).openConnection();
                conn.setConnectTimeout(3000);
                conn.setReadTimeout(4000);
                conn.setRequestProperty("User-Agent", "CarCockpit/1.0.15 (Android)");
                if (conn.getResponseCode() == 200) {
                    File tmp = new File(vendorCacheRoot, fileName + ".tmp");
                    try (InputStream in = conn.getInputStream(); FileOutputStream out = new FileOutputStream(tmp)) {
                        byte[] buf = new byte[8192];
                        int r;
                        while ((r = in.read(buf)) != -1) out.write(buf, 0, r);
                    }
                    if (tmp.length() > 1000 && tmp.renameTo(f)) {
                        return new WebResourceResponse(mimeType, "UTF-8", new FileInputStream(f));
                    }
                    tmp.delete();
                }
            } finally {
                if (conn != null) conn.disconnect();
            }
        } catch (Exception ignored) {}
        return new WebResourceResponse(mimeType, "UTF-8", new ByteArrayInputStream(new byte[0]));
    }

    /** Cache-first persistent ArcGIS map tile server (works 100% offline once visited or prefetched). */
    private WebResourceResponse serveOrCacheMapTile(String urlStr, String layer, String z, String y, String x) {
        File tileFile = new File(new File(new File(new File(tileCacheRoot, layer), z), y), x + ".png");
        try {
            if (tileFile.exists() && tileFile.length() > 0) {
                tileFile.setLastModified(System.currentTimeMillis());
                return new WebResourceResponse("image/png", null, new FileInputStream(tileFile));
            }
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(urlStr).openConnection();
                conn.setConnectTimeout(2500);
                conn.setReadTimeout(3500);
                conn.setRequestProperty("User-Agent", "CarCockpit/1.0.5 (Android)");
                if (conn.getResponseCode() == 200) {
                    File parent = tileFile.getParentFile();
                    if (parent != null && !parent.exists()) parent.mkdirs();
                    File tmp = new File(parent, x + ".tmp");
                    try (InputStream in = conn.getInputStream(); FileOutputStream out = new FileOutputStream(tmp)) {
                        byte[] buf = new byte[4096];
                        int r;
                        while ((r = in.read(buf)) != -1) out.write(buf, 0, r);
                    }
                    if (tmp.length() > 0 && tmp.renameTo(tileFile)) {
                        return new WebResourceResponse("image/png", null, new FileInputStream(tileFile));
                    }
                    tmp.delete();
                }
            } finally {
                if (conn != null) conn.disconnect();
            }
        } catch (Exception ignored) {}
        // Fast offline 204 so Leaflet never hangs on TCP timeout or draws broken tile icons
        Map<String, String> headers = new HashMap<>();
        headers.put("Cache-Control", "no-store");
        return new WebResourceResponse("image/png", null, 204, "No Content", headers, new ByteArrayInputStream(new byte[0]));
    }

    private void trimTileCacheIfNeeded() {
        try {
            java.util.List<File> all = new java.util.ArrayList<>();
            long total = collectFiles(tileCacheRoot, all);
            if (total <= MAX_TILE_CACHE_BYTES) return;
            all.sort(Comparator.comparingLong(File::lastModified));
            long target = (long) (MAX_TILE_CACHE_BYTES * 0.8);
            for (File f : all) {
                if (total <= target) break;
                long len = f.length();
                if (f.delete()) total -= len;
            }
        } catch (Exception ignored) {}
    }

    private long collectFiles(File dir, java.util.List<File> out) {
        if (dir == null || !dir.exists()) return 0;
        File[] children = dir.listFiles();
        if (children == null) return 0;
        long sum = 0;
        for (File c : children) {
            if (c.isDirectory()) sum += collectFiles(c, out);
            else { out.add(c); sum += c.length(); }
        }
        return sum;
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

    @SuppressLint("SetJavaScriptEnabled")
    public void openOverlayWebView(final String url) {
        if (!isAllowedOverlayUrl(url)) return;
        final String expectedHost;
        try {
            Uri u = Uri.parse(url);
            expectedHost = u.getHost() != null ? u.getHost() : "";
            if (expectedHost.isEmpty()) return;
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
                    boolean allowed = false;
                    try {
                        Uri ou = origin != null ? Uri.parse(origin) : null;
                        allowed = ou != null && "https".equalsIgnoreCase(ou.getScheme()) && expectedHost.equalsIgnoreCase(ou.getHost());
                    } catch (Exception ignored) {}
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
            closeBtn.setText("✕ Cockpit");
            closeBtn.setTextSize(12);
            closeBtn.setAllCaps(false);
            closeBtn.setTextColor(Color.WHITE);
            closeBtn.setBackgroundColor(0xDD14161B);
            closeBtn.setPadding(22, 8, 22, 8);
            closeBtn.setOnClickListener(v -> closeOverlayWebView());
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM | Gravity.END);
            lp.setMargins(0, 0, 16, 18);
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
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == FILE_CHOOSER_REQ && fileUploadCallback != null) {
            Uri[] result = null;
            if (resultCode == Activity.RESULT_OK && data != null && data.getData() != null) {
                result = new Uri[]{data.getData()};
            }
            fileUploadCallback.onReceiveValue(result);
            fileUploadCallback = null;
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
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (mainWebView != null) {
            mainWebView.onResume();
            mainWebView.evaluateJavascript("window.onReturnHome && window.onReturnHome();", null);
        }
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_RUNNING_CRITICAL && mainWebView != null) {
            try { mainWebView.clearCache(false); } catch (Exception ignored) {}
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (mainWebView != null) {
            mainWebView.onResume();
            mainWebView.evaluateJavascript("window.__setCockpitVisible && window.__setCockpitVisible(true);", null);
        }
        if (overlayWebView != null) overlayWebView.onResume();
        if (treelScanner != null) treelScanner.start();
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
        if (mainWebView != null) {
            mainWebView.evaluateJavascript("window.__setCockpitVisible && window.__setCockpitVisible(false);", null);
            mainWebView.onPause();
        }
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
