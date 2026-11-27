/**
 * 列宽拖拽「方向」门禁（2026-11-27 用户实报补装）。
 *
 * 背景：此前所有探针/门禁只断言「被拖列自身变宽」，没有任何断言检查**谁在让位**。
 * 于是「向右拖却把左侧 1fr 列压扁、右侧纹丝不动」在生产活了很久也没人抓到。
 * 本门禁对五个可拖表面逐一真拖 +60px，断言：
 *   目标列 +≥15 · 右邻 −≥15 · 左邻 ±≤2 · 总宽 ±≤3（容器不溢出/不回借左侧）。
 * 另含 --self-test：用「旧缺陷形状」（左邻 −38 / 右邻 0）喂判据，必须判红。
 *
 * 用法：node scripts/verify-col-resize.mjs [--self-test]
 * 前置：npm run build；PREVIEW_PORT（默认 8898）上有跑着的 flat-preview。
 */
import { spawn } from 'node:child_process';
import { createRequire } from 'node:module';

const require = createRequire(import.meta.url);
const { chromium } = require('playwright');

const HOST = process.env.CDP_HOST || '127.0.0.1';
const PORT = Number(process.env.PREVIEW_PORT || 8898);
const BASE = `http://${HOST}:${PORT}/index.html`;

/** 判据：目标增宽、右邻让位、左邻不动、总宽守常。 */
function verdict({ target, right, left, total }) {
  return target >= 15 && right <= -15 && Math.abs(left ?? 0) <= 2 && Math.abs(total) <= 3;
}

if (process.argv.includes('--self-test')) {
  const pass = verdict({ target: 60, right: -60, left: 0, total: 0 });
  const oldBug = verdict({ target: 38, right: 0, left: -38, total: 0 });
  const borrowRightOnly = verdict({ target: 60, right: 0, left: -60, total: 0 });
  console.log(pass && !oldBug && !borrowRightOnly ? 'SELF-TEST PASS' : 'SELF-TEST FAIL');
  process.exit(pass && !oldBug && !borrowRightOnly ? 0 : 1);
}

const results = [];
const record = (name, ok, detail) => {
  results.push({ name, ok });
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}  ${detail ?? ''}`);
};

async function reachable() {
  try {
    const res = await fetch(`${BASE}`);
    return res.ok;
  } catch {
    return false;
  }
}
if (!(await reachable())) {
  spawn(process.execPath, ['scripts/flat-preview.mjs', String(PORT)], { stdio: 'ignore' });
  for (let i = 0; i < 40 && !(await reachable()); i += 1) {
    await new Promise((resolve) => setTimeout(resolve, 250));
  }
}

const browser = await chromium.launch({ headless: true });
const page = await browser.newPage({ viewport: { width: 1440, height: 900 } });
await page.addInitScript(() => {
  localStorage.setItem('quote-hub-admin-auth', JSON.stringify({ state: { token: 'col-resize-gate' }, version: 0 }));
});

/** 取「可见表头行」里指定列的宽度 map 与拖拽点（antd 冻结列有两份副本，取命中的那份）。 */
async function antdSnap(key) {
  return page.evaluate((key) => {
    const ths = [...document.querySelectorAll(`.ant-table-thead th[data-resizable="${key}"]`)];
    const th = ths.find((candidate) => {
      const grip = candidate.querySelector('.ant-col-resize-grip');
      if (!grip) return false;
      const rect = grip.getBoundingClientRect();
      return document.elementFromPoint(rect.x + rect.width / 2, rect.y + rect.height / 2) === grip;
    });
    if (!th) return null;
    const cells = [...th.parentElement.children].filter((cell) => cell.hasAttribute('data-resizable'));
    const order = cells.map((cell) => cell.getAttribute('data-resizable'));
    const map = {};
    cells.forEach((cell) => {
      map[cell.getAttribute('data-resizable')] = Math.round(cell.getBoundingClientRect().width);
    });
    const grip = th.querySelector('.ant-col-resize-grip').getBoundingClientRect();
    return { idx: order.indexOf(key), order, map, point: { x: grip.x + grip.width / 2, y: grip.y + grip.height / 2 } };
  }, key);
}

/** 自定义网格表：按行子元素（可含 1fr 首列）取宽度。 */
async function gridSnap(rowSel) {
  return page.evaluate((rowSel) => {
    const row = document.querySelector(rowSel);
    if (!row) return null;
    const widths = [...row.children].map((cell) => Math.round(cell.getBoundingClientRect().width));
    return { widths };
  }, rowSel);
}

async function drag(point, dx = 60) {
  await page.mouse.move(point.x, point.y);
  await page.waitForTimeout(80);
  await page.mouse.down();
  await page.mouse.move(point.x + dx, point.y, { steps: 10 });
  await page.mouse.up();
  await page.waitForTimeout(400);
}

function assessKeyed(name, before, after, key) {
  const rightKey = before.order[before.idx + 1];
  const leftKey = before.idx > 0 ? before.order[before.idx - 1] : null;
  const delta = (k) => (k && after.map[k] != null ? after.map[k] - before.map[k] : 0);
  const common = Object.keys(before.map).filter((k) => after.map[k] != null);
  const total = common.reduce((sum, k) => sum + (after.map[k] - before.map[k]), 0);
  const detail = { target: delta(key), right: delta(rightKey), left: leftKey ? delta(leftKey) : null, total };
  record(name, verdict(detail), JSON.stringify(detail));
}

function assessGrid(name, before, after, idx) {
  const len = Math.min(before.widths.length, after.widths.length);
  const detail = {
    target: after.widths[idx] - before.widths[idx],
    right: after.widths[idx + 1] - before.widths[idx + 1],
    left: idx > 0 ? after.widths[idx - 1] - before.widths[idx - 1] : 0,
    total: after.widths.slice(0, len).reduce((a, b) => a + b, 0) - before.widths.slice(0, len).reduce((a, b) => a + b, 0),
  };
  record(name, verdict(detail), JSON.stringify(detail));
}

async function goto(route, settle = 2600) {
  await page.goto(`${BASE}?colresize=${Date.now()}#/${route}`, { waitUntil: 'domcontentloaded' });
  await page.waitForTimeout(settle);
}

