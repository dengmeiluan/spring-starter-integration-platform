#!/usr/bin/env node
/**
 * 「减少动效」弹层可达性门禁（2026-11-25）。
 *
 * 用户实报：系统开启「减少动态效果」后，antd 弹层停在视口外（inset:-4850/-7640）。
 * 根因（最小页 + 本页双层复现）：`polish.css` 的全局 reduce 兜底只写
 * `transition-duration:0.01ms`，浏览器按默认 `transition-property:all` 生效，
 * rc-trigger 的 onAlign 复位测距（left=0/top=0）也变成过渡，读到旧坐标，
 * offset 反复累加后弹层飞出视口。修法：弹层根只保留 opacity 过渡。
 *
 * 判据（同一 MCP 页筛选 Select，reduce / 常规两档 + 负控）：
 *   ① reduce：弹层存在且矩形完整落在视口内；
 *   ② reduce：弹层根 computed transition-property 为 opacity（证明豁免规则在生效，
 *      不是恰好没触发缺陷）；
 *   ③ 常规档：弹层同样落在视口内（修复不得回退常规动效路径）；
 *   ④ 负控：注入旧规则（all + 0.01ms）后重开，弹层必须飞出视口——证明判据会咬。
 *
 * 前置：npm run build；Chrome --remote-debugging-port=9333。
 * 用法：npm run verify:reduce-motion
 */
import process from 'node:process';
import { spawn } from 'node:child_process';
import { setTimeout as sleep } from 'node:timers/promises';

const CDP_HOST = process.env.CDP_HOST || '127.0.0.1';
const CDP_PORT = Number(process.env.CDP_PORT || 9333);
import { previewPort } from './previewPort.mjs';

const PREVIEW_PORT = previewPort(8885);
const BASE = `http://${CDP_HOST}:${PREVIEW_PORT}/index.html`;
const TRIGGER = '[aria-label="按读写性质筛选工具"]';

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
const click = async (selector) => {
  const point = await evalJs(`(() => { const el = document.querySelector('${selector}'); if (!el) return null; const r = el.getBoundingClientRect(); return { x: r.x + r.width / 2, y: r.y + r.height / 2 }; })()`);
  if (!point) return false;
  for (const type of ['mousePressed', 'mouseReleased']) {
    await send('Input.dispatchMouseEvent', { type, x: point.x, y: point.y, button: 'left', clickCount: 1 });
  }
  return true;
};
const esc = async () => {
  for (const type of ['keyDown', 'keyUp']) {
    await send('Input.dispatchKeyEvent', { type, key: 'Escape', code: 'Escape', windowsVirtualKeyCode: 27 });
  }
  await sleep(450);
};
const openPopup = async () => {
  /* 2026-12-03：TRIGGER 命中的是 antd Select 的内部 input（0 尺寸/不可点），
     真实点击面是外层 .ant-select。改点容器中心。 */
  const point = await evalJs(`(() => {
    const t = document.querySelector('${TRIGGER}');
    const el = t?.closest('.ant-select') || t;
    if (!el) return null;
    const r = el.getBoundingClientRect();
    return { x: r.x + r.width / 2, y: r.y + r.height / 2 };
  })()`);
  if (point) {
    for (const type of ['mousePressed', 'mouseReleased']) {
      await send('Input.dispatchMouseEvent', { type, x: point.x, y: point.y, button: 'left', clickCount: 1 });
    }
  }
  await sleep(750);
  return evalJs(`(() => {
    const el = document.querySelector('.ant-select-dropdown:not(.ant-select-dropdown-hidden)');
    if (!el) return null;
    const cs = getComputedStyle(el);
    const r = el.getBoundingClientRect();
    return { inset: (el.getAttribute('style') || '').match(/inset:[^;]+/)?.[0] || '',
      x: Math.round(r.x), y: Math.round(r.y), w: Math.round(r.width), h: Math.round(r.height),
      opacity: cs.opacity, visible: cs.visibility, property: cs.transitionProperty,
      vw: window.innerWidth, vh: window.innerHeight };
  })()`);
};
const insideViewport = (p) => Boolean(p) && p.w > 0 && p.h > 0
  && p.x >= 0 && p.y >= 0 && p.x + p.w <= p.vw + 1 && p.y + p.h <= p.vh + 1;

