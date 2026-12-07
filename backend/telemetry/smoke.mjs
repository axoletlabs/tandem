// Telemetry smoke test: boots a private server (own port, own throwaway log), posts the shapes
// the app sends and the abuse it should refuse, reads the stats back, then restarts the server
// on the same log to prove the counts survive.
//   node backend/telemetry/smoke.mjs
// Exit code 0 means every line printed ok.

import { spawn } from 'node:child_process';
import { appendFileSync, mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { createServer } from 'node:net';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = dirname(fileURLToPath(import.meta.url));
// Ask the kernel for a free port so the test never collides with a service on this host.
const BASE = await new Promise((resolve, reject) => {
  const probe = createServer();
  probe.once('error', reject);
  probe.listen(0, '127.0.0.1', () => {
    const { port } = probe.address();
    probe.close(() => resolve(`http://127.0.0.1:${port}`));
  });
});
const PORT = Number(new URL(BASE).port);
const dir = mkdtempSync(join(tmpdir(), 'tandem-telemetry-'));
const LOG = join(dir, 'events.log');
const DEVICE_LOG = join(dir, 'devices.log');
// A damaged line from an interrupted write must never stop the server or the counts.
appendFileSync(LOG, '{"install":"broken"\n');

let child = null;
let log = '';
function boot() {
  child = spawn(process.execPath, [join(HERE, 'server.mjs')], {
    env: { ...process.env, PORT: String(PORT), TANDEM_TELEMETRY_LOG: LOG },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  child.stdout.on('data', (d) => { log += d; });
  child.stderr.on('data', (d) => { log += d; });
}
boot();

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let failed = 0;
const check = (name, ok, detail = '') => { console.log(`${ok ? 'ok  ' : 'FAIL'} ${name}${detail ? ' -> ' + detail : ''}`); if (!ok) failed += 1; };

async function up() {
  for (let i = 0; i < 50; i += 1) {
    try { const r = await fetch(`${BASE}/health`); if (r.ok) return true; } catch {}
    await sleep(100);
  }
  return false;
}

const post = (body, headers = {}) => fetch(`${BASE}/events`, { method: 'POST', headers: { 'content-type': 'application/json', ...headers }, body: typeof body === 'string' ? body : JSON.stringify(body) });
const stats = async (q) => { const r = await fetch(`${BASE}/stats${q}`); return { status: r.status, body: r.headers.get('content-type')?.includes('json') ? await r.json() : await r.text() }; };

try {
  check('server boots', await up(), log.trim().split('\n').pop());
  const now = Date.now();
  const yesterday = now - 24 * 3600 * 1000;
  const installA = '11111111-aaaa-4bbb-8ccc-dddddddddddd';
  const installB = '22222222-aaaa-4bbb-8ccc-eeeeeeeeeeee';

  // Two installs: A opened today and yesterday and watched 3 x 60s today; B opened yesterday only.
  let r = await post({ install: installA, v: '0.1.45', events: [{ k: 'open', at: yesterday }, { k: 'watch', s: 60, at: yesterday + 1000 }] });
  check('batch accepted', r.status === 200 && (await r.json()).stored === 2);
  r = await post({ install: installA, v: '0.1.45', events: [{ k: 'open', at: now }, { k: 'watch', s: 60, at: now + 1 }, { k: 'watch', s: 60, at: now + 2 }, { k: 'watch', s: 60, at: now + 3 }] });
  check('second batch accepted', r.status === 200 && (await r.json()).stored === 4);
  r = await post({ install: installB, v: '0.1.44', events: [{ k: 'open', at: yesterday + 5000 }] });
  check('other install accepted', r.status === 200);
  // Device type: stored apart from the events, once per install, only when it changes.
  const deviceA = { m: 'realme', mo: 'RMX3261', os: '11', sdk: 30, abi: 'arm64-v8a', w: 360, h: 780, dpi: 320, l: 'en', em: false };
  const deviceB = { m: 'Google', mo: 'sdk_gphone64_arm64', os: '14', sdk: 34, abi: 'x86_64', w: 411, h: 866, dpi: 420, l: 'en', em: true };
  r = await post({ install: installA, v: '0.1.48', device: deviceA, events: [{ k: 'open', at: now + 5 }] });
  check('device type accepted with a batch', r.status === 200 && (await r.json()).stored === 1);
  r = await post({ install: installB, v: '0.1.48', device: deviceB, events: [{ k: 'open', at: now + 6 }] });
  check('emulator device type accepted', r.status === 200 && (await r.json()).stored === 1);
  r = await post({ install: installA, v: '0.1.48', device: deviceA, events: [{ k: 'open', at: now + 5 }] });
  check('a repeated device report appends nothing', r.status === 200 && readFileSync(DEVICE_LOG, 'utf8').trim().split('\n').length === 2);
  r = await post({ install: installA, v: '0.1.45', events: [{ k: 'open', at: yesterday }, { k: 'watch', s: 60, at: yesterday + 1000 }] });
  check('retry of the same batch stores nothing', r.status === 200 && (await r.json()).stored === 0);

  // Refusals.
  r = await post('not json'); check('bad JSON -> 400', r.status === 400);
  r = await post({ install: 'x', v: '1', events: [{ k: 'open', at: now }] }); check('short install id -> 400', r.status === 400);
  r = await post({ install: installA, v: '1; drop', events: [{ k: 'open', at: now }] }); check('odd version -> 400', r.status === 400);
  r = await post({ install: installA, v: '1', events: [] }); check('empty events -> 400', r.status === 400);
  r = await post({ install: installA, v: '1', events: [{ k: 'tracker', at: now }] }); check('unknown kind -> 400', r.status === 400);
  r = await post({ install: installA, v: '1', events: [{ k: 'watch', s: 999999, at: now }] }); check('huge seconds -> 400', r.status === 400);
  r = await post({ install: installA, v: '1', events: [{ k: 'room-end', at: now + 90, s: 5_400 }] }); check('a long session is fine', r.status === 200 && (await r.json()).stored === 1);
  r = await post({ install: installA, v: '1', events: [{ k: 'watch', s: 5, at: now - 400 * 24 * 3600 * 1000 }] }); check('ancient event ignored -> 400', r.status === 400);
  r = await post({ install: installA, v: '1', events: [{ k: 'open', at: now + 10, title: 'A film I watched', name: 'Ada', account: 'secret' }] });
  check('extra fields dropped', r.status === 200 && (await r.json()).stored === 1);

  // Together, plays and finishes.
  r = await post({ install: installA, v: '0.1.45', events: [
    { k: 'play', at: now + 20, t: 'movie' }, { k: 'watched', at: now + 30, t: 'movie' },
    { k: 'room', at: now + 40, r: 'host' }, { k: 'room-end', at: now + 50, s: 600, r: 'host' },
  ] });
  check('play, watched, room and room-end accepted', r.status === 200 && (await r.json()).stored === 4);
  r = await post({ install: installB, v: '0.1.44', events: [{ k: 'open', at: now + 60 }, { k: 'room', at: now + 70, r: 'guest' }] });
  check('guest session accepted', r.status === 200 && (await r.json()).stored === 2);
  r = await post({ install: installA, v: '1', events: [{ k: 'watched', at: now + 80, t: 'Movie' }] }); check('uppercase type -> 400', r.status === 400);
  r = await post({ install: installA, v: '1', events: [{ k: 'room', at: now + 80, r: 'admin' }] }); check('unknown role -> 400', r.status === 400);
  r = await post({ install: installA, v: '1', events: [{ k: 'play', at: now + 80, s: 5 }] }); check('seconds on a play are ignored', r.status === 200 && (await r.json()).stored === 1);
  r = await post({ install: installA, v: '1', events: [{ k: 'room-end', at: now + 80, s: 0 }] }); check('zero-length session dropped -> 400', r.status === 400);

  // Stats: "today" and "yesterday" in the server's own zone.
  const offsetMin = -new Date(now).getTimezoneOffset();
  const day = (t) => new Date(t + offsetMin * 60_000).toISOString().slice(0, 10);
  const today = day(now);
  const from = day(yesterday);
  const s = await stats(`?from=${from}&to=${today}&tz=UTC`);
  // The UTC window may not line up with the local-zone day names, so query by the days the rows
  // fall into in UTC instead.
  const utcDay = (t) => new Date(t).toISOString().slice(0, 10);
  const fromUtc = utcDay(yesterday);
  const toUtc = utcDay(now);
  const q = await stats(`?from=${fromUtc}&to=${toUtc}&tz=UTC`);
  check('stats -> 200 json', q.status === 200 && typeof q.body === 'object');
  const u = q.body.users, w = q.body.watch;
  check('two installs total', u.total === 2, `total ${u.total}`);
  check('both installs new in window', u.newInWindow === 2, `new ${u.newInWindow}`);
  check('wau and mau hold both installs', u.wau === 2 && u.mau === 2, `wau ${u.wau} mau ${u.mau}`);
  check('240 watch seconds in window', w.windowSeconds === 240, `${w.windowSeconds}`);
  check('all-time watch seconds 240', w.allTimeSeconds === 240, `${w.allTimeSeconds}`);
  check('per user all time 120s', w.perUser === 120, `${w.perUser}`);
  const todayRow = q.body.series.find((d) => d.day === toUtc);
  const yesterdayRow = q.body.series.find((d) => d.day === fromUtc);
  check('today: 2 active, 1 watching, 180s', todayRow.users === 2 && todayRow.watchers === 1 && todayRow.seconds === 180, JSON.stringify(todayRow));
  check('yesterday: 2 active, 1 watching, 60s', yesterdayRow.users === 2 && yesterdayRow.watchers === 1 && yesterdayRow.seconds === 60, JSON.stringify(yesterdayRow));
  check('per day user = 240 / 4 user-days = 60', w.perDayUser === 60, `${w.perDayUser}`);
  check('versions listed, newest build first', q.body.versions.length === 4 && q.body.versions[0].version === '0.1.48' && q.body.versions[0].users === 2, JSON.stringify(q.body.versions));
  check('titles: 2 plays, 1 finish, 1 movie, 100% completion, 1 player', q.body.titles.plays === 2 && q.body.titles.finishes === 1 && q.body.titles.movies === 1 && q.body.titles.completion === 50 && q.body.titles.players === 1, JSON.stringify(q.body.titles));
  check('together: 2 sessions, 1 host, 1 guest, 6000s, avg 3000', q.body.together.sessions === 2 && q.body.together.hostSessions === 1 && q.body.together.guestSessions === 1 && q.body.together.seconds === 6000 && q.body.together.avgSessionSeconds === 3000, JSON.stringify(q.body.together));
  check('together users: 2 total, 1 per day on average', q.body.together.total === 2 && q.body.together.dau === 1 && q.body.together.wau === 2, JSON.stringify(q.body.together));
  check('today row carries together, plays and finishes', todayRow.together === 2 && todayRow.plays === 2 && todayRow.finishes === 1 && todayRow.sessions === 2, JSON.stringify(todayRow));
  check('retention: both installs back the next day', q.body.users.d1 === 100 && q.body.users.retainedCohort === 2, JSON.stringify(q.body.users));
  const dv = q.body.devices;
  check('devices: 2 reported, 1 phone, 1 emulator, none unknown', dv.reported === 2 && dv.physical === 1 && dv.emulators === 1 && dv.unknown === 0, JSON.stringify({ reported: dv.reported, physical: dv.physical, emulators: dv.emulators, unknown: dv.unknown }));
  check('devices: models, android and abi ranked', dv.models.some((x) => x.name === 'realme RMX3261' && x.users === 1) && dv.models.some((x) => x.name === 'Google sdk_gphone64_arm64') && dv.android.some((x) => x.name === 'Android 11') && dv.abi.some((x) => x.name === 'arm64-v8a'), JSON.stringify({ models: dv.models, android: dv.android, abi: dv.abi }));
  const rowA = dv.installs.find((x) => x.install === installA);
  check('devices: per-install row carries the type and the activity', rowA && rowA.device === 'realme RMX3261' && rowA.screen === '360 x 780' && rowA.emulator === false && rowA.events > 0 && rowA.lastSeen >= rowA.firstSeen, JSON.stringify(rowA));
  const deviceLines = readFileSync(DEVICE_LOG, 'utf8').trim().split('\n').map((l) => JSON.parse(l));
  check('device log: one line per install, only the allowed fields', deviceLines.length === 2 && deviceLines.every((x) => ['install', 'at', 'v', 'd'].every((k) => k in x) && Object.keys(x.d).every((k) => ['m', 'mo', 'os', 'sdk', 'abi', 'w', 'h', 'dpi', 'l', 'em'].includes(k))), JSON.stringify(deviceLines[0]));
  const empty = await stats(`?from=${fromUtc}&to=${toUtc}&tz=Asia/Kolkata`);
  check('named zone accepted', empty.status === 200 && empty.body.tz === 'Asia/Kolkata', empty.body.tz);
  const bad = await stats('?from=2026-13-40&to=2026-01-01'); check('bad range -> 400', bad.status === 400);
  const page = await fetch(`${BASE}/`); const html = await page.text();
  check('page served', page.status === 200 && html.includes('Tandem usage') && html.includes('stats?from='));
  const missing = await fetch(`${BASE}/nope`); check('unknown path -> 404', missing.status === 404);

  // The stored lines carry nothing beyond the anonymous fields.
  const lines = readFileSync(LOG, 'utf8').split('\n').filter(Boolean);
  check('19 lines in the log (1 damaged + 18 events)', lines.length === 19, `${lines.length}`);
  const allowed = ['at', 'install', 'kind', 'seconds', 'version', 'r', 't'];
  const stored = lines.slice(1).map((l) => JSON.parse(l));
  check('stored lines hold only the anonymous fields', stored.every((r) => Object.keys(r).every((k) => allowed.includes(k))), JSON.stringify(stored[stored.length - 1]));
  check('role and type travel only with their events', stored.some((r) => r.r === 'host' && r.kind === 'room') && stored.some((r) => r.t === 'movie' && r.kind === 'play') && !stored.some((r) => r.kind === 'open' && (r.r || r.t)));
  check('boot skipped the damaged line', /skipped 1 damaged/.test(log), log.trim().split('\n')[0]);

  // Restart on the same log: every count must come back the same.
  child.kill();
  await sleep(300);
  log = '';
  boot();
  check('server restarts on the same log', await up());
  const again = await stats(`?from=${fromUtc}&to=${toUtc}&tz=UTC`);
  check('counts survive a restart', JSON.stringify(again.body) === JSON.stringify(q.body), `total ${again.body?.users?.total}, seconds ${again.body?.watch?.windowSeconds}`);
  const replay = await post({ install: installA, v: '0.1.45', events: [{ k: 'open', at: yesterday }, { k: 'watch', s: 60, at: yesterday + 1000 }] });
  check('retry after a restart still stores nothing', replay.status === 200 && (await replay.json()).stored === 0);
  check('device types survive a restart', again.body.devices.reported === 2 && again.body.devices.emulators === 1, JSON.stringify(again.body.devices?.models));
  // An OS update or a new phone behind the same install id replaces the type, it does not add a user.
  r = await post({ install: installA, v: '0.1.49', device: { ...deviceA, os: '12', sdk: 31 }, events: [{ k: 'open', at: now + 7 }] });
  const after = await stats(`?from=${fromUtc}&to=${toUtc}&tz=UTC`);
  const rowA2 = after.body.devices.installs.find((x) => x.install === installA);
  check('a changed device type updates the install, not the count', r.status === 200 && after.body.users.total === 2 && after.body.devices.reported === 2 && rowA2.android === '12' && rowA2.sdk === 31, JSON.stringify({ total: after.body.users.total, android: rowA2?.android }));
  // Junk in the device object is trimmed field by field, never a 400.
  r = await post({ install: installA, v: '0.1.49', device: { m: 'realme <script>', mo: 'X'.repeat(99), sdk: 9999, w: -4, em: 'yes' }, events: [{ k: 'open', at: now + 8 }] });
  const junk = await stats(`?from=${fromUtc}&to=${toUtc}&tz=UTC`);
  const rowJunk = junk.body.devices.installs.find((x) => x.install === installA);
  check('junk device fields are cleaned', r.status === 200 && rowJunk.device === 'realme script ' + 'X'.repeat(40) && rowJunk.sdk === 99 && rowJunk.screen === '' && rowJunk.emulator === false, JSON.stringify(rowJunk));
} finally {
  child.kill();
  await sleep(200);
  rmSync(dir, { recursive: true, force: true });
}
console.log(failed ? `${failed} FAILED` : 'all ok');
process.exit(failed ? 1 : 0);
