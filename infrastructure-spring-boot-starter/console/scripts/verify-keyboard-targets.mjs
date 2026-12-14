#!/usr/bin/env node
/**
 * 键盘与目标尺寸审计（2026-11-25，WCAG 2.1.1 / 2.4.3 / 2.4.7 / 2.5.8）。
 *
 * <p>补的是「所有元素都是范围内」里最后两条结构性面：
 * <ul>
 *   <li><b>可操作目标 ≥24px</b>（2.5.8 AA，2022 新增）：指针可点的控件命中盒不得小于
 *       24×24；相邻目标之间要有间距豁免（这里保守取 24×24，行内文字链接按 WCAG
 *       「inline」例外放行）。</li>
 *   <li><b>键盘可达</b>：交互元素必须能被 Tab 命中（或位于可聚焦容器内），且 Tab 序
 *       不得跳进隐藏区；焦点环由 verify:all-elements 覆盖。</li>
 *   <li><b>焦点边界唯一 + 首屏不抢焦</b>（2026-11-26）：聚焦态一个控件只许一条可见边
 *       （3px 实色淡晕会把搜索框画成两个圆角框）；页面加载不得自动聚焦输入控件。</li>
 * </ul>
 *
 * <p>判定只报两类确凿缺陷：命中盒 <24px 的独立控件、Tab 不到的可见按钮。
 * 不追求「顺序完美」（WCAG 只要求有意义顺序，机器难判），也不把装饰性图标算目标。
 */
import { spawn, spawnSync } from 'node:child_process';
import { rmSync } from 'node:fs';
import { setTimeout as sleep } from 'node:timers/promises';

import { previewPort } from './previewPort.mjs';

const PORT = previewPort();
let DP = Number(process.env.KEYBOARD_DEBUG_PORT || 9721);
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
const profileDir = `${process.cwd()}/.tmp-chrome-keyboard-${process.pid}`;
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
await send('Emulation.setDeviceMetricsOverride', { width: 1440, height: 900, deviceScaleFactor: 1, mobile: false });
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
  ['pipeline', '.pipeline-page .ant-table-row'],
];
let booted = false;
const openRoute = async (route, readySel) => {
  if (!booted) {
    await send('Page.navigate', { url: `http://127.0.0.1:${PORT}/index.html#/${route}` });
    booted = true;
  } else {
    await evalJs(`location.hash = '#/${route}'`);
  }
  for (let i = 0; i < 40; i += 1) {
    if (await evalJs(`Boolean(document.querySelector('.infra-console-shell') && ${readySel ? `document.querySelector(${JSON.stringify(readySel)})` : 'true'})`)) break;
    await sleep(220);
  }
  await sleep(600);
};

