/**
 * 资源分布可视化·纯逻辑层（2026-11-21 波7 K5，用户令「聚合识别做到极致」）。
 *
 * 三件套的数据整形都在这里（node:test 原生 type-stripping 不解析 JSX，可单测的
 * 归一/pivot/tone 判定必须留在 .ts——columnFunnelView 同款惯例）：
 * ① 规模分布直方图：memberHistogram 桶模型归一（缺席 → null 诚实降级）；
 * ② 实例×类型热力矩阵：稀疏 cells → 行=实例/列=类型矩阵 + tone 分档 + 行列合计；
 * ③ 跨源收养审计：adoptedGroups 视图模型（sourceCount 排序/provider 徽标 tone/
 *    孤儿 tone 判定）。
 *
 * 缺席纪律（沿列漏斗契约⑧先例）：后端 K4 子波3 未上线时字段是 undefined、
 * 聚合失败是 null——两种情况都返回 null/空视图，由渲染层隐藏区块或给
 * 「后端未提供」空态，**绝不拿当前页数据冒充全量**。
 */
import type {
  AdoptionAuditVO,
  CatalogStats,
  InstanceTypeMatrixVO,
} from '../../api/infrastructure';
import { productFamilyTone, type ProductFamilyTone } from '../connections/connectionPagePresentation';

/* ═══ ① 规模分布直方图 ═══ */

/** 后端约定的固定桶序（对数感知分桶：小表多、大表少的真实分布才可读）。 */
export const MEMBER_HISTOGRAM_BUCKET_ORDER = ['1', '2-4', '5-16', '17-64', '65-256', '257+'] as const;

export interface MemberHistogramBucket {
  /** 桶标识（canonical 六桶之一，或后端自定义 label 原样缀尾）。 */
  key: string;
  /** 展示标签（后端 label 缺失时用 key）。 */
  label: string;
  /** 该桶逻辑资源组数（主读数——「多少个资源长这样大」）。 */
  groupCount: number;
  /** 该桶成员总数（副读数——「这些组一共多少物理成员」）。 */
  memberSum: number;
  /** 组数占比（0..1，分母=全桶组数合计）。 */
  share: number;
  /** 横条宽度百分比（分母=全桶最大组数，最长满格；下限 2% 防零宽）。 */
  barPercent: number;
}

/**
 * memberHistogram 归一：固定桶序重排（后端乱序也稳定）、非法行剔除（负计数/空标签）、
 * 同桶重复行合并（后端分片聚合的防御口径）。缺席（undefined/null/空数组）→ **null**：
 * 调用方据此隐藏「规模分布」区——与契约⑧「没有全量就不装」同款诚实纪律。
 */
export function normalizeMemberHistogram(
  raw: CatalogStats['memberHistogram'],
): MemberHistogramBucket[] | null {
  if (!raw || !raw.length) return null;
  const merged = new Map<string, MemberHistogramBucket>();
  for (const row of raw) {
    const label = (row?.label ?? '').trim();
    const groupCount = Number(row?.groupCount) || 0;
    const memberSum = Number(row?.memberSum) || 0;
    if (!label || groupCount < 0 || memberSum < 0) continue;
    const existing = merged.get(label);
    if (existing) {
      // 同桶重复：计数累加（合并不覆盖——覆盖会静默丢组）
      existing.groupCount += groupCount;
      existing.memberSum += memberSum;
      continue;
    }
    merged.set(label, { key: label, label, groupCount, memberSum, share: 0, barPercent: 0 });
  }
  const canonical = MEMBER_HISTOGRAM_BUCKET_ORDER as readonly string[];
  // 固定桶序在前，后端自定义桶按到达序缀尾（未知桶不丢——它是后端想说的东西）
  const ordered = [
    ...canonical.flatMap((key) => (merged.has(key) ? [merged.get(key)!] : [])),
    ...[...merged.values()].filter((bucket) => !canonical.includes(bucket.key)),
  ];
  if (!ordered.length) return null;
  const totalGroups = ordered.reduce((sum, bucket) => sum + bucket.groupCount, 0);
  const maxGroups = ordered.reduce((peak, bucket) => Math.max(peak, bucket.groupCount), 0);
  return ordered.map((bucket) => ({
    ...bucket,
    share: totalGroups > 0 ? bucket.groupCount / totalGroups : 0,
    barPercent: bucket.groupCount > 0 && maxGroups > 0
      ? Math.min(100, Math.max(2, Math.round((bucket.groupCount / maxGroups) * 100)))
      : 0,
  }));
}

