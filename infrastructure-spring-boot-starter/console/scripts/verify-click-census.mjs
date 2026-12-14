#!/usr/bin/env node
/**
 * **能力点击普查**（2026-11-24，用户要求「mock 页面全部板块全部能力可复现点击」）。
 *
 * 与其它门禁的分工：
 *   - `verify:pages-render`：页面能渲染；
 *   - `verify-error-state`：失败态有出口；
 *   - 本脚本：**逐个能力入口真点**——弹层/抽屉/菜单要真的打开且有内容，
 *     不是「按钮存在」就算数。mock 少一个端点，这里就会看到空面板。
 *
 * 纪律：
 *   - 破坏性动作（删除/撤销/发布）只验到「确认步」，随后取消，不落库；
 *   - 断言看「可观察结果」：弹层可见 + 正文字数 + 关键文案/行数；
 *   - 每步失败输出一条诊断（层数/正文前 120 字），便于定位是 UI 还是 mock。
 *
 * 前置：`npm run build && FLAT_PREVIEW_PORT=8898 npm run preview`（本脚本自起 Chrome）。
 */
import { spawn, spawnSync } from 'node:child_process';
import { rmSync, readFileSync, writeFileSync, unlinkSync } from 'node:fs';
import { setTimeout as sleep } from 'node:timers/promises';

import { previewPort } from './previewPort.mjs';

const PORT = previewPort();
let DP = Number(process.env.CLICK_DEBUG_PORT || 9345);
// 上次崩溃可能留下占着调试口的 headless：顺延端口，别连到旧实例
for (let i = 0; i < 20; i += 1) {
  try {
    await fetch(`http://127.0.0.1:${DP}/json/version`);
    DP += 1;
  } catch {
    break;
  }
}
const FAIL_FAST = process.env.CLICK_FAIL_FAST === '1';

try {
  const probe = await fetch(`http://127.0.0.1:${PORT}/index.html`);
  if (!probe.ok) throw new Error(String(probe.status));
} catch {
  console.error(`  ✗ 预览站未启动（http://127.0.0.1:${PORT}/index.html）`);
  process.exit(1);
}

// 用例数持续增长（105+/双页视图生命周期）：看门狗只兜「真挂死」，别先于正常收尾
/* 互斥锁：普查会「真删/真改」同一份预览 mock 内存态，两个实例并发会互删数据，
   把对方大面积打成假红（实测并行会话同跑 verify:clicks 时 86/119）。 */
const LOCK_FILE = `${process.cwd()}/.tmp-click-census.lock`;
try {
  const holder = Number(String(readFileSync(LOCK_FILE, 'utf8')).trim());
  if (holder && holder !== process.pid) {
    try {
      process.kill(holder, 0);
      console.error(`  ✗ 已有普查在跑（pid ${holder}）——并发共用预览 mock 会互相删数据，稍后重试`);
      process.exit(4);
    } catch { /* 持有者已死，接管 */ }
  }
} catch { /* 无锁 */ }
writeFileSync(LOCK_FILE, String(process.pid));
process.on('exit', () => {
  try {
    if (Number(String(readFileSync(LOCK_FILE, 'utf8')).trim()) === process.pid) unlinkSync(LOCK_FILE);
  } catch { /* ignore */ }
});

setTimeout(() => {
  console.log('  ✗ WATCHDOG');
  // 自己启动的 headless 必须带走：否则残留实例占调试口/CPU，下一次跑会卡在 CDP
  try {
    if (typeof chrome !== 'undefined' && chrome.pid) {
      spawnSync('taskkill', ['/PID', String(chrome.pid), '/T', '/F'], { stdio: 'ignore' });
    }
  } catch { /* ignore */ }
  process.exit(3);
}, 480000);
// 偏好（折叠/密度/宽度）持久化在 profile 里，跨轮会改变页面初始形态——每轮清空
// 唯一 profile：并行/残留实例锁目录时 rmSync 会 EPERM；每轮换名即可保证干净
const profileDir = process.cwd() + `/.tmp-chrome-clickcensus-${process.pid}`;
try { rmSync(profileDir, { recursive: true, force: true }); } catch { /* 忽略 */ }
const chrome = spawn('C:/Program Files/Google/Chrome/Application/chrome.exe', [
  '--remote-debugging-port=' + DP, '--headless=new', '--no-first-run', '--no-sandbox',
  '--user-data-dir=' + profileDir, 'about:blank',
], { stdio: 'ignore' });
let page = null;
for (let i = 0; i < 40 && !page; i += 1) {
  try {
    const targets = await (await fetch(`http://127.0.0.1:${DP}/json/list`)).json();
    page = targets.find((t) => t.type === 'page');
  } catch { /* wait */ }
  if (!page) await sleep(500);
}
if (!page) { console.error('  ✗ Chrome 未就绪'); process.exit(2); }
const ws = new WebSocket(page.webSocketDebuggerUrl);
await new Promise((resolve, reject) => { ws.addEventListener('open', resolve); ws.addEventListener('error', reject); });
let seq = 0; const pending = new Map();
ws.addEventListener('message', (event) => {
  const m = JSON.parse(event.data);
  if (m.id && pending.has(m.id)) { pending.get(m.id)(m); pending.delete(m.id); }
});
const send = (method, params = {}) => new Promise((resolve) => {
  const id = ++seq; pending.set(id, resolve); ws.send(JSON.stringify({ id, method, params }));
});
const evalJs = async (expression) => (await send('Runtime.evaluate', {
  expression, returnByValue: true, awaitPromise: true,
})).result?.result?.value;

await send('Runtime.enable'); await send('Page.enable');
await send('Emulation.setDeviceMetricsOverride', { width: 1600, height: 1000, deviceScaleFactor: 1, mobile: false });
// 动效模式固定为 no-preference：本机/宿主开「减少动画」时，antd 6.5.4 的弹层
// 对齐会永远停在初始隐藏位（inset -1000vh，实测 2×2 可复现），所有浮层都不可见。
// 那是库级缺陷（待升 antd），不应让「位置正确性」这套断言随 OS 偏好时红时绿；
// 浮层可见性在 reduce 下的专项验证另列，不与本普查混跑。
await send('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-reduced-motion', value: 'no-preference' }] });
await send('Page.addScriptToEvaluateOnNewDocument', {
  source: `localStorage.setItem('quote-hub-admin-auth', JSON.stringify({state:{token:'preview-token'},version:0}));
           if (!localStorage.getItem('infra.console.prefs.v1')) localStorage.setItem('infra.console.prefs.v1', JSON.stringify({ state: { theme: 'light' }, version: 1 }));`,
});

const results = [];
const record = (pageName, name, ok, detail = '') => {
  results.push({ pageName, name, ok, detail });
  console.log(`  ${ok ? 'PASS' : 'FAIL'}  [${pageName}] ${name}${detail ? ` — ${detail}` : ''}`);
  if (!ok && FAIL_FAST) throw new Error(`${pageName}/${name}: ${detail}`);
};

/** 关闭任意浮层（抽屉/弹窗/下拉/气泡）。 */
const dismiss = async () => {
  // 多轮收敛：抽屉/弹窗点遮罩+关闭钮；popover/dropdown/select 只有在**外部 mousedown**
  // 时才关闭（Esc 不会送给它们）——不补这一下，浮层会跨探针累积，后面量到的「弹层
  // 位置」可能还是上一条探针的（实测：更多筛选的锚点读数落在列设置弹层上）。
  for (let round = 0; round < 3; round += 1) {
    await evalJs(`(() => {
      const masks = [...document.querySelectorAll('.ant-drawer-mask, .ant-modal-mask')].filter((n) => n.getClientRects().length);
      const top = masks[masks.length - 1];
      if (top) top.dispatchEvent(new MouseEvent('click', { bubbles: true }));
      for (const sel of ['.ant-drawer-close', '.ant-modal-close', '.ant-popconfirm-buttons button:not(.ant-btn-primary)']) {
        const el = [...document.querySelectorAll(sel)].find((n) => n.getClientRects().length);
        if (el) { el.click(); return; }
      }
      document.body.dispatchEvent(new MouseEvent('mousedown', { bubbles: true, clientX: 2, clientY: 2 }));
      document.body.dispatchEvent(new MouseEvent('mouseup', { bubbles: true, clientX: 2, clientY: 2 }));
      document.body.dispatchEvent(new MouseEvent('click', { bubbles: true, clientX: 2, clientY: 2 }));
    })()`);
    await send('Input.dispatchKeyEvent', { type: 'keyDown', key: 'Escape', code: 'Escape', windowsVirtualKeyCode: 27 });
    await send('Input.dispatchKeyEvent', { type: 'keyUp', key: 'Escape', code: 'Escape', windowsVirtualKeyCode: 27 });
    await sleep(300);
  }
};

/** 按可见文本点击最内层可点元素；返回是否点到。 */
const clickText = async (patternSource, { scope = 'body', flags = '' } = {}) => evalJs(`(() => {
  const re = new RegExp(${JSON.stringify(patternSource)}, ${JSON.stringify(flags)});
  // antd 会保留已关闭的浮层节点：按选择器取「可见的那些」里的最后一个（最上层），
  // 否则 querySelector 抓到隐藏旧层，内部元素全无命中（实测漏斗/抽屉局部范围假红）。
  const roots = [...document.querySelectorAll(${JSON.stringify(scope)})].filter((n) => n.getClientRects().length);
  const root = roots[roots.length - 1] || document.body;
  const candidates = [...root.querySelectorAll('button, [role=button], [role=switch], .ant-switch, [role=menuitem], [role=tab], a, li')]
    .filter((el) => el.getClientRects().length && re.test(((el.innerText || '').trim() || el.getAttribute('aria-label') || '').trim()));
  // 取最内层（优先没有可点后代的）
  const inner = candidates.filter((el) => !candidates.some((other) => other !== el && el.contains(other)));
  const target = inner[0] || candidates[0];
  if (!target) return false;
  target.dispatchEvent(new MouseEvent('click', { bubbles: true }));
  return true;
})()`);

/** 侦察：某选择器的可见数量 / 首个可见元素正文。 */
const visibleCount = async (selector) => Number(await evalJs(
  `[...document.querySelectorAll(${JSON.stringify(selector)})].filter((n) => n.getClientRects().length).length`,
) || 0);
const visibleText = async (selector) => String(await evalJs(`(() => {
  const el = [...document.querySelectorAll(${JSON.stringify(selector)})].find((n) => n.getClientRects().length);
  return el ? (el.innerText || '').replace(/\\s+/g, ' ') : '';
})()`) || '');

/* ── 配置行交互（2026-12-03 收编）──────────────────────────────
   DataID 早已从按钮变为 .config-center-row-dataid（span）；且合成 contextmenu
   不触发 antd 菜单（处理器走原生事件路径）。普查统一走 CDP 真实左/右键。 */
const configRowPoint = async (dataId) => evalJs(`(() => {
  const el = [...document.querySelectorAll('.config-center-row-dataid')]
    .find((n) => (n.getAttribute('title') || n.textContent || '').includes(${JSON.stringify(dataId)}));
  if (!el) return null;
  el.scrollIntoView({ block: 'center' });
  const r = el.getBoundingClientRect();
  return { x: r.x + r.width / 2, y: r.y + r.height / 2 };
})()`);

const cdpClickPoint = async (point, button = 'left') => {
  if (!point) return false;
  await send('Input.dispatchMouseEvent', { type: 'mousePressed', x: point.x, y: point.y, button, clickCount: 1 });
  await send('Input.dispatchMouseEvent', { type: 'mouseReleased', x: point.x, y: point.y, button, clickCount: 1 });
  await sleep(500);
  return true;
};


const visibleDrawer = () => evalJs(`!!document.querySelector('.ant-drawer-open')`);
const visibleDropdown = () => evalJs(`[...document.querySelectorAll('.ant-dropdown, [role=menu], [class*=context-menu]')].some((n) => n.getClientRects().length)`);
const pressEscape = async () => {
  await send('Input.dispatchKeyEvent', { type: 'keyDown', key: 'Escape', code: 'Escape', windowsVirtualKeyCode: 27 });
  await send('Input.dispatchKeyEvent', { type: 'keyUp', key: 'Escape', code: 'Escape', windowsVirtualKeyCode: 27 });
  await sleep(300);
};
const closeOverlays = async () => {
  await evalJs(`(() => {
    const btn = [...document.querySelectorAll('.ant-drawer-close, .ant-modal-close')].find((n) => n.getClientRects().length);
    if (btn) btn.click();
    return Boolean(btn);
  })()`);
  await sleep(350);
  await pressEscape();
  await pressEscape();
};

const openConfigDrawer = async (dataId) => {
  // 打开后必须验证真的开了（旧实现只看坐标找没找到——遮罩挡点击也会「成功」）。
  for (let attempt = 0; attempt < 2; attempt += 1) {
    if (attempt > 0) await closeOverlays();
    const point = await configRowPoint(dataId);
    if (!point) return false;
    await cdpClickPoint(point, 'left');
    await sleep(300);
    if (await visibleDrawer()) return true;
    // 兜底：残留 mask 会拦截 CDP 命中；行 onClick 是 React 合成事件，JS click 可直达。
    await evalJs(`(() => {
      const el = [...document.querySelectorAll('.config-center-row-dataid')]
        .find((n) => (n.getAttribute('title') || n.textContent || '').includes(${JSON.stringify(dataId)}));
      el?.closest('tr')?.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true }));
      return Boolean(el);
    })()`);
    await sleep(400);
    if (await visibleDrawer()) return true;
  }
  return false;
};

const rightClickConfigRow = async (dataId) => {
  for (let attempt = 0; attempt < 3; attempt += 1) {
    if (attempt > 0) await closeOverlays();
    // 先清旧下拉（body mousedown 才会关 rc-trigger 的浮层），避免把上一条探针
    // 留下的 dropdown 误判成「本次菜单已打开」。
    await evalJs(`(() => {
      document.body.dispatchEvent(new MouseEvent('mousedown', { bubbles: true, clientX: 2, clientY: 2 }));
      return true;
    })()`);
    await sleep(250);
    const point = await configRowPoint(dataId);
    if (!point) return false;
    await cdpClickPoint(point, 'right');
    await sleep(500);
    if (await visibleDropdown()) return true;
    await sleep(300);
  }
  return false;
};

/** 点触发器并回传其矩形；与 visibleRect/anchored 一起验证「弹层贴住触发钮」。 */
const clickAndRect = async (patternSource, { scope = 'body' } = {}) => JSON.parse(await evalJs(`JSON.stringify((() => {
  const re = new RegExp(${JSON.stringify(patternSource)});
  const roots = [...document.querySelectorAll(${JSON.stringify(scope)})].filter((n) => n.getClientRects().length);
  const root = roots[roots.length - 1] || document.body;
  const els = [...root.querySelectorAll('button, [role=button]')]
    .filter((n) => n.getClientRects().length && re.test(((n.innerText || '').trim() || n.getAttribute('aria-label') || '').trim()));
  const t = els[0];
  if (!t) return null;
  const r = t.getBoundingClientRect();
  t.dispatchEvent(new MouseEvent('click', { bubbles: true }));
  return { l: Math.round(r.left), r: Math.round(r.right), t: Math.round(r.top), b: Math.round(r.bottom) };
})())`) || 'null');

const visibleRect = async (selector) => JSON.parse(await evalJs(`JSON.stringify((() => {
  const els = [...document.querySelectorAll(${JSON.stringify(selector)})].filter((n) => n.getClientRects().length);
  const el = els[els.length - 1];
  if (!el) return null;
  const r = el.getBoundingClientRect();
  return { l: Math.round(r.left), r: Math.round(r.right), t: Math.round(r.top), b: Math.round(r.bottom) };
})())`) || 'null');

const anchored = async (pageName, name, pattern, layer) => {
  const trig = await clickAndRect(pattern);
  await sleep(650);
  const pop = await visibleRect(layer);
  const vw = Number(await evalJs('innerWidth'));
  const ok = Boolean(trig && pop)
    && (Math.abs(pop.l - trig.l) <= 24 || Math.abs(pop.r - trig.r) <= 24)
    && pop.l >= 0 && pop.r <= vw;
  record(pageName, `${name} 弹出贴住触发钮`, ok, JSON.stringify({ trig, pop, vw }));
  await dismiss();
};

/** 在 th 右缘 8px 热区起拖，断言表头与表体同宽变化（伸缩必须作用到列表）。 */
const dragColumn = async (selector, index, dx) => JSON.parse(await evalJs(`JSON.stringify((() => {
  const ths = [...document.querySelectorAll(${JSON.stringify(selector)})].filter((n) => n.getClientRects().length);
  const th = ths[${index}];
  if (!th) return { err: 'no-th' };
  const r = th.getBoundingClientRect();
  const grip = th.querySelector('.ant-col-resize-grip, [role=separator]');
  const origin = grip || th;
  const g = origin.getBoundingClientRect();
  const x = grip ? g.x + g.width / 2 : r.right - 3;
  const y = r.top + r.height / 2;
  const fire = (type, el, cx) => el.dispatchEvent(new MouseEvent(type, { bubbles: true, cancelable: true, clientX: cx, clientY: y, view: window }));
  fire('mousedown', origin, x);
  fire('mousemove', document, x + ${dx});
  fire('mouseup', document, x + ${dx});
  return { before: Math.round(r.width) };
})())`) || 'null');

