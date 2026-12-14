/**
 * 扫描态势（SourcesPage「扫描态势」区）的纯逻辑投影——判定/聚合/快照归约在
 * node test runner 下锁死，页面只做渲染（与 resourceLocatorView.ts 同款纪律）。
 *
 * <h3>数据面事实（2026-11-21 实读后端 VO，勿凭记忆扩）</h3>
 * - `GET /resource-locator/sources`（InfrastructureSourceDescriptorVO）逐源有
 *   `scanStatus`（SUCCESS/PARTIAL/FAILED，未扫描 null）与 `lastSuccessAt`（ISO）；
 *   2026-11-21 波9 起另有 `nextAttemptAt`（退避到期，null=不在退避期——只在失败
 *   退避时非 null，成功复位），2026-11-22 波14 W-J4 起再有 lastAttemptAt/
 *   durationMillis/resourceCount（SourcesPage 目录行「扫描概况」格消费）。
 * - `GET /resource-locator/options`.scanCoverage（InfrastructureResourceScanCoverageVO，
 *   聚合失败/无可见来源时为 null）补失败细节：failureSources[{locatorConnectionId,
 *   status, errorCode, errorSummary, consecutiveFailures}]——locatorConnectionId 与
 *   sources.sourceId 同值域（scan_state 的来源键，VO 注释「扫描状态/审计/契约共用」）。
 * - 「下次扫描」的**轮扫节奏时刻**任何 VO 都不下发（scan_state 只有失败退避的
 *   next_attempt_after）——正常轮扫不造倒计时（诚实）；失败退避的重试时刻是
 *   已记录的事实，波14 起随态势行展示（ScanStatusBadge 悬停）。
 */

import type {
  InfrastructureResourceScanCoverageVO,
  ResourceSourceDescriptor,
} from '../../api/infrastructure';
import { consolePrefsStorage } from '../../store/consolePrefs.ts';

// ── 徽标映射 ──────────────────────────────────────────────────────────────

export type ScanStatusTone = 'ok' | 'warn' | 'error' | 'unknown';

export interface ScanStatusPresentation {
  tone: ScanStatusTone;
  /** 词面与 SourcesPage.scanLabel 同源同词（本文件导出后被两处消费，spec 钉一致）。 */
  label: string;
}

/**
 * scanStatus → 徽标语气。枚举即后端 InfrastructureScanStatus 的下发子集：
 * SUCCESS 绿 / FAILED 红 / PARTIAL 黄（部分成功——失败项进入指数退避，但不代表整源失败）/
 * null·未知值 灰（未扫描）。后端新增枚举值时落到灰档而非猜色。
 */
export function scanStatusPresentation(status?: string | null): ScanStatusPresentation {
  if (status === 'SUCCESS') return { tone: 'ok', label: '扫描成功' };
  if (status === 'PARTIAL') return { tone: 'warn', label: '部分成功' };
  if (status === 'FAILED') return { tone: 'error', label: '扫描失败' };
  // 2026-12-02 单源统一（原 resourceLocatorView 同名双口径合并于此）：null=尚未扫描；
  // 未知非空枚举（后端新增值）灰档回显词面——吞词面会伪装成「没扫过」。
  if (status) return { tone: 'unknown', label: status };
  return { tone: 'unknown', label: '尚未扫描' };
}

// ── 态势行模型（sources × coverage 失败细节 join） ─────────────────────────

export interface ScanPostureRow {
  sourceId: string;
  sourceLabel: string;
  /** 原 scanStatus（null/undefined = 未扫描），徽标映射的原值。 */
  status: string | null;
  lastSuccessAt: string | null;
  /** 最近一次尝试（2.0.167）：PARTIAL/FAILED 没有成功时刻时，陈旧年龄按它算——与 census 同口径。 */
  lastAttemptAt: string | null;
  /**
   * 退避到期时间（波9 起 sources 端点透传 scan_state.next_attempt_after）。
   * 与 errorCode 族不同源——那三个来自 coverage.failureSources，这个来自 sources
   * 本身。null=不在退避期（旧后端 undefined 归一），渲染侧非 null 才出重试文案。
   */
  nextAttemptAt: string | null;
  /** 失败细节来自 options.scanCoverage.failureSources（后端 sources 端点无此字段）。 */
  errorCode: string | null;
  errorSummary: string | null;
  consecutiveFailures: number | null;
}