/** 读数带下「规模分布」区的缺席判定（undefined/null/归一后为空都算缺席）。 */
export function memberHistogramAbsent(stats: CatalogStats | null | undefined): boolean {
  return normalizeMemberHistogram(stats?.memberHistogram) === null;
}

/* ═══ ② 实例×类型热力矩阵 ═══ */

export interface MatrixRow {
  instanceId: string;
  instanceName: string;
  /** 行合计（该实例全部类型计数和）。 */
  total: number;
  /** 列 resourceType → 计数（稀疏：无格 = 0）。 */
  cells: Record<string, number>;
}

export interface MatrixViewModel {
  /** 行=实例，按合计降序（同合计按实例名字典序稳定）。 */
  rows: MatrixRow[];
  /** 列=资源类型，按合计降序（同合计按类型名字典序稳定）。 */
  types: Array<{ resourceType: string; total: number }>;
  /** 全矩阵计数和（=各行合计和=各列合计和，枢轴不变量）。 */
  grandTotal: number;
}

/**
 * 稀疏 cells → 矩阵视图模型：行=实例、列=资源类型，双侧带合计。
 * 空 cells / null 入参 → 空视图（rows/types 全空），渲染层据此走空态。
 */
export function pivotInstanceTypeMatrix(
  cells: InstanceTypeMatrixVO['cells'] | null | undefined,
): MatrixViewModel {
  const rowIndex = new Map<string, MatrixRow>();
  const typeTotals = new Map<string, number>();
  for (const cell of cells ?? []) {
    const instanceId = (cell?.instanceId ?? '').trim();
    const resourceType = (cell?.resourceType ?? '').trim();
    const count = Number(cell?.count) || 0;
    if (!instanceId || !resourceType || count <= 0) continue;
    let row = rowIndex.get(instanceId);
    if (!row) {
      row = {
        instanceId,
        instanceName: (cell?.instanceName ?? '').trim() || instanceId,
        total: 0,
        cells: {},
      };
      rowIndex.set(instanceId, row);
    }
    row.cells[resourceType] = (row.cells[resourceType] ?? 0) + count;
    row.total += count;
    typeTotals.set(resourceType, (typeTotals.get(resourceType) ?? 0) + count);
  }
  const rows = [...rowIndex.values()].sort(
    (left, right) => right.total - left.total || left.instanceName.localeCompare(right.instanceName),
  );
  const types = [...typeTotals.entries()]
    .map(([resourceType, total]) => ({ resourceType, total }))
    .sort((left, right) => right.total - left.total || left.resourceType.localeCompare(right.resourceType));
  return {
    rows,
    types,
    grandTotal: rows.reduce((sum, row) => sum + row.total, 0),
  };
}

/** 矩阵格 tone 分档：空 / 低 / 中 / 高（相对全矩阵最大格，热力由密度说话）。 */
export type MatrixCellTone = 'empty' | 'low' | 'mid' | 'high';

export function matrixCellTone(count: number, maxCount: number): MatrixCellTone {
  if (count <= 0 || maxCount <= 0) return 'empty';
  const ratio = count / maxCount;
  if (ratio >= 0.6) return 'high';
  if (ratio >= 0.25) return 'mid';
  return 'low';
}

/** 矩阵端点缺席判定（旧后端无该端点 / 空 cells 都算缺席，渲染层给诚实空态）。 */
export function instanceTypeMatrixAbsent(matrix: InstanceTypeMatrixVO | null | undefined): boolean {
  return !matrix || !Array.isArray(matrix.cells) || matrix.cells.length === 0;
}

/* ═══ ③ 跨源收养审计 ═══ */

export interface AdoptionSourceView {
  sourceKey: string;
  providerType: string;
  environment: string;
  memberCount: number;
  lastSeenAtEpochMs: number;
  /** 来源徽标的分类色档（providerType 经 productFamilyTone 同值恒同色）。 */
  tone: ProductFamilyTone;
}