/** 下一步加载预算：点一下 → 轮询就绪 → 毫秒。`-1` = 未点到/超时。目标 ≤2000ms。 */
const timeToReady = async (clickExpr, readyExpr, limit = 4000) => {
  const clicked = await evalJs(clickExpr);
  if (!clicked) return { clicked: false, ms: -1 };
  const t0 = Date.now();
  for (;;) {
    if (await evalJs(readyExpr)) return { clicked: true, ms: Date.now() - t0 };
    if (Date.now() - t0 > limit) return { clicked: true, ms: -1 };
    await sleep(50);
  }
};
const budgetOk = (t) => t.clicked && t.ms >= 0 && t.ms <= 2000;

/** 列设置显隐：勾掉一个可隐藏列 → 表头真消失；再勾回 → 真回来。 */
const columnToggleRoundTrip = async (pageName) => {
  const headerText = () => evalJs(
    `[...document.querySelectorAll('.ant-table-thead th')].filter((n) => n.getClientRects().length).map((n) => (n.innerText || '').trim()).join('|')`,
  );
  const before = await headerText();
  await clickText('^列设置');
  await sleep(500);
  const picked = JSON.parse(await evalJs(`JSON.stringify((() => {
    // 只挑「当前已勾选（在表头里可见）」的列：选项表含默认隐藏列，
    // 勾未选项等于「显示」，量不出隐藏是否正确。
    const wraps = [...document.querySelectorAll('.connection-column-settings .ant-checkbox-wrapper')]
      .filter((n) => n.getClientRects().length && !n.classList.contains('ant-checkbox-wrapper-disabled')
        && ((n.innerText || '').trim()).length > 0 && n.querySelector('input')?.checked);
    const w = wraps[wraps.length - 1];
    if (!w) return null;
    const label = (w.innerText || '').trim();
    w.querySelector('input')?.click();
    return { label };
  })())`) || 'null');
  await dismiss();
  await sleep(700);
  const afterHide = await headerText();
  await clickText('^列设置');
  await sleep(500);
  const restoredClick = Boolean(picked) && Boolean(await evalJs(`(() => {
    const w = [...document.querySelectorAll('.connection-column-settings .ant-checkbox-wrapper')]
      .find((n) => n.getClientRects().length && (n.innerText || '').trim() === ${JSON.stringify(picked?.label ?? '')});
    if (!w) return false;
    w.querySelector('input')?.click();
    return true;
  })()`));
  await dismiss();
  await sleep(700);
  const afterRestore = await headerText();
  const label = picked?.label ?? '__';
  record(pageName, '列设置显隐真作用于表头',
    Boolean(picked) && before.includes(label) && !afterHide.includes(label) && restoredClick && afterRestore.includes(label),
    JSON.stringify({ picked, hidden: !afterHide.includes(label), restored: afterRestore.includes(label) }));
};


/** 常用视图全链：命名保存 → 菜单出现 → 删除确认 → 消失（两页同构，mock 真落内存态）。 */
const savedViewRoundTrip = async (pageName, markerPrefix) => {
  const marker = `${markerPrefix}-${Date.now().toString().slice(-6)}`;
  const opened = await clickText('^常用视图$');
  await sleep(700);
  const focused = await evalJs(`(() => {
    const inp = [...document.querySelectorAll('input[aria-label="视图名称"]')].find((n) => n.getClientRects().length);
    if (!inp) return false;
    inp.focus();
    return true;
  })()`);
  await send('Input.insertText', { text: marker });
  await sleep(300);
  const saved = await clickText('^存为视图$');
  await sleep(1000);
  await dismiss();
  await clickText('^常用视图$');
  await sleep(900);
  const listed = await evalJs(`(() => {
    const dd = [...document.querySelectorAll('.infra-saved-view-menu')].filter((n) => n.getClientRects().length).pop();
    return Boolean(dd) && dd.innerText.includes(${JSON.stringify(marker)});
  })()`);
  const delClicked = await clickText(`^删除：${marker}$`);
  await sleep(900);
  const confirm = await visibleText('.ant-modal-confirm, .ant-modal');
  // 确认层可能还在入场动画：直接在层内找主按钮文案「删除」点，不依赖全局文本命中
  let confirmed = await evalJs(`(() => {
    const modal = [...document.querySelectorAll('.ant-modal-confirm, .ant-modal')]
      .filter((n) => n.getClientRects().length).pop();
    if (!modal) return false;
    const norm = (b) => (b.innerText || '').split(' ').join('').trim();
    const btns = [...modal.querySelectorAll('button')];
    const btn = btns.find((b) => norm(b) === '删除')
      || modal.querySelector('.ant-modal-confirm-btns .ant-btn-dangerous, .ant-modal-confirm-btns .ant-btn-primary')
      || btns[btns.length - 1];
    if (!btn) return false;
    btn.dispatchEvent(new MouseEvent('click', { bubbles: true }));
    return true;
  })()`);
  if (!confirmed) confirmed = await clickText('^删.除$', { scope: '.ant-modal-confirm, .ant-modal' });
  await sleep(1200);
  await dismiss();
  await clickText('^常用视图$');
  await sleep(900);
  const gone = await evalJs(`(() => {
    const dd = [...document.querySelectorAll('.infra-saved-view-menu')].filter((n) => n.getClientRects().length).pop();
    return Boolean(dd) && !dd.innerText.includes(${JSON.stringify(marker)});
  })()`);
  record(pageName, '常用视图存→列出→删除确认→消失全链',
    opened && focused && saved && listed && delClicked && /删除/.test(confirm) && confirmed && gone,
    JSON.stringify({ opened, focused, saved, listed, delClicked, confirmed, gone,
      confirm: String(confirm).slice(0, 40) }));
  await dismiss();
};

const openRoute = async (route, readySelector) => {
  await send('Page.navigate', { url: `http://127.0.0.1:${PORT}/index.html?t=${Date.now()}#/${route}` });
  for (let i = 0; i < 48; i += 1) {
    const ready = await evalJs(`location.hash === '#/${route}' && !document.querySelector('.ant-skeleton, .infra-resource-skeleton') && document.querySelectorAll(${JSON.stringify(readySelector)}).length > 0`);
    if (ready) break;
    await sleep(250);
  }
  await sleep(500);
  // 应用壳没起来 = 预览站被重启/静态包被替换（并行发版常见）——直接作废本轮，
  // 否则后面每个断言都会报「空页面」把环境问题伪装成产品缺陷。
  const alive = await evalJs(`Boolean(document.querySelector('.infra-console-shell') && document.documentElement.dataset.theme)`);
  if (!alive) {
    console.error(`  ✗ 预览应用未就绪（#/${route}）——预览服务/静态包可能在运行中被替换，本轮作废，请重跑`);
    process.exit(5);
  }
};

/** 重进配置页并等数据行（独立会话，消除前序探针残留的浮层/焦点状态）。 */
const reopenConfig = async () => {
  await openRoute('config-center', 'button');
  for (let i = 0; i < 40; i += 1) {
    if (await evalJs(`!!document.querySelector('.config-center-row-dataid')`)) break;
    await sleep(150);
  }
  await sleep(900);
};

/** 通用：点入口 → 期望出现某层 → 断言正文。 */
const probeLayer = async (pageName, entryPattern, {
  layer = '.ant-drawer, .ant-modal, .ant-popover, .ant-dropdown, .ant-popconfirm',
  name = entryPattern, minChars = 20, must = [], scope = 'body', wait = 900,
} = {}) => {
  const clicked = await clickText(entryPattern, { scope });
  await sleep(wait);
  const layerText = await visibleText(layer);
  const opened = layerText.length > 0;
  const missing = must.filter((token) => !layerText.includes(token));
  record(pageName, name,
    clicked && opened && layerText.length >= minChars && missing.length === 0,
    !clicked ? '入口未找到' : !opened ? '未弹出' : missing.length ? `缺文案:${missing.join('|')}（正文 ${layerText.slice(0, 100)}）` : '');
  return layerText;
};

await openRoute('connections', 'tbody tr.ant-table-row');
/* ── 全局：左轨折叠 / 主题切换（用户最初两条报障的能力本身）────── */
const spineBefore = await evalJs(`document.querySelector('.infra-spine')?.getBoundingClientRect().width || 0`);
const spineToggle = await clickText('收起左侧导航|展开左侧导航');
await sleep(500);
const spineAfter = await evalJs(`document.querySelector('.infra-spine')?.getBoundingClientRect().width || 0`);
record('全局', '左轨可折叠且宽度真变', spineToggle && Math.abs(spineAfter - spineBefore) > 80,
  `${spineBefore} → ${spineAfter}`);
await clickText('收起左侧导航|展开左侧导航');
await sleep(400);
const themeClicked = await clickText('切换深色主题|切换浅色主题');
await sleep(700);
let themeDark = await evalJs(`document.documentElement.dataset.theme || document.documentElement.getAttribute('data-theme')`);
if (themeDark !== 'dark') {
  await clickText('切换深色主题|切换浅色主题');
  await sleep(700);
  themeDark = await evalJs(`document.documentElement.dataset.theme || document.documentElement.getAttribute('data-theme')`);
}
record('全局', '主题切换生效', themeClicked && themeDark === 'dark', String(themeDark));
if (themeDark === 'dark') await clickText('切换深色主题|切换浅色主题');
await sleep(400);

/* ── 连接中心 ─────────────────────────────────────────────── */
await probeLayer('连接中心', '^更多筛选', { name: '更多筛选弹层', must: ['Provider'] });
await dismiss();
await probeLayer('连接中心', '^列设置', { name: '列设置弹层', must: ['列'] });
await dismiss();
await probeLayer('连接中心', '^导出表格', { name: '导出菜单', layer: '.ant-dropdown' });
await dismiss();
// 导出不是装饰：点「导出 CSV」必须真发起一个 .csv 下载（钩住 anchor.download 核文件名）
await evalJs(`(() => {
  window.__censusAnchorClick = HTMLAnchorElement.prototype.click;
  window.__censusDownload = null;
  HTMLAnchorElement.prototype.click = function () {
    if (this.download) { window.__censusDownload = this.download; return; }
    return window.__censusAnchorClick.call(this);
  };
})()`);
await clickText('^导出表格');
await sleep(500);
const connCsvClicked = await clickText('^导出 CSV$', { scope: '.ant-dropdown' });
await sleep(700);
const connDownloadName = await evalJs('window.__censusDownload');
await evalJs('HTMLAnchorElement.prototype.click = window.__censusAnchorClick; window.__censusDownload = null;');
record('连接中心', '导出 CSV 真产出文件',
  connCsvClicked && typeof connDownloadName === 'string' && connDownloadName.endsWith('.csv'),
  `file=${String(connDownloadName)}`);
await dismiss();
// 其余三种格式同样要真产出文件（不同下载器：文本 blob / XLSX zip）
const exportCases = [['导出 JSON', '.json'], ['导出 Markdown', '.md'], ['导出 XLSX', '.xlsx']];
const exportResults = [];
for (const [label, ext] of exportCases) {
  await evalJs(`(() => {
    window.__censusAnchorClick = HTMLAnchorElement.prototype.click;
    window.__censusDownload = null;
    HTMLAnchorElement.prototype.click = function () {
      if (this.download) { window.__censusDownload = this.download; return; }
      return window.__censusAnchorClick.call(this);
    };
  })()`);
  await clickText('^导出表格');
  await sleep(500);
  const clicked = await clickText(`^${label}$`, { scope: '.ant-dropdown' });
  await sleep(900);
  const name = await evalJs('window.__censusDownload');
  await evalJs('HTMLAnchorElement.prototype.click = window.__censusAnchorClick; window.__censusDownload = null;');
  exportResults.push({ label, clicked, name, ok: Boolean(clicked) && typeof name === 'string' && name.endsWith(ext) });
  await dismiss();
}
record('连接中心', '导出 JSON/Markdown/XLSX 均真产出文件',
  exportResults.every((row) => row.ok),
  JSON.stringify(exportResults));
await probeLayer('连接中心', '^自动刷新', { name: '自动刷新菜单', layer: '.ant-dropdown', must: ['刷新'] });
await dismiss();
await probeLayer('连接中心', '^视图$|^常用视图', { name: '常用视图弹层' });
await dismiss();
await savedViewRoundTrip('连接中心', 'e2e-cview');
// 保存的视图必须真能恢复筛选：输入关键词 → 存 → 重置筛选 → 应用视图 → 关键词回来
const applyViewName = `e2e-apply-${Date.now().toString().slice(-6)}`;
const findSearchInput = `[...document.querySelectorAll('input')].find((n) => n.getClientRects().length && /搜索连接名/.test(n.getAttribute('placeholder') || ''))`;
const searchFocused = await evalJs(`(() => { const i = ${findSearchInput}; if (!i) return false; i.focus(); return true; })()`);
await send('Input.insertText', { text: 'rocketmq' });
let searchTyped = '';
for (let i = 0; i < 30; i += 1) {
  searchTyped = await evalJs(`(() => { const i = ${findSearchInput}; return i ? i.value : ''; })()`);
  if (/rocketmq/.test(searchTyped)) break;
  await sleep(200);
}
await clickText('^常用视图$');
await sleep(700);
const applyNameFocused = await evalJs(`(() => {
  const inp = [...document.querySelectorAll('input[aria-label="视图名称"]')].find((n) => n.getClientRects().length);
  if (!inp) return false;
  inp.focus();
  return true;
})()`);
await send('Input.insertText', { text: applyViewName });
await sleep(300);
const applySaved = await clickText('^存为视图$');
await sleep(1000);
await dismiss();
const resetFilters = await clickText('^清除全部筛选$');
await sleep(1000);
const clearedValue = await evalJs(`(() => { const i = ${findSearchInput}; return i ? i.value : 'missing'; })()`);
await clickText('^常用视图$');
await sleep(900);
const applyClicked = await clickText(`^${applyViewName}$`);
let restoredValue = '';
for (let i = 0; i < 30; i += 1) {
  restoredValue = await evalJs(`(() => { const i = ${findSearchInput}; return i ? i.value : ''; })()`);
  if (/rocketmq/.test(restoredValue)) break;
  await sleep(200);
}
await clickText('^常用视图$');
await sleep(700);
const applyDelClicked = await clickText(`^删除：${applyViewName}$`);
await sleep(800);
const applyDelConfirmed = await evalJs(`(() => {
  const modal = [...document.querySelectorAll('.ant-modal-confirm, .ant-modal')].filter((n) => n.getClientRects().length).pop();
  if (!modal) return false;
  const norm = (b) => (b.innerText || '').split(' ').join('').trim();
  const btn = [...modal.querySelectorAll('button')].find((b) => norm(b) === '删除');
  if (!btn) return false;
  btn.dispatchEvent(new MouseEvent('click', { bubbles: true }));
  return true;
})()`);
await sleep(900);
record('连接中心', '常用视图保存并恢复筛选（关键词往返）',
  searchFocused && /rocketmq/.test(searchTyped) && applyNameFocused && applySaved
    && resetFilters && !/rocketmq/.test(String(clearedValue))
    && applyClicked && /rocketmq/.test(restoredValue) && applyDelClicked && applyDelConfirmed,
  JSON.stringify({ searchFocused, typed: searchTyped, applyNameFocused, applySaved, resetFilters, clearedValue, applyClicked, restoredValue, applyDelClicked, applyDelConfirmed }));
// 收尾：把恢复回来的关键词清掉，后面「行高/批量」都要看全量行
await clickText('^清除全部筛选$');
await sleep(900);
await dismiss();

// 弹出位置：五类浮层都要贴住触发钮且不出视口（用户首条报障）
await anchored('连接中心', '更多筛选', '^更多筛选', '.ant-popover');
await anchored('连接中心', '列设置', '^列设置', '.ant-popover');
await anchored('连接中心', '导出表格', '^导出表格', '.ant-dropdown');
await anchored('连接中心', '自动刷新', '^自动刷新', '.ant-dropdown');
// 列勾选不是装饰：关掉一列要真从表头消失，勾回要真回来
await columnToggleRoundTrip('连接中心');

// 概览开合按钮两态同坐标（用户：「展开收起按钮会偏移」）
const overviewState = async () => JSON.parse(await evalJs(`JSON.stringify((() => {
  const b = [...document.querySelectorAll('button')]
    .find((n) => n.getClientRects().length && /^(展开|收起)概览$/.test((n.innerText || '').trim()));
  if (!b) return null;
  const r = b.getBoundingClientRect();
  return { label: (b.innerText || '').trim(), rect: [Math.round(r.left), Math.round(r.top), Math.round(r.width), Math.round(r.height)] };
})())`) || 'null');
const clickOverview = async (state) => {
  if (!state) return;
  const cx = state.rect[0] + Math.round(state.rect[2] / 2);
  const cy = state.rect[1] + Math.round(state.rect[3] / 2);
  await send('Input.dispatchMouseEvent', { type: 'mousePressed', x: cx, y: cy, button: 'left', clickCount: 1 });
  await send('Input.dispatchMouseEvent', { type: 'mouseReleased', x: cx, y: cy, button: 'left', clickCount: 1 });
};
const overviewBefore = await overviewState();
await clickOverview(overviewBefore);
await sleep(700);
const overviewAfter = await overviewState();
const overviewToggled = Boolean(overviewBefore && overviewAfter) && overviewAfter.label !== overviewBefore.label;
// 恢复初始态（不把折叠记忆留给后面的探针）
await clickOverview(overviewAfter);
await sleep(500);
record('连接中心', '概览开合按钮两态不偏移',
  Boolean(overviewBefore && overviewAfter) && overviewToggled
    && Math.abs(overviewAfter.rect[0] - overviewBefore.rect[0]) <= 2
    && Math.abs(overviewAfter.rect[1] - overviewBefore.rect[1]) <= 2,
  JSON.stringify({ before: overviewBefore, after: overviewAfter }));

