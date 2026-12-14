import type { ReactNode } from 'react';

/** 所有配置抽屉的统一挂载边界，保证弹层顺序由一个宿主决定。 */
export default function ConfigDrawerHost({ children }: { children: ReactNode }) {
  return <>{children}</>;
}
