// **读数带一致性验证**（2026-11-15）
//
// 六个页面的读数带必须同口径：同样的字号、字重、标签层级。
// 这是「同一种信息只有一种长相」的具体落实。
//
// 2026-11-15 实测发现服务配置页用 24px 而其他五页用 40px——同类页面锚点强度差 40:24。
// 本脚本钉住六页读数带的实际计算值一致。
import { spawn } from 'node:child_process';
import { existsSync, readFileSync, statSync } from 'node:fs';
import { createServer } from 'node:http';
import { extname, join, normalize } from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';

const ROOT = 'dist/demo';
const PORT = 8859;
const MIME = { '.html': 'text/html; charset=utf-8', '.js': 'text/javascript', '.css': 'text/css', '.svg': 'image/svg+xml', '.png': 'image/png', '.woff2': 'font/woff2' };

if (!existsSync(join(ROOT, 'index.html'))) {
  console.error(`  ✗ 找不到 ${ROOT}/index.html —— 先跑 npm run build && node scripts/build-demo-site.mjs`);
  process.exit(1);
}

const srv = createServer((req, res) => {
  const p = new URL(req.url, 'http://x').pathname;
  if (p.startsWith('/quotehub/api/')) { res.writeHead(404); res.end(); return; }
  let f = normalize(join(ROOT, p === '/' ? '/index.html' : p));
  if (!existsSync(f) || statSync(f).isDirectory()) f = join(ROOT, 'index.html');
  res.writeHead(200, { 'content-type': MIME[extname(f)] || 'application/octet-stream' });
  res.end(readFileSync(f));
});
await new Promise((r) => srv.listen(PORT, r));

const chrome = spawn('C:/Program Files/Google/Chrome/Application/chrome.exe', [
  '--remote-debugging-port=9333', '--headless=new', '--no-first-run', '--no-sandbox',
  '--user-data-dir=' + join(process.cwd(), '.tmp-chrome-readout'), 'about:blank',
], { stdio: 'ignore' });
await sleep(5000);

let page = null;
for (let i = 0; i < 20 && !page; i += 1) {
  try { const t = await (await fetch('http://127.0.0.1:9333/json/list')).json(); page = t.find((x) => x.type === 'page'); } catch { /* wait */ }
  if (!page) await sleep(1000);
}
const ws = new WebSocket(page.webSocketDebuggerUrl);
await new Promise((r) => ws.addEventListener('open', r));
let id = 0;
const pending = new Map();
ws.addEventListener('message', (e) => {
  const m = JSON.parse(e.data);
  if (m.id && pending.has(m.id)) { pending.get(m.id)(m); pending.delete(m.id); }
});
const send = (method, params = {}) => {
  const i = ++id;
  ws.send(JSON.stringify({ id: i, method, params }));
  return new Promise((r) => pending.set(i, r));
};
await send('Runtime.enable');
await send('Page.enable');
await send('Emulation.setDeviceMetricsOverride', { width: 1600, height: 1000, deviceScaleFactor: 1, mobile: false });
await send('Page.addScriptToEvaluateOnNewDocument', {
  source: `localStorage.setItem('quote-hub-admin-auth', JSON.stringify({state:{token:'x'},version:0}));
           localStorage.setItem('infra-console-theme', 'light');`,
});

const READOUT = `(() => {
  // 读数格：连接页用 .connection-kpi-value，其余页用 .infra-readout-value
  // 服务配置页仍保留自己的类（历史原因），三者都要覆盖。
  const el = document.querySelector('.infra-readout-value')
    || document.querySelector('.connection-kpi-value')
    || document.querySelector('.config-center-readout-value');
  if (!el) return null;
  const cs = getComputedStyle(el);
  return { fs: cs.fontSize, fw: cs.fontWeight, family: cs.fontFamily.split(',')[0], lh: cs.lineHeight };
})()`;

const ROUTES = ['connections', 'resource-locator', 'platform-links', 'sources', 'config-center', 'mcp'];
const results = [];
console.log('=== 六页读数带一致性 ===\n');
console.log('  页面               字号    字重  行高');
const seen = new Map();
for (const route of ROUTES) {
  await send('Page.navigate', { url: `http://127.0.0.1:${PORT}/index.html?t=${Date.now()}#/${route}` });
  await sleep(3000);
  const res = await send('Runtime.evaluate', { expression: `JSON.stringify(${READOUT})`, returnByValue: true });
  const d = JSON.parse(res.result?.result?.value || 'null');
  if (!d) {
    console.log(`  ${route.padEnd(18)} (无读数带)`);
    results.push({ route, ok: false, reason: '无读数带' });
    continue;
  }
  console.log(`  ${route.padEnd(18)} ${d.fs.padStart(6)}  ${String(d.fw).padStart(4)}  ${d.lh}`);
  seen.set(`${d.fs}/${d.fw}`, (seen.get(`${d.fs}/${d.fw}`) || []).concat(route));
  results.push({ route, ok: true, key: `${d.fs}/${d.fw}` });
}

ws.close();
srv.close();
chrome.kill('SIGKILL');

console.log('');
const checks = [];
const withReadout = results.filter((r) => r.ok);
const distinct = new Set(withReadout.map((r) => r.key));
checks.push({
  name: '六页读数带字号/字重完全一致',
  ok: distinct.size === 1,
  detail: [...seen.entries()].map(([k, v]) => `${k} ← ${v.join(', ')}`).join(' | '),
});
checks.push({
  name: '六页都有读数带',
  ok: withReadout.length === ROUTES.length,
  detail: `只有 ${withReadout.length}/${ROUTES.length} 页有`,
});

for (const c of checks) console.log(`  ${c.ok ? 'PASS' : 'FAIL'}  ${c.name}${c.detail ? ` — ${c.detail}` : ''}`);
const failed = checks.filter((c) => !c.ok);
console.log(`\n=== 汇总：${checks.length - failed.length}/${checks.length} 通过 ===`);
process.exit(failed.length ? 1 : 0);