export interface AdoptionGroupView {
  logicalKey: string;
  displayName: string;
  /** 来源数（≥2 才留——单源组不是「跨源收养」，列出来只会稀释信号）。 */
  sourceCount: number;
  /** 组内全部来源成员数合计（收养规模的直觉读数）。 */
  memberTotal: number;
  sources: AdoptionSourceView[];
}

/**
 * adoptedGroups → 视图模型：过滤单源组、按 sourceCount 降序（同数按 displayName
 * 字典序稳定）；sources 保持后端序（后端按优先级给出，前端不重排收养关系）。
 */
export function adoptionGroupViews(
  adoptedGroups: AdoptionAuditVO['adoptedGroups'] | null | undefined,
): AdoptionGroupView[] {
  return (adoptedGroups ?? [])
    .filter((group) => Array.isArray(group?.sources) && group.sources.length >= 2)
    .map((group) => {
      const sources: AdoptionSourceView[] = group.sources.map((source) => ({
        sourceKey: source?.sourceKey ?? '',
        providerType: source?.providerType ?? '',
        environment: source?.environment ?? '',
        memberCount: Number(source?.memberCount) || 0,
        lastSeenAtEpochMs: Number(source?.lastSeenAtEpochMs) || 0,
        tone: productFamilyTone(source?.providerType),
      }));
      return {
        logicalKey: group?.logicalKey ?? '',
        displayName: (group?.displayName ?? '').trim() || (group?.logicalKey ?? ''),
        sourceCount: sources.length,
        memberTotal: sources.reduce((sum, source) => sum + source.memberCount, 0),
        sources,
      };
    })
    .sort((left, right) => right.sourceCount - left.sourceCount
      || left.displayName.localeCompare(right.displayName));
}

/** 孤儿嫌疑行的 tone 判定：源已失败或仍有活跃资源 = error（要人管），否则 warning。 */
export function orphanSuspectTone(orphan: AdoptionAuditVO['orphanSuspects'][number]): 'error' | 'warning' {
  if (orphan?.scanStatus === 'FAILED') return 'error';
  if ((Number(orphan?.activeResources) || 0) > 0) return 'error';
  return 'warning';
}

/** 审计端点缺席判定（null=端点不在/请求失败；空载荷不算缺席——那是「无跨源无孤儿」的结论）。 */
export function adoptionAuditAbsent(audit: AdoptionAuditVO | null | undefined): boolean {
  return audit === null || audit === undefined;
}

/* ══ 2026-11-22 翻页补缺：跨源组「加载更多」的累积视图模型 ══ */

/** 多页累积结果：groups=各页 adoptedGroups 串接去重；翻页态由最后一页说话。 */
export interface AdoptionAuditAccumulated {
  groups: AdoptionAuditVO['adoptedGroups'];
  /** 后端还有下一页时的下一页起点（null=翻完或旧后端无翻页）。 */
  nextOffset: number | null;
  /** 旧后端截断但无 nextOffset（端点不支持翻页）——渲染层保留静态「已截断」标注。 */
  truncatedWithoutPaging: boolean;
}

/**
 * 第一页（props 注入）+ Drawer 内追加页合并：
 * - groups 按 logicalKey 去重（先出现优先——offset 翻页跨请求数据漂移时重行
 *   不二现；漏行是目录快照的固有口径，不冒充全量）；
 * - 翻页态取**最后一个非空页**（首页截断 + 追加页翻完 = 翻完）；
 * - 全部页缺席（null/undefined）→ 空视图 + nextOffset=null（诚实降级）。
 */
