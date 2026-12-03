import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import type { RefObject } from 'react';
// 带 .ts 后缀：node --test 直跑本模块（无打包器解析），tsconfig 已开 allowImportingTsExtensions
import { clampCursor, nextCursor, prevCursor } from '../utils/table-core/hitCursor.ts';

/**
 * 表内查找（R5，对标 es console 法则 15/16：Ctrl+F 表内查找 + 命中游标——
 * 思路参照其 useGridSearch/useHitNav，React 栈自写）。
 *
 * 与页面既有「结果内查找」（searchOpen 体系，过滤模式）互补：本 hook 是
 * **游标模式**——不过滤数据源，命中行原地高亮（find-hit / find-hit-current），
 * Ctrl+F 捕获级接管（preventDefault + stopPropagation，阻断页面 window 级
 * 旧 Ctrl+F 监听，防双条同开）。
 *
 * 游标语义复用 utils/table-core/hitCursor（1-based、回绕、收缩钳位），
 * 此处 re-export 供复用方/契约测试单点引用。
 */
export { clampCursor, nextCursor, prevCursor };

/** 千分位归一：`1,234` → `1234`（逗号后不足三位不算千分位，`1,23` 保持原样）。 */
function stripThousands(text: string): string {
  return text.replace(/(\d),(?=\d{3}(?!\d))/g, '$1');
}

/** 日期分隔符归一：`2024/01/15` ≡ `2024-01-15` ≡ `2024.01.15`。 */
function normalizeDateSeps(text: string): string {
  return text.replace(/(\d{4})[./-](\d{1,2})[./-](\d{1,2})/g, '$1-$2-$3');
}

/**
 * 三遍归一匹配（大小写不敏感为公共底座，es splitMark 口径）：
 * ① 原样 includes；② 数值归一（去千分位逗号）；③ 日期分隔符归一。
 * 任一遍命中即命中——用户从别处复制「1,234 ms」「2024/01/15」都能落。
 */
export function normalizeTableMatch(text: string, query: string): boolean {
  const q = query.trim().toLowerCase();
  if (!q) return false;
  const base = text.toLowerCase();
  if (base.includes(q)) return true;
  if (stripThousands(base).includes(stripThousands(q))) return true;
  return normalizeDateSeps(base).includes(normalizeDateSeps(q));
}

export interface UseTableFindOptions<T> {
  /** 当前渲染集——所见即所搜（筛选/窗口化后的集）。 */
  rows: T[];
  rowKey: (row: T) => string;
  /** 行的可搜文本（各列拼接）。 */
  cellText: (row: T) => string;
  /** 表格滚动容器（命中行 scrollIntoView 的查找范围）。 */
  containerRef: RefObject<HTMLElement | null>;
  /** 表格可见且页面非弹层态才接管 Ctrl+F。 */
  enabled: boolean;
  /**
   * R29（2026-11-19）：命中行不在 DOM（窗口化表渲染窗外）时回调——hook 只报
   * 「游标出窗」，怎么按行高滑窗是页面的事（行高/窗口机制 hook 不知情）。
   * 不传则保持旧行为（scrollIntoView 落空即静默，非窗口化表无感）。
   */
  onCursorOutOfView?: (rowIndex: number) => void;
}

/**
 * R29（2026-11-19）窗口化协议行属性：页面在行元素上挂 data-find-row=rows 序
 * （antd Table 经 onRow 顺手带上），hook 侧据此判定「页面接入了本协议」——
 * 命中行查不到且协议在场才是「窗外」，否则可能是行定位机制缺失，不上报。
 */
export function hitRowDataAttr(rowIndex: number): { 'data-find-row': string } {
  return { 'data-find-row': String(rowIndex) };
}

/** 按键目标是否处于输入态（输入框/文本域/下拉/可编辑区）——输入态让出 Ctrl+F。 */
function isTypingTarget(target: EventTarget | null): boolean {
  const el = target as HTMLElement | null;
  if (!el || typeof el.tagName !== 'string') return false;
  const tag = el.tagName.toLowerCase();
  return tag === 'input' || tag === 'textarea' || tag === 'select' || el.isContentEditable;
}

