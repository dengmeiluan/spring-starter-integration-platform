#!/usr/bin/env node
/*
 * **页面请求可取消门禁**（2026-11-24）。
 *
 * <p>用户要求：页面上的长请求（内容全量扫描最长 60s）必须能由客户端掐断，而不是只能等。
 * 缺陷形态有两种，都要挡住：
 *   ① 没有出口——扫描中只有骨架，用户只能切走页面；
 *   ② 假取消——按钮把文案换成「已取消」，但连接还在，服务端照扫，客户端照等。
 *
 * <p>本门禁怎么证明「真断了」：预览站把 /config-center/search-content 延迟 5s，
 * 并在**连接关闭**时记一次 canceled（/__preview/probe 暴露）。流程：
 *   切「按内容」→ 输入关键词 → 等「取消检索」出现 → 点击 → 断言面板落到「已取消检索」、
 *   started≥1、canceled≥1、不误报失败、不上屏结果；再点「重新检索」断言第二次真的发起。
 *
 * 前置：npm run build；共享 CDP 9333（Chrome --remote-debugging-port=9333）。
 * 用法：node scripts/verify-cancel.mjs
 */
import { spawn } from 'node:child_process';
import { setTimeout as sleep } from 'node:timers/promises';

const CDP = Number(process.env.CDP_PORT || 9333);
const PORT = Number(process.env.PREVIEW_PORT || 8877);
const APP = `http://127.0.0.1:${PORT}`;
const SLOW_MS = 5000;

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
    FLAT_PREVIEW_SEARCH_SLOW_MS: String(SLOW_MS),
  },
});
await sleep(2500);

const probe = async () => {
  const body = await (await fetch(`${APP}/__preview/probe`)).json();
  return body?.data ?? {};
};

// 自建独立 target：共享 9333 上可能有并行会话在导航同一个页面，复用会被带走
const page = await (await fetch(`http://127.0.0.1:${CDP}/json/new?about:blank`, { method: 'PUT' })).json();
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
const poll = async (fn, timeoutMs = 8000, stepMs = 200) => {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    const value = await fn();
    if (value) return value;
    await sleep(stepMs);
  }
  return null;
};

