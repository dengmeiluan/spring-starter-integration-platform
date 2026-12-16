/**
 * 跨命名空间结果按命名空间折叠（2026-11-18）。
 *
 * <h3>为什么</h3>
 * 服务端 group 索引现在一次返回 741 个分组，前端此前**平铺 + 硬截断 300 条**：
 * 既看不出"哪些命名空间贡献了这些分组"，也让第 301 名之后的分组彻底不可达。
 * 用户最初的抱怨里就有「列表无法展开收起」——这里按命名空间分组，天然可折叠。
 *
 * <h3>排序口径</h3>
 * 命名空间按**分组数降序**（贡献多的先看），同命名空间内按**配置数降序**（体量大的先看）。
 * 排序在纯函数里做，UI 只管渲染——顺序规则能被单测钉住。
 */
export interface NamespaceGroup<T> {
  namespaceId: string;
  rows: T[];
  /** 该命名空间下所有分组的配置条数之和，用于表头一句话概括体量。 */
  totalConfigs: number;
}

export function groupRowsByNamespace<T extends { namespaceId: string; configCount: number }>(
  rows: readonly T[],
): Array<NamespaceGroup<T>> {
  const buckets = new Map<string, T[]>();
  for (const row of rows) {
    const list = buckets.get(row.namespaceId);
    if (list) {
      list.push(row);
    } else {
      buckets.set(row.namespaceId, [row]);
    }
  }
  const groups: Array<NamespaceGroup<T>> = [];
  for (const [namespaceId, list] of buckets) {
    const sorted = [...list].sort((a, b) => b.configCount - a.configCount);
    const totalConfigs = sorted.reduce((sum, item) => sum + item.configCount, 0);
    groups.push({ namespaceId, rows: sorted, totalConfigs });
  }
  // 分组数降序；并列时按命名空间名升序，保证渲染顺序稳定（不然每次刷新行序都在跳）
  groups.sort((a, b) => (b.rows.length - a.rows.length) || a.namespaceId.localeCompare(b.namespaceId));
  return groups;
}
