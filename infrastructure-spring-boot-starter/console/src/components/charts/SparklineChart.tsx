import React, { useMemo } from 'react';
import { EChartCanvas } from './EChartCanvas';

export function SparklineChart({ values, label, height = 80, width = '100%' }: {
  values: readonly number[];
  label: string;
  height?: number;
  width?: number | string;
}) {
  const option = useMemo(() => ({
    tooltip: { trigger: 'axis' as const, valueFormatter: (value: unknown) => Number(value).toLocaleString() },
    grid: { left: 8, right: 8, top: 10, bottom: 8 },
    xAxis: { type: 'category' as const, show: false, data: values.map((_, index) => index + 1) },
    yAxis: { type: 'value' as const, show: false, scale: true },
    series: [{ type: 'line' as const, data: [...values], showSymbol: values.length < 20, smooth: true, lineStyle: { color: 'var(--qh-primary)' }, areaStyle: { color: 'var(--qh-primary-bg)' } }],
  }), [values]);
  return <EChartCanvas option={option} ariaLabel={label} height={height} width={width} />;
}
