// Relay test: starts its own copy of server.mjs on a free local port and drives it over real
// WebSocket connections. Nothing here talks to a running relay.
//
//   cd backend && npm ci && npm test
//
// Exit code 0 means every check passed. The server runs with TRUST_PROXY=1 so that
// X-Forwarded-For can stand in for different client addresses.

import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { randomBytes } from 'node:crypto';
import { createServer as createNetServer, connect } from 'node:net';
import http from 'node:http';
import { fileURLToPath } from 'node:url';
import WebSocket from 'ws';

const SERVER_PATH = fileURLToPath(new URL('./server.mjs', import.meta.url));

const PORT = await new Promise((resolve) => {
  const probe = createNetServer();
  probe.listen(0, '127.0.0.1', () => {
    const { port } = probe.address();
    probe.close(() => resolve(port));
  });
});

const server = spawn(process.execPath, [SERVER_PATH], {
  env: { ...process.env, PORT: String(PORT), TRUST_PROXY: '1' },
  stdio: ['ignore', 'pipe', 'pipe'],
});
let serverOutput = '';
server.stdout.on('data', (chunk) => { serverOutput += chunk; });
server.stderr.on('data', (chunk) => { serverOutput += chunk; });
let serverExited = null;
server.on('exit', (code, signal) => { serverExited = { code, signal }; });

const BASE = `ws://127.0.0.1:${PORT}`;
const peers = [];
let failures = 0;

const check = (name, ok, detail = '') => {
  if (!ok) failures += 1;
  console.log(`${ok ? 'ok  ' : 'FAIL'} ${name}${!ok && detail ? ' -> ' + detail : ''}`);
};

const pause = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

const health = () => new Promise((resolve) => {
  http.get(`http://127.0.0.1:${PORT}/health`, (res) => {
    let body = '';
    res.on('data', (chunk) => { body += chunk; });
    res.on('end', () => { try { resolve(JSON.parse(body)); } catch { resolve(null); } });
  }).on('error', () => resolve(null));
});

/**
 * Opens a socket as `address`, a distinct client as the relay sees it. Every frame that
 * arrives waits in `inbox` until a check consumes it, so a check can never be satisfied by a
 * frame an earlier check already used.
 */
const open = (address, path = '/sync') => new Promise((resolve, reject) => {
  const ws = new WebSocket(`${BASE}${path}`, { headers: { 'X-Forwarded-For': address } });
  const inbox = [];
  const waiters = [];
  ws.on('message', (data, isBinary) => {
    if (isBinary) return;
    const frame = JSON.parse(data.toString());
    const index = waiters.findIndex(([predicate]) => predicate(frame));
    if (index >= 0) waiters.splice(index, 1)[0][1](frame);
    else inbox.push(frame);
  });
  const peer = {
    ws,
    inbox,
    closed: new Promise((code) => ws.once('close', code)),
    drain: () => { inbox.length = 0; },
    send: (frame) => ws.send(JSON.stringify(frame)),
    /** Resolves with the next frame that matches, whenever it arrives. */
    next: (predicate, ms = 3000) => new Promise((resolveNext, rejectNext) => {
      const ready = inbox.findIndex(predicate);
      if (ready >= 0) { resolveNext(inbox.splice(ready, 1)[0]); return; }
      const timer = setTimeout(() => {
        const index = waiters.indexOf(entry);
        if (index >= 0) waiters.splice(index, 1);
        rejectNext(new Error(`no matching frame within ${ms} ms; saw ${JSON.stringify(inbox.slice(-3))}`));
      }, ms);
      const entry = [predicate, (frame) => { clearTimeout(timer); resolveNext(frame); }];
      waiters.push(entry);
    }),
    /** True when no frame matching `predicate` arrives within [ms]. */
    quiet: async (predicate, ms = 500) => {
      await pause(ms);
      return !inbox.some(predicate);
    },
  };
  peers.push(peer);
  let opened = false;
  ws.once('open', () => { opened = true; resolve(peer); });
  ws.on('error', () => { if (!opened) reject(new Error('could not open a socket to the relay')); });
});

