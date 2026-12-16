import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { stripComments } from './helpers/sourceText.ts';
import test from 'node:test';
import { EMPTY_VALUE, displayValue } from '../src/utils/emptyValue.ts';

/**
 * 「无值」展示单一口径（2026-11-27 全站展示统一）。
 *
 * 修复前同一概念两种字形：资源/连接侧 ASCII `-`，抽屉全角 `—`；连接侧还用
 * `value || '-'`（数字 0 被画成占位符）。现统一 EMPTY_VALUE='—' 单一常量，
 * 两个 presentation 模块只做转出，不得各自实现。
 */
const readSrc = (file: string) => stripComments(
  readFileSync(new URL(`../src/${file}`, import.meta.url), 'utf8'),
).replace(/\r\n/g, '\n');

test('displayValue 单一实现：空值 → —，数字 0 保留', () => {
  assert.equal(EMPTY_VALUE, '—');
  assert.equal(displayValue(null), '—');
  assert.equal(displayValue(undefined), '—');
  assert.equal(displayValue(''), '—');
  assert.equal(displayValue(0), '0');
  assert.equal(displayValue('x'), 'x');
});

test('两个 presentation 模块只转出共享实现，不再各自造占位符', () => {
  const conn = readSrc('features/connections/connectionPagePresentation.ts');
  const res = readSrc('features/resource-locator/resourcePagePresentation.ts');
  assert.match(conn, /from '\.\.\/\.\.\/utils\/emptyValue(\.ts)?'/g, '连接侧应转出共享实现');
  assert.match(res, /from '\.\.\/\.\.\/utils\/emptyValue(\.ts)?'/g, '资源侧应转出共享实现');
  assert.doesNotMatch(conn, /value \|\| '-'/, '禁止回退到 value || 硬编码占位符（0 会被画成占位）');
  assert.doesNotMatch(conn, /'?'-'/, '禁止 ASCII 占位符');
});

test('表格/抽屉的无值占位统一走 EMPTY_VALUE', () => {
  const panels = readSrc('components/ResourceDetailPanels.tsx');
  assert.match(panels, /const COPYABLE_PLACEHOLDER = EMPTY_VALUE;/, '抽屉占位常量应指向共享口径');
  assert.doesNotMatch(panels, /row\[columnIndex\] \?\? '—'/, '禁止再写全角字面量');
  const columns = readSrc('features/resource-locator/resourceColumns.tsx');
  assert.match(columns, /name !== EMPTY_VALUE/, '可复制判断应使用共享常量');
  const drawer = readSrc('features/connections/DetailDrawer.tsx');
  assert.match(drawer, /relatedCounts\.resources == null \? \(connectionResourceCountLabel\(selected\?\.resourceCount\) \?\? EMPTY_VALUE\)/, '折叠头未加载占位应同口径');
});

test('行内动作高度统一 28px（资源表/名称格图标钮）', () => {
  const css = readFileSync(new URL('../src/styles/polish.css', import.meta.url), 'utf8').replace(/\r\n/g, '\n');
  assert.match(
    css,
    /\.infra-resource-row-action\.ant-btn, \.infra-resource-name-cell \.ant-btn \{ height: 28px; \}/,
    '资源表行内动作应统一 28px',
  );
  assert.match(css, /\.infra-resource-name-cell \.ant-btn \{ width: 28px; \}/, '名称格图标钮应为 28×28');
});
