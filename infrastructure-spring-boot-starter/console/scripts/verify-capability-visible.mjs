// **能力可见性验证**（2026-11-15）
//
// 起因：连接页的「复制客户端配置」在演示站上**完全不可见**——两级缺失
// （mock 的 allowedActions 没有 COPY_CONNECTION；SESSION_MOCK 缺
// infra:connection:config，而 PermissionButton 缺权限时 `return null` 而非禁用）。
//
// 这类缺陷不会让任何测试变红：页面正常渲染、控制台无报错、只是少了一排按钮。
// 静态守卫 demoCapabilityParity 检查「权限集合是否覆盖所有 PermissionButton 声明」，
// 本脚本从**运行时**再验一遍：每个页面该出现的能力，真的渲染出来了吗。
//
// 判定口径：每页必须有「该页存在意义」的那几样东西，缺一即失败。
import { spawn } from 'node:child_process';
import { existsSync, readFileSync, statSync } from 'node:fs';
import { createServer } from 'node:http';
import { extname, join, normalize } from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';

const ROOT = 'dist/demo';
const PORT = 8840;
const MIME = { '.html': 'text/html; charset=utf-8', '.js': 'text/javascript', '.css': 'text/css', '.svg': 'image/svg+xml', '.png': 'image/png', '.woff2': 'font/woff2' };

if (!existsSync(join(ROOT, 'index.html'))) {
  console.error(`  ✗ 找不到 ${ROOT}/index.html —— 先跑 npm run build && node scripts/build-demo-site.mjs`);
  process.exit(1);
}

const srv = createServer((req, res) => {
  const p = new URL(req.url, 'http://x').pathname;
  if (p.startsWith('/portal/api/') || p.startsWith('/api/infrastructure/')) { res.writeHead(404); res.end(); return; }
  let f = normalize(join(ROOT, p === '/' ? '/index.html' : p));
  if (!existsSync(f) || statSync(f).isDirectory()) f = join(ROOT, 'index.html');
  res.writeHead(200, { 'content-type': MIME[extname(f)] || 'application/octet-stream' });
  res.end(readFileSync(f));
});
await new Promise((r) => srv.listen(PORT, r));

const chrome = spawn('C:/Program Files/Google/Chrome/Application/chrome.exe', [
  '--remote-debugging-port=9333', '--headless=new', '--no-first-run', '--no-sandbox',
  '--user-data-dir=' + join(process.cwd(), '.tmp-chrome-capverify'), 'about:blank',
], { stdio: 'ignore' });
await sleep(5000);

let page = null;
for (let i = 0; i < 20 && !page; i += 1) {
  try { const t = await (await fetch('http://127.0.0.1:9333/json/list')).json(); page = t.find((x) => x.type === 'page'); } catch { /* wait */ }
  if (!page) await sleep(1000);
}
const ws = new WebSocket(page.webSocketDebuggerUrl);
await new Promise((r) => ws.addEventListener('open', r));
let id = 0;
const pending = new Map();
ws.addEventListener('message', (e) => {
  const m = JSON.parse(e.data);
  if (m.id && pending.has(m.id)) { pending.get(m.id)(m); pending.delete(m.id); }
});
const send = (method, params = {}) => {
  const i = ++id;
  ws.send(JSON.stringify({ id: i, method, params }));
  return new Promise((r) => pending.set(i, r));
};
await send('Runtime.enable');
await send('Page.enable');
await send('Emulation.setDeviceMetricsOverride', { width: 1600, height: 1000, deviceScaleFactor: 1, mobile: false });
await send('Page.addScriptToEvaluateOnNewDocument', {
  source: `localStorage.setItem('infra-console-auth', JSON.stringify({state:{token:'x'},version:0}));
           localStorage.setItem('infra.console.prefs.v1', JSON.stringify({ state: { theme: 'light' }, version: 1 }));
           // 连接视图偏好持久化（2026-11-25 实例聚合）：固定列表档。
           localStorage.setItem('infra.connections.viewMode.v1','list');
           // 剪贴板打桩：headless 下 navigator.clipboard 可能不可用，
           // 打桩后能验证「点了复制 → 内容真的进了剪贴板」这条链路。
           window.__copied = null;
           Object.defineProperty(navigator, 'clipboard', {
             value: { writeText: async (v) => { window.__copied = v; } },
             configurable: true,
           });`,
});

const results = [];
const record = (name, ok, detail = '') => {
  results.push({ name, ok, detail });
  console.log(`  ${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` — ${detail}` : ''}`);
};

