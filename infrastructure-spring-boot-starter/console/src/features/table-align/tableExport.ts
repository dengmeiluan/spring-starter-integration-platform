/* 可见列导出，CSV 使用 RFC 4180，XLSX 在导出时加载压缩写入器。 */

import Papa from 'papaparse';
import { buildXlsx } from '../../utils/table-core/xlsx.ts';

export function csvCell(v: unknown): string {
  return Papa.unparse([[String(v ?? '')]], { quotes: true, escapeFormulae: true });
}

export function toCsv(head: string[], rows: unknown[][]): string {
  return Papa.unparse([head, ...rows.map((row) => row.map((value) => String(value ?? '')))], {
    quotes: true,
    newline: '\r\n',
    escapeFormulae: true,
  });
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

/**
 * 把 Blob 落成文件下载（2026-12-02 收编）：此前 downloadText/downloadXlsx/DBX 配置/
 * DDL 四处各写一套 anchor 落盘，撤销时机各不相同——立即 revoke 在慢内核下会把
 * 未写完的下载取消。统一纪律：离屏 anchor 插文档再点；**撤销延后 30s**（对象 URL
 * 泄漏 30s 可接受，掐掉下载不可接受）。所有文件下载都经这里，不许再手搓 anchor。
 */
export function saveBlob(filename: string, blob: Blob): void {
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = filename;
  // 离屏 anchor 也要插进文档再点：部分浏览器对「不在文档里」的 anchor 会忽略 click。
  a.style.display = 'none';
  document.body.appendChild(a);
  a.click();
  a.remove();
  window.setTimeout(() => URL.revokeObjectURL(url), 30_000);
}

/** 触发浏览器下载文本（BOM 只给 CSV 类——JSON 前置 BOM 破坏 parse） */
export function downloadText(filename: string, content: string, mime: string, opts?: { bom?: boolean }): void {
  saveBlob(filename, new Blob([opts?.bom ? '\ufeff' + content : content], { type: mime }));
}

export async function downloadXlsx(filename: string, sheets: { name: string; head: string[]; rows: unknown[][] }[]): Promise<void> {
  const bytes = await buildXlsx(sheets);
  saveBlob(filename, new Blob([bytes as BlobPart], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' }));
}
