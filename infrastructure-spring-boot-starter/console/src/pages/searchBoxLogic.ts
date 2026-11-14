/**
 * 搜索框纯逻辑（规格 D6）：建议项去重 + 「防抖 + AbortController」请求包装。
 * 抽离为可直测/可直构的纯逻辑，SearchBox.tsx 只做薄壳挂接。
 * 防抖时序不进单测（node:test 无 fake timers），由 Task 13 集成验证。
 */

/** 建议项：展示名 + 类型/环境副文本（下拉渲染），key 供 React 列表稳定性。 */
export interface SuggestionItem {
  key: string;
  label: string;
  extra?: string;
}

/** 建议合并去重：label 相同保留首个（多来源建议拼接时同名资源只出现一次）。 */
export function mergeSuggestions(items: SuggestionItem[]): SuggestionItem[] {
  const seen = new Set<string>();
  const merged: SuggestionItem[] = [];
  for (const item of items) {
    if (seen.has(item.label)) {
      continue;
    }
    seen.add(item.label);
    merged.push(item);
  }
  return merged;
}

/** 包装后的建议请求函数：自带防抖与前序取消；cancel() 供组件卸载时收尾。 */
export interface SuggestionFetcher {
  (q: string): Promise<SuggestionItem[]>;
  cancel(): void;
}

export interface SuggestEnterGuardInput {
  /** 当前建议项数（>0 时下拉基本处于张开状态） */
  suggestionCount: number;
  /** 用户是否已用方向键在建议列表中导航过 */
  navigated: boolean;
}

/**
 * suggest 张开时 Enter 键的归属判定（W3 Task 15，自旧 ResourceLocatorPage 守卫移植）。
 * rc-select combobox 模式每次输入都 triggerChange(searchText)，触发 OptionList 的
 * 「单选回显」effect 把首个 startsWith 建议设为 active——defaultActiveFirstOption=false
 * 管不住这一路；未导航时 Enter 会静默选中首个建议而非搜索当前输入词。
 * 未导航 = 用户心智是「搜索我打的词」，组件应拦截 Enter 并提交当前关键词。
 * 导航过 = 用户明确指向某个建议，放行 rc-select 的选中行为（AutoComplete 标准心智）。
 */
export const shouldSubmitKeywordOnEnter = (input: SuggestEnterGuardInput): boolean => (
  input.suggestionCount > 0 && !input.navigated
);

/**
 * 把原始 fetcher 包装成「防抖 + 取消前序」的建议请求：
 * 连续输入只放行最后一次（前序 controller 已 abort，其 promise 永不 settle，
 * 组件端 then/catch 只会收到有效结果）；卸载调用 cancel() 清掉 pending 防抖。
 */
export function buildSuggestionFetcher(
  fetcher: (q: string, signal: AbortSignal) => Promise<SuggestionItem[]>,
  debounceMs = 300,
): SuggestionFetcher {
  let timer: ReturnType<typeof setTimeout> | undefined;
  let controller: AbortController | null = null;
  const call = (q: string): Promise<SuggestionItem[]> => new Promise((resolve, reject) => {
    if (timer) {
      clearTimeout(timer);
    }
    controller?.abort();
    controller = new AbortController();
    const active = controller;
    timer = setTimeout(() => {
      fetcher(q, active.signal).then(
        (items) => {
          if (!active.signal.aborted) {
            resolve(mergeSuggestions(items));
          }
        },
        (error) => {
          if (!active.signal.aborted) {
            reject(error);
          }
        },
      );
    }, debounceMs);
  });
  call.cancel = () => {
    if (timer) {
      clearTimeout(timer);
      timer = undefined;
    }
    controller?.abort();
    controller = null;
  };
  return call;
}
