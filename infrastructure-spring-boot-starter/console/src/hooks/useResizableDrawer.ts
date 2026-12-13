import { useCallback, useState } from 'react';
import { balanceWidthToViewport } from './drawerWidthBalance.ts';

/**
 * 抽屉宽度拖拽+记忆（2026-09-06 记忆性 #12）：连接/资源两页抽屉原为固定
 * min(720px,100vw)——宽屏下面板/表格显示空间局促。拖拽左缘手柄实时跟随意
 * setState（抽屉重渲轻量），松手才写 localStorage；width=undefined 时调用方
 * 回退默认 size，与「列宽拖拽回默认」同款两态口径。存储键由调用方给（两页
 * 独立 namespace，与 tablePrefs 同策略）。
 * 2026-09-07 第四十三轮：默认宽 720→1080（用户反馈「弹窗要做大一点」——
 * 面板子表 6 列在 720 下挤压；记忆值优先级不变，双击恢复默认=新默认 1080，
 * 视口窄于 1080 时由回退字符串的 min(…,100vw) 与 CSS max-width 兜底）。
 */
export const DRAWER_DEFAULT_WIDTH = 1080;
export const DRAWER_MIN_WIDTH = 420;
export const DRAWER_WIDTH_RANGE = [DRAWER_MIN_WIDTH, 1600] as const;

const readStoredWidth = (storageKey: string): number | undefined => {
  try {
    const raw = window.localStorage.getItem(storageKey);
    if (!raw) {
      return undefined;
    }
    const value = Number(raw);
    // 非法存量值回默认：小于最小宽没有意义
    if (!Number.isFinite(value) || value < DRAWER_WIDTH_RANGE[0]
      || value > DRAWER_WIDTH_RANGE[1]) {
      return undefined;
    }
    // 2026-09-06 第三十九轮：宽于当前视口的存量值（旋转屏/小窗打开宽抽屉会话）
    // 回默认——antd width 数值像素直接溢出屏幕，渲染层另有 max-width:100vw 兜底。
    // 第六十轮：改为「视口平衡钳制」而非回退默认——保留用户拖宽意图（钳到
    // 视口-主表保留宽），避免宽屏拖宽后窄视口打开抽屉占满全屏挤没主表。
    if (typeof window !== 'undefined' && value > window.innerWidth) {
      return balanceWidthToViewport(value, window.innerWidth);
    }
    return value;
  } catch {
    /* 非浏览器环境/隐私模式：回默认 */
    return undefined;
  }
};

export function useResizableDrawer(storageKey: string) {
  const [width, setWidth] = useState<number | undefined>(() => readStoredWidth(storageKey));

  const startDrawerResize = useCallback((event: React.MouseEvent<HTMLElement>) => {
    event.preventDefault();
    const clamp = (value: number) => Math.min(
      DRAWER_WIDTH_RANGE[1],
      Math.max(DRAWER_WIDTH_RANGE[0], Math.round(value)),
    );
    const target = event.currentTarget as HTMLElement | null;
    const wrapper = target?.closest<HTMLElement>('.ant-drawer-content-wrapper')
      ?? document.querySelector<HTMLElement>('.ant-drawer-open .ant-drawer-content-wrapper');
    let rafId: number | null = null;
    let pendingMove: Pick<MouseEvent, 'clientX'> | null = null;

    const applyWrapperWidth = (move: Pick<MouseEvent, 'clientX'>) => {
      const next = clamp(window.innerWidth - move.clientX);
      if (wrapper) {
        wrapper.style.width = `${next}px`;
      }
      return next;
    };

    const onMouseMove = (move: MouseEvent) => {
      // 抽屉靠右缘：宽 = 视口宽 - 鼠标 x；拖拽期仅在 rAF 内直接写 wrapper.style.width，零 React 重渲染
      pendingMove = move;
      if (rafId !== null) {
        return;
      }
      if (typeof requestAnimationFrame === 'function') {
        rafId = requestAnimationFrame(() => {
          rafId = null;
          if (pendingMove !== null) {
            const latest = pendingMove;
            pendingMove = null;
            applyWrapperWidth(latest);
          }
        });
      } else {
        const latest = pendingMove;
        pendingMove = null;
        applyWrapperWidth(latest);
      }
    };
    const onMouseUp = (up: MouseEvent) => {
      if (rafId !== null && typeof cancelAnimationFrame === 'function') {
        cancelAnimationFrame(rafId);
        rafId = null;
      }
      pendingMove = null;
      document.removeEventListener('mousemove', onMouseMove);
      document.removeEventListener('mouseup', onMouseUp);
      document.documentElement.classList.remove('infra-drawer-resizing');
      document.body.style.cursor = '';
      document.body.style.userSelect = '';
      const finalWidth = applyWrapperWidth(up);
      setWidth(finalWidth);
      try {
        window.localStorage.setItem(storageKey, String(finalWidth));
      } catch {
        /* 非浏览器环境/隐私模式：仅内存态 */
      }
    };
    document.documentElement.classList.add('infra-drawer-resizing');
    document.addEventListener('mousemove', onMouseMove);
    document.addEventListener('mouseup', onMouseUp);
    document.body.style.cursor = 'ew-resize';
    document.body.style.userSelect = 'none';
  }, [storageKey]);

  const resetDrawerWidth = useCallback(() => {
    setWidth(undefined);
    try {
      window.localStorage.removeItem(storageKey);
    } catch {
      /* 非浏览器环境/隐私模式 */
    }
  }, [storageKey]);

  return { drawerWidth: width, startDrawerResize, resetDrawerWidth };
}