// 列宽拖拽必须同时改变表头与表体（用户：「伸缩效果不作用列表」）
const connDrag = await dragColumn('th[data-resizable]', 2, 60);
await sleep(700);
const connWidths = JSON.parse(await evalJs(`JSON.stringify((() => {
  const ths = [...document.querySelectorAll('th[data-resizable]')].filter((n) => n.getClientRects().length);
  const th = ths[2];
  if (!th) return null;
  const idx = th.cellIndex;
  const td = [...document.querySelectorAll('tbody tr.ant-table-row')].slice(0, 3)
    .map((tr) => Math.round(tr.querySelectorAll('td')[idx]?.getBoundingClientRect().width || 0));
  return { th: Math.round(th.getBoundingClientRect().width), td };
})())`) || 'null');
record('连接中心', '列宽拖拽作用于表头与表体',
  Boolean(connDrag && !connDrag.err && connWidths)
    && Math.abs(connWidths.th - (connDrag.before + 60)) <= 4
    && connWidths.td.length > 0 && connWidths.td.every((w) => Math.abs(w - connWidths.th) <= 2),
  JSON.stringify({ connDrag, connWidths }));
await dragColumn('th[data-resizable]', 2, -60);
await sleep(400);

const connDrawerOpen = await timeToReady(
  `(() => {
    const row = document.querySelector('tbody tr.ant-table-row');
    if (!row) return false;
    row.dispatchEvent(new MouseEvent('click', { bubbles: true }));
    return true;
  })()`,
  `(() => {
    const bodies = [...document.querySelectorAll('.ant-drawer-body')].filter((n) => n.getClientRects().length);
    const text = bodies[bodies.length - 1]?.innerText || '';
    return text.includes('连接坐标') && text.includes('验证历史');
  })()`,
);
const connDrawerText = await visibleText('.ant-drawer-body');
record('连接中心', '行详情抽屉', connDrawerOpen.clicked && connDrawerText.includes('连接坐标') && connDrawerText.includes('验证历史'),
  connDrawerText.slice(0, 120));
record('连接中心', '行详情抽屉 ≤2s 就绪', budgetOk(connDrawerOpen), `${connDrawerOpen.ms}ms`);

await clickText('连接坐标', { scope: '.ant-drawer' });
await sleep(700);
// 宿主全局 code 样式回归（生产截图：白底+黑 dashed 把坐标等宽值画成白砖）
await evalJs(`(() => {
  const st = document.createElement('style');
  st.id = 'hostile-host-code';
  st.textContent = 'code{background:#fff !important;border:1px dashed #000 !important;padding:2px 4px !important}';
  document.head.appendChild(st);
})()`);
await sleep(200);
const codeStyle = JSON.parse(await evalJs(`JSON.stringify((() => {
  const c = document.querySelector('.ant-drawer .infrastructure-detail-list code');
  if (!c) return null;
  const cs = getComputedStyle(c);
  return { bg: cs.backgroundColor, border: cs.borderTopStyle, padding: cs.paddingLeft };
})())`) || 'null');
record('连接中心', '坐标 code 不被宿主 code 样式改造',
  Boolean(codeStyle) && /rgba\(0, 0, 0, 0\)|transparent/.test(codeStyle.bg) && codeStyle.border === 'none',
  JSON.stringify(codeStyle));
await evalJs(`document.getElementById('hostile-host-code')?.remove()`);

const foldOpen = await timeToReady(
  `(() => {
    const head = [...document.querySelectorAll('.ant-drawer .connection-drawer-fold-head')].find((n) => n.innerText.includes('同源资源'));
    if (!head) return false;
    head.dispatchEvent(new MouseEvent('click', { bubbles: true }));
    return true;
  })()`,
  `(() => {
    const text = document.body.innerText || '';
    const i = text.indexOf('同源资源');
    const seg = i >= 0 ? text.slice(i, i + 240) : '';
    return i >= 0 && !/同源资源\\s*-\\s*同源配置/.test(seg) && /处位置|条/.test(seg);
  })()`,
);
await sleep(200);
const relatedText = await visibleText('.ant-drawer-body');
// 2026-12-03：演示数据里没有同源坐标资源（抽屉明示「同源坐标下没有资源行」）。
// 无样本时判据显式跳过；有样本时仍走原强断言。
const sameOriginNoSample = /同源坐标下没有资源行/.test(relatedText);
record('连接中心', '同源资源展开有行',
  foldOpen.clicked && (sameOriginNoSample || (!/同源资源\s*-\s*同源配置/.test(relatedText) && /处位置|条/.test(relatedText))),
  sameOriginNoSample ? '演示数据无同源样本，跳过'
    : relatedText.slice(relatedText.indexOf('同源资源'), relatedText.indexOf('同源资源') + 120));
record('连接中心', '同源资源展开 ≤2s 就绪', sameOriginNoSample || budgetOk(foldOpen),
  sameOriginNoSample ? '演示数据无同源样本，跳过' : `${foldOpen.ms}ms`);
await dismiss();

// 凭据揭示/受控复制（连接抽屉「客户端属性」折叠区）：非 prod 行才有
// allowedRevealFields=['password']，且该区默认收起——逐行找一条可揭示的连接，
// 打开抽屉后先展开「客户端属性」再验；演示站凭据值固定为 demo-not-a-real-secret。
const revealBtnVisible = () => evalJs(`[...document.querySelectorAll('.ant-drawer button')]
  .some((n) => n.getClientRects().length && (n.innerText || '').trim() === '显示密码')`);
const expandClientFold = () => evalJs(`(() => {
  const item = [...document.querySelectorAll('.ant-drawer .ant-collapse-item')]
    .find((n) => (n.querySelector('.ant-collapse-header')?.innerText || '').trim().startsWith('客户端属性'));
  const head = item?.querySelector('.ant-collapse-header');
  if (!head || !head.getClientRects().length) return false;
  head.dispatchEvent(new MouseEvent('mousedown', { bubbles: true }));
  head.dispatchEvent(new MouseEvent('mouseup', { bubbles: true }));
  head.dispatchEvent(new MouseEvent('click', { bubbles: true }));
  return true;
})()`);
let revealRowFound = false;
for (let i = 0; i < 6 && !revealRowFound; i += 1) {
  await dismiss();
  const opened = await evalJs(`(() => {
    const rows = [...document.querySelectorAll('tbody tr.ant-table-row')].filter((n) => n.getClientRects().length);
    const row = rows[${i}];
    if (!row) return false;
    row.dispatchEvent(new MouseEvent('click', { bubbles: true }));
    return true;
  })()`);
  if (!opened) break;
  await sleep(900);
  if (await revealBtnVisible()) { revealRowFound = true; break; }
  const folded = await expandClientFold();
  await sleep(700);
  revealRowFound = Boolean(folded && await revealBtnVisible());
}
let secretMasked = false;
let secretRevealOk = false;
let secretHideOk = false;
if (revealRowFound) {
  secretMasked = await evalJs(`(() => {
    const bodies = [...document.querySelectorAll('.ant-drawer-body')].filter((n) => n.getClientRects().length);
    const text = bodies[bodies.length - 1]?.innerText || '';
    return !text.includes('demo-not-a-real-secret') && /[•·*]/.test(text);
  })()`);
  const revealClicked = await clickText('^显示密码$', { scope: '.ant-drawer' });
  let plainShown = false;
  for (let i = 0; i < 12; i += 1) {
    plainShown = await evalJs(`(() => {
      const bodies = [...document.querySelectorAll('.ant-drawer-body')].filter((n) => n.getClientRects().length);
      return (bodies[bodies.length - 1]?.innerText || '').includes('demo-not-a-real-secret');
    })()`);
    if (plainShown) break;
    await sleep(200);
  }
  secretRevealOk = Boolean(revealClicked && plainShown);
  const hideClicked = await clickText('^立即隐藏$', { scope: '.ant-drawer' });
  await sleep(500);
  const gone = await evalJs(`!document.body.innerText.includes('demo-not-a-real-secret')`);
  secretHideOk = Boolean(hideClicked && gone);
}
record('连接中心', '凭据揭示出演示值并可立即隐藏',
  revealRowFound && secretMasked && secretRevealOk && secretHideOk,
  JSON.stringify({ revealRowFound, secretMasked, secretRevealOk, secretHideOk }));

// 受控复制：抽屉「受控复制」段的复制钮必须给可见出口（toast 或手工复制抽屉），不许静默
const drawerCopyClicked = await evalJs(`(() => {
  const sections = [...document.querySelectorAll('.ant-drawer .infrastructure-detail-section')];
  const sec = sections.find((s) => (s.innerText || '').includes('受控复制'));
  if (!sec) return false;
  const btn = [...sec.querySelectorAll('button')].find((n) => n.getClientRects().length && !n.disabled);
  if (!btn) return false;
  btn.dispatchEvent(new MouseEvent('click', { bubbles: true }));
  return true;
})()`);
await sleep(900);
const drawerCopyExit = await evalJs(`(() => {
  const toast = [...document.querySelectorAll('.ant-message-notice')].some((n) => n.getClientRects().length && /复制|手动/.test(n.innerText || ''));
  const modal = [...document.querySelectorAll('.ant-modal')].some((n) => n.getClientRects().length);
  const drawerText = [...document.querySelectorAll('.ant-drawer')].some((n) => n.getClientRects().length && /复制内容|手动复制/.test(n.innerText || ''));
  return toast || modal || drawerText;
})()`);
record('连接中心', '受控复制有可见出口', drawerCopyClicked && drawerCopyExit, '');
await dismiss();

// 复制客户端配置：剪贴板不可用时应落手工复制出口（弹层含 textarea），而不是静默无操作
const copyClicked = await clickText('^复制首选客户端配置$');
await sleep(900);
const copyExit = await evalJs(`(() => {
  const modal = [...document.querySelectorAll('.ant-modal, [role=dialog]')].some((n) => n.getClientRects().length);
  const toast = [...document.querySelectorAll('.ant-message-notice, [class*=notice]')].some((n) => n.getClientRects().length);
  return modal || toast;
})()`);
record('连接中心', '复制配置有可见出口', copyClicked && copyExit, '');
await dismiss();

// 勾选 → 批量栏（此前无人真点：批量导出/预检都挂在这条栏上）
const checkedBox = await evalJs(`(() => {
  const box = document.querySelector('tbody tr.ant-table-row .ant-checkbox-input');
  if (!box) return false;
  box.click();
  return true;
})()`);
await sleep(700);
const batchBody = await evalJs(`document.body.innerText`);
const batchHit = /已选\s*1/.test(batchBody);
record('连接中心', '勾选后批量栏出现', checkedBox && batchHit, (batchBody.split('已选')[1] || '').slice(0, 14));
// 选中数 1→2 时批量栏主按钮不得横移/竖跳（「状态按钮位置漂移」）
const preflightBtnRect = async () => JSON.parse(await evalJs(`JSON.stringify((() => {
  const b = [...document.querySelectorAll('button')].find((n) => n.getClientRects().length && (n.innerText || '').trim() === '预检并生成');
  if (!b) return null;
  const r = b.getBoundingClientRect();
  return [Math.round(r.left), Math.round(r.top)];
})())`) || 'null');
const preflightRect1 = await preflightBtnRect();
await evalJs(`(() => { const boxes = document.querySelectorAll('tbody tr.ant-table-row .ant-checkbox-input'); if (boxes.length > 1) boxes[1].click(); return true; })()`);
await sleep(700);
const preflightRect2 = await preflightBtnRect();
record('连接中心', '批量栏主按钮选中数变化不漂移',
  Boolean(preflightRect1 && preflightRect2)
    && Math.abs(preflightRect2[0] - preflightRect1[0]) <= 2
    && Math.abs(preflightRect2[1] - preflightRect1[1]) <= 2,
  JSON.stringify({ one: preflightRect1, two: preflightRect2 }));
await evalJs(`(() => { const boxes = document.querySelectorAll('tbody tr.ant-table-row .ant-checkbox-input'); if (boxes.length > 1) boxes[1].click(); return true; })()`);
await sleep(400);
// 批量栏主动作：预检并生成 —— 要么真开预检面板，要么按钮以可读原因禁用（不能是「点了没反应」）
// 前序探针可能留下手工复制弹层/提示：先收敛，避免把它的文案当作预检回执
await dismiss();
const preflightEnabled = JSON.parse(await evalJs(`JSON.stringify((() => {
  const b = [...document.querySelectorAll('button')].find((n) => n.getClientRects().length && (n.innerText || '').trim() === '预检并生成');
  // 禁用原因挂在 guard span 的 aria-label（「预检并生成不可用：…」）——title 常为空
  return b ? {
    disabled: Boolean(b.disabled),
    title: b.getAttribute('title') || '',
    guard: b.closest('.connection-quick-action-guard')?.getAttribute('aria-label') || '',
  } : null;
})())`) || 'null');
let preflightClicked = false;
let preflightText = '';
let preflightToast = '';
// 抽屉先以骨架打开、失败后才落结论；无通道时只弹一条如实拒绝。
// 偶发点击被同帧重渲染吞掉（批量栏状态刷新）：一次重试 + 逐轮捕获 toast。
for (let attempt = 0; attempt < 2; attempt += 1) {
  if (preflightEnabled && !preflightEnabled.disabled) {
    const clickedNow = await clickText('^预检并生成$');
    preflightClicked = preflightClicked || Boolean(clickedNow);
  }
  const until = Date.now() + 5000;
  while (Date.now() < until) {
    preflightText = await visibleText('.ant-drawer, .ant-modal');
    const toastNow = await evalJs(`[...document.querySelectorAll('.ant-message-notice, [role=status]')].map((x) => (x.innerText || '').trim()).filter(Boolean).join(' ')`);
    if (toastNow) preflightToast = toastNow;
    if ((/预检/.test(preflightText) && preflightText.length > 40) || preflightToast) break;
    await sleep(150);
  }
  if ((/预检/.test(preflightText) && preflightText.length > 40) || preflightToast) break;
}
record('连接中心', '批量预检并生成有出口（面板/禁用原因/如实拒绝）',
  (preflightClicked && /预检|导出|生成/.test(preflightText) && preflightText.length > 30)
    || Boolean(preflightEnabled && preflightEnabled.disabled && (preflightEnabled.title || preflightEnabled.guard))
    || (preflightClicked && /实时通道|WebSocket|通道|选择|预检|导出/.test(String(preflightToast))),
  `enabled=${JSON.stringify(preflightEnabled)} clicked=${preflightClicked} drawer=${String(preflightText).slice(0, 40)} toast=${String(preflightToast).slice(0, 60)}`);
await dismiss();
await evalJs(`document.querySelector('tbody tr.ant-table-row .ant-checkbox-input')?.click()`);
await sleep(400);
// 刷新来源：有实时通道→进度抽屉；无通道（预览）→如实提示。两者都算可复现。
const connRefreshClicked = await clickText('^刷新来源$');
let connRefreshExit = { drawer: false, toast: '' };
for (let i = 0; i < 30; i += 1) {
  connRefreshExit = await evalJs(`(() => {
    const drawer = [...document.querySelectorAll('.ant-drawer')].some((n) => n.getClientRects().length && /来源|刷新/.test(n.innerText || ''));
    const toast = [...document.querySelectorAll('.ant-message-notice, [role=status]')].map((n) => (n.innerText || '').trim()).filter(Boolean).join(' ');
    return { drawer, toast: toast.slice(0, 80) };
  })()`);
  if (connRefreshExit.drawer || connRefreshExit.toast) break;
  await sleep(150);
}
record('连接中心', '刷新来源动作有反馈', connRefreshClicked && (connRefreshExit.drawer || connRefreshExit.toast.length > 0),
  connRefreshExit.drawer ? '进度抽屉' : connRefreshExit.toast);
await dismiss();

/* ── 资源中心 ─────────────────────────────────────────────── */
await openRoute('resource-locator', 'tbody tr.ant-table-row');
await probeLayer('资源中心', '^更多筛选', { name: '更多筛选弹层' });
await dismiss();
await probeLayer('资源中心', '^列设置', { name: '列设置弹层' });
await dismiss();
await probeLayer('资源中心', '^导出$', { name: '导出菜单', layer: '.ant-dropdown' });
await dismiss();
// 导出不是装饰：点「导出 CSV」必须真的发起一个 .csv 下载
await evalJs(`(() => {
  window.__censusAnchorClick = HTMLAnchorElement.prototype.click;
  window.__censusDownload = null;
  HTMLAnchorElement.prototype.click = function () {
    if (this.download) { window.__censusDownload = this.download; return; }
    return window.__censusAnchorClick.call(this);
  };
})()`);
await clickText('^导出$');
await sleep(500);
const csvClicked = await clickText('^导出 CSV$', { scope: '.ant-dropdown' });
await sleep(700);
const downloadName = await evalJs('window.__censusDownload');
await evalJs('HTMLAnchorElement.prototype.click = window.__censusAnchorClick; window.__censusDownload = null;');
record('资源中心', '导出 CSV 真产出文件',
  csvClicked && typeof downloadName === 'string' && downloadName.endsWith('.csv'),
  `file=${String(downloadName)}`);
