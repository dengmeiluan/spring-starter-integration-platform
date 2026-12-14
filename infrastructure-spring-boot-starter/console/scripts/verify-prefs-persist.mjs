#!/usr/bin/env node
/**
 * 「可设置」持久化门禁（2026-11-24 v3.17）。
 *
 * <h3>守的是什么</h3>
 * 用户要求页面「**可展示隐藏可伸缩可折叠可设置**」——其中「可设置」的验收标准不是
 * 「菜单能打开」，而是 **改了之后刷新还在**。这条路径此前完全没有断言：
 * 密度下拉存在、点了菜单也弹出，但若没写进 localStorage 或读回时校验失败，
 * 用户每次刷新都要重设一遍，而所有既有门禁（渲染/对齐/抖动/2s）都不会红。
 *
 * <h3>判据（三组，缺一不可）</h3>
 * <ol>
 *   <li><b>密度三档</b>：下拉必须列出 紧凑 / 标准 / 宽松；选「紧凑」后行高真的变化、
 *       localStorage 写成 density=compact；reload 后行高一致；最后切回「标准」——证明双向可切；</li>
 *   <li><b>列显示/隐藏</b>：勾「架构」后表头多一列、刷新仍在、取消勾选回到原样；</li>
 *   <li><b>列宽拖拽</b>（v3.22）：CDP 真实鼠标拖表头右缘 8px 热区 → 宽度变化、
 *       widths 载荷落盘、刷新宽度不变、「恢复默认列宽」还原并清空载荷。
 *       JS 合成 mousedown 不算数——这里走的是浏览器真实事件派发；</li>
 *   <li><b>资源中心密度</b>（v3.22）：资源中心有自己的存储键（locator.tablePrefs.v1）
 *       与虚拟滚动实现，与连接页互不覆盖——切紧凑行高真变、刷新在、可切回。</li>
 * </ol>
 *
 * <h3>前置</h3>
 * <pre>npm run build && node scripts/build-demo-site.mjs
 * Chrome --remote-debugging-port=9333</pre>
 * 用法：npm run verify:prefs
 */
import { assertPreviewUp, previewBase, previewOrigin, previewPort } from './previewPort.mjs';
import process from 'node:process';
import { setTimeout as sleep } from 'node:timers/promises';

const CDP_HOST = process.env.CDP_HOST || '127.0.0.1';
const CDP_PORT = Number(process.env.CDP_PORT || 9333);
const APP_URL = process.env.APP_URL || previewBase();

// 自建独立 target：偏好持久化要控 localStorage 与页面状态，共享页会被别的会话改写
const page = await (await fetch(`http://${CDP_HOST}:${CDP_PORT}/json/new?about:blank`, { method: 'PUT' })).json();
if (!page) {
  console.error('GATE: SETUP — CDP 上没有可用页面（Chrome 需 --remote-debugging-port=9333）');
  process.exit(2);
}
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
await send('Page.enable');
await send('Runtime.enable');
await send('Network.enable');
await send('Network.setCacheDisabled', { cacheDisabled: true });
await send('Page.addScriptToEvaluateOnNewDocument', {
  source: `localStorage.setItem('quote-hub-admin-auth', JSON.stringify({state:{token:'prefs-gate'},version:0}));
           localStorage.setItem('infra.console.prefs.v1', JSON.stringify({ state: { theme: 'light' }, version: 1 }));
           // 连接视图偏好持久化（2026-11-25 实例聚合）：列宽/表头用例依赖列表档，固定起始档。
           localStorage.setItem('infra.connections.viewMode.v1', 'list');`,
});
await send('Emulation.setDeviceMetricsOverride', { width: 1440, height: 900, deviceScaleFactor: 1, mobile: false });

const READ = `(() => {
  const row = document.querySelector('.connection-table-region tbody tr.ant-table-row');
  let density = null;
  let key = null;
  for (let i = 0; i < localStorage.length; i += 1) {
    const k = localStorage.key(i);
    if (/tablePrefs/i.test(k)) {
      try {
        const v = JSON.parse(localStorage.getItem(k));
        if (v && v.density) { density = v.density; key = k; }
      } catch (e) { /* 损坏载荷不算致命：下面按 null 处理 */ }
    }
  }
  return { rowH: row ? Math.round(row.getBoundingClientRect().height) : null, density, key };
})()`;

