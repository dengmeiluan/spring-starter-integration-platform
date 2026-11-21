/**
 * 资源目录列漏斗·纯逻辑层（2026-11-21 W-FACET，标杆 ES 控制台 BrowserView QRT 列漏斗法则）。
 * 与 React 层（ColumnFunnel.tsx）分离的原因：node:test 原生 type-stripping 不解析 JSX，
 * 可单测的分布装配/值内过滤/回写切换/当前页聚合状态机必须留在 .ts——本仓「视图纯函数
 * 进 features 下各 <x>View.ts」的同款惯例（panelSparkline / locationHealthView 同族）。
 *
 * 数据源口径（诚实原则，不装全量）：
 * - resourceType / productType / structureStatus 优先消费 REST catalog-stats
 *   （后端 GROUP BY 一次产出的全量值分布，不受当前筛选影响）；
 * - environments：2026-11-21 波7 后端补了 environmentCounts 全量维（逻辑组表
 *   string_to_array 聚合，失败降级 null）——在场时切全量口径并标注「全量」，
 *   缺席/null 时降级「基于当前页」客户端聚合（页面层装配为权威口径，本文件
 *   只提供聚合原语 aggregateArrayFieldDistribution，两态选择在页面层）；
 * - catalog-stats 未返回/加载失败时，各列同样降级当前页聚合，面板标注同步降级。
 */
import { connectionEnvironmentLabel, isProductionEnvironment } from '../connections/connectionCapabilities';
import { productFamilyTone } from '../connections/connectionPagePresentation';
import type { InfrastructureStructureStatus } from '../../api/infrastructure';
import {
  STRUCTURE_FILTER_OPTIONS,
  productTypeLabel,
  resourceTypeLabel,
  resourceTypeTone,
  structureStatusPresentation,
} from './resourceLocatorView';

/** 值分布的原始计数行（REST stats 映射与客户端聚合的统一中间形态）。 */
export interface FunnelCountRow {
  value: string;
  count: number;
}

/**
 * 面板数据口径标注。'catalog-stats' = REST 全量；'current-page' = 当前已加载行
 * 客户端聚合——后者必须在面板明示「基于当前页」，不得冒充全量。
 */
export type FunnelScope = 'catalog-stats' | 'current-page';

export interface FunnelEntry {
  value: string;
  label: string;
  count: number;
  /** 占比（0..1，分母=分布内总计数）：mini-bar 旁 Tooltip 的「占比 xx.x%」用。 */
  share: number;
  /** mini-bar 宽度百分比（分母=分布内最大计数，最长满格）：横向视觉可比用。 */
  barPercent: number;
  /** 分类/语义 tone（cyan/violet/purple/success/warning/error/neutral…），映射 CSS 色变量。 */
  tone: string;
}

/**
 * mini-bar 宽度：count/maxCount 归一（ES 控制台 doc_count 同款——最长值满格，
 * 其余按比例），下限 2% 防 0 宽不可见，上限 100%。非正值（0 计数行本就被
 * buildFunnelEntries 剔除）与空分布返回 0。
 */
export function funnelBarWidth(count: number, maxCount: number): number {
  if (count <= 0 || maxCount <= 0) return 0;
  return Math.min(100, Math.max(2, Math.round((count / maxCount) * 100)));
}

/**
 * 计数行 → 面板条目：剔除空值/零计数，计数降序（同计数按值字典序稳定排序），
 * 逐行计算 share（/total）与 barPercent（/max）。
 */
export function buildFunnelEntries(
  rows: readonly FunnelCountRow[],
  labelOf: (value: string) => string,
  toneOf: (value: string) => string,
): FunnelEntry[] {
  const counted = rows.filter((row) => row.count > 0 && row.value);
  const total = counted.reduce((sum, row) => sum + row.count, 0);
  const max = counted.reduce((peak, row) => Math.max(peak, row.count), 0);
  return counted
    .map((row) => ({
      value: row.value,
      label: labelOf(row.value),
      count: row.count,
      share: total > 0 ? row.count / total : 0,
      barPercent: funnelBarWidth(row.count, max),
      tone: toneOf(row.value),
    }))
    .sort((left, right) => right.count - left.count || left.value.localeCompare(right.value));
}

