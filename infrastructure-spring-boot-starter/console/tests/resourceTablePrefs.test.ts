import assert from 'node:assert/strict';
import test from 'node:test';
// @ts-expect-error Node's native TypeScript test runner requires the explicit extension.
import {
  RESOURCE_DEFAULT_COLUMNS, RESOURCE_TABLE_PREFS_STORAGE_KEY, mergeResourceTablePrefs,
  widthOf,
} from '../src/features/resource-locator/resourceTablePrefs.ts';

test('资源中心列偏好：hidden 数组恢复显隐，非法载荷回退默认（记忆性 #6）', () => {
  const prefs = mergeResourceTablePrefs(
    JSON.stringify({ hidden: ['instanceCount', 'catalogStatus'], density: 'compact' }));
  assert.equal(prefs.columns.find((c) => c.key === 'instanceCount')?.visible, false);
  assert.equal(prefs.columns.find((c) => c.key === 'resourceName')?.visible, true);
  assert.equal(prefs.density, 'compact');
  const fallback = mergeResourceTablePrefs('{broken json');
  assert.equal(fallback.density, 'standard');
  assert.equal(fallback.columns.length, RESOURCE_DEFAULT_COLUMNS.length);
  // 资源名称列是 fixed 结构列，永远默认可见
  assert.equal(
    RESOURCE_DEFAULT_COLUMNS.find((c) => c.key === 'resourceName')?.fixed, 'left');
  assert.equal(RESOURCE_TABLE_PREFS_STORAGE_KEY, 'infra.locator.tablePrefs.v1');
});

test('第三十三轮：资源页列宽拖拽上量——widthOf 覆写与注册表隔离', () => {
  // 资源域默认列集的 widthOf：用户拖拽值优先、越界回默认（core 逻辑已在
  // connectionTablePrefs.test 锁矩阵，此处锁资源域接线不被拆走）
  const name = RESOURCE_DEFAULT_COLUMNS.find((c) => c.key === 'resourceName')!;
  assert.equal(widthOf(name, { resourceName: 320 }), 320);
  assert.equal(widthOf(name, { resourceName: 10 }), name.width);
  assert.equal(widthOf(name, undefined), name.width);
  // merge 载荷：widths 进出无损（资源域 storage key v1 沿用）
  const prefs = mergeResourceTablePrefs(JSON.stringify({
    hidden: [], density: 'compact', widths: { resourceType: 200 },
  }));
  assert.equal(prefs.widths?.resourceType, 200);
});
