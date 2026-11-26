import type { MouseEvent } from 'react';

/**
 * 抽屉左缘拖拽手柄（2026-11-27「同类数据同一组件」）。
 *
 * 18 个抽屉此前各写一份相同的 div（class/role/aria 全同），并分叉出两种
 * tooltip 文案：「拖拽调整抽屉宽度，双击恢复默认宽度」13 处 vs
 * 「拖拽调整宽度，双击恢复默认宽度」5 处——同一控件两种说法。
 * 现一份组件，文案与语义属性单源；处理器仍由各抽屉的 useResizableDrawer 提供。
 */
export interface DrawerResizeHandleProps {
  onMouseDown: (event: MouseEvent<HTMLDivElement>) => void;
  onDoubleClick: () => void;
}

export function DrawerResizeHandle({ onMouseDown, onDoubleClick }: DrawerResizeHandleProps) {
  return (
    <div
      className="infra-drawer-resize-handle"
      role="separator"
      aria-orientation="vertical"
      aria-label="拖拽调整抽屉宽度，双击恢复默认宽度"
      title="拖拽调整抽屉宽度，双击恢复默认宽度"
      onMouseDown={onMouseDown}
      onDoubleClick={onDoubleClick}
    />
  );
}

export default DrawerResizeHandle;
