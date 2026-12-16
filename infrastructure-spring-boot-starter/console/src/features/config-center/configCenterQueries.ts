import { queryOptions, useQuery, useQueryClient } from '@tanstack/react-query';
import { useMemo } from 'react';
import { useCallback } from 'react';
import {
  diffConfig,
  getConfigContent,
  getConfigHistoryContent,
  listConfigEntries,
  listConfigGroups,
  listConfigHistory,
  listConfigNamespaces,
  listConfigNamespaceCounts,
  type ConfigContentWithEtag,
  type ConfigDiff,
  type ConfigEntry,
  type ConfigGroupRef,
  type ConfigHistoryPage,
  type ConfigNamespace,
} from '../../api/configCenter';
import { useAuthStore } from '../../store/auth';

const CONFIG_PAGE_SIZE = 200;
const CONFIG_MAX_PAGES = 30;

let previousSessionIdentity = '';
let sessionScope = 0;

/**
 * Returns an opaque monotonically increasing cache scope for the current auth context.
 * Tokens and permission values are used only to detect a session change and never enter
 * a query key, persisted storage, or Devtools-visible cache metadata.
 */
export function getConfigCenterSessionScope(): number {
  const { token, permissions, permissionsLoaded, sessionExpired } = useAuthStore.getState();
  const permissionIdentity = [...permissions].sort().join('\u0000');
  const identity = `${token}\u0001${permissionIdentity}\u0001${permissionsLoaded}\u0001${sessionExpired}`;
  if (identity !== previousSessionIdentity) {
    previousSessionIdentity = identity;
    sessionScope += 1;
  }
  return sessionScope;
}

/** Subscribe to auth fields so a session/permission transition switches the cache key. */
export function useConfigCenterSessionScope(): number {
  useAuthStore((state) => state.token);
  useAuthStore((state) => state.permissions);
  useAuthStore((state) => state.permissionsLoaded);
  useAuthStore((state) => state.sessionExpired);
  return getConfigCenterSessionScope();
}

export const configCenterKeys = {
  root: (scope: number) => ['config-center', scope] as const,
  namespaces: (scope: number) => [...configCenterKeys.root(scope), 'namespaces'] as const,
  counts: (scope: number, namespaceIds: readonly string[]) => [
    ...configCenterKeys.root(scope), 'counts', [...namespaceIds].sort(),
  ] as const,
  groups: (scope: number, keyword: string) => [...configCenterKeys.root(scope), 'groups', keyword] as const,
  entries: (scope: number, namespaceId: string, group: string | null, keyword: string) => [
    ...configCenterKeys.root(scope), 'entries', namespaceId, group ?? '', keyword,
  ] as const,
  content: (scope: number, namespaceId: string, group: string, dataId: string) => [
    ...configCenterKeys.root(scope), 'content', namespaceId, group, dataId,
  ] as const,
  history: (scope: number, namespaceId: string, group: string, dataId: string, pageNum: number, pageSize: number) => [
    ...configCenterKeys.root(scope), 'history', namespaceId, group, dataId, pageNum, pageSize,
  ] as const,
  historyContent: (scope: number, namespaceId: string, group: string, dataId: string, nid: string) => [
    ...configCenterKeys.root(scope), 'history-content', namespaceId, group, dataId, nid,
  ] as const,
  diff: (scope: number, input: {
    leftNamespaceId: string;
    leftGroup: string;
    leftDataId: string;
    rightNamespaceId: string;
    rightGroup?: string;
    rightDataId?: string;
  }) => [...configCenterKeys.root(scope), 'diff', input] as const,
};

export function configNamespacesQueryOptions(scope: number) {
  return queryOptions({
    queryKey: configCenterKeys.namespaces(scope),
    queryFn: ({ signal }) => listConfigNamespaces({ signal }),
    retry: false,
  });
}