const failures = [];
const record = (name, ok, detail) => {
  console.log(`  ${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ' — ' + detail : ''}`);
  if (!ok) failures.push(name);
};

const openDensity = async () => evalJs(`(() => {
  const icon = document.querySelector('.anticon-column-height');
  const btn = icon && icon.closest('button');
  if (!btn) return false;
  btn.click();
  return true;
})()`);

const pickDensity = async (label) => evalJs(`(() => {
  const pops = [...document.querySelectorAll('.ant-dropdown:not(.ant-dropdown-hidden)')];
  const pop = pops[pops.length - 1];
  if (!pop) return 'no-popup';
  const item = [...pop.querySelectorAll('.ant-dropdown-menu-item')]
    .find((el) => (el.innerText || '').trim() === ${JSON.stringify(label)});
  if (!item) return 'no-item';
  item.click();
  return 'clicked';
})()`);

await send('Page.navigate', { url: `${APP_URL}?prefs=${Date.now()}#/connections` });
await sleep(2600);
/*
 * 先归零：上一次跑门禁会把 density=compact 留在 localStorage 里，若不清就直接取基线，
 * 基线本身已是 compact——「改了就变」永远为假、「切回标准」也永远对不上基线。
 * （这正是「前序用例污染全局状态」的经典假红，必须自己先把状态摆正再量。）
 */
await evalJs(`(() => {
  const keys = [];
  for (let i = 0; i < localStorage.length; i += 1) {
    const k = localStorage.key(i);
    if (/tablePrefs/i.test(k)) keys.push(k);
  }
  keys.forEach((k) => localStorage.removeItem(k));
  return keys.length;
})()`);
await send('Page.reload');
await sleep(3000);
const baseline = await evalJs(READ);
if (!baseline || baseline.rowH === null) {
  console.error('GATE: SETUP — 连接表未渲染出行（预览/demo 产物异常）');
  process.exit(2);
}

// ① 三档齐全
if (!(await openDensity())) {
  record('密度下拉可打开', false, '找不到 .anticon-column-height 触发按钮');
} else {
  await sleep(500);
  const items = await evalJs(`(() => {
    const pops = [...document.querySelectorAll('.ant-dropdown:not(.ant-dropdown-hidden)')];
    const pop = pops[pops.length - 1];
    return pop ? [...pop.querySelectorAll('.ant-dropdown-menu-item')].map((el) => (el.innerText || '').trim()) : [];
  })()`);
  record('密度下拉三档齐全（紧凑/标准/宽松）',
    ['紧凑', '标准', '宽松'].every((label) => (items || []).includes(label)),
    JSON.stringify(items));

  // ② 改了就变
  const picked = await pickDensity('紧凑');
  await sleep(900);
  const after = await evalJs(READ);
  record('选「紧凑」后行高真的变化',
    picked === 'clicked' && after.rowH !== null && after.rowH !== baseline.rowH,
    `picked=${picked} ${baseline.rowH}→${after.rowH}`);
  record('偏好已写入 localStorage（density=compact）',
    after.density === 'compact' && Boolean(after.key),
    `key=${after.key} density=${after.density}`);

  // ③ 刷新还在
  await send('Page.reload');
  await sleep(3000);
  const reloaded = await evalJs(READ);
  record('刷新后仍然是 compact（真持久化）',
    reloaded.density === 'compact' && reloaded.rowH === after.rowH,
    `rowH=${reloaded.rowH}（改完是 ${after.rowH}）density=${reloaded.density}`);

  // 收尾：切回「标准」并复核——证明双向可切
  await openDensity();
  await sleep(500);
  await pickDensity('标准');
  await sleep(900);
  const restored = await evalJs(READ);
  record('可切回「标准」（不是单向锁死）',
    restored.density === 'standard' && restored.rowH === baseline.rowH,
    `rowH=${restored.rowH}（基线 ${baseline.rowH}）density=${restored.density}`);
}

