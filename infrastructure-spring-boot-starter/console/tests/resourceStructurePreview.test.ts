import assert from 'node:assert/strict';
import test from 'node:test';
// @ts-expect-error Node's native TypeScript test runner requires the explicit extension.
import {
  normalizeStructureView,
  structurePreviewItems,
} from '../src/pages/resourceStructurePreview.ts';

/** Plan2-D2：结构预览——主键/索引角标由索引成员关系推导；类型带长度后缀。 */

test('结构预览：主键/普通索引角标、类型长度后缀、可空与备注透传', () => {
  const items = structurePreviewItems(
    [
      { name: 'id', type: 'bigint', nullable: false, comment: '主键' },
      { name: 'user_name', type: 'varchar', length: 64, nullable: true, comment: ' 用户名 ' },
      { name: 'remark', type: 'text', nullable: true, comment: '' },
    ],
    [
      { name: 'PRIMARY', primary: true, columns: ['id'] },
      { name: 'idx_user_name', unique: false, columns: ['user_name'] },
    ],
  );
  assert.equal(items.length, 3);
  assert.equal(items[0].primaryKey, true);
  assert.deepEqual(items[0].badges, ['主键']);
  assert.equal(items[1].typeText, 'varchar(64)');
  assert.equal(items[1].primaryKey, false);
  assert.deepEqual(items[1].badges, ['索引']);
  assert.equal(items[1].comment, '用户名');
  assert.equal(items[2].indexed, false);
  assert.deepEqual(items[2].badges, []);
  // 主键行不重复标「索引」（主键本身就是索引）
  assert.ok(!items[0].badges.includes('索引'));
});

test('视图切换取值收敛：preview 为默认，table 合法，其他值回落 preview', () => {
  assert.equal(normalizeStructureView(null), 'preview');
  assert.equal(normalizeStructureView('table'), 'table');
  assert.equal(normalizeStructureView('chart'), 'preview');
});
