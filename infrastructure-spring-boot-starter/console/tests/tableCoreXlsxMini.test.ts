import assert from 'node:assert/strict';
import test from 'node:test';
import { crc32, colLetter, zipStore, buildXlsx } from '../src/utils/table-core/xlsxMini.ts';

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
