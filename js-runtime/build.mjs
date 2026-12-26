import { build } from 'esbuild';
import fs from 'fs';
const out = '../plugin-runtime/src/main/assets/js';
fs.mkdirSync(out, { recursive: true });
await build({
  entryPoints: ['src/entry.js'], bundle: true, format: 'iife', platform: 'browser',
  target: 'es2020', minify: true, legalComments: 'none', outfile: out + '/libs.js',
  define: { 'process.env.NODE_ENV': '"production"' },
});
fs.copyFileSync('src/bootstrap.js', out + '/bootstrap.js');
console.log('libs.js', (fs.statSync(out + '/libs.js').size / 1024).toFixed(0) + ' KB');
