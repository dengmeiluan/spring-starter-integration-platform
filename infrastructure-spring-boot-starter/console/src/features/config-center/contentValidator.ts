/**
 * 配置原文的行级体检（2026-11-21 W-CFG，标杆法则 ConfigValidator 移植）。
 *
 * <h3>定位：体检，不是门禁</h3>
 * 抽屉是查看器不是编辑器——校验只读不阻断：结论呈现在行号槽标色 + 问题面板，
 * 不弹窗、不挡任何动作。回答的问题是「这份配置有什么坑」，不是「能不能保存」。
 *
 * <h3>为什么是独立纯函数文件</h3>
 * 抽屉组件 import 了 antd 组件树，函数放组件内无法被 node:test 直测
 * （contentExport.ts / history.ts 同款裁决）。这里的每条判据都对应一类
 * 生产实况事故（重复键静默覆盖、yaml tab 缩进、JSON 尾逗号），值得钉单测。
 *
 * <h3>格式判定与复用</h3>
 * format 归一口径与 contentExport.contentDownloadExtension 一致（大小写/空白归一，
 * yaml 与 yml 同等）；行级「这行是不是键值行」复用 configLineTokenize.classifyConfigLine
 * （该分类器已处理「url 里的冒号不是分隔符」这类边界，不重复造）。
 * text / 未知格式不硬猜，返回空（没有语法就没有体检项）。
 */
import { normalizeConfigFormat } from './configFormat.ts';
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
  // 续行符：上一行以单个 \ 结尾时，本行是上一行值的延续——不按「缺 =」报
  let continuesPrevious = false;
  lines.forEach((line, index) => {
    const lineNo = index + 1;
    if (line.trim() === '') {
      continuesPrevious = false;
      return;
    }
    const token = classifyConfigLine(line);
    if (token.kind === 'comment') {
      continuesPrevious = false;
      return;
    }
    const endsWithContinuation = /[^\\]\\$/.test(line.trimEnd());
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
  // 重复键按层级判（完整层级解析是 yaml 解析器的事，行级体检只抓最常见的事故形态：
  // 同一段落里把同一个键写了两遍）。levels 是「已见键」的层级化栈，每层持有该缩进级
  // 的 seen 表——键指纹由「父路径（栈内层级序列）+ 键名」隐式构成：任何行（含 - 列表项
  // 这类 plain 行）indent 变浅就弹掉更深的层，回到同级再深入会得到全新空层，兄弟子树
  // 的记录互不可见；同一层内连续出现同名键才是真重复（2026-11-21 W-FIX-B 修正：
  // 原先只看「缩进长度 + 键名」，redis/mysql 各有 host 这类兄弟子树同名键被误报）。
  const levels: Array<{ indent: number; seen: Map<string, number> }> = [];
  lines.forEach((line, index) => {
    const lineNo = index + 1;
    if (line.trim() === '' || line.trimStart().startsWith('#')) {
      return;
    }
    const indent = /^[ \t]*/.exec(line)?.[0] ?? '';
    if (indent.includes('\t')) {
      issues.push(
        indent.includes(' ')
          ? {
            level: 'error',
            line: lineNo,
            message: '缩进混用了 tab 和空格',
            hint: '统一成空格——tab 与空格混排时，不同解析器量出的层级不一样',
          }
          : {
            level: 'error',
            line: lineNo,
            message: '缩进用了 tab',
            hint: 'yaml 不允许 tab 缩进，改成空格（一般 2 个一级）',
          },
      );
    }
    // 弹栈对所有非空非注释行生效（不只键值行）：- 列表项换条目时 indent 回到列表级，
    // 上一条目下挂的键层随之作废——不同数组项里的同名键不是重复。
    while (levels.length > 0 && levels[levels.length - 1].indent > indent.length) {
      levels.pop();
    }
    const token = classifyConfigLine(line);
    if (token.kind === 'kv' && token.separator === ':') {
      const key = (token.key ?? '').trim();
      let level = levels[levels.length - 1];
      if (!level || level.indent < indent.length) {
        level = { indent: indent.length, seen: new Map() };
        levels.push(level);
      }
      const firstLine = level.seen.get(key);
      if (firstLine !== undefined) {
        issues.push({
          level: 'warn',
          line: lineNo,
          message: `同级键 ${key} 与第 ${firstLine} 行重复`,
          hint: '多数 yaml 加载器对重复键直接报错，少数静默用后面的覆盖前面的——两种都不该靠运气',
        });
      } else {
        level.seen.set(key, lineNo);
      }
    }
  });
  return sorted(issues);
}

/* ── json ───────────────────────────────────────────────────────────── */

/** 把一行里的 JSON 字符串字面量替换为空串——尾逗号检测在「字符串外」做，避免值里带 `,}` 被误报。 */
function stripJsonStrings(line: string): string {
  return line.replace(/"(?:[^"\\]|\\.)*"/g, '""');
}

function validateJson(raw: string): ContentIssue[] {
  const issues: ContentIssue[] = [];
  const lines = contentLinesOf(raw);
  lines.forEach((line, index) => {
    if (line.trim() === '') {
      return;
    }
    const outside = stripJsonStrings(line);
    if (/,\s*[}\]]/.test(outside)) {
      issues.push({
        level: 'info',
        line: index + 1,
        message: '这一行有尾逗号',
        hint: '严格 JSON 不允许最后一项后面带逗号，删掉即可',
      });
      return;
    }
    // 跨行尾逗号：本行（字符串外）以 , 收尾，下一个非空行是 } 或 ]
    if (/,\s*$/.test(outside.trimEnd())) {
      const next = lines.slice(index + 1).find((candidate) => candidate.trim() !== '');
      if (next && /^[}\]]/.test(next.trim())) {
        issues.push({
          level: 'info',
          line: index + 1,
          message: '这一行有尾逗号',
          hint: '严格 JSON 不允许最后一项后面带逗号，删掉即可',
        });
      }
    }
  });
  try {
    JSON.parse(raw);
  } catch (err) {
    issues.push({
      level: 'error',
      line: jsonErrorLine(err, raw),
      message: `JSON 解析失败：${err instanceof Error ? err.message : String(err)}`,
      hint: '常见原因：尾逗号、键没加双引号、单引号、写了注释。若上面提示了尾逗号，先删它再看',
    });
  }
  return sorted(issues);
}

/**
 * 从 JSON.parse 的报错里抠行号：新版 V8 带 `(line L column C)`，旧版只有
 * `at position N`（数换行符换算），都没有就落第 1 行——行号错了顶多跳到附近，
 * 原因消息始终完整保留。
 */
function jsonErrorLine(err: unknown, raw: string): number {
  const message = err instanceof Error ? err.message : String(err);
  const lineCol = /\(line (\d+) column/i.exec(message);
  if (lineCol) {
    return Math.max(1, Number(lineCol[1]));
  }
  const position = /position (\d+)/i.exec(message);
  if (position) {
    return Math.max(1, raw.slice(0, Number(position[1])).split('\n').length);
  }
  return 1;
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
