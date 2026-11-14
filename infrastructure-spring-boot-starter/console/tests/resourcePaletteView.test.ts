import assert from 'node:assert/strict';
import test from 'node:test';
import {
  resourcePaletteGroups,
  resourceSuggestToFacets,
} from '../src/features/resource-locator/resourcePaletteView.ts';
import { SUGGEST_DIMENSION_TO_FIELD } from '../src/features/connections/filterChipsView.ts';

test('maps resource search records into one RESOURCE palette group', () => {
  const groups = resourcePaletteGroups([
    {
      resourceKey: 'MYSQL|qa|bond_info',
      resourceName: 'bond_info',
      logicalResourceName: 'bond_info',
      productType: 'MYSQL',
      resourceType: 'TABLE',
      environments: ['qa', 'prod'],
      instanceCount: 2,
      physicalResourceCount: 8,
      structureVariantCount: 1,
      structureStatus: 'CONSISTENT',
      shardPatterns: [],
      databaseCount: 2,
      parentPaths: ['qa_dwd'],
      catalogStatus: 'ACTIVE',
      lastSeenAt: null,
    },
  ] as never);
  assert.equal(groups.length, 1);
  assert.equal(groups[0].objectType, 'RESOURCE');
  assert.equal(groups[0].label, '资源');
  assert.equal(groups[0].items[0].objectKey, 'MYSQL|qa|bond_info');
  assert.equal(groups[0].items[0].title, 'bond_info');
  // 副标题给定位线索：环境 + 产品；分片数走千分位由调用方 label 函数处理
  assert.match(groups[0].items[0].subtitle || '', /qa/);
  assert.equal(groups[0].items[0].environment, 'qa');
  assert.equal(groups[0].items[0].productType, 'MYSQL');
});

test('副标题里的产品枚举走 label 函数，机器上下文字段保留原始枚举', () => {
  const groups = resourcePaletteGroups([
    {
      resourceKey: 'POLARDB_MYSQL|prod|t',
      resourceName: 't',
      productType: 'POLARDB_MYSQL',
      environments: ['prod'],
    },
  ] as never);
  assert.equal(groups[0].items[0].subtitle, 'prod · PolarDB MySQL');
  assert.equal(groups[0].items[0].productType, 'POLARDB_MYSQL', '导航上下文不许被中文化');
});

test('drops records without a resourceKey so the palette never emits a dead outlet', () => {
  const groups = resourcePaletteGroups([
    { resourceKey: '', resourceName: 'x', environments: [], productType: 'MYSQL' },
  ] as never);
  assert.equal(groups.length, 0);
});

test('returns no group for empty or nullish input', () => {
  assert.deepEqual(resourcePaletteGroups([]), []);
  assert.deepEqual(resourcePaletteGroups(null), []);
});

test('无环境无产品的记录仍可定位，副标题为 null 而非空串', () => {
  const groups = resourcePaletteGroups([
    { resourceKey: 'k', resourceName: 'n', environments: [] },
  ] as never);
  assert.equal(groups[0].items[0].subtitle, null);
  assert.equal(groups[0].items[0].environment, null);
  assert.equal(groups[0].items[0].productType, null);
});

test('converts resource suggestions into keyword facets only', () => {
  const facets = resourceSuggestToFacets([
    { resourceName: 'bond_info', resourceType: 'TABLE', memberCount: 8 },
  ]);
  assert.equal(facets.length, 1);
  assert.equal(facets[0].value, 'bond_info');
  assert.deepEqual(resourceSuggestToFacets(null), []);
});

test('facet 只回填关键词：不含任何可定位的对象键', () => {
  const [facet] = resourceSuggestToFacets([
    { resourceName: 'bond_info', resourceType: 'TABLE', memberCount: 8 },
  ]);
  assert.equal(facet.dimension, 'keyword');
  assert.equal(facet.dimensionLabel, '资源名');
  // 资源类型枚举不出裸码；成员数走 count 字段由渲染层呈现
  assert.equal(facet.label, 'bond_info（表）');
  assert.equal(facet.count, 8);
  assert.equal(facet.share, 0, 'suggest 不回占比，0 表示不可考');
  assert.ok(!Object.prototype.hasOwnProperty.call(facet, 'resourceKey'));
  assert.ok(!Object.prototype.hasOwnProperty.call(facet, 'objectKey'));
});

test('无名建议项丢弃：空关键词回填不出任何东西', () => {
  assert.deepEqual(
    resourceSuggestToFacets([{ resourceName: '', resourceType: 'TABLE', memberCount: 1 }]),
    [],
  );
});

test('keyword 维刻意不在 SUGGEST_DIMENSION_TO_FIELD 里：资源 facet 不许接 chip 链路', () => {
  const [facet] = resourceSuggestToFacets([
    { resourceName: 'bond_info', resourceType: 'TABLE', memberCount: 8 },
  ]);
  assert.ok(
    !Object.prototype.hasOwnProperty.call(SUGGEST_DIMENSION_TO_FIELD, facet.dimension),
    `资源建议的 ${facet.dimension} 维必须缺席这张映射表：ResourceSuggestItem 没有 resourceKey，`
      + '只能回填搜索框关键词。若为它补上映射把它变成 filter chip，'
      + '点击会落成一个没有定位字段的野筛选；若反向把资源 facet 喂给 filterChipsView 的 '
      + 'suggestMenuItems，查不到 field 会整批静默丢弃（200 响应、空菜单、无报错）。',
  );
});

test('名字空缺但键有效：标题回退 objectKey，不留可点的空白行', () => {
  const groups = resourcePaletteGroups([
    { resourceKey: 'MYSQL|qa|bond_info', resourceName: '', environments: ['qa'], productType: 'MYSQL' },
  ] as never);
  assert.equal(groups[0].items[0].title, 'MYSQL|qa|bond_info');
});
