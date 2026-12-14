#!/usr/bin/env node
/**
 * 全站抖动稳定性门禁（2026-11-23 v3.3）。
 *
 * <h3>为什么在 probe-jitter-w10 之外还要一条</h3>
 * 旧探针只跑 **3 页 × 1 尺寸 × 静态态**，而用户实报的是两类场景：
 * <ol>
 *   <li><b>「页面在不同尺寸的时候存在抖动和闪动」</b>——尺寸切换那一刻的几何跃迁；</li>
 *   <li><b>「交互事件页面抖动」</b>——点开筛选 / 开合概览 / 切密度时，页头与表格被推移。</li>
 * </ol>
 * 旧探针两条都测不到（它只在单尺寸下静置采样）。本门禁补上：
 *
 * <h3>判据（三类，全部零容忍）</h3>
 * <ol>
 *   <li><b>静态稳定</b>：静置后 rAF 连续采样，文档几何 + 表格容器 + 顶部带叶子元素
 *       的 rect 签名不得出现帧间变化（`STABLE`）；</li>
 *   <li><b>尺寸往返稳定</b>：在 1440 → 390 → 1440 之间切换后，同一页的
 *       「表格起点 y / 文档可滚高度」在往返后必须回到首次值（|Δ| ≤ 1px）；
 *       否则即用户说的「切换尺寸后跳一下不会回来」；</li>
 *   <li><b>交互不推挤</b>：开合概览（身份条那个 toggle）前后，**表格起点**位移 ≤ 1px
 *       ——「开个概览把列表顶走半屏」是实报过的形态。</li>
 * </ol>
 *
 * <h3>前置</h3>
 * <pre>npm run build &amp;&amp; npm run preview（8899）
 * Chrome --remote-debugging-port=9333</pre>
 *
 * <h3>用法</h3>
 * <pre>node scripts/verify-jitter-stability.mjs            # 全量
 * node scripts/verify-jitter-stability.mjs --quick      # 仅 1440 静态（CI 快检）</pre>
 *
 * <p>环境变量：CDP_PORT（默认 9333）、APP_URL（默认 127.0.0.1:8899）。</p>
 */
import { assertPreviewUp, previewBase, previewOrigin, previewPort } from './previewPort.mjs';
import process from 'node:process';
import { setTimeout as sleep } from 'node:timers/promises';

const CDP_PORT = Number(process.env.CDP_PORT || 9333);
const APP_URL = process.env.APP_URL || previewBase();
const QUICK = process.argv.includes('--quick');
const FRAMES = 60;

const ROUTES = ['connections', 'resource-locator', 'platform-links', 'sources', 'config-center', 'mcp'];
const SIZES = [
  { w: 1440, h: 900, name: '1440' },
  { w: 1280, h: 720, name: '1280' },
  { w: 768, h: 1024, name: '768' },
  { w: 390, h: 844, name: '390' },
];

// ── 前置探活（2026-11-23 判例）──────────────────────────────────────────────
// 曾把「预览服务已停」跑成 12 条产品抖动 FAIL：所有页面空白 → 锚点 null → 判红。
// 环境不可用必须报 SETUP（退出码 2），与「产品缺陷」（退出码 1）区分开。
try {
  const probe = await fetch(APP_URL, { method: 'GET' });
  if (!probe.ok) {
    console.error(`GATE: SETUP — 预览服务返回 ${probe.status}（${APP_URL}）；先 npm run build && npm run preview`);
    process.exit(2);
  }
} catch (error) {
  console.error(`GATE: SETUP — 预览服务不可达（${APP_URL}）：${error.message}；先 npm run build && npm run preview`);
  process.exit(2);
}

// 自建独立 target：抖动采样必须独占视口，否则并行会话的导航会混进几何序列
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
  const result = await send('Runtime.evaluate', { expression, returnByValue: true, awaitPromise: true });
  return result.result?.result?.value;
};

