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
import assert from 'node:assert/strict';
import test from 'node:test';
import { readFileSync, readdirSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
import { initialCursor, nextCursor, prevCursor, clampCursor } from '../src/utils/table-core/hitCursor.ts';
import { reorderArr } from '../src/utils/table-core/reorderArr.ts';
import { splitMark } from '../src/utils/table-core/splitMark.ts';
import { summarize } from '../src/utils/table-core/summarize.ts';
import { crc32, colLetter, zipStore, buildXlsx } from '../src/utils/table-core/xlsxMini.ts';

// ── 原 tableCoreContract.test.ts ─────────────────────────
{
const __dirname = dirname(fileURLToPath(import.meta.url));

/* 二百三十七批 I1 验收门②：table-core/** 零 react/antd/vue import。
   table-core 是跨框架纯函数层（es console 同源平移），一旦引入框架依赖即破坏
   「逻辑与渲染分离」的接入架构。仿 cssStructure.test.ts 守卫风格。 */

const CORE_DIR = join(__dirname, '../src/utils/table-core');

test('table-core 文件清单非空（防空跑假绿）', () => {
  const files = readdirSync(CORE_DIR).filter(f => f.endsWith('.ts'));
  assert.ok(files.length >= 5, `table-core 应至少 5 个模块，实得 ${files.length}: ${files.join(',')}`);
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

// ── 原 tableCoreSplitMark.test.ts ────────────────────────
{
/* 自 es console useGridSearch.spec splitMark describe 平移（237 批 I1） */

test('无查询词返回单段原文', () => {
  assert.deepEqual(splitMark('abc', ''), [{ t: 'abc', m: false }]);
  assert.deepEqual(splitMark('abc', '  '), [{ t: 'abc', m: false }]);
});

test('大小写不敏感匹配、命中文本保留原样大小写；多处命中全切', () => {
  assert.deepEqual(splitMark('aBcAbc', 'abc'), [
    { t: 'aBc', m: true },
    { t: 'Abc', m: true },
  ]);
});

test('查询词不在文本中返回单段原文', () => {
  assert.deepEqual(splitMark('abc', 'zz'), [{ t: 'abc', m: false }]);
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
