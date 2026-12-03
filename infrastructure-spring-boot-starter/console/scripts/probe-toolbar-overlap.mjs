// 波10 热修二批·诊断模式：页面渲染态+JS 错误+工具栏叠压几何一次量齐
// 用法：node scripts/probe-toolbar-overlap.mjs [diag]（自起 flat-preview，跑完回收）
import { assertPreviewUp, previewBase, previewOrigin, previewPort } from './previewPort.mjs';
import { spawn } from 'node:child_process';
const DIAG = process.argv[2] === 'diag';
const PREVIEW = spawn(process.execPath, ['scripts/flat-preview.mjs', String(previewPort())], { stdio: 'ignore' });
await new Promise((r) => setTimeout(r, 1500));
const pages = await (await fetch('http://127.0.0.1:9334/json/list')).json();
const page = pages.find((p) => p.type === 'page');
const ws = new WebSocket(page.webSocketDebuggerUrl);
let seq = 0;
const pending = new Map();
const logs = [];
ws.addEventListener('message', (event) => {
  const m = JSON.parse(event.data);
  if (m.id && pending.has(m.id)) { pending.get(m.id)(m); pending.delete(m.id); }
  if (m.method === 'Network.responseReceived' && m.params.type === 'Script') { logs.push('REQ ' + m.params.response.url.slice(-60) + ' -> ' + m.params.response.mimeType); }
  if (m.method === 'Log.entryAdded' && m.params.entry.level === 'error') {
    logs.push(String(m.params.entry.text).slice(0, 220));
  }
});
const send = (method, params = {}) => new Promise((resolve) => {
  const id = ++seq;
  pending.set(id, resolve);
  ws.send(JSON.stringify({ id, method, params }));
});
await new Promise((r) => { ws.addEventListener('open', r); });
await send('Runtime.enable');
await send('Log.enable');
await send('Network.enable');
await send('Network.setCacheDisabled', { cacheDisabled: true });
await send('Page.enable');
await send('Emulation.setDeviceMetricsOverride', { width: Number(process.argv[2] || 1920), height: 1080, deviceScaleFactor: 1, mobile: false });
await send('Page.addScriptToEvaluateOnNewDocument', {
  source: "localStorage.setItem('quote-hub-admin-auth', JSON.stringify({state:{token:'render-check'},version:0}));",
});
await send('Page.navigate', { url: `${previewBase()}?t=${Date.now()}#/resource-locator` });
await new Promise((r) => setTimeout(r, 9000));
if (DIAG) {
  const m = await send('Runtime.evaluate', {
    returnByValue: true,
    awaitPromise: true,
    expression: "(async()=>{const s=document.scripts[0]?document.scripts[0].src:'none';let ct='';try{const r=await fetch(s);ct=r.headers.get('content-type')+' status='+r.status;}catch(e){ct=e.message;}return 'src='+s.slice(-50)+' ct='+ct+' root='+(document.querySelector('#root')?document.querySelector('#root').innerHTML.length:'n/a');})()",
  });
  console.log('DOM:', m.result?.result?.value);
  console.log('ERRORS:', JSON.stringify([...new Set(logs)].slice(0, 5), null, 1));
} else {
  const m = await send('Runtime.evaluate', {
    returnByValue: true,
    expression: `(() => {
      const out = { viewport: window.innerWidth, hash: location.hash };
    out.mainPanels = [...document.querySelectorAll('[class*=infrastructure-]')].slice(0,3).map(e=>e.className.toString().slice(0,50));
      const f = document.querySelector('.infra-resource-filters');
      const l = document.querySelector('.infra-locator-search');
      const more = [...document.querySelectorAll('button')].find((b) => b.textContent.includes('更多筛选'));
      const copy = [...document.querySelectorAll('button')].find((b) => b.textContent.includes('链接') && b.closest('.infra-locator-search'));
      const g = (el, name) => {
        if (!el) { out[name] = 'MISSING'; return; }
        const r = el.getBoundingClientRect();
        out[name] = { x: Math.round(r.x), w: Math.round(r.width), right: Math.round(r.right) };
      };
      const toolbar=document.querySelector('.infra-resource-toolbar');g(toolbar,'toolbar');g(f, 'filters'); g(l, 'locatorSearch'); g(more, 'moreBtn'); g(copy, 'copyBtn');
      if (f && l) out.locatorOverflowsFilters = l.getBoundingClientRect().right > f.getBoundingClientRect().right + 1;
      if (copy && more) out.copyOverlapsMore = copy.getBoundingClientRect().right > more.getBoundingClientRect().left - 1;
      return JSON.stringify(out);
    })()`,
  });
  console.log(m.result?.result?.value ?? JSON.stringify(m.result));
}
PREVIEW.kill('SIGKILL');
process.exit(0);
