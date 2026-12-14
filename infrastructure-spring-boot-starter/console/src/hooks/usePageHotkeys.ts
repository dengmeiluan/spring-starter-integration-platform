import { useEffect, useRef, type RefObject } from 'react';

export interface HotkeyRootLike {
  closest: (selector: string) => { hasAttribute: (attr: string) => boolean } | null;
}

/**
 * 纯函数 KeepAlive 可见性守卫（Review Focus #5）：
 * 传入页面/实例自身的 host DOM 节点，若其位于 `.infra-keepalive-page[hidden]` 内则返回 false，
 * 确保同一时刻只有当前可见页响应 ⌘K / Ctrl+F，彻底消灭多页共享 selector 时的抢占与静默失效。
 */
export function isHotkeyTargetActive(root: HotkeyRootLike | null | undefined): boolean {
  if (!root) {
    return true;
  }
  return !root.closest('.infra-keepalive-page')?.hasAttribute('hidden');
}

export interface PageHotkey {
  /** 单键（如 'k' / 'f'），大小写不敏感。 */
  key: string;
  onTrigger: () => void;
}

export function usePageHotkeys(
  rootTarget: string | RefObject<Element | null>,
  hotkeys: readonly PageHotkey[],
): void {
  const hotkeysRef = useRef(hotkeys);
  hotkeysRef.current = hotkeys;

  useEffect(() => {
    const onKeyDown = (event: KeyboardEvent) => {
      if (!(event.metaKey || event.ctrlKey)) {
        return;
      }
      const key = event.key.toLowerCase();
      const hotkey = hotkeysRef.current.find((item) => item.key.toLowerCase() === key);
      if (!hotkey) {
        return;
      }
      /* KeepAlive 双开守卫：优先按实例 RefObject 精准定位自身容器，避免共享 selector 误命中首节点 */
      const root = typeof rootTarget === 'string'
        ? document.querySelector(rootTarget)
        : rootTarget.current;
      if (!isHotkeyTargetActive(root)) {
        return;
      }
      event.preventDefault();
      hotkey.onTrigger();
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [rootTarget]);
}
