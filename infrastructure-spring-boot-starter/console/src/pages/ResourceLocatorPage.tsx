import { ApiOutlined, AppstoreOutlined, ArrowLeftOutlined, AuditOutlined, DownloadOutlined, CopyOutlined, DatabaseOutlined, FileTextOutlined, FilterOutlined, InfoCircleOutlined, KeyOutlined, LinkOutlined, ReloadOutlined, SafetyCertificateOutlined, ClockCircleOutlined, SyncOutlined, WarningOutlined, StopOutlined } from '@ant-design/icons';
import { Alert, Button, Checkbox, Collapse, Dropdown, Popover, Segmented, Select, Space, Tabs, Tooltip, Typography } from 'antd';
import type { ReactNode } from 'react';
import { requestFailureReason } from '../utils/requestFailure';
import { StatusDot } from '../components/StatusDot';
import { CopyButton, CopyViewLinkButton } from '../components/CopyButton';
import { LoadFailureAlert } from '../components/LoadFailureAlert';
import { readoutHint } from '../features/resource-locator/readoutHint';
import { SOURCE_REVEAL_STEP, sourcePickerView } from '../features/resource-locator/sourcePicker';
import { useChromeCollapse } from '../hooks/useChromeCollapse';
import { useMediaQuery } from '../hooks/useMediaQuery';
import { usePageUrlParamSync } from '../hooks/usePageUrlParamSync';
import { useSavedViews } from '../hooks/useSavedViews';
import { savedViewNotifier, type SavedViewsFeedback } from '../features/savedViewsFeedback';
import { Fragment, useCallback, useEffect, useLayoutEffect, useMemo, useReducer, useRef, useState } from 'react';
// react-router 经 vite alias 指向 shell/reactRouterShim：BrowserRouter 语义的
// navigate('/infrastructure/connections?env=...') 由 shim 落成壳 hash + 真实 search。
import { useNavigate } from 'react-router';
import { RefreshSourceDrawer } from '../features/resource-locator/RefreshSourceDrawer';
import { ConsoleDrawer } from '../components/ConsoleDrawer';
import { ConfirmButton, confirmAction } from '../components/confirmAction';
import { EmptyState } from '../components/EmptyState';
import { KeyValueList } from '../components/KeyValueList';
import { ReadoutCell } from '../components/ReadoutCell';
import { SavedViewsMenu } from '../components/SavedViewsMenu';
import { PageMasthead } from '../components/PageMasthead';
import { LiveTelemetryPill } from '../components/LiveTelemetryPill';
import { isCatalogRefreshSignal, useInfraStatusStream } from '../utils/infraStatusStream';
import { PanelSkeleton } from '../components/console/PanelSkeleton';
import { ApiError } from '../api/request';
import { isRequestCancelled } from '../api/apiError';
import type { InfrastructureConnectionJobVO, InfrastructureResourceScanStateVO } from '../api/infrastructure';
import { subscribeUserEvent, subscribeUserEventConnectionState, requestUserEvent } from '../socket/infraSocket';
import { redisKeyProbePresentation, redisProbeFailureText, wsActionErrorPresentation } from '../features/connections/connectionCapabilities';
import { RedisProbeDrawer } from '../features/connections/RedisProbeDrawer';
import { connectionJobOutcome, connectionProgressReducer, emptyConnectionProgress, parseConnectionProgressEvent } from '../features/connections/connectionProgress';
import { INFRA_TERMS } from './infraTerms';
import {
  type InfrastructureTableIndexVO,
  type InfrastructureTableColumnVO,
  type RedisKeyProbeResult,
  fetchResourceSuggestions, fetchTableSchemaDiff, getAdoptionAudit, getCatalogStats, getInstanceTypeMatrix, getLocatorSources, getInfrastructureConsoleLink, getInfrastructureConsumerGroupDetail, getInfrastructureIndexMapping, getInfrastructureResourceDetail, getInfrastructureResourceOptions, getInfrastructureTableMetadata, getInfrastructureTopicConfig, probeRedisKey, saveResourceSavedView, searchInfrastructureResources, verifyInfrastructureResource } from '../api/infrastructure';
import type { AdoptionAuditVO, CatalogStats, InfrastructureMatchMode, InfrastructureProductType, InfrastructureProviderType, InfrastructureResourceDetailVO, InfrastructureResourceGroupVO, InfrastructureResourceOptionsVO, InfrastructureResourceQuery, InfrastructureResourceType, InfrastructureStructureStatus, InfrastructureTableMetadataVO, InstanceTypeMatrixVO, ResourceSourceDescriptor } from '../api/infrastructure';
import { BackToTop } from '../components/BackToTop';
import PermissionButton from '../components/PermissionButton';
import { SearchInput, type SuggestionItem } from '../components/SearchInput';
import LoadingTopline from '../components/LoadingTopline';
import { ResourceDetailPanels } from '../components/ResourceDetailPanels';
import { ConsoleTable, type ConsoleSortState, type ConsoleTableColumn } from '../components/table/ConsoleTable';
import { ColumnSettingsPopover } from '../components/table/ColumnSettingsPopover';
import {
  ResourceCloudLiveSection,
  type CloudLiveActiveContext,
  type CloudLiveLocationSelection,
  type CloudLiveNavigateTarget,
} from '../components/ResourceCloudLiveSection';
import {
  envBadgeText,
  envToneOf,
  normalizeDrawerEnvKey,
} from '../features/resource-locator/kvPresentation';
import { RESOURCE_DEFAULT_COLUMNS, RESOURCE_TABLE_PREFS_STORAGE_KEY, mergeResourceTablePrefs } from '../features/resource-locator/resourceTablePrefs';
import { buildResourceColumns } from '../features/resource-locator/resourceColumns';
import { queryFromResourceSavedView } from '../features/resource-locator/savedViewsResourceView';
import { applyColumnOrder, type TablePrefs } from '../features/tablePrefs';
import { DensitySwitch } from '../features/tableDensitySwitch.tsx';
import SessionExpiredNotice from '../components/SessionExpiredNotice';
import { useAutoRefreshX } from '../hooks/useAutoRefreshX';
import { usePageHotkeys } from '../hooks/usePageHotkeys';
import { aggCellText, rowCountText } from '../features/table-align/aggSummary';
import { buildColumnMenuItems } from '../features/table-align/columnMenu';
import { useColumnPrefs } from '../features/table-align/useColumnPrefs';
import { envBadges, shardBadge, truncateAroundKeyword } from '../features/resource-locator/resourceNameView';
import { TableContextMenu } from '../components/TableContextMenu';
import { toCsv, toJson, toMarkdown, downloadText, downloadXlsx, saveBlob } from '../features/table-align/tableExport';
import { useSessionDismissedBanners } from '../hooks/useSessionDismissedBanners';
import { useAuthStore } from '../store/auth';
import ConsoleSessionGate from '../components/ConsoleSessionGate';
import { copyWithToast } from '../utils/manualCopy';
import { exportDateStamp, formatDateTime, formatDuration, formatEpochMillis } from '../utils/datetime.ts';
import { RelativeTime } from '../utils/RelativeTime';
import { refreshInfrastructureResourceSingle } from '../api/infrastructure';
import { RESOURCE_COLUMN_SEARCH_TEXT, alertType, consolePageType, displayValue } from '../features/resource-locator/resourcePagePresentation';
import { scanStatusPresentation } from '../features/resource-locator/scanTimelineView';
import { MATCH_MODE_OPTIONS, STRUCTURE_FILTER_OPTIONS, LOCATION_HEALTH_FILTER_OPTIONS, locationHealthLabel, activeMatchDisplay, activeResourceFilterChips, familyFilterChips, familyFilterChipsFromStats, driftCountFromStats, catalogOriginLabel, catalogStatusLabel, catalogRefreshAffordance, catalogRequeryAffordance, detailMetadataRows, disabledActionSummary, groupLocationsByPosition, metadataValueKind, primaryPositionSummary, dedupeDatabaseTables, errorPresentation, openSafeConsoleLink, productTypeLabel, providerTypeLabel, resourceDisplayName, resourceTypeBreakdown, searchPlaceholder, structureDriftPresentation, structureVariantCountLabel, structureVariantSummary, shouldShowVariantSelector, structureVariantOptionLabel, resourceOverview, scopeLabel, productionNoticeVisible, PRODUCTION_OBSERVE_NOTICE, scanFailurePresentation, shardPatternLabel, shardPatternSummary, resourceTypeOptions, resourceTypeLabel, resourceTypeTone, resourceLocationSummary, parseLocatorQuery, serializeLocatorQuery, persistLocatorPageSize, readPersistedLocatorPageSize, hasExplicitPageSize, DEFAULT_PAGE_SIZE, locatorReturnPath, resourceVerifyOutcome, emptyResultGuidance, emptyCatalogGuidance, resourceSuggestionItems, consoleLinkErrorPresentation, resourceActionAffordances, calculateLocatorTableScrollHeight, verifyErrorPresentation, sqlHighlightTokens, jsonHighlightTokens, detectSearchIntent, keysetCursorFor, advanceKeysetAnchor, scanNextAttemptText, tableRowEstimateText, type KeysetCursorState } from '../features/resource-locator/resourceLocatorView';
import { decorateLocationHealth } from '../features/resource-locator/locationHealthView';
import { credentialFailureRows, scanCoverageBadge } from '../features/resource-locator/scanCoverageView';
import { buildResourceToConnectionUrl, buildConnectionUrlQuery, postCrossModuleNavToHost, CONNECTIONS_PATH, buildMcpQueryUrl, parseResourceLocatorFrom, labelOfFrom, RESOURCE_LOCATOR_PATH } from './crossModuleNav';
import { diffStructureColumns, diffStructureIndexes, structureDiffSummary, structureIndexDiffSummary } from '../features/resource-locator/structureDiff';
import type { StructureDiffRow, StructureIndexDiffRow } from '../features/resource-locator/structureDiff';
import { normalizeShardPatternCounts, normalizeSourceReconcile, providerCountViews, summarizeSourceReconcile } from '../features/resource-locator/resourceDistributionView';
import { typeTagProps } from '../features/shared/typeTone';
import { connectionConfigProfileUrl, safeEndpointSummary } from '../features/connections/connectionColumnRenderers';
import LocatorHero from './LocatorHero';
import HealthHeatGrid from './HealthHeatGrid';
import { CommandPalette } from '../components/CommandPalette';
import { resourcePaletteGroups } from '../features/resource-locator/resourcePaletteView';
import SemanticTag, { EnvTag } from '../components/SemanticTag';
import { HighlightText } from '../components/HighlightText';
import { splitLiteralHits } from '../utils/highlightText';
import { attachColumnFunnels } from '../features/resource-locator/ColumnFunnel';
import {
  aggregateArrayFieldDistribution,
  buildFunnelEntries,
  RESOURCE_FUNNEL_LABELERS,
  RESOURCE_FUNNEL_TONES,
  toggleFunnelValue,
} from '../features/resource-locator/columnFunnelView';
import { ShowMoreRow } from '../components/console/ShowMoreRow';
import { ResetFiltersButton } from '../components/console/ResetFiltersButton';
import { AdoptionAuditDrawer, InstanceTypeMatrixDrawer, MemberHistogramStrip } from '../features/resource-locator/ResourceDistributionDrawers';
import { SourceReconcileDrawer } from '../features/resource-locator/SourceReconcileDrawer';
import { normalizeMemberHistogram } from '../features/resource-locator/resourceDistributionView';
import { panelCellStyle, panelCellTone } from '../features/resource-locator/panelCellTone';
import { notify } from '../components/NoticeHost';

const CONFIG_PERMISSION = 'infra:resource-locator:config';
/**
 * 2.0.51：刷新来源是服务级重动作（59k 目录全量重扫），服务端已收紧为专属
 * refresh 权限（宿主仅授超级管理员）；前端同权限门控可见性——无权者不渲染。
 */
const REFRESH_PERMISSION = 'infra:resource-locator:refresh';
const CONNECTION_CENTER_PATH = '/infrastructure/connections';
/* KeepAlive 二次进入 URL 重读（usePageUrlParamSync）：本页认领键集 = parseLocatorQuery
   认的键（q/mode/env/product/type/structure/health/source/sort/dir/parent/page/size），
   键集漂移由 usePageUrlParamSync.test.ts 契约钉住。 */
const LOCATOR_URL_KEYS = [
  'q', 'mode', 'env', 'product', 'type', 'structure', 'health', 'source',
  'sort', 'dir', 'parent', 'page', 'size',
];
interface DrawerNavEntry {
  resourceKey: string;
  resourceName: string;
  resourceType: string;
  environment?: string | null;
}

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

