import type { KeyboardEvent, MouseEvent } from 'react';

/**
 * 表头列宽拖拽手柄（2026-11-27「同类数据同一组件」）。
 *
 * 配置中心（cc-col-handle）、MCP 两张表（mcp-audit-col-handle ×2 + 密钥台账）、
 * 来源页目录表（sources-dir-col-handle）此前各写一份 10 属性同构的 `<span>`：
 * role/aria-orientation/aria-valuemin|max|now/tabIndex/keydown/双击复位全一致，
 * 只有几何类名与 title 措辞各写各的（来源页多「←/→ 调整、Shift 加速」提示）。
 *
 * 本组件接管**无障碍语义与文案**单源；几何（position/宽度/热区）仍由宿主类名决定，
 * 因为各表列轨不同。ARIA window-splitter：可调值的 separator 必须可聚焦、播报值域。
 */
export interface ColumnResizeHandleProps {
  /** 宿主几何类（cc-col-handle / mcp-audit-col-handle / sources-dir-col-handle…）。 */
  className: string;
  /** 列名（拼进 aria-label 与 title）。 */
  label: string;
  width: number;
  min: number;
  max: number;
  defaultWidth: number;
  /** 来源页目录表：键盘 ←/→ 可调（Shift 加速），title 需点明。 */
  keyboardHint?: boolean;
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
  keyboardHint = false,
  onMouseDown,
  onDoubleClick,
  onKeyDown,
}: ColumnResizeHandleProps) {
  return (
    <span
      className={className}
      role="separator"
      aria-orientation="vertical"
      aria-label={`拖拽调整${label}列宽，双击恢复默认`}
      title={keyboardHint
        ? `拖拽或 ←/→ 调整宽度（Shift 加速）；双击恢复 ${defaultWidth}px`
        : `拖拽调整宽度；双击恢复 ${defaultWidth}px`}
      tabIndex={0}
      aria-valuemin={min}
      aria-valuemax={max}
      aria-valuenow={width}
      onMouseDown={onMouseDown}
      onDoubleClick={onDoubleClick}
      onKeyDown={onKeyDown}
    />
  );
}

export default ColumnResizeHandle;
