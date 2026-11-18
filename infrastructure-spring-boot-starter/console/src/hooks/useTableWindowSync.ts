import { startTransition, useEffect, useRef } from 'react';
import type { Dispatch, RefObject, SetStateAction } from 'react';
import {
  calculateRenderWindow,
  renderWindowCovers,
  type WindowedRenderView,
} from '../features/windowedTable';

/**
 * 表格窗口化：滚动 → 渲染窗口同步（连接中心 / 资源中心共用）。
 *
 * <h3>为什么是 hook 而不是写在页面里</h3>
 * 连接页有 3620 行的硬预算（`connectionsPageContract`），而这段逻辑既有 ref 镜像、
 * 又有 rAF 合帧与事件清理——写在页面里等于让页面继续膨胀。按该守卫的纪律
 * 「净增先判断能否下沉」，落在这里；资源中心将来也能直接复用同一条路径。
 *
 * <h3>关键性能取舍（2026-11-18 实测）</h3>
 * 连接页滚动 120 帧的任务耗时 1942ms，其中**脚本 1263ms（92%）**、样式 70ms、布局 47ms；
 * 非窗口化的配置中心同样滚动只要 216ms（脚本 9ms）。成本几乎全在 JS。
 *
 * 上一版每一帧都排一个 `startTransition`，把「窗口还覆盖得住吗」的判断放在 updater
 * 内部让 React bail out——滚动时每帧仍要走一趟调度。这里把判断搬到 **React 之外**：
 * 覆盖得住就整帧零工作（不进 setState、不排 transition），只有真正需要滑移的那几帧
 * 才进入低优先级渲染。
 */
export function useTableWindowSync({
  regionRef,
  scrollerSelector,
  total,
  rowHeight,
  renderWindow,
  setRenderWindow,
}: {
  /** 页面用 useRef<HTMLDivElement>(null) 建 ref，React 19 下其类型是
   *  RefObject<HTMLDivElement | null>——这里必须接受可空，否则调用处报不可赋值。 */
  regionRef: RefObject<HTMLElement | null>;
  /** 滚动容器选择器（相对 regionRef 内部查询）。 */
  scrollerSelector: string;
  /** 总行数。 */
  total: number;
  /** 已校准的实测量行高。 */
  rowHeight: number;
  renderWindow: WindowedRenderView;
  setRenderWindow: Dispatch<SetStateAction<WindowedRenderView>>;
}): void {
  // 最近一次已提交的窗口：快路径必须在 React 之外读到它。
  const windowRef = useRef<WindowedRenderView>(renderWindow);
  useEffect(() => {
    windowRef.current = renderWindow;
  }, [renderWindow]);

  useEffect(() => {
    const region = regionRef.current;
    const scroller = region?.querySelector<HTMLElement>(scrollerSelector);
    if (!scroller || total === 0) {
      return;
    }
    let frame = 0;
    const sync = () => {
      window.cancelAnimationFrame(frame);
      frame = window.requestAnimationFrame(() => {
        if (renderWindowCovers(
          windowRef.current,
          scroller.scrollTop,
          scroller.clientHeight,
          rowHeight,
          total,
        )) {
          return;
        }
        const next = calculateRenderWindow(
          scroller.scrollTop, scroller.clientHeight, rowHeight, total);
        // 滑移渲染降为中优先级可中断：滚动手感不被新行挂载阻塞，过扫缓冲吸收延迟。
        startTransition(() => {
          setRenderWindow(() => next);
        });
      });
    };
    sync();
    scroller.addEventListener('scroll', sync, { passive: true });
    return () => {
      window.cancelAnimationFrame(frame);
      scroller.removeEventListener('scroll', sync);
    };
  }, [regionRef, scrollerSelector, total, rowHeight, setRenderWindow]);
}
