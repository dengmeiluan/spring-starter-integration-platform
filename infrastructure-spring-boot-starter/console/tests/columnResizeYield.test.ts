import assert from 'node:assert/strict';
import { yieldResizeWidths, type YieldColumn } from '../src/utils/columnResizeYield.ts';
import test from 'node:test';

/**
 * 列宽「右侧让位」纯函数（2026-11-27 用户实报：向右拖却压左侧列）。
 *
 * 语义：向右拖只从右侧邻列依次扣减（不低于 min），左侧列宽不变、总宽不变；
 * 右邻触底时本列只增长已让出量；向左拖把减量还给右邻（对称）。
 */
const cols = (spec: Array<[string, number, number?]>): YieldColumn[] => spec.map(([key, width, min]) => ({
  key,
  width,
  min: min ?? 60,
  max: 480,
}));

test('向右拖：本列变宽，增量全由右邻承担（左侧列宽不变）', () => {
  const before = cols([['a', 200], ['b', 160], ['c', 140]]);
  const after = yieldResizeWidths(before, 1, 220);
  assert.deepEqual(after.map((c) => [c.key, c.width]), [['a', 200], ['b', 220], ['c', 80]]);
  assert.deepEqual(before.map((c) => c.width), [200, 160, 140], '入参不得被原地修改');
});

test('右邻不足时继续啃更右的列（依次扣减）', () => {
  const before = cols([['a', 200], ['b', 160], ['c', 100], ['d', 100]]);
  const after = yieldResizeWidths(before, 0, 260);
  // a +60：b(160→100) 让 60
  assert.deepEqual(after.map((c) => c.width), [260, 100, 100, 100]);
  const after2 = yieldResizeWidths(before, 0, 300);
  // a +100：b 有 100 可让（160→60 触底），c/d 不动
  assert.deepEqual(after2.map((c) => c.width), [300, 60, 100, 100]);
});

test('右侧全部触底：本列只增长已让出的量，绝不向左借宽', () => {
  const bottomed = cols([['a', 200], ['b', 100, 100], ['c', 100, 100]]);
  const stuck = yieldResizeWidths(bottomed, 0, 400);
  assert.deepEqual(stuck.map((c) => c.width), [200, 100, 100], '无可让空间时本列不得增长');
  const spare = cols([['a', 200], ['b', 100, 60], ['c', 100, 60]]);
  const partial = yieldResizeWidths(spare, 0, 400);
  assert.deepEqual(partial.map((c) => c.width), [280, 60, 60], '右邻合计只让 80，本列只 +80');
});

test('向左拖：减量对称还给右邻（总宽不变）', () => {
  const before = cols([['a', 300], ['b', 100], ['c', 200]]);
  const after = yieldResizeWidths(before, 0, 240);
  assert.deepEqual(after.map((c) => c.width), [240, 160, 200]);
});

test('目标列自身受 min/max 钳制（增长仍受右邻可让量封顶）', () => {
  const before = cols([['a', 200, 96], ['b', 160, 96]]);
  assert.equal(yieldResizeWidths(before, 0, 10)[0].width, 96);
  // 上限 480 但右邻只让 64（160→96）：本列 200+64=264，绝不撑破容器
  assert.equal(yieldResizeWidths(before, 0, 9999)[0].width, 264);
});
