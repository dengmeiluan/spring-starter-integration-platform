// 变体间结构 diff（2026-11-21 波8 B3 任务7）：structureDiff 纯函数全形态 spec。
//
// 覆盖：
// ① 对齐与分类：同名同属性=same / B 侧新增=added / A 侧独有=removed /
//    类型或可空或备注变更=changed；
// ② 类型判等口径：大小写不敏感（VARCHAR/varchar 同义）、精度括号敏感
//    （varchar(64)≠varchar(128)——长度变更也是结构漂移）；
// ③ 可空/备注变更语义：null 不比（未知不构成本地差异）；备注 null 与空串同值；
// ④ 行序稳定：A 侧原序在前，B 侧独有字段按 B 侧原序缀尾；
// ⑤ 摘要：零差异给「两变体结构一致」结论，否则「N 处差异：x 新增 / y 删除 / z 变更」；
// ⑥ 防御：null/空入参、无名行剔除。
import assert from 'node:assert/strict';
import test from 'node:test';
import { register } from 'node:module';
import {
  diffStructureColumns,
  diffStructureIndexes,
  structureDiffSummary,
  structureIndexDiffSummary,
  type StructureColumnLike,
  type StructureIndexLike,
} from '../src/features/resource-locator/structureDiff.ts';

register('./helpers/ts-extension-resolver.mjs', import.meta.url);

const col = (
  name: string,
  type?: string | null,
  nullable?: boolean | null,
  comment?: string | null,
): StructureColumnLike => ({ name, type, nullable, comment });

test('同名同属性判一致（same），类型/可空/备注各自变更判 changed', () => {
  const rows = diffStructureColumns(
    [
      col('id', 'bigint', false, '主键'),
      col('name', 'varchar(64)', true, '名称'),
      col('status', 'varchar(32)', true, '旧备注'),
    ],
    [
      col('id', 'bigint', false, '主键'),
      col('name', 'varchar(64)', true, '名称'),
      col('status', 'varchar(32)', true, '新备注'),
    ],
  );
  assert.equal(rows.length, 3);
  assert.equal(rows[0].kind, 'same');
  assert.equal(rows[1].kind, 'same');
  assert.equal(rows[2].kind, 'changed');
  assert.equal(rows[2].typeChanged, false, '类型未变，仅备注变');
  assert.equal(rows[2].commentChanged, true);
  assert.equal(rows[2].commentA, '旧备注');
  assert.equal(rows[2].commentB, '新备注');
});

test('类型判等：大小写不敏感，精度括号敏感（长度变更也是漂移）', () => {
  const rows = diffStructureColumns(
    [col('a', 'VARCHAR(64)'), col('b', 'int')],
    [col('a', 'varchar(128)'), col('b', 'INT')],
  );
  assert.equal(rows[0].kind, 'changed');
  assert.equal(rows[0].typeChanged, true);
  assert.equal(rows[0].typeA, 'VARCHAR(64)');
  assert.equal(rows[0].typeB, 'varchar(128)');
  assert.equal(rows[1].kind, 'same', '大小写不同不算变更');
});

test('字段增删：B 侧新增=added（typeA null），A 侧独有=removed（typeB null）', () => {
  const rows = diffStructureColumns(
    [col('kept', 'int'), col('dropped', 'text')],
    [col('kept', 'int'), col('extra', 'jsonb', true, '新字段')],
  );
  assert.equal(rows.length, 3);
  assert.equal(rows[0].kind, 'same');
  const dropped = rows.find((row) => row.name === 'dropped');
  assert.ok(dropped);
  assert.equal(dropped.kind, 'removed');
  assert.equal(dropped.typeA, 'text');
  assert.equal(dropped.typeB, null);
  const extra = rows.find((row) => row.name === 'extra');
  assert.ok(extra);
  assert.equal(extra.kind, 'added');
  assert.equal(extra.typeA, null);
  assert.equal(extra.typeB, 'jsonb');
});

