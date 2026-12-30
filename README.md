<p align="center">
  <img src="docs/banner.jpg" alt="Car-Cockpit — Modern Android Head-Unit Launcher" width="100%">
</p>

<h1 align="center">Car-Cockpit</h1>

<p align="center">
  <strong>A fast, driver-safe Android head-unit launcher designed for 7-inch to 12-inch automotive displays and Carlinkit AI Boxes.</strong>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Android 8.0+">
  <img src="https://img.shields.io/badge/APK%20Size-~1.1%20MB-c89b54?style=flat-square" alt="Lightweight APK">
  <img src="https://img.shields.io/badge/Display-7%22%20to%2012%22%20Landscape-22262e?style=flat-square" alt="Landscape Display">
  <a href="https://github.com/microponky-lgtm/Car-Cockpit/releases/latest"><img src="https://img.shields.io/github/v/release/microponky-lgtm/Car-Cockpit?style=flat-square&color=4cc986" alt="Latest Release"></a>
</p>

<p align="center">
  <a href="https://microponky-lgtm.github.io/Car-Cockpit/"><b>Download APK</b></a> &nbsp;·&nbsp;
  <a href="https://github.com/microponky-lgtm/Car-Cockpit/releases/latest"><b>Releases</b></a> &nbsp;·&nbsp;
  <a href="CHANGELOG.md"><b>Changelog</b></a>
</p>

---

### Why Car-Cockpit?

Most aftermarket Android car launchers are heavy, cluttered with tiny buttons, or dependent on unreliable OBD dongles. **Car-Cockpit** is built from the ground up to stay under **~1.1 MB** and feel like a factory luxury EV infotainment system—even on 2 GB RAM Android 10 head units.

- **Driver-First Ergonomics** — Oversized touch targets, zero micro-buttons, and high-contrast Night Obsidian & Anti-Glare Daylight themes that adapt cleanly from 7" (`800×480`) to wide `10.25"+` screens.
- **Custom Vehicle Studio & Accents** — Upload any transparent PNG of your own vehicle, match 5 curated accent palettes across the entire interface, and toggle between **Frosted Glass** and **Solid Matte** surfaces.
- **Cinema Welcome Experience** — Optional pure-black startup choreography with customizable driver greeting, dynamic time-of-day salutation, and natural UK & Indian male/female voices.
- **Edge-Feathered Live Map** — Smooth 60fps directional location puck with one-tap **Home**, **Work**, and **Android Auto / CarPlay** launch controls.
- **5-Tyre Passive BLE TPMS** — Reads live tyre pressure and temperature passively from compatible BLE TPMS sensors (including boot spare) with tap-any-two-tyres rotation swapping.
- **Color-Coded EV Charging Hub** — Connect your own live home/society charger feed and EV fast-charger radar URLs inside Settings with instant color-coded status cards.
- **Parked · Charge & Chill** — Synced DC charging countdown timer, one-tap whitelisted RAM cleaner (protects navigation & music), and full-screen **Stealth OLED** night blackout.
- **Built-In Software Updates** — Check for new releases, read what's new, and install updates right from **Settings → Software Update** with a live progress bar.

---

### Quick Install on Your Head Unit

1. Open Chrome on your Android head unit or Carlinkit AI Box and visit:
   **[microponky-lgtm.github.io/Car-Cockpit](https://microponky-lgtm.github.io/Car-Cockpit/)**
2. Tap **Download Latest APK** and install.
3. Press your **Home** button and choose **Car Cockpit → Always** *(you can return to your stock launcher anytime via **Apps → Stock Home**)*.
4. Open **Settings** inside Car-Cockpit to set your vehicle image, accent color, Home/Work GPS locations, and optional EV charger URLs.

---

### Privacy & Architecture

Car-Cockpit stores all preferences, locations, and custom URLs **strictly on your device**—no analytics, no tracking, and no third-party accounts required. External web views run isolated from local launcher permissions, and in-app updates verify official HTTPS release downloads before invoking the Android package installer.

<details>
<summary><b>For Developers: Building & Publishing Releases</b></summary>

1. Push changes to `main` and tag a release (`git tag v1.0.1 && git push origin main --tags`), or run **Actions → Build & Release Car-Cockpit APK** manually.
2. GitHub Actions automatically compiles the pure-Java release APK (`minSdk 26`, `targetSdk 34`, zero AndroidX overhead) and publishes it to **Releases** for the in-app updater.
3. To sign every release with a persistent key (for seamless OTA upgrades), add `KEYSTORE_BASE64`, `KEYSTORE_PASS`, `KEY_ALIAS`, and `KEY_PASS` under **Repository Settings → Secrets and variables → Actions**.

</details>
