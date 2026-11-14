import { Empty } from 'antd';
import type { ReactNode } from 'react';

/* 二百四十四批（质感工作流 #4，D 路 #4）：空态统一组件——全站唯一形态
   （PRESENTED_IMAGE_SIMPLE + 引导位）。空态叙事=教用户下一步，不是「暂无数据」
   复读；新空态一律经本组件，防 antd Empty 直引再度散花。 */

export function EmptyState({
  description,
  children,
}: {
  description?: ReactNode;
  children?: ReactNode;
}) {
  return (
    <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description={description}>
      {children}
    </Empty>
  );
}

export default EmptyState;
