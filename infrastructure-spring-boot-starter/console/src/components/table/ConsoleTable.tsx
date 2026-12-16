import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import type { HTMLAttributes, KeyboardEvent as ReactKeyboardEvent, MouseEvent as ReactMouseEvent, ReactNode } from 'react';
import { Button, Table } from 'antd';
import type { TableProps } from 'antd';
import type { ColumnType } from 'antd/es/table';
import { ReloadOutlined } from '@ant-design/icons';
import EmptyState from '../EmptyState';
import LoadFailureAlert from '../LoadFailureAlert';
import { PanelSkeleton } from '../console/PanelSkeleton';
import { TableSearchBar } from '../TableSearchBar';
import { ConsolePager, consoleSortIcon, sortCycleLabel } from '../console/tableKit';
import { firstSortDirection, type SortDirection, type SortKind } from '../console/tableSort';
import { useColumnWidths } from '../../hooks/useColumnWidths';
import { createHeaderResizeCell } from './HeaderResizeCell';
import { beginHeaderDragResize, beginTableColumnResize } from '../../utils/tableColumnResize';
import { useCellTitleFallback } from '../../hooks/useCellTitleFallback';
import { fitColumnWidths } from '../../features/table-align/fitColumnWidths';
import { rowKeyAction, rowNavKeyOf, targetRowIndex } from '../../features/table-align/rowNav';
import {
  PANEL_COL_MAX_WIDTH,
  PANEL_COL_MIN_WIDTH,
  compareCellValues,
} from '../../features/resource-locator/panelTableView';
import { useTableSearch } from './useTableSearch';
import { useTableWindow } from './useTableWindow';

/**
 * ConsoleTable —— 全站唯一的数据表格组件（2026-12-07 第二次表格架构重构）。
 *
 * <h3>为什么重做</h3>
 * 2026-12-01 的第一次收编只统一了「列宽 / 排序 / 分页 / 空态」，并且留了两个入口
 * （声明式 `ConsoleTable` + 宿主自装的 `ConsoleTableSurface`）。结果是：凡是用户能
 * 感知的交互——行点击、键盘行导航、窗口化滚动、表内查找、加载/失败态、表头菜单——
 * 仍由各宿主自己拼：连接表与资源表各写一份窗口化与行高校准、两条查找条同时挂出；
 * 配置/MCP/流水线的行点击只支持 Enter；抽屉子表的检索是第三套；另有约 15 处手写的
 * div 网格「表格」完全绕开引擎。用户截图实报「同样是表格，每一张都不一样」。
 *
 * <h3>现在</h3>
 * 只有这一个组件、这一个入口。宿主只声明「列 + 数据 + 行为回调」，其余全部由这里提供：
 * <ul>
 *   <li><b>列</b>：宽度记忆与拖拽（整格横拖 / 可见手柄 / 键盘 ←→ Home）、容器自适应收缩、
 *       单行省略 + 溢出自动补 title；</li>
 *   <li><b>排序</b>：列声明 `sortKind` 即三态排序（本地或受控 = 服务端）；</li>
 *   <li><b>检索</b>：同一条查找条（Ctrl/⌘+F 唤起；≥20 行的本地表常驻），「只看命中行」
 *       过滤 / 高亮游标二合一；</li>
 *   <li><b>行</b>：`onRowActivate` 一处接入点击 + Enter/Space 激活（让位行内按钮/链接/勾选），
 *       ↑↓ Home End 行间移动（窗口化表自动滑窗），Ctrl+C 复制行、Esc、右键菜单；</li>
 *   <li><b>窗口化</b>：`virtual` 一个开关（>80 行才启用）；</li>
 *   <li><b>状态</b>：首载骨架、失败 + 重试、筛选无果（带「清除查找」）、真空三态绝不互相冒充；</li>
 *   <li><b>分页</b>：本地切片或服务端受控，统一分页条。</li>
 * </ul>
 * antd 的 rowSelection / expandable / scroll / summary / sticky 经 props 透传，不重造。
 */
export type ConsoleTableDensity = 'list' | 'compact';

export interface ConsoleSortState {
  key: string;
  direction: SortDirection;
}

export type ConsoleTableColumn<Row> = Omit<
  ColumnType<Row>,
  'key' | 'sorter' | 'sortOrder' | 'sortDirections' | 'sortIcon' | 'showSorterTooltip' | 'width'
> & {
  /** 列标识：列宽偏好 / 排序 / 检索 / 列菜单都以它为锚。约定 key 即数据键（未给 dataIndex 时）。 */
  key: string;
  /** 排序语义：提供即启用三态排序（首点方向按 kind：文本/状态升序，数值/时间降序）。 */
  sortKind?: SortKind;
  /** 本地排序取值器；缺省取 dataIndex/key 对应字段。 */
  sortValue?: (row: Row) => string | number;
  /** 检索取值器：返回与单元格**展示文案**一致的文本（枚举码 → 中文标签、id → 名称）。 */
  searchText?: (row: Row) => string;
  /** 不参与检索（长文本 / 二进制摘要 / 操作列）。 */
  searchable?: boolean;
  /** 默认列宽（px）。缺省按首列 200 / 右对齐 100 / 其他 120；`'auto'` = 吃剩余宽、不挂手柄。 */
  width?: number | 'auto';
  /** 列宽偏好键（跨表共享记忆时用；缺省 = key）。 */
  widthKey?: string;
  /** 单列关闭拖拽（操作列等）。 */
  resizable?: boolean;
};

