/** 配置体检的统一来源，阅读器展示问题，写路径用 error 级结论阻断发布。 */
import { createScanner, parseTree, printParseErrorCode, type ParseError } from 'jsonc-parser';
import { isScalar, LineCounter, parseAllDocuments } from 'yaml';
import { findJsonDuplicateKeys, normalizeConfigFormat, propertiesContinues } from './configFormat.ts';
import { consolePrefsStorage } from '../../store/consolePrefs.ts';

import { classifyConfigLine } from './configLineTokenize.ts';

export type ContentIssueLevel = 'error' | 'warn' | 'info';

export interface ContentIssue {
  level: ContentIssueLevel;
  /** 1-based 行号，与问题面板展示、行号槽跳转同一口径。 */
  line: number;
  message: string;
  /** 可执行修法（「删掉行尾空格」这种能直接照做的，不是「请检查配置」）。 */
  hint?: string;
}

const LEVEL_ORDER: Record<ContentIssueLevel, number> = { error: 0, warn: 1, info: 2 };

/** 按 format 分流。格式未知/内容为空：没有语法就没有体检项，返回空。 */
export function validateConfigContent(content: string, format: string): ContentIssue[] {
  if (!content) {
    return [];
  }
  const normalized = normalizeConfigFormat(format);
  if (normalized === 'json') {
    return validateJson(content);
  }
  if (normalized === 'yaml' || normalized === 'yml') {
    return validateYaml(content);
  }
  if (normalized === 'properties') {
    return validateProperties(content);
  }
  return [];
}

/** 输出前统一排序：行号升序，同行 error 在前（读者从上往下看，重的先见）。 */
function sorted(issues: ContentIssue[]): ContentIssue[] {
  return issues.sort((a, b) => (a.line - b.line) || (LEVEL_ORDER[a.level] - LEVEL_ORDER[b.level]));
}

/** 非注释、非空行的行集合（CRLF 行尾的 \r 先剥掉，判据不受其干扰）。 */
function contentLinesOf(raw: string): string[] {
  return raw.split('\n').map((line) => line.replace(/\r$/, ''));
}

/* ── properties ─────────────────────────────────────────────────────── */

function validateProperties(raw: string): ContentIssue[] {
  const issues: ContentIssue[] = [];
  const lines = contentLinesOf(raw);
  const seenKeys = new Map<string, number>();
  let continuesPrevious = false;
  lines.forEach((line, index) => {
    const lineNo = index + 1;
    const endsWithContinuation = propertiesContinues(line);
    if (continuesPrevious) {
      continuesPrevious = endsWithContinuation;
      return;
    }
    if (line.trim() === '') {
      continuesPrevious = false;
      return;
    }
    const token = classifyConfigLine(line);
    if (token.kind === 'comment') {
      continuesPrevious = false;
      return;
    }
    if (!continuesPrevious && /[ \t]+$/.test(line) && !endsWithContinuation) {
      issues.push({
        level: 'info',
        line: lineNo,
        message: '行尾有多余空白',
        hint: 'properties 会把行尾空格原样存进值里——两行看着一样却对不上时，先查这里',
      });
    }
    if (token.kind === 'kv') {
      const key = (token.key ?? '').trim();
      if (/[^\x20-\x7E]/.test(key)) {
        issues.push({
          level: 'warn',
          line: lineNo,
          message: '键名含非 ASCII 字符',
          hint: '部分加载器和脚本按 ASCII 处理键名，中文键在编码转换时容易读不到，建议只用 ASCII',
        });
      }
      const firstLine = seenKeys.get(key);
      if (firstLine !== undefined) {
        issues.push({
          level: 'warn',
          line: lineNo,
          message: `键 ${key} 与第 ${firstLine} 行重复`,
          hint: 'properties 后出现的会覆盖先出现的——确认是有意覆盖，还是该改名',
        });
      } else {
        seenKeys.set(key, lineNo);
      }
      const value = token.value ?? '';
      if (/:\s|:\/\//.test(value)) {
        issues.push({
          level: 'info',
          line: lineNo,
          message: '值里含冒号',
          hint: 'properties 里合法；迁去 yaml 时要给整个值加引号，否则在第一个「冒号+空格」处会被截断',
        });
      }
    } else if (!continuesPrevious) {
      issues.push({
        level: 'error',
        line: lineNo,
        message: '这一行没有 = 分隔符',
        hint: 'properties 的键值行形如 key=value。如果这是想换行的长值，检查上一行末尾的续行符 \\ 是不是丢了',
      });
    }
    continuesPrevious = endsWithContinuation;
  });
  return sorted(issues);
}

/* ── yaml ───────────────────────────────────────────────────────────── */

