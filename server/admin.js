'use strict';
// ניהול ידני של תרומות. מריצים על השרת עצמו, אין ממשק ניהול ברשת.
//   node admin.js list [pending|approved|rejected]
//   node admin.js approve <id...>
//   node admin.js reject <id...>
const store = require('./store');
const path = require('node:path');

const db = store.open(process.env.DB_PATH || path.join(__dirname, 'data', 'community.db'));
const [cmd, ...rest] = process.argv.slice(2);

if (cmd === 'list') {
  for (const r of store.list(db, rest[0] || 'pending')) {
    const what = r.kind === 'NEW_SINGER' ? r.text : `${r.text} => ${r.singer}`;
    console.log(`${r.id}\t${r.count}x\t${r.kind}\t${what}`);
  }
} else if (cmd === 'approve' || cmd === 'reject') {
  const ids = rest.map(Number).filter(Number.isInteger);
  console.log(`${store.setStatus(db, ids, cmd === 'approve' ? 'approved' : 'rejected')} updated`);
} else {
  console.log('usage: node admin.js list [status] | approve <id...> | reject <id...>');
  process.exit(1);
}
