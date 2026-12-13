// connectionTableTests：域合并测试文件。成员为原测试文件整块收录（裸块作用域隔离，
// 顶层 const/function 互不可见——与单文件时代语义一致）。合并由脚本生成，
// 改动请改到成员块内并保持「原 X」标记可追溯。
import assert from 'node:assert/strict';
import test from 'node:test';
import type { InfrastructureConnectionVO } from '../src/api/infrastructure.ts';
import { DEFAULT_CONNECTION_COPY_FIELDS, connectionCopyFieldOptions, buildSafeConnectionFieldCopy } from '../src/features/connections/connectionTableActions.ts';
import { DEFAULT_COLUMNS, mergeColumnPrefs, DENSITIES, visibleColumns, scrollXOf, widthOf, compactColumns } from '../src/features/connections/connectionTablePrefs.ts';
import { applyColumnOrder } from '../src/features/tablePrefs.ts';
import { readFileSync, readdirSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
import { initialCursor, nextCursor, prevCursor, clampCursor } from '../src/utils/table-core/hitCursor.ts';
import { reorderArr } from '../src/utils/table-core/reorderArr.ts';
import { splitLiteralHits } from '../src/utils/highlightText.ts';
import { summarize } from '../src/utils/table-core/summarize.ts';
import { crc32, colLetter, zipStore, buildXlsx } from '../src/utils/table-core/xlsxMini.ts';
import { clampPage, toOffset, pageFromParams, pageToParams } from '../src/hooks/useServerPagination.ts';
import { calculateRenderWindow, calculateWindowSpacers, renderWindowCovers } from '../src/features/windowedTable.ts';
import { Children, createElement, isValidElement } from 'react';
import { mapMeasureRowKey } from '../src/utils/measureRowChildren.ts';

// ── 原 connectionTableActions.test.ts ────────────────────────────
{
const connection = (
  overrides: Partial<InfrastructureConnectionVO> = {},
): InfrastructureConnectionVO => ({
  connectionId: 'connection-a',
  regionId: 'cn-shanghai',
  instanceId: 'instance-a',
  instanceName: '实例 A',
  namespace: 'namespace-a',
  group: 'DEFAULT_GROUP',
  dataId: 'orders.properties',
  configFormat: 'properties',
  category: 'MIDDLEWARE',
  productType: 'MYSQL',
  displayName: '订单库',
  endpointSummary: 'db.example.test:3306',
  principalSummary: 'readonly',
  secretState: 'AVAILABLE',
  parseStatus: 'SUCCESS',
  warning: null,
  detailFields: {},
  allowedRevealFields: [],
  allowedCopyFormats: [],
  environment: 'uat',
  providerType: 'ALIYUN_MSE',
  nacosServerAddress: 'https://nacos.example.test',
  namespaceId: 'namespace-id',
  namespaceName: '测试命名空间',
  architectureType: 'DATABASE',
  accessMode: 'READ_WRITE',
  connectivityStatus: 'REACHABLE',
  reasonCode: null,
  lastVerifiedAt: null,
  latencyMs: null,
  snapshotVersion: 'snapshot-1',
  sourceUpdatedAt: '2026-07-28T00:00:00Z',
  stale: false,
  allowedExportFormats: [],
  allowedActions: [],
  ...overrides,
});

test('offers one safe field list for row and batch copy', () => {
  const options = connectionCopyFieldOptions();
  assert.deepEqual(options.map((item) => item.value), DEFAULT_CONNECTION_COPY_FIELDS);
  assert.ok(options.some((item) => item.value === 'dataId' && item.label === 'Data ID'));
  assert.ok(options.every((item) => !item.value.toLowerCase().includes('password')));
});

test('copies one selected field as a clean column without secrets', () => {
  const result = buildSafeConnectionFieldCopy([
    connection(),
    connection({ connectionId: 'connection-b', dataId: 'payments.properties' }),
  ], ['dataId']);

  assert.equal(result.copiedCount, 2);
  assert.equal(result.excludedCount, 0);
  assert.equal(result.text, 'orders.properties\npayments.properties');
  assert.equal(result.text.includes('password'), false);
});

test('copies multiple selected fields as tab-separated rows and excludes empty rows', () => {
  const result = buildSafeConnectionFieldCopy([
    connection(),
    connection({
      connectionId: 'connection-b',
      displayName: null,
      dataId: null,
      endpointSummary: null,
      principalSummary: null,
      group: null,
    }),
  ], ['displayName', 'endpointSummary', 'dataId']);

  assert.equal(result.copiedCount, 1);
  assert.equal(result.excludedCount, 1);
  assert.equal(result.text, '连接名称\t安全端点\tData ID\n订单库\tdb.example.test:3306\torders.properties');
});

test('row copy never includes masked or secret detail fields', () => {
  const result = buildSafeConnectionFieldCopy([
    connection({
      detailFields: { password: 'top-secret', token: 'token-value' },
      principalSummary: 'readonly',
    }),
  ], DEFAULT_CONNECTION_COPY_FIELDS);

  assert.equal(result.text.includes('top-secret'), false);
  assert.equal(result.text.includes('token-value'), false);
  assert.equal(result.text.includes('password'), false);
  assert.equal(result.text.includes('readonly'), true);
});
}

// ── 原 connectionTablePrefs.test.ts ────────────────────────────
{
test('Plan2-B3 主行四槽位：默认列集取消验证/解析/环境列，实例坐标与健康常驻', () => {
  // 2.0.53：architecture 转默认隐藏（与架构分段器同维重复，列设置可开）→ 可见 7 列
  assert.equal(DEFAULT_COLUMNS.filter((c) => c.visible).length, 7);
  assert.equal(DEFAULT_COLUMNS.length, 10);
  assert.equal(DEFAULT_COLUMNS.find((c) => c.key === 'architecture')?.visible, false);
  // 退役列不得复活：环境并入连接名槽，验证/解析被健康槽取代
  const keys = DEFAULT_COLUMNS.map((c) => c.key);
  for (const retired of ['environment', 'verified', 'parse']) {
    assert.equal(keys.includes(retired), false, `${retired} 列应保持退役`);
  }
  // 槽序（坐标台 2026-11-13）：身份先行——连接名首列（同时也是冻结列），
  // Provider/产品退到身份之后；实例坐标、健康、凭据、操作依次收尾。
  assert.deepEqual(keys.slice(0, 5), ['name', 'provider', 'product', 'instance', 'health']);
  // 冻结列：连接名
  assert.deepEqual(
    DEFAULT_COLUMNS.filter((c) => c.fixed === 'left').map((c) => c.key), ['name']);
});

test('compactColumns：窄档隐藏 Provider/产品/操作，身份列回到首列且不与右冻结列重叠', () => {
  const compact = compactColumns(DEFAULT_COLUMNS, true);
  assert.deepEqual(compact.slice(0, 3).map((c) => c.key), ['name', 'instance', 'health']);
  for (const hidden of ['provider', 'product', 'actions']) {
    assert.equal(compact.some((c) => c.key === hidden), false, `${hidden} 应在窄档隐藏`);
  }
  assert.equal(compactColumns(DEFAULT_COLUMNS, false).length, DEFAULT_COLUMNS.length);
});

test('merge restores persisted overrides and resets cleanly', () => {
  const prefs = mergeColumnPrefs(JSON.stringify({ hidden: ['provider', 'architecture'], density: 'compact' }));
  assert.equal(prefs.columns.find((c) => c.key === 'provider')?.visible, false);
  assert.equal(prefs.density, 'compact');
  // 非法持久化载荷回退默认
  const fallback = mergeColumnPrefs('{broken json');
  assert.equal(fallback.density, 'standard');
  assert.deepEqual(fallback.columns, DEFAULT_COLUMNS);
});

test('densities expose compact and standard with row heights', () => {
  // 二百四十四批（H 批）：行高三档对位 es 239 批——宽松 56px 深呼吸档
  assert.deepEqual(DENSITIES.map((d) => d.rowHeight), [36, 48, 56]);
  assert.deepEqual(DENSITIES.map((d) => d.key), ['compact', 'standard', 'loose']);
});

test('visibleColumns filters and scrollX sums widths', () => {
  const cols = visibleColumns(mergeColumnPrefs(JSON.stringify({ hidden: ['provider'], density: 'compact' })));
  assert.ok(!cols.some((c) => c.key === 'provider'));
  const total = scrollXOf(cols);
  assert.ok(total > 0 && Number.isInteger(total));
});

test('第三十二轮：列宽拖拽记忆——widths 载荷解析/校验与 widthOf 覆写', () => {
  // widths 解析：合法值收、脏 key/脏值/越界值静默丢
  const prefs = mergeColumnPrefs(JSON.stringify({
    hidden: [], density: 'standard',
    widths: { provider: 180, bogus: 99, name: 20, instance: 9999, health: 'x' },
  }));
  assert.equal(prefs.widths?.provider, 180);
  assert.equal(prefs.widths?.bogus, undefined, '注册表没有的 key 丢弃');
  assert.equal(prefs.widths?.name, undefined, '<40 越界丢弃');
  assert.equal(prefs.widths?.instance, undefined, '>1200 越界丢弃');
  assert.equal(prefs.widths?.health, undefined, '非数字丢弃');
  // 全空 widths 收敛为 undefined（载荷不膨胀）
  const clean = mergeColumnPrefs(JSON.stringify({ hidden: [], density: 'standard', widths: { bogus: 99 } }));
  assert.equal(clean.widths, undefined);
  // 破 JSON 不炸
  assert.equal(mergeColumnPrefs('{broken').widths, undefined);
  // widthOf：用户值优先、越界回默认
  const provider = DEFAULT_COLUMNS.find((c) => c.key === 'provider')!;
  assert.equal(widthOf(provider, { provider: 180 }), 180);
  assert.equal(widthOf(provider, { provider: 10 }), provider.width);
  assert.equal(widthOf(provider, undefined), provider.width);
  // scrollXOf 尊重拖拽记忆
  const cols = visibleColumns(mergeColumnPrefs(JSON.stringify({
    hidden: [], density: 'standard', widths: { provider: 180 },
  })));
  assert.equal(scrollXOf(cols, { provider: 180 }), scrollXOf(cols) - provider.width + 180);
});


/* 二百四十四批（E 批）：列序/冻结偏好——merge 校验与稳定重排 */
test('mergeColumnPrefs：order 剔脏 key、freezeN 钳位、round-trip', () => {
  const merged = mergeColumnPrefs(JSON.stringify({
    hidden: [], density: 'standard',
    order: ['health', 'name', 'bogus-key'],
    freezeN: 2,
  }));
  assert.deepEqual(merged.order, ['health', 'name'], '未知列键静默丢弃');
  assert.equal(merged.freezeN, 2);
  const raw = mergeColumnPrefs(JSON.stringify({ hidden: [], density: 'standard', order: 'x', freezeN: 99 }));
  assert.equal(raw.order, undefined);
  assert.equal(raw.freezeN, undefined, '越界 freezeN 丢弃');
  // 写入→读回 round-trip（写侧载荷由页面层组装，这里锁 merge 容忍度）
  assert.equal(mergeColumnPrefs(null).order, undefined);
});

test('applyColumnOrder：部分序稳定缀后；order 未覆盖返回原引用语义', () => {
  const cols = [{ key: 'a' }, { key: 'b' }, { key: 'c' }, { key: 'd' }];
  assert.deepEqual(applyColumnOrder(cols, ['c', 'a']).map((c) => c.key), ['c', 'a', 'b', 'd'],
    'order 外键保持默认相对序缀后');
  assert.equal(applyColumnOrder(cols, undefined), cols, '无 order 原样返回');
  assert.equal(applyColumnOrder(cols, []).length, 4);
});
}

// ── 原 tableCoreTests.test.ts ────────────────────────────
{
// **tableCoreTests 合集**（2026-11-16 合并）
//
// 由 6 个「无文档/脚本引用」的独立测试文件合并：
//   - tableCoreContract.test.ts
//   - tableCoreHitCursor.test.ts
//   - tableCoreReorderArr.test.ts
//   - tableCoreSplitMark.test.ts
//   - tableCoreSummarize.test.ts
//   - tableCoreXlsxMini.test.ts
//
// 合并方式：import 按模块求并集后置顶 + 每个原文件正文包进块作用域。
// **断言与原实现一条未改**——只是搬到同一模块里执行。

// ── 原 tableCoreContract.test.ts ─────────────────────────
{
const __dirname = dirname(fileURLToPath(import.meta.url));

/* 二百三十七批 I1 验收门②：table-core/** 零 react/antd/vue import。
   table-core 是跨框架纯函数层（es console 同源平移），一旦引入框架依赖即破坏
   「逻辑与渲染分离」的接入架构。仿 cssStructure.test.ts 守卫风格。 */

const CORE_DIR = join(__dirname, '../src/utils/table-core');

test('table-core 文件清单非空（防空跑假绿）', () => {
  const files = readdirSync(CORE_DIR).filter(f => f.endsWith('.ts'));
  /* 2026-12-03：splitMark.ts 收编进 utils/highlightText.ts（高亮切分单一实现），
     目录剩 4 个模块。下限随实现收敛，防空跑的意义不变。 */
  assert.ok(files.length >= 4, `table-core 应至少 4 个模块，实得 ${files.length}: ${files.join(',')}`);
});

test('table-core/** 零 react/antd/vue import（跨框架纯函数层契约）', () => {
  const files = readdirSync(CORE_DIR).filter(f => f.endsWith('.ts'));
  const offenders: string[] = [];
  for (const f of files) {
    const src = readFileSync(join(CORE_DIR, f), 'utf-8');
    /* import 与 from 子句中任何 react/antd/vue 系来源都算违例 */
    if (/\bfrom\s+['"](react|antd|vue|@ant-design[^'"]*|@mui[^'"]*)['"]/.test(src)
      || /require\(['"](react|antd|vue)['"]\)/.test(src)) {
      offenders.push(f);
    }
  }
  assert.deepEqual(offenders, []);
});

test('table-core 禁 window.localStorage（node --test 环境纪律，infra 纯函数禁令对齐）', () => {
  const files = readdirSync(CORE_DIR).filter(f => f.endsWith('.ts'));
  const offenders: string[] = [];
  for (const f of files) {
    if (/window\.localStorage|localStorage\.getItem|localStorage\.setItem/.test(readFileSync(join(CORE_DIR, f), 'utf-8'))) {
      offenders.push(f);
    }
  }
  assert.deepEqual(offenders, [], '纯函数层禁浏览器存储——持久化归调用方（es useTablePrefs 模式）');
});
}

// ── 原 tableCoreHitCursor.test.ts ────────────────────────
{
/* 自 es console useHitNav 游标语义平移（237 批 I1）——1-based 回绕+收缩钳制 */

test('初值：count>0 落 1，否则 0', () => {
  assert.equal(initialCursor(3), 1);
  assert.equal(initialCursor(0), 0);
});

test('next 到尾回绕到 1', () => {
  assert.equal(nextCursor(1, 3), 2);
  assert.equal(nextCursor(3, 3), 1);
});

test('prev 到头回绕到 count', () => {
  assert.equal(prevCursor(1, 3), 3);
  assert.equal(prevCursor(3, 3), 2);
});

test('count 归零→0；current=0 且 count>0→1；超界→钳 count', () => {
  assert.equal(clampCursor(2, 0), 0);
  assert.equal(clampCursor(0, 3), 1);
  assert.equal(clampCursor(5, 3), 3);
});
}

// ── 原 tableCoreReorderArr.test.ts ───────────────────────
{
/* 自 es console useColDrag.spec reorderArr describe 平移（237 批 I1） */

test('后插：a 拖到 c 后', () => {
  assert.deepEqual(reorderArr(['a', 'b', 'c', 'd'], 'a', 'c', 'after'), ['b', 'c', 'a', 'd']);
});

test('前插：d 拖到 b 前', () => {
  assert.deepEqual(reorderArr(['a', 'b', 'c', 'd'], 'd', 'b', 'before'), ['a', 'd', 'b', 'c']);
});

test('同列 no-op（引用相等）；未知列 no-op', () => {
  const base = ['a', 'b', 'c', 'd'];
  assert.equal(reorderArr(base, 'a', 'a', 'before'), base);
  assert.equal(reorderArr(base, 'x', 'b', 'before'), base);
  assert.equal(reorderArr(base, 'a', 'x', 'before'), base);
});

test('冻结钳位：minIdx=1 时前插到首位被钳到 1', () => {
  assert.deepEqual(reorderArr(['k', 'a', 'b', 'c'], 'b', 'a', 'before', 1), ['k', 'b', 'a', 'c']);
});
}

// ── 原 tableCoreSplitMark.test.ts（2026-12-03 收编到 utils/highlightText） ──
{
/* 字面切分直测：表内查找与配置原文/内容检索共用的唯一实现 */

test('无查询词返回单段原文', () => {
  assert.deepEqual(splitLiteralHits('abc', ''), [{ text: 'abc', hit: false }]);
  assert.deepEqual(splitLiteralHits('abc', '  '), [{ text: 'abc', hit: false }]);
});

test('大小写不敏感匹配、命中文本保留原样大小写；多处命中全切', () => {
  assert.deepEqual(splitLiteralHits('aBcAbc', 'abc'), [
    { text: 'aBc', hit: true },
    { text: 'Abc', hit: true },
  ]);
});

test('查询词不在文本中返回单段原文', () => {
  assert.deepEqual(splitLiteralHits('abc', 'zz'), [{ text: 'abc', hit: false }]);
});
}

// ── 原 tableCoreSummarize.test.ts ────────────────────────
{
/* 自 es console summarize.spec.ts 平移（237 批 I1）——口径逐条对齐 */

test('空集：全零 + avg/min/max null', () => {
  assert.deepEqual(summarize([]), { count: 0, numCount: 0, skipped: 0, distinct: 0, sum: 0, avg: null, min: null, max: null });
});

test('全数值：sum/avg/min/max/count 正确', () => {
  assert.deepEqual(summarize([3, 1, 2]), { count: 3, numCount: 3, skipped: 0, distinct: 3, sum: 6, avg: 2, min: 1, max: 3 });
});

test('混合：数字字符串/NaN/Infinity/null/布尔计入 skipped 不进 sum', () => {
  const s = summarize([1, '2', NaN, Infinity, null, true, 3]);
  assert.equal(s.count, 7);
  assert.equal(s.numCount, 2);
  assert.equal(s.skipped, 5);
  assert.equal(s.sum, 4);
  assert.equal(s.min, 1);
  assert.equal(s.max, 3);
});

test('全非数值：sum=0、avg/min/max=null、distinct 仍统计', () => {
  const s = summarize(['a', 'b', 'a']);
  assert.equal(s.numCount, 0);
  assert.equal(s.sum, 0);
  assert.equal(s.avg, null);
  assert.equal(s.min, null);
  assert.equal(s.max, null);
  assert.equal(s.distinct, 2);
});

test('十万级大数组 min/max 不炸（Math.min 展开风险回归锁）', () => {
  const big: number[] = [];
  for (let i = 100000; i > 0; i--) big.push(i);
  const s = summarize(big);
  assert.equal(s.numCount, 100000);
  assert.equal(s.min, 1);
  assert.equal(s.max, 100000);
  assert.equal(s.sum, 5000050000);
});

test('distinct：对象按 JSON.stringify 归一去重', () => {
  const s = summarize([{ a: 1 }, { a: 1 }, { a: 2 }, 'x']);
  assert.equal(s.distinct, 3);
});
}

// ── 原 tableCoreXlsxMini.test.ts ─────────────────────────
{
/* 自 es console xlsxMini.spec.ts 平移（237 批 I1）——字节级解析：
   EOCD→central directory→local header 逐条签名/CRC 校验，字符串包含断言
   防不住 Excel「文件已损坏」类翻车。 */

describe_crc32();
describe_colLetter();
describe_zip();

function describe_crc32() {
  test('CRC32 已知向量', () => {
    assert.equal(crc32(new TextEncoder().encode('123456789')), 0xCBF43926);
    assert.equal(crc32(new Uint8Array(0)), 0);
  });
}

function describe_colLetter() {
  test('colLetter 列引用 0→A/25→Z/26→AA', () => {
    assert.equal(colLetter(0), 'A');
    assert.equal(colLetter(25), 'Z');
    assert.equal(colLetter(26), 'AA');
    assert.equal(colLetter(27), 'AB');
  });
}

/* minimal ZIP 解析（STORE 专用）：EOCD→central directory→local header 逐条校验 */
function parseZip(buf: Uint8Array) {
  const dv = new DataView(buf.buffer, buf.byteOffset, buf.byteLength);
  let eocdAt = -1;
  for (let i = buf.length - 22; i >= 0; i--) {
    if (dv.getUint32(i, true) === 0x06054b50) { eocdAt = i; break; }
  }
  assert.ok(eocdAt >= 0, 'EOCD not found');
  const count = dv.getUint16(eocdAt + 10, true);
  let off = dv.getUint32(eocdAt + 16, true);
  const entries: { name: string; crc: number; size: number; localOff: number }[] = [];
  for (let i = 0; i < count; i++) {
    assert.equal(dv.getUint32(off, true), 0x02014b50, 'central signature');
    const crc = dv.getUint32(off + 16, true);
    const size = dv.getUint32(off + 24, true);
    const nameLen = dv.getUint16(off + 28, true);
    const localOff = dv.getUint32(off + 42, true);
    const name = new TextDecoder().decode(buf.subarray(off + 46, off + 46 + nameLen));
    entries.push({ name, crc, size, localOff });
    off += 46 + nameLen;
  }
  return entries.map(e => {
    assert.equal(dv.getUint32(e.localOff, true), 0x04034b50, 'local signature: ' + e.name);
    const nameLen = dv.getUint16(e.localOff + 26, true);
    const extraLen = dv.getUint16(e.localOff + 28, true);
    const dataStart = e.localOff + 30 + nameLen + extraLen;
    const data = buf.subarray(dataStart, dataStart + e.size);
    assert.equal(crc32(data), e.crc, '数据完整性（重算 CRC 与 central 记录一致）: ' + e.name);
    return { name: e.name, text: new TextDecoder().decode(data) };
  });
}

function describe_zip() {
  test('zip 结构完整：5 part 清单、local header 校验、sheet XML 内容', () => {
    const buf = buildXlsx([
      { name: 'data', head: ['_id', 'name'], rows: [['a', 'banana'], ['b', 42]] },
      { name: 'meta', head: ['key', 'value'], rows: [['索引', 'idx1']] },
    ]);
    assert.equal(String.fromCharCode(buf[0], buf[1]), 'PK');
    const entries = parseZip(buf);
    assert.deepEqual(entries.map(e => e.name), [
      '[Content_Types].xml', '_rels/.rels', 'xl/workbook.xml', 'xl/_rels/workbook.xml.rels',
      'xl/worksheets/sheet1.xml', 'xl/worksheets/sheet2.xml',
    ]);
    const sheet1 = entries.find(e => e.name === 'xl/worksheets/sheet1.xml')!.text;
    assert.ok(sheet1.includes('t="inlineStr"'), '字符串格 inlineStr');
    assert.ok(sheet1.includes('<v>42</v>'), '数字格 <v>');
    const sheet2 = entries.find(e => e.name === 'xl/worksheets/sheet2.xml')!.text;
    assert.ok(sheet2.includes('idx1'));
  });

  test('特殊字符 XML 转义；sheet 名清洗（[]:*?/\\ 替换，≤31 字符）', () => {
    const buf = buildXlsx([{ name: 'a<b>&c', head: ['v'], rows: [['<tag> & "q"']] }]);
    const sheet = parseZip(buf).find(e => e.name === 'xl/worksheets/sheet1.xml')!.text;
    assert.ok(sheet.includes('&lt;tag&gt; &amp; &quot;q&quot;'));
    /* <>& 不在 sheet 名禁止清单（XML 转义后合法）；[]:*?/\ 才是禁止集 */
    const wb = parseZip(buf).find(e => e.name === 'xl/workbook.xml')!.text;
    assert.ok(wb.includes('name="a&lt;b&gt;&amp;c"'));
    const buf2 = buildXlsx([{ name: 'a[b]:c*d?e\\f', head: ['v'], rows: [[1]] }]);
    const wb2 = parseZip(buf2).find(e => e.name === 'xl/workbook.xml')!.text;
    assert.ok(wb2.includes('name="a_b__c_d_e_f"'));
  });
}
}
}

// ── 原 useServerPagination.test.ts ────────────────────────────
{
test('clampPage bounds into [1, pageCount]', () => {
  assert.equal(clampPage(0, 15), 1);
  assert.equal(clampPage(16, 15), 15);
  assert.equal(clampPage(7, 15), 7);
  assert.equal(clampPage(-3, 15), 1);
});

test('toOffset is zero-based from one-based page', () => {
  assert.equal(toOffset(1, 20), 0);
  assert.equal(toOffset(3, 20), 40);
  // 防御分支：页码 <1 视为第 1 页（offset 归 0）；页长 <=0 位移归 0（不产生负/虚假 offset）
  assert.equal(toOffset(0, 20), 0);
  assert.equal(toOffset(3, 0), 0);
});

test('pageFromParams parses and bounds, defaulting to 1', () => {
  assert.equal(pageFromParams(new URLSearchParams('')), 1);
  assert.equal(pageFromParams(new URLSearchParams('page=4')), 4);
  assert.equal(pageFromParams(new URLSearchParams('page=0')), 1);
  assert.equal(pageFromParams(new URLSearchParams('page=abc')), 1);
  assert.equal(pageFromParams(new URLSearchParams('page=-2')), 1);
  // 可选 maxPage 上限（调用方传 pageCount）：越界页码回 1，未越界照常解析；不传时维持旧行为
  assert.equal(pageFromParams(new URLSearchParams('page=4'), 5), 4);
  assert.equal(pageFromParams(new URLSearchParams('page=5'), 5), 5);
  assert.equal(pageFromParams(new URLSearchParams('page=9'), 5), 1);
  assert.equal(pageFromParams(new URLSearchParams('page=9')), 9);
});

test('pageToParams omits page 1 to keep urls clean', () => {
  const p1 = new URLSearchParams();
  pageToParams(p1, 1);
  assert.equal(p1.toString(), '');
  const p5 = new URLSearchParams();
  pageToParams(p5, 5);
  assert.equal(p5.toString(), 'page=5');
});

test('pageToParams deletes stale page param when writing page 1 (dual of pageFromParams)', () => {
  // 对偶契约：预置 page=5 的 params 写回第 1 页 → 参数被删除（写 1 与不写解析同回 1）
  const p = new URLSearchParams('page=5');
  pageToParams(p, 1);
  assert.ok(!p.toString().includes('page'));
  assert.equal(p.toString(), '');
});
}

// ── 原 windowedTable.test.ts ────────────────────────────
{
test('render window covers viewport with overscan and clamps to total (68 轮窗口化)', () => {
  // 常规：滚动 1000px、行高 50、视口 400、总 100 → start=14（1000/50-6 过扫），
  // 可见 8 + 双侧过扫 12 → count=20
  assert.deepEqual(calculateRenderWindow(1000, 400, 50, 100), { start: 14, count: 20 });
  // 顶部：start 钳 0
  assert.deepEqual(calculateRenderWindow(0, 400, 50, 100).start, 0);
  // 尾部：start+count 不越 total（深滚后筛选缩量时 scrollTop 瞬间超界）
  const tail = calculateRenderWindow(100000, 400, 50, 100);
  assert.equal(tail.start + tail.count, 100);
  // 非法行高兜底 87；0 行时 count=0
  assert.deepEqual(calculateRenderWindow(100, 400, 0, 0), { start: 0, count: 0 });
});

test('window covers check keeps the window while it still covers (滚动量化)', () => {
  const win = { start: 14, count: 20 };
  // 可见区 20..28，窗口 14..34：±3 行余量内保持窗口（零重渲滚动帧）
  assert.equal(renderWindowCovers(win, 1000, 400, 50, 100), true);
  // 可见区上缘越过窗口顶+余量（scrollTop=650 → firstVisible-3=10 < start 14）→ 滑移
  assert.equal(renderWindowCovers(win, 650, 400, 50, 100), false);
  // 空窗口（初始态）永不覆盖 → 首帧即建窗
  assert.equal(renderWindowCovers({ start: 0, count: 0 }, 0, 400, 50, 100), false);
});

test('window spacers keep scrollbar proportional (68 轮窗口化)', () => {
  // 窗口 [20, 30) 总 100 行高 50 → 顶 1000、底 3500
  assert.deepEqual(calculateWindowSpacers(20, 10, 50, 100), { top: 1000, bottom: 3500 });
  // 全量渲染（0 行窗口未初始化）：零占位
  assert.deepEqual(calculateWindowSpacers(0, 0, 50, 0), { top: 0, bottom: 0 });
});
}

// ── 原 measureRowChildren.test.ts ────────────────────────────
{
// @ts-expect-error Node's native TypeScript test runner requires the explicit extension.

// Children.map 会给返回元素加 `.$` 前缀——断言只认「包含我们写入的 key 片段」
const keyOf = (c: unknown) => (isValidElement(c) ? String(c.key ?? '') : null);
const contains = (key: string | null, frag: string) => key !== null && key.includes(frag);

const measureRow = (key?: string) =>
  createElement('tr', { key, className: 'ant-table-measure-row', 'aria-hidden': 'true' }, createElement('td'));
const dataRow = (key: string) =>
  createElement('tr', { key, className: 'ant-table-row' }, createElement('td', null, 'cell'));

test('mapMeasureRowKey：测量行 key 按签名重写（表头 colgroup 随宽度变更收敛的机制）', () => {
  const children = [measureRow('m0'), dataRow('rk-1'), dataRow('rk-2')];
  const out = Children.toArray(mapMeasureRowKey(children, 'sig-A')).map((c) =>
    isValidElement(c) ? String(c.key ?? '') : null,
  );
  assert.ok(out[0].includes('measure-sig-A'), `测量行 key 应含签名: ${out[0]}`);
  assert.ok(!out[1].includes('measure'), '数据行 key 不受影响');
});

test('mapMeasureRowKey：签名变更 → 测量行 key 变化（触发重挂重报列宽）', () => {
  const children = [measureRow('m0'), dataRow('rk-1')];
  const a = String(
    (Children.toArray(mapMeasureRowKey(children, 'sig-A'))[0] as { key?: string })?.key ?? '',
  );
  const b = String(
    (Children.toArray(mapMeasureRowKey(children, 'sig-B'))[0] as { key?: string })?.key ?? '',
  );
  assert.notEqual(a, b);
  assert.match(a, /measure-sig-A/);
  assert.match(b, /measure-sig-B/);
});

test('mapMeasureRowKey：非测量行（数据行/占位行）key 不受影响', () => {
  const children = [
    createElement('tr', { key: 'spacer', className: 'infra-window-spacer' }),
    dataRow('rk-9'),
  ];
  const out = Children.toArray(mapMeasureRowKey(children, 'sig')).map((c) =>
    isValidElement(c) ? String(c.key ?? '') : null,
  );
  assert.ok(out.every((k) => !k.includes('measure-')), '非测量行 key 不应被改写');
});

test('mapMeasureRowKey：数据行与测量行共存时只改写测量行', () => {
  const children = [measureRow('m0'), dataRow('rk-1')];
  const out = Children.toArray(mapMeasureRowKey(children, 'sig-X')).map((c) =>
    isValidElement(c) ? String(c.key ?? '') : null,
  );
  assert.match(out[0], /measure-sig-X/);
  assert.equal(out.length, 2);
  assert.ok(!out[1].includes('measure-'));
});

/* 二百七十三批（守卫批）：测量行重挂的架构裁决防拆——
   246 批根治（MeasureCell 挂载一次性量宽→签名重挂）经 267 批去重为共享工具，
   双页必须继续经 utils/measureRowChildren 接入；任何一页私联 inline 实现即红。
   W22（2026-11-20）：连接侧接入点随占位 wrapper 从页面下沉 ConnectionsTable——
   守卫改盯表组件（资源页仍钉页面），裁决不变：两处接入必须走共享工具。 */
test('架构守卫：测量行重挂必须两表共用共享工具（267 去重裁决防回潮）', async () => {
  const { readFileSync } = await import('node:fs');
  const { fileURLToPath } = await import('node:url');
  const path = await import('node:path');
  const here = path.dirname(fileURLToPath(import.meta.url));
  const read = (p: string) => readFileSync(path.join(here, p), 'utf8').replace(/\r\n/g, '\n');
  // 2026-12-07 终极单源收敛：两表均通过 ConsoleTable virtual prop 启用窗口化，
  // ConsoleTable → useTableWindow → useWindowedTbodyComponents → mapMeasureRowKey 仅一处实现。
  for (const page of ['../src/pages/ResourceLocatorPage.tsx', '../src/features/connections/ConnectionsTable.tsx']) {
    const src = read(page);
    assert.ok(
      src.includes('<ConsoleTable<') && /virtual=\{\{\s*estimatedRowHeight:\s*\d+\s*\}\}/.test(src),
      `${page} 未经统一 ConsoleTable virtual 接入窗口化——246 根治/267 去重架构被拆`,
    );
  }
  const consoleTable = read('../src/components/table/ConsoleTable.tsx');
  assert.ok(
    consoleTable.includes('useTableWindow<Row>(') && consoleTable.includes('...(windowState.components ?? {})'),
    'ConsoleTable 未将 useTableWindow 产出的 components 接入 Table',
  );
  const windowHook = read('../src/components/table/useTableWindow.ts');
  assert.ok(
    windowHook.includes('useWindowedTbodyComponents<Row>(spacers, widthSignature)'),
    'useTableWindow 未接共享窗口化 tbody 装配',
  );
  const tbody = read('../src/features/windowedTableTbody.tsx');
  assert.ok(
    /from '(\.\.\/)+utils\/measureRowChildren'/.test(tbody) && tbody.includes('mapMeasureRowKey('),
    '共享装配未接测量行重挂工具',
  );
  const util = read('../src/utils/measureRowChildren.ts');
  assert.ok(util.includes('ant-table-measure-row'), '共享工具本体被改名/掏空');
});
}
