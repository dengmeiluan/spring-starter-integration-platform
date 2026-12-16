/**
 * 来源弹层的取景逻辑（2026-11-18）。
 *
 * <h3>为什么</h3>
 * 资源中心的「来源」读数点开后会列出**全部**来源——生产实测 308 个。
 * 一次性铺进 Popover 的结果是：滚不到底、没有检索、也看不出量级分布。
 * 这正是用户最初那句「很多下拉和列表信息，无法展开收起，展示都看不全」的典型形态。
 *
 * <h3>职责边界</h3>
 * 只做「筛 → 排 → 截断 → 报剩余」四件事，纯函数、可单测；
 * 弹层的展开/收起状态由页面持有，这里不掺 UI 状态。
 */
export const SOURCE_REVEAL_STEP = 12;

export interface SourceLike {
  sourceId: string;
  sourceLabel: string;
  itemCount: number;
}

export interface SourcePickerView<T> {
  visible: T[];
  /** 还有多少条没显示（用于「显示更多（还有 N 个）」）。 */
  remaining: number;
  /** 筛后总数（含已显示的）。 */
  total: number;
}

export function sourcePickerView<T extends SourceLike>(
  sources: readonly T[],
  filter: string,
  reveal: number,
): SourcePickerView<T> {
  const needle = (filter ?? '').trim().toLowerCase();
  const matched = needle
    ? sources.filter((source) => (source.sourceLabel ?? '').toLowerCase().includes(needle))
    : [...sources];
  // 体量大的先看：308 个来源里最重要的信息是"哪个来源资源最多"
  const sorted = [...matched].sort(
    (a, b) => (b.itemCount - a.itemCount) || (a.sourceLabel ?? '').localeCompare(b.sourceLabel ?? ''),
  );
  const limit = Math.max(1, Math.floor(reveal));
  const visible = sorted.slice(0, limit);
  return {
    visible,
    remaining: Math.max(0, sorted.length - visible.length),
    total: sorted.length,
  };
}