/** Completes a WebSocket handshake by hand, verifying 101 before writing raw bytes. */
const rawFrame = (address, bytes) => new Promise((resolve) => {
  const socket = connect(PORT, '127.0.0.1');
  let settled = false;
  let upgraded = false;
  const done = (how) => {
    if (settled) return;
    settled = true;
    socket.destroy();
    resolve(how);
  };
  socket.on('connect', () => {
    socket.write(
      `GET /sync HTTP/1.1\r\nHost: 127.0.0.1:${PORT}\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n` +
      `X-Forwarded-For: ${address}\r\nSec-WebSocket-Key: ${randomBytes(16).toString('base64')}\r\n` +
      'Sec-WebSocket-Version: 13\r\n\r\n',
    );
  });
  let response = '';
  socket.on('data', (chunk) => {
    if (upgraded) return;
    response += chunk.toString('latin1');
    if (response.includes('\r\n\r\n')) {
      if (!response.startsWith('HTTP/1.1 101 ')) {
        done(`upgrade refused: ${response.split('\r\n')[0]}`);
        return;
      }
      upgraded = true;
      socket.write(Buffer.from(bytes));
    }
  });
  socket.on('close', () => done(upgraded ? 'closed by server' : 'closed before upgrade'));
  socket.on('error', () => done(upgraded ? 'closed by server' : 'error before upgrade'));
  setTimeout(() => done('still open'), 3000).unref();
});

