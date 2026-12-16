import { yieldResizeWidths } from './columnResizeYield.ts';

/**
 * 面板/抽屉子表的「按列序让位」列宽提交（2026-11-27 遗留拖宽面收编）。
 *
 * `useColumnWidths` 的记忆是 **key→px 的无序 map**（同 panelKind 跨 section 共享），
 * 而统一拖拽语义（向右只压右邻、左邻不动、总宽守常）需要列序。本函数把
 * keys+widths+index+px 映射进 `yieldResizeWidths`，产出「只含本次真正变化列」的
 * 增量 map——宿主把它并进 hook 即可，未变化的列不写回（不污染其他 section 的偏好）。
 */
export interface YieldedPanelWidths {
  next: Record<string, number>;
  changed: boolean;
}

export function yieldedPanelWidths(options: {
  keys: readonly string[];
  /** 与 keys 同序的当前宽（缺省列由宿主先补默认值）。 */
  widths: readonly number[];
  index: number;
  px: number;
  min?: number;
  max?: number;
}): YieldedPanelWidths {
  const { keys, widths, index, px, min = 40, max = 1200 } = options;
  if (index < 0 || index >= keys.length) {
    return { next: {}, changed: false };
  }
  const columns = keys.map((key, i) => ({ key, width: widths[i] ?? 120, min, max }));
  const yielded = yieldResizeWidths(columns, index, px);
  const next: Record<string, number> = {};
  let changed = false;
  yielded.forEach((column, i) => {
    const rounded = Math.min(max, Math.max(min, Math.round(column.width)));
    /* 2026-12-03：让位算法对所有列套用了全局最小宽，会把宿主刻意的窄列被动抬高
       （来源表 56/48 的优先级/计数列，按一次 → 就变 60——无关列漂移）。
       目标列（index）与其右邻（index+1，唯一让位方）之外的列，原宽本就低于 min
       且结果恰为 min 时，视为「未变化」不写回。 */
    const untouched = i !== index && i !== index + 1;
    if (untouched && columns[i].width < min && rounded === min) {
      return;
    }
    if (rounded !== Math.round(columns[i].width)) {
      next[column.key] = rounded;
      changed = true;
    }
  });
  return { next, changed };
}

/**
 * DOM 版让位提交（2026-11-27 定义表/导出表收编）：直接按表头行实测列序与宽度，
 * 宿主只给「被拖列 key + 目标宽」。行内 th 必须带 data-resizable（列序锚）。
 * 未涉及列不写回（只返回真正变化的键），避免污染其他 section 的偏好。
 */
export function yieldedRowWidths(options: {
  row: HTMLElement | null;
  key: string;
  px: number;
  min?: number;
  max?: number;
}): YieldedPanelWidths {
  const { row, key, px, min = 40, max = 1200 } = options;
  const cells = row ? ([...row.children] as HTMLElement[]) : [];
  const keys = cells.map((cell) => cell.getAttribute('data-resizable') ?? '');
  const index = keys.indexOf(key);
  if (!row || index < 0) {
    return { next: {}, changed: false };
  }
  const widths = cells.map((cell) => Math.round(cell.getBoundingClientRect().width));
  return yieldedPanelWidths({ keys, widths, index, px, min, max });
}
