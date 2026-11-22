# Native Android validation — 2026-11-22

Poster follow-up (2026-11-23 local time): [investigation, cache proof and final captures](POSTER_FIX.md). The follow-up has 102 passing JVM tests, debug/release lint, direct Metahub decoding with network→memory→disk checks, and decoded-image assertions in all seven Discover rails. The GLM 5.3 Flash max vision pass and tab bar refinement are included.

All Android builds and runtime checks ran on the disposable `wp-native-build` boxd machine, with two Android 15 emulators. No Gradle or emulator ran on datalix. The host also had Stremio Android 2.3.2 with local engine 4.21.0; the guest had only WatchParty.

## Automated checks

- Kotlin application and instrumentation APKs compile; Android lint passes.
- 97 JVM tests pass, with no failures or skips. They cover addon capabilities/parsing/caching, real file-index selection, HTTP ranges, loopback video proxying, room authority/requests/lifecycle, join links and update validation.
- Live catalog/search/detail/source/series/QR journey passes.
- Real touch and typing test passes: type “Dune”, open its details and navigate to Settings. This caught and fixed the missing text-editor invocation.
- LAN transport and the deployed WebSocket relay pass the Android transport tests.
- Standalone libtorrent metadata, missing-index selection, HEAD, first range and midpoint range pass against a public-domain film (21.319 seconds for the low-level test).
- Standalone and phone-local Stremio playback both render a video frame and play after a midpoint seek. The typing and Stremio run completed in 63.616 seconds.
- A bad update checksum discards the APK. The real self-updater downloaded release 1101, passed package/version/certificate checks, opened Android's source-permission and install screens, and upgraded a production-signed baseline to version 1101.

## Two-device playback

The paired actor run uses the real Torrentio source for *Night of the Living Dead*, the host's bundled torrent engine, its range proxy and its TCP room server. The guest joins through the forwarded LAN address and renders with its own Media3 player. See [QA_PARTY.md](QA_PARTY.md) to reproduce it.

Both actors passed. Host runtime: 124.444 seconds; guest runtime: 96.340 seconds. Recorded clock checks:

| Check | Host target | Guest clock | Difference |
| --- | ---: | ---: | ---: |
| First host pause | 15.582 s | 15.582 s | 0 ms |
| After seek to 90 s and resume | 131.292 s | 129.713 s | 1579 ms |
| Guest asks to pause; host accepts | 138.922 s | 139.545 s | 623 ms |

The guest received `ENDED` and paused after the host left. The run exposed two buffering cases now fixed: moving-clock corrections wait for Media3 to become ready, while a fixed paused position can be applied once during buffering.

The torrent swarm and software-decoded emulators introduce variable buffering. These results verify playback and synchronization behavior; they do not establish speed parity with Stremio on a physical phone. No physical device was connected for that comparison.

## Captures

Screenshots are real emulator captures, not mockups. The main gallery uses fresh adb captures after confirming each screen's accessibility tree. Party evidence comes from the paired instrumentation run.

- [Discover](screenshots/home.png)
- [Search](screenshots/search.png)
- [Details](screenshots/detail.png)
- [Sources](screenshots/sources.png)
- [Settings](screenshots/settings.png)
- [Room and requests](screenshots/party-host-roster.png)
- [Guest playback](screenshots/party-guest-player.png)
- [Host ended the room](screenshots/party-guest-ended.png)