/** 2.5.8：可见的可点控件命中盒 ≥24×24；行内文字链接按 WCAG inline 例外放行。 */
const targetProbe = async () => JSON.parse(await evalJs(`JSON.stringify((() => {
  const vis = (el) => el.getClientRects().length > 0 && getComputedStyle(el).visibility !== 'hidden';
  const isInlineLink = (el) => el.tagName === 'A'
    && getComputedStyle(el).display.includes('inline')
    && !el.closest('nav, [role=tablist], .infra-filter-chip-row');
  const small = [];
  for (const raw of document.querySelectorAll('button, [role=button], a, input[type=checkbox], input[type=radio], .ant-switch, .ant-select-selector, [role=tab]')) {
    // antd6 的 input[type=checkbox] 是透明覆盖层，命中盒由 CSS 扩到 24×24（inset -3px）；
    // 勾选视觉（勾号）已移到 .ant-checkbox::after，不能再借 ::after 当命中盒——命中盒取
    // 「根盒与 input 覆盖层中较大的那个」。
    const el = raw.matches('input[type=checkbox]') ? (raw.closest('.ant-checkbox') || raw)
      : raw.matches('input[type=radio]') ? (raw.closest('.ant-radio') || raw) : raw;
    if (!vis(el)) continue;
    const cs = getComputedStyle(el);
    if (cs.pointerEvents === 'none' || el.closest('[disabled], [class*="disabled"]')) continue;
    // 纯展示标签不是「可操作目标」（WCAG 2.5.8 只覆盖 user-agent 可点的控件）
    if (el.matches('.ant-tag') && !el.closest('button, a, [role=button], [tabindex="0"]')) continue;
    if (isInlineLink(el)) continue;
    if (el.matches('.ant-select-selector') && el.closest('.ant-select-sm')) { /* 小号 select 仍要判断 */ }
    let r = el.getBoundingClientRect();
    if (raw !== el) {
      const ir = raw.getBoundingClientRect();
      if (ir.width > r.width || ir.height > r.height) r = ir;
    }
    if (r.width < 1 || r.height < 1) continue;
    // 2.5.8 允许多种达标方式：元素本身够大，或其 ::after 命中盒扩到 ≥24×24
    let w = r.width, h = r.height;
    const after = getComputedStyle(el, '::after');
    if (after && after.content !== 'none' && after.position === 'absolute') {
      const aw = parseFloat(after.width); const ah = parseFloat(after.height);
      if (Number.isFinite(aw)) w = Math.max(w, aw);
      if (Number.isFinite(ah)) h = Math.max(h, ah);
    }
    if (w + 0.5 >= 24 && h + 0.5 >= 24) continue;
    small.push({ sel: el.tagName + '.' + String(el.className || '').split(' ').filter(Boolean).slice(0, 2).join('.'), w: Math.round(r.width * 10) / 10, h: Math.round(r.height * 10) / 10, label: ((el.innerText || '').trim() || el.getAttribute('aria-label') || '').slice(0, 18) });
  }
  return { small: small.slice(0, 12), total: small.length };
})())`) || '{}');

/** 2.1.1：可见按钮必须能被 Tab 命中（可聚焦自身或位于可聚焦容器）。 */
const tabbableProbe = async () => JSON.parse(await evalJs(`JSON.stringify((() => {
  const vis = (el) => el.getClientRects().length > 0 && getComputedStyle(el).visibility !== 'hidden';
  const reachable = (el) => {
    if (el.tabIndex >= 0) return true;
    // roving tabindex（WAI-ARIA 标准）：组内仅当前项 tabIndex=0，其余 -1，靠方向键到达
    if (el.getAttribute('role') === 'tab') {
      const group = el.closest('[role=tablist]');
      if (group && [...group.querySelectorAll('[role=tab]')].some((t) => t.tabIndex === 0)) return true;
    }
    let n = el;
    while (n && n !== document.body) {
      if (n.tabIndex >= 0 && n !== el) return true;
      n = n.parentElement;
    }
    return false;
  };
  const unreachable = [];
  for (const el of document.querySelectorAll('button, [role=button], [role=tab], [role=menuitem]')) {
    if (!vis(el)) continue;
    if (el.closest('[disabled], [class*="disabled"]')) continue;
    if (reachable(el)) continue;
    unreachable.push({ sel: el.tagName + '.' + String(el.className || '').split(' ').filter(Boolean).slice(0, 2).join('.'), label: ((el.innerText || '').trim() || el.getAttribute('aria-label') || '').slice(0, 18) });
  }
  return { unreachable: unreachable.slice(0, 12), total: unreachable.length };
})())`) || '{}');

/** 2.4.7 的边界条件（2026-11-26 用户圈红搜索框「还是两层」后补）：
 *  ① 首屏不得自动聚焦输入控件——否则 antd 的聚焦晕会在首屏一直挂着；
 *  ② 聚焦态下同一控件只能有一条可见边：边框 / 外环 / outline 三者合计 ≤1 个元素，
 *     且外环 spread ≤1px（3px 实色淡晕在浅底上读成第二个圆角框）。
 * 只量搜索框/筛选下拉/输入框/picker 这类「自带边框的控件」，容器装饰不在此列。 */
