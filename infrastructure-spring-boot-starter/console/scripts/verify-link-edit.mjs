#!/usr/bin/env node
/**
 * 平台链接「编辑保存」全链（2026-11-25，用户要求「全部板块全部能力可复现点击」）。
 *
 * 长套件 verify:clicks 里试过两次：两字按钮插空格（保存→保 存）和 antd Form state
 * （原生 setter 不进 state，保存仍是旧名）都踩中后，留在 119 项长跑里会被发版换包的
 * 竞态叠成假红。这里单独成脚本：新增 → 编辑改名 → 列表更名 → 删除 → 消失。
 *
 * 与 verify:clicks 共用互斥锁：两者都真改同一份预览 mock 内存态，并发会互删数据。
 * 前置：npm run build && FLAT_PREVIEW_PORT=8898 npm run preview。
 */
import { spawn, spawnSync } from 'node:child_process';
import { readFileSync, writeFileSync, unlinkSync, rmSync } from 'node:fs';
import { setTimeout as sleep } from 'node:timers/promises';

import { previewPort } from './previewPort.mjs';

const PORT = previewPort();
let DP = Number(process.env.LINK_EDIT_DEBUG_PORT || 9601);
for (let i = 0; i < 20; i += 1) {
  try { await fetch(`http://127.0.0.1:${DP}/json/version`); DP += 1; } catch { break; }
}

const LOCK_FILE = `${process.cwd()}/.tmp-click-census.lock`;
let locked = false;
try {
  const holder = Number(String(readFileSync(LOCK_FILE, 'utf8')).trim());
  if (holder && holder !== process.pid) {
    try {
      process.kill(holder, 0);
      console.error(`  ✗ 已有普查/编辑验证在跑（pid ${holder}）——并发共用预览 mock 会互相删数据，稍后重试`);
      process.exit(4);
    } catch { /* 持有者已死，接管 */ }
  }
} catch { /* 无锁 */ }
writeFileSync(LOCK_FILE, String(process.pid));
locked = true;
const releaseLock = () => {
  if (!locked) return;
  try {
    if (Number(String(readFileSync(LOCK_FILE, 'utf8')).trim()) === process.pid) unlinkSync(LOCK_FILE);
  } catch { /* ignore */ }
  locked = false;
};
process.on('exit', releaseLock);

try {
  const probe = await fetch(`http://127.0.0.1:${PORT}/index.html`);
  if (!probe.ok) throw new Error(String(probe.status));
} catch {
  console.error(`  ✗ 预览站未启动（http://127.0.0.1:${PORT}/index.html）`);
  process.exit(1);
}

setTimeout(() => {
  console.log('  ✗ WATCHDOG');
  try {
    if (typeof chrome !== 'undefined' && chrome.pid) {
      spawnSync('taskkill', ['/PID', String(chrome.pid), '/T', '/F'], { stdio: 'ignore' });
    }
  } catch { /* ignore */ }
  process.exit(3);
}, 120000);

const profileDir = process.cwd() + `/.tmp-chrome-linkedit-${process.pid}`;
try { rmSync(profileDir, { recursive: true, force: true }); } catch { /* ignore */ }
const chrome = spawn('C:/Program Files/Google/Chrome/Application/chrome.exe', [
  '--remote-debugging-port=' + DP, '--headless=new', '--no-first-run', '--no-sandbox',
  '--user-data-dir=' + profileDir, 'about:blank',
], { stdio: 'ignore' });

let page = null;
for (let i = 0; i < 40 && !page; i += 1) {
  try {
    page = (await (await fetch(`http://127.0.0.1:${DP}/json/list`)).json()).find((t) => t.type === 'page');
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
// 弹层位置断言虽不在此脚本，仍钉标准动效模式（见 verify-click-census 头注释）
await send('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-reduced-motion', value: 'no-preference' }] });
await send('Page.addScriptToEvaluateOnNewDocument', {
  source: `localStorage.setItem('quote-hub-admin-auth', JSON.stringify({state:{token:'preview-token'},version:0}));
           if (!localStorage.getItem('infra.console.prefs.v1')) localStorage.setItem('infra.console.prefs.v1', JSON.stringify({ state: { theme: 'light' }, version: 1 }));`,
});

