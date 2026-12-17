// Tandem relay: rooms, playback-state sync, guest requests, and the engine bridge that lets the
// HTTPS web app play torrents through a paired computer ("Use my computer", away from home).
// Deps: ws only.
//
// ROOM PROTOCOL (JSON, one object per WebSocket text frame):
//   -> {t:'create', name?, code?, hostKey?}                       (host)
//   <- {t:'room', code, hostKey} + {t:'roster', ...}
//   -> {t:'join', code, name?}                                     (guest)
//   <- {t:'room', code, state, selfId, selfName} | {t:'err', msg, reason?}
//   <- {t:'roster', host, guests, at}                (everyone; `self` marks the receiver)
//   -> {t:'state', infoHash, fileIdx, title, poster, playing, position,
//                    streamUrl, engineUrl, trackers, filename, buffering, seq, end?}   (host)
//   <- {t:'state', ...} to all guests (server stamps at=Date.now())
//   -> {t:'kick', id}                                (host)  <- {t:'kicked'} for that guest
//   -> {t:'req', rid, kind:'pause'|'play'|'movie', payload?}      (guest)
//   <- {t:'guest-req', id, code, kind, name, payload, at}         (to the host)
//   -> {t:'resolve', id, ok, message?}                            (host)
//   <- {t:'req-result', id, rid, ok, kind, message?, reason?}     (to the asking guest)
//   -> {t:'ping'} -> <- {t:'pong'}
//
// A host that drops keeps its code for HOST_GRACE_MS. Only that host takes the code back: a
// client presenting the `hostKey` the relay issued with the room (even while the old socket
// is still half-open after a tunnel drop), or, for app versions that predate the key, one
// connecting from the same distinct client address while the host is away.
//
// ENGINE PROTOCOL v1 (2026-12-17). Mirrored in docs/web-app.md of axoletlabs/tandem-desktop.
// The desktop app is the engine: it opens one outbound socket, and a phone paired with it plays
// its torrents from the HTTPS web app. The engine socket is `WS /engine` on this same port.
//
//   HTTP (the phone's browser, bearer token from pairing):
//     POST   /engine/pair { code, name }   -> 200 { token, engine: { name } }
//     GET    /engine/status                -> 200 { paired, engine: { name, online } | null }
//     DELETE /engine/pair                  -> 204
//     POST   /engine/streams { magnet, fileIdx, filename }
//                                         -> 201 { id, url, size, mime, fileIdx }
//     GET    /engine/streams/{id}          -> 200 { status }      (the player asks once a second)
//     DELETE /engine/streams/{id}          -> 204
//     GET|HEAD /engine/{streamToken}/media -> one byte range of the file; no token needed
//   No bearer on the media route: a video element cannot send headers, so the 128-bit stream
//   token in the path is the capability, and only the phone that started the stream is told it.
//
//   Engine socket (JSON text frames; `->` is engine to relay, `<-` is relay to engine):
//     -> {t:'engine.hello', id, secret, name, phones:[{id, tokenHash, name, pairedAt}]}
//        The first frame, within 10 s. An unknown id registers; a known id must prove the same
//        secret. The computer's list replaces the relay's, so a relay restart, or a phone
//        forgotten while the link was down, changes nothing for the phones that remain.
//     <- {t:'engine.ready'}
//     -> {t:'engine.code', code:'123456', ttl:seconds}   or   {t:'engine.code', code:null}
//        The code Settings shows. It works once, for `ttl` seconds (600 at most); a new one
//        replaces the old; it is dropped when the socket closes, so the app sends it again
//        after every hello.
//     <- {t:'phone.paired', phone:{id, tokenHash, name, pairedAt}}
//     <- {t:'phone.forgotten', id}                      (that phone ended its own pairing)
//     -> {t:'phones.forget'}                            ("Forget all phones" on the computer)
//     <- {t:'stream.start', id, phone, magnet, fileIdx, filename}
//             id chosen by the relay; phone is its id of the asking phone (see phone.paired),
//             so the engine can hold a phone to two streams; the hints are null when the
//             addon has none
//     -> {t:'stream.ready', id, size, mime, fileIdx} | {t:'stream.failed', id, message}
//     <- {t:'stream.read', id, offset, length, rid}     (length is at most one chunk, 2 MiB)
//     -> binary frames: 4 big-endian bytes of `rid`, then up to 64 KiB of file bytes, repeated
//     -> {t:'stream.end', rid} | {t:'stream.end', rid, error}
//          All `length` bytes were sent; or the read failed, in which case what arrived is
//          dropped and the viewer's response is cut.
//     <- {t:'stream.stop', id}                          (also undoes a start still in flight)
//     <- {t:'stream.status', id, rid}
//     -> {t:'stream.state', id, rid, status:{phase, progress, ...}} | {t:'stream.state', id, rid, error}
//     -> {t:'room.share', rid, room, magnet, fileIdx, filename}
//        "Watch together" hosted from this computer: the room's file for guests who cannot play
//        a torrent themselves. Only a room hosted from the same address, one stream per room,
//        and a new share replaces the old. It becomes a stream like any other, with `phone`
//        'room', started by the relay's next frame.
//     <- {t:'stream.start', id, phone:'room', magnet, fileIdx, filename}
//     <- {t:'room.shared', rid, id, url, size, mime} | {t:'room.shared', rid, error}
//        Once the engine said ready. The host puts `url` in its state frames as `engineUrl`;
//        the relay passes that field on to the guests, and only when it is a media address of
//        this relay. The stream ends with the room, with `room.unshare`, or with the socket.
//     -> {t:'room.unshare', id}
//     -> {t:'ping'} <- {t:'pong'}                       (the app keeps the link warm)
//
//   Optional browser fields: indexAtEnd and browserPlayable (booleans) travel from
//   stream.ready into the start response, status and room.shared. Room hosts include
//   them with engineUrl and engineProgress (0..1) so guests need no pairing token.
//   An absent flag means unknown. Old engines and native guests need no changes.
//
//   Secrets. The desktop app generates `id` (32 hex) and `secret` (32 to 256 printable ASCII
//   characters) once and keeps them in its data folder. The relay stores sha256(secret) by id,
//   sha256(token) by phone, and nothing on disk. Phone tokens are 32 random bytes in base64url;
//   stream tokens are 16 random bytes in hex.
//
//   Limits. 1024 engines, and 512 engine sockets at once; 16 phones per engine; 4 streams per
//   engine, 2 per phone, 8 per relay, starts in flight included; 4 media responses per stream
//   and 24 per relay; bodies 8 KiB; data frames up to 64 KiB of file (a larger frame closes the
//   socket), and 64 MiB in a burst then 32 MiB a second of file bytes per socket; 10 s for the
//   hello; 5 min for a start; a stream nobody reads, asks about or writes to for 3 min is
//   stopped on the engine; wrong codes: 5 per address a minute and 40 per relay a minute.
//
//   Memory. Every file byte the relay holds belongs to a 2 MiB chunk record, and chunk records
//   are counted against one budget of 24 MiB for the whole relay (loading chunks included). A
//   stream keeps at most 4 chunks (8 MiB). Frames in flight add under 1 MiB. Nothing else is
//   buffered per stream, so the unit's 96 MB heap is never in reach of the media path.
//
//   Choices and why:
//   - Binary frames start with the read id: several streams and their read-ahead share one
//     socket, so a frame must name its read; a JSON header per frame would double the count.
//   - 2 MiB chunks, read up to two ahead: Safari asks `0-1` and then large sequential ranges;
//     one chunk ahead hides the home connection's round trip, two hide its jitter. A chunk is
//     only requested once the viewer has reached the chunk before it, so nothing is fetched
//     faster than it is watched.
//   - For indexAtEnd, match the computer's priority read of the final 2 MiB. A range
//     seeking straight to the index can then complete without waiting for earlier pieces.
//   - One budget for every stream: 8 streams could otherwise hold 8 MiB each.
//   - The desktop app owns the phone list and re-sends it with every hello (hashes only): the
//     relay keeps no state on disk, so this is what makes a relay restart invisible.
//   - A wrong code names no engine, so "five wrong codes lock pairing, per engine too" is a
//     relay-wide lock of 40 a minute on top of the 5 per address.
//   - A code is looked up across all engines: six digits cannot also carry an engine id. Two
//     computers holding the same code is rare, and the first match wins.
//   - A stream ends with the engine socket: reads in flight cannot resume over a new socket
//     without a second protocol, so the phone plays the source again.
//   - A room's guests share one stream and ask nothing: it is kept while the room exists, and
//     the engine keeps it from its own idle sweep.
//   - Each chunk is one buffer of 2 MiB, filled from the engine's frames: the engine's frame
//     sizes then cannot change what the relay holds.
//   - A phone the relay forgets while the computer is away is remembered by token hash and left
//     out of the computer's next hello, which is told again: forgetting must hold even when the
//     frame that says so could not be delivered.
//   - Registration needs no account, so the engine table is capped by forgetting the computer
//     that has been away longest; one that is connected is never forgotten.
//   - `ENGINE_ORIGIN` is matched exactly and never wildcarded: the web app has one origin.
//
// Deployment: the relay listens on 127.0.0.1 and speaks plain HTTP. A reverse proxy in front
// terminates TLS and passes the WebSocket upgrades to /sync, /relay or /engine, and /engine/...
// to the same server. Set TRUST_PROXY=1 behind a proxy that sets X-Real-IP or appends the
// client address to X-Forwarded-For; the rightmost entry is used so a client-supplied
// X-Forwarded-For prefix cannot spoof addresses. ENGINE_ORIGIN (default
// https://tandem.axolet.com) is the one origin a browser may call the engine API from;
// ENGINE_PUBLIC_ORIGIN (default the same) is where phones reach the relay from outside and is
// used only to build media URLs. Run under a supervisor (systemd Restart=always) with a memory
// limit. Nothing is logged per request: no magnet, token or stream byte ever reaches the log.
import { createServer } from 'node:http';
import { createHash, randomBytes, randomInt, timingSafeEqual } from 'node:crypto';
import { performance } from 'node:perf_hooks';
import { WebSocketServer, WebSocket } from 'ws';

const PORT = Number(process.env.PORT) || 8830;
/** Trust X-Real-IP or the rightmost X-Forwarded-For entry from a local reverse proxy. */
const TRUST_PROXY = process.env.TRUST_PROXY === '1';
/**
 * Browser origins allowed to open the socket, comma-separated. Unset: any origin. The app
 * sends no Origin header, so a list only ever restricts web pages.
 */
const ALLOWED_ORIGINS = new Set(
  (process.env.ALLOWED_ORIGINS || '').split(',').map((origin) => origin.trim()).filter(Boolean),
);

const REQUEST_GAP_MS = 5000;
const MAX_PENDING = 12;
/** The same guest asking the same thing inside this window is the same ask. */
const DUPLICATE_WINDOW_MS = 30000;
const MAX_GUESTS = 8;
const MAX_BANNED = 200;
/** A dropped guest stays on the roster as "reconnecting" for this long before being removed. */
const DROP_GRACE_MS = 30000;
// A host that drops for a moment keeps its room code, so shared links survive a tunnel or a
// cell handoff. The room ends for guests after this window.
const HOST_GRACE_MS = 120000;

// Limits. Anyone can reach this server, so every buffer, map and loop below has a ceiling.
/** Largest accepted frame. Leaves generous headroom for a state frame with 24 tracker URLs. */
const MAX_PAYLOAD_BYTES = 64 * 1024;
const MAX_ROOMS = 5000;
const MAX_CONNECTIONS = 4000;
const MAX_BUCKETS = 20000;
const MAX_STATE_CHARS = { infoHash: 64, title: 200, poster: 512, streamUrl: 2048, filename: 255 };
const MAX_TRACKERS = 24;
const MAX_TRACKER_CHARS = 512;
/**
 * Messages a connection may send in a burst, and how fast the burst refills. The app sends
 * one state every two seconds plus one per host control, so a scrub through the timeline is a
 * short burst; this only has to stop floods.
 */
