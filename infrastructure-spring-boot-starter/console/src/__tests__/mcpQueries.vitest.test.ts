import { afterEach, describe, expect, it, vi } from 'vitest';
import { QueryClient } from '@tanstack/react-query';
import { useAuthStore } from '../store/auth';

const api = vi.hoisted(() => ({ getMcpOverview: vi.fn() }));
vi.mock('../api/mcp', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../api/mcp')>();
  return { ...actual, getMcpOverview: api.getMcpOverview };
});

import { getSourcesSessionScope } from '../features/sources/sourcesQueries';
import { mcpKeys, mcpOverviewQueryOptions } from '../features/mcp/mcpQueries';

afterEach(() => {
  vi.clearAllMocks();
  useAuthStore.setState({ token: '', permissions: [], permissionsLoaded: false, sessionExpired: false });
});

describe('MCP query cache', () => {
  it('deduplicates overview reads within a session and changes keys across sessions', async () => {
    useAuthStore.setState({ token: 'session-token', permissions: ['infra:mcp:overview'], permissionsLoaded: true });
    api.getMcpOverview.mockImplementation(() => new Promise((resolve) => {
      setTimeout(() => resolve({ enabled: true }), 5);
    }));

    const scope = getSourcesSessionScope();
    const options = mcpOverviewQueryOptions(scope);
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    const [first, second] = await Promise.all([
      client.fetchQuery({ ...options, staleTime: 30_000 }),
      client.fetchQuery({ ...options, staleTime: 30_000 }),
    ]);

    expect(first).toEqual(second);
    expect(api.getMcpOverview).toHaveBeenCalledTimes(1);
    expect(mcpKeys.overview(scope)).toEqual(options.queryKey);
    expect(mcpKeys.overview(scope + 1)).not.toEqual(options.queryKey);
    client.clear();
  });
});
