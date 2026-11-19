/**
 * group 名的「前缀族」（2026-11-18）。
 *
 * <h3>为什么</h3>
 * 一个命名空间里 268 个分组，按配置数排序展开后依然是一堵墙：
 * `onshore-user-service`、`onshore-platform-service`、`onshore-aigc-…` 这些同族名字
 * 散落在不同位置，人眼无法按"业务族"扫读。
 *
 * <h3>前缀怎么取</h3>
 * 取第一个分隔符（`-` / `_` / `.`）之前的片段，统一转小写：
 * `onshore-user-service` → `onshore`；`kafka_datapush_conn` → `kafka`；
 * `dws-csi-market-time-rule` → `dws`。没有分隔符时整名就是前缀（如 `public`）。
 *
 * <h3>为什么抽成纯函数</h3>
 * 前缀切分看着简单，边界却不少（无分隔符、分隔符在首位、大小写混用、空串）。
 * 这些都是"UI 上看不出来、但会让分组忽大忽小"的错误，用单测钉住最划算。
 */
export function groupPrefix(group: string): string {
  const name = (group ?? '').trim();
  if (!name) {
    return '';
  }
  const cut = name.search(/[-_.]/);
  const head = cut <= 0 ? name : name.slice(0, cut);
  return head.toLowerCase();
}

export interface PrefixCluster<T> {
  prefix: string;
  rows: T[];
  /** 该前缀下所有分组的配置条数之和。 */
  totalConfigs: number;
}

/**
 * 按前缀聚簇；簇按「分组数降序、并列按前缀字典序」排，簇内保持传入顺序（调用方已按配置数排过）。
 * 返回的簇**包含**单例簇——是否隐藏单例由 UI 决定（有些页面只想要趋势，不想要 30 个单例 chip）。
 */
export function clusterByPrefix<T extends { group: string; configCount: number }>(
  rows: readonly T[],
): Array<PrefixCluster<T>> {
  const buckets = new Map<string, T[]>();
  for (const row of rows) {
    const prefix = groupPrefix(row.group);
    const bucket = buckets.get(prefix);
    if (bucket) {
      bucket.push(row);
    } else {
      buckets.set(prefix, [row]);
    }
  }
  const clusters: Array<PrefixCluster<T>> = [];
  for (const [prefix, list] of buckets) {
    clusters.push({
      prefix,
      rows: list,
      totalConfigs: list.reduce((sum, item) => sum + item.configCount, 0),
    });
  }
  clusters.sort((a, b) => (b.rows.length - a.rows.length) || a.prefix.localeCompare(b.prefix));
  return clusters;
}

/**
 * 左栏「按前缀族过滤分组」的纯函数（2026-11-19）。
 *
 * <h3>为什么单独抽出来</h3>
 * 这层原来是页面里的一行 `visibleGroups.filter(...)`，只能靠生产 DOM 观测验证
 * （274 → 117 那种）。抽成纯函数后它能像 `clusterByPrefix` 一样被单测钉住——
 * 改坏了会红，而不是等某天有人发现"点了 chip 没反应"。
 *
 * @param groups 形如 `[分组名, 配置条数]` 的列表（页面里是 Map 的 entries）
 * @param prefix 选中的前缀族；`null` 表示不过滤
 */
export function railGroupsFor(
  groups: ReadonlyArray<readonly [string, number]>,
  prefix: string | null,
): ReadonlyArray<readonly [string, number]> {
  if (!prefix) {
    return groups;
  }
  return groups.filter(([group]) => groupPrefix(group) === prefix);
}