export function configNamespaceCountsQueryOptions(
  scope: number,
  namespaces: readonly ConfigNamespace[],
  refresh = false,
) {
  const namespaceIds = namespaces.map(({ namespaceId }) => namespaceId);
  return queryOptions({
    queryKey: configCenterKeys.counts(scope, namespaceIds),
    queryFn: async ({ signal }) => {
      const missing = namespaces.filter((item) => item.configCount < 0);
      const counts: Record<string, number> = Object.fromEntries(
        namespaces.filter((item) => item.configCount >= 0)
          .map((item) => [item.namespaceId, item.configCount]),
      );
      if (!missing.length && !refresh) {
        return counts;
      }

      let batch: Record<string, number> | null = null;
      try {
        batch = await listConfigNamespaceCounts({ refresh, signal });
      } catch {
        if (signal.aborted) {
          throw new DOMException('The request was cancelled', 'AbortError');
        }
      }

      Object.entries(batch ?? {}).forEach(([namespaceId, count]) => {
        if (typeof count === 'number' && count >= 0) {
          counts[namespaceId] = count;
        }
      });

      const unresolved = missing.filter((item) => {
        const count = batch?.[item.namespaceId];
        if (typeof count === 'number' && count >= 0) {
          counts[item.namespaceId] = count;
          return false;
        }
        return true;
      });
      const fallbackCounts = await Promise.all(unresolved.map(async ({ namespaceId }) => {
        try {
          const page = await listConfigEntries({ namespaceId, pageNum: 1, pageSize: 1, signal });
          return [namespaceId, page.total] as const;
        } catch {
          if (signal.aborted) {
            throw new DOMException('The request was cancelled', 'AbortError');
          }
          return null;
        }
      }));
      if (signal.aborted) {
        throw new DOMException('The request was cancelled', 'AbortError');
      }
      fallbackCounts.forEach((result) => {
        if (result) {
          counts[result[0]] = result[1];
        }
      });
      return counts;
    },
    enabled: namespaces.length > 0,
    retry: false,
  });
}

export function configGroupsQueryOptions(scope: number, keyword = '', refresh = false) {
  const normalizedKeyword = keyword.trim();
  return queryOptions({
    queryKey: configCenterKeys.groups(scope, normalizedKeyword),
    queryFn: ({ signal }) => listConfigGroups(normalizedKeyword || undefined, { refresh, signal }),
    retry: false,
  });
}

export function configEntriesQueryOptions(
  scope: number,
  params: { namespaceId: string; group?: string | null; keyword?: string },
) {
  const group = params.group || null;
  const keyword = params.keyword?.trim() ?? '';
  return queryOptions({
    queryKey: configCenterKeys.entries(scope, params.namespaceId, group, keyword),
    queryFn: async ({ signal }) => {
      const fetchPage = (pageNum: number) => listConfigEntries({
        namespaceId: params.namespaceId,
        ...(group ? { group } : {}),
        ...(keyword ? { keyword } : {}),
        pageNum,
        pageSize: CONFIG_PAGE_SIZE,
        signal,
      });
      const first = await fetchPage(1);
      const pageCount = Math.min(
        CONFIG_MAX_PAGES,
        Math.max(1, Math.ceil(first.total / CONFIG_PAGE_SIZE)),
      );
      if (pageCount <= 1 || first.records.length < CONFIG_PAGE_SIZE) {
        return first.records;
      }
      const rest = await Promise.all(
        Array.from({ length: pageCount - 1 }, (_, index) => fetchPage(index + 2)),
      );
      return first.records.concat(...rest.map((page) => page.records));
    },
    enabled: Boolean(params.namespaceId),
    retry: false,
  });
}

export function configContentQueryOptions(
  scope: number,
  params: { namespaceId: string; group: string; dataId: string; suppressGlobalError?: boolean },
) {
  return queryOptions<ConfigContentWithEtag>({
    queryKey: configCenterKeys.content(scope, params.namespaceId, params.group, params.dataId),
    queryFn: ({ signal }) => getConfigContent({ ...params, signal }),
    enabled: Boolean(params.namespaceId && params.dataId),
    staleTime: 0,
    retry: false,
  });
}

export function configHistoryQueryOptions(
  scope: number,
  params: { namespaceId: string; group: string; dataId: string; pageNum: number; pageSize: number },
) {
  return queryOptions<ConfigHistoryPage>({
    queryKey: configCenterKeys.history(
      scope, params.namespaceId, params.group, params.dataId, params.pageNum, params.pageSize,
    ),
    queryFn: ({ signal }) => listConfigHistory({ ...params, signal }),
    enabled: Boolean(params.namespaceId && params.dataId),
    retry: false,
  });
}

export function configHistoryContentQueryOptions(
  scope: number,
  params: { namespaceId: string; group: string; dataId: string; nid: string },
) {
  return queryOptions({
    queryKey: configCenterKeys.historyContent(
      scope, params.namespaceId, params.group, params.dataId, params.nid,
    ),
    queryFn: ({ signal }) => getConfigHistoryContent({ ...params, signal }),
    enabled: Boolean(params.namespaceId && params.dataId && params.nid),
    retry: false,
  });
}

