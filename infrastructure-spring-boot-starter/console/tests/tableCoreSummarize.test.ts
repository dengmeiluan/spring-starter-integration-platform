import assert from 'node:assert/strict';
import test from 'node:test';
import { summarize } from '../src/utils/table-core/summarize.ts';

/* 自 es console summarize.spec.ts 平移（237 批 I1）——口径逐条对齐 */

test('空集：全零 + avg/min/max null', () => {
  assert.deepEqual(summarize([]), { count: 0, numCount: 0, skipped: 0, distinct: 0, sum: 0, avg: null, min: null, max: null });
});

test('全数值：sum/avg/min/max/count 正确', () => {
  assert.deepEqual(summarize([3, 1, 2]), { count: 3, numCount: 3, skipped: 0, distinct: 3, sum: 6, avg: 2, min: 1, max: 3 });
});

test('混合：数字字符串/NaN/Infinity/null/布尔计入 skipped 不进 sum', () => {
  const s = summarize([1, '2', NaN, Infinity, null, true, 3]);
  assert.equal(s.count, 7);
  assert.equal(s.numCount, 2);
  assert.equal(s.skipped, 5);
  assert.equal(s.sum, 4);
  assert.equal(s.min, 1);
  assert.equal(s.max, 3);
});

test('全非数值：sum=0、avg/min/max=null、distinct 仍统计', () => {
  const s = summarize(['a', 'b', 'a']);
  assert.equal(s.numCount, 0);
  assert.equal(s.sum, 0);
  assert.equal(s.avg, null);
  assert.equal(s.min, null);
  assert.equal(s.max, null);
  assert.equal(s.distinct, 2);
});

test('十万级大数组 min/max 不炸（Math.min 展开风险回归锁）', () => {
  const big: number[] = [];
  for (let i = 100000; i > 0; i--) big.push(i);
  const s = summarize(big);
  assert.equal(s.numCount, 100000);
  assert.equal(s.min, 1);
  assert.equal(s.max, 100000);
  assert.equal(s.sum, 5000050000);
});

test('distinct：对象按 JSON.stringify 归一去重', () => {
  const s = summarize([{ a: 1 }, { a: 1 }, { a: 2 }, 'x']);
  assert.equal(s.distinct, 3);
});
