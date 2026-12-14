# Tandem

Watch videos and shows together with a friend, in perfect sync, from two different screens.

Tandem is an Android app built on the Stremio addon protocol and your Stremio account. One person
hosts a room; the other joins with a six-character code, a QR code, or a link - and both see the
same thing at the same moment, with playback kept in step automatically.

## Features

- Watch together over the internet or on the same Wi-Fi, no server to set up
- The host keeps control: playback, requests, and the participant list
- Stremio add-ons built in: catalogs, subtitles, and torrent streaming
- A library you choose the home of: this phone only, or your Stremio account
- Add-ons you can browse, reorder, configure and remove without leaving the app
- Join links that open the app directly: `https://tandem.axolet.com/j/<CODE>`

## Install

Download the latest signed APK from **https://tandem.axolet.com** and open it on an Android 8.0+
device. ARM64 and ARMv7 builds are published; most phones want the ARM64 one.

The app updates itself: when a new build is published, Tandem offers it in Settings and installs
it after verifying the checksum and signature.

A release that changes the app's package name or signing key cannot be installed in place: Android
treats it as a different app. Tandem checks the identity in the update manifest before downloading
anything and, in that case, says so and opens the download page instead. The Stremio account
brings the library, watched state and resume points back after the manual install.

## Telemetry

Tandem sends anonymous usage counts to `https://tandem.axolet.com/telemetry/events`. There is no
toggle: the app is free and this is how its use is measured.

Every batch carries a random install UUID (generated on first launch, reset when the app is
reinstalled), the app version, the platform (`tv` on an Android TV device, otherwise Android),
and the device class: manufacturer, model, OS release, SDK level, ABI, screen size, density,
language, and whether the device is an emulator.

The events are app opens, plays, watch seconds, and watch-together room phases. A play event says
only whether the title is a movie or a series, never which title. Nothing sent identifies a person:
no name, no Stremio account, no hardware identifier, and no viewing history.

## Building from source

    git clone https://github.com/axoletlabs/tandem.git
    cd tandem
    ./gradlew assembleDebug

You need JDK 17 and an Android SDK with platform 36. A plain clone builds, lints and tests
without any further setup (`./gradlew lintRelease testReleaseUnitTest`). Release builds are
signed with a keystore that is not in this repository: without it `assembleRelease` produces
unsigned APKs - see `signing/README.md` for how signing works.

The watch-together relay is in `backend/` (Node 18 or newer, no dependencies beyond `ws`):

    cd backend
    npm ci
    npm start      # listens on 127.0.0.1:8830 behind your own TLS proxy
    npm test       # starts its own copy and checks the protocol and the limits

## Links

- Source: https://github.com/axoletlabs/tandem
- Download: https://tandem.axolet.com
- Update feed: https://tandem.axolet.com/apk/latest.json

## Licence

Tandem is MIT licensed and open source, see [LICENSE](LICENSE). The libraries it is built on
keep their own licences; `assets/licenses` carries the Inter font text.

## Not affiliated with Stremio

Tandem is an independent project and is not affiliated with, endorsed or sponsored by Stremio.
"Stremio" is a trademark of its respective owner and is used here only to refer to Stremio's
services.
