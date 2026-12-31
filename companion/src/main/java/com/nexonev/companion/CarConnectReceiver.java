package com.nexonev.companion;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import java.util.Locale;

/**
 * Event-driven zero-battery-drain trigger:
 * Android OS wakes this receiver ONLY when Bluetooth connects/disconnects to your Car / AutoKit TBox.
 */
public class CarConnectReceiver extends BroadcastReceiver {

    @SuppressLint("MissingPermission")
    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        String action = intent.getAction();
        if (action == null) return;

        BluetoothDevice dev = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
        if (dev == null) return;

        String devName = "";
        try {
            devName = dev.getName() != null ? dev.getName() : "";
        } catch (SecurityException ignored) {}
        if (!matchesCarFilter(context, devName)) return;

        if (BluetoothDevice.ACTION_ACL_CONNECTED.equals(action)) {
            Intent svc = new Intent(context, CompanionRelayService.class);
            svc.setAction(CompanionRelayService.ACTION_START);
            svc.putExtra("trigger", "BT: " + devName);
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(svc);
                } else {
                    context.startService(svc);
                }
            } catch (Exception ignored) {}
        } else if (BluetoothDevice.ACTION_ACL_DISCONNECTED.equals(action)) {
            Intent svc = new Intent(context, CompanionRelayService.class);
            svc.setAction(CompanionRelayService.ACTION_CAR_DISCONNECTED);
            try {
                context.startService(svc);
            } catch (Exception ignored) {}
        }
    }

    private boolean matchesCarFilter(Context context, String name) {
        if (name == null || name.isEmpty()) return false;
        SharedPreferences sp = context.getSharedPreferences("companion_prefs", Context.MODE_PRIVATE);
        String raw = sp.getString("bt_filter", "AutoKit,TBox,Carlinkit,Nexon,Tata,Harman,ConnectNext");
        String lower = name.toLowerCase(Locale.US);
        for (String token : raw.split(",")) {
            String t = token.trim().toLowerCase(Locale.US);
            if (!t.isEmpty() && lower.contains(t)) return true;
        }
        return false;
    }
}