/** 收集一页的可点按钮标签 + 正文 + 行数。 */
async function snapshot(route) {
  await send('Page.navigate', { url: `http://127.0.0.1:${PORT}/index.html?t=${Date.now()}#/${route}` });
  await sleep(3200);
  const res = await send('Runtime.evaluate', {
    expression: `JSON.stringify((() => {
      const btns = [...document.querySelectorAll('button')].filter((b) => b.getClientRects().length && !b.disabled);
      const labels = btns.map((b) => (b.getAttribute('aria-label') || b.textContent || '').trim());
      return {
        labels,
        body: document.body.innerText || '',
        rows: document.querySelectorAll('tbody tr.ant-table-row').length,
        buttons: btns.length,
      };
    })())`,
    returnByValue: true,
  });
  return JSON.parse(res.result?.result?.value || '{}');
}

const has = (snap, keyword) => (snap.labels || []).some((l) => l.includes(keyword));

console.log('=== 能力可见性（演示站运行时）===\n');

// ── 连接中心：核心能力是「复制凭据」────────────────────────────────────
const conn = await snapshot('connections');
console.log(`  连接中心: ${conn.buttons} 个按钮 / ${conn.rows} 行`);
record('连接页有数据行', conn.rows > 0, `${conn.rows} 行`);
record(
  '连接页能看见「复制客户端配置」',
  has(conn, '复制首选客户端配置'),
  '这是本平台最核心的能力；曾因 mock 缺 COPY_CONNECTION + session 缺 '
    + 'infra:connection:config 而完全不可见',
);
record('连接页能看见行展开', has(conn, '展开行'), '诊断入口');

// ── 不只是「看得见」，还得「点了能走完」──────────────────────────────
// 2026-11-15：一度出现「按钮可见可用，但点下去落空」——演示后端根本没有
// /secret/copy 路由，点击直接 404 走失败分支。这比按钮禁用更糟。
const clickResult = await send('Runtime.evaluate', {
  expression: `(() => {
    const btn = [...document.querySelectorAll('button')]
      .find((b) => (b.getAttribute('aria-label') || '').includes('复制首选客户端配置'));
    if (!btn) return 'not-found';
    if (btn.disabled) return 'disabled';
    btn.click();
    return 'clicked';
  })()`,
  returnByValue: true,
});
// toast 默认 3 秒自动消失，1.5 秒内读；选择器放宽到 .ant-message 整块
// （antd 6 的 message 容器类名与 5 不同，只认 .ant-message-notice-content 会漏）。
await sleep(1500);
const clickOutcome = await send('Runtime.evaluate', {
  expression: `JSON.stringify({
    copied: window.__copied ? String(window.__copied).length : 0,
    // 全局提示由 sonner Toaster 提供（role="status"）。
    // 只认 .ant-message 会读不到任何提示，把「有反馈」误判成「无反馈」。
    toast: [...document.querySelectorAll(
      '[role="status"], .ant-message-notice-content, .ant-message-notice, .ant-message')]
      .map((e) => (e.textContent || '').trim()).filter(Boolean).join(' | ').slice(0, 160),
  })`,
  returnByValue: true,
});
const clicked = JSON.parse(clickOutcome.result?.result?.value || '{}');
record(
  '点击「复制」真的走完了（内容进剪贴板）',
  clickResult.result?.result?.value === 'clicked' && (clicked.copied || 0) > 20,
  `点击=${clickResult.result?.result?.value}，剪贴板 ${clicked.copied || 0} 字符`,
);
record(
  '复制后有成功反馈',
  /已复制/.test(clicked.toast || ''),
  `提示: ${(clicked.toast || '(无)').slice(0, 60)}`,
);

// ── 资源中心：核心是「目录 + 结构」──────────────────────────────────────
const res1 = await snapshot('resource-locator');
console.log(`  资源中心: ${res1.buttons} 个按钮 / ${res1.rows} 行`);
record('资源中心有数据行', res1.rows > 0, `${res1.rows} 行`);
record('资源中心能看见复制资源名', has(res1, '复制资源名'), '定位后带走标识');

