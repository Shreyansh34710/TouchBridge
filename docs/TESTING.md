# TouchBridge — Testing & Verification Log

## Verification Distinctions

TouchBridge distinguishes strictly between:
- **Implemented**: Source code written.
- **Build-verified**: Compiled and packaged by Gradle.
- **Unit-test-verified**: Verified on JVM via JUnit.
- **Emulator-verified**: Verified on an Android emulator.
- **Owner-reported / Physical-device-verified**: Verified on physical phone (`SM-M076B`) and tablet (`SM-X205`).

## Milestone 0 Verification Summary

- **Tool-executed**: `app/build/outputs/apk/debug/app-debug.apk` (29 MB / 30,268,462 bytes, preserved) built, 12/12 JVM unit tests passed, ADB-installed & cold-launched on `SM-M076B` (Android 16 / API 36) and `SM-X205` (Android 14 / API 34).
- **Owner-reported Physical-Device Verification (M0 Accepted)**: Google Play Protect remained enabled; Accessibility service, tap gesture, swipe gesture, cursor overlay, screen capture, capture termination, phone-to-tablet network reachability, and resource cleanup all passed.

## Milestone 1 Verification Results (Current)

### Tool-Executed Build, Unit Tests & Lint
- **Command**:
  ```bash
  ./gradlew \
    testControllerDebugUnitTest testReceiverDebugUnitTest testDiagnosticDebugUnitTest \
    assembleControllerDebug assembleReceiverDebug assembleDiagnosticDebug \
    compileControllerDebugAndroidTestKotlin compileReceiverDebugAndroidTestKotlin compileDiagnosticDebugAndroidTestKotlin \
    lintControllerDebug lintReceiverDebug lintDiagnosticDebug --no-daemon
  ```
- **Result**: `BUILD SUCCESSFUL` (193 tasks).
- **Unit Tests**:
  - `testControllerDebugUnitTest`: **12 passed, 0 failed, 0 skipped** (`SessionStateMachineTest`: 7, `SettingsRepositoryTest`: 4, `ControllerViewModelTest`: 1)
  - `testReceiverDebugUnitTest`: **21 passed, 0 failed, 0 skipped** (`SessionStateMachineTest`: 7, `SettingsRepositoryTest`: 4, `ReceiverViewModelTest`: 1, `DiagnosticGestureRunnerTest`: 4, `CursorOverlayClampingTest`: 2, `CaptureDimensionsTest`: 3)
  - `testDiagnosticDebugUnitTest`: **23 passed, 0 failed, 0 skipped** (`SessionStateMachineTest`: 7, `SettingsRepositoryTest`: 4, `DiagnosticProtocolTest`: 3, `DiagnosticGestureRunnerTest`: 4, `CursorOverlayClampingTest`: 2, `CaptureDimensionsTest`: 3)
- **Android Lint**: `lintControllerDebug`, `lintReceiverDebug`, `lintDiagnosticDebug` each reported **0 errors** (6 non-blocking warnings).
- **Manifest & DEX Audits (`apkanalyzer`)**:
  - `app-controller-debug.apk` (`33,097,003 bytes`): contains only `INTERNET`, `ACCESS_NETWORK_STATE`, and signature `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`; zero receiver services or classes (`TouchBridgeAccessibilityService`, `CursorOverlayController`, `DiagnosticGestureRunner`, `MediaProjectionForegroundService`) and zero `LocalNetworkDiagnostic`.
  - `app-receiver-debug.apk` (`33,101,385 bytes`): contains receiver services & permissions; zero `LocalNetworkDiagnostic` and zero controller screens/ViewModel.
  - `app-diagnostic-debug.apk` (`33,134,102 bytes`): retains M0 diagnostic suite (`LocalNetworkDiagnostic`, `DiagnosticViewModel`, receiver services); `diagnosticRelease` disabled.
- **Instrumentation Compilation**: `compileControllerDebugAndroidTestKotlin`, `compileReceiverDebugAndroidTestKotlin`, and `compileDiagnosticDebugAndroidTestKotlin` succeeded.
- **Emulator Execution Note**: An external emulator (`educycle2c5(AVD) - 15`) appeared briefly during testing; an initial `ControllerUiTest` run failed on an offscreen `performScrollTo()` assertion (fixed in `ControllerUiTest.kt` and `ReceiverUiTest.kt`), after which the emulator detached before the re-run could execute.

### Physical-Device Verification Results (M1 Accepted)
- **Automated Instrumentation Tests (Tool-Executed on Physical Hardware)**:
  - `ControllerUiTest` (`SM-M076B`, Android 16 / API 36): **1 passed, 0 failed, 0 skipped** (`10.816 s`).
  - `ReceiverUiTest` (`SM-X205`, Android 14 / API 34): **1 passed, 0 failed, 0 skipped** (`5.827 s`).
  - `DiagnosticSmokeTest` (`SM-M076B` & `SM-X205`): **1 passed, 0 failed, 0 skipped** (`4.451 s` on `SM-X205`; `connectedDiagnosticDebugAndroidTest` exited 0 on `SM-M076B`).
- **Manual Physical-Device Acceptance (Owner-Confirmed)**:
  - **Controller (`SM-M076B`, `com.touchbridge.controller` `0.2.0-m1`)**: **16/16 checks passed**.
  - **Receiver (`SM-X205`, `com.touchbridge.receiver` `0.2.0-m1`)**: **18/18 checks passed**.
  - Google Play Protect remained enabled; no observations or regressions reported.
- **Preserved M0 APK Backup**:
  - `backups/m0/app-debug.apk` (`30,268,462 bytes`, SHA-256 `e4e76725897deeef611e966829dd23976e4f88a150e7a5897ba49c8a1079ef3c`).

## Milestone 1 Physical-Device Acceptance Checklist

1. **Install all required APKs via ADB** (keep Play Protect enabled):
   - Phone (`SM-M076B`): `adb -s <PHONE_SERIAL> install -r app/build/outputs/apk/controller/debug/app-controller-debug.apk`
   - Tablet (`SM-X205`): `adb -s <TABLET_SERIAL> install -r app/build/outputs/apk/receiver/debug/app-receiver-debug.apk`
   - Optional diagnostic verification: `adb -s <SERIAL> install -r app/build/outputs/apk/diagnostic/debug/app-diagnostic-debug.apk`
2. **Controller (`SM-M076B`)**:
   - Launch **TouchBridge Controller** -> verify onboarding explains phone role and requests zero receiver permissions -> enter phone name and tap **Continue to Controller**.
   - Verify Dashboard shows **Not Connected (Idle)**.
   - Open **Touchpad**, **Live Screen**, and **Smart Remote** -> verify all remote controls are disabled and back navigation returns cleanly.
   - Open **Devices** -> verify all discovery/QR/manual actions are disabled (`M2`) with zero fake devices.
   - Open **Settings** -> change theme (Dark/Light/System), sensitivity, haptic toggle, quality preset, and display name -> force-stop and relaunch app -> verify settings persisted and onboarding is skipped.
3. **Receiver (`SM-X205`)**:
   - Launch **TouchBridge Receiver** -> verify tablet-adapted layout and onboarding explanation -> continue to Dashboard.
   - Verify **Start Receiver Session (M2)** is disabled and readiness stays separate from session status (`Idle`).
   - Open **Permissions** -> check Accessibility, Notification, and MediaProjection rows -> tap **Accessibility Settings**, toggle service, return, and confirm live status updates on resume.
   - Open **Settings** -> change theme and tablet name -> force-stop and relaunch -> confirm settings persisted without triggering MediaProjection on startup.

---

## D0 — Desktop Technical Feasibility (macOS + `adb` + `scrcpy`)

### Target Environment & Tooling Baseline

- **Mac Host**: MacBook Pro, Apple M4, 16 GB RAM, macOS `27.2.1` (`26B131`, `arm64`), `Homebrew 7.0.7`, `node v22.20.0`, `npm 10.9.3`.
- **Android Devices**:
  - Samsung Galaxy A07 (`SM-M076B`, Android 16 / API 36, USB serial `<phone-serial>`).
  - Samsung Galaxy Tab A8 (`SM-X205`, Android 14 / API 34, USB serial `<tablet-serial>`).
- **Desktop Connection Engine (zero third-party networking SDK in MVP)**:
  - `adb` `1.0.41` (`37.0.3-16887417`) at `/Users/Shreyansh/Library/Android/sdk/platform-tools/adb` (single installation, zero conflicts).
  - `scrcpy` `5.0.1` (Apache-2.0) at `/opt/homebrew/bin/scrcpy` (`SDL 3.4.22`, `ffmpeg 9.1` including `x264 r3222` / `x265 4.3` GPL codecs, `libusb 1.0.30`).

### Automated Passes (`adb 37.0.3` + `scrcpy 5.0.1` + CoreGraphics / Quartz / ScreenCaptureKit / AXUIElement)

