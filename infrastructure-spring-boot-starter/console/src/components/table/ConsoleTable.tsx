import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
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
import { beginHeaderDragResize, beginTableColumnResize } from '../../utils/tableColumnResize';
import { yieldedPanelWidths } from '../../utils/panelColumnYield';
import { useCellTitleFallback } from '../../hooks/useCellTitleFallback';
import { fitColumnWidths } from '../../features/table-align/fitColumnWidths';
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
  /* 2026-12-02 收编：此前引擎只转交 8 个字段，`className` / `showTotal` / `size`
     缺席，四个宿主只能把 `<ConsolePager>` 摆到引擎外——同一个组件的两套接入方式。
     补齐这三项后宿主不必再自渲染分页条。 */
  /** 分页条附加类名（粘底 / 对齐等站点样式）。 */
  className?: string;
  /** 自定义「当前区间 / 总数」文案（缺省由 antd 出）。 */
  showTotal?: (total: number, range: [number, number]) => ReactNode;
  /** 密度档：抽屉子表等紧凑面用 small。 */
  size?: 'small' | 'middle' | 'large';
  /**
   * 分页条何时出现：`overflow`（缺省，超过一页才出）/ `always`（有数据就出）/
   * `never`（宿主自己控显隐，仍走引擎渲染）。此前这条判断散在宿主 `total > pageSize`。
   */
  visibility?: 'overflow' | 'always' | 'never';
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
  /** 页面已用 useTableFind 接管查找时置 true（避免两套查找条）。 */
  disableFind?: boolean;
  /** 列宽钳制域。 */
  minColumnWidth?: number;
  maxColumnWidth?: number;
  /** 受控列宽（宿主已有 useColumnWidths 时传入；缺省由组件自持）。 */
  widths?: Record<string, number>;
  /** 受控写入（配合 widths）。 */
  onWidthsChange?: (next: Record<string, number>) => void;
  /** 受控复位（配合 widths）。 */
  onWidthReset?: (key: string) => void;
  /** 声明列宽放不下时按容器等比收缩（用户手动调过则让位，允许横滚）。 */
  fitToContainer?: boolean;
  /** `fitToContainer` 收缩时的按列下限（短枚举/标识列不被裁成同前缀，如格式列 PROPERTIES）。 */
  minWidthOf?: (columnKey: string) => number | undefined;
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

/**
 * 表内查找的默认取值器（2026-12-02 合并重复实现）：17 张表此前各写一句
 * `Object.values(row).join(' ')` 变体，个别表还漏了嵌套对象/数组列。默认改为
 * 「按**当前列**取值并拍平」，与用户看到的单元格一致——行里的内部字段（id、
 * 路由参数）不会因为 `Object.values` 被误命中。宿主只有在需要**排除**某些列
 * （如长文本、二进制摘要）时才传 `findTextOf`。
 */
function findTextByColumns<Row>(
  columns: Array<{ key?: React.Key; dataIndex?: unknown; widthKey?: string }>,
  row: Row,
): string {
  const record = row as unknown as Record<string, unknown>;
  const parts: string[] = [];
  const push = (value: unknown): void => {
    if (value === null || value === undefined) return;
    if (Array.isArray(value)) { value.forEach(push); return; }
    if (typeof value === 'object') { Object.values(value as Record<string, unknown>).forEach(push); return; }
    parts.push(String(value));
  };
  columns.forEach((column) => {
    const key = typeof column.dataIndex === 'string'
      ? column.dataIndex
      : typeof column.key === 'string' ? column.key : column.widthKey;
    if (typeof key === 'string' && key) push(record[key]);
  });
  return parts.join(' ');
}


/**
 * 表格引擎基座（2026-12-01 合并重复实现：`ConsoleTable` 与 `ConsoleTableSurface`
 * 曾各自抄一份列宽/查找/手柄/空态，一行改动要在两处落地，正是「表格不统一」的根）。
 *
 * <p>基座只提供**所有表格都必须一致**的能力：列宽偏好 + 手柄注入 + 表内查找 +
 * 行查找类名 + 空态。两个导出只保留各自的差异——
 * `ConsoleTable` = 三态排序 + 分页；`ConsoleTableSurface` = 宿主自装列。</p>
 */
