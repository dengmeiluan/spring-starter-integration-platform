import type { MouseEvent } from 'react';

/**
 * 表头右缘可见拖宽手柄（2026-11-27）。
 *
 * antd 表此前靠 th 右缘 8px 隐式热区：冻结列的右缘被相邻滚动表头覆盖，坐标热区
 * 对冻结列不可达（实测「连接名」拖不动）；且与自定义网格表的可见手柄两种语言。
 * 统一为「手柄后挂在 title 尾部 + 绝对定位右缘 10px」，事件交给 beginTableColumnResize
 * （手柄来源跳过热区判定）。丢弃 mousedown 后的 click，避免拖完触发列排序。
 */
export function HeaderResizeGrip({ onMouseDown }: { onMouseDown: (event: MouseEvent<HTMLSpanElement>) => void }) {
  return (
    <span
      className="ant-col-resize-grip"
      aria-hidden="true"
      onMouseDown={onMouseDown}
      onClick={(event) => event.stopPropagation()}
    />
  );
}

export default HeaderResizeGrip;