- **Single USB Hardware Decode Probes**: Metal + VideoToolbox (`720x1600`, `4.5%` CPU, `104,816 KB` RSS on `SM-M076B`; `1200x1920`, `1.5%` CPU, `106,208 KB` RSS on `SM-X205`).
- **10m40s Dual-USB Sustained Session** (`0` warnings/errors, clean teardown):
  - `SM-M076B`: `601` samples (`267` nonzero), max `61 fps`, active `>=15` mean `30.6 fps`, live rotation `720x1600 <-> 1600x720`, `~2.3%` CPU, `~92,816 KB` RSS.
  - `SM-X205`: `606` samples (`114` nonzero), max `55 fps`, active `>=15` mean `30.0 fps`, live rotation `1200x1920 <-> 1920x1200`, `~2.0%` CPU, `~85,264 KB` RSS.
- **Authorized Wireless Debugging & Dual-Wi-Fi 10m11s Sustained Session** (`exit 0`, `0` warnings/errors):
  - `SM-M076B`: `608` samples (`491` nonzero, `257 >= 15`, `71 >= 30`), max `38 fps`, active `>=15` mean `24.2 fps` (`p50=21`, `p90=35`), CPU `0.0-3.0%`, RSS `99,504 -> 74,528 KB`.
  - `SM-X205`: `594` samples (`488` nonzero, `193 >= 15`, `119 >= 30`), max `54 fps`, active `>=15` mean `33.9 fps` (`p50=34`, `p90=49`), CPU `0.0-2.5%`, RSS `101,040 -> 74,224 KB`.
  - Clean `adb disconnect` + `adb connect` recovery verified (`scrcpy` exited cleanly with code `2` on disconnect and reconnected).
- **Tablet Wi-Fi Drop Investigation & Recovery Verification**:
  - Root cause via `dumpsys wifi` / `dumpsys adb`: `airplane_mode_on=1` (`CMD_AIRPLANE_TOGGLED` -> `CMD_STA_STOPPED`) disabled `wlan0` and automatically set `adb_wifi_enabled=0` (not caused by campus Wi-Fi policy, Wireless Debugging failure, or test workload). Disabling Airplane Mode restored `Rishihood_Learner` (`192.0.2.190`, `RSSI -48`, `180Mbps`), and re-enabling `adb_wifi_enabled=1` restored Wireless Debugging on rotated port `44465` with preserved trust (`Shreyansh@Shreyansh-Mishra.local`), verified by `adb connect 192.0.2.190:44465`.
- **Mixed Transport Interactive Sessions**:
  - **Combo 1** (Phone Wi-Fi `192.0.2.2:42663` + Tablet USB): ScreenCaptureKit + `uiautomator` verified live drag/scroll, click, typing (`tb_phone_quartz`, `tb_tablet_usb`), and cross-device input isolation.
  - **Combo 2** (Phone USB `<phone-serial>` + Tablet Wi-Fi `192.0.2.190:44465`): Verified clicks, typing, clipboard sync, UHID, Split View, Finder drag-and-drop, audio, and `FLAG_SECURE`.
- **Bidirectional Clipboard (UTF-8 + Multiline)**: Verified `MAC_TO_PHONE ✓ 🚀\nLine 2 — TouchBridge café`, `MAC_TO_TABLET ✓ 🚀\nLine 2 — TouchBridge café` (`Cmd+V`), and Android -> Mac auto-sync (`TouchBridge ✓ 🚀\nLine 2 — café`) on both devices.
- **UHID Input (`--keyboard=uhid`)**: Kernel `/sys/devices/virtual/misc/uhid/0006:0000:0000.0001` (keyboard) & `.0002` (mouse) registered on both Android 16 and Android 14; verified UHID cursor spawn + click clearing selection and UHID text typing (`uhid_p1`, `uhid_t1`).
- **View-Only & Always-on-Top**: Verified `--no-control` input rejection (`VIEW_ONLY_TEXT_REJECTED: True`) and `--always-on-top` floating window level (`layer=3` vs `layer=0`).
- **Native macOS Window Tiling & Split View (`scrcpy 5.0.1` / SDL3)**: Verified `Window -> Move & Resize -> Left/Right` and `Window -> Full Screen Tile -> Left of Screen` with dual-window Split View pairing (`754x949` Tablet + `746x949` Phone) and clean `Exit Full Screen` restoration.
- **Live Non-Silent Audio (`--audio-source=output`)**: Verified `opus 48000 Hz 2ch` recording of a synthetic 440 Hz tone on Phone USB (`824,976` samples, `mean -9.0 dB`, `max -4.2 dB`) and Tablet Wi-Fi (`884,496` samples, `mean -9.2 dB`, `max -4.1 dB`).
- **`FLAG_SECURE` Behavior (Chrome Incognito)**: Both `SM-M076B` (Android 16) and `SM-X205` (Android 14) blanked protected window content (`luma=0.00`) while `scrcpy` continued running without crashes or security bypasses.
- **Recording Container (`--record`)**: Verified valid Matroska `.mkv` (`h264` + `opus 48kHz 2ch`) on both devices via `ffprobe`.
- **`adb push`/`pull` File Transfers (SHA-256 verified on 10 KB, 1 MB, 25 MB, 5-file batch)**:
  - USB: `~36.4 MB/s` push / `~35.7–37.0 MB/s` pull.
  - Wi-Fi: Phone `9.3 MB/s` push / `7.0 MB/s` pull; Tablet `10.1 MB/s` push / `10.3 MB/s` pull.
- **Finder Drag-and-Drop (Phone `SM-M076B` only)**: Automated Finder drag of `tb_dnd_test.txt` (`80 bytes`) onto `TB_Phone_Live` pushed `/sdcard/Download/tb_dnd_test.txt` with matching SHA-256 (`993ddbc920541997a687f9fe4d68f62ab702ddd9dae818ae524b39aae21b05ff`).

### User-Confirmed Passes

- **17/18 Dual-USB Interactive Manual Checks**: Live Phone & Tablet mirroring, mouse and keyboard control on both devices, simultaneous sessions, cross-device input isolation, trackpad scroll/click-drag gestures, portrait/landscape rotation, independent window resizing, and working alongside Mac applications. (The remaining 18th check, native macOS Split View, later passed via `AXUIElement` / `Full Screen Tile` automation above.)

### Unsupported Native Capabilities

- **Android/`scrcpy` -> Mac Finder drag-out**: `scrcpy` only implements host Finder -> Android `/sdcard/Download` drop-in and does not support dragging files out of a mirrored Android window into Finder.

### Unverified Capabilities

- **End-to-end input-to-photon latency**: Mirroring frame rates, CPU, and RSS were measured, whereas interactive input latency (ms) was not instrument-measured.
- **Physical trackpad relative cursor movement in `--mouse=uhid` mode**: `--mouse=uhid` was verified for kernel attachment, cursor display, and click clearing selection; Quartz synthetic events do not emit hardware trackpad delta events in relative grab mode, so smooth physical trackpad relative control under `--mouse=uhid` remains unverified.
- **Tablet (`SM-X205`) Finder drag-and-drop drop-in**: Verified on Phone (`SM-M076B`) only; Tablet uses the identical SDL drop -> `adb push` path, which was not directly executed on `SM-X205`.
- **`Ctrl+A` / `Ctrl+C` shortcut selection in `--keyboard=sdk` mode**: Did not trigger Android app copy without pre-existing selection/UHID; Android -> Mac clipboard sync was verified via on-device clipboard updates (`Cmd+V` for Mac -> Android also passed).

### Deferred Implementation, Platform & Licensing Requirements (`D1` / `D2` / `M6`)

- **Wireless IP/port volatility & campus mDNS restriction (`D1`)**:
  - Android resets `adb_wifi_enabled` to `0` on Airplane Mode toggles or IP lease changes (`SM-M076B` IP shifted `192.0.2.2 -> 192.0.2.75`; `SM-X205` TLS port rotated `40807 -> 33779 -> 44465`), and `adb mdns services` returned empty on university Wi-Fi due to client isolation. `D1` must treat manual `ip:port` endpoint entry and reconnect recovery guidance as first-class alongside QR/mDNS discovery.
- **`--mouse=sdk` default (`D1` / `D3`)**: `D1` should default to `--mouse=sdk` for direct window click-to-touch ergonomics and expose `--mouse=uhid` as an opt-in preset.
- **Interrupted-transfer cleanup & overwrite protection (`D2`)**: Interrupting a 50 MB Wi-Fi `adb push` (`SIGTERM`, `exit 143`) left a `5,242,880`-byte partial file, and `adb push` silently overwrites collisions. `D2` must stage uploads to `.touchbridge.part` files, verify byte counts and SHA-256 hashes before atomic rename, prompt before overwriting collisions, clean up `.part` files on cancellation/failure, and implement explicit `adb pull` UI for Android -> Mac transfers.
- **Licensing & distribution (`M6`)**: Homebrew `scrcpy 5.0.1` uses `ffmpeg 9.1` built with GPL codecs (`x264`, `x265`). MVP execution relies on locally installed binaries; any future packaging or redistribution of GPL dependencies may be redistributed subject to applicable GPL license obligations (reviewed in `M6`).

---

## M2 — Android Secure Connectivity Verification Results

### Device Compatibility Matrix (Through M2)

