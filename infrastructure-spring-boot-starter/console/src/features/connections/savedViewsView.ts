import type { InfrastructureConnectionQuery, InfrastructureSavedViewVO } from '../../api/infrastructure';
import { CONNECTION_URL_FIELDS } from '../../pages/crossModuleNav.ts';

/**
 * Plan2-C4：常用视图的视图模型——保存/应用/删除的纯逻辑。
 *
 * 视图应用 = 反解：后端 codec 的 urlFragment 是自有格式（`#/connections?` + 复数
 * 字段名重复键 + `keyword`），与跨页跳转的 env/c-q 约定不同源，必须有专用反解器；
 * 反解产物交 replaceQuery 落地——视图、chips、面板还是同一台状态机。
 */

/** urlFragment 白名单键 = 15 个复数下推字段（与后端 codec DIMENSIONS 同集）。 */
const SAVED_VIEW_FIELDS = CONNECTION_URL_FIELDS.map(({ field }) => field);

export interface SavedViewItem {
  id: number;
  name: string;
}

export function savedViewItems(views: readonly InfrastructureSavedViewVO[] | null | undefined): SavedViewItem[] {
  return (views || [])
    .filter((view) => view && typeof view.id === 'number' && !!(view.name || '').trim())
    .map((view) => ({ id: view.id, name: (view.name || '').trim() }));
}

/** 视图 → 筛选 query（urlFragment 反解；未知键丢弃；无片段 = 空筛选）。 */
export function queryFromSavedView(view: Pick<InfrastructureSavedViewVO, 'urlFragment'>): InfrastructureConnectionQuery {
  const fragment = view.urlFragment || '';
  const qIndex = fragment.indexOf('?');
  if (qIndex < 0) {
    return {};
  }
  const params = new URLSearchParams(fragment.slice(qIndex + 1));
  const query: InfrastructureConnectionQuery = {};
  SAVED_VIEW_FIELDS.forEach((field) => {
    const values = params.getAll(field)
      .map((value) => value.trim())
      .filter(Boolean);
    if (values.length) {
      (query as Record<string, unknown>)[field] = values;
    }
  });
  const keyword = (params.get('keyword') || '').trim();
  if (keyword) {
    query.keyword = keyword;
  }
  return query;
}

/** 保存的输入守卫：空名/超长名在后端是 400，前端先挡一遍避免无效请求。 */
export function normalizeSavedViewName(name: string): string | null {
  const trimmed = (name || '').trim();
  if (!trimmed || trimmed.length > 128) {
    return null;
  }
  return trimmed;
}
