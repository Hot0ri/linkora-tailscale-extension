# Linkora Tailscale Extension

A community Linkora extension by Hot0ri to expose a Linkora-hosted project privately over Tailscale, without port forwarding. Built from the Linkora extension starter; it runs as its own APK and Android UID and does not modify Linkora Core.

This first step demonstrates:

- discovery through `top.linkora.extension.v2.BIND` without a package allowlist;
- extension execution in its own APK and Android UID;
- opaque provided and required capabilities;
- requesting a compatible runtime through the Linkora host broker without naming or bundling that runtime;
- caller package and signing-certificate checks.

> [!WARNING]
> Contract v2 is a preview. Linkora can discover this provider today, and runtime interaction has passed the isolated QA POC, but the production extension SDK is not frozen. Expect changes before publishing sensitive or long-lived features.

## Quick start

Requirements: JDK 17 and Android SDK 37.

```bash
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell monkey -p dev.hot0ri.linkora.extension.tailscale \
  -c android.intent.category.LAUNCHER 1
```

Open Linkora Marketplace, then check **Installed**. This extension provides `tailscale.http.expose` and currently requires `sample.http.execute`, which the host can resolve to a compatible runtime without either package knowing the other's package name. tsnet tailnet forwarding is the next step and is not implemented yet.

See [DEVELOPMENT.md](DEVELOPMENT.md) for the extension contract notes.

## Repository layout

- `app/`: independently installed Tailscale extension APK.
- `contract/`: small preview Android transport contract vendored for reproducible builds.
- `catalog-entry.example.json`: unpublished Marketplace listing template.

Third-party UI remains inside the extension APK. Do not ask Linkora Core to load extension DEX, Compose, native libraries, or arbitrary web content into its process.

Licensed under the [MIT License](LICENSE).

