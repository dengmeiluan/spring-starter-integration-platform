import type { ReactNode } from 'react';

export interface DrawerFooterProps {
  children: ReactNode;
  /** 附加类（如 DetailDrawer 的 nextstep 语义锚点）。 */
  className?: string;
}

/**
 * 抽屉底部动作区共享 primitive（2.0.53 二期组件化）：
 * `.infra-drawer-footer`（flex 右对齐 + gap 8 + wrap）是样式单一事实源，
 * 本组件是它的语义外壳——五抽屉一个动作区语言，新增抽屉禁止再写裸 div footer。
 * 需要追加语义锚点时用 className 透传（如 DetailDrawer 的 nextstep）。
 */
export function DrawerFooter({ children, className }: DrawerFooterProps) {
  return <div className={className ? `infra-drawer-footer ${className}` : 'infra-drawer-footer'}>{children}</div>;
}

export default DrawerFooter;
