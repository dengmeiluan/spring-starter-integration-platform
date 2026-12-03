/*
 * 媒体查询订阅（2026-12-02 单源）。
 *
 * 此前 3 页各写一份 `useState(matchMedia(q).matches)` + `addEventListener('change')`：
 * Connections（≤600 窄档列集）、Sources（≥1181 宽档分栏手柄）、ResourceLocator
 * （≤640 窄档列集）。机制完全同构，只有查询串不同——且 ResourceLocator 那份只在
 * useMemo 里读一次 matches，**窗口跨断点时列集不刷新**（真实缺陷）。
 * 统一走本钩子：初值同步取（避免首帧闪断档）、监听变化、卸载解绑。
 */
import { useEffect, useState } from 'react';

export function useMediaQuery(query: string): boolean {
  const [matches, setMatches] = useState(
    () => typeof window !== 'undefined' && window.matchMedia(query).matches,
  );
  useEffect(() => {
    if (typeof window === 'undefined') return;
    const media = window.matchMedia(query);
    setMatches(media.matches);
    const onChange = (event: MediaQueryListEvent) => setMatches(event.matches);
    media.addEventListener('change', onChange);
    return () => media.removeEventListener('change', onChange);
  }, [query]);
  return matches;
}
