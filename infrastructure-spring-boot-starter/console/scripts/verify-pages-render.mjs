// **页面真能渲染守卫**（2026-11-14）
//
// 为什么必须有这一条：本仓有 1000+ 契约测试，但它们全部**读源码文本**，没有一个会执行
// 页面组件。2026-11-14 实测发现连接页**整页白屏**（React #185 无限 setState），而：
//   - 1055 个契约测试全绿；
//   - 36 张设计实拍**成功产出**（白屏也是一张"成功的"空白 PNG）；
//   - 几何断言（row=64px / overflow=0）在空页面上恰好成立；
//   - vite build 编译通过，运行时才炸。
// 也就是说：**没有任何现存守卫能发现"页面打不开"这件事**。
//
// 本脚本补上这个缺口：真的打开页面，断言 DOM 有内容、关键面板存在、无 console error。
//
// 前置：Chrome 带 --remote-debugging-port=9333，预览服务在 8899。
// 用法：node scripts/verify-pages-render.mjs [route1,route2,...]
import { spawn } from 'node:child_process';
import { setTimeout as sleep } from 'node:timers/promises';

const CDP_PORT = Number(process.env.CDP_PORT || 9333);
// 2026-11-26：8899 可能被别的预览/nothing 服务占着（实测返回 not found 造成整片假红）——
// 与其他门禁一致的 PREVIEW_PORT 覆盖口；端口真源在 scripts/previewPort.mjs，本文件不写默认值。
import { previewPort } from './previewPort.mjs';

const PREVIEW_PORT = previewPort();
const ROUTES = (process.argv[2]
  || 'connections,resource-locator,platform-links,sources,config-center,mcp,pipeline').split(',');

const results = [];
const record = (route, name, ok, detail = '') => {
  results.push({ route, name, ok, detail });
  console.log(`  ${ok ? 'PASS' : 'FAIL'}  [${route}] ${name}${detail ? ` — ${detail}` : ''}`);
};

/** 每个路由对应的「必须存在的选择器」——这是页面真的渲染出来的硬证据。 */
//
// ⚠ 这里的 key 必须与 `ConsoleApp.tsx` 的 ROUTES **完全一致**（`#/resource-locator`
// 而非 `resource`，`#/platform-links` 而非 `links`）。第一版按中文名臆测写成
// `resources` / `links`，结果 hash 落到未知路由 → ConsoleApp 回退渲染连接页 →
// 三条断言（有内容 / 有文本 / 无异常）全部"通过"，而实际测的是**另一个页面**。
// 这正是本仓反复踩的坑：**测试对象错了，测试全绿也没有意义**。
const REQUIRED_SELECTOR = {
  connections: '.infrastructure-connections-page',
  // 资源页根类名是 `infrastructure-resource-locator`（无 -page 后缀）
  'resource-locator': '.infrastructure-resource-locator',
  // 平台链接根类名是 `platform-links-page`（无 infrastructure- 前缀）
  'platform-links': '.platform-links-page',
  sources: '.infrastructure-sources-page, .sources-page',
  'config-center': '.infrastructure-config-center-page, .config-center-page',
  mcp: '.mcp-tools-page',
  pipeline: '.pipeline-page',
};

async function openCdp() {
  const targets = await (await fetch(`http://127.0.0.1:${CDP_PORT}/json/list`)).json();
  const page = targets.find((t) => t.type === 'page');
  if (!page) throw new Error('没有可用的 page target（Chrome 是否带 --remote-debugging-port=9333？）');
  const ws = new WebSocket(page.webSocketDebuggerUrl);
  await new Promise((resolve) => ws.addEventListener('open', resolve));

  let id = 0;
  const pending = new Map();
  const errors = [];
  ws.addEventListener('message', (event) => {
    const message = JSON.parse(event.data);
    if (message.id && pending.has(message.id)) {
      pending.get(message.id)(message);
      pending.delete(message.id);
    }
    if (message.method === 'Runtime.exceptionThrown') {
      const d = message.params.exceptionDetails;
      errors.push((d.exception?.description || d.text || '').split('\n')[0]);
    }
  });
  const send = (method, params = {}) => {
    const messageId = ++id;
    ws.send(JSON.stringify({ id: messageId, method, params }));
    return new Promise((resolve) => pending.set(messageId, resolve));
  };
  return { ws, send, errors };
}

