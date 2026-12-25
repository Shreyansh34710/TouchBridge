# Security & Privacy Policy

## Security Model
- **Local-only networking**: TouchBridge communicates directly over your local Wi-Fi network or USB (`adb`/`scrcpy` on macOS). There is no cloud account, telemetry, advertising, or background relay server.
- **Mutual TLS with certificate pinning**: First-time Android pairing uses a short-lived single-use QR payload (`120s`) with `HMAC-SHA256` channel binding and Android Keystore EC P-256 keys (`secp256r1`).
- **Explicit receiver consent**: Pairing never grants remote input or screen viewing automatically. Remote control requires explicit authorization + Android Accessibility Service; live mirroring requires per-session Android `MediaProjection` consent.
- **File transfer integrity**: All transfers use explicit recipient consent, safe filename sanitization, and mandatory SHA-256 checksum verification.
- **Electron desktop isolation**: Context isolation enabled, Node integration disabled, renderer sandbox enabled, strict CSP, and array-argument process execution (no shell interpolation).

## Privacy
- TouchBridge does not collect, upload, or sell personal data.
- Clipboard contents, pairing codes, and device tokens are not logged.
- Never commit keystores, `local.properties`, personal screenshots, or private device serials/IPs to version control.

## Reporting a Vulnerability
Please report security issues privately by contacting the repository maintainer rather than opening a public issue containing exploit details. Include:
- Affected component (Android / macOS Desktop / Protocol)
- App version and OS version
- Steps to reproduce and potential impact

Detailed architecture documentation is in [docs/SECURITY.md](docs/SECURITY.md) and [docs/PROTOCOL_SECURITY.md](docs/PROTOCOL_SECURITY.md).