// ① 连接表：连接名（冻结列，手柄是唯一可达入口）
await goto('connections');
{
  const before = await antdSnap('name');
  await drag(before.point);
  assessKeyed('connection.name', before, await antdSnap('name'), 'name');
}
// ② 资源表：资源名称
await goto('resource-locator');
{
  const before = await antdSnap('resourceName');
  await drag(before.point);
  assessKeyed('resource.name', before, await antdSnap('resourceName'), 'resourceName');
}
// ③ 配置中心：分组（第 2 轨，右邻=格式）
await goto('config-center');
{
  const before = await gridSnap('.config-center-list-head');
  const handle = page.locator('.cc-col-handle').first();
  const box = await handle.boundingBox();
  await drag({ x: box.x + box.width / 2, y: box.y + box.height / 2 });
  assessGrid('config.group', before, await gridSnap('.config-center-list-head'), 1);
}
// ④ MCP 审计：KEY（右邻=方法·工具）
await goto('mcp');
await page.getByRole('button', { name: /调用审计/ }).first().click().catch(() => {});
await page.waitForTimeout(1400);
{
  const before = await gridSnap('.mcp-table-audit .is-head');
  const handle = page.locator('.mcp-table-audit [role="columnheader"]:nth-of-type(2) .mcp-audit-col-handle').first();
  const box = await handle.boundingBox();
  await drag({ x: box.x + box.width / 2, y: box.y + box.height / 2 });
  assessGrid('mcp.auditKey', before, await gridSnap('.mcp-table-audit .is-head'), 1);
}
// ⑤ 来源目录：来源（右邻=匹配字段）
await goto('sources');
{
  const before = await gridSnap('.sources-directory-head');
  const handle = page.locator('.sources-dir-col-handle').first();
  const box = await handle.boundingBox();
  await drag({ x: box.x + box.width / 2, y: box.y + box.height / 2 });
  assessGrid('sources.source', before, await gridSnap('.sources-directory-head'), 1);
}

await browser.close();
const failed = results.filter((item) => !item.ok).length;
console.log(`\n=== 列宽拖拽方向：${results.length - failed}/${results.length} 通过 ===`);
process.exit(failed === 0 ? 0 : 1);
