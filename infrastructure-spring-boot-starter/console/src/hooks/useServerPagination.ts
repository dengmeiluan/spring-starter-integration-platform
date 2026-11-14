import { useCallback, useEffect, useRef, useState } from 'react';

/**
 * 服务端分页纯函数（规格 D5）。抽离为可直测的纯逻辑：
 * node:test 环境（node --test 直跑 TS，无 DOM）只消费这一层，
 * hook 本体靠类型检查 + 页面集成验证（Task 13）。
 */

/** 把页码夹进 [1, pageCount]：防 URL 手改 / 删行后 total 缩水导致的越界页码。 */
export const clampPage = (page: number, pageCount: number): number =>
  Math.min(Math.max(1, Math.floor(page)), Math.max(1, Math.floor(pageCount)));

/** 一基页码 → 零基 offset（后端 limit/offset 协议换算的唯一入口）：页码 <1 视为第 1 页；页长 <=0 位移归 0（不产生负/虚假 offset）。 */
export const toOffset = (pageNum: number, pageSize: number): number =>
  (Math.max(1, Math.floor(pageNum)) - 1) * Math.max(0, Math.floor(pageSize));

/**
 * 从 URL query 解析页码：非法 / 越下界值一律回退第 1 页（不报错、不进历史）。
 * @param maxPage 可选上限：调用方传当前 pageCount，URL 页码越界（删数据 / 页长变大后总页数缩水）时回 1；
 *   hook 内建 clamp 留待 Task 13 页面集成处理，避免 hook 签名膨胀。
 */
export const pageFromParams = (params: URLSearchParams, maxPage?: number): number => {
  const raw = Number.parseInt(params.get('page') || '', 10);
  return Number.isFinite(raw) && raw >= 1 && (maxPage === undefined || raw <= maxPage) ? raw : 1;
};

/** 页码写回 query：>1 落 page 参数；<=1 删除 page（写 1 与不写解析同回第 1 页，对偶于 pageFromParams，且保持首页 URL 干净）。 */
export const pageToParams = (params: URLSearchParams, pageNum: number): void => {
  if (pageNum > 1) {
    params.set('page', String(pageNum));
  } else {
    params.delete('page');
  }
};

/**
 * 服务端分页状态机（规格 D5）：受控 page + 服务端 total；请求带 AbortController
 * 取消前序；URL 同步用 replaceState（不产生历史条目，返回键回到的是上一页面而非上一页码）。
 * fetcher 由页面注入（Query 随页面而异），hook 不关心请求体只回收 total。
 * Task 10 取证根因（onChange 链路断裂）由此 hook + 独立分页器整块替代。
 */
export function useServerPagination<Q>(
  initialPageSize: number,
  fetcher: (query: Q, pageNum: number, pageSize: number, signal: AbortSignal) => Promise<{ total: number }>,
) {
  const [pageNum, setPageNum] = useState(1);
  const [pageSize, setPageSize] = useState(initialPageSize);
  const [total, setTotal] = useState(0);
  const abortRef = useRef<AbortController | null>(null);

  const load = useCallback(async (query: Q, page: number, size: number) => {
    abortRef.current?.abort();
    const controller = new AbortController();
    abortRef.current = controller;
    const result = await fetcher(query, page, size, controller.signal);
    if (!controller.signal.aborted) {
      setTotal(result.total);
    }
    return result;
  }, [fetcher]);

  const goPage = useCallback((next: number) => {
    setPageNum(next);
    // 页码写回唯一入口：pageToParams 自带 <=1 删除分支（对偶契约），无需先手动 delete
    const params = new URLSearchParams(window.location.search);
    pageToParams(params, next);
    const qs = params.toString();
    window.history.replaceState(null, '', qs ? `${window.location.pathname}?${qs}` : window.location.pathname);
  }, []);

  const changePageSize = useCallback((nextSize: number) => {
    setPageSize(nextSize);
    // 页长变大后原页码大概率越界，回第 1 页是最不意外的选择
    setPageNum(1);
  }, []);

  useEffect(() => () => abortRef.current?.abort(), []);

  const pageCount = Math.max(1, Math.ceil(total / Math.max(1, pageSize)));
  return {
    pageNum, pageSize, total, pageCount, load, goPage, changePageSize,
    clamp: (p: number) => clampPage(p, pageCount),
  };
}
