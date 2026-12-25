# TouchBridge — Architecture

## Overview

TouchBridge is a single-module native Android project (`:app`) built with Kotlin, Jetpack Compose (Material 3), MVVM, unidirectional `StateFlow`, Navigation Compose, and Jetpack DataStore. Role isolation is enforced via Gradle product flavors (`controller`, `receiver`, `diagnostic`).

## Product Flavor Source-Set Architecture

- **`src/main`**: Shared models (`core/model`), `SessionStateMachine` & `SessionGateways` (`core/session` including `RemoteControlGateway` and `Milestone3RemoteControlGateways`), M2 crypto/identity/pairing/trusted-peer store (`core/security`: `CryptoPrimitives`, `AndroidKeyStoreIdentityProvider`, `PairingSessionCoordinator`, `TrustedPeerStore`, `QrBitmapGenerator`), M2/M3 protocol/NSD/WSS transport (`core/connectivity`: `ControlProtocol`, `DiscoveryRegistry`, `AndroidNsdDiscoveryManager`, `ReceiverControlServer`, `ControllerSessionClient`), M3 remote-control geometry & execution gatekeeping (`core/control`: `CursorGeometry`, `RemoteInputCoordinator`, `RemoteInputExecutor`), DataStore `SettingsRepository` (`core/storage`), read-only `LocalNetworkMonitor` (`core/network`), `NotificationPermissionHelper` (`permissions`), Weave Material 3 theme (`ui/theme`), reusable components & adaptive `NavigationBar`/`NavigationRail` (`ui/components`, `ui/navigation`), `TouchBridgeApplication`, and `MainActivity`.
- **`src/receiverShared`** (included by `receiver` and `diagnostic`, **excluded** from `controller`): `TouchBridgeAccessibilityService` (M3 `RemoteInputExecutor` + screen-lock & config-change listeners), `DiagnosticGestureRunner`, `CursorOverlayController` (`TYPE_ACCESSIBILITY_OVERLAY` cursor + non-touchable active-control banner with `WindowInsets` clamping), `MediaProjectionForegroundService`, `MediaProjectionStateStore`, `PermissionHelper`, `accessibility_service_config.xml`, and receiver strings.
- **`src/controller`**: Controller manifest (via `zxing-android-embedded` scoped `CAMERA` for QR scanning; zero Accessibility/MediaProjection services), `ControllerViewModel`, `ControllerRoutes`, Controller screens (Onboarding, Home, Devices with NSD scan/QR scan/payload/manual endpoint/trusted list, adaptive Touchpad with M3 gesture/drag/scroll/telemetry/sensitivity controls, LiveScreen placeholder for M4, SmartRemote navigation/scroll for M3 with media/volume deferred to M5, Settings), and `FlavorRoot`.
- **`src/receiver`**: Receiver manifest (with `TouchBridgeAccessibilityService` and `MediaProjectionForegroundService`; no `CAMERA` permission), `ReceiverViewModel`, `ReceiverRoutes`, Receiver screens (Onboarding, Home with availability listener/QR pairing/owner approval/M3 `Allow Remote Control` & `Stop Remote Control` toggles/trusted revocation, Permissions, Settings), and `FlavorRoot`.
- **`src/diagnostic`**: Preserved M0/M1 diagnostic suite plus Section 6 `M3 Remote Input Test Target` (`DiagnosticViewModel`, `DiagnosticScreen`, `DiagnosticComponents`, `DiagnosticModels`, `LocalNetworkDiagnostic`, `DiagnosticProtocolConstants`) and `FlavorRoot`. `diagnosticRelease` is disabled in `app/build.gradle.kts` via `androidComponents.beforeVariants`.

## Session State Architecture (`core/session`)

- `SessionState` models `Idle`, `Discovering`, `Pairing`, `Connecting`, `Connected`, `Reconnecting`, `Disconnecting`, `Disconnected`, and `Error`.
- `SessionStateMachine` validates all transitions and forbids entering `Connected` except via `authenticateAndConnect(proof)` from `Connecting` or `Reconnecting` with verified `SessionAuthProof`.
- `ReceiverReadinessState` is modeled independently from `SessionState` so granted permissions or active LAN interfaces never imply an active controller connection.
- `SessionGateways.kt` defines `DiscoveryGateway`, `PairingGateway`, `ControlSessionGateway`, and `MediaStreamGateway` interfaces for Milestone 2+ integration without UI redesign.

## Settings Architecture (`core/storage`)

