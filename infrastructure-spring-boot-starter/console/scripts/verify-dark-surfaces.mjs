#!/usr/bin/env node
/**
 * 暗色面全量扫描（2026-11-25，用户「暗色主题下的问题怎么还没修复完」「全面扫描」）。
 *
 * <p>背景：antd 的**组件级变量**（--ant-collapse-content-bg / --ant-descriptions-* 等）
 * 定义在组件根节点上、按亮色算出，antd-dark-vars.css 的全局表覆盖不到；页面级暗色
 * 扫面只看外壳，抽屉/弹层/下拉这些 portal 面扫不到——连接抽屉「连接坐标」白底就是
 * 这样漏出去的。本脚本把「页面 + 抽屉 + 弹层 + 下拉 + 确认框」逐一在暗色下打开并扫描：
 *
 * <ol>
 *   <li>白底：可见元素背景亮度 &gt; 0.85 且不透明度 ≥ 0.5（面积 &gt; 600px²），
 *       半透明白填充（rgba 低 alpha）不误报；</li>
 *   <li>不可读文字：直接文本节点的「前景色按 alpha 叠加到有效背景」后，
 *       与背景亮度差 &lt; 0.12 且两者都 &lt; 0.22——深底深字/浅底浅字才算，
 *       绿底深字的品牌按钮不误报；disabled 态（antd 25% 白）按设计排除；</li>
 *   <li>荧光边框：实色边框亮度 ≥ 0.85 且面积 &gt; 600px²（白砖的伴随症状）。</li>
 * </ol>
 *
 * <p>只读：只打开抽屉/表单/弹层，不提交、不删除、不发布（mock 数据不落任何写）。
 * 前置：`npm run build` + `FLAT_PREVIEW_PORT=8898 npm run preview`。
 * 失败态页面为可选增强：另起一个 `FLAT_PREVIEW_FAIL=1` 预览站，用
 * `DARK_SURFACE_FAIL_PORT=8897` 传入端口即可追加六页「错误面」扫描。
 * 独立 Chrome + 独立 profile；与点击普查共用预览站但不改数据，故不加互斥锁。
 */
import { spawn, spawnSync } from 'node:child_process';
import { rmSync } from 'node:fs';
import { setTimeout as sleep } from 'node:timers/promises';

import { previewPort } from './previewPort.mjs';

const PORT = previewPort();
let DP = Number(process.env.DARK_SURFACE_DEBUG_PORT || 9641);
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

setTimeout(() => { console.error('  ✗ WATCHDOG'); process.exit(3); }, 240000);

