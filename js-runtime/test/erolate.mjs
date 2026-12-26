import fs from 'fs';
import { newCtx } from './harness.mjs';
const mock = `globalThis.__fetch = async (url, init) => {
  const j = o => JSON.stringify({ status: 200, statusText: 'OK', url, headers: { 'content-type': 'application/json' }, body: JSON.stringify(o) });
  globalThis.__lastInit = init;
  if (url.includes('/api3/searchBooks')) return j({ status: 'success', response: [{ id: 7, t_title: 'Тест', img: 'https://x/c.jpg' }] });
  if (url.includes('/api3/bookChapters')) return j({ response: [{ id: 11, title: 'Глава 1', can_read: true, subscription: 0, cdate: 1700000000, ord: 1, illustrated: true }] });
  if (url.includes('/api3/book?')) return j({ response: { t_title: 'Тест', img: 'c', genres: [{ title: 'Фэнтези' }], tags: [{ name: 'Магия' }], description: '<p>Привет<br>мир</p><div>Второй</div>', author: 'А', status: 'Завершён', rate: { count: 2, sum: 9 } } });
  if (url.includes('/api3/chapter')) return j({ response: { text: '<p>Текст главы</p>' } });
  if (url.endsWith('/html')) return JSON.stringify({ status: 403, statusText: 'Forbidden', url, headers: {}, body: '<html>Just a moment...</html>' });
  throw new Error('unexpected ' + url);
};`;
const c = newCtx(mock);
const code = fs.readFileSync((process.env.LNR_DIR || '../lnr') + '/.js/src/plugins/russian/Erolate[rulate].js', 'utf8');
c.run('__loadPlugin(' + JSON.stringify(code) + ')');
const meta = JSON.parse(c.run('__pluginMeta()'));
console.log('META', meta.id, meta.name, meta.version, Object.keys(meta.filters), meta.hasResolveUrl);
const filters = { ...meta.filters, genres: { ...meta.filters.genres, value: ['2', '14'] } };
console.log('POPULAR', JSON.stringify(c.call('popularNovels', [1, { filters, showLatestNovels: false }])));
console.log('  url:', c.run('1').toString() && '(see below)');
console.log('SEARCH ', JSON.stringify(c.call('searchNovels', ['тест', 1])));
console.log('NOVEL  ', JSON.stringify(c.call('parseNovel', ['7'])));
console.log('CHAPTER', JSON.stringify(c.call('parseChapter', ['7/11'])));
console.log('HEADERS sent:', JSON.stringify(c.run('__lastInit')));
// проверка полифилов
console.log('POLY', JSON.stringify(c.run(`({
  url: new URL('/a b?x=1', 'https://site.org/base/').href,
  usp: new URLSearchParams({a:'1', b:'ж'}).toString(),
  td: new TextDecoder().decode(new TextEncoder().encode('Привет 😀')),
  b64: btoa('hello') + '|' + atob('aGVsbG8='),
  dj: require('dayjs')(1700000000000).format('LL') + ' / ' + require('dayjs')(1700000000000).format('LLL'),
  cheerio: require('cheerio').load('<div><p class=a>x</p><p>y</p></div>')('p').length,
  h2: typeof require('htmlparser2').Parser,
  fd: [...Object.entries(Object.fromEntries(new FormData()))].length,
  abs: require('@libs/isAbsoluteUrl').isUrlAbsolute('//a.b') + ',' + require('@libs/isAbsoluteUrl').isUrlAbsolute('/a')
})`)));
import assert from 'node:assert';
assert.equal(c.call('popularNovels', [1, { filters, showLatestNovels: false }])[0].path, '7');
assert.equal(c.call('parseNovel', ['7']).chapters[0].path, '7/11');
assert.equal(c.call('parseChapter', ['7/11']), '<p>Текст главы</p>');
assert.match(c.run('__lastInit'), /RuLateApp/);
assert.ok(!/accept-encoding/i.test(c.run('__lastInit')));
c.run("globalThis.__r = undefined; require('@libs/fetch').fetchApi('https://x/html').then(r => r.json()).catch(e => { __r = e.message })");
c.rt.executePendingJobs();
assert.match(c.run('__r'), /HTTP 403.*Just a moment/);
c.dispose();
console.log('OK');
