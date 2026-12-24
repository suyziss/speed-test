# Suyziss Speed Test

An Android internet speed tester with an AMOLED interface inspired by the reference screenshots.

## Features
- Live circular speed gauge with animated needle and progress arc.
- Download, upload, HTTP latency, and jitter measurements.
- AMOLED-first dark interface with cyan/teal accents.
- Connection details, recent test history, and app settings.
- Debug APK artifact built automatically by GitHub Actions.

## Measurement backend
The app uses the public LibreSpeed demo backend over HTTPS:
- `GET /backend/empty.php` for latency samples.
- `GET /backend/garbage.php?ckSize=8` for download throughput.
- `POST /backend/empty.php` for upload throughput.

A full test transfers approximately 27 MiB at the configured test sizes. Results depend on the route to the public test server and current server load. The app does not call a separate telemetry endpoint or upload a saved test history. The remote server still receives the network requests and can observe normal connection metadata such as the client's IP address.

## Build
Open the project in Android Studio or build it with Gradle:
```bash
gradle :app:assembleDebug
```

GitHub Actions builds `app-debug.apk` on each push to `main` and stores it as the `suyziss-speed-test-debug-apk` workflow artifact for 30 days.
