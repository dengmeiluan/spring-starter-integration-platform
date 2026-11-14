/* 二百四十四批（I3 键盘语义对位，es useRowNav + RT onGridKeydown）：
   表内键盘行导航——↑↓/Home/End 焦点移动。纯函数只算目标行号；
   DOM 定位（占位 tr 不进焦点链）与窗口化滚动跟随由页面侧消费
   findRowElement + pendingFocus effect 完成。 */

export type RowNavKey = 'ArrowDown' | 'ArrowUp' | 'Home' | 'End';

/** 目标行号（0-based）；到边界/空表返回 null（不回绕，es 同口径：钳位即停） */
export function targetRowIndex(current: number, total: number, key: RowNavKey): number | null {
  if (total <= 0 || current < 0) return null;
  switch (key) {
    case 'ArrowDown':
      return current + 1 < total ? current + 1 : null;
    case 'ArrowUp':
      return current - 1 >= 0 ? current - 1 : null;
    case 'Home':
      return current === 0 ? null : 0;
    case 'End':
      return current === total - 1 ? null : total - 1;
  }
}

/** 在容器内找窗口化表格的行元素（antd 行 tr 带 data-row-key；占位 tr 没有） */
export function findRowElement(container: ParentNode | null, rowKey: string): HTMLElement | null {
  if (!container) return null;
  const escaped = typeof CSS !== 'undefined' && CSS.escape ? CSS.escape(rowKey) : rowKey.replace(/"/g, '\\"');
  return container.querySelector<HTMLElement>(`tr[data-row-key="${escaped}"]`);
}
