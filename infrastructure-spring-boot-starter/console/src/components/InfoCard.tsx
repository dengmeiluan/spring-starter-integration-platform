import { Card } from 'antd';
import type { ReactNode } from 'react';

export interface InfoCardProps {
  /** 卡片头主行（13px/550 字阶，与全站主标识同阶）。 */
  title?: ReactNode;
  /** 头部次行/右侧元信息（11px 次要字阶）。 */
  subtitle?: ReactNode;
  /** 主体内容。 */
  children?: ReactNode;
  /** 底部动作区（右对齐）。 */
  footer?: ReactNode;
  className?: string;
  ariaLabel?: string;
}

/**
 * Plan2-D3：三页共享的卡片 primitive（设计文档 §9「卡片改用共享卡片 primitive」）。
 * 结构（头/体/脚）与字阶由 primitive 单点约束，各页只喂内容——平台链接卡片是
 * 第一个消费者；连接/资源中心的卡片形态在 E 阶段拆解时逐个迁入。
 */
export function InfoCard(props: InfoCardProps) {
  return (
    // role="group"：无 role 的 generic div 不采纳 aria-label（卡片名对读屏失效）
    <Card size="small" role="group" className={`infra-card ${props.className || ''}`} aria-label={props.ariaLabel}>
      {props.title || props.subtitle ? (
        <div className="infra-card-head">
          <div className="infra-card-title">{props.title}</div>
          {props.subtitle ? <div className="infra-card-subtitle">{props.subtitle}</div> : null}
        </div>
      ) : null}
      {props.children}
      {props.footer ? <div className="infra-card-footer">{props.footer}</div> : null}
    </Card>
  );
}
