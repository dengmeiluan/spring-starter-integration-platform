import React, { useMemo } from 'react';
import { EChartCanvas } from './EChartCanvas';

export function TrendBarChart({ data, ariaLabel, height = 240, seriesLabel = '调用' }: {
  data: readonly { date: string; success: number; failed?: number }[];
  ariaLabel: string;
  height?: number;
  seriesLabel?: string;
}) {
  const option = useMemo(() => ({
    tooltip: { trigger: 'axis' as const },
    legend: { show: data.some((day) => day.failed !== undefined), bottom: 0 },
    grid: { left: 48, right: 16, top: 18, bottom: data.some((day) => day.failed !== undefined) ? 42 : 30 },
    xAxis: { type: 'category' as const, data: data.map((day) => day.date.slice(5)), axisLabel: { color: 'var(--qh-text-secondary)' } },
    yAxis: { type: 'value' as const, minInterval: 1, axisLabel: { color: 'var(--qh-text-secondary)' }, splitLine: { lineStyle: { color: 'var(--infra-border)' } } },
    series: [
      { name: seriesLabel, type: 'bar' as const, stack: 'calls', data: data.map((day) => day.success), itemStyle: { color: 'var(--qh-primary)' } },
      ...(data.some((day) => day.failed !== undefined)
        ? [{ name: '失败', type: 'bar' as const, stack: 'calls', data: data.map((day) => day.failed ?? 0), itemStyle: { color: 'var(--qh-error)' } }]
        : []),
    ],
  }), [data, seriesLabel]);
  return <EChartCanvas option={option} ariaLabel={ariaLabel} height={height} />;
}
