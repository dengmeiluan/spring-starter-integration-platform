import { useCallback, useMemo, useRef, useState } from 'react';
import type { ReactNode } from 'react';
import { Table } from 'antd';
import type { TableProps } from 'antd';
import type { ColumnType } from 'antd/es/table';
import EmptyState from '../EmptyState';
import { TableSearchBar } from '../TableSearchBar';
import { useTableFind } from '../../hooks/useTableFind';
import { ConsolePager, consoleSortIcon, sortCycleLabel } from '../console/tableKit';
import {
  firstSortDirection,
  type SortDirection,
  type SortKind,
} from '../console/tableSort';
import { useColumnWidths } from '../../hooks/useColumnWidths';
import { createHeaderResizeCell } from './HeaderResizeCell';
import { HeaderResizeGrip } from './HeaderResizeGrip';
import { beginHeaderDragResize, beginTableColumnResize } from '../../utils/tableColumnResize';
import { yieldedRowWidths } from '../../utils/panelColumnYield';
import {
  PANEL_COL_MAX_WIDTH,
  PANEL_COL_MIN_WIDTH,
  compareCellValues,
} from '../../features/resource-locator/panelTableView';

/**
 * ConsoleTable —— 全站唯一数据表格组件（2026-12-01 表格架构重构）。
 *
 * <p>此前每张表各自拼装：列宽拖拽（useColumnWidths + createHeaderResizeCell +
 * beginTableColumnResize + 右缘让位）、三态排序（sortIcon/sortDirections/sortOrder +
 * sortCycleLabel）、分页（ConsolePager 或 antd Pagination）、空态（EmptyState / antd
 * Empty）、表头排印、行高密度——同一语义在 13 个 Table 面与 5 个自定义网格里各有一份
 * 实现，一处修完另一处仍漏（用户多次截图实报「这张表怎么又不一样」）。</p>
 *
 * <p>本组件把「列宽、排序、分页、空态、密度、表头手势」收成一份：调用方只声明
 * `columns`（title/key/sortKind/width/render）与 `data`，其余行为由组件统一提供。
 * antd 的其余能力（rowSelection/expandable/onRow/scroll/…）经 props 透传，不重造。</p>
 *
 * <p>表头手势（截图实报「表头拖拽变成选字」的根因修复）：</p>
 * <ul>
 *   <li>整格横拖 = 调列宽（越过 4px 阈值才升级；未移动的点击仍走排序）；</li>
 *   <li>标题尾可见手柄 = 键盘/可发现入口（←/→ ±8、Shift ±24、Home/双击复位）；</li>
 *   <li>表头文字 `user-select:none`（样式层兜底），拖动不再出现橙色选区；</li>
 *   <li>拖动结束吞掉一次 click，避免「拖完又触发排序」。</li>
 * </ul>
 */
export type ConsoleTableDensity = 'list' | 'compact';

export interface ConsoleSortState {
  key: string;
  direction: SortDirection;
}

export type ConsoleTableColumn<Row> = Omit<
  ColumnType<Row>,
  'key' | 'title' | 'sorter' | 'sortOrder' | 'sortDirections' | 'sortIcon' | 'showSorterTooltip' | 'onHeaderCell' | 'width'
> & {
  key: string;
  title: ReactNode;
  /** 排序语义：提供即启用三态排序（首点方向按 kind：文本/状态升序，数值/时间降序）。 */
  sortKind?: SortKind;
  /** 本地/受控排序的取值器；缺省取 dataIndex 或 key 对应字段。 */
  sortValue?: (row: Row) => string | number;
  /** 默认列宽（px）。缺省按首列 200 / 右对齐 100 / 其他 120。 */
  width?: number;
  /** 列宽偏好键（跨表共享记忆时用；缺省 = key）。 */
  widthKey?: string;
  /** 单列关闭拖拽（操作列等）。 */
  resizable?: boolean;
};

export interface ConsoleTablePagination {
  page: number;
  pageSize: number;
  total: number;
  onChange: (page: number, pageSize: number) => void;
  summary?: ReactNode;
  pageSizeOptions?: Array<number | string>;
  showSizeChanger?: boolean;
  showQuickJumper?: boolean;
  /** 服务端已切片时置 true：组件不再本地 slice。 */
  manual?: boolean;
}

