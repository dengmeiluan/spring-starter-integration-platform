import { useCallback, useEffect, useRef } from 'react';
import type { InfrastructureConnectionQuery } from '../api/infrastructure';
import { chipsOfQuery, searchOfChips } from '../search/filterState';

/**
 * 连接页的 URL 回写通道（坐标台 2026-11-13 自 4.5k 行页面下沉）。
 *
 * 为什么单独成 hook：URL 是这一页的**第二份状态**——筛选、排序、页长、页码都写回
 * `history.replaceState`，刷新/分享/跨页返回才能复原。它与「查询状态机」耦合极紧，
 * 却又和 React 渲染无关；把它留在页面里，读者每次都要在 200 行编排中间找那三处
 * `replaceState`。
 *
 * 两条不变量（搬出来也必须保住）：
 * 1. **只用 replaceState**：筛选变化不产生历史条目（否则返回键要按十几次才离开这一页）；
 * 2. **排序参数不被筛选吞掉**：筛选回写整段 search 时，`c-sort` / `c-order` 必须显式
 *    继承——丢了它们，改完筛选后表头的排序箭头会静默熄灭。
 */
export interface UseConnectionUrlSyncOptions {
  pageSizeRef: { current: number };
  /**
   * 页长状态（而非仅 ref）：页长是**布局**偏好，不只是筛选的附属参数——
   * 它变化时同样要回写 URL，否则 100 条/页的链接分享出去会被当成默认 50 条。
   */
  pageSize: number;
  /** 默认页长（默认值不写进 URL，保持链接干净——与资源中心同约定）。 */
  defaultPageSize: number;
}

export interface ConnectionUrlSync {
  /** 筛选变化：清掉页码、保留排序与页长，整体替换 search。 */
  replaceUrlForQuery: (nextQuery: InfrastructureConnectionQuery) => void;
  /** 排序变化：只改 c-sort / c-order 两键，其余原样保留。 */
  replaceUrlForSort: (sortKey: string | undefined, order: string | undefined) => void;
}

const SORT_KEYS = ['c-sort', 'c-order'] as const;

export function useConnectionUrlSync(options: UseConnectionUrlSyncOptions): ConnectionUrlSync {
  const optionsRef = useRef(options);
  optionsRef.current = options;

  const replaceUrlForQuery = useCallback((nextQuery: InfrastructureConnectionQuery) => {
    const { pageSizeRef, defaultPageSize } = optionsRef.current;
    let search = searchOfChips(chipsOfQuery(nextQuery));
    if (pageSizeRef.current !== defaultPageSize) {
      const params = new URLSearchParams(search);
      params.set('size', String(pageSizeRef.current));
      search = params.toString();
    }
    const merged = new URLSearchParams(search);
    const current = new URLSearchParams(window.location.search);
    for (const key of SORT_KEYS) {
      const value = current.get(key);
      if (value && !merged.has(key)) {
        merged.set(key, value);
      }
    }
    const query = merged.toString();
    window.history.replaceState(null, '', query ? `${window.location.pathname}?${query}` : window.location.pathname);
  }, []);

  const replaceUrlForSort = useCallback((
    sortKey: string | undefined,
    order: string | undefined,
  ) => {
    const params = new URLSearchParams(window.location.search);
    if (sortKey && order) {
      params.set('c-sort', sortKey);
      params.set('c-order', order);
    } else {
      params.delete('c-sort');
      params.delete('c-order');
    }
    const search = params.toString();
    window.history.replaceState(null, '', search ? `${window.location.pathname}?${search}` : window.location.pathname);
  }, []);

  // 页长变化：单独一条回写（此前只在筛选重建时补回，改页长本身不写 URL）
  const { pageSize, defaultPageSize } = options;
  const wroteRef = useRef<number | null>(null);
  useEffect(() => {
    if (wroteRef.current === null) {
      wroteRef.current = pageSize;
      return;
    }
    if (wroteRef.current === pageSize) {
      return;
    }
    wroteRef.current = pageSize;
    const params = new URLSearchParams(window.location.search);
    if (pageSize === defaultPageSize) {
      params.delete('size');
    } else {
      params.set('size', String(pageSize));
    }
    const search = params.toString();
    window.history.replaceState(null, '', search ? `${window.location.pathname}?${search}` : window.location.pathname);
  }, [pageSize, defaultPageSize]);

  return { replaceUrlForQuery, replaceUrlForSort };
}
