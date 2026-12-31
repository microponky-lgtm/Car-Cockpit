# Changelog

## [1.0.5] - 2026-12-31
### Added
- **Auto Time-Based Day / Night Theme (`Auto (Time) | Night | Daylight`)**: Built-in solar sunrise/sunset calculator from saved GPS coordinates (fallback `06:30–18:15` Daylight, `18:15–06:30` Night), synced automatically with a 1-tap override button on the left rail.
- **Interactive Night Mode Car Headlights ON**: Warm-white LED projector beams, crisp Tri-Arrow DRL strokes, and subtle ground light spill aligned to the Nexon EV Max Jet Edition (auto-ON in Night mode + compact low-beam toggle button on the car stage, pure CSS/SVG at 60fps).
- **Offline Maps (3-Layer Zero-Blank-Screen Stack)**:
  - Persistent native Android tile cache (`shouldInterceptRequest` → `filesDir/map_tiles/`, 150 MB LRU cap) so visited roads render offline.
  - Always-on **Offline GPS Radar HUD Canvas** underneath Leaflet showing range rings, live GPS puck, speed (km/h), and Home/Work bearing & distance whenever tiles are uncached or offline.
  - **1-Tap "Download Offline Map (Home ↔ Work)"** button in Settings (smart-tiered Z12–Z15 Wi-Fi prefetch).
- **Phone Companion Relay Receiver (`:8765/sync` & `/ping`)**: Built-in LAN endpoint ready for the upcoming **Cockpit Companion** phone app to stream live Android Auto Songs + Album Art, 5-Tyre Treel BLE TPMS, and live Chargers/Weather over AutoKit Wi-Fi with zero TBox internet.

### Fixed
- **Welcome Voice Silent on Cold Boot + Zero Android Auto Audio Overlap**: Moved welcome voice playback out of WebView `AudioContext` into native Android `MediaPlayer` with `AudioFocusRequest(AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)` and `isMusicActive()` guard so it plays reliably on cold boot and automatically skips whenever Android Auto music is already playing.
- **5.97× Faster Cold Boot on Allwinner A133**: Extracted inline base64 PNGs & 8 MP3 voice clips out of `cockpit.html` into native `assets/img/` and `assets/audio/` files (shrinking `cockpit.html` from 1,004 KB → 172 KB), tuned Leaflet (`preferCanvas: true`, disabled fade/zoom animations), enabled `LAYER_TYPE_HARDWARE` + `OffscreenPreRaster`, and added CSS `contain: layout style paint`.
- **Daylight Car Ground Shadow**: Added dual-layer pure-CSS elliptical contact shadow directly beneath the Nexon's tires (0 GPU lag, grounds the car in Daylight & Night themes).
- **Ultra-Safe TBox RAM Cleaner Whitelist**: Strictly locks TBox hardware/system apps (`LED`, `FOTA Update`, `ApkInstaller`, `CarbitLink`, `microG`, `Quickstep`, `Settings`, `AutoKit`, `Car`, `Treel`, `Equalizer`, `BT Phone`, `BT Music`) while allowing heavy user apps (`Chrome`, `Play Store`, `Via`, `YouTube`, `Hotstar`, `NetMirror`, `JTV-GO`).
- **Live In-Car UI Fixes**: Fixed RAM Cleaner & Settings modal header overlap on `800×480` (fixed header + scrollable `.sheet-body`), cleaned up EV Radar tab (removed dummy `Hub A/B/C` cards), fixed Apps Drawer filter `.active` pill highlight, shortened Home map charger pill (`Chargers · X Free · Y Chg`), added clean `"Ready for Media"` standby state on Android, and re-triggered Treel BLE scanner on `onResume()`.

## [1.0.4] - 2026-12-31
- Fixed Play/Pause & track-skip progress sync, added real `72×72` album art, live-only RAM cleaner + 1-tap toggle, offline QR code for Phone Wi-Fi Setup, dynamic Charger Bank badges, and Jarvis Swarm Android 10–15 hardening.
