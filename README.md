# Tandem

Watch videos and shows together with a friend, in perfect sync, from two different screens.

Tandem is an Android app built on the Stremio engine. One person hosts a room; the other joins
with a six-character code, a QR code, or a link - and both see the same thing at the same moment,
with playback kept in step automatically.

## Features

- Watch together over the internet or on the same Wi-Fi, no server to set up
- The host keeps control: playback, requests, and the participant list
- Full Stremio engine built in: add-ons, catalogs, subtitles, and torrent streaming
- A library you choose the home of: this phone only, or your Stremio account
- Add-ons you can browse, reorder, configure and remove without leaving the app
- Join links that open the app directly: `https://tandem.axolet.com/j/<CODE>`

## Install

Download the latest signed APK from **https://tandem.axolet.com** and open it on an Android 8.0+
device. ARM64 and ARMv7 builds are published; most phones want the ARM64 one.

The app updates itself: when a new build is published, Tandem offers it in Settings and installs
it after verifying the checksum and signature.

## Building from source

    git clone https://github.com/axoletlabs/tandem.git
    cd tandem
    ./gradlew assembleRelease

You need JDK 17 and an Android SDK with platform 36. Release builds are signed with a keystore
that is not committed to this repository - see `signing/README.md` for how signing works.

## Links

- Releases: https://github.com/axoletlabs/tandem/releases/tag/android-latest
- Download: https://tandem.axolet.com
