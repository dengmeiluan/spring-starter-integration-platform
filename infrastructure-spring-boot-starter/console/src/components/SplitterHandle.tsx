import type { CSSProperties, KeyboardEvent, MouseEvent, PointerEvent } from 'react';

/**
 * 分栏/宽度拖拽手柄（2026-11-27「同类数据同一组件」）。
 *
 * 全仓 11 处手写 `role="separator"` 块：配置中心 rail、MCP rail/inspector/tools/
 * 概览·客户端·呈现三 split、来源契约栏、平台链接分组列、配置对比双栏 ×2。
 * 属性逐项同构（separator/纵向/tabIndex/值域/双击复位/键盘处理），图标语言早统一为
 * ARIA window-splitter；本组件把**语义外壳**收成一份，宿主只传几何类、当前值/边界与
 * 四个处理器（percent 指针拖与 px 鼠标拖两种机制都透传，不动各自实现）。
 */
export interface SplitterHandleProps {
  className: string;
  /** 无障碍名（读屏播报「这是什么、怎么操作」）。 */
  label: string;
  /** 悬停补句（含默认值提示等）；缺省不渲染 title。 */
  title?: string;
  /** 当前值（宽度 px 或分栏百分比）。 */
  value: number;
  min: number;
  max: number;
  style?: CSSProperties;
  testId?: string;
  onMouseDown?: (event: MouseEvent<HTMLDivElement>) => void;
  onPointerDown?: (event: PointerEvent<HTMLDivElement>) => void;
  onDoubleClick: () => void;
  onKeyDown: (event: KeyboardEvent<HTMLDivElement>) => void;
}

export function SplitterHandle({
  className,
  label,
  title,
  value,
  min,
  max,
  style,
  testId,
  onMouseDown,
  onPointerDown,
  onDoubleClick,
  onKeyDown,
}: SplitterHandleProps) {
  return (
    <div
      className={className}
      role="separator"
      aria-orientation="vertical"
      aria-label={label}
      title={title}
      tabIndex={0}
      aria-valuemin={min}
      aria-valuemax={max}
      aria-valuenow={value}
      style={style}
      data-testid={testId}
      onMouseDown={onMouseDown}
      onPointerDown={onPointerDown}
      onDoubleClick={onDoubleClick}
      onKeyDown={onKeyDown}
    />
  );
}

export default SplitterHandle;