const profileDir = `${process.cwd()}/.tmp-chrome-darksurface-${process.pid}`;
try { rmSync(profileDir, { recursive: true, force: true }); } catch { /* ignore */ }
const chrome = spawn('C:/Program Files/Google/Chrome/Application/chrome.exe', [
  '--remote-debugging-port=' + DP, '--headless=new', '--no-first-run', '--no-sandbox',
  '--user-data-dir=' + profileDir, 'about:blank',
], { stdio: 'ignore' });
setTimeout(() => {
  try { spawnSync('taskkill', ['/PID', String(chrome.pid), '/T', '/F'], { stdio: 'ignore' }); } catch { /* ignore */ }
}, 235000);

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
           localStorage.setItem('infra-console-theme','dark');`,
});

const results = [];
const record = (name, ok, detail = '') => {
  results.push({ name, ok, detail });
  console.log(`  ${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` — ${detail}` : ''}`);
};

const clickText = (patternSource, { scope = 'body' } = {}) => evalJs(`(() => {
  const re = new RegExp(${JSON.stringify(patternSource)});
  const roots = [...document.querySelectorAll(${JSON.stringify(scope)})].filter((n) => n.getClientRects().length);
  const root = roots[roots.length - 1] || document.body;
  const candidates = [...root.querySelectorAll('button, [role=button], [role=menuitem], [role=tab], a, li')]
    .filter((el) => el.getClientRects().length && re.test(((el.innerText || '').trim() || el.getAttribute('aria-label') || '').trim()));
  const inner = candidates.filter((el) => !candidates.some((other) => other !== el && el.contains(other)));
  const target = inner[0] || candidates[0];
  if (!target) return false;
  target.dispatchEvent(new MouseEvent('click', { bubbles: true }));
  return true;
})()`);

const dismiss = async () => {
  for (let round = 0; round < 3; round += 1) {
    await evalJs(`(() => {
      const masks = [...document.querySelectorAll('.ant-drawer-mask, .ant-modal-mask')].filter((n) => n.getClientRects().length);
      const top = masks[masks.length - 1];
      if (top) top.dispatchEvent(new MouseEvent('click', { bubbles: true }));
      for (const sel of ['.ant-drawer-close', '.ant-modal-close', '.ant-popconfirm-buttons button:not(.ant-btn-primary)']) {
        const el = [...document.querySelectorAll(sel)].find((n) => n.getClientRects().length);
        if (el) { el.click(); return; }
      }
      document.body.dispatchEvent(new MouseEvent('mousedown', { bubbles: true, clientX: 2, clientY: 2 }));
      document.body.dispatchEvent(new MouseEvent('mouseup', { bubbles: true, clientX: 2, clientY: 2 }));
      document.body.dispatchEvent(new MouseEvent('click', { bubbles: true, clientX: 2, clientY: 2 }));
    })()`);
    await send('Input.dispatchKeyEvent', { type: 'keyDown', key: 'Escape', code: 'Escape', windowsVirtualKeyCode: 27 });
    await send('Input.dispatchKeyEvent', { type: 'keyUp', key: 'Escape', code: 'Escape', windowsVirtualKeyCode: 27 });
    await sleep(300);
  }
};

let booted = false;
const openRoute = async (route, readySelector) => {
  if (!booted) {
    await send('Page.navigate', { url: `http://127.0.0.1:${PORT}/index.html#/${route}` });
    booted = true;
  } else {
    await evalJs(`location.hash = '#/${route}'`);
  }
  for (let i = 0; i < 40; i += 1) {
    const ready = await evalJs(`Boolean(document.querySelector('.infra-console-shell')
      && document.documentElement.dataset.theme === 'dark'
      && ${readySelector ? `document.querySelector(${JSON.stringify(readySelector)})` : 'true'})`);
    if (ready) break;
    await sleep(200);
  }
  await sleep(500);
  const alive = await evalJs(`Boolean(document.querySelector('.infra-console-shell') && document.documentElement.dataset.theme === 'dark')`);
  if (!alive) {
    console.error(`  ✗ 预览应用未就绪或不在暗色（#/${route}）——本轮作废，请重跑`);
    process.exit(5);
  }
};

