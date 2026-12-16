import { Tooltip } from 'antd';
import { StatusDot } from './StatusDot';
import { formatClock } from '../utils/datetime.ts';
import type { InfraStatusStreamSnapshot } from '../utils/infraStatusStream';

function isLiveForcedByUrl(): boolean {
  if (typeof window === 'undefined') {
    return false;
  }
  const searchParams = new URLSearchParams(window.location.search);
  if (searchParams.get('live') === '1') {
    return true;
  }
  const hash = window.location.hash || '';
  const queryStart = hash.indexOf('?');
  if (queryStart >= 0) {
    return new URLSearchParams(hash.slice(queryStart + 1)).get('live') === '1';
  }
  return false;
}

export interface LiveTelemetryPillProps {
  stream: InfraStatusStreamSnapshot;
}

/**
 * 页头超紧凑实时遥测胶囊（多态诊断）：
 * - 活跃任务运行中：绿点 + 任务进度（如 `目录扫描 65%` / `连接刷新中`）；
 * - `connected`：绿点 + `实时同步`；
 * - `reconnecting` / `connecting`：琥珀点 + `重连中`；
 * - `offline` / `idle` / `paused`：中性灰点 + `实时离线`（演示站静默隐藏，除非 `?live=1` 或存在活跃事件）；
 * - Tooltip 展示连接态、最近同步时刻、实时连接/资源规模与活跃扫描数。
 */
export function LiveTelemetryPill({ stream }: LiveTelemetryPillProps) {
  const job = stream.activeJob;
  const telemetry = stream.telemetry;
  const activeScanCount = telemetry?.activeScanCount ?? (job?.kind === 'scan' && job.running ? 1 : 0);
  const hasActiveEvents = Boolean(job?.running || activeScanCount > 0 || (stream.liveEventCount ?? 0) > 0);

  if (stream.demoMode && !isLiveForcedByUrl() && !hasActiveEvents) {
    return null;
  }

  const clock = stream.lastEventAt ? formatClock(stream.lastEventAt) : null;
  const syncText = clock && clock !== '-' ? clock : '尚未收到推送';
  const connText = telemetry?.connectionsTotal != null ? telemetry.connectionsTotal.toLocaleString() : '—';
  const resText = telemetry?.resourcesTotal != null ? telemetry.resourcesTotal.toLocaleString() : '—';

  const isBusy = Boolean(job?.running);
  const isConnected = stream.connected || stream.status === 'connected';
  const isReconnecting = stream.status === 'reconnecting' || stream.status === 'connecting';

  const statusHeading = isBusy && job
    ? `任务进行中：${job.detail || job.label}`
    : isConnected
      ? '连接状态：实时同步已建立（后台变更自动推送）'
      : isReconnecting
        ? '连接状态：正在重连实时状态流…'
        : '连接状态：实时离线（列表浏览与手动刷新不受影响）';

  const tooltip = (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 2, fontSize: 12 }}>
      <div>{statusHeading}</div>
      <div>最近同步：{syncText}</div>
      <div>实时规模：连接 {connText} · 资源 {resText}</div>
      <div>活跃扫描：{activeScanCount > 0 ? `${activeScanCount} 项进行中` : '0（空闲）'}</div>
    </div>
  );

  if (isBusy && job) {
    const pctText = typeof job.percent === 'number' ? ` ${job.percent}%` : '中';
    return (
      <Tooltip trigger={['hover', 'focus']} title={tooltip}>
        <span className="infra-live-pill is-busy" tabIndex={0} role="status" aria-live="polite">
          <StatusDot tone="ok" spacing={false} />
          <span>{job.label}{pctText}</span>
        </span>
      </Tooltip>
    );
  }

  if (isConnected) {
    return (
      <Tooltip trigger={['hover', 'focus']} title={tooltip}>
        <span className="infra-live-pill" tabIndex={0} role="status" aria-label="实时同步已连接">
          <StatusDot tone="ok" spacing={false} />
          <span>实时同步</span>
        </span>
      </Tooltip>
    );
  }

  if (isReconnecting) {
    return (
      <Tooltip trigger={['hover', 'focus']} title={tooltip}>
        <span className="infra-live-pill is-warn" tabIndex={0} role="status" aria-label="实时状态流重连中">
          <StatusDot tone="warn" spacing={false} />
          <span>重连中</span>
        </span>
      </Tooltip>
    );
  }

  return (
    <Tooltip trigger={['hover', 'focus']} title={tooltip}>
      <span className="infra-live-pill is-offline" tabIndex={0} role="status" aria-label="实时状态流离线">
        <StatusDot tone={null} spacing={false} />
        <span>实时离线</span>
      </span>
    </Tooltip>
  );
}

export default LiveTelemetryPill;
