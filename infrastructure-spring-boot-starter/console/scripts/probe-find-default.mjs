/**
 * 表内查找「默认启用」回归门禁（2026-12-02）。
 *
 * 回答一个问题：`ConsoleTable` 的 Ctrl+F 表内查找，是否在**纯 render 列**
 * （列上没有 dataIndex、只有 key + render，如 pipeline 生命周期/接入配置）的表上
 * 也真的能开？
 *
 * 背景：引擎旧条件是 `findTextOf != null || findColumns.length > 0`——而 findColumns
 * 恒为「全部列」，长度永远 >0，看起来是 true；但查找其实靠列的 dataIndex/key 取文本，
 * 纯 render 列没有 dataIndex 时按 key 取到的是行对象内部字段名（取到 undefined），
 * 命中恒 0。更早的版本则完全不启用，Ctrl+F 静默无效却没人发现。
 * 现在引擎只要还有**非操作列**就启用，并按列 dataIndex/key 拍平取值。
 *
 * 每张表断言四件事：表锚存在 → Ctrl+F 出现查找条 → 填词后命中数 >0 → 命中行被高亮。
 *
 * 前置：npm run build；flat-preview 在 PREVIEW_PORT 提供产物（端口真源 scripts/previewPort.mjs）。
 * 用法：PREVIEW_PORT=18900 node scripts/probe-find-default.mjs
 */
import { previewPort } from './previewPort.mjs';
import { createRequire } from 'node:module';
const require = createRequire(import.meta.url);
const { chromium } = require('playwright');

const BASE = `http://127.0.0.1:${previewPort()}`;

const browser = await chromium.launch({ headless: true });
const context = await browser.newContext({ viewport: { width: 1440, height: 900 } });
await context.addInitScript(() => {
  localStorage.setItem('quote-hub-admin-auth', JSON.stringify({ state: { token: 'find-default-gate' }, version: 0 }));
  localStorage.removeItem('infra.console.prefs.v1');
});
const page = await context.newPage();

const results = [];
const record = (name, ok, detail) => {
  results.push({ name, ok, detail });
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` — ${detail}` : ''}`);
};

try {
  const cases = [
    { route: 'pipeline', tableId: 'pipeline', panel: '#/pipeline' },
    { route: 'sources', tableId: 'sources|directory', panel: null },
    { route: 'config-center', tableId: 'config|list', panel: null },
    // 纯 render 列的代表：消费连接实例表（列只有 key+render，无 dataIndex）。
    // 旧引擎在这类表上按 key 取到行内部字段名而命中恒 0——这条就是那次的回归锁。
    { route: 'connections', tableId: 'connections|instances', panel: null, enter: '实例聚合' },
  ];

  for (const { route, tableId, enter } of cases) {
    await page.goto(`${BASE}?t=${Date.now()}#/${route}`, { waitUntil: 'domcontentloaded' });
    if (enter) {
      // 有些表默认视图不渲染（如连接页默认「连接条目」，实例聚合表要切过去）。
      // 先等进入条件出现再点，超时即判该表未进入，而不是把「没渲染」误记成「查找坏了」。
      const trigger = page.getByText(enter, { exact: true }).first();
      const ok = await trigger.waitFor({ state: 'visible', timeout: 15000 }).then(() => true).catch(() => false);
      if (!ok) { record(`${tableId}.enter`, false, `未找到入口「${enter}」`); continue; }
      await trigger.click();
      await page.waitForTimeout(600);
    }
    const table = page.locator(`[data-console-table="${tableId}"]`);
    const present = await table.first().waitFor({ state: 'attached', timeout: 20000 }).then(() => true).catch(() => false);
    if (!present) { record(`${tableId}.present`, false, '未找到表锚'); continue; }
    record(`${tableId}.present`, true, '');

    await table.locator('.ant-table-thead th').first().click();
    await page.keyboard.press('Control+f');
    const bar = page.locator('.infra-tsb').first();
    const barVisible = await bar.isVisible().catch(() => false);
    record(`${tableId}.findBarOpen`, barVisible, `infra-tsb visible=${barVisible}`);
    if (!barVisible) continue;

    const input = bar.locator('input').first();
    const rows = table.locator('tbody tr.ant-table-row');
    const rowCount = await rows.count();
    let needle = '';
    for (let i = 0; i < Math.min(rowCount, 6) && !needle; i += 1) {
      const text = await rows.nth(i).innerText().catch(() => '');
      needle = text.split(/\s+/).find((t) => t.length >= 4) ?? '';
    }
    if (!needle) { record(`${tableId}.sample`, false, `rowsShown=${rowCount}`); continue; }
    await input.fill(needle);
    await page.waitForTimeout(450);
    const countText = (await bar.innerText()).replace(/\s+/g, ' ').trim();
    const m = /(\d+)\s*\/\s*(\d+)/.exec(countText);
    record(`${tableId}.findHits`, !!m && Number(m[2]) > 0, `needle="${needle}" bar="${countText.slice(0, 48)}"`);
    const highlighted = await table.locator('tr.find-hit, tr.find-hit-current').count();
    record(`${tableId}.rowsHighlighted`, highlighted > 0, `highlighted=${highlighted}`);
    await page.keyboard.press('Escape');
  }
} finally {
  await browser.close();
}

const failed = results.filter((r) => !r.ok);
console.log(`\n=== 汇总：${results.length - failed.length}/${results.length} 通过 ===`);
process.exit(failed.length ? 1 : 0);
