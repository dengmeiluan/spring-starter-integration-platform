import type {
  InfrastructureResourceGroupVO,
  InfrastructureSuggestVO,
  ResourceSuggestItem,
} from '../../api/infrastructure';
import type { PaletteResultGroup, PaletteResultItem } from '../../pages/commandPaletteView.ts';
import { paletteObjectTypeLabel } from '../../pages/commandPaletteView.ts';
import { productTypeLabel, resourceTypeLabel } from './resourceLocatorView.ts';

/** 面板对象类型闭集里资源域的取值；分组标签由 paletteObjectTypeLabel 统一供词，不另立字面量。 */
const RESOURCE_OBJECT_TYPE = 'RESOURCE';

/**
 * 资源搜索结果 → 面板分组。资源域只产一个分组（不像连接域有多对象类型）。
 * 无 resourceKey 的记录丢弃：面板项点击要靠 objectKey 定位，空键是死出口。
 */
export const resourcePaletteGroups = (
  records: readonly InfrastructureResourceGroupVO[] | null | undefined,
): PaletteResultGroup[] => {
  const items: PaletteResultItem[] = [];
  (records || []).forEach((record) => {
    if (!record || !record.resourceKey) {
      return;
    }
    // 环境取首项：资源逻辑组跨环境同名，首个环境足够给定位线索，全量环境由详情页承担
    const environment = (record.environments || [])[0] || null;
    // 副标题只喂人眼，产品枚举必须过 label 函数；environment/productType 是导航上下文，
    // 宿主要拿它回填筛选，故保留后端原始枚举不中文化
    const subtitleParts = [
      environment,
      record.productType ? productTypeLabel(record.productType) : null,
    ].filter(Boolean);
    items.push({
      objectType: RESOURCE_OBJECT_TYPE,
      objectKey: record.resourceKey,
      // 名字空缺回退 objectKey：visibleResultGroups 只按 objectKey 过滤，
      // 空标题会留下一行可点却无字的死行（与 recentPaletteItems 的回退惯例一致）
      title: record.resourceName || record.resourceKey,
      subtitle: subtitleParts.length ? subtitleParts.join(' · ') : null,
      environment,
      productType: record.productType || null,
    });
  });
  return items.length
    ? [{
      objectType: RESOURCE_OBJECT_TYPE,
      label: paletteObjectTypeLabel(RESOURCE_OBJECT_TYPE),
      items,
    }]
    : [];
};

/**
 * 资源名建议 → 面板 facet 项。ResourceSuggestItem 没有 resourceKey，
 * 因此建议只能回填关键词，不能作对象出口——对象出口一律来自 search 的 resourceKey。
 * <p>dimension 固定 keyword：连接域的 SUGGEST_DIMENSION_TO_FIELD 是「值域 → 列表筛选字段」，
 * 资源建议落定的是搜索框关键词而非某个筛选维度，刻意不复用那张映射表。
 * 代价是 keyword 不在那张表里，连接域的消费者 suggestMenuItems（filterChipsView.ts）会
 * 因查不到 field 而整批静默丢弃——故资源 facet 只许走关键词回填，不许接那条 chip 链路；
 * 该约束由测试「keyword 维刻意不在 SUGGEST_DIMENSION_TO_FIELD 里」把住，不只靠本注释。
 * share 恒 0：suggest 端点不回占比，编不出来的数字不许伪造成 1。</p>
 */
export const resourceSuggestToFacets = (
  items: readonly ResourceSuggestItem[] | null | undefined,
): InfrastructureSuggestVO[] => (items || [])
  .filter((item) => item && item.resourceName)
  .map((item) => ({
    dimension: 'keyword',
    dimensionLabel: '资源名',
    value: item.resourceName,
    label: `${item.resourceName}（${resourceTypeLabel(item.resourceType)}）`,
    count: item.memberCount,
    share: 0,
  }));
