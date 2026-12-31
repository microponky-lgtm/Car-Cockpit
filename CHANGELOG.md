# Changelog

## [1.0.4] - 2026-12-31
### Fixed
- **Play/Pause & Progress Sync (`MediaBridgeService`)**: Eliminated notification overwrite that forced paused tracks back to playing, added direct `MediaController.TransportControls` (`play`, `pause`, `next`, `prev`, `seekTo`), extrapolated exact live track position via `lastPositionUpdateTime × playbackSpeed`, reset position cleanly on track skips, and added a 3-second active-screen poll so song sync starts immediately after granting Notification Access without restarting the app.
- **Zero Cold-Boot Home Flash**: Moved the pure-black Tata Welcome Overlay to the very first element inside `<body>` so frame 1 renders cleanly with zero flash of the Home dashboard.
- **Live Charger Bank Pill Badges & Auto-Refresh**: Computed Charger Bank 1, Charger Bank 2, Chargers header, and Home map bar subtitles dynamically from live JSON gun counts, with automatic refresh on resume and every 60 seconds.
- **Jarvis Swarm Hardening (Android 10–15 & TBox Lite)**:
  - Fixed `LocalConfigServer` `SO_REUSEADDR` bind race, Wi-Fi/hotspot IPv4 interface preference, 12-char constant-time token validation, rate limiting, and removed personal placeholders.
  - Fixed `TreelBleScanner` thread-safety races, Android 12–15 Mode 1 iBeacon permission redaction (`BLUETOOTH_SCAN`), and auto-start on first-install permission grant.
  - Fixed `MainActivity` WebView `onPause()`/`onResume()` lifecycle & teardown order (lower CPU/RAM when AutoKit/Maps is foregrounded).
  - Fixed `CockpitBridge` `killBackgroundApp()` protection check, SSRF/OOM hardening on `fetchJsonUrl()`, and removed legacy hardcoded URL.
  - Fixed `Reset Defaults` crash (`treelMap` deep clone), XSS escaping on dynamic HTML, duplicate Apps filter listeners, live Treel Home card PSI sync, and paused background animations/timers in Stealth OLED.

### Added
- **Live-Only RAM Cleaner + 1-Tap Settings Toggle**: Uses Android `UsageStatsManager` (4-hour live/recent apps) + `FLAG_STOPPED` filtering with real app icons, right-aligned `Close` → `Cleaned ✓` pills, and a new **RAM Cleaner Mode** toggle in Settings (`Interactive List` vs. `1-Tap Instant Clean`).
- **Real Album Art on Media Card**: Extracts and caches `72×72` JPEG cover art from active media sessions directly onto the Home Media card.
- **Offline QR Code for Phone Wi-Fi Setup**: Instant zero-dependency inline SVG QR code + `Copy Link` button inside **Settings → Setup from Phone (Wi-Fi)** so you can scan straight from your phone camera.
- **Daylight Anti-Glare Polish**: Higher-contrast `AutoKit` pill and clearer ambient music visualizer bars in Daylight theme.

## [1.0.3] - 2026-12-31
### Added
- **Phone-to-Car Wi-Fi Setup**: Built-in local Wi-Fi config page (`LocalConfigServer`) to paste personal URLs & Home/Work coordinates from your phone.
- **Interactive Strike-Through RAM Cleaner**: Lists non-essential apps with strike-through animation while strictly protecting AutoKit, Car, Music, Treel, Equalizer, and Android system services.
- **Safe Stock Launcher Hibernation & 1-Tap Revive** in Settings.
- **Crisp Vector Adaptive App Icon** (`ic_launcher_foreground.xml` + `monochrome`).

### Fixed
- Real hardware **Equalizer (`EQ`)** launch, unified Time/Date card accent border, and Jarvis Swarm P0/P1 fixes (GPS closure scope, API 33+ `RECEIVER_EXPORTED`, API 31+ `BLUETOOTH_SCAN`).
