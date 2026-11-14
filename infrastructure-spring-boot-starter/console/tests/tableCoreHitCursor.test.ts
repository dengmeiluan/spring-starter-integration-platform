import assert from 'node:assert/strict';
import test from 'node:test';
import { initialCursor, nextCursor, prevCursor, clampCursor } from '../src/utils/table-core/hitCursor.ts';

/* 自 es console useHitNav 游标语义平移（237 批 I1）——1-based 回绕+收缩钳制 */

test('初值：count>0 落 1，否则 0', () => {
  assert.equal(initialCursor(3), 1);
  assert.equal(initialCursor(0), 0);
});

test('next 到尾回绕到 1', () => {
  assert.equal(nextCursor(1, 3), 2);
  assert.equal(nextCursor(3, 3), 1);
});

test('prev 到头回绕到 count', () => {
  assert.equal(prevCursor(1, 3), 3);
  assert.equal(prevCursor(3, 3), 2);
});

test('count 归零→0；current=0 且 count>0→1；超界→钳 count', () => {
  assert.equal(clampCursor(2, 0), 0);
  assert.equal(clampCursor(0, 3), 1);
  assert.equal(clampCursor(5, 3), 3);
});
