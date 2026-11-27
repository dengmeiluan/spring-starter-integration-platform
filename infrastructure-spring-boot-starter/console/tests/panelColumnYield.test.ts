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
