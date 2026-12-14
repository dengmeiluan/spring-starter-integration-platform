/*
 * 配置原文导出的文件名纯函数（2026-11-20 C4）。
 *
 * 独立 .ts 的理由同 contentSearch.ts：抽屉组件 import 了 antd 组件树，
 * 函数放组件内无法被 node:test 直测（history.ts 同款裁决）。
 * 文件名错了（非法字符被浏览器静默改名/历史版覆盖当前版）是「带走」类动作里
 * 最隐蔽的事故，所以钉单测。
 */
import { normalizeConfigFormat } from './configFormat.ts';
import Papa from 'papaparse';

/** RFC 4180 输出与 Excel 公式保护由同一序列化器处理。 */
export function configRowsToCsv(head: readonly string[], rows: readonly (readonly unknown[])[]): string {
  return Papa.unparse([Array.from(head), ...rows.map((row) => Array.from(row))], {
    newline: '\r\n',
    escapeFormulae: /^[=+\-@\t\r]/,
  });
}

/**
 * 按 format 定下载扩展名：properties→.properties、yaml/yml→.yaml、json→.json、
 * 其它（含空 format）→.txt。大小写不敏感；未知格式不硬猜（.txt 中性安全）。
 */
export function contentDownloadExtension(format: string): string {
  const normalized = normalizeConfigFormat(format);
  if (normalized === 'properties') {
    return '.properties';
  }
  if (normalized === 'yaml' || normalized === 'yml') {
    return '.yaml';
  }
  if (normalized === 'json') {
    return '.json';
  }
  return '.txt';
}

/**
 * 下载文件名：dataId 清洗非法字符（Windows 禁 \ / : * ? " < > |，浏览器对它们
 * 会静默截断/改名）+ format 扩展名；历史版（nid 非空）追加 `.nid-<nid>` 段，
 * 避免连续下载几个历史版互相覆盖——文件名自己说清「这是哪一版」。
 *
 * dataId 通常**已带**与 format 一致的扩展名（app.properties）——再追加会得到
 * `app.properties.properties` 双后缀；仅当 dataId 不以该扩展名结尾时才补。
 */
export function contentDownloadFilename(dataId: string, format: string, nid?: string | null): string {
  const safeDataId = dataId.replace(/[\\/:*?"<>|]/g, '_');
  const base = safeDataId ? safeDataId : 'config';
  const ext = contentDownloadExtension(format);
  const suffix = nid ? `.nid-${nid}` : '';
  if (base.toLowerCase().endsWith(ext)) {
    return `${base}${suffix}`;
  }
  return `${base}${suffix}${ext}`;
}
