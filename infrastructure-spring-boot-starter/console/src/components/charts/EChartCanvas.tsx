import React, { lazy, Suspense } from 'react';
import type { EChartsOption } from 'echarts';

const LazyChart = lazy(() => import('./LazyEChart'));

export function EChartCanvas({ option, ariaLabel, height = 240, width = '100%' }: {
  option: EChartsOption;
  ariaLabel: string;
  height?: number;
  width?: number | string;
}) {
  return (
    <div role="img" aria-label={ariaLabel} style={{ height, minWidth: 0, width }}>
      <Suspense fallback={<div aria-label="图表加载中" style={{ height, width }} />}>
        <LazyChart option={option} height={height} />
      </Suspense>
    </div>
  );
}
