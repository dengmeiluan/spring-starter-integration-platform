/**
 * 主列表组聚簇（2026-11-20，用户实报「配置中心都没按 group 检索」的最后一公里）。
 *
 * <h3>为什么需要</h3>
 * 检索六入口（下拉/左栏/chips/⌘K/xns/主搜）都在，但主列表是**纯平铺**：
 * 每行重复组名、无组头行，按 dataId/format 排序后组聚拢即打散——
 * 「检索得到、读不按组」。默认序（=服务端返回序）天然是分组聚集态
 * （见 listSort.ts:28-30），在这一态下按 group 聚簇渲染组头行，
 * 组聚拢才真正可扫读。
 *
 * <h3>为什么抽纯函数</h3>
 * 与 listSort / xnsGrouping 同理：聚簇的边界（空表/单组/同组交错）写进
 * 纯函数、钉进单测，页面只接线。聚簇**只在默认序生效**（排序语义优先：
 * 用户已显式选择按字段排序，聚簇会把排序结果重新打散）——这一裁决在
 * 页面侧的 memo 条件里，不藏在本函数里。
 *
 * <h3>语义</h3>
 * 组序 = 组**首次出现**的次序（默认序是分组聚集态时即服务端组序）；
 * 同组的行全部归并进首现簇——即使上游某页顺序交错（聚集态被破坏），
 * 也不会渲染出重复组头，只是组内行序保留原序。绝不复制/重排行对象，
 * 行引用与入参一致（页面按引用建「组首行」索引）。
 */
export interface GroupCluster<T> {
  group: string;
  rows: readonly T[];
}

/**
 * 按 group 聚簇：`entries → [{group, rows}]`，Map 保插入序即首现序。
 * 空表返回空数组（页面照常走空态，不特判）。
 */
export function clusterEntriesByGroup<T extends { group: string }>(
  rows: readonly T[],
): Array<GroupCluster<T>> {
  const byGroup = new Map<string, T[]>();
  for (const row of rows) {
    const bucket = byGroup.get(row.group);
    if (bucket) {
      bucket.push(row);
    } else {
      byGroup.set(row.group, [row]);
    }
  }
  return Array.from(byGroup, ([group, bucket]) => ({ group, rows: bucket }));
}

/**
 * 单行折叠判定：**按行自己的 group 查**，与该行是否组首行无关。
 *
 * <h3>为什么单独抽出来（2026-11-20 回炉，Lead CDP 实测）</h3>
 * 首版把折叠判定挂在组首行才有的 head 信息上
 * （`head ? collapsedGroups.includes(head.group) : false`）——非首行 collapsed
 * 恒 false，折叠 5 条的组只藏了组首行，其余 4 条照常渲染（源码存在性断言没抓住
 * 这个行为）。判定抽成纯函数钉进行为级单测：折叠组的**每一条**行都判定为藏。
 */
export function isGroupCollapsed(group: string, collapsedGroups: readonly string[]): boolean {
  return collapsedGroups.includes(group);
}
