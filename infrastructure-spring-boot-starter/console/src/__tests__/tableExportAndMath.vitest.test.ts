import { describe, expect, it } from 'vitest';
import Papa from 'papaparse';
import { strFromU8, unzipSync } from 'fflate';
import { buildXlsx } from '../utils/table-core/xlsx';
import { toCsv } from '../features/table-align/tableExport';
import { healthSegmentWidths } from '../features/connections/healthSegmentWidths';
import { parsePlatformLinksImport } from '../features/platform-links/platformLinksImport';

describe('table exports and health allocation', () => {
  it('writes compressed XLSX with valid XML, numeric cells and distinct safe sheet names', async () => {
    const bytes = await buildXlsx([
      { name: 'a/b', head: ['名称\u0000'], rows: [['合法\u0001\u000b\ufffe😀\t\n<&', 42], [null, 0]] },
      { name: 'a\\b', head: ['值'], rows: Array.from({ length: 100 }, () => ['重复'.repeat(50)]) },
    ]);
    const files = unzipSync(bytes);
    const xml = Object.entries(files).filter(([name]) => name.endsWith('.xml'));
    for (const [, value] of xml) {
      const text = strFromU8(value);
      expect([...text].some((char) => {
        const code = char.codePointAt(0)!;
        return (code < 32 && ![9, 10, 13].includes(code)) || code === 0xfffe || code === 0xffff;
      })).toBe(false);
    }
    const sheet = strFromU8(files['xl/worksheets/sheet1.xml']);
    const strings = strFromU8(files['xl/sharedStrings.xml']);
    expect(strings).toContain('😀');
    expect(strings).toContain('&lt;&amp;');
    expect(sheet).toContain('<v>42</v>');
    expect(strFromU8(files['xl/workbook.xml'])).toContain('a_b_2');
    expect(bytes.byteLength).toBeLessThan(Object.values(files).reduce((size, data) => size + data.length, 0));
  });

  it('round-trips RFC 4180 CSV and escapes formula prefixes in headers and values', () => {
    const values = ['=1+1', '+cmd', '-2+3', '@SUM(A1)', '\t=1', '\r=2', '逗号,引号"\n换行', '普通值'];
    const csv = toCsv(['=标题', '值'], values.map((value) => [value, null]));
    const parsed = Papa.parse<string[]>(csv).data;
    expect(parsed[0][0]).toBe("'=标题");
    expect(parsed.slice(1, 7).map((row) => row[0])).toEqual(values.slice(0, 6).map((value) => `'${value}`));
    expect(parsed[7]).toEqual([values[6], '']);
    expect(csv).toContain('\r\n');
  });

  it.each([[101, 99, 200], [1, 1, 3], [300, 200, 200], [-1, 0, 0]])(
    'allocates non-negative widths totaling 100 for %i/%i/%i', (reachable, failed, total) => {
      const widths = healthSegmentWidths(reachable, failed, total);
      expect(widths.every((width) => width >= 0)).toBe(true);
      expect(widths.reduce((sum, width) => sum + width, 0)).toBe(100);
    },
  );

  it('validates platform link JSON with field paths and safe URL protocols', () => {
    const item = { platformGroup: '监控', linkName: 'Grafana', environment: 'qa', url: 'https://grafana.example.com' };
    expect(parsePlatformLinksImport([item]).items).toHaveLength(1);
    for (const url of ['javascript:alert(1)', 'file:///etc/passwd', 'data:text/html,test']) {
      expect(() => parsePlatformLinksImport({ items: [{ ...item, url }] })).toThrow(/items\.0\.url/);
    }
    expect(() => parsePlatformLinksImport({ items: [{ ...item, linkName: 42 }] })).toThrow(/items\.0\.linkName/);
    expect(() => parsePlatformLinksImport({})).toThrow(/items/);
  });
});
