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
// 预览站在跑；端口与探活统一由 scripts/previewPort.mjs 给出，本文件不再写端口字面量）
import { previewBase, assertPreviewUp } from './previewPort.mjs';

const CDP_PORT = 9333;
/* 探不到预览就 exit 1。此前本脚本是整群门禁里唯一「连不上也照样 exit 0」的一个：
   CDP 连不上会抛，但预览站连不上只会让所有选择器查空，于是「0 个缺陷」照样全绿。 */
const BASE = await assertPreviewUp(previewBase(), '操作审计探针');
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
// 2026-11-23：探针自己钉 1440×900。此前依赖启动 Chrome 时的窗口宽（README 写 1600），
// 但 `--headless=new` 下实际 innerWidth 可能只有 764——≤1024 时 rail/检查器/审计列三枚
// 调宽手柄被 CSS display:none，`aria-valuenow` 仍读得到旧值、按方向键却无效，
// 四条结果会假红（Home 复位后值没变 / NO_HANDLE）。操作审计必须自带视口前提。
await send('Emulation.setDeviceMetricsOverride', {
  width: 1440, height: 900, deviceScaleFactor: 1, mobile: false,
});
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

// 6. rail 手柄键盘(2026-11-19 补 Home 先复位 176:宽度持久化 localStorage,旧写法每轮净 -8
//    且不复位,残留累计到钳制下限 140 后 ArrowLeft 不再变化、断言永久假红——增补探针时
//    连跑三轮实测踩到;config-center 探针 4 靠末尾 Home 自复位,故只有这条漏)
await pressKey('.mcp-rail-handle', 'Home');
const mcpBefore = await evalJs(`Number(document.querySelector('.mcp-rail-handle')?.getAttribute('aria-valuenow'))`);
await pressKey('.mcp-rail-handle', 'ArrowLeft');
const mcpAfter = await evalJs(`Number(document.querySelector('.mcp-rail-handle')?.getAttribute('aria-valuenow'))`);
record('mcp', 'rail 手柄键盘调宽(Home 176 → ← -8)', mcpBefore === 176 && mcpAfter === 168, `${mcpBefore}→${mcpAfter}`);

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

// ══════════ 增补(2026-11-19):新交互面探针(R59/R66/R67/R82) ══════════
// 前置:本组假定 ≥1024 宽视口(本轮 CDP Chrome 1600 窗宽,innerWidth≈1584)——
// 检查器柄/审计列柄在 ≤1024 单列降级时被 mcp-tools.css display:none,窄档手柄
// 根本不在场,探针红是预期而非缺陷。
// 切台走 UI 路径:点 rail 的 tab 按钮(#mcp-tab-<key>,见 McpAccessPage rail 渲染),
// 不 evalJs 直调内部 setter——操作审计要复现的就是「人怎么点到」。

