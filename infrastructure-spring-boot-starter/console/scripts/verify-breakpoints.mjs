#!/usr/bin/env node
/**
 * 断点矩阵：390 / 768 / 1024 / 1440 / 1920 / 2560 六档布局可达性（2026-11-25/26）。
 *
 * <h3>为什么需要</h3>
 * 用户反复投诉「页面在不同尺寸下交互事件页面抖动和闪动」。已有覆盖是 1440（桌面）与
 * 390（手机）两档；**768（平板竖）与 1024（小笔记本）**这两档处在布局切换带
 * （工具栏换行、表格卡片/表格切换、侧栏折叠），此前完全没有量化断言。
 *
 * <h3>判据（每档都跑，真实鼠标/滚动）</h3>
 * <ol>
 *   <li>连接表渲染出行；</li>
 *   <li>整页无横向溢出：`documentElement.scrollWidth ≤ clientWidth + 1`；</li>
 *   <li>表格不越界：无横向溢出，或滚动到底后**所有可见单元格右缘 ≤ 视口**；</li>
 *   <li>点首行打开抽屉，抽屉矩形四边在视口内；</li>
 *   <li>抽屉内可点控件 ≥3，且**全部命中测试落在自身**（中间档最易被侧栏/浮层遮挡）；</li>
 *   <li>页头高度预算：≤ {@link HEADER_BUDGET}px（用户要求「缩减上半部分描述信息高度」）；</li>
 *   <li>超宽屏（≥1920）：内容区铺满视口、表格最大列 ≤45%（2026-11-26 用户实拍两侧空白）。</li>
 * </ol>
 *
 * 前置：npm run build；Chrome --remote-debugging-port=9333。
 * 用法：npm run verify:breakpoints
 */
import process from 'node:process';
import { spawn } from 'node:child_process';
import { setTimeout as sleep } from 'node:timers/promises';

const CDP_HOST = process.env.CDP_HOST || '127.0.0.1';
const CDP_PORT = Number(process.env.CDP_PORT || 9333);
import { previewPort } from './previewPort.mjs';

const PREVIEW_PORT = previewPort();
const BASE = `http://${CDP_HOST}:${PREVIEW_PORT}/index.html`;
const ROUTES = ['connections', 'resource-locator', 'platform-links', 'sources', 'config-center', 'mcp'];
/** 定点复验：BP_ONLY=resource-locator@1440（或 route 前缀），与 PREVIEW_PORT 同款只读开关。 */
const BP_ONLY = (process.env.BP_ONLY || '').trim();
const SIZES = [
  { w: 390, h: 844, name: '390' },
  { w: 768, h: 1024, name: '768' },
  { w: 1024, h: 768, name: '1024' },
  { w: 1440, h: 900, name: '1440' },
  // 2026-11-26 用户 2K/4K 主屏实拍「两侧大片空白」：内容区必须铺满，且表格不能把
  // 多余宽度全塞给第一个内容列（2560 下曾出现 1431px 的连接名列）。
  { w: 1920, h: 1080, name: '1920' },
  { w: 2560, h: 1440, name: '2560' },
];
const FILL_MIN = 1680;
/** 页头预算：单行页头实测 52px；留 12px 余量（含分隔线/安全区），超了就是又加回了说明带。 */
const HEADER_BUDGET = 64;

const page = await (await fetch(`http://${CDP_HOST}:${CDP_PORT}/json/new?about:blank`, { method: 'PUT' })).json();
if (!page) {
  console.error('GATE: SETUP — CDP 上没有可用页面（Chrome 需 --remote-debugging-port=9333）');
  process.exit(2);
}
const preview = spawn(process.execPath, ['scripts/flat-preview.mjs', String(PREVIEW_PORT)], { stdio: 'ignore' });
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

