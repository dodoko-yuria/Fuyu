import { getQuickJS } from 'quickjs-emscripten';
import fs from 'fs';
const A = '../plugin-runtime/src/main/assets/js/';
export const LIBS = fs.readFileSync(A + 'libs.js', 'utf8');
export const BOOT = fs.readFileSync(A + 'bootstrap.js', 'utf8');
export const QuickJS = await getQuickJS();

export function newCtx(mockFetchSrc) {
  const rt = QuickJS.newRuntime(); rt.setMemoryLimitBytes?.(128 * 1024 * 1024); rt.setMaxStackSize(2 * 1024 * 1024);
  const vm = rt.newContext();
  const run = (code, name = 'x.js') => {
    const r = vm.evalCode(code, name);
    if (r.error) { const e = vm.dump(r.error); if (r.error.alive) r.error.dispose(); throw new Error(typeof e === 'string' ? e : (e.stack || e.message || JSON.stringify(e))); }
    const v = vm.dump(r.value); if (r.value.alive) r.value.dispose(); return v;
  };
  run('globalThis.__sleep = () => new Promise(() => {});');
  run(mockFetchSrc || 'globalThis.__fetch = async () => { throw new Error("no network in test"); };');
  run(LIBS, 'libs.js'); run(BOOT, 'bootstrap.js');
  const call = (method, args) => {
    run(`globalThis.__out = undefined; globalThis.__err = undefined;
      __call(${JSON.stringify(method)}, ${JSON.stringify(JSON.stringify(args))}).then(v => { __out = v }, e => { __err = String((e && e.stack) || e) });`);
    rt.executePendingJobs();
    const err = run('__err'); if (err) throw new Error(err);
    const out = run('__out'); if (out === undefined) throw new Error('promise did not settle');
    return JSON.parse(out);
  };
  return { rt, vm, run, call, dispose() { vm.dispose(); rt.dispose(); } };
}
