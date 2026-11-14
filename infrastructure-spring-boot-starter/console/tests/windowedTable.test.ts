import assert from 'node:assert/strict';
import test from 'node:test';
import {
  calculateRenderWindow,
  calculateWindowSpacers,
  renderWindowCovers,
} from '../src/features/windowedTable.ts';

test('render window covers viewport with overscan and clamps to total (68 轮窗口化)', () => {
  // 常规：滚动 1000px、行高 50、视口 400、总 100 → start=14（1000/50-6 过扫），
  // 可见 8 + 双侧过扫 12 → count=20
  assert.deepEqual(calculateRenderWindow(1000, 400, 50, 100), { start: 14, count: 20 });
  // 顶部：start 钳 0
  assert.deepEqual(calculateRenderWindow(0, 400, 50, 100).start, 0);
  // 尾部：start+count 不越 total（深滚后筛选缩量时 scrollTop 瞬间超界）
  const tail = calculateRenderWindow(100000, 400, 50, 100);
  assert.equal(tail.start + tail.count, 100);
  // 非法行高兜底 87；0 行时 count=0
  assert.deepEqual(calculateRenderWindow(100, 400, 0, 0), { start: 0, count: 0 });
});

test('window covers check keeps the window while it still covers (滚动量化)', () => {
  const win = { start: 14, count: 20 };
  // 可见区 20..28，窗口 14..34：±3 行余量内保持窗口（零重渲滚动帧）
  assert.equal(renderWindowCovers(win, 1000, 400, 50, 100), true);
  // 可见区上缘越过窗口顶+余量（scrollTop=650 → firstVisible-3=10 < start 14）→ 滑移
  assert.equal(renderWindowCovers(win, 650, 400, 50, 100), false);
  // 空窗口（初始态）永不覆盖 → 首帧即建窗
  assert.equal(renderWindowCovers({ start: 0, count: 0 }, 0, 400, 50, 100), false);
});

test('window spacers keep scrollbar proportional (68 轮窗口化)', () => {
  // 窗口 [20, 30) 总 100 行高 50 → 顶 1000、底 3500
  assert.deepEqual(calculateWindowSpacers(20, 10, 50, 100), { top: 1000, bottom: 3500 });
  // 全量渲染（0 行窗口未初始化）：零占位
  assert.deepEqual(calculateWindowSpacers(0, 0, 50, 0), { top: 0, bottom: 0 });
});
