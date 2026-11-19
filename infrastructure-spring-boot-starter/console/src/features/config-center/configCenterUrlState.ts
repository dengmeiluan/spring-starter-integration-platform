/**
 * 配置中心的 URL 状态（2026-11-19）。
 *
 * <h3>为什么</h3>
 * 连接中心早把分页/排序/密度写进 `window.location.search`（`c-*` 前缀），刷新不丢、
 * 也能把"我看的就是这一屏"发给同事。配置中心没有——而这里恰恰最需要分享：
 * 741 个分组、3 个命名空间，口头描述"qa 下 onshore 那一族里的 xxx"没人找得到。
 *
 * <h3>为什么单独抽纯函数</h3>
 * 读写 URL 最容易出的错不是功能，而是**污染**：覆盖掉别的页面的参数、把默认值也写进去
 * （于是所有链接都变得很长）、或空值写成字符串 `"null"`。这些用单测钉住最划算。
 */
import { isConfigCenterSortField, type ConfigCenterListSort } from './listSort.ts';

export interface ConfigCenterUrlState {
  namespaceId?: string;
  group?: string;
  keyword?: string;
  /** `xns` = 跨命名空间检索模式。 */
  mode?: 'xns';
  /** 主列表排序（2026-11-19）：`cc-sort` + `cc-order` 两键，非法组合不认。 */
  sort?: ConfigCenterListSort;
}

/** 参数前缀：与连接中心的 `c-*` 一样，避免和宿主其他参数撞名。 */
const PREFIX = 'cc-';

/** 从 search 串读出状态；缺省/空值一律不出现在结果里（便于"是否非空"判断）。 */
export function readConfigCenterUrlState(search: string): ConfigCenterUrlState {
  const params = new URLSearchParams(search ?? '');
  const state: ConfigCenterUrlState = {};
  const namespaceId = (params.get(`${PREFIX}ns`) ?? '').trim();
  const group = (params.get(`${PREFIX}group`) ?? '').trim();
  const keyword = (params.get(`${PREFIX}kw`) ?? '').trim();
  const mode = (params.get(`${PREFIX}mode`) ?? '').trim();
  const sortField = (params.get(`${PREFIX}sort`) ?? '').trim();
  const sortOrder = (params.get(`${PREFIX}order`) ?? '').trim();
  if (namespaceId) {
    state.namespaceId = namespaceId;
  }
  if (group) {
    state.group = group;
  }
  if (keyword) {
    state.keyword = keyword;
  }
  if (mode === 'xns') {
    state.mode = 'xns';
  }
  // 排序只认「合法字段 + asc/desc」的完整组合——手改 URL 出现半截/非法值时
  // 宁可整个丢掉（回落默认序），也不要带出一个读不出方向的假排序态。
  if (isConfigCenterSortField(sortField) && (sortOrder === 'asc' || sortOrder === 'desc')) {
    state.sort = { field: sortField, order: sortOrder };
  }
  return state;
}

/**
 * 把状态写回 search 串：**保留其它参数**，只增删 `cc-*`；
 * 空值等于删除该键（不写 `cc-group=`，也不写 `"null"`）。
 */
export function writeConfigCenterUrlSearch(search: string, state: ConfigCenterUrlState): string {
  const params = new URLSearchParams(search ?? '');
  const set = (key: string, value: string | undefined) => {
    const trimmed = (value ?? '').trim();
    if (trimmed) {
      params.set(key, trimmed);
    } else {
      params.delete(key);
    }
  };
  set(`${PREFIX}ns`, state.namespaceId);
  set(`${PREFIX}group`, state.group);
  set(`${PREFIX}kw`, state.keyword);
  set(`${PREFIX}mode`, state.mode === 'xns' ? 'xns' : undefined);
  // 排序回默认时两键一起删（set 对 undefined 即删除），不留下半截 cc-order
  set(`${PREFIX}sort`, state.sort?.field);
  set(`${PREFIX}order`, state.sort?.order);
  const query = params.toString();
  return query ? `?${query}` : '';
}

/** 两次状态是否等价（用于跳过无变化的 replaceState，避免刷历史）。 */
export function sameConfigCenterUrlState(a: ConfigCenterUrlState, b: ConfigCenterUrlState): boolean {
  return (a.namespaceId ?? '') === (b.namespaceId ?? '')
    && (a.group ?? '') === (b.group ?? '')
    && (a.keyword ?? '') === (b.keyword ?? '')
    && (a.mode ?? '') === (b.mode ?? '')
    && (a.sort?.field ?? '') === (b.sort?.field ?? '')
    && (a.sort?.order ?? '') === (b.sort?.order ?? '');
}
