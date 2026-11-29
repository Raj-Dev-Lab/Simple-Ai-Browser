# Changelog

All notable changes to **Simple AI Browser (SAB)** are documented in this file.  
This project adheres to [Semantic Versioning](https://semver.org/) and [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

## [1.7.0] - 2026-11-29

### Added — SAB Dashboard (the Recovery icon becomes the control center)
- **SAB Dashboard**: a second launcher icon (replacing the old "SAB Recovery" icon) that opens a
  Compose-based control center in the same process as the browser — settings edited here are
  applied to the running browser instantly through the shared DataStore.
- **First-run setup wizard**: fresh installs land in the dashboard (theme pick with live swatches,
  Lite/Full mode choice, quick tweaks, optional dashboard PIN) and "Save and Launch" opens the
  browser. Every later launcher tap opens the browser directly. External links always open the
  browser, onboarding or not.
- **Two browser modes**: **Lite** (no wallpaper, no extension UI, lean start page — for low-end
  devices) and **Full** (everything). Switchable from the dashboard or the browser menu; the mode
  slims UI surfaces only — the GeckoView engine is never hot-swapped.
- **Password manager**: encrypted vault (Room v6 + AndroidKeyStore AES-256-GCM, key never
  leaves secure hardware), search, add/edit/delete, password generator, strength meter,
  copy-to-clipboard with automatic 60-second clear.
- **Built-in authenticator (TOTP)**: RFC 6238 (SHA-1/256/512, 6–8 digits, 30/60s), otpauth://
  URI import or manual Base32 entry, live codes with countdown, secrets encrypted like passwords.
- **Dashboard lock**: PBKDF2-SHA256 PIN (4–16 digits) with attempt-rate limiting (5 wrong tries
  → 30 s cooldown), optional biometric unlock (androidx.biometric), auto-lock after 2 minutes in
  background, vault plaintext wiped from memory on lock.
- **Diagnostics & Repair** (absorbs the removed Recovery screen): engine/boot status, last crash
  report, share report, one-tap safe mode (arms the fallback engine), re-enable GeckoView, clear
  diagnostics.

### Changed
- Start-page gear and the browser menu's new "SAB Dashboard" row open the dashboard; the
  in-browser Settings overlay remains available from the browser menu.
- Room database upgraded v5 → v6 (`MIGRATION_5_6`: new `vault_entries` / `totp_entries` tables
  only — existing data untouched).
- The dashboard embeds the browser's own Settings screen (single source of truth — no forked
  settings logic).

### Removed
- **SabRecoveryActivity** (the old "SAB Recovery" icon and screen). All of its functions live in
  Dashboard → Diagnostics with the same semantics (safe-mode arming, crash report, counters).

### Fixed
- First-run redirects no longer count as browser boots in BootGuard (they previously would have
  poisoned the crash-loop ladder with phantom failures).

## [1.6.3] - 2026-11-29

### Fixed
- **THE startup NPE that crashed every real device since v1.6.0** (crash report 2026-11-29, pasted by the user):
  `NullPointerException: MutableStateFlow.setValue on a null object reference` at `BrowserViewModel.handleIncognitoShield` (kt:1552), reached during `BrowserViewModel.<init>` via the `activeSession` collector.
  Root cause: androidx `viewModelScope` runs on `Dispatchers.Main.immediate` — on a real Android main thread the `init{}` collectors execute synchronously inside kotlinx-coroutines' unconfined event loop while the constructor is still running. The Incognito Auto-Shield state (`_incognitoShield` and friends) was declared ~1,200 lines BELOW the `init` block, so its backing field was still null when the collector wrote to it. The exception is delivered to the thread's UncaughtExceptionHandler, which on Android kills the process with the full captured stack — exactly the crash report. CI never caught it because Robolectric's plain Main queues collectors instead of running them synchronously, and the old boot test never actually constructed the ViewModel (Compose composition did not run in Robolectric).
  - Shield/routing/relay state cluster moved BEFORE `init{}` with a warning comment.
  - All `init{}` launches now use `Dispatchers.Main` (always dispatches — construction-order mistakes can no longer crash startup, defense in depth).
  - Session collector wrapped in `runCatching` (parity with the settings collector).
