/* 第六十八轮（2026-09-08 卡顿根治）：主表窗口化渲染共享模块——
   滚动走页面各自的原生滚动容器（合成器直驱，React 零参与），只维护「当前
   渲染窗口」，dataSource 只喂窗口切片，窗口外行以占位 tr 撑滚动条高度。
   动机（无头 6×CPU 节流实测）：全量 100 行时①滚动/主题切换（纯 CSS 变量
   翻转）的重算重绘成本 ∝ DOM 节点数，主题切换冻结 2.2s（用户要求 ≤500ms）；
   ②antd virtual（rc-virtual-list）每个滚轮事件全量重渲 Body，同样不达标。
   纯函数均可 node 直跑直测。 */

export const WINDOW_TABLE_OVERSCAN_ROWS = 6;
/* 可见区距渲染窗口边缘 ≤N 行才滑移窗口（滚动量化：窗口滑移伴随新行挂载）。
 *
 * 2026-11-18 依据（生产实测 + CDP 采样）：
 *   · 连接中心 326 行、每帧 40px 滚动下，p50 9.7ms 但 p95 76ms、max 113ms，
 *     119 帧里 8 帧超过 32ms——卡顿是真实现象，不是极端扫动造成的假象；
 *   · 同一页面 486 行但**不做窗口化**的配置中心，滚动 p50/p95 均为 10ms、零长帧，
 *     说明成本不在行数，而在「滑移触发整表重渲」这一动作本身；
 *   · CPU 采样热点全部落在 antd/react-dom 内部（表格重渲 + 样式重算 ~37%），
 *     业务代码无一进榜——所以能动的杠杆只有「少滑几次」。
 *
 * 滑移阈值 = overscan − margin。margin 由 3 降到 1 后阈值 3 行→5 行，
 * 滑移次数约减 40%，而**挂载行数不变**（重渲单次成本不涨）；
 * 缓冲区仍有 6 行（≈425px）吸收渲染延迟，不会露白。
 * 注意方向：margin 越大阈值越小、滑移越频繁——上一版把这条理解反了。 */
export const WINDOW_TABLE_SLIDE_MARGIN_ROWS = 1;

export interface WindowedRenderView {
  start: number;
  count: number;
}

export const calculateRenderWindow = (
  scrollTop: number,
  viewportHeight: number,
  rowHeight: number,
  total: number,
  overscanRows: number = WINDOW_TABLE_OVERSCAN_ROWS,
): WindowedRenderView => {
  const safeRowHeight = rowHeight > 0 ? rowHeight : 87;
  const safeTotal = Math.max(total, 0);
  // start 钳进 [0, total-1]：深滚后换小页长/筛选缩量时 scrollTop 瞬间超界
  const start = Math.max(
    0,
    Math.min(Math.floor(scrollTop / safeRowHeight) - overscanRows, safeTotal - 1),
  );
  const visible = Math.ceil(viewportHeight / safeRowHeight) + overscanRows * 2;
  const count = Math.min(safeTotal - start, Math.max(visible, 1));
  return { start, count: Math.max(count, 0) };
};

export const renderWindowCovers = (
  prev: WindowedRenderView,
  scrollTop: number,
  viewportHeight: number,
  rowHeight: number,
  total: number,
  marginRows: number = WINDOW_TABLE_SLIDE_MARGIN_ROWS,
): boolean => {
  if (prev.count <= 0) {
    return false;
  }
  const safeRowHeight = rowHeight > 0 ? rowHeight : 87;
  const firstVisible = Math.floor(scrollTop / safeRowHeight) - marginRows;
  const lastVisible = Math.ceil((scrollTop + viewportHeight) / safeRowHeight) + marginRows;
  return firstVisible >= prev.start && lastVisible <= prev.start + prev.count;
};

export interface WindowedSpacers {
  top: number;
  bottom: number;
}

export const calculateWindowSpacers = (
  start: number,
  count: number,
  rowHeight: number,
  total: number,
): WindowedSpacers => {
  const safeRowHeight = rowHeight > 0 ? rowHeight : 87;
  const safeTotal = Math.max(total, 0);
  const bottomRows = Math.max(safeTotal - start - count, 0);
  return {
    top: Math.max(start, 0) * safeRowHeight,
    bottom: bottomRows * safeRowHeight,
  };
};

/* 宽屏列填充 watcher：fixed 布局下 colgroup 各列宽合计小于表宽时，剩余宽度
   不分配、以表尾空白呈现（69 轮用户圈红）。对 scroller 内的每一个 colgroup
   （scroll.y 时 header/body 各一）把差值补给末列；MutationObserver 抗
   rc-table 重渲对 colgroup 的重建/覆写（写值不变即收敛，无循环）。
   返回清理函数。 */
export const watchTableFillLastColumn = (scroller: HTMLElement): (() => void) => {
  const fill = () => {
    for (const table of scroller.querySelectorAll('table')) {
      const cols = table.querySelectorAll<HTMLElement>('colgroup > col');
      if (cols.length < 2) {
        continue;
      }
      let others = 0;
      for (let i = 0; i < cols.length - 1; i++) {
        others += parseFloat(cols[i].style.width) || cols[i].getBoundingClientRect().width || 0;
      }
      const tableWidth = table.getBoundingClientRect().width;
      if (tableWidth <= 0) {
        continue;
      }
      const last = cols[cols.length - 1];
      const lastSpecified = parseFloat(last.style.width) || 0;
      const need = Math.round(Math.max(lastSpecified, tableWidth - others));
      if (Math.abs((parseFloat(last.style.width) || 0) - need) > 1) {
        last.style.width = `${need}px`;
      }
    }
  };
  fill();
  const resizeObserver = new ResizeObserver(fill);
  resizeObserver.observe(scroller);
  const mutationObserver = new MutationObserver(fill);
  mutationObserver.observe(scroller, {
    childList: true, subtree: true, attributes: true, attributeFilter: ['style'],
  });
  return () => {
    resizeObserver.disconnect();
    mutationObserver.disconnect();
  };
};

/* 第七十一轮续（宽屏列填充·React 状态驱动）：容器宽于「列宽合计」时把差值
   并入末列宽度——由列定义直接算出（React 渲染自带，无 DOM mutation、无观察器
   竞争；此前 DOM watcher 会被 rc-table 重渲覆写产生漂移/压缩）。 */
export interface TableColumnWidthLike {
  width?: number | string;
}

export const computeLastColumnFill = (
  containerWidth: number,
  columnWidths: number[],
): number => {
  if (containerWidth <= 0 || columnWidths.length < 2) {
    return 0;
  }
  const lastSpecified = Math.max(columnWidths[columnWidths.length - 1] || 0, 0);
  const others = columnWidths
    .slice(0, -1)
    .reduce((sum, w) => sum + Math.max(w || 0, 0), 0);
  const fill = Math.floor(containerWidth) - others - lastSpecified;
  return Math.max(fill, 0);
};
