# Sync (rooms)

Native port of the proven WatchParty room protocol. All code lives in
`app/src/main/java/com/imluckii/watchparty/sync/`; tests live in
`app/src/test/java/com/imluckii/watchparty/sync/`. **No UI or player code is owned here.**

## Public API

```kotlin
val room = WatchRoom(client: OkHttpClient, scope: CoroutineScope)
val session: StateFlow<RoomSession> = room.session

suspend fun hostLocal(name: String, port: Int = 8987)
fun hostRelay(name: String, relayUrl: String)
fun join(target: JoinTarget, name: String, relayUrl: String = "wss://stremio.imlucky.me/sync")

fun broadcast(state: PlaybackSnapshot)
fun request(kind: String, payload: MovieRequest? = null)
fun resolve(id: String, accepted: Boolean, message: String? = null)
fun kick(id: String)
fun leave()
fun close()
```

Models are exactly the contract types: `RoomRole`, `RoomPhase`, `RoomSession`, `Participant`,
`GuestRequest`, `MovieRequest`, `RequestResult`, `PlaybackSnapshot`, `JoinTarget`.

Helpers:

- `JoinLinks.parse(raw): JoinTarget?` / `JoinLinks.encode(target): String` /
  `JoinLinks.describe(target): String`
  - LAN: `watchparty://192.168.1.20:8987/ABC123`
  - relay QR: `watchparty://join/ABC123`
  - bare six-character code = relay; also accepts the proven share-text form
    `192.168.1.20:8987 ABC123`.
- `LanAddress.find(): String?` picks the best Wi-Fi IPv4 address, skipping loopback and
  link-local addresses.

`WatchRoom` is reusable after `leave()`. `close()` is terminal. Host failures are reported in
`session.phase/message` rather than thrown; cancellation still propagates.

## Transports

| Path | Wire | Authority |
| --- | --- | --- |
| Host on Wi-Fi | TCP `0.0.0.0:8987`, newline-delimited JSON | `RoomCoordinator` inside the host phone |
| Guest on Wi-Fi | TCP to `host:port`, newline JSON | host phone |
| Relay (either role) | OkHttp WebSocket, one JSON text frame per message | `backend/server.mjs` |

One JSON object per frame, identical names and ordering to `roomEngine.ts` / `server.mjs`:

```
create → room(code) + roster
join   → room(code, state, selfId, selfName) | err
roster → host + guests, `self` marks the receiver
state  → host -> server/coordinator -> guests, server stamps `at`
kick   → kicked (then socket closes)
req    → guest-req to host (id/code/kind/payload/at)
resolve→ req-result to the asking guest (id/rid/ok/kind/message)
ping   → pong
```

`RoomCoordinator` is pure: no sockets, no Android, injected clock/scheduler. It is a direct port
of `roomEngine.ts`, including:

- 6-character unambiguous codes (`ABCDEFGHJKMNPQRSTUVWXYZ23456789`), retried on collision.
- Host is authoritative; guest `state`, guest `kick`/`resolve` are ignored.
- Roster sorted by `joinedAt`, per-receiver `self` flag, host id `host`.
- Initial state replay in the join response.
- Request tray: max 12 pending, one guest request per 5 s, denials `rate`/`busy`/`bad`.
- Movie payload scrubbing: `tt\d{5,10}` IMDb id, title required, poster/query capped
  (40/120/400/120 characters, matching the on-device engine).
- Kick bans the lowercased name, drops that guest's pending asks, sends `kicked`, closes 30 ms later.
- Disconnect grace: 30 s as `connected=false`; a rejoin with the same name reattaches the row/id.
- Capacity 8 guests; reconnecting rows count toward capacity.
- Host close sends `{t:"state", playing:false, end:true, at}` to every guest before dropping them.
- Bounded framing: 512 KiB per frame/line; the line buffer keeps only its tail past the bound.

Client behavior (ported from `useWatchRoom.ts` / `transport.ts`):

- `ping` heartbeat every 20 s.
- 3 retries after a drop, 1.2 s × attempt backoff, then `ERROR`; `RECONNECTING` while retrying.
- Guest reuses the server-settled `selfName` on reconnect so the host reattaches its row.
- Guest sees `state.end` or `kicked` → `ENDED` (no retry); `err` → `ERROR` (no retry).
- LAN host-end waits briefly so queued end frames leave the TCP sockets before teardown.
- All socket I/O runs on `Dispatchers.IO`; close cancels the room's child `SupervisorJob`.
  `WatchRoom` never cancels the caller's scope.

## Dependencies (parent owns Gradle)

Required:

```
implementation("com.squareup.okhttp3:okhttp:4.x")
implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.8+")
implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.6+")
```

Also apply `org.jetbrains.kotlin.plugin.serialization` (JsonObject is used directly, but the
plugin/JSON runtime is required).

JVM tests:

```
testImplementation(kotlin("test"))
testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8+")  // not required by current tests
testImplementation("com.squareup.okhttp3:okhttp:4.x")
```

Manifest requirements: `INTERNET`. `ACCESS_NETWORK_STATE` is not needed (`NetworkInterface`
is used). LAN rooms are plain TCP, not HTTP; Android's cleartext policy does not apply to raw
sockets. Players that fetch `http://<lan-ip>:11470/...` still need cleartext HTTP enabled in
the engine/network config.

## Tests

`./gradlew :app:testDebugUnitTest` (run on the build sandbox, never on datalix):

- `RoomCoordinatorTest` — create/join/roster, replay, state flow, request tray, rate limit,
  payload scrubbing, busy tray, ping, malformed frames.
- `RoomLifecycleTest` — kick/ban, drop grace, rejoin row reuse, capacity, host end, name
  cleaning, code collision, shutdown.
- `WatchRoomIntegrationTest` — two real `WatchRoom`s over loopback TCP: join, roster, state,
  request/resolve, kick, graceful host end, port-in-use error.
- `LineFramerTest`, `JoinLinksTest` — framing bounds and QR payload parsing/encoding.

No Gradle/emulator was run while writing this; the parent runs the build.

## Limitations / notes

- Relay paths are implemented against the documented server frames but are not exercised by
  JVM tests (they need a deployed relay). The LAN path is fully integration-tested.
- A relay host reconnect creates a new room code, because `server.mjs` deletes the room when
  the host socket closes; the native client matches that behavior.
- `LanAddress.find()` is heuristic (site-local + Wi-Fi-like interface preferred). Emulators and
  VPN-only devices may return a virtual address or `null`; UI should show the "connect to Wi-Fi"
  state when it is null.
- QR image rendering and camera scanning are UI/root responsibilities; this module only produces
  and parses the payload.
- `streamUrl` is carried in `PlaybackSnapshot` and sent when non-null, but guests still decide
  whether to play from their own engine or the host's LAN engine; that integration lives in the
  player/UI layer. A direct HTTPS source may broadcast with a blank `infoHash`; `broadcast()`
  accepts the frame as long as `infoHash` or `streamUrl` is present.
- The relay server and the on-device coordinator use slightly different payload caps
  (`server.mjs` 32/160/512 vs engine 40/120/400). The native host follows `roomEngine.ts`;
  relay rooms are capped by the relay itself. Both accept the same valid asks.
- `broadcast()` is not scheduled here by design: the contract says the player sends every ~2 s
  and immediately on host controls. The coordinator stores the latest state for late joins.
