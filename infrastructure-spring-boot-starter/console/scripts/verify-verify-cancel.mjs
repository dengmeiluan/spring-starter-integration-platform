#!/usr/bin/env node
/**
 * 资源校验（verify）可取消门禁（2026-11-25）。
 *
 * <h3>为什么需要</h3>
 * 用户要求「页面所有请求都能取消」。校验动作会对资源所在**每个授权位置**真实连一次，
 * ALL_LOCATIONS 下慢位置可达数十秒——此前只能干等（按钮一直转圈，没有出口）。
 * 本门禁证明三件事，缺一不算：
 *   ① 校验进行中，同一颗按钮切成「取消校验」（中间状态可见，而不是只转圈）；
 *   ② 点取消后，面板给「已取消」而不是任何失败文案；
 *   ③ 服务端侧连接**真的断了**（预览站计数 verifyCanceled>0，不是只换文案）。
 *
 * <h3>做法</h3>
 * 预览站以 FLAT_PREVIEW_VERIFY_SLOW_MS 让 /resource-locator/verify 延迟返回，
 * 并在连接关闭时计数。门禁开抽屉 → 点「验证全部位置」→ 等取消态 → 点取消 →
 * 读面板文案 + /__preview/probe 的 verifyStarted/verifyCanceled。
 *
 * 前置：npm run build；Chrome --remote-debugging-port=9333。
 * 用法：npm run verify:verify-cancel
 */
import process from 'node:process';
import { spawn } from 'node:child_process';
import { setTimeout as sleep } from 'node:timers/promises';

const CDP_HOST = process.env.CDP_HOST || '127.0.0.1';
const CDP_PORT = Number(process.env.CDP_PORT || 9333);
import { previewPort } from './previewPort.mjs';

const PREVIEW_PORT = previewPort(8889);
const APP = `http://${CDP_HOST}:${PREVIEW_PORT}/index.html`;
const SLOW_MS = 6000;

const page = await (await fetch(`http://${CDP_HOST}:${CDP_PORT}/json/new?about:blank`, { method: 'PUT' })).json();
if (!page) {
  console.error('GATE: SETUP — CDP 上没有可用页面（Chrome 需 --remote-debugging-port=9333）');
  process.exit(2);
}
const preview = spawn(process.execPath, ['scripts/flat-preview.mjs', String(PREVIEW_PORT)], {
  stdio: 'ignore',
  env: { ...process.env, FLAT_PREVIEW_VERIFY_SLOW_MS: String(SLOW_MS) },
});
await sleep(4500);

const ws = new WebSocket(page.webSocketDebuggerUrl);
await new Promise((resolve, reject) => {
  ws.addEventListener('open', resolve, { once: true });
  ws.addEventListener('error', reject, { once: true });
});
let seq = 0;
const pending = new Map();
ws.addEventListener('message', (event) => {
  const payload = JSON.parse(event.data);
  if (payload.id && pending.has(payload.id)) {
    pending.get(payload.id)(payload);
    pending.delete(payload.id);
  }
});
const send = (method, params = {}) => new Promise((resolve) => {
  const id = ++seq;
  pending.set(id, resolve);
  ws.send(JSON.stringify({ id, method, params }));
});
const evalJs = async (expression) => {
  const res = await send('Runtime.evaluate', { expression, returnByValue: true, awaitPromise: true });
  return res.result?.result?.value;
};

const results = [];
const record = (name, ok, detail = '') => {
  results.push({ name, ok });
  console.log(`  ${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` — ${detail}` : ''}`);
};
// 用真实鼠标事件点按钮中心（.click() 走不到 React 的部分合成事件路径，实测 did not fire）
const clickText = async (pattern) => {
  const rect = await evalJs(`(() => {
    const re = new RegExp(${JSON.stringify(pattern)});
    const nodes = [...document.querySelectorAll('button')]
      .filter((b) => b.getClientRects().length && re.test((b.innerText || '').trim()));
    if (!nodes.length) return null;
    const b = nodes[nodes.length - 1];
    b.scrollIntoView({ block: 'center' });
    const r = b.getBoundingClientRect();
    return { x: Math.round(r.x + r.width / 2), y: Math.round(r.y + r.height / 2) };
  })()`);
  if (!rect) return false;
  for (const type of ['mousePressed', 'mouseReleased']) {
    await send('Input.dispatchMouseEvent', { type, x: rect.x, y: rect.y, button: 'left', clickCount: 1 });
  }
  return true;
};
const probe = async () => {
  const res = await fetch(`http://${CDP_HOST}:${PREVIEW_PORT}/__preview/probe`);
  const json = await res.json();
  return json?.data ?? {};
};

await send('Runtime.enable');
await send('Page.enable');
await send('Emulation.setDeviceMetricsOverride', { width: 1440, height: 900, deviceScaleFactor: 1, mobile: false });
await send('Page.navigate', { url: `${APP}?vc=1#/resource-locator` });
await sleep(1200);
await evalJs(`localStorage.setItem('quote-hub-admin-auth', JSON.stringify({ state: { token: 'verify-cancel' }, version: 0 }))`);
// 连接视图偏好持久化（2026-11-25 实例聚合）：固定列表档，避免沿用上轮实例视图。
await evalJs(`localStorage.setItem('infra.connections.viewMode.v1','list')`);
await send('Page.navigate', { url: `${APP}?vc=2#/resource-locator` });

console.log('=== 资源校验可取消（verify） ===');

