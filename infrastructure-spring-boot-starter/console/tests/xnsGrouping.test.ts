import assert from 'node:assert/strict';
import test from 'node:test';
import { groupRowsByNamespace } from '../src/features/config-center/xnsGrouping.ts';

/**
 * 跨命名空间分组规则的边界（2026-11-18）。
 * 排序规则会影响"先看到哪一批"，因此顺序本身也是契约。
 */

const row = (namespaceId: string, group: string, configCount: number) => ({ namespaceId, group, configCount, staleAfterMillis: 0 });

test('按命名空间分桶，并给出每桶的配置总数', () => {
  const groups = groupRowsByNamespace([row('qa', 'g1', 3), row('uat', 'g2', 5), row('qa', 'g3', 7)]);
  const qa = groups.find((g) => g.namespaceId === 'qa');
  assert.ok(qa);
  assert.equal(qa.rows.length, 2);
  assert.equal(qa.totalConfigs, 10);
});

test('命名空间按分组数降序：贡献多的先看', () => {
  const groups = groupRowsByNamespace([
    row('uat', 'g1', 100),
    row('qa', 'g2', 1), row('qa', 'g3', 1), row('qa', 'g4', 1),
  ]);
  assert.deepEqual(groups.map((g) => g.namespaceId), ['qa', 'uat']);
});

test('桶内按配置数降序；并列时顺序保持稳定（不因刷新而跳动）', () => {
  const groups = groupRowsByNamespace([row('qa', 'small', 1), row('qa', 'big', 9), row('qa', 'mid', 5)]);
  assert.deepEqual(groups[0].rows.map((r) => r.group), ['big', 'mid', 'small']);

  // 分组数并列时，命名空间名字典序兜底
  const tie = groupRowsByNamespace([row('uat', 'g', 1), row('qa', 'g', 1)]);
  assert.deepEqual(tie.map((g) => g.namespaceId), ['qa', 'uat']);
});

test('空输入返回空数组（不抛）', () => {
  assert.deepEqual(groupRowsByNamespace([]), []);
});

test('不修改入参（纯函数）', () => {
  const input = [row('qa', 'a', 1), row('qa', 'b', 9)];
  const snapshot = input.map((r) => r.group);
  groupRowsByNamespace(input);
  assert.deepEqual(input.map((r) => r.group), snapshot);
});
