# Suyziss Speed Test

An Android internet speed tester with an AMOLED interface inspired by the supplied reference screenshots.

## Features
- Live circular speed gauge with animated progress.
- Download, upload, HTTP latency, and jitter measurements.
- AMOLED-first dark interface with cyan/teal accents.
- Connection details, recent test history, and settings.
- Debug APK artifact built by GitHub Actions.

## Measurement servers
The app uses public LibreSpeed test points from the LibreSpeed community server list. It tries the Bangalore point first, then Tokyo and Singapore if the ping endpoint is unavailable. The app uses each server's configured endpoint paths rather than assuming every server has the same URL layout.

The public servers are third-party services. Test results depend on their current availability, server load, and network route. They receive the network requests and ordinary connection metadata such as the client's IP address. The app does not send test history or device identifiers to a separate telemetry endpoint.

## Build
```bash
gradle :app:assembleDebug
```

GitHub Actions builds `app-debug.apk` on pushes to `main` and stores it as the `suyziss-speed-test-debug-apk` workflow artifact for 30 days.
