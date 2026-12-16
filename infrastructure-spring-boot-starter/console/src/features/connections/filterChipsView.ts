import type { InfrastructureConnectionQuery, InfrastructureSuggestVO } from '../../api/infrastructure';
import {
  chipsOfQuery,
  withToggledChipValue,
  withoutChipValue,
  type FilterField,
} from '../../search/filterState.ts';

export type { FilterField };

/**
 * Plan2-C2：filter chips 行的视图模型——列表工具栏消费 filterState 状态机的唯一入口。
 *
 * - chips 可单独摘除（removeFilterChip）；
 * - 「+ 加条件」的下拉项来自后端 suggest-facets（中文值反查维度），已激活的同值剔除，
 *   点击经 toggleFilterChip 落定——chips 行与加条件共用同一个翻转入口，两处必然一致；
 * - 维度中文名与后端 InfrastructureSuggestService.DIMENSION_LABELS 同词（环境/提供商/...），
 *   「用户敲的就是他在界面上看到的那个词」。
 */

/** 维度中文名：与后端 InfrastructureSuggestService.DIMENSION_LABELS 逐词一致。 */
export const FILTER_FIELD_LABELS: Record<string, string> = {
  environments: '环境',
  productTypes: '产品',
  providerTypes: '提供商',
  parseStatuses: '解析状态',
  connectivityStatuses: '连通状态',
  credentialStatuses: '凭据状态',
  architectureTypes: '架构',
  healthStates: '健康',
  categories: '分类',
  accessModes: '访问模式',
  regions: '地域',
  instances: '实例',
  namespaces: '命名空间',
  groups: 'Group',
  exportFormats: '导出格式',
};

/** suggest 的单数维度名（后端 14 维）→ query 复数字段；exportFormats 无 suggest 维。 */
export const SUGGEST_DIMENSION_TO_FIELD: Record<string, FilterField> = {
  environment: 'environments',
  providerType: 'providerTypes',
  productType: 'productTypes',
  category: 'categories',
  architectureType: 'architectureTypes',
  accessMode: 'accessModes',
  parseStatus: 'parseStatuses',
  connectivityStatus: 'connectivityStatuses',
  credentialStatus: 'credentialStatuses',
  healthState: 'healthStates',
  region: 'regions',
  instance: 'instances',
  namespace: 'namespaces',
  group: 'groups',
};

/** chips 行的展示单元：title = `维度:值`（keyword 维直接显原词，不加前缀噪音）。 */
export interface FilterChipItem {
  key: string;
  field: FilterField;
  value: string;
  title: string;
}

export function filterChipItemsOf(query: InfrastructureConnectionQuery): FilterChipItem[] {
  return chipsOfQuery(query).map((chip) => ({
    key: `${chip.field}:${chip.value}`,
    field: chip.field,
    value: chip.value,
    title: chip.field === 'keyword'
      ? chip.value
      : `${FILTER_FIELD_LABELS[chip.field] || chip.field}:${chip.value}`,
  }));
}

/** 摘除一枚 chip（页面的 replaceQuery 是唯一的提交口）。 */
export function removeFilterChip(
  query: InfrastructureConnectionQuery,
  chip: Pick<FilterChipItem, 'field' | 'value'>,
): InfrastructureConnectionQuery {
  return withoutChipValue(query, chip.field, chip.value);
}

/** 翻转一枚 chip（chips 摘除与「+ 加条件」落定共用，两处行为必然一致）。 */
export function toggleFilterChip(
  query: InfrastructureConnectionQuery,
  field: FilterField,
  value: string,
): InfrastructureConnectionQuery {
  return withToggledChipValue(query, field, value);
}

/** 「+ 加条件」菜单项：维度中文名 + 值 + 计数 + 占比（share 经渲染层 clamp 到 [0,1]）。 */
export interface SuggestMenuItem {
  key: string;
  field: FilterField;
  value: string;
  /** `环境 = 生产`——维度中文名来自后端 dimensionLabel，与 chips 同词。 */
  label: string;
  count: number;
  sharePercent: number;
}

/** suggest 响应 → 菜单项；未知维度与已激活同值剔除（闭合契约：不产生野筛选）。 */
export function suggestMenuItems(
  suggests: readonly InfrastructureSuggestVO[] | null | undefined,
  query: InfrastructureConnectionQuery,
): SuggestMenuItem[] {
  const active = new Set(chipsOfQuery(query).map((chip) => `${chip.field}:${chip.value}`));
  const items: SuggestMenuItem[] = [];
  (Array.isArray(suggests) ? suggests : []).forEach((suggest) => {
    if (!suggest) {
      return;
    }
    const field = SUGGEST_DIMENSION_TO_FIELD[suggest.dimension];
    const value = (suggest.value || '').trim();
    if (!field || !value || active.has(`${field}:${value}`)) {
      return;
    }
    items.push({
      key: `${suggest.dimension}:${value}`,
      field,
      value,
      label: `${suggest.dimensionLabel || FILTER_FIELD_LABELS[field] || suggest.dimension} = ${suggest.label || value}`,
      count: suggest.count,
      sharePercent: Math.round(sharePercentOf(suggest.share) * 100),
    });
  });
  return items;
}

/** 后端刻意不钳制 share（A4 渲染层职责），这里钳到 [0,1] 再转百分比。 */
function sharePercentOf(share: number | null | undefined): number {
  if (share === null || share === undefined || !Number.isFinite(share)) {
    return 0;
  }
  return Math.min(Math.max(share, 0), 1);
}