const MESSAGE_BURST = 120;
const MESSAGE_REFILL_PER_SECOND = 20;
/** WebSocket upgrades accepted per distinct address in a burst, and failed room lookups per address. */
const CONNECTIONS_PER_ADDRESS = 32;
const FAILED_JOINS_PER_ADDRESS = 12;
const FAILED_JOIN_REFILL_PER_SECOND = 0.5;
/** An address bucket nobody has used for this long is dropped. */
const BUCKET_IDLE_MS = 10 * 60 * 1000;
const HEARTBEAT_MS = 30000;
/** A guest whose send queue is this far behind skips the next state; the next one catches up. */
const MAX_QUEUED_BYTES = 1024 * 1024;

// code -> {host, hostAddress, hostKey, hostName, createdAt, guests: Map<ws, guest>,
//          banned:Set, state, pending, seq, guestSeq, hostGrace}
const rooms = new Map();
// key -> { tokens, updatedAt } (monotonic ms from performance.now())
const buckets = new Map();
const CODE_CHARS = 'ABCDEFGHJKMNPQRSTUVWXYZ23456789';
// Math.random is predictable once a few outputs are seen; room codes are the only credential.
const newCode = () => Array.from({ length: 6 }, () => CODE_CHARS[randomInt(CODE_CHARS.length)]).join('');
const newHostKey = () => randomBytes(24).toString('base64url');
const monoNow = () => performance.now();

function isLoopbackAddress(address) {
  return address === '127.0.0.1' || address === '::1' || address === '::ffff:127.0.0.1';
}

function sweepBuckets(now) {
  for (const [key, bucket] of buckets) {
    if (now - bucket.updatedAt > BUCKET_IDLE_MS) buckets.delete(key);
  }
}

function allow(rawKey, capacity, refillPerSecond) {
  const key = rawKey.slice(0, 80);
  const now = monoNow();
  let bucket = buckets.get(key);
  if (!bucket || now - bucket.updatedAt > BUCKET_IDLE_MS) {
    if (buckets.size >= MAX_BUCKETS) {
      sweepBuckets(now);
      while (buckets.size >= MAX_BUCKETS) {
        const oldest = buckets.keys().next().value;
        if (oldest === undefined) break;
        buckets.delete(oldest);
      }
    }
    bucket = { tokens: capacity, updatedAt: now };
    buckets.set(key, bucket);
  } else {
    const elapsed = Math.max(0, now - bucket.updatedAt);
    bucket.tokens = Math.min(capacity, bucket.tokens + (elapsed / 1000) * refillPerSecond);
    bucket.updatedAt = now;
  }
  if (bucket.tokens < 1) return false;
  bucket.tokens -= 1;
  return true;
}

const bucketSweep = setInterval(() => sweepBuckets(monoNow()), BUCKET_IDLE_MS);
bucketSweep.unref();

const httpServer = createServer((req, res) => {
  if (req.url === '/health') {
    let pending = 0;
    let guests = 0;
    let online = 0;
    for (const room of rooms.values()) {
      pending += room.pending.size;
      guests += room.guests.size;
    }
    for (const engine of engines.values()) if (engine.session) online += 1;
    res.writeHead(200, { 'content-type': 'application/json' });
    res.end(JSON.stringify({ ok: true, rooms: rooms.size, pending, guests, engines: online, streams: openStreams.size }));
    return;
  }
  let pathname;
  try { pathname = new URL(req.url, 'http://localhost').pathname; } catch { pathname = ''; }
  if (pathname === '/engine' || pathname.startsWith('/engine/')) { void handleEngineHttp(req, res, pathname); return; }
  res.writeHead(404); res.end();
});

const wss = new WebSocketServer({
  noServer: true,
  maxPayload: MAX_PAYLOAD_BYTES,
  perMessageDeflate: false,
});
wss.on('error', (error) => console.error('tandem sync: server error', error));

/**
 * Returns { address, distinct }. When TRUST_PROXY=1, reads X-Real-IP or the rightmost
 * X-Forwarded-For entry written by the trusted proxy (never the client-supplied leftmost entry).
 * When TRUST_PROXY is off and every connection arrives via 127.0.0.1, `distinct` is false so
 * all proxy users do not share one 32-connection bucket or pass a keyless same-IP check.
 */
function clientInfo(req) {
  const remote = String(req.socket.remoteAddress || 'unknown').slice(0, 64);
  if (TRUST_PROXY) {
    const realIp = req.headers['x-real-ip'];
    const direct = (Array.isArray(realIp) ? realIp[0] : String(realIp || '')).trim();
    if (direct) return { address: direct.slice(0, 64), distinct: true };
    const forwarded = req.headers['x-forwarded-for'];
    const raw = Array.isArray(forwarded) ? forwarded[forwarded.length - 1] : String(forwarded || '');
    const parts = raw.split(',').map((part) => part.trim()).filter(Boolean);
    const rightmost = parts[parts.length - 1];
    if (rightmost) return { address: rightmost.slice(0, 64), distinct: true };
  }
  return { address: remote, distinct: !isLoopbackAddress(remote) };
}

function refuse(socket, status, reason) {
  socket.end(`HTTP/1.1 ${status} ${reason}\r\nConnection: close\r\nContent-Length: 0\r\n\r\n`);
}

// The app's default relay URL ends in /relay and older deployments were reached at /sync.
httpServer.on('upgrade', (req, socket, head) => {
  let pathname;
  try { pathname = new URL(req.url, 'http://localhost').pathname; } catch { pathname = ''; }
  // The engine's socket is served by the same server under its own limits (see below).
  if (pathname === '/engine') { upgradeEngine(req, socket, head, clientInfo(req)); return; }
  if (pathname !== '/sync' && pathname !== '/relay') { refuse(socket, 404, 'Not Found'); return; }
  if (ALLOWED_ORIGINS.size > 0 && req.headers.origin !== undefined && !ALLOWED_ORIGINS.has(req.headers.origin)) {
    refuse(socket, 403, 'Forbidden');
    return;
  }
  const client = clientInfo(req);
  if (client.distinct && !allow(`connect:${client.address}`, CONNECTIONS_PER_ADDRESS, 1)) {
    refuse(socket, 429, 'Too Many Requests');
    return;
  }
  if (wss.clients.size >= MAX_CONNECTIONS) { refuse(socket, 503, 'Service Unavailable'); return; }
  wss.handleUpgrade(req, socket, head, (ws) => wss.emit('connection', ws, req, client));
});

// A peer that never answers a ping is gone; without this a tunnel drop keeps its socket, and
// its room slot, until the TCP stack gives up minutes later.
const heartbeat = setInterval(() => {
  for (const server of [wss, engineWss]) {
    for (const ws of server.clients) {
      if (ws.isAlive === false) { ws.terminate(); continue; }
      ws.isAlive = false;
      try { ws.ping(); } catch { ws.terminate(); }
    }
  }
}, HEARTBEAT_MS);
heartbeat.unref();

function send(ws, obj, skippable = false) {
  if (!ws || ws.readyState !== WebSocket.OPEN) return;
  if (skippable && ws.bufferedAmount > MAX_QUEUED_BYTES) return;
  try { ws.send(JSON.stringify(obj)); } catch { /* the socket's error handler closes it */ }
}

const text = (value, max) => (typeof value === 'string' ? value.slice(0, max) : '');
// Control, bidi and invisible-formatting characters: a name must not be able to pose as
// another one on the roster.
const INVISIBLE = /[\u0000-\u001f\u007f\u00ad\u200b-\u200f\u202a-\u202e\u2060-\u2064\ufeff]/g;
const cleanName = (value, fallback) => text(value, 24).replace(INVISIBLE, '').trim() || fallback;

function sameSecret(a, b) {
  const left = Buffer.from(a);
  const right = Buffer.from(b);
  return left.length === right.length && timingSafeEqual(left, right);
}

function guestName(room, raw) {
  const wanted = cleanName(raw, '');
  if (wanted) return wanted;
  let n = room.guestSeq + 1;
  const taken = new Set([...room.guests.values()].map((g) => g.name.toLowerCase()));
  while (taken.has(`guest ${n}`)) n += 1;
  return `Guest ${n}`;
}

function participant(guest, self) {
  return {
    id: guest.id,
    name: guest.name,
    joinedAt: guest.joinedAt,
    connected: guest.connected,
    ...(self ? { self: true } : {}),
  };
}

/** Roster is sent per socket so each guest can spot their own row. */
function rosterFrame(room, selfWs) {
  return {
    t: 'roster',
    host: {
      id: 'host',
      name: room.hostName,
      joinedAt: room.createdAt,
      connected: room.host?.readyState === WebSocket.OPEN,
      ...(selfWs === room.host ? { self: true } : {}),
    },
    guests: [...room.guests.entries()]
      .sort((a, b) => a[1].joinedAt - b[1].joinedAt)
      .map(([ws, guest]) => participant(guest, ws === selfWs)),
    at: Date.now(),
  };
}

function broadcastRoster(room) {
  if (!room) return;
  send(room.host, rosterFrame(room, room.host));
  for (const ws of room.guests.keys()) send(ws, rosterFrame(room, ws));
}

function dropPendingFor(room, ws) {
  for (const [id, entry] of room.pending) {
    if (entry.ws === ws) room.pending.delete(id);
  }
}

/** Answer every open ask with a refusal: the guest's screen must not wait on a missing host. */
function refusePending(room, message) {
  for (const [id, entry] of room.pending) {
    send(entry.ws, { t: 'req-result', id, rid: entry.rid, ok: false, kind: entry.kind, reason: 'busy', message });
  }
  room.pending.clear();
}

/** Only the fields the host needs travel on; anything else a guest sends is dropped. */
function cleanPayload(kind, payload) {
  if (kind === 'movie') {
    if (!payload || typeof payload !== 'object') return null;
    const imdbId = text(payload.imdbId, 32);
    const title = text(payload.title, 160);
    if (!/^tt\d{5,10}$/.test(imdbId) || !title) return null;
    return {
      imdbId,
      title,
      query: text(payload.query, 120) || undefined,
      poster: text(payload.poster, 512) || undefined,
    };
  }
  if (kind === 'pause' || kind === 'play') return undefined;
  return null;
}

/**
 * Keep exactly the fields the app's state frame defines, each with its length ceiling. The
 * relay stores this and replays it to every guest who joins, so an unknown or oversized field
 * must not get in.
 */
function cleanState(m) {
  const state = { t: 'state' };
  for (const [field, max] of Object.entries(MAX_STATE_CHARS)) {
    if (typeof m[field] === 'string') state[field] = m[field].slice(0, max);
  }
  if (Number.isInteger(m.fileIdx) && m.fileIdx >= 0) state.fileIdx = m.fileIdx;
  if (Number.isInteger(m.seq) && m.seq >= 0) state.seq = m.seq;
  if (typeof m.playing === 'boolean') state.playing = m.playing;
  if (typeof m.buffering === 'boolean') state.buffering = m.buffering;
  if (m.end === true) state.end = true;
  if (typeof m.position === 'number' && Number.isFinite(m.position) && m.position >= 0) state.position = m.position;
  if (Array.isArray(m.trackers)) {
    const trackers = m.trackers.filter((url) => typeof url === 'string').slice(0, MAX_TRACKERS)
      .map((url) => url.slice(0, MAX_TRACKER_CHARS));
    if (trackers.length > 0) state.trackers = trackers;
  }
  // The host's own stream on this relay, for guests who cannot play a torrent: only a media
  // address of this relay is passed on.
  if (typeof m.engineUrl === 'string' && m.engineUrl.length <= MAX_ENGINE_URL_CHARS
    && m.engineUrl.startsWith(ENGINE_PUBLIC_ORIGIN + '/engine/')
    && /^\/engine\/[0-9a-f]{32}\/media$/.test(m.engineUrl.slice(ENGINE_PUBLIC_ORIGIN.length))) {
    state.engineUrl = m.engineUrl;
    Object.assign(state, browserFields(m));
    if (Number.isFinite(m.engineProgress)) state.engineProgress = Math.max(0, Math.min(1, m.engineProgress));
  }
  return state;
}

