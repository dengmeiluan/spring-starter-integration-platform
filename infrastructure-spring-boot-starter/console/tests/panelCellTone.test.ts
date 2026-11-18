import assert from 'node:assert/strict';
import test from 'node:test';
import { panelCellStyle, panelCellTone } from '../src/features/resource-locator/panelCellTone.ts';

/**
 * 面板单元格语义色调的判据（2026-11-18）。
 *
 * 为什么不看 UI 也能验：判据是纯函数，输入（列名 + 值）→ 输出（色调）。
 * 结构表的列名会随 provider 漂移（关系型「字段/类型/可空/主键」vs ES「分片/主/副/状态」），
 * 所以这里把「值形态优先」写死成契约：占位符去噪、数字等宽、主键加强，其余保持原样。
 */

test('占位符一律去噪：空 / - / — / null / 无 都是 muted', () => {
  for (const value of ['', ' ', '-', '—', '--', 'null', '无', 'N/A']) {
    assert.equal(panelCellTone('任意列', value), 'muted', `「${value}」应判为 muted`);
  }
});

test('数字与带单位的量值判 numeric（等宽对齐，便于竖读）', () => {
  for (const value of ['0', '12', '1,234', '12.5', '30%', '1.2GB', '300ms', '5s', '-3']) {
    assert.equal(panelCellTone('文档数', value), 'numeric', `「${value}」应判为 numeric`);
  }
});

test('主键类列的值判 strong（身份信息要更醒目）', () => {
  assert.equal(panelCellTone('主键', 'id'), 'strong');
  assert.equal(panelCellTone('PK', 'user_id'), 'strong');
  // 但占位符仍然优先去噪——主键列为空时不加粗，避免"空的强调"
  assert.equal(panelCellTone('主键', '—'), 'muted');
});

test('普通文本保持 plain：不制造无意义的强调', () => {
  for (const value of ['索引', '关键字', 'pt-0', 'primary', 'shard-1']) {
    assert.equal(panelCellTone('类型', value), 'plain', `「${value}」应判为 plain`);
  }
});

test('数字判据不吞掉形似数字的标识（pt-0 / v1.0 之类应保持 plain）', () => {
  assert.equal(panelCellTone('分片', 'pt-0'), 'plain');
  assert.equal(panelCellTone('分片', 'v1.0'), 'plain');
});

test('色调映射到呈现属性：strong 加粗 / muted 次级 / numeric 等宽数字', () => {
  assert.deepEqual(panelCellStyle('strong'), { strong: true });
  assert.deepEqual(panelCellStyle('muted'), { secondary: true });
  assert.deepEqual(panelCellStyle('numeric'), { fontVariantNumeric: 'tabular-nums' });
  assert.deepEqual(panelCellStyle('plain'), {});
});

test('空列名不抛错（provider 没给列名时按值判据走）', () => {
  assert.equal(panelCellTone('', '1,234'), 'numeric');
  assert.equal(panelCellTone('', 'abc'), 'plain');
});
