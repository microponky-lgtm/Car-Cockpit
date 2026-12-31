package com.nexonev.cockpit;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Hardened GitHub Releases OTA updater supporting BOTH Private (Fine-Grained PAT) and Public repos:
 * - Token stored strictly in app-private SharedPreferences (never hardcoded in repo/APK)
 * - Uses api.github.com asset URL + Accept: application/octet-stream for private repos
 * - Handles 302 redirect manually so Authorization header is NEVER leaked to third-party storage
 */
public class AppUpdater {

    private static final Pattern REPO_PATTERN = Pattern.compile("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$");
    private static final String PREF_NAME = "cockpit_ota_secure";
    private static final String KEY_TOKEN = "gh_pat";

    private final Activity activity;
    private final WebView webView;

    public AppUpdater(Activity activity, WebView webView) {
        this.activity = activity;
        this.webView = webView;
    }

    public void saveToken(String token) {
        SharedPreferences sp = activity.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        sp.edit().putString(KEY_TOKEN, token == null ? "" : token.trim()).apply();
    }

    public boolean hasToken() {
        String t = getToken();
        return t != null && !t.isEmpty();
    }

    private String getToken() {
        SharedPreferences sp = activity.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        return sp.getString(KEY_TOKEN, "");
    }

    private boolean isTrustedGithubUrl(String rawUrl) {
        try {
            Uri u = Uri.parse(rawUrl);
            if (!"https".equalsIgnoreCase(u.getScheme())) return false;
            String host = u.getHost();
            if (host == null) return false;
            String h = host.toLowerCase(Locale.US);
            return h.equals("github.com")
                    || h.equals("api.github.com")
                    || h.endsWith(".github.com")
                    || h.endsWith(".githubusercontent.com");
        } catch (Exception e) {
            return false;
        }
    }

