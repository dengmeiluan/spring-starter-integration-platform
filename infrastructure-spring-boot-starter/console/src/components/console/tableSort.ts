/**
 * 控制台表格的共享语义（2026-11-26，「同类数据必须同一组件」）：
 * 三态排序（首点→反向→默认）、首点方向按列 kind、分页条的参数契约。
 * 组件（SortCaret/ConsolePager）在 tableKit.tsx；本文件保持零 JSX，便于单测直接导入。
 */

export type SortDirection = 'asc' | 'desc';
export type SortKind = 'text' | 'time' | 'number' | 'status';

/** 首点方向：文本/状态升序（状态=失败在前，排障优先）；时间/数值降序（最新/最慢在前）。 */
export function firstSortDirection(kind: SortKind): SortDirection {
  return kind === 'text' || kind === 'status' ? 'asc' : 'desc';
}

/** 三态循环：无 → 首点方向 → 反向 → 无。同列连续点击才走反向，换列重新按 kind 起步。 */
export function nextSortDirection(
  current: SortDirection | null,
  kind: SortKind,
): SortDirection | null {
  if (current == null) {
    return firstSortDirection(kind);
  }
  return current === 'asc' ? 'desc' : null;
}
