package com.nexonev.cockpit;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.media.AudioManager;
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
import java.net.URL;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class CockpitBridge {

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
        this.tts = null; // Lazy-init only if needed; saves ~20 MB RAM on 2 GB TBox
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
                String pkg = ri.activityInfo.packageName;
                if (pkg.equals(activity.getPackageName())) continue;
                String name = ri.loadLabel(pm).toString();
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
        try {
            int size = 64;
            Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(bmp);
            d.setBounds(0, 0, size, size);
            d.draw(c);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.PNG, 85, out);
            bmp.recycle();
            return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
        } catch (Exception e) {
            return "";
        }
    }

    @JavascriptInterface
    public void launchApp(String packageName) {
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
                    String lbl = ri.loadLabel(pm).toString().trim().toLowerCase(Locale.US);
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
        // Launches the TBox 'Car' app to return straight to factory Tata Harman infotainment
        try {
            PackageManager pm = activity.getPackageManager();
            Intent i = new Intent(Intent.ACTION_MAIN, null);
            i.addCategory(Intent.CATEGORY_LAUNCHER);
            for (ResolveInfo ri : pm.queryIntentActivities(i, 0)) {
                String lbl = ri.loadLabel(pm).toString().trim().toLowerCase(Locale.US);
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
    public String trimBackgroundRam() {
        JSONObject o = new JSONObject();
        try {
            ActivityManager am = (ActivityManager) activity.getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo before = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(before);

            // Android 10 restricts getRunningAppProcesses(), so kill all non-whitelisted installed apps cleanly
            PackageManager pm = activity.getPackageManager();
            Intent q = new Intent(Intent.ACTION_MAIN, null);
            q.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> apps = pm.queryIntentActivities(q, 0);
            int killed = 0;
            for (ResolveInfo ri : apps) {
                String pkg = ri.activityInfo.packageName;
                String lbl = ri.loadLabel(pm).toString().toLowerCase(Locale.US);
                if (RAM_WHITELIST.contains(pkg) || lbl.contains("autokit") || lbl.equals("car")
                        || lbl.contains("music") || lbl.contains("spotify") || lbl.contains("treel")
                        || lbl.contains("equalizer")) {
                    continue;
                }
                am.killBackgroundProcesses(pkg);
                killed++;
            }
            System.gc();
            try { Thread.sleep(250); } catch (InterruptedException ignored) {}
            ActivityManager.MemoryInfo after = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(after);
            long freedMb = Math.max(0, (after.availMem - before.availMem) / (1024 * 1024));
            o.put("freedMb", freedMb);
            o.put("killedCount", killed);
        } catch (Exception ignored) {}
        return o.toString();
    }

    @JavascriptInterface
    public void sendMediaKey(String action) {
        try {
            AudioManager am = (AudioManager) activity.getSystemService(Context.AUDIO_SERVICE);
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
    public String fetchNthJson() {
        HttpURLConnection conn = null;
        try {
            URL url = new URL("https://nth-charger-monitor.microponky.workers.dev/json");
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(6000);
            conn.setRequestMethod("GET");
            if (conn.getResponseCode() == 200) {
                BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
                br.close();
                return sb.toString();
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        return "";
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
    public void openEqualizer() {
        // First try launching the TBox hardware Equalizer app, else Android system audio effects panel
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
        if (rawUrl == null || !rawUrl.startsWith("https://")) return "";
        HttpURLConnection conn = null;
        try {
            String target = rawUrl.endsWith("/json") ? rawUrl : rawUrl.replaceAll("/+$", "") + "/json";
            conn = (HttpURLConnection) new URL(target).openConnection();
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(6000);
            conn.setRequestMethod("GET");
            if (conn.getResponseCode() == 200) {
                BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
                br.close();
                return sb.toString();
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        return "";
    }


    private boolean isProtectedPackage(String pkg, String labelLower, android.content.pm.ApplicationInfo ai) {
        if (pkg == null) return true;
        String p = pkg.toLowerCase(Locale.US);
        if (RAM_WHITELIST.contains(pkg)) return true;
        if (p.startsWith("com.android.") || p.startsWith("android") || p.contains("systemui")
                || p.contains("inputmethod") || p.contains("keyboard") || p.contains("webview")
                || p.contains("google.android.gms") || p.contains("google.android.gsf")
                || p.contains("bluetooth") || p.contains("telecom") || p.contains("phone")) return true;
        if (ai != null && (ai.flags & android.content.pm.ApplicationInfo.FLAG_PERSISTENT) != 0) return true;
        if (labelLower != null && (labelLower.contains("autokit") || labelLower.equals("car")
                || labelLower.equals("backcar") || labelLower.contains("music") || labelLower.contains("spotify")
                || labelLower.contains("treel") || labelLower.contains("equalizer") || labelLower.contains("settings")
                || labelLower.contains("bt phone"))) return true;
        return false;
    }

    @JavascriptInterface
    public String getCleanableApps() {
        JSONArray arr = new JSONArray();
        try {
            PackageManager pm = activity.getPackageManager();
            Intent q = new Intent(Intent.ACTION_MAIN, null);
            q.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> apps = pm.queryIntentActivities(q, 0);
            Collections.sort(apps, new ResolveInfo.DisplayNameComparator(pm));
            for (ResolveInfo ri : apps) {
                String pkg = ri.activityInfo.packageName;
                String name = ri.loadLabel(pm).toString();
                if (isProtectedPackage(pkg, name.toLowerCase(Locale.US), ri.activityInfo.applicationInfo)) continue;
                JSONObject o = new JSONObject();
                o.put("pkg", pkg);
                o.put("name", name);
                arr.put(o);
            }
        } catch (Exception ignored) {}
        return arr.toString();
    }

    @JavascriptInterface
    public String killBackgroundApp(String pkg) {
        JSONObject o = new JSONObject();
        try {
            if (isProtectedPackage(pkg, "", null)) {
                o.put("freedMb", 0);
                return o.toString();
            }
            ActivityManager am = (ActivityManager) activity.getSystemService(Context.ACTIVITY_SERVICE);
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

    private String findStockLauncherPkg() {
        try {
            PackageManager pm = activity.getPackageManager();
            Intent home = new Intent(Intent.ACTION_MAIN);
            home.addCategory(Intent.CATEGORY_HOME);
            for (ResolveInfo ri : pm.queryIntentActivities(home, 0)) {
                String pkg = ri.activityInfo.packageName;
                if (!pkg.equals(activity.getPackageName())) {
                    activity.getSharedPreferences("cockpit_sys", Context.MODE_PRIVATE)
                            .edit().putString("stock_home_pkg", pkg).apply();
                    return pkg;
                }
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
            return "v1.0.3";
        }
    }

    public void shutdown() {
        if (configServer != null) configServer.stop();
        if (tts != null) {
            tts.stop();
            tts.shutdown();
        }
    }
}
