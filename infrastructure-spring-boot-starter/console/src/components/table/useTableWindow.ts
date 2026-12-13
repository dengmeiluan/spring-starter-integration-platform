import { useCallback, useLayoutEffect, useMemo, useRef, useState } from 'react';
import type { RefObject } from 'react';
import type { TableProps } from 'antd';
import { calculateWindowSpacers, type WindowedRenderView } from '../../features/windowedTable';
import { useWindowedTbodyComponents } from '../../features/windowedTableTbody';
import { useTableWindowSync } from '../../hooks/useTableWindowSync';

/**
 * 表格窗口化单源（2026-12-07 收进引擎）。
 *
 * <p>此前窗口化由宿主自装：连接表（ConnectionsTable）用 useTableWindowSync，资源中心
 * （ResourceLocatorPage）手写了一份等价的滚动→窗口同步；行高校准写了三遍、兜底行高
 * 常量（87/65）散落十处。宿主只需声明 `virtual`，其余（切片、占位行、行高实测、
 * 键盘导航锚点、查找出窗滑动）全部在这里。</p>
 *
 * <p>滚动容器约定：有 `scroll.y` 时 antd 的滚动体是 `.ant-table-body`，否则是
 * `.ant-table-content`（宿主 CSS 给它高度与 overflow）。两者同一时刻只存在一个。</p>
 */
export const TABLE_WINDOWING_MIN_ROWS = 80;
const SCROLLER_SELECTOR = '.ant-table-body, .ant-table-content';
/** 首窗保守上限：首帧不露白，同步 effect 收敛前也不会空表（2026-11-24 空窗死锁判例）。 */
const INITIAL_WINDOW: WindowedRenderView = { start: 0, count: 40 };
const FALLBACK_ROW_HEIGHT = 52;

export interface TableWindowOptions {
  enabled: boolean;
  total: number;
  containerRef: RefObject<HTMLDivElement | null>;
  /** 行高变化的外部信号（密度切换等）。 */
  densitySignal?: unknown;
  /** 声明列宽签名（列宽变化时重挂测量行）。 */
  widthSignature: string;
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
  const { enabled, total, containerRef, densitySignal, widthSignature, estimatedRowHeight } = opts;
  const active = enabled && total > TABLE_WINDOWING_MIN_ROWS;
  const [renderWindow, setRenderWindow] = useState<WindowedRenderView>(INITIAL_WINDOW);
  const [measured, setMeasured] = useState(0);
  const rowHeight = measured || estimatedRowHeight || FALLBACK_ROW_HEIGHT;

  useLayoutEffect(() => {
    if (total === 0) {
      setMeasured(0);
      return;
    }
    const row = containerRef.current?.querySelector<HTMLElement>('.ant-table-tbody > tr.ant-table-row');
    if (!row) return;
    const h = row.offsetHeight;
    if (h > 0) setMeasured((current) => (current === h ? current : h));
  }, [total, densitySignal, containerRef]);

  const [anchorIndex, setAnchorIndex] = useState<number | null>(null);
  const anchorTimer = useRef<number | null>(null);
  const anchor = useCallback((index: number) => {
    setAnchorIndex(index);
    if (anchorTimer.current !== null) window.clearTimeout(anchorTimer.current);
    anchorTimer.current = window.setTimeout(() => setAnchorIndex(null), 600);
  }, []);

  useTableWindowSync({
    regionRef: containerRef,
    scrollerSelector: SCROLLER_SELECTOR,
    total: active ? total : 0,
    rowHeight,
    renderWindow,
    setRenderWindow,
    anchorIndex,
  });

  const windowed = active && renderWindow.count > 0;
  const spacers = useMemo(
    () => (windowed
      ? calculateWindowSpacers(renderWindow.start, renderWindow.count, rowHeight, total)
      : { top: 0, bottom: 0 }),
    [windowed, renderWindow, rowHeight, total],
  );
  const tbody = useWindowedTbodyComponents<Row>(spacers, widthSignature);

  const slice = useCallback(
    (rows: Row[]) => (windowed ? rows.slice(renderWindow.start, renderWindow.start + renderWindow.count) : rows),
    [windowed, renderWindow],
  );

  const scrollToIndex = useCallback((index: number) => {
    const scroller = containerRef.current?.querySelector<HTMLElement>(SCROLLER_SELECTOR);
    if (!scroller) return;
    scroller.scrollTop = Math.max(0, rowHeight * index - scroller.clientHeight / 2);
  }, [containerRef, rowHeight]);

  return {
    active: windowed,
    base: windowed ? renderWindow.start : 0,
    slice,
    components: active ? tbody : undefined,
    rowHeight,
    anchor,
    scrollToIndex,
  };
}