wss.on('connection', (ws, req, client) => {
  let role = null, code = null;
  let lastRequestMono = -REQUEST_GAP_MS;
  let credits = MESSAGE_BURST;
  let creditsAt = monoNow();
  let closing = false;
  const info = client || clientInfo(req);
  const address = info.address;
  const distinct = info.distinct;
  ws.isAlive = true;
  ws.on('pong', () => { ws.isAlive = true; });

  const drop = (reasonCode, reason) => {
    if (closing) return;
    closing = true;
    try { ws.close(reasonCode, reason); } catch { ws.terminate(); }
  };

  // A bad frame or an oversized message is reported as an 'error' on this socket. With no
  // listener here it is rethrown and takes every room on the relay down with it.
  ws.on('error', () => {
    try { ws.terminate(); } catch { /* already gone */ }
  });

  ws.on('message', (raw, isBinary) => {
    if (closing || isBinary) return;
    const nowMono = monoNow();
    credits = Math.min(MESSAGE_BURST, credits + (Math.max(0, nowMono - creditsAt) / 1000) * MESSAGE_REFILL_PER_SECOND);
    creditsAt = nowMono;
    if (credits < 1) { drop(1008, 'Too many messages'); return; }
    credits -= 1;
    let m; try { m = JSON.parse(raw); } catch { return; }
    // `null`, a number or an array parses; none of them has a message type.
    if (!m || typeof m !== 'object' || Array.isArray(m)) return;

    if (m.t === 'create') {
      if (role) return;
      const wanted = typeof m.code === 'string' ? m.code.toUpperCase().replace(/[^A-Z0-9]/g, '') : '';
      // A host that reconnects with its key keeps its old code and its guests, even when its
      // previous socket is still half-open after a tunnel drop or network switch.
      const held = /^[A-Z0-9]{6}$/.test(wanted) ? rooms.get(wanted) : null;
      const keyed = Boolean(
        held && typeof m.hostKey === 'string' && typeof held.hostKey === 'string'
        && sameSecret(m.hostKey, held.hostKey),
      );
      if (held && keyed) {
        const oldHost = held.host;
        if (held.hostGrace) { clearTimeout(held.hostGrace); held.hostGrace = null; }
        held.host = ws;
        held.hostAddress = distinct ? address : null;
        held.hostName = cleanName(m.name, held.hostName || 'Host');
        code = wanted;
        role = 'host';
        if (oldHost && oldHost !== ws) {
          try { oldHost.terminate(); } catch { /* already gone */ }
        }
        send(ws, { t: 'room', code, hostKey: held.hostKey, state: held.state });
        broadcastRoster(held);
        return;
      }
      if (held && held.host === null && held.hostGrace) {
        // An app from before the key existed can only reclaim from the same distinct address.
        const sameAddress = m.hostKey === undefined && distinct && held.hostAddress === address;
        if (!sameAddress) {
          if (distinct && !allow(`miss:${address}`, FAILED_JOINS_PER_ADDRESS, FAILED_JOIN_REFILL_PER_SECOND)) {
            send(ws, { t: 'err', msg: 'Too many attempts. Wait a minute and try again.', reason: 'rate' });
            return;
          }
          send(ws, { t: 'err', msg: 'That room belongs to its host.', reason: 'taken' });
          return;
        }
        clearTimeout(held.hostGrace);
        held.hostGrace = null;
        held.host = ws;
        held.hostAddress = address;
        held.hostName = cleanName(m.name, held.hostName || 'Host');
        code = wanted;
        role = 'host';
        send(ws, { t: 'room', code, hostKey: held.hostKey, state: held.state });
        broadcastRoster(held);
        return;
      }
      if (rooms.size >= MAX_ROOMS) {
        send(ws, { t: 'err', msg: 'The relay is full. Try again in a minute.', reason: 'full' });
        return;
      }
      const reusable = /^[A-Z0-9]{6}$/.test(wanted) && !rooms.has(wanted);
      code = reusable ? wanted : newCode();
      while (rooms.has(code)) code = newCode();
      const room = {
        host: ws,
        hostAddress: distinct ? address : null,
        hostKey: newHostKey(),
        hostName: cleanName(m.name, 'Host'),
        createdAt: Date.now(),
        guests: new Map(),
        banned: new Set(),
        state: null,
        pending: new Map(),
        seq: 0,
        guestSeq: 0,
        hostGrace: null,
        share: null,
      };
      rooms.set(code, room);
      role = 'host';
      send(ws, { t: 'room', code, hostKey: room.hostKey });
      broadcastRoster(room);
      return;
    }

    if (m.t === 'join') {
      if (role) return;
      const room = rooms.get(String(m.code || '').toUpperCase());
      if (!room) {
        // Sentence case, and no invitation to retry a code that will never exist. Misses are
        // what room-code guessing looks like, so only misses count against the address.
        if (distinct && !allow(`miss:${address}`, FAILED_JOINS_PER_ADDRESS, FAILED_JOIN_REFILL_PER_SECOND)) {
          send(ws, { t: 'err', msg: 'Too many attempts. Wait a minute and try again.', reason: 'rate' });
          return;
        }
        send(ws, { t: 'err', msg: "That room isn't active right now.", reason: 'not-found' });
        return;
      }

      const wanted = guestName(room, m.name);
      if (room.banned.has(wanted.toLowerCase())) {
        send(ws, { t: 'kicked', msg: 'The host removed you from this room.' });
        setTimeout(() => ws.close(), 30);
        return;
      }

      const wantedKey = wanted.toLowerCase();
      const rejoin = [...room.guests.entries()].find(
        ([, guest]) => !guest.connected && guest.name.toLowerCase() === wantedKey,
      );

      if (!rejoin && room.guests.size >= MAX_GUESTS) {
        send(ws, { t: 'err', msg: 'This room is full.' });
        return;
      }

      let guest;
      if (rejoin) {
        const [oldWs, existing] = rejoin;
        if (existing.timer) clearTimeout(existing.timer);
        room.guests.delete(oldWs);
        existing.connected = true;
        existing.timer = null;
        guest = existing;
        room.guests.set(ws, guest);
      } else {
        guest = {
          id: `g${++room.guestSeq}`,
          name: wanted,
          joinedAt: Date.now(),
          connected: true,
          timer: null,
        };
        room.guests.set(ws, guest);
      }

      role = 'guest';
      code = String(m.code).toUpperCase();
      send(ws, { t: 'room', code, state: room.state, selfId: guest.id, selfName: guest.name });
      broadcastRoster(room);
      return;
    }

    if (m.t === 'state') {
      if (role !== 'host' || !code) return;
      const room = rooms.get(code);
      if (!room || room.host !== ws) return;
      room.state = { ...cleanState(m), at: Date.now() };
      for (const g of room.guests.keys()) send(g, room.state, true);
      return;
    }

    if (m.t === 'kick') {
      if (role !== 'host' || !code) return;
      const room = rooms.get(code);
      if (!room || room.host !== ws) return;
      const id = text(m.id, 40);
      const found = [...room.guests.entries()].find(([, guest]) => guest.id === id);
      if (!found) return;
      const [guestWs, guest] = found;
      if (guest.timer) clearTimeout(guest.timer);
      room.guests.delete(guestWs);
      if (room.banned.size >= MAX_BANNED) {
        const oldest = room.banned.values().next().value;
        if (oldest !== undefined) room.banned.delete(oldest);
      }
      room.banned.add(guest.name.toLowerCase());
      dropPendingFor(room, guestWs);
      send(guestWs, { t: 'kicked', msg: 'The host removed you from the room.' });
      setTimeout(() => guestWs.close(), 30);
      broadcastRoster(room);
      return;
    }

    // Guest requests: shaped by the server, always answered with req-result.
    if (m.t === 'req') {
      if (role !== 'guest' || !code) return;
      const room = rooms.get(code);
      if (!room) return;
      const rid = text(m.rid, 40) || undefined;
      const kind = m.kind;
      const requestedAt = Date.now();

      const deny = (reason, message) =>
        send(ws, { t: 'req-result', rid, ok: false, kind, reason, message });

      if (kind !== 'pause' && kind !== 'play' && kind !== 'movie') return;
      if (nowMono - lastRequestMono < REQUEST_GAP_MS) { deny('rate', 'One request every few seconds.'); return; }
      // While the host is away there is nobody to show the ask to; recording it would fill the
      // tray with asks that can never be answered.
      if (!room.host) { deny('busy', 'The host is reconnecting. Try again in a moment.'); return; }
      if (room.pending.size >= MAX_PENDING) { deny('busy', 'The host already has a full request tray.'); return; }
      const payload = cleanPayload(kind, m.payload);
      if (payload === null) { deny('bad', 'That request had nothing in it.'); return; }

      lastRequestMono = nowMono;
      // One guest asking twice for the same thing while the host has not answered is one ask.
      const duplicate = [...room.pending.entries()].find(([, entry]) =>
        entry.ws === ws && entry.kind === kind && nowMono - entry.mono < DUPLICATE_WINDOW_MS &&
        JSON.stringify(entry.payload?.title || '') === JSON.stringify(payload?.title || ''));
      if (duplicate) {
        send(ws, { t: 'req-result', id: duplicate[0], rid, ok: true, kind,
          message: 'The host already has that request.' });
        return;
      }
      const id = `r${++room.seq}`;
      room.pending.set(id, { ws, rid, kind, at: requestedAt, mono: nowMono, payload });
      const requester = room.guests.get(ws)?.name || undefined;
      send(room.host, { t: 'guest-req', id, code, kind, name: requester, payload, at: requestedAt });
      return;
    }

    if (m.t === 'resolve') {
      if (role !== 'host' || !code) return;
      const room = rooms.get(code);
      if (!room || room.host !== ws) return;
      const entry = room.pending.get(String(m.id || ''));
      if (!entry) return;
      room.pending.delete(String(m.id));
      send(entry.ws, {
        t: 'req-result',
        id: m.id,
        rid: entry.rid,
        ok: !!m.ok,
        kind: entry.kind,
        message: text(m.message, 160) || undefined,
      });
      return;
    }

    if (m.t === 'ping') send(ws, { t: 'pong' });
  });

  ws.on('close', () => {
    if (role === 'host' && code && rooms.has(code)) {
      const room = rooms.get(code);
      if (room.host !== ws) return;
      // Keep the room for a grace window: a phone that loses its socket for a moment (tunnel,
      // cell handoff, doze) must come back with the same code so the link people were given
      // keeps working. Guests see "reconnecting" instead of an ended screening.
      room.host = null;
      for (const g of room.guests.keys()) send(g, { t: 'err', msg: 'The host is reconnecting.', reason: 'host-away' });
      refusePending(room, 'The host is reconnecting. Ask again in a moment.');
      room.hostGrace = setTimeout(() => {
        room.hostGrace = null;
        const end = { t: 'state', playing: false, end: true, at: Date.now() };
        for (const g of room.guests.keys()) {
          send(g, end);
          // The client closes on the end frame; a stuck one must not hold its socket.
          setTimeout(() => g.close(), 1000).unref();
        }
        for (const [, guest] of room.guests) if (guest.timer) clearTimeout(guest.timer);
        // The file the host shared for its guests stops with the room.
        stopRoomShare(room);
        rooms.delete(code);
      }, HOST_GRACE_MS);
    } else if (role === 'guest' && code && rooms.has(code)) {
      const room = rooms.get(code);
      const guest = room.guests.get(ws);
      if (!guest) return;
      // A short grace keeps the row on the roster as "reconnecting" instead of blinking out on a
      // subway-tunnel drop. A real rejoin with the same name reattaches to this row.
      guest.connected = false;
      dropPendingFor(room, ws);
      guest.timer = setTimeout(() => {
        if (!guest.connected && room.guests.get(ws) === guest) {
          room.guests.delete(ws);
          broadcastRoster(room);
        }
      }, DROP_GRACE_MS);
      broadcastRoster(room);
    }
  });
});


