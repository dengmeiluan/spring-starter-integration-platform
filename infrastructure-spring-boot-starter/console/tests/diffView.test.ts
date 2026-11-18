import assert from 'node:assert/strict';
import test from 'node:test';
import { diffLinesForView } from '../src/features/config-center/diffView.ts';

/** 对比视图行筛选的边界（2026-11-18）。 */

const lines = [
  { kind: 'EQUAL', left: 'a' },
  { kind: 'CHANGED', left: 'b', right: 'B' },
  { kind: 'EQUAL', left: 'c' },
  { kind: 'ADDED', right: 'd' },
  { kind: 'REMOVED', left: 'e' },
];

test('默认（只看差异=关）保留全部行，顺序不变', () => {
  const view = diffLinesForView(lines, false);
  assert.equal(view.lines.length, 5);
  assert.deepEqual(view.lines.map((l) => l.kind), ['EQUAL', 'CHANGED', 'EQUAL', 'ADDED', 'REMOVED']);
});

test('只看差异时只留 ADDED/REMOVED/CHANGED', () => {
  const view = diffLinesForView(lines, true);
  assert.deepEqual(view.lines.map((l) => l.kind), ['CHANGED', 'ADDED', 'REMOVED']);
});

test('差异计数按全量算，不受开关影响', () => {
  assert.equal(diffLinesForView(lines, false).changedCount, 3);
  assert.equal(diffLinesForView(lines, true).changedCount, 3);
});

test('全等判定：没有任何差异行即 identical', () => {
  const same = [{ kind: 'EQUAL' }, { kind: 'EQUAL' }];
  assert.equal(diffLinesForView(same, false).identical, true);
  assert.equal(diffLinesForView(same, true).lines.length, 0, '全等时只看差异应为空');
  assert.equal(diffLinesForView(lines, false).identical, false);
});

test('空输入不抛', () => {
  const view = diffLinesForView([], true);
  assert.deepEqual(view.lines, []);
  assert.equal(view.changedCount, 0);
  assert.equal(view.identical, true);
});