export function accumulateAdoptionAudit(
  first: AdoptionAuditVO | null | undefined,
  extraPages: Array<AdoptionAuditVO | null | undefined>,
): AdoptionAuditAccumulated {
  const pages = [first, ...extraPages].filter(
    (page): page is AdoptionAuditVO => page !== null && page !== undefined,
  );
  const groups: AdoptionAuditVO['adoptedGroups'] = [];
  const seenKeys = new Set<string>();
  for (const page of pages) {
    for (const group of page.adoptedGroups ?? []) {
      const logicalKey = group?.logicalKey ?? '';
      if (!logicalKey || seenKeys.has(logicalKey)) continue;
      seenKeys.add(logicalKey);
      groups.push(group);
    }
  }
  const last = pages.length ? pages[pages.length - 1] : null;
  const nextOffset = typeof last?.nextOffset === 'number' ? last.nextOffset : null;
  return {
    groups,
    nextOffset,
    truncatedWithoutPaging: last !== null
      && Boolean(last.truncated)
      && typeof last?.nextOffset !== 'number',
  };
}

/* ══ 2026-11-21 波8 B3：聚合观测 + 对账 + 扩维的视图模型 ══ */

/** 分片模式分布行（adoption-audit 观测；复用 memberHistogram 的横条渲染范式）。 */
export interface ShardPatternBucket {
  key: string;
  label: string;
  groupCount: number;
  /** 占比（0..1，分母=全模式组数合计）。 */
  share: number;
  /** 横条宽度百分比（分母=最大模式组数，下限 2% 防零宽）。 */
  barPercent: number;
}

/**
 * shardPatternCounts 归一：非法行剔除（负计数）、'NONE' 译作「非分片」（裸枚举
 * 不出裸码纪律）；缺席（undefined/null/空数组）→ null（诚实降级，渲染层隐藏）。
 * 桶序按组数降序（同数按名升序稳定）——分布条的主读数就是规模。
 */
export function normalizeShardPatternCounts(
  raw: AdoptionAuditVO['shardPatternCounts'],
): ShardPatternBucket[] | null {
  if (!raw || !raw.length) return null;
  const SHARD_PATTERN_LABELS: Record<string, string> = {
    NONE: '非分片',
    HASH: '哈希分片',
    RANGE: '范围分片',
    LIST: '列表分片',
    PHYSICAL_ONLY: '物理独立表',
  };
  const merged = new Map<string, ShardPatternBucket>();
  for (const row of raw) {
    const key = (row?.shardPattern ?? '').trim();
    const groupCount = Number(row?.groupCount) || 0;
    if (!key || groupCount < 0) continue;
    const existing = merged.get(key);
    if (existing) {
      existing.groupCount += groupCount;
      continue;
    }
    merged.set(key, {
      key,
      label: SHARD_PATTERN_LABELS[key] ?? key,
      groupCount,
      share: 0,
      barPercent: 0,
    });
  }
  const ordered = [...merged.values()].sort(
    (left, right) => right.groupCount - left.groupCount || left.key.localeCompare(right.key));
  if (!ordered.length) return null;
  const total = ordered.reduce((sum, bucket) => sum + bucket.groupCount, 0);
  const peak = ordered.reduce((max, bucket) => Math.max(max, bucket.groupCount), 0);
  return ordered.map((bucket) => ({
    ...bucket,
    share: total > 0 ? bucket.groupCount / total : 0,
    barPercent: bucket.groupCount > 0 && peak > 0
      ? Math.min(100, Math.max(2, Math.round((bucket.groupCount / peak) * 100)))
      : 0,
  }));
}

/** 扫描计数对账归因四态（与后端 InfrastructureCatalogStatsVO.SourceReconcile 同源）。 */
export type SourceReconcileStatus = 'MATCHED' | 'PARTIAL_CAPPED' | 'GRACE_RETAINED' | 'DRIFT';

/** 对账明细抽屉顶部状态分段筛选值。 */
export type SourceReconcileFilterTab = 'ALL_DIFF' | SourceReconcileStatus | 'ALL';

