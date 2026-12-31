# Car-Cockpit & Cockpit Companion Changelog

## v1.0.12 (2026-12-31)
### Companion Icon Redesign & Themed Obsidian Dropdowns
- **Redesigned Cockpit Companion Icon (No Lightning Bolt)**: Replaced the thunder/lightning badge with a sleek OEM **Smartphone + Paired Wireless Bridge + Automotive Steering Wheel** emblem in brushed platinum-white (`#EDF2F7`) & cyan-teal (`#2DD4BF`) on midnight slate-teal (`#10212B` → `#080D12`).
- **Custom Dark Obsidian Dropdowns**: Replaced all cycle buttons under **Car Display, Accent & Voice** with themed `#161B24` dropdown rows (with live color swatch dot on **Car Accent Color**) that open a custom `#10141C` Obsidian Selection Sheet modal with bronze active checkmarks — zero native Android Spinner chrome.

### Spoken Time-of-Day Welcome Wishes (Optional Toggle)
- **Spoken Wishes Option (Both Apps)**: Added a **Spoken Welcome Wishes** setting (`Time-Neutral` vs `Morning / Afternoon / Evening`) in both **Car Cockpit Settings** and **Cockpit Companion** (auto-syncs over Wi-Fi).
- **6 New Neural Voice Clips**: Bundled lightweight 32 kbps MP3 clips (`clara` & `jarvis` × `morning`, `afternoon`, `evening`) so enabling Spoken Wishes greets you with *"Good morning / Good afternoon / Good evening! All systems ready. Let's drive!"*.

### Live 3-Tier Native EV Radar & Subtle OEM Icons
- **CORS-Free Java Bridge (`CockpitBridge.fetchRadarJson`)**: Eliminates Android WebView `Origin: null` CORS blocks so user-configured live EV Radar JSON endpoints load directly without falling back to empty OSM nodes.
- **3-Tier Live India EV Pipeline + Universal Parser**:
  1. User-configured Radar URL (`<origin>/api/chargers?lat=...&lng=...`) with full nested `guns[]`/`connectors[]`/`chargers[]` & live `free`/`total`/`₹/u` parsing.
  2. Public **BEE India EV Directory** (`ev-charging-stations-api.vercel.app`) filtered strictly to `car`-compatible stations (excluding 2-wheeler-only points) with real Tata Power / Statiq / ChargeZone kW ratings.
  3. OpenStreetMap Overpass API fallback + offline Phone Companion `:8765/sync` relay.
- **Subtle OEM Monochrome SVG Icons & Real Theme Tokens**: Replaced all raw Unicode emojis (`⚡`, `●`, `↻`, `Go ▸`) in EV Radar with crisp `13.5px` monochrome SVG icons (`stroke="currentColor"`), aligned all cards/chips to `cockpit.html`'s `:root` theme variables, synced the EV Radar header subtitle count, and added a clear note when a static directory source has no live gun availability.

## v1.0.11 (2026-12-31)
- Distinct adaptive icons, CleanYourTV-style Companion redesign, auto-update popup & live download progress bar in both apps, initial native EV Radar, and TBox low-RAM polish.
