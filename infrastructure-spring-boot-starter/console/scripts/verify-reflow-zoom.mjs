#!/usr/bin/env node
/**
 * 重排与文本缩放审计（2026-11-25，WCAG 1.4.10 Reflow / 1.4.4 Resize Text）。
 *
 * <p>为什么单独一条：其余门禁都在「正常 100% 缩放 + ≥390px」下量。两个结构性要求
 * 还没进机审——
 * <ul>
 *   <li><b>1.4.10 重排</b>：320px 等效宽度（400% 缩放下 1280 视图）不得出现**双向滚动**；
 *       内容要么单列化，要么在容器内滚动，不允许整页横向漂。</li>
 *   <li><b>1.4.4 文本缩放</b>：浏览器字体放大到 200% 后，文字不得被裁切/重叠，
 *       容器不得溢出（不强制重排，只要求内容仍可读可用）。</li>
 * </ul>
 *
 * <p>判定用词讲究：命中即失败（有双向滚动 / 文本被裁），但不追求「美观」——
 * 320 下允许控件换行、允许表格容器内横滚（那是 1.4.10 允许的二维内容例外）。
 *
 * 前置：`npm run build` + `FLAT_PREVIEW_PORT=8898 npm run preview`。
 */
import { spawn, spawnSync } from 'node:child_process';
import { rmSync } from 'node:fs';
import { setTimeout as sleep } from 'node:timers/promises';

import { previewPort } from './previewPort.mjs';

const PORT = previewPort();
let DP = Number(process.env.REFLOW_DEBUG_PORT || 9711);
for (let i = 0; i < 20; i += 1) {
  try { await fetch(`http://127.0.0.1:${DP}/json/version`); DP += 1; } catch { break; }
}
try {
  const probe = await fetch(`http://127.0.0.1:${PORT}/index.html`);
  if (!probe.ok) throw new Error(String(probe.status));
} catch {
  console.error(`  ✗ 预览站未启动（http://127.0.0.1:${PORT}/index.html）`);
  process.exit(1);
}

setTimeout(() => { console.error('  ✗ WATCHDOG'); process.exit(3); }, 300000);
const profileDir = `${process.cwd()}/.tmp-chrome-reflow-${process.pid}`;
try { rmSync(profileDir, { recursive: true, force: true }); } catch { /* ignore */ }
const chrome = spawn('C:/Program Files/Google/Chrome/Application/chrome.exe', [
  '--remote-debugging-port=' + DP, '--headless=new', '--no-first-run', '--no-sandbox',
  '--user-data-dir=' + profileDir, 'about:blank',
], { stdio: 'ignore' });
setTimeout(() => {
  try { spawnSync('taskkill', ['/PID', String(chrome.pid), '/T', '/F'], { stdio: 'ignore' }); } catch { /* ignore */ }
}, 295000);

let page = null;
for (let i = 0; i < 40 && !page; i += 1) {
  try { page = (await (await fetch(`http://127.0.0.1:${DP}/json/list`)).json()).find((t) => t.type === 'page'); } catch { /* wait */ }
  if (!page) await sleep(500);
}
if (!page) { console.error('  ✗ Chrome 未就绪'); process.exit(2); }
const ws = new WebSocket(page.webSocketDebuggerUrl);
await new Promise((resolve, reject) => { ws.addEventListener('open', resolve); ws.addEventListener('error', reject); });
let seq = 0; const pending = new Map();
ws.addEventListener('message', (event) => {
  const m = JSON.parse(event.data);
  if (m.id && pending.has(m.id)) { pending.get(m.id)(m); pending.delete(m.id); }
});
const send = (method, params = {}) => new Promise((resolve) => {
  const id = ++seq; pending.set(id, resolve); ws.send(JSON.stringify({ id, method, params }));
});
const evalJs = async (expression) => (await send('Runtime.evaluate', {
  expression, returnByValue: true, awaitPromise: true,
})).result?.result?.value;

await send('Runtime.enable'); await send('Page.enable');
await send('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-reduced-motion', value: 'no-preference' }] });
await send('Page.addScriptToEvaluateOnNewDocument', {
  source: `localStorage.setItem('quote-hub-admin-auth', JSON.stringify({state:{token:'preview-token'},version:0}));
           localStorage.setItem('infra.console.prefs.v1', JSON.stringify({ state: { theme: 'light' }, version: 1 }));`,
});

const results = [];
const record = (name, ok, detail = '') => {
  results.push({ name, ok, detail });
  console.log(`  ${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` — ${detail}` : ''}`);
};

const ROUTES = [
  ['connections', 'tbody tr.ant-table-row'],
  ['resource-locator', 'tbody tr.ant-table-row'],
  ['platform-links', '.platform-link-row, .ant-table-row'],
  ['sources', 'tbody tr.ant-table-row'],
  ['config-center', 'tbody tr.ant-table-row'],
  ['mcp', '[role=tab]'],
];

