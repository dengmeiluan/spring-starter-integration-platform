import type React from 'react';
import { DownloadOutlined, DatabaseOutlined, FileTextOutlined, KeyOutlined, LinkOutlined, ReloadOutlined, SafetyCertificateOutlined, SyncOutlined, StopOutlined } from '@ant-design/icons';
import { Alert, Button, Checkbox, Collapse, Popover, Segmented, Select, Space, Tooltip, Typography } from 'antd';
import { CopyButton } from '../../components/CopyButton';
import { LoadFailureAlert } from '../../components/LoadFailureAlert';
import { Fragment } from 'react';
import { ConfirmButton } from '../../components/confirmAction';
import { EmptyState } from '../../components/EmptyState';
import { KeyValueList } from '../../components/KeyValueList';
import { PanelSkeleton } from '../../components/console/PanelSkeleton';
import type { InfrastructureResourceScanStateVO } from '../../api/infrastructure';
import type { InfrastructureTableIndexVO, InfrastructureTableColumnVO, InfrastructureStructureStatus, InfrastructureProviderType, InfrastructureProductType } from '../../api/infrastructure';
import type { InfrastructureResourceDetailVO, InfrastructureResourceGroupVO, InfrastructureResourceQuery, InfrastructureTableMetadataVO } from '../../api/infrastructure';
import PermissionButton from '../../components/PermissionButton';
import { SearchInput } from '../../components/SearchInput';
import { ResourceDetailPanels } from '../../components/ResourceDetailPanels';
import { ConsoleTable } from '../../components/table/ConsoleTable';
import { ResourceCloudLiveSection, CloudLiveActiveContext, CloudLiveLocationSelection, CloudLiveNavigateTarget } from '../../components/ResourceCloudLiveSection';
import { normalizeDrawerEnvKey } from './kvPresentation';
import { saveBlob } from '../table-align/tableExport';
import { formatDateTime, formatDuration } from '../../utils/datetime.ts';
import { RelativeTime } from '../../utils/RelativeTime';
import { alertType, displayValue } from './resourcePagePresentation';
import { scanStatusPresentation } from './scanTimelineView';
import { catalogStatusLabel, detailMetadataRows, disabledActionSummary, groupLocationsByPosition, metadataValueKind, primaryPositionSummary, dedupeDatabaseTables, errorPresentation, productTypeLabel, providerTypeLabel, structureVariantCountLabel, structureVariantSummary, shouldShowVariantSelector, structureVariantOptionLabel, scanFailurePresentation, shardPatternLabel, shardPatternSummary, resourceTypeLabel, locatorReturnPath, resourceActionAffordances, sqlHighlightTokens, scanNextAttemptText, tableRowEstimateText } from './resourceLocatorView';
import { decorateLocationHealth } from './locationHealthView';
import { buildResourceToConnectionUrl, buildConnectionUrlQuery, CONNECTIONS_PATH, RESOURCE_LOCATOR_PATH } from '../../pages/crossModuleNav';
import { connectionConfigProfileUrl } from '../../features/connections/connectionColumnRenderers';
import { INFRA_TERMS } from '../../pages/infraTerms';
import { diffStructureColumns, diffStructureIndexes, structureDiffSummary, structureIndexDiffSummary } from './structureDiff';
import type { StructureDiffRow, StructureIndexDiffRow } from './structureDiff';
import { typeTagProps } from '../shared/typeTone';
import SemanticTag, { EnvTag } from '../../components/SemanticTag';
import { panelCellStyle, panelCellTone } from './panelCellTone';

interface EsMappingFieldRow {
  path: string;
  type: string;
  analyzer: string;
  extra: string;
}

interface MilvusSchemaFieldRow {
  name: string;
  dataType: string;
  detail: string;
  indexInfo: string;
}

interface InlineRedisProbeTarget {
  connectionId: string;
  displayName: string;
  endpointSummary?: string | null;
}

export const REFRESH_PERMISSION = 'infra:resource-locator:refresh';

function formatByteSize(bytes: number | null | undefined): string {
  if (typeof bytes !== 'number' || !Number.isFinite(bytes) || bytes < 0) return '—';
  if (bytes < 1024) return `${bytes} B`;
  const units = ['KB', 'MB', 'GB', 'TB'];
  let val = bytes / 1024;
  let unitIndex = 0;
  while (val >= 1024 && unitIndex < units.length - 1) {
    val /= 1024;
    unitIndex += 1;
  }
  return `${val >= 100 ? val.toFixed(0) : val.toFixed(1)} ${units[unitIndex]}`;
}

function parseEsMappingFields(definitionText: string | undefined): EsMappingFieldRow[] {
  if (!definitionText || !definitionText.trim().startsWith('{')) return [];
  try {
    const parsed = JSON.parse(definitionText) as Record<string, unknown>;
    const rootMappings = (parsed.mappings && typeof parsed.mappings === 'object')
      ? (parsed.mappings as Record<string, unknown>)
      : (() => {
        const firstVal = Object.values(parsed).find(
          (v) => v && typeof v === 'object' && 'mappings' in (v as Record<string, unknown>),
        ) as Record<string, unknown> | undefined;
        return firstVal && typeof firstVal.mappings === 'object'
          ? (firstVal.mappings as Record<string, unknown>)
          : parsed;
      })();
    const props = (rootMappings?.properties && typeof rootMappings.properties === 'object')
      ? (rootMappings.properties as Record<string, unknown>)
      : null;
    if (!props) return [];
    const rows: EsMappingFieldRow[] = [];
    const walk = (node: Record<string, unknown>, prefix: string, depth: number) => {
      if (depth > 8 || rows.length >= 500) return;
      for (const [key, rawDef] of Object.entries(node)) {
        if (!rawDef || typeof rawDef !== 'object') continue;
        const def = rawDef as Record<string, unknown>;
        const path = prefix ? `${prefix}.${key}` : key;
        const nestedProps = def.properties && typeof def.properties === 'object'
          ? (def.properties as Record<string, unknown>) : null;
        const multiFields = def.fields && typeof def.fields === 'object'
          ? (def.fields as Record<string, unknown>) : null;
        const type = typeof def.type === 'string' ? def.type : (nestedProps ? 'object' : '—');
        const analyzerParts = [
          typeof def.analyzer === 'string' ? def.analyzer : null,
          typeof def.search_analyzer === 'string' ? `search:${def.search_analyzer}` : null,
        ].filter(Boolean);
        const extras: string[] = [];
        if (def.format) extras.push(`format=${String(def.format)}`);
        if (def.scaling_factor != null) extras.push(`scale=${String(def.scaling_factor)}`);
        if (def.dims != null) extras.push(`dims=${String(def.dims)}`);
        if (def.similarity) extras.push(`sim=${String(def.similarity)}`);
        if (def.index === false) extras.push('index=false');
        if (def.ignore_above != null) extras.push(`ignore_above=${String(def.ignore_above)}`);
        rows.push({
          path,
          type,
          analyzer: analyzerParts.join(' / ') || '—',
          extra: extras.join(' · ') || '—',
        });
        if (multiFields) {
          walk(multiFields, path, depth + 1);
        }
        if (nestedProps) {
          walk(nestedProps, path, depth + 1);
        }
      }
    };
    walk(props, '', 0);
    return rows;
  } catch {
    return [];
  }
}

function parseMilvusSchemaFields(safeAttributes: Record<string, string> | undefined): MilvusSchemaFieldRow[] {
  const raw = safeAttributes?.schemaFields || safeAttributes?.fields;
  if (!raw) return [];
  try {
    const parsed = JSON.parse(raw);
    if (!Array.isArray(parsed)) return [];
    return parsed
      .filter((item): item is Record<string, unknown> => Boolean(item) && typeof item === 'object')
      .map((item, idx) => ({
        name: String(item.name ?? item.fieldName ?? `field_${idx}`),
        dataType: String(item.dataType ?? item.type ?? '—'),
        detail: [
          item.primaryKey || item.isPrimary ? '主键' : null,
          item.autoId ? '自增' : null,
          item.dimension || item.dim ? `维度 ${String(item.dimension ?? item.dim)}` : null,
          item.maxLength ? `maxLen ${String(item.maxLength)}` : null,
        ].filter(Boolean).join(' · ') || '—',
        indexInfo: [
          item.indexType ? String(item.indexType) : null,
          item.metricType ? String(item.metricType) : null,
        ].filter(Boolean).join(' / ') || '—',
      }));
  } catch {
    return [];
  }
}

function structureStatusBadge(status: InfrastructureStructureStatus | string | null | undefined): {
  label: string;
  tone: 'info' | 'warning' | 'neutral';
} {
  if (status === 'CONSISTENT') return { label: '一致', tone: 'info' };
  if (status === 'STRUCTURE_DRIFT') return { label: '结构漂移', tone: 'warning' };
  if (status === 'UNFINGERPRINTED') return { label: '未采样', tone: 'neutral' };
  return { label: '不适用', tone: 'neutral' };
}

const isProdEnvName = (env?: string | null): boolean => {
  const s = (env || '').trim().toLowerCase();
  return s === 'prod' || s === 'prd' || s === 'production';
};

const envDisplayName = (env: string): string => {
  const s = env.trim().toLowerCase();
  if (s === 'prod' || s === 'prd' || s === 'production') return '生产';
  if (s === 'uat') return 'UAT';
  if (s === 'qa') return 'QA';
  if (s === 'dev') return 'DEV';
  return env.toUpperCase();
};

const safeEndpointOfLocation = (location?: {
  instanceName?: string | null;
  instanceId?: string | null;
  regionId?: string | null;
  parentPath?: string | null;
  safeAttributes?: Record<string, string>;
} | null): string => {
  if (!location) return '';
  const attrs = location.safeAttributes || {};
  const direct = attrs.endpoint || attrs.endpoints || attrs.bootstrapServers || attrs.namesrvAddr
    || attrs.host || attrs.hosts || attrs.address || attrs.url;
  if (direct && direct.trim()) return direct.trim();
  return [location.instanceName || location.instanceId, location.parentPath].filter(Boolean).join(' / ');
};

export type ResourceDetailTabKey = 'locations' | 'structure' | 'definition' | 'panels' | 'sources';

interface RefreshSourceCoordinate {
  environment: string;
  providerType: InfrastructureProviderType;
  productType: InfrastructureProductType;
  registrationAlias: string;
}

const locationConfigProfileUrl = (location: {
  namespaceId?: string | null;
  group?: string | null;
  dataId?: string | null;
}): string | null => {
  const { namespaceId, group, dataId } = location;
  if (!namespaceId || !group || !dataId) {
    return null;
  }
  // 波12 from 往返环补刀：资源侧入口标注来源（配置页消费端 parseConfigCenterFrom
  // 点亮「← 返回 资源中心」条）；label 与 FROM_PATH_TITLES 注册名一致。
  return connectionConfigProfileUrl(
    { namespaceId, group, dataId },
    { path: RESOURCE_LOCATOR_PATH, label: '资源中心' },
  );
};

