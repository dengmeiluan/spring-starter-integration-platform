/**
 * 对比视图的行筛选（2026-11-18）。
 *
 * <h3>为什么</h3>
 * 两份 500 行的 properties 对比时，真正变化的可能只有 3 行，其余全是 EQUAL 上下文。
 * 现在只能一路往下翻着找——「只看差异」是阅读对比时最常用的动作。
 *
 * <h3>为什么抽成纯函数</h3>
 * 判据要看三个数字（总行数、差异行数、筛完的行数），而 UI 上只显示一个按钮文字，
 * 写错了很难发现。抽出来单测把三个数都钉住。
 */
export type DiffLineKind = 'SAME' | 'EQUAL' | 'ADDED' | 'REMOVED' | 'CHANGED';

export interface DiffLineLike {
  kind: DiffLineKind | string;
}

export interface DiffViewSummary<T> {
  /** 过滤后的行（只在 onlyDiff 时变化）。 */
  lines: T[];
  /** 差异行数（ADDED/REMOVED/CHANGED 之和，恒定按全量算，不受 onlyDiff 影响）。 */
  changedCount: number;
  /** 是否为"全等"（没有任何差异行）。 */
  identical: boolean;
}

/**
 * 统一判定未变化行：
 * - 后端 ConfigDiffEngine 返回 'SAME'
 * - 前端草稿比对 configPublishFlow 返回 'EQUAL'
 * 2026-12-08 根治：此前仅排除 'EQUAL'，导致后端返回的 'SAME' 全部被当成差异行，
 * 造成「只看差异（N）」计数等于总行数且点击筛选完全无效。
 */
export function isUnchangedDiffLine(line: DiffLineLike): boolean {
  const kind = String(line.kind ?? '').trim().toUpperCase();
  return kind === 'SAME' || kind === 'EQUAL';
}

export function diffLinesForView<T extends DiffLineLike>(
  lines: readonly T[],
  onlyDiff: boolean,
): DiffViewSummary<T> {
  const changed = lines.filter((line) => !isUnchangedDiffLine(line));
  return {
    lines: onlyDiff ? changed : [...lines],
    changedCount: changed.length,
    identical: changed.length === 0,
  };
}
