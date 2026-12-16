import type { InfrastructureResourceQuery, InfrastructureSavedViewVO } from '../../api/infrastructure';
import { parseLocatorQuery } from './resourceLocatorView.ts';
import { savedViewItems, type SavedViewItem } from '../savedViews/savedViewNaming.ts';

export { normalizeSavedViewName, savedViewItems, type SavedViewItem } from '../savedViews/savedViewNaming.ts';

/**
 * 资源定位页常用视图的视图模型（SavedView 扩 resource-locator）。
 *
 * <h3>为什么不需要第二台反解器</h3>
 * 连接域的 urlFragment 是 codec 自有格式（复数字段名重复键），必须专用反解器
 * （features/connections/savedViewsView.ts）。资源域刻意不同：后端
 * {@code InfrastructureSavedViewCodec.resourceUrlFragment} 的参数名与值形态
 * （逗号连接多值）与前端 {@code parseLocatorQuery}/{@code serializeLocatorQuery}
 * 逐字一致——反解就是把片段 {@code ?} 后面交给这台既有解析器，
 * 两端键约定由后端测试 {@code resourceUrlFragmentMatchesTheFrontendParserConventions}
 * 与本文件测试共同钉住。
 */
export function queryFromResourceSavedView(
  view: Pick<InfrastructureSavedViewVO, 'urlFragment'>,
): InfrastructureResourceQuery {
  const fragment = view.urlFragment || '';
  const qIndex = fragment.indexOf('?');
  if (qIndex < 0) {
    return {};
  }
  return parseLocatorQuery(new URLSearchParams(fragment.slice(qIndex + 1)));
}

/** 与 savedViewItems 同源（域无关条目清洗），此处显式转发便于资源域测试单点 import。 */
export function resourceSavedViewItems(
  views: readonly InfrastructureSavedViewVO[] | null | undefined,
): SavedViewItem[] {
  return savedViewItems(views);
}
