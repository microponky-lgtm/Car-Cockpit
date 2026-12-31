# Changelog

## [1.0.7] - 2026-12-31
### Car Cockpit (TBox Launcher)
- **Fixed Home Theme Cycle (`Auto / Night / Daylight`) & `Lights On/Off` Switch**: Moved event listeners and Offline GPS Radar startup out of the file-upload callback to top-level init so both buttons respond instantly on tap.
- **Pixel-Exact Nexon EV Max Headlights**: Realigned left/right LED projector cores, Tri-Arrow DRL strokes, fog lamp glow, and dual floor beam cones directly to measured `nexon_3q.png` coordinates.
- **Native `Upload Car PNG` Picker (`MainActivity.java`)**: Implemented `WebChromeClient.onShowFileChooser()` + `onActivityResult()` + `<canvas>` 640px downscaler so custom car PNG upload works natively on Android.
- **Uniform Accent Colours Across All Home Cards & RAM**: Synced `--accent` across Time, Weather, Treel TPMS, RAM broom, Lights pill, and primary buttons (keeping warning amber strictly on alert status text).
- **High-Contrast Daylight `AutoKit` Button & Power `⏻` Sleep Icon**: Fixed Daylight contrast on `.map-action-btn.primary` and replaced the Stealth OLED crescent moon with the universal Power `⏻` symbol.
- **Cleaner Settings UX**: Split Theme Mode and Surface Style into 2 distinct rows, made Frosted Glass visibly translucent, preserved scroll position on every tap, enabled cold-boot native welcome voice, wrapped Air Quality popup in `.sheet-body`, persisted offline map download status, and added **TPMS Min & Max PSI** (`− / +`) steppers.
- **Strict OTA Asset Matching (`AppUpdater.java`)**: Matches `Car-Cockpit-*.apk` strictly so TBox never downloads the Phone Companion APK.

### Cockpit Companion (Phone Relay & Remote Config Hub)
- **Full Remote Car Config from Phone**: Edit Driver Name, Welcome Message, Car Name, Charger URL, EV Radar URL (VoltMap), Home/Work GPS (with 1-tap Phone GPS capture), TPMS Min/Max PSI, Theme, Frosted Glass, Headlights, RAM Mode, and Custom Car Photo right from your phone — auto-syncs to TBox over AutoKit Wi-Fi!
- **Live Green `✓` Permission Checklist & Auto-Dismiss Keyboard**: Granted permissions turn emerald `✓ Granted` automatically, and tapping **Save & Sync to Car** hides the keyboard cleanly.
- **In-App OTA Updater (`CompanionUpdater.java` + `CompanionFileProvider.java`)**: Checks GitHub Releases and installs `Cockpit-Companion-*.apk` directly inside the Companion app.
- **Live 4-Pill Sync Dashboard & `ConnectNext` Auto-Start**: Displays live TBox Link, Media, Treel TPMS, and Cloud Sync status, and adds `ConnectNext` to default Bluetooth auto-start triggers.
