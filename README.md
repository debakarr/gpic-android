<p align="center">
  <img src="docs/images/gpic-icon.png" alt="GPic Android" width="128" height="128">
</p>

<h1 align="center">GPic Android</h1>

<p align="center">
  <b>Back up DJI Action 4 &amp; phone media to Google Photos — fast, resumable, and GPS-intact.</b><br>
  A Material 3 Jetpack Compose Android uploader and on-device video editor backed by the shared <code>gpic-core</code> protocol contract.
</p>

<p align="center">
  <img alt="Kotlin 2.3" src="https://img.shields.io/badge/Kotlin-2.3-7f52ff?style=flat-square&logo=kotlin&logoColor=white">
  <img alt="Jetpack Compose + Material3" src="https://img.shields.io/badge/UI-Jetpack%20Compose%20%7C%20Material3-4285f4?style=flat-square&logo=jetpackcompose&logoColor=white">
  <img alt="Android 8+" src="https://img.shields.io/badge/Android-8.0%2B%20(API%2026)-34a853?style=flat-square&logo=android&logoColor=white">
  <img alt="Media3 1.10" src="https://img.shields.io/badge/Video-Media3%201.10-0e9f9a?style=flat-square">
  <img alt="Protocol" src="https://img.shields.io/badge/protocol-gpic--core%40core--v1-4f46e5?style=flat-square">
  <img alt="License: MIT" src="https://img.shields.io/badge/license-MIT-green?style=flat-square">
</p>

<p align="center">
  <a href="#features">Features</a> ·
  <a href="#everything-in-the-box">Everything in the box</a> ·
  <a href="#under-the-hood">Under the hood</a> ·
  <a href="#get-started">Get started</a> ·
  <a href="#downloads">Downloads</a> ·
  <a href="#documentation">Documentation</a> ·
  <a href="https://github.com/debakarr/gpic-desktop">Desktop &amp; macOS</a> ·
  <a href="https://github.com/debakarr/gpic-ios">iOS</a>
</p>

<p align="center">
  <img src="docs/images/hero-library.svg" alt="GPic Android v2.1.0 showing Nano Banana 3 Material 3 Expressive redesign: full-screen Media Viewer, date-grouped Library grid with pinned UploadTelemetryHeroCard and gradient Upload FAB, and single-bar multi-select mode" width="100%">
</p>

<table>
<tr>
<td width="25%" valign="top">

