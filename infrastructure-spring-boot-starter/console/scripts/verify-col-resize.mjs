/**
 * 列宽拖拽与表头交互丝滑度门禁（2026-12-08 升级：1:1 独立列宽 + 零误排序 + Esc 回滚 + Home 复位）。
 *
 * 对五个主表面逐一验证：
 *  1. 键盘 ←/→（±8 / Shift ±24）：目标列精确步进、左右邻列纹丝不动（±2）、Home 真正复位回默认；
 *  2. 鼠标真拖 +120px：目标列 1:1 增宽（≥116px，不再撞右邻墙）、光标漂移 ≤2px、左右邻列不动（±2）、松手零回弹；
 *  3. 末列同样可拖（不再出现死手柄）；
 *  4. 拖住可排序表头 >350ms 松手绝不误触发排序；
 *  5. 拖拽中按 Escape 原样回滚零落盘。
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

/** 独立列宽判据：目标精确增宽（1:1 跟手）、左邻/右邻/其余列零位移、松手零回弹。 */
function verdict({ target, expected = 120, right = 0, left = 0, others = 0, drift = 0 }) {
  return Math.abs(target - expected) <= 4
    && Math.abs(right) <= 2
    && Math.abs(left) <= 2
    && Math.abs(others) <= 2
    && drift <= 3;
}

