import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import type { RefObject } from 'react';
import { clampCursor, nextCursor, prevCursor } from '../../utils/table-core/hitCursor.ts';

/**
 * 表格检索单源（2026-12-07 表格架构重构）。
 *
 * <p>此前同一张表上并存三到四套「在表里找东西」：① useTableFind 高亮游标（引擎内置）；
 * ② searchCore + useSearchDebounce + useHitNavigation 过滤模式（连接/资源两页各接一份，
 * 与 ① 同时挂出两条查找条）；③ useLocalTableFilter + InlineSearch（抽屉子表）；
 * ④ 页面 InlineSearch 过滤 + 引擎默认查找。用户看到的是：同一个 Ctrl+F 在不同表里
 * 打开不同的条、有的过滤有的高亮、有的有计数有的没有。</p>
 *
 * <p>现在只有这一份：一个查询词 + 一个「只看命中行」开关。</p>
 * <ul>
 *   <li>开（默认）= 过滤：表体只剩命中行，分页回到第 1 页；</li>
 *   <li>关 = 高亮：全部行保留，命中行着色，游标 n/m 上下跳并滚动定位（窗口化表由
 *       {@code onCursorOutOfView} 交引擎按行高滑窗）。</li>
 * </ul>
 * 匹配口径：大小写不敏感 + 千分位归一 + 日期分隔符归一（从别处复制「1,234」「2024/01/15」都能落）。
 */

/** 千分位归一：`1,234` → `1234`（逗号后不足三位不算千分位）。 */
function stripThousands(text: string): string {
  return text.replace(/(\d),(?=\d{3}(?!\d))/g, '$1');
}

/** 日期分隔符归一：`2024/01/15` ≡ `2024-01-15` ≡ `2024.01.15`。 */
function normalizeDateSeps(text: string): string {
  return text.replace(/(\d{4})[./-](\d{1,2})[./-](\d{1,2})/g, '$1-$2-$3');
}

/** 三遍归一匹配（原样 / 去千分位 / 日期分隔符），任一遍命中即命中。 */
export function normalizeTableMatch(text: string, query: string): boolean {
  const q = query.trim().toLowerCase();
  if (!q) return false;
  const base = text.toLowerCase();
  if (base.includes(q)) return true;
  if (stripThousands(base).includes(stripThousands(q))) return true;
  return normalizeDateSeps(base).includes(normalizeDateSeps(q));
}

/** 按键目标是否处于输入态（输入框/文本域/下拉/可编辑区）——输入态让出 Ctrl+F。 */
function isTypingTarget(target: EventTarget | null): boolean {
  const el = target as HTMLElement | null;
  if (!el || typeof el.tagName !== 'string') return false;
  const tag = el.tagName.toLowerCase();
  return tag === 'input' || tag === 'textarea' || tag === 'select' || el.isContentEditable;
}

export interface UseTableSearchOptions<Row> {
  rows: Row[];
  rowKeyOf: (row: Row, index: number) => string;
  textOf: (row: Row) => string;
  containerRef: RefObject<HTMLElement | null>;
  /** 检索能力总开关（false：Ctrl+F 不接管，条不出现）。 */
  enabled: boolean;
  /** 常驻：查找条一直显示（大表的筛选框）；否则 Ctrl+F 唤起、Esc 收起。 */
  pinned: boolean;
  /** 「只看命中行」默认值。 */
  defaultOnlyMatches?: boolean;
  /** 当前命中行不在 DOM（窗口化窗外）时回调：参数是它在**展示集**里的序号。 */
  onCursorOutOfView?: (displayIndex: number) => void;
  /** 查询词变化（过滤模式下宿主/引擎据此把分页拨回第 1 页）。 */
  onQueryApplied?: (query: string) => void;
}

export interface TableSearchState<Row> {
  open: boolean;
  query: string;
  setQuery: (next: string) => void;
  appliedQuery: string;
  active: boolean;
  onlyMatches: boolean;
  setOnlyMatches: (next: boolean) => void;
  hitCount: number;
  hitIndex: number;
  next: () => void;
  prev: () => void;
  close: () => void;
  openBar: () => void;
  /** 展示集：过滤模式下只剩命中行，否则原样。 */
  displayRows: Row[];
  rowState: (row: Row, index: number) => 'hit-current' | 'hit' | null;
}

