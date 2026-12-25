# Changelog

All notable changes to TouchBridge are documented here.

## [1.2.0-beta.1] — In Progress (`release/v1.2.0-beta.1`)

### Added
- **Modern portrait-first QR scanner (`TouchBridgeQrScannerActivity`)**: Real live camera preview with rounded purple `#B59AFF` corner brackets (replacing the default landscape red-laser ZXing scanner), hardware flashlight toggle, duplicate-scan prevention, and direct manual-setup fallback.
- **Public beta release preparation**: Added `CHANGELOG.md`, root `SECURITY.md`, and `CONTRIBUTING.md`, sanitized placeholder IPs (`192.168.1.50`), and completed tracked-file secret audit.

### Changed
- **Weave design token alignment**: Updated dark selected surface to `#2D2243` across Android and macOS Desktop.
- **Android Home workspace**: Simplified connected-device layout with clear `Open live screen`, `Touchpad`, `Send files`, `Remote`, and `Disconnect` actions.

### Fixed
- **Immersive live-screen centering**: Added explicit `BoxWithConstraints` `contentAlignment = Alignment.Center` and exact computed aspect-fit `size(width, height)` so the mirrored screen stays centered without left-alignment.

## [1.1.0-unified-personal] — Verified (`5a53d01`)

### Added
- **Unified Android application (`com.touchbridge.app`)**: Consolidated Controller, Receiver, and Help & Diagnostics into a single APK (`release/TouchBridge.apk`) with 4-tab bottom navigation (`Home`, `Devices`, `Files`, `Settings`) and safe runtime role switching.
- **10-second full-screen hold toggle (`FullScreenHoldRecognizer`)**: Single-finger stationary hold toggles immersive full-screen mode locally with haptic feedback, subtle progress indicator, dismissible first-use tip, immediate Maximize / Exit Full Screen buttons, and collapsible floating controls.

### Fixed
- **Landscape display dimensions on non-visual `Service` contexts**: Fixed `MediaProjectionForegroundService.getDisplayMetrics()` to respect `Display.mode` natural orientation and `display.rotation` (verified `1280x800` 16:10 landscape streaming).
- **Surface continuity across full-screen toggle**: Wrapped `LiveVideoSurface` in `remember { movableContentOf { ... } }` and added `onSurfaceAttached` IDR keyframe requests so live video stays visible with zero black screen.

## Earlier Milestones
- `ux1-beginner-experience` (`51fcb11`): Beginner-friendly Weave redesign across Android & macOS Desktop.
- `m6.2-tablet-to-phone-fix` (`8d0dc78`): Tablet-to-Phone DHCP reconnect and aspect-fit mirror layout fixes.
- `m6.1-final-acceptance` (`7448b21`): `Dispatchers.IO` mTLS transport fixes and Accessibility teardown rebind fix.
- `m6-personal-release` (`2bd3989`): Security hardening and `THIRD_PARTY_LICENSES.md`.
- `d0`–`d3`, `m0`–`m5`: Foundation, pinned mTLS connectivity, remote control, live H.264 mirroring, macOS Live Workspace, bidirectional file transfer, and shared desktop productivity tools.
