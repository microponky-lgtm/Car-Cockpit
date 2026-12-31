package com.nexonev.companion;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.location.Location;
import android.location.LocationManager;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.RouteInfo;
import android.net.Uri;
import android.os.Build;
import android.os.IBinder;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.FileReader;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.util.Enumeration;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public class CompanionRelayService extends Service {

    public static final String ACTION_START = "com.nexonev.companion.START";
    public static final String ACTION_STOP = "com.nexonev.companion.STOP";
    public static final String ACTION_CAR_DISCONNECTED = "com.nexonev.companion.CAR_DISCONNECTED";
    private static final String CH_ID = "cockpit_companion_ch";
    private static final int NOTIF_ID = 7701;
    private static final String OVERPASS_URL = "https://overpass-api.de/api/interpreter";
    private static final long RADAR_REFRESH_MS = 180_000L;
    private static final int MAX_RADAR_STATIONS = 15;

    private static volatile CompanionRelayService activeInstance;
    public static volatile String liveStatus = "Idle · Waiting for Car Bluetooth";
    public static volatile String liveTboxPill = "Standby";
    public static volatile String liveNetDiag = "No scan yet";
    public static volatile String liveSongPill = "No audio";
    public static volatile String liveTreelPill = "0/5 tyres";
    public static volatile String liveCloudPill = "Standby";
    public static volatile String liveRadarPill = "0 nearby";
    public static volatile JSONObject liveTreelSnapshot = null;
    public static volatile boolean isRunning = false;

    private ConnectivityManager cm;
    private volatile Network wifiNet;
    private volatile Network cellNet;
    private volatile String discoveredTboxIp = "";
    private volatile JSONObject cachedChargers;
    private volatile JSONObject cachedWeather;
    private volatile JSONArray cachedRadarStations;
    private volatile String cachedRadarSource = "none";
    private volatile long cachedRadarUpdatedAt = 0L;
    private volatile long lastCloudFetchMs = 0L;
    private volatile long lastRadarFetchMs = 0L;
    private volatile long radarBackoffUntilMs = 0L;
    private volatile long lastPushedConfigVer = -1L;
    private volatile boolean carBtDisconnected = false;
    private volatile long disconnectedSinceMs = 0L;

    private PhoneTreelScanner treelScanner;
    private ScheduledExecutorService sched;

    private final ConnectivityManager.NetworkCallback wifiCallback = new ConnectivityManager.NetworkCallback() {
        @Override
        public void onAvailable(Network network) {
            wifiNet = network;
            discoveredTboxIp = "";
            lastPushedConfigVer = -1L;
            carBtDisconnected = false;
        }

        @Override
        public void onLost(Network network) {
            if (wifiNet == network) {
                wifiNet = null;
                discoveredTboxIp = "";
                liveTboxPill = "Standby";
            }
        }
    };

    private final ConnectivityManager.NetworkCallback cellCallback = new ConnectivityManager.NetworkCallback() {
        @Override
        public void onAvailable(Network network) { cellNet = network; }
        @Override
        public void onLost(Network network) { if (cellNet == network) cellNet = null; }
    };

    public static void notifyMediaChanged() {
        CompanionRelayService svc = activeInstance;
        if (svc != null && svc.sched != null && !svc.sched.isShutdown()) {
            svc.sched.execute(svc::pushSyncCycle);
        }
    }

    public static void assignTreelSlot(String mac, String targetSlot) {
        CompanionRelayService svc = activeInstance;
        if (svc != null && svc.treelScanner != null) {
            svc.treelScanner.assignSlot(mac, targetSlot);
            liveTreelSnapshot = svc.treelScanner.buildSnapshot();
            if (svc.sched != null && !svc.sched.isShutdown()) {
                svc.sched.execute(svc::pushSyncCycle);
            }
        }
    }

    public static void notifyConfigChanged() {
        CompanionRelayService svc = activeInstance;
        if (svc != null && svc.sched != null && !svc.sched.isShutdown()) {
            svc.lastPushedConfigVer = -1L;
            svc.lastCloudFetchMs = 0L;
            svc.lastRadarFetchMs = 0L;
            svc.sched.execute(svc::tick);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        activeInstance = this;
        isRunning = true;
        cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        treelScanner = new PhoneTreelScanner(this);
        ensureChannel();
        startForegroundSafe(buildNotif("Connecting to Car Cockpit..."));
        registerDualNetworks();
        treelScanner.start();
        sched = Executors.newSingleThreadScheduledExecutor();
        sched.scheduleWithFixedDelay(this::tick, 1, 3, TimeUnit.SECONDS);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null) {
            String act = intent.getAction();
            if (ACTION_STOP.equals(act)) { stopSelf(); return START_NOT_STICKY; }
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
            NetworkRequest wifiReq = new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build();
            cm.registerNetworkCallback(wifiReq, wifiCallback);
        } catch (Exception ignored) {}
        try {
            NetworkRequest cellReq = new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build();
            cm.requestNetwork(cellReq, cellCallback);
        } catch (Exception ignored) {}
    }

    /** Finds ALL active Wi-Fi networks (including Android 14/15 restricted/P2P AutoKit 5 GHz links). */
    private List<Network> getAllWifiNetworks() {
        List<Network> out = new ArrayList<>();
        if (wifiNet != null) out.add(wifiNet);
        if (cm != null) {
            try {
                for (Network n : cm.getAllNetworks()) {
                    if (n == null || out.contains(n)) continue;
                    NetworkCapabilities caps = cm.getNetworkCapabilities(n);
                    if (caps != null && (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                            || caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI_AWARE))) {
                        out.add(n);
                    }
                }
            } catch (Exception ignored) {}
        }
        return out;
    }

    private void tick() {
        try {
            long now = System.currentTimeMillis();
            if (carBtDisconnected && discoveredTboxIp.isEmpty() && (now - disconnectedSinceMs > 45_000L)) {
                stopSelf();
                return;
            }
            if (now - lastCloudFetchMs > 60_000L) {
                lastCloudFetchMs = now;
                fetchCloudDataOverCellular();
            }
            if (now >= radarBackoffUntilMs && (now - lastRadarFetchMs > RADAR_REFRESH_MS || cachedRadarStations == null)) {
                lastRadarFetchMs = now;
                fetchRadarOverCellular();
            }
            pushSyncCycle();
        } catch (Exception ignored) {}
    }

    @SuppressLint("MissingPermission")
    private double[] resolveBestCoords(SharedPreferences sp) {
        try {
            if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
                if (lm != null) {
                    Location loc = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER);
                    if (loc == null) loc = lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER);
                    if (loc != null && Math.abs(loc.getLatitude()) > 0.01) {
                        return new double[]{loc.getLatitude(), loc.getLongitude()};
                    }
                }
            }
        } catch (Exception ignored) {}
        String homeCoords = sp.getString("home_coords", "").trim();
        String[] pts = homeCoords.split(",");
        if (pts.length == 2) {
            try {
                return new double[]{Double.parseDouble(pts[0].trim()), Double.parseDouble(pts[1].trim())};
            } catch (Exception ignored) {}
        }
        return null;
    }

    private void fetchCloudDataOverCellular() {
        SharedPreferences sp = getSharedPreferences("companion_prefs", Context.MODE_PRIVATE);
        boolean gotAny = false;
        String chargerUrl = sp.getString("charger_url", "").trim();
        if (chargerUrl.startsWith("https://")) {
            String target = chargerUrl.endsWith("/json") ? chargerUrl : chargerUrl.replaceAll("/+$", "") + "/json";
            String raw = httpGetOverNetwork(cellNet, target, 5000);
            if (raw != null && raw.startsWith("{")) {
                try { cachedChargers = new JSONObject(raw); gotAny = true; } catch (Exception ignored) {}
            }
        }
        double[] coords = resolveBestCoords(sp);
        if (coords != null) {
            try {
                String wxUrl = "https://api.open-meteo.com/v1/forecast?latitude=" + coords[0] + "&longitude=" + coords[1] + "&current=temperature_2m";
                String aqiUrl = "https://air-quality-api.open-meteo.com/v1/air-quality?latitude=" + coords[0] + "&longitude=" + coords[1] + "&current=us_aqi";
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
                        gotAny = true;
                    }
                }
            } catch (Exception ignored) {}
        }
        if (gotAny) liveCloudPill = "Synced live";
    }

    /** Lightweight EV Fast-Charger Radar relay: Source A (Custom Radar JSON) -> Source B (OSM Overpass public fallback). */
    private void fetchRadarOverCellular() {
        SharedPreferences sp = getSharedPreferences("companion_prefs", Context.MODE_PRIVATE);
        double[] coords = resolveBestCoords(sp);
        if (coords == null) return;
        double lat = coords[0], lng = coords[1];

        JSONArray parsed = null;
        String source = "none";

        // Source A: User-configured custom EV Radar URL (<origin>/api/chargers?lat=...&lng=...)
        String customUrl = normalizeRadarApiUrl(sp.getString("radar_url", ""), lat, lng);
        if (customUrl != null) {
            String raw = httpGetOverNetwork(cellNet, customUrl, 6000);
            if (raw != null && (raw.startsWith("[") || raw.startsWith("{"))) {
                parsed = parseCustomRadarJson(raw, lat, lng);
                if (parsed != null && parsed.length() > 0) source = "custom";
            }
        }

        // Source B: Public BEE India EV Directory (car-compatible stations with kW ratings)
        if (parsed == null || parsed.length() == 0) {
            String beeUrl = String.format(Locale.US, "https://ev-charging-stations-api.vercel.app/v1/stations/near?lat=%.5f&lng=%.5f&radius=15", lat, lng);
            String beeRaw = httpGetOverNetwork(cellNet, beeUrl, 6000);
            if (beeRaw != null && (beeRaw.startsWith("{") || beeRaw.startsWith("["))) {
                parsed = parseCustomRadarJson(beeRaw, lat, lng);
                if (parsed != null && parsed.length() > 0) source = "bee";
            }
        }

        // Source C: Public zero-config OpenStreetMap Overpass fallback
        if (parsed == null || parsed.length() == 0) {
            parsed = fetchOverpassRadar(lat, lng);
            if (parsed != null && parsed.length() > 0) source = "overpass";
        }

        if (parsed != null && parsed.length() > 0) {
            cachedRadarStations = parsed;
            cachedRadarSource = source;
            cachedRadarUpdatedAt = System.currentTimeMillis();
            liveRadarPill = parsed.length() + " nearby";
        }
    }

    private String normalizeRadarApiUrl(String rawUrl, double lat, double lng) {
        if (rawUrl == null) return null;
        String s = rawUrl.trim();
        if (!s.startsWith("https://")) return null;
        try {
            Uri u = Uri.parse(s);
            String host = u.getHost();
            if (host == null || host.isEmpty()) return null;
            String path = u.getPath() != null ? u.getPath() : "";
            String qs = String.format(Locale.US, "lat=%.5f&lng=%.5f", lat, lng);
            if (path.endsWith(".json") || path.contains("/api/")) {
                return s.contains("lat=") ? s : (s + (s.contains("?") ? "&" : "?") + qs);
            }
            return "https://" + host + "/api/chargers?" + qs;
        } catch (Exception e) {
            return null;
        }
    }

    private JSONArray parseCustomRadarJson(String raw, double refLat, double refLng) {
        try {
            JSONArray arr;
            if (raw.trim().startsWith("[")) {
                arr = new JSONArray(raw);
            } else {
                JSONObject obj = new JSONObject(raw);
                arr = obj.optJSONArray("stations");
                if (arr == null) arr = obj.optJSONArray("chargers");
                if (arr == null) arr = obj.optJSONArray("data");
                if (arr == null) arr = obj.optJSONArray("results");
            }
            if (arr == null) return null;
            List<JSONObject> list = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                double sLat = o.optDouble("lat", o.optDouble("latitude", Double.NaN));
                double sLng = o.optDouble("lng", o.optDouble("lon", o.optDouble("longitude", Double.NaN)));
                if (Double.isNaN(sLat) || Double.isNaN(sLng)) continue;
                JSONObject st = new JSONObject();
                st.put("id", o.optString("id", String.format(Locale.US, "%.4f_%.4f", sLat, sLng)));
                String name = o.optString("name", o.optString("title", "EV Station"));
                st.put("name", name.length() > 56 ? name.substring(0, 56) : name);
                st.put("brand", o.optString("brand", o.optString("network", o.optString("operator", ""))));
                st.put("lat", sLat);
                st.put("lng", sLng);
                JSONArray vc = o.optJSONArray("vehicle_classes");
                if (vc != null && vc.length() > 0) {
                    boolean carOk = false;
                    for (int vi = 0; vi < vc.length(); vi++) if ("car".equalsIgnoreCase(vc.optString(vi, ""))) carOk = true;
                    if (!carOk) continue;
                }
                if (name.equals("EV Station")) {
                    String brandStr = st.optString("brand", "");
                    String addrStr = o.optString("address", "").split(",")[0].trim();
                    if (!brandStr.isEmpty() && !addrStr.isEmpty()) st.put("name", brandStr + " · " + addrStr);
                    else if (!brandStr.isEmpty()) st.put("name", brandStr + " EV Hub");
                }
                double kw = o.optDouble("kw", o.optDouble("maxKw", o.optDouble("max_kw", o.optDouble("max_power_kw", o.optDouble("power_kw", 0)))));
                if (kw > 0) st.put("kw", Math.round(kw));
                if (o.has("free") || o.has("available") || o.has("availableGuns") || o.has("free_guns")) {
                    st.put("free", o.optInt("free", o.optInt("available", o.optInt("availableGuns", o.optInt("free_guns", 0)))));
                }
                if (o.has("total") || o.has("capacity") || o.has("totalGuns") || o.has("total_connectors") || o.has("total_chargers")) {
                    st.put("total", o.optInt("total", o.optInt("capacity", o.optInt("totalGuns", o.optInt("total_connectors", o.optInt("total_chargers", 0))))));
                }
                if (o.has("price") || o.has("tariff")) {
                    double pr = o.optDouble("price", o.optDouble("tariff", -1));
                    if (pr >= 0) st.put("price", pr);
                }
                String typeStr = o.optString("type", o.optString("charger_type", "")).toLowerCase(Locale.US);
                boolean isDc = o.optBoolean("dc", typeStr.contains("dc") || typeStr.contains("ccs") || st.optInt("kw", 0) >= 25);
                st.put("dc", isDc);
                double dist = Math.round(haversineKm(refLat, refLng, sLat, sLng) * 10.0) / 10.0;
                st.put("distKm", dist);
                list.add(st);
            }
            Collections.sort(list, (a, b) -> Double.compare(a.optDouble("distKm", 999), b.optDouble("distKm", 999)));
            JSONArray out = new JSONArray();
            for (int i = 0; i < Math.min(MAX_RADAR_STATIONS, list.size()); i++) out.put(list.get(i));
            return out;
        } catch (Exception e) {
            return null;
        }
    }

    private JSONArray fetchOverpassRadar(double lat, double lng) {
        HttpURLConnection conn = null;
        try {
            String query = String.format(Locale.US,
                    "[out:json][timeout:8];node[\"amenity\"=\"charging_station\"](around:15000,%.5f,%.5f);out body 25;",
                    lat, lng);
            String body = "data=" + URLEncoder.encode(query, "UTF-8");
            URL u = new URL(OVERPASS_URL);
            conn = (HttpURLConnection) (cellNet != null ? cellNet.openConnection(u) : u.openConnection());
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(10000);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
            conn.setRequestProperty("User-Agent", "CockpitCompanion/1.0.11 (Android)");
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(bytes);
                os.flush();
            }
            int code = conn.getResponseCode();
            if (code == 406 || code == 429 || code == 504) {
                radarBackoffUntilMs = System.currentTimeMillis() + 60_000L;
                return null;
            }
            if (code != 200) return null;
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
            }
            JSONObject root = new JSONObject(sb.toString());
            JSONArray els = root.optJSONArray("elements");
            if (els == null) return null;
            List<JSONObject> list = new ArrayList<>();
            for (int i = 0; i < els.length(); i++) {
                JSONObject el = els.optJSONObject(i);
                if (el == null) continue;
                double sLat = el.optDouble("lat", Double.NaN);
                double sLng = el.optDouble("lon", Double.NaN);
                if (Double.isNaN(sLat) || Double.isNaN(sLng)) continue;
                JSONObject tags = el.optJSONObject("tags");
                String brand = tags != null ? tags.optString("brand", tags.optString("operator", tags.optString("network", ""))) : "";
                String name = tags != null ? tags.optString("name", "") : "";
                if (name.isEmpty()) name = !brand.isEmpty() ? (brand + " EV Charger") : "EV Charging Station";
                JSONObject st = new JSONObject();
                st.put("id", "osm_" + el.optLong("id", i));
                st.put("name", name.length() > 56 ? name.substring(0, 56) : name);
                st.put("brand", brand.length() > 28 ? brand.substring(0, 28) : brand);
                st.put("lat", sLat);
                st.put("lng", sLng);
                boolean isDc = tags != null && (tags.has("socket:type2_combo") || tags.has("socket:chademo") || tags.has("socket:ccs"));
                if (tags != null) {
                    String outStr = tags.optString("charging_station:output", tags.optString("socket:type2_combo:output", ""));
                    String digits = outStr.replaceAll("[^0-9.]", "");
                    if (!digits.isEmpty()) {
                        try {
                            int kw = (int) Math.round(Double.parseDouble(digits));
                            if (kw > 0) {
                                st.put("kw", kw);
                                if (kw >= 25) isDc = true;
                            }
                        } catch (Exception ignored) {}
                    }
                    String cap = tags.optString("capacity", "");
                    if (cap.matches("\\d+")) st.put("total", Integer.parseInt(cap));
                }
                st.put("dc", isDc);
                double dist = Math.round(haversineKm(lat, lng, sLat, sLng) * 10.0) / 10.0;
                st.put("distKm", dist);
                list.add(st);
            }
            Collections.sort(list, (a, b) -> Double.compare(a.optDouble("distKm", 999), b.optDouble("distKm", 999)));
            JSONArray out = new JSONArray();
            for (int i = 0; i < Math.min(MAX_RADAR_STATIONS, list.size()); i++) out.put(list.get(i));
            return out;
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private double haversineKm(double lat1, double lng1, double lat2, double lng2) {
        double r = 6371.0;
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return r * 2.0 * Math.atan2(Math.sqrt(a), Math.sqrt(1.0 - a));
    }

    private JSONObject buildRemoteConfigIfNeeded() {
        SharedPreferences sp = getSharedPreferences("companion_prefs", Context.MODE_PRIVATE);
        long ver = sp.getLong("config_ver", 0L);
        if (ver == 0L || ver == lastPushedConfigVer) return null;
        try {
            JSONObject cfg = new JSONObject();
            putNonEmpty(cfg, "driverName", sp.getString("driver_name", ""));
            putNonEmpty(cfg, "greetingLine", sp.getString("greeting_line", ""));
            putNonEmpty(cfg, "carName", sp.getString("car_name", ""));
            putNonEmpty(cfg, "chargerUrl", sp.getString("charger_url", ""));
            putNonEmpty(cfg, "radarUrl", sp.getString("radar_url", ""));
            putNonEmpty(cfg, "homeCoords", sp.getString("home_coords", ""));
            putNonEmpty(cfg, "workCoords", sp.getString("work_coords", ""));
            putNonEmpty(cfg, "themeMode", sp.getString("theme_mode", ""));
            putNonEmpty(cfg, "glass", sp.getString("glass_mode", ""));
            putNonEmpty(cfg, "accent", sp.getString("accent_mode", ""));
            putNonEmpty(cfg, "headlightsMode", sp.getString("headlights_mode", ""));
            putNonEmpty(cfg, "voiceProfile", sp.getString("voice_mode", ""));
            putNonEmpty(cfg, "spokenWishes", sp.getString("spoken_wishes", ""));
            putNonEmpty(cfg, "ramCleanMode", sp.getString("ram_mode", ""));
            cfg.put("tpmsMinPsi", sp.getInt("tpms_min", 32));
            cfg.put("tpmsMaxPsi", sp.getInt("tpms_max", 38));
            putNonEmpty(cfg, "customCar", sp.getString("custom_car_b64", ""));
            return cfg;
        } catch (Exception ignored) {
            return null;
        }
    }

    private void putNonEmpty(JSONObject obj, String k, String v) throws Exception {
        if (v != null && !v.trim().isEmpty()) obj.put(k, v.trim());
    }

    private void pushSyncCycle() {
        JSONObject treel = treelScanner != null ? treelScanner.buildSnapshot() : null;
        liveTreelSnapshot = treel;
        int tCount = treelScanner != null ? treelScanner.getActiveSensorCount() : 0;
        liveTreelPill = tCount + "/5 tyres";

        Network wNet = wifiNet;
        if (discoveredTboxIp.isEmpty()) discoveredTboxIp = discoverTboxUniversal(wNet);
        if (discoveredTboxIp.isEmpty()) {
            liveStatus = "Searching for Car Cockpit (Hotspot / AutoKit Wi-Fi)...";
            liveTboxPill = "Searching...";
            return;
        }

        try {
            JSONObject payload = new JSONObject();
            payload.put("phoneEpochMs", System.currentTimeMillis());
            JSONObject media = PhoneMediaService.getLatestMediaSnapshot();
            if (media != null) {
                payload.put("media", media);
                liveSongPill = media.optString("title", "Playing");
            }
            if (treel != null) payload.put("treel", treel);
            if (cachedChargers != null) payload.put("chargers", cachedChargers);
            if (cachedWeather != null) payload.put("weather", cachedWeather);
            if (cachedRadarStations != null && cachedRadarStations.length() > 0) {
                JSONObject radarWrap = new JSONObject();
                radarWrap.put("source", cachedRadarSource);
                radarWrap.put("updatedAt", cachedRadarUpdatedAt);
                radarWrap.put("stations", cachedRadarStations);
                payload.put("radar", radarWrap);
            }
            JSONObject cfg = buildRemoteConfigIfNeeded();
            if (cfg != null) payload.put("config", cfg);

            String syncUrl = "http://" + discoveredTboxIp + ":8765/sync";
            String bodyStr = payload.toString();
            String resp = null;
            for (Network wn : getAllWifiNetworks()) {
                resp = httpPostOverNetwork(wn, syncUrl, bodyStr);
                if (resp != null) break;
            }
            if (resp == null) resp = httpPostOverNetwork(null, syncUrl, bodyStr);
            if (resp != null && resp.startsWith("{")) {
                if (cfg != null) {
                    SharedPreferences sp = getSharedPreferences("companion_prefs", Context.MODE_PRIVATE);
                    lastPushedConfigVer = sp.getLong("config_ver", 0L);
                }
                JSONObject r = new JSONObject(resp);
                String cmd = r.optString("cmd", "");
                if (!cmd.isEmpty()) PhoneMediaService.executeRemoteCommand(cmd);
                liveTboxPill = discoveredTboxIp;
                liveStatus = "Connected · " + discoveredTboxIp + " · " + liveSongPill;
                updateNotif("Connected to Car Cockpit (" + liveTreelPill + ")");
            } else {
                discoveredTboxIp = "";
                liveTboxPill = "Reconnecting";
            }
        } catch (Exception ignored) {
            discoveredTboxIp = "";
        }
    }

    /** Universal 5ms TBox discovery: works on BOTH OPPO Mobile Hotspot (ap0/swlan0) AND AutoKit Wi-Fi (wlan0). */
    private String discoverTboxUniversal(Network wNet) {
        List<Network> wifiNets = getAllWifiNetworks();
        StringBuilder diag = new StringBuilder();
        diag.append("Wi-Fi nets: ").append(wifiNets.size());

        // 0. Optional Manual TBox IP Override (set in Companion Diagnostics if needed)
        SharedPreferences sp = getSharedPreferences("companion_prefs", Context.MODE_PRIVATE);
        String manualIp = sp.getString("manual_tbox_ip", "").trim();
        if (!manualIp.isEmpty()) {
            diag.append(" | Manual: ").append(manualIp);
            String pingUrl = "http://" + manualIp + ":8765/ping";
            for (Network wn : wifiNets) {
                String p = httpGetOverNetwork(wn, pingUrl, 900);
                if (p != null && p.contains("CarCockpit")) { liveNetDiag = diag + " ✓"; return manualIp; }
            }
            String p = httpGetOverNetwork(null, pingUrl, 900);
            if (p != null && p.contains("CarCockpit")) { liveNetDiag = diag + " ✓"; return manualIp; }
        }

        // 1. Fast UDP Broadcast on port 8766 bound directly to each Wi-Fi Network (+ default fallback)
        String udpFound = discoverViaUdpBroadcast(wifiNets);
        if (!udpFound.isEmpty()) { liveNetDiag = diag + " | UDP ✓ " + udpFound; return udpFound; }
        diag.append(" | UDP: no reply");

        // 2. Gather candidate IPs: Hotspot ARP clients (/proc/net/arp) + Wi-Fi gateways + standard TBox IPs
        List<String> candidates = new ArrayList<>();
        try (BufferedReader br = new BufferedReader(new FileReader("/proc/net/arp"))) {
            String line;
            while ((line = br.readLine()) != null) {
                String[] cols = line.trim().split("\s+");
                if (cols.length >= 4 && cols[0].matches("\\d+\\.\\d+\\.\\d+\\.\\d+") && !"0x0".equals(cols[2])) {
                    if (!candidates.contains(cols[0])) candidates.add(cols[0]);
                }
            }
        } catch (Exception ignored) {}

        for (Network wn : wifiNets) {
            try {
                LinkProperties lp = cm.getLinkProperties(wn);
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
        }
        for (String fallback : new String[]{"192.168.50.1", "192.168.43.1", "192.168.49.1", "192.168.1.1"}) {
            if (!candidates.contains(fallback)) candidates.add(fallback);
        }
        for (String ip : candidates) {
            String pingUrl = "http://" + ip + ":8765/ping";
            String ping = null;
            for (Network wn : wifiNets) {
                ping = httpGetOverNetwork(wn, pingUrl, 900);
                if (ping != null && ping.contains("CarCockpit")) return ip;
            }
            ping = httpGetOverNetwork(null, pingUrl, 900);
            if (ping != null && ping.contains("CarCockpit")) return ip;
        }
        liveNetDiag = diag + " | Tried " + candidates.size() + " IPs";
        return "";
    }

    private String discoverViaUdpBroadcast(List<Network> wifiNets) {
        List<Network> targets = new ArrayList<>(wifiNets);
        targets.add(null); // default route fallback for hotspot interfaces
        byte[] ping = "CARCOCKPIT_PING".getBytes(StandardCharsets.UTF_8);
        List<InetAddress> bcasts = new ArrayList<>();
        try { bcasts.add(InetAddress.getByName("255.255.255.255")); } catch (Exception ignored) {}
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface ni = ifaces.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
                    InetAddress bc = ia.getBroadcast();
                    if (bc != null && !bcasts.contains(bc)) bcasts.add(bc);
                }
            }
        } catch (Exception ignored) {}

        for (Network wn : targets) {
            try (DatagramSocket ds = new DatagramSocket()) {
                ds.setBroadcast(true);
                ds.setSoTimeout(600);
                if (wn != null) wn.bindSocket(ds);
                for (InetAddress target : bcasts) {
                    try { ds.send(new DatagramPacket(ping, ping.length, target, 8766)); } catch (Exception ignored) {}
                }
                byte[] buf = new byte[128];
                DatagramPacket reply = new DatagramPacket(buf, buf.length);
                ds.receive(reply);
                String msg = new String(reply.getData(), reply.getOffset(), reply.getLength(), StandardCharsets.UTF_8).trim();
                if (msg.startsWith("CARCOCKPIT_OK") && reply.getAddress() != null) {
                    return reply.getAddress().getHostAddress();
                }
            } catch (Exception ignored) {}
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
            conn.setRequestProperty("User-Agent", "CockpitCompanion/1.0.11 (Android)");
            int code = conn.getResponseCode();
            if (code == 413) return "{\"ok\":false,\"tooLarge\":true}";
            if (code == 200) {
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

    private void startForegroundSafe(Notification notif) {
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                boolean hasBt = checkSelfPermission("android.permission.BLUETOOTH_CONNECT") == PackageManager.PERMISSION_GRANTED
                        && checkSelfPermission("android.permission.BLUETOOTH_SCAN") == PackageManager.PERMISSION_GRANTED;
                int type = hasBt
                        ? (ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE | ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
                        : ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC;
                startForeground(NOTIF_ID, notif, type);
            } else {
                startForeground(NOTIF_ID, notif);
            }
        } catch (Exception e) {
            try { startForeground(NOTIF_ID, notif); } catch (Exception ignored) {}
        }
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
        liveTboxPill = "Standby";
        if (treelScanner != null) treelScanner.stop();
        if (sched != null) { try { sched.shutdownNow(); } catch (Exception ignored) {} }
        if (cm != null) {
            try { cm.unregisterNetworkCallback(wifiCallback); } catch (Exception ignored) {}
            try { cm.unregisterNetworkCallback(cellCallback); } catch (Exception ignored) {}
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