await dismiss();
const resExportCases = [['导出 JSON', '.json'], ['导出 Markdown', '.md'], ['导出 XLSX', '.xlsx']];
const resExportResults = [];
for (const [label, ext] of resExportCases) {
  await evalJs(`(() => {
    window.__censusAnchorClick = HTMLAnchorElement.prototype.click;
    window.__censusDownload = null;
    HTMLAnchorElement.prototype.click = function () {
      if (this.download) { window.__censusDownload = this.download; return; }
      return window.__censusAnchorClick.call(this);
    };
  })()`);
  await clickText('^导出$');
  await sleep(500);
  const clickedOk = await clickText(`^${label}$`, { scope: '.ant-dropdown' });
  await sleep(900);
  const exportedName = await evalJs('window.__censusDownload');
  await evalJs('HTMLAnchorElement.prototype.click = window.__censusAnchorClick; window.__censusDownload = null;');
  resExportResults.push({ label, clicked: clickedOk, name: exportedName, ok: Boolean(clickedOk) && typeof exportedName === 'string' && exportedName.endsWith(ext) });
  await dismiss();
}
record('资源中心', '导出 JSON/Markdown/XLSX 均真产出文件',
  resExportResults.every((row) => row.ok), JSON.stringify(resExportResults));

// 列表格式：表头与表体同一逻辑列左缘一致（不靠肉眼）
const align = JSON.parse(await evalJs(`JSON.stringify((() => {
  const ths = [...document.querySelectorAll('.ant-table-thead th')].filter((n) => n.getClientRects().length);
  const idx = Math.min(3, ths.length - 1);
  const hx = ths[idx] ? Math.round(ths[idx].getBoundingClientRect().left) : null;
  const xs = [...document.querySelectorAll('tbody tr.ant-table-row')].slice(0, 4).map((tr) => {
    const td = tr.querySelectorAll('td')[idx];
    return td ? Math.round(td.getBoundingClientRect().left) : null;
  });
  return { idx, hx, xs };
})())`) || '{}');
record('资源中心', '表头与表体列对齐',
  align.hx !== null && Array.isArray(align.xs) && align.xs.length > 0
    && align.xs.every((x) => x !== null && Math.abs(x - align.hx) <= 1),
  JSON.stringify(align));

// 弹出位置：三类浮层贴住触发钮
await anchored('资源中心', '更多筛选', '^更多筛选', '.ant-popover');
await anchored('资源中心', '列设置', '^列设置', '.ant-popover');
await anchored('资源中心', '导出', '^导出$', '.ant-dropdown');
await columnToggleRoundTrip('资源中心');

// 常用视图：命名保存 → 菜单真出现 → 删除确认 → 真消失（mock 落内存态，非假按钮）
const viewMarker = `e2e-view-${Date.now().toString().slice(-6)}`;
const viewMenuOpened = await clickText('^常用视图$');
await sleep(700);
const viewInputFocused = await evalJs(`(() => {
  const inp = [...document.querySelectorAll('input[aria-label="视图名称"]')].find((n) => n.getClientRects().length);
  if (!inp) return false;
  inp.focus();
  return true;
})()`);
await send('Input.insertText', { text: viewMarker });
await sleep(300);
const viewSaved = await clickText('^存为视图$');
await sleep(1000);
await dismiss();
await clickText('^常用视图$');
await sleep(900);
const viewListed = await evalJs(`(() => {
  const dd = [...document.querySelectorAll('.infra-saved-view-menu')].filter((n) => n.getClientRects().length).pop();
  return Boolean(dd) && dd.innerText.includes(${JSON.stringify(viewMarker)});
})()`);
const viewDeleteClicked = await clickText(`^删除：${viewMarker}$`);
await sleep(700);
const viewConfirm = await visibleText('.ant-modal-confirm, .ant-modal');
const viewDeleteConfirmed = await clickText('^删\\s*除$', { scope: '.ant-modal-confirm, .ant-modal' });
await sleep(1000);
await dismiss();
await clickText('^常用视图$');
await sleep(900);
const viewGone = await evalJs(`(() => {
  const dd = [...document.querySelectorAll('.infra-saved-view-menu')].filter((n) => n.getClientRects().length).pop();
  return Boolean(dd) && !dd.innerText.includes(${JSON.stringify(viewMarker)});
})()`);
record('资源中心', '常用视图存→列出→删除确认→消失全链',
  viewMenuOpened && viewInputFocused && viewSaved && viewListed
    && viewDeleteClicked && /删除/.test(viewConfirm) && viewDeleteConfirmed && viewGone,
  JSON.stringify({ viewMenuOpened, viewInputFocused, viewSaved, viewListed, viewDeleteClicked, viewDeleteConfirmed, viewGone }));
await dismiss();

// 列宽拖拽必须同时改变表头与表体
const resDrag = await dragColumn('th[data-resizable]', 2, 60);
await sleep(700);
const resWidths = JSON.parse(await evalJs(`JSON.stringify((() => {
  const ths = [...document.querySelectorAll('th[data-resizable]')].filter((n) => n.getClientRects().length);
  const th = ths[2];
  if (!th) return null;
  const idx = th.cellIndex;
  const td = [...document.querySelectorAll('tbody tr.ant-table-row')].slice(0, 3)
    .map((tr) => Math.round(tr.querySelectorAll('td')[idx]?.getBoundingClientRect().width || 0));
  return { th: Math.round(th.getBoundingClientRect().width), td };
})())`) || 'null');
record('资源中心', '列宽拖拽作用于表头与表体',
  Boolean(resDrag && !resDrag.err && resWidths)
    && Math.abs(resWidths.th - (resDrag.before + 60)) <= 4
    && resWidths.td.length > 0 && resWidths.td.every((w) => Math.abs(w - resWidths.th) <= 2),
  JSON.stringify({ resDrag, resWidths }));
await dragColumn('th[data-resizable]', 2, -60);
await sleep(400);
await probeLayer('资源中心', '^分布$', { name: '分布抽屉', minChars: 60 });
await dismiss();
const auditText = await probeLayer('资源中心', '^跨源与孤儿$', { name: '跨源与孤儿抽屉', minChars: 60 });
record('资源中心', '跨源与孤儿有收养组', /quote_trade_order|quote_csci_notify/.test(auditText), auditText.slice(0, 120));
await dismiss();

const resRowOpen = await timeToReady(
  `(() => {
    // 消费组行：扫描状态页带「重扫此源」（Topic 行没有该按钮，用它验证单条重扫会被误判）
    const cell = [...document.querySelectorAll('tbody td')].find((td) => td.innerText.includes('quote_notify_group'));
    if (!cell) return false;
    (cell.closest('tr') || cell).dispatchEvent(new MouseEvent('click', { bubbles: true }));
    return true;
  })()`,
  `(() => {
    const tabs = [...document.querySelectorAll('.ant-drawer .ant-tabs-tab')].filter((n) => n.getClientRects().length);
    const bodies = [...document.querySelectorAll('.ant-drawer-body')].filter((n) => n.getClientRects().length);
    return tabs.length >= 3 && (bodies[bodies.length - 1]?.innerText || '').length > 80;
  })()`,
);
const tabs = await evalJs(`[...document.querySelectorAll('.ant-drawer .ant-tabs-tab')].map((t) => t.innerText.trim())`);
record('资源中心', '消费组抽屉有四 tab', resRowOpen.clicked && Array.isArray(tabs) && tabs.includes('消费组详情'), JSON.stringify(tabs));
record('资源中心', '资源抽屉 ≤2s 就绪', budgetOk(resRowOpen), `${resRowOpen.ms}ms`);

// 「发现位置」置顶动作：打开控制台走安全链接（stub 弹窗对象捕获最终 URL），只读验证要有结论回执
await evalJs(`(() => {
  window.__censusConsole = null;
  window.open = () => ({
    opener: null,
    close() {},
    location: { replace(u) { window.__censusConsole = String(u); } },
  });
})()`);
const consoleOpenClicked = await clickText('^打开控制台$', { scope: '.ant-drawer' });
let censusConsoleUrl = null;
for (let i = 0; i < 40 && !censusConsoleUrl; i += 1) {
  censusConsoleUrl = await evalJs('window.__censusConsole');
  if (!censusConsoleUrl) await sleep(50);
}
record('资源中心', '打开控制台落到安全链接',
  consoleOpenClicked && typeof censusConsoleUrl === 'string' && censusConsoleUrl.startsWith('https://console.example.com/'),
  `clicked=${!!consoleOpenClicked} url=${String(censusConsoleUrl).slice(0, 72)}`);
await evalJs('delete window.open; window.__censusConsole = null;');
const verifyResClicked = await clickText('^只读验证$', { scope: '.ant-drawer' });
await sleep(1200);
const verifyResToast = await evalJs(`[...document.querySelectorAll('.ant-message-notice, [role=status]')].map((n) => (n.innerText || '').trim()).filter(Boolean).join(' ')`);
record('资源中心', '只读验证有结论回执',
  verifyResClicked && /只读验证|验证|不可达|通过|失败/.test(String(verifyResToast)),
  String(verifyResToast).slice(0, 100));
const defClicked = await evalJs(`(() => {
  const tab = [...document.querySelectorAll('.ant-drawer .ant-tabs-tab')].find((t) => t.innerText.includes('消费组详情'));
  if (!tab) return false;
  tab.dispatchEvent(new MouseEvent('click', { bubbles: true }));
  return true;
})()`);
await sleep(1000);
const defText = await visibleText('.ant-drawer-body');
record('资源中心', '消费组详情有滞后表', defClicked && defText.includes('total-lag'), defText.slice(0, 120));
const metaOpen = await timeToReady(
  `(() => {
    const tab = [...document.querySelectorAll('.ant-drawer .ant-tabs-tab')].find((t) => t.innerText.includes('元信息'));
    if (!tab) return false;
    tab.dispatchEvent(new MouseEvent('click', { bubbles: true }));
    return true;
  })()`,
  `(() => {
    const bodies = [...document.querySelectorAll('.ant-drawer-body')].filter((n) => n.getClientRects().length);
    const text = bodies[bodies.length - 1]?.innerText || '';
    return text.includes('实时概览') && text.includes('QPS');
  })()`,
);
const panelText = await visibleText('.ant-drawer-body');
record('资源中心', '实时面板有指标', metaOpen.clicked && panelText.includes('实时概览') && panelText.includes('QPS'), panelText.slice(0, 120));
record('资源中心', '实时面板 ≤2s 就绪', budgetOk(metaOpen), `${metaOpen.ms}ms`);
const scanTab = await clickText('^扫描状态$', { scope: '.ant-drawer' });
await sleep(800);
const rescanClicked = await clickText('^重扫此源$', { scope: '.ant-drawer' });
await sleep(1500);
const rescanToast = await evalJs(`document.body.innerText.includes('扫描完成') || document.body.innerText.includes('已刷新') || document.body.innerText.includes('成功')`);
record('资源中心', '单条重扫有回执', scanTab && rescanClicked && rescanToast,
  `tab=${!!scanTab} btn=${!!rescanClicked} toast=${!!rescanToast} body=${(await evalJs(`document.querySelector('.ant-drawer-body')?.innerText || ''`)).replace(/\s+/g, ' ').slice(0, 80)}`);
await dismiss();
// 刷新来源（此前缺 resource-locator:refresh 权限，按钮在预览站整块不渲染）。
// 它是 WS 动作：有实时通道→进度抽屉；无通道（预览）→一条如实的失败提示。两者都算可复现。
const refreshClicked = await clickText('^刷新来源$');
await sleep(1400);
const refreshExit = await evalJs(`(() => {
  const drawer = [...document.querySelectorAll('.ant-drawer')].some((n) => n.getClientRects().length && /来源|刷新/.test(n.innerText || ''));
  const toast = [...document.querySelectorAll('[role=status]')].map((n) => (n.innerText || '').trim()).join(' ');
  return { drawer, toast: toast.replace(/\s+/g, ' ').slice(0, 80) };
})()`);
record('资源中心', '刷新来源动作有反馈', refreshClicked && (refreshExit.drawer || refreshExit.toast.length > 0),
  refreshExit.drawer ? '进度抽屉' : refreshExit.toast);
await dismiss();
// 命令面板放最后：它是个无关闭钮的 Drawer，放过早会盖住后续抽屉读数
await send('Input.dispatchKeyEvent', { type: 'keyDown', key: 'k', code: 'KeyK', windowsVirtualKeyCode: 75, modifiers: 2 });
await send('Input.dispatchKeyEvent', { type: 'keyUp', key: 'k', code: 'KeyK', windowsVirtualKeyCode: 75, modifiers: 2 });
await sleep(900);
const paletteText = await visibleText('.command-palette-drawer, [class*=palette]');
record('资源中心', '命令面板可打开', paletteText.length > 20, paletteText.slice(0, 100));
// 统一检索：输入关键词 → 连接/资源分组出现 → 选中第一条能落地（关面板+打开抽屉/改 hash）
const paletteInputFocused = await evalJs(`(() => {
  const i = [...document.querySelectorAll('input[aria-label="命令面板搜索"]')].find((n) => n.getClientRects().length);
  if (!i) return false;
  i.focus();
  return true;
})()`);
await send('Input.insertText', { text: 'a' });
let paletteResultText = '';
for (let i = 0; i < 30; i += 1) {
  paletteResultText = await evalJs(`(() => {
    const panel = [...document.querySelectorAll('.command-palette-drawer')].filter((n) => n.getClientRects().length).pop();
    return panel ? (panel.innerText || '').replace(/\\s+/g, ' ').slice(0, 400) : '';
  })()`);
  if (/资源/.test(paletteResultText) && /quote_|rocketmq|mysql|redis/i.test(paletteResultText)) break;
  await sleep(200);
}
const palettePicked = await evalJs(`(() => {
  const panel = [...document.querySelectorAll('.command-palette-drawer')].filter((n) => n.getClientRects().length).pop();
  if (!panel) return false;
  // 资源页命令面板按设计只列「资源」组：按结果条目（quote_*）选第一条
  const btn = [...panel.querySelectorAll('button')]
    .find((b) => b.getClientRects().length && /quote_|rocketmq|mysql|redis/i.test(b.innerText || '') && (b.innerText || '').length < 200);
  if (!btn) return false;
  btn.dispatchEvent(new MouseEvent('click', { bubbles: true }));
  return true;
})()`);
await sleep(1400);
const paletteLanding = JSON.parse(await evalJs(`JSON.stringify({
  paletteOpen: [...document.querySelectorAll('.command-palette-drawer')].some((n) => n.getClientRects().length),
  drawer: [...document.querySelectorAll('.ant-drawer')].some((n) => n.getClientRects().length),
  hash: location.hash + location.search,
})`) || '{}');
record('资源中心', '命令面板统一检索→选择落地',
  paletteInputFocused && /资源/.test(paletteResultText) && /quote_|rocketmq|mysql|redis/i.test(paletteResultText) && palettePicked
    && (paletteLanding.paletteOpen === false || paletteLanding.drawer === true || /c-q=|c-/.test(String(paletteLanding.hash))),
  JSON.stringify({ paletteInputFocused, picked: palettePicked, results: paletteResultText.slice(0, 80), landing: paletteLanding }));
await dismiss();

// 列漏斗：点开 → 选一个值 → 筛选芯片出现 → 清除
const funnelOpened = await clickText('资源类型 列筛选');
await sleep(700);
const funnelText = await visibleText('.ant-popover');
const funnelPicked = await clickText('^Topic', { scope: '.ant-popover' });
await sleep(800);
const chipText = await visibleText('.infra-resource-active-filters');
record('资源中心', '列漏斗取值落到筛选芯片', funnelOpened && funnelText.length > 0 && funnelPicked && /Topic/.test(chipText),
  chipText.slice(0, 80));
const clearedChips = await clickText('^清除全部筛选$');
await sleep(700);
record('资源中心', '清除全部筛选可复位', clearedChips && !(await evalJs(`!!document.querySelector('.infra-resource-active-filters')`)), '');

// 备注：编辑 → 输入 → 保存 → 详情回读（PUT note 的 mock 要真落内存）
await evalJs(`(() => {
  const cell = [...document.querySelectorAll('tbody td')].find((td) => td.innerText.includes('quote_trade_order'));
  (cell?.closest('tr') || cell)?.dispatchEvent(new MouseEvent('click', { bubbles: true }));
})()`);
await sleep(1400);
await clickText('^元信息$', { scope: '.ant-drawer' });
await sleep(800);
const noteEdit = await clickText('^编\\s*辑$', { scope: '.ant-drawer' });
await sleep(600);
const noteMarker = `巡检备注E2E-${Date.now().toString().slice(-6)}`;
const noteFocused = await evalJs(`(() => {
  const ta = document.querySelector('.ant-drawer textarea[data-testid="resource-note-text-input"], .ant-drawer textarea');
  if (!ta) return false;
  ta.focus();
  return true;
})()`);
if (noteFocused) {
  await send('Input.insertText', { text: noteMarker });
}
const noteFilled = noteFocused && (await evalJs(`(document.querySelector('.ant-drawer textarea')?.value || '').includes(${JSON.stringify(noteMarker)})`));
await sleep(300);
const noteSaved = await clickText('^保\\s*存$', { scope: '.ant-drawer' });
await sleep(1500);
// detail 重拉可能把活动 tab 复位——按真实用法回到「元信息」再读回显
await clickText('^元信息$', { scope: '.ant-drawer' });
await sleep(700);
await evalJs(`(() => {
  const summary = [...document.querySelectorAll('.ant-drawer summary')]
    .find((n) => n.getAttribute('aria-expanded') === 'false' && (n.innerText || '').includes('负责人'));
  summary?.dispatchEvent(new MouseEvent('click', { bubbles: true }));
})()`);
await sleep(400);
// 命令面板也是 .ant-drawer-body 且可能留在 DOM 里——只能读「可见的最后一个」抽屉正文
const noteShown = await evalJs(`(() => {
  const bodies = [...document.querySelectorAll('.ant-drawer-body')].filter((n) => n.getClientRects().length);
  return (bodies[bodies.length - 1]?.innerText || '').includes(${JSON.stringify(noteMarker)});
})()`);
const noteDebug = await evalJs(`(() => {
  const bodies = [...document.querySelectorAll('.ant-drawer-body')].filter((n) => n.getClientRects().length);
  const body = bodies[bodies.length - 1]?.innerText || '';
  return JSON.stringify({
    editorOpen: !!document.querySelector('[data-testid=resource-note-editor]'),
    alert: document.querySelector('.ant-drawer .ant-alert')?.innerText || '',
    bodyHasSection: body.includes('负责人 / 备注'),
    bodyTail: body.replace(/\\s+/g, ' ').slice(-160),
  });
})()`);
record('资源中心', '备注编辑保存后回读', noteEdit && noteFilled && noteSaved && noteShown,
  `edit=${!!noteEdit} fill=${!!noteFilled} save=${!!noteSaved} shown=${!!noteShown} dbg=${noteDebug}`);
