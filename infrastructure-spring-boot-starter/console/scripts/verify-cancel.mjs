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
import { createServer, request as httpRequest } from 'node:http';
import { setTimeout as sleep } from 'node:timers/promises';

const CDP = Number(process.env.CDP_PORT || 9333);
import { previewPort } from './previewPort.mjs';

const PORT = previewPort();
const UPSTREAM = PORT + 10;
const APP = `http://127.0.0.1:${PORT}`;
const SLOW_MS = 5000;
/** DBX 导出慢读时长：够「发出 → 换页」这段操作，又不拖长门禁。 */
const DBX_SLOW_MS = 5000;

const results = [];
const record = (name, ok, detail = '') => {
  results.push({ name, ok });
  console.log(`${ok ? '  PASS' : '  FAIL'}  ${name}${detail ? ` — ${detail}` : ''}`);
};

const preview = spawn(process.execPath, ['scripts/flat-preview.mjs', String(UPSTREAM)], {
  stdio: 'ignore',
  env: {
    ...process.env,
    FLAT_PREVIEW_PORT: String(UPSTREAM),
    FLAT_PREVIEW_SEARCH_SLOW_MS: String(SLOW_MS),
  },
});

/*
 * 门禁内代理（不改进预览站：它可能正被并行会话编辑）：只把 GET /connections/dbx-config
 * 延迟 5s，并统计「发出 / 客户端断连」。用来证明「换页即中断在飞读请求」是真的
 * 断开连接，而不是只把 loading 收起来。
 */
let dbxStarted = 0;
let dbxCanceled = 0;
const forward = (req, res) => {
  const upstreamReq = httpRequest({
    host: '127.0.0.1', port: UPSTREAM, path: req.url, method: req.method, headers: req.headers,
  }, (upstreamRes) => {
    res.writeHead(upstreamRes.statusCode ?? 502, upstreamRes.headers);
    upstreamRes.pipe(res);
  });
  upstreamReq.on('error', () => {
    try { res.writeHead(502); res.end(); } catch { /* 客户端已断 */ }
  });
  // 客户端断连必须传回上游，否则上游永远等不到 close（取消观测全成假阴性）
  res.on('close', () => {
    if (!res.writableEnded) {
      upstreamReq.destroy();
    }
  });
  req.pipe(upstreamReq);
};
const proxy = createServer((req, res) => {
  if (req.url?.startsWith('/__proxy/probe')) {
    res.writeHead(200, { 'content-type': 'application/json; charset=utf-8' });
    res.end(JSON.stringify({ dbxStarted, dbxCanceled }));
    return;
  }
  const pathname = new URL(req.url, 'http://x').pathname;
  if (req.method === 'GET' && pathname.endsWith('/connections/dbx-config')) {
    dbxStarted += 1;
    let aborted = false;
    const markAborted = () => {
      if (!aborted) {
        aborted = true;
        dbxCanceled += 1;
      }
    };
    res.on('close', () => {
      if (!res.writableEnded) markAborted();
    });
    req.on('aborted', markAborted);
    setTimeout(() => { if (!aborted) forward(req, res); }, DBX_SLOW_MS);
    return;
  }
  forward(req, res);
});
await new Promise((resolve) => proxy.listen(PORT, '127.0.0.1', resolve));
await sleep(2500);

