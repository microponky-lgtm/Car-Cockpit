package com.nexonev.companion;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.location.Location;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextUtils;
import android.util.Base64;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Cockpit Companion v1.0.11 — CleanYourTV-inspired Commercial Dark Obsidian Redesign:
 * - Branded Hero Header (custom vector logo badge, app name, version pill, live status pill)
 * - Automatic GitHub Releases Update Popup Modal + Live Download Progress Bar Dialog & Inline Bar
 * - Collapsible Emerald Permissions Bar when all 3 permissions are active
 * - Live 4-Pill Telemetry Strip + Compact 5-Tyre Treel TPMS Preview Grid
 * - Full Remote Car Config with crisp micro-labels, Accent Color & Voice Assistant selectors, native Gallery picker
 */
public class CompanionActivity extends Activity {

    private static final int REQ_PICK_CAR = 301;

    // Unified CleanYourTV Obsidian Palette
    private static final int C_CANVAS       = Color.parseColor("#07080A");
    private static final int C_CARD         = Color.parseColor("#0F1218");
    private static final int C_ELEVATED     = Color.parseColor("#161B24");
    private static final int C_DIALOG       = Color.parseColor("#10141C");
    private static final int C_BORDER       = Color.parseColor("#242B38");
    private static final int C_BORDER_DLG   = Color.parseColor("#273042");
    private static final int C_TEXT_PRI     = Color.parseColor("#F3F4F6");
    private static final int C_TEXT_SEC     = Color.parseColor("#94A3B8");
    private static final int C_TEXT_MUTED   = Color.parseColor("#64748B");
    private int C_BRONZE       = Color.parseColor("#C89B54");
    private int C_BRONZE_SOFT  = Color.parseColor("#24C89B54");
    private int C_ACCENT_BDR   = Color.parseColor("#55C89B54");
    private int C_EMERALD      = Color.parseColor("#C89B54");
    private int C_EMERALD_SOFT = Color.parseColor("#1FC89B54");
    private int C_EMERALD_BDR  = C_ACCENT_BDR;
    private static final int C_DANGER       = Color.parseColor("#F87171");
    private static final int C_DANGER_SOFT  = Color.parseColor("#1AF87171");

    private void applyUnifiedAccent() {
        String mode = sp.getString("accent_mode", "bronze");
        int base;
        if ("teal".equals(mode)) base = Color.parseColor("#2DD4BF");
        else if ("silver".equals(mode)) base = Color.parseColor("#B8C4D4");
        else if ("crimson".equals(mode)) base = Color.parseColor("#E05A5A");
        else if ("emerald".equals(mode)) base = Color.parseColor("#34D399");
        else base = Color.parseColor("#C89B54");
        C_BRONZE = base;
        C_BRONZE_SOFT = Color.argb(36, Color.red(base), Color.green(base), Color.blue(base));
        C_ACCENT_BDR = Color.argb(92, Color.red(base), Color.green(base), Color.blue(base));
        C_EMERALD = base;
        C_EMERALD_SOFT = Color.argb(30, Color.red(base), Color.green(base), Color.blue(base));
        C_EMERALD_BDR = Color.argb(88, Color.red(base), Color.green(base), Color.blue(base));
    }
    private static final int C_TRACK        = Color.parseColor("#1E2430");

    private TextView heroStatusTxt, pillTboxVal, pillMediaVal, pillCloudVal, pillTreelVal;
    private View heroStatusDot;
    private LinearLayout heroStatusPill;
    private LinearLayout permCollapsedBar, permExpandedList;
    private TextView permCollapsedTxt;
    private boolean permExpandedManual = false;

    private final TextView[] tyrePsiTxt = new TextView[5];
    private final TextView[] tyreTempTxt = new TextView[5];
    private final LinearLayout[] tyreCells = new LinearLayout[5];
    private static final String[] TYRE_KEYS = {"fl", "fr", "rl", "rr", "boot"};
    private static final String[] TYRE_LABELS = {"FL", "FR", "RL", "RR", "BOOT"};

    private TextView updStatusTxt, updInlinePctTxt, updInlineSizeTxt, carPhotoTxt;
    private ProgressBar updInlineBar;
    private LinearLayout updInlineProgressWrap;
    private Button btnPermNotif, btnPermBt, btnPermBat, btnUpdAction;
    private EditText inpBtFilter, inpDriverName, inpGreeting, inpCarName;
    private EditText inpChargerUrl, inpRadarUrl, inpHomeCoords, inpWorkCoords;
    private EditText inpTpmsMin, inpTpmsMax;

    private SharedPreferences sp;
    private CompanionUpdater updater;
    private String pendingApkUrl = "";
    private String pendingTag = "";
    private String pendingNotes = "";
    private double pendingSizeMb = 0.0;
    private Dialog activeUpdateDialog;
    private boolean didAutoCheck = false;

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final Runnable statusTick = new Runnable() {
        @Override
        public void run() {
            refreshLiveTelemetry();
            uiHandler.postDelayed(this, 1500);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        sp = getSharedPreferences("companion_prefs", Context.MODE_PRIVATE);
        applyUnifiedAccent();
        updater = new CompanionUpdater(this);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            getWindow().setStatusBarColor(C_CANVAS);
            getWindow().setNavigationBarColor(C_CANVAS);
        }

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(C_CANVAS);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFocusableInTouchMode(true);
        int pad = dp(16);
        root.setPadding(pad, dp(36), pad, dp(32));
        scroll.addView(root);

        // ─── BRANDED HERO HEADER ───────────────────────────────────────────
        buildHeroHeader(root);

        // ─── COLLAPSIBLE PERMISSIONS BANNER ────────────────────────────────
        buildPermissionsSection(root);

        // ─── LIVE TELEMETRY & 5-TYRE TREEL PREVIEW ─────────────────────────
        buildTelemetryCard(root);

        // ─── REMOTE CAR CONFIGURATION CARD ─────────────────────────────────
        buildConfigCard(root);

        // ─── DISPLAY, ACCENT, VOICE & PHOTO CARD ───────────────────────────
        buildStyleCard(root);

        // ─── SOFTWARE UPDATES CARD (WITH INLINE DOWNLOAD BAR) ──────────────
        buildUpdateCard(root);

        // ─── MANUAL RELAY CONTROL CARD ─────────────────────────────────────
        buildManualControlCard(root);

        setContentView(scroll);

        // Silent automatic update check on launch (CleanYourTV-style popup if newer release exists)
        if (!didAutoCheck) {
            didAutoCheck = true;
            uiHandler.postDelayed(() -> updater.checkLatest(true, this::onUpdateCheckResult), 900);
        }
    }

