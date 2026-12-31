# Changelog

All notable changes to **Car-Cockpit** are documented in this file.

## [v1.0.3] - 2026-12-31
### Added & Hardened
- **Interactive Strike-Through RAM Cleaner**: Tap the Home broom or Parked RAM Cleaner to view cleanable background apps and watch each app strike through with a checkmark as it's closed—while strictly locking AutoKit, Car, Music/Spotify, Treel, SystemUI, Equalizer, and keyboards as Protected.
- **Safe Stock Launcher Hibernation & 1-Tap Revive**: Safely hibernate the stock TBox launcher once Car-Cockpit is set as Home (zero brick risk—never disables the package) with 1-tap Revive Stock Home anytime.
- **Razor-Sharp Vector Adaptive Icon**: Crisp zero-blur Android Vector Drawable icon with Android 13–15 `<monochrome>` themed drawer support.
- **Hardened Phone-to-Car Wi-Fi Setup**: 1-tap local setup page with a 6-character one-time token, 5-minute auto-timeout, site-local IP check, and strict `https://` validation so you never type long URLs on the 7" touchscreen.
- **Real Hardware Equalizer & Zero-Flash Boot**: Launches your head unit's actual Equalizer DSP, removes the startup Home flash, unifies Time/Date card accents, and fixes the `GPS` button scope bug.
- **Android 10–15 Compatibility & 60fps A133 Tuning**: Fixed Android 14/15 `RECEIVER_EXPORTED` & `BLUETOOTH_SCAN` permissions, removed residual matte-mode blur passes, eliminated eager TTS RAM overhead (~20 MB saved), reused BLE AES Cipher, and closed DOM XSS.

## [v1.0.2] - 2026-12-31
### Fixed & Added
- Fixed `Car` left-rail exit button, stabilized 15s `Home`/`Work` map hold, cleaned `EV` app filter, added lazy icon loading, and wired live Open-Meteo Weather & AQI.
