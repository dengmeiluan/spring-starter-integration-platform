import type { MouseEvent as ReactMouseEvent } from 'react';

/**
 * 统一表头列宽拖拽引擎（2026-12-08 丝滑 1:1 独立调宽重构）。
 *
 * <h3>设计原则</h3>
 * <ul>
 *   <li><b>1:1 独立列宽（Excel / 飞书多维表格 / Notion / AG Grid 口径）</b>：
 *       只改变当前被拖列自身宽度并同步更新表总宽，左侧列纹丝不动、右侧邻列不被挤成 40px 残片、
 *       不会撞上右邻下限的「隐形墙」，末列同样自由拉宽/收窄；超出视口时自然启用横滚。</li>
 *   <li><b>零抖动与 60/120fps 跟手</b>：
 *       按下瞬间锁定全部直属 colgroup 与表总宽（首帧零跳变），拖拽期仅更新被拖列 1–2 个
 *       <code>&lt;col&gt;</code>、表总宽及 GPU 合成的贯通参考线/像素胶囊（<code>translate3d</code>），
 *       同时在表格层屏蔽 hover 过渡与 Tooltip 弹出，彻底消除拖拽卡顿与抖动。</li>
 *   <li><b>永不误触排序 + Esc 取消 + 失焦兜底</b>：
 *       在 <code>mouseup</code>（且发生位移）瞬间挂一次性捕获期 click 吞噬器，无论拖拽耗时
 *       100ms 还是 10s 都绝不误触列排序；按 <code>Escape</code> 原样回滚 DOM；切窗/出 iframe
 *       触发 <code>blur</code> 自动安全收尾，绝不卡死光标。</li>
 * </ul>
 */
export interface TableColumnResizeOptions {
  event: ReactMouseEvent<HTMLElement>;
  key: string;
  baseWidth: number;
  minWidth?: number;
  maxWidth?: number;
  /** 提交：全表当前渲染宽 map（含被拖列新宽，宿主一次落偏好，松手零回弹）。 */
  onCommit: (widths: Record<string, number>) => void;
}

interface SavedColStyle {
  col: HTMLTableColElement;
  width: string;
}

interface SavedTableStyle {
  table: HTMLTableElement;
  width: string;
  minWidth: string;
  tableLayout: string;
}

interface SavedFixedCell {
  el: HTMLElement;
  initialLeft: number;
  prevLeft: string;
}

function collectDirectTables(antTable: HTMLElement | null, ownTable: HTMLTableElement | null): HTMLTableElement[] {
  const result: HTMLTableElement[] = [];
  const push = (candidate: HTMLTableElement | null) => {
    if (candidate && !result.includes(candidate)) {
      result.push(candidate);
    }
  };
  push(ownTable);
  if (antTable) {
    const selectors = [
      ':scope > .ant-table-container > .ant-table-header > table',
      ':scope > .ant-table-container > .ant-table-body > table',
      ':scope > .ant-table-container > .ant-table-content > table',
      ':scope > .ant-table-sticky-holder > table',
    ];
    for (const selector of selectors) {
      antTable.querySelectorAll<HTMLTableElement>(selector).forEach((candidate) => push(candidate));
    }
  }
  return result;
}

function createResizeOverlay(tableHost: HTMLElement, thRect: DOMRect, initialGuideX: number, initialWidth: number) {
  const hostRect = tableHost.getBoundingClientRect();
  const top = Math.max(0, Math.round(hostRect.top));
  const bottom = Math.min(window.innerHeight, Math.round(hostRect.bottom));
  const height = Math.max(thRect.height, bottom - top);

  const guide = document.createElement('div');
  guide.className = 'infra-col-resize-guide';
  guide.setAttribute('aria-hidden', 'true');
  guide.style.top = `${top}px`;
  guide.style.height = `${height}px`;

  const pill = document.createElement('div');
  pill.className = 'infra-col-resize-pill';
  pill.setAttribute('aria-hidden', 'true');
  const pillTop = thRect.top >= 34 ? Math.round(thRect.top - 4) : Math.round(thRect.bottom + 28);
  pill.style.top = `${pillTop}px`;

  document.body.appendChild(guide);
  document.body.appendChild(pill);

  const update = (guideX: number, width: number, atLimit: boolean) => {
    const clampedGuideX = Math.max(hostRect.left, Math.min(window.innerWidth - 2, guideX - 1));
    guide.style.transform = `translate3d(${Math.round(clampedGuideX)}px, 0, 0)`;
    const pillX = Math.max(36, Math.min(window.innerWidth - 44, clampedGuideX + 1));
    pill.style.transform = `translate3d(${Math.round(pillX)}px, -100%, 0) translateX(-50%)`;
    pill.textContent = `${width} px`;
    guide.classList.toggle('is-at-limit', atLimit);
    pill.classList.toggle('is-at-limit', atLimit);
  };

  update(initialGuideX, initialWidth, false);

  return {
    update,
    destroy: () => {
      guide.remove();
      pill.remove();
    },
  };
}

