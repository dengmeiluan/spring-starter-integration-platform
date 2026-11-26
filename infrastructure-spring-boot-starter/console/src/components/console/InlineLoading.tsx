import { Spin } from 'antd';

/**
 * 行内加载行（2026-11-27「同类数据同一组件」）。
 *
 * 三处「小区域正在加载」此前同形不同配：保存视图下拉（Spin small + 文案）、
 * 连接详情验证记录（Spin small + 文案）、来源刷新排队（Spin 默认尺寸 + 文案）——
 * 尺寸档不一致，且各自带一次性容器类。统一一份：small 档 + 次级色 12px 文案
 * + `role=status`；容器样式 `.console-inline-loading`（双根，抽屉 portal 也命中）。
 *
 * 与 PanelSkeleton 的分界：面板/列表**首载**给骨架（PanelSkeleton）；等待一个
 * 小动作返回（下拉重拉、历史查询、任务受理）用本组件——不占整块版面。
 */
export interface InlineLoadingProps {
  text: string;
  className?: string;
}

export function InlineLoading({ text, className }: InlineLoadingProps) {
  return (
    <div
      className={className ? `console-inline-loading ${className}` : 'console-inline-loading'}
      role="status"
      aria-label={text}
    >
      <Spin size="small" />
      <span>{text}</span>
    </div>
  );
}

export default InlineLoading;
