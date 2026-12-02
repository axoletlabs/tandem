# Torrent engines

Two `TorrentEngine` implementations live in `app/src/main/java/com/axolet/tandem/engine/`:

| Engine | Class | Transport | Port |
| --- | --- | --- | --- |
| Stremio service (desktop/Android Stremio running locally) | `StremioEngine` | Stremio engine HTTP API | `11470` |
| Bundled engine | `StandaloneEngine` | libtorrent4j + local HTTP range server | `11472` |

`StremioEngine` never falls back to the bundled engine. If `/settings` does not identify a
Stremio engine, `probe()` returns `false` and `prepare()` reports an error; the caller decides
whether to retry with `EngineMode.STANDALONE`.

## Why libtorrent4j

The two realistic choices were libtorrent4j and reusing Stremio's Rust `stremio-service` /
`enginefs`.

| Requirement | libtorrent4j 2.1.0-39 | Rust `enginefs` / `stremio-service` |
| --- | --- | --- |
| Android runtime | Published `arm64-v8a`, `armeabi-v7a`, `x86_64` AARs | Must cross-compile the engine and its FFI/JNI layer for three ABIs |
| Metadata + peers | libtorrent 2.x: DHT, PEX, LSD, uTP, trackers | Same underlying protocol support |
| Verified piece access | `havePiece`, `fileProgress`, `piecePriority`, `setSequentialRange` | Internal APIs would need a new binding surface |
| Build on the project's CI | Versioned Maven artifacts, no NDK build | Rust toolchain + NDK + long builds per ABI |
| Maintenance surface we own | Thin Kotlin engine and HTTP server | Forked Rust engine, JNI bridge and native packaging |

libtorrent4j is viable and already builds for every target ABI, so it is the bundled engine. The
Rust engine remains a valid future alternative if HLS transcoding or archive support becomes a
requirement.

## Dependencies

Already declared in `app/build.gradle.kts`:

```kotlin
implementation("org.libtorrent4j:libtorrent4j:2.1.0-39")
runtimeOnly("org.libtorrent4j:libtorrent4j-android-arm64:2.1.0-39")
runtimeOnly("org.libtorrent4j:libtorrent4j-android-arm:2.1.0-39")
runtimeOnly("org.libtorrent4j:libtorrent4j-android-x86_64:2.1.0-39")
```

The JVM tests do not load native code. The only native integration test is
`app/src/androidTest/.../StandaloneEngineSmokeTest.kt`, which is intentionally outside
`testImplementation`.

## Standalone engine

### Session

* One `SessionManager` per `StandaloneEngine` instance, started on first `probe()`/`prepare()`.
* Settings: 4 MiB metadata limit, 220 connections, 6 active torrents, 2 000 alert slots, all
  tracker tiers announced at once, 5 s request timeout and 8 s peer-connect timeout.
* DHT explicitly enabled with `router.bittorrent.com:6881`, `dht.transmissionbt.com:6881`,
  `router.utorrent.com:6881` and `dht.libtorrent.org:25401`. (libtorrent4j also injects its own
  default routers when a settings pack has none — verified in `SessionManager.start` — but the
  engine sets a known list explicitly for deterministic behaviour.)
* `prepare()` adds the magnet with exactly two extra flags:
  `DEFAULT_DONT_DOWNLOAD | SEQUENTIAL_DOWNLOAD`. The library ORs those into the flags parsed
  from the magnet. It is deliberately *not* a hand-built flag mask: `AUTO_MANAGED.inv()` would
  turn on upload-only, paused, super-seeding and every other flag.
* Trackers supplied by the addon are used, plus a small public fallback list so relay guests,
  whose frame carries only an info hash, can still find peers.
* After metadata arrives the selected file gets `DEFAULT` priority and every other file gets
  `IGNORE`. A fresh magnet is not required.

### File selection

`FileSelection.pick` prefers, in order:

1. the addon's explicit `fileIdx`, if it is a real non-pad file;
2. the server's `guessedFileIdx`, if supplied;
3. an exact/partial filename match from `behaviorHints.filename`;
4. the largest video file, excluding `sample`/`trailer` names;
5. the largest non-pad file.

It never assumes index `0`, and `StremioEngine` and `StandaloneEngine` both fail with a readable
error rather than exposing `-1` when no real index can be resolved.

### HTTP API

The engine binds `0.0.0.0:11472` so a guest on the same LAN can stream directly from the host.

```
GET|HEAD /{infoHash}/{fileIndex}
Range: bytes=start-end
```

* `200` full file, `206` partial content with `Content-Range`, `416` unsatisfiable range,
  `404` if that hash/index is not the active selection, `405` for other methods.
* The only active torrent and file are served. Path components are parsed, lower-cased and
  compared with the active selection; arbitrary file paths are impossible.
