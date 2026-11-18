#!/usr/bin/env node
/**
 * 宿主内高可达性核查（零依赖，CDP 驱动）。
 *
 * <h3>为什么单独一个脚本</h3>
 * console 主要以 iframe 嵌在 quotehub 里：AdminLayout 留了 136px 上下预算，
 * 实际内高约 **606px**。壳层 `.infra-console-body` 是 `overflow: hidden`，且设计纪律
 * 明确「页面级滚动不允许出现」——于是**只要某页内容比 606px 高、又没有内部滚动容器，
 * 它下面那部分就永远够不到**，而 1440×900 的常规取证完全看不出来。
 *
 * 2026-11-18 实测：MCP 接入页内容 838–1200px，`pageScrollable=false` 且
 * `stageScrollable=false`，`window.scrollY` 恒 0 —— 五个工作台的下半屏全部不可达。
 *
 * <h3>判据（每页都要满足）</h3>
 * <ol>
 *   <li>文档不可滚：`scrollHeight <= clientHeight + 1`（页面级滚动是禁止的）；</li>
 *   <li>`window.scrollY === 0`；</li>
 *   <li>内容可达：要么内容装得下，要么页面里**存在**一个真正可滚的容器
 *       （`overflow-y` 为 auto/scroll 且 `scrollHeight > clientHeight`）。</li>
 * </ol>
 * 三条同时成立才算通过：只满足前两条而内容被裁，正是本脚本要抓的形态。
 *
 * 用法：npm run verify:host-height
 *   前置：`npm run build` + `npm run preview`（默认 8899）+ 带 `--remote-debugging-port=9333` 的 Chrome。
 * 环境变量：CDP_PORT / CDP_HOST / APP_URL / HOST_HEIGHT。
 */
import process from 'node:process';

const CDP_HOST = process.env.CDP_HOST || '127.0.0.1';
const CDP_PORT = Number(process.env.CDP_PORT || 9333);
const APP_URL = process.env.APP_URL || 'http://127.0.0.1:8899/index.html';

/**
 * 两个必须过的视口档：
 * - `host` 1440×606：quotehub iframe 的真实内高（AdminLayout 留了 136px 上下预算）；
 * - `mobile` 390×844：手机浏览器。窄档下页面同样是「固定高度 + 禁止页面滚动」，
 *   任何一个**不可滚的**前置区块（例如把信号链改成纵向堆叠）都会把工作台整体挤出可视区。
 */
const PROFILES = [
  { name: 'host', width: 1440, height: Number(process.env.HOST_HEIGHT || 606) },
  { name: 'mobile', width: 390, height: 844 },
];

const ROUTES = [
  ['connections', '#/connections'],
  ['resources', '#/resource-locator'],
  ['links', '#/platform-links'],
  ['sources', '#/sources'],
  ['config-center', '#/config-center'],
  ['mcp', '#/mcp'],
];

const AUTH = JSON.stringify({ state: { token: 'design-review' }, version: 0 });
const wait = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

async function connect() {
  const list = await (await fetch(`http://${CDP_HOST}:${CDP_PORT}/json/list`)).json();
  const page = list.find((tab) => tab.type === 'page');
  if (!page) throw new Error('CDP 上没有可用页面：请带 --remote-debugging-port 启动 Chrome');
  const ws = new WebSocket(page.webSocketDebuggerUrl);
  await new Promise((resolve, reject) => {
    ws.addEventListener('open', resolve, { once: true });
    ws.addEventListener('error', reject, { once: true });
  });
  let nextId = 0;
  const pending = new Map();
  ws.addEventListener('message', (event) => {
    const message = JSON.parse(event.data);
    if (message.id && pending.has(message.id)) {
      pending.get(message.id)(message);
      pending.delete(message.id);
    }
  });
  const send = (method, params = {}) => new Promise((resolve) => {
    const id = ++nextId;
    pending.set(id, resolve);
    ws.send(JSON.stringify({ id, method, params }));
  });
  return { ws, send };
}

/**
 * 页面探针：逐元素判断「超出视口的内容有没有可滚祖先」。
 *
 * <p>为什么不能只看 `document.documentElement.scrollHeight`：壳层把页面压成
 * `height: 100vh; overflow: hidden`，于是文档高恒等于视口高——**即使 606px 以下
 * 全被裁掉，文档也"装得下"**。这正是 2026-11-18 MCP 页那个缺陷的形状：
 * pageScrollable=false、scrollY=0，看起来一切正常，实际下半屏永远够不到。
 *
 * <p>所以判据改成：对每个 bottom 超出视口的元素，向上找有没有「真的能滚」的祖先
 * （overflow-y 为 auto/scroll 且内容溢出）。找不到的，就是够不到的内容。
 */
