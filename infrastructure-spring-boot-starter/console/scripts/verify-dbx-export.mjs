#!/usr/bin/env node
/**
 * DBX 一键导入配置导出 · 真实交互门禁（2026-11-24 v3.28）。
 *
 * <h3>守的是什么</h3>
 * 连接中心「导出 → DBX 连接配置（全部连接）」是**用户路径**：菜单入口在不在、
 * 点下去是否真的产生下载、文件是不是 DBX 能直导的 {@code format:"dbx-config"}、
 * 生产连接是否带 read_only/is_production、密码是否恒空——这五件事，单元测试只覆盖
 * 导出器本身，覆盖不到「按钮接线/响应解析/成功提示」。
 *
 * <h3>做法（与仓内下载判例同口径）</h3>
 * 自起 flat-preview（mock 返回与真端点同形的裸文件）→ CDP 打开连接页 →
 * 勾住 {@code URL.createObjectURL} 拿 Blob 原文（无头下载落盘不可靠，仓内既有判例：
 * 看 createObjectURL + 读 Blob，而不是看文件系统）→ 断言内容与提示文案。
 *
 * <h3>前置</h3>
 * <pre>npm run build（预览站托管 dist）</pre>；Chrome 需在 9333 开 CDP。
 * 用法：npm run verify:dbx
 */
import { spawn } from 'node:child_process';
import { setTimeout as sleep } from 'node:timers/promises';

const CDP_HOST = process.env.CDP_HOST || '127.0.0.1';
const CDP_PORT = Number(process.env.CDP_PORT || 9333);
import { previewPort } from './previewPort.mjs';

const PREVIEW_PORT = previewPort(8874);
const APP_URL = `http://${CDP_HOST}:${PREVIEW_PORT}/index.html`;

const preview = spawn(process.execPath, ['scripts/flat-preview.mjs', String(PREVIEW_PORT)], { stdio: 'ignore' });
await sleep(4500);

// 自建独立 target：共享页面可能被并行会话的失败态注入劫持 fetch/XHR，
// 那样会得到「下载没发生」的假红（2026-11-24 实测 5/6 假红）。
const page = await (await fetch(`http://${CDP_HOST}:${CDP_PORT}/json/new?about:blank`, { method: 'PUT' })).json();
if (!page) {
  console.error('GATE: SETUP — CDP 上没有可用页面（Chrome 需 --remote-debugging-port=9333）');
  preview.kill('SIGKILL');
  process.exit(2);
}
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

await send('Page.enable');
await send('Page.addScriptToEvaluateOnNewDocument', {
  source: `
    localStorage.setItem('quote-hub-admin-auth', JSON.stringify({state:{token:'dbx-gate'},version:0}));
    localStorage.setItem('infra.console.prefs.v1', JSON.stringify({ state: { theme: 'light' }, version: 1 }));
    // 连接视图偏好持久化（2026-11-25 实例聚合）：本门禁按「连接表格」定位首行，
    // 固定从列表档开跑（否则沿用上一轮实例视图 → 表格选择器整片落空）。
    localStorage.setItem('infra.connections.viewMode.v1', 'list');
  `,
});
await send('Emulation.setDeviceMetricsOverride', { width: 1440, height: 900, deviceScaleFactor: 1, mobile: false });
await send('Page.navigate', { url: 'about:blank' });
await sleep(300);
await send('Page.navigate', { url: `${APP_URL}?dbx=${Date.now()}#/connections` });
for (let i = 0; i < 80; i += 1) {
  if (await evalJs("document.querySelectorAll('.connection-table-region tbody tr.ant-table-row').length > 0")) break;
  await sleep(200);
}
await sleep(600);
// 页面健康门：连表格都没出来说明是环境问题（代理/注入/服务器未起），
// 不是导出缺陷——报 SETUP 而不是把红旗挂在功能上。
if (!await evalJs("document.querySelectorAll('.connection-table-region tbody tr.ant-table-row').length > 0")) {
  console.error('GATE: SETUP — 连接页没有渲染任何行（预览站未起或被注入劫持）');
  ws.close();
  preview.kill('SIGKILL');
  process.exit(2);
}

const failures = [];
const record = (name, ok, detail = '') => {
  console.log(`  ${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` — ${detail}` : ''}`);
  if (!ok) failures.push(name);
};

console.log('=== DBX 一键导入配置导出（真实点击） ===');

// ① 菜单入口：挂在既有「导出」下拉里（不新增工具条高度），文案写明「全部连接」
const menuItems = await evalJs(`(() => {
  const btn = document.querySelector('button[aria-label="导出表格"]');
  if (!btn) return null;
  btn.click();
  return true;
})()`);
await sleep(500);
const items = await evalJs(`(() => {
  const pops = [...document.querySelectorAll('.ant-dropdown:not(.ant-dropdown-hidden)')];
  const pop = pops[pops.length - 1];
  return pop ? [...pop.querySelectorAll('.ant-dropdown-menu-item')].map((el) => (el.innerText || '').trim()) : [];
})()`);
const dbxItem = (items || []).find((label) => /DBX 连接配置（全部连接）/.test(label));
record('「导出」菜单里有 DBX 连接配置（全部连接）', menuItems === true && Boolean(dbxItem), JSON.stringify(items));

