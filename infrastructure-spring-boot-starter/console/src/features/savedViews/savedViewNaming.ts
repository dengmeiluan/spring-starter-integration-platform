import type { InfrastructureSavedViewVO } from '../../api/infrastructure';

/**
 * 常用视图的<b>域无关</b>纯逻辑（SavedView 扩 resource-locator 时从
 * connections/savedViewsView.ts 提出）——视图条目清洗与名字归一在两个页面域
 * 是同一套契约（后端同一张表、同一套 128 名字上限），各留一份必然漂移。
 * 域相关部分（urlFragment 反解）留在各自页面域：连接域是 CONNECTION_URL_FIELDS
 * 白名单反解，资源域直接复用 parseLocatorQuery，两台解析器不可共用。
 */

export interface SavedViewItem {
  id: number;
  name: string;
}

export function savedViewItems(views: readonly InfrastructureSavedViewVO[] | null | undefined): SavedViewItem[] {
  return (views || [])
    .filter((view) => view && typeof view.id === 'number' && !!(view.name || '').trim())
    .map((view) => ({ id: view.id, name: (view.name || '').trim() }));
}

/** 保存的输入守卫：空名/超长名在后端是 400，前端先挡一遍避免无效请求。 */
export function normalizeSavedViewName(name: string): string | null {
  const trimmed = (name || '').trim();
  if (!trimmed || trimmed.length > 128) {
    return null;
  }
  return trimmed;
}
