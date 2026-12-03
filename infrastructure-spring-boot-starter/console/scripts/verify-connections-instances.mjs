#!/usr/bin/env node
/**
 * 连接中心「实例聚合」视图真交互验收（2026-11-25）。
 *
 * 判据全部走真实鼠标事件与真实 DOM：
 *   ① 视图切换条存在，点「实例聚合」后渲染实例表格（统一引擎 connections|instances）；
 *   ② 汇总同时给出「N 个实例 / M 条连接配置」两个粒度；
 *   ③ 首行有计数；点行展开图标出现附属配置条目；
 *   ④ 子行「详情」打开抽屉（antd 中文两字间会自动插空格：'详 情'）；
 *   ⑤ 检索无命中 → 空态 + 0 行；清除筛选 → 行恢复；
 *   ⑥ 390 档整页无横向溢出。
 * 注：CDP 表达式返回 DOM 节点时 returnByValue 拿不到值——判据必须在页面内
 * Boolean(...)，否则恒假（本门禁首版就栽在这条上）。
 *
 * 前置：npm run build；flat-preview 由本脚本自起（8896）；Chrome --remote-debugging-port=9333。
 * 用法：npm run verify:instances
 */
import { spawn } from 'node:child_process';
import { setTimeout as sleep } from 'node:timers/promises';

const preview = spawn(process.execPath, ['scripts/flat-preview.mjs', '8896'], { stdio: 'ignore' });
await sleep(4200);
import { previewPort } from './previewPort.mjs';

const PREVIEW_PORT = previewPort(8896);
const page = await (await fetch('http://127.0.0.1:9333/json/new?about:blank', { method: 'PUT' })).json();
const ws = new WebSocket(page.webSocketDebuggerUrl);
await new Promise((r, j) => { ws.addEventListener('open', r, { once: true }); ws.addEventListener('error', j, { once: true }); });
let seq = 0; const pending = new Map();
ws.addEventListener('message', (e) => { const p = JSON.parse(e.data); if (p.id && pending.has(p.id)) { pending.get(p.id)(p); pending.delete(p.id); } });
const send = (m, p = {}) => new Promise((res) => { const id = ++seq; pending.set(id, res); ws.send(JSON.stringify({ id, method: m, params: p })); });
const ev = async (x) => (await send('Runtime.evaluate', { expression: x, returnByValue: true, awaitPromise: true })).result?.result?.value;
const results = [];
const rec = (name, ok, detail = '') => { results.push({ name, ok }); console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ' — ' + detail : ''}`); };
const clickAt = async (box) => {
  if (!box) return false;
  for (const type of ['mousePressed', 'mouseReleased']) {
    await send('Input.dispatchMouseEvent', { type, x: box.x, y: box.y, button: 'left', clickCount: 1 });
  }
  return true;
};

await send('Runtime.enable'); await send('Page.enable');
await send('Emulation.setDeviceMetricsOverride', { width: 1440, height: 900, deviceScaleFactor: 1, mobile: false });
await send('Page.navigate', { url: `http://127.0.0.1:${PREVIEW_PORT}/index.html#/connections` });
await sleep(1500);
await ev(`localStorage.setItem('quote-hub-admin-auth', JSON.stringify({ state: { token: 'narrow-check' }, version: 0 }))`);
await send('Page.navigate', { url: `http://127.0.0.1:${PREVIEW_PORT}/index.html?inst=3#/connections` });
await sleep(2800);

rec('视图切换条存在', await ev(`Boolean(document.querySelector('.connection-view-switch'))`));
const seg = await ev(`(() => { const el = [...document.querySelectorAll('.connection-view-switch .ant-segmented-item-label')].find((x) => x.textContent.includes('实例聚合')); if (!el) return null; const r = el.getBoundingClientRect(); return { x: Math.round(r.x + r.width / 2), y: Math.round(r.y + r.height / 2) }; })()`);
rec('点击「实例聚合」', await clickAt(seg));
let cards = 0;
for (let i = 0; i < 30; i += 1) { await sleep(200); cards = Number(await ev(`document.querySelectorAll('[data-console-table="connections|instances"] tbody tr:not(.ant-table-measure-row):not(.ant-table-placeholder)').length`) || 0); if (cards > 0) break; }
rec('实例表格渲染', cards > 0, `rows=${cards}`);
rec('实例视图走统一表格引擎', await ev(`Boolean(document.querySelector('[data-console-table="connections|instances"] .ant-table'))`));
rec('汇总两个粒度都显示', await ev(`(() => { const t = document.querySelector('.connection-instances-summary')?.textContent || ''; return t.includes('个实例') && t.includes('条连接配置'); })()`));
rec('首行计数可见', await ev(`(() => (document.querySelector('.connection-instance-count')?.textContent || '').includes('条配置'))()`));
// 用户高频诉求「实例链接发我」：实例卡必须能一键复制坐标（走 manualCopy 兜底链）。
// 悬停才显的按钮用 JS click 触发——测的是动作可用性，不是 hover 样式。
const copyBtn = await ev(`(() => { const b = [...document.querySelectorAll('[data-console-table="connections|instances"] button')].find((x) => (x.textContent || '').split(' ').join('').includes('复制坐标')); if (!b) return null; const r = b.getBoundingClientRect(); return { x: Math.round(r.x + r.width / 2), y: Math.round(r.y + r.height / 2) }; })()`);
rec('实例行有「复制坐标」动作', Boolean(copyBtn));
await ev(`(() => { const b = [...document.querySelectorAll('[data-console-table="connections|instances"] button')].find((x) => (x.textContent || '').split(' ').join('').includes('复制坐标')); if (b) b.click(); return true; })()`);
await sleep(500);
const copyFeedback = await ev(`(() => { const t = document.body.innerText || ''; return t.includes('实例坐标') || Boolean(document.querySelector('.manual-copy-drawer, .ant-drawer-open')); })()`);
rec('复制坐标有可见回执（toast 或手动复制窗）', copyFeedback);
await send('Input.dispatchKeyEvent', { type: 'keyDown', key: 'Escape', code: 'Escape', windowsVirtualKeyCode: 27 });
await sleep(300);

