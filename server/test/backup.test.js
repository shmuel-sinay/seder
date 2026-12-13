'use strict';
const test = require('node:test');
const assert = require('node:assert');
const store = require('../store');
const backup = require('../backup');

function seeded() {
  const db = store.open();
  store.add(db, [
    { kind: 'NEW_SINGER', text: 'זמר בדיקה', singer: 'זמר בדיקה' },
    { kind: 'ALIAS', text: 'כינוי בדיקה', singer: 'זמר בדיקה' },
  ], 'app-a', new Date('2026-01-01T00:00:00Z'));
  store.setStatus(db, [1], 'approved');
  return db;
}

// GitHub מדומה: שומר קובץ אחד בזיכרון ומחזיר sha שמשתנה בכל כתיבה
function fakeGithub() {
  const calls = [];
  let file = null, n = 0;
  const fetchImpl = async (url, opts = {}) => {
    calls.push({ url, method: opts.method || 'GET', headers: opts.headers, body: opts.body && JSON.parse(opts.body) });
    if (!opts.method || opts.method === 'GET') {
      if (!file) return { status: 404, ok: false, json: async () => ({}) };
      return { status: 200, ok: true, json: async () => ({ sha: file.sha, content: file.content.replace(/(.{60})/g, '$1\n'), encoding: 'base64' }) };
    }
    const b = JSON.parse(opts.body);
    if (file && b.sha !== file.sha) return { status: 409, ok: false, json: async () => ({}) };
    file = { sha: 'sha' + (++n), content: b.content };
    return { status: 200, ok: true, json: async () => ({ content: { sha: file.sha } }) };
  };
  return { fetchImpl, calls };
}

test('dump and restore round trip keeps status and counts', () => {
  const rows = backup.dump(seeded());
  const db2 = store.open();
  assert.strictEqual(backup.restore(db2, rows), 2);
  assert.deepStrictEqual(store.approvedPack(db2).newSingers, ['זמר בדיקה']);
  assert.strictEqual(store.list(db2, 'pending').length, 1);
});

test('restore never touches a database that already has data', () => {
  const rows = backup.dump(seeded());
  const db2 = seeded();
  assert.strictEqual(backup.restore(db2, rows), 0);
  assert.strictEqual(backup.dump(db2).length, 2);
});

test('restore rejects malformed rows without inserting anything', () => {
  const db2 = store.open();
  const bad = [{ kind: 'NEW_SINGER', text: 'x', singer: 'x', count: 1, first_seen: 'a', last_seen: 'a', status: 'pending', sources: 'a' }, { kind: 'EVIL', text: 'y' }];
  assert.throws(() => backup.restore(db2, bad));
  assert.strictEqual(backup.dump(db2).length, 0);
});

test('github save sends token and content, second save sends previous sha, load reads it back', async () => {
  const gh = fakeGithub();
  const b = new backup.GithubBackup({ token: 'tok123', repo: 'o/r', fetchImpl: gh.fetchImpl });
  assert.strictEqual(await b.load(), null);
  const rows = backup.dump(seeded());
  await b.save(rows);
  await b.save(rows.slice(0, 1));
  const puts = gh.calls.filter(c => c.method === 'PUT');
  assert.strictEqual(puts[0].headers.Authorization, 'Bearer tok123');
  assert.strictEqual(puts[0].body.sha, undefined);
  assert.strictEqual(puts[1].body.sha, 'sha1');
  assert.deepStrictEqual(await b.load(), rows.slice(0, 1));
});

test('start restores into an empty db and saves only when something changed', async () => {
  const gh = fakeGithub();
  const b = new backup.GithubBackup({ token: 't', repo: 'o/r', fetchImpl: gh.fetchImpl });
  await b.save(backup.dump(seeded()));
  const db = store.open();
  const logs = [];
  const s = await backup.start(db, b, { intervalMs: 0, log: (m) => logs.push(m) });
  assert.strictEqual(backup.dump(db).length, 2);
  const putsBefore = gh.calls.filter(c => c.method === 'PUT').length;
  await s.tick();
  assert.strictEqual(gh.calls.filter(c => c.method === 'PUT').length, putsBefore, 'no change, no write');
  store.setStatus(db, [2], 'approved');
  await s.tick();
  assert.strictEqual(gh.calls.filter(c => c.method === 'PUT').length, putsBefore + 1);
  assert.ok(!logs.join('\n').includes('t"'), 'logs have no secrets');
  s.stop();
});

test('a failing backup is logged without the token and does not throw', async () => {
  const b = new backup.GithubBackup({ token: 'SECRET', repo: 'o/r', fetchImpl: async () => { throw new Error('network down SECRET'); } });
  const logs = [];
  const s = await backup.start(store.open(), b, { intervalMs: 0, log: (m) => logs.push(m) });
  await s.tick();
  s.stop();
  assert.ok(logs.length > 0);
  assert.ok(!logs.join('\n').includes('SECRET'));
});
