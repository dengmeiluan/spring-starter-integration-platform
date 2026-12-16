import React, { useEffect, useRef } from 'react';
import { BarChart, HeatmapChart, LineChart } from 'echarts/charts';
import { GridComponent, TooltipComponent, VisualMapComponent } from 'echarts/components';
import { init, use as register, type EChartsCoreOption, type EChartsType } from 'echarts/core';
import { CanvasRenderer } from 'echarts/renderers';

register([BarChart, LineChart, HeatmapChart, GridComponent, TooltipComponent, VisualMapComponent, CanvasRenderer]);

function resolveThemeTokens(value: unknown): unknown {
  if (typeof value === 'string') {
    return value.replace(/var\((--[\w-]+)\)/g, (_match, token: string) =>
      getComputedStyle(document.documentElement).getPropertyValue(token).trim() || '#60738a');
  }
  if (Array.isArray(value)) return value.map(resolveThemeTokens);
  if (value && typeof value === 'object') {
    return Object.fromEntries(Object.entries(value).map(([key, item]) => [key, resolveThemeTokens(item)]));
  }
  return value;
}

export default function LazyEChart({ option, height }: { option: EChartsCoreOption; height: number }) {
  const elementRef = useRef<HTMLDivElement>(null);
  const chartRef = useRef<EChartsType | null>(null);
  const optionRef = useRef(option);
  optionRef.current = option;

  useEffect(() => {
    const element = elementRef.current;
    if (!element) return undefined;
    const chart = init(element, document.documentElement.dataset.theme === 'dark' ? 'dark' : undefined);
    chartRef.current = chart;
    const observer = new ResizeObserver(() => chart.resize());
    observer.observe(element);
    const themeObserver = new MutationObserver(() => {
      const theme = document.documentElement.dataset.theme === 'dark' ? 'dark' : undefined;
      chart.dispose();
      const themed = init(element, theme);
      chartRef.current = themed;
      themed.setOption(resolveThemeTokens(optionRef.current) as EChartsCoreOption, true);
    });
    themeObserver.observe(document.documentElement, { attributes: true, attributeFilter: ['data-theme'] });
    return () => {
      observer.disconnect();
      themeObserver.disconnect();
      chart.dispose();
      chartRef.current = null;
    };
  }, []);

  useEffect(() => { chartRef.current?.setOption(resolveThemeTokens(option) as EChartsCoreOption, true); }, [option]);
  return <div ref={elementRef} aria-hidden="true" style={{ height, width: '100%' }} />;
}
