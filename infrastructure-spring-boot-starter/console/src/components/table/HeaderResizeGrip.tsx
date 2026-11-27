import { useLayoutEffect, useRef, useState } from 'react';
import type { KeyboardEvent, MouseEvent } from 'react';
import { ColumnResizeHandle } from '../ColumnResizeHandle';

/**
 * antd 表头右缘可见手柄（2026-11-27）。
 *
 * antd 表此前靠 th 右缘 8px 隐式热区：冻结列的右缘被相邻滚动表头覆盖，坐标热区
 * 对冻结列不可达（实测「连接名」拖不动）；且与自定义网格表是两种交互语言。
 *
 * 本组件只做一件事——测量宿主 th 的实物宽喂给 `aria-valuenow`——其余 ARIA、文案、
 * 键盘与焦点语义全部委托 ColumnResizeHandle：全站六个可调表面真正同一组件。
 * 当前值在渲染后（React 提交完成）与键盘操作前各测一次，保证播报与所见一致。
 */
export interface HeaderResizeGripProps {
  /** 列名（进 aria-label，读屏知道在调哪列）。 */
  label: string;
  min: number;
  max: number;
  defaultWidth: number;
  onMouseDown: (event: MouseEvent<HTMLSpanElement>) => void;
  /** 键盘/双击的落点（宿主走「右侧让位」的偏好空间提交）。 */
  onNudge: (width: number) => void;
  onKeyDown: (event: KeyboardEvent<HTMLSpanElement>) => void;
}

export function HeaderResizeGrip({ label, min, max, defaultWidth, onMouseDown, onNudge, onKeyDown }: HeaderResizeGripProps) {
  const ref = useRef<HTMLSpanElement>(null);
  const [now, setNow] = useState<number>(defaultWidth);
  const measure = () => {
    const th = ref.current?.closest('th');
    const width = th ? Math.round(th.getBoundingClientRect().width) : 0;
    if (width > 0) {
      setNow(width);
    }
  };
  // 渲染后测一次 + 跟随 th 尺寸变化：宽屏填充/等比收缩在 React 提交后还会由布局
  // 回写列宽（实测 aria 值落后实物 33px），ResizeObserver 让播报与所见始终一致。
  useLayoutEffect(() => {
    measure();
    const th = ref.current?.closest('th');
    if (!th || typeof ResizeObserver === 'undefined') {
      return undefined;
    }
    const observer = new ResizeObserver(measure);
    observer.observe(th);
    return () => observer.disconnect();
  }, []);

  return (
    <ColumnResizeHandle
      nodeRef={ref}
      className="ant-col-resize-grip"
      label={label}
      width={now}
      min={min}
      max={max}
      defaultWidth={defaultWidth}
      onFocus={measure}
      onMouseDown={onMouseDown}
      onDoubleClick={() => onNudge(defaultWidth)}
      onKeyDown={(event) => {
        measure();
        onKeyDown(event);
      }}
    />
  );
}
