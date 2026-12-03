// 一次性取证：先注入门户会话（persist key 与 quote-hub 共享），再抓「匹配规则」编辑态。
// 用途仅本轮设计评审；产物进 .design-review/（不入库）。
import { writeFileSync } from 'node:fs';

const CDP = 'http://127.0.0.1:9333';
import { previewBase } from './previewPort.mjs';

const APP = previewBase();

const list = await (await fetch(`${CDP}/json`)).json();
const page = list.find((t) => t.type === 'page');
const ws = new WebSocket(page.webSocketDebuggerUrl);
let id = 0;
const pending = new Map();
const send = (method, params) => new Promise((resolve) => {
  const n = ++id;
  pending.set(n, resolve);
  ws.send(JSON.stringify({ id: n, method, params }));
});
ws.addEventListener('message', (ev) => {
  const message = JSON.parse(ev.data);
  if (message.id && pending.has(message.id)) {
    pending.get(message.id)(message.result);
    pending.delete(message.id);
  }
});
await new Promise((resolve) => ws.addEventListener('open', resolve));
await send('Page.enable');
await send('Runtime.enable');
await send('Emulation.setDeviceMetricsOverride', { width: 1440, height: 1000, deviceScaleFactor: 1, mobile: false });

// 1) 会话：必须用 addScriptToEvaluateOnNewDocument 在**新文档创建前**注入。
//    先 navigate 再 setItem 是无效的——React 首帧读 store 时 localStorage 还是空的，
//    于是页面停在「未建立控制台会话」，后面的选择器全都找不到。（本轮踩过一次）
await send('Page.addScriptToEvaluateOnNewDocument', {
  source: `try{localStorage.setItem('quote-hub-admin-auth', '{"state":{"token":"design-review"},"version":0}');}catch(e){}`,
});
await send('Page.navigate', { url: `${APP}?t=${Date.now()}#/sources` });
await new Promise((resolve) => setTimeout(resolve, 4000));

const STATE = "JSON.stringify({ hasEditor: !!document.querySelector('.sources-rule-editor'), hasDirectory: !!document.querySelector('.sources-directory'), bodyLen: document.body.innerText.length })";
console.log('state:', (await send('Runtime.evaluate', { expression: STATE, returnByValue: true })).result.value);

const CLICK_EDIT = "(() => { const b = [...document.querySelectorAll('button')].find(x => x.textContent.trim() === '调整规则'); if (!b) return 'NOT_FOUND'; b.click(); return 'OK'; })()";
console.log('click-edit:', (await send('Runtime.evaluate', { expression: CLICK_EDIT, returnByValue: true })).result.value);
await new Promise((resolve) => setTimeout(resolve, 900));

const GEOMETRY = "(() => { const ed = document.querySelector('.sources-rule-editor'); if (!ed) return 'NO_EDITOR'; const r = ed.getBoundingClientRect(); const chips = [...document.querySelectorAll('.sources-rule-chip')]; return JSON.stringify({ top: Math.round(r.top), height: Math.round(r.height), chips: chips.length, inert: chips.filter(c => c.classList.contains('is-inert')).length, on: chips.filter(c => c.classList.contains('is-on')).length, errorVisible: !!document.querySelector('.sources-rule-error'), errorText: (document.querySelector('.sources-rule-error') || {}).textContent, overflowX: document.documentElement.scrollWidth > window.innerWidth }); })()";
console.log('edit-state:', (await send('Runtime.evaluate', { expression: GEOMETRY, returnByValue: true })).result.value);

await send('Runtime.evaluate', { expression: "document.querySelector('.sources-rule-editor').scrollIntoView({ block: 'start' })" });
await new Promise((resolve) => setTimeout(resolve, 400));
const shot = await send('Page.captureScreenshot', { format: 'png' });
writeFileSync('.design-review/sources-rule-editor-1440.png', Buffer.from(shot.data, 'base64'));
console.log('shot saved');
ws.close();
