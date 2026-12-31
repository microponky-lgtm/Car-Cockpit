# Changelog

## [1.0.8] - 2026-12-31
### Fixed
- **Natural Feathered Car Headlights (Zero Box / Hard Edges)**: Replaced sharp polygon cutouts and clipped ovals with soft, wide multi-stop radial light fans + warm LED projector lens cores so headlights spread naturally across the dark stage.
- **Restored All Settings Buttons**: Fixed the `v1.0.7` listener regression affecting `1-Tap Instant Clean`, `Upload Car PNG`, `Setup from Phone (Wi-Fi)`, `Download Offline Map`, `Lights: Auto/On/Off`, `Check Updates`, `Hibernate/Revive`, and `Reset Defaults` — with automated QA verifying every Settings button has an active handler.
- **Zero Settings Scroll Jump & Live Theme Sync**: Preserves `.sheet-body.scrollTop` automatically on every Settings tap, and refreshes the open Settings sheet live when tapping the left-rail Theme cycle button.
- **Cold-Boot Welcome Voice Fix**: Checks `AudioManager.isMusicActive()` *before* the EV boot chime starts so our own chime no longer silences our own welcome voice (while still skipping cleanly if Android Auto music is already playing).
- **EV Radar `Configure URL`**: Automatically scrolls Settings right down to the EV Radar URL input field.
