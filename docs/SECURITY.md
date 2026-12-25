# TouchBridge — Security Architecture

## Core Principles

- Zero cloud servers, accounts, paid APIs, root access, or runtime ADB dependencies for normal Android-to-Android use.
- Zero silent pairing, zero Trust-On-First-Use (TOFU), and zero acceptance of arbitrary certificates.
- Never log pairing secrets, Keystore private keys, raw credentials, screen pixels, or typed text.

## Milestone 1–2 Flavor & Identity Controls

1. **Role-Isolated Manifests & Permissions**:
   - `com.touchbridge.controller`: declares only `INTERNET`, `ACCESS_NETWORK_STATE`, and `CAMERA` (via `controllerImplementation` ZXing scanner); omits Accessibility, MediaProjection, and foreground service permissions.
   - `com.touchbridge.receiver`: declares receiver Accessibility/MediaProjection/notification permissions cleanly; does **not** request `CAMERA` and does not bundle `LocalNetworkDiagnostic`.
   - `com.touchbridge.app` (`diagnostic`): preserves M0 diagnostic suite with `diagnosticRelease` disabled.
2. **Android Keystore Mutual-TLS Identities (`AndroidKeyStoreIdentityProvider`)**:
   - Non-exportable EC P-256 (`secp256r1`) keypair + X.509 certificate per flavor (`touchbridge_identity_controller_v2`, `touchbridge_identity_receiver_v2`) with `PURPOSE_SIGN | PURPOSE_VERIFY`, `DIGEST_NONE`, and SHA-256/384/512.
   - Receiver `SSLParameters.needClientAuth = true` forces client TLS `CertificateVerify` and reads client SHA-256 directly from `SSLSession.peerCertificates[0]`.
   - Controller `PinnedCertificateTrustManager` and `HostnameVerifier` strictly pin exact 32-byte receiver X.509 SHA-256 digests (`MessageDigest.isEqual`).
3. **Out-of-Band Channel-Bound QR Pairing (`PairingSessionCoordinator`)**:
   - Receiver issues single-use `256-bit` random secrets (`120s` TTL), locks out after `5` failed HMAC attempts (`30s` cooldown), tracks seen nonces/IDs against replay, displays a matching verification code, and gates trust on an explicit owner tap (`Approve Pairing` / `Reject`, `45s` timeout).
4. **Encrypted Trust Persistence & Revocation (`TrustedPeerStore`)**:
   - Pinned peer records are stored in private app files encrypted via `AndroidKeyStore` AES-256-GCM (`AES/GCM/NoPadding`) and fail closed on tampering/corruption.
   - Revoking a trusted controller immediately drops any active connection and leaves a revocation tombstone refusing subsequent `SESSION_INIT` attempts (`PEER_REVOKED`).
5. **Transport Hardening, Backup Exclusion & Review Boundary**:
   - Server WebSocket enforces `Draft_6455` `maxFrameSize = 16_384` bytes across single and fragmented frames before reassembly, caps concurrent sockets (`MAX_CONCURRENT_CONNECTIONS = 4`), times out unauthenticated sockets (`15_000 ms`), rejects binary frames (`1003`), and gates control frames (`CAPABILITY_NEGOTIATION`, `PING`, `PONG`, `SESSION_STATUS`) behind `authenticatedSessionId`.
   - [AndroidManifest.xml](../app/src/main/AndroidManifest.xml) keeps `android:allowBackup="false"` paired with explicit `full_backup_content.xml` and `data_extraction_rules.xml` excluding `file`, `sharedpref`, and `database` domains.
   - Hardware backing (`KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT` for both EC P-256 and AES-256-GCM keys) was verified on physical `SM-M076B` (Android 16) and `SM-X205` (Android 14).
   - Security controls were internally reviewed against established practices and security unit tests; pairing cryptography has **not** undergone an independent third-party audit (scheduled in M6).

For complete protocol specifications, see [Protocol & Security Specification](PROTOCOL_SECURITY.md).

## Milestone 3 — Remote Input Authorization & Execution Boundaries

1. **Zero Implicit Remote Control**:
   - Even after mutually authenticated QR pairing or trusted peer reconnection, Receiver remote control defaults to **locked** (`authorized = false`). Remote input is rejected (`REMOTE_CONTROL_NOT_AUTHORIZED`) until the Receiver owner explicitly taps **Allow Remote Control**.
