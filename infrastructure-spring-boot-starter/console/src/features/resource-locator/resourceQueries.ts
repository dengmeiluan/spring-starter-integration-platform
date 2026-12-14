import { queryOptions, useQuery } from '@tanstack/react-query';
import { getInfrastructureResourceOptions } from '../../api/infrastructure';
import { getSourcesSessionScope } from '../sources/sourcesQueries';

export const resourceKeys = {
  options: (scope: number) => ['infrastructure', 'resource-options', scope] as const,
};

export function resourceOptionsQueryOptions(scope = getSourcesSessionScope()) {
  return queryOptions({
    queryKey: resourceKeys.options(scope),
    queryFn: ({ signal }) => getInfrastructureResourceOptions(signal),
  });
}

export function useResourceOptions(enabled: boolean, refetchInterval?: number) {
  return useQuery({
    ...resourceOptionsQueryOptions(),
    enabled,
    refetchInterval: enabled ? refetchInterval : false,
    refetchIntervalInBackground: false,
  });
}
