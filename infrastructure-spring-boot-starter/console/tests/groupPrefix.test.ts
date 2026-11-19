import assert from 'node:assert/strict';
import test from 'node:test';
import { clusterByPrefix, groupPrefix, railGroupsFor } from '../src/features/config-center/groupPrefix.ts';

/** 前缀族切分的边界（2026-11-18）。 */

test('取第一个分隔符之前的片段并转小写', () => {
  assert.equal(groupPrefix('onshore-user-service'), 'onshore');
  assert.equal(groupPrefix('kafka_datapush_conn'), 'kafka');
  assert.equal(groupPrefix('dws.csi.market'), 'dws');
  assert.equal(groupPrefix('TA-hermes-data'), 'ta');
});

test('没有分隔符时整名即前缀', () => {
  assert.equal(groupPrefix('public'), 'public');
  assert.equal(groupPrefix('DEFAULT_GROUP'), 'default');
});

test('分隔符在首位或空串：不产出空前缀以外的怪值', () => {
  assert.equal(groupPrefix('-leading'), '-leading', '首字符就是分隔符时无法切出有意义的族，保留整名');
  assert.equal(groupPrefix('   '), '');
  assert.equal(groupPrefix(''), '');
});

test('聚簇：同族合并、按分组数降序、并列按前缀字典序', () => {
  const rows = [
    { group: 'onshore-a', configCount: 5 },
    { group: 'onshore-b', configCount: 3 },
    { group: 'kafka-x', configCount: 9 },
    { group: 'public', configCount: 150 },
  ];
  const clusters = clusterByPrefix(rows);
  assert.deepEqual(clusters.map((c) => c.prefix), ['onshore', 'kafka', 'public']);
  assert.equal(clusters[0].rows.length, 2);
  assert.equal(clusters[0].totalConfigs, 8);
  assert.equal(clusters[2].totalConfigs, 150);
});

test('簇内保持传入顺序（调用方已按配置数排好）', () => {
  const rows = [
    { group: 'onshore-big', configCount: 50 },
    { group: 'onshore-small', configCount: 1 },
  ];
  const clusters = clusterByPrefix(rows);
  assert.deepEqual(clusters[0].rows.map((r) => r.group), ['onshore-big', 'onshore-small']);
});

test('空输入返回空数组（不抛）', () => {
  assert.deepEqual(clusterByPrefix([]), []);
});

/** 左栏按前缀族过滤（2026-11-19）：这层原先只在页面里，靠 DOM 观测验证，现在有单测。 */
test('railGroupsFor：null 表示不过滤，原样返回', () => {
  const groups = [['onshore-a', 5], ['kafka-x', 3]] as const;
  assert.equal(railGroupsFor(groups, null), groups);
});

test('railGroupsFor：按前缀族过滤，保持原顺序', () => {
  const groups = [['onshore-b', 5], ['kafka-x', 3], ['onshore-a', 1]] as const;
  assert.deepEqual(railGroupsFor(groups, 'onshore'), [['onshore-b', 5], ['onshore-a', 1]]);
});

test('railGroupsFor：没有该族时返回空数组（页面据此显示"没有匹配的分组"）', () => {
  const groups = [['kafka-x', 3]] as const;
  assert.deepEqual(railGroupsFor(groups, 'onshore'), []);
});

test('railGroupsFor：空输入不抛', () => {
  assert.deepEqual(railGroupsFor([], 'onshore'), []);
});