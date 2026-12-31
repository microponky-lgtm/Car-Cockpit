package com.nexonev.companion;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.os.ParcelUuid;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;

/**
 * Unlocked phone BLE scanner for 5-Tyre Treel TPMS (runs ONLY while CompanionRelayService is active in the car).
 * Supports both Mode 1 (Apple iBeacon 0x004C FFE0) and Mode 2 (SmartTyre AES-128-ECB Service Data 0xFFE0).
 */
public class PhoneTreelScanner {

    private static final byte[] AES_KEY = "#@Trl2018-lespl$".getBytes(StandardCharsets.US_ASCII);
    private static final ParcelUuid TREEL_SVC_UUID = ParcelUuid.fromString("0000FFE0-0000-1000-8000-00805F9B34FB");
    private static final String[] AUTO_SLOTS = {"fl", "fr", "rl", "rr", "boot"};

    private BluetoothLeScanner scanner;
    private volatile boolean running = false;
    private Cipher cachedCipher;
    private final Map<String, String> macToSlot = new ConcurrentHashMap<>();
    private final Map<String, JSONObject> latestBySlot = new ConcurrentHashMap<>();
    private volatile JSONObject lastSeen;

    public JSONObject buildSnapshot() {
        if (latestBySlot.isEmpty() && lastSeen == null) return null;
        try {
            JSONObject out = new JSONObject();
            for (Map.Entry<String, JSONObject> e : latestBySlot.entrySet()) {
                out.put(e.getKey(), e.getValue());
            }
            if (lastSeen != null) out.put("lastSeen", lastSeen);
            out.put("diag", "Phone BLE · " + latestBySlot.size() + " Treel sensors active");
            return out;
        } catch (Exception ignored) {
            return null;
        }
    }

    public int getActiveSensorCount() {
        return latestBySlot.size();
    }

    private final ScanCallback callback = new ScanCallback() {
        @Override
        public void onScanResult(int callbackType, ScanResult result) {
            if (result == null || result.getScanRecord() == null || result.getDevice() == null) return;
            String rawAddr = result.getDevice().getAddress();
            if (rawAddr == null || rawAddr.isEmpty()) return;
            String mac = rawAddr.toUpperCase(Locale.US);

            ScanRecord rec = result.getScanRecord();
            double[] parsed = decodeMode2(rec);
            if (parsed == null) parsed = decodeMode1(rec);
            if (parsed == null && rec.getBytes() != null && rec.getBytes().length >= 31) {
                parsed = decryptBlock(rec.getBytes(), 15);
            }
            if (parsed == null) return;

            String slot = macToSlot.get(mac);
            if (slot == null && macToSlot.size() < AUTO_SLOTS.length) {
                slot = AUTO_SLOTS[macToSlot.size()];
                macToSlot.put(mac, slot);
            }
            try {
                JSONObject r = new JSONObject();
                r.put("mac", mac);
                r.put("psi", Math.round(parsed[0]));
                r.put("temp", Math.round(parsed[1]));
                lastSeen = r;
                if (slot != null) latestBySlot.put(slot, r);
            } catch (Exception ignored) {}
        }
    };

    private double[] decodeMode1(ScanRecord rec) {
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

    private double[] decodeMode2(ScanRecord rec) {
        byte[] sd = rec.getServiceData(TREEL_SVC_UUID);
        if (sd == null || sd.length < 16) return null;
        return decryptBlock(sd, 0);
    }

    private synchronized double[] decryptBlock(byte[] src, int offset) {
        try {
            byte[] block = new byte[16];
            System.arraycopy(src, offset, block, 0, 16);
            if (cachedCipher == null) {
                cachedCipher = Cipher.getInstance("AES/ECB/NoPadding");
                cachedCipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(AES_KEY, "AES"));
            }
            byte[] dec = cachedCipher.doFinal(block);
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
    public synchronized void start() {
        try {
            BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
            if (adapter == null || !adapter.isEnabled()) return;
            scanner = adapter.getBluetoothLeScanner();
            if (scanner != null && !running) {
                ScanSettings settings = new ScanSettings.Builder()
                        .setScanMode(ScanSettings.SCAN_MODE_LOW_POWER)
                        .build();
                scanner.startScan(null, settings, callback);
                running = true;
            }
        } catch (Exception ignored) {
            running = false;
        }
    }

    @SuppressLint("MissingPermission")
    public synchronized void stop() {
        try {
            if (scanner != null && running) scanner.stopScan(callback);
        } catch (Exception ignored) {
        } finally {
            running = false;
            scanner = null;
        }
    }
}
