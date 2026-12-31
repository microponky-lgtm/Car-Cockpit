package com.nexonev.companion;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.RouteInfo;
import android.os.Build;
import android.os.IBinder;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Dual-Network Foreground Relay Service:
 * - TRANSPORT_CELLULAR -> fetches live Society Charger JSON & Weather/AQI over 5G
 * - TRANSPORT_WIFI (no internet capability required) -> pushes JSON to TBox :8765/sync in <50ms!
 * Auto-stops cleanly when you leave the car so idle battery drain is 0%.
 */
public class CompanionRelayService extends Service {

    public static final String ACTION_START = "com.nexonev.companion.START";
    public static final String ACTION_STOP = "com.nexonev.companion.STOP";
    public static final String ACTION_CAR_DISCONNECTED = "com.nexonev.companion.CAR_DISCONNECTED";
    private static final String CH_ID = "cockpit_companion_ch";
    private static final int NOTIF_ID = 7701;

    private static volatile CompanionRelayService activeInstance;
    public static volatile String liveStatus = "Idle · Waiting for Car Bluetooth";
    public static volatile boolean isRunning = false;

    private ConnectivityManager cm;
    private volatile Network wifiNet;
    private volatile Network cellNet;
    private volatile String discoveredTboxIp = "";
    private volatile JSONObject cachedChargers;
    private volatile JSONObject cachedWeather;
    private volatile long lastCloudFetchMs = 0L;
    private volatile long lastSyncSuccessMs = 0L;
    private volatile boolean carBtDisconnected = false;
    private volatile long disconnectedSinceMs = 0L;

    private PhoneTreelScanner treelScanner;
    private ScheduledExecutorService sched;

    private final ConnectivityManager.NetworkCallback wifiCallback = new ConnectivityManager.NetworkCallback() {
        @Override
        public void onAvailable(Network network) {
            wifiNet = network;
            discoveredTboxIp = "";
            carBtDisconnected = false;
        }

        @Override
        public void onLost(Network network) {
            if (wifiNet == network) {
                wifiNet = null;
                discoveredTboxIp = "";
            }
        }
    };

    private final ConnectivityManager.NetworkCallback cellCallback = new ConnectivityManager.NetworkCallback() {
        @Override
        public void onAvailable(Network network) {
            cellNet = network;
        }

        @Override
        public void onLost(Network network) {
            if (cellNet == network) cellNet = null;
        }
    };

    public static void notifyMediaChanged() {
        CompanionRelayService svc = activeInstance;
        if (svc != null && svc.sched != null && !svc.sched.isShutdown()) {
            svc.sched.execute(svc::pushSyncCycle);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        activeInstance = this;
        isRunning = true;
        cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        treelScanner = new PhoneTreelScanner();
        ensureChannel();
        startForeground(NOTIF_ID, buildNotif("Connecting to Car Cockpit..."));
        registerDualNetworks();
        treelScanner.start();
        sched = Executors.newSingleThreadScheduledExecutor();
        sched.scheduleWithFixedDelay(this::tick, 1, 3, TimeUnit.SECONDS);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null) {
            String act = intent.getAction();
            if (ACTION_STOP.equals(act)) {
                stopSelf();
                return START_NOT_STICKY;
            }
            if (ACTION_CAR_DISCONNECTED.equals(act)) {
                carBtDisconnected = true;
                disconnectedSinceMs = System.currentTimeMillis();
            } else {
                carBtDisconnected = false;
                disconnectedSinceMs = 0L;
            }
        }
        return START_STICKY;
    }

    private void registerDualNetworks() {
        if (cm == null) return;
        try {
            // Wi-Fi WITHOUT requiring NET_CAPABILITY_INTERNET (essential for AutoKit local AP!)
            NetworkRequest wifiReq = new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build();
            cm.requestNetwork(wifiReq, wifiCallback);
        } catch (Exception ignored) {}
        try {
            NetworkRequest cellReq = new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build();
            cm.requestNetwork(cellReq, cellCallback);
        } catch (Exception ignored) {}
    }

