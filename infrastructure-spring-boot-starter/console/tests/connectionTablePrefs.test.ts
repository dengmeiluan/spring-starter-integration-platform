import assert from 'node:assert/strict';
import test from 'node:test';
import {
  DEFAULT_COLUMNS, mergeColumnPrefs, DENSITIES, visibleColumns, scrollXOf, widthOf, compactColumns,
} from '../src/features/connections/connectionTablePrefs.ts';
import { applyColumnOrder } from '../src/features/tablePrefs.ts';

test('Plan2-B3 主行四槽位：默认列集取消验证/解析/环境列，实例坐标与健康常驻', () => {
  // 2.0.53：architecture 转默认隐藏（与架构分段器同维重复，列设置可开）→ 可见 7 列
  assert.equal(DEFAULT_COLUMNS.filter((c) => c.visible).length, 7);
  assert.equal(DEFAULT_COLUMNS.length, 10);
  assert.equal(DEFAULT_COLUMNS.find((c) => c.key === 'architecture')?.visible, false);
  // 退役列不得复活：环境并入连接名槽，验证/解析被健康槽取代
  const keys = DEFAULT_COLUMNS.map((c) => c.key);
  for (const retired of ['environment', 'verified', 'parse']) {
    assert.equal(keys.includes(retired), false, `${retired} 列应保持退役`);
  }
  // 槽序（坐标台 2026-11-13）：身份先行——连接名首列（同时也是冻结列），
  // Provider/产品退到身份之后；实例坐标、健康、凭据、操作依次收尾。
  assert.deepEqual(keys.slice(0, 5), ['name', 'provider', 'product', 'instance', 'health']);
  // 冻结列：连接名
  assert.deepEqual(
    DEFAULT_COLUMNS.filter((c) => c.fixed === 'left').map((c) => c.key), ['name']);
});

test('compactColumns：窄档隐藏 Provider/产品/操作，身份列回到首列且不与右冻结列重叠', () => {
  const compact = compactColumns(DEFAULT_COLUMNS, true);
  assert.deepEqual(compact.slice(0, 3).map((c) => c.key), ['name', 'instance', 'health']);
  for (const hidden of ['provider', 'product', 'actions']) {
    assert.equal(compact.some((c) => c.key === hidden), false, `${hidden} 应在窄档隐藏`);
  }
  assert.equal(compactColumns(DEFAULT_COLUMNS, false).length, DEFAULT_COLUMNS.length);
});

test('merge restores persisted overrides and resets cleanly', () => {
  const prefs = mergeColumnPrefs(JSON.stringify({ hidden: ['provider', 'architecture'], density: 'compact' }));
  assert.equal(prefs.columns.find((c) => c.key === 'provider')?.visible, false);
  assert.equal(prefs.density, 'compact');
  // 非法持久化载荷回退默认
  const fallback = mergeColumnPrefs('{broken json');
  assert.equal(fallback.density, 'standard');
  assert.deepEqual(fallback.columns, DEFAULT_COLUMNS);
});

test('densities expose compact and standard with row heights', () => {
  // 二百四十四批（H 批）：行高三档对位 es 239 批——宽松 56px 深呼吸档
  assert.deepEqual(DENSITIES.map((d) => d.rowHeight), [36, 48, 56]);
  assert.deepEqual(DENSITIES.map((d) => d.key), ['compact', 'standard', 'loose']);
});

test('visibleColumns filters and scrollX sums widths', () => {
  const cols = visibleColumns(mergeColumnPrefs(JSON.stringify({ hidden: ['provider'], density: 'compact' })));
  assert.ok(!cols.some((c) => c.key === 'provider'));
  const total = scrollXOf(cols);
  assert.ok(total > 0 && Number.isInteger(total));
});

test('第三十二轮：列宽拖拽记忆——widths 载荷解析/校验与 widthOf 覆写', () => {
  // widths 解析：合法值收、脏 key/脏值/越界值静默丢
  const prefs = mergeColumnPrefs(JSON.stringify({
    hidden: [], density: 'standard',
    widths: { provider: 180, bogus: 99, name: 20, instance: 9999, health: 'x' },
  }));
  assert.equal(prefs.widths?.provider, 180);
  assert.equal(prefs.widths?.bogus, undefined, '注册表没有的 key 丢弃');
  assert.equal(prefs.widths?.name, undefined, '<40 越界丢弃');
  assert.equal(prefs.widths?.instance, undefined, '>1200 越界丢弃');
  assert.equal(prefs.widths?.health, undefined, '非数字丢弃');
  // 全空 widths 收敛为 undefined（载荷不膨胀）
  const clean = mergeColumnPrefs(JSON.stringify({ hidden: [], density: 'standard', widths: { bogus: 99 } }));
  assert.equal(clean.widths, undefined);
  // 破 JSON 不炸
  assert.equal(mergeColumnPrefs('{broken').widths, undefined);
  // widthOf：用户值优先、越界回默认
  const provider = DEFAULT_COLUMNS.find((c) => c.key === 'provider')!;
  assert.equal(widthOf(provider, { provider: 180 }), 180);
  assert.equal(widthOf(provider, { provider: 10 }), provider.width);
  assert.equal(widthOf(provider, undefined), provider.width);
  // scrollXOf 尊重拖拽记忆
  const cols = visibleColumns(mergeColumnPrefs(JSON.stringify({
    hidden: [], density: 'standard', widths: { provider: 180 },
  })));
  assert.equal(scrollXOf(cols, { provider: 180 }), scrollXOf(cols) - provider.width + 180);
});


/* 二百四十四批（E 批）：列序/冻结偏好——merge 校验与稳定重排 */
test('mergeColumnPrefs：order 剔脏 key、freezeN 钳位、round-trip', () => {
  const merged = mergeColumnPrefs(JSON.stringify({
    hidden: [], density: 'standard',
    order: ['health', 'name', 'bogus-key'],
    freezeN: 2,
  }));
  assert.deepEqual(merged.order, ['health', 'name'], '未知列键静默丢弃');
  assert.equal(merged.freezeN, 2);
  const raw = mergeColumnPrefs(JSON.stringify({ hidden: [], density: 'standard', order: 'x', freezeN: 99 }));
  assert.equal(raw.order, undefined);
  assert.equal(raw.freezeN, undefined, '越界 freezeN 丢弃');
  // 写入→读回 round-trip（写侧载荷由页面层组装，这里锁 merge 容忍度）
  assert.equal(mergeColumnPrefs(null).order, undefined);
});

test('applyColumnOrder：部分序稳定缀后；order 未覆盖返回原引用语义', () => {
  const cols = [{ key: 'a' }, { key: 'b' }, { key: 'c' }, { key: 'd' }];
  assert.deepEqual(applyColumnOrder(cols, ['c', 'a']).map((c) => c.key), ['c', 'a', 'b', 'd'],
    'order 外键保持默认相对序缀后');
  assert.equal(applyColumnOrder(cols, undefined), cols, '无 order 原样返回');
  assert.equal(applyColumnOrder(cols, []).length, 4);
});
