// Tandem usage counts: anonymous, tiny, no dependencies (any Node 18+).
// Sits behind nginx and the auth gateway:
//   POST /events                       the app's batch: {install, v, device?, events: [{k, s?, at, r?, t?}]}
//   GET  /stats?from=&to=&tz=          JSON summary for a date range (tandem-telemetry.axolet.com, Discord login)
//   GET  /                             the owner's page (same host)
//   GET  /health
// What is stored: a random install ID the app generates, an event kind, watch or session seconds,
// a millisecond timestamp, and for some kinds the role in a room (host, guest) or the kind of
// title (movie, series). One JSON line per event in data/events.log. The device type the app
// reports (make, model, Android version, chip family, screen size, language, emulator) is kept
// apart, one line per install in data/devices.log, so it never repeats on every event. Never a
// title, a name, an account or an identifier of the phone.
import { createServer } from 'node:http';
import { appendFileSync, mkdirSync, readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { dirname, join } from 'node:path';

const PORT = Number(process.env.PORT) || 8831;
const HERE = dirname(fileURLToPath(import.meta.url));
const LOG_PATH = process.env.TANDEM_TELEMETRY_LOG || join(HERE, 'data', 'events.log');
const DEVICE_PATH = process.env.TANDEM_TELEMETRY_DEVICES || join(dirname(LOG_PATH), 'devices.log');
const PAGE = join(HERE, 'public', 'index.html');
const FONTS = join(HERE, 'public', 'fonts');
const FONT_TYPES = { woff2: 'font/woff2', css: 'text/css; charset=utf-8', txt: 'text/plain; charset=utf-8' };

const MAX_BODY = 64 * 1024;
const MAX_EVENTS_PER_POST = 200;
const MAX_SECONDS_PER_EVENT = { watch: 3_600, 'room-end': 86_400 };
const STALE_MS = 30 * 24 * 3600 * 1000;
const DAY_MS = 24 * 3600 * 1000;
const INSTALL_RE = /^[A-Za-z0-9_-]{8,64}$/;
const VERSION_RE = /^[0-9A-Za-z.\-+]{0,16}$/;
// open: the app came to the foreground. watch: `s` seconds of real playback.
// play: a title started. watched: a title was finished (`t` movie or series).
// room: a watch-together session went live (`r` host or guest). room-end: it ended (`s` seconds).
const KINDS = new Set(['open', 'watch', 'play', 'watched', 'room', 'room-end']);
const SECONDS_KINDS = new Set(['watch', 'room-end']);
const ROLE_RE = /^(host|guest)$/;
const TYPE_RE = /^[a-z]{1,12}$/;
const DEFAULT_TZ = 'Asia/Kolkata';

// ---------- store: the log is the truth, memory is a copy ----------

mkdirSync(dirname(LOG_PATH), { recursive: true });

/** @type {{install: string, kind: string, seconds: number, version: string, at: number}[]} */
let events = [];
const seen = new Set();
const keyOf = (e) => `${e.install}|${e.at}|${e.kind}|${e.seconds}`;

// The latest device type per install, in memory and in its own log (one line per change).
const devices = new Map();

function load() {
  let lines;
  try { lines = readFileSync(LOG_PATH, 'utf8').split('\n'); } catch { lines = []; }
  let dropped = 0;
  for (const line of lines) {
    if (!line) continue;
    let row;
    try { row = JSON.parse(line); } catch { dropped += 1; continue; }
    if (!row || typeof row.install !== 'string' || !KINDS.has(row.kind) || !Number.isInteger(row.at)) { dropped += 1; continue; }
    const e = { install: row.install, kind: row.kind, seconds: Number(row.seconds) || 0, version: String(row.version || '').slice(0, 16), at: row.at, r: row.r, t: row.t };
    const key = keyOf(e);
    if (seen.has(key)) continue;
    seen.add(key);
    events.push(e);
  }
  if (dropped) console.log(`telemetry log: skipped ${dropped} damaged lines`);
}

function loadDevices() {
  let lines;
  try { lines = readFileSync(DEVICE_PATH, 'utf8').split('\n'); } catch { return; }
  for (const line of lines) {
    if (!line) continue;
    try {
      const row = JSON.parse(line);
      if (row && typeof row.install === 'string' && row.d && typeof row.d === 'object') devices.set(row.install, row);
    } catch { /* a damaged line is skipped, like in the event log */ }
  }
}

/** Keeps the newest device type for an install; an unchanged one appends nothing. */
function storeDevice(install, version, device, at) {
  if (!device) return;
  const current = devices.get(install);
  if (current && JSON.stringify(current.d) === JSON.stringify(device)) return;
  const row = { install, at, v: version, d: device };
  appendFileSync(DEVICE_PATH, JSON.stringify(row) + '\n');
  devices.set(install, row);
}

/** Accepts a validated batch; a retry of a batch the app already sent appends nothing. */
function store(batch) {
  const now = Date.now();
  const fresh = [];
  for (const e of batch.events) {
    if (e.at < now - STALE_MS || e.at > now + DAY_MS) continue;
    const row = { install: batch.install, kind: e.k, seconds: e.s || 0, version: batch.v || '', at: e.at };
    if (e.r) row.r = e.r;
    if (e.t) row.t = e.t;
    const key = keyOf(row);
    if (seen.has(key)) continue;
    seen.add(key);
    fresh.push(row);
  }
  if (fresh.length) {
    appendFileSync(LOG_PATH, fresh.map((row) => JSON.stringify(row)).join('\n') + '\n');
    events.push(...fresh);
  }
  storeDevice(batch.install, batch.v, batch.device, now);
  return fresh.length;
}

load();
loadDevices();

// ---------- time zones and days ----------

/** Minutes east of UTC for a zone name at one instant; 0 for anything Intl does not know. */
function zoneOffsetMinutes(tz, atMs) {
  try {
    const parts = new Intl.DateTimeFormat('en-US', { timeZone: tz, timeZoneName: 'shortOffset' })
      .formatToParts(new Date(atMs));
    const name = parts.find((p) => p.type === 'timeZoneName')?.value || '';
    const match = /^GMT([+-])(\d{1,2})(?::(\d{2}))?$/.exec(name);
    if (!match) return 0;
    return (match[1] === '-' ? -1 : 1) * (Number(match[2]) * 60 + Number(match[3] || 0));
  } catch {
    return 0;
  }
}

const DAY_RE = /^\d{4}-\d{2}-\d{2}$/;

function dayStartMs(day, offsetMinutes) {
  return Date.parse(`${day}T00:00:00Z`) - offsetMinutes * 60_000;
}

function parseWindow(query, now) {
  const tz = query.get('tz') || DEFAULT_TZ;
  const offset = zoneOffsetMinutes(tz, now);
  const today = new Date(now + offset * 60_000).toISOString().slice(0, 10);
  const to = query.get('to') || today;
  const from = query.get('from') || today;
  if (!DAY_RE.test(from) || !DAY_RE.test(to) || from > to) {
    const err = new Error('Use from and to as YYYY-MM-DD with from on or before to.');
    err.status = 400;
    throw err;
  }
  const start = dayStartMs(from, offset);
  const end = dayStartMs(to, offset) + DAY_MS;
  if (end - start > 366 * DAY_MS) {
    const err = new Error('A window can be at most 366 days.');
    err.status = 400;
    throw err;
  }
  return { from, to, tz, offsetSeconds: offset * 60, start, end };
}

// ---------- stats ----------

const round = (n) => Math.round(n * 10) / 10;

const percent = (part, whole) => (whole ? Math.round((100 * part) / whole) : 0);

function stats(window) {
  const { from, to, tz, offsetSeconds, start, end } = window;
  const inWindow = events.filter((e) => e.at >= start && e.at < end);
  const dayOf = (at) => new Date(at + offsetSeconds * 1000).toISOString().slice(0, 10);

  // Per day: which installs were active, which watched, which watched together, what played.
  const byDay = new Map();
  for (const e of inWindow) {
    const day = dayOf(e.at);
    let row = byDay.get(day);
    if (!row) byDay.set(day, (row = { users: new Set(), watchers: new Set(), together: new Set(), players: new Set(), seconds: 0, plays: 0, finishes: 0, sessions: 0 }));
    row.users.add(e.install);
    if (e.kind === 'watch' && e.seconds > 0) {
      row.watchers.add(e.install);
      row.seconds += e.seconds;
    }
    if (e.kind === 'room') { row.together.add(e.install); row.sessions += 1; }
    if (e.kind === 'play') { row.plays += 1; row.players.add(e.install); }
    if (e.kind === 'watched') row.finishes += 1;
  }
  // Days with nothing still count, so one quiet day shows as a dip, not a skip.
  const dayCount = Math.round((end - start) / DAY_MS);
  const series = [];
  for (let i = 0; i < dayCount; i += 1) {
    const day = new Date(start + offsetSeconds * 1000 + i * DAY_MS).toISOString().slice(0, 10);
    const row = byDay.get(day);
    const users = row ? row.users.size : 0;
    const seconds = row ? row.seconds : 0;
    series.push({
      day,
      users,
      watchers: row ? row.watchers.size : 0,
      seconds,
      perUser: users ? round(seconds / users) : 0,
      together: row ? row.together.size : 0,
      sessions: row ? row.sessions : 0,
      plays: row ? row.plays : 0,
      finishes: row ? row.finishes : 0,
    });
  }
  const sum = (pick) => series.reduce((total, d) => total + pick(d), 0);
  const windowSeconds = sum((d) => d.seconds);
  const windowUserDays = sum((d) => d.users);
  const peak = series.reduce((max, d) => Math.max(max, d.users), 0);

  const weekStart = end - 7 * DAY_MS;
  const monthStart = end - 30 * DAY_MS;
  const count = (list, kind, match = () => true) => list.reduce((n, e) => n + (e.kind === kind && match(e) ? 1 : 0), 0);
  const installs = (list, match) => {
    const set = new Set();
    for (const e of list) if (match(e)) set.add(e.install);
    return set.size;
  };
  const secondsOf = (list, kind) => list.reduce((total, e) => total + (e.kind === kind ? e.seconds : 0), 0);

  // All-time figures walk every event once: each install's first day and the total watch time.
  const firstAt = new Map();
  const lastAt = new Map();
  const eventCount = new Map();
  const activeDays = new Map(); // install -> Set of day indexes since `start`, for retention
  let allTimeSeconds = 0;
  for (const e of events) {
    const first = firstAt.get(e.install);
    if (first === undefined || e.at < first) firstAt.set(e.install, e.at);
    const last = lastAt.get(e.install);
    if (last === undefined || e.at > last) lastAt.set(e.install, e.at);
    eventCount.set(e.install, (eventCount.get(e.install) || 0) + 1);
    if (e.kind === 'watch') allTimeSeconds += e.seconds;
    if (e.at >= start && e.at < end + 7 * DAY_MS) {
      let days = activeDays.get(e.install);
      if (!days) activeDays.set(e.install, (days = new Set()));
      days.add(Math.floor((e.at - start) / DAY_MS));
    }
  }
  let fresh = 0;
  for (const at of firstAt.values()) if (at >= start && at < end) fresh += 1;

  // Retention: of the installs first seen on a day, the share back the next day and on day 7.
  const cohortSize = (offset) => {
    let installsSeen = 0;
    let back = 0;
    for (const [install, at] of firstAt) {
      const day = Math.floor((at - start) / DAY_MS);
      if (at < start || at >= end || day < 0 || day + offset >= dayCount + 7) continue;
      installsSeen += 1;
      if (activeDays.get(install)?.has(day + offset)) back += 1;
    }
    return { installs: installsSeen, percent: percent(back, installsSeen) };
  };
  const d1 = cohortSize(1);
  const d7 = cohortSize(7);

  const versionUsers = new Map();
  for (const e of inWindow) {
    if (!e.version) continue;
    let set = versionUsers.get(e.version);
    if (!set) versionUsers.set(e.version, (set = new Set()));
    set.add(e.install);
  }
  const versions = [...versionUsers]
    .map(([version, set]) => ({ version, users: set.size }))
    .sort((a, b) => b.users - a.users || (a.version < b.version ? 1 : -1));

  // Devices: the last type each install reported, plus how many installs share each fact. An
  // install that never reported one (older app) counts as unknown instead of being guessed.
  const modelUsers = new Map();
  const androidUsers = new Map();
  const abiUsers = new Map();
  const languageUsers = new Map();
  const installDevices = [];
  let emulators = 0;
  let physical = 0;
  let unknownDevices = 0;
  const bump = (map, name) => { if (name) map.set(name, (map.get(name) || 0) + 1); };
  const ranked = (map) => [...map]
    .map(([name, users]) => ({ name, users }))
    .sort((a, b) => b.users - a.users || a.name.localeCompare(b.name));
  for (const install of firstAt.keys()) {
    const record = devices.get(install);
    if (!record) { unknownDevices += 1; continue; }
    const d = record.d;
    const make = [d.m, d.mo].filter(Boolean).join(' ') || 'Unknown device';
    if (d.em) emulators += 1; else physical += 1;
    bump(modelUsers, make);
    bump(androidUsers, d.os ? `Android ${d.os}` : '');
    bump(abiUsers, d.abi || '');
    bump(languageUsers, d.l || '');
    installDevices.push({
      install,
      device: make,
      android: d.os || '',
      sdk: d.sdk || 0,
      abi: d.abi || '',
      screen: d.w && d.h ? `${d.w} x ${d.h}` : '',
      dpi: d.dpi || 0,
      language: d.l || '',
      emulator: Boolean(d.em),
      version: record.v || '',
      firstSeen: firstAt.get(install),
      lastSeen: lastAt.get(install) ?? firstAt.get(install),
      events: eventCount.get(install) || 0,
    });
  }
  installDevices.sort((a, b) => b.lastSeen - a.lastSeen);

  const per = (seconds, users) => (users ? Math.round(seconds / users) : 0);
  const wau = installs(events, (e) => e.at >= weekStart && e.at < end);
  const mau = installs(events, (e) => e.at >= monthStart && e.at < end);
  const weekSeconds = secondsOf(events.filter((e) => e.at >= weekStart && e.at < end), 'watch');
  const monthSeconds = secondsOf(events.filter((e) => e.at >= monthStart && e.at < end), 'watch');

  const sessions = count(inWindow, 'room');
  const sessionEnds = inWindow.filter((e) => e.kind === 'room-end');
  const togetherSeconds = secondsOf(sessionEnds, 'room-end');
  const plays = count(inWindow, 'play');
  const finishes = count(inWindow, 'watched');

  return {
    from,
    to,
    tz,
    days: dayCount,
    users: {
      dau: dayCount ? round(windowUserDays / dayCount) : 0,
      peakDau: peak,
      wau,
      mau,
      total: firstAt.size,
      newInWindow: fresh,
      d1: d1.percent,
      d7: d7.percent,
      retainedCohort: d1.installs,
    },
    watch: {
      windowSeconds,
      allTimeSeconds,
      perDayUser: per(windowSeconds, windowUserDays),
      perWeekUser: per(weekSeconds, wau),
      perMonthUser: per(monthSeconds, mau),
      perUser: per(allTimeSeconds, firstAt.size),
      weekSeconds,
      monthSeconds,
    },
    together: {
      dau: dayCount ? round(sum((d) => d.together) / dayCount) : 0,
      wau: installs(events, (e) => e.kind === 'room' && e.at >= weekStart && e.at < end),
      mau: installs(events, (e) => e.kind === 'room' && e.at >= monthStart && e.at < end),
      total: installs(events, (e) => e.kind === 'room'),
      sessions,
      hostSessions: count(inWindow, 'room', (e) => e.r === 'host'),
      guestSessions: count(inWindow, 'room', (e) => e.r === 'guest'),
      seconds: togetherSeconds,
      avgSessionSeconds: sessionEnds.length ? round(togetherSeconds / sessionEnds.length) : 0,
    },
    titles: {
      plays,
      finishes,
      completion: percent(finishes, plays),
      movies: count(inWindow, 'watched', (e) => e.t === 'movie'),
      episodes: count(inWindow, 'watched', (e) => e.t === 'series'),
      players: installs(inWindow, (e) => e.kind === 'play'),
    },
    series,
    versions,
    devices: {
      reported: installDevices.length,
      physical,
      emulators,
      unknown: unknownDevices,
      models: ranked(modelUsers),
      android: ranked(androidUsers),
      abi: ranked(abiUsers),
      languages: ranked(languageUsers),
      installs: installDevices,
    },
  };
}

// ---------- ingest validation ----------

/**
 * The device type as the app reports it, kept to plain short strings and small numbers. Junk is
 * dropped field by field, never by rejecting the batch: a lost event would be worse than a
 * missing label, and an odd vendor string must not be able to smuggle anything in.
 */
function cleanDevice(raw) {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return null;
  const str = (v, max) => (typeof v === 'string'
    ? v.replace(/[^\p{L}\p{N} ._+()-]/gu, '').trim().replace(/\s+/g, ' ').slice(0, max)
    : '');
  const int = (v, max) => {
    const n = Number(v);
    return Number.isFinite(n) ? Math.max(0, Math.min(max, Math.round(n))) : 0;
  };
  const device = {
    m: str(raw.m, 24),
    mo: str(raw.mo, 40),
    os: str(raw.os, 12),
    sdk: int(raw.sdk, 99),
    abi: str(raw.abi, 16),
    w: int(raw.w, 10000),
    h: int(raw.h, 10000),
    dpi: int(raw.dpi, 2000),
    l: str(raw.l, 8).toLowerCase(),
    em: raw.em === true,
  };
  return device.mo || device.m || device.os ? device : null;
}

function validBatch(body) {
  if (!body || typeof body !== 'object') return 'Expected a JSON object.';
  const install = body.install;
  const version = body.v ?? '';
  const events = body.events;
  if (typeof install !== 'string' || !INSTALL_RE.test(install)) return 'install must be 8 to 64 letters, digits, - or _.';
  if (typeof version !== 'string' || !VERSION_RE.test(version)) return 'v must be a short version string.';
  if (!Array.isArray(events) || events.length === 0) return 'events must be a non-empty array.';
  if (events.length > MAX_EVENTS_PER_POST) return `events accepts at most ${MAX_EVENTS_PER_POST} per request.`;
  const now = Date.now();
  const cleaned = [];
  for (const e of events) {
    if (!e || typeof e !== 'object') return 'Each event must be an object.';
    if (!KINDS.has(e.k)) return 'k must be one of ' + [...KINDS].join(', ') + '.';
    const s = SECONDS_KINDS.has(e.k) ? Number(e.s ?? 0) : 0;
    const maxSeconds = MAX_SECONDS_PER_EVENT[e.k];
    if (!Number.isInteger(s) || s < 0 || s > maxSeconds) return `s must be 0 to ${maxSeconds} for ${e.k}.`;
    const r = e.r === undefined ? undefined : String(e.r);
    if (r !== undefined && !ROLE_RE.test(r)) return 'r must be host or guest.';
    const t = e.t === undefined ? undefined : String(e.t);
    if (t !== undefined && !TYPE_RE.test(t)) return 't must be a short lowercase word.';
    if (SECONDS_KINDS.has(e.k) && s === 0) continue;
    const at = Number(e.at);
    if (!Number.isInteger(at) || at < now - STALE_MS || at > now + DAY_MS) continue;
    cleaned.push({ k: e.k, s, at, r, t });
  }
  if (cleaned.length === 0) return 'No event in this batch is acceptable.';
  return { install, v: version, device: cleanDevice(body.device), events: cleaned };
}

// ---------- rate limits ----------

const WINDOW_MS = 10 * 60_000;
const buckets = new Map(); // key -> { count, since }

function allow(key, limit) {
  const now = Date.now();
  let bucket = buckets.get(key);
  if (!bucket || now - bucket.since >= WINDOW_MS) {
    bucket = { count: 0, since: now };
    buckets.set(key, bucket);
    if (buckets.size > 10_000) {
      for (const [k, b] of buckets) if (now - b.since >= WINDOW_MS) buckets.delete(k);
    }
  }
  bucket.count += 1;
  return bucket.count <= limit;
}

// ---------- http ----------

const json = (res, code, body) => {
  res.writeHead(code, { 'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store' });
  res.end(JSON.stringify(body));
};

const text = (res, code, body) => {
  res.writeHead(code, { 'content-type': 'text/plain; charset=utf-8', 'cache-control': 'no-store' });
  res.end(body);
};

function readBody(req) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let size = 0;
    req.on('data', (chunk) => {
      size += chunk.length;
      if (size > MAX_BODY) { reject(Object.assign(new Error('Body too large.'), { status: 413 })); req.destroy(); return; }
      chunks.push(chunk);
    });
    req.on('end', () => resolve(Buffer.concat(chunks).toString('utf8')));
    req.on('error', reject);
  });
}

