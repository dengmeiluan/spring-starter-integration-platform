// **视觉密度审计**（2026-11-15）
//
// 「大气」的一个可量化侧面是**内容密度**：页面不是被塞满，而是有呼吸。
//
// 本脚本量「相邻元素间距」的分布：
//   - 中位数（太小 = 整体挤）
//   - 过密占比（< 4px 的间距占全部间距的比例，太高高 = 大量元素贴在一起）
//
// 为什么用这个指标：这是唯一能区分「留白做够了」和「只是看起来还行」的量化手段。
// 2026-11-15 首次量出连接页/资源页间距中位数只有 2px、双行 cell 实际间隙 0px——
// 那正是「说不清哪里不对但就是不高级」的直接来源。修正后中位数回到 4px。
//
// 判定阈值（不追求完美，只要不再「挤」）：
//   中位数 ≥ 4px；过密占比 ≤ 55%（表格行内的紧凑是合理的，所以不设更严）
//
// 用法：npm run verify:density（等同 node scripts/verify-density.mjs）
import { spawn } from 'node:child_process';
import { existsSync, readFileSync, statSync } from 'node:fs';
import { createServer } from 'node:http';
import { extname, join, normalize } from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';

const ROOT = 'dist/demo';
const PORT = 8869;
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
  '--user-data-dir=' + join(process.cwd(), '.tmp-chrome-density'), 'about:blank',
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
// 主题由参数决定：`node scripts/verify-density.mjs --dark`
// 覆盖矩阵原先有个缺口——间距/行宽只在亮色测过。查过深色 CSS 块里
// **没有任何布局属性覆写**（0 处 padding/margin/gap），所以两主题布局天然一致；
// 但仍提供 --dark 以便实测确认，而不是靠读代码推断。
const THEME = process.argv.includes('--dark') ? 'dark' : 'light';
await send('Page.addScriptToEvaluateOnNewDocument', {
  source: `localStorage.setItem('infra-console-auth', JSON.stringify({state:{token:'x'},version:0}));
           localStorage.setItem('infra.console.prefs.v1', JSON.stringify({state:{theme:'${THEME}'},version:1}));`,
});

const METRICS = `(() => {
  const panel = document.querySelector('.page-panel');
  if (!panel) return { error: 'no-panel' };
  // 2026-11-23：密度分两层量——
  //   版面节奏：页面块与块之间（排除表格/控件内部），中位数 ≥4px；
  //   行内双行文字：表格单元内 name+meta 是数据密度区，只要求 ≥2px 且不重叠。
  // 原先把表格 100 行的内部 2px 行距混进版面中位数，会把「数据密集」误判成
  // 「版面挤」，导致为了让指标好看而把行撑高——与用户「文案少占高度」相反。
  const gaps = [];
  const denseGaps = [];
  let tight = 0;
  panel.querySelectorAll('*').forEach((parent) => {
    const kids = [...parent.children].filter((k) => {
      const r = k.getBoundingClientRect();
      return r.width > 0 && r.height > 0;
    });
    const cls = String(parent.className || '');
    let inDense = false;
    let node = parent;
    while (node && node !== panel) {
      const ncls = String(node.className || '');
      if (node.tagName === 'TABLE' || node.tagName === 'BUTTON'
        || ncls.indexOf('ant-table') >= 0 || ncls.indexOf('ant-btn') >= 0
        || ncls.indexOf('ant-select') >= 0 || ncls.indexOf('ant-segmented') >= 0
        || ncls.indexOf('ant-dropdown') >= 0 || ncls.indexOf('ant-popover') >= 0) {
        inDense = true;
        break;
      }
      node = node.parentElement;
    }
    // 表格行/容器不是「文字行距」：只量同一列内上下堆叠的文本兄弟。
    if (inDense && (parent.tagName === 'TBODY' || parent.tagName === 'TR' || parent.tagName === 'TABLE'
      || cls.indexOf('ant-table-tbody') >= 0 || cls.indexOf('ant-table-row') >= 0
      || cls.indexOf('ant-table-container') >= 0 || cls.indexOf('ant-table-content') >= 0)) return;
    for (let i = 1; i < kids.length; i += 1) {
      // 2026-11-27 判据修正：本项量的是「文字行距」——两个都不含文字的子元素
      // （典型：排序指示器 console-sort-caret 的上下两个三角，合起来是一个字形）
      // 不是贴字，跳过。否则每个排序列都会稳定贡献 1 处假红（纯 HEAD 实测
      // 三个页面各 4–6 处 offenders 全部是空 innerText 的三角）。
      const aHasText = (kids[i - 1].textContent || '').trim().length > 0;
      const bHasText = (kids[i].textContent || '').trim().length > 0;
      if (!aHasText && !bHasText) continue;
      const a = kids[i - 1].getBoundingClientRect();
      const b = kids[i].getBoundingClientRect();
      // 同一行（左右并排）的兄弟量的是水平间距，不能记成 0 垂直间距。
      if (Math.abs(b.top - a.top) < 2) continue;
      if (b.top < a.bottom - 1) continue;
      const gap = b.top - a.bottom;
      if (gap < 0 || gap >= 100) continue;
      if (inDense) { denseGaps.push(gap); continue; }
      gaps.push(gap);
      if (gap < 4) tight += 1;
    }
  });
  gaps.sort((a, b) => a - b);
  denseGaps.sort((a, b) => a - b);

  // 行宽：超过 90 字符/行的文本块（中文按字号 1.0 系数估算）
  const wide = [];
  panel.querySelectorAll('*').forEach((el) => {
    if (!el.getClientRects().length) return;
    const cs = getComputedStyle(el);
    const hasBlockText = [...el.childNodes].some((n) => n.nodeType === 3 && n.textContent.trim().length > 0);
    if (!hasBlockText) return;
    const fs = parseFloat(cs.fontSize);
    if (!fs) return;
    const charsPerLine = el.getBoundingClientRect().width / fs;
    if (charsPerLine > 90) {
      wide.push({ cls: String(el.className).slice(0, 34), chars: Math.round(charsPerLine) });
    }
  });

  return {
    total: gaps.length,
    gapMedian: gaps.length ? +gaps[Math.floor(gaps.length / 2)].toFixed(1) : null,
    gapP25: gaps.length ? +gaps[Math.floor(gaps.length * 0.25)].toFixed(1) : null,
    tightCount: tight,
    tightPct: gaps.length ? +((tight / gaps.length) * 100).toFixed(1) : null,
    denseTotal: denseGaps.length,
    denseMedian: denseGaps.length ? +denseGaps[Math.floor(denseGaps.length / 2)].toFixed(1) : null,
    denseZero: denseGaps.filter((gap) => gap < 2).length,
    wideCount: wide.length,
    wideSamples: wide.slice(0, 3),
  };
})()`;