function suppressNextClickOnce(): void {
  let cleaned = false;
  const swallow = (click: MouseEvent) => {
    click.preventDefault();
    click.stopPropagation();
    cleanup();
  };
  const cleanup = () => {
    if (cleaned) return;
    cleaned = true;
    window.removeEventListener('click', swallow, true);
  };
  window.addEventListener('click', swallow, true);
  window.setTimeout(cleanup, 120);
}

/** 手势起点：th + 指针按下时的 clientX（整格拖拽越过阈值后立即应用当前 clientX，零卡顿）。 */
function startColumnResize(
  th: HTMLTableCellElement,
  key: string,
  startX: number,
  minWidth: number,
  maxWidth: number,
  onCommit: (widths: Record<string, number>) => void,
  initialMoveX?: number,
): void {
  const headerRow = th.parentElement as HTMLTableRowElement | null;
  if (!headerRow) {
    return;
  }
  const antTable = th.closest('.ant-table') as HTMLElement | null;
  const consoleTable = th.closest('.console-table') as HTMLElement | null;
  const ownTable = th.closest('table') as HTMLTableElement | null;

  const headerCells = Array.from(headerRow.children).filter(
    (el): el is HTMLTableCellElement => el.tagName === 'TH' && !el.classList.contains('ant-table-cell-scrollbar'),
  );
  const targetSlot = headerCells.indexOf(th);
  if (targetSlot < 0) {
    return;
  }

  const initialWidths = headerCells.map((cell) => Math.max(1, Math.round(cell.getBoundingClientRect().width)));
  const baseStart = initialWidths[targetSlot];
  const initialTableWidth = initialWidths.reduce((sum, width) => sum + width, 0);
  const thRect = th.getBoundingClientRect();
  const initialRight = thRect.right;
  const isFixedLeft = th.classList.contains('ant-table-cell-fix-left');
  const scroller = antTable?.querySelector<HTMLElement>(':scope > .ant-table-container > .ant-table-body, :scope > .ant-table-container > .ant-table-content') ?? null;
  const initialScrollLeft = scroller?.scrollLeft ?? 0;
  const scrollerClientWidth = scroller?.clientWidth ?? 0;

  const tables = collectDirectTables(antTable, ownTable);
  const savedTables: SavedTableStyle[] = [];
  const savedCols: SavedColStyle[] = [];
  const targetCols: HTMLTableColElement[] = [];

  tables.forEach((candidate) => {
    savedTables.push({
      table: candidate,
      width: candidate.style.width,
      minWidth: candidate.style.minWidth,
      tableLayout: candidate.style.tableLayout,
    });
    const cols = candidate.querySelectorAll<HTMLTableColElement>(':scope > colgroup > col');
    headerCells.forEach((cell, slotIdx) => {
      const col = cols[cell.cellIndex];
      if (!col) return;
      savedCols.push({ col, width: col.style.width });
      col.style.width = `${initialWidths[slotIdx]}px`;
      if (slotIdx === targetSlot) {
        targetCols.push(col);
      }
    });
    candidate.style.tableLayout = 'fixed';
    candidate.style.width = `${initialTableWidth}px`;
    candidate.style.minWidth = '0px';
  });

  // 冻结列（多列冻结 freezeN>=2）：拖动左侧冻结列时同步推移右侧其余冻结列 left，拖拽期零重叠
  const savedFixedCells: SavedFixedCell[] = [];
  if (th.classList.contains('ant-table-cell-fix-left') && antTable) {
    const followingFixedIndexes = new Set<number>();
    for (let i = targetSlot + 1; i < headerCells.length; i += 1) {
      if (headerCells[i].classList.contains('ant-table-cell-fix-left')) {
        followingFixedIndexes.add(headerCells[i].cellIndex);
      }
    }
    if (followingFixedIndexes.size > 0) {
      tables.forEach((candidate) => {
        candidate.querySelectorAll<HTMLElement>(':scope > thead > tr > th.ant-table-cell-fix-left, :scope > tbody > tr > td.ant-table-cell-fix-left')
          .forEach((el) => {
            const cellEl = el as HTMLTableCellElement;
            if (!followingFixedIndexes.has(cellEl.cellIndex)) return;
            const parsed = Number.parseFloat(getComputedStyle(el).left);
            if (Number.isFinite(parsed)) {
              savedFixedCells.push({ el, initialLeft: parsed, prevLeft: el.style.left });
            }
          });
      });
    }
  }

  const grip = th.querySelector<HTMLElement>('.ant-col-resize-grip');
  const overlayHost = antTable?.querySelector<HTMLElement>(':scope > .ant-table-container')
    ?? antTable
    ?? consoleTable
    ?? ownTable
    ?? th;
  const overlay = createResizeOverlay(overlayHost, thRect, initialRight, baseStart);

  grip?.classList.add('is-resizing-grip');
  th.classList.add('is-col-resizing-col');
  consoleTable?.classList.add('is-col-resizing');
  document.body.classList.add('infra-col-resizing');
  document.body.style.cursor = 'col-resize';
  document.body.style.userSelect = 'none';

  let currentWidth = baseStart;
  let moved = false;
  let finished = false;
  let rafId: number | null = null;
  let pendingClientX: number | null = null;

  const applyAt = (clientX: number) => {
    const raw = baseStart + (clientX - startX);
    const nextWidth = Math.round(Math.min(maxWidth, Math.max(minWidth, raw)));
    const atLimit = raw <= minWidth || raw >= maxWidth;
    if (Math.abs(clientX - startX) >= 1 || nextWidth !== baseStart) {
      moved = true;
    }
    const delta = nextWidth - baseStart;
    if (nextWidth !== currentWidth) {
      currentWidth = nextWidth;
      if (targetCols.length > 0) {
        for (let i = 0; i < targetCols.length; i += 1) {
          targetCols[i].style.width = `${nextWidth}px`;
        }
      } else {
        th.style.width = `${nextWidth}px`;
      }
      const nextTableWidth = initialTableWidth + delta;
      for (let i = 0; i < tables.length; i += 1) {
        tables[i].style.width = `${nextTableWidth}px`;
        tables[i].style.minWidth = '0px';
      }
      for (let i = 0; i < savedFixedCells.length; i += 1) {
        savedFixedCells[i].el.style.left = `${savedFixedCells[i].initialLeft + delta}px`;
      }
    }
    const nextTableWidth = initialTableWidth + delta;
    const clampedScrollLeft = scroller && scrollerClientWidth > 0
      ? Math.min(initialScrollLeft, Math.max(0, nextTableWidth - scrollerClientWidth))
      : initialScrollLeft;
    const scrollShift = isFixedLeft ? 0 : (initialScrollLeft - clampedScrollLeft);
    overlay.update(initialRight + delta + scrollShift, currentWidth, atLimit);
  };

  const restoreDom = () => {
    savedCols.forEach(({ col, width }) => { col.style.width = width; });
    savedTables.forEach(({ table, width, minWidth: prevMin, tableLayout }) => {
      table.style.width = width;
      table.style.minWidth = prevMin;
      table.style.tableLayout = tableLayout;
    });
    savedFixedCells.forEach(({ el, prevLeft }) => { el.style.left = prevLeft; });
    if (targetCols.length === 0) {
      th.style.width = '';
    }
  };

  const cleanup = () => {
    if (rafId !== null && typeof cancelAnimationFrame === 'function') {
      cancelAnimationFrame(rafId);
      rafId = null;
    }
    window.removeEventListener('mousemove', onMouseMove, true);
    window.removeEventListener('mouseup', onMouseUp, true);
    window.removeEventListener('keydown', onKeyDown, true);
    window.removeEventListener('blur', onBlur);
    overlay.destroy();
    grip?.classList.remove('is-resizing-grip');
    th.classList.remove('is-col-resizing-col');
    consoleTable?.classList.remove('is-col-resizing');
    document.body.classList.remove('infra-col-resizing');
    document.body.style.cursor = '';
    document.body.style.userSelect = '';
  };

  const finish = (commit: boolean, finalClientX?: number) => {
    if (finished) return;
    finished = true;
    if (commit) {
      if (pendingClientX !== null) {
        const x = pendingClientX;
        pendingClientX = null;
        applyAt(x);
      } else if (moved && finalClientX !== undefined) {
        applyAt(finalClientX);
      }
    }
    cleanup();
    if (!commit) {
      restoreDom();
      return;
    }
    if (moved) {
      // 松手瞬间才安装一次性捕获期 click 吞噬器：无论拖拽耗时多久都绝不误触列排序
      suppressNextClickOnce();
      const committed: Record<string, number> = {};
      headerCells.forEach((cell, slotIdx) => {
        const cellKey = cell.getAttribute('data-resizable');
        if (cellKey) {
          committed[cellKey] = slotIdx === targetSlot ? currentWidth : initialWidths[slotIdx];
        }
      });
      committed[key] = currentWidth;
      onCommit(committed);
    } else {
      restoreDom();
    }
  };

  const onMouseMove = (move: MouseEvent) => {
    pendingClientX = move.clientX;
    if (rafId !== null) {
      return;
    }
    if (typeof requestAnimationFrame === 'function') {
      rafId = requestAnimationFrame(() => {
        rafId = null;
        if (pendingClientX !== null && !finished) {
          const x = pendingClientX;
          pendingClientX = null;
          applyAt(x);
        }
      });
    } else {
      const x = pendingClientX;
      pendingClientX = null;
      applyAt(x);
    }
  };

  const onMouseUp = (up: MouseEvent) => {
    finish(true, up.clientX);
  };

  const onKeyDown = (ev: KeyboardEvent) => {
    if (ev.key === 'Escape') {
      ev.preventDefault();
      ev.stopPropagation();
      finish(false);
    }
  };

  const onBlur = () => {
    finish(moved);
  };

  window.addEventListener('mousemove', onMouseMove, true);
  window.addEventListener('mouseup', onMouseUp, true);
  window.addEventListener('keydown', onKeyDown, true);
  window.addEventListener('blur', onBlur);

  if (initialMoveX !== undefined) {
    applyAt(initialMoveX);
  }
}

