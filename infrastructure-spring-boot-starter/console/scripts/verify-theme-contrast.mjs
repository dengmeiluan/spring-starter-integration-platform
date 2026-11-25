#!/usr/bin/env node
/**
 * 主题对比度审计（2026-11-25，用户令「务必保证主题色完全符合人类视觉」）。
 *
 * <p>与 verify-dark-surfaces 的分工：那个守「暗色 portal 面有没有白砖/深字」，
 * 本脚本守**颜色本身是否读得清**——按 WCAG 2.x 计算「文字（含 alpha 合成）与其
 * 有效背景（含多层半透明背景合成）」的对比度，亮/暗两套主题都扫：
 *
 * <ul>
 *   <li>普通文字（&lt; 24px，或 &lt; 18.66px 且非粗体）：对比度 ≥ 4.5；</li>
 *   <li>大字号（≥ 24px，或 ≥ 18.66px 且粗体）：≥ 3.0；</li>
 *   <li>disabled / aria-hidden / sr-only / 透明字（antd 搜索态）按设计排除；</li>
 *   <li>只看直接文本节点，避免父容器重复计数；同选择器同色只报一次。</li>
 * </ul>
 *
 * <p>覆盖：六页 + 连接/资源抽屉（含折叠区与 tab）、平台编辑抽屉、来源规则抽屉、
 * 配置原文抽屉、批量导入弹层、MCP 检查器四页签、MCP 审计排障包——暗亮各扫一遍。
 * 前置：`npm run build` + `FLAT_PREVIEW_PORT=8898 npm run preview`。
 */
import { spawn, spawnSync } from 'node:child_process';
import { rmSync } from 'node:fs';
import { setTimeout as sleep } from 'node:timers/promises';

const PORT = Number(process.env.FLAT_PREVIEW_PORT || 8898);
let DP = Number(process.env.THEME_CONTRAST_DEBUG_PORT || 9651);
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

setTimeout(() => { console.error('  ✗ WATCHDOG'); process.exit(3); }, 420000);

