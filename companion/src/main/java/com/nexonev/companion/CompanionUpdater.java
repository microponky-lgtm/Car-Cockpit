package com.nexonev.companion;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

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
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * CleanYourTV-grade in-app OTA updater for Cockpit Companion:
 * - Semantic numeric version compare (handles v1.0.10 vs v1.0.11 accurately)
 * - Fetches release notes + APK size for rich Update Available popup
 * - Live streaming download progress (%, MB, indeterminate fallback, cancelable)
 * - Verifies APK ZIP magic bytes before handing to Android installer via CompanionFileProvider
 */
public class CompanionUpdater {

    public interface CheckCallback {
        void onResult(boolean hasUpdate, String latestTag, String releaseNotes, double sizeMb, String apkUrl, String statusMsg, boolean silent);
    }

    public interface ProgressCallback {
        void onProgress(int pct, double dlMb, double totalMb, boolean indeterminate, String stage);
        void onComplete(boolean success, String message);
    }

    private static final String DEFAULT_REPO = "microponky-lgtm/Car-Cockpit";
    private static final String PREF_UPD = "companion_ota_prefs";
    private static final String KEY_DISMISSED = "dismissed_update_tag";

    private final Activity activity;
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private volatile HttpURLConnection activeConn;

    public CompanionUpdater(Activity activity) {
        this.activity = activity;
    }

    public String getCurrentVersion() {
        try {
            return "v" + activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "v1.0.11";
        }
    }

    public void markTagDismissed(String tag) {
        if (tag == null || tag.isEmpty()) return;
        SharedPreferences sp = activity.getSharedPreferences(PREF_UPD, Context.MODE_PRIVATE);
        sp.edit().putString(KEY_DISMISSED, tag).apply();
    }

