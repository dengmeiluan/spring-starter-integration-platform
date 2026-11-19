import assert from 'node:assert/strict';
import test from 'node:test';
import {
  readConfigCenterUrlState,
  sameConfigCenterUrlState,
  writeConfigCenterUrlSearch,
} from '../src/features/config-center/configCenterUrlState.ts';

/** 配置中心 URL 深链规则（2026-11-19）。重点在"不污染、不写空值"。 */

test('读：只取 cc-* 且忽略空值', () => {
  const state = readConfigCenterUrlState('?cc-ns=qa&cc-group=onshore-x&cc-kw=a&cc-mode=xns');
  assert.deepEqual(state, { namespaceId: 'qa', group: 'onshore-x', keyword: 'a', mode: 'xns' });
});

test('读：空串 / 空白不产出一个"看起来有值"的字段', () => {
  assert.deepEqual(readConfigCenterUrlState('?cc-ns=&cc-group=%20%20&cc-kw='), {});
});

test('读：mode 只认 xns，其它值忽略（防止手改 URL 造出非法模式）', () => {
  assert.deepEqual(readConfigCenterUrlState('?cc-mode=whatever'), {});
});

test('写：保留其它页面的参数，只增删 cc-*', () => {
  const search = writeConfigCenterUrlSearch('?size=50&c-sort=name', {
    namespaceId: 'qa', group: 'onshore-x', keyword: '', mode: undefined,
  });
  const params = new URLSearchParams(search);
  assert.equal(params.get('size'), '50');
  assert.equal(params.get('c-sort'), 'name');
  assert.equal(params.get('cc-ns'), 'qa');
  assert.equal(params.get('cc-group'), 'onshore-x');
  assert.equal(params.has('cc-kw'), false, '空关键字不得写出 cc-kw');
  assert.equal(params.has('cc-mode'), false, '非 xns 模式不得写出 cc-mode');
});

test('写：空状态只留其它参数（不产出 ?&& 之类的脏串）', () => {
  assert.equal(writeConfigCenterUrlSearch('?size=50', {}), '?size=50');
  assert.equal(writeConfigCenterUrlSearch('', {}), '');
});

test('写：从有值变为空时删除该键（而不是写空串）', () => {
  const search = writeConfigCenterUrlSearch('?cc-ns=qa&cc-group=g', { namespaceId: 'qa' });
  const params = new URLSearchParams(search);
  assert.equal(params.get('cc-ns'), 'qa');
  assert.equal(params.has('cc-group'), false);
});

test('等价判断忽略 undefined 与空串的差别（避免无意义 replaceState）', () => {
  assert.ok(sameConfigCenterUrlState({ namespaceId: 'qa' }, { namespaceId: 'qa', group: '' }));
  assert.ok(!sameConfigCenterUrlState({ namespaceId: 'qa' }, { namespaceId: 'uat' }));
});

// ── 主列表排序深链（2026-11-19）：cc-sort + cc-order ──────────────────
// 与连接中心 c-sort/c-order 同构；重点钉「非法组合整个丢掉」与「回默认删键」。

test('排序深链：读写 round-trip', () => {
  const search = writeConfigCenterUrlSearch('', { sort: { field: 'dataId', order: 'desc' } });
  assert.equal(search, '?cc-sort=dataId&cc-order=desc');
  assert.deepEqual(readConfigCenterUrlState(search), { sort: { field: 'dataId', order: 'desc' } });
});

test('排序深链：非法字段/非法方向/半截组合一概不认（回落默认序）', () => {
  // 手改 URL 造出的假排序态宁可丢掉，也不要带出一个读不出方向的排序
  assert.deepEqual(readConfigCenterUrlState('?cc-sort=sizeBytes&cc-order=asc'), {}, '非法字段');
  assert.deepEqual(readConfigCenterUrlState('?cc-sort=dataId&cc-order=up'), {}, '非法方向');
  assert.deepEqual(readConfigCenterUrlState('?cc-sort=dataId'), {}, '只有字段没有方向');
});

test('排序深链：回默认序时两键一起删（不留半截 cc-order）', () => {
  const search = writeConfigCenterUrlSearch('?cc-ns=qa&cc-sort=group&cc-order=asc', {
    namespaceId: 'qa',
    sort: undefined,
  });
  const params = new URLSearchParams(search);
  assert.equal(params.get('cc-ns'), 'qa');
  assert.equal(params.has('cc-sort'), false);
  assert.equal(params.has('cc-order'), false, '排序清了但方向键残留');
});

test('排序深链：等价判断覆盖 sort 两项', () => {
  assert.ok(sameConfigCenterUrlState(
    { sort: { field: 'dataId', order: 'asc' } },
    { sort: { field: 'dataId', order: 'asc' } },
  ));
  assert.ok(!sameConfigCenterUrlState(
    { sort: { field: 'dataId', order: 'asc' } },
    { sort: { field: 'dataId', order: 'desc' } },
  ));
});