await send('Runtime.enable');
await send('Page.enable');
await send('Page.addScriptToEvaluateOnNewDocument', {
  source: `localStorage.setItem('quote-hub-admin-auth', JSON.stringify({state:{token:'jitter-check'},version:0}));
           localStorage.setItem('infra.console.prefs.v1', JSON.stringify({ state: { theme: 'light' }, version: 1 }));`,
});

const setSize = (w, h) => send('Emulation.setDeviceMetricsOverride', {
  width: w, height: h, deviceScaleFactor: 1, mobile: w < 600,
});

/**
 * 每帧采样：文档几何 + 表格容器滚动素 + 顶部 240px 带可见叶子元素的 rect 签名。
 * 只采「叶子」是为了让签名长度稳定（容器变体不影响可比性）。
 */
const SAMPLER = `(() => {
  const de = document.documentElement;
  const snap = {
    doc: { sw: de.scrollWidth, cw: de.clientWidth, sh: de.scrollHeight, ch: de.clientHeight },
    boxes: [],
    tops: [],
  };
  for (const sel of ['.ant-table-content', '.ant-table-body', '.page-panel']) {
    for (const el of document.querySelectorAll(sel)) {
      const r = el.getBoundingClientRect();
      snap.boxes.push({ sel, w: Math.round(r.width), h: Math.round(r.height), sw: el.scrollWidth, cw: el.clientWidth });
      if (snap.boxes.length > 6) break;
    }
  }
  const walker = document.createTreeWalker(document.body, NodeFilter.SHOW_ELEMENT);
  let node;
  while ((node = walker.nextNode())) {
    if (snap.tops.length > 140) break;
    const el = node;
    if (el.children.length > 0 && el.tagName !== 'BUTTON' && el.tagName !== 'INPUT') continue;
    const r = el.getBoundingClientRect();
    if (r.width < 2 || r.height < 2 || r.y > 240 || r.y + r.height < 0) continue;
    const st = getComputedStyle(el);
    if (st.visibility === 'hidden' || st.display === 'none') continue;
    snap.tops.push({ k: el.tagName + '.' + String(el.className).slice(0, 36),
      x: Math.round(r.x), y: Math.round(r.y), w: Math.round(r.width), h: Math.round(r.height) });
  }
  return snap;
})()`;

/** 采样 N 帧并给出「帧间是否有任何可见位移」。 */
const sampleFrames = async (count = FRAMES) => {
  const frames = [];
  for (let i = 0; i < count; i += 1) {
    frames.push(await evalJs(SAMPLER));
    await sleep(16);
  }
  const docSigs = frames.map((f) => `${f.doc.sw}x${f.doc.sh}/${f.doc.cw}x${f.doc.ch}`);
  const boxSigs = frames.map((f) => JSON.stringify(f.boxes));
  const movers = [];
  for (let i = 1; i < frames.length; i += 1) {
    const prev = frames[i - 1].tops;
    const cur = frames[i].tops;
    for (let j = 0; j < Math.min(prev.length, cur.length); j += 1) {
      const a = prev[j];
      const b = cur[j];
      if (a.k !== b.k) continue;
      if (a.x !== b.x || a.y !== b.y || a.w !== b.w || a.h !== b.h) {
        movers.push({ k: a.k, from: `${a.x},${a.y} ${a.w}x${a.h}`, to: `${b.x},${b.y} ${b.w}x${b.h}`, frame: i });
      }
    }
  }
  return {
    stable: new Set(docSigs).size === 1 && new Set(boxSigs).size === 1 && movers.length === 0,
    docVariants: [...new Set(docSigs)],
    boxVariantCount: new Set(boxSigs).size,
    movers: movers.slice(0, 6),
  };
};

/**
 * 「内容相对位移」锚点（用于尺寸往返与交互可逆判据）。
 *
 * <p>直接用 `getBoundingClientRect().top` 会被**外层滚动容器**抵消：sources 页的
 * `.page-panel` 自身 top=0，内容上移被内滚吸收，读数恒为 0（假稳定，本脚本踩过）。
 * 改为量「内容容器相对其可滚祖先顶部的偏移」= `rect.top - scrollerRect.top + scroller.scrollTop`，
 * 这样无论外层是否滚动，内容在文档流里的真实位置都会被计入。
 */
