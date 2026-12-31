# Car-Cockpit & Cockpit Companion Changelog

## v1.0.11 (2026-12-31)
### Distinct App Icons & Brand Identity
- **Separate Adaptive Vector Icons**: `:app` (Car Cockpit) features a Starlight Bronze & Ivory automotive cockpit dial on matte obsidian (`#090B0F`), while `:companion` (Cockpit Companion) features an Electric Emerald phone-to-EV wireless relay emblem on midnight teal-slate (`#081312`) so both apps are unmistakable side-by-side.
- **Branded Companion Hero Header**: Added custom vector logo badge, app title, version pill (`v1.0.11`), subtitle, and live connection status pill (`Connected` / `Searching` / `Standby`).

### CleanYourTV-Style Auto-Update Popup & Live Download Progress Bar
- **Automatic Launch Update Check**: Both **Car Cockpit** and **Cockpit Companion** silently check GitHub Releases on launch using semantic numeric version comparison (`v1.0.10` → `v1.0.11`) and remember dismissed versions on `Later` (while manual `Check for Updates` always opens the modal).
- **Professional Update Modal & Live Progress Bar**: Custom obsidian modal displaying `NEW UPDATE` badge, version delta, APK size, scrollable release notes, **`Download & Install`** primary action, and a live bronze-to-emerald horizontal progress bar with `%`, `MB / MB`, stage text, APK ZIP magic-byte verification, and **`Cancel`** support (plus inline progress bar inside Companion's Update card).

### Cockpit Companion Complete Redesign
- **CleanYourTV-Grade Dark Obsidian Cards**: Unified `#07080A` / `#0F1218` / `#161B24` palette with `1dp` hairline borders and crisp uppercase micro-labels above every input field.
- **Collapsible Permissions Bar**: Automatically collapses into a single emerald `✓ All 3 Permissions Active · Tap to inspect` bar once all 3 permissions are granted.
- **Live 5-Tyre Treel TPMS Preview**: Compact `FL / FR / RL / RR / BOOT` live PSI & temperature strip inside Companion's telemetry dashboard.
- **Expanded Remote Controls**: Added `Car Accent Color` and `Voice Assistant` cycle selectors plus direct native Gallery picker (`ACTION_PICK` with `ACTION_GET_CONTENT` fallback).

### Lightweight Native In-App EV Fast-Charger Radar
- **Zero Heavy WebView Redirect**: Replaced the static external redirect in `EV Radar` with an instant, 60fps native station list (`All`, `⚡ DC Fast`, `● Free Now`, 1-tap `Go ▸` Android `geo:` navigation, optional `Open Web ↗` link).
- **Dual-Source + Offline Relay**: Supports custom JSON feeds (`<origin>/api/chargers?lat=...&lng=...`), automatic public OpenStreetMap Overpass fallback (zero config), and offline Phone Companion Relay over local Wi-Fi `:8765/sync`.

### TBox Launcher Polish & Low-RAM Hardening
- **Replay Welcome Voice Fix**: Fixed `Replay Welcome ▶` silently skipping speech by explicitly arming `window._allowColdBootVoice = true`.
- **Crisper Feathered Night Headlights**: Boosted soft SVG `<radialGradient>` headlight spread opacity by ~20% for clearer On/Off contrast.
- **Initial GPS Auto-Center**: Auto-centers the home map once on the first live GPS fix at boot without tile-burst animation.
- **Solid Matte Low-RAM Guard**: Explicitly disables `backdrop-filter` across Solid Matte mode for maximum 60fps smoothness on Allwinner A133.

## v1.0.10 (2026-12-31)
- Seamless full-color Day/Night map on shared `World_Street_Map` with calibrated Night filter and zero crosshair bleed.
- Re-generated all 8 neural voice clips to be time-neutral.
- Fixed live EV Radar card sync, compact bottom-right `✕ Cockpit` overlay pill, and 14 Jarvis Final Audit fixes across `:app` and `:companion`.
