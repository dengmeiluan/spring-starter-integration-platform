import { useEffect, useRef, useState } from 'react';

/**
 * 主列表「表体内滚」高度量测（2026-12-02 统一）。
 *
 * <p>背景：配置中心/连接/资源三张主列表都曾把表高交给整页滚动——数据一多，
 * 表头随页滚走，筛选与左栏也一起离开视口，用户没法「边看列头边定位一行」。
 * 连接/资源早已用自己的量测（`locatorTableScrollHeight`），配置中心与连接页
 * 一直缺这一段，本 hook 把「量可用高 → 交给引擎 scroll.y」收成一份。</p>
 *
 * <p>量法：表头底沿（无表头时表体顶沿）到视口底，扣掉页脚预留（分页/聚合条）。</p>
 *
 * @param enabled 数据为空时跳过（空态由 EmptyState 撑满，不需 scroll.y）。
 * @param reserve 视口底预留像素（分页条 + 留白）。默认 96。
 * @param minHeight 表体最小高，避免极小窗口把表压没。默认 220。
 */
const estimateInitialHeight = (minHeight: number, reserve: number, estimatedTop: number): number => {
  if (typeof window === 'undefined' || !Number.isFinite(window.innerHeight) || window.innerHeight <= 0) {
    return minHeight;
  }
  return Math.max(minHeight, Math.floor(window.innerHeight - estimatedTop - reserve));
};

export function useTableViewportHeight(options: {
  enabled: boolean;
  reserve?: number;
  minHeight?: number;
  estimatedTop?: number;
}): { panelRef: React.RefObject<HTMLDivElement | null>; scrollY: number } {
  const { enabled, reserve = 96, minHeight = 220, estimatedTop = 260 } = options;
  const panelRef = useRef<HTMLDivElement>(null);
  const [scrollY, setScrollY] = useState(() => estimateInitialHeight(minHeight, reserve, estimatedTop));

  useEffect(() => {
    const panel = panelRef.current;
    if (!panel || !enabled) {
      return;
    }
    let frame = 0;
    const update = () => {
      window.cancelAnimationFrame(frame);
      frame = window.requestAnimationFrame(() => {
        const head = panel.querySelector<HTMLElement>('.ant-table-thead');
        const body = panel.querySelector<HTMLElement>('.ant-table-body');
        const top = body
          ? body.getBoundingClientRect().top
          : head
            ? head.getBoundingClientRect().bottom
            : null;
        if (top === null) {
          return;
        }
        const next = Math.max(minHeight, Math.floor(window.innerHeight - top - reserve));
        // 4px 滞回：量高→setState→表体高变→RO 再触发，窗口临界带会互驱。
        setScrollY((current) => (Math.abs(current - next) < 4 ? current : next));
      });
    };
    update();
    const observer = new ResizeObserver(update);
    observer.observe(panel);
    window.addEventListener('resize', update);
    return () => {
      window.cancelAnimationFrame(frame);
      observer.disconnect();
      window.removeEventListener('resize', update);
    };
  }, [enabled, reserve, minHeight]);

  return { panelRef, scrollY };
}

export default useTableViewportHeight;
