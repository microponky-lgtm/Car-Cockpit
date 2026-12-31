# Changelog

All notable changes to **Car-Cockpit** are documented in this file.

## [v1.0.2] - 2026-12-31
### Fixed & Added
- **Fixed Left-Rail `Car` Exit Button**: No longer blanks out the active view when tapped.
- **Real-Time Song Sync**: Added live `MediaController.Callback` for instant track title, artist, and duration updates across music apps, and disabled demo track overrides inside the APK.
- **Full-Bleed Adaptive App Icon**: Replaced padded icon with a crisp dark obsidian Android Adaptive Icon (no white square border).
- **Stabilized Map `Home` / `Work` Hold**: Tracks live GPS separately from map target and pauses auto-recenter for 15s after tapping `Home` or `Work`.
- **Cleaner `EV` App Filter**: Removed non-EV shopping/utility apps from the `EV` filter tab and added lazy icon loading for instant scrolling with 200+ apps.
- **Live Weather & AQI**: Automatically fetches real-time temperature, US AQI, and PM2.5 via keyless Open-Meteo and removed hardcoded city text from the clock card.

## [v1.0.1] - 2026-12-31
### Improved & Fixed
- **60fps Head-Unit Responsiveness**: Switched default surface to zero-blur Solid Matte, on-demand map animation, and smooth touch-momentum scrolling.
- **1-Tap Car Button & Dynamic AutoKit Launch**: Added factory infotainment exit and dynamic `PackageManager` AutoKit resolution.
- **Real Android 10 RAM Cleaner & Treel BLE Diagnostics**: Whitelisted background app trim and live BLE scan status reporting.

## [v1.0.0] - 2026-12-30
### Added
- Initial release of Car-Cockpit zero-OBD Android head-unit launcher with live map, 5-tyre Treel TPMS, color-coded EV charging hub, cinema welcome voices, Stealth OLED blackout, and built-in GitHub Releases updater.
