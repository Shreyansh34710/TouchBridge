# Contributing & Issue Reporting

Thank you for testing TouchBridge!

## Building Locally

### Android (Unified APK)
Requires JDK 17/21 and Android SDK (API 36). Set `sdk.dir` in `local.properties`.

```bash
./gradlew :app:testUnifiedDebugUnitTest :app:assembleUnifiedDebug :app:lintUnifiedDebug
```

> **Tip**: Keep the repository outside cloud-synced folders (such as iCloud Drive) to avoid transient build-cache locks.

### macOS Desktop
Requires Node.js, local `adb`, and local `scrcpy` (not bundled).

```bash
cd desktop
npm install
npm test
npm run typecheck
npm run lint
npm run build
```

## Reporting Issues
When opening an issue, please include:
1. Platform & versions (Android device model, OS version, macOS version, TouchBridge version).
2. Connection type (USB / Wi-Fi / same LAN).
3. Exact steps to reproduce and expected vs. actual behavior.
4. Redacted screenshots/logs only — **remove any personal notifications, pairing codes, IP addresses, or device serials** before sharing.