test('可空变更独立标注（nullable null=未知不比）', () => {
  const rows = diffStructureColumns(
    [col('x', 'int', false), col('y', 'int', null)],
    [col('x', 'int', true), col('y', 'int', true)],
  );
  assert.equal(rows[0].kind, 'changed');
  assert.equal(rows[0].nullableChanged, true);
  assert.equal(rows[0].typeChanged, false);
  assert.equal(rows[1].kind, 'same', '可空性未知的行不因 null 比对判变更');
  assert.equal(rows[1].nullableChanged, false);
});

test('备注 null 与空串同值（备注缺席不是漂移）', () => {
  const rows = diffStructureColumns(
    [col('c', 'int', true, null)],
    [col('c', 'int', true, '')],
  );
  assert.equal(rows[0].kind, 'same');
  assert.equal(rows[0].commentChanged, false);
  assert.equal(rows[0].commentA, null);
  assert.equal(rows[0].commentB, null);
});

test('行序稳定：A 侧原序在前，B 侧独有按 B 侧原序缀尾；无名行剔除', () => {
  const rows = diffStructureColumns(
    [col('z', 'int'), { name: '', type: 'int' } as StructureColumnLike, col('a', 'int')],
    [col('b2', 'int'), col('b1', 'int'), col('z', 'int'), col('a', 'int')],
  );
  assert.deepEqual(
    rows.map((row) => `${row.name}:${row.kind}`),
    ['z:same', 'a:same', 'b2:added', 'b1:added'],
    'A 侧序（z,a）在前，B 独有（b2,b1）按 B 侧原序缀尾，无名行剔除',
  );
});

test('索引差异：识别新增/删除/唯一性与列序变更', () => {
  const idxA: StructureIndexLike[] = [
    { name: 'PRIMARY', primary: true, unique: true, columns: ['id'] },
    { name: 'idx_symbol_time', primary: false, unique: false, columns: ['symbol', 'trade_time'] },
    { name: 'idx_legacy', primary: false, unique: false, columns: ['side'] },
  ];
  const idxB: StructureIndexLike[] = [
    { name: 'PRIMARY', primary: true, unique: true, columns: ['id'] },
    { name: 'idx_symbol_time', primary: false, unique: true, columns: ['symbol', 'trade_time', 'venue_code'] },
    { name: 'idx_account_created', primary: false, unique: false, columns: ['account_id', 'created_at'] },
  ];
  const rows = diffStructureIndexes(idxA, idxB);
  assert.deepEqual(rows.map((r) => `${r.name}:${r.kind}`), [
    'PRIMARY:same',
    'idx_symbol_time:changed',
    'idx_legacy:removed',
    'idx_account_created:added',
  ]);
  assert.equal(rows[1].uniqueChanged, true);
  assert.equal(rows[1].columnsChanged, true);
  assert.equal(structureIndexDiffSummary(rows), '3 处索引差异：1 新增 / 1 删除 / 1 变更');
  assert.equal(structureIndexDiffSummary([rows[0]]), '索引一致');
});

test('防御：null/空入参按空清单处理（全对侧为 added/removed）', () => {
  assert.deepEqual(
    diffStructureColumns(null, [col('only', 'int')]).map((row) => row.kind),
    ['added']);
  assert.deepEqual(
    diffStructureColumns([col('only', 'int')], undefined).map((row) => row.kind),
    ['removed']);
  assert.deepEqual(diffStructureColumns(null, null), []);
});

test('摘要：零差异给一致结论；非零给三元计数', () => {
  assert.equal(structureDiffSummary(diffStructureColumns(
    [col('a', 'int')],
    [col('a', 'int')],
  )), '两变体结构一致');
  assert.equal(structureDiffSummary(diffStructureColumns(
    [col('a', 'int'), col('dropped', 'int'), col('changed', 'int')],
    [col('a', 'int'), col('changed', 'bigint'), col('extra', 'int')],
  )), '3 处差异：1 新增 / 1 删除 / 1 变更');
  assert.equal(structureDiffSummary([]), '两变体结构一致');
});
