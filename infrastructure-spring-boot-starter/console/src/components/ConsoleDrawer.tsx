import { Drawer } from 'antd';
import type { DrawerProps } from 'antd';
import type { ReactNode } from 'react';
import {
  DRAWER_DEFAULT_WIDTH,
  DRAWER_WIDTH_RANGE,
  useResizableDrawer,
} from '../hooks/useResizableDrawer';

/**
 * 控制台抽屉唯一外壳（2026-12-07 合并 19 处裸 antd Drawer + DrawerFooter）。
 *
 * <p>ConsoleDrawer 是 antd Drawer 的共享边界，负责原生调宽、宽度记忆、视口限制和 footer 布局。</p>
 *
 * <p>现在只有这一个入口：给 `storageKey` 即自动启用原生拖拽调宽 + 记忆；
 * 给 `footer` 即自动包统一 `.infra-drawer-footer`（flex 右对齐 + gap 8 + wrap）。</p>
 */
export interface ConsoleDrawerProps extends Omit<DrawerProps, 'width' | 'height' | 'size' | 'resizable'> {
  /** 列宽/抽屉宽记忆键（提供即自动挂载拖拽调宽手柄与 localStorage 记忆）。 */
  storageKey?: string;
  /** 默认宽（未拖过或双击复位后的宽度，缺省 min(1080px, 100vw)）。 */
  defaultWidth?: number | string;
  /** AntD Drawer 的 top/bottom 放置高度。 */
  height?: number | string;
  /** 关闭拖拽调宽（极少数固定窄抽屉用）。 */
  resizable?: boolean;
  /** 底部动作区附加类名（如 DetailDrawer 的 nextstep 语义锚点）。 */
  footerClassName?: string;
  children?: ReactNode;
}

const DEFAULT_FALLBACK_WIDTH = `min(${DRAWER_DEFAULT_WIDTH}px, 100vw)`;

const numericSize = (size: number | string): number => {
  if (typeof size === 'number') {
    return size;
  }
  const minViewportSize = /^min\((\d+(?:\.\d+)?)px,\s*100vw\)$/.exec(size);
  if (minViewportSize) {
    return typeof window === 'undefined'
      ? Number(minViewportSize[1])
      : Math.min(Number(minViewportSize[1]), window.innerWidth);
  }
  const parsed = Number(size.replace(/px$/, ''));
  return Number.isFinite(parsed) ? parsed : DRAWER_DEFAULT_WIDTH;
};

const maximumResizableWidth = (): number => {
  const viewportWidth = typeof window === 'undefined' ? DRAWER_WIDTH_RANGE[1] : window.innerWidth;
  return Math.min(
    DRAWER_WIDTH_RANGE[1],
    Math.max(DRAWER_WIDTH_RANGE[0], viewportWidth - 360),
  );
};

export function ConsoleDrawer({
  storageKey,
  defaultWidth = DEFAULT_FALLBACK_WIDTH,
  height,
  resizable = Boolean(storageKey),
  footer,
  footerClassName,
  className,
  rootClassName,
  children,
  placement = 'right',
  ...drawerProps
}: ConsoleDrawerProps) {
  const { drawerWidth, onResize, onResizeStart, onResizeEnd } = useResizableDrawer(
    storageKey ?? '__infra.drawer.ephemeral__',
  );
  const canResize = resizable && Boolean(storageKey) && placement === 'right';
  const resolvedWidth = drawerWidth ?? numericSize(defaultWidth);
  const resolvedSize = placement === 'top' || placement === 'bottom'
    ? height
    : (canResize ? resolvedWidth : defaultWidth);
  const resolvedFooter = footer !== undefined && footer !== null
    ? (
      <div className={footerClassName ? `infra-drawer-footer ${footerClassName}` : 'infra-drawer-footer'}>
        {footer}
      </div>
    )
    : undefined;

  return (
    <Drawer
      placement={placement}
      {...drawerProps}
      size={resolvedSize}
      resizable={canResize ? { onResize, onResizeStart, onResizeEnd } : false}
      defaultSize={canResize ? numericSize(defaultWidth) : undefined}
      maxSize={canResize ? maximumResizableWidth() : undefined}
      footer={resolvedFooter}
      rootClassName={
        rootClassName && !rootClassName.split(/\s+/).includes('infra-console-layer')
          ? `infra-console-layer ${rootClassName}`
          : (rootClassName || 'infra-console-layer')
      }
      className={className ? `infra-console-drawer ${className}` : 'infra-console-drawer'}
    >
      {children}
    </Drawer>
  );
}

export default ConsoleDrawer;