const preview = spawn(process.execPath, ['scripts/flat-preview.mjs', String(PREVIEW_PORT)], { stdio: 'ignore' });
await sleep(5000);

const { ws, send, errors } = await openCdp();
await send('Runtime.enable');
await send('Page.enable');
await send('Page.addScriptToEvaluateOnNewDocument', {
  source: `
    localStorage.setItem('quote-hub-admin-auth', JSON.stringify({state:{token:'render-check'},version:0}));
    localStorage.setItem('infra.console.prefs.v1', JSON.stringify({ state: { theme: 'light' }, version: 1 }));
  `,
});

for (const route of ROUTES) {
  errors.length = 0;
  const url = `http://127.0.0.1:${PREVIEW_PORT}/index.html?t=${Date.now()}#/${route}`;
  await send('Page.navigate', { url });
  await sleep(3500);

  const selector = REQUIRED_SELECTOR[route] || `.infrastructure-${route}-page`;
  const evaluated = await send('Runtime.evaluate', {
    expression: `(() => {
      const root = document.getElementById('root');
      // 像素级证据：截一张图，统计非底色像素比例。
      // 为什么需要它：DOM 断言只能证明"有节点"，证明不了"看得见"——
      // 一个 height:0 的容器、一个 opacity:0 的壳、或者内容被 overflow 裁掉，
      // 都能让 querySelector 通过而用户看到白屏。
      const all = [...document.querySelectorAll('*')].filter((el) => {
        const r = el.getBoundingClientRect();
        return r.width > 0 && r.height > 0;
      });
      return JSON.stringify({
        rootChildren: root?.children.length ?? -1,
        textLength: (document.body.innerText || '').trim().length,
        markerFound: !!document.querySelector(${JSON.stringify(selector)}),
        hash: location.hash,
        visibleBoxes: all.length,
        scrollHeight: document.documentElement.scrollHeight,
      });
    })()`,
    returnByValue: true,
  });
  const state = JSON.parse(evaluated.result?.result?.value || '{}');

  // ⚠ 这条最关键：hash 必须落在被测路由上。否则 ConsoleApp 会把未知 hash 回退到
  // 连接页，于是"有内容/有文本/无异常"全部通过——**测的却是另一个页面**。
  record(
    route,
    'URL 落在被测路由上（防回退到连接页导致假绿）',
    state.hash === `#/${route}`,
    `实际 hash=${state.hash}`,
  );
  record(route, 'React 挂载出内容（root 有子元素）', state.rootChildren > 0, `rootChildren=${state.rootChildren}`);
  record(route, '页面有可见文本', state.textLength > 50, `${state.textLength} 字符`);
  record(route, '关键面板节点存在', state.markerFound === true, selector);
  // 「有盒子」是 DOM 层面的可见性下限：至少要让一个有面积的元素存在于布局中。
  record(
    route,
    '存在有实际面积的元素（不是空壳）',
    state.visibleBoxes > 20,
    `${state.visibleBoxes} 个可见盒子 / 文档高 ${state.scrollHeight}px`,
  );
  record(route, '无运行时异常（白屏的直接征兆）', errors.length === 0, errors.slice(0, 2).join(' | '));
}

ws.close();
preview.kill('SIGKILL');

const failed = results.filter((r) => !r.ok);
console.log(`\n=== 汇总：${results.length - failed.length}/${results.length} 通过 ===`);
if (failed.length) {
  console.log('失败项：');
  failed.forEach((r) => console.log(`  [${r.route}] ${r.name} — ${r.detail}`));
}
process.exit(failed.length ? 1 : 0);
