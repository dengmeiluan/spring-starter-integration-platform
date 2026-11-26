import type { MouseEvent as ReactMouseEvent } from 'react';

/**
 * 拖拽调宽/分栏（2026-11-27「同类数据同一组件」）。
 *
 * 全仓此前 12 处各写一遍 `mousedown → mousemove 累加 → mouseup 摘监听`：
 * 4 处表头列宽（配置中心 / MCP 审计 ×2 / 密钥台账 / 来源目录）+ 7 处导航栏与
 * 分栏（配置中心 rail、MCP rail/inspector/tools/三个 split、来源契约栏）。
 * 循环体一致，差异只在方向（右侧栏向右收窄）、min/max、取整与目标 setter；
 * 自定义表格族还缺 antd 表族已有的拖拽期 `col-resize` 光标 + 禁选反馈。
 * 本工具把机制与视觉反馈收成一份；精确边界仍由各站点通过 min/max 传入。
 */
export interface DragResizeOptions {
  startWidth: number;
  /** 下限（缺省不设）。 */
  minWidth?: number;
  /** 上限（缺省不设）。 */
  maxWidth?: number;
  /** 拖动方向：1=向右加宽（右缘柄/左侧栏）；-1=向右收窄（右缘面板/左缘面板）。 */
  direction?: 1 | -1;
  /** 取整（栏宽用；列宽保持亚像素由 setter 处理）。 */
  round?: boolean;
  /** 拖拽期 body 光标（列宽 col-resize；分栏 ew-resize）。 */
  cursor?: string;
  onChange: (width: number) => void;
}

export function beginDragResize(event: ReactMouseEvent<HTMLElement>, options: DragResizeOptions): void {
  event.preventDefault();
  const {
    startWidth,
    minWidth,
    maxWidth,
    direction = 1,
    round = false,
    cursor = 'col-resize',
    onChange,
  } = options;
  const startX = event.clientX;
  const onMove = (move: MouseEvent) => {
    let next = startWidth + direction * (move.clientX - startX);
    if (round) {
      next = Math.round(next);
    }
    if (maxWidth !== undefined) {
      next = Math.min(maxWidth, next);
    }
    if (minWidth !== undefined) {
      next = Math.max(minWidth, next);
    }
    onChange(next);
  };
  const onUp = () => {
    document.removeEventListener('mousemove', onMove);
    document.removeEventListener('mouseup', onUp);
    document.body.style.cursor = '';
    document.body.style.userSelect = '';
  };
  document.addEventListener('mousemove', onMove);
  document.addEventListener('mouseup', onUp);
  document.body.style.cursor = cursor;
  document.body.style.userSelect = 'none';
}

export default beginDragResize;