const head = await ev(`(() => { const el = document.querySelector('[data-console-table="connections|instances"] .ant-table-row-expand-icon'); if (!el) return null; const r = el.getBoundingClientRect(); return { x: Math.round(r.x + r.width / 2), y: Math.round(r.y + r.height / 2) }; })()`);
await clickAt(head);
await sleep(450);
const children = Number(await ev(`document.querySelectorAll('.connection-instance-child').length`) || 0);
rec('展开后出现附属配置条目', children >= 1, `children=${children}`);
const childBtn = await ev(`(() => { const b = [...document.querySelectorAll('.connection-instance-child-actions button')].find((x) => (x.textContent || '').split(' ').join('').includes('详情')); if (!b) return null; const r = b.getBoundingClientRect(); return { x: Math.round(r.x + r.width / 2), y: Math.round(r.y + r.height / 2) }; })()`);
rec('子行有「详情」按钮', Boolean(childBtn));
await clickAt(childBtn);
let drawer = false;
for (let i = 0; i < 20; i += 1) { await sleep(200); drawer = await ev(`Boolean(document.querySelector('.ant-drawer.ant-drawer-open') || document.querySelector('.ant-drawer-content'))`); if (drawer) break; }
rec('子行「详情」打开抽屉', drawer); console.log('dbgDrawer', await ev(`JSON.stringify({n: document.querySelectorAll('.ant-drawer').length, open: Boolean(document.querySelector('.ant-drawer-open')), detail: document.body.innerText.includes('连接坐标')})`));
await send('Input.dispatchKeyEvent', { type: 'keyDown', key: 'Escape', code: 'Escape', windowsVirtualKeyCode: 27 });
await sleep(400);

const input = await ev(`(() => { const el = document.querySelector('.connection-instances-search input'); if (!el) return null; const r = el.getBoundingClientRect(); return { x: Math.round(r.x + 40), y: Math.round(r.y + r.height / 2) }; })()`);
await clickAt(input);
await send('Input.insertText', { text: 'zzz-not-exist' });
await sleep(1000);
rec('无命中显示空态且 0 行', await ev(`Boolean(document.querySelector('.connection-instances-empty')) && document.querySelectorAll('[data-console-table="connections|instances"] tbody tr:not(.ant-table-measure-row):not(.ant-table-placeholder)').length === 0`));
const reset = await ev(`(() => { const b = [...document.querySelectorAll('.connection-instances-empty button')].find((x) => x.textContent.includes('清除')); if (!b) return null; const r = b.getBoundingClientRect(); return { x: Math.round(r.x + r.width / 2), y: Math.round(r.y + r.height / 2) }; })()`);
await clickAt(reset);
await sleep(900);
rec('清除筛选后行恢复', Number(await ev(`document.querySelectorAll('[data-console-table="connections|instances"] tbody tr:not(.ant-table-measure-row):not(.ant-table-placeholder)').length`) || 0) > 0);

await send('Emulation.setDeviceMetricsOverride', { width: 390, height: 844, deviceScaleFactor: 1, mobile: false });
await sleep(700);
rec('390 实例视图整页无横向溢出', (await ev(`document.documentElement.scrollWidth - document.documentElement.clientWidth`)) <= 1, `overflow=${await ev(`document.documentElement.scrollWidth - document.documentElement.clientWidth`)}`);

const failed = results.filter((r) => !r.ok);
console.log(`\n=== ${results.length - failed.length}/${results.length} ===`);
ws.close();
preview.kill();
process.exit(failed.length ? 1 : 0);
