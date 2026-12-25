# TouchBridge

Native Kotlin Android application for local, user-authorised phone-to-tablet and tablet-to-phone remote control, screen viewing, and macOS desktop companion integration.

> **Current Status**: **v1.1.0-unified-personal (`unified` Android app + macOS Desktop)** — Single user-facing **`TouchBridge.apk`** (`com.touchbridge.app`, `versionCode = 7`, `1.1.0-unified-personal`) consolidating Controller, Receiver, and Help & Diagnostics into one calm, beginner-friendly Weave Dark/Light Android app, paired with **`TouchBridge Desktop.app`** (`desktop/release/mac-arm64/TouchBridge Desktop.app`). Legacy `controller`, `receiver`, and `diagnostic` flavors are preserved in source for reference.

## Final User-Facing Installation Artifacts

- **Unified Android App (`TouchBridge.apk`)**: `release/TouchBridge.apk` (`com.touchbridge.app`, `versionCode = 7`, `versionName = "1.1.0-unified-personal"`, `36 MB`)
  - SHA-256: `20aa313ee874da7c984a5e17a9c196754f244951a4d9f45dc9d09fa58158bb10`
  - **Migration note**: Android Keystore identities are scoped per `applicationId`. Unified `TouchBridge` shares `com.touchbridge.app` with the earlier dev-only `TouchBridge Diagnostics` app and installs side-by-side alongside legacy `com.touchbridge.controller` and `com.touchbridge.receiver` (neither is uninstalled automatically). Pair once inside unified `TouchBridge` after installing it on both devices.
- **macOS Desktop App (`TouchBridge Desktop.app`)**: `desktop/release/mac-arm64/TouchBridge Desktop.app` (`1.0.0-personal`, unsigned local Apple Silicon build)
  - Launch: `env -u ELECTRON_RUN_AS_NODE open "desktop/release/mac-arm64/TouchBridge Desktop.app"`

## Legacy Product Flavors & Application IDs (Preserved in Source)

| Flavor | Application ID | App Label | Purpose |
|---|---|---|---|
| `controller` | `com.touchbridge.controller` | `TouchBridge Controller` | Controller UI (`CAMERA` QR scanning scoped only here; zero receiver services) |
| `receiver` | `com.touchbridge.receiver` | `TouchBridge Receiver` | Receiver availability, QR pairing, approval, trust revocation, and readiness |
| `diagnostic` | `com.touchbridge.app` | `TouchBridge Diagnostics` | Development-only M0 hardware/network feasibility suite (`diagnosticRelease` disabled) |

## Environment & SDK Configuration

- **Compile SDK**: `36` | **Target SDK**: `36` | **Minimum SDK**: `29` (Android 10)
- **Gradle**: `8.14.3` | **AGP**: `8.13.0` | **Kotlin**: `2.1.21` | **Compose BOM**: `2025.12.00`
- **Navigation**: `androidx.navigation:navigation-compose:2.9.6`
- **Persistence**: `androidx.datastore:datastore-preferences:1.1.7`
- **M2 Connectivity & Crypto**: `okhttp:4.12.0`, `Java-WebSocket:1.6.0`, `kotlinx-serialization-json:1.8.1`, `zxing:core:3.5.3`, `zxing-android-embedded:4.3.0` (`controller` only), Android Keystore (`EC` `secp256r1` + `AES/GCM/NoPadding`), Android `NsdManager`.

## Build & Test Commands

Ensure `JAVA_HOME` points to JDK 17 or 21 and `local.properties` sets `sdk.dir`. Keep the checkout in a local non-cloud-synced path (avoid macOS iCloud Desktop sync if possible) so duplicate conflict files (`* 2.*`) do not disrupt AAPT2 build intermediates.

```bash
./gradlew \
  :app:testControllerDebugUnitTest :app:testReceiverDebugUnitTest :app:testDiagnosticDebugUnitTest \
  :app:assembleControllerDebug :app:assembleReceiverDebug :app:assembleDiagnosticDebug \
  :app:assembleControllerDebugAndroidTest :app:assembleReceiverDebugAndroidTest :app:assembleDiagnosticDebugAndroidTest \
  :app:lintControllerDebug :app:lintReceiverDebug :app:lintDiagnosticDebug --console=plain
```

## Debug APK Output Locations (`1.0.0-personal`, `versionCode = 6`)

- **Controller**: `app/build/outputs/apk/controller/debug/app-controller-debug.apk`
  - SHA-256: `ffbef551f7a6497a6187d2b5ed34ab910c164bf4233e89a71b7f2ddb0effd086`
- **Receiver**: `app/build/outputs/apk/receiver/debug/app-receiver-debug.apk`
  - SHA-256: `420d5df634dcc5d6fec8175184454c360bf9c69b484bb50fbef69c735861a9ac`
- **Diagnostic**: `app/build/outputs/apk/diagnostic/debug/app-diagnostic-debug.apk`
  - SHA-256: `e82124e6d794297732befa06a1393aa967c1ae87b0ddc62e1a59d2cea99a935e`

### ADB Installation

All three flavors use distinct `applicationId`s and install side-by-side:

```bash
adb -s <DEVICE_1_SERIAL> install -r app/build/outputs/apk/controller/debug/app-controller-debug.apk
adb -s <DEVICE_2_SERIAL> install -r app/build/outputs/apk/receiver/debug/app-receiver-debug.apk
```

