// Tandem sync relay: rooms, roster, host state broadcast, guest requests. Deps: ws only.
// Protocol (JSON, one object per WebSocket text frame):
//   -> {t:'create', name?, code?, hostKey?}                       (host)
//   <- {t:'room', code, hostKey} + {t:'roster', ...}
//   -> {t:'join', code, name?}                                     (guest)
//   <- {t:'room', code, state, selfId, selfName} | {t:'err', msg, reason?}
//   <- {t:'roster', host, guests, at}                (everyone; `self` marks the receiver)
//   -> {t:'state', infoHash, fileIdx, title, poster, playing, position,
//                    streamUrl, trackers, filename, buffering, seq, end?}   (host)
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
// Deployment: the relay listens on 127.0.0.1 and speaks plain HTTP. A reverse proxy in front
// terminates TLS and passes the WebSocket upgrade to /sync or /relay. Set TRUST_PROXY=1 behind
// a proxy that sets X-Real-IP or appends the client address to X-Forwarded-For; the rightmost
// entry is used so a client-supplied X-Forwarded-For prefix cannot spoof addresses.
// Run under a supervisor (systemd Restart=always) with a memory limit.
import { createServer } from 'node:http';
import { randomBytes, randomInt, timingSafeEqual } from 'node:crypto';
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
    for (const room of rooms.values()) {
      pending += room.pending.size;
      guests += room.guests.size;
    }
    res.writeHead(200, { 'content-type': 'application/json' });
    res.end(JSON.stringify({ ok: true, rooms: rooms.size, pending, guests }));
    return;
  }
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
  for (const ws of wss.clients) {
    if (ws.isAlive === false) { ws.terminate(); continue; }
    ws.isAlive = false;
    try { ws.ping(); } catch { ws.terminate(); }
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

httpServer.listen(PORT, '127.0.0.1', () => {
  console.log(`tandem sync on 127.0.0.1:${PORT} (trust_proxy=${TRUST_PROXY ? 'on' : 'off'})`);
});