/**
 * 值内搜索：大小写不敏感包含，值原文与展示标签双通道匹配（用户记得中文标签
 * 「结构漂移」与记得枚举值 STRUCTURE_DRIFT 都能命中）。空关键词返回全量副本。
 */
export function filterFunnelEntries(
  entries: readonly FunnelEntry[],
  keyword: string,
): FunnelEntry[] {
  const needle = keyword.trim().toLowerCase();
  if (!needle) return [...entries];
  return entries.filter((entry) => (
    entry.value.toLowerCase().includes(needle)
    || entry.label.toLowerCase().includes(needle)
  ));
}

/**
 * 点选即筛的对称切换：未选→追加到尾部（保持既有选中序，与工具栏 Select 的
 * 多选回写兼容），已选→移除。返回新数组，不动入参（React 状态纪律）。
 */
export function toggleFunnelValue(selected: readonly string[], value: string): string[] {
  return selected.includes(value)
    ? selected.filter((item) => item !== value)
    : [...selected, value];
}

/**
 * 降级口径聚合：当前已加载行（服务端分页的一页）按取值函数展平计数。
 * 环境列（数组字段 environments）与 stats 缺席时的三列降级共用。
 */
export function aggregateArrayFieldDistribution<T>(
  rows: readonly T[],
  pick: (row: T) => readonly string[] | null | undefined,
): FunnelCountRow[] {
  const counts = new Map<string, number>();
  for (const row of rows) {
    for (const raw of pick(row) ?? []) {
      const value = String(raw ?? '').trim();
      if (!value) continue;
      counts.set(value, (counts.get(value) ?? 0) + 1);
    }
  }
  return [...counts.entries()].map(([value, count]) => ({ value, count }));
}

/**
 * tone → CSS 色变量：分类三档走 --infra-*（与 infra-semantic-tag--cyan/violet/purple
 * 同 token，亮暗成对），语义档走 --qh-*（success/warning/error），中性走次级文字色。
 * 未知 tone 兜底中性灰——mini-bar 永不裸写色值（69 轮零 JS 换肤纪律的变量级联）。
 */
const FUNNEL_TONE_COLOR_VARS: Record<string, string> = {
  success: 'var(--qh-success)',
  warning: 'var(--qh-warning)',
  error: 'var(--qh-error)',
  info: 'var(--qh-primary)',
  neutral: 'var(--qh-text-secondary)',
  cyan: 'var(--infra-cyan)',
  violet: 'var(--infra-violet)',
  purple: 'var(--infra-purple)',
};

export function funnelToneColorVar(tone: string): string {
  return FUNNEL_TONE_COLOR_VARS[tone] ?? FUNNEL_TONE_COLOR_VARS.neutral;
}

/** 四漏斗列的值 → 展示标签（与表格单元格同口径，同一值不两套文案）。 */
export const RESOURCE_FUNNEL_LABELERS = {
  resourceType: resourceTypeLabel,
  productType: productTypeLabel,
  environment: connectionEnvironmentLabel,
  structureStatus: (value: string) => (
    STRUCTURE_FILTER_OPTIONS.find((option) => option.value === value)?.label ?? String(value)
  ),
} as const;

/**
 * 四漏斗列的值 → mini-bar 色：资源类型/产品复用列单元格的分类色映射（同列同色，
 * 「资源类型=TABLE 的行是 violet」在列头分布里不变）；结构状态复用语义色
 * （漂移=warning 琥珀）；环境按 EnvTag 同款语义——生产=warning 琥珀、其余=cyan
 * （「生产」红线由 warning 独占，分类色不参与，polish.css 刀1 注释同款纪律）。
 */
export const RESOURCE_FUNNEL_TONES = {
  resourceType: resourceTypeTone,
  productType: productFamilyTone,
  environment: (value: string) => (isProductionEnvironment(value) ? 'warning' : 'cyan'),
  structureStatus: (value: string) => {
    const tone = structureStatusPresentation(value as InfrastructureStructureStatus).tone;
    return tone === 'default' ? 'neutral' : tone;
  },
} as const;
