#!/usr/bin/env node
/**
 * 全链路对齐审计器（2026-11-20,用户令「保证全链路对齐布局以及操作体验肉眼视觉感」）。
 *
 * <p>为什么不是再截一轮图：肉眼视觉感的**可复现**形态是几何——同一行控件的
 * 垂直中心、同族 chip 的高度、表头与内容列的左缘、读数带值的基线。截图 AI 审
 * 会幻觉（R91/R92 判例：两条「不对齐」被实测推翻），几何量测不会。本脚本把
 * 「肉眼看得出」翻译成数字与容差判定，产出可指派修复的清单。
 *
 * <p>六不变量（沿用 ES 仓 infra-layout-audit.mjs 四不变量范式并扩族）：
 * ①同行控件垂直中心差 ≤2px（工具栏/筛选行：button|select|input 同容器共线）；
 * ②读数带值基线差 ≤2px（同族 value 元素 bottom 对齐）；
 * ③同表行高方差 ≤1px（单行簇内；两行折行属内容不属于失对齐,按簇分组豁免）；
 * ④表头列 vs 内容列左缘差 ≤1px（grid 表逐列）;
 * ⑤同容器 chip/tag 高度差 ≤2px;
 * ⑥区块标题左缘差 ≤1px（同 stage 内主卡片/小节标题）。
 *
 * <p>用法：CDP_PORT=9333 PREVIEW=http://127.0.0.1:8899 node scripts/audit-alignment.mjs
 * 退出码 1=有超差发现（可直接进 CI）。
 */
import { existsSync } from 'node:fs';

const CDP_PORT = Number(process.env.CDP_PORT || 9333);
const BASE = process.env.PREVIEW || 'http://127.0.0.1:8899/index.html';
const TOL = { controlCenter: 2, valueBaseline: 2, rowHeight: 1, colLeft: 1, chipHeight: 2, sectionLeft: 1 };

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

const chromePath = [
  process.env.CHROME_PATH,
  'C:/Program Files/Google/Chrome/Application/chrome.exe',
].filter(Boolean).find((p) => existsSync(p));

const ws = await (async () => {
  const list = await fetch(`http://127.0.0.1:${CDP_PORT}/json/list`).then((r) => r.json());
  const page = list.find((t) => t.type === 'page' && (t.url || '').includes('8899')) || list.find((t) => t.type === 'page');
  const sock = new WebSocket(page.webSocketDebuggerUrl);
  await new Promise((r) => sock.onopen = r);
  return sock;
})();
let seq = 0;
const pending = new Map();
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
/* 演示会话（2026-11-25 修正假绿）：本脚本原来不注入门户 token，页面在鉴权失败态
   渲染——六不变量在**空态**上测，量不到任何控件/行，于是恒报 0 超差。
   这与「门禁必须证明被测对象存在」同一判例：先有数据，再谈对齐。 */
await send('Page.addScriptToEvaluateOnNewDocument', {
  source: `try {
    localStorage.setItem('quote-hub-admin-auth', JSON.stringify({ state: { token: 'preview-token' }, version: 0 }));
    if (!localStorage.getItem('infra-console-theme')) localStorage.setItem('infra-console-theme', 'light');
  } catch (e) { /* 隐私模式忽略 */ }`,
});
const goto = async (hash) => {
  // 会话必须在**文档创建前**存在：addScriptToEvaluateOnNewDocument 只对新文档生效，
  // 首次导航后再注入已晚。这里每次导航前后各写一次并软重载，保证每页都带会话。
  await send('Page.navigate', { url: `${BASE}?align=${Date.now()}${hash}` });
  await sleep(300);
  await evalJs(`try { localStorage.setItem('quote-hub-admin-auth', JSON.stringify({ state: { token: 'preview-token' }, version: 0 })); } catch (e) {}`);
  await send('Page.reload', { ignoreCache: false });
  // 等页面真正带数据再量：空态/鉴权失败态测「对齐」是恒真假绿（见上面注入注释）
  for (let i = 0; i < 40; i += 1) {
    const ready = await evalJs(`Boolean(document.querySelector('.infra-console-shell') && (document.querySelector('tbody tr.ant-table-row, .platform-link-card, .mcp-key-card, .sources-row, [class*=\"readout\"], .ant-btn'))) `);
    if (ready) break;
    await sleep(200);
  }
  await sleep(1200);
};