export interface ConsoleTableProps<Row>
  extends Omit<TableProps<Row>, 'columns' | 'dataSource' | 'pagination'> {
  /** 稳定标识：列宽偏好命名空间 + 渲染门禁锚点（data-console-table）。 */
  tableId: string;
  columns: ConsoleTableColumn<Row>[];
  data: Row[];
  /** list=主列表 40px 表头；compact=抽屉子表 36px 表头（排印同契约）。 */
  density?: ConsoleTableDensity;
  /** 列宽偏好存储键（默认 infra.consoleTable.<tableId>.colWidths.v1）。 */
  storageKey?: string;
  /**
   * 排序模式：
   * - 'local'：组件内三态本地排序（默认首点方向按 sortKind）；
   * - { value, onChange }：受控（服务端排序/URL 往返），组件只负责表头状态与 caret；
   * - 不传：列上声明的 sortKind 走本地排序。
   */
  sort?: 'local' | { value: ConsoleSortState | null; onChange: (next: ConsoleSortState | null) => void };
  pagination?: false | ConsoleTablePagination;
  emptyText?: ReactNode;
  /** 额外空态提示（如「云侧返回空，不是加载失败」）。 */
  emptyHint?: ReactNode;
  /**
   * 内置「表内查找」（大表快速定位）：给出取值器即接管 Ctrl/⌘+F——命中行原地高亮、
   * 表头上方出现查找条（n/m、上/下一处、Esc 关闭），**不过滤数据**。页面已有自己的
   * 查找/筛选体系时不要传（避免两套同时接管）。
   */
  findTextOf?: (row: Row) => string;
  /** 列宽钳制域。 */
  minColumnWidth?: number;
  maxColumnWidth?: number;
  /** 受控列宽（宿主已有 useColumnWidths 时传入；缺省由组件自持）。 */
  widths?: Record<string, number>;
  /** 受控写入（配合 widths）。 */
  onWidthsChange?: (next: Record<string, number>) => void;
  /** 受控复位（配合 widths）。 */
  onWidthReset?: (key: string) => void;
}

const fallbackWidthOf = <Row,>(column: ConsoleTableColumn<Row>, index: number): number => {
  if (typeof column.width === 'number') {
    return column.width;
  }
  if (index === 0) {
    return 200;
  }
  return column.align === 'right' ? 100 : 120;
};

/** 列 key：显式 key 优先，其次字符串 dataIndex（分组列没有 dataIndex，返回 undefined）。 */
const columnKeyOf = <Row,>(column: ColumnType<Row> | { key?: React.Key; dataIndex?: unknown }): string | undefined => {
  if (column.key !== undefined && column.key !== null) {
    return String(column.key);
  }
  const record = column as { dataIndex?: unknown };
  return typeof record.dataIndex === 'string' ? record.dataIndex : undefined;
};

const sortValueOf = <Row,>(column: ConsoleTableColumn<Row>, row: Row): string => {
  if (column.sortValue) {
    return String(column.sortValue(row));
  }
  const record = row as unknown as Record<string, unknown>;
  const key = typeof column.dataIndex === 'string' ? column.dataIndex : column.key;
  const value = record[key];
  return value === undefined || value === null ? '' : String(value);
};