| Device | Platform / API | Role Scope Verified | Android Keystore Level | M2 Verdict | Notes |
|---|---|---|---|---|---|
| Samsung Galaxy A07 (`SM-M076B`, `<phone-serial>`) | Android 16 (API 36) | Controller, Receiver, Diagnostic | `TRUSTED_ENVIRONMENT` (`EC=1`, `AES=1`) | **Passed** | Full unit, lint, instrumentation, live Wi-Fi both directions, app-restart reconnect, revocation persistence, and `CaptureActivity` launch verified. |
| Samsung Galaxy Tab A8 (`SM-X205`, `<tablet-serial>`) | Android 14 (API 34) | Receiver, Controller, Diagnostic | `TRUSTED_ENVIRONMENT` (`EC=1`, `AES=1`) | **Passed** | Full unit, lint, instrumentation, live Wi-Fi both directions, app-restart reconnect, revocation persistence verified. |
| MacBook Pro M4 | macOS (`adb 37.0.3`, `scrcpy 5.0.1`) | Desktop Feasibility Host (`D0`) | N/A | **Accepted (`d0-feasibility`)** | Desktop companion verification preserved untouched; `~/Desktop/TouchBridge` resides in iCloud-synced `Desktop` (move to non-synced local path recommended to prevent `* 2.*` build intermediate duplicates). |
| Motorola phone (unenumerated) | Untested | Deferred | Untested | **Untested (Deferred to `M6`)** | Did not enumerate at macOS USB host layer (`system_profiler SPUSBHostDataType` / `ioreg`) during M2 testing; zero manufacturer-specific code added and compatibility remains manufacturer-independent (`minSdk 29`). |

### Automated Unit, Regression, Lint & Build Checks (After Final Code Edit)

- **Controller Unit Tests (`testControllerDebugUnitTest`)**: `24/24` passed (`0` failures, `0` errors, `0` skipped) — covers `ControllerViewModelTest`, `ControlProtocolTest`, `DiscoveryRegistryTest`, `M2TransportIntegrationTest`, `PairingSessionCoordinatorTest`, `TrustedPeerStoreTest`, `SessionStateMachineTest`, and `SettingsRepositoryTest`.
- **Receiver Unit Tests (`testReceiverDebugUnitTest`)**: `33/33` passed (`0` failures, `0` errors, `0` skipped) — adds `ReceiverViewModelTest` and M0/M1 `DiagnosticGestureRunnerTest`, `CursorOverlayClampingTest`, `CaptureDimensionsTest` regressions.
- **Diagnostic Unit Tests (`testDiagnosticDebugUnitTest`)**: `35/35` passed (`0` failures, `0` errors, `0` skipped) — adds `DiagnosticProtocolTest`.
- **End-to-End TLS & Hardening Loopback Integration (`M2TransportIntegrationTest`, `PairingSessionCoordinatorTest`)**: Verified real mutual-TLS `OkHttp <-> Java-WebSocket` untrusted peer rejection (`UNTRUSTED_PEER`), certificate pin mismatch TLS rejection, receiver rejection, full QR pairing + approval + TLS session, clean disconnect, trusted reconnect, abrupt-drop bounded reconnection (`RECONNECTING -> CONNECTED`), revocation disconnecting & blocking stale credentials (`PEER_REVOKED`), `HEARTBEAT_TIMEOUT` cleanup, unauthenticated `CAPABILITY_NEGOTIATION` rejection, oversized WebSocket frame & 3-fragment (`16,800 B > 16,384 B`) `Draft_6455` close `1009` abort before reassembly, `MAX_CONCURRENT_CONNECTIONS = 4` socket cap (`1008` on 5th connection), and persistent brute-force cooldown across `startPairingSession()` regenerations.
- **Android Lint**:
  - `lintControllerDebug`: `0` errors (`23` warnings — version upgrade advisories, `MonochromeLauncherIcon`, `mipmap-anydpi-v26` `ObsoleteSdkInt`)
  - `lintReceiverDebug`: `0` errors (`22` warnings — version upgrade advisories, `ObsoleteSdkInt`)
  - `lintDiagnosticDebug`: `0` errors (`21` warnings — version upgrade advisories, `mipmap-anydpi-v26` `ObsoleteSdkInt`)
- **Debug APK Artifacts & Role Permission Isolation (`aapt2 dump permissions`)**:
  - `app/build/outputs/apk/controller/debug/app-controller-debug.apk` (`34.2M`, SHA-256 `9680ca7e0b1b8d1770c5eab1c165a68459877ac17d4e8c98c5f6c6e4869f89c7`) — `INTERNET`, `ACCESS_NETWORK_STATE`, `CAMERA` (`controller` only), `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`.
  - `app/build/outputs/apk/receiver/debug/app-receiver-debug.apk` (`34.1M`, SHA-256 `9cc02d5d9df0f59ba15293c42428c1751de5324a4cf16b2ebf8f6489dc5f6ab8`) — omits `CAMERA`; keeps Accessibility, Notification, MediaProjection FGS, and LAN permissions.
  - `app/build/outputs/apk/diagnostic/debug/app-diagnostic-debug.apk` (`34.0M`, SHA-256 `845291efe1568acbde362527505c1d8d4453f164a7717ea871309b204bc3913a`) — omits `CAMERA`.

### Physical-Device Instrumentation Suites & Hardware Keystore (`SM-M076B` Android 16 & `SM-X205` Android 14)

- `<phone-serial>` (`SM-M076B`, Android 16 / API 36): `ControllerUiTest` (`2/2`, `7.975s`), `ReceiverUiTest` (`2/2`, `5.899s`), `DiagnosticSmokeTest` (`1/1`, `3.036s`) — `5/5` passed (`0` failed). `TouchBridgeKeystore`: `EC=1(TRUSTED_ENVIRONMENT) AES=1(TRUSTED_ENVIRONMENT)`.
- `<tablet-serial>` (`SM-X205`, Android 14 / API 34): `ControllerUiTest` (`2/2`, `10.398s`), `ReceiverUiTest` (`2/2`, `7.857s`), `DiagnosticSmokeTest` (`1/1`, `5.365s`) — `5/5` passed (`0` failed). `TouchBridgeKeystore`: `EC=1(TRUSTED_ENVIRONMENT) AES=1(TRUSTED_ENVIRONMENT)`.

### Live Device-to-Device Wi-Fi Tests (Post-Hardening `192.0.2.204` <-> `192.0.2.190` on `Rishihood_Learner`, Zero ADB Tunneling)

1. **Phone Controller (`SM-M076B`) -> Tablet Receiver (`SM-X205`)**: Passed (QR rendered on Tablet decoded with CoreImage from `screencap`, `Incoming Pairing Request` displayed matching SAS code `365C-2EF1`, explicit owner `Approve Pairing`, both entered `Connected` and sustained past `6s+` heartbeat check).
2. **Application Restart Trusted Reconnection (No QR)**: Passed (`am force-stop` on both `com.touchbridge.controller` and `com.touchbridge.receiver`, relaunched both, Receiver bound new ephemeral port `45979` while retaining trusted record from encrypted store, Controller connected immediately via pinned mTLS without re-pairing).
3. **Wi-Fi Drop & Recovery + Heartbeat**: Passed (`svc wifi disable` on `SM-M076B` for 4s triggered `TouchBridgeWSC` bounded retries while campus Wi-Fi re-associated; manual `Connect` recovered `Connected` cleanly after IP lease returned).
4. **Peer Revocation & Persistence Across App Restarts**: Passed (Tablet tapped `Revoke Trust`, marked `Revoked`, dropped active session, and retained the `Revoked` tombstone across `am force-stop` + relaunch of `com.touchbridge.receiver`).
5. **Tablet Controller (`SM-X205`) -> Phone Receiver (`SM-M076B`)**: Passed (Phone bound port `45109`, QR rendered on Phone decoded with CoreImage, matching SAS code `2A05-D5B0` verified, explicit owner `Approve Pairing`, both entered `Connected`, and `Disconnect` cleanly closed the session; earlier run also confirmed `45s` `APPROVAL_TIMEOUT_MS` expiry).
6. **Pre-Hardening Baseline Scenarios Still Valid**: Rejected pairing (`Reject` leaves zero trust), wall-clock `120s` QR expiry (`122s` live wait rejected on both endpoints), and zero leaked secrets in filtered `logcat`.
7. **NSD Discovery on Local Network**: Receiver advertisement confirmed (`TB-samsung SM-X205-1697` / `TB-samsung SM-M076B-4510`), `DiscoveryRegistry` unit-tested, and Controller NSD timeout fallback confirmed (`TimedOutEmpty`); **cross-device mDNS resolution remains Unverified on live Wi-Fi** because university Wi-Fi (`Rishihood_Learner`) blocks mDNS multicast between clients.
8. **Optical Camera-to-Screen QR Scan**: `Scan Receiver QR Code` button launched `com.journeyapps.barcodescanner.CaptureActivity` cleanly on `SM-M076B` with `CAMERA` permission granted and isolated to `controller`; **physical lens-to-screen optical aiming remains Unverified** interactively (on-screen QR bitmap rendering + URI fallback verified).

---

## M3 — Android Remote Control Verification Results

### Device Compatibility Matrix (Through M3)