try {
  await send('Page.navigate', { url: `${APP}/index.html#/config-center` });
  await sleep(1200);
  await evalJs(
    "localStorage.setItem('quote-hub-admin-auth', JSON.stringify({state:{token:'preview-token'},version:0}))",
  );
  await send('Page.navigate', { url: `${APP}/index.html?cancel=${Date.now()}#/config-center` });
  await sleep(3500);

  // 页面被别的会话导航走会让后面全部假红：先把「我们在自己的页面上」钉死
  const onPage = await evalJs('location.href.startsWith(' + JSON.stringify(APP) + ') && location.hash.includes("config-center")');
  if (!onPage) {
    console.error('GATE: SETUP — 页面不在本应用的配置中心（CDP target 被并行会话劫持？）');
    process.exitCode = 2;
    throw new Error('page hijacked');
  }

  // 切「按内容」模式（antd Select）：打开下拉再点选项，等同于用户操作
  const switched = await evalJs(`(async () => {
    const field = document.querySelector('[aria-label="主检索模式（按坐标或按内容）"]');
    const trigger = field?.closest('.ant-select') || field;
    if (!trigger) return 'no-select';
    trigger.dispatchEvent(new MouseEvent('mousedown', { bubbles: true }));
    trigger.click();
    await new Promise((r) => setTimeout(r, 350));
    const item = [...document.querySelectorAll('.ant-select-item-option')]
      .find((el) => (el.getAttribute('title') || el.textContent || '').trim() === '按内容');
    if (!item) return 'no-item:' + [...document.querySelectorAll('.ant-select-item-option')].length;
    item.dispatchEvent(new MouseEvent('mousedown', { bubbles: true }));
    item.click();
    await new Promise((r) => setTimeout(r, 300));
    return document.querySelector('[aria-label="按内容检索配置（当前命名空间，逐份扫描）"]') ? 'ok' : 'no-input';
  })()`);
  record('「按内容」模式可切换且检索框出现', switched === 'ok', String(switched));

  // 输入关键词（React 受控输入：原生 setter + input 事件；防抖 300ms 后发起）
  await evalJs(`(() => {
    const el = document.querySelector('[aria-label="按内容检索配置（当前命名空间，逐份扫描）"]');
    if (!el) return false;
    const setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set;
    setter.call(el, 'redis');
    el.dispatchEvent(new Event('input', { bubbles: true }));
    return true;
  })()`);

  const cancelBtn = await poll(() => evalJs(`(() => {
    const btn = [...document.querySelectorAll('button')]
      .find((b) => (b.textContent || '').trim() === '取消检索');
    return Boolean(btn);
  })()`), 6000);
  record('扫描中出现「取消检索」出口', Boolean(cancelBtn));

  const startedProbe = await probe();
  record('请求确已发出（started≥1）', Number(startedProbe.contentSearchStarted) >= 1,
    `started=${startedProbe.contentSearchStarted}`);

  // 真点击取消
  const clicked = await evalJs(`(() => {
    const btn = [...document.querySelectorAll('button')]
      .find((b) => (b.textContent || '').trim() === '取消检索');
    if (!btn) return false;
    btn.click();
    return true;
  })()`);
  record('取消按钮可点击', clicked === true);

  const cancelledShown = await poll(() => evalJs(
    "document.body.innerText.includes('已取消检索')",
  ), 4000);
  record('面板落到「已取消检索」（不是继续骨架也不是失败）', Boolean(cancelledShown));

  const afterProbe = await poll(async () => {
    const p = await probe();
    return Number(p.contentSearchCanceled) >= 1 ? p : null;
  }, 4000);
  record('服务端观测到连接已断开（canceled≥1，真取消而非换文案）', Boolean(afterProbe),
    `canceled=${afterProbe?.contentSearchCanceled}`);

  const noFailedNoResult = await evalJs(`(() => {
    const text = document.body.innerText || '';
    return {
      failed: text.includes('内容检索未完成'),
      hit: text.includes('命中 '),
    };
  })()`);
  record('取消不误报为失败、不上屏半截结果',
    noFailedNoResult?.failed === false && noFailedNoResult?.hit === false,
    `failed=${noFailedNoResult?.failed} hit=${noFailedNoResult?.hit}`);

  // 重新检索：必须真的再发一次（而不是点了没反应）
  await evalJs(`(() => {
    const btn = [...document.querySelectorAll('button')]
      .find((b) => (b.textContent || '').trim() === '重新检索');
    if (!btn) return false;
    btn.click();
    return true;
  })()`);
  const restarted = await poll(async () => {
    const p = await probe();
    return Number(p.contentSearchStarted) >= 2 ? p : null;
  }, 6000);
  record('「重新检索」会再次发起（started≥2）', Boolean(restarted),
    `started=${restarted?.contentSearchStarted}`);

  // 收尾：再取消一次，证明可重复掐断
  await poll(() => evalJs(`(() => {
    const btn = [...document.querySelectorAll('button')]
      .find((b) => (b.textContent || '').trim() === '取消检索');
    if (!btn) return false;
    btn.click();
    return true;
  })()`), 3000);
  const twice = await poll(async () => {
    const p = await probe();
    return Number(p.contentSearchCanceled) >= 2 ? p : null;
  }, 3000);
  record('第二次也能取消（canceled≥2，可重复）', Boolean(twice),
    `canceled=${twice?.contentSearchCanceled}`);

  const failed = results.filter((r) => !r.ok);
  console.log(`\n=== 汇总：${results.length - failed.length}/${results.length} 通过 ===`);
  if (failed.length) {
    failed.forEach((r) => console.log(`  - ${r.name}`));
    process.exitCode = 1;
  }
} finally {
  try { ws.close(); } catch { /* ignore */ }
  try { await fetch(`http://127.0.0.1:${CDP}/json/close/${page.id}`); } catch { /* ignore */ }
  preview.kill();
}