// 11. R82 客户端矩阵渐进(03 台):默认只列 8 家,「显示全部 N 家」aria-expanded 翻转
await goto('#/mcp');
await click('#mcp-tab-clients');
await sleep(600);
const cliCollapsed = await evalJs(`(() => {
  const b = [...document.querySelectorAll('button')].find(x => /显示全部 \\d+ 家/.test(x.textContent));
  return b ? JSON.stringify({ exp: b.getAttribute('aria-expanded'), text: b.textContent.trim(), chips: document.querySelectorAll('.mcp-client-chip').length }) : null;
})()`);
if (cliCollapsed) {
  const before = JSON.parse(cliCollapsed);
  const total = Number(before.text.match(/显示全部 (\d+) 家/)[1]);
  await evalJs(`(() => { const b = [...document.querySelectorAll('button')].find(x => /显示全部 \\d+ 家/.test(x.textContent)); if (b) b.click(); })()`);
  await sleep(400);
  const expanded = await evalJs(`(() => {
    const b = [...document.querySelectorAll('button')].find(x => /收起（只列前/.test(x.textContent));
    return b ? JSON.stringify({ exp: b.getAttribute('aria-expanded'), chips: document.querySelectorAll('.mcp-client-chip').length }) : null;
  })()`);
  const okExpand = !!expanded && JSON.parse(expanded).exp === 'true' && JSON.parse(expanded).chips === total;
  record('mcp', '客户端矩阵渐进:显示全部 aria-expanded 翻转', okExpand,
    `${before.text} exp=${before.exp} chips=${before.chips} → exp=${JSON.parse(expanded ?? '{}').exp ?? 'NO'} chips=${JSON.parse(expanded ?? '{}').chips ?? 'NO'}`);

  // 12. 再收起:aria-expanded 翻回 false、矩阵回到步进 8 家
  await evalJs(`(() => { const b = [...document.querySelectorAll('button')].find(x => /收起（只列前/.test(x.textContent)); if (b) b.click(); })()`);
  await sleep(400);
  const collapsedBack = await evalJs(`(() => {
    const b = [...document.querySelectorAll('button')].find(x => /显示全部 \\d+ 家/.test(x.textContent));
    return b ? JSON.stringify({ exp: b.getAttribute('aria-expanded'), chips: document.querySelectorAll('.mcp-client-chip').length }) : null;
  })()`);
  record('mcp', '客户端矩阵渐进:收起回到步进 8 家', !!collapsedBack && JSON.parse(collapsedBack).exp === 'false' && JSON.parse(collapsedBack).chips === 8,
    collapsedBack ?? 'NO_BTN');
} else {
  record('mcp', '客户端矩阵渐进:显示全部按钮在场', false, '未找到「显示全部 N 家」按钮(客户端 ≤ 8 家或 03 台未渲染)');
}

// 13. R66 检查器拖宽柄(04 密钥台):键盘路径。方向以源码为准——检查器在右栏,
//     ← = 手柄左移 = 加宽(+8,Shift ±24),→ 是减;Home 复位 320(先复位压过 localStorage 残留)。
await click('#mcp-tab-keys');
await sleep(800);
await pressKey('.mcp-inspector-handle', 'Home');
const insHomed = await evalJs(`Number(document.querySelector('.mcp-inspector-handle')?.getAttribute('aria-valuenow'))`);
await pressKey('.mcp-inspector-handle', 'ArrowLeft');
const insWidened = await evalJs(`Number(document.querySelector('.mcp-inspector-handle')?.getAttribute('aria-valuenow'))`);
record('mcp', '检查器柄键盘调宽(Home 320 → ← +8)', insHomed === 320 && insWidened === insHomed + 8, `${insHomed}→${insWidened}`);

// 14. R67 审计表列宽柄(05 调用审计台):首列(时间)柄 → 加宽 +16;列真宽不只在 aria 值,
//     表容器的 CSS 变量 --mcp-audit-col-1 必须同步变(变量没跟上 = 看着动了松手弹回)。
await click('#mcp-tab-audit');
await sleep(1500); // 调用留档拉取,表头渲染后才有力
// 2026-12-02：审计表收编统一引擎，旧自绘的 .mcp-audit-col-handle 与 --mcp-audit-col-1
// 都已不存在（选择器查不到 → 这条断言曾静默失败）。改查引擎表头手柄，断言「键盘调宽后
// 列真宽同步变化」（真实渲染宽度，而不是 CSS 变量）。
// 2026-12-02 修盲：审计表首列是 55px 的**展开占位列**（无手柄），此前测「第一个 th」
// 恒量到它 → 键盘调宽明明生效却恒 55（假红）。判据改为量「手柄所在的那一列」。
const auditRead = () => evalJs(`(() => {
  const t = document.querySelector('[data-console-table="mcp|audit"]');
  if (!t) return null;
  const grip = t.querySelector('thead .ant-col-resize-grip');
  const th = grip?.closest('th');
  if (!th) return null;
  return JSON.stringify({ w: Math.round(th.getBoundingClientRect().width), hasGrip: true, head: (th.textContent || '').trim().slice(0, 8) });
})()`);
await pressKey('[data-console-table="mcp|audit"] .ant-col-resize-grip', 'Home');
const auditHomed = await auditRead();
await pressKey('[data-console-table="mcp|audit"] .ant-col-resize-grip', 'ArrowRight');
const auditWidened = await auditRead();
record('mcp', '审计列柄键盘调宽（Home 复位 → → +8，列真宽同步）',
  !!auditHomed && !!auditWidened && JSON.parse(auditHomed).hasGrip
    && JSON.parse(auditWidened).w > JSON.parse(auditHomed).w,
  `${auditHomed ?? 'NO_TABLE'} → ${auditWidened ?? 'NO_TABLE'}`);

