#!/usr/bin/env node
/**
 * MCP 页面「按钮逐个点」探针：列出每个工作台里的按钮，点一下，报告**发生了什么**。
 *
 * <p>为什么需要它：布局守卫看不见「按钮文案与行为不一致」这类缺陷——布局对、文案对、
 * 能点、不报错，唯一错的是「点了之后发生的事」不是按钮上写的那件。
 * 2026-11-19 就是靠手工点才发现「密钥卡片的『审计』其实留在 04、打开的是检查器的调用页签」。
 *
 * <p>用法：
 * <pre>
 *   node scripts/probe-mcp-buttons.mjs              # MCP 01 接入总览
 *   node scripts/probe-mcp-buttons.mjs 4            # MCP 第 5 个工作台
 *   node scripts/probe-mcp-buttons.mjs --route '#/connections'      # 别的页面也扫
 *   node scripts/probe-mcp-buttons.mjs --route '#/sources'
 * </pre>
 * 前置：预览站已起（`npm run preview`）。
 *
 * <p>注：文件名带 mcp，但 `--route` 让它能扫任何页面——最早只为 MCP 写，后来发现
 * 另外三页的按钮同样没人点过。
 *
 * <p>**它只负责「有没有反应」，不负责「内容对不对」**：判据是
 * ①是否切了工作台 ②是否开弹层/抽屉 ③是否有 toast ④正文长度是否明显变化。
 * 「内容变了但长度差不多」（例如换一个客户端芯片）它看不出来——那种要人读。
 * 所以它的定位是**筛掉死按钮**，不是替代人看。
 */
import { join } from 'node:path';
import { tmpdir } from 'node:os';
import { spawn } from 'node:child_process';
import { setTimeout as sleep } from 'node:timers/promises';
import { existsSync } from 'node:fs';

const CDP_PORT = Number(process.env.CDP_PORT || 9535);
import { previewPort } from './previewPort.mjs';

const PREVIEW_PORT = previewPort();
const argOf = (name, fallback) => {
  const index = process.argv.indexOf('--' + name);
  if (index < 0) return fallback;
  const next = process.argv[index + 1];
  return next === undefined || next.startsWith('--') ? fallback : next;
};
const ROUTE = argOf('route', '#/mcp');
const IS_MCP = ROUTE.startsWith('#/mcp');
// 位置参数只认「不以 -- 开头、且不是某个 --flag 的值」的那两个。
// 2026-11-19 踩过：写成 `--route '#/x'` 时 process.argv[3] 是 '#/x'，
// 被当成 ONLY → 每个按钮都 `continue`，输出只有表头、看起来像"探针不工作"。
const positionals = [];
for (let i = 2; i < process.argv.length; i += 1) {
  const current = process.argv[i];
  if (current.startsWith('--')) { i += 1; continue; }
  positionals.push(current);
}
const TAB_INDEX = Number(positionals[0] ?? 0);
const ONLY = positionals[1] ?? '';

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

const chrome = spawn(chromePath, [
  '--headless=new', `--remote-debugging-port=${CDP_PORT}`, '--no-first-run', '--no-sandbox',
  `--user-data-dir=${join(tmpdir(), 'dsh-mcp-buttons-' + Date.now())}`,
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

  await send('Page.enable');
  await send('Page.addScriptToEvaluateOnNewDocument', {
    source: `localStorage.setItem('quote-hub-admin-auth', JSON.stringify({ state: { token: 'design-review' }, version: 0 }));`,
  });
  await send('Emulation.setDeviceMetricsOverride', { width: 1440, height: 900, deviceScaleFactor: 1, mobile: false });

  /** 每次都从干净状态开始：整页导航 → 点 rail → 等渲染。 */
  const reset = async () => {
    await send('Page.navigate', { url: `http://127.0.0.1:${PREVIEW_PORT}/index.html?t=${Date.now()}${ROUTE}` });
    await sleep(3400);
    if (IS_MCP) {
      await evaluate(`document.querySelectorAll('.mcp-rail-item')[${TAB_INDEX}]?.click()`);
      await sleep(1500);
    }
  };
  const snapshot = () => evaluate(`(() => {
    const active = (document.querySelector('.mcp-rail-item.is-active')?.innerText || '').replace(/\\s+/g, ' ').split(' ')[0];
    const modal = document.querySelector('.ant-modal') ? 'modal' : (document.querySelector('.ant-drawer-open') ? 'drawer' : '-');
    const toast = document.querySelector('.ant-message')?.innerText.replace(/\\s+/g, ' ').slice(0, 46) ?? '';
    const stageLen = (document.querySelector('.mcp-stage')?.innerText || '').length;
    return { active, modal, toast, stageLen };
  })()`);

  const CONTAINER = IS_MCP ? '.mcp-stage' : '.infra-console-body';
  await reset();
  const labels = JSON.parse(await evaluate(`(() => {
    const stage = document.querySelector('${CONTAINER}');
    if (!stage) return '[]';
    const names = [...stage.querySelectorAll('button')]
      .filter((b) => b.offsetParent !== null)
      .map((b) => (b.textContent || '').trim().replace(/\\s+/g, ' '))
      .filter((t) => t && t.length <= 14);
    return JSON.stringify([...new Set(names)]);
  })()`));
  console.log(`${ROUTE} 的按钮（${labels.length}）：`, labels.join(' | '));

  for (const label of labels) {
    if (ONLY && label !== ONLY) continue;
    // 破坏性动作不在这里点：它们要单独验（确认框、默认焦点、失败后是否重新同步）
    if (/撤销|轮换|签发|创建 key/.test(label)) {
      console.log(`  跳过破坏性：${label}`);
      continue;
    }
    try {
      await reset();
      const before = await snapshot();
      const clicked = await evaluate(`(() => {
        const stage = document.querySelector('${CONTAINER}');
        if (!stage) return 'missing';
        const b = [...stage.querySelectorAll('button')].find((el) => (el.textContent || '').trim().replace(/\\s+/g, ' ') === ${JSON.stringify(label)});
        if (!b || b.offsetParent === null) return 'missing';
        // **禁用也是答案**：点了没反应时，先分清「禁用」还是「真没反应」。
        // 2026-11-19 在服务配置页误判过一次：'复制生效的 yml' 是
        // disabled={!selected.matchRuleYaml}，探针只说"没有可见变化"，看着像缺陷。
        if (b.disabled) return 'disabled';
        b.click();
        return 'clicked';
      })()`);
      await sleep(1500);
      const after = await snapshot();
      const delta = [];
      if (after.active !== before.active) delta.push(`跳到 ${after.active}`);
      if (after.modal !== '-') delta.push(after.modal);
      if (after.toast) delta.push(`toast「${after.toast}」`);
      if (Math.abs(after.stageLen - before.stageLen) > 40) delta.push(`内容 ${before.stageLen}→${after.stageLen}`);
      console.log(`  「${label}」${clicked === 'clicked' ? '' : `（${clicked === 'disabled' ? '已禁用' : '点不到'}）`} → ${delta.length ? delta.join(' / ') : '没有任何可见变化'}`);
    } catch (error) {
      // 单个按钮出错不该让整趟静默中断：把错误印在这一行上，继续下一个
      console.log(`  「${label}」→ 探针出错：${error.message.slice(0, 80)}`);
    }
  }
} catch (error) {
  console.error('[FAIL] ' + error.message);
  process.exitCode = 1;
} finally {
  try { ws?.close(); } catch { /* 已关 */ }
  chrome.kill('SIGKILL');
}
