# Changelog

All notable changes to **Car-Cockpit** are documented in this file.

## [v1.0.1] - 2026-12-31
### Improved & Fixed
- **60fps Head-Unit Responsiveness**: Switched default surface to zero-blur Solid Matte (optional Frosted Glass toggle in Settings), moved map puck to on-demand animation, and enabled smooth touch-momentum scrolling.
- **1-Tap Car Button on Left Rail**: Jump directly back to factory Tata Harman infotainment from any screen.
- **Fixed AutoKit Launch**: Dynamically resolves the installed AutoKit package via Android `PackageManager`.
- **Real Android 10 RAM Cleaner**: Clears all non-whitelisted background apps (keeping AutoKit, Car, Music, Spotify, Equalizer, and Treel alive) and reports exact apps cleaned + MB freed.
- **Anti-Jitter Stabilized GPS**: Filters noisy >60m fixes and adds a 24m parked deadzone so the blue location puck stays rock-solid when parked.
- **Enhanced Song Sync & Treel BLE Diagnostics**: Reads active media sessions (`BT Music`, `Music`, `Spotify`, `YT Music`) + adds live BLE scan diagnostics and 1-tap Song Sync permission button in Settings.
- **Custom App Icon**: Added obsidian & bronze cockpit gauge launcher icon.

## [v1.0.0] - 2026-12-30
### Added
- Initial release of Car-Cockpit zero-OBD Android head-unit launcher with live map, 5-tyre Treel TPMS, color-coded EV charging hub, cinema welcome voices, Stealth OLED blackout, and built-in GitHub Releases updater.
