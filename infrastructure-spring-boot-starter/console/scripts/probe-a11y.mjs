#!/usr/bin/env node
/**
 * 无障碍普查：六个页面 + MCP 五个工作台，逐项查**读屏真正拿到的信息**。
 *
 * <p>为什么要有它：2026-11-19 一天里靠人肉查了三类缺陷——整站没有 h1（页标题是 h4）、
 * 九个筛选控件没有可访问名、四个页面的搜索框只有占位符。这三类**截图完全看不出来**
 * （字号被 CSS 锁死、外观一模一样），只有读无障碍树才看得见。
 *
 * <p>查的五项：
 * <ol>
 *   <li>每个页面**恰好一个 h1**（多一个或少一个都算）</li>
 *   <li>标题层级**不跳级**（h1 → h3 这种）</li>
 *   <li>表单控件都有可访问名（aria-label / aria-labelledby / 包裹 label 都算）</li>
 *   <li>按钮与链接都有可访问名</li>
 *   <li>表格有列头语义（`columnheader` 或 `th`）</li>
 * </ol>
 *
 * <p>用法：
 * <pre>
 *   node scripts/probe-a11y.mjs                      # 需要预览站已起
 *   node scripts/probe-a11y.mjs --start-preview      # 自己起再收拾
 *   node scripts/probe-a11y.mjs --fail-on-issues     # 有问题就非零退出（给 CI）
 * </pre>
 */
import { join } from 'node:path';
import { tmpdir } from 'node:os';
import { spawn } from 'node:child_process';
import { setTimeout as sleep } from 'node:timers/promises';
import { existsSync } from 'node:fs';

const CDP_PORT = Number(process.env.CDP_PORT || 9567);
import { previewPort } from './previewPort.mjs';

const PREVIEW_PORT = previewPort();
const START_PREVIEW = process.argv.includes('--start-preview');
const FAIL_ON_ISSUES = process.argv.includes('--fail-on-issues');

const chromePath = [
  process.env.CHROME_PATH,
  'C:/Program Files/Google/Chrome/Application/chrome.exe',
  '/usr/bin/google-chrome',
  '/usr/bin/google-chrome-stable',
  '/usr/bin/chromium',
  '/usr/bin/chromium-browser',
].filter(Boolean).find((path) => existsSync(path));
if (!chromePath) {
  console.error('[FAIL] 找不到 Chrome（设置 CHROME_PATH）');
  process.exit(1);
}

/** 六个页面 + MCP 的五个工作台（`tab` 是 rail 序号，需要先点一下）。 */
const TARGETS = [
  ['连接中心', '#/connections'],
  ['资源中心', '#/resource-locator'],
  ['平台链接', '#/platform-links'],
  ['接入与规则', '#/sources'],
  ['服务配置', '#/config-center'],
  ['流水线', '#/pipeline'],
  ['MCP 01 接入', '#/mcp'],
  ['MCP 02 工具', '#/mcp', 1],
  ['MCP 03 客户端', '#/mcp', 2],
  ['MCP 04 密钥', '#/mcp', 3],
  ['MCP 05 审计', '#/mcp', 4],
];

const preview = START_PREVIEW
  ? spawn(process.execPath, ['scripts/flat-preview.mjs', String(PREVIEW_PORT)], { stdio: 'ignore' })
  : null;

const chrome = spawn(chromePath, [
  '--headless=new', `--remote-debugging-port=${CDP_PORT}`, '--no-first-run', '--no-sandbox',
  `--user-data-dir=${join(tmpdir(), 'infra-a11y-' + Date.now())}`,
], { stdio: 'ignore' });

let ws;
try {
  if (START_PREVIEW) {
    let up = false;
    for (let i = 0; i < 60; i += 1) {
      try {
        const response = await fetch(`http://127.0.0.1:${PREVIEW_PORT}/index.html`);
        if (response.ok) { up = true; break; }
      } catch { /* 还没起来 */ }
      await sleep(500);
    }
    if (!up) throw new Error(`预览站 ${PREVIEW_PORT} 没有就绪`);
  }

  let target;
  for (let i = 0; i < 60 && !target; i += 1) {
    try {
      target = (await (await fetch(`http://127.0.0.1:${CDP_PORT}/json/list`)).json()).find((x) => x.type === 'page');
    } catch { /* 还没起来 */ }
    if (!target) await sleep(300);
  }
  if (!target) throw new Error(`Chrome CDP 在 ${CDP_PORT} 没有就绪`);

  ws = new WebSocket(target.webSocketDebuggerUrl);
  await new Promise((resolve, reject) => {
    ws.addEventListener('open', resolve);
    ws.addEventListener('error', reject);
  });
  let id = 0;
  const pending = new Map();
  ws.addEventListener('message', (event) => {
    const message = JSON.parse(event.data);
    if (message.id && pending.has(message.id)) {
      pending.get(message.id)(message);
      pending.delete(message.id);
    }
  });
  const send = (method, params = {}) => new Promise((resolve) => {
    const current = ++id;
    pending.set(current, resolve);
    ws.send(JSON.stringify({ id: current, method, params }));
  });
  const evaluate = async (expression) => (await send('Runtime.evaluate', {
    expression, returnByValue: true, awaitPromise: true,
  })).result?.result?.value;

  await send('Page.enable');
  await send('Accessibility.enable');
  await send('Page.addScriptToEvaluateOnNewDocument', {
    source: `localStorage.setItem('infra-console-auth', JSON.stringify({ state: { token: 'design-review' }, version: 0 }));`,
  });
  await send('Emulation.setDeviceMetricsOverride', { width: 1440, height: 900, deviceScaleFactor: 1, mobile: false });

  let issues = 0;
  for (const [label, hash, tab] of TARGETS) {
    await send('Page.navigate', { url: `http://127.0.0.1:${PREVIEW_PORT}/index.html?t=${Date.now()}${hash}` });
    await sleep(4200);
    if (tab) {
      await evaluate(`document.querySelectorAll('.mcp-workbench-tab')[${tab}]?.click()`);
      await sleep(1600);
    }

    // ① ③ ④ ⑤ 用 DOM 判（快）；② 用无障碍树（权威）
    const dom = await evaluate(`(() => {
      const visible = (el) => el.offsetParent !== null;
      const fields = [...document.querySelectorAll('input, select, textarea')].filter(visible);
      const named = (el) => Boolean(el.getAttribute('aria-label') || el.getAttribute('aria-labelledby')
        || el.closest('label') || (el.labels && el.labels.length));
      const unnamedFields = fields.filter((el) => !named(el)).length;
      const buttons = [...document.querySelectorAll('button, a[href]')].filter(visible);
      const unnamedButtons = buttons.filter((el) => !(el.textContent || '').trim()
        && !el.getAttribute('aria-label') && !el.querySelector('[aria-label]')).length;
      const tables = [...document.querySelectorAll('table')].filter(visible);
      // antd 的 Table 把**表头与表体拆成两个 table 元素**（.ant-table-header / .ant-table-body），
      // 列头只在前者里。所以「表体那张没有 th」不算缺陷——只要同一个 .ant-table 里的表头表有 th。
      const hasHeader = (table) => {
        if (table.querySelector('th, [role=columnheader]')) return true;
        const wrapper = table.closest('.ant-table');
        return Boolean(wrapper && wrapper.querySelector('.ant-table-header table th, .ant-table-header table [role=columnheader]'));
      };
      const tablesWithoutHeaders = tables.filter((table) => !hasHeader(table)).length;
      return JSON.stringify({ unnamedFields, unnamedButtons, tables: tables.length, tablesWithoutHeaders });
    })()`);

    const tree = await send('Accessibility.getFullAXTree');
    const nodes = tree.result?.nodes ?? [];
    const levels = nodes
      .filter((node) => (node.role?.value ?? '') === 'heading')
      .map((node) => Number(node.properties?.find((prop) => prop.name === 'level')?.value?.value));
    const h1Count = levels.filter((level) => level === 1).length;
    const skips = levels.slice(1).filter((level, index) => level - levels[index] > 1).length;

    const parsed = JSON.parse(dom);
    const problems = [];
    if (h1Count !== 1) problems.push(`h1=${h1Count}（应为 1）`);
    if (skips) problems.push(`标题跳级 ${skips} 处`);
    if (parsed.unnamedFields) problems.push(`无名控件 ${parsed.unnamedFields}`);
    if (parsed.unnamedButtons) problems.push(`无名按钮/链接 ${parsed.unnamedButtons}`);
    if (parsed.tablesWithoutHeaders) problems.push(`无列头表格 ${parsed.tablesWithoutHeaders}`);

    issues += problems.length;
    const mark = problems.length ? 'FAIL' : 'PASS';
    console.log(`  ${mark}  ${label.padEnd(14)} h1=${h1Count} 标题序列=${levels.join(',') || '—'}`
      + ` 控件=${parsed.unnamedFields ? '有未命名' : 'ok'} 表格=${parsed.tables}`
      + (problems.length ? `  ← ${problems.join(' / ')}` : ''));
  }

  console.log(issues ? `\n共 ${issues} 类问题` : '\n全部通过');
  if (issues && FAIL_ON_ISSUES) process.exitCode = 1;
} catch (error) {
  console.error('[FAIL] ' + error.message);
  process.exitCode = 1;
} finally {
  try { ws?.close(); } catch { /* 已关 */ }
  chrome.kill('SIGKILL');
  preview?.kill('SIGKILL');
}
