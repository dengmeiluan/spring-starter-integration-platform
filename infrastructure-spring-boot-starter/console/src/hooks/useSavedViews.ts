import { useCallback, useRef, useState } from 'react';
import type { SavedViewsFeedback } from '../features/savedViewsFeedback';
import { deleteSavedView, listSavedViews } from '../api/infrastructure';
import type { InfrastructureSavedViewVO } from '../api/infrastructure';
import {
  normalizeSavedViewName,
  savedViewItems,
  type SavedViewItem,
} from '../features/savedViews/savedViewNaming.ts';

/**
 * 常用视图通用 hook（2026-12-07 合并 useConnectionSavedViews + useResourceSavedViews）。
 *
 * <p>两页此前是逐行同构的两个 120 行副本（只差 scope、save 端点、urlFragment 解析器）。
 * 现在只保留这一份泛型实现，三条契约原封不动：</p>
 * <ol>
 *   <li>原始 urlFragment 单独缓存（rawFragmentRef），避免展示层加工丢失信息；</li>
 *   <li>保存/删除失败必须经 feedback.error 回响，绝不静默吞掉；</li>
 *   <li>空名不可保存（按钮 disabled + 此处兜键盘 Enter）。</li>
 * </ol>
 */
export interface SavedViewsState {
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

export interface UseSavedViewsParams<Query> {
  /** 服务端视图作用域（'connections' | 'resource-locator'）。 */
  scope: string;
  /** 当前筛选 query（保存时写入视图）。 */
  query: Query;
  /** 调用对应后端保存接口。 */
  save: (name: string, query: Query) => Promise<unknown>;
  /** 把 urlFragment 反解为 Query。 */
  parseFragment: (view: Pick<InfrastructureSavedViewVO, 'urlFragment'>) => Query;
  /** 应用视图：反解结果交给页面的筛选单一入口。 */
  replaceQuery: (nextQuery: Query) => void;
  /** 反馈通道（保存/删除的结果必须让用户看见）。 */
  feedback: SavedViewsFeedback;
}

export function useSavedViews<Query>({
  scope,
  query,
  save,
  parseFragment,
  replaceQuery,
  feedback,
}: UseSavedViewsParams<Query>): SavedViewsState {
  const [savedViews, setSavedViews] = useState<SavedViewItem[]>([]);
  const rawFragmentRef = useRef<Map<number, string>>(new Map());
  const [savedViewName, setSavedViewName] = useState('');
  const [savingView, setSavingView] = useState(false);
  const [savedViewsLoading, setSavedViewsLoading] = useState(false);
  const [savedViewsFailed, setSavedViewsFailed] = useState(false);

  const saveRef = useRef(save);
  saveRef.current = save;
  const parseRef = useRef(parseFragment);
  parseRef.current = parseFragment;

  const reloadSavedViews = useCallback(() => {
    setSavedViewsLoading(true);
    listSavedViews(scope)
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
  }, [scope]);

  const applySavedView = useCallback((view: SavedViewItem) => {
    replaceQuery(parseRef.current({
      urlFragment: rawFragmentRef.current.get(view.id) || '',
    }));
  }, [replaceQuery]);

  const removeSavedView = useCallback((view: SavedViewItem) => {
    void deleteSavedView(view.id)
      .then(() => {
        reloadSavedViews();
        feedback.success(`已删除视图「${view.name}」`);
      })
      .catch(() => feedback.error('视图删除失败，请稍后重试'));
  }, [reloadSavedViews, feedback]);

  const confirmSaveView = useCallback(() => {
    const name = normalizeSavedViewName(savedViewName);
    if (!name) return;
    setSavingView(true);
    void saveRef.current(name, query)
      .then(() => {
        setSavedViewName('');
        reloadSavedViews();
        feedback.success(`已保存视图「${name}」`);
      })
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
