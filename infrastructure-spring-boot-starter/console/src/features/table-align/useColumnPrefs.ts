import { useCallback, useMemo } from 'react';
import { applyColumnOrder, type ColumnDef, type Density, type TablePrefs } from '../tablePrefs.ts';
import { reorderArr } from '../../utils/table-core/reorderArr.ts';

/**
 * 列偏好动作（2026-12-02 合并重复实现）。
 *
 * <p>连接中心与资源中心此前各写一份 `moveColumnOrder` / `toggleColumnVisibility` /
 * `setFreezeN`（逐行同构，差异只在默认列集），列头菜单与列设置消费的是同一组
 * 语义：置首/左移/右移改 prefs.order、显隐改 columns、冻结改 freezeN。用户令
 * 「多套相同职责组件必须合并单一组件」，故收成唯一钩子，页面只传默认列集。</p>
 */
export type ColumnMoveMode = 'first' | 'prev' | 'next';

/** 置首/左移/右移的下一份列序；边界（无邻列）返回 null。纯函数便于单测。 */
export function computeMovedOrder(
  orderedKeys: string[],
  key: string,
  mode: ColumnMoveMode,
): string[] | null {
  const idx = orderedKeys.indexOf(key);
  if (idx < 0) return null;
  const target = mode === 'first'
    ? orderedKeys.find((k) => k !== key)
    : mode === 'prev'
      ? orderedKeys[idx - 1]
      : orderedKeys[idx + 1];
  if (!target) return null; // 已在边界
  const next = reorderArr(orderedKeys, key, target, mode === 'next' ? 'after' : 'before');
  // reorderArr 恒返回新数组：内容相同（置首时本就在首）视作无动作，避免空写偏好。
  return next.length === orderedKeys.length && next.every((k, i) => k === orderedKeys[i]) ? null : next;
}

/** 显隐后的列定义：fixed 列（行身份）恒可见，其余按 visibleKeys 取舍。纯函数便于单测。 */
export function computeVisibilityColumns(
  defaults: ColumnDef[],
  visibleKeys: string[],
): ColumnDef[] {
  const visible = new Set(visibleKeys);
  return defaults.map((column) => ({
    ...column,
    visible: column.fixed === 'left' ? true : visible.has(column.key),
  }));
}

export interface ColumnPrefsApi {
  moveColumnOrder: (key: string, mode: ColumnMoveMode) => void;
  toggleColumnVisibility: (visibleKeys: string[]) => void;
  setFreezeN: (n: number) => void;
  applyDensity: (density: Density) => void;
  /** 只清列宽，保留显隐/密度/列序（按钮仅在 widths 非空时渲染）。 */
  resetColumnWidths: () => void;
  /** 全量回默认：由宿主传入自己的 merge*(null)（各域 storage key 不同）。 */
  resetAll: () => void;
}

export function useColumnPrefs(
  defaults: ColumnDef[],
  tablePrefs: TablePrefs,
  applyTablePrefs: (next: TablePrefs) => void,
  /** 全量回默认偏好的构造器（调用方传 () => mergeXxx(null)）。 */
  defaultsMerge: () => TablePrefs,
): ColumnPrefsApi {
  const moveColumnOrder = useCallback((key: string, mode: ColumnMoveMode) => {
    const next = computeMovedOrder(
      applyColumnOrder(tablePrefs.columns, tablePrefs.order).map((c) => c.key),
      key,
      mode,
    );
    if (!next) return;
    applyTablePrefs({ ...tablePrefs, order: next });
  }, [applyTablePrefs, tablePrefs]);

  const toggleColumnVisibility = useCallback((visibleKeys: string[]) => {
    applyTablePrefs({
      density: tablePrefs.density,
      columns: computeVisibilityColumns(defaults, visibleKeys),
    });
  }, [applyTablePrefs, tablePrefs.density, defaults]);

  const setFreezeN = useCallback((n: number) => {
    applyTablePrefs({ ...tablePrefs, freezeN: n });
  }, [applyTablePrefs, tablePrefs]);

  const applyDensity = useCallback((density: Density) => {
    applyTablePrefs({ ...tablePrefs, density });
  }, [applyTablePrefs, tablePrefs]);

  const resetColumnWidths = useCallback(() => {
    applyTablePrefs({ ...tablePrefs, widths: undefined });
  }, [applyTablePrefs, tablePrefs]);

  const resetAll = useCallback(() => {
    applyTablePrefs(defaultsMerge());
  }, [applyTablePrefs, defaultsMerge]);

  return useMemo(
    () => ({ moveColumnOrder, toggleColumnVisibility, setFreezeN, applyDensity, resetColumnWidths, resetAll }),
    [moveColumnOrder, toggleColumnVisibility, setFreezeN, applyDensity, resetColumnWidths, resetAll],
  );
}