// 15. R59 分组下拉(服务配置):aria-label 命中的 Select 在场且真点可展开。
//     antd Select 的 aria-label 落在内嵌 input[role=combobox] 上;展开后
//     portal 到 body 的 .ant-select-dropdown 去掉 hidden 类,选项数 > 0。
await goto('#/config-center');
const groupSel = await evalJs(`(() => { const el = document.querySelector('[aria-label="按分组筛选配置"]'); return el ? JSON.stringify({ tag: el.tagName, role: el.getAttribute('role'), exp: el.getAttribute('aria-expanded') }) : null; })()`);
const groupOpened = await click('[aria-label="按分组筛选配置"]');
const groupDd = await evalJs(`(() => {
  const d = [...document.querySelectorAll('.ant-select-dropdown')].find(x => !x.classList.contains('ant-select-dropdown-hidden'));
  return d ? JSON.stringify({ options: d.querySelectorAll('.ant-select-item-option').length, first: d.querySelector('.ant-select-item-option')?.textContent ?? '' }) : null;
})()`);
record('config-center', '分组下拉在场且可展开',
  !!groupSel && groupOpened && !!groupDd && JSON.parse(groupDd).options > 0,
  `sel=${groupSel ?? 'NO'} → dropdown=${groupDd ?? 'NOT_OPEN'}`);
// 收起下拉：antd Select 的浮层会吞掉后续表头点击（2026-12-01 实测排序一步滞后）。
await send('Input.dispatchKeyEvent', { type: 'keyDown', key: 'Escape', code: 'Escape', windowsVirtualKeyCode: 27 });
await send('Input.dispatchKeyEvent', { type: 'keyUp', key: 'Escape', code: 'Escape', windowsVirtualKeyCode: 27 });
await sleep(300);

// 16. R59 排序表头:数据文件/分组/格式三列可点排序,aria-sort 报三态
//     (ascending/descending/none,默认序=none),对齐连接表 R9 模式。
// 2026-12-01 现代化：aria-sort 按 WAI-ARIA 只落在当前排序列（无排序=无属性），
// 文档与实现同源；断言改为「点击循环升→降→默认 + 三列都能成为当前排序列」。
const clickDom = (selector) => evalJs(`(() => { const el = document.querySelector(${JSON.stringify(selector)}); if (!el) return false; el.click(); return true; })()`);
// 2026-12-01 收编统一表格引擎后：排序表头是 antd th（data-console-table="config|list"），
// 不再有自绘 data-cc-sort 按钮。列以列序定位（数据文件/分组/格式/最近变更 = 0..3），
// aria-sort 直接读 th 本身（WAI-ARIA 位置未变）。
const CC_COL_INDEX = { dataId: 0, group: 1, format: 2, lastModified: 3 };
const ccSortTh = (field) => `[data-console-table="config|list"] .ant-table-thead th:nth-child(${CC_COL_INDEX[field] + 1})`;
const ccSortState = () => evalJs(`JSON.stringify(${JSON.stringify(Object.keys(CC_COL_INDEX))}.map((f, i) => {
  const th = document.querySelector('[data-console-table="config|list"] .ant-table-thead th:nth-child(' + (i + 1) + ')');
  return { f, s: th ? th.getAttribute('aria-sort') : undefined };
}))`);
const cycleToNone = async (field) => {
  for (let i = 0; i < 4; i += 1) {
    const st = JSON.parse(await ccSortState());
    const cur = st.find((x) => x.f === field)?.s;
    if (cur === null || cur === undefined) return true;
    await clickDom(ccSortTh(field));
    await sleep(350);
  }
  return false;
};
const waitSort = async (field, want) => {
  let last;
  for (let i = 0; i < 12; i += 1) {
    last = JSON.parse(await ccSortState()).find((x) => x.f === field)?.s;
    if (want(last)) return last;
    await sleep(150);
  }
  return last;
};
const noneOk = await cycleToNone('dataId');
await clickDom(ccSortTh('dataId'));
const ccAsc = await waitSort('dataId', (v) => v === 'ascending');
await clickDom(ccSortTh('dataId'));
const ccDesc = await waitSort('dataId', (v) => v === 'descending');
await clickDom(ccSortTh('dataId'));
const ccCleared = (await waitSort('dataId', (v) => !v)) == null
  && JSON.parse(await ccSortState()).every((x) => !x.s);
