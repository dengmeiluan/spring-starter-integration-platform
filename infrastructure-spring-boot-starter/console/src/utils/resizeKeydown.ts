import type { KeyboardEvent as ReactKeyboardEvent } from 'react';

/**
 * 手柄键盘调宽（2026-11-27「同类数据同一组件」）。
 *
 * 全仓 11 处各写一遍「Home 复位 / ←→ ±step、Shift 加速、钳制」：
 * 配置中心列宽与 rail、MCP rail/inspector/tools/三 split、审计列、密钥列、
 * 三列小表、来源目录列。步长有 8/24 与 16/48 两档、方向有左右两向——
 * 但结构逐行同构，边界（min/max）各自定义。现收进一份工具：
 * 语义与防漂移单源，步长/方向/边界经 options 传入。
 */
export interface ResizeKeydownOptions {
  currentWidth: number;
  defaultWidth: number;
  /** 方向键基础步长（←/→）。 */
  step: number;
  /** Shift 加速步长。 */
  shiftStep: number;
  /** ArrowLeft 的方向：-1 = 左减右增（左锚定列/左栏）；+1 = 左增右减（右锚定面板）。 */
  leftDelta?: 1 | -1;
  minWidth?: number;
  maxWidth?: number;
  onChange: (width: number) => void;
}

export function handleResizeKeydown(
  event: ReactKeyboardEvent<HTMLElement>,
  options: ResizeKeydownOptions,
): void {
  const { currentWidth, defaultWidth, step, shiftStep, leftDelta = -1, minWidth, maxWidth, onChange } = options;
  if (event.key === 'Home') {
    event.preventDefault();
    onChange(defaultWidth);
    return;
  }
  if (event.key !== 'ArrowLeft' && event.key !== 'ArrowRight') {
    return;
  }
  event.preventDefault();
  const delta = (event.shiftKey ? shiftStep : step) * (event.key === 'ArrowLeft' ? leftDelta : -leftDelta);
  let next = currentWidth + delta;
  if (maxWidth !== undefined) {
    next = Math.min(maxWidth, next);
  }
  if (minWidth !== undefined) {
    next = Math.max(minWidth, next);
  }
  onChange(next);
}

export default handleResizeKeydown;