// ========================================================================= engine
// "Use my computer" away from home. Nothing above this line depends on anything below; the
// room relay is exactly what it was. Below is the engine's HTTP API for phones (pairing,
// streams, media) and the engine socket the desktop app keeps open. The protocol is the header
// comment at the top of this file.

/** The only origin a browser may call the engine API from: the web app's. */
const ENGINE_ORIGIN = process.env.ENGINE_ORIGIN || 'https://tandem.axolet.com';
/** Where phones reach this relay from outside. Only media URLs are built on it. */
const ENGINE_PUBLIC_ORIGIN = (process.env.ENGINE_PUBLIC_ORIGIN || 'https://tandem.axolet.com').replace(/\/+$/, '');
/** A whole positive number from the environment, or the default. Tests shorten the waits. */
function tuned(name, fallback) {
  const value = Number(process.env[name]);
  return Number.isInteger(value) && value > 0 ? value : fallback;
}

const MAX_ENGINES = 1024;
/** Engine sockets open at once, hellos that never came included. */
const MAX_ENGINE_SOCKETS = 512;
const MAX_PHONES_PER_ENGINE = 16;
/** Phones this side ended and the computer may not have heard of yet. */
const MAX_TOMBSTONES = 64;
const MAX_STREAMS_PER_ENGINE = 4;
const MAX_STREAMS_PER_PHONE = 2;
const MAX_STREAMS_RELAY = 8;
/** File bytes travel in chunks of this size, asked for from the engine one read per chunk. */
const CHUNK_BYTES = 2 * 1024 * 1024;
const MAX_CHUNKS_PER_STREAM = 4;
/** Every chunk record on the relay, loading or loaded, together stay under this. */
const CHUNK_BUDGET_BYTES = 24 * 1024 * 1024;
/** Chunks asked for ahead of the one a viewer is reading. The first at once, the second once
 *  half of the current chunk is on its way. */
const READ_AHEAD_CHUNKS = 2;
/** One media response is written to the viewer in pieces of this size. */
const WRITE_SLICE_BYTES = 128 * 1024;
const MAX_READERS_PER_STREAM = 4;
/** Every guest of a room reads the same stream, a connection or two each. */
const MAX_ROOM_READERS = 16;
const MAX_READERS_RELAY = 24;
/** The relay's own id, in its stream table, for the stream a room's host shares. */
const ROOM_PHONE = 'room';
const ENGINE_BODY_BYTES = 8 * 1024;
/** File bytes in one data frame, and the most such frames one chunk may arrive in. */
const DATA_FRAME_BYTES = 64 * 1024;
const MAX_CHUNK_FRAMES = 1024;
/** The WebSocket server's ceiling for one frame: the data, the read id, and room to spare. */
const ENGINE_FRAME_BYTES = 80 * 1024;
/** File bytes an engine may send in a burst, and per second after that. */
const ENGINE_BURST_BYTES = 64 * 1024 * 1024;
const ENGINE_BYTES_PER_SECOND = 32 * 1024 * 1024;
const MAX_MAGNET_CHARS = 4096;
const MAX_FILENAME_CHARS = 255;
/** `engineUrl` in a host's state frame: a media address of this relay. */
const MAX_ENGINE_URL_CHARS = 512;
const MAX_MESSAGE_CHARS = 160;
const ENGINE_HELLO_TIMEOUT_MS = 10 * 1000;
const ENGINE_START_TIMEOUT_MS = tuned('ENGINE_START_TIMEOUT_MS', 5 * 60 * 1000);
/** The engine answers a status question in this time, or the relay answers for it. */
const ENGINE_STATUS_REPLY_MS = 1500;
/** A stream nobody reads or asks about for this long is stopped on the engine. */
const STREAM_IDLE_MS = tuned('ENGINE_IDLE_MS', 3 * 60 * 1000);
const ENGINE_SWEEP_MS = tuned('ENGINE_SWEEP_MS', 30 * 1000);
/** A media response nobody reads from for this long is closed; the player asks again. */
const MEDIA_IDLE_MS = 5 * 60 * 1000;
const CODE_MAX_TTL_SECONDS = 600;
const PAIR_MISS_WINDOW_MS = 60 * 1000;
const PAIR_MISSES_PER_ADDRESS = 5;
const PAIR_MISSES_RELAY_WIDE = 40;
const MAX_PAIR_MISS_KEYS = 10 * 1000;
/** A computer with no phones is forgotten this long after it goes away. */
const ENGINE_EMPTY_TTL_MS = 10 * 60 * 1000;
/** A computer that stays away this long is forgotten, phones or not. */
const ENGINE_TTL_MS = 90 * 24 * 60 * 60 * 1000;

const ENGINE_OFFLINE = 'Your computer is offline.';
const WRONG_CODE = 'That code is wrong or has expired.';
const TOO_MANY_CODES = 'Too many wrong codes. Wait a minute, then try again.';
const UNKNOWN_PHONE = 'This phone is no longer paired with the computer.';
const UNPAIRED = 'Pair this phone with your computer first.';
const TOO_MANY_STREAMS = 'Too many streams are open. Stop one and try again.';
const TOO_MANY_VIEWERS = 'Too many people are watching through the relay. Try again in a minute.';
const STREAM_ENDED = 'The stream ended. Play the source again.';
const NO_ROUTE = 'There is no such route on the relay.';
const NOT_YOUR_ROOM = 'This computer does not host that room.';
const START_TOO_LONG = 'The computer took too long to start the stream.';
const SHORT_READ = 'The computer sent less of the stream than it promised.';
const BAD_REQUEST = 'The request was not understood.';
const SEND_JSON = 'Send the request as JSON.';
const BODY_TOO_LARGE = 'The request was too large.';

// engine id -> {id, secretHash, name, session, address, phones:Map<phoneId, phone>, phoneSeq,
//               tombstones:Set<tokenHash>, code, streams:Map<streamId, stream>, lastSeen, createdAt}
const engines = new Map();
// sha256(token) -> { engineId, phoneId }
const phoneTokens = new Map();
// stream token -> stream. The token in the media URL is the only way in for a video element.
const mediaTokens = new Map();
// Every stream with a live record, starting or ready.
const openStreams = new Set();
// address or '*' -> { count, resetAt }: wrong pairing codes inside one window.
const pairMisses = new Map();
// Bytes of every chunk record, loading or loaded. Kept under CHUNK_BUDGET_BYTES.
let chunkBytesHeld = 0;
// Media responses being written right now.
let relayReaders = 0;
// Chunk loads waiting for room under the budget, first come first served.
const budgetWaiters = [];
// A counter for "least recently used": two touches in one millisecond must still order.
let useClock = 0;
const touch = () => ++useClock;

const sha256 = (value) => createHash('sha256').update(value).digest('hex');

function deferred() {
  let resolve;
  let reject;
  const promise = new Promise((yes, no) => { resolve = yes; reject = no; });
  return { promise, resolve, reject };
}

const engineSend = (engine, frame) => send(engine.session?.ws, frame);

/** The relay's own WebSocket server for engines: bigger frames than rooms, no other role. */
const engineWss = new WebSocketServer({
  noServer: true,
  maxPayload: ENGINE_FRAME_BYTES,
  perMessageDeflate: false,
});
engineWss.on('error', (error) => console.error('tandem sync: engine server error', error));

function nextRid(session) {
  session.rid = session.rid % 0xffffffff + 1;
  return session.rid;
}

function phoneSeqOf(phones) {
  let highest = 0;
  for (const id of phones.keys()) {
    const match = /^p(\d{1,12})$/.exec(id);
    if (match) highest = Math.max(highest, Number(match[1]));
  }
  return highest;
}

/** The phone list a computer sends with its hello, or null when it is not a list of phones. */
function cleanPhones(raw) {
  if (!Array.isArray(raw) || raw.length > MAX_PHONES_PER_ENGINE) return null;
  const phones = new Map();
  for (const entry of raw) {
    if (!entry || typeof entry !== 'object' || Array.isArray(entry)) return null;
    const id = typeof entry.id === 'string' && /^[a-z0-9]{1,32}$/.test(entry.id) ? entry.id : '';
    const tokenHash = typeof entry.tokenHash === 'string' && /^[0-9a-f]{64}$/.test(entry.tokenHash) ? entry.tokenHash : '';
    if (!id || !tokenHash || phones.has(id)) return null;
    phones.set(id, {
      tokenHash,
      name: cleanName(entry.name, 'Phone'),
      pairedAt: Number.isFinite(entry.pairedAt) && entry.pairedAt >= 0 ? Math.floor(entry.pairedAt) : Date.now(),
    });
  }
  return phones;
}

function trackPhones(engine) {
  for (const [phoneId, phone] of engine.phones) phoneTokens.set(phone.tokenHash, { engineId: engine.id, phoneId });
}

function untrackPhones(engine) {
  for (const [, phone] of engine.phones) {
    const entry = phoneTokens.get(phone.tokenHash);
    if (entry && entry.engineId === engine.id) phoneTokens.delete(phone.tokenHash);
  }
}

function removePhone(engine, phoneId) {
  const phone = engine.phones.get(phoneId);
  if (!phone) return null;
  engine.phones.delete(phoneId);
  const entry = phoneTokens.get(phone.tokenHash);
  if (entry && entry.engineId === engine.id && entry.phoneId === phoneId) phoneTokens.delete(phone.tokenHash);
  return phone;
}

function forgetEngine(engine) {
  for (const stream of [...engine.streams.values()]) dropStream(stream, ENGINE_OFFLINE);
  untrackPhones(engine);
  engines.delete(engine.id);
}

/** Engines that went away and left nothing, or stayed away for good, are forgotten. */
function sweepEngines(now) {
  for (const engine of [...engines.values()]) {
    // A computer that is connected is never forgotten, however long it stays.
    if (engine.session) continue;
    const away = now - engine.lastSeen;
    if ((engine.phones.size === 0 && away > ENGINE_EMPTY_TTL_MS) || away > ENGINE_TTL_MS) forgetEngine(engine);
  }
}

/**
 * Room for one more computer: the one that has been away the longest goes, so a table full
 * of registrations can never keep a real computer out. False while every engine is connected.
 */
function evictIdleEngine() {
  let oldest = null;
  for (const engine of engines.values()) {
    if (!engine.session && (!oldest || engine.lastSeen < oldest.lastSeen)) oldest = engine;
  }
  if (!oldest) return false;
  forgetEngine(oldest);
  return true;
}

