import type { ReactNode } from 'react';

/** 配置中心筛选与动作区宿主。筛选状态由页面持有，布局和可替换边界由本组件持有。 */
export default function ConfigCenterToolbar({ children }: { children: ReactNode }) {
  return (
    <div className="config-center-readout-actions" role="toolbar" aria-label="服务配置筛选与操作">
      {children}
    </div>
  );
}