export interface ConsoleTablePagination {
  /** 每页条数。 */
  pageSize: number;
  /** 受控页码（缺省由组件自持）。 */
  page?: number;
  /** 受控回调（缺省由组件自持）。 */
  onChange?: (page: number, pageSize: number) => void;
  /** 服务端已切片时置 true：组件不再本地 slice，`total` 必填。 */
  manual?: boolean;
  /** 服务端总数（manual 时必填；本地切片时忽略，按展示集计数）。 */
  total?: number;
  summary?: ReactNode;
  pageSizeOptions?: Array<number | string>;
  showSizeChanger?: boolean;
  showQuickJumper?: boolean;
  showTotal?: (total: number, range: [number, number]) => ReactNode;
  className?: string;
  size?: 'small' | 'middle' | 'large';
  /** 分页条何时出现：`overflow`（缺省，超过一页）/ `always`（有数据就出）/ `never`。 */
  visibility?: 'overflow' | 'always' | 'never';
}

export interface ConsoleTableLoadError {
  /** 什么没加载出来（缺省「数据未加载」）。 */
  title?: ReactNode;
  /** 为什么 / 不代表什么（诚实口径）。 */
  description?: ReactNode;
  onRetry?: () => void;
}

type PassthroughTableProps<Row> = Pick<
  TableProps<Row>,
  'rowSelection' | 'expandable' | 'scroll' | 'summary' | 'sticky' | 'showHeader' | 'tableLayout' | 'className' | 'style'
>;

export interface ConsoleTableProps<Row> extends PassthroughTableProps<Row> {
  /** 稳定标识：列宽偏好命名空间 + 渲染门禁锚点（data-console-table）。 */
  tableId: string;
  columns: ConsoleTableColumn<Row>[];
  data: Row[];
  rowKey: string | ((row: Row, index?: number) => string);
  /** list = 主列表（40px 表头）；compact = 抽屉/面板子表（36px 表头）。 */
  density?: ConsoleTableDensity;

  /* ── 排序 ── */
  /** 缺省 'local'（本地三态）；受控 = { value, onChange }（服务端排序 / URL 往返）。 */
  sort?: 'local' | { value: ConsoleSortState | null; onChange: (next: ConsoleSortState | null) => void };

  /* ── 分页 ── */
  pagination?: false | ConsoleTablePagination;

  /* ── 检索 ── */
  /**
   * 'auto'（缺省）：本地数据 ≥ {@link TABLE_SEARCH_MIN_ROWS} 行时查找条常驻，否则 Ctrl+F 唤起；
   * 'pinned'：常驻；'hotkey'：只 Ctrl+F；false：关闭（页面已有同口径检索时）。
   */
  search?: 'auto' | 'pinned' | 'hotkey' | false;
  /** 整行检索文本（覆盖列级 searchText 口径）。 */
  findTextOf?: (row: Row) => string;
  searchPlaceholder?: string;

  /* ── 状态 ── */
  loading?: boolean;
  loadError?: ConsoleTableLoadError | null;
  /** 完整替换空态节点（复杂引导）。 */
  emptyText?: ReactNode;
  /** 空态主文案（缺省「暂无数据」）。 */
  emptyDescription?: ReactNode;
  emptyHint?: ReactNode;
  emptyActions?: ReactNode;

  /* ── 工具条 ── */
  /** 表头上方左侧：口径说明 / 排序说明 / 批量栏等。 */
  toolbar?: ReactNode;
  /** 表头上方右侧：列设置 / 密度 / 导出等。 */
  toolbarExtra?: ReactNode;

  /* ── 行 ── */
  /** 行激活：点击（让位行内交互元素）+ Enter/Space；提供即行可聚焦、↑↓ Home End 可导航。 */
  onRowActivate?: (row: Row) => void;
  onRowContextMenu?: (event: ReactMouseEvent<HTMLElement>, row: Row) => void;
  /** Ctrl/⌘+C 复制行。 */
  onRowCopy?: (row: Row) => void;
  /** 行上按 Esc（如清空勾选）。 */
  onRowEscape?: () => void;
  /** 行附加属性（data-* 锚点等）。index 为展示集全量序。 */
  rowProps?: (row: Row, index: number) => HTMLAttributes<HTMLElement> & Record<`data-${string}`, string | undefined>;
  /** 行附加类名。index 为展示集全量序（窗口化已还原）。 */
  rowClassName?: (row: Row, index: number) => string;
  /** 当前选中行（详情抽屉打开的那一行）：着色 + aria-current。 */
  activeRowKey?: string | null;

  /* ── 窗口化 ── */
  /** 大表窗口化（>80 行才真正启用）；可给行高估值。 */
  virtual?: boolean | { estimatedRowHeight?: number };