const PROBE = `(() => {
  const describe = (el) => {
    const cls = el.className && typeof el.className === 'string'
      ? '.' + el.className.trim().split(/\\s+/).slice(0, 2).join('.')
      : '';
    return el.tagName.toLowerCase() + cls;
  };
  const scrollers = [];
  for (const el of document.querySelectorAll('*')) {
    const s = getComputedStyle(el);
    if ((s.overflowY === 'auto' || s.overflowY === 'scroll') && el.scrollHeight > el.clientHeight + 1) {
      scrollers.push(describe(el) + ' (' + el.clientHeight + '<' + el.scrollHeight + ')');
    }
  }
  const unreachable = [];
  for (const el of document.querySelectorAll('body *')) {
    const rect = el.getBoundingClientRect();
    if (rect.height <= 0 || rect.bottom <= window.innerHeight + 1) continue;
    let node = el.parentElement;
    let scrollable = false;
    while (node && node !== document.documentElement) {
      const s = getComputedStyle(node);
      if ((s.overflowY === 'auto' || s.overflowY === 'scroll') && node.scrollHeight > node.clientHeight + 1) {
        scrollable = true;
        break;
      }
      node = node.parentElement;
    }
    if (!scrollable) unreachable.push(describe(el) + ' bottom=' + Math.round(rect.bottom));
  }
  return {
    winH: window.innerHeight,
    scrollY: window.scrollY,
    docScrollH: document.documentElement.scrollHeight,
    bodyTextLen: (document.body.innerText || '').trim().length,
    scrollers: scrollers.slice(0, 6),
    unreachableCount: unreachable.length,
    unreachableSample: [...new Set(unreachable)].slice(0, 4),
  };
})()`;

const results = [];
const record = (name, ok, detail) => {
  results.push({ name, ok, detail });
  console.log(`  ${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ' — ' + detail : ''}`);
};

const { ws, send } = await connect();
await send('Page.enable');
await send('Runtime.enable');

for (const profile of PROFILES) {
  await send('Emulation.setDeviceMetricsOverride', {
    width: profile.width, height: profile.height, deviceScaleFactor: 1, mobile: false,
  });
  console.log(`\n--- ${profile.name} ${profile.width}×${profile.height} ---`);

  for (const [name, hash] of ROUTES) {
    await send('Page.navigate', { url: `${APP_URL}?t=${Date.now()}${hash}` });
    await wait(1500);
    await send('Runtime.evaluate', { expression: `localStorage.setItem('quote-hub-admin-auth', ${JSON.stringify(AUTH)})` });
    await send('Page.navigate', { url: `${APP_URL}?t=${Date.now()}${hash}` });
    await wait(3500);

    const probe = await send('Runtime.evaluate', { expression: PROBE, returnByValue: true });
    const value = probe.result?.result?.value;
    const tag = `[${profile.name}/${name}]`;
    if (!value) {
      record(`${tag} 探针`, false, '拿不到页面几何（导航失败或页面未挂载）');
      continue;
    }
    record(`${tag} 页面级不滚`, value.docScrollH <= value.winH + 1, `docScrollH=${value.docScrollH} win=${value.winH}`);
    record(`${tag} scrollY 归零`, value.scrollY === 0, `scrollY=${value.scrollY}`);
    record(
      `${tag} 视口外内容可达`,
      value.unreachableCount === 0,
      value.unreachableCount === 0
        ? (value.scrollers.length ? `内部滚动容器：${value.scrollers.join(' / ')}` : '没有超出视口的内容')
        : `${value.unreachableCount} 个元素超出视口且没有可滚祖先，例如 ${value.unreachableSample.join(' ; ')}`,
    );
  }
}

ws.close();
const failed = results.filter((item) => !item.ok);
console.log(`\n=== 可达性（${PROFILES.map((p) => `${p.name} ${p.width}×${p.height}`).join(' + ')}）：${results.length - failed.length}/${results.length} 通过 ===`);
if (failed.length) {
  failed.forEach((item) => console.log(`  失败：${item.name} — ${item.detail}`));
  process.exitCode = 1;
}
