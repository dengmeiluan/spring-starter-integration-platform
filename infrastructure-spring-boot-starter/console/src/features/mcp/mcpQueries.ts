import { queryOptions } from '@tanstack/react-query';
import {
  getMcpOverview,
  getMcpUsageTrend,
  listMcpKeyCalls,
  listMcpKeys,
} from '../../api/mcp';
import { getSourcesSessionScope } from '../sources/sourcesQueries';

export type McpCallQueryParams = Omit<Parameters<typeof listMcpKeyCalls>[0], 'signal'>;

export const mcpKeys = {
  root: (scope: number) => ['infrastructure', 'mcp', scope] as const,
  overview: (scope: number) => [...mcpKeys.root(scope), 'overview'] as const,
  keys: (scope: number) => [...mcpKeys.root(scope), 'keys'] as const,
  calls: (scope: number, params: McpCallQueryParams) => [...mcpKeys.root(scope), 'calls', params] as const,
  usage: (scope: number, keyId?: string | null) => [...mcpKeys.root(scope), 'usage', keyId ?? 'all', 7] as const,
};

export function mcpOverviewQueryOptions(scope = getSourcesSessionScope()) {
  return queryOptions({
    queryKey: mcpKeys.overview(scope),
    queryFn: ({ signal }) => getMcpOverview(signal),
  });
}

export function mcpKeysQueryOptions(scope = getSourcesSessionScope()) {
  return queryOptions({
    queryKey: mcpKeys.keys(scope),
    queryFn: ({ signal }) => listMcpKeys(signal),
  });
}

export function mcpCallsQueryOptions(params: McpCallQueryParams, scope = getSourcesSessionScope()) {
  return queryOptions({
    queryKey: mcpKeys.calls(scope, params),
    queryFn: ({ signal }) => listMcpKeyCalls({ ...params, signal }),
  });
}

export function mcpUsageQueryOptions(keyId?: string | null, scope = getSourcesSessionScope()) {
  return queryOptions({
    queryKey: mcpKeys.usage(scope, keyId),
    queryFn: ({ signal }) => getMcpUsageTrend({ keyId: keyId || undefined, days: 7, signal }),
  });
}