await send('Runtime.enable');
await send('Page.enable');
await send('Page.navigate', { url: `${BASE}?rm-boot=1#/connections` });
await sleep(1500);
await evalJs(`localStorage.setItem('quote-hub-admin-auth', JSON.stringify({ state: { token: 'reduce-check' }, version: 0 }))`);

const goto = async (mode, salt) => {
  await send('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-reduced-motion', value: mode }] });
  await send('Page.navigate', { url: `${BASE}?rm=${mode}-${salt}&mcp-tab=tools#/mcp` });
  for (let i = 0; i < 40; i += 1) {
    await sleep(300);
    if (await evalJs(`!!document.querySelector('${TRIGGER}')`)) return true;
  }
  return false;
};

console.log('=== 减少动效弹层可达性（MCP 页筛选 Select） ===');

const reduceReady = await goto('reduce', Date.now());
record('reduce 档页面就绪', reduceReady);
let reducedPopup = null;
if (reduceReady) {
  reducedPopup = await openPopup();
  record('reduce 档弹层落在视口内', insideViewport(reducedPopup),
    reducedPopup ? `inset=${reducedPopup.inset} rect=${reducedPopup.x},${reducedPopup.y} ${reducedPopup.w}x${reducedPopup.h} vp=${reducedPopup.vw}x${reducedPopup.vh}` : '弹层未出现');
  record('reduce 档弹层仅保留 opacity 过渡', String(reducedPopup?.property || '') === 'opacity',
    `transition-property=${reducedPopup?.property}`);
  record('reduce 档弹层可见', Number(reducedPopup?.opacity) >= 0.99 && reducedPopup?.visible === 'visible',
    `opacity=${reducedPopup?.opacity} visibility=${reducedPopup?.visible}`);
  await esc();
  record('reduce 档 Esc 可关闭', await evalJs(`!document.querySelector('.ant-select-dropdown:not(.ant-select-dropdown-hidden)')`));

  // 负控：注入旧规则。判据必须咬住——弹层应飞出视口。
  await evalJs(`(() => {
    const s = document.createElement('style');
    s.id = 'rm-negative-control';
    s.textContent = '@media (prefers-reduced-motion: reduce){ :where(.ant-select-dropdown){ transition-property: all !important; transition-duration: 0.01ms !important; } }';
    document.head.appendChild(s);
  })()`);
  const broken = await openPopup();
  record('负控：旧规则下弹层确实越界', Boolean(broken) && !insideViewport(broken),
    broken ? `rect=${broken.x},${broken.y} ${broken.w}x${broken.h}` : '弹层未出现');
  await esc();
  await evalJs(`document.getElementById('rm-negative-control')?.remove()`);
  const restored = await openPopup();
  record('负控撤除后恢复', insideViewport(restored),
    restored ? `rect=${restored.x},${restored.y}` : '弹层未出现');
  await esc();
}

const normalReady = await goto('no-preference', Date.now());
record('常规档页面就绪', normalReady);
if (normalReady) {
  const normalPopup = await openPopup();
  record('常规档弹层落在视口内', insideViewport(normalPopup),
    normalPopup ? `rect=${normalPopup.x},${normalPopup.y} ${normalPopup.w}x${normalPopup.h}` : '弹层未出现');
  await esc();
}

const failed = results.filter((r) => !r.ok);
console.log(`\n=== 汇总：${results.length - failed.length}/${results.length} 通过 ===`);
preview.kill();
if (failed.length) {
  failed.forEach((r) => console.log(`  - ${r.name}`));
  process.exitCode = 1;
}
ws.close();
