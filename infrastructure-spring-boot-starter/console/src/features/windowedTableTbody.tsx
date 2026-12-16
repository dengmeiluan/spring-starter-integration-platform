import { useCallback, useMemo, useRef } from 'react';
import type { CSSProperties, HTMLAttributes, ReactNode } from 'react';
import type { TableProps } from 'antd';
import { mapMeasureRowKey } from '../utils/measureRowChildren';

/**
 * 窗口化 tbody 装配（2026-12-02 合并重复实现）。
 *
 * <p>连接中心（ConnectionsTable）与资源中心（ResourceLocatorPage）此前各写一份
 * 逐行同构的 wrapper：上下占位 tr + 按列宽签名重挂测量行。踩过的坑必须同源：
 * spacers 与签名都是**滚动/列宽驱动的高频值**，留在 useMemo 依赖里会产生新
 * wrapper 身份 → antd 判定组件被替换 → 整表 tbody 重挂载 → 键盘焦点丢到 body
 * （2026-11-19 实测）。故此处统一走 ref 镜像、依赖清空。</p>
 */
export interface WindowSpacers {
  top: number;
  bottom: number;
}

export function useWindowedTbodyComponents<Row>(
  windowSpacers: WindowSpacers,
  declaredWidthSignature: string,
  measureElement?: (element: HTMLTableRowElement) => void,
): TableProps<Row>['components'] {
  const windowSpacersRef = useRef(windowSpacers);
  windowSpacersRef.current = windowSpacers;
  const signatureRef = useRef(declaredWidthSignature);
  signatureRef.current = declaredWidthSignature;
  const measureElementRef = useRef(measureElement);
  measureElementRef.current = measureElement;

  return useMemo<TableProps<Row>['components']>(() => ({
    body: {
      row: function WindowRow({ children, ...props }: HTMLAttributes<HTMLTableRowElement>) {
        const setRowRef = useCallback((node: HTMLTableRowElement | null) => {
          if (node && node.hasAttribute('data-index')) measureElementRef.current?.(node);
        }, []);
        return <tr {...props} ref={setRowRef}>{children}</tr>;
      },
      wrapper: function WindowTbody({ children, className, style }: {
        children?: ReactNode; className?: string; style?: CSSProperties;
      }) {
        return (
          <tbody className={className} style={style}>
            {windowSpacersRef.current.top > 0 ? (
              <tr aria-hidden="true" className="infra-window-spacer">
                <td colSpan={999} style={{ height: windowSpacersRef.current.top, padding: 0, border: 'none' }} />
              </tr>
            ) : null}
            {mapMeasureRowKey(children, signatureRef.current)}
            {windowSpacersRef.current.bottom > 0 ? (
              <tr aria-hidden="true" className="infra-window-spacer">
                <td colSpan={999} style={{ height: windowSpacersRef.current.bottom, padding: 0, border: 'none' }} />
              </tr>
            ) : null}
          </tbody>
        );
      },
    },
  }), []);
}
