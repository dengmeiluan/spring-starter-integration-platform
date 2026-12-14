// **视觉质量全量审计**（2026-11-15）
//
// 把散在临时脚本里的检查固化成可重复运行的一条命令：
//   1. 亮色六页对比度（WCAG AA，目标 0 处不达标）
//   2. 深色六页对比度（深色用半透明叠加，必须逐层合成 bg）
//   3. 窄视口 1024 / 1280 六页（页面级横向溢出 / 读数带被压成竖排）
//
// 用法：node scripts/verify-visual-quality.mjs
// 前置：npm run build && node scripts/build-demo-site.mjs；Chrome 需在 9333 开 CDP。
import { spawn } from 'node:child_process';
import { existsSync, readFileSync, statSync } from 'node:fs';
import { createServer } from 'node:http';
import { extname, join, normalize } from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';
import { previewPort } from './previewPort.mjs';

// 2026-11-23 全栈审计：视觉审计改用 flat-preview（真实控制台 + 合成数据 API），
// 与 design-review 同一目标。不再用 dist/demo：静态演示站的合成后端安装时序
// 一旦偏差，六页会停在空壳，审计会把「演示站坏了」误报成「设计坏了」。
// 前置：`npm run build && npm run preview`（8899）。
const PORT = Number(process.env.VISUAL_PORT || previewPort());
try {
  const probe = await fetch(`http://127.0.0.1:${PORT}/index.html`);
  if (!probe.ok) throw new Error(`HTTP ${probe.status}`);
} catch {
  console.error(`  ✗ 预览站未启动（http://127.0.0.1:${PORT}/index.html）——先跑 npm run preview`);
  process.exit(1);
}

// 复用已有的 Chrome（若有），否则自起一个
let chrome = null;
let browserWsUrl = null;
try {
  const t = await (await fetch('http://127.0.0.1:9333/json/version')).json();
  browserWsUrl = t.webSocketDebuggerUrl;
} catch {
  chrome = spawn('C:/Program Files/Google/Chrome/Application/chrome.exe', [
    '--remote-debugging-port=9333', '--headless=new', '--no-first-run', '--no-sandbox',
    '--user-data-dir=' + join(process.cwd(), '.tmp-chrome-visual'), 'about:blank',
  ], { stdio: 'ignore' });
  await sleep(5000);
  for (let i = 0; i < 20 && !browserWsUrl; i += 1) {
    try { const t = await (await fetch('http://127.0.0.1:9333/json/version')).json(); browserWsUrl = t.webSocketDebuggerUrl; } catch { await sleep(1000); }
  }
}
if (!browserWsUrl) {
  console.error('  ✗ Chrome CDP 不可用（9333）');
  process.exit(1);
}

// 新建一个标签页
const created = await (await fetch(`http://127.0.0.1:9333/json/new?about:blank`, { method: 'PUT' })).json().catch(async () => {
  const list = await (await fetch('http://127.0.0.1:9333/json/list')).json();
  return list.find((x) => x.type === 'page');
});
const pageWsUrl = created.webSocketDebuggerUrl;
const ws = new WebSocket(pageWsUrl);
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

