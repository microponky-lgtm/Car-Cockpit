<p align="center">
  <img src="docs/banner.jpg" alt="Car-Cockpit — Nexon EV Max Jet Edition" width="100%">
</p>

<h1 align="center">Car-Cockpit</h1>

<p align="center">
  <strong>Ultra-lightweight (~1.1 MB) zero-OBD Android 10 head-unit launcher engineered for 7-inch Carlinkit TBox Lite displays.</strong>
</p>

<p align="center">
  <a href="https://microponky-lgtm.github.io/Car-Cockpit/"><b>1-Tap Car Download Page</b></a> •
  <a href="https://github.com/microponky-lgtm/Car-Cockpit/releases/latest"><b>Latest APK Release</b></a> •
  <a href="CHANGELOG.md"><b>Changelog</b></a>
</p>

---

## Highlights

| Module | What It Does |
| :--- | :--- |
| **Home Cockpit** | Studio Nexon EV Max Jet Edition hero, 1-tap AutoKit-safe RAM broom cleaner, Time/Date, Local AQI/Weather sheet, and left-only **5-Tyre Treel TPMS** (including Boot Spare). |
| **Live Navigation** | Edge-feathered Local map with a **60fps blue directional puck** and 1-tap AutoKit, Home, and Work controls. |
| **Color-Coded EV Chargers** | Live **Custom Home/Society Chargers** Gate-1 & Gate-2 gun status + **Custom EV Radar** radar in an isolated lazy-destroy native WebView. |
| **Parked · Charge & Chill** | Home-synced DC countdown timer, interactive 2 GB RAM Guard, YouTube/JioHotstar web links, and **100% full-screen Stealth OLED** blackout. |
| **Cinema Welcome & Voices** | Pure-black silver Tata emblem + twinkle flare, 0 KB EV power-up sweep, **4 neural voices** (UK & Indian male/female), and FLIP car glide-to-left. |
| **In-App OTA Updater** | Checks GitHub Releases directly inside **Settings**, shows release notes, streams APK download with a live progress bar, and launches the Android installer. |

## First-Time Install on Carlinkit TBox Lite

1. Open Chrome on your Carlinkit TBox Lite and visit:
   **`https://microponky-lgtm.github.io/Car-Cockpit/`**
2. Tap the big **Download Latest APK** button and install it.
3. Press **Home** → select **Car Cockpit → Always** *(use **Apps → Stock Home** anytime to roll back safely)*.
4. Enable **Location** (for Treel BLE on Android 10) and **Notification Access → Car Cockpit Media Sync** (for live Spotify track titles).

## Security Hardening

- **Isolated Overlay WebView**: External EV PWAs (`Custom EV Radar`, `Society Chargers`) run in an isolated WebView with **zero `@JavascriptInterface`**, strict HTTPS host allowlist, and `destroy()` on close.
- **Verified OTA Downloads**: `AppUpdater` enforces `owner/repo` regex validation and verifies both initial and redirected APK URLs stay on `https://*.github.com` / `*.githubusercontent.com`.
- **Hardened File Provider**: Zero-AndroidX `ApkFileProvider` is `exported="false"`, rejects non-read modes, and pins strictly to `cacheDir/cockpit-update.apk`.
- **Manifest Defaults**: `android:allowBackup="false"` and `android:usesCleartextTraffic="false"`.

## Publishing OTA Updates (GitHub Actions)

1. Edit `CHANGELOG.md` and your app files, commit, and tag:
   ```bash
   git add . && git commit -m "Release v1.0.1"
   git tag v1.0.1 && git push origin main --tags
   ```
2. GitHub Actions automatically builds `Car-Cockpit-v1.0.1.apk` and publishes it to **Releases**.
3. On your TBox, open **Settings → Check Updates → Download & Install**.

> **Persistent Signing Key (Recommended for seamless OTA upgrades):** Generate a keystore once (`keytool -genkey -v -keystore release.jks -keyalg RSA -keysize 2048 -validity 10000 -alias cockpit`), base64-encode it, and add `KEYSTORE_BASE64`, `KEYSTORE_PASS`, `KEY_ALIAS`, and `KEY_PASS` under **Settings → Secrets and variables → Actions**.
