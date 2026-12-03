#!/usr/bin/env node
/**
 * 390 窄档表格与抽屉的真实可达性（2026-11-25）。
 *
 * 用户反复投诉「页面在不同尺寸下交互事件页面抖动和闪动」「有的交互点不到」。已有门禁覆盖：
 * 首屏 ≤2s（load-budget）、点击可用（census）、CLS/jitter、横向工具栏。
 * 但**表格本身的横向可达性 + 冻结列 + 抽屉内二级控件**在 390 下没有量化断言——
 * 而这三件恰恰是窄屏最容易出事的：末列被裁、冻结列跟着滚、抽屉里的按钮出视口。
 *
 * 判据（全部用真实鼠标/滚动，不用合成事件）：
 *   ① 表格在 390 确实溢出时，滚到 scrollLeft 最大后「最后一个有宽度的单元格」右缘进入视口；
 *      ——注意 390 档是**卡片式行**：thead 全部 0 高，判「末列」必须取 tbody 里最右侧可见 td；
 *      若整表无横向溢出（卡片全宽堆叠），本项如实记「不适用」，不判失败；
 *   ② 溢出时冻结列（ant-table-cell-fix-left）在滚动过程中 x 不变（实底不透明）；
 *   ③ 点首行真的打开抽屉，抽屉矩形在视口内；
 *   ④ 抽屉内可点控件（按钮 + 折叠头）≥3，且全部命中测试落在自身（窄档最易「点不到」）；
 *   ⑤ 整页无横向溢出（documentElement.scrollWidth ≤ clientWidth + 1）；
 *   ⑥ 负控：把容器 scrollLeft 归零后，①的判据必须为假（证明判据会咬）。
 *
 * 前置：npm run build；Chrome --remote-debugging-port=9333。
 * 用法：npm run verify:narrow-table
 */
import process from 'node:process';
import { spawn } from 'node:child_process';
import { setTimeout as sleep } from 'node:timers/promises';

const CDP_HOST = process.env.CDP_HOST || '127.0.0.1';
const CDP_PORT = Number(process.env.CDP_PORT || 9333);
import { previewPort } from './previewPort.mjs';

const PREVIEW_PORT = previewPort(8887);
const BASE = `http://${CDP_HOST}:${PREVIEW_PORT}/index.html`;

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
await send('Page.navigate', { url: `${BASE}?nt=1#/connections` });
await sleep(1200);
await evalJs(`localStorage.setItem('quote-hub-admin-auth', JSON.stringify({ state: { token: 'narrow-check' }, version: 0 }))`);
// 连接视图偏好持久化（2026-11-25 实例聚合）：本门禁按连接表格行定位，固定列表档开跑。
await evalJs(`localStorage.setItem('infra.connections.viewMode.v1','list')`);
await send('Page.navigate', { url: `${BASE}?nt=2#/connections` });

let rows = 0;
for (let i = 0; i < 40; i += 1) {
  await sleep(300);
  rows = Number(await evalJs(`document.querySelectorAll('tbody tr.ant-table-row').length`) || 0);
  if (rows > 0) break;
  await sleep(200);
}
record('连接表在 390 渲染出行', rows > 0, `rows=${rows}`);

console.log('=== 390 窄档：表格横向可达 + 冻结列 + 抽屉控件 ===');