export function configDiffQueryOptions(
  scope: number,
  params: {
    leftNamespaceId: string;
    leftGroup: string;
    leftDataId: string;
    rightNamespaceId: string;
    rightGroup?: string;
    rightDataId?: string;
  },
) {
  return queryOptions<ConfigDiff>({
    queryKey: configCenterKeys.diff(scope, params),
    queryFn: ({ signal }) => diffConfig({ ...params, signal }),
    enabled: Boolean(params.leftNamespaceId && params.rightNamespaceId && params.leftDataId),
    retry: false,
  });
}

export function useConfigCenterCatalog({
  namespaceId,
  group,
  keyword,
  groupFilter,
  groupsEnabled = true,
  enabled = true,
}: {
  namespaceId: string | null;
  group?: string | null;
  keyword?: string;
  groupFilter?: string;
  groupsEnabled?: boolean;
  enabled?: boolean;
}) {
  const queryClient = useQueryClient();
  const scope = useConfigCenterSessionScope();
  const namespacesQuery = useQuery({ ...configNamespacesQueryOptions(scope), enabled });
  const namespaces = useMemo(() => namespacesQuery.data ?? [], [namespacesQuery.data]);
  const countsQuery = useQuery({
    ...configNamespaceCountsQueryOptions(scope, namespaces),
    enabled: enabled && namespaces.length > 0,
  });
  const groupsQuery = useQuery({
    ...configGroupsQueryOptions(scope, groupFilter ?? ''),
    enabled: enabled && groupsEnabled,
  });
  const entriesQuery = useQuery({
    ...configEntriesQueryOptions(scope, {
      namespaceId: namespaceId ?? '',
      group,
      keyword,
    }),
    enabled: enabled && Boolean(namespaceId),
  });

  const namespaceGroups: Record<string, Array<[string, number]>> = {};
  const entriesByKey = queryClient.getQueriesData<ConfigEntry[]>({
    queryKey: [...configCenterKeys.root(scope), 'entries'],
  });
  for (const [key, entries] of entriesByKey) {
    const [, , , entryNamespaceId, group, keywordValue] = key;
    if (group || keywordValue || typeof entryNamespaceId !== 'string' || !entries) {
      continue;
    }
    const counts = new Map<string, number>();
    entries.forEach((entry) => counts.set(entry.group, (counts.get(entry.group) ?? 0) + 1));
    namespaceGroups[entryNamespaceId] = Array.from(counts.entries())
      .sort((left, right) => left[0].localeCompare(right[0]));
  }

  const refreshGroups = useCallback(async () => {
    const options = configGroupsQueryOptions(scope, groupFilter ?? '', true);
    await queryClient.cancelQueries({ queryKey: options.queryKey, exact: true });
    return queryClient.fetchQuery({ ...options, staleTime: 0 });
  }, [groupFilter, queryClient, scope]);
  const refreshCounts = useCallback(async () => {
    const options = configNamespaceCountsQueryOptions(scope, namespaces, true);
    await queryClient.cancelQueries({ queryKey: options.queryKey, exact: true });
    return queryClient.fetchQuery({ ...options, staleTime: 0 });
  }, [namespaces, queryClient, scope]);
  const refreshEntries = useCallback(async () => {
    if (!namespaceId) {
      return [];
    }
    const options = configEntriesQueryOptions(scope, { namespaceId, group, keyword });
    await queryClient.cancelQueries({ queryKey: options.queryKey, exact: true });
    return queryClient.fetchQuery({ ...options, staleTime: 0 });
  }, [group, keyword, namespaceId, queryClient, scope]);
  const refreshNamespaces = useCallback(() => namespacesQuery.refetch(), [namespacesQuery]);

  return {
    scope,
    namespacesQuery,
    namespaces,
    countsQuery,
    namespaceCounts: countsQuery.data ?? {},
    groupsQuery,
    groups: groupsQuery.data ?? [] as ConfigGroupRef[],
    entriesQuery,
    entries: entriesQuery.data ?? [] as ConfigEntry[],
    namespaceGroups,
    refreshGroups,
    refreshCounts,
    refreshEntries,
    refreshNamespaces,
  };
}
