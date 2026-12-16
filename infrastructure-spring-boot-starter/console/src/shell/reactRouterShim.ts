/**
 * 壳内 react-router 最小替身（vite alias `^react-router$` 指向本文件，页面零改动）。
 *
 * 迁入页面以 BrowserRouter 语义编程：`navigate('/infrastructure/connections?env=...')`，
 * 且挂载时用 `window.location.search` 解析初始筛选。console 壳是 hash 路由
 *（`#/connections` / `#/resource-locator`），真 HashRouter 会把 query 关进 hash、
 * 真实 search 恒空，跨模块筛选会失效——因此 shim 把 infra 路径映射为壳 hash，
 * query 经 pushState/replaceState 写入真实 location.search，再手动派发 hashchange
 * 让壳切换路由。
 *
 * 壳层补偿（I-1）：迁入页面回写筛选时同样以 BrowserRouter 语义调
 * `history.replaceState(null, '', pathname + '?...')`，目标 URL 不含 #，会把地址栏
 * 的壳 hash 路由抹掉。故模块加载时对 history.pushState/replaceState 做幂等包装：
 * 目标 URL 字符串不含 `#` 且当前 location.hash 非空时，自动把当前 hash 附加到
 * 目标 URL 末尾；其余情况透传原实现。包装不派发任何额外事件。
 */

const HASH_BY_PATH: Record<string, string> = {
  '/infrastructure/connections': '#/connections',
  '/infrastructure/resource-locator': '#/resource-locator',
  '/infrastructure/platform-links': '#/platform-links',
};

/** 包装幂等标记：打在包装后的函数上，模块重复加载（HMR/重复 import）时不叠加包装。 */
const WRAPPED_FLAG = '__infrastructureConsoleHashPreserved__';

/**
 * 目标 URL 不含 `#` 且壳当前 hash 非空时，把当前 hash 附加到目标 URL 末尾；
 * 目标已含 `#`（如本 shim navigate 写入的 URL）或壳当前无 hash 时原样返回。
 */
export function preserveHash(targetUrl: string, currentHash: string): string {
  if (!currentHash || targetUrl.includes('#')) {
    return targetUrl;
  }
  return `${targetUrl}${currentHash}`;
}

/**
 * 对 history 的 pushState/replaceState 安装保 hash 包装（可重入安全）：
 * 已包装过的方法直接跳过，重复调用不叠加。只改写透传的 URL 参数，不派发事件。
 */
export function installHashPreservingHistory(
  target: Pick<History, 'pushState' | 'replaceState'>,
  getCurrentHash: () => string,
): void {
  (['pushState', 'replaceState'] as const).forEach((method) => {
    const original = target[method];
    if ((original as unknown as Record<string, unknown>)[WRAPPED_FLAG]) {
      return;
    }
    const wrapped: History['pushState'] = (data, unused, url) => {
      const nextUrl = typeof url === 'string' ? preserveHash(url, getCurrentHash()) : url;
      original.call(target, data, unused, nextUrl);
    };
    (wrapped as unknown as Record<string, unknown>)[WRAPPED_FLAG] = true;
    target[method] = wrapped;
  });
}

// 模块加载即安装：页面代码执行前完成包装，壳内任何 replaceState/pushState 都保 hash。
if (typeof window !== 'undefined') {
  installHashPreservingHistory(window.history, () => window.location.hash);
}

export function useNavigate() {
  return (to: string | number, options?: { replace?: boolean }) => {
    if (typeof to === 'number') {
      window.history.go(to);
      return;
    }
    const queryStart = to.indexOf('?');
    const path = queryStart >= 0 ? to.slice(0, queryStart) : to;
    const search = queryStart >= 0 ? to.slice(queryStart) : '';
    const hash = HASH_BY_PATH[path] ?? `#${path}`;
    const url = `${window.location.pathname}${search}${hash}`;
    // 与当前完整 href 比较（url 是相对路径，直接比 href 恒为不等=死代码）：
    // 同 URL 重复导航（连点「返回资源」/「查找连接」）不再堆历史条目——
    // 此前每次 push 一条相同记录，返回键要按 N 次才真正离开
    if (url === `${window.location.pathname}${window.location.search}${window.location.hash}`) {
      return;
    }
    if (options?.replace) {
      window.history.replaceState(null, '', url);
    } else {
      window.history.pushState(null, '', url);
    }
    // pushState/replaceState 不触发 hashchange，手动派发驱动壳路由切换。
    window.dispatchEvent(new HashChangeEvent('hashchange'));
  };
}
