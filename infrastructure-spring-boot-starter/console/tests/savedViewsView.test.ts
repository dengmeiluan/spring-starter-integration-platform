import assert from 'node:assert/strict';
import test from 'node:test';
// @ts-expect-error Node's native TypeScript test runner requires the explicit extension.
import {
  normalizeSavedViewName,
  queryFromSavedView,
  savedViewItems,
} from '../src/features/connections/savedViewsView.ts';

/**
 * Plan2-C4：常用视图的反解契约——urlFragment 是后端 codec 的自有格式
 * （复数字段名重复键 + keyword），与跨页跳转的 env/c-q 约定不同源。
 * 应用视图 = 反解回筛选 query，交 replaceQuery 落地。
 */

test('queryFromSavedView 反解 urlFragment：多值维度、健康维度、关键词', () => {
  const query = queryFromSavedView({
    urlFragment: '#/connections?environments=prd&environments=uat&healthStates=BLOCKED&keyword=orders',
  });
  assert.deepEqual(query, {
    environments: ['prd', 'uat'],
    healthStates: ['BLOCKED'],
    keyword: 'orders',
  });
});

test('urlFragment 缺失或无问号 → 空筛选；未知键与空值丢弃', () => {
  assert.deepEqual(queryFromSavedView({ urlFragment: '' }), {});
  assert.deepEqual(queryFromSavedView({ urlFragment: '#/connections' }), {});
  assert.deepEqual(queryFromSavedView({ urlFragment: '#/connections?unknownDim=x&environments=' }), {});
});

test('savedViewItems 剔除坏行；名称归一挡 400', () => {
  assert.deepEqual(savedViewItems([
    { id: 1, scope: 'connections', name: '生产只读', filterJson: '', urlFragment: '' },
    { id: 2, scope: 'connections', name: '', filterJson: '', urlFragment: '' },
    { id: 3, scope: 'connections', name: '  ', filterJson: '', urlFragment: '' },
  ]), [{ id: 1, name: '生产只读' }]);
  assert.equal(normalizeSavedViewName('  QA 视图 '), 'QA 视图');
  assert.equal(normalizeSavedViewName('   '), null);
  assert.equal(normalizeSavedViewName('x'.repeat(129)), null);
});
