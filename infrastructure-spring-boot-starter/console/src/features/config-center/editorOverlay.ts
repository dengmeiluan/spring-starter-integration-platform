import type { CSSProperties } from 'react';
import { classifyConfigLine, configValueKind, jsonLineTokens } from './configLineTokenize.ts';

/**
 * 配置编辑抽屉 overlay 语法高亮的**纯函数层**（2026-11-22）：行分词模型 + 共享几何样式。
 *
 * <h3>为什么单独一个 .ts（不在 EditorHighlightOverlay.tsx 里）</h3>
 * node:test 无 JSX 转译环境（noticeReducer 抽出 noticeHost.ts 同款裁决），分词/几何
 * 是「输入→输出」的判据层，单测要直测；组件文件只留渲染与滚动同步。
 *
 * <h3>分词复用不复制</h3>
 * 查看抽屉（ConfigContentDrawer）已有完整分词：classifyConfigLine（注释/kv 三分类）+
 * configValueKind（值三态）+ jsonLineTokens（JSON 四态）。本层逐字复用同一批纯函数
 * （判据单源），只另建渲染侧的 cce-* 颜色类——查看器的 .cc-key 一族锁在
 * .config-center-content 作用域、.infra-ddl-token-keyword 带 font-weight:600 会变字宽
 * （overlay 与 textarea 差 1px 就是错位），因此颜色值同源（同一批 CSS 变量）、类名单独建
 * （config-center.css 尾段）。
 */

/** 编辑器行高（px）：textarea / 行号槽 / overlay 垫底层三层共用同一值钉死对齐（不读 computedStyle）。 */
export const EDITOR_LINE_HEIGHT = 20;

/** 超过此行数关闭 overlay 分色（只留纯文本行 + 问题行背景）；编辑手感优先（每键全量重分词）。 */
export const EDITOR_OVERLAY_MAX_LINES = 2000;

/** 编辑器内边距（textarea 与 overlay 共用；overlay 右 padding 会按滚动条宽动态加补）。 */
const EDITOR_PADDING_Y = 8;
export const EDITOR_PADDING_X = 12;

/**
 * textarea 与 overlay pre 的共享几何样式（两侧**必须**同源生成——任何一侧单独手写
 * font/padding/white-space 都会漂移成错位）。软换行两态同步切换：pre-wrap+break-word ↔
 * pre+normal（Chrome textarea UA 默认即 break-word，显式化消除浏览器差异）。
 */
export function editorSharedGeometry(wrap: boolean): CSSProperties {
  return {
    margin: 0,
    border: 0,
    padding: `${EDITOR_PADDING_Y}px ${EDITOR_PADDING_X}px`,
    fontFamily: 'var(--qh-mono)',
    fontSize: 12,
    lineHeight: `${EDITOR_LINE_HEIGHT}px`,
    letterSpacing: 'normal',
    tabSize: 8,
    boxSizing: 'border-box',
    whiteSpace: wrap ? 'pre-wrap' : 'pre',
    overflowWrap: wrap ? 'break-word' : 'normal',
  };
}

/*
 * overlay 行的分色档（tone → CSS 类 cce-<tone>，颜色在 config-center.css 尾段）。
 * 与查看器同源对照：comment=--infra-text-tertiary、key=--qh-text、eq=--infra-text-tertiary、
 * 值三态 string=--qh-primary / boolean=--infra-code-type / number=--infra-code-string、
 * JSON 四态 identifier=--qh-info / string=--qh-code-string / number=--qh-warning /
 * keyword=--qh-primary——同一批变量，去掉查看器侧会变字宽的 font-weight。
 */
export type EditorTone =
  | 'plain'
  | 'comment'
  | 'key'
  | 'eq'
  | 'val-string'
  | 'val-boolean'
  | 'val-number'
  | 'json-identifier'
  | 'json-string'
  | 'json-number'
  | 'json-keyword';

export interface EditorSegment {
  text: string;
  tone: EditorTone;
}

export interface EditorDraftModel {
  /** 行数（= draft.split('\n').length，textarea 的可视行口径）。 */
  lineCount: number;
  /** 超限降级：true 时不分色（lines=null），渲染层只画纯文本行 + 问题行背景。 */
  degraded: boolean;
  /** 每行的分色段（段文本按顺序拼接 === 该行原文——内容一致性由单测钉死）。 */
  lines: EditorSegment[][] | null;
}

/**
 * 把整份草稿按行分词成分色段（纯函数，每键重算一次；分词器全部复用查看侧同一批函数）。
 * format=json 整文件走 JSON 四态分词（与查看器 renderJsonLine 同语义：逐行调用安全，
 * 合法 JSON 的字符串里换行必转义）；其余格式走 classifyConfigLine 行级三分类 + 值三态。
 */
export function tokenizeEditorDraft(draft: string, format: string): EditorDraftModel {
  const rawLines = draft.split('\n');
  if (rawLines.length > EDITOR_OVERLAY_MAX_LINES) {
    return { lineCount: rawLines.length, degraded: true, lines: null };
  }
  const isJson = (format ?? '').trim().toLowerCase() === 'json';
  const lines = rawLines.map((line) => {
    if (isJson) {
      return jsonLineTokens(line).map((token) => ({
        text: token.text,
        tone: (token.kind === 'plain' ? 'plain' : `json-${token.kind}`) as EditorTone,
      }));
    }
    const token = classifyConfigLine(line);
    if (token.kind === 'comment') {
      return [{ text: line, tone: 'comment' as const }];
    }
    if (token.kind === 'kv') {
      const valueKind = configValueKind(token.value ?? '');
      return [
        { text: token.key ?? '', tone: 'key' as const },
        { text: token.separator ?? '', tone: 'eq' as const },
        { text: token.value ?? '', tone: (valueKind === 'string' ? 'val-string' : `val-${valueKind}`) as EditorTone },
      ];
    }
    return [{ text: line, tone: 'plain' as const }];
  });
  return { lineCount: rawLines.length, degraded: false, lines };
}
