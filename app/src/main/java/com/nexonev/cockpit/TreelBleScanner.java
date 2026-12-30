package com.nexonev.cockpit;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;

/**
 * Passive BLE Advertisement Decoder for JK Tyre TREEL SmartTyre TPMS Sensors.
 * Supports Mode 1 (Apple iBeacon plaintext) & Mode 2 (SmartTyre AES-128-ECB).
 * Zero Bluetooth pairing required; maps sensor MACs to FL, FR, RL, RR, Boot Spare.
 */
public class TreelBleScanner {

    public interface Listener {
        void onJson(String json);
    }

    private static final byte[] AES_KEY = "#@Trl2018-lespl$".getBytes(StandardCharsets.US_ASCII);
    private static final String PREFS = "treel_sensor_map";

    private final Context context;
    private final Listener listener;
    private BluetoothLeScanner scanner;
    private boolean running = false;
    private final Map<String, String> macToWheel = new HashMap<>();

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
            byte[] bytes = result.getScanRecord().getBytes();
            if (bytes == null || bytes.length < 25) return;
            String mac = result.getDevice().getAddress().toUpperCase(Locale.US);

            double[] parsed = decodeMode2Encrypted(bytes);
            if (parsed == null) parsed = decodeMode1IBeacon(bytes);
            if (parsed == null) return;

            String wheel = macToWheel.get(mac);
            try {
                JSONObject out = new JSONObject();
                JSONObject reading = new JSONObject();
                reading.put("mac", mac);
                reading.put("psi", Math.round(parsed[0]));
                reading.put("temp", Math.round(parsed[1]));
                if (wheel != null) out.put(wheel, reading);
                out.put("lastSeen", reading);
                listener.onJson(out.toString());
            } catch (Exception ignored) {}
        }
    };

    private double[] decodeMode1IBeacon(byte[] raw) {
        // Look for Apple 0x4C 0x00 0x02 0x15 + Treel UUID prefix FF FF FF FF ... E0
        for (int i = 0; i <= raw.length - 25; i++) {
            if ((raw[i] & 0xFF) == 0x4C && (raw[i + 1] & 0xFF) == 0x00
                    && (raw[i + 2] & 0xFF) == 0x02 && (raw[i + 3] & 0xFF) == 0x15
                    && (raw[i + 4] & 0xFF) == 0xFF && (raw[i + 19] & 0xFF) == 0xE0) {
                int psi = raw[i + 23] & 0xFF;
                int tx = raw[i + 24] & 0xFF;
                int temp = tx > 65 ? (tx - 110) : 0;
                if (psi > 0 && psi < 120) return new double[]{psi, temp};
            }
        }
        return null;
    }

    private double[] decodeMode2Encrypted(byte[] raw) {
        if (raw.length < 31) return null;
        try {
            byte[] block = new byte[16];
            System.arraycopy(raw, 15, block, 0, 16);
            Cipher cipher = Cipher.getInstance("AES/ECB/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(AES_KEY, "AES"));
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

    @SuppressLint("MissingPermission")
    public void start() {
        try {
            BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
            if (adapter == null || !adapter.isEnabled()) return;
            scanner = adapter.getBluetoothLeScanner();
            if (scanner != null && !running) {
                scanner.startScan(callback);
                running = true;
            }
        } catch (Exception ignored) {}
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
