import { useCallback, useRef, useState } from 'react';
import { deleteSavedView, listSavedViews, saveSavedView } from '../api/infrastructure';
import {
  normalizeSavedViewName,
  queryFromSavedView,
  savedViewItems,
  type SavedViewItem,
} from '../features/connections/savedViewsView';
import type { InfrastructureConnectionQuery } from '../api/infrastructure';

/**
 * 常用视图（保存的筛选）：加载 / 应用 / 保存 / 删除 四个动作 + 三个展示态。
 *
 * <h3>为什么值得单独成 hook</h3>
 * 这四段在此之前散在 4k 行页面里，与「筛选怎么算」的代码交错，导致谁也说不清
 * 「保存一个视图」到底读了哪些状态。搬出来之后，本 hook 的签名就是答案：
 * **它只从外面拿两样东西——当前 query 与一个「应用筛选」的回调**，
 * 内部自己管列表、原始 urlFragment 映射与三个展示态（加载中 / 失败 / 保存中）。
 *
 * <h3>三条必须保留的语义（原件里的注释原因逐条搬过来）</h3>
 * <ol>
 *   <li>**原始 urlFragment 单独缓存**（`rawFragmentRef`）：列表里的 `urlFragment` 已被展示层加工过，
 *       反解回 query 必须用**原始**串，否则每次应用视图都丢一层信息。</li>
 *   <li>**保存/删除失败必须回响**：此前 `.catch(() => undefined)` 静默吞掉，用户以为存上了 /
 *       删掉了，重开又出现——失败无回响比失败本身更伤。</li>
 *   <li>**空名不可保存**：按钮侧已 disabled，这里再守一次，兜住键盘直接 Enter 的路径。</li>
 * </ol>
 */
export interface ConnectionSavedViews {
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

export interface ConnectionSavedViewsParams {
  /** 当前筛选 query（保存时写入视图）。 */
  query: InfrastructureConnectionQuery;
  /** 应用视图：反解结果交给页面的筛选单一入口。 */
  replaceQuery: (nextQuery: InfrastructureConnectionQuery) => void;
  /** 反馈通道（保存/删除的结果必须让用户看见）。 */
  feedback: SavedViewsFeedback;
}

export function useConnectionSavedViews(params: ConnectionSavedViewsParams): ConnectionSavedViews {
  const { query, replaceQuery, feedback } = params;

  const [savedViews, setSavedViews] = useState<SavedViewItem[]>([]);
  const rawFragmentRef = useRef<Map<number, string>>(new Map());
  const [savedViewName, setSavedViewName] = useState('');
  const [savingView, setSavingView] = useState(false);
  // 下拉三态：加载中 / 失败 / 从未保存，三者此前渲染完全相同
  const [savedViewsLoading, setSavedViewsLoading] = useState(false);
  const [savedViewsFailed, setSavedViewsFailed] = useState(false);

  const reloadSavedViews = useCallback(() => {
    setSavedViewsLoading(true);
    listSavedViews('connections')
      .then((views) => {
        const raw = new Map<number, string>();
        (views || []).forEach((view) => raw.set(view.id, view.urlFragment));
        rawFragmentRef.current = raw;
        setSavedViews(savedViewItems(views || []));
        setSavedViewsFailed(false);
      })
      .catch(() => {
        setSavedViews([]);
        setSavedViewsFailed(true);
      })
      .finally(() => setSavedViewsLoading(false));
  }, []);

  const applySavedView = useCallback((view: SavedViewItem) => {
    // 反解产物并入 replaceQuery——视图、chips、面板同一台状态机
    replaceQuery(queryFromSavedView({
      urlFragment: rawFragmentRef.current.get(view.id) || '',
    }));
  }, [replaceQuery]);

  const removeSavedView = useCallback((view: SavedViewItem) => {
    // 2026-09-03：补失败回响——此前静默吞掉，用户以为删掉了，重开下拉里又"复活"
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
    void saveSavedView(name, query)
      .then(() => {
        setSavedViewName('');
        reloadSavedViews();
        feedback.success(`已保存视图「${name}」`);
      })
      // 保存失败必须有回响：此前 .catch(() => undefined) 静默吞掉，用户以为存上了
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
