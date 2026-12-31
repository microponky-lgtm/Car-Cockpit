package com.nexonev.cockpit;

import android.app.ActivityManager;
import android.app.AppOpsManager;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.AssetFileDescriptor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Process;
import android.os.SystemClock;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.util.Base64;
import android.view.KeyEvent;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public class CockpitBridge {

    private static final int MAX_JSON_BYTES = 256 * 1024;
    private static final long LIVE_APP_WINDOW_MS = 4L * 60L * 60L * 1000L;

    private final MainActivity activity;
    private final WebView webView;
    private TextToSpeech tts;
    private final AppUpdater updater;
    private TreelBleScanner treelScanner;
    private final LocalConfigServer configServer;
    private MediaPlayer welcomePlayer;
    private AudioFocusRequest welcomeFocusReq;
    private final ExecutorService tileExecutor = Executors.newSingleThreadExecutor();
    private final AtomicBoolean prefetchRunning = new AtomicBoolean(false);

    private static final Set<String> RAM_WHITELIST = new HashSet<>(Arrays.asList(
            "com.nexonev.cockpit",
            "cn.manstep.phonemirrorBox",
            "com.spotify.music",
            "com.google.android.apps.youtube.music",
            "com.treel.care",
            "com.android.systemui"
    ));

    // User-safe heavy apps that should remain cleanable even though their package starts with com.android.
    private static final Set<String> EXPLICIT_CLEANABLE_OVERRIDES = new HashSet<>(Arrays.asList(
            "com.android.chrome",
            "com.android.vending"
    ));

    public CockpitBridge(MainActivity activity, WebView webView) {
        this.activity = activity;
        this.webView = webView;
        this.updater = new AppUpdater(activity, webView);
        this.configServer = new LocalConfigServer(activity, webView);
        this.tts = null;
    }

    public void startRelayListener() {
        configServer.ensureListening();
    }

    /** Plays welcome voice via native MediaPlayer + AudioFocus ducking; auto-skips if AA music is active! */
    @JavascriptInterface
    public boolean playWelcomeVoice(String clipKey, boolean forcePlay) {
        if (clipKey == null || !clipKey.matches("^[a-z]+_[a-z]+$")) return false;
        try {
            AudioManager am = (AudioManager) activity.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return false;
            if (!forcePlay && am.isMusicActive()) {
                return false; // Android Auto or BT music is already playing — never overlap!
            }
            stopWelcomeVoice();

            AudioAttributes attrs = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build();
            AudioFocusRequest req = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(attrs)
                    .setAcceptsDelayedFocusGain(false)
                    .setOnAudioFocusChangeListener(change -> {
                        if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                            stopWelcomeVoice();
                        }
                    })
                    .build();
            int focus = am.requestAudioFocus(req);
            if (focus != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return false;
            welcomeFocusReq = req;

            AssetFileDescriptor afd = activity.getAssets().openFd("audio/" + clipKey + ".mp3");
            MediaPlayer mp = new MediaPlayer();
            mp.setAudioAttributes(attrs);
            mp.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
            afd.close();
            mp.setOnCompletionListener(p -> stopWelcomeVoice());
            mp.setOnErrorListener((p, what, extra) -> { stopWelcomeVoice(); return true; });
            mp.prepare();
            mp.start();
            welcomePlayer = mp;
            return true;
        } catch (Exception e) {
            stopWelcomeVoice();
            return false;
        }
    }

    private synchronized void stopWelcomeVoice() {
        if (welcomePlayer != null) {
            try { if (welcomePlayer.isPlaying()) welcomePlayer.stop(); } catch (Exception ignored) {}
            try { welcomePlayer.release(); } catch (Exception ignored) {}
            welcomePlayer = null;
        }
        if (welcomeFocusReq != null) {
            try {
                AudioManager am = (AudioManager) activity.getSystemService(Context.AUDIO_SERVICE);
                if (am != null) am.abandonAudioFocusRequest(welcomeFocusReq);
            } catch (Exception ignored) {}
            welcomeFocusReq = null;
        }
    }

    @JavascriptInterface
    public boolean isExternalMusicPlaying() {
        try {
            AudioManager am = (AudioManager) activity.getSystemService(Context.AUDIO_SERVICE);
            return am != null && am.isMusicActive();
        } catch (Exception e) { return false; }
    }

    @JavascriptInterface
    public boolean isLowRamDevice() {
        try {
            ActivityManager am = (ActivityManager) activity.getSystemService(Context.ACTIVITY_SERVICE);
            return am != null && am.isLowRamDevice();
        } catch (Exception e) {
            return false;
        }
    }

    @JavascriptInterface
    public String getInstalledApps() {
        JSONArray arr = new JSONArray();
        try {
            PackageManager pm = activity.getPackageManager();
            Intent i = new Intent(Intent.ACTION_MAIN, null);
            i.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> apps = pm.queryIntentActivities(i, 0);
            Collections.sort(apps, new ResolveInfo.DisplayNameComparator(pm));

            for (ResolveInfo ri : apps) {
                if (ri == null || ri.activityInfo == null) continue;
                String pkg = ri.activityInfo.packageName;
                if (pkg == null || pkg.equals(activity.getPackageName())) continue;
                String name = String.valueOf(ri.loadLabel(pm));
                String group = classifyApp(pkg, name);
                JSONObject obj = new JSONObject();
                obj.put("pkg", pkg);
                obj.put("name", name);
                obj.put("group", group);
                obj.put("cat", group.equals("ev") ? "EV & Drive" : group.equals("media") ? "Media" : "App");
                obj.put("icon", drawableToBase64(ri.loadIcon(pm)));
                arr.put(obj);
            }
        } catch (Exception ignored) {}
        return arr.toString();
    }

    private String classifyApp(String pkg, String name) {
        String s = (pkg + " " + name).toLowerCase(Locale.US);
        if (s.contains("autokit") || s.contains("phonemirror") || s.contains("maps") || s.contains("treel")
                || s.contains("smarttyre") || s.contains("tata motors") || s.contains("ira.ev") || s.contains("tata power")
                || s.contains("ez charge") || s.contains("voltmap") || s.contains("glida") || s.contains("chargezone")
                || s.contains("jio-bp") || s.contains("statiq") || s.contains("ev tmsc")) {
            return "ev";
        }
        if (s.contains("spotify") || s.contains("youtube") || s.contains("music") || s.contains("hotstar")
                || s.contains("netflix") || s.contains("vlc") || s.contains("equalizer") || s.contains("radio")) {
            return "media";
        }
        return "system";
    }

    private String drawableToBase64(Drawable d) {
        if (d == null) return "";
        Bitmap bmp = null;
        try {
            int size = 56;
            bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(bmp);
            d.setBounds(0, 0, size, size);
            d.draw(c);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.PNG, 80, out);
            return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
        } catch (Exception e) {
            return "";
        } finally {
            if (bmp != null) {
                try { bmp.recycle(); } catch (Exception ignored) {}
            }
        }
    }

    @JavascriptInterface
    public void launchApp(String packageName) {
        if (packageName == null || packageName.isEmpty()) return;
        try {
            Intent launch = activity.getPackageManager().getLaunchIntentForPackage(packageName);
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                activity.startActivity(launch);
            }
        } catch (Exception ignored) {}
    }

    private boolean launchByLabelMatch(String... keywords) {
        try {
            PackageManager pm = activity.getPackageManager();
            Intent i = new Intent(Intent.ACTION_MAIN, null);
            i.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> apps = pm.queryIntentActivities(i, 0);
            for (String kw : keywords) {
                for (ResolveInfo ri : apps) {
                    if (ri == null || ri.activityInfo == null) continue;
                    String lbl = String.valueOf(ri.loadLabel(pm)).trim().toLowerCase(Locale.US);
                    String pkg = ri.activityInfo.packageName.toLowerCase(Locale.US);
                    if (lbl.equals(kw) || lbl.contains(kw) || pkg.contains(kw)) {
                        launchApp(ri.activityInfo.packageName);
                        return true;
                    }
                }
            }
        } catch (Exception ignored) {}
        return false;
    }

    @JavascriptInterface
    public void launchAutoKit() {
        if (!launchByLabelMatch("autokit", "phonemirror")) {
            launchApp("cn.manstep.phonemirrorBox");
        }
    }

    @JavascriptInterface
    public void launchCarApp() {
        try {
            PackageManager pm = activity.getPackageManager();
            Intent i = new Intent(Intent.ACTION_MAIN, null);
            i.addCategory(Intent.CATEGORY_LAUNCHER);
            for (ResolveInfo ri : pm.queryIntentActivities(i, 0)) {
                if (ri == null || ri.activityInfo == null) continue;
                String lbl = String.valueOf(ri.loadLabel(pm)).trim().toLowerCase(Locale.US);
                if (lbl.equals("car") || lbl.equals("backcar") || lbl.equals("original car")) {
                    launchApp(ri.activityInfo.packageName);
                    return;
                }
            }
        } catch (Exception ignored) {}
        launchByLabelMatch("car", "backcar");
    }

    @JavascriptInterface
    public void openStockHome() {
        try {
            Intent intent = new Intent(Settings.ACTION_HOME_SETTINGS);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(intent);
        } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public String getRamStats() {
        JSONObject o = new JSONObject();
        try {
            ActivityManager am = (ActivityManager) activity.getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return o.toString();
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            double totalGb = mi.totalMem / (1024.0 * 1024.0 * 1024.0);
            double usedGb = (mi.totalMem - mi.availMem) / (1024.0 * 1024.0 * 1024.0);
            o.put("totalGb", String.format(Locale.US, "%.1f", totalGb));
            o.put("usedGb", String.format(Locale.US, "%.2f", usedGb));
        } catch (Exception ignored) {}
        return o.toString();
    }

    @JavascriptInterface
    public void sendMediaKey(String action) {
        try {
            if (MediaBridgeService.controlMedia(action)) {
                webView.postDelayed(MediaBridgeService::forcePoll, 350);
                return;
            }
            // Queue for Phone Companion Relay when running on Low-RAM TBox alongside Android Auto
            configServer.queueMediaCommand(action);
            AudioManager am = (AudioManager) activity.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            int code = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
            if ("next".equals(action)) code = KeyEvent.KEYCODE_MEDIA_NEXT;
            else if ("prev".equals(action)) code = KeyEvent.KEYCODE_MEDIA_PREVIOUS;
            long now = SystemClock.uptimeMillis();
            am.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0));
            am.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0));
            webView.postDelayed(MediaBridgeService::forcePoll, 450);
        } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public void seekMediaSec(int sec) {
        if (MediaBridgeService.seekToSec(sec)) {
            webView.postDelayed(MediaBridgeService::forcePoll, 350);
        }
    }

    @JavascriptInterface
    public void openOverlayWebView(String url) {
        activity.openOverlayWebView(url);
    }

    @JavascriptInterface
    public void speakNative(String text, String langTag) {
        if (tts != null) {
            try {
                tts.setLanguage(Locale.forLanguageTag(langTag != null ? langTag : "en-IN"));
                tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "cockpit_greet");
            } catch (Exception ignored) {}
        }
    }

    @JavascriptInterface
    public void openWifiSettings() {
        try {
            Intent i = new Intent(Settings.ACTION_WIFI_SETTINGS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(i);
        } catch (Exception ignored) {}
    }

    /** Async HTTP Date clock sync (never blocks WebView JavaBridge when TBox is offline). */
    @JavascriptInterface
    public void fetchNetworkEpochMs() {
        tileExecutor.execute(() -> {
            long epochMs = 0L;
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL("https://connectivitycheck.gstatic.com/generate_204").openConnection();
                conn.setRequestMethod("HEAD");
                conn.setConnectTimeout(2500);
                conn.setReadTimeout(2500);
                conn.setUseCaches(false);
                conn.connect();
                long d = conn.getDate();
                if (d > 1700000000000L) epochMs = d;
            } catch (Exception ignored) {
            } finally {
                if (conn != null) conn.disconnect();
            }
            if (epochMs > 1700000000000L) {
                final long ts = epochMs;
                activity.runOnUiThread(() -> {
                    if (!activity.isFinishing() && !activity.isDestroyed() && webView != null) {
                        webView.evaluateJavascript("window.onRelayClock && window.onRelayClock(" + ts + ");", null);
                    }
                });
            }
        });
    }

    @JavascriptInterface
    public void openDateTimeSettings() {
        try {
            Intent i = new Intent(Settings.ACTION_DATE_SETTINGS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(i);
        } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public void openBluetoothSettings() {
        try {
            Intent i = new Intent(Settings.ACTION_BLUETOOTH_SETTINGS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(i);
        } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public void checkForUpdates(String repo, String currentVersion) {
        updater.checkLatestRelease(repo, currentVersion, false);
    }

    @JavascriptInterface
    public void checkForUpdatesSilent(String repo, String currentVersion) {
        updater.checkLatestRelease(repo, currentVersion, true);
    }

    @JavascriptInterface
    public void downloadAndInstallUpdate(String apkUrl) {
        updater.downloadAndInstall(apkUrl);
    }

    @JavascriptInterface
    public void cancelUpdateDownload() {
        updater.cancelDownload();
    }

    /** CORS-free HTTPS JSON fetcher for Native EV Radar (Tier 1 VoltMap / Tier 2 BEE India / Tier 3 OSM). */
    @JavascriptInterface
    public String fetchRadarJson(String rawUrl) {
        if (rawUrl == null) return "";
        String current = rawUrl.trim();
        if (current.isEmpty() || current.length() > 1024) return "";
        HttpURLConnection conn = null;
        try {
            for (int hop = 0; hop <= 1; hop++) {
                URL url = new URL(current);
                if (!"https".equalsIgnoreCase(url.getProtocol())) return "";
                String host = url.getHost();
                if (host == null || host.isEmpty() || isBlockedRadarHost(host)) return "";
                conn = (HttpURLConnection) url.openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(7000);
                conn.setReadTimeout(7000);
                conn.setRequestProperty("User-Agent", "CarCockpit/1.0.12 (Android)");
                conn.setRequestProperty("Accept", "application/json, text/plain;q=0.8");
                conn.setRequestProperty("Accept-Encoding", "identity");
                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    if (hop == 1) return "";
                    String loc = conn.getHeaderField("Location");
                    conn.disconnect();
                    conn = null;
                    if (loc == null || loc.trim().isEmpty()) return "";
                    URL nextUrl = new URL(url, loc.trim());
                    if (!"https".equalsIgnoreCase(nextUrl.getProtocol())) return "";
                    current = nextUrl.toString();
                    continue;
                }
                if (code < 200 || code >= 300) return "";
                int maxBytes = 512 * 1024;
                if (conn.getContentLength() > maxBytes) return "";
                try (InputStream in = conn.getInputStream();
                     ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                    byte[] buf = new byte[8192];
                    int total = 0, n;
                    while ((n = in.read(buf)) != -1) {
                        total += n;
                        if (total > maxBytes) return "";
                        out.write(buf, 0, n);
                    }
                    String body = out.toString("UTF-8").trim();
                    if (body.isEmpty()) return "";
                    char first = body.charAt(0);
                    if (first != '{' && first != '[') return "";
                    return body;
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        return "";
    }

    private boolean isBlockedRadarHost(String host) {
        String h = host.trim().toLowerCase(Locale.US);
        if (h.equals("localhost") || h.endsWith(".localhost") || h.endsWith(".local")) return true;
        try {
            InetAddress[] addrs = InetAddress.getAllByName(h);
            if (addrs.length == 0) return true;
            for (InetAddress addr : addrs) {
                if (addr.isLoopbackAddress() || addr.isAnyLocalAddress()
                        || addr.isSiteLocalAddress() || addr.isLinkLocalAddress()
                        || addr.isMulticastAddress()) return true;
                byte[] b = addr.getAddress();
                if (b.length == 4) {
                    int b0 = b[0] & 0xFF, b1 = b[1] & 0xFF;
                    if (b0 == 0 || (b0 == 100 && b1 >= 64 && b1 <= 127) || (b0 == 169 && b1 == 254)) return true;
                } else if (b.length == 16 && ((b[0] & 0xFF) & 0xFE) == 0xFC) {
                    return true;
                }
            }
            return false;
        } catch (Exception e) {
            return true;
        }
    }

    @JavascriptInterface
    public void openNavigation(double lat, double lng, String label) {
        if (Double.isNaN(lat) || Double.isNaN(lng)) return;
        activity.runOnUiThread(() -> {
            try {
                String safeLabel = Uri.encode(label != null && !label.isEmpty() ? label : "EV Charger");
                Uri geo = Uri.parse(String.format(Locale.US, "geo:%.6f,%.6f?q=%.6f,%.6f(%s)", lat, lng, lat, lng, safeLabel));
                Intent intent = new Intent(Intent.ACTION_VIEW, geo);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                activity.startActivity(intent);
            } catch (Exception ignored) {}
        });
    }

    @JavascriptInterface
    public void saveOtaToken(String token) {
        updater.saveToken(token);
    }

    @JavascriptInterface
    public boolean hasOtaToken() {
        return updater.hasToken();
    }

    public void setTreelScanner(TreelBleScanner scanner) {
        this.treelScanner = scanner;
    }

    @JavascriptInterface
    public void saveTreelMap(String json) {
        if (treelScanner != null) treelScanner.saveMapJson(json);
    }

    @JavascriptInterface
    public void scanTreelSensors() {
        if (treelScanner != null) {
            treelScanner.stop();
            treelScanner.start();
        }
    }

    @JavascriptInterface
    public void openNotificationSettings() {
        try {
            Intent i = new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS");
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(i);
        } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public void openUsageAccessSettings() {
        try {
            Intent i = new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(i);
        } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public boolean hasUsageStatsAccess() {
        try {
            AppOpsManager appOps = (AppOpsManager) activity.getSystemService(Context.APP_OPS_SERVICE);
            if (appOps == null) return false;
            int mode = appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), activity.getPackageName());
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (Exception e) {
            return false;
        }
    }

    @JavascriptInterface
    public void openEqualizer() {
        if (launchByLabelMatch("equalizer", "dsp", "viper")) return;
        try {
            Intent eq = new Intent("android.media.action.DISPLAY_AUDIO_EFFECT_CONTROL_PANEL");
            eq.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(eq);
        } catch (Exception ignored) {}
    }

    @JavascriptInterface
    public String startPhoneSetup() {
        return configServer.startAndGetUrl();
    }

    /** 1-Tap Wi-Fi Offline Map Prefetch: Smart Tiered Z12-Z14 (12km) + Z15 (4km) around Home & Work. */
    @JavascriptInterface
    public void prefetchOfflineTiles(double lat1, double lng1, double lat2, double lng2) {
        if (!prefetchRunning.compareAndSet(false, true)) {
            emitPrefetch(0, 0, "Offline map download already running");
            return;
        }
        tileExecutor.execute(() -> {
            try {
                File cacheRoot = new File(activity.getFilesDir(), "map_tiles");
                String[][] layers = {
                        {"World_Street_Map", "https://services.arcgisonline.com/ArcGIS/rest/services/World_Street_Map/MapServer/tile/"}
                };
                Set<String> keys = new HashSet<>();
                List<String[]> jobs = new ArrayList<>();
                double[][] centers = {{lat1, lng1}, {lat2, lng2}};
                int[][] zoomRadii = {{12, 2}, {13, 3}, {14, 5}, {15, 4}};
                for (double[] c : centers) {
                    if (Math.abs(c[0]) > 85 || Math.abs(c[1]) > 180) continue;
                    for (int[] zr : zoomRadii) {
                        int z = zr[0], r = zr[1];
                        int cx = lonToTileX(c[1], z);
                        int cy = latToTileY(c[0], z);
                        for (int dy = -r; dy <= r; dy++) {
                            for (int dx = -r; dx <= r; dx++) {
                                int tx = cx + dx, ty = cy + dy;
                                if (tx < 0 || ty < 0) continue;
                                for (String[] lyr : layers) {
                                    String k = lyr[0] + "/" + z + "/" + ty + "/" + tx;
                                    if (keys.add(k)) {
                                        jobs.add(new String[]{lyr[0], lyr[1] + z + "/" + ty + "/" + tx, String.valueOf(z), String.valueOf(ty), String.valueOf(tx)});
                                    }
                                }
                            }
                        }
                    }
                }
                int total = jobs.size();
                int done = 0;
                emitPrefetch(0, total, "Downloading offline maps...");
                for (String[] j : jobs) {
                    File f = new File(new File(new File(new File(cacheRoot, j[0]), j[2]), j[3]), j[4] + ".png");
                    if (!f.exists() || f.length() == 0) {
                        downloadTileQuietly(j[1], f);
                        try { Thread.sleep(90); } catch (InterruptedException ignored) { break; }
                    }
                    done++;
                    if (done % 12 == 0 || done == total) {
                        emitPrefetch(done, total, done == total ? "Offline map ready (" + total + " tiles cached)" : "Cached " + done + " / " + total + " tiles");
                    }
                }
            } catch (Exception e) {
                emitPrefetch(0, 0, "Offline download interrupted — connect Wi-Fi and retry");
            } finally {
                prefetchRunning.set(false);
            }
        });
    }

    private void downloadTileQuietly(String urlStr, File dest) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setConnectTimeout(3000);
            conn.setReadTimeout(4000);
            conn.setRequestProperty("User-Agent", "CarCockpit/1.0.5 (Android)");
            if (conn.getResponseCode() == 200) {
                File p = dest.getParentFile();
                if (p != null && !p.exists()) p.mkdirs();
                File tmp = new File(p, dest.getName() + ".tmp");
                try (InputStream in = conn.getInputStream(); FileOutputStream out = new FileOutputStream(tmp)) {
                    byte[] buf = new byte[4096];
                    int r;
                    while ((r = in.read(buf)) != -1) out.write(buf, 0, r);
                }
                if (tmp.length() > 0) tmp.renameTo(dest);
                else tmp.delete();
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private int lonToTileX(double lon, int z) {
        return (int) Math.floor((lon + 180.0) / 360.0 * (1 << z));
    }

    private int latToTileY(double lat, int z) {
        double rad = Math.toRadians(lat);
        return (int) Math.floor((1.0 - Math.log(Math.tan(rad) + 1.0 / Math.cos(rad)) / Math.PI) / 2.0 * (1 << z));
    }

    private void emitPrefetch(int done, int total, String msg) {
        activity.runOnUiThread(() -> {
            if (!activity.isFinishing() && !activity.isDestroyed() && webView != null) {
                webView.evaluateJavascript("window.onTilePrefetchProgress && window.onTilePrefetchProgress("
                        + done + "," + total + "," + JSONObject.quote(msg) + ");", null);
            }
        });
    }

    @JavascriptInterface
    public String fetchJsonUrl(String rawUrl) {
        if (rawUrl == null) return "";
        String trimmed = rawUrl.trim();
        HttpURLConnection conn = null;
        try {
            Uri uri = Uri.parse(trimmed);
            if (!"https".equalsIgnoreCase(uri.getScheme())) return "";
            String host = uri.getHost();
            if (host == null || host.isEmpty()) return "";
            InetAddress resolved = InetAddress.getByName(host);
            if (resolved.isLoopbackAddress() || resolved.isSiteLocalAddress() || resolved.isLinkLocalAddress()) {
                return "";
            }
            String target = trimmed;
            if (uri.getQuery() == null && !trimmed.endsWith("/json")) {
                target = trimmed.replaceAll("/+$", "") + "/json";
            }
            conn = (HttpURLConnection) new URL(target).openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(6000);
            conn.setRequestMethod("GET");
            if (conn.getResponseCode() == 200) {
                StringBuilder sb = new StringBuilder();
                try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                    char[] buf = new char[4096];
                    int read;
                    while ((read = br.read(buf)) != -1) {
                        if (sb.length() + read > MAX_JSON_BYTES) break;
                        sb.append(buf, 0, read);
                    }
                }
                return sb.toString();
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        return "";
    }

    /** Ultra-safe 3-tier TBox protection rule: never touches TBox hardware daemons (LED, FOTA, ApkInstaller, microG, AutoKit, Car). */
    private boolean isProtectedPackage(String pkg, String labelLower, ApplicationInfo ai) {
        if (pkg == null || pkg.isEmpty()) return true;
        String p = pkg.toLowerCase(Locale.US);
        if (RAM_WHITELIST.contains(pkg)) return true;
        if (EXPLICIT_CLEANABLE_OVERRIDES.contains(p)) return false;

        if (p.startsWith("com.android.") || p.startsWith("android")
                || p.startsWith("com.allwinner.") || p.startsWith("com.softwinner.")
                || p.startsWith("com.carlinkit.") || p.startsWith("cn.manstep.")
                || p.startsWith("com.zjinnova.") || p.startsWith("net.easyconn.")
                || p.startsWith("org.microg.") || p.startsWith("com.mgoogle.")
                || p.contains("systemui") || p.contains("inputmethod") || p.contains("keyboard")
                || p.contains("webview") || p.contains("google.android.gms") || p.contains("google.android.gsf")
                || p.contains("bluetooth") || p.contains("telecom") || p.contains("phone")
                || p.contains("quickstep") || p.contains("launcher") || p.contains("fota")
                || p.contains("otaupdate") || p.contains("apkinstaller") || p.contains("packageinstaller")
                || p.contains("carbit") || p.contains("easyconn") || p.contains("autokit")
                || p.contains("phonemirror") || p.contains("microg") || p.contains("backcar")
                || p.contains("equalizer") || p.contains("treel") || p.contains("smarttyre")) {
            return true;
        }
        if (ai != null && (ai.flags & (ApplicationInfo.FLAG_PERSISTENT | ApplicationInfo.FLAG_SYSTEM)) != 0) {
            return true;
        }
        if (labelLower != null) {
            String lbl = labelLower.trim();
            if (lbl.equals("led") || lbl.equals("car") || lbl.equals("backcar") || lbl.equals("files")
                    || lbl.contains("autokit") || lbl.contains("fota") || lbl.contains("apkinstaller")
                    || lbl.contains("apk installer") || lbl.contains("carbit") || lbl.contains("microg")
                    || lbl.contains("quickstep") || lbl.contains("launcher") || lbl.contains("settings")
                    || lbl.contains("music") || lbl.contains("spotify") || lbl.contains("treel")
                    || lbl.contains("equalizer") || lbl.contains("bt phone") || lbl.contains("bluetooth")) {
                return true;
            }
        }
        return false;
    }

    private List<ResolveInfo> collectLiveCleanableApps(boolean[] outLiveOnly) {
        List<ResolveInfo> result = new ArrayList<>();
        try {
            PackageManager pm = activity.getPackageManager();
            Intent q = new Intent(Intent.ACTION_MAIN, null);
            q.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> allLauncher = pm.queryIntentActivities(q, 0);
            Map<String, ResolveInfo> byPkg = new HashMap<>();
            for (ResolveInfo ri : allLauncher) {
                if (ri == null || ri.activityInfo == null) continue;
                String pkg = ri.activityInfo.packageName;
                if (pkg == null || byPkg.containsKey(pkg)) continue;
                String name = String.valueOf(ri.loadLabel(pm));
                if (isProtectedPackage(pkg, name.toLowerCase(Locale.US), ri.activityInfo.applicationInfo)) continue;
                byPkg.put(pkg, ri);
            }

            Set<String> runningPkgs = new HashSet<>();
            ActivityManager am = (ActivityManager) activity.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                List<ActivityManager.RunningAppProcessInfo> procs = am.getRunningAppProcesses();
                if (procs != null) {
                    for (ActivityManager.RunningAppProcessInfo proc : procs) {
                        if (proc.pkgList != null) Collections.addAll(runningPkgs, proc.pkgList);
                    }
                }
            }

            boolean hasUsage = hasUsageStatsAccess();
            outLiveOnly[0] = hasUsage;
            if (hasUsage) {
                UsageStatsManager usm = (UsageStatsManager) activity.getSystemService(Context.USAGE_STATS_SERVICE);
                long now = System.currentTimeMillis();
                Map<String, Long> lastUsed = new HashMap<>();
                if (usm != null) {
                    List<UsageStats> stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - LIVE_APP_WINDOW_MS, now);
                    if (stats != null) {
                        for (UsageStats u : stats) {
                            String pkg = u.getPackageName();
                            long t = u.getLastTimeUsed();
                            if (t >= now - LIVE_APP_WINDOW_MS && byPkg.containsKey(pkg)) {
                                Long prev = lastUsed.get(pkg);
                                if (prev == null || t > prev) lastUsed.put(pkg, t);
                            }
                        }
                    }
                }
                for (String rp : runningPkgs) {
                    if (byPkg.containsKey(rp) && !lastUsed.containsKey(rp)) lastUsed.put(rp, now);
                }
                List<Map.Entry<String, Long>> sorted = new ArrayList<>(lastUsed.entrySet());
                Collections.sort(sorted, (a, b) -> Long.compare(b.getValue(), a.getValue()));
                for (Map.Entry<String, Long> e : sorted) result.add(byPkg.get(e.getKey()));
                return result;
            }

            List<ResolveInfo> activeFallback = new ArrayList<>();
            for (ResolveInfo ri : byPkg.values()) {
                ApplicationInfo ai = ri.activityInfo.applicationInfo;
                boolean isRunning = runningPkgs.contains(ri.activityInfo.packageName);
                boolean isStopped = ai != null && (ai.flags & ApplicationInfo.FLAG_STOPPED) != 0;
                if (isRunning || !isStopped) activeFallback.add(ri);
            }
            Collections.sort(activeFallback, new ResolveInfo.DisplayNameComparator(pm));
            return activeFallback;
        } catch (Exception ignored) {}
        return result;
    }

    @JavascriptInterface
    public String getCleanableApps() {
        JSONObject resp = new JSONObject();
        JSONArray arr = new JSONArray();
        boolean[] liveOnly = new boolean[]{false};
        try {
            PackageManager pm = activity.getPackageManager();
            List<ResolveInfo> apps = collectLiveCleanableApps(liveOnly);
            int cap = Math.min(apps.size(), 60);
            for (int i = 0; i < cap; i++) {
                ResolveInfo ri = apps.get(i);
                String pkg = ri.activityInfo.packageName;
                String name = String.valueOf(ri.loadLabel(pm));
                JSONObject o = new JSONObject();
                o.put("pkg", pkg);
                o.put("name", name);
                o.put("icon", drawableToBase64(ri.loadIcon(pm)));
                arr.put(o);
            }
            resp.put("liveOnly", liveOnly[0]);
            resp.put("totalCount", apps.size());
            resp.put("apps", arr);
        } catch (Exception ignored) {}
        return resp.toString();
    }

    @JavascriptInterface
    public String killBackgroundApp(String pkg) {
        JSONObject o = new JSONObject();
        try {
            PackageManager pm = activity.getPackageManager();
            ApplicationInfo ai = null;
            String labelLower = "";
            try {
                ai = pm.getApplicationInfo(pkg, 0);
                labelLower = String.valueOf(pm.getApplicationLabel(ai)).toLowerCase(Locale.US);
            } catch (Exception ignored) {}
            if (isProtectedPackage(pkg, labelLower, ai)) {
                o.put("freedMb", 0);
                return o.toString();
            }
            ActivityManager am = (ActivityManager) activity.getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) { o.put("freedMb", 0); return o.toString(); }
            ActivityManager.MemoryInfo before = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(before);
            am.killBackgroundProcesses(pkg);
            ActivityManager.MemoryInfo after = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(after);
            long freedMb = Math.max(0, (after.availMem - before.availMem) / (1024 * 1024));
            o.put("freedMb", freedMb);
        } catch (Exception ignored) {}
        return o.toString();
    }

    @JavascriptInterface
    public String cleanLiveBackgroundApps() {
        JSONObject o = new JSONObject();
        try {
            ActivityManager am = (ActivityManager) activity.getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) {
                o.put("freedMb", 0); o.put("killedCount", 0); o.put("liveOnly", false);
                return o.toString();
            }
            ActivityManager.MemoryInfo before = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(before);
            boolean[] liveOnly = new boolean[]{false};
            List<ResolveInfo> apps = collectLiveCleanableApps(liveOnly);
            int killed = 0;
            for (ResolveInfo ri : apps) {
                am.killBackgroundProcesses(ri.activityInfo.packageName);
                killed++;
            }
            System.gc();
            try { Thread.sleep(220); } catch (InterruptedException ignored) {}
            ActivityManager.MemoryInfo after = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(after);
            long freedMb = Math.max(0, (after.availMem - before.availMem) / (1024 * 1024));
            o.put("freedMb", freedMb);
            o.put("killedCount", killed);
            o.put("liveOnly", liveOnly[0]);
        } catch (Exception ignored) {}
        return o.toString();
    }

    private String findStockLauncherPkg() {
        try {
            PackageManager pm = activity.getPackageManager();
            Intent home = new Intent(Intent.ACTION_MAIN);
            home.addCategory(Intent.CATEGORY_HOME);
            String fallback = null;
            for (ResolveInfo ri : pm.queryIntentActivities(home, 0)) {
                if (ri == null || ri.activityInfo == null) continue;
                String pkg = ri.activityInfo.packageName;
                if (pkg == null || pkg.equals(activity.getPackageName())) continue;
                ApplicationInfo ai = ri.activityInfo.applicationInfo;
                boolean isSystem = ai != null && (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                if (isSystem) {
                    activity.getSharedPreferences("cockpit_sys", Context.MODE_PRIVATE)
                            .edit().putString("stock_home_pkg", pkg).apply();
                    return pkg;
                }
                if (fallback == null) fallback = pkg;
            }
            if (fallback != null) {
                activity.getSharedPreferences("cockpit_sys", Context.MODE_PRIVATE)
                        .edit().putString("stock_home_pkg", fallback).apply();
                return fallback;
            }
        } catch (Exception ignored) {}
        return activity.getSharedPreferences("cockpit_sys", Context.MODE_PRIVATE).getString("stock_home_pkg", "");
    }

    @JavascriptInterface
    public String hibernateStockLauncher() {
        try {
            String stockPkg = findStockLauncherPkg();
            if (stockPkg == null || stockPkg.isEmpty()) return "No alternate system launcher found";
            ActivityManager am = (ActivityManager) activity.getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return "Activity service unavailable";
            am.killBackgroundProcesses(stockPkg);
            return "Hibernated stock launcher (" + stockPkg + ") · Tap Revive anytime";
        } catch (Exception e) {
            return "Could not hibernate stock launcher";
        }
    }

    @JavascriptInterface
    public void reviveStockLauncher() {
        try {
            String stockPkg = findStockLauncherPkg();
            if (stockPkg != null && !stockPkg.isEmpty()) {
                Intent launch = activity.getPackageManager().getLaunchIntentForPackage(stockPkg);
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    activity.startActivity(launch);
                    return;
                }
            }
        } catch (Exception ignored) {}
        openStockHome();
    }

    @JavascriptInterface
    public String getAppVersion() {
        try {
            return "v" + activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "v1.0.10";
        }
    }

    public void shutdown() {
        stopWelcomeVoice();
        tileExecutor.shutdownNow();
        if (configServer != null) configServer.stop();
        if (tts != null) {
            tts.stop();
            tts.shutdown();
            tts = null;
        }
    }
}
