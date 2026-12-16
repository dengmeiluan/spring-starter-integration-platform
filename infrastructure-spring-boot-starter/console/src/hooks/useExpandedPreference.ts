import { useCallback, useState } from 'react';
import { readExpandedPreference, useConsolePrefsStore } from '../store/consolePrefs.ts';

/**
 * 折叠 / 展开偏好持久化单源（2026-12-07 合并 features/connections/expandedPreference
 * 与 ResourceDistributionDrawers 内私有的 useListExpandedPreference）。
 */
export function useExpandedPreference(storageKey: string) {
  const [expanded, setExpanded] = useState<boolean>(() => {
    return readExpandedPreference(storageKey);
  });
  const toggle = useCallback(() => {
    setExpanded((current) => {
      const next = !current;
      useConsolePrefsStore.getState().setExpanded(storageKey, next);
      return next;
    });
  }, [storageKey]);
  return { expanded, toggle };
}
