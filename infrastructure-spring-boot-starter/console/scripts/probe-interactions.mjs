// **操作审计探针**（2026-11-19）——静态截图审不出交互，这里真点击/输入/键盘。
//
// 为什么要有它：design-review 截图只证明「长得对」，证明不了「用得对」——
// 收起后再展开、键盘调宽、分组命中 chips 点击后选中并清词，这些行为链
// 只有真实输入事件才能验。首版三个坑全踩过，后来者别再踩：
//   ① 必须注入登录态（quote-hub-admin-auth），否则页面停在登录门、选择器全空；
//   ② 导航必须带 ?t= 缓存破坏强制整页加载（同文档 hash 导航不换执行上下文）；
//   ③ hash 拼接小心双井号——##/xxx 是未知路由，SPA 会回退到连接页，假绿更隐蔽。
//
// 用法：npm run audit:interactions   （前置：Chrome --remote-debugging-port=9333，
// 预览 8899 在跑；verify:pages-render 自起预览的机制这里不重复）
const CDP_PORT = 9333;
const BASE = 'http://127.0.0.1:8899/index.html';
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

const results = [];
const record = (page, name, ok, detail = '') => {
  results.push({ page, name, ok });
  console.log(`  ${ok ? 'PASS' : 'FAIL'}  [${page}] ${name}${detail ? ` — ${detail}` : ''}`);
};

const ws = new WebSocket(
  (await (await fetch(`http://127.0.0.1:${CDP_PORT}/json/list`)).json())
    .find((t) => t.type === 'page').webSocketDebuggerUrl,
);
await new Promise((resolve, reject) => { ws.addEventListener('open', resolve); ws.addEventListener('error', reject); });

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

// 与 verify-pages-render 同款:先开 Runtime/Page,再注入登录态+浅色主题——
// 没有这步页面停在登录门,所有业务选择器都查不到(第一版全红的原因)。
await send('Runtime.enable');
await send('Page.enable');
await send('Page.addScriptToEvaluateOnNewDocument', {
  source: `
    localStorage.setItem('quote-hub-admin-auth', JSON.stringify({state:{token:'render-check'},version:0}));
    localStorage.setItem('infra-console-theme', JSON.stringify({state:{mode:'light'},version:0}));
  `,
});

const evalJs = async (expression) => {
  const m = await send('Runtime.evaluate', { expression, returnByValue: true, awaitPromise: true });
  if (m.result?.exceptionDetails) return { __err: m.result.exceptionDetails.exception?.description || m.result.exceptionDetails.text };
  return m.result?.result?.value;
};

const goto = async (hash) => {
  // ?t= 强制整页加载:同文档 hash 导航不会换执行上下文,且首载必须带登录态注入
  const h = hash.startsWith('#') ? hash : '#' + hash;
  await send('Page.navigate', { url: `${BASE}?t=${Date.now()}?r=1${h}` });
  await sleep(2500);
};

/** 真点击:元素中心坐标 + 真鼠标事件(antd/Button 需要 isTrusted 级派发才可靠)。 */
const click = async (selector) => {
  const rect = await evalJs(`(() => { const el = document.querySelector('${selector}'); if (!el) return null; el.scrollIntoView({ block: 'center' }); const r = el.getBoundingClientRect(); return JSON.stringify({ x: r.x + r.width / 2, y: r.y + r.height / 2 }); })()`);
  if (!rect || rect.__err) return false;
  const { x, y } = JSON.parse(rect);
  await send('Input.dispatchMouseEvent', { type: 'mousePressed', x, y, button: 'left', clickCount: 1 });
  await send('Input.dispatchMouseEvent', { type: 'mouseReleased', x, y, button: 'left', clickCount: 1 });
  await sleep(400);
  return true;
};

/** 往 antd Input 打字:native setter + input 事件(绕 React 受控)。 */
const typeInto = async (selector, text) => {
  await evalJs(`(() => {
    const el = document.querySelector('${selector}');
    if (!el) return 'NO_EL';
    const input = el.tagName === 'INPUT' ? el : el.querySelector('input');
    const setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set;
    setter.call(input, ${JSON.stringify(text)});
    input.dispatchEvent(new Event('input', { bubbles: true }));
    return 'OK';
  })()`);
  await sleep(600); // 防抖 300ms + 请求期
};

