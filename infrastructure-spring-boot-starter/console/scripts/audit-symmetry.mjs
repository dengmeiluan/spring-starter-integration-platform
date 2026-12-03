#!/usr/bin/env node
/**
 * 对称/平铺审计器(2026-11-22 波15,用户令「大量元素交互视觉不对齐对称/平铺后不对齐/
 * 严重违反微信扁平化高级布局视觉设计/解决所有隐藏 Bug」)。
 *
 * <p>为什么另起一台:audit-alignment.mjs 六不变量全是「行内对齐族」(控件中心/值基线/
 * 行高簇/列左缘/chip 高/标题左缘),对「平铺族」病——同类卡片不等宽、表头/数据行 grid
 * 模板失同步、容器左右 padding 不对称、同组交互控件高度混档、垂直节奏参差——全盲。
 * 本脚本补六条对称/平铺不变量,与 alignment 互补进同一门禁族。
 *
 * <p>六不变量(⑦~⑫,沿 alignment 编号顺延):
 * ⑦同类名兄弟 grid 模板逐字一致(表头行 vs 数据行分写两处模板,漏同步=列错位,
 *   W-F11 sources 第 7 轨两处同步即此类——同类名兄弟=同一列表结构,必须同轨);
 * ⑧同类名兄弟卡片等宽(宽度差>1px=平铺参差;grid 自动等宽,flex 平铺病在此显形);
 * ⑨主内容容器水平 padding 对称(|pl-pr|>1px;微信扁平化的框感=左右等边);
 * ⑩同容器交互控件高度同构(工具行/面板头内 button 高度差>2px=混排两种形态钮);
 * ⑪同容器同类子元素垂直节奏(相邻 gap 各段差>2px;首尾 gap 特有的 margin 折叠
 *   不在测内——只比「第2个top-第1个bottom」与「第3个top-第2个bottom」的差);
 * ⑫同类名兄弟卡片左右缘对齐(左缘差或右缘差>1px;与⑧互补:⑧测宽⑫测位)。
 *
 * <p>自包含:自起 flat-preview(8899)+headless Chrome(--window-size 必带,判例:无它
 * 默认 764px 视口,手柄/折叠按设计不渲染=假红),跑完 SIGKILL 回收(verify-pages-render
 * :76 范式)。退出码 1=有超差(可进 CI)。
 */
