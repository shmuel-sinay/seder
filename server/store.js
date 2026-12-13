'use strict';
// אחסון תרומות ב-SQLite (node:sqlite). לא נשמר שום פרט מזהה: לא IP, לא כותרות, לא מזהה מכשיר.
const { DatabaseSync } = require('node:sqlite');

const KINDS = ['NEW_SINGER', 'ALIAS', 'CORRECTION'];
const MAX_ITEMS = 100;

function open(path = ':memory:') {
  const db = new DatabaseSync(path);
  db.exec(`CREATE TABLE IF NOT EXISTS items (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    kind TEXT NOT NULL,
    text TEXT NOT NULL,
    singer TEXT NOT NULL,
    count INTEGER NOT NULL DEFAULT 1,
    first_seen TEXT NOT NULL,
    last_seen TEXT NOT NULL,
    status TEXT NOT NULL DEFAULT 'pending',
    sources TEXT NOT NULL DEFAULT 'unknown',
    UNIQUE(kind, text, singer)
  )`);
  // מסד שנוצר לפני תמיכה במקורות (שרת משותף לכמה אפליקציות)
  if (!db.prepare('PRAGMA table_info(items)').all().some((c) => c.name === 'sources')) {
    db.exec("ALTER TABLE items ADD COLUMN sources TEXT NOT NULL DEFAULT 'unknown'");
  }
  return db;
}

// מחרוזת תקינה: 2-80 תווים, בלי תווי בקרה, נתיבים, כתובות, מיילים או סימני סקריפט
function clean(v) {
  if (typeof v !== 'string') return null;
  const s = v.normalize('NFC').replace(/\s+/g, ' ').trim();
  if (s.length < 2 || s.length > 80) return null;
  if (/[\u0000-\u001f\u007f<>{}\\/@]|https?:|www\./i.test(s)) return null;
  return s;
}

/** מאמת חבילת ContributionPack (schema 1) ומחזיר רשימת רשומות מנורמלת, או {error}. */
function validate(pack) {
  if (!pack || typeof pack !== 'object') return { error: 'bad body' };
  if (pack.schema !== 1) return { error: 'unsupported schema' };
  // מקור: שם האפליקציה השולחת. אופציונלי; אותיות לועזיות קטנות, ספרות, מקף וקו תחתון, עד 30 תווים
  let source = 'unknown';
  if (pack.source !== undefined) {
    if (typeof pack.source !== 'string' || !/^[a-z0-9_-]{1,30}$/.test(pack.source)) return { error: 'bad source' };
    source = pack.source;
  }
  const out = [];
  const lists = [pack.newSingers, pack.aliases, pack.corrections];
  for (const l of lists) if (l !== undefined && !Array.isArray(l)) return { error: 'bad lists' };
  const total = (pack.newSingers || []).length + (pack.aliases || []).length + (pack.corrections || []).length;
  if (total === 0) return { error: 'empty' };
  if (total > MAX_ITEMS) return { error: 'too many items' };
  for (const n of pack.newSingers || []) {
    const s = clean(n); if (!s) return { error: 'bad singer' };
    out.push({ kind: 'NEW_SINGER', text: s, singer: s });
  }
  for (const a of pack.aliases || []) {
    const t = clean(a && a.alias), s = clean(a && a.singer); if (!t || !s) return { error: 'bad alias' };
    out.push({ kind: 'ALIAS', text: t, singer: s });
  }
  for (const c of pack.corrections || []) {
    const t = clean(c && c.fileText), s = clean(c && c.singer); if (!t || !s) return { error: 'bad correction' };
    out.push({ kind: 'CORRECTION', text: t, singer: s });
  }
  return { items: out, source };
}

function add(db, items, source = 'unknown', now = new Date()) {
  const ts = now.toISOString();
  const st = db.prepare(`INSERT INTO items(kind,text,singer,count,first_seen,last_seen,sources) VALUES(?,?,?,1,?,?,?)
    ON CONFLICT(kind,text,singer) DO UPDATE SET count = count + 1, last_seen = excluded.last_seen,
      sources = CASE WHEN (',' || sources || ',') LIKE ('%,' || excluded.sources || ',%') THEN sources ELSE sources || ',' || excluded.sources END`);
  db.exec('BEGIN');
  try { for (const i of items) st.run(i.kind, i.text, i.singer, ts, ts, source); db.exec('COMMIT'); } catch (e) { db.exec('ROLLBACK'); throw e; }
  return items.length;
}

/** מה שפורסם (אושר ידנית), בפורמט ContributionPack שהאפליקציה מכירה. תיקוני שם-קובץ גולמיים לא מתפרסמים. */
function approvedPack(db) {
  const rows = db.prepare(`SELECT kind,text,singer FROM items WHERE status='approved' ORDER BY id`).all();
  return {
    schema: 1,
    appVersion: 'server',
    newSingers: rows.filter(r => r.kind === 'NEW_SINGER').map(r => r.singer),
    aliases: rows.filter(r => r.kind === 'ALIAS').map(r => ({ alias: r.text, singer: r.singer })),
    corrections: [],
  };
}

function list(db, status = 'pending', limit = 200) {
  return db.prepare(`SELECT id,kind,text,singer,count,sources,
      (length(sources) - length(replace(sources, ',', '')) + 1) AS distinct_sources, last_seen, status
    FROM items WHERE status=? ORDER BY distinct_sources DESC, count DESC, id LIMIT ?`).all(status, limit);
}

function setStatus(db, ids, status) {
  const st = db.prepare('UPDATE items SET status=? WHERE id=?');
  let n = 0; for (const id of ids) n += Number(st.run(status, id).changes);
  return n;
}

module.exports = { open, validate, add, approvedPack, list, setStatus, KINDS, MAX_ITEMS };