const ROUTES = ['connections', 'resource-locator', 'platform-links', 'sources', 'config-center', 'mcp'];
const results = [];
const record = (name, ok, detail = '') => {
  results.push({ name, ok, detail });
  console.log(`  ${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` — ${detail}` : ''}`);
};

console.log('=== 视觉密度（相邻元素间距 + 行宽）===\n');
console.log('  页面               版面中位数  P25   过密(<4px)  表格内中位  宽行(>90字符)');
const rows = [];
for (const route of ROUTES) {
  await send('Page.navigate', { url: `http://127.0.0.1:${PORT}/index.html?t=${Date.now()}#/${route}` });
  await sleep(3000);
  const res = await send('Runtime.evaluate', { expression: `JSON.stringify(${METRICS})`, returnByValue: true });
  if (res.result?.exceptionDetails) {
    const ex = res.result.exceptionDetails;
    console.log('  审计表达式异常：', ex.text, ex.exception?.description || ex.exception?.value || '');
  }
  const d = JSON.parse(res.result?.result?.value || '{}');
  rows.push({ route, ...d });
  console.log(`  ${route.padEnd(18)} ${String(d.gapMedian).padStart(9)}  ${String(d.gapP25).padStart(5)}  ${String(d.tightPct).padStart(8)}%  ${String(d.denseMedian).padStart(9)}  ${String(d.wideCount).padStart(11)}`);
  if (d.wideSamples?.length) {
    d.wideSamples.forEach((w) => console.log(`        ⚠ ${w.chars} 字符/行  [${w.cls}]`));
  }
}

ws.close();
srv.close();
chrome.kill('SIGKILL');

console.log('');
const squashed = rows.filter((r) => r.gapMedian !== null && r.gapMedian < 4);
record('六页间距中位数均 ≥ 4px', squashed.length === 0,
  squashed.map((r) => `${r.route}(${r.gapMedian}px)`).join(', '));

const tooDense = rows.filter((r) => r.tightPct !== null && r.tightPct > 55);
record('版面过密占比均 ≤ 55%', tooDense.length === 0,
  tooDense.map((r) => `${r.route}(${r.tightPct}%)`).join(', '));

// 表格/控件内部是数据密度区：只防重叠，不要求 4px 版面呼吸（否则为了指标把行撑高）。
const denseSquashed = rows.filter((r) => r.denseMedian !== null && r.denseMedian < 2);
record('表格/控件行内文字间距中位数 ≥ 2px（不贴字）', denseSquashed.length === 0,
  denseSquashed.map((r) => `${r.route}(${r.denseMedian}px)`).join(', '));
const denseOverlap = rows.reduce((n, r) => n + (r.denseZero || 0), 0);
record('表格/控件行内无 <2px 的贴字间距', denseOverlap === 0, `贴字间距 ${denseOverlap} 处`);

// 行宽：超过 90 字符/行的文本块必须为 0。
// 中文比拉丁文耐受更宽，但超过 ~80 字符后换行会找不到下一行开头——
// 项目里已有 78ch / 68ch 的先例，这里把红线钉在 90。
const widePages = rows.filter((r) => r.wideCount > 0);
record('无超宽行（> 90 字符/行）', widePages.length === 0,
  widePages.map((r) => `${r.route}(${r.wideCount} 处)`).join(', '));

// 自证：样本量不能太小（否则「0 处过密」可能是没扫到）
const totalSamples = rows.reduce((n, r) => n + (r.total || 0), 0);
record('审计确实在跑（总样本量 > 100）', totalSamples > 100, `总样本量 ${totalSamples}`);

const failed = results.filter((r) => !r.ok);
console.log(`\n=== 汇总：${results.length - failed.length}/${results.length} 通过 ===`);
if (failed.length) failed.forEach((r) => console.log(`  失败：${r.name} — ${r.detail}`));
process.exit(failed.length ? 1 : 0);