let booted = false;
const openRoute = async (route, readySel, w, h, scale = 1) => {
  await send('Emulation.setDeviceMetricsOverride', { width: w, height: h, deviceScaleFactor: 1, mobile: false });
  await send('Emulation.setPageScaleFactor', { pageScaleFactor: scale });
  if (!booted) {
    await send('Page.navigate', { url: `http://127.0.0.1:${PORT}/index.html#/${route}` });
    booted = true;
  } else {
    await evalJs(`location.hash = '#/${route}'`);
  }
  for (let i = 0; i < 40; i += 1) {
    const ready = await evalJs(`Boolean(document.querySelector('.infra-console-shell')
      && ${readySel ? `document.querySelector(${JSON.stringify(readySel)})` : 'true'})`);
    if (ready) break;
    await sleep(220);
  }
  await sleep(600);
};

/**
 * 1.4.10：整页不得双向滚动。判据 = documentElement 横向可滚动（scrollWidth > clientWidth + 2）
 * 「或」存在视口外且**不在可横滚容器内**的内容。表格/导轨自身横向滚动是允许的二维内容例外。
 */
const reflowProbe = async () => JSON.parse(await evalJs(`JSON.stringify((() => {
  const de = document.documentElement;
  const body = document.body;
  const vw = innerWidth;
  const scrollW = Math.max(de.scrollWidth, body.scrollWidth);
  const overflowX = scrollW > vw + 2;
  const inScrollableX = (el) => {
    let n = el.parentElement;
    while (n && n !== document.documentElement) {
      const cs = getComputedStyle(n);
      if ((cs.overflowX === 'auto' || cs.overflowX === 'scroll') && n.scrollWidth > n.clientWidth + 2) return true;
      n = n.parentElement;
    }
    return false;
  };
  const offenders = [];
  for (const el of document.querySelectorAll('.infra-console-main *, .page-panel *')) {
    const r = el.getBoundingClientRect();
    if (r.width < 40 || r.height < 10) continue;
    if (r.right <= vw + 2) continue;
    if (inScrollableX(el)) continue;
    const cs = getComputedStyle(el);
    if (cs.position === 'fixed' || cs.position === 'absolute') continue;
    offenders.push({ sel: el.tagName + '.' + String(el.className || '').split(' ').filter(Boolean).slice(0, 2).join('.'), right: Math.round(r.right), w: Math.round(r.width) });
    if (offenders.length >= 8) break;
  }
  return { vw, scrollW, overflowX, offenders };
})())`) || '{}');

/**
 * 1.4.4：浏览器缩放 200%（CSS 视口减半，本应用的 px 字阶随之等比放大）下不得丢失内容。
 * 判据：文字被裁切且**无处可读**——既没有 title/tooltip 承载全文，也不在可横滚容器内。
 * clientHeight 为 0 的元素是占位/折叠态，不参与。
 */
const zoomProbe = async () => JSON.parse(await evalJs(`JSON.stringify((() => {
  const inScrollableX = (el) => {
    let n = el.parentElement;
    while (n && n !== document.documentElement) {
      const cs = getComputedStyle(n);
      if ((cs.overflowX === 'auto' || cs.overflowX === 'scroll') && n.scrollWidth > n.clientWidth + 2) return true;
      n = n.parentElement;
    }
    return false;
  };
  const hasFullText = (el) => Boolean(el.getAttribute('title'))
    || Boolean(el.closest('[title]'))
    || Boolean(el.querySelector('[title]'));
  const clipped = [];
  for (const el of document.querySelectorAll('.infra-console-main *')) {
    if (!el.getClientRects().length) continue;
    if (el.clientHeight === 0) continue;
    const hasText = [...el.childNodes].some((n) => n.nodeType === 3 && (n.textContent || '').trim().length > 1);
    if (!hasText) continue;
    const cs = getComputedStyle(el);
    const clippedByBox = (cs.overflow === 'hidden' || cs.overflowX === 'hidden' || cs.textOverflow === 'ellipsis');
    if (!clippedByBox) continue;
    if (el.scrollWidth <= el.clientWidth + 2 && el.scrollHeight <= el.clientHeight + 2) continue;
    if (inScrollableX(el) || hasFullText(el)) continue;
    clipped.push({ sel: el.tagName + '.' + String(el.className || '').split(' ').filter(Boolean).slice(0, 2).join('.'), text: (el.innerText || '').trim().slice(0, 24), sw: el.scrollWidth, cw: el.clientWidth });
    if (clipped.length >= 8) break;
  }
  return { clipped };
})())`) || '{}');

/* ── 1.4.10 重排：320 CSS px（= 1280 视口 400% 缩放） ──────────── */
for (const [route, ready] of ROUTES) {
  await openRoute(route, ready, 320, 800, 1);
  const r = await reflowProbe();
  record(`320px 重排-${route} 无整页双向滚动`, r.overflowX === false && (r.offenders || []).length === 0, JSON.stringify(r));
}

/* ── 1.4.4 文本缩放：浏览器 200%（1440 视口 → 720 CSS px） ─────── */
for (const [route, ready] of ROUTES) {
  await openRoute(route, ready, 720, 450, 1);
  const z = await zoomProbe();
  record(`200% 缩放-${route} 文本未被裁切`, (z.clipped || []).length === 0, JSON.stringify(z));
}

const failed = results.filter((r) => !r.ok);
console.log(`\n=== 重排与文本缩放审计：${results.length - failed.length}/${results.length} 通过 ===`);
if (failed.length) failed.forEach((r) => console.log(`  失败：${r.name} — ${r.detail || ''}`));
process.exit(failed.length ? 1 : 0);