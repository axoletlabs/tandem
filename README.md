# Cinepair Native

Native Android watch-together app: Kotlin, Jetpack Compose, Media3, and a Cupertino-dark inset-grouped interface. This repository is separate from the parked `watchparty-web` fork and the earlier Expo app.

Application ID: `com.axolet.cinepair`. The earlier `com.imluckii.cinepair` package is retired: the identity change installs as a new app, so install this build once from the site and remove the old icon. Android 8.0 or later. The release ships ARM64 and ARMv7 splits; each carries the native torrent engine it needs.

## Install

The signed rolling build is published at:

- https://cinepair.axolet.com/apk/cinepair.apk (the previous host, https://stremio.imlucky.me/apk/cinepair.apk, keeps serving)
- Private GitHub release: https://github.com/imluckii/cinepair/releases/tag/android-latest

## Watching

Browse the real Cinemeta movie/series catalogs, search, open details and choose a source. “Trending now” combines the leading titles from Cinemeta's current popular movie and series feeds. Separate popular, top-rated and new rails remain available, and every catalog an installed addon advertises gets its own Discover rail.

Series list their episodes directly on the detail page: a still, the episode title and a watched tick per row. Tapping an episode opens the source picker; long-pressing opens the state-aware Mark watched / Mark unwatched menu.

Catalog, metadata, source and subtitle requests follow the installed addons' fetched manifests. Catalog and metadata responses are cached on the device; the app never replaces failed requests with invented titles.

## Stremio account and addons

Sign in with the Stremio account you already use and the library is the one on your account: Continue watching, Your library, watched ticks and resume positions are read with `datastoreGet` and written back with `datastorePut`. Signed out, all of that stays on this phone. Marks made while signed out are pushed to the account at sign-in.

Addons follow the Stremio protocol end to end. Cinemeta and Torrentio ship installed; others arrive from an install link (`https://addon.example/manifest.json`, `stremio://addon.example`, or a bare host) or from the community list at `api.strem.io/addonscollection.json`. Each one can be enabled, disabled, reordered, configured through the page it publishes at `<transport>/configure`, or removed. The set is synced to the account with `addonCollectionSet`, and sources and subtitles are collected from every enabled addon that advertises them, in list order.

Stremio's playback settings live only in the Stremio clients' local profile storage and are not part of the account API, so those are not synced.

Artwork uses a shared Coil/OkHttp loader with memory and disk caching, a short fade for new images, and a visible fallback if the image host cannot be reached. Temporary connection/CDN failures get one extra attempt. [Poster investigation and cache checks](docs/POSTER_FIX.md) document the Android 16 report and verification across every Discover rail.

Media3 provides native video playback, audio focus, seeking and available audio/subtitle tracks. Closing the player stops playback; there is no mini-player. Android picture-in-picture is available only while a film is actually playing on the player screen — swiping home from anywhere else leaves the app normally. Playback uses a media session and notification.

### Streaming engines

**Stremio is the default.** Install Stremio Android and open it once so its local engine starts at `http://127.0.0.1:11470`. Cinepair probes it and uses its range-capable HTTP torrent streams. Settings includes an Open Stremio action and lets you configure the engine address.

**Built-in engine** is the standalone option in Settings. It bundles libtorrent4j rather than requiring Stremio to be installed. A native libtorrent session fetches metadata and torrent pieces, selects the requested video file, prioritizes the read window and serves verified bytes over HTTP ranges. Seeking raises the priority of the new window. Swarm availability, connection speed and the phone's codec support still determine whether a given source works. See [engine design](docs/ENGINE.md).

There is no automatic remote streaming server fallback. The engine and room relay are independent settings.

### Watch rooms

Choose Together → Create room, or open the room sheet during playback. The host shares a QR or room link. Guests need only Cinepair. Rooms host over the relay by default, so a six-character code works from any network.

- **Over the internet**: the WebSocket relay at `wss://stremio.imlucky.me/sync` coordinates the room. Guests use the six-character code or `https://cinepair.axolet.com/j/<CODE>`. Each guest fetches the same torrent using its own engine. A guest without Stremio uses the bundled engine. The relay carries room messages, not video.
- **On this Wi-Fi** (opt-in in Settings): the host phone runs the room coordinator on TCP 8987. Guests scan `cinepair://<host-ip>:8987/<CODE>`, and the room is labeled “Same Wi-Fi only”. A range-aware video proxy on 11473 shares only the selected video, including when Stremio's engine listens only on loopback. Phones must be on a network that allows peer connections.

