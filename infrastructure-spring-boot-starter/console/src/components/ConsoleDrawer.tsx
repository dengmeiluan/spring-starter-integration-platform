import { Drawer } from 'antd';
import type { DrawerProps } from 'antd';
import type { ReactNode } from 'react';
import { DrawerResizeHandle } from './DrawerResizeHandle';
import { DRAWER_DEFAULT_WIDTH, useResizableDrawer } from '../hooks/useResizableDrawer';

/**
 * 控制台抽屉唯一外壳（2026-12-07 合并 19 处裸 antd Drawer + DrawerFooter）。
 *
 * <p>此前 17 个文件各自引入 antd `Drawer`、各自调用 `useResizableDrawer`、各自塞进
 * `<DrawerResizeHandle>`、各自决定要不要包 `<DrawerFooter>`——漏掉任意一件就会出现
 * 抽屉不可调宽、窄屏溢出或底栏不对齐。</p>
 *
 * <p>现在只有这一个入口：给 `storageKey` 即自动启用左缘拖拽调宽 + 记忆 + 双击复位；
 * 给 `footer` 即自动包统一 `.infra-drawer-footer`（flex 右对齐 + gap 8 + wrap）。</p>
 */
export interface ConsoleDrawerProps extends Omit<DrawerProps, 'width' | 'size'> {
  /** 列宽/抽屉宽记忆键（提供即自动挂载拖拽调宽手柄与 localStorage 记忆）。 */
  storageKey?: string;
  /** 默认宽（未拖过或双击复位后的宽度，缺省 min(1080px, 100vw)）。 */
  defaultWidth?: number | string;
  /** 关闭拖拽调宽（极少数固定窄抽屉用）。 */
  resizable?: boolean;
  /** 底部动作区附加类名（如 DetailDrawer 的 nextstep 语义锚点）。 */
  footerClassName?: string;
  children?: ReactNode;
}

const DEFAULT_FALLBACK_WIDTH = `min(${DRAWER_DEFAULT_WIDTH}px, 100vw)`;

export function ConsoleDrawer({
  storageKey,
  defaultWidth = DEFAULT_FALLBACK_WIDTH,
  resizable = Boolean(storageKey),
  footer,
  footerClassName,
  className,
  rootClassName,
  children,
  ...drawerProps
}: ConsoleDrawerProps) {
  const { drawerWidth, startDrawerResize, resetDrawerWidth } = useResizableDrawer(
    storageKey ?? '__infra.drawer.ephemeral__',
  );
  const canResize = resizable && Boolean(storageKey);
  const resolvedWidth = canResize && drawerWidth !== undefined ? drawerWidth : defaultWidth;
  const resolvedFooter = footer !== undefined && footer !== null
    ? (
      <div className={footerClassName ? `infra-drawer-footer ${footerClassName}` : 'infra-drawer-footer'}>
        {footer}
      </div>
    )
    : undefined;

  return (
    <Drawer
      placement="right"
      {...drawerProps}
      width={resolvedWidth}
      footer={resolvedFooter}
      rootClassName={
        rootClassName && !rootClassName.split(/\s+/).includes('infra-console-layer')
          ? `infra-console-layer ${rootClassName}`
          : (rootClassName || 'infra-console-layer')
      }
      className={className ? `infra-console-drawer ${className}` : 'infra-console-drawer'}
    >
      {canResize ? (
        <DrawerResizeHandle onMouseDown={startDrawerResize} onDoubleClick={resetDrawerWidth} />
      ) : null}
      {children}
    </Drawer>
  );
}

export default ConsoleDrawer;
