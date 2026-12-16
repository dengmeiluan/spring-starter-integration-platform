import { useCallback, useState } from 'react';

/**
 * 记忆性审计 #10（2026-09-05）：已知悉类横幅的关闭记忆 sessionStorage 化——
 * F5/整页导航后不重弹同一批（关闭=本会话已知悉），关标签页即清（不永久吞
 * 新告警）。与组件态相比只多「刷新存活」一层；纯函数模块纪律：storage 访问
 * 只发生在本 hook 内，且 node/测试环境无 sessionStorage 时静默降级组件态。
 */
export function useSessionDismissedBanners(storageKey: string) {
  const [dismissed, setDismissed] = useState<Set<string>>(() => {
    try {
      const raw = sessionStorage.getItem(storageKey);
      if (!raw) {
        return new Set<string>();
      }
      const parsed: unknown = JSON.parse(raw);
      return Array.isArray(parsed)
        ? new Set(parsed.filter((value): value is string => typeof value === 'string'))
        : new Set<string>();
    } catch {
      return new Set<string>();
    }
  });

  const dismissBanner = useCallback((key: string) => {
    setDismissed((current) => {
      if (current.has(key)) {
        return current;
      }
      const next = new Set(current).add(key);
      try {
        sessionStorage.setItem(storageKey, JSON.stringify([...next]));
      } catch {
        // 私密模式/配额满：降级为组件态（刷新丢失），不阻塞关闭动作本身
      }
      return next;
    });
  }, [storageKey]);

  return [dismissed, dismissBanner] as const;
}
