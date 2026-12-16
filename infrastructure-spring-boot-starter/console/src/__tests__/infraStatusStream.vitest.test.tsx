import { act, cleanup, renderHook } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { useAuthStore } from '../store/auth';

const transport = vi.hoisted(() => ({ open: vi.fn() }));
vi.mock('@microsoft/fetch-event-source', () => ({ fetchEventSource: transport.open }));

import { useInfraStatusStream } from '../utils/infraStatusStream';

beforeEach(() => {
  vi.useFakeTimers();
  transport.open.mockImplementation(() => new Promise(() => {}));
  useAuthStore.setState({ token: '', sessionExpired: false });
});

afterEach(() => {
  cleanup();
  act(() => useAuthStore.setState({ token: '', sessionExpired: false }));
  vi.advanceTimersByTime(400);
  vi.useRealTimers();
  vi.clearAllMocks();
});

describe('shared infrastructure SSE lifecycle', () => {
  it('waits for a non-empty token before opening the stream', () => {
    const hook = renderHook(() => useInfraStatusStream());
    expect(hook.result.current.status).toBe('idle');
    expect(transport.open).not.toHaveBeenCalled();

    act(() => useAuthStore.setState({ token: '   ' }));
    expect(transport.open).not.toHaveBeenCalled();

    act(() => useAuthStore.setState({ token: 'session-token' }));
    expect(transport.open).toHaveBeenCalledTimes(1);
    expect(transport.open.mock.calls[0][1].headers.Authorization).toBe('Bearer session-token');
  });

  it('does not open the stream while the page is inactive', () => {
    useAuthStore.setState({ token: 'session-token' });
    const hook = renderHook(({ enabled }) => useInfraStatusStream({ enabled }), {
      initialProps: { enabled: false },
    });
    expect(transport.open).not.toHaveBeenCalled();
    hook.rerender({ enabled: true });
    expect(transport.open).toHaveBeenCalledOnce();
  });

  it('reuses the active connection when a route subscribes within 400ms', () => {
    useAuthStore.setState({ token: 'session-token' });
    const first = renderHook(() => useInfraStatusStream());
    const signal: AbortSignal = transport.open.mock.calls[0][1].signal;
    first.unmount();
    act(() => vi.advanceTimersByTime(399));
    expect(signal.aborted).toBe(false);

    const second = renderHook(() => useInfraStatusStream());
    act(() => vi.advanceTimersByTime(401));
    expect(signal.aborted).toBe(false);
    expect(transport.open).toHaveBeenCalledTimes(1);

    second.unmount();
    act(() => vi.advanceTimersByTime(400));
    expect(signal.aborted).toBe(true);
  });

  it('aborts immediately on logout during the route grace period', () => {
    useAuthStore.setState({ token: 'session-token' });
    const hook = renderHook(() => useInfraStatusStream());
    const signal: AbortSignal = transport.open.mock.calls[0][1].signal;
    hook.unmount();
    act(() => useAuthStore.getState().logout());
    expect(signal.aborted).toBe(true);
  });

  it('aborts immediately when the same token becomes expired and waits for recovery', () => {
    useAuthStore.setState({ token: 'session-token' });
    const hook = renderHook(() => useInfraStatusStream());
    const signal: AbortSignal = transport.open.mock.calls[0][1].signal;

    act(() => useAuthStore.setState({ sessionExpired: true }));
    expect(signal.aborted).toBe(true);
    expect(hook.result.current.status).toBe('idle');
    act(() => vi.advanceTimersByTime(30_000));
    expect(transport.open).toHaveBeenCalledTimes(1);

    act(() => useAuthStore.setState({ sessionExpired: false }));
    expect(transport.open).toHaveBeenCalledTimes(2);
  });

  it('keeps an expired session idle even when a token is present', () => {
    useAuthStore.setState({ token: 'session-token', sessionExpired: true });
    const hook = renderHook(() => useInfraStatusStream());
    expect(hook.result.current.status).toBe('idle');
    expect(transport.open).not.toHaveBeenCalled();
  });

  it('aborts on pagehide without waiting for the route grace period', () => {
    useAuthStore.setState({ token: 'session-token' });
    renderHook(() => useInfraStatusStream());
    const signal: AbortSignal = transport.open.mock.calls[0][1].signal;
    act(() => window.dispatchEvent(new Event('pagehide')));
    expect(signal.aborted).toBe(true);
  });
});
