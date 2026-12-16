import { queryOptions, useQuery } from '@tanstack/react-query';
import { getInfrastructureResourceOptions } from '../../api/infrastructure';
import { isRequestCancelled } from '../../api/apiError';
import { getSourcesSessionScope } from '../sources/sourcesQueries';
import { useAuthStore } from '../../store/auth';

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
  useAuthStore((state) => state.token);
  useAuthStore((state) => state.permissions);
  useAuthStore((state) => state.permissionsLoaded);
  useAuthStore((state) => state.permissionsFailed);
  useAuthStore((state) => state.sessionExpired);
  return useQuery({
    ...resourceOptionsQueryOptions(),
    enabled,
    refetchInterval: enabled ? refetchInterval : false,
    refetchIntervalInBackground: false,
  });
}

export function shouldRetryResourceSearch(
  firstError: unknown,
  requestId: number,
  currentRequestId: number,
  active: boolean,
  signal: AbortSignal,
): boolean {
  return active
    && requestId === currentRequestId
    && !signal.aborted
    && !isRequestCancelled(firstError);
}
