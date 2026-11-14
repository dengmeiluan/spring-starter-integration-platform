import assert from 'node:assert/strict';
import test from 'node:test';
import type { InfrastructureConnectionQuery, InfrastructureSuggestVO } from '../src/api/infrastructure.ts';
// @ts-expect-error Node's native TypeScript test runner requires the explicit extension.
import {
  filterChipItemsOf,
  removeFilterChip,
  suggestMenuItems,
  toggleFilterChip,
} from '../src/features/connections/filterChipsView.ts';

/**
 * Plan2-C2：chips 行视图模型——chips 摘除与「+ 加条件」落定共用 toggle 单一入口，
 * 维度中文名与后端 DIMENSION_LABELS 同词；suggest 项剔除已激活同值、占比经渲染层钳制。
 */

const suggest = (overrides: Partial<InfrastructureSuggestVO>): InfrastructureSuggestVO => ({
  dimension: 'environment',
  dimensionLabel: '环境',
  value: 'prd',
  label: '生产',
  count: 103,
  share: 0.36,
  ...overrides,
});

test('filterChipItemsOf：维度中文名成 chip 标题，keyword 不加前缀', () => {
  const items = filterChipItemsOf({
    environments: ['prd'],
    healthStates: ['BLOCKED'],
    keyword: 'orders',
  } as InfrastructureConnectionQuery);
  assert.deepEqual(items.map((item) => item.title), ['环境:prd', '健康:BLOCKED', 'orders']);
  assert.deepEqual(items.map((item) => item.key), ['environments:prd', 'healthStates:BLOCKED', 'keyword:orders']);
  assert.ok(items.length > 0, 'chips 产出为空——判据空转');
});

test('removeFilterChip 摘除；toggleFilterChip 是 chips/加条件共用的单一翻转入口', () => {
  const query = { environments: ['prd', 'uat'] } as InfrastructureConnectionQuery;
  const chip = filterChipItemsOf(query)[0];
  const removed = removeFilterChip(query, chip);
  assert.deepEqual(removed.environments, ['uat']);
  // 翻转加一个
  const added = toggleFilterChip(query, 'productTypes', 'MYSQL');
  assert.deepEqual(added.productTypes, ['MYSQL']);
  assert.deepEqual(added.environments, ['prd', 'uat']);
  // 翻转再翻回 = 摘除（两处 UI 用同一函数，行为必然一致）
  assert.deepEqual(toggleFilterChip(added, 'productTypes', 'MYSQL').productTypes, undefined);
});

test('suggestMenuItems：维度映射、已激活同值剔除、计数与钳制后的占比', () => {
  const query = { environments: ['prd'] } as InfrastructureConnectionQuery;
  const items = suggestMenuItems([
    suggest({}),
    // 已激活同值：剔除，菜单不再提供重复落定
    suggest({ value: 'uat', label: 'UAT', count: 88, share: 0.31 }),
    // share 越界（后端刻意不钳制）→ 渲染层钳到 100%
    suggest({ dimension: 'healthState', dimensionLabel: '健康', value: 'BLOCKED', label: '阻断', count: 26, share: 1.4 }),
    // 未知维度：闭合契约，不产生野筛选
    suggest({ dimension: 'unknownDim', dimensionLabel: '未知', value: 'x', label: 'X', count: 1, share: 0.01 }),
  ], query);

  assert.deepEqual(items.map((item) => item.field), ['environments', 'healthStates']);
  // prd 已被剔除，环境维剩 UAT
  assert.equal(items[0].label, '环境 = UAT');
  assert.equal(items[0].count, 88);
  assert.equal(items[0].sharePercent, 31);
  assert.equal(items[1].label, '健康 = 阻断');
  assert.equal(items[1].sharePercent, 100);
  assert.ok(!items.some((item) => item.value === 'prd'), '已激活的 环境生产 不应再出现在菜单里');
});

test('suggestMenuItems 空响应安全', () => {
  assert.deepEqual(suggestMenuItems(null, {} as InfrastructureConnectionQuery), []);
  assert.deepEqual(suggestMenuItems([], {} as InfrastructureConnectionQuery), []);
});
