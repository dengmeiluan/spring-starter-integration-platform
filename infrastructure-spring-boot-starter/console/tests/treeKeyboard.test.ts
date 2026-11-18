import assert from 'node:assert/strict';
import test from 'node:test';
import { nextTreeIndex } from '../src/features/config-center/treeKeyboard.ts';

/**
 * 树键盘导航的边界（2026-11-18）。
 * 这些边界在 UI 上几乎看不出来，只能靠单测钉住。
 */

test('↑↓ 逐项移动', () => {
  assert.equal(nextTreeIndex(0, 5, 'ArrowDown'), 1);
  assert.equal(nextTreeIndex(3, 5, 'ArrowDown'), 4);
  assert.equal(nextTreeIndex(4, 5, 'ArrowUp'), 3);
});

test('越界不环绕：首项按 ↑ 留在首项，末项按 ↓ 留在末项', () => {
  // 环绕会让人"按错一下飞到另一端"，在几百个分组的目录里尤其恼人
  assert.equal(nextTreeIndex(0, 5, 'ArrowUp'), 0);
  assert.equal(nextTreeIndex(4, 5, 'ArrowDown'), 4);
});

test('Home / End 直达两端', () => {
  assert.equal(nextTreeIndex(3, 5, 'Home'), 0);
  assert.equal(nextTreeIndex(1, 5, 'End'), 4);
});

test('单项列表：任何导航键都停在 0', () => {
  for (const key of ['ArrowDown', 'ArrowUp', 'Home', 'End']) {
    assert.equal(nextTreeIndex(0, 1, key), 0, `${key} 应停在唯一项`);
  }
});

test('空列表返回 null（调用方保持原样，不炸）', () => {
  assert.equal(nextTreeIndex(0, 0, 'ArrowDown'), null);
});

test('无关按键返回 null：不抢 Enter/Space/字母键的既有语义', () => {
  for (const key of ['Enter', ' ', 'a', 'Tab', 'Escape']) {
    assert.equal(nextTreeIndex(2, 5, key), null, `「${key}」不应改变焦点`);
  }
});

test('入参越界时先钳制再计算（DOM 顺序变化也不会算出负数索引）', () => {
  // 99 先钳到末项 4，再按 ↑ → 3（原先我把期望写成 4，是期望错、实现对）
  assert.equal(nextTreeIndex(99, 5, 'ArrowUp'), 3);
  assert.equal(nextTreeIndex(-3, 5, 'ArrowDown'), 1);
});