export function ConsoleTable<Row extends object>({
  tableId,
  columns,
  data,
  density = 'list',
  storageKey,
  sort = 'local',
  pagination = false,
  emptyText,
  emptyHint,
  findTextOf,
  minColumnWidth = PANEL_COL_MIN_WIDTH,
  maxColumnWidth = PANEL_COL_MAX_WIDTH,
  widths,
  onWidthsChange,
  onWidthReset,
  className,
  scroll,
  onChange: onChangeProp,
  locale: localeProp,
  ...tableProps
}: ConsoleTableProps<Row>) {
  const resolvedStorageKey = storageKey ?? `infra.consoleTable.${tableId}.colWidths.v1`;
  const { colWidths, setColumnWidths, resetColumnWidth } = useColumnWidths(resolvedStorageKey);
  const [localSort, setLocalSort] = useState<ConsoleSortState | null>(null);
  const effectiveWidths = widths ?? colWidths;

  const defaultWidths = useMemo(() => {
    const map: Record<string, number> = {};
    columns.forEach((column, index) => {
      map[column.widthKey ?? column.key] = fallbackWidthOf(column, index);
    });
    return map;
  }, [columns]);

  const widthOf = useCallback(
    (key: string) => effectiveWidths[key] ?? defaultWidths[key] ?? 120,
    [defaultWidths, effectiveWidths],
  );
  const commitWidths = useCallback((next: Record<string, number>) => {
    (onWidthsChange ?? setColumnWidths)(next);
  }, [onWidthsChange, setColumnWidths]);
  const resetWidth = useCallback((key: string) => {
    (onWidthReset ?? resetColumnWidth)(key);
  }, [onWidthReset, resetColumnWidth]);

  const resizeCell = useMemo(() => createHeaderResizeCell({
    min: minColumnWidth,
    max: maxColumnWidth,
    widthOf,
    onDragStart: (key, event) => beginTableColumnResize({
      event,
      key,
      baseWidth: widthOf(key),
      minWidth: minColumnWidth,
      maxWidth: maxColumnWidth,
      onCommit: commitWidths,
    }),
    onHeaderMouseDown: (key, event) => beginHeaderDragResize({
      event,
      key,
      minWidth: minColumnWidth,
      maxWidth: maxColumnWidth,
      onCommit: commitWidths,
    }),
    onReset: (key) => resetWidth(key),
    onKeyDown: (key, event) => {
      const cell = (event.currentTarget as HTMLElement).closest('th');
      if (event.key === 'Home') {
        event.preventDefault();
        resetWidth(key);
        return;
      }
      if (event.key !== 'ArrowLeft' && event.key !== 'ArrowRight') {
        return;
      }
      event.preventDefault();
      const base = cell
        ? Math.round(cell.getBoundingClientRect().width)
        : widthOf(key);
      const step = event.shiftKey ? 24 : 8;
      const { next, changed } = yieldedRowWidths({
        row: cell?.parentElement ?? null,
        key,
        px: base + (event.key === 'ArrowRight' ? step : -step),
        min: minColumnWidth,
        max: maxColumnWidth,
      });
      if (changed) {
        setColumnWidths(next);
      }
    },
  }), [commitWidths, maxColumnWidth, minColumnWidth, resetWidth, setColumnWidths, widthOf]);

  const effectiveSort = sort === 'local' ? localSort : sort.value;
  const sortable = columns.some((column) => Boolean(column.sortKind));
  const controlledSort = sort !== 'local';

  const sortedData = useMemo(() => {
    if (controlledSort || !effectiveSort) {
      return data;
    }
    const column = columns.find((candidate) => candidate.key === effectiveSort.key);
    if (!column || !column.sortKind) {
      return data;
    }
    const direction = effectiveSort.direction === 'asc' ? 1 : -1;
    return [...data].sort((a, b) => direction * compareCellValues(
      sortValueOf(column, a),
      sortValueOf(column, b),
    ));
  }, [columns, controlledSort, data, effectiveSort]);

  const page = pagination === false ? null : pagination;
  const pageRows = page && !page.manual
    ? sortedData.slice((page.page - 1) * page.pageSize, page.page * page.pageSize)
    : sortedData;
  const containerRef = useRef<HTMLDivElement>(null);
  // 内置表内查找（大表快速定位）：只在宿主给出取值器时接管 Ctrl+F。
  const find = useTableFind<Row>({
    rows: pageRows,
    rowKey: (row) => {
      const keyProp = typeof tableProps.rowKey === 'string' ? tableProps.rowKey : null;
      return keyProp ? String((row as Record<string, unknown>)[keyProp] ?? '') : JSON.stringify(row);
    },
    cellText: (row) => (findTextOf ? findTextOf(row) : ''),
    containerRef,
    enabled: Boolean(findTextOf),
  });

  const antdColumns = columns.map((column) => {
    const order = effectiveSort?.key === column.key
      ? (effectiveSort.direction === 'asc' ? 'ascend' as const : 'descend' as const)
      : null;
    const sortKind = column.sortKind;
    const sortDirections: Array<'ascend' | 'descend' | null> | undefined = sortKind
      ? (firstSortDirection(sortKind) === 'asc'
        ? ['ascend', 'descend', null]
        : ['descend', 'ascend', null])
      : undefined;
    const titleText = typeof column.title === 'string' ? column.title : column.key;
    const widthKey = column.widthKey ?? column.key;
    const width = widthOf(widthKey);
    // 列只声明 key（无 dataIndex）时，rc-table 取不到单元格值——「消费组」等键列会整列空白。
    // 约定：key 即数据键（实时卡/队列等调用方同源命名）；显式 render 优先，永不覆盖。
    const resolvedDataIndex = column.dataIndex ?? column.key;
    const needsFallbackRender = column.render === undefined
      && typeof column.key === 'string';
    return {
      ...column,
      dataIndex: resolvedDataIndex,
      ...(needsFallbackRender
        ? {
          render: (value: unknown) => {
            if (value === undefined || value === null) return '';
            return typeof value === 'string' || typeof value === 'number' ? value : String(value);
          },
        }
        : {}),
      width,
      ...(sortKind ? {
        sortIcon: consoleSortIcon,
        sortDirections,
        sortOrder: order,
        showSorterTooltip: { title: sortCycleLabel(titleText, sortKind) },
        sorter: (a: Row, b: Row) => compareCellValues(sortValueOf(column, a), sortValueOf(column, b)),
      } : {}),
      onHeaderCell: column.resizable === false ? undefined : () => ({
        'data-resizable': widthKey,
        ...(sortKind ? {
          'aria-sort': order === 'ascend' ? 'ascending' : order === 'descend' ? 'descending' : 'none',
        } : {}),
      }),
    } as NonNullable<TableProps<Row>['columns']>[number];
  });

  const handleChange: TableProps<Row>['onChange'] = (nextPagination, filters, sorter, extra) => {
    if (extra.action === 'sort' && sortable) {
      const single = Array.isArray(sorter) ? sorter[0] : sorter;
      const key = single?.columnKey === undefined || single?.columnKey === null
        ? null
        : String(single.columnKey);
      const direction = single?.order === 'ascend'
        ? 'asc' as const
        : single?.order === 'descend'
          ? 'desc' as const
          : null;
      const next = key && direction ? { key, direction } : null;
      if (sort === 'local') {
        setLocalSort(next);
      } else {
        sort.onChange(next);
      }
    }
    onChangeProp?.(nextPagination, filters, sorter, extra);
  };

  const emptyNode = emptyText ?? (
    <EmptyState
      compact={density === 'compact'}
      description="暂无数据"
      hint={emptyHint}
    />
  );

  return (
    <div className={`console-table console-table--${density}`} data-console-table={tableId} ref={containerRef}>
      {find.findOpen ? (
        <TableSearchBar
          value={find.findQuery}
          onChange={find.setFindQuery}
          count={find.hitCount}
          onlyMatches={false}
          onOnlyMatchesChange={() => undefined}
          placeholder="在表内查找…（Enter 下一处 / Esc 关闭）"
          current={find.hitIndex}
          onPrev={find.prev}
          onNext={find.next}
          onClose={find.close}
        />
      ) : null}
      <Table<Row>
        {...tableProps}
        size="small"
        className={className}
        columns={antdColumns}
        dataSource={pageRows}
        pagination={false}
        onChange={handleChange}
        scroll={scroll}
        components={{ ...(tableProps.components ?? {}), header: { cell: resizeCell } }}
        rowClassName={(row, index) => {
          const state = find.rowState(index);
          const base = typeof tableProps.rowClassName === 'function'
            ? (tableProps.rowClassName as (r: Row, i: number) => string)(row, index)
            : '';
          return [base, state === 'hit-current' ? 'find-hit-current' : state === 'hit' ? 'find-hit' : '']
            .filter(Boolean).join(' ');
        }}
        locale={{ emptyText: emptyNode, ...(localeProp ?? {}) }}
      />
      {page && page.total > page.pageSize ? (
        <ConsolePager
          size="small"
          total={page.total}
          page={page.page}
          pageSize={page.pageSize}
          pageSizeOptions={page.pageSizeOptions}
          summary={page.summary ?? `共 ${page.total} 条`}
          showSizeChanger={page.showSizeChanger ?? false}
          showQuickJumper={page.showQuickJumper ?? false}
          onChange={page.onChange}
        />
      ) : null}
    </div>
  );
}

