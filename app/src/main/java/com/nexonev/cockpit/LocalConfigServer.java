package com.nexonev.cockpit;

import android.app.Activity;
import android.net.Uri;
import android.webkit.WebView;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public class LocalConfigServer {

    private static final int PORT = 8765;
    private static final int MAX_BODY = 4096;
    private static final int MAX_AUTH_FAILURES = 15;
    private final Activity activity;
    private final WebView webView;
    private ServerSocket serverSocket;
    private ExecutorService pool;
    private ScheduledExecutorService autoStop;
    private volatile boolean running = false;
    private volatile String sessionToken = "";
    private final AtomicInteger authFailures = new AtomicInteger(0);

    public LocalConfigServer(Activity activity, WebView webView) {
        this.activity = activity;
        this.webView = webView;
    }

    public synchronized String startAndGetUrl() {
        String ip = getLocalIpv4();
        if (ip == null) return "";
        if (!running) {
            byte[] rnd = new byte[6];
            new SecureRandom().nextBytes(rnd);
            StringBuilder sb = new StringBuilder(12);
            for (byte b : rnd) sb.append(String.format(Locale.US, "%02x", b & 0xFF));
            sessionToken = sb.toString();
            authFailures.set(0);
            running = true;
            pool = Executors.newCachedThreadPool();
            pool.execute(this::serveLoop);
            scheduleAutoStop();
        }
        return "http://" + ip + ":" + PORT + "/?t=" + sessionToken;
    }

    private void scheduleAutoStop() {
        if (autoStop != null) {
            try { autoStop.shutdownNow(); } catch (Exception ignored) {}
        }
        autoStop = Executors.newSingleThreadScheduledExecutor();
        autoStop.schedule(this::stop, 5, TimeUnit.MINUTES);
    }

    private void serveLoop() {
        try {
            ServerSocket ss = new ServerSocket();
            ss.setReuseAddress(true);
            ss.bind(new InetSocketAddress(PORT));
            serverSocket = ss;
            while (running && !ss.isClosed()) {
                Socket client = ss.accept();
                if (pool != null && !pool.isShutdown()) {
                    pool.execute(() -> handleClient(client));
                } else {
                    try { client.close(); } catch (Exception ignored) {}
                }
            }
        } catch (Exception ignored) {
        } finally {
            running = false;
            try { if (serverSocket != null) serverSocket.close(); } catch (Exception ignored) {}
            serverSocket = null;
        }
    }

    private void handleClient(Socket s) {
        try (Socket sock = s) {
            sock.setSoTimeout(4000);
            InetAddress remote = sock.getInetAddress();
            if (remote == null || (!remote.isSiteLocalAddress() && !remote.isLoopbackAddress())) {
                writeResp(sock.getOutputStream(), "403 Forbidden", "text/plain", "Local Wi-Fi only.");
                return;
            }
            if (authFailures.get() >= MAX_AUTH_FAILURES) {
                writeResp(sock.getOutputStream(), "429 Too Many Requests", "text/plain", "Session locked. Re-open Setup from Phone.");
                return;
            }
            InputStream in = sock.getInputStream();
            ByteArrayOutputStream headerBuf = new ByteArrayOutputStream();
            int prev3 = 0, prev2 = 0, prev1 = 0, b;
            boolean headerDone = false;
            while ((b = in.read()) != -1) {
                headerBuf.write(b);
                if (prev3 == '\r' && prev2 == '\n' && prev1 == '\r' && b == '\n') {
                    headerDone = true;
                    break;
                }
                if (headerBuf.size() >= MAX_BODY) break;
                prev3 = prev2; prev2 = prev1; prev1 = b;
            }
            if (!headerDone) {
                writeResp(sock.getOutputStream(), "431 Request Header Fields Too Large", "text/plain", "Header too large.");
                return;
            }
            String headers = headerBuf.toString("UTF-8");
            String[] lines = headers.split("\r\n");
            if (lines.length == 0) return;
            String reqLine = lines[0];
            String[] parts = reqLine.split(" ");
            String method = parts.length > 0 ? parts[0] : "GET";
            String reqPath = parts.length > 1 ? parts[1] : "/";
            int contentLen = 0;
            for (String line : lines) {
                if (line.toLowerCase(Locale.US).startsWith("content-length:")) {
                    try { contentLen = Integer.parseInt(line.substring(15).trim()); } catch (Exception ignored) {}
                }
            }
            if (contentLen < 0 || contentLen > MAX_BODY) {
                writeResp(sock.getOutputStream(), "413 Payload Too Large", "text/plain", "Payload too large.");
                return;
            }

            String token = null;
            try {
                token = Uri.parse("http://localhost" + reqPath).getQueryParameter("t");
            } catch (Exception ignored) {}
            boolean tokenOk = token != null
                    && !sessionToken.isEmpty()
                    && MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8), sessionToken.getBytes(StandardCharsets.UTF_8));
            if (!tokenOk) {
                authFailures.incrementAndGet();
                writeResp(sock.getOutputStream(), "403 Forbidden", "text/plain", "Invalid setup token. Scan the QR code or use the exact URL shown in Car Cockpit.");
                return;
            }

            if ("POST".equalsIgnoreCase(method)) {
                byte[] bodyBytes = new byte[contentLen];
                int got = 0;
                while (got < contentLen) {
                    int r = in.read(bodyBytes, got, contentLen - got);
                    if (r == -1) break;
                    got += r;
                }
                if (got < contentLen) {
                    writeResp(sock.getOutputStream(), "400 Bad Request", "text/plain", "Incomplete request body.");
                    return;
                }
                String body = new String(bodyBytes, 0, got, StandardCharsets.UTF_8);
                Map<String, String> form = parseForm(body);
                String chargerUrl = sanitizeHttpsUrl(form.get("chargerUrl"));
                String radarUrl = sanitizeHttpsUrl(form.get("radarUrl"));
                String driverName = clamp(form.get("driverName"), 32);
                String homeCoords = clamp(form.get("homeCoords"), 40);
                String workCoords = clamp(form.get("workCoords"), 40);

                JSONObject payload = new JSONObject();
                if (!chargerUrl.isEmpty()) payload.put("chargerUrl", chargerUrl);
                if (!radarUrl.isEmpty()) payload.put("radarUrl", radarUrl);
                if (!driverName.isEmpty()) payload.put("driverName", driverName);
                if (!homeCoords.isEmpty()) payload.put("homeCoords", homeCoords);
                if (!workCoords.isEmpty()) payload.put("workCoords", workCoords);

                final String jsArg = JSONObject.quote(payload.toString());
                activity.runOnUiThread(() -> {
                    if (!activity.isFinishing() && !activity.isDestroyed() && webView != null) {
                        webView.evaluateJavascript("window.onPhoneConfigSaved && window.onPhoneConfigSaved(" + jsArg + ");", null);
                    }
                });

                String okHtml = "<!doctype html><html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'>"
                        + "<title>Saved to Car Cockpit</title><style>body{font-family:system-ui,sans-serif;background:#090b0f;color:#f5f3ee;padding:28px;max-width:460px;margin:auto;text-align:center}"
                        + ".card{background:#12151c;border:1px solid #c89b54;border-radius:16px;padding:24px}h2{color:#c89b54;margin-top:0}p{color:#b4b8c2;font-size:14px}</style></head>"
                        + "<body><div class='card'><h2>Saved to Car Cockpit</h2><p>Your URLs and settings are now active on your car screen. You can close this page.</p></div></body></html>";
                writeResp(sock.getOutputStream(), "200 OK", "text/html; charset=utf-8", okHtml);
            } else {
                String formHtml = "<!doctype html><html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'>"
                        + "<title>Car Cockpit Phone Setup</title><style>"
                        + "body{font-family:system-ui,sans-serif;background:#090b0f;color:#f5f3ee;padding:20px;max-width:480px;margin:auto}"
                        + "h2{margin:0 0 6px;color:#c89b54;font-size:20px}p{margin:0 0 18px;color:#9ea4b0;font-size:13px}"
                        + "label{display:block;font-size:12px;color:#c8cbd4;margin:12px 0 5px;font-weight:600}"
                        + "input{width:100%;box-sizing:border-box;padding:12px;border-radius:10px;border:1px solid #2a2f3a;background:#12151c;color:#fff;font-size:14px}"
                        + "button{margin-top:18px;width:100%;padding:14px;border:0;border-radius:12px;background:#c89b54;color:#0b0c10;font-size:15px;font-weight:700;cursor:pointer}"
                        + "</style></head><body>"
                        + "<h2>Car Cockpit · Phone Setup</h2>"
                        + "<p>Paste your personal URLs &amp; coordinates from your phone. Saved locally on your car head unit only.</p>"
                        + "<form method='POST' action='/?t=" + sessionToken + "'>"
                        + "<label>Driver Name (optional)</label><input name='driverName' placeholder='e.g. Driver'>"
                        + "<label>Home / Society Charger URL (https://)</label><input name='chargerUrl' type='url' placeholder='https://your-charger-feed.example.com/'>"
                        + "<label>EV Fast-Charger Radar URL (https://)</label><input name='radarUrl' type='url' placeholder='https://your-ev-map.example.com/'>"
                        + "<label>Home GPS Coordinates (lat, lng)</label><input name='homeCoords' placeholder='e.g. 12.9716, 77.5946'>"
                        + "<label>Work GPS Coordinates (lat, lng)</label><input name='workCoords' placeholder='e.g. 12.9352, 77.6245'>"
                        + "<button type='submit'>Send to Car Screen</button>"
                        + "</form></body></html>";
                writeResp(sock.getOutputStream(), "200 OK", "text/html; charset=utf-8", formHtml);
            }
        } catch (Exception ignored) {}
    }

    private String sanitizeHttpsUrl(String raw) {
        if (raw == null) return "";
        String t = raw.trim();
        if (t.isEmpty() || t.length() > 300) return "";
        try {
            Uri u = Uri.parse(t);
            if (!"https".equalsIgnoreCase(u.getScheme())) return "";
            String host = u.getHost();
            if (host == null || host.isEmpty()) return "";
            return t;
        } catch (Exception e) {
            return "";
        }
    }

    private String clamp(String s, int max) {
        if (s == null) return "";
        String t = s.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }

    private Map<String, String> parseForm(String body) {
        Map<String, String> map = new HashMap<>();
        for (String pair : body.split("&")) {
            int eq = pair.indexOf('=');
            if (eq <= 0) continue;
            try {
                String k = URLDecoder.decode(pair.substring(0, eq), "UTF-8");
                String v = URLDecoder.decode(pair.substring(eq + 1), "UTF-8");
                map.put(k, v);
            } catch (Exception ignored) {}
        }
        return map;
    }

    private void writeResp(OutputStream out, String status, String ctype, String body) throws Exception {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        String header = "HTTP/1.1 " + status + "\r\nContent-Type: " + ctype
                + "\r\nContent-Length: " + bytes.length
                + "\r\nConnection: close\r\n\r\n";
        out.write(header.getBytes(StandardCharsets.UTF_8));
        out.write(bytes);
        out.flush();
    }

    private String getLocalIpv4() {
        String preferred = null;
        String fallback = null;
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface ni = ifaces.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                String name = ni.getName() != null ? ni.getName().toLowerCase(Locale.US) : "";
                boolean isWifiOrAp = name.startsWith("wlan") || name.startsWith("ap")
                        || name.startsWith("swlan") || name.startsWith("softap") || name.startsWith("rndis");
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (!(addr instanceof Inet4Address) || addr.isLoopbackAddress() || addr.isLinkLocalAddress()) continue;
                    String host = addr.getHostAddress();
                    if (isWifiOrAp && addr.isSiteLocalAddress()) {
                        preferred = host;
                        break;
                    }
                    if (fallback == null && addr.isSiteLocalAddress()) {
                        fallback = host;
                    }
                }
                if (preferred != null) break;
            }
        } catch (Exception ignored) {}
        return preferred != null ? preferred : fallback;
    }

    public synchronized void stop() {
        running = false;
        try { if (serverSocket != null) serverSocket.close(); } catch (Exception ignored) {}
        serverSocket = null;
        if (autoStop != null) {
            try { autoStop.shutdownNow(); } catch (Exception ignored) {}
            autoStop = null;
        }
        if (pool != null) {
            try { pool.shutdownNow(); } catch (Exception ignored) {}
            pool = null;
        }
    }
}
