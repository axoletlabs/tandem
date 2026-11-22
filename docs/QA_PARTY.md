# Party playback QA (two emulators)

`NativePartyPlaybackTest` is a real two-device playback test: one emulator hosts a LAN room
with a real public-domain film playing through the bundled torrent engine, and a second
emulator joins it and proves its own Media3 clock follows the host. It uses the shipped room
protocol, the real Torrentio/Cinemeta addons and real decoding; there is no fake transport or
debug hook.

The test is split into two actor methods because each phone has to be started by adb:

| Actor | Emulator | Method | Extra args |
| --- | --- | --- | --- |
| host | `emulator-5554` | `...NativePartyPlaybackTest#host` | `-e partyActor host` |
| guest | `emulator-5556` | `...NativePartyPlaybackTest#guest` | `-e partyActor guest -e roomCode <CODE> -e hostAddress 10.0.2.2` |

Both methods call `Assume.assumeTrue` on `partyActor`, so a generic
`./gradlew connectedDebugAndroidTest` **skips** them instead of waiting for a second device.
Never run both methods on one emulator.

## What the pair asserts

- Host: real `Night of the Living Dead` (tt0063350) source from Torrentio, **720p preferred and
  10-bit/HEVC/x265 excluded**, played through `EngineMode.STANDALONE` (Stremio is not required
  and is not installed on the guest).
- Host: a local TCP room on port 8987 reaches `LIVE`, logs its six-character code, and sees the
  guest's real roster row.
- Guest: joins through `watchparty://<hostAddress>:8987/<CODE>`, opens the host's video proxy,
  renders video, observes the host pause, then lands on the host's 90 s seek/resume with its
  **own Media3 clock** within 2.5 s of the host.
- Guest asks the host to pause; the host accepts (`req-result ok`), pauses and the guest follows
  within 3 s.
- Host leaves; the guest receives the end frame `ENDED`, pauses and keeps the ended sheet.

## Prerequisites

- Two booted, unlocked emulators: `emulator-5554` (host) and `emulator-5556` (guest), same
  debug APK installed.
- Internet on the host for Cinemeta metadata, Torrentio sources and the torrent swarm.
- No Stremio installation needed on either device; the host test selects `STANDALONE` explicitly.

## Install and forward

```sh
APP=com.imluckii.watchparty.nativeapp
APK=app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5554 install -r "$APK"
adb -s emulator-5556 install -r "$APK"

# VM loopback -> host emulator: the room socket (8987) and the host video proxy (11473).
adb -s emulator-5554 forward tcp:8987 tcp:8987
adb -s emulator-5554 forward tcp:11473 tcp:11473
adb -s emulator-5554 forward --list
```

The guest reaches both ports at `10.0.2.2`, its alias for the build machine's loopback. The
guest's production LAN-URL alias rewrite replaces the host stream URL's host with the address it
joined (`10.0.2.2`) and keeps port 11473, so the forwarded proxy is used.

## Run the host first

```sh
adb -s emulator-5554 shell am instrument -w -r \
  -e class 'com.imluckii.watchparty.NativePartyPlaybackTest#host' \
  -e partyActor host \
  "$APP.test/androidx.test.runner.AndroidJUnitRunner"
```

The host command blocks until the pair finishes: start it in the background (or from a second
shell) and poll the log. The host takes a while to fetch metadata and start the real torrent
(allow up to 3 minutes), then it opens the room and waits up to 120 s for the guest. Watch for its
code:

```sh
adb -s emulator-5554 logcat -d -s WatchPartyPartyTest | grep 'PARTY_CODE='
# PARTY_CODE=K7M2QP
# PARTY_ROOM hostAddress=10.0.2.15 port=8987 local=true
```

`hostAddress` in that line is the host emulator's own LAN address; the guest must still use
`10.0.2.2` with the forwards above.

## Run the guest as soon as the code appears

```sh
adb -s emulator-5556 shell am instrument -w -r \
  -e class 'com.imluckii.watchparty.NativePartyPlaybackTest#guest' \
  -e partyActor guest \
  -e roomCode K7M2QP \
  -e hostAddress 10.0.2.2 \
  -e roomPort 8987 \
  "$APP.test/androidx.test.runner.AndroidJUnitRunner"
```

`roomCode` is required. `hostAddress` defaults to `10.0.2.2`; `roomPort` defaults to `8987`.
`-e joinUrl watchparty://10.0.2.2:8987/K7M2QP` overrides the whole URI if ever needed.

## Expected log phases (tag `WatchPartyPartyTest`)

Host:

```
PARTY_SOURCE hash=... fileIdx=... name=... title=...
PARTY_PLAYING positionMs=... durationMs=...
PARTY_CODE=K7M2QP
PARTY_GUEST_JOINED id=... name=Party guest
PARTY_HOST_PAUSED positionMs=...
PARTY_HOST_RESUMED positionMs=~90xxx
PARTY_REQUEST id=... kind=pause
PARTY_RESOLVED id=... hostPositionMs=...
PARTY_HOST_LEFT totalMs=...
```

Guest:

```
PARTY_GUEST_JOIN code=K7M2QP url=watchparty://10.0.2.2:8987/K7M2QP
PARTY_GUEST_LIVE ...
PARTY_GUEST_PREPARED ...
PARTY_GUEST_PAUSED hostPositionMs=...
PARTY_GUEST_PAUSE_CLOCK ... driftMs=... everPlayed=true checked=true
PARTY_GUEST_RESUMED hostPositionMs=~90000
PARTY_GUEST_SYNCED hostPositionMs=... guestPositionMs=... driftMs=...   (<= 2500)
PARTY_GUEST_REQUESTED kind=pause
PARTY_GUEST_RESULT ok=true kind=pause
PARTY_GUEST_PAUSE_ACK ... driftMs=...                                  (<= 3000)
PARTY_GUEST_ENDED ...
PARTY_GUEST_DONE totalMs=...
```

`PARTY_GUEST_PAUSE_CLOCK checked=false` with `everPlayed=false` is tolerated: the guest was
still opening the stream during the 4 s pause. The strict pause check is
`PARTY_GUEST_PAUSE_ACK`, taken after the host accepts the guest's own pause request, when the
guest is certainly playing.

Collect both sides for the QA report:

```sh
adb -s emulator-5554 logcat -d -s WatchPartyPartyTest > host-party.log
adb -s emulator-5556 logcat -d -s WatchPartyPartyTest > guest-party.log
```

## Timings and tolerances

- Host: 6 s settle after the guest appears, 4 s pause, seek to `90_000` ms, resume.
- Guest clock error allowed: **2500 ms** while playing, **3000 ms** while paused.
- All waits are bounded (15–180 s per phase); there are no endless loops. After the torrent is
  ready the pair runs for roughly 3 minutes; give the host actor up to 6 minutes for source
  discovery and metadata.
- Host request wait: 120 s (it must cover the guest's 90 s catch-up after the seek). Guest
  request-result wait: 60 s.

## Screenshots

Written by `UiAutomation` to the app's external files directory, under `screenshots/`:

| File | Actor | Contents |
| --- | --- | --- |
| `party-host-roster.png` | host | room sheet with the guest row and the pending pause request tray |
| `party-host-paused.png` | host | room after resolving, host player paused |
| `party-guest-player.png` | guest | guest video near the host's 90 s resume |
| `party-guest-paused.png` | guest | guest paused by the accepted request |
| `party-guest-ended.png` | guest | host ended, guest paused with the ended sheet |

```sh
D=/sdcard/Android/data/com.imluckii.watchparty.nativeapp/files/screenshots
adb -s emulator-5554 pull "$D/party-host-roster.png" docs/screenshots/
adb -s emulator-5554 pull "$D/party-host-paused.png" docs/screenshots/
adb -s emulator-5556 pull "$D/party-guest-player.png" docs/screenshots/
adb -s emulator-5556 pull "$D/party-guest-paused.png" docs/screenshots/
adb -s emulator-5556 pull "$D/party-guest-ended.png" docs/screenshots/
```

## Generic suite behaviour

`./gradlew connectedDebugAndroidTest` runs every other test and reports both actor methods as
skipped (`partyActor` matches neither `host` nor `guest`). Do not pass `partyActor` to a generic
run.

## Troubleshooting

- **Guest fails with `Guest playback failed: ...`** — the 11473 forward is missing, or the
  installed APK predates the LAN URL alias rewrite (the guest would be dialling the host's
  `10.0.2.15` address).
- **Host never logs `PARTY_CODE`** — the room could not bind 8987 (another run is still alive),
  or the Torrentio source never became playable. Check `WatchPartySmoke`/engine lines and the
  host test failure message.
- **Guest logs `PARTY_GUEST_PAUSE_CLOCK ... checked=false`** — the guest was still opening the
  stream during the 4 s pause. It still has to pass the resume and accepted-pause checks; rerun
  the guest immediately after the code for the full signal.
- **Drift above tolerance** — the guest's seek at 90 s is still buffering or the torrent is
  slow. Compare `hostPositionMs`/`guestPositionMs` in the paired logs before treating it as a
  sync bug.
- **Cleanup** — `adb -s emulator-5554 forward --remove tcp:8987` and
  `--remove tcp:11473` when finished.
