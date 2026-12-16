import type { InfrastructureConnectionQuery, InfrastructureSavedViewVO } from '../../api/infrastructure';
import { CONNECTION_URL_FIELDS } from '../../pages/crossModuleNav.ts';

// SavedViewItem / savedViewItems / normalizeSavedViewName 已提出到域无关共享文件
// （features/savedViews/savedViewNaming.ts——资源定位页 SavedView 扩域共用），
// 此处 re-export 维持既有 import 路径与测试锚点不变。
export {
  normalizeSavedViewName,
  savedViewItems,
  type SavedViewItem,
} from '../savedViews/savedViewNaming.ts';

/**
 * Plan2-C4：常用视图的视图模型——保存/应用/删除的纯逻辑。
 *
 * 视图应用 = 反解：后端 codec 的 urlFragment 是自有格式（`#/connections?` + 复数
 * 字段名重复键 + `keyword`），与跨页跳转的 env/c-q 约定不同源，必须有专用反解器；
 * 反解产物交 replaceQuery 落地——视图、chips、面板还是同一台状态机。
 */

/** urlFragment 白名单键 = 15 个复数下推字段（与后端 codec DIMENSIONS 同集）。 */
const SAVED_VIEW_FIELDS = CONNECTION_URL_FIELDS.map(({ field }) => field);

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
