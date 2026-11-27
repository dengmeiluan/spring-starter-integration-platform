import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

import { normalizeTableMatch, nextCursor, prevCursor, clampCursor, hitRowDataAttr } from '../src/hooks/useTableFind.ts';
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
const locatorSource = stripComments(readFileSync(
  new URL('../src/pages/ResourceLocatorPage.tsx', import.meta.url),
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
  // rowClassName 消费 findRowState → find-hit / find-hit-current。
  // W22（2026-11-20）：dataSource 改喂窗口切片后，antd 的 index 是切片内序，
  // +rowIndexBase 还原全量可见集序——与 useTableFind 的 rows（全量）同源。
  assert.match(tableSource, /findRowState\?\.\(rowIndexBase \+ index\)/);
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
  // Enter/Space 走受控排序单口；←/→ ±8(Shift ±24、Home 复位) 走共享 handleResizeKeydown；
  // Enter fit 钳 40..1200
  assert.match(pageSource, /event\.key === 'Enter' \|\| event\.key === ' '/);
  assert.match(pageSource, /event\.key === 'Home'/);
  assert.match(pageSource, /handleResizeKeydown\(event, \{/);
  assert.match(pageSource, /Math\.min\(1200, Math\.max\(40, max \+ 32\)\)/);
});

// ── R29（2026-11-19）：窗口化兜底下沉——命中行不在 DOM 时回调页面按行高滑窗 ────

test('R29 ①：opts 新增可选 onCursorOutOfView，命中行不在 DOM 时带 rows 序回调', () => {
  // 接口面：可选回调（不传合法），参数是 rows 0-based 序
  assert.match(hookSource, /onCursorOutOfView\?: \(rowIndex: number\) => void/);
  // 直滚前双路定位：antd data-row-key 优先，窗口化协议 data-find-row 次之
  assert.match(hookSource, /tr\[data-row-key="/);
  assert.match(hookSource, /tr\[data-find-row="\$\{hitRowIdx\}"\]/);
  // 行定位成功仍走旧路径（block:center），定位失败才进回调分支
  assert.match(hookSource, /rowEl\.scrollIntoView\(\{ block: 'center' \}\)/);
  assert.match(hookSource, /onCursorOutOfView\(hitRowIdx\)/);
});

test('R29 ②：检测逻辑——回调门槛是「页面挂过 data-find-row 协议」才上报游标出窗', () => {
  // 门槛：document 级查 [data-find-row] 在场——区分「窗口化窗外」与「行定位机制缺失」，
  // 没接协议的表（如未挂属性的怪表）不误报
  assert.match(hookSource, /document\.querySelector\('\[data-find-row\]'\)/);
  // 门槛与回调同条件短路：协议不在场时即使传了回调也不触发
  assert.match(hookSource, /if \(onCursorOutOfView && document\.querySelector/);
});

test('R29 ③：向后兼容——不传 onCursorOutOfView 行为与旧版一致（纯函数面）', () => {
  // hitRowDataAttr 只生成 data 属性、无副作用；旧导出面（游标三件套+归一匹配）不动
  assert.deepEqual(hitRowDataAttr(0), { 'data-find-row': '0' });
  assert.deepEqual(hitRowDataAttr(41), { 'data-find-row': '41' });
  assert.equal(typeof hitRowDataAttr(7)['data-find-row'], 'string');
});

test('R29 ④：资源中心接线——页面侧私有补偿 effect 删除，改接 onCursorOutOfView', () => {
  // Table onRow 挂协议属性（+renderWindow.start 还原 visibleSource 序）。
  // ⚠工蚁阵亡遗留双 onRow（data 属性版+事件版）已由 Lead 合并：data 属性以
  // spread 形式并入事件版开头——断言锁合并后的真实形态，事件处理器另由
  // resourceLocatorPageContract 的行处理器测试守护。
  assert.match(locatorSource, /onRow=\{\(record, index\) => \(\{[\s\S]{0,120}?\.\.\.hitRowDataAttr\(renderWindow\.start \+ \(index \?\? 0\)\)/);
  // useTableFind opts 传回调：按行高直推 scrollTop（滑窗由滚动监听完成）
  assert.match(locatorSource, /onCursorOutOfView: \(rowIndex\) =>/);
  assert.match(locatorSource, /measuredRowHeight \|\| 65/);
  assert.match(locatorSource, /scroller\.scrollTop = Math\.max\(0, rowH \* rowIndex - scroller\.clientHeight \/ 2\)/);
  // 旧私有补偿 effect 已删：其特征（rowState 扫描 hitRow + 按命中行直推）不再在场
  assert.doesNotMatch(locatorSource, /rowH \* hitRow/);
});
