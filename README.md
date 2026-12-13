# OpenTailcat

Android app for self-hosted [Tailcat](https://github.com/tailscale/tailcat) exit gateways. Route your phone through a gateway with a `tc…` token, or share your phone's connection as a temporary exit node — peer-to-peer over WireGuard/Magicsock with DERP fallback, no accounts, and no control plane.

Independent community project, not affiliated with Tailscale Inc.

| Connect | Share | Benchmark | Settings |
| --- | --- | --- | --- |
| ![Connect screen](docs/screenshots/home-connected.png) | ![Share setup](docs/screenshots/share-setup.png) | ![Network benchmark](docs/screenshots/network-benchmark.png) | ![Settings screen](docs/screenshots/settings.png) |

## What it does

- **Client VPN (`Connect`):** Captures IPv4/IPv6 TCP, UDP, and DNS in a userspace gVisor stack and forwards them over WireGuard to your gateway. Supports multiple profiles (paste or QR image import without camera permission), per-profile DNS policy, configurable MTU (1280–1500), per-app split tunneling, an offline best-effort RIR country filter, live route/RTT/exit-IP telemetry, Android Always-on VPN with lockdown, and lock-screen disconnect protection.
- **Exit node (`Share`):** Turns the phone into a temporary Tailcat exit gateway with ephemeral in-memory keys, a QR/copyable `tc…` code, per-device approval (default) or time-limited open admission, `15m`/`1h`/`4h`/`24h`/`∞` timer, automatic or custom DERP relay, and private-LAN/loopback destination blocking. Mutually exclusive with the client VPN.
- **Benchmark:** Measures HTTPS latency, jitter, download, and upload through the tunnel when connected, or over device routes when disconnected.

## Install

Requires Android 8.0+ (`arm64-v8a` for phones, `x86_64` for emulators).

1. Download the APK and `OpenTailcat-<version>-SHA256SUMS.txt` from **Releases** (changelogs and hashes are in [docs/releases/](docs/releases/)).
2. Verify the SHA-256 checksum and install. The `github` flavor includes a signature-pinned in-app updater; the `fdroid` flavor removes the updater completely.
3. Open the gateway picker, add a `tc…` token (e.g. from `tailcat serve exit-node` or another phone's **Share** tab), and tap the Connect ring.

## Status & privacy

- **Development preview (`testRouting: true`):** Connects and forwards traffic with live gateways, but physical ARM64 dual-capture leak testing, physical-phone hosting endurance, and production release signing are still open. Do not rely on it for sensitive traffic yet.
- **Local-only privacy:** No accounts, ads, analytics, or crash reporting. Profiles and tokens are encrypted with AES-256-GCM in Android Keystore with cloud backup disabled. Network traffic goes only to your gateway/DERP relays (`tailcat.dev/derpmap.json` when using public relays), TLS-pinned `1.1.1.1` (IP readout), TLS-pinned `speed.cloudflare.com` (on-demand benchmark), and GitHub Releases (`github` flavor updates). See [PRIVACY_POLICY.md](PRIVACY_POLICY.md) and [docs/signing.md](docs/signing.md).

## Build from source

```bash
git submodule update --init
./gradlew assembleGithubDebug
```

Kotlin changes build against the checked-in `libtailcat.aar` without Go or the NDK. Full build, verification, and AAR rebuild instructions are in [AGENTS.md](AGENTS.md#build-and-verify).

## Docs & license

[AGENTS.md](AGENTS.md) · [docs/README.md](docs/README.md) · [docs/releases/](docs/releases/) · [PRIVACY_POLICY.md](PRIVACY_POLICY.md) · [SECURITY.md](SECURITY.md)

Apache License 2.0 ([LICENSE](LICENSE)).