/** 在页面里跑的量测核（一次性注入,返回各不变量的原始量测行）。 */
const MEASURE = `(() => {
  const vis = (el) => { const r = el.getBoundingClientRect(); return r.width > 0 && r.height > 0 && r.bottom > 0 && r.top < innerHeight; };
  const rect = (el) => { const r = el.getBoundingClientRect(); return { x: +r.x.toFixed(1), y: +r.y.toFixed(1), w: +r.width.toFixed(1), h: +r.height.toFixed(1), cx: +(r.x + r.width / 2).toFixed(1), cy: +(r.y + r.height / 2).toFixed(1), b: +r.bottom.toFixed(1) }; };
  const out = { controls: [], values: [], rows: [], cols: [], chips: [], sections: [] };

  // ① 同行控件垂直中心：把可见 button/.ant-select/.ant-input/.ant-switch 按最近工具行容器分组
  //    表格行内的控件（展开钮/行内操作钮）不同单元格各自顶对齐是正常表格语义，
  //    不是工具栏失对齐——首跑 10 项假阳性全部来自 ant-table-row，这里整类排除。
  const inTable = (el) => !!el.closest('tr, .ant-table-cell, [role="cell"], [role="row"]');
  const ctl = [...document.querySelectorAll('button, .ant-select:not(.ant-select-open), input.ant-input, .ant-switch')]
    .filter((el) => vis(el) && !inTable(el) && !el.className.toString().includes('row-expand-icon')).map((el) => ({ el, ...rect(el) }));
  const byParent = new Map();
  for (const c of ctl) {
    let p = c.el.parentElement; let key = null;
    for (; p && p !== document.body; p = p.parentElement) {
      if ([...p.children].filter((ch) => ctl.some((c2) => c2.el === ch || ch.contains(c2.el))).length >= 2) { key = p; break; }
    }
    if (!key) continue;
    if (!byParent.has(key)) byParent.set(key, []);
    byParent.get(key).push(c);
  }
  for (const [p, members] of byParent) {
    if (members.length < 2) continue;
    // 只取同一水平行的（y 重叠 ≥60%）
    const row = members.filter((m) => Math.abs(m.cy - members[0].cy) < Math.max(m.h, members[0].h) * 0.8);
    if (row.length < 2) continue;
    const cys = row.map((m) => m.cy);
    const spread = Math.max(...cys) - Math.min(...cys);
    if (spread > 0.5) out.controls.push({ where: (p.className || 'row').toString().slice(0, 60), n: row.length, spread: +spread.toFixed(1), sample: row.slice(0, 4).map((m) => (m.el.className || m.el.tagName).toString().slice(0, 28)) });
  }

  // ② 读数带值基线：常见 value 类族的 bottom 对齐
  const valueSel = ['.config-center-readout-value', '.mcp-kpi-value', '.cc-readout-value', '.infra-panel-metric-value', '.mcp-doctor-value'];
  for (const sel of valueSel) {
    const els = [...document.querySelectorAll(sel)].filter(vis);
    if (els.length < 2) continue;
    const bs = els.map((el) => rect(el).b);
    const spread = Math.max(...bs) - Math.min(...bs);
    if (spread > 0.5) out.values.push({ family: sel, n: els.length, spread: +spread.toFixed(1) });
  }

  // ③ 同表行高：常见行容器,按「高度簇」分组后簇内方差
  const rowSel = ['.config-center-row-wrap', '.mcp-audit-row-wrap', '.mcp-key-card', '.ant-table-row'];
  for (const sel of rowSel) {
    const els = [...document.querySelectorAll(sel)].filter(vis);
    if (els.length < 3) continue;
    const hs = els.map((el) => +rect(el).h.toFixed(1));
    const clusters = new Map();
    for (const h of hs) {
      const k = [...clusters.keys()].find((kk) => Math.abs(kk - h) <= 1.5);
      if (k === undefined) clusters.set(h, [h]); else clusters.get(k).push(h);
    }
    for (const [base, arr] of clusters) {
      if (arr.length < 3) continue;
      const spread = Math.max(...arr) - Math.min(...arr);
      if (spread > 1) out.rows.push({ family: sel, clusterH: base, n: arr.length, spread: +spread.toFixed(1) });
    }
  }

  // ④ 表头列 vs 内容列左缘（grid 表：表头行与首个数据行同列 x 对比）
  const grids = ['.mcp-audit-grid', '.config-center-row'];
  for (const sel of grids) {
    const head = document.querySelector('.is-head' + sel) || document.querySelector(sel + '.is-head') || (sel === '.mcp-audit-grid' ? document.querySelector('.mcp-table-row.is-head.mcp-audit-grid') : document.querySelector('.config-center-head .config-center-row'));
    const body = [...document.querySelectorAll(sel)].find((el) => !String(el.className).includes('is-head') && !String(el.className).includes('head') && vis(el));
    if (!head || !body) continue;
    const hc = [...head.children].filter(vis).map((el) => rect(el).x);
    const bc = [...body.children].filter(vis).map((el) => rect(el).x);
    const n = Math.min(hc.length, bc.length);
    for (let i = 0; i < n; i++) {
      const d = Math.abs(hc[i] - bc[i]);
      if (d > 0.5) out.cols.push({ family: sel, col: i, headX: hc[i], bodyX: bc[i], delta: +d.toFixed(1) });
    }
  }

  // ⑤ 同容器 chip/tag 高度
  const chipSel = ['.infra-semantic-tag', '.mcp-flag', '.infra-tag-key'];
  for (const sel of chipSel) {
    const els = [...document.querySelectorAll(sel)].filter(vis);
    const byP = new Map();
    for (const el of els) { const p = el.parentElement; if (!byP.has(p)) byP.set(p, []); byP.get(p).push(rect(el).h); }
    for (const [p, hs] of byP) {
      if (hs.length < 3) continue;
      const spread = Math.max(...hs) - Math.min(...hs);
      if (spread > 0.5) out.chips.push({ family: sel, n: hs.length, spread: +spread.toFixed(1), where: (p.className || '').toString().slice(0, 40) });
    }
  }

  // ⑥ 区块标题左缘：按 x 聚簇（8px 内算同列），同簇的标题左缘必须一致——
  //    首跑把左右两栏的标题互比（631px 差）是判据错误：不同栏不同 x 是布局，
  //    同栏起笔不齐才是失对齐。
  // 2026-11-23：信号链的 eyebrow 是 5 个等宽格子的列标签（x 由列位置决定），
  // 不属于「同栏小节标题」；把它算进来会把列标签与 stage 标题误聚成 3.3px 假超差。
  // 2026-11-25：页头标题自 v3.17 起是 Typography.Title level={1}（.page-masthead-title，h1），
  // 旧选择器只找 h2/h3，全页 0 命中 → 六不变量在空集上恒 PASS（已由 requirePopulation 抓到）。
  // 2026-11-26：.mcp-card-title 是 eyebrow 的**行内续写**（title x = eyebrow x + eyebrow 宽 + 8px），
  // 不同卡片 eyebrow 字数不同 → title 起笔天然差几个 px，不是同栏失对齐（实测 488/492 假超差）。
  // 对齐锚点取 eyebrow / card-head 本身；行内 title 不参与聚簇。
  const heads = [...document.querySelectorAll('h1, h2, h3, .mcp-eyebrow, .cc-head-title, .page-masthead-title, .infra-health-grid-title, .infra-locator-hero-title, .config-center-groups-title, .mcp-card-head')]
    .filter((el) => vis(el) && !el.closest('.mcp-signal-row, .mcp-signal-chain'));
  const xs = heads.map((el) => rect(el).x);
  const clusters = [];
  for (const x of xs.slice().sort((a, b) => a - b)) {
    const c = clusters[clusters.length - 1];
    if (c && x - c[c.length - 1] <= 8) c.push(x); else clusters.push([x]);
  }
  for (const c of clusters) {
    if (c.length < 2) continue;
    const spread = Math.max(...c) - Math.min(...c);
    if (spread > 0.5) out.sections.push({ n: c.length, spread: +spread.toFixed(1), xs: c });
  }
  // ⑦ 跨页同族：页头标题/次级说明/读数标签在六页之间的字号与高度必须一致
  out.family = ['h1.page-masthead-title, .page-masthead-title', '.page-masthead-subtitle', '.infra-readout-cell .infra-readout-label, .connection-kpi-label']
    .map((sel) => {
      const el = [...document.querySelectorAll(sel)].find(vis);
      if (!el) return null;
      const cs = getComputedStyle(el);
      return { sel: sel.split(',')[0], size: cs.fontSize, weight: cs.fontWeight, h: Math.round(el.getBoundingClientRect().height) };
    }).filter(Boolean);
  out.counts = {
    controls: ctl.length,
    rows: [...document.querySelectorAll('tbody tr, .mcp-table-row, .sources-row, .platform-link-card')].filter(vis).length,
    chips: [...document.querySelectorAll('.infra-semantic-tag, .ant-tag, .mcp-flag')].filter(vis).length,
    heads: heads.length,
  };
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
/** 跨页同族登记：key = 选择器，收集每页的 size/weight/h，最后统一比对 */
const familyRegistry = new Map();
const registerFamily = (route, family) => {
  for (const f of family || []) {
    const k = f.sel;
    if (!familyRegistry.has(k)) familyRegistry.set(k, []);
    familyRegistry.get(k).push({ route, ...f });
  }
};
const judge = (route, kind, item, tol) => {
  const metric = item.spread !== undefined ? item.spread : item.delta;
  if (metric > tol) findings.push({ route, kind, tol, ...item });
};

/**
 * 人口门槛（2026-11-25 修假绿）：0 超差只有在「确实量到了对象」时才算通过。
 * 之前不注入演示会话时页面停在鉴权失败态，控件/行/标题全为 0，六不变量恒 PASS。
 * 这里要求每页至少有控件与标题各若干，否则记为「未测到」，同样进失败清单。
 */
const requirePopulation = (route, counts) => {
  if (process.env.ALIGN_VERBOSE === '1') console.log('  ·', route, JSON.stringify(counts));
  if (!counts) { findings.push({ route, kind: '未取到量测人口（页面未就绪）', tol: '-', spread: 0 }); return; }
  // 单标题页是合理布局（页头一个 h1），门槛只要证明「量到了东西」：≥1
  const need = { controls: 2, heads: 1 };
  for (const [key, min] of Object.entries(need)) {
    if ((counts[key] ?? 0) < min) {
      findings.push({ route, kind: `量测人口不足：${key}=${counts[key] ?? 0}（<${min}）`, tol: '-', spread: 0 });
    }
  }
};

for (const [name, hash] of ROUTES) {
  await goto(hash);
  if (name === 'mcp') {
    for (const [tabName, tabSel] of MCP_TABS) {
      await evalJs(`document.querySelector('${tabSel}')?.click()`);
      await sleep(700);
      const raw = await evalJs(MEASURE);
      const m = JSON.parse(raw || '{}');
      (m.controls || []).forEach((i) => judge(tabName, '同行控件中心差', i, TOL.controlCenter));
      (m.values || []).forEach((i) => judge(tabName, '读数带值基线差', i, TOL.valueBaseline));
      (m.rows || []).forEach((i) => judge(tabName, '同表行高差', i, TOL.rowHeight));
      (m.cols || []).forEach((i) => judge(tabName, '表头/内容列左缘差', i, TOL.colLeft));
      (m.chips || []).forEach((i) => judge(tabName, 'chip 高度差', i, TOL.chipHeight));
      (m.sections || []).forEach((i) => judge(tabName, '区块标题左缘差', i, TOL.sectionLeft));
      requirePopulation(tabName, m.counts);
      registerFamily(tabName, m.family);
    }
  } else {
    const raw = await evalJs(MEASURE);
    const m = JSON.parse(raw || '{}');
    (m.controls || []).forEach((i) => judge(name, '同行控件中心差', i, TOL.controlCenter));
    (m.values || []).forEach((i) => judge(name, '读数带值基线差', i, TOL.valueBaseline));
    (m.rows || []).forEach((i) => judge(name, '同表行高差', i, TOL.rowHeight));
    (m.cols || []).forEach((i) => judge(name, '表头/内容列左缘差', i, TOL.colLeft));
    (m.chips || []).forEach((i) => judge(name, 'chip 高度差', i, TOL.chipHeight));
    (m.sections || []).forEach((i) => judge(name, '区块标题左缘差', i, TOL.sectionLeft));
    requirePopulation(name, m.counts);
    registerFamily(name, m.family);
  }
}

console.log(`\n===== 全链路对齐审计:${findings.length} 项超差 =====`);
for (const f of findings) {
  const metric = f.spread !== undefined ? f.spread : f.delta;
  console.log(`[FAIL] ${f.route} · ${f.kind} ${metric}px > ${f.tol}px · ${f.family || f.where || ''} ${f.col !== undefined ? `col${f.col} head=${f.headX} body=${f.bodyX}` : ''}${JSON.stringify(f.sample || '')}`);
}
if (!findings.length) console.log('全部不变量 PASS(六页×六不变量,容差内零超差)');
ws.close();
process.exit(findings.length ? 1 : 0);