## macOS Desktop Companion (`desktop/`, `1.0.0-personal`, D1–D3 & M6)

The macOS companion lives in `desktop/` (`touchbridge-desktop@1.0.0-personal`) using Electron 45, React 19, Vite 8, TypeScript, and the Weave Dark/Light palette. It connects to Android devices over local `adb` and `scrcpy` without bundling GPL binaries inside the app bundle. See [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md) for dependency notices.

### Prerequisites & Local Dependencies

- Apple Silicon / macOS host with Node.js `v22+` (`npm test` / `package:mac`).
- Local Android Platform Tools (`adb` at `~/Library/Android/sdk/platform-tools/adb`, Homebrew, or `$ANDROID_HOME`).
- Local Homebrew `scrcpy` (`brew install scrcpy`, verified with `scrcpy 5.0.1`). `TouchBridge Desktop` injects the resolved `ADB` environment variable and directory into spawned `scrcpy` processes so GUI Finder launches locate `adb` even when LaunchServices omits `~/Library/Android/sdk/platform-tools` from `PATH`.

### Build, Verify, Package & Launch

```bash
cd desktop
npm ci
npm test && npm run typecheck && npm run lint
npm run package:mac
open "release/mac-arm64/TouchBridge Desktop.app"
```

- **Local Packaged App (unsigned personal testing)**: `desktop/release/mac-arm64/TouchBridge Desktop.app` (`identity: null` in `desktop/electron-builder.yml`; not signed or notarized for external distribution).
- **Development Launch Note**: If running inside a parent IDE/terminal that sets `ELECTRON_RUN_AS_NODE=1`, clear it before launching the Electron binary directly (`env -u ELECTRON_RUN_AS_NODE open "release/mac-arm64/TouchBridge Desktop.app"`).
- **USB & Wireless Debugging**: USB devices enumerate automatically once USB Debugging RSA authorization is accepted. For Wi-Fi, enable **Developer Options -> Wireless Debugging** on Android, select discovered mDNS entries if the LAN permits multicast, or enter the Android IP & port in **Authorized Wireless Debugging** (and 6-digit pairing code + pairing port under **First-Time Pair** when required). Legacy `adb tcpip 5555` is never used.
- **Live Window Controls & Restart-Required Settings**: Theme (`dark`/`light`/`system`) applies immediately and workspace arrangement (`side_by_side`, `cascade`, `default`) re-tiles active sessions. Quality preset (`ultra`, `balanced`, `low_bandwidth`, `custom`), resolution cap, bitrate, FPS cap, `viewOnly`, `alwaysOnTop`, `inputMode` (`sdk`/`uhid`), audio, stay-awake, turn-screen-off, orientation lock, and `--print-fps` apply when opening a new window or clicking **Restart Window**.

### Known D1 Limitations & Troubleshooting

- **Campus/Enterprise mDNS isolation**: Networks that block multicast (`adb mdns services` returns empty) require manual **Device Wi-Fi IP Address + Port** entry.
- **No external distribution signing or bundled binaries**: Third-party GPL/LGPL redistribution (`scrcpy`, `ffmpeg`) and macOS notarization are deferred to `M6`.
- **`Missing adb / scrcpy` or Finder launch errors**: Install via Homebrew / Android SDK Platform Tools or set custom binary paths inside **Settings**.
- **`Unauthorized` / `Offline` / wireless drop**: Re-accept the RSA dialog on Android for USB or reconnect using the current Wireless Debugging port shown on Android (ports rotate across Wi-Fi toggles).

## Documentation Index

- [Architecture](docs/ARCHITECTURE.md)
- [Protocol](docs/PROTOCOL.md)
- [Security](docs/SECURITY.md)
- [M2 Protocol & Security Specification](docs/PROTOCOL_SECURITY.md)
- [Roadmap](docs/ROADMAP.md)
- [Testing](docs/TESTING.md)
- [Third-Party Licenses](THIRD_PARTY_LICENSES.md)

## Quick Start User Guide (Personal Release)

1. **Install Android APKs**: Install `app-controller-debug.apk` and/or `app-receiver-debug.apk` on each Android 10+ device (both can coexist side-by-side). After upgrading via `adb install -r`, toggle **Settings → Accessibility → Installed apps → TouchBridge Receiver** OFF and back ON if Android places the service in a crashed/pending state.
2. **Pair & Connect**: On the Receiver, tap **Start Receiver Availability → Start Pairing Session**. On the Controller, open **Devices → Scan Receiver QR Code** (or use Manual IP:Port if campus Wi-Fi blocks mDNS). Confirm the verification code and tap **Approve** on the Receiver.
3. **Remote Control & Live Screen**: On the Receiver, tap **Allow Remote Control** (requires `Active & Gesture Ready`) and **Share Screen (Live View)** (accept Android's **Start now** MediaProjection dialog). On the Controller, open **Live Screen** or **Touchpad**. Tap **Stop Screen Sharing** or **Disconnect Controller** on the Receiver to stop immediately at any time.
4. **macOS Desktop Companion**: Launch `env -u ELECTRON_RUN_AS_NODE open "desktop/release/mac-arm64/TouchBridge Desktop.app"`. Connect Android devices via USB Debugging or **Authorized Wireless Debugging**, launch independent `scrcpy` windows, drag-and-drop files via **File Transfer (D2)**, or use **Shared Clipboard / Universal Input / Workspace Profiles (D3)**.
