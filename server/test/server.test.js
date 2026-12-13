'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const store = require('../store');
const { createServer } = require('../server');

async function withServer(fn, opts) {
  const db = store.open(':memory:');
  const srv = createServer(db, opts);
  await new Promise((r) => srv.listen(0, '127.0.0.1', r));
  const base = `http://127.0.0.1:${srv.address().port}`;
  try { await fn(base, db); } finally { await new Promise((r) => srv.close(r)); }
}
const post = (base, body, headers = { 'Content-Type': 'application/json' }) =>
  fetch(base + '/contributions', { method: 'POST', headers, body: typeof body === 'string' ? body : JSON.stringify(body) });
const pack = (over = {}) => ({ schema: 1, appVersion: '1.1.2', newSingers: ['שם זמר חדש'], aliases: [{ alias: 'מ.ב.ד', singer: 'מרדכי בן דוד' }], corrections: [], ...over });

test('accepts a valid pack and counts repeated contributions', async () => {
  await withServer(async (base, db) => {
    const r1 = await post(base, pack()); assert.equal(r1.status, 200); assert.deepEqual(await r1.json(), { accepted: 2 });
    await post(base, pack());
    const rows = store.list(db, 'pending');
    assert.equal(rows.length, 2);
    assert.ok(rows.every((r) => r.count === 2));
  });
});

test('nothing is public until manually approved', async () => {
  await withServer(async (base, db) => {
    await post(base, pack());
    assert.deepEqual((await (await fetch(base + '/pack')).json()).newSingers, []);
    store.setStatus(db, store.list(db).map((r) => r.id), 'approved');
    const p = await (await fetch(base + '/pack')).json();
    assert.deepEqual(p.newSingers, ['שם זמר חדש']);
    assert.deepEqual(p.aliases, [{ alias: 'מ.ב.ד', singer: 'מרדכי בן דוד' }]);
    assert.deepEqual(p.corrections, []);
  });
});

test('rejects paths, urls, emails, control characters and oversized strings', async () => {
  await withServer(async (base) => {
    for (const bad of ['/sdcard/Music/שיר', 'C:\\שירים', 'http://evil.example', 'me@mail.com', 'שם\u0000זמר', 'א', 'א'.repeat(81), 123, null]) {
      const r = await post(base, pack({ newSingers: [bad], aliases: [] }));
      assert.equal(r.status, 400, String(bad));
    }
  });
});

test('rejects wrong schema, empty pack, too many items, non-json and bad json', async () => {
  await withServer(async (base) => {
    assert.equal((await post(base, pack({ schema: 2 }))).status, 400);
    assert.equal((await post(base, pack({ newSingers: [], aliases: [] }))).status, 400);
    assert.equal((await post(base, pack({ newSingers: Array.from({ length: 101 }, (_, i) => `זמר מספר ${i}`), aliases: [] }))).status, 400);
    assert.equal((await post(base, 'x', { 'Content-Type': 'text/plain' })).status, 415);
    assert.equal((await post(base, '{bad json')).status, 400);
  });
});

test('rejects bodies over 64KB', async () => {
  await withServer(async (base) => {
    const big = JSON.stringify(pack({ newSingers: ['א'.repeat(70_000)] }));
    let status = 0;
    try { status = (await post(base, big)).status; } catch { status = 413; }
    assert.equal(status, 413);
  });
});

test('rate limit: 11th request within an hour is refused, and resets later', async () => {
  let t = 1_000_000;
  await withServer(async (base) => {
    for (let i = 0; i < 10; i++) assert.equal((await post(base, pack())).status, 200);
    assert.equal((await post(base, pack())).status, 429);
    t += 3_600_001;
    assert.equal((await post(base, pack())).status, 200);
  }, { now: () => t });
});

test('unknown routes return 404 and health works', async () => {
  await withServer(async (base) => {
    assert.equal((await fetch(base + '/nope')).status, 404);
    assert.deepEqual(await (await fetch(base + '/health')).json(), { ok: true });
  });
});

test('shared server: same item from two apps merges into one row with both sources', async () => {
  await withServer(async (base, db) => {
    assert.equal((await post(base, pack({ source: 'seder' }))).status, 200);
    assert.equal((await post(base, pack({ source: 'songsorter' }))).status, 200);
    assert.equal((await post(base, pack({ source: 'seder' }))).status, 200);
    const rows = store.list(db, 'pending');
    const singer = rows.find((r) => r.kind === 'NEW_SINGER');
    assert.equal(singer.count, 3);
    assert.deepEqual(singer.sources.split(',').sort(), ['seder', 'songsorter']);
    assert.equal(singer.distinct_sources, 2);
  });
});

test('source is optional (defaults to unknown) but must be a short safe token', async () => {
  await withServer(async (base, db) => {
    assert.equal((await post(base, pack())).status, 200);
    assert.equal(store.list(db, 'pending')[0].sources, 'unknown');
    for (const bad of ['', 'א'.repeat(3), 'UPPER', 'has space', 'x'.repeat(31), '../etc', 5]) {
      assert.equal((await post(base, pack({ source: bad }))).status, 400, String(bad));
    }
  });
});

test('list orders by number of distinct sources first, then count', async () => {
  await withServer(async (base, db) => {
    await post(base, pack({ source: 'seder', newSingers: ['זמר רק אחד'], aliases: [] }));
    await post(base, pack({ source: 'seder', newSingers: ['זמר רק אחד'], aliases: [] }));
    await post(base, pack({ source: 'seder', newSingers: ['זמר משותף'], aliases: [] }));
    await post(base, pack({ source: 'songsorter', newSingers: ['זמר משותף'], aliases: [] }));
    assert.equal(store.list(db, 'pending')[0].text, 'זמר משותף');
  });
});

test('logs only the count and source of accepted contributions, never content or IP', async () => {
  const lines = [];
  await withServer(async (base) => {
    await post(base, pack({ source: 'seder' }));
    await post(base, pack({ schema: 2 }));   // נדחתה: לא נרשמת
  }, { log: (l) => lines.push(l) });
  assert.equal(lines.length, 1);
  assert.match(lines[0], /accepted 2 .*source=seder/);
  const all = lines.join('\n');
  assert.ok(!all.includes('שם זמר חדש') && !all.includes('מרדכי') && !/127\.0\.0\.1|::1/.test(all));
});
