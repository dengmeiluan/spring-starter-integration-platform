// 配置中心主列表排序（2026-11-19）：循环、比较、aria-sort 三件纯函数的单测。
// 抽纯函数的原因见 src/features/config-center/listSort.ts 头注——
// 排序最易错的是循环方向与稳定性，钉在这里比钉在页面里便宜。
import assert from 'node:assert/strict';
import test from 'node:test';
import {
  applyListSort,
  ariaSortOf,
  isConfigCenterSortField,
  nextListSort,
} from '../src/features/config-center/listSort.ts';

const rows = [
  { dataId: 'b.yaml', group: 'onshore', format: 'yaml' },
  { dataId: 'a.properties', group: 'kafka', format: 'properties' },
  { dataId: 'c.yaml', group: 'kafka', format: 'yaml' },
];

test('排序循环：默认→升→降→回默认，换列直接进升序', () => {
  // 再点回默认序（而不是停在降序）——默认序是服务端返回序，用户要有一步回去的路
  let cur = nextListSort(null, 'dataId');
  assert.deepEqual(cur, { field: 'dataId', order: 'asc' });
  cur = nextListSort(cur, 'dataId');
  assert.deepEqual(cur, { field: 'dataId', order: 'desc' });
  cur = nextListSort(cur, 'dataId');
  assert.equal(cur, null, '第三下必须回默认序');
  // 从 dataId 降序直接点 group 列：按新列升序起步，不带旧列方向
  assert.deepEqual(nextListSort({ field: 'dataId', order: 'desc' }, 'group'), { field: 'group', order: 'asc' });
});

test('applyListSort：升/降真的换序，同键回落 dataId 保稳定', () => {
  const asc = applyListSort(rows, { field: 'group', order: 'asc' });
  assert.deepEqual(asc.map((r) => r.group), ['kafka', 'kafka', 'onshore']);
  // kafka 两行同键：内部按 dataId 升序（a.properties 在 c.yaml 前）
  assert.deepEqual(asc.map((r) => r.dataId), ['a.properties', 'c.yaml', 'b.yaml']);
  const desc = applyListSort(rows, { field: 'group', order: 'desc' });
  assert.deepEqual(desc.map((r) => r.group), ['onshore', 'kafka', 'kafka']);
  // 降序时同键回落也反着来，整列方向一致
  assert.deepEqual(desc.map((r) => r.dataId), ['b.yaml', 'c.yaml', 'a.properties']);
});

test('applyListSort：无排序态原样返回（不重建引用），且绝不原地改入参', () => {
  const same = applyListSort(rows, null);
  assert.equal(same, rows, '默认序应零开销返回原数组');
  const sorted = applyListSort(rows, { field: 'dataId', order: 'asc' });
  assert.deepEqual(rows.map((r) => r.dataId), ['b.yaml', 'a.properties', 'c.yaml'], '入参被原地改了');
  assert.notEqual(sorted, rows);
});

test('ariaSortOf：方向只在当前排序列上报，其余列省略（WAI-ARIA；可排序性由按钮 label 表达）', () => {
  const sort = { field: 'format', order: 'desc' } as const;
  assert.equal(ariaSortOf(sort, 'format'), 'descending');
  assert.equal(ariaSortOf({ field: 'dataId', order: 'asc' }, 'dataId'), 'ascending');
  assert.equal(ariaSortOf(sort, 'dataId'), undefined);
  assert.equal(ariaSortOf(null, 'group'), undefined);
});

test('URL 排序字段白名单：非法字段不认（防手改 URL 造出假排序态）', () => {
  assert.ok(isConfigCenterSortField('dataId'));
  assert.ok(isConfigCenterSortField('group'));
  assert.ok(isConfigCenterSortField('format'));
  assert.ok(!isConfigCenterSortField('sizeBytes'));
  assert.ok(!isConfigCenterSortField(''));
});
