import React from 'react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, renderHook, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { useAuthStore } from '../store/auth';

const api = vi.hoisted(() => ({
  listConfigNamespaces: vi.fn(),
  listConfigNamespaceCounts: vi.fn(),
  listConfigEntries: vi.fn(),
  listConfigGroups: vi.fn(),
  getConfigContent: vi.fn(),
  listConfigHistory: vi.fn(),
  getConfigHistoryContent: vi.fn(),
  diffConfig: vi.fn(),
}));

vi.mock('../api/configCenter', () => api);

import {
  configCenterKeys,
  configContentQueryOptions,
  useConfigCenterCatalog,
} from '../features/config-center/configCenterQueries';

const createWrapper = () => {
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false } },
  });
  const wrapper = ({ children }: { children: React.ReactNode }) => (
    <QueryClientProvider client={client}>{children}</QueryClientProvider>
  );
  return { client, wrapper };
};

afterEach(() => {
  vi.clearAllMocks();
  useAuthStore.setState({
    token: '',
    permissions: [],
    permissionsLoaded: false,
    sessionExpired: false,
  });
});

describe('config center query catalog', () => {
  it('isolates session, namespace, filter, and history coordinates in query keys', () => {
    const firstScope = 1;
    const secondScope = 2;

    expect(configCenterKeys.namespaces(firstScope)).not.toEqual(configCenterKeys.namespaces(secondScope));
    expect(configCenterKeys.entries(firstScope, 'qa', null, '')).not.toEqual(
      configCenterKeys.entries(firstScope, 'uat', null, ''),
    );
    expect(configCenterKeys.entries(firstScope, 'qa', 'DEFAULT_GROUP', '')).not.toEqual(
      configCenterKeys.entries(firstScope, 'qa', null, ''),
    );
    expect(configCenterKeys.content(firstScope, 'qa', 'DEFAULT_GROUP', 'app.yml'))
      .not.toEqual(configCenterKeys.content(firstScope, 'qa', 'DEFAULT_GROUP', 'other.yml'));
    expect(configCenterKeys.history(firstScope, 'qa', 'DEFAULT_GROUP', 'app.yml', 0, 10))
      .not.toEqual(configCenterKeys.history(firstScope, 'qa', 'DEFAULT_GROUP', 'app.yml', 1, 10));
  });

  it('loads catalog data using scoped filters and abort signals', async () => {
    api.listConfigNamespaces.mockResolvedValue([{ namespaceId: 'qa', namespaceName: 'qa', environment: 'qa', configCount: 2, scope: 'ALL' }]);
    api.listConfigNamespaceCounts.mockResolvedValue({ qa: 2 });
    api.listConfigGroups.mockResolvedValue([{ namespaceId: 'qa', group: 'DEFAULT_GROUP', configCount: 1, staleAfterMillis: 0 }]);
    api.listConfigEntries.mockResolvedValue({ records: [{ dataId: 'app.yml', group: 'DEFAULT_GROUP', format: 'yaml', publicGroup: false, sizeBytes: 4 }], total: 1 });
    const { wrapper } = createWrapper();

    const { result } = renderHook(() => useConfigCenterCatalog({
      namespaceId: 'qa',
      group: 'DEFAULT_GROUP',
      keyword: 'app',
      groupFilter: 'DEFAULT',
      enabled: true,
    }), { wrapper });

    await waitFor(() => expect(result.current.entriesQuery.data?.length).toBe(1));
    expect(api.listConfigEntries).toHaveBeenCalledWith(expect.objectContaining({
      namespaceId: 'qa', group: 'DEFAULT_GROUP', keyword: 'app', pageNum: 1, pageSize: 200,
      signal: expect.any(AbortSignal),
    }));
    expect(api.listConfigGroups).toHaveBeenCalledWith('DEFAULT', expect.objectContaining({
      signal: expect.any(AbortSignal),
    }));
  });

  it('uses the server refresh flag and refetches config entries on explicit refresh', async () => {
    api.listConfigNamespaces.mockResolvedValue([{ namespaceId: 'qa', namespaceName: 'qa', environment: 'qa', configCount: 0, scope: 'ALL' }]);
    api.listConfigNamespaceCounts.mockResolvedValue({ qa: 0 });
    api.listConfigGroups.mockResolvedValue([]);
    api.listConfigEntries.mockResolvedValue({ records: [], total: 0 });
    const { wrapper } = createWrapper();

    const { result } = renderHook(() => useConfigCenterCatalog({ namespaceId: 'qa', enabled: true }), { wrapper });
    await waitFor(() => expect(result.current.entriesQuery.isSuccess).toBe(true));

    await act(async () => {
      await result.current.refreshGroups();
      await result.current.refreshCounts();
      await result.current.refreshEntries();
    });

    expect(api.listConfigGroups).toHaveBeenLastCalledWith(undefined, expect.objectContaining({ refresh: true }));
    expect(api.listConfigNamespaceCounts).toHaveBeenLastCalledWith(expect.objectContaining({ refresh: true }));
    expect(api.listConfigEntries).toHaveBeenCalledTimes(2);
  });

  it('uses a session scope in detail keys without putting the bearer token in the key', () => {
    useAuthStore.setState({ token: 'secret-session-token', permissions: ['infra:config:view'] });
    const options = configContentQueryOptions(
      42,
      { namespaceId: 'qa', group: 'DEFAULT_GROUP', dataId: 'app.yml' },
    );
    expect(JSON.stringify(options.queryKey)).not.toContain('secret-session-token');
    expect(options.queryKey).toContain(42);
  });
});