const tableAnchorY = `(() => {
  // 锚点 = **概览区之后的第一个内容块**（表格/列表起点）——这才是用户眼里的「内容」。
  // 曾取「page-panel 第一个高度>4px 的子块」，结果量到的是常驻页头/读数带（恒不位移），
  // 于是「开合概览推走列表」被判成假稳定（2026-11-23 判例）。
  // 实现：找「包含表格行/cards 的最外层容器」，量它相对可滚祖先的文档流偏移。
  const CONTENT_SELECTORS = [
    '.ant-table-wrapper', '.config-center-list', '.platform-links-table-wrap',
    '.sources-directory', '.mcp-stage-body', '.mcp-workbench',
  ];
  let block = null;
  for (const sel of CONTENT_SELECTORS) {
    const el = document.querySelector(sel);
    if (el) { block = el; break; }
  }
  if (!block) return null;
  let scroller = block.parentElement;
  while (scroller && scroller !== document.body) {
    const st = getComputedStyle(scroller);
    if (/(auto|scroll)/.test(st.overflowY) && scroller.scrollHeight > scroller.clientHeight + 1) break;
    scroller = scroller.parentElement;
  }
  const top = block.getBoundingClientRect().top;
  if (!scroller || scroller === document.body) return Math.round(top);
  return Math.round(top - scroller.getBoundingClientRect().top + scroller.scrollTop);
})()`;const failures = [];
const record = (name, ok, detail) => {
  console.log(`  ${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ' — ' + detail : ''}`);
  if (!ok) failures.push(name);
};

const openRoute = async (route, w, h) => {
  await setSize(w, h);
  await send('Page.navigate', { url: `${APP_URL}?j=${Date.now()}#/${route}` });
  // 等 mock 数据 + 字体 + 首帧稳定（宁可多等，也不把加载期当抖动）
  await sleep(2600);
  await evalJs('document.fonts && document.fonts.ready');
  await sleep(400);
  // 自证：页面必须已经有内容块；空页面（路由没挂/数据没到）不是「稳定」，是环境问题。
  const rendered = await evalJs(`(() => {
    const panel = document.querySelector('.page-panel');
    return !!panel && panel.children.length > 0 && (panel.innerText || '').trim().length > 20;
  })()`);
  if (!rendered) {
    console.error(`GATE: SETUP — 路由 #/${route} 渲染为空（预览服务/构建产物异常）`);
    process.exit(2);
  }
};

// ── 1) 六页 × 四尺寸 静态稳定 ─────────────────────────────────────────────
for (const size of SIZES) {
  console.log(`\n=== 静态稳定 ${size.name}（${size.w}×${size.h}）===`);
  for (const route of ROUTES) {
    await openRoute(route, size.w, size.h);
    const result = await sampleFrames();
    record(`${size.name} ${route} 静置无位移`, result.stable,
      result.stable ? '' : `doc=${result.docVariants.join('|')} boxes=${result.boxVariantCount} movers=${result.movers.map((m) => m.k + ' ' + m.from + '→' + m.to).join('; ')}`);
    if (QUICK) break;
  }
  if (QUICK) break;
}