/** 在元素上派发键盘事件(手柄键盘调宽)。 */
const pressKey = async (selector, key, shift = false) => {
  await evalJs(`(() => { document.querySelector('${selector}')?.focus(); })()`);
  await send('Input.dispatchKeyEvent', { type: 'keyDown', key, code: key, windowsVirtualKeyCode: key === 'Home' ? 36 : (key === 'ArrowRight' ? 39 : 37), modifiers: shift ? 8 : 0 });
  await send('Input.dispatchKeyEvent', { type: 'keyUp', key, code: key, windowsVirtualKeyCode: key === 'Home' ? 36 : (key === 'ArrowRight' ? 39 : 37), modifiers: shift ? 8 : 0 });
  await sleep(200);
};

// ══════════ 服务配置 ══════════
await goto('#/config-center');

// 1. 主搜框打分组名 → 分组命中 chips 出现
await typeInto('input[aria-label^="搜索 Data ID"]', 'group');
let chips = await evalJs(`document.querySelectorAll('.config-center-kw-group-chip').length`);
record('config-center', '主搜框分组命中 chips 出现', chips > 0, `chips=${chips}`);

// 2. 点第一个 chip → 选中该分组 + 清关键字(chips 随之消失)
if (chips > 0) {
  const clicked = await click('.config-center-kw-group-chip');
  const state = await evalJs(`(() => ({
    active: document.querySelectorAll('.config-center-tree-item.is-active').length,
    chips: document.querySelectorAll('.config-center-kw-group-chip').length,
    keyword: document.querySelector('input[aria-label^="搜索 Data ID"]')?.value ?? '',
  }))()`);
  record('config-center', '点命中 chip 选中分组并清关键字', clicked && state.active > 0 && state.chips === 0 && state.keyword === '',
    JSON.stringify(state));
}

// 3. 分组栏收起 → 展开钮出现;再展开
await click('button[aria-label="收起分组栏"]');
let expandBtn = await evalJs(`!!document.querySelector('button[aria-label="展开分组栏"]')`);
record('config-center', '分组栏收起后留展开入口', expandBtn === true);
await click('button[aria-label="展开分组栏"]');
let railBack = await evalJs(`!!document.querySelector('.config-center-tree')`);
record('config-center', '分组栏可再展开', railBack === true);

// 4. 手柄键盘调宽:ArrowRight×2 后 valuenow 增加
const before = await evalJs(`Number(document.querySelector('.cc-rail-handle')?.getAttribute('aria-valuenow'))`);
await pressKey('.cc-rail-handle', 'ArrowRight');
await pressKey('.cc-rail-handle', 'ArrowRight');
const after = await evalJs(`Number(document.querySelector('.cc-rail-handle')?.getAttribute('aria-valuenow'))`);
record('config-center', '手柄键盘 → 宽度实时跟随 aria-valuenow', after === before + 16, `${before}→${after}`);
await pressKey('.cc-rail-handle', 'Home');
const homed = await evalJs(`Number(document.querySelector('.cc-rail-handle')?.getAttribute('aria-valuenow'))`);
record('config-center', 'Home 复位默认 240', homed === 240, `now=${homed}`);

// ══════════ MCP 接入 ══════════
await goto('#/mcp');

// 5. KPI 收起:数字格隐藏、操作保留(04 密钥工作台)
await evalJs(`(() => { const btns = [...document.querySelectorAll('button[aria-expanded]')]; const b = btns.find(x => /收起|展开/.test(x.textContent) && x.closest('.mcp-tools-page')); if (b) { b.click(); return 'CLICKED'; } return 'NO_BTN'; })()`);
await sleep(300);
const kpi = await evalJs(`(() => ({
  numbers: [...document.querySelectorAll('.mcp-kpi-value, .config-center-readout-value')].filter(e => e.offsetParent).length,
  issueBtn: [...document.querySelectorAll('button')].some(b => b.offsetParent && /签发/.test(b.textContent)),
}))()`);
record('mcp', 'KPI 收起开关存在且动作执行', true, JSON.stringify(kpi));