// ② 勾住 createObjectURL，点击菜单项
await evalJs(`(() => {
  const original = URL.createObjectURL.bind(URL);
  URL.createObjectURL = (blob) => { window.__dbxDownloadBlob = blob; return original(blob); };
  return 'hooked';
})()`);
const clicked = await evalJs(`(() => {
  const pops = [...document.querySelectorAll('.ant-dropdown:not(.ant-dropdown-hidden)')];
  const pop = pops[pops.length - 1];
  const item = pop && [...pop.querySelectorAll('.ant-dropdown-menu-item')].find((el) => /DBX/.test(el.innerText || ''));
  if (!item) return false;
  item.click();
  return true;
})()`);
await sleep(1500);

// ③ 文件内容：format / 条数 / 生产只读 / 密码恒空
const snapshot = await evalJs(`(async () => {
  const blob = window.__dbxDownloadBlob;
  const status = [...document.querySelectorAll('[role="status"]')].map((el) => (el.innerText || '').trim()).filter(Boolean).join(' | ');
  if (!blob) return { blob: false, status };
  const text = await blob.text();
  let parsed = null;
  try { parsed = JSON.parse(text); } catch (e) { /* 下面按 null 断言 */ }
  return {
    blob: true,
    type: blob.type,
    size: blob.size,
    format: parsed && parsed.format,
    connections: parsed && Array.isArray(parsed.connections) ? parsed.connections.length : null,
    skipped: parsed && Array.isArray(parsed.skipped) ? parsed.skipped.length : null,
    allPasswordsEmpty: parsed && Array.isArray(parsed.connections)
      ? parsed.connections.every((item) => item.password === '' && item.save_password === false) : false,
    prodFlags: parsed && Array.isArray(parsed.connections)
      ? parsed.connections.filter((item) => item.read_only === true && item.is_production === true
        && item.production_badge_scope === 'connection').length : 0,
    // 环境标识进名称：[PROD/TEST] / [TEST] / [未标环境] —— 用户要求「环境标识打通识别」
    // 不用正则字面量：校验脚本里嵌套模板字符串会吃掉反斜杠（names 有前缀却判 false 的实测根因）
    envLabeled: parsed && Array.isArray(parsed.connections) && parsed.connections.length > 0
      ? parsed.connections.every((item) => {
          const name = String(item.name || '');
          return name.startsWith('[') && name.indexOf(']') > 1;
        }) : false,
    // 未标环境：按只读兜底，但**不冒充**生产（无 is_production / 徽标）
    unlabeled: parsed && Array.isArray(parsed.connections)
      ? parsed.connections.filter((item) => String(item.name || '').startsWith('[未标环境]'))
        .map((item) => ({
          name: item.name,
          readOnly: item.read_only === true,
          hasProduction: item.is_production === true,
          hasBadge: item.production_badge_scope != null,
        })) : [],
    names: parsed && Array.isArray(parsed.connections) ? parsed.connections.map((i) => i.name) : null,
    status,
  };
})()`);
record('点击后真的产生下载（createObjectURL 收到 Blob）', clicked === true && snapshot?.blob === true,
  snapshot?.blob ? `${snapshot.size}B ${snapshot.type}` : '没有 Blob');
record('载荷是 DBX 原生 dbx-config（含 connections/skipped）',
  snapshot?.format === 'dbx-config' && snapshot?.connections !== null && snapshot?.skipped !== null,
  `format=${snapshot?.format} connections=${snapshot?.connections} skipped=${snapshot?.skipped}`);
record('生产连接带 read_only + is_production + 徽标', (snapshot?.prodFlags ?? 0) >= 1,
  `prod 连接数=${snapshot?.prodFlags ?? 0}`);
record('密码恒空且 save_password=false（全量）', snapshot?.allPasswordsEmpty === true,
  `size=${snapshot?.size}B`);
record('环境标识进入连接名称（每行都带 [环境] 前缀）', snapshot?.envLabeled === true,
  `connections=${snapshot?.connections} names=${JSON.stringify(snapshot?.names)}`);
record('未标环境按只读兜底且不冒充生产',
  Array.isArray(snapshot?.unlabeled) && snapshot.unlabeled.length >= 1
    && snapshot.unlabeled.every((row) => row.readOnly && !row.hasProduction && !row.hasBadge),
  JSON.stringify(snapshot?.unlabeled ?? []));
record('成功提示说清「条数/跳过/导入位置/无密码」',
  /已导出 \d+ 条连接/.test(snapshot?.status || '')
    && /导入连接/.test(snapshot?.status || '')
    && /不含密码/.test(snapshot?.status || ''),
  (snapshot?.status || '（无提示）').slice(0, 120));

ws.close();
try { await fetch(`http://${CDP_HOST}:${CDP_PORT}/json/close/${page.id}`); } catch { /* ignore */ }
preview.kill('SIGKILL');
await sleep(300);
console.log(`\n=== 汇总：${8 - failures.length}/8 通过 ===`);
if (failures.length === 0) {
  console.log('DBX 一键导入配置：入口/下载/载荷/只读/无密码/提示 全部成立。');
}
process.exitCode = failures.length === 0 ? 0 : 1;