- **Test-isolation bug exposed by the new regression test**: `DatabaseUpgradeTest` depended on being the first test to open `SabDatabase.getInstance` (alphabetical class order). Extracted `SabDatabase.build(context, name)` — the production builder config unchanged — and the migration test now exercises an isolated `sab_upgrade_test.db` file.
- **MainActivityBootTest was vacuous**: it never constructed the ViewModel. Now forces `ViewModelProvider(activity)[BrowserViewModel]` and fails on any startup crash captured by a recording UncaughtExceptionHandler (the same handler class that produced the device crash report).

### Added
- **BrowserViewModelConstructionTest** — the device-faithful regression test: installs `UnconfinedTestDispatcher` as Main (reproducing the device's synchronous construction), records uncaught exceptions, and fails on the exact v1.6.0–v1.6.2 NPE. Proven RED on the released v1.6.2 code before the fix and GREEN after.
- **Hermetic Robolectric runs**: Maven Central 429-rate-limits the android-all SDK jars; when `SAB_ROBOLECTIC_OFFLINE_DIR` points at a local directory containing `android-all-instrumented-*.jar`, Robolectric resolves it from disk (unset on CI → no change). Test workers get a 1g heap for the full-boot tests.

## [1.6.2] - 2026-11-28

### Fixed
- **THE startup crash — database migration locked upgrading users out (root cause)**: every user upgrading from v1.3.x (or earlier) crashed on launch with `IllegalStateException: Migration didn't properly handle downloads`, forever, before any UI could render. The v1.4.0 download-manager migration (`3→4`) added 15 `NOT NULL … DEFAULT` columns to the `downloads` table without declaring the matching `@ColumnInfo(defaultValue = …)` in the entity — Room's schema validation then rejected the migrated database on every open. Fresh installs never ran the migration (which is why all tests passed), and the crash is independent of the engine, so v1.6.1's safe mode could not touch it. Fixed by declaring the exact default values, plus a new regression test that rebuilds a real v1.3 database and migrates it through `3→5`, asserting the app opens with user data preserved.
- **Corrupted preferences file self-heals**: the settings store now uses `ReplaceFileCorruptionHandler` — if the preferences file is damaged (e.g. the process was killed mid-write by a routing restart), the file is replaced with defaults instead of throwing on every read and write.
- **Last-resort database net**: if a future upgrade path is ever missing, Room rebuilds the database (`fallbackToDestructiveMigration`) instead of crashing on every launch. Normal upgrades keep all data through the real migrations.

### Added
- **Engine lockout escalation**: if a startup crash loop persists even after safe mode removes the routing profile, SAB stops creating GeckoView entirely and runs on the built-in fallback engine until you re-enable it in Settings → DIAGNOSTICS ("Re-enable GeckoView engine").
- **SAB Recovery launcher**: a second home-screen icon ("SAB Recovery") that opens even when the main app cannot start — plain Android Views, no browser engine, no Compose. It shows boot status and the recorded crash report, with **Share crash report**, **Start in safe mode**, **Clear diagnostics**, and **Open SAB normally**.
- 7 new tests: full-startup reproduction (boots MainActivity through the real Compose composition), the v1.3→v5 database upgrade, escalation ladder (safe mode → lockout), and the recovery activity end-to-end.

## [1.6.1] - 2026-11-28

### Fixed
- **Startup crash loop protection (safe mode)**: if SAB fails to reach an interactive state on 2 consecutive boots, the engine now removes the Secure Routing prefs file before GeckoView initialization and boots clean. This breaks the one failure mode where a generated startup input could crash the app on every launch — including native crashes that no try/catch can intercept. The app counts boots before the ViewModel is created and clears the counter the moment window focus is gained (MainActivity), so a real crash loop is distinguished from a normal session.
- **Malformed routing file guard**: the generated GeckoView prefs file is validated against strict per-key rules (integers, quoted strings, bare booleans) before it is handed to the runtime; a corrupt or tampered file is deleted instead of being loaded. (A first draft of this validator would have rejected its own generated `true` values — caught by the new unit test before release.)
- **`showToast` visibility**: made public so the crash-report share flow can surface feedback (no behavior change).

### Added
- **CrashGuard**: a JVM-level UncaughtExceptionHandler (installed by the new `SabApplication`, registered in the manifest) persists the full stack trace of any crash to app storage *before* delegating to the system handler — the standard crash dialog is preserved.
- **Settings → DIAGNOSTICS**: new section showing engine version, failed boot attempts, safe-mode notices, Secure Routing file state, and the last recorded crash with its first stack lines — plus **Copy crash report** (Android share sheet) and **Clear** buttons. When you report a crash, tap Copy and paste the text into the GitHub issue.
- 5 new Robolectric tests covering boot counting, safe-mode triggering and cleanup, crash report persistence/parsing/delegation, and prefs-file validation.

## [1.6.0] - 2026-11-28

### Added
- **Incognito Auto-Shield**: opening a private tab now automatically hardens the session regardless of regular-mode settings — Strict Enhanced Tracking Protection, fingerprinting defense, total cookie isolation, tracking-parameter stripping, bounce-tracking protection, local-network protection, safe browsing and HTTPS-only are forced ON — and restores your normal posture the moment you switch back to a regular tab. A status card on the private start page shows the live state, and Settings → INCOGNITO AUTO-SHIELD has the opt-out switch (on by default).
- **Auto-benchmarked Secure DNS for incognito**: when the shield engages, SAB probes Quad9 Security, AdGuard DoH and Cloudflare 1.1.1.1 with real DNS-over-HTTPS JSON queries (2 attempts each, answer-validated, 2.5 s timeout) and switches to the fastest working resolver in strict mode; if none respond, your normal DNS setting is preserved — never silently disabled.
- **Secure Routing (Tor/Orbot + custom SOCKS5)**: Settings → SECURE ROUTING routes all page traffic **and DNS** through a SOCKS5 endpoint — Tor/Orbot (127.0.0.1:9050, with Orbot-detection), your own trusted SOCKS5 server, or an explicitly experimental public relay. Implemented via Gecko's real proxy preferences (`network.proxy.*` incl. `socks_remote_dns`, verified against the GeckoView 161 artifact): page traffic activates at next launch (tabs restore automatically, one-tap restart provided), and all app-level HTTP traffic (downloads, media, extension updates) reroutes immediately. A persistent tunnel pill and a live reachability test ("Test Route" — reports latency and exit IP) keep the state visible.
- **Public Proxy Relay (labeled Experimental)**: fetches maintained public SOCKS5 feeds (TheSpeedX, monosans, hookzof), probes every candidate through a genuine RFC-1928 SOCKS5 connection (12-way parallel, 4 s timeout), captures latency + exit IP + country, and shows the top working relays in a confirmation prompt — routing only happens after you explicitly pick one. Every screen carries the warning: **"Unverified third-party servers — use at your own risk. NOT bank-grade security."** This is not a VPN and is clearly labeled as such everywhere.
- 18 new unit tests covering the shield config, DoH answer validation, feed parsing (plain lists + metadata suffixes + malformed lines), relay ranking and the routing prefs file.

### Notes
- GeckoView 161 exposes **no public per-session proxy API** (verified in the artifact's classes), so page-traffic routing uses Gecko's preferences config file (`GeckoRuntimeSettings.Builder.configFilePath`) — the same mechanism Firefox uses; it takes effect at runtime creation, hence the relaunch step. The Android WebView fallback engine cannot be SOCKS-routed at all (platform limitation) — routing applies to GeckoView sessions and app-level downloads.
- Orbot must be started (in Orbot itself) for Tor routing to work; SAB detects the installed app and guides you, but it cannot start Orbot on your behalf.

## [1.5.0] - 2026-11-28

### Added
- **Listen to This Page (Read Aloud)**: New Opera-menu action reads any article out loud with Android's offline TextToSpeech engine, with a floating mini player (pause/resume, ± speed 0.5–2.5x, stop, live sentence counter). Text comes from the existing sab-bridge page extraction; the engine is released when finished to save battery.
- **Take Page Screenshot**: New menu action captures the rendered page (`PixelCopy` on the engine view / canvas draw on the fallback WebView) and saves a PNG to the SAB vault under `Files → Screenshots` with a toast confirmation.
- **Share Page as QR Code**: Generates a scannable QR of the current URL entirely offline (zxing core) and opens the Android share sheet with the image plus the link text.
- **Add to Home Screen**: Pins a launcher shortcut for the current site (title + URL) that opens it directly in SAB, using the system pin-shortcut dialog.
- **Site Permissions Manager & "Don't ask again"**: Site permission prompts (location, notifications, persistent storage, DRM, storage access, autoplay, camera, microphone) can now be remembered per site. Every grant/deny is stored in a new Room table (`site_permissions`, DB v5 with migration) and automatically re-applied on reloads, navigations, and app restarts — no more repeated prompts for the same site. Settings gained a **Site Permissions** section listing every remembered decision with per-entry "Forget" and a "Reset all" action. The fallback WebView engine also gained real site-permission handling (camera, microphone, geolocation) with the same memory.
- **Data Backup (Export/Import)**: Settings → Data Backup exports all bookmarks and speed dials as a JSON file to any location via the system file picker, and restores them from a backup file.

### Fixed
- **App crash when downloading torrents (and other downloads)**: every background task in the download manager (26 coroutine entry points — add/resume/pause/cancel/delete/export/verify/scan) ran in bare `scope.launch` blocks, so any DB, IO, or export failure hit the default uncaught-exception handler and killed the whole process. All tasks now run on a supervised managed scope: failures are logged, surfaced as a toast, and the affected task stays resumable instead of crashing the app. Torrent completion export failures no longer kill the app either.
- **Torrent engine resilience**: the libtorrent alert dispatcher is now exception-guarded (an alert-processing error previously killed the alert loop, leaving torrents permanently "stuck"); invalid magnet links are validated *before* being added to the native session (previously they were added and then marked failed, leaving an invisible orphan download).
- **Session/extension coroutine safety**: Gecko session and extension-controller coroutine scopes got exception handlers so an unexpected error can no longer crash the process; the settings collector is failure-isolated.
- **Splash replaced with a natural loading screen**: the choreographed orbit-ring splash (which lagged) is now a simple, fast loading screen — breathing emblem + wordmark + indeterminate progress bar — that hides itself after ~0.9 s or on tap; it recomposes nothing per frame and allocates no shaders.

### Notes
- The planned cookie-banner-blocking feature was **not** added: GeckoView 161's public API has no cookie-banner control (verified against the artifact's classes), and faking one with injected scripts would be unreliable. The existing ETP/dFPI/tracking protection suite already blocks most consent walls indirectly.

## [1.4.1] - 2026-11-26

### Fixed
- **Splash animation no longer janks**: every animated property (logo scale/rotation/alpha, wordmark fade/offset, aura radius) now runs in the GPU draw phase (`graphicsLayer` / draw lambdas) instead of recomposing the whole overlay on every frame; the full-screen aura gradient is rasterized once per size at its maximum radius and then GPU-scaled instead of allocating a new radial-gradient shader ~60 times per second; the orbit-ring sweep gradient and the engine-status label are cached instead of being rebuilt per frame. The brand logo asset is now 512×512 (identical on every device — it never renders above 496 px) and the start-page wallpaper decodes off the main thread via Coil while it is still hidden behind the opaque splash, removing the two main-thread bitmap decodes from the splash window.
- **Crash recovery actually recovers**: after a content crash or background memory reclaim the session was still flagged "open", so `GeckoSession.open()` was a silent no-op and the tab stayed blank forever. Recovery now closes the dead session first (the documented Firefox-engine pattern) before reopening it and restoring the saved `SessionState`.
- **Single-stream download resume corruption**: resuming a plain (non-segmented) download now starts over instead of appending when the server's `ETag` changed since the last session — appending mismatched bytes silently corrupted the file. The segmented path already had this guard.
- **Segmented download corruption when a server ignores `Range`**: a `200 OK` answer to a ranged segment request is now only accepted for a fresh segment that starts at byte 0; other segments previously could be written from the wrong file offset when a CDN stripped the `Range` header.
- **File-vault containment hardening**: the download vault's path checks now compare full path segments (canonical root + separator), so a sibling directory sharing a name prefix can never be created into, renamed into, or deleted by mistake.

## [1.4.0] - 2026-11-26

### Added
- **Dedicated Multi-Engine Download Manager**: Added full-featured 4-tab Download Manager (`All` | `Torrents` | `Media` | `Files`) supporting any HTTP/HTTPS files, media streams, `.torrent` files, `magnet:` links, and open GeckoView `WebResponse` streams (blobs/authenticated downloads).
- **Segmented Multi-Thread HTTP Engine (`OkHttp` + `RandomAccessFile`)**: Supports 1–16 parallel `Range` byte-segment connections with live thread segment inspection, ETags verification, pause/resume persistence across app restarts, KB/s bandwidth throttling, custom HTTP User-Agent, metered Wi-Fi-only queueing, and automatic Wi-Fi reconnect resume via `ConnectivityManager.NetworkCallback`.
- **Native BitTorrent Engine (`libtorrent4j`)**: Full peer-to-peer BitTorrent & Magnet URI engine supporting DHT/LSD, sequential streaming piece order, per-file priority/selection toggles, live peer/seed counts, configurable upload/download limits, post-completion seeding toggle, and persistent resume state (`arm64-v8a` & `x86_64`).
- **SAB File System & In-App File Explorer**: Added structured SAB Download Vault with full in-app directory browsing, folder creation, renaming, SHA-256 checksum verification, zero-permission `MediaStore.Downloads` export (`Downloads/Simple AI Browser`), custom Storage Access Framework (`OpenDocumentTree`) folder targeting, and `FileProvider` Open/Share intents.
- **Page Media & Link Grabber (`sab-bridge` + Compat)**: Scans live web pages for embedded `<video>`, `<audio>`, `<img>`, `magnet:` links, and `.torrent` / downloadable media URLs with category filtering and batch downloading.
- **Foreground Data-Sync Service & Comprehensive Settings**: Added `SabDownloadService` (`foregroundServiceType="dataSync"`) progress & completion notifications, confirmation prompts, auto-organization by type, and 18 customizable download preferences stored in DataStore.
- **Full Privacy Shield & Hardening Suite**: Added configurable Enhanced Tracking Protection levels (`Off` / `Standard` / `Strict`), real HTTP `DNT: 1` & `Sec-GPC: 1` headers (`webRequest.onBeforeSendHeaders` in `sab-bridge` 1.3.0 + GeckoView `setGlobalPrivacyControl`), `navigator.doNotTrack` / `navigator.globalPrivacyControl` DOM signals, Total Cookie Protection (`dFPI`), unused tracker & bounce tracking cookie purging, URL tracking parameter stripping (`utm_*`, `fbclid`, `gclid`, `igshid`, etc. + *Copy Clean Link*), Fingerprinting Resistance, Local Network Access (LNA) Protection, Safe Browsing toggle, HTTPS-Only enforcement, Encrypted DNS over HTTPS (DoH presets: Cloudflare / Quad9 / AdGuard / Custom + Strict mode), Clear Cookies & History on Exit, and one-tap Cookie Purge inside both `PrivacyShieldSheet` and `SettingsScreen`.
- **Built-in PDF Viewer (`SabPdfViewerOverlay`)**: Native Android `PdfRenderer` + `ParcelFileDescriptor` viewer with `LruCache` page rendering, support for local vault files, `content://` URIs, and HTTP PDFs, `1.0x–3.0x` zoom, page scrubber & jump dialog, Night Paper inverted reading mode, Share, and Open External fallback.
- **Built-in Media Player (`SabMediaPlayerOverlay`)**: Hardware-accelerated `Media3 ExoPlayer 1.11.1` (`media3-exoplayer` + `media3-exoplayer-hls`) supporting local files, vault downloads, HTTP streams, and HLS `.m3u8` video/audio playback with custom Compose controls, ±10s seek, `0.5x–2.0x` playback speed, mute, loop, immersive fullscreen toggle, and lifecycle pause/release.
- **GNU GPL v3.0 License & Author Attribution**: Switched repository license to GNU GPL v3.0 with Section 7(b) attribution preservation crediting **Tamal Mitra (`Raj-Dev-Lab`)**, updated `NOTICE`, `README.md`, and added in-app *License & Author Attribution* details inside Settings.

## [1.3.0] - 2026-11-26

### Added
- **Extension Store (Mozilla Add-ons + GitHub WebExtensions)**: Added a full 3-tab Extension Manager & Store (`Mozilla Store`, `GitHub`, `Installed`) powered by Mozilla's AMO v5 API, GitHub repository/release `.xpi` discovery, and direct `.xpi` / `owner/repo` installation via GeckoView `WebExtensionController`.
- **Automatic & On-Demand Extension Updates**: Added startup auto-update checks (every 12 hours when enabled), native Mozilla update support (`WebExtensionController.update`), GitHub release asset version comparison, per-extension Auto-Update toggles, and a global setting in Settings.
- **Extension Popups, Options & Action Strip**: Added live browser-action toolbar strip in the Opera Menu with badge indicators, in-app `GeckoView` popup sheets (`ExtensionPopupSheet`), extension permission approval dialogs (`Allow` + `Allow in Private Tabs`), and options page navigation.
- **Full GeckoView Web Prompts, Permissions & File Pickers**: Added native Material 3 dialogs for HTTP Basic/Digest Auth, single/multi `<select>` choice lists, HTML `<input type="color">`, date/time pickers, page Share targets, Android `CAMERA`/`RECORD_AUDIO` runtime permission requests, and SAF file uploads (`OpenDocument` / `OpenMultipleDocuments`).

### Fixed
- **Zoom %, Reading Mode & Force Dark (`sab-bridge` 1.2.0)**: Added `"geckoViewAddons"` permission in `manifest.json`, switched `content.js` to reconnectable `connectNative("sabBridge")` ports with single atomic `SYNC_MODES` messages, added DOM-luminance-aware Force Dark (`isPageNativelyDark()`), full-page CSS zoom scaling (`75%–160%`), SPA `MutationObserver` re-application, and Readability-scored Reader Mode layout (`#sab-reader-overlay`).
- **GeckoView Extensions Runtime & Session Stability**: Enabled `extensionsWebAPIEnabled(true)` and `extensionsProcessEnabled(true)`, wired `setTabActive()` switching, implemented content crash/memory-reclaim recovery via `lastSessionState`, and streamed `WebResponse.body` downloads directly into `MediaStore.Downloads`.
- **Browser Reliability & Privacy**: Fixed FIFO prompt queuing with tab-close cancellation, external intent hydration barrier & `MainActivity` intent clearing on rotation, deduplicated History entries, safe *History & Caches Only* clearing that preserves logins/cookies, debounced DataStore tracker counters, and `WebView` compat mode improvements.

## [1.2.1] - 2026-11-26

### Changed
- **Real CI & reproducible builds**: the committed Gradle 9.3.1 wrapper (SHA-256-verified) and the one shared committed debug keystore replace the per-run random key, so debug APKs from every machine and from CI update in place. CI now publishes **per-ABI APKs** (`sab-*-arm64-v8a.apk` for phones, `sab-*-x86_64.apk` for emulators/Chromebooks) plus the universal APK under stable names, and verifies every APK's signature against the fixed certificate fingerprints before anything is attached. Signed release APKs build and attach automatically once the owner adds the three secrets from `docs/KEYSTORE.md` (until then that step is skipped with a notice — CI never turns red because of it).

### Added
- **AGENTS.md** with the project rules for contributors and AI agents, and a pointer to the private project memory.
- **Emulator launch smoke test** (`connectedDebugAndroidTest`) running in CI on an Android emulator (non-blocking).

### Fixed
- Release hygiene: a `v*` tag is refused unless it matches `versionName`, has a `CHANGELOG.md` section and raises `versionCode`; unit tests run **all** test classes; test and lint reports are uploaded on every run.

## [1.2.0] - 2026-11-25

### Added
- **Native Download Manager & Library Tab**: Wired GeckoView `ContentDelegate.onExternalResponse` and Android `DownloadManager` (zero storage permissions on Android 10+) with a new **Downloads** tab inside Library (`Saved` | `History` | `Files`) to inspect, open, and manage downloaded files.
- **One-Handed Bottom Address Bar Mode**: Added Opera-style **Top / Bottom Address Bar** layout switching in Settings so the omnibox and Find-in-Page bar can live directly above the bottom thumb-zone navigation bar.
- **Swipe Address Bar to Switch Tabs**: Swipe horizontally across the address bar pill to jump effortlessly between adjacent open tabs.
- **Session Persistence (Tabs & Tab Islands Restore)**: Upgraded Room database (`version 2` with non-destructive `MIGRATION_1_2`) to persist regular tabs and Tab Islands automatically and restore them on app relaunch (configurable in Settings).
- **Long-Press Link & Media Context Menu**: Wired GeckoView `onContextMenu` into `LinkContextBottomSheet` with *Open in New Tab*, *Open in Tab Island*, *Open in Private Tab*, *Copy Link*, *Download*, and *Share*.
- **Native Web Prompts & Site Permissions**: Wired GeckoView `PromptDelegate` (`alert`, `confirm`, `prompt`) and `PermissionDelegate` (location, notifications, DRM, storage access) into native Material 3 dialogs.
- **True Fullscreen Immersive Video Mode**: Wired GeckoView `onFullScreen` to hide browser chrome and Android system bars cleanly with transient swipe-to-reveal and Back-button exit.
- **Live Page Text Zoom (75%–160%)**: Added inline per-tab text scaling in the Opera Menu (via `sab-bridge` `SET_TEXT_ZOOM`), a live zoom badge in the address bar, and a Default Text Zoom preference in Settings.
- **Enhanced Omnibox & Find-in-Page**: Added one-tap Search Engine Switcher chips, quick copy current URL row, and Find-in-Page match counter (`current/total`) with Previous (`↑`) and Next (`↓`) controls.
- **Live Site Favicons & Tab Island Management**: Added Coil-backed `SiteFavicon` icons with instant monogram fallbacks across Speed Dial, Tab Gallery, Bookmarks, and History, plus Tab Island renaming and long-press tab-to-island reassignment.

## [1.1.1] - 2026-11-25

### Added
- **Dual 64-Bit ABI Support (`arm64-v8a` + `x86_64`)**: Switched to pre-compiled Mozilla GeckoView 161.0 non-omni filtered cleanly to `arm64-v8a` (Android 10+ devices) and `x86_64` (Android emulators) so native GeckoView runs directly on both phones and streaming emulators.
- **Automated GitHub Releases**: CI now automatically publishes downloadable `sab-debug-arm64-x86_64.apk` binaries on every `v*` tag release.

### Fixed
- **Android CI Workflow**: Upgraded GitHub Actions runner to JDK 21, Gradle `9.3.1`, and Android SDK `36.1` to match AGP 9.1.1 and `foojay-resolver-convention:1.0.0`.

## [1.1.0] - 2026-11-25

### Added
- **Native Android Browser Application (`com.simpleaibrowser.sab`)** targeting Android 10+ (`minSdk 29`, `targetSdk 36`).
- **Pre-compiled Mozilla GeckoView 161.0 (`geckoview-arm64-v8a`, non-omni)** rendering adapter with Enhanced Tracking Protection, Safe Browsing, and cookie isolation.
- **Built-in `sab-bridge` WebExtension** (`app/src/main/assets/extensions/sab-bridge/`) enabling Force Dark CSS injection, Reader Focus layout, and future DOM context snapshots.
- **Engine-Agnostic Core (`core/browser/`)** enforcing strict decoupling between the Compose UI shell and engine implementation, plus automatic host ABI compatibility guard.
- **Opera Mobile-Inspired UI Shell**:
  - 5-slot thumb-zone bottom navigation bar with Fast Action Search Orb and live Tab Counter badge.
  - Customizable 4-column Speed Dial Start Page with atmospheric wallpaper and Privacy Shield telemetry.
  - Tab Gallery with Regular, Tab Islands, and Private sections, Grid/List layout toggle, live tab search, automatic Tab Island grouping, and Recently Closed undo.
  - Opera Control Sheet, Privacy Shield Detail Sheet, Bookmarks & History Library, and Browser Settings with GeckoView Diagnostics.
- **Brand Identity & Motion**: Custom adaptive SAB prism logo, circular legacy mipmaps, bundled `Space Grotesk` / `Plus Jakarta Sans` / `JetBrains Mono` typography, 4 Material 3 theme presets, and animated orbital splash reveal.
- **Local Persistence**: Room database (`SabDatabase`) for Speed Dials, Bookmarks, and History; Jetpack DataStore for preferences and shield counters.
- **CI & Documentation**: GitHub Actions Android CI workflow, architecture deep-dive docs, GeckoView guide, and unit/Robolectric tests.

## [1.0.0] - 2026-11-24

### Added
- Initial architecture prototype, Opera UI layout analysis, and GeckoView 159+ technical blueprint.

## [0.1.0] - 2026-11-24

### Added
- Initial repository bootstrap, documentation structure, and MIT license.
