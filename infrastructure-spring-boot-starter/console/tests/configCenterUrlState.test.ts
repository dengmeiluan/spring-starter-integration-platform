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
