# TouchBridge — Control & Diagnostic Protocol

## Milestone 0 Diagnostic Reachability Protocol

In Milestone 0 (`diagnostic` flavor only), TouchBridge retains a read-only local TCP health probe (`DiagnosticProtocolConstants`) on TCP port `47832`:

- **Request**: `TOUCHBRIDGE_DIAG_PING_V1\n` (`<= 128` bytes UTF-8)
- **Response**: `TOUCHBRIDGE_DIAG_PONG_V1|<sanitizedDeviceLabel>|<sdkInt>\n`

---

## Milestone 2 — Encrypted TLS Control Protocol (`v1`)

Production `controller` and `receiver` flavors communicate exclusively over mutual-TLS RFC 6455 WebSockets (`wss://<lanIp>:<port>/`) using UTF-8 JSON frames validated by `ControlProtocol`:

- **Protocol Version**: `ControlProtocolConstants.PROTOCOL_VERSION = 1`
- **Maximum Frame Size**: `16,384` bytes enforced both at WebSocket frame/fragment parsing (`Draft_6455`, close `1009`) and UTF-8 JSON validation (`OVERSIZED_MESSAGE`); binary frames are rejected (`1003`).
- **Authentication & Resource Bounds**: Only `PAIR_REQUEST` and `SESSION_INIT` are accepted on newly opened mTLS sockets (`15s` unauthenticated idle timeout, max `4` concurrent server connections); `CAPABILITY_NEGOTIATION`, `PING`, `PONG`, and `SESSION_STATUS` require an authenticated session.
- **Strict Parsing**: Unknown keys, invalid types, out-of-range numeric bounds, and non-M2 capabilities fail validation (`MALFORMED_MESSAGE` / `UNSUPPORTED_VERSION` / `UNSUPPORTED_MESSAGE_TYPE`).
- **Heartbeat**: `PING` every `5,000 ms`, `PONG` timeout `12,000 ms` (`HEARTBEAT_TIMEOUT`).

### Allowed M2 Message Types

| Message | Purpose |
|---|---|
| `PAIR_REQUEST` | Controller submits channel-bound `HMAC-SHA256` proof + client nonce over pinned TLS |
| `PAIR_RESULT` | Receiver owner approval/rejection outcome + issued `sessionId` |
| `SESSION_INIT` | Trusted controller reconnect / session establishment |
| `SESSION_ACK` | Receiver confirmation of authenticated peer session |
| `CAPABILITY_NEGOTIATION` | Exchanges heartbeat config and M3 `supportsRemoteControl`; keeps M4–M5 flags (`supportsScreenStream`, `supportsFileTransfer`) `false` |
| `PING` / `PONG` | Liveness verification |
| `SESSION_STATUS` | Synchronization of intermediate phases (`AWAITING_APPROVAL`) |
| `DISCONNECT` | Intentional session termination or revocation notice (`revoked = true`) |
| `ERROR` | Structured error (`PAIR_EXPIRED`, `PAIR_REPLAY`, `PAIR_INVALID_SECRET`, `PAIR_RATE_LIMITED`, `PEER_REVOKED`, `UNTRUSTED_PEER`, `SESSION_BUSY`, `HEARTBEAT_TIMEOUT`, `REMOTE_CONTROL_NOT_AUTHORIZED`, `REMOTE_INPUT_RATE_LIMITED`, `ACCESSIBILITY_UNAVAILABLE`, `STALE_OR_DUPLICATE_INPUT`, etc.) |

---

## Milestone 3 — Remote Control Protocol Extensions (`v1`)

Preserving `ControlProtocolConstants.PROTOCOL_VERSION = 1` and backward compatibility with M2 peers (`supportsRemoteControl = false`), M3 adds three authenticated session messages:

| Message | Direction | Purpose |
|---|---|---|
| `REMOTE_CONTROL_STATE` | Receiver -> Controller | Authoritative lock/readiness push (`authorized`, `accessibilityReady`, `screenInteractive`, `cursorVisible`, `displayWidthPx`, `displayHeightPx`, normalized cursor `cursorXNorm`/`cursorYNorm`, `reason`). Always initialized `authorized = false` on pairing or trusted reconnect. |
| `REMOTE_INPUT_REQUEST` | Controller -> Receiver | Monotonic `seq`-ordered remote input command (`action`, bounded normalized deltas `dxNorm`/`dyNorm`/`scrollDxNorm`/`scrollDyNorm` in `[-1f, 1f]`, `swipeDir`, validated `durationMs`, `clientTimestampMs`). |
| `REMOTE_INPUT_ACK` | Receiver -> Controller | Execution confirmation (`seq`, `executed`, `echoClientTimestampMs`, normalized cursor position, optional `reason`) enabling Controller RTT measurement (`now - echoClientTimestampMs`). |