function useTableEngineBase<Row extends object>(opts: {
  storageKey: string;
  rows: Row[];
  rowKeyOf: (row: Row) => string;
  findTextOf?: (row: Row) => string;
  /** 默认查找口径的取值列（缺省=不启用；由两个导出各自传入自己的列）。 */
  findColumns?: Array<{ key?: React.Key; dataIndex?: unknown; widthKey?: string }>;
  /** 页面已用 useTableFind 接管（窗口化表要按全量序补偿）时置 true，避免两套查找条。 */
  disableFind?: boolean;
  minColumnWidth: number;
  maxColumnWidth: number;
  widths?: Record<string, number>;
  onWidthsChange?: (next: Record<string, number>) => void;
  onWidthReset?: (key: string) => void;
  defaults: Record<string, number>;
  columnKeys: string[];
  keyOf: (columnKey: string) => string;
  /** 单列关闭拖拽的判定（`ConsoleTable` 用 resizable===false）。 */
  resizableOf?: (columnKey: string) => boolean;
  /** 容器放不下声明列宽时等比收缩（用户手动调过则让位给偏好，允许横滚）。 */
  fitToContainer?: boolean;
  minWidthOf?: (columnKey: string) => number | undefined;
}) {
  // 解构一次：useMemo/useCallback 的依赖表得以逐项列出（lint 要求；也不因宿主
  // 每次渲染传入新对象而整表重建手柄）。
  const {
    columnKeys, defaults, keyOf, minColumnWidth, maxColumnWidth,
  } = opts;
  const owned = useColumnWidths(opts.storageKey);
  const effectiveWidths = opts.widths ?? owned.colWidths;
  const containerRef = useRef<HTMLDivElement>(null);
  /* 容器宽（fitToContainer 才订阅）：列宽声明放不下时按容器等比收缩
     ——配置中心 1024 档曾横滚 198px（旧自绘网格有 fitCcColWidths，收编后丢失）。
     2026-12-02：目标宽预留 16px——表体内容的竖向滚动条住在 .ant-table-content 里，
     外层 clientWidth 不含这笔开销；不预留时收缩结果恰好比可视宽多 15px，横滚条
     依旧常驻。不能改为量 .ant-table-content.clientWidth：滚动条出现/消失会让
     宽度往复（收缩→条消失→变宽→再溢出），形成振荡。 */
  const SCROLLBAR_RESERVE = 16;
  const [containerWidth, setContainerWidth] = useState(0);
  useEffect(() => {
    const el = containerRef.current;
    if (!el || !opts.fitToContainer) return;
    const measure = () => setContainerWidth(Math.max(0, el.clientWidth - SCROLLBAR_RESERVE));
    measure();
    if (typeof ResizeObserver === 'undefined') return;
    const observer = new ResizeObserver(measure);
    observer.observe(el);
    return () => observer.disconnect();
  }, [opts.fitToContainer]);
  const fittedWidths = opts.fitToContainer
    ? fitColumnWidths(
        defaults,
        containerWidth,
        minColumnWidth,
        effectiveWidths,
        opts.minWidthOf
          ? Object.fromEntries(columnKeys.map((key) => [keyOf(key), opts.minWidthOf!(key) ?? 0]))
          : undefined,
      )
    : null;
  const widthOf = useCallback(
    (key: string) => fittedWidths?.[key]
      ?? effectiveWidths[key]
      ?? opts.defaults[key]
      ?? opts.minColumnWidth,
    [fittedWidths, effectiveWidths, opts.defaults, opts.minColumnWidth],
  );
  const commitWidths = useCallback((next: Record<string, number>) => {
    (opts.onWidthsChange ?? owned.setColumnWidths)(next);
  }, [opts.onWidthsChange, owned.setColumnWidths]);
  const resetWidth = useCallback((key: string) => {
    (opts.onWidthReset ?? owned.resetColumnWidth)(key);
  }, [opts.onWidthReset, owned.resetColumnWidth]);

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
      const step = event.shiftKey ? 24 : 8;
      /* 2026-12-01 修复（用户实报「键盘调首列，右邻两列被改、自己不动」）：
         ① 列序必须来自声明（columnKeys），不能从 DOM 取——antd 冻结列的 thead 会复制
            固定列 th，`cell.parentElement.children` 只含固定列副本，index 错位；
         ② 固定列（ant-table-cell-fix-left）不参与让位，冻结区宽度由 antd sticky 托管；
         ③ 基准宽必须与邻列同空间（偏好 widthOf）——此前目标列取 DOM 渲染宽（含宽屏
            填充），邻列取偏好宽，+8 被放大成 +21/被分摊到多列；
         ④ Home 与 ←/→ 互逆：本列回默认宽，让位量经同一算法还给右邻（此前只清本列
            偏好，右邻永久卡在被压缩态，用户按 Home 后整排仍歪）。 */
      const fixedKeys = new Set(
        Array.from((cell?.parentElement as HTMLElement | null)?.children ?? [])
          .filter((el) => el.classList.contains('ant-table-cell-fix-left'))
          .map((el) => el.getAttribute('data-resizable') ?? '')
          .filter(Boolean),
      );
      const movable = columnKeys
        .filter((k) => k && !fixedKeys.has(keyOf(k)))
        .map((k) => keyOf(k));
      const index = movable.indexOf(key);
      const wantsWidth = event.key === 'Home'
        ? defaults[key]
        : (event.key === 'ArrowLeft' || event.key === 'ArrowRight')
          ? (widthOf(key) ?? minColumnWidth) + (event.key === 'ArrowRight' ? step : -step)
          : undefined;
      if (wantsWidth === undefined) {
        return;
      }
      event.preventDefault();
      if (index < 0) {
        if (event.key === 'Home') {
          resetWidth(key);
          return;
        }
        commitWidths({
          ...effectiveWidths,
          [key]: Math.min(maxColumnWidth, Math.max(minColumnWidth, wantsWidth)),
        });
        return;
      }
      const { next, changed } = yieldedPanelWidths({
        keys: movable,
        widths: movable.map((k) => widthOf(k) ?? minColumnWidth),
        index,
        px: wantsWidth,
        min: minColumnWidth,
        max: maxColumnWidth,
      });
      if (changed) commitWidths(next);
    },
  }), [commitWidths, columnKeys, defaults, effectiveWidths, keyOf, maxColumnWidth, minColumnWidth, resetWidth, widthOf]);

  const find = useTableFind<Row>({
    rows: opts.rows,
    rowKey: opts.rowKeyOf,
    cellText: (row) => (opts.findTextOf
      ? opts.findTextOf(row)
      : findTextByColumns(opts.findColumns ?? [], row)),
    containerRef,
    /* 2026-12-02：默认启用——大表快速定位是每张表都该有的产品能力，不该由宿主
       逐个记得接线（此前 17 张表各写一份取值器，新增的表就漏）。宿主给
       findTextOf 只在需要纠正取值口径时。只要表里还有非「操作/空标题」列就启用
       （旧条件是「有 findTextOf 或列数>0」，对纯 render 列的表恒假，Ctrl+F 静默无效）。 */
    enabled: !opts.disableFind && (opts.findTextOf != null || (opts.findColumns ?? [])
      .some((column) => {
        const title = (column as { title?: unknown }).title;
        return typeof title === 'string' ? title.trim().length > 0 : title != null;
      })),
  });

  const withFindClass = useCallback((index: number, base: string) => {
    const state = find.rowState(index);
    return [base, state === 'hit-current' ? 'find-hit-current' : state === 'hit' ? 'find-hit' : '']
      .filter(Boolean).join(' ');
  }, [find]);

  return { containerRef, widthOf, resizeCell, find, withFindClass };
}

