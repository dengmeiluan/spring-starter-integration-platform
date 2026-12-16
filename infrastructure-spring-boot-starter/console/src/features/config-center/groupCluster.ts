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

/**
 * 主列表 reveal 渲染行集（2026-11-20 W16，对齐 xns 面板 XNS_REVEAL_STEP 分批范式）。
 *
 * <h3>为什么需要</h3>
 * 生产实测 uat 406 条 / prd 443 条配置一次全量渲染——xns 面板早有「每组先 30 行 +
 * 显示更多」，主列表一直全量铺开。reveal 截断与组聚拢/组折叠三者**交互**的边界
 * （折叠组占不占额度、被截断的组出不出现孤头）是行为问题，收进纯函数钉进单测，
 * 比在 2000 行页面的 JSX 里调试便宜得多。
 *
 * <h3>语义裁决（与页面 LIST_REVEAL_STEP=50 配套）</h3>
 * <ul>
 *   <li>额度只数**数据行**：组头随组首行渲染、不占额度——组头是分节符不是数据，
 *       若占额度，「显示更多」的步长会被组数吃掉，按钮数字与屏幕行数对不上；</li>
 *   <li>折叠组**零额度**：它的数据行一行不渲染（组头本身就是折叠态的展示形式），
 *       也不计入 hiddenCount——「被折叠」与「被截断」是两种藏，出口不同（组头展开
 *       vs 显示更多），计数混了按钮数字就会骗人；</li>
 *   <li>额度耗尽后的组**整组不出（含组头）**——组内一行都没显示时再渲染组头就是
 *       孤头：一个组名+条数悬在那里、下面什么都没有，读者会以为该组是空的；</li>
 *   <li>reveal 是**屏幕分页不是数据筛选**：导出 CSV 继续吃未截断的全量行集
 *       （xnsExportRows 诚实导出先例），本函数的 hiddenCount 只服务「显示更多」按钮。</li>
 * </ul>
 */
export interface RevealListPlan<T> {
  /**
   * 要渲染的数据行。组聚拢态下含「折叠组首行」作为组头携带者——渲染层遇
   * head+collapsed 只画组头（页面渲染循环既有三分支），不把它当数据行画。
   */
  rows: T[];
  /** 行 → 该行前应插的组头信息（组名 + 组内全量条数）；平铺态恒为空 Map。 */
  headOfRow: Map<T, { group: string; count: number }>;
  /** 被 reveal 截断的数据行数（不含折叠组的行）——「显示更多（还有 N 条）」的 N。 */
  hiddenCount: number;
}

/**
 * 全量可见行 → reveal 后的渲染行集。
 *
 * @param rows 全量可见数据行（页面 visibleEntries：排序+筛选后，与导出 CSV 同源）
 * @param clusters 组聚簇（null = 平铺态：无组头；折叠组的行照旧被过滤藏掉）
 * @param limit reveal 额度（数据行数；≤0 视为全部截断）
 * @param collapsedGroups 折叠组名集
 */
export function revealListRows<T extends { group: string }>(
  rows: readonly T[],
  clusters: ReadonlyArray<GroupCluster<T>> | null,
  limit: number,
  collapsedGroups: readonly string[],
): RevealListPlan<T> {
  const headOfRow = new Map<T, { group: string; count: number }>();
  if (!clusters) {
    const renderable = rows.filter((row) => !isGroupCollapsed(row.group, collapsedGroups));
    const shown = limit > 0 ? renderable.slice(0, limit) : [];
    return { rows: shown, headOfRow, hiddenCount: renderable.length - shown.length };
  }
  const out: T[] = [];
  let budget = Math.max(0, limit);
  let renderableTotal = 0;
  let renderedDataRows = 0;
  for (const cluster of clusters) {
    if (isGroupCollapsed(cluster.group, collapsedGroups)) {
      // 折叠组：零额度，只出组头携带行；额度已耗尽时同随后续组整组不出（防孤头）
      if (budget > 0) {
        out.push(cluster.rows[0]);
        headOfRow.set(cluster.rows[0], { group: cluster.group, count: cluster.rows.length });
      }
      continue;
    }
    renderableTotal += cluster.rows.length;
    if (budget <= 0) {
      continue;
    }
    const take = cluster.rows.slice(0, budget);
    for (let index = 0; index < take.length; index += 1) {
      out.push(take[index]);
      if (index === 0) {
        headOfRow.set(take[index], { group: cluster.group, count: cluster.rows.length });
      }
    }
    budget -= take.length;
    renderedDataRows += take.length;
  }
  return { rows: out, headOfRow, hiddenCount: renderableTotal - renderedDataRows };
}