/*
 * ④ 列设置（可展示/隐藏）：判据不是「弹层能打开」，而是**勾了就出现在表头、
 *    刷新仍在、再取消能回到原样**。连接页默认有 3 列是隐藏的（架构/Namespace/Data ID），
 *    正好用来验证「显示」方向；随后取消勾选验证「隐藏」方向与可逆性。
 */
const HEADERS = `(() => [...document.querySelectorAll('.connection-table-region thead th')]
  .map((el) => (el.innerText || '').trim()).filter(Boolean))()`;

const openColumnPopover = () => evalJs(`(() => {
  const btn = document.querySelector('button[aria-label="列设置"]');
  if (!btn) return false;
  btn.click();
  return true;
})()`);

async function toggleColumn(label) {
  if (!(await openColumnPopover())) return 'no-btn';
  await sleep(500);
  return evalJs(`(() => {
    const pop = document.querySelector('.ant-popover:not(.ant-popover-hidden)');
    if (!pop) return 'no-popup';
    const box = [...pop.querySelectorAll('.ant-checkbox-wrapper, label')]
      .find((el) => (el.innerText || '').trim() === ${JSON.stringify(label)});
    if (!box) return 'no-item';
    box.click();
    return 'clicked';
  })()`);
}

async function closePopover() {
  await evalJs(`document.body.dispatchEvent(new MouseEvent('mousedown', { bubbles: true }))`);
  await sleep(300);
}

{
  const baselineHeaders = await evalJs(HEADERS);
  const opened = await toggleColumn('架构');
  await sleep(700);
  await closePopover();
  const afterShow = await evalJs(HEADERS);
  record('勾选「架构」后表头真的多出该列',
    opened === 'clicked' && afterShow.includes('架构')
      && afterShow.length === baselineHeaders.length + 1,
    baselineHeaders.length + '→' + afterShow.length + ' 列，含架构=' + afterShow.includes('架构'));

  await send('Page.reload');
  await sleep(3000);
  const afterReloadCols = await evalJs(HEADERS);
  record('刷新后「架构」列仍在（列偏好真持久化）',
    afterReloadCols.includes('架构') && afterReloadCols.length === afterShow.length,
    afterReloadCols.length + ' 列，含架构=' + afterReloadCols.includes('架构'));

  const openedBack = await toggleColumn('架构');
  await sleep(700);
  await closePopover();
  const restoredHeaders = await evalJs(HEADERS);
  record('取消勾选后表头回到原样（可逆）',
    openedBack === 'clicked' && !restoredHeaders.includes('架构')
      && restoredHeaders.join('|') === baselineHeaders.join('|'),
    restoredHeaders.join(','));
}

