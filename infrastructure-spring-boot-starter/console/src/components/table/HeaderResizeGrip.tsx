import { useRef, useState } from 'react';
import type { KeyboardEvent, MouseEvent } from 'react';
import { ColumnResizeHandle } from '../ColumnResizeHandle';

/**
 * antd 表头右缘可见手柄（2026-11-27；2026-12-07 惰性测量去 ResizeObserver）。
 *
 * antd 表此前靠 th 右缘 8px 隐式热区：冻结列的右缘被相邻滚动表头覆盖，坐标热区
 * 对冻结列不可达（实测「连接名」拖不动）；且与自定义网格表是两种交互语言。
 *
 * 本组件只做一件事——在聚焦/键盘/按下时惰性测量宿主 th 的实物宽喂给 `aria-valuenow`——
 * 不再为每个 th 挂常驻 ResizeObserver，拖拽列宽/抽屉/窗口期间零 React 重渲染；
 * 其余 ARIA、文案、键盘与焦点语义全部委托 ColumnResizeHandle。
 */
export interface HeaderResizeGripProps {
  /** 列名（进 aria-label，读屏知道在调哪列）。 */
  label: string;
  min: number;
  max: number;
  defaultWidth: number;
  /** 可选当前宽（缺省回退 defaultWidth，聚焦/键盘时惰性实测 th 宽校准）。 */
  width?: number;
  onMouseDown: (event: MouseEvent<HTMLSpanElement>) => void;
  /** 键盘/双击的落点（宿主走「右侧让位」的偏好空间提交）。 */
  onNudge: (width: number) => void;
  onKeyDown: (event: KeyboardEvent<HTMLSpanElement>) => void;
}

export function HeaderResizeGrip({
  label,
  min,
  max,
  defaultWidth,
  width: propWidth,
  onMouseDown,
  onNudge,
  onKeyDown,
}: HeaderResizeGripProps) {
  const ref = useRef<HTMLSpanElement>(null);
  const baseWidth = propWidth ?? defaultWidth;
  const [measured, setMeasured] = useState<{ base: number; value: number } | null>(null);

  const readActualWidth = () => {
    const th = ref.current?.closest('th');
    return th ? Math.round(th.getBoundingClientRect().width) : 0;
  };

  const measure = () => {
    const actual = readActualWidth();
    if (actual > 0) {
      setMeasured((prev) => (prev && prev.base === baseWidth && prev.value === actual
        ? prev
        : { base: baseWidth, value: actual }));
    }
  };

  const now = measured && measured.base === baseWidth ? measured.value : baseWidth;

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
      onDoubleClick={() => {
        setMeasured(null);
        onNudge(defaultWidth);
      }}
      onKeyDown={(event) => {
        measure();
        onKeyDown(event);
      }}
    />
  );
}
