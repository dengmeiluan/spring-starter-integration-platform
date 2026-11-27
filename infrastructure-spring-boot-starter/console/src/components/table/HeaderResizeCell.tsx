import type { KeyboardEvent, MouseEvent, ReactNode, TdHTMLAttributes } from 'react';
import { HeaderResizeGrip } from './HeaderResizeGrip';

/**
 * antd 表头「右侧可见手柄」单元格工厂（2026-11-27 定义表/导出表收编）。
 *
 * 之前这两族表靠 th 右缘 8px 隐形热区 + th 级 role=separator（可聚焦但看不见手柄）。
 * 本工厂把统一手柄挂进 th：ARIA/文案/键盘/焦点语义全部来自 HeaderResizeGrip，
 * 几何由 `.ant-col-resize-grip` 提供；th 只负责带 `data-resizable`（列序锚）。
 * 手势与键盘回调由宿主注入——让位算法在宿主侧用 yieldedRowWidths 完成。
 */
export interface HeaderResizeCellHandlers {
  /** 手柄拖拽起点（宿主接 beginTableColumnResize）。 */
  onDragStart: (key: string, event: MouseEvent<HTMLSpanElement>) => void;
  /** 双击/Home 复位（清该列偏好）。 */
  onReset: (key: string) => void;
  /** ←/→ 调宽（宿主负责让位提交）。 */
  onKeyDown: (key: string, event: KeyboardEvent<HTMLSpanElement>) => void;
  /** aria-valuenow / tooltip 的当前宽（偏好或默认值）。 */
  widthOf: (key: string) => number;
  min: number;
  max: number;
}

export function createHeaderResizeCell(handlers: HeaderResizeCellHandlers) {
  return function HeaderResizeCell(
    props: TdHTMLAttributes<HTMLTableCellElement> & { children?: ReactNode },
  ) {
    const { children, ...rest } = props;
    const record = rest as Record<string, unknown>;
    const key = typeof record['data-resizable'] === 'string' ? (record['data-resizable'] as string) : '';
    const label = typeof children === 'string' && children.trim() ? children : '列';
    return (
      <th {...(rest as TdHTMLAttributes<HTMLTableCellElement>)}>
        {children}
        {key ? (
          <HeaderResizeGrip
            label={label}
            min={handlers.min}
            max={handlers.max}
            defaultWidth={handlers.widthOf(key)}
            onMouseDown={(event) => handlers.onDragStart(key, event)}
            onNudge={() => handlers.onReset(key)}
            onKeyDown={(event) => handlers.onKeyDown(key, event)}
          />
        ) : null}
      </th>
    );
  };
}