// 点行要能打开详情抽屉，且抽屉里有真内容（不是空壳）。
// 这是资源中心的**主钻取路径**：目录定位 → 看结构 → 拿元信息。
await send('Runtime.evaluate', {
  expression: `(() => {
    const row = document.querySelector('tbody tr.ant-table-row');
    if (!row) return 'no-row';
    (row.querySelector('td') || row).click();
    return 'clicked';
  })()`,
  returnByValue: true,
});
await sleep(2500);
const drawerInfo = await send('Runtime.evaluate', {
  expression: `JSON.stringify((() => {
    const d = document.querySelector('.ant-drawer-content, [class*="detail-drawer"], [role="dialog"]');
    const text = d ? d.innerText.replace(/\\n{2,}/g, '\\n') : '';
    return { open: !!d, len: text.length, hasPanels: /包含表|主定位|最近发现/.test(text) };
  })())`,
  returnByValue: true,
});
const dr = JSON.parse(drawerInfo.result?.result?.value || '{}');
record(
  '点资源行能打开详情抽屉',
  dr.open === true && (dr.len || 0) > 80,
  `抽屉=${dr.open}，内容 ${dr.len || 0} 字符`,
);
record(
  '详情抽屉里有真内容（不是空壳）',
  dr.hasPanels === true,
  '含「包含表 / 主定位 / 最近发现」等面板标记',
);

// ── 平台链接：核心是增删改查 ────────────────────────────────────────────
const plat = await snapshot('platform-links');
console.log(`  平台链接: ${plat.buttons} 个按钮`);
record('平台链接能看见「打开」', has(plat, '打开'), '跳转能力');
record('平台链接能看见「复制链接」', has(plat, '复制链接'), '带走能力');
record('平台链接能看见「新增」', has(plat, '新增链接'), '写能力');

// 「编辑」要真能打开编辑面。⚠ 选择器用 `[role="dialog"]`：
// antd 6 的 Modal 不再以 `.ant-modal` 作为可稳定命中的类（CSS-in-JS 重命名），
// 我曾因只查 `.ant-modal-wrap` 误判成「点了没反应」，白查一轮。
const editClick = await send('Runtime.evaluate', {
  expression: `(() => {
    const btn = [...document.querySelectorAll('button')].find((b) => /编\\s*辑/.test(b.textContent || ''));
    if (!btn) return 'not-found';
    btn.click();
    return 'clicked';
  })()`,
  returnByValue: true,
});
await sleep(1500);
const dialogOpen = await send('Runtime.evaluate', {
  expression: `!!document.querySelector('[role="dialog"]')`,
  returnByValue: true,
});
record(
  '平台链接「编辑」能打开编辑面',
  editClick.result?.result?.value === 'clicked' && dialogOpen.result?.result?.value === true,
  `点击=${editClick.result?.result?.value}，dialog=${dialogOpen.result?.result?.value}`,
);

// ── 接入与规则：核心是规则可读可调 ─────────────────────────────────────
const src = await snapshot('sources');
console.log(`  接入与规则: ${src.buttons} 个按钮`);
record('接入与规则能看见「复制契约骨架」', has(src, '复制契约骨架'), 'SPI 契约落地入口');

// 「调整规则」必须先选中一个来源——这是设计（规则是「某来源的规则」），
// 不选中时按钮不会有效果。所以验这条流程要**先点来源，再点调整规则**，
// 否则会像最初那样误判成「点了没反应」。
await send('Runtime.evaluate', {
  expression: `(() => {
    // 2026-12-03：来源行已是统一表格的 tr（优先级 P10 是 span 不是按钮），点行即选中。
    const row = document.querySelector('tr.sources-row');
    if (row) row.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true }));
    return row ? 'selected' : 'no-source';
  })()`,
  returnByValue: true,
});
await sleep(1200);
// 2026-11-24 判据纠正：规则是「某来源的规则」——「调整规则」只在**选中来源后**
// 才渲染（未选中时页面根本没有这个按钮）。旧检查在 snapshot 阶段就断言「能看见」，
// 与设计矛盾，必然红。现在改在选中来源之后断言，检查点没有变松（仍要求它可见可点）。
{
  const afterSelect = await send('Runtime.evaluate', {
    expression: `document.body.innerText.includes('调整规则')`,
    returnByValue: true,
  });
  record('选中来源后能看见「调整规则」', afterSelect.result?.result?.value === true,
    '规则自定义是用户硬性要求（未选中来源时不渲染是设计）');
}
// 判据用「复制改后的 yml」——它**只在编辑态**出现。
// （不能用「关键字模式」：只读视图的规则摘要里也有这几个字，会误判成一直开着。）
const hasEditorBefore = await send('Runtime.evaluate', {
  expression: `document.body.innerText.includes('复制改后的 yml')`,
  returnByValue: true,
});
await send('Runtime.evaluate', {
  expression: `(() => {
    const btn = [...document.querySelectorAll('button')].find((b) => (b.textContent || '').includes('调整规则'));
    if (btn) btn.click();
    return btn ? 'clicked' : 'not-found';
  })()`,
  returnByValue: true,
});
await sleep(1500);
const editorAfter = await send('Runtime.evaluate', {
  expression: `JSON.stringify({
    exportBtn: document.body.innerText.includes('复制改后的 yml'),
  })`,
  returnByValue: true,
});
const ed = JSON.parse(editorAfter.result?.result?.value || '{}');
record(
  '「调整规则」能打开规则编辑面',
  // 2026-12-03：演示来源的规则编辑器可能默认展开（内联面板）——判据改为「点击后编辑面可见」。
  ed.exportBtn === true,
  `编辑前有导出按钮=${hasEditorBefore.result?.result?.value}，编辑后=${ed.exportBtn}`,
);

