import { useCallback, useEffect, useRef, useState } from 'react';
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

/**
 * 短视口的收起阈值：内高低于此值时，**没设置过偏好**的用户默认收起概览。
 *
 * <p>依据（2026-11-18 生产实测，1280×606 宿主 iframe 尺寸）：
 * 展开态表格区只有 195px、可见 2 行；收起后 358px、可见 4 行。
 * 「默认展开」在短视口里等于「默认只给 2 行」，而多数读者不会去找那个开关。
 *
 * <p>偏好优先：只要用户点过开关（localStorage 有值），一律以用户的选择为准——
 * 自动默认只用于「从没表达过偏好」的人，绝不能覆盖已经表达过的偏好。
 *
 * <p>2026-11-23 v3.2：**窄屏同样按短视口处理**。手机 390×844 的物理高度不小，
 * 但横向只有 390px，读数带一横滑就是 60px 真实占高（用户实报「手机上半部分
 * 全是文案和指标，列表要滑半屏才出现」）。判据用宽度 ≤640 或高度 <720——
 * 两者任一命中即为「首屏没余量」，默认收起只影响从未表达偏好的用户。
 */
export const SHORT_VIEWPORT_COLLAPSE_BELOW = 720;
export const NARROW_VIEWPORT_COLLAPSE_BELOW = 640;

const RESIZE_DEBOUNCE_MS = 150;

const hasStoredPreference = (key: string): boolean => {
  try {
    return window.localStorage.getItem(key) !== null;
  } catch {
    return false;
  }
};

const isCompactViewport = (): boolean => {
  try {
    const height = window.innerHeight;
    const width = window.innerWidth;
    return (height > 0 && height < SHORT_VIEWPORT_COLLAPSE_BELOW)
      || (width > 0 && width <= NARROW_VIEWPORT_COLLAPSE_BELOW);
  } catch {
    return false;
  }
};

const readInitial = (key: string): boolean => {
  try {
    const stored = window.localStorage.getItem(key);
    if (stored !== null) {
      return stored === '1';
    }
  } catch {
    // 读不出来就按「没有偏好」继续走视口判断，不因此白屏
  }
  return isCompactViewport();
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
  const manualRef = useRef<boolean>(hasStoredPreference(KEY));

  // 仅当用户未保存手动偏好时，监听窗口尺寸变化（防抖 150ms）自动适配矮/窄视口
  useEffect(() => {
    if (typeof window === 'undefined') {
      return undefined;
    }
    let timer: number | undefined;
    const onResize = () => {
      if (manualRef.current || hasStoredPreference(KEY)) {
        manualRef.current = true;
        return;
      }
      if (timer !== undefined) {
        window.clearTimeout(timer);
      }
      timer = window.setTimeout(() => {
        timer = undefined;
        if (manualRef.current || hasStoredPreference(KEY)) {
          manualRef.current = true;
          return;
        }
        const next = isCompactViewport();
        setCollapsed((current) => (current === next ? current : next));
      }, RESIZE_DEBOUNCE_MS);
    };
    window.addEventListener('resize', onResize);
    return () => {
      if (timer !== undefined) {
        window.clearTimeout(timer);
      }
      window.removeEventListener('resize', onResize);
    };
  }, [KEY]);

  const toggle = useCallback(() => {
    manualRef.current = true;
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
