import type { CatalogStats, InfrastructureResourceOptionsVO } from './infrastructure';

/**
 * catalog-stats 边界归一（2026-12-02 真机崩溃回归）。
 *
 * <p>all-elements 长会话实测：接口返回 `{}` / `null` / 半截对象时，资源中心页面
 * `catalogStats.typeCounts.map(...)` 抛 TypeError → 整页卸载（表体 rows=0、页面全空）。
 * 三个必填数组在此统一兜成 `[]`，六个消费方零改动；可选维度（environmentCounts 等）
 * 原样透传——`undefined`（旧后端缺席）与 `null`（聚合失败）语义不同，不能抹平。</p>
 */
export function normalizeCatalogStats(raw: Partial<CatalogStats> | null | undefined): CatalogStats {
  const stats = (raw ?? {}) as Partial<CatalogStats>;
  return {
    ...(stats as CatalogStats),
    logicalCount: stats.logicalCount ?? 0,
    physicalCount: stats.physicalCount ?? 0,
    typeCounts: Array.isArray(stats.typeCounts) ? stats.typeCounts : [],
    structureCounts: Array.isArray(stats.structureCounts) ? stats.structureCounts : [],
    productTypeCounts: Array.isArray(stats.productTypeCounts) ? stats.productTypeCounts : [],
  };
}

/**
 * 资源目录选项边界归一（2026-12-02 真机崩溃回归）。
 *
 * <p>`getInfrastructureResourceOptions()` 原样返回载荷；页面直接用
 * `options.environments` / `options.productTypes` 映射下拉（`valueOptions` 不做缺省）。
 * 接口返回 `{}`/`null`/半截对象时同样抛 `undefined.map` → 整页卸载。四个数组统一兜底，
 * 其余字段给安全缺省（`catalogOrigin: 'REAL'` 与页面既有默认一致）。</p>
 */
export function normalizeResourceOptions(
  raw: Partial<InfrastructureResourceOptionsVO> | null | undefined,
): InfrastructureResourceOptionsVO {
  const options = (raw ?? {}) as Partial<InfrastructureResourceOptionsVO>;
  return {
    ...(options as InfrastructureResourceOptionsVO),
    environments: Array.isArray(options.environments) ? options.environments : [],
    productTypes: Array.isArray(options.productTypes) ? options.productTypes : [],
    resourceTypes: Array.isArray(options.resourceTypes) ? options.resourceTypes : [],
    refreshSources: Array.isArray(options.refreshSources) ? options.refreshSources : [],
    productionAvailable: options.productionAvailable === true,
    catalogUpdatedAt: options.catalogUpdatedAt ?? null,
    catalogOrigin: options.catalogOrigin ?? 'REAL',
  };
}
