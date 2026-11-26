# Cinepair native

This is the native Android successor to the parked web fork. Kotlin, Jetpack Compose, Media3. Do not change `/root/watchparty` or `/root/projects/watchparty-web`.

- Package namespace `com.axolet.cinepair`, application ID `com.axolet.cinepair` (replaces `com.imluckii.cinepair`; Android installs the new package fresh, old installs do not update in place).
- Cupertino dark inset-grouped design: Inter, black background, graphite rounded inset groups, hairline separators, blue accent, sheet modals, minimal chrome. No gradients/glows, no default Material visual language.
- Built-in Cinemeta and Torrentio use the Stremio manifest protocol; no Library/Addons management in v1.
- Stremio local engine default; bundled libtorrent4j standalone as an explicit option. Avoid silent remote-engine fallback.
- Preserve the proven Expo room protocol including roster, reconnect, kick, rate-limited requests and TCP LAN hosting. Reference its logic, never its UI.
- Keep network/disk work off the main thread and cancel work on lifecycle teardown. Do not suppress cancellation exceptions.
- Follow the ownership boundaries in each delegated task; no commits/pushes unless assigned. Do not spawn delegates.

## Build and release loop (standing rules)

- No boxd builds; credits are nearly exhausted. Builds come from GitHub CI only.
- Loop: commit → CI → install the CI APK → test on the real phone.
- CI APK: `https://cinepair.axolet.com/apk/cinepair.apk` (stremio.imlucky.me serves the same directory under the legacy host).
- Prefer the real phone through the adb rig (`127.0.0.1:5037`); installs and screenshots are approved.
- If an emulator is unavoidable, spin up ONE minimal boxd machine for the verification window only, delete it within two hours, never build on it, and delete it straight after.
- No builds on the datalix VPS.
- `version.properties` (repo root) is the only version source. The old 3001-3005 code line is retired: versionCode counts up from 10, by exactly 1 per published release (10, 11, 12, ...), and the crashfix that starts it is 0.1.1 / 10. The first real public release is version 1. Never derive the code from the version name, timestamps or run numbers.
- Domain: the app lives on `cinepair.axolet.com` (App Links intent-filter host, `autoVerify`, share links `https://cinepair.axolet.com/j/<CODE>`, updater `latest.json`, README, CI publish URLs). `cinepair.imlucky.me` keeps serving so old links do not break.