/**
 * A socket that is gone, or going, takes its engine offline and ends what it was reading. Runs
 * at once when the relay closes a socket, so nothing pairs or starts against a dying one.
 */
function detachEngine(session) {
  clearTimeout(session.helloTimer);
  session.helloTimer = null;
  const engine = session.engine;
  session.engine = null;
  session.authenticated = false;
  for (const waiting of session.states.values()) {
    clearTimeout(waiting.timer);
    waiting.resolve({ error: ENGINE_OFFLINE });
  }
  session.states.clear();
  session.reads.clear();
  if (!engine || engine.session !== session) return;
  engine.session = null;
  engine.code = null;
  engine.lastSeen = Date.now();
  for (const stream of [...engine.streams.values()]) dropStream(stream, ENGINE_OFFLINE);
}

/** Ends an engine socket: a close frame, then a hard end in case it never answers. */
function closeEngine(session, code, reason) {
  if (session.closed) return;
  session.closed = true;
  detachEngine(session);
  try { session.ws.close(code, reason); } catch { try { session.ws.terminate(); } catch { /* already gone */ } }
  setTimeout(() => { try { session.ws.terminate(); } catch { /* already gone */ } }, 5000).unref();
}

/**
 * The first frame. An unknown id registers; a known id must prove the same secret. The
 * computer's phone list replaces the relay's, and the new socket takes over from an older one.
 */
function engineHello(session, frame) {
  const id = typeof frame.id === 'string' && /^[0-9a-f]{32}$/.test(frame.id) ? frame.id : '';
  const secret = typeof frame.secret === 'string' && frame.secret.length >= 32 && frame.secret.length <= 256
    && /^[\x21-\x7e]+$/.test(frame.secret) ? frame.secret : '';
  const phones = cleanPhones(frame.phones);
  if (!id || !secret || !phones) { closeEngine(session, 1008, 'Bad hello'); return; }
  const proof = sha256(secret);
  let engine = engines.get(id);
  const reminded = [];
  if (!engine) {
    if (session.distinct && !allow(`engine-new:${session.address}`, 6, 1 / 600)) {
      closeEngine(session, 1008, 'Too many new engines');
      return;
    }
    if (engines.size >= MAX_ENGINES) sweepEngines(Date.now());
    if (engines.size >= MAX_ENGINES) evictIdleEngine();
    if (engines.size >= MAX_ENGINES) { closeEngine(session, 1013, 'The relay is full'); return; }
    engine = {
      id,
      secretHash: proof,
      name: cleanName(frame.name, 'Computer'),
      session: null,
      address: session.address,
      phones,
      phoneSeq: phoneSeqOf(phones),
      tombstones: new Set(),
      code: null,
      streams: new Map(),
      lastSeen: Date.now(),
      createdAt: Date.now(),
    };
    engines.set(id, engine);
    trackPhones(engine);
  } else {
    if (!sameSecret(engine.secretHash, proof)) {
      // A wrong secret never says whether the id exists.
      if (session.distinct && !allow(`engine-auth:${session.address}`, 5, 1 / 12)) {
        closeEngine(session, 1008, 'Too many attempts');
        return;
      }
      closeEngine(session, 1008, 'Bad hello');
      return;
    }
    if (typeof frame.name === 'string') engine.name = cleanName(frame.name, engine.name);
    // The computer says which phones it keeps; the relay follows, except for a phone this side
    // ended while the computer could not be told. That one is reminded of below.
    const listed = new Set();
    for (const [phoneId, phone] of [...phones]) {
      if (engine.tombstones.has(phone.tokenHash)) {
        phones.delete(phoneId);
        reminded.push(phoneId);
      } else {
        listed.add(phone.tokenHash);
      }
    }
    // A tombstone stays until the computer's list no longer has the phone.
    for (const hash of engine.tombstones) if (!listed.has(hash)) engine.tombstones.delete(hash);
    untrackPhones(engine);
    engine.phones = phones;
    engine.phoneSeq = Math.max(engine.phoneSeq, phoneSeqOf(phones));
    trackPhones(engine);
    // Streams belonged to the old socket's reads.
    for (const stream of [...engine.streams.values()]) dropStream(stream, ENGINE_OFFLINE);
  }
  const previous = engine.session;
  if (previous && previous !== session) {
    previous.closed = true;
    detachEngine(previous);
    try { previous.ws.terminate(); } catch { /* already gone */ }
  }
  engine.session = session;
  engine.address = session.address;
  engine.lastSeen = Date.now();
  // A code outlived its socket only on the computer; it sends the code again after this.
  engine.code = null;
  session.engine = engine;
  session.authenticated = true;
  clearTimeout(session.helloTimer);
  session.helloTimer = null;
  send(session.ws, { t: 'engine.ready' });
  for (const phoneId of reminded) send(session.ws, { t: 'phone.forgotten', id: phoneId });
}

/** A socket that is gone takes the engine offline and ends what it was reading. */
function engineClosed(session) {
  if (session.closed) return;
  session.closed = true;
  detachEngine(session);
}

// ------------------------------------------------------------- the phone's API

const BEARER = /^Bearer ([A-Za-z0-9_-]{43})$/;

/** `none`: no token was sent; `unknown`: a token this relay never issued or no longer keeps. */
function phoneFrom(request) {
  const header = request.headers.authorization;
  if (header === undefined) return { none: true };
  const match = BEARER.exec(Array.isArray(header) ? header[0] : String(header));
  if (!match) return { unknown: true };
  const entry = phoneTokens.get(sha256(match[1]));
  const engine = entry ? engines.get(entry.engineId) : undefined;
  const phone = engine ? engine.phones.get(entry.phoneId) : undefined;
  if (!engine || !phone) return { unknown: true };
  return { engine, phoneId: entry.phoneId, phone };
}

function engineJson(res, status, value) {
  const body = JSON.stringify(value);
  res.writeHead(status, {
    'content-type': 'application/json; charset=utf-8',
    'content-length': Buffer.byteLength(body),
    'cache-control': 'no-store',
  });
  res.end(body);
}

/**
 * Reads a JSON object of at most `limit` bytes into `value`. Answers the request itself, with
 * `failed` true, when the body is too large, is not JSON, or is not an object.
 */
function readJsonBody(request, res, limit) {
  return new Promise((resolve) => {
    const result = { failed: true, value: undefined };
    const chunks = [];
    let size = 0;
    const finish = () => {
      request.removeListener('data', onData);
      request.removeListener('end', onEnd);
      request.removeListener('error', finish);
      request.removeListener('aborted', finish);
      resolve(result);
    };
    const refuse = (status, message) => {
      res.setHeader('connection', 'close');
      engineJson(res, status, { message });
      // The rest of the body is not read; the connection goes with the answer.
      request.resume();
      finish();
    };
    const onData = (chunk) => {
      size += chunk.length;
      if (size > limit) {
        request.pause();
        refuse(413, BODY_TOO_LARGE);
        return;
      }
      chunks.push(chunk);
    };
    const onEnd = () => {
      let parsed;
      try { parsed = JSON.parse(Buffer.concat(chunks).toString('utf8')); } catch { parsed = undefined; }
      if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) { refuse(400, BAD_REQUEST); return; }
      result.failed = false;
      result.value = parsed;
      finish();
    };
    const declared = Number(request.headers['content-length']);
    if (Number.isFinite(declared) && declared > limit) { refuse(413, BODY_TOO_LARGE); return; }
    if (!/^application\/json\b/i.test(String(request.headers['content-type'] || ''))) { refuse(415, SEND_JSON); return; }
    request.on('data', onData);
    request.on('end', onEnd);
    request.on('error', finish);
    request.on('aborted', finish);
  });
}

function pairingLocked(key) {
  const window = pairMisses.get(key);
  return Boolean(window && Date.now() < window.resetAt
    && window.count >= (key === '*' ? PAIR_MISSES_RELAY_WIDE : PAIR_MISSES_PER_ADDRESS));
}

function notePairMiss(key) {
  const now = Date.now();
  let window = pairMisses.get(key);
  if (!window || now >= window.resetAt) {
    if (pairMisses.size >= MAX_PAIR_MISS_KEYS) {
      for (const [other, entry] of pairMisses) if (now >= entry.resetAt) pairMisses.delete(other);
      // The relay-wide window is the last to go.
      for (const other of pairMisses.keys()) {
        if (pairMisses.size < MAX_PAIR_MISS_KEYS) break;
        if (other !== '*') pairMisses.delete(other);
      }
    }
    window = { count: 0, resetAt: now + PAIR_MISS_WINDOW_MS };
    pairMisses.set(key, window);
  }
  window.count += 1;
}

/** `POST /engine/pair`: the code Settings shows becomes a token, once. */
function pairPhone(request, res, body) {
  const code = typeof body.code === 'string' ? body.code.trim() : '';
  if (!/^\d{6}$/.test(code)) { engineJson(res, 400, { message: WRONG_CODE }); return; }
  const client = clientInfo(request);
  const key = client.distinct ? client.address : '';
  if (pairingLocked(key) || pairingLocked('*')) { engineJson(res, 429, { message: TOO_MANY_CODES }); return; }
  const now = Date.now();
  let engine = null;
  // Six digits cannot carry an engine id: every computer's code is looked at, first match wins.
  for (const candidate of engines.values()) {
    if (candidate.session && candidate.code && candidate.code.expiresAt > now
      && candidate.phones.size < MAX_PHONES_PER_ENGINE && sameSecret(candidate.code.digits, code)) {
      engine = candidate;
      break;
    }
  }
  if (!engine) {
    notePairMiss(key);
    notePairMiss('*');
    engineJson(res, 400, { message: WRONG_CODE });
    return;
  }
  engine.code = null;
  pairMisses.delete(key);
  const token = randomBytes(32).toString('base64url');
  const tokenHash = sha256(token);
  const phoneId = `p${++engine.phoneSeq}`;
  const phone = { tokenHash, name: cleanName(body.name, 'Phone'), pairedAt: now };
  engine.phones.set(phoneId, phone);
  phoneTokens.set(tokenHash, { engineId: engine.id, phoneId });
  engineSend(engine, { t: 'phone.paired', phone: { id: phoneId, ...phone } });
  engineJson(res, 200, { token, engine: { name: engine.name } });
}

/** Removes a phone and ends its streams; with `tellEngine`, the computer forgets it too. */
function forgetPhone(engine, phoneId, tellEngine) {
  const phone = removePhone(engine, phoneId);
  if (!phone) return;
  for (const stream of [...engine.streams.values()]) {
    if (stream.phoneId === phoneId) stopStream(stream);
  }
  // Kept until the computer's own list no longer has it: a phone ended here while the computer
  // was away must not come back with the computer's next hello.
  engine.tombstones.add(phone.tokenHash);
  if (engine.tombstones.size > MAX_TOMBSTONES) engine.tombstones.delete(engine.tombstones.values().next().value);
  if (tellEngine) engineSend(engine, { t: 'phone.forgotten', id: phoneId });
}

function newStream(engine, phoneId) {
  const start = deferred();
  // A room's share is answered on its own frame, so nobody awaits this one; a start dropped
  // before its answer must not become a rejection nobody handles.
  start.promise.catch(() => {});
  return {
    id: randomBytes(16).toString('hex'),
    token: randomBytes(16).toString('hex'),
    engine,
    phoneId,
    state: 'starting',
    size: 0,
    mime: 'application/octet-stream',
    fileIdx: null,
    start,
    ask: null,
    chunks: new Map(),
    readers: new Set(),
    lastActivity: Date.now(),
    closed: false,
    /** The room a shared stream belongs to, and the host's own id for its request. */
    room: null,
    rid: '',
  };
}