await send('Runtime.enable');
await send('Page.enable');
await send('Emulation.setDeviceMetricsOverride', { width: 390, height: 844, deviceScaleFactor: 1, mobile: false });
// 2026-12-01：登录态必须在**任何页面脚本执行前**就位。旧顺序是先 navigate 再
// setItem——首屏（及随后每次 navigate 的 hydration 前 1.2s）都是未登录态，
// 于是 headerH=n/a / panelRight=null 满屏，门禁自身在量一个空壳。
// 用法：先导航到 about:blank 同源页写入 token，再进目标路由。
await send('Page.navigate', { url: `${BASE}?bp=boot` });
await sleep(400);
await evalJs(`localStorage.setItem('quote-hub-admin-auth', JSON.stringify({ state: { token: 'bp-check' }, version: 0 }))`);
await evalJs(`localStorage.setItem('infra.console.prefs.v1', JSON.stringify({ state: { theme: 'light' }, version: 1 }))`);
await send('Page.reload', { ignoreCache: true });
await sleep(1500);

console.log('=== 断点矩阵：六页 × 390/768/1024/1440/1920/2560 ===');

for (const route of ROUTES) {
for (const size of SIZES) {
  const tag = `${route}@${size.name}`;
  if (BP_ONLY && !tag.startsWith(BP_ONLY)) continue;
  await send('Emulation.setDeviceMetricsOverride', { width: size.w, height: size.h, deviceScaleFactor: 1, mobile: false });
  await send('Page.navigate', { url: `${BASE}?bp=${route}-${size.name}-${Date.now()}#/${route}` });

  let rows = 0;
  for (let i = 0; i < 40; i += 1) {
    await sleep(250);
    rows = Number(await evalJs(`document.querySelectorAll('tbody tr.ant-table-row').length`) || 0);
    if (rows > 0) break;
  }
  const contentLen = Number(await evalJs(`((document.querySelector('.infra-console-body') || document.body).innerText || '').trim().length`) || 0);
  const hasTableBox = Boolean(await evalJs(`!!document.querySelector('.ant-table-content, .ant-table-body')`));
  record(`${tag} 页面渲染内容`, contentLen > 40, `len=${contentLen} rows=${rows} table=${hasTableBox}`);

  const base = await evalJs(`(() => {
    const doc = document.documentElement;
    // 壳层页头真实类名是 .page-masthead；不要用裸 header（会命中页面卡片的 header，
    // 实测 67/89/79px 全是错对象——记忆里的「Unscoped element selectors leak」）
    const header = document.querySelector('.page-masthead');
    const headerRect = header ? header.getBoundingClientRect() : null;
    const box = document.querySelector('.ant-table-content, .ant-table-body');
    const panel = document.querySelector('.page-panel');
    const panelRect = panel ? panel.getBoundingClientRect() : null;
    const ths = [...document.querySelectorAll('thead th')]
      .filter((th) => th.getClientRects().length)
      .map((th) => th.getBoundingClientRect().width);
    const thTotal = ths.reduce((a, b) => a + b, 0);
    return {
      docOverflow: doc.scrollWidth - doc.clientWidth,
      headerH: headerRect ? Math.round(headerRect.height) : null,
      hasTable: Boolean(box),
      tableOverflow: box ? box.scrollWidth - box.clientWidth : null,
      vw: window.innerWidth,
      panelRight: panelRect ? Math.round(panelRect.right) : null,
      panelLeft: panelRect ? Math.round(panelRect.left) : null,
      maxColShare: thTotal > 0 ? Math.round((Math.max(...ths) / thTotal) * 100) : null,
    };
  })()`);
  record(`${tag} 整页无横向溢出`, Boolean(base) && base.docOverflow <= 1, `docOverflow=${base?.docOverflow}`);
  record(`${tag} 页头高度 ≤ ${HEADER_BUDGET}px`,
    base?.headerH !== null && base?.headerH !== undefined && base.headerH <= HEADER_BUDGET,
    `headerH=${base?.headerH ?? 'n/a'}`);
  const declaredScrollX = await evalJs(`(() => {
    const t = document.querySelector('[data-console-table] .ant-table-content');
    if (!t) return false;
    return t.scrollWidth > t.clientWidth + 16;
  })()`);
  if (size.w >= 1024 && base?.hasTable && !declaredScrollX) {
    // 2026-11-26：1024 起表格必须整表可见（641–1439 收列后实测 0–5px，只剩滚动条槽）。
    // 2026-12-01：有 scroll.x 的表（来源 916、实例 936）按「表内横滚」设计，归下面的滚动可达判据
    // 管，不再用整表可见口径量——两种设计共存，不用同一把尺。
    record(`${tag} 表格整表可见（横向溢出 ≤16px）`,
      base.tableOverflow !== null && base.tableOverflow <= 16,
      `tableOverflow=${base?.tableOverflow}`);
  }
  if (size.w >= FILL_MIN) {
    // 内容区右缘要贴到视口（只留 .page-panel 的 24px 内衬）；左侧从侧栏后开始。
    record(`${tag} 内容区铺满（无左右空白带）`,
      base?.panelRight !== null && base.panelRight >= base.vw - 32,
      `panelRight=${base?.panelRight} vw=${base?.vw}`);
    if (base?.hasTable) {
      // 列宽不得超过表宽 45%（antd 会把多余宽度全给第一个内容列）。
      record(`${tag} 表格列不独吞（最大列 ≤45%）`,
        base?.maxColShare !== null && base.maxColShare <= 45,
        `maxColShare=${base?.maxColShare}%`);
    }
  }

  // 2026-12-01：来源目录已迁入统一表格引擎（antd table）。原「自绘同网格 ≤1px」断言随之改为
  // 「引擎表头与首行同列数、同一 x 基准、表头单行」——这是执行该断言的原意（表头不错位）。
  if (route === 'sources') {
    // 2026-12-01：表声明 scroll.x 时 thead/tbody 落在两张 table 里（antd 分层），
    // 逐 cell 左缘无法跨表比较——对齐依据是两张 table 的 colgroup 宽度矩阵一致 + 表头单行。
    const grid = await evalJs(`(() => {
      const t = document.querySelector('[data-console-table="sources|directory"]');
      if (!t) return null;
      // 2026-12-03：不能拿 colgroup 声明宽对比实际 th 宽——antd 在容器宽于 scroll.x
      // 时会把余量摊到各列（1024 实测声明 880 / 实排 891），那是正常拉伸不是错位。
      // 判据改为「表头 th 与首行 td 的 x 基准逐列一致」（同一坐标系的可视位置）。
      const ths = [...t.querySelectorAll('thead th')];
      const row = t.querySelector('tbody tr.ant-table-row');
      const tds = row ? [...row.children].filter((x) => x.getBoundingClientRect().width > 1) : [];
      const headRow = t.querySelector('thead tr');
      const headH = headRow ? Math.round(headRow.getBoundingClientRect().height) : 0;
      const tl = ths.map((x) => Math.round(x.getBoundingClientRect().left * 10) / 10);
      const rl = tds.map((x) => Math.round(x.getBoundingClientRect().left * 10) / 10);
      return {
        cols: ths.length,
        rowCells: tds.length,
        headH,
        worst: tl.length === rl.length && tl.length > 0
          ? Math.max(...tl.map((l, i) => Math.abs(l - rl[i]))) : 999,
      };
    })()`);
    // 390 卡片模式表头按设计隐藏（headH=0）——没有表头可比，跳过该判据。
    const cardMode = grid && grid.headH === 0;
    record(`${tag} 目录表头与首行同列同基准（≤1px，表头单行）`,
      Boolean(grid) && (cardMode || (grid.cols > 0 && grid.worst <= 1 && grid.headH <= 44)),
      cardMode ? '卡片模式（窄屏无表头，跳过）' : JSON.stringify(grid));
  }
  if (base?.hasTable) {
    /*
     * 判据分两种形态，不能一把尺子量：
     *  - 无横向溢出：所有单元格必须完整在视口内（left≥-1 且 right≤vw+1）；
     *  - 有横向溢出：滚到最右后**只判右缘**（左侧列滚出视口是横滚的正常行为，不是越界），
     *    并补一条负控——滚回起点后不得有左越界，证明滚动方向真实、不是量错对象。
     * 2026-11-25 首版把 left<0 也算越界，768 档因此假红 22 格（实测 maxRight 仍在视口内）。
     */
    const scrollInfo = await evalJs(`(() => {
      const b = document.querySelector('.ant-table-content, .ant-table-body');
      if (!b) return null;
      return { overflow: b.scrollWidth > b.clientWidth + 2, scrollMax: b.scrollWidth - b.clientWidth };
    })()`);
    const measure = async () => evalJs(`(() => {
      const list = [...document.querySelectorAll('tbody tr.ant-table-row td')]
        .filter((td) => { const r = td.getBoundingClientRect(); return r.width > 20 && r.height > 10; })
        .map((td) => td.getBoundingClientRect());
      if (!list.length) return null;
      const vw = window.innerWidth;
      return {
        total: list.length,
        rightOutside: list.filter((r) => r.right > vw + 1).length,
        leftOutside: list.filter((r) => r.left < -1).length,
        maxRight: Math.round(Math.max(...list.map((r) => r.right))),
        minLeft: Math.round(Math.min(...list.map((r) => r.left))),
        vw,
      };
    })()`);

    if (scrollInfo?.overflow) {
      await evalJs(`(() => { const b = document.querySelector('.ant-table-content, .ant-table-body'); b.scrollLeft = b.scrollWidth; return true; })()`);
      await sleep(300);
      const atEnd = await measure();
      record(`${tag} 横向溢出时滚到末尾无右越界`,
        Boolean(atEnd) && atEnd.rightOutside === 0,
        atEnd ? `右越界 ${atEnd.rightOutside}/${atEnd.total} maxRight=${atEnd.maxRight} vw=${atEnd.vw} scrollMax=${scrollInfo.scrollMax}` : '无单元格');
      await evalJs(`(() => { const b = document.querySelector('.ant-table-content, .ant-table-body'); b.scrollLeft = 0; return true; })()`);
      await sleep(300);
      const atStart = await measure();
      record(`${tag} 负控：滚回起点无左越界`,
        Boolean(atStart) && atStart.leftOutside === 0,
        atStart ? `左越界 ${atStart.leftOutside}/${atStart.total} minLeft=${atStart.minLeft}` : '无单元格');
    } else {
      const plain = await measure();
      record(`${tag} 无横向溢出时单元格完整在视口内`,
        Boolean(plain) && plain.rightOutside === 0 && plain.leftOutside === 0,
        plain ? `右越界 ${plain.rightOutside} 左越界 ${plain.leftOutside}/${plain.total}` : '无单元格');
    }
  }

  // 点首行开抽屉（取最宽可见单元格中心）。
  // 配置中心的首行是组头行（colSpan 整行，点它只折叠不打开抽屉）——优先取数据行，
  // 否则「最宽的 td」永远落在组头上，抽屉判据恒红（2026-12-02 实测）。
  const cell = await evalJs(`(() => {
    const row = document.querySelector('tr.config-center-data-row')
      // 只挑「带行抽屉语义」的表：MCP 总览新增的接入面矩阵（mcp|surfaces）也是
      // tbody.ant-table-row，但它是纯展示表，点行本就不开抽屉——全局首行会先命中它，
      // 让「点首行开抽屉」在 mcp 六档恒红（2026-12-02 实测）。
      || document.querySelector('[data-console-table]:not([data-console-table="mcp|surfaces"]) tbody tr.ant-table-row');
    if (!row) return null;
    const rects = [...row.querySelectorAll('td')].map((td) => td.getBoundingClientRect()).filter((r) => r.width > 20);
    if (!rects.length) return null;
    const r = rects.reduce((a, b) => (b.width > a.width ? b : a));
    return { x: Math.round(r.x + Math.min(40, r.width / 2)), y: Math.round(r.y + r.height / 2) };
  })()`);
  let drawer = null;
  if (cell) {
    for (const type of ['mousePressed', 'mouseReleased']) {
      await send('Input.dispatchMouseEvent', { type, x: cell.x, y: cell.y, button: 'left', clickCount: 1 });
    }
    // 必须等滑入动画结束再量：`.ant-drawer-body` 出现宽度 >50 的第一帧是动画起点，
    // 此时左缘还在视口右侧一整屏（实测 l=390/768/1024 = vw，被误报成「抽屉出视口」）。
    // 判据用「几何连续两次相同」——固定 sleep 会随机器快慢时红时绿。
    let previous = null;
    let stable = 0;
    for (let i = 0; i < 40; i += 1) {
      await sleep(120);
      const current = await evalJs(`(() => {
        const el = document.querySelector('.ant-drawer-body');
        if (!el) return null;
        const r = el.getBoundingClientRect();
        return r.width > 50 ? { l: Math.round(r.left), t: Math.round(r.top), r: Math.round(r.right), b: Math.round(r.bottom), vw: innerWidth, vh: innerHeight } : null;
      })()`);
      if (!current) { previous = null; stable = 0; continue; }
      const key = `${current.l},${current.t},${current.r},${current.b}`;
      if (key === previous) {
        stable += 1;
        if (stable >= 2) { drawer = current; break; }
      } else {
        stable = 0;
        previous = key;
      }
      drawer = current;
    }
  }
  // 2026-12-01：来源目录的「展开」是右侧常驻契约面板（.sources-contract），并非 antd Drawer——
  // 原「点首行打开抽屉」在本路由上永远量到空。改为「点行后右侧面板出现该行身份」，
  // 其余路由仍是抽屉口径（原判据不动）。
  if (rows > 0) {
    if (route === 'sources') {
      const panel = await evalJs(`(() => {
        const as = document.querySelector('.sources-contract');
        if (!as) return null;
        const r = as.getBoundingClientRect();
        if (r.width < 50) return null;
        const t = (as.innerText || '').trim();
        return { l: Math.round(r.left), t: Math.round(r.top), r: Math.round(r.right), b: Math.round(r.bottom),
                 vw: innerWidth, vh: innerHeight, textLen: t.length };
      })()`);
      record(`${tag} 点首行展示右侧契约面板`, Boolean(panel && panel.textLen > 10), JSON.stringify(panel));
      if (panel) {
        // 常驻侧栏：内容天然长于视口（sticky 跟随），不做「底边在视口内」判据——
        // 那会把「内容长」误判成「面板出界」。守的是横向边界与可用宽度。
        record(`${tag} 契约面板在视口右缘内且可读（宽 ≥320）`,
          panel.l >= -1 && panel.r <= panel.vw + 1 && (panel.r - panel.l) >= 320,
          `l=${panel.l} r=${panel.r} w=${panel.r - panel.l} vp=${panel.vw}x${panel.vh} textLen=${panel.textLen}`);
      }
    } else if (!cell) {
      // 无可点主表行（如 MCP 总览：只有接入面矩阵这类纯展示表）——本页没有行抽屉语义，
      // 判据不适用。此前因接入面表格恰好带 ant-table-row 而误绿过（2026-12-02）。
      record(`${tag} 无行抽屉语义（纯展示表）`, true, '无可点主表行，跳过抽屉判据');
    } else {
      record(`${tag} 点首行打开抽屉`, Boolean(drawer), drawer ? `rect=${drawer.l},${drawer.t}→${drawer.r},${drawer.b}` : '未打开');
    }
  }
  if (drawer) {
    // 抽屉滑入完成 ≠ 内容就绪：配置中心/来源明细的正文是异步加载（先骨架后正文），
    // 在骨架帧统计按钮会得到 0，误报「视口内控件 0/0」。等内容里出现可交互控件再量。
    for (let i = 0; i < 25; i += 1) {
      const ready = await evalJs(`(() => [...document.querySelectorAll('.ant-drawer-open button, .ant-drawer-open [role=button]')]
        .some((b) => ((b.innerText || '').trim().length > 0)))()`);
      if (ready === true) break;
      await sleep(160);
    }
    record(`${tag} 抽屉四边在视口内`,
      drawer.l >= -1 && drawer.t >= -1 && drawer.r <= drawer.vw + 1 && drawer.b <= drawer.vh + 1,
      `l=${drawer.l} t=${drawer.t} r=${drawer.r} b=${drawer.b} vp=${drawer.vw}x${drawer.vh}`);

    const controls = await evalJs(`(() => {
      // 统计根取整个抽屉（.ant-drawer-open）：antd 6 已无 .ant-drawer-content 这层；
      // 配置原文抽屉的工具栏（复制路径/校验/下载/复制全文）在 header 与列表头，
      // 只数 .ant-drawer-body 会得到 0（2026-12-02 实测误报 0/0）。
      const root = document.querySelector('.ant-drawer-open') || document.querySelector('.ant-drawer');
      if (!root) return [];
      // 被滚动容器裁掉一半的控件不算「可见」：抽屉 body 是 overflow:auto，1024×768/1920×1080
      // 这类高度下最后一个按钮会跨过 body 下缘被裁成半截（实测 1920×1080 的「查找连接」）。
      // 这不是遮挡缺陷，是滚动区的正常截断；把它排除，才只抓「完整可见却点不到」。
      const clippedByScroll = (el, r) => {
        let n = el.parentElement;
        while (n && n !== document.body) {
          const s = getComputedStyle(n);
          if (/(auto|scroll|hidden)/.test(s.overflowY) || /(auto|scroll|hidden)/.test(s.overflowX)) {
            const b = n.getBoundingClientRect();
            if (r.bottom > b.bottom + 0.5 || r.top < b.top - 0.5 || r.right > b.right + 0.5 || r.left < b.left - 0.5) return true;
          }
          n = n.parentElement;
        }
        return false;
      };
      return [...root.querySelectorAll('button, [role=button], .ant-collapse-header')]
        .filter((b) => b.getClientRects().length && ((b.innerText || '').trim().length > 0))
        .map((b) => {
          const r = b.getBoundingClientRect();
          // 只把**完整在视口内**的控件纳入「必须点得到」：抽屉可滚动，底部控件本就
          // 需滚动才可见；只露出一角的按钮取证点会落到视口外（实测 y=764/768 假红）。
          const fullyVisible = r.top >= -1 && r.bottom <= innerHeight + 1
            && r.left >= -1 && r.right <= innerWidth + 1
            && !clippedByScroll(b, r);
          const hit = fullyVisible ? document.elementFromPoint(r.x + r.width / 2, r.y + r.height / 2) : null;
          // 禁用控件（antd disabled 按钮 pointer-events:none，外面还有 tooltip 包裹 span）
          // 点击本来就落在最近的包裹层上——这是**有意的禁用**，不是遮挡。判据改为
          // 「命中点在控件本身或其包裹层内」，只对禁用控件放宽；可点控件仍须命中自身。
          const disabled = Boolean(b.disabled) || b.getAttribute('aria-disabled') === 'true'
            || b.closest('.ant-btn-disabled, [aria-disabled="true"]') != null;
          const wrapper = b.closest('.connection-quick-action-guard') || b.parentElement;
          const hitSelf = Boolean(hit) && (hit === b || b.contains(hit)
            || (disabled && wrapper != null && (hit === wrapper || wrapper.contains(hit))));
          return {
            text: (b.innerText || '').trim().replace(/\\s+/g, ' ').slice(0, 12),
            fullyVisible,
            disabled,
            hitSelf,
          };
        });
    })()`);
    const list = Array.isArray(controls) ? controls : [];
    const visibleList = list.filter((c) => c.fullyVisible);
    const bad = visibleList.filter((c) => !c.hitSelf);
    record(`${tag} 抽屉视口内控件 ≥3 且全部可命中`, visibleList.length >= 3 && bad.length === 0,
      bad.length ? JSON.stringify(bad.slice(0, 3)) : `${visibleList.length}/${visibleList.length}（共 ${list.length}，滚动区外不计）`);
    await evalJs(`(() => { const btn = document.querySelector('.ant-drawer-close'); if (btn) btn.click(); return true; })()`);
    await sleep(400);
  }
}
}

const failed = results.filter((r) => !r.ok);
console.log(`\n=== 汇总：${results.length - failed.length}/${results.length} 通过 ===`);
preview.kill();
if (failed.length) {
  failed.forEach((r) => console.log(`  - ${r.name}`));
  process.exitCode = 1;
}
ws.close();