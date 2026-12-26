// Регрессии полифилов и bootstrap. Не требует клона lnreader-plugins.
import assert from 'node:assert';
import { newCtx } from './harness.mjs';

const mock = `globalThis.__fetch = async (url, init) => JSON.stringify({
  status: 200, statusText: 'OK', url, headers: { 'content-type': 'text/html' }, body: '<p>hi</p>' });`;
const c = newCtx(mock);

// console: плагины зовут console.error в catch перед `throw e` — не должно подменять ошибку на ReferenceError
assert.equal(c.run('typeof console'), 'object');
c.run('console.log("a", {b: 1}); console.error(new Error("x")); console.warn("w"); console.assert(false, "m")');
c.run(`globalThis.__logged = []; globalThis.__log = (l, t) => __logged.push(l + ':' + t); console.warn('w', 1)`);
assert.equal(c.run('__logged.join("|")'), 'warn:w 1');
c.run('globalThis.__log = () => { throw new Error("native boom") }; console.error("still fine")'); // ошибка логгера не должна ломать плагин
c.run('delete globalThis.__log');

// глобальный fetch (rainofsnow, ixdzs8)
assert.equal(c.run('typeof fetch'), 'function');
c.run("globalThis.__t = undefined; fetch('https://x/').then(r => r.text()).then(t => { __t = t })");
c.rt.executePendingJobs();
assert.equal(c.run('__t'), '<p>hi</p>');

// Intl.DateTimeFormat: и вызов, и new
c.run('globalThis.__timeZone = "Europe/Moscow"');
assert.equal(c.run('Intl.DateTimeFormat().resolvedOptions().timeZone'), 'Europe/Moscow');
assert.equal(c.run('new Intl.DateTimeFormat().resolvedOptions().timeZone'), 'Europe/Moscow');

// TextEncoder: одиночный суррогат -> U+FFFD (EF BF BD), пара остаётся эмодзи
assert.equal(c.run('Array.from(new TextEncoder().encode("a\\uD800b")).join(",")'), '97,239,191,189,98');
assert.equal(c.run('new TextDecoder().decode(new TextEncoder().encode("Привет 😀"))'), 'Привет 😀');

// __call: undefined от плагина -> 'null', а не undefined
c.run(`__loadPlugin(${JSON.stringify('exports.default = { id: "t", name: "T", site: "https://t", version: "1", async parseChapter() {} }')})`);
assert.equal(c.run('(() => { let r; __call("parseChapter", "[]").then(v => { globalThis.__r = v }); return 1; })()'), 1);
c.rt.executePendingJobs();
assert.equal(c.run('__r'), 'null');

// LNReader pluginError compatibility (no network).
assert.equal(c.run(`(() => {
  const p = require('@libs/pluginError');
  const e = p.httpError(401);
  return e.code === p.PluginError.AuthRequired && e.status === 401 && p.isPluginError(e);
})()`), true);
assert.equal(c.run(`(() => {
  const p = require('@libs/pluginError');
  return p.checkResponse({ok:false,status:404}, {search:true}).status;
})()`), 404);
assert.equal(c.run(`(() => {
  const p = require('@libs/pluginError');
  try { p.checkResponse({ok:false,status:404}, {notFoundCode:p.PluginError.NovelNotFound}); }
  catch (e) { return e.code === p.PluginError.NovelNotFound; }
  return false;
})()`), true);
assert.equal(c.run(`require('@libs/pluginError').isChallengeHtml('<title>Just a moment...</title>')`), true);

// Browser storage must be available during plugin initialization and independent by kind.
// Use synthetic values only; never read a user's browser session in a test.
assert.equal(c.run("typeof require('@libs/storage').localStorage.get()"), 'undefined');
c.run(`globalThis.__webStorageGet = kind => JSON.stringify(kind === 'local' ? {auth:'mock-local'} : {auth:'mock-session'});`);
assert.equal(c.run("require('@libs/storage').localStorage.get().auth"), 'mock-local');
assert.equal(c.run("require('@libs/storage').sessionStorage.get().auth"), 'mock-session');
c.run(`__loadPlugin(${JSON.stringify("exports.default = { id:'t', name:'T', site:'https://t', version:'1', auth:require('@libs/storage').localStorage.get().auth, async parseChapter(){return this.auth;} }")})`);
assert.equal(c.call('parseChapter', []), 'mock-local');
c.run("delete globalThis.__webStorageGet");

c.dispose();
console.log('OK polyfills');
