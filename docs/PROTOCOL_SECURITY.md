# TouchBridge — M2 Protocol & Security Architecture

## 1. Scope & Role Boundaries

Milestone 2 introduces authenticated local-network discovery, pairing, encrypted control transport, and session lifecycle management across the existing `controller` and `receiver` product flavors while keeping `diagnostic` isolated for M0 benchmarks and keeping M1 DataStore settings untouched.

- **Zero external infrastructure**: No cloud servers, accounts, paid APIs, ADB, USB debugging, or root access are used during normal Android-to-Android operation.
- **Role isolation preserved**:
  - `controller` owns camera QR scanning (`CAMERA` permission), NSD discovery browsing, manual endpoint entry, trusted receiver storage, and client-side TLS WebSocket initiation.
  - `receiver` owns `NsdManager` service advertisement, TLS WebSocket listening, pairing session issuance/QR generation, explicit owner approval UI, trusted controller registry/revocation, and does **not** request `CAMERA`.
  - M4–M5 capabilities (screen streaming, file transfer) and remote command execution remain strictly excluded (M3 `supportsRemoteControl` activates only when negotiated and explicitly authorized per session by the Receiver owner).

---

## 2. Dependency Decisions

| Library | Version | Scope | Justification |
|---|---|---|---|
| `org.jetbrains.kotlinx:kotlinx-serialization-json` | `1.8.1` | Shared (`implementation`) | Strict schema-validated JSON control frames; pure Kotlin so protocol tests run in JVM `src/test/` without Android `org.json` stubs. |
| `com.squareup.okhttp3:okhttp` | `4.12.0` | Shared (`implementation`) | Mature RFC 6455 `wss://` client supporting custom `SSLSocketFactory`, certificate-pinned `X509TrustManager`, `HostnameVerifier`, and WebSocket timeouts. |
| `org.java-websocket:Java-WebSocket` | `1.6.0` | Shared (`implementation`) | Lightweight embedded RFC 6455 server compatible with Android 10–16 (`SSLParametersWebSocketServerFactory` + TLS client certificate inspection). |
| `com.google.zxing:core` | `3.5.3` | Shared (`implementation`) | Pure-JVM QR `BitMatrix` generator for offline pairing QR rendering on Receiver. |
| `com.journeyapps:zxing-android-embedded` | `4.3.0` | Controller (`controllerImplementation`) | `ScanContract` QR scanner scoped exclusively to `controller`, isolating `CAMERA` permission away from `receiver` and `diagnostic`. |

Built-in platform APIs used directly:
- `java.security.KeyStore` (`AndroidKeyStore`) for non-exportable ECDSA `secp256r1` identity keys and AES-256-GCM storage encryption keys (verified `SECURITY_LEVEL_TRUSTED_ENVIRONMENT` on both `SM-M076B` API 36 and `SM-X205` API 34).
- `android.net.nsd.NsdManager` (`registerServiceInfoCallback` on API 34+, `resolveService` fallback on API 29–33).
- `android.net.ConnectivityManager.NetworkCallback` for live Wi-Fi / LAN drop and recovery handling.

Dependency security review notes:
- `okhttp:4.12.0`: core artifact free of known active CVEs (optional `okhttp-brotli` CVE-2023-3782 module is not used).
- `Java-WebSocket:1.6.0`: includes the CVE-2020-11050 fix (`1.5.0+`); TouchBridge uses `WebSocketServer` only with explicit `SSLParameters`, client certificate enforcement, and `Draft_6455` `maxFrameSize = 16_384`. Under JVM `-ea` unit test assertions, abrupt client close during TLS handshake can occasionally trigger `Java-WebSocket`'s internal `SSLSocketChannel2.processHandshake` `assert`; Android ART does not enable `-ea` in app builds.
- `zxing:core:3.5.3`, `zxing-android-embedded:4.3.0`, `kotlinx-serialization-json:1.8.1`: no known active CVEs at reviewed versions (`zxing-android-embedded` is maintenance-mode and scoped exclusively to `controller`).

---

## 3. Device Identity & Certificate Pinning