2. **Non-Bypassable Permission Model**:
   - Receiver remote gestures execute solely through Android's user-enabled `TouchBridgeAccessibilityService` (`BIND_ACCESSIBILITY_SERVICE`), and the cursor arrow + active-control pill banner render via `TYPE_ACCESSIBILITY_OVERLAY` (`FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCHABLE`) without requesting `SYSTEM_ALERT_WINDOW` or disabling local device touch.
   - TouchBridge never injects shell commands, grants Accessibility programmatically, or clears Android security prompts.
3. **Fail-Closed Runtime Interruption & Revocation**:
   - `ReceiverControlServer` + `RemoteInputCoordinator` automatically revoke `authorized`, hide the overlay, flush queued inputs, and cancel active `StrokeDescription` drags upon Controller disconnect, **Stop Remote Control**, **Revoke Trust**, heartbeat timeout, device screen lock/off (`ACTION_SCREEN_OFF` / `KeyguardManager.isKeyguardLocked`), or Accessibility Service unbind/disable.
   - Reconnecting after any network or session drop restarts with `authorized = false` until explicit Receiver owner consent is granted again.
4. **Input Validation, Replay & Queue Bounds**:
   - All `REMOTE_INPUT_REQUEST` frames require an authenticated, remote-control-authorized session, strictly increasing monotonic `seq` (`STALE_OR_DUPLICATE_INPUT`), finite bounded normalized deltas (`[-1f, 1f]`), bounded execution queue (`MAX_DISCRETE_INPUT_QUEUE = 16`, pointer move coalescing), and `MAX_REMOTE_COMMANDS_PER_SEC = 120` rate limiting (`REMOTE_INPUT_RATE_LIMITED`).
5. **Sensitive Content Abstention**:
   - Remote control dispatches pointer deltas/gestures only; M5 enables `findFocus(FOCUS_INPUT)` exclusively for owner-submitted `TEXT_INPUT` injection while explicitly refusing `isPassword` fields, never processing `onAccessibilityEvent` window trees, and never logging typed text or screen pixels.

## Milestone D1 — macOS Desktop Companion Security & Process Boundaries (`desktop/`)

1. **Electron BrowserWindow & Preload Hardening**:
   - `desktop/src/main/index.ts` configures `BrowserWindow` with `contextIsolation: true`, `nodeIntegration: false`, `sandbox: true`, `webSecurity: true`, `webviewTag: false`, `allowRunningInsecureContent: false`, plus strict Chromium `Content-Security-Policy` in `desktop/index.html` (`default-src 'self'; script-src 'self'; object-src 'none'; base-uri 'none'; form-action 'none'`).
   - External navigation (`will-navigate`), popups (`setWindowOpenHandler`), and runtime permission requests (`setPermissionRequestHandler`) are explicitly denied.
   - `desktop/src/main/preload.ts` uses `contextBridge.exposeInMainWorld('touchbridgeDesktop', ...)` with zero Node filesystem/child-process globals exposed to the renderer.
2. **Command Injection & IPC Validation**:
   - All `adb` and `scrcpy` executions use Node `execFile` / `spawn` with explicit argument arrays (`shell` never enabled).
   - `desktop/src/shared/validation.ts` rejects shell metacharacters, enforces IPv4/hostname/port/6-digit-pairing-code/serial/custom-binary bounds, constrains numeric quality caps (`maxSize`, `videoBitRateMbps`, `maxFps`), and validates every IPC payload in `ipcHandlers.ts` before execution.
3. **Authorized Wireless Debugging & Redaction**:
   - Uses Android's RSA-authenticated `adb pair` + `adb connect` flow only; never invokes `adb tcpip 5555` or opens unauthenticated network ADB ports.
   - `diagnosticsLogger.ts` redacts 6-digit pairing codes (`pair <ip:port> ******`, `pairingCode=******`) in memory and logs.
   - TouchBridge Desktop never reads or stores Android app data, files, or passwords in D1.
