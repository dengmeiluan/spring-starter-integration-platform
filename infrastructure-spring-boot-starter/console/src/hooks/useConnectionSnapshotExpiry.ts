import { useCallback, useEffect, useRef } from 'react';
import { isSecretExpired } from '../pages/secretVisibility';

/**
 * **快照过期的单一判定点**（2026-11-14，合并了两处完全相同的「过期处理」）。
 *
 * <h3>合并了什么</h3>
 * 原来同一个「过期了」的处理写了**两遍**：进入页面时若已过期写一遍，缓存到期定时器触发时再写一遍：
 *
 * ```
 * setSnapshotExpired(true);
 * clearSecretActionKey();
 * secretActions.invalidateForSnapshotExpiry();
 * discardPreflightOnSnapshotExpiry();
 * ```
 *
 * 两遍一字不差。**重复的代价不是行数，是漏改**：将来过期处理多一步（比如也要收起抽屉），
 * 只改一处就变成「刚进页面过期是好的，挂着挂着过期就漏了」——这种不对称 bug 最难查。
 *
 * <h3>三条随实现搬走的语义</h3>
 * <ol>
 *   <li>**进入即判**：`cacheExpiresAt` 缺失或已过期，立刻置过期并清理（不等定时器）。</li>
 *   <li>**定时器按剩余时间触发**：`Math.max(0, 剩余毫秒)`——已过期时不能给负数延迟。</li>
 *   <li>**不重复置位**：定时器触发时若已过期则不再重复处理（`expiredRef` 守卫）。</li>
 * </ol>
 */
export interface ConnectionSnapshotExpiryParams {
  /** 快照缓存到期时间（ISO 串；缺失 = 视为已过期）。 */
  cacheExpiresAt: string | null;
  /** 过期时要做的事（由页面注入：置过期态 + 清在途键 + 作废凭据 + 丢预检）。 */
  onExpired: () => void;
  /** 未过期时的挂载点（`false` 表示此时本来就不该有快照）。 */
  active: boolean;
}

export function useConnectionSnapshotExpiry(params: ConnectionSnapshotExpiryParams): void {
  const { cacheExpiresAt, onExpired, active } = params;
  // 守卫：同一个过期周期只处理一次（定时器与 effect 可能先后触发）
  const expiredRef = useRef(false);

  const handleExpired = useCallback(() => {
    if (expiredRef.current) {
      return;
    }
    expiredRef.current = true;
    onExpired();
  }, [onExpired]);

  useEffect(() => {
    if (!active) {
      return undefined;
    }
    if (!cacheExpiresAt || isSecretExpired(cacheExpiresAt)) {
      handleExpired();
      return undefined;
    }
    // 新周期：重置守卫，允许下一次到期再处理
    expiredRef.current = false;
    const expiresAtMs = Date.parse(cacheExpiresAt);
    const timer = window.setTimeout(handleExpired, Math.max(0, expiresAtMs - Date.now()));
    return () => window.clearTimeout(timer);
  }, [active, cacheExpiresAt, handleExpired]);
}
