// 波10 发版前置热修·大屏抖动监测器（用户实报 2026-11-21 22:16：大屏配置中心控件叠压重影+资源中心横滚条反馈环）
// 用法：前置 Chrome --headless=new --remote-debugging-port=9333 --window-size=2560,1440 + npm run preview(8899)
//   node scripts/probe-jitter-w10.mjs [视口宽] [视口高]
// 判据：rAF 连续采样帧间几何变化（documentElement+工具栏控件+表格容器+顶部带叶子元素）。
//   稳定页=零帧间变化；抖动页=列出变化元素清单（tag.class@x,y w×h delta）。
// 判例（附章十二）：几何量测 > 截图 AI > 人眼印象；headless 无 --window-size 默认 764px=假红。
import { assertPreviewUp, previewBase, previewOrigin, previewPort } from './previewPort.mjs';
const CDP_PORT = Number(process.env.CDP_PORT || 9333);
const WIDTH = Number(process.argv[2] || 2560);
const HEIGHT = Number(process.argv[3] || 1440);
const FRAMES = 90;
const DSF = Number(process.argv[4] || 1);

const pages = await (await fetch(`http://127.0.0.1:${CDP_PORT}/json/list`)).json();
const page = pages.find((p) => p.type === 'page');
const ws = new WebSocket(page.webSocketDebuggerUrl);
let seq = 0;
const pending = new Map();
ws.addEventListener('message', (event) => {
  const m = JSON.parse(event.data);
  if (m.id && pending.has(m.id)) { pending.get(m.id)(m); pending.delete(m.id); }
});
const send = (method, params = {}) => new Promise((resolve) => {
  const id = ++seq;
  pending.set(id, resolve);
  ws.send(JSON.stringify({ id, method, params }));
});
await new Promise((r) => { ws.addEventListener('open', r); });

await send('Runtime.enable');
await send('Page.enable');
await send('Emulation.setDeviceMetricsOverride', { width: WIDTH, height: HEIGHT, deviceScaleFactor: DSF, mobile: false });
await send('Page.addScriptToEvaluateOnNewDocument', {
  source: `
    localStorage.setItem('quote-hub-admin-auth', JSON.stringify({state:{token:'render-check'},version:0}));
    localStorage.setItem('infra.console.prefs.v1', JSON.stringify({ state: { theme: 'light' }, version: 1 }));
  `,
});

const evalJs = async (expression) => {
  const m = await send('Runtime.evaluate', { expression, returnByValue: true, awaitPromise: true });
  if (m.result?.exceptionDetails) throw new Error(m.result.exceptionDetails.text);
  return m.result?.result?.value;
};

// 每帧采样：文档几何 + 关键控件 + 顶部 240px 带叶子元素 rect 签名
const SAMPLER = `(() => {
  const snap = { t: performance.now(), doc: {}, tops: [] };
  const de = document.documentElement;
  snap.doc = { sw: de.scrollWidth, cw: de.clientWidth, sh: de.scrollHeight, ch: de.clientHeight };
  // 关键容器：横滚/纵滚判定（页面级 + .ant-table-content / 主滚动容器）
  snap.boxes = [];
  for (const sel of ['.ant-table-content', '[class*="table"] .ant-table-body']) {
    for (const el of document.querySelectorAll(sel)) {
      const r = el.getBoundingClientRect();
      snap.boxes.push({ sel, x: Math.round(r.x), w: Math.round(r.width), h: Math.round(r.height),
        sw: el.scrollWidth, cw: el.clientWidth, sh: el.scrollHeight, ch: el.clientHeight });
      if (snap.boxes.length > 8) break;
    }
  }
  // 顶部 240px 带全部可见叶子元素 rect（工具栏/读数带/KPI 区——抖动高发带）
  const walker = document.createTreeWalker(document.body, NodeFilter.SHOW_ELEMENT);
  let n;
  while ((n = walker.nextNode())) {
    if (snap.tops.length > 160) break;
    const el = n;
    if (el.children.length > 0 && el.tagName !== 'BUTTON' && el.tagName !== 'INPUT') continue;
    const r = el.getBoundingClientRect();
    if (r.width < 2 || r.height < 2 || r.y > 240 || r.y + r.height < 0) continue;
    const st = getComputedStyle(el);
    if (st.visibility === 'hidden' || st.display === 'none') continue;
    snap.tops.push({ k: el.tagName + '.' + String(el.className).slice(0, 40),
      x: Math.round(r.x), y: Math.round(r.y), w: Math.round(r.width), h: Math.round(r.height) });
  }
  return snap;
})()`;

const runPage = async (name, hash) => {
  await send('Page.navigate', { url: `${previewBase()}${hash}` });
  await new Promise((r) => setTimeout(r, 3500)); // 等 mock 数据+首帧稳定
  const frames = [];
  for (let i = 0; i < FRAMES; i += 1) {
    frames.push(await evalJs(SAMPLER));
    await new Promise((r) => setTimeout(r, 16));
  }
  // 帧间 diff：doc 几何 + boxes + tops 逐元素对比
  const docKeys = frames.map((f) => `${f.doc.sw}x${f.doc.sh}/${f.doc.cw}x${f.doc.ch}`);
  const docStable = new Set(docKeys).size === 1;
  const boxSigs = frames.map((f) => JSON.stringify(f.boxes));
  const boxStable = new Set(boxSigs).size === 1;
  const first = frames[0].tops;
  const moving = new Map();
  for (let i = 1; i < frames.length; i += 1) {
    const prev = frames[i - 1].tops; const cur = frames[i].tops;
    for (let j = 0; j < Math.min(prev.length, cur.length); j += 1) {
      const a = prev[j]; const b = cur[j];
      if (a.x !== b.x || a.y !== b.y || a.w !== b.w || a.h !== b.h) {
        const key = a.k;
        if (!moving.has(key)) moving.set(key, { k: a.k, from: `${a.x},${a.y} ${a.w}x${a.h}`, to: `${b.x},${b.y} ${b.w}x${b.h}`, count: 1 });
        else moving.get(key).count += 1;
      }
    }
  }
  const movers = [...moving.values()].sort((a, b) => b.count - a.count).slice(0, 10);
  const verdict = docStable && boxStable && movers.length === 0 ? 'STABLE' : 'JITTER';
  console.log(`\n[${name}] ${WIDTH}x${HEIGHT} → ${verdict}`);
  console.log(`  doc geometry: ${docStable ? 'stable ' + docKeys[0] : 'UNSTABLE variants=' + [...new Set(docKeys)].join(' | ')}`);
  console.log(`  table boxes : ${boxStable ? 'stable' : 'UNSTABLE variants=' + new Set(boxSigs).size}`);
  for (const m of movers) console.log(`  MOVING ${m.count}/${FRAMES - 1}  ${m.k}  ${m.from} → ${m.to}`);
  return verdict;
};

const v1 = await runPage('config-center', '#/config-center');
const v2 = await runPage('resource-locator', '#/resource-locator');
const v3 = await runPage('connections', '#/connections');
console.log(`\n=== 大屏抖动监测 ${WIDTH}x${HEIGHT}: ${v1 === 'STABLE' && v2 === 'STABLE' && v3 === 'STABLE' ? '全部稳定 ✓' : '存在抖动 ✗'} ===`);
process.exit(v1 === 'STABLE' && v2 === 'STABLE' && v3 === 'STABLE' ? 0 : 1);
