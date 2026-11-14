import { Children, cloneElement, isValidElement, type ReactNode } from 'react';

/**
 * 二百六十七批（架构去重）：antd6 MeasureCell 仅在挂载时上报一次列宽——
 * 列宽挂载后变更（列填充/拖拽/显隐）时表头 colgroup 停在旧值，
 * 与表体逐列错位（用户实报「表头不跟列走」的根因）。
 *
 * 以声明列宽签名为 key 重挂测量行（.ant-table-measure-row）：宽度一变即重报，
 * 表头 colgroup 收敛到声明值。测量行 aria-hidden height:0，重挂无视觉/滚动/
 * 焦点影响。连接/资源双页共用本实现（原为两页各写一份的重复逻辑）。
 */
export const mapMeasureRowKey = (children: ReactNode, signature: string): ReactNode =>
  Children.map(children, (child) => {
    if (!isValidElement(child)) return child;
    const rowClassName = (child.props as { className?: string }).className;
    if (typeof rowClassName === 'string' && rowClassName.includes('ant-table-measure-row')) {
      return cloneElement(child, { key: `measure-${signature}` });
    }
    return child;
  });
