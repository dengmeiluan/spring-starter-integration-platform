// connectionTablePrefsPreset：列布局命名 preset 内核的机器守卫（2026-11-19，CMP R6，
// 对标 ES 法则 7）。preset 是「调乱后的救急出口」——tablePrefs.v2 只有当前一份，
// 这里锁住快照往返/名册纪律/失效列过滤的内核语义。React 接线（工具栏 ⋯ 菜单）
// 由 Lead 后续裁决，本文件只测纯函数+存储，不引渲染器。
import assert from 'node:assert/strict';
import test, { beforeEach } from 'node:test';
import { useConsolePrefsStore } from '../src/store/consolePrefs.ts';
import {
  DEFAULT_COLUMNS,
  snapshotOf,
  savePreset,
  loadPresets,
  readPreset,
  applyPreset,
  deletePreset,
  type TablePrefs,
  type TablePrefsSnapshot,
} from '../src/features/connections/connectionTablePrefs.ts';

// node --test 无 localStorage 全局（Node 24）：内存桩补齐 getItem/setItem/removeItem，
// preset 内核经 globalThis.localStorage 读写，桩装上即可全链路跑真存储语义。
class MemoryStorage {
  private store = new Map<string, string>();
  getItem(key: string): string | null {
    return this.store.has(key) ? this.store.get(key)! : null;
  }
  setItem(key: string, value: string): void {
    this.store.set(key, String(value));
  }
  removeItem(key: string): void {
    this.store.delete(key);
  }
  clear(): void {
    this.store.clear();
  }
}
const storage = new MemoryStorage();
(globalThis as { localStorage?: unknown }).localStorage = storage;

beforeEach(() => {
  storage.clear();
  useConsolePrefsStore.persist.clearStorage();
  useConsolePrefsStore.setState({
    theme: 'light',
    chromeCollapsed: {},
    drawerWidths: {},
    panelSplitWidths: {},
    tablePrefs: {},
    expanded: {},
    values: {},
  });
});

/** 测试基准偏好：五件套全非默认（隐列/紧凑/列宽/列序/冻结各有真值），往返才有咬合力。 */
const basePrefs = (overrides: Partial<TablePrefs> = {}): TablePrefs => ({
  columns: DEFAULT_COLUMNS.map((c) => ({ ...c })),
  density: 'compact',
  widths: { name: 300, health: 220 },
  order: ['name', 'health', 'provider'],
  freezeN: 2,
  ...overrides,
});

test('快照往返：save → read → apply 深等于原偏好（全列有效时一字不差）', () => {
  const prefs = basePrefs();
  savePreset('工作版', prefs);
  const restored = readPreset('工作版');
  assert.ok(restored, '刚存的 preset 应读得回');
  assert.deepEqual(applyPreset(restored!, DEFAULT_COLUMNS), prefs);
});

test('快照八字段形状：五件套 + 可见列顺序 + v + savedAt', () => {
  const snap = snapshotOf(basePrefs());
  assert.deepEqual(Object.keys(snap), ['v', 'hidden', 'density', 'widths', 'order', 'freezeN', 'visibleOrder', 'savedAt']);
  assert.deepEqual(snap.hidden, ['architecture', 'namespace', 'dataId']);
  assert.deepEqual(
    snap.visibleOrder,
    ['name', 'health', 'provider', 'product', 'instance', 'credential', 'actions'],
    '可见列顺序 = applyColumnOrder×显隐 的渲染口径',
  );
  assert.match(snap.savedAt, /^\d{4}-\d{2}-\d{2}T/, '落档时间是 ISO 形态');
});

test('同名覆盖：条目内容换新、名册不增行', () => {
  savePreset('工作版', basePrefs({ density: 'compact' }));
  const first = readPreset('工作版')!;
  savePreset('工作版', basePrefs({ density: 'loose' }));
  assert.equal(loadPresets().length, 1, '同名覆盖不该长出第二行');
  assert.equal(readPreset('工作版')!.density, 'loose', '内容应是后存的那份');
  assert.ok(readPreset('工作版')!.savedAt >= first.savedAt, '落档时间随覆盖更新（ISO 字典序=时间序）');
});

test('名册顺序 = 首次登记顺序，覆盖保位不跳尾', () => {
  savePreset('A', basePrefs());
  savePreset('B', basePrefs());
  savePreset('C', basePrefs());
  assert.deepEqual(loadPresets().map((e) => e.name), ['A', 'B', 'C']);
  savePreset('B', basePrefs({ density: 'loose' }));
  assert.deepEqual(loadPresets().map((e) => e.name), ['A', 'B', 'C'], '覆盖保位（钉住语义，改需评审）');
  assert.equal(readPreset('B')!.density, 'loose', '保位但内容已更新');
});

