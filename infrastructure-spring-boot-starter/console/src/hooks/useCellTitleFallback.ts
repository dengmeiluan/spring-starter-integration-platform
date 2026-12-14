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
 * <p>做法：鼠标进入时只检查当前单元格。事件委托随虚拟行复用，不遍历整表，也不在滚动期间读取布局。</p>
 */
export function useCellTitleFallback(
  containerRef: RefObject<HTMLElement | null>,
  deps: unknown[],
  enabled = true,
): void {
  useEffect(() => {
    const root = containerRef.current;
    if (!root || !enabled) return;

    const inspectCell = (event: Event): void => {
      const target = event.target;
      if (!(target instanceof Element)) return;
      const cell = target.closest<HTMLTableCellElement>('.ant-table-tbody > tr > td');
      if (!cell || !root.contains(cell)) return;
      if (cell.hasAttribute('title') && !cell.hasAttribute('data-ellipsis-title')) return;
      if (cell.querySelector('[title]')) return;
      if (cell.scrollWidth > cell.clientWidth + 1) {
        const text = (cell.textContent ?? '').replace(/\s+/g, ' ').trim();
        if (text) {
          cell.setAttribute('title', text);
          cell.setAttribute('data-ellipsis-title', '1');
        }
      } else if (cell.hasAttribute('data-ellipsis-title')) {
        cell.removeAttribute('title');
        cell.removeAttribute('data-ellipsis-title');
      }
    };
    root.addEventListener('pointerover', inspectCell);
    root.addEventListener('mouseover', inspectCell);
    return () => {
      root.removeEventListener('pointerover', inspectCell);
      root.removeEventListener('mouseover', inspectCell);
      root.querySelectorAll('[data-ellipsis-title="1"]').forEach((cell) => {
        cell.removeAttribute('title');
        cell.removeAttribute('data-ellipsis-title');
      });
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [containerRef, enabled, ...deps]);
}
