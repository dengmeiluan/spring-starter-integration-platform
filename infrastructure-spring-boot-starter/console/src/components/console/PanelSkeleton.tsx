import { Skeleton } from 'antd';

/**
 * 面板 / 抽屉「首载占位」（2026-11-27「同类数据同一组件」）。
 *
 * 本仓早已有「加载中给骨架」的纪律（列表/面板首载），但同一页面里两种语言并存：
 * 资源详情内 Tabs 的四个面板 + 分布抽屉两处 + 资源详情面板仍是**居中转圈**
 * （`.page-loading` + `<Spin />`，共 8 处），而相邻的面板（详情/目录/内容检索）
 * 已是 Skeleton；目录那条还自带着第三个包装类 `.infra-resource-skeleton`。
 * 同一个「面板尚未就绪」语义 → 三种占位（Spin/page-loading、Skeleton/资源类、
 * 裸 Skeleton），转圈与骨架的节奏与占位高度都不一致，加载时页面会先跳一下。
 *
 * 统一为一份：antd Skeleton（尊重 prefers-reduced-motion，门禁已按
 * `.ant-skeleton` 判就绪）+ 统一包装 `.console-panel-skeleton`。
 * 行数由调用方按内容密度给（rows 属于内容，不进组件默认值之外的分支）。
 */
export interface PanelSkeletonProps {
  /** 骨架段落行数（约等于内容行数观感）。 */
  rows?: number;
  /** 是否画标题条（默认 false——面板首载一般只有正文行）。 */
  title?: boolean;
  /** 无障碍标签（如「正在加载资源详情」）。 */
  ariaLabel?: string;
  className?: string;
}

export function PanelSkeleton({ rows = 6, title = false, ariaLabel, className }: PanelSkeletonProps) {
  return (
    <div
      className={className ? `console-panel-skeleton ${className}` : 'console-panel-skeleton'}
      role="status"
      aria-label={ariaLabel}
    >
      <Skeleton active title={title} paragraph={{ rows }} />
    </div>
  );
}