const profileDir = `${process.cwd()}/.tmp-chrome-contrast-${process.pid}`;
try { rmSync(profileDir, { recursive: true, force: true }); } catch { /* ignore */ }
const chrome = spawn('C:/Program Files/Google/Chrome/Application/chrome.exe', [
  '--remote-debugging-port=' + DP, '--headless=new', '--no-first-run', '--no-sandbox',
  '--user-data-dir=' + profileDir, 'about:blank',
], { stdio: 'ignore' });
setTimeout(() => {
  try { spawnSync('taskkill', ['/PID', String(chrome.pid), '/T', '/F'], { stdio: 'ignore' }); } catch { /* ignore */ }
}, 415000);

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
      && ${readySelector ? `document.querySelector(${JSON.stringify(readySelector)})` : 'true'})`);
    if (ready) break;
    await sleep(200);
  }
  await sleep(500);
};

const toggleTheme = async (want) => {
  for (let i = 0; i < 10; i += 1) {
    const current = await evalJs(`document.documentElement.dataset.theme || ''`);
    if (current === want) return true;
    await clickText('切换深色主题|切换浅色主题');
    await sleep(400);
  }
  return (await evalJs(`document.documentElement.dataset.theme || ''`)) === want;
};

/**
 * WCAG 对比度扫描：文字（含 alpha）对有效背景（多层半透明合成）。
 * 返回按选择器+颜色聚合的违规列表与当前主题。
 */
const contrastScan = async () => JSON.parse(await evalJs(`JSON.stringify((() => {
  const parse = (css) => {
    if (!css) return null;
    let m = /^rgba?\\((\\d+),\\s*(\\d+),\\s*(\\d+)(?:,\\s*([\\d.]+))?\\)$/.exec(css.trim());
    if (m) {
      return { r: Number(m[1]) / 255, g: Number(m[2]) / 255, b: Number(m[3]) / 255, a: m[4] === undefined ? 1 : Number(m[4]) };
    }
    m = /^color\\(srgb\\s+([\\d.]+)\\s+([\\d.]+)\\s+([\\d.]+)(?:\\s*\\/\\s*([\\d.]+))?\\)$/.exec(css.trim());
    if (m) {
      return { r: Number(m[1]), g: Number(m[2]), b: Number(m[3]), a: m[4] === undefined ? 1 : Number(m[4]) };
    }
    return null;
  };
  const over = (top, bottom) => ({
    r: top.r * top.a + bottom.r * (1 - top.a),
    g: top.g * top.a + bottom.g * (1 - top.a),
    b: top.b * top.a + bottom.b * (1 - top.a),
    a: 1,
  });
  const linear = (c) => (c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4));
  const lum = (c) => 0.2126 * linear(c.r) + 0.7152 * linear(c.g) + 0.0722 * linear(c.b);
  const ratio = (a, b) => {
    const la = lum(a);
    const lb = lum(b);
    return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
  };
  const effectiveBg = (el) => {
    const stack = [];
    let n = el;
    while (n && n !== document.documentElement) {
      const c = parse(getComputedStyle(n).backgroundColor);
      if (c && c.a > 0.001) stack.push(c);
      n = n.parentElement;
    }
    const htmlBg = parse(getComputedStyle(document.documentElement).backgroundColor);
    const bodyBg = parse(getComputedStyle(document.body).backgroundColor);
    let base = (htmlBg && htmlBg.a > 0.5) ? htmlBg : ((bodyBg && bodyBg.a > 0.5) ? bodyBg : { r: 1, g: 1, b: 1, a: 1 });
    if (base.a < 1) base = { ...base, a: 1 };
    for (let i = stack.length - 1; i >= 0; i -= 1) base = over(stack[i], base);
    return base;
  };
  const isDisabled = (el) => Boolean(el.closest('[disabled], [aria-disabled="true"], [class*="disabled"], [class*="Disabled"]'));
  const offenders = new Map();
  for (const el of document.querySelectorAll('body *')) {
    if (!el.getClientRects().length) continue;
    if (el.closest('.infra-sr-only, [aria-hidden="true"]')) continue;
    const cs = getComputedStyle(el);
    if (cs.visibility === 'hidden' || Number(cs.opacity) === 0) continue;
    const direct = [...el.childNodes].some((n) => n.nodeType === 3 && (n.textContent || '').trim());
    if (!direct) continue;
    if (isDisabled(el)) continue;
    if (el.closest('.ant-select-content-has-search-value')) continue;
    const fg = parse(cs.color);
    if (!fg || fg.a < 0.05) continue;
    const bg = effectiveBg(el);
    const rendered = over(fg, bg);
    const size = parseFloat(cs.fontSize) || 14;
    const weight = Number(cs.fontWeight) || 400;
    const large = size >= 24 || (size >= 18.66 && weight >= 700);
    const need = large ? 3 : 4.5;
    const value = ratio(rendered, bg);
    if (value + 0.01 < need) {
      const sel = el.tagName + '.' + String(el.className || '').split(' ').filter(Boolean).slice(0, 2).join('.');
      const key = sel + '|' + cs.color;
      if (!offenders.has(key)) {
        offenders.set(key, {
          sel,
          color: cs.color,
          size: Math.round(size * 10) / 10,
          weight,
          ratio: Math.round(value * 100) / 100,
          need,
          text: (el.innerText || '').trim().slice(0, 26),
        });
      }
    }
  }
  return {
    theme: document.documentElement.dataset.theme || '',
    offenders: [...offenders.values()].slice(0, 16),
    total: offenders.size,
  };
})())`) || '{}');

const checkContrast = async (theme, surface) => {
  const s = await contrastScan();
  const clean = s.theme === theme && Array.isArray(s.offenders) && s.offenders.length === 0;
  record(`${theme === 'dark' ? '暗' : '亮'}-${surface} 文字对比度达标`, clean,
    JSON.stringify({ theme: s.theme, total: s.total, offenders: s.offenders }));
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

/** 每个主题跑一遍：六页 + 代表面。 */
const runTheme = async (theme) => {
  await openRoute('connections', 'tbody tr.ant-table-row');
  await toggleTheme(theme);
  for (const [route, ready] of [
    ['connections', 'tbody tr.ant-table-row'],
    ['resource-locator', 'tbody tr.ant-table-row'],
    ['platform-links', '.platform-link-group, .platform-link-card, .ant-table-row'],
    ['sources', 'tbody tr.ant-table-row'],
    ['config-center', 'tbody tr.ant-table-row'],
    ['mcp', '[role=tab]'],
  ]) {
    await openRoute(route, ready);
    await checkContrast(theme, `${route} 页面`);
  }

  await openRoute('connections', 'tbody tr.ant-table-row');
  await openFirstRow();
  await sleep(1100);
  await expandAllFolds();
  await sleep(700);
  await checkContrast(theme, '连接详情抽屉');
  await dismiss();

  await openRoute('resource-locator', 'tbody tr.ant-table-row');
  await openFirstRow();
  await sleep(1100);
  await checkContrast(theme, '资源详情抽屉');
  const tabs = await evalJs(`(() => [...document.querySelectorAll('.ant-drawer .ant-tabs-tab, .ant-drawer [role=tab]')]
    .filter((n) => n.getClientRects().length).map((n) => (n.innerText || '').trim()).filter(Boolean).slice(0, 3))()`);
  if (Array.isArray(tabs)) {
    for (const tab of tabs.slice(0, 2)) {
      const clicked = await clickText(`^${tab.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}$`, { scope: '.ant-drawer' });
      if (!clicked) continue;
      await sleep(600);
      await checkContrast(theme, `资源详情抽屉-${tab}`);
    }
  }
  await dismiss();

  await openRoute('platform-links', '.platform-link-group, .platform-link-card, .ant-table-row');
  await clickText('^编\\s*辑$');
  await sleep(1000);
  await checkContrast(theme, '平台链接-编辑抽屉');
  await dismiss();

  await openRoute('sources', 'tbody tr.ant-table-row');
  await clickText('^调整规则$');
  await sleep(1000);
  await checkContrast(theme, '来源-调整规则抽屉');
  await dismiss();

  await openRoute('config-center', 'tbody tr.ant-table-row');
  await clickText('^批量导入$');
  await sleep(900);
  await checkContrast(theme, '服务配置-批量导入弹层');
  await dismiss();

  await openRoute('mcp', '[role=tab]');
  await clickText('^04');
  await sleep(900);
  await clickText('^cursor-readonly');
  await sleep(800);
  await checkContrast(theme, 'MCP-密钥检查器');
  await clickText('^05');
  await sleep(900);
  const auditRowClicked = await evalJs(`(() => {
    const row = [...document.querySelectorAll('.mcp-table-audit .mcp-table-row:not(.is-head)')].find((n) => n.getClientRects().length);
    if (!row) return false;
    row.dispatchEvent(new MouseEvent('click', { bubbles: true }));
    return true;
  })()`);
  if (auditRowClicked) {
    await sleep(800);
    await checkContrast(theme, 'MCP-审计排障包');
  }
  await dismiss();
  await clickText('^导出');
  await sleep(700);
  await checkContrast(theme, 'MCP-审计导出下拉');
  await dismiss();
  await clickText('^签发密钥$');
  await sleep(900);
  await checkContrast(theme, 'MCP-签发表单');
  await clickText('^收起表单$');
  await sleep(500);

  await openRoute('connections', 'tbody tr.ant-table-row');
  for (const [name, re] of [['更多筛选弹层', '^更多筛选$'], ['列设置弹层', '^列设置$'], ['导出下拉', '^导出'], ['常用视图弹层', '^常用视图$']]) {
    const clicked = await clickText(re);
    if (!clicked) { record(`${theme === 'dark' ? '暗' : '亮'}-连接-${name}`, false, '入口未找到'); continue; }
    await sleep(700);
    await checkContrast(theme, `连接-${name}`);
    await dismiss();
  }
  const rowMenuClicked = await evalJs(`(() => {
    const btn = [...document.querySelectorAll('tbody tr.ant-table-row button')]
      .find((n) => n.getClientRects().length && (n.getAttribute('aria-label') || '') === '更多连接操作');
    if (!btn) return false;
    btn.dispatchEvent(new MouseEvent('click', { bubbles: true }));
    return true;
  })()`);
  if (rowMenuClicked) {
    await sleep(700);
    await checkContrast(theme, '连接-行操作下拉');
    await dismiss();
  }

  await openRoute('resource-locator', 'tbody tr.ant-table-row');
  for (const [name, re] of [['导出下拉', '^导出'], ['常用视图弹层', '^常用视图$'], ['跨源与孤儿抽屉', '^跨源与孤儿$'], ['分布弹层', '^分布$']]) {
    const clicked = await clickText(re);
    if (!clicked) { record(`${theme === 'dark' ? '暗' : '亮'}-资源-${name}`, false, '入口未找到'); continue; }
    await sleep(800);
    await checkContrast(theme, `资源-${name}`);
    await dismiss();
  }
  await send('Input.dispatchKeyEvent', { type: 'keyDown', key: 'k', code: 'KeyK', windowsVirtualKeyCode: 75, modifiers: 2 });
  await send('Input.dispatchKeyEvent', { type: 'keyUp', key: 'k', code: 'KeyK', windowsVirtualKeyCode: 75, modifiers: 2 });
  await sleep(800);
  if (await evalJs(`Boolean([...document.querySelectorAll('.command-palette-drawer')].find((n) => n.getClientRects().length))`)) {
    await checkContrast(theme, '资源-命令面板');
  }
  await dismiss();

  await openRoute('platform-links', '.platform-link-group, .platform-link-card, .ant-table-row');
  await clickText('^新增链接$');
  await sleep(900);
  await checkContrast(theme, '平台链接-新增链接抽屉');
  await dismiss();
  await clickText('^删\\s*除$');
  await sleep(700);
  await checkContrast(theme, '平台链接-删除确认');
  await dismiss();
  if (await clickText('^显\\s*示$')) {
    await sleep(700);
    await checkContrast(theme, '平台链接-凭据揭示态');
    await clickText('^隐\\s*藏$');
    await sleep(400);
  }

  await openRoute('sources', 'tbody tr.ant-table-row');
  await clickText('^明细$');
  await sleep(900);
  await checkContrast(theme, '来源-明细抽屉');
  await dismiss();

  await openRoute('config-center', 'tbody tr.ant-table-row');
  await clickText('^发布流水$');
  await sleep(900);
  await checkContrast(theme, '服务配置-发布流水抽屉');
  await dismiss();
  await clickText('^整组对比');
  await sleep(900);
  await checkContrast(theme, '服务配置-整组对比抽屉');
  await dismiss();
  await clickText('与环境对比');
  await sleep(900);
  await checkContrast(theme, '服务配置-与环境对比抽屉');
  await dismiss();
};

await runTheme('dark');
await runTheme('light');

const failed = results.filter((r) => !r.ok);
console.log(`\n=== 主题对比度审计：${results.length - failed.length}/${results.length} 通过 ===`);
if (failed.length) {
  failed.forEach((r) => console.log(`  失败：${r.name} — ${r.detail || ''}`));
}
process.exit(failed.length ? 1 : 0);
