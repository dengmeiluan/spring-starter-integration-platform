import { afterEach, describe, expect, it, vi } from 'vitest';
import React from 'react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { renderHook } from '@testing-library/react';
import { useAuthStore } from '../store/auth';

const api = vi.hoisted(() => ({ getLocatorSourcesWithPolicy: vi.fn() }));
vi.mock('../api/infrastructure', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../api/infrastructure')>();
  return { ...actual, getLocatorSourcesWithPolicy: api.getLocatorSourcesWithPolicy };
});

import {
  getSourcesSessionScope,
  sourcesCatalogQueryOptions,
  sourcesKeys,
  useSourcesCatalog,
} from '../features/sources/sourcesQueries';
import { useResourceOptions } from '../features/resource-locator/resourceQueries';
import { infraStreamHeaders, infraStreamRetryDelay, validateInfraStreamResponse } from '../utils/infraStatusStream';

afterEach(() => {
  vi.clearAllMocks();
  useAuthStore.setState({ token: '', permissions: [], permissionsLoaded: false, sessionExpired: false });
});

describe('SSE resumption and shared query cache', () => {
  it('sends the most recent event id in the reconnect headers', () => {
    expect(infraStreamHeaders('session-token', 'event-42')).toEqual({
      Accept: 'text/event-stream',
      Authorization: 'Bearer session-token',
      'Last-Event-ID': 'event-42',
    });
    expect(infraStreamHeaders('session-token')['Last-Event-ID']).toBeUndefined();
  });

  it('applies bounded jitter to the exponential reconnect schedule', () => {
    expect(infraStreamRetryDelay(0, () => 0)).toBe(1600);
    expect(infraStreamRetryDelay(1, () => 0.5)).toBe(5000);
    expect(infraStreamRetryDelay(9, () => 1)).toBe(36000);
  });

  it('marks the authenticated session expired synchronously on HTTP 401', () => {
    useAuthStore.setState({ token: 'session-token', sessionExpired: false });
    expect(() => validateInfraStreamResponse(new Response(null, {
      status: 401,
      headers: { 'content-type': 'application/json' },
    }))).toThrow('HTTP 401');
    expect(useAuthStore.getState().sessionExpired).toBe(true);
  });

  it('deduplicates the shared sources request under the session-scoped query key', async () => {
    useAuthStore.setState({ token: 'session-token', permissions: ['infra:resource-locator:view'], permissionsLoaded: true });
    api.getLocatorSourcesWithPolicy.mockImplementation(() => new Promise((resolve) => {
      setTimeout(() => resolve({ sources: [], refreshPolicy: { known: true } }), 5);
    }));
    const scope = getSourcesSessionScope();
    const options = sourcesCatalogQueryOptions(scope);
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });

    const [first, second] = await Promise.all([
      client.fetchQuery({ ...options, staleTime: 30_000 }),
      client.fetchQuery({ ...options, staleTime: 30_000 }),
    ]);

    expect(first).toEqual(second);
    expect(api.getLocatorSourcesWithPolicy).toHaveBeenCalledTimes(1);
    expect(sourcesKeys.catalog(scope)).toEqual(options.queryKey);
    expect(sourcesKeys.catalog(scope + 1)).not.toEqual(options.queryKey);
    client.clear();
  });

  it('does not start the resource source catalog while auth hydration is incomplete', () => {
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    const wrapper = ({ children }: { children: React.ReactNode }) => React.createElement(
      QueryClientProvider,
      { client },
      children,
    );
    renderHook(() => useSourcesCatalog(false), { wrapper });
    expect(api.getLocatorSourcesWithPolicy).not.toHaveBeenCalled();
    client.clear();
  });

  it('waits for auth hydration before starting the enabled source catalog', async () => {
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    const wrapper = ({ children }: { children: React.ReactNode }) => React.createElement(
      QueryClientProvider,
      { client },
      children,
    );
    const hook = renderHook(() => useSourcesCatalog(
      useAuthStore.getState().permissionsLoaded && !useAuthStore.getState().permissionsFailed,
    ), { wrapper });
    expect(api.getLocatorSourcesWithPolicy).not.toHaveBeenCalled();
    await hook.rerender();
    useAuthStore.getState().applySessionPermissions(['infra:resource-locator:view']);
    hook.rerender();
    await vi.waitFor(() => expect(api.getLocatorSourcesWithPolicy).toHaveBeenCalledOnce());
    hook.unmount();
    client.clear();
  });

  it('updates resource option scope when auth permissions change', async () => {
    const resourceApi = await import('../api/infrastructure');
    const optionsSpy = vi.spyOn(resourceApi, 'getInfrastructureResourceOptions').mockResolvedValue({} as never);
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    const wrapper = ({ children }: { children: React.ReactNode }) => React.createElement(
      QueryClientProvider,
      { client },
      children,
    );
    useAuthStore.setState({ token: 'session-token', permissionsLoaded: true, permissionsFailed: false });
    const hook = renderHook(() => useResourceOptions(true), { wrapper });
    await vi.waitFor(() => expect(optionsSpy).toHaveBeenCalledOnce());
    useAuthStore.setState({ permissions: ['infra:resource-locator:view'] });
    hook.rerender();
    await vi.waitFor(() => expect(optionsSpy).toHaveBeenCalledTimes(2));
    hook.unmount();
    optionsSpy.mockRestore();
    client.clear();
  });

  it('does not retry a cancelled resource search request', async () => {
    const { shouldRetryResourceSearch } = await import('../features/resource-locator/resourceQueries');
    const controller = new AbortController();
    controller.abort();
    expect(shouldRetryResourceSearch({ name: 'CanceledError', code: 'ERR_CANCELED' }, 2, 2, true, controller.signal)).toBe(false);
  });
});