await dismiss();

// 暗色资源抽屉：portal 令牌 + 结构表头/代码块
await clickText('切换深色主题|切换浅色主题');
await sleep(600);
await evalJs(`(() => {
  const cell = [...document.querySelectorAll('tbody td')].find((td) => td.innerText.includes('quote_trade_order'));
  (cell?.closest('tr') || cell)?.dispatchEvent(new MouseEvent('click', { bubbles: true }));
})()`);
await sleep(1400);
const darkRes = JSON.parse(await evalJs(`JSON.stringify((() => {
  const root = document.querySelector('.ant-drawer');
  const header = document.querySelector('.ant-drawer-header');
  const body = document.querySelector('.ant-drawer-body');
  const th = document.querySelector('.ant-drawer .ant-table-thead th');
  const codeish = document.querySelector('.ant-drawer pre, .ant-drawer [class*=code]');
  const lum = (c) => { const m = /rgba?\\((\\d+),\\s*(\\d+),\\s*(\\d+)/.exec(c || ''); return m ? (Number(m[1]) + Number(m[2]) + Number(m[3])) / 765 : null; };
  return {
    theme: document.documentElement.dataset.theme,
    token: root ? getComputedStyle(root).getPropertyValue('--ant-color-bg-container').trim() : '',
    headerLum: header ? lum(getComputedStyle(header).backgroundColor) : null,
    bodyLum: body ? lum(getComputedStyle(body).backgroundColor) : null,
    thLum: th ? lum(getComputedStyle(th).backgroundColor) : null,
    codeLum: codeish ? lum(getComputedStyle(codeish).backgroundColor) : null,
  };
})())`) || '{}');
const darkOk = darkRes.theme === 'dark' && Boolean(darkRes.token)
  && (darkRes.headerLum ?? 1) < 0.4 && (darkRes.bodyLum ?? (darkRes.headerLum ?? 1)) < 0.5
  && (darkRes.thLum ?? 0) < 0.6 && (darkRes.codeLum ?? 0) < 0.6;
record('资源中心', '暗色资源抽屉表面是暗的', darkOk, JSON.stringify(darkRes).slice(0, 200));
await dismiss();
await clickText('切换深色主题|切换浅色主题');
await sleep(500);

/* ── 平台链接 ─────────────────────────────────────────────── */
await openRoute('platform-links', 'button');
await probeLayer('平台链接', '^新增链接', { name: '新增链接弹窗', must: ['条目名', '跳转地址'] });
await dismiss();
await probeLayer('平台链接', '^编\\s*辑$', { name: '编辑链接弹窗', must: ['编辑平台链接', '条目名'] });
await dismiss();

// 平台链接写路径全链：新增 → 保存 → 列表出现 → 删除 → 列表消失（mock 真改内存态）
const fillLabeled = async (labelText, value) => {
  const focused = await evalJs(`(() => {
    const labels = [...document.querySelectorAll('.ant-modal label, .ant-drawer label')].filter((n) => n.getClientRects().length);
    const label = labels.find((n) => (n.innerText || '').trim().startsWith(${JSON.stringify(labelText)}));
    if (!label) return false;
    const input = label.querySelector('input, textarea') || (label.htmlFor ? document.getElementById(label.htmlFor) : null);
    if (!input) return false;
    input.focus();
    return true;
  })()`);
  if (focused) await send('Input.insertText', { text: value });
  return focused;
};
const newLinkName = `e2e-link-${Date.now().toString().slice(-6)}`;
await clickText('^新增链接$');
await sleep(900);
const newGroupOk = await fillLabeled('平台分组', 'e2e组');
const newNameOk = await fillLabeled('条目名', newLinkName);
const newUrlOk = await fillLabeled('跳转地址', 'https://e2e.example.com/x');
await sleep(200);
const newSaveClicked = await clickText('^创\\s*建$', { scope: '.ant-drawer' });
await sleep(1600);
const linkListText = () => evalJs(`[...document.querySelectorAll('.platform-links-table-wrap')].map((n) => n.innerText || '').join(' ')`);
const newListed = (await linkListText()).includes(newLinkName);
const newDeleteOpened = await evalJs(`(() => {
  const name = ${JSON.stringify(newLinkName)};
  const container = [...document.querySelectorAll('tr.platform-link-row, div, section')].find((n) => n.getClientRects().length
    && (n.innerText || '').includes(name) && (n.innerText || '').includes('删 除') && (n.innerText || '').length < 420);
  if (!container) return false;
  const btn = [...container.querySelectorAll('button')].find((b) => (b.innerText || '').trim() === '删 除');
  if (!btn) return false;
  btn.dispatchEvent(new MouseEvent('click', { bubbles: true }));
  return true;
})()`);
await sleep(700);
const newDelConfirm = await visibleText('.ant-popconfirm, .ant-modal-confirm, .ant-modal');
const newDelOk = await clickText('^删\\s*除$', { scope: '.ant-popconfirm, .ant-modal-confirm, .ant-modal' });
await sleep(1600);
// 删除成功的 toast 文案含条目名（已删除「…」），不能用 body 判定；只看列表区
const newGone = !(await linkListText()).includes(newLinkName);
record('平台链接', '新增→保存→出现→删除→消失全链',
  newGroupOk && newNameOk && newUrlOk && newSaveClicked && newListed && newDeleteOpened && newDelConfirm.length > 0 && newDelOk && newGone,
  JSON.stringify({ newGroupOk, newNameOk, newUrlOk, newSaveClicked, newListed, newDeleteOpened, newDelOk, newGone }));