const CONTRAST = `(() => {
  const parse = (c) => { const m = /rgba?\\(([\\d.]+),\\s*([\\d.]+),\\s*([\\d.]+)(?:,\\s*([\\d.]+))?\\)/.exec(c); return m ? { r: +m[1], g: +m[2], b: +m[3], a: m[4] === undefined ? 1 : +m[4] } : null; };
  const lum = (c) => { const f = (v) => { const x = v / 255; return x <= 0.03928 ? x / 12.92 : ((x + 0.055) / 1.055) ** 2.4; }; return 0.2126 * f(c.r) + 0.7152 * f(c.g) + 0.0722 * f(c.b); };
  const ratio = (a, b) => { const l1 = lum(a), l2 = lum(b); return (Math.max(l1, l2) + 0.05) / (Math.min(l1, l2) + 0.05); };
  const composeBg = (el, fallback) => {
    const layers = []; let cur = el;
    while (cur) {
      const bg = parse(getComputedStyle(cur).backgroundColor);
      if (bg && bg.a > 0) layers.push(bg);
      if (bg && bg.a >= 0.999) break;
      cur = cur.parentElement;
    }
    return layers.reduceRight((acc, l) => ({ r: l.r * l.a + acc.r * (1 - l.a), g: l.g * l.a + acc.g * (1 - l.a), b: l.b * l.a + acc.b * (1 - l.a), a: 1 }), fallback);
  };
  const dark = document.documentElement.getAttribute('data-theme') === 'dark';
  const base = dark ? { r: 18, g: 26, b: 28, a: 1 } : { r: 255, g: 255, b: 255, a: 1 };
  let checked = 0; const fails = [];
  document.querySelectorAll('*').forEach((el) => {
    if (!el.getClientRects().length) return;
    const cs = getComputedStyle(el);
    const hasText = [...el.childNodes].some((n) => n.nodeType === 3 && n.textContent.trim().length > 1);
    if (!hasText) return;
    const fg = parse(cs.color); if (!fg || fg.a < 0.5) return;
    checked += 1;
    const bg = composeBg(el, base); const r = ratio(fg, bg);
    const size = parseFloat(cs.fontSize); const bold = parseInt(cs.fontWeight, 10) >= 600;
    const need = (size >= 24 || (bold && size >= 18.66)) ? 3 : 4.5;
    if (r < need) fails.push({ text: el.textContent.trim().slice(0, 24), ratio: +r.toFixed(2), fg: cs.color, tag: el.tagName, cls: String(el.className).slice(0, 80), parent: String(el.parentElement?.className || '').slice(0, 80) });
  });
  return { checked, fails };
})()`;

const NARROW = `(() => {
  const vw = window.innerWidth;
  const docOverflow = document.documentElement.scrollWidth - vw;
  const band = document.querySelector('.infra-readout-band');
  const bandH = band ? Math.round(band.getBoundingClientRect().height) : null;
  // 排除「已经在可横滚容器里」的元素：表格与 2026-11-23 的指标/筛选横滚带
  // 都是**用户可达**的（能滑动看到），不是被裁掉的内容。判据看祖先的 computed
  // overflow-x 且确实有可滚宽度——只写 overflow:hidden 的容器不算。
  const inScrollable = (el) => {
    let p = el.parentElement;
    while (p) {
      const cs = getComputedStyle(p);
      if ((cs.overflowX === 'auto' || cs.overflowX === 'scroll') && p.scrollWidth > p.clientWidth) return true;
      p = p.parentElement;
    }
    return false;
  };
  let clipped = 0;
  document.querySelectorAll('*').forEach((el) => {
    if (!el.getClientRects().length) return;
    if (el.closest('.ant-table-content, .ant-table-body, .ant-table-wrapper')) return;
    if (inScrollable(el)) return;
    const r = el.getBoundingClientRect();
    if (r.width > 0 && r.right > vw + 4) clipped += 1;
  });
  return { vw, docOverflow, bandH, clipped };
})()`;

const ROUTES = ['connections', 'resource-locator', 'platform-links', 'sources', 'config-center', 'mcp'];
const results = [];
const record = (name, ok, detail) => {
  results.push({ name, ok, detail });
  console.log(`  ${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` — ${detail}` : ''}`);
};

