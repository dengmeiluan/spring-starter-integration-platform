import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

// 第四十九轮（2026-09-07 可视化轴收官）：产品结构健康热力格——空态 Hero 里
// 行=产品（总量降序）、列=结构状态固定序、格=计数+语义色；点击格=联动筛选
// 该产品+该状态（setQuery 原子双 key，KeepAlive 纪律）；0 格显「·」不可点。
const gridSource = readFileSync(
  new URL('../src/pages/HealthHeatGrid.tsx', import.meta.url),
  'utf8',
);
const pageSource = readFileSync(
  new URL('../src/pages/ResourceLocatorPage.tsx', import.meta.url),
  'utf8',
);
const cssSource = readFileSync(
  new URL('../src/styles/resource-locator.css', import.meta.url),
  'utf8',
);
const normalized = (source: string) => source.replace(/\s+/g, ' ');

test('hero aggregates cross counts per product, total desc', () => {
  const src = normalized(gridSource);
  assert.ok(src.includes('(counts || []).forEach((item) => {'));
  assert.ok(src.includes('row.total += item.logicalCount;'));
  assert.ok(src.includes('.sort((a, b) => b.total - a.total)'));
  // 状态列固定序 + 语义色四档
  assert.ok(src.includes("const STATUS_ORDER = ['CONSISTENT', 'STRUCTURE_DRIFT', 'UNFINGERPRINTED', 'NOT_APPLICABLE'];"));
  assert.ok(src.includes("STRUCTURE_DRIFT: 'is-drift',"));
  // 旧后端兼容：counts 缺省/空 → 空态提示，不渲染格阵
  assert.ok(src.includes('if (productRows.length === 0) {'));
});

test('grid cell: zero renders dot and is not clickable; hover gives share', () => {
  const src = normalized(gridSource);
  assert.ok(src.includes("{count === 0 ? '·' : count.toLocaleString()}"));
  assert.ok(src.includes('onClick={() => count > 0 && onPick(row.productType, status)}'));
  assert.ok(src.includes('· 占 ${row.productType} 的 ${pct}%`'));
});

test('page wires pick cell to atomic dual-key query update', () => {
  const src = normalized(pageSource);
  // setQuery 一次设两维（productTypes+structureStatuses）——KeepAlive 页内联动 setState 驱动
  assert.ok(src.includes('onPick={(productType: string, structureStatus: string) => {'));
  assert.ok(src.includes('productTypes: [productType] as InfrastructureProductType[],'));
  assert.ok(src.includes('structureStatuses: [structureStatus] as InfrastructureStructureStatus[],'));
  assert.ok(src.includes('pageNum: 1,'));
  // 入口=漂移 chip 的 Popover（常驻零纵向成本）
  assert.ok(src.includes('overlayClassName="infra-health-grid-popover"'));
  assert.ok(src.includes('counts={catalogStats?.productStructureCounts || []}'));
});

test('health grid css: four semantic tones and reduced-motion guard', () => {
  assert.ok(cssSource.includes('.infra-health-grid-cell.is-ok {'));
  assert.ok(cssSource.includes('.infra-health-grid-cell.is-drift {'));
  assert.ok(cssSource.includes('.infra-health-grid-cell.is-unknown {'));
  assert.ok(cssSource.includes('.infra-health-grid-cell.is-na {'));
  assert.ok(cssSource.includes('@media (prefers-reduced-motion: reduce)'));
  // 色值全走 token（无硬编码十六进制）
  const gridBlock = cssSource.slice(cssSource.indexOf('.infra-health-grid {'));
  assert.ok(!/[#:]\s*#[0-9a-fA-F]{3,6}/.test(gridBlock.slice(0, 600)));
});
