import { InboxOutlined } from '@ant-design/icons';
import type { ReactNode } from 'react';

/* 空态三件套（斥候C #14，对标 ES EmptyState.vue）：柔光圆底 + 一句话主文案 + hint 行动钮。
   为什么不再包 antd Empty：扁平 v2 已把 .ant-empty-image 藏掉（模板插画比内容响），
   图标位一直空缺——52px 柔光圆底（polish.css .infra-empty-state-icon）接替它，
   色全 token 派生，双主题自动跟随；空态叙事=教用户下一步，不是「暂无数据」复读。
   新空态一律经本组件，防 antd Empty 直引再度散花（资源定义空态已收编，见契约测试）。 */

export function EmptyState({
  icon,
  description,
  hint,
  compact = false,
  children,
}: {
  /** 圆底内图形，默认收件箱图标——不引新图标库，只用 antd 图标 */
  icon?: ReactNode;
  /** 一句话主文案：先看到「发生了什么」 */
  description?: ReactNode;
  /** hint 行：再看到「怎么办」（教下一步，弱一档的次级色） */
  hint?: ReactNode;
  /** 小面积档：抽屉 Tab、下拉面板等嵌套位，圆底 52→36px、呼吸减半 */
  compact?: boolean;
  /** 行动钮位（保留既有 children 语义，样式由容器 gap 承担） */
  children?: ReactNode;
}) {
  return (
    <div
      className={
        compact ? 'infra-empty-state infra-empty-state-compact' : 'infra-empty-state'
      }
    >
      <div className="infra-empty-state-icon" aria-hidden="true">
        {icon ?? <InboxOutlined />}
      </div>
      {description === null || description === undefined ? null : (
        <div className="infra-empty-state-description">{description}</div>
      )}
      {hint ? <div className="infra-empty-state-hint">{hint}</div> : null}
      {children ? <div className="infra-empty-state-footer">{children}</div> : null}
    </div>
  );
}

export default EmptyState;
