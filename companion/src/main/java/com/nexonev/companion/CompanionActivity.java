package com.nexonev.companion;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * Ultra-lightweight one-time setup screen for Cockpit Companion (zero WebView overhead).
 * After granting permissions once, everything runs automatically when you get in the car.
 */
public class CompanionActivity extends Activity {

    private TextView statusTxt;
    private EditText inpBtFilter, inpChargerUrl, inpHomeCoords;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final Runnable statusTick = new Runnable() {
        @Override
        public void run() {
            if (statusTxt != null) statusTxt.setText(CompanionRelayService.liveStatus);
            uiHandler.postDelayed(this, 1500);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        SharedPreferences sp = getSharedPreferences("companion_prefs", Context.MODE_PRIVATE);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#090B0F"));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        root.setPadding(pad, dp(42), pad, dp(32));
        scroll.addView(root);

        TextView title = new TextView(this);
        title.setText("Cockpit Companion");
        title.setTextColor(Color.parseColor("#C89B54"));
        title.setTextSize(24);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("Auto-starts on Car Bluetooth · 0% idle battery · Relays Android Auto Songs, Treel BLE & Live Chargers to TBox");
        sub.setTextColor(Color.parseColor("#9EA4B0"));
        sub.setTextSize(13);
        sub.setPadding(0, dp(4), 0, dp(16));
        root.addView(sub);

        statusTxt = new TextView(this);
        statusTxt.setText(CompanionRelayService.liveStatus);
        statusTxt.setTextColor(Color.parseColor("#F5F3EE"));
        statusTxt.setTextSize(13);
        statusTxt.setPadding(dp(14), dp(12), dp(14), dp(12));
        statusTxt.setBackground(cardBg("#12151C", "#C89B54"));
        root.addView(statusTxt);

        addSectionHeader(root, "1. One-Time Permissions (Auto-Start & Sync)");
        root.addView(makeBtn("Enable Song Sync (Notification Access)", "#1A1E28", "#F5F3EE", v -> {
            try { startActivity(new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")); } catch (Exception ignored) {}
        }));
        root.addView(makeBtn("Allow Bluetooth, Location & Notifications", "#1A1E28", "#F5F3EE", v -> requestAllPerms()));
        root.addView(makeBtn("Allow Background (Disable Battery Restriction)", "#1A1E28", "#F5F3EE", v -> requestBatteryExempt()));

        addSectionHeader(root, "2. Car Auto-Start & Cloud Relay (Stored Locally)");
        inpBtFilter = makeInput(root, "Car Bluetooth Name Keywords", sp.getString("bt_filter", "AutoKit,TBox,Carlinkit,Nexon,Tata,Harman"));
        inpChargerUrl = makeInput(root, "Home / Society Charger URL (https://...)", sp.getString("charger_url", ""));
        inpHomeCoords = makeInput(root, "Home GPS Coordinates (lat, lng for Weather/AQI)", sp.getString("home_coords", ""));

        root.addView(makeBtn("Save Settings", "#C89B54", "#090B0F", v -> {
            sp.edit()
                    .putString("bt_filter", inpBtFilter.getText().toString().trim())
                    .putString("charger_url", inpChargerUrl.getText().toString().trim())
                    .putString("home_coords", inpHomeCoords.getText().toString().trim())
                    .apply();
            Toast.makeText(this, "Saved locally on phone", Toast.LENGTH_SHORT).show();
        }));

        addSectionHeader(root, "3. Manual Control (Optional — Runs Automatically in Car)");
        root.addView(makeBtn("Start Relay Now", "#1D2430", "#C89B54", v -> {
            Intent svc = new Intent(this, CompanionRelayService.class);
            svc.setAction(CompanionRelayService.ACTION_START);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(svc);
            else startService(svc);
        }));
        root.addView(makeBtn("Stop Relay", "#1A1416", "#E07A7A", v -> {
            Intent svc = new Intent(this, CompanionRelayService.class);
            svc.setAction(CompanionRelayService.ACTION_STOP);
            startService(svc);
        }));

        setContentView(scroll);
    }

    private void requestAllPerms() {
        List<String> req = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            req.add(Manifest.permission.ACCESS_FINE_LOCATION);
            req.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        }
        if (Build.VERSION.SDK_INT >= 31) {
            if (checkSelfPermission("android.permission.BLUETOOTH_CONNECT") != PackageManager.PERMISSION_GRANTED) {
                req.add("android.permission.BLUETOOTH_CONNECT");
            }
            if (checkSelfPermission("android.permission.BLUETOOTH_SCAN") != PackageManager.PERMISSION_GRANTED) {
                req.add("android.permission.BLUETOOTH_SCAN");
            }
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            req.add("android.permission.POST_NOTIFICATIONS");
        }
        if (req.isEmpty()) Toast.makeText(this, "All Bluetooth & Location permissions granted!", Toast.LENGTH_SHORT).show();
        else requestPermissions(req.toArray(new String[0]), 201);
    }

    private void requestBatteryExempt() {
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm != null && pm.isIgnoringBatteryOptimizations(getPackageName())) {
                Toast.makeText(this, "Already exempt from battery killer!", Toast.LENGTH_SHORT).show();
                return;
            }
            Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            i.setData(Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Exception e) {
            try { startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)); } catch (Exception ignored) {}
        }
    }

    private void addSectionHeader(LinearLayout parent, String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.parseColor("#C89B54"));
        tv.setTextSize(13);
        tv.setPadding(0, dp(18), 0, dp(6));
        parent.addView(tv);
    }

    private EditText makeInput(LinearLayout parent, String hint, String value) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setHintTextColor(Color.parseColor("#6E7480"));
        et.setText(value);
        et.setTextColor(Color.parseColor("#F5F3EE"));
        et.setTextSize(14);
        et.setSingleLine(true);
        et.setPadding(dp(12), dp(11), dp(12), dp(11));
        et.setBackground(cardBg("#12151C", "#2A2F3A"));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(4), 0, dp(8));
        parent.addView(et, lp);
        return et;
    }

    private Button makeBtn(String label, String bgHex, String fgHex, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(Color.parseColor(fgHex));
        b.setTextSize(14);
        b.setBackground(cardBg(bgHex, "#2A2F3A"));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(5), 0, dp(5));
        b.setLayoutParams(lp);
        b.setOnClickListener(l);
        return b;
    }

    private GradientDrawable cardBg(String fillHex, String strokeHex) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(Color.parseColor(fillHex));
        d.setCornerRadius(dp(12));
        d.setStroke(dp(1), Color.parseColor(strokeHex));
        return d;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onResume() {
        super.onResume();
        uiHandler.post(statusTick);
    }

    @Override
    protected void onPause() {
        uiHandler.removeCallbacks(statusTick);
        super.onPause();
    }
}