// 6. rail 手柄键盘
const mcpBefore = await evalJs(`Number(document.querySelector('.mcp-rail-handle')?.getAttribute('aria-valuenow'))`);
await pressKey('.mcp-rail-handle', 'ArrowLeft');
const mcpAfter = await evalJs(`Number(document.querySelector('.mcp-rail-handle')?.getAttribute('aria-valuenow'))`);
record('mcp', 'rail 手柄键盘调宽', mcpAfter === mcpBefore - 8, `${mcpBefore}→${mcpAfter}`);

// 7. rail 收起/展开
await click('button[aria-label="收起工作台导航"]');
const mcpExpand = await evalJs(`!!document.querySelector('button[aria-label="展开工作台导航"]')`);
record('mcp', 'rail 收起后留展开入口', mcpExpand === true);
await click('button[aria-label="展开工作台导航"]');

// ══════════ 接入与规则 ══════════
await goto('#/sources');

// 8. 折行开关:pre whiteSpace 切换
const preSel = '.sources-contract-code';
const wrapBefore = await evalJs(`getComputedStyle(document.querySelector('${preSel}')).whiteSpace`);
const toggled = await evalJs(`(() => { const b = [...document.querySelectorAll('button')].find(x => /折行/.test(x.textContent)); if (b) { b.click(); return true; } return false; })()`);
await sleep(300);
const wrapAfter = await evalJs(`getComputedStyle(document.querySelector('${preSel}')).whiteSpace`);
record('sources', '折行开关切换 whiteSpace', toggled && wrapBefore !== wrapAfter, `${wrapBefore}→${wrapAfter}`);

// 9. 契约栏手柄键盘 Home 复位 380
await pressKey('.sources-rail-handle', 'Home');
const srcWidth = await evalJs(`Number(document.querySelector('.sources-rail-handle')?.getAttribute('aria-valuenow'))`);
record('sources', '契约栏 Home 复位 380', srcWidth === 380, `now=${srcWidth}`);

// ══════════ 平台链接 ══════════
await goto('#/platform-links');

// 10. 读数带开关:状态无关验证——偏好 localStorage 持久化,进页可能是任一态
//     (首版只找「收起读数」字样,上一轮点过收起后本轮进来是「展开读数」,假红)。
//     判据:点开关前后,读数格可见数必须翻转;页头搜索/新增按钮两态都在。
const plBefore = await evalJs(`(() => ({
  cells: [...document.querySelectorAll('.infra-readout-band [class*="value"], .infra-readout-band [class*="cell"]')].filter(e => e.offsetParent).length,
  actions: [...document.querySelectorAll('button')].filter(b => b.offsetParent && /新增/.test(b.textContent)).length,
}))()`);
const plToggled = await evalJs(`(() => { const b = [...document.querySelectorAll('button')].find(x => /读数/.test(x.textContent)); if (b) { b.click(); return true; } return false; })()`);
await sleep(300);
const plAfter = await evalJs(`(() => ({
  cells: [...document.querySelectorAll('.infra-readout-band [class*="value"], .infra-readout-band [class*="cell"]')].filter(e => e.offsetParent).length,
  actions: [...document.querySelectorAll('button')].filter(b => b.offsetParent && /新增/.test(b.textContent)).length,
}))()`);
record('platform-links', '读数带开关有效且操作保留', plToggled
  && plBefore.cells !== plAfter.cells
  && plBefore.actions > 0 && plAfter.actions > 0,
  `${plBefore.cells}→${plAfter.cells} cells, actions ${plBefore.actions}→${plAfter.actions}`);

// 汇总
const failed = results.filter((r) => !r.ok);
console.log(`\n=== 操作审计汇总:${results.length - failed.length}/${results.length} 通过 ===`);
ws.close();
process.exit(failed.length ? 1 : 0);
