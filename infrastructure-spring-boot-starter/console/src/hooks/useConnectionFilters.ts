import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import type {
  InfrastructureConnectionQuery,
  InfrastructureSuggestVO,
} from '../api/infrastructure';
import {
  filterChipItemsOf,
  removeFilterChip,
  suggestMenuItems,
  toggleFilterChip,
  type FilterChipItem,
  type SuggestMenuItem,
} from '../features/connections/filterChipsView';

/**
 * 连接页筛选状态机（坐标台 2026-11-13 自 4.4k 行页面下沉）。
 *
 * 边界：**chips / suggest / query 三者的转换是纯函数（`filterChipsView`），这里只负责
 * 「谁在什么时候触发它们」**——不碰渲染、不碰列表请求。
 *
 * 三条不变量（搬出来必须保住）：
 * 1. **单一提交口**：chips 摘除、加条件落定全部经 `commit`；
 * 2. **值域带 200ms 轻防抖、按关键字增量补全**：`suggest-facets` 是快照物化表上的
 *    LIKE，逐键打后端没必要；空关键字直接清空候选（不发明「全量」语义）；
 * 3. **失败不阻塞筛选**：拉取失败把候选清空即可，已有 chips 照常可摘除。
 */
export interface UseConnectionFiltersOptions {
  /** 当前查询（页面持有，hook 只读）。 */
  query: InfrastructureConnectionQuery;
  /** 提交新查询（页面负责重置页码、回写 URL、进入加载态）。 */
  commit: (nextQuery: InfrastructureConnectionQuery) => void;
  /** 提交时读取最新 query 的通道——连删两枚 chip 时闭包里的 query 已过期。 */
  queryRef: { current: InfrastructureConnectionQuery };
  /** 值域加载器（默认走页面注入；测试可替换）。 */
  loadSuggest?: (keyword: string) => Promise<InfrastructureSuggestVO[]>;
  /** 防抖毫秒（默认 200；测试传 0）。 */
  debounceMs?: number;
}

export interface ConnectionFilters {
  chips: FilterChipItem[];
  suggestions: SuggestMenuItem[];
  suggestKeyword: string;
  setSuggestKeyword: (keyword: string) => void;
  suggestLoading: boolean;
  removeChip: (chip: FilterChipItem) => void;
  applySuggestion: (item: SuggestMenuItem) => void;
}

export function useConnectionFilters(options: UseConnectionFiltersOptions): ConnectionFilters {
  const { query, commit, queryRef, loadSuggest, debounceMs = 200 } = options;
  // 回调身份稳定：页面把 removeChip/applySuggestion 透传给 chips 行与命令面板
  const optionsRef = useRef(options);
  optionsRef.current = options;

  const chips = useMemo(() => filterChipItemsOf(query), [query]);
  const [suggestKeyword, setSuggestKeyword] = useState('');
  const [suggestRaw, setSuggestRaw] = useState<InfrastructureSuggestVO[]>([]);
  const [suggestLoading, setSuggestLoading] = useState(false);

  useEffect(() => {
    const keyword = suggestKeyword.trim();
    if (!keyword) {
      setSuggestRaw([]);
      setSuggestLoading(false);
      return undefined;
    }
    const loader = optionsRef.current.loadSuggest;
    if (!loader) {
      return undefined;
    }
    let stale = false;
    setSuggestLoading(true);
    const timer = window.setTimeout(() => {
      loader(keyword)
        .then((list) => {
          if (!stale) setSuggestRaw(list || []);
        })
        .catch(() => {
          // 值域失败不影响已有筛选：清空候选即可（不弹错、不阻塞 chips 摘除）
          if (!stale) setSuggestRaw([]);
        })
        .finally(() => {
          if (!stale) setSuggestLoading(false);
        });
    }, debounceMs);
    return () => {
      stale = true;
      window.clearTimeout(timer);
    };
  }, [suggestKeyword, debounceMs]);

  const suggestions = useMemo(
    () => suggestMenuItems(suggestRaw, query),
    [suggestRaw, query],
  );

  const removeChip = useCallback((chip: FilterChipItem) => {
    // 快速连删两枚 chip：chips 行有 180ms 离场动画延迟落库，闭包里的 query 已过期——
    // 落库必须读 ref 里的最新 query（否则第二次会基于旧 query 反推，把第一枚「复活」）。
    const current = optionsRef.current;
    optionsRef.current.commit(removeFilterChip(current.queryRef.current, chip));
  }, []);

  const applySuggestion = useCallback((item: SuggestMenuItem) => {
    setSuggestKeyword('');
    const current = optionsRef.current;
    optionsRef.current.commit(
      toggleFilterChip(current.queryRef.current, item.field, item.value),
    );
  }, []);

  return {
    chips,
    suggestions,
    suggestKeyword,
    setSuggestKeyword,
    suggestLoading,
    removeChip,
    applySuggestion,
  };
}
