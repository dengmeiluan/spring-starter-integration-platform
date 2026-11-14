import assert from 'node:assert/strict';
import test from 'node:test';
import { computeMatchedRows, firstHitCell, capMatched, isSearching } from '../src/features/table-align/searchCore.ts';
import { createAutoRefreshController } from '../src/features/table-align/autoRefreshCore.ts';
import { toCsv, toJson, toMarkdown } from '../src/features/table-align/tableExport.ts';
import { createSearchDebounceCore } from '../src/features/table-align/searchDebounce.ts';
import { aggCellText, rowCountText } from '../src/features/table-align/aggSummary.ts';
import { targetRowIndex } from '../src/features/table-align/rowNav.ts';

/* 二百三十八批 I2：table-align 纯核心（es useGridSearch/useAutoRefresh/导出族的对齐口径） */

const ROWS = [
  { id: 'a', name: 'banana', env: 'prd' },
  { id: 'b', name: 'apple', env: 'uat' },
  { id: 'c', name: 'pineapple', env: 'prd' },
];
const COLS = ['name', 'env'];
const getText = (row: typeof ROWS[number], col: string) => String((row as any)[col] ?? '');

test('computeMatchedRows：kw 空白返回原数组引用（不过滤）；命中保持原序', () => {
  const blank = computeMatchedRows(ROWS, COLS, getText, '   ');
  assert.equal(blank.length, 3);
  assert.deepEqual(blank, ROWS);
  const hit = computeMatchedRows(ROWS, COLS, getText, 'apple');
  assert.deepEqual(hit, [ROWS[1], ROWS[2]]); // apple + pineapple（子串命中）
});

test('多列任一命中即保留；大小写不敏感', () => {
  assert.deepEqual(computeMatchedRows(ROWS, COLS, getText, 'PRD').map(r => r.id), ['a', 'c']);
});

test('capMatched：超限截断+标记', () => {
  const many = Array.from({ length: 50 }, (_, i) => ({ id: String(i) }));
  const { rows, capped } = capMatched(many, 10);
  assert.equal(rows.length, 10);
  assert.equal(capped, true);
  assert.equal(capMatched(many.slice(0, 5), 10).capped, false);
});

test('firstHitCell：返回首个命中列；无命中 null；isSearching 口径', () => {
  assert.deepEqual(firstHitCell(ROWS[1], COLS, getText, 'apple'), { col: 'name', text: 'apple' });
  assert.equal(firstHitCell(ROWS[0], COLS, getText, 'zzz'), null);
  assert.equal(isSearching('  '), false);
  assert.equal(isSearching('an'), true);
});

test('autoRefreshController 生命周期（mock.timers）', async (t) => {
  t.mock.timers.enable({ apis: ['setInterval'] });
  let ticks = 0;
  let visible = true;
  let blocked = false;
  const ctrl = createAutoRefreshController(() => { ticks++; }, {
    ms: () => 100,
    guard: () => !blocked, // tick 再验语义：blocked=true 期间跳过本轮
    isVisible: () => visible,
  });
  ctrl.setOn(true);
  await t.mock.timers.tick(350);
  assert.equal(ticks, 3); // 100/200/300
  ctrl.setVisible(false);
  await t.mock.timers.tick(500);
  assert.equal(ticks, 3, '页面隐藏后不触发');
  ctrl.setVisible(true);
  blocked = true;
  await t.mock.timers.tick(300);
  assert.equal(ticks, 3, 'guard 拦截时不触发');
  blocked = false;
  await t.mock.timers.tick(300);
  assert.equal(ticks, 6, '解除拦截后恢复触发（400/500/600）');
  ctrl.setOn(false);
  await t.mock.timers.tick(500);
  assert.equal(ticks, 6, 'setOn(false) 后停');
});

test('autoRefreshController：ms=0 不启动；guard 全程 false 不触发（mock.timers）', (t) => {
  t.mock.timers.enable({ apis: ['setInterval'] });
  let ticks = 0;
  const c0 = createAutoRefreshController(() => { ticks++; }, { ms: () => 0 });
  c0.setOn(true);
  t.mock.timers.tick(1000);
  assert.equal(ticks, 0);
  const c1 = createAutoRefreshController(() => { ticks++; }, { ms: () => 50, guard: () => false });
  c1.setOn(true);
  t.mock.timers.tick(1000);
  assert.equal(ticks, 0, 'guard 全程拦截');
  c0.setOn(false); c1.setOn(false);
});

