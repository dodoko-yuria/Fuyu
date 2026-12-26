// Minimal Web APIs required by LNReader plugins but absent in QuickJS.
// Timers use the native __sleep(ms): Promise function.
const g = globalThis;
const def = (name, v) => { if (typeof g[name] === 'undefined') g[name] = v; };

// ---- console ----
// Plugins may call console.error in catch blocks before rethrowing an exception.
// A missing console would mask the original exception.
// Forward messages to the optional native __log(level, text) function.
{
  const fmt = a => { try { return typeof a === 'string' ? a : (a instanceof Error ? (a.stack || a.message) : JSON.stringify(a)); } catch (_) { return String(a); } };
  const mk = level => (...args) => { if (typeof g.__log === 'function') { try { g.__log(level, args.map(fmt).join(' ')); } catch (_) {} } };
  const c = {};
  for (const l of ['log', 'info', 'warn', 'error', 'debug', 'trace']) c[l] = mk(l);
  c.assert = (cond, ...args) => { if (!cond) c.error('Assertion failed:', ...args); };
  def('console', c);
}

// ---- Timers ----
{
  let seq = 1; const live = new Set();
  def('setTimeout', (fn, ms, ...a) => {
    const id = seq++; live.add(id);
    if (typeof __sleep === 'function') __sleep(ms | 0).then(() => { if (live.delete(id)) fn(...a); });
    return id;
  });
  def('clearTimeout', id => { live.delete(id); });
}

// ---- base64 ----
const B64 = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/';
g.__bytesToB64 = u8 => {
  let o = '';
  for (let i = 0; i < u8.length; i += 3) {
    const a = u8[i], b = u8[i + 1], c = u8[i + 2], n = (a << 16) | ((b || 0) << 8) | (c || 0);
    o += B64[n >> 18 & 63] + B64[n >> 12 & 63] + (b === undefined ? '=' : B64[n >> 6 & 63]) + (c === undefined ? '=' : B64[n & 63]);
  }
  return o;
};
g.__b64ToBytes = s => {
  s = String(s).replace(/[\s=]+/g, '');
  const out = new Uint8Array(Math.floor(s.length * 3 / 4)); let p = 0, buf = 0, bits = 0;
  for (let i = 0; i < s.length; i++) {
    const v = B64.indexOf(s[i]); if (v < 0) throw new Error('InvalidCharacterError');
    buf = (buf << 6) | v; bits += 6;
    if (bits >= 8) { bits -= 8; out[p++] = (buf >> bits) & 255; }
  }
  return out.subarray(0, p);
};
def('btoa', s => { s = String(s); const u = new Uint8Array(s.length); for (let i = 0; i < s.length; i++) { const c = s.charCodeAt(i); if (c > 255) throw new Error('InvalidCharacterError'); u[i] = c; } return g.__bytesToB64(u); });
def('atob', s => { const u = g.__b64ToBytes(s); let o = ''; for (let i = 0; i < u.length; i++) o += String.fromCharCode(u[i]); return o; });

// ---- TextEncoder / TextDecoder (utf-8) ----
class TextEncoder {
  get encoding() { return 'utf-8'; }
  encode(s = '') {
    s = String(s); const o = [];
    for (let i = 0; i < s.length; i++) {
      let c = s.codePointAt(i); if (c > 0xffff) i++;
      if (c >= 0xD800 && c <= 0xDFFF) c = 0xFFFD; // одиночный суррогат -> U+FFFD (иначе получались невалидные 3 байта)
      if (c < 0x80) o.push(c);
      else if (c < 0x800) o.push(0xc0 | c >> 6, 0x80 | c & 63);
      else if (c < 0x10000) o.push(0xe0 | c >> 12, 0x80 | c >> 6 & 63, 0x80 | c & 63);
      else o.push(0xf0 | c >> 18, 0x80 | c >> 12 & 63, 0x80 | c >> 6 & 63, 0x80 | c & 63);
    }
    return new Uint8Array(o);
  }
}
class TextDecoder {
  constructor(label = 'utf-8') {
    this.encoding = String(label).toLowerCase();
    if (this.encoding !== 'utf-8' && this.encoding !== 'utf8') throw new RangeError('Unsupported encoding: ' + label);
  }
  decode(input) {
    if (input == null) return '';
    const b = ArrayBuffer.isView(input) ? new Uint8Array(input.buffer, input.byteOffset, input.byteLength) : new Uint8Array(input);
    const n = b.length, u = []; let i = (n >= 3 && b[0] === 0xEF && b[1] === 0xBB && b[2] === 0xBF) ? 3 : 0, out = '';
    const k = x => (x & 0xC0) === 0x80;
    while (i < n) {
      const c = b[i++]; let cp;
      if (c < 0x80) cp = c;
      else if (c >= 0xC2 && c < 0xE0 && i < n && k(b[i])) cp = (c & 31) << 6 | (b[i++] & 63);
      else if (c >= 0xE0 && c < 0xF0 && i + 1 < n && k(b[i]) && k(b[i + 1])) { cp = (c & 15) << 12 | (b[i] & 63) << 6 | (b[i + 1] & 63); i += 2; if (cp < 0x800 || (cp >= 0xD800 && cp <= 0xDFFF)) cp = 0xFFFD; }
      else if (c >= 0xF0 && c < 0xF5 && i + 2 < n && k(b[i]) && k(b[i + 1]) && k(b[i + 2])) { cp = (c & 7) << 18 | (b[i] & 63) << 12 | (b[i + 1] & 63) << 6 | (b[i + 2] & 63); i += 3; if (cp < 0x10000 || cp > 0x10FFFF) cp = 0xFFFD; }
      else cp = 0xFFFD;
      if (cp > 0xFFFF) { cp -= 0x10000; u.push(0xD800 + (cp >> 10), 0xDC00 + (cp & 1023)); } else u.push(cp);
      if (u.length > 8000) { out += String.fromCharCode.apply(null, u); u.length = 0; }
    }
    return out + String.fromCharCode.apply(null, u);
  }
}
def('TextEncoder', TextEncoder); def('TextDecoder', TextDecoder);

