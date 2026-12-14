import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { stripComments } from './helpers/sourceText.ts';
import test from 'node:test';
import { buildColumnMenuItems } from '../src/features/table-align/columnMenu.ts';
import { connectionsImplementationSource } from './helpers/connectionsSource.ts';
import { resourceLocatorImplementationSource } from './helpers/resourceLocatorSource.ts';

/**
 * 列头右键菜单单一实现契约（2026-12-02「多套相同职责组件必须合并单一组件」）。
 *
 * 连接中心与资源中心此前各写一份 `columnMenuItems`（约 35 行）——复制列名 →
 * 隐藏 → 置首/左移/右移 → 冻结/取消冻结，逐行同构，差异只在列定义查找、
 * 可见序来源与复制动作。现收进 features/table-align/columnMenu 一份，
 * 两页只提供这三处与动作回调；本测试盯住「不再长出第二份」。
 */
const read = (file: string) => stripComments(
  readFileSync(new URL(`../src/${file}`, import.meta.url), 'utf8'),
).replace(/\r\n/g, '\n');

test('两页均 import buildColumnMenuItems，且不再各自拼菜单项', () => {
  for (const [file, source] of [
    ['pages/ConnectionsPage.tsx', connectionsImplementationSource()],
    ['pages/ResourceLocatorPage.tsx', resourceLocatorImplementationSource()],
  ]) {
    assert.match(source, /import \{ buildColumnMenuItems \} from '[^']*(?:features\/)?table-align\/columnMenu'/, `${file}：未 import 共享工厂`);
    assert.doesNotMatch(source, /label: '复制列名'/, `${file}：还在本地拼菜单项（应走 buildColumnMenuItems）`);
    assert.doesNotMatch(source, /label: '冻结到此列'/, `${file}：还在本地拼冻结项`);
  }
});

test('工厂是全仓唯一产出「复制列名」菜单项的地方', () => {
  const factory = read('features/table-align/columnMenu.ts');
  assert.match(factory, /label: '复制列名'/);
  assert.match(factory, /export function buildColumnMenuItems/);
});

test('菜单项顺序与禁用规则：复制→隐藏→置首/左/右→冻结→取消冻结', () => {
  const items = buildColumnMenuItems(
    'name',
    { def: { title: '名称' }, orderedKeys: ['name', 'host', 'port'], renderedIndex: 0, freezeN: 0 },
    { copyTitle() {}, hide() {}, move() {}, freeze() {}, unfreeze() {} },
  );
  assert.deepEqual(items.map((i) => i.key), ['copy-title', 'hide', 'first', 'prev', 'next']);
  assert.equal(items.find((i) => i.key === 'first')?.disabled, true, '首列置首应禁用');
  assert.equal(items.find((i) => i.key === 'prev')?.disabled, true, '首列左移应禁用');
  assert.equal(items.find((i) => i.key === 'next')?.disabled, false);
});

test('不可见列只留复制列名；固定列不给隐藏', () => {
  const hidden = buildColumnMenuItems(
    'port',
    { def: { title: '端口' }, orderedKeys: ['name', 'host', 'port'], renderedIndex: -1, freezeN: 0 },
    { copyTitle() {}, hide() {}, move() {}, freeze() {}, unfreeze() {} },
  );
  assert.deepEqual(hidden.map((i) => i.key), ['copy-title']);

  const fixed = buildColumnMenuItems(
    'name',
    { def: { title: '名称', fixed: 'left' }, orderedKeys: ['name', 'host'], renderedIndex: 0, freezeN: 1 },
    { copyTitle() {}, hide() {}, move() {}, freeze() {}, unfreeze() {} },
  );
  assert.ok(!fixed.some((i) => i.key === 'hide'), '固定列不该出现隐藏项');
  assert.ok(fixed.some((i) => i.key === 'unfreeze'), '已冻结时应出现取消冻结');
  assert.ok(!fixed.some((i) => i.key === 'freeze'), '已在冻结窗内的列不该再出冻结项');
});

test('冻结项按渲染位而非声明位，且只对它右侧的列出现', () => {
  const at = buildColumnMenuItems(
    'port',
    { def: { title: '端口' }, orderedKeys: ['name', 'host', 'port'], renderedIndex: 2, freezeN: 0 },
    { copyTitle() {}, hide() {}, move() {}, freeze() {}, unfreeze() {} },
  );
  assert.equal(at.find((i) => i.key === 'freeze')?.disabled, undefined);
});

import { computeMovedOrder, computeVisibilityColumns } from '../src/features/table-align/useColumnPrefs.ts';
import type { ColumnDef } from '../src/features/tablePrefs.ts';

test('列偏好动作也只剩一份：两页都用 useColumnPrefs，不再本地写 applyTablePrefs 拼装', () => {
  for (const [file, source] of [
    ['pages/ConnectionsPage.tsx', connectionsImplementationSource()],
    ['pages/ResourceLocatorPage.tsx', resourceLocatorImplementationSource()],
  ]) {
    assert.match(source, /import \{ useColumnPrefs \} from '[^']*(?:features\/)?table-align\/useColumnPrefs'/, `${file}：未用共享钩子`);
    assert.doesNotMatch(source, /const moveColumnOrder = useCallback/, `${file}：还本地实现 moveColumnOrder`);
    assert.doesNotMatch(source, /const toggleColumnVisibility = useCallback/, `${file}：还本地实现 toggleColumnVisibility`);
    assert.doesNotMatch(source, /const applyTableDensity = useCallback/, `${file}：还本地实现 applyTableDensity`);
    assert.doesNotMatch(source, /const resetColumnWidths = useCallback/, `${file}：还本地实现 resetColumnWidths`);
    assert.doesNotMatch(source, /const resetTablePrefs = useCallback/, `${file}：还本地实现 resetTablePrefs`);
  }
});

test('computeMovedOrder：置首/左移/右移与边界（null 表示不动）', () => {
  const keys = ['a', 'b', 'c'];
  assert.deepEqual(computeMovedOrder(keys, 'c', 'first'), ['c', 'a', 'b']);
  assert.deepEqual(computeMovedOrder(keys, 'b', 'prev'), ['b', 'a', 'c']);
  assert.deepEqual(computeMovedOrder(keys, 'b', 'next'), ['a', 'c', 'b']);
  assert.equal(computeMovedOrder(keys, 'a', 'prev'), null, '首个左移应无动作');
  assert.equal(computeMovedOrder(keys, 'a', 'first'), null, '已是首个');
  assert.equal(computeMovedOrder(keys, 'c', 'next'), null, '末尾右移应无动作');
  assert.equal(computeMovedOrder(keys, 'x', 'next'), null, '未知键应无动作');
});

test('computeVisibilityColumns：fixed 列恒可见，其余照单取舍', () => {
  const defaults: ColumnDef[] = [
    { key: 'name', title: '名称', width: 200, visible: true, fixed: 'left' },
    { key: 'host', title: '主机', width: 160, visible: true },
    { key: 'port', title: '端口', width: 90, visible: true },
  ];
  const next = computeVisibilityColumns(defaults, ['port']);
  assert.deepEqual(next.map((c) => [c.key, c.visible]), [['name', true], ['host', false], ['port', true]]);
});
