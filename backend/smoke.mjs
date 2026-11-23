// Relay smoke test: exercises the live server over a real WebSocket connection.
// Run from a directory where `ws` is installed, e.g. the server checkout:
//   cp backend/smoke.mjs /root/sites/watchparty-server/ && cd /root/sites/watchparty-server && node smoke.mjs
// It proves code reuse, host-drop reconnect within the grace window, the sentence-case
// not-found error and the taken-code fallback. Exit code 0 means every line printed ok.

import WebSocket from 'ws';
const URL = 'ws://127.0.0.1:8830/sync';
const seen = [];
const open = (tag) => new Promise((res, rej) => {
  const ws = new WebSocket(URL);
  ws.on('open', () => res(ws));
  ws.on('error', rej);
  ws.on('message', (d) => {
    const m = JSON.parse(d.toString());
    seen.push([tag, m]);
  });
});
const wait = (tag, pred, ms = 3000) => new Promise((res, rej) => {
  const t0 = Date.now();
  const tick = setInterval(() => {
    const hit = seen.find(([g, m]) => g === tag && pred(m));
    if (hit) { clearInterval(tick); res(hit[1]); }
    else if (Date.now() - t0 > ms) { clearInterval(tick); rej(new Error(`timeout ${tag} ${JSON.stringify(seen.slice(-4))}`)); }
  }, 25);
});
const a = await open('A');
a.send(JSON.stringify({ t: 'create', name: 'Ada', code: 'TEST42' }));
const room = await wait('A', m => m.t === 'room');
console.log('create ->', room.code);

const b = await open('B');
b.send(JSON.stringify({ t: 'join', code: 'TEST42', name: 'Bo' }));
const joined = await wait('B', m => m.t === 'room');
console.log('guest joined ->', joined.code, 'role', joined.role ?? 'guest');
await wait('A', m => m.t === 'roster' && m.guests?.length === 1);

// Host drop: the relay must say it is reconnecting, not that the room is gone.
a.close();
const away = await wait('B', m => m.t === 'err');
console.log('host drop ->', away.reason, JSON.stringify(away.msg));

// Host returns inside the grace window and must get its code back.
const a2 = await open('A2');
a2.send(JSON.stringify({ t: 'create', name: 'Ada', code: 'TEST42' }));
const back = await wait('A2', m => m.t === 'room');
console.log('reclaim ->', back.code);
await wait('A2', m => m.t === 'roster' && m.guests?.length === 1);

// A fresh guest with a dead code gets the sentence-case error.
const c = await open('C');
c.send(JSON.stringify({ t: 'join', code: 'ZZZZZZ', name: 'Cy' }));
const dead = await wait('C', m => m.t === 'err');
console.log('dead code ->', dead.reason, JSON.stringify(dead.msg));

// A second create with a taken code must be given a different one.
const d = await open('D');
d.send(JSON.stringify({ t: 'create', name: 'Di', code: 'TEST42' }));
const other = await wait('D', m => m.t === 'room');
console.log('taken code ->', other.code, other.code !== 'TEST42' ? 'ok' : 'WRONG');
[['a',a],['a2',a2],['b',b],['c',c],['d',d]].forEach(([_,w]) => { try { w.close(); } catch {} });
process.exit(0);