// ---- Headers ----
class Headers {
  constructor(init) {
    this._m = new Map();
    if (!init) return;
    if (init instanceof Headers) init.forEach((v, k) => this.append(k, v));
    else if (Array.isArray(init)) init.forEach(([k, v]) => this.append(k, v));
    else Object.keys(init).forEach(k => this.append(k, init[k]));
  }
  append(k, v) { k = String(k).toLowerCase(); v = String(v); this._m.set(k, this._m.has(k) ? this._m.get(k) + ', ' + v : v); }
  set(k, v) { this._m.set(String(k).toLowerCase(), String(v)); }
  get(k) { const v = this._m.get(String(k).toLowerCase()); return v === undefined ? null : v; }
  has(k) { return this._m.has(String(k).toLowerCase()); }
  delete(k) { this._m.delete(String(k).toLowerCase()); }
  forEach(cb, t) { for (const [k, v] of this._m) cb.call(t, v, k, this); }
  entries() { return this._m.entries(); } keys() { return this._m.keys(); } values() { return this._m.values(); }
  [Symbol.iterator]() { return this._m.entries(); }
}
def('Headers', Headers);

// ---- FormData (string values only; bridge serializes multipart) ----
class FormData {
  constructor() { this._e = []; }
  append(n, v) { this._e.push([String(n), (typeof v === 'object' && v !== null) ? v : String(v)]); }
  set(n, v) { this.delete(n); this.append(n, v); }
  get(n) { const e = this._e.find(x => x[0] === String(n)); return e ? e[1] : null; }
  getAll(n) { return this._e.filter(x => x[0] === String(n)).map(x => x[1]); }
  has(n) { return this._e.some(x => x[0] === String(n)); }
  delete(n) { this._e = this._e.filter(x => x[0] !== String(n)); }
  forEach(cb, t) { this._e.forEach(([k, v]) => cb.call(t, v, k, this)); }
  entries() { return this._e.map(x => [x[0], x[1]])[Symbol.iterator](); }
  keys() { return this._e.map(x => x[0])[Symbol.iterator](); }
  values() { return this._e.map(x => x[1])[Symbol.iterator](); }
  [Symbol.iterator]() { return this.entries(); }
}
def('FormData', FormData);

// ---- AbortController ----
class AbortSignal {
  constructor() { this.aborted = false; this.reason = undefined; this.onabort = null; this._l = []; }
  addEventListener(t, fn) { if (t === 'abort') this._l.push(fn); }
  removeEventListener(t, fn) { this._l = this._l.filter(x => x !== fn); }
  throwIfAborted() { if (this.aborted) throw this.reason; }
}
class AbortController {
  constructor() { this.signal = new AbortSignal(); }
  abort(reason) {
    const s = this.signal; if (s.aborted) return;
    s.aborted = true;
    s.reason = reason !== undefined ? reason : Object.assign(new Error('The operation was aborted'), { name: 'AbortError' });
    const ev = { type: 'abort', target: s };
    if (typeof s.onabort === 'function') s.onabort(ev);
    s._l.slice().forEach(fn => fn(ev));
  }
}
def('AbortSignal', AbortSignal); def('AbortController', AbortController);

// ---- Intl (time zone supplied by the host in globalThis.__timeZone) ----
// Use a constructible function rather than method shorthand for new Intl.DateTimeFormat().
def('Intl', {
  DateTimeFormat: function DateTimeFormat() { return { resolvedOptions() { return { timeZone: typeof g.__timeZone === 'string' ? g.__timeZone : 'UTC' }; } }; },
});
