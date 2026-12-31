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
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

/**
 * Hardened GitHub Releases OTA updater for Car-Cockpit (:app):
 * - Semantic numeric version compare (v1.0.10 vs v1.0.11)
 * - Supports silent auto-check on boot + rich release notes for CleanYourTV-style Update Popup
 * - Cancelable streaming download with live %, MB progress & APK magic-byte verification
 * - Handles 302 redirect manually so PAT is NEVER leaked to third-party storage
 */
public class AppUpdater {

    private static final Pattern REPO_PATTERN = Pattern.compile("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$");
    private static final String PREF_NAME = "cockpit_ota_secure";
    private static final String KEY_TOKEN = "gh_pat";

    private final Activity activity;
    private final WebView webView;
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private volatile HttpURLConnection activeConn;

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

    public static boolean isNewerVersion(String remoteTag, String currentTag) {
        int[] r = parseSemver(remoteTag);
        int[] c = parseSemver(currentTag);
        int len = Math.max(r.length, c.length);
        for (int i = 0; i < len; i++) {
            int rv = i < r.length ? r[i] : 0;
            int cv = i < c.length ? c[i] : 0;
            if (rv != cv) return rv > cv;
        }
        return false;
    }

    private static int[] parseSemver(String raw) {
        if (raw == null) return new int[]{0};
        String s = raw.trim();
        if (s.startsWith("v") || s.startsWith("V")) s = s.substring(1);
        int dash = s.indexOf('-');
        if (dash >= 0) s = s.substring(0, dash);
        int plus = s.indexOf('+');
        if (plus >= 0) s = s.substring(0, plus);
        String[] parts = s.split("\\.");
        int[] out = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            try { out[i] = Integer.parseInt(parts[i].replaceAll("[^0-9]", "")); }
            catch (Exception e) { out[i] = 0; }
        }
        return out;
    }

    private boolean isTrustedGithubUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.isEmpty()) return false;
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
        checkLatestRelease(repo, currentVersion, false);
    }

    public void checkLatestRelease(final String repo, final String currentVersion, final boolean silent) {
        if (repo == null || !REPO_PATTERN.matcher(repo.trim()).matches()) {
            if (!silent) emitResult("{\"hasUpdate\":false,\"silent\":false,\"error\":\"Invalid GitHub repo format (owner/repo)\"}");
            return;
        }
        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                URL url = new URL("https://api.github.com/repos/" + repo.trim() + "/releases/latest");
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestProperty("Accept", "application/vnd.github+json");
                conn.setRequestProperty("User-Agent", "Car-Cockpit-Updater/" + currentVersion);
                String token = getToken();
                if (!token.isEmpty()) {
                    conn.setRequestProperty("Authorization", "Bearer " + token);
                }
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(8000);

                int code = conn.getResponseCode();
                if (code == 401 || code == 403) {
                    if (!silent) emitResult("{\"hasUpdate\":false,\"silent\":false,\"error\":\"Token unauthorized — check read-only PAT\"}");
                    return;
                }
                if (code != 200) {
                    if (!silent) emitResult("{\"hasUpdate\":false,\"silent\":false,\"error\":\"No release found (add PAT if private repo)\"}");
                    return;
                }
                BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
                br.close();

                JSONObject rel = new JSONObject(sb.toString());
                String latestTag = rel.optString("tag_name", currentVersion);
                String rawBody = rel.isNull("body") ? "" : rel.optString("body", "");
                if ("null".equalsIgnoreCase(rawBody.trim())) rawBody = "";
                String notes = rawBody
                        .replace("\r\n", "\n")
                        .replaceAll("(?m)^#{1,4}\\s*", "")
                        .replace("**", "")
                        .replace("`", "")
                        .trim();
                JSONArray assets = rel.optJSONArray("assets");
                String apkUrl = "";
                long apkBytes = 0;
                if (assets != null) {
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject a = assets.getJSONObject(i);
                        String aname = a.optString("name", "");
                        if (aname.startsWith("Car-Cockpit") && aname.endsWith(".apk")) {
                            apkUrl = !token.isEmpty()
                                    ? a.optString("url", "")
                                    : a.optString("browser_download_url", "");
                            apkBytes = a.optLong("size", 0);
                            break;
                        }
                    }
                }
                boolean hasUpdate = isNewerVersion(latestTag, currentVersion) && isTrustedGithubUrl(apkUrl);
                JSONObject out = new JSONObject();
                out.put("hasUpdate", hasUpdate);
                out.put("silent", silent);
                out.put("latestTag", latestTag);
                out.put("apkUrl", apkUrl);
                if (notes.isEmpty()) notes = "• Performance upgrades, UI polish, and latest EV Radar improvements.";
                out.put("notes", notes.length() > 600 ? notes.substring(0, 597) + "..." : notes);
                out.put("sizeMb", String.format(Locale.US, "%.1f", apkBytes / (1024.0 * 1024.0)));
                emitResult(out.toString());
            } catch (Exception e) {
                if (!silent) emitResult("{\"hasUpdate\":false,\"silent\":false,\"error\":\"Offline or GitHub unreachable\"}");
            } finally {
                if (conn != null) conn.disconnect();
            }
        }).start();
    }

    public void cancelDownload() {
        cancelled.set(true);
        final HttpURLConnection c = activeConn;
        if (c != null) {
            new Thread(() -> {
                try { c.disconnect(); } catch (Exception ignored) {}
            }).start();
        }
    }

    public void downloadAndInstall(final String apkUrl) {
        if (!isTrustedGithubUrl(apkUrl)) {
            emitResult("{\"hasUpdate\":false,\"error\":\"Blocked untrusted download host\"}");
            return;
        }
        cancelled.set(false);
        new Thread(() -> {
            HttpURLConnection conn = null;
            HttpURLConnection dlConn = null;
            File partFile = new File(activity.getCacheDir(), "cockpit-update.apk.part");
            File outFile = new File(activity.getCacheDir(), "cockpit-update.apk");
            try {
                String token = getToken();
                URL url = new URL(apkUrl);
                conn = (HttpURLConnection) url.openConnection();
                activeConn = conn;
                conn.setInstanceFollowRedirects(false);
                conn.setRequestProperty("User-Agent", "Car-Cockpit-Updater");
                conn.setRequestProperty("Accept-Encoding", "identity");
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
                    dlConn = (HttpURLConnection) new URL(loc).openConnection();
                    activeConn = dlConn;
                    dlConn.setRequestProperty("User-Agent", "Car-Cockpit-Updater");
                    dlConn.setRequestProperty("Accept-Encoding", "identity");
                    dlConn.setConnectTimeout(10000);
                    dlConn.setReadTimeout(25000);
                } else if (code == 200) {
                    dlConn = conn;
                } else {
                    emitResult("{\"hasUpdate\":true,\"error\":\"Download error HTTP " + code + "\"}");
                    return;
                }

                long total = Math.max(1L, dlConn.getContentLengthLong());
                if (partFile.exists()) partFile.delete();

                long downloaded = 0L;
                int lastPct = -1;
                long lastEmitMs = 0L;
                try (InputStream in = dlConn.getInputStream(); FileOutputStream fos = new FileOutputStream(partFile)) {
                    byte[] buf = new byte[8192];
                    int read;
                    while ((read = in.read(buf)) != -1) {
                        if (cancelled.get()) {
                            fos.close();
                            partFile.delete();
                            emitResult("{\"hasUpdate\":true,\"cancelled\":true,\"error\":\"Download cancelled\"}");
                            return;
                        }
                        fos.write(buf, 0, read);
                        downloaded += read;
                        long now = System.currentTimeMillis();
                        int pct = (int) Math.min(100L, (downloaded * 100L) / total);
                        if (pct != lastPct && (pct - lastPct >= 2 || now - lastEmitMs >= 200 || pct == 100)) {
                            lastPct = pct;
                            lastEmitMs = now;
                            emitProgress(pct, downloaded / (1024.0 * 1024.0), total / (1024.0 * 1024.0));
                        }
                    }
                    fos.flush();
                }

                if (cancelled.get()) {
                    partFile.delete();
                    return;
                }

                if (!isValidApk(partFile)) {
                    partFile.delete();
                    emitResult("{\"hasUpdate\":true,\"error\":\"Downloaded APK was corrupted — retry\"}");
                    return;
                }

                if (outFile.exists()) outFile.delete();
                if (!partFile.renameTo(outFile)) {
                    partFile.delete();
                    emitResult("{\"hasUpdate\":true,\"error\":\"Could not save APK file\"}");
                    return;
                }

                emitProgress(100, downloaded / (1024.0 * 1024.0), total / (1024.0 * 1024.0));
                triggerApkInstall();
            } catch (Exception e) {
                partFile.delete();
                if (!cancelled.get()) {
                    emitResult("{\"hasUpdate\":true,\"error\":\"Download failed — check Wi-Fi\"}");
                }
            } finally {
                activeConn = null;
                if (dlConn != null && dlConn != conn) dlConn.disconnect();
                if (conn != null) conn.disconnect();
            }
        }).start();
    }

    private boolean isValidApk(File f) {
        if (f == null || !f.exists() || f.length() < 4096) return false;
        try (FileInputStream fis = new FileInputStream(f)) {
            byte[] hdr = new byte[4];
            if (fis.read(hdr) != 4) return false;
            return hdr[0] == 0x50 && hdr[1] == 0x4B && hdr[2] == 0x03 && hdr[3] == 0x04;
        } catch (Exception e) {
            return false;
        }
    }

    private void triggerApkInstall() {
        activity.runOnUiThread(() -> {
            if (activity.isFinishing() || activity.isDestroyed()) return;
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
        activity.runOnUiThread(() -> {
            if (!activity.isFinishing() && !activity.isDestroyed() && webView != null) {
                webView.evaluateJavascript("window.onUpdaterResult && window.onUpdaterResult(" + quoted + ");", null);
            }
        });
    }

    private void emitProgress(final int pct, final double dlMb, final double totalMb) {
        final String dl = String.format(Locale.US, "%.2f", dlMb);
        final String tot = String.format(Locale.US, "%.2f", totalMb);
        activity.runOnUiThread(() -> {
            if (!activity.isFinishing() && !activity.isDestroyed() && webView != null) {
                webView.evaluateJavascript("window.onUpdaterProgress && window.onUpdaterProgress(" + pct + ",'" + dl + "','" + tot + "');", null);
            }
        });
    }
}
