import type { KeyboardEvent, MouseEvent, Ref } from 'react';

/**
 * 表头列宽拖拽/调宽手柄（2026-11-27「同类数据同一组件」）。
 *
 * 配置中心（cc-col-handle）、MCP 两张表（mcp-audit-col-handle ×2 + 密钥台账）、
 * 来源页目录表（sources-dir-col-handle）与两张 antd 表的右缘手柄
 * （ant-col-resize-grip，经 HeaderResizeGrip 测量宿主 th 宽度）共用本组件：
 * role/aria 值域/tabIndex/键盘/双击复位与文案单源，几何类只决定热区。
 *
 * 键盘事件就地 stopPropagation：表头 th 自身也有方向键调宽（同一 8/24 语义的单口），
 * 手柄聚焦后不阻断会双触发（实测 ArrowRight +8 被再叠一次）。
 */
export interface ColumnResizeHandleProps {
  /** 宿主几何类（cc-col-handle / mcp-audit-col-handle / sources-dir-col-handle / ant-col-resize-grip…）。 */
  className: string;
  /** 列名（拼进 aria-label 与 title）。 */
  label: string;
  width: number;
  min: number;
  max: number;
  defaultWidth: number;
  /** antd 表由 HeaderResizeGrip 传入，供其测量宿主 th 取当前实物宽。 */
  nodeRef?: Ref<HTMLSpanElement>;
  /** 聚焦时复测（antd 表宽屏填充/缩放在重渲后还会被浏览器回写，渲染后一次不够）。 */
  onFocus?: () => void;
  onMouseDown: (event: MouseEvent<HTMLSpanElement>) => void;
  onDoubleClick: () => void;
  onKeyDown: (event: KeyboardEvent<HTMLSpanElement>) => void;
}

export function ColumnResizeHandle({
  className,
  label,
  width,
  min,
  max,
  defaultWidth,
  nodeRef,
  onFocus,
  onMouseDown,
  onDoubleClick,
  onKeyDown,
}: ColumnResizeHandleProps) {
  return (
    <span
      ref={nodeRef}
      className={className}
      role="separator"
      aria-orientation="vertical"
      aria-label={`拖拽调整${label}列宽，双击恢复默认；←/→ 微调（Shift 加速）`}
      title={`拖拽或 ←/→ 调整宽度（Shift 加速）；双击恢复 ${defaultWidth}px`}
      tabIndex={0}
      aria-valuemin={min}
      aria-valuemax={max}
      aria-valuenow={width}
      onFocus={onFocus}
      onMouseDown={onMouseDown}
      onDoubleClick={onDoubleClick}
      onClick={(event) => event.stopPropagation()}
      onKeyDown={(event) => {
        event.stopPropagation();
        onKeyDown(event);
      }}
    />
  );
}

export default ColumnResizeHandle;
