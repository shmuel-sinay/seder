'use strict';
// שרת הקהילה של "מסדר שירים". בלי תלויות חיצוניות. מפרט: ../docs/community-api.md
const http = require('node:http');
const store = require('./store');

const MAX_BODY = 64 * 1024;
const RATE_LIMIT = 10;           // בקשות לשעה לכתובת
const RATE_WINDOW_MS = 3600_000;

function createServer(db, { now = () => Date.now(), log = console.log } = {}) {
  const hits = new Map();        // רק בזיכרון, נמחק באיתחול. לא נכתב לשום מקום.
  const limited = (ip) => {
    const t = now(); const arr = (hits.get(ip) || []).filter(x => t - x < RATE_WINDOW_MS);
    arr.push(t); hits.set(ip, arr);
    if (hits.size > 10_000) for (const [k, v] of hits) if (!v.some(x => t - x < RATE_WINDOW_MS)) hits.delete(k);
    return arr.length > RATE_LIMIT;
  };
  const send = (res, code, obj) => {
    const body = obj === undefined ? '' : JSON.stringify(obj);
    res.writeHead(code, { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store' });
    res.end(body);
  };

  return http.createServer((req, res) => {
    const url = (req.url || '').split('?')[0];
    if (req.method === 'GET' && url === '/health') return send(res, 200, { ok: true });
    if (req.method === 'GET' && url === '/pack') return send(res, 200, store.approvedPack(db));
    if (req.method === 'POST' && url === '/contributions') {
      const ip = String(req.headers['x-forwarded-for'] || req.socket.remoteAddress || '').split(',')[0].trim();
      if (limited(ip)) return send(res, 429, { error: 'rate limit' });
      const ct = String(req.headers['content-type'] || '');
      if (!ct.toLowerCase().startsWith('application/json')) return send(res, 415, { error: 'json only' });
      let size = 0; const chunks = [];
      req.on('data', (c) => {
        size += c.length;
        if (size > MAX_BODY) { send(res, 413, { error: 'too large' }); req.destroy(); return; }
        chunks.push(c);
      });
      req.on('end', () => {
        if (res.writableEnded) return;
        let pack; try { pack = JSON.parse(Buffer.concat(chunks).toString('utf8')); } catch { return send(res, 400, { error: 'bad json' }); }
        const v = store.validate(pack);
        if (v.error) return send(res, 400, { error: v.error });
        const n = store.add(db, v.items, v.source, new Date(now()));
        log(`accepted ${n} items source=${v.source}`);   // רק כמות ומקור: בלי תוכן ובלי IP
        return send(res, 200, { accepted: n });
      });
      return;
    }
    return send(res, 404, { error: 'not found' });
  });
}

module.exports = { createServer };

if (require.main === module) {
  const port = Number(process.env.PORT || 8787);
  const dbPath = process.env.DB_PATH || require('node:path').join(__dirname, 'data', 'community.db');
  require('node:fs').mkdirSync(require('node:path').dirname(dbPath), { recursive: true });
  (async () => {
    const db = store.open(dbPath);
    // גיבוי ל-GitHub (אופציונלי): רק כשמוגדרים GITHUB_TOKEN ו-BACKUP_REPO בסביבת השרת
    if (process.env.GITHUB_TOKEN && process.env.BACKUP_REPO) {
      const backup = require('./backup');
      try {
        await backup.start(db, new backup.GithubBackup({ token: process.env.GITHUB_TOKEN, repo: process.env.BACKUP_REPO }));
        console.log('backup enabled');
      } catch (e) { console.log('backup disabled: bad configuration'); }
    }
    createServer(db).listen(port, () => console.log(`community server on :${port}`));
  })();
}