try {
  let alive = false;
  for (let attempt = 0; attempt < 50 && !alive; attempt++) {
    alive = Boolean(await health());
    if (!alive) await pause(100);
  }
  check('server answers /health', alive, serverOutput);
  assert.ok(alive, 'server did not start');

  // ------------------------------------------------------------------ bad inputs
  for (const text of ['null', '123', '[1,2,3]', '"a string"', 'not json at all']) {
    const odd = await open('203.0.113.6')
      .catch(() => { throw new Error(`the relay stopped answering after it was sent: ${text}`); });
    odd.ws.send(text);
  }
  await pause(400);
  check('JSON that is not an object does not crash the relay',
    serverExited === null && (await health())?.ok === true, serverOutput);

  // A client-to-server frame with the MASK bit clear is a protocol violation. The ws library
  // reports it as an 'error' on the socket, unhandled unless the server listens for it.
  const unmasked = await rawFrame('203.0.113.7', [0x81, 0x05, 0x68, 0x65, 0x6c, 0x6c, 0x6f]);
  check('a malformed frame closes only its own connection', unmasked === 'closed by server', unmasked);
  check('the relay is still serving after the malformed frame',
    serverExited === null && (await health())?.ok === true, serverOutput);

  const big = await open('203.0.113.7');
  big.ws.send('x'.repeat(96 * 1024));
  const bigOutcome = await Promise.race([big.closed.then(() => 'closed'), pause(3000).then(() => 'open')]);
  check('an oversized frame is refused', bigOutcome === 'closed', bigOutcome);

  const flood = await open('203.0.113.8');
  for (let i = 0; i < 600; i++) flood.send({ t: 'ping' });
  const floodOutcome = await Promise.race([flood.closed.then((code) => `closed ${code}`), pause(4000).then(() => 'open')]);
  check('a message flood has its connection closed', floodOutcome === 'closed 1008', floodOutcome);

  const steady = await open('203.0.113.15');
  for (let i = 0; i < 100; i++) steady.send({ t: 'ping' });
  await pause(1000);
  check('a burst within the limit is answered in full', steady.ws.readyState === WebSocket.OPEN && steady.inbox.length === 100,
    `${steady.inbox.length} of 100 answered`);

  // ---------------------------------------------------------------- rooms and roles
  const host = await open('203.0.113.1');
  host.send({ t: 'create', name: 'Ada', code: 'TEST42' });
  const room = await host.next((m) => m.t === 'room');
  check('create hands out the requested code', room.code === 'TEST42');
  check('create issues a host key', typeof room.hostKey === 'string' && room.hostKey.length >= 24);

  const guest = await open('203.0.113.2');
  guest.send({ t: 'join', code: 'TEST42', name: 'Bo' });
  const joined = await guest.next((m) => m.t === 'room');
  check('guest joins the room', joined.code === 'TEST42' && joined.selfName === 'Bo');
  const roster = await host.next((m) => m.t === 'roster' && m.guests?.length === 1);
  check('host sees the guest on the roster', roster.guests[0].name === 'Bo');

  const ghost = await open('203.0.113.3');
  ghost.send({ t: 'join', code: 'TEST42', name: 'Bo\u202EyoB' });
  const disguised = await ghost.next((m) => m.t === 'room');
  check('invisible direction overrides are stripped from names', !disguised.selfName.includes('\u202E'), disguised.selfName);
  ghost.ws.close();

  // ------------------------------------------------------------------ host state
  const bigTrackers = Array.from({ length: 24 }, (_, i) => `https://tracker-${i}.example/${'t'.repeat(380)}`);
  host.send({
    t: 'state', infoHash: 'a'.repeat(40), fileIdx: 1, title: 'A film', playing: true, position: 12.5,
    streamUrl: `https://media.example/watch/${'s'.repeat(1800)}`, trackers: bigTrackers,
    filename: 'film.mkv', seq: 3, notAField: 'dropped by the relay',
  });
  const state = await guest.next((m) => m.t === 'state');
  check('guest receives a full 24-tracker host state',
    state.infoHash === 'a'.repeat(40) && state.position === 12.5 && state.seq === 3 && state.trackers?.length === 24);
  check('relay forwards only the fields the app defines', !('notAField' in state), JSON.stringify(state));
  check('relay stamps the time', typeof state.at === 'number');

  host.send({ t: 'state', title: 'x'.repeat(5000), fileIdx: -1, position: 'soon', playing: 'yes', streamUrl: 42 });
  const clipped = await guest.next((m) => m.t === 'state' && typeof m.title === 'string' && m.title.length === 200);
  check('oversized and mistyped fields are cut or dropped',
    !('fileIdx' in clipped) && !('position' in clipped) && !('playing' in clipped) && !('streamUrl' in clipped),
    JSON.stringify(clipped));

  guest.send({ t: 'state', title: 'A guest is not the host', playing: false });
  check('a guest cannot broadcast state',
    await host.quiet((m) => m.t === 'state' && m.title === 'A guest is not the host'));

  // ---------------------------------------------------------------- guest requests
  await pause(200);
  guest.send({ t: 'req', rid: 'c1', kind: 'pause' });
  const ask = await host.next((m) => m.t === 'guest-req');
  check('guest ask reaches the host', ask.kind === 'pause' && ask.name === 'Bo');
  host.send({ t: 'resolve', id: ask.id, ok: true, message: 'Sure' });
  const result = await guest.next((m) => m.t === 'req-result');
  check('host answer reaches the guest', result.ok === true && result.rid === 'c1' && result.message === 'Sure');

  const nobody = await open('203.0.113.16');
  nobody.send({ t: 'req', rid: 'x', kind: 'pause' });
  check('a socket with no role cannot ask', await host.quiet((m) => m.t === 'guest-req'));

  // ------------------------------------------------- live takeover with hostKey (tunnel drop before FIN)
  guest.drain();
  const handoff = await open('203.0.113.21');
  handoff.send({ t: 'create', name: 'Ada', code: 'TEST42', hostKey: room.hostKey });
  const tookOver = await handoff.next((m) => m.t === 'room');
  const oldClosed = await Promise.race([host.closed.then(() => true), pause(2000).then(() => false)]);
  check('a host with the key reclaims its room even before the dead socket closes',
    tookOver.code === 'TEST42' && oldClosed, JSON.stringify({ tookOver, oldClosed }));
  check('live key reclaim does not put guests into host-away',
    await guest.quiet((m) => m.t === 'err' && m.reason === 'host-away', 300));

  // ------------------------------------------------- host drop, reclaim and asks
  await pause(5200); // past the per-connection request gap
  guest.send({ t: 'req', rid: 'c2', kind: 'pause' });
  await handoff.next((m) => m.t === 'guest-req');
  await pause(200);
  guest.drain();
  handoff.ws.close();
  const away = await guest.next((m) => m.t === 'err');
  check('host drop is announced as a wait', away.reason === 'host-away');
  const refused = await guest.next((m) => m.t === 'req-result');
  check('an ask left open by the drop is answered, not stranded', refused.ok === false && refused.rid === 'c2',
    JSON.stringify(refused));

  await pause(5200);
  guest.send({ t: 'req', rid: 'c3', kind: 'pause' });
  const whileAway = await guest.next((m) => m.t === 'req-result');
  check('an ask during the wait is refused instead of filling the tray', whileAway.ok === false && whileAway.rid === 'c3',
    JSON.stringify(whileAway));

  // Rightmost X-Forwarded-For is trusted; prepending the host's IP cannot spoof it.
  const spoofed = await open('203.0.113.21, 203.0.113.9');
  spoofed.send({ t: 'create', name: 'Ada', code: 'TEST42' });
  const denied = await spoofed.next((m) => m.t === 'err');
  check("another address cannot take a waiting host's room even with a spoofed XFF prefix", denied.reason === 'taken');
  spoofed.send({ t: 'create', name: 'Mallory', code: 'TEST42', hostKey: 'not-the-key' });
  const wrongKey = await spoofed.next((m) => m.t === 'err');
  check('a wrong key is refused', wrongKey.reason === 'taken');
  spoofed.ws.close();

  guest.drain();
  const elsewhere = await open('203.0.113.4');
  elsewhere.send({ t: 'create', name: 'Ada', code: 'TEST42', hostKey: room.hostKey });
  const reclaimed = await elsewhere.next((m) => m.t === 'room');
  check('the key reclaims the room from any address', reclaimed.code === 'TEST42');
  const backRoster = await elsewhere.next((m) => m.t === 'roster' && m.guests?.some((g) => g.name === 'Bo' && g.connected));
  check('reclaim keeps the guests', backRoster.guests.some((g) => g.name === 'Bo'));
  const back = await guest.next((m) => m.t === 'roster' && m.host?.connected === true);
  check('guest learns the host is back', back.host.connected === true);
  elsewhere.ws.close();
  await elsewhere.closed;

  // An app from before the key existed reconnects without one, which only works from where
  // the host was.
  const before = await open('203.0.113.5');
  before.send({ t: 'create', name: 'Ada', code: 'TEST42' });
  const legacy = await before.next((m) => m.t === 'err' || m.t === 'room');
  check('a keyless reconnect from another address is refused', legacy.t === 'err' && legacy.reason === 'taken');
  before.ws.close();
  await before.closed;

  const samePlace = await open('198.51.100.77, 203.0.113.4');
  samePlace.send({ t: 'create', name: 'Ada', code: 'TEST42' });
  const legacyOk = await samePlace.next((m) => m.t === 'err' || m.t === 'room');
  check("a keyless reconnect from the host's own address reclaims the same code",
    legacyOk.t === 'room' && legacyOk.code === 'TEST42', JSON.stringify(legacyOk));

  // ------------------------------------------------------------------ lookups
  const miss = await open('203.0.113.10');
  miss.send({ t: 'join', code: 'ZZZZZZ', name: 'Cy' });
  const dead = await miss.next((m) => m.t === 'err');
  check('a dead code gets the sentence-case error', dead.reason === 'not-found' && /^That room /.test(dead.msg));

  let throttled = false;
  for (let i = 0; i < 16 && !throttled; i++) {
    miss.send({ t: 'join', code: `QQQ${String(i).padStart(3, '0')}` });
    const reply = await miss.next((m) => m.t === 'err', 1000);
    if (reply.reason === 'rate') throttled = true;
  }
  check('room-code guessing from one address is throttled', throttled);

  const taker = await open('203.0.113.11');
  taker.send({ t: 'create', name: 'Di', code: 'TEST42' });
  const other = await taker.next((m) => m.t === 'room');
  check('a taken code is replaced, never shared', other.code !== 'TEST42' && /^[A-Z0-9]{6}$/.test(other.code));

  // ------------------------------------------------------------- paths and limits
  const viaRelay = await open('203.0.113.12', '/relay');
  viaRelay.send({ t: 'create', name: 'Re' });
  const relayPath = await viaRelay.next((m) => m.t === 'room');
  check('the /relay path the app uses is accepted', relayPath.t === 'room');

  const elsewherePath = await new Promise((resolve) => {
    const socket = new WebSocket(`${BASE}/elsewhere`, { headers: { 'X-Forwarded-For': '203.0.113.13' } });
    socket.on('open', () => { socket.terminate(); resolve('open'); });
    socket.on('error', (error) => resolve(error.message));
  });
  check('another path is not a WebSocket endpoint', /404|Unexpected server response/.test(elsewherePath), elsewherePath);

  check('the relay survived the whole run', serverExited === null, JSON.stringify(serverExited));
  check('no uncaught error was printed', !/uncaught|Unhandled|TypeError|RangeError/.test(serverOutput), serverOutput);
} catch (error) {
  failures += 1;
  console.log(`FAIL the run stopped early -> ${error.message}`);
} finally {
  for (const peer of peers) { try { peer.ws.terminate(); } catch { /* already gone */ } }
  server.kill();
}

console.log(failures > 0 ? `${failures} check(s) failed` : 'all checks passed');
process.exit(failures > 0 ? 1 : 0);