    public boolean isTagDismissed(String tag) {
        if (tag == null || tag.isEmpty()) return false;
        SharedPreferences sp = activity.getSharedPreferences(PREF_UPD, Context.MODE_PRIVATE);
        return tag.equalsIgnoreCase(sp.getString(KEY_DISMISSED, ""));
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

    public void checkLatest(boolean silent, CheckCallback cb) {
        final String cur = getCurrentVersion();
        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL("https://api.github.com/repos/" + DEFAULT_REPO + "/releases/latest").openConnection();
                conn.setConnectTimeout(7000);
                conn.setReadTimeout(7000);
                conn.setRequestProperty("Accept", "application/vnd.github+json");
                conn.setRequestProperty("User-Agent", "CockpitCompanion/" + cur);
                int code = conn.getResponseCode();
                if (code != 200) {
                    postCheck(cb, false, cur, "", 0.0, "", "Could not reach GitHub (HTTP " + code + ")", silent);
                    return;
                }
                StringBuilder sb = new StringBuilder();
                try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                }
                JSONObject rel = new JSONObject(sb.toString());
                String tag = rel.optString("tag_name", cur);
                String rawBody = rel.isNull("body") ? "" : rel.optString("body", "");
                String notes = cleanNotes(rawBody);
                JSONArray assets = rel.optJSONArray("assets");
                String apkUrl = "";
                long apkBytes = 0L;
                if (assets != null) {
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject a = assets.getJSONObject(i);
                        String name = a.optString("name", "");
                        if (name.startsWith("Cockpit-Companion") && name.endsWith(".apk")) {
                            apkUrl = a.optString("browser_download_url", "");
                            apkBytes = a.optLong("size", 0L);
                            break;
                        }
                    }
                }
                boolean hasUpd = isNewerVersion(tag, cur) && isTrustedGithubUrl(apkUrl);
                double sizeMb = apkBytes > 0 ? (apkBytes / (1024.0 * 1024.0)) : 0.0;
                String msg = hasUpd ? ("Update available: " + tag) : ("Up to date (" + cur + ")");
                postCheck(cb, hasUpd, tag, notes, sizeMb, apkUrl, msg, silent);
            } catch (Exception e) {
                postCheck(cb, false, cur, "", 0.0, "", "Update check failed — check internet", silent);
            } finally {
                if (conn != null) conn.disconnect();
            }
        }).start();
    }

    private String cleanNotes(String raw) {
        if (raw == null || raw.trim().isEmpty() || "null".equalsIgnoreCase(raw.trim())) {
            return "• UI/UX polish, reliability upgrades, and latest Car Cockpit sync improvements.";
        }
        String cleaned = raw.replace("\r\n", "\n")
                .replaceAll("(?m)^#{1,4}\\s*", "")
                .replace("**", "")
                .replace("`", "")
                .trim();
        return cleaned.length() > 700 ? cleaned.substring(0, 697) + "..." : cleaned;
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

    public void downloadAndInstall(String apkUrl, String tag, ProgressCallback cb) {
        if (!isTrustedGithubUrl(apkUrl)) {
            postComplete(cb, false, "Blocked untrusted download host");
            return;
        }
        cancelled.set(false);
        new Thread(() -> {
            HttpURLConnection conn = null;
            File partFile = new File(activity.getCacheDir(), "cockpit_companion_update.apk.part");
            File apkFile = new File(activity.getCacheDir(), "cockpit_companion_update.apk");
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activity.getPackageManager().canRequestPackageInstalls()) {
                    postComplete(cb, false, "Allow 'Install unknown apps' for Cockpit Companion, then tap Download again.");
                    activity.runOnUiThread(() -> {
                        if (!activity.isFinishing() && !activity.isDestroyed()) {
                            try {
                                Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                        Uri.parse("package:" + activity.getPackageName()));
                                activity.startActivity(i);
                            } catch (Exception ignored) {}
                        }
                    });
                    return;
                }

                postProgress(cb, 0, 0.0, 0.0, true, "Connecting to GitHub Releases...");
                conn = (HttpURLConnection) new URL(apkUrl).openConnection();
                activeConn = conn;
                conn.setInstanceFollowRedirects(true);
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(25000);
                conn.setRequestProperty("Accept-Encoding", "identity");
                conn.setRequestProperty("User-Agent", "CockpitCompanion/" + getCurrentVersion());

                int code = conn.getResponseCode();
                if (code != 200) {
                    postComplete(cb, false, "Download failed (HTTP " + code + ")");
                    return;
                }

                long totalBytes = conn.getContentLengthLong();
                boolean indeterminate = totalBytes <= 0;
                double totalMb = indeterminate ? 0.0 : (totalBytes / (1024.0 * 1024.0));

                if (partFile.exists()) partFile.delete();
                long downloaded = 0L;
                int lastPct = -1;
                long lastEmitMs = 0L;

                try (InputStream in = conn.getInputStream(); FileOutputStream out = new FileOutputStream(partFile)) {
                    byte[] buf = new byte[8192];
                    int r;
                    while ((r = in.read(buf)) != -1) {
                        if (cancelled.get()) {
                            out.close();
                            partFile.delete();
                            postComplete(cb, false, "Download cancelled");
                            return;
                        }
                        out.write(buf, 0, r);
                        downloaded += r;
                        long now = System.currentTimeMillis();
                        int pct = indeterminate ? 0 : (int) Math.min(100L, (downloaded * 100L) / totalBytes);
                        if (pct != lastPct && (pct - lastPct >= 2 || now - lastEmitMs >= 180 || pct == 100)) {
                            lastPct = pct;
                            lastEmitMs = now;
                            postProgress(cb, pct, downloaded / (1024.0 * 1024.0), totalMb, indeterminate,
                                    "Downloading Cockpit-Companion-" + tag + ".apk...");
                        }
                    }
                    out.flush();
                }

                if (cancelled.get()) {
                    partFile.delete();
                    postComplete(cb, false, "Download cancelled");
                    return;
                }

                // Verify APK ZIP magic header (PK\x03\x04)
                if (!isValidApkFile(partFile)) {
                    partFile.delete();
                    postComplete(cb, false, "Downloaded file was corrupted — please retry");
                    return;
                }

                if (apkFile.exists()) apkFile.delete();
                if (!partFile.renameTo(apkFile)) {
                    partFile.delete();
                    postComplete(cb, false, "Could not finalize APK file");
                    return;
                }

                double finalMb = apkFile.length() / (1024.0 * 1024.0);
                postProgress(cb, 100, finalMb, finalMb, false, "Opening Android Installer...");
                postComplete(cb, true, "Installer launched");

                activity.runOnUiThread(() -> {
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                    try {
                        Uri contentUri = CompanionFileProvider.uriForApk(apkFile);
                        Intent install = new Intent(Intent.ACTION_VIEW);
                        install.setDataAndType(contentUri, "application/vnd.android.package-archive");
                        install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                        activity.startActivity(install);
                    } catch (Exception ignored) {}
                });
            } catch (Exception e) {
                partFile.delete();
                if (!cancelled.get()) {
                    postComplete(cb, false, "Download interrupted — check internet & retry");
                }
            } finally {
                activeConn = null;
                if (conn != null) conn.disconnect();
            }
        }).start();
    }

    private boolean isValidApkFile(File f) {
        if (f == null || !f.exists() || f.length() < 4096) return false;
        try (FileInputStream fis = new FileInputStream(f)) {
            byte[] hdr = new byte[4];
            if (fis.read(hdr) != 4) return false;
            return hdr[0] == 0x50 && hdr[1] == 0x4B && hdr[2] == 0x03 && hdr[3] == 0x04;
        } catch (Exception e) {
            return false;
        }
    }

    private void postCheck(CheckCallback cb, boolean hasUpd, String tag, String notes, double sizeMb, String url, String msg, boolean silent) {
        activity.runOnUiThread(() -> {
            if (!activity.isFinishing() && !activity.isDestroyed() && cb != null) {
                cb.onResult(hasUpd, tag, notes, sizeMb, url, msg, silent);
            }
        });
    }

    private void postProgress(ProgressCallback cb, int pct, double dlMb, double totalMb, boolean indeterminate, String stage) {
        activity.runOnUiThread(() -> {
            if (!activity.isFinishing() && !activity.isDestroyed() && cb != null) {
                cb.onProgress(pct, dlMb, totalMb, indeterminate, stage);
            }
        });
    }

    private void postComplete(ProgressCallback cb, boolean success, String msg) {
        activity.runOnUiThread(() -> {
            if (!activity.isFinishing() && !activity.isDestroyed() && cb != null) {
                cb.onComplete(success, msg);
            }
        });
    }
}