/*
 * ⑤ 列宽拖拽（widths 载荷）：此前只验了 density 与列显隐，`widths` 这条
 *    「拖了之后刷新还在」完全没断言——注册表默认宽与用户拖宽在刷新后肉眼几乎
 *    分不出，失效只会表现为「每次都要重拖一遍」。判据四步：
 *    拖得动（真实鼠标事件，走 startColumnResize 的 8px 热区）→ 落盘（widths 非空）
 *    → 刷新还在（宽度等于拖完值）→ 恢复默认（按钮出现、宽度回基线、widths 清空）。
 *    用 CDP Input.dispatchMouseEvent 而不是 JS 合成 mousedown：后者 clientX 可伪造，
 *    但真实路径还过 CSS 热区与浏览器事件派发，这里要的是「真拖」。
 */
{
  const PICK = `(() => {
    const table = document.querySelector('.connection-table-region .ant-table');
    if (!table) return null;
    const scroller = table.querySelector('.ant-table-content') || table;
    const limit = scroller.getBoundingClientRect().right - 24;
    for (const th of table.querySelectorAll('thead th')) {
      const r = th.getBoundingClientRect();
      const fixed = String(th.className).includes('ant-table-cell-fix-');
      if (fixed || r.width < 80 || r.right > limit || r.right < 40) continue;
      return { text: (th.innerText || '').trim(), x: r.right - 4, y: r.top + r.height / 2, width: Math.round(r.width) };
    }
    return null;
  })()`;
  const WIDTHS = `(() => {
    for (let i = 0; i < localStorage.length; i += 1) {
      const k = localStorage.key(i);
      if (!/tablePrefs/i.test(k)) continue;
      try {
        const v = JSON.parse(localStorage.getItem(k));
        if (v && v.widths) return v.widths;
      } catch (e) { /* 损坏载荷按缺失处理 */ }
    }
    return null;
  })()`;
  const widthOfHeader = (text) => evalJs(`(() => {
    const th = [...document.querySelectorAll('.connection-table-region thead th')]
      .find((el) => (el.innerText || '').trim() === ${JSON.stringify(text)});
    return th ? Math.round(th.getBoundingClientRect().width) : null;
  })()`);

  const target = await evalJs(PICK);
  if (!target) {
    record('列宽拖拽可用（找到非冻结表头）', false, '没有可拖的表头');
  } else {
    await send('Input.dispatchMouseEvent', { type: 'mousePressed', x: target.x, y: target.y, button: 'left', buttons: 1, clickCount: 1 });
    await sleep(120);
    await send('Input.dispatchMouseEvent', { type: 'mouseMoved', x: target.x + 60, y: target.y, button: 'left', buttons: 1 });
    await sleep(120);
    await send('Input.dispatchMouseEvent', { type: 'mouseMoved', x: target.x + 120, y: target.y, button: 'left', buttons: 1 });
    await sleep(120);
    await send('Input.dispatchMouseEvent', { type: 'mouseReleased', x: target.x + 120, y: target.y, button: 'left', buttons: 0, clickCount: 1 });
    await sleep(800);
    const dragged = await widthOfHeader(target.text);
    const widthsAfter = await evalJs(WIDTHS);
    record('拖拽「' + target.text + '」后列宽真的变化',
      dragged !== null && Math.abs(dragged - target.width) >= 60,
      `${target.width}→${dragged}`);
    record('列宽已写入 widths 载荷',
      Boolean(widthsAfter && Object.keys(widthsAfter).length),
      JSON.stringify(widthsAfter));

    await send('Page.reload');
    await sleep(3000);
    const afterReload = await widthOfHeader(target.text);
    record('刷新后宽度仍是拖完值（真持久化）',
      afterReload !== null && Math.abs(afterReload - dragged) <= 2,
      `${dragged}→${afterReload}`);

    // 恢复默认：宽拖过之后弹层里才渲染「恢复默认列宽」
    await evalJs(`(() => { const btn = document.querySelector('button[aria-label="列设置"]'); if (btn) btn.click(); return Boolean(btn); })()`);
    await sleep(500);
    const restoredClick = await evalJs(`(() => {
      const pop = document.querySelector('.ant-popover:not(.ant-popover-hidden)');
      const btn = pop && [...pop.querySelectorAll('button')].find((el) => (el.innerText || '').trim() === '恢复默认列宽');
      if (!btn) return false;
      btn.click();
      return true;
    })()`);
    await sleep(700);
    await closePopover();
    const widthBack = await widthOfHeader(target.text);
    const widthsCleared = await evalJs(WIDTHS);
    record('「恢复默认列宽」把宽度还原并清空载荷',
      restoredClick && widthBack !== null && Math.abs(widthBack - target.width) <= 2
        && !(widthsCleared && Object.keys(widthsCleared).length),
      `back=${widthBack}（基线 ${target.width}）widths=${JSON.stringify(widthsCleared)}`);
  }
}