/** 列 key：显式 key 优先，其次字符串 dataIndex（分组列没有 dataIndex，返回 undefined）。 */
const columnKeyOf = <Row,>(column: ColumnType<Row> | { key?: React.Key; dataIndex?: unknown }): string | undefined => {
  if (column.key !== undefined && column.key !== null) {
    return String(column.key);
  }
  const record = column as { dataIndex?: unknown };
  return typeof record.dataIndex === 'string' ? record.dataIndex : undefined;
};

/** 列 dataIndex：分组列没有该字段，统一经此取出（直接访问会被联合类型拒绝）。 */
const columnDataIndexOf = (column: unknown): unknown =>
  (column as { dataIndex?: unknown }).dataIndex;

const sortValueOf = <Row,>(column: ConsoleTableColumn<Row>, row: Row): string => {
  if (column.sortValue) {
    return String(column.sortValue(row));
  }
  const record = row as unknown as Record<string, unknown>;
  const key = typeof column.dataIndex === 'string' ? column.dataIndex : column.key;
  const value = record[key];
  return value === undefined || value === null ? '' : String(value);
};

/**
 * 统一渲染外壳（2026-12-02 合并重复实现）：`ConsoleTable` 与 `ConsoleTableSurface`
 * 尾部曾各自逐字重复一遍「查找条 + Table + 空态 + 分页条」的 JSX（约 45 行 × 2）。
 * 两个导出只在**列如何装配**上不同，渲染外壳必须是同一份——否则外壳层任何一致
 * 性修正（分页显隐条件、查找条占位、空态、行查找类）都要改两遍。
 */
