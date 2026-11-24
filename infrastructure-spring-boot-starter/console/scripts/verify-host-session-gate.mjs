#!/usr/bin/env node
/**
 * 宿主会话闸门的端到端校验：**故意用无效 token**，验证「错误路径是否诚实」。
 *
 * <p>为什么不用真账号：`quotehub/AGENTS.md` 明令不得复制真实账号与密码，
 * 本地仓也没有演示账号。所以这个脚本能证明的不是「功能正常」，而是三件更基础的事：
 * <ol>
 *   <li>宿主真的把 console 供出来了（不是 404、不是白屏）；</li>
 *   <li>console 真的在打**宿主的**接口（不是打去别处）；</li>
 *   <li>401 之后页面给出**说人话**的状态，并且按钮只承诺它能做到的事
 *       （会话过期 → 「重新检测」，不是「重新加载」——重载不会恢复过期会话）。</li>
 * </ol>
 *
 * <p>第 3 条来自 2026-11-19 的真机事故：提示说「请回门户重新进入」，按钮却写「重新加载」。
 * 这类缺陷只有跑在真实宿主上才看得见——预览站的失败模式只能触发「网络异常」那一支。
 *
 * <p>前置：宿主已启动（`quotehub/scripts/boot_local.mjs …`）。用法：
 * <pre>
 *   node scripts/verify-host-session-gate.mjs --base http://127.0.0.1:7788/quotehub
 * </pre>
 * 退出码：0 = 闸门表现符合预期；1 = 不符合或页面没起来。
 */
import { existsSync } from 'node:fs';
import { spawn } from 'node:child_process';
import { join } from 'node:path';
import { tmpdir } from 'node:os';
import { setTimeout as sleep } from 'node:timers/promises';

const args = process.argv.slice(2);
const argOf = (name, fallback) => {
  const index = args.indexOf('--' + name);
  if (index < 0) return fallback;
  const next = args[index + 1];
  return next === undefined || next.startsWith('--') ? '' : next;
};

const BASE = argOf('base', 'http://127.0.0.1:7788/quotehub').replace(/\/$/, '');
const CDP_PORT = Number(argOf('cdp-port', 9470));
const CANDIDATES = [
  process.env.CHROME_PATH,
  'C:/Program Files/Google/Chrome/Application/chrome.exe',
  '/usr/bin/google-chrome',
  '/usr/bin/chromium',
  '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome',
].filter(Boolean);
const chromePath = CANDIDATES.find((path) => existsSync(path));

if (!chromePath) {
  console.error('[FAIL] 找不到 Chrome（设置 CHROME_PATH）');
  process.exit(1);
}

const chrome = spawn(chromePath, [
  '--headless=new',
  `--remote-debugging-port=${CDP_PORT}`,
  '--no-first-run',
  '--no-sandbox',
  `--user-data-dir=${join(tmpdir(), 'dsh-session-gate-' + Date.now())}`,
], { stdio: 'ignore' });

const failures = [];
let ws;
const close = () => {
  try { ws?.close(); } catch {}
  chrome.kill('SIGKILL');
};

try {
  // 自建独立 target：共享页面可能被并行会话占用/导航，Network 事件会挂到别的页面上
  let target;
  for (let i = 0; i < 60 && !target; i += 1) {
    try {
      target = await (await fetch(`http://127.0.0.1:${CDP_PORT}/json/new?about:blank`, { method: 'PUT' })).json();
    } catch {}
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
  const apiResponses = [];
  const apiRequests = [];
  ws.addEventListener('message', (event) => {
    const message = JSON.parse(event.data);
    if (message.method === 'Network.requestWillBeSent'
      && String(message.params?.request?.url).includes('/api/infrastructure/')) {
      apiRequests.push(message.params.request.url);
    }
    if (message.method === 'Network.responseReceived'
      && message.params.response.url.includes('/api/infrastructure/')) {
      apiResponses.push(message.params.response.status);
    }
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
  await send('Network.enable');
  await send('Page.addScriptToEvaluateOnNewDocument', {
    // 故意无效的 token：这不是登录，是「让宿主拒掉」。
    source: `localStorage.setItem('quote-hub-admin-auth', JSON.stringify({ state: { token: 'probe-invalid-token' }, version: 0 }));`,
  });
  await send('Emulation.setDeviceMetricsOverride', { width: 1440, height: 900, deviceScaleFactor: 1, mobile: false });
  await send('Page.navigate', { url: `${BASE}/infrastructure-console/index.html#/mcp` });
  await sleep(6500);

  const title = await evaluate('document.title');
  const gateTitle = await evaluate(`document.querySelector('.ant-result-title')?.textContent ?? ''`);
  const buttonText = (await evaluate(`document.querySelector('.ant-result-extra button')?.textContent ?? ''`)).trim();
  const buttonTitle = await evaluate(`document.querySelector('.ant-result-extra button')?.getAttribute('title') ?? ''`);

  if (title !== '基础设施控制台') failures.push(`页面标题异常：${title}（宿主没供出 console？）`);
  if (!gateTitle.includes('会话或权限状态不可用')) failures.push(`闸门标题不符合预期：「${gateTitle}」`);
  if (buttonText !== '重新检测') {
    failures.push(`会话过期时按钮应为「重新检测」，实际「${buttonText}」——重载不会恢复过期会话`);
  }
  if (!buttonTitle.includes('不会恢复过期会话')) failures.push('按钮没有如实说明「重新检测」不会恢复会话');
  // 判据拆两层：请求确实发出（requestWillBeSent）+ 响应 401/403。之前只认 response，
  // 一旦页面在响应前中止/事件漏收就误报「没在打宿主接口」。
  if (!apiRequests.length) failures.push('没有观察到任何 /api/infrastructure/ 请求——console 可能没在打宿主接口');
  if (apiResponses.length && !apiResponses.every((status) => status === 401 || status === 403)) {
    failures.push(`无效 token 下接口状态异常：${apiResponses.join(',')}（应为 401/403）`);
  }

  console.log(`页面标题：${title}`);
  console.log(`闸门标题：${gateTitle}`);
  console.log(`按钮：${buttonText}（title: ${buttonTitle}）`);
  console.log(`接口状态：${apiResponses.join(',') || '无'}`);
} catch (error) {
  failures.push(error.message);
} finally {
  close();
}

if (failures.length) {
  console.error('\n=== FAIL ===');
  for (const failure of failures) console.error('  - ' + failure);
  process.exit(1);
}
console.log('\n=== PASS：会话闸门在真实宿主上表现符合预期 ===');
