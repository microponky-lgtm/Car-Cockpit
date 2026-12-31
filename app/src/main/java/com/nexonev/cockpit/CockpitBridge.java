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
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.media.AudioManager;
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

public class CockpitBridge {

    private static final int MAX_JSON_BYTES = 256 * 1024;
    private static final long LIVE_APP_WINDOW_MS = 4L * 60L * 60L * 1000L; // 4 hours

    private final MainActivity activity;
    private final WebView webView;
    private TextToSpeech tts;
    private final AppUpdater updater;
    private TreelBleScanner treelScanner;
    private final LocalConfigServer configServer;
    private static final Set<String> RAM_WHITELIST = new HashSet<>(Arrays.asList(
            "com.nexonev.cockpit",
            "cn.manstep.phonemirrorBox",
            "com.spotify.music",
            "com.google.android.apps.youtube.music",
            "com.treel.care",
            "com.android.systemui"
    ));

    public CockpitBridge(MainActivity activity, WebView webView) {
        this.activity = activity;
        this.webView = webView;
        this.updater = new AppUpdater(activity, webView);
        this.configServer = new LocalConfigServer(activity, webView);
        this.tts = null;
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
        updater.checkLatestRelease(repo, currentVersion);
    }

    @JavascriptInterface
    public void downloadAndInstallUpdate(String apkUrl) {
        updater.downloadAndInstall(apkUrl);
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

    private boolean isProtectedPackage(String pkg, String labelLower, ApplicationInfo ai) {
        if (pkg == null || pkg.isEmpty()) return true;
        String p = pkg.toLowerCase(Locale.US);
        if (RAM_WHITELIST.contains(pkg)) return true;
        if (p.startsWith("com.android.") || p.startsWith("android") || p.contains("systemui")
                || p.contains("inputmethod") || p.contains("keyboard") || p.contains("webview")
                || p.contains("google.android.gms") || p.contains("google.android.gsf")
                || p.contains("bluetooth") || p.contains("telecom") || p.contains("phone")) return true;
        if (ai != null && (ai.flags & ApplicationInfo.FLAG_PERSISTENT) != 0) return true;
        if (labelLower != null && (labelLower.contains("autokit") || labelLower.equals("car")
                || labelLower.equals("backcar") || labelLower.contains("music") || labelLower.contains("spotify")
                || labelLower.contains("treel") || labelLower.contains("equalizer") || labelLower.contains("settings")
                || labelLower.contains("bt phone"))) return true;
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
                        if (proc.pkgList != null) {
                            Collections.addAll(runningPkgs, proc.pkgList);
                        }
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
                    if (byPkg.containsKey(rp) && !lastUsed.containsKey(rp)) {
                        lastUsed.put(rp, now);
                    }
                }
                List<Map.Entry<String, Long>> sorted = new ArrayList<>(lastUsed.entrySet());
                Collections.sort(sorted, (a, b) -> Long.compare(b.getValue(), a.getValue()));
                for (Map.Entry<String, Long> e : sorted) {
                    result.add(byPkg.get(e.getKey()));
                }
                return result;
            }

            // Fallback when Usage Access is not yet enabled: filter out stopped / never-launched apps
            List<ResolveInfo> activeFallback = new ArrayList<>();
            for (ResolveInfo ri : byPkg.values()) {
                ApplicationInfo ai = ri.activityInfo.applicationInfo;
                boolean isRunning = runningPkgs.contains(ri.activityInfo.packageName);
                boolean isStopped = ai != null && (ai.flags & ApplicationInfo.FLAG_STOPPED) != 0;
                if (isRunning || !isStopped) {
                    activeFallback.add(ri);
                }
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
            if (am == null) {
                o.put("freedMb", 0);
                return o.toString();
            }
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
                o.put("freedMb", 0);
                o.put("killedCount", 0);
                o.put("liveOnly", false);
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
            return "v1.0.4";
        }
    }

    public void shutdown() {
        if (configServer != null) configServer.stop();
        if (tts != null) {
            tts.stop();
            tts.shutdown();
            tts = null;
        }
    }
}
