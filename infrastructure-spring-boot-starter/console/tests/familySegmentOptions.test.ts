import assert from 'node:assert/strict';
import test from 'node:test';
import type { ConnectionFamilyBaseline } from '../src/pages/familySegmentOptions.ts';
import {
  buildConnectionFamilySegmentOptions,
} from '../src/pages/familySegmentOptions.ts';

// W3 Task 15：aggregateConnectionFamilyBaseline（前端近似聚合）已退役，基线唯一来源
// 是页面从后端 facets 快照全量口径转换的 { counts: Map(entries), total }（与
// ConnectionsPage 的 facetFamilyBaseline 同构）。测试直接手写同构基线。
const baselineOf = (
  entries: readonly (readonly [string, number])[],
  total?: number,
): ConnectionFamilyBaseline => ({
  counts: new Map(entries),
  total: total ?? entries.reduce((sum, [, count]) => sum + count, 0),
});

test('unrecognized architecture records never render as an "undefined" segment option', () => {
  // Critical #1 复现：architectureType 为 null 的记录曾被聚进 'UNKNOWN' 键，
  // connectionArchitectureLabel('UNKNOWN') 返回 undefined，选项渲染成 "undefined (3)"；
  // 且后端按 UNKNOWN 过滤必得空列表。后端 facet 把 null 归一为空串键，空串桶
  // 走「待识别架构」且不可选中。
  const options = buildConnectionFamilySegmentOptions(
    baselineOf([['', 3], ['DATABASE', 1]]),
  );

  for (const option of options) {
    assert.doesNotMatch(option.label, /undefined/);
  }
  const unrecognized = options.find((option) => option.label.includes('待识别架构'));
  assert.ok(unrecognized, '待识别桶必须存在');
  assert.equal(unrecognized.label, '待识别架构 (3)');
  assert.equal(unrecognized.disabled, true);
  assert.equal(unrecognized.title, '暂不支持按待识别筛选');
  // 待识别计数仍计入「全部」
  assert.equal(options[0].label, '全部 (4)');
});

test('recognized families are labeled, sorted by count, and selectable', () => {
  const options = buildConnectionFamilySegmentOptions(
    baselineOf([['CACHE', 1], ['DATABASE', 2]]),
  );

  assert.deepEqual(
    options.map((option) => option.label),
    ['全部 (3)', '数据库 (2)', '缓存 (1)'],
  );
  assert.equal(options[0].value, 'ALL');
  assert.equal(options[1].disabled, undefined);
  assert.equal(options[2].disabled, undefined);
});

test('options are built from the supplied baseline so counts survive family filtering', () => {
  // Important #2：facets 基线是快照全量口径，不受当前族筛选影响——选中某族后
  // 选项不坍缩，「全部 (N)」保持未按族筛选的总量。
  const fromBaseline = buildConnectionFamilySegmentOptions(
    baselineOf([['DATABASE', 1], ['CACHE', 1], ['', 1]]),
  );
  // 对照：若直接用筛选后口径的基线，选项坍缩且「全部」计数失真——页面不得这么做。
  const fromCollapsed = buildConnectionFamilySegmentOptions(
    baselineOf([['DATABASE', 1]]),
  );

  assert.deepEqual(
    fromBaseline.map((option) => option.label),
    ['全部 (3)', '数据库 (1)', '缓存 (1)', '待识别架构 (1)'],
  );
  assert.deepEqual(
    fromCollapsed.map((option) => option.label),
    ['全部 (1)', '数据库 (1)'],
  );
});

test('an empty snapshot still renders a selectable 全部 entry and nothing else', () => {
  const options = buildConnectionFamilySegmentOptions(baselineOf([]));
  assert.deepEqual(options.map((option) => option.label), ['全部 (0)']);
});
