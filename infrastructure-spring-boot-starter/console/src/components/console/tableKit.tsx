import { CaretDownFilled, CaretUpFilled } from '@ant-design/icons';
import { Pagination } from 'antd';
import type { ReactNode } from 'react';
import type { SortDirection } from './tableSort';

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
  total,
  page,
  pageSize,
  pageSizeOptions,
  summary,
  className,
  showSizeChanger = true,
  showQuickJumper = true,
  showTotal,
  size,
  onChange,
}: ConsolePagerProps) {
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