export interface ResourceDetailTabsContext {
  compareMetadata: InfrastructureTableMetadataVO | null;
  definitionView: { nodes: React.ReactNode[]; count: number };
  refreshAffordance: { disabled: boolean; hint?: string };
  detail: InfrastructureResourceDetailVO | null;
  sourceEnvironment: string | undefined;
  locationsExpanded: boolean;
  query: InfrastructureResourceQuery;
  actionLoading: string | undefined;
  openConsole: () => Promise<void>;
  cancelVerify: () => void;
  runVerify: (scope?: "RESOURCE_ONLY" | "ALL_LOCATIONS") => Promise<void>;
  refreshStarting: string | undefined;
  runRefresh: () => void;
  refreshSingleLoading: boolean;
  runRefreshSingle: () => Promise<void>;
  databaseTables: { total: number; records: InfrastructureResourceGroupVO[]; } | null;
  databaseTablesLoading: boolean;
  databaseTablesError: boolean;
  loadDatabaseTables: (resourceName: string) => Promise<void>;
  openDetail: (record: Pick<InfrastructureResourceGroupVO, "resourceKey">, tabKey?: ResourceDetailTabKey, options?: { pushStack?: boolean; environment?: string | null; }) => void;
  showAllTablesOfDatabase: (databaseName: string) => void;
  copySafeIdentifier: (value: string, label: string) => Promise<void>;
  goConnections: (shimUrl: string) => void;
  navigate: (to: string | number, options?: { replace?: boolean; }) => void;
  openInlineRedisProbe: (target: InlineRedisProbeTarget) => void;
  setLocationsExpanded: React.Dispatch<React.SetStateAction<boolean>>;
  startResourceRefresh: (source?: RefreshSourceCoordinate) => Promise<void>;
  selectedVariantId: string | undefined;
  selectVariant: (resourceKey: string, variantId: string) => void;
  structureDiffOpen: boolean;
  setStructureDiffOpen: React.Dispatch<React.SetStateAction<boolean>>;
  diffEnvA: string | undefined;
  diffEnvB: string | undefined;
  setDiffEnvA: React.Dispatch<React.SetStateAction<string | undefined>>;
  setDiffEnvB: React.Dispatch<React.SetStateAction<string | undefined>>;
  diffVariantB: string | undefined;
  setDiffVariantB: React.Dispatch<React.SetStateAction<string | undefined>>;
  diffOnlyChanged: boolean;
  setDiffOnlyChanged: React.Dispatch<React.SetStateAction<boolean>>;
  tableMetadataLoading: boolean;
  tableMetadataErrorCode?: string;
  sessionExpired: boolean;
  selectedResourceKey?: string;
  loadTableMetadata: (resourceKey: string, variantId: string, environment?: string) => Promise<void>;
  compareLeftMetadata: InfrastructureTableMetadataVO | null;
  tableMetadata: InfrastructureTableMetadataVO | null;
  compareLoading: boolean;
  compareErrorCode: string | undefined;
  loadCompareMetadata: (resourceKey: string, variantId: string, options?: { leftEnv?: string; rightEnv?: string; leftVariantId?: string; }) => Promise<void>;
  definitionErrorCode?: string;
  definitionLoading: boolean;
  loadDefinition: (resourceKey: string, definitionKind: string) => Promise<void>;
  definitionText: string | undefined;
  mappingViewMode: "table" | "json";
  setMappingViewMode: React.Dispatch<React.SetStateAction<"table" | "json">>;
  definitionNeedle: string;
  setDefinitionNeedle: React.Dispatch<React.SetStateAction<string>>;
  definitionLoadedKey: string | undefined;
  drillDrawerResource: (target: CloudLiveNavigateTarget | { keyword: string; resourceType: string; environment?: string; }) => Promise<void>;
  effectiveDrawerEnv: string | undefined;
  detailTabKey: ResourceDetailTabKey;
  cloudLiveReady: boolean;
  cloudLiveHasGroups: boolean;
  hasConfigPermission: boolean;
  loadDetail: (resourceKey: string) => Promise<void>;
  selectedCloudLocation: CloudLiveLocationSelection | undefined;
  selectDrawerInstance: (next: CloudLiveLocationSelection | undefined) => void;
  setCloudLiveContext: React.Dispatch<React.SetStateAction<CloudLiveActiveContext | null>>;
  setCloudLiveReady: React.Dispatch<React.SetStateAction<boolean>>;
  setCloudLiveHasGroups: React.Dispatch<React.SetStateAction<boolean>>;
}

