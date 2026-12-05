# Linkora Tailscale Extension

A community Linkora extension by Hot0ri to expose a Linkora-hosted project privately over Tailscale, without port forwarding. Built from the Linkora extension starter; it runs as its own APK and Android UID and does not modify Linkora Core.

User flow: Linkora project -> Publish/Extensions -> Tailscale -> Select project -> Expose.

Features:

- discovery through `top.linkora.extension.v2.BIND` without a package allowlist;
- extension screen with Connect, project selection, Expose, and Stop;
- tsnet userspace forwarding (no Android VPN service) from the tailnet to a localhost project port;
- Tailscale hostname and connection status returned through the extension API wire fields;
- auth key entered only in the extension UI and stored encrypted in extension-private storage;
- no launcher icon in the production APK;
- caller package and signing-certificate checks.

> [!WARNING]
> Contract v2 is a preview. Linkora can discover this provider today, but the production extension SDK is not frozen. Contract v2 has no dedicated status/hostname method, so status is returned as extra wire fields in `createRuntimeRequest` / `acceptRuntimeResult`; Core may ignore unknown keys until the contract defines them.

## Build

Requirements: JDK 17, Android SDK 37, Android NDK, Go, and gomobile.

```bash
scripts/build-tsnet-aar.sh
./gradlew :contract:testDebugUnitTest :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n dev.hot0ri.linkora.extension.tailscale/.TailscaleActivity
```

Release signing is read from environment variables so no keystore or password is committed:

```bash
HOT0RI_RELEASE_KEYSTORE=/path/outside/repo/hot0ri-tailscale-release.jks \
HOT0RI_RELEASE_KEYSTORE_PASSWORD=... \
./gradlew :app:assembleRelease
```

Open Linkora Marketplace, then check **Installed**. This extension provides `tailscale.http.expose` and currently requires `sample.http.execute`.

See [DEVELOPMENT.md](DEVELOPMENT.md) for the extension contract notes.

## Repository layout

- `app/`: independently installed Tailscale extension APK.
- `go/tsnetbridge/`: Go tsnet bridge bound with gomobile into `app/libs/tsnetbridge.aar` (generated, not committed).
- `scripts/build-tsnet-aar.sh`: builds the tsnet AAR.
- `contract/`: small preview Android transport contract vendored for reproducible builds.
- `catalog-entry.example.json`: Marketplace listing template.

Third-party UI remains inside the extension APK. Do not ask Linkora Core to load extension DEX, Compose, native libraries, or arbitrary web content into its process.

Licensed under the [MIT License](LICENSE).
