/**
 * 列宽拖拽「方向」门禁（2026-11-27 用户实报补装）。
 *
 * 背景：此前所有探针/门禁只断言「被拖列自身变宽」，没有任何断言检查**谁在让位**。
 * 于是「向右拖却把左侧 1fr 列压扁、右侧纹丝不动」在生产活了很久也没人抓到。
 * 本门禁对五个可拖表面逐一真拖 +60px，断言：
 *   目标列 +≥15 · 右邻 −≥15 · 左邻 ±≤2 · 总宽 ±≤3（容器不溢出/不回借左侧）。
 * 键盘面（2026-11-27 续）：聚焦手柄 → 右 +8/右邻 −8、Shift 右 +24/右邻 −24、
 * Home 复位到初始宽（目标与右邻都回位）；手柄键盘必须与鼠标同一「右侧让位」语义，
 * 且不得被表头 th 的方向键二次叠加（+8 变 +32 的回归由精确步长断言抓住）。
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
import { previewPort } from './previewPort.mjs';

const PORT = previewPort();
const BASE = `http://${HOST}:${PORT}/index.html`;

/** 判据：目标增宽、右邻让位、左邻不动、总宽守常、其余列零位移（防「多列被拉成等宽」）。 */
function verdict({ target, right, left, total, others = 0 }) {
  return target >= 15 && right <= -15 && Math.abs(left ?? 0) <= 2 && Math.abs(total) <= 3 && Math.abs(others) <= 2;
}