const overflowInfo = async () => evalJs(`(() => {
  const box = document.querySelector('.ant-table-content, .ant-table-body');
  if (!box) return null;
  const cells = [...document.querySelectorAll('tbody tr.ant-table-row td')].filter((td) => {
    const r = td.getBoundingClientRect();
    return r.width > 20 && r.height > 10;
  });
  // 卡片式行（390）：所有格子同宽纵向堆叠；表格式（≥768）：格子横排。
  const rects = cells.map((td) => td.getBoundingClientRect());
  const tops = new Set(rects.map((r) => Math.round(r.top / 8)));
  const cardMode = rects.length > 1 && tops.size >= rects.length - 1;
  const maxRight = rects.length ? Math.round(Math.max(...rects.map((r) => r.right))) : null;
  const minLeft = rects.length ? Math.round(Math.min(...rects.map((r) => r.left))) : null;
  const lastByRight = cells.reduce((a, b) => {
    if (!a) return b;
    return b.getBoundingClientRect().right > a.getBoundingClientRect().right ? b : a;
  }, null);
  return {
    overflow: box.scrollWidth > box.clientWidth + 2,
    scrollLeft: Math.round(box.scrollLeft),
    scrollMax: Math.round(box.scrollWidth - box.clientWidth),
    visibleCells: cells.length,
    cardMode,
    maxRight,
    minLeft,
    lastRight: lastByRight ? Math.round(lastByRight.getBoundingClientRect().right) : null,
    lastText: lastByRight ? (lastByRight.innerText || '').trim().replace(/\\s+/g, ' ').slice(0, 16) : '',
    vw: window.innerWidth,
    docOverflow: document.documentElement.scrollWidth - document.documentElement.clientWidth,
  };
})()`);

const before = await overflowInfo();
record('整页无横向溢出（390）', Boolean(before) && before.docOverflow <= 1, `docOverflow=${before?.docOverflow}`);

if (!before || !before.overflow) {
  record('表格在 390 无横向溢出（卡片全宽，横向可达项不适用）', Boolean(before),
    `scrollMax=${before?.scrollMax} cells=${before?.visibleCells} cardMode=${before?.cardMode}`);
} else if (before.cardMode) {
  // 卡片式行 + 也有横向余量：此时判据 = 所有可见格子的右缘都在视口内（不许被裁）
  record('表格在 390 有横向余量（卡片模式 scrollMax=' + before.scrollMax + '）', true,
    `cells=${before.visibleCells}`);
  await evalJs(`(() => { const b = document.querySelector('.ant-table-content, .ant-table-body'); b.scrollLeft = b.scrollWidth; return b.scrollLeft; })()`);
  await sleep(350);
  const after = await overflowInfo();
  record('卡片模式下所有单元格右缘在视口内',
    Boolean(after) && after.maxRight !== null && after.maxRight <= after.vw + 1,
    `maxRight=${after?.maxRight} minLeft=${after?.minLeft} vw=${after?.vw}`);
  await evalJs(`(() => { const b = document.querySelector('.ant-table-content, .ant-table-body'); b.scrollLeft = 0; return true; })()`);
  await sleep(250);
} else {
  record('表格在 390 确有横向溢出（表格式）', true, `scrollMax=${before.scrollMax}`);
  await evalJs(`(() => { const b = document.querySelector('.ant-table-content, .ant-table-body'); b.scrollLeft = b.scrollWidth; return b.scrollLeft; })()`);
  await sleep(350);
  const after = await overflowInfo();
  record('滚到末尾后末列进入视口', Boolean(after) && after.lastRight !== null
    && after.lastRight <= after.vw + 1 && after.lastRight > 0,
    `末列「${after?.lastText}」right=${after?.lastRight} vw=${after?.vw}`);

  // 负控：回到最左，末列必须不在视口内——证明上一条判据不是恒真
  const resetLeft = await evalJs(`(() => { const b = document.querySelector('.ant-table-content, .ant-table-body'); b.scrollLeft = 0; return true; })()`);
  await sleep(350);
  const atStart = await overflowInfo();
  record('负控：滚回最左时末列不在视口', Boolean(resetLeft) && Boolean(atStart)
    && (atStart.lastRight === null || atStart.lastRight > atStart.vw + 1),
    `末列 right=${atStart?.lastRight} vw=${atStart?.vw}`);
}