    private void buildHeroHeader(LinearLayout root) {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        hlp.setMargins(0, 0, 0, dp(14));
        header.setLayoutParams(hlp);

        // Custom vector logo badge
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.ic_launcher_foreground);
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        logo.setPadding(dp(2), dp(2), dp(2), dp(2));
        logo.setBackground(roundRect(Color.parseColor("#0A171F"), Color.parseColor("#233C4B"), 13));
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(dp(46), dp(46));
        logo.setLayoutParams(llp);
        header.addView(logo);

        // Title + Version Pill + Subtitle
        LinearLayout titleStack = new LinearLayout(this);
        titleStack.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tlp.setMargins(dp(12), 0, dp(8), 0);
        titleStack.setLayoutParams(tlp);

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView appName = new TextView(this);
        appName.setText("Cockpit Companion");
        appName.setTextColor(C_TEXT_PRI);
        appName.setTextSize(18.5f);
        appName.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        appName.setSingleLine(true);
        appName.setEllipsize(TextUtils.TruncateAt.END);
        titleRow.addView(appName);

        TextView verPill = new TextView(this);
        verPill.setText(updater.getCurrentVersion());
        verPill.setTextColor(C_BRONZE);
        verPill.setTextSize(10f);
        verPill.setTypeface(Typeface.DEFAULT_BOLD);
        verPill.setPadding(dp(6), dp(2), dp(6), dp(2));
        verPill.setBackground(roundRect(C_BRONZE_SOFT, C_ACCENT_BDR, 999));
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        vlp.setMargins(dp(7), 0, 0, 0);
        verPill.setLayoutParams(vlp);
        titleRow.addView(verPill);
        titleStack.addView(titleRow);

        TextView subtitle = new TextView(this);
        subtitle.setText("Wireless Relay Hub for Car Cockpit");
        subtitle.setTextColor(C_TEXT_SEC);
        subtitle.setTextSize(12f);
        subtitle.setPadding(0, dp(2), 0, 0);
        titleStack.addView(subtitle);
        header.addView(titleStack);

        // Live Status Pill
        heroStatusPill = new LinearLayout(this);
        heroStatusPill.setOrientation(LinearLayout.HORIZONTAL);
        heroStatusPill.setGravity(Gravity.CENTER_VERTICAL);
        heroStatusPill.setPadding(dp(9), dp(5), dp(9), dp(5));
        heroStatusPill.setBackground(roundRect(C_ELEVATED, C_BORDER, 999));

