// Loaded after libs.js. Native functions supplied by the Kotlin host:
//   __fetch(url, initJson): Promise<string>   -> JSON {status,statusText,url,headers,body|bodyB64}
//   __sleep(ms): Promise<void>
//   __storageGet(key): string|null   __storageSet(key, jsonOrNull): void   (optional)
(function (g) {
  const libs = g.__libs;

  // ---------- @libs/fetch ----------
  function normInit(init) {
    init = init || {};
    const out = { method: String(init.method || 'GET').toUpperCase(), headers: {} };
    if (init.redirect) out.redirect = init.redirect;
    if (init.headers) new Headers(init.headers).forEach((v, k) => { if (k !== 'accept-encoding') out.headers[k] = v; });
    const b = init.body;
    if (b != null) {
      if (typeof b === 'string') out.body = { type: 'text', value: b };
      else if (b instanceof URLSearchParams) {
        out.body = { type: 'text', value: b.toString() };
        if (!out.headers['content-type']) out.headers['content-type'] = 'application/x-www-form-urlencoded;charset=UTF-8';
      } else if (b instanceof FormData) {
        out.body = { type: 'form', parts: b._e.map(([k, v]) => [k, String(v)]) };
        delete out.headers['content-type']; // boundary проставит OkHttp
      } else if (b instanceof ArrayBuffer || ArrayBuffer.isView(b)) {
        const u8 = b instanceof ArrayBuffer ? new Uint8Array(b) : new Uint8Array(b.buffer, b.byteOffset, b.byteLength);
        out.body = { type: 'bytes', b64: g.__bytesToB64(u8) };
      } else out.body = { type: 'text', value: String(b) };
    }
    return out;
  }
  class Blob {
    constructor(parts, opts) {
      const chunks = [];
      for (const p of (parts || [])) {
        if (p instanceof Blob) chunks.push(p._u8);
        else if (p instanceof ArrayBuffer) chunks.push(new Uint8Array(p));
        else if (ArrayBuffer.isView(p)) chunks.push(new Uint8Array(p.buffer, p.byteOffset, p.byteLength));
        else chunks.push(new TextEncoder().encode(String(p)));
      }
      let n = 0; chunks.forEach(c => { n += c.length; });
      const u8 = new Uint8Array(n); let o = 0; chunks.forEach(c => { u8.set(c, o); o += c.length; });
      this._u8 = u8; this.size = n; this.type = opts && opts.type ? String(opts.type).toLowerCase() : '';
    }
    arrayBuffer() { return Promise.resolve(this._u8.buffer.slice(this._u8.byteOffset, this._u8.byteOffset + this._u8.byteLength)); }
    text() { return Promise.resolve(new TextDecoder().decode(this._u8)); }
  }
  // Minimal FileReader for plugins that resolve cover images as data URLs (e.g. Madara).
  class FileReader {
    constructor() { this.result = null; this.error = null; this.readyState = 0; this.onload = null; this.onloadend = null; this.onerror = null; }
    _finish(result, error) {
      Promise.resolve().then(() => {
        this.readyState = 2; this.result = error ? null : result; this.error = error || null;
        const ev = { target: this };
        if (error) { if (typeof this.onerror === 'function') this.onerror(ev); }
        else if (typeof this.onload === 'function') this.onload(ev);
        if (typeof this.onloadend === 'function') this.onloadend(ev);
      });
    }
    readAsDataURL(blob) {
      try { this._finish('data:' + (blob.type || 'application/octet-stream') + ';base64,' + g.__bytesToB64(blob._u8), null); }
      catch (e) { this._finish(null, e); }
    }
    readAsArrayBuffer(blob) { blob.arrayBuffer().then(ab => this._finish(ab, null), e => this._finish(null, e)); }
    readAsText(blob) { blob.text().then(t => this._finish(t, null), e => this._finish(null, e)); }
  }
  // Response.blob() and FileReader share the internal _u8 representation.
  g.Blob = Blob;
  g.FileReader = FileReader;
  const BlobCls = Blob;
  class Response {
    constructor(o) {
      this._o = o; this.status = o.status; this.statusText = o.statusText || '';
      this.ok = o.status >= 200 && o.status < 300; this.url = o.url || o.requestUrl;
      this.headers = new Headers(o.headers || {}); this.bodyUsed = false;
    }
    text() { const o = this._o; return Promise.resolve(o.body != null ? o.body : new TextDecoder().decode(g.__b64ToBytes(o.bodyB64 || ''))); }
    json() {
      return this.text().then(t => {
        try { return JSON.parse(t); } catch (e) {
          throw new Error('Некорректный JSON от ' + this.url + ' (HTTP ' + this.status + '): ' + String(t).slice(0, 160).replace(/\s+/g, ' '));
        }
      });
    }
    arrayBuffer() {
      const o = this._o, u = o.bodyB64 != null ? g.__b64ToBytes(o.bodyB64) : new TextEncoder().encode(o.body || '');
      return Promise.resolve(u.buffer.slice(u.byteOffset, u.byteOffset + u.byteLength));
    }
    blob() { return this.arrayBuffer().then(ab => new BlobCls([ab], { type: this.headers.get('content-type') || '' })); }
    clone() { return new Response(this._o); }
  }
  function fetchApi(url, init) {
    if (init && init.signal && init.signal.aborted) return Promise.reject(init.signal.reason);
    url = String(url);
    return __fetch(url, JSON.stringify(normInit(init))).then(r => { const o = JSON.parse(r); o.requestUrl = url; return new Response(o); });
  }
  function fetchText(url, init) { return fetchApi(url, init).then(r => r.text()); }
  // Some plugins use global fetch rather than @libs/fetch.
  if (typeof g.fetch === 'undefined') g.fetch = fetchApi;

  // ---------- @libs/storage ----------
  const mem = new Map();
  const nget = typeof __storageGet === 'function' ? __storageGet : k => (mem.has(k) ? mem.get(k) : null);
  const nset = typeof __storageSet === 'function' ? __storageSet : (k, v) => { if (v === null) mem.delete(k); else mem.set(k, v); };
  const storage = {
    set(key, value, expires) {
      const e = expires instanceof Date ? expires.getTime() : expires; // абсолютное время, мс (проверить на реальных плагинах)
      nset(String(key), JSON.stringify({ v: value, e: e }));
    },
    get(key, raw) {
      const s = nget(String(key)); if (s == null) return undefined;
      let r; try { r = JSON.parse(s); } catch (_) { return undefined; }
      if (r.e && Date.now() > r.e) { nset(String(key), null); return undefined; }
      return raw ? r : r.v;
    },
    delete(key) { nset(String(key), null); },
  };
  function browserStorage(kind) {
    return { get() {
      if (typeof g.__webStorageGet !== 'function') return undefined;
      const raw = g.__webStorageGet(kind);
      if (raw == null) return undefined;
      try { return JSON.parse(raw); } catch (_) { return undefined; }
    } };
  }
  const localStorage = browserStorage('local');
  const sessionStorage = browserStorage('session');

  // ---------- Enums ----------
  const FilterTypes = { TextInput: 'Text', Picker: 'Picker', CheckboxGroup: 'Checkbox', Switch: 'Switch', ExcludableCheckboxGroup: 'XCheckbox' };
  const NovelStatus = { Unknown: 'Unknown', Ongoing: 'Ongoing', Completed: 'Completed', Licensed: 'Licensed',
    PublishingFinished: 'Publishing Finished', Cancelled: 'Cancelled', OnHiatus: 'On Hiatus', Inactive: 'Inactive' };

  // @libs/pluginError — adapted from LNReader/lnreader-plugins (MIT).
  // Upstream commit 9be1056ce95d86eb67726e4ed9cdaf34425afee1:
  // src/lib/pluginError.ts and src/types/constants.ts. See LICENSE-LNREADER.
  const PluginError = {
    Captcha: 'Captcha error, please open in webview',
    Cloudflare: 'Cloudflare is blocking requests. Try again later.',
    RateLimited: 'Too many requests (429). Please try again later.',
    NotFound: 'Content not found (404), it may have been removed from this source.',
    NovelNotFound: 'Novel not found (404), it may have been removed from this source.',
    ChapterNotFound: 'Chapter not found (404), it may have been removed from this source.',
    AuthRequired: 'Authentication required. Please log in via WebView.',
    EmptyContent: 'No readable content was found.',
    InvalidResponse: 'Invalid response from source.',
    NetworkError: 'Could not reach site, please try to open in webview.',
  };
  const PLUGIN_ERROR_CODES = Object.keys(PluginError).map(key => PluginError[key]);
  const STATUS_TO_CODE = {
    401: PluginError.AuthRequired, 403: PluginError.Cloudflare,
    404: PluginError.NotFound, 429: PluginError.RateLimited, 503: PluginError.Cloudflare,
  };
  const CHALLENGE_TITLES = [
    'bot verification', 'you are being redirected...', 'un instant...',
    'one moment...', 'just a moment...', 'redirecting...', 'attention required! | cloudflare',
  ];
  function getHostnameBase(url) {
    const match = url.match(/^https?:\/\/([^/?#]+)/i);
    const host = (match ? match[1] : '').toLowerCase().replace(/^www\./, '');
    if (!host) return '';
    const parts = host.split('.');
    if (parts.length > 1) parts.pop();
    return parts.join('.');
  }
  function createPluginError(code, options) {
    const error = new Error(options?.message || code);
    error.name = 'PluginError';
    error.code = code;
    if (options?.status !== undefined) error.status = options.status;
    if (options?.url) error.url = options.url;
    return error;
  }
  function httpError(status, message, url) {
    const code = STATUS_TO_CODE[status] ?? PluginError.NetworkError;
    const fallbackMessage = code === PluginError.NetworkError && status
      ? `Could not reach site (${status}), please try to open in webview.` : code;
    return createPluginError(code, {status, message: message || fallbackMessage, url});
  }
  function checkResponse(response, options) {
    if (response.ok || (options?.search && response.status === 404)) return response;
    if (response.status === 404 && options?.notFoundCode) {
      throw createPluginError(options.notFoundCode, {
        status: response.status, message: options.message, url: response.url || undefined,
      });
    }
    throw httpError(response.status, options?.message, response.url || undefined);
  }
  function isChallengeHtml(html, requestUrl, responseUrl) {
    if (requestUrl && responseUrl) {
      const reqHost = getHostnameBase(requestUrl), resHost = getHostnameBase(responseUrl);
      if (reqHost && resHost && reqHost !== resHost) return true;
    }
    const titleMatch = html.match(/<title[^>]*>([^<]*)<\/title>/i);
    const title = titleMatch ? titleMatch[1].trim().toLowerCase() : '';
    if (!title) return false;
    return CHALLENGE_TITLES.indexOf(title) !== -1 || /\bcloudflare\b/i.test(title);
  }
  function assertNoChallenge(html, requestUrl, responseUrl, message) {
    if (isChallengeHtml(html, requestUrl, responseUrl)) {
      throw createPluginError(PluginError.Captcha, {status: 403, message, url: responseUrl || requestUrl});
    }
  }
  function isPluginError(error) {
    if (!(error instanceof Error)) return false;
    const code = error.code;
    return typeof code === 'string' && PLUGIN_ERROR_CODES.indexOf(code) !== -1;
  }

  const mods = {
    '@libs/fetch': { fetchApi, fetchText },
    '@libs/novelStatus': { NovelStatus },
    '@libs/filterInputs': { FilterTypes },
    '@libs/storage': { storage, localStorage, sessionStorage },
    '@libs/pluginError': { PluginError, createPluginError, httpError, checkResponse, isChallengeHtml, assertNoChallenge, isPluginError },
    '@libs/isAbsoluteUrl': { isUrlAbsolute(u) { if (!u) return false; if (String(u).startsWith('//')) return true; try { new URL(u); return true; } catch (_) { return false; } } },
    '@libs/aes': { gcm: libs.gcm },
    cheerio: libs.cheerio, htmlparser2: libs.htmlparser2, dayjs: libs.dayjs,
  };
  g.require = function (name) {
    const m = mods[name];
    if (m === undefined) throw new Error('Cannot find module ' + name);
    return m;
  };

  // ---------- Plugin loading ----------
  g.__loadPlugin = function (code) {
    const module = { exports: {} };
    new Function('exports', 'require', 'module', code)(module.exports, g.require, module);
    g.plugin = module.exports.default;
    if (!g.plugin) throw new Error('Plugin has no default export');
  };
  g.__pluginMeta = function () {
    const p = g.plugin;
    return JSON.stringify({ id: p.id, name: p.name, icon: p.icon, site: p.site, version: p.version,
      filters: p.filters || null, pluginSettings: p.pluginSettings || null, customJS: p.customJS || null, imageRequestInit: p.imageRequestInit || null,
      hasResolveUrl: typeof p.resolveUrl === 'function' });
  };
  g.__call = async function (method, argsJson) {
    const p = g.plugin;
    if (typeof p[method] !== 'function') throw new Error('Plugin has no method ' + method);
    const v = await p[method](...JSON.parse(argsJson));
    // Serialize undefined as null so the native bridge always receives JSON.
    return v === undefined ? 'null' : JSON.stringify(v);
  };
})(globalThis);
