import fs from 'fs';
import { newCtx } from './harness.mjs';
const idx = JSON.parse(fs.readFileSync((process.env.LNR_DIR || '../lnr') + '/.dist/plugins.min.json', 'utf8'));
let ok = 0; const bad = []; const t0 = Date.now();
for (const p of idx) {
  const rel = decodeURIComponent(p.url.split('/plugins/v3.0.0/')[1]);
  try {
    const code = fs.readFileSync((process.env.LNR_DIR || '../lnr') + '/' + rel, 'utf8');
    const c = newCtx();
    try {
      c.run('__loadPlugin(' + JSON.stringify(code) + ')');
      const m = JSON.parse(c.run('__pluginMeta()'));
      if (!m.id || !m.site) throw new Error('bad meta');
      ok++;
    } finally { c.dispose(); }
  } catch (e) { bad.push([p.id, String(e.message).split('\n')[0].slice(0, 120)]); }
}
console.log(`loaded ${ok}/${idx.length} in ${((Date.now() - t0) / 1000).toFixed(0)}s`);
for (const b of bad) console.log(' FAIL', b[0], '-', b[1]);
// komga: site задаёт пользователь, это не ошибка
process.exit(bad.filter(b => b[0] !== 'komga').length ? 1 : 0);