1. Each device flavor initializes an EC P-256 (`secp256r1`) keypair + X.509 certificate in `AndroidKeyStore` (`PURPOSE_SIGN | PURPOSE_VERIFY`, SHA-256/384/512 digests, password `null`). Private keys never leave Keystore TEE/StrongBox.
2. Each device's canonical `deviceFingerprintSha256` is the lowercase hex SHA-256 digest of its DER-encoded X.509 certificate (`cert.encoded`). Its human-readable confirmation ID is the first 16 hex characters grouped as `XXXX-XXXX-XXXX-XXXX`.
3. **Zero Trust-On-First-Use & No Wildcard Trust**:
   - System CA trust and arbitrary self-signed certificates are never accepted.
   - Controller `X509TrustManager` always compares the presented server leaf certificate SHA-256 (`MessageDigest.isEqual`) against either the out-of-band pinned QR fingerprint (`pairing`) or the persisted `TrustedPeerRecord.fingerprintSha256` (`session`).
   - Receiver configures `SSLParameters.needClientAuth = true` on its TLS WebSocket server, verifies ECDSA X.509 client certificate integrity, and reads `SSLSession.peerCertificates[0]` directly inside `onOpen` rather than trusting self-reported JSON identifiers.

---

## 4. Authenticated Pairing Protocol (`M2.2`)

### 4.1 QR / Copyable Pairing Bootstrap URI
Receiver generates a fresh single-use pairing session (`ttlMs = 120_000`, `maxAttempts = 5`, `256-bit` `SecureRandom` secret):

```text
touchbridge://pair?v=1&ip=<lanIpv4>&port=<tlsPort>&fp=<receiverCertSha256B64u>&pid=<pairingId>&sec=<secretB64u>&exp=<epochMs>&name=<urlEncodedName>
```

### 4.2 Handshake & Channel Binding
1. Controller parses the pairing URI (or receives scanned QR / pasted payload, optionally overriding `ip:port` via manual entry), checks `now <= exp`, and opens a `wss://` connection pinning `fp`.
2. Controller sends `PAIR_REQUEST` containing `pairingId`, `controllerDisplayName`, `clientNonceB64u` (`128-bit` random), and:
   ```text
   proof = HMAC-SHA256(key = secretBytes,
     data = "TB_PAIR_V1|" + pairingId + "|" + receiverFpHex + "|" + controllerFpHex + "|" + clientNonceB64u)
   ```
   Here `controllerFpHex` is verified by Receiver from `SSLSession.peerCertificates[0]`, binding the proof directly to both ends of the active mTLS session.
3. Receiver rejects expired sessions (`PAIR_EXPIRED`), reused `pairingId`/nonces (`PAIR_REPLAY`), invalid HMACs (incrementing failure counter; `>= 5` locks session and enforces cooldown `PAIR_RATE_LIMITED`), or malformed messages.
4. On valid proof verification, Receiver consumes `pairingId` (single-use), moves UI to **Incoming Approval**, displays Controller display name + `XXXX-XXXX-XXXX-XXXX` identity code, and waits for **explicit owner tap** (`Approve` or `Reject`, bounded by `45_000 ms` approval timeout).
5. On **Approve**, both devices persist each other's pinned certificate SHA-256 in AES-256-GCM encrypted app storage (`TrustedPeerStore`), Receiver sends `PAIR_RESULT(approved = true, sessionId)`, and both transition cleanly through `SessionStateMachine.authenticateAndConnect(...)`.

---

## 5. Discovery (`M2.1`) & Fallback Behavior

- **NSD Service Type**: `_touchbridge._tcp.`
- **TXT Attributes** (strictly non-sensitive):
  - `v`: `"1"`
  - `role`: `"RECEIVER"`
  - `name`: sanitized display name (max 40 chars)
  - `avail`: `"READY" | "PAIRING" | "BUSY"`
  - `fp8`: first 8 hex chars of Receiver certificate SHA-256
- **Deduplication & Stale Cleanup**: Resolved records normalize `(serviceName, fp8)` keys, filter loopback/invalid hosts, update changed ports/IPs cleanly, and evict lost or stale entries (`> 30s` unresolved).
- **Manual Fallback**: When mDNS multicast is blocked (e.g., campus Wi-Fi client isolation confirmed during D0), manual `IP + Port` works identically for both QR pairing bootstrap and trusted-peer reconnection.

---

## 6. Versioned Control Protocol (`M2.3`)

Every WebSocket text frame is UTF-8 JSON bounded by `MAX_MESSAGE_BYTES = 16_384` with `protocolVersion = 1`:

| Type | Direction | Purpose |
|---|---|---|
| `PAIR_REQUEST` | Controller -> Receiver | Submit channel-bound HMAC proof + device metadata |
| `PAIR_RESULT` | Receiver -> Controller | Owner approval/rejection result + `sessionId` |
| `SESSION_INIT` | Controller -> Receiver | Resume/establish authenticated session for an existing trusted peer |
| `SESSION_ACK` | Receiver -> Controller | Confirm active session + `protocolVersion` |
| `CAPABILITY_NEGOTIATION` | Bidirectional | Exchange M2–M3 capabilities (`heartbeatMs`, `protocolVersion`, role, `supportsRemoteControl`; media/file flags `false`) |
| `REMOTE_CONTROL_STATE` | Receiver -> Controller | Authoritative lock/readiness/display snapshot (always `authorized = false` on new session) |
| `REMOTE_INPUT_REQUEST` | Controller -> Receiver | Monotonic `seq`-ordered gesture/move/nav payload validated before queueing |
| `REMOTE_INPUT_ACK` | Receiver -> Controller | Execution confirmation + timestamp echo for RTT measurement |
| `PING` / `PONG` | Bidirectional | Liveness heartbeat (`5s` interval, `12s` timeout) |
| `SESSION_STATUS` | Bidirectional | Current phase / availability notification |
| `DISCONNECT` | Bidirectional | Clean session termination with reason |
| `ERROR` | Bidirectional | Validation, auth, rate-limit, revocation, or unsupported message rejection |

Unknown message `type` values, oversized single or fragmented WebSocket frames (`> 16_384` bytes, rejected by `Draft_6455` before reassembly with close `1009`), binary frames (`1003`), unauthenticated control/remote-input messages, invalid `protocolVersion`, or M4–M5 action payloads are rejected immediately. Server sockets are capped at `MAX_CONCURRENT_CONNECTIONS = 4` with a `15_000 ms` unauthenticated idle timeout, and brute-force rate-limit cooldowns (`5` failed attempts → `30s`) persist across `startPairingSession()` regenerations and connection resets. Pairing construction was reviewed internally against established security practices; no independent external security audit has been performed (deferred to M6).

---

## 7. Trusted Reconnection & Revocation (`M2.4`)

- **Reconnection**: If a `Connected` transport drops due to transient Wi-Fi disruption or heartbeat timeout, Controller enters `Reconnecting` and retries with bounded exponential backoff (`1s`, `2s`, `4s`, `8s`; max 4 attempts) **only** if the target remains a trusted, unrevoked peer and the user has not disconnected.
- **Revocation**:
  - **Receiver Revoke**: Deletes/marks the controller fingerprint revoked in `TrustedPeerStore`, closes any open socket for that controller with `DISCONNECT("Trust revoked by receiver")`, and refuses future `SESSION_INIT` / `PAIR_REQUEST` frames (`PEER_REVOKED`).
  - **Controller Forget**: Disconnects any open session and deletes the receiver's pinned fingerprint from Controller's `TrustedPeerStore`.

---

## 8. Milestone 3 Remote Input Gate & Execution Invariants

- **Default Locked Session**: Every pairing or trusted reconnection initializes `RemoteInputCoordinator` with `authorized = false`, `seq = 0`, and hidden cursor overlay; remote input frames before owner tap on **Allow Remote Control** return `REMOTE_CONTROL_NOT_AUTHORIZED`.
- **Gatekeeping & Bounds**: `RemoteInputCoordinator` enforces monotonic `seq` (`STALE_OR_DUPLICATE_INPUT`), finite normalized deltas `[-1f, 1f]`, duration validation (`450..2,500 ms` long press, `60..1,500 ms` swipe), `MAX_REMOTE_COMMANDS_PER_SEC = 120`, pointer delta coalescing, and `MAX_DISCRETE_INPUT_QUEUE = 16` (`CANCEL` always bypasses limits to release active drags).
- **Safe Halt Triggers**: Disconnect, peer revocation, heartbeat timeout, **Stop Remote Control**, device lock/screen-off, and Accessibility unbind all call `haltRemoteControl(...)`, cancelling queued/ongoing strokes and hiding the `TYPE_ACCESSIBILITY_OVERLAY` cursor and banner.