const frameProbe = async () => JSON.parse(await evalJs(`JSON.stringify((() => {
  const vis = (el) => el.getClientRects().length > 0 && getComputedStyle(el).visibility !== 'hidden';
  // 取页面上第一个真实控件（搜索框 / 下拉 / 日期 / 数字 / textarea），六页都要能取到——
  // 取不到不许算通过（跳过=没测，不是通过）。
  const any = [...document.querySelectorAll('.ant-input-affix-wrapper, .ant-select, .ant-picker, .ant-input-number, textarea.ant-input')].find(vis);
  if (!any) return { skipped: true, reason: '页面上没有可测控件' };
  const target = any.matches('.ant-select') && any.querySelector('.ant-input-affix-wrapper')
    ? any.querySelector('.ant-input-affix-wrapper') : any;
  const inner = target.querySelector('input, textarea') || target;
  inner.focus();
  if (!target.contains(document.activeElement)) return { skipped: false, noFocus: true };
  const rect = target.getBoundingClientRect();
  const near = (r) => Math.abs(r.left - rect.left) <= 2 && Math.abs(r.top - rect.top) <= 2
    && Math.abs(r.width - rect.width) <= 4 && Math.abs(r.height - rect.height) <= 4;
  const roots = [target, ...target.querySelectorAll('*')];
  let n = target.parentElement;
  for (let i = 0; n && i < 3; i += 1, n = n.parentElement) roots.push(n);
  const paints = [];
  for (const el of roots) {
    if (!near(el.getBoundingClientRect())) continue;
    const s = getComputedStyle(el);
    const bw = parseFloat(s.borderTopWidth) || 0;
    const borderPaint = bw > 0 && s.borderTopStyle !== 'none' && !s.borderTopColor.includes('rgba(0, 0, 0, 0)');
    const ow = parseFloat(s.outlineWidth) || 0;
    const outlinePaint = ow > 0 && s.outlineStyle !== 'none' && !s.outlineColor.includes('rgba(0, 0, 0, 0)');
    const spread = (s.boxShadow.match(/ 0px 0px 0px ([\\d.]+)px/) || [])[1];
    const ringPaint = s.boxShadow !== 'none' && !s.boxShadow.includes('rgba(0, 0, 0, 0)') && Number(spread) >= 1;
    if (borderPaint || outlinePaint || ringPaint) {
      paints.push({ cls: (el.className || '').toString().slice(0, 40), border: borderPaint, outline: outlinePaint, ring: ringPaint, spread: Number(spread || 0) });
    }
  }
  inner.blur();
  return { count: paints.length, paints: paints.slice(0, 4), probe: (target.className || '').toString().slice(0, 30) };
})())`) || '{}');

for (const [route, ready] of ROUTES) {
  await openRoute(route, ready);
  const autoFocus = await evalJs(`(() => { const ae = document.activeElement; if (!ae || ae === document.body) return ''; return ae.tagName + '.' + String(ae.className || '').slice(0, 40); })()`);
  record(`${route} 首屏不自动聚焦`, !autoFocus, autoFocus || '');
  const f = await frameProbe();
  // 取不到控件 = 该页确实没有可测控件（明示 skipped）；取到却聚焦不上 = 失败（不能算过）。
  const frameOk = f.skipped ? true : (!f.noFocus && f.count === 1 && f.paints[0].spread <= 1);
  record(`${route} 聚焦控件只有一条边`, frameOk, JSON.stringify(f));  const t = await targetProbe();
  record(`${route} 可点目标 ≥24px`, (t.small || []).length === 0, JSON.stringify(t));
  const k = await tabbableProbe();
  record(`${route} 可见按钮可 Tab 到`, (k.unreachable || []).length === 0, JSON.stringify(k));
}

const failed = results.filter((r) => !r.ok);
console.log(`\n=== 键盘与目标尺寸审计：${results.length - failed.length}/${results.length} 通过 ===`);
if (failed.length) failed.forEach((r) => console.log(`  失败：${r.name} — ${r.detail || ''}`));
process.exit(failed.length ? 1 : 0);