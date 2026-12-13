'use strict';
// גיבוי מסד התרומות לריפו פרטי ב-GitHub, ושחזור ממנו כשהמסד ריק (בשרת בלי כונן קבוע).
// פועל רק כשמוגדרים GITHUB_TOKEN ו-BACKUP_REPO. הטוקן נשאר בסביבת השרת בלבד ואינו נכתב ללוג.
const { KINDS } = require('./store');

const STATUSES = ['pending', 'approved', 'rejected'];
const COLS = ['kind', 'text', 'singer', 'count', 'first_seen', 'last_seen', 'status', 'sources'];

function dump(db) {
  return db.prepare(`SELECT ${COLS.join(',')} FROM items ORDER BY id`).all().map((r) => ({ ...r }));
}

function checkRow(r) {
  const ok = r && KINDS.includes(r.kind) && STATUSES.includes(r.status) && Number.isInteger(r.count) && r.count >= 1
    && ['text', 'singer', 'first_seen', 'last_seen', 'sources'].every((k) => typeof r[k] === 'string' && r[k].length > 0 && r[k].length <= 400);
  if (!ok) throw new Error('bad backup row');
}

/** משחזר רק למסד ריק. מחזיר כמה רשומות הוכנסו (0 אם המסד כבר מכיל נתונים). */
function restore(db, rows) {
  if (!Array.isArray(rows)) throw new Error('bad backup');
  rows.forEach(checkRow);
  if (db.prepare('SELECT COUNT(*) AS c FROM items').get().c > 0) return 0;
  const st = db.prepare(`INSERT INTO items(${COLS.join(',')}) VALUES(${COLS.map(() => '?').join(',')})`);
  db.exec('BEGIN');
  try { for (const r of rows) st.run(...COLS.map((c) => r[c])); db.exec('COMMIT'); } catch (e) { db.exec('ROLLBACK'); throw e; }
  return rows.length;
}

class GithubBackup {
  constructor({ token, repo, path = 'community-backup.json', fetchImpl = fetch }) {
    if (!token || !/^[\w.-]+\/[\w.-]+$/.test(repo || '')) throw new Error('backup not configured');
    this.token = token; this.url = `https://api.github.com/repos/${repo}/contents/${path}`;
    this.fetch = fetchImpl; this.sha = undefined;
  }

  get headers() {
    return { Authorization: `Bearer ${this.token}`, Accept: 'application/vnd.github+json', 'User-Agent': 'seder-community-backup', 'Content-Type': 'application/json' };
  }

  /** מחזיר רשימת רשומות, או null אם עדיין אין גיבוי. */
  async load() {
    const res = await this.fetch(this.url, { headers: this.headers });
    if (res.status === 404) return null;
    if (!res.ok) throw new Error(`load failed (${res.status})`);
    const j = await res.json();
    this.sha = j.sha;
    return JSON.parse(Buffer.from(String(j.content).replace(/\s/g, ''), 'base64').toString('utf8'));
  }

  async save(rows) {
    const body = { message: 'backup', content: Buffer.from(JSON.stringify(rows), 'utf8').toString('base64') };
    if (this.sha) body.sha = this.sha;
    const res = await this.fetch(this.url, { method: 'PUT', headers: this.headers, body: JSON.stringify(body) });
    if (!res.ok) throw new Error(`save failed (${res.status})`);
    this.sha = (await res.json()).content.sha;
  }
}

/** משחזר אם המסד ריק, ואז בודק כל intervalMs אם משהו השתנה ושומר. intervalMs=0: רק ידנית דרך tick. */
async function start(db, backup, { intervalMs = 300_000, log = console.log } = {}) {
  const safe = (e) => String(e && e.message || e).split(backup.token).join('***');
  let last = null;
  try {
    const rows = await backup.load();
    if (rows) {
      const n = restore(db, rows);
      log(`backup: restored ${n} items`);
    }
  } catch (e) { log(`backup: load error: ${safe(e)}`); }
  last = JSON.stringify(dump(db));
  const tick = async () => {
    try {
      const cur = JSON.stringify(dump(db));
      if (cur === last) return;
      await backup.save(JSON.parse(cur));
      last = cur;
    } catch (e) { log(`backup: save error: ${safe(e)}`); }
  };
  const timer = intervalMs > 0 ? setInterval(tick, intervalMs) : null;
  if (timer) timer.unref();
  return { tick, stop: () => timer && clearInterval(timer) };
}

module.exports = { dump, restore, GithubBackup, start };
