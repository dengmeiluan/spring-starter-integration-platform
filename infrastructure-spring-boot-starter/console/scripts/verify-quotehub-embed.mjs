#!/usr/bin/env node
/**
 * quotehub 嵌入体验验收（2026-11-23 v3.2）。
 *
 * <p>为什么要单独一条：控制台主要以 iframe 嵌在 quotehub（AdminLayout 上下留 136px，
 * 真实内高约 606px）。常规 1440×900 截图证明不了「606px 内首屏有没有列表、抽屉
 * 打开会不会把页面顶出滚动、宿主改高时会不会跳」。本脚本在**同源 iframe** 里加载
 * 真实构建产物，按 quotehub 的真实内高跑三条：
 *
 * <ol>
 *   <li>壳内不出现页面级滚动（scrollHeight ≤ clientHeight + 1，scrollY 恒 0）；</li>
 *   <li>表格首行在 606px 内可见，点击行 → 抽屉内容就绪 ≤2s，且栅格几何不位移；</li>
 *   <li>宿主高度 606→720→606 往返，表格起点与滚动状态稳定（抖动/闪回）。</li>
 * </ol>
 *
 * 用法：npm run build && npm run preview（8899）&& Chrome --remote-debugging-port=9333
 *      node scripts/verify-quotehub-embed.mjs
 * 环境变量：CDP_PORT（默认 9333）、APP_URL（默认 http://127.0.0.1:8899）
 */