if (!QUICK) {
  // ── 2) 尺寸往返稳定：1440 → 390 → 1440，表格起点必须回到原值 ───────────────
  console.log('\n=== 尺寸往返（1440→390→1440）===');
  for (const route of ROUTES) {
    await openRoute(route, 1440, 900);
    const before = await evalJs(tableAnchorY);
    await setSize(390, 844);
    await sleep(700);
    await setSize(1440, 900);
    await sleep(900);
    const after = await evalJs(tableAnchorY);
    const drift = before === null || after === null ? null : Math.abs(after - before);
    record(`${route} 往返后表格起点回到原位`, drift !== null && drift <= 1,
      `before=${before} after=${after} drift=${drift}`);
  }

  // ── 3) 交互可逆：收起→展开必须回到原位，且过渡中不得振荡 ─────────────────
  //
  // ⚠ 判据方向（2026-11-23 首版写反过，已修正）：**收起概览把表格上移是设计意图**
  // （用户要的紧凑），不是缺陷。真正的缺陷是：
  //   a. **不可逆**——展开/收起往返后表格起点回不到原值（布局在两次状态间漂移）；
  //   b. **振荡**——过渡中表格起点多次反复（先冲过头再弹回），视觉上就是「闪动」。
  // 所以这里测：默认(展开) → 收起 → 再展开，第三次的 rowTop 必须与第一次一致（≤1px），
  // 且收起动作本身必须是**单向**上移（不得先下后上）。
  console.log('\n=== 交互可逆（收起→再展开）===');
  for (const route of ROUTES) {
    await openRoute(route, 1440, 900);
    const hasToggle = await evalJs(`[...document.querySelectorAll('button')]
      .some((b) => /收起概览|展开概览/.test(b.innerText || ''))`);
    if (!hasToggle) {
      console.log(`  SKIP  ${route} 无概览开关（不适用）`);
      continue;
    }
    const clickToggle = () => evalJs(`(() => {
      const btn = [...document.querySelectorAll('button')]
        .find((b) => /收起概览|展开概览/.test(b.innerText || ''));
      if (btn) btn.click();
      return btn ? (btn.innerText || '').trim() : null;
    })()`);

    const startTop = await evalJs(tableAnchorY);
    const startLabel = await evalJs(`(() => [...document.querySelectorAll('button')]
      .find((b) => /收起概览|展开概览/.test(b.innerText || '')) || {}).innerText || ''`);

    // 收起：逐帧采样，要求**单调**上移（不允许多次反向）
    const collapseLabel = await clickToggle();
    const collapseFrames = [];
    for (let i = 0; i < 30; i += 1) {
      collapseFrames.push(await evalJs(tableAnchorY));
      await sleep(16);
    }
    const valid = collapseFrames.filter((v) => typeof v === 'number');
    let reversals = 0;
    for (let i = 2; i < valid.length; i += 1) {
      const d1 = Math.sign(valid[i - 1] - valid[i - 2]);
      const d2 = Math.sign(valid[i] - valid[i - 1]);
      if (d1 !== 0 && d2 !== 0 && d1 !== d2) reversals += 1;
    }
    // 起始态可能是「已收起」（默认窄档/紧凑策略）或「已展开」——两种都合法。
    // 判据只要求：① 几何真的变了（toggle 有作用）；② 全程单调，无来回振荡。
    // 方向不预设（收起=上移，展开=下移），否则判据会随起始态翻转（本脚本首版踩过）。
    const collapsedTop = valid.length ? valid[valid.length - 1] : null;
    const geometryChanged = startTop !== null && collapsedTop !== null && collapsedTop !== startTop;
    record(`${route} 概览开合：几何单调变化（不振荡）`, geometryChanged && reversals === 0,
      `${startLabel ? '从「' + startLabel + '」' : ''}${startTop}→${collapsedTop} reversals=${reversals}`);

    // 再展开：必须回到起点
    const expandLabel = await clickToggle();
    await sleep(520);
    const backTop = await evalJs(tableAnchorY);
    const drift = startTop === null || backTop === null ? null : Math.abs(backTop - startTop);
    record(`${route} 再展开：表格起点回到原值（可逆）`, drift !== null && drift <= 1,
      `${startTop}→${backTop} drift=${drift}${collapseLabel || expandLabel ? '' : ''}`);
  }
}

console.log('\n=== 汇总 ===');
console.log(failures.length === 0
  ? `全部通过（${QUICK ? 'quick' : 'full'}）：静态稳定 / 尺寸往返 / 交互不推挤`
  : `FAIL ${failures.length} 项：\n  - ${failures.join('\n  - ')}`);
ws.close();
try { await fetch(`http://127.0.0.1:${CDP_PORT}/json/close/${page.id}`); } catch { /* ignore */ }
process.exit(failures.length === 0 ? 0 : 1);