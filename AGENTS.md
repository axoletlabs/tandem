# Tandem native

Kotlin, Jetpack Compose, Media3, package `com.axolet.tandem`. The version lives only in `version.properties`; versionCode goes up by exactly one per release.

## Product rules

- Stremio is the identity and the library: sign in with the Stremio account and sync its library, watched state and resume data. Never a Tandem account or a parallel library. Addons go through the Stremio manifest protocol.
- Engines: bundled libtorrent4j first, Stremio on this phone second. Never a silent fallback to a remote engine.
- Rooms keep roster, reconnect, kick, rate-limited requests and TCP LAN hosting. Guests never see the room code, share or QR actions, or the Sources button.
- The relay is `wss://tandem.axolet.com/relay`. Never hardcode a personal or stremio-named host.
- Tandem never passes itself off as another client: every request carries Tandem's own User-Agent and Referer, the Stremio password goes to api.strem.io and nowhere else (only the auth key is stored, encrypted), and the not-affiliated line stays at the bottom of Settings and in the README.
- Share links are HTTPS App Links on `https://tandem.axolet.com/j/<CODE>`, never app-scheme URIs.
- Design: Cupertino dark inset groups, Inter, blue accent, sheets, minimal chrome; no gradients, glows or default Material visuals. No mini-player, picture-in-picture instead; the player stays immersive while its sheets are open. Every press reacts with scale and haptic; status text is sentence case; dialog buttons fit their situation.
- Network and disk work stays off the main thread, is cancelled on lifecycle teardown, and cancellation exceptions are never suppressed.

## Build and release rules

- Builds come from GitHub CI only: never on datalix, never on a sandbox, never on an emulator or boxd rig.
- Test on the real phone through the adb rig (`127.0.0.1:5037`); an emulator is a throwaway, deleted within two hours.
- One keystore signs every build type and stays out of the repository; the debug applicationId carries no `.debug` suffix.
- No commits or pushes unless assigned. No delegates. `/root/projects/watchparty-web` is deleted only on Lucky's order.