### Supported `RemoteInputAction` Types
- **Pointer & Continuous Drag**: `MOVE`, `DRAG_START`, `DRAG_MOVE`, `DRAG_END`
- **Taps & Press**: `TAP` (`60 ms`), `DOUBLE_TAP`, `LONG_PRESS` (`MIN_LONG_PRESS_DURATION_MS = 450 ms`, `MAX_LONG_PRESS_DURATION_MS = 2_500 ms`, `DEFAULT_LONG_PRESS_DURATION_MS = 950 ms`)
- **Directional Scrolling & Swipes**: `SCROLL`, `SWIPE` (`UP | DOWN | LEFT | RIGHT`, `MIN_SWIPE_DURATION_MS = 60 ms`, `MAX_SWIPE_DURATION_MS = 1_500 ms`, `DEFAULT_SWIPE_DURATION_MS = 220 ms`)
- **Global Navigation & Safety**: `NAV_BACK`, `NAV_HOME`, `NAV_RECENTS`, `CANCEL` (bypasses queue depth checks to immediately release active drags and clear queued commands)

---

## Milestone 4 — Pinned mTLS Live Screen Streaming (`v1` + `'TBH4'`)

- **Control Signaling (`ControlProtocol`)**:
  - `CapabilityNegotiation` negotiates `supportsScreenStream` while preserving M2/M3 compatibility.
  - `STREAM_CONTROL` (`Controller -> Receiver`): `START`, `STOP`, `REQUEST_KEYFRAME`, `SET_QUALITY` (`LOW_480P` | `BALANCED_720P` | `HIGH_1080P`).
  - `STREAM_STATE` (`Receiver -> Controller`): pushes `active`, `consentPending`, `mediaPort`, single-use `streamToken`, `widthPx`, `heightPx`, `rotationDeg`, `fpsLimit`, `bitrateBps`, `qualityPreset`, and human-readable `reason`.
- **Encrypted Media Socket (`PinnedTlsMediaServer` <-> `PinnedTlsMediaClient`)**:
  - Runs over a dedicated mutual-TLS TLS 1.3/1.2 TCP socket pinned on both endpoints to the peer's Keystore EC P-256 X.509 SHA-256 certificate, followed by single-use `streamToken` handshake verification.
  - Binary `'TBH4'` packet framing carries `widthPx`, `heightPx`, `rotationDeg`, `flags` (`FLAG_CODEC_CONFIG`, `FLAG_KEY_FRAME`), `ptsUs`, and bounded H.264 NAL payloads (`<= 2 MiB`), dropping stale delta frames under backpressure and requesting an IDR sync frame.

For full cryptographic framing and M2–M3 security rules, see [Protocol & Security Specification](PROTOCOL_SECURITY.md).

---

## Milestone 5 — Direct Touch, Text, Media Controls & Android File Transfer (`v1` + `'TBFT'`)

- **Direct Touch, Text & Media Extensions (`RemoteInputAction`)**:
  - `MOVE_ABSOLUTE`, `TAP_AT`, `LONG_PRESS_AT`, `DRAG_START_AT` (normalized `xNorm`/`yNorm` in `[0f, 1f]` mapped inside `computeAspectFitRect` excluding letterbox/pillarbox bands).
  - `TEXT_INPUT` (`textPayload` sanitized `<= 256` chars; injected via `ACTION_PASTE`/`ACTION_SET_TEXT` when an editable non-password input is focused or copied safely to Receiver clipboard).
  - `VOLUME_UP`, `VOLUME_DOWN`, `VOLUME_MUTE`, `MEDIA_PLAY_PAUSE`, `MEDIA_NEXT`, `MEDIA_PREVIOUS`.
- **Android-to-Android File Transfer (`FILE_OFFER`, `FILE_RESPONSE`, `FILE_STATUS` + `'TBFT'`)**:
  - Negotiates `supportsFileTransfer` via `CapabilityNegotiation`; enforces `MAX_FILE_SIZE_BYTES = 256 MiB`, filename sanitization (`sanitizeFileName`), explicit recipient approval (`FILE_RESPONSE`), ephemeral mutual-TLS pinned TCP socket (`PinnedTlsFileServer` <-> `PinnedTlsFileClient`) bound by a single-use `fileToken`, and mandatory SHA-256 digest matching prior to committing into `Downloads/TouchBridge`.