export function buildResourceDetailTabs(context: ResourceDetailTabsContext) {
  const { compareMetadata, definitionView, refreshAffordance, detail, sourceEnvironment, locationsExpanded, query, actionLoading, openConsole, cancelVerify, runVerify, refreshStarting, runRefresh, refreshSingleLoading, runRefreshSingle, databaseTables, databaseTablesLoading, databaseTablesError, loadDatabaseTables, openDetail, showAllTablesOfDatabase, copySafeIdentifier, goConnections, navigate, openInlineRedisProbe, setLocationsExpanded, startResourceRefresh, selectedVariantId, selectVariant, structureDiffOpen, setStructureDiffOpen, diffEnvA, diffEnvB, setDiffEnvA, setDiffEnvB, diffVariantB, setDiffVariantB, diffOnlyChanged, setDiffOnlyChanged, tableMetadataLoading, tableMetadataErrorCode, sessionExpired, selectedResourceKey, loadTableMetadata, compareLeftMetadata, tableMetadata, compareLoading, compareErrorCode, loadCompareMetadata, definitionErrorCode, definitionLoading, loadDefinition, definitionText, mappingViewMode, setMappingViewMode, definitionNeedle, setDefinitionNeedle, definitionLoadedKey, drillDrawerResource, effectiveDrawerEnv, detailTabKey, cloudLiveReady, cloudLiveHasGroups, hasConfigPermission, loadDetail, selectedCloudLocation, selectDrawerInstance, setCloudLiveContext, setCloudLiveReady, setCloudLiveHasGroups } = context;
if (!detail) {
      return [];
    }
const actionAffordances = resourceActionAffordances(detail.capabilities);
const disabledActionHints = disabledActionSummary(actionAffordances);
const rawLocationGroups = groupLocationsByPosition(detail.locations);
const envFilteredLocationGroups = sourceEnvironment
      ? rawLocationGroups.filter((g) => (
        normalizeDrawerEnvKey(g.representative.effectiveEnvironment || g.environment) === normalizeDrawerEnvKey(sourceEnvironment)
      ))
      : rawLocationGroups;
const allLocationGroups = envFilteredLocationGroups.length ? envFilteredLocationGroups : rawLocationGroups;
const primaryPosition = primaryPositionSummary(allLocationGroups);
const locationsCollapsible = allLocationGroups.length > 4;
const visibleLocationGroups: typeof allLocationGroups = locationsExpanded || !locationsCollapsible
    ? allLocationGroups : allLocationGroups.slice(0, 3);
const hostingLocation = allLocationGroups[0]?.representative ?? rawLocationGroups[0]?.representative ?? null;
const hostingEndpoint = safeEndpointOfLocation(hostingLocation);
const hostingConfigUrl = hostingLocation ? locationConfigProfileUrl(hostingLocation) : null;
const hostingEnv = sourceEnvironment || hostingLocation?.environment || undefined;
const hostingIsProd = isProdEnvName(hostingEnv);
const hostingConnection = detail.relatedConnections?.[0] ?? null;
const hostingConnUrl = hostingConnection
      ? `${CONNECTIONS_PATH}?${buildConnectionUrlQuery({
        keyword: hostingConnection.name,
        ...(hostingEnv ? { environments: [hostingEnv] } : {}),
        from: { path: '/resource-locator', label: '资源中心' },
      })}`
      : buildResourceToConnectionUrl({
        ...detail.resource,
        ...(hostingEnv ? { environments: [hostingEnv] } : {}),
        from: {
          path: locatorReturnPath(query),
          label: `${detail.resource.resourceName} 资源详情`,
        },
      });
const locationShape = (group: typeof allLocationGroups[number]) => JSON.stringify({
      provider: group.representative.providerType,
      product: group.representative.productType,
      parentPath: group.representative.parentPath,
      // 元数据（命名空间 / Nacos 坐标）刻意**不入签名**：Nacos 坐标里带着 dataId（含环境前缀），
      // 对安全属性做文本替换并不可靠（「qa」可能恰好是某个属性值）。同构只按结构字段判定。
    });
const hiddenLocationCount = allLocationGroups.length - visibleLocationGroups.length;
const visibleShapeGroups = new Map<string, typeof allLocationGroups>();
for (const group of visibleLocationGroups) {
      const shape = locationShape(group);
      const bucket = visibleShapeGroups.get(shape);
      if (bucket) {
        bucket.push(group);
      } else {
        visibleShapeGroups.set(shape, [group]);
      }
    }
const locations = (
      <div className="infra-detail-stack">
        <KeyValueList
          className="infra-detail-kv"
          columns={4}
          density="compact"
          bordered
          ariaLabel="资源概览"
          items={[
            { key: 'name', label: '资源名称', value: <code>{detail.resource.resourceName}</code>, mono: true },
            { key: 'type', label: '资源类型', value: resourceTypeLabel(detail.resource.resourceType) },
            { key: 'product', label: '产品', value: productTypeLabel(detail.resource.productType) },
            { key: 'envs', label: '环境', value: detail.resource.environments.join(' / ') },
            { key: 'shard', label: '分片模式', value: shardPatternSummary(detail.resource.shardPatterns) },
            { key: 'status', label: '目录状态', value: catalogStatusLabel(detail.resource.catalogStatus) },
            { key: 'lastSeen', label: '最近发现', value: formatDateTime(detail.resource.lastSeenAt) },
            ...(detail.resource.firstSeenAt
              ? [{ key: 'firstSeen', label: '首次发现', value: <RelativeTime value={detail.resource.firstSeenAt} /> }]
              : []),
            {
              key: 'primaryPos',
              label: '主定位',
              value: primaryPosition ? (
                <Space size={6}>
                  <EnvTag environment="prod" />
                  <Typography.Text>
                    {primaryPosition.instanceName || '-'}
                    {primaryPosition.parentPath ? ` · ${primaryPosition.parentPath}` : ''}
                  </Typography.Text>
                  {primaryPosition.dataId ? (
                    <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                      {primaryPosition.dataId}
                    </Typography.Text>
                  ) : null}
                </Space>
              ) : (
                <Typography.Text type="secondary">未在生产环境发现，测试环境位置见下方列表</Typography.Text>
              ),
            },
          ]}
        />
        <Space size={[8, 8]} wrap>
          <Button
            size="small"
            icon={<LinkOutlined />}
            loading={actionLoading === 'console'}
            disabled={actionAffordances.consoleLink.disabled}
            title={actionAffordances.consoleLink.hint}
            onClick={() => void openConsole()}
          >
            打开控制台
          </Button>
          {/* 缺陷 F：verify 不再随权限静默消失，后端能力位驱动禁用+解释。
              D3 缺口收口：多位置资源补「验证全部位置」入口（后端 ALL_LOCATIONS
              一直支持，UI 此前从未暴露——同因合并进 verify loading 防重入）。
              2026-11-25：校验中同一颗按钮切成「取消校验」（中间状态必须可见），
              点了即 abort 在飞请求 —— 「页面请求都能取消」在 verify 上也成立。 */}
          {actionLoading === 'verify' ? (
            <Button
              size="small"
              danger
              icon={<StopOutlined />}
              onClick={cancelVerify}
              title="中断本次校验（服务端只读探针会自行结束，不会改写任何数据）"
            >
              取消校验
            </Button>
          ) : (
            <Button
              size="small"
              icon={<SafetyCertificateOutlined />}
              disabled={actionAffordances.verify.disabled}
              title={actionAffordances.verify.hint}
              onClick={() => void runVerify()}
            >
              {INFRA_TERMS.verifyReadonly}
            </Button>
          )}
          {actionLoading !== 'verify' && (detail.locations?.length || 0) > 1 ? (
            <Button
              size="small"
              icon={<SafetyCertificateOutlined />}
              disabled={actionAffordances.verify.disabled}
              title={actionAffordances.verify.hint || `对该资源在全部 ${detail.locations.length} 个授权位置发起只读验证`}
              onClick={() => void runVerify('ALL_LOCATIONS')}
            >
              验证全部位置（{detail.locations.length}）
            </Button>
          ) : null}
          <PermissionButton
            size="small"
            permission={REFRESH_PERMISSION}
            icon={<ReloadOutlined />}
            loading={refreshStarting === 'refresh'}
            // 与工具栏/Hero 同一门控（refreshAffordance）：prod-only 筛选/未登记来源
            // /not-ready 时禁用——抽屉入口不得绕过全局禁用自相矛盾
            disabled={refreshAffordance.disabled}
            title={refreshAffordance.hint || '刷新全部已登记来源，更新资源目录与结构指纹（全局操作，不限于当前资源）'}
            onClick={() => void runRefresh()}
          >
            {INFRA_TERMS.refreshSources}（全局）
          </PermissionButton>
          {/* 2026-09-01 资源本身单刷新（用户拍板）：定向重扫该资源所属来源，
              只 reconcile 该资源一行——不牵动全量目录 */}
          <PermissionButton
            size="small"
            permission={REFRESH_PERMISSION}
            icon={<SyncOutlined />}
            loading={refreshSingleLoading}
            disabled={actionAffordances.verify.disabled}
            title={`只重扫「${detail.resource.resourceName}」所属来源，更新该资源的元信息`}
            onClick={() => void runRefreshSingle()}
          >
            刷新该资源
          </PermissionButton>
        </Space>
        {disabledActionHints.length ? (
          <Typography.Text type="secondary" className="infra-action-hints">
            {disabledActionHints.join('；')}
          </Typography.Text>
        ) : null}
        {['DATABASE', 'SCHEMA'].includes(detail.resource.resourceType) ? (
          <div className="infra-database-tables">
            <div className="infra-detail-section-heading">
              <span>包含表</span>
              <Typography.Text type="secondary">
                {databaseTables ? `共 ${databaseTables.total.toLocaleString()} 张` : ''}
              </Typography.Text>
            </div>
            {databaseTablesLoading ? <PanelSkeleton rows={5} ariaLabel="正在加载库表清单" /> : null}
            {!databaseTablesLoading && databaseTablesError ? (
              <LoadFailureAlert
                title="该库的表清单加载失败"
                description="来源服务暂不可达或请求失败——清单缺失不代表该库没有表。"
                onRetry={() => void loadDatabaseTables(detail.resource.resourceName)}
              />
            ) : null}
            {!databaseTablesLoading && databaseTables && databaseTables.records.length === 0 ? (
              <EmptyState
                compact
                description="目录中暂无该库的表：来源扫描尚未覆盖到这里，或该库确实没有建表"
                hint="下一步：在来源健康确认扫描完成后回到本页重新查看"
              />
            ) : null}
            {databaseTables && databaseTables.records.length ? (() => {
              const dedupedTables = dedupeDatabaseTables(databaseTables.records);
              return (
                <div className="infra-database-tables-list">
                  <ConsoleTable<(typeof dedupedTables)[number]>
                    tableId="resources|database-tables"
                    density="compact"
                    fitToContainer
                    search="pinned"
                    searchPlaceholder="在当前库的表中筛选表名 / 环境"
                    rowKey={(link) => link.primary.resourceKey}
                    data={dedupedTables}
                    findTextOf={(link) => `${link.name} ${(link.primary.environments || []).join(' ')} ${link.primary.structureStatus || ''}`}
                    pagination={{ pageSize: 10, pageSizeOptions: [10, 20, 50], showSizeChanger: false, visibility: 'overflow' }}
                    onRowActivate={(link) => openDetail(link.primary, undefined, {
                      pushStack: true,
                      environment: sourceEnvironment ?? null,
                    })}
                    columns={[
                      {
                        key: 'name',
                        widthKey: 'dbtables|name',
                        title: '表名',
                        width: 240,
                        sortKind: 'text',
                        sortValue: (link) => link.name,
                        render: (_value: unknown, link) => (
                          <Tooltip
                            title={`${link.name}${link.siblingProducts.length
                              ? `：${[link.primary.productType, ...link.siblingProducts].map(productTypeLabel).join(' / ')} 各有一个同名组，点击打开 ${productTypeLabel(link.primary.productType)} 组`
                              : ''}`}
                          >
                            <Button
                              type="link"
                              size="small"
                              className="infra-database-table-link"
                              onClick={(event) => {
                                event.stopPropagation();
                                openDetail(link.primary, undefined, {
                                  pushStack: true,
                                  environment: sourceEnvironment ?? null,
                                });
                              }}
                            >
                              {link.name}{link.siblingProducts.length ? ` ×${link.siblingProducts.length + 1}` : ''}
                            </Button>
                          </Tooltip>
                        ),
                      },
                      {
                        key: 'envs',
                        widthKey: 'dbtables|envs',
                        title: '环境',
                        width: 140,
                        render: (_value: unknown, link) => (
                          <Space size={4} wrap>
                            {(link.primary.environments || []).map((env) => (
                              <EnvTag key={env} environment={env} />
                            ))}
                          </Space>
                        ),
                      },
                      {
                        key: 'structureStatus',
                        widthKey: 'dbtables|structureStatus',
                        title: '结构状态',
                        width: 108,
                        sortKind: 'status',
                        sortValue: (link) => link.primary.structureStatus || '',
                        render: (_value: unknown, link) => {
                          const badge = structureStatusBadge(link.primary.structureStatus);
                          return <SemanticTag tone={badge.tone}>{badge.label}</SemanticTag>;
                        },
                      },
                    ]}
                  />
                  {databaseTables.total > databaseTables.records.length ? (
                    <Button
                      type="link"
                      size="small"
                      onClick={() => showAllTablesOfDatabase(detail.resource.resourceName)}
                    >
                      查看全部 {databaseTables.total.toLocaleString()} 张表
                    </Button>
                  ) : null}
                </div>
              );
            })() : null}
          </div>
        ) : null}
        {hostingLocation ? (
          <section className="infra-hosting-card" aria-label="承载连接速览">
            <div className="infra-hosting-card-head">
              <Space size={6} wrap>
                <span className="infra-hosting-card-title">承载连接速览</span>
                {hostingEnv ? <EnvTag environment={hostingEnv} /> : null}
                <SemanticTag tone="neutral">{providerTypeLabel(hostingLocation.providerType)}</SemanticTag>
                {hostingIsProd ? (
                  <SemanticTag tone="warning">
                    <SafetyCertificateOutlined /> 生产只读
                  </SemanticTag>
                ) : null}
              </Space>
              <Space size={4} wrap>
                {hostingEndpoint ? (
                  <CopyButton
                    type="default"
                    text="复制安全地址"
                    label="复制安全地址"
                    onCopy={() => void copySafeIdentifier(hostingEndpoint, '安全坐标')}
                  />
                ) : null}
                <Button
                  size="small"
                  type="primary"
                  ghost
                  icon={<DatabaseOutlined />}
                  onClick={() => goConnections(hostingConnUrl)}
                >
                  查看承载连接 →
                </Button>
                {hostingConfigUrl ? (
                  <Button
                    size="small"
                    icon={<FileTextOutlined />}
                    onClick={() => navigate(hostingConfigUrl)}
                  >
                    关联配置
                  </Button>
                ) : null}
                {detail.resource.productType === 'REDIS' && !hostingIsProd ? (
                  <Button
                    size="small"
                    icon={<KeyOutlined />}
                    title="直接在当前抽屉打开安全只读 Redis Key 探活（仅非生产可用）"
                    onClick={() => openInlineRedisProbe({
                      connectionId: hostingConnection?.id
                        || hostingLocation.registrationAlias
                        || hostingLocation.instanceId
                        || detail.resource.resourceKey,
                      displayName: hostingConnection?.name
                        || hostingLocation.instanceName
                        || detail.resource.resourceName,
                      endpointSummary: hostingEndpoint
                        || hostingLocation.instanceName
                        || detail.resource.resourceName,
                    })}
                  >
                    只读探活 Key
                  </Button>
                ) : null}
              </Space>
            </div>
            <KeyValueList
              columns={4}
              density="compact"
              bordered
              ariaLabel="承载连接坐标"
              items={[
                {
                  key: 'hostingConn',
                  label: '承载连接',
                  value: <strong>{hostingConnection?.name}</strong>,
                  hidden: !hostingConnection,
                },
                {
                  key: 'hostingEndpoint',
                  label: '安全坐标',
                  value: <code>{hostingEndpoint}</code>,
                  mono: true,
                  copyText: hostingEndpoint || null,
                  copyLabel: '复制安全坐标',
                  hidden: !hostingEndpoint,
                },
                {
                  key: 'hostingRegion',
                  label: '地域',
                  value: <code>{hostingLocation.regionId}</code>,
                  mono: true,
                  hidden: !hostingLocation.regionId,
                },
                {
                  key: 'hostingDataId',
                  label: '配置 Data ID',
                  value: <code>{hostingLocation.dataId}</code>,
                  mono: true,
                  copyText: hostingLocation.dataId || null,
                  copyLabel: '复制配置 Data ID',
                  hidden: !hostingLocation.dataId,
                },
              ]}
            />
          </section>
        ) : null}
        {detail.resource.productType === 'MILVUS' && hostingLocation ? (() => {
          const attrs = hostingLocation.safeAttributes || {};
          const milvusFields = parseMilvusSchemaFields(attrs);
          const milvusSpecs = [
            attrs.dimension ? { key: 'dimension', label: '向量维度', value: <code>{attrs.dimension}</code> } : null,
            attrs.metricType ? { key: 'metricType', label: '距离度量', value: <SemanticTag tone="info">{attrs.metricType}</SemanticTag> } : null,
            attrs.indexType ? { key: 'indexType', label: '向量索引', value: <SemanticTag tone="neutral">{attrs.indexType}</SemanticTag> } : null,
            attrs.vectorField ? { key: 'vectorField', label: '向量字段', value: <code>{attrs.vectorField}</code> } : null,
            attrs.rowCount ? { key: 'rowCount', label: '向量条数', value: Number(attrs.rowCount).toLocaleString() } : null,
            attrs.shardsNum ? { key: 'shardsNum', label: '分片数', value: attrs.shardsNum } : null,
            attrs.consistencyLevel ? { key: 'consistencyLevel', label: '一致性级别', value: attrs.consistencyLevel } : null,
          ].filter((item): item is NonNullable<typeof item> => Boolean(item));
          if (!milvusSpecs.length && !milvusFields.length) return null;
          return (
            <div className="infra-location-list">
              <div className="infra-detail-section-heading">
                <span>Milvus Schema 与向量索引</span>
                <Typography.Text type="secondary">
                  {milvusFields.length ? `${milvusFields.length} 个字段` : '向量规格'}
                </Typography.Text>
              </div>
              {milvusSpecs.length ? (
                <KeyValueList
                  className="infra-detail-kv"
                  columns={2}
                  density="compact"
                  ariaLabel="Milvus 向量规格"
                  items={milvusSpecs}
                />
              ) : null}
              {milvusFields.length ? (
                <ConsoleTable<MilvusSchemaFieldRow>
                  tableId="resources|milvus-schema"
                  density="compact"
                  fitToContainer
                  rowKey="name"
                  data={milvusFields}
                  pagination={{ pageSize: 20, showSizeChanger: false, visibility: 'overflow' }}
                  columns={[
                    { key: 'name', widthKey: 'milvus|name', title: '字段名', width: 180, render: (_v: unknown, row) => <code>{row.name}</code> },
                    { key: 'dataType', widthKey: 'milvus|type', title: '数据类型', width: 140, render: (_v: unknown, row) => <span {...typeTagProps(row.dataType)}>{row.dataType}</span> },
                    { key: 'detail', widthKey: 'milvus|detail', title: '属性 / 维度', width: 180 },
                    { key: 'indexInfo', widthKey: 'milvus|index', title: '向量索引', width: 160 },
                  ]}
                />
              ) : null}
            </div>
          );
        })() : null}
        {/* 波10 R184：资源→连接反查（后端 join 快照 source_key）。两态语义：
            null=反查不可得→整节不渲染（不冒充「无连接」）；空数组=查过了确实没有
            →如实显示；有值→条目可点跳连接中心（name 作 keyword，与 MCP 审计
            connectionId 跳转同形态）。 */}
        {detail.relatedConnections ? (
          <div className="infra-location-list">
            <div className="infra-detail-section-heading">
              <span>关联连接</span>
              <Typography.Text type="secondary">
                {detail.relatedConnections.length
                  ? `${detail.relatedConnections.length} 条连接引用该资源`
                  : '无关联连接'}
              </Typography.Text>
            </div>
            {detail.relatedConnections.length ? (
              <div style={{ display: 'flex', flexWrap: 'wrap', gap: '4px 12px' }}>
                {detail.relatedConnections.map((conn) => (
                  <Button
                    key={conn.id}
                    type="link"
                    size="small"
                    title={`在连接中心查看：${conn.name}（${conn.provider}）`}
                    onClick={() => goConnections(`${CONNECTIONS_PATH}?${buildConnectionUrlQuery({
                      keyword: conn.name,
                      from: { path: '/resource-locator', label: '资源中心' },
                    })}`)}
                  >
                    {conn.name}
                    <Typography.Text type="secondary">
                      {' '}· {conn.provider}
                    </Typography.Text>
                  </Button>
                ))}
              </div>
            ) : null}
          </div>
        ) : null}
        <div className="infra-location-list">
          {/* 2.0.53：三头并立（物理成员/发现位置/共 N 处）互相竞争标题锚点——
              合并为单标题+右对齐计数；2026-12-08 升级为标准水平列表头 ConsoleTable，消除纵向卡片堆叠。 */}
          <div className="infra-detail-section-heading">
            <span>物理成员与发现位置</span>
            <Typography.Text type="secondary">
              共 {detail.locations.length.toLocaleString()} 处
            </Typography.Text>
          </div>
          {(() => {
            const dedupedLocationGroups = visibleLocationGroups
              // 同构族只渲染一次（代表那张），其余环境已在环境/状态列给全
              .filter((group, index, list) => list.findIndex((candidate) => (
                locationShape(candidate) === locationShape(group)
              )) === index);
            type LocationGroupRow = (typeof dedupedLocationGroups)[number];
            return (
              <div className="infra-metadata-location">
                <ConsoleTable<LocationGroupRow>
                  tableId="resources|locations"
                  density="compact"
                  tableLayout="fixed"
                  scroll={{ x: 'max-content' }}
                  search="auto"
                  rowKey={(group) => {
                    const loc = group.representative;
                    return `${group.environment}-${loc.instanceName || loc.instanceId}-${loc.parentPath || ''}-${loc.physicalResourceName || ''}`.replace(/-/g, '·');
                  }}
                  data={dedupedLocationGroups}
                  findTextOf={(group) => {
                    const loc = group.representative;
                    const twins = visibleShapeGroups.get(locationShape(group)) ?? [group];
                    const envs = twins.map((twin) => twin.environment).join(' ');
                    const meta = detailMetadataRows(loc).map((r) => `${r.label} ${r.value}`).join(' ');
                    return [
                      envs,
                      providerTypeLabel(loc.providerType),
                      loc.instanceName,
                      loc.instanceId,
                      loc.regionId,
                      loc.parentPath,
                      meta,
                      ...group.sources.map((s) => s.dataId),
                    ].filter(Boolean).join(' ');
                  }}
                  pagination={{ pageSize: 10, visibility: 'overflow' }}
                  columns={[
                    {
                      key: 'envStatus',
                      widthKey: 'locations|envStatus',
                      title: '环境 / 状态',
                      width: 148,
                      sortKind: 'text',
                      sortValue: (group) => group.environment,
                      render: (_: unknown, group) => {
                        const location = group.representative;
                        const twins = visibleShapeGroups.get(locationShape(group)) ?? [group];
                        const collapsed = twins.length > 1;
                        const healthDecoration = decorateLocationHealth(
                          location.registrationAlias, detail.locationHealth);
                        return (
                          <Space size={4} wrap>
                            {(collapsed ? twins.map((twin) => twin.environment) : [group.environment])
                              .filter((env, index, list) => list.indexOf(env) === index)
                              .map((env) => <EnvTag key={env} environment={env} />)}
                            {collapsed ? (
                              <span className="infra-location-twin-badge" title={`该结构在 ${twins.length} 个环境里完全一致（除环境与实例坐标）`}>
                                同构 ×{twins.length}
                              </span>
                            ) : null}
                            {healthDecoration.state === 'unhealthy' ? (
                              <SemanticTag tone="error" className="infra-tag-danger" title={healthDecoration.reasonText ?? undefined}>连接异常</SemanticTag>
                            ) : null}
                            {healthDecoration.state === 'unknown' ? (
                              <SemanticTag tone="neutral" title={healthDecoration.reasonText ?? undefined}>未验证</SemanticTag>
                            ) : null}
                            {healthDecoration.state === 'unregistered' ? (
                              <SemanticTag tone="neutral" title="该位置声明的连接未在连接中心登记">未登记</SemanticTag>
                            ) : null}
                          </Space>
                        );
                      },
                    },
                    {
                      key: 'provider',
                      widthKey: 'locations|provider',
                      title: '提供方',
                      width: 104,
                      sortKind: 'text',
                      sortValue: (group) => providerTypeLabel(group.representative.providerType),
                      render: (_: unknown, group) => {
                        const location = group.representative;
                        return providerTypeLabel(location.providerType);
                      },
                    },
                    {
                      key: 'instance',
                      widthKey: 'locations|instance',
                      title: '实例',
                      width: 172,
                      sortKind: 'text',
                      sortValue: (group) => group.representative.instanceName || group.representative.instanceId || '',
                      render: (_: unknown, group) => {
                        const location = group.representative;
                        const twins = visibleShapeGroups.get(locationShape(group)) ?? [group];
                        const collapsed = twins.length > 1;
                        const instanceMeta = { label: collapsed ? '代表实例' : '实例' };
                        return (
                          <span className="infra-location-cell-inline" title={instanceMeta.label}>
                            {collapsed ? <span className="infra-location-rep-tag">代表</span> : null}
                            <code>{displayValue(location.instanceName || location.instanceId)}</code>
                            {location.instanceName ? (
                              <CopyButton
                                label="复制实例名"
                                bare
                                onCopy={() => void copySafeIdentifier(location.instanceName || '', '实例名')}
                              />
                            ) : null}
                          </span>
                        );
                      },
                    },
                    {
                      key: 'region',
                      widthKey: 'locations|region',
                      title: 'Region',
                      width: 112,
                      sortKind: 'text',
                      sortValue: (group) => group.representative.regionId || '',
                      render: (_: unknown, group) => {
                        const location = group.representative;
                        const twins = visibleShapeGroups.get(locationShape(group)) ?? [group];
                        const collapsed = twins.length > 1;
                        const regionMeta = { label: collapsed ? '代表 Region' : 'Region' };
                        return (
                          <span className="infra-location-cell-inline" title={regionMeta.label}>
                            {collapsed ? <span className="infra-location-rep-tag">代表</span> : null}
                            <code>{displayValue(location.regionId)}</code>
                          </span>
                        );
                      },
                    },
                    {
                      key: 'parentMeta',
                      widthKey: 'locations|parentMeta',
                      title: '父级路径 / 元数据',
                      width: 248,
                      render: (_: unknown, group) => {
                        const location = group.representative;
                        const twins = visibleShapeGroups.get(locationShape(group)) ?? [group];
                        const collapsed = twins.length > 1;
                        const metadataRows = detailMetadataRows(location);
                        const hasParentPath = !collapsed && Boolean(location.parentPath);
                        if (!hasParentPath && !metadataRows.length) {
                          return <Typography.Text type="secondary">{collapsed ? '—' : displayValue(location.parentPath)}</Typography.Text>;
                        }
                        return (
                          <div className="infra-location-meta-cell">
                            {hasParentPath ? (
                              <div className="infra-location-meta-pair">
                                <span className="infra-location-meta-key">父级路径</span>
                                <span className="infra-location-cell-inline">
                                  <code>{displayValue(location.parentPath)}</code>
                                  <CopyButton
                                    label="复制父级路径"
                                    bare
                                    onCopy={() => void copySafeIdentifier(location.parentPath || '', '父级路径')}
                                  />
                                </span>
                              </div>
                            ) : null}
                            {metadataRows.map((row) => {
                              const machineCopy = row.key === 'namespace'
                                ? location.namespace || location.namespaceId || ''
                                : row.key === 'nacosCoordinate'
                                  ? [location.group, location.dataId].filter(Boolean).join(',')
                                  : null;
                              return (
                                <div className="infra-location-meta-pair" key={row.label}>
                                  <span className="infra-location-meta-key">{row.label}</span>
                                  {machineCopy !== null ? (
                                    <Space size={4}>
                                      <code>{row.value}</code>
                                      <CopyButton
                                        label={`复制${row.label}`}
                                        bare
                                        onCopy={() => void copySafeIdentifier(machineCopy, row.label)}
                                      />
                                    </Space>
                                  ) : (
                                    <span className="infra-metadata-value" data-kind={metadataValueKind(row.key)}>
                                      {row.value}
                                    </span>
                                  )}
                                </div>
                              );
                            })}
                          </div>
                        );
                      },
                    },
                    {
                      key: 'lastVerifiedAt',
                      widthKey: 'locations|lastVerifiedAt',
                      title: '最近确认',
                      width: 112,
                      sortKind: 'time',
                      sortValue: (group) => (group.representative.lastVerifiedAt ? (Date.parse(group.representative.lastVerifiedAt) || 0) : 0),
                      render: (_: unknown, group) => <RelativeTime value={group.representative.lastVerifiedAt} />,
                    },
                    {
                      key: 'actions',
                      title: '操作',
                      width: 132,
                      resizable: false,
                      searchable: false,
                      render: (_: unknown, group) => {
                        const location = group.representative;
                        if (group.sources.length > 1) {
                          return (
                            <Popover
                              trigger={['click']}
                              placement="leftTop"
                              content={(
                                <div className="infra-location-sources">
                                  <Typography.Text type="secondary" className="infra-location-sources-heading">
                                    该位置被 {group.sources.length} 个连接配置声明，请选择要查看的配置：
                                  </Typography.Text>
                                  {group.sources.map((source) => (
                                    <div className="infra-location-source-row" key={source.resourceKey || source.dataId}>
                                      <Typography.Text code className="infra-location-source-dataid">
                                        {source.dataId || '（坐标隐藏）'}
                                      </Typography.Text>
                                      <span className="infra-location-source-slot">
                                        {source.dataId ? (
                                          <CopyButton
                                            label={`复制 dataId ${source.dataId}`}
                                            bare
                                            onCopy={() => void copySafeIdentifier(source.dataId || '', 'dataId')}
                                          />
                                        ) : null}
                                      </span>
                                      <span className="infra-location-source-slot">
                                        {locationConfigProfileUrl(source) ? (
                                          <Button
                                            type="link"
                                            size="small"
                                            onClick={() => {
                                              const target = locationConfigProfileUrl(source);
                                              if (target) {
                                                navigate(target);
                                              }
                                            }}
                                          >
                                            查看配置
                                          </Button>
                                        ) : null}
                                      </span>
                                      <span className="infra-location-source-slot">
                                        <Button
                                          type="link"
                                          size="small"
                                          onClick={() => goConnections(buildResourceToConnectionUrl(source))}
                                        >
                                          查找连接
                                        </Button>
                                      </span>
                                    </div>
                                  ))}
                                </div>
                              )}
                            >
                              <Button type="link" size="small">
                                {group.sources.length} 份配置 ▾
                              </Button>
                            </Popover>
                          );
                        }
                        const singleConfigUrl = locationConfigProfileUrl(location);
                        return (
                          <div className="infra-location-actions">
                            <Button
                              type="link"
                              size="small"
                              onClick={() => goConnections(buildResourceToConnectionUrl(location))}
                            >
                              查找连接
                            </Button>
                            {singleConfigUrl ? (
                              <Button
                                type="link"
                                size="small"
                                onClick={() => navigate(singleConfigUrl)}
                              >
                                查看配置
                              </Button>
                            ) : null}
                          </div>
                        );
                      },
                    },
                  ]}
                />
              </div>
            );
          })()}
          {hiddenLocationCount > 0 ? (
            <Button
              type="link"
              size="small"
              className="infra-locations-toggle"
              onClick={() => setLocationsExpanded(true)}
            >
              展开其余 {hiddenLocationCount} 处位置
            </Button>
          ) : null}
          {locationsExpanded && locationsCollapsible ? (
            <Button
              type="link"
              size="small"
              className="infra-locations-toggle"
              onClick={() => setLocationsExpanded(false)}
            >
              收起位置列表
            </Button>
          ) : null}
        </div>
      </div>
    );
const scanResourceMax = Math.max(0, ...detail.scanStates.map((state) => state.resourceCount ?? 0));
const scanDurationMax = Math.max(0, ...detail.scanStates.map((state) => state.durationMillis ?? 0));
const refreshableSources: RefreshSourceCoordinate[] = [];
{
      const seen = new Set<string>();
      for (const location of detail.locations) {
        const key = `${location.environment}\u0000${location.providerType}\u0000${location.productType}\u0000${location.registrationAlias}`;
        if (seen.has(key)) {
          continue;
        }
        seen.add(key);
        refreshableSources.push({
          environment: location.environment,
          providerType: location.providerType,
          productType: location.productType,
          registrationAlias: location.registrationAlias,
        });
      }
    }
const scanBarCell = (value: number | null | undefined, max: number, text: string) => (
      value === null || value === undefined || max <= 0 ? <span>{text}</span> : (
        <span className="infra-panel-bar-cell">
          <i className="infra-panel-bar" style={{ width: `${Math.max((value / max) * 100, 3)}%` }} />
          <span className="infra-panel-bar-value">{text}</span>
        </span>
      )
    );
const scanStates = detail.scanStates.length ? (
      <ConsoleTable<InfrastructureResourceScanStateVO>
        tableId="resources|scan-states"
        density="compact"
        rowKey="sourceKey"
        storageKey="infra.locator.defColWidths.v1"
        findTextOf={(state) => [
          state.sourceDisplayName, state.sourceKey, state.status, state.errorCode,
          state.resourceCount, state.lastSuccessAt,
        ].map((value) => String(value ?? '')).join(' ')}
        data={detail.scanStates}
        pagination={{ pageSize: 15, pageSizeOptions: [15, 30, 50], showSizeChanger: true, visibility: 'overflow' }}
        toolbar={<Typography.Text strong>扫描状态</Typography.Text>}
        toolbarExtra={refreshableSources.length === 1 ? (
          <ConfirmButton
            size="small"
            type="link"
            confirmTitle="重扫此来源"
            confirmDescription={`将对「${detail.scanStates[0]?.sourceDisplayName || '该来源'}」重新扫描并按最新结果对账`}
            okText="重扫"
            cancelText="取消"
            onConfirm={() => void startResourceRefresh(refreshableSources[0])}
          >
            重扫此源
          </ConfirmButton>
        ) : undefined}
        columns={[
          {
            title: '配置来源',
            key: 'source',
            widthKey: 'scan|source',
            width: 180,
            ellipsis: true,
            render: (_value: unknown, state) => (
              <Tooltip title={state.sourceDisplayName || state.sourceKey}>
                <Typography.Text ellipsis style={{ maxWidth: '100%' }}>{state.sourceDisplayName || state.sourceKey}</Typography.Text>
              </Tooltip>
            ),
          },
          {
            title: '状态',
            key: 'status',
            widthKey: 'scan|status',
            dataIndex: 'status',
            width: 76,
            render: (value: string, state) => {
              const busy = state.errorCode === 'SOURCE_BUSY';
              const presentation = scanStatusPresentation(value);
              return busy
                ? <SemanticTag tone="neutral" title="该来源正被其他任务占用，本轮扫描跳过；最近成功时间见后列">本轮跳过</SemanticTag>
                : <SemanticTag tone={presentation.tone === 'unknown' ? 'neutral' : presentation.tone === 'ok' ? 'success' : presentation.tone === 'warn' ? 'warning' : 'error'}>{presentation.label}</SemanticTag>;
            },
          },
          {
            title: '资源数',
            key: 'count',
            widthKey: 'scan|count',
            dataIndex: 'resourceCount',
            width: 90,
            sortKind: 'number',
            render: (value: number | null) => scanBarCell(value, scanResourceMax,
              value === null || value === undefined ? '-' : value.toLocaleString()),
          },
          {
            title: '耗时',
            key: 'duration',
            widthKey: 'scan|duration',
            dataIndex: 'durationMillis',
            width: 88,
            sortKind: 'number',
            render: (value: number | null) => scanBarCell(value, scanDurationMax, formatDuration(value)),
          },
          {
            title: '最近成功',
            key: 'lastSuccessAt',
            widthKey: 'scan|lastSuccessAt',
            dataIndex: 'lastSuccessAt',
            width: 'auto',
            sortKind: 'time',
            render: (value: string | null) => <RelativeTime value={value} />,
          },
          {
            title: '失败原因 / 下次尝试',
            key: 'failure',
            widthKey: 'scan|failure',
            width: 150,
            render: (_value: unknown, state) => {
              const failure = scanFailurePresentation(state.errorCode);
              const backoffText = scanNextAttemptText(state.nextAttemptAt);
              if (!failure && !backoffText) {
                return <span>-</span>;
              }
              return (
                <Tooltip title={[
                  failure ? failure.hint : null,
                  backoffText ? '失败退避中：到期前调度器跳过该来源，到期后自动重试' : null,
                ].filter(Boolean).join('；')}>
                  <span style={{ display: 'grid' }}>
                    {failure ? (
                      <Typography.Text type="secondary">{failure.label}</Typography.Text>
                    ) : null}
                    {backoffText ? (
                      <Typography.Text type="warning" style={{ fontSize: 12 }}>{backoffText}</Typography.Text>
                    ) : null}
                  </span>
                </Tooltip>
              );
            },
          },
        ]}
      />
    ) : <EmptyState
      /* 波9 D3：扫描状态空态收编进 EmptyState 三件套（斥候C #14 契约——新空态一律
         经组件，防 antd Empty 直引手写副本再散花）；两行文案原文保留
         （styleBudgetAndGuardrailContracts 锁「为什么空 + 下一步」成对出现）。 */
      description="暂无扫描状态：该来源还没有被任何一次来源刷新覆盖"
      hint="下一步：回到工具栏执行「刷新来源」，扫描成功后这里会出现最近一次结果"
    />;
const isTable = detail.resource.resourceType === 'TABLE';
const variants = detail.structureVariants || [];
const sourceEnvironments = [...new Set(
      (detail.locations || []).map((location) => location.environment).filter((value) => Boolean(value)),
    )].sort();
const effectiveVariantId = selectedVariantId
      || (variants.length ? variants[0].structureVariantId : undefined);
const columns = tableMetadata?.columns || [];
const structurePrimaryKeyNames = new Set<string>();
(tableMetadata?.indexes || []).forEach((index) => {
      if (index.primary) (index.columns || []).forEach((name) => structurePrimaryKeyNames.add(name));
    });
const structure = isTable ? (
      <div className="infra-detail-stack">
        <div className="infra-detail-section-heading">
          <Typography.Text strong>结构变体与多环境对比</Typography.Text>
          <Typography.Text type="secondary">
            {structureVariantCountLabel(detail.resource)} 个变体 · {structureVariantSummary(detail.structureVariants.map((variant) => variant.structureVariantId))}
          </Typography.Text>
        </div>
        {variants.length ? (
          <Space size={8} wrap>
            {shouldShowVariantSelector(variants) ? (
              <Select
                size="small"
                style={{ minWidth: 220 }}
                popupMatchSelectWidth={false}
                showSearch
                optionFilterProp="label"
                value={effectiveVariantId}
                onChange={(value) => selectVariant(detail.resource.resourceKey, value)}
                options={variants.map((variant, index) => ({
                  value: variant.structureVariantId,
                  label: structureVariantOptionLabel(variant, index),
                  title: `结构指纹 ${variant.structureVariantId}`,
                }))}
              />
            ) : (
              <Typography.Text type="secondary">
                唯一结构（{variants[0].physicalResourceCount.toLocaleString()} 成员
                {(variants[0].environments || []).filter(Boolean).length
                  ? ` · ${variants[0].environments.filter(Boolean).join('/')}` : ''}）
              </Typography.Text>
            )}
            {(shouldShowVariantSelector(variants) || sourceEnvironments.length > 1) ? (
              <Checkbox
                checked={structureDiffOpen}
                onChange={(event) => {
                  const open = event.target.checked;
                  setStructureDiffOpen(open);
                  if (open) {
                    if (sourceEnvironments.length > 1) {
                      const nextEnvA = diffEnvA || sourceEnvironment || sourceEnvironments[0];
                      const nextEnvB = diffEnvB
                        || sourceEnvironments.find((env) => env !== nextEnvA)
                        || sourceEnvironments[0];
                      setDiffEnvA(nextEnvA);
                      setDiffEnvB(nextEnvB);
                    }
                    if (!diffVariantB) {
                      setDiffVariantB(
                        (variants.find((variant) => variant.structureVariantId !== effectiveVariantId)
                          || variants[0]).structureVariantId,
                      );
                    }
                  }
                }}
              >
                {sourceEnvironments.length > 1 ? '多环境对比 / 对比变体' : '对比变体'}
              </Checkbox>
            ) : null}
            {structureDiffOpen && sourceEnvironments.length > 1 ? (
              <>
                <Select
                  size="small"
                  style={{ minWidth: 132 }}
                  value={diffEnvA || sourceEnvironment || sourceEnvironments[0]}
                  aria-label="对比环境 A"
                  onChange={(value) => setDiffEnvA(value)}
                  options={sourceEnvironments.map((env) => ({
                    value: env,
                    label: `环境 A：${envDisplayName(env)}`,
                  }))}
                />
                <Typography.Text type="secondary">vs</Typography.Text>
                <Select
                  size="small"
                  style={{ minWidth: 132 }}
                  value={diffEnvB || sourceEnvironments.find((env) => env !== (diffEnvA || sourceEnvironment || sourceEnvironments[0])) || sourceEnvironments[0]}
                  aria-label="对比环境 B"
                  onChange={(value) => setDiffEnvB(value)}
                  options={sourceEnvironments.map((env) => ({
                    value: env,
                    label: `环境 B：${envDisplayName(env)}`,
                  }))}
                />
              </>
            ) : null}
            {structureDiffOpen && shouldShowVariantSelector(variants) && sourceEnvironments.length <= 1 ? (
              <Select
                size="small"
                style={{ minWidth: 200 }}
                popupMatchSelectWidth={false}
                showSearch
                optionFilterProp="label"
                value={diffVariantB}
                aria-label="对比变体（B 侧）"
                onChange={(value) => setDiffVariantB(value)}
                options={variants.map((variant, index) => ({
                  value: variant.structureVariantId,
                  label: `对比：${structureVariantOptionLabel(variant, index)}`,
                  disabled: variant.structureVariantId === effectiveVariantId,
                  title: `结构指纹 ${variant.structureVariantId}`,
                }))}
              />
            ) : null}
            {structureDiffOpen ? (
              <Checkbox
                checked={diffOnlyChanged}
                onChange={(event) => setDiffOnlyChanged(event.target.checked)}
              >
                仅看差异
              </Checkbox>
            ) : null}
          </Space>
        ) : (
          <Alert
            type="info"
            showIcon
            title="该资源未采集到结构指纹"
            description="执行「刷新来源」重新扫描后，此处将展示字段与索引结构。"
          />
        )}
        <div className="infra-detail-section-heading">
          <Typography.Text strong>字段结构</Typography.Text>
          <Typography.Text type="secondary">
            {columns.length.toLocaleString()} 个字段 · {(tableMetadata?.indexes?.length || 0).toLocaleString()} 个索引
            {/* 2026-11-23 v3.3：数据量估算（用户问「这个表预估数据量多少」）。
                口径来自统计目录（MySQL information_schema.TABLE_ROWS / PG
                pg_class.reltuples），**不是 COUNT(*) 精确值**——所以文案必须是「约」，
                并且 tooltip 交代口径与统计时间；null = 统计不可得（权限/未 ANALYZE），
                显示「量不可得」而不是 0，避免把未知读成空表。 */}
            {' · '}
            {tableMetadata?.estimatedRows !== undefined && tableMetadata?.estimatedRows !== null ? (
              <Tooltip
                title={`统计口径：${tableMetadata.estimatedRowsSource || '统计目录'}`
                  + (tableMetadata.statisticsUpdatedAt
                    ? `（上次统计 ${formatDateTime(tableMetadata.statisticsUpdatedAt)}）`
                    : '')
                  + '。这是采样估算，不是 COUNT(*) 精确行数。'}
              >
                <span>{tableRowEstimateText(tableMetadata.estimatedRows)}</span>
              </Tooltip>
            ) : (
              <Tooltip title="统计目录未返回行数（权限不足/视图/尚未 ANALYZE）——不是 0 行">
                <span>{tableRowEstimateText(null)}</span>
              </Tooltip>
            )}
          </Typography.Text>
        </div>
        {tableMetadataLoading ? <PanelSkeleton rows={5} ariaLabel="正在加载表元数据" /> : null}
        {tableMetadataErrorCode ? (() => {
          const presentation = errorPresentation(tableMetadataErrorCode);
          return (
            <Alert
              showIcon
              type={alertType(presentation.kind)}
              title="表元信息加载失败"
              description={presentation.message}
              action={presentation.kind === 'forbidden' ? undefined : (
                <Button
                  size="small"
                  disabled={sessionExpired}
                  loading={tableMetadataLoading}
                  onClick={() => {
                    if (selectedResourceKey && effectiveVariantId) {
                      void loadTableMetadata(selectedResourceKey, effectiveVariantId);
                    }
                  }}
                >
                  重试
                </Button>
              )}
            />
          );
        })() : null}
        {tableMetadata?.tableComment ? (
          <Typography.Paragraph
            type="secondary"
            ellipsis={{ rows: 2, expandable: true, symbol: '展开' }}
          >
            表备注：{tableMetadata?.tableComment}
          </Typography.Paragraph>
        ) : null}
        {tableMetadata?.physicalResourceName ? (
          <Typography.Text type="secondary">
            物理分片：{tableMetadata.physicalResourceName}
          </Typography.Text>
        ) : null}
        {detail.resource.shardPatterns && detail.resource.shardPatterns.length ? (
          <Typography.Text type="secondary">
            分片模式：{detail.resource.shardPatterns.map((value) => shardPatternLabel(value)).join(' / ')}
          </Typography.Text>
        ) : null}
        {/* ══ 波8 B3 + 2026-12-08 多环境表结构 Diff（列差异 + 索引差异 + 行数/存储对比）═══ */}
        {structureDiffOpen && effectiveVariantId && (diffVariantB || diffEnvB) ? (() => {
          const leftMetaForDiff = compareLeftMetadata ?? tableMetadata;
          const diffRows = diffStructureColumns(
            tableMetadata?.columns, compareMetadata?.columns);
          const effectiveDiffRows = compareLeftMetadata
            ? diffStructureColumns(compareLeftMetadata.columns, compareMetadata?.columns)
            : diffRows;
          const visibleDiffRows = diffOnlyChanged
            ? effectiveDiffRows.filter((row) => row.kind !== 'same')
            : effectiveDiffRows;
          const indexDiffRows = diffStructureIndexes(
            leftMetaForDiff?.indexes, compareMetadata?.indexes);
          const visibleIndexDiffRows = diffOnlyChanged
            ? indexDiffRows.filter((row) => row.kind !== 'same')
            : indexDiffRows;
          const variantIndexOf = (variantId: string) => Math.max(1,
            variants.findIndex((variant) => variant.structureVariantId === variantId) + 1);
          const leftEnvName = diffEnvA || leftMetaForDiff?.environment || sourceEnvironment || '';
          const rightEnvName = diffEnvB || compareMetadata?.environment || '';
          const headerA = leftEnvName
            ? `${envDisplayName(leftEnvName)}（${leftEnvName.toUpperCase()}）`
            : `A·结构 #${variantIndexOf(effectiveVariantId)}`;
          const headerB = rightEnvName
            ? `${envDisplayName(rightEnvName)}（${rightEnvName.toUpperCase()}）`
            : `B·结构 #${variantIndexOf(diffVariantB || effectiveVariantId)}`;
          const columnDiffSummaryText = compareLeftMetadata
            ? structureDiffSummary(effectiveDiffRows)
            : structureDiffSummary(diffRows);
          const diffKindPresentation = (kind: 'added' | 'removed' | 'changed' | 'same') => {
            if (kind === 'added') {
              return <SemanticTag tone="info">{rightEnvName ? `${envDisplayName(rightEnvName)} 新增` : 'B 侧新增'}</SemanticTag>;
            }
            if (kind === 'removed') {
              return <SemanticTag tone="error">{leftEnvName ? `${envDisplayName(leftEnvName)} 独有` : 'A 侧独有'}</SemanticTag>;
            }
            if (kind === 'changed') {
              return <SemanticTag tone="warning">有变更</SemanticTag>;
            }
            return <SemanticTag tone="neutral">一致</SemanticTag>;
          };
          const hasStorageMetrics = (
            leftMetaForDiff?.dataSizeBytes != null
            || compareMetadata?.dataSizeBytes != null
            || leftMetaForDiff?.indexSizeBytes != null
            || compareMetadata?.indexSizeBytes != null
          );
          return (
            <div className="infra-structure-diff">
              <div className="infra-detail-section-heading">
                <Typography.Text strong>多环境 / 变体对比</Typography.Text>
                <Typography.Text type="secondary">
                  {headerA} 对比 {headerB} · {columnDiffSummaryText} · {structureIndexDiffSummary(indexDiffRows)}
                </Typography.Text>
              </div>
              {compareLoading ? <PanelSkeleton rows={5} ariaLabel="正在加载结构对比" /> : null}
              {compareErrorCode ? (() => {
                const presentation = errorPresentation(compareErrorCode);
                return (
                  <Alert
                    showIcon
                    type={alertType(presentation.kind)}
                    title="对比元信息加载失败"
                    description={presentation.message}
                    action={presentation.kind === 'forbidden' ? undefined : (
                      <Button
                        size="small"
                        disabled={sessionExpired}
                        loading={compareLoading}
                        onClick={() => {
                          if (selectedResourceKey && (diffVariantB || effectiveVariantId)) {
                            void loadCompareMetadata(selectedResourceKey, diffVariantB || effectiveVariantId, {
                              leftEnv: diffEnvA || sourceEnvironment || tableMetadata?.environment,
                              rightEnv: diffEnvB,
                              leftVariantId: effectiveVariantId,
                            });
                          }
                        }}
                      >
                        重试
                      </Button>
                    )}
                  />
                );
              })() : null}
              {!compareLoading && !compareErrorCode ? (
                <>
                  <KeyValueList
                    className="infra-detail-kv"
                    columns={2}
                    density="compact"
                    ariaLabel="行数与存储容量对比"
                    items={[
                      {
                        key: 'rows',
                        label: '估算行数对比',
                        value: `${headerA} ${tableRowEstimateText(leftMetaForDiff?.estimatedRows)} vs ${headerB} ${tableRowEstimateText(compareMetadata?.estimatedRows)}`,
                      },
                      {
                        key: 'counts',
                        label: '列 / 索引数',
                        value: `${leftMetaForDiff?.columns?.length ?? 0} 列 · ${leftMetaForDiff?.indexes?.length ?? 0} 索引 vs ${compareMetadata?.columns?.length ?? 0} 列 · ${compareMetadata?.indexes?.length ?? 0} 索引`,
                      },
                      ...(hasStorageMetrics ? [
                        {
                          key: 'dataSize',
                          label: '数据容量对比',
                          value: `${headerA} ${formatByteSize(leftMetaForDiff?.dataSizeBytes)} vs ${headerB} ${formatByteSize(compareMetadata?.dataSizeBytes)}`,
                        },
                        {
                          key: 'indexSize',
                          label: '索引容量对比',
                          value: `${headerA} ${formatByteSize(leftMetaForDiff?.indexSizeBytes)} vs ${headerB} ${formatByteSize(compareMetadata?.indexSizeBytes)}`,
                        },
                      ] : []),
                    ]}
                  />
                  <ConsoleTable<StructureDiffRow>
                    tableId="resources|structure-diff"
                    density="compact"
                    fitToContainer
                    rowKey="name"
                    storageKey="infra.locator.defColWidths.v1"
                    toolbar={<Typography.Text strong>列差异（{visibleDiffRows.length}/{effectiveDiffRows.length}）</Typography.Text>}
                    data={visibleDiffRows}
                    pagination={{ pageSize: 20, pageSizeOptions: [20, 50, 100], showSizeChanger: true, visibility: 'overflow' }}
                    emptyDescription={diffOnlyChanged ? '两侧列结构完全一致，无差异项' : '暂无可对比的列'}
                    columns={[
                      {
                        key: 'name',
                        widthKey: 'diff|name',
                        title: '字段',
                        dataIndex: 'name',
                        width: 190,
                        ellipsis: true,
                        sortKind: 'text',
                        render: (value: string) => <Typography.Text code>{value}</Typography.Text>,
                      },
                      {
                        key: 'typeA',
                        widthKey: 'diff|typeA',
                        title: headerA,
                        dataIndex: 'typeA',
                        width: 140,
                        ellipsis: true,
                        render: (value: string | null) => (value
                          ? <span {...typeTagProps(value)}>{value}</span>
                          : <Typography.Text type="secondary">（无此字段）</Typography.Text>),
                      },
                      {
                        key: 'typeB',
                        widthKey: 'diff|typeB',
                        title: headerB,
                        dataIndex: 'typeB',
                        width: 140,
                        ellipsis: true,
                        render: (value: string | null) => (value
                          ? <span {...typeTagProps(value)}>{value}</span>
                          : <Typography.Text type="secondary">（无此字段）</Typography.Text>),
                      },
                      {
                        key: 'kind',
                        widthKey: 'diff|kind',
                        title: '差异',
                        width: 120,
                        sortKind: 'status',
                        render: (_value: unknown, row) => (
                          <Tooltip title={[
                            row.typeChanged ? '类型变更' : null,
                            row.nullableChanged ? '可空性变更' : null,
                            row.commentChanged ? `备注：${row.commentA ?? '（空）'} → ${row.commentB ?? '（空）'}` : null,
                          ].filter(Boolean).join('；') || '两侧该字段一致'}>
                            {diffKindPresentation(row.kind)}
                          </Tooltip>
                        ),
                      },
                    ]}
                  />
                  <ConsoleTable<StructureIndexDiffRow>
                    tableId="resources|index-diff"
                    density="compact"
                    fitToContainer
                    rowKey="name"
                    storageKey="infra.locator.defColWidths.v1"
                    toolbar={<Typography.Text strong>索引差异（{visibleIndexDiffRows.length}/{indexDiffRows.length}）</Typography.Text>}
                    data={visibleIndexDiffRows}
                    pagination={{ pageSize: 20, pageSizeOptions: [10, 20, 50], showSizeChanger: false, visibility: 'overflow' }}
                    emptyDescription={diffOnlyChanged ? '两侧索引定义完全一致，无差异项' : '暂无可对比的索引'}
                    columns={[
                      {
                        key: 'name',
                        widthKey: 'idxdiff|name',
                        title: '索引名',
                        dataIndex: 'name',
                        width: 180,
                        ellipsis: true,
                        sortKind: 'text',
                        render: (value: string) => <Typography.Text code>{value}</Typography.Text>,
                      },
                      {
                        key: 'summaryA',
                        widthKey: 'idxdiff|summaryA',
                        title: headerA,
                        dataIndex: 'summaryA',
                        width: 180,
                        ellipsis: true,
                        render: (value: string | null) => (value
                          ? <code>{value}</code>
                          : <Typography.Text type="secondary">（无此索引）</Typography.Text>),
                      },
                      {
                        key: 'summaryB',
                        widthKey: 'idxdiff|summaryB',
                        title: headerB,
                        dataIndex: 'summaryB',
                        width: 180,
                        ellipsis: true,
                        render: (value: string | null) => (value
                          ? <code>{value}</code>
                          : <Typography.Text type="secondary">（无此索引）</Typography.Text>),
                      },
                      {
                        key: 'kind',
                        widthKey: 'idxdiff|kind',
                        title: '差异',
                        width: 110,
                        sortKind: 'status',
                        render: (_value: unknown, row) => (
                          <Tooltip title={[
                            row.primaryChanged ? '主键约束变更' : null,
                            row.uniqueChanged ? '唯一性变更' : null,
                            row.columnsChanged ? '索引列序变更' : null,
                          ].filter(Boolean).join('；') || '两侧该索引一致'}>
                            {diffKindPresentation(row.kind)}
                          </Tooltip>
                        ),
                      },
                    ]}
                  />
                </>
              ) : null}
            </div>
          );
        })() : null}
        {!structureDiffOpen && columns.length ? (
          <ConsoleTable<InfrastructureTableColumnVO>
            tableId="resources|columns"
            density="compact"
            rowKey="name"
            storageKey="infra.locator.defColWidths.v1"
            search="pinned"
            searchPlaceholder="搜索字段名 / 类型 / 备注"
            findTextOf={(column) => `${column.name} ${column.type ?? ''} ${column.comment ?? ''} ${column.defaultValue ?? ''}`}
            data={columns}
            pagination={{ pageSize: 20, pageSizeOptions: [20, 50, 100], showSizeChanger: true, visibility: 'overflow' }}
            columns={[
              {
                key: 'name',
                widthKey: 'def|name',
                title: '字段',
                dataIndex: 'name',
                width: 200,
                ellipsis: true,
                sortKind: 'text',
                render: (value: string, record) => (
                  <Space size={4}>
                    <Typography.Text
                      code
                      {...panelCellStyle(structurePrimaryKeyNames.has(record.name) ? 'strong' : 'plain')}
                    >
                      {value}
                    </Typography.Text>
                    {structurePrimaryKeyNames.has(record.name) ? <SemanticTag tone="info">主键</SemanticTag> : null}
                  </Space>
                ),
              },
              {
                key: 'type',
                widthKey: 'def|type',
                title: '类型',
                dataIndex: 'type',
                width: 140,
                ellipsis: true,
                sortKind: 'text',
                render: (value: string, record) => (
                  record.length ? (
                    <>
                      <span {...typeTagProps(value)}>{value || '-'}</span>
                      <Typography.Text {...panelCellStyle('numeric')}>{`(${record.length})`}</Typography.Text>
                    </>
                  ) : (
                    <span {...typeTagProps(value)}>{value || '-'}</span>
                  )
                ),
              },
              {
                key: 'nullable',
                widthKey: 'def|nullable',
                title: '可空',
                dataIndex: 'nullable',
                width: 60,
                sortKind: 'status',
                sortValue: (row) => (row.nullable ? 1 : 0),
                render: (value: boolean | null) => {
                  const text = value == null ? '-' : value ? '是' : '否';
                  return <Typography.Text {...panelCellStyle(panelCellTone('可空', text))}>{text}</Typography.Text>;
                },
              },
              {
                key: 'comment',
                widthKey: 'def|comment',
                title: '备注',
                dataIndex: 'comment',
                width: 220,
                ellipsis: true,
                sortKind: 'text',
                render: (value: string | null) => {
                  const text = displayValue(value);
                  return <Typography.Text {...panelCellStyle(panelCellTone('备注', text))}>{text}</Typography.Text>;
                },
              },
              {
                key: 'defaultValue',
                widthKey: 'def|defaultValue',
                title: '默认值',
                dataIndex: 'defaultValue',
                width: 140,
                ellipsis: true,
                sortKind: 'text',
                render: (value: string | null) => {
                  const text = displayValue(value);
                  return <Typography.Text {...panelCellStyle(panelCellTone('默认值', text))}>{text}</Typography.Text>;
                },
              },
              {
                key: 'actions',
                widthKey: 'def|actions',
                title: '操作',
                width: 60,
                resizable: false,
                searchable: false,
                render: (_value: unknown, column) => (
                  <CopyButton
                    label={`复制字段名 ${column.name}`}
                    tooltip="复制字段名"
                    onCopy={() => void copySafeIdentifier(column.name, '字段名')}
                  />
                ),
              },
            ]}
          />
        ) : null}
        {!structureDiffOpen && tableMetadata?.indexes && tableMetadata.indexes.length ? (
          <ConsoleTable<InfrastructureTableIndexVO>
            tableId="resources|indexes"
            density="compact"
            rowKey="name"
            storageKey="infra.locator.defColWidths.v1"
            toolbar={<Typography.Text strong>索引</Typography.Text>}
            data={tableMetadata.indexes}
            pagination={{ pageSize: 20, pageSizeOptions: [10, 20, 50], showSizeChanger: true, visibility: 'overflow' }}
            columns={[
              {
                key: 'name',
                widthKey: 'idx|name',
                title: '名称',
                dataIndex: 'name',
                width: 200,
                sortKind: 'text',
                render: (value: string | null) => (
                  <Typography.Text {...panelCellStyle(panelCellTone('名称', String(value ?? '')))}>
                    {value ?? ''}
                  </Typography.Text>
                ),
              },
              {
                key: 'type',
                widthKey: 'idx|type',
                title: '类型',
                dataIndex: 'type',
                width: 80,
                sortKind: 'status',
                render: (_value: unknown, record) => {
                  const text = record.primary ? '主键' : record.unique ? '唯一' : '普通';
                  if (record.unique && !record.primary) {
                    return <SemanticTag tone="info">{text}</SemanticTag>;
                  }
                  return (
                    <Typography.Text {...panelCellStyle(record.primary ? 'strong' : panelCellTone('类型', text))}>
                      {text}
                    </Typography.Text>
                  );
                },
              },
              {
                key: 'columns',
                widthKey: 'idx|columns',
                title: '列',
                dataIndex: 'columns',
                width: 'auto',
                render: (_value: unknown, record) => {
                  const indexColumns = record.columns || [];
                  if (!indexColumns.length) {
                    return <Typography.Text {...panelCellStyle('muted')}>-</Typography.Text>;
                  }
                  return (
                    <>
                      {indexColumns.map((column: string, index: number) => (
                        <Fragment key={`${column}-${index}`}>
                          {index > 0 ? ', ' : ''}
                          <Typography.Text code {...panelCellStyle(panelCellTone('列', column))}>
                            {column}
                          </Typography.Text>
                        </Fragment>
                      ))}
                    </>
                  );
                },
              },
            ]}
          />
        ) : null}
        {tableMetadata?.ddl ? (
          <div className="infra-ddl-card">
            <div className="infra-detail-section-heading">
              <Typography.Text strong>DDL</Typography.Text>
              {/* 审计#5：下载 .sql 原是 heading 外兄弟节点独占一行——同对象两个
                  动作拆两行破坏「标题+动作同行」分组语言，并置收拢 */}
              <Space size={8}>
                <Button
                  size="small"
                  // 截断时把事实带进反馈文案（「DDL（截断版）已复制」/抽屉 meta）——
                  // 粘贴得到不完整 DDL 却毫无提示，比复制失败更害人
                  onClick={() => void copySafeIdentifier(
                    tableMetadata.ddl || '',
                    tableMetadata.ddlTruncated ? 'DDL 截断版（512KB 上限，完整版请导出）' : 'DDL',
                  )}
                >
                  复制 DDL
                </Button>
                <Button
                  size="small"
                  icon={<DownloadOutlined />}
                  title="将完整 DDL 保存为 .sql 文件（不受剪贴板限制）"
                  onClick={() => {
                    // 2026-12-02 落盘单源：DDL 下载走 saveBlob（撤销延后纪律统一）。
                    saveBlob(`${detail.resource.resourceName}.sql`, new Blob([tableMetadata.ddl || ''], {
                      type: 'text/plain;charset=utf-8',
                    }));
                  }}
                >
                  下载 .sql
                </Button>
              </Space>
            </div>
            {tableMetadata.ddlTruncated ? (
              <Alert
                type="warning"
                showIcon
                title="DDL 超长已截断"
                description="完整定义请通过控制台导出；此处仅展示前 512KB。"
              />
            ) : null}
            <pre className="console-code-block infra-ddl-text">
              {sqlHighlightTokens(tableMetadata.ddl).map((token, index) => (
                <span key={index} className={`infra-ddl-token-${token.kind}`}>{token.text}</span>
              ))}
            </pre>
            {tableMetadata.ddlSections && tableMetadata.ddlSections.length ? (
              <Collapse
                size="small"
                ghost
                items={[{
                  key: 'ddl-sections',
                  label: `附加定义（触发器/规则等 ${tableMetadata.ddlSections.length} 项）`,
                  children: (
                    <div className="infra-ddl-sections">
                      {tableMetadata.ddlSections.map((section) => (
                        <div key={section.name} className="infra-ddl-section">
                          <Typography.Text strong>{section.name}</Typography.Text>
                          <pre className="console-code-block infra-ddl-text">
                            {sqlHighlightTokens(section.text).map((token, index) => (
                              <span key={index} className={`infra-ddl-token-${token.kind}`}>{token.text}</span>
                            ))}
                          </pre>
                        </div>
                      ))}
                    </div>
                  ),
                }]}
              />
            ) : null}
          </div>
        ) : null}
      </div>
    ) : null;
const tabs = [
      { key: 'locations', label: '发现位置', children: locations },
    ];
if (isTable && structure) {
      tabs.push({ key: 'structure', label: '表结构', children: structure });
    }
const definitionKind = detail.capabilities?.definitionKind || null;
if (definitionKind) {
      const definitionError = definitionErrorCode ? errorPresentation(definitionErrorCode) : null;
      tabs.push({
        key: 'definition',
        label: definitionKind === 'TOPIC_CONFIG'
          ? '配置定义'
          : definitionKind === 'CONSUMER_GROUP_DETAIL'
            ? '消费组详情'
            : 'Mapping & Settings',
        children: (
          <div className="infra-detail-stack">
            {definitionLoading ? <PanelSkeleton rows={6} ariaLabel="正在加载结构定义" /> : null}
            {definitionError ? (
              <Alert
                showIcon
                type={alertType(definitionError.kind)}
                title="定义加载失败"
                description={definitionError.message}
                action={(
                  <Button
                    size="small"
                    disabled={sessionExpired}
                    loading={definitionLoading}
                    onClick={() => void loadDefinition(
                      detail.resource.resourceKey, definitionKind)}
                  >
                    重试
                  </Button>
                )}
              />
            ) : null}
            {definitionText ? (() => {
              const esFields = definitionKind === 'INDEX_MAPPING' ? parseEsMappingFields(definitionText) : [];
              return (
                <>
                  {esFields.length > 0 ? (
                    <Space size={8} wrap>
                      <Segmented
                        size="small"
                        value={mappingViewMode}
                        onChange={(value) => setMappingViewMode(value as 'table' | 'json')}
                        options={[
                          { value: 'table', label: `结构化字段表 (${esFields.length})` },
                          { value: 'json', label: '原始 JSON' },
                        ]}
                      />
                    </Space>
                  ) : null}
                  {esFields.length > 0 && mappingViewMode === 'table' ? (
                    <ConsoleTable<EsMappingFieldRow>
                      tableId="resources|es-mapping"
                      density="compact"
                      fitToContainer
                      search="pinned"
                      searchPlaceholder="搜索字段路径 / 类型 / 分词器"
                      rowKey="path"
                      data={esFields}
                      findTextOf={(row) => `${row.path} ${row.type} ${row.analyzer} ${row.extra}`}
                      pagination={{ pageSize: 20, pageSizeOptions: [20, 50, 100], showSizeChanger: true, visibility: 'overflow' }}
                      columns={[
                        {
                          key: 'path',
                          widthKey: 'esmap|path',
                          title: '字段路径',
                          dataIndex: 'path',
                          width: 220,
                          sortKind: 'text',
                          render: (value: string) => <Typography.Text code>{value}</Typography.Text>,
                        },
                        {
                          key: 'type',
                          widthKey: 'esmap|type',
                          title: '类型',
                          dataIndex: 'type',
                          width: 130,
                          sortKind: 'text',
                          render: (value: string) => <span {...typeTagProps(value)}>{value}</span>,
                        },
                        {
                          key: 'analyzer',
                          widthKey: 'esmap|analyzer',
                          title: '分词器',
                          dataIndex: 'analyzer',
                          width: 150,
                          sortKind: 'text',
                        },
                        {
                          key: 'extra',
                          widthKey: 'esmap|extra',
                          title: '附加属性',
                          dataIndex: 'extra',
                          width: 180,
                        },
                      ]}
                    />
                  ) : (
                    <>
                      <SearchInput
                        value={definitionNeedle}
                        onChange={setDefinitionNeedle}
                        ariaLabel="在定义映射里检索"
                        width={300}
                        placeholder={
                          definitionNeedle.trim()
                            ? `命中 ${definitionView.count} 处（共 ${definitionText.length} 字符）`
                            : '在定义 / 映射里搜字段或值'
                        }
                      />
                      <pre className="console-code-block infra-ddl-text">
                        {/* 2026-09-01 语法高亮补齐：Mapping/Topic 定义文本与 DDL 同享着色 */}
                        {definitionView.nodes}
                      </pre>
                    </>
                  )}
                </>
              );
            })() : null}
            {!definitionLoading && !definitionError && !definitionText ? (
              /* 斥候C #14：定义空态收编进 EmptyState 三件套（主文案 + hint 参数化），
                 原手写 Empty 副本（description=null + 两段 Typography）删除 */
              <EmptyState
                description={definitionLoadedKey === detail.resource.resourceKey
                  ? '来源已返回空定义：该资源在来源端没有可展示的 DDL/配置内容'
                  : 'DDL 尚未加载：定义随 Tab 切换自动拉取，当前还没有可展示内容'}
                hint={definitionLoadedKey === detail.resource.resourceKey
                  ? undefined
                  : '下一步：无需操作，再次切回本 Tab 即会自动加载'}
              />
            ) : null}
          </div>
        ),
      });
    }
if (detail.capabilities?.panelSupported) {
      tabs.push({
        key: 'panels',
        label: '元信息',
        children: (
          <>
            <ResourceDetailPanels
              onCopy={copySafeIdentifier}
              onCopyJson={(json, label) => void copySafeIdentifier(json, label)}
              onNavigate={(resourceName, resourceType) => void drillDrawerResource({
                keyword: resourceName,
                resourceType,
                environment: sourceEnvironment,
              })}
              resourceKey={detail.resource.resourceKey}
              environment={effectiveDrawerEnv}
              active={detailTabKey === 'panels'}
              cloudLiveReady={cloudLiveReady}
              cloudLiveHasGroups={cloudLiveHasGroups}
              resourceNote={{
                ownerName: detail.ownerName ?? null,
                note: detail.note ?? null,
              }}
              canEditNote={hasConfigPermission}
              onNoteSaved={() => { void loadDetail(detail.resource.resourceKey); }}
            />
            <ResourceCloudLiveSection
              resourceKey={detail.resource.resourceKey}
              resourceType={detail.resource.resourceType}
              environment={effectiveDrawerEnv}
              selectedLocation={selectedCloudLocation}
              onSelectLocation={selectDrawerInstance}
              onContextChange={setCloudLiveContext}
              active={detailTabKey === 'panels'}
              onLiveLoaded={setCloudLiveReady}
              onLiveGroupsReady={setCloudLiveHasGroups}
              onNavigateResource={(target) => void drillDrawerResource(target)}
            />
          </>
        ),
      });
    }
tabs.push({ key: 'sources', label: '扫描状态', children: scanStates });
return tabs;
}