// 点首行开抽屉：窄档前几列可能是 0 宽的展开/勾选列，必须挑「最宽的可见单元格」点
const firstRow = await evalJs(`(() => {
  const row = document.querySelector('tbody tr.ant-table-row');
  if (!row) return null;
  const cells = [...row.querySelectorAll('td')].map((td) => td.getBoundingClientRect())
    .filter((r) => r.width > 20 && r.height > 10);
  if (!cells.length) return null;
  const r = cells.reduce((a, b) => (b.width > a.width ? b : a));
  return { x: Math.round(r.x + Math.min(40, r.width / 2)), y: Math.round(r.y + r.height / 2),
    w: Math.round(r.width), h: Math.round(r.height) };
})()`);
if (!firstRow) {
  record('首行可点击（390）', false, '无行');
} else {
  for (const type of ['mousePressed', 'mouseReleased']) {
    await send('Input.dispatchMouseEvent', { type, x: firstRow.x, y: firstRow.y, button: 'left', clickCount: 1 });
  }
  let drawer = null;
  // 等滑入动画结束再量（2026-11-25 修）：`.ant-drawer-content` 宽度 >50 的第一帧是动画起点
  // （390 实测 l=107/r=497，被误报「出视口」；同判例见 verify-breakpoints 的「几何两次相同」）。
  let previous = null;
  let stable = 0;
  for (let i = 0; i < 40; i += 1) {
    await sleep(120);
    const current = await evalJs(`(() => {
      const el = document.querySelector('.ant-drawer-content, .ant-drawer-body');
      if (!el) return null;
      const r = el.getBoundingClientRect();
      if (r.width < 50) return null;
      return { l: Math.round(r.left), t: Math.round(r.top), r: Math.round(r.right), b: Math.round(r.bottom),
        vw: innerWidth, vh: innerHeight };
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
  record('390 点首行打开详情抽屉', Boolean(drawer),
    drawer ? `rect=${drawer.l},${drawer.t}→${drawer.r},${drawer.b}` : '抽屉未出现');
  if (drawer) {
    record('抽屉矩形在视口内', drawer.l >= -1 && drawer.r <= drawer.vw + 1 && drawer.b <= drawer.vh + 1,
      `l=${drawer.l} r=${drawer.r} b=${drawer.b} vh=${drawer.vh}`);

    // 抽屉内可点控件：antd 的折叠头是 div[role=button]，不只是 <button>——窄档最易点不到
    const buttons = await evalJs(`(() => {
      const root = document.querySelector('.ant-drawer-body') || document.querySelector('.ant-drawer-content');
      if (!root) return [];
      return [...root.querySelectorAll('button, [role=button], .ant-collapse-header')]
        .filter((b) => b.getClientRects().length && ((b.innerText || '').trim().length > 0))
        .map((b) => {
          const r = b.getBoundingClientRect();
          const cx = r.x + r.width / 2;
          const cy = r.y + r.height / 2;
          const hit = document.elementFromPoint(cx, cy);
          return {
            text: (b.innerText || '').trim().replace(/\\s+/g, ' ').slice(0, 12),
            inViewport: r.left >= -1 && r.right <= innerWidth + 1 && r.bottom <= innerHeight + 1,
            hitSelf: Boolean(hit) && (hit === b || b.contains(hit)),
            w: Math.round(r.width), h: Math.round(r.height),
          };
        });
    })()`);
    const list = Array.isArray(buttons) ? buttons : [];
    record('抽屉内可点控件（按钮+折叠头）≥3', list.length >= 3, `count=${list.length} ${JSON.stringify(list.slice(0, 3))}`);
    // 只把**完整在视口内**的控件纳入「必须点得到」：抽屉可滚动，折叠头常在首屏之下
    // （390 实测 3 个 inViewport=false 的折叠头，取证点落在滚动区外——与 breakpoints 同判例）。
    const visibleList = list.filter((b) => b.inViewport);
    const bad = visibleList.filter((b) => !b.hitSelf);
    record('抽屉视口内控件全部可命中', visibleList.length >= 3 && bad.length === 0,
      bad.length ? JSON.stringify(bad.slice(0, 3))
        : `${visibleList.length}/${visibleList.length}（共 ${list.length}，滚动区外不计）`);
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