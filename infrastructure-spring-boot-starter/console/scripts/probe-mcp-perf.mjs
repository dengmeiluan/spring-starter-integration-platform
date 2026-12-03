#!/usr/bin/env node
/**
 * MCP 面**感知速度**探针：首屏、切工作台、排序、过滤各要多久。
 *
 * <p>为什么要有它：所有布局/契约守卫都只管「对不对」，没人管「快不快」。§10.13 给另外三个
 * 中心留过首屏基线，MCP 面一直没有。数字会漂，所以这里固化的是**量法**——
 * 什么时候觉得慢了，跑一次就知道是不是退化了。
 *
 * <p>用法：
 * <pre>
 *   node scripts/probe-mcp-perf.mjs                    # 默认数据集
 *   FLAT_PREVIEW_CALLS=2000 node scripts/probe-mcp-perf.mjs   # 先用大数据集起预览站
 *   node scripts/probe-mcp-perf.mjs --fail-over 1000    # 超过阈值即非零退出（给 CI 用）
 *   node scripts/probe-mcp-perf.mjs --start-preview      # 自己起预览站再收拾（CI 用）
 * </pre>
 *
 * <p>判据（2026-11-19 一次实测后的判断，不是普适标准）：首屏 &lt; 1s、切页 &lt; 300ms、
 * 排序/过滤 &lt; 300ms 都算「感觉是即时的」。超过就先看是不是数据集变大了再去改代码。
 */
import { join } from 'node:path';
import { tmpdir } from 'node:os';
import { spawn } from 'node:child_process';
import { setTimeout as sleep } from 'node:timers/promises';
import { existsSync } from 'node:fs';

const CDP_PORT = Number(process.env.CDP_PORT || 9539);
import { previewPort } from './previewPort.mjs';

const PREVIEW_PORT = previewPort();
const args = process.argv.slice(2);
const argOf = (name, fallback) => {
  const index = args.indexOf('--' + name);
  if (index < 0) return fallback;
  const next = args[index + 1];
  return next === undefined || next.startsWith('--') ? fallback : Number(next);
};
const FAIL_OVER = argOf('fail-over', 0);
const START_PREVIEW = process.argv.includes('--start-preview');

const chromePath = [
  process.env.CHROME_PATH,
  'C:/Program Files/Google/Chrome/Application/chrome.exe',
  '/usr/bin/google-chrome',
  '/usr/bin/chromium',
].filter(Boolean).find((path) => existsSync(path));
if (!chromePath) {
  console.error('[FAIL] 找不到 Chrome（设置 CHROME_PATH）');
  process.exit(1);
}

const preview = START_PREVIEW
  ? spawn(process.execPath, ['scripts/flat-preview.mjs', String(PREVIEW_PORT)], { stdio: 'ignore' })
  : null;

const chrome = spawn(chromePath, [
  '--headless=new', `--remote-debugging-port=${CDP_PORT}`, '--no-first-run', '--no-sandbox',
  `--user-data-dir=${join(tmpdir(), 'dsh-mcp-perf-' + Date.now())}`,
], { stdio: 'ignore' });

