import { test } from 'node:test';
import assert from 'node:assert/strict';
import { normalizeCatalogStats, normalizeResourceOptions } from '../src/api/catalogStats.ts';

/* 2026-12-02 回归：资源中心整页崩溃（all-elements 长会话实测 rows=0、页面全空），
   根因是 catalog-stats 返回 `{}`/`null`/半截对象时页面 `typeCounts.map(...)` 抛
   TypeError。边界归一在这里锁住：任何缺省都必须是数组，消费方永远能 map。 */

test('normalizeCatalogStats：null / undefined / 空对象都不崩，必填数组兜成 []', () => {
  for (const raw of [null, undefined, {}, { logicalCount: 3 }]) {
    const stats = normalizeCatalogStats(raw as never);
    assert.ok(Array.isArray(stats.typeCounts));
    assert.ok(Array.isArray(stats.structureCounts));
    assert.ok(Array.isArray(stats.productTypeCounts));
    assert.equal(stats.typeCounts.length, 0);
    assert.equal(stats.logicalCount, raw && 'logicalCount' in raw ? 3 : 0);
    assert.equal(stats.physicalCount, 0);
  }
});

test('normalizeCatalogStats：数组原样保留，非数组字段降级为 []', () => {
  const typeCounts = [{ resourceType: 'DB', logicalCount: 2 }];
  const stats = normalizeCatalogStats({
    logicalCount: 9,
    physicalCount: 4,
    typeCounts,
    structureCounts: null as never,
    productTypeCounts: 'oops' as never,
  });
  assert.deepEqual(stats.typeCounts, typeCounts);
  assert.deepEqual(stats.structureCounts, []);
  assert.deepEqual(stats.productTypeCounts, []);
  assert.equal(stats.logicalCount, 9);
  assert.equal(stats.physicalCount, 4);
});

test('normalizeCatalogStats：可选维度原样透传（undefined 仍 undefined，null 仍 null）', () => {
  const stats = normalizeCatalogStats({ environmentCounts: null, sourceCounts: [] });
  assert.equal(stats.environmentCounts, null);
  assert.deepEqual(stats.sourceCounts, []);
  assert.equal(stats.memberHistogram, undefined);
});

/* 2026-12-02：同一个长会话里第二处同类崩溃——`valueOptions(options.environments)`
   （options 接口返回 `{}`/半截时 environments 为 undefined）。边界归一同样锁死。 */
test('normalizeResourceOptions：null / {} / 半截载荷的四个数组都兜成 []', () => {
  for (const raw of [null, undefined, {}, { environments: ['prd'], productTypes: null as never }]) {
    const options = normalizeResourceOptions(raw as never);
    for (const key of ['environments', 'productTypes', 'resourceTypes', 'refreshSources'] as const) {
      assert.ok(Array.isArray(options[key]), `${key} 必须是数组`);
    }
    assert.equal(typeof options.productionAvailable, 'boolean');
    assert.equal(options.catalogOrigin, 'REAL');
  }
});

test('normalizeResourceOptions：正常载荷原样保留', () => {
  const payload = {
    environments: ['prd', 'qa'],
    productTypes: [{ value: 'MYSQL', label: 'MySQL' }] as never,
    resourceTypes: ['DB'] as never,
    refreshSources: [],
    productionAvailable: true,
    catalogUpdatedAt: '2026-12-01T00:00:00Z',
    catalogOrigin: 'MOCK' as never,
  };
  assert.deepEqual(normalizeResourceOptions(payload), payload);
});