const results = [];
const record = (name, ok, detail = '') => {
  results.push({ name, ok, detail });
  console.log(`  ${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` — ${detail}` : ''}`);
};

const clickText = async (patternSource, { scope = 'body' } = {}) => evalJs(`(() => {
  const re = new RegExp(${JSON.stringify(patternSource)});
  const roots = [...document.querySelectorAll(${JSON.stringify(scope)})].filter((n) => n.getClientRects().length);
  const root = roots[roots.length - 1] || document.body;
  const candidates = [...root.querySelectorAll('button, [role=button], [role=menuitem], [role=tab], a, li')]
    .filter((el) => el.getClientRects().length && re.test(((el.innerText || '').trim() || el.getAttribute('aria-label') || '').trim()));
  const inner = candidates.filter((el) => !candidates.some((other) => other !== el && el.contains(other)));
  const target = inner[0] || candidates[0];
  if (!target) return false;
  target.dispatchEvent(new MouseEvent('click', { bubbles: true }));
  return true;
})()`);

const dismiss = async () => {
  for (let round = 0; round < 3; round += 1) {
    await evalJs(`(() => {
      const masks = [...document.querySelectorAll('.ant-drawer-mask, .ant-modal-mask')].filter((n) => n.getClientRects().length);
      const top = masks[masks.length - 1];
      if (top) top.dispatchEvent(new MouseEvent('click', { bubbles: true }));
      for (const sel of ['.ant-drawer-close', '.ant-modal-close']) {
        const el = [...document.querySelectorAll(sel)].find((n) => n.getClientRects().length);
        if (el) { el.click(); return; }
      }
      document.body.dispatchEvent(new MouseEvent('mousedown', { bubbles: true, clientX: 2, clientY: 2 }));
      document.body.dispatchEvent(new MouseEvent('mouseup', { bubbles: true, clientX: 2, clientY: 2 }));
    })()`);
    await send('Input.dispatchKeyEvent', { type: 'keyDown', key: 'Escape', code: 'Escape', windowsVirtualKeyCode: 27 });
    await send('Input.dispatchKeyEvent', { type: 'keyUp', key: 'Escape', code: 'Escape', windowsVirtualKeyCode: 27 });
    await sleep(250);
  }
};

/** 按 Form.Item 标签定位控件并真实键入（原生 setter 不进 antd Form state）。 */
const typeLabeled = async (labelText, value, { replace = false } = {}) => {
  const focused = await evalJs(`(() => {
    const roots = [...document.querySelectorAll('.ant-drawer, .ant-modal')].filter((n) => n.getClientRects().length);
    const root = roots[roots.length - 1];
    if (!root) return false;
    const labels = [...root.querySelectorAll('label')].filter((n) => n.getClientRects().length);
    const label = labels.find((n) => (n.innerText || '').trim().startsWith(${JSON.stringify(labelText)}));
    if (!label) return false;
    const input = label.querySelector('input, textarea') || (label.htmlFor ? document.getElementById(label.htmlFor) : null);
    if (!input) return false;
    input.focus();
    ${replace ? 'input.select();' : ''}
    return true;
  })()`);
  if (focused) await send('Input.insertText', { text: value });
  await sleep(200);
  return focused;
};

const listText = () => evalJs(`[...document.querySelectorAll('.platform-links-table-wrap')].map((n) => n.innerText || '').join(' ')`);

await send('Page.navigate', { url: `http://127.0.0.1:${PORT}/index.html?t=${Date.now()}#/platform-links` });
for (let i = 0; i < 48; i += 1) {
  const ready = await evalJs(`location.hash === '#/platform-links'
    && !document.querySelector('.ant-skeleton')
    && document.body.innerText.includes('新增链接')`);
  if (ready) break;
  await sleep(250);
}
await sleep(600);