test('失效列过滤：快照死列不进结果；键匹配大小写敏感', () => {
  const snap: TablePrefsSnapshot = {
    ...snapshotOf(basePrefs()),
    hidden: ['architecture', 'legacyCol', 'NAME'], // legacyCol 已下线；NAME 是拼错大小写
    widths: { name: 300, legacyCol: 400 },
    order: ['name', 'legacyCol', 'provider'],
  };
  const applied = applyPreset(snap, DEFAULT_COLUMNS);
  assert.equal(applied.columns.find((c) => c.key === 'name')!.visible, true, "'NAME' ≠ 'name'（大小写敏感），name 列保持可见");
  assert.equal(applied.columns.some((c) => c.key === 'legacyCol'), false, '快照列不凭空长进注册表');
  assert.ok(!('legacyCol' in (applied.widths ?? {})), '失效列的列宽被剔除');
  assert.deepEqual(applied.order, ['name', 'provider'], '失效列的列序被剔除');
  assert.equal(applied.columns.find((c) => c.key === 'architecture')!.visible, false, '真隐列照常生效');
});

test('全隐守卫：快照把当前列全标隐 → 回落注册表默认可见（救急出口不出空表）', () => {
  const snap = { ...snapshotOf(basePrefs()), hidden: DEFAULT_COLUMNS.map((c) => c.key) };
  const applied = applyPreset(snap, DEFAULT_COLUMNS);
  assert.deepEqual(
    applied.columns.map((c) => c.visible),
    DEFAULT_COLUMNS.map((c) => c.visible),
    '全部被隐/全失效时列选回落注册表默认',
  );
});

test('freezeN 归一：0 与 undefined 同义，apply 统一回 undefined（往返深相等的关键）', () => {
  const snap = snapshotOf(basePrefs({ freezeN: undefined }));
  assert.equal(snap.freezeN, 0, '快照端空值归 0（非可选形态）');
  assert.equal(applyPreset(snap, DEFAULT_COLUMNS).freezeN, undefined);
  assert.equal(applyPreset(snapshotOf(basePrefs()), DEFAULT_COLUMNS).freezeN, 2, '真值冻结原样保留');
});

test('空名册：无存储内容时 loadPresets 为 []、readPreset 为 null', () => {
  assert.deepEqual(loadPresets(), []);
  assert.equal(readPreset('不存在'), null);
});

test('坏 JSON 回落：条目坏 → null 且不进目录；名册坏 → 空名册；v≠1 拒收', () => {
  savePreset('好', basePrefs());
  storage.setItem('infra.conn.tablePreset.v1:坏', '{oops');
  storage.setItem('infra.conn.tablePreset.v1:未来版', JSON.stringify({ v: 2, hidden: [], density: 'compact', widths: {}, order: [], freezeN: 0, visibleOrder: [], savedAt: '2026-11-19T00:00:00.000Z' }));
  storage.setItem('infra.conn.tablePresetIndex.v1', JSON.stringify(['好', '坏', '未来版']));
  assert.equal(readPreset('坏'), null);
  assert.equal(readPreset('未来版'), null, 'v≠1 的未来载荷不硬吃');
  assert.deepEqual(loadPresets().map((e) => e.name), ['好'], '坏条目不进目录');
  storage.setItem('infra.conn.tablePresetIndex.v1', 'not-json');
  assert.deepEqual(loadPresets(), [], '坏名册回落空，不炸');
});

test('删除后名册同步：条目键清掉、名册移名、删不存在的名字无操作', () => {
  savePreset('A', basePrefs());
  savePreset('B', basePrefs());
  deletePreset('A');
  assert.deepEqual(loadPresets().map((e) => e.name), ['B']);
  assert.equal(readPreset('A'), null);
  assert.equal(storage.getItem('infra.conn.tablePreset.v1:A'), null, '条目键同步清除（不留孤儿）');
  deletePreset('不存在');
  assert.deepEqual(loadPresets().map((e) => e.name), ['B'], '删不存在的名字无副作用');
});

test('空白名拒收：savePreset("  ") 不写盘不登记', () => {
  savePreset('   ', basePrefs());
  assert.deepEqual(loadPresets(), []);
  assert.equal(storage.getItem('infra.conn.tablePreset.v1:'), null, '空名条目键不应存在');
});

test('apply 不可变：入参（快照/当前列集）深冻结后调用不抛、内容零变化，返回新对象', () => {
  const snap = snapshotOf(basePrefs());
  const snapBefore = JSON.parse(JSON.stringify(snap)) as TablePrefsSnapshot;
  const live = DEFAULT_COLUMNS.map((c) => ({ ...c }));
  const liveBefore = JSON.parse(JSON.stringify(live));
  Object.freeze(snap);
  Object.freeze(snap.hidden);
  Object.freeze(snap.widths);
  Object.freeze(snap.order);
  Object.freeze(snap.visibleOrder);
  Object.freeze(live);
  live.forEach((c) => Object.freeze(c));
  const applied = applyPreset(snap, live); // 冻结态下写属性会抛——跑通即未改入参
  assert.deepEqual(JSON.parse(JSON.stringify(snap)), snapBefore);
  assert.deepEqual(JSON.parse(JSON.stringify(live)), liveBefore);
  assert.notEqual(applied.columns, live, '返回的是新列数组，不是入参引用');
});
