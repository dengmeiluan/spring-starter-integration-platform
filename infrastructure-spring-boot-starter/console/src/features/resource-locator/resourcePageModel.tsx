import { Tooltip } from 'antd';
import type { InfrastructureProductType,InfrastructureProviderType,InfrastructureResourceOptionsVO,InfrastructureResourceQuery,ResourceSourceDescriptor } from '../../api/infrastructure';
import { STRUCTURE_FILTER_OPTIONS } from './resourceLocatorView';
export const CONFIG_PERMISSION = 'infra:resource-locator:config';

export const CONNECTION_CENTER_PATH = '/infrastructure/connections';

export const LOCATOR_URL_KEYS = [
  'q', 'mode', 'env', 'product', 'type', 'structure', 'health', 'source',
  'sort', 'dir', 'parent', 'page', 'size',
];

export interface DrawerNavEntry {
  resourceKey: string;
  resourceName: string;
  resourceType: string;
  environment?: string | null;
}

export interface InlineRedisProbeTarget {
  connectionId: string;
  displayName: string;
  endpointSummary?: string | null;
}

export const envDisplayName = (env: string): string => {
  const s = env.trim().toLowerCase();
  if (s === 'prod' || s === 'prd' || s === 'production') return '生产';
  if (s === 'uat') return 'UAT';
  if (s === 'qa') return 'QA';
  if (s === 'dev') return 'DEV';
  return env.toUpperCase();
};

export const envPriority = (env: string): number => {
  const s = env.trim().toLowerCase();
  if (s === 'prod' || s === 'prd' || s === 'production') return 0;
  if (s === 'uat') return 1;
  if (s === 'qa' || s === 'test' || s === 'sit') return 2;
  if (s === 'dev') return 3;
  return 4;
};

export const EMPTY_OPTIONS: InfrastructureResourceOptionsVO = {
  environments: [],
  productTypes: [],
  resourceTypes: [],
  productionAvailable: false,
  refreshSources: [],
  catalogUpdatedAt: null,
  catalogOrigin: 'REAL',
};

export const valueOptions = <T extends string>(values: T[]) => values.map((value) => ({
  label: value,
  value,
}));

export function collapsedTagSummary<T>(
  values: readonly T[],
  labelOf: (value: T) => string,
) {
  return (omitted: { label?: unknown }[]) => (
    <Tooltip title={values.length ? values.map((value) => labelOf(value)).join('、') : undefined}>
      <span>+{omitted.length}</span>
    </Tooltip>
  );
}

export const structureStatusLabel = (value: unknown) => (
  STRUCTURE_FILTER_OPTIONS.find((option) => option.value === value)?.label ?? String(value)
);

export const SOURCE_KEYWORD_MODE_LABEL: Record<ResourceSourceDescriptor['keywordMode'], string> = {
  contains: '包含',
  glob: '通配',
  regex: '正则',
};

export type ResourceDetailTabKey = 'locations' | 'structure' | 'definition' | 'panels' | 'sources';

export interface RefreshSourceCoordinate {
  environment: string;
  providerType: InfrastructureProviderType;
  productType: InfrastructureProductType;
  registrationAlias: string;
}

export const STALE_QUERY_KEYS = [
  'keyword', 'matchMode', 'parentPath', 'environments', 'productTypes',
  'resourceTypes', 'structureStatuses', 'locationHealth', 'sourceIds',
] as const;

export function staleQueryFingerprint(query: Pick<InfrastructureResourceQuery, typeof STALE_QUERY_KEYS[number]>): string {
  return STALE_QUERY_KEYS.map((key) => {
    const value = query[key];
    return Array.isArray(value) ? [...value].sort().join(',') : (value ?? '');
  }).join('|');
}

export function isResultStale(
  lastQuery: InfrastructureResourceQuery | null,
  currentQuery: InfrastructureResourceQuery,
  hasResults: boolean,
): boolean {
  if (!hasResults || !lastQuery) {
    return false;
  }
  return staleQueryFingerprint(lastQuery) !== staleQueryFingerprint(currentQuery);
}
