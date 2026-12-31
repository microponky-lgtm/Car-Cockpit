# Car-Cockpit & Cockpit Companion Changelog

## v1.0.13 (2026-12-31)
### Bug Fixes & UI Unification
- **Fixed Car Cockpit Update Popup Buttons & Offline Radar**: Moved `#updateModal` into the DOM before `<script>` so `Later`, `Download & Install`, and `Cancel Download` bind reliably on boot, and restored the Offline GPS Radar HUD block.
- **Fixed `null` Changelog in Both Apps**: Fixed GitHub Actions `CHANGELOG.md` release-notes extraction (`awk '/^## /'`) so every GitHub Release automatically publishes real bulleted release notes, and hardened both `AppUpdater` and `CompanionUpdater` against JSON `null` bodies.
- **Unified Single Accent Color in Cockpit Companion**: Replaced the mixed bronze/green/red colors in Companion with a single unified accent palette matching **Car Cockpit** (defaults to Starlight Bronze `#C89B54`, and updates Companion live whenever you change **Car Accent Color**).

## v1.0.12 (2026-12-31)
- Redesigned Cockpit Companion icon (Steering Wheel + Phone Wireless Bridge, zero lightning bolt), custom dark obsidian dropdowns, optional Spoken Morning/Afternoon/Evening welcome wishes, CORS-free 3-tier live EV Radar, and monochrome OEM SVG icons.