/**
 * 分页条显隐的唯一判断。
 *
 * <p>2026-12-02 收编：此前「什么时候出分页条」散在每个宿主里手写
 * `total > pageSize` / `filtered.length > pageSize`，同一语义多种写法。
 * 收到这里一处，宿主不再判断。</p>
 */
function pagerVisibleOf(page: ConsoleTablePagination): boolean {
  const visibility = page.visibility ?? 'overflow';
  if (visibility === 'never') return false;
  if (visibility === 'always') return page.total > 0;
  return page.total > page.pageSize;
}

function ConsoleTableShell<Row extends object>({
  tableId,
  density,
  containerRef,
  find,
  withFindClass,
  resizeCell,
  className,
  columns,
  dataSource,
  onChange,
  scroll,
  components,
  emptyText,
  emptyHint,
  localeProp,
  rowClassNameProp,
  page,
  tableProps,
}: {
  tableId: string;
  density: ConsoleTableDensity;
  containerRef: React.RefObject<HTMLDivElement | null>;
  find: ReturnType<typeof useTableFind<Row>>;
  withFindClass: (index: number, base: string) => string;
  resizeCell: ReturnType<typeof createHeaderResizeCell>;
  className?: string;
  columns: NonNullable<TableProps<Row>['columns']>;
  dataSource: Row[];
  onChange: TableProps<Row>['onChange'];
  scroll: TableProps<Row>['scroll'];
  components: TableProps<Row>['components'];
  emptyText?: ReactNode;
  emptyHint?: ReactNode;
  localeProp?: TableProps<Row>['locale'];
  rowClassNameProp?: TableProps<Row>['rowClassName'];
  page: ConsoleTablePagination | null;
  tableProps: Omit<TableProps<Row>, 'columns' | 'dataSource' | 'pagination' | 'onChange' | 'scroll' | 'components' | 'locale' | 'rowClassName'>;
}) {
  /* 统一引擎职责：单行省略后的「全文可查看」兜底（被截单元格自动补 title）。 */
  useCellTitleFallback(containerRef, [dataSource.length]);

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
        columns={columns}
        dataSource={dataSource}
        pagination={false}
        onChange={onChange}
        scroll={scroll}
        components={{ ...(components ?? {}), header: { cell: resizeCell } }}
        rowClassName={(row, index) => withFindClass(
          index,
          typeof rowClassNameProp === 'function'
            ? (rowClassNameProp as (r: Row, i: number) => string)(row, index)
            : '',
        )}
        locale={{ emptyText: emptyNode, ...(localeProp ?? {}) }}
      />
      {page && pagerVisibleOf(page) ? (
        <ConsolePager
          size={page.size ?? 'small'}
          className={page.className}
          total={page.total}
          page={page.page}
          pageSize={page.pageSize}
          pageSizeOptions={page.pageSizeOptions}
          /* 显式 null 表示「不要摘要」，undefined 才落到默认文案。
             此前用 `??` 把 null 一并吃掉，宿主无法关闭摘要行。 */
          summary={page.summary === undefined ? `共 ${page.total} 条` : page.summary}
          showSizeChanger={page.showSizeChanger ?? false}
          showQuickJumper={page.showQuickJumper ?? false}
          showTotal={page.showTotal}
          onChange={page.onChange}
        />
      ) : null}
    </div>
  );
}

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
  disableFind = false,
  minColumnWidth = PANEL_COL_MIN_WIDTH,
  maxColumnWidth = PANEL_COL_MAX_WIDTH,
  minWidthOf,
  widths,
  onWidthsChange,
  onWidthReset,
  className,
  scroll,
  onChange: onChangeProp,
  locale: localeProp,
  fitToContainer = false,
  ...tableProps
}: ConsoleTableProps<Row>) {
  /* 2026-12-02 收编：声明式入口不再自建一套列装配。此前 ConsoleTable 与
     ConsoleTableSurface 各调一次引擎、各写一份列装饰（宽/手柄/排序/查找/空态
     同一语义两处实现，改一处另一处照旧）。本函数只保留它独有的三件事——
     ① 本地三态排序态；② 按 pagination.manual 决定是否本地切片；③ 按列序兜底默认宽。
     其余（引擎、data-console-table 锚、手柄注入、表内查找、空态、分页条）
     全部委托 ConsoleTableSurface。 */
  const [localSort, setLocalSort] = useState<ConsoleSortState | null>(null);
  const controlledSort = sort !== 'local';
  const effectiveSort = sort === 'local' ? localSort : sort.value;
  const sortable = columns.some((column) => Boolean(column.sortKind));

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

  /* 操作列等 resizable===false 的列不许长出拖拽手柄。Surface 的缺省判据是
     「有宽即可拖」，故必须显式传；否则收编后操作列会突然多出手柄（用户可见回归）。 */
  const resizableOf = useCallback(
    (columnKey: string) => !columns.some(
      (candidate) => candidate.key === columnKey && candidate.resizable === false,
    ),
    [columns],
  );

  const surfaceColumns = useMemo<ConsoleSurfaceColumn<Row>[]>(
    () => columns.map((column, index) => ({
      ...column,
      /* 宽度收口：不可拖拽列也要保住旧口径默认宽（首列 200 / 右对齐 100 / 其他 120），
         否则交给 antd 自适应会与相邻表不一致。 */
      width: column.width ?? fallbackWidthOf(column, index),
      ...(column.sortKind
        ? {
          sortOrder: effectiveSort?.key === column.key
            ? (effectiveSort.direction === 'asc' ? 'ascend' as const : 'descend' as const)
            : null,
          /* 数据已在本层排好，只让 antd 出可排序标记。 */
          sortExternal: true,
        }
        : {}),
    })),
    [columns, effectiveSort],
  );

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

  return (
    <ConsoleTableSurface<Row>
      {...tableProps}
      tableId={tableId}
      columns={surfaceColumns}
      data={pageRows}
      density={density}
      storageKey={storageKey}
      pagination={page ?? false}
      emptyText={emptyText}
      emptyHint={emptyHint}
      findTextOf={findTextOf}
      disableFind={disableFind}
      minColumnWidth={minColumnWidth}
      maxColumnWidth={maxColumnWidth}
      minWidthOf={minWidthOf}
      resizableOf={resizableOf}
      fitToContainer={fitToContainer}
      widths={widths}
      onWidthsChange={onWidthsChange}
      onWidthReset={onWidthReset}
      className={className}
      scroll={scroll}
      onChange={handleChange}
      locale={localeProp}
    />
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
/**
 * Surface 列：antd 原生列 + 可选排序语义（2026-12-02 统一）。
 * 此前 sortKind 只在声明式 `ConsoleTable` 里被消费，Surface 宿主（配置四面板/审计/
 * 监听者等）走 antd 原生列根本读不到——同一引擎两个入口排序能力不对等。
 */
export type ConsoleSurfaceColumn<Row> = NonNullable<TableProps<Row>['columns']>[number] & {
  sortKind?: SortKind;
  sortValue?: (row: Row) => string | number;
  /** 排序态已由宿主托管（列自带 sortOrder）：只出可排序标记，不用比较函数重排数据。 */
  sortExternal?: boolean;
};

export interface ConsoleTableSurfaceProps<Row>
  extends Omit<TableProps<Row>, 'columns' | 'pagination'> {
  tableId: string;
  columns: ConsoleSurfaceColumn<Row>[] | undefined;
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
  /** 声明列宽放不下时按容器等比收缩（用户手动调过则让位，允许横滚）。 */
  fitToContainer?: boolean;
  /** `fitToContainer` 收缩时的按列下限（短枚举/标识列不被裁成同前缀）。 */
  minWidthOf?: (columnKey: string) => number | undefined;
  /** 不参与拖拽的列（缺省：无 key 的列）。 */
  resizableOf?: (columnKey: string) => boolean;
  /**
   * 列宽完全由宿主偏好表托管（连接/资源两张主表）：列定义里的 `width` 已是最终值，
   * 引擎不再覆写宽度，只负责手柄 / 列序锚 / 整格拖拽 / 键盘，提交走 onWidthsChange。
   */
  widthsFromColumns?: boolean;
  /** 列头右键菜单（列管理组）：引擎负责挂载，内容由宿主决定。 */
  onHeaderContextMenu?: (columnKey: string, event: React.MouseEvent<HTMLTableCellElement>) => void;
  /** 内置表内查找（默认启用，按列取值；传此值可纠正取值口径）。 */
  findTextOf?: (row: Row) => string;
  /** 页面已用 useTableFind 接管查找时置 true（窗口化表按全量序补偿时用）。 */
  disableFind?: boolean;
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
  fitToContainer = false,
  minWidthOf,
  onHeaderContextMenu,
  findTextOf,
  disableFind = false,
  className,
  scroll,
  components,
  onChange: onChangeProp,
  locale: localeProp,
  ...tableProps
}: ConsoleTableSurfaceProps<Row>) {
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
  const surfaceData = data ?? dataSource ?? [];
  const engine = useTableEngineBase<Row>({
    storageKey: storageKey ?? `infra.consoleTable.${tableId}.colWidths.v1`,
    rows: surfaceData,
    rowKeyOf: (row) => {
      const keyProp = typeof tableProps.rowKey === 'string' ? tableProps.rowKey : null;
      return keyProp ? String((row as Record<string, unknown>)[keyProp] ?? '') : JSON.stringify(row);
    },
    findTextOf,
    disableFind,
    findColumns: (columns ?? []) as Array<{ key?: React.Key; dataIndex?: unknown }>,
    minColumnWidth,
    maxColumnWidth,
    widths,
    onWidthsChange,
    onWidthReset,
    defaults,
    columnKeys: (columns ?? []).map((column) => String(columnKeyOf(column) ?? '')),
    keyOf,
    fitToContainer,
    minWidthOf,
  });
  const { containerRef, widthOf, resizeCell, find, withFindClass } = engine;

  const surfaceColumns = (columns ?? []).map((column) => {
    const columnKey = columnKeyOf(column);
    if (columnKey === undefined) {
      return column;
    }
    const widthKey = keyOf(columnKey);
    const width = widthOf(widthKey);
    const resizable = resizableOf ? resizableOf(columnKey) : width !== undefined;
    /* 键列取值兜底（2026-12-01 实测：消费组名列整列空白）。收编进委托链时曾整块丢失，
       2026-12-02 补回：列只声明 key 时 rc-table 取不到单元格值。约定 key 即数据键；
       显式 render 优先，兜底 render 永不覆盖调用方渲染。 */
    const resolvedDataIndex = columnDataIndexOf(column) ?? column.key;
    const dataDecor = {
      dataIndex: resolvedDataIndex,
      ...(column.render === undefined
        ? {
          render: (value: unknown) => {
            if (value === undefined || value === null) return '';
            return typeof value === 'string' || typeof value === 'number' ? value : String(value);
          },
        }
        : {}),
    };
    const baseOnHeaderCell = column.onHeaderCell as
      | ((record: unknown, rowIndex?: number) => React.TdHTMLAttributes<HTMLTableCellElement>)
      | undefined;
    const order = (column as { sortOrder?: 'ascend' | 'descend' | null }).sortOrder;
    const surfaceSortKind = (column as ConsoleSurfaceColumn<Row>).sortKind;
    const surfaceSortValue = (column as ConsoleSurfaceColumn<Row>).sortValue;
    const surfaceSortExternal = (column as ConsoleSurfaceColumn<Row>).sortExternal === true;
    const cellValueOf = (row: Row): string => {
      if (surfaceSortValue) return String(surfaceSortValue(row));
      const declared = columnDataIndexOf(column);
      const dataIndex = typeof declared === 'string' ? declared : columnKey;
      return String((row as Record<string, unknown>)[dataIndex] ?? '');
    };
    /* 排序装饰（2026-12-02）：与声明式 ConsoleTable 同一套判据——列声明 sortKind
       即启用三态本地排序；取值器 sortValue 优先，缺省取 dataIndex/key 字段。
       与宽度/手柄解耦：无列宽或不可拖拽的列同样要出排序标记（此前提前 return
       让审计表等无宽列点表头无反应）。 */
    const sortDecor = surfaceSortKind
      ? {
        sortIcon: consoleSortIcon,
        sortOrder: order,
        sortDirections: firstSortDirection(surfaceSortKind) === 'asc'
          ? ['ascend', 'descend', null] as const
          : ['descend', 'ascend', null] as const,
        showSorterTooltip: { title: sortCycleLabel(typeof column.title === 'string' ? column.title : columnKey, surfaceSortKind) },
        /* sortExternal：数据已由入口排好（compareCellValues 口径），再给比较函数会被 antd 按字符串二次重排（9/10/11 → 10/11/9）。 */
        ...(surfaceSortExternal
          ? { sorter: true as const }
          : { sorter: (a: Row, b: Row) => compareCellValues(cellValueOf(a), cellValueOf(b)) }),
      }
      : {};
    /* aria-sort 在列声明 sortKind 时恒写三态：antd 原生不产出 aria-sort，缺省态也要写 'none'，
       否则读屏用户不知道「这列可排序、当前未排」。 */
    const sortAria = surfaceSortKind
      ? { 'aria-sort': order === 'ascend' ? 'ascending' : order === 'descend' ? 'descending' : 'none' }
      : {};
    const interactive = resizable && width !== undefined;
    const handleDecor = interactive
      ? {
        'data-resizable': widthKey,
        ...(onHeaderContextMenu
          ? { onContextMenu: (event: React.MouseEvent<HTMLTableCellElement>) => onHeaderContextMenu(widthKey, event) }
          : {}),
      }
      : {};
    /* 2026-12-01 单源：手柄只在 header.cell 工厂挂一次（不再在列 title 里注入第二个）。
       历史上两条路径并存，同一 th 出现 2 个重叠手柄 → 拖错列、末列被撑宽（用户实报）。 */
    const hasHeaderDecor = Boolean(surfaceSortKind) || interactive;
    return {
      ...column,
      ...dataDecor,
      ...sortDecor,
      ...(interactive && !widthsFromColumns ? { width } : {}),
      ...(hasHeaderDecor
        ? {
          onHeaderCell: ((record: unknown, rowIndex?: number) => ({
            ...(baseOnHeaderCell ? baseOnHeaderCell(record, rowIndex) : {}),
            ...handleDecor,
            ...sortAria,
          })) as NonNullable<TableProps<Row>['columns']>[number]['onHeaderCell'],
        }
        : {}),
    } as NonNullable<TableProps<Row>['columns']>[number];
  });

  const page = pagination === false ? null : pagination;

  return (
    <ConsoleTableShell<Row>
      tableId={tableId}
      density={density}
      containerRef={containerRef}
      find={find}
      withFindClass={withFindClass}
      resizeCell={resizeCell}
      className={className}
      columns={surfaceColumns}
      dataSource={surfaceData}
      onChange={onChangeProp}
      scroll={scroll}
      components={components}
      emptyText={emptyText}
      emptyHint={emptyHint}
      localeProp={localeProp}
      rowClassNameProp={tableProps.rowClassName}
      page={page}
      tableProps={tableProps}
    />
  );
}

export default ConsoleTable;
