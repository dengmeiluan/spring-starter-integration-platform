import assert from 'node:assert/strict';
import test from 'node:test';
import { ensureWindowIncludes } from '../src/features/windowedTable.ts';

/**
 * 锚定窗口（2026-11-19）。
 *
 * <p>背景：连接表格的渲染窗口是滚动驱动的，键盘导航聚焦某行后窗口重算会把该行移出范围，
 * 行节点被卸载 → `document.activeElement` 退化成 `<body>`。实测时间线：焦点稳定到 207ms，
 * 264ms 时行数 16→14、焦点变 BODY。
 *
 * <p>这个纯函数负责"无论如何都让窗口包含锚点行"，用单测钉住——窗口算错只会表现为
 * "偶尔丢焦点"，人眼极难复现。
 */
test('锚点在窗口内：窗口不变', () => {
  const view = { start: 10, count: 20 };
  assert.deepEqual(ensureWindowIncludes(view, 15, 100), view);
});

test('锚点在窗口之前：窗口起点前移，且高度至少容纳到原窗口末尾', () => {
  const out = ensureWindowIncludes({ start: 20, count: 10 }, 5, 100);
  assert.equal(out.start, 5);
  assert.ok(out.start + out.count >= 30, '不得缩掉原窗口覆盖的行');
  assert.ok(out.start <= 5 && 5 < out.start + out.count, '必须包含锚点');
});

test('锚点在窗口之后：窗口扩张到包含锚点', () => {
  const out = ensureWindowIncludes({ start: 0, count: 10 }, 25, 100);
  assert.equal(out.start, 0);
  assert.ok(25 < out.start + out.count, '必须包含锚点');
});

test('锚点越界（负数或 >= total）时原样返回，不制造非法窗口', () => {
  const view = { start: 3, count: 5 };
  assert.deepEqual(ensureWindowIncludes(view, -1, 10), view);
  assert.deepEqual(ensureWindowIncludes(view, 10, 10), view);
  assert.deepEqual(ensureWindowIncludes(view, 0, 0), view);
});

test('单行表格与末行锚点', () => {
  const one = ensureWindowIncludes({ start: 0, count: 1 }, 0, 1);
  assert.deepEqual(one, { start: 0, count: 1 });
  const last = ensureWindowIncludes({ start: 0, count: 5 }, 9, 10);
  assert.ok(9 < last.start + last.count);
});