function cssEscape(value: string): string {
  return typeof CSS !== 'undefined' && typeof CSS.escape === 'function'
    ? CSS.escape(value)
    : value.replace(/["\\]/g, '\\$&');
}

export function useTableFind<T>(opts: UseTableFindOptions<T>) {
  const { rows, enabled } = opts;
  // opts 整体走 ref：cellText/rowKey 每渲染新引用不应让命中集 memo 失效重扫
  const optsRef = useRef(opts);
  optsRef.current = opts;

  const [findOpen, setFindOpen] = useState(false);
  const [findQuery, setFindQuery] = useState('');
  const [appliedQuery, setAppliedQuery] = useState('');
  /** 1-based，0=无命中/未导航。 */
  const [hitIndex, setHitIndex] = useState(0);
  const findInputRef = useRef<HTMLInputElement | null>(null);

  // 查询 150ms 防抖（es useGridSearch debounceMs 口径）；空查询清命中不开搜
  useEffect(() => {
    if (!findOpen) return;
    const timer = setTimeout(() => setAppliedQuery(findQuery), 150);
    return () => clearTimeout(timer);
  }, [findQuery, findOpen]);

  const hits = useMemo<number[]>(() => {
    const query = appliedQuery.trim();
    if (!query) return [];
    const { cellText } = optsRef.current;
    const matched: number[] = [];
    rows.forEach((row, index) => {
      if (normalizeTableMatch(cellText(row), query)) matched.push(index);
    });
    return matched;
    // optsRef 可变引用不进依赖（见上）；行集/查询变才重扫
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [rows, appliedQuery]);

  const hitCount = findOpen && appliedQuery.trim() ? hits.length : 0;

  // 命中集收缩时钳位，保住「还在看的那条」
  useEffect(() => {
    setHitIndex((current) => clampCursor(current, hitCount));
  }, [hitCount]);

  // 当前命中行滚到视口中央（antd 行有 data-row-key，按 rowKey 定位）；
  // R29（2026-11-19）：行不在 DOM（窗口化表渲染窗外）→ 交 onCursorOutOfView 由
  // 页面按行高滑窗。双路定位：antd data-row-key 优先，窗口化协议 data-find-row 次之。
  useEffect(() => {
    if (!hitCount || hitIndex < 1) return;
    const hitRowIdx = hits[hitIndex - 1];
    const row = rows[hitRowIdx];
    if (!row) return;
    const { rowKey, onCursorOutOfView } = optsRef.current;
    const container = optsRef.current.containerRef.current;
    const key = rowKey(row);
    // 行元素：antd 行(td/tr) 与自定义 div 行共用「data-find-row=行号」协议
    // （2026-12-01：配置中心等自绘行不是 tr，用属性选择器而非标签限定）。
    const rowEl = container?.querySelector<HTMLElement>(`tr[data-row-key="${cssEscape(key)}"]`)
      ?? container?.querySelector<HTMLElement>(`[data-find-row="${hitRowIdx}"]`);
    if (rowEl) {
      rowEl.scrollIntoView({ block: 'center' });
      return;
    }
    // 回调门槛：页面挂过 data-find-row（hitRowDataAttr 协议在场）才说明行不在 DOM
    // 是「窗外」而非「行定位机制缺失」；不传回调时保持旧有静默落空（向后兼容）
    if (onCursorOutOfView && document.querySelector('[data-find-row]')) {
      onCursorOutOfView(hitRowIdx);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [hitIndex, hitCount]);

  const close = useCallback(() => {
    setFindOpen(false);
    setFindQuery('');
    setAppliedQuery('');
    setHitIndex(0);
  }, []);

  const next = useCallback(() => {
    setHitIndex((current) => nextCursor(current, hitCount));
  }, [hitCount]);
  const prev = useCallback(() => {
    // 0=未导航：从 1 起步回绕（prevCursor(1,count)=count），与页面旧游标口径一致
    setHitIndex((current) => prevCursor(Math.max(current, 1), hitCount));
  }, [hitCount]);

  // 开条即聚焦；表格失能（不可见/弹层）时收起查找条
  useEffect(() => {
    if (findOpen) findInputRef.current?.focus();
  }, [findOpen]);
  useEffect(() => {
    if (!enabled && findOpen) close();
  }, [enabled, findOpen, close]);

  // document 捕获级接管：Ctrl/⌘+F 抢在浏览器原生查找与页面 window 级监听之前
  useEffect(() => {
    const onKeyDown = (event: KeyboardEvent) => {
      if ((event.ctrlKey || event.metaKey) && (event.key === 'f' || event.key === 'F')) {
        if (!optsRef.current.enabled || event.defaultPrevented) return;
        if (isTypingTarget(event.target)) return;
        // 容器不可见让出（KeepAlive 双页同 document：hidden 页 display:none，offsetParent 为 null）
        const container = optsRef.current.containerRef.current;
        if (!container || container.offsetParent === null) return;
        event.preventDefault();
        // 接管语义：阻断页面 window 级 Ctrl+F 旧监听（否则新旧两条查找条同时打开）
        event.stopPropagation();
        setFindOpen(true);
        return;
      }
      if (event.key === 'Escape' && findOpen) {
        event.preventDefault();
        event.stopPropagation();
        close();
      }
    };
    document.addEventListener('keydown', onKeyDown, true);
    return () => document.removeEventListener('keydown', onKeyDown, true);
  }, [findOpen, close]);

  /** 行高亮类：命中行 'hit'，当前命中 'hit-current'，否则 null。 */
  const rowState = useCallback((idx: number): 'hit-current' | 'hit' | null => {
    if (!hitCount) return null;
    if (idx === hits[hitIndex - 1]) return 'hit-current';
    return hits.includes(idx) ? 'hit' : null;
  }, [hitCount, hits, hitIndex]);

  return { findOpen, findQuery, setFindQuery, hitIndex, hitCount, next, prev, close, rowState, findInputRef };
}