const envPriority = (env: string): number => {
  const s = env.trim().toLowerCase();
  if (s === 'prod' || s === 'prd' || s === 'production') return 0;
  if (s === 'uat') return 1;
  if (s === 'qa' || s === 'test' || s === 'sit') return 2;
  if (s === 'dev') return 3;
  return 4;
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

const EMPTY_OPTIONS: InfrastructureResourceOptionsVO = {
  environments: [],
  productTypes: [],
  resourceTypes: [],
  productionAvailable: false,
  refreshSources: [],
  catalogUpdatedAt: null,
  catalogOrigin: 'REAL',
};

const valueOptions = <T extends string>(values: T[]) => values.map((value) => ({
  label: value,
  value,
}));

/* 2026-11-20 W3 筛选下拉三件套（与连接中心 ToolbarFilters 同款）：更多筛选弹层四个
   多选 Select 统一 showSearch + optionFilterProp="label"（按标签检索而非裸枚举）+
   popupMatchSelectWidth={false}（长标签弹层不截断）+ maxTagPlaceholder（responsive
   折叠出的 +N 悬停列**全**已选值——不只被折叠的那几个）。 */
function collapsedTagSummary<T>(
  values: readonly T[],
  labelOf: (value: T) => string,
) {
  return (omitted: { label?: unknown }[]) => (
    <Tooltip title={values.length ? values.map((value) => labelOf(value)).join('、') : undefined}>
      <span>+{omitted.length}</span>
    </Tooltip>
  );
}

const structureStatusLabel = (value: unknown) => (
  STRUCTURE_FILTER_OPTIONS.find((option) => option.value === value)?.label ?? String(value)
);

const SOURCE_KEYWORD_MODE_LABEL: Record<ResourceSourceDescriptor['keywordMode'], string> = {
  contains: '包含',
  glob: '通配',
  regex: '正则',
};

type ResourceDetailTabKey = 'locations' | 'structure' | 'definition' | 'panels' | 'sources';

/* 波9 S5#4：单源重扫坐标（与后端 InfrastructureResourceRefreshRequest 的定位四元组
   同构，requestedResourceTypes 省略=该源全部类型）。来源=detail.locations 按四元组
   去重；startResourceRefresh(source) 把它并入 RESOURCE_REFRESH WS 载荷即单源语义。 */
interface RefreshSourceCoordinate {
  environment: string;
  providerType: InfrastructureProviderType;
  productType: InfrastructureProductType;
  registrationAlias: string;
}

/* 2026-11-20 资源→配置打通（刀4）：位置行三坐标齐全时构造配置中心深链——复用连接中心
   W3「查看配置文件」的 connectionConfigProfileUrl（cc-ns/cc-group/cc-kw，接收端
   configCenterUrlState.readConfigCenterUrlState）。位置 VO 的 group/dataId 是
   string | null，先窄化再喂（它要求非空 string）；缺任一坐标返回 null，调用方
   不渲染入口（W3「缺字段不降级成灰项」同一判例）。导航走本页 navigate
   （reactRouterShim，与 W3 的 navigateInConsole 同实现）；/config-center 不在
   postCrossModuleNavToHost 的 path 白名单，对齐 W3 判例纯 shim 导航，不扩列。 */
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

// displayValue / RESOURCE_COLUMN_SEARCH_TEXT / consolePageType / alertType 已下沉至
// features/resource-locator/resourcePagePresentation（纯展示助手，便于单测）。

/*
 * 2026-11-19 CMP R13（对标 ES 控制台法则 24 useResultStale）：stale 判定纯函数——
 * stale = 有结果 + 记过上次成功检索的输入 + 当前输入（关键词+关键筛选）≠那次。
 * 为什么要它：改关键词/筛选后检索失败不清场（保旧数据是既有纪律），屏上结果
 * 看着像当前条件的答案、其实是旧条件的——旧结果冒充新答案是排障误导源，
 * 必须显式标旧。比较口径只含「问的是什么」：关键词/匹配模式/父路径/六类筛选；
 * 翻页、页长、排序是同一问题的分页取数，不构成不同问题，不进指纹
 * （否则翻一页也误报 stale）。数组筛选排序后比较——[a,b] 与 [b,a] 是同一道筛选。
 */
const STALE_QUERY_KEYS = [
  'keyword', 'matchMode', 'parentPath', 'environments', 'productTypes',
  'resourceTypes', 'structureStatuses', 'locationHealth', 'sourceIds',
] as const;

function staleQueryFingerprint(query: Pick<InfrastructureResourceQuery, typeof STALE_QUERY_KEYS[number]>): string {
  return STALE_QUERY_KEYS.map((key) => {
    const value = query[key];
    return Array.isArray(value) ? [...value].sort().join(',') : (value ?? '');
  }).join('|');
}

/** 三态：无结果不算（没东西可冒充新答案）；没记过成功快照不算（无从对比）；输入变了才算。 */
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

export default function ResourceLocatorPage({ active = true }: { active?: boolean } = {}) {
  const navigate = useNavigate();
  // 220 批：跨模块跳连接中心统一出口——postMessage 请门户切 tab 并透传筛选
  // （IAB 内「跳过去但没过滤」修复），iframe 内部 shim 跳转兜底（独立打开不变）
  const goConnections = useCallback((shimUrl: string) => {
    postCrossModuleNavToHost(shimUrl);
    navigate(shimUrl);
  }, [navigate]);
  /* 2026-11-19 R49 终审 P2-1 补迁：本页反馈已全部收口 notify 单源（NoticeHost 承载），
     antd useMessage 退役。历史包袱注记：messageApi 每次渲染都是新对象（连接中心
     白屏事故的根因），为此曾养过 messageApiRef 镜像让 copySafeIdentifier 保持稳定
     ——notify 是模块级函数、引用恒定，这一整类防御从此不需要。 */
  // 手动复制兜底（manualCopy）：'manual' 时抽屉已弹出（内容全选待 Ctrl+C），
  // 不再叠加 error toast——两条反馈只会干扰，不会补救。
  const copySafeIdentifier = useCallback(async (value: string, label: string) => {
    // 2026-12-02 复制回执单源：委托 copyWithToast（空值守卫 + 摘要 + unverified 自救）。
    await copyWithToast(value, label);
  }, []);

  const hasConfigPermission = useAuthStore((state) => state.hasPermission(CONFIG_PERMISSION));
  // 波14 任务9：命令面板「刷新来源」动作的权限门控——与工具栏 PermissionButton
  // (REFRESH_PERMISSION) 同一道闸（palette 命令是纯数据，门控在注入侧做）
  const hasRefreshPermission = useAuthStore((state) => state.hasPermission(REFRESH_PERMISSION));
  const sessionExpired = useAuthStore((state) => state.sessionExpired);
  const sessionToken = useAuthStore((state) => state.token);
  const [options, setOptions] = useState<InfrastructureResourceOptionsVO>(EMPTY_OPTIONS);
  const [optionsLoaded, setOptionsLoaded] = useState(false);
  // 目录全局统计：挂载时拉一次驱动 Hero 实时数字；失败保持 null，Hero 回退静态文案
  const [catalogStats, setCatalogStats] = useState<CatalogStats | null>(null);
  // 多源 SPI 声明：随统计一起拉取，弹层里展示匹配约定与可复制的契约骨架
  const [sourceDescriptors, setSourceDescriptors] = useState<ResourceSourceDescriptor[]>([]);
  // 跨页跳转（连接中心「去资源定位搜索」、行菜单「在资源中心查找」）会把筛选写进 URL query，
  // 挂载时用懒初始化读回一次：关键词进搜索框并随首次查询自动生效，env/product/type/structure
  // 等筛选也一并进入 query（各筛选控件本就绑定 query 状态）。只消费这一次，后续用户操作不被
  // URL 覆写——与连接中心 parseConnectionUrlQuery 的挂载先例同款。
  const [query, setQuery] = useState<InfrastructureResourceQuery>(() => {
    const params = new URLSearchParams(window.location.search);
    const parsed = parseLocatorQuery(params);
    // 记忆性审计#5：URL 无显式 size 时兜底 localStorage 页长（浏览器 storage 可用时）
    if (!hasExplicitPageSize(params)) {
      try {
        parsed.pageSize = readPersistedLocatorPageSize();
      } catch {
        /* 非浏览器环境/隐私模式：保持默认 */
      }
    }
    return parsed;
  });
  const [matchMode, setMatchMode] = useState<InfrastructureMatchMode>(() => query.matchMode || 'CONTAINS');
  // 2026-11-18：读数带（四格 + 更新时间）占据约 150px 且此前**无法收起**——连接中心/配置中心
  // 都有「收起概览」，资源中心漏了。这里补上并单独记偏好键（各页互不影响）。
  const { collapsed: readoutCollapsed, toggle: toggleReadout } =
    useChromeCollapse('infra.locator.overviewCollapsed.v1');
  /* 2026-12-08：对账明细升级为标准横向表格抽屉（SourceReconcileDrawer），
     彻底消灭原 97 行黑色 Tooltip 巨柱与 inline 标签堆叠；点击顶部摘要 chip 即开抽屉。 */
  const [reconcileDrawerOpen, setReconcileDrawerOpen] = useState(false);
  // Task 14：搜索框组件化（共享 SearchBox）——关键词草稿/300ms 防抖/建议防抖与取消/斜杠聚焦/
  // Escape 守卫全部内建；页面只保留两个接线：onDebouncedChange=applyKeyword（关键词变化
  // 必重置页码）与 fetchSuggestions（资源侧 /suggest 端点已上线，接真建议非降级空）。
  // 建议失败静默置空（下拉不出现），输入与搜索行为完全不受影响。
  // 2026-11-22 suggest 结构化收窄：建议请求带上当前过滤态（environments/productTypes，
  // 与列表所见同构——用户筛了 prod 就不该在建议里看到 dev 的名字）；两维全空不追加
  // 参数（与旧请求逐字一致，向后兼容）。依赖进 useCallback：SearchBox 内部经 ref 取
  // 最新 fetcher，防抖链不因依赖变化重置；其它页用 SearchBox 传自己的 fetcher，不受影响。
  const fetchSuggestions = useCallback(async (
    keyword: string,
    signal: AbortSignal,
  ): Promise<SuggestionItem[]> => {
    try {
      return resourceSuggestionItems(await fetchResourceSuggestions(keyword, signal, {
        environments: query.environments?.length ? query.environments : undefined,
        productTypes: query.productTypes?.length ? query.productTypes : undefined,
      }));
    } catch {
      return [];
    }
  }, [query.environments, query.productTypes]);
  const [records, setRecords] = useState<InfrastructureResourceGroupVO[]>([]);
  const [total, setTotal] = useState(0);
  // 2026-11-23 全栈审计：count 超预算时后端返回 total=下界估算并置 totalReliable=false。
  // 前端此前把估算当精确总数，分页器敢「跳末页」。这里保留标记并在总数旁如实标注。
  const [totalReliable, setTotalReliable] = useState(true);
  const [loading, setLoading] = useState(false);
  /* 2026-11-21 波8 B3（任务1 keyset 分页）：翻页游标锚（上一成功页的页码+末条
   * 显示名）。内存态（useRef 不进渲染），cursor 不进 URL——跳页/改排序/改筛选的
   * offset 语义与 URL 不变语义都因此保持；loadResources 内 keysetCursorFor 判定、
   * 成功后 advanceKeysetAnchor 推进、失败/回退清空。 */
  const keysetAnchorRef = useRef<KeysetCursorState | null>(null);
  /* 2026-11-21 波8 B3（任务10 from 消费端）：跨模块跳入的来源条元信息——挂载读
   * 一次（与 query 懒初始化同款），只在渲染来源条与「返回」时用，绝不进筛选
   * query（from 是 UI 元信息不是过滤字段，连接页 initialUrlQuery 先例同款）。
   * 刻意不认领 usePageUrlParamSync 键集：本页回写 effect 用 serializeLocatorQuery
   * 重建 search（不含 from），认领后首轮回写即把 from 从 URL 抹掉、二次重读永远
   * 拿不到——from 只活在首跳挂载那一刻（连接页 CONNECTION_URL_KEYS 注释同款裁决，
   * crossModuleNav 中「认领 from 键」的预期按此先例收窄）。 */
  const [navFrom] = useState(() => parseResourceLocatorFrom(window.location.search));
  const [fromBannerDismissed, setFromBannerDismissed] = useState(false);
  // 2.0.17：首载标记——Spin 只盖无数据的初次加载，翻页/筛选/WS 触发的后台刷新
  // 保持旧数据可见静默换新（此前每次刷新整表闪烁）。
  const [listLoadedOnce, setListLoadedOnce] = useState(false);
  // 2.0.21：EXACT 无命中自动回退 CONTAINS 时记录原关键词，用于提示条（分片表并入合并组场景）
  const [exactFallbackKeyword, setExactFallbackKeyword] = useState<string>();
  // 2026-11-19 CMP R13（ES 法则 24）：上次**成功**检索时用的查询快照——成功回调记录、
  // 失败不记（失败不清场时旧结果仍在屏上，保留旧快照才能判出「屏上结果 ≠ 当前输入」）。
  const [lastExecutedQuery, setLastExecutedQuery] = useState<InfrastructureResourceQuery | null>(null);
  // 审计（2026-09-04 用户硬约束「不允许弹横幅无法关闭」）：页面级横幅统一可关闭，
  // 关闭=本会话接受现状（与连接页 dismissedBanners 同款）；空态引导随数据消失不在此列
  // 记忆性 #10（2026-09-05）：关闭记忆 sessionStorage 化——F5 后不重弹已
  // 知悉横幅，关标签页即清（会话级，不永久吞新告警）。
  const [dismissedBanners, dismissBanner] = useSessionDismissedBanners(
    'infra.locator.dismissedBanners.v1');
  // 回退触发的重载不吞掉刚设置的提示条（ref 标记自体续跑）
  const exactFallbackReloadRef = useRef(false);
  const [listErrorCode, setListErrorCode] = useState<string>();
  // A3: options（筛选选项）失败独立于列表错误——列表可能成功而选项失败，各有重试入口。
  const [optionsLoadFailed, setOptionsLoadFailed] = useState(false);
  const [optionsErrorCode, setOptionsErrorCode] = useState<string>();
  const [selectedResourceKey, setSelectedResourceKey] = useState<string>();
  const [drawerOpen, setDrawerOpen] = useState(false);
  const [detailTabKey, setDetailTabKey] = useState<ResourceDetailTabKey>('locations');
  // 记忆性审计#2：上次停留的详情 tab（会话级即可——跨刷新记忆价值低、侵入大）
  const lastDetailTabKeyRef = useRef<ResourceDetailTabKey>('locations');
  const [detail, setDetail] = useState<InfrastructureResourceDetailVO | null>(null);
  const [detailLoading, setDetailLoading] = useState(false);
  const [detailErrorCode, setDetailErrorCode] = useState<string>();
  const [actionLoading, setActionLoading] = useState<string>();
  const [tableMetadata, setTableMetadata] = useState<InfrastructureTableMetadataVO | null>(null);
  const [tableMetadataLoading, setTableMetadataLoading] = useState(false);
  const [tableMetadataErrorCode, setTableMetadataErrorCode] = useState<string>();
  const [selectedVariantId, setSelectedVariantId] = useState<string>();
  // 1.0.5 定义区（TOPIC 配置 / INDEX mapping）：懒加载——切到定义 Tab 才请求
  const [definitionText, setDefinitionText] = useState<string>();
  /*
   * 2026-11-18：定义/映射视图检索。
   * 上一轮把检索加在 `ResourceDetailPanels` 的 SectionTable 上，但 ES 的「Mapping & Settings」
   * 渲染的是 `jsonHighlightTokens` 拼的 <pre>——走不到那个组件，等于对最常见的资源类型摸不到。
   * 这里按同一体验补上：**高亮 + 命中计数**。JSON 是 token 拼接，过滤会破坏结构，故不隐藏未命中部分。
   */
  const [definitionNeedle, setDefinitionNeedle] = useState('');
  const definitionView = useMemo(() => {
    if (!definitionText) {
      return { nodes: [] as ReactNode[], count: 0 };
    }
    const needle = definitionNeedle.trim().toLowerCase();
    const tokens = jsonHighlightTokens(definitionText);
    if (!needle) {
      return {
        nodes: tokens.map((token, index) => (
          <span key={index} className={`infra-ddl-token-${token.kind}`}>{token.text}</span>
        )),
        count: 0,
      };
    }
    let count = 0;
    /* 命中高亮 2026-12-03 收编：切分走 utils/highlightText（字面），渲染走
       HighlightText——页面不再自绘 <mark>；token 色由外层 span 继承，视觉不变。 */
    const nodes: ReactNode[] = tokens.map((token, index) => {
      count += splitLiteralHits(token.text, needle).filter((segment) => segment.hit).length;
      return (
        <span key={`t${index}`} className={`infra-ddl-token-${token.kind}`}>
          <HighlightText text={token.text} keyword={needle} literal />
        </span>
      );
    });
    return { nodes, count };
  }, [definitionText, definitionNeedle]);
  const [definitionLoading, setDefinitionLoading] = useState(false);
  const [definitionErrorCode, setDefinitionErrorCode] = useState<string>();
  const [definitionLoadedKey, setDefinitionLoadedKey] = useState<string>();
  // 1.0.9→1.0.19 位置卡折叠：>4 处时默认只展示前 3 处（kafka 32 处位置的长滚动实测教训）
  const [locationsExpanded, setLocationsExpanded] = useState(false);
  // 1.0.10「包含表」：DATABASE 详情懒加载该库表清单（parentPath 精确过滤）
  const [databaseTables, setDatabaseTables] = useState<{
    total: number; records: InfrastructureResourceGroupVO[];
  } | null>(null);
  const [databaseTablesLoading, setDatabaseTablesLoading] = useState(false);
  // 「包含表」请求失败单独成态：null 既可能是没加载也可能是失败，此前两者都渲染成
  // 空区块——用户把加载失败误读成"该库没有表"
  const [databaseTablesError, setDatabaseTablesError] = useState(false);
  const pageRef = useRef<HTMLDivElement>(null);
  const [tableContentWidth, setTableContentWidth] = useState(0);
  // 表体滚动高度由视口实测驱动（首帧按 window.innerHeight 估算，消除从 320px 跳变的布局偏移）
  const [locatorTableScrollHeight, setLocatorTableScrollHeight] = useState(() => {
    if (typeof window === 'undefined' || !Number.isFinite(window.innerHeight) || window.innerHeight <= 0) {
      return 320;
    }
    return calculateLocatorTableScrollHeight(window.innerHeight, 290, 64);
  });
  const listRequestRef = useRef(0);
  const detailRequestRef = useRef(0);
  const tableMetadataRequestRef = useRef(0);
  /** 2026-11-27：table-metadata 真实读中间件——换资源/关抽屉即 abort（序号守卫只防串号，不省源压力）。 */
  const tableMetadataAbortRef = useRef<AbortController | null>(null);
  const [socketConnected, setSocketConnected] = useState(false);
  const [progress, dispatchProgress] = useReducer(connectionProgressReducer, undefined, emptyConnectionProgress);
  const [refreshModalOpen, setRefreshModalOpen] = useState(false);
  const [refreshStarting, setRefreshStarting] = useState<string>();
  const [cancellingRefresh, setCancellingRefresh] = useState(false);
  /* R53（2026-11-19，债清战役）：「指定刷新」scopedRefresh 状态与 _startScopedRefresh
     回调全家删除——2026-09-01 起 WS 版逐源刷新取代后零调用方（Q 工蚁 R49 已核），
     留档仅增阅读面。 */
  const handledRefreshJobRef = useRef<string | null>(null);
  const longJobActive = progress.status === 'RUNNING' || progress.status === 'STARTING';
  // 刷新弹窗终态（COMPLETED/PARTIAL/FAILED/CANCELLED）的诚实结果视图；
  // 进行态返回 null，由进行中/排队分支承载
  const refreshOutcome = connectionJobOutcome(progress);
  // 2026-11-19 CMP R13（ES 法则 24）：屏上结果是否已落后于当前输入。在途检索（loading）
  // 不提示——结果马上要被替换，闪现一瞬只是噪音；失败落定后提示条才真正有话要说。
  const resultStale = !loading && isResultStale(lastExecutedQuery, query, records.length > 0);

  const loadOptions = useCallback(async () => {
    try {
      setOptions(await getInfrastructureResourceOptions());
      setOptionsLoaded(true);
      setOptionsLoadFailed(false);
      setOptionsErrorCode(undefined);
    } catch (error) {
      setOptionsLoaded(false);
      setOptionsLoadFailed(true);
      setOptionsErrorCode(error instanceof ApiError ? error.domainCode : undefined);
    }
  }, []);

  const loadResources = useCallback(async (nextQuery: InfrastructureResourceQuery) => {
    const requestId = ++listRequestRef.current;
    setLoading(true);
    setListErrorCode(undefined);
    // 精确回退提示只对当次生效：回退重载自身不清提示，其余新查询清掉旧提示
    if (exactFallbackReloadRef.current) {
      exactFallbackReloadRef.current = false;
    } else {
      setExactFallbackKeyword(undefined);
    }
    try {
      /*
       * 2026-11-18：生产实测这条查询**冷缓存约 9 秒（贴着 PG statement timeout）、热缓存 0.5 秒**，
       * 于是首查时好时坏——失败时用户看到 0 行 + 红色横幅。索引并不缺（半连接用的
       * idx_infra_resource_logical_identity 已存在），9s 是 RDS 把投影表页读进缓冲池的成本。
       * 这里做一次性重试：第二次几乎必然命中缓存（0.5s）。把"失败"换成"慢一次但成功"。
       * 只重试一次、且只在首载/查询失败时——不做无限重试，避免放大慢库压力。
       */
      let result: Awaited<ReturnType<typeof searchInfrastructureResources>>;
      /* 波8 B3（任务1）：连续向下翻页（上一成功页+1）且无显式排序时带 cursor——
       * 后端 selectPageKeyset 走 display_name > :cursor 恒定 O(1)；其余一切情况
       * （跳页/排序态/筛选变化重查/自动刷新 tick）cursor 为 undefined 走 offset，
       * URL 与行为语义均不变。 */
      const keysetCursor = keysetCursorFor(keysetAnchorRef.current, nextQuery);
      const requestQuery = keysetCursor
        ? { ...nextQuery, cursor: keysetCursor }
        : nextQuery;
      try {
        result = await searchInfrastructureResources(requestQuery);
      } catch {
        await new Promise((resolve) => window.setTimeout(resolve, 400));
        result = await searchInfrastructureResources(requestQuery);
      }
      if (requestId === listRequestRef.current) {
        // 2.0.21：分片表并入合并组后，单张分片表名（如 xxx_sharding_2017_06）在
        // EXACT 语义下必然落空（独立 doc 已并入组）。自动回退包含匹配——组名是
        // 单表名的前缀，CONTAINS 必命中合并组；切换查询状态而非局部重查，
        // 保证翻页/排序等后续查询走同一语义。
        if (nextQuery.matchMode === 'EXACT' && (result.total || 0) === 0 && nextQuery.keyword) {
          exactFallbackReloadRef.current = true;
          setExactFallbackKeyword(nextQuery.keyword);
          // 回退换语义重查：旧游标锚失效，清空防错位
          keysetAnchorRef.current = null;
          // 模式选择器与查询状态同步切换（applyMatchMode 同款两态联动）
          setMatchMode('CONTAINS');
          setQuery({ ...nextQuery, matchMode: 'CONTAINS' });
          return;
        }
        // 记忆性审计#7：越界页码回第 1 页重查（对齐连接页 958-966 纪律）——
        // 陈旧分享链接 page=880 或手改 URL 停在空列表、分页器悬空 880 页不可归因
        const effectivePage = nextQuery.pageNum || 1;
        const effectiveSize = nextQuery.pageSize || DEFAULT_PAGE_SIZE;
        const maxPage = Math.max(1, Math.ceil((result.total || 0) / effectiveSize));
        if (effectivePage > maxPage && effectivePage > 1) {
          keysetAnchorRef.current = null;
          setQuery((current) => ({ ...current, pageNum: 1 }));
          return;
        }
        setRecords(result.records || []);
        setTotal(result.total || 0);
        setTotalReliable(result.totalReliable !== false);
        // keyset 锚推进：本页末条显示名成为下一页游标（resourceDisplayName 与
        // 投影 display_name 同口径）；空页/末条无名不立锚（下一页回 offset）
        const pageRecords = result.records || [];
        keysetAnchorRef.current = advanceKeysetAnchor(
          effectivePage,
          pageRecords.length
            ? resourceDisplayName(pageRecords[pageRecords.length - 1])
            : null);
        // 2026-11-19 CMP R13：成功才记查询快照（失败不记）——isResultStale 靠它
        // 判「屏上结果对应哪一次输入」，用户改输入后检索失败时旧结果不再冒充新答案。
        setLastExecutedQuery(nextQuery);
      }
    } catch (error) {
      if (requestId === listRequestRef.current) {
        // 刷新失败不清场：保留已呈现数据与总数（对齐连接中心 loadConnections），
        // 错误由横幅单点表达——"有数据→整页清空只剩表头"的跳变让用户误以为数据没了；
        // 首载失败时 records 本就是空数组，行为不变
        keysetAnchorRef.current = null;
        setListErrorCode(error instanceof ApiError && error.domainCode ? error.domainCode : 'REQUEST_FAILED');
      }
    } finally {
      if (requestId === listRequestRef.current) {
        setLoading(false);
        setListLoadedOnce(true);
      }
    }
  }, []);

  const loadDetail = useCallback(async (resourceKey: string) => {
    const requestId = ++detailRequestRef.current;
    setDetailLoading(true);
    setDetailErrorCode(undefined);
    try {
      const result = await getInfrastructureResourceDetail(resourceKey);
      if (requestId === detailRequestRef.current) {
        setDetail(result);
      }
    } catch (error) {
      if (requestId === detailRequestRef.current) {
        // 刷新失败不清场：验证成功后紧接着的详情重拉一旦瞬时失败，不该让抽屉从
        // 完整四 tab 跌落为一条错误 Alert（对齐列表区"刷新失败保旧数据"纪律）
        setDetailErrorCode(error instanceof ApiError && error.domainCode ? error.domainCode : 'REQUEST_FAILED');
      }
    } finally {
      if (requestId === detailRequestRef.current) {
        setDetailLoading(false);
      }
    }
  }, []);

  const [drawerNavStack, setDrawerNavStack] = useState<DrawerNavEntry[]>([]);
  const [drawerDrilling, setDrawerDrilling] = useState(false);
  /* 2026-11-27：抽屉级环境上下文（跨环境对比）——资源族跨多环境时在顶部统一切换，
     空 = 全部/自动 fail-over。切环境同步刷新位置卡、表结构、元信息与云实时工作台。 */
  const [sourceEnvironment, setStructureEnvironment] = useState<string | undefined>();

  // 2026-11-24 深链：?resourceKey=<键> 或 ?openKey=<键>&env=<环境> 直接打开该资源详情
  // （MCP console-link、连接详情抽屉「承载资源」直跳与外部分享共用）。只读坐标，不带凭据；
  // 键形白名单只挡路径分隔/尖括号等 URL 噪音，非法时忽略。
  const openFromUrlParams = useCallback(() => {
    const resourceKeyParam = new URLSearchParams(window.location.search).get('resourceKey');
    const searchParams = new URLSearchParams(window.location.search);
    const key = resourceKeyParam || searchParams.get('openKey');
    if (!key || !/^[A-Za-z0-9._:-]{1,128}$/.test(key)) {
      return;
    }
    const envParam = (searchParams.get('env') || '').trim();
    if (envParam && /^[A-Za-z0-9._-]{1,32}$/.test(envParam)) {
      setStructureEnvironment(envParam);
    }
    setDrawerNavStack([]);
    setSelectedResourceKey(key);
    setDrawerOpen(true);
    void loadDetail(key);
  }, [loadDetail]);

  useEffect(() => {
    openFromUrlParams();
  }, [openFromUrlParams]);

  // KeepAlive 二次进入深链消费：从连接抽屉点「打开详情 →」带 ?openKey=&env= 回资源页时直接唤起抽屉
  useEffect(() => {
    const onHashChange = () => {
      if (!window.location.hash.startsWith('#/resource-locator')) {
        return;
      }
      openFromUrlParams();
    };
    window.addEventListener('hashchange', onHashChange);
    return () => window.removeEventListener('hashchange', onHashChange);
  }, [openFromUrlParams]);

  useEffect(() => {
    void loadOptions();
  }, [loadOptions]);

  // 第七轮：目录统计失败不再与"无统计"同叙事且不可恢复——独立失败位给重试入口；
  // 2026-12-07 韧性加固：已加载统计永不在刷新抖动时清空，首屏瞬时失败自动静默重试 1 次（1.5s）后再显紧凑降级提示
  const [catalogStatsFailed, setCatalogStatsFailed] = useState(false);
  const [catalogStatsErrorDetail, setCatalogStatsErrorDetail] = useState<string | null>(null);
  const catalogStatsRef = useRef<CatalogStats | null>(null);
  catalogStatsRef.current = catalogStats;
  const statsRetryTimerRef = useRef<number | null>(null);
  const statsRetryAttemptedRef = useRef(false);
  const loadCatalogStats = useCallback((opts?: { isRetry?: boolean; silent?: boolean }) => {
    getCatalogStats()
      .then((stats) => {
        if (statsRetryTimerRef.current !== null) {
          window.clearTimeout(statsRetryTimerRef.current);
          statsRetryTimerRef.current = null;
        }
        statsRetryAttemptedRef.current = false;
        setCatalogStats(stats);
        setCatalogStatsFailed(false);
        setCatalogStatsErrorDetail(null);
      })
      .catch((error: unknown) => {
        if (isRequestCancelled(error)) {
          return;
        }
        if (catalogStatsRef.current !== null || opts?.silent) {
          return;
        }
        if (!opts?.isRetry && !statsRetryAttemptedRef.current) {
          statsRetryAttemptedRef.current = true;
          if (statsRetryTimerRef.current !== null) {
            window.clearTimeout(statsRetryTimerRef.current);
          }
          statsRetryTimerRef.current = window.setTimeout(() => {
            statsRetryTimerRef.current = null;
            loadCatalogStats({ isRetry: true });
          }, 1500);
          return;
        }
        setCatalogStatsFailed(true);
        setCatalogStatsErrorDetail(requestFailureReason(error));
      });
  }, []);
  useEffect(() => {
    loadCatalogStats();
    return () => {
      if (statsRetryTimerRef.current !== null) {
        window.clearTimeout(statsRetryTimerRef.current);
        statsRetryTimerRef.current = null;
      }
    };
  }, [loadCatalogStats]);

  const sseCatalogRefreshRef = useRef<number | null>(null);
  useEffect(() => () => {
    if (sseCatalogRefreshRef.current !== null) {
      window.clearTimeout(sseCatalogRefreshRef.current);
      sseCatalogRefreshRef.current = null;
    }
  }, []);
  const sseStream = useInfraStatusStream({
    enabled: !sessionExpired,
    onEvent: (event) => {
      if (!isCatalogRefreshSignal(event)) {
        return;
      }
      if (sseCatalogRefreshRef.current !== null) {
        window.clearTimeout(sseCatalogRefreshRef.current);
      }
      sseCatalogRefreshRef.current = window.setTimeout(() => {
        sseCatalogRefreshRef.current = null;
        loadCatalogStats({ silent: true });
        void loadOptions();
      }, 600);
    },
  });

  /* 波7 K5（2026-11-21 聚合识别）：实例×类型矩阵 / 跨源审计是目录级快照端点，
     抽屉打开才拉（懒加载——关闭态零请求）；失败置 null，抽屉内给「后端未提供」
     诚实空态（沿列漏斗契约⑧缺席降级先例，不拿当前页数据冒充）。 */
  const [matrixOpen, setMatrixOpen] = useState(false);
  const [matrix, setMatrix] = useState<InstanceTypeMatrixVO | null>(null);
  const [matrixLoading, setMatrixLoading] = useState(false);
  useEffect(() => {
    if (!matrixOpen) return;
    let cancelled = false;
    setMatrixLoading(true);
    getInstanceTypeMatrix()
      .then((data) => { if (!cancelled) setMatrix(data); })
      .catch(() => { if (!cancelled) setMatrix(null); })
      .finally(() => { if (!cancelled) setMatrixLoading(false); });
    return () => { cancelled = true; };
  }, [matrixOpen]);

  const [auditOpen, setAuditOpen] = useState(false);
  const [adoptionAudit, setAdoptionAudit] = useState<AdoptionAuditVO | null>(null);
  const [adoptionAuditLoading, setAdoptionAuditLoading] = useState(false);
  useEffect(() => {
    if (!auditOpen) return;
    let cancelled = false;
    setAdoptionAuditLoading(true);
    getAdoptionAudit()
      .then((data) => { if (!cancelled) setAdoptionAudit(data); })
      .catch(() => { if (!cancelled) setAdoptionAudit(null); })
      .finally(() => { if (!cancelled) setAdoptionAuditLoading(false); });
    return () => { cancelled = true; };
  }, [auditOpen]);

  // 单源/旧后端没有来源声明端点：静默保持空数组，弹层回退为仅计数筛选
  useEffect(() => {
    let cancelled = false;
    getLocatorSources()
      .then((sources) => {
        if (!cancelled) setSourceDescriptors(sources);
      })
      .catch(() => {});
    return () => {
      cancelled = true;
    };
  }, []);

  useEffect(() => {
    void loadResources(query);
  }, [loadResources, query]);

  /* 二百四十四批（G 批）：自动刷新——tick 保当前 query 静默重拉（保页码）；
     在途/loading 时 guard 跳过本轮（core tick 再验） */
  const [autoRefreshSec, setAutoRefreshSec] = useState(0);
  useAutoRefreshX({
    intervalSec: autoRefreshSec,
    tick: () => void loadResources(query),
    guard: () => !loading,
    active,
  });

  // 2.0.33 状态持久化：全量 query 回写 URL（q/mode/env/product/type/structure/parent/
  // page/size 全部经 serializeLocatorQuery——内部含 pageToParams 对偶契约与 size 白名单）。
  // 此前只同步页码、筛选变化不重写——刷新/切浏览器/跨页返回时筛选直接跳回 URL 里的
  // 旧状态（用户实测"状态跳转丢失"的资源页根因）。replaceState 不产生历史条目，
  // 返回键回到的是上一页面而非上一筛选（与连接中心同款纪律）。
  /* KeepAlive 二次进入 URL 重读（2026-11-20）：上方挂载懒初始化（useState 初值里的
     parseLocatorQuery）只消费首挂载那一次，切 tab 后页面常驻不重挂——连接中心
     「去资源定位搜索」/「返回资源」再跳进来时参数全丢（navigatePanelTarget 注释
     同款实证）。这里监听 hashchange 重读：应用链与挂载路径完全同款（parseLocatorQuery
     + 无显式 size 时的页长记忆兜底 + matchMode 派生），setQuery 后列表请求与 URL
     回写两个 effect 自动跟进。防自覆盖依赖「本页回写走 replaceState 不派发事件」
     （reactRouterShim 包装同样不派发），机制注记见 usePageUrlParamSync.ts。
     声明在下方回写 effect 之前：该 effect 的依赖数组要引用 refreshConsumed（渲染期
     立即求值，先声明才不触发 TDZ）。 */
  const refreshConsumed = usePageUrlParamSync({
    keys: LOCATOR_URL_KEYS,
    routeHash: '#/resource-locator',
    apply: (params) => {
      const parsed = parseLocatorQuery(params);
      if (!hasExplicitPageSize(params)) {
        try {
          parsed.pageSize = readPersistedLocatorPageSize();
        } catch {
          /* 非浏览器环境/隐私模式：保持默认（与挂载路径同款兜底） */
        }
      }
      setMatchMode(parsed.matchMode || 'CONTAINS');
      setQuery(parsed);
    },
  });

  useEffect(() => {
    const qs = serializeLocatorQuery(query).toString();
    window.history.replaceState(null, '', qs ? `${window.location.pathname}?${qs}` : window.location.pathname);
    // consumed 对齐（P1）：本回写走 replaceState 不派发事件，usePageUrlParamSync 感知
    // 不到筛选已变——末尾显式对齐，否则用户页内改筛选后，他页跳回携带与挂载时相同的
    // 参数会被同值守卫静默吞掉。幂等：快照相同无副作用。
    refreshConsumed();
  }, [query, refreshConsumed]);

  const updateFilter = useCallback(<K extends keyof InfrastructureResourceQuery>(
    key: K,
    value: InfrastructureResourceQuery[K],
  ) => {
    setQuery((current) => ({ ...current, [key]: value, pageNum: 1 }));
  }, []);

  const toggleSource = useCallback((sourceId: string) => {
    setQuery((current) => {
      const next = new Set(current.sourceIds || []);
      if (next.has(sourceId)) next.delete(sourceId);
      else next.add(sourceId);
      return { ...current, sourceIds: next.size ? [...next] : undefined, pageNum: 1 };
    });
  }, []);

  const applyKeyword = useCallback((value: string) => {
    const keyword = value.trim();
    updateFilter('keyword', keyword || undefined);
  }, [updateFilter]);

  // 2.0.43「库.表」限定名：把整串 keyword 拆成 parentPath=库 + keyword=表 的精确组合。
  // 直接搜整串会走 BM25 ||| 的 OR 语义（含库名或含表名的一切都召回），拆开才是精确命中。
  // 沿用 showAllTablesOfDatabase 的纪律：matchMode 同步复位 + 保留用户当前页长。
  const applyQualifiedName = useCallback((qualified: { parentPath: string; keyword: string }) => {
    setMatchMode('CONTAINS');
    setQuery({
      parentPath: qualified.parentPath,
      keyword: qualified.keyword,
      pageNum: 1,
      pageSize: query.pageSize || DEFAULT_PAGE_SIZE,
    });
  }, [query.pageSize]);

  const resetFilters = useCallback(() => {
    // Task 14：关键词清空由 SearchBox 受控 value='' 回填（草稿内化于组件），
    // 页面不再自持 keywordInput 镜像
    setQuery({ pageNum: 1, pageSize: query.pageSize || DEFAULT_PAGE_SIZE });
    setMatchMode('CONTAINS');
  }, [query.pageSize]);

  // 第二十七轮：面板内资源名跳转（如 Kafka 面板消费组名→资源中心搜该消费组）。
  // KeepAlive 同页不重挂载——navigate() 只改 URL 不动页面 state（产线 IAB 实证：
  // URL 已切换而列表还停在旧搜索的「跳转表象失效」），必须 setQuery 直接驱动查询，
  // URL 由 query→replaceState effect 自动同步（showAllTablesOfDatabase 同款纪律）；
  // 抽屉随手收起，落点列表不被源抽屉遮挡。只带 keyword+type 不筛产品——同名跨产品
  // 也全列出，用户在结果里辨认同源那行（契约测试锁定该口径）。
  const navigatePanelTarget = useCallback((resourceName: string, resourceType: string) => {
    setDrawerOpen(false);
    setMatchMode('CONTAINS');
    setQuery({
      keyword: resourceName,
      resourceTypes: [resourceType as InfrastructureResourceType],
      pageNum: 1,
      pageSize: query.pageSize || DEFAULT_PAGE_SIZE,
    });
  }, [query.pageSize]);

  /* 常用视图（SavedView 扩 resource-locator）：统一经 useSavedViews + SavedViewsMenu。 */
  const applySavedViewQuery = useCallback((next: InfrastructureResourceQuery) => {
    setMatchMode(next.matchMode || 'CONTAINS');
    setQuery({ ...next, pageSize: query.pageSize || DEFAULT_PAGE_SIZE });
  }, [query.pageSize]);
  const savedViewFeedback = useMemo<SavedViewsFeedback>(
    () => savedViewNotifier(notify), [],
  );
  const savedViewsState = useSavedViews({
    scope: 'resource-locator',
    query,
    save: saveResourceSavedView,
    parseFragment: queryFromResourceSavedView,
    replaceQuery: applySavedViewQuery,
    feedback: savedViewFeedback,
  });

  // Plan2-C3：命令面板。⌘K/Ctrl+K 原生监听（Ctrl+F 由 ConsoleTable 统一接管）。
  const [paletteOpen, setPaletteOpen] = useState(false);
  usePageHotkeys('.infrastructure-resource-locator', [
    { key: 'k', onTrigger: () => setPaletteOpen((open) => !open) },
  ]);

  const applyMatchMode = useCallback((mode: InfrastructureMatchMode) => {
    setMatchMode(mode);
    updateFilter('matchMode', mode);
  }, [updateFilter]);

  // 形参收到 resourceKey 一项：本函数只用它定位（setSelectedResourceKey + loadDetail），
  // 收窄后表格行（整条 VO）与命令面板（只有 objectKey）都能直接传，无需伪造整条记录
  const openDetail = useCallback((
    record: Pick<InfrastructureResourceGroupVO, 'resourceKey'>,
    tabKey?: ResourceDetailTabKey,
    options?: { pushStack?: boolean; environment?: string | null },
  ) => {
    if (options?.pushStack && detail && detail.resource.resourceKey !== record.resourceKey) {
      const currentEntry: DrawerNavEntry = {
        resourceKey: detail.resource.resourceKey,
        resourceName: detail.resource.logicalResourceName || detail.resource.resourceName || detail.resource.resourceKey,
        resourceType: detail.resource.resourceType,
        environment: sourceEnvironment ?? null,
      };
      setDrawerNavStack((prev) => {
        const tail = prev[prev.length - 1];
        if (tail?.resourceKey === currentEntry.resourceKey) return prev;
        return [...prev.slice(-11), currentEntry];
      });
    } else if (!options?.pushStack) {
      setDrawerNavStack([]);
    }
    if (options?.environment !== undefined) {
      setStructureEnvironment(options.environment || undefined);
    } else if (!options?.pushStack) {
      setStructureEnvironment(undefined);
    }
    // 换资源即作废旧表元/定义请求并复位各态：防 A 资源晚到的响应污染 B 的抽屉
    tableMetadataRequestRef.current += 1;
    tableMetadataAbortRef.current?.abort();
    definitionRequestRef.current += 1;
    definitionAbortRef.current?.abort();
    setTableMetadata(null);
    setTableMetadataLoading(false);
    setTableMetadataErrorCode(undefined);
    setDefinitionLoading(false);
    setDefinitionErrorCode(undefined);
    setSelectedVariantId(undefined);
    setSelectedResourceKey(record.resourceKey);
    setDrawerOpen(true);
    // 记忆性审计#2：未显式指定 tab 时落回用户上次停留的 tab（「结构/定义」是排障
    // 高频停留位，每次回「位置」迫使重复点击）；显式传入（如「查看结构」跳转）仍优先
    setDetailTabKey(tabKey || lastDetailTabKeyRef.current || 'locations');
    setDetail(null);
    void loadDetail(record.resourceKey);
  }, [detail, loadDetail, sourceEnvironment]);

  const popDrawerNav = useCallback((targetIndex?: number) => {
    setDrawerNavStack((prev) => {
      if (!prev.length) return prev;
      const idx = targetIndex !== undefined ? targetIndex : prev.length - 1;
      const entry = prev[idx];
      if (!entry) return prev;
      const remaining = prev.slice(0, idx);
      tableMetadataRequestRef.current += 1;
      tableMetadataAbortRef.current?.abort();
      definitionRequestRef.current += 1;
      definitionAbortRef.current?.abort();
      setTableMetadata(null);
      setTableMetadataLoading(false);
      setTableMetadataErrorCode(undefined);
      setDefinitionLoading(false);
      setDefinitionErrorCode(undefined);
      setSelectedVariantId(undefined);
      setStructureEnvironment(entry.environment || undefined);
      setSelectedResourceKey(entry.resourceKey);
      setDrawerOpen(true);
      setDetail(null);
      void loadDetail(entry.resourceKey);
      return remaining;
    });
  }, [loadDetail]);

  /** 抽屉内跨资源直钻（Topic ↔ 消费组 / Queue ↔ Exchange / Alias ↔ Index）：命目录则压入面包屑栈就地打开，未命中则平滑回退列表检索。 */
  const drillDrawerResource = useCallback(async (
    target: CloudLiveNavigateTarget | { keyword: string; resourceType: string; environment?: string },
  ) => {
    const keyword = target.keyword.trim();
    if (!keyword || drawerDrilling) return;
    setDrawerDrilling(true);
    try {
      const exactResult = await searchInfrastructureResources({
        keyword,
        matchMode: 'EXACT',
        resourceTypes: [target.resourceType as InfrastructureResourceType],
        ...(target.environment ? { environments: [target.environment] } : {}),
        pageNum: 1,
        pageSize: 5,
      });
      let candidates = exactResult.records;
      if (!candidates.length && target.environment) {
        const broadExact = await searchInfrastructureResources({
          keyword,
          matchMode: 'EXACT',
          resourceTypes: [target.resourceType as InfrastructureResourceType],
          pageNum: 1,
          pageSize: 5,
        });
        candidates = broadExact.records;
      }
      if (!candidates.length) {
        const fuzzy = await searchInfrastructureResources({
          keyword,
          matchMode: 'CONTAINS',
          resourceTypes: [target.resourceType as InfrastructureResourceType],
          pageNum: 1,
          pageSize: 5,
        });
        candidates = fuzzy.records;
      }
      if (candidates.length) {
        const lower = keyword.toLowerCase();
        const hit = candidates.find((c) => (
          (c.logicalResourceName || '').toLowerCase() === lower
          || (c.resourceName || '').toLowerCase() === lower
        )) ?? candidates[0];
        const nextTab: ResourceDetailTabKey = (
          target.resourceType === 'TOPIC'
          || target.resourceType === 'CONSUMER_GROUP'
          || target.resourceType === 'QUEUE'
          || target.resourceType === 'EXCHANGE'
        ) ? 'panels' : 'locations';
        openDetail(hit, nextTab, {
          pushStack: true,
          environment: target.environment ?? sourceEnvironment ?? null,
        });
        return;
      }
      notify(`目录中未找到「${keyword}」，已切换为列表检索`, { tone: 'info' });
    } catch {
      // 查找失败回退列表检索，不阻断排障
    } finally {
      setDrawerDrilling(false);
    }
    navigatePanelTarget(keyword, target.resourceType);
  }, [drawerDrilling, navigatePanelTarget, openDetail, sourceEnvironment]);

  /*
   * 2026-11-19：抽屉内上一条/下一条资源。看库表结构时经常要连着翻，
   * 此前只能关抽屉→回列表找下一条→再打开。位置按当前列表顺序算，只在本页 records 内移动。
   */
  const detailAdjacentHint = useMemo(() => {
    if (!detail) {
      return null;
    }
    const index = records.findIndex((record) => record.resourceKey === detail.resource.resourceKey);
    if (index < 0) {
      return null;
    }
    return {
      hasPrev: index > 0,
      hasNext: index < records.length - 1,
      position: `${index + 1}/${records.length}`,
    };
  }, [records, detail]);

  const navigateDetailAdjacent = useCallback((step: number) => {
    if (!detail) {
      return;
    }
    const index = records.findIndex((record) => record.resourceKey === detail.resource.resourceKey);
    const target = index >= 0 ? records[index + step] : undefined;
    if (target) {
      openDetail(target);
    }
  }, [records, detail, openDetail]);

  const closeDetail = useCallback(() => {
    setDrawerOpen(false);
    setDrawerNavStack([]);
    setStructureEnvironment(undefined);
    setCloudLiveReady(false);
    setCloudLiveHasGroups(false);
    setCloudLiveContext(null);
    setSelectedCloudLocation(undefined);
    // 关闭抽屉时在飞请求落地必须被守卫丢弃（并真中止请求——它读的是中间件）
    tableMetadataRequestRef.current += 1;
    tableMetadataAbortRef.current?.abort();
    compareRequestRef.current += 1;
    compareAbortRef.current?.abort();
    definitionRequestRef.current += 1;
    definitionAbortRef.current?.abort();
    setTableMetadata(null);
    setTableMetadataLoading(false);
    setTableMetadataErrorCode(undefined);
    setSelectedVariantId(undefined);
  }, []);

  // 1.0.10「查看全部表」：关闭抽屉，列表筛选设为「该库 EXACT + 表类型」——
  // 1.0.14 起走 parentPath 精确参数（URL 态 parent 同步），不再借 keyword EXACT 间接命中
  const showAllTablesOfDatabase = useCallback((databaseName: string) => {
    setDrawerOpen(false);
    // matchMode state 同步复位：跳转后请求实际走默认 CONTAINS，工具栏选择器
    // 若仍显示 EXACT 就是 UI 与真实语义漂移（resetFilters 同款纪律）
    setMatchMode('CONTAINS');
    setQuery({
      parentPath: databaseName,
      resourceTypes: ['TABLE'],
      pageNum: 1,
      // 沿用用户当前页长（2.0.18 前硬编码 20，会静默重置选择）
      pageSize: query.pageSize || DEFAULT_PAGE_SIZE,
    });
  }, [query.pageSize]);

  // 1.0.10「所在库」chip 可点：唯一命中直开库详情；多命中退化为列表筛选
  // 2026-09-03：慢网往返防连点——命中标签期间忽略重复点击
  const [parentDbResolving, setParentDbResolving] = useState(false);
  const openParentDatabase = useCallback(async (databaseName: string) => {
    if (parentDbResolving) {
      return;
    }
    setParentDbResolving(true);
    try {
      const result = await searchInfrastructureResources({
        keyword: databaseName,
        matchMode: 'EXACT',
        resourceTypes: ['DATABASE'],
        pageNum: 1,
        pageSize: 5,
      });
      if (result.records.length >= 1) {
        const lower = databaseName.trim().toLowerCase();
        const hit = result.records.find((r) => (
          (r.logicalResourceName || '').toLowerCase() === lower
          || (r.resourceName || '').toLowerCase() === lower
        )) ?? (result.records.length === 1 ? result.records[0] : undefined);
        if (hit) {
          openDetail(hit, 'locations', { pushStack: true, environment: sourceEnvironment ?? null });
          return;
        }
      }
    } catch {
      // 查找失败不阻塞——退化为列表筛选
    } finally {
      setParentDbResolving(false);
    }
    setDrawerOpen(false);
    // query 带 matchMode:'EXACT'——工具栏选择器必须同步真实语义
    setMatchMode('EXACT');
    setQuery({
      keyword: databaseName,
      matchMode: 'EXACT',
      resourceTypes: ['DATABASE'],
      pageNum: 1,
      pageSize: query.pageSize || DEFAULT_PAGE_SIZE,
    });
  }, [parentDbResolving, openDetail, query.pageSize, sourceEnvironment]);

  const loadTableMetadata = useCallback(async (resourceKey: string, variantId: string, environment?: string) => {
    const requestId = ++tableMetadataRequestRef.current;
    tableMetadataAbortRef.current?.abort();
    const controller = new AbortController();
    tableMetadataAbortRef.current = controller;
    setTableMetadataLoading(true);
    setTableMetadataErrorCode(undefined);
    try {
      const result = await getInfrastructureTableMetadata(
        resourceKey, variantId, environment, { signal: controller.signal });
      if (requestId === tableMetadataRequestRef.current) {
        setTableMetadata(result);
      }
    } catch (error) {
      if (requestId === tableMetadataRequestRef.current && !isRequestCancelled(error)) {
        setTableMetadata(null);
        setTableMetadataErrorCode(error instanceof ApiError && error.domainCode ? error.domainCode : 'REQUEST_FAILED');
      }
    } finally {
      if (requestId === tableMetadataRequestRef.current) {
        setTableMetadataLoading(false);
      }
    }
  }, []);

  const selectVariant = useCallback((resourceKey: string, variantId: string) => {
    setSelectedVariantId(variantId);
    void loadTableMetadata(resourceKey, variantId, sourceEnvironment);
  }, [loadTableMetadata, sourceEnvironment]);

  const drawerEnvOptions = useMemo(() => {
    const counts = new Map<string, number>();
    for (const loc of detail?.locations || []) {
      const env = (loc.effectiveEnvironment || loc.environment || '').trim();
      if (!env) continue;
      counts.set(env, (counts.get(env) ?? 0) + 1);
    }
    if (counts.size === 0 && detail?.resource.environments?.length) {
      for (const env of detail.resource.environments) {
        if (!env) continue;
        counts.set(env, 1);
      }
    }
    return [...counts.entries()]
      .sort(([a], [b]) => {
        const diff = envPriority(a) - envPriority(b);
        return diff !== 0 ? diff : a.localeCompare(b);
      })
      .map(([env, count]) => ({ env, count }));
  }, [detail]);

  const effectiveDrawerEnv = sourceEnvironment
    || (drawerEnvOptions.length === 1 ? drawerEnvOptions[0].env : undefined);

  const drawerInstanceOptions = useMemo(() => {
    if (!detail?.locations?.length) {
      return [] as Array<{
        key: string;
        env: string;
        providerType: string;
        providerLabel: string;
        instanceName: string;
        instanceId?: string;
      }>;
    }
    const targetNorm = normalizeDrawerEnvKey(effectiveDrawerEnv);
    const seen = new Map<string, {
      key: string;
      env: string;
      providerType: string;
      providerLabel: string;
      instanceName: string;
      instanceId?: string;
    }>();
    for (const loc of detail.locations) {
      const env = (loc.effectiveEnvironment || loc.environment || '').trim();
      if (targetNorm && normalizeDrawerEnvKey(env) !== targetNorm) {
        continue;
      }
      const providerType = String(loc.providerType || '');
      const instanceName = (loc.instanceName || loc.instanceId || loc.registrationAlias || '').trim();
      if (!instanceName && !providerType) continue;
      const key = `${normalizeDrawerEnvKey(env)}|${providerType}|${loc.instanceId || instanceName}`;
      if (!seen.has(key)) {
        seen.set(key, {
          key,
          env,
          providerType,
          providerLabel: providerTypeLabel(loc.providerType),
          instanceName: instanceName || providerTypeLabel(loc.providerType),
          instanceId: loc.instanceId || undefined,
        });
      }
    }
    return [...seen.values()];
  }, [detail, effectiveDrawerEnv]);

  const selectDrawerEnvironment = useCallback((nextEnv: string | null) => {
    const normalized = nextEnv || undefined;
    setStructureEnvironment(normalized);
    setSelectedCloudLocation(undefined);
    setCloudLiveContext(null);
    setCloudLiveHasGroups(false);
    if (detail && detail.resource.resourceType === 'TABLE' && detail.structureVariants.length) {
      const matchedVariant = normalized
        ? detail.structureVariants.find((v) => (v.environments || []).includes(normalized))
        : undefined;
      const targetVariantId = matchedVariant?.structureVariantId
        || selectedVariantId
        || detail.structureVariants[0]?.structureVariantId;
      if (targetVariantId) {
        setSelectedVariantId(targetVariantId);
        void loadTableMetadata(detail.resource.resourceKey, targetVariantId, normalized);
      }
    }
  }, [detail, loadTableMetadata, selectedVariantId]);

  const selectDrawerInstance = useCallback((next: CloudLiveLocationSelection | undefined) => {
    setSelectedCloudLocation(next);
    if (next?.environment && normalizeDrawerEnvKey(next.environment) !== normalizeDrawerEnvKey(sourceEnvironment)) {
      setStructureEnvironment(next.environment);
    }
  }, [sourceEnvironment]);

  /* ══ 2026-11-21 波8 B3 + 2026-12-08 多环境表结构对比 ══
   * 支持任意两环境（如 QA vs PROD）或任意两结构变体对比：
   * 优先调 GET /table-schema-diff，后端不支持时自动降级并行调用 table-metadata，
   * 零阻断呈现列差异 + 索引差异 + 行数/存储容量对比 + 仅看差异开关。 */
  const [cloudLiveReady, setCloudLiveReady] = useState(false);
  const [cloudLiveHasGroups, setCloudLiveHasGroups] = useState(false);
  const [cloudLiveContext, setCloudLiveContext] = useState<CloudLiveActiveContext | null>(null);
  const [selectedCloudLocation, setSelectedCloudLocation] = useState<CloudLiveLocationSelection | undefined>(undefined);
  const [mappingViewMode, setMappingViewMode] = useState<'table' | 'json'>('table');
  const [structureDiffOpen, setStructureDiffOpen] = useState(false);
  const [diffVariantB, setDiffVariantB] = useState<string>();
  const [diffEnvA, setDiffEnvA] = useState<string>();
  const [diffEnvB, setDiffEnvB] = useState<string>();
  const [diffOnlyChanged, setDiffOnlyChanged] = useState(false);
  const [compareLeftMetadata, setCompareLeftMetadata] = useState<InfrastructureTableMetadataVO | null>(null);
  const [compareMetadata, setCompareMetadata] = useState<InfrastructureTableMetadataVO | null>(null);
  const [compareLoading, setCompareLoading] = useState(false);
  const [compareErrorCode, setCompareErrorCode] = useState<string>();
  const compareRequestRef = useRef(0);
  const compareAbortRef = useRef<AbortController | null>(null);
  const loadCompareMetadata = useCallback(async (
    resourceKey: string,
    variantId: string,
    options?: { leftEnv?: string; rightEnv?: string; leftVariantId?: string },
  ) => {
    const requestId = ++compareRequestRef.current;
    compareAbortRef.current?.abort();
    const controller = new AbortController();
    compareAbortRef.current = controller;
    setCompareLoading(true);
    setCompareErrorCode(undefined);
    const leftEnv = options?.leftEnv;
    const rightEnv = options?.rightEnv;
    const leftVariantId = options?.leftVariantId;
    try {
      // 优先走聚合表结构对比接口（后端已提供或演示站环境）；缺端点时无缝回落双侧 table-metadata
      let resolvedLeft: InfrastructureTableMetadataVO | null = null;
      let resolvedRight: InfrastructureTableMetadataVO | null = null;
      try {
        const diffResp = await fetchTableSchemaDiff(resourceKey, {
          leftEnvironment: leftEnv,
          rightEnvironment: rightEnv,
          leftVariantId,
          rightVariantId: variantId,
          signal: controller.signal,
        });
        resolvedLeft = diffResp?.left ?? diffResp?.leftMetadata ?? null;
        resolvedRight = diffResp?.right ?? diffResp?.rightMetadata ?? null;
      } catch (diffErr) {
        if (isRequestCancelled(diffErr)) {
          throw diffErr;
        }
      }
      if (!resolvedRight) {
        const needLeftFetch = Boolean(leftEnv && leftVariantId && leftEnv !== sourceEnvironment);
        const [fetchedLeft, fetchedRight] = await Promise.all([
          needLeftFetch
            ? getInfrastructureTableMetadata(resourceKey, leftVariantId!, leftEnv, { signal: controller.signal })
            : Promise.resolve(null),
          getInfrastructureTableMetadata(resourceKey, variantId, rightEnv, { signal: controller.signal }),
        ]);
        resolvedLeft = fetchedLeft;
        resolvedRight = fetchedRight;
      }
      if (requestId === compareRequestRef.current) {
        setCompareLeftMetadata(resolvedLeft);
        setCompareMetadata(resolvedRight);
      }
    } catch (error) {
      if (requestId === compareRequestRef.current && !isRequestCancelled(error)) {
        setCompareLeftMetadata(null);
        setCompareMetadata(null);
        setCompareErrorCode(error instanceof ApiError && error.domainCode ? error.domainCode : 'REQUEST_FAILED');
      }
    } finally {
      if (requestId === compareRequestRef.current) {
        setCompareLoading(false);
      }
    }
  }, [sourceEnvironment]);

  // 内联 Redis Key 探活抽屉（2026-12-08：Redis 资源页直接安全只读探活，免去 3 跳去连接中心）
  const [probeTarget, setProbeTarget] = useState<InlineRedisProbeTarget | null>(null);
  const [probeKey, setProbeKey] = useState('');
  const [probeLoading, setProbeLoading] = useState(false);
  const [probeResult, setProbeResult] = useState<RedisKeyProbeResult | null>(null);
  const [probeError, setProbeError] = useState<string | null>(null);
  const [probeElapsedMs, setProbeElapsedMs] = useState<number | null>(null);
  const probeRequestRef = useRef(0);

  const openInlineRedisProbe = useCallback((target: InlineRedisProbeTarget) => {
    probeRequestRef.current += 1;
    setProbeLoading(false);
    setProbeTarget(target);
    setProbeKey('');
    setProbeResult(null);
    setProbeError(null);
    setProbeElapsedMs(null);
  }, []);

  const closeInlineRedisProbe = useCallback(() => {
    probeRequestRef.current += 1;
    setProbeLoading(false);
    setProbeTarget(null);
    setProbeKey('');
    setProbeResult(null);
    setProbeError(null);
    setProbeElapsedMs(null);
  }, []);

  const runInlineRedisProbe = useCallback(async () => {
    if (!probeTarget) return;
    const key = probeKey.trim();
    if (!key) return;
    const requestId = ++probeRequestRef.current;
    setProbeLoading(true);
    setProbeError(null);
    const startedAt = performance.now();
    try {
      const result = await probeRedisKey(probeTarget.connectionId, key);
      if (requestId !== probeRequestRef.current) return;
      setProbeElapsedMs(Math.max(1, Math.round(performance.now() - startedAt)));
      setProbeResult(result);
    } catch (error) {
      if (requestId !== probeRequestRef.current) return;
      const text = redisProbeFailureText(error);
      setProbeResult(null);
      setProbeElapsedMs(null);
      setProbeError(text);
      notify(text, { tone: 'warning' });
    } finally {
      if (requestId === probeRequestRef.current) {
        setProbeLoading(false);
      }
    }
  }, [probeKey, probeTarget]);

  const probePresentation = probeResult ? redisKeyProbePresentation(probeResult) : null;

  useEffect(() => () => {
    compareAbortRef.current?.abort();
  }, []);

  // 换资源/换环境时重置云实时就绪态（新资源重新判定）
  useEffect(() => {
    setCloudLiveReady(false);
    setCloudLiveHasGroups(false);
    setCloudLiveContext(null);
  }, [selectedResourceKey, sourceEnvironment]);

  useEffect(() => {
    setSelectedCloudLocation(undefined);
  }, [selectedResourceKey]);

  // 换资源/关抽屉时清对比态（diff 开关与变体/环境选择不跨资源残留）
  useEffect(() => {
    setStructureDiffOpen(false);
    setDiffVariantB(undefined);
    setDiffEnvA(undefined);
    setDiffEnvB(undefined);
    setDiffOnlyChanged(false);
    setCompareLeftMetadata(null);
    setCompareMetadata(null);
    setCompareErrorCode(undefined);
    setMappingViewMode('table');
  }, [selectedResourceKey]);

  // 对比开启即拉取跨环境 / 跨变体结构差异
  useEffect(() => {
    if (!structureDiffOpen || !selectedResourceKey) {
      return;
    }
    const variants = detail?.structureVariants || [];
    const effectiveVar = selectedVariantId || variants[0]?.structureVariantId;
    const leftVar = (diffEnvA
      ? variants.find((v) => (v.environments || []).includes(diffEnvA))?.structureVariantId
      : undefined) || effectiveVar;
    const rightVar = (diffEnvB
      ? variants.find((v) => (v.environments || []).includes(diffEnvB))?.structureVariantId
      : undefined) || diffVariantB || effectiveVar;
    if (!rightVar) {
      return;
    }
    void loadCompareMetadata(selectedResourceKey, rightVar, {
      leftEnv: diffEnvA || sourceEnvironment || tableMetadata?.environment,
      rightEnv: diffEnvB,
      leftVariantId: leftVar,
    });
  }, [
    structureDiffOpen, selectedResourceKey, diffVariantB, diffEnvA, diffEnvB,
    detail, selectedVariantId, sourceEnvironment, tableMetadata?.environment, loadCompareMetadata,
  ]);

  // 1.0.5 定义区加载：按定义能力位分发到对应懒加载端点（1.0.6 起由后端 definitionKind 驱动）
  const definitionRequestRef = useRef(0);
  /** 2026-11-27：定义区读的是中间件（Kafka describe / ES mapping）——关抽屉/换资源即 abort。 */
  const definitionAbortRef = useRef<AbortController | null>(null);
  const loadDefinition = useCallback(async (resourceKey: string, definitionKind: string) => {
    // 全页最后一个没有竞态守卫的加载器补齐 requestRef：A 资源定义在途时经「包含表」
    // 链切到 B，A 晚到的响应会把 A 的 DDL 写进 B 的抽屉
    const requestId = ++definitionRequestRef.current;
    definitionAbortRef.current?.abort();
    const controller = new AbortController();
    definitionAbortRef.current = controller;
    setDefinitionLoading(true);
    setDefinitionErrorCode(undefined);
    try {
      const options = { signal: controller.signal };
      const result = definitionKind === 'TOPIC_CONFIG'
        ? await getInfrastructureTopicConfig(resourceKey, options)
        : definitionKind === 'CONSUMER_GROUP_DETAIL'
          ? await getInfrastructureConsumerGroupDetail(resourceKey, options)
          : await getInfrastructureIndexMapping(resourceKey, options);
      if (requestId !== definitionRequestRef.current) {
        return;
      }
      setDefinitionText(result.definitionText);
      setDefinitionLoadedKey(resourceKey);
    } catch (error) {
      if (requestId !== definitionRequestRef.current || isRequestCancelled(error)) {
        // 取消不是失败：不上错误态（关抽屉/换资源时用户已离开）
        return;
      }
      setDefinitionText(undefined);
      setDefinitionErrorCode(error instanceof ApiError && error.domainCode ? error.domainCode : 'REQUEST_FAILED');
    } finally {
      if (requestId === definitionRequestRef.current) {
        setDefinitionLoading(false);
      }
    }
  }, []);

  // 定义 Tab 懒加载触发：切入 definition 且当前资源未加载过时拉取。
  // 失败也必须停手（definitionErrorCode 守卫）：effect 依赖 definitionLoading，
  // 失败只置 errorCode 不写 loadedKey 时，loading true→false 的每次抖动都会
  // 重入 effect 连发请求——对后端形成无退避重试风暴（重试由用户点按钮驱动）。
  useEffect(() => {
    if (detailTabKey !== 'definition' || !detail) {
      return;
    }
    const definitionKind = detail.capabilities?.definitionKind;
    if (!definitionKind) {
      return;
    }
    if (definitionLoading || definitionErrorCode || definitionLoadedKey === detail.resource.resourceKey) {
      return;
    }
    void loadDefinition(detail.resource.resourceKey, definitionKind);
  }, [detailTabKey, detail, definitionLoading, definitionErrorCode, definitionLoadedKey, loadDefinition]);

  // 切换资源时重置定义区缓存（definitionLoadedKey 记忆上一个 key）
  useEffect(() => {
    if (detail && definitionLoadedKey && definitionLoadedKey !== detail.resource.resourceKey) {
      setDefinitionText(undefined);
      setDefinitionErrorCode(undefined);
    }
  }, [detail, definitionLoadedKey]);

  // 切换资源时位置卡折叠复位（新资源默认回到紧凑视图）
  useEffect(() => {
    setLocationsExpanded(false);
  }, [detail?.resource.resourceKey]);

  // 1.0.10：DATABASE 详情「包含表」懒加载——parentPath 精确过滤该库表；
  // 1.0.15 扩展 SCHEMA：PG 系表的父级路径是 schema（库→schema→表两级里表的直接容器）
  // 换资源/非库资源时清空，防 A 库的表清单污染 B 资源。requestRef 计数让失败后的
  // 「重试」与换资源竞态共用同一套作废逻辑。
  const databaseTablesRequestRef = useRef(0);
  const loadDatabaseTables = useCallback(async (resourceName: string) => {
    const requestId = ++databaseTablesRequestRef.current;
    setDatabaseTablesLoading(true);
    setDatabaseTablesError(false);
    try {
      const result = await searchInfrastructureResources({
        resourceTypes: ['TABLE'],
        parentPath: resourceName,
        pageNum: 1,
        // 双源注册下同名表是多逻辑组——去重后约半；取 16 条保证唯一名展示量 ≈8
        pageSize: 16,
      });
      if (requestId === databaseTablesRequestRef.current) {
        setDatabaseTables(result);
      }
    } catch {
      if (requestId === databaseTablesRequestRef.current) {
        setDatabaseTables(null);
        setDatabaseTablesError(true);
      }
    } finally {
      if (requestId === databaseTablesRequestRef.current) {
        setDatabaseTablesLoading(false);
      }
    }
  }, []);

  useEffect(() => {
    if (!detail || !['DATABASE', 'SCHEMA'].includes(detail.resource.resourceType)) {
      databaseTablesRequestRef.current += 1;
      setDatabaseTables(null);
      setDatabaseTablesLoading(false);
      setDatabaseTablesError(false);
      return;
    }
    void loadDatabaseTables(detail.resource.resourceName);
  }, [detail, loadDatabaseTables]);

  // L2②：detail 到达自动首载首个结构变体——单变体场景重选同值不触发 Select onChange，
  // 没有首载元数据永远缺席。errorCode 守卫防失败循环（失败后由用户显式重试）。
  useEffect(() => {
    if (!detail || detail.resource.resourceType !== 'TABLE') {
      return;
    }
    const variants = detail.structureVariants || [];
    if (!variants.length) {
      return;
    }
    if (selectedVariantId || tableMetadata || tableMetadataLoading || tableMetadataErrorCode) {
      return;
    }
    selectVariant(detail.resource.resourceKey, variants[0].structureVariantId);
  }, [detail, selectedVariantId, tableMetadata, tableMetadataLoading, tableMetadataErrorCode, selectVariant]);

  useEffect(() => subscribeUserEventConnectionState((state) => {
    setSocketConnected(state === 'CONNECTED');
  }), []);

  useEffect(() => subscribeUserEvent((event) => {
    if (event.type !== 'INFRA_CONNECTION_PROGRESS') {
      return;
    }
    const next = parseConnectionProgressEvent(event.data);
    if (next) {
      dispatchProgress({ type: 'PROGRESS', event: next });
    }
  }), []);

  const closeRefreshModal = useCallback(() => {
    if (progress.status === 'RUNNING' || progress.status === 'STARTING') {
      // 「点了没反应」不可接受：明示为什么不许关（进度窗口关了任务跟踪就断了）
      notify('扫描进行中，暂不能关闭进度窗口；如需放弃请先取消任务', { tone: 'warning' });
      return;
    }
    if (progress.status === 'QUEUED') {
      // QUEUED 关闭会 RESET 丢跟踪：后续事件被双匹配守卫丢弃、A2 自动刷新断链，
      // 必须二次确认并明示后果（关闭不等于取消）。
      void confirmAction({
        title: '关闭进度弹窗？',
        content: '关闭不等于取消，任务将在后台继续；完成后本页目录不会自动刷新，重新查询或刷新页面即可看到结果。',
        okText: '关闭弹窗',
        cancelText: '继续等待',
        onConfirm: () => {
          setRefreshModalOpen(false);
          dispatchProgress({ type: 'RESET' });
        },
      });
      return;
    }
    setRefreshModalOpen(false);
    dispatchProgress({ type: 'RESET' });
  }, [progress.status]);

  // A2: 扫描完成即刷新目录与筛选选项——用户关弹窗看到的就是新数据，不必再手动「重新查询」。
  // handledRefreshJobRef 与 startResourceRefresh 里的重置配套，保证每个 job 只触发一次。
  useEffect(() => {
    if (
      !progress.jobId
      || progress.status !== 'COMPLETED'
      || handledRefreshJobRef.current === progress.jobId
    ) {
      return;
    }
    handledRefreshJobRef.current = progress.jobId;
    void loadResources(query);
    void loadOptions();
    // Hero 实时数字 / 族 chip / 漂移计数同源重拉——否则重扫完成后「最新目录已发布」
    // 的终态文案与页面上仍是旧值的统计互相矛盾
    loadCatalogStats();
  }, [progress, loadResources, loadOptions, query, loadCatalogStats]);

  // 2026-09-01 指定刷新（HTTP 同步逐源）：按当前筛选（环境/产品）匹配已登记来源，
  // 替代「只有全局」的重架构——单源/少源秒级完成，不再牵一发动全身。
  // 完成后重拉目录列表；逐源失败不中断（最终统一反馈成功/失败计数）。
  // 波9 S5#4：可选 source=单源重扫坐标——RESOURCE_REFRESH WS 载荷带四元组时后端
  // 即单源语义（wildcardRefresh 五字段全空才通配全局）；R53 契约明令同步 HTTP
  // 助手（refreshInfrastructureResources）不得回归本页，单源/全局同走 WS 异步
  // 单通道——进度抽屉/取消/完成重拉链零分叉复用。
  const startResourceRefresh = useCallback(async (source?: RefreshSourceCoordinate) => {
    if (sessionExpired) {
      notify('门户会话已失效，请回到门户重新进入本控制台', { tone: 'warning' });
      return;
    }
    if (!socketConnected) {
      notify('实时通道正在连接，连接恢复后再启动刷新', { tone: 'warning' });
      return;
    }
    if (longJobActive) {
      notify('已有基础设施任务正在执行', { tone: 'warning' });
      return;
    }
    setRefreshStarting('refresh');
    try {
      const job = await requestUserEvent<InfrastructureConnectionJobVO>(
        'RESOURCE_REFRESH',
        source ? {
          environment: source.environment,
          providerType: source.providerType,
          productType: source.productType,
          registrationAlias: source.registrationAlias,
        } : {},
        20000,
      );
      handledRefreshJobRef.current = null;
      dispatchProgress({
        type: 'START',
        jobId: job.jobId,
        requestId: job.requestId,
        action: 'RESOURCE_REFRESH',
        total: job.total,
      });
      setRefreshModalOpen(true);
    } catch (error) {
      // error 档落最近警示档 warning（notify 无 error 语气档，R23a 同口径）
      notify(wsActionErrorPresentation(error instanceof Error ? error.message : ''), { tone: 'warning' });
    } finally {
      setRefreshStarting(undefined);
    }
  }, [longJobActive, sessionExpired, socketConnected]);

  const cancelResourceRefresh = useCallback(async () => {
    // QUEUED 也放行：footer 对排队任务展示「取消任务」，后端 cancel 对非终态 job 置
    // cancelRequested、markRunning 返回 false 走 CANCELLED，守卫漏放行会让按钮静默失效
    if (!progress.jobId || (progress.status !== 'QUEUED' && !longJobActive)) {
      return;
    }
    if (cancellingRefresh) {
      return;
    }
    setCancellingRefresh(true);
    try {
      await requestUserEvent<InfrastructureConnectionJobVO>(
        'CANCEL_JOB',
        { jobId: progress.jobId },
      );
      notify('取消请求已提交，将在安全边界停止', { tone: 'info' });
    } catch (error) {
      // error 档落最近警示档 warning（notify 无 error 语气档，R23a 同口径）
      notify(wsActionErrorPresentation(error instanceof Error ? error.message : ''), { tone: 'warning' });
    } finally {
      setCancellingRefresh(false);
    }
  }, [cancellingRefresh, longJobActive, progress.jobId, progress.status]);

  // scope 入参化（D3 缺口收口）：默认只验资源本身；ALL_LOCATIONS 验该资源在
  // 全部授权位置的只读探针（多位置资源才有意义，按钮按 locations.length 门控）。
  // 2026-11-25：校验会对每个授权位置真实连一次，ALL_LOCATIONS 下慢位置可达数十秒，
  // 此前只能干等（与用户「页面请求都能取消」直接冲突）。现在给 AbortController：
  // 校验中同一颗按钮切成「取消校验」，点了即断连并明说「已取消（服务端探针会自然结束）」。
  const verifyAbortRef = useRef<AbortController | null>(null);
  const cancelVerify = useCallback(() => {
    verifyAbortRef.current?.abort();
  }, []);
  const runVerify = useCallback(async (scope: 'RESOURCE_ONLY' | 'ALL_LOCATIONS' = 'RESOURCE_ONLY') => {
    if (!selectedResourceKey) {
      return;
    }
    const controller = new AbortController();
    verifyAbortRef.current = controller;
    setActionLoading('verify');
    try {
      const vo = await verifyInfrastructureResource({
        resourceKey: selectedResourceKey,
        scope,
      }, { signal: controller.signal });
      const outcome = resourceVerifyOutcome(vo);
      // 验证结论的 tone 有四档，notify 无 error 档——落最近警示档 warning（R23a 同口径）
      notify(outcome.text, { tone: outcome.tone === 'error' ? 'warning' : outcome.tone });
      await loadDetail(selectedResourceKey);
    } catch (error) {
      if (isRequestCancelled(error)) {
        // 取消不是失败：不套错误文案，也不自动重拉详情（用户已明确不要这次结果）
        notify('已取消校验（服务端只读探针会自行结束，不会改写任何数据）', { tone: 'info' });
        return;
      }
      notify(verifyErrorPresentation(
        error instanceof ApiError ? error.domainCode : undefined,
        error instanceof Error ? error.message : '',
      ).message, { tone: 'warning' });
    } finally {
      verifyAbortRef.current = null;
      setActionLoading(undefined);
    }
  }, [loadDetail, selectedResourceKey]);

  const runRefresh = useCallback(() => {
    void startResourceRefresh();
  }, [startResourceRefresh]);

  // 2026-09-01 资源本身单刷新：定向重扫该资源所属来源、只 reconcile 该资源一行
  const [refreshSingleLoading, setRefreshSingleLoading] = useState(false);
  const runRefreshSingle = useCallback(async () => {
    if (!selectedResourceKey) {
      return;
    }
    setRefreshSingleLoading(true);
    try {
      const status = await refreshInfrastructureResourceSingle(selectedResourceKey);
      notify(status === 'SUCCESS'
        ? '该资源已重扫并更新目录'
        : `扫描完成（${status}），部分位置可能未更新`, { tone: 'info' });
      await loadDetail(selectedResourceKey);
    } catch (error) {
      notify(verifyErrorPresentation(
        error instanceof ApiError ? error.domainCode : undefined,
        error instanceof Error ? error.message : '',
      ).message, { tone: 'warning' });
    } finally {
      setRefreshSingleLoading(false);
    }
  }, [loadDetail, selectedResourceKey]);

  const openConsole = useCallback(async () => {
    if (!detail) {
      return;
    }
    setActionLoading('console');
    try {
      const result = await openSafeConsoleLink(
        async () => (await getInfrastructureConsoleLink({
          resourceKey: detail.resource.resourceKey,
          pageType: consolePageType(detail.resource.resourceType),
        })).url,
        () => window.open('about:blank', '_blank'),
      );
      if (result === 'blocked') {
        notify('浏览器拦截了控制台窗口，请允许弹窗后重试', { tone: 'warning' });
      } else if (result === 'unsafe') {
        notify('控制台链接未通过安全校验', { tone: 'warning' });
      }
    } catch (error) {
      notify(consoleLinkErrorPresentation(
        error instanceof ApiError ? error.domainCode : undefined,
        error instanceof Error ? error.message : '',
      ).message, { tone: 'warning' });
    } finally {
      setActionLoading(undefined);
    }
  }, [detail]);

  // 2026-11-18：`query.x || []` 每次渲染都新建空数组——进 useCallback 依赖后每次都被判定为
  // 「变了」，下游回调与 effect 连锁重建。改为 useMemo 按字段稳定引用。
  const selectedEnvironments = useMemo(() => query.environments ?? [], [query.environments]);
  const selectedProducts = useMemo(() => query.productTypes ?? [], [query.productTypes]);
  const selectedTypes = useMemo(() => query.resourceTypes ?? [], [query.resourceTypes]);

  // listError / refreshAffordance 声明在此（而非各自的旧位置）：抽屉详情装配
  // （detailTabs，~1146 行）在工具栏装配段之前求值，其中「刷新来源（全局）」按钮
  // 消费 refreshAffordance——声明必须先于它，否则 const TDZ 在点开抽屉时
  // ReferenceError → React 18 卸载整树白屏（2026-08-31 IAB 实测抓到的 P0）。
  const listError = listErrorCode ? errorPresentation(listErrorCode) : null;
  // UAT「一个失败、一条出口」：同一次失败只在插槽留一条 kind-aware 错误条（重试/前往连接中心
  // 都在它上面）。选项失败与「结果过期」都是这次失败的衍生症状，不再各自再顶一条全宽横幅。
  const listErrorBanner = listError
    && !sessionExpired
    && !(longJobActive && listError.kind === 'not-ready')
    && !dismissedBanners.has('list-error')
    ? listError : null;
  const refreshAffordance = optionsLoaded
    ? catalogRefreshAffordance({
      sourceCount: hasConfigPermission ? options.refreshSources.length : null,
      errorKind: listError?.kind,
      environments: selectedEnvironments,
    })
    : {
      disabled: true,
      hint: optionsErrorCode
        ? `目录来源清单加载失败，暂时无法${INFRA_TERMS.refreshSources}，可稍后重试`
        : `正在加载目录来源清单，稍后可${INFRA_TERMS.refreshSources}`,
    };



  const effectiveBreakdown = useMemo(() => resourceTypeBreakdown(records), [records]);
  // 摘要行族 chip：优先用 catalog-stats 的全量 productTypeCounts（后端 group by product_type），
  // 目录统计未返回时才回退当前页计数——避免 57931 全量被当前页 20 条严重低估。
  const familyChips = useMemo(() => (
    catalogStats?.productTypeCounts?.length
      ? familyFilterChipsFromStats(catalogStats.productTypeCounts)
      : familyFilterChips(records)
  ), [catalogStats, records]);
  const dynamicSearchPlaceholder = useMemo(
    () => searchPlaceholder(effectiveBreakdown),
    [effectiveBreakdown],
  );
  const sourceDescriptorById = useMemo(
    () => new Map(sourceDescriptors.map((source) => [source.sourceId, source])),
    [sourceDescriptors],
  );
  // 来源筛选（sourceIds）此前不进「当前筛选」回声：屏上只剩该来源的行，却看不到原因，
  // 唯一清除入口埋在分页行/来源条里——用户实报「无法清除筛选」。来源也逐条入 chips。
  const activeChips = useMemo(() => {
    const chips = activeResourceFilterChips(query);
    for (const sourceId of query.sourceIds || []) {
      const descriptor = sourceDescriptorById.get(sourceId);
      chips.push({
        group: '来源',
        value: descriptor && descriptor.sourceLabel ? descriptor.sourceLabel : sourceId.slice(0, 8),
      });
    }
    return chips;
  }, [query, sourceDescriptorById]);
  const matchDisplay = activeMatchDisplay(matchMode, Boolean((query.keyword || '').trim()));
  // Task 14：意图判定改钩已提交关键词（与检索同步生效；草稿内化于 SearchBox，页面拿不到也无需拿到）
  const searchIntent = useMemo(() => detectSearchIntent(query.keyword), [query.keyword]);
  const overviewMetrics = useMemo(() => resourceOverview(records), [records]);
  // Hero 类型 chip 带实时逻辑资源数；stats 未加载（失败或进行中）时回退为无数字的类型入口
  const heroTypeCounts = useMemo(() => {
    if (catalogStats) {
      const countByType = new Map(
        catalogStats.typeCounts.map((item) => [item.resourceType, item.logicalCount] as const),
      );
      return resourceTypeOptions([...countByType.keys()]).map((option) => ({
        resourceType: option.value,
        label: option.label,
        count: countByType.get(option.value) ?? 0,
      }));
    }
    return resourceTypeOptions(options.resourceTypes).map((option) => ({
      resourceType: option.value,
      label: option.label,
      count: null,
    }));
  }, [catalogStats, options.resourceTypes]);
  // E3: 空结果引导按目录构成解释「为什么搜不到」（实例级 only / 无匹配 / 目录为空三档）。
  const guidanceBreakdown = useMemo(
    () => heroTypeCounts.map((item) => ({
      type: item.resourceType,
      label: item.label,
      count: item.count ?? 0,
    })),
    [heroTypeCounts],
  );
  const browseType = useCallback((resourceType: string) => {
    updateFilter('resourceTypes', [resourceType as InfrastructureResourceType]);
  }, [updateFilter]);

  // 表体高度 + 容器宽度合并单一 ResizeObserver（2026-12-07 消除重复观察器与窗口重排双触发）：
  // 高度 = 视口底 - 表体顶 - 分页/聚合预留（4px 滞回断环）；宽度 = 容器宽（16px 滞回断环）。
  useLayoutEffect(() => {
    let frame = 0;
    const page = pageRef.current;
    if (!page) return;
    const updateMetrics = () => {
      window.cancelAnimationFrame(frame);
      frame = window.requestAnimationFrame(() => {
        const container = page.querySelector<HTMLElement>('.infra-resource-table');
        const w = container ? container.clientWidth : 0;
        setTableContentWidth((current) =>
          current === w || Math.abs(current - w) < 16 ? current : w);

        const body = page.querySelector<HTMLElement>('.infra-resource-table .ant-table-body')
          || page.querySelector<HTMLElement>('.infra-resource-table .ant-table-tbody-virtual');
        const head = page.querySelector<HTMLElement>('.infra-resource-table .ant-table-thead');
        if (!body && !head) return;
        const bodyTop = body
          ? body.getBoundingClientRect().top
          : head!.getBoundingClientRect().bottom;
        const aggFooter = page.querySelector<HTMLElement>('.infra-resource-table .ant-table-summary');
        const nextHeight = calculateLocatorTableScrollHeight(
          window.innerHeight,
          bodyTop,
          64 + (aggFooter ? aggFooter.offsetHeight : 0),
        );
        setLocatorTableScrollHeight((current) =>
          current === nextHeight || Math.abs(current - nextHeight) < 4 ? current : nextHeight);
      });
    };
    updateMetrics();
    const resizeObserver = new ResizeObserver(updateMetrics);
    resizeObserver.observe(page);
    const tableEl = page.querySelector<HTMLElement>('.infra-resource-table');
    if (tableEl) {
      resizeObserver.observe(tableEl);
    }
    window.addEventListener('resize', updateMetrics);
    return () => {
      window.cancelAnimationFrame(frame);
      resizeObserver.disconnect();
      window.removeEventListener('resize', updateMetrics);
    };
  }, [records.length]);
  const [tablePrefs, setTablePrefs] = useState<TablePrefs>(() => {
    try {
      return mergeResourceTablePrefs(
        window.localStorage.getItem(RESOURCE_TABLE_PREFS_STORAGE_KEY));
    } catch {
      return mergeResourceTablePrefs(null);
    }
  });

  const applyTablePrefs = useCallback((next: TablePrefs) => {
    setTablePrefs(next);
    try {
      window.localStorage.setItem(RESOURCE_TABLE_PREFS_STORAGE_KEY, JSON.stringify({
        hidden: next.columns.filter((column) => !column.visible).map((column) => column.key),
        density: next.density,
        widths: next.widths,
        order: next.order,
        freezeN: next.freezeN,
      }));
    } catch {
      /* 非浏览器环境/隐私模式：仅内存态 */
    }
  }, []);

  const { moveColumnOrder, toggleColumnVisibility, setFreezeN, resetColumnWidths, applyDensity: applyTableDensity, resetAll: resetTablePrefs } = useColumnPrefs(
    RESOURCE_DEFAULT_COLUMNS, tablePrefs, applyTablePrefs, () => mergeResourceTablePrefs(null),
  );

  const resourceSortState = useMemo<ConsoleSortState | null>(() => {
    if (!query.sortBy || !query.sortOrder) return null;
    const key = query.sortBy === 'memberCount' ? 'physicalResourceCount'
      : query.sortBy === 'displayName' ? 'resourceName'
      : query.sortBy;
    return { key, direction: query.sortOrder === 'asc' ? 'asc' : 'desc' };
  }, [query.sortBy, query.sortOrder]);

  const handleResourceSortChange = useCallback((next: ConsoleSortState | null) => {
    if (!next) {
      setQuery((current) => ({ ...current, sortBy: undefined, sortOrder: undefined, pageNum: 1 }));
      return;
    }
    const sortBy = next.key === 'physicalResourceCount' ? 'memberCount'
      : next.key === 'resourceName' ? 'displayName'
      : next.key === 'instanceCount' || next.key === 'lastSeenAt' ? next.key : undefined;
    if (!sortBy) return;
    setQuery((current) => ({ ...current, sortBy, sortOrder: next.direction, pageNum: 1 }));
  }, []);

  const resetSingleColumnWidth = useCallback((key: string) => {
    const next = { ...tablePrefs.widths };
    delete next[key];
    const hasCustomOther = Object.entries(next).some(([k, w]) => {
      const def = RESOURCE_DEFAULT_COLUMNS.find((c) => c.key === k);
      return def ? Math.abs(w - def.width) > 1 : true;
    });
    applyTablePrefs({ ...tablePrefs, widths: hasCustomOther ? next : undefined });
  }, [applyTablePrefs, tablePrefs]);

  const compactViewport = useMediaQuery('(max-width: 640px)');
  const [colMenu, setColMenu] = useState<{ x: number; y: number; colKey: string } | null>(null);

  const columns = useMemo<ConsoleTableColumn<InfrastructureResourceGroupVO>[]>(
    () => buildResourceColumns({
      tablePrefs,
      records,
      query,
      tableContentWidth,
      openDetail,
      copySafeIdentifier,
      compact: compactViewport,
    }),
    [compactViewport, copySafeIdentifier, openDetail, query, records, tablePrefs, tableContentWidth],
  );

  /* ═══ 列漏斗（2026-11-21 W-FACET，标杆 ES 控制台 BrowserView QRT 列漏斗法则）═══
     四列（资源类型/产品/环境/结构状态）列头挂值分布面板，点选即回写主筛选——
     复用 query 既有字段（updateFilter 单口），与工具栏「更多筛选」Select 同状态，
     不另立筛选模型。数据源（诚实口径，不装全量）：
     ① resourceType/productType/structureStatus/environmentCounts 优先消费 REST
        catalog-stats（后端 GROUP BY 全量值分布，43k 行不打折）；
     ② 环境列 2026-11-21 波7 K5 升级：后端 catalog-stats 新增 environmentCounts
        （全量环境维聚合）后切全量口径并标「全量」；旧后端该字段缺席（undefined）
        或该维聚合失败（null）时维持「基于当前页」客户端聚合并标注——契约⑧随迁
        （判据=「有全量则全量+标注，否则当前页」，依赖后端字段而非前端硬编码）；
     ③ stats 未返回/加载失败时四列同样降级当前页聚合，面板口径标注同步降级。
     注：disabled 用 listError 内联判断而非 catalogQueryBlocked——后者定义在本段
     之后（TDZ：useMemo 回调渲染期同步执行，引用未初始化 const 会 ReferenceError）。 */
  const funnelPanels = useMemo(() => {
    const pageRows = (pick: (row: InfrastructureResourceGroupVO) => readonly string[]) => (
      aggregateArrayFieldDistribution(records, pick)
    );
    const typeRows = catalogStats?.typeCounts?.length
      ? { rows: catalogStats.typeCounts.map((item) => ({ value: item.resourceType, count: item.logicalCount })), scope: 'catalog-stats' as const }
      : { rows: pageRows((row) => [row.resourceType]), scope: 'current-page' as const };
    const productRows = catalogStats?.productTypeCounts?.length
      ? { rows: catalogStats.productTypeCounts.map((item) => ({ value: item.productType, count: item.logicalCount })), scope: 'catalog-stats' as const }
      : { rows: pageRows((row) => [row.productType]), scope: 'current-page' as const };
    const structureRows = catalogStats?.structureCounts?.length
      ? { rows: catalogStats.structureCounts.map((item) => ({ value: item.structureStatus, count: item.logicalCount })), scope: 'catalog-stats' as const }
      : { rows: pageRows((row) => (row.structureStatus ? [row.structureStatus] : [])), scope: 'current-page' as const };
    const environmentRows = catalogStats?.environmentCounts?.length
      ? { rows: catalogStats.environmentCounts.map((item) => ({ value: item.value, count: item.count })), scope: 'catalog-stats' as const }
      : { rows: pageRows((row) => row.environments ?? []), scope: 'current-page' as const };
    const funnelDisabled = listError?.kind === 'not-ready';
    return {
      resourceType: {
        label: '资源类型',
        entries: buildFunnelEntries(typeRows.rows, RESOURCE_FUNNEL_LABELERS.resourceType, RESOURCE_FUNNEL_TONES.resourceType),
        selected: query.resourceTypes ?? [],
        scope: typeRows.scope,
        disabled: funnelDisabled,
        onToggle: (value: string) => {
          const next = toggleFunnelValue(query.resourceTypes ?? [], value);
          updateFilter('resourceTypes', (next.length ? next : undefined) as InfrastructureResourceQuery['resourceTypes']);
        },
        onClear: () => updateFilter('resourceTypes', undefined),
      },
      productType: {
        label: '产品',
        entries: buildFunnelEntries(productRows.rows, RESOURCE_FUNNEL_LABELERS.productType, RESOURCE_FUNNEL_TONES.productType),
        selected: query.productTypes ?? [],
        scope: productRows.scope,
        disabled: funnelDisabled,
        onToggle: (value: string) => {
          const next = toggleFunnelValue(query.productTypes ?? [], value);
          updateFilter('productTypes', (next.length ? next : undefined) as InfrastructureResourceQuery['productTypes']);
        },
        onClear: () => updateFilter('productTypes', undefined),
      },
      environments: {
        label: '环境',
        entries: buildFunnelEntries(environmentRows.rows, RESOURCE_FUNNEL_LABELERS.environment, RESOURCE_FUNNEL_TONES.environment),
        selected: query.environments ?? [],
        scope: environmentRows.scope,
        disabled: funnelDisabled,
        onToggle: (value: string) => {
          const next = toggleFunnelValue(query.environments ?? [], value);
          updateFilter('environments', (next.length ? next : undefined) as InfrastructureResourceQuery['environments']);
        },
        onClear: () => updateFilter('environments', undefined),
      },
      structureStatus: {
        label: '结构状态',
        entries: buildFunnelEntries(structureRows.rows, RESOURCE_FUNNEL_LABELERS.structureStatus, RESOURCE_FUNNEL_TONES.structureStatus),
        selected: query.structureStatuses ?? [],
        scope: structureRows.scope,
        disabled: funnelDisabled,
        onToggle: (value: string) => {
          const next = toggleFunnelValue(query.structureStatuses ?? [], value);
          updateFilter('structureStatuses', (next.length ? next : undefined) as InfrastructureResourceQuery['structureStatuses']);
        },
        onClear: () => updateFilter('structureStatuses', undefined),
      },
    };
  }, [records, catalogStats, query.resourceTypes, query.productTypes, query.environments, query.structureStatuses, listError, updateFilter]);

  // 列头注入漏斗钮：只包 title，onHeaderCell（列宽拖拽/键盘）原样穿透——
  // 下游 visibleColumns → columnsKeyboard 的既有包装层不受影响
  const funnelColumns = useMemo(
    () => attachColumnFunnels(columns, funnelPanels),
    [columns, funnelPanels],
  );

  // 记忆性 #6：列偏好过滤层——条件列（库/Schema）逻辑之上，用户显隐偏好独立生效。
  // 列 key=dataIndex||key，与 RESOURCE_DEFAULT_COLUMNS 一一对应；scroll.x 按过滤后
  // 列宽和动态计算（既有 reduce），隐藏列不产生空横滚。
  const visibleColumnKeys = useMemo(
    () => new Set(tablePrefs.columns.filter((column) => column.visible)
      .map((column) => column.key)),
    [tablePrefs],
  );
  const visibleColumns = useMemo(() => {
    const filtered = funnelColumns.filter((column) => {
      const key = String((column as { key?: string }).key
        ?? (column as { dataIndex?: string | string[] }).dataIndex ?? '');
      // 不在偏好集合的列（如操作列，结构必显）原样保留
      if (!RESOURCE_DEFAULT_COLUMNS.some((def) => def.key === key)) {
        return true;
      }
      return visibleColumnKeys.has(key);
    });
    // 二百四十四批（E 批）：用户列序（order 未覆盖的键保持默认相对序缀后）
    // + 前 N 列冻结（名称列恒冻结=行身份，freezeN 有效值=max(n,1)；操作列 right 不动）
    const freezeCount = Math.max(tablePrefs.freezeN ?? 0, 1);
    const keyed = filtered.map((column, i) => ({
      column,
      key: String((column as { key?: string }).key
        ?? (column as { dataIndex?: string }).dataIndex ?? `#${i}`),
    }));
    return applyColumnOrder(keyed, tablePrefs.order).map(({ column }, index) => {
      if ((column as { fixed?: string }).fixed === 'right' || index >= freezeCount) {
        return column;
      }
      return (column as { fixed?: string }).fixed ? column : { ...column, fixed: 'left' as const };
    });
  }, [funnelColumns, visibleColumnKeys, tablePrefs.freezeN, tablePrefs.order]);
  const searchCols = useMemo(
    // 二百四十四批·修复：补 dataIndex fallback——RL 字面量列只有 dataIndex 没有 key，
    // 此前列键全为空串，Ctrl+F 搜索与导出列管道自 238 批起实际不可用（0 命中）
    () => visibleColumns.map(c => String((c as { key?: string }).key
      ?? (c as { dataIndex?: string | string[] }).dataIndex ?? '')),
    [visibleColumns],
  );
  // 扫描生效词=防抖后的 appliedKw（150ms），回显词只进输入框；
  // searchActive/hitIdx 值态已上移至列装配之前（列渲染的逐格高亮读它们）

  /* 「所见即所搜/所导」取文：格式化列走 RESOURCE_COLUMN_SEARCH_TEXT 显示文案，
     其余列回退原始值（对象 JSON 化，与导出同口径） */
  const searchGetText = useCallback((row: InfrastructureResourceGroupVO, col: string): unknown => {
    const fn = RESOURCE_COLUMN_SEARCH_TEXT[col];
    if (fn) return fn(row);
    const anyRow = row as unknown as Record<string, unknown>;
    if (col.includes('.')) {
      let cur: unknown = anyRow;
      for (const seg of col.split('.')) {
        if (cur == null || typeof cur !== 'object') return undefined;
        cur = (cur as Record<string, unknown>)[seg];
      }
      return cur == null ? '' : typeof cur === 'object' ? JSON.stringify(cur) : cur;
    }
    const direct = anyRow[col];
    return direct == null ? '' : typeof direct === 'object' ? JSON.stringify(direct) : direct;
  }, []);

  const findCellText = useCallback(
    (row: InfrastructureResourceGroupVO) => searchCols
      .map((col) => String(searchGetText(row, col) ?? ''))
      .join(' '),
    [searchCols, searchGetText],
  );

  const aggCells = useMemo(() => {
    if (!records.length) return null;
    const cells = new Map<string, string>();
    const numericCols = ['instanceCount'];
    const distinctCols = ['resourceType', 'productType', 'catalogStatus', 'structureStatus'];
    const anyRow = (r: InfrastructureResourceGroupVO) => r as unknown as Record<string, unknown>;
    for (const key of numericCols) {
      const text = aggCellText('numeric', records.map((r) => anyRow(r)[key]));
      if (text) cells.set(key, text);
    }
    for (const key of distinctCols) {
      const text = aggCellText('distinct', records.map((r) => anyRow(r)[key]));
      if (text) cells.set(key, text);
    }
    return cells;
  }, [records]);

  const moreFilterCount = [
    query.environments,
    query.productTypes,
    query.resourceTypes,
    query.structureStatuses,
    query.locationHealth,
  ].filter((values) => values?.length).length;
  const moreFilterSummary = useMemo(() => [
    (query.environments || []).join('/'),
    (query.productTypes || []).join('/'),
    (query.resourceTypes || []).join('/'),
    (query.structureStatuses || []).join('/'),
    (query.locationHealth || []).map(locationHealthLabel).join('/'),
  ].filter(Boolean).join(' · '), [query.environments, query.productTypes, query.resourceTypes, query.structureStatuses, query.locationHealth]);
  const moreFilterLabel = useMemo(() => {
    const values = moreFilterSummary ? moreFilterSummary.split(' · ') : [];
    if (!values.length) return '更多筛选';
    return `更多筛选 · ${values.slice(0, 3).join(' · ')}${values.length > 3 ? ' · …' : ''}`;
  }, [moreFilterSummary]);
  const clearMoreFilters = useCallback(() => {
    updateFilter('environments', undefined);
    updateFilter('productTypes', undefined);
    updateFilter('resourceTypes', undefined);
    updateFilter('structureStatuses', undefined);
    updateFilter('locationHealth', undefined);
  }, [updateFilter]);
  const aggPagerText = useMemo(() => {
    if (!aggCells) return null;
    return [rowCountText(records.length), ...aggCells.values()].join(' · ');
  }, [aggCells, records.length]);
  const [ctxMenu, setCtxMenu] = useState<{ x: number; y: number; record: InfrastructureResourceGroupVO } | null>(null);
  const copyRowJson = useCallback((record: InfrastructureResourceGroupVO) => {
    const head = ['resourceKey', ...searchCols];
    const payload = Object.fromEntries(head.map((col) => [col, searchGetText(record, col)]));
    void copySafeIdentifier(JSON.stringify(payload, null, 2), '行 JSON');
  }, [searchCols, searchGetText, copySafeIdentifier]);
  /* 2026-12-02 合并重复实现：菜单项构造收进 features/table-align/columnMenu（与连接中心同一份）。 */
  const columnMenuItems = useCallback((colKey: string) => {
    const def = RESOURCE_DEFAULT_COLUMNS.find((c) => c.key === colKey);
    return buildColumnMenuItems(
      colKey,
      {
        def,
        orderedKeys: applyColumnOrder(tablePrefs.columns, tablePrefs.order).map((c) => c.key),
        renderedIndex: visibleColumns.findIndex((c) => String(
          (c as { key?: string }).key ?? (c as { dataIndex?: string }).dataIndex ?? '',
        ) === colKey),
        freezeN: tablePrefs.freezeN ?? 0,
      },
      {
        copyTitle: () => void copySafeIdentifier(def?.title ?? colKey, '列名'),
        hide: () => toggleColumnVisibility(Array.from(visibleColumnKeys).filter((k) => k !== colKey)),
        move: (dir) => moveColumnOrder(colKey, dir),
        freeze: (n) => setFreezeN(n),
        unfreeze: () => setFreezeN(0),
      },
    );
  }, [tablePrefs, visibleColumns, visibleColumnKeys, moveColumnOrder, setFreezeN, toggleColumnVisibility, copySafeIdentifier]);

  /* 二百三十八批 I4：表数据导出（所见即所导——可见列 × 当前排序/筛选后的行集；
     二百四十四批·校准：单元格文本与扫描同口径走显示层文案） */
  function exportTable(fmt: 'csv' | 'json' | 'md' | 'xlsx') {
    const head = ['resourceKey', ...searchCols];
    const rows = records.map((r) => head.map((col) => searchGetText(r, col)));
    const stamp = exportDateStamp();
    if (fmt === 'csv') downloadText(`resource-locator-${stamp}.csv`, toCsv(head, rows), 'text/csv', { bom: true });
    else if (fmt === 'json') downloadText(`resource-locator-${stamp}.json`, toJson(head, rows), 'application/json');
    else if (fmt === 'md') downloadText(`resource-locator-${stamp}.md`, toMarkdown(head, rows), 'text/markdown');
    else downloadXlsx(`resource-locator-${stamp}.xlsx`, [
      { name: 'resources', head, rows },
      { name: 'meta', head: ['key', 'value'], rows: [
        ['导出时间', formatEpochMillis(Date.now())],
        ['页面', '资源中心'],
        ['关键词', query.keyword ?? ''],
        ['行数', String(records.length)],
        ['可见列', head.join(',')],
      ] },
    ]);
  }

  // selectedResourceKey 与 detail 同事务变迁（openDetail 同步设置），memo 在 detail 为 null 时早退，故刻意省略
  const detailTabs = useMemo(() => {
    if (!detail) {
      return [];
    }
    // 「发现位置」合并原概览内容：资源摘要 + 动作入口置顶，物理成员/发现位置与元数据逐位置合并展示，
    // 用户打开抽屉即可在当前 tab 完成「确认资源 → 看位置 → 下一步」的决策闭环。
    const actionAffordances = resourceActionAffordances(detail.capabilities);
    const disabledActionHints = disabledActionSummary(actionAffordances);
    // 1.0.9 位置卡折叠：>4 处时默认展示前 3 处（kafka 32 处长滚动实测），其余一键展开
    // 1.0.19：先按真实物理位置归并（同位置被多连接配置重复声明的聚合错误修复），prod 组排最前
    const rawLocationGroups = groupLocationsByPosition(detail.locations);
    const envFilteredLocationGroups = sourceEnvironment
      ? rawLocationGroups.filter((g) => (
        normalizeDrawerEnvKey(g.representative.effectiveEnvironment || g.environment) === normalizeDrawerEnvKey(sourceEnvironment)
      ))
      : rawLocationGroups;
    const allLocationGroups = envFilteredLocationGroups.length ? envFilteredLocationGroups : rawLocationGroups;
    // 1.0.19 权威定位：prod 组代表位置（「这库表在哪里」的生产答案）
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
    /**
     * 同源同构折叠（坐标台 2026-11-13）：跨环境部署时，同一个表在每个环境各有一张位置卡，
     * 卡里只有环境、Region、实例三个值不同——十几张卡读下来等于把同一件事读十几遍。
     *
     * 判据是**结构签名**（除环境/实例/Region/注册别名/最近确认五个「坐标值」之外的一切：
     * Provider、产品、父级路径、元数据、来源配置集合）。签名相同 = 同一张卡的多环境副本，
     * 收成一行「同构 ×n」；签名不同（结构漂移、不同 Provider）时原样铺开——那里差异本身就是信息。
     *
     * 签名 = 除「随环境变化的坐标值」外的一切。先丢掉环境相关的值再序列化，
     * 而不是序列化后做字符串替换——替换法会误伤与某个环境名恰好同值的其它字段。
     */
    const locationShape = (group: typeof allLocationGroups[number]) => JSON.stringify({
      provider: group.representative.providerType,
      product: group.representative.productType,
      parentPath: group.representative.parentPath,
      // 元数据（命名空间 / Nacos 坐标）刻意**不入签名**：Nacos 坐标里带着 dataId（含环境前缀），
      // 对安全属性做文本替换并不可靠（「qa」可能恰好是某个属性值）。同构只按结构字段判定。
    });
    const hiddenLocationCount = allLocationGroups.length - visibleLocationGroups.length;
    // 可见卡里按结构签名分组：>1 的组折叠成一行「环境徽标 + 同构 ×n」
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
    // 214 批审计#13c：列内归一化基准（列内最大值，纯函数可测）
    const scanResourceMax = Math.max(0, ...detail.scanStates.map((state) => state.resourceCount ?? 0));
    const scanDurationMax = Math.max(0, ...detail.scanStates.map((state) => state.durationMillis ?? 0));
    /* 波9 S5#4：该资源的可重扫源坐标——detail.locations 按定位四元组去重。行级
       「重扫此源」需要行→坐标 join，但 scanState.sourceKey 是 sha256（不可反解）且
       location VO 不带 sourceKey，逐行精确配对无键可用；坐标唯一时（绝大多数资源）
       表级按钮=行级语义，多源时诚实不提供（避免「重扫此源」实际扫多个源的骗人
       语义），用户走工具栏全局刷新。 */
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
    /* 2026-11-27：族内跨多环境才给「结构环境」切换——单环境资源不必多一个控件。 */
    const sourceEnvironments = [...new Set(
      (detail.locations || []).map((location) => location.environment).filter((value) => Boolean(value)),
    )].sort();
    const effectiveVariantId = selectedVariantId
      || (variants.length ? variants[0].structureVariantId : undefined);
    const columns = tableMetadata?.columns || [];
    /* 波7 K5：主键字段名集合——与预览视图 structurePreviewItems 同一推导（主键索引的
       成员列）。表格视图据此给主键字段 strong 档（主色强调），对齐预览的
       infra-tag-key 角标语言：预览有的强调，表格视图也要有。 */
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
    // Tab 顺序即决策顺序：先确认在哪（发现位置）→ 再看长什么样（表结构）→ 最后排查来源（扫描状态）
    const tabs = [
      { key: 'locations', label: '发现位置', children: locations },
    ];
    if (isTable && structure) {
      tabs.push({ key: 'structure', label: '表结构', children: structure });
    }
    // 1.0.5 定义区：TOPIC 配置 / INDEX mapping（懒加载——切入该 Tab 才请求）；
    // 1.0.6 起 Tab 显隐由后端 definitionKind 能力位驱动——ROCKETMQ 等无定义实现的产品不出死 Tab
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
    // 2026-09-04 元信息 tab：后端 panelSupported 能力位驱动显隐（同 definitionKind
    // 防死 Tab 纪律）；渲染器自管懒加载/TTL 自动刷新/手动刷新。
    // 2026-11-22 V21：「负责人 / 备注」分节随渲染器展示（catalog 级用户标注，不依赖
    // provider 分节数据）；有 config 写权才给编辑入口，保存后经 onNoteSaved 重拉
    // detail（owner/note 随 detail 重新下发，分节与主表列同源同步）。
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
  }, [
    actionLoading, cloudLiveHasGroups, cloudLiveReady, compareErrorCode, compareLeftMetadata, compareLoading, compareMetadata, copySafeIdentifier,
    databaseTables, databaseTablesError, databaseTablesLoading,
    definitionErrorCode, definitionLoadedKey, definitionLoading, definitionText,
    definitionNeedle, definitionView,
    detail, detailTabKey, diffEnvA, diffEnvB, diffOnlyChanged, diffVariantB, drillDrawerResource, effectiveDrawerEnv, goConnections, hasConfigPermission,
    loadCompareMetadata, loadDatabaseTables, loadDetail,
    loadDefinition, loadTableMetadata,
    locationsExpanded, mappingViewMode, navigate, openConsole, openDetail, openInlineRedisProbe, query,
    refreshAffordance.disabled, refreshAffordance.hint, refreshSingleLoading, refreshStarting,
    cancelVerify, runRefresh, runRefreshSingle, runVerify, selectDrawerInstance, selectVariant, selectedCloudLocation, selectedResourceKey, selectedVariantId,
    sessionExpired, showAllTablesOfDatabase, startResourceRefresh, structureDiffOpen, sourceEnvironment,
    tableMetadata, tableMetadataErrorCode, tableMetadataLoading,
  ]);

  // 元信息 tab 落点守卫：记忆停留位是 panels 但新资源不支持面板（能力位随 detail
  // 到达）时回「发现位置」，避免停在渲染不出内容的 tab 上。
  useEffect(() => {
    if (detail && detailTabKey === 'panels' && !detail.capabilities?.panelSupported) {
      setDetailTabKey('locations');
      lastDetailTabKeyRef.current = 'locations';
    }
  }, [detail, detailTabKey]);

  const driftMetric = structureDriftPresentation(overviewMetrics, Boolean(listError));
  /* 波7 K5：规模分布横条的数据面——memberHistogram 随 catalog-stats 下发；旧后端
     缺席（undefined）/聚合为空时归一函数返回 null，横条整区隐藏（不占位不装） */
  const memberHistogramBuckets = useMemo(
    () => normalizeMemberHistogram(catalogStats?.memberHistogram),
    [catalogStats],
  );
  /* ══ 波8 B3（任务4/5/6 观测读数的数据面）══
   * providerCounts/adoptedGroupTotal/sourceReconcile 随 catalog-stats 下发；
   * shardPatternCounts/未确认候选随 adoption-audit 下发（审计抽屉懒加载后留驻
   * state——常态未打开过抽屉时如实不显示，不冒充）。全部走归一函数，缺席
   * （undefined）/聚合失败（null）统一降级隐藏（契约⑧纪律）。 */
  const providerCountRows = useMemo(
    () => providerCountViews(catalogStats?.providerCounts),
    [catalogStats],
  );
  const adoptedGroupTotal = catalogStats?.adoptedGroupTotal ?? null;
  const sourceReconcileRows = useMemo(
    () => normalizeSourceReconcile(catalogStats?.sourceReconcile),
    [catalogStats],
  );
  const sourceReconcileSummary = useMemo(
    () => summarizeSourceReconcile(sourceReconcileRows),
    [sourceReconcileRows],
  );
  const shardPatternBuckets = useMemo(
    () => normalizeShardPatternCounts(adoptionAudit?.shardPatternCounts),
    [adoptionAudit],
  );
  const candidatesUnconfirmed = adoptionAudit?.candidatesUnconfirmed ?? null;
  // 数据驱动修正：漂移计数优先用 catalog-stats 的全量 structureCounts（后端按逻辑身份聚合派生），
  // 当前页 records 统计会漏报全量漂移（57931 里约 2.6% 漂移，当前页 20 条几乎必然 0）。
  const statsDriftCount = driftCountFromStats(catalogStats?.structureCounts);
  const driftCountRaw = catalogStats?.structureCounts?.length
    ? statsDriftCount
    : Number.parseInt(driftMetric.value, 10);
  // 2.0.53：stats 失败且当前页无可比对行时 value='--'，parseInt 产生 NaN 会让
  // 摘要行渲染「结构漂移 NaN」——NaN 时降级 0（chip 由 hasDrift 隐藏）
  const driftCount = Number.isNaN(driftCountRaw) ? 0 : driftCountRaw;
  /**
   * 读数可信度：目录没就绪或本次查询失败时，读数一律「—」。
   * 0 是结论（这里没有资源），「—」是实情（没拿到/还没扫）——假零比空白更危险。
   */
  const readoutUnknown = Boolean(listError) || !optionsLoaded;
  /*
   * 2026-11-18：来源弹层的检索 + 分批。实测 308 个来源一次性铺开会滚不到底、也没法筛，
   * 正是"下拉信息过多、无法展开收起"那条抱怨。判据（筛 + 截断 + 剩余数）抽成纯函数 sourcePickerView，
   * 有单测；这里只接状态。
   */
  const [sourceFilter, setSourceFilter] = useState('');
  const [sourceReveal, setSourceReveal] = useState(SOURCE_REVEAL_STEP);
  const sourceListForPopover = useMemo(
    () => sourcePickerView(sourceDescriptors, sourceFilter, sourceReveal),
    [sourceDescriptors, sourceFilter, sourceReveal],
  );
  /*
   * 2026-11-20：页头「多源 N」弹层与读数带「来源」弹层是同一来源维度的两个入口——
   * 检索/分批复用 sourcePickerView 且共用同一对 state（这里筛过、那边同步聚焦，一致的取景）。
   * sourceCounts 的量纲是 logicalCount，适配成 sourcePickerView 的 itemCount 口径。
   */
  const sourceCountsForPicker = useMemo(
    () => sourcePickerView(
      (catalogStats?.sourceCounts || []).map((source) => ({ ...source, itemCount: source.logicalCount })),
      sourceFilter,
      sourceReveal,
    ),
    [catalogStats, sourceFilter, sourceReveal],
  );
/*
 * 2026-11-18：四个读数在拿不到数据时就显示「—」，但「—」本身不解释原因——
 * 实测有用户看到四格全是破折号，无法判断是没权限、接口失败还是没扫完。
 * 这里按优先级给出每格的解释（查询失败 > 选项未就绪 > 统计范围为空 > 维度未覆盖），
 * 判据在纯函数 readoutHint 里，有单测。
 */
const readoutHints = {
  logical: readoutHint('logical', {
    listErrorReason: listError ? (catalogStatsErrorDetail ?? '列表查询失败') : null,
    optionsLoaded,
    statsLogicalCount: catalogStats?.logicalCount ?? null,
    pagePhysicalCount: overviewMetrics.physicalResources,
    hasSourceDimension: sourceDescriptors.length > 0,
  }),
  physical: readoutHint('physical', {
    listErrorReason: listError ? (catalogStatsErrorDetail ?? '列表查询失败') : null,
    optionsLoaded,
    statsLogicalCount: catalogStats?.logicalCount ?? null,
    pagePhysicalCount: overviewMetrics.physicalResources,
    hasSourceDimension: sourceDescriptors.length > 0,
  }),
  source: readoutHint('source', {
    listErrorReason: listError ? (catalogStatsErrorDetail ?? '列表查询失败') : null,
    optionsLoaded,
    statsLogicalCount: catalogStats?.logicalCount ?? null,
    pagePhysicalCount: overviewMetrics.physicalResources,
    hasSourceDimension: sourceDescriptors.length > 0,
  }),
  drift: readoutHint('drift', {
    listErrorReason: listError ? (catalogStatsErrorDetail ?? '列表查询失败') : null,
    optionsLoaded,
    statsLogicalCount: catalogStats?.logicalCount ?? null,
    pagePhysicalCount: overviewMetrics.physicalResources,
    hasSourceDimension: sourceDescriptors.length > 0,
  }),
};
  const readoutValue = (value: number) => (
    readoutUnknown ? '—' : value.toLocaleString()
  );
  const hasDrift = Number.isFinite(driftCount) && driftCount > 0;
  // 摘要行 chips 的激活态：点击即写入筛选，但此前无任何视觉回执（也看不出可再点取消）
  const familyChipActive = (chip: { productTypes: InfrastructureProductType[] }) => {
    const active = query.productTypes || [];
    return active.length === chip.productTypes.length
      && chip.productTypes.every((value) => active.includes(value));
  };
  const driftChipActive = (query.structureStatuses || []).includes('STRUCTURE_DRIFT');
  const physicalTotal = overviewMetrics.physicalResources;
  const detailError = detailErrorCode ? errorPresentation(detailErrorCode) : null;
  const optionsErrorPresentation = errorPresentation(optionsErrorCode);
  const catalogQueryBlocked = listError?.kind === 'not-ready';
  const hasActiveFilters = activeChips.length > 0;
  const showLocatorHero = records.length === 0 && !listError && !hasActiveFilters && !query.keyword;
  const freshnessLabel = catalogQueryBlocked ? '上次目录记录' : '目录更新时间';
  const freshnessText = options.catalogUpdatedAt
    ? `${freshnessLabel}：${formatDateTime(options.catalogUpdatedAt)}`
    : (optionsLoaded ? '目录尚未完成首次扫描，刷新来源后即可检索' : '正在加载目录…');
  const catalogUpdatedAtShort = options.catalogUpdatedAt
    ? // 审计#8：slice(-8) 只剩 HH:mm:ss 无日期——目录隔天未扫读起来像「刚更新」。
      // 去年留月日+时分（Intl zh-CN 定长 YYYY/MM/DD HH:mm:ss，slice(5,16)=MM/DD HH:mm）
      `更新于 ${formatDateTime(options.catalogUpdatedAt).slice(5, 16)}`
    : '目录未更新';
  const catalogGuidance = emptyCatalogGuidance({
    optionsLoaded,
    registeredSourceCount: hasConfigPermission ? options.refreshSources.length : null,
    catalogUpdatedAt: options.catalogUpdatedAt,
    // T8/T9：覆盖度不可考（null/undefined）时指引回退既有文案，不编造进度
    scanCoverage: options.scanCoverage
      ? {
        totalSources: options.scanCoverage.registeredSourceCount,
        scannedSources: options.scanCoverage.successCount
          + options.scanCoverage.partialCount
          + options.scanCoverage.failedCount,
      }
      : null,
  });
  // T10：凭据失败清单区分瞬时/持续——空目录时回答「为什么什么都没有」
  const credentialFailures = credentialFailureRows(options.scanCoverage?.failureSources);
  // 2026-11-27：未启用来源（SOURCE_DISABLED）在覆盖度里注明「其中未启用 N」——
  // 它们按 PARTIAL 落账，不注明会被读成「部分失败」。
  const disabledSourceCount = (options.scanCoverage?.failureSources || [])
    .filter((state) => state?.errorCode === 'SOURCE_DISABLED').length;
  // 215 批（#13d）：覆盖度微条投影——与 emptyCatalogGuidance 同一处 VO→视图形态适配
  const coverageBadge = scanCoverageBadge(options.scanCoverage
    ? {
      totalSources: options.scanCoverage.registeredSourceCount,
      successCount: options.scanCoverage.successCount,
      partialCount: options.scanCoverage.partialCount,
      failedCount: options.scanCoverage.failedCount,
      unscheduledCount: options.scanCoverage.unscheduledCount,
    }
    : null, disabledSourceCount);
  const requeryAffordance = catalogRequeryAffordance({
    blocked: listError?.kind === 'not-ready',
    loading,
    hasActiveFilters: Boolean(
      (query.keyword || '').trim()
      || (query.environments || []).length
      || (query.productTypes || []).length
      || (query.resourceTypes || []).length,
    ),
    hasKeyword: Boolean((query.keyword || '').trim()),
  });

  if (!sessionToken) {
    return (
      <div ref={pageRef} className="page-panel infrastructure-resource-locator">
        <ConsoleSessionGate />
      </div>
    );
  }

  return (
    <div ref={pageRef} className="page-panel infrastructure-resource-locator">
      {/* ══ 波8 B3（任务10 from 消费端，A3 移交）：跨模块跳入的来源条 ══
          仅当 URL from 参数存在时渲染（parseResourceLocatorFrom 挂载读一次）；
          标题走 labelOfFrom 单源映射（「来自接入与规则」等已注册标题，未注册
          path 回「来自${label}」拼装），label 作次级上下文。样式参考连接页来源条
          形态（Alert + infra-slim-alert 共享微条类）但用 resource-locator.css 自有
          类 infra-resource-from-banner（不碰 connections.css）；可关闭（仅组件态，
          与连接页 fromBannerDismissed 同款纪律）。 */}
      {navFrom && !fromBannerDismissed ? (
        <Alert
          className="infra-resource-from-banner infra-slim-alert"
          type="info"
          showIcon
          closable
          onClose={() => setFromBannerDismissed(true)}
          title={`${labelOfFrom(navFrom)}${navFrom.label && navFrom.label !== labelOfFrom(navFrom).replace('来自', '') ? ` · ${navFrom.label}` : ''}`}
          action={(
            <Button size="small" onClick={() => navigate(navFrom.path)}>
              返回来源页
            </Button>
          )}
        />
      ) : null}
      {/* 2.0.28：标题行只留标题+一个信息图标——三个长期静态政策 tag（目录来源/测试环境
          口径/生产只读）与目录更新时间全部收进 Tooltip；数据出处（更新时间）同时并入
          摘要行前缀，数据与出处同行呈现。 */}
      <PageMasthead
        className="infra-page-heading"
        title="资源中心"
        subtitle="跨来源检索库表与索引，查看实时元信息"
        titleExtras={(
          <>
            <Tooltip
              trigger={['hover', 'focus']}
              title={(
                <div className="infra-policy-tooltip">
                  <div>{freshnessText}</div>
                  <div>{optionsLoaded ? catalogOriginLabel(options.catalogOrigin) : '目录'}</div>
                  <div>{scopeLabel('uat')}</div>
                  {options.productionAvailable ? <div>{PRODUCTION_OBSERVE_NOTICE}</div> : null}
                </div>
              )}
            >
              {/* tabIndex：键盘 Tab 聚焦即出 tooltip——纯 hover 信息点不许键盘不可达 */}
              <Typography.Text type="secondary" className="infra-heading-info" tabIndex={0}>
                <InfoCircleOutlined /> 目录口径
              </Typography.Text>
            </Tooltip>
            <LiveTelemetryPill stream={sseStream} />
            {/* 2026-11-23 密度收口：概览开合从独占 30px 的一行收进身份条。
                概览是页面的次级信息，控制它的开关不该比读数本身更占高度。 */}
            <Button
              type="text"
              size="small"
              className="infra-chrome-toggle"
              onClick={toggleReadout}
              aria-expanded={!readoutCollapsed}
              title={readoutCollapsed ? '展开概览（目录读数带）' : '收起概览，给表格让出高度'}
            >
              {readoutCollapsed ? '展开概览' : '收起概览'}
            </Button>
          </>
        )}
        underSubtitle={catalogStatsFailed && !listError ? (
          <Tooltip
            trigger={['hover', 'focus']}
            title={catalogStatsErrorDetail ? `目录统计暂不可用：${catalogStatsErrorDetail}` : '目录统计暂不可用，点击重试'}
          >
            <Button
              size="small"
              type="text"
              icon={<ReloadOutlined />}
              onClick={() => {
                statsRetryAttemptedRef.current = false;
                loadCatalogStats();
              }}
            >
              统计暂不可用 · 重试
            </Button>
          </Tooltip>
        ) : null}
        aside={coverageBadge ? (
          /* 坐标台（2026-11-13）：统计搬进读数带（.infra-readout-band），masthead 只留
             目录覆盖度微条——「大号数字」全页只有一处，页头不再和它抢量级。
             215 批（#13d）：覆盖度微条——「已扫 X/Y」进度条+五档明细 Tooltip。
             VO→视图形态适配同 emptyCatalogGuidance；不可考/零来源时函数返回
             null 整条不渲染（T8/T9：不编造进度）。键盘 Tab 可达出明细。 */
          <Tooltip
            trigger={['hover', 'focus']}
            title={(
              <div className="infra-policy-tooltip">
                {coverageBadge.summary.map((row) => (
                  <div key={row.label}>{row.label}：{row.value}</div>
                ))}
              </div>
            )}
          >
            <span
              className={`infra-heading-coverage is-${coverageBadge.tone}`}
              tabIndex={0}
              role="img"
              aria-label={`目录覆盖度 ${coverageBadge.label}，${coverageBadge.summary.map((r) => `${r.label} ${r.value}`).join('，')}`}
            >
              <i className="infra-heading-coverage-track">
                <i className="infra-heading-coverage-fill" style={{ width: `${coverageBadge.fillPct}%` }} />
              </i>
              <span className="infra-heading-coverage-label">{coverageBadge.label}</span>
            </span>
          </Tooltip>
        ) : null}
      />

      {/* 坐标台（2026-11-13）：读数带——与连接中心同一条横向带、同一套量级。
          左 = 四格读数（逻辑资源 / 物理成员 / 来源 / 结构漂移），右 = 目录更新时间。
          失败/未就绪时读数是「—」不是 0：0 是一个结论（这里没有资源），「—」才是实情
          （没拿到/还没扫）。假零比空白更危险——它看起来像数据。 */}
      {/* 2026-11-19：断网实测（刷新时请求失败）此页**没有任何提示**——顶部继续显示上一次的
          统计与列表，用户点了「刷新」看不出发生了什么。出口是下方插槽里那条 kind-aware
          错误条（原因 + 重试/前往连接中心）；此处不再叠第二条同义横幅。 */}
      {readoutCollapsed ? null : (
        <>
        <section className="infra-readout-band" aria-label="目录读数">
        <ReadoutCell
          value={readoutValue(total)}
          label="逻辑资源"
          title={readoutHints.logical ?? undefined}
        />
        <ReadoutCell
          value={readoutValue(physicalTotal)}
          label="本页物理成员"
          title={readoutHints.physical ?? undefined}
        />
        {/*
          2026-11-18：后端 `catalog-stats` 没有 sourceCounts 这一维，这里改用**已有的**来源声明接口
          （`/resource-locator/sources`，页面本来就加载到 `sourceDescriptors`），它带
          `sourceLabel` 与 `itemCount`——比硬凑一个后端新维度更省、也更准。
          没有来源声明时显示「—」并说明原因，绝不给假零。
        */}
        {sourceDescriptors.length > 0 ? (
          <Popover
            trigger="click"
            placement="bottomLeft"
            title={`按来源筛选（共 ${sourceDescriptors.length} 个）`}
            content={(
              /*
               * 2026-11-18：实测这里有 308 个来源，此前一次性铺进弹层——
               * 既滚不到底也没有检索，"信息多到无法用"正是用户最初的抱怨形态。
               * 现在：顶部可筛 + 默认只列 12 条 + 显示更多（分批 20）。
               */
              <div style={{ display: 'flex', flexDirection: 'column', gap: 6, minWidth: 320 }}>
                <SearchInput
                  value={sourceFilter}
                  onChange={(next) => { setSourceFilter(next); setSourceReveal(SOURCE_REVEAL_STEP); }}
                  ariaLabel="按来源名 / 环境 / 区域搜索"
                  placeholder="按来源名 / 环境 / 区域搜索"
                  width="100%"
                  wrapperStyle={{ display: 'contents' }}
                />
                <Space direction="vertical" size={2}>
                  {sourceListForPopover.visible.map((source) => (
                    <Button
                      key={source.sourceId}
                      type="text"
                      size="small"
                      block
                      style={{ display: 'flex', justifyContent: 'space-between', gap: 12 }}
                      onClick={() => updateFilter('sourceIds', [source.sourceId])}
                    >
                      <span>{source.sourceLabel}</span>
                      <span style={{ fontVariantNumeric: 'tabular-nums' }}>{source.itemCount.toLocaleString()}</span>
                    </Button>
                  ))}
                </Space>
                {sourceListForPopover.remaining > 0 ? (
                  <ShowMoreRow
                    inline
                    label={`显示更多（还有 ${sourceListForPopover.remaining} 个）`}
                    onClick={() => setSourceReveal((prev) => prev + SOURCE_REVEAL_STEP)}
                  />
                ) : null}
                {sourceListForPopover.total === 0 ? (
                  <Typography.Text type="secondary">没有匹配的来源</Typography.Text>
                ) : null}
              </div>
            )}
          >
            {/* Popover 触发器要求元素能挂 ref/事件，外壳交给 wrap；读数结构仍是唯一的 ReadoutCell。 */}
            <ReadoutCell
              value={sourceDescriptors.length.toLocaleString()}
              label="来源"
              className="infra-readout-cell--action"
              wrap={({ body, classes }) => (
                <div
                  className={classes}
                  role="button"
                  tabIndex={0}
                  aria-label={`共 ${sourceDescriptors.length} 个来源，点击查看各来源的资源数`}
                  title="点击查看各来源的资源数，并可一键按来源筛选"
                >
                  {body}
                </div>
              )}
            />
          </Popover>
        ) : (
          <ReadoutCell
            value="—"
            label="来源"
            title={readoutHints.source ?? '来源不可用'}
          />
        )}
        {/*
          2026-11-18：「结构漂移 N」此前是纯数字——读得到、动不了（用户想看是哪 N 个必须自己去下方筛选器里选）。
          这里把它变成可点：与摘要行的漂移 chip 同一个动作（toggle STRUCTURE_DRIFT 筛选），
          并有 aria-pressed 与选中态样式，点了再点即取消。
          用 div+role=button 而非 <button>：沿用 .infra-readout-cell 既有样式，不加一条 CSS。
        */}
        <ReadoutCell
          value={readoutValue(driftCount)}
          label="结构漂移"
          tone={hasDrift && !readoutUnknown ? 'warn' : 'default'}
          pressed={driftChipActive}
          className={`infra-readout-cell--action${driftChipActive ? ' is-active' : ''}`}
          title={readoutUnknown ? (readoutHints.drift ?? '结构漂移不可用') : '点击只看结构漂移的资源；再点取消'}
          onClick={() => updateFilter('structureStatuses', driftChipActive ? [] : ['STRUCTURE_DRIFT'])}
        />
          {/* 2026-11-25：chips 从身份条移入读数带——身份条只留标题/覆盖度/动作；
              读数带本就是白名单内的可滚统计带，chips 是筛选动作，与读数同簇更合理。
              平板档不再出现「页头内层横滚」（reachability 判据：溢出应就地解决） */}
          <span className="infra-heading-chip-row">
            {(catalogStats?.sourceCounts?.length || 0) > 1 ? (
              <Popover
                trigger={['click']}
                placement="bottomLeft"
                content={(
                  <div className="infra-source-filter-list">
                    {/* 2026-11-20：与读数带「来源」弹层对齐——同一维度两个入口共用检索+分批，
                        此前全量铺开，来源多时弹层数屏长（读数带弹层 2026-11-18 已修，这里补齐） */}
                    <SearchInput
                      value={sourceFilter}
                      onChange={(next) => { setSourceFilter(next); setSourceReveal(SOURCE_REVEAL_STEP); }}
                      ariaLabel="按来源名搜索"
                      placeholder="按来源名搜索"
                      width="100%"
                      wrapperStyle={{ display: 'contents' }}
                      inputStyle={{ marginBottom: 4 }}
                    />
                    {sourceCountsForPicker.visible.map((source) => {
                      const active = (query.sourceIds || []).includes(source.sourceId);
                      const descriptor = sourceDescriptorById.get(source.sourceId);
                      // 来源约定摘要单行省略（CSS ellipsis）时悬停给全串——口径与显示同串，不另编说明
                      const ruleSummary = descriptor ? `P${descriptor.priority} · ${descriptor.itemCount} 项 · ${descriptor.rules.length ? `${descriptor.rules.length} 条规则 · ` : ''}${SOURCE_KEYWORD_MODE_LABEL[descriptor.keywordMode]} ${descriptor.keywordFields.join('/')}` : '';
                      return (
                        <div key={source.sourceId} className="infra-source-filter-row">
                          <button
                            type="button"
                            aria-pressed={active}
                            className={`infra-source-filter-item${active ? ' is-active' : ''}`}
                            onClick={() => toggleSource(source.sourceId)}
                          >
                            <span>{source.sourceLabel}</span>
                            <span className="infra-source-filter-count">{source.logicalCount.toLocaleString()} 条</span>
                          </button>
                          {descriptor ? (
                            <div className="infra-source-filter-meta">
                              <span className="infra-source-filter-rule" title={ruleSummary}>
                                {ruleSummary}
                              </span>
                              <Tooltip title="复制来源约定（不含数据）">
                                <button
                                  type="button"
                                  className="infra-source-filter-copy"
                                  aria-label={`复制${source.sourceLabel}的来源约定`}
                                  onClick={() => void copySafeIdentifier(descriptor.contract, `${source.sourceLabel}来源约定`)}
                                >
                                  <CopyOutlined />
                                </button>
                              </Tooltip>
                            </div>
                          ) : null}
                        </div>
                      );
                    })}
                    {sourceCountsForPicker.remaining > 0 ? (
                      <ShowMoreRow
                        inline
                        label={`显示更多（还有 ${sourceCountsForPicker.remaining} 个）`}
                        onClick={() => setSourceReveal((prev) => prev + SOURCE_REVEAL_STEP)}
                      />
                    ) : null}
                    {sourceCountsForPicker.total === 0 ? (
                      <Typography.Text type="secondary">没有匹配的来源</Typography.Text>
                    ) : null}
                    {query.sourceIds?.length ? (
                      <button
                        type="button"
                        className="infra-source-filter-clear"
                        onClick={() => updateFilter('sourceIds', undefined)}
                      >
                        清除来源筛选
                      </button>
                    ) : null}
                    <div className="infra-source-filter-note">跨源按优先级合并，重复资源只保留高优先级来源</div>
                  </div>
                )}
              >
                <button
                  type="button"
                  className={`infra-resource-summary-chip${query.sourceIds?.length ? ' is-active' : ''}`}
                  aria-label="按来源筛选"
                >
                  多源 {catalogStats!.sourceCounts!.length}
                </button>
              </Popover>
            ) : null}
            {familyChips.map((chip) => (
              <button
                key={chip.family}
                type="button"
                className={`infra-resource-summary-chip${familyChipActive(chip) ? ' is-active' : ''}`}
                aria-pressed={familyChipActive(chip)}
                onClick={() => updateFilter('productTypes', familyChipActive(chip) ? [] : chip.productTypes)}
              >
                {chip.label}
              </button>
            ))}
            {hasDrift ? (
              <button
                type="button"
                className={`infra-resource-summary-chip infra-resource-summary-chip--warn${driftChipActive ? ' is-active' : ''}`}
                aria-pressed={driftChipActive}
                onClick={() => updateFilter('structureStatuses', driftChipActive ? [] : ['STRUCTURE_DRIFT'])}
              >
                <WarningOutlined /> 结构漂移 {driftCount.toLocaleString()}
              </button>
            ) : (
              <span className="infra-heading-drift-plain">结构漂移 {readoutValue(driftCount)}</span>
            )}
            {/* 第四十九轮：结构健康热力格独立入口——与漂移 chip 的 toggle 语义解耦
                （同钮双职责会导致重渲锚点替换 Popover 开不住），点格=联动筛选 */}
            {(catalogStats?.productStructureCounts?.length || 0) > 0 ? (
              <Popover
                trigger={['click']}
                placement="bottomLeft"
                overlayClassName="infra-health-grid-popover"
                content={(
                  <HealthHeatGrid
                    counts={catalogStats?.productStructureCounts || []}
                    onPick={(productType: string, structureStatus: string) => {
                      setQuery((current) => ({
                        ...current,
                        productTypes: [productType] as InfrastructureProductType[],
                        structureStatuses: [structureStatus] as InfrastructureStructureStatus[],
                        pageNum: 1,
                      }));
                    }}
                  />
                )}
              >
                <button
                  type="button"
                  className="infra-resource-summary-chip"
                  aria-label="打开产品结构健康热力格"
                >
                  结构健康
                </button>
              </Popover>
            ) : null}
          </span>
        <span className="infra-readout-note">{catalogUpdatedAtShort}</span>
      </section>
      {/* 2026-12-07 紧凑收口：将原 3-4 条纵向堆叠的观测带（规模分布 / 目录观测 / 收养观测）
          合成为单行紧凑观测栏，规模分布与分片模式明细通过点击 Popover 按需展开，消除多段异步
          CLS 推挤，同时在收起概览时整组折叠为 0px。 */}
      {memberHistogramBuckets || adoptedGroupTotal != null || providerCountRows || (sourceReconcileRows && sourceReconcileRows.length) || candidatesUnconfirmed != null || shardPatternBuckets ? (
        <div
          className="infra-member-histogram"
          aria-label="目录观测读数"
          style={{ display: 'flex', flexWrap: 'wrap', alignItems: 'center', gap: '4px 8px', padding: '2px 0 4px', fontSize: 12 }}
        >
          <Typography.Text type="secondary" style={{ alignSelf: 'center' }}>目录观测</Typography.Text>
          {memberHistogramBuckets ? (
            <Popover
              trigger={['click']}
              placement="bottomLeft"
              content={memberHistogramBuckets ? <MemberHistogramStrip buckets={memberHistogramBuckets} /> : null}
            >
              <button
                type="button"
                className="infra-resource-summary-chip"
                aria-label="查看逻辑资源规模分布"
              >
                规模分布（{memberHistogramBuckets.length} 档）
              </button>
            </Popover>
          ) : null}
          {adoptedGroupTotal != null ? (
            <Tooltip trigger={['hover', 'focus']} title="同一逻辑资源被多于一个来源声明的组数（HAVING 全量计数——审计抽屉的 200 组上限是截断视图，本读数回答截断前全量）">
              <span
                className="infra-member-histogram-bucket"
                tabIndex={0}
                aria-label={`多源组 ${adoptedGroupTotal} 组`}
                style={{ display: 'inline-flex', alignItems: 'center', gap: 6 }}
              >
                <span style={{ color: 'var(--qh-text-secondary)' }}>多源组</span>
                <span style={{ fontVariantNumeric: 'tabular-nums', color: 'var(--qh-primary)' }}>
                  {adoptedGroupTotal.toLocaleString()}
                </span>
              </span>
            </Tooltip>
          ) : null}
          {providerCountRows && providerCountRows.length ? (
            <Tooltip trigger={['hover', 'focus']} title="按接入来源 provider 维的逻辑资源组数分布（全量口径，与当前筛选无关）">
              <span
                className="infra-member-histogram-bucket"
                tabIndex={0}
                aria-label={providerCountRows.map((row) => `${providerTypeLabel(row.providerType)} ${row.count}`).join('，')}
                style={{ display: 'inline-flex', alignItems: 'center', gap: 6 }}
              >
                <span style={{ color: 'var(--qh-text-secondary)' }}>provider 分布</span>
                <span style={{ fontVariantNumeric: 'tabular-nums', color: 'var(--qh-text-secondary)' }}>
                  {providerCountRows.map((row) => `${providerTypeLabel(row.providerType)} ${row.count.toLocaleString()}`).join(' · ')}
                </span>
              </span>
            </Tooltip>
          ) : null}
          {sourceReconcileRows && sourceReconcileRows.length ? (() => {
            const {
              total: reconcileTotal,
              driftCount: reconcileDriftCount,
              partialCount: reconcilePartialCount,
              graceCount: reconcileGraceCount,
              diffCount: reconcileDiffCount,
            } = sourceReconcileSummary;
            const expectedNotes: string[] = [];
            if (reconcilePartialCount > 0) expectedNotes.push(`${reconcilePartialCount} 限流保留`);
            if (reconcileGraceCount > 0) expectedNotes.push(`${reconcileGraceCount} 宽限观察`);
            const tooltipTitle = reconcileDiffCount > 0 ? (
              <div>
                <div>
                  异常差异 {reconcileDriftCount} 个 · 限流截断保留 {reconcilePartialCount} 个 · 宽限期观察 {reconcileGraceCount} 个
                </div>
                <div>点击打开横向对账明细表（共 {reconcileTotal} 来源）</div>
              </div>
            ) : (
              <div>
                <div>扫描计数与目录活跃计数逐来源对账：全部一致（共 {reconcileTotal} 来源）</div>
                <div>点击打开横向对账明细表</div>
              </div>
            );
            const ariaSummary = reconcileDriftCount > 0
              ? `扫描对账：${reconcileDriftCount} 个异常差异${expectedNotes.length ? `，${expectedNotes.join('，')}` : ''}，共 ${reconcileTotal} 来源，点击打开对账明细抽屉`
              : reconcileDiffCount > 0
                ? `扫描对账：对账正常（${expectedNotes.join('，')}），共 ${reconcileTotal} 来源，点击打开对账明细抽屉`
                : `扫描对账：全部一致（${reconcileTotal} 来源），点击打开对账明细抽屉`;
            return (
              <Tooltip trigger={['hover', 'focus']} title={tooltipTitle}>
                <span
                  className="infra-member-histogram-bucket"
                  role="button"
                  tabIndex={0}
                  aria-label={ariaSummary}
                  aria-expanded={reconcileDrawerOpen}
                  onClick={() => setReconcileDrawerOpen(true)}
                  onKeyDown={(event) => {
                    if (event.key === 'Enter' || event.key === ' ') {
                      event.preventDefault();
                      setReconcileDrawerOpen(true);
                    }
                  }}
                  style={{
                    display: 'inline-flex', alignItems: 'center', gap: 6,
                    cursor: 'pointer',
                    background: 'transparent', border: 0, padding: 0, font: 'inherit', color: 'inherit',
                  }}
                >
                  <span style={{ color: 'var(--qh-text-secondary)' }}>扫描对账</span>
                  {reconcileDriftCount > 0 ? (
                    <>
                      <span style={{ fontVariantNumeric: 'tabular-nums', color: 'var(--qh-error)', fontWeight: 600 }}>
                        {reconcileDriftCount} 个异常差异
                      </span>
                      {expectedNotes.length ? (
                        <span style={{ fontVariantNumeric: 'tabular-nums', color: 'var(--qh-text-secondary)' }}>
                          · {expectedNotes.join(' · ')}
                        </span>
                      ) : null}
                      <span style={{ fontVariantNumeric: 'tabular-nums', color: 'var(--qh-text-tertiary)' }}>
                        /{reconcileTotal} 来源
                      </span>
                    </>
                  ) : reconcileDiffCount > 0 ? (
                    <>
                      <span style={{ fontVariantNumeric: 'tabular-nums', color: 'var(--qh-primary)', fontWeight: 500 }}>
                        对账正常（{expectedNotes.join(' · ')}）
                      </span>
                      <span style={{ fontVariantNumeric: 'tabular-nums', color: 'var(--qh-text-tertiary)' }}>
                        /{reconcileTotal} 来源
                      </span>
                    </>
                  ) : (
                    <span style={{ fontVariantNumeric: 'tabular-nums', color: 'var(--qh-primary)' }}>
                      全部一致（{reconcileTotal} 来源）
                    </span>
                  )}
                  <span aria-hidden="true" style={{ color: 'var(--qh-text-tertiary)' }}>
                    明细 ›
                  </span>
                </span>
              </Tooltip>
            );
          })() : null}
          {candidatesUnconfirmed != null ? (
            <Tooltip trigger={['hover', 'focus']} title="扫描期两级确认未收养的孤行候选数（上界口径：名字带分片后缀形态即计入，真实可确认数 ≤ 本值）——数值大说明还有收养空间，0 说明孤行都已处理">
              <span
                className="infra-member-histogram-bucket"
                tabIndex={0}
                aria-label={`未确认候选 ${candidatesUnconfirmed} 条`}
                style={{ display: 'inline-flex', alignItems: 'center', gap: 6 }}
              >
                <span style={{ color: 'var(--qh-text-secondary)' }}>未确认候选</span>
                <span style={{ fontVariantNumeric: 'tabular-nums', color: candidatesUnconfirmed > 0 ? 'var(--qh-warning)' : 'var(--qh-primary)' }}>
                  {candidatesUnconfirmed.toLocaleString()} 条
                </span>
              </span>
            </Tooltip>
          ) : null}
          {shardPatternBuckets ? (
            <Popover
              trigger={['click']}
              placement="bottomLeft"
              content={(
                <div
                  aria-label="收养聚合观测"
                  style={{ display: 'flex', flexWrap: 'wrap', gap: '4px 8px', maxWidth: 520, fontSize: 12 }}
                >
                  {shardPatternBuckets.map((bucket) => (
                    <Tooltip
                      key={bucket.key}
                      trigger={['hover', 'focus']}
                      title={`${bucket.label}：${bucket.groupCount.toLocaleString()} 组 · 占比 ${(bucket.share * 100).toFixed(1)}%`}
                    >
                      <span
                        className="infra-member-histogram-bucket"
                        tabIndex={0}
                        aria-label={`${bucket.label}：${bucket.groupCount} 组`}
                        style={{ display: 'inline-flex', alignItems: 'center', gap: 6, minWidth: 108, flex: '0 1 auto' }}
                      >
                        <span style={{ color: 'var(--qh-text-secondary)', minWidth: 60 }}>{bucket.label}</span>
                        <span className="infra-heading-coverage-track infra-member-histogram-track" aria-hidden="true" style={{ width: 56 }}>
                          <span
                            className="infra-heading-coverage-fill infra-member-histogram-fill"
                            style={{ width: `${bucket.barPercent}%` }}
                          />
                        </span>
                        <span style={{ fontVariantNumeric: 'tabular-nums', color: 'var(--qh-primary)' }}>
                          {bucket.groupCount.toLocaleString()}
                        </span>
                      </span>
                    </Tooltip>
                  ))}
                </div>
              )}
            >
              <button type="button" className="infra-resource-summary-chip" aria-label="查看收养分片模式分布">
                分片模式（{shardPatternBuckets.length} 类）
              </button>
            </Popover>
          ) : null}
        </div>
      ) : null}
        </>
      )}

      <div className="toolbar infra-resource-toolbar">
        <div className="infra-toolbar-row">
        <div className="toolbar-search infra-resource-filters">
          <div className="infra-locator-search">
            {/* Task 14：Space.Compact 换 flex 容器（gap 由 .infra-locator-search 提供）；
                matchMode 定宽交给 CSS（.infra-locator-search .ant-select 96px）*/}
            <Select
              aria-label="检索匹配模式"
              size="middle"
              value={matchMode}
              onChange={applyMatchMode}
              disabled={catalogQueryBlocked}
              options={MATCH_MODE_OPTIONS}
            />
            {/* Task 14：关键词输入换共享 SearchBox——300ms 防抖/斜杠聚焦/挂载自动聚焦/Escape
                守卫/建议下拉全部内建；受控回显依赖 rc-select mergedProps 覆盖顺序（自定义 input
                的 value/onChange 优先且组合双跑），升级 antd 大版本需回归验证 URL 预填与选中回显 */}
            <SearchInput
              value={query.keyword || ''}
              ariaLabel="搜索资源目录"
              placeholder={dynamicSearchPlaceholder}
              disabled={catalogQueryBlocked}
              onDebouncedChange={applyKeyword}
              fetchSuggestions={fetchSuggestions}
              onSelectSuggestion={(item) => applyKeyword(item.label)}
            />
              <CopyViewLinkButton />

          </div>
          {matchMode !== 'CONTAINS' && (query.keyword || '').trim() && matchDisplay ? (
            <SemanticTag tone="info" className="infra-match-mode-tag">{matchDisplay.label}匹配</SemanticTag>
          ) : null}
          {searchIntent.kind === 'connection-config' ? (
            <Tooltip title={searchIntent.hint}>
              <Button
                type="link"
                size="small"
                icon={<LinkOutlined />}
                onClick={() => goConnections(
                  `${CONNECTIONS_PATH}?${buildConnectionUrlQuery({ keyword: (query.keyword || '').trim() })}`,
                )}
              >
                连接配置去连接中心查找
              </Button>
            </Tooltip>
          ) : null}
          {/* 2.0.43「库.表」限定名：建议而非自动改写——Kafka Topic/ES 索引名合法含点号，
              不能替用户断定 order.created.v1 是「order 库的 created.v1」 */}
          {searchIntent.kind === 'qualified-name' && searchIntent.qualified ? (
            <Tooltip title={searchIntent.hint}>
              <Button
                type="link"
                size="small"
                icon={<FilterOutlined />}
                onClick={() => applyQualifiedName(searchIntent.qualified!)}
              >
                按 {searchIntent.qualified.parentPath} 库精确筛选
              </Button>
            </Tooltip>
          ) : null}
          {/* 二百五十四批二改定稿（工具栏 2 行制，用户裁决）：环境/产品/资源类型/结构状态
              四筛选收进「更多筛选」弹层 2×2 栅格——行 1=查询、行 2=视图+动作，任何视口恒 2 行。
              2026-11-21 波9 W-F6：位置健康并入弹层（第五维，尾行自然续格），工具栏仍恒 2 行 */}
          <Popover
            trigger="click"
            placement="bottomRight"
            content={(
              <div className="infra-resource-more-filters">
                <Select
                  aria-label="环境"
                  mode="multiple"
                  allowClear
                  disabled={catalogQueryBlocked}
                  maxTagCount="responsive"
                  showSearch
                  optionFilterProp="label"
                  popupMatchSelectWidth={false}
                  maxTagPlaceholder={collapsedTagSummary(selectedEnvironments, (value) => String(value))}
                  placeholder="环境"
                  value={selectedEnvironments}
                  options={valueOptions(options.environments)}
                  onChange={(values) => updateFilter('environments', values.length ? values : undefined)}
                />
                <Select<InfrastructureProductType[]>
                  aria-label="产品"
                  mode="multiple"
                  allowClear
                  disabled={catalogQueryBlocked}
                  maxTagCount="responsive"
                  showSearch
                  optionFilterProp="label"
                  popupMatchSelectWidth={false}
                  maxTagPlaceholder={collapsedTagSummary(selectedProducts, (value) => String(value))}
                  placeholder="产品"
                  value={selectedProducts}
                  options={valueOptions(options.productTypes)}
                  onChange={(values) => updateFilter('productTypes', values.length ? values : undefined)}
                />
                <Select<InfrastructureResourceType[]>
                  aria-label="资源类型"
                  mode="multiple"
                  allowClear
                  disabled={catalogQueryBlocked}
                  maxTagCount="responsive"
                  showSearch
                  optionFilterProp="label"
                  popupMatchSelectWidth={false}
                  maxTagPlaceholder={collapsedTagSummary(selectedTypes, resourceTypeLabel)}
                  placeholder="资源类型"
                  value={selectedTypes}
                  options={resourceTypeOptions(options.resourceTypes)}
                  onChange={(values) => updateFilter('resourceTypes', values.length ? values : undefined)}
                />
                <Select
                  aria-label="结构状态"
                  mode="multiple"
                  allowClear
                  disabled={catalogQueryBlocked}
                  maxTagCount="responsive"
                  showSearch
                  optionFilterProp="label"
                  popupMatchSelectWidth={false}
                  maxTagPlaceholder={collapsedTagSummary(query.structureStatuses || [], structureStatusLabel)}
                  placeholder="结构状态"
                  value={query.structureStatuses}
                  options={STRUCTURE_FILTER_OPTIONS}
                  onChange={(values) => updateFilter('structureStatuses', values.length ? values : undefined)}
                />
                {/* 2026-11-21 波9 W-F6（位置健康筛选，P1）：按位置的连接健康态过滤资源组
                    （后端 locationHealth，四态与 CHECK 同源大写；组内任一位置命中即入选）。
                    下拉项圆点走通用件 infra-dot 四色档（HEALTHY 绿/DEGRADED 琥珀/BLOCKED 红/
                    UNKNOWN 灰——scanTone 同族，不新造色）；label 保持纯文本串，
                    showSearch/optionFilterProp 三件套口径与其余四维一致 */}
                <Select
                  aria-label="位置健康"
                  mode="multiple"
                  allowClear
                  disabled={catalogQueryBlocked}
                  maxTagCount="responsive"
                  showSearch
                  optionFilterProp="label"
                  popupMatchSelectWidth={false}
                  maxTagPlaceholder={collapsedTagSummary(query.locationHealth || [], locationHealthLabel)}
                  placeholder="位置健康"
                  value={query.locationHealth}
                  options={LOCATION_HEALTH_FILTER_OPTIONS}
                  optionRender={(option) => {
                    const dot = (option.data as { dot?: 'ok' | 'warn' | 'err' | '' }).dot ?? '';
                    return (
                      <span>
                        <StatusDot tone={dot || undefined} />
                        {locationHealthLabel(String(option.value))}
                      </span>
                    );
                  }}
                  onChange={(values) => updateFilter('locationHealth', values.length ? values : undefined)}
                />
                {/* 二百七十二批（265 深化定稿）：弹层底部已选摘要条——跨双栏实时预览
                    全部激活值全文，配一键清空；无激活筛选时不渲染 */}
                {moreFilterCount > 0 ? (
                  <div className="infra-more-filters-foot">
                    <span className="infra-more-filters-foot-summary" title={moreFilterSummary}>
                      已选 {moreFilterCount} 类 · {moreFilterSummary}
                    </span>
                    <Button type="link" size="small" className="infra-more-filters-clear" onClick={clearMoreFilters}>清空</Button>
                  </div>
                ) : null}
              </div>
            )}
          >
            <Button
              className={moreFilterCount ? 'infra-more-filters-active' : undefined}
              title={moreFilterSummary || undefined}
            >{moreFilterLabel}</Button>
          </Popover>
        </div>
        {/* 二百五十四批二改：查询组|动作组|视图组 三簇以分隔线顺排——全线左对齐， */}
        </div>
        <div className="infra-toolbar-row infra-toolbar-actions">
        <Space size={[6, 6]} wrap className="infra-view-controls">
            {/* 2026-12-02 密度切换单源：与连接中心同一个 DensitySwitch（segmented 形态） */}
            <DensitySwitch value={tablePrefs.density} onChange={applyTableDensity} />
            <ColumnSettingsPopover
              columns={tablePrefs.columns.map((column) => ({
                key: column.key,
                title: column.title,
                locked: column.fixed === 'left',
              }))}
              visibleKeys={tablePrefs.columns.filter((column) => column.visible).map((column) => column.key)}
              onChangeVisible={toggleColumnVisibility}
              onResetColumns={resetTablePrefs}
              hasCustomWidths={Boolean(tablePrefs.widths && Object.keys(tablePrefs.widths).length)}
              onResetWidths={resetColumnWidths}
            />
            {/* 二百三十八批 I4：表数据导出（CSV/JSON/MD/XLSX——所见即所导：当前排序与筛选后的行集） */}
            <Dropdown
              trigger={['click']}
              menu={{ items: [
                { key: 'csv', label: '导出 CSV' },
                { key: 'json', label: '导出 JSON' },
                { key: 'md', label: '导出 Markdown' },
                { key: 'xlsx', label: '导出 XLSX' },
              ], onClick: (info) => exportTable(info.key as 'csv' | 'json' | 'md' | 'xlsx') }}
            >
              <Button size="small" icon={<DownloadOutlined />}>导出</Button>
            </Dropdown>
            {/* 波7 K5（2026-11-21 聚合识别）：两入口都是目录级视图（不随当前筛选），
                独立抽屉承载；旧后端无对应端点时抽屉内给诚实空态 */}
            <Button
              size="small"
              icon={<AppstoreOutlined />}
              title="实例 × 资源类型热力矩阵：全目录实例维分布，点格即按类型筛选"
              onClick={() => setMatrixOpen(true)}
            >
              分布
            </Button>
            <Button
              size="small"
              icon={<AuditOutlined />}
              title="跨源同源组与孤儿嫌疑审计：同一逻辑资源的来源收养关系、失联来源的残留资源"
              onClick={() => setAuditOpen(true)}
            >
              跨源与孤儿
            </Button>
          </Space>
        <span className="infra-toolbar-divider" aria-hidden="true" />
        <Space size={[6, 6]} wrap>
          <SavedViewsMenu views={savedViewsState} />
          {/* 213 批审计#14：与连接中心同款 kbd 键帽——全局能力同一视觉呈现；
              二百八十三批：文案与连接中心统一为「命令面板」（2.0.53 同一动作
              同一词纪律），kbd 角标两侧同款，aria 快捷键披露不丢；
              2026-12-08：与左簇控件统一 small 尺寸 + Space wrap，1280/1440 零右裁切 */}
          <Button size="small" aria-label="命令面板（Ctrl+K）" onClick={() => setPaletteOpen(true)}>命令面板 <span className="infra-kbd-hint">Ctrl K</span></Button>
          {requeryAffordance.visible ? (
            <Button
              size="small"
              icon={<SyncOutlined />}
              loading={loading}
              disabled={catalogQueryBlocked}
              title={requeryAffordance.hint}
              onClick={() => applyKeyword(query.keyword || '')}
            >
              重新查询
            </Button>
          ) : null}
          <PermissionButton
            size="small"
            permission={REFRESH_PERMISSION}
            className="infra-refresh-btn"
            icon={<ReloadOutlined />}
            loading={refreshStarting === 'refresh'}
            disabled={refreshAffordance.disabled}
            title={INFRA_TERMS.refreshSources}
            onClick={() => void startResourceRefresh()}
          >
            {INFRA_TERMS.refreshSources}
          </PermissionButton>
          {/* 二百四十四批（G 批）：自动刷新档位（0=关不默认开，es 232 批纪律）——
              tick=保当前筛选/页码静默重拉；页面隐藏时 core 跳过，在途时 guard 跳过 */}
          <Dropdown
            trigger={['click']}
            menu={{ items: [
              { key: '0', label: '关闭自动刷新' },
              { key: '10', label: '每 10 秒' },
              { key: '30', label: '每 30 秒' },
              { key: '60', label: '每 60 秒' },
            ], selectable: true, selectedKeys: [String(autoRefreshSec)],
              onClick: (info) => setAutoRefreshSec(Number(info.key)) }}
          >
            <Button size="small" icon={<ClockCircleOutlined />} title="自动刷新：按档位静默重拉当前列表">
              自动刷新{autoRefreshSec ? ` · ${autoRefreshSec}s` : ''}
            </Button>
          </Dropdown>
          {refreshAffordance.hint ? (
            // 说明与 tooltip 同文：收成 ⓘ 图标悬停查看，不再占筛选区一行（换行元凶实测）
            // tabIndex+focus 触发：键盘用户 Tab 到 ⓘ 也能看到禁用原因
            <Tooltip title={refreshAffordance.hint} trigger={['hover', 'focus']}>
              <InfoCircleOutlined className="infra-refresh-hint-icon" aria-label="刷新来源说明" tabIndex={0} />
            </Tooltip>
          ) : null}
        </Space>
        </div>
      </div>

      {activeChips.length ? (
        <div className="infra-resource-active-filters" aria-label="当前筛选条件">
          {/* R25（2026-11-19，ES 法则 24 筛选回声）：条件数 + shown/total 计数——
              筛掉九成数据时读者必须一眼知道"看到的是子集还是全部" */}
          <Typography.Text type="secondary">
            当前筛选 · {activeChips.length} 项 · {records.length}/{total} 行
          </Typography.Text>
          <Space size={[4, 4]} wrap>
            {activeChips.map((chip) => (
              <SemanticTag tone="neutral" key={`${chip.group}:${chip.value}`} title={`${chip.group}：${chip.value}`}>{chip.group}：{chip.value}</SemanticTag>
            ))}
          </Space>
          {/* 全站同一动作同一词（清除全部筛选）——此前「清除/重置筛选/清除全部筛选」三套文案，
              用户无法确认"清除"是否连关键词一起清（实际都清） */}
          <ResetFiltersButton variant="quiet" onClick={resetFilters} />
        </div>
      ) : null}

      {/* 2.0.51 预留横幅插槽：常驻 min-height，横幅出现/消失不再推动下方内容
          （刷新点击后 not-ready/error 横幅闪现造成两次全页 reflow 的终修）。 */}
      <div className="infra-notice-strip">
      {/* 2.0.21：分片表并入合并组后单表名精确必落空——自动回退包含匹配的显式提示，
          避免"静默换了语义"和"搜不到表"两种困惑 */}
      {exactFallbackKeyword ? (
        <Alert
          className="infra-resource-alert infra-slim-alert"
          showIcon
          type="info"
          closable
          title={`精确匹配「${exactFallbackKeyword}」无命中，已按包含匹配展示（分片表已并入合并组）`}
          onClose={() => setExactFallbackKeyword(undefined)}
        />
      ) : null}

      <SessionExpiredNotice />
      {/* 2.0.25：会话过期是根因时抑制衍生错误（列表/选项失败都是它的症状）；
          2.0.51：刷新任务在途时抑制 not-ready 闪现——目录重转期间的瞬时缺口
          是刷新自身的副作用，任务完成后自然恢复，不必惊动用户。 */}
      {listErrorBanner ? (
        <Alert
          className="infra-resource-alert infra-slim-alert"
          showIcon
          closable
          onClose={() => dismissBanner('list-error')}
          type={alertType(listErrorBanner.kind)}
          title={(
            <Tooltip title={listErrorBanner.description || listErrorBanner.message}>
              <span>{listErrorBanner.message}</span>
            </Tooltip>
          )}
          action={(
            <Space size={4}>
              {listErrorBanner.kind !== 'forbidden' ? (
                <Button
                  type="link"
                  size="small"
                  icon={<ReloadOutlined />}
                  disabled={sessionExpired}
                  onClick={() => void loadResources(query)}
                >
                  重试
                </Button>
              ) : null}
              {listErrorBanner.kind === 'not-ready' ? (
                <Button
                  type="link"
                  size="small"
                  icon={<DatabaseOutlined />}
                  onClick={() => navigate(CONNECTION_CENTER_PATH)}
                >
                  前往连接中心
                </Button>
              ) : null}
            </Space>
          )}
        />
      ) : null}

      {/* 目录本身失败时不再顶「选项失败但目录不受影响」——两句话互相打脸，且同一次故障
          已经由上面那条错误条代表。选项独立失败（目录正常）时才出现。
          首载在途也不出现：选项先失败、列表后落定的那段窗口里，「目录不受影响」还没被证实，
          先说等于误导（实测失败态截图先弹出这句、1 秒后又被错条顶掉）。 */}
      {!listErrorBanner && !(loading && !records.length) && !sessionExpired && optionsLoadFailed && !dismissedBanners.has('options-error') ? (
        <Alert
          className="infra-resource-alert infra-slim-alert"
          showIcon
          closable
          onClose={() => dismissBanner('options-error')}
          type="warning"
          title={(
            <Tooltip title={optionsErrorPresentation.kind === 'forbidden'
              ? '当前账号无筛选选项加载权限，请联系管理员授权；目录查询不受影响。'
              : '目录查询不受影响；恢复选项后可继续使用环境、产品等筛选。'}
            >
              <span>筛选选项加载失败——目录查询不受影响（悬停看详情）</span>
            </Tooltip>
          )}
          action={optionsErrorPresentation.kind === 'forbidden' ? undefined : (
            <Button size="small" disabled={sessionExpired} onClick={() => void loadOptions()}>
              重试
            </Button>
          )}
        />
      ) : null}

      {productionNoticeVisible(selectedEnvironments) && !dismissedBanners.has('production-notice') ? (
        <Alert
          className="infra-resource-alert infra-slim-alert"
          showIcon
          closable
          onClose={() => dismissBanner('production-notice')}
          type="info"
          title={(
            <Tooltip title={PRODUCTION_OBSERVE_NOTICE}>
              <span>生产只读观测：可检索、筛选并查看结构，不提供刷新与写入（悬停看全文）</span>
            </Tooltip>
          )}
        />
      ) : null}
      </div>


      {loading && !records.length ? (
        <PanelSkeleton rows={8} ariaLabel="正在加载逻辑资源目录" />
      ) : showLocatorHero ? (
        <>
          <LocatorHero
            stats={catalogStats}
            typeCounts={heroTypeCounts}
            onTypeBrowse={browseType}
          />
          {catalogGuidance ? (
            <Alert
              className="infra-resource-alert"
              showIcon
              type="info"
              title={catalogGuidance.title}
              description={catalogGuidance.description}
              action={catalogGuidance.showRefreshAction ? (
                <PermissionButton
                  permission={REFRESH_PERMISSION}
                  size="small"
                  className="infra-refresh-btn"
                  icon={<ReloadOutlined />}
                  loading={refreshStarting === 'refresh'}
                  disabled={refreshAffordance.disabled}
                  onClick={() => void startResourceRefresh()}
                >
                  {INFRA_TERMS.refreshSources}
                </PermissionButton>
              ) : undefined}
            />
          ) : null}
          {credentialFailures.length > 0 ? (
            <ul className="infra-credential-failures" aria-label="凭据失败来源清单">
              {credentialFailures.map((row) => (
                /* 波14 任务6：三个截断 span 此前共享错位的 li title（retryHint 独占）——
                   改为 per-span title=自身全文（截断处悬停看全文），li 空白位兜底合成
                   「失败原因+重试提示」完整信息（span 自带 title 时子级优先显示）。 */
                <li
                  key={row.sourceLabel}
                  className={`infra-credential-failure${row.severity === 'persistent' ? ' is-persistent' : ''}`}
                  title={`${row.reason}——${row.retryHint}`}
                >
                  <span className="infra-credential-failure-source" title={row.sourceLabel}>{row.sourceLabel}</span>
                  <span className="infra-credential-failure-reason" title={row.reason}>{row.reason}</span>
                  <span className="infra-credential-failure-hint" title={row.retryHint}>{row.retryHint}</span>
                </li>
              ))}
            </ul>
          ) : null}
        </>
      ) : (
        <>
        <div className="infra-resource-table-wrap">
        <LoadingTopline active={loading && records.length > 0} />
        {/* 二百三十八批 I4：行右键菜单 */}
        {ctxMenu ? (
          <TableContextMenu
            x={ctxMenu.x}
            y={ctxMenu.y}
            onClose={() => setCtxMenu(null)}
            items={[
              // 二百四十四批·修复：复制走 manualCopy 兜底通道——产线 HTTP 嵌 iframe
              // 下 navigator.clipboard 不存在，裸 ?.writeText 是静默无操作（假功能）
              { key: 'copy-name', label: '复制资源名', onClick: () => void copySafeIdentifier(String((ctxMenu.record as unknown as Record<string, unknown>).resourceName ?? ''), '资源名') },
              { key: 'copy-key', label: '复制 resourceKey', onClick: () => void copySafeIdentifier(String((ctxMenu.record as unknown as Record<string, unknown>).resourceKey ?? ''), 'resourceKey') },
              { key: 'copy-json', label: '复制行 JSON', onClick: () => void copySafeIdentifier(JSON.stringify(ctxMenu.record, null, 2), '行 JSON') },
              { key: 'open-detail', label: '打开详情', onClick: () => openDetail(ctxMenu.record) },
            ]}
          />
        ) : null}
        {/* 二百四十四批（E 批）：列头右键菜单（列管理组：复制列名/隐藏/置首/移位/冻结） */}
        {colMenu ? (
          <TableContextMenu
            x={colMenu.x}
            y={colMenu.y}
            onClose={() => setColMenu(null)}
            items={columnMenuItems(colMenu.colKey)}
          />
        ) : null}
        {/* 2026-11-19 CMP R13（ES 法则 24）：改了关键词/筛选但检索失败不清场——
            旧结果冒充当前条件的答案是排障误导源，显式标旧 + 一键按当前输入重查。
            2026-11-24（UAT 横幅过载）：目录失败时这条已被上面的错误条代表，不再叠；
            单独出现时也收成一行文字提示，不再是整条黄底横幅。 */}
        {!listErrorBanner && resultStale ? (
          <div
            className="infra-resource-stale-hint"
            role="status"
            aria-label="检索结果已过期提示"
            style={{
              display: 'flex',
              alignItems: 'center',
              flexWrap: 'wrap',
              gap: 6,
              padding: '0 2px',
              marginBottom: 6,
              fontSize: 'var(--infra-font-size-group)',
              color: 'var(--qh-text-tertiary)',
            }}
          >
            <WarningOutlined style={{ color: 'var(--qh-warning)' }} />
            <span>结果对应上一次检索条件，不是当前输入</span>
            <Button
              type="link"
              size="small"
              style={{ padding: 0, height: 'auto', fontSize: 'inherit' }}
              onClick={() => void loadResources(query)}
            >
              用当前条件检索
            </Button>
          </div>
        ) : null}
        <ConsoleTable<InfrastructureResourceGroupVO>
          tableId="resources"
          widthsFromColumns
          widths={tablePrefs.widths}
          minColumnWidth={40}
          maxColumnWidth={1200}
          onWidthsChange={(widths) => {
            const next = { ...tablePrefs.widths };
            Object.entries(widths).forEach(([key, px]) => {
              next[key] = Math.min(1200, Math.max(40, Math.round(px)));
            });
            applyTablePrefs({ ...tablePrefs, widths: next });
          }}
          onWidthReset={resetSingleColumnWidth}
          onHeaderContextMenu={(key, event) => {
            event.preventDefault();
            setColMenu({ x: event.clientX, y: event.clientY, colKey: key });
          }}
          className={`infrastructure-table infra-resource-table connection-density-${tablePrefs.density}${records.length ? '' : ' infra-resource-table-empty'}`}
          rowKey="resourceKey"
          columns={visibleColumns}
          data={records}
          loading={loading && !listLoadedOnce}
          virtual={{ estimatedRowHeight: 65 }}
          search={drawerOpen ? false : 'hotkey'}
          findTextOf={findCellText}
          sort={{ value: resourceSortState, onChange: handleResourceSortChange }}
          activeRowKey={selectedResourceKey ?? null}
          onRowActivate={(record) => openDetail(record)}
          onRowCopy={copyRowJson}
          onRowContextMenu={(event, record) => {
            event.preventDefault();
            setCtxMenu({ x: event.clientX, y: event.clientY, record });
          }}
          scroll={{
            x: visibleColumns.reduce((sum, column) => sum + (typeof column.width === 'number' ? column.width : 0), 0),
            y: locatorTableScrollHeight,
          }}
          rowClassName={(record) => {
            const classes = ['infrastructure-table-row'];
            if (record.resourceKey === selectedResourceKey) {
              classes.push('infra-resource-row-selected');
            }
            if (record.environments && record.environments.includes('prod')) {
              classes.push('infra-resource-row-production');
            }
            return classes.join(' ');
          }}
          emptyText={listError ? (
            <div className="infra-resource-empty-state">
              <Typography.Text strong>资源配置未加载</Typography.Text>
              <Typography.Text type="secondary">
                {listError.kind === 'forbidden'
                  ? '当前账号无权查询该目录；请联系管理员授权。'
                  : '目录查询失败（网络或服务异常）；筛选与来源统计不受影响，可重试。'}
              </Typography.Text>
              {listError.kind !== 'forbidden' ? (
                <Button
                  icon={<ReloadOutlined />}
                  loading={loading}
                  onClick={() => void loadResources(query)}
                >
                  重试
                </Button>
              ) : null}
            </div>
          ) : (
            <div className="infra-resource-empty-state">
              <EmptyState compact description={null} />
              <Typography.Text type="secondary">
                {emptyResultGuidance(guidanceBreakdown, Boolean((query.keyword || '').trim()))}
              </Typography.Text>
              {query.sourceIds?.length ? (
                <Typography.Text type="secondary" className="infra-resource-empty-source">
                  当前仅在
                  {query.sourceIds
                    .map((id) => catalogStats?.sourceCounts?.find((source) => source.sourceId === id)?.sourceLabel || id)
                    .join('、')}
                  中检索
                </Typography.Text>
              ) : null}
              <Space size={8} className="infra-resource-empty-state-actions">
                {query.matchMode === 'EXACT' ? (
                  <Button size="small" onClick={() => applyMatchMode('PREFIX')}>切换为前缀匹配</Button>
                ) : null}
                {query.sourceIds?.length ? (
                  <Button size="small" onClick={() => updateFilter('sourceIds', undefined)}>清除来源筛选</Button>
                ) : null}
                <ResetFiltersButton size="small" onClick={resetFilters} />
              </Space>
            </div>
          )}
          pagination={{
            manual: true,
            total,
            page: query.pageNum || 1,
            pageSize: query.pageSize || DEFAULT_PAGE_SIZE,
            pageSizeOptions: [100, 200, 500, 1000],
            showSizeChanger: true,
            showQuickJumper: true,
            visibility: 'always',
            className: 'infra-resource-table-pager',
            summary: aggPagerText ? (
              <span className="infra-pager-agg" aria-label="列表聚合统计">{aggPagerText}</span>
            ) : null,
            showTotal: (count, range) => `${range[0]}-${range[1]} / ${count.toLocaleString()} 条${totalReliable ? '' : '（估算，可能还有更多）'}`,
            onChange: (page, nextPageSize) => {
              persistLocatorPageSize(nextPageSize);
              setQuery((current) => ({
                ...current,
                pageNum: nextPageSize !== current.pageSize ? 1 : page,
                pageSize: nextPageSize,
              }));
            },
          }}
        />
        </div>
        {/* 2.0.19 交互：表体深滚超一屏时右下角出现"回到顶部"（antd scroll.y 内滚，锚定表区） */}
        {/* 2.0.53：虚拟模式滚动容器是 .ant-table-tbody-virtual，双选择器兜底 */}
        <BackToTop resolveScrollContainer={() => document.querySelector(
          '.infra-resource-table .ant-table-body',
        ) || document.querySelector('.infra-resource-table .ant-table-tbody-virtual')} />
        </>
      )}

      <ConsoleDrawer
        className="infra-resource-drawer"
        storageKey="infra.locator.drawerWidth.v1"
        defaultWidth="min(1080px, 100vw)"
        title={detail ? (() => {
          const resourceLocation = resourceLocationSummary(detail.resource);
          const nameText = truncateAroundKeyword(detail.resource.logicalResourceName, null, 48)
            .map((segment) => segment.text)
            .join('');
          const titleEnvBadges = envBadges(detail.resource.environments ?? []);
          const titleShardBadge = shardBadge(detail.resource.shardPatterns ?? [], detail.resource.physicalResourceCount);
          return (
            <div className="infra-resource-drawer-heading">
              <Tooltip title={detail.resource.logicalResourceName}>
                <Typography.Text strong className="infra-resource-drawer-name">
                  {nameText}
                </Typography.Text>
              </Tooltip>
              {detailAdjacentHint ? (
                <Space size={2} className="infra-resource-drawer-nav">
                  <Button
                    size="small"
                    type="text"
                    disabled={!detailAdjacentHint.hasPrev}
                    onClick={() => navigateDetailAdjacent(-1)}
                    title="上一条资源（同当前列表顺序）"
                    aria-label="上一条资源"
                  >
                    ‹
                  </Button>
                  <Typography.Text type="secondary" style={{ fontSize: 12, fontVariantNumeric: 'tabular-nums' }}>
                    {detailAdjacentHint.position}
                  </Typography.Text>
                  <Button
                    size="small"
                    type="text"
                    disabled={!detailAdjacentHint.hasNext}
                    onClick={() => navigateDetailAdjacent(1)}
                    title="下一条资源（同当前列表顺序）"
                    aria-label="下一条资源"
                  >
                    ›
                  </Button>
                </Space>
              ) : null}
              <span className="infra-resource-drawer-badges">
                <SemanticTag tone={resourceTypeTone(detail.resource.resourceType)}>{resourceTypeLabel(detail.resource.resourceType)}</SemanticTag>
                {titleEnvBadges.map((env) => {
                  const envTone = envToneOf(env);
                  const tagTone = envTone === 'prod' ? 'error' : envTone === 'uat' ? 'warning' : envTone === 'qa' ? 'info' : 'neutral';
                  const isActiveEnv = Boolean(sourceEnvironment && normalizeDrawerEnvKey(sourceEnvironment) === normalizeDrawerEnvKey(env));
                  return (
                    <Tooltip
                      key={env}
                      title={isActiveEnv ? `当前已筛选 ${envBadgeText(env)}（点击恢复全部环境）` : `点击切换到 ${envBadgeText(env)} 环境`}
                    >
                      <SemanticTag
                        tone={tagTone}
                        role="button"
                        tabIndex={0}
                        ariaLabel={`切换到 ${envBadgeText(env)} 环境`}
                        className={`infra-resource-env-tag infra-resource-env-tag--clickable${isActiveEnv ? ' is-active' : ''}`}
                        onClick={() => selectDrawerEnvironment(isActiveEnv ? null : env)}
                        onKeyDown={(event) => {
                          if (event.key === 'Enter' || event.key === ' ') {
                            event.preventDefault();
                            selectDrawerEnvironment(isActiveEnv ? null : env);
                          }
                        }}
                      >
                        {env}
                      </SemanticTag>
                    </Tooltip>
                  );
                })}
                {titleShardBadge ? (
                  <SemanticTag tone={titleShardBadge.tone === 'warning' ? 'warning' : 'neutral'} className={titleShardBadge.tone === 'warning' ? 'infra-tag-warn' : 'infra-tag-neutral'}>
                    {titleShardBadge.label}
                  </SemanticTag>
                ) : null}
                {resourceLocation ? (
                  resourceLocation.label === '所在库' && !/[ /]/.test(resourceLocation.value) ? (
                    <Tooltip title={`${resourceLocation.label} ${resourceLocation.value}（点击查看库详情）`}>
                      <SemanticTag
                        tone="info"
                        className="infra-parent-db-tag infra-parent-db-link"
                        role="button"
                        tabIndex={0}
                        ariaLabel={`${resourceLocation.label} ${resourceLocation.value}，查看库详情`}
                        onClick={() => void openParentDatabase(resourceLocation.value)}
                        onKeyDown={(event) => {
                          if (event.key === 'Enter' || event.key === ' ') {
                            event.preventDefault();
                            void openParentDatabase(resourceLocation.value);
                          }
                        }}
                      >
                        {resourceLocation.label}
                      </SemanticTag>
                    </Tooltip>
                  ) : (
                    <Tooltip title={`${resourceLocation.label} ${resourceLocation.value}`}>
                      <SemanticTag tone="neutral">{resourceLocation.label}</SemanticTag>
                    </Tooltip>
                  )
                ) : null}
                {detail.resource.resourceType === 'TABLE'
                  && (detail.resource.parentPaths || []).length === 1 ? (
                    <Tooltip title={`筛选 ${detail.resource.parentPaths[0]} 下的全部表`}>
                      <SemanticTag
                        tone="info"
                        className="infra-sibling-tables-tag infra-parent-db-link"
                        role="button"
                        tabIndex={0}
                        ariaLabel={`筛选 ${detail.resource.parentPaths[0]} 下的全部表`}
                        onClick={() => showAllTablesOfDatabase(detail.resource.parentPaths[0])}
                        onKeyDown={(event) => {
                          if (event.key === 'Enter' || event.key === ' ') {
                            event.preventDefault();
                            showAllTablesOfDatabase(detail.resource.parentPaths[0]);
                          }
                        }}
                      >
                        同库表
                      </SemanticTag>
                    </Tooltip>
                  ) : null}
              </span>
            </div>
          );
        })() : '资源详情'}
        footer={detail ? (
          <>
            <Button
              type="primary"
              icon={<DatabaseOutlined />}
              title="带当前资源的产品与环境上下文跳转连接中心"
              onClick={() => goConnections(buildResourceToConnectionUrl({
                ...detail.resource,
                from: {
                  path: locatorReturnPath(query),
                  label: `${detail.resource.resourceName} 资源详情`,
                },
              }))}
            >
              查找连接
            </Button>
            <Button
              icon={<ApiOutlined />}
              title="在 MCP 接入页用 infra_resources 工具查询该资源（预填当前资源名）"
              onClick={() => navigate(buildMcpQueryUrl('infra_resources', {
                keyword: detail.resource.logicalResourceName || detail.resource.resourceName || '',
              }))}
            >
              用 MCP 查询
            </Button>
          </>
        ) : undefined}
        open={drawerOpen}
        destroyOnHidden
        onClose={closeDetail}
      >

        {detailError ? (
          <Alert
            showIcon
            type={alertType(detailError.kind)}
            title={detailError.message}
            action={(
              <Button
                size="small"
                disabled={sessionExpired}
                loading={detailLoading}
                onClick={() => {
                  if (selectedResourceKey) {
                    void loadDetail(selectedResourceKey);
                  }
                }}
              >
                重试
              </Button>
            )}
          />
        ) : null}
        {detailLoading ? (
          <PanelSkeleton rows={6} ariaLabel="正在加载资源详情" />
        ) : null}
        {!detailLoading && detail ? (() => {
          const matchedInst = drawerInstanceOptions.find((opt) => (
            selectedCloudLocation
            && (!selectedCloudLocation.environment || normalizeDrawerEnvKey(opt.env) === normalizeDrawerEnvKey(selectedCloudLocation.environment))
            && (!selectedCloudLocation.providerType || opt.providerType === selectedCloudLocation.providerType)
          )) ?? drawerInstanceOptions[0];
          const liveMatchesEnv = Boolean(
            cloudLiveContext
            && (!sourceEnvironment || !cloudLiveContext.environment
              || normalizeDrawerEnvKey(cloudLiveContext.environment) === normalizeDrawerEnvKey(sourceEnvironment)),
          );
          const activeScopeEnv = (liveMatchesEnv ? cloudLiveContext?.environment : undefined)
            || effectiveDrawerEnv
            || matchedInst?.env;
          const activeScopeTone = envToneOf(activeScopeEnv);
          const activeScopeProd = activeScopeTone === 'prod';
          const activeProvider = (liveMatchesEnv ? cloudLiveContext?.providerLabel : undefined) || matchedInst?.providerLabel || '';
          const activeInstName = (liveMatchesEnv ? cloudLiveContext?.instanceName : undefined) || matchedInst?.instanceName || '';
          const activeInstId = (liveMatchesEnv ? cloudLiveContext?.instanceId : undefined) || matchedInst?.instanceId || '';
          const activeInstLabel = [
            activeProvider,
            activeInstName && activeInstId && activeInstName !== activeInstId
              ? `${activeInstName} (${activeInstId})`
              : (activeInstName || activeInstId),
          ].filter(Boolean).join(' · ');
          const showStickyCtx = drawerNavStack.length > 0 || drawerEnvOptions.length > 0 || Boolean(sourceEnvironment);
          return (
          <>
            {showStickyCtx ? (
              <div
                className={`infra-drawer-sticky-ctx is-env-${activeScopeTone}`}
                role="region"
                aria-label="抽屉导航与环境上下文"
              >
                {drawerNavStack.length > 0 ? (
                  <nav className="infra-drawer-breadcrumb" aria-label="抽屉内钻取路径">
                    <Button
                      size="small"
                      type="text"
                      icon={<ArrowLeftOutlined />}
                      loading={drawerDrilling}
                      onClick={() => popDrawerNav()}
                    >
                      返回
                    </Button>
                    <ol className="infra-drawer-crumb-list">
                      {drawerNavStack.map((entry, idx) => (
                        <li key={`${entry.resourceKey}-${idx}`} className="infra-drawer-crumb-item">
                          <button
                            type="button"
                            className="infra-drawer-crumb-btn"
                            title={`${resourceTypeLabel(entry.resourceType as InfrastructureResourceType)}：${entry.resourceName}`}
                            onClick={() => popDrawerNav(idx)}
                          >
                            {entry.resourceName}
                          </button>
                          <span className="infra-drawer-crumb-sep" aria-hidden="true">›</span>
                        </li>
                      ))}
                      <li className="infra-drawer-crumb-item is-current" aria-current="page" title={detail.resource.logicalResourceName || detail.resource.resourceName}>
                        {detail.resource.logicalResourceName || detail.resource.resourceName}
                      </li>
                    </ol>
                  </nav>
                ) : null}
                <div className="infra-drawer-env-ribbon">
                  <div className="infra-drawer-env-controls" role={drawerEnvOptions.length > 1 ? 'tablist' : undefined} aria-label="统一环境上下文切换">
                    <span className="infra-drawer-env-caption">环境：</span>
                    {drawerEnvOptions.length > 1 ? (
                      <>
                        <button
                          type="button"
                          role="tab"
                          aria-selected={!sourceEnvironment}
                          className={`infra-drawer-env-pill${!sourceEnvironment ? ' is-active' : ''}`}
                          onClick={() => selectDrawerEnvironment(null)}
                        >
                          全部 ({detail.locations.length})
                        </button>
                        {drawerEnvOptions.map(({ env, count }) => {
                          const active = Boolean(sourceEnvironment && normalizeDrawerEnvKey(sourceEnvironment) === normalizeDrawerEnvKey(env));
                          const tone = envToneOf(env);
                          const prod = tone === 'prod';
                          const dotTone = prod ? 'err' : tone === 'uat' ? 'warn' : tone === 'qa' ? 'ok' : undefined;
                          return (
                            <button
                              key={env}
                              type="button"
                              role="tab"
                              aria-selected={active}
                              className={`infra-drawer-env-pill is-env-${tone}${active ? ' is-active' : ''}${prod ? ' is-prod' : ''}`}
                              title={prod ? `生产环境（${count} 处位置，严格只读）` : `${envDisplayName(env)} 环境（${count} 处位置）`}
                              onClick={() => selectDrawerEnvironment(env)}
                            >
                              <StatusDot tone={dotTone} spacing={false} />
                              <span>{envBadgeText(env)}</span>
                              <span className="infra-drawer-env-count">{count}</span>
                              {prod ? <span className="infra-drawer-env-shield" aria-label="只读">只读</span> : null}
                            </button>
                          );
                        })}
                      </>
                    ) : drawerEnvOptions.length === 1 ? (() => {
                      const only = drawerEnvOptions[0];
                      const tone = envToneOf(only.env);
                      const prod = tone === 'prod';
                      const dotTone = prod ? 'err' : tone === 'uat' ? 'warn' : tone === 'qa' ? 'ok' : undefined;
                      return (
                        <span className={`infra-drawer-env-pill is-active is-static is-env-${tone}${prod ? ' is-prod' : ''}`}>
                          <StatusDot tone={dotTone} spacing={false} />
                          <span>{envBadgeText(only.env)}</span>
                          {prod ? <span className="infra-drawer-env-shield" aria-label="只读">只读</span> : null}
                        </span>
                      );
                    })() : null}
                  </div>
                  {activeScopeEnv || activeInstLabel ? (
                    <div
                      className={`infra-drawer-active-scope is-env-${activeScopeTone}`}
                      data-testid="drawer-active-scope"
                      title={activeInstLabel ? `当前元信息与实时数据生效实例：${activeInstLabel}` : undefined}
                    >
                      <span className="infra-drawer-scope-caption">当前元信息：</span>
                      {activeScopeEnv ? (
                        <span className={`infra-drawer-scope-badge is-env-${activeScopeTone}`}>
                          {activeScopeProd ? '生产 PROD · 只读' : envBadgeText(activeScopeEnv)}
                        </span>
                      ) : null}
                      {activeInstLabel ? (
                        <span className="infra-drawer-scope-instance">{activeInstLabel}</span>
                      ) : null}
                    </div>
                  ) : null}
                </div>
                {drawerInstanceOptions.length > 1 && sourceEnvironment ? (
                  <div className="infra-drawer-instance-ribbon" role="radiogroup" aria-label="当前环境物理实例切换">
                    <span className="infra-drawer-env-caption">实例：</span>
                    {drawerInstanceOptions.map((inst) => {
                      const isActiveInst = Boolean(
                        selectedCloudLocation
                          ? (selectedCloudLocation.providerType === inst.providerType
                            && (!selectedCloudLocation.environment || normalizeDrawerEnvKey(selectedCloudLocation.environment) === normalizeDrawerEnvKey(inst.env)))
                          : matchedInst?.key === inst.key,
                      );
                      return (
                        <button
                          key={inst.key}
                          type="button"
                          role="radio"
                          aria-checked={isActiveInst}
                          className={`infra-cloud-instance-pill${isActiveInst ? ' is-active' : ''}`}
                          onClick={() => selectDrawerInstance({
                            environment: inst.env || undefined,
                            providerType: inst.providerType || undefined,
                          })}
                        >
                          <span className="infra-cloud-instance-name">{inst.instanceName}</span>
                          <span className="infra-cloud-instance-provider">{inst.providerLabel}</span>
                        </button>
                      );
                    })}
                  </div>
                ) : null}
              </div>
            ) : null}
            <Tabs
              activeKey={detailTabKey}
              onChange={(key) => {
                const next = key as ResourceDetailTabKey;
                lastDetailTabKeyRef.current = next;
                setDetailTabKey(next);
              }}
              items={detailTabs}
            />
          </>
          );
        })() : null}
      </ConsoleDrawer>

      <RedisProbeDrawer
        closeRedisKeyProbe={closeInlineRedisProbe}
        probeElapsedMs={probeElapsedMs}
        probeError={probeError}
        probeKey={probeKey}
        probeLoading={probeLoading}
        probePresentation={probePresentation}
        probeResult={probeResult}
        probeTarget={probeTarget}
        runRedisKeyProbe={runInlineRedisProbe}
        safeEndpointSummary={safeEndpointSummary}
        setProbeElapsedMs={setProbeElapsedMs}
        setProbeError={setProbeError}
        setProbeKey={setProbeKey}
        setProbeResult={setProbeResult}
      />

      <RefreshSourceDrawer
        refreshModalOpen={refreshModalOpen}
        closeRefreshModal={closeRefreshModal}
        progress={progress}
        refreshOutcome={refreshOutcome}
        socketConnected={socketConnected}
        startResourceRefresh={startResourceRefresh}
        cancelResourceRefresh={cancelResourceRefresh}
        refreshStarting={refreshStarting}
        cancellingRefresh={cancellingRefresh}
      />

      {/* 波7 K5：实例×类型矩阵抽屉——点格回写主表筛选（updateFilter 单口，
          与列漏斗/更多筛选同状态源）+ hint 反馈；关抽屉让筛选结果立即可见。
          波10 R187：onPickCell 双维下推（实例名+类型），缺席时 Drawer 内部
          降级 onPickType 单维（旧挂载行为不变），两 prop 均走 updateFilter 单口 */}
      <InstanceTypeMatrixDrawer
        open={matrixOpen}
        onClose={() => setMatrixOpen(false)}
        matrix={matrix}
        loading={matrixLoading}
        onPickCell={(instanceName: string, resourceType: string) => {
          setMatrixOpen(false);
          // 资源查询暂无实例维筛选键（instances 属于连接查询）——用 keyword 检索
          // 实例名近似「该实例上的这类资源」，BM25 会命中 displayName/物理名。
          updateFilter('keyword', instanceName);
          updateFilter('resourceTypes', [resourceType] as InfrastructureResourceQuery['resourceTypes']);
          // 措辞诚实化（终审 P2）：keyword 是实例名的近似检索（BM25 命中 displayName/
          // 物理名），不是实例维精确筛选——上面注释一直这么写，notify 却说「×筛选」。
          notify(`已按实例名近似检索 + 类型筛选：${instanceName} · ${resourceTypeLabel(resourceType)}`);
        }}
        onPickType={(resourceType: string) => {
          setMatrixOpen(false);
          updateFilter('resourceTypes', [resourceType] as InfrastructureResourceQuery['resourceTypes']);
          notify(`已按类型筛选：${resourceTypeLabel(resourceType)}`);
        }}
      />

      {/* 波7 K5：跨源审计抽屉——点跨源组按 displayName 检索（applyKeyword 单口，
          关键词变化必重置页码的既有语义自动生效） */}
      <AdoptionAuditDrawer
        open={auditOpen}
        onClose={() => setAuditOpen(false)}
        audit={adoptionAudit}
        loading={adoptionAuditLoading}
        onPickGroup={(displayName: string) => {
          setAuditOpen(false);
          applyKeyword(displayName);
        }}
      />

      <SourceReconcileDrawer
        open={reconcileDrawerOpen}
        onClose={() => setReconcileDrawerOpen(false)}
        rows={sourceReconcileRows ?? []}
      />

      <CommandPalette
        open={paletteOpen}
        onClose={() => setPaletteOpen(false)}
        searchFn={async (keyword) => {
          // 授权硬约束：资源结果只能来自带 infra:resource-locator:view 的 resource-locator
          // 端点，绝不下推统一搜索（那边刻意不含 RESOURCE，放行等于开授权后门）
          const page = await searchInfrastructureResources({ keyword, pageNum: 1, pageSize: 8 });
          return resourcePaletteGroups(page.records);
        }}
        // 刻意不传 suggestFn：资源建议只有 keyword 维，而筛选流经 suggestMenuItems
        // 按 SUGGEST_DIMENSION_TO_FIELD 查 field，查不到即整条丢弃；keyword 不在该表
        // 里是 Task 3 定的约束（tests/resourcePaletteView.test.ts 有断言钉住）。
        // 传了等于每次输入空跑一次 /suggest 再把结果全扔掉，故整个不传。
        onToggleFilter={(field, value) => {
          setPaletteOpen(false);
          // 资源建议只产 keyword 维（资源域没有连接 URL 那些 facet），
          // 其余字段宁可不动也不错筛——落到别的维度只会筛出与用户意图无关的结果
          if (field === 'keyword') {
            applyKeyword(value);
          }
        }}
        onRunCommand={(command) => {
          setPaletteOpen(false);
          // 审计#1：EMPTY_STATE_COMMANDS 是连接域命令——资源页原样渲染就是两个
          // 点了只关面板的死按钮。只注入本域真实现的命令
          if (command.kind === 'clear-filters') {
            resetFilters();
            return;
          }
          // 二百四十四批（质感 #2）：表格域命令——导出族/只看命中行/自动刷新
          if (command.kind.startsWith('rl-export-')) {
            exportTable(command.kind.slice('rl-export-'.length) as 'csv' | 'json' | 'md' | 'xlsx');
            return;
          }
          if (command.kind === 'rl-auto-refresh-30') {
            setAutoRefreshSec((v) => (v === 30 ? 0 : 30));
            return;
          }
          if (command.kind === 'rl-auto-refresh-off') {
            setAutoRefreshSec(0);
            return;
          }
          // 波14 任务9：刷新来源（服务级重动作）进空态命令面——无目录可搜时最该给
          // 的下一步就是「把目录建起来」。与工具栏同一道 REFRESH_PERMISSION 闸
          // （hasRefreshPermission，注入侧门控）+ 同一 startResourceRefresh 入口。
          if (command.kind === 'rl-refresh-sources') {
            void startResourceRefresh();
          }
        }}
        onOpenItem={(item) => {
          setPaletteOpen(false);
          // 不在此记最近使用：面板内每条通往 onOpenItem 的路径都已记过
          // （空态最近项/二级动作出口），宿主再记就是同一次打开发两次请求。
          // 连接页 openPaletteItem 同样只做导航，不记埋点。
          // 审计#2：listRecentObjects 返回全域——连接/平台链接项拿 resourceKey
          // 请求资源详情必然落错误 Alert，按类型收窄到 RESOURCE
          if (item.objectType === 'RESOURCE') {
            openDetail({ resourceKey: item.objectKey });
          }
        }}
        // 审计#6：取数只走 resource 端点，连接域占位与 ~/* 操作符提示是撒谎
        placeholder="搜索资源名称 / 数据库 / 表 / 实例…"
        syntaxHints={['输入即搜', '空格 分隔多个词']}
        recentObjectTypes={['RESOURCE']}
        emptyCommands={[
          { key: 'clear-filters', label: '清空全部筛选', kind: 'clear-filters' },
          // 二百四十四批（质感 #2）：表格域命令（空态命令面=主发现位）
          { key: 'rl-export-csv', label: '导出表数据 CSV（所见即所导）', kind: 'rl-export-csv' },
          { key: 'rl-export-xlsx', label: '导出表数据 XLSX', kind: 'rl-export-xlsx' },
          { key: 'rl-export-json', label: '导出表数据 JSON', kind: 'rl-export-json' },
          { key: 'rl-export-md', label: '导出表数据 Markdown', kind: 'rl-export-md' },
          { key: 'rl-auto-refresh-30', label: autoRefreshSec === 30 ? '关闭自动刷新（当前每 30 秒）' : '自动刷新：每 30 秒', kind: 'rl-auto-refresh-30' },
          // 波14 任务9：REFRESH_PERMISSION 门控同款（无权限的账号不注入——面板里
          // 出一个点了没反应的死命令比没有更糟；PaletteCommand 是纯数据无 permission 位）
          ...(hasRefreshPermission
            ? [{ key: 'rl-refresh-sources', label: `${INFRA_TERMS.refreshSources}（全量重扫，服务级动作）`, kind: 'rl-refresh-sources' }]
            : []),
        ]}
      />
    </div>
  );
}
