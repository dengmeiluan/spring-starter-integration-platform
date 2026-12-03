import { useEffect } from 'react';
import type { RefObject } from 'react';

/**
 * 被省略单元格的悬停全文兜底（2026-12-02）。
 *
 * <p>统一引擎把数据格统一成「单行 + 省略号」（见 polish.css 单元格文本策略）。
 * 省略本身没问题——但前提是**被省略的内容可被查看**。实测：pipeline 43 个被截
 * 单元格只有 1 个带 title、连接表 66 个里 44 个没有。用户看到的是残句，不得不用
 * 开发者工具才看到全文。</p>
 *
 * <p>做法：只在单元格**真的溢出**时补 `title`，宿主自带的 title 一律不覆盖；
 * 无溢出就移除自己写的 title。重算挂在容器 ResizeObserver、窗口 resize 与行集合
 * 变化上（虚拟滚动换行）——全部惰性，不溢出就不写属性。</p>
 */
export function useCellTitleFallback(
  containerRef: RefObject<HTMLElement | null>,
  deps: unknown[],
  enabled = true,
): void {
  useEffect(() => {
    const root = containerRef.current;
    if (!root || !enabled) return;

    const apply = (): void => {
      const cells = root.querySelectorAll<HTMLTableCellElement>('.ant-table-tbody > tr > td');
      cells.forEach((cell) => {
        // 宿主/子孙已给 title：语义更准，不覆盖，也不参与回收。
        if (cell.hasAttribute('title') && !cell.hasAttribute('data-ellipsis-title')) return;
        if (cell.querySelector('[title]')) return;
        const overflowing = cell.scrollWidth > cell.clientWidth + 1;
        if (overflowing) {
          const text = (cell.textContent ?? '').replace(/\s+/g, ' ').trim();
          if (text) {
            cell.setAttribute('title', text);
            cell.setAttribute('data-ellipsis-title', '1');
          }
        } else if (cell.hasAttribute('data-ellipsis-title')) {
          cell.removeAttribute('title');
          cell.removeAttribute('data-ellipsis-title');
        }
      });
    };

    let frame = 0;
    const schedule = (): void => {
      window.cancelAnimationFrame(frame);
      frame = window.requestAnimationFrame(apply);
    };

    schedule();
    const observer = new ResizeObserver(schedule);
    observer.observe(root);
    window.addEventListener('resize', schedule);
    /* 窗口化表（连接/资源）滚动换行后 DOM 行整批替换，ResizeObserver 不会触发。
       捕获阶段监听滚动（scroll 不冒泡），节流到一帧——只为补刚进视口的行。 */
    document.addEventListener('scroll', schedule, true);
    return () => {
      window.cancelAnimationFrame(frame);
      observer.disconnect();
      window.removeEventListener('resize', schedule);
      document.removeEventListener('scroll', schedule, true);
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [containerRef, enabled, ...deps]);
}