    public void checkLatestRelease(final String repo, final String currentVersion) {
        if (repo == null || !REPO_PATTERN.matcher(repo.trim()).matches()) {
            emitResult("{\"hasUpdate\":false,\"error\":\"Invalid GitHub repo format (owner/repo)\"}");
            return;
        }
        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                URL url = new URL("https://api.github.com/repos/" + repo.trim() + "/releases/latest");
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestProperty("Accept", "application/vnd.github+json");
                conn.setRequestProperty("User-Agent", "Car-Cockpit-Updater");
                String token = getToken();
                if (!token.isEmpty()) {
                    conn.setRequestProperty("Authorization", "Bearer " + token);
                }
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(8000);

                int code = conn.getResponseCode();
                if (code == 401 || code == 403) {
                    emitResult("{\"hasUpdate\":false,\"error\":\"Token unauthorized — check read-only PAT\"}");
                    return;
                }
                if (code != 200) {
                    emitResult("{\"hasUpdate\":false,\"error\":\"No release found (add PAT if private repo)\"}");
                    return;
                }
                BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
                br.close();

                JSONObject rel = new JSONObject(sb.toString());
                String latestTag = rel.optString("tag_name", currentVersion);
                String notes = rel.optString("body", "").replaceAll("[#*`]", "").trim();
                JSONArray assets = rel.optJSONArray("assets");
                String apkUrl = "";
                long apkBytes = 0;
                if (assets != null) {
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject a = assets.getJSONObject(i);
                        String aname = a.optString("name", "");
                        if (aname.startsWith("Car-Cockpit") && aname.endsWith(".apk")) {
                            // Private repos require API asset url + octet-stream; public repos work with either
                            apkUrl = !token.isEmpty()
                                    ? a.optString("url", "")
                                    : a.optString("browser_download_url", "");
                            apkBytes = a.optLong("size", 0);
                            break;
                        }
                    }
                }
                boolean hasUpdate = !latestTag.equalsIgnoreCase(currentVersion) && isTrustedGithubUrl(apkUrl);
                JSONObject out = new JSONObject();
                out.put("hasUpdate", hasUpdate);
                out.put("latestTag", latestTag);
                out.put("apkUrl", apkUrl);
                out.put("notes", notes.length() > 160 ? notes.substring(0, 157) + "..." : notes);
                out.put("sizeMb", String.format(Locale.US, "%.1f", apkBytes / (1024.0 * 1024.0)));
                emitResult(out.toString());
            } catch (Exception e) {
                emitResult("{\"hasUpdate\":false,\"error\":\"Offline or GitHub unreachable\"}");
            } finally {
                if (conn != null) conn.disconnect();
            }
        }).start();
    }

    public void downloadAndInstall(final String apkUrl) {
        if (!isTrustedGithubUrl(apkUrl)) {
            emitResult("{\"hasUpdate\":false,\"error\":\"Blocked untrusted download host\"}");
            return;
        }
        new Thread(() -> {
            HttpURLConnection conn = null;
            HttpURLConnection dlConn = null;
            try {
                String token = getToken();
                URL url = new URL(apkUrl);
                conn = (HttpURLConnection) url.openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setRequestProperty("User-Agent", "Car-Cockpit-Updater");
                if (!token.isEmpty() && apkUrl.startsWith("https://api.github.com/")) {
                    conn.setRequestProperty("Authorization", "Bearer " + token);
                    conn.setRequestProperty("Accept", "application/octet-stream");
                }
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(20000);

                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    if (loc == null || !isTrustedGithubUrl(loc)) {
                        emitResult("{\"hasUpdate\":false,\"error\":\"Blocked untrusted redirect\"}");
                        return;
                    }
                    // Open clean unauthenticated connection to signed GitHub storage URL (never forwards PAT)
                    dlConn = (HttpURLConnection) new URL(loc).openConnection();
                    dlConn.setRequestProperty("User-Agent", "Car-Cockpit-Updater");
                    dlConn.setConnectTimeout(10000);
                    dlConn.setReadTimeout(25000);
                } else if (code == 200) {
                    dlConn = conn;
                } else {
                    emitResult("{\"hasUpdate\":true,\"error\":\"Download error HTTP " + code + "\"}");
                    return;
                }

                int total = Math.max(1, dlConn.getContentLength());
                File outFile = new File(activity.getCacheDir(), "cockpit-update.apk");
                if (outFile.exists()) outFile.delete();

                InputStream in = dlConn.getInputStream();
                FileOutputStream fos = new FileOutputStream(outFile);
                byte[] buf = new byte[8192];
                int read;
                long downloaded = 0;
                int lastPct = -1;

                while ((read = in.read(buf)) != -1) {
                    fos.write(buf, 0, read);
                    downloaded += read;
                    int pct = (int) Math.min(100, (downloaded * 100L) / total);
                    if (pct != lastPct) {
                        lastPct = pct;
                        emitProgress(pct, downloaded / (1024.0 * 1024.0), total / (1024.0 * 1024.0));
                    }
                }
                fos.flush();
                fos.close();
                in.close();

                emitProgress(100, downloaded / (1024.0 * 1024.0), total / (1024.0 * 1024.0));
                triggerApkInstall();
            } catch (Exception e) {
                emitResult("{\"hasUpdate\":true,\"error\":\"Download failed — check Wi-Fi\"}");
            } finally {
                if (dlConn != null && dlConn != conn) dlConn.disconnect();
                if (conn != null) conn.disconnect();
            }
        }).start();
    }

    private void triggerApkInstall() {
        activity.runOnUiThread(() -> {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                        && !activity.getPackageManager().canRequestPackageInstalls()) {
                    Intent perm = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:" + activity.getPackageName()));
                    perm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    activity.startActivity(perm);
                    return;
                }
                Uri apkUri = Uri.parse("content://" + ApkFileProvider.AUTHORITY + "/cockpit-update.apk");
                Intent install = new Intent(Intent.ACTION_VIEW);
                install.setDataAndType(apkUri, "application/vnd.android.package-archive");
                install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                activity.startActivity(install);
            } catch (Exception ignored) {}
        });
    }

    private void emitResult(final String json) {
        final String quoted = JSONObject.quote(json);
        activity.runOnUiThread(() -> webView.evaluateJavascript(
                "window.onUpdaterResult && window.onUpdaterResult(" + quoted + ");", null));
    }

    private void emitProgress(final int pct, final double dlMb, final double totalMb) {
        final String dl = String.format(Locale.US, "%.2f", dlMb);
        final String tot = String.format(Locale.US, "%.2f", totalMb);
        activity.runOnUiThread(() -> webView.evaluateJavascript(
                "window.onUpdaterProgress && window.onUpdaterProgress(" + pct + ",'" + dl + "','" + tot + "');", null));
    }
}
