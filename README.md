# Linkora Tailscale Extension

A community Linkora extension by Hot0ri to expose a Linkora-hosted project privately over Tailscale, without port forwarding. Built from the Linkora extension starter; it runs as its own APK and Android UID and does not modify Linkora Core.

User flow: Linkora project -> Publish/Extensions -> Tailscale -> Select project -> Expose.

Features:

- discovery through `top.linkora.extension.v2.BIND` without a package allowlist;
- extension screen with a single Connect -> Select project -> Expose / Stop flow, status card, and copy-URL action;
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

Open Linkora Marketplace, then check **Installed**. This extension provides `tailscale.http.expose` and requires `runtime.http.execute.v1` (stable production capability, following the starter convention `runtime.<kind>.execute.v1`).

See [DEVELOPMENT.md](DEVELOPMENT.md) for the extension contract notes.

## Release host-signer pin and smoke test

Release builds pin the Linkora host signer in
`app/src/release/res/values/strings.xml` (`a892cfeaaf6c5e2cdf1f80d4d522af3364fb23985d5bf456400ad9aa1a2c8ea2`), derived with
`apksigner verify --print-certs` from the installed `top.linkora.mobile`
v0.7.0 on the test phone. Its certificate DN is `CN=Android Debug`, and
`top.linkora.mobile.pccontrolqa` uses the same signer. Rotate the pin when
Linkora ships with a production release signer. Release calls fail closed if
the pin is missing, malformed, or does not match the caller. Debug builds
leave the pin empty and allow the known local Linkora packages.

`scripts/release-smoke-test.sh` builds the signed release APK, installs it,
then builds and installs the `smoke/` harness signed with the Linkora host
keystore (`~/.android/debug.keystore` by default, override with
`LINKORA_HOST_KEYSTORE`). The harness binds through
`top.linkora.extension.v2.BIND`, calls `descriptor()` and one
`createRuntimeRequest()`, and logs `LINKORA_SMOKE_PASS` only if the
descriptor and required capability match. It is a host-signer harness, not
Linkora Core itself; driving the Linkora UI still requires an unlocked phone.

## Android tsnet workaround

Android 10+ denies untrusted apps `NETLINK_ROUTE` bind (b/155595000), so
Go's `net.Interfaces()` fails inside tsnet's netmon with
`route ip+net: netlinkrib: permission denied` and the node never joins.
`go/tsnetbridge/android_interfaces.go` registers a
`netmon.RegisterInterfaceGetter` backed by bionic `getifaddrs()` (ioctl
path, allowed for untrusted apps) before tsnet starts, with a synthetic
loopback/default-route fallback. No VpnService is needed for userspace
`tsnet.Server.Listen` expose. The bridge also sets app-private
HOME/TMPDIR/TS_LOGS_DIR, logs redacted tsnet output to logcat, and only
reports connected/exposed after `srv.Up()` reaches BackendState Running.

Live-verified on TECNO LG7n (Android 12): node reached Running, exposed
`http://linkora-phone.tail79c160.ts.net/`, and a tailnet peer fetched the
local project through both the MagicDNS name and the 100.x address.

## Repository layout

- `app/`: independently installed Tailscale extension APK.
- `go/tsnetbridge/`: Go tsnet bridge bound with gomobile into `app/libs/tsnetbridge.aar` (generated, not committed).
- `scripts/build-tsnet-aar.sh`: builds the tsnet AAR.
- `contract/`: small preview Android transport contract vendored for reproducible builds.
- `smoke/`: host-signer release smoke-test harness (not shipped in the extension APK).
- `scripts/release-smoke-test.sh`: release bind/request smoke test.
- `catalog-entry.example.json`: Marketplace listing template.

Third-party UI remains inside the extension APK. Do not ask Linkora Core to load extension DEX, Compose, native libraries, or arbitrary web content into its process.

Licensed under the [MIT License](LICENSE).


## Dynamic project

The project shown is supplied by Linkora, not hardcoded. When Linkora opens
the extension it can pass `projectId`, `projectName`, and `localPort` as
activity extras (aliases `id`, `name`/`title`, `port`, and a runtime `url`
are also accepted), or the same fields in `createRuntimeRequest` /
`acceptRuntimeResult` wire maps. The UI, status, and API responses update
when a different project is supplied, including through `onNewIntent` while
the screen is already open. Manual name/port is an Advanced fallback only
when no Linkora project was supplied.

Contract v2 has no project-list/enumeration method, so the extension cannot
list every Linkora project by itself. The picker shows the one project the
host supplied and can refresh it; a host `listProjects` contract field is
the missing piece for a full multi-project picker.
