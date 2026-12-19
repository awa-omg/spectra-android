<div align="center">

<img src="assets/logo.svg" alt="Spectra logo" width="96" height="96">

# Spectra for Android

Local-first, peer-to-peer image curation over I2P. No central servers, no user accounts.

[![Release](https://img.shields.io/github/v/release/awa-omg/spectra-android?include_prereleases&style=flat-square&label=release&labelColor=1F1E1B&color=4F5570)](https://github.com/awa-omg/spectra-android/releases)
[![Build](https://img.shields.io/github/actions/workflow/status/awa-omg/spectra-android/ci.yml?branch=main&style=flat-square&label=build&labelColor=1F1E1B)](https://github.com/awa-omg/spectra-android/actions/workflows/ci.yml)
[![Android 9.0+](https://img.shields.io/badge/android-9.0%2B-2F6DB5?style=flat-square&labelColor=1F1E1B)](#requirements)
[![License: MIT](https://img.shields.io/github/license/awa-omg/spectra-android?style=flat-square&label=license&labelColor=1F1E1B&color=66625B)](LICENSE)

Android port of [Spectra](https://github.com/Laingineer/spectra), created by [Laingineer](https://x.com/laingineer).

</div>

---

Your image library, SQLite catalog, and cryptographic keys stay on your device. Other Spectra nodes fetch shared pins directly from your phone over I2P tunnels using a native Kotlin and Jetpack Compose interface backed by the upstream Rust core (`spectra-core` and `spectra-net`).

> [!NOTE]
> **Alpha status (`0.1.35-alpha`):** Local libraries, boards, I2P discovery, chunk-verified downloads, sensitive-content filtering, and passphrase-protected key storage are functional. Several desktop Spectra features are not yet exposed in the Android UI, including Pinterest board imports, direct peer messaging, I2P name registration helpers, and board merging.

---

## Requirements

- Android 9.0 (API level 28) or later on `arm64-v8a`, `armeabi-v7a`, or `x86_64`.
- An active I2P router with the SAM bridge enabled (default `127.0.0.1:7656`), such as [i2pd](https://f-droid.org/packages/org.purplei2p.i2pd/) or [I2P](https://f-droid.org/packages/net.i2p.android.router/) on F-Droid, or a trusted router on your local network.

Without an I2P router, your local library and boards remain usable offline, while peer discovery and remote downloads are unavailable.

---

## Installation and Verification

Download the signed APK (`spectra-<version>.apk`) and checksum file (`spectra-<version>.apk.sha256`) from [GitHub Releases](https://github.com/awa-omg/spectra-android/releases).

Verify the file digest:

```sh
sha256sum -c spectra-0.1.35-alpha.apk.sha256
```

Verify the APK signing certificate with `apksigner` from the Android SDK Build-Tools:

```sh
apksigner verify --print-certs spectra-0.1.35-alpha.apk
```

Official releases use APK Signature Scheme v2 with the following signing certificate:

```text
Subject: CN=Spectra, OU=Spectra, O=Spectra project, C=ES
SHA-256: D3:F5:08:71:B8:8F:30:4F:CF:CC:8C:C0:26:99:69:C6:C6:DB:A1:2D:B2:A2:C6:6C:CF:2F:4E:01:EE:0B:5C:37
```

---

## First Run

1. Start your I2P router. In `i2pd`, the SAM bridge on port `7656` runs by default. In Java I2P, enable the SAM application bridge in the router client settings.
2. Open Spectra and complete initial setup. Choose whether to encrypt your key vault with a passphrase (minimum 10 characters; non-recoverable if lost) and review default privacy options.
3. Wait one to two minutes for initial I2P tunnels to establish. Once online, copy your `spectra://` address from the Network tab or add peers by Spectra address, node key, `.b32.i2p` address, or I2P name.

---

## Features

| Area | Details |
| --- | --- |
| Library and boards | Stores JPEG, PNG, GIF, and WebP images in a local content-addressed SQLite store. Supports boards with titles, descriptions, tags, notes, per-item visibility (`Only me`, `Friends`, `Everyone`, defaulting to private), and configurable timestamp precision (`Hour`, `Day`, `Exact`). |
| Discovery and feeds | Queries peers added manually, learned via peer exchange, or found in optional I2P address books. Caches previews locally across Discover and Following tabs with full-text search. |
| Sorting and local ranking | Supports `Mixed` (peer-interleaved shuffle), `Newest`, `Oldest`, and `For you` (local relevance ranking computed solely from your library tags and peer overlap; no data leaves the device). |
| Sensitive content | Tracks flagged image hashes locally from `nsfw` or custom tags, plus manual overrides. Supports `Blur`, `Hide`, and `Show` modes, and optional signed `/nsfw.txt` sharing for public pins only. |
| Interface | Includes Light, Dark, and System themes, six accent palettes (Slate, Forest, Clay, Sky, Plum, Rose), Material You dynamic colors on Android 12+, download progress notifications, and native share support for images and addresses. |
| Localization | Available in English, Spanish, French, German, and Portuguese. |

---

## Privacy and Security

| Control | Implementation |
| --- | --- |
| Network isolation | Routes all peer traffic exclusively through the configured I2P SAM bridge (default 3 hops per tunnel, pooled sessions). Contains no Google Play Services, no proprietary blobs, no analytics, and no advertising. |
| Metadata removal | Enabled by default on import. Strips EXIF, XMP, and comment segments from JPEG; `eXIf`, `tEXt`, `iTXt`, `zTXt`, and `tIME` chunks from PNG; and EXIF and XMP chunks from WebP. GIF files pass through unchanged. |
| Cryptography and integrity | Uses Ed25519 signing keys for personas and post-quantum `age` encryption for the passphrase-protected key vault (`vault.age`). Verifies SHA-256 digests on every 256 KiB download chunk and on the final file. |
| Packaging hygiene | Disables Android cloud backups (`android:allowBackup="false"`), omits Google Play dependency metadata (`dependenciesInfo { includeInApk = false }`), and bundles full third-party license texts inside Settings. |

### Android Permissions

| Permission | Purpose |
| --- | --- |
| `INTERNET` | Connects to the configured local or LAN I2P SAM bridge (`127.0.0.1:7656` by default). |
| `FOREGROUND_SERVICE` | Keeps the local Spectra node active while serving pins and completing downloads. |
| `FOREGROUND_SERVICE_SPECIAL_USE` | Declares the persistent background node service type required on Android 14 and newer. |
| `POST_NOTIFICATIONS` | Optional. Displays the persistent node status notification and download progress notifications. |

---

## Architecture

A foreground service (`NodeService`) hosts the background Tokio runtime so the node stays reachable over I2P across a clean JNI boundary.

| Path | Role |
| --- | --- |
| `app/` | Kotlin and Jetpack Compose UI, Material 3 theming, Coil image loading, navigation, foreground service, and download notifications (`org.spectra.app`). |
| `native/crates/spectra-android` | JNI bridge (`libspectra_android.so`) exposing JSON-enveloped node operations and lifecycle hooks to the Android layer. |
| `native/crates/spectra-core` | Content-addressed blob store, metadata stripping, thumbnails and ThumbHash, bundled SQLite catalog, signed board manifests, feed cache, local ranking, and encrypted key vault. |
| `native/crates/spectra-net` | I2P SAM bridge client, wire protocol, peer handshake, session pooling, feed refresh, resumable chunked downloads, address book lookups, and signed sensitive-list sharing. |

---

## Building from Source

### Prerequisites

- JDK 17 (Temurin or equivalent)
- Gradle 9.9.4 (this repository does not check in a Gradle wrapper)
- Android SDK packages: `platforms;android-37.2`, `build-tools;37.0.0`, and `ndk;28.2.13676358`
- Rust 1.88 or newer with Android targets:

```sh
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
```

Configure SDK and NDK paths:

```sh
export ANDROID_HOME=/path/to/android-sdk
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/28.2.13676358"
```

### Build and Test

Run the Rust workspace test suite:

```sh
cargo test --manifest-path native/Cargo.toml --workspace
```

Build a debug APK (compiles `libspectra_android.so` for `arm64-v8a`, `armeabi-v7a`, and `x86_64` with 16 KiB ELF page alignment via `-Wl,-z,max-page-size=16384`):

```sh
gradle assembleDebug
```

Build a minified, signed release APK (`app/build/outputs/apk/release/app-release.apk`):

```sh
export SPECTRA_KEYSTORE=/path/to/release.jks
export SPECTRA_STORE_PASSWORD="store-password"
export SPECTRA_KEY_ALIAS="key-alias"
export SPECTRA_KEY_PASSWORD="key-password"

gradle assembleRelease
"$ANDROID_HOME/build-tools/37.0.0/apksigner" verify --print-certs app/build/outputs/apk/release/app-release.apk
```

---

## Credits and License

[Laingineer](https://x.com/laingineer) created the Spectra concept, protocol design, and original desktop implementation at [github.com/Laingineer/spectra](https://github.com/Laingineer/spectra). This repository is an Android port built around the Spectra Rust core.

Spectra for Android is free software licensed under the MIT License. See [LICENSE](LICENSE) for the full text.