/** `POST /engine/streams`: asks the engine, and answers once it says the file is ready. */
function startStream(res, phone, body) {
  const engine = phone.engine;
  if (!engine.session) { engineJson(res, 503, { message: ENGINE_OFFLINE }); return; }
  if (typeof body.magnet !== 'string' || !body.magnet.trim() || body.magnet.length > MAX_MAGNET_CHARS) {
    engineJson(res, 400, { message: 'That source has an invalid info hash.' });
    return;
  }
  const fileIdx = Number.isInteger(body.fileIdx) && body.fileIdx >= 0 && body.fileIdx <= 1_000_000 ? body.fileIdx : null;
  const filename = typeof body.filename === 'string' && body.filename.trim()
    ? body.filename.slice(0, MAX_FILENAME_CHARS) : null;
  // A start in flight holds its place: the record exists from here until the stream ends.
  let mine = 0;
  for (const stream of engine.streams.values()) if (stream.phoneId === phone.phoneId) mine += 1;
  if (openStreams.size >= MAX_STREAMS_RELAY) { engineJson(res, 429, { message: TOO_MANY_VIEWERS }); return; }
  if (engine.streams.size >= MAX_STREAMS_PER_ENGINE || mine >= MAX_STREAMS_PER_PHONE) {
    engineJson(res, 429, { message: TOO_MANY_STREAMS });
    return;
  }
  const stream = newStream(engine, phone.phoneId);
  engine.streams.set(stream.id, stream);
  mediaTokens.set(stream.token, stream);
  openStreams.add(stream);
  let gone = false;
  res.on('close', () => {
    if (res.writableEnded) return;
    gone = true;
    // The phone left before it could be told: nothing will ever read this stream.
    stopStream(stream);
  });
  const timer = setTimeout(() => {
    if (stream.state !== 'starting') return;
    stream.start.reject({ status: 504, message: START_TOO_LONG });
    stopStream(stream);
  }, ENGINE_START_TIMEOUT_MS);
  timer.unref();
  // `phone` is the relay's id of the asking phone: the engine counts two streams per phone.
  engineSend(engine, { t: 'stream.start', id: stream.id, phone: phone.phoneId, magnet: body.magnet, fileIdx, filename });
  return stream.start.promise.then(
    (answer) => {
      clearTimeout(timer);
      // Ready, but the phone was already gone.
      if (gone) { stopStream(stream); return; }
      engineJson(res, 201, answer);
    },
    (failure) => {
      clearTimeout(timer);
      if (!gone) engineJson(res, failure.status, { message: failure.message });
    },
  );
}

function browserFields(value) {
  const fields = {};
  if (typeof value.indexAtEnd === 'boolean') fields.indexAtEnd = value.indexAtEnd;
  if (typeof value.browserPlayable === 'boolean') fields.browserPlayable = value.browserPlayable;
  return fields;
}

function readyStatus(stream) {
  // A missed poll cannot tell us that a pending download has reached 100%.
  if (stream.browser?.indexAtEnd) {
    return stream.lastStatus ?? { phase: 'ready', progress: 0, peers: 0, downloadBytesPerSecond: 0, ...stream.browser };
  }
  return {
    ...stream.browser,
    phase: 'ready',
    progress: 1,
    verifiedPrefixBytes: stream.size,
    verifiedBytes: stream.size,
    downloadBytesPerSecond: 0,
    peers: 0,
  };
}

/** The engine's answer to a status question, cut to what a player reads. */
function cleanStatus(raw, stream) {
  if (!raw || typeof raw !== 'object') return readyStatus(stream);
  const count = (value) => (Number.isFinite(value) && value >= 0 ? value : 0);
  const status = {
    ...stream.browser,
    ...browserFields(raw),
    phase: ['metadata', 'ready', 'paused', 'error'].includes(raw.phase) ? raw.phase : 'ready',
    progress: Math.min(1, count(raw.progress)),
    verifiedPrefixBytes: count(raw.verifiedPrefixBytes),
    verifiedBytes: count(raw.verifiedBytes),
    downloadBytesPerSecond: count(raw.downloadBytesPerSecond),
    peers: Math.floor(count(raw.peers)),
  };
  if (typeof raw.message === 'string' && raw.message) status.message = raw.message.slice(0, MAX_MESSAGE_CHARS);
  stream.lastStatus = status;
  return status;
}

/**
 * Asks the engine how its torrent is doing; inside the time, or the relay answers instead.
 * One question at a time per stream: every poll that arrives meanwhile shares the answer.
 */
function askEngineStatus(session, stream) {
  if (stream.ask) return stream.ask;
  stream.ask = new Promise((resolve) => {
    const rid = nextRid(session);
    const timer = setTimeout(() => {
      session.states.delete(rid);
      resolve({ status: readyStatus(stream) });
    }, ENGINE_STATUS_REPLY_MS);
    session.states.set(rid, { resolve, timer, stream });
    send(session.ws, { t: 'stream.status', id: stream.id, rid });
  }).finally(() => { stream.ask = null; });
  return stream.ask;
}

/** `GET /engine/streams/{id}`: the player asks once a second; asking keeps the stream alive. */
function streamStatus(res, phone, id) {
  const engine = phone.engine;
  const stream = engine.streams.get(id);
  if (!stream || stream.phoneId !== phone.phoneId || !engine.session) {
    engineJson(res, engine.session ? 404 : 410, { message: engine.session ? STREAM_ENDED : ENGINE_OFFLINE });
    return;
  }
  stream.lastActivity = Date.now();
  return askEngineStatus(engine.session, stream).then((answer) => {
    if (stream.closed) { engineJson(res, 410, { message: ENGINE_OFFLINE }); return; }
    if (answer.error) {
      // The engine lost the torrent; the phone is told to play the source again.
      stopStream(stream);
      engineJson(res, 410, { message: answer.error });
      return;
    }
    engineJson(res, 200, { status: answer.status });
  });
}

/** `GET|HEAD /engine/{token}/media`: one byte range, read from the engine chunk by chunk. */
async function serveMedia(request, res, token) {
  const stream = mediaTokens.get(token);
  if (!stream) { engineJson(res, 404, { message: STREAM_ENDED }); return; }
  const range = request.headers.range === undefined ? null : byteRange(request.headers.range, stream.size);
  if (request.headers.range !== undefined && !range) {
    res.writeHead(416, { 'content-range': `bytes */${stream.size}` });
    res.end();
    return;
  }
  const mostReaders = stream.phoneId === ROOM_PHONE ? MAX_ROOM_READERS : MAX_READERS_PER_STREAM;
  if (stream.readers.size >= mostReaders || relayReaders >= MAX_READERS_RELAY) {
    engineJson(res, 503, { message: TOO_MANY_VIEWERS });
    return;
  }
  stream.lastActivity = Date.now();
  const start = range ? range.start : 0;
  const end = range ? range.end : stream.size - 1;
  const length = stream.size === 0 ? 0 : end - start + 1;
  const headers = {
    'content-type': stream.mime,
    'content-length': length,
    'accept-ranges': 'bytes',
    'cache-control': 'no-store',
    'x-content-type-options': 'nosniff',
  };
  if (range) {
    headers['content-range'] = `bytes ${start}-${end}/${stream.size}`;
    res.writeHead(206, headers);
  } else {
    res.writeHead(200, headers);
  }
  if (request.method === 'HEAD' || length === 0) { res.end(); return; }
  relayReaders += 1;
  stream.readers.add(res);
  let idle;
  const keepAlive = () => {
    clearTimeout(idle);
    // Written to a moment ago: watched, so neither closed nor idle.
    stream.lastActivity = Date.now();
    // A response nobody reads from is closed; the player asks again from where it is.
    idle = setTimeout(() => res.destroy(), MEDIA_IDLE_MS);
    idle.unref();
  };
  const done = () => {
    clearTimeout(idle);
    if (stream.readers.delete(res)) relayReaders -= 1;
  };
  let gone = false;
  // Ends when the viewer goes away, so a wait for a chunk never outlives its response.
  const whenGone = new Promise((resolve) => {
    res.on('close', () => { gone = true; done(); resolve(); });
    res.on('error', () => { gone = true; done(); resolve(); });
  });
  keepAlive();
  try {
    const first = chunkIndex(stream, start);
    const last = chunkIndex(stream, end);
    for (let index = first; index <= last; index++) {
      if (gone || stream.closed) return;
      // The next chunk loads while this one is written, so a viewer never waits for a round
      // trip between two chunks; it is only asked for once the viewer is here.
      for (let ahead = 1; ahead < READ_AHEAD_CHUNKS && index + ahead <= last; ahead++) loadChunk(stream, index + ahead);
      const chunk = requestChunk(stream, index);
      if (!chunk) { res.destroy(); return; }
      chunk.waiters += 1;
      try {
        await Promise.race([chunk.done.promise, whenGone]);
      } catch {
        // The chunk could not be read: the engine went away, or stalled, or the stream stopped.
        if (!gone) res.destroy();
        return;
      } finally {
        releaseWait(chunk);
      }
      if (gone || stream.closed) return;
      chunk.pins += 1;
      chunk.lastUse = touch();
      const from = Math.max(start, chunk.start) - chunk.start;
      const to = Math.min(end + 1, chunk.start + chunk.length) - chunk.start;
      try {
        // The chunk after that waits until half of this one is on its way: read-ahead stays
        // within a chunk of what the viewer is actually being given.
        const middle = from + (to - from) / 2;
        await writeSlice(res, chunk.buffer, from, Math.ceil(middle), keepAlive);
        if (!gone && !stream.closed && index + 1 <= last) loadChunk(stream, index + 1);
        await writeSlice(res, chunk.buffer, Math.ceil(middle), to, keepAlive);
      } finally {
        chunk.pins -= 1;
        chunk.lastUse = touch();
        if (chunk.pins === 0) releaseBudget();
      }
    }
    if (!gone) res.end();
  } catch {
    // Cut short rather than ended cleanly: a short body is an error to a video element, which
    // then asks again or gives up with a sentence, where a clean end would look like a whole file.
    res.destroy();
  }
}

/** Waits until the socket has room again. Ends at once if the viewer went away. */
function drained(res) {
  return new Promise((resolve) => {
    const done = () => {
      res.removeListener('drain', done);
      res.removeListener('close', done);
      res.removeListener('error', done);
      resolve();
    };
    res.on('drain', done);
    res.on('close', done);
    res.on('error', done);
  });
}

/** Writes bytes `from` (inclusive) to `to` (exclusive) of a chunk, as fast as the viewer reads. */
async function writeSlice(res, buffer, from, to, keepAlive) {
  for (let at = from; at < to; at += WRITE_SLICE_BYTES) {
    if (res.destroyed) return;
    const room = res.write(buffer.subarray(at, Math.min(to, at + WRITE_SLICE_BYTES)));
    keepAlive();
    if (!room) {
      await drained(res);
      if (res.destroyed) return;
    }
  }
}

/** A single `bytes=` range against a file of `size`, or null when it cannot be satisfied. */
function byteRange(header, size) {
  const match = /^bytes=(\d*)-(\d*)$/.exec(String(header).trim());
  if (!match || size === 0 || (match[1] === '' && match[2] === '')) return null;
  let start;
  let end;
  if (match[1] === '') {
    const suffix = Number(match[2]);
    if (suffix === 0) return null;
    start = Math.max(0, size - suffix);
    end = size - 1;
  } else {
    start = Number(match[1]);
    end = match[2] === '' ? size - 1 : Math.min(Number(match[2]), size - 1);
  }
  if (!Number.isSafeInteger(start) || !Number.isSafeInteger(end) || start > end || start >= size) return null;
  return { start, end };
}