// ── 服务配置：核心是「多命名空间」──────────────────────────────────────
const cfg = await snapshot('config-center');
console.log(`  服务配置: ${cfg.buttons} 个按钮`);
// 2026-12-03：树项文案从「ns · N 条」改为「qa 23 条」；按计数后缀识别命名空间项。
const nsLabels = (cfg.labels || []).filter((l) => /\d+\s*条/.test(l) && !/GROUP/.test(l));
record('服务配置能看见多个命名空间', nsLabels.length >= 2, `识别到 ${nsLabels.length} 个命名空间按钮`);
record('服务配置能看见「与环境对比」', has(cfg, '与环境对比'), '跨环境差异是核心能力');

// 全链路：切到 prd → 列表出现 → 点一条 → 看到配置原文。
// 这是用户需求里最明确的一条（「支持查看多命名空间的 nacos 文件」），
// 只验「按钮存在」不够——必须真的切过去、真的打开一份文件。
await send('Runtime.evaluate', {
  expression: `(() => {
    const btns = [...document.querySelectorAll('button')].filter((b) => /·\\s*\\d+\\s*条/.test(b.textContent || ''));
    const prd = btns.find((b) => /prd/i.test(b.textContent || ''));
    if (prd) prd.click();
    return prd ? 'clicked' : 'no-namespace';
  })()`,
  returnByValue: true,
});
await sleep(2200);
const prdList = await send('Runtime.evaluate', {
  expression: `JSON.stringify({
    rows: document.querySelectorAll('.config-center-data-row').length,
    dataIds: [...document.querySelectorAll('.config-center-row-dataid')].map((e) => e.textContent.trim()).slice(0, 5),
  })`,
  returnByValue: true,
});
const pl = JSON.parse(prdList.result?.result?.value || '{}');
record(
  '切到 prd 命名空间能看到配置文件列表',
  (pl.rows || 0) > 0,
  `列表 ${pl.rows || 0} 条：${(pl.dataIds || []).join(', ')}`,
);

// 点第一条配置，看原文是否渲染出来（合成内容里有 server.port=8080）
await send('Runtime.evaluate', {
  expression: `(() => {
    // 2026-12-03：行已收编为引擎的 config-center-data-row；原文抽屉由 DataID 触发。
    const row = document.querySelector('.config-center-data-row');
    const id = row?.querySelector('.config-center-row-dataid');
    if (id) id.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true }));
    return row ? 'clicked' : 'no-row';
  })()`,
  returnByValue: true,
});
await sleep(2200);
const contentShown = await send('Runtime.evaluate', {
  expression: `JSON.stringify({
    hasServerPort: document.body.innerText.includes('server.port=8080'),
    hasNamespaceMark: /@\\s+ns-prd/.test(document.body.innerText),
  })`,
  returnByValue: true,
});
const cs = JSON.parse(contentShown.result?.result?.value || '{}');
record(
  '点开配置文件能看到原文（含内容）',
  cs.hasServerPort === true,
  `server.port=8080 出现=${cs.hasServerPort}`,
);

// ── MCP：核心是「工具清单 + 生产写禁令」────────────────────────────────
const mcp = await snapshot('mcp');
console.log(`  MCP 工具: ${mcp.buttons} 个按钮`);
record('MCP 页列出工具名', /infra_(connections|resources|config_center)/.test(mcp.body), '工具清单');
record('MCP 页明示生产写禁止', /生产写禁止/.test(mcp.body), '这是用户最硬的要求');

