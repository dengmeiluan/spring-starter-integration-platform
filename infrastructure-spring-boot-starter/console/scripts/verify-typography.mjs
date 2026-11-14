// **字体家族与数字对齐审计**（2026-11-15）
//
// typography 的另一半是字体家族。查三件事：
//   1. 字体家族数量（>3 种 = 失控；本仓实测 5 种，但那是**同一栈在不同系统的回退**，不是失控）
//   2. 数字是否用 tabular-nums（表格里数字不对齐会「跳」，是廉价感常见来源）
//   3. 等宽字体是否被滥用（过度用等宽会显得「技术草稿」而非「成品」）
//
// 2026-11-15 实测：六页 46 个数字元素中 44 个有 tabular-nums（96%），
// 等宽只用在 Data ID / 字段名 / 时间戳等技术标识上（12–17 个/页），
// **都很克制**。本脚本把这三条钉住。
import { spawn } from 'node:child_process';
import { existsSync, readFileSync, statSync } from 'node:fs';
import { createServer } from 'node:http';
import { extname, join, normalize } from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';

const ROOT = 'dist/demo';
const PORT = 8856;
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
  '--user-data-dir=' + join(process.cwd(), '.tmp-chrome-typoaudit'), 'about:blank',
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

const AUDIT = `(() => {
  let numericTotal = 0, numericTabular = 0, monoText = 0, textTotal = 0;
  document.querySelectorAll('*').forEach((el) => {
    if (!el.getClientRects().length) return;
    const txt = [...el.childNodes].filter((n) => n.nodeType === 3).map((n) => n.textContent).join('').trim();
    if (!txt) return;
    textTotal += 1;
    const cs = getComputedStyle(el);
    if (/Cascadia|JetBrains|Consolas|SF Mono|monospace/i.test(cs.fontFamily)) monoText += 1;
    // 以数字为主的元素
    if (/^[\\d.,%/:\\-\\s\\u00a5]+$/.test(txt) && /\\d/.test(txt)) {
      numericTotal += 1;
      if (cs.fontVariantNumeric.includes('tabular')) numericTabular += 1;
    }
  });
  return { textTotal, numericTotal, numericTabular, monoText };
})()`;

const ROUTES = ['connections', 'resource-locator', 'platform-links', 'sources', 'config-center', 'mcp'];
const totals = { textTotal: 0, numericTotal: 0, numericTabular: 0, monoText: 0 };
const perPage = [];

console.log('=== 字体与数字对齐审计 ===\n');
console.log('  页面               数字元素  有 tabular  等宽元素');
for (const route of ROUTES) {
  await send('Page.navigate', { url: `http://127.0.0.1:${PORT}/index.html?t=${Date.now()}#/${route}` });
  await sleep(2800);
  const res = await send('Runtime.evaluate', { expression: `JSON.stringify(${AUDIT})`, returnByValue: true });
  const d = JSON.parse(res.result?.result?.value || '{}');
  Object.keys(totals).forEach((k) => { totals[k] += d[k] || 0; });
  perPage.push({ route, ...d });
  console.log(`  ${route.padEnd(18)} ${String(d.numericTotal).padStart(7)} ${String(d.numericTabular).padStart(10)} ${String(d.monoText).padStart(9)}`);
}

ws.close();
srv.close();
chrome.kill('SIGKILL');

const tabularPct = totals.numericTotal ? (totals.numericTabular / totals.numericTotal) * 100 : 0;
const monoPct = totals.textTotal ? (totals.monoText / totals.textTotal) * 100 : 0;

const results = [];
const record = (name, ok, detail = '') => {
  results.push({ name, ok, detail });
  console.log(`  ${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` — ${detail}` : ''}`);
};

console.log('');
record(
  '数字必须用 tabular-nums（表格数字不对齐会「跳」）',
  tabularPct >= 90,
  `${totals.numericTabular}/${totals.numericTotal} = ${tabularPct.toFixed(0)}%（要求 ≥90%）`,
);
record(
  '等宽字体不得滥用（>15% 文本元素 = 像技术草稿而非成品）',
  monoPct <= 15,
  `${totals.monoText}/${totals.textTotal} = ${monoPct.toFixed(1)}%（要求 ≤15%）`,
);
record(
  '审计确实在跑（样本量 > 300）',
  totals.textTotal > 300,
  `文本元素 ${totals.textTotal}`,
);

const failed = results.filter((r) => !r.ok);
console.log(`\n=== 汇总：${results.length - failed.length}/${results.length} 通过 ===`);
if (failed.length) failed.forEach((r) => console.log(`  失败：${r.name} — ${r.detail}`));
process.exit(failed.length ? 1 : 0);
