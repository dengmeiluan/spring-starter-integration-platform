export interface XlsxSheet {
  name: string;
  head: string[];
  rows: unknown[][];
}

/** XML 1.0 permits tab, LF, CR and Unicode scalar values through U+10FFFF. */
export function cleanXmlText(value: string): string {
  return Array.from(value).filter((character) => {
    const code = character.codePointAt(0)!;
    return code === 9 || code === 10 || code === 13
      || (code >= 0x20 && code <= 0xd7ff)
      || (code >= 0xe000 && code <= 0xfffd)
      || code >= 0x10000;
  }).join('');
}

/** The writer is loaded only when exporting, and uses compressed ZIP entries. */
export async function buildXlsx(sheets: XlsxSheet[]): Promise<Uint8Array> {
  const { default: writeExcelFile } = await import('write-excel-file/universal');
  const names = new Set<string>();
  const data = sheets.map((sheet) => {
    const base = cleanXmlText(sheet.name).replace(/[\x5b\x5d:*?/\\]/g, '_').replace(/^'+|'+$/g, '').slice(0, 31) || 'Sheet';
    let name = base;
    let suffix = 1;
    while (names.has(name.toLowerCase())) {
      suffix += 1;
      name = `${base.slice(0, 31 - String(suffix).length - 1)}_${suffix}`;
    }
    names.add(name.toLowerCase());
    return {
      sheet: name,
      data: [sheet.head, ...sheet.rows].map((row) => row.map((value) => {
        if (value == null) return null;
        if (typeof value === 'number' && Number.isFinite(value)) return value;
        return { type: String, value: cleanXmlText(String(value)) };
      })),
    };
  });
  return new Uint8Array(await writeExcelFile(data).toArrayBuffer());
}