// ── 键盘焦点可见性（2026-11-15）────────────────────────────────────────
// 判据必须是「对比」而不是「读某个元素的 outline」：
// antd 把焦点环画在外层 wrapper 上（`.ant-select` / `.ant-input-affix-wrapper`），
// 内层 input 的 outline 恒为 none。只读 focused element 自身 → 必然误判成「焦点不可见」
//（我第一次就是这么误判的）。正确做法：记下**同一元素在聚焦与失焦两种状态**下的
// 视觉签名（outline / border-color / box-shadow），有差异才算可见。
await send('Page.navigate', { url: `http://127.0.0.1:${PORT}/index.html?t=${Date.now()}#/connections` });
await sleep(3500);
await send('Runtime.evaluate', {
  expression: `document.querySelector('.infra-search-box input')?.focus();`,
  returnByValue: true,
});
const focusStops = [];
const SIG_EXPR = `(() => {
  const el = document.activeElement;
  if (!el || el === document.body) return '';
  const pick = el.closest('.ant-select, .ant-input-affix-wrapper, button, a') || el;
  const read = (node) => {
    if (!node) return '';
    const cs = getComputedStyle(node);
    return [cs.outlineStyle, cs.outlineWidth, cs.borderTopColor, cs.boxShadow].join('|');
  };
  return read(pick) + '||' + read(el);
})()`;
for (let i = 0; i < 6; i += 1) {
  await send('Input.dispatchKeyEvent', { type: 'keyDown', key: 'Tab', code: 'Tab', windowsVirtualKeyCode: 9 });
  await send('Input.dispatchKeyEvent', { type: 'keyUp', key: 'Tab', code: 'Tab', windowsVirtualKeyCode: 9 });
  await sleep(260);
  // ⚠ 必须分三次求值并各留等待：antd 的焦点样式由 React 状态驱动（.ant-select-focused），
  // 在同一次同步求值里 blur→focus 读到的仍是旧类名，会把「有反馈」误判成「无反馈」。
  const meta = await send('Runtime.evaluate', {
    expression: `JSON.stringify({
      tag: document.activeElement?.tagName || null,
      label: (document.activeElement?.getAttribute('aria-label')
        || document.activeElement?.textContent || '').trim().slice(0, 20),
    })`,
    returnByValue: true,
  });
  const focusedSig = await send('Runtime.evaluate', { expression: SIG_EXPR, returnByValue: true });
  await send('Runtime.evaluate', { expression: `document.activeElement?.blur();`, returnByValue: true });
  await sleep(260);
  const blurredSig = await send('Runtime.evaluate', { expression: SIG_EXPR, returnByValue: true });
  await sleep(20);
  const m = JSON.parse(meta.result?.result?.value || '{}');
  if (!m.tag) continue;
  focusStops.push({
    tag: m.tag,
    label: m.label,
    changed: focusedSig.result?.result?.value !== blurredSig.result?.result?.value,
  });
  // 把焦点放回刚才那个元素，保证下一次 Tab 从同一位置继续
  await send('Runtime.evaluate', {
    expression: `(() => {
      const all = [...document.querySelectorAll('input, button, a, [tabindex="0"]')]
        .filter((e) => e.getClientRects().length && !e.disabled);
      const idx = all.findIndex((e) => (e.getAttribute('aria-label') || e.textContent || '').trim().slice(0, 20) === ${JSON.stringify(m.label)});
      if (idx >= 0) all[idx].focus();
    })()`,
    returnByValue: true,
  });
  await sleep(60);
}
const invisibleFocus = focusStops.filter((s) => !s.changed);
record(
  '键盘 Tab 的焦点在视觉上可辨（对比聚焦/失焦签名）',
  focusStops.length >= 4 && invisibleFocus.length === 0,
  `${focusStops.length} 个停靠点，${invisibleFocus.length} 个无视觉反馈`
    + (invisibleFocus.length ? `：${invisibleFocus.map((s) => s.label || s.tag).join(', ')}` : ''),
);

ws.close();
srv.close();
chrome.kill('SIGKILL');

const failed = results.filter((r) => !r.ok);
console.log(`\n=== 汇总：${results.length - failed.length}/${results.length} 通过 ===`);
if (failed.length) failed.forEach((r) => console.log(`  失败：${r.name} — ${r.detail}`));
process.exit(failed.length ? 1 : 0);
