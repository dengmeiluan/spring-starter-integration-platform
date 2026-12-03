/**
 * 连接列表的页长 URL 参数（2026-12-02 合并重复实现）。
 *
 * <p>页面与区域壳此前各写一份 `withPageSizeParam`：页面版用
 * CONNECTION_DEFAULT_PAGE_SIZE（100），区域壳版硬编码 20 并注释「改默认页长时
 * 两处同步」——这正是口径漂移的温床（区域壳会把默认 100 当非默认写进 URL）。
 * 用户令「多套相同职责组件必须合并单一组件」，故常量与函数一并收进本模块。</p>
 */
export const CONNECTION_DEFAULT_PAGE_SIZE = 100;

/** 筛选重建 URL 后补回页长参数（非默认才写，保持 URL 干净）。 */
export function withPageSizeParam(search: string, size: number): string {
  if (size === CONNECTION_DEFAULT_PAGE_SIZE) {
    return search;
  }
  const params = new URLSearchParams(search);
  params.set('size', String(size));
  return params.toString();
}
