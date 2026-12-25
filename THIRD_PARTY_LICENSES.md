# TouchBridge — Third-Party Open-Source Software & Compliance Notice

TouchBridge is packaged for **personal testing and private desktop/mobile use**. Below is the inventory of third-party software components linked by the Android application (`app/`) and macOS Desktop Companion (`desktop/`), together with external runtime tool separation.

---

## 1. Android Application Libraries (`app/`)

| Dependency | License | Purpose |
|---|---|---|
| Kotlin Standard Library & Coroutines (`JetBrains`) | Apache License 2.0 | Asynchronous runtime and language standard library |
| AndroidX (`core-ktx`, `activity-compose`, `lifecycle-*`, `navigation-compose`, `datastore-preferences`) | Apache License 2.0 | Compose lifecycle, adaptive UI, DataStore persistence |
| Jetpack Compose BOM / Material 3 / Icons Core (`Google`) | Apache License 2.0 | Declarative UI and Weave Material 3 components |
| `kotlinx-serialization-json` | Apache License 2.0 | Strict control protocol JSON parsing |
| `OkHttp` (`com.squareup.okhttp3`) | Apache License 2.0 | Mutual-TLS pinned WebSocket client (`controller`) |
| `Java-WebSocket` (`org.java-websocket`) | MIT License | Mutual-TLS RFC 6455 WebSocket server (`receiver`) |
| `ZXing Core` & `zxing-android-embedded` | Apache License 2.0 | QR bitmap generation and Controller QR camera scanner |
| JUnit 4 & AndroidX Test / Espresso | EPL-1.0 / Apache 2.0 | Development unit & instrumentation test harnesses only |

---

## 2. macOS Desktop Companion (`desktop/`)

| Package | License | Scope |
|---|---|---|
| `electron` | MIT License | macOS desktop application shell |
| `react` & `react-dom` | MIT License | Renderer UI |
| `vite`, `vitest`, `typescript`, `eslint`, `electron-builder` | MIT / Apache-2.0 (`typescript`) | Development build, test, lint, and `.app` packaging tools |

Runtime production dependency check (`cd desktop && npm audit --omit=dev`): **0 vulnerabilities**.

---

## 3. External Host Tools (Not Bundled inside `TouchBridge Desktop.app`)

`TouchBridge Desktop.app` **does not embed or redistribute** third-party native CLI executables or media libraries:

- **Android Debug Bridge (`adb`)**: Discovered at runtime from the user's Android SDK Platform-Tools or Homebrew (Apache License 2.0, Copyright Google / AOSP).
- **`scrcpy` & `FFmpeg` (`libavcodec` / `libavformat` / `SDL3`)**: Discovered at runtime from the user's Homebrew installation (`scrcpy` is Apache License 2.0; `FFmpeg` binaries linked by Homebrew `scrcpy` carry **GPL/LGPL** terms). Keeping `scrcpy` as a user-installed external tool avoids binary redistribution of GPL/LGPL artifacts inside TouchBridge's proprietary bundle. Any future public distribution bundling `scrcpy`/`ffmpeg` must satisfy applicable GPL/LGPL source-offer obligations in full.