export function beginTableColumnResize({
  event,
  key,
  baseWidth: _baseWidth = 0,
  minWidth = 48,
  maxWidth = 1200,
  onCommit,
}: TableColumnResizeOptions): void {
  if (event.button !== 0) {
    return;
  }
  const origin = event.currentTarget as HTMLElement;
  const fromGrip = origin.closest('.ant-col-resize-grip') !== null;
  const th = (fromGrip ? origin.closest('th') : origin) as HTMLTableCellElement | null;
  if (!th) {
    return;
  }
  const rect = th.getBoundingClientRect();
  if (!fromGrip && event.clientX < rect.right - 8) {
    beginHeaderDragResize({ event, key, minWidth, maxWidth, onCommit });
    return;
  }
  event.preventDefault();
  event.stopPropagation();
  startColumnResize(th, key, event.clientX, minWidth, maxWidth, onCommit);
}

export interface HeaderDragResizeOptions extends Omit<TableColumnResizeOptions, 'baseWidth'> {
  /** 升级为 resize 的水平位移阈值（px）：提高到 8px，防止正常点按排序时轻微手抖误入拖拽。 */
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
 * 表头整格横向拖拽兜底：未越过 8px 水平阈值不拦点击排序；越过阈值即刻无缝升级为
 * 1:1 实时拖拽并自动吞掉松手后的合成 click。
 */
export function beginHeaderDragResize({
  event,
  key,
  minWidth = 48,
  maxWidth = 1200,
  onCommit,
  threshold = 8,
  ignoreSelector,
}: HeaderDragResizeOptions): void {
  if (event.button !== 0 || event.defaultPrevented) {
    return;
  }
  const th = (event.currentTarget as HTMLElement).closest('th') as HTMLTableCellElement | null;
  if (!th) {
    return;
  }
  const target = event.target as HTMLElement;
  const hitInteractive = target.closest(INTERACTIVE_HEADER_SELECTOR.replace(', .ant-col-resize-grip', ''));
  if ((hitInteractive && hitInteractive !== th)
    || (ignoreSelector && target.closest(ignoreSelector))) {
    return;
  }
  const startX = event.clientX;
  const startY = event.clientY;
  let started = false;
  const cleanupPending = () => {
    window.removeEventListener('mousemove', onPendingMove, true);
    window.removeEventListener('mouseup', onPendingUp, true);
    window.removeEventListener('blur', onPendingUp);
  };
  const onPendingMove = (move: MouseEvent) => {
    if (started) {
      return;
    }
    const dx = move.clientX - startX;
    const dy = move.clientY - startY;
    if (Math.abs(dx) < threshold || Math.abs(dx) <= Math.abs(dy) * 1.5) {
      return;
    }
    started = true;
    cleanupPending();
    startColumnResize(th, key, startX, minWidth, maxWidth, onCommit, move.clientX);
  };
  const onPendingUp = () => {
    cleanupPending();
  };
  window.addEventListener('mousemove', onPendingMove, true);
  window.addEventListener('mouseup', onPendingUp, true);
  window.addEventListener('blur', onPendingUp);
}