### Shared protocol
Pinned to [`gpic-core@core-v1`](https://github.com/debakarr/gpic-core) with byte-for-byte synced protobuf schemas, canonical 9-code errors, and conformance fixtures shared with `gpic-desktop`.

</td>
<td width="25%" valign="top">

### Preserves GPS originals
Uses `ACCESS_MEDIA_LOCATION` and `setRequireOriginal` so Android never strips EXIF GPS coordinates, and flags older stripped copies for re-upload.

</td>
<td width="25%" valign="top">

### Safe by default
Strict `DeletePolicy` removes local or camera files only after verified commits, isolates every account's state, and enforces no-retry camera handle safety.

</td>
<td width="25%" valign="top">

### Offline-first & fast
256 MB Coil disk thumbnail cache, 100-hash dedup batches, 20-item commit batches, 256 KB streaming `Content-Range` resume, and AIMD rate pacing.

</td>
</tr>
</table>

## Features

<table>
<tr>
<td width="50%" valign="top">

### Date-grouped Library grid & multi-select
<img src="docs/images/feature-grid.svg" alt="Date-grouped Library media grid with unified indigo-teal Material 3 theme, verified account dot, pinned UploadTelemetryHeroCard, 12dp grid tiles with VIDEO/DNG pills and emerald synced check badges, and gradient Upload FAB" width="100%">
<br><sub>Browse phone, USB-C, and camera media grouped by date with GPic's indigo-to-emerald Material 3 Expressive theme (preserving Android dynamic color), single-row top bar with verified session dot, 12dp rounded grid tiles sporting frosted dark <code>VIDEO</code>/<code>DNG</code> badges and emerald cloud-synced checks, tonal Photos/RAW/Videos filter chips, haptic long-press selection, and a brand-gradient <code>Upload</code> FAB with live count pill.</sub>

</td>
<td width="50%" valign="top">

### Telemetry hero card, progress sheet & Activity
<img src="docs/images/feature-progress.svg" alt="Pinned UploadTelemetryHeroCard with indigo-to-emerald gradient track, tabular speed and ETA, inline All/Not done/Failed pills, honest progress sheet on cancelled runs, copy-error button, and persistent Run History" width="100%">
<br><sub>A pinned <code>UploadTelemetryHeroCard</code> keeps live tabular speed, ETA, brand-gradient progress, and inline <code>All / Not done / Failed</code> filter pills right above the Library grid without duplicating the bottom bar. Expanding opens the honest progress sheet (no false 100% on cancelled or partial runs), resumable cancel confirmation, copy-error buttons, one-tap Retry, and persistent <b>Recent runs</b> history in Activity.</sub>

</td>
</tr>
<tr>
<td width="50%" valign="top">

### Full-screen media viewer
<img src="docs/images/feature-viewer.svg" alt="Full-screen dark media viewer with ContentScale.Fit zoom, swipe-down to dismiss, video playback scrubber, safe system-bar actions, and EXIF Info sheet with video duration" width="100%">
<br><sub>Edge-to-edge dark viewer with <code>HorizontalPager</code> swiping, <code>ContentScale.Fit</code> pinch-to-zoom, swipe-down-to-dismiss, auto-hiding video controls (3s during playback) with pause/replay scrubber, EXIF Info sheet with video duration and GPS coordinates, and safe system-bar actions (<code>Upload</code>, <code>Delete</code>, <code>Add to album</code>) using full account/delete confirmation.</sub>

</td>
<td width="50%" valign="top">

### DJI Action 4 WiFi camera & multi-account targets
<img src="docs/images/feature-camera-accounts.svg" alt="DJI Action 4 CameraHeroConnectionCard with WiFi/USB-C pill, inline Download/Stream toggle, 4-stage stepper, GPS intact transfer rows, Verify and Clean staged strip, and Upload to multi-account picker" width="100%">
<br><sub>Pair DJI Osmo Action 4 via the elevated <code>CameraHeroConnectionCard</code> (<code>WiFi</code>/<code>USB-C</code> transport badge, inline <code>Download | Stream</code> segmented toggle, 4-stage <code>Bluetooth → Approve → WiFi → Ready</code> stepper), inspect transfer rows with <code>Synced</code>/<code>Verified</code>/<code>GPS intact</code> chips and guarded <code>Verify &amp; Clean</code> staging cleanup, and fan out uploads across isolated accounts where invalid credentials stay guarded behind <code>Needs re-link</code> / <code>Fix</code>.</sub>

</td>
</tr>
</table>

## Everything in the box

<table>
<tr>
<td width="33%" valign="top">

#### Date-grouped Grid & Viewer
4-tab navigation shell (`Library`, `Camera`, `Activity`, `Settings`) on neutral dark Material 3 surfaces with a 256 MB Coil thumbnail pipeline, sticky date headers with day-level `Select`/`Deselect` toggles and haptic feedback, single-bar selection mode (`SelectionBottomBar`), and full-screen swipe-down/zoom viewer.

</td>
<td width="33%" valign="top">

#### Multi-Account Targets & Settings
Store multiple `photos.native` accounts in `EncryptedSharedPreferences`, manage them directly from the **Accounts** section in Settings, target one or several valid accounts per run (`Upload to`, with invalid accounts guarded behind `Fix`), confirm destructive **Delete originals after upload** toggles, and isolate caches and rate limits per account.

</td>
<td width="33%" valign="top">

#### DJI WiFi, USB-C & Run History
Direct USB-C OTG / SAF folder access (`View in Library`) plus BLE-to-WiFi camera pairing (`Bluetooth → Approve → WiFi → Ready` stepper, signal strength, camera row preview tap, `CameraNet` socket binding, 64-bit size probing for > 4 GB videos), verified camera SD cleanup, and persistent **Recent runs** history in Activity.

</td>
</tr>
<tr>
<td width="33%" valign="top">

#### Smart Albums & Free Up Space
On-device date clustering suggests Google Photos albums with multi-select batch creation and **Undo** snackbars on dismiss, while **Free up space** backs up media older than N days/weeks/months/years and deletes originals only after exact verification.

</td>
<td width="33%" valign="top">

#### On-Device Video Editor (Media3 + Claude)
CapCut/LightCut-style dark timeline editor with DJI D-Log M `.cube` LUTs, GPU transitions, beat-synced Quick edit, H.264 export to `Movies/GPic`, and optional **Ask Claude** AI edit planning using your own API key.

</td>
<td width="33%" valign="top">

#### Companion Desktop &amp; iOS Apps
Shares the [`gpic-core@core-v1`](https://github.com/debakarr/gpic-core) protocol contract and auth string format with [`gpic-desktop`](https://github.com/debakarr/gpic-desktop) (native macOS SwiftUI app, CLI &amp; TUI) and [`gpic-ios`](https://github.com/debakarr/gpic-ios) (native Swift 6 iPhone &amp; iPad app).

</td>
</tr>
</table>

## Under the hood

- **Contract-driven protocol.** Protobuf schemas (`app/src/main/proto/*.proto`), canonical 9-code `CoreErrorCode` taxonomy, `DeletePolicy`, and conformance fixtures (`CoreConformanceTest`) are pinned via `core.version` to [`debakarr/gpic-core@core-v1`](https://github.com/debakarr/gpic-core) and verified by `scripts/check_core_sync.py`.
- **Batched RPCs & resumable transfer.** Streams 256 KB chunks via `Content-Range` with 24-hour resume state, batches up to 100 SHA-1 duplicate checks and 20 commits per RPC, paces calls with AIMD + HTTP 429 `Retry-After` backoff, and keeps uploads alive via a foreground `UploadService` with wake and WiFi locks.
- **Original GPS & media sniffing.** Checks magic bytes (`MediaSniff`) before hashing to reject fake media/stickers, reads unredacted originals via `OriginalMedia`, and refuses delete-after if location metadata could have been stripped.
- **Stack.** Kotlin 2.3.0, Jetpack Compose + Material 3 (BOM 2026.06.01), Navigation Compose 2.9, Room + KSP, Coil, OkHttp, Protobuf Java, Media3 1.10.1 (`Transformer`, `ExoPlayer`, GLSL effects), `EncryptedSharedPreferences`, and optional `anthropic-java`.

## Get started

Requires **JDK 21** and **Android SDK 37** (`platforms;android-37.0`, `build-tools;37.0.0`, `platform-tools`).

### Build & verify from source

```bash
git clone https://github.com/debakarr/gpic-android.git
cd gpic-android

# Point local.properties at your Android SDK (git-ignored)
export ANDROID_HOME=$HOME/android-sdk
printf 'sdk.dir=%s\n' "$ANDROID_HOME" > local.properties

# Build debug APKs (all 5 ABIs)
make debug

# Run JVM unit tests (including CoreConformanceTest & osmosis fixtures)
./gradlew testDebugUnitTest

# Verify byte-for-byte sync against gpic-core@core-v1
python3 scripts/check_core_sync.py
```

For signed release APKs:

```bash
make keystore          # creates git-ignored local signing key
./gradlew versionApks  # outputs app/build/outputs/apk/versioned/GPic-2.1.0-*.apk
```

### Capture the `photos.native` auth string

On a PC with your phone connected over `adb` (Google Photos installed and signed in):

```bash
make auth-log
# equivalent to:
adb logcat -c
adb logcat | grep -i "photos.native"
```

Open Google Photos on the phone and copy the full `androidId=...&Email=...&Token=...&service=...photos.native` line (a `userinfo.profile` line fails with HTTP 403 and is rejected at save time). In GPic, open the **Account** sheet → **Add account**, paste the full line, and tap **Save**.

## Downloads

Prebuilt signed APKs for every ABI are attached to each [GitHub Release](https://github.com/debakarr/gpic-android/releases):

| APK | Architecture / Target |
|-----|-----------------------|
| `GPic-2.1.0-arm64-v8a.apk` | Modern 64-bit ARM phones (recommended for most devices) |
| `GPic-2.1.0-armeabi-v7a.apk` | Older 32-bit ARM devices |
| `GPic-2.1.0-x86_64.apk` | 64-bit x86 emulators & Chromebooks |
| `GPic-2.1.0-x86.apk` | 32-bit x86 emulators |
| `GPic-2.1.0-universal.apk` | All ABIs bundled in one APK |

Install directly via `adb`:

```bash
adb install -r GPic-2.1.0-arm64-v8a.apk
```

## Security and privacy

- **No telemetry, analytics, or ads.** Uploads communicate exclusively with Google Photos endpoints (`android.googleapis.com/auth`, `photos.googleapis.com`, `photosdata-pa.googleapis.com`).
- **Encrypted credential storage.** Pasted master-token strings (`androidId`/`Email`/`Token`) are stored on-device in `EncryptedSharedPreferences`; short-lived bearer tokens stay in memory only, and app cloud backup is disabled.
- **Per-account state isolation.** Upload history, 24-hour resume caches, 30-day checked caches, album indexes, and rate-limit pacers are stored in per-account directories so switching or removing an account never leaks state across accounts.
- **Original GPS preservation.** Requests `ACCESS_MEDIA_LOCATION` to upload unredacted originals and blocks post-upload deletion whenever a file could have lost EXIF location data.
- **Optional Ask Claude.** Talks to `api.anthropic.com` only when explicitly invoked in the video editor using your own Anthropic API key (stored in `EncryptedSharedPreferences`). Full videos never leave the phone.
- **Unofficial API notice.** Uses the reverse-engineered internal Google Photos mobile API rather than the official Library API. Google may change or restrict it at any time; use at your own risk.

## Documentation

- [`debakarr/gpic-desktop`](https://github.com/debakarr/gpic-desktop): Native macOS SwiftUI app, Python CLI, and Textual TUI
- [`debakarr/gpic-ios`](https://github.com/debakarr/gpic-ios): Native Swift 6 iPhone & iPad companion app
- [`debakarr/gpic-core`](https://github.com/debakarr/gpic-core): Canonical protobuf schemas, protocol specification, and conformance fixtures (`core-v1`)
- [Shared Core Architecture ADR](https://github.com/debakarr/gpic-desktop/blob/master/docs/architecture/0001-shared-core-strategy.md): Contract-only sharing strategy and CI sync gates
- [Auth Linking Research](docs/AUTH_LINKING_RESEARCH.md): Why silent Photos linking is blocked on Android and the CredentialManager plan
- [Developer & AI Context (`AGENTS.md`)](AGENTS.md): Architecture notes, build recipes, video editor internals, and testing guide

## Credits

Built on the protocol reverse-engineering work of [gotohp](https://github.com/xob0t/gotohp) and [google_photos_mobile_client](https://github.com/xob0t/google_photos_mobile_client) by [xob0t](https://github.com/xob0t), with DJI WiFi camera protocol primitives adapted from [osmosis](https://github.com/KonradIT/osmosis) (MIT, see [NOTICE.md](NOTICE.md)).

## License

MIT © 2026 Debakar Roy
