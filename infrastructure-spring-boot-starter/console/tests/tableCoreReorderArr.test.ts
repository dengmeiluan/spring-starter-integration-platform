import assert from 'node:assert/strict';
import test from 'node:test';
import { reorderArr } from '../src/utils/table-core/reorderArr.ts';

/* 自 es console useColDrag.spec reorderArr describe 平移（237 批 I1） */

test('后插：a 拖到 c 后', () => {
  assert.deepEqual(reorderArr(['a', 'b', 'c', 'd'], 'a', 'c', 'after'), ['b', 'c', 'a', 'd']);
});

test('前插：d 拖到 b 前', () => {
  assert.deepEqual(reorderArr(['a', 'b', 'c', 'd'], 'd', 'b', 'before'), ['a', 'd', 'b', 'c']);
});

test('同列 no-op（引用相等）；未知列 no-op', () => {
  const base = ['a', 'b', 'c', 'd'];
  assert.equal(reorderArr(base, 'a', 'a', 'before'), base);
  assert.equal(reorderArr(base, 'x', 'b', 'before'), base);
  assert.equal(reorderArr(base, 'a', 'x', 'before'), base);
});

test('冻结钳位：minIdx=1 时前插到首位被钳到 1', () => {
  assert.deepEqual(reorderArr(['k', 'a', 'b', 'c'], 'b', 'a', 'before', 1), ['k', 'b', 'a', 'c']);
});