/**
 * 逐源态势行。errorCode 族字段只在 coverage 命中该来源时携带，否则 null——
 * 后端没给的细节不编造，渲染侧 null 即不显示。
 */
export function scanPostureRows(
  sources: readonly ResourceSourceDescriptor[],
  coverage?: InfrastructureResourceScanCoverageVO | null,
): ScanPostureRow[] {
  const failures = new Map<string, InfrastructureResourceScanCoverageVO['failureSources'][number]>();
  for (const row of coverage?.failureSources ?? []) {
    if (row?.locatorConnectionId && !failures.has(row.locatorConnectionId)) {
      failures.set(row.locatorConnectionId, row);
    }
  }
  return sources.map((item) => {
    const failure = failures.get(item.sourceId);
    return {
      sourceId: item.sourceId,
      sourceLabel: item.sourceLabel,
      status: item.scanStatus ?? null,
      lastSuccessAt: item.lastSuccessAt ?? null,
      lastAttemptAt: item.lastAttemptAt ?? null,
      nextAttemptAt: item.nextAttemptAt ?? null,
      errorCode: failure?.errorCode ?? null,
      errorSummary: failure?.errorSummary ?? null,
      consecutiveFailures: failure?.consecutiveFailures ?? null,
    };
  });
}

/**
 * 失败优先排序（波14 W-A7 任务2）：目录序在 308+ 来源的长列里把失败源淹没——
 * 排障入口要的是「一眼看到谁挂了」。FAILED 最前、PARTIAL（含失败项、已进指数
 * 退避）次之，其余保持目录序（Array.prototype.sort 稳定排序，同档不换位）。
 * failedFirst=false 原样返回（含引用不变——渲染 memo 依赖不因切换关闭而失效）。
 */
export function scanPostureRowsOrdered(
  rows: readonly ScanPostureRow[],
  failedFirst: boolean,
): ScanPostureRow[] {
  if (!failedFirst) {
    return rows as ScanPostureRow[];
  }
  const rank = (row: ScanPostureRow): number => {
    if (row.status === 'FAILED') return 0;
    if (row.status === 'PARTIAL') return 1;
    return 2;
  };
  return [...rows].sort((a, b) => rank(a) - rank(b));
}

export interface ScanPostureSummary {
  total: number;
  success: number;
  partial: number;
  failed: number;
  unscheduled: number;
  /**
   * 「陈旧」：最近一次**数据新鲜**的时刻（成功优先，PARTIAL/FAILED 退到最近尝试）
   * 距今超过窗口（默认 30min，与 refresh-stale 默认同口径）。没有成功也没有尝试的
   * 来源不计（年龄未知），未扫描本来就在 `unscheduled` 档——不重复计数。
   *
   * 2026-11-26（对齐 2.0.167）：PARTIAL 的数据其实已刷新，只是子步骤部分失败；
   * 只认 `lastSuccessAt` 会让权限受限/部分失败的源永远显示「旧」。与 census 的
   * `fresh = (成功 || PARTIAL) 且年龄 ≤ 窗口` 保持同一参考时刻。
   */
  stale: number;
}

/**
 * 按行聚合四档（口径与 scanCoverageView 的五档统计同枚举，分母为目录来源数）。
 *
 * @param now 判定基准（毫秒）；默认取当前时刻，测试传固定值以钉住窗口语义。
 * @param staleWindowSeconds 陈旧窗口秒数（默认 1800，与「刷新陈旧」默认一致）。
 */
export function scanPostureSummary(
  rows: readonly ScanPostureRow[],
  now: number = Date.now(),
  staleWindowSeconds = 1800,
): ScanPostureSummary {
  const summary: ScanPostureSummary = {
    total: rows.length, success: 0, partial: 0, failed: 0, unscheduled: 0, stale: 0,
  };
  const staleBefore = now - staleWindowSeconds * 1000;
  for (const row of rows) {
    if (row.status === 'SUCCESS') summary.success += 1;
    else if (row.status === 'PARTIAL') summary.partial += 1;
    else if (row.status === 'FAILED') summary.failed += 1;
    else summary.unscheduled += 1;
    /*
     * 参考时刻必须镜像后端谓词（2.0.169）：PARTIAL 的 fresh 按**最近尝试**算
     * （写入侧只在 SUCCESS 更新 last_success_at，长期 PARTIAL 的源可能停在几个月前）；
     * 其余状态成功优先、否则最近尝试。FAILED 不因尝试而变新——失败尝试不代表数据刷新。
     */
    const reference = row.status === 'PARTIAL' && row.lastAttemptAt
      ? row.lastAttemptAt
      : (row.lastSuccessAt ?? row.lastAttemptAt);
    if (reference) {
      const referenceAt = Date.parse(reference);
      if (Number.isFinite(referenceAt) && referenceAt < staleBefore) {
        summary.stale += 1;
      }
    }
  }
  return summary;
}

