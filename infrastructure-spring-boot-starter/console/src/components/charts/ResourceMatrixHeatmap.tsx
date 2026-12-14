import React, { useMemo } from 'react';
import type { EChartsOption } from 'echarts';
import type { MatrixRow } from '../../features/resource-locator/resourceDistributionView';
import type { InstanceTypeMatrixVO } from '../../api/infrastructure';
import { resourceTypeLabel } from '../../features/resource-locator/resourceLocatorView';
import { EChartCanvas } from './EChartCanvas';

export function ResourceMatrixHeatmap({ rows, types, maxValue }: {
  rows: readonly MatrixRow[];
  types: readonly InstanceTypeMatrixVO['cells'][number]['resourceType'][];
  maxValue: number;
}) {
  const option = useMemo<EChartsOption>(() => ({
    tooltip: {
      position: 'top',
      formatter: (params) => {
        if (!params || typeof params !== 'object' || !('data' in params)) return '';
        const data = params.data;
        if (!Array.isArray(data)) return '';
        const type = types[Number(data[0])];
        const row = rows[Number(data[1])];
        return row && type
          ? `${row.instanceName} · ${resourceTypeLabel(type)} ${Number(data[2]).toLocaleString()}`
          : '';
      },
    },
    grid: { left: 128, right: 22, top: 8, bottom: 68 },
    xAxis: {
      type: 'category',
      data: types.map((type) => resourceTypeLabel(type)),
      axisLabel: { rotate: 35, color: 'var(--qh-text-secondary)' },
      splitArea: { show: true },
    },
    yAxis: {
      type: 'category',
      data: rows.map((row) => row.instanceName),
      inverse: true,
      axisLabel: { color: 'var(--qh-text-secondary)' },
      splitArea: { show: true },
    },
    visualMap: {
      min: 0,
      max: Math.max(maxValue, 1),
      calculable: true,
      orient: 'horizontal',
      left: 'center',
      bottom: 4,
      inRange: { color: ['var(--infra-fill)', 'var(--qh-primary-bg)', 'var(--qh-primary)'] },
    },
    series: [{
      type: 'heatmap',
      data: rows.flatMap((row, rowIndex) => types.map((type, typeIndex) => [
        typeIndex, rowIndex, row.cells[type] ?? 0,
      ])),
      label: { show: rows.length * types.length <= 180, color: 'var(--qh-text-primary)' },
      emphasis: { itemStyle: { borderColor: 'var(--qh-primary)', borderWidth: 1 } },
    }],
  }), [maxValue, rows, types]);
  return <EChartCanvas option={option} ariaLabel="实例与资源类型数量热力图" height={Math.max(180, Math.min(320, rows.length * 30 + 80))} />;
}
