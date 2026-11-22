# Shared implementation contracts

All source package paths start `app/src/main/java/com/imluckii/watchparty/`.

## Data (backend delegate)

Existing `data/Models.kt` is the common model. Implement `AddonRepository(context: Context, client: OkHttpClient)` with `suspend fun home(): List<CatalogRail>`, `suspend fun search(query: String): List<MediaItem>`, `suspend fun meta(type: String, id: String): MediaItem`, `suspend fun streams(type: String, id: String): List<StreamOption>`. Built-in manifests fetched/cached; capability-driven resource selection. Home rails popular movies/series (`top`), top rated (`imdbRating`), and trending/recent (derive only from real available catalogs, label truthfully). Cache responses on disk, parallel I/O, cancellation. Expose useful failures, do not replace live catalogs with fake data.

## Engines (same backend delegate)

Use existing `engine/TorrentEngine.kt`. Implement `StremioEngine(client: OkHttpClient, baseUrl: String = "http://127.0.0.1:11470")` and `StandaloneEngine(context: Context)` implementing TorrentEngine. `prepare` returns a source suitable for Media3; must resolve missing file index to playable file, not assume zero. Stremio default detection uses /settings and torrent metadata HTTP endpoints. Standalone libtorrent4j 2.1.0-39, Android arm64-v8a + armeabi-v7a + x86_64 runtime jars. Standalone serves range-capable HTTP on port 11472 accessible on LAN (only active selected torrent/file); validates path, waits for verified pieces on each read and prioritizes seeks. Dispose session/server/cache on stop/close. Provide `docs/ENGINE.md` with evaluation and limitations. Parent owns Gradle dependencies; write dependency requirements to docs if additional artifacts needed.

## Sync (room delegate)

Implement models and `WatchRoom(client: OkHttpClient, scope: CoroutineScope)`. Public `val session: StateFlow<RoomSession>`.

- `suspend fun hostLocal(name: String, port: Int = 8987)`
- `fun hostRelay(name: String, relayUrl: String)`
- `fun join(target: JoinTarget, name: String, relayUrl: String = "wss://stremio.imlucky.me/sync")`
- `fun broadcast(state: PlaybackSnapshot)` (UI/player sends at ~2s and immediately on host controls)
- `fun request(kind: String, payload: MovieRequest? = null)`
- `fun resolve(id: String, accepted: Boolean, message: String? = null)`
- `fun kick(id: String)`
- `fun leave()` / `fun close()`

`RoomRole { HOST, GUEST }`, `RoomPhase { IDLE, CONNECTING, LIVE, RECONNECTING, ENDED, ERROR }`.
`RoomSession(role: RoomRole?=null, phase: RoomPhase=IDLE, code: String="", local: Boolean=true, hostAddress: String?=null, port: Int=8987, participants: List<Participant>=emptyList(), requests: List<GuestRequest>=emptyList(), lastState: PlaybackSnapshot?=null, lastResult: RequestResult?=null, message: String?=null)`.
`Participant(id, name, joinedAt:Long=0, connected:Boolean=true, self:Boolean=false)`; host id='host'.
`GuestRequest(id, kind, payload:MovieRequest?=null, at:Long=0)`.
`MovieRequest(imdbId, title, poster:String?=null, query:String?=null)`.
`RequestResult(rid:String?=null, ok:Boolean, kind:String, message:String?=null, reason:String?=null)`.
`PlaybackSnapshot(infoHash:String="", fileIdx:Int=0, title:String="", poster:String?=null, playing:Boolean=false, position:Double=0.0, at:Long=0, end:Boolean=false, streamUrl:String?=null)`.
`JoinTarget(code:String, host:String?=null, port:Int=8987)` + `JoinLinks.parse(raw:String):JoinTarget?`, `JoinLinks.encode(target):String`. Plain 6-char code = relay. Local exact URI `watchparty://ip:8987/CODE`. Relay QR `watchparty://join/CODE`. `LanAddress.find():String?` native helper.

Protocol must interoperate with `/root/watchparty/src/lib/roomEngine.ts`, `useWatchRoom.ts`, `transport.ts`, `joinLink.ts` and `backend/server.mjs`. Use TCP newline framing for LAN, OkHttp WS for relay. Independent pure coordinator and meaningful JVM tests. Parent owns Gradle/Manifest; list requirements if needed. No UI owned here.

## UI (visual delegate)

Own only `ui/` files. Parent will implement `WatchPartyModel` and immutable `UiState` in `ui/AppContract.kt` shortly; use those for all data/actions. Entry composable `WatchPartyApp(model: WatchPartyModel)`. Root owns Activity, VM/state/player integration. UI may use Media3's PlayerView via AndroidView as a thin native video surface, with Cupertino Compose custom controls. Parent handles player setup/lifecycle and sync. GLM will be given model contract before dependent implementation.