/**
 * 诚实降级判定：sources 任一项下发了扫描字段（含 null=未扫描，null 也是有效信号：
 * 后端装配了扫描面才会写这个键），或 coverage 非 null。两者皆无 = 后端未装配
 * 定时扫描/版本较旧，态势区显示诚实态而非空壳。
 */
export function hasScanSignal(
  sources: readonly ResourceSourceDescriptor[],
  coverage?: InfrastructureResourceScanCoverageVO | null,
): boolean {
  if (coverage) return true;
  return sources.some(
    (item) => item.scanStatus !== undefined || item.lastSuccessAt !== undefined,
  );
}

// ── 手动刷新本地快照（WS 进度即焚 → localStorage 持久回看） ─────────────────

export const SCAN_SNAPSHOT_STORAGE_KEY = 'infra.sources.scanSnapshot.v1';

export interface ScanSnapshotSourceOutcome {
  sourceKey: string;
  sourceDisplayName: string | null;
  status: 'COMPLETED' | 'FAILED';
  reasonCode: string | null;
}

export interface ScanRefreshSnapshot {
  jobId: string;
  /** 落盘时刻（ISO）——「本地快照 · {时间}」口径的时间值。 */
  capturedAt: string;
  /** 终态 COMPLETED/PARTIAL/FAILED/CANCELLED；进行中 RUNNING。 */
  status: string;
  /** 最近一次阶段 key（SCAN_SOURCE/READ_TABLES/…，渲染走 resourceScanStageLabel）。 */
  stage: string | null;
  elapsedMs: number;
  reasonCode: string | null;
  sourceOutcomes: ScanSnapshotSourceOutcome[];
}

/** 结构兼容 WS 进度事件的输入面（InfrastructureConnectionProgressEvent 满足之）。 */
export interface ScanProgressEventLike {
  jobId: string;
  stage: string;
  status: string;
  sourceKey: string | null;
  sourceDisplayName: string | null;
  elapsedMs: number;
  reasonCode: string | null;
}

const SNAPSHOT_TERMINAL_STATUSES = new Set(['COMPLETED', 'PARTIAL', 'FAILED', 'CANCELLED']);
const SOURCE_OUTCOME_STATUSES = new Set(['COMPLETED', 'FAILED']);

function freshScanSnapshot(event: ScanProgressEventLike): ScanRefreshSnapshot {
  return {
    jobId: event.jobId,
    capturedAt: new Date().toISOString(),
    status: 'RUNNING',
    stage: event.stage,
    elapsedMs: 0,
    reasonCode: null,
    sourceOutcomes: [],
  };
}

export function isScanSnapshotTerminal(snapshot: ScanRefreshSnapshot): boolean {
  return SNAPSHOT_TERMINAL_STATUSES.has(snapshot.status);
}

/**
 * 快照归约（纯函数）：只跟**资源刷新任务**——以 SCAN_SOURCE 逐源事件为锚
 * （连接刷新/只读验证没有该 stage），jobId 不匹配的并行事件忽略；终态后再见
 * SCAN_SOURCE 即视为新任务重新锚定。失败时返回 null 表示「与本任务无关」。
 */
