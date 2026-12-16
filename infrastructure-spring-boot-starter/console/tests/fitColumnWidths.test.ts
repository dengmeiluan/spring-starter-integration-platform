/*
 * fitColumnWidths（2026-12-02）：配置中心 1024 档列宽收缩的判据单测。
 * 收编时旧自绘网格的 fitCcColWidths 丢了，导致 810px 声明宽在 627 容器里横滚 198px。
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { fitColumnWidths } from '../src/features/table-align/fitColumnWidths.ts';

const DECLARED = { dataId: 220, group: 170, format: 200, lastModified: 120, diff: 100 }; // 810

test('容器够宽不收缩（保持声明宽）', () => {
  assert.equal(fitColumnWidths(DECLARED, 900, 96, {}), null);
  assert.equal(fitColumnWidths(DECLARED, 810, 96, {}), null, '正好等于总宽也不收缩');
});

test('容器不够宽按比例收缩（minWidth 允许时贴近容器）', () => {
  const fitted = fitColumnWidths(DECLARED, 627, 60, {});
  assert.ok(fitted);
  const total = Object.values(fitted!).reduce((a, b) => a + b, 0);
  assert.ok(total <= 627, `收缩后总宽 ${total} 应 ≤ 容器 627`);
  assert.ok(total > 560, `收缩后 ${total} 不应过度缩水（比例收缩）`);
});

test('minWidth 下限优先于容器预算（宁可略超也不压扁）', () => {
  const fitted = fitColumnWidths(DECLARED, 627, 96, {});
  assert.ok(fitted);
  const total = Object.values(fitted!).reduce((a, b) => a + b, 0);
  assert.ok(Object.values(fitted!).every((w) => w >= 96), '每列不低于 minWidth');
  assert.ok(total >= 627, 'minWidth 撑住时允许略超容器（其余列已压到下限）');
});

test('每列不低于 minWidth（极端窄容器）', () => {
  const fitted = fitColumnWidths(DECLARED, 300, 96, {});
  assert.ok(fitted);
  for (const [key, width] of Object.entries(fitted!)) {
    assert.ok(width >= 96, `${key}=${width} 低于 minWidth 96`);
  }
});

test('用户手动调过任一列 → 不收缩（偏好优先，允许横滚）', () => {
  assert.equal(fitColumnWidths(DECLARED, 627, 96, { format: 320 }), null);
});

test('空列集/零容器不收缩', () => {
  assert.equal(fitColumnWidths({}, 627, 96, {}), null);
  assert.equal(fitColumnWidths(DECLARED, 0, 96, {}), null);
});

test('按列下限：格式列给 192 时不被压到全局 minWidth（短枚举 PROPERTIES 不被裁）', () => {
  const fitted = fitColumnWidths(DECLARED, 627, 60, {}, { format: 192 });
  assert.ok(fitted);
  assert.ok(fitted!.format >= 192, `format=${fitted!.format} 应守住 192 下限`);
  // 其余列仍按比例 + 全局 minWidth 收缩，未受格式列下限影响（各自 ≥ 60）
  for (const key of ['dataId', 'group', 'lastModified', 'diff'] as const) {
    assert.ok(fitted![key] >= 60, `${key}=${fitted![key]} 低于全局 60`);
  }
});

test('按列下限：未给下限的列沿用全局 minWidth', () => {
  const fitted = fitColumnWidths(DECLARED, 300, 96, {}, { format: 120 });
  assert.ok(fitted);
  // format=120 > 全局 96，仍取二者较大值逻辑（120）；其余列守 96
  assert.ok(fitted!.format >= 120);
  assert.ok(fitted!.dataId >= 96);
});