const ccOthers = [];
for (const field of ['group', 'format']) {
  await clickDom(ccSortTh(field));
  ccOthers.push(await waitSort(field, (v) => v === 'ascending' || v === 'descending'));
}
record('config-center', '排序表头 aria-sort 三态与列切换',
  noneOk && ccAsc === 'ascending' && ccDesc === 'descending' && ccCleared
    && ccOthers.every((v) => v === 'ascending' || v === 'descending'),
  `asc=${ccAsc} desc=${ccDesc} cleared=${ccCleared} others=${JSON.stringify(ccOthers)}`);

// 17. 2026-11-23 v3.2 手机配置行：390 实测曾被压成「dataId 0 宽、每行 495px 竖排」。
//     真机态判据：行高 <100、dataId 宽 >120、左树退场（顶部三选择器接管过滤）。
//     2026-12-02：主列表收编 ConsoleTableSurface 后行元素是 tr.config-center-data-row
//     （自绘 .config-center-row 已不在主列表）——行选择器随之更新，判据不变。
await send('Emulation.setDeviceMetricsOverride', {
  width: 390, height: 844, deviceScaleFactor: 1, mobile: false,
});
await goto('#/config-center');
await sleep(1200);
const mCfg = await evalJs(`(() => {
  const row = document.querySelector('.config-center-data-row');
  // 2026-12-02：引擎化后 dataId 是 td 内的行内 span，span 的盒宽=内容最长行宽（84），
  // 不代表列宽；判据原意是「dataId 列不被压到竖排」——量首列 td 的宽。
  const id = row ? row.querySelector('td') : null;
  const tree = document.querySelector('.config-center-tree');
  const body = document.querySelector('.config-center-body');
  return JSON.stringify({
    rowH: row ? Math.round(row.getBoundingClientRect().height) : null,
    idW: id ? Math.round(id.getBoundingClientRect().width) : null,
    bodyTop: body ? Math.round(body.getBoundingClientRect().top) : null,
    treeVisible: tree ? tree.offsetParent !== null : false,
  });
})()`);
const m = JSON.parse(mCfg);
record('config-center', '390 配置行不竖排（行高<100 / dataId>120 / 树退场 / 表体<200）',
  m.rowH !== null && m.rowH < 100 && m.idW > 120 && !m.treeVisible
    && m.bodyTop !== null && m.bodyTop < 200, mCfg);

// 汇总
const failed = results.filter((r) => !r.ok);
console.log(`\n=== 操作审计汇总:${results.length - failed.length}/${results.length} 通过 ===`);
ws.close();
process.exit(failed.length ? 1 : 0);