    private void tick() {
        try {
            long now = System.currentTimeMillis();
            // Auto-stop 45 seconds after leaving car so idle battery drain is 0%
            if (carBtDisconnected && wifiNet == null && (now - disconnectedSinceMs > 45_000L)) {
                stopSelf();
                return;
            }
            // Refresh cloud Chargers + Weather/AQI over 5G every 60s
            if (now - lastCloudFetchMs > 60_000L) {
                lastCloudFetchMs = now;
                fetchCloudDataOverCellular();
            }
            pushSyncCycle();
        } catch (Exception ignored) {}
    }

    private void fetchCloudDataOverCellular() {
        SharedPreferences sp = getSharedPreferences("companion_prefs", Context.MODE_PRIVATE);
        String chargerUrl = sp.getString("charger_url", "").trim();
        if (chargerUrl.startsWith("https://")) {
            String target = chargerUrl.endsWith("/json") ? chargerUrl : chargerUrl.replaceAll("/+$", "") + "/json";
            String raw = httpGetOverNetwork(cellNet, target, 5000);
            if (raw != null && raw.startsWith("{")) {
                try { cachedChargers = new JSONObject(raw); } catch (Exception ignored) {}
            }
        }
        String homeCoords = sp.getString("home_coords", "").trim();
        String[] pts = homeCoords.split(",");
        if (pts.length == 2) {
            try {
                double lat = Double.parseDouble(pts[0].trim());
                double lng = Double.parseDouble(pts[1].trim());
                String wxUrl = "https://api.open-meteo.com/v1/forecast?latitude=" + lat + "&longitude=" + lng + "&current=temperature_2m";
                String aqiUrl = "https://air-quality-api.open-meteo.com/v1/air-quality?latitude=" + lat + "&longitude=" + lng + "&current=us_aqi";
                String wxRaw = httpGetOverNetwork(cellNet, wxUrl, 5000);
                String aqiRaw = httpGetOverNetwork(cellNet, aqiUrl, 5000);
                if (wxRaw != null && wxRaw.startsWith("{")) {
                    JSONObject w = new JSONObject(wxRaw).optJSONObject("current");
                    JSONObject a = (aqiRaw != null && aqiRaw.startsWith("{")) ? new JSONObject(aqiRaw).optJSONObject("current") : null;
                    if (w != null) {
                        JSONObject out = new JSONObject();
                        out.put("temp", w.optDouble("temperature_2m", 0));
                        if (a != null) out.put("aqi", a.optInt("us_aqi", 0));
                        cachedWeather = out;
                    }
                }
            } catch (Exception ignored) {}
        }
    }

    private void pushSyncCycle() {
        Network wNet = wifiNet;
        if (wNet == null) {
            liveStatus = "Waiting for Car Wi-Fi / AutoKit...";
            return;
        }
        if (discoveredTboxIp.isEmpty()) {
            discoveredTboxIp = discoverTboxGateway(wNet);
        }
        if (discoveredTboxIp.isEmpty()) {
            liveStatus = "Car Wi-Fi connected · Looking for Car Cockpit :8765";
            return;
        }

        try {
            JSONObject payload = new JSONObject();
            JSONObject media = PhoneMediaService.getLatestMediaSnapshot();
            if (media != null) payload.put("media", media);
            JSONObject treel = treelScanner != null ? treelScanner.buildSnapshot() : null;
            if (treel != null) payload.put("treel", treel);
            if (cachedChargers != null) payload.put("chargers", cachedChargers);
            if (cachedWeather != null) payload.put("weather", cachedWeather);

            String resp = httpPostOverNetwork(wNet, "http://" + discoveredTboxIp + ":8765/sync", payload.toString());
            if (resp != null && resp.startsWith("{")) {
                lastSyncSuccessMs = System.currentTimeMillis();
                JSONObject r = new JSONObject(resp);
                String cmd = r.optString("cmd", "");
                if (!cmd.isEmpty()) {
                    PhoneMediaService.executeRemoteCommand(cmd);
                }
                int tCount = treelScanner != null ? treelScanner.getActiveSensorCount() : 0;
                String song = media != null ? media.optString("title", "No audio") : "No audio";
                liveStatus = "Synced · " + discoveredTboxIp + " · " + song + " · " + tCount + " Treel";
                updateNotif("Synced to Car Cockpit (" + tCount + " Treel)");
            } else {
                discoveredTboxIp = "";
            }
        } catch (Exception ignored) {
            discoveredTboxIp = "";
        }
    }