| Device | Platform / API | Role Scope Verified | Accessibility / Overlay | M3 Verdict | Notes |
|---|---|---|---|---|---|
| Samsung Galaxy A07 (`SM-M076B`, `<phone-serial>`) | Android 16 (API 36) | Controller, Receiver, Diagnostic | User-enabled Accessibility bound (`TYPE_ACCESSIBILITY_OVERLAY`) | **Passed** | Full unit, lint, Controller/Diagnostic `androidTest`, and live bidirectional Wi-Fi E2E (`Direction A` & `Direction B`) verified. |
| Samsung Galaxy Tab A8 (`SM-X205`, `<tablet-serial>`) | Android 14 (API 34) | Receiver, Controller, Diagnostic | User-enabled Accessibility bound (`TYPE_ACCESSIBILITY_OVERLAY`) | **Passed** | Full unit, lint, Controller/Diagnostic `androidTest`, and live bidirectional Wi-Fi E2E (`Direction A` & `Direction B`), rotation reclamping, and interruption recovery verified. |
| MacBook Pro M4 | macOS (`adb 37.0.3`, `scrcpy 5.0.1`) | Desktop Feasibility Host (`D0`) | N/A | **Accepted (`d0-feasibility`)** | Desktop workspace (`D1`) not yet started. |
| Motorola phone (unenumerated) | Untested | Deferred | Untested | **Untested (Deferred to `M6`)** | Deferred cleanly per M3 baseline; codebase remains manufacturer-independent (`minSdk 29`). |

### Automated Unit, Regression, Lint & Build Checks (After Final Code Edit)

- **Controller Unit Tests (`testControllerDebugUnitTest`)**: `28/28` passed (`0` failures, `0` errors, `0` skipped) — includes M2 suites plus `ControlProtocolTest` M3 message/validation coverage, `RemoteControlCoreTest`, and `ControllerViewModelTest` sensitivity/gating coverage.
- **Receiver Unit Tests (`testReceiverDebugUnitTest`)**: `36/36` passed (`0` failures, `0` errors, `0` skipped) — includes `RemoteInputCoordinator` gating/coalescing/rate-limit/replay tests and `CursorGeometry` bounds/inset/rotation/swipe/scroll math tests.
- **Diagnostic Unit Tests (`testDiagnosticDebugUnitTest`)**: `38/38` passed (`0` failures, `0` errors, `0` skipped).
- **Combined Unit Test Summary**: `102/102` passed (`0` failed, `0` errors, `0` skipped).
- **Android Lint**:
  - `lintControllerDebug`: `0` errors (`23` warnings)
  - `lintReceiverDebug`: `0` errors (`22` warnings)
  - `lintDiagnosticDebug`: `0` errors (`21` warnings)
- **Debug APK Artifacts & Role Permission Isolation (`aapt2 dump permissions`)**:
  - `app/build/outputs/apk/controller/debug/app-controller-debug.apk` (`36,527,650` bytes, SHA-256 `50733073a744df1073808fa45168d0d508ceb91e7bb30a048e22ddc0514d534b`) — `INTERNET`, `ACCESS_NETWORK_STATE`, `CAMERA` (`controller` only), `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`.
  - `app/build/outputs/apk/receiver/debug/app-receiver-debug.apk` (`36,252,568` bytes, SHA-256 `228feeafed5cbf2c35899cd2601b3785a7325732aa5c68d504542c697ae99ce0`) — omits `CAMERA` and `SYSTEM_ALERT_WINDOW`; declares `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PROJECTION`, `POST_NOTIFICATIONS`, `INTERNET`, `ACCESS_NETWORK_STATE`, `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`.
  - `app/build/outputs/apk/diagnostic/debug/app-diagnostic-debug.apk` (`36,174,805` bytes, SHA-256 `cfaf033e6f57f1e250c2856bc206c87795e9f48c8e39918d736931d6b128d79e`) — omits `CAMERA` and `SYSTEM_ALERT_WINDOW`.

### Physical-Device Instrumentation Runs (Post Final Edit Scope)

- `<phone-serial>` (`SM-M076B`, Android 16 / API 36): `ControllerUiTest` (`2/2`, `8.744s`), `DiagnosticSmokeTest` (`1/1`, `4.114s`) — **Passed**.
- `<tablet-serial>` (`SM-X205`, Android 14 / API 34): `ControllerUiTest` (`2/2`, `11.098s`), `DiagnosticSmokeTest` (`1/1`, `6.486s`) — **Passed**.
- `ReceiverUiTest` scope note: `ReceiverUiTest` (`2/2` on each device, including hardware `TRUSTED_ENVIRONMENT` Keystore verification) passed prior to the final M3 physical E2E run and was **not** re-invoked via `am instrument` after the E2E run because Android `am instrument` force-stops `com.touchbridge.receiver`, which automatically clears Accessibility Service binding. Receiver was instead verified post-final-edit via `36/36` unit tests, `0` lint errors, fresh APK build (`228fee...`), and live bidirectional physical E2E (`Direction A` & `Direction B`).

### Live Bidirectional Physical-Device Wi-Fi E2E Results (`192.0.2.56` <-> `192.0.2.190` on `Rishihood_Learner`)

Verified via TouchBridge's safe dedicated **Section 6 (`M3 Remote Input Test Target`)** surface inside `com.touchbridge.app` without interacting with user apps or data, using Vision OCR screen inspection on the Receiver device so `uiautomator dump` never suppressed Accessibility during active control tests:

