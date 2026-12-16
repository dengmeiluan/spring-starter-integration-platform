import { useCallback, useRef, useState } from 'react';
import { consolePrefsStorage } from '../store/consolePrefs.ts';
import {
  clampPanelColWidth,
  parsePanelColWidths,
} from '../features/resource-locator/panelTableView.ts';

/**
 * 表格列宽拖拽+记忆（第四十七轮面板子表首发，第四十八轮泛化到字段表/索引表）。
 * 右缘 8px 热区判定（其余放行 sorter），拖拽中直改 th 宽零重渲实时跟随（ellipsis
 * 或 scroll.y 的 fixed 布局下 th 宽=列宽；⚠ 子表无显式列宽时 rc-table 不渲染
 * colgroup——「直改 colgroup」手法在此空转），松手才写 state+storage（受控闭环）。
 * storageKey 由调用方给：不同表格族独立记忆命名空间。
 */
export function useColumnWidths(storageKey: string) {
  const [colWidths, setColWidths] = useState<Record<string, number>>(() => {
    try {
      return parsePanelColWidths(consolePrefsStorage.getItem(storageKey));
    } catch {
      return {};
    }
  });
  const colWidthsRef = useRef(colWidths);
  colWidthsRef.current = colWidths;

  const startColumnResize = useCallback(
    (event: React.MouseEvent<HTMLTableCellElement>, widthKey: string) => {
      const th = event.currentTarget;
      const rect = th.getBoundingClientRect();
      if (event.clientX < rect.right - 8) {
        return;
      }
      event.preventDefault();
      const startX = event.clientX;
      const startWidth = th.getBoundingClientRect().width || 120;
      const onMove = (move: MouseEvent) => {
        th.style.width = `${clampPanelColWidth(startWidth + (move.clientX - startX))}px`;
      };
      const onUp = (up: MouseEvent) => {
        document.removeEventListener('mousemove', onMove);
        document.removeEventListener('mouseup', onUp);
        document.body.style.cursor = '';
        document.body.style.userSelect = '';
        const next = {
          ...colWidthsRef.current,
          [widthKey]: clampPanelColWidth(startWidth + (up.clientX - startX)),
        };
        setColWidths(next);
        try {
          consolePrefsStorage.setItem(storageKey, JSON.stringify(next));
        } catch {
          /* 非浏览器环境/隐私模式：仅内存态 */
        }
      };
      document.addEventListener('mousemove', onMove);
      document.addEventListener('mouseup', onUp);
      document.body.style.cursor = 'col-resize';
      document.body.style.userSelect = 'none';
    },
    [storageKey],
  );

  const resetColumnWidth = useCallback((widthKey: string) => {
    const next = { ...colWidthsRef.current };
    delete next[widthKey];
    setColWidths(next);
    try {
      consolePrefsStorage.setItem(storageKey, JSON.stringify(next));
    } catch {
      /* 非浏览器环境/隐私模式 */
    }
  }, [storageKey]);

  /** 批量并入（2026-11-27 右侧让位提交：一次写入本列+让位列，只写真正变化的键）。 */
  const setColumnWidths = useCallback((next: Record<string, number>) => {
    const merged = { ...colWidthsRef.current, ...next };
    colWidthsRef.current = merged;
    setColWidths(merged);
    try {
      consolePrefsStorage.setItem(storageKey, JSON.stringify(merged));
    } catch {
      /* 非浏览器环境/隐私模式 */
    }
  }, [storageKey]);

  /** 键盘调宽（2026-11-21 R168 可达性补齐）：当前渲染宽 ± 步长，钳制与鼠标拖拽
   *  同界（clampPanelColWidth），落 storage 与 onUp 同一持久化路径——调用方只管
   *  给「当前宽 + delta」（默认宽由 widthOf 在组件层算），Home 复位走 resetColumnWidth。 */
  const nudgeColumnWidth = useCallback(
    (widthKey: string, currentWidth: number, delta: number) => {
      const next = {
        ...colWidthsRef.current,
        [widthKey]: clampPanelColWidth(currentWidth + delta),
      };
      setColWidths(next);
      try {
        consolePrefsStorage.setItem(storageKey, JSON.stringify(next));
      } catch {
        /* 非浏览器环境/隐私模式 */
      }
    },
    [storageKey],
  );

  const resetAllColumnWidths = useCallback(() => {
    colWidthsRef.current = {};
    setColWidths({});
    try {
      consolePrefsStorage.removeItem(storageKey);
    } catch {
      /* 非浏览器环境/隐私模式 */
    }
  }, [storageKey]);

  return { colWidths, startColumnResize, resetColumnWidth, resetAllColumnWidths, nudgeColumnWidth, setColumnWidths };
}
