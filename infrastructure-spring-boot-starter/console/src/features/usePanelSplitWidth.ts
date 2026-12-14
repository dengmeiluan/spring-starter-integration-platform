import { useCallback, useState } from 'react';
import { beginDragResize } from '../utils/beginDragResize';
import { handleResizeKeydown } from '../utils/resizeKeydown';
import { readPanelSplitWidth, useConsolePrefsStore } from '../store/consolePrefs.ts';

/**
 * 分栏宽度（拖拽 + 键盘 + 本地记忆）单一实现（2026-12-02；2026-12-07 松手提交持久化）。
 *
 * <p>接入治理页此前把同一套路写了 6 遍（rail / 检查器 / 工具目录 / 总览 / 客户端 /
 * 资源面分栏）、配置中心又写 1 遍：clamped localStorage 初值 + 持久化 +
 * `beginDragResize` 拖拽 + `handleResizeKeydown` 键盘，仅参数不同。用户令
 * 「多套相同职责组件必须合并单一组件」，故收成唯一钩子。</p>
 *
 * <p>拖拽期间仅经 rAF 更新 React 宽，不写 localStorage；仅在松手提交（onCommit）、
 * 键盘微调或显式 setWidth 时写回 localStorage，避免拖拽期同步磁盘 I/O 卡顿。</p>
 *
 * <p>容错纪律保留：localStorage 不可用（隐私模式/配额满）时静默降级为
 * 「仅本次会话生效」，绝不因偏好读不出来而白屏。</p>
 */
export interface PanelSplitOptions {
  /** localStorage 键（各栏各自记忆）。 */
  storageKey: string;
  defaultWidth: number;
  minWidth: number;
  maxWidth: number;
  /** 拖动方向：1=向右加宽（左栏）、-1=向右收窄（右面板）。 */
  direction?: 1 | -1;
  /** 键盘步长（缺省 8/24，与面板分栏快捷键说明一致）。 */
  step?: number;
  shiftStep?: number;
  /** ArrowLeft 方向（右锚定面板传 1）。 */
  leftDelta?: 1 | -1;
}

export interface PanelSplitApi {
  width: number;
  setWidth: (width: number) => void;
  startResize: (event: React.MouseEvent<HTMLElement>) => void;
  onHandleKeyDown: (event: React.KeyboardEvent<HTMLElement>) => void;
}

export function usePanelSplitWidth(options: PanelSplitOptions): PanelSplitApi {
  const {
    storageKey, defaultWidth, minWidth, maxWidth,
    direction = 1, step = 8, shiftStep = 24, leftDelta,
  } = options;

  const [width, setWidthState] = useState<number>(() => {
    const stored = readPanelSplitWidth(storageKey);
    return stored !== undefined && stored >= minWidth && stored <= maxWidth
      ? Math.round(stored)
      : defaultWidth;
  });

  const persistWidth = useCallback((width: number) => {
    useConsolePrefsStore.getState().setPanelSplitWidth(storageKey, width);
  }, [storageKey]);

  const setWidth = useCallback((next: number) => {
    setWidthState(next);
    persistWidth(next);
  }, [persistWidth]);

  const startResize = useCallback((event: React.MouseEvent<HTMLElement>) => {
    beginDragResize(event, {
      startWidth: width,
      minWidth,
      maxWidth,
      direction,
      round: true,
      cursor: 'ew-resize',
      onChange: (next) => setWidthState(next),
      onCommit: (finalWidth) => persistWidth(finalWidth),
    });
  }, [width, minWidth, maxWidth, direction, persistWidth]);

  const onHandleKeyDown = useCallback((event: React.KeyboardEvent<HTMLElement>) => {
    handleResizeKeydown(event, {
      currentWidth: width,
      defaultWidth,
      step,
      shiftStep,
      leftDelta,
      minWidth,
      maxWidth,
      onChange: (next) => setWidth(next),
    });
  }, [width, defaultWidth, step, shiftStep, leftDelta, minWidth, maxWidth, setWidth]);

  return { width, setWidth, startResize, onHandleKeyDown };
}
