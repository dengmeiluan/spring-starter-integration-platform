#!/usr/bin/env node
/**
 * 「同一个数在几处出现时是否一致」探针。
 *
 * <p>为什么单独做：MCP 面同一批数字至少出现在四个地方——rail 徽标、信号带的五个节点、
 * 各工作台的 KPI 行、以及页面里的清单标题。它们各自从不同状态算出来，一处改口径、
 * 别处忘改，页面就会**同时说两个数**，而每一处单看都对。
 *
 * <p>已被守住的只有「客户端家数三处同口径」这一条（契约里）。这个探针补的是其余几组。
 *
 * <p>用法：`node scripts/probe-mcp-consistency.mjs [--fail-on-mismatch] [--start-preview]`
 * 默认要求预览站已起（`npm run preview`）；`--start-preview` 让它自己起一个再收拾干净，
 * CI 里就只需要一条命令。
 */
import { join } from 'node:path';
import { tmpdir } from 'node:os';
import { spawn } from 'node:child_process';
import { setTimeout as sleep } from 'node:timers/promises';
import { existsSync } from 'node:fs';

const CDP_PORT = Number(process.env.CDP_PORT || 9541);
import { previewPort } from './previewPort.mjs';

const PREVIEW_PORT = previewPort();
const FAIL_ON_MISMATCH = process.argv.includes('--fail-on-mismatch');
const START_PREVIEW = process.argv.includes('--start-preview');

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

const preview = START_PREVIEW
  ? spawn(process.execPath, ['scripts/flat-preview.mjs', String(PREVIEW_PORT)], { stdio: 'ignore' })
  : null;

const chrome = spawn(chromePath, [
  '--headless=new', `--remote-debugging-port=${CDP_PORT}`, '--no-first-run', '--no-sandbox',
  `--user-data-dir=${join(tmpdir(), 'infra-mcp-consistency-' + Date.now())}`,
], { stdio: 'ignore' });

let ws;
try {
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

  if (START_PREVIEW) {
    // 轮询等预览站就绪：固定 sleep 在慢机器上会误判失败
    let up = false;
    for (let i = 0; i < 60; i += 1) {
      try {
        const response = await fetch(`http://127.0.0.1:${PREVIEW_PORT}/index.html`);
        if (response.ok) { up = true; break; }
      } catch { /* 还没起来 */ }
      await sleep(500);
    }
    if (!up) throw new Error(`预览站 ${PREVIEW_PORT} 没有就绪（--start-preview 起失败？）`);
  }

  await send('Page.enable');
  await send('Page.addScriptToEvaluateOnNewDocument', {
    source: `localStorage.setItem('infra-console-auth', JSON.stringify({ state: { token: 'design-review' }, version: 0 }));`,
  });
  await send('Emulation.setDeviceMetricsOverride', { width: 1440, height: 900, deviceScaleFactor: 1, mobile: false });
  await send('Page.navigate', { url: `http://127.0.0.1:${PREVIEW_PORT}/index.html#/mcp` });
  await sleep(5400);

  // 若信号链默认收起，先展开以便读取信号带读数
  await evaluate(`(() => {
    if (!document.querySelector('.mcp-signal')) {
      document.querySelector('.infra-chrome-toggle')?.click();
    }
  })()`);
  await sleep(400);

  const readings = await evaluate(`(() => {
    const tabText = (id) => (document.getElementById(id)?.innerText || '').replace(/\\s+/g, ' ').trim();
    const signals = [...document.querySelectorAll('.mcp-signal')].map((el) => el.innerText.replace(/\\s+/g, ' ').trim());
    const num = (text) => {
      const hit = text.match(/(\\d+)\\s*(家|把|组|条)/);
      return hit ? Number(hit[1]) : null;
    };
    return {
      rail: {
        clients: num(tabText('mcp-tab-clients')),
        keys: num(tabText('mcp-tab-keys')),
        tools: num(tabText('mcp-tab-tools')),
        calls: num(tabText('mcp-tab-audit')),
      },
      signal: {
        clients: num(signals.find((row) => row.includes('客户端')) || ''),
        keys: num(signals.find((row) => row.includes('身份')) || ''),
        calls: num(signals.find((row) => row.includes('留档')) || ''),
      },
    };
  })()`);

  // 各工作台自己的读数：ReadoutBand / KPI 行与清单标题。它们和 tab/信号带是同源但不同路径算出来的。
  const perTab = [];
  for (let index = 0; index < 5; index += 1) {
    await evaluate(`document.querySelectorAll('.mcp-workbench-tab')[${index}]?.click()`);
    await sleep(1600);
    perTab.push(await evaluate(`(() => {
      const stage = document.querySelector('.mcp-stage');
      if (!stage) return { tab: ${index} };
      const text = stage.innerText.replace(/\\s+/g, ' ');
      const kpi = [...stage.querySelectorAll('.mcp-kpi')].map((el) => el.innerText.replace(/\\s+/g, ' ').trim());
      // 清单标题：03 的「客户端矩阵 33/33」、02 的「工具清单（13 组 · 76 动作）」、04 的「共 N 把」
      const matrix = text.match(/客户端矩阵 (\\d+)\\/(\\d+)/);
      const list = text.match(/工具清单（(\\d+) 组/);
      const keyTotal = text.match(/共\\s*(\\d+)\\s*把/);
      return {
        tab: ${index},
        kpi,
        matrix: matrix ? Number(matrix[1]) : null,
        matrixTotal: matrix ? Number(matrix[2]) : null,
        toolGroups: list ? Number(list[1]) : null,
        keyTotal: keyTotal ? Number(keyTotal[1]) : null,
      };
    })()`));
  }

  const tabOf = (index) => perTab.find((row) => row.tab === index) ?? {};
  const tab4KeyCount = tabOf(3).keyTotal
    ?? (Number((tabOf(3).kpi ?? [])[0]?.match(/(\d+)/)?.[1] ?? NaN) || null);
  const checks = [
    ['客户端家数（rail vs 信号带）', readings.rail.clients, readings.signal.clients],
    ['密钥把数（rail vs 信号带）', readings.rail.keys, readings.signal.keys],
    ['留档条数（rail vs 信号带）', readings.rail.calls, readings.signal.calls],
    ['客户端家数（rail vs 03 矩阵）', readings.rail.clients, tabOf(2).matrix],
    ['工具组数（rail vs 02 清单标题）', readings.rail.tools, tabOf(1).toolGroups],
    ['密钥把数（rail vs 04 KPI）', readings.rail.keys, tab4KeyCount],
  ];

  let mismatches = 0;
  for (const [label, left, right] of checks) {
    const ok = left !== null && left === right;
    if (!ok) mismatches += 1;
    console.log(`  ${ok ? 'PASS' : 'FAIL'}  ${label}：rail=${left} · 对照=${right}`);
  }
  console.log(`\n读数：${JSON.stringify(readings)}`);

  if (mismatches && FAIL_ON_MISMATCH) {
    console.error(`[FAIL] ${mismatches} 处不一致`);
    process.exitCode = 1;
  }
} catch (error) {
  console.error('[FAIL] ' + error.message);
  process.exitCode = 1;
} finally {
  try { ws?.close(); } catch { /* 已关 */ }
  chrome.kill('SIGKILL');
  preview?.kill('SIGKILL');
}
