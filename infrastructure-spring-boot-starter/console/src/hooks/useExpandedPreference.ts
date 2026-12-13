import { useCallback, useState } from 'react';

/**
 * 折叠 / 展开偏好持久化单源（2026-12-07 合并 features/connections/expandedPreference
 * 与 ResourceDistributionDrawers 内私有的 useListExpandedPreference）。
 */
export function useExpandedPreference(storageKey: string) {
  const [expanded, setExpanded] = useState<boolean>(() => {
    try {
      return window.localStorage.getItem(storageKey) === '1';
    } catch {
      return false;
    }
  });
  const toggle = useCallback(() => {
    setExpanded((current) => {
      const next = !current;
      try {
        window.localStorage.setItem(storageKey, next ? '1' : '0');
      } catch {
        /* 隐私模式：仅本次内存态 */
      }
      return next;
    });
  }, [storageKey]);
  return { expanded, toggle };
}
