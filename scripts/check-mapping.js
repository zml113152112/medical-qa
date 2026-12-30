const { Client } = require('pg');
const fs = require('fs');
const path = require('path');

const ROOT = 'D:/git/medical-qa';
const ENTITY_DIR = path.join(ROOT, 'medical-qa-server/src/main/java/com/medical/entity');
const MAPPER_DIR = path.join(ROOT, 'medical-qa-server/src/main/java/com/medical/mapper');
const snake = (s) => s.replace(/([a-z0-9])([A-Z])/g, '$1_$2').toLowerCase();

let pass = 0, fail = 0;
const check = (name, ok, extra = '') => {
  if (ok) { pass++; console.log('  PASS ' + name + (extra ? ' :: ' + extra : '')); }
  else { fail++; console.log('  FAIL ' + name + (extra ? ' :: ' + extra : '')); }
};

function parseEntities() {
  const out = [];
  for (const f of fs.readdirSync(ENTITY_DIR).filter((x) => x.endsWith('.java'))) {
    const src = fs.readFileSync(path.join(ENTITY_DIR, f), 'utf8');
    const m = src.match(/@TableName\(([^)]*)\)/);
    if (!m) continue;
    const t = m[1].match(/"([^"]+)"/);
    const table = t ? t[1] : null;
    const fields = [...src.matchAll(/^\s*private\s+(?:static\s+)?[\w.<>,\[\] ?]+\s+(\w+)\s*;/gm)].map((x) => x[1]);
    out.push({ file: f, table, fields });
  }
  return out;
}

(async () => {
  const entities = parseEntities();
  const c = new Client({ host: '127.0.0.1', port: 55432, user: 'medical_qa', database: 'medical_qa' });
  await c.connect();
  const r = await c.query("SELECT table_name, column_name FROM information_schema.columns WHERE table_schema='public' ORDER BY table_name, ordinal_position");
  const db = new Map();
  for (const row of r.rows) {
    if (!db.has(row.table_name)) db.set(row.table_name, []);
    db.get(row.table_name).push(row.column_name);
  }
  const tables = (await c.query("SELECT table_name FROM information_schema.tables WHERE table_schema='public' AND table_type='BASE TABLE'")).rows.map((x) => x.table_name);

  console.log('=== DB OBJECTS ===');
  console.log('  base tables = ' + tables.length + ', views = ' + [...db.keys()].filter((k) => !tables.includes(k)).length);
  console.log('=== ENTITY <-> COLUMN CHECK ===');
  let totalFields = 0;
  for (const e of entities) {
    const cols = db.get(e.table);
    check('table ' + e.table + ' (' + e.file + ')', !!cols, cols ? cols.length + ' cols' : 'NOT FOUND IN DB');
    if (!cols) continue;
    totalFields += e.fields.length;
    const missing = e.fields.map(snake).filter((f) => !cols.includes(f));
    check('  all ' + e.fields.length + ' entity fields exist in DB', missing.length === 0, missing.length ? 'missing: ' + missing.join(',') : '');
    const unmapped = cols.filter((x) => !e.fields.map(snake).includes(x));
    if (unmapped.length) console.log('       info: DB-only cols -> ' + unmapped.join(','));
  }
  console.log('=== MAPPER CHECK ===');
  const mapperFiles = fs.readdirSync(MAPPER_DIR).filter((x) => x.endsWith('.java'));
  check('mapper count = 17', mapperFiles.length === 17, mapperFiles.length + ' files');
  for (const e of entities) {
    const expected = e.file.replace('.java', 'Mapper.java');
    const p = path.join(MAPPER_DIR, expected);
    const ok = fs.existsSync(p) && /extends BaseMapper<\s*\w+\s*>/.test(fs.readFileSync(p, 'utf8'));
    check('  ' + expected, ok);
  }
  console.log('=== SUMMARY ===');
  console.log('  entities=' + entities.length + ' entityFields=' + totalFields + ' pass=' + pass + ' fail=' + fail);
  console.log(fail === 0 ? 'ALL PASS' : 'HAS FAILURES');
  await c.end();
  process.exit(fail === 0 ? 0 : 1);
})().catch((e) => { console.error('ERROR', e.message); process.exit(1); });