/** 扫当前可见面：白底 / 不可读文字 / 荧光边框；返回精简到的 offender 列表。 */
const sweep = async () => JSON.parse(await evalJs(`JSON.stringify((() => {
  const parse = (css) => {
    const m = /rgba?\\((\\d+),\\s*(\\d+),\\s*(\\d+)(?:,\\s*([\\d.]+))?\\)/.exec(css || '');
    if (!m) return null;
    return { lum: (0.2126 * m[1] + 0.7152 * m[2] + 0.0722 * m[3]) / 765, alpha: m[4] === undefined ? 1 : Number(m[4]) };
  };
  const effectiveBg = (el) => {
    let n = el;
    while (n && n !== document.documentElement) {
      const p = parse(getComputedStyle(n).backgroundColor);
      if (p && p.alpha >= 0.5) return p;
      n = n.parentElement;
    }
    return { lum: 0.07, alpha: 1 };
  };
  const isDisabled = (el) => Boolean(el.closest('[disabled], [aria-disabled="true"]'))
    || Boolean(el.closest('[class*="disabled"]'));
  const whites = new Map();
  const darkText = new Map();
  const brightBorders = new Map();
  for (const el of document.querySelectorAll('body *')) {
    if (!el.getClientRects().length) continue;
    const cs = getComputedStyle(el);
    if (cs.visibility === 'hidden' || Number(cs.opacity) === 0) continue;
    const r = el.getBoundingClientRect();
    const area = r.width * r.height;
    if (area < 60) continue;
    const sel = el.tagName + '.' + String(el.className || '').split(' ').filter(Boolean).slice(0, 2).join('.');
    const bg = parse(cs.backgroundColor);
    if (bg && bg.alpha >= 0.5 && bg.lum > 0.85 && area > 600) whites.set(sel, (whites.get(sel) || 0) + 1);
    const hasDirectText = [...el.childNodes].some((n) => n.nodeType === 3 && (n.textContent || '').trim());
    if (hasDirectText && !isDisabled(el)) {
      const fg = parse(cs.color);
      // alpha≈0 是 antd 的「搜索中把选中值隐形」等设计态（.ant-select-content-has-search-value），不是主题缺陷
      if (fg && fg.alpha >= 0.05) {
        const eb = effectiveBg(el);
        const rendered = fg.lum * fg.alpha + eb.lum * (1 - fg.alpha);
        if (rendered < 0.22 && eb.lum < 0.22 && Math.abs(rendered - eb.lum) < 0.12) {
          darkText.set(sel, { color: cs.color, text: (el.innerText || '').slice(0, 24) });
        }
      }
    }
    if (cs.borderTopStyle !== 'none' && parseFloat(cs.borderTopWidth) > 0) {
      const bt = parse(cs.borderTopColor);
      if (bt && bt.alpha >= 0.5 && bt.lum >= 0.85 && area > 600) brightBorders.set(sel, (brightBorders.get(sel) || 0) + 1);
    }
  }
  return {
    theme: document.documentElement.dataset.theme || '',
    whites: [...whites.entries()].slice(0, 12),
    darkText: [...darkText.entries()].slice(0, 8),
    brightBorders: [...brightBorders.entries()].slice(0, 8),
  };
})())`) || '{}');

const checkSurface = async (name, detailExtra = '') => {
  const s = await sweep();
  const clean = s.theme === 'dark'
    && Array.isArray(s.whites) && s.whites.length === 0
    && Array.isArray(s.darkText) && s.darkText.length === 0
    && Array.isArray(s.brightBorders) && s.brightBorders.length === 0;
  record(`${name} 暗色面无白底/不可读字/荧光边`, clean, JSON.stringify(s) + detailExtra);
};

const openFirstRow = () => evalJs(`(() => {
  const row = [...document.querySelectorAll('tbody tr.ant-table-row')].find((n) => n.getClientRects().length);
  if (!row) return false;
  row.dispatchEvent(new MouseEvent('click', { bubbles: true }));
  return true;
})()`);
const expandAllFolds = () => evalJs(`(() => {
  const heads = [...document.querySelectorAll('.ant-drawer .ant-collapse-header')].filter((n) => n.getClientRects().length);
  for (const head of heads) {
    const item = head.closest('.ant-collapse-item');
    if (item && !item.className.includes('active')) head.dispatchEvent(new MouseEvent('click', { bubbles: true }));
  }
  return heads.length;
})()`);

/* ── 页面级（六页） ─────────────────────────────────────────── */
for (const [route, ready] of [
  ['connections', 'tbody tr.ant-table-row'],
  ['resource-locator', 'tbody tr.ant-table-row'],
  ['platform-links', '.platform-link-group, .platform-link-card, .ant-table-row'],
  ['sources', 'tbody tr.ant-table-row'],
  ['config-center', 'tbody tr.ant-table-row'],
  ['mcp', '[role=tab]'],
]) {
  await openRoute(route, ready);
  await checkSurface(`${route} 页面`);
}

/* ── 连接中心 portal 面 ─────────────────────────────────────── */
await openRoute('connections', 'tbody tr.ant-table-row');
await openFirstRow();
await sleep(1100);
await expandAllFolds();
await sleep(800);
await checkSurface('连接详情抽屉（全部折叠区展开）');
await dismiss();