test('autoRefreshController：ms=0 时 setOn(true) 不启动；guard 全程 false 不触发', async () => {
  let ticks = 0;
  const c0 = createAutoRefreshController(() => { ticks++; }, { ms: () => 0 });
  c0.setOn(true);
  await new Promise(r => setTimeout(r, 200));
  assert.equal(ticks, 0);
  const c1 = createAutoRefreshController(() => { ticks++; }, { ms: () => 50, guard: () => false });
  c1.setOn(true);
  await new Promise(r => setTimeout(r, 200));
  assert.equal(ticks, 0);
  c1.setOn(false);
  c1.stop();
});

test('导出组装：CSV 转义/JSON 对象化/MD 表格', () => {
  const head = ['id', 'name'];
  assert.equal(toCsv(head, [['a', 'x"y']]), '"id","name"\n"a","x""y"');
  assert.deepEqual(JSON.parse(toJson(head, [['a', 'x"y']])), [{ id: 'a', name: 'x"y' }]);
  assert.ok(toMarkdown(head, [['a', 'b']]).includes('| a | b |'));
});

/* 二百四十四批·校准：搜索防抖核心（es useGridSearch debounceMs=150+关闭立即清） */
test('searchDebounceCore：input 延迟生效；连续键入重置计时', async (t) => {
  t.mock.timers.enable({ apis: ['setTimeout'] });
  const applied: string[] = [];
  const core = createSearchDebounceCore(150, (kw) => applied.push(kw));
  core.input('a');
  await t.mock.timers.tick(100);
  assert.equal(applied.length, 0, '未到 150ms 不生效');
  core.input('ap');
  await t.mock.timers.tick(100);
  assert.equal(applied.length, 0, '连续键入重置计时');
  await t.mock.timers.tick(50);
  assert.deepEqual(applied, ['ap'], '最后一次键入后 150ms 生效');
  core.dispose();
});

test('searchDebounceCore：reset 挂起作废+立即生效空词；dispose 不触发', async (t) => {
  t.mock.timers.enable({ apis: ['setTimeout'] });
  const applied: string[] = [];
  const core = createSearchDebounceCore(150, (kw) => applied.push(kw));
  core.input('abc');
  core.reset();
  assert.deepEqual(applied, [''], '关闭立即清，不等防抖');
  await t.mock.timers.tick(200);
  assert.equal(applied.length, 1, '挂起计时已作废');
  core.input('x');
  core.dispose();
  await t.mock.timers.tick(200);
  assert.equal(applied.length, 1, 'dispose 后挂起不触发');
});

/* 二百四十四批（I3 尾巴）：聚合条文本口径（summarize 消费方） */
test('aggCellText：数值列 Σ/均/极差；非数值列 null；distinct 单值不展示', () => {
  assert.equal(
    aggCellText('numeric', [1, 2, 3, 100]),
    `Σ ${100 + 6} · 均 26.5 · 1~100`,
  );
  assert.equal(aggCellText('numeric', ['a', null, undefined]), null, '无数值格不给聚合（isFinite 铁律）');
  assert.equal(aggCellText('numeric', [5]), 'Σ 5 · 均 5 · 5~5');
  assert.equal(aggCellText('distinct', ['MYSQL', 'MYSQL', 'ES']), '2 种');
  assert.equal(aggCellText('distinct', ['MYSQL', 'MYSQL']), null, '单一取值零噪音');
  assert.match(rowCountText(12345), /12,345 行/);
});

/* 二百四十四批（键盘语义对位）：行导航目标行号——钳位即停不回绕（es 同口径） */
test('targetRowIndex：↑↓ 邻移、Home/End 端点、边界 null、空表/非法 current null', () => {
  const total = 5;
  assert.equal(targetRowIndex(2, total, 'ArrowDown'), 3);
  assert.equal(targetRowIndex(2, total, 'ArrowUp'), 1);
  assert.equal(targetRowIndex(4, total, 'ArrowDown'), null, '到尾即停');
  assert.equal(targetRowIndex(0, total, 'ArrowUp'), null, '到头即停');
  assert.equal(targetRowIndex(2, total, 'Home'), 0);
  assert.equal(targetRowIndex(0, total, 'Home'), null, '已在首行不重复定位');
  assert.equal(targetRowIndex(2, total, 'End'), 4);
  assert.equal(targetRowIndex(4, total, 'End'), null);
  assert.equal(targetRowIndex(0, 0, 'ArrowDown'), null, '空表');
  assert.equal(targetRowIndex(-1, total, 'ArrowDown'), null, '非法 current');
});
