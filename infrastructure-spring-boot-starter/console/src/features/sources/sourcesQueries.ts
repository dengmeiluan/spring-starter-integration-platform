import { queryOptions, useQuery } from '@tanstack/react-query';
import { getLocatorSourcesWithPolicy } from '../../api/infrastructure';
import type { LocatorRefreshPolicy, ResourceSourceDescriptor } from '../../api/infrastructure';
import { useAuthStore } from '../../store/auth';

let previousIdentity = '';
let sessionScope = 0;

export function getSourcesSessionScope(): number {
  const { token, permissions, permissionsLoaded, permissionsFailed, sessionExpired } = useAuthStore.getState();
  const identity = `${token}\u0001${[...permissions].sort().join('\u0000')}\u0001${permissionsLoaded}\u0001${permissionsFailed}\u0001${sessionExpired}`;
  if (identity !== previousIdentity) {
    previousIdentity = identity;
    sessionScope += 1;
  }
  return sessionScope;
}

export const sourcesKeys = {
  root: (scope: number) => ['infrastructure', 'sources', scope] as const,
  catalog: (scope: number) => [...sourcesKeys.root(scope), 'catalog'] as const,
};

export interface SourcesCatalog {
  sources: ResourceSourceDescriptor[];
  refreshPolicy: LocatorRefreshPolicy;
}

export function sourcesCatalogQueryOptions(scope = getSourcesSessionScope()) {
  return queryOptions({
    queryKey: sourcesKeys.catalog(scope),
    queryFn: ({ signal }): Promise<SourcesCatalog> => getLocatorSourcesWithPolicy(signal),
  });
}

export function useSourcesCatalog(enabled: boolean) {
  useAuthStore((state) => state.token);
  useAuthStore((state) => state.permissions);
  useAuthStore((state) => state.permissionsLoaded);
  useAuthStore((state) => state.permissionsFailed);
  useAuthStore((state) => state.sessionExpired);
  return useQuery({ ...sourcesCatalogQueryOptions(), enabled });
}
