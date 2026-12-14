import { act, renderHook } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { notify, notifyPromise } from '../components/notice';
import { useColumnPrefs } from '../features/table-align/useColumnPrefs';
import type { ColumnDef, TablePrefs } from '../features/tablePrefs';
import { formatDateTime, formatDateTimeMinute } from '../utils/datetime';
import { useConsolePrefsStore } from '../store/consolePrefs.ts';

const sonner = vi.hoisted(() => {
  const toast = Object.assign(vi.fn(), {
    info: vi.fn(),
    success: vi.fn(),
    warning: vi.fn(),
    error: vi.fn(),
    promise: vi.fn(),
  });
  return { toast };
});

vi.mock('sonner', () => sonner);

describe('notice adapter', () => {
  it('routes each tone to its matching sonner method', () => {
    notify('Failed', { tone: 'error' });
    notify('Saved', { tone: 'success' });
    notify('Connected', { tone: 'info' });

    expect(sonner.toast.error).toHaveBeenCalledWith('Failed', expect.any(Object));
    expect(sonner.toast.success).toHaveBeenCalledWith('Saved', expect.any(Object));
    expect(sonner.toast.info).toHaveBeenCalledWith('Connected', expect.any(Object));
  });

  it('shows promise lifecycle messages and returns the original result', async () => {
    const operation = Promise.resolve('complete');
    const result = await notifyPromise(operation, {
      loading: 'Working',
      success: 'Done',
      error: 'Failed',
    });

    expect(sonner.toast.promise).toHaveBeenCalledWith(operation, {
      loading: 'Working',
      success: 'Done',
      error: 'Failed',
    });
    expect(result).toBe('complete');
  });
});

describe('console preference store', () => {
  beforeEach(() => {
    localStorage.clear();
    useConsolePrefsStore.setState({
      theme: 'light',
      chromeCollapsed: {},
      drawerWidths: {},
      panelSplitWidths: {},
      tablePrefs: {},
      expanded: {},
    });
    useConsolePrefsStore.persist.clearStorage();
  });

  afterEach(() => {
    useConsolePrefsStore.persist.clearStorage();
  });

  it('persists preference categories under one versioned storage key', () => {
    act(() => {
      useConsolePrefsStore.getState().setTheme('dark');
      useConsolePrefsStore.getState().setDrawerWidth('drawer', 812);
      useConsolePrefsStore.getState().setPanelSplitWidth('panel', 360);
      useConsolePrefsStore.getState().setExpanded('detail', true);
    });

    const stored = JSON.parse(localStorage.getItem('infra.console.prefs.v1') || '{}');
    expect(stored.version).toBe(1);
    expect(stored.state).toMatchObject({
      theme: 'dark',
      drawerWidths: { drawer: 812 },
      panelSplitWidths: { panel: 360 },
      expanded: { detail: true },
    });
    expect(localStorage.length).toBe(1);
  });

  it('keeps column widths, order, and freeze count when visibility changes', () => {
    const columns: ColumnDef[] = [
      { key: 'name', title: 'Name', width: 180, visible: true, fixed: 'left' },
      { key: 'status', title: 'Status', width: 120, visible: true },
    ];
    const prefs: TablePrefs = {
      columns,
      density: 'compact',
      widths: { status: 220 },
      order: ['status', 'name'],
      freezeN: 2,
    };
    let applied: TablePrefs = prefs;
    const { result } = renderHook(() => useColumnPrefs(
      columns,
      applied,
      (next) => { applied = next; },
      () => prefs,
    ));

    act(() => result.current.toggleColumnVisibility(['name']));

    expect(applied).toMatchObject({
      density: 'compact',
      widths: { status: 220 },
      order: ['status', 'name'],
      freezeN: 2,
    });
    expect(applied.columns.find((column) => column.key === 'status')?.visible).toBe(false);
  });
});

describe('datetime adapter', () => {
  it('uses the same hyphenated local timestamp format at both precisions', () => {
    expect(formatDateTime('2026-02-03T04:05:06')).toBe('2026-02-03 04:05:06');
    expect(formatDateTimeMinute('2026-02-03T04:05:06')).toBe('2026-02-03 04:05');
  });
});
