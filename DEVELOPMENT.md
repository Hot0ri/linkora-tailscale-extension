# Build Your Extension

## 1. Choose stable identities

Change `namespace`, `applicationId`, Kotlin packages, provider metadata, descriptor fields, and the example catalog entry. Use IDs under a namespace you control, such as `io.example.linkora.extension.minecraft`.

## 2. Declare capabilities

`PROVIDES` describes what your extension adds. `REQUIRES` describes opaque host, runtime, or extension capabilities it needs. These are comma-separated IDs, not a core enum.

A Minecraft extension might require `runtime.java.execute.v1`; Linkora can then let the user choose any compatible OpenJDK provider. Do not bundle or hardcode that runtime unless your implementation genuinely cannot interoperate.

Keep manifest metadata and `descriptor()` identical.

## 3. Use the host broker

The sample flow is:

1. Linkora calls `createRuntimeRequest()`.
2. The extension returns a required capability and bounded request.
3. Linkora resolves an approved provider and calls it.
4. Linkora returns the provider result through `acceptRuntimeResult()`.

The extension never binds to an arbitrary runtime package directly. This keeps provider selection, grants, audit, and revocation in Linkora Core.

## 4. Keep UI and data isolated

Put full UI in an exported activity that Linkora launches explicitly after user approval. Keep persistent data in extension-owned storage, make it crash-consistent, and expose bounded import/export APIs when users need portability. Do not load extension code into the host process.

## 5. Secure every call

Every AIDL transaction calls `LinkoraHostVerifier.enforce()`. Debug builds allow the local sample Linkora package names without a signer pin. Release builds accept any caller package whose certificate matches `linkora_host_signer_sha256`; no production package allowlist is compiled into the provider.

Request the minimum Android and Linkora permissions. A Linkora grant cannot revoke permissions the user gives your APK directly.

## 6. Background work

This starter is bound and short-lived. A persistent feature needs an explicit user-started foreground-service design, visible notification, durable state, restart backoff, and testing against Android and OEM background restrictions. Do not promise guaranteed always-on operation.

## 7. Test and publish

```bash
./gradlew :contract:testDebugUnitTest :app:lintDebug :app:assembleRelease
apksigner verify --print-certs app/build/outputs/apk/release/app-release-unsigned.apk
sha256sum app/build/outputs/apk/release/app-release-unsigned.apk
```

Sign every update with the same key and publish source plus APK in GitHub Releases. Complete the catalog entry with exact hashes, signer, package identity, version, permissions, capabilities, dependencies, source, and license. A merged listing remains Community unless Linkora itself authored and maintains the package.

