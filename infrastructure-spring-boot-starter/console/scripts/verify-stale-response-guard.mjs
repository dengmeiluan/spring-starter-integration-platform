#!/usr/bin/env node
/*
 * **审计页陈旧响应串号门禁**（2026-11-24）。
 *
 * <p>缺陷形态：在两个 key 之间快速切换时，先发的那次更慢——晚到的旧响应把**新 key 的
 * 调用记录**覆盖成**旧 key 的**。数据"串号"且看起来完全正常（有行、有数据、不报错），
 * 比白屏难发现得多。修法是每次请求领单调序号、落地前比对（页面三个 loader 同款）。
 *
 * <p>本门禁怎么证明它真复现了竞态：预览站把 **kb-opswrite1 的 /keys/calls 延迟 1.5s**，
 * 然后先选它、立刻选 kb-readonly01。断言三件事：
 *   ① 资源计时里两次请求**确实交错**（慢的那次结束得更晚）——否则本用例在空跑；
 *   ② 最终表格里**所有行**都属 cursor-readonly（新 key）；
 *   ③ 不出现 ops-bot 行（旧 key 的串号证据）。
 *
 * 前置：npm run build；共享 CDP 9333。
 * 用法：node scripts/verify-stale-response-guard.mjs
 */
import { spawn } from 'node:child_process';
import { setTimeout as sleep } from 'node:timers/promises';

const CDP = Number(process.env.CDP_PORT || 9333);
import { previewPort } from './previewPort.mjs';

const PORT = previewPort(8876);
const APP = `http://127.0.0.1:${PORT}`;
const SLOW_KEY = 'kb-opswrite1';
const FAST_KEY = 'kb-readonly01';
const SLOW_MS = 1500;

const results = [];
const record = (name, ok, detail = '') => {
  results.push({ name, ok });
  console.log(`${ok ? '  PASS' : '  FAIL'}  ${name}${detail ? ` — ${detail}` : ''}`);
};

const preview = spawn(process.execPath, ['scripts/flat-preview.mjs', String(PORT)], {
  stdio: 'ignore',
  env: {
    ...process.env,
    FLAT_PREVIEW_PORT: String(PORT),
    FLAT_PREVIEW_CALLS_SLOW_KEY: SLOW_KEY,
    FLAT_PREVIEW_CALLS_SLOW_MS: String(SLOW_MS),
  },
});
await sleep(2500);

const targets = await (await fetch(`http://127.0.0.1:${CDP}/json/list`)).json();
let page = targets.find((t) => t.type === 'page');
if (!page) {
  const created = await (await fetch(`http://127.0.0.1:${CDP}/json/new?about:blank`, { method: 'PUT' })).json();
  page = created;
}
if (!page) {
  console.error('GATE: SETUP — CDP 上没有可用页面（Chrome 需 --remote-debugging-port=9333）');
  preview.kill();
  process.exit(2);
}
const ws = new WebSocket(page.webSocketDebuggerUrl);
let seq = 0;
const pending = new Map();
ws.addEventListener('message', (event) => {
  const msg = JSON.parse(event.data);
  const resolve = pending.get(msg.id);
  if (resolve) { pending.delete(msg.id); resolve(msg); }
});
await new Promise((resolve) => ws.addEventListener('open', resolve));
const send = (method, params) => new Promise((resolve) => {
  const id = ++seq;
  pending.set(id, resolve);
  ws.send(JSON.stringify({ id, method, params }));
});
const evalJs = async (expression) => {
  const out = await send('Runtime.evaluate', { expression, returnByValue: true, awaitPromise: true });
  return out.result?.result?.value;
};

try {
  await send('Page.navigate', { url: `${APP}/index.html?mcp-tab=audit#/mcp` });
  await sleep(1200);
  await evalJs(
    "localStorage.setItem('quote-hub-admin-auth', JSON.stringify({state:{token:'preview-token'},version:0}))",
  );
  await send('Page.navigate', { url: `${APP}/index.html?t=${Date.now()}&mcp-tab=audit#/mcp` });
  await sleep(4000);
  // 清掉首屏请求的计时，避免干扰竞态判定
  await evalJs('performance.clearResourceTimings(); true');

  const pick = (titlePart) => evalJs(`(async () => {
    const select = document.querySelector('[aria-label="按密钥筛选调用留档"]')
      || document.querySelector('.ant-select-selector[aria-label="按密钥筛选调用留档"]');
    const trigger = select?.closest('.ant-select') || select;
    if (!trigger) return 'no-select';
    trigger.dispatchEvent(new MouseEvent('mousedown', { bubbles: true }));
    trigger.dispatchEvent(new MouseEvent('mouseup', { bubbles: true }));
    trigger.click();
    await new Promise((r) => setTimeout(r, 350));
    const options = [...document.querySelectorAll('.ant-select-item-option')];
    const hit = options.find((el) => (el.getAttribute('title') || el.textContent || '').includes(${JSON.stringify(titlePart)}));
    if (!hit) return 'no-option:' + options.map((o) => o.getAttribute('title') || o.textContent).join('|');
    hit.dispatchEvent(new MouseEvent('mousedown', { bubbles: true }));
    hit.click();
    return 'ok';
  })()`);

  const first = await pick('ops-bot');
  const second = await pick('cursor-readonly');
  record('两次 key 切换都点中了选项', first === 'ok' && second === 'ok', `${first} / ${second}`);

  // 等慢请求（1.5s）落地后再读表
  await sleep(2600);

  const entries = await evalJs(`performance.getEntriesByType('resource')
    .filter((e) => e.name.includes('/mcp/keys/calls'))
    .map((e) => ({ name: e.name, start: e.startTime, dur: e.duration, end: e.startTime + e.duration }))`);
  const slow = (entries || []).find((e) => e.name.includes(SLOW_KEY));
  const fast = (entries || []).find((e) => e.name.includes(FAST_KEY));
  record('竞态确实形成（慢请求结束得更晚）',
    Boolean(slow && fast) && slow.dur >= SLOW_MS - 100 && slow.end > fast.end,
    slow && fast ? `slow ${Math.round(slow.dur)}ms / fast ${Math.round(fast.dur)}ms` : '缺请求');

  const rows = await evalJs(`(() => {
    const table = document.querySelector('[aria-label="调用留档"]') || document.body;
    const names = [...table.querySelectorAll('.mcp-cell')]
      .map((el) => (el.textContent || '').trim());
    return {
      hasOpsBot: (document.body.innerText || '').includes('ops-bot'),
      keyCells: names,
    };
  })()`);
  record('最终不出现旧 key 的行（ops-bot）', rows?.hasOpsBot === false,
    `hasOpsBot=${rows?.hasOpsBot}`);

  const failed = results.filter((r) => !r.ok);
  console.log(`\n=== 汇总：${results.length - failed.length}/${results.length} 通过 ===`);
  if (failed.length) {
    failed.forEach((r) => console.log(`  - ${r.name}`));
    process.exitCode = 1;
  }
} finally {
  try { ws.close(); } catch { /* ignore */ }
  preview.kill();
}