    private String discoverTboxGateway(Network wNet) {
        List<String> candidates = new ArrayList<>();
        try {
            LinkProperties lp = cm.getLinkProperties(wNet);
            if (lp != null) {
                for (RouteInfo ri : lp.getRoutes()) {
                    InetAddress gw = ri.getGateway();
                    if (gw instanceof Inet4Address && !gw.isAnyLocalAddress() && gw.isSiteLocalAddress()) {
                        String ip = gw.getHostAddress();
                        if (ip != null && !candidates.contains(ip)) candidates.add(ip);
                    }
                }
            }
        } catch (Exception ignored) {}
        for (String fallback : new String[]{"192.168.50.1", "192.168.43.1", "192.168.49.1", "192.168.1.1"}) {
            if (!candidates.contains(fallback)) candidates.add(fallback);
        }
        for (String ip : candidates) {
            String ping = httpGetOverNetwork(wNet, "http://" + ip + ":8765/ping", 1200);
            if (ping != null && ping.contains("CarCockpit")) {
                return ip;
            }
        }
        return "";
    }

    private String httpGetOverNetwork(Network net, String urlStr, int timeoutMs) {
        HttpURLConnection conn = null;
        try {
            URL u = new URL(urlStr);
            conn = (HttpURLConnection) (net != null ? net.openConnection(u) : u.openConnection());
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            conn.setRequestMethod("GET");
            if (conn.getResponseCode() == 200) {
                StringBuilder sb = new StringBuilder();
                try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                }
                return sb.toString();
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        return null;
    }

    private String httpPostOverNetwork(Network net, String urlStr, String jsonBody) {
        HttpURLConnection conn = null;
        try {
            URL u = new URL(urlStr);
            conn = (HttpURLConnection) (net != null ? net.openConnection(u) : u.openConnection());
            conn.setConnectTimeout(1500);
            conn.setReadTimeout(1500);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            byte[] bytes = jsonBody.getBytes(StandardCharsets.UTF_8);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("Content-Length", String.valueOf(bytes.length));
            try (OutputStream out = conn.getOutputStream()) {
                out.write(bytes);
                out.flush();
            }
            if (conn.getResponseCode() == 200) {
                StringBuilder sb = new StringBuilder();
                try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                }
                return sb.toString();
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        return null;
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(CH_ID, "Car Cockpit Sync", NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private Notification buildNotif(String text) {
        Intent open = new Intent(this, CompanionActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CH_ID)
                : new Notification.Builder(this);
        return b.setContentTitle("Cockpit Companion")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }

    private void updateNotif(String text) {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(NOTIF_ID, buildNotif(text));
    }

    @Override
    public void onDestroy() {
        isRunning = false;
        activeInstance = null;
        liveStatus = "Idle · Waiting for Car Bluetooth";
        if (treelScanner != null) treelScanner.stop();
        if (sched != null) { try { sched.shutdownNow(); } catch (Exception ignored) {} }
        if (cm != null) {
            try { cm.unregisterNetworkCallback(wifiCallback); } catch (Exception ignored) {}
            try { cm.unregisterNetworkCallback(cellCallback); } catch (Exception ignored) {}
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