/** 扫描计数对账行（catalog-stats 附；仅 DRIFT 属于真异常，PARTIAL_CAPPED/GRACE_RETAINED 属预期保留）。 */
export interface SourceReconcileView {
  sourceKey: string;
  /** 人类可读来源名（后端 sourceLabel 优先；旧后端缺席时拼 providerType · environment 或退回短 key）。 */
  sourceLabel: string;
  /** sourceKey 的 12 位短形式（人读锚点；完整 key 进 title）。 */
  shortKey: string;
  providerType: string;
  environment: string;
  scannedCount: number;
  catalogActiveCount: number;
  /** 宽限期待下线观察行数（consecutive_missing_count > 0）。 */
  graceRetainedCount: number;
  /** 最近一轮扫描状态（SUCCESS / PARTIAL / FAILED 等；旧后端缺席为 null）。 */
  scanStatus: string | null;
  /** 扫描错误码（如 SOURCE_PARTIAL；无错误为 null）。 */
  errorCode: string | null;
  /** 归因四态：MATCHED / PARTIAL_CAPPED / GRACE_RETAINED / DRIFT。 */
  reconcileStatus: SourceReconcileStatus;
  /** 差值 = 扫描计数 - 目录活跃计数（非零即存在计数差异）。 */
  delta: number;
  /** delta 非零（是否真异常请以 reconcileStatus === 'DRIFT' 为准）。 */
  inconsistent: boolean;
}

export interface SourceReconcileSummary {
  total: number;
  driftCount: number;
  partialCount: number;
  graceCount: number;
  matchedCount: number;
  /** 所有 delta !== 0 的来源总数（drift + partial + grace）。 */
  diffCount: number;
}

const RECONCILE_STATUS_RANK: Record<SourceReconcileStatus, number> = {
  DRIFT: 0,
  PARTIAL_CAPPED: 1,
  GRACE_RETAINED: 2,
  MATCHED: 3,
};

function resolveReconcileStatus(
  rawStatus: string | null | undefined,
  delta: number,
  scanStatus: string | null,
  scannedCount: number,
  catalogActiveCount: number,
  graceRetainedCount: number,
): SourceReconcileStatus {
  const upper = (rawStatus ?? '').trim().toUpperCase();
  if (
    upper === 'MATCHED'
    || upper === 'PARTIAL_CAPPED'
    || upper === 'GRACE_RETAINED'
    || upper === 'DRIFT'
  ) {
    return upper;
  }
  if (delta === 0) return 'MATCHED';
  if ((scanStatus ?? '').toUpperCase() === 'PARTIAL') return 'PARTIAL_CAPPED';
  if (
    delta < 0
    && (scanStatus ?? '').toUpperCase() === 'SUCCESS'
    && catalogActiveCount - graceRetainedCount === scannedCount
  ) {
    return 'GRACE_RETAINED';
  }
  return 'DRIFT';
}

function fallbackReconcileLabel(
  rawLabel: string | null | undefined,
  providerType: string,
  environment: string,
  shortKey: string,
): string {
  const trimmed = (rawLabel ?? '').trim();
  if (trimmed) return trimmed;
  const parts = [providerType, environment].filter((part) => part && part !== '-');
  return parts.length ? parts.join(' · ') : shortKey;
}

/**
 * sourceReconcile 归一：缺席（undefined/null）→ null（诚实降级）；负计数/空 key
 * 行剔除。兼顾新后端四态归因（MATCHED / PARTIAL_CAPPED / GRACE_RETAINED / DRIFT）
 * 与旧后端三元组兜底；排序按真异常 DRIFT 最前 → 限流保留 → 宽限观察 → 一致。
 */
export function normalizeSourceReconcile(
  raw: CatalogStats['sourceReconcile'],
): SourceReconcileView[] | null {
  if (!raw) return null;
  const rows: SourceReconcileView[] = [];
  for (const row of raw) {
    const sourceKey = (row?.sourceKey ?? '').trim();
    if (!sourceKey) continue;
    const scannedCount = Number(row?.scannedCount) || 0;
    const catalogActiveCount = Number(row?.catalogActiveCount) || 0;
    if (scannedCount < 0 || catalogActiveCount < 0) continue;
    const parsedGrace = Number(row?.graceRetainedCount);
    const graceRetainedCount = Number.isFinite(parsedGrace) && parsedGrace > 0 ? parsedGrace : 0;
    // delta 后端已算；旧后端/异常形态缺失时用三元组前两元就地重算（口径同服务层）
    const parsedDelta = Number(row?.delta);
    const delta = Number.isFinite(parsedDelta)
      ? parsedDelta
      : scannedCount - catalogActiveCount;
    const scanStatus = (row?.scanStatus ?? '').trim() || null;
    const errorCode = (row?.errorCode ?? '').trim() || null;
    const providerType = (row?.providerType ?? '').trim() || '-';
    const environment = (row?.environment ?? '').trim() || '-';
    const shortKey = sourceKey.slice(0, 12);
    const reconcileStatus = resolveReconcileStatus(
      row?.reconcileStatus,
      delta,
      scanStatus,
      scannedCount,
      catalogActiveCount,
      graceRetainedCount,
    );
    rows.push({
      sourceKey,
      sourceLabel: fallbackReconcileLabel(row?.sourceLabel, providerType, environment, shortKey),
      shortKey,
      providerType,
      environment,
      scannedCount,
      catalogActiveCount,
      graceRetainedCount,
      scanStatus,
      errorCode,
      reconcileStatus,
      delta,
      inconsistent: delta !== 0,
    });
  }
  return rows.sort((left, right) => (
    RECONCILE_STATUS_RANK[left.reconcileStatus] - RECONCILE_STATUS_RANK[right.reconcileStatus]
    || Math.abs(right.delta) - Math.abs(left.delta)
    || left.sourceKey.localeCompare(right.sourceKey)
  ));
}

