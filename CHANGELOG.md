# Changelog

## [1.0.10] - 2026-12-31
### Car Cockpit (TBox Launcher)
- **Seamless Full-Color Day & Night Map (Zero Tile Lines + 2× Faster Offline Cache)**: Unified both Day and Night modes onto full-color `World_Street_Map` with a calibrated automotive Night color filter (`invert + hue-rotate + saturate`), hid `#radarFallback` while online so crosshair lines never bleed through during pans, fixed Leaflet sub-pixel tile seams, and cut Offline Map Download size in half (single shared tile layer).
- **Time-Neutral Neural Welcome Voices**: Re-recorded all 8 voice clips (`Clara`, `Meera`, `Jarvis`, `Rohan`) without hardcoded *"good evening"* so greetings are accurate 24/7.
- **EV Radar Card Live Sync**: Saving/pasting an EV Radar URL (like VoltMap) immediately flips the card from *"Not Configured"* to **`Live · <host>`** with the full **`Open EV Radar ↗`** button.
- **Unobstructed VoltMap Overlay**: Compact **`✕ Cockpit`** pill moved to bottom-right so VoltMap's top-right filter chips remain 100% tappable, plus exact-host geolocation origin check.
- **Companion Relay & Live TPMS Polish**: Fixed `onRelayWeather` (`#cardWeather`), `onRelayChargers` (`specMap` normalization), live per-wheel Treel `Low / High / OK` status updates, sanitized `/sync` config fields, and shortened Media standby text to `"Phone Companion standby"`.

### Cockpit Companion (OPPO Phone Hub)
- **Fixed URL Input Keyboard Bug**: Added `TYPE_CLASS_TEXT` to Charger & EV Radar URL inputs so Android keyboard edits cleanly on all phones.
- **Zero-Battery-Drain Home Auto-Stop Fix**: Triggers the 45-second auto-shutdown based on TBox reachability after car Bluetooth disconnects (so connecting to home Wi-Fi never keeps BLE alive).
- **Android 14+ Safe Foreground Service & Compact Car Photo Sync**: Gracefully falls back to `dataSync` service type if BT permissions aren't granted yet, compresses custom car photos to WebP/JPEG (`< 240 KB`), handles HTTP `413` cleanly, clears stale `playing` state when music closes, and guards OTA installer callbacks.