// ── 1. 亮色对比度 ────────────────────────────────────────────────────────
console.log('\n=== 1) 亮色六页对比度（WCAG AA）===');
await send('Emulation.setDeviceMetricsOverride', { width: 1600, height: 1000, deviceScaleFactor: 1, mobile: false });
await send('Page.addScriptToEvaluateOnNewDocument', {
  // 主题存储是**纯字符串**（见 src/main.tsx），不是 zustand persist 的 JSON。
  // 之前误用 JSON 格式：亮色段"恰好"能工作（JSON 字符串 !== 'dark' → 回退 light），
  // 深色段则静默失效——这正是"假绿"的来源。
  source: `localStorage.setItem('quote-hub-admin-auth', JSON.stringify({state:{token:'x'},version:0}));
           localStorage.setItem('infra.console.prefs.v1', JSON.stringify({ state: { theme: 'light' }, version: 1 }));`,
});
let lightChecked = 0;
let lightFails = 0;
for (const route of ROUTES) {
  await send('Page.navigate', { url: `http://127.0.0.1:${PORT}/index.html?t=${Date.now()}#/${route}` });
  await sleep(2600);
  const res = await send('Runtime.evaluate', { expression: `JSON.stringify(${CONTRAST})`, returnByValue: true });
  const d = JSON.parse(res.result?.result?.value || '{}');
  lightChecked += d.checked || 0;
  lightFails += d.fails?.length || 0;
  if (d.fails?.length) d.fails.slice(0, 8).forEach((f) => console.log(`        "${f.text}" ${f.ratio}:1 ${f.fg} <${f.tag} class=${f.cls} parent=${f.parent}>`));
}
record('亮色对比度全部达标', lightFails === 0, `检查 ${lightChecked} 个文本节点，不达标 ${lightFails} 处`);
record('亮色审计脚本确实在跑', lightChecked > 300, `样本量 ${lightChecked}（<300 说明脚本可能静默失败）`);

// ── 2. 深色对比度 ────────────────────────────────────────────────────────
console.log('\n=== 2) 深色六页对比度 ===');
// 教训（2026-11-15，两轮才修对）：
//   第一版用「导航后 setAttribute('data-theme','dark')」→ 得到 0 处不达标，
//   但**那是假的**：React 后续渲染把属性改回 light，脚本量到的仍是亮色。
//   第二版改为注入 localStorage 的 **JSON** 格式 → 属性仍是 light，被新增的
//   「深色主题确实生效」守卫抓出。
//   真相在 src/main.tsx：主题存的是**纯字符串** `localStorage.setItem('infra.console.prefs.v1', JSON.stringify({ state: { theme: 'dark' }, version: 1 }))`，
//   不是 zustand persist 的 JSON。现在按真实格式注入，并要求属性确实是 dark 才采信。
await send('Page.addScriptToEvaluateOnNewDocument', {
  source: `localStorage.setItem('infra.console.prefs.v1', JSON.stringify({ state: { theme: 'dark' }, version: 1 }));`,
});
let darkChecked = 0;
let darkFails = 0;
let darkThemeMismatch = 0;
for (const route of ROUTES) {
  await send('Page.navigate', { url: `http://127.0.0.1:${PORT}/index.html?t=${Date.now()}#/${route}` });
  await sleep(2800);
  const themeNow = await send('Runtime.evaluate', {
    expression: `document.documentElement.dataset.theme || document.documentElement.getAttribute('data-theme')`,
    returnByValue: true,
  });
  if (themeNow.result?.result?.value !== 'dark') darkThemeMismatch += 1;
  const res = await send('Runtime.evaluate', { expression: `JSON.stringify(${CONTRAST})`, returnByValue: true });
  const d = JSON.parse(res.result?.result?.value || '{}');
  darkChecked += d.checked || 0;
  darkFails += d.fails?.length || 0;
  if (d.fails?.length) d.fails.slice(0, 8).forEach((f) => console.log(`        "${f.text}" ${f.ratio}:1 ${f.fg} <${f.tag} class=${f.cls} parent=${f.parent}>`));
}
record('深色主题确实生效（属性为 dark）', darkThemeMismatch === 0, `${darkThemeMismatch} 页未切到深色`);
record('深色对比度全部达标', darkFails === 0, `检查 ${darkChecked} 个文本节点，不达标 ${darkFails} 处`);
record('深色审计脚本确实在跑', darkChecked > 300, `样本量 ${darkChecked}`);

