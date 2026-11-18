import { useCallback, useState } from 'react';
import { PREF_KEYS } from '../features/prefsKeys';

/**
 * 连接页「概览区收起」状态（读数带 + 来源健康条）。
 *
 * <h3>为什么单独成 hook</h3>
 * 宿主实况：iframe 内高 606px 时，页头 54 + 横幅 30 + 读数带 98 + 分段/筛选 ~188 ≈ 370px，
 * 表格区只剩 211px（约 3 行）——用户反馈「上半部分篇幅过大，却无法收起」。
 * 这个开关本身很小，但包含「读初值 / 写回 / 容错」三段逻辑；放在页面里会把
 * ConnectionsPage 顶过行数预算（守卫：connectionsPageContract 的 3620 行）。
 * 按该守卫的纪律「净增先判断能否下沉到 hooks」，下沉到这里——页面只留一行调用。
 *
 * <h3>行为</h3>
 * - 默认**展开**（未设置过 = 与改动前的视觉完全一致）；
 * - 切换后写回 localStorage，刷新/换页保持；
 * - localStorage 不可用（隐私模式/配额满/SSR）时静默降级为「仅本次会话生效」，
 *   绝不因为偏好读不出来而白屏。
 */
const DEFAULT_KEY = PREF_KEYS.find((entry) => entry.key === 'infra.conn.overviewCollapsed.v1')?.key
  ?? 'infra.conn.overviewCollapsed.v1';

const readInitial = (key: string): boolean => {
  try {
    return window.localStorage.getItem(key) === '1';
  } catch {
    return false;
  }
};

export interface ChromeCollapse {
  collapsed: boolean;
  toggle: () => void;
}

/**
 * @param storageKey 偏好键。默认是连接页那把；服务配置页传自己的键，
 *   两个页面各自记住自己的收起状态（在连接页收起不该把配置页也收起）。
 */
export function useChromeCollapse(storageKey: string = DEFAULT_KEY): ChromeCollapse {
  // 解析出来的键统一叫 KEY：契约测试（appCrossCuttingContracts「连接页把收起状态
  // 持久化并传给页头」）按 `localStorage.setItem(KEY` 与 `infra.conn.overviewCollapsed.v1`
  // 双向核对，改名会让那条守卫读空——这里保留名字，语义就是「本页要用的那把键」。
  const KEY = storageKey;
  const [collapsed, setCollapsed] = useState<boolean>(() => readInitial(KEY));
  const toggle = useCallback(() => {
    setCollapsed((current) => {
      const next = !current;
      try {
        window.localStorage.setItem(KEY, next ? '1' : '0');
      } catch {
        // 偏好写不进去只影响「记忆」，不影响本次切换的正确性
      }
      return next;
    });
  }, [KEY]);
  return { collapsed, toggle };
}