        heroStatusDot = new View(this);
        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(C_TEXT_SEC);
        heroStatusDot.setBackground(dotBg);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(7), dp(7));
        dlp.setMargins(0, 0, dp(6), 0);
        heroStatusDot.setLayoutParams(dlp);
        heroStatusPill.addView(heroStatusDot);

        heroStatusTxt = new TextView(this);
        heroStatusTxt.setText("Standby");
        heroStatusTxt.setTextColor(C_TEXT_SEC);
        heroStatusTxt.setTextSize(11f);
        heroStatusTxt.setTypeface(Typeface.DEFAULT_BOLD);
        heroStatusPill.addView(heroStatusTxt);

        header.addView(heroStatusPill);
        root.addView(header);
    }

    private void buildPermissionsSection(LinearLayout root) {
        // Collapsed single emerald bar (shown when all 3 granted)
        permCollapsedBar = new LinearLayout(this);
        permCollapsedBar.setOrientation(LinearLayout.HORIZONTAL);
        permCollapsedBar.setGravity(Gravity.CENTER_VERTICAL);
        permCollapsedBar.setPadding(dp(14), dp(11), dp(14), dp(11));
        permCollapsedBar.setBackground(roundRect(C_EMERALD_SOFT, C_EMERALD_BDR, 12));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.setMargins(0, 0, 0, dp(12));
        permCollapsedBar.setLayoutParams(clp);

        permCollapsedTxt = new TextView(this);
        permCollapsedTxt.setText("✓  All 3 Permissions Active · Tap to inspect");
        permCollapsedTxt.setTextColor(C_EMERALD);
        permCollapsedTxt.setTextSize(12.5f);
        permCollapsedTxt.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        permCollapsedTxt.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        permCollapsedBar.addView(permCollapsedTxt);

        TextView chev = new TextView(this);
        chev.setText("▾");
        chev.setTextColor(C_EMERALD);
        chev.setTextSize(13f);
        permCollapsedBar.addView(chev);

        permCollapsedBar.setOnClickListener(v -> {
            permExpandedManual = !permExpandedManual;
            refreshPermissionBadges();
        });
        root.addView(permCollapsedBar);

        // Expanded permissions card
        permExpandedList = makeCard(root, "PERMISSIONS CHECKLIST");
        btnPermNotif = makeBtn("Enable Song Sync (Notification Access)", C_ELEVATED, C_TEXT_PRI, v -> {
            try { startActivity(new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")); } catch (Exception ignored) {}
        });
        btnPermBt = makeBtn("Allow Bluetooth, Location & Notifications", C_ELEVATED, C_TEXT_PRI, v -> requestAllPerms());
        btnPermBat = makeBtn("Allow Background (Battery Exemption)", C_ELEVATED, C_TEXT_PRI, v -> requestBatteryExempt());
        permExpandedList.addView(btnPermNotif);
        permExpandedList.addView(btnPermBt);
        permExpandedList.addView(btnPermBat);
    }

    private void buildTelemetryCard(LinearLayout root) {
        LinearLayout card = makeCard(root, "LIVE TELEMETRY");

        // 2x2 Status Pill Grid
        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        pillTboxVal = addTelemetryPill(row1, "TBox Link (Tap for IP)", "Standby", true);
        ((View) pillTboxVal.getParent()).setOnClickListener(v -> showTboxDiagDialog());
        pillMediaVal = addTelemetryPill(row1, "Media", "No audio", false);
        card.addView(row1);

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams r2p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        r2p.setMargins(0, dp(6), 0, 0);
        row2.setLayoutParams(r2p);
        pillCloudVal = addTelemetryPill(row2, "Cloud & Radar", "Standby", true);
        pillTreelVal = addTelemetryPill(row2, "Treel BLE", "0/5 tyres", false);
        card.addView(row2);

        // 5-Tyre Treel TPMS Strip
        TextView tpmsLbl = new TextView(this);
        tpmsLbl.setText("TREEL 5-TYRE LIVE PREVIEW · TAP ANY TYRE TO SWAP");
        tpmsLbl.setTextColor(C_TEXT_MUTED);
        tpmsLbl.setTextSize(10f);
        tpmsLbl.setTypeface(Typeface.DEFAULT_BOLD);
        tpmsLbl.setLetterSpacing(0.08f);
        tpmsLbl.setPadding(0, dp(12), 0, dp(6));
        card.addView(tpmsLbl);

        LinearLayout tyreRow = new LinearLayout(this);
        tyreRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < 5; i++) {
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER);
            cell.setPadding(dp(4), dp(8), dp(4), dp(8));
            cell.setBackground(roundRect(C_ELEVATED, C_BORDER, 10));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(i == 0 ? 0 : dp(4), 0, 0, 0);
            cell.setLayoutParams(lp);

            TextView pos = new TextView(this);
            pos.setText(TYRE_LABELS[i]);
            pos.setTextColor(C_TEXT_SEC);
            pos.setTextSize(9.5f);
            pos.setTypeface(Typeface.DEFAULT_BOLD);
            cell.addView(pos);

            TextView psi = new TextView(this);
            psi.setText("--");
            psi.setTextColor(C_TEXT_MUTED);
            psi.setTextSize(13.5f);
            psi.setTypeface(Typeface.DEFAULT_BOLD);
            psi.setPadding(0, dp(2), 0, dp(1));
            cell.addView(psi);

            TextView temp = new TextView(this);
            temp.setText("--°");
            temp.setTextColor(C_TEXT_MUTED);
            temp.setTextSize(10f);
            cell.addView(temp);

            final int slotIdx = i;
            cell.setClickable(true);
            cell.setOnClickListener(v -> {
                JSONObject snap = CompanionRelayService.liveTreelSnapshot;
                JSONObject cur = snap != null ? snap.optJSONObject(TYRE_KEYS[slotIdx]) : null;
                if (cur == null || !cur.has("mac")) {
                    Toast.makeText(this, "No sensor detected in " + TYRE_LABELS[slotIdx] + " yet", Toast.LENGTH_SHORT).show();
                    return;
                }
                String mac = cur.optString("mac", "");
                int curPsi = cur.optInt("psi", 0);
                String[] wheelNames = {"Front Left (FL)", "Front Right (FR)", "Rear Left (RL)", "Rear Right (RR)", "Spare / Boot (BOOT)"};
                showObsidianSelectDialog("Move " + curPsi + " PSI Sensor To:", wheelNames, null, slotIdx, picked -> {
                    CompanionRelayService.assignTreelSlot(mac, TYRE_KEYS[picked]);
                    refreshLiveTelemetry();
                    Toast.makeText(this, "Moved " + curPsi + " PSI sensor → " + TYRE_LABELS[picked], Toast.LENGTH_SHORT).show();
                });
            });
            tyreCells[i] = cell;
            tyrePsiTxt[i] = psi;
            tyreTempTxt[i] = temp;
            tyreRow.addView(cell);
        }
        card.addView(tyreRow);
    }

    private TextView addTelemetryPill(LinearLayout row, String label, String initVal, boolean marginRight) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(11), dp(9), dp(11), dp(9));
        box.setBackground(roundRect(C_ELEVATED, C_BORDER, 10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        if (marginRight) lp.setMargins(0, 0, dp(6), 0);
        box.setLayoutParams(lp);

        TextView k = new TextView(this);
        k.setText(label);
        k.setTextColor(C_TEXT_SEC);
        k.setTextSize(10.5f);
        box.addView(k);

        TextView v = new TextView(this);
        v.setText(initVal);
        v.setTextColor(C_TEXT_PRI);
        v.setTextSize(12.5f);
        v.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        v.setSingleLine(true);
        v.setEllipsize(TextUtils.TruncateAt.END);
        v.setPadding(0, dp(2), 0, 0);
        box.addView(v);

        row.addView(box);
        return v;
    }

    private void showTboxDiagDialog() {
        if (isFinishing() || isDestroyed()) return;
        Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(18), dp(18), dp(18), dp(16));
        card.setBackground(roundRect(C_DIALOG, C_BORDER_DLG, 20));

        TextView title = new TextView(this);
        title.setText("TBox Link Diagnostics");
        title.setTextColor(C_TEXT_PRI);
        title.setTextSize(16f);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        card.addView(title);

        TextView info = new TextView(this);
        info.setText("Status: " + CompanionRelayService.liveStatus + "\nProbe: " + CompanionRelayService.liveNetDiag);
        info.setTextColor(C_TEXT_SEC);
        info.setTextSize(12f);
        info.setPadding(0, dp(8), 0, dp(12));
        card.addView(info);

        EditText inpIp = makeLabeledInput(card, "MANUAL TBOX IP (OPTIONAL)", "e.g. 192.168.50.1 (blank = Auto)", sp.getString("manual_tbox_ip", ""), InputType.TYPE_CLASS_TEXT);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button btnAuto = makeBtn("Auto", C_ELEVATED, C_TEXT_PRI, v -> {
            sp.edit().remove("manual_tbox_ip").apply();
            CompanionRelayService.notifyConfigChanged();
            Toast.makeText(this, "Switched to Auto discovery", Toast.LENGTH_SHORT).show();
            dlg.dismiss();
        });
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, dp(42), 1f);
        lp1.setMargins(0, dp(6), dp(8), 0);
        btnAuto.setLayoutParams(lp1);

        Button btnSave = makePrimaryBtn("Save IP", v -> {
            sp.edit().putString("manual_tbox_ip", inpIp.getText().toString().trim()).apply();
            CompanionRelayService.notifyConfigChanged();
            Toast.makeText(this, "Saved TBox IP · Probing...", Toast.LENGTH_SHORT).show();
            dlg.dismiss();
        });
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0, dp(42), 1.4f);
        lp2.setMargins(0, dp(6), 0, 0);
        btnSave.setLayoutParams(lp2);

        row.addView(btnAuto);
        row.addView(btnSave);
        card.addView(row);

        dlg.setContentView(card);
        configureDialogWindow(dlg);
        dlg.show();
    }

    private void buildConfigCard(LinearLayout root) {
        LinearLayout card = makeCard(root, "REMOTE CAR CONFIGURATION");

        inpDriverName = makeLabeledInput(card, "DRIVER NAME", "e.g. Driver", sp.getString("driver_name", ""), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        inpGreeting = makeLabeledInput(card, "WELCOME MESSAGE", "All systems ready. Let's drive!", sp.getString("greeting_line", "All systems ready. Let's drive!"), InputType.TYPE_CLASS_TEXT);
        inpCarName = makeLabeledInput(card, "CAR NAME", "Nexon EV Max", sp.getString("car_name", "Nexon EV Max"), InputType.TYPE_CLASS_TEXT);
        inpBtFilter = makeLabeledInput(card, "CAR BLUETOOTH KEYWORDS", "AutoKit,TBox,Carlinkit,Nexon,ConnectNext", sp.getString("bt_filter", "AutoKit,TBox,Carlinkit,Nexon,Tata,Harman,ConnectNext"), InputType.TYPE_CLASS_TEXT);
        inpChargerUrl = makeLabeledInput(card, "SOCIETY / HOME CHARGER URL", "https://...", sp.getString("charger_url", ""), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        inpRadarUrl = makeLabeledInput(card, "EV RADAR URL (OPTIONAL — OSM AUTO-WORKS)", "https://... (leave blank for native OSM Radar)", sp.getString("radar_url", ""), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);

        // Home GPS + Capture button
        inpHomeCoords = makeLabeledInput(card, "HOME GPS COORDINATES", "lat, lng", sp.getString("home_coords", ""), InputType.TYPE_CLASS_TEXT);
        card.addView(makeBtn("Use Current Phone GPS as Home", C_ELEVATED, C_BRONZE, v -> fillCurrentGps(inpHomeCoords, "Home")));

        // Work GPS + Capture button
        inpWorkCoords = makeLabeledInput(card, "WORK GPS COORDINATES", "lat, lng", sp.getString("work_coords", ""), InputType.TYPE_CLASS_TEXT);
        card.addView(makeBtn("Use Current Phone GPS as Work", C_ELEVATED, C_BRONZE, v -> fillCurrentGps(inpWorkCoords, "Work")));

        // 2-column TPMS Min / Max PSI row with micro-labels
        LinearLayout tpmsRow = new LinearLayout(this);
        tpmsRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tlp.setMargins(0, dp(4), 0, dp(4));
        tpmsRow.setLayoutParams(tlp);

        LinearLayout minCol = new LinearLayout(this);
        minCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams col1 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        col1.setMargins(0, 0, dp(6), 0);
        minCol.setLayoutParams(col1);
        inpTpmsMin = makeLabeledInput(minCol, "TPMS MIN PSI", "32", String.valueOf(sp.getInt("tpms_min", 32)), InputType.TYPE_CLASS_NUMBER);
        tpmsRow.addView(minCol);

        LinearLayout maxCol = new LinearLayout(this);
        maxCol.setOrientation(LinearLayout.VERTICAL);
        maxCol.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        inpTpmsMax = makeLabeledInput(maxCol, "TPMS MAX PSI", "38", String.valueOf(sp.getInt("tpms_max", 38)), InputType.TYPE_CLASS_NUMBER);
        tpmsRow.addView(maxCol);
        card.addView(tpmsRow);

        // Save & Push CTA
        card.addView(makePrimaryBtn("Save & Push to Car Cockpit", v -> {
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
            Toast.makeText(this, "Saved ✓ Auto-syncing to Car Cockpit", Toast.LENGTH_SHORT).show();
        }));
    }

    private void buildStyleCard(LinearLayout root) {
        LinearLayout card = makeCard(root, "CAR DISPLAY, ACCENT & VOICE");
        int[] accentSwatches = new int[]{
                Color.parseColor("#C89B54"),
                Color.parseColor("#2DD4BF"),
                Color.parseColor("#94A3B8"),
                Color.parseColor("#E05A5A"),
                Color.parseColor("#34D399")
        };
        addObsidianDropdownRow(card, "Car Accent Color", "accent_mode",
                new String[]{"bronze", "teal", "silver", "crimson", "emerald"},
                new String[]{"Starlight Bronze", "EV Teal", "Platinum Silver", "Crimson Sport", "Eco Emerald"},
                accentSwatches);
        addObsidianDropdownRow(card, "Voice Assistant", "voice_mode",
                new String[]{"clara", "meera", "jarvis", "rohan"},
                new String[]{"Clara (Warm)", "Meera (Indian EN)", "Jarvis (Deep)", "Rohan (Crisp)"},
                null);
        addObsidianDropdownRow(card, "Spoken Welcome Wishes", "spoken_wishes",
                new String[]{"off", "on"},
                new String[]{"Time-Neutral (Welcome)", "Morning / Afternoon / Evening"},
                null);
        addObsidianDropdownRow(card, "Theme Mode", "theme_mode",
                new String[]{"auto", "dark", "light"},
                new String[]{"Auto (Time)", "Night Obsidian", "Daylight"},
                null);
        addObsidianDropdownRow(card, "Surface Style", "glass_mode",
                new String[]{"off", "on"},
                new String[]{"Solid Matte (Fastest)", "Frosted Glass"},
                null);
        addObsidianDropdownRow(card, "Car Headlights", "headlights_mode",
                new String[]{"auto", "on", "off"},
                new String[]{"Auto (Night)", "Always On", "Off"},
                null);
        addObsidianDropdownRow(card, "RAM Button", "ram_mode",
                new String[]{"list", "onetap"},
                new String[]{"Interactive List", "1-Tap Clean"},
                null);

        carPhotoTxt = new TextView(this);
        carPhotoTxt.setText(sp.getString("custom_car_b64", "").isEmpty()
                ? "Car Photo: Default Nexon EV Max Jet"
                : "Car Photo: Custom Photo Synced ✓");
        carPhotoTxt.setTextColor(C_TEXT_SEC);
        carPhotoTxt.setTextSize(12f);
        carPhotoTxt.setPadding(0, dp(8), 0, dp(4));
        card.addView(carPhotoTxt);

        card.addView(makeBtn("Pick Custom Car Photo (Gallery ▸)", C_ELEVATED, C_TEXT_PRI, v -> openGalleryPicker()));
    }

    private void buildUpdateCard(LinearLayout root) {
        LinearLayout card = makeCard(root, "SOFTWARE UPDATES");

        TextView curVer = new TextView(this);
        curVer.setText("Installed: Cockpit Companion " + updater.getCurrentVersion());
        curVer.setTextColor(C_TEXT_PRI);
        curVer.setTextSize(13.5f);
        curVer.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        card.addView(curVer);

        updStatusTxt = new TextView(this);
        updStatusTxt.setText("Checks GitHub Releases automatically on launch");
        updStatusTxt.setTextColor(C_TEXT_SEC);
        updStatusTxt.setTextSize(12f);
        updStatusTxt.setPadding(0, dp(3), 0, dp(8));
        card.addView(updStatusTxt);

        // Inline Live Download Progress Bar (hidden until downloading)
        updInlineProgressWrap = new LinearLayout(this);
        updInlineProgressWrap.setOrientation(LinearLayout.VERTICAL);
        updInlineProgressWrap.setVisibility(View.GONE);
        updInlineProgressWrap.setPadding(0, 0, 0, dp(8));

        updInlineBar = createStyledProgressBar();
        updInlineProgressWrap.addView(updInlineBar);

        LinearLayout metaRow = new LinearLayout(this);
        metaRow.setOrientation(LinearLayout.HORIZONTAL);
        metaRow.setPadding(0, dp(5), 0, 0);
        updInlineSizeTxt = new TextView(this);
        updInlineSizeTxt.setText("0.0 MB / 0.0 MB");
        updInlineSizeTxt.setTextColor(C_TEXT_SEC);
        updInlineSizeTxt.setTextSize(11.5f);
        updInlineSizeTxt.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        metaRow.addView(updInlineSizeTxt);

        updInlinePctTxt = new TextView(this);
        updInlinePctTxt.setText("0%");
        updInlinePctTxt.setTextColor(C_EMERALD);
        updInlinePctTxt.setTextSize(11.5f);
        updInlinePctTxt.setTypeface(Typeface.DEFAULT_BOLD);
        metaRow.addView(updInlinePctTxt);
        updInlineProgressWrap.addView(metaRow);
        card.addView(updInlineProgressWrap);

        btnUpdAction = makeBtn("Check for Updates", C_ELEVATED, C_BRONZE, v -> {
            if (!pendingApkUrl.isEmpty()) {
                showUpdateAvailableDialog(pendingTag, pendingNotes, pendingSizeMb, pendingApkUrl);
            } else {
                updStatusTxt.setText("Checking GitHub Releases...");
                updater.checkLatest(false, this::onUpdateCheckResult);
            }
        });
        card.addView(btnUpdAction);
    }

    private void buildManualControlCard(LinearLayout root) {
        LinearLayout card = makeCard(root, "MANUAL RELAY CONTROL");
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);

        Button btnStart = makeBtn("Start Relay", C_ELEVATED, C_EMERALD, v -> {
            Intent svc = new Intent(this, CompanionRelayService.class);
            svc.setAction(CompanionRelayService.ACTION_START);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(svc);
            else startService(svc);
        });
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp1.setMargins(0, dp(2), dp(6), dp(2));
        btnStart.setLayoutParams(lp1);

        Button btnStop = makeBtn("Stop Relay", C_ELEVATED, C_TEXT_SEC, v -> {
            Intent svc = new Intent(this, CompanionRelayService.class);
            svc.setAction(CompanionRelayService.ACTION_STOP);
            startService(svc);
        });
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp2.setMargins(0, dp(2), 0, dp(2));
        btnStop.setLayoutParams(lp2);

        row.addView(btnStart);
        row.addView(btnStop);
        card.addView(row);
    }

    // ─── CLEAN-YOUR-TV-STYLE UPDATE POPUP & LIVE DOWNLOAD MODAL ────────────

    private void onUpdateCheckResult(boolean hasUpd, String tag, String notes, double sizeMb, String apkUrl, String statusMsg, boolean silent) {
        if (updStatusTxt != null) updStatusTxt.setText(statusMsg);
        if (hasUpd && apkUrl != null && !apkUrl.isEmpty()) {
            pendingApkUrl = apkUrl;
            pendingTag = tag;
            pendingNotes = notes;
            pendingSizeMb = sizeMb;
            if (btnUpdAction != null) btnUpdAction.setText("Update Ready · " + tag);
            if (!silent || !updater.isTagDismissed(tag)) {
                showUpdateAvailableDialog(tag, notes, sizeMb, apkUrl);
            }
        } else {
            pendingApkUrl = "";
            pendingTag = "";
            if (btnUpdAction != null) btnUpdAction.setText("Check for Updates");
            if (!silent) Toast.makeText(this, statusMsg, Toast.LENGTH_SHORT).show();
        }
    }

    private void showUpdateAvailableDialog(String tag, String notes, double sizeMb, String apkUrl) {
        if (isFinishing() || isDestroyed()) return;
        dismissActiveDialog();

        Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dlg.setCancelable(true);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(20), dp(20), dp(18));
        box.setBackground(roundRect(C_DIALOG, C_BORDER_DLG, 20));

        // NEW UPDATE badge + size
        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView badge = new TextView(this);
        badge.setText("NEW UPDATE");
        badge.setTextColor(C_BRONZE);
        badge.setTextSize(10f);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setLetterSpacing(0.08f);
        badge.setPadding(dp(8), dp(3), dp(8), dp(3));
        badge.setBackground(roundRect(C_BRONZE_SOFT, C_ACCENT_BDR, 999));
        topRow.addView(badge);

        if (sizeMb > 0.05) {
            TextView sz = new TextView(this);
            sz.setText(String.format(Locale.US, "%.1f MB APK", sizeMb));
            sz.setTextColor(C_TEXT_SEC);
            sz.setTextSize(11f);
            sz.setPadding(dp(10), 0, 0, 0);
            topRow.addView(sz);
        }
        box.addView(topRow);

        TextView title = new TextView(this);
        title.setText(updater.getCurrentVersion() + "  →  " + tag);
        title.setTextColor(C_TEXT_PRI);
        title.setTextSize(20f);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        title.setPadding(0, dp(10), 0, dp(4));
        box.addView(title);

        TextView sub = new TextView(this);
        sub.setText("Cockpit Companion update is ready to download and install.");
        sub.setTextColor(C_TEXT_SEC);
        sub.setTextSize(12.5f);
        sub.setPadding(0, 0, 0, dp(12));
        box.addView(sub);

        // Scrollable release notes well (capped height)
        ScrollView notesScroll = new ScrollView(this);
        notesScroll.setBackground(roundRect(Color.parseColor("#090C12"), Color.parseColor("#1E2430"), 12));
        notesScroll.setPadding(dp(12), dp(10), dp(12), dp(10));
        TextView notesTv = new TextView(this);
        notesTv.setText(notes != null && !notes.isEmpty() ? notes : "• Latest UI polish and sync upgrades.");
        notesTv.setTextColor(Color.parseColor("#CBD5E1"));
        notesTv.setTextSize(12f);
        notesTv.setLineSpacing(dp(3), 1f);
        notesScroll.addView(notesTv);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(148));
        notesScroll.setLayoutParams(slp);
        box.addView(notesScroll);

        // Action row: Later + Download & Install
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        alp.setMargins(0, dp(16), 0, 0);
        actions.setLayoutParams(alp);

        Button btnLater = makeBtn("Later", C_ELEVATED, C_TEXT_PRI, v -> {
            updater.markTagDismissed(tag);
            dlg.dismiss();
        });
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(0, dp(44), 1f);
        llp.setMargins(0, 0, dp(8), 0);
        btnLater.setLayoutParams(llp);

        Button btnDl = makePrimaryBtn("Download & Install", v -> {
            dlg.dismiss();
            startDownloadWithModal(apkUrl, tag);
        });
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(0, dp(44), 1.5f);
        btnDl.setLayoutParams(dlp);

        actions.addView(btnLater);
        actions.addView(btnDl);
        box.addView(actions);

        dlg.setContentView(box);
        configureDialogWindow(dlg);
        activeUpdateDialog = dlg;
        dlg.show();
    }

    private void startDownloadWithModal(String apkUrl, String tag) {
        if (isFinishing() || isDestroyed()) return;
        dismissActiveDialog();

        Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dlg.setCancelable(false);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(20), dp(20), dp(18));
        box.setBackground(roundRect(C_DIALOG, C_BORDER_DLG, 20));

        TextView kicker = new TextView(this);
        kicker.setText("DOWNLOADING UPDATE");
        kicker.setTextColor(C_EMERALD);
        kicker.setTextSize(10f);
        kicker.setTypeface(Typeface.DEFAULT_BOLD);
        kicker.setLetterSpacing(0.08f);
        box.addView(kicker);

        TextView stageTv = new TextView(this);
        stageTv.setText("Connecting to GitHub Releases...");
        stageTv.setTextColor(C_TEXT_PRI);
        stageTv.setTextSize(15f);
        stageTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        stageTv.setPadding(0, dp(8), 0, dp(14));
        box.addView(stageTv);

        ProgressBar modalBar = createStyledProgressBar();
        box.addView(modalBar);

        LinearLayout metrics = new LinearLayout(this);
        metrics.setOrientation(LinearLayout.HORIZONTAL);
        metrics.setPadding(0, dp(8), 0, dp(14));
        TextView mbTv = new TextView(this);
        mbTv.setText("0.00 MB");
        mbTv.setTextColor(C_TEXT_SEC);
        mbTv.setTextSize(12f);
        mbTv.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        metrics.addView(mbTv);

        TextView pctTv = new TextView(this);
        pctTv.setText("0%");
        pctTv.setTextColor(C_EMERALD);
        pctTv.setTextSize(12.5f);
        pctTv.setTypeface(Typeface.DEFAULT_BOLD);
        metrics.addView(pctTv);
        box.addView(metrics);

        Button btnCancel = makeBtn("Cancel", C_ELEVATED, C_TEXT_PRI, v -> {
            updater.cancelDownload();
            dlg.dismiss();
            if (updInlineProgressWrap != null) updInlineProgressWrap.setVisibility(View.GONE);
            if (updStatusTxt != null) updStatusTxt.setText("Download cancelled");
        });
        box.addView(btnCancel);

        dlg.setContentView(box);
        configureDialogWindow(dlg);
        activeUpdateDialog = dlg;
        dlg.show();

        if (updInlineProgressWrap != null) updInlineProgressWrap.setVisibility(View.VISIBLE);

        updater.downloadAndInstall(apkUrl, tag, new CompanionUpdater.ProgressCallback() {
            @Override
            public void onProgress(int pct, double dlMb, double totalMb, boolean indeterminate, String stage) {
                stageTv.setText(stage);
                modalBar.setIndeterminate(indeterminate);
                if (updInlineBar != null) updInlineBar.setIndeterminate(indeterminate);
                if (!indeterminate) {
                    modalBar.setProgress(pct);
                    if (updInlineBar != null) updInlineBar.setProgress(pct);
                }
                String szStr = totalMb > 0.01
                        ? String.format(Locale.US, "%.2f MB / %.2f MB", dlMb, totalMb)
                        : String.format(Locale.US, "%.2f MB", dlMb);
                String pctStr = indeterminate ? "..." : (pct + "%");
                mbTv.setText(szStr);
                pctTv.setText(pctStr);
                if (updInlineSizeTxt != null) updInlineSizeTxt.setText(szStr);
                if (updInlinePctTxt != null) updInlinePctTxt.setText(pctStr);
                if (updStatusTxt != null) updStatusTxt.setText(stage);
            }

            @Override
            public void onComplete(boolean success, String message) {
                if (updStatusTxt != null) updStatusTxt.setText(message);
                if (updInlineProgressWrap != null) updInlineProgressWrap.setVisibility(View.GONE);
                if (dlg.isShowing()) dlg.dismiss();
                if (!success) {
                    Toast.makeText(CompanionActivity.this, message, Toast.LENGTH_LONG).show();
                }
            }
        });
    }

    private ProgressBar createStyledProgressBar() {
        ProgressBar pb = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        pb.setMax(100);
        pb.setProgress(0);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(C_TRACK);
        bg.setCornerRadius(dp(999));

        GradientDrawable fill = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT, new int[]{C_BRONZE, C_EMERALD});
        fill.setCornerRadius(dp(999));
        ClipDrawable clip = new ClipDrawable(fill, Gravity.START, ClipDrawable.HORIZONTAL);

        LayerDrawable layers = new LayerDrawable(new Drawable[]{bg, clip});
        layers.setId(0, android.R.id.background);
        layers.setId(1, android.R.id.progress);
        pb.setProgressDrawable(layers);
        pb.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(8)));
        return pb;
    }

    private void configureDialogWindow(Dialog dlg) {
        Window w = dlg.getWindow();
        if (w == null) return;
        w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int width = Math.min((int) (dm.widthPixels * 0.92f), dp(400));
        w.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT);
        w.setGravity(Gravity.CENTER);
    }

    private void dismissActiveDialog() {
        if (activeUpdateDialog != null && activeUpdateDialog.isShowing()) {
            try { activeUpdateDialog.dismiss(); } catch (Exception ignored) {}
        }
        activeUpdateDialog = null;
    }

    // ─── LIVE TELEMETRY & 5-TYRE REFRESH ───────────────────────────────────

    private void refreshLiveTelemetry() {
        String tbox = CompanionRelayService.liveTboxPill;
        boolean connected = tbox != null && tbox.contains(".");
        boolean searching = CompanionRelayService.isRunning && !connected;

        if (heroStatusPill != null && heroStatusTxt != null && heroStatusDot != null) {
            GradientDrawable dot = new GradientDrawable();
            dot.setShape(GradientDrawable.OVAL);
            if (connected) {
                dot.setColor(C_EMERALD);
                heroStatusPill.setBackground(roundRect(C_EMERALD_SOFT, C_EMERALD_BDR, 999));
                heroStatusTxt.setText("Connected");
                heroStatusTxt.setTextColor(C_EMERALD);
            } else if (searching) {
                dot.setColor(C_BRONZE);
                heroStatusPill.setBackground(roundRect(C_BRONZE_SOFT, C_ACCENT_BDR, 999));
                heroStatusTxt.setText("Searching");
                heroStatusTxt.setTextColor(C_BRONZE);
            } else {
                dot.setColor(C_TEXT_SEC);
                heroStatusPill.setBackground(roundRect(C_ELEVATED, C_BORDER, 999));
                heroStatusTxt.setText("Standby");
                heroStatusTxt.setTextColor(C_TEXT_SEC);
            }
            heroStatusDot.setBackground(dot);
        }

        if (pillTboxVal != null) pillTboxVal.setText(tbox);
        if (pillMediaVal != null) pillMediaVal.setText(CompanionRelayService.liveSongPill);
        if (pillCloudVal != null) pillCloudVal.setText(CompanionRelayService.liveCloudPill + " · " + CompanionRelayService.liveRadarPill);
        if (pillTreelVal != null) pillTreelVal.setText(CompanionRelayService.liveTreelPill);

        JSONObject snap = CompanionRelayService.liveTreelSnapshot;
        int minPsi = sp.getInt("tpms_min", 32);
        int maxPsi = sp.getInt("tpms_max", 38);
        for (int i = 0; i < 5; i++) {
            JSONObject t = snap != null ? snap.optJSONObject(TYRE_KEYS[i]) : null;
            if (t != null && t.has("psi")) {
                int psi = t.optInt("psi", 0);
                int temp = t.optInt("temp", 0);
                boolean warn = psi < minPsi || psi > maxPsi;
                tyrePsiTxt[i].setText(psi + "");
                tyrePsiTxt[i].setTextColor(warn ? C_DANGER : C_TEXT_PRI);
                tyreTempTxt[i].setText(temp > 0 ? (temp + "°C") : "--");
                tyreTempTxt[i].setTextColor(C_TEXT_SEC);
                tyreCells[i].setBackground(roundRect(warn ? C_DANGER_SOFT : C_ELEVATED, warn ? C_DANGER : C_EMERALD_BDR, 10));
            } else {
                tyrePsiTxt[i].setText("--");
                tyrePsiTxt[i].setTextColor(C_TEXT_MUTED);
                tyreTempTxt[i].setText("--°");
                tyreTempTxt[i].setTextColor(C_TEXT_MUTED);
                tyreCells[i].setBackground(roundRect(C_ELEVATED, C_BORDER, 10));
            }
        }
    }

    private void refreshPermissionBadges() {
        boolean hasNotif = isNotificationListenerEnabled();
        stylePermBtn(btnPermNotif, hasNotif, "Song Sync (Notification Access)");

        boolean hasLoc = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        boolean hasBt = Build.VERSION.SDK_INT < 31 || (
                checkSelfPermission("android.permission.BLUETOOTH_CONNECT") == PackageManager.PERMISSION_GRANTED
                        && checkSelfPermission("android.permission.BLUETOOTH_SCAN") == PackageManager.PERMISSION_GRANTED);
        boolean btOk = hasLoc && hasBt;
        stylePermBtn(btnPermBt, btOk, "Bluetooth, Location & Notifications");

        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        boolean hasBat = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        stylePermBtn(btnPermBat, hasBat, "Background Battery Exemption");

        boolean allGranted = hasNotif && btOk && hasBat;
        if (permCollapsedBar != null && permExpandedList != null) {
            if (allGranted) {
                permCollapsedBar.setVisibility(View.VISIBLE);
                permExpandedList.setVisibility(permExpandedManual ? View.VISIBLE : View.GONE);
            } else {
                permCollapsedBar.setVisibility(View.GONE);
                permExpandedList.setVisibility(View.VISIBLE);
            }
        }
    }

    private void stylePermBtn(Button b, boolean granted, String label) {
        if (b == null) return;
        if (granted) {
            b.setText("✓  " + label + " — Granted");
            b.setTextColor(C_EMERALD);
            b.setBackground(roundRect(C_EMERALD_SOFT, C_EMERALD_BDR, 11));
        } else {
            b.setText("Enable " + label);
            b.setTextColor(C_TEXT_PRI);
            b.setBackground(roundRect(C_ELEVATED, C_BORDER, 11));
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

    private void openGalleryPicker() {
        try {
            Intent pick = new Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI);
            pick.setType("image/*");
            startActivityForResult(pick, REQ_PICK_CAR);
        } catch (Exception e) {
            try {
                Intent fallback = new Intent(Intent.ACTION_GET_CONTENT);
                fallback.setType("image/*");
                startActivityForResult(Intent.createChooser(fallback, "Select Car Photo"), REQ_PICK_CAR);
            } catch (Exception ignored) {}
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

    private GradientDrawable circleSwatch(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        d.setStroke(dp(1), Color.parseColor("#44FFFFFF"));
        return d;
    }

    private void addObsidianDropdownRow(LinearLayout parent, String title, String key, String[] vals, String[] labels, int[] swatches) {
        String cur = sp.getString(key, vals[0]);
        int idx = 0;
        for (int i = 0; i < vals.length; i++) if (vals[i].equals(cur)) idx = i;
        final int[] curIdx = {idx};

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(13), dp(10), dp(13), dp(10));
        row.setBackground(roundRect(C_ELEVATED, C_BORDER, 11));
        row.setClickable(true);
        row.setFocusable(true);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.setMargins(0, dp(4), 0, dp(4));
        row.setLayoutParams(rlp);

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvLbl = new TextView(this);
        tvLbl.setText(title.toUpperCase(Locale.US));
        tvLbl.setTextColor(C_TEXT_SEC);
        tvLbl.setTextSize(10f);
        tvLbl.setTypeface(Typeface.DEFAULT_BOLD);
        tvLbl.setLetterSpacing(0.06f);
        left.addView(tvLbl);

        LinearLayout valLine = new LinearLayout(this);
        valLine.setOrientation(LinearLayout.HORIZONTAL);
        valLine.setGravity(Gravity.CENTER_VERTICAL);
        valLine.setPadding(0, dp(2), 0, 0);

        final View swatchDot = swatches != null ? new View(this) : null;
        if (swatchDot != null) {
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(10), dp(10));
            slp.setMargins(0, 0, dp(8), 0);
            swatchDot.setLayoutParams(slp);
            swatchDot.setBackground(circleSwatch(swatches[idx]));
            valLine.addView(swatchDot);
        }

        final TextView tvVal = new TextView(this);
        tvVal.setText(labels[idx]);
        tvVal.setTextColor(C_TEXT_PRI);
        tvVal.setTextSize(13.5f);
        tvVal.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        valLine.addView(tvVal);

        left.addView(valLine);
        row.addView(left);

        TextView chev = new TextView(this);
        chev.setText("▾");
        chev.setTextColor(C_TEXT_SEC);
        chev.setTextSize(14f);
        chev.setPadding(dp(8), 0, 0, 0);
        row.addView(chev);

        row.setOnClickListener(v -> showObsidianSelectDialog(title, labels, swatches, curIdx[0], picked -> {
            curIdx[0] = picked;
            tvVal.setText(labels[picked]);
            if (swatchDot != null && swatches != null) swatchDot.setBackground(circleSwatch(swatches[picked]));
            sp.edit().putString(key, vals[picked]).putLong("config_ver", sp.getLong("config_ver", 0L) + 1L).apply();
            CompanionRelayService.notifyConfigChanged();
            if ("accent_mode".equals(key)) recreate();
        }));
        parent.addView(row);
    }

    private interface SelectCallback { void onPick(int index); }

    private void showObsidianSelectDialog(String title, String[] labels, int[] swatches, int activeIdx, SelectCallback cb) {
        if (isFinishing() || isDestroyed()) return;
        Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dlg.setCancelable(true);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(18), dp(18), dp(18), dp(14));
        card.setBackground(roundRect(C_DIALOG, C_BORDER_DLG, 20));

        TextView tvTitle = new TextView(this);
        tvTitle.setText(title);
        tvTitle.setTextColor(C_TEXT_PRI);
        tvTitle.setTextSize(15.5f);
        tvTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tvTitle.setPadding(dp(2), 0, 0, dp(12));
        card.addView(tvTitle);

        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            boolean active = (i == activeIdx);
            LinearLayout opt = new LinearLayout(this);
            opt.setOrientation(LinearLayout.HORIZONTAL);
            opt.setGravity(Gravity.CENTER_VERTICAL);
            opt.setMinimumHeight(dp(46));
            opt.setPadding(dp(14), dp(8), dp(14), dp(8));
            opt.setBackground(active
                    ? roundRect(Color.parseColor("#1B2330"), C_BRONZE, 11)
                    : roundRect(Color.TRANSPARENT, Color.parseColor("#1E2633"), 11));
            opt.setClickable(true);
            opt.setFocusable(true);
            LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            olp.setMargins(0, 0, 0, dp(7));
            opt.setLayoutParams(olp);

            if (swatches != null) {
                View dot = new View(this);
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(10), dp(10));
                dlp.setMargins(0, 0, dp(10), 0);
                dot.setLayoutParams(dlp);
                dot.setBackground(circleSwatch(swatches[i]));
                opt.addView(dot);
            }

            TextView tvOpt = new TextView(this);
            tvOpt.setText(labels[i]);
            tvOpt.setTextColor(active ? C_TEXT_PRI : Color.parseColor("#CBD5E1"));
            tvOpt.setTextSize(13.5f);
            tvOpt.setTypeface(active ? Typeface.create("sans-serif-medium", Typeface.BOLD) : Typeface.DEFAULT);
            tvOpt.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            opt.addView(tvOpt);

            if (active) {
                TextView chk = new TextView(this);
                chk.setText("✓");
                chk.setTextColor(C_BRONZE);
                chk.setTextSize(15f);
                chk.setTypeface(Typeface.DEFAULT_BOLD);
                opt.addView(chk);
            }

            opt.setOnClickListener(v -> {
                if (cb != null) cb.onPick(idx);
                dlg.dismiss();
            });
            card.addView(opt);
        }

        dlg.setContentView(card);
        configureDialogWindow(dlg);
        dlg.show();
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
                    String mime = imgBytes.length > 0 && imgBytes[0] == (byte) 0xFF ? "image/jpeg" : "image/webp";
                    String uri = "data:" + mime + ";base64," + Base64.encodeToString(imgBytes, Base64.NO_WRAP);
                    sp.edit().putString("custom_car_b64", uri).putLong("config_ver", sp.getLong("config_ver", 0L) + 1L).apply();
                    if (carPhotoTxt != null) carPhotoTxt.setText("Car Photo: Custom Photo Synced ✓");
                    CompanionRelayService.notifyConfigChanged();
                    Toast.makeText(this, "Car photo saved ✓ Auto-syncing to TBox", Toast.LENGTH_SHORT).show();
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
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.NEARBY_WIFI_DEVICES") != PackageManager.PERMISSION_GRANTED) {
            req.add("android.permission.NEARBY_WIFI_DEVICES");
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

    // ─── REUSABLE CLEAN-YOUR-TV UI BUILDERS ────────────────────────────────

    private LinearLayout makeCard(LinearLayout parent, String sectionTitle) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(14), dp(14), dp(14));
        card.setBackground(roundRect(C_CARD, C_BORDER, 16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dp(12));
        card.setLayoutParams(lp);

        if (sectionTitle != null && !sectionTitle.isEmpty()) {
            TextView tv = new TextView(this);
            tv.setText(sectionTitle);
            tv.setTextColor(C_BRONZE);
            tv.setTextSize(10.5f);
            tv.setTypeface(Typeface.DEFAULT_BOLD);
            tv.setLetterSpacing(0.09f);
            tv.setPadding(0, 0, 0, dp(10));
            card.addView(tv);
        }
        parent.addView(card);
        return card;
    }

    private EditText makeLabeledInput(LinearLayout parent, String label, String hint, String value, int inputType) {
        TextView lbl = new TextView(this);
        lbl.setText(label);
        lbl.setTextColor(C_TEXT_SEC);
        lbl.setTextSize(10.5f);
        lbl.setTypeface(Typeface.DEFAULT_BOLD);
        lbl.setLetterSpacing(0.06f);
        lbl.setPadding(dp(2), dp(4), 0, dp(4));
        parent.addView(lbl);

        EditText et = new EditText(this);
        et.setHint(hint);
        et.setHintTextColor(C_TEXT_MUTED);
        et.setText(value);
        et.setTextColor(C_TEXT_PRI);
        et.setTextSize(13.5f);
        et.setInputType(inputType);
        et.setSingleLine(true);
        et.setPadding(dp(12), dp(10), dp(12), dp(10));
        et.setBackground(roundRect(C_ELEVATED, C_BORDER, 10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dp(6));
        parent.addView(et, lp);
        return et;
    }

    private Button makeBtn(String label, int bgColor, int fgColor, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(fgColor);
        b.setTextSize(13f);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setBackground(roundRect(bgColor, C_BORDER, 11));
        b.setMinimumHeight(dp(42));
        b.setPadding(dp(12), dp(8), dp(12), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(4), 0, dp(4));
        b.setLayoutParams(lp);
        if (l != null) b.setOnClickListener(l);
        return b;
    }

    private Button makePrimaryBtn(String label, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(C_CANVAS);
        b.setTextSize(13.5f);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        b.setBackground(roundRect(C_BRONZE, C_BRONZE, 12));
        b.setMinimumHeight(dp(46));
        b.setPadding(dp(14), dp(10), dp(14), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(8), 0, dp(2));
        b.setLayoutParams(lp);
        if (l != null) b.setOnClickListener(l);
        return b;
    }

    private GradientDrawable roundRect(int fillColor, int strokeColor, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setCornerRadius(dp(radiusDp));
        d.setStroke(dp(1), strokeColor);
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

    @Override
    protected void onDestroy() {
        dismissActiveDialog();
        super.onDestroy();
    }
}
