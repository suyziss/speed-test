# Suyziss Speed Test

Native Android internet speed tester with an AMOLED interface.

## Measurement engine

- Probes multiple public LibreSpeed test points in parallel.
- Selects the available point with the lowest warmed-up HTTP latency.
- Measures download with 6 parallel streams over an 8-second window.
- Measures upload with 4 parallel streams over a 7-second window.
- Uses 64 MB download requests and 16 MB upload requests.
- Reports throughput from transferred bytes and monotonic elapsed time.
- Reuses HTTP keep-alive connections for latency samples.
- Uses median ping and median consecutive-sample variation for jitter.

The current candidate list includes public LibreSpeed points in Iran, Serbia, Germany, India, Japan, and Singapore. Server availability, routing, load, and the provider's network policy can still affect results. The selected server is the fastest by measured latency, not necessarily the fastest by throughput; real-world results must be checked from the target network.

## Privacy

The test sends ordinary HTTP test traffic to the selected third-party LibreSpeed server. The server can see standard connection metadata such as the public IP address. The app does not send test history or device identifiers to a separate telemetry endpoint.

## Build

```bash
gradle --no-daemon :app:assembleDebug
```

GitHub Actions builds `app-debug.apk` on pushes to `main` and stores it as the `suyziss-speed-test-debug-apk` workflow artifact for 30 days.