export function useTableSearch<Row>(opts: UseTableSearchOptions<Row>): TableSearchState<Row> {
  const { rows, enabled, pinned } = opts;
  const optsRef = useRef(opts);
  optsRef.current = opts;

  const [openState, setOpenState] = useState(false);
  const open = enabled && (pinned || openState);
  const [query, setQueryState] = useState('');
  const [appliedQuery, setAppliedQuery] = useState('');
  const [onlyMatches, setOnlyMatches] = useState(opts.defaultOnlyMatches ?? true);
  /** 1-based，0=尚未导航。 */
  const [hitIndex, setHitIndex] = useState(0);

  // 150ms 防抖：逐键回显、延迟生效；清空立即生效（不让用户等一次空结果）
  useEffect(() => {
    if (!query.trim()) {
      setAppliedQuery('');
      return;
    }
    const timer = setTimeout(() => setAppliedQuery(query), 150);
    return () => clearTimeout(timer);
  }, [query]);

  useEffect(() => {
    optsRef.current.onQueryApplied?.(appliedQuery);
  }, [appliedQuery]);

  const active = open && appliedQuery.trim().length > 0;

  const hitKeys = useMemo(() => {
    if (!active) return [] as string[];
    const { textOf, rowKeyOf } = optsRef.current;
    const keys: string[] = [];
    rows.forEach((row, idx) => {
      if (normalizeTableMatch(textOf(row), appliedQuery)) keys.push(rowKeyOf(row, idx));
    });
    return keys;
    // textOf/rowKeyOf 每渲染新引用，不进依赖（行集/查询变才重扫）
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [rows, appliedQuery, active]);
  const hitKeySet = useMemo(() => new Set(hitKeys), [hitKeys]);
  const hitCount = hitKeys.length;

  useEffect(() => {
    setHitIndex((current) => clampCursor(current, hitCount));
  }, [hitCount]);

  const displayRows = useMemo(() => {
    if (!active || !onlyMatches) return rows;
    const { rowKeyOf } = optsRef.current;
    return rows.filter((row, idx) => hitKeySet.has(rowKeyOf(row, idx)));
  }, [rows, active, onlyMatches, hitKeySet]);

  const currentKey = hitIndex > 0 ? hitKeys[hitIndex - 1] ?? null : null;

  // 游标落位：行在 DOM 就滚到中央；不在（窗口化窗外）交引擎滑窗
  useEffect(() => {
    if (!currentKey) return;
    const container = optsRef.current.containerRef.current;
    const escaped = typeof CSS !== 'undefined' && typeof CSS.escape === 'function'
      ? CSS.escape(currentKey)
      : currentKey.replace(/["\\]/g, '\\$&');
    const rowEl = container?.querySelector<HTMLElement>(`tr[data-row-key="${escaped}"]`);
    if (rowEl) {
      rowEl.scrollIntoView({ block: 'center' });
      return;
    }
    const { rowKeyOf, onCursorOutOfView } = optsRef.current;
    const displayIndex = displayRows.findIndex((row, idx) => rowKeyOf(row, idx) === currentKey);
    if (displayIndex >= 0) onCursorOutOfView?.(displayIndex);
    // displayRows 变化本身不应重放滚动
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [currentKey]);

  const setQuery = useCallback((next: string) => {
    setQueryState(next);
    setHitIndex(0);
  }, []);

  const close = useCallback(() => {
    setOpenState(false);
    setQueryState('');
    setAppliedQuery('');
    setHitIndex(0);
  }, []);

  const openBar = useCallback(() => setOpenState(true), []);

  const next = useCallback(() => {
    setHitIndex((current) => nextCursor(current, hitCount));
  }, [hitCount]);
  const prev = useCallback(() => {
    setHitIndex((current) => prevCursor(Math.max(current, 1), hitCount));
  }, [hitCount]);

  useEffect(() => {
    if (!enabled && openState) close();
  }, [enabled, openState, close]);

  // document 捕获级接管 Ctrl/⌘+F：抢在浏览器原生查找之前；表不可见/输入态让出
  useEffect(() => {
    if (!enabled) return undefined;
    const onKeyDown = (event: KeyboardEvent) => {
      if (!(event.ctrlKey || event.metaKey) || (event.key !== 'f' && event.key !== 'F')) return;
      if (event.defaultPrevented || isTypingTarget(event.target)) return;
      const container = optsRef.current.containerRef.current;
      if (!container || container.offsetParent === null) return;
      event.preventDefault();
      event.stopPropagation();
      setOpenState(true);
      // 常驻条：直接把焦点给输入框
      window.requestAnimationFrame(() => {
        container.querySelector<HTMLInputElement>('.console-table-search input')?.focus();
      });
    };
    document.addEventListener('keydown', onKeyDown, true);
    return () => document.removeEventListener('keydown', onKeyDown, true);
  }, [enabled]);

  const rowState = useCallback((row: Row, index: number): 'hit-current' | 'hit' | null => {
    if (!active) return null;
    const key = optsRef.current.rowKeyOf(row, index);
    if (key === currentKey) return 'hit-current';
    return hitKeySet.has(key) ? 'hit' : null;
  }, [active, currentKey, hitKeySet]);

  return {
    open,
    query,
    setQuery,
    appliedQuery,
    active,
    onlyMatches,
    setOnlyMatches,
    hitCount,
    hitIndex,
    next,
    prev,
    close,
    openBar,
    displayRows,
    rowState,
  };
}