async function engineRoute(request, res, pathname) {
  const method = request.method;
  const media = /^\/engine\/([0-9a-f]{32})\/media$/.exec(pathname);
  if (media) {
    if (method !== 'GET' && method !== 'HEAD') { engineJson(res, 405, { message: NO_ROUTE }); return; }
    return serveMedia(request, res, media[1]);
  }
  if (pathname === '/engine/pair') {
    if (method === 'POST') {
      const body = await readJsonBody(request, res, ENGINE_BODY_BYTES);
      if (!body.failed) pairPhone(request, res, body.value);
      return undefined;
    }
    if (method === 'DELETE') {
      const phone = phoneFrom(request);
      if (phone.none) { engineJson(res, 401, { message: UNPAIRED }); return; }
      if (!phone.unknown) forgetPhone(phone.engine, phone.phoneId, true);
      res.writeHead(204);
      return res.end();
    }
    return engineJson(res, 405, { message: NO_ROUTE });
  }
  if (pathname === '/engine/status') {
    if (method !== 'GET') { engineJson(res, 405, { message: NO_ROUTE }); return; }
    const phone = phoneFrom(request);
    if (phone.none) { engineJson(res, 200, { paired: false, engine: null }); return; }
    if (phone.unknown) { engineJson(res, 401, { message: UNKNOWN_PHONE }); return; }
    return engineJson(res, 200, { paired: true, engine: { name: phone.engine.name, online: Boolean(phone.engine.session) } });
  }
  const stream = /^\/engine\/streams\/([0-9a-f]{32})$/.exec(pathname);
  if (pathname === '/engine/streams' || stream) {
    const phone = phoneFrom(request);
    if (phone.none) { engineJson(res, 401, { message: UNPAIRED }); return; }
    if (phone.unknown) { engineJson(res, 401, { message: UNKNOWN_PHONE }); return; }
    if (stream) {
      if (method === 'GET') return streamStatus(res, phone, stream[1]);
      if (method === 'DELETE') {
        const open = phone.engine.streams.get(stream[1]);
        if (open && open.phoneId === phone.phoneId) stopStream(open);
        res.writeHead(204);
        return res.end();
      }
      return engineJson(res, 405, { message: NO_ROUTE });
    }
    if (method !== 'POST') { engineJson(res, 405, { message: NO_ROUTE }); return; }
    const body = await readJsonBody(request, res, ENGINE_BODY_BYTES);
    if (body.failed) return undefined;
    return startStream(res, phone, body.value);
  }
  return engineJson(res, 404, { message: NO_ROUTE });
}

/** Every HTTP request under /engine: one origin, small bodies, JSON answers. */
async function handleEngineHttp(request, res, pathname) {
  const origin = request.headers.origin;
  // The answer differs by origin, so a cache must key on it.
  res.setHeader('vary', 'Origin');
  if (origin !== undefined && origin !== ENGINE_ORIGIN) { res.writeHead(403); res.end(); return; }
  if (origin !== undefined) res.setHeader('access-control-allow-origin', ENGINE_ORIGIN);
  if (request.method === 'OPTIONS') {
    const asked = String(request.headers['access-control-request-method'] || '');
    if (origin !== undefined && ['GET', 'POST', 'DELETE'].includes(asked)) {
      res.writeHead(204, {
        'access-control-allow-methods': 'GET, POST, DELETE',
        'access-control-allow-headers': 'Authorization, Content-Type',
        'access-control-max-age': '600',
      });
    } else {
      res.writeHead(204);
    }
    res.end();
    return;
  }
  try {
    await engineRoute(request, res, pathname);
  } catch (error) {
    // The error's name only: a message could carry a path or a token.
    console.error('tandem sync: engine request failed', error instanceof Error ? error.name : 'Error');
    // A failure in one request must not take the relay down; the phone sees a server error.
    if (!res.headersSent) engineJson(res, 500, { message: 'The relay could not answer that.' });
    else res.destroy();
  }
}

// ------------------------------------------------------------ chunks, streams

// Divide the prefix into ordinary chunks, then start a separate chunk exactly at
// the priority tail. Only the chunk immediately before the tail can be short.
function chunkIndex(stream, offset) {
  return offset >= stream.tailStart ? Math.ceil(stream.tailStart / CHUNK_BYTES) : Math.floor(offset / CHUNK_BYTES);
}

/**
 * The chunk containing the requested file bytes. Asked for once, shared by
 * every reader of that range, and kept until its room is needed elsewhere. Its bytes are one
 * buffer of the chunk's size, whatever frame sizes the engine sends, so the relay's memory for
 * a stream is its chunk records and nothing else.
 */
function requestChunk(stream, index) {
  let chunk = stream.chunks.get(index);
  if (chunk) {
    chunk.ahead = false;
    chunk.lastUse = touch();
    return chunk;
  }
  const start = Math.min(index * CHUNK_BYTES, stream.tailStart);
  if (start >= stream.size) return null;
  const end = start === stream.tailStart ? stream.size : Math.min(start + CHUNK_BYTES, stream.tailStart);
  chunk = {
    stream,
    index,
    start,
    length: end - start,
    buffer: null,
    size: 0,
    frames: 0,
    state: 'loading',
    pins: 0,
    reserved: false,
    waiters: 0,
    ahead: false,
    lastUse: touch(),
    session: null,
    rid: 0,
    done: deferred(),
  };
  // A read-ahead chunk's answer is awaited by nobody until a reader comes; a failure must
  // not become an unhandled rejection in the meantime.
  chunk.done.promise.catch(() => {});
  stream.chunks.set(index, chunk);
  beginChunk(chunk);
  return chunk;
}

/** Asks for a chunk ahead of the viewer. It is dropped if nobody comes to read it. */
function loadChunk(stream, index) {
  const chunk = requestChunk(stream, index);
  if (chunk) chunk.ahead = true;
}

function beginChunk(chunk) {
  if (chunk.state !== 'loading' || chunk.stream.closed) return;
  // Read-ahead that nobody is waiting for any more takes no turn.
  if (chunk.ahead && chunk.waiters === 0 && chunk.stream.readers.size === 0) { abandonChunk(chunk); return; }
  const session = chunk.stream.engine.session;
  if (!session) { chunkFailed(chunk, ENGINE_OFFLINE); return; }
  // No room under the budget yet: first in line when a chunk is released.
  if (!reserveChunk(chunk)) { budgetWaiters.push(() => beginChunk(chunk)); return; }
  chunk.session = session;
  chunk.rid = nextRid(session);
  session.reads.set(chunk.rid, chunk);
  chunk.buffer = Buffer.allocUnsafe(chunk.length);
  send(session.ws, {
    t: 'stream.read', id: chunk.stream.id, offset: chunk.start, length: chunk.length, rid: chunk.rid,
  });
}

/** A reader stops waiting for a chunk that has not started loading: it takes no room and no turn. */
function releaseWait(chunk) {
  chunk.waiters -= 1;
  if (chunk.waiters <= 0 && !chunk.reserved) abandonChunk(chunk);
}

function abandonChunk(chunk) {
  const stream = chunk.stream;
  if (stream.chunks.get(chunk.index) === chunk) stream.chunks.delete(chunk.index);
  chunk.state = 'abandoned';
}

/**
 * The least recently used chunk that may be dropped, other than `except`: one loaded that no
 * response is reading from, or one not yet loading that nobody waits for. Null when there is none.
 */
function oldestChunk(chunks, except) {
  let oldest = null;
  for (const chunk of chunks) {
    if (chunk === except) continue;
    const free = (chunk.state === 'ready' && chunk.pins === 0)
      || (chunk.state === 'loading' && !chunk.reserved && chunk.waiters === 0);
    if (free && (!oldest || chunk.lastUse < oldest.lastUse)) oldest = chunk;
  }
  return oldest;
}

function evictChunk(chunk) {
  const stream = chunk.stream;
  if (stream.chunks.get(chunk.index) === chunk) stream.chunks.delete(chunk.index);
  if (chunk.reserved) chunkBytesHeld -= chunk.length;
  chunk.reserved = false;
  chunk.buffer = null;
  chunk.state = 'evicted';
  releaseBudget();
}

/**
 * Makes room for a chunk under the per-stream cap and the relay-wide budget: the stream's own
 * oldest chunk goes first, then the relay's. False when every chunk is being read from.
 */
function reserveChunk(chunk) {
  const stream = chunk.stream;
  // The new chunk is already counted, so the cap is four with it.
  while (stream.chunks.size > MAX_CHUNKS_PER_STREAM) {
    const victim = oldestChunk(stream.chunks.values(), chunk);
    if (!victim) return false;
    evictChunk(victim);
  }
  while (chunkBytesHeld + chunk.length > CHUNK_BUDGET_BYTES) {
    let victim = null;
    for (const other of openStreams) {
      if (other === stream) continue;
      const candidate = oldestChunk(other.chunks.values());
      if (candidate && (!victim || candidate.lastUse < victim.lastUse)) victim = candidate;
    }
    if (!victim) return false;
    evictChunk(victim);
  }
  chunkBytesHeld += chunk.length;
  chunk.reserved = true;
  return true;
}

let budgetPending = false;

/** Runs the chunk loads waiting for room, outside the call that freed it. */
function releaseBudget() {
  if (budgetWaiters.length === 0 || budgetPending) return;
  budgetPending = true;
  setImmediate(() => {
    budgetPending = false;
    const waiting = budgetWaiters.splice(0);
    for (const retry of waiting) retry();
  }).unref();
}

function chunkFailed(chunk, message) {
  if (chunk.session && chunk.rid) chunk.session.reads.delete(chunk.rid);
  const stream = chunk.stream;
  if (stream.chunks.get(chunk.index) === chunk) stream.chunks.delete(chunk.index);
  if (chunk.reserved) chunkBytesHeld -= chunk.length;
  chunk.reserved = false;
  chunk.buffer = null;
  chunk.state = 'failed';
  chunk.done.reject(new Error(message));
  releaseBudget();
}

function chunkReady(chunk) {
  if (chunk.session) chunk.session.reads.delete(chunk.rid);
  chunk.stream.lastActivity = Date.now();
  if (chunk.size !== chunk.length) { chunkFailed(chunk, SHORT_READ); return; }
  chunk.state = 'ready';
  chunk.done.resolve(chunk);
}

/** Ends a stream everywhere: its readers, its chunks, its answer to a start still pending. */
function dropStream(stream, message) {
  if (stream.closed) return;
  stream.closed = true;
  const engine = stream.engine;
  if (engine.streams.get(stream.id) === stream) engine.streams.delete(stream.id);
  if (mediaTokens.get(stream.token) === stream) mediaTokens.delete(stream.token);
  openStreams.delete(stream);
  for (const res of stream.readers) res.destroy();
  for (const chunk of [...stream.chunks.values()]) chunkFailed(chunk, message || STREAM_ENDED);
  stream.chunks.clear();
  if (stream.state === 'starting') {
    stream.start.reject({ status: 503, message: message || STREAM_ENDED });
  }
  releaseBudget();
}

/** Ends a stream everywhere and has the engine stop its torrent. */
function stopStream(stream) {
  const session = stream.engine.session;
  if (session && !stream.closed) send(session.ws, { t: 'stream.stop', id: stream.id });
  dropStream(stream);
}

// ------------------------------------------------------------- engine socket

