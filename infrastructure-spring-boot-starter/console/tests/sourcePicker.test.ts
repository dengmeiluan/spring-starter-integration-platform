import assert from 'node:assert/strict';
import test from 'node:test';
import { SOURCE_REVEAL_STEP, sourcePickerView } from '../src/features/resource-locator/sourcePicker.ts';

/** 来源弹层取景规则（2026-11-18）：筛、排、截断、报剩余。 */

const src = (label: string, itemCount: number) => ({ sourceId: `id-${label}`, sourceLabel: label, itemCount });

test('默认按体量降序，只给前 N 条并报剩余', () => {
  const list = [src('small', 1), src('big', 900), src('mid', 50), src('tiny', 0)];
  const view = sourcePickerView(list, '', 2);
  assert.deepEqual(view.visible.map((s) => s.sourceLabel), ['big', 'mid']);
  assert.equal(view.remaining, 2);
  assert.equal(view.total, 4);
});

test('筛选按来源名做大小写无关的子串匹配', () => {
  const list = [src('MYSQL · uat · tencent-uat', 100), src('REDIS · prod · aliyun-prod', 5)];
  const view = sourcePickerView(list, 'prod', SOURCE_REVEAL_STEP);
  assert.deepEqual(view.visible.map((s) => s.sourceLabel), ['REDIS · prod · aliyun-prod']);
  assert.equal(view.remaining, 0);
});

test('筛不到时说清 total=0（而不是给一个空列表让人猜）', () => {
  const view = sourcePickerView([src('a', 1)], 'zzz', 10);
  assert.equal(view.total, 0);
  assert.deepEqual(view.visible, []);
});

test('体量并列时按标签字典序，顺序稳定不跳动', () => {
  const view = sourcePickerView([src('b', 5), src('a', 5), src('c', 5)], '', 10);
  assert.deepEqual(view.visible.map((s) => s.sourceLabel), ['a', 'b', 'c']);
});

test('reveal 非法值（0 / 负数 / 小数）被钳到至少 1 条，不会渲染成空弹层', () => {
  assert.equal(sourcePickerView([src('a', 1)], '', 0).visible.length, 1);
  assert.equal(sourcePickerView([src('a', 1)], '', -5).visible.length, 1);
  assert.equal(sourcePickerView([src('a', 1), src('b', 2)], '', 1.9).visible.length, 1);
});

test('空输入不抛', () => {
  const view = sourcePickerView([], '', SOURCE_REVEAL_STEP);
  assert.equal(view.total, 0);
  assert.equal(view.remaining, 0);
});