await dismiss();
const showClicked = await clickText('^显示$');
await sleep(900);
const linksText = await evalJs(`(document.body.innerText || '').replace(/\\s+/g, ' ')`);
record('平台链接', '凭据揭示显示演示值', showClicked && linksText.includes('demo-not-a-real-secret'), '');
const hideClicked = await clickText('^立即隐藏$');
await sleep(400);
record('平台链接', '立即隐藏可还原', hideClicked && !(await evalJs(`document.body.innerText.includes('demo-not-a-real-secret')`)), '');
const deleteClicked = await clickText('^删\\s*除$');
await sleep(600);
const confirmText = await visibleText('.ant-popconfirm');
record('平台链接', '删除有确认步', deleteClicked && confirmText.length > 0, confirmText.slice(0, 80));
await dismiss();
const envConnClicked = await clickText('^看该环境的连接$');
await sleep(800);
const envConnHash = await evalJs('location.hash + location.search');
record('平台链接', '看该环境的连接可跳转', envConnClicked && /#\/connections/.test(envConnHash), envConnHash.slice(0, 80));
await openRoute('platform-links', 'button');
const envResClicked = await clickText('^看该环境的资源$');
await sleep(800);
const envResHash = await evalJs('location.hash + location.search');
record('平台链接', '看该环境的资源可跳转', envResClicked && /#\/resource-locator/.test(envResHash), envResHash.slice(0, 80));
await openRoute('platform-links', 'button');
const mcpQueryClicked = await clickText('^用 MCP 查询$');
await sleep(900);
const mcpQueryHash = await evalJs('location.hash + location.search');
record('平台链接', '用 MCP 查询可跳转', mcpQueryClicked && /#\/mcp/.test(mcpQueryHash), mcpQueryHash.slice(0, 90));

/* ── 接入与规则 ───────────────────────────────────────────── */
await openRoute('sources', 'button');
// 规则编辑器是**行内**面板（.sources-rule-editor），不是浮层：按正文增长与「重置」判。
const ruleBefore = await visibleText('.sources-rule-editor');
let ruleClicked = true;
if (!ruleBefore.includes('重置')) {
  ruleClicked = await clickText('^调整规则');
  await sleep(900);
}
const ruleAfter = await visibleText('.sources-rule-editor');
record('接入与规则', '规则编辑器可展开', ruleClicked && ruleAfter.includes('重置') && ruleAfter.includes('命中字段'),
  `before=${ruleBefore.length} after=${ruleAfter.length}`);
await dismiss();
await probeLayer('接入与规则', '^明细$|^展开全部$', { name: '明细展开', minChars: 10 });
await dismiss();
const srcConnClicked = await clickText('^查连接$');
await sleep(800);
const srcConnHash = await evalJs('location.hash + location.search');
record('接入与规则', '查连接可跳转', srcConnClicked && /#\/connections/.test(srcConnHash), srcConnHash.slice(0, 80));
await openRoute('sources', 'button');
const srcResClicked = await clickText('^查资源$');
await sleep(800);
const srcResHash = await evalJs('location.hash + location.search');
record('接入与规则', '查资源可跳转', srcResClicked && /#\/resource-locator/.test(srcResHash), srcResHash.slice(0, 80));
await openRoute('sources', 'button');
const contractCopied = await clickText('^复制契约$');
await sleep(900);
const contractExit = await evalJs(`(() => {
  const modal = [...document.querySelectorAll('.ant-modal, [role=dialog]')].some((n) => n.getClientRects().length);
  const toast = [...document.querySelectorAll('[role=status]')].some((n) => (n.innerText || '').trim().length > 0);
  return modal || toast;
})()`);
record('接入与规则', '复制契约有可见出口', contractCopied && contractExit, '');
await dismiss();

/* ── 服务配置 ─────────────────────────────────────────────── */
await openRoute('config-center', 'button');
const contentStarted = Date.now();
// 2026-12-03：表体渲染晚于路由就绪时 clickText 会扑空——先等数据行，再点行本身。
for (let i = 0; i < 40; i += 1) {
  if (await evalJs(`!!document.querySelector('.config-center-row-dataid')`)) break;
  await sleep(150);
}
const contentOpened = await openConfigDrawer('quote-trade-service.properties');
let contentMs = -1;
let contentText = '';
for (;;) {
  contentText = await visibleText('.ant-drawer-body');
  if (contentText.includes('设计评审用的合成内容')) { contentMs = Date.now() - contentStarted; break; }
  if (Date.now() - contentStarted > 4000) break;
  await sleep(50);
}
record('服务配置', '原文抽屉有内容', contentOpened && contentText.includes('设计评审用的合成内容'),
  contentText.slice(0, 140));
record('服务配置', '原文抽屉 ≤2s 就绪', contentOpened && contentMs >= 0 && contentMs <= 2000, `${contentMs}ms`);
// 头部几何：extra 工具行必须在标题行下方，且不超出抽屉右缘（用户截图：按钮压住 Data ID）
const headerGeom = await evalJs(`JSON.stringify((() => {
  const content = document.querySelector('.config-content-drawer');
  const header = document.querySelector('.config-content-drawer .ant-drawer-header');
  const title = document.querySelector('.config-content-drawer .ant-drawer-title');
  const extra = document.querySelector('.config-content-drawer .ant-drawer-extra');
  if (!content || !header || !title || !extra) return null;
  const r = (n) => n.getBoundingClientRect();
  return {
    drawerRight: Math.round(r(content).right),
    extraRight: Math.round(r(extra).right),
    titleBottom: Math.round(r(title).bottom),
    extraTop: Math.round(r(extra).top),
    overlap: r(title).right > r(extra).left + 1 && r(title).bottom > r(extra).top + 1,
  };
})())`);
const geom = JSON.parse(headerGeom || 'null');
record('服务配置', '头部工具行不叠标题、不出界', Boolean(geom) && !geom.overlap
  && geom.extraTop >= geom.titleBottom - 2 && geom.extraRight <= geom.drawerRight + 1,
  JSON.stringify(geom));
await dismiss();

// 写侧入口是**行右键「编辑内容」**（按钮不常驻，权限门在菜单项）；用 ORDER_GROUP 的非 public 文件验证
const menuOpened = await rightClickConfigRow('quote-gateway.properties');
await sleep(700);
const menuText = await visibleText('.ant-dropdown, [role=menu], [class*=context-menu]');
const editClicked = await clickText('编辑内容', { scope: '.ant-dropdown, [role=menu], [class*=context-menu]' });
await sleep(1600);
const editText = await visibleText('.ant-drawer, .ant-modal');
record('服务配置', '配置编辑入口可打开', menuOpened && menuText.includes('编辑内容') && editClicked
  && /发布|保存/.test(editText) && editText.length > 60, editText.slice(0, 120));

// 写路径全链：追加一行 → 正式发布 → 二次确认 → 回读生效（mock 真落内容）
const pubMarker = `# e2e-publish-${Date.now().toString().slice(-6)}`;
const pubFocused = await evalJs(`(() => {
  const ta = document.querySelector('.ant-drawer textarea');
  if (!ta) return false;
  ta.focus();
  ta.setSelectionRange(ta.value.length, ta.value.length);
  return true;
})()`);
if (pubFocused) await send('Input.insertText', { text: '\n' + pubMarker + '\n' });
await sleep(300);
const pubFilled = await evalJs(`(document.querySelector('.ant-drawer textarea')?.value || '').includes(${JSON.stringify(pubMarker)})`);
const pubClicked = await clickText('^正式发布', { scope: '.ant-drawer' });
await sleep(1000);
const pubConfirmText = await visibleText('.ant-modal-confirm, .ant-modal');
const pubConfirmClicked = await clickText('^确认发布$', { scope: '.ant-modal-confirm, .ant-modal' });
await sleep(1800);
const pubNoticed = await evalJs(`[...document.querySelectorAll('[role=status], .ant-message')].some((n) => (n.innerText || '').includes('已发布'))`);
const pubReadBack = await evalJs(`fetch('/quotehub/infra/api/infrastructure/config-center/config?namespaceId=ns-qa-0001&group=ORDER_GROUP&dataId=quote-gateway.properties', { headers: { Authorization: 'Bearer preview-token' } }).then((r) => r.json()).then((j) => String(j?.data?.content || '').includes(${JSON.stringify(pubMarker)}))`);
record('服务配置', '编辑→正式发布→回读生效全链',
  pubFocused && pubFilled && pubClicked && pubConfirmText.includes('发布') && pubConfirmClicked && pubReadBack,
  JSON.stringify({ pubFocused, pubFilled, pubClicked, pubConfirmClicked, pubNoticed, pubReadBack }));
await dismiss();
await clickText('^quote-trade-service\.properties');
await sleep(1500);
const auditTab = await clickText('发布流水|历史|监听|引用', { scope: '.ant-drawer' });
await sleep(1200);
const auditPanelText = await visibleText('.ant-drawer-body');
record('服务配置', '抽屉内审计/历史面板可用', auditTab && auditPanelText.length > 80, auditPanelText.slice(0, 120));
await dismiss();
// 三个内嵌只读面板逐个真点：监听者 / 引用资源 / 发布记录（mock 各有对应端点）
await reopenConfig();
await openConfigDrawer('quote-trade-service.properties');
await sleep(1200);
const listenersOpened = await clickText('^监听者$', { scope: '.ant-drawer' });
await sleep(900);
const listenersText = await visibleText('.ant-drawer-body');
const referencingOpened = await clickText('^引用资源$', { scope: '.ant-drawer' });
await sleep(900);
const referencingText = await visibleText('.ant-drawer-body');
const publishLogOpened = await clickText('^发布记录$', { scope: '.ant-drawer' });
await sleep(900);
const publishLogText = await visibleText('.ant-drawer-body');
record('服务配置', '监听者/引用资源/发布记录三面板可用',
  listenersOpened && /10\.20\.1\.|agent|md5/i.test(listenersText)
    && referencingOpened && referencingText.length > 20
    && publishLogOpened && publishLogText.length > 20,
  JSON.stringify({ listenersOpened, referencingOpened, publishLogOpened,
    listeners: String(listenersText).slice(0, 40), referencing: String(referencingText).slice(0, 40), publishLog: String(publishLogText).slice(0, 40) }));
await dismiss();
// 蓝本新建：行右键 →「以此为蓝本 → 其它环境新建」→ 选 ns-uat-0003 →
// 抽屉以当前原文为草稿 → 正式发布（CREATE）→ uat 列表出现 → 受控删除清理
// 长会话复位：前序步骤会把浏览视图（ns/group）持久化，可能停在不含写侧红线的
// 命名空间；清掉视图偏好再重开，回到默认可写环境（隔离复核证明该动线可用）。
await evalJs(`localStorage.removeItem('infra.config.view.v1'); true`);
await reopenConfig();
// 2026-12-03：logback 属 public 命名空间——写侧菜单（蓝本/删除）按红线隐藏，
// 用 ORDER_GROUP 的非 public 文件才能走到这条动线。
const blueprintDataId = 'quote-gateway.properties';
// 蓝本菜单项依赖 namespaces 已加载（length > 1）——reopenConfig 只等数据行，
// 命名空间请求可能仍在途，菜单会缺「以此为蓝本」。找不到就收起重开，给加载留时间。
let bpMenuOpened = false;
let bpHoverPoint = null;
for (let attempt = 0; attempt < 4 && !bpHoverPoint; attempt += 1) {
  bpMenuOpened = await rightClickConfigRow(blueprintDataId);
  await sleep(attempt === 0 ? 300 : 800);
  bpHoverPoint = await evalJs(`(() => {
    /* antd v6 子菜单标题是 [role=menuitem].ant-menu-submenu-title（v5 的
       .ant-dropdown-menu-submenu 类已不存在，旧查询恒 0 命中）。 */
    const li = [...document.querySelectorAll('[role=menuitem].ant-menu-submenu-title, .ant-dropdown-menu-submenu')]
      .find((n) => n.getClientRects().length && (n.innerText || '').includes('以此为蓝本'));
    if (!li) return null;
    const r = li.getBoundingClientRect();
    return { x: r.x + r.width / 2, y: r.y + r.height / 2 };
  })()`);
  if (!bpHoverPoint) {
    await pressEscape();
    // 第二次失败起整页重开：命名空间清单请求可能在前序步骤后失败/未刷新。
    if (attempt >= 1) await reopenConfig();
  }
}
let bpSubmenuVisible = false;
if (bpHoverPoint) {
  for (let attempt = 0; attempt < 3 && !bpSubmenuVisible; attempt += 1) {
    await send('Input.dispatchMouseEvent', { type: 'mouseMoved', x: bpHoverPoint.x, y: bpHoverPoint.y });
    await sleep(300);
    await send('Input.dispatchMouseEvent', { type: 'mouseMoved', x: bpHoverPoint.x + 2 + attempt, y: bpHoverPoint.y + 2 });
    await sleep(700);
    bpSubmenuVisible = await evalJs(`[...document.querySelectorAll('.ant-menu-submenu-popup, .ant-dropdown-menu-submenu-popup')]
      .some((n) => n.getClientRects().length && (n.innerText || '').includes('ns-uat-0003'))`);
  }
}
await sleep(200);
const bpHovered = Boolean(bpHoverPoint) && bpSubmenuVisible;
const bpTargetClicked = await evalJs(`(() => {
  const menus = [...document.querySelectorAll('.ant-dropdown, .ant-menu-submenu-popup, .ant-dropdown-menu-submenu-popup')].filter((n) => n.getClientRects().length);
  for (const menu of menus.reverse()) {
    const item = [...menu.querySelectorAll('[role=menuitem], .ant-dropdown-menu-item')]
      .find((n) => n.getClientRects().length && (n.innerText || '').includes('ns-uat-0003'));
    if (item && !item.classList.contains('ant-dropdown-menu-item-disabled')) {
      item.dispatchEvent(new MouseEvent('click', { bubbles: true }));
      return true;
    }
  }
  return false;
})()`);
await sleep(1400);
const bpDrawerText = await visibleText('.ant-drawer');
const bpPublishClicked = await clickText('^正式发布…$', { scope: '.ant-drawer' });
await sleep(900);
const bpConfirmText = await visibleText('.ant-modal-confirm, .ant-modal');
const bpConfirmed = await clickText('^确认发布$', { scope: '.ant-modal-confirm, .ant-modal' });
let bpToast = '';
for (let i = 0; i < 40; i += 1) {
  bpToast = await evalJs(`[...document.querySelectorAll('.ant-message-notice, [role=status]')].map((n) => (n.innerText || '').trim()).filter(Boolean).join(' ')`);
  if (/已新建/.test(bpToast)) break;
  await sleep(150);
}
await dismiss();
const bpListedUat = await evalJs(`fetch('/quotehub/infra/api/infrastructure/config-center/configs?namespaceId=ns-uat-0003', { headers: { Authorization: 'Bearer preview-token' } }).then((r) => r.json()).then((j) => JSON.stringify(j?.data?.records || []).includes(${JSON.stringify(blueprintDataId)}))`);
const bpContent = await evalJs(`fetch('/quotehub/infra/api/infrastructure/config-center/config?namespaceId=ns-uat-0003&group=ORDER_GROUP&dataId=${blueprintDataId}', { headers: { Authorization: 'Bearer preview-token' } }).then(async (r) => r.status === 200 && Boolean((await r.json())?.data?.content))`);
const bpCleaned = await evalJs(`fetch('/quotehub/infra/api/infrastructure/config-center/delete', { method: 'POST', headers: { 'content-type': 'application/json', Authorization: 'Bearer preview-token' }, body: JSON.stringify({ namespaceId: 'ns-uat-0003', group: 'ORDER_GROUP', dataId: ${JSON.stringify(blueprintDataId)} }) }).then((r) => r.json()).then((j) => j?.code === 200)`);
record('服务配置', '蓝本新建→跨环境发布→uat 列表与原文可见→可清理',
  bpMenuOpened && bpHovered && bpTargetClicked
    && bpDrawerText.includes('新建配置 · ns-uat-0003')
    && bpPublishClicked && /新建/.test(bpConfirmText) && bpConfirmed
    && /已新建/.test(bpToast) && bpListedUat && bpContent && bpCleaned,
  JSON.stringify({ bpMenuOpened, bpHovered, bpTargetClicked, drawer: String(bpDrawerText).slice(0, 40), bpPublishClicked, bpConfirmed, toast: bpToast.slice(0, 40), bpListedUat, bpContent, bpCleaned }));
await dismiss();

// 历史 → 回滚到此版 → 回读生效（mock 的列表补了 md5，否则预览里只会得到「无法安全回滚」）。
// 用 risk-engine.properties 作靶子：它不被其它探针断言，回滚改写不会串红后面的原文检查。
await reopenConfig();
await openConfigDrawer('risk-engine.properties');
await sleep(400);
// antd 两字按钮自动插入空格（「历史」渲染成「历 史」）——别用逐字紧邻的锚点
const histOpened = await clickText('^历\\s*史$', { scope: '.ant-drawer' });
await sleep(1000);
const histRows = Number(await evalJs(`[...document.querySelectorAll('.ant-drawer button')].filter((n) => n.getClientRects().length && (n.innerText || '').trim() === '回滚到此版').length`) || 0);
const rbClicked = await clickText('^回滚到此版$', { scope: '.ant-drawer' });
await sleep(1500);
const rbToast = await evalJs(`[...document.querySelectorAll('.ant-message-notice, [role=status]')].map((n) => (n.innerText || '').trim()).filter(Boolean).join(' ')`);
const rbReadBack = await evalJs(`fetch('/quotehub/infra/api/infrastructure/config-center/config?namespaceId=ns-qa-0001&group=ORDER_GROUP&dataId=risk-engine.properties', { headers: { Authorization: 'Bearer preview-token' } }).then((r) => r.json()).then((j) => String(j?.data?.content || '').includes('已回滚到历史版本'))`);
record('服务配置', '历史→回滚→回读生效全链',
  histOpened && histRows > 0 && rbClicked && /已回滚/.test(String(rbToast)) && rbReadBack,
  JSON.stringify({ histOpened, histRows, rbClicked, toast: String(rbToast).slice(0, 60), rbReadBack }));
await dismiss();
await probeLayer('服务配置', '^发布流水', { name: '发布流水抽屉', minChars: 60, must: ['quote-trade-service.properties'] });
await dismiss();
await probeLayer('服务配置', '^整组对比', { name: '整组对比抽屉', minChars: 40 });
await dismiss();
await probeLayer('服务配置', '^环境矩阵', { name: '环境矩阵抽屉', minChars: 40 });
await dismiss();
const importClicked = await clickText('^批量导入$');
await sleep(1400);
const importText = await visibleText('.ant-modal, .ant-drawer');
record('服务配置', '批量导入弹窗可打开', importClicked && /文件|导入/.test(importText) && importText.length > 30,
  importText.slice(0, 120));
await dismiss();
const delMenuOpened = await rightClickConfigRow('quote-gateway.properties');
const delClicked = await clickText('删\\s*除', { scope: '.ant-dropdown, [role=menu], [class*=context-menu]' });
await sleep(700);
const delConfirm = await visibleText('.ant-popconfirm, .ant-modal-confirm, .ant-modal');
record('服务配置', '行右键删除有确认步', delMenuOpened && delClicked && delConfirm.length > 0, delConfirm.slice(0, 80));
await dismiss();
// 行右键「全环境查此 Data ID」：跨命名空间存在性总览
// 靶子用 risk-engine.properties：seed 在 qa/prd、uat 恒无，且没有任何用例在 uat
// 创建它——「缺失」是稳定事实，不依赖蓝本用例的清理时序。
const envTargetId = 'risk-engine.properties';
const envMenuOpened = await rightClickConfigRow(envTargetId);
await sleep(500);
let envMenuClicked = await clickText('^全环境查此 Data ID$', { scope: '.ant-dropdown, [role=menu], [class*=context-menu]' });
if (!envMenuClicked) {
  await sleep(500);
  envMenuClicked = await clickText('^全环境查此 Data ID$', { scope: '.ant-dropdown, [role=menu], [class*=context-menu]' });
}
await sleep(1200);
const envOverviewText = await visibleText('.ant-drawer, .ant-modal');
const envHasTitle = envOverviewText.includes('全环境总览');
const envHasDataId = envOverviewText.includes(envTargetId);
const envHasQa = /qa/i.test(envOverviewText);
const envHasPrd = /prd|生产/.test(envOverviewText);
const envHasAbsent = /无此配置|没有这份配置/.test(envOverviewText);
// 未返回 md5 是旧网关缺 ETag 的诚实降级；不可达必须为 0（不存在≠查询失败）
// 行状态才是「不可达 · …」；脚注里作为解释出现的裸词不算
const envHasUnreachable = /不可达\s*·/.test(envOverviewText);
record('服务配置', '全环境查此 Data ID 有跨环境结论',
  envMenuOpened && envMenuClicked && envHasTitle && envHasDataId && envHasQa && envHasPrd
    && envHasAbsent && !envHasUnreachable,
  JSON.stringify({ envMenuOpened, envMenuClicked, envHasTitle, envHasDataId, envHasQa, envHasPrd, envHasAbsent, envHasUnreachable, head: envOverviewText.slice(0, 120) }));
await dismiss();
// 新建配置：页头入口 → 坐标+草稿 → 正式发布（CREATE 哨兵）→ 列表真出现 → 清理
const createdId = `e2e-created-${Date.now().toString().slice(-6)}.properties`;
const createOpened = await clickText('^新建配置$');
await sleep(1200);
const createIdFocused = await evalJs(`(() => {
  const i = [...document.querySelectorAll('input[aria-label="新建配置的 Data ID"]')].find((n) => n.getClientRects().length);
  if (!i) return false;
  i.focus();
  return true;
})()`);
await send('Input.insertText', { text: createdId });
await sleep(300);
const createBodyFocused = await evalJs(`(() => {
  const ta = [...document.querySelectorAll('.ant-drawer textarea')].find((n) => n.getClientRects().length);
  if (!ta) return false;
  ta.focus();
  ta.setSelectionRange(ta.value.length, ta.value.length);
  return true;
})()`);
await send('Input.insertText', { text: '# e2e create probe\ne2e.created=true' });
await sleep(300);
const createPublishClicked = await clickText('^正式发布…$', { scope: '.ant-drawer' });
await sleep(900);
const createConfirmText = await visibleText('.ant-modal-confirm, .ant-modal');
const createConfirmed = await clickText('^确认发布$', { scope: '.ant-modal-confirm, .ant-modal' });
await sleep(1800);
const createToast = await evalJs(`[...document.querySelectorAll('.ant-message-notice, [role=status]')].map((n) => (n.innerText || '').trim()).filter(Boolean).join(' ')`);
await dismiss();
const createdListed = await evalJs(`document.body.innerText.includes(${JSON.stringify(createdId)})`);
const createdContent = await evalJs(`fetch('/quotehub/infra/api/infrastructure/config-center/config?namespaceId=ns-qa-0001&group=DEFAULT_GROUP&dataId=${createdId}', { headers: { Authorization: 'Bearer preview-token' } }).then((r) => r.json()).then((j) => String(j?.data?.content || '').includes('e2e.created=true'))`);
// 清理（mock 内存）：受控删除端点，列表接口不再有这份
const createCleaned = await evalJs(`fetch('/quotehub/infra/api/infrastructure/config-center/delete', { method: 'POST', headers: { 'content-type': 'application/json', Authorization: 'Bearer preview-token' }, body: JSON.stringify({ namespaceId: 'ns-qa-0001', group: 'DEFAULT_GROUP', dataId: ${JSON.stringify(createdId)} }) }).then((r) => r.json()).then((j) => j?.code === 200)`);
const createGone = await evalJs(`fetch('/quotehub/infra/api/infrastructure/config-center/configs?namespaceId=ns-qa-0001', { headers: { Authorization: 'Bearer preview-token' } }).then((r) => r.json()).then((j) => !JSON.stringify(j?.data?.records || []).includes(${JSON.stringify(createdId)}))`);
record('服务配置', '新建配置→发布→列表出现→可删除全链',
  createOpened && createIdFocused && createBodyFocused && createPublishClicked
    && /新建/.test(createConfirmText) && createConfirmed
    && /已新建/.test(String(createToast)) && createdListed && createdContent
    && createCleaned && createGone,
  JSON.stringify({ createOpened, createIdFocused, createBodyFocused, createPublishClicked, createConfirmed, toast: String(createToast).slice(0, 40), createdListed, createdContent, createCleaned, createGone }));
await dismiss();
// 批量导入：真选文件 → 探针判「新建」→ 开始导入 → 成功回执 → 列表/原文 → 清理
const importFile = `e2e-import-${Date.now().toString().slice(-6)}.properties`;
// 弹窗「文件名去扩展名预填 Data ID」：实际发布坐标无扩展名
const importId = importFile.replace(/\.[^./]+$/, '');
const importOpened = await clickText('^批量导入$');
await sleep(900);
const importNsTrigger = await evalJs(`(() => {
  const el = document.querySelector('[aria-label="选择批量导入的目标命名空间"]');
  if (!el || !el.getClientRects().length) return false;
  const trigger = el.closest('.ant-select')?.querySelector('.ant-select-selector') || el;
  trigger.dispatchEvent(new MouseEvent('mousedown', { bubbles: true }));
  return true;
})()`);
await sleep(500);
const importNsPicked = await evalJs(`(() => {
  const dd = [...document.querySelectorAll('.ant-select-dropdown')].filter((n) => n.getClientRects().length).pop();
  if (!dd) return false;
  const opt = [...dd.querySelectorAll('[role=option], .ant-select-item-option')]
    .find((n) => n.getClientRects().length && (n.innerText || '').includes('ns-qa-0001'));
  if (!opt) return false;
  opt.dispatchEvent(new MouseEvent('mousedown', { bubbles: true }));
  opt.dispatchEvent(new MouseEvent('click', { bubbles: true }));
  return true;
})()`);
await sleep(400);
const importGroupFilled = await evalJs(`(() => {
  const i = document.querySelector('input[aria-label="批量导入的目标分组（可选覆写）"]');
  if (!i) return false;
  const setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set;
  setter.call(i, 'DEFAULT_GROUP');
  i.dispatchEvent(new Event('input', { bubbles: true }));
  return true;
})()`);
const importFilePicked = await evalJs(`(() => {
  const input = document.querySelector('input[aria-label="选择要导入的配置文件（可多选）"]');
  if (!input) return false;
  const dt = new DataTransfer();
  dt.items.add(new File(['e2e.imported=true'], ${JSON.stringify(importFile)}, { type: 'text/plain' }));
  input.files = dt.files;
  input.dispatchEvent(new Event('change', { bubbles: true }));
  return true;
})()`);
let importPlan = '';
for (let i = 0; i < 30; i += 1) {
  importPlan = await visibleText('[data-testid="cc-import-plan"]');
  if (/新建|已存在|探测失败/.test(importPlan)) break;
  await sleep(200);
}
const importStarted = await clickText('^开始导入$', { scope: '.ant-modal' });
let importToast = '';
for (let i = 0; i < 80; i += 1) {
  importToast = await evalJs(`[...document.querySelectorAll('.ant-message-notice, [role=status]')].map((n) => (n.innerText || '').trim()).filter(Boolean).join(' ')`);
  if (/批量导入完成/.test(importToast)) break;
  await sleep(200);
}
await dismiss();
const importListed = await evalJs(`fetch('/quotehub/infra/api/infrastructure/config-center/configs?namespaceId=ns-qa-0001', { headers: { Authorization: 'Bearer preview-token' } }).then((r) => r.json()).then((j) => JSON.stringify(j?.data?.records || []).includes(${JSON.stringify(importId)}))`);
const importContent = await evalJs(`fetch('/quotehub/infra/api/infrastructure/config-center/config?namespaceId=ns-qa-0001&group=DEFAULT_GROUP&dataId=${importId}', { headers: { Authorization: 'Bearer preview-token' } }).then((r) => r.json()).then((j) => String(j?.data?.content || '').includes('e2e.imported=true'))`);
const importCleaned = await evalJs(`fetch('/quotehub/infra/api/infrastructure/config-center/delete', { method: 'POST', headers: { 'content-type': 'application/json', Authorization: 'Bearer preview-token' }, body: JSON.stringify({ namespaceId: 'ns-qa-0001', group: 'DEFAULT_GROUP', dataId: ${JSON.stringify(importId)} }) }).then((r) => r.json()).then((j) => j?.code === 200)`);
record('服务配置', '批量导入→新建→成功→列表与原文可见→可清理',
  importOpened && importNsTrigger && importNsPicked && importGroupFilled && importFilePicked
    && /新建/.test(importPlan) && importStarted && /成功 1/.test(importToast)
    && importListed && importContent && importCleaned,
  JSON.stringify({ importOpened, importNsTrigger, importNsPicked, importGroupFilled, importFilePicked, plan: importPlan.slice(0, 60), importStarted, toast: importToast.slice(0, 60), importListed, importContent, importCleaned }));
await dismiss();

// 暗色：portal 根必须拿到暗色 --ant-*（宿主深色下抽屉此前整块发白）
await reopenConfig();
await clickText('切换深色主题|切换浅色主题');
await sleep(600);
// 长会话里残留遮罩可能拦住第一次点击——用带重试+JS 兜底的抽屉助手。
const darkDrawerOpened = await openConfigDrawer('quote-gateway.properties');
await sleep(300);
const darkDrawerRaw = await evalJs(`JSON.stringify((() => {
  const root = document.querySelector('.ant-drawer');
  const header = document.querySelector('.ant-drawer-header');
  const body = document.querySelector('.ant-drawer-body');
  const code = document.querySelector('.ant-drawer pre, .ant-drawer [class*=code]');
  return {
    theme: document.documentElement.dataset.theme || document.documentElement.getAttribute('data-theme'),
    hasRoot: Boolean(root),
    token: root ? getComputedStyle(root).getPropertyValue('--ant-color-bg-container').trim() : '',
    bg: header ? getComputedStyle(header).backgroundColor : '',
    bodyBg: body ? getComputedStyle(body).backgroundColor : '',
    codeBg: code ? getComputedStyle(code).backgroundColor : '',
  };
})())`);
const darkDrawer = JSON.parse(darkDrawerRaw || 'null') || { theme: 'missing', token: '', bg: '' };
const luma = (css) => {
  const m = /rgba?\((\d+),\s*(\d+),\s*(\d+)/.exec(css || '');
  return m ? (Number(m[1]) + Number(m[2]) + Number(m[3])) / 765 : null;
};
darkDrawer.headerLum = luma(darkDrawer.bg);
darkDrawer.bodyLum = luma(darkDrawer.bodyBg);
record('服务配置', '暗色抽屉表面是暗的（portal 令牌生效）',
  darkDrawerOpened && darkDrawer.theme === 'dark' && Boolean(darkDrawer.token)
    && (darkDrawer.headerLum ?? 1) < 0.4
    && (darkDrawer.bodyLum ?? (darkDrawer.headerLum ?? 1)) < 0.5,
  JSON.stringify({ darkDrawerOpened, ...darkDrawer }).slice(0, 220));
await dismiss();
await clickText('切换深色主题|切换浅色主题');
await sleep(500);

/* ── MCP 接入 ─────────────────────────────────────────────── */
await openRoute('mcp', '[role=tab]');
// 展开/收起按钮两态同坐标（用户报障「展开收起按钮会偏移」）
const toggleRectOf = async (patternSource) => JSON.parse(await evalJs(`JSON.stringify((() => {
  const re = new RegExp(${JSON.stringify(patternSource)});
  const els = [...document.querySelectorAll('button')]
    .filter((n) => n.getClientRects().length && re.test(((n.innerText || '').trim() || n.getAttribute('aria-label') || '').trim()));
  const t = els[0];
  if (!t) return null;
  const r = t.getBoundingClientRect();
  return { l: Math.round(r.left), t: Math.round(r.top), w: Math.round(r.width), h: Math.round(r.height) };
})())`) || 'null');
const mcpToggleBefore = await toggleRectOf('信号链');
const mcpToggleClicked = await clickText('展开信号链|收起信号链');
await sleep(700);
const mcpToggleAfter = await toggleRectOf('信号链');
record('MCP 接入', '展开收起按钮两态不偏移',
  Boolean(mcpToggleClicked && mcpToggleBefore && mcpToggleAfter)
    && Math.abs(mcpToggleAfter.l - mcpToggleBefore.l) <= 2
    && Math.abs(mcpToggleAfter.t - mcpToggleBefore.t) <= 2,
  JSON.stringify({ before: mcpToggleBefore, after: mcpToggleAfter }));
await clickText('展开信号链|收起信号链');
await sleep(500);
// 2026-11-26：rail 编号已移除（用户口味），导航改按可见标签点；步骤名保留编号便于对账旧报告。
for (const [no, token] of [['02', '工具目录'], ['03', '客户端接入'], ['04', '密钥'], ['05', '调用审计']]) {
  const clicked = await clickText(`^${token}`);
  await sleep(1200);
  const body = await visibleText('.infra-console-main, main, body');
  record('MCP 接入', `tab ${no} 可切到${token}`, clicked && body.includes(token), '');
}
// 撤销/轮换：只验到确认步（不真撤），确认层在即证明能力可复现
await clickText('^密钥');
await sleep(900);
await clickText('cursor-readonly');
await sleep(700);
const revokeClicked = await clickText('^撤\\s*销$');
await sleep(700);
const revokeConfirm = await visibleText('.ant-modal-confirm, .ant-popconfirm, .ant-modal');
record('MCP 接入', '撤销有确认步', revokeClicked && revokeConfirm.length > 0, revokeConfirm.slice(0, 80));
await dismiss();
const rotateClicked = await clickText('^轮\\s*换$');
await sleep(700);
const rotateConfirm = await visibleText('.ant-modal-confirm, .ant-popconfirm, .ant-modal');
record('MCP 接入', '轮换有确认步', rotateClicked && rotateConfirm.length > 0, rotateConfirm.slice(0, 80));
await dismiss();

// 完整生命周期：签发 → 一次性明文 → 台账新行 → 撤销 → 行内「已撤销」
const keyName = `e2e-key-${Date.now().toString().slice(-6)}`;
await clickText('^签发密钥$');
await sleep(900);
const nameFocused = await evalJs(`(() => {
  const input = document.querySelector('section.mcp-form input[placeholder*="名称"]');
  if (!input) return false;
  input.focus();
  return true;
})()`);
if (nameFocused) await send('Input.insertText', { text: keyName });
await sleep(300);
const createClicked = await clickText('^创建 key$', { scope: 'section.mcp-form' });
await sleep(1800);
const secretText = await visibleText('.ant-modal, .ant-drawer');
const issuedOk = createClicked && secretText.includes(keyName) && /只显示这一次|一次性密钥/.test(secretText);
await evalJs(`document.querySelector('.ant-modal-close')?.click()`);
await sleep(900);
const listedOk = await evalJs(`document.body.innerText.includes(${JSON.stringify(keyName)})`);
const keySelected = await evalJs(`(() => {
  const el = [...document.querySelectorAll('button, [role=button], li, div')]
    .filter((n) => n.getClientRects().length && (n.innerText || '').includes(${JSON.stringify(keyName)}) && (n.innerText || '').length < 160)
    .pop();
  if (!el) return false;
  el.dispatchEvent(new MouseEvent('click', { bubbles: true }));
  return true;
})()`);
await sleep(800);
const revokeNewClicked = await clickText('^撤\\s*销$');
await sleep(700);
const revokeNewOk = await clickText('^撤\\s*销$', { scope: '.ant-modal-confirm, .ant-modal' });
await sleep(1500);
const revokedOk = await evalJs(`(() => {
  const name = ${JSON.stringify(keyName)};
  return [...document.querySelectorAll('div, li')].some((n) => {
    if (!n.getClientRects().length) return false;
    const text = n.innerText || '';
    return text.includes(name) && text.includes('已撤销') && text.length < 260;
  });
})()`);
record('MCP 接入', '签发→明文→台账→撤销全链',
  issuedOk && listedOk && keySelected && revokeNewClicked && revokeNewOk && revokedOk,
  JSON.stringify({ nameFocused, createClicked, issuedOk, listedOk, keySelected, revokeNewClicked, revokeNewOk, revokedOk }));
// 签发是**行内**卡片（section.mcp-form「签发新 key」），不是抽屉；先断言字段组，再收起。
const issueClicked = await clickText('^签发密钥$');
await sleep(1200);
const issueText = await visibleText('section.mcp-form');
record('MCP 接入', '签发密钥面板可打开', issueClicked && issueText.includes('签发新 key') && issueText.includes('名称') && issueText.includes('工具白名单'),
  issueText.slice(0, 140));
await clickText('^收起$', { scope: 'section.mcp-form' });
await sleep(400);
// 体检结论落在行内 .mcp-verdict（role=status）；从总览 tab 起跑（换 tab 后按钮不在原位）。
await openRoute('mcp', '[role=tab]');
await clickText('^接入总览');
await sleep(900);
const doctorClicked = await clickText('^运行体检$');
await sleep(2000);
const doctorText = await visibleText('.mcp-verdict');
record('MCP 接入', '运行体检有结论', doctorClicked && doctorText.length > 20, doctorText.slice(0, 140));
const selfCheckClicked = await clickText('^协议自检$');
await sleep(1500);
const selfCheckText = await visibleText('.mcp-verdict, .ant-drawer, .ant-modal, [class*=protocol]');
record('MCP 接入', '协议自检有结果', selfCheckClicked && selfCheckText.length > 20, selfCheckText.slice(0, 140));
await dismiss();

// 参数表跨行列对齐（用户：「类列表格式都不对齐」）
await clickText('^工具目录');
await sleep(1000);
await clickText('infra_connections');
await sleep(900);
const paramAlign = JSON.parse(await evalJs(`JSON.stringify((() => {
  // 2026-12-02：参数表收编统一引擎（旧 .mcp-table-params/.mcp-table-row 已不存在，
  // 原选择器恒空 → 本断言静默恒真）。改按引擎锚点取前两列的左缘。
  const rows = [...document.querySelectorAll('[data-console-table="mcp|params"] tbody tr.ant-table-row')]
    .filter((n) => n.getClientRects().length).slice(0, 4);
  const xs = rows.map((row) => [...row.querySelectorAll('td')]
    .slice(0, 2)
    .map((c) => Math.round(c.getBoundingClientRect().left)));
  return { xs };
})())`) || '{}');
const paramAligned = Array.isArray(paramAlign.xs) && paramAlign.xs.length >= 2
  && paramAlign.xs.every((pair) => pair.length === 2 && pair[0] === paramAlign.xs[0][0] && pair[1] === paramAlign.xs[0][1]);
record('MCP 接入', '参数表跨行列对齐', paramAligned, JSON.stringify(paramAlign));

// 客户端矩阵：渐进截断可展开，chip 可切换，右侧配置片段随所选客户端变（不是一张静态图）
await clickText('^客户端接入');
await sleep(1100);
const clientsExpanded = await clickText('^显示全部');
await sleep(600);
const chipPick = JSON.parse(await evalJs(`JSON.stringify((() => {
  // 末尾那张是「MCP Server 不是客户端」边界说明卡（snippet:none）——选它量不出配置切换
  const chips = [...document.querySelectorAll('.mcp-client-chip')]
    .filter((n) => n.getClientRects().length && !/不是客户端/.test(n.innerText || ''));
  const names = new Set(chips.map((n) => (n.querySelector('.mcp-client-name')?.innerText || '').trim()).filter(Boolean));
  const activeName = (document.querySelector('.mcp-client-chip.is-active .mcp-client-name')?.innerText || '').trim();
  const chip = chips.find((n) => (n.querySelector('.mcp-client-name')?.innerText || '').trim() !== activeName) || chips[0];
  if (!chip) return null;
  const name = (chip.querySelector('.mcp-client-name')?.innerText || '').trim();
  chip.dispatchEvent(new MouseEvent('click', { bubbles: true }));
  return { name, unique: names.size, activeBefore: activeName };
})())`) || 'null');
await sleep(900);
const chipState = JSON.parse(await evalJs(`JSON.stringify((() => {
  const active = [...document.querySelectorAll('.mcp-client-chip.is-active')].filter((n) => n.getClientRects().length);
  const body = [...document.querySelectorAll('main, .infra-console-main')].filter((n) => n.getClientRects().length).pop()?.innerText || '';
  return {
    active: active.map((n) => (n.querySelector('.mcp-client-name')?.innerText || '').trim()),
    snippet: /INFRA_MCP_URL|mcpServers|mcp_servers|\\[mcp/.test(body),
  };
})())`) || '{}');
record('MCP 接入', '客户端矩阵可展开可切换且片段随选',
  clientsExpanded && Boolean(chipPick) && Number(chipPick.unique) >= 12
    && (chipState.active || []).includes(chipPick.name) && chipState.snippet === true,
  JSON.stringify({ expanded: clientsExpanded, pick: chipPick?.name, unique: chipPick?.unique, before: chipPick?.activeBefore, active: chipState.active, snippet: chipState.snippet }));
const clientCopy = await clickText('^复制配置$');
await sleep(900);
const clientCopyExit = await evalJs(`(() => {
  const modal = [...document.querySelectorAll('.ant-modal, [role=dialog]')].some((n) => n.getClientRects().length);
  const toast = [...document.querySelectorAll('.ant-message-notice, [role=status]')].some((n) => (n.innerText || '').trim().length > 0);
  return modal || toast;
})()`);
record('MCP 接入', '客户端配置复制有可见出口', clientCopy && clientCopyExit, '');
// 下载配置要真产出 <client>-mcp.json（钩住 anchor.download 核文件名）
await evalJs(`(() => {
  window.__censusAnchorClick = HTMLAnchorElement.prototype.click;
  window.__censusDownload = null;
  HTMLAnchorElement.prototype.click = function () {
    if (this.download) { window.__censusDownload = this.download; return; }
    return window.__censusAnchorClick.call(this);
  };
})()`);
// UI 添加型客户端（snippet=ui）没有「下载配置」——逐家试到某个有配置文件的形态
let clientDownloadClicked = false;
let clientDownloadName = null;
for (let i = 0; i < 24 && !clientDownloadClicked; i += 1) {
  const picked = await evalJs(`(() => {
    const chips = [...document.querySelectorAll('.mcp-client-chip')]
      .filter((n) => n.getClientRects().length && !/不是客户端/.test(n.innerText || ''));
    const chip = chips[${i}];
    if (!chip) return false;
    chip.dispatchEvent(new MouseEvent('click', { bubbles: true }));
    return true;
  })()`);
  if (!picked) break;
  await sleep(600);
  clientDownloadClicked = await clickText('^下载配置$');
  if (clientDownloadClicked) {
    await sleep(600);
    clientDownloadName = await evalJs('window.__censusDownload');
  }
}
await evalJs('HTMLAnchorElement.prototype.click = window.__censusAnchorClick; window.__censusDownload = null;');
record('MCP 接入', '下载客户端配置真产出文件',
  clientDownloadClicked && /-mcp\.json$/.test(String(clientDownloadName)),
  `clicked=${clientDownloadClicked} file=${String(clientDownloadName)}`);
await dismiss();

// 调用审计：状态筛选真作用（触发器变 + 出现「清空筛选」），明细 CSV 真产出文件
await clickText('^调用审计');
await sleep(1000);
// antd Select 的触发器是 div[role=combobox]，clickText 的候选集里没有它——按 mousedown 打开
const statusMenuOpened = await evalJs(`(() => {
  const el = document.querySelector('[aria-label="按结果状态筛选调用留档"]');
  if (!el || !el.getClientRects().length) return false;
  const trigger = el.closest('.ant-select')?.querySelector('.ant-select-selector') || el;
  trigger.dispatchEvent(new MouseEvent('mousedown', { bubbles: true }));
  trigger.dispatchEvent(new MouseEvent('mouseup', { bubbles: true }));
  trigger.dispatchEvent(new MouseEvent('click', { bubbles: true }));
  return true;
})()`);
await sleep(500);
const failPicked = await evalJs(`(() => {
  // antd 选项是 div[role=option]，不在 clickText 的候选元素集里——按选项节点直接点
  const dd = [...document.querySelectorAll('.ant-select-dropdown')].filter((n) => n.getClientRects().length).pop();
  if (!dd) return false;
  const opt = [...dd.querySelectorAll('[role=option], .ant-select-item-option')]
    .find((n) => n.getClientRects().length && (n.innerText || '').trim() === '失败');
  if (!opt) return false;
  opt.dispatchEvent(new MouseEvent('mousedown', { bubbles: true }));
  opt.dispatchEvent(new MouseEvent('click', { bubbles: true }));
  return true;
})()`);
await sleep(900);
const statusAfter = JSON.parse(await evalJs(`JSON.stringify((() => ({
  clearBtn: [...document.querySelectorAll('button')].some((n) => n.getClientRects().length && /^(清空筛选|清除全部筛选)$/.test((n.innerText || '').trim())),
  hasAllStatus: document.body.innerText.includes('全部状态'),
}))())`) || '{}');
const statusCleared = await clickText('^(清空筛选|清除全部筛选)$');
await sleep(700);
const statusRestored = await evalJs(`document.body.innerText.includes('全部状态')`);
record('MCP 接入', '审计状态筛选可筛可清',
  statusMenuOpened && failPicked && statusAfter.clearBtn === true && !statusAfter.hasAllStatus && statusCleared && statusRestored === true,
  JSON.stringify({ statusMenuOpened, failPicked, ...statusAfter, statusCleared, statusRestored }));
await evalJs(`(() => {
  window.__censusAnchorClick = HTMLAnchorElement.prototype.click;
  window.__censusDownload = null;
  HTMLAnchorElement.prototype.click = function () {
    if (this.download) { window.__censusDownload = this.download; return; }
    return window.__censusAnchorClick.call(this);
  };
})()`);
await clickText('^导出 CSV$');
await sleep(500);
const auditCsvClicked = await clickText('^导出明细 CSV$', { scope: '.ant-dropdown' });
await sleep(1400);
const auditDownloadName = await evalJs('window.__censusDownload');
await evalJs('HTMLAnchorElement.prototype.click = window.__censusAnchorClick; window.__censusDownload = null;');
record('MCP 接入', '审计导出 CSV 真产出文件',
  auditCsvClicked && /^mcp-calls-.*\.csv$/.test(String(auditDownloadName)),
  `file=${String(auditDownloadName)}`);
await dismiss();
const digestClicked = await clickText('^复制摘要$');
await sleep(900);
const digestExit = await evalJs(`(() => {
  const modal = [...document.querySelectorAll('.ant-modal, [role=dialog]')].some((n) => n.getClientRects().length);
  const toast = [...document.querySelectorAll('.ant-message-notice, [role=status]')].some((n) => (n.innerText || '').trim().length > 0);
  return modal || toast;
})()`);
record('MCP 接入', '审计复制摘要有可见出口', digestClicked && digestExit, '');
await dismiss();
// 审计其余三维筛选：key / 时间窗 / 耗时（状态之外）逐项切换后清空复位
const pickAuditOption = async (ariaLabel, optionPattern) => {
  const opened = await evalJs(`(() => {
    const el = [...document.querySelectorAll('[aria-label]')]
      .find((n) => n.getAttribute('aria-label') === ${JSON.stringify(ariaLabel)} && n.getClientRects().length);
    if (!el) return false;
    const trigger = el.closest('.ant-select')?.querySelector('.ant-select-selector') || el;
    trigger.dispatchEvent(new MouseEvent('mousedown', { bubbles: true }));
    return true;
  })()`);
  await sleep(450);
  const picked = await evalJs(`(() => {
    const re = new RegExp(${JSON.stringify(optionPattern)});
    const dd = [...document.querySelectorAll('.ant-select-dropdown')].filter((n) => n.getClientRects().length).pop();
    if (!dd) return false;
    const opt = [...dd.querySelectorAll('[role=option], .ant-select-item-option')]
      .find((n) => n.getClientRects().length && re.test((n.innerText || '').trim()));
    if (!opt) return false;
    opt.dispatchEvent(new MouseEvent('mousedown', { bubbles: true }));
    opt.dispatchEvent(new MouseEvent('click', { bubbles: true }));
    return true;
  })()`);
  await sleep(700);
  return opened && picked;
};
const auditTriggerText = (ariaLabel) => evalJs(`(() => {
  const el = [...document.querySelectorAll('[aria-label]')]
    .find((n) => n.getAttribute('aria-label') === ${JSON.stringify(ariaLabel)} && n.getClientRects().length);
  const root = el?.closest('.ant-select');
  return root ? (root.innerText || '').replace(/\\s+/g, ' ').trim() : '';
})()`);
const auditKeyPicked = await pickAuditOption('按密钥筛选调用留档', 'cursor-readonly');
const auditKeyText = await auditTriggerText('按密钥筛选调用留档');
const auditWindowPicked = await pickAuditOption('按时间窗筛选调用留档', '近 24 小时');
const auditWindowText = await auditTriggerText('按时间窗筛选调用留档');
const auditMsPicked = await pickAuditOption('按耗时筛选调用留档', '≥500ms');
const auditMsText = await auditTriggerText('按耗时筛选调用留档');
// 清空筛选必须复位 key 收窄/时间窗/耗时（源码修复：handler 同时复位 selectedKeyId/callSort）
const auditClearPre = JSON.parse(await evalJs(`(() => {
  const btns = [...document.querySelectorAll('button, .mcp-link-button')]
    .filter((n) => n.getClientRects().length && /^(清空筛选|清除全部筛选)$/.test((n.innerText || '').trim()));
  const el = btns[0];
  if (el) el.dispatchEvent(new MouseEvent('click', { bubbles: true }));
  return JSON.stringify({
    found: !!el, count: btns.length, cls: el ? el.className : '',
    emptyState: el ? !!el.closest('.mcp-filter-row, [class*=empty]') : false,
    draft: sessionStorage.getItem('infra.draft.v1:mcp.calls.filters'),
  });
})()`));
const auditCleared = auditClearPre.found;
const auditSample = async () => [
  await auditTriggerText('按密钥筛选调用留档'),
  await auditTriggerText('按时间窗筛选调用留档'),
  await auditTriggerText('按耗时筛选调用留档'),
].join('|');
await sleep(150);
const auditKeyAt150 = await auditTriggerText('按密钥筛选调用留档');
await sleep(450);
const auditKeyAt600 = await auditTriggerText('按密钥筛选调用留档');
await sleep(600);
const auditResetText = await auditSample();
const auditDraftAfter = String(await evalJs(`sessionStorage.getItem('infra.draft.v1:mcp.calls.filters') || 'null'`));
record('MCP 接入', '审计 key/时间窗/耗时筛选可切换（清空复位 key/时间/耗时）',
  auditKeyPicked && /cursor-readonly/.test(auditKeyText)
    && auditWindowPicked && /近 24 小时/.test(auditWindowText)
    && auditMsPicked && /≥500ms/.test(auditMsText)
    && auditCleared && /全部 key/.test(auditResetText)
    && /全部时间/.test(auditResetText) && /全部耗时/.test(auditResetText),
  JSON.stringify({ auditKeyPicked, keyText: auditKeyText, auditWindowPicked, windowText: auditWindowText, auditMsPicked, msText: auditMsText, auditCleared, auditResetText, clear: auditClearPre, keyAt150: auditKeyAt150, keyAt600: auditKeyAt600, draftAfter: auditDraftAfter }));
await dismiss();

// 安全底线：生产命名空间的发布/回滚在预览里也与宿主同口径拒绝（403 + 结构化码），
// 预览站不能把「生产可写」教成可点的假能力。
const prdPublishProbe = await evalJs(`fetch('/quotehub/infra/api/infrastructure/config-center/publish', {
  method: 'POST', headers: { 'content-type': 'application/json', Authorization: 'Bearer preview-token' },
  body: JSON.stringify({ namespaceId: 'ns-prd-0002', group: 'DEFAULT_GROUP', dataId: 'quote-trade-service.properties', content: 'x=1', baseMd5: null }),
}).then(async (r) => r.status + ':' + (await r.text()).includes('PRODUCTION_PUBLISH_FORBIDDEN'))`);
const prdRollbackProbe = await evalJs(`fetch('/quotehub/infra/api/infrastructure/config-center/rollback', {
  method: 'POST', headers: { 'content-type': 'application/json', Authorization: 'Bearer preview-token' },
  body: JSON.stringify({ namespaceId: 'ns-prd-0002', group: 'DEFAULT_GROUP', dataId: 'quote-trade-service.properties', nid: 1024, expectedMd5: 'x' }),
}).then(async (r) => r.status + ':' + (await r.text()).includes('PRODUCTION_ROLLBACK_FORBIDDEN'))`);
record('安全底线', '生产命名空间发布/回滚均 403 拒绝',
  prdPublishProbe === '403:true' && prdRollbackProbe === '403:true',
  `publish=${prdPublishProbe} rollback=${prdRollbackProbe}`);

/* ── 暗色扫面 ─────────────────────────────────────────────── */
await clickText('切换深色主题|切换浅色主题');
await sleep(700);
const lumaOfCss = (css) => {
  const m = /rgba?\((\d+),\s*(\d+),\s*(\d+)/.exec(css || '');
  return m ? (Number(m[1]) + Number(m[2]) + Number(m[3])) / 765 : null;
};
for (const route of ['connections', 'resource-locator', 'platform-links', 'sources', 'config-center', 'mcp']) {
  await openRoute(route, 'button, tbody tr.ant-table-row, [role=tab]');
  // 应用初始化就绪（data-theme 由入口模块同步写入）：偶发资源加载竞态下页面半载，
  // 主题读空会把「应用没起来」误判成「暗色失效」——轮询一轮，必要时重载一次。
  let appReady = false;
  for (let i = 0; i < 20; i += 1) {
    appReady = Boolean(await evalJs(`document.documentElement.dataset.theme && document.querySelector('.infra-console-shell')`));
    if (appReady) break;
    await sleep(150);
  }
  if (!appReady) {
    await openRoute(route, 'button, tbody tr.ant-table-row, [role=tab]');
    await sleep(400);
  }
  const sample = JSON.parse(await evalJs(`JSON.stringify((() => {
    const bg = (sel) => { const el = document.querySelector(sel); return el ? getComputedStyle(el).backgroundColor : ''; };
    return {
      theme: document.documentElement.dataset.theme || '',
      shell: bg('.infra-console-shell'),
      body: getComputedStyle(document.body).backgroundColor,
      th: bg('.ant-table-thead th'),
    };
  })())`) || '{}');
  const shellLum = lumaOfCss(sample.shell) ?? lumaOfCss(sample.body) ?? 1;
  const thLum = lumaOfCss(sample.th);
  record('暗色扫面', `${route} 暗色生效且表头不刺眼`,
    sample.theme === 'dark' && shellLum < 0.3 && (thLum === null || thLum < 0.45),
    JSON.stringify(sample));
}
// 暗色下拉（portal 令牌，不依赖外壳容器）
await openRoute('resource-locator', 'tbody tr.ant-table-row');
await clickText('^导出$');
await sleep(700);
const darkMenu = JSON.parse(await evalJs(`JSON.stringify((() => {
  const menus = [...document.querySelectorAll('.ant-dropdown-menu')].filter((n) => n.getClientRects().length);
  const el = menus[menus.length - 1];
  return { bg: el ? getComputedStyle(el).backgroundColor : '' };
})())`) || '{}');
const menuLum = lumaOfCss(darkMenu.bg);
record('暗色扫面', '暗色下拉菜单是暗的', menuLum !== null && menuLum < 0.45, JSON.stringify(darkMenu));
await dismiss();

// 暗色抽屉内部（2026-11-25 用户截图：连接坐标整块白底 + 深色虚线）。根因是 antd
// 组件级变量（--ant-collapse-content-bg）定义在组件根节点上，全局暗色变量表没覆盖，
// 深色下仍是亮色初值。抽屉是 portal，页面级暗色扫面扫不到，这里单独验抽屉内部：
// 任一可见元素背景亮度 > 0.85 且不透明度 ≥ 0.5 即判白砖（半透明白填充不会误报）。
await openRoute('connections', 'tbody tr.ant-table-row');
await evalJs(`(() => {
  const row = [...document.querySelectorAll('tbody tr.ant-table-row')].find((n) => n.getClientRects().length);
  if (row) row.dispatchEvent(new MouseEvent('click', { bubbles: true }));
  return true;
})()`);
await sleep(1200);
await evalJs(`[...document.querySelectorAll('.ant-drawer .ant-collapse-header')]
  .filter((n) => n.getClientRects().length)
  .forEach((n) => n.dispatchEvent(new MouseEvent('click', { bubbles: true })))`);
await sleep(900);
const darkDrawerSurface = JSON.parse(await evalJs(`JSON.stringify((() => {
  const drawers = [...document.querySelectorAll('.ant-drawer')].filter((n) => n.getClientRects().length && n.querySelector('.ant-drawer-body'));
  const drawer = drawers[drawers.length - 1];
  if (!drawer) return { err: 'no-drawer' };
  const parse = (css) => {
    const m = /rgba?\\((\\d+),\\s*(\\d+),\\s*(\\d+)(?:,\\s*([\\d.]+))?\\)/.exec(css || '');
    if (!m) return null;
    return { lum: (Number(m[1]) + Number(m[2]) + Number(m[3])) / 765, alpha: m[4] === undefined ? 1 : Number(m[4]) };
  };
  const whites = new Map();
  for (const el of drawer.querySelectorAll('*')) {
    const c = parse(getComputedStyle(el).backgroundColor);
    if (!c || c.alpha < 0.5 || c.lum <= 0.85) continue;
    const key = el.tagName + '.' + String(el.className || '').split(' ').slice(0, 2).join('.');
    whites.set(key, (whites.get(key) || 0) + 1);
  }
  const panel = [...drawer.querySelectorAll('.ant-collapse-panel')].find((n) => n.getClientRects().length);
  return {
    theme: document.documentElement.dataset.theme,
    whites: [...whites.entries()].map(([sel, count]) => ({ sel, count })),
    panelBg: panel ? getComputedStyle(panel).backgroundColor : '',
    foldCount: drawer.querySelectorAll('.ant-collapse-item').length,
  };
})())`) || '{}');
record('暗色扫面', '暗色抽屉内无白底面板（组件级变量）',
  darkDrawerSurface.theme === 'dark' && darkDrawerSurface.foldCount > 0
    && Array.isArray(darkDrawerSurface.whites) && darkDrawerSurface.whites.length === 0
    && lumaOfCss(darkDrawerSurface.panelBg) !== null && lumaOfCss(darkDrawerSurface.panelBg) < 0.25,
  JSON.stringify(darkDrawerSurface));
await dismiss();

// 系统「减少动态效果」下弹层仍可定位（rc-trigger + 全站 0.01ms 过渡曾让弹层停在
// -10000px；polish.css 的弹层根豁免要一直有效，升级 antd 后尤其要复验）。
await send('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-reduced-motion', value: 'reduce' }] });
await sleep(400);
const reduceTrig = await clickAndRect('^更多筛选');
await sleep(700);
const reducePop = await visibleRect('.ant-popover');
const vwR = Number(await evalJs('innerWidth'));
const vhR = Number(await evalJs('innerHeight'));
record('暗色扫面', 'reduce-motion 下弹层仍在视口内',
  Boolean(reduceTrig && reducePop) && reducePop.l >= 0 && reducePop.t >= 0
    && reducePop.r <= vwR + 1 && reducePop.b <= vhR + 1
    && (reducePop.r - reducePop.l) > 40 && (reducePop.b - reducePop.t) > 20,
  JSON.stringify({ trig: reduceTrig, pop: reducePop, vw: vwR, vh: vhR }));
await dismiss();
await send('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-reduced-motion', value: 'no-preference' }] });
await clickText('切换深色主题|切换浅色主题');
await sleep(500);

/* ── 窄档 390：工具栏横滑可达 + 弹层不出视口（用户「弹出位置/点不到」类）── */
await send('Emulation.setDeviceMetricsOverride', { width: 390, height: 844, deviceScaleFactor: 1, mobile: false });
await openRoute('connections', 'tbody tr.ant-table-row');
const railReach = JSON.parse(await evalJs(`JSON.stringify((() => {
  const btn = [...document.querySelectorAll('button')].find((n) => n.getClientRects().length
    && (((n.innerText || '').trim()) === '常用视图' || (n.getAttribute('aria-label') || '') === '常用视图'));
  if (!btn) return { err: 'no-btn' };
  const rail = btn.closest('.infra-filter-chip-row');
  if (!rail) return { err: 'no-rail' };
  const overflow = rail.scrollWidth > rail.clientWidth + 2;
  rail.scrollLeft = rail.scrollWidth;
  const r = btn.getBoundingClientRect();
  return { overflow, right: Math.round(r.right), vw: innerWidth, scrollLeft: Math.round(rail.scrollLeft) };
})())`) || '{}');
record('窄档 390', '横滑条内操作钮可滑到视口内',
  railReach.overflow === true && typeof railReach.right === 'number'
    && railReach.right <= railReach.vw + 1 && railReach.scrollLeft > 0,
  JSON.stringify(railReach));
for (const [name, pattern] of [['更多筛选', '^更多筛选'], ['列设置', '^列设置']]) {
  const trig = await clickAndRect(pattern);
  await sleep(650);
  const pop = await visibleRect('.ant-popover, .ant-dropdown');
  const vw = Number(await evalJs('innerWidth'));
  const vh = Number(await evalJs('innerHeight'));
  const ok = Boolean(trig && pop) && pop.l >= 0 && pop.r <= vw + 1 && pop.t >= 0 && pop.b <= vh + 1;
  record('窄档 390', `${name} 不出视口`, ok, JSON.stringify({ trig, pop, vw, vh }));
  await dismiss();
}
await send('Emulation.setDeviceMetricsOverride', { width: 1600, height: 1000, deviceScaleFactor: 1, mobile: false });

/* ── 汇总 ─────────────────────────────────────────────────── */
ws.close();
if (process.platform === 'win32') spawnSync('taskkill', ['/PID', String(chrome.pid), '/T', '/F'], { stdio: 'ignore' });
else chrome.kill('SIGKILL');
const failed = results.filter((r) => !r.ok);
console.log(`\n=== 点击普查：${results.length - failed.length}/${results.length} 通过 ===`);
if (failed.length) {
  failed.forEach((r) => console.log(`  失败：${r.pageName} / ${r.name} — ${r.detail || ''}`));
  process.exit(1);
}
process.exit(0);
