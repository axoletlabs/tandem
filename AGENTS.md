# WatchParty native

This is the native Android successor to the parked web fork. Kotlin, Jetpack Compose, Media3. Do not change `/root/watchparty` or `/root/projects/watchparty-web`.

- Never run Gradle, Android builds, or an emulator on datalix. Build/test on the parent's boxd sandbox `wp-native-build` only. The parent owns provisioning, CI, publication, and cleanup.
- Package namespace `com.imluckii.watchparty`, application ID `com.imluckii.watchparty.nativeapp` (coexists with previous apps).
- Cupertino dark inset-grouped design: Inter, black background, graphite rounded inset groups, hairline separators, blue accent, sheet modals, minimal chrome. No gradients/glows, no default Material visual language.
- Built-in Cinemeta and Torrentio use the Stremio manifest protocol; no Library/Addons management in v1.
- Stremio local engine default; bundled libtorrent4j standalone as an explicit option. Avoid silent remote-engine fallback.
- Preserve the proven Expo room protocol including roster, reconnect, kick, rate-limited requests and TCP LAN hosting. Reference its logic, never its UI.
- Keep network/disk work off the main thread and cancel work on lifecycle teardown. Do not suppress cancellation exceptions.
- Follow the ownership boundaries in each delegated task; no commits/pushes unless assigned. Do not spawn delegates.