import { mkdirSync, writeFileSync, rmSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { setTimeout as sleep } from 'node:timers/promises';

const CDP_PORT = Number(process.env.CDP_PORT || 9333);
const APP_URL = process.env.APP_URL || 'http://127.0.0.1:8899';
const HARNESS_PATH = fileURLToPath(new URL('../../src/main/resources/static/infrastructure-console/embed-harness.html', import.meta.url));
const HARNESS_URL = `${APP_URL}/embed-harness.html`;
const BUDGET_MS = 2000;
const HOST_W = 1440;
const HOST_H = 606;

const harness = `<!doctype html><html lang="zh-CN"><head><meta charset="utf-8"><title>quotehub embed harness</title>
<style>html,body{margin:0;padding:0;background:#e9e9e9;overflow:hidden}#host{width:${HOST_W}px;height:${HOST_H}px;overflow:hidden;background:#fff}#frame{width:100%;height:100%;border:0;display:block}</style></head>
<body><div id="host"><iframe id="frame" title="infra console"></iframe></div>
<script>
localStorage.setItem('quote-hub-admin-auth', JSON.stringify({ state: { token: 'quotehub-embed' }, version: 0 }));
localStorage.setItem('infra-console-theme', 'light');
document.getElementById('frame').src = '/index.html#/connections';
</script></body></html>`;

writeFileSync(HARNESS_PATH, harness, 'utf8');

const list = await (await fetch(`http://127.0.0.1:${CDP_PORT}/json/list`)).json();
const page = list.find((t) => t.type === 'page');
if (!page) throw new Error('CDP 上没有可用页面：请带 --remote-debugging-port 启动 Chrome');
const ws = new WebSocket(page.webSocketDebuggerUrl);
await new Promise((resolve, reject) => {
  ws.addEventListener('open', resolve, { once: true });
  ws.addEventListener('error', reject, { once: true });
});
let seq = 0;
const pending = new Map();
ws.addEventListener('message', (event) => {
  const m = JSON.parse(event.data);
  if (m.id && pending.has(m.id)) { pending.get(m.id)(m); pending.delete(m.id); }
});
const send = (method, params = {}) => new Promise((resolve) => {
  const id = ++seq; pending.set(id, resolve); ws.send(JSON.stringify({ id, method, params }));
});
const evalJs = async (expression) => {
  const r = await send('Runtime.evaluate', { expression, returnByValue: true, awaitPromise: true });
  if (r.result?.exceptionDetails) return { __err: r.result.exceptionDetails.text };
  return r.result?.result?.value;
};
const waitFor = async (expression, timeout = BUDGET_MS + 1500) => {
  const started = Date.now();
  while (Date.now() - started < timeout) {
    if (await evalJs(expression)) return Date.now() - started;
    await sleep(60);
  }
  return null;
};

await send('Network.enable');
await send('Network.setCacheDisabled', { cacheDisabled: true });
await send('Runtime.enable');
await send('Page.enable');
// 视口也钉 1440×606：宿主的 div 是 1440 宽，如果浏览器窗口只有 764，iframe 内部
// 仍是 1440 布局但截图/外部可见区被裁——量的是内高，取证要看得见整宽。
await send('Emulation.setDeviceMetricsOverride', {
  width: HOST_W, height: HOST_H, deviceScaleFactor: 1, mobile: false,
});
await send('Page.navigate', { url: HARNESS_URL });
const frameReady = await waitFor(`(() => {
  const f = document.getElementById('frame');
  try { return !!(f && f.contentDocument && f.contentDocument.querySelector('.page-panel')); } catch (e) { return false; }
})()`, 12000);
if (!frameReady) {
  console.log('FAIL  iframe 未就绪（同源加载失败或控制台白屏）');
  process.exit(1);
}

const geometry = `(() => {
  const f = document.getElementById('frame');
  const w = f.contentWindow;
  const d = f.contentDocument;
  const panel = d.querySelector('.page-panel');
  const table = d.querySelector('.connection-table-region');
  const firstRow = d.querySelector('.connection-table-region tbody tr.ant-table-row');
  const body = d.querySelector('.infra-console-body');
  return JSON.stringify({
    inner: { w: w.innerWidth, h: w.innerHeight },
    scrollY: w.scrollY,
    doc: { sh: d.documentElement.scrollHeight, ch: d.documentElement.clientHeight },
    body: body ? { sh: body.scrollHeight, ch: body.clientHeight, overflowY: getComputedStyle(body).overflowY } : null,
    panelTop: panel ? Math.round(panel.getBoundingClientRect().top) : null,
    tableTop: table ? Math.round(table.getBoundingClientRect().top) : null,
    rowTop: firstRow ? Math.round(firstRow.getBoundingClientRect().top) : null,
    rowCount: d.querySelectorAll('.connection-table-region tbody tr.ant-table-row').length,
  });
})()`;

const results = [];
const record = (name, ok, detail = '') => {
  results.push({ name, ok });
  console.log(`  ${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` — ${detail}` : ''}`);
};

const initial = JSON.parse(await evalJs(geometry));
// 视觉取证（.design-review 已被 .gitignore 忽略）：真实 1440×606 宿主内首屏。
mkdirSync('.design-review', { recursive: true });
const shot = await send('Page.captureScreenshot', { format: 'png' });
if (shot.result?.data) {
  writeFileSync('.design-review/quotehub-1440x606.png', Buffer.from(shot.result.data, 'base64'));
}
record('iframe 内宽高 = quotehub 真实 1440×606', initial.inner.w === HOST_W && initial.inner.h === HOST_H, JSON.stringify(initial.inner));
record('壳内无页面级滚动', initial.scrollY === 0 && initial.doc.sh <= initial.doc.ch + 1, `scrollY=${initial.scrollY} sh=${initial.doc.sh} ch=${initial.doc.ch}`);
record('首屏表格首行在 606px 内可见', initial.rowTop !== null && initial.rowTop < HOST_H - 40, `tableTop=${initial.tableTop} rowTop=${initial.rowTop} rows=${initial.rowCount}`);

// 行 → 详情抽屉：2s 预算 + 几何不位移
const beforeTop = initial.tableTop;
const clicked = await evalJs(`(() => {
  const d = document.getElementById('frame').contentDocument;
  const cell = d.querySelector('.connection-table-region tbody tr.ant-table-row td[data-label="连接名"]');
  if (!cell) return false;
  cell.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true, view: document.getElementById('frame').contentWindow }));
  return true;
})()`);
const drawerElapsed = clicked ? await waitFor(`(() => {
  const d = document.getElementById('frame').contentDocument;
  const drawer = d.querySelector('.ant-drawer-open');
  return !!drawer && (drawer.innerText || '').trim().length > 80 && !drawer.querySelector('.ant-spin-spinning');
})()`) : null;
record('连接行 → 详情抽屉（≤2s）', drawerElapsed !== null && drawerElapsed <= BUDGET_MS, drawerElapsed === null ? '未就绪' : `${drawerElapsed}ms`);

// antd Drawer 的内容先就绪、滑入动画后结束（2026-11-23 实测：内容 21ms 就绪，
// 立刻量到 wrapper 在 right 外 1080px——那不是溢出，是动画第 0 帧。等动画稳定再量，
// 与 evidence 纪律「模态稳定后再判几何」一致）。
await sleep(450);
const drawerGeom = await evalJs(`(() => {
  const f = document.getElementById('frame'); const d = f.contentDocument;
  const drawer = d.querySelector('.ant-drawer-open .ant-drawer-content-wrapper')
    || d.querySelector('.ant-drawer-open .ant-drawer-section')
    || d.querySelector('.ant-drawer-open');
  const r = drawer ? drawer.getBoundingClientRect() : null;
  return JSON.stringify({ left: r ? Math.round(r.left) : null, right: r ? Math.round(r.right) : null, w: f.contentWindow.innerWidth });
})()`);
const dg = JSON.parse(drawerGeom);
record('抽屉在 606 宿主内完整可见（非全屏根节点）', dg.left !== null
  && dg.left >= 0 && dg.right <= dg.w + 1 && (dg.right - dg.left) < dg.w, drawerGeom);
await evalJs(`document.getElementById('frame').contentWindow.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true}))`);
await sleep(450);
const afterClose = JSON.parse(await evalJs(geometry));
record('抽屉开合不推走表格（几何位移 ≤1px）', Math.abs(afterClose.tableTop - beforeTop) <= 1, `${beforeTop}→${afterClose.tableTop}`);

// 宿主高度往返 606→720→606：布局稳定、无滚动残留
await evalJs(`document.getElementById('host').style.height = '720px'`);
await sleep(700);
const mid = JSON.parse(await evalJs(geometry));
await evalJs(`document.getElementById('host').style.height = '606px'`);
await sleep(700);
const back = JSON.parse(await evalJs(geometry));
record('宿主 606↔720 往返无跳动/滚动残留', mid.scrollY === 0 && back.scrollY === 0
  && back.doc.sh <= back.doc.ch + 1 && Math.abs(back.tableTop - initial.tableTop) <= 1,
  `606→720→606 tableTop ${initial.tableTop}→${mid.tableTop}→${back.tableTop}, scrollY=${mid.scrollY}/${back.scrollY}`);

const failures = results.filter((r) => !r.ok);
console.log(`\n=== 汇总：${results.length - failures.length}/${results.length} 通过 ===`);
ws.close();
rmSync(HARNESS_PATH, { force: true });
process.exit(failures.length ? 1 : 0);
