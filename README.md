# Suyziss Speed Test

An Android internet speed tester with an AMOLED interface inspired by classic speed-test dashboards.

## Features
- Download, upload, latency and jitter measurements.
- Live circular speed gauge and staged test progress.
- Dark AMOLED-first interface with cyan/teal accents.
- Wi-Fi/mobile connection summary.
- Results summary after each run.

## Build
The project is built with Android Gradle Plugin and Kotlin. GitHub Actions produces a debug APK on pushes to `main`.

## Measurement service
The first implementation uses Cloudflare's public Network Quality measurement endpoints:
- `GET https://speed.cloudflare.com/__down?bytes=N`
- `POST https://speed.cloudflare.com/__up?bytes=N`

Measurements are best-effort network estimates and may differ from other speed-test services depending on route, server load, and connection conditions.
