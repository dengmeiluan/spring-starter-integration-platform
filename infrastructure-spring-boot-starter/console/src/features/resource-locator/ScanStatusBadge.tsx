import React from 'react';
import { Tooltip } from 'antd';
import { scanStatusPresentation, type ScanStatusTone } from './scanTimelineView';
// 2026-11-22 波14 W-F11 任务3：退避重试时刻的人话文案单一真相在 resourceLocatorView
// （ResourceLocatorPage 扫描 tab 与本徽标同一函数，两套词迟早漂——同文件域内复用）。
import { scanNextAttemptText } from './resourceLocatorView';
import { StatusDot } from '../../components/StatusDot';

/**
 * 扫描状态徽标（点 + 词面 + 失败细节悬停）——SourcesPage「扫描态势」区专用。
 *
 * 语义与 SourcesPage 行内点同源：scanStatusPresentation 的 tone 判定 + .infra-dot
 * 通用件（R65 批接后跨页状态点同径同色）。行内点只配色（title 藏语义），本徽标
 * 是态势区的「点 + 文字」双通道形态。tone→档位映射（'error'→'err'、'unknown'→
 * 基础灰档）与 SourcesPage.scanDotTone 同口径；类名拼装与 <i> 渲染统一走
 * components/infraDot + components/StatusDot（2026-12-02 单源）。
 */
export function scanBadgeDotTone(tone: ScanStatusTone): string {
  return tone === 'error' ? 'err' : tone === 'unknown' ? '' : tone;
}

/** 失败细节的悬停正文：后端给多少说多少（无细节就不渲染 Tooltip——不编造）。 */
function failureTooltipTitle(
  errorCode: string | null,
  errorSummary: string | null,
  consecutiveFailures: number | null,
  nextAttemptAt: string | null,
): React.ReactNode {
  const lines: React.ReactNode[] = [];
  if (errorSummary) {
    lines.push(<div key="summary">{errorSummary}</div>);
  }
  if (errorCode) {
    lines.push(<div key="code">错误码：{errorCode}</div>);
  }
  if (consecutiveFailures !== null && consecutiveFailures > 0) {
    lines.push(
      <div key="failures">
        已连续失败 {consecutiveFailures} 次，按退避策略自动降频重试
      </div>,
    );
  }
  // 2026-11-22 波14 W-F11 任务3：退避到期时刻（sources 端点波9 字段）——回答
  // 「什么时候重试」。scanNextAttemptText 对无值/过期/非法串返回 null（不渲染），
  // 近端「退避中，预计 N 分钟后」/远端「下次预计 HH:mm」与资源详情扫描 tab 同词。
  const retryText = scanNextAttemptText(nextAttemptAt);
  if (retryText) {
    lines.push(<div key="retry">{retryText}</div>);
  }
  return lines.length ? <>{lines}</> : null;
}

export interface ScanStatusBadgeProps {
  /** scanStatus 原值（SUCCESS/PARTIAL/FAILED/null）；后端新枚举落灰档。 */
  status?: string | null;
  /** 以下三细节来自 options.scanCoverage.failureSources，缺省 null 即不展示。 */
  errorCode?: string | null;
  errorSummary?: string | null;
  consecutiveFailures?: number | null;
  /** 退避到期时间（sources 端点波9 字段；null=不在退避期，不出重试行）。 */
  nextAttemptAt?: string | null;
  /** 纯点形态（读数带内不放词面）时置 false。 */
  withLabel?: boolean;
}

export default function ScanStatusBadge({
  status,
  errorCode = null,
  errorSummary = null,
  consecutiveFailures = null,
  nextAttemptAt = null,
  withLabel = true,
}: ScanStatusBadgeProps) {
  const presentation = scanStatusPresentation(status);
  const detail = (status === 'FAILED' || status === 'PARTIAL')
    ? failureTooltipTitle(errorCode, errorSummary, consecutiveFailures, nextAttemptAt)
    : null;
  const body = (
    <>
      <StatusDot tone={scanBadgeDotTone(presentation.tone)} />
      {withLabel ? <span>{presentation.label}</span> : null}
    </>
  );
  if (!detail) {
    return <span className="scan-status-badge">{body}</span>;
  }
  return (
    <Tooltip trigger={['hover', 'focus']} title={detail}>
      <span className="scan-status-badge" tabIndex={0}>{body}</span>
    </Tooltip>
  );
}
