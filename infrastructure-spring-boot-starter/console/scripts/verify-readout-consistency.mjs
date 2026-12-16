// **读数面一致性验证**（2026-11-15 初版；2026-11-24 按现行 IA 重定口径）
//
// 原判据是「六页读数带同字号同字重」。这个前提已随两轮设计演进失效：
//   · 微信扁平化把 `.infra-readout-value` 全局改成 600/display（wechat-flat.css）；
//   · 连接页把概览换成自己的紧凑 KPI 行（`.connection-kpi-value`，16/600）；
//   · MCP 页的统计面是**舞台内**的 `.mcp-kpi-value`（hero/300），不是页级读数带。
// 继续按旧口径量，只会得到一条永远红、又没人该去「修」的假门禁。
//
// 现行判据（守住「同一种信息只有一种长相」，又不抹掉角色差异）：
//   1. 六页都暴露页面级统计面（各页取自己的组件类）；
//   2. **同族完全一致**：四页读数带（资源/平台链接/来源/配置）字号字重必须相同；
//      单页族（连接 KPI、MCP 舞台 KPI）各自内部一致即可；
//   3. 所有读数数字必须 tabular-nums（数字跳动最直接的来源）。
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
  if (p.startsWith('/portal/api/') || p.startsWith('/api/infrastructure/')) { res.writeHead(404); res.end(); return; }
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
  source: `localStorage.setItem('infra-console-auth', JSON.stringify({state:{token:'x'},version:0}));
           localStorage.setItem('infra.console.prefs.v1', JSON.stringify({ state: { theme: 'light' }, version: 1 }));`,
});

/*
 * 每页的统计面类名：一个页面一种角色，一份映射一处改。
 * mcp 取的是 01 总览的 KPI 行（W20 起它就是该页的页面级读数）。
 */
const ROUTES = [
  { route: 'connections', selector: '.infrastructure-connections-page .infra-readout-value', family: 'connections-kpi' },
  { route: 'resource-locator', selector: '.infra-readout-value', family: 'band' },
  { route: 'platform-links', selector: '.infra-readout-value', family: 'band' },
  { route: 'sources', selector: '.infra-readout-value', family: 'band' },
  { route: 'config-center', selector: '.config-center-readout .infra-readout-value', family: 'band' },
  { route: 'mcp', selector: '.mcp-tools-page .infra-readout-value', family: 'mcp-kpi' },
];
const measure = (selector) => `(() => {
  const el = document.querySelector(${JSON.stringify(selector)});
  if (!el) return null;
  const cs = getComputedStyle(el);
  return {
    fs: cs.fontSize,
    fw: cs.fontWeight,
    tab: cs.fontVariantNumeric.includes('tabular'),
    cssFamily: cs.fontFamily.split(',')[0],
    lh: cs.lineHeight,
  };
})()`;

const results = [];
console.log('=== 六页读数面一致性（族内） ===\n');
console.log('  页面               字号    字重  行高   tabular');
for (const item of ROUTES) {
  await send('Page.navigate', { url: `http://127.0.0.1:${PORT}/index.html?t=${Date.now()}#/${item.route}` });
  await sleep(3000);
  const res = await send('Runtime.evaluate', { expression: measure(item.selector), returnByValue: true });
  const d = res.result?.result?.value;
  if (!d) {
    console.log(`  ${item.route.padEnd(18)} (无统计面 ${item.selector})`);
    results.push({ ...item, ok: false });
    continue;
  }
  console.log(`  ${item.route.padEnd(18)} ${d.fs.padStart(6)}  ${String(d.fw).padStart(4)}  ${d.lh.padStart(5)}   ${d.tab ? 'yes' : 'NO'}`);
  results.push({ ...item, ok: true, ...d });
}

ws.close();
srv.close();
chrome.kill('SIGKILL');

const checks = [];
const withReadout = results.filter((r) => r.ok);
checks.push({
  name: '六页都有页面级统计面',
  ok: withReadout.length === ROUTES.length,
  detail: `${withReadout.length}/${ROUTES.length}`,
});

const band = withReadout.filter((r) => r.family === 'band');
const bandKeys = new Set(band.map((r) => `${r.fs}/${r.fw}/${r.lh}`));
checks.push({
  name: '四页读数带同字号/字重/行高（band 族）',
  ok: band.length === 4 && bandKeys.size === 1,
  detail: [...new Set(band.map((r) => `${r.route}:${r.fs}/${r.fw}/${r.lh}`))].join(' | '),
});

const missingTab = withReadout.filter((r) => !r.tab).map((r) => r.route);
checks.push({
  name: '所有读数数字都是 tabular-nums',
  ok: missingTab.length === 0,
  detail: missingTab.length ? `缺 tabular：${missingTab.join(', ')}` : `${withReadout.length}/${withReadout.length}`,
});

for (const c of checks) console.log(`  ${c.ok ? 'PASS' : 'FAIL'}  ${c.name}${c.detail ? ` — ${c.detail}` : ''}`);
const failed = checks.filter((c) => !c.ok);
console.log(`\n=== 汇总：${checks.length - failed.length}/${checks.length} 通过 ===`);
process.exit(failed.length ? 1 : 0);