const name = `e2e-edit-${Date.now().toString().slice(-6)}`;
const renamed = `${name}-v2`;
const created = await clickText('^新增链接$');
await sleep(800);
const groupOk = await typeLabeled('平台分组', 'e2e编辑组');
const nameOk = await typeLabeled('条目名', name);
const urlOk = await typeLabeled('跳转地址', 'https://e2e.example.com/edit');
await sleep(200);
const saveCreate = await clickText('^创\\s*建$', { scope: '.ant-drawer' });
await sleep(1500);
const listedAfterCreate = (await listText()).includes(name);
record('新增链接可创建并出现在列表', created && groupOk && nameOk && urlOk && saveCreate && listedAfterCreate,
  JSON.stringify({ created, groupOk, nameOk, urlOk, saveCreate, listedAfterCreate }));

const editOpened = await evalJs(`(() => {
  const name = ${JSON.stringify(name)};
  const container = [...document.querySelectorAll('div, section')].find((n) => n.getClientRects().length
    && (n.innerText || '').includes(name)
    && [...n.querySelectorAll('button')].some((b) => (b.innerText || '').trim() === '编 辑')
    && (n.innerText || '').length < 480);
  if (!container) return false;
  const btn = [...container.querySelectorAll('button')].find((b) => (b.innerText || '').trim() === '编 辑');
  if (!btn) return false;
  btn.dispatchEvent(new MouseEvent('click', { bubbles: true }));
  return true;
})()`);
await sleep(1000);
const renameTyped = await typeLabeled('条目名', renamed, { replace: true });
// antd 两字按钮插空格：「保存」渲染为「保 存」
const saved = await clickText('^保\\s*存$', { scope: '.ant-drawer' });
let toast = '';
for (let i = 0; i < 30; i += 1) {
  toast = await evalJs(`[...document.querySelectorAll('.ant-message-notice, [role=status]')].map((n) => (n.innerText || '').trim()).filter(Boolean).join(' ')`);
  if (/已保存/.test(String(toast))) break;
  await sleep(200);
}
await dismiss();
const listedAfterEdit = (await listText()).includes(renamed);
record('编辑保存后列表显示新名称', editOpened && renameTyped && saved && /链接已保存/.test(String(toast)) && listedAfterEdit,
  JSON.stringify({ editOpened, renameTyped, saved, toast: String(toast).slice(0, 40), listedAfterEdit }));

const deleteOpened = await evalJs(`(() => {
  const name = ${JSON.stringify(renamed)};
  const container = [...document.querySelectorAll('div, section')].find((n) => n.getClientRects().length
    && (n.innerText || '').includes(name)
    && [...n.querySelectorAll('button')].some((b) => (b.innerText || '').trim() === '删 除')
    && (n.innerText || '').length < 480);
  if (!container) return false;
  const btn = [...container.querySelectorAll('button')].find((b) => (b.innerText || '').trim() === '删 除');
  if (!btn) return false;
  btn.dispatchEvent(new MouseEvent('click', { bubbles: true }));
  return true;
})()`);
await sleep(700);
const confirmed = await clickText('^删\\s*除$', { scope: '.ant-popconfirm, .ant-modal-confirm, .ant-modal' });
await sleep(1500);
const gone = !(await listText()).includes(renamed);
record('删除改名为 v2 的条目后消失', deleteOpened && confirmed && gone,
  JSON.stringify({ deleteOpened, confirmed, gone }));

ws.close();
if (process.platform === 'win32') spawnSync('taskkill', ['/PID', String(chrome.pid), '/T', '/F'], { stdio: 'ignore' });
else chrome.kill('SIGKILL');

const failed = results.filter((r) => !r.ok);
console.log(`\n=== 平台链接编辑：${results.length - failed.length}/${results.length} 通过 ===`);
if (failed.length) {
  failed.forEach((r) => console.log(`  失败：${r.name} — ${r.detail || ''}`));
  process.exit(1);
}
process.exit(0);
