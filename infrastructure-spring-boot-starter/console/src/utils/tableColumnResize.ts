import type { MouseEvent as ReactMouseEvent } from 'react';
import { yieldResizeWidths, type YieldColumn } from './columnResizeYield';

/**
 * antd 表列宽拖拽（右侧让位版，2026-11-27）。
 *
 * 此前连接/资源两页各写一份近同的 startColumnResize：
 *  - 实时只改**目标列**的 colgroup 宽，松手提交单列 → 总宽增加后由浏览器/预算
 *    在别处吸收（实测把左侧 1fr 列压扁，用户实报「方向反了」）；
 *  - 双 table（表头表 + 表体表）各有一份 colgroup，需按 cellIndex 同步。
 *
 * 本工具统一：拖拽期按 `yieldResizeWidths`（向右只压右侧邻列，左侧不动，总宽不变）
 * 计算**全部可拖列**的新宽并同步写 colgroup；松手清内联宽并一次性提交宽度 map。
 */
export interface TableColumnResizeOptions {
  event: ReactMouseEvent<HTMLElement>;
  key: string;
  baseWidth: number;
  minWidth?: number;
  maxWidth?: number;
  /** 提交：列 key → 宽（含让位后的右邻，宿主一次并入偏好）。 */
  onCommit: (widths: Record<string, number>) => void;
}

export function beginTableColumnResize({
  event,
  key,
  // DOM 实测宽才是让位基准（宽屏填充会让偏好宽≠显示宽）；入参保留兼容调用方。
  baseWidth: _baseWidth = 0,
  minWidth = 40,
  maxWidth = 1200,
  onCommit,
}: TableColumnResizeOptions): void {
  const origin = event.currentTarget as HTMLElement;
  // 2026-11-27：可见手柄（.ant-col-resize-grip）是首选入口——冻结列右缘会被邻列
  // 滚动表头覆盖，坐标热区对它们不可达。手柄来源不做 8px 判定；裸 th 来源保留旧热区。
  const fromGrip = origin.closest('.ant-col-resize-grip') !== null;
  const th = (fromGrip ? origin.closest('th') : origin) as HTMLTableCellElement | null;
  if (!th) {
    return;
  }
  const rect = th.getBoundingClientRect();
  if (!fromGrip && event.clientX < rect.right - 8) {
    return;
  }
  event.preventDefault();
  event.stopPropagation();

  const table = th.closest('.ant-table');
  const allThs = Array.from(
    (table ?? th.closest('table'))?.querySelectorAll<HTMLTableCellElement>('thead th[data-resizable]') ?? [],
  );
  // 2026-11-27 冻结列会渲染两份表头副本（fixed 表 + 滚动表），同一 key 出现两次——
  // 列序必须按 key 去重（保留后出现的滚动副本宽度），否则让位在重复项间错配。
  const seen = new Set<string>();
  const columns: YieldColumn[] = [];
  const keyOrder: string[] = [];
  allThs.forEach((cell, i) => {
    const cellKey = cell.getAttribute('data-resizable') ?? String(i);
    const width = Math.round(cell.getBoundingClientRect().width);
    if (!seen.has(cellKey)) {
      seen.add(cellKey);
      columns.push({ key: cellKey, width, min: minWidth, max: maxWidth });
      keyOrder.push(cellKey);
    } else {
      const existing = columns.find((column) => column.key === cellKey);
      if (existing && width > existing.width) {
        existing.width = width;
      }
    }
  });
  const index = keyOrder.indexOf(key);
  if (index < 0) {
    return;
  }
  const startX = event.clientX;
  // 基准必须是「DOM 实测宽」：连接名等在宽屏会被填充逻辑加宽，偏好宽≠显示宽，
  // 用偏好宽当基准会让 +Δ 恰好打平填充差（用户实报「拖了没反应」）。
  const baseStart = columns[index].width;

  // 双 table（表头/表体/测量行）的 colgroup 按 cellIndex 一起改，否则表体不跟。
  const tables = (() => {
    const own = th.closest('table');
    const others = table ? Array.from(table.querySelectorAll<HTMLTableElement>('table')) : [];
    return (own ? [own, ...others] : others).filter(
      (candidate, i, list) => list.indexOf(candidate) === i,
    );
  })();
  const widthsByKey = (widths: number[]) => {
    const map: Record<string, number> = {};
    keyOrder.forEach((cellKey, i) => { map[cellKey] = widths[i]; });
    return map;
  };
  const writeWidths = (widths: number[]) => {
    const map = widthsByKey(widths);
    tables.forEach((candidate) => {
      const cols = candidate.querySelectorAll<HTMLTableColElement>('colgroup > col');
      allThs.forEach((cell) => {
        const cellKey = cell.getAttribute('data-resizable');
        const col = cols[cell.cellIndex];
        if (col && cellKey && map[cellKey] != null) {
          col.style.width = `${map[cellKey]}px`;
        }
      });
    });
  };

  let last = columns.map((column) => column.width);
  let moved = false;
  const onMouseMove = (move: MouseEvent) => {
    const requested = Math.min(maxWidth, Math.max(minWidth, baseStart + move.clientX - startX));
    const next = yieldResizeWidths(columns, index, requested).map((column) => Math.round(column.width));
    if (Math.abs(requested - baseStart) >= 0.5) {
      moved = true;
    }
    last = next;
    writeWidths(next);
  };
  const onMouseUp = () => {
    document.removeEventListener('mousemove', onMouseMove);
    document.removeEventListener('mouseup', onMouseUp);
    document.body.style.cursor = '';
    document.body.style.userSelect = '';
    // 提交**全列实测宽**：资源页有「宽屏等比收缩/填充」二次计算——只写变化列会让
    // 状态与所见 DOM 不一致，触发全表重分布（实测多列被拉成等宽 118px）。
    //
    // 不清拖拽期的内联 col 宽（2026-11-27 实测）：React 提交时把同一批 colgroup 宽
    // 写成内联样式，同步清空会连**刚提交的那份**一起擦掉——antd 测量行随后按内容
    // 宽上报，未操作列被拉成等宽（100/164/180/150/64 → 132×5，5 秒后仍不收敛）。
    // 内联值与提交值同源（writeWidths(last) ↔ onCommit(last)），交给 React 覆盖即可。
    if (moved) {
      onCommit(widthsByKey(last));
    }
  };
  document.addEventListener('mousemove', onMouseMove);
  document.addEventListener('mouseup', onMouseUp);
  document.body.style.cursor = 'col-resize';
  document.body.style.userSelect = 'none';
}
