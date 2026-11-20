import React from 'react';
import { calculateCodeLineWindow } from './virtualizedLines';

/*
 * 超大配置（>STRUCTURED_LINE_LIMIT 行）的窗口化渲染容器（2026-11-20 W19）。
 *
 * <h3>为什么不是整块 <pre> 回退纯文本</h3>
 * 回退态把 512K 配置当一块 raw 文本渲染：检索/命中导航/键值分色全灭。窗口化后
 * 只渲染「视口 ±200 行」（CODE_WINDOW_OVERSCAN_LINES），窗口外以两个占位 div
 * 撑滚动条高度——与连接表格 windowedTable 同一手法，只是行渲染换成本域的
 * 结构化行（classifyConfigLine 分色照常）。
 *
 * <h3>性能范式（grep 仓内先例后对齐）</h3>
 * 滚动监听 = `addEventListener('scroll', sync, { passive: true })` + rAF 合帧
 * （cancelAnimationFrame → requestAnimationFrame），与 useTableWindowSync /
 * BackToTop / ResourceLocatorPage 三处既有先例同一写法；窗口未变时 setState
 * 返回 prev 引用让 React bail out，滚动帧零渲染工作。
 *
 * <h3>行高口径</h3>
 * 等宽字体行高一致，先按估算值渲染，mount 后 getBoundingClientRect 实测首行
 * 校准（字体令牌变化时估算会漂）。软换行/超长值展开会让个别行高于基准——
 * 占位高度按基准行高估算，误差体现为深滚后滚动条长度轻微伸缩（<2 行量级），
 * 对「跳到第 N 处命中」的定位精度无感。
 */
const ESTIMATED_ROW_HEIGHT = 22;

/**
 * 外部请求滚动到某一行（检索跳转）：line 为 0-based 行号；seq 每次自增——
 * 同一行号连按两次也要触发（否则 effect 依赖不变，第二次跳转静默失效）。
 */
export interface CodeScrollRequest {
  line: number;
  seq: number;
}

export default function VirtualizedCodeLines({
  lines,
  renderLine,
  scrollRef,
  scrollRequest,
}: {
  /** 已按 \n 切好的全部行（渲染窗口由本组件管理，调用方不做过滤）。 */
  lines: string[];
  /** 渲染单行（返回的元素必须带稳定 key——窗口化路径传原始行号）。 */
  renderLine: (line: string, lineNumber: number) => React.ReactNode;
  /** 滚动容器 ref（.config-center-content <pre> 自身，max-height + overflow-y:auto）。 */
  scrollRef: React.RefObject<HTMLElement | null>;
  /** 检索命中跳转请求；null 表示无待处理请求。 */
  scrollRequest: CodeScrollRequest | null;
}): React.JSX.Element {
  const [rowHeight, setRowHeight] = React.useState(ESTIMATED_ROW_HEIGHT);
  // 事件回调里要读「最新」行高：state 在闭包里会取旧值，镜像到 ref
  const rowHeightRef = React.useRef(ESTIMATED_ROW_HEIGHT);
  const [view, setView] = React.useState({ start: 0, count: 0 });

  // 滚动 → 窗口同步（passive + rAF 合帧；mount 时先同步一次建立初始窗口）
  React.useEffect(() => {
    const scroller = scrollRef.current;
    if (!scroller || lines.length === 0) {
      return;
    }
    let frame = 0;
    const sync = () => {
      window.cancelAnimationFrame(frame);
      frame = window.requestAnimationFrame(() => {
        const next = calculateCodeLineWindow(
          scroller.scrollTop,
          scroller.clientHeight,
          rowHeightRef.current,
          lines.length,
        );
        setView((prev) => (prev.start === next.start && prev.count === next.count ? prev : next));
      });
    };
    sync();
    scroller.addEventListener('scroll', sync, { passive: true });
    return () => {
      window.cancelAnimationFrame(frame);
      scroller.removeEventListener('scroll', sync);
    };
  }, [scrollRef, lines.length]);

  // mount / 换内容后实测首行高度校准（rAF 内读，避免挂载帧强制同步布局）
  React.useEffect(() => {
    const scroller = scrollRef.current;
    if (!scroller) {
      return;
    }
    const frame = window.requestAnimationFrame(() => {
      const first = scroller.querySelector<HTMLElement>('.cc-line');
      if (!first) {
        return;
      }
      const measured = first.getBoundingClientRect().height;
      if (measured > 0 && Math.abs(measured - rowHeightRef.current) > 0.5) {
        rowHeightRef.current = measured;
        setRowHeight(measured);
      }
    });
    return () => window.cancelAnimationFrame(frame);
  }, [scrollRef, lines.length]);

  // 检索跳转：把目标行滚到视口中部；scroll 事件随后驱动窗口滑移覆盖目标行
  React.useEffect(() => {
    if (!scrollRequest) {
      return;
    }
    const scroller = scrollRef.current;
    if (!scroller) {
      return;
    }
    const target = Math.max(0, Math.min(scrollRequest.line, lines.length - 1));
    const wanted = target * rowHeightRef.current - scroller.clientHeight / 2;
    scroller.scrollTop = Math.max(0, wanted);
  }, [scrollRequest, scrollRef, lines.length]);

  const startPad = view.start * rowHeight;
  const endPad = Math.max(lines.length - view.start - view.count, 0) * rowHeight;
  return (
    <>
      {startPad > 0 ? <div aria-hidden="true" style={{ height: startPad }} /> : null}
      {lines.slice(view.start, view.start + view.count).map((line, offset) => (
        renderLine(line, view.start + offset)
      ))}
      {endPad > 0 ? <div aria-hidden="true" style={{ height: endPad }} /> : null}
    </>
  );
}
