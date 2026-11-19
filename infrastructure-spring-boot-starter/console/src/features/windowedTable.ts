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
 * 注意方向：margin 越大阈值越小、滑移越频繁——上一版把这条理解反了。
 *
 * 2026-11-18 实验结论（margin 1 已试，**已回退**）：生产三次取样，
 * 40px/帧 p95 76→53.7ms 但长帧数 8→8 不变，80px/帧 6→8、141px/帧 4→5 反而略差
 * ——落在测量噪声内，不构成保留理由。真正的成本是整表重渲本身，
 * 微调阈值只是在挪动它的发生次数。**下一步应做结构性收敛**（把 renderWindow
 * 状态下沉到只包表格体的小组件，让滑移不重渲整页），而不是继续调这两个常数。 */
export const WINDOW_TABLE_SLIDE_MARGIN_ROWS = 3;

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

/* 2026-11-18：这里删掉了 `watchTableFillLastColumn`（DOM 观察器版列填充）。
   它在 71 轮就被 React 状态驱动的 `computeLastColumnFill` 取代，此后**零调用**，
   却还留着 MutationObserver + 每列 getBoundingClientRect 的实现——那是滚动帧里
   强制同步布局的经典写法，一旦有人看到它就「顺手接回去」，等于把卡顿重新引入。
   宽屏列填充请用下面的 computeLastColumnFill。 */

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

/**
 * 让渲染窗口**一定包含**某一行（2026-11-19）。
 *
 * <h3>为什么需要</h3>
 * 连接表格的窗口是**滚动驱动**的：键盘导航聚焦目标行后，滚动会让窗口重算并把该行移出范围，
 * 行节点随即被卸载，`document.activeElement` 退化成 `<body>`——键盘用户直接丢失位置。
 * 实测时间线：焦点在行上稳定到 207ms，264ms 时行数 16→14、焦点变 BODY。
 *
 * 修法：键盘导航时把目标行当作"锚点"，窗口计算后强制把它包含进来。
 * 抽成纯函数是为了能被单测钉住（窗口算法错误只会表现为"偶尔丢焦点"，很难人眼复现）。
 */
export function ensureWindowIncludes(
  view: WindowedRenderView,
  index: number,
  total: number,
): WindowedRenderView {
  if (total <= 0 || index < 0 || index >= total) {
    return view;
  }
  const start = Math.min(view.start, index);
  const end = Math.max(view.start + view.count, index + 1);
  return end - start <= view.count ? { start, count: view.count } : { start, count: end - start };
}