import { CaretDownFilled, CaretUpFilled } from '@ant-design/icons';
import { Pagination } from 'antd';
import type { ReactNode } from 'react';
import { firstSortDirection, sortCycleLabel } from './tableSort';
import type { SortDirection, SortKind } from './tableSort';

export * from './tableSort';

/** 与 antd 表头一致的排序符号：未排序双三角淡显，选中方向一枚点亮。 */
/** antd Table 列 sortIcon 适配：把受控 sortOrder 映射到统一 SortCaret（表头排序指示器单源）。 */
export function consoleSortIcon({ sortOrder }: { sortOrder?: 'ascend' | 'descend' | null }) {
  return <SortCaret direction={sortOrder === 'ascend' ? 'asc' : sortOrder === 'descend' ? 'desc' : null} />;
}

export function SortCaret({ direction }: { direction: SortDirection | null }) {
  return (
    <span className="console-sort-caret" aria-hidden="true" data-sort={direction ?? 'none'}>
      <CaretUpFilled className={direction === 'asc' ? 'is-active' : undefined} />
      <CaretDownFilled className={direction === 'desc' ? 'is-active' : undefined} />
    </span>
  );
}

/**
 * 受控排序的列属性（2026-12-01 合并重复实现）：`McpAccessPage` / `PipelinePage` /
 * `ResourceLocatorPage` / 连接/资源列工厂此前各写一份 `sortProps(by, title)`——
 * 同一段「按 kind 定首点方向、caret、tooltip、sortOrder」逻辑抄了五份，改一处
 * 其余四处照旧。这里收成唯一实现：宿主只给它当前的排序态与列类型。
 */
export function consoleSortColumnProps(opts: {
  /** 本列的类型（决定首点方向与提示措辞）。 */
  kind: SortKind;
  /** 本列是否处于当前排序，以及方向；非当前列传 null。 */
  current: SortDirection | null;
  /** 无障碍名/提示用的列名。 */
  label: string;
  /** 额外语义（如「数据面没给时间的行恒排最后」），接在循环提示之后。 */
  note?: string;
}) {
  const first = firstSortDirection(opts.kind);
  const second: SortDirection = first === 'asc' ? 'desc' : 'asc';
  const dirOf = (direction: SortDirection) => (direction === 'asc' ? 'ascend' as const : 'descend' as const);
  return {
    /* antd 只有列上存在 sorter 才把 th 视为可排序列（出 has-sorters 类、点击触发
       onChange）。受控排序时真实比较在服务端/页面侧，这里只提供「可排序标记」，
       绝不让 antd 重新排序数据。 */
    sorter: true as const,
    sortIcon: consoleSortIcon,
    /* 三态必须显式声明三段（首点方向按 kind → 反向 → 默认序=null）。2026-12-01 实测：
       此前按 current 收窄成单条，antd 的 nextSortOrder 取不到下一档，已排序列只能
       「升↔默认」两态、反向不可达——与排序契约不符。null 是第三态本身，不可省。 */
    sortDirections: [dirOf(first), dirOf(second), null],
    sortOrder: opts.current
      ? (opts.current === 'asc' ? 'ascend' as const : 'descend' as const)
      : null,
    showSorterTooltip: {
      title: sortCycleLabel(opts.label, opts.kind) + (opts.note ? `；${opts.note}` : ''),
    },
  };
}

export interface ConsolePagerProps {
  /** 总条数（0 时摘要只写 0，不造「每页 N 条」的假承诺）。 */
  total: number;
  /** 1-based 页码。 */
  page: number;
  pageSize: number;
  pageSizeOptions?: Array<number | string>;
  summary?: ReactNode;
  className?: string;
  showSizeChanger?: boolean;
  showQuickJumper?: boolean;
  showTotal?: (total: number, range: [number, number]) => ReactNode;
  /** 密度档：抽屉子表等紧凑面用 small（结构/行为仍是同一分页语言）。 */
  size?: 'small' | 'middle' | 'large';
  onChange: (page: number, pageSize: number) => void;
}

/**
 * 统一分页条：左摘要右翻页，所有列表页共用。
 *
 * <p>此前有三个分页实现（连接 antd Pagination + 摘要 span、资源 antd Pagination +
 * 聚合文本、MCP 审计上一页/下一页按钮 + 文本），视觉与交互各不相同。本组件把
 * 结构与行为收成一份；页面差异只通过 summary / pageSizeOptions / 回调表达。</p>
 */
export function ConsolePager({
  total: totalProp,
  page: pageProp,
  pageSize: pageSizeProp,
  pageSizeOptions,
  summary,
  className,
  showSizeChanger = true,
  showQuickJumper = true,
  showTotal,
  size,
  onChange,
}: ConsolePagerProps) {
  /* 2026-12-01 容错：服务端/中间层任一版本不返回 pageNum/pageSize（mock 演示站、
     旧宿主、代理层剥字段）时，antd Pagination 与摘要各自 toLocaleString() 会整片崩。
     分页器兜底为「已渲染的总量 + 第 1 页 + 默认 20 条」——宁可显示估算也不白屏。 */
  const total = Number.isFinite(totalProp) ? totalProp : 0;
  const page = Number.isFinite(pageProp) && pageProp > 0 ? pageProp : 1;
  const pageSize = Number.isFinite(pageSizeProp) && pageSizeProp > 0 ? pageSizeProp : 20;
  return (
    <div className={`console-pager${className ? ` ${className}` : ''}`}>
      {summary != null ? <span className="console-pager-summary">{summary}</span> : null}
      <Pagination
        current={page}
        total={total}
        pageSize={pageSize}
        pageSizeOptions={pageSizeOptions}
        showSizeChanger={showSizeChanger}
        showLessItems
        size={size}
        showQuickJumper={showQuickJumper}
        showTotal={showTotal}
        onChange={onChange}
      />
    </div>
  );
}
