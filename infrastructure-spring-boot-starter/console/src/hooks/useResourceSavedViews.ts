import { useCallback, useRef, useState } from 'react';
import { deleteSavedView, listSavedViews, saveResourceSavedView } from '../api/infrastructure';
import {
  normalizeSavedViewName,
  queryFromResourceSavedView,
  resourceSavedViewItems,
  type SavedViewItem,
} from '../features/resource-locator/savedViewsResourceView';
import type { InfrastructureResourceQuery } from '../api/infrastructure';

/**
 * 资源定位页的常用视图 hook——与 hooks/useConnectionSavedViews.ts 同构
 * （加载/应用/保存/删除四个动作 + 三个展示态），刻意新建而非泛化共用：
 * 提取共享 hook 需要把连接侧 hook 改造成薄壳 + 泛型核心，而连接侧 SavedView 的
 * UI 深嵌在 ToolbarFilters（连接域专属组件）里本就不可复用，半共用只会多一层
 * 间接。同构实现 + 本注释双向链接是判例（两处语义漂移由各自契约测试钉住）。
 *
 * <h3>三条从连接域逐条搬来的语义（原件注释见 useConnectionSavedViews.ts）</h3>
 * <ol>
 *   <li>原始 urlFragment 单独缓存（rawFragmentRef）：展示层可能加工过列表项，
 *       反解必须用原始串；</li>
 *   <li>保存/删除失败必须回响（feedback.error），不静默吞掉；</li>
 *   <li>空名不可保存（按钮侧 disabled + 此处兜底键盘 Enter 路径）。</li>
 * </ol>
 *
 * <h3>与连接域的一处域差异：应用视图要同步 matchMode 派生态</h3>
 * 资源页的 matchMode 是独立 state（query.matchMode 的镜像，挂载与 hashchange 时
 * setMatchMode 同步）。replaceQuery 由页面提供并负责这条同步——本 hook 只交出
 * 反解产物，不碰页面状态机（连接页 replaceQuery 同款单一入口哲学）。
 */
export interface ResourceSavedViews {
  savedViews: SavedViewItem[];
  savedViewName: string;
  setSavedViewName: (value: string) => void;
  savingView: boolean;
  savedViewsLoading: boolean;
  savedViewsFailed: boolean;
  reloadSavedViews: () => void;
  applySavedView: (view: SavedViewItem) => void;
  removeSavedView: (view: SavedViewItem) => void;
  confirmSaveView: () => void;
}

export interface SavedViewsFeedback {
  success: (message: string) => void;
  error: (message: string) => void;
}

export interface ResourceSavedViewsParams {
  /** 当前筛选 query（保存时写入视图；分页/游标字段后端 codec 不编，带上无害）。 */
  query: InfrastructureResourceQuery;
  /** 应用视图：反解结果交给页面的筛选单一入口（含 matchMode 派生态同步）。 */
  replaceQuery: (nextQuery: InfrastructureResourceQuery) => void;
  /** 反馈通道（保存/删除的结果必须让用户看见）。 */
  feedback: SavedViewsFeedback;
}

export function useResourceSavedViews(params: ResourceSavedViewsParams): ResourceSavedViews {
  const { query, replaceQuery, feedback } = params;

  const [savedViews, setSavedViews] = useState<SavedViewItem[]>([]);
  const rawFragmentRef = useRef<Map<number, string>>(new Map());
  const [savedViewName, setSavedViewName] = useState('');
  const [savingView, setSavingView] = useState(false);
  // 下拉三态：加载中 / 失败 / 从未保存（连接域同款，三者渲染互斥）
  const [savedViewsLoading, setSavedViewsLoading] = useState(false);
  const [savedViewsFailed, setSavedViewsFailed] = useState(false);

  const reloadSavedViews = useCallback(() => {
    setSavedViewsLoading(true);
    listSavedViews('resource-locator')
      .then((views) => {
        const raw = new Map<number, string>();
        (views || []).forEach((view) => raw.set(view.id, view.urlFragment));
        rawFragmentRef.current = raw;
        setSavedViews(resourceSavedViewItems(views || []));
        setSavedViewsFailed(false);
      })
      .catch(() => {
        setSavedViews([]);
        setSavedViewsFailed(true);
      })
      .finally(() => setSavedViewsLoading(false));
  }, []);

  const applySavedView = useCallback((view: SavedViewItem) => {
    // 反解产物并入 replaceQuery——视图、chips、面板同一台状态机（连接域同款）；
    // urlFragment 为 null 的坏行存不进 rawFragmentRef，落到 '' → 反解为空筛选，
    // 宁可应用出一个全量视图也不静默失败（单行坏数据不放大，后端同款裁决）。
    replaceQuery(queryFromResourceSavedView({
      urlFragment: rawFragmentRef.current.get(view.id) || '',
    }));
  }, [replaceQuery]);

  const removeSavedView = useCallback((view: SavedViewItem) => {
    // 失败必须回响：静默吞掉会让用户以为删掉了，重开下拉又「复活」
    void deleteSavedView(view.id)
      .then(() => {
        reloadSavedViews();
        feedback.success(`已删除视图「${view.name}」`);
      })
      .catch(() => feedback.error('视图删除失败，请稍后重试'));
  }, [reloadSavedViews, feedback]);

  const confirmSaveView = useCallback(() => {
    const name = normalizeSavedViewName(savedViewName);
    if (!name) {
      // 按钮侧已 disabled（空名不可点）；此处守卫兜键盘直接 Enter 等路径
      return;
    }
    setSavingView(true);
    void saveResourceSavedView(name, query)
      .then(() => {
        setSavedViewName('');
        reloadSavedViews();
        feedback.success(`已保存视图「${name}」`);
      })
      // 保存失败必须有回响：静默吞掉会让用户以为存上了（连接域踩过的坑）
      .catch(() => feedback.error('视图保存失败，请稍后重试'))
      .finally(() => setSavingView(false));
  }, [query, savedViewName, reloadSavedViews, feedback]);

  return {
    savedViews,
    savedViewName,
    setSavedViewName,
    savingView,
    savedViewsLoading,
    savedViewsFailed,
    reloadSavedViews,
    applySavedView,
    removeSavedView,
    confirmSaveView,
  };
}
