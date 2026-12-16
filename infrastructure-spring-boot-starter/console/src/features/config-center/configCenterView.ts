import { consolePrefsStorage } from '../../store/consolePrefs.ts';

/**
 * 服务配置页的「浏览位置」记忆。
 *
 * <h3>为什么需要</h3>
 * 页面初始态此前是「命名空间取列表第一个、分组取全部」，且不落任何偏好。
 * 生产实况：账号日常看的是 prd/`onshore-*` 那些分组，但只要刷新（或会话过期后重进），
 * 就会被拉回列表首项 qa，得重新点两次才能回到原位——每次刷新都付这个成本。
 *
 * <h3>口径</h3>
 * - 只记「在哪个命名空间、看哪个分组」，**不记滚动位置/搜索词**：这两者是临时动作，
 *   记住它们反而会让下次进来看到「被过滤过的列表」而误以为配置变少了；
 * - 存的是用户上一次**显式选择**的位置；命名空间已不在可见列表里时由页面回落首项
 *   （权限被回收、登记被移除都会让旧值失效，这里不能硬认）；
 * - localStorage 不可用（隐私模式/配额满）时静默降级为「不记忆」，绝不影响页面可用性。
 */
const KEY = 'infra.config.view.v1';

export interface ConfigCenterView {
  namespaceId: string | null;
  group: string | null;
}

const EMPTY: ConfigCenterView = { namespaceId: null, group: null };

export function readPersistedConfigView(): ConfigCenterView {
  try {
    const raw = consolePrefsStorage.getItem(KEY);
    if (!raw) {
      return EMPTY;
    }
    const parsed = JSON.parse(raw) as Partial<ConfigCenterView> | null;
    if (!parsed || typeof parsed !== 'object') {
      return EMPTY;
    }
    const namespaceId = typeof parsed.namespaceId === 'string' && parsed.namespaceId
      ? parsed.namespaceId
      : null;
    const group = typeof parsed.group === 'string' && parsed.group ? parsed.group : null;
    return { namespaceId, group };
  } catch {
    // 存储被禁用或值被手改成非法 JSON：当作「没有记忆」，不要让首屏挂掉
    return EMPTY;
  }
}

export function persistConfigView(view: ConfigCenterView): void {
  try {
    consolePrefsStorage.setItem(KEY, JSON.stringify({
      namespaceId: view.namespaceId,
      group: view.group,
    }));
  } catch {
    // 写不进去只影响「下次还记得」，不影响本次浏览
  }
}
