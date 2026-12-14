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
import { assertPreviewUp, previewBase, previewOrigin, previewPort } from './previewPort.mjs';
import { mkdirSync, writeFileSync, rmSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { setTimeout as sleep } from 'node:timers/promises';

const CDP_PORT = Number(process.env.CDP_PORT || 9333);
const APP_URL = process.env.APP_URL || previewOrigin();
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
localStorage.setItem('infra.console.prefs.v1', JSON.stringify({ state: { theme: 'light' }, version: 1 }));
// 门禁要求可重复跑：连接视图偏好是持久化的（2026-11-25 实例聚合引入），
// 不重置时上一轮切到 instances 会让本轮「列表首行」断言落空——假红。
localStorage.setItem('infra.connections.viewMode.v1', 'list');
document.getElementById('frame').src = '/index.html#/connections';
</script></body></html>`;

writeFileSync(HARNESS_PATH, harness, 'utf8');

// 自建独立 target：共享 9333 的既有页面可能被并行会话注入失败态脚本
// （Page.addScriptToEvaluateOnNewDocument 会持续劫持 fetch/XHR，2026-11-24 实测
// 内嵌页面全变「模拟后端不可用」）。独立 target 才能量到真实数据面。
const page = await (await fetch(`http://127.0.0.1:${CDP_PORT}/json/new?about:blank`, { method: 'PUT' })).json();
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

// 版本徽标（2026-11-24 用户令）：嵌在宿主里也要能一眼看出跑的是哪一版
const versionBadge = await evalJs(`(() => {
  const d = document.getElementById('frame').contentDocument;
  const el = d && d.querySelector('.infra-spine-version');
  return el ? { text: (el.textContent || '').trim(), title: el.getAttribute('title') || '' } : null;
})()`);
record('版本徽标可见（vX.Y.Z，title 带完整版本 + 构建时刻）',
  /^v\d+\.\d+\.\d+$/.test(versionBadge?.text || '')
    && /\.RELEASE/.test(versionBadge?.title || '')
    && /构建于/.test(versionBadge?.title || ''),
  JSON.stringify(versionBadge));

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

/*
 * 六页 × 606 宿主（2026-11-24 v3.36）：连接页以外的五页此前没有嵌入验收——
 * 「主页好看」不等于「嵌进 quotehub 606px 也好用」。逐页真加载（iframe 内换 hash +
 * 冷缓存），判三件：① 2s 内就绪（不算空态/骨架）；② 壳内无页面级滚动；③ 首件
 * 业务内容在 606 视口内可见。截图落 .design-review 作为像素证据。
 */
// ready 里的选择器必须限定在 iframe 文档内（d.querySelectorAll）——用外层 document
// 会让每页都「永远未就绪」的假红（2026-11-24 首跑踩到）。
const EMBED_ROUTES = [
  { route: 'connections', ready: `d.querySelectorAll('.connection-table-region tbody tr.ant-table-row').length > 0`, first: `.connection-table-region tbody tr.ant-table-row` },
  { route: 'resource-locator', ready: `d.querySelectorAll('.infra-resource-table tbody tr.ant-table-row').length > 0`, first: `.infra-resource-table tbody tr.ant-table-row` },
  { route: 'platform-links', ready: `d.querySelectorAll('.platform-link-row').length > 0`, first: `.platform-link-row` },
  { route: 'sources', ready: `d.querySelectorAll('.sources-row-ident, .sources-rule-list li, .sources-spi').length > 0`, first: `.sources-row-ident, .sources-rule-list li, .sources-spi` },
  { route: 'config-center', ready: `d.querySelectorAll('.config-center-data-row, .config-center-row-wrap').length > 0`, first: `.config-center-data-row, .config-center-row-wrap` },
  { route: 'mcp', ready: `d.querySelectorAll('.mcp-kpi-row, .mcp-card, .mcp-stage-body').length > 0`, first: `.mcp-kpi-row, .mcp-card, .mcp-stage-body` },
];
for (const { route, ready, first } of EMBED_ROUTES) {
  const started = Date.now();
  // 走 SPA hash 切换（quotehub 内真实换页方式）。整页重载会先出现空白/旧文档，
  // 既测不到「切换体验」，又会让就绪判据量到上一个页面（2026-11-24 首跑踩到）。
  await evalJs(`(() => {
    const w = document.getElementById('frame').contentWindow;
    if (w.location.hash !== '#/${route}') w.location.hash = '#/${route}';
    return true;
  })()`);
  const elapsed = await waitFor(`(() => {
    try {
      const d = document.getElementById('frame').contentDocument;
      if (!d || !d.querySelector('.page-panel')) return false;
      if (d.querySelector('.ant-skeleton')) return false;
      return !!(${ready});
    } catch (e) { return false; }
  })()`, 5000);
  const diag = elapsed === null ? await evalJs(`(() => {
    try {
      const d = document.getElementById('frame').contentDocument;
      return ((d && d.body ? d.body.innerText : '') || '').replace(/\\s+/g, ' ').slice(0, 160);
    } catch (e) { return 'diag-error'; }
  })()`) : '';
  record(`${route} 在 606 宿主内 2s 就绪`, elapsed !== null && elapsed <= BUDGET_MS,
    elapsed === null ? `未就绪 — ${diag}` : `${elapsed}ms（wall ${Date.now() - started}ms）`);
  const rawGeo = await evalJs(`(() => {
    try {
      const f = document.getElementById('frame'); const w = f.contentWindow; const d = f.contentDocument;
      if (!d) return JSON.stringify({ missing: true });
      const el = d.querySelector(${JSON.stringify(first)});
      return JSON.stringify({
        inner: { w: w.innerWidth, h: w.innerHeight },
        scrollY: w.scrollY,
        sh: d.documentElement.scrollHeight,
        ch: d.documentElement.clientHeight,
        firstTop: el ? Math.round(el.getBoundingClientRect().top) : null,
      });
    } catch (e) { return JSON.stringify({ missing: true }); }
  })()`);
  const geo = typeof rawGeo === 'string' ? JSON.parse(rawGeo) : { missing: true };
  record(`${route} 壳内无页面级滚动`, geo.scrollY === 0 && geo.sh <= geo.ch + 1,
    `scrollY=${geo.scrollY} sh=${geo.sh} ch=${geo.ch}`);
  record(`${route} 首件内容在 606 内可见`, geo.firstTop !== null && geo.firstTop < HOST_H - 40,
    `firstTop=${geo.firstTop}`);
  if (route === 'config-center' || route === 'mcp') {
    const shot2 = await send('Page.captureScreenshot', { format: 'png' });
    if (shot2.result?.data) {
      writeFileSync(`.design-review/quotehub-1440x606-${route}.png`, Buffer.from(shot2.result.data, 'base64'));
    }
  }
}

/*
 * 连接中心「实例聚合」视图在 606 宿主内（2026-11-25）：
 * 该视图默认不露出（连接条目是默认档），切视图 → 展开实例 → 子行开抽屉
 * 全程都要满足 2s 与「不推走列表」。只量「切换后卡片在」不够——展开/
 * 开抽屉才是这个视图的高频下一步。
 */
await evalJs(`(() => {
  const w = document.getElementById('frame').contentWindow;
  if (w.location.hash !== '#/connections') w.location.hash = '#/connections';
  return true;
})()`);
await waitFor(`(() => {
  try {
    const d = document.getElementById('frame').contentDocument;
    return !!(d && d.querySelector('.connection-view-switch'));
  } catch (e) { return false; }
})()`, 6000);
const switched = await evalJs(`(() => {
  const d = document.getElementById('frame').contentDocument;
  // antd Segmented 的点击面在 .ant-segmented-item-label（2026-11-25 判例：
  // 直接点 .ant-segmented-item 外壳在部分版本不触发 onChange）。
  const label = [...d.querySelectorAll('.connection-view-switch .ant-segmented-item-label')]
    .find((el) => (el.textContent || '').split(' ').join('').includes('实例聚合'));
  if (!label) return false;
  label.click();
  return true;
})()`);
const instReady = switched ? await waitFor(`(() => {
  try {
    const d = document.getElementById('frame').contentDocument;
    const cards = d.querySelectorAll('[data-console-table="connections|instances"] tbody tr:not(.ant-table-measure-row)');
    if (cards.length === 0) return false;
    const body = (cards[0].innerText || '').trim();
    return body.length > 10 && !d.querySelector('.connection-instances-bar .ant-spin-spinning');
  } catch (e) { return false; }
})()`) : null;
record('实例聚合视图切换（≤2s）', instReady !== null && instReady <= BUDGET_MS, instReady === null ? '未就绪' : `${instReady}ms`);
const instGeo = JSON.parse(await evalJs(`(() => {
  const f = document.getElementById('frame'); const d = f.contentDocument;
  const first = d.querySelector('[data-console-table="connections|instances"] tbody tr:not(.ant-table-measure-row)');
  const bar = d.querySelector('.connection-instances-bar');
  return JSON.stringify({
    cards: d.querySelectorAll('[data-console-table="connections|instances"] tbody tr:not(.ant-table-measure-row)').length,
    barTop: bar ? Math.round(bar.getBoundingClientRect().top) : null,
    cardTop: first ? Math.round(first.getBoundingClientRect().top) : null,
    scrollY: f.contentWindow.scrollY,
    sh: d.documentElement.scrollHeight, ch: d.documentElement.clientHeight,
  });
})()`));
record('实例首行在 606 内可见', instGeo.cardTop !== null && instGeo.cardTop < HOST_H - 40, `barTop=${instGeo.barTop} cardTop=${instGeo.cardTop} cards=${instGeo.cards}`);
// 展开首个实例：子行必须出现且列表不被推走（展开是行内展开，不是换页）
const expandStart = Date.now();
const expanded = await evalJs(`(() => {
  const d = document.getElementById('frame').contentDocument;
  const head = d.querySelector('[data-console-table="connections|instances"] .ant-table-row-expand-icon');
  if (!head) return false;
  head.click();
  return true;
})()`);
const childReady = expanded ? await waitFor(`(() => {
  try { return document.getElementById('frame').contentDocument.querySelectorAll('.connection-instance-child').length > 0; } catch (e) { return false; }
})()`) : null;
record('实例展开显示附属连接配置（≤2s）', childReady !== null && childReady <= BUDGET_MS, childReady === null ? '无子行' : `${childReady}ms`);
const childGeo = JSON.parse(await evalJs(`(() => {
  const f = document.getElementById('frame'); const d = f.contentDocument;
  const first = d.querySelector('[data-console-table="connections|instances"] tbody tr:not(.ant-table-measure-row)');
  const rows = [...d.querySelectorAll('.connection-instance-child')].map((r) => Math.round(r.getBoundingClientRect().top));
  return JSON.stringify({ cardTop: first ? Math.round(first.getBoundingClientRect().top) : null, firstChildTop: rows[0] ?? null, scrollY: f.contentWindow.scrollY });
})()`));
record('展开后实例行位置稳定（不跳页）', childGeo.cardTop !== null && Math.abs(childGeo.cardTop - instGeo.cardTop) <= 2 && childGeo.scrollY === 0,
  `cardTop ${instGeo.cardTop}→${childGeo.cardTop} firstChildTop=${childGeo.firstChildTop}`);

// 子行「详情」→ 抽屉：这是实例视图里最常见的下一步；按钮文本经 antd 处理后可能是「详 情」。
const childDrawerClick = await evalJs(`(() => {
  const d = document.getElementById('frame').contentDocument;
  const btn = [...d.querySelectorAll('.connection-instance-child-actions button')]
    .find((b) => (b.textContent || '').split(' ').join('').includes('详情'));
  if (!btn) return false;
  btn.click();
  return true;
})()`);
const childDrawerMs = childDrawerClick ? await waitFor(`(() => {
  const d = document.getElementById('frame').contentDocument;
  const drawer = d.querySelector('.ant-drawer-open');
  return !!drawer && (drawer.innerText || '').trim().length > 80 && !drawer.querySelector('.ant-spin-spinning');
})()`) : null;
record('实例子行 → 详情抽屉（≤2s）', childDrawerMs !== null && childDrawerMs <= BUDGET_MS, childDrawerMs === null ? '未就绪' : `${childDrawerMs}ms`);
await evalJs(`document.getElementById('frame').contentWindow.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true}))`);
await sleep(400);

const failures = results.filter((r) => !r.ok);
console.log(`\n=== 汇总：${results.length - failures.length}/${results.length} 通过 ===`);
ws.close();
try { await fetch(`http://127.0.0.1:${CDP_PORT}/json/close/${page.id}`); } catch { /* ignore */ }
rmSync(HARNESS_PATH, { force: true });
process.exit(failures.length ? 1 : 0);
