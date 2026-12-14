import { queryOptions, useQuery } from '@tanstack/react-query';
import { fetchConnectionsPage } from '../../api/infrastructure';
import type { InfrastructureConnectionVO } from '../../api/infrastructure';
import { queryClient } from '../../api/queryClient';
import { getSourcesSessionScope, sourcesCatalogQueryOptions } from '../sources/sourcesQueries';
import { scanContextOf, toPipelineRow } from './pipelineView';
import type { PipelineRow } from './pipelineView';

const CONNECTION_PAGE_SIZE = 200;

export const pipelineKeys = {
  rows: (scope: number) => ['infrastructure', 'pipeline', scope, 'rows'] as const,
};

export function pipelineRowsQueryOptions(scope = getSourcesSessionScope()) {
  return queryOptions({
    queryKey: pipelineKeys.rows(scope),
    queryFn: async ({ signal }): Promise<{ rows: PipelineRow[]; refreshPolicy: import('../../api/infrastructure').LocatorRefreshPolicy }> => {
      const first = await fetchConnectionsPage({ pageNum: 1, pageSize: CONNECTION_PAGE_SIZE }, signal);
      let records: InfrastructureConnectionVO[] = first.records || [];
      const total = Number(first.total || records.length);
      for (let pageNum = 2; records.length < total && pageNum <= 6; pageNum += 1) {
        const next = await fetchConnectionsPage({ pageNum, pageSize: CONNECTION_PAGE_SIZE }, signal);
        const part = next.records || [];
        if (!part.length) break;
        records = records.concat(part);
      }
      const catalog = await queryClient.fetchQuery({ ...sourcesCatalogQueryOptions(scope), staleTime: 30_000 });
      const scanSources = catalog.sources.map((source) => {
        const parts = String(source.sourceLabel || '').split(' · ');
        return {
        sourceLabel: source.sourceLabel,
        sourceId: source.sourceId,
        scanStatus: source.scanStatus,
        errorCode: source.errorCode,
        lastAttemptAt: source.lastAttemptAt,
        consecutiveFailures: source.consecutiveFailures,
        instanceNames: source.instanceNames ?? null,
        productType: (source.productType || parts[0] || '').trim(),
        environment: (source.environment || parts[1] || '').trim(),
        instanceName: (source.instanceName || parts[2] || '').trim(),
        };
      });
      const rows = records.map((connection) => {
        const context = scanContextOf(connection, scanSources);
        return toPipelineRow(connection, context.matched, context);
      });
      return { rows, refreshPolicy: catalog.refreshPolicy };
    },
  });
}

export function usePipelineRows(enabled: boolean, autoRefresh: boolean) {
  const options = pipelineRowsQueryOptions();
  return useQuery({
    ...options,
    enabled,
    refetchInterval: enabled && autoRefresh ? 60_000 : false,
    refetchIntervalInBackground: false,
  });
}
