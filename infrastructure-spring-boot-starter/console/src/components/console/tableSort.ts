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

/** 排序循环提示（按列类型给方向序：文本/状态升序起，时间/数值降序起）。 */
export function sortCycleText(kind: SortKind): string {
  return firstSortDirection(kind) === 'desc' ? '降序 → 升序 → 默认序' : '升序 → 降序 → 默认序';
}

/** tooltip 专用（状态由 SortCaret/aria-sort 表达，悬停给循环语义）。 */
export function sortCycleLabel(name: string, kind: SortKind): string {
  return `按${name}排序（点击循环：${sortCycleText(kind)}）`;
}

/** 表头排序按钮的无障碍名/title（含当前态）：四类表格共用同一句法。 */
export function sortHeaderLabel(name: string, kind: SortKind, current: SortDirection | null): string {
  const state = current === 'asc' ? '当前升序' : current === 'desc' ? '当前降序' : '当前未按此列';
  return `按${name}排序（${state}；点击循环：${sortCycleText(kind)}）`;
}

/** 三态循环：无 → 首点方向 → 反向 → 无。同列连续点击才走反向，换列重新按 kind 起步。 */
export function nextSortDirection(
  current: SortDirection | null,
  kind: SortKind,
): SortDirection | null {
  const first = firstSortDirection(kind);
  if (current == null) {
    return first;
  }
  if (current === first) {
    // 降序起的列（时间/数值）也必须经过反向再回默认——2026-11-27 实测
    // 旧实现 desc→null 直接两态，与配置/连接/资源三表的三态不一致。
    return first === 'asc' ? 'desc' : 'asc';
  }
  return null;
}
