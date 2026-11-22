import { useCallback, useState } from 'react';

/*
 * 2026-11-22 波14 W-A5：固定高内滚列表的「展开全部」偏好 hook——连接域两处
 * 写死 max-height 的长内容（验证历史 280 / DDL 预览 420）此前只能内滚逐屏拖，
 * 无展开出口。展开态落 localStorage 跨会话记忆（抽屉是反复进出的工作台，偏好
 * 跨会话成立——与 infra.config.editDiffExpanded 判例同裁决）。
 * 实现与 resource-locator 域 ResourceDistributionDrawers.useListExpandedPreference
 * 同构（矩阵/同源组/孤儿三列表判例）：该 hook 是此文件私有，不跨 features import，
 * 本地等价实现（两侧各自维护，machineValueKeyOf 同款分层哲学）。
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
      } catch { /* 隐私模式：偏好写不进只影响「记忆」，不影响本次切换 */ }
      return next;
    });
  }, [storageKey]);
  return { expanded, toggle };
}