/** 汇总对账四态计数，驱动顶部观测条精准分色与抽屉分段计数。 */
export function summarizeSourceReconcile(
  rows: readonly SourceReconcileView[] | null | undefined,
): SourceReconcileSummary {
  let driftCount = 0;
  let partialCount = 0;
  let graceCount = 0;
  let matchedCount = 0;
  for (const row of rows ?? []) {
    if (row.reconcileStatus === 'DRIFT') driftCount += 1;
    else if (row.reconcileStatus === 'PARTIAL_CAPPED') partialCount += 1;
    else if (row.reconcileStatus === 'GRACE_RETAINED') graceCount += 1;
    else matchedCount += 1;
  }
  const diffCount = driftCount + partialCount + graceCount;
  return {
    total: diffCount + matchedCount,
    driftCount,
    partialCount,
    graceCount,
    matchedCount,
    diffCount,
  };
}

/** 按对账抽屉顶部状态分段筛选行集。 */
export function filterSourceReconcileRows(
  rows: readonly SourceReconcileView[],
  tab: SourceReconcileFilterTab,
): SourceReconcileView[] {
  if (tab === 'ALL') return [...rows];
  if (tab === 'ALL_DIFF') return rows.filter((row) => row.reconcileStatus !== 'MATCHED');
  return rows.filter((row) => row.reconcileStatus === tab);
}

/** 对账四态中文标签、语义色与解释文案单源。 */
export function reconcileStatusPresentation(status: SourceReconcileStatus): {
  label: string;
  tone: 'error' | 'info' | 'neutral' | 'success';
  hint: string;
} {
  switch (status) {
    case 'DRIFT':
      return {
        label: '异常差异',
        tone: 'error',
        hint: '扫描计数与目录活跃计数存在未解释差异，需排查扫描失败或目录残留',
      };
    case 'PARTIAL_CAPPED':
      return {
        label: '限流保留',
        tone: 'info',
        hint: '超大来源限流或部分扫描，目录按设计保留历史存量，属预期行为',
      };
    case 'GRACE_RETAINED':
      return {
        label: '宽限观察',
        tone: 'neutral',
        hint: '差值完全由宽限期待下线观察行（consecutive_missing_count > 0）解释，属预期行为',
      };
    default:
      return {
        label: '一致',
        tone: 'success',
        hint: '最近一轮扫描计数与目录活跃数完全一致',
      };
  }
}

/** provider 维计数行（catalog-stats 扩维；FacetCount 直转 + 同名合并）。 */
export function providerCountViews(
  raw: CatalogStats['providerCounts'],
): Array<{ providerType: string; count: number }> | null {
  if (!raw) return null;
  const merged = new Map<string, number>();
  for (const row of raw) {
    const providerType = (row?.providerType ?? '').trim();
    if (!providerType) continue;
    merged.set(providerType, (merged.get(providerType) ?? 0) + (Number(row?.count) || 0));
  }
  return [...merged.entries()]
    .map(([providerType, count]) => ({ providerType, count }))
    .sort((left, right) => right.count - left.count
      || left.providerType.localeCompare(right.providerType));
}
