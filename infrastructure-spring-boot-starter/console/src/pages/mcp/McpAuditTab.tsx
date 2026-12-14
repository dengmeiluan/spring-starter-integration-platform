import React, { useMemo } from 'react';
import { Button, Tooltip } from 'antd';
import { ReloadOutlined } from '@ant-design/icons';
import SemanticTag from '../../components/SemanticTag';
import type { McpUsageTrendResponse } from '../../api/mcp';

export interface McpAuditTabTrendProps {
  trend: McpUsageTrendResponse | null;
  loading: boolean;
  selectedKeyName?: string | null;
  onRefresh: () => void;
}

/**
 * PG 覆盖索引直出的近 7 天用量趋势卡片（Task 11）：
 * 随选中的单个 Key 或全局口径实时联动，解决旧版把所有 Key dailyCounts 混算成一个全局图的问题。
 */
export const McpAuditTab = React.memo(function McpAuditTab({
  trend,
  loading,
  selectedKeyName,
  onRefresh,
}: McpAuditTabTrendProps) {
  const daily = useMemo(() => trend?.daily ?? [], [trend]);
  const peak = useMemo(
    () => daily.reduce((max, item) => Math.max(max, item.count), 0),
    [daily],
  );
  const topTools = useMemo(() => {
    const entries = Object.entries(trend?.toolCounts ?? {});
    entries.sort((a, b) => b[1] - a[1]);
    return entries.slice(0, 6);
  }, [trend]);

  const scopeLabel = selectedKeyName
    ? `当前 Key · ${selectedKeyName}`
    : (trend?.scope === 'own' ? '本人全部 Key' : '全局聚合');

  return (
    <section className="mcp-card" aria-label="近 7 天用量趋势">
      <div className="mcp-card-head">
        <span className="mcp-card-title">近 {trend?.days ?? 7} 天调用趋势（PG 实时聚合）</span>
        <SemanticTag tone="neutral">{scopeLabel}</SemanticTag>
        <span className="mcp-card-note">
          共 {trend?.totalCalls ?? 0} 次
          {(trend?.failedCalls ?? 0) > 0 ? ` · 失败 ${trend?.failedCalls}` : ''}
          {trend?.durable ? ' · PG 持久' : ''}
        </span>
        <Button
          size="small"
          type="text"
          icon={<ReloadOutlined />}
          loading={loading}
          onClick={onRefresh}
        >
          刷新趋势
        </Button>
      </div>
      <div className="mcp-bars" role="img" aria-label={`${scopeLabel} 近 7 天调用趋势柱图`}>
        {daily.map((item) => {
          const heightPct = peak > 0 ? Math.max(8, Math.round((item.count / peak) * 100)) : 4;
          return (
            <Tooltip key={item.date} title={`${item.date}（UTC）：${item.count} 次`}>
              <div className="mcp-bar-col">
                <span className="mcp-bar-value">{item.count}</span>
                <div className="mcp-bar-track">
                  <div className="mcp-bar-fill" style={{ height: `${heightPct}%` }} />
                </div>
                <span className="mcp-bar-label">{item.date.slice(5)}</span>
              </div>
            </Tooltip>
          );
        })}
      </div>
      {topTools.length > 0 ? (
        <div className="mcp-actions-row" aria-label="高频工具分布">
          <span className="mcp-muted">高频工具：</span>
          {topTools.map(([tool, count]) => (
            <SemanticTag key={tool} tone="neutral" className="mcp-cell-mono">
              {tool} · {count}
            </SemanticTag>
          ))}
        </div>
      ) : null}
    </section>
  );
});

export default McpAuditTab;
