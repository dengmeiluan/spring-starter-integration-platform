/**
 * 扫描覆盖度与凭据失败清单的可读投影——判定与文案在 node test runner 下锁死，
 * 页面只做渲染（与 resourceLocatorView.ts 同款纪律）。
 */

export interface ScanCoverageLike {
  totalSources: number;
  successCount: number;
  partialCount: number;
  failedCount: number;
  unscheduledCount: number;
}

const pct = (part: number, total: number): string => (
  total > 0 ? `（${Math.round((part / total) * 100)}%）` : ''
);

export const scanCoverageSummary = (
  coverage: ScanCoverageLike,
): Array<{ label: string; value: string }> => {
  const total = Math.max(0, coverage.totalSources);
  return [
    { label: '已登记来源', value: `${total}` },
    { label: '扫描成功', value: `${coverage.successCount}${pct(coverage.successCount, total)}` },
    { label: '部分成功', value: `${coverage.partialCount}${pct(coverage.partialCount, total)}` },
    { label: '扫描失败', value: `${coverage.failedCount}${pct(coverage.failedCount, total)}` },
    { label: '未调度', value: `${coverage.unscheduledCount}${pct(coverage.unscheduledCount, total)}` },
  ];
};

export interface ScanStateLike {
  locatorConnectionId?: string | null;
  status?: string | null;
  errorCode?: string | null;
  errorSummary?: string | null;
  consecutiveFailures?: number | null;
  nextAttemptAfter?: string | null;
}

export interface CredentialFailureRow {
  sourceLabel: string;
  reason: string;
  retryHint: string;
  severity: 'transient' | 'persistent';
}

/** 215 批（#13d）：标题行覆盖度微条的渲染投影。null=不可考不编造（T8/T9 纪律）：
 *  coverage 缺失或登记数为 0 时页面不渲染该条——空目录叙事已由
 *  emptyCatalogGuidance 承担，微条只讲「已扫了多少」。 */
export interface ScanCoverageBadge {
  scanned: number;
  total: number;
  /** 填充宽度 0-100，取整定宽避免重排抖动 */
  fillPct: number;
  label: string;
  /** warn=有失败来源（amber）；ok=覆盖完成或仅有未调度（主色） */
  tone: 'ok' | 'warn';
  /** Tooltip 明细（复用 scanCoverageSummary 五档，含百分比） */
  summary: Array<{ label: string; value: string }>;
}

export const scanCoverageBadge = (
  coverage: ScanCoverageLike | null | undefined,
): ScanCoverageBadge | null => {
  if (!coverage) return null;
  const total = Math.max(0, coverage.totalSources);
  if (total === 0) return null;
  const scanned = Math.min(
    total,
    Math.max(0, coverage.successCount) + Math.max(0, coverage.partialCount) + Math.max(0, coverage.failedCount),
  );
  return {
    scanned,
    total,
    fillPct: Math.round((scanned / total) * 100),
    label: `已扫 ${scanned}/${total}`,
    tone: coverage.failedCount > 0 ? 'warn' : 'ok',
    summary: scanCoverageSummary(coverage),
  };
};

/** 连续失败达此数判为持续问题：低于它按瞬时处理（HANDOVER 实测 59 例历史瞬时
 *  失败凭据其实正常——不分档会让运营排查一堆假问题）。 */
const PERSISTENT_FAILURE_THRESHOLD = 3;

export const credentialFailureRows = (
  states: readonly ScanStateLike[] | null | undefined,
): CredentialFailureRow[] => {
  const rows: CredentialFailureRow[] = [];
  for (const state of states || []) {
    if (!state || state.status === 'SUCCESS' || !state.errorCode) {
      continue;
    }
    const failures = state.consecutiveFailures || 0;
    const persistent = failures >= PERSISTENT_FAILURE_THRESHOLD;
    rows.push({
      sourceLabel: (state.locatorConnectionId || '').trim() || '（来源标识缺失）',
      reason: (state.errorSummary || '').trim() || state.errorCode,
      retryHint: persistent
        ? `已连续失败 ${failures} 次，请检查该来源的只读凭据是否被轮换或回收`
        : '按退避策略自动重试中，通常无需处理',
      severity: persistent ? 'persistent' : 'transient',
    });
  }
  return rows;
};
