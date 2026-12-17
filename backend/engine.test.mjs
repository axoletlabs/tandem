// Engine test: starts its own copy of server.mjs on a free local port and drives the engine
// socket, pairing, streams, media, caching, backpressure, idle stop and limits. Nothing here
// talks to a running relay. Exit code 0 means every check passed.
//
//   cd backend && node engine.test.mjs

import { spawn } from 'node:child_process';
import { createHash, randomBytes } from 'node:crypto';
import { createServer as createNetServer, connect } from 'node:net';
import http from 'node:http';
import { fileURLToPath } from 'node:url';
import WebSocket from 'ws';

const SERVER_PATH = fileURLToPath(new URL('./server.mjs', import.meta.url));
const ORIGIN = 'http://127.0.0.1:4179';
const CHUNK = 2 * 1024 * 1024;
const MEDIA_SIZE = 5 * 1024 * 1024 + 123;
const BIG_SIZE = 32 * 1024 * 1024;
const WRONG_CODE = 'That code is wrong or has expired.';
const TOO_MANY_CODES = 'Too many wrong codes. Wait a minute, then try again.';
const UNKNOWN_PHONE = 'This phone is no longer paired with the computer.';
const TOO_MANY_STREAMS = 'Too many streams are open. Stop one and try again.';
const TOO_MANY_VIEWERS = 'Too many people are watching through the relay. Try again in a minute.';
const OFFLINE = 'Your computer is offline.';
const NOT_YOUR_ROOM = 'This computer does not host that room.';
const START_TOO_LONG = 'The computer took too long to start the stream.';
// Deterministic 32 MiB file; every stream serves a prefix of it.
const FILE = Buffer.allocUnsafe(BIG_SIZE);
for (let i = 0; i < BIG_SIZE; i += 1) FILE[i] = (i * 131 + (i >>> 13) * 17 + (i >>> 21) * 29) & 255;
const sha256 = (value) => createHash('sha256').update(value).digest('hex');
const MAG = (label) => 'magnet:?xt=urn:btih:' + sha256(label).slice(0, 40);
const pause = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
let passed = 0;
let failed = 0;
const check = (name, ok, detail = '') => {
  if (ok) passed += 1; else failed += 1;
  console.log(`${ok ? 'ok  ' : 'FAIL'} ${name}${!ok && detail ? ' -> ' + detail : ''}`);
};
async function waitFor(fn, ms = 3000, step = 20) {
  const deadline = Date.now() + ms;
  for (;;) {
    try { const value = await fn(); if (value) return value; } catch { /* keep waiting */ }
    if (Date.now() >= deadline) return null; await pause(step);
  }
}
const freePort = () => new Promise((resolve) => {
  const probe = createNetServer();
  probe.listen(0, '127.0.0.1', () => { const { port } = probe.address(); probe.close(() => resolve(port)); });
});
let engineSeq = 0;
let phoneSeq = 0;
const nextEngineAddress = () => `203.0.113.${(++engineSeq % 200) + 1}`;
const nextPhoneAddress = () => `198.51.100.${(++phoneSeq % 200) + 1}`;
const secrets = { tokens: new Set(), streamTokens: new Set(), magnets: new Set(), hashes: new Set() };
function collectJson(json) {
  if (!json || typeof json !== 'object') return;
  if (typeof json.token === 'string') secrets.tokens.add(json.token);
  const match = typeof json.url === 'string' ? /\/engine\/([0-9a-f]{32})\/media$/.exec(json.url) : null;
  if (match) secrets.streamTokens.add(match[1]);
}
const relays = [];
let allOutput = '';
async function startRelay(env = {}) {
  const port = await freePort();
  const base = `http://127.0.0.1:${port}`;
  const child = spawn(process.execPath, [SERVER_PATH], {
    env: { ...process.env, PORT: String(port), TRUST_PROXY: '1', ENGINE_ORIGIN: ORIGIN, ENGINE_PUBLIC_ORIGIN: base, ...env }, stdio: ['ignore', 'pipe', 'pipe'],
  });
  const relay = { port, base, child, output: '', exited: null };
  const capture = (chunk) => { relay.output += chunk; allOutput += chunk; };
  child.stdout.on('data', capture); child.stderr.on('data', capture);
  child.on('exit', (code, signal) => { relay.exited = { code, signal }; });
  relays.push(relay);
  const alive = await waitFor(async () => { const r = await requestHttp(base, 'GET', '/health'); return r.status === 200 && r.json?.ok === true; }, 5000);
  if (!alive) throw new Error(`server did not start on ${base}: ${relay.output}`);
  return relay;
}
function requestHttp(base, method, path, { token, body, headers = {} } = {}) {
  return new Promise((resolve, reject) => {
    const data = body === undefined ? undefined : (typeof body === 'string' ? body : JSON.stringify(body));
    const hdrs = { ...headers };
    if (data !== undefined) {
      if (hdrs['content-type'] === undefined) hdrs['content-type'] = 'application/json'; hdrs['content-length'] = Buffer.byteLength(data);
    }
    if (token !== undefined) hdrs.authorization = `Bearer ${token}`;
    const request = http.request(`${base}${path}`, { method, headers: hdrs }, (res) => {
      const chunks = [];
      res.on('data', (chunk) => chunks.push(chunk));
      res.on('end', () => {
        const buffer = Buffer.concat(chunks);
        let json; try { json = JSON.parse(buffer.toString()); } catch { json = undefined; }
        collectJson(json);
        resolve({ status: res.statusCode, headers: res.headers, buffer, json });
      });
    });
    request.on('error', reject);
    if (data !== undefined) request.write(data); request.end();
  });
}
const req = (relay, method, path, opts) => requestHttp(relay.base, method, path, opts);
const start = (relay, token, magnet, fileIdx = 0, filename = 'File.mkv') =>
  req(relay, 'POST', '/engine/streams', { token, body: { magnet, fileIdx, filename } });