await clickText('^更多筛选$');
await sleep(700);
await checkSurface('连接-更多筛选弹层');
await dismiss();

await clickText('^列设置$');
await sleep(700);
await checkSurface('连接-列设置弹层');
await dismiss();

await clickText('^导出');
await sleep(700);
await checkSurface('连接-导出下拉');
await dismiss();

/* ── 资源中心 portal 面 ─────────────────────────────────────── */
await openRoute('resource-locator', 'tbody tr.ant-table-row');
await openFirstRow();
await sleep(1100);
await checkSurface('资源详情抽屉');
const resTabs = await evalJs(`(() => {
  const tabs = [...document.querySelectorAll('.ant-drawer .ant-tabs-tab, .ant-drawer [role=tab]')]
    .filter((n) => n.getClientRects().length).map((n) => (n.innerText || '').trim()).filter(Boolean).slice(0, 6);
  return tabs;
})()`);
if (Array.isArray(resTabs)) {
  for (const tab of resTabs.slice(0, 4)) {
    const clicked = await clickText(`^${tab.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}$`, { scope: '.ant-drawer' });
    if (!clicked) continue;
    await sleep(600);
    await checkSurface(`资源详情抽屉-${tab}`);
  }
}
await dismiss();
await clickText('^导出');
await sleep(700);
await checkSurface('资源-导出下拉');
await dismiss();

/* ── 平台链接：编辑抽屉 + 删除确认 ─────────────────────────── */
await openRoute('platform-links', '.platform-link-group, .platform-link-card, .ant-table-row');
await clickText('^编\\s*辑$');
await sleep(1000);
await checkSurface('平台链接-编辑抽屉');
await dismiss();
await clickText('^删\\s*除$');
await sleep(700);
await checkSurface('平台链接-删除确认');
await dismiss();

/* ── 来源：明细 / 调整规则 ─────────────────────────────────── */
await openRoute('sources', 'tbody tr.ant-table-row');
// 「明细 / 调整规则」挂在「已选来源」的动作行上（未选中不渲染）——先点一行，
// 这也是真实用户路径：先选来源，动作才出现。
await evalJs(`(() => {
  const row = [...document.querySelectorAll('.sources-row')].find((n) => n.getClientRects().length);
  if (row) row.dispatchEvent(new MouseEvent('click', { bubbles: true }));
  return Boolean(row);
})()`);
await sleep(900);
for (const label of ['^明细$', '^调整规则$']) {
  const clicked = await clickText(label);
  if (!clicked) {
    record(`来源-${label.replace(/[\^$]/g, '')} 可打开`, false, '入口未找到');
    continue;
  }
  await sleep(1000);
  await checkSurface(`来源-${label.replace(/[\^$]/g, '')}`);
  await dismiss();
}

/* ── 服务配置：原文抽屉 / 新建配置 / 批量导入 ───────────────── */
await openRoute('config-center', 'tbody tr.ant-table-row');
const dataIdClicked = await evalJs(`(() => {
  const cell = [...document.querySelectorAll('tbody tr.ant-table-row td')]
    .map((td) => [...td.querySelectorAll('button, a, span')].find((n) => n.getClientRects().length && /\\.[A-Za-z]+$/.test((n.innerText || '').trim())))
    .find(Boolean);
  if (!cell) return false;
  cell.dispatchEvent(new MouseEvent('click', { bubbles: true }));
  return true;
})()`);
if (!dataIdClicked) {
  // 退路：直接点第一行（行点击=查看原文/详情）
  await openFirstRow();
}
await sleep(1200);
await checkSurface('服务配置-配置原文抽屉');
await dismiss();
await clickText('^新建配置$');
await sleep(1000);
await checkSurface('服务配置-新建配置抽屉');
await dismiss();
await clickText('^批量导入$');
await sleep(900);
await checkSurface('服务配置-批量导入弹层');
await dismiss();