  /* ── 列宽 ── */
  storageKey?: string;
  minColumnWidth?: number;
  maxColumnWidth?: number;
  /** 受控列宽（宿主偏好表托管时）。 */
  widths?: Record<string, number>;
  onWidthsChange?: (next: Record<string, number>) => void;
  onWidthReset?: (key: string) => void;
  /** 列定义里的 width 已是最终值（宿主偏好表托管），引擎不覆写宽度，只提交拖拽结果。 */
  widthsFromColumns?: boolean;
  /** 声明列宽放不下时按容器等比收缩（用户手动调过则让位，允许横滚）。 */
  fitToContainer?: boolean;
  minWidthOf?: (columnKey: string) => number | undefined;
  /** 显式启用表头粘顶（仅用于自带纵向内部滚动容器的场景；抽屉/卡片内嵌表默认关闭）。 */
  stickyHeader?: boolean;
  /** 列头右键菜单（列管理）。 */
  onHeaderContextMenu?: (columnKey: string, event: ReactMouseEvent<HTMLTableCellElement>) => void;
}

/** 本地表查找条常驻的最小行数（小表多一个输入框只是噪音）。 */
export const TABLE_SEARCH_MIN_ROWS = 20;

const INTERACTIVE_SELECTOR = 'button, a, input, textarea, select, label, .ant-checkbox, .ant-radio, '
  + '.ant-table-row-expand-icon, .ant-table-row-expand-icon-cell, .ant-table-selection-column, '
  + '.ant-dropdown-trigger, [role="button"], [role="switch"], [role="checkbox"], [contenteditable="true"]';

const fallbackWidthOf = <Row,>(column: ConsoleTableColumn<Row>, index: number): number | undefined => {
  if (column.width === 'auto') return undefined;
  if (typeof column.width === 'number') return column.width;
  if (index === 0) return 200;
  return column.align === 'right' ? 100 : 120;
};

const primitiveText = (value: unknown): string => {
  if (value === null || value === undefined) return '';
  if (Array.isArray(value)) return value.map(primitiveText).join(' ');
  if (typeof value === 'object') return Object.values(value as Record<string, unknown>).map(primitiveText).join(' ');
  return String(value);
};

const dataKeyOf = <Row,>(column: ConsoleTableColumn<Row>): string =>
  (typeof column.dataIndex === 'string' ? column.dataIndex : column.key);

const cellValueOf = <Row,>(column: ConsoleTableColumn<Row>, row: Row): unknown => {
  const record = row as unknown as Record<string, unknown>;
  if (Array.isArray(column.dataIndex)) {
    return column.dataIndex.reduce<unknown>(
      (acc, part) => (acc && typeof acc === 'object' ? (acc as Record<string, unknown>)[String(part)] : undefined),
      record,
    );
  }
  return record[dataKeyOf(column)];
};

function pagerVisibleOf(page: ConsoleTablePagination, total: number, effectivePageSize: number): boolean {
  const visibility = page.visibility ?? 'overflow';
  if (visibility === 'never') return false;
  if (visibility === 'always') return total > 0;
  return total > Math.min(page.pageSize, effectivePageSize);
}

