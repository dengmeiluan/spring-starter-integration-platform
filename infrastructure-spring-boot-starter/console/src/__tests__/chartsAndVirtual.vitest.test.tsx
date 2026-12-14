import React from 'react';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { SparklineChart } from '../components/charts/SparklineChart';
import { TrendBarChart } from '../components/charts/TrendBarChart';
import LazyEChart from '../components/charts/LazyEChart';
import { useCellTitleFallback } from '../hooks/useCellTitleFallback';

const chart = vi.hoisted(() => ({
  setOption: vi.fn(),
  resize: vi.fn(),
  dispose: vi.fn(),
}));
const echarts = vi.hoisted(() => ({
  init: vi.fn(() => chart),
  use: vi.fn(),
}));

vi.mock('echarts/core', () => ({ init: echarts.init, use: echarts.use }));
vi.mock('echarts/charts', () => ({ BarChart: {}, HeatmapChart: {}, LineChart: {} }));
vi.mock('echarts/components', () => ({ GridComponent: {}, TooltipComponent: {}, VisualMapComponent: {} }));
vi.mock('echarts/renderers', () => ({ CanvasRenderer: {} }));

function CellTitleHarness() {
  const ref = React.useRef<HTMLDivElement>(null);
  useCellTitleFallback(ref, []);
  React.useLayoutEffect(() => {
    const table = document.createElement('table');
    const body = document.createElement('tbody');
    body.className = 'ant-table-tbody';
    const row = document.createElement('tr');
    const cell = document.createElement('td');
    cell.textContent = 'an overflowing value';
    row.append(cell);
    body.append(row);
    table.append(body);
    ref.current?.append(table);
  }, []);
  return <div ref={ref} />;
}

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
  document.documentElement.removeAttribute('data-theme');
});

describe('lazy charts and table interactions', () => {
  it('loads chart components behind a lazy boundary and preserves accessible labels', async () => {
    render(<TrendBarChart data={[{ date: '2026-12-14', success: 4, failed: 1 }]} ariaLabel="近七天调用" />);
    expect(screen.getByRole('img', { name: '近七天调用' })).toBeInTheDocument();
    await waitFor(() => expect(echarts.init).toHaveBeenCalledTimes(1));
  });

  it('recreates the chart with the current theme token values', async () => {
    class TestResizeObserver {
      observe() {}
      disconnect() {}
    }
    vi.stubGlobal('ResizeObserver', TestResizeObserver);
    vi.stubGlobal('getComputedStyle', () => ({ getPropertyValue: () => '#3765a3' }));
    echarts.init.mockClear();
    render(<LazyEChart option={{ series: [{ type: 'line', data: [1, 2] }] }} height={60} />);
    await waitFor(() => expect(echarts.init).toHaveBeenCalledTimes(1));
    document.documentElement.dataset.theme = 'dark';
    await waitFor(() => expect(echarts.init).toHaveBeenCalledTimes(2));
    expect(chart.dispose).toHaveBeenCalled();
  });

  it('does not measure table cells during document scroll and checks only the hovered cell', () => {
    render(<CellTitleHarness />);
    const cell = screen.getByRole('cell');
    let measurements = 0;
    Object.defineProperty(cell, 'scrollWidth', { configurable: true, get: () => { measurements += 1; return 120; } });
    Object.defineProperty(cell, 'clientWidth', { configurable: true, value: 40 });

    fireEvent.scroll(document);
    expect(measurements).toBe(0);
    fireEvent.pointerOver(cell);
    expect(measurements).toBeGreaterThan(0);
    expect(cell).toHaveAttribute('title', 'an overflowing value');
  });

  it('renders the sparkline with an arbitrary-point tooltip surface', async () => {
    render(<SparklineChart values={[2, 8, 3, 12]} label="延迟采样" />);
    expect(screen.getByRole('img', { name: '延迟采样' })).toBeInTheDocument();
    await waitFor(() => expect(echarts.init).toHaveBeenCalled());
  });
});