/* ── MCP：客户端接入 / 审计下拉 ────────────────────────────── */
await openRoute('mcp', '[role=tab]');
await clickText('^03');
await sleep(900);
await checkSurface('MCP-客户端接入面');
const selectOpened = await evalJs(`(() => {
  const el = [...document.querySelectorAll('[aria-label]')]
    .find((n) => n.getAttribute('aria-label') === '按结果状态筛选调用留档' && n.getClientRects().length);
  if (!el) return false;
  const trigger = el.closest('.ant-select')?.querySelector('.ant-select-selector') || el;
  trigger.dispatchEvent(new MouseEvent('mousedown', { bubbles: true }));
  return true;
})()`);
if (selectOpened) {
  await sleep(600);
  await checkSurface('MCP-审计状态下拉');
  await dismiss();
}
await clickText('^调用审计');
await sleep(900);
await clickText('^导出');
await sleep(700);
await checkSurface('MCP-审计导出下拉');
await dismiss();

/* ── 第二批：视图/命令面板/对比/新建表单/检查器/浮层提示 ─────── */
await openRoute('connections', 'tbody tr.ant-table-row');
await clickText('^常用视图$');
await sleep(700);
await checkSurface('连接-常用视图弹层');
await dismiss();
const rowMenuClicked = await evalJs(`(() => {
  const btn = [...document.querySelectorAll('tbody tr.ant-table-row button, tbody tr.ant-table-row [role=button]')]
    .find((n) => n.getClientRects().length && (n.getAttribute('aria-label') || '') === '更多连接操作');
  if (!btn) return false;
  btn.dispatchEvent(new MouseEvent('click', { bubbles: true }));
  return true;
})()`);
record('连接-更多连接操作 可打开', rowMenuClicked, '');
if (rowMenuClicked) {
  await sleep(700);
  await checkSurface('连接-行操作下拉');
  await dismiss();
}
const copyFallbackClicked = await evalJs(`(() => {
  const btn = [...document.querySelectorAll('tbody tr.ant-table-row button')]
    .find((n) => n.getClientRects().length && (n.getAttribute('aria-label') || '') === '复制首选客户端配置');
  if (!btn) return false;
  btn.dispatchEvent(new MouseEvent('click', { bubbles: true }));
  return true;
})()`);
if (copyFallbackClicked) {
  await sleep(1000);
  await checkSurface('连接-复制出口（手工复制抽屉/浮层提示）');
  await dismiss();
}

await openRoute('resource-locator', 'tbody tr.ant-table-row');
await clickText('^常用视图$');
await sleep(700);
await checkSurface('资源-常用视图弹层');
await dismiss();
await clickText('^跨源与孤儿$');
await sleep(1000);
await checkSurface('资源-跨源与孤儿抽屉');
await dismiss();
await clickText('^分布$');
await sleep(800);
await checkSurface('资源-分布弹层');
await dismiss();
await send('Input.dispatchKeyEvent', { type: 'keyDown', key: 'k', code: 'KeyK', windowsVirtualKeyCode: 75, modifiers: 2 });
await send('Input.dispatchKeyEvent', { type: 'keyUp', key: 'k', code: 'KeyK', windowsVirtualKeyCode: 75, modifiers: 2 });
await sleep(800);
const paletteShown = await evalJs(`Boolean([...document.querySelectorAll('.command-palette-drawer')].find((n) => n.getClientRects().length))`);
record('资源-命令面板 可打开', paletteShown, '');
if (paletteShown) await checkSurface('资源-命令面板');
await dismiss();

await openRoute('config-center', 'tbody tr.ant-table-row');
await clickText('^发布流水$');
await sleep(1000);
await checkSurface('服务配置-发布流水抽屉');
await dismiss();
await clickText('^整组对比');
await sleep(1000);
await checkSurface('服务配置-整组对比抽屉');
await dismiss();
await clickText('与环境对比');
await sleep(1000);
await checkSurface('服务配置-与环境对比抽屉');
await dismiss();

