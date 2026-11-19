import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

import { normalizeTableMatch, nextCursor, prevCursor, clampCursor } from '../src/hooks/useTableFind.ts';
import { stripComments } from './helpers/sourceText.ts';

/* R5 表内查找（useTableFind）契约：三遍归一匹配 + 游标回绕/钳位 + 三方接线。 */

// ── 三遍归一匹配（normalizeTableMatch）───────────────────────────────────

test('归一①原样 includes：子串与大小写不敏感命中', () => {
  assert.equal(normalizeTableMatch('订单库 db.example.test:3306', 'example'), true);
  assert.equal(normalizeTableMatch('MYSQL 集群', 'mysql'), true);
  assert.equal(normalizeTableMatch('abc', 'zzz'), false);
});

test('归一②数值：千分位逗号两侧互搜（1,234 ≡ 1234）', () => {
  assert.equal(normalizeTableMatch('延迟 1,234ms', '1234'), true);
  assert.equal(normalizeTableMatch('延迟 1234ms', '1,234'), true);
  // 多段千分位（1,234,567）也归一
  assert.equal(normalizeTableMatch('总量 1,234,567 行', '1234567'), true);
});

test('归一②防御：逗号后不足三位不是千分位（1,23 ≢ 123）', () => {
  assert.equal(normalizeTableMatch('1,23', '123'), false);
});

test('归一③日期分隔符：2024/01/15 ≡ 2024-01-15 ≡ 2024.01.15', () => {
  assert.equal(normalizeTableMatch('2024/01/15 验证', '2024-01-15'), true);
  assert.equal(normalizeTableMatch('2024.01.15 验证', '2024-01-15'), true);
  assert.equal(normalizeTableMatch('2024-01-15 验证', '2024/01/15'), true);
});

test('空查询不命中（空查询清命中不开搜的纯函数面）', () => {
  assert.equal(normalizeTableMatch('anything', ''), false);
  assert.equal(normalizeTableMatch('anything', '   '), false);
});

test('三遍可叠加：大小写不敏感底座与数值/日期归一在同一次匹配中共存', () => {
  // 文本「Latency 2,048 MS at 2024/01/15」用小写、无逗号、横线日期的查询也能落
  assert.equal(normalizeTableMatch('Latency 2,048 MS at 2024/01/15', 'latency 2048 ms'), true);
  assert.equal(normalizeTableMatch('Latency 2,048 MS at 2024/01/15', 'AT 2024-01-15'), true);
});

// ── 游标回绕/钳位（re-export 自 table-core/hitCursor，锁 API 面）──────────

test('next 到尾回绕到 1；未导航(0)起步落 1', () => {
  assert.equal(nextCursor(1, 3), 2);
  assert.equal(nextCursor(3, 3), 1);
  assert.equal(nextCursor(0, 3), 1);
  assert.equal(nextCursor(0, 0), 0);
});

test('prev 到头回绕到 count；未导航(0)起步按 1 起算回 count', () => {
  assert.equal(prevCursor(1, 3), 3);
  assert.equal(prevCursor(2, 3), 1);
});

test('hitCount 收缩钳位：超界钳到新 count 保住「还在看的那条」', () => {
  assert.equal(clampCursor(5, 3), 3);
  assert.equal(clampCursor(2, 3), 2);
});

test('hitCount 归零游标清零；从 0 恢复到正 count 落 1', () => {
  assert.equal(clampCursor(2, 0), 0);
  assert.equal(clampCursor(0, 3), 1);
});

// ── 接线契约（读源码断言，一律 stripComments）────────────────────────────

const hookSource = stripComments(readFileSync(
  new URL('../src/hooks/useTableFind.ts', import.meta.url),
  'utf8',
));
const tableSource = stripComments(readFileSync(
  new URL('../src/features/connections/ConnectionsTable.tsx', import.meta.url),
  'utf8',
));
const regionSource = stripComments(readFileSync(
  new URL('../src/features/connections/ConnectionTableRegion.tsx', import.meta.url),
  'utf8',
));
const pageSource = stripComments(readFileSync(
  new URL('../src/pages/ConnectionsPage.tsx', import.meta.url),
  'utf8',
));

test('接线①：Ctrl+F 捕获级接管——capture:true + preventDefault + stopPropagation + 输入态让出', () => {
  assert.match(hookSource, /addEventListener\('keydown', onKeyDown, true\)/);
  assert.match(hookSource, /removeEventListener\('keydown', onKeyDown, true\)/);
  assert.match(hookSource, /isTypingTarget\(event\.target\)/);
  assert.match(hookSource, /event\.defaultPrevented/);
  assert.match(hookSource, /event\.preventDefault\(\);/);
  // stopPropagation 是接管语义：阻断页面 window 级旧 Ctrl+F 监听，防双条同开
  assert.match(hookSource, /event\.stopPropagation\(\);/);
  // Esc 关条与 150ms 防抖
  assert.match(hookSource, /event\.key === 'Escape'/);
  assert.match(hookSource, /setTimeout\(\(\) => setAppliedQuery\(findQuery\), 150\)/);
});

test('接线②：ConnectionsTable 吃 findRowState 映射行高亮类，查找条挂表头行右端', () => {
  // rowClassName 消费 findRowState → find-hit / find-hit-current
  assert.match(tableSource, /findRowState\?\.\(index\)/);
  assert.match(tableSource, /findState === 'hit-current' \? 'find-hit-current' : 'find-hit'/);
  // 查找条经 headerExtra 落在 title 行（表头行）右端（marginLeft:auto 右靠）
  assert.match(tableSource, /headerExtra/);
  assert.match(tableSource, /marginLeft: 'auto'/);
});

test('接线③：ConnectionTableRegion 调 useTableFind 并渲染查找条（input+N/M 计数+↑↓+✕）', () => {
  assert.match(regionSource, /useTableFind<InfrastructureConnectionVO>\(\{/);
  assert.match(regionSource, /rows: table\.dataSource/);
  assert.match(regionSource, /containerRef: findContainerRef/);
  // 查找条四件套在场（按钮组以字面量数组驱动，aria-label={label}）
  assert.match(regionSource, /ref=\{tableFind\.findInputRef\}/);
  assert.match(regionSource, /aria-label="表内查找"/);
  assert.match(regionSource, /\['上一个命中', '↑', tableFind\.prev\]/);
  assert.match(regionSource, /\['下一个命中', '↓', tableFind\.next\]/);
  assert.match(regionSource, /\['关闭查找', '✕', tableFind\.close\]/);
  // N/M 计数 + 行高亮接线
  assert.match(regionSource, /\{tableFind\.hitIndex\}\/\{tableFind\.hitCount\}/);
  assert.match(regionSource, /findRowState=\{tableFind\.rowState\}/);
});

test('接线④（R7/R9）：排序列 th 键盘可达 + 列宽柄键盘挂在页面 columns 后处理', () => {
  assert.match(pageSource, /tabIndex: 0/);
  assert.match(pageSource, /role: 'button'/);
  assert.match(pageSource, /columnsKeyboard/);
  assert.match(pageSource, /columns=\{columnsKeyboard\}/);
  // Enter/Space 走受控排序单口；←/→ ±32(Shift ±96)；Enter fit 钳 40..1200
  assert.match(pageSource, /event\.key === 'Enter' \|\| event\.key === ' '/);
  assert.match(pageSource, /event\.shiftKey \? 96 : 32/);
  assert.match(pageSource, /Math\.min\(1200, Math\.max\(40, max \+ 32\)\)/);
});
