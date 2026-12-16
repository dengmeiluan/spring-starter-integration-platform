import type { KeyboardEvent, MouseEvent, ReactNode, TdHTMLAttributes } from 'react';
import { HeaderResizeGrip } from './HeaderResizeGrip';
import { beginHeaderDragResize } from '../../utils/tableColumnResize';

/**
 * antd 表头「右侧可见手柄」单元格工厂（2026-11-27 定义表/导出表收编）。
 *
 * 之前这两族表靠 th 右缘 8px 隐形热区 + th 级 role=separator（可聚焦但看不见手柄）。
 * 本工厂把统一手柄挂进 th：ARIA/文案/键盘/焦点语义全部来自 HeaderResizeGrip，
 * 几何由 `.ant-col-resize-grip` 提供；th 只负责带 `data-resizable`（列序锚）。
 * 手势与键盘回调由宿主注入——让位算法在宿主侧用 yieldedRowWidths 完成。
 *
 * 2026-12-01（用户截图实报「拖拽变选字」）：表头增加整格拖拽入口。手柄仍是
 * 键盘/可发现入口；鼠标在表头文字上横拖也会进入 resize（越过阈值才升级），
 * 未移动的点击仍归排序。表头 `user-select:none` 由样式层统一兜底。
 */
export interface HeaderResizeCellHandlers {
  /** 手柄拖拽起点（宿主接 beginTableColumnResize）。 */
  onDragStart: (key: string, event: MouseEvent<HTMLSpanElement>) => void;
  /**
   * 整格拖拽起点；缺省时由组件按 onDragFallback 兜底（无则只有手柄可拖）。
   * ConsoleTable 传入显式实现；手柄右缘之外的整格语义由共享工具保证。
   */
  onHeaderMouseDown?: (key: string, event: MouseEvent<HTMLTableCellElement>) => void;
  /** 双击/Home 复位（清该列偏好）。 */
  onReset: (key: string) => void;
  /** ←/→ 调宽（宿主负责让位提交）。 */
  onKeyDown: (key: string, event: KeyboardEvent<HTMLSpanElement>) => void;
  /** aria-valuenow / tooltip 的当前宽（偏好或默认值）。 */
  widthOf: (key: string) => number;
  min: number;
  max: number;
  /** 提交让位后的列宽 map（整格拖拽兜底时使用）。 */
  onCommitWidths?: (widths: Record<string, number>) => void;
}

export function createHeaderResizeCell(handlers: HeaderResizeCellHandlers) {
  return function HeaderResizeCell(
    props: TdHTMLAttributes<HTMLTableCellElement> & { children?: ReactNode },
  ) {
    const { children, onMouseDown, ...rest } = props;
    const record = rest as Record<string, unknown>;
    const key = typeof record['data-resizable'] === 'string' ? (record['data-resizable'] as string) : '';
    const label = typeof children === 'string' && children.trim() ? children : '列';
    return (
      <th
        {...(rest as TdHTMLAttributes<HTMLTableCellElement>)}
        onMouseDown={(event) => {
          // 宿主在 onHeaderCell 里挂的 mousedown（列菜单等）先执行；若它已开始拖拽
          //（preventDefault），整格手势不再重复接管。
          onMouseDown?.(event as MouseEvent<HTMLTableCellElement>);
          if (!key) {
            return;
          }
          if (handlers.onHeaderMouseDown) {
            handlers.onHeaderMouseDown(key, event as MouseEvent<HTMLTableCellElement>);
            return;
          }
          // 2026-12-01：未注入整格手势的宿主（pipeline/导出等）走同一兜底——
          // 表头文字上横拖也调整列宽，而不是让浏览器选字。
          if (handlers.onCommitWidths) {
            beginHeaderDragResize({
              event: event as MouseEvent<HTMLTableCellElement>,
              key,
              minWidth: handlers.min,
              maxWidth: handlers.max,
              onCommit: handlers.onCommitWidths,
            });
          }
        }}
      >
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
