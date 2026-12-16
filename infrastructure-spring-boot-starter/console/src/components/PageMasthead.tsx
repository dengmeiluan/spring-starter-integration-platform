import type { ReactNode } from 'react';
import { Typography } from 'antd';

/**
 * 页面身份条（2026-12-02 单源）。
 *
 * <h3>为什么有它</h3>
 * 六个页面（连接中心 / 资源中心 / 接入与规则 / 平台链接 / 接入链路 / MCP 接入）此前
 * 各自手写同一套骨架：`header.page-masthead > .page-masthead-main > .page-masthead-title-row
 * (h1` + `.page-masthead-subtitle)` + `.page-masthead-aside`。差别只在三个插槽：
 *   · titleExtras —— 标题右侧（口径提示 / 概览收起钮 / 环境胶囊）
 *   · subtitleExtra —— 副标题同行追加（范围标签等）
 *   · aside —— 右侧动作位（搜索 / 主操作 / 刷新）
 * 六份骨架意味着任何一致性修正（标题级别、信息条位置）都要改六遍，且必然漂移。
 *
 * <h3>它做什么 / 不做什么</h3>
 * 只渲染「标题 + 副标题 + 右侧位」这一条固定骨架；插槽内容由宿主决定。
 * 标题级别固定为 h1（字号由 `.page-masthead-title` 的 CSS 决定，改级别不动视觉）。
 */
export interface PageMastheadProps {
  title: string;
  subtitle?: ReactNode;
  /** 标题行右侧附加项（口径提示、概览收起钮、环境胶囊…）。 */
  titleExtras?: ReactNode;
  /** 副标题同行追加内容（范围标签等）。 */
  subtitleExtra?: ReactNode;
  /** 副标题下方的独立整行（就地重试等，不挤进副标题行）。 */
  underSubtitle?: ReactNode;
  /** 右侧动作位（搜索框、主操作、刷新…）。 */
  aside?: ReactNode;
  /** 允许宿主叠加根类（如平台链接页的 .platform-links-header）。 */
  className?: string;
}

export function PageMasthead({
  title,
  subtitle,
  titleExtras,
  subtitleExtra,
  underSubtitle,
  aside,
  className,
}: PageMastheadProps) {
  return (
    <header className={className ? `page-masthead ${className}` : 'page-masthead'}>
      <div className="page-masthead-main">
        <div className="page-masthead-title-row">
          <Typography.Title level={1} className="page-masthead-title">{title}</Typography.Title>
          {titleExtras}
        </div>
        {subtitle != null ? (
          subtitleExtra != null ? (
            <div className="page-masthead-subtitle-row">
              <Typography.Text
                type="secondary"
                className="page-masthead-subtitle"
                title={typeof subtitle === 'string' ? subtitle : undefined}
              >
                {subtitle}
              </Typography.Text>
              {subtitleExtra}
            </div>
          ) : (
            <Typography.Text
              type="secondary"
              className="page-masthead-subtitle"
              title={typeof subtitle === 'string' ? subtitle : undefined}
            >
              {subtitle}
            </Typography.Text>
          )
        ) : null}
        {underSubtitle}
      </div>
      {aside != null ? <div className="page-masthead-aside">{aside}</div> : null}
    </header>
  );
}