await openRoute('platform-links', '.platform-link-group, .platform-link-card, .ant-table-row');
await clickText('^新增链接$');
await sleep(1000);
await checkSurface('平台链接-新增链接抽屉');
await dismiss();
const revealClicked = await clickText('^显\\s*示$');
if (revealClicked) {
  await sleep(800);
  await checkSurface('平台链接-凭据揭示态');
  await clickText('^隐\\s*藏$');
  await sleep(500);
}
await clickText('^复制$');
await sleep(800);
await checkSurface('平台链接-复制出口（浮层提示）');
await dismiss();

await openRoute('mcp', '[role=tab]');
await clickText('^密钥');
await sleep(900);
await clickText('^cursor-readonly');
await sleep(800);
for (const seg of ['^概览$', '^范围$', '^调用$', '^记录$']) {
  const clicked = await clickText(seg, { scope: '.mcp-inspector' });
  if (!clicked) {
    record(`MCP-检查器${seg.replace(/\^|\$/g, '')} 可切换`, false, '入口未找到');
    continue;
  }
  await sleep(600);
  await checkSurface(`MCP-检查器-${seg.replace(/\^|\$/g, '')}`);
}
await clickText('^签发密钥$');
await sleep(900);
await checkSurface('MCP-签发表单展开');
await clickText('^收起表单$');
await sleep(600);
await clickText('^调用审计');
await sleep(900);
// 审计表收编统一引擎后，展开入口是行内 .mcp-audit-expander 按钮（2026-12-02）。
const auditRowClicked = await evalJs(`(() => {
  const btn = [...document.querySelectorAll('[data-console-table="mcp|audit"] .mcp-audit-expander')]
    .find((n) => n.getClientRects().length);
  if (!btn) return false;
  btn.click();
  return true;
})()`);
record('MCP-审计行可展开', auditRowClicked, '');
if (auditRowClicked) {
  await sleep(900);
  await checkSurface('MCP-审计行展开（排障包）');
}

/* ── 可选：失败态页面（另起 FLAT_PREVIEW_FAIL=1 预览，端口经 DARK_SURFACE_FAIL_PORT 传入） ── */
const FAIL_PORT = Number(process.env.DARK_SURFACE_FAIL_PORT || 0);
if (FAIL_PORT) {
  await send('Page.navigate', { url: `http://127.0.0.1:${FAIL_PORT}/index.html#/connections` });
  let failBooted = false;
  for (let i = 0; i < 50; i += 1) {
    if (await evalJs(`Boolean(document.querySelector('.infra-console-shell') && document.documentElement.dataset.theme === 'dark')`)) {
      failBooted = true;
      break;
    }
    await sleep(300);
  }
  if (!failBooted) {
    console.error('  ✗ 失败态预览未就绪/非暗色——本轮作废');
    process.exit(5);
  }
  for (const route of ['connections', 'resource-locator', 'platform-links', 'sources', 'config-center', 'mcp']) {
    await evalJs(`location.hash = '#/${route}'`);
    await sleep(1300);
    const hasFailureFace = await evalJs(`(() => {
      const alert = [...document.querySelectorAll('.ant-alert, .ant-result, [class*="empty"]')]
        .some((n) => n.getClientRects().length);
      const text = document.body.innerText || '';
      return alert || /失败|重试|未加载|不可达|读取失败/.test(text);
    })()`);
    const s = await sweep();
    const clean = hasFailureFace && s.theme === 'dark'
      && s.whites.length === 0 && s.darkText.length === 0 && s.brightBorders.length === 0;
    record(`失败态-${route} 暗色错误面可读且无白砖`, clean, JSON.stringify({ hasFailureFace, ...s }));
  }
}

/* ── 汇总 ─────────────────────────────────────────────────── */
const failed = results.filter((r) => !r.ok);
console.log(`\n=== 暗色面扫描：${results.length - failed.length}/${results.length} 通过 ===`);
if (failed.length) {
  failed.forEach((r) => console.log(`  失败：${r.name} — ${r.detail || ''}`));
}
process.exit(failed.length ? 1 : 0);
