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
import java.net.DatagramPacket;
import java.net.DatagramSocket;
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
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

public class LocalConfigServer {

    private static final int PORT = 8765;
    private static final int UDP_DISCOVERY_PORT = 8766;
    private static final int MAX_BODY = 524288; // 512 KB (supports base64 album art + live JSON)
    private static final int MAX_AUTH_FAILURES = 15;
    private final Activity activity;
    private final WebView webView;
    private ServerSocket serverSocket;
    private DatagramSocket udpSocket;
    private ExecutorService pool;
    private volatile boolean running = false;
    private volatile String sessionToken = "";
    private volatile long tokenExpiresAt = 0L;
    private final AtomicInteger authFailures = new AtomicInteger(0);
    private final AtomicReference<String> pendingMediaCmd = new AtomicReference<>("");

    public LocalConfigServer(Activity activity, WebView webView) {
        this.activity = activity;
        this.webView = webView;
    }

    /** Starts the local LAN listener silently so Phone Companion Relay (/sync) works anytime on AutoKit Wi-Fi. */
    public synchronized void ensureListening() {
        if (!running) {
            running = true;
            pool = Executors.newCachedThreadPool();
            pool.execute(this::serveLoop);
            pool.execute(this::udpDiscoveryLoop);
        }
    }

    public synchronized String startAndGetUrl() {
        String ip = getLocalIpv4();
        if (ip == null) return "";
        ensureListening();
        byte[] rnd = new byte[6];
        new SecureRandom().nextBytes(rnd);
        StringBuilder sb = new StringBuilder(12);
        for (byte b : rnd) sb.append(String.format(Locale.US, "%02x", b & 0xFF));
        sessionToken = sb.toString();
        tokenExpiresAt = System.currentTimeMillis() + 5L * 60L * 1000L;
        authFailures.set(0);
        return "http://" + ip + ":" + PORT + "/?t=" + sessionToken;
    }

    public void queueMediaCommand(String cmd) {
        if (cmd != null && !cmd.isEmpty()) {
            pendingMediaCmd.set(cmd);
        }
    }

    private void udpDiscoveryLoop() {
        try {
            DatagramSocket ds = new DatagramSocket(null);
            ds.setReuseAddress(true);
            ds.bind(new InetSocketAddress(UDP_DISCOVERY_PORT));
            udpSocket = ds;
            byte[] buf = new byte[128];
            while (running && !ds.isClosed()) {
                DatagramPacket pkt = new DatagramPacket(buf, buf.length);
                ds.receive(pkt);
                String msg = new String(pkt.getData(), 0, pkt.getLength(), StandardCharsets.UTF_8).trim();
                if ("CARCOCKPIT_PING".equals(msg)) {
                    byte[] resp = "CARCOCKPIT_OK:8765".getBytes(StandardCharsets.UTF_8);
                    DatagramPacket reply = new DatagramPacket(resp, resp.length, pkt.getAddress(), pkt.getPort());
                    ds.send(reply);
                }
            }
        } catch (Exception ignored) {
        } finally {
            try { if (udpSocket != null) udpSocket.close(); } catch (Exception ignored) {}
            udpSocket = null;
        }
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
        try { if (udpSocket != null) udpSocket.close(); } catch (Exception ignored) {}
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
                if (headerBuf.size() >= 8192) break;
                prev3 = prev2; prev2 = prev1; prev1 = b;
            }
            if (!headerDone) {
                writeResp(sock.getOutputStream(), "431 Request Header Fields Too Large", "text/plain", "Header too large.");
                return;
            }
            String headers = headerBuf.toString("UTF-8");
            String[] lines = headers.split("\r\n");
            if (lines.length == 0) return;
            String[] parts = lines[0].split(" ");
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

            // Health ping for Phone Companion auto-discovery
            if ("GET".equalsIgnoreCase(method) && reqPath.startsWith("/ping")) {
                writeResp(sock.getOutputStream(), "200 OK", "application/json; charset=utf-8", "{\"app\":\"CarCockpit\",\"ver\":\"1.0.15\"}");
                return;
            }

            // Phone Companion Relay push endpoint (LAN-only, pushes AA Media + Treel BLE + Chargers + Weather)
            if ("POST".equalsIgnoreCase(method) && reqPath.startsWith("/sync")) {
                byte[] bodyBytes = readExact(in, contentLen);
                if (bodyBytes == null) {
                    writeResp(sock.getOutputStream(), "400 Bad Request", "text/plain", "Incomplete sync body.");
                    return;
                }
                handleCompanionSync(new String(bodyBytes, StandardCharsets.UTF_8));
                String cmd = pendingMediaCmd.getAndSet("");
                JSONObject reply = new JSONObject();
                reply.put("ok", true);
                if (!cmd.isEmpty()) reply.put("cmd", cmd);
                writeResp(sock.getOutputStream(), "200 OK", "application/json; charset=utf-8", reply.toString());
                return;
            }

