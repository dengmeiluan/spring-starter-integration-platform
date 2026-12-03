/*
 * 配置内容格式化纯函数（2026-11-21 写侧闭环：编辑器基础编辑力）。
 *
 * 为什么独立 .ts：判据要能被 node:test 直测（contentValidator/configPublishFlow 同款
 * 裁决——组件 import 链碰 antd 就测不了）。格式化**改写用户草稿**，写错一行等于
 * 静默改配置，必须钉住。
 *
 * 支持矩阵（如实声明，不硬凑）：
 *   · properties：按 key 字典序排序（注释行保持原位语义：跟随其后第一条数据行）；
 *   · json：JSON.parse → JSON.stringify(2) 美化；解析失败返回 null（不动草稿）；
 *   · yaml / 其它：不支持自动格式化——yaml 的缩进语义机器重排极易破坏锚点/合并键，
 *     如实返回 null，界面给「不自动格式化」的诚实文案。
 */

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
  for (const rawLine of text.split('\n')) {
    const trimmed = rawLine.trim();
    if (trimmed === '' || trimmed.startsWith('#') || trimmed.startsWith('!')) {
      pendingComment.push(rawLine);
      continue;
    }
    const eq = trimmed.indexOf('=');
    const colon = trimmed.indexOf(':');
    const sep = eq >= 0 ? (colon >= 0 ? Math.min(eq, colon) : eq) : colon;
    const key = sep > 0 ? trimmed.slice(0, sep).trim() : trimmed;
    blocks.push({ comment: pendingComment, key, line: rawLine });
    pendingComment = [];
  }
  const sorted = [...blocks].sort((left, right) => left.key.localeCompare(right.key));
  const lines: string[] = [];
  for (const block of sorted) {
    lines.push(...block.comment, block.line);
  }
  // 尾部游离注释（文件末尾的注释块不属于任何数据行）：原样追加，不丢
  lines.push(...pendingComment);
  return lines.join('\n');
}

/** JSON 美化：2 空格缩进 + key 顺序保持（JSON.stringify 默认保留插入序，不重排）。 */
export function beautifyJson(text: string): string | null {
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
  return null;
}

/** 该格式是否支持自动格式化（按钮 disabled 判据；与 formatConfigContent 的支持矩阵同源）。 */
export function isFormatSupported(format: string): boolean {
  const normalized = normalizeConfigFormat(format);
  return normalized === 'properties' || normalized === 'json';
}
