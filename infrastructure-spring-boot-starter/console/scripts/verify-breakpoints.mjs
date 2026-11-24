#!/usr/bin/env node
/**
 * 断点矩阵：390 / 768 / 1024 / 1440 四档布局可达性（2026-11-25）。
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
 *   <li>页头高度预算：≤ {@link HEADER_BUDGET}px（用户要求「缩减上半部分描述信息高度」）。</li>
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
const PREVIEW_PORT = Number(process.env.PREVIEW_PORT || 8892);
const BASE = `http://${CDP_HOST}:${PREVIEW_PORT}/index.html`;
const SIZES = [
  { w: 390, h: 844, name: '390' },
  { w: 768, h: 1024, name: '768' },
  { w: 1024, h: 768, name: '1024' },
  { w: 1440, h: 900, name: '1440' },
];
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
await send('Page.navigate', { url: `${BASE}?bp=0#/connections` });
await sleep(1200);
await evalJs(`localStorage.setItem('quote-hub-admin-auth', JSON.stringify({ state: { token: 'bp-check' }, version: 0 }))`);

console.log('=== 断点矩阵：连接页表格 / 抽屉 / 页头 ===');

for (const size of SIZES) {
  await send('Emulation.setDeviceMetricsOverride', { width: size.w, height: size.h, deviceScaleFactor: 1, mobile: false });
  await send('Page.navigate', { url: `${BASE}?bp=${size.name}-${Date.now()}#/connections` });

  let rows = 0;
  for (let i = 0; i < 40; i += 1) {
    await sleep(250);
    rows = Number(await evalJs(`document.querySelectorAll('tbody tr.ant-table-row').length`) || 0);
    if (rows > 0) break;
  }
  record(`${size.name} 渲染出行`, rows > 0, `rows=${rows}`);

  const base = await evalJs(`(() => {
    const doc = document.documentElement;
    const header = document.querySelector('.admin-header, .infra-console-header, header');
    const headerRect = header ? header.getBoundingClientRect() : null;
    const box = document.querySelector('.ant-table-content, .ant-table-body');
    return {
      docOverflow: doc.scrollWidth - doc.clientWidth,
      headerH: headerRect ? Math.round(headerRect.height) : null,
      hasTable: Boolean(box),
      vw: window.innerWidth,
    };
  })()`);
  record(`${size.name} 整页无横向溢出`, Boolean(base) && base.docOverflow <= 1, `docOverflow=${base?.docOverflow}`);
  record(`${size.name} 页头高度 ≤ ${HEADER_BUDGET}px`,
    base?.headerH !== null && base?.headerH !== undefined && base.headerH <= HEADER_BUDGET,
    `headerH=${base?.headerH ?? 'n/a'}`);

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
      record(`${size.name} 横向溢出时滚到末尾无右越界`,
        Boolean(atEnd) && atEnd.rightOutside === 0,
        atEnd ? `右越界 ${atEnd.rightOutside}/${atEnd.total} maxRight=${atEnd.maxRight} vw=${atEnd.vw} scrollMax=${scrollInfo.scrollMax}` : '无单元格');
      await evalJs(`(() => { const b = document.querySelector('.ant-table-content, .ant-table-body'); b.scrollLeft = 0; return true; })()`);
      await sleep(300);
      const atStart = await measure();
      record(`${size.name} 负控：滚回起点无左越界`,
        Boolean(atStart) && atStart.leftOutside === 0,
        atStart ? `左越界 ${atStart.leftOutside}/${atStart.total} minLeft=${atStart.minLeft}` : '无单元格');
    } else {
      const plain = await measure();
      record(`${size.name} 无横向溢出时单元格完整在视口内`,
        Boolean(plain) && plain.rightOutside === 0 && plain.leftOutside === 0,
        plain ? `右越界 ${plain.rightOutside} 左越界 ${plain.leftOutside}/${plain.total}` : '无单元格');
    }
  }

  // 点首行开抽屉（取最宽可见单元格中心）
  const cell = await evalJs(`(() => {
    const row = document.querySelector('tbody tr.ant-table-row');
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
    for (let i = 0; i < 25; i += 1) {
      await sleep(200);
      drawer = await evalJs(`(() => {
        const el = document.querySelector('.ant-drawer-body');
        if (!el) return null;
        const r = el.getBoundingClientRect();
        return r.width > 50 ? { l: Math.round(r.left), t: Math.round(r.top), r: Math.round(r.right), b: Math.round(r.bottom), vw: innerWidth, vh: innerHeight } : null;
      })()`);
      if (drawer) break;
    }
  }
  record(`${size.name} 点首行打开抽屉`, Boolean(drawer), drawer ? `rect=${drawer.l},${drawer.t}→${drawer.r},${drawer.b}` : '未打开');
  if (drawer) {
    record(`${size.name} 抽屉四边在视口内`,
      drawer.l >= -1 && drawer.t >= -1 && drawer.r <= drawer.vw + 1 && drawer.b <= drawer.vh + 1,
      `l=${drawer.l} t=${drawer.t} r=${drawer.r} b=${drawer.b} vp=${drawer.vw}x${drawer.vh}`);

    const controls = await evalJs(`(() => {
      const root = document.querySelector('.ant-drawer-body');
      if (!root) return [];
      return [...root.querySelectorAll('button, [role=button], .ant-collapse-header')]
        .filter((b) => b.getClientRects().length && ((b.innerText || '').trim().length > 0))
        .map((b) => {
          const r = b.getBoundingClientRect();
          const hit = document.elementFromPoint(r.x + r.width / 2, r.y + r.height / 2);
          return {
            text: (b.innerText || '').trim().replace(/\\s+/g, ' ').slice(0, 12),
            hitSelf: Boolean(hit) && (hit === b || b.contains(hit)),
            inViewport: r.left >= -1 && r.right <= innerWidth + 1 && r.bottom <= innerHeight + 1,
          };
        });
    })()`);
    const list = Array.isArray(controls) ? controls : [];
    const bad = list.filter((c) => !c.hitSelf || !c.inViewport);
    record(`${size.name} 抽屉控件 ≥3 且全部可命中`, list.length >= 3 && bad.length === 0,
      bad.length ? JSON.stringify(bad.slice(0, 3)) : `${list.length}/${list.length}`);
    await evalJs(`(() => { const btn = document.querySelector('.ant-drawer-close'); if (btn) btn.click(); return true; })()`);
    await sleep(400);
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