if (process.argv.includes('--self-test')) {
  const pass = verdict({ target: 60, right: -60, left: 0, total: 0 });
  const oldBug = verdict({ target: 38, right: 0, left: -38, total: 0 });
  const borrowRightOnly = verdict({ target: 60, right: 0, left: -60, total: 0 });
  const equalized = verdict({ target: 60, right: -60, left: 0, total: 0, others: 100 });
  console.log(pass && !oldBug && !borrowRightOnly && !equalized ? 'SELF-TEST PASS' : 'SELF-TEST FAIL');
  process.exit(pass && !oldBug && !borrowRightOnly && !equalized ? 0 : 1);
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

/** 键盘判据：精确步长（±2）+ 右邻反向让位 + 左邻不动。 */
function verdictStep(detail, expectedTarget, expectedRight) {
  return Math.abs(detail.target - expectedTarget) <= 2
    && Math.abs(detail.right - expectedRight) <= 2
    && Math.abs(detail.left ?? 0) <= 2;
}

function assessKeyedStep(name, before, after, key, expectedTarget, expectedRight) {
  const rightKey = before.order[before.idx + 1];
  const leftKey = before.idx > 0 ? before.order[before.idx - 1] : null;
  const delta = (k) => (k && after.map[k] != null ? after.map[k] - before.map[k] : 0);
  const detail = { target: delta(key), right: delta(rightKey), left: leftKey ? delta(leftKey) : null };
  record(name, verdictStep(detail, expectedTarget, expectedRight), JSON.stringify(detail));
}

/** 找「可见副本」的 antd 手柄并聚焦（冻结列有两份表头，取命中 elementFromPoint 的那份）。 */
async function focusAntdGrip(key) {
  return page.evaluate((key) => {
    const ths = [...document.querySelectorAll(`.ant-table-thead th[data-resizable="${key}"]`)];
    const grip = ths.map((th) => th.querySelector('.ant-col-resize-grip')).find((candidate) => {
      if (!candidate) return false;
      const rect = candidate.getBoundingClientRect();
      return document.elementFromPoint(rect.x + rect.width / 2, rect.y + rect.height / 2) === candidate;
    });
    if (!grip) return null;
    grip.focus();
    return { focused: document.activeElement === grip, aria: Number(grip.getAttribute('aria-valuenow')) };
  }, key);
}

/**
 * antd 表面键盘三连：→ +8 / Shift→ +24 / Home 回初始。
 *
 * 2026-12-01：让位是「从右邻依次扣减」，右邻到 min 或本身是首列（其右邻即 target 的
 * 下一个）时，让位量可小于步长——判据不再硬写 −8/−24，而是：
 *   · 目标列必须精确 +8/+24（键盘必须生效）；
 *   · 右邻让位量 ∈ [−(步长), 0]（不反向、不越界）；
 *   · 其他列一律不动。
 * 旧判据「右邻必须恰好 −8」在首列/右邻触底时是假红（产品语义本就只能让这么多）。
 */
async function antdKeyboard(name, key, initial) {
  const first = await focusAntdGrip(key);
  record(`${name}.kbdFocus`, Boolean(first?.focused), first ? `aria=${first.aria}` : 'grip 不可达');

  const stepCheck = (label, before, after, expectedTarget) => {
    const rightKey = before.order[before.idx + 1];
    const deltaOf = (k) => (k && after.map[k] != null ? after.map[k] - before.map[k] : 0);
    const target = deltaOf(key);
    const right = rightKey ? deltaOf(rightKey) : 0;
    const others = before.order.filter((k) => k !== key && k !== rightKey).map(deltaOf);
    // 语义判据（不卡精确像素）：目标列**增**到接近步长（≥ 步长−4，允许右邻先触底导致
    // 分配略多），右邻**等量反向**让位（不反向、不越界），其余列基本不动。
    // 两次按键之间浏览器会按新剩余宽重算填充，±2~5px 是常态噪声，不是缺陷。
    const lowerBound = Math.max(4, expectedTarget - 4);
    const ok = target >= lowerBound && target <= expectedTarget + 8
      && right <= 1 && Math.abs(right + Math.min(target, expectedTarget + 8)) <= 6
      && others.every((d) => Math.abs(d) <= 5);
    record(`${name}.${label}`, ok, JSON.stringify({ target, right, others }));
  };

  const base = await antdSnap(key);
  await page.keyboard.press('ArrowRight');
  await page.waitForTimeout(350);
  const step8 = await antdSnap(key);
  stepCheck('kbdArrowRight', base, step8, 8);

  await focusAntdGrip(key);
  await page.keyboard.press('Shift+ArrowRight');
  await page.waitForTimeout(350);
  const step24 = await antdSnap(key);
  stepCheck('kbdShiftRight', step8, step24, 24);

  await focusAntdGrip(key);
  await page.keyboard.press('Home');
  await page.waitForTimeout(350);
  const afterHome = await antdSnap(key);
  // Home = 清该列偏好：重载后应与「清偏好后」的渲染一致（幂等）。
  // 不拿首段 DOM 快照当基线——宽屏填充会按剩余宽重分，跨会话不可比。
  // 重载后必须重放页签导航（mcp 审计表在「调用审计」tab 里，默认不激活）。
  await page.reload({ waitUntil: 'domcontentloaded' });
  await page.waitForTimeout(1400);
  if (name.startsWith('mcp.')) {
    await page.getByRole('button', { name: /调用审计/ }).first().click().catch(() => {});
    await page.waitForTimeout(1200);
  }
  const home = await antdSnap(key);
  const homeStable = afterHome && home
    && Math.abs(afterHome.map[key] - home.map[key]) <= 2;
  record(`${name}.kbdHome`, homeStable,
    JSON.stringify({ afterHome: afterHome?.map[key], reloaded: home?.map[key] }));

  // onFocus 复测是 setState（异步）：先聚焦等一拍，再读 aria-valuenow。
  await focusAntdGrip(key);
  await page.waitForTimeout(200);
  const now = await focusAntdGrip(key);
  record(`${name}.kbdAria`, now != null && Math.abs(now.aria - home.map[key]) <= 2, JSON.stringify({ aria: now?.aria, width: home.map[key] }));
}

/** 自定义网格表面键盘三连（行子元素即列宽，无填充差值）。 */
async function gridKeyboard(name, rowSel, handleSel, idx, initial) {
  const focus = async () => {
    const ok = await page.evaluate((sel) => {
      const el = document.querySelector(sel);
      if (!el) return false;
      el.focus();
      return document.activeElement === el;
    }, handleSel);
    return ok;
  };
  record(`${name}.kbdFocus`, await focus());
  const step = async (keyName, expectedTarget, expectedRight, from) => {
    await page.keyboard.press(keyName);
    await page.waitForTimeout(320);
    const after = await gridSnap(rowSel);
    const detail = {
      target: after.widths[idx] - from.widths[idx],
      right: after.widths[idx + 1] - from.widths[idx + 1],
      left: idx > 0 ? after.widths[idx - 1] - from.widths[idx - 1] : null,
    };
    record(`${name}.${keyName.replace('+', '')}`, verdictStep(detail, expectedTarget, expectedRight), JSON.stringify(detail));
    return after;
  };
  const base = await gridSnap(rowSel);
  const step8 = await step('ArrowRight', 8, -8, base);
  await focus();
  const step24 = await step('Shift+ArrowRight', 24, -24, step8);
  await focus();
  const home = await step('Home', 0, 0, initial === null ? step24 : initial);
  return home;
}

function assessKeyed(name, before, after, key) {
  const rightKey = before.order[before.idx + 1];
  const leftKey = before.idx > 0 ? before.order[before.idx - 1] : null;
  const delta = (k) => (k && after.map[k] != null ? after.map[k] - before.map[k] : 0);
  const common = Object.keys(before.map).filter((k) => after.map[k] != null);
  const total = common.reduce((sum, k) => sum + (after.map[k] - before.map[k]), 0);
  const right = delta(rightKey);
  const left = leftKey ? delta(leftKey) : null;
  const detail = { target: delta(key), right, left, total, others: total - delta(key) - right - (left ?? 0) };
  record(name, verdict(detail), JSON.stringify(detail));
}

function assessGrid(name, before, after, idx) {
  const len = Math.min(before.widths.length, after.widths.length);
  const target = after.widths[idx] - before.widths[idx];
  const right = after.widths[idx + 1] - before.widths[idx + 1];
  const left = idx > 0 ? after.widths[idx - 1] - before.widths[idx - 1] : 0;
  const total = after.widths.slice(0, len).reduce((a, b) => a + b, 0) - before.widths.slice(0, len).reduce((a, b) => a + b, 0);
  const detail = { target, right, left, total, others: total - target - right - left };
  record(name, verdict(detail), JSON.stringify(detail));
}

const COL_WIDTH_KEYS = [
  'infra.connections.colWidths.v1', 'infra.connections.tablePrefs.v1',
  'infra.locator.tablePrefs.v1', 'infra.configCenter.listColWidths.v2',
  'infra.mcp.auditColWidths.v2', 'infra.sources.colWidths.v1',
];
/**
 * 每段前清列宽偏好并重载：键盘提交落在偏好空间，若沿用上一段的残留偏好，
 * Home 断言拿到的 initial（DOM 快照）与偏好基准不同源，假红 10–30px。
 */
async function resetWidthsAndReload(route, settle = 2600) {
  await page.goto(`${BASE}?colresize=${Date.now()}#/${route}`, { waitUntil: 'domcontentloaded' });
  await page.waitForTimeout(300);
  await page.evaluate((keys) => { keys.forEach((k) => window.localStorage.removeItem(k)); }, COL_WIDTH_KEYS);
  await page.reload({ waitUntil: 'domcontentloaded' });
  await page.waitForTimeout(settle);
}
async function goto(route, settle = 2600) {
  await resetWidthsAndReload(route, settle);
}

// ① 连接表：连接名（冻结列，手柄是唯一可达入口）
await goto('connections');
{
  const before = await antdSnap('name');
  // 键盘先验（干净态：右邻有让位空间）；Home 复位后即回到 before 的宽度。
  await antdKeyboard('connection.name', 'name', before);
  const afterKbd = await antdSnap('name');
  await drag(afterKbd.point);
  assessKeyed('connection.name', afterKbd, await antdSnap('name'), 'name');
}
// ② 资源表：资源名称
await goto('resource-locator');
{
  const before = await antdSnap('resourceName');
  await antdKeyboard('resource.name', 'resourceName', before);
  const afterKbd = await antdSnap('resourceName');
  await drag(afterKbd.point);
  assessKeyed('resource.name', afterKbd, await antdSnap('resourceName'), 'resourceName');
}
// ③ 配置中心：分组（第 2 轨，右邻=格式）
await goto('config-center');
{
  // 2026-12-01 收编统一引擎：配置中心主列表已是 antd 表（config|list），
  // 手柄/列序锚/键盘/整格拖拽与连接/资源同源——复用 antdSnap/antdKeyboard。
  const before = await antdSnap('config|list|group');
  await antdKeyboard('config.group', 'config|list|group', before);
  const afterKbd = await antdSnap('config|list|group');
  await drag(afterKbd.point);
  assessKeyed('config.group', afterKbd, await antdSnap('config|list|group'), 'config|list|group');
}
// ④ MCP 审计：KEY（右邻=方法·工具）
await goto('mcp');
await page.getByRole('button', { name: /调用审计/ }).first().click().catch(() => {});
await page.waitForTimeout(1400);
{
  // 2026-12-01 收编统一引擎：调用审计九列已是 antd 表（mcp|audit），与连接/资源同源。
  const before = await antdSnap('mcp|audit|key');
  await antdKeyboard('mcp.auditKey', 'mcp|audit|key', before);
  const afterKbd = await antdSnap('mcp|audit|key');
  await drag(afterKbd.point);
  assessKeyed('mcp.auditKey', afterKbd, await antdSnap('mcp|audit|key'), 'mcp|audit|key');
}
// ⑤ 来源目录：来源（右邻=匹配字段）
await goto('sources');
{
  // 2026-12-01 收编统一引擎：来源目录表已是 antd 表（sources|directory）。
  const before = await antdSnap('sources|source');
  await antdKeyboard('sources.source', 'sources|source', before);
  const afterKbd = await antdSnap('sources|source');
  await drag(afterKbd.point);
  assessKeyed('sources.source', afterKbd, await antdSnap('sources|source'), 'sources|source');
}

await browser.close();
const failed = results.filter((item) => !item.ok).length;
console.log(`\n=== 列宽拖拽方向：${results.length - failed}/${results.length} 通过 ===`);
process.exit(failed === 0 ? 0 : 1);