export function ConsoleTable<Row extends object>({
  tableId,
  columns,
  data,
  rowKey,
  density = 'list',
  sort = 'local',
  pagination = false,
  search = 'auto',
  findTextOf,
  searchPlaceholder,
  loading = false,
  loadError = null,
  emptyText,
  emptyDescription,
  emptyHint,
  emptyActions,
  toolbar,
  toolbarExtra,
  onRowActivate,
  onRowContextMenu,
  onRowCopy,
  onRowEscape,
  rowProps,
  rowClassName,
  activeRowKey = null,
  virtual = false,
  storageKey,
  minColumnWidth = PANEL_COL_MIN_WIDTH,
  maxColumnWidth = PANEL_COL_MAX_WIDTH,
  widths,
  onWidthsChange,
  onWidthReset,
  widthsFromColumns = false,
  fitToContainer = false,
  minWidthOf,
  stickyHeader = false,
  onHeaderContextMenu,
  className,
  scroll,
  ...passthrough
}: ConsoleTableProps<Row>) {
  const containerRef = useRef<HTMLDivElement>(null);
  const keyOfRow = useCallback(
    (row: Row, index?: number): string => (typeof rowKey === 'function'
      ? rowKey(row, index)
      : String((row as Record<string, unknown>)[rowKey] ?? '')),
    [rowKey],
  );
  const columnKeys = useMemo(() => columns.map((column) => column.key), [columns]);
  const widthKeyOf = useCallback(
    (columnKey: string) => columns.find((column) => column.key === columnKey)?.widthKey ?? columnKey,
    [columns],
  );

  /* ════ 排序 ════ */
  const [localSort, setLocalSort] = useState<ConsoleSortState | null>(null);
  const controlledSort = sort !== 'local';
  const effectiveSort = sort === 'local' ? localSort : sort.value;
  const sortedData = useMemo(() => {
    if (controlledSort || !effectiveSort) return data;
    const column = columns.find((candidate) => candidate.key === effectiveSort.key);
    if (!column || !column.sortKind) return data;
    const direction = effectiveSort.direction === 'asc' ? 1 : -1;
    const valueOf = (row: Row) => (column.sortValue ? String(column.sortValue(row)) : primitiveText(cellValueOf(column, row)));
    return [...data].sort((a, b) => direction * compareCellValues(valueOf(a), valueOf(b)));
  }, [columns, controlledSort, data, effectiveSort]);

  /* ════ 检索（查找条单源） ════ */
  const manualPaging = pagination !== false && pagination.manual === true;
  const searchEnabled = search !== false;
  const pinned = search === 'pinned'
    || (search === 'auto' && !manualPaging && data.length >= TABLE_SEARCH_MIN_ROWS);
  const searchColumns = useMemo(
    () => columns.filter((column) => column.searchable !== false
      && !(typeof column.title === 'string' && column.title.trim() === '')),
    [columns],
  );
  const textOf = useCallback((row: Row): string => {
    if (findTextOf) return findTextOf(row);
    return searchColumns
      .map((column) => (column.searchText ? column.searchText(row) : primitiveText(cellValueOf(column, row))))
      .join(' ');
  }, [findTextOf, searchColumns]);

  /* 本地分页页码与每页条数：宿主未受控时自持；检索词变化回第 1 页 */
  const [ownPage, setOwnPage] = useState(1);
  const [ownPageSize, setOwnPageSize] = useState<number | null>(null);
  const page = pagination === false ? null : pagination;
  const pageNum = page?.page ?? ownPage;
  const effectivePageSize = page ? (page.onChange ? page.pageSize : (ownPageSize ?? page.pageSize)) : 1;
  const changePage = useCallback((nextPage: number, nextSize: number) => {
    if (page?.onChange) {
      page.onChange(nextPage, nextSize);
    } else if (nextSize !== effectivePageSize) {
      setOwnPageSize(nextSize);
      setOwnPage(1);
      return;
    }
    if (page?.page === undefined) setOwnPage(nextPage);
  }, [effectivePageSize, page]);
  const pageRef = useRef(page);
  pageRef.current = page;

  // 窗口化需要在检索之前知道滚动定位函数——用 ref 打破环依赖
  const scrollToIndexRef = useRef<(index: number) => void>(() => undefined);
  const searchState = useTableSearch<Row>({
    rows: sortedData,
    rowKeyOf: keyOfRow,
    textOf,
    containerRef,
    enabled: searchEnabled,
    pinned,
    onCursorOutOfView: (displayIndex) => scrollToIndexRef.current(displayIndex),
    onQueryApplied: () => {
      const current = pageRef.current;
      if (!current || current.manual) return;
      if ((current.page ?? 1) !== 1) {
        current.onChange?.(1, current.pageSize);
      }
      setOwnPage(1);
    },
  });
  const displayRows = searchState.displayRows;

  /* ════ 分页切片 ════ */
  const displayTotal = page?.manual ? (page.total ?? displayRows.length) : displayRows.length;
  const pageCount = page ? Math.max(1, Math.ceil(displayTotal / Math.max(1, effectivePageSize))) : 1;
  const safePage = page && !page.manual ? Math.min(pageNum, pageCount) : pageNum;
  const pageRows = useMemo(
    () => (page && !page.manual
      ? displayRows.slice((safePage - 1) * effectivePageSize, safePage * effectivePageSize)
      : displayRows),
    [displayRows, effectivePageSize, page, safePage],
  );
  const pageOffset = page && !page.manual ? (safePage - 1) * effectivePageSize : 0;

  /* ════ 列宽 ════ */
  const owned = useColumnWidths(storageKey ?? `infra.consoleTable.${tableId}.colWidths.v1`);
  const effectiveWidths = widths ?? owned.colWidths;
  // 2026-12-08 根治共享 storageKey 串表污染：仅当「当前表自身列」存在用户调宽记录时才进入自定义列宽态，
  // 彻底消除拖动抽屉某子表后把同存储键下其余表压成 300px/416px 并留出大片右侧空白的缺陷。
  const hasUserWidths = useMemo(
    () => columns.some((column) => effectiveWidths[widthKeyOf(column.key)] !== undefined),
    [columns, effectiveWidths, widthKeyOf],
  );
  const defaults = useMemo(() => {
    const map: Record<string, number> = {};
    columns.forEach((column, index) => {
      const fallback = fallbackWidthOf(column, index);
      if (fallback !== undefined) map[widthKeyOf(column.key)] = fallback;
    });
    return map;
  }, [columns, widthKeyOf]);
  const SCROLLBAR_RESERVE = 16;
  const [containerWidth, setContainerWidth] = useState(0);
  useEffect(() => {
    const el = containerRef.current;
    if (!el || (!fitToContainer && !hasUserWidths)) return undefined;
    const measure = () => setContainerWidth(Math.max(0, el.clientWidth - SCROLLBAR_RESERVE));
    measure();
    if (typeof ResizeObserver === 'undefined') return undefined;
    const observer = new ResizeObserver(measure);
    observer.observe(el);
    return () => observer.disconnect();
  }, [fitToContainer, hasUserWidths]);
  const fittedWidths = fitToContainer
    ? fitColumnWidths(
      defaults,
      containerWidth,
      minColumnWidth,
      effectiveWidths,
      minWidthOf
        ? Object.fromEntries(columnKeys.map((key) => [widthKeyOf(key), minWidthOf(key) ?? 0]))
        : undefined,
    )
    : null;
  const widthOf = useCallback(
    (key: string): number | undefined => fittedWidths?.[key] ?? effectiveWidths[key] ?? defaults[key],
    [fittedWidths, effectiveWidths, defaults],
  );
  const touchedWidthKeysRef = useRef<Set<string>>(new Set());
  const { resetAllColumnWidths } = owned;
  const commitWidths = useCallback((next: Record<string, number>, touchedKey?: string) => {
    if (touchedKey) touchedWidthKeysRef.current.add(touchedKey);
    (onWidthsChange ?? owned.setColumnWidths)(next);
  }, [onWidthsChange, owned.setColumnWidths]);
  const resetWidth = useCallback((key: string) => {
    touchedWidthKeysRef.current.delete(key);
    if (!onWidthReset && touchedWidthKeysRef.current.size === 0) {
      resetAllColumnWidths();
      return;
    }
    (onWidthReset ?? owned.resetColumnWidth)(key);
  }, [onWidthReset, owned.resetColumnWidth, resetAllColumnWidths]);

  // 2026-12-07：将易变列宽上下文放入 ref，createHeaderResizeCell 仅构造一次保持组件身份稳定，
  // 彻底消除列宽/容器变化时 React 卸载并重建全部 <th> DOM 节点引发的失焦与掉帧。
  const resizeContextRef = useRef({
    min: minColumnWidth,
    max: maxColumnWidth,
    widthOf,
    commitWidths,
    resetWidth,
    columnKeys,
    widthKeyOf,
    defaults,
    effectiveWidths,
  });
  resizeContextRef.current = {
    min: minColumnWidth,
    max: maxColumnWidth,
    widthOf,
    commitWidths,
    resetWidth,
    columnKeys,
    widthKeyOf,
    defaults,
    effectiveWidths,
  };

  const resizeCell = useMemo(() => createHeaderResizeCell({
    get min() { return resizeContextRef.current.min; },
    get max() { return resizeContextRef.current.max; },
    widthOf: (key: string) => resizeContextRef.current.widthOf(key) ?? resizeContextRef.current.min,
    onDragStart: (key, event) => beginTableColumnResize({
      event,
      key,
      baseWidth: resizeContextRef.current.widthOf(key) ?? resizeContextRef.current.min,
      minWidth: resizeContextRef.current.min,
      maxWidth: resizeContextRef.current.max,
      onCommit: (next) => resizeContextRef.current.commitWidths(next, key),
    }),
    onHeaderMouseDown: (key, event) => beginHeaderDragResize({
      event,
      key,
      minWidth: resizeContextRef.current.min,
      maxWidth: resizeContextRef.current.max,
      onCommit: (next) => resizeContextRef.current.commitWidths(next, key),
    }),
    onCommitWidths: (next) => resizeContextRef.current.commitWidths(next),
    onReset: (key) => resizeContextRef.current.resetWidth(key),
    onKeyDown: (key, event) => {
      const ctx = resizeContextRef.current;
      if (event.key === 'Home') {
        event.preventDefault();
        ctx.resetWidth(key);
        return;
      }
      if (event.key === 'ArrowLeft' || event.key === 'ArrowRight') {
        event.preventDefault();
        const cell = (event.currentTarget as HTMLElement).closest('th');
        const step = event.shiftKey ? 24 : 8;
        const delta = event.key === 'ArrowRight' ? step : -step;
        const headerRow = cell?.parentElement as HTMLTableRowElement | null;
        const renderedWidths: Record<string, number> = {};
        if (headerRow) {
          Array.from(headerRow.children).forEach((el) => {
            const k = el.getAttribute('data-resizable');
            if (k) {
              const w = Math.round(el.getBoundingClientRect().width);
              if (w > 0) renderedWidths[k] = w;
            }
          });
        }
        const current = renderedWidths[key] ?? ctx.widthOf(key) ?? ctx.min;
        const nextWidth = Math.min(ctx.max, Math.max(ctx.min, current + delta));
        if (nextWidth === current) {
          return;
        }
        ctx.commitWidths({
          ...ctx.effectiveWidths,
          ...renderedWidths,
          [key]: nextWidth,
        }, key);
      }
    },
  }), []);

  /* ════ 窗口化 ════ */
  const widthSignature = useMemo(
    () => columns.map((column) => `${column.key}:${String(column.width ?? '')}`).join('|'),
    [columns],
  );
  const windowState = useTableWindow<Row>({
    enabled: Boolean(virtual),
    total: pageRows.length,
    containerRef,
    densitySignal: density,
    widthSignature,
    estimatedRowHeight: typeof virtual === 'object' ? virtual.estimatedRowHeight : undefined,
  });
  scrollToIndexRef.current = (displayIndex: number) => {
    const inPage = displayIndex - pageOffset;
    if (inPage < 0 || inPage >= pageRows.length) return;
    windowState.anchor(inPage);
    windowState.scrollToIndex(inPage);
  };
  const renderedRows = windowState.slice(pageRows);

  /* ════ 行键盘导航（窗口化表自动滑窗 + 落焦） ════ */
  const pendingFocusKey = useRef<string | null>(null);
  const focusRowByKey = useCallback((key: string): boolean => {
    const escaped = typeof CSS !== 'undefined' && typeof CSS.escape === 'function' ? CSS.escape(key) : key.replace(/"/g, '\\"');
    const el = containerRef.current?.querySelector<HTMLElement>(`tr[data-row-key="${escaped}"]`);
    if (!el) return false;
    el.focus({ preventScroll: true });
    el.scrollIntoView({ block: 'nearest' });
    return true;
  }, []);
  useEffect(() => {
    const key = pendingFocusKey.current;
    if (key !== null && focusRowByKey(key)) pendingFocusKey.current = null;
  }, [renderedRows, focusRowByKey]);
  const pageKeys = useMemo(() => pageRows.map((row, idx) => keyOfRow(row, pageOffset + idx)), [pageRows, keyOfRow, pageOffset]);
  const navigate = useCallback((row: Row, fullIndex: number, action: ReturnType<typeof rowKeyAction>): boolean => {
    const navKey = action ? rowNavKeyOf(action) : null;
    if (!navKey) return false;
    const target = targetRowIndex(pageKeys.indexOf(keyOfRow(row, fullIndex)), pageKeys.length, navKey);
    if (target === null) return false;
    const targetKey = pageKeys[target];
    windowState.anchor(target);
    if (!focusRowByKey(targetKey)) {
      pendingFocusKey.current = targetKey;
      windowState.scrollToIndex(target);
    }
    return true;
  }, [focusRowByKey, keyOfRow, pageKeys, windowState]);

  const rowFocusable = Boolean(onRowActivate || onRowCopy || onRowContextMenu);
  const onRow = useCallback((row: Row, index?: number) => {
    const fullIndex = pageOffset + windowState.base + (index ?? 0);
    const extra = rowProps ? rowProps(row, fullIndex) : {};
    return {
      ...extra,
      ...(windowState.active ? { 'data-index': windowState.base + (index ?? 0) } : {}),
      'data-find-row': String(fullIndex),
      ...(activeRowKey !== null && keyOfRow(row, fullIndex) === activeRowKey ? { 'aria-current': 'true' as const } : {}),
      ...(rowFocusable ? { tabIndex: 0 } : {}),
      onClick: (event: ReactMouseEvent<HTMLElement>) => {
        extra.onClick?.(event as ReactMouseEvent<HTMLElement>);
        if (!onRowActivate || event.defaultPrevented) return;
        const target = event.target as HTMLElement;
        if (target.closest(INTERACTIVE_SELECTOR) && target.closest(INTERACTIVE_SELECTOR) !== event.currentTarget) return;
        // 选中文字时不当作点击（复制单元格内容不该打开抽屉）
        const selection = typeof window !== 'undefined' ? window.getSelection?.() : null;
        if (selection && selection.toString().length > 0) return;
        onRowActivate(row);
      },
      onContextMenu: onRowContextMenu
        ? (event: ReactMouseEvent<HTMLElement>) => onRowContextMenu(event, row)
        : extra.onContextMenu,
      onKeyDown: (event: ReactKeyboardEvent<HTMLElement>) => {
        extra.onKeyDown?.(event as ReactKeyboardEvent<HTMLElement>);
        if (event.defaultPrevented || event.target !== event.currentTarget) return;
        const action = rowKeyAction(event);
        if (action === null) return;
        if (action === 'activate') {
          if (!onRowActivate) return;
          event.preventDefault();
          onRowActivate(row);
          return;
        }
        if (action === 'copy') {
          if (!onRowCopy) return;
          event.preventDefault();
          onRowCopy(row);
          return;
        }
        if (action === 'escape') {
          if (!onRowEscape) return;
          event.preventDefault();
          onRowEscape();
          return;
        }
        if (navigate(row, fullIndex, action)) event.preventDefault();
      },
    } as HTMLAttributes<HTMLElement>;
  }, [activeRowKey, keyOfRow, navigate, onRowActivate, onRowContextMenu, onRowCopy, onRowEscape, pageOffset, rowFocusable, rowProps, windowState.active, windowState.base]);

  /* ════ 列装配 ════ */
  const resizableOf = useCallback((column: ConsoleTableColumn<Row>) => column.resizable !== false && column.width !== 'auto', []);
  const tableColumns = useMemo<NonNullable<TableProps<Row>['columns']>>(() => columns.map((column) => {
    const widthKey = widthKeyOf(column.key);
    const width = column.width === 'auto' ? undefined : widthOf(widthKey);
    const interactive = resizableOf(column) && width !== undefined;
    const order = effectiveSort?.key === column.key
      ? (effectiveSort.direction === 'asc' ? 'ascend' as const : 'descend' as const)
      : null;
    const titleText = typeof column.title === 'string' ? column.title : column.key;
    const sortDecor = column.sortKind
      ? {
        sorter: true as const,
        sortIcon: consoleSortIcon,
        sortOrder: order,
        sortDirections: firstSortDirection(column.sortKind) === 'asc'
          ? ['ascend', 'descend', null] as Array<'ascend' | 'descend' | null>
          : ['descend', 'ascend', null] as Array<'ascend' | 'descend' | null>,
        showSorterTooltip: { title: sortCycleLabel(titleText, column.sortKind) },
      }
      : {};
    const baseOnHeaderCell = column.onHeaderCell;
    const {
      sortKind: _sortKind, sortValue: _sortValue, searchText: _searchText, searchable: _searchable,
      widthKey: _widthKey, resizable: _resizable, width: _width, ...antdColumn
    } = column;
    void _sortKind; void _sortValue; void _searchText; void _searchable; void _widthKey; void _resizable; void _width;
    return {
      ...antdColumn,
      key: column.key,
      dataIndex: column.dataIndex ?? column.key,
      ...(column.render === undefined
        ? { render: (value: unknown) => (value === undefined || value === null ? '' : primitiveText(value)) }
        : {}),
      ...(widthsFromColumns
        ? { width: typeof column.width === 'number' ? column.width : undefined }
        : { width }),
      ...sortDecor,
      onHeaderCell: (record: ConsoleTableColumn<Row>, rowIndex?: number) => ({
        ...(baseOnHeaderCell ? baseOnHeaderCell(record as never, rowIndex) : {}),
        ...(interactive ? { 'data-resizable': widthKey } : {}),
        ...(interactive && onHeaderContextMenu
          ? { onContextMenu: (event: ReactMouseEvent<HTMLTableCellElement>) => onHeaderContextMenu(column.key, event) }
          : {}),
        ...(column.sortKind
          ? { role: 'columnheader', 'aria-sort': order === 'ascend' ? 'ascending' : order === 'descend' ? 'descending' : 'none' }
          : {}),
      }),
    } as NonNullable<TableProps<Row>['columns']>[number];
  }), [columns, effectiveSort, onHeaderContextMenu, resizableOf, widthKeyOf, widthOf, widthsFromColumns]);

  const handleChange: TableProps<Row>['onChange'] = (_pagination, _filters, sorter, extra) => {
    if (extra.action !== 'sort') return;
    const single = Array.isArray(sorter) ? sorter[0] : sorter;
    const key = single?.columnKey === undefined || single?.columnKey === null ? null : String(single.columnKey);
    const direction = single?.order === 'ascend' ? 'asc' as const : single?.order === 'descend' ? 'desc' as const : null;
    const next = key && direction ? { key, direction } : null;
    if (sort === 'local') setLocalSort(next);
    else sort.onChange(next);
  };

  /* ════ 状态节点 ════ */
  useCellTitleFallback(containerRef, [renderedRows.length]);
  const hasRows = data.length > 0;
  const emptyNode = (() => {
    if (loading && !hasRows) {
      return <PanelSkeleton rows={density === 'compact' ? 4 : 8} ariaLabel="正在加载表格数据" />;
    }
    if (loadError && !hasRows) {
      return (
        <EmptyState compact={density === 'compact'} description={loadError.title ?? '数据未加载'} hint={loadError.description ?? '请求失败（网络或服务异常），这不代表没有数据。'}>
          {loadError.onRetry ? (
            <Button icon={<ReloadOutlined />} onClick={loadError.onRetry}>重新加载</Button>
          ) : null}
        </EmptyState>
      );
    }
    if (searchState.active && hasRows) {
      return (
        <EmptyState compact={density === 'compact'} description={`没有匹配「${searchState.appliedQuery.trim()}」的行`} hint="查找范围是当前已加载的数据；换个关键词或清除查找。">
          <Button onClick={() => searchState.setQuery('')}>清除查找</Button>
        </EmptyState>
      );
    }
    if (emptyText !== undefined) return emptyText;
    return (
      <EmptyState compact={density === 'compact'} description={emptyDescription ?? '暂无数据'} hint={emptyHint}>
        {emptyActions}
      </EmptyState>
    );
  })();

  const tableComponents = useMemo(
    () => ({ ...(windowState.components ?? {}), header: { cell: resizeCell } }),
    [windowState.components, resizeCell],
  );

  const hasResizableColumn = useMemo(() => columns.some(resizableOf), [columns, resizableOf]);
  const resolvedTableLayout = passthrough.tableLayout ?? (hasResizableColumn ? 'fixed' : undefined);
  const resolvedScroll = useMemo(() => {
    if (!hasUserWidths || scroll?.x !== undefined) {
      return scroll;
    }
    const selectionWidth = passthrough.rowSelection
      ? Number(passthrough.rowSelection.columnWidth ?? 44)
      : 0;
    const expandWidth = passthrough.expandable && passthrough.expandable.showExpandColumn !== false
      ? Number(passthrough.expandable.columnWidth ?? 48)
      : 0;
    let fixedSum = 0;
    let autoCount = 0;
    tableColumns.forEach((col) => {
      if (typeof col.width === 'number') {
        fixedSum += col.width;
      } else {
        autoCount += 1;
      }
    });
    const fixedTotal = fixedSum + selectionWidth + expandWidth;
    if (autoCount > 0) {
      // 含自适应列（width: 'auto'）时，保底铺满容器且为每列预留 ≥180px，彻底消灭 120px 挤压与右侧大白边。
      return { ...scroll, x: Math.max(containerWidth, fixedTotal + autoCount * 180) };
    }
    return { ...scroll, x: fixedTotal };
  }, [containerWidth, hasUserWidths, passthrough.expandable, passthrough.rowSelection, scroll, tableColumns]);

  // 列宽全部复位后清除拖拽期遗留的内联表宽，让未设 scroll.x 的表无缝回到容器自适应宽
  useEffect(() => {
    if (hasUserWidths || scroll?.x !== undefined) return;
    const root = containerRef.current;
    if (!root) return;
    root.querySelectorAll<HTMLTableElement>('.ant-table-container > .ant-table-content > table, .ant-table-container > .ant-table-header > table, .ant-table-container > .ant-table-body > table')
      .forEach((tbl) => {
        if (tbl.style.width) tbl.style.width = '';
        if (tbl.style.minWidth) tbl.style.minWidth = '';
      });
  }, [hasUserWidths, scroll?.x]);

  const showToolbar = searchState.open || toolbar != null || toolbarExtra != null;
  const containerClass = [
    'console-table',
    `console-table--${density}`,
    stickyHeader ? 'is-sticky-header' : '',
    hasUserWidths ? 'console-table--custom-widths' : '',
    loading && hasRows ? 'is-refetching' : '',
    rowFocusable ? 'console-table--interactive' : '',
  ].filter(Boolean).join(' ');

  return (
    <div className={containerClass} data-console-table={tableId} ref={containerRef} aria-busy={loading || undefined}>
      {loadError && hasRows ? (
        <LoadFailureAlert
          className="console-table-load-error"
          title={loadError.title ?? '刷新失败，当前显示的是上次成功加载的数据'}
          description={loadError.description}
          onRetry={loadError.onRetry}
        />
      ) : null}
      {showToolbar ? (
        <div className="console-table-toolbar">
          {toolbar != null ? <div className="console-table-toolbar-main">{toolbar}</div> : null}
          {searchState.open ? (
            <div className="console-table-search">
              <TableSearchBar
                value={searchState.query}
                onChange={searchState.setQuery}
                count={searchState.hitCount}
                onlyMatches={searchState.onlyMatches}
                onOnlyMatchesChange={searchState.setOnlyMatches}
                current={searchState.onlyMatches ? 0 : searchState.hitIndex}
                onPrev={searchState.onlyMatches ? undefined : searchState.prev}
                onNext={searchState.onlyMatches ? undefined : searchState.next}
                onClose={searchState.close}
                pinned={pinned}
                total={sortedData.length}
                scopeLabel={manualPaging ? '本页' : undefined}
                placeholder={searchPlaceholder ?? (pinned ? `在 ${sortedData.length} 行中查找…` : '在表内查找…（Enter 下一处 / Esc 关闭）')}
              />
            </div>
          ) : null}
          {toolbarExtra != null ? <div className="console-table-toolbar-extra">{toolbarExtra}</div> : null}
        </div>
      ) : null}
      <Table<Row>
        {...passthrough}
        tableLayout={resolvedTableLayout}
        size="small"
        rowKey={(row, index) => keyOfRow(row, pageOffset + windowState.base + (index ?? 0))}
        className={className}
        columns={tableColumns}
        dataSource={renderedRows}
        pagination={false}
        onChange={handleChange}
        scroll={resolvedScroll}
        components={tableComponents}
        onRow={onRow}
        rowClassName={(row, index) => {
          const fullIndex = pageOffset + windowState.base + index;
          const state = searchState.rowState(row, fullIndex);
          return [
            'console-table-row',
            rowClassName ? rowClassName(row, fullIndex) : '',
            state === 'hit-current' ? 'find-hit-current' : state === 'hit' ? 'find-hit' : '',
            activeRowKey !== null && keyOfRow(row, fullIndex) === activeRowKey ? 'is-active-row' : '',
          ].filter(Boolean).join(' ');
        }}
        locale={{ emptyText: emptyNode }}
      />
      {page && pagerVisibleOf(page, displayTotal, effectivePageSize) ? (
        <ConsolePager
          size={page.size ?? 'small'}
          className={page.className}
          total={displayTotal}
          page={safePage}
          pageSize={effectivePageSize}
          pageSizeOptions={page.pageSizeOptions}
          summary={page.summary === undefined
            ? (searchState.active && searchState.onlyMatches
              ? `命中 ${displayTotal.toLocaleString()} / 共 ${sortedData.length.toLocaleString()} 条 · 第 ${safePage}/${pageCount} 页 · 每页 ${effectivePageSize} 条`
              : `共 ${displayTotal.toLocaleString()} 条 · 第 ${safePage}/${pageCount} 页 · 每页 ${effectivePageSize} 条`)
            : page.summary}
          showSizeChanger={page.showSizeChanger ?? false}
          showQuickJumper={page.showQuickJumper ?? false}
          showTotal={page.showTotal}
          onChange={changePage}
        />
      ) : null}
    </div>
  );
}

export default ConsoleTable;