* LAN address selection prefers `wlan*`, then `ap*`, then `eth*`, and falls back to
  `127.0.0.1`.
* Connections are capped at 32; the server closes each connection after one response.

`prepare()` returns a loopback URL for stable local playback when Wi-Fi changes. The room layer
advertises the host's LAN proxy on 11473 to guests. `stop`/`close` remove the torrent and delete the
download folder of the session that was active, so playback never leaves a film behind. The only
thing kept for reuse is the torrent descriptor (`meta/<hash>.torrent`, oldest first, 32 entries or
12 MiB), which lets a replay skip peer discovery for metadata. A start-up sweep clears abandoned
session folders and descriptor overflow.

### Piece verification and seeking

Each 256 KiB response chunk:

1. maps its byte range to torrent pieces;
2. marks an 8 MiB read-ahead window as `TOP_PRIORITY` and drops pieces outside every reader's
   window to `IGNORE`, so the whole torrent is never downloaded behind the player;
3. watches `havePiece` until every piece covering the chunk is verified, polling every 20 ms;
4. only then opens the file and reads the bytes.

A changed read position (a seek) raises the new window and sets a 2-second piece deadline on its
first pieces, which makes libtorrent ask another peer instead of waiting on a slow one. The first
4 MiB of the file and the last 2 MiB stay wanted: the head holds the container, the tail holds a
non-faststart MP4's `moov` atom. Guests reading over the LAN add their own windows. A stall
without verified-piece progress for 25 seconds fails the request with an explicit message instead
of hanging forever. A cancelled `stop()`/`close()` unblocks in-flight reads.

Metadata arrives through the `METADATA_RECEIVED` alert on a latch, not a poll: the wait wakes the
moment the descriptor exists, and the descriptor is cached for replay. A preload warms only
metadata and peers; files stay at `IGNORE` until a play selects one, and a matching preload is
adopted instead of re-added.

## Stremio engine

* `probe()` checks `GET /settings` and requires a recognisable settings body. It then confirms
  the server with `/stats.json` or `/network-info`.
* `probe()` caches success for 10 seconds, so a play does not re-detect the server a probe just
  found.
* `prepare()` posts to `/{infoHash}/create` with `announce`, and, when known, `fileMustInclude`
  plus `guessFileIdx`, while polling `/{infoHash}/stats.json` in parallel. Whichever reports a
  usable file list first wins, so a slow create response cannot hold up a torrent that is
  already receiving metadata.
* Stats monitoring uses `/{infoHash}/{fileIndex}/stats.json` (the form that carries stream
  progress) and accepts the field aliases used by Stremio's `EngineStats`.
* `stop()` calls `/{infoHash}/remove`; `close()` does the same on a short-lived daemon thread so
  UI teardown never blocks.

## Addon repository

`AddonRepository` is manifest-driven and capability-scoped:

* Home paints from the installed descriptor plus cached catalogues immediately, and refreshes
  the manifest alongside the first catalog requests instead of before them. Opening Home never
  downloads Torrentio's manifest.
* Streams load only stream-capable built-ins (Torrentio); metadata loads only meta-capable ones.
* The fetched manifest is authoritative. The embedded manifest is an offline/first-run fallback.
* The "New" rails pass `genre=<newest year available in the live manifest, not in the future>`;
  a manifest that omits options falls back to the current calendar year.
* Responses are memory + disk cached with their fetch time, parallel in-flight calls for one
  URL share one network call, and stale disk data is returned with a visible "Showing saved
  results" explanation. Caches are bounded: 16 MiB of addon JSON, 64 MiB of artwork, 16 MiB of
  HTTP responses.
* There is no invented catalog data.

## Limitations and open issues

* **No HLS/transcoding.** MKV/AC-3/exotic codecs still depend on Media3 device support. The
  engine serves the original bytes.
* **No subtitle extraction.** Subtitles are only used for filename matching.
* **Single active torrent.** Switching sources stops the previous torrent. Multi-room or
  picture-in-picture with two different sources at once is not supported.
* **Emulator x86_64 and real devices differ.** The JNI smoke test covers real libtorrent
  behaviour, but Android 15 emulator networking (DHT/UDP, NAT) is not representative of a phone
  on Wi-Fi.
* **Sparse early playback** depends on peer availability at the requested offset. A seek to an
  unseeded region can wait until the 25-second stall timeout.
* **Stremio stats shape drift.** Parsing accepts the documented aliases and ignores unknown
  fields, but a future server version that renames `streamProgress`/`files` would need an
  update. There is currently no version handshake beyond `/settings`.
* **No persisted resume data.** Video data is deleted when playback stops, so a replay downloads
  the pieces it needs again. Only the torrent descriptor survives, which restores the file list
  without peer discovery.
* **Tracker quality.** The built-in tracker list is a fallback, not a maintained service; DHT
  is the primary discovery mechanism for magnet-only frames.