let rows = 0;
for (let i = 0; i < 40; i += 1) {
  await sleep(300);
  rows = Number(await evalJs(`document.querySelectorAll('tbody tr.ant-table-row').length`) || 0);
  if (rows > 0) break;
}
record('资源页在 1440 渲染出行', rows > 0, `rows=${rows}`);

// 打开详情抽屉（点最宽的可见单元格）
const cell = await evalJs(`(() => {
  const row = document.querySelector('tbody tr.ant-table-row');
  if (!row) return null;
  const rects = [...row.querySelectorAll('td')].map((td) => td.getBoundingClientRect()).filter((r) => r.width > 20);
  if (!rects.length) return null;
  const r = rects.reduce((a, b) => (b.width > a.width ? b : a));
  return { x: Math.round(r.x + Math.min(40, r.width / 2)), y: Math.round(r.y + r.height / 2) };
})()`);
if (cell) {
  for (const type of ['mousePressed', 'mouseReleased']) {
    await send('Input.dispatchMouseEvent', { type, x: cell.x, y: cell.y, button: 'left', clickCount: 1 });
  }
}
let drawer = false;
for (let i = 0; i < 30; i += 1) {
  await sleep(250);
  drawer = Boolean(await evalJs(`(() => { const el = document.querySelector('.ant-drawer-body'); return el && el.getBoundingClientRect().width > 50; })()`));
  if (drawer) break;
}
record('详情抽屉已打开', drawer);

// ALL_LOCATIONS 优先（多位置才有慢）；没有就点单资源校验
const multi = await evalJs(`[...document.querySelectorAll('button')].some((b) => /验证全部位置/.test(b.innerText || ''))`);
const started = multi
  ? await clickText('^验证全部位置')  // clickText 用 regex.test，前缀锚点即可匹配「验证全部位置（2）」
  : await clickText('^只读验证$');
record('发起校验（点击成功）', Boolean(started), multi ? 'ALL_LOCATIONS' : 'RESOURCE_ONLY');

// 中间状态：同一位置必须出现「取消校验」
let cancelVisible = false;
for (let i = 0; i < 20; i += 1) {
  await sleep(150);
  cancelVisible = Boolean(await evalJs(`[...document.querySelectorAll('button')]
    .some((b) => b.getClientRects().length && /^取消校验$/.test((b.innerText || '').trim()))`));
  if (cancelVisible) break;
}
record('校验中按钮切成「取消校验」（中间状态可见）', cancelVisible);

const probeDuring = await probe();
record('慢路径确实在被调用（verifyStarted≥1）', Number(probeDuring.verifyStarted || 0) >= 1,
  `started=${probeDuring.verifyStarted} canceled=${probeDuring.verifyCanceled}`);

// 点取消
const clicked = cancelVisible ? await clickText('^取消校验$') : false;
record('点击「取消校验」', Boolean(clicked));

// 文案：必须出现「已取消」，且不得出现失败类措辞
let noticeText = '';
for (let i = 0; i < 25; i += 1) {
  await sleep(200);
  // NoticeHost 用 role=status 的固定容器（不是 antd message），判据按它的真实 DOM 取
  noticeText = String(await evalJs(`(() => {
    const nodes = [...document.querySelectorAll('[role=status], [role=alert]')]
      .filter((n) => n.getClientRects().length);
    return nodes.map((n) => (n.innerText || '').trim()).join(' | ');
  })()`) || '');
  if (/已取消/.test(noticeText)) break;
}
record('取消后给「已取消」而不是失败', /已取消/.test(noticeText), noticeText.slice(0, 120));
record('未出现失败类措辞', !/失败|错误|超时|不可用/.test(noticeText), noticeText.slice(0, 120));

// 服务端连接真的断了
let probeAfter = {};
for (let i = 0; i < 25; i += 1) {
  await sleep(200);
  probeAfter = await probe();
  if (Number(probeAfter.verifyCanceled || 0) >= 1) break;
}
record('服务端连接真的被断开（verifyCanceled≥1）', Number(probeAfter.verifyCanceled || 0) >= 1,
  `started=${probeAfter.verifyStarted} canceled=${probeAfter.verifyCanceled}`);

// 取消后按钮回到「校验」原态（可再次发起）：判据看「取消校验」消失 + 原按钮重新可用，
// 不靠中文全角括号的正则（实测按文案匹配会假红）。
await sleep(400);
const restored = await evalJs(`(() => {
  const buttons = [...document.querySelectorAll('.ant-drawer-body button')].filter((b) => b.getClientRects().length);
  const cancelLeft = buttons.filter((b) => (b.innerText || '').includes('取消校验'));
  const verifyBtn = buttons.filter((b) => (b.innerText || '').includes('只读验证'));
  const allBtn = buttons.filter((b) => (b.innerText || '').includes('验证全部位置'));
  return {
    cancelGone: cancelLeft.length === 0,
    verifyEnabled: verifyBtn.length > 0 && !verifyBtn[0].disabled,
    allEnabled: allBtn.length > 0 && !allBtn[0].disabled,
  };
})()`);
record('取消后按钮恢复为可再次发起',
  Boolean(restored) && restored.cancelGone && restored.verifyEnabled && restored.allEnabled,
  JSON.stringify(restored));

const failed = results.filter((r) => !r.ok);
console.log(`\n=== 汇总：${results.length - failed.length}/${results.length} 通过 ===`);
preview.kill();
if (failed.length) {
  failed.forEach((r) => console.log(`  - ${r.name}`));
  process.exitCode = 1;
}
ws.close();