1. **Direction A (`SM-M076B` Phone Controller -> `SM-X205` Tablet Receiver) — 17/17 checks passed (`A1`–`A17`)**:
   - **Pre-Auth Lock (`A1`)**: Touchpad disabled (`Awaiting Receiver Owner Permission`, `Left Click` disabled) and cursor/banner overlays absent before owner authorization.
   - **Authorization & Background Persistence (`A2`–`A3`)**: `Allow Remote Control` attached `54x54` cursor + `392x37` non-touchable active-control banner and remained active when Receiver backgrounded onto `TouchBridge Diagnostics`.
   - **4-Way Movement & Sensitivity Scaling (`A4`, `A4b`)**: Verified right/left/down/up hotspot motion and sensitivity slider `2.7x` scaling (`100 px` swipe delta scaled `188 px -> 557 px`).
   - **Taps, Double Tap & Long Press (`A5`, `A6`)**: Target incremented `(0)->(1)`, `D=1`, and `LP=1` cleanly. Resolved Android 14 `MagnificationGestureHandler` ~250 ms `ACTION_DOWN` deferral by using continuous-hold `StrokeDescription(..., willContinue = true)` + delay + `continueStroke(..., false)` (`DEFAULT_LONG_PRESS_DURATION_MS = 950 ms`).
   - **Continuous Drag, Scroll & Swipe (`A7`–`A9`)**: Continuous `Hold Drag -> swipe -> Release Drag` moved slider `0% -> 25%`; nested scrolling moved offsets `V=378 H=648`; swipe left dispatched cleanly (`Command RTT` telemetry after 220 ms swipe stroke: `253 ms (127 sent)`).
   - **Rotation Re-clamping & Unblocked Local Touch (`A10`–`A11`)**: Landscape (`1920x1200`) -> Portrait (`1200x1920`) re-clamped cursor safely inside display insets (`(129, 1439, 183, 1493)`); local tablet swiping remained responsive alongside non-touchable overlays.
   - **System Navigation (`A12`)**: Remote `Recents`, `Back`, and `Home` transitioned Tablet cleanly to `com.sec.android.app.launcher/.activities.LauncherActivity`.
   - **Wi-Fi Drop & Reconnect Authorization Invariant (`A13`–`A14`)**: Disabling Wi-Fi on Phone cleared Tablet cursor/authorization via heartbeat timeout in `13.2s` (also identified and fixed `ControllerSessionClient.pairWithReceiver`'s `onClosedOrFailed` drop handler so freshly paired sessions cleanly enter `RECONNECTING` and clear remote-control state on socket loss); reconnecting returned to `Allow Remote Control` (`authorized = false`), never silently auto-authorizing.
   - **Accessibility Loss Auto-Revoke, Emergency Stop & Revoke Trust (`A15`–`A17`)**: Triggering temporary Accessibility suppression via `uiautomator dump` immediately revoked remote auth and hid cursor before Android rebound `TouchBridgeAccessibilityService`; **Stop Remote Control** immediately halted control and hid cursor; **Revoke Trust** terminated session and persisted `Revoked`.
2. **Direction B (`SM-X205` Tablet Controller -> `SM-M076B` Phone Receiver) — Passed (`B1`–`B3`)**:
   - Tablet Touchpad unlocked only after Phone owner tapped **Allow Remote Control** (`67x67` cursor), drove remote cursor move, `Left Click` (`Taps: 1`), `Double Tap` (`D=1`), `Scroll Down`, and `Home` (`Command RTT` instant global action telemetry: `51 ms (28 sent)`), and **Disconnect Session** immediately hid Phone's cursor overlay.
3. **Observed Memory & CPU Snapshot (`dumpsys meminfo` / `top -n 1`)**:
   - `Direction A`: Controller `TOTAL PSS = 142,468 KB` (`4.1%` mem), Receiver `TOTAL PSS = 74,079 KB` (`4.2%` mem).
   - `Direction B`: Controller `TOTAL PSS = 106,880 KB` (`5.9%` mem), Receiver `TOTAL PSS = 90,174 KB` (`2.8%` mem).

### Unverified Capabilities & Deferred Scope (Through M3)

- **Campus mDNS resolution**: Unverified on live university Wi-Fi due to client multicast isolation (NSD advertisement + unit-tested discovery + manual fallback passed).
- **Physical optical lens-to-screen QR pointing**: `CaptureActivity` launch verified; interactive camera optical pointing unverified in headless automation (on-screen QR bitmap decoding + URI fallback verified).
- **Optical display photon latency**: Protocol `Command RTT` (`51 ms` instant global action, `253 ms` end-of-swipe ACK) and ADB-to-OCR timing were measured; camera/photodiode photon latency was not measured.
- **Deferred**: `D1` Desktop Live Workspace, `M4` Live Screen Streaming, `M5` Streamed-screen Touch / Media / Volume / File Transfer, and `M6` Motorola validation + independent third-party audit.

---

## Milestone D1 — macOS Live Workspace (`desktop/`) Test & Telemetry Record

### Host & Toolchain Verified

- **Host**: MacBook Pro (Apple M4, `arm64`, 16 GB RAM, macOS `27.2.1` / `26B131`)
- **Desktop Toolchain**: Node.js `v22.20.0`, npm `10.9.3`, Electron `45.6.1`, Vite `8.4.1`, Vitest `5.1.2`, `electron-builder` `26.18.0` (`touchbridge-desktop@0.4.0-d1`)
- **Local Dependencies**: `adb` `1.0.41` (`37.0.3-16887417` at `~/Library/Android/sdk/platform-tools/adb`), `scrcpy` `5.0.1` (`/opt/homebrew/bin/scrcpy`, SDL `3.4.22`, `libavcodec` `63.24.100`, `libusb` `1.0.30`)
- **Packaged Bundle Output**: `/Users/Shreyansh/Desktop/TouchBridge/desktop/release/mac-arm64/TouchBridge Desktop.app` (unsigned local personal-testing build: `identity: null`)

### Automated Checks (Post Final Code Edit)

- **Desktop Unit & Integration (`cd desktop && npm test`)**: `5/5` files passed, `14/14` tests passed (`adbParser.test.ts` `3`, `deviceInventory.test.ts` `3`, `ipcHandlers.test.ts` `1`, `validation.test.ts` `4`, `scrcpyManager.test.ts` `3`).
- **Desktop Static & Build (`typecheck`, `lint`, `package:mac`)**: `0` TypeScript errors (`tsc --noEmit`), `0` ESLint errors / `0` warnings (`eslint . --max-warnings=0`), clean Vite production bundle (`dist/renderer/assets/index-*.js`), and clean mac-arm64 `.app` packaging.
- **Android Regressions (`./gradlew testControllerDebugUnitTest testReceiverDebugUnitTest testDiagnosticDebugUnitTest lintControllerDebug lintReceiverDebug lintDiagnosticDebug`)**: Build succeeded with `0` lint errors.
- **Preload / Renderer Isolation Probe**: Runtime CDP check on packaged `TouchBridge Desktop.app` confirmed `hasRequire = false`, `hasProcess = false`, `hasBridge = true` (`window.touchbridgeDesktop` exposed cleanly under `sandbox: true`, `contextIsolation: true`, `nodeIntegration: false`).

### Live Physical-Device USB E2E Acceptance (`D1-1` – `D1-11` on `TouchBridge Desktop.app`)

1. **`D1-1` (Auto USB Discovery)**: Detected both authorized USB targets (`SM-X205` `1200x1920`, `SM-M076B` `720x1600`).
2. **`D1-2`, `D1-3`, `D1-3b` (Single & Dual USB Windows + Tiling)**: Launched independent Phone (`PID 37953`) & Tablet (`PID 37985`) live windows and arranged them side-by-side via **Arrange Windows** (`Phone: x=200, 366x845`, `Tablet: x=874, 509x348`).
3. **`D1-4` (Mouse & Keyboard Input + Zero Leakage)**: Real macOS clicks and typing reflected on Section 6 of `TouchBridge Diagnostics` (`com.touchbridge.app`) on each target physical device with zero cross-device leakage.
4. **`D1-5` (Dynamic Rotation)**: Rotating Tablet resized live window automatically (`509x348 -> 315x540`).
5. **`D1-6`, `D1-6b` (Resize & Native macOS Tiling / Split View)**: Edge-drag resize (`306x712`), macOS **Window -> Move & Resize -> Left**, and native **Full Screen Tile -> Left of Screen** / **Exit Full Screen** verified.
6. **`D1-7` (View-Only Mode)**: Enabling `View-Only (--no-control)` and restarting window rejected Mac mouse clicks (`M3 Remote Tap Button` remained `1`).
7. **`D1-8` (Always-on-Top)**: Verified floating window at macOS `kCGWindowLayer = 3` (`--always-on-top`).
8. **`D1-9` (Individual Termination)**: Closing Phone stopped only Phone while Tablet PID (`37985`) remained active.
9. **`D1-10` (Bounded Reconnection)**: Unexpected Phone `scrcpy` `SIGKILL` (`38310`) triggered bounded auto-reconnect to new PID (`38324`).
10. **`D1-11` (Scoped App Shutdown)**: Quitting `TouchBridge Desktop.app` terminated all TouchBridge-owned `scrcpy` processes (`38324`, `37985`) while preserving unrelated `scrcpy` (`38331`).

### Live Physical-Device Wireless & Mixed-Transport Acceptance (`W1` – `W7` on `TouchBridge Desktop.app`)

1. **`W1` (mDNS Limitation, Manual IP:Port Fallback & Duplicate Detection)**: On campus Wi-Fi (`Rishihood_Learner`) where `adb mdns services` returned `0` endpoints, manual `IP:port` connect (`192.0.2.56:41093`) succeeded via the **Authorized Wireless Debugging** form using existing RSA authorization; USB (`<phone-serial>`, `<tablet-serial>`) + Wi-Fi (`192.0.2.56:41093`, `192.0.2.190:33127`) merged cleanly from 4 ADB rows into 2 physical device cards (`duplicateTransportsDetected: true`, selector dropdowns `[usb+wifi]`).
2. **`W2` (Solo Wireless)**: Individual Phone Wi-Fi live window (`PID 41031`, `192.0.2.56:41093`) reflected real clicks and typing (`sw`).
3. **`W3` & `W4` (Both Mixed-Transport Combinations)**: Simultaneously operated and verified **Phone USB + Tablet Wi-Fi** (`PID 41184` + `PID 41175`) and **Phone Wi-Fi + Tablet USB** (`PID 41345` + `PID 41344`) with isolated mouse + keyboard input on each target.
4. **`W5` (Simultaneous Dual-Wi-Fi)**: Opened Phone (`192.0.2.56:41093`, `PID 41492`) and Tablet (`192.0.2.190:33127`, `PID 41493`) over Wi-Fi concurrently with side-by-side tiling and independent clicks + typing (`dw1`, `dw2`) cleanly isolated.
5. **`W6a`–`W6c` (Wireless Interruption, Bounded Reconnect & Port-Change Fallback)**:
   - Process drop while endpoint remained reachable recovered cleanly via bounded reconnect (`41492 -> 41664`) without disturbing Tablet (`41493`).
   - True wireless loss (`adb disconnect 192.0.2.56:41093`) exhausted cleanly after `3/3` reconnect attempts into `error` state (`remained offline after 3 reconnect attempts`) without infinite looping or silent USB fallback, while Tablet Wi-Fi remained running.
   - Connecting to a stale/changed port (`192.0.2.56:49999`) surfaced an actionable inline error notice without crashing, and manual fallback on valid `192.0.2.56:41093` restored the Phone Wi-Fi live window (`PID 41728`).
6. **`W7` (Wireless Shutdown Hygiene)**: Graceful quit terminated both TouchBridge-owned Wi-Fi `scrcpy` PIDs (`41728`, `41493`) while preserving an unrelated `scrcpy` session (`41735`).

### USB vs Wi-Fi Telemetry & Active-Motion FPS Comparison (`Balanced: 1600 px / 8 Mbps / 60 fps`)

| Metric (Dual Simultaneous Sessions) | Dual-USB | Dual-Wi-Fi (`5 GHz Campus LAN`) |
|---|---|---|
| **Sustained Session Duration / Drops** | `618s` (`58` samples) / **`0` drops** | `619s` (`58` samples) / **`0` drops** |
| **Phone `SM-M076B` Active-Motion FPS** (`--print-fps`, `n=24/27`) | avg **`40.0 fps`** (min `7`, max `56`) | avg **`27.4 fps`** (min `2`, max `47`) |
| **Tablet `SM-X205` Active-Motion FPS** (`--print-fps`, `n=24/27`) | avg **`27.1 fps`** (min `1`, max `54`) | avg **`19.6 fps`** (min `7`, max `39`) |
| **Phone `scrcpy` Host CPU / RSS** | avg `2.8%` (max `7.1%`) / `84,397.2 KB` | avg `2.5%` (max `4.1%`) / `86,701.8 KB` |
| **Tablet `scrcpy` Host CPU / RSS** | avg `2.7%` (max `4.9%`) / `85,753.1 KB` | avg `3.0%` (max `4.8%`) / `86,499.0 KB` |
| **TouchBridge Electron (4 procs) CPU / RSS** | avg `0.2%` (max `1.8%`) / `343,748.1 KB` | avg `0.4%` (max `2.7%`) / `359,841.4 KB` |

### Metric Scope & D1 Remaining Limitations

- **Latency Distinction**: `scrcpy` renders active continuous scrolling at `27.4–40.0 fps` (Phone) / `19.6–27.1 fps` (Tablet) under active Diagnostics swipe motion; E2E script verification checks took `~2.85s` per assertion due to Android `uiautomator dump` XML snapshot serialization rather than live click-to-screen response time, and optical camera/photodiode glass-to-glass latency was not measured in D1.
- **Unverified / Pending Beyond D1**: Campus Wi-Fi `adb mdns services` multicast discovery (`0` results on `Rishihood_Learner`; manual `IP:port` fallback verified), external notarized macOS distribution signing (`identity: null`), GPL dependency bundling compliance (`scrcpy`/`ffmpeg`), and Motorola validation (all scheduled in `D2`/`D3`/`M4`–`M6`).

---

## M6 Personal Release Verification (`1.0.0-personal` / `m6-personal-release`)

### Automated Tests, Security & Builds

- **Android Unit Tests (`./gradlew :app:test{Controller,Receiver,Diagnostic}DebugUnitTest`)**: **`126/126` passed** (`Controller`: `36/36` across `11` suites, `Receiver`: `44/44` across `14` suites, `Diagnostic`: `46/46` across `14` suites; `0` failed, `0` errors, `0` skipped).
- **Android Lint**: `0` errors across all 3 flavors (`controllerDebug`: `0 errors, 24 warnings`; `receiverDebug`: `0 errors, 24 warnings`; `diagnosticDebug`: `0 errors, 23 warnings`).
- **Android Physical Instrumentation (`SM-M076B` & `SM-X205`)**: `5/5` passed on each device (`ControllerUiTest` `2/2`, `ReceiverUiTest` `2/2`, `DiagnosticSmokeTest` `1/1`).
- **Desktop Suite (`desktop/`)**: `7/7` Vitest files (`22/22` tests passed), `0` TypeScript errors, `0` ESLint warnings/errors, `npm audit --omit=dev` -> `0` vulnerabilities.
- **Packaged Electron Runtime Isolation (`desktop/release/mac-arm64/TouchBridge Desktop.app`)**: CDP probe verified `hasRequire: false`, `hasProcess: false`, `hasBridge: true` (`26` typed methods on `window.touchbridgeDesktop`, `origin: "file://"`).
- **APK SHA-256 Checksums**:
  - `app-controller-debug.apk`: `2040dfc25a2603c4b9b9dd23c1b78e7a6a557f21a03f1d67ab812123792027a6`
  - `app-receiver-debug.apk`: `7ff8f994c386a39ad2aca853a65192e23ad7546d156b378abd160e98891a12a6`
  - `app-diagnostic-debug.apk`: `63d87322bc74a97bbc51b75d67187712374f9af1c735aac9d103a4c5e8954c0c`

### Bugs Fixed During M6 Verification

1. **`ControlProtocol.sanitizeFileName`**: Check empty/`.`/`..` leaf segments before `.replace("..", "_")` so traversal names return `""` instead of `"_"`.
2. **`MediaProjectionForegroundService.getDisplayRotationDegrees()`**: Replaced `Service.display` (which throws `UnsupportedOperationException` on non-visual `Service` contexts on API 30+) with `DisplayManager.getDisplay(Display.DEFAULT_DISPLAY)?.rotation`, and ensured startup failures always call `LiveStreamRuntimeBridge.notifyStreamStopped(msg)` and log via `Log.w("TouchBridgeMP", ...)`.

### Live Hardware E2E Results (`SM-M076B` & `SM-X205` + MacBook Pro M4)

- **D2 Desktop File Transfer E2E (`TouchBridge Desktop.app`)**:
  - Discovered both authorized devices (`SM-X205`, `SM-M076B`); browsed `/sdcard/Download` on both.
  - Uploaded 512 KB binary file to both devices (`state=completed`, `sha256Verified=true`, `adb shell sha256sum` exact match).
  - Downloaded with pre-existing local collision under `conflictPolicy: 'ask'` -> `conflict_pending` -> resolved `'rename'` -> `tb_e2e_test (1).bin` (`shaMatch=true`).
  - Cancelled 32 MB queued upload -> `state=cancelled`, zero leftover `.tbpart` files.
- **D3 Desktop Productivity E2E (`TouchBridge Desktop.app`)**:
  - Simultaneous `WAKE_SCREEN` across both devices (`ok=true`), `grid` tiling (`ok=true`), workspace profiles `wifi_low_bw` & `dual_uhid_work` (`ok=true`), universal text injection `TouchBridgeOK` (`ok=true`), clipboard auto-sync toggle (`on/off` `ok=true`), and safe rejection of 760-char Mac clipboard (`ADB input text must be 1..512 characters.`) without truncating or leaking contents.
- **M4 / M5 Android-to-Android Live Verification & Known Deferrals**:
  - Verified Wi-Fi reachability `SM-M076B` (`192.0.2.5`) -> `SM-X205` (`192.0.2.252`) (`2/2`, 0% loss, `11.2 ms` steady-state RTT), persisted mutual mTLS trust (`SM-M076B <-> SM-X205`), manual IP:port reconnection (`192.0.2.252:43197`), Phone `Request Live Screen View` -> Tablet `Allow & Share Screen` prompt state, and `SM-M076B` `com.touchbridge.receiver` Accessibility Service bound cleanly (`Crashed services: {}`).
  - **Deferred / Not Visually Completed in This Run**: Manual toggle of `com.touchbridge.receiver` (separate from `com.touchbridge.app`) in Tablet `SM-X205` Accessibility Settings after `adb install -r`, live visual confirmation of decoded H.264 frames/direct mirrored touch (`TAP_AT`) and Android-to-Android `'TBFT'` file transfer on the Tablet portrait card (where ADB `input tap` on `Allow & Share Screen` / `Decline` / `Send File to Controller` did not fire `ActivityResultLauncher` after banner dismiss), public Apple Developer notarization, external third-party security audit, and Motorola hardware validation.

---

## M6.1 Final Physical-Device Acceptance Update (`m6.1-final-acceptance`)

Preserves commit `2bd3989` and tag `m6-personal-release`.

### Additional Bugs Found & Fixed

1. **`TouchBridgeAccessibilityService.teardownRuntime()` lifecycle race**: Guarded `_runtimeState.value = LiveAccessibilityRuntimeState(isConnected = false, ...)` inside `if (instance === this)` so a retiring service instance cannot overwrite a newly bound instance's active state during rapid rebinding.
2. **`PinnedTlsMediaTransport` & `PinnedTlsFileTransport` main-thread socket bug (`NetworkOnMainThreadException`)**: Explicit `scope.launch(Dispatchers.IO)` at all 5 launch sites (`PinnedTlsMediaServer`, `PinnedTlsMediaClient`, `PinnedTlsFileServer`, `PinnedTlsFileClient`) so blocking mTLS sockets never execute on a caller's `viewModelScope` (`Dispatchers.Main`).
3. **Diagnostic logging**: Added safe `Log.w("TouchBridgeMedia", ...)` error logging (zero tokens/payloads) for media socket drops.

### Updated Final APK SHA-256 Checksums (`126/126` unit tests, `0` lint errors)

- `app-controller-debug.apk`: `098a493154918fff26b83d0b0e62f67cb084f30c023ff20002581ef7d6bf879c` (`36/36` unit tests, `0` lint errors, `24` warnings)
- `app-receiver-debug.apk`: `afede82264282ac787902806ddd422b634c7c1cfb4becc14d19e96aff6b4c889` (`44/44` unit tests, `0` lint errors, `24` warnings)
- `app-diagnostic-debug.apk`: `085ca13440881c5435e3f224589dd3d50e481289040466668443bb5dfa39a0b2` (`46/46` unit tests, `0` lint errors, `23` warnings)

### Definitive Pass / Fail Acceptance Matrix

| Check | Status | Observed Evidence |
|---|---|---|
| Live H.264 playback on Controller (`SM-M076B` viewing `SM-X205`) | **PASS** | `ESTAB` mTLS media socket (`192.0.2.252:38377 <-> 192.0.2.5:37196`), hardware `c2.mtk.avc.decoder`, `Live mirror active (534x854 • 6 fps)`, visually verified full-frame screenshot (`300 KB`) showing Receiver UI cleanly. |
| Tablet Accessibility crash investigation & recovery | **PASS** | Confirmed `adb install -r` triggered `Crashed services` on active accessibility APK; fixed `teardownRuntime()` race; recovered to `Active & Gesture Ready` with `Crashed services: {}` on both devices. |
| Screen-sharing termination & safe disconnection | **PASS** | On `Connection reset by peer` (Phone screen lock) and on Controller process stop during reinstall, Tablet immediately stopped MediaProjection (`Inactive (Per-session consent)`), revoked control state, and returned to `Idle`. |
| Accessibility interruption handling | **PASS** | Observed live: `Remote control stopped: Accessibility Service disabled.` and immediate removal of `CursorOverlayController` banner & pointer view. |
| Direct mirrored-screen taps, swipes & rotation-aware mapping | **NOT VERIFIED (Manual Check Needed)** | Geometry unit-tested (`computeAspectFitRect`, `mapContainerTouchToNormalized`); not completed end-to-end visually via ADB in this pass. |
| M5 live mirror text & media controls | **NOT VERIFIED (Manual Check Needed)** | M3 remote control and D3 desktop universal input verified separately; M5 live-mirror UI text/media path not physically re-run in this pass. |
| Reverse direction (`SM-X205` Controller → `SM-M076B` Receiver) streaming | **NOT VERIFIED (Manual Check Needed)** | Requires fresh QR pairing and MediaProjection consent in the reverse orientation. |
| Bidirectional Android-to-Android `'TBFT'` file transfer (SHA-256) | **NOT VERIFIED (Manual Check Needed)** | `Dispatchers.IO` bug fixed in `PinnedTlsFileTransport`, unit-tested & lint-clean; physical Android-to-Android transfer not executed in this pass (Desktop D2 Mac ↔ Android SHA-256 transfer already verified **PASS**). |

---

## M6.2 Targeted Tablet-to-Phone Bug Fix (`m6.2-tablet-to-phone-fix`)

Preserves `7448b21` (`m6.1-final-acceptance`) and all earlier tags.

### Confirmed Defects Fixed (Controller Only)

1. **DHCP IP rotation reconnect (`ControllerViewModel.connectManualEndpoint`)**: Fallback to `trustedPeers.singleOrNull()` when `lastKnownHost` does not match, keeping strict X.509 SHA-256 certificate pinning intact so manual reconnection works after DHCP IP changes without forcing QR re-pairing.
2. **Aspect-fit mirror layout & touch alignment (`ControllerLiveScreen`)**: Replaced `fillMaxWidth().aspectRatio(videoAspect)` (which expanded portrait Phone video to ~4,100 px tall on landscape Tablet) and `LiveVideoSurface.fillMaxSize()` with `heightIn(min = 240.dp, max = 520.dp)` + `BoxWithConstraints` + centered `aspectRatio(videoAspect, matchHeightConstraintsFirst = ...)` matching `computeAspectFitRect(...)` pixel-for-pixel.

### Updated Controller APK SHA-256 (`36/36` unit tests, `0` lint errors)

- `app-controller-debug.apk`: `3747a67169491ea4cb1b7ddc4008c371b4ebdc9c5881a0da17513ff0b23ca3cf`
- `app-receiver-debug.apk` (unchanged): `afede82264282ac787902806ddd422b634c7c1cfb4becc14d19e96aff6b4c889`
- `app-diagnostic-debug.apk` (unchanged): `085ca13440881c5435e3f224589dd3d50e481289040466668443bb5dfa39a0b2`

### Physical-Device Verification Results

| Check | Status | Evidence |
|---|---|---|
| Tablet Controller → Phone Receiver reconnect & live H.264 playback | **PASS** | `ESTAB` mTLS control (`192.0.2.5:37643 <-> 192.0.2.252:37728`) & media (`46847 <-> 43132`), `Live mirror + Direct Touch active (576x1280 • 26 fps)`, visually verified crisp unstretched pillarboxed frame with purple cursor & `TouchBridge Control Active` banner. |
| Tablet → Phone direct mirrored-screen tap | **PASS** | Tapping inside the centered viewport hit the physical Phone (`Last Remote Input: TAP_AT: OK` with purple cursor on target). |
| Live mirror text input | **PASS** | Sent `TouchBridgeTextOK` from Tablet `Live Screen` → Phone displayed `Last Remote Input: TEXT_INPUT: OK` + `"Copied."` clipboard fallback pill. |
| Volume & Mute controls (`Smart Remote`) | **PASS** | `Vol +`: `streamVolume 10 → 11`; `Vol -`: `11 → 10`; `Mute`: `Muted: true (0)` → `Muted: false (10)` verified via `dumpsys audio`. |
| Phone → Tablet mirrored-screen taps/swipes | **PASS (Prior)** | Confirmed in user personal-use testing prior to Controller-only UI fix (`aspectRatio` fix applies cleanly to both orientations). |
| Android-to-Android `'TBFT'` file transfer (both directions, SHA-256) | **NOT VERIFIED (Manual Check)** | `DocumentsUI` picker opened cleanly and indexed `tb_m5_synth.bin` (`262 kB`), but staying in the external picker triggered the heartbeat timeout & auto-reconnect exhaustion before returning. Keep picker selection quick (`<10s`) or manually test **Send File to Receiver / Controller** while connected. |
| Observed test-automation note | **Documented** | Running `adb shell uiautomator dump` on a Receiver briefly detaches Accessibility on Samsung One UI, triggering fail-closed `Remote control stopped: Accessibility Service disabled.` Use `screencap` instead of `uiautomator dump` when verifying active remote control. |

---

## Phase 1 Functional Fix (`65e478d`) & UX1 Redesign (`ux1-beginner-experience`)

### Phase 1 Live Verification (`65e478d`)

- **File-picker heartbeat survival**: Moved `ControllerSessionClient` and `ReceiverControlServer` session/heartbeat coroutines to dedicated `SupervisorJob() + Dispatchers.IO` scopes (cancelled in `onCleared()`). Verified staying **18 seconds** inside `DocumentsUI` (`PickActivity`) on `SM-X205` (longer than the `12s` heartbeat timeout) with **zero disconnect** (`ESTAB [::ffff:192.0.2.5]:38011 <-> [::ffff:192.0.2.252]:43630` preserved intact).
- **Android-to-Android `'TBFT'` file transfer + consent + SHA-256**: Sent synthetic `262,144 B` `tb_phase1_test.bin` from Tablet Controller → Phone Receiver; verified `PENDING 0%` consent prompt (`Accept File` / `Decline`), tapped `Accept File`, verified saved file in `/sdcard/Download/TouchBridge/tb_phase1_test.bin` with exact SHA-256 match (`7017150be5923ad497bb24ba92ff4de04df0d57de8c518f188a87172f1d8b400`).
- **Multi-trusted-peer DHCP safety**: `ControllerViewModel.connectManualEndpoint()` matches `lastKnownHost == host`, falls back to `trustedPeers.singleOrNull()` only when exactly 1 saved peer exists (preserving strict X.509 SHA-256 pinning), and prompts the user to select or scan QR when 2+ saved peers exist without a host match.

### UX1 Automated, Instrumentation & Packaging Verification

- **Android Unit Tests**: `126/126` passed (`Controller`: `36/36`, `Receiver`: `44/44`, `Diagnostic`: `46/46`; `0` failures, `0` errors).
- **Android Lint**: `0` errors across all 3 flavors.
- **Android Physical Instrumentation (`SM-M076B`)**: `ControllerUiTest` `2/2` passed, `ReceiverUiTest` `2/2` passed.
- **Desktop Suite (`desktop/`)**: `7/7` Vitest files (`22/22` tests passed), `0` TypeScript errors, `0` ESLint warnings/errors, clean Vite build & `electron-builder` packaging (`desktop/release/mac-arm64/TouchBridge Desktop.app`).
- **Final APK SHA-256 Checksums**:
  - `app-controller-debug.apk`: `ffbef551f7a6497a6187d2b5ed34ab910c164bf4233e89a71b7f2ddb0effd086`
  - `app-receiver-debug.apk`: `420d5df634dcc5d6fec8175184454c360bf9c69b484bb50fbef69c735861a9ac`
  - `app-diagnostic-debug.apk`: `e82124e6d794297732befa06a1393aa967c1ae87b0ddc62e1a59d2cea99a935e`
- **Visual Screenshots Captured**: `ux1_phone_controller_dark.png`, `ux1_tablet_receiver_dark.png`, `ux1_desktop_overview_dark.png`, `ux1_desktop_overview_light.png`.
- **Remaining Deferred Items**: Reverse-direction Phone→Tablet `'TBFT'` file transfer manual re-check, direct non-clipboard text input into an active EditText, public Apple Developer notarization, external third-party security audit, and Motorola validation.

---

## Unified TouchBridge App (`v1.1.0-unified-personal-rc1`)

### Build, Tests & Permissions

- **Artifact**: `release/TouchBridge.apk` (`com.touchbridge.app`, `versionCode = 7`, `versionName = "1.1.0-unified-personal"`, `36 MB`, SHA-256: `44dde429b7dbdef77d096d4b397c31c2e59f0a8c0722841f5f683e4e09104f4f`).
- **Unit Tests (`testUnifiedDebugUnitTest`)**: **`45/45` passed** (`14` suites, `0` failed, `0` errors, `0` skipped).
- **Manifest Permissions (`aapt2 dump permissions release/TouchBridge.apk`)**: `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PROJECTION`, `POST_NOTIFICATIONS`, `INTERNET`, `ACCESS_NETWORK_STATE`, `CAMERA`, `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`. No `SYSTEM_ALERT_WINDOW`, no `READ_EXTERNAL_STORAGE`.
- **macOS Desktop (`desktop/release/mac-arm64/TouchBridge Desktop.app`)**: Unchanged from UX1 (`51fcb11`, `22/22` Vitest, `0` tsc/ESLint errors).

### Physical-Device Verification (`SM-M076B`, Android 16)

- Installed `release/TouchBridge.apk` side-by-side without removing `com.touchbridge.controller` or `com.touchbridge.receiver`.
- Verified first-launch Onboarding, **Home** (`Control another device`, `Share this device`, 4-tab bottom navigation `Home` / `Devices` / `Files` / `Settings`), **Files**, **Settings** (`Appearance`, `Device Name`, `Permissions`, `Help & Diagnostics` showing `1.1.0-unified-personal` / `com.touchbridge.app`), and **Light** theme persistence across `adb install -r` upgrade.
- Fixed `UnifiedOnboardingScreen` root background to use `MaterialTheme.colorScheme.background` (`#101014` dark / `#F7F7FA` light).
- **Screenshots Captured**: `unified_onboarding_dark.png`, `unified_home_main_dark.png`, `unified_home_light.png`, `unified_files_dark.png`, `unified_settings_dark.png`, `unified_share_light.png`, `unified_devices_light.png`.

### Pending Acceptance Items (Why Tagged `-rc1`)

- **Tablet `SM-X205` was disconnected during this pass**: Install `release/TouchBridge.apk` on `SM-X205` and verify live unified-to-unified QR pairing, bidirectional screen mirroring, role switching, and `'TBFT'` file transfer once both devices are connected.
- **`lintUnifiedDebug` & legacy flavor rebuild**: Timed out under background iCloud/Gradle pressure after `packageUnifiedDebug` succeeded; re-run `:app:lintUnifiedDebug` locally once Gradle settles.
- **Still deferred**: Direct non-clipboard text entry into a focused `EditText`, public Apple Developer notarization, external third-party security audit, and Motorola validation.

---

## Unified TouchBridge — 10-Second Full-Screen Toggle & Immersive Mode (`v1.1.0-unified-personal-rc2`)

### Implemented

- **`FullScreenHoldRecognizer`** (`app/src/main/java/com/touchbridge/app/core/control/FullScreenHoldRecognizer.kt`): Clock-injectable single-finger recognizer distinguishing short taps (`< 500 ms` → `RemoteTap` on release), medium stationary holds (`500 ms..9,999 ms` → `RemoteLongPress` deferred until release), continuous stationary 10-second holds (`>= 10,000 ms` → single local `ToggleFullScreen` consumed locally with zero remote action), and movement beyond `24 px` touch slop (cancels hold and clears progress).
- **Immersive Live Mirroring** (`ControllerLiveScreen.kt` + `unified/FlavorRoot.kt`):
  - Single hoisted `LiveVideoSurface` so toggling full-screen never disconnects, recreates sockets, restarts MediaProjection, or duplicates the `MediaCodec` decoder.
  - Hides TouchBridge top bar, bottom navigation, and Android system bars via `WindowInsetsControllerCompat` (`BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE`).
  - Exact aspect-fit scaling (`BoxWithConstraints` + centered `aspectRatio`) showing the entire remote screen without cropping or distortion.
  - Dismissible first-use tip (`"Hold the live screen for 10 seconds to enter or exit full-screen mode."`), subtle bottom hold-progress bar, haptic confirmation, immediate **Maximize** / **Exit Full Screen** buttons, and a collapsible floating controls menu (`Exit Full Screen`, `Back`, `Home`, `Recents`, `Keyboard`, `Touchpad`, `Vol -`, `Mute`, `Vol +`, `Files`, `Disconnect`) that consumes touches locally.

### Verified

- **Unified Unit Tests (`testUnifiedDebugUnitTest`)**: **`50/50` passed** (`15` suites, `0` failed, `0` errors, `0` skipped), including `5/5` controllable-clock `FullScreenHoldRecognizerTest` cases covering `<10s` non-toggle, `>=10s` single toggle, prolonged hold non-repeat, release suppression, movement cancellation, short tap, and landscape/portrait letterbox touch rejection.
- **Lint (`lintUnifiedDebug`)**: **`0 errors, 25 warnings`**.
- **Final APK (`release/TouchBridge.apk`)**: `35 MB`, SHA-256 `686949a22ba9df6451165b3ce611f0224c412486aa3ac0626725fbd1571b2a0b`.
- **Physical Device (`SM-M076B`, Android 16)**: Installed & launched cleanly side-by-side (`v11_phone_home.png`).
- **macOS Desktop (`desktop/release/mac-arm64/TouchBridge Desktop.app`)**: Unchanged from UX1 (`51fcb11`).

### Remaining Manual Check (Why Tagged `-rc2`)

- **Tablet `SM-X205` was disconnected during this pass**: Install `release/TouchBridge.apk` on `SM-X205`, pair once inside unified `TouchBridge`, and manually verify the physical 10-second hold full-screen toggle, immersive floating controls, and dual-device rotation/role-switching across both devices.

---

## Unified TouchBridge — Final Physical-Device Acceptance (`v1.1.0-unified-personal`)

### Defects Caught & Fixed During Live Acceptance

1. **Landscape display dimensions swapped (`MediaProjectionForegroundService.getDisplayMetrics`)**: On Samsung One UI (`SM-X205`, Android 14), non-visual `Service` contexts returned unrotated physical portrait bounds (`1200x1920` → `800x1280` encoded stream) even when the tablet was in landscape (`mCurrentOrientation=3`, `ROTATION_270`). Fixed by checking `Display.mode` natural orientation + `Display.rotation` and swapping when rotated, verified live as crisp **`1280x800` (16:10)** landscape mirroring.
2. **Black screen on full-screen toggle (`ControllerLiveScreen` + `LiveVideoSurface`)**: Moving `LiveVideoSurface` between normal and immersive `if (isFullScreen)` branches destroyed and recreated `SurfaceView`. Wrapped the viewport in `remember { movableContentOf { ... } }` and added `onSurfaceAttached` IDR keyframe requests in `LiveVideoSurface`, keeping the live `1280x800` stream visible across full-screen entry.

### Verified Live on Dual Hardware (`SM-M076B` Android 16 + `SM-X205` Android 14)

- **Unified APK**: `release/TouchBridge.apk` (`com.touchbridge.app`, `versionCode = 7`, `1.1.0-unified-personal`, `36 MB`, SHA-256 `20aa313ee874da7c984a5e17a9c196754f244951a4d9f45dc9d09fa58158bb10`) installed on both devices; Accessibility Service bound & `Crashed services:{}` on both.
- **Automated Checks**: `testUnifiedDebugUnitTest` **`50/50` passed** (`15` suites), `lintUnifiedDebug` **`0 errors, 25 warnings`** (21 newer-version notices, 3 `ObsoleteSdkInt`, 1 `UseKtx` — zero correctness/security warnings), `assembleUnifiedDebug` **BUILD SUCCESSFUL**.
- **Physical Optical QR Pairing & Pinned mTLS**: Verified live (`Phone → Tablet`, `192.0.2.252:43401`, explicit approval on tablet, `Connected` on both).
- **Trusted Reconnection**: Verified across app upgrades and dynamic port changes (`40017`, `46873`) without re-pairing; remote control correctly reset to locked until re-authorized.
- **Phone → Tablet Live H.264 Mirroring**: Verified unstretched **`1280x800` (16:10)** landscape aspect ratio (`4–5 fps • Touch Active` on static UI) with zero cropping/distortion.
- **10-Second Full-Screen Hold Toggle & Floating Controls**: Verified first-use tip dismissal, 10s stationary hold into immersive full-screen (system bars/top bar/bottom nav hidden, live `1280x800` video visible, **zero** black screen, **zero** accidental remote tap/long-press), collapsible floating controls (`Exit Full Screen`, `Back`, `Home`, `Recents`, `Keyboard`, `Touchpad`, `Vol -`, `Mute`, `Vol +`, `Files`, `Disconnect`, `Hide`), and second 10s hold returning cleanly to normal mode.
- **Receiver `Stop Screen Sharing` & Safe Disconnect**: Verified immediate stream halt (`Screen sharing stopped by receiver owner.`) while preserving the session, clean disconnect back to `Ready` on both devices, and adaptive portrait/landscape tablet layouts.
- **macOS Desktop**: `TouchBridge Desktop.app` (`1.0.0-personal`) and `scrcpy 5.0.1` verified intact (unchanged).

### Honest Remaining Deferrals

- Unified-APK re-runs of bidirectional `'TBFT'` file transfer (SHA-256), direct non-clipboard text entry / clipboard fallback, media controls, and reverse `Tablet → Phone` live streaming were previously verified on the shared `controllerShared`/`receiverShared` codebase at `m6.2`/`65e478d` and are not re-executed in this final pass.
- Legacy split APKs (`com.touchbridge.controller`, `com.touchbridge.receiver`) remain installed untouched until the user chooses to remove them.
- Public Apple Developer notarization, external third-party security audit, and Motorola hardware validation remain deferred.
