package com.nexonev.cockpit;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.ParcelUuid;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;

public class TreelBleScanner {

    public interface Listener {
        void onJson(String json);
    }

    private static final byte[] AES_KEY = "#@Trl2018-lespl$".getBytes(StandardCharsets.US_ASCII);
    private static final ParcelUuid TREEL_SVC_UUID = ParcelUuid.fromString("0000FFE0-0000-1000-8000-00805F9B34FB");
    private static final String PREFS = "treel_sensor_map";

    private final Context context;
    private final Listener listener;
    private BluetoothLeScanner scanner;
    private boolean running = false;
    private final Map<String, String> macToWheel = new HashMap<>();
    private final Set<String> seenAnyBle = new HashSet<>();
    private final Set<String> seenTreel = new HashSet<>();
    private long lastDiagEmit = 0;
    private Cipher cachedCipher;

    public TreelBleScanner(Context context, Listener listener) {
        this.context = context;
        this.listener = listener;
        loadMap();
    }

    public void saveMapJson(String jsonStr) {
        try {
            SharedPreferences sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            sp.edit().putString("map", jsonStr).apply();
            loadMap();
        } catch (Exception ignored) {}
    }

    private void loadMap() {
        macToWheel.clear();
        try {
            SharedPreferences sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String raw = sp.getString("map", "");
            if (raw.isEmpty()) return;
            JSONObject obj = new JSONObject(raw);
            Iterator<String> it = obj.keys();
            while (it.hasNext()) {
                String wheel = it.next();
                String mac = obj.optString(wheel, "").toUpperCase(Locale.US);
                if (mac.contains(":")) macToWheel.put(mac, wheel);
            }
        } catch (Exception ignored) {}
    }

    private final ScanCallback callback = new ScanCallback() {
        @Override
        public void onScanResult(int callbackType, ScanResult result) {
            if (result == null || result.getScanRecord() == null || result.getDevice() == null) return;
            String mac = result.getDevice().getAddress().toUpperCase(Locale.US);
            seenAnyBle.add(mac);

            ScanRecord rec = result.getScanRecord();
            double[] parsed = decodeMode2ServiceData(rec);
            if (parsed == null) parsed = decodeMode1Manufacturer(rec);
            if (parsed == null && rec.getBytes() != null) parsed = decodeRawFallback(rec.getBytes());

            long now = System.currentTimeMillis();
            if (parsed != null) {
                seenTreel.add(mac);
                String wheel = macToWheel.get(mac);
                try {
                    JSONObject out = new JSONObject();
                    JSONObject reading = new JSONObject();
                    reading.put("mac", mac);
                    reading.put("psi", Math.round(parsed[0]));
                    reading.put("temp", Math.round(parsed[1]));
                    if (wheel != null) out.put(wheel, reading);
                    out.put("lastSeen", reading);
                    out.put("diag", "BLE OK · " + seenAnyBle.size() + " devices · " + seenTreel.size() + " Treel");
                    listener.onJson(out.toString());
                } catch (Exception ignored) {}
            } else if (now - lastDiagEmit > 2500) {
                lastDiagEmit = now;
                emitDiag("BLE active · " + seenAnyBle.size() + " devices nearby · " + seenTreel.size() + " Treel");
            }
        }

        @Override
        public void onScanFailed(int errorCode) {
            emitDiag("BLE scan blocked by TBox firmware (code " + errorCode + ") — use Open Treel App");
        }
    };

    private double[] decodeMode1Manufacturer(ScanRecord rec) {
        byte[] m = rec.getManufacturerSpecificData(0x004C);
        if (m == null || m.length < 23) return null;
        if ((m[0] & 0xFF) == 0x02 && (m[1] & 0xFF) == 0x15 && (m[2] & 0xFF) == 0xFF && (m[17] & 0xFF) == 0xE0) {
            int psi = m[21] & 0xFF;
            int tx = m[22] & 0xFF;
            int temp = tx > 65 ? (tx - 110) : 0;
            if (psi > 0 && psi < 120) return new double[]{psi, temp};
        }
        return null;
    }

    private double[] decodeMode2ServiceData(ScanRecord rec) {
        byte[] sd = rec.getServiceData(TREEL_SVC_UUID);
        if (sd == null || sd.length < 16) return null;
        return decryptBlock(sd, 0);
    }

    private double[] decodeRawFallback(byte[] raw) {
        if (raw.length >= 31) {
            double[] d = decryptBlock(raw, 15);
            if (d != null) return d;
        }
        return null;
    }

    private double[] decryptBlock(byte[] src, int offset) {
        try {
            byte[] block = new byte[16];
            System.arraycopy(src, offset, block, 0, 16);
            if (cachedCipher == null) { cachedCipher = Cipher.getInstance("AES/ECB/NoPadding"); cachedCipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(AES_KEY, "AES")); }
            Cipher cipher = cachedCipher;
            byte[] dec = cipher.doFinal(block);
            if ((dec[0] & 0xFF) != 0x16) return null;
            int tRaw = (dec[1] & 0xFF) | ((dec[2] & 0xFF) << 8);
            int pRaw = (dec[3] & 0xFF) | ((dec[4] & 0xFF) << 8);
            if (pRaw == 0xFFFF) return null;
            double temp = (tRaw == 0xFFFF) ? 0 : (tRaw <= 32768 ? tRaw / 100.0 : -((tRaw - 32768) / 100.0));
            double psi = pRaw / 100.0;
            if (psi > 0 && psi < 120) return new double[]{psi, temp};
        } catch (Exception ignored) {}
        return null;
    }

    private void emitDiag(String msg) {
        try {
            JSONObject o = new JSONObject();
            o.put("diag", msg);
            listener.onJson(o.toString());
        } catch (Exception ignored) {}
    }

    @SuppressLint("MissingPermission")
    public void start() {
        try {
            BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
            if (adapter == null || !adapter.isEnabled()) {
                emitDiag("Bluetooth is OFF — turn on Bluetooth in top-left rail");
                return;
            }
            scanner = adapter.getBluetoothLeScanner();
            if (scanner != null && !running) {
                ScanSettings settings = new ScanSettings.Builder()
                        .setScanMode(ScanSettings.SCAN_MODE_BALANCED)
                        .build();
                scanner.startScan(null, settings, callback);
                running = true;
                emitDiag("Listening for Treel BLE broadcasts...");
            }
        } catch (Exception e) {
            emitDiag("BLE permission needed (Allow Location)");
        }
    }

    @SuppressLint("MissingPermission")
    public void stop() {
        try {
            if (scanner != null && running) {
                scanner.stopScan(callback);
                running = false;
            }
        } catch (Exception ignored) {}
    }
}
