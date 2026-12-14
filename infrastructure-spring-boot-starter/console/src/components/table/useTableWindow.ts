import { useCallback, useEffect, useRef, useState } from 'react';
import type { RefObject } from 'react';
import type { TableProps } from 'antd';
import { defaultRangeExtractor, useVirtualizer } from '@tanstack/react-virtual';
import { useWindowedTbodyComponents } from '../../features/windowedTableTbody';
import { includeVirtualAnchor } from '../../features/table/virtualRange';

/**
 * 表格窗口化单源（2026-12-07 收进引擎）。
 *
 * <p>表格窗口由 TanStack Virtual 管理。宿主只声明 `virtual`，这里负责连接行切片、
 * 上下占位行、动态高度测量、
 * 键盘导航锚点、查找出窗滑动）全部在这里。</p>
 *
 * <p>滚动容器约定：有 `scroll.y` 时 antd 的滚动体是 `.ant-table-body`，否则是
 * `.ant-table-content`（宿主 CSS 给它高度与 overflow）。两者同一时刻只存在一个。</p>
 */
export const TABLE_WINDOWING_MIN_ROWS = 80;
const SCROLLER_SELECTOR = '.ant-table-body, .ant-table-content';
/** 首窗保守上限：首帧不露白，同步 effect 收敛前也不会空表（2026-11-24 空窗死锁判例）。 */
const OVERSCAN_ROWS = 12;

export interface TableWindowOptions {
  enabled: boolean;
  total: number;
  containerRef: RefObject<HTMLDivElement | null>;
  /** 声明列宽签名（列宽变化时重挂测量行）。 */
  widthSignature: string;
  /** 行高变化的外部信号（密度切换等）。 */
  densitySignal?: unknown;
  estimatedRowHeight?: number;
}

export interface TableWindowState<Row> {
  active: boolean;
  /** 全量序 = 切片内序 + base。 */
  base: number;
  slice: (rows: Row[]) => Row[];
  components: TableProps<Row>['components'] | undefined;
  rowHeight: number;
  /** 键盘导航：把目标行纳入窗口（600ms 后释放锚点）。 */
  anchor: (index: number) => void;
  /** 滚动到指定全量序（居中）。 */
  scrollToIndex: (index: number) => void;
}

export function useTableWindow<Row>(opts: TableWindowOptions): TableWindowState<Row> {
  const { enabled, total, containerRef, widthSignature, densitySignal, estimatedRowHeight } = opts;
  const active = enabled && total > TABLE_WINDOWING_MIN_ROWS;
  const [anchorIndex, setAnchorIndex] = useState<number | null>(null);
  const anchorTimer = useRef<number | null>(null);
  const virtualizer = useVirtualizer({
    count: active ? total : 0,
    getScrollElement: () => containerRef.current?.querySelector<HTMLElement>(SCROLLER_SELECTOR) ?? null,
    estimateSize: () => estimatedRowHeight ?? 52,
    overscan: OVERSCAN_ROWS,
    getItemKey: (index) => index,
    measureElement: (element) => element.getBoundingClientRect().height,
    rangeExtractor: (range) => includeVirtualAnchor(defaultRangeExtractor(range), anchorIndex, total),
  });
  const virtualItems = virtualizer.getVirtualItems();
  useEffect(() => {
    virtualizer.measure();
  }, [densitySignal, virtualizer, widthSignature]);
  const start = active && virtualItems.length ? virtualItems[0].index : 0;
  const end = active && virtualItems.length ? virtualItems[virtualItems.length - 1].index + 1 : total;
  const top = active && virtualItems.length ? virtualItems[0].start : 0;
  const bottom = active && virtualItems.length ? Math.max(0, virtualizer.getTotalSize() - virtualItems[virtualItems.length - 1].end) : 0;

  const anchor = useCallback((index: number) => {
    setAnchorIndex(index);
    if (anchorTimer.current !== null) window.clearTimeout(anchorTimer.current);
    anchorTimer.current = window.setTimeout(() => setAnchorIndex(null), 600);
  }, []);
  useEffect(() => () => {
    if (anchorTimer.current !== null) window.clearTimeout(anchorTimer.current);
  }, []);

  const windowed = active && virtualItems.length > 0;
  const tbody = useWindowedTbodyComponents<Row>({ top, bottom }, widthSignature, virtualizer.measureElement);

  const slice = useCallback(
    (rows: Row[]) => (windowed ? rows.slice(start, end) : rows),
    [windowed, start, end],
  );

  const scrollToIndex = useCallback((index: number) => {
    virtualizer.scrollToIndex(index, { align: 'auto', behavior: 'smooth' });
  }, [virtualizer]);

  return {
    active: windowed,
    base: windowed ? start : 0,
    slice,
    components: active ? tbody : undefined,
    rowHeight: estimatedRowHeight ?? 52,
    anchor,
    scrollToIndex,
  };
}
