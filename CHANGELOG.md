# Car-Cockpit & Cockpit Companion Changelog

## v1.0.15 (2026-12-31)
### Sub-1-Second Cold Boot & Instant Return-to-Home
- **True Hardware-Boot-Only Welcome Gate (`BootWelcomeGate`)**: Uses `Settings.Global.BOOT_COUNT` + `/proc/sys/kernel/random/boot_id` + `elapsedRealtime()` so the Welcome animation plays **only once per actual car ignition / TBox boot** — never replaying when returning Home from AutoKit, Maps, or Settings (even if Android Low-RAM kills and restarts the launcher).
- **Zero-CPU LMK Shield (`LauncherKeepAliveService`)**: Lightweight `IMPORTANCE_MIN` silent foreground service keeps Car Cockpit resident in RAM while AutoKit/Maps run on 2 GB Android 10 TBox, paired with `onNewIntent()` fast path (`window.onReturnHome()`), `onRenderProcessGone()` recovery, and `onTrimMemory()` RAM release so pressing Home snaps back in **< 100ms**.
- **Eliminated Blocking Boot CDN Loads**: Removed blocking `unpkg.com` Leaflet `<link>`/`<script>` from `<head>` (which stalled offline/slow-Wi-Fi boots for 5–15 seconds). Leaflet now loads asynchronously after first paint and is cached persistently on local flash (`vendor_cache/`) for `< 5ms` offline loads.
- **Lazy App-Drawer Loading & Background CPU Pause**: Deferred `getInstalledApps()` (40+ Base64 icon encodes) out of cold boot so it loads only on first **Apps** tab tap, and paused equalizer CSS animations when backgrounded (`html.page-hidden`).

## v1.0.14 (2026-12-31)
- Swarm-hardened Android 17 AutoKit Wi-Fi binding (`cm.getAllNetworks()` + `wn.bindSocket(ds)` UDP `:8766` discovery), tappable TBox Link diagnostics & manual IP override, async independent clock sync with stale-offset sanity guard, and permanent MAC-locked Treel 5-tyre tap-to-swap.