/**
 * 高级表面（`ConsoleTableSurface`）：列已由宿主自行装配（窗口化 tbody、行选择、
 * 展开诊断、URL/服务端受控排序）时，仍经同一引擎注入——`data-console-table` 锚、
 * `createHeaderResizeCell`、`data-resizable` 列序锚、列宽记忆、统一分页与空态。
 *
 * <p>为什么不直接搬进 `<ConsoleTable>`：连接表/导出预检表的列工厂带列头右键菜单、
 * 上下文菜单与虚拟滚动协议，重写装配层风险远大于收益；而「同一手势/同一列宽语言/
 * 同一空态 + 分页」这四件事才是用户能感知的统一面，由本表面保证。</p>
 */
export interface ConsoleTableSurfaceProps<Row>
  extends Omit<TableProps<Row>, 'columns' | 'pagination'> {
  tableId: string;
  columns: NonNullable<TableProps<Row>['columns']> | undefined;
  /** 行数据；兼容 antd 的 `dataSource`（宿主原本就用这名字）。 */
  data?: Row[];
  dataSource?: Row[];
  density?: ConsoleTableDensity;
  storageKey?: string;
  pagination?: false | ConsoleTablePagination;
  emptyText?: ReactNode;
  emptyHint?: ReactNode;
  minColumnWidth?: number;
  maxColumnWidth?: number;
  widths?: Record<string, number>;
  onWidthsChange?: (next: Record<string, number>) => void;
  onWidthReset?: (key: string) => void;
  /** 列宽偏好键（缺省 = 列的 key/dataIndex）。 */
  widthKeyOf?: (columnKey: string) => string;
  /** 默认宽（缺省 = 列自身 width / 120）。 */
  defaultWidthOf?: (columnKey: string) => number | undefined;
  /** 不参与拖拽的列（缺省：无 key 的列）。 */
  resizableOf?: (columnKey: string) => boolean;
  /**
   * 列宽完全由宿主偏好表托管（连接/资源两张主表）：列定义里的 `width` 已是最终值，
   * 引擎不再覆写宽度，只负责手柄 / 列序锚 / 整格拖拽 / 键盘，提交走 onWidthsChange。
   */
  widthsFromColumns?: boolean;
  /** 列头右键菜单（列管理组）：引擎负责挂载，内容由宿主决定。 */
  onHeaderContextMenu?: (columnKey: string, event: React.MouseEvent<HTMLTableCellElement>) => void;
  /**
   * 列头标题由宿主渲染（含列名提示等）：给出时引擎不再替换 title，只补手柄与列序锚；
   * 宿主的 title 里应留出位置给手柄（见 ColumnTitle）。
   */
  hostRendersTitle?: boolean;
  /** 内置表内查找（同 ConsoleTable）：给出取值器即接管 Ctrl/⌘+F。 */
  findTextOf?: (row: Row) => string;
}

