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
 *
 * 2026-12-01 新增 `beginHeaderDragResize`：整格拖拽。此前只有「右缘 8px 热区 + 标题尾
 * 10px 手柄」能拖，用户在表头文字上横向拖 → 浏览器进入选字（截图实报橙色选区），
 * 被当成「表格拖不动」。整格拖拽在移动超过阈值后才升级为 resize，未移动的点击仍
 * 归排序；拖动结束后吞掉一次 click，避免「拖完又触发排序」。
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

/** 手势起点：th + 指针按下时的 clientX（整格拖拽越过阈值后仍以按下点为基准）。 */
function startColumnResize(
  th: HTMLTableCellElement,
  key: string,
  startX: number,
  minWidth: number,
  maxWidth: number,
  onCommit: (widths: Record<string, number>) => void,
): void {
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
    // 2026-12-01：表头文字区按下不再「什么都不发生」——改走整格拖拽（越过阈值才升级，
    // 点击照常排序）。此前这里直接 return，配合浏览器默认选字就是「拖表头只选中文字」。
    beginHeaderDragResize({ event, key, minWidth, maxWidth, onCommit });
    return;
  }
  event.preventDefault();
  event.stopPropagation();
  startColumnResize(th, key, event.clientX, minWidth, maxWidth, onCommit);
}

export interface HeaderDragResizeOptions extends Omit<TableColumnResizeOptions, 'baseWidth'> {
  /** 升级为 resize 的水平位移阈值（px）。 */
  threshold?: number;
  /** 额外排除的选择器（表头内的菜单/漏斗钮等）。 */
  ignoreSelector?: string;
}

const INTERACTIVE_HEADER_SELECTOR = [
  'button',
  'a',
  'input',
  'textarea',
  'select',
  '[role="button"]',
  '[role="separator"]',
  '.ant-col-resize-grip',
  '.ant-table-filter-trigger',
  '.ant-dropdown-trigger',
  '.ant-table-column-sorter',
].join(', ');

/**
 * 整格拖拽（2026-12-01 统一表头手势）。
 *
 * 表头文字本身可排序（点击），横向拖动则调宽——与用户对「表头」的两种直觉一致；
 * 阈值后升级，未越过阈值不拦点击。拖动完成会吞掉一次 click，防止 resize 又触发排序。
 */
export function beginHeaderDragResize({
  event,
  key,
  minWidth = 40,
  maxWidth = 1200,
  onCommit,
  threshold = 4,
  ignoreSelector,
}: HeaderDragResizeOptions): void {
  if (event.button !== 0 || event.defaultPrevented) {
    return;
  }
  const th = (event.currentTarget as HTMLElement).closest('th') as HTMLTableCellElement | null;
  if (!th) {
    return;
  }
  // 第二次进入（beginTableColumnResize 已判定非右缘后转来）时 currentTarget 就是 th：
  // 此时事件目标可能是标题文字，仍按整格处理，但按钮/手柄等交互元素继续放行。
  // 手柄内部已由 beginTableColumnResize 接管（右缘判定），这里只拒绝真正的表头交互件。
  const target = event.target as HTMLElement;
  if (target.closest(INTERACTIVE_HEADER_SELECTOR.replace(', .ant-col-resize-grip', ''))
    || (ignoreSelector && target.closest(ignoreSelector))) {
    return;
  }
  const startX = event.clientX;
  const startY = event.clientY;
  let started = false;
  const cleanupPending = () => {
    document.removeEventListener('mousemove', onPendingMove);
    document.removeEventListener('mouseup', onPendingUp);
  };
  const swallowClick = (click: MouseEvent) => {
    click.preventDefault();
    click.stopPropagation();
  };
  const onPendingMove = (move: MouseEvent) => {
    if (started) {
      return;
    }
    const dx = move.clientX - startX;
    const dy = move.clientY - startY;
    if (Math.abs(dx) < threshold || Math.abs(dx) <= Math.abs(dy)) {
      return;
    }
    started = true;
    cleanupPending();
    // 拖动后 mouseup 仍会合成 click（排序按钮在 th 内）——一次性吞掉。
    document.addEventListener('click', swallowClick, true);
    window.setTimeout(() => document.removeEventListener('click', swallowClick, true), 240);
    startColumnResize(th, key, startX, minWidth, maxWidth, onCommit);
  };
  const onPendingUp = () => {
    cleanupPending();
  };
  document.addEventListener('mousemove', onPendingMove);
  document.addEventListener('mouseup', onPendingUp);
}