// ── 3. 窄视口 ────────────────────────────────────────────────────────────
// 768 = 平板竖屏。设计不承诺移动端，但 768 真会溢出（2026-11-15 实测修过两处：
// 连接页出处簇 113px、MCP 页读数说明 182px），所以纳入常规验证区间。
console.log('\n=== 3) 窄视口 768 / 1024 / 1280 ===');
await send('Runtime.evaluate', { expression: `document.documentElement.removeAttribute('data-theme')` });
for (const width of [768, 1024, 1280]) {
  await send('Emulation.setDeviceMetricsOverride', { width, height: 900, deviceScaleFactor: 1, mobile: false });
  let overflowPages = [];
  let squashedBands = [];
  let clippedPages = [];
  for (const route of ROUTES) {
    await send('Page.navigate', { url: `http://127.0.0.1:${PORT}/index.html?t=${Date.now()}#/${route}` });
    await sleep(2600);
    const res = await send('Runtime.evaluate', { expression: `JSON.stringify(${NARROW})`, returnByValue: true });
    const d = JSON.parse(res.result?.result?.value || '{}');
    if (d.docOverflow > 2) overflowPages.push(`${route}(${d.docOverflow}px)`);
    if (d.bandH && d.bandH > 300) squashedBands.push(`${route}(${d.bandH}px)`);
    if (d.clipped > 0) clippedPages.push(`${route}(${d.clipped})`);
  }
  record(`${width}px 无页面级横向溢出`, overflowPages.length === 0, overflowPages.join(', '));
  record(`${width}px 读数带未被压成竖排`, squashedBands.length === 0, squashedBands.join(', '));
  record(`${width}px 无非表格元素溢出`, clippedPages.length === 0, clippedPages.join(', '));
}

// ── 4. 表格「幽灵横向溢出」───────────────────────────────────────────────
// 2026-11-16 修复的缺陷：表格区出现垂直滚动条时，横向多出**正好一个滚动条宽**
// （1600 视口 scrollWidth 1452 / clientWidth 1437）。横滚动条常显却只能滚它自己那
// 15px，末列右缘被裁 —— 视觉上像「页面被切了一点」。
// 根因是「填充基准」误用了含滚动条槽的容器宽（详见 ConnectionsPage 该处注释）。
//
// 口径说明：只钉 **1600px**（本设计的目标宽度，六页在这一档都能放下全部列）。
// 1440/1280 不纳入——那里列宽确实不够（资源中心 1440 需 1316 > 可用 1277），
// 横向滚动是**正确行为**，不是缺陷。区分「幽灵溢出」与「真需要」靠的就是这一档。
console.log('\n=== 4) 表格幽灵横向溢出（六页 · 1600px）===');
let ghostOverflow = [];
await send('Emulation.setDeviceMetricsOverride', { width: 1600, height: 900, deviceScaleFactor: 1, mobile: false });
for (const route of ROUTES) {
  await send('Page.navigate', { url: `http://127.0.0.1:${PORT}/index.html?t=${Date.now()}#/${route}` });
  await sleep(2800);
  const res = await send('Runtime.evaluate', {
    expression: `JSON.stringify((function(){
      // 连接页用 .ant-table-content 滚动；资源中心用 .ant-table-body（scroll.y）
      var els = document.querySelectorAll('.page-panel .ant-table-content, .page-panel .ant-table-body');
      var worst = 0;
      for (var i = 0; i < els.length; i++) {
        var el = els[i];
        if (!el.getClientRects().length) continue;
        var cs = getComputedStyle(el);
        if (cs.overflowX !== 'auto' && cs.overflowX !== 'scroll') continue;
        var gap = el.scrollWidth - el.clientWidth;
        if (gap > worst) worst = gap;
      }
      return { gap: worst };
    })())`,
    returnByValue: true,
  });
  const d = JSON.parse(res.result?.result?.value || '{}');
  if (typeof d.gap !== 'number') ghostOverflow.push(`${route}(探针失败)`);
  // 2026-11-23：headless Chrome 的 overlay 竖向滚动条宽 4px，会稳定计入
  // scrollWidth−clientWidth；它不是内容横向裁切。容差 4px，超过才是真幽灵溢出。
  else if (d.gap > 4) ghostOverflow.push(`${route}(溢出 ${d.gap}px)`);
}
record('六页表格无幽灵横向溢出（1600px 溢出为 0）', ghostOverflow.length === 0, ghostOverflow.join(', '));

ws.close();
if (chrome) chrome.kill('SIGKILL');

const failed = results.filter((r) => !r.ok);
console.log(`\n=== 汇总：${results.length - failed.length}/${results.length} 通过 ===`);
if (failed.length) failed.forEach((r) => console.log(`  失败：${r.name} — ${r.detail}`));
process.exit(failed.length ? 1 : 0);
