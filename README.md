![Spectra logo](assets/logo.svg)

# Spectra for Android

[![Latest release](https://img.shields.io/github/v/release/awa-omg/spectra-android?include_prereleases&label=release)](https://github.com/awa-omg/spectra-android/releases)
[![CI](https://github.com/awa-omg/spectra-android/actions/workflows/ci.yml/badge.svg)](https://github.com/awa-omg/spectra-android/actions/workflows/ci.yml)
[![License: MIT](https://img.shields.io/github/license/awa-omg/spectra-android)](LICENSE)

Spectra for Android is a local-first, peer-to-peer image curation client that shares pins and boards over the I2P anonymous network without central servers, user accounts, or third-party recommendation algorithms. Your library, catalog, and cryptographic keys remain on your device, and peers retrieve shared images directly from your node through I2P tunnels.

This repository is the Android port of [Spectra](https://github.com/Laingineer/spectra), created and originally implemented by [Laingineer](https://x.com/laingineer). It pairs a native Kotlin and Jetpack Compose interface with the upstream Rust core (`spectra-core` and `spectra-net`).

**Status:** `0.1.35-alpha` (early alpha). Local libraries, board organization, I2P discovery, chunk-verified pin saving, sensitive-content filtering, and passphrase-protected key storage work today. Several features from desktop Spectra are not yet available in the Android interface, including Pinterest board imports, direct peer messaging, I2P name registration helpers, and board merging.

## Requirements

- Android 9.0 (API level 28) or later on `arm64-v8a`, `armeabi-v7a`, or `x86_64`.
- An I2P router with the SAM application bridge enabled (default `127.0.0.1:7656`). Compatible Android routers on F-Droid include [i2pd](https://f-droid.org/packages/org.purplei2p.i2pd/) and [I2P](https://f-droid.org/packages/net.i2p.android.router/). You can also point Spectra at an I2P router running on a trusted computer on your local network.

Without an active I2P router, your local library and boards remain accessible offline, while peer discovery and remote pin downloads stay unavailable.

## Installation and Verification

Download the signed APK (`spectra-<version>.apk`) and checksum file (`spectra-<version>.apk.sha256`) from [GitHub Releases](https://github.com/awa-omg/spectra-android/releases).

Verify the file digest before installing:

```sh
sha256sum -c spectra-0.1.35-alpha.apk.sha256
```

Verify the APK signing certificate using `apksigner` from the Android SDK Build-Tools:

```sh
apksigner verify --print-certs spectra-0.1.35-alpha.apk
```

Official releases use APK Signature Scheme v2 with the following signing certificate:

```text
Subject: CN=Spectra, OU=Spectra, O=Spectra project, C=ES
SHA-256: D3:F5:08:71:B8:8F:30:4F:CF:CC:8C:C0:26:99:69:C6:C6:DB:A1:2D:B2:A2:C6:6C:CF:2F:4E:01:EE:0B:5C:37
```

## First Run

1. Install and start your I2P router. In `i2pd`, the SAM bridge on port `7656` runs by default. In Java I2P, enable the SAM application bridge in the router client settings.
2. Open Spectra and complete the initial setup screen. You can encrypt your local key vault with a passphrase of at least 10 characters or defer key protection until later. Passphrases have no recovery mechanism; forgetting a passphrase makes the encrypted keys unrecoverable.
3. Wait for the I2P router to build initial tunnels, which typically takes one to two minutes on a cold start. Once online, your `spectra://` address appears on the Network tab, where you can copy it for others or add peers by Spectra address, node key, `.b32.i2p` address, or I2P name.

## Capabilities

Spectra stores JPEG, PNG, GIF, and WebP images in a local content-addressed store backed by SQLite, organized into boards with titles, descriptions, tags, and notes. Every image and board defaults to private (`Only me`) and can be opened individually to `Friends` or `Everyone`. Board timestamps can be rounded to the hour or day, or stored with exact precision.

For discovery, Spectra queries known peers (added manually, learned through peer exchange, or found through optional I2P address books) and caches public pin previews locally so the feed opens immediately even when tunnels are still warming up. The Home screen provides Discover and Following tabs, full-text search, and four sort orders:

- Mixed: interleaves peers so a single large board does not dominate the feed, cycling previously seen opening pins to the back on reload.
- Newest and Oldest: orders pins by when your node first observed them.
- For you: ranks pins locally from the tags in your library, weighting tags you use frequently that appear rarely in the feed, followed by suggestions from co-occurring tags and matching peers. No ranking data leaves the device.

Sensitive-content filtering tracks flagged image hashes locally. Images carrying the `nsfw` tag (or any custom tags configured in Settings) join the list automatically, and you can mark or unmark any image by hand. Listed pins can be blurred until tapped, hidden, or displayed normally. Your node can optionally publish a signed `/nsfw.txt` list covering public pins only; private and friends-only images never appear in it.

The Android client includes Light, Dark, and System themes, six built-in accent palettes (Slate, Forest, Clay, Sky, Plum, and Rose), Material You dynamic colors on Android 12 and newer, download progress notifications, and native share support for images and node addresses. The interface ships in English, Spanish, French, German, and Portuguese.

## Privacy and Security

All peer traffic travels exclusively through the configured I2P SAM bridge, with tunnel length defaulting to 3 hops (configurable up to 3 hops) and pooled SAM sessions reused across requests. Spectra contains no Google Play Services, no proprietary blobs, no analytics, and no advertising.

Metadata stripping runs by default on import. The importer removes EXIF, XMP, and comment segments from JPEG files, removes `eXIf`, `tEXt`, `iTXt`, `zTXt`, and `tIME` chunks from PNG files, and removes EXIF and XMP chunks from WebP files. GIF files pass through unmodified.

Personas use Ed25519 signing keys, and passphrase protection seals the local key vault (`vault.age`) with post-quantum `age` encryption. Every remote pin download verifies SHA-256 hashes for each 256 KiB chunk as well as the completed file before saving to your library.

At the packaging level, Spectra disables Android cloud backups (`android:allowBackup="false"`), strips the Google Play dependency metadata block (`dependenciesInfo { includeInApk = false }`), and embeds full third-party license texts for both JVM and Rust libraries inside Settings.

### Android Permissions

| Permission | Purpose |
| --- | --- |
| `INTERNET` | Connects to the configured local or LAN I2P SAM bridge (`127.0.0.1:7656` by default). |
| `FOREGROUND_SERVICE` | Keeps the local Spectra node running while serving pins and finishing downloads. |
| `FOREGROUND_SERVICE_SPECIAL_USE` | Declares the persistent background node service type required on Android 14 and newer. |
| `POST_NOTIFICATIONS` | Optional. Shows the persistent node status notification and download progress notifications. |

## Architecture

Spectra for Android separates presentation from storage and networking across a JNI boundary. A foreground service (`NodeService`) hosts the background Tokio runtime and keeps the node reachable on I2P while the app runs in the background.

| Path | Role |
| --- | --- |
| `app/` | Kotlin and Jetpack Compose UI, Material 3 theming, Coil image loading, navigation, foreground service, and download notifications (`org.spectra.app`). |
| `native/crates/spectra-android` | JNI bridge (`libspectra_android.so`) exposing JSON-enveloped node operations and lifecycle hooks to the Android layer. |
| `native/crates/spectra-core` | Content-addressed blob store, metadata stripping, thumbnail and ThumbHash generation, bundled SQLite catalog, signed board manifests, feed cache, local ranking, and encrypted key vault. |
| `native/crates/spectra-net` | I2P SAM bridge client, wire protocol, peer handshake, session pooling, feed refresh, resumable chunked downloads, address book lookups, and signed sensitive-list sharing. |

## Building from Source

Building requires JDK 17, Gradle 9.9.4 (this repository does not include a Gradle wrapper), the Android SDK packages `platforms;android-37.2`, `build-tools;37.0.0`, and `ndk;28.2.13676358`, and Rust 1.88 or newer with the Android targets installed:

```sh
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
```

Point `ANDROID_HOME` (or `ANDROID_SDK_ROOT`) and `ANDROID_NDK_HOME` at your local SDK and NDK paths:

```sh
export ANDROID_HOME=/path/to/android-sdk
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/28.2.13676358"
```

Run the Rust workspace tests:

```sh
cargo test --manifest-path native/Cargo.toml --workspace
```

Build a debug APK (Gradle invokes `cargoBuildDebug` automatically for `arm64-v8a`, `armeabi-v7a`, and `x86_64` with 16 KiB ELF page alignment via `-Wl,-z,max-page-size=16384`):

```sh
gradle assembleDebug
```

Debug APKs are written to `app/build/outputs/apk/debug/`.

To build a minified, signed release APK, export your signing keystore variables and run `assembleRelease`:

```sh
export SPECTRA_KEYSTORE=/path/to/release.jks
export SPECTRA_STORE_PASSWORD="store-password"
export SPECTRA_KEY_ALIAS="key-alias"
export SPECTRA_KEY_PASSWORD="key-password"

gradle assembleRelease
```

Verify the resulting APK at `app/build/outputs/apk/release/app-release.apk`:

```sh
"$ANDROID_HOME/build-tools/37.0.0/apksigner" verify --print-certs app/build/outputs/apk/release/app-release.apk
```

## Credits and License

[Laingineer](https://x.com/laingineer) created the Spectra concept, protocol design, and original desktop implementation at [github.com/Laingineer/spectra](https://github.com/Laingineer/spectra). This repository is an Android port built around the Spectra Rust core.

Spectra for Android is free software licensed under the MIT License. See [LICENSE](LICENSE) for the full text.
