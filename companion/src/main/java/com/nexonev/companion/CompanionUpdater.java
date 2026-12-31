package com.nexonev.companion;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

public class CompanionUpdater {

    public interface Callback {
        void onStatus(String status, boolean hasUpdate, String latestTag, String apkUrl);
    }

    private static final String DEFAULT_REPO = "microponky-lgtm/Car-Cockpit";
    private final Activity activity;

    public CompanionUpdater(Activity activity) {
        this.activity = activity;
    }

    public String getCurrentVersion() {
        try {
            return "v" + activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "v1.0.10";
        }
    }

    public void checkLatest(Callback cb) {
        final String cur = getCurrentVersion();
        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL("https://api.github.com/repos/" + DEFAULT_REPO + "/releases/latest").openConnection();
                conn.setConnectTimeout(6000);
                conn.setReadTimeout(6000);
                conn.setRequestProperty("Accept", "application/vnd.github+json");
                conn.setRequestProperty("User-Agent", "CockpitCompanion/" + cur);
                if (conn.getResponseCode() != 200) {
                    post(cb, "Could not reach GitHub (HTTP " + conn.getResponseCode() + ")", false, cur, "");
                    return;
                }
                StringBuilder sb = new StringBuilder();
                try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                }
                JSONObject rel = new JSONObject(sb.toString());
                String tag = rel.optString("tag_name", cur);
                JSONArray assets = rel.optJSONArray("assets");
                String apkUrl = "";
                if (assets != null) {
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject a = assets.getJSONObject(i);
                        String name = a.optString("name", "");
                        if (name.startsWith("Cockpit-Companion") && name.endsWith(".apk")) {
                            apkUrl = a.optString("browser_download_url", "");
                            break;
                        }
                    }
                }
                boolean hasUpd = !tag.equalsIgnoreCase(cur) && apkUrl.startsWith("https://");
                post(cb, hasUpd ? ("Update ready: " + tag) : ("Up to date (" + cur + ")"), hasUpd, tag, apkUrl);
            } catch (Exception e) {
                post(cb, "Update check failed — check internet", false, cur, "");
            } finally {
                if (conn != null) conn.disconnect();
            }
        }).start();
    }

    public void downloadAndInstall(String apkUrl, Callback cb) {
        if (apkUrl == null || !apkUrl.startsWith("https://")) return;
        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activity.getPackageManager().canRequestPackageInstalls()) {
                    post(cb, "Allow 'Install unknown apps' for Cockpit Companion, then tap again", true, "", apkUrl);
                    activity.runOnUiThread(() -> {
                        try {
                            Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + activity.getPackageName()));
                            activity.startActivity(i);
                        } catch (Exception ignored) {}
                    });
                    return;
                }
                post(cb, "Downloading Cockpit Companion APK...", false, "", apkUrl);
                conn = (HttpURLConnection) new URL(apkUrl).openConnection();
                conn.setInstanceFollowRedirects(true);
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(20000);
                if (conn.getResponseCode() != 200) {
                    post(cb, "Download failed (HTTP " + conn.getResponseCode() + ")", true, "", apkUrl);
                    return;
                }
                File apk = new File(activity.getCacheDir(), "cockpit_companion_update.apk");
                try (InputStream in = conn.getInputStream(); FileOutputStream out = new FileOutputStream(apk)) {
                    byte[] buf = new byte[8192];
                    int r;
                    while ((r = in.read(buf)) != -1) out.write(buf, 0, r);
                }
                post(cb, "Opening Android installer...", false, "", apkUrl);
                activity.runOnUiThread(() -> {
                    Uri contentUri = CompanionFileProvider.uriForApk(apk);
                    Intent install = new Intent(Intent.ACTION_VIEW);
                    install.setDataAndType(contentUri, "application/vnd.android.package-archive");
                    install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                    try { activity.startActivity(install); } catch (Exception ignored) {}
                });
            } catch (Exception e) {
                post(cb, "Download error — retry", true, "", apkUrl);
            } finally {
                if (conn != null) conn.disconnect();
            }
        }).start();
    }

    private void post(Callback cb, String msg, boolean hasUpd, String tag, String url) {
        activity.runOnUiThread(() -> {
            if (!activity.isFinishing() && !activity.isDestroyed()) cb.onStatus(msg, hasUpd, tag, url);
        });
    }
}
