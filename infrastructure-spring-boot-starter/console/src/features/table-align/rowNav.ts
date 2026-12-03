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

/* ── 行键盘语义单源（2026-12-02 收编）──────────────────────────────────
 * 可点行表的按键分派此前在连接表与资源页各写一份（Enter/Space、↑↓/Home/End、
 * Ctrl/Cmd+C、Escape + target 让位判定），其余可点行表只有 Enter/Space。
 * 现：分派走 rowKeyAction（纯函数，可单测），本地移动走 moveRowFocusWithinTbody
 * （行都在 DOM 的非窗口化表）；窗口化表仍用 targetRowIndex + pendingFocus 补偿。
 */

export type RowKeyAction = 'activate' | 'prev' | 'next' | 'first' | 'last' | 'copy' | 'escape';

/** 行键盘动作分派（纯函数）：不是行键盘事件返回 null。 */
export function rowKeyAction(event: {
  key: string;
  ctrlKey?: boolean;
  metaKey?: boolean;
}): RowKeyAction | null {
  switch (event.key) {
    case 'Enter':
    case ' ':
      return 'activate';
    case 'ArrowDown':
      return 'next';
    case 'ArrowUp':
      return 'prev';
    case 'Home':
      return 'first';
    case 'End':
      return 'last';
    case 'Escape':
      return 'escape';
    default:
      return (event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'c' ? 'copy' : null;
  }
}

/** 动作 → 目标行号算法键（窗口化表复用 targetRowIndex 用）。 */
export function rowNavKeyOf(action: RowKeyAction): RowNavKey | null {
  switch (action) {
    case 'next': return 'ArrowDown';
    case 'prev': return 'ArrowUp';
    case 'first': return 'Home';
    case 'last': return 'End';
    default: return null;
  }
}

/**
 * 非窗口化表：在同一 tbody 的可聚焦行（tr[tabindex="0"]）之间移动焦点并滚动跟随。
 * 返回 true 表示已处理（调用方 preventDefault）；焦点不在行间/边界时返回 false。
 */
export function moveRowFocusWithinTbody(row: HTMLElement, action: RowKeyAction): boolean {
  const navKey = rowNavKeyOf(action);
  if (navKey === null) return false;
  const tbody = row.closest('tbody');
  if (!tbody) return false;
  const rows = Array.from(tbody.querySelectorAll<HTMLElement>('tr[tabindex="0"]'));
  const current = rows.indexOf(row);
  if (current < 0) return false;
  const target = targetRowIndex(current, rows.length, navKey);
  if (target === null) return false;
  rows[target].focus({ preventScroll: true });
  rows[target].scrollIntoView({ block: 'nearest' });
  return true;
}
