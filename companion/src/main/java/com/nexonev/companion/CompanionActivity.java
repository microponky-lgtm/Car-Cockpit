package com.nexonev.companion;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.util.Base64;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Cockpit Companion v1.0.7:
 * - Frosted Glass Obsidian styling + Live 4-Pill Sync Dashboard
 * - Green checkmarks on granted permissions
 * - Complete remote Car Cockpit configuration (VoltMap, Work GPS, Driver, Greeting, Car Photo, Theme/Glass, TPMS Min/Max)
 * - Auto-dismiss keyboard on Save + In-App GitHub Releases OTA Updater
 */
public class CompanionActivity extends Activity {

    private static final int REQ_PICK_CAR = 301;

    private TextView statusTxt, pillRowTxt, updStatusTxt, carPhotoTxt;
    private Button btnPermNotif, btnPermBt, btnPermBat, btnUpdAction;
    private EditText inpBtFilter, inpDriverName, inpGreeting, inpCarName;
    private EditText inpChargerUrl, inpRadarUrl, inpHomeCoords, inpWorkCoords;
    private EditText inpTpmsMin, inpTpmsMax;
    private SharedPreferences sp;
    private CompanionUpdater updater;
    private String pendingApkUrl = "";

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final Runnable statusTick = new Runnable() {
        @Override
        public void run() {
            if (statusTxt != null) statusTxt.setText(CompanionRelayService.liveStatus);
            if (pillRowTxt != null) {
                pillRowTxt.setText("TBox: " + CompanionRelayService.liveTboxPill
                        + "  ·  Media: " + CompanionRelayService.liveSongPill
                        + "\nTreel: " + CompanionRelayService.liveTreelPill
                        + "  ·  Cloud: " + CompanionRelayService.liveCloudPill);
            }
            uiHandler.postDelayed(this, 1500);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        sp = getSharedPreferences("companion_prefs", Context.MODE_PRIVATE);
        updater = new CompanionUpdater(this);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#080A0E"));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFocusableInTouchMode(true);
        int pad = dp(18);
        root.setPadding(pad, dp(40), pad, dp(36));
        scroll.addView(root);

        TextView title = new TextView(this);
        title.setText("Cockpit Companion");
        title.setTextColor(Color.parseColor("#C89B54"));
        title.setTextSize(24);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("Auto-starts on Car Bluetooth · 0% idle battery · Full Remote Car Config & Live Sync");
        sub.setTextColor(Color.parseColor("#9EA4B0"));
        sub.setTextSize(12.5f);
        sub.setPadding(0, dp(3), 0, dp(14));
        root.addView(sub);

        // Live 4-Pill Glass Sync Card
        LinearLayout dashCard = new LinearLayout(this);
        dashCard.setOrientation(LinearLayout.VERTICAL);
        dashCard.setPadding(dp(14), dp(12), dp(14), dp(12));
        dashCard.setBackground(cardBg("#151A24", "#C89B54"));
        statusTxt = new TextView(this);
        statusTxt.setText(CompanionRelayService.liveStatus);
        statusTxt.setTextColor(Color.parseColor("#F5F3EE"));
        statusTxt.setTextSize(13.5f);
        dashCard.addView(statusTxt);

        pillRowTxt = new TextView(this);
        pillRowTxt.setTextColor(Color.parseColor("#B5BCC9"));
        pillRowTxt.setTextSize(11.5f);
        pillRowTxt.setPadding(0, dp(6), 0, 0);
        dashCard.addView(pillRowTxt);
        root.addView(dashCard);

        // 1. Permissions with live Green Tick status
        addSectionHeader(root, "1. Permissions Checklist (Auto-Start & Sync)");
        btnPermNotif = makeBtn("Enable Song Sync (Notification Access)", "#141923", "#F5F3EE", v -> {
            try { startActivity(new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")); } catch (Exception ignored) {}
        });
        btnPermBt = makeBtn("Allow Bluetooth, Location & Notifications", "#141923", "#F5F3EE", v -> requestAllPerms());
        btnPermBat = makeBtn("Allow Background (Disable Battery Restriction)", "#141923", "#F5F3EE", v -> requestBatteryExempt());
        root.addView(btnPermNotif);
        root.addView(btnPermBt);
        root.addView(btnPermBat);

        // 2. Full Remote Car Configuration (Zero Typing on Car Screen)
        addSectionHeader(root, "2. Full Car Cockpit Config (Auto-Syncs to TBox)");
        inpBtFilter = makeInput(root, "Car Bluetooth Keywords", sp.getString("bt_filter", "AutoKit,TBox,Carlinkit,Nexon,Tata,Harman,ConnectNext"), InputType.TYPE_CLASS_TEXT);
        inpDriverName = makeInput(root, "Driver Name (e.g. Jarvis)", sp.getString("driver_name", ""), InputType.TYPE_CLASS_TEXT);
        inpGreeting = makeInput(root, "Welcome Message", sp.getString("greeting_line", "All systems ready. Let's drive!"), InputType.TYPE_CLASS_TEXT);
        inpCarName = makeInput(root, "Car Name", sp.getString("car_name", "Nexon EV Max"), InputType.TYPE_CLASS_TEXT);
        inpChargerUrl = makeInput(root, "Home / Society Charger URL (https://...)", sp.getString("charger_url", ""), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        inpRadarUrl = makeInput(root, "EV Fast-Charger Radar URL / VoltMap (https://...)", sp.getString("radar_url", ""), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);

        inpHomeCoords = makeInput(root, "Home GPS (lat, lng)", sp.getString("home_coords", ""), InputType.TYPE_CLASS_TEXT);
        root.addView(makeBtn("Use Current Phone GPS as Home", "#141923", "#C89B54", v -> fillCurrentGps(inpHomeCoords, "Home")));

        inpWorkCoords = makeInput(root, "Work GPS (lat, lng)", sp.getString("work_coords", ""), InputType.TYPE_CLASS_TEXT);
        root.addView(makeBtn("Use Current Phone GPS as Work", "#141923", "#C89B54", v -> fillCurrentGps(inpWorkCoords, "Work")));

        // TPMS Min / Max PSI row
        LinearLayout tpmsRow = new LinearLayout(this);
        tpmsRow.setOrientation(LinearLayout.HORIZONTAL);
        inpTpmsMin = makeInlineInput(tpmsRow, "TPMS Min PSI", String.valueOf(sp.getInt("tpms_min", 32)));
        inpTpmsMax = makeInlineInput(tpmsRow, "TPMS Max PSI", String.valueOf(sp.getInt("tpms_max", 38)));
        root.addView(tpmsRow);

        // Quick Car Style Toggles (Theme, Surface, Headlights, RAM Mode)
        addSectionHeader(root, "3. Car Display, Glass & Headlights");
        addCycleRow(root, "Theme Mode", "theme_mode", new String[]{"auto", "dark", "light"}, new String[]{"Auto (Time)", "Night Obsidian", "Daylight"});
        addCycleRow(root, "Surface Style", "glass_mode", new String[]{"off", "on"}, new String[]{"Solid Matte", "Frosted Glass"});
        addCycleRow(root, "Car Headlights", "headlights_mode", new String[]{"auto", "on", "off"}, new String[]{"Auto (Night)", "Always On", "Off"});
        addCycleRow(root, "RAM Button", "ram_mode", new String[]{"list", "onetap"}, new String[]{"Interactive List", "1-Tap Clean"});

        carPhotoTxt = new TextView(this);
        carPhotoTxt.setText(sp.getString("custom_car_b64", "").isEmpty() ? "Car Photo: Default Nexon EV Max Jet" : "Car Photo: Custom PNG Ready ✓");
        carPhotoTxt.setTextColor(Color.parseColor("#B5BCC9"));
        carPhotoTxt.setTextSize(12);
        carPhotoTxt.setPadding(0, dp(6), 0, dp(2));
        root.addView(carPhotoTxt);
        root.addView(makeBtn("Pick Custom Car Photo (Gallery → Car)", "#141923", "#F5F3EE", v -> {
            Intent pick = new Intent(Intent.ACTION_GET_CONTENT);
            pick.setType("image/*");
            startActivityForResult(Intent.createChooser(pick, "Select Car Photo"), REQ_PICK_CAR);
        }));

        // Save & Dismiss Keyboard
        root.addView(makeBtn("Save & Sync to Car", "#C89B54", "#080A0E", v -> {
            int minP = parseIntClamped(inpTpmsMin.getText().toString(), 32, 20, 45);
            int maxP = parseIntClamped(inpTpmsMax.getText().toString(), 38, minP + 1, 55);
            long nextVer = sp.getLong("config_ver", 0L) + 1L;
            sp.edit()
                    .putString("bt_filter", inpBtFilter.getText().toString().trim())
                    .putString("driver_name", inpDriverName.getText().toString().trim())
                    .putString("greeting_line", inpGreeting.getText().toString().trim())
                    .putString("car_name", inpCarName.getText().toString().trim())
                    .putString("charger_url", inpChargerUrl.getText().toString().trim())
                    .putString("radar_url", inpRadarUrl.getText().toString().trim())
                    .putString("home_coords", inpHomeCoords.getText().toString().trim())
                    .putString("work_coords", inpWorkCoords.getText().toString().trim())
                    .putInt("tpms_min", minP)
                    .putInt("tpms_max", maxP)
                    .putLong("config_ver", nextVer)
                    .apply();
            hideKeyboardAndClearFocus(root);
            CompanionRelayService.notifyConfigChanged();
            Toast.makeText(this, "Saved ✓ Auto-syncs to Car Cockpit", Toast.LENGTH_SHORT).show();
        }));

        // 4. In-App Software Update
        addSectionHeader(root, "4. Companion Software Update (" + updater.getCurrentVersion() + ")");
        updStatusTxt = new TextView(this);
        updStatusTxt.setText("Tap Check Updates for latest GitHub release");
        updStatusTxt.setTextColor(Color.parseColor("#B5BCC9"));
        updStatusTxt.setTextSize(12);
        updStatusTxt.setPadding(0, 0, 0, dp(4));
        root.addView(updStatusTxt);
        btnUpdAction = makeBtn("Check Updates", "#141923", "#C89B54", v -> {
            if (!pendingApkUrl.isEmpty()) {
                updater.downloadAndInstall(pendingApkUrl, this::onUpdateStatus);
            } else {
                updStatusTxt.setText("Checking GitHub Releases...");
                updater.checkLatest(this::onUpdateStatus);
            }
        });
        root.addView(btnUpdAction);

        // 5. Manual Override
        addSectionHeader(root, "5. Manual Relay Control (Optional)");
        root.addView(makeBtn("Start Relay Now", "#182030", "#C89B54", v -> {
            Intent svc = new Intent(this, CompanionRelayService.class);
            svc.setAction(CompanionRelayService.ACTION_START);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(svc);
            else startService(svc);
        }));
        root.addView(makeBtn("Stop Relay", "#1C1417", "#E07A7A", v -> {
            Intent svc = new Intent(this, CompanionRelayService.class);
            svc.setAction(CompanionRelayService.ACTION_STOP);
            startService(svc);
        }));

        setContentView(scroll);
    }

    private void onUpdateStatus(String msg, boolean hasUpd, String tag, String apkUrl) {
        if (updStatusTxt != null) updStatusTxt.setText(msg);
        if (hasUpd && apkUrl != null && !apkUrl.isEmpty()) {
            pendingApkUrl = apkUrl;
            if (btnUpdAction != null) btnUpdAction.setText("Download & Install " + tag);
        } else {
            pendingApkUrl = "";
            if (btnUpdAction != null) btnUpdAction.setText("Check Updates");
        }
    }

    private void refreshPermissionBadges() {
        boolean hasNotif = isNotificationListenerEnabled();
        stylePermBtn(btnPermNotif, hasNotif, "Song Sync (Notification Access)");

        boolean hasLoc = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        boolean hasBt = Build.VERSION.SDK_INT < 31 || (
                checkSelfPermission("android.permission.BLUETOOTH_CONNECT") == PackageManager.PERMISSION_GRANTED
                        && checkSelfPermission("android.permission.BLUETOOTH_SCAN") == PackageManager.PERMISSION_GRANTED);
        stylePermBtn(btnPermBt, hasLoc && hasBt, "Bluetooth, Location & Notifications");

        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        boolean hasBat = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        stylePermBtn(btnPermBat, hasBat, "Background Battery Exemption");
    }

    private void stylePermBtn(Button b, boolean granted, String label) {
        if (b == null) return;
        if (granted) {
            b.setText("✓  " + label + " — Granted");
            b.setTextColor(Color.parseColor("#5BD99E"));
            b.setBackground(cardBg("#0F1E19", "#2D7A58"));
        } else {
            b.setText("Enable " + label);
            b.setTextColor(Color.parseColor("#F5F3EE"));
            b.setBackground(cardBg("#141923", "#2A3140"));
        }
    }

    private boolean isNotificationListenerEnabled() {
        try {
            String flat = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
            return flat != null && flat.contains(getPackageName());
        } catch (Exception e) {
            return false;
        }
    }

    @SuppressLint("MissingPermission")
    private void fillCurrentGps(EditText target, String label) {
        try {
            LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
            if (lm == null) return;
            Location loc = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER);
            if (loc == null) loc = lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER);
            if (loc != null) {
                target.setText(String.format(Locale.US, "%.6f, %.6f", loc.getLatitude(), loc.getLongitude()));
                Toast.makeText(this, label + " GPS captured — tap Save", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "GPS not fixed yet — allow Location first", Toast.LENGTH_SHORT).show();
            }
        } catch (Exception e) {
            Toast.makeText(this, "Allow Location permission first", Toast.LENGTH_SHORT).show();
        }
    }

    private void addCycleRow(LinearLayout parent, String title, String key, String[] vals, String[] labels) {
        String cur = sp.getString(key, vals[0]);
        int idx = 0;
        for (int i = 0; i < vals.length; i++) if (vals[i].equals(cur)) idx = i;
        final int[] curIdx = {idx};
        Button b = makeBtn(title + ": " + labels[idx], "#141923", "#F5F3EE", null);
        b.setOnClickListener(v -> {
            curIdx[0] = (curIdx[0] + 1) % vals.length;
            sp.edit().putString(key, vals[curIdx[0]]).putLong("config_ver", sp.getLong("config_ver", 0L) + 1L).apply();
            b.setText(title + ": " + labels[curIdx[0]]);
            CompanionRelayService.notifyConfigChanged();
        });
        parent.addView(b);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_CAR && resultCode == RESULT_OK && data != null && data.getData() != null) {
            try (InputStream in = getContentResolver().openInputStream(data.getData())) {
                Bitmap raw = BitmapFactory.decodeStream(in);
                if (raw != null) {
                    int maxW = 560;
                    Bitmap scaled = raw.getWidth() > maxW
                            ? Bitmap.createScaledBitmap(raw, maxW, Math.round(raw.getHeight() * (maxW / (float) raw.getWidth())), true)
                            : raw;
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    scaled.compress(Bitmap.CompressFormat.WEBP, 80, out);
                    byte[] imgBytes = out.toByteArray();
                    if (imgBytes.length > 240000) {
                        out.reset();
                        scaled.compress(Bitmap.CompressFormat.JPEG, 75, out);
                        imgBytes = out.toByteArray();
                    }
                    String mime = imgBytes.length > 0 && imgBytes[0] == (byte)0xFF ? "image/jpeg" : "image/webp";
                    String uri = "data:" + mime + ";base64," + Base64.encodeToString(imgBytes, Base64.NO_WRAP);
                    sp.edit().putString("custom_car_b64", uri).putLong("config_ver", sp.getLong("config_ver", 0L) + 1L).apply();
                    if (carPhotoTxt != null) carPhotoTxt.setText("Car Photo: Custom PNG Ready ✓");
                    CompanionRelayService.notifyConfigChanged();
                    Toast.makeText(this, "Car photo saved ✓ Auto-syncs to TBox", Toast.LENGTH_SHORT).show();
                }
            } catch (Exception e) {
                Toast.makeText(this, "Could not load image", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void hideKeyboardAndClearFocus(View root) {
        try {
            View cur = getCurrentFocus();
            if (cur != null) cur.clearFocus();
            root.requestFocus();
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(root.getWindowToken(), 0);
        } catch (Exception ignored) {}
    }

    private int parseIntClamped(String s, int def, int min, int max) {
        try { return Math.max(min, Math.min(max, Integer.parseInt(s.trim()))); } catch (Exception e) { return def; }
    }

    private void requestAllPerms() {
        List<String> req = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            req.add(Manifest.permission.ACCESS_FINE_LOCATION);
            req.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        }
        if (Build.VERSION.SDK_INT >= 31) {
            if (checkSelfPermission("android.permission.BLUETOOTH_CONNECT") != PackageManager.PERMISSION_GRANTED) req.add("android.permission.BLUETOOTH_CONNECT");
            if (checkSelfPermission("android.permission.BLUETOOTH_SCAN") != PackageManager.PERMISSION_GRANTED) req.add("android.permission.BLUETOOTH_SCAN");
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            req.add("android.permission.POST_NOTIFICATIONS");
        }
        if (req.isEmpty()) Toast.makeText(this, "All Bluetooth & Location permissions granted ✓", Toast.LENGTH_SHORT).show();
        else requestPermissions(req.toArray(new String[0]), 201);
    }

    private void requestBatteryExempt() {
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm != null && pm.isIgnoringBatteryOptimizations(getPackageName())) {
                Toast.makeText(this, "Already exempt from battery killer ✓", Toast.LENGTH_SHORT).show();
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
        tv.setPadding(0, dp(16), 0, dp(6));
        parent.addView(tv);
    }

    private EditText makeInput(LinearLayout parent, String hint, String value, int inputType) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setHintTextColor(Color.parseColor("#6E7480"));
        et.setText(value);
        et.setTextColor(Color.parseColor("#F5F3EE"));
        et.setTextSize(13.5f);
        et.setInputType(inputType);
        et.setSingleLine(true);
        et.setPadding(dp(12), dp(10), dp(12), dp(10));
        et.setBackground(cardBg("#131822", "#2A3140"));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(3), 0, dp(7));
        parent.addView(et, lp);
        return et;
    }

    private EditText makeInlineInput(LinearLayout row, String hint, String value) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setHintTextColor(Color.parseColor("#6E7480"));
        et.setText(value);
        et.setTextColor(Color.parseColor("#F5F3EE"));
        et.setTextSize(13.5f);
        et.setInputType(InputType.TYPE_CLASS_NUMBER);
        et.setSingleLine(true);
        et.setPadding(dp(12), dp(10), dp(12), dp(10));
        et.setBackground(cardBg("#131822", "#2A3140"));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(3), dp(3), dp(3), dp(7));
        row.addView(et, lp);
        return et;
    }

    private Button makeBtn(String label, String bgHex, String fgHex, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(Color.parseColor(fgHex));
        b.setTextSize(13.5f);
        b.setBackground(cardBg(bgHex, "#2A3140"));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(4), 0, dp(4));
        b.setLayoutParams(lp);
        if (l != null) b.setOnClickListener(l);
        return b;
    }

    private GradientDrawable cardBg(String fillHex, String strokeHex) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(Color.parseColor(fillHex));
        d.setCornerRadius(dp(12));
        d.setStroke(dp(1), Color.parseColor(strokeHex));
        return d;
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    @Override
    protected void onResume() {
        super.onResume();
        refreshPermissionBadges();
        uiHandler.post(statusTick);
    }

    @Override
    protected void onPause() {
        uiHandler.removeCallbacks(statusTick);
        super.onPause();
    }
}