export function reduceScanSnapshotEvent(
  current: ScanRefreshSnapshot | null,
  event: ScanProgressEventLike,
): ScanRefreshSnapshot | null {
  const sourceLevel = event.stage === 'SCAN_SOURCE' && event.sourceKey !== null;
  let base: ScanRefreshSnapshot;
  if (current === null) {
    if (!sourceLevel) {
      return current;
    }
    base = freshScanSnapshot(event);
  } else if (isScanSnapshotTerminal(current)) {
    // 终态不可翻回：同 job 的迟到事件（WS 重放/乱序）直接丢弃；
    // 不同 jobId 的 SCAN_SOURCE = 新一轮手动刷新，重新锚定。
    if (!sourceLevel || event.jobId === current.jobId) {
      return current;
    }
    base = freshScanSnapshot(event);
  } else {
    if (event.jobId !== current.jobId) {
      return current;
    }
    base = current;
  }

  const outcomes = new Map(base.sourceOutcomes.map((outcome) => [outcome.sourceKey, outcome]));
  if (sourceLevel && SOURCE_OUTCOME_STATUSES.has(event.status)) {
    outcomes.set(event.sourceKey as string, {
      sourceKey: event.sourceKey as string,
      sourceDisplayName: event.sourceDisplayName,
      status: event.status as 'COMPLETED' | 'FAILED',
      reasonCode: event.reasonCode,
    });
  }
  const outcomeList = Array.from(outcomes.values());
  const terminal = !sourceLevel && SNAPSHOT_TERMINAL_STATUSES.has(event.status);
  return {
    jobId: base.jobId,
    capturedAt: base.capturedAt,
    status: terminal ? event.status : 'RUNNING',
    stage: sourceLevel ? base.stage : event.stage,
    elapsedMs: Math.max(base.elapsedMs, event.elapsedMs),
    reasonCode: terminal ? event.reasonCode : base.reasonCode,
    sourceOutcomes: outcomeList,
  };
}

/** 事件里没带成功/失败计数（reducer 里是派生值），落盘口径由消费方由此派生。 */
export function scanSnapshotCounts(snapshot: ScanRefreshSnapshot): { success: number; failed: number } {
  return {
    success: snapshot.sourceOutcomes.filter((outcome) => outcome.status === 'COMPLETED').length,
    failed: snapshot.sourceOutcomes.filter((outcome) => outcome.status === 'FAILED').length,
  };
}

/**
 * 快照终态 → 徽标语气/词面。词面与 connectionJobOutcome（连接任务终态视图）同词：
 * 已完成/部分完成/已取消/未完成——同一 WS 任务的两种呈现不得各造一套词。
 */
export function scanSnapshotStatusPresentation(status: string): { tone: 'success' | 'warning' | 'error' | 'info'; label: string } {
  if (status === 'COMPLETED') return { tone: 'success', label: '已完成' };
  if (status === 'PARTIAL') return { tone: 'warning', label: '部分完成' };
  if (status === 'CANCELLED') return { tone: 'warning', label: '已取消' };
  if (status === 'FAILED') return { tone: 'error', label: '未完成' };
  return { tone: 'info', label: '进行中' };
}

// ── localStorage 存取（storage 可注入：node 测试传 mock，组件传 window.localStorage） ──

export interface ScanSnapshotStorage {
  getItem(key: string): string | null;
  setItem(key: string, value: string): void;
  removeItem(key: string): void;
}

function isScanRefreshSnapshot(value: unknown): value is ScanRefreshSnapshot {
  if (value === null || typeof value !== 'object') return false;
  const candidate = value as Partial<ScanRefreshSnapshot>;
  return typeof candidate.jobId === 'string'
    && typeof candidate.capturedAt === 'string'
    && typeof candidate.status === 'string'
    && typeof candidate.elapsedMs === 'number'
    && Array.isArray(candidate.sourceOutcomes);
}

/** 读最近一次快照；无/损坏/隐私模式一律 null（快照是增强，不是数据面）。 */
export function loadScanSnapshot(storage: ScanSnapshotStorage = consolePrefsStorage): ScanRefreshSnapshot | null {
  try {
    const raw = storage.getItem(SCAN_SNAPSHOT_STORAGE_KEY);
    if (!raw) return null;
    return isScanRefreshSnapshot(JSON.parse(raw)) ? (JSON.parse(raw) as ScanRefreshSnapshot) : null;
  } catch {
    return null;
  }
}

export function saveScanSnapshot(
  snapshot: ScanRefreshSnapshot,
  storage: ScanSnapshotStorage = consolePrefsStorage,
): void {
  try {
    storage.setItem(SCAN_SNAPSHOT_STORAGE_KEY, JSON.stringify(snapshot));
  } catch { /* 隐私模式/配额满：只失去回看，不影响本次会话 */ }
}

export function clearScanSnapshot(storage: ScanSnapshotStorage = consolePrefsStorage): void {
  try {
    storage.removeItem(SCAN_SNAPSHOT_STORAGE_KEY);
  } catch { /* 同上 */ }
}
