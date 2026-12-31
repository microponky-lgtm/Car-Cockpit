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
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public class LocalConfigServer {

    private static final int PORT = 8765;
    private static final int MAX_BODY = 4096;
    private final Activity activity;
    private final WebView webView;
    private ServerSocket serverSocket;
    private ExecutorService pool;
    private ScheduledExecutorService autoStop;
    private volatile boolean running = false;
    private volatile String sessionToken = "";

    public LocalConfigServer(Activity activity, WebView webView) {
        this.activity = activity;
        this.webView = webView;
    }

    public synchronized String startAndGetUrl() {
        if (!running) {
            byte[] b = new byte[3];
            new SecureRandom().nextBytes(b);
            sessionToken = String.format("%02x%02x%02x", b[0], b[1], b[2]);
            running = true;
            pool = Executors.newFixedThreadPool(2);
            new Thread(this::serveLoop, "LocalConfigAccept").start();
            autoStop = Executors.newSingleThreadScheduledExecutor();
            autoStop.schedule(this::stop, 5, TimeUnit.MINUTES);
        }
        return "http://" + getLocalIpv4() + ":" + PORT + "/?t=" + sessionToken;
    }

    public synchronized void stop() {
        running = false;
        try { if (serverSocket != null) serverSocket.close(); } catch (Exception ignored) {}
        serverSocket = null;
        if (pool != null) { pool.shutdownNow(); pool = null; }
        if (autoStop != null) { autoStop.shutdownNow(); autoStop = null; }
    }

    private void serveLoop() {
        try {
            serverSocket = new ServerSocket(PORT);
            while (running) {
                Socket client = serverSocket.accept();
                ExecutorService p = pool;
                if (p != null && !p.isShutdown()) {
                    p.submit(() -> handleClient(client));
                } else {
                    try { client.close(); } catch (Exception ignored) {}
                }
            }
        } catch (Exception ignored) {
        } finally {
            try { if (serverSocket != null) serverSocket.close(); } catch (Exception ignored) {}
        }
    }

    private void handleClient(Socket raw) {
        try (Socket s = raw) {
            s.setSoTimeout(5000);
            InetAddress remote = s.getInetAddress();
            if (remote == null || (!remote.isSiteLocalAddress() && !remote.isLoopbackAddress())) {
                sendResp(s.getOutputStream(), "403 Forbidden", "Forbidden");
                return;
            }
            InputStream in = s.getInputStream();
            ByteArrayOutputStream hdrBuf = new ByteArrayOutputStream();
            int prev = 0, curr;
            int crlfCount = 0;
            while ((curr = in.read()) != -1 && hdrBuf.size() < 4096) {
                hdrBuf.write(curr);
                if (prev == '\r' && curr == '\n') {
                    crlfCount++;
                    if (crlfCount == 2) break;
                } else if (curr != '\r') {
                    crlfCount = 0;
                }
                prev = curr;
            }
            String headerText = hdrBuf.toString("UTF-8");
            String[] lines = headerText.split("\r\n");
            if (lines.length == 0) return;

            String[] reqParts = lines[0].split(" ");
            if (reqParts.length < 2) return;
            boolean isPost = "POST".equalsIgnoreCase(reqParts[0]);
            String reqPath = reqParts[1];

            int contentLen = 0;
            for (int i = 1; i < lines.length; i++) {
                if (lines[i].toLowerCase().startsWith("content-length:")) {
                    try { contentLen = Integer.parseInt(lines[i].substring(15).trim()); } catch (Exception ignored) {}
                }
            }

            if (!reqPath.contains("t=" + sessionToken)) {
                sendResp(s.getOutputStream(), "403 Forbidden", "Invalid or expired setup link. Re-open Phone Setup in Car Cockpit.");
                return;
            }

            if (isPost) {
                if (contentLen <= 0 || contentLen > MAX_BODY) {
                    sendResp(s.getOutputStream(), "400 Bad Request", "Invalid payload size");
                    return;
                }
                byte[] bodyBytes = new byte[contentLen];
                int got = 0;
                while (got < contentLen) {
                    int n = in.read(bodyBytes, got, contentLen - got);
                    if (n < 0) break;
                    got += n;
                }
                Map<String, String> form = parseForm(new String(bodyBytes, 0, got, StandardCharsets.UTF_8));
                JSONObject obj = new JSONObject();

                String dn = form.get("driverName");
                if (dn != null && dn.length() <= 40) obj.put("driverName", dn);

                String cu = form.get("chargerUrl");
                if (isValidHttps(cu)) obj.put("chargerUrl", cu);

                String ru = form.get("radarUrl");
                if (isValidHttps(ru)) obj.put("radarUrl", ru);

                String hc = form.get("homeCoords");
                if (isValidCoords(hc)) obj.put("homeCoords", hc);

                String wc = form.get("workCoords");
                if (isValidCoords(wc)) obj.put("workCoords", wc);

                final String quoted = JSONObject.quote(obj.toString());
                activity.runOnUiThread(() -> webView.evaluateJavascript(
                        "window.onPhoneConfigSaved && window.onPhoneConfigSaved(" + quoted + ");", null));

                sendResp(s.getOutputStream(), "200 OK",
                        "<!doctype html><html><meta name=viewport content='width=device-width,initial-scale=1'>"
                        + "<body style='background:#08090c;color:#f4f1ea;font-family:sans-serif;padding:28px;text-align:center'>"
                        + "<h2 style='color:#c89b54'>Saved to Car Cockpit!</h2>"
                        + "<p>Your URLs and locations are now live on your car screen.</p></body></html>");
            } else {
                String formHtml = "<!doctype html><html><head><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'>"
                        + "<title>Car Cockpit · Phone Setup</title>"
                        + "<style>body{background:#08090c;color:#f4f1ea;font-family:-apple-system,sans-serif;padding:20px;max-width:480px;margin:auto}"
                        + "h2{color:#c89b54;margin-bottom:4px}p{color:#9e9a92;font-size:13px;margin-bottom:16px}"
                        + "label{display:block;font-size:12px;color:#a8a49c;margin:12px 0 4px}"
                        + "input{width:100%;padding:12px;border-radius:10px;border:1px solid #2c303a;background:#14171e;color:#fff;font-size:14px;box-sizing:border-box}"
                        + "button{width:100%;margin-top:18px;padding:14px;border-radius:12px;border:none;background:#c89b54;color:#0b0c0f;font-size:15px;font-weight:700}</style></head>"
                        + "<body><h2>Car Cockpit · Phone Setup</h2><p>Paste your HTTPS URLs &amp; locations from your phone (auto-closes after 5 min).</p>"
                        + "<form method=POST action='/?t=" + sessionToken + "'>"
                        + "<label>Driver Name</label><input name=driverName maxlength=40 placeholder='e.g. Himanshu'>"
                        + "<label>Home / Society Charger URL (https://)</label><input name=chargerUrl maxlength=512 placeholder='https://...'>"
                        + "<label>EV Fast-Charger Radar URL (https://)</label><input name=radarUrl maxlength=512 placeholder='https://...'>"
                        + "<label>Home GPS (Lat, Lng)</label><input name=homeCoords maxlength=40 placeholder='e.g. 28.4012, 76.9349'>"
                        + "<label>Work GPS (Lat, Lng)</label><input name=workCoords maxlength=40 placeholder='e.g. 28.4949, 77.0897'>"
                        + "<button type=submit>Send &amp; Save to Car</button></form></body></html>";
                sendResp(s.getOutputStream(), "200 OK", formHtml);
            }
        } catch (Exception ignored) {}
    }

    private boolean isValidHttps(String u) {
        if (u == null || u.isEmpty() || u.length() > 512) return false;
        try {
            Uri uri = Uri.parse(u);
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null && !uri.getHost().isEmpty();
        } catch (Exception e) { return false; }
    }

    private boolean isValidCoords(String c) {
        if (c == null || c.isEmpty()) return false;
        String[] pts = c.split(",");
        if (pts.length != 2) return false;
        try {
            double lat = Double.parseDouble(pts[0].trim());
            double lng = Double.parseDouble(pts[1].trim());
            return lat >= -90 && lat <= 90 && lng >= -180 && lng <= 180;
        } catch (Exception e) { return false; }
    }

    private Map<String, String> parseForm(String body) {
        Map<String, String> map = new HashMap<>();
        for (String pair : body.split("&")) {
            String[] kv = pair.split("=", 2);
            if (kv.length == 2) {
                try {
                    String k = URLDecoder.decode(kv[0], "UTF-8");
                    String v = URLDecoder.decode(kv[1], "UTF-8").trim();
                    if (!v.isEmpty()) map.put(k, v);
                } catch (Exception ignored) {}
            }
        }
        return map;
    }

    private void sendResp(OutputStream out, String status, String html) throws Exception {
        byte[] b = html.getBytes(StandardCharsets.UTF_8);
        String hdr = "HTTP/1.1 " + status + "\r\nContent-Type: text/html; charset=utf-8\r\n"
                + "X-Frame-Options: DENY\r\nX-Content-Type-Options: nosniff\r\nCache-Control: no-store\r\n"
                + "Content-Length: " + b.length + "\r\nConnection: close\r\n\r\n";
        out.write(hdr.getBytes(StandardCharsets.US_ASCII));
        out.write(b);
        out.flush();
    }

    private String getLocalIpv4() {
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces.hasMoreElements()) {
                NetworkInterface ni = ifaces.nextElement();
                if (ni.isLoopback() || !ni.isUp()) continue;
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) return addr.getHostAddress();
                }
            }
        } catch (Exception ignored) {}
        return "192.168.43.1";
    }
}