const getStatus = (relay, token) => req(relay, 'GET', '/engine/status', token ? { token } : {});
const pollStream = (relay, token, id) => req(relay, 'GET', `/engine/streams/${id}`, { token });
const stopStream = (relay, token, id) => req(relay, 'DELETE', `/engine/streams/${id}`, { token });
const mediaGet = (relay, url, range) => req(relay, 'GET', new URL(url).pathname, range ? { headers: { range } } : {});
// Starts a stream and resolves once the engine has seen stream.start and the HTTP answer is in.
async function engineStart(eng, relay, token, magnet, opts = {}) {
  const frame = eng.next((f) => f.t === 'stream.start' && f.magnet === magnet, 3000);
  const response = start(relay, token, magnet, opts.fileIdx, opts.filename);
  return { frame: await frame, response: await response };
}
function rawUpgrade(relay, { path = '/engine', origin, address = nextPhoneAddress() } = {}) {
  return new Promise((resolve) => {
    const socket = connect(relay.port, '127.0.0.1');
    let response = ''; let settled = false;
    const finish = (value) => { if (settled) return; settled = true; socket.destroy(); resolve(value); };
    socket.on('connect', () => {
      const lines = [`GET ${path} HTTP/1.1`, `Host: 127.0.0.1:${relay.port}`, 'Upgrade: websocket', 'Connection: Upgrade', `X-Forwarded-For: ${address}`, `Sec-WebSocket-Key: ${randomBytes(16).toString('base64')}`, 'Sec-WebSocket-Version: 13'];
      if (origin !== undefined) lines.push(`Origin: ${origin}`);
      socket.write(lines.join('\r\n') + '\r\n\r\n');
    });
    socket.on('data', (chunk) => { response += chunk.toString('latin1'); if (response.includes('\r\n\r\n')) finish({ statusLine: response.split('\r\n')[0], raw: response }); });
    socket.on('error', () => finish({ error: 'socket error' })); setTimeout(() => finish({ timeout: true, raw: response }), 2000).unref();
  });
}
// Frames wait in `inbox` until a predicate matches; pending waits reject when the socket closes.
function makeInbox() {
  const inbox = []; const waiters = [];
  return {
    clear() { inbox.length = 0; },
    rejectAll(message) { for (const waiter of waiters.splice(0)) { clearTimeout(waiter.timer); waiter.reject(new Error(message)); } },
    push(frame) {
      const index = waiters.findIndex((waiter) => waiter.predicate(frame));
      if (index < 0) { inbox.push(frame); return; }
      const waiter = waiters.splice(index, 1)[0];
      clearTimeout(waiter.timer); waiter.resolve(frame);
    },
    next(predicate, ms = 3000) {
      const ready = inbox.findIndex(predicate);
      if (ready >= 0) return Promise.resolve(inbox.splice(ready, 1)[0]);
      return new Promise((resolve, reject) => {
        const waiter = { predicate, resolve, reject, timer: setTimeout(() => { const at = waiters.indexOf(waiter); if (at >= 0) waiters.splice(at, 1); reject(new Error(`no matching frame within ${ms} ms; saw ${JSON.stringify(inbox.slice(-3))}`)); }, ms) };
        waiters.push(waiter);
      });
    },
  };
}
const rawSockets = [];
function openEngineSocket(relay, address = nextEngineAddress()) {
  return new Promise((resolve, reject) => {
    const ws = new WebSocket(`ws://127.0.0.1:${relay.port}/engine`, { headers: { 'X-Forwarded-For': address } });
    ws.binaryType = 'nodebuffer'; rawSockets.push(ws);
    let settled = false; ws.on('error', () => {});
    const closed = new Promise((done) => ws.once('close', (code, reason) => done({ closed: true, code, reason: reason?.toString() })));
    ws.once('open', () => { if (settled) return; settled = true; resolve({ ws, closed }); });
    ws.once('close', (code) => { if (settled) return; settled = true; reject(new Error(`closed ${code} before open`)); });
  });
}
const allEngines = [];
class FakeEngine {
  constructor(relay, { id, secret, name, address } = {}) {
    this.relay = relay;
    this.id = id ?? randomBytes(16).toString('hex'); this.secret = secret ?? 's'.repeat(40);
    this.name = name ?? 'DESKTOP-7'; this.address = address ?? nextEngineAddress();
    this.size = MEDIA_SIZE; this.mime = 'video/mp4';
    this.status = { phase: 'metadata', progress: 0.42, verifiedPrefixBytes: 1234, verifiedBytes: 5678, downloadBytesPerSecond: 4321, peers: 5 };
    this.autoStatus = true; this.onStart = null; this.onRead = null; this.onStatus = null;
    this.reads = []; this.stops = []; this.starts = []; this.paired = []; this.timers = [];
    this.messages = makeInbox(); this.ws = null; this.closed = Promise.resolve({ closed: true, code: 0 });
    allEngines.push(this);
  }
  async open(phones = [], { secret = this.secret, name = this.name } = {}) {
    if (this.ws) { try { this.ws.removeAllListeners(); this.ws.terminate(); } catch { /* gone */ } }
    for (const timer of this.timers) clearTimeout(timer);
    this.timers.length = 0; this.messages.rejectAll('reopened'); this.messages.clear();
    const ws = new WebSocket(`ws://127.0.0.1:${this.relay.port}/engine`, { headers: { 'X-Forwarded-For': this.address } });
    this.ws = ws; ws.binaryType = 'nodebuffer';
    this.closed = new Promise((done) => ws.once('close', (code, reason) => { this.messages.rejectAll(`closed ${code}`); done({ closed: true, code, reason: reason?.toString() }); }));
    ws.on('error', () => {});
    ws.on('message', (data, isBinary) => {
      if (isBinary) return;
      let frame; try { frame = JSON.parse(data.toString()); } catch { return; }
      this.messages.push(frame); this.respond(frame);
    });
    await new Promise((resolve, reject) => {
      const onOpen = () => { ws.removeListener('error', onError); resolve(); };
      const onError = (error) => { ws.removeListener('open', onOpen); reject(error); };
      ws.once('open', onOpen); ws.once('error', onError); });
    const ready = this.next((frame) => frame.t === 'engine.ready', 3000);
    this.send({ t: 'engine.hello', id: this.id, secret, name, phones });
    return ready;
  }
  send(frame) { if (this.ws && this.ws.readyState === WebSocket.OPEN) this.ws.send(JSON.stringify(frame)); }
  sendData(rid, bytes) {
    if (!this.ws || this.ws.readyState !== WebSocket.OPEN) return;
    const header = Buffer.alloc(4); header.writeUInt32BE(rid >>> 0);
    this.ws.send(Buffer.concat([header, bytes]), { binary: true });
  }
  next(predicate, ms = 3000) { return this.messages.next(predicate, ms); }
  serveRead(frame) {
    const slice = FILE.subarray(frame.offset, frame.offset + frame.length);
    for (let at = 0; at < slice.length; at += 65536) this.sendData(frame.rid, slice.subarray(at, at + 65536));
    this.send({ t: 'stream.end', rid: frame.rid });
  }
  respond(frame) {
    if (frame.t === 'stream.stop') { this.stops.push(frame); return; }
    if (frame.t === 'phone.paired') { this.paired.push(frame.phone); secrets.hashes.add(frame.phone.tokenHash); return; }
    if (frame.t === 'stream.start') {
      secrets.magnets.add(frame.magnet); this.starts.push(frame);
      if (this.onStart && this.onStart(frame)) return;
      const timer = setTimeout(() => this.send({ t: 'stream.ready', id: frame.id, size: this.size, mime: this.mime, fileIdx: Number.isInteger(frame.fileIdx) ? frame.fileIdx : 0 }), 15);
      this.timers.push(timer); return;
    }
    if (frame.t === 'stream.read') { this.reads.push(frame); if (!this.onRead || !this.onRead(frame)) this.serveRead(frame); return; }
    if (frame.t === 'stream.status') { if (this.onStatus && this.onStatus(frame)) return; if (this.autoStatus) this.send({ t: 'stream.state', id: frame.id, rid: frame.rid, status: this.status }); return; }
    if (frame.t === 'ping') this.send({ t: 'pong' });
  }
  close() { if (this.ws) { try { this.ws.close(); } catch { /* gone */ } } return this.closed; }
}
let pairCodeSeq = 200000;
async function sendCode(engine, code, ttl = 600) {
  engine.send({ t: 'engine.code', code, ttl }); await pause(25); return code;
}
async function pairOn(engine, name, address = nextPhoneAddress()) {
  const code = String(++pairCodeSeq).slice(-6); await sendCode(engine, code);
  const r = await req(engine.relay, 'POST', '/engine/pair', { body: { code, name }, headers: { 'X-Forwarded-For': address } });
  return { code, r, token: r.json?.token };
}
const pairWith = (relay, code, name, address = nextPhoneAddress()) =>
  req(relay, 'POST', '/engine/pair', { body: { code, name }, headers: { 'X-Forwarded-For': address } });
async function pairMany(engine, names) {
  const tokens = []; for (const name of names) tokens.push((await pairOn(engine, name)).token);
  await waitFor(() => engine.paired.length >= names.length, 2500); return tokens;
}
async function phoneEngine(relay, name, engineName) {
  const eng = new FakeEngine(relay, { name: engineName }); await eng.open();
  return { eng, token: (await pairMany(eng, [name]))[0] };
}
function mediaFailure(base, path) {
  return new Promise((resolve) => {
    let settled = false; let status; let headers = {}; let bytes = 0; let ended = false; let error = '';
    const finish = () => { if (settled) return; settled = true; resolve({ status, headers, bytes, clean: ended, error }); };
    const r = http.request(`${base}${path}`, { method: 'GET', headers: { range: 'bytes=0-' } }, (res) => {
      status = res.statusCode; headers = res.headers;
      res.on('data', (chunk) => { bytes += chunk.length; });
      res.on('end', () => { ended = true; finish(); });
      res.on('aborted', () => { error ||= 'aborted'; });
      res.on('error', (err) => { error ||= err.code || err.message; finish(); });
      res.on('close', () => { if (!ended) { error ||= 'closed-early'; finish(); } });
    });
    r.on('error', (err) => { error ||= err.code || err.message; finish(); }); r.end();
    setTimeout(() => { if (!settled) { error ||= 'timeout'; r.destroy(); finish(); } }, 5000).unref();
  });
}
function mediaDrain(base, path, headers, onData) {
  return new Promise((resolve, reject) => {
    http.get(`${base}${path}`, { headers }, (res) => {
      let bytes = 0;
      res.on('data', (chunk) => { bytes += chunk.length; if (onData) onData(bytes); });
      res.on('end', () => resolve({ status: res.statusCode, bytes })); res.on('error', reject);
    }).on('error', reject);
  });
}

