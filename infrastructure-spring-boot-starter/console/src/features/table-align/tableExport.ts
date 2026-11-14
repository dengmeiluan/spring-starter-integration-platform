/* 二百三十八批 I4：表数据文件导出组装（es 导出族的 infra 版——CSV(BOM)/JSON/MD/XLSX）。
   列集=可见列（所见即所导）；JSON 行含 id 字段（文档语义）；
   XLSX 走 table-core/xlsxMini（data sheet + meta sheet）。 */

import { buildXlsx } from '../../utils/table-core/xlsxMini.ts';

export function csvCell(v: unknown): string {
  return '"' + String(v ?? '').replace(/"/g, '""') + '"';
}

export function toCsv(head: string[], rows: unknown[][]): string {
  return [head.map(csvCell).join(',')]
    .concat(rows.map(r => r.map(csvCell).join(',')))
    .join('\n');
}

export function toJson(head: string[], rows: unknown[][]): string {
  return JSON.stringify(
    rows.map(r => Object.fromEntries(head.map((h, i) => [h, r[i] ?? null]))),
    null,
    2,
  );
}

export function toMarkdown(head: string[], rows: unknown[][]): string {
  const esc = (v: unknown) => String(v ?? '').replace(/\|/g, '\\|').replace(/\n/g, ' ');
  return [
    '| ' + head.map(esc).join(' | ') + ' |',
    '| ' + head.map(() => '---').join(' | ') + ' |',
    ...rows.map(r => '| ' + r.map(esc).join(' | ') + ' |'),
  ].join('\n');
}

/** 触发浏览器下载文本（BOM 只给 CSV 类——JSON 前置 BOM 破坏 parse） */
export function downloadText(filename: string, content: string, mime: string, opts?: { bom?: boolean }): void {
  const url = URL.createObjectURL(new Blob([opts?.bom ? '\ufeff' + content : content], { type: mime }));
  const a = document.createElement('a');
  a.href = url;
  a.download = filename;
  a.click();
  URL.revokeObjectURL(url);
}

export function downloadXlsx(filename: string, sheets: { name: string; head: string[]; rows: unknown[][] }[]): void {
  const bytes = buildXlsx(sheets);
  const url = URL.createObjectURL(new Blob([bytes as BlobPart], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' }));
  const a = document.createElement('a');
  a.href = url;
  a.download = filename;
  a.click();
  URL.revokeObjectURL(url);
}
