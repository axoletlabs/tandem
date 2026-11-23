// Watch-party sync server: rooms, roster, host state broadcast, guest requests. Deps: ws only.
// Protocol (JSON):
//   -> {t:'create', name?}                           (host)  <- {t:'room', code} + {t:'roster', ...}
//   -> {t:'join', code, name?}                       (guest) <- {t:'room', code, state, selfId} | {t:'err', msg}
//   <- {t:'roster', host, guests, at}                (everyone; `self` marks the receiver)
//   -> {t:'state', infoHash, fileIdx, title, playing, position}   (host)
//   <- {t:'state', ...} to all guests (server stamps at=Date.now())
//   -> {t:'kick', id}                                (host)  <- {t:'kicked'} for that guest
//   -> {t:'req', rid, kind:'pause'|'play'|'movie', payload?}      (guest)
//   <- {t:'guest-req', id, code, kind, payload, at}               (to the host)
//   -> {t:'resolve', id, ok, message?}                            (host)
//   <- {t:'req-result', id, rid, ok, kind, message?}              (to the asking guest)
//   -> {t:'ping'} -> <- {t:'pong'}
import { createServer } from 'node:http';
import { WebSocketServer, WebSocket } from 'ws';

const PORT = Number(process.env.PORT) || 8830;
const REQUEST_GAP_MS = 5000;
const MAX_PENDING = 12;
/** The same guest asking the same thing inside this window is the same ask. */
const DUPLICATE_WINDOW_MS = 30000;
const MAX_GUESTS = 8;
/** A dropped guest stays on the roster as "reconnecting" for this long before being removed. */
const DROP_GRACE_MS = 30000;
// A host that drops for a moment keeps its room code, so shared links survive a tunnel or a
// cell handoff. The room ends for guests after this window.
const HOST_GRACE_MS = 120000;
const rooms = new Map(); // code -> {host, hostName, createdAt, guests: Map<ws, guest>, banned:Set, state, pending, seq, guestSeq}
const CODE_CHARS = 'ABCDEFGHJKMNPQRSTUVWXYZ23456789';
const newCode = () => Array.from({ length: 6 }, () => CODE_CHARS[Math.floor(Math.random() * CODE_CHARS.length)]).join('');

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

const wss = new WebSocketServer({ server: httpServer, path: '/sync' });

function send(ws, obj) { if (ws && ws.readyState === WebSocket.OPEN) ws.send(JSON.stringify(obj)); }

const text = (value, max) => (typeof value === 'string' ? value.slice(0, max) : '');
const cleanName = (value, fallback) => text(value, 24).replace(/[\u0000-\u001f]/g, '').trim() || fallback;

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

wss.on('connection', (ws) => {
  let role = null, code = null;
  let lastRequestAt = 0;

  ws.on('message', (raw) => {
    let m; try { m = JSON.parse(raw); } catch { return; }

    if (m.t === 'create') {
      if (role) return;
      const wanted = String(m.code || '').toUpperCase().replace(/[^A-Z0-9]/g, '');
      // A host that reconnects inside the grace window keeps its old code and its guests. The
      // room is still in the map, so this check has to come before "is the code free".
      const held = /^[A-Z0-9]{6}$/.test(wanted) ? rooms.get(wanted) : null;
      if (held && held.host === null && held.hostGrace) {
        clearTimeout(held.hostGrace);
        held.hostGrace = null;
        held.host = ws;
        held.hostName = cleanName(m.name, held.hostName || 'Host');
        code = wanted;
        role = 'host';
        send(ws, { t: 'room', code, state: held.state });
        broadcastRoster(held);
        return;
      }
      const reusable = /^[A-Z0-9]{6}$/.test(wanted) && !rooms.has(wanted);
      code = reusable ? wanted : newCode();
      while (rooms.has(code)) code = newCode();
      const room = {
        host: ws,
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
      send(ws, { t: 'room', code });
      broadcastRoster(room);
      return;
    }

    if (m.t === 'join') {
      const room = rooms.get(String(m.code || '').toUpperCase());
      if (!room) {
        // Sentence case, and no invitation to retry a code that will never exist.
        send(ws, { t: 'err', msg: "That room isn't active right now.", reason: 'not-found' });
        return;
      }
      if (role) return;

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
      const room = rooms.get(code); if (!room) return;
      room.state = { ...m, at: Date.now() };
      for (const g of room.guests.keys()) send(g, room.state);
      return;
    }

    if (m.t === 'kick') {
      if (role !== 'host' || !code) return;
      const room = rooms.get(code); if (!room) return;
      const id = text(m.id, 40);
      const found = [...room.guests.entries()].find(([, guest]) => guest.id === id);
      if (!found) return;
      const [guestWs, guest] = found;
      if (guest.timer) clearTimeout(guest.timer);
      room.guests.delete(guestWs);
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
      const room = rooms.get(code); if (!room) return;
      const rid = text(m.rid, 40) || undefined;
      const kind = m.kind;
      const now = Date.now();

      const deny = (reason, message) =>
        send(ws, { t: 'req-result', rid, ok: false, kind, reason, message });

      if (kind !== 'pause' && kind !== 'play' && kind !== 'movie') return;
      if (now - lastRequestAt < REQUEST_GAP_MS) { deny('rate', 'One request every few seconds.'); return; }
      if (room.pending.size >= MAX_PENDING) { deny('busy', 'The host already has a full request tray.'); return; }
      const payload = cleanPayload(kind, m.payload);
      if (payload === null) { deny('bad', 'That request had nothing in it.'); return; }

      lastRequestAt = now;
      // One guest asking twice for the same thing while the host has not answered is one ask.
      const duplicate = [...room.pending.entries()].find(([, entry]) =>
        entry.ws === ws && entry.kind === kind && now - entry.at < DUPLICATE_WINDOW_MS &&
        JSON.stringify(entry.payload?.title || '') === JSON.stringify(payload?.title || ''));
      if (duplicate) {
        send(ws, { t: 'req-result', id: duplicate[0], rid, ok: true, kind,
          message: 'The host already has that request.' });
        return;
      }
      const id = `r${++room.seq}`;
      room.pending.set(id, { ws, rid, kind, at: now, payload });
      const requester = room.guests.get(ws)?.name || undefined;
      send(room.host, { t: 'guest-req', id, code, kind, name: requester, payload, at: now });
      return;
    }

    if (m.t === 'resolve') {
      if (role !== 'host' || !code) return;
      const room = rooms.get(code); if (!room) return;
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
      room.hostGrace = setTimeout(() => {
        room.hostGrace = null;
        const end = { t: 'state', playing: false, end: true, at: Date.now() };
        for (const g of room.guests.keys()) send(g, end);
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

httpServer.listen(PORT, '127.0.0.1', () => console.log(`watchparty sync on 127.0.0.1:${PORT}`));
