# FlareGate

A clean, modern Android client for **Cloudflare Tunnel (`cloudflared`)** designed with **Material 3 Expressive** UI.

Tap the central morphing toggle to spin up a quick temporary `https://*.trycloudflare.com` tunnel in seconds, or paste a Cloudflare Tunnel Token to run a permanent custom-domain tunnel directly from your Android device — no root required.

## Screenshots

<table>
  <tr>
    <td align="center"><b>Home / Ready</b></td>
    <td align="center"><b>Live Temporary URL</b></td>
    <td align="center"><b>CF Token Setup</b></td>
    <td align="center"><b>cloudflared Logs</b></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/home.png" width="210" alt="FlareGate Home Ready Screen" /></td>
    <td><img src="docs/screenshots/connected.png" width="210" alt="FlareGate Connected Live URL Screen" /></td>
    <td><img src="docs/screenshots/cf-token.png" width="210" alt="FlareGate Cloudflare Token Configuration" /></td>
    <td><img src="docs/screenshots/logs.png" width="210" alt="FlareGate cloudflared Logs Sheet" /></td>
  </tr>
</table>

## Features

- **One-Tap Center Toggle (Material 3 Expressive)**
  - Morphing hero control built with Jetpack Compose Material 3 `1.5.0` (`MaterialExpressiveTheme`, `MotionScheme.expressive()`, `CircularWavyProgressIndicator`, `LoadingIndicator`, and connected `ButtonGroup` toggle chips).
  - Live uptime timer, tactile haptic feedback, and dynamic color theming (with a warm Cloudflare-inspired palette fallback).
- **Temporary Quick Tunnels & QR Code Sharing**
  - Spawns `cloudflared tunnel --url ...` and surfaces your generated `https://*.trycloudflare.com` link with one-tap **Copy**, **QR Code**, **Share**, and **Open** actions.
  - Configurable local origin mode: **Port / URL**, **Built-in File & Folder Share**, **Phone HTTP Proxy**, or **Demo Page (`--hello-world`)**.
- **Built-in File & Folder Share Server (Zero Termux)**
  - Pick any single file or directory via Android Storage Access Framework (`OpenDocument` / `OpenDocumentTree`) and share a responsive HTML5 Web UI over HTTPS with live filtering, inline image/audio/video/PDF previews, HTTP `Range` byte streaming, and streaming `.zip` folder downloads.
- **Phone HTTP Proxy & WebSocket CONNECT Bridge**
  - Expose your phone's network via a browser Web Proxy & `/proxy?url=…` HTTP gateway, optional Basic/Key authentication, plus a WebSocket TCP relay (`/_ws_tunnel`) and downloadable zero-dependency `bridge.py` (`127.0.0.1:8888`) for apps that require `HTTP CONNECT`.
- **Live Edge & Tunnel Telemetry**
  - Polls `cloudflared`'s local Prometheus metrics endpoint (`127.0.0.1:20241/metrics`) while connected to display Edge POP, transport protocol (`QUIC`/`HTTP2`), RTT, active HA connections, requests, error rate, and total data transferred (`↓ RX` / `↑ TX`).
- **Permanent URLs via Cloudflare Token**
  - Paste a Cloudflare Zero Trust Tunnel Token (`eyJ...`) to run `cloudflared tunnel run --token ...`.
  - Validates the Base64 token locally, extracts Tunnel ID metadata, and stores the token encrypted via **Android Keystore (AES-256-GCM)** inside Jetpack DataStore.
  - Optional permanent URL bookmark for quick Copy/Open/Share/QR access when connected.
- **Quick Settings Tile, Glance Widget & Notifications**
  - Android Quick Settings `TileService`, Material 3 Jetpack Glance home screen widget (live status, data used, Start/Stop, Copy URL), and foreground `dataSync` notification with **Stop Tunnel** and **Copy URL** actions.
- **Unrooted Android Compatibility**
  - Packages `cloudflared` compiled for `arm64-v8a`, `armeabi-v7a`, and `x86_64` as `libcloudflared.so` inside `jniLibs` (`useLegacyPackaging = true`, `extractNativeLibs = true`) so Android grants execution rights cleanly under W^X.
  - Injects [`android_compat.go`](cloudflared-android/overlay/android_compat.go) to override Go's `/etc/resolv.conf` / `[::1]:53` fallback using active device DNS servers from `ConnectivityManager` (with fallback to `1.1.1.1:53`, `1.0.0.1:53`, `8.8.8.8:53`), and exports Android's trusted X.509 CA bundle to `SSL_CERT_FILE`.

## Build From Source

### Prerequisites
- JDK 21+
- Go 1.27+
- Android SDK (Platform 37.2, Build-Tools 37.0.0)

### 1. Build `cloudflared` Android Binaries
```bash
./scripts/build-cloudflared.sh
```
This clones `cloudflare/cloudflared`, applies [`cloudflared-android/overlay/android_compat.go`](cloudflared-android/overlay/android_compat.go), and builds stripped binaries for `arm64-v8a`, `armeabi-v7a`, and `x86_64` into `app/src/main/jniLibs/`.

### 2. Run Tests & Build APK
```bash
./gradlew testDebugUnitTest assembleDebug
```
For release builds with ABI splits + universal APK:
```bash
./gradlew assembleRelease -Pflaregate.abiSplits=true
```

## CI & Automated Releases

- **CI ([`.github/workflows/ci.yml`](.github/workflows/ci.yml))**: Runs on pushes and PRs to `main` — compiles `cloudflared`, runs unit tests, Android lint, and builds the debug APK.
- **Release ([`.github/workflows/release.yml`](.github/workflows/release.yml))**: Triggered by pushing a version tag (`v*.*.*`) or manually via `workflow_dispatch`. Builds `universal`, `arm64-v8a`, `armeabi-v7a`, and `x86_64` APKs plus `SHA256SUMS.txt` and publishes a GitHub Release.
  - Optional GitHub Secrets for custom release signing: `SIGNING_KEYSTORE_BASE64`, `SIGNING_STORE_PASSWORD`, `SIGNING_KEY_ALIAS`, `SIGNING_KEY_PASSWORD`. (If omitted, release builds sign with the debug keystore so APKs remain directly installable.)
