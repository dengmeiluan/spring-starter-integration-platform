import { queryOptions, useQuery } from '@tanstack/react-query';
import { fetchConnectionsPage } from '../../api/infrastructure';
import type { InfrastructureConnectionPageQuery } from '../../api/infrastructure';
import { getSourcesSessionScope } from '../sources/sourcesQueries';

export const connectionsKeys = {
  page: (scope: number, params: InfrastructureConnectionPageQuery) => [
    'infrastructure', 'connections', scope, params,
  ] as const,
};

export function connectionsPageQueryOptions(params: InfrastructureConnectionPageQuery, scope = getSourcesSessionScope()) {
  return queryOptions({
    queryKey: connectionsKeys.page(scope, params),
    queryFn: ({ signal }) => fetchConnectionsPage(params, signal),
  });
}

export function useConnectionsPage(params: InfrastructureConnectionPageQuery, enabled: boolean, intervalMs = 0) {
  return useQuery({
    ...connectionsPageQueryOptions(params),
    enabled,
    refetchInterval: enabled && intervalMs > 0 ? intervalMs : false,
    refetchIntervalInBackground: false,
  });
}