/*
 * ⑥ 资源中心的密度（自己的存储键 + 自己的表格实现）：连接页验的是 antd Table 行高，
 *    资源中心是**虚拟滚动表格**（renderWindow 消费 density），两条消费链互不覆盖。
 *    只验连接页会漏掉「切了密度但虚拟行高没变/没落盘」这类只在资源中心出现的失效。
 */
{
  const LOC_READ = `(() => {
    const row = document.querySelector('.infra-resource-table tbody tr.ant-table-row');
    let density = null;
    let key = null;
    for (let i = 0; i < localStorage.length; i += 1) {
      const k = localStorage.key(i);
      if (/locator\.tablePrefs/i.test(k)) {
        try {
          const v = JSON.parse(localStorage.getItem(k));
          if (v && v.density) { density = v.density; key = k; }
        } catch (e) { /* 损坏载荷按缺失处理 */ }
      }
    }
    return { rowH: row ? Math.round(row.getBoundingClientRect().height) : null, density, key };
  })()`;
  const pickLocDensity = (label) => evalJs(`(() => {
    const seg = document.querySelector('.ant-segmented[aria-label="表格密度"]');
    const item = seg && [...seg.querySelectorAll('.ant-segmented-item-label')]
      .find((el) => (el.innerText || '').trim() === ${JSON.stringify(label)});
    if (!item) return 'no-item';
    item.click();
    return 'clicked';
  })()`);

  await send('Page.navigate', { url: `${APP_URL}?locprefs=${Date.now()}#/resource-locator` });
  await sleep(2600);
  await evalJs(`(() => {
    const keys = [];
    for (let i = 0; i < localStorage.length; i += 1) {
      const k = localStorage.key(i);
      if (/tablePrefs/i.test(k)) keys.push(k);
    }
    keys.forEach((k) => localStorage.removeItem(k));
    return keys.length;
  })()`);
  await send('Page.reload');
  await sleep(3000);
  const locBase = await evalJs(LOC_READ);
  if (!locBase || locBase.rowH === null) {
    record('资源中心表格渲染出行', false, '未找到 .infra-resource-table 行');
  } else {
    const picked = await pickLocDensity('紧凑');
    await sleep(900);
    const locCompact = await evalJs(LOC_READ);
    record('资源中心选「紧凑」后行高真的变化',
      picked === 'clicked' && locCompact.rowH !== null && locCompact.rowH !== locBase.rowH,
      `picked=${picked} ${locBase.rowH}→${locCompact.rowH}`);
    record('资源中心偏好写入自己的存储键（density=compact）',
      locCompact.density === 'compact' && /locator\.tablePrefs/.test(locCompact.key || ''),
      `key=${locCompact.key} density=${locCompact.density}`);

    await send('Page.reload');
    await sleep(3000);
    const locReloaded = await evalJs(LOC_READ);
    record('资源中心刷新后仍是 compact（真持久化）',
      locReloaded.density === 'compact' && locReloaded.rowH === locCompact.rowH,
      `rowH=${locReloaded.rowH}（改完是 ${locCompact.rowH}）`);

    await evalJs(`(() => {
      const seg = document.querySelector('.ant-segmented[aria-label="表格密度"]');
      const item = seg && [...seg.querySelectorAll('.ant-segmented-item-label')]
        .find((el) => (el.innerText || '').trim() === '标准');
      if (item) item.click();
      return Boolean(item);
    })()`);
    await sleep(900);
    const locBack = await evalJs(LOC_READ);
    record('资源中心可切回「标准」（双向可切）',
      locBack.density === 'standard' && locBack.rowH === locBase.rowH,
      `rowH=${locBack.rowH}（基线 ${locBase.rowH}）density=${locBack.density}`);
  }
}

