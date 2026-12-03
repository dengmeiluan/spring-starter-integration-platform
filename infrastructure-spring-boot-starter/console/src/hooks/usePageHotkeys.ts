import { useEffect, useRef } from 'react';

/**
 * 页面级组合快捷键（⌘/Ctrl+单键）的唯一接线。
 *
 * <h3>为什么收编（2026-12-03）</h3>
 * 「⌘K 命令面板 / Ctrl+F 结果内查找」此前在连接中心、资源中心、配置中心、
 * PageQuickPalette 四处各写一份 window keydown：判定组合键、查根节点、判
 * KeepAlive hidden、preventDefault、翻状态。四份的守卫条件逐字相同，改一处
 * （比如新增快捷键）要核四处，漏一处就是隐藏页面板和当前页抢快捷键。
 *
 * <h3>契约</h3>
 * - 组合键：`meta/ctrl + key`（大小写不敏感）；命中才 `preventDefault`。
 * - **隐藏页让出**：KeepAlive 下多页 handler 常驻，`rootSelector` 所在页若在
 *   `.infra-keepalive-page[hidden]` 内则直接返回——同一时刻只有可见页响应。
 * - 回调经 ref 取最新：页面重渲染不重绑监听，也不因闭包陈旧执行旧逻辑。
 * - 只绑 window（冒泡阶段）。输入框内的浏览器级快捷键（如 Ctrl+F 的引擎捕获）
 *   由各自的 capture 级实现先接管，这里不抢。
 */
export interface PageHotkey {
  /** 单键（如 'k' / 'f'），大小写不敏感。 */
  key: string;
  onTrigger: () => void;
}

export function usePageHotkeys(rootSelector: string, hotkeys: readonly PageHotkey[]): void {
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
      /* KeepAlive 双开守卫：隐藏页让出快捷键（页面板挂在 body，hidden 藏不住） */
      const root = document.querySelector(rootSelector);
      if (root?.closest('.infra-keepalive-page')?.hasAttribute('hidden')) {
        return;
      }
      event.preventDefault();
      hotkey.onTrigger();
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [rootSelector]);
}