function validateYaml(raw: string): ContentIssue[] {
  const issues: ContentIssue[] = [];
  const lines = contentLinesOf(raw);
  const tabIndentLines = new Set<number>();
  lines.forEach((line, index) => {
    const indentation = /^[ \t]*/.exec(line)?.[0] ?? '';
    if (!indentation.includes('\t')) return;
    const mixed = indentation.includes(' ');
    tabIndentLines.add(index + 1);
    issues.push({
      level: 'error',
      line: index + 1,
      message: mixed ? '缩进混用了 tab 和空格' : '缩进用了 tab',
      hint: mixed
        ? '统一成空格——tab 与空格混排时，不同解析器量出的层级不一样'
        : 'yaml 不允许 tab 缩进，改成空格（一般 2 个一级）',
    });
  });
  const lineCounter = new LineCounter();
  const documents = parseAllDocuments(raw, {
    version: '1.2', uniqueKeys: true, lineCounter, prettyErrors: false, merge: true,
  });
  for (const document of documents) {
    const seenErrors = new Set<string>();
    const parserErrors = [...document.errors, ...document.warnings];
    for (const error of parserErrors) {
      const line = lineCounter.linePos(error.pos[0]).line;
      if ([line - 1, line, line + 1].some((tabLine) => tabIndentLines.has(tabLine))) continue;
      const duplicate = error.code === 'DUPLICATE_KEY';
      const dedupe = `${line}:${error.code}`;
      if (seenErrors.has(dedupe)) continue;
      seenErrors.add(dedupe);
      const duplicateDetails = duplicate ? yamlDuplicateDetails(raw, error.pos[0]) : null;
      issues.push({
        level: error.name === 'YAMLWarning' ? 'warn' : 'error',
        line,
        message: duplicateDetails
          ? `同级键 ${duplicateDetails.key} 与第 ${duplicateDetails.firstLine} 行重复`
          : `YAML ${duplicate ? '重复键' : '解析失败'}（${error.code}）：${error.message}`,
        hint: duplicate
          ? '删除同一映射中的重复键，或为它们使用不同键名'
          : '按标记位置修正引号、括号、冒号后的空格或缩进，缩进统一使用空格',
      });
    }
    // a:b 是 YAML 1.2 的合法纯量。Spring 配置文档需要键值内容，在这里明确拦截根纯量。
    if (document.errors.length === 0 && isScalar(document.contents) && document.contents.value !== null) {
      issues.push({
        level: 'error',
        line: lineCounter.linePos(document.contents.range?.[0] ?? 0).line,
        message: 'Spring Boot YAML 配置文档需要键值映射，当前文档被解析为单个值',
        hint: '键值写作 key: value，冒号后增加空格；多环境文档使用独立的 --- 分隔行',
      });
    }
  }
  return sorted(issues);
}

/* ── json ───────────────────────────────────────────────────────────── */

function validateJson(raw: string): ContentIssue[] {
  const issues: ContentIssue[] = [];
  const errors: ParseError[] = [];
  const root = parseTree(raw, errors, { disallowComments: true, allowTrailingComma: false });
  const lineCounter = new LineCounter();
  lineCounter.addNewLine(0);
  for (const match of raw.matchAll(/\n/g)) {
    lineCounter.addNewLine(match.index + 1);
  }
  const seenParserOffsets = new Set<number>();
  for (const error of errors) {
    if (seenParserOffsets.has(error.offset)) continue;
    seenParserOffsets.add(error.offset);
    issues.push({
      level: 'error',
      line: lineCounter.linePos(error.offset).line,
      message: `JSON 解析失败（${printParseErrorCode(error.error)}，position ${error.offset}）`,
      hint: '使用双引号包裹键和字符串，补齐分隔符与括号，删除注释和尾逗号',
    });
  }
  for (const duplicate of findJsonDuplicateKeys(root)) {
    issues.push({
      level: 'error',
      line: lineCounter.linePos(duplicate.offset).line,
      message: `JSON 键 ${duplicate.key} 与第 ${lineCounter.linePos(duplicate.firstOffset).line} 行重复`,
      hint: '每个 JSON 对象内的键名保持唯一，删除重复定义或修改键名',
    });
  }
  const scanner = createScanner(raw, true);
  let previous = -1;
  let commaLine = 1;
  for (let token = scanner.scan(); token !== 17; token = scanner.scan()) {
    if (previous === 5 && (token === 2 || token === 4)) {
      issues.push({ level: 'info', line: commaLine, message: '这一行有尾逗号', hint: '删除最后一项后面的逗号' });
    }
    if (token === 5) commaLine = scanner.getTokenStartLine() + 1;
    previous = token;
  }
  return sorted(issues);
}

function yamlDuplicateDetails(raw: string, offset: number): { key: string; firstLine: number } | null {
  const lines = contentLinesOf(raw);
  let remaining = offset;
  let secondLine = 1;
  for (let index = 0; index < lines.length; index += 1) {
    const length = lines[index].length + 1;
    if (remaining < length) { secondLine = index + 1; break; }
    remaining -= length;
  }
  const current = lines[secondLine - 1] ?? '';
  const match = /^(\s*)([^:#][^:]*):(?:\s|$)/.exec(current);
  if (!match) return null;
  const indent = match[1].length;
  const key = match[2].trim();
  let firstLine = 0;
  for (let index = secondLine - 2; index >= 0; index -= 1) {
    if (/^\s*---\s*$/.test(lines[index])) break;
    const candidate = new RegExp(`^\\s{${indent}}${escapeRegExp(key)}:(?:\\s|$)`).test(lines[index]);
    if (candidate) { firstLine = index + 1; break; }
  }
  return firstLine > 0 ? { key, firstLine } : null;
}

function escapeRegExp(value: string): string {
  return value.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
}

/* ── 校验开关偏好（与 railCollapsed 同款 '1'/'0' 载荷） ─────────────── */

const VALIDATE_PREF_KEY = 'infra.config.contentValidate.v1';

export function readValidatePref(): boolean {
  try {
    return consolePrefsStorage.getItem(VALIDATE_PREF_KEY) === '1';
  } catch {
    // localStorage 被禁用（隐私模式/配额满）：当作默认关，不影响查看
    return false;
  }
}

export function persistValidatePref(open: boolean): void {
  try {
    consolePrefsStorage.setItem(VALIDATE_PREF_KEY, open ? '1' : '0');
  } catch {
    // 写不进只影响「下次还记得」，不影响本次查看
  }
}
