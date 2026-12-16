// 配置中心列表导出（2026-11-19）：entriesToCsv / xnsGroupsToCsv 纯函数的单测。
// 转义规则（RFC 4180 最小转义：含逗号/引号/换行才包引号、内部引号翻倍）
// 是 Excel 能否正确分列的关键，钉在这里比钉在页面里便宜。
import assert from 'node:assert/strict';
import test from 'node:test';
import Papa from 'papaparse';
import {
  CONFIG_LIST_EXPORT_HEAD,
  XNS_LIST_EXPORT_HEAD,
  entriesToCsv,
  xnsGroupsToCsv,
} from '../src/features/config-center/listExport.ts';
import type { ConfigEntry, ConfigGroupRef } from '../src/api/configCenter.ts';

const entry = (over: Partial<ConfigEntry>): ConfigEntry => ({
  dataId: 'app.yaml',
  group: 'DEFAULT_GROUP',
  format: 'yaml',
  publicGroup: false,
  sizeBytes: null,
  ...over,
});

test('空列表导出=只有表头行（诚实导出，不编造数据行）', () => {
  const csv = entriesToCsv([]);
  assert.deepEqual(Papa.parse<string[]>(csv).data, [[...CONFIG_LIST_EXPORT_HEAD]]);
});

test('表头为中文五列：数据文件/分组/是否 public/格式/大小', () => {
  assert.deepEqual([...CONFIG_LIST_EXPORT_HEAD], ['数据文件', '分组', '是否 public', '格式', '大小（字符）']);
});

test('Papaparse 按 RFC 4180 编码含逗号的字段并可还原', () => {
  const csv = entriesToCsv([entry({ dataId: 'a,b.yaml', group: 'kafka' })]);
  assert.deepEqual(Papa.parse<string[]>(csv).data[1], ['a,b.yaml', 'kafka', '否', 'yaml', '']);
});

test('含双引号的字段：整体包引号且内部引号翻倍', () => {
  const csv = entriesToCsv([entry({ dataId: 'a"b.yaml' })]);
  assert.deepEqual(Papa.parse<string[]>(csv).data[1], ['a"b.yaml', 'DEFAULT_GROUP', '否', 'yaml', '']);
});

test('含换行的字段：包双引号、换行留在引号内（不拆行）', () => {
  const csv = entriesToCsv([entry({ group: 'multi\nline' })]);
  // 引号内的换行是字段内容：CSV 总行数=表头+2（不是表头+1+1 个数据行）
  assert.deepEqual(Papa.parse<string[]>(csv).data[1], ['app.yaml', 'multi\nline', '否', 'yaml', '']);
  assert.equal(Papa.parse<string[]>(csv).data.length, 2, '字段内换行把 CSV 撕成了独立行');
});

test('publicGroup 与 sizeBytes 口径：是/否；null 导空串不编造 0', () => {
  const rows = [
    entry({ publicGroup: true, sizeBytes: 1024 }),
    entry({ publicGroup: false, sizeBytes: null }),
  ];
  const lines = Papa.parse<string[]>(entriesToCsv(rows)).data;
  assert.deepEqual(lines[1], ['app.yaml', 'DEFAULT_GROUP', '是', 'yaml', '1024']);
  assert.deepEqual(lines[2], ['app.yaml', 'DEFAULT_GROUP', '否', 'yaml', '']);
});

test('行序=传入序（所见即所导：本函数不排序不复过滤）', () => {
  const rows = [entry({ dataId: 'z.yaml' }), entry({ dataId: 'a.yaml' })];
  const lines = Papa.parse<string[]>(entriesToCsv(rows)).data;
  assert.equal(lines[1][0], 'z.yaml', '导出函数擅自改了行序');
  assert.equal(lines[2][0], 'a.yaml');
});

test('xns 导出：一行=分组索引（命名空间/分组/配置数），空索引只导表头', () => {
  assert.equal(xnsGroupsToCsv([]), XNS_LIST_EXPORT_HEAD.join(','));
  const ref: ConfigGroupRef = { namespaceId: 'prd', group: 'onshore,big', configCount: 42, staleAfterMillis: 0 };
  const csv = xnsGroupsToCsv([ref]);
  // 索引形态没有 dataId/format——不凑主列表列集（口径见 listExport 头注）
  assert.deepEqual([...XNS_LIST_EXPORT_HEAD], ['命名空间', '分组', '配置数']);
  assert.deepEqual(Papa.parse<string[]>(csv).data[1], ['prd', 'onshore,big', '42']);
});

test('全部 OWASP Excel 公式前缀在值内被转义，RFC 4180 字段边界保持有效', () => {
  const prefixes = ['=', '+', '-', '@', '\t', '\r'];
  const csv = entriesToCsv(prefixes.map((prefix) => entry({ dataId: `${prefix}calc,\"\r\nvalue`, group: `${prefix}group` })));
  const rows = Papa.parse<string[]>(csv).data.slice(1);
  assert.deepEqual(rows.map((row) => row[0]), prefixes.map((prefix) => `'${prefix}calc,\"\r\nvalue`));
  assert.deepEqual(rows.map((row) => row[1]), prefixes.map((prefix) => `'${prefix}group`));
});
