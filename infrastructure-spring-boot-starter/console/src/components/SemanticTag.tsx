import React from 'react';
import { Tag, Tooltip } from 'antd';
import { connectionEnvironmentLabel, isProductionEnvironment } from '../features/connections/connectionCapabilities';
import { scanStatusPresentation, type ScanStatusTone } from '../features/resource-locator/scanTimelineView';
import { scanNextAttemptText } from '../features/resource-locator/resourceLocatorView';
import { StatusDot } from './StatusDot';

/**
 * 语义色调：与自研色板一一对应，不接受任意字符串。
 *
 * 分类色三档（cyan / violet / purple）承载「身份」而非「状态」，与语义五档正交。
 */
export type SemanticTagTone =
  | 'success'
  | 'warning'
  | 'error'
  | 'info'
  | 'neutral'
  | 'cyan'
  | 'violet'
  | 'purple';

/**
 * **语义徽标单源（2026-12-07 收编 EnvTag / ScanStatusBadge / DraftBadge / 裸 antd Tag）**。
 *
 * 全站唯一允许导入 antd `Tag` 的文件：所有状态/分类/环境/扫描/草稿标签统一经此出口，
 * 使用 `--qh-*` 不透明淡底 + ≥4.5:1 对比度文字，彻底杜绝 `<Tag color="warning">` 的
 * 浑浊半透明底与多套自绘 `span` 漂移。
 */
export interface SemanticTagProps {
  tone: SemanticTagTone;
  title?: string;
  className?: string;
  style?: React.CSSProperties;
  role?: string;
  tabIndex?: number;
  onClick?: React.MouseEventHandler<HTMLElement>;
  onKeyDown?: React.KeyboardEventHandler<HTMLElement>;
  closable?: boolean;
  onClose?: (e: React.MouseEvent<HTMLElement>) => void;
  ariaLabel?: string;
  children: React.ReactNode;
}

export function SemanticTag({
  tone,
  title,
  className,
  style,
  role,
  tabIndex,
  onClick,
  onKeyDown,
  closable,
  onClose,
  ariaLabel,
  children,
}: SemanticTagProps) {
  return (
    <Tag
      variant="filled"
      title={title}
      style={style}
      role={role}
      tabIndex={tabIndex}
      closable={closable}
      onClose={onClose}
      onClick={onClick as React.MouseEventHandler<HTMLSpanElement> | undefined}
      onKeyDown={onKeyDown as React.KeyboardEventHandler<HTMLSpanElement> | undefined}
      aria-label={ariaLabel
        ? `${ariaLabel}${typeof children === 'string' ? `，${children}` : ''}`
        : undefined}
      className={`infra-semantic-tag infra-semantic-tag--${tone}${className ? ` ${className}` : ''}`}
    >
      {children}
    </Tag>
  );
}

/** 环境徽标预设（生产=琥珀 warning，测试=中性 neutral；统一走 SemanticTag）。 */
export function EnvTag({ environment, className }: { environment: string | null | undefined; className?: string }) {
  const production = isProductionEnvironment(environment ?? undefined);
  return (
    <SemanticTag
      tone={production ? 'warning' : 'neutral'}
      className={`infra-env-tag ${production ? 'infra-env-tag--production' : 'infra-env-tag--test'}${className ? ` ${className}` : ''}`}
    >
      {connectionEnvironmentLabel(environment)}
    </SemanticTag>
  );
}

/** 扫描状态点档位映射。 */
export function scanBadgeDotTone(tone: ScanStatusTone): string {
  return tone === 'error' ? 'err' : tone === 'unknown' ? '' : tone;
}

function failureTooltipTitle(
  errorCode: string | null,
  errorSummary: string | null,
  consecutiveFailures: number | null,
  nextAttemptAt: string | null,
): React.ReactNode {
  const lines: React.ReactNode[] = [];
  if (errorSummary) lines.push(<div key="summary">{errorSummary}</div>);
  if (errorCode) lines.push(<div key="code">错误码：{errorCode}</div>);
  if (consecutiveFailures !== null && consecutiveFailures > 0) {
    lines.push(
      <div key="failures">
        已连续失败 {consecutiveFailures} 次，按退避策略自动降频重试
      </div>,
    );
  }
  const retryText = scanNextAttemptText(nextAttemptAt);
  if (retryText) lines.push(<div key="retry">{retryText}</div>);
  return lines.length ? <>{lines}</> : null;
}

export interface ScanStatusBadgeProps {
  status?: string | null;
  errorCode?: string | null;
  errorSummary?: string | null;
  consecutiveFailures?: number | null;
  nextAttemptAt?: string | null;
  withLabel?: boolean;
}

/** 扫描状态徽标预设（点 + 词面 + 失败退避细节悬停）。 */
export function ScanStatusBadge({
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

/** 草稿恢复徽标预设（提示恢复了上次筛选，带清除出口）。 */
export function DraftBadge({ restored, onClear }: { restored: boolean; onClear: () => void }) {
  if (!restored) return null;
  return (
    <SemanticTag tone="neutral" className="infra-draft-badge">
      <span>已恢复上次筛选</span>
      <button
        type="button"
        className="infra-draft-badge-clear"
        aria-label="丢弃恢复的筛选，回到默认"
        title="丢弃恢复的筛选，回到默认"
        onClick={onClear}
      >
        ✕
      </button>
    </SemanticTag>
  );
}

export default SemanticTag;