4. **Scoped Process Teardown & Licensing Boundary**:
   - `ScrcpyManager` tracks only `pid`s it spawned and sends `SIGTERM` (escalating to `SIGKILL` after `2500 ms`) strictly to owned processes, never issuing global `killall`, `pkill`, or `adb kill-server` so unrelated user ADB/scrcpy sessions remain intact.
   - Does not bundle GPL-licensed `scrcpy` or `ffmpeg`; discovers host-installed binaries for personal use, deferring distribution packaging and GPL compliance/NOTICES plus independent security review to `M6`.

## Milestone D2 — File Transfer Storage & Integrity Boundaries (`desktop/`)

1. **Shared Storage Containment & Quoting**:
   - `validateRemoteStoragePath` restricts browsing, push, pull, stat, SHA-256 checks, and deletion strictly to `/sdcard` or `/storage/emulated/0`, rejecting `..` traversal segments and control characters (`\0`, `\r`, `\n`).
   - All remote shell commands POSIX-single-quote filenames (`quoteAndroidShellArg`), while transfers run directly over `adb push` / `adb pull` array-argument spawns without shell interpolation.
2. **Finder Drop & Integrity Enforcement**:
   - Native Finder drops resolve paths via Electron `webUtils.getPathForFile` inside the sandboxed preload without exposing arbitrary `fs` primitives to the renderer.
   - Every completed upload or download verifies matching local and Android `sha256sum` digests; downloads stage into `.tbpart.<jobId>` temporary files and remove partial artifacts immediately upon cancellation or hash mismatch.

## Milestone D3 — Shared Clipboard & Universal Input Boundaries (`desktop/`)

1. **Opt-In Clipboard Synchronization**:
   - `autoClipboardSync` defaults to `false`; main-process clipboard polling tracks SHA-256 change hashes in RAM only and never persists or logs clipboard text.
   - Acknowledges Android 10–16 background clipboard isolation bounds transparently (Mac -> Android explicit/auto push + interactive `Cmd+C` inside focused `scrcpy` windows).
2. **Allowlisted Universal Input & Text Escaping**:
   - `sendUniversalKey` maps strictly from `UniversalInputAction` enum constants to safe Android `KEYCODE_*` integers (`BACK`, `HOME`, `RECENTS`, `WAKE_SCREEN`, `VOLUME_*`, `MEDIA_*`).
   - `encodeAdbInputTextArg` allows printable ASCII (`0x20..0x7E`, max `512` chars) and applies POSIX single-quoting (`quoteAndroidShellArg`) prior to `adb shell input text`.

## Milestone 4 — Live Screen Streaming Consent & Transport Security (`app/`)

1. **Per-Session Android MediaProjection Consent**:
   - Pairing, connecting, or authorizing M3 remote control never enables screen streaming; `MediaProjectionForegroundService` starts live H.264 capture only after the Receiver owner explicitly accepts Android's system screen-capture prompt.
2. **Dual-Pinned mTLS + Token-Bound Media Channel**:
   - Video streams never traverse plaintext UDP/TCP: `PinnedTlsMediaServer` requires client certificate authentication (`needClientAuth = true`), matches the connected Controller SHA-256 X.509 fingerprint, and requires a single-use random `streamToken` emitted only over the active M2 mTLS WebSocket session.
3. **Fail-Closed Tear Down**:
   - Controller disconnect, trust revocation, Receiver owner **Stop Screen Sharing**, `ACTION_SCREEN_OFF` / screen lock, heartbeat timeout, or Android `MediaProjection.Callback.onStop()` immediately stops the H.264 encoder, releases `VirtualDisplay`, and closes the mTLS media socket.

## Milestone 5 — Direct Interaction & Android File Transfer Safeguards (`app/`)

1. **Consent-Gated Bidirectional Android Transfers**:
   - Neither Controller nor Receiver can write files onto the peer silently (`FILE_OFFER` remains `PENDING` until explicit recipient consent; `PinnedTlsFileServer` enforces peer certificate SHA-256 pinning and a single-use `fileToken`).
   - Filenames are sanitized against path separators/traversal and payloads are capped at `256 MiB`, verified via incremental SHA-256 before moving out of `.part` staging into scoped API 29+ `MediaStore.Downloads/TouchBridge`.
2. **Password Field Exclusion**:
   - `TouchBridgeAccessibilityService.dispatchSupportedTextInput` checks `AccessibilityNodeInfo.isPassword` and refuses remote injection onto password fields.