const server = createServer(async (req, res) => {
  const url = new URL(req.url, 'http://localhost');
  try {
    if (req.method === 'GET' && url.pathname === '/health') {
      json(res, 200, { ok: true });
      return;
    }
    if (req.method === 'GET' && url.pathname === '/') {
      res.writeHead(200, { 'content-type': 'text/html; charset=utf-8', 'cache-control': 'no-store' });
      res.end(readFileSync(PAGE));
      return;
    }
    if (req.method === 'GET' && url.pathname.startsWith('/fonts/')) {
      const name = url.pathname.slice('/fonts/'.length);
      if (!/^[A-Za-z0-9.-]+$/.test(name) || name.includes('..')) { text(res, 404, 'Not found.'); return; }
      const ext = name.slice(name.lastIndexOf('.') + 1);
      if (!FONT_TYPES[ext]) { text(res, 404, 'Not found.'); return; }
      let data;
      try { data = readFileSync(join(FONTS, name)); } catch { text(res, 404, 'Not found.'); return; }
      res.writeHead(200, { 'content-type': FONT_TYPES[ext], 'cache-control': ext === 'woff2' ? 'public, max-age=31536000, immutable' : 'no-cache' });
      res.end(data);
      return;
    }
    if (req.method === 'GET' && url.pathname === '/stats') {
      json(res, 200, stats(parseWindow(url.searchParams, Date.now())));
      return;
    }
    if (req.method === 'POST' && url.pathname === '/events') {
      const ip = req.headers['x-forwarded-for']?.toString().split(',')[0].trim() || req.socket.remoteAddress || '?';
      if (!allow(`ip:${ip}`, 600)) { text(res, 429, 'Too many requests.'); return; }
      const raw = await readBody(req);
      let body;
      try { body = JSON.parse(raw); } catch { text(res, 400, 'Not JSON.'); return; }
      const batch = validBatch(body);
      if (typeof batch === 'string') { text(res, 400, batch); return; }
      if (!allow(`install:${batch.install}`, 60)) { text(res, 429, 'Too many requests.'); return; }
      const written = store(batch);
      // A retry of an already-stored batch is a success for the app: it drops the batch either way.
      json(res, 200, { ok: true, stored: written });
      return;
    }
    text(res, 404, 'Not found.');
  } catch (error) {
    const status = error.status || 500;
    if (status === 500) console.error('telemetry request failed', error);
    text(res, status, status === 500 ? 'Something went wrong.' : error.message);
  }
});

server.listen(PORT, '127.0.0.1', () => console.log(`tandem telemetry on 127.0.0.1:${PORT} (${LOG_PATH})`));