export function ConsoleTableSurface<Row extends object>({
  tableId,
  columns,
  data,
  dataSource,
  density = 'list',
  storageKey,
  pagination = false,
  emptyText,
  emptyHint,
  minColumnWidth = PANEL_COL_MIN_WIDTH,
  maxColumnWidth = PANEL_COL_MAX_WIDTH,
  widths,
  onWidthsChange,
  onWidthReset,
  widthKeyOf,
  defaultWidthOf,
  resizableOf,
  widthsFromColumns = false,
  onHeaderContextMenu,
  hostRendersTitle = false,
  findTextOf,
  className,
  scroll,
  components,
  onChange: onChangeProp,
  locale: localeProp,
  ...tableProps
}: ConsoleTableSurfaceProps<Row>) {
  const resolvedStorageKey = storageKey ?? `infra.consoleTable.${tableId}.colWidths.v1`;
  const owned = useColumnWidths(resolvedStorageKey);
  const effectiveWidths = widths ?? owned.colWidths;
  const keyOf = useCallback(
    (columnKey: string) => (widthKeyOf ? widthKeyOf(columnKey) : columnKey),
    [widthKeyOf],
  );
  /* 默认宽只来自「列显式 width」或宿主给的自适应兜底——两者都没有的列
     （如索引表的「列」）保持自适应：不写宽、不挂手柄，交给布局吃剩余空间。 */
  const defaults = useMemo(() => {
    const map: Record<string, number> = {};
    (columns ?? []).forEach((column) => {
      const columnKey = columnKeyOf(column);
      if (columnKey === undefined) return;
      const fallback = defaultWidthOf?.(String(columnKey))
        ?? (typeof column.width === 'number' ? column.width : undefined);
      if (fallback !== undefined) map[keyOf(String(columnKey))] = fallback;
    });
    return map;
  }, [columns, defaultWidthOf, keyOf]);
  const widthOf = useCallback(
    (key: string): number | undefined => effectiveWidths[key] ?? defaults[key],
    [defaults, effectiveWidths],
  );
  const commitWidths = useCallback((next: Record<string, number>) => {
    (onWidthsChange ?? owned.setColumnWidths)(next);
  }, [onWidthsChange, owned.setColumnWidths]);
  const resetWidth = useCallback((key: string) => {
    (onWidthReset ?? owned.resetColumnWidth)(key);
  }, [onWidthReset, owned.resetColumnWidth]);

  const resizeCell = useMemo(() => createHeaderResizeCell({
    min: minColumnWidth,
    max: maxColumnWidth,
    widthOf: (key: string) => widthOf(key) ?? minColumnWidth,
    onDragStart: (key, event) => beginTableColumnResize({
      event,
      key,
      baseWidth: widthOf(key) ?? minColumnWidth,
      minWidth: minColumnWidth,
      maxWidth: maxColumnWidth,
      onCommit: commitWidths,
    }),
    onHeaderMouseDown: (key, event) => beginHeaderDragResize({
      event,
      key,
      minWidth: minColumnWidth,
      maxWidth: maxColumnWidth,
      onCommit: commitWidths,
    }),
    onCommitWidths: commitWidths,
    onReset: (key) => resetWidth(key),
    onKeyDown: (key, event) => {
      const cell = (event.currentTarget as HTMLElement).closest('th');
      if (event.key === 'Home') {
        event.preventDefault();
        resetWidth(key);
        return;
      }
      if (event.key !== 'ArrowLeft' && event.key !== 'ArrowRight') {
        return;
      }
      event.preventDefault();
      const base = cell ? Math.round(cell.getBoundingClientRect().width) : (widthOf(key) ?? minColumnWidth);
      const step = event.shiftKey ? 24 : 8;
      const { next, changed } = yieldedRowWidths({
        row: cell?.parentElement ?? null,
        key,
        px: base + (event.key === 'ArrowRight' ? step : -step),
        min: minColumnWidth,
        max: maxColumnWidth,
      });
      if (changed) {
        commitWidths(next);
      }
    },
  }), [commitWidths, maxColumnWidth, minColumnWidth, resetWidth, widthOf]);

  const surfaceColumns = (columns ?? []).map((column) => {
    const columnKey = columnKeyOf(column);
    if (columnKey === undefined) {
      return column;
    }
    const widthKey = keyOf(columnKey);
    const width = widthOf(widthKey);
    const resizable = resizableOf ? resizableOf(columnKey) : width !== undefined;
    if (!resizable || width === undefined) {
      return column;
    }
    const baseOnHeaderCell = column.onHeaderCell as
      | ((record: unknown, rowIndex?: number) => React.TdHTMLAttributes<HTMLTableCellElement>)
      | undefined;
    const sortOrder = (column as { sortOrder?: 'ascend' | 'descend' | null }).sortOrder;
    // 宿主自渲染标题时，手柄挂在标题容器尾（ColumnTitle 内预留位），引擎补一个占位
    // span；否则由引擎在 th 内追加（与 ConsoleTable 声明式路径一致）。
    const hasGrip = hostRendersTitle && typeof column.title !== 'string';
    return {
      ...column,
      ...(widthsFromColumns ? {} : { width }),
      title: hostRendersTitle
        ? column.title
        : (
          <span className="ant-col-title-wrap">
            {column.title as React.ReactNode}
            <HeaderResizeGrip
              label={typeof column.title === 'string' ? column.title : columnKey}
              min={minColumnWidth}
              max={maxColumnWidth}
              defaultWidth={width}
              onMouseDown={(event) => beginTableColumnResize({
                event,
                key: widthKey,
                baseWidth: width,
                minWidth: minColumnWidth,
                maxWidth: maxColumnWidth,
                onCommit: commitWidths,
              })}
              onNudge={(next) => commitWidths({ [widthKey]: next })}
              onKeyDown={(event) => {
                const cell = (event.currentTarget as HTMLElement).closest('th');
                if (event.key === 'Home') {
                  event.preventDefault();
                  resetWidth(widthKey);
                  return;
                }
                if (event.key !== 'ArrowLeft' && event.key !== 'ArrowRight') return;
                event.preventDefault();
                const base = cell ? Math.round(cell.getBoundingClientRect().width) : width;
                const step = event.shiftKey ? 24 : 8;
                const { next, changed } = yieldedRowWidths({
                  row: cell?.parentElement ?? null,
                  key: widthKey,
                  px: base + (event.key === 'ArrowRight' ? step : -step),
                  min: minColumnWidth,
                  max: maxColumnWidth,
                });
                if (changed) commitWidths(next);
              }}
            />
          </span>
        ),
      onHeaderCell: ((record: unknown, rowIndex?: number) => ({
        ...(baseOnHeaderCell ? baseOnHeaderCell(record, rowIndex) : {}),
        'data-resizable': widthKey,
        ...(sortOrder
          ? { 'aria-sort': sortOrder === 'ascend' ? 'ascending' : 'descending' }
          : {}),
        ...(onHeaderContextMenu
          ? { onContextMenu: (event: React.MouseEvent<HTMLTableCellElement>) => onHeaderContextMenu(widthKey, event) }
          : {}),
      })) as NonNullable<TableProps<Row>['columns']>[number]['onHeaderCell'],
      ...(hasGrip ? {} : {}),
    } as NonNullable<TableProps<Row>['columns']>[number];
  });

  const page = pagination === false ? null : pagination;
  const containerRef = useRef<HTMLDivElement>(null);
  const find = useTableFind<Row>({
    rows: data ?? dataSource ?? [],
    rowKey: (row) => {
      const keyProp = typeof tableProps.rowKey === 'string' ? tableProps.rowKey : null;
      return keyProp ? String((row as Record<string, unknown>)[keyProp] ?? '') : JSON.stringify(row);
    },
    cellText: (row) => (findTextOf ? findTextOf(row) : ''),
    containerRef,
    enabled: Boolean(findTextOf),
  });
  const emptyNode = emptyText ?? (
    <EmptyState compact={density === 'compact'} description="暂无数据" hint={emptyHint} />
  );

  return (
    <div className={`console-table console-table--${density}`} data-console-table={tableId} ref={containerRef}>
      {find.findOpen ? (
        <TableSearchBar
          value={find.findQuery}
          onChange={find.setFindQuery}
          count={find.hitCount}
          onlyMatches={false}
          onOnlyMatchesChange={() => undefined}
          placeholder="在表内查找…（Enter 下一处 / Esc 关闭）"
          current={find.hitIndex}
          onPrev={find.prev}
          onNext={find.next}
          onClose={find.close}
        />
      ) : null}
      <Table<Row>
        {...tableProps}
        size="small"
        className={className}
        columns={surfaceColumns}
        dataSource={data ?? dataSource ?? []}
        pagination={false}
        onChange={onChangeProp}
        scroll={scroll}
        components={{ ...(components ?? {}), header: { cell: resizeCell } }}
        rowClassName={(row, index) => {
          const state = find.rowState(index);
          const base = typeof tableProps.rowClassName === 'function'
            ? (tableProps.rowClassName as (r: Row, i: number) => string)(row, index)
            : '';
          return [base, state === 'hit-current' ? 'find-hit-current' : state === 'hit' ? 'find-hit' : '']
            .filter(Boolean).join(' ');
        }}
        locale={{ emptyText: emptyNode, ...(localeProp ?? {}) }}
      />
      {page && page.total > page.pageSize ? (
        <ConsolePager
          size="small"
          total={page.total}
          page={page.page}
          pageSize={page.pageSize}
          pageSizeOptions={page.pageSizeOptions}
          summary={page.summary ?? `共 ${page.total} 条`}
          showSizeChanger={page.showSizeChanger ?? false}
          showQuickJumper={page.showQuickJumper ?? false}
          onChange={page.onChange}
        />
      ) : null}
    </div>
  );
}

export default ConsoleTable;
