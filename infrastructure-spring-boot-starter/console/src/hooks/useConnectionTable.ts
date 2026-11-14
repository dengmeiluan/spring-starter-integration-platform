import { useCallback, useEffect, useLayoutEffect, useRef, useState, startTransition } from 'react';
import {
  calculateRenderWindow,
  renderWindowCovers,
  type WindowedRenderView,
} from '../features/windowedTable';
import { mergeColumnPrefs, type TablePrefs } from '../features/connections/connectionTablePrefs';

/**
 * 连接表的呈现状态（坐标台 2026-11-13 自 4.4k 行页面下沉）。
 *
 * 这一块全是**与业务无关的表格机械**：窗口化渲染、行高校准、列偏好、排序态、容器宽。
 * 它们此前散在页面 200 行编排里，改一个排序字段要跨三段读。
 *
 * 三条不变量（搬出来必须保住）：
 * 1. **滚动路径零 React 参与**：`scroll` 事件走 rAF 合帧 + `startTransition`，
 *    窗口已覆盖可见区时直接返回原引用（不产生渲染）——这是 6×CPU 下滚动 p95 10ms 的前提；
 * 2. **行高以实测首行为准**：双行内容列会把行撑到 87px 上下，密度档位只是兜底；
 * 3. **列偏好容错回退**：localStorage 脏载荷由 `mergeColumnPrefs` 收敛，不抛。
 */
export type TableSortField = 'name' | 'verifiedAt' | 'latency';
export interface TableSortState {
  field: TableSortField;
  order: 'ascend' | 'descend';
}

const NOMINAL_ROW_HEIGHT = 87; // 产线实测行高（双行内容列）；校准 effect 会以首行实高覆盖

const isTableSortField = (value: string | null): value is TableSortField =>
  value === 'name' || value === 'verifiedAt' || value === 'latency';

export interface UseConnectionTableOptions {
  recordCount: number;
  storageKey: string;
}

export interface ConnectionTableState {
  tableRegionRef: React.RefObject<HTMLDivElement>;
  renderWindow: WindowedRenderView;
  effectiveRowHeight: number;
  tablePrefs: TablePrefs;
  setTablePrefs: React.Dispatch<React.SetStateAction<TablePrefs>>;
  tableSort: TableSortState | null;
  tableSortRef: React.MutableRefObject<TableSortState | null>;
  setTableSort: React.Dispatch<React.SetStateAction<TableSortState | null>>;
  tableContentWidth: number;
  setTableContentWidth: React.Dispatch<React.SetStateAction<number>>;
}

export function useConnectionTable(options: UseConnectionTableOptions): ConnectionTableState {
  const { recordCount, storageKey } = options;

  const [renderWindow, setRenderWindow] = useState<WindowedRenderView>({ start: 0, count: 0 });
  const [measuredRowHeight, setMeasuredRowHeight] = useState(0);
  const [tableSort, setTableSort] = useState<TableSortState | null>(() => {
    const params = new URLSearchParams(window.location.search);
    const field = params.get('c-sort');
    const order = params.get('c-order');
    return isTableSortField(field) && (order === 'ascend' || order === 'descend')
      ? { field, order } : null;
  });
  const [tablePrefs, setTablePrefs] = useState<TablePrefs>(() => mergeColumnPrefs(
    window.localStorage.getItem(storageKey),
  ));
  const [tableContentWidth, setTableContentWidth] = useState(0);
  const tableRegionRef = useRef<HTMLDivElement>(null);
  const tableSortRef = useRef<TableSortState | null>(tableSort);
  tableSortRef.current = tableSort;
  const effectiveRowHeight = measuredRowHeight || NOMINAL_ROW_HEIGHT;

  // 滚动 → 窗口同步：rAF 合帧；窗口仍覆盖可见区（含 3 行余量）时短路返回原窗口（该帧零重渲）。
  // 位移经 startTransition 降优先级——滚动手感不被新行挂载阻塞。
  const effectiveRowHeightRef = useRef(effectiveRowHeight);
  effectiveRowHeightRef.current = effectiveRowHeight;
  const recordCountRef = useRef(recordCount);
  recordCountRef.current = recordCount;
  useEffect(() => {
    const region = tableRegionRef.current;
    const scroller = region?.querySelector<HTMLElement>('.connection-table-region .ant-table-content');
    if (!scroller || recordCount === 0) {
      return undefined;
    }
    let frame = 0;
    const sync = () => {
      window.cancelAnimationFrame(frame);
      frame = window.requestAnimationFrame(() => {
        startTransition(() => {
          setRenderWindow((prev) => {
            const rowHeight = effectiveRowHeightRef.current;
            const count = recordCountRef.current;
            if (renderWindowCovers(prev, scroller.scrollTop, scroller.clientHeight, rowHeight, count)) {
              return prev;
            }
            const next = calculateRenderWindow(scroller.scrollTop, scroller.clientHeight, rowHeight, count);
            return prev.start === next.start && prev.count === next.count ? prev : next;
          });
        });
      });
    };
    sync();
    scroller.addEventListener('scroll', sync, { passive: true });
    return () => {
      window.cancelAnimationFrame(frame);
      scroller.removeEventListener('scroll', sync);
    };
  }, [recordCount, effectiveRowHeight]);

  // 行高校准：读渲染后首行实高（一次性读，不在滚动路径上）
  useLayoutEffect(() => {
    if (recordCount === 0) {
      setMeasuredRowHeight(0);
      return;
    }
    const row = tableRegionRef.current
      ?.querySelector<HTMLElement>('.connection-table-region .ant-table-tbody > tr.ant-table-row');
    if (!row) return;
    const height = row.offsetHeight;
    setMeasuredRowHeight((current) => (current === height ? current : height));
  }, [recordCount, tablePrefs.density]);

  // 窗口尺寸变化时重算（容器宽或行高变了，覆盖判断的依据就变了）
  const recompute = useCallback(() => {
    const scroller = tableRegionRef.current
      ?.querySelector<HTMLElement>('.connection-table-region .ant-table-content');
    if (!scroller || recordCountRef.current === 0) return;
    setRenderWindow(calculateRenderWindow(
      scroller.scrollTop,
      scroller.clientHeight,
      effectiveRowHeightRef.current,
      recordCountRef.current,
    ));
  }, []);

  return {
    tableRegionRef,
    renderWindow,
    effectiveRowHeight,
    tablePrefs,
    setTablePrefs,
    tableSort,
    tableSortRef,
    setTableSort,
    tableContentWidth,
    setTableContentWidth,
    recompute,
  } as ConnectionTableState & { recompute: () => void };
}