            // Phone Wi-Fi Setup Form (requires active 5-min 12-char session token)
            if (authFailures.get() >= MAX_AUTH_FAILURES) {
                writeResp(sock.getOutputStream(), "429 Too Many Requests", "text/plain", "Session locked. Re-open Setup from Phone.");
                return;
            }
            String token = null;
            try {
                token = Uri.parse("http://localhost" + reqPath).getQueryParameter("t");
            } catch (Exception ignored) {}
            boolean tokenOk = token != null
                    && !sessionToken.isEmpty()
                    && System.currentTimeMillis() <= tokenExpiresAt
                    && MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8), sessionToken.getBytes(StandardCharsets.UTF_8));
            if (!tokenOk) {
                authFailures.incrementAndGet();
                writeResp(sock.getOutputStream(), "403 Forbidden", "text/plain", "Invalid or expired setup token. Scan the QR code in Car Cockpit Settings.");
                return;
            }

            if ("POST".equalsIgnoreCase(method)) {
                byte[] bodyBytes = readExact(in, contentLen);
                if (bodyBytes == null) {
                    writeResp(sock.getOutputStream(), "400 Bad Request", "text/plain", "Incomplete request body.");
                    return;
                }
                String body = new String(bodyBytes, StandardCharsets.UTF_8);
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

                evalJs("window.onPhoneConfigSaved && window.onPhoneConfigSaved(" + JSONObject.quote(payload.toString()) + ");");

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

    private void handleCompanionSync(String jsonStr) {
        try {
            JSONObject root = new JSONObject(jsonStr);
            if (root.has("media") && !root.isNull("media")) {
                String mediaJson = root.getJSONObject("media").toString();
                evalJs("window.onNativeMediaUpdate && window.onNativeMediaUpdate(" + JSONObject.quote(mediaJson) + ");");
            }
            if (root.has("treel") && !root.isNull("treel")) {
                String treelJson = root.getJSONObject("treel").toString();
                evalJs("window.onTreelUpdate && window.onTreelUpdate(" + JSONObject.quote(treelJson) + ");");
            }
            if (root.has("chargers") && !root.isNull("chargers")) {
                String chgJson = root.getJSONObject("chargers").toString();
                evalJs("window.onRelayChargers && window.onRelayChargers(" + JSONObject.quote(chgJson) + ");");
            }
            if (root.has("config") && !root.isNull("config")) {
                JSONObject rawCfg = root.getJSONObject("config");
                JSONObject cleanCfg = new JSONObject();
                String cu = sanitizeHttpsUrl(rawCfg.optString("chargerUrl", ""));
                String ru = sanitizeHttpsUrl(rawCfg.optString("radarUrl", ""));
                if (!cu.isEmpty()) cleanCfg.put("chargerUrl", cu);
                if (!ru.isEmpty()) cleanCfg.put("radarUrl", ru);
                for (String k : new String[]{"driverName","greetingLine","carName","homeCoords","workCoords","themeMode","glass","accent","headlightsMode","voiceProfile","spokenWishes","ramCleanMode"}) {
                    String v = clamp(rawCfg.optString(k, ""), 64);
                    if (!v.isEmpty()) cleanCfg.put(k, v);
                }
                if (rawCfg.has("tpmsMinPsi")) cleanCfg.put("tpmsMinPsi", rawCfg.optInt("tpmsMinPsi", 32));
                if (rawCfg.has("tpmsMaxPsi")) cleanCfg.put("tpmsMaxPsi", rawCfg.optInt("tpmsMaxPsi", 38));
                String ccar = rawCfg.optString("customCar", "");
                if (ccar.startsWith("data:image/") && ccar.length() < 360000) cleanCfg.put("customCar", ccar);
                evalJs("window.onPhoneConfigSaved && window.onPhoneConfigSaved(" + JSONObject.quote(cleanCfg.toString()) + ");");
            }
            if (root.has("weather") && !root.isNull("weather")) {
                String wxJson = root.getJSONObject("weather").toString();
                evalJs("window.onRelayWeather && window.onRelayWeather(" + JSONObject.quote(wxJson) + ");");
            }
            if (root.has("radar") && !root.isNull("radar")) {
                String radarJson = root.getJSONObject("radar").toString();
                evalJs("window.onRelayRadar && window.onRelayRadar(" + JSONObject.quote(radarJson) + ");");
            }
            if (root.has("phoneEpochMs") && !root.isNull("phoneEpochMs")) {
                long epochMs = root.optLong("phoneEpochMs", 0L);
                if (epochMs > 1700000000000L) {
                    evalJs("window.onRelayClock && window.onRelayClock(" + epochMs + ");");
                }
            }
        } catch (Exception ignored) {}
    }

    private void evalJs(String script) {
        activity.runOnUiThread(() -> {
            if (!activity.isFinishing() && !activity.isDestroyed() && webView != null) {
                webView.evaluateJavascript(script, null);
            }
        });
    }

    private byte[] readExact(InputStream in, int len) throws Exception {
        byte[] buf = new byte[len];
        int got = 0;
        while (got < len) {
            int r = in.read(buf, got, len - got);
            if (r == -1) return null;
            got += r;
        }
        return buf;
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
        if (pool != null) {
            try { pool.shutdownNow(); } catch (Exception ignored) {}
            pool = null;
        }
    }
}