- `SettingsRepository` wraps a single `DataStore<Preferences>` instance (`touchbridge_settings`) managed by `TouchBridgeApplication`.
- Stores only non-sensitive UI preferences: `themeMode`, `deviceDisplayName`, `onboardingCompleted`, `touchpadSensitivity`, `hapticFeedbackEnabled`, and `preferredStreamQuality`.
- `ReplaceFileCorruptionHandler` and `SettingsSanitizer` recover safely from corrupted files, unknown enum names, blank names, or non-finite/out-of-range floats.
- Never stores `SessionState`, MediaProjection tokens, secrets, screen content, typed text, or cached Android permission booleans.

## Expanded Ecosystem Architecture (D1 Implemented)

TouchBridge spans Android (`app/`) and the macOS Desktop Companion (`desktop/`) with strict separation of responsibilities:

- **Android (`app/`)**: Kotlin + Jetpack Compose (`controller`, `receiver`, `diagnostic` flavors) using `TouchBridgeAccessibilityService`, NSD/QR pairing, Keystore mutual-TLS WebSocket (`M2`/`M3`), and upcoming `M4` WebRTC live streaming.
- **macOS Companion (`desktop/`, D1)**: Standalone Electron + React + Vite + TypeScript workspace hub (`touchbridge-desktop@0.4.0-d1`) themed with the TouchBridge Weave palette (dark `#101014` / `#18181F` / `#22222C` / `#B59AFF` and light `#F7F7FA` / `#FFFFFF` / `#6941C6`):
  - **Shared Contracts & Validation (`src/shared/`)**: Typed DTOs, `IPC_CHANNELS`, `QUALITY_PRESETS` (`ultra`, `balanced`, `low_bandwidth`, `custom`), `DEFAULT_DESKTOP_SETTINGS`, shell-metacharacter rejection, host/port/pairing-code/serial validation, and `sessionSettingsRequireRestart`.
  - **Main Process Services (`src/main/`)**:
    - `binaryResolver.ts`: Discovers local `adb` and `scrcpy` binaries (user override, `PATH`, `/opt/homebrew/bin`, `/usr/local/bin`, `~/Library/Android/sdk/platform-tools`, `$ANDROID_HOME`/`$ANDROID_SDK_ROOT`) without bundling GPL binaries.
    - `adbService.ts`: Array-argument `execFile` wrappers + pure parsers (`parseAdbDevicesOutput`, `parseAdbMdnsOutput`, `parseGetpropOutput`, `parseWmSizeOutput`, `reconcilePhysicalDevices`) that merge USB and Wi-Fi endpoints sharing the same hardware serial (`ro.serialno`) into one physical card and disambiguate duplicate model names.
    - `scrcpyManager.ts`: Array-argument `spawn` per device enforcing single-session-per-device guards, injected `ADB` + `PATH` environment for Finder launches, `--window-title` + optional initial `--window-x/y/width/height`, `--print-fps` parsing, bounded `3`-attempt auto-reconnect (`1500/3000/6000 ms`, halting cleanly when offline), and owned-PID `SIGTERM` -> `2500 ms` `SIGKILL` teardown on stop or quit (never touching unrelated `scrcpy` processes).
    - `workspaceArrangement.ts`, `fileTransferManager.ts`, `settingsStore.ts`, `diagnosticsLogger.ts`, `ipcHandlers.ts`, `preload.ts`, and `index.ts`.
  - **Renderer (`src/renderer/`)**: Weave dark/light UI (`App.tsx`, `Sidebar.tsx`, `DependencyBanner.tsx`, `WirelessConnectPanel.tsx`, `DeviceCard.tsx`, `ActiveSessionsPanel.tsx`, `FileTransferPanel.tsx`, `WorkspaceProductivityPanel.tsx`, `SettingsPanel.tsx`, `DiagnosticsPanel.tsx`) communicating solely through the sandboxed `window.touchbridgeDesktop` bridge.
- **Local Zero-Cloud Transport**: All Android and Desktop traffic stays on USB or local Wi-Fi without cloud relays or external accounts.

## Navigation Structure

- **Controller**: First-run `Onboarding` -> Adaptive `Home`, `Devices`, `Settings` tabs; `Touchpad`, `LiveScreen`, and `SmartRemote` push from `Home` with back navigation and `launchSingleTop` duplicate prevention.
- **Receiver**: First-run `Onboarding` -> Adaptive `Home`, `Permissions`, `Settings` tabs (`NavigationRail` on tablet widths `>= 600dp`, `NavigationBar` on compact widths).
- **Diagnostic**: Direct single-screen M0 diagnostic suite with `safeDrawing` window insets.