try {
  const main = await startRelay({ ENGINE_IDLE_MS: '600000', ENGINE_SWEEP_MS: '500', ENGINE_START_TIMEOUT_MS: '1500' });
  const silent = await openEngineSocket(main);
  const silentClosed = silent.closed;
  // ------------------------------------------------------------------ engine socket
  const originProbe = await rawUpgrade(main, { origin: ORIGIN });
  check('an engine upgrade with an Origin header is refused with 403 before upgrade', /^HTTP\/1\.1 403 /.test(originProbe.statusLine || '') && !/^HTTP\/1\.1 101 /.test(originProbe.raw || ''), JSON.stringify(originProbe));
  let engine = new FakeEngine(main, { name: 'DESKTOP-7' });
  const firstReady = await engine.open();
  check('a valid engine hello is answered with engine.ready', firstReady.t === 'engine.ready', JSON.stringify(firstReady));
  const badHello = await openEngineSocket(main);
  badHello.ws.send(JSON.stringify({ t: 'engine.hello', id: 'nope', secret: 'short', phones: [] }));
  const badHelloClosed = await Promise.race([badHello.closed, pause(2000).then(() => null)]);
  check('a hello with a bad shape closes the socket', Boolean(badHelloClosed?.closed), JSON.stringify(badHelloClosed));
  const badSecret = new FakeEngine(main, { id: engine.id, secret: 'x'.repeat(40), name: 'FAKE' });
  const wrongSecretRefused = await badSecret.open().then(() => false, () => true);
  check('a known engine id with a wrong secret is refused', wrongSecretRefused);
  engine.send({ t: 'ping' });
  const pong = await engine.next((f) => f.t === 'pong', 1000).catch(() => null);
  check('the real engine stays online after a wrong secret', pong?.t === 'pong');
  const takeover = new FakeEngine(main, { id: engine.id, secret: engine.secret, name: 'DESKTOP-7' });
  const takeReady = await takeover.open();
  const oldClosed = await Promise.race([engine.closed, pause(1500).then(() => null)]);
  check('a second socket with the right secret takes over and the old one is terminated', takeReady.t === 'engine.ready' && Boolean(oldClosed?.closed), JSON.stringify([takeReady, oldClosed]));
  engine = takeover;
  const binaryFirst = await openEngineSocket(main);
  binaryFirst.ws.send(Buffer.from([0, 0, 0, 1]), { binary: true });
  const binaryClosed = await Promise.race([binaryFirst.closed, pause(2000).then(() => null)]);
  check('a binary frame before hello closes the socket', Boolean(binaryClosed?.closed), JSON.stringify(binaryClosed));
  // ------------------------------------------------------------------ pairing
  await sendCode(engine, '123456');
  const wrongCode = await pairWith(main, '000000', 'Phone');
  check('pairing with a wrong code is 400 with the wrong-code sentence', wrongCode.status === 400 && wrongCode.json?.message === WRONG_CODE, JSON.stringify([wrongCode.status, wrongCode.json]));
  const shapeAddress = nextPhoneAddress();
  const shapeStatuses = [];
  for (const odd of ['12345', 'abcdef', '1234567', '', '12 345']) shapeStatuses.push((await pairWith(main, odd, 'Phone', shapeAddress)).status);
  const rightPair = await pairWith(main, '123456', 'iPhone', shapeAddress);
  check('a non-six-digit code is 400 and does not count toward lockout', shapeStatuses.every((s) => s === 400) && rightPair.status === 200, JSON.stringify([shapeStatuses, rightPair.status]));
  check('pairing with the right code returns a token and the engine name', rightPair.status === 200 && /^[A-Za-z0-9_-]{43}$/.test(rightPair.json?.token || '') && rightPair.json?.engine?.name === 'DESKTOP-7', JSON.stringify(rightPair.json));
  const mainToken = rightPair.json?.token;
  const pairedFrame = await engine.next((f) => f.t === 'phone.paired' && f.phone?.name === 'iPhone', 2000);
  check('the engine is told about the new phone with the token hash', pairedFrame?.phone?.name === 'iPhone' && pairedFrame.phone.tokenHash === sha256(mainToken) && typeof pairedFrame.phone.id === 'string' && Number.isFinite(pairedFrame.phone.pairedAt), JSON.stringify(pairedFrame));
  const reused = await pairWith(main, '123456', 'Again');
  check('a pairing code works once', reused.status === 400 && reused.json?.message === WRONG_CODE, JSON.stringify(reused.json));
  await sendCode(engine, '222222', 1);
  await pause(1150);
  const expired = await pairWith(main, '222222', 'Late');
  check('a pairing code expires after its ttl', expired.status === 400 && expired.json?.message === WRONG_CODE, JSON.stringify(expired.json));
  await sendCode(engine, '333333'); await sendCode(engine, '444444');
  const oldCode = await pairWith(main, '333333', 'Old');
  const newCode = await pairWith(main, '444444', 'Pixel');
  await engine.next((f) => f.t === 'phone.paired' && f.phone?.name === 'Pixel', 2000).catch(() => null);
  check('a new pairing code replaces the old one', oldCode.status === 400 && newCode.status === 200 && Boolean(newCode.json?.token), JSON.stringify([oldCode.status, newCode.status]));
  await sendCode(engine, '555555');
  const savedPhones = engine.paired.map((phone) => ({ ...phone }));
  await engine.close();
  await waitFor(async () => (await getStatus(main, mainToken)).json?.engine?.online === false, 2000);
  const whileAwayCode = await pairWith(main, '555555', 'Away');
  check('a pairing code is gone after the engine disconnects', whileAwayCode.status === 400 && whileAwayCode.json?.message === WRONG_CODE, JSON.stringify(whileAwayCode.json));
  await engine.open(savedPhones);
  const beforeResend = await pairWith(main, '555555', 'Away');
  await sendCode(engine, '555555');
  const afterResend = await pairWith(main, '555555', 'Away');
  check('the code must be sent again after the engine reconnects', beforeResend.status === 400 && afterResend.status === 200 && Boolean(afterResend.json?.token), JSON.stringify([beforeResend.status, afterResend.status]));
  const lockAddress = nextPhoneAddress();
  const lockMisses = [];
  for (let i = 0; i < 5; i += 1) lockMisses.push((await pairWith(main, '000001', 'Locked', lockAddress)).status);
  await sendCode(engine, '888888');
  const lockedRight = await pairWith(main, '888888', 'Locked', lockAddress);
  const clearPair = await pairWith(main, '888888', 'Clear');
  check('five wrong codes from one address give 429 for the right code too', lockMisses.every((s) => s === 400) && lockedRight.status === 429 && lockedRight.json?.message === TOO_MANY_CODES, JSON.stringify([lockMisses, lockedRight.status, lockedRight.json]));
  check('another address still pairs normally while one address is locked', clearPair.status === 200 && Boolean(clearPair.json?.token), JSON.stringify([clearPair.status, clearPair.json]));
  // ------------------------------------------------------------------ restore on a second relay
  const restore = await startRelay({ ENGINE_IDLE_MS: '600000', ENGINE_SWEEP_MS: '500', ENGINE_START_TIMEOUT_MS: '2000' });
  const restoreEngine = new FakeEngine(restore, { id: engine.id, secret: engine.secret, name: 'DESKTOP-7' });
  await restoreEngine.open(savedPhones);
  const restoredStatus = await getStatus(restore, mainToken);
  check('a hello phone list restores phones on a second relay copy', restoredStatus.status === 200 && restoredStatus.json?.paired === true && restoredStatus.json?.engine?.name === 'DESKTOP-7' && restoredStatus.json?.engine?.online === true, JSON.stringify(restoredStatus.json));
  // ------------------------------------------------------------------ status and forget
  const statusNone = await getStatus(main);
  check('status without a token is unpaired with no engine', statusNone.status === 200 && statusNone.json?.paired === false && statusNone.json?.engine === null, JSON.stringify(statusNone.json));
  const statusOnline = await getStatus(main, mainToken);
  check('status with a token reports the paired engine online', statusOnline.status === 200 && statusOnline.json?.paired === true && statusOnline.json?.engine?.name === 'DESKTOP-7' && statusOnline.json?.engine?.online === true, JSON.stringify(statusOnline.json));
  const unknownToken = await getStatus(main, 'A'.repeat(43));
  check('an unknown token is 401 with the unpaired sentence', unknownToken.status === 401 && unknownToken.json?.message === UNKNOWN_PHONE, JSON.stringify([unknownToken.status, unknownToken.json]));
  await sendCode(engine, '777777');
  const forgetPair = await pairWith(main, '777777', 'ForgetMe');
  const forgetPhone = (await engine.next((f) => f.t === 'phone.paired' && f.phone?.name === 'ForgetMe', 2000)).phone;
  const forgetToken = forgetPair.json?.token;
  const deletePair = await req(main, 'DELETE', '/engine/pair', { token: forgetToken });
  const forgottenFrame = await engine.next((f) => f.t === 'phone.forgotten' && f.id === forgetPhone.id, 2000).catch(() => null);
  check('DELETE /engine/pair is 204 and the engine receives phone.forgotten', deletePair.status === 204 && forgottenFrame?.id === forgetPhone.id, JSON.stringify([deletePair.status, forgottenFrame]));
  const afterForget = await getStatus(main, forgetToken);
  check('a forgotten token is 401 afterwards', afterForget.status === 401 && afterForget.json?.message === UNKNOWN_PHONE, JSON.stringify([afterForget.status, afterForget.json]));
  const forgetEngine = new FakeEngine(main, { name: 'FORGET-PC' });
  await forgetEngine.open();
  const [f1Token, f2Token] = await pairMany(forgetEngine, ['ForgetOne', 'ForgetTwo']);
  const fStart = await engineStart(forgetEngine, main, f1Token, MAG('forget-stream'));
  await pause(25);
  forgetEngine.send({ t: 'phones.forget' });
  const fStop = await forgetEngine.next((f) => f.t === 'stream.stop' && f.id === fStart.frame.id, 2000).catch(() => null);
  const f1After = await getStatus(main, f1Token);
  const f2After = await getStatus(main, f2Token);
  check('phones.forget from the engine makes every token 401', f1After.status === 401 && f2After.status === 401 && f1After.json?.message === UNKNOWN_PHONE, JSON.stringify([f1After.status, f2After.status]));
  check("phones.forget from the engine stops that engine's streams", fStop?.id === fStart.frame.id);
  await forgetEngine.close();
  // ------------------------------------------------------------------ streams
  const noTokenStream = await req(main, 'POST', '/engine/streams', { body: { magnet: MAG('no-token'), fileIdx: 0, filename: 'x.mkv' } });
  check('starting a stream without a token is 401', noTokenStream.status === 401, String(noTokenStream.status));
  const streamMagnet = MAG('movie');
  const streamStart = await engineStart(engine, main, mainToken, streamMagnet, { fileIdx: 2, filename: 'Movie.mkv' });
  const stream = streamStart.response.json;
  const streamToken = /\/engine\/([0-9a-f]{32})\/media$/.exec(stream?.url || '')?.[1];
  check('starting a stream answers 201 with id, url, size, mime and fileIdx', streamStart.response.status === 201 && /^[0-9a-f]{32}$/.test(stream?.id || '') && streamToken && stream.url === `${main.base}/engine/${streamToken}/media` && streamToken !== stream.id && stream?.size === MEDIA_SIZE && stream?.mime === 'video/mp4' && stream?.fileIdx === 2, JSON.stringify(stream));
  check('the engine receives stream.start exactly as sent', streamStart.frame.magnet === streamMagnet && streamStart.frame.fileIdx === 2 && streamStart.frame.filename === 'Movie.mkv' && typeof streamStart.frame.phone === 'string', JSON.stringify(streamStart.frame));
  engine.onStart = (frame) => { engine.onStart = null; engine.send({ t: 'stream.failed', id: frame.id, message: 'The torrent has no metadata.' }); return true; };
  const failedStart = await start(main, mainToken, MAG('fail'), 1, 'Fail.mkv');
  check('stream.failed from the engine answers 422 with its message', failedStart.status === 422 && failedStart.json?.message === 'The torrent has no metadata.', JSON.stringify(failedStart.json));
  for (const [label, ready] of [['bad size', { size: -1, mime: 'video/mp4', fileIdx: 0 }], ['bad mime', { size: 100, mime: 'not a mime', fileIdx: 0 }]]) {
    engine.onStart = (frame) => { engine.onStart = null; engine.send({ t: 'stream.ready', id: frame.id, ...ready }); return true; };
    const bad = await engineStart(engine, main, mainToken, MAG(`bad-ready-${label}`));
    const stopped = await engine.next((f) => f.t === 'stream.stop' && f.id === bad.frame.id, 1500).catch(() => null);
    check(`stream.ready with a ${label} is 422 and the engine gets stream.stop`, bad.response.status === 422 && Boolean(stopped), JSON.stringify([bad.response.status, bad.frame.id]));
  }
  const unknownReadyId = 'f'.repeat(32);
  engine.send({ t: 'stream.ready', id: unknownReadyId, size: 10, mime: 'audio/mpeg', fileIdx: 0 });
  const unknownStop = await engine.next((f) => f.t === 'stream.stop' && f.id === unknownReadyId, 1500).catch(() => null);
  check('stream.ready for an unknown id gets stream.stop', unknownStop?.id === unknownReadyId);
  const away = await phoneEngine(main, 'AwayPhone', 'AWAY-PC');
  await away.eng.close();
  await waitFor(async () => (await getStatus(main, away.token)).json?.engine?.online === false, 2000);
  const awayStatus = await getStatus(main, away.token);
  check('status reports the engine offline when it is away', awayStatus.status === 200 && awayStatus.json?.paired === true && awayStatus.json?.engine?.online === false, JSON.stringify(awayStatus.json));
  const offlineStart = await start(main, away.token, MAG('offline'));
  check('starting a stream with the engine offline is 503', offlineStart.status === 503 && offlineStart.json?.message === OFFLINE, JSON.stringify([offlineStart.status, offlineStart.json]));
  const drop = await phoneEngine(main, 'DropPhone', 'DROP-PC');
  drop.eng.onStart = () => true;
  const dropReq = start(main, drop.token, MAG('drop'));
  const dropStart = await waitFor(() => drop.eng.starts[0], 2000);
  await drop.eng.close();
  const dropResult = await dropReq;
  check('an engine that goes away during a start makes that start fail with 503', dropStart && dropResult.status === 503 && dropResult.json?.message === OFFLINE, JSON.stringify([dropStart?.id, dropResult.status, dropResult.json]));
  engine.onStart = () => true;
  const timeoutStarted = Date.now();
  const timeoutReq = start(main, mainToken, MAG('timeout'));
  const timeoutFrame = await engine.next((f) => f.t === 'stream.start' && f.magnet === MAG('timeout'), 2000);
  const timeoutResult = await timeoutReq;
  const timeoutStop = await engine.next((f) => f.t === 'stream.stop' && f.id === timeoutFrame.id, 1500).catch(() => null);
  engine.onStart = null;
  check('a start that outruns ENGINE_START_TIMEOUT_MS is 504 and the engine gets stream.stop', timeoutResult.status === 504 && timeoutResult.json?.message === START_TOO_LONG && Boolean(timeoutStop) && Date.now() - timeoutStarted >= 1300, JSON.stringify([timeoutResult.status, timeoutResult.json, Boolean(timeoutStop), Date.now() - timeoutStarted]));
  const abortBody = JSON.stringify({ magnet: MAG('abort'), fileIdx: 0, filename: 'Abort.mkv' });
  engine.onStart = () => true;
  const abortReq = http.request(`${main.base}/engine/streams`, { method: 'POST', headers: { 'content-type': 'application/json', authorization: `Bearer ${mainToken}`, 'content-length': Buffer.byteLength(abortBody) } });
  abortReq.on('error', () => {});
  abortReq.end(abortBody);
  const abortFrame = await engine.next((f) => f.t === 'stream.start' && f.magnet === MAG('abort'), 2000);
  abortReq.destroy();
  const abortStop = await engine.next((f) => f.t === 'stream.stop' && f.id === abortFrame.id, 2000).catch(() => null);
  check('a phone that disconnects before the answer makes the relay send stream.stop', abortStop?.id === abortFrame.id, JSON.stringify(abortStop));
  engine.send({ t: 'stream.ready', id: abortFrame.id, size: 100, mime: 'video/mp4', fileIdx: 0 });
  const lateStop = await engine.next((f) => f.t === 'stream.stop' && f.id === abortFrame.id, 2000).catch(() => null);
  engine.onStart = null;
  check('a late stream.ready for an aborted start gets another stream.stop', lateStop?.id === abortFrame.id, JSON.stringify(lateStop));
  // ------------------------------------------------------------------ media
  const mediaPath = new URL(stream.url).pathname;
  const asFile = (from, to = MEDIA_SIZE) => FILE.subarray(from, to);
  const probe = await mediaGet(main, stream.url, 'bytes=0-1');
  check('media bytes=0-1 is a 206 with two correct bytes', probe.status === 206 && probe.headers['content-range'] === `bytes 0-1/${MEDIA_SIZE}` && probe.buffer.equals(asFile(0, 2)), JSON.stringify([probe.status, probe.headers]));
  const head = await req(main, 'HEAD', mediaPath);
  check('media HEAD is 200 with the content length and no body', head.status === 200 && head.headers['content-length'] === String(MEDIA_SIZE) && head.buffer.length === 0, JSON.stringify([head.status, head.headers, head.buffer.length]));
  const noRange = await mediaGet(main, stream.url);
  check('media with no Range is the whole file with 200', noRange.status === 200 && noRange.headers['content-length'] === String(MEDIA_SIZE) && noRange.buffer.equals(asFile(0)), JSON.stringify([noRange.status, noRange.headers, noRange.buffer.length]));
  const wholeRange = await mediaGet(main, stream.url, 'bytes=0-');
  check('media bytes=0- is a 206 with the whole file', wholeRange.status === 206 && wholeRange.headers['content-range'] === `bytes 0-${MEDIA_SIZE - 1}/${MEDIA_SIZE}` && wholeRange.buffer.equals(asFile(0)), JSON.stringify([wholeRange.status, wholeRange.headers, wholeRange.buffer.length]));
  const midFrom = 3 * 1024 * 1024;
  const mid = await mediaGet(main, stream.url, `bytes=${midFrom}-${midFrom + 999}`);
  check('media middle range returns the right bytes', mid.status === 206 && mid.buffer.equals(asFile(midFrom, midFrom + 1000)), JSON.stringify([mid.status, mid.buffer.length]));
  const earlierFrom = 512 * 1024;
  const earlier = await mediaGet(main, stream.url, `bytes=${earlierFrom}-${earlierFrom + 511}`);
  check('media out-of-order earlier range returns the right bytes', earlier.status === 206 && earlier.buffer.equals(asFile(earlierFrom, earlierFrom + 512)), JSON.stringify([earlier.status, earlier.buffer.length]));
  const suffix = await mediaGet(main, stream.url, 'bytes=-10');
  check('media suffix range bytes=-10 returns the last ten bytes', suffix.status === 206 && suffix.headers['content-range'] === `bytes ${MEDIA_SIZE - 10}-${MEDIA_SIZE - 1}/${MEDIA_SIZE}` && suffix.buffer.equals(asFile(MEDIA_SIZE - 10)), JSON.stringify([suffix.status, suffix.headers]));
  const beyond = await mediaGet(main, stream.url, 'bytes=999999999-');
  check('media bytes beyond the end is 416 with Content-Range bytes */size', beyond.status === 416 && beyond.headers['content-range'] === `bytes */${MEDIA_SIZE}`, JSON.stringify([beyond.status, beyond.headers]));
  const multi = await mediaGet(main, stream.url, 'bytes=0-1,4-5');
  check('a multi-range request is 416', multi.status === 416, String(multi.status));
  const unknownMedia = await req(main, 'GET', `/engine/${'0'.repeat(32)}/media`);
  check('media with an unknown token is 404', unknownMedia.status === 404, String(unknownMedia.status));
  const stopped = await engineStart(engine, main, mainToken, MAG('stop-me'));
  const stoppedId = stopped.response.json?.id;
  const deleteStream = await stopStream(main, mainToken, stoppedId);
  const stoppedStop = await engine.next((f) => f.t === 'stream.stop' && f.id === stoppedId, 1500).catch(() => null);
  const stoppedMedia = await mediaGet(main, stopped.response.json.url);
  check('a token for a stopped stream is 404 and the engine is told to stop', deleteStream.status === 204 && stoppedMedia.status === 404 && stoppedStop?.id === stoppedId, JSON.stringify([deleteStream.status, stoppedMedia.status, Boolean(stoppedStop)]));
  for (const [label, end] of [
    ['short read', (frame) => ({ t: 'stream.end', rid: frame.rid })],
    ['stream.end with error', (frame) => ({ t: 'stream.end', rid: frame.rid, error: 'disk read failed' })],
  ]) {
    const broken = await engineStart(engine, main, mainToken, MAG(label));
    const brokenId = broken.response.json?.id;
    engine.onRead = (f) => { if (f.id !== brokenId || f.offset !== 0) { engine.serveRead(f); return true; } engine.sendData(f.rid, FILE.subarray(f.offset, f.offset + 1000)); engine.send(end(f)); return true; };
    const outcome = await mediaFailure(main.base, new URL(broken.response.json.url).pathname);
    engine.onRead = null;
    check(`media ${label} ends with an error, never a clean end`, outcome.clean === false && outcome.bytes < MEDIA_SIZE, JSON.stringify([outcome.clean, outcome.bytes, outcome.error]));
    await stopStream(main, mainToken, brokenId); await pause(30);
  }
  const orphan = await engineStart(engine, main, mainToken, MAG('orphan'));
  const orphanId = orphan.response.json?.id;
  engine.onRead = (f) => { if (f.id !== orphanId) { engine.serveRead(f); return true; } engine.sendData(0xfffffffe, Buffer.from('not for any read')); engine.serveRead(f); return true; };
  const orphanMedia = await mediaGet(main, orphan.response.json.url, `bytes=0-${MEDIA_SIZE - 1}`);
  engine.onRead = null;
  check('a data frame whose rid names no read is dropped without harm', orphanMedia.status === 206 && orphanMedia.buffer.equals(asFile(0)) && engine.ws?.readyState === WebSocket.OPEN, JSON.stringify([orphanMedia.status, orphanMedia.buffer.length]));
  await stopStream(main, mainToken, orphanId); await stopStream(main, mainToken, stream.id);
  const overflow = await phoneEngine(main, 'OverflowPhone', 'OVERFLOW-PC');
  overflow.eng.size = 1024;
  const overflowStart = await engineStart(overflow.eng, main, overflow.token, MAG('overflow'));
  overflow.eng.onRead = (frame) => { overflow.eng.onRead = null; overflow.eng.sendData(frame.rid, Buffer.alloc(frame.length + 1)); return true; };
  const overflowMedia = mediaFailure(main.base, new URL(overflowStart.response.json.url).pathname);
  const overflowClosed = await Promise.race([overflow.eng.closed, pause(2000).then(() => null)]);
  await overflowMedia;
  check('data for a read that overflows its length closes the engine socket', Boolean(overflowClosed?.closed) && overflowClosed.code === 1008, JSON.stringify(overflowClosed));
  await overflow.eng.close();
  // ------------------------------------------------------------------ read-ahead cache
  engine.size = BIG_SIZE;
  const cacheStream = (await engineStart(engine, main, mainToken, MAG('cache'))).response.json;
  const cacheReads = () => engine.reads.filter((frame) => frame.id === cacheStream?.id).length;
  const cacheProbe = await mediaGet(main, cacheStream.url, 'bytes=0-1');
  const cacheProbeReads = cacheReads();
  const rangeChunks = await mediaGet(main, cacheStream.url, `bytes=0-${3 * CHUNK - 1}`);
  const readsChunks = cacheReads();
  const cacheRepeat = await mediaGet(main, cacheStream.url, `bytes=${CHUNK / 2}-${2 * CHUNK + 99}`);
  const readsRepeat = cacheReads();
  check('a repeated range inside cached chunks causes no new stream.read', cacheProbe.status === 206 && rangeChunks.status === 206 && cacheRepeat.status === 206 && cacheRepeat.buffer.equals(FILE.subarray(CHUNK / 2, 2 * CHUNK + 100)) && readsChunks > cacheProbeReads && readsRepeat === readsChunks, JSON.stringify({ probe: cacheProbe.status, chunks: readsChunks, repeat: readsRepeat }));
  await stopStream(main, mainToken, cacheStream.id);
  const boundedStream = (await engineStart(engine, main, mainToken, MAG('bounded'))).response.json;
  const boundedReads = () => engine.reads.filter((frame) => frame.id === boundedStream?.id).length;
  let reachedBytes = 0; let maxExcess = -Infinity;
  const sampleReadAhead = () => { maxExcess = Math.max(maxExcess, boundedReads() - (Math.ceil(reachedBytes / CHUNK) + 3)); };
  engine.onRead = (frame) => { if (frame.id === boundedStream?.id) setTimeout(sampleReadAhead, 0); engine.serveRead(frame); return true; };
  const boundedMedia = await mediaDrain(main.base, new URL(boundedStream.url).pathname, { range: 'bytes=0-' }, (bytes) => { reachedBytes = bytes; });
  await pause(20); engine.onRead = null;
  check('the read-ahead never exceeds the chunk the viewer reached plus three', maxExcess <= 0 && boundedMedia.status === 206 && boundedMedia.bytes === BIG_SIZE, JSON.stringify({ maxExcess, reads: boundedReads(), bytes: boundedMedia.bytes }));
  await stopStream(main, mainToken, boundedStream.id);
  // ------------------------------------------------------------------ backpressure
  await waitFor(async () => (await req(main, 'GET', '/health')).json?.streams === 0, 2000);
  const bpStream = (await engineStart(engine, main, mainToken, MAG('backpressure'))).response.json;
  const bpReads = () => engine.reads.filter((frame) => frame.id === bpStream?.id).length;
  const bpSocket = connect(main.port, '127.0.0.1');
  bpSocket.on('error', () => {});
  await new Promise((resolve, reject) => { bpSocket.once('connect', resolve); bpSocket.once('error', reject); });
  bpSocket.pause();
  bpSocket.write(`GET ${new URL(bpStream.url).pathname} HTTP/1.1\r\nHost: 127.0.0.1:${main.port}\r\nRange: bytes=0-\r\nConnection: close\r\n\r\n`);
  await waitFor(() => bpReads() >= 1, 3000);
  await pause(800);
  const bpCount1 = bpReads(); await pause(1200); const bpCount2 = bpReads();
  check('backpressure stops the engine reads and stays within the 24 MiB budget', bpCount1 > 0 && bpCount1 === bpCount2 && bpCount2 <= 12, JSON.stringify({ bpCount1, bpCount2 }));
  const bpChunks = []; let bpStatus = ''; let bpHead = Buffer.alloc(0); let bpParsed = false;
  bpSocket.on('data', (chunk) => {
    if (!bpParsed) {
      bpHead = Buffer.concat([bpHead, chunk]);
      const sep = bpHead.indexOf('\r\n\r\n');
      if (sep < 0) return;
      bpParsed = true; bpStatus = bpHead.subarray(0, sep).toString('latin1').split('\r\n')[0];
      chunk = bpHead.subarray(sep + 4);
    }
    if (chunk.length) bpChunks.push(chunk);
  });
  const bpDone = new Promise((resolve) => { bpSocket.once('end', resolve); bpSocket.once('close', resolve); bpSocket.once('error', resolve); });
  bpSocket.resume();
  const bpTimeout = await Promise.race([bpDone.then(() => false), pause(15000).then(() => true)]);
  const bpBody = Buffer.concat(bpChunks);
  check('when the backpressured client reads, the 32 MiB file arrives whole', !bpTimeout && bpStatus.includes(' 206 ') && bpBody.length === BIG_SIZE && bpBody.equals(FILE), JSON.stringify({ status: bpStatus, bytes: bpBody.length, timeout: bpTimeout }));
  bpSocket.destroy();
  await stopStream(main, mainToken, bpStream.id);
  // ------------------------------------------------------------------ idle stop
  const idleRelay = await startRelay({ ENGINE_IDLE_MS: '1800', ENGINE_SWEEP_MS: '250', ENGINE_START_TIMEOUT_MS: '3000' });
  const idle = await phoneEngine(idleRelay, 'IdlePhone', 'IDLE-PC');
  const idleA = (await engineStart(idle.eng, idleRelay, idle.token, MAG('idle-a'))).response.json;
  const idleB = (await engineStart(idle.eng, idleRelay, idle.token, MAG('idle-b'))).response.json;
  let lastIdlePoll = null;
  for (let i = 0; i < 5; i += 1) { lastIdlePoll = await pollStream(idleRelay, idle.token, idleB.id); if (i < 4) await pause(950); }
  await waitFor(() => idle.eng.stops.some((f) => f.id === idleA.id), 800);
  check('a stream nobody asks about is stopped on the engine within a few sweeps', idle.eng.stops.some((f) => f.id === idleA.id), JSON.stringify(idle.eng.stops));
  check('a stream whose status is polled once a second is not stopped', !idle.eng.stops.some((f) => f.id === idleB.id) && lastIdlePoll?.status === 200 && idle.eng.ws?.readyState === WebSocket.OPEN, JSON.stringify([lastIdlePoll?.status, idle.eng.stops]));
  const idleMedia = await mediaGet(idleRelay, idleA.url);
  check('the media token of an idle-stopped stream is 404', idleMedia.status === 404, String(idleMedia.status));
  const idlePollOnline = await pollStream(idleRelay, idle.token, idleA.id);
  await idle.eng.close();
  await waitFor(async () => (await getStatus(idleRelay, idle.token)).json?.engine?.online === false, 2000);
  const idlePollOffline = await pollStream(idleRelay, idle.token, idleA.id);
  check('a stopped stream status is 404 online and 410 offline', idlePollOnline.status === 404 && idlePollOffline.status === 410 && idlePollOffline.json?.message === OFFLINE, JSON.stringify([idlePollOnline.status, idlePollOffline.status, idlePollOffline.json]));
  await idleRelay.child.kill();
  const silentResult = await Promise.race([silentClosed, pause(11500).then(() => null)]);
  check('an engine socket that sends no hello is closed', Boolean(silentResult?.closed) && silentResult.code === 1008, JSON.stringify(silentResult));
  // ------------------------------------------------------------------ status poll
  engine.size = MEDIA_SIZE;
  const statusId = (await engineStart(engine, main, mainToken, MAG('status'))).response.json?.id;
  const statusPoll = await pollStream(main, mainToken, statusId);
  check('status poll answers with the engine stream.state status', statusPoll.status === 200 && statusPoll.json?.status?.phase === 'metadata' && statusPoll.json.status.progress === 0.42 && statusPoll.json.status.peers === 5 && statusPoll.json.status.downloadBytesPerSecond === 4321, JSON.stringify(statusPoll.json));
  engine.onStatus = () => true;
  const fallbackStart = Date.now();
  const fallback = await pollStream(main, mainToken, statusId);
  const fallbackMs = Date.now() - fallbackStart;
  check('status poll falls back to ready when the engine does not answer within 1.5 s', fallback.status === 200 && fallback.json?.status?.phase === 'ready' && fallback.json.status.verifiedBytes === MEDIA_SIZE && fallbackMs >= 1400, JSON.stringify([fallback.status, fallback.json, fallbackMs]));
  engine.onStatus = (frame) => { engine.onStatus = null; engine.send({ t: 'stream.state', id: frame.id, rid: frame.rid, error: 'Torrent is gone.' }); return true; };
  const errorPoll = await pollStream(main, mainToken, statusId);
  const errorStop = await engine.next((f) => f.t === 'stream.stop' && f.id === statusId, 1500).catch(() => null);
  check('stream.state with error makes the status poll 410 with that message', errorPoll.status === 410 && errorPoll.json?.message === 'Torrent is gone.', JSON.stringify([errorPoll.status, errorPoll.json]));
  check('stream.state with error makes the engine stop the stream', errorStop?.id === statusId, JSON.stringify(errorStop));
  // ------------------------------------------------------------------ limits
  await waitFor(async () => (await req(main, 'GET', '/health')).json?.streams === 0, 2000);
  const holdStarts = (eng) => { const held = []; eng.onStart = (frame) => { held.push(frame); return true; }; return held; };
  const readyHeld = (eng, frame) => eng.send({ t: 'stream.ready', id: frame.id, size: MEDIA_SIZE, mime: 'video/mp4', fileIdx: 0 });
  const heldStart = (held, token, magnet) => {
    const promise = start(main, token, magnet);
    return waitFor(() => held.find((f) => f.magnet === magnet), 2000).then((frame) => ({ promise, frame }));
  };
  const lim1 = new FakeEngine(main, { name: 'LIMIT-1' });
  await lim1.open();
  const [tokA, tokB, tokC] = await pairMany(lim1, ['LimitA', 'LimitB', 'LimitC']);
  const held1 = holdStarts(lim1);
  const a1 = await heldStart(held1, tokA, MAG('lim-a1'));
  const a2 = await heldStart(held1, tokA, MAG('lim-a2'));
  const rA3 = await start(main, tokA, MAG('lim-a3'));
  check('starts in flight count towards the two-stream phone limit', rA3.status === 429 && rA3.json?.message === TOO_MANY_STREAMS, JSON.stringify([rA3.status, rA3.json]));
  readyHeld(lim1, a1.frame); readyHeld(lim1, a2.frame);
  const rA1 = await a1.promise, rA2 = await a2.promise;
  const rA4 = await start(main, tokA, MAG('lim-a4'));
  check('two streams per phone get 429 with the stop-one sentence', rA4.status === 429 && rA4.json?.message === TOO_MANY_STREAMS, JSON.stringify([rA4.status, rA4.json]));
  const b1 = await heldStart(held1, tokB, MAG('lim-b1'));
  const b2 = await heldStart(held1, tokB, MAG('lim-b2'));
  const rC1 = await start(main, tokC, MAG('lim-c1'));
  check('starts in flight count towards the four-stream engine limit', rC1.status === 429 && rC1.json?.message === TOO_MANY_STREAMS, JSON.stringify([rC1.status, rC1.json]));
  readyHeld(lim1, b1.frame); readyHeld(lim1, b2.frame);
  const rB1 = await b1.promise, rB2 = await b2.promise;
  const rC2 = await start(main, tokC, MAG('lim-c2'));
  check('four streams per engine get 429 with the stop-one sentence', rC2.status === 429 && rC2.json?.message === TOO_MANY_STREAMS, JSON.stringify([rC2.status, rC2.json]));
  const lim2 = new FakeEngine(main, { name: 'LIMIT-2' });
  await lim2.open();
  const [tokC2, tokD2] = await pairMany(lim2, ['LimitC2', 'LimitD2']);
  const held2 = holdStarts(lim2);
  const c21 = await heldStart(held2, tokC2, MAG('lim-c2-1'));
  readyHeld(lim2, c21.frame); const rC21 = await c21.promise;
  const d21 = await heldStart(held2, tokD2, MAG('lim-d2-1'));
  readyHeld(lim2, d21.frame); const rD21 = await d21.promise;
  const c22 = await heldStart(held2, tokC2, MAG('lim-c2-2'));
  const d22 = await heldStart(held2, tokD2, MAG('lim-d2-2'));
  const lim3 = new FakeEngine(main, { name: 'LIMIT-3' });
  await lim3.open();
  const tokE = (await pairMany(lim3, ['LimitE']))[0];
  const rE1 = await start(main, tokE, MAG('lim-e1'));
  check('starts in flight count towards the eight-stream relay limit', rE1.status === 429 && rE1.json?.message === TOO_MANY_VIEWERS, JSON.stringify([rE1.status, rE1.json]));
  readyHeld(lim2, c22.frame); readyHeld(lim2, d22.frame);
  const rC22 = await c22.promise, rD22 = await d22.promise;
  const rE2 = await start(main, tokE, MAG('lim-e2'));
  check('eight streams per relay across engines get 429 with the viewer sentence', rE2.status === 429 && rE2.json?.message === TOO_MANY_VIEWERS, JSON.stringify([rE2.status, rE2.json]));
  for (const [token, id] of [[tokA, rA1.json?.id], [tokA, rA2.json?.id], [tokB, rB1.json?.id], [tokB, rB2.json?.id], [tokC2, rC21.json?.id], [tokC2, rC22.json?.id], [tokD2, rD21.json?.id], [tokD2, rD22.json?.id]]) await stopStream(main, token, id);
  lim1.close(); lim2.close(); lim3.close();
  await waitFor(async () => (await req(main, 'GET', '/health')).json?.streams === 0, 2000);
  const many = new FakeEngine(main, { name: 'MANY-PHONES' });
  await many.open();
  let manyCount = 0;
  for (let i = 0; i < 16; i += 1) { const paired = await pairOn(many, `Many${i}`); if (paired.r.status === 200 && paired.token) manyCount += 1; }
  check('sixteen phones can pair with one engine', manyCount === 16, String(manyCount));
  await sendCode(many, '987654');
  const seventeenth = await pairWith(main, '987654', 'Seventeen');
  check('a seventeenth phone is refused with the wrong-code sentence', seventeenth.status === 400 && seventeenth.json?.message === WRONG_CODE, JSON.stringify([seventeenth.status, seventeenth.json]));
  const tooBig = await req(main, 'POST', '/engine/pair', { body: { code: '123456', padding: 'x'.repeat(9000) } });
  check('a body over 8 KiB is 413', tooBig.status === 413, String(tooBig.status));
  const notJson = await req(main, 'POST', '/engine/pair', { body: { code: '123456' }, headers: { 'content-type': 'text/plain' } });
  check('a body that is not JSON content-type is 415', notJson.status === 415, String(notJson.status));
  const notObject = await req(main, 'POST', '/engine/streams', { token: mainToken, body: [1, 2, 3] });
  check('a JSON body that is not an object is 400 on /engine/streams', notObject.status === 400, JSON.stringify([notObject.status, notObject.json]));
  // ------------------------------------------------------------------ HTTP hygiene
  const withOrigin = { origin: ORIGIN };
  const hasCors = (r) => r.headers['access-control-allow-origin'] === ORIGIN && /(^|,\s*)Origin(\s*,|$)/i.test(String(r.headers.vary || ''));
  const hStatus = await req(main, 'GET', '/engine/status', { headers: withOrigin });
  const h404 = await req(main, 'GET', '/engine/nope', { headers: withOrigin });
  const h405 = await req(main, 'GET', '/engine/pair', { headers: withOrigin });
  const hMedia404 = await req(main, 'GET', `/engine/${'a'.repeat(32)}/media`, { headers: withOrigin });
  const preflight = await req(main, 'OPTIONS', '/engine/streams', { headers: { origin: ORIGIN, 'access-control-request-method': 'POST' } });
  check('the allowed Origin gets allow-origin and Vary: Origin on every answer', [hStatus, h404, h405, hMedia404, preflight].every(hasCors), JSON.stringify([hStatus, h404, h405, hMedia404, preflight].map((r) => [r.status, r.headers['access-control-allow-origin'], r.headers.vary])));
  check('an OPTIONS preflight from the allowed origin is 204 with methods, headers and max-age', preflight.status === 204 && preflight.headers['access-control-allow-methods'] === 'GET, POST, DELETE' && preflight.headers['access-control-allow-headers'] === 'Authorization, Content-Type' && /^\d+$/.test(String(preflight.headers['access-control-max-age'] || '')), JSON.stringify([preflight.status, preflight.headers]));
  const evil = await req(main, 'GET', '/engine/status', { headers: { origin: 'https://evil.example' } });
  check('any other Origin gets 403 with no CORS header', evil.status === 403 && evil.headers['access-control-allow-origin'] === undefined && evil.headers['access-control-allow-methods'] === undefined && evil.headers['access-control-allow-headers'] === undefined, JSON.stringify([evil.status, evil.headers]));
  const evilOptions = await req(main, 'OPTIONS', '/engine/streams', { headers: { origin: 'https://evil.example', 'access-control-request-method': 'POST' } });
  check('an OPTIONS from another origin carries no CORS header', evilOptions.headers['access-control-allow-origin'] === undefined && evilOptions.headers['access-control-allow-methods'] === undefined && evilOptions.headers['access-control-allow-headers'] === undefined && evilOptions.headers['access-control-max-age'] === undefined, JSON.stringify([evilOptions.status, evilOptions.headers]));
  const unknownA = await req(main, 'GET', '/engine/nope', { headers: withOrigin });
  const unknownB = await req(main, 'GET', '/engine/', { headers: withOrigin });
  check('unknown paths under /engine are 404', unknownA.status === 404 && unknownB.status === 404, JSON.stringify([unknownA.status, unknownB.status]));
  const wrongMethods = [];
  for (const [method, path, token] of [['GET', '/engine/pair'], ['DELETE', '/engine/status'], ['PUT', '/engine/streams', mainToken], ['POST', `/engine/${'a'.repeat(32)}/media`]]) wrongMethods.push((await req(main, method, path, { headers: withOrigin, token })).status);
  check('wrong methods under /engine are 405', wrongMethods.every((s) => s === 405), JSON.stringify(wrongMethods));
  const jsonAnswers = [hStatus, h404, h405, hMedia404];
  check('JSON answers carry cache-control: no-store', jsonAnswers.every((r) => /application\/json/.test(String(r.headers['content-type'] || '')) && r.headers['cache-control'] === 'no-store'), JSON.stringify(jsonAnswers.map((r) => [r.status, r.headers['content-type'], r.headers['cache-control']])));
  // ------------------------------------------------------------------ privacy
  await pause(50);
  const leaked = new Set();
  for (const token of secrets.tokens) if (allOutput.includes(token)) leaked.add('phone token');
  for (const token of secrets.streamTokens) if (allOutput.includes(token)) leaked.add('stream token');
  for (const magnet of secrets.magnets) if (allOutput.includes(magnet)) leaked.add('magnet');
  for (const hash of secrets.hashes) if (allOutput.includes(hash)) leaked.add('token hash');
  check('server output contains no token, stream token, magnet or token hash', secrets.tokens.size > 0 && secrets.streamTokens.size > 0 && secrets.magnets.size > 0 && secrets.hashes.size > 0 && leaked.size === 0, JSON.stringify({ leaked: [...leaked], counts: [secrets.tokens.size, secrets.streamTokens.size, secrets.magnets.size, secrets.hashes.size] }));
  const leakedLine = allOutput.split(/\r?\n/).find((line) => /\/engine\/[0-9a-f]{32}(?:\/|[^0-9a-f]|$)/.test(line));
  check('no logged line mentions a path with a 32-hex token', !leakedLine, leakedLine ? 'found a media path in output' : '');
  // ------------------------------------------------------------------ rooms still work
  const peerOn = (relay, address) => new Promise((resolve, reject) => {
    const ws = new WebSocket(`ws://127.0.0.1:${relay.port}/relay`, { headers: { 'X-Forwarded-For': address } });
    rawSockets.push(ws);
    const messages = makeInbox();
    ws.on('error', () => {});
    ws.on('message', (data, isBinary) => { if (!isBinary) messages.push(JSON.parse(data.toString())); });
    ws.once('open', () => resolve({ ws, wait: (predicate, ms = 2000) => messages.next(predicate, ms) }));
    ws.once('error', reject);
  });
  const roomPeer = (address) => peerOn(main, address);
  const roomHost = await roomPeer(nextPhoneAddress());
  roomHost.ws.send(JSON.stringify({ t: 'create', name: 'Host', code: 'ROOM42' }));
  const hostRoom = await roomHost.wait((m) => m.t === 'room');
  const roomGuest = await roomPeer(nextPhoneAddress());
  roomGuest.ws.send(JSON.stringify({ t: 'join', code: 'ROOM42', name: 'Guest' }));
  const guestRoom = await roomGuest.wait((m) => m.t === 'room');
  check('rooms still work in the same process', hostRoom.code === 'ROOM42' && guestRoom.code === 'ROOM42' && guestRoom.selfName === 'Guest', JSON.stringify([hostRoom, guestRoom]));
  roomHost.ws.close();
  roomGuest.ws.close();
  // ------------------------------------------------------------------ room share
  // "Watch together" hosted on the engine's computer: the room is on this relay from the same
  // address as the engine, and the host's file becomes a stream a guest's video element reads.
  const stranger = new FakeEngine(main, { name: 'STRANGER' });
  await stranger.open();
  stranger.send({ t: 'room.share', rid: 'x1', room: 'SHARE1', magnet: MAG('room'), fileIdx: 1, filename: 'Film.mkv' });
  const strangerAnswer = await stranger.next((f) => f.t === 'room.shared' && f.rid === 'x1', 2000);
  check('a share of a room that does not exist is refused', strangerAnswer.error === NOT_YOUR_ROOM, JSON.stringify(strangerAnswer));
  const shareHost = await roomPeer(engine.address);
  shareHost.ws.send(JSON.stringify({ t: 'create', name: 'Host', code: 'SHARE1' }));
  await shareHost.wait((m) => m.t === 'room');
  const shareGuest = await roomPeer(nextPhoneAddress());
  shareGuest.ws.send(JSON.stringify({ t: 'join', code: 'SHARE1', name: 'Guest' }));
  await shareGuest.wait((m) => m.t === 'room');
  stranger.send({ t: 'room.share', rid: 'x2', room: 'SHARE1', magnet: MAG('room'), fileIdx: 1, filename: 'Film.mkv' });
  const strangerAnswer2 = await stranger.next((f) => f.t === 'room.shared' && f.rid === 'x2', 2000);
  check('a room can be shared only from the computer that hosts it', strangerAnswer2.error === NOT_YOUR_ROOM, JSON.stringify(strangerAnswer2));
  const shareStartWait = engine.next((f) => f.t === 'stream.start' && f.magnet === MAG('room'), 3000);
  engine.send({ t: 'room.share', rid: 'share-1', room: 'share1', magnet: MAG('room'), fileIdx: 1, filename: 'Film.mkv' });
  const shareStart = await shareStartWait;
  const shared = await engine.next((f) => f.t === 'room.shared' && f.rid === 'share-1', 3000);
  secrets.streamTokens.add(new URL(shared.url).pathname.split('/')[2]);
  check('room.share becomes a stream.start for the room, then room.shared with the url',
    shareStart.phone === 'room' && shareStart.fileIdx === 1 && shared.id === shareStart.id && shared.error === undefined
      && /^\/engine\/[0-9a-f]{32}\/media$/.test(new URL(shared.url).pathname) && shared.size === MEDIA_SIZE && shared.mime === 'video/mp4',
    JSON.stringify([shareStart, shared]));
  const shareMedia = await mediaGet(main, shared.url, 'bytes=100-399');
  check('a guest reads the shared stream with a plain range request, no token', shareMedia.status === 206 && shareMedia.buffer.equals(FILE.subarray(100, 400)), JSON.stringify([shareMedia.status, shareMedia.buffer.length]));
  const withUrl = shareGuest.wait((m) => m.t === 'state' && m.seq === 1, 2000);
  shareHost.ws.send(JSON.stringify({ t: 'state', infoHash: MAG('room').slice(-40), fileIdx: 1, title: 'Film', playing: true, position: 10, engineUrl: shared.url, seq: 1 }));
  const seenUrl = await withUrl;
  const withoutUrl = shareGuest.wait((m) => m.t === 'state' && m.seq === 2, 2000);
  shareHost.ws.send(JSON.stringify({ t: 'state', infoHash: MAG('room').slice(-40), fileIdx: 1, title: 'Film', playing: true, position: 12, engineUrl: 'https://evil.example/engine/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa/media', seq: 2 }));
  const seenNoUrl = await withoutUrl;
  check("the host's engineUrl reaches the guests, and only as a media address of this relay", seenUrl.engineUrl === shared.url && seenNoUrl.engineUrl === undefined, JSON.stringify([seenUrl, seenNoUrl]));
  const secondStart = engine.next((f) => f.t === 'stream.start' && f.magnet === MAG('room2'), 3000);
  const firstStopped = engine.next((f) => f.t === 'stream.stop' && f.id === shared.id, 3000);
  engine.send({ t: 'room.share', rid: 'share-2', room: 'SHARE1', magnet: MAG('room2'), fileIdx: 0, filename: null });
  const second = await secondStart;
  await firstStopped;
  const shared2 = await engine.next((f) => f.t === 'room.shared' && f.rid === 'share-2', 3000);
  secrets.streamTokens.add(new URL(shared2.url).pathname.split('/')[2]);
  const oldMedia = await mediaGet(main, shared.url, 'bytes=0-9');
  check('a new share replaces the old one', second.fileIdx === 0 && second.filename === null && shared2.id === second.id && shared2.id !== shared.id && oldMedia.status === 404, JSON.stringify([second, shared2.id, oldMedia.status]));
  const secondStopped = engine.next((f) => f.t === 'stream.stop' && f.id === shared2.id, 3000);
  engine.send({ t: 'room.unshare', id: shared2.id });
  await secondStopped;
  check('room.unshare stops the stream on the engine', (await mediaGet(main, shared2.url, 'bytes=0-9')).status === 404);
  engine.onStart = (frame) => {
    if (frame.magnet !== MAG('room4')) return false;
    engine.send({ t: 'stream.failed', id: frame.id, message: 'This torrent has no playable file.' });
    return true;
  };
  engine.send({ t: 'room.share', rid: 'share-4', room: 'SHARE1', magnet: MAG('room4'), fileIdx: 0, filename: null });
  const failedShare = await engine.next((f) => f.t === 'room.shared' && f.rid === 'share-4', 3000);
  engine.onStart = null;
  check("a share the engine cannot open is refused in the engine's words", failedShare.error === 'This torrent has no playable file.' && failedShare.id === undefined, JSON.stringify(failedShare));
  shareHost.ws.close();
  shareGuest.ws.close();
  await stranger.close();
  // A room's stream is never stopped for being idle while its room exists: its guests ask nothing.
  const roomRelay = await startRelay({ ENGINE_IDLE_MS: '1200', ENGINE_SWEEP_MS: '250', ENGINE_START_TIMEOUT_MS: '3000' });
  const roomEngine = new FakeEngine(roomRelay, { name: 'ROOM-PC' });
  await roomEngine.open();
  const roomOwner = await peerOn(roomRelay, roomEngine.address);
  roomOwner.ws.send(JSON.stringify({ t: 'create', name: 'Host', code: 'SHARE2' }));
  await roomOwner.wait((m) => m.t === 'room');
  const keptStart = roomEngine.next((f) => f.t === 'stream.start', 3000);
  roomEngine.send({ t: 'room.share', rid: 'k1', room: 'SHARE2', magnet: MAG('kept'), fileIdx: 0, filename: null });
  const keptId = (await keptStart).id;
  const kept = await roomEngine.next((f) => f.t === 'room.shared', 3000);
  await pause(2600);
  const keptMedia = await mediaGet(roomRelay, kept.url, 'bytes=0-9');
  check("a room's stream outlives the idle stop while its room exists", !roomEngine.stops.some((f) => f.id === keptId) && keptMedia.status === 206, JSON.stringify([roomEngine.stops, keptMedia.status]));
  roomOwner.ws.close();
  await roomEngine.close();
  // ------------------------------------------------------------------ final health
  const finalHealth = await req(main, 'GET', '/health');
  check('the server process is still alive at the end', main.exited === null && finalHealth.status === 200 && finalHealth.json?.ok === true, JSON.stringify([main.exited, finalHealth.json]));
  check('server output has no uncaught, Unhandled, TypeError or ReferenceError', !/uncaught|Unhandled|TypeError|ReferenceError/.test(allOutput), allOutput.slice(-600));
} catch (error) {
  failed += 1;
  console.log(`FAIL the run stopped early -> ${error.stack || error.message}`);
} finally {
  for (const ws of rawSockets) { try { ws.terminate(); } catch { /* gone */ } }
  for (const item of allEngines) { try { item.ws?.terminate(); } catch { /* gone */ } }
  for (const relay of relays) { try { relay.child.kill(); } catch { /* gone */ } }
}
console.log(failed > 0 ? `engine: ${failed} check(s) failed` : `engine: ${passed} checks passed`);
process.exit(failed > 0 ? 1 : 0);
