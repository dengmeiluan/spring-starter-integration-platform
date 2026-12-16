/**
 * 配置中心主列表排序（2026-11-19）。
 *
 * <h3>为什么纯客户端排序</h3>
 * 本页对命名空间本就分页全量拉取（`loadEntries` 翻页聚合），数据全在内存——
 * 排序在客户端做即可，不需要也不能给数据面加排序参数（Nacos 列表接口无此语义）。
 *
 * <h3>为什么抽纯函数</h3>
 * 排序最易错的是**循环**（无序→升→降→回默认）与**稳定性**（同键回落次序），
 * 与 groupPrefix / treeKeyboard 同理：边界写进纯函数、钉进单测，页面只接线。
 */
export type ConfigCenterSortField = 'dataId' | 'group' | 'format' | 'lastModified';

/** 列类型（首点方向按 kind，与连接健康/资源最近发现/MCP 耗时同一份 tableSort 语义）。 */
export const LIST_SORT_KIND: Record<ConfigCenterSortField, 'text' | 'time'> = {
  dataId: 'text',
  group: 'text',
  format: 'text',
  lastModified: 'time',
};
export type ConfigCenterSortOrder = 'asc' | 'desc';

export interface ConfigCenterListSort {
  field: ConfigCenterSortField;
  order: ConfigCenterSortOrder;
}

/** URL 深链合法字段白名单：手写 URL 造出的非法字段直接不认（与 cc-mode 只认 xns 同理）。 */
const SORT_FIELDS: readonly ConfigCenterSortField[] = ['dataId', 'group', 'format', 'lastModified'];

export function isConfigCenterSortField(value: string): value is ConfigCenterSortField {
  return (SORT_FIELDS as readonly string[]).includes(value);
}

/**
 * 排序循环：默认序 → 升 → 降 → 回默认序。
 * 「再点回默认」而不是停在降序——默认序是服务端返回序（分组聚集态），
 * 用户找回去的唯一途径不能是「再点两下」。
 */
export function nextListSort(
  current: ConfigCenterListSort | null,
  field: ConfigCenterSortField,
): ConfigCenterListSort | null {
  // 2026-11-27 首点方向按列类型（时间列降序起，与连接健康/资源最近发现/MCP 耗时同语义）。
  const first: ConfigCenterSortOrder = LIST_SORT_KIND[field] === 'time' ? 'desc' : 'asc';
  const second: ConfigCenterSortOrder = first === 'asc' ? 'desc' : 'asc';
  if (!current || current.field !== field) {
    return { field, order: first };
  }
  if (current.order === first) {
    return { field, order: second };
  }
  return null;
}

/** aria-sort 值：只落在当前排序列（WAI-ARIA 惯例；可排序性由按钮 label 表达）。 */
export function ariaSortOf(
  sort: ConfigCenterListSort | null,
  field: ConfigCenterSortField,
): 'ascending' | 'descending' | undefined {
  if (sort?.field !== field) {
    return undefined;
  }
  return sort.order === 'asc' ? 'ascending' : 'descending';
}

/**
 * 应用排序：返回**新数组**（绝不原地改 state）；无排序态时原样返回（零开销、不重建引用）。
 * 同键回落到 dataId 比较，保证同组/同格式内部次序稳定可预期。
 * 2026-11-21 最近变更列：lastModified 按数值时间比较（映射行上的 lastModifiedMillis），
 * null（数据面没给）**恒排最后**——「不知道什么时候改的」不该混进时间序冒充新/旧。
 */
export function applyListSort<T extends {
  dataId: string;
  group: string;
  format: string;
  lastModifiedMillis?: number | null;
}>(
  rows: readonly T[],
  sort: ConfigCenterListSort | null,
): readonly T[] {
  if (!sort) {
    return rows;
  }
  const dir = sort.order === 'asc' ? 1 : -1;
  return [...rows].sort((left, right) => {
    if (sort.field === 'lastModified') {
      const leftTime = left.lastModifiedMillis ?? null;
      const rightTime = right.lastModifiedMillis ?? null;
      let primary: number;
      if (leftTime === null && rightTime === null) {
        primary = 0;
      } else if (leftTime === null) {
        return 1; // null 恒最后，不受升/降序影响
      } else if (rightTime === null) {
        return -1;
      } else {
        primary = leftTime === rightTime ? 0 : leftTime < rightTime ? -1 : 1;
      }
      if (primary !== 0) {
        return primary * dir;
      }
      return left.dataId.localeCompare(right.dataId) * dir;
    }
    const primary = String(left[sort.field]).localeCompare(String(right[sort.field]));
    if (primary !== 0) {
      return primary * dir;
    }
    return left.dataId.localeCompare(right.dataId) * dir;
  });
}