function engineReady(session, frame) {
  const engine = session.engine;
  const id = typeof frame.id === 'string' ? frame.id : '';
  const stream = engine.streams.get(id);
  // Unknown, stopped or already answered: whatever the engine opened is not wanted.
  if (!stream || stream.state !== 'starting') {
    if (id.length <= 64) send(session.ws, { t: 'stream.stop', id });
    return;
  }
  const size = frame.size;
  const mime = typeof frame.mime === 'string' && /^[\w.+-]+\/[\w.+-]+$/.test(frame.mime)
    ? frame.mime.slice(0, 100) : '';
  if (!Number.isSafeInteger(size) || size < 0 || !mime) {
    stream.start.reject({ status: 422, message: 'The computer could not open that file.' });
    dropStream(stream);
    send(session.ws, { t: 'stream.stop', id });
    return;
  }
  stream.state = 'ready';
  stream.browser = browserFields(frame);
  stream.size = size;
  stream.tailStart = stream.browser.indexAtEnd ? Math.max(0, size - CHUNK_BYTES) : size;
  stream.mime = mime;
  if (Number.isInteger(frame.fileIdx) && frame.fileIdx >= 0) stream.fileIdx = frame.fileIdx;
  stream.lastActivity = Date.now();
  const url = `${ENGINE_PUBLIC_ORIGIN}/engine/${stream.token}/media`;
  // A room's share is told to the host, not answered to a phone.
  if (stream.phoneId === ROOM_PHONE) {
    send(session.ws, { t: 'room.shared', rid: stream.rid, id: stream.id, url, size, mime, fileIdx: stream.fileIdx, ...stream.browser });
    return;
  }
  stream.start.resolve({ id: stream.id, url, size, mime, fileIdx: stream.fileIdx, ...stream.browser });
}

function engineFailed(engine, frame) {
  const stream = typeof frame.id === 'string' ? engine.streams.get(frame.id) : undefined;
  if (!stream || stream.state !== 'starting') return;
  const message = text(frame.message, MAX_MESSAGE_CHARS) || 'The computer could not start the stream.';
  if (stream.phoneId === ROOM_PHONE) {
    engineSend(engine, { t: 'room.shared', rid: stream.rid, error: message });
    dropStream(stream);
    return;
  }
  stream.start.reject({ status: 422, message });
  dropStream(stream);
}

/**
 * `room.share`: the host of a room opens this computer's file for the room's guests. Only the
 * computer a room is hosted from may share into it, one stream per room, and a new share
 * replaces the old. The stream is started like any other in the relay's next frame.
 */
function engineRoomShare(session, frame) {
  const engine = session.engine;
  const rid = typeof frame.rid === 'string' && frame.rid.length <= 64 ? frame.rid : '';
  const code = typeof frame.room === 'string' ? frame.room.toUpperCase() : '';
  const magnet = typeof frame.magnet === 'string' && frame.magnet.trim() && frame.magnet.length <= MAX_MAGNET_CHARS
    ? frame.magnet : '';
  const refused = (message) => send(session.ws, { t: 'room.shared', rid, error: message });
  const room = rooms.get(code);
  if (!rid || !magnet || !room || !room.hostAddress || room.hostAddress !== engine.address) {
    refused(NOT_YOUR_ROOM);
    return;
  }
  for (const stream of [...engine.streams.values()]) {
    if (stream.phoneId === ROOM_PHONE && stream.room === code) stopStream(stream);
  }
  if (openStreams.size >= MAX_STREAMS_RELAY) { refused(TOO_MANY_VIEWERS); return; }
  if (engine.streams.size >= MAX_STREAMS_PER_ENGINE) { refused(TOO_MANY_STREAMS); return; }
  const stream = newStream(engine, ROOM_PHONE);
  stream.room = code;
  stream.rid = rid;
  engine.streams.set(stream.id, stream);
  mediaTokens.set(stream.token, stream);
  openStreams.add(stream);
  room.share = { engineId: engine.id, id: stream.id };
  const fileIdx = Number.isInteger(frame.fileIdx) && frame.fileIdx >= 0 && frame.fileIdx <= 1_000_000 ? frame.fileIdx : null;
  const filename = typeof frame.filename === 'string' && frame.filename.trim()
    ? frame.filename.slice(0, MAX_FILENAME_CHARS) : null;
  send(session.ws, { t: 'stream.start', id: stream.id, phone: ROOM_PHONE, magnet, fileIdx, filename });
}

/** Ends the file a room's host shared, when the room ends. */
function stopRoomShare(room) {
  const share = room.share;
  room.share = null;
  if (!share) return;
  const stream = engines.get(share.engineId)?.streams.get(share.id);
  if (stream) stopStream(stream);
}

/**
 * A binary frame: four bytes of read id, then file bytes for that read, copied into the
 * chunk's one buffer. Frames for a read the relay gave up on are dropped; they are bounded by
 * what the engine had in flight.
 */
function engineData(session, raw) {
  if (raw.length < 4) { closeEngine(session, 1008, 'Short data frame'); return; }
  const data = raw.subarray(4);
  if (data.length > DATA_FRAME_BYTES) { closeEngine(session, 1008, 'Oversized data frame'); return; }
  // File bytes are limited per socket: a flood costs the relay its line, whatever the reads say.
  const nowMono = monoNow();
  session.bytes = Math.min(ENGINE_BURST_BYTES, session.bytes + ((nowMono - session.bytesAt) / 1000) * ENGINE_BYTES_PER_SECOND);
  session.bytesAt = nowMono;
  if (session.bytes < data.length) { closeEngine(session, 1008, 'Too much data'); return; }
  session.bytes -= data.length;
  const chunk = session.reads.get(raw.readUInt32BE(0));
  if (!chunk || chunk.state !== 'loading' || data.length === 0) return;
  if (chunk.size + data.length > chunk.length || chunk.frames >= MAX_CHUNK_FRAMES) {
    closeEngine(session, 1008, 'Data does not match the read');
    return;
  }
  data.copy(chunk.buffer, chunk.size);
  chunk.size += data.length;
  chunk.frames += 1;
}

/** One control frame from an engine that said hello. Everything else is ignored. */
function engineFrame(session, frame) {
  const engine = session.engine;
  if (!engine) return;
  // Control frames are few; a flood is a fault, not a workload.
  const nowMono = monoNow();
  session.credits = Math.min(MESSAGE_BURST, session.credits
    + (Math.max(0, nowMono - session.creditsAt) / 1000) * MESSAGE_REFILL_PER_SECOND);
  session.creditsAt = nowMono;
  if (session.credits < 1) { closeEngine(session, 1008, 'Too many messages'); return; }
  session.credits -= 1;

  switch (frame.t) {
    case 'ping': send(session.ws, { t: 'pong' }); return;
    case 'pong': return;
    case 'engine.code': {
      const digits = typeof frame.code === 'string' && /^\d{6}$/.test(frame.code) ? frame.code : '';
      if (!digits) { engine.code = null; return; }
      const ttl = Number.isInteger(frame.ttl) && frame.ttl > 0
        ? Math.min(frame.ttl, CODE_MAX_TTL_SECONDS) : CODE_MAX_TTL_SECONDS;
      engine.code = { digits, expiresAt: Date.now() + ttl * 1000 };
      return;
    }
    case 'phones.forget': {
      for (const phoneId of [...engine.phones.keys()]) forgetPhone(engine, phoneId, false);
      return;
    }
    case 'stream.ready': engineReady(session, frame); return;
    case 'stream.failed': engineFailed(engine, frame); return;
    case 'room.share': engineRoomShare(session, frame); return;
    case 'room.unshare': {
      const stream = engine.streams.get(typeof frame.id === 'string' ? frame.id : '');
      if (stream && stream.phoneId === ROOM_PHONE) stopStream(stream);
      return;
    }
    case 'stream.end': {
      const chunk = session.reads.get(Number(frame.rid));
      if (!chunk) return;
      if (typeof frame.error === 'string' && frame.error) {
        chunkFailed(chunk, frame.error.slice(0, MAX_MESSAGE_CHARS));
      } else {
        chunkReady(chunk);
      }
      return;
    }
    case 'stream.state': {
      const rid = Number(frame.rid);
      const waiting = session.states.get(rid);
      if (!waiting) return;
      session.states.delete(rid);
      clearTimeout(waiting.timer);
      waiting.resolve(typeof frame.error === 'string' && frame.error
        ? { error: frame.error.slice(0, MAX_MESSAGE_CHARS) }
        : { status: cleanStatus(frame.status, waiting.stream) });
      return;
    }
    default:
  }
}

engineWss.on('connection', (ws, req, client) => {
  const info = client || clientInfo(req);
  const session = {
    ws,
    address: info.address,
    distinct: info.distinct,
    engine: null,
    authenticated: false,
    closed: false,
    rid: 0,
    credits: MESSAGE_BURST,
    creditsAt: monoNow(),
    bytes: ENGINE_BURST_BYTES,
    bytesAt: monoNow(),
    reads: new Map(),
    states: new Map(),
    helloTimer: null,
  };
  ws.isAlive = true;
  ws.on('pong', () => { ws.isAlive = true; });
  ws.on('ping', () => { ws.isAlive = true; });
  ws.on('error', () => { try { ws.terminate(); } catch { /* already gone */ } });
  ws.on('close', () => engineClosed(session));
  ws.on('message', (raw, isBinary) => {
    if (session.closed) return;
    ws.isAlive = true;
    if (!session.authenticated) {
      let frame = null;
      if (!isBinary) { try { frame = JSON.parse(raw.toString()); } catch { frame = null; } }
      if (!frame || frame.t !== 'engine.hello') { closeEngine(session, 1008, 'Hello first'); return; }
      engineHello(session, frame);
      return;
    }
    // Any frame shows the computer is there; the sweep never forgets a computer that is.
    if (session.engine) session.engine.lastSeen = Date.now();
    if (isBinary) { engineData(session, raw); return; }
    let frame;
    try { frame = JSON.parse(raw.toString()); } catch { return; }
    if (!frame || typeof frame !== 'object' || Array.isArray(frame)) return;
    engineFrame(session, frame);
  });
  session.helloTimer = setTimeout(() => {
    if (!session.authenticated) closeEngine(session, 1008, 'No hello');
  }, ENGINE_HELLO_TIMEOUT_MS);
  session.helloTimer.unref();
});

/** The upgrade to the engine socket. A browser page never opens it: the engine is the app. */
function upgradeEngine(req, socket, head, client) {
  if (req.headers.origin !== undefined) { refuse(socket, 403, 'Forbidden'); return; }
  if (client.distinct && !allow(`engine-connect:${client.address}`, CONNECTIONS_PER_ADDRESS, 1)) {
    refuse(socket, 429, 'Too Many Requests');
    return;
  }
  // Hellos that never come each hold a socket for ten seconds, so they are counted too.
  if (engineWss.clients.size >= MAX_ENGINE_SOCKETS) { refuse(socket, 503, 'Service Unavailable'); return; }
  engineWss.handleUpgrade(req, socket, head, (ws) => engineWss.emit('connection', ws, req, client));
}

/** Stops streams nobody watches, and forgets computers that went away. */
const engineSweep = setInterval(() => {
  const now = Date.now();
  sweepEngines(now);
  for (const stream of [...openStreams]) {
    // The stream of a room lives as long as the room: its guests ask nothing.
    if (stream.phoneId === ROOM_PHONE && stream.room && rooms.has(stream.room)) continue;
    if (now - stream.lastActivity > STREAM_IDLE_MS) stopStream(stream);
  }
  for (const [key, window] of pairMisses) if (now >= window.resetAt) pairMisses.delete(key);
}, ENGINE_SWEEP_MS);
engineSweep.unref();
httpServer.listen(PORT, '127.0.0.1', () => {
  console.log(`tandem sync on 127.0.0.1:${PORT} (trust_proxy=${TRUST_PROXY ? 'on' : 'off'})`);
});