/*
 * ⑦ 折叠状态（可折叠也要「刷新还在」）：读数带与 MCP 信号链共用 useChromeCollapse，
 *    存储格式是 '1'/'0'。默认态依赖视口（<720 高或 ≤640 宽自动收起，但**不落盘**），
 *    所以每一段都先删键再 reload 取基线——否则上一次跑完留下的 '1' 会把基线变收起。
 *    判据：点了真收起（DOM 消失 + 键='1'）→ 刷新仍收起 → 展开恢复 + 键='0'。
 */
{
  const readoutState = () => evalJs(`({
    cells: document.querySelectorAll('.infra-readout-cell').length,
    stored: localStorage.getItem('infra.platform-links.overviewCollapsed.v1'),
  })`);
  /*
   * 2026-11-24 口径修正：信号链改成「两态同容器」（.mcp-signal-row 恒在，收起只删
   * .mcp-signal-chain 本体），目的是让开关坐标不漂移。原判据量的是外层行容器，
   * 在新结构下恒为 true —— 会变成「永远收起不了」的假红。现在量链本体：
   * 收起 = 链带走且键='1'，展开 = 链带回来且键='0'，断言的意图（可折叠 + 可逆 + 落盘）不变。
   */
  const signalState = () => evalJs(`({
    row: Boolean(document.querySelector('.mcp-signal-chain')),
    stored: localStorage.getItem('infra.mcp.signalCollapsed.v1'),
  })`);

  await send('Page.navigate', { url: `${APP_URL}?collapse=${Date.now()}#/platform-links` });
  await sleep(2600);
  await evalJs("localStorage.removeItem('infra.platform-links.overviewCollapsed.v1')");
  await send('Page.reload');
  await sleep(3000);
  const baseReadout = await readoutState();
  const clickedCollapse = await evalJs(`(() => {
    const btn = [...document.querySelectorAll('button')]
      .find((b) => (b.innerText || '').trim() === '收起读数');
    if (!btn) return false;
    btn.click();
    return true;
  })()`);
  await sleep(600);
  const collapsed = await readoutState();
  record('平台链接「收起读数」后读数格真的消失且落盘',
    clickedCollapse && baseReadout.cells > 0 && collapsed.cells === 0 && collapsed.stored === '1',
    `cells ${baseReadout.cells}→${collapsed.cells} stored=${collapsed.stored}`);

  await send('Page.reload');
  await sleep(3000);
  const collapsedReload = await readoutState();
  record('刷新后读数带仍是收起（真持久化）',
    collapsedReload.cells === 0 && collapsedReload.stored === '1',
    `cells=${collapsedReload.cells} stored=${collapsedReload.stored}`);

  await evalJs(`(() => {
    const btn = [...document.querySelectorAll('button')]
      .find((b) => (b.innerText || '').trim() === '展开读数');
    if (btn) btn.click();
    return Boolean(btn);
  })()`);
  await sleep(600);
  const expanded = await readoutState();
  record('「展开读数」恢复原状且键回到 0',
    expanded.cells === baseReadout.cells && expanded.stored === '0',
    `cells=${expanded.cells}（基线 ${baseReadout.cells}）stored=${expanded.stored}`);

  await send('Page.navigate', { url: `${APP_URL}?collapse=${Date.now()}#/mcp` });
  await sleep(2600);
  await evalJs("localStorage.removeItem('infra.mcp.signalCollapsed.v1')");
  await send('Page.reload');
  await sleep(3000);
  const baseSignal = await signalState();
  const clickedSignal = await evalJs(`(() => {
    const btn = [...document.querySelectorAll('button')]
      .find((b) => /收起信号链/.test(b.innerText || ''));
    if (!btn) return false;
    btn.click();
    return true;
  })()`);
  await sleep(600);
  const signalCollapsedState = await signalState();
  record('MCP「收起信号链」后链带真的消失且落盘',
    clickedSignal && baseSignal.row === true && signalCollapsedState.row === false
      && signalCollapsedState.stored === '1',
    `row ${baseSignal.row}→${signalCollapsedState.row} stored=${signalCollapsedState.stored}`);

  await send('Page.reload');
  await sleep(3000);
  const signalReload = await signalState();
  record('刷新后信号链仍是收起（真持久化）',
    signalReload.row === false && signalReload.stored === '1',
    `row=${signalReload.row} stored=${signalReload.stored}`);

  await evalJs(`(() => {
    const btn = [...document.querySelectorAll('button')]
      .find((b) => /展开信号链/.test(b.innerText || ''));
    if (btn) btn.click();
    return Boolean(btn);
  })()`);
  await sleep(600);
  const signalBack = await signalState();
  record('「展开信号链」恢复链带且键回到 0',
    signalBack.row === true && signalBack.stored === '0',
    `row=${signalBack.row} stored=${signalBack.stored}`);
}

console.log('\n=== 汇总 ===');
console.log(failures.length === 0
  ? '可设置持久化：密度/列显隐/列宽/资源中心密度 + 两处折叠状态，均刷新在且可逆'
  : `FAIL ${failures.length} 项：\n  - ${failures.join('\n  - ')}`);
ws.close();
try { await fetch(`http://${CDP_HOST}:${CDP_PORT}/json/close/${page.id}`); } catch { /* ignore */ }
process.exit(failures.length === 0 ? 0 : 1);