The host's state is broadcast every two seconds and immediately after playback controls. Guests follow play/pause and seek when the clock differs by more than two seconds. Source changes propagate to guests. The room includes a roster, kick controls and a request tray for play, pause and film changes. Closing the host ends the room. See [sync protocol](docs/SYNC.md); the relay source is preserved in `backend/server.mjs`.

## Full-app updates

This Kotlin app updates by installing a complete signed APK. It checks `https://cinepair.axolet.com/apk/latest.json` on startup and when Settings is refreshed, falling back to the previous host. A newer `versionCode` displays a dismissible update card with the changelog. The Update button downloads with progress, verifies SHA-256, checks the APK's package/version/signing certificate, and opens Android's installer.

The first installation attempt may open Android's “Allow from this source” permission for Cinepair. After granting it, return to the app to continue. Android still asks before installing. Downloads with a wrong hash or signing key are discarded or rejected.

The manifest has this format:

```json
{
  "versionCode": 14,
  "versionName": "0.1.5",
  "url": "https://cinepair.axolet.com/apk/cinepair-14.apk",
  "sha256": "64 lowercase hexadecimal characters",
  "changelog": "Release notes",
  "urlArmv7": "https://cinepair.axolet.com/apk/cinepair-14-armv7.apk",
  "sha256Armv7": "64 lowercase hexadecimal characters"
}
```

The arm64 split is the primary `url`; `urlArmv7` is used on 32-bit ARM phones when present.

The CI publisher uploads the immutable versioned APK before atomically replacing `latest.json`. This prevents a manifest from naming a file that is still uploading. CI also updates `cinepair.apk` and the private rolling GitHub release. The server needs no third-party updater service.

## Build and validation

Builds come from GitHub Actions only: `.github/workflows/android.yml` runs `lintRelease`, `testReleaseUnitTest` and `assembleRelease`, then publishes the versioned splits and `latest.json`. Nothing is built on the datalix VPS, and boxd machines are not used for builds. Builds use JDK 17 and SDK 36.

To reproduce a CI run on a machine that is allowed to build:

```sh
./gradlew lintRelease testReleaseUnitTest assembleRelease
./gradlew connectedDebugAndroidTest
```

The instrumentation suite includes real catalog/source requests, LAN and live-relay room transports, and public-domain torrent playback/seek through the bundled engine. Those tests need an Android emulator and network connectivity. JVM tests cover addon parsing/caching, file selection, range serving, protocol authority, room lifecycle, QR parsing, requests and update validation.

The two-device playback check is opt-in; [QA_PARTY.md](docs/QA_PARTY.md) documents its paired adb runner. Recorded results and screenshots are in [QA.md](docs/QA.md).

Every push runs `.github/workflows/android.yml`: lint, unit tests and signed release assembly. Artifacts contain the APK, manifest and reports. Main-branch builds also publish the rolling release and delivery endpoint. The version code comes only from `version.properties` and increases by exactly one per published release.

[`signing/[REMOVED].keystore`](signing/README.md) signs **every** build — local debug, local release and CI — so a downloaded APK can always replace the installed app. CI verifies the APK certificate against the committed fingerprint and fails if it differs. The password is not a secret; the key itself must be preserved, because losing it forces every user to reinstall. Publication still uses a dedicated SSH key restricted to `scripts/publish-native-update.py`.

Local builds can override the key with `CINEPAIR_KEYSTORE_PATH`, `CINEPAIR_KEYSTORE_PASSWORD`, `CINEPAIR_KEY_ALIAS` and `CINEPAIR_KEY_PASSWORD`. Do not point CI at a different key: updates would stop installing.

## v1 boundaries

Library and Addons management are outside v1. The two built-in addons use the same manifest/resource abstraction so more can be added later. There are no accounts. On-device rooms require reachable Wi-Fi; relay rooms still need viable torrent peers on each phone. The app uses the phone's native decoders; source formats unsupported by the device require another source.