import { spawn, execFileSync } from 'node:child_process';
import { existsSync, mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

import { previewPort } from './previewPort.mjs';

const PORT = previewPort();
const CDP = 9337;
const BASE = `http://127.0.0.1:${PORT}/index.html`;
const TOL = { gridTemplate: 0.5, cardWidth: 1, padSym: 1, ctlHeight: 2, rhythm: 2, edgeAlign: 1 };
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

// —— 自起 preview ——
/* 自起实例必须显式传端口：不带参会让它落到默认值上，与用户手开的预览站撞车。 */
const preview = spawn(process.execPath, ["scripts/flat-preview.mjs", String(PORT)], {

  cwd: process.cwd(), stdio: 'ignore', detached: false,
});
await sleep(2500);

// —— 自起 headless Chrome ——
const chromePath = [
  process.env.CHROME_PATH,
  'C:/Program Files/Google/Chrome/Application/chrome.exe',
].filter(Boolean).find((p) => existsSync(p));
if (!chromePath) { preview.kill(); throw new Error('chrome.exe 未找到'); }
const udd = mkdtempSync(join(tmpdir(), 'sym-audit-'));
const chrome = spawn(chromePath, [
  '--headless=new', `--remote-debugging-port=${CDP}`, `--user-data-dir=${udd}`,
  '--window-size=1920,1080', '--no-first-run', '--no-default-browser-check', 'about:blank',
], { stdio: 'ignore' });
await sleep(1800);

const cleanup = () => {
  try { chrome.kill(); } catch {}
  try { execFileSync('taskkill', ['/PID', String(preview.pid), '/T', '/F'], { stdio: 'ignore' }); } catch {}
  try { rmSync(udd, { recursive: true, force: true }); } catch {}
  try { preview.kill('SIGKILL'); } catch {}
};
process.on('exit', cleanup);

// —— CDP 通道 ——
let seq = 0; const pending = new Map();
const list = await fetch(`http://127.0.0.1:${CDP}/json/list`).then((r) => r.json());
const page = list.find((t) => t.type === 'page');
const ws = new WebSocket(page.webSocketDebuggerUrl);
await new Promise((r) => (ws.onopen = r));
ws.onmessage = (d) => {
  const m = JSON.parse(d.data);
  if (pending.has(m.id)) { pending.get(m.id)(m); pending.delete(m.id); }
};
const send = (method, params = {}) => new Promise((res) => {
  const id = ++seq; pending.set(id, res); ws.send(JSON.stringify({ id, method, params }));
});
const evalJs = async (expr) => {
  const r = await send('Runtime.evaluate', { expression: expr, returnByValue: true });
  return r.result?.result?.value;
};
const goto = async (hash) => {
  await send('Page.navigate', { url: `${BASE}?sym=${Date.now()}${hash}` });
  await sleep(2400);
};

/** 对称/平铺量测核(⑦~⑫)。 */
const MEASURE = `(() => {
  const vis = (el) => { const r = el.getBoundingClientRect(); return r.width > 0 && r.height > 0 && r.bottom > 0 && r.top < innerHeight; };
  const rect = (el) => { const r = el.getBoundingClientRect(); return { x: +r.x.toFixed(1), y: +r.y.toFixed(1), w: +r.width.toFixed(1), h: +r.height.toFixed(1), r: +r.right.toFixed(1) }; };
  const inTable = (el) => !!el.closest('tr, .ant-table-cell, [role="cell"], [role="row"]');
  const out = { grids: [], cards: [], pads: [], ctls: [], rhythms: [], edges: [] };

  // ⑦ 同类名兄弟 grid 模板逐字一致(computed 已解析为 px,列数相同即比串)
  const grids = [...document.querySelectorAll('div')].filter((el) => vis(el) && getComputedStyle(el).display === 'grid');
  const byParent = new Map();
  for (const g of grids) { const p = g.parentElement; if (!byParent.has(p)) byParent.set(p, []); byParent.get(p).push(g); }
  for (const [p, gs] of byParent) {
    if (gs.length < 2) continue;
    const key = (el) => (el.className || '').toString();
    const byCls = new Map();
    for (const g of gs) { const k = key(g); if (!byCls.has(k)) byCls.set(k, []); byCls.get(k).push(g); }
    for (const [k, arr] of byCls) {
      if (arr.length < 2) continue;
      const t0 = getComputedStyle(arr[0]).gridTemplateColumns;
      for (let i = 1; i < arr.length; i++) {
        const ti = getComputedStyle(arr[i]).gridTemplateColumns;
        if (t0 !== ti) { out.grids.push({ cls: k.slice(0, 48), n: arr.length, a: t0.slice(0, 90), b: ti.slice(0, 90) }); break; }
      }
    }
  }

  // ⑧+⑫ 同类名兄弟卡片等宽+左右缘(首类名分组,同 parent)
  for (const [p, arr] of byParent) {
    const byCls = new Map();
    for (const ch of [...p.children].filter(vis)) {
      const k = (ch.className || '').toString().split(/\\s+/)[0];
      if (!k) continue;
      if (!byCls.has(k)) byCls.set(k, []); byCls.get(k).push({ el: ch, ...rect(ch) });
    }
    for (const [k, arr] of byCls) {
      if (arr.length < 3 || k.includes('head')) continue;
      const ws = arr.map((a) => a.w); const xs = arr.map((a) => a.x); const rs = arr.map((a) => a.r);
      const wSpread = Math.max(...ws) - Math.min(...ws);
      if (wSpread > 0.5) out.cards.push({ cls: k.slice(0, 48), n: arr.length, spread: +wSpread.toFixed(1) });
      const xSpread = Math.max(...xs) - Math.min(...xs); const rSpread = Math.max(...rs) - Math.min(...rs);
      if (Math.max(xSpread, rSpread) > 0.5) out.edges.push({ cls: k.slice(0, 48), n: arr.length, xSpread: +xSpread.toFixed(1), rSpread: +rSpread.toFixed(1) });
    }
  }

  // ⑨ 主内容容器水平 padding 对称(宽度>600 可见容器)
  //    豁免清单=注释在案的设计性不对称(非病;2026-11-22 波15 首跑假阳,判例同
  //    audit-alignment 首跑 10 假阳——审计器判据自身也要被甄别):
  //    · config-center-row-wrap / config-center-group-head:pr=10 是「列头对齐推演」
  //      的服务性补偿(config-center.css:372 注释——行右侧 12px gap+84px 对比钮列,
  //      wrap 层 pr=10 使前三列与列头轨道对齐;行内 .config-center-row 自身 8px 10px 对称)。
  //    · infra-connection-health-band:pl=24(pr=0) 是发丝分隔线缩进
  //      (connections.css:264 --health-band-inset 单源注释)。
  const PAD_SYM_EXEMPT = /^(config-center-row-wrap|config-center-group-head|ant-dropdown-trigger config-center-group-head|infra-connection-health-band|infra-connection-from-banner)(\s|$)/;
  for (const el of [...document.querySelectorAll('div, section, main, aside')]) {
    if (!vis(el)) continue;
    const cls = (el.className || '').toString();
    if (PAD_SYM_EXEMPT.test(cls)) continue;
    const cs = getComputedStyle(el);
    const pl = parseFloat(cs.paddingLeft) || 0, pr = parseFloat(cs.paddingRight) || 0;
    const w = el.getBoundingClientRect().width;
    if (w < 600 || pl + pr < 8) continue;
    const d = Math.abs(pl - pr);
    if (d > 0.5) out.pads.push({ cls: cls.slice(0, 48), pl, pr, delta: +d.toFixed(1) });
  }

  // ⑩ 同容器交互控件高度同构(工具行内 button;表格内排除)
  //    豁免:.config-center-row-diff 行内轻操作钮(border:0 透明 padding:2px 0 的
  //    有意小形态,config-center.css:381)与主控件(antd dropdown)的高度差是
  //    「行级轻操作 vs 主控件」层级语言,非混档病——2026-11-22 波15 首跑 18.2px
  //    甄别为合法(同款语义全站行内轻钮一致);组头两轻钮 6.3px 是真病已修。
  const ctlExempt = (el) => el.closest('.config-center-row-wrap') && el.className.toString().includes('config-center-row-diff');
  const btns = [...document.querySelectorAll('button')].filter((el) => vis(el) && !inTable(el) && !el.className.toString().includes('row-expand-icon') && !ctlExempt(el));
  const byRow = new Map();
  for (const b of btns) {
    const p = b.parentElement; if (!byRow.has(p)) byRow.set(p, []); byRow.get(p).push({ el: b, ...rect(b) });
  }
  for (const [p, arr] of byRow) {
    if (arr.length < 2) continue;
    const row = arr.filter((m) => Math.abs(m.y - arr[0].y) < 40);
    if (row.length < 2) continue;
    const hs = row.map((m) => m.h); const spread = Math.max(...hs) - Math.min(...hs);
    if (spread > 0.5) out.ctls.push({ where: (p.className || 'row').toString().slice(0, 48), n: row.length, spread: +spread.toFixed(1), sample: row.map((m) => (m.el.className || 'btn').toString().slice(0, 24)).slice(0, 4) });
  }

  // ⑪ 同容器同类子元素垂直节奏(相邻 gap 段差)
  for (const container of [...document.querySelectorAll('div')]) {
    if (!vis(container)) continue;
    const byCls = new Map();
    for (const ch of [...container.children].filter(vis)) {
      const k = (ch.className || '').toString().split(/\\s+/)[0];
      if (!k) continue;
      if (!byCls.has(k)) byCls.set(k, []); byCls.get(k).push(rect(ch));
    }
    for (const [k, arr] of byCls) {
      if (arr.length < 3) continue;
      arr.sort((a, b) => a.y - b.y);
      const gaps = [];
      for (let i = 1; i < arr.length; i++) gaps.push(+(arr[i].y - (arr[i - 1].y + arr[i - 1].h)).toFixed(1));
      const spread = Math.max(...gaps) - Math.min(...gaps);
      if (spread > 0.5 && Math.min(...gaps) >= -1) out.rhythms.push({ cls: k.slice(0, 48), n: arr.length, gaps: gaps.slice(0, 6), spread: +spread.toFixed(1) });
    }
  }
  return JSON.stringify(out);
})()`;

const ROUTES = [
  ['connections', '#/connections'],
  ['resources', '#/resources'],
  ['platform-links', '#/platform-links'],
  ['sources', '#/sources'],
  ['config-center', '#/config-center'],
  ['mcp', '#/mcp'],
];
const MCP_TABS = [['mcp-02', '#mcp-tab-tools'], ['mcp-04', '#mcp-tab-keys'], ['mcp-05', '#mcp-tab-audit']];

const findings = [];
const judge = (route, kind, item, tol) => {
  const metric = item.spread !== undefined ? item.spread : item.delta;
  if (metric > tol) findings.push({ route, kind, tol, ...item });
};

try {
  for (const [name, hash] of ROUTES) {
    await goto(hash);
    const stops = name === 'mcp' ? MCP_TABS : [[name, null]];
    for (const [stopName, tabSel] of stops) {
      if (tabSel) { await evalJs(`document.querySelector('${tabSel}')?.click()`); await sleep(800); }
      const m = JSON.parse((await evalJs(MEASURE)) || '{}');
      (m.grids || []).forEach((i) => findings.push({ route: stopName, kind: '兄弟grid模板失同步', tol: TOL.gridTemplate, ...i }));
      (m.cards || []).forEach((i) => judge(stopName, '同类卡片宽度差', i, TOL.cardWidth));
      (m.pads || []).forEach((i) => judge(stopName, '容器水平padding不对称', i, TOL.padSym));
      (m.ctls || []).forEach((i) => judge(stopName, '同组控件高度混档', i, TOL.ctlHeight));
      (m.rhythms || []).forEach((i) => judge(stopName, '垂直节奏段差', i, TOL.rhythm));
      (m.edges || []).forEach((i) => findings.push({
        route: stopName, kind: '同类兄弟左右缘差', tol: TOL.edgeAlign,
        spread: Math.max(i.xSpread, i.rSpread), ...i,
      }));
    }
  }
} finally {
  // —— 输出与回收 ——
  console.log(`\n===== 对称/平铺审计:${findings.length} 项超差 =====`);
  for (const f of findings) {
    const metric = f.spread !== undefined ? f.spread : (f.pl !== undefined ? f.delta : 'sync');
    console.log(`[FAIL] ${f.route} · ${f.kind} ${metric}${f.pl !== undefined ? `px (pl=${f.pl} pr=${f.pr})` : 'px'} > ${f.tol}px · ${f.cls || f.where || ''}${f.a ? ` | [${f.a}] vs [${f.b}]` : ''}${f.gaps ? ` gaps=${f.gaps}` : ''}${JSON.stringify(f.sample || '')}`);
  }
  if (!findings.length) console.log('全部不变量 PASS(六页×六对称不变量,容差内零超差)');
  ws.close(); cleanup();
  process.exit(findings.length ? 1 : 0);
}