const probe = async () => {
  const body = await (await fetch(`${APP}/__preview/probe`)).json();
  return body?.data ?? {};
};
const proxyProbe = async () => (await (await fetch(`${APP}/__proxy/probe`)).json());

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
  // 连接视图偏好持久化（2026-11-25 实例聚合）：本门禁以「连接表格行」为起点，
  // 固定从列表档开跑，避免沿用上一轮的实例视图。
  await evalJs("localStorage.setItem('infra.connections.viewMode.v1','list')");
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

  /*
   * 换页中断（全局导航 AbortController，2026-11-24）：内容检索 effect 自己也会 abort，
   * 证明不了全局机制——这里用**没有调用方 controller** 的 DBX 导出（慢读 5s）：
   * 发出后切到资源页，服务端代理必须观测到连接关闭，且不得弹「操作未能完成」。
   */
  await evalJs("location.hash = '#/connections'");
  const rowsReady = await poll(() => evalJs(
    "document.querySelectorAll('.connection-table-region tbody tr.ant-table-row').length > 0",
  ), 8000);
  // 诊断两环：换页事件有没有到页面；axios 有没有真的 abort XHR
  await evalJs(`(() => {
    window.__cancelProbe = { hashChanges: 0, xhrAborts: 0, controllerAborts: 0 };
    window.addEventListener('hashchange', () => { window.__cancelProbe.hashChanges += 1; });
    const originalXhrAbort = XMLHttpRequest.prototype.abort;
    XMLHttpRequest.prototype.abort = function patchedAbort(...args) {
      window.__cancelProbe.xhrAborts += 1;
      return originalXhrAbort.apply(this, args);
    };
    const originalControllerAbort = AbortController.prototype.abort;
    AbortController.prototype.abort = function patchedControllerAbort(...args) {
      window.__cancelProbe.controllerAborts += 1;
      return originalControllerAbort.apply(this, args);
    };
    return true;
  })()`);
  const menu = await evalJs(`(async () => {
    const btn = document.querySelector('button[aria-label="导出表格"]');
    if (!btn) return 'no-btn';
    btn.click();
    await new Promise((r) => setTimeout(r, 400));
    const pops = [...document.querySelectorAll('.ant-dropdown:not(.ant-dropdown-hidden)')];
    const pop = pops[pops.length - 1];
    const item = pop && [...pop.querySelectorAll('.ant-dropdown-menu-item')]
      .find((el) => /DBX 连接配置/.test(el.innerText || ''));
    if (!item) return 'no-item';
    item.click();
    return 'ok';
  })()`);
  record('连接页可发起 DBX 导出（慢读）', Boolean(rowsReady) && menu === 'ok',
    `rows=${Boolean(rowsReady)} menu=${menu}`);

  const dbxBegan = await poll(async () => {
    const p = await proxyProbe();
    return Number(p.dbxStarted) >= 1 ? p : null;
  }, 6000);
  record('导出请求确已发出（dbxStarted≥1）', Boolean(dbxBegan), `dbxStarted=${dbxBegan?.dbxStarted}`);

  await evalJs("location.hash = '#/resource-locator'");
  await sleep(600);
  const cancelProbe = await evalJs('window.__cancelProbe');
  record('换页事件到达页面且 XHR 真的被 abort', cancelProbe?.hashChanges >= 1 && cancelProbe?.xhrAborts >= 1,
    `hashChanges=${cancelProbe?.hashChanges} xhrAborts=${cancelProbe?.xhrAborts} controllerAborts=${cancelProbe?.controllerAborts}`);
  const dbxAborted = await poll(async () => {
    const p = await proxyProbe();
    return Number(p.dbxCanceled) >= 1 ? p : null;
  }, 5000);
  record('换页即中断在飞读请求（dbxCanceled≥1，非手动取消）', Boolean(dbxAborted),
    `dbxCanceled=${dbxAborted?.dbxCanceled}`);
  const noFailToast = await evalJs(
    "!((document.body.innerText || '').includes('操作未能完成'))",
  );
  record('换页中断不误报失败提示', noFailToast === true);

  const failed = results.filter((r) => !r.ok);
  console.log(`\n=== 汇总：${results.length - failed.length}/${results.length} 通过 ===`);
  if (failed.length) {
    failed.forEach((r) => console.log(`  - ${r.name}`));
    process.exitCode = 1;
  }
} finally {
  try { ws.close(); } catch { /* ignore */ }
  try { await fetch(`http://127.0.0.1:${CDP}/json/close/${page.id}`); } catch { /* ignore */ }
  proxy.close();
  preview.kill();
}