let ws;
try {
  let target;
  for (let i = 0; i < 60 && !target; i += 1) {
    try {
      target = (await (await fetch(`http://127.0.0.1:${CDP_PORT}/json/list`)).json()).find((x) => x.type === 'page');
      // Chrome 158 headless 启动后可以**没有任何 page target**（/json/list = []），
      // 只等列表会一直空转；主动开一个关于空白的页。
      if (!target) {
        target = await (await fetch(`http://127.0.0.1:${CDP_PORT}/json/new?about:blank`, { method: 'PUT' })).json();
      }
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

  // 2026-11-19：**没有这道门会产出假数据**——预览站没起时，导航到空白页也能「成功」，
  // 于是首屏被测成 15 秒、切页 6 秒、审计 0 行，看着像「性能崩了」。
  // 事实是根本没有页面。先等就绪，再量。
  if (START_PREVIEW) {
    let up = false;
    for (let i = 0; i < 60; i += 1) {
      try {
        const response = await fetch(`http://127.0.0.1:${PREVIEW_PORT}/index.html`);
        if (response.ok) { up = true; break; }
      } catch { /* 还没起来 */ }
      await sleep(500);
    }
    if (!up) throw new Error(`预览站 ${PREVIEW_PORT} 没有就绪（--start-preview 起失败？）`);
  } else {
    let reachable = false;
    try {
      const response = await fetch(`http://127.0.0.1:${PREVIEW_PORT}/index.html`, { signal: AbortSignal.timeout(4000) });
      reachable = response.ok;
    } catch { reachable = false; }
    if (!reachable) {
      throw new Error(`${PREVIEW_PORT} 上打不开预览站——先 npm run preview，或加 --start-preview。`
        + '（没有页面时量出来的「慢」全是假的）');
    }
  }

  await send('Page.enable');
  await send('Page.addScriptToEvaluateOnNewDocument', {
    source: `localStorage.setItem('quote-hub-admin-auth', JSON.stringify({ state: { token: 'design-review' }, version: 0 }));`,
  });
  await send('Emulation.setDeviceMetricsOverride', { width: 1440, height: 900, deviceScaleFactor: 1, mobile: false });

  const results = [];
  const record = (label, ms) => {
    results.push({ label, ms });
    console.log(`  ${label.padEnd(22, ' ')} ${String(ms).padStart(5, ' ')} ms`);
  };

  // ① 首屏：导航 → 舞台出现
  const firstStart = Date.now();
  await send('Page.navigate', { url: `http://127.0.0.1:${PREVIEW_PORT}/index.html?t=${Date.now()}#/mcp` });
  for (let i = 0; i < 150; i += 1) {
    if (await evaluate(`Boolean(document.querySelector('.mcp-stage'))`)) break;
    await sleep(100);
  }
  record('首屏（→舞台出现）', Date.now() - firstStart);

  // ② 五个工作台切换
  for (let index = 0; index < 5; index += 1) {
    const started = Date.now();
    await evaluate(`document.querySelectorAll('.mcp-rail-item')[${index}]?.click()`);
    for (let i = 0; i < 100; i += 1) {
      const len = await evaluate(`(document.querySelector('.mcp-stage')?.innerText || '').length`);
      if (len > 200) break;
      await sleep(60);
    }
    record(`切到工作台 0${index + 1}`, Date.now() - started);
  }

  // ③ 05 上的两个高频交互
  await evaluate(`document.querySelectorAll('.mcp-rail-item')[4]?.click()`);
  for (let i = 0; i < 150; i += 1) {
    if ((await evaluate(`document.querySelectorAll('[data-console-table="mcp|audit"] .ant-table-row').length`)) > 0) break;
    await sleep(80);
  }
  const sortStart = Date.now();
  await evaluate(`(() => { const b = [...document.querySelectorAll('.mcp-sort-button')].find((el) => el.textContent.includes('时间')); b?.click(); })()`);
  for (let i = 0; i < 200; i += 1) {
    const sorted = await evaluate(`(() => { const h = [...document.querySelectorAll('[role=columnheader]')].find((el) => el.textContent.includes('时间')); return h?.getAttribute('aria-sort') === 'ascending'; })()`);
    if (sorted) break;
    await sleep(50);
  }
  record('05 排序一次', Date.now() - sortStart);

  const rowsBeforeFilter = await evaluate(`document.querySelectorAll('[data-console-table="mcp|audit"] .ant-table-row').length`);
  const nodesBeforeFilter = await evaluate(`document.querySelectorAll('*').length`);

  const filterStart = Date.now();
  const filtered = await evaluate(`(() => {
    const input = [...document.querySelectorAll('input')].find((el) => (el.placeholder || '').includes('requestId'));
    if (!input) return false;
    const setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set;
    setter.call(input, 'zzz-none');
    input.dispatchEvent(new Event('input', { bubbles: true }));
    return true;
  })()`);
  if (filtered) {
    for (let i = 0; i < 200; i += 1) {
      if (await evaluate(`document.querySelectorAll('[data-console-table="mcp|audit"] .ant-table-row').length === 0`)) break;
      await sleep(50);
    }
    record('05 过滤一次', Date.now() - filterStart);
  }

  // 报**过滤前**的规模：过滤后会变成 0 行，拿过滤后的数字会让人误以为数据集很小
  console.log(`\n数据集（过滤前）：审计行 ${rowsBeforeFilter} 条 · DOM 节点 ${nodesBeforeFilter} 个`
    + '（用 FLAT_PREVIEW_CALLS=2000 可放大）');

  if (FAIL_OVER > 0) {
    const slow = results.filter((item) => item.ms > FAIL_OVER);
    if (slow.length) {
      console.error(`\n[FAIL] 超过 ${FAIL_OVER}ms：` + slow.map((item) => `${item.label}=${item.ms}ms`).join(' / '));
      process.exitCode = 1;
    }
  }
} catch (error) {
  console.error('[FAIL] ' + error.message);
  process.exitCode = 1;
} finally {
  try { ws?.close(); } catch { /* 已关 */ }
  chrome.kill('SIGKILL');
  preview?.kill('SIGKILL');
}