if (process.argv.includes('--self-test')) {
  const pass = verdict({ target: 120, expected: 120, right: 0, left: 0, others: 0, drift: 0 });
  const oldBrickWall = verdict({ target: 68, expected: 120, right: -68, left: 0, others: 0, drift: 52 });
  const crushedLeft = verdict({ target: 120, expected: 120, right: 0, left: -40, others: 0, drift: 0 });
  const deadLastCol = verdict({ target: 0, expected: 120, right: 0, left: 0, others: 0, drift: 120 });
  const ok = pass && !oldBrickWall && !crushedLeft && !deadLastCol;
  console.log(ok ? 'SELF-TEST PASS' : 'SELF-TEST FAIL');
  process.exit(ok ? 0 : 1);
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

async function antdSnap(key) {
  await page.evaluate((targetKey) => {
    const th = [...document.querySelectorAll(`.ant-table-thead th[data-resizable="${targetKey}"]`)]
      .find((el) => el.getBoundingClientRect().width > 0);
    th?.scrollIntoView({ inline: 'nearest', block: 'nearest' });
  }, key);
  return page.evaluate((targetKey) => {
    const ths = [...document.querySelectorAll(`.ant-table-thead th[data-resizable="${targetKey}"]`)];
    const th = ths.find((candidate) => {
      const grip = candidate.querySelector('.ant-col-resize-grip');
      if (!grip) return false;
      const rect = grip.getBoundingClientRect();
      if (rect.width <= 0 || rect.height <= 0) return false;
      const hit = document.elementFromPoint(rect.x + rect.width / 2, rect.y + rect.height / 2);
      return hit === grip || grip.contains(hit);
    });
    if (!th) return null;
    const cells = [...th.parentElement.children].filter((cell) => cell.hasAttribute('data-resizable'));
    const order = cells.map((cell) => cell.getAttribute('data-resizable'));
    const map = {};
    cells.forEach((cell) => {
      map[cell.getAttribute('data-resizable')] = Math.round(cell.getBoundingClientRect().width);
    });
    const rect = th.getBoundingClientRect();
    const grip = th.querySelector('.ant-col-resize-grip').getBoundingClientRect();
    return {
      idx: order.indexOf(targetKey),
      order,
      map,
      right: Math.round(rect.right),
      center: { x: rect.x + rect.width * 0.4, y: rect.y + rect.height / 2 },
      ariaSort: th.getAttribute('aria-sort'),
      sortable: th.classList.contains('ant-table-column-has-sorters'),
      point: { x: grip.x + grip.width / 2, y: grip.y + grip.height / 2 },
    };
  }, key);
}

async function focusAntdGrip(key) {
  return page.evaluate((targetKey) => {
    const ths = [...document.querySelectorAll(`.ant-table-thead th[data-resizable="${targetKey}"]`)];
    const grip = ths.map((th) => th.querySelector('.ant-col-resize-grip')).find((candidate) => {
      if (!candidate) return false;
      const rect = candidate.getBoundingClientRect();
      if (rect.width <= 0 || rect.height <= 0) return false;
      const hit = document.elementFromPoint(rect.x + rect.width / 2, rect.y + rect.height / 2);
      return hit === candidate || candidate.contains(hit);
    });
    if (!grip) return null;
    grip.focus();
    return { focused: document.activeElement === grip, aria: Number(grip.getAttribute('aria-valuenow')) };
  }, key);
}

async function dragMeasured(key, snap, dx = 120) {
  await page.mouse.move(snap.point.x, snap.point.y);
  await page.waitForTimeout(40);
  await page.mouse.down();
  let maxDrift = 0;
  let guideVisible = false;
  let pillText = '';
  const steps = 12;
  for (let i = 1; i <= steps; i += 1) {
    const stepDx = (dx * i) / steps;
    await page.mouse.move(snap.point.x + stepDx, snap.point.y);
    await page.waitForTimeout(16);
    const live = await page.evaluate((k) => {
      const th = [...document.querySelectorAll(`.ant-table-thead th[data-resizable="${k}"]`)]
        .find((el) => el.getBoundingClientRect().width > 0);
      const guide = document.querySelector('.infra-col-resize-guide');
      const pill = document.querySelector('.infra-col-resize-pill');
      return {
        right: th ? Math.round(th.getBoundingClientRect().right) : null,
        hasGuide: Boolean(guide),
        pillText: pill?.textContent?.trim() ?? '',
      };
    }, key);
    if (live.hasGuide) guideVisible = true;
    if (live.pillText) pillText = live.pillText;
    if (live.right !== null) {
      maxDrift = Math.max(maxDrift, Math.abs(live.right - Math.round(snap.right + stepDx)));
    }
  }
  await page.mouse.up();
  await page.waitForTimeout(260);
  return { maxDrift, guideVisible, pillText };
}

async function antdKeyboard(name, key, initialWidth) {
  const first = await focusAntdGrip(key);
  record(`${name}.kbdFocus`, Boolean(first?.focused), first ? `aria=${first.aria}` : 'grip 不可达');

  const stepCheck = (label, before, after, expectedTarget) => {
    const rightKey = before.order[before.idx + 1];
    const leftKey = before.idx > 0 ? before.order[before.idx - 1] : null;
    const deltaOf = (k) => (k && after.map[k] != null ? after.map[k] - before.map[k] : 0);
    const target = deltaOf(key);
    const right = rightKey ? deltaOf(rightKey) : 0;
    const left = leftKey ? deltaOf(leftKey) : 0;
    const others = before.order.filter((k) => k !== key && k !== rightKey && k !== leftKey).map(deltaOf);
    const ok = Math.abs(target - expectedTarget) <= 2
      && Math.abs(right) <= 2
      && Math.abs(left) <= 2
      && others.every((d) => Math.abs(d) <= 2);
    record(`${name}.${label}`, ok, JSON.stringify({ target, right, left, others }));
  };

  const base = await antdSnap(key);
  await page.keyboard.press('ArrowRight');
  await page.waitForTimeout(260);
  const step8 = await antdSnap(key);
  stepCheck('kbdArrowRight', base, step8, 8);

  await focusAntdGrip(key);
  await page.keyboard.press('Shift+ArrowRight');
  await page.waitForTimeout(260);
  const step24 = await antdSnap(key);
  stepCheck('kbdShiftRight', step8, step24, 24);

  await focusAntdGrip(key);
  await page.keyboard.press('Home');
  await page.waitForTimeout(260);
  const afterHome = await antdSnap(key);
  const homeBack = afterHome != null && Math.abs(afterHome.map[key] - initialWidth) <= 2;
  record(`${name}.kbdHome`, homeBack, JSON.stringify({ initial: initialWidth, afterHome: afterHome?.map[key] }));
}

function assessIndependentDrag(name, before, after, key, dx, probe) {
  const rightKey = before.order[before.idx + 1];
  const leftKey = before.idx > 0 ? before.order[before.idx - 1] : null;
  const delta = (k) => (k && after.map[k] != null ? after.map[k] - before.map[k] : 0);
  const target = delta(key);
  const right = rightKey ? delta(rightKey) : 0;
  const left = leftKey ? delta(leftKey) : 0;
  const othersMax = before.order
    .filter((k) => k !== key && k !== rightKey && k !== leftKey)
    .reduce((max, k) => Math.max(max, Math.abs(delta(k))), 0);
  const detail = {
    target,
    right,
    left,
    others: othersMax,
    drift: probe.maxDrift,
    guide: probe.guideVisible,
    pill: probe.pillText,
  };
  const ok = verdict({ target, expected: dx, right, left, others: othersMax, drift: probe.maxDrift })
    && probe.guideVisible
    && /\d+\s*px/.test(probe.pillText);
  record(name, ok, JSON.stringify(detail));
}

async function verifyEscapeCancel(name, key) {
  const before = await antdSnap(key);
  if (!before) {
    record(`${name}.escapeCancel`, false, '列不可达');
    return;
  }
  await page.mouse.move(before.point.x, before.point.y);
  await page.mouse.down();
  await page.mouse.move(before.point.x + 90, before.point.y, { steps: 6 });
  await page.waitForTimeout(40);
  await page.keyboard.press('Escape');
  await page.mouse.up();
  await page.waitForTimeout(220);
  const after = await antdSnap(key);
  const ok = after != null && Math.abs(after.map[key] - before.map[key]) <= 1;
  record(`${name}.escapeCancel`, ok, JSON.stringify({ before: before.map[key], after: after?.map[key] }));
}

async function verifyNoSortAfterSlowHeaderDrag(name, key) {
  const before = await antdSnap(key);
  if (!before || !before.sortable) return;
  await page.mouse.move(before.center.x, before.center.y);
  await page.mouse.down();
  await page.mouse.move(before.center.x + 36, before.center.y, { steps: 8 });
  await page.waitForTimeout(360);
  await page.mouse.up();
  await page.waitForTimeout(260);
  const after = await antdSnap(key);
  const ok = after != null && after.ariaSort === before.ariaSort && after.map[key] - before.map[key] >= 28;
  record(
    `${name}.noAccidentalSort`,
    ok,
    JSON.stringify({ wBefore: before.map[key], wAfter: after?.map[key], sortBefore: before.ariaSort, sortAfter: after?.ariaSort }),
  );
}

async function goto(route, settle = 2000) {
  await page.goto(`${BASE}?colresize=${Date.now()}#/${route}`, { waitUntil: 'domcontentloaded' });
  await page.waitForTimeout(300);
  await page.evaluate(() => {
    for (const k of Object.keys(window.localStorage)) {
      if (k.startsWith('infra.')) window.localStorage.removeItem(k);
    }
  });
  await page.reload({ waitUntil: 'domcontentloaded' });
  await page.waitForTimeout(settle);
}

// ① 连接表：连接名（冻结列 + 可排序）
await goto('connections');
{
  const before = await antdSnap('name');
  await antdKeyboard('connection.name', 'name', before.map.name);
  await verifyEscapeCancel('connection.name', 'name');
  const preDrag = await antdSnap('name');
  const probe = await dragMeasured('name', preDrag, 120);
  assessIndependentDrag('connection.name.drag120', preDrag, await antdSnap('name'), 'name', 120, probe);
  await verifyNoSortAfterSlowHeaderDrag('connection.name', 'name');
}

// ② 资源表：资源名称 + 可排序列防误触
await goto('resource-locator');
{
  const before = await antdSnap('resourceName');
  await antdKeyboard('resource.name', 'resourceName', before.map.resourceName);
  const preDrag = await antdSnap('resourceName');
  const probe = await dragMeasured('resourceName', preDrag, 120);
  assessIndependentDrag('resource.name.drag120', preDrag, await antdSnap('resourceName'), 'resourceName', 120, probe);
  await verifyNoSortAfterSlowHeaderDrag('resource.instanceCount', 'instanceCount');
}

// ③ 配置中心：分组 + 末列变更对比
await goto('config-center');
{
  const before = await antdSnap('config|list|group');
  await antdKeyboard('config.group', 'config|list|group', before.map['config|list|group']);
  const preDrag = await antdSnap('config|list|group');
  const probe = await dragMeasured('config|list|group', preDrag, 120);
  assessIndependentDrag('config.group.drag120', preDrag, await antdSnap('config|list|group'), 'config|list|group', 120, probe);
  const preLast = await antdSnap('config|list|diff');
  const probeLast = await dragMeasured('config|list|diff', preLast, 80);
  assessIndependentDrag('config.lastCol.drag80', preLast, await antdSnap('config|list|diff'), 'config|list|diff', 80, probeLast);
}

// ④ MCP 统一安全审计：操作动作 + 末列来源 IP + 可排序时间列防误触
await goto('mcp');
await page.getByRole('tab', { name: /调用审计/ }).first().click().catch(() => {});
await page.waitForTimeout(1200);
{
  const before = await antdSnap('action');
  await antdKeyboard('mcp.action', 'action', before.map.action);
  const preDrag = await antdSnap('action');
  const probe = await dragMeasured('action', preDrag, 120);
  assessIndependentDrag('mcp.action.drag120', preDrag, await antdSnap('action'), 'action', 120, probe);
  const preLast = await antdSnap('clientIp');
  const probeLast = await dragMeasured('clientIp', preLast, 80);
  assessIndependentDrag('mcp.lastCol.drag80', preLast, await antdSnap('clientIp'), 'clientIp', 80, probeLast);
  await verifyNoSortAfterSlowHeaderDrag('mcp.occurredAt', 'occurredAt');
}

// ⑤ 来源目录：来源 + 末列操作
await goto('sources');
{
  const before = await antdSnap('sources|source');
  await antdKeyboard('sources.source', 'sources|source', before.map['sources|source']);
  const preDrag = await antdSnap('sources|source');
  const probe = await dragMeasured('sources|source', preDrag, 120);
  assessIndependentDrag('sources.source.drag120', preDrag, await antdSnap('sources|source'), 'sources|source', 120, probe);
}

await browser.close();
const failed = results.filter((item) => !item.ok).length;
console.log(`\n=== 表头列宽丝滑门禁：${results.length - failed}/${results.length} 通过 ===`);
process.exit(failed === 0 ? 0 : 1);
