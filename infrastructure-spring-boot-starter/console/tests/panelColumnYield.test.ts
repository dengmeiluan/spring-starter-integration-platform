import assert from 'node:assert/strict';
import test from 'node:test';
import { yieldedPanelWidths } from '../src/utils/panelColumnYield.ts';

/**
 * 面板列宽「按列序让位」提交（2026-11-27 遗留拖宽面收编）。
 * 抽屉子表/定义表/导出预检三处的记忆是无序 map；统一拖拽语义要靠列序，
 * 本纯函数是它们共同的让位入口。判据同 verify:col-resize：右邻让位、左邻不动。
 */
const keys = ['a', 'b', 'c'];
const widths = [100, 100, 100];

test('向右拖：目标变宽、右邻让位、左邻不动', () => {
  const { next, changed } = yieldedPanelWidths({ keys, widths, index: 1, px: 140 });
  assert.equal(changed, true);
  assert.equal(next.b, 140);
  assert.equal(next.c, 60);
  assert.equal(next.a, undefined);
});

test('左邻永不让位（向右拖不会压左侧）', () => {
  const { next } = yieldedPanelWidths({ keys, widths, index: 1, px: 200 });
  assert.equal(next.a, undefined);
});

test('右邻触底即止，目标只增长已让出的部分', () => {
  const { next } = yieldedPanelWidths({ keys, widths: [100, 100, 50], index: 1, px: 200, min: 40 });
  assert.equal(next.c, 40);
  assert.equal(next.b, 110);
});

test('向左收窄：减量还给右邻（总宽守常）', () => {
  const { next } = yieldedPanelWidths({ keys, widths, index: 1, px: 60 });
  assert.equal(next.b, 60);
  assert.equal(next.c, 140);
});

test('未变化（差额 <0.5）不写回，避免污染其他 section 偏好', () => {
  const { next, changed } = yieldedPanelWidths({ keys, widths, index: 1, px: 100.2 });
  assert.equal(changed, false);
  assert.deepEqual(next, {});
});

test('越界 index 安全返回空增量', () => {
  assert.deepEqual(yieldedPanelWidths({ keys, widths, index: 9, px: 200 }), { next: {}, changed: false });
});

test('无关的窄列（低于全局最小宽）不因让位被抬高（2026-12-03 来源表实测）', () => {
  // 目标列 +8、右邻让位 -8；a/d 原宽 56/48 低于 min=60，算法内部会夹到 60，
  // 但它们既非目标也非让位方——不得写回（否则键盘调一次宽，无关列集体变胖）。
  const { next } = yieldedPanelWidths({
    keys: ['a', 'b', 'c', 'd'], widths: [56, 260, 180, 48], index: 1, px: 268, min: 60,
  });
  assert.equal(next.a, undefined);
  assert.equal(next.d, undefined);
  assert.equal(next.b, 268);
  assert.equal(next.c, 172);
});
