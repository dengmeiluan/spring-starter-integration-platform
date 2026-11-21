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
