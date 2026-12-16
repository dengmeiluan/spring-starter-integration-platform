/** 配置原文格式化与格式归一。所有解析都走 AST，避免把坏草稿伪装成格式化成功。 */
import { parseTree, type Node, type ParseError } from 'jsonc-parser';
import { parseAllDocuments } from 'yaml';

/** 格式化结果：null = 该格式不支持自动格式化（或内容解析失败），调用方不动草稿。 */
export interface FormatOutcome {
  content: string;
  /** 支持格式的说明（界面 toast/按钮 title 用）。 */
  label: string;
}

/**
 * properties 排序：非注释行按 key 字典序（localeCompare），注释/空行附着到
 * **其后第一条数据行**（「# 以下与数据库相关」跟着它注释的第一条走，语义不漂移）。
 */
export function sortProperties(text: string): string {
  type Block = { comment: string[]; key: string; line: string };
  const blocks: Block[] = [];
  let pendingComment: string[] = [];
  const lines = text.split('\n');
  for (let index = 0; index < lines.length;) {
    const rawLine = lines[index];
    const trimmed = rawLine.trim();
    if (trimmed === '' || trimmed.startsWith('#') || trimmed.startsWith('!')) {
      pendingComment.push(rawLine);
      index += 1;
      continue;
    }
    const eq = trimmed.indexOf('=');
    const colon = trimmed.indexOf(':');
    const sep = eq >= 0 ? (colon >= 0 ? Math.min(eq, colon) : eq) : colon;
    const key = sep > 0 ? trimmed.slice(0, sep).trim() : trimmed;
    const valueLines = [rawLine];
    index += 1;
    while (index < lines.length && propertiesContinues(valueLines[valueLines.length - 1])) {
      valueLines.push(lines[index]);
      index += 1;
    }
    blocks.push({ comment: pendingComment, key, line: valueLines.join('\n') });
    pendingComment = [];
  }
  const sorted = [...blocks].sort((left, right) => left.key.localeCompare(right.key));
  const outputLines: string[] = [];
  for (const block of sorted) {
    outputLines.push(...block.comment, block.line);
  }
  // 尾部游离注释（文件末尾的注释块不属于任何数据行）：原样追加，不丢
  outputLines.push(...pendingComment);
  return outputLines.join('\n');
}

/** JSON 美化：2 空格缩进 + key 顺序保持（JSON.stringify 默认保留插入序，不重排）。 */
export function beautifyJson(text: string): string | null {
  const errors: ParseError[] = [];
  const tree = parseTree(text, errors, { disallowComments: true, allowTrailingComma: false });
  if (!tree || errors.length > 0 || findJsonDuplicateKeys(tree).length > 0) {
    return null;
  }
  try {
    return `${JSON.stringify(JSON.parse(text), null, 2)}\n`;
  } catch {
    return null;
  }
}

/**
 * 按格式格式化：format 取 dataId 扩展名或服务端 format 字段（大小写不敏感）。
 * 返回 null = 不支持/解析失败，**绝不返回原样内容冒充格式化成功**（那样按钮成了死键，
 * 用户以为排过序，实际没动——比不支持更糟）。
 */
/** 配置格式归一（trim + 小写，null/undefined → 空串）——全部格式判定/分流的唯一入口。
 *  此前 9 处各写 `(format ?? '').trim().toLowerCase()`，大小写或空格口径漂移即分流错档。 */
export const normalizeConfigFormat = (format: string | null | undefined): string =>
  (format ?? '').trim().toLowerCase();

export function formatConfigContent(content: string, format: string): FormatOutcome | null {
  const normalized = normalizeConfigFormat(format);
  if (normalized === 'properties') {
    return { content: sortProperties(content), label: 'properties 已按 key 排序' };
  }
  if (normalized === 'json') {
    const beautified = beautifyJson(content);
    return beautified === null ? null : { content: beautified, label: 'JSON 已美化（2 空格缩进）' };
  }
  if (normalized === 'yaml' || normalized === 'yml') {
    const documents = parseAllDocuments(content, { version: '1.2', uniqueKeys: true, prettyErrors: false, merge: true });
    if (documents.some((document) => document.errors.length > 0 || document.warnings.length > 0)) {
      return null;
    }
    const formatted = documents.map((document, index) => {
      const rendered = document.toString({ indent: 2 });
      return index === 0 ? rendered : rendered.replace(/^---\s*\n/, '');
    }).join('---\n');
    return { content: formatted.endsWith('\n') ? formatted : `${formatted}\n`, label: 'YAML 已按 AST 格式化' };
  }
  return null;
}

/** 该格式是否支持自动格式化（按钮 disabled 判据；与 formatConfigContent 的支持矩阵同源）。 */
export function isFormatSupported(format: string): boolean {
  const normalized = normalizeConfigFormat(format);
  return normalized === 'properties' || normalized === 'json' || normalized === 'yaml' || normalized === 'yml';
}

/** Properties 续行只在行尾连续反斜杠为奇数时成立。 */
export function propertiesContinues(line: string): boolean {
  const trimmed = line.replace(/\r$/, '').replace(/[ \t]+$/, '');
  let count = 0;
  for (let index = trimmed.length - 1; index >= 0 && trimmed[index] === '\\'; index -= 1) count += 1;
  return count % 2 === 1;
}

export interface JsonDuplicateKey {
  key: string;
  offset: number;
  firstOffset: number;
}

/** jsonc-parser 的属性节点保留解码后的 key，按每个 object 独立判重。 */
export function findJsonDuplicateKeys(root: Node | undefined): JsonDuplicateKey[] {
  const duplicates: JsonDuplicateKey[] = [];
  const visit = (node: Node | undefined) => {
    if (!node) return;
    if (node.type === 'object') {
      const seen = new Map<string, number>();
      for (const property of node.children ?? []) {
        const keyNode = property.children?.[0];
        const key = String(keyNode?.value ?? '');
        const firstOffset = seen.get(key);
        if (firstOffset !== undefined) {
          duplicates.push({ key, offset: keyNode?.offset ?? property.offset, firstOffset });
        } else {
          seen.set(key, keyNode?.offset ?? property.offset);
        }
        visit(property.children?.[1]);
      }
      return;
    }
    for (const child of node.children ?? []) visit(child);
  };
  visit(root);
  return duplicates;
}
