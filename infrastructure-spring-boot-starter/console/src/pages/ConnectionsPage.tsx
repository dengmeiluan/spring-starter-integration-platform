import { CopyOutlined, DownloadOutlined, EyeOutlined, ReloadOutlined } from '@ant-design/icons';
import { Alert, Button, Modal, Popconfirm, Segmented, Space, Tooltip, Typography } from 'antd';
import { widthOf } from '../features/connections/connectionTablePrefs';
import { beginTableColumnResize } from '../utils/tableColumnResize';
import { handleResizeKeydown } from '../utils/resizeKeydown';
import { yieldResizeWidths } from '../utils/columnResizeYield';
import { firstSortDirection, type SortKind } from '../components/console/tableKit';
import type { TableProps } from 'antd';
import { useCallback, useEffect, useLayoutEffect, useMemo, useReducer, useRef, useState } from 'react';
// react-router 经 vite alias 指向 shell/reactRouterShim：BrowserRouter 语义的
// navigate('/infrastructure/...') 由 shim 落成壳 hash + 真实 search。
import { useNavigate } from 'react-router';
import { copyInfrastructureSecret, DbxExportDeniedError, downloadDbxConfig, downloadDbxConfigAuthorized, downloadInfrastructureExport, fetchConnectionsPage, recordRecentObject, searchInfrastructure, suggestConnectionFacets, getInfrastructureVerificationHistory, InfrastructureExportError, probeRedisKey, revealInfrastructureSecret, type InfrastructureSuggestVO } from '../api/infrastructure';
import { isRequestCancelled } from '../api/apiError';
import type { ConnectionFacets, InfrastructureConnectionListVO, InfrastructureConnectionJobVO, InfrastructureConnectionOptionsVO, InfrastructureConnectionQuery, InfrastructureConnectionSourceStatusVO, InfrastructureConnectionVO, InfrastructureVerificationHistoryResultVO, InfrastructureExportDeduplicationMode, InfrastructureExportPreflightVO, InfrastructureExportRequest, InfrastructureProviderSelectionMode, InfrastructureTemplateKey, RedisKeyProbeResult } from '../api/infrastructure';
import PermissionButton from '../components/PermissionButton';
// 2026-11-19 R36：连接页反馈收口 notify 单源（NoticeHost）。为什么：antd useMessage
// 的 messageApi 每次渲染都是新对象（见下方白屏事故链），而 notify 是模块级函数、
// 引用恒定——依赖数组从此不再需要为它写 ref 镜像或防抖注释。
import { notify } from '../components/NoticeHost';
/* 二百三十八批 I3/I4：表格底座对齐——结果内查找（Ctrl+F）、行右键菜单、表数据导出族 */
import { computeMatchedRows, capMatched, isSearching } from '../features/table-align/searchCore';
import { useSearchDebounce } from '../features/table-align/searchDebounce';
import { useAutoRefreshX } from '../hooks/useAutoRefreshX';
import { nextCursor, prevCursor } from '../utils/table-core/hitCursor';
import { toCsv, toJson, toMarkdown, downloadText, downloadXlsx } from '../features/table-align/tableExport';
import { useAuthStore } from '../store/auth';
import ConsoleSessionGate from '../components/ConsoleSessionGate';
import { useServerPagination } from '../hooks/useServerPagination';
import { ConnectionBatchBar } from '../features/connections/ConnectionBatchBar';
import { useSessionDismissedBanners } from '../hooks/useSessionDismissedBanners';
import { useConnectionSavedViews, type SavedViewsFeedback } from '../hooks/useConnectionSavedViews';
import { useConnectionLongJob, type LongJobSink } from '../hooks/useConnectionLongJob';
import { ConnectionTableRegion } from '../features/connections/ConnectionTableRegion';
import { ConnectionInstancesPanel } from '../features/connections/ConnectionInstancesPanel';
import { ConnectionViewSwitch, useConnectionViewSwitch } from '../features/connections/connectionViewSwitch';
import { ConnectionCommandPalette } from '../features/connections/ConnectionCommandPalette';
import { ConnectionDrawerHost } from '../features/connections/ConnectionDrawerHost';
import { useConnectionToolbarProps } from '../hooks/useConnectionToolbarProps';
import { useConnectionSecretGate } from '../hooks/useConnectionSecretGate';
import { useConnectionSnapshotExpiry } from '../hooks/useConnectionSnapshotExpiry';
import { useConnectionSecretActions, type SecretActionsFactoryDependencies } from '../hooks/useConnectionSecretActions';
import { buildConnectionColumnRenderers, CONNECTION_TO_CONFIG_FROM, type ConnectionColumnRenderers } from '../features/connections/connectionColumnRenderers';
// 2026-11-22 波14 W-A5：验证历史/DDL 预览两处固定高内滚列表的「展开」偏好 hook
import { useExpandedPreference } from '../features/connections/expandedPreference';
import { ConnectionPageChrome, ConnectionPageMasthead } from '../features/connections/ConnectionPageChrome';
import { pageFromParams } from '../hooks/useServerPagination';
import { useChromeCollapse } from '../hooks/useChromeCollapse';
import { usePageUrlParamSync } from '../hooks/usePageUrlParamSync';
import ConnectionHealthBand from './ConnectionHealthBand';
import { copyWithManualFallback, copiedToastText, UNVERIFIED_COPY_HINT } from '../utils/manualCopy';
import { formatDateTime, formatDuration } from '../utils/datetime';
import { getUserEventConnectionState, onStatusChange, requestUserEvent, subscribeUserEvent } from '../socket/infraSocket';
import { requestFailureReason } from '../utils/requestFailure';
import type { RevealedSecretState } from '../features/connections/connectionSecretActions';
import { connectionAccessLabel, connectionAllowedActionSummary, connectionAllowedActions, connectionArchitectureLabel, connectionBatchActionBlockedReason, connectionClientConfigBlockedReason, connectionConnectivityLabel, connectionEnvironmentLabel, connectionProfileLines, connectionGenericReasonText, connectionHealthReasonText, connectionProviderLabel, connectionReasonText, isProductionEnvironment, redisKeyProbePresentation, redisProbeFailureText, wsActionErrorPresentation } from '../features/connections/connectionCapabilities';
import { connectionSelectionReducer, emptyConnectionSelection, frozenSelectionDroppedBySnapshot, selectedConnectionCount } from '../features/connections/connectionSelection';
import { buildInfrastructureSelectionRequest, infrastructureExportFailureText, infrastructureExportSuccessText, infrastructurePreflightSummary, saveInfrastructureExport, summarizeInfrastructurePreflightReasons } from '../features/connections/connectionExportWorkflow';
import { connectionJobOutcome, connectionProgressReducer, connectionSnapshotBanner, emptyConnectionProgress, jobStatusSyncEvent, parseConnectionProgressEvent, type InfrastructureConnectionProgressEvent } from '../features/connections/connectionProgress';
import { currentPageVerificationTarget, filteredVerificationTarget, rebaseVerificationTarget } from '../features/connections/connectionWorkbenchGuidance';
import type { ConnectionVerificationTarget } from '../features/connections/connectionWorkbenchGuidance';
import { CONNECTION_TEMPLATE_FAMILY_LABELS, CONNECTION_TEMPLATE_TARGETS, ConnectionTemplateFamily, templateFamilyOf, connectionTemplateTargetById } from '../features/connections/connectionTemplateView';
import type { ConnectionTemplateTarget } from '../features/connections/connectionTemplateView';
import { localDebugProviderBreakdown, localDebugProviderExclusionGuidance, localDebugProviderStrategyDescription } from '../features/connections/connectionLocalDebugPlan';
import { DEFAULT_CONNECTION_COPY_FIELDS, buildSafeConnectionFieldCopy, connectionCopyFieldOptions } from '../features/connections/connectionTableActions';
import type { ConnectionCopyField } from '../features/connections/connectionTableActions';
import { activeConnectionFilterLabels, buildSafeNacosCoordinates, canCopy, canReveal, connectionCredentialPresentation, connectionDetailLabel, connectionEmptyState, connectionNamespaceIdentity, connectionOverviewConclusion, connectionOverviewScope, connectionProductLabel, connectionPrincipalSummary, connectionRefreshHint, connectionHealthRowPresentation, connectionRecordStatusLabel, connectionResolutionGuidance, connectionRowIdentityResolver, connectionSnapshotFreshnessText, connectionStatusLabel, connectionVerificationPresentation, connectionVerificationSummary, connectionVerificationTally, preferredConnectionCopyFormat, snapshotRotationNotice, summarizeConnections, summarizeConnectionWorkbench, verificationHistoryPresentation } from '../features/connections/connectionsView';
import { buildConnectionFamilySegmentOptions } from './familySegmentOptions';
import { DEFAULT_COLUMNS, applyPreset, mergeColumnPrefs, readPreset, visibleColumns } from '../features/connections/connectionTablePrefs';
import type { Density, TablePrefs } from '../features/connections/connectionTablePrefs';
import { applyColumnOrder } from '../features/tablePrefs';
import { reorderArr } from '../utils/table-core/reorderArr';
import { buildConfigCenterUrl, buildConnectionToResourceUrl, buildPlatformLinksUrl, parseConnectionUrlQuery, postCrossModuleNavToHost, CONNECTION_URL_FIELDS } from './crossModuleNav';
import { filterChipItemsOf, removeFilterChip, suggestMenuItems, toggleFilterChip, type FilterChipItem, type SuggestMenuItem, type FilterField } from '../features/connections/filterChipsView';
import { ConnectionKpiRow } from '../features/connections/ConnectionKpiRow';
import { ToolbarFilters } from '../features/connections/ToolbarFilters';
import { ConnectionListControls } from '../features/connections/ConnectionListControls';
import { buildConnectionColumns, CONNECTION_SORT_FIELD_BY_COLUMN_KEY, type ConnectionSortField } from '../features/connections/connectionColumns';
import { drawerStateOf } from '../features/connections/connectionDrawerView';
import { type PaletteCommand, type PaletteResultItem } from './commandPaletteView';
import { chipsOfQuery, searchOfChips } from '../search/filterState.ts';
import { MASKED_SECRET, isSecretExpired, remainingSeconds } from './secretVisibility';
import { MASK_PATTERN, PREFLIGHT_CATEGORIES, PREFLIGHT_CATEGORY_LABELS, PROGRESS_STAGE_LABELS, SECRET_FIELD_PATTERN, VERIFICATION_FAILED_CONNECTIVITY_STATUSES, connectivityTone, copyLabel, createExportRequestId, displayValue, distributionSegments, facetSelectOptions, queryFingerprint, revealLabel, selectOptions, statusAlertType } from '../features/connections/connectionPagePresentation';
import { SecretTtlText } from '../features/connections/SecretTtlText';
import SemanticTag from '../components/SemanticTag';
import { InlineLoading } from '../components/console/InlineLoading';

const EMPTY_OPTIONS: InfrastructureConnectionOptionsVO = {
  regions: [],
  instances: [],
  namespaces: [],
  groups: [],
  categories: [],
  productTypes: [],
  environments: [],
  providerTypes: [],
  architectureTypes: [],
  accessModes: [],
  parseStatuses: [],
  connectivityStatuses: [],
  exportFormats: [],
};

// 常量/选项/颜色/reveal-copy 文案等纯展示助手已下沉至
// features/connections/connectionPagePresentation（无跨模块运行时依赖，便于单测）。
/* 2.0.31 潜伏修复：2.0.21 的「只读验证并解锁」CTA 引用了本文件从未声明的
   CONFIG_PERMISSION（vite 不做类型检查未暴露；tsc 检出）——打开 PENDING_PROOF
   连接的「数据库与客户端」tab 即 ReferenceError 白屏。与页面其余配置钮同权限位。 */
const CONFIG_PERMISSION = 'infra:connection:config';
/**
 * 2.0.51：刷新来源触发全量发现+快照轮转+验证，服务端已收紧为专属 refresh 权限
 * （宿主仅授超级管理员）；前端同权限门控可见性——无权者不渲染刷新入口。
 */
const REFRESH_PERMISSION = 'infra:connection:refresh';
const CONNECTION_COPY_FIELD_OPTIONS = connectionCopyFieldOptions();

/**
 * 2026-11-19 R65 通用状态圆点批接：验证历史连通性标签只靠 SemanticTag 文字色承载，
 * 红绿色盲两态不可辨——值前补 .infra-dot 圆点做冗余色标（色与文字同走 connectivityTone；
 * info/neutral 非告警色走基础类灰档）。
 */
function connectivityDotClass(status: string) {
  const tone = connectivityTone(status);
  const dot = tone === 'success' ? 'ok' : tone === 'warning' ? 'warn' : tone === 'error' ? 'err' : '';
  return `infra-dot${dot ? ` infra-dot-${dot}` : ''}`;
}

function safeEndpointSummary(value: string | null) {
  if (!value) {
    return '-';
  }
  const schemeEnd = value.indexOf('://');
  if (schemeEnd >= 0) {
    const authority = value.slice(schemeEnd + 3).split(/[/?#]/, 1)[0];
    if (authority.includes('@')) {
      return MASKED_SECRET;
    }
  }
  return value;
}

function maskedDetailValue(record: InfrastructureConnectionVO, field: string, value: string) {
  if (
    canReveal(record, field)
    || SECRET_FIELD_PATTERN.test(field)
    || MASK_PATTERN.test(value.trim())
  ) {
    return MASKED_SECRET;
  }
  return value || '-';
}

// revealLabel / copyLabel / 状态颜色助手已下沉至 connectionPagePresentation。

// VERIFICATION_FAILED_CONNECTIVITY_STATUSES / ANT_TABLE_INJECTED_COLUMN_WIDTH 已下沉至
// connectionPagePresentation（只读验证失败口径与表格注入列宽常量的单点）。

// W3：服务端支持的数组筛选字段（六类 regions/instances/namespaces/groups/accessModes/
// exportFormats 服务端不下推，入口退役——信息仍在列与抽屉中）。
type ConnectionArrayFilterField =
  | 'environments'
  | 'providerTypes'
  | 'architectureTypes'
  | 'productTypes'
  | 'parseStatuses'
  | 'connectivityStatuses'
  | 'credentialStatuses';

// 凭据状态筛选：下推列 credential_status 的值域=验证证明枚举（与后端
// InfrastructureFacetValueRebuilder 的中文表逐字一致）——二百九十八批修正：
// 此前值域错位成凭据列呈现枚举（ACTIONABLE 等），筛选恒空且下拉裸英文。
const CREDENTIAL_STATUS_FILTER_OPTIONS: Array<{ label: string; value: string }> = [
  { label: '权限未验证', value: 'UNPROVEN' },
  { label: '已验证只读', value: 'PROVEN_OBSERVE_ONLY' },
  { label: '已验证可写', value: 'PROVEN_READ_WRITE' },
  { label: '权限无法验证', value: 'UNVERIFIABLE' },
  { label: '已验证可达', value: 'PROVEN_REACHABLE' },
  { label: '生产待只读预检', value: 'UNPROVEN_PRECHECK' },
  { label: '验证未通过·不可达', value: 'UNPROVEN_UNREACHABLE' },
];
const CREDENTIAL_STATUS_LABELS: Record<string, string> = Object.fromEntries(
  CREDENTIAL_STATUS_FILTER_OPTIONS.map((option) => [option.value, option.label]),
);

// W3：服务端排序（sortBy 白名单 name/verifiedAt/latency 由后端约束）。前端只持
// 状态并映射 sortBy/sortOrder；列头 sorter 布尔形式，排序变更回第一页并重载。
type TableSortState = {
  field: ConnectionSortField;
  order: 'ascend' | 'descend';
};
const TABLE_SORT_FIELD_LABELS: Record<TableSortState['field'], string> = {
  name: '连接名',
  verifiedAt: '最近验证',
  latency: '最近延迟',
};
// 列 key → sortBy 白名单字段（'verified' 列对应投影列 verified_at）。
// latency 为后端-only 排序能力（UI 无入口，12 列定义中无「最近延迟」列）；
// 如需入口在隐藏列加「最近延迟」列并挂 sorter。
const TABLE_SORT_KIND: Record<TableSortState['field'], SortKind> = {
  name: 'text',
  verifiedAt: 'time',
  latency: 'number',
};
/** 列 key→排序字段映射的唯一来源在列构建处（受控 sortOrder 点亮同用一份）。 */

/** 前序列表请求被新请求 abort 时的哨兵：axios CanceledError 经拦截器已丢失 code，
 * 在 fetcher 包装层判 signal.aborted 后抛出，页面静默让位（loading 保持，新请求在途）。 */
class CancelledListLoad extends Error {
  constructor() {
    super('connections page load superseded');
    this.name = 'CancelledListLoad';
  }
}

// W3 规格D6：密度与列可见性持久化键（读写由组件层做，merge 纯函数在 connectionTablePrefs）。
// 2.0.53 bump v2：architecture 转默认隐藏（与架构分段器信息重复），旧 v1 存量 hidden
// 数组不含该默认会被 merge 还原成可见——键版本切割，列偏好重新沉淀。
const TABLE_PREFS_STORAGE_KEY = 'infra.conn.tablePrefs.v2';

// 2.0.18 产品化分页：默认 100 条/页，档位 100/200/500/1000；选择持久化到
// localStorage（与表格密度/列偏好同策略），非法存量值回默认。
// 2.0.19：URL size 参数（与资源中心对齐，分享/刷新不丢）优先级最高：
// URL 显式意图 > 本机偏好 > 默认。
const CONNECTION_PAGE_SIZE_STORAGE_KEY = 'infra.conn.pageSize.v1';
const CONNECTION_PAGE_SIZE_OPTIONS = [100, 200, 500, 1000] as const;
const CONNECTION_DEFAULT_PAGE_SIZE = 100;

/* KeepAlive 二次进入 URL 重读（usePageUrlParamSync）：本页认领键集 = parseConnectionUrlQuery
   认的键——筛选白名单 CONNECTION_URL_FIELDS 的参数名 + 关键词 c-q。from 是首跳来源条
   元信息、page/size 由挂载路径各自消费，均不进键集（键集漂移由 usePageUrlParamSync.test.ts
   契约钉住）。 */
const CONNECTION_URL_KEYS = [...CONNECTION_URL_FIELDS.map(({ param }) => param), 'c-q'];

const isValidPageSize = (value: number): boolean =>
  (CONNECTION_PAGE_SIZE_OPTIONS as readonly number[]).includes(value);

const readPersistedPageSize = (): number => {
  const raw = window.localStorage.getItem(CONNECTION_PAGE_SIZE_STORAGE_KEY);
  const value = Number(raw);
  return isValidPageSize(value) ? value : CONNECTION_DEFAULT_PAGE_SIZE;
};

const readInitialPageSize = (): number => {
  const raw = new URLSearchParams(window.location.search).get('size');
  if (raw) {
    const value = Number(raw);
    if (isValidPageSize(value)) {
      return value;
    }
  }
  return readPersistedPageSize();
};

/** 筛选重建 URL 后补回页长参数（非默认才写，保持 URL 干净；对齐资源中心约定）。 */
const withPageSizeParam = (search: string, size: number): string => {
  if (size === CONNECTION_DEFAULT_PAGE_SIZE) {
    return search;
  }
  const params = new URLSearchParams(search);
  params.set('size', String(size));
  return params.toString();
};

// queryFingerprint / distributionSegments / createExportRequestId 已下沉至
// connectionPagePresentation（纯函数，便于单测）。

export default function ConnectionsPage() {
  /* 2026-11-19 R36：本页反馈已全部收口 notify 单源（NoticeHost 承载），antd
     useMessage 退役。历史包袱注记：messageApi 每次渲染都是新对象，曾三度把
     依赖它的 useCallback/useMemo 推进 React #185 无限 setState（整页白屏），
     为此养过 messageApiRef 镜像与成段「不许进依赖」注释——notify 是模块级
     函数、引用恒定，这一整类防御从此不需要。
     DetailDrawer（锁外）仍以 messageApi.info(...) 形态消费注入对象，这里给
     它一个按 notify 实现的适配对象：tone 映射对齐全页口径（error 落 warning，
     NoticeTone 无 error 档，R23a 先例）。 */
  const drawerNotifyApi = useMemo(() => ({
    info: (text: string) => notify(text),
    success: (text: string) => notify(text, { tone: 'success' }),
    warning: (text: string) => notify(text, { tone: 'warning' }),
    error: (text: string) => notify(text, { tone: 'warning' }),
  }), []);
  const navigate = useNavigate();
  // ⚠ navigate 来自 react-router 的 useNavigate()，**每次渲染都是新函数引用**（其内部
  // 依赖 location，路由状态一变就换）。任何 useCallback 的依赖里放它 → 该回调每帧重建
  // → columnRenderers → columns → antd Table 无限 setState（React #185，整页白屏）。
  // 用 ref 固定，依赖里不出现 navigate 本身。
  const navigateRef = useRef(navigate);
  navigateRef.current = navigate;
  // 跨模块跳转（例如资源中心「在此处找连接」）会把筛选写入 URL，挂载时读回作为初始筛选。
  // 连接中心自身的筛选变更也通过 replaceState 回写 URL，让刷新/分享/返回时筛选不丢。
  const [initialUrlQuery] = useState(() => parseConnectionUrlQuery(window.location.search));
  const [query, setQuery] = useState<InfrastructureConnectionQuery>(() => {
    // from 是来源页元信息（只服务来源条 + 返回），不是筛选字段——
    // 筛选 query 会原样发给后端，from 必须剥离，否则会被序列化成 from=[object Object]。
    const { from: _from, ...filters } = initialUrlQuery;
    return filters;
  });
  const fromTarget = initialUrlQuery.from;
  // 来源条可关闭（仅组件态，不动 URL；刷新后复现属合理行为）。
  const [fromBannerDismissed, setFromBannerDismissed] = useState(false);
  // 审计（2026-09-04 用户硬约束「不允许弹横幅无法关闭」）：页面级横幅统一可关闭。
  // 关闭=本会话接受现状（数据态横幅在快照恢复后自然不再出现），无重开入口沿用
  // from-banner 先例；会话过期 notice 例外（阻断根因，恢复后自消）。
  // 记忆性 #10（2026-09-05）：关闭记忆 sessionStorage 化——F5 后不重弹已
  // 知悉横幅，关标签页即清（会话级，不永久吞新告警）。
  const [dismissedBanners, dismissBanner] = useSessionDismissedBanners(
    'infra.connections.dismissedBanners.v1');
  // records 现在是服务端当前页（服务端分页契约 2.0.0），不再持有全量集合。
  const [records, setRecords] = useState<InfrastructureConnectionVO[]>([]);
  // 2026-11-25：连接 / 实例两种粒度同页共存（切换与持久化下沉到 connectionViewSwitch）。
  const [connectionView, changeConnectionView] = useConnectionViewSwitch();
  useEffect(() => {
    if (connectionView === 'instances') {
      dispatchSelection({ type: 'CLEAR' });
    }
  }, [connectionView]);
  // 行高校准：窗口算术用实测首行高（双行内容列决定，产线实测 87px），未测前用密度档位兜底。
  const [measuredRowHeight, setMeasuredRowHeight] = useState(0);
  // 服务端 facets：环境/产品/解析/凭据/架构五维全量口径计数（不受当前筛选影响）。
  const [facets, setFacets] = useState<ConnectionFacets | null>(null);
  /** 2.0.32 筛选范围 KPI 聚合（分页前口径）；旧后端/超阈值降级为 undefined → 本页口径 */
  const [scopeSummary, setScopeSummary] = useState<InfrastructureConnectionListVO['scopeSummary']>(undefined);
  const [listLoadFailed, setListLoadFailed] = useState(false);
  // 2026-11-18：失败原因（域码 / HTTP 码 / 网络错误）。此前只有一句「连接列表加载失败」，
  // 而承载它的还是 3 秒就消失的 toast——用户来不及看，也无法回看。原因进常驻横幅。
  const [listLoadErrorReason, setListLoadErrorReason] = useState<string | null>(null);
  // F1: 健康带加载门槛——首次列表响应到达前不渲染 0/0 成功色。
  const [listLoadedOnce, setListLoadedOnce] = useState(false);
  const [options, setOptions] = useState<InfrastructureConnectionOptionsVO>(EMPTY_OPTIONS);
  const [cacheExpiresAt, setCacheExpiresAt] = useState('');
  const [snapshotExpired, setSnapshotExpired] = useState(true);
  const [fromCache, setFromCache] = useState(false);
  // 2026-11-19 R51b：warnings 值从未被读（消费方拿的是 result.warnings 的原始来源），
  // 仅 864 行仍写回保持触发时机不变——用 hole 跳过首个元素，行为等价。
  const [, setWarnings] = useState<string[]>([]);
  const [snapshotVersion, setSnapshotVersion] = useState('');
  const [lastSuccessfulRefreshAt, setLastSuccessfulRefreshAt] = useState('');
  const [sourceStatuses, setSourceStatuses] = useState<InfrastructureConnectionSourceStatusVO[]>([]);
  const [selection, dispatchSelection] = useReducer(
    connectionSelectionReducer,
    undefined,
    emptyConnectionSelection,
  );
  // applyList runs inside a socket callback, so it needs the selection that was on screen
  // when the new snapshot arrived, not the one captured at render time.
  const selectionRef = useRef(selection);
  selectionRef.current = selection;
  const [progress, dispatchProgress] = useReducer(
    connectionProgressReducer,
    undefined,
    emptyConnectionProgress,
  );
  const [socketConnected, setSocketConnected] = useState(
    getUserEventConnectionState() === 'CONNECTED',
  );
  const [socketOffline, setSocketOffline] = useState(false);
  // 2026-11-18 修复：此前订阅连接状态的逻辑只存在于 hooks/useConnectionLiveStatus，
  // 而那个 hook 已无人 import（契约测试却仍在读它）——结果是 socketConnected 只在初始化读一次、
  // socketOffline 永远为 false：断连细条不出现，重连后的任务对齐也不会触发。
  // 用 onStatusChange 而不是 subscribeUserEventConnectionState：前者传的是**已含
  // 「是否曾连上 / 是否手动关闭」细化的 connected 布尔**（socket 内部 isUserEventSocketOffline
  // 的结论），且注册即回调。若只看 state === 'CONNECTED'，首屏 CONNECTING 阶段会误报「已断开」。
  useEffect(() => onStatusChange((connected) => {
    setSocketConnected(connected);
    setSocketOffline(!connected);
  }), []);
  const jobStatusSyncRef = useRef('');
  const sessionExpired = useAuthStore((state) => state.sessionExpired);
  const sessionToken = useAuthStore((state) => state.token);
  // 2.0.51：刷新入口按真实权限显隐（响应式——session 权限拉取完成后自动更新）。
  const canRefreshConnections = useAuthStore(
    (state) => state.permissions.includes(REFRESH_PERMISSION),
  );
  const [jobStarting, setJobStarting] = useState<string | null>(null);
  const [lastVerificationTarget, setLastVerificationTarget] =
    useState<ConnectionVerificationTarget | null>(null);
  const [includeCredentials, setIncludeCredentials] = useState(false);
  const [deduplicationMode, setDeduplicationMode] =
    useState<InfrastructureExportDeduplicationMode>('UNIQUE_CONNECTION');
  const [preferredProvider, setPreferredProvider] = useState<string>();
  const [providerSelectionMode, setProviderSelectionMode] =
    useState<InfrastructureProviderSelectionMode>('PREFER_WITH_FALLBACK');
  // 2.0.35 导出三大类：目标选择从 19 项自由勾选收敛为家族单选（JSON/Properties/Nacos）；
  // ASSISTED_COPY 工具组（均 VERSION_PENDING）整组下线。ids 由家族派生。
  const [exportFamily, setExportFamily] = useState<ConnectionTemplateFamily>('PROPERTIES');
  const selectedTemplateIds = useMemo(
    () => CONNECTION_TEMPLATE_TARGETS
      .filter((target) => templateFamilyOf(target.key) === exportFamily)
      .map((target) => target.id),
    [exportFamily],
  );
  const [preflightLoading, setPreflightLoading] = useState(false);
  const [preflightOpen, setPreflightOpen] = useState(false);
  // 「导出此项」→ 直开预检的挂起标志：等下一轮渲染（selection 派生态就绪）消费
  const [pendingPreflight, setPendingPreflight] = useState(false);
  const [preflight, setPreflight] = useState<InfrastructureExportPreflightVO | null>(null);
  // 预检往返失败独立成态：WS 超时/通道断开时 toast 3 秒即逝，抽屉里的骨架却永久转圈——
  // 浮层内失败必须就地呈现（对齐 RedisProbeDrawer 行内 Alert 范式），重试不关抽屉
  const [preflightError, setPreflightError] = useState(false);
  const [exporting, setExporting] = useState(false);
  /**
   * 2026-11-23 v3.4：导出的取消句柄。此前 exporting=true 后只能干等——
   * 大批量导出可能跑几十秒，用户既看不到进度也没法停（实报体验问题）。
   * 持一个 AbortController：取消按钮 → abort() → axios 立即中断 → UI 解除锁定。
   */
  const exportAbortRef = useRef<AbortController | null>(null);
  /** 2026-11-23 v3.4：显式取消（用户要「进行中能看到并可停」）。 */
  const cancelExport = useCallback(() => {
    exportAbortRef.current?.abort();
  }, []);
  const [loading, setLoading] = useState(false);
  const [selected, setSelected] = useState<InfrastructureConnectionVO | null>(null);

  // 2.0.34 selected 重定位：selected 是打开抽屉时的快照对象——验证完成/快照轮换后
  // records 已换新，若不重定位，抽屉永远显示旧凭据状态（已解锁却仍显示待验证）。
  useEffect(() => {
    if (!selected) {
      return;
    }
    const refreshed = records.find((record) => record.connectionId === selected.connectionId);
    if (refreshed && refreshed !== selected) {
      setSelected(refreshed);
    }
  }, [records, selected]);
  const [drawerOpen, setDrawerOpen] = useState(false);
  const [verificationHistory, setVerificationHistory] =
    useState<InfrastructureVerificationHistoryResultVO | null>(null);
  const [historyLoading, setHistoryLoading] = useState(false);
  const [historyLoadFailed, setHistoryLoadFailed] = useState(false);
  // 验证记录默认只列前 10 条 + 列表 max-height 280 内滚（长历史不撑开数屏抽屉）；
  // 「显示全部/展开」一并解除两条限制。2026-11-22 波14 W-A5：展开态落偏好键
  // infra.conn.verificationHistoryExpanded.v1 跨会话记忆（此前会话态 useState，
  // 重开抽屉即回内滚——抽屉是反复进出的工作台，展开偏好应沉淀）。
  const { expanded: historyExpanded, toggle: toggleHistoryExpanded } =
    useExpandedPreference('infra.conn.verificationHistoryExpanded.v1');
  const [fieldCopyOpen, setFieldCopyOpen] = useState(false);
  const [fieldCopyRecords, setFieldCopyRecords] = useState<InfrastructureConnectionVO[]>([]);
  const [fieldCopyFields, setFieldCopyFields] = useState<ConnectionCopyField[]>(
    DEFAULT_CONNECTION_COPY_FIELDS,
  );
  const [revealed, setRevealed] = useState<RevealedSecretState>({});
  // 用户实测「点击显示也看不到」（2026-09-04）：reveal 失败只走转瞬 toast 原位无变化。
  // 失败原因按字段槽位持久显示，成功揭示/换连接时清除
  const [secretFailureByField, setSecretFailureByField] = useState<Record<string, string>>({});
  // TTL 倒计时已下沉到 SecretTtlText（唯一消费点自持 1s 时钟）——此前页面级
  // 每秒 tick 会让整页（含千行非虚拟表）全量 reconcile，只为刷新一行文案
  // secretActionKey 由 useConnectionSecretGate 持有（声明在下方 secretActions 之后，
  // 因为闸门需要注入动作实现）；ref 镜像仍在页面里，原因见下方的性能注释。

  // 服务端排序状态：sortBy/sortOrder 随列表请求下推（白名单 name/verifiedAt/latency）。
  // 2.0.33 状态持久化：排序从 URL 恢复（c-sort/c-order）——此前纯内存，刷新/切浏览器
  // 回来排序丢失、顺序"跳变"（用户实测状态丢失的一支）。
  const [tableSort, setTableSort] = useState<TableSortState | null>(() => {
    const params = new URLSearchParams(window.location.search);
    const field = params.get('c-sort');
    const order = params.get('c-order');
    const knownField = field === 'name' || field === 'verifiedAt' || field === 'latency'
      ? field : null;
    return knownField && (order === 'ascend' || order === 'descend')
      ? { field: knownField, order } : null;
  });
  // W3 规格D6：密度与列可见性偏好（localStorage 持久化，merge 纯函数负责容错回退）。
  const [tablePrefs, setTablePrefs] = useState<TablePrefs>(() => mergeColumnPrefs(
    window.localStorage.getItem(TABLE_PREFS_STORAGE_KEY),
  ));
  // 健康带「待验证」展开面板开关（W1 只读统计；W2 在面板内回归验证动作）。
  const [pendingExpanded, setPendingExpanded] = useState(false);
  const { collapsed: chromeCollapsed, toggle: toggleChrome } = useChromeCollapse();
  // W2 验证面板：上一轮只读验证完成后的失败行数（当前筛选口径）。新一轮验证启动时清零，
  // 完成事件触发的列表刷新在 applyList 里重新统计；「查看失败」只读它、不改变它。
  const [lastRunFailedCount, setLastRunFailedCount] = useState(0);
  // 抽屉 Tabs 受控：行内诊断「打开来源诊断」需要直接落到「来源、诊断与审计」tab。
  // W2 Redis Key 探活：probeTarget 快照目标连接，探活弹窗独立于抽屉生命周期。
  const [probeTarget, setProbeTarget] = useState<InfrastructureConnectionVO | null>(null);
  const [probeKey, setProbeKey] = useState('');
  const [probeLoading, setProbeLoading] = useState(false);
  const [probeResult, setProbeResult] = useState<RedisKeyProbeResult | null>(null);
  // C1: 探活失败不能只靠一闪而过的 message——弹窗内常驻错误位，可重试。
  const [probeError, setProbeError] = useState<string | null>(null);
  const [probeElapsedMs, setProbeElapsedMs] = useState<number | null>(null);
  const cacheExpiresAtRef = useRef('');
  // Read the latest modal state from the TTL timer without restarting the timer.
  const preflightOpenRef = useRef(false);
  const historyRequestRef = useRef(0);
  // #6: 探活在途请求的世代号——关/开弹窗即作废旧请求，迟到响应不落入新弹窗。
  const probeRequestRef = useRef(0);
  const mountedRef = useRef(true);
  const tableRegionRef = useRef<HTMLDivElement>(null);
  // 71 轮续（宽屏列填充·React 状态驱动）：容器宽进状态——末列宽度在列定义里
  // 直接算好（computeLastColumnFill），rc-table 重渲自带正确列宽，无 DOM
  // mutation/观察器竞争；仅宽度变化时更新（高度变化不触发）。
  const [tableContentWidth, setTableContentWidth] = useState(0);
  const nominalRowHeight = 87; // 产线实测行高（双行内容列）；校准 effect 会以首行实高覆盖
  const effectiveRowHeight = measuredRowHeight || nominalRowHeight;
  /* W22 性能根治（2026-11-20）：renderWindow 状态/窗口切片/占位行/键盘导航锚点
     整体下沉到 ConnectionsTable（表内自治）——此前滑移一次重渲整页（antd 渲染
     30% 热点的结构性根因，windowedTable.ts 2026-11-18 判例），下沉后滑移只重渲
     表格子树。页面只留两样：
     · 行高校准（下方 effect）——页面级「结果内查找」的 scrollTop 定位仍需要；
     · 全量可见集直传（visibleSource）——切片在表内完成。 */
  // 行高校准：读渲染后的首行实高（一次性读，不在滚动路径上）。
  useLayoutEffect(() => {
    if (records.length === 0) {
      setMeasuredRowHeight(0);
      return;
    }
    const row = tableRegionRef.current
      ?.querySelector<HTMLElement>('.connection-table-region .ant-table-tbody > tr.ant-table-row');
    if (!row) return;
    const h = row.offsetHeight;
    setMeasuredRowHeight((current) => (current === h ? current : h));
  }, [records.length, tablePrefs.density]);
  /* ═══ 二百三十八批 I3/I4：结果内查找 + 表数据导出 ═══
     搜索=过滤模式（只看命中行；>300 截断护栏）；扫描范围=当前页 records × 可见列 */
  const [searchOpen, setSearchOpen] = useState(false);
  const [searchOnlyMatches, setSearchOnlyMatches] = useState(true);
  /* 二百四十四批·校准：150ms 防抖（es useGridSearch debounceMs 口径）——
     kw 逐键回显，appliedKw 延迟生效；关闭时挂起作废+立即清 */
  const { kw: searchKw, appliedKw: searchAppliedKw, onChange: onSearchKwChange, reset: resetSearchKw } = useSearchDebounce();
  const [ctxMenu, setCtxMenu] = useState<{ x: number; y: number; record: InfrastructureConnectionVO } | null>(null);
  // 行身份解析提前到搜索链之前（二百四十四批）：连接名列的扫描文本需要 identity
  const resolveRowIdentity = useMemo(
    () => connectionRowIdentityResolver(records),
    [records],
  );
  const searchCols = useMemo(
    () => tablePrefs.columns.filter(c => c.visible).map(c => c.key),
    [tablePrefs],
  );
  /* 二百四十四批·校准（「所见即所搜/所导」，es ResultTable 显示文本口径）：
     格式化列的扫描/导出文本与其 render 展示文案同源——此前扫原始值：
     连接名列原始投影存的是 connectionId 哈希（V5 迁移口径），照可见连接名
     搜索必然落空；provider/product/健康/凭据列扫的是枚举码而非中文标签。 */
  const connectionSearchTexters = useMemo(() => ({
    name: (r: InfrastructureConnectionVO) => {
      const identity = resolveRowIdentity(r);
      return [identity.primary, identity.secondary].filter(Boolean).join(' ');
    },
    provider: (r: InfrastructureConnectionVO) => [connectionProviderLabel(r.providerType), displayValue(r.regionId)].join(' '),
    product: (r: InfrastructureConnectionVO) => connectionProductLabel(r.productType),
    instance: (r: InfrastructureConnectionVO) => [displayValue(r.instanceName || r.instanceId), safeEndpointSummary(r.nacosServerAddress)].join(' '),
    health: (r: InfrastructureConnectionVO) => connectionHealthRowPresentation(r).text || '',
    credential: (r: InfrastructureConnectionVO) => {
      const p = connectionCredentialPresentation(r);
      return `${p.label} ${p.description}`;
    },
    architecture: (r: InfrastructureConnectionVO) => connectionArchitectureLabel(r.architectureType),
    namespace: (r: InfrastructureConnectionVO) => {
      const ns = connectionNamespaceIdentity(r);
      return [ns.primary, ns.secondary].filter(Boolean).join(' ');
    },
  }), [resolveRowIdentity]);
  const searchGetText = useCallback((row: InfrastructureConnectionVO, col: string): unknown => {
    const fn = (connectionSearchTexters as Record<string, (r: InfrastructureConnectionVO) => string>)[col];
    if (fn) return fn(row);
    const direct = (row as unknown as Record<string, unknown>)[col];
    return direct == null ? '' : typeof direct === 'object' ? JSON.stringify(direct) : direct;
  }, [connectionSearchTexters]);
  const searchHitRows = useMemo(
    () => computeMatchedRows(records, searchCols, searchGetText, searchAppliedKw),
    [records, searchCols, searchGetText, searchAppliedKw],
  );
  const { rows: searchCappedRows, capped: searchCapped } = useMemo(
    () => capMatched(searchHitRows, 300),
    [searchHitRows],
  );
  const searchHitIds = useMemo(
    () => new Set(searchCappedRows.map(r => (r as unknown as { connectionId: string }).connectionId)),
    [searchCappedRows],
  );
  // 二百四十四批·校准：与资源中心同契约——searchOpen 门控（关闭即退出搜索态）
  const searchActive = searchOpen && isSearching(searchAppliedKw);
  const visibleSource = searchActive && searchOnlyMatches ? searchCappedRows : records;
  // 二百四十四批裁决：本页不接表底聚合条——列注册表无数值列（行数由分页器表达，
  // 聚合口径已由标题行 KPI summarizeConnections 承担），硬接只会产出零信息噪音行。
  /* 二百四十四批（G 批）：自动刷新——tick 保当前 query/页码静默重拉；
     在途/loading 时 guard 跳过本轮（core tick 再验），页面隐藏时 core 跳过 */
  const [autoRefreshSec, setAutoRefreshSec] = useState(0);
  useAutoRefreshX({
    intervalSec: autoRefreshSec,
    tick: () => void loadConnections(queryRef.current, pageNumRef.current, pageSizeRef.current),
    guard: () => !loading,
  });
  /* 二百四十四批（I3 尾巴）：命中游标（es HitNav 对位）——hitIdx 1-based，
     0=尚未导航；Enter=下一处/Shift+Enter=上一处；收缩钳制同资源中心 */
  const [hitIdx, setHitIdx] = useState(0);
  const hitCount = searchActive ? searchCappedRows.length : 0;
  useEffect(() => {
    setHitIdx((current) => (current > hitCount ? hitCount : current));
  }, [hitCount]);
  const hitCurrentRow = searchActive && hitIdx >= 1 ? searchCappedRows[hitIdx - 1] : undefined;
  // 窗口化定位：本页滚动容器是 .ant-table-content（表体高度走 CSS flex 链）
  const scrollHitRowIntoView = useCallback((idx: number) => {
    const row = searchCappedRows[idx - 1];
    if (!row) return;
    const visibleIdx = searchOnlyMatches ? idx - 1 : visibleSource.indexOf(row);
    if (visibleIdx < 0) return;
    const body = document.querySelector<HTMLElement>('.connection-table-region .ant-table-content');
    if (!body) return;
    const rowH = effectiveRowHeight || 87;
    body.scrollTop = Math.max(0, rowH * visibleIdx - body.clientHeight / 3);
  }, [searchCappedRows, searchOnlyMatches, visibleSource, effectiveRowHeight]);
  const goToHit = useCallback((idx: number) => {
    setHitIdx(idx);
    scrollHitRowIntoView(idx);
  }, [scrollHitRowIntoView]);
  const onHitPrev = useCallback(
    () => goToHit(prevCursor(Math.max(hitIdx, 1), hitCount)),
    [goToHit, hitIdx, hitCount],
  );
  const onHitNext = useCallback(
    () => goToHit(nextCursor(hitIdx, hitCount)),
    [goToHit, hitIdx, hitCount],
  );
  /*
   * DBX 一键导入配置（2026-11-24）：全部去重后的连接导出成 DBX 原生可直导的 JSON。
   * 文件不含密码、生产连接只读；跳过项由后端给理由，这里只报「导出 N / 跳过 M」。
   */
  const exportDbxConfig = useCallback(async (scope: 'all' | 'non-production' = 'all') => {
    notify(scope === 'all'
      ? '正在生成 DBX 连接配置（生产行需超管授权，OAuth 自动完成）…'
      : '正在生成 DBX 连接配置（仅测试环境）…');
    try {
      // 全量优先：被要求生产授权时自动走 OAuth（authorize → token → 重试），
      // 用户视角仍是一次点击；仅测试域是显式降级入口，不混淆两种产物。
      const result = scope === 'all'
        ? await downloadDbxConfigAuthorized()
        : await downloadDbxConfig(undefined, { scope: 'non-production' });
      const url = URL.createObjectURL(result.blob);
      const link = document.createElement('a');
      link.href = url;
      link.download = result.filename;
      document.body.appendChild(link);
      link.click();
      link.remove();
      // 30s 再撤销：1s 撤销在慢内核/无头 Chromium 下会把「仍在写盘」的下载取消
      // （CDP 实测 state=canceled, receivedBytes 已满但文件没落地）。对象 URL 泄漏 30s 可接受。
      window.setTimeout(() => URL.revokeObjectURL(url), 30_000);
      const scopeNote = result.scope === 'non-production'
        ? `（仅测试域；省略 ${result.omittedProduction} 条生产/未标环境连接）`
        : '';
      notify(
        `已导出 ${result.exported} 条连接${scopeNote}` +
          (result.skipped ? `（跳过 ${result.skipped} 条，见文件 skipped 段）` : '') +
          '；DBX → 设置 → 导入连接 选择该文件。文件不含密码，生产连接已标记只读',
        { tone: 'success' },
      );
    } catch (error) {
      // 换页/切走中断导出：不是失败，不弹「操作未能完成」（2026-11-24 全局导航取消）
      if (isRequestCancelled(error)) {
        return;
      }
      if (error instanceof DbxExportDeniedError) {
        // 生产导出被拒：原因码来自服务端（未开启/缺超管/网段外/需签名）。
        // 给出两条可行动路径，而不是让用户对着「导出失败」猜。
        notify(
          `${error.message}。可让超级管理员在与服务器同网段的环境完成授权后重试，`
            + '或选择「DBX 连接配置（仅测试环境）」。',
          { tone: 'warning' },
        );
        return;
      }
      // 同样走统一的 WS/动作错误呈现（不直出原始 message）；这里先取变量，
      // 与「取消任务/探活/hook」三处规范三连区分开——那三处由契约测试逐个钉住。
      const presented = wsActionErrorPresentation(error instanceof Error ? error.message : '');
      notify(presented, { tone: 'warning' });
    }
  }, []);

  const exportTable = useCallback((fmt: 'csv' | 'json' | 'md' | 'xlsx') => {
    const head = ['connectionId', ...searchCols];
    const rows = visibleSource.map(r => head.map((col) => searchGetText(r, col)));
    const stamp = new Date().toISOString().slice(0, 10);
    if (fmt === 'csv') downloadText(`connections-${stamp}.csv`, toCsv(head, rows), 'text/csv', { bom: true });
    else if (fmt === 'json') downloadText(`connections-${stamp}.json`, toJson(head, rows), 'application/json');
    else if (fmt === 'md') downloadText(`connections-${stamp}.md`, toMarkdown(head, rows), 'text/markdown');
    else downloadXlsx(`connections-${stamp}.xlsx`, [
      { name: 'connections', head, rows },
      // 二百四十四批（H 批）：meta 页对位 es ResultTable 双页口径——文件自述来源可审计
      { name: 'meta', head: ['key', 'value'], rows: [
        ['导出时间', new Date().toISOString()],
        ['页面', '连接中心'],
        ['关键词', query.keyword ?? ''],
        ['只看命中行', searchActive && searchOnlyMatches ? '是' : '否'],
        ['行数', String(visibleSource.length)],
        ['可见列', head.join(',')],
      ] },
    ]);
  }, [query, searchActive, searchCols, searchGetText, searchOnlyMatches, visibleSource]);
  useEffect(() => {
    // 213 批审计#7：填充基准取**外层稳定容器**（antd 内部滚动节点会被 rc-table 重建，
    // 致 RO 失联、基准停在陈旧值——实测溢出 92px 操作列出视口）。
    // 2026-11-16 修复「横向多出一个滚动条宽」（1600：1452 vs 1437）：region.clientWidth
    // **含滚动条槽**（槽在内部 .ant-table-content 上），拿它当基准会让列宽合计比真正
    // 可用宽度多 15px；叠加 rc-table 的 `min-width:100%`（基数同样含槽）必定溢出。
    // 改取 content.clientWidth（已扣槽）为基准；CSS 同步把 table 的 min-width 压成 0。
    const container = tableRegionRef.current;
    if (!container) {
      return undefined;
    }
    const measure = () => {
      const scroller = container.querySelector<HTMLElement>('.ant-table-content');
      const w = scroller ? scroller.clientWidth : container.clientWidth;
      // 2.0.106 抖动断环（用户实报「特定窗口大小疯狂抖动」终审根因）：本 effect 与
      // 被量对象构成「量宽→setState→fill 列宽变→横向滚动条进出（±15px 槽）→RO 再
      // 触发→再量」的结构性反馈环——窗口宽度落在临界带时无限互驱。断环=16px 滞回
      // （一个滚动条槽以内视为噪声不更新）：滚动条进出引起的宽度摆动被滞回吸收，
      // 真实容器变化（面板收起/窗口拖拽）远超 16px 不受影响。scrollbar-gutter 只稳
      // 视觉槽位，RO 对 1px 也派发——滞回才是环的断点。
      setTableContentWidth((current) =>
        current === w || Math.abs(current - w) < 16 ? current : w);
    };
    measure();
    const observer = new ResizeObserver(measure);
    observer.observe(container);
    const scroller = container.querySelector<HTMLElement>('.ant-table-content');
    if (scroller) {
      observer.observe(scroller);
    }
    return () => observer.disconnect();
    // records.length 进依赖：数据 0→N 时滚动条才出现，需重测基准
  }, [records.length]);
  const handledTerminalJobRef = useRef<string | null>(null);
  // 服务端排序的 ref 镜像：fetcher 是 useCallback([]) 稳定引用，排序变化经
  // applyTableSort 先写 ref 再触发重载，fetcher 内读最新值。
  const tableSortRef = useRef<TableSortState | null>(null);
  // 2.0.33：挂载从 URL 恢复的排序同步进 ref——fetcher 读 ref 注入 sortBy/sortOrder，
  // state 只驱动表头指示；不同步会出现"表头显示已排序、数据实际未排序"的错位。
  tableSortRef.current = tableSort;
  // 验证完成事件置位，下一次列表刷新（applyList）统计失败行数后复位。
  const verifyFailureScanPendingRef = useRef(false);
  // snapshotVersion 的 ref 镜像：startLongJob 与终态 effect 的 then 闭包需要读最新值，
  // 又不值得为它们挂上 state 依赖。applyList 是唯一写入点。
  const snapshotVersionRef = useRef('');
  // B2: VERIFY 启动时的快照版本，完成刷新后与之对比，判断是否发生了快照轮换。
  const verifyStartSnapshotRef = useRef('');

  // URL 预填页码（pageFromParams 不传 maxPage 不 clamp）：挂载时采用，越界页码由加载后的
  // 回退兑底（数据缩水/手改 URL 时回第 1 页重载）。
  const [initialPageFromUrl] = useState(() => pageFromParams(
    new URLSearchParams(window.location.search),
  ));

  // 服务端分页 fetcher（Task 10 根因的架构级规避）：query/page/pageSize 由 hook 传入，
  // 排序经 tableSortRef 读最新值——fetcher 因此可保持稳定引用（不随排序/筛选状态重建）。
  const connectionPageFetcher = useCallback(async (
    nextQuery: InfrastructureConnectionQuery,
    page: number,
    size: number,
    signal: AbortSignal,
  ): Promise<InfrastructureConnectionListVO> => {
    const sort = tableSortRef.current;
    try {
      return await fetchConnectionsPage({
        ...nextQuery,
        pageNum: page,
        pageSize: size,
        sortBy: sort?.field,
        sortOrder: sort?.order === 'ascend' ? 'asc' : 'desc',
        // 2026-11-23：翻页不重复携带全量选项值域；首屏/筛选变更（page=1）才要。
        includeOptions: page === 1,
      }, signal);
    } catch (error) {
      if (signal.aborted) {
        // 被新请求顶替（hook 内 abort 前序）：以哨兵终结，页面静默让位。
        throw new CancelledListLoad();
      }
      throw error;
    }
  }, []);

  const {
    pageNum, pageSize, total, load, goPage, changePageSize,
  } = useServerPagination<InfrastructureConnectionQuery>(readInitialPageSize(), connectionPageFetcher);

  // 即时重载路径（翻页/换页长/排序）需要读「排队中的最新值」——setState 排队后 ref 未同步，
  // 显式传参调用 loadConnections；ref 镜像供 effect/防抖路径的无参调用使用。
  const queryRef = useRef(query);
  queryRef.current = query;
  const pageNumRef = useRef(pageNum);
  pageNumRef.current = pageNum;
  const pageSizeRef = useRef(pageSize);
  pageSizeRef.current = pageSize;

  const secretActionsDependencies = useMemo<SecretActionsFactoryDependencies>(
    () => ({
        revealSecret: revealInfrastructureSecret,
        copySecret: copyInfrastructureSecret,
        // 凭据复制是产线事故场景（HTTP 非安全上下文 iframe）最先失败的复制：
        // 失败时打开手动复制兜底抽屉并如实返回 false，由 feature 走 warning 分支；
        // 216 批：copied-unverified（乐观尝试成功但不可全信）同样算成功，不走 warning
        writeClipboard: async (value: string) => {
          const outcome = await copyWithManualFallback(value, '连接信息');
          return outcome !== 'manual';
        },
        updateRevealed: setRevealed,
        // 2026-11-19 R36：呈现载体从页面注入的 messageApi 换成 notify 单源
        // （secretActions 模块保留依赖注入设计——K1 裁定，只动注入方）。文案不变，
        // 语义 tone；error 无对应档，落最近警示档 warning（R23a 先例）。
        showError: (value, context) => {
          notify(value, { tone: 'warning' });
          // 记忆性：失败原因原位持久显示（toast 转瞬即逝用户无从归因）——
          // context.field 命中「临时显示」槽位；换连接/成功揭示时清除
          if (context?.field) {
            setSecretFailureByField((current) => ({ ...current, [context.field as string]: value }));
          }
        },
        showSuccess: (value) => {
          notify(value, { tone: 'success' });
        },
        showWarning: (value) => {
          notify(value, { tone: 'warning' });
        },
        now: Date.now,
        scheduleTimer: (callback, delay) => window.setTimeout(callback, delay),
        cancelTimer: (handle) => window.clearTimeout(handle as number),
        canReveal,
        canCopy,
        isSnapshotExpired: () => (
          !cacheExpiresAtRef.current || isSecretExpired(cacheExpiresAtRef.current)
        ),
        isSecretExpired,
        remainingSeconds,
      }
    ),
    // 依赖均为稳定引用（2026-11-19 R36 后不再有 messageApi——notify 是模块级
    // 函数，天然稳定；canReveal/canCopy/remainingSeconds 是模块导入，setState
    // 引用恒定），此 useMemo 因此只在挂载时求值一次，白屏事故链不复存在。
    // 2026-11-19 R52：canReveal/canCopy/isSecretExpired/remainingSeconds 是模块级
    // 导入（组件外值，引用恒不变、变了也不触发渲染），exhaustive-deps 判定其
    // 为无效依赖——从数组移除；剩余两项 setState 引用恒定，memo 仍只在挂载求值一次。
    [
      setRevealed,
      setSecretFailureByField,
    ],
  );
  const { actions: secretActions, mount: mountSecretActions, unmount: unmountSecretActions } =
    useConnectionSecretActions({
      dependencies: secretActionsDependencies,
      updateRevealed: setRevealed,
    });

  useEffect(() => {
    mountedRef.current = true;
    mountSecretActions();
    return () => {
      mountedRef.current = false;
      historyRequestRef.current += 1;
      unmountSecretActions();
    };
  }, [mountSecretActions, unmountSecretActions]);

  const clearVerificationHistory = useCallback(() => {
    historyRequestRef.current += 1;
    setVerificationHistory(null);
    setHistoryLoading(false);
    setHistoryLoadFailed(false);
  }, []);

  const loadVerificationHistory = useCallback(async (connectionId: string) => {
    const requestId = ++historyRequestRef.current;
    setVerificationHistory(null);
    // historyExpanded 不随换连接复位（2026-11-22 波14 W-A5）：展开态已落偏好键，
    // 是用户的工作习惯（同 diffSplit/editDiffExpanded 判例——偏好跨会话成立），
    // 换连接重置会把「常开不限高」的用户每条连接都按一遍。
    setHistoryLoadFailed(false);
    setHistoryLoading(true);
    try {
      const result = await getInfrastructureVerificationHistory(connectionId);
      if (mountedRef.current && requestId === historyRequestRef.current) {
        setVerificationHistory(result);
      }
    } catch {
      if (mountedRef.current && requestId === historyRequestRef.current) {
        setHistoryLoadFailed(true);
      }
    } finally {
      if (mountedRef.current && requestId === historyRequestRef.current) {
        setHistoryLoading(false);
      }
    }
  }, []);

  const applyList = useCallback((result: InfrastructureConnectionListVO) => {
    const nextSnapshotVersion = result.snapshotVersion || '';
    const previousSelection = selectionRef.current;
    cacheExpiresAtRef.current = result.cacheExpiresAt;
    setRecords(result.records);
    if (result.options) {
      setOptions(result.options);
    }
    setCacheExpiresAt(result.cacheExpiresAt);
    setSnapshotExpired(isSecretExpired(result.cacheExpiresAt));
    setFromCache(result.fromCache);
    setWarnings(result.warnings);
    setSnapshotVersion(nextSnapshotVersion);
    snapshotVersionRef.current = nextSnapshotVersion;
    setLastSuccessfulRefreshAt(result.lastSuccessfulRefreshAt || '');
    setSourceStatuses(result.sourceStatuses || []);
    setListLoadFailed(false);
    setListLoadErrorReason(null);
    dispatchSelection({ type: 'SNAPSHOT_CHANGED', snapshotVersion: nextSnapshotVersion });
    // The reason text already existed for this case; it had simply never been shown.
    if (frozenSelectionDroppedBySnapshot(previousSelection, nextSnapshotVersion)) {
      notify(
        `${connectionReasonText('SNAPSHOT_CHANGED')}（已冻结的 ${selectedConnectionCount(previousSelection)} 条已清空）`,
        { tone: 'warning' },
      );
    }
    // 只读验证完成后的这一次刷新顺带统计失败行数，供面板「查看失败」使用。
    if (verifyFailureScanPendingRef.current) {
      verifyFailureScanPendingRef.current = false;
      setLastRunFailedCount(result.records.filter((record) => (
        VERIFICATION_FAILED_CONNECTIVITY_STATUSES.includes(record.connectivityStatus)
      )).length);
    }
  }, []);

  useEffect(() => {
    preflightOpenRef.current = preflightOpen;
  }, [preflightOpen]);

  const discardPreflightOnSnapshotExpiry = useCallback(() => {
    // The TTL used to tear down the export preflight in silence: the modal simply closed
    // and the finished preflight, template picks and provider strategy were gone. Only say
    // it when the user actually had it open, so arriving on an expired snapshot stays quiet.
    if (preflightOpenRef.current) {
      notify('连接快照已过期，导出预检已关闭；请刷新来源后重新预检', { tone: 'warning' });
    }
    setPreflightOpen(false);
    setPreflight(null);
  }, []);

  // 行内秘密动作的闸门（快照新鲜度 / 全局互斥 / 只清自己的键）下沉到 useConnectionSecretGate。
  //
  // ⚠ 入参必须是稳定引用（2026-11-14 白屏教训仍有效）：hook 内部的 useCallback 依赖
  // 这里的 notify → 不稳定引用会让 revealSecret / copySecret 每帧重建 → antd Table
  // 无限 setState（React #185 白屏）。2026-11-19 R36：实现改走 notify 单源（模块级
  // 函数），useCallback([]) 从此是真的空依赖——不再需要 messageApiRef 镜像兜着。
  const notifySecretGate = useCallback((text: string) => notify(text, { tone: 'warning' }), []);
  const secretGate = useConnectionSecretGate({
    snapshotExpired,
    notify: notifySecretGate,
    actions: secretActions,
  });
  const { secretActionKey, revealSecret, copySecret } = secretGate;
  const clearSecretActionKey = secretGate.clearSecretActionKey;
  // 列渲染闭包读 ref 而非闭包捕获 state——secretActionKey 留在列渲染依赖里会让
  // 每次在途状态变化重算全部列定义（实测表格整片重渲染）。ref 镜像保持同一份值。
  const secretActionKeyRef = useRef<string | null>(null);
  secretActionKeyRef.current = secretActionKey;

  // 快照过期的单一判定点：进入即判 + 定时器到期 + 不重复置位，四步清理写一遍。
  // 此前这一段写了两遍（进入时 / 定时器触发时），一字不差——漏改一处就会变成
  // 「刚进页面过期是好的，挂着挂着过期就漏了」这种最难查的不对称 bug。
  const handleSnapshotExpired = useCallback(() => {
    setSnapshotExpired(true);
    clearSecretActionKey();
    secretActions.invalidateForSnapshotExpiry();
    discardPreflightOnSnapshotExpiry();
  }, [clearSecretActionKey, discardPreflightOnSnapshotExpiry, secretActions]);
  useConnectionSnapshotExpiry({
    cacheExpiresAt,
    onExpired: handleSnapshotExpired,
    active: true,
  });

  // 未过期 ⇒ 非过期态（原实现写在未过期分支里的复位，语义不变）。
  useEffect(() => {
    if (cacheExpiresAt && !isSecretExpired(cacheExpiresAt)) {
      setSnapshotExpired(false);
    }
  }, [cacheExpiresAt]);

  // 服务端分页列表加载：无参调用读 ref 镜像（effect/防抖路径）；翻页/换页长/排序等
  // 即时路径显式传参（setState 排队后 ref 尚未同步）。排序由 fetcher 内 tableSortRef 注入。
  const loadConnections = useCallback(async (
    nextQuery?: InfrastructureConnectionQuery,
    page?: number,
    size?: number,
  ) => {
    const effectiveQuery = nextQuery ?? queryRef.current;
    const effectivePage = page ?? pageNumRef.current;
    const effectiveSize = size ?? pageSizeRef.current;
    clearSecretActionKey();
    secretActions.invalidateForReload();
    setLoading(true);
    try {
      // hook 的 load 泛型只承诺 { total }，运行时返回完整 VO——fetcher 由本页注入。
      const result = await load(effectiveQuery, effectivePage, effectiveSize) as InfrastructureConnectionListVO;
      const maxPage = Math.max(1, Math.ceil(result.total / Math.max(1, effectiveSize)));
      if (effectivePage > maxPage) {
        // URL 页码越界（数据缩水/手改 URL）：回第 1 页重载，避免停留在空页。
        goPage(1);
        void loadConnections(effectiveQuery, 1, effectiveSize);
        return;
      }
      applyList(result);
      setFacets(result.facets || null);
      setScopeSummary(result.scopeSummary);
      setListLoadedOnce(true);
      setLoading(false);
      // 翻页（显式页码 > 1）加载完成后把表格区带回视野——独立分页器在页面底部，
      // 长表格翻页后不滚动会让用户误以为没反应。
      if (page !== undefined && page > 1) {
        requestAnimationFrame(() => {
          tableRegionRef.current?.scrollIntoView({ block: 'start' });
        });
      }
    } catch (error) {
      // 被新请求顶替（hook 内 abort 前序）：静默让位，loading 保持——新请求仍在途。
      if (error instanceof CancelledListLoad) {
        return;
      }
      if (mountedRef.current) {
        setListLoadFailed(true);
        // 2026-11-18：带上具体原因（域码/HTTP 码/网络错误），否则用户只能反复重试
        setListLoadErrorReason(requestFailureReason(error));
        notify(`连接列表加载失败（${requestFailureReason(error)}）`, { tone: 'warning' });
      }
      setLoading(false);
    }
  }, [applyList, clearSecretActionKey, goPage, load, secretActions]);

  useEffect(() => {
    if (
      !progress.jobId
      || !['COMPLETED', 'PARTIAL', 'FAILED', 'CANCELLED'].includes(progress.status)
      || handledTerminalJobRef.current === progress.jobId
    ) {
      return;
    }
    handledTerminalJobRef.current = progress.jobId;
    secretActions.invalidateForReload();
    if (progress.status === 'COMPLETED') {
      notify(progress.action === 'VERIFY' ? '只读验证完成' : '来源刷新完成', { tone: 'success' });
      if (progress.action === 'VERIFY') {
        // 列表刷新完成后由 applyList 统计当前筛选内的失败行数。
        verifyFailureScanPendingRef.current = true;
        // B2: 刷新完成后对比快照版本——验证期间若发生快照轮换，
        // 后端已把验证结论继承进新快照，这里只做知情提示。
        void loadConnections().then(() => {
          const notice = snapshotRotationNotice(
            verifyStartSnapshotRef.current,
            snapshotVersionRef.current,
          );
          if (notice) {
            notify(notice);
          }
          verifyStartSnapshotRef.current = '';
        });
        return;
      }
      void loadConnections();
      return;
    }
    if (progress.status === 'CANCELLED') {
      notify('任务已取消，正在刷新为最新快照', { tone: 'warning' });
      void loadConnections();
      return;
    }
    if (progress.status === 'PARTIAL') {
      notify(
        connectionReasonText(progress.reasonCode) || '任务部分完成，失败明细见来源健康',
        { tone: 'warning' },
      );
      void loadConnections();
      return;
    }
    notify(connectionReasonText(progress.reasonCode) || '任务执行失败', { tone: 'warning' });
    void loadConnections();
  }, [loadConnections, progress, secretActions]);

  useEffect(() => {
    // 2.0.39 的 300ms 防抖税已由 SearchBox 内建防抖接管（组件合并连续击键后才回调
    // onDebouncedChange）——effect 再叠 300ms 变成 600ms 双税（资源页只吃一层），删除
    void loadConnections();
  }, [loadConnections, query]);

  // URL 预填页码（>1）：挂载时直接采用——加载 effect 声明在本 effect 之前且无 keyword
  // 时走立即分支，此刻 pageNumRef 还是 1（请求落到第 1 页，goPage 只改 state 不触发重载，
  // 分页器显示第 N 页、数据是第 1 页）。这里显式按 URL 页码重载一次
  useEffect(() => {
    if (initialPageFromUrl > 1) {
      goPage(initialPageFromUrl);
      void loadConnections(queryRef.current, initialPageFromUrl, pageSizeRef.current);
    }
  }, [initialPageFromUrl, goPage, loadConnections]);

  /* KeepAlive 二次进入 URL 重读（2026-11-20）：上方挂载懒初始化（initialUrlQuery 的
     parseConnectionUrlQuery）只消费首挂载那一次，切 tab 后页面常驻不重挂——资源中心
     「在此处找连接」/「查找连接」再跳进来时筛选全丢。这里监听 hashchange 重读，应用链
     复用 replaceQuery（与 chips 行/「+ 加条件」同一台状态机）：清抽屉/清选中/重置页码/
     回写 URL 全部白拿，from 剥离口径与挂载路径一致。防自覆盖依赖「replaceQuery 回写走
     replaceState 不派发事件」（reactRouterShim 包装同样不派发），机制注记见
     usePageUrlParamSync.ts。声明在下方 replaceQuery 之前：其依赖数组要引用
     refreshConsumed（渲染期立即求值，先声明才不触发 TDZ）；apply 体内引用
     replaceQuery 是回调惰性求值，不受声明顺序影响。 */
  const refreshConsumed = usePageUrlParamSync({
    keys: CONNECTION_URL_KEYS,
    routeHash: '#/connections',
    apply: (params) => {
      const { from: _from, ...filters } = parseConnectionUrlQuery(params.toString());
      replaceQuery(filters);
    },
  });

  const replaceQuery = useCallback((nextQuery: InfrastructureConnectionQuery) => {
    secretActions.invalidateForFilterChange();
    clearVerificationHistory();
    setDrawerOpen(false);
    setSelected(null);
    // 筛选变化必须重置页码：goPage(1) 同步清掉 URL 的 page 参数，随后
    // buildConnectionUrlQuery 覆盖整个 URL，page 不会复活。
    goPage(1);
    // 立即进入加载态，让 300ms 防抖窗口内的等待有反馈；实际请求由上面防抖后的 query 副作用触发
    setLoading(true);
    setQuery(nextQuery);
    // 回写 URL（replace 不产生历史条目），让刷新/分享/跨页返回时筛选不丢。
    // 2.0.19：页长参数不随筛选重建丢失（withPageSizeParam 补回）。
    // Plan2-C2：URL 回写走筛选状态机的 chips 路径（searchOfChips∘chipsOfQuery），
    // 与 chips 行/「+ 加条件」操作的是同一台状态机——三方同构在这里兑现。
    const search = withPageSizeParam(
      searchOfChips(chipsOfQuery(nextQuery)),
      pageSizeRef.current,
    );
    // c-sort/c-order 由 applyTableSort 单独回写——筛选 replaceState 不得把它们从 URL
    // 抹掉（否则"排序后再改任一筛选"，刷新后排序静默丢失、表头熄灭）
    const merged = new URLSearchParams(search);
    const current = new URLSearchParams(window.location.search);
    for (const key of ['c-sort', 'c-order'] as const) {
      const value = current.get(key);
      if (value && !merged.has(key)) {
        merged.set(key, value);
      }
    }
    const nextUrl = `${merged.toString() ? `${window.location.pathname}?${merged.toString()}` : window.location.pathname}`;
    window.history.replaceState(null, '', nextUrl);
    // consumed 对齐（P1）：本回写走 replaceState 不派发事件，usePageUrlParamSync 感知
    // 不到筛选已变——回写单口末尾显式对齐，否则用户页内改筛选后，他页跳回携带与挂载时
    // 相同的参数会被同值守卫静默吞掉。幂等：快照相同无副作用。
    refreshConsumed();
  }, [clearVerificationHistory, goPage, secretActions, refreshConsumed]);

  const updateArrayFilter = useCallback((
    field: ConnectionArrayFilterField,
    values: string[],
  ) => {
    replaceQuery({
      ...query,
      [field]: values.length ? values : undefined,
    } as InfrastructureConnectionQuery);
  }, [query, replaceQuery]);

  // Plan2-C2：filter chips 行——chipsOfQuery 派生展示，摘除/落定都汇入 replaceQuery 单口。
  const filterChips = useMemo<FilterChipItem[]>(
    () => filterChipItemsOf(query),
    [query],
  );
  const [suggestRaw, setSuggestRaw] = useState<InfrastructureSuggestVO[]>([]);
  const [suggestKeyword, setSuggestKeyword] = useState('');
  // 200ms 轻防抖：suggest-facets 是快照物化表上的 LIKE，无需逐键打后端
  useEffect(() => {
    const keyword = suggestKeyword.trim();
    if (!keyword) {
      setSuggestRaw([]);
      return undefined;
    }
    let stale = false;
    const timer = window.setTimeout(() => {
      suggestConnectionFacets(keyword, 8)
        .then((list) => {
          if (!stale) setSuggestRaw(list || []);
        })
        .catch(() => {
          if (!stale) setSuggestRaw([]);
        });
    }, 200);
    return () => {
      stale = true;
      window.clearTimeout(timer);
    };
  }, [suggestKeyword]);
  const suggestOptions = useMemo<SuggestMenuItem[]>(
    () => suggestMenuItems(suggestRaw, query),
    [suggestRaw, query],
  );
  const removeChip = useCallback((chip: FilterChipItem) => {
    // 快速连删两枚 chip：chips 行有 180ms 离场动画延迟落库，闭包里的 query 已过期
    // （第二枚基于旧 query 反推会把第一枚"复活"）——落库必须读 ref 里的最新 query
    replaceQuery(removeFilterChip(queryRef.current, chip));
  }, [replaceQuery]);
  const toggleSuggest = useCallback((item: SuggestMenuItem) => {
    setSuggestKeyword('');
    replaceQuery(toggleFilterChip(query, item.field, item.value));
  }, [query, replaceQuery]);

  // Plan2-C3：命令面板。⌘K/Ctrl+K 原生监听（iframe 内门户若抢走快捷键，
  // 工具栏按钮是常备入口）；筛选流/常用命令全部落回 replaceQuery 单口。
  // 2026-09-04 记忆性审计#1：KeepAlive 下两页 handler 常驻，hidden 页必须让出
  // 快捷键，否则 Ctrl+K 两页 paletteOpen 同翻转、隐藏页面板叠在当前页上
  const [paletteOpen, setPaletteOpen] = useState(false);
  useEffect(() => {
    const onKeyDown = (event: KeyboardEvent) => {
      if ((event.metaKey || event.ctrlKey) && (event.key === 'k' || event.key === 'K')) {
        const root = document.querySelector('.infrastructure-connections-page');
        if (root?.closest('.infra-keepalive-page')?.hasAttribute('hidden')) {
          return;
        }
        event.preventDefault();
        setPaletteOpen((open) => !open);
      }
      /* 二百三十八批 I3：Ctrl+F 唤起结果内查找（hidden 页让出，同 Ctrl+K 守卫） */
      if ((event.metaKey || event.ctrlKey) && (event.key === 'f' || event.key === 'F')) {
        const root = document.querySelector('.infrastructure-connections-page');
        if (root?.closest('.infra-keepalive-page')?.hasAttribute('hidden')) {
          return;
        }
        event.preventDefault();
        setSearchOpen(true);
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, []);
  const runPaletteCommand = useCallback((command: PaletteCommand) => {
    if (command.kind === 'filter-health') {
      replaceQuery({ ...query, healthStates: ['DEGRADED', 'BLOCKED'] } as InfrastructureConnectionQuery);
      return;
    }
    if (command.kind === 'clear-filters') {
      replaceQuery({} as InfrastructureConnectionQuery);
      return;
    }
    // 二百四十四批（质感 #2）：表格域命令——导出族/只看命中行/自动刷新
    if (command.kind.startsWith('cp-export-')) {
      exportTable(command.kind.slice('cp-export-'.length) as 'csv' | 'json' | 'md' | 'xlsx');
      return;
    }
    if (command.kind === 'cp-toggle-only-matches') {
      setSearchOnlyMatches((v) => !v);
      return;
    }
    if (command.kind === 'cp-auto-refresh-30') {
      setAutoRefreshSec((v) => (v === 30 ? 0 : 30));
      return;
    }
    if (command.kind === 'cp-auto-refresh-off') {
      setAutoRefreshSec(0);
    }
  }, [exportTable, query, replaceQuery]);
  const openPaletteItem = useCallback((item: PaletteResultItem) => {
    // objectType = 后端 V11 snake 契约（CONNECTION/PLATFORM_LINK）。
    // 「打开连接（按名称检索）」= 同页动作：navigate 同页只改 search、组件不重挂载
    // （initialUrlQuery 懒初始化不会重读 URL）——URL 变了筛选纹丝不动，按钮形同虚设。
    // 直接走页面 replaceQuery 单口，筛选真实生效且 URL 照常回写。
    // 记忆性审计#9：保留其余筛选维度（keyword 覆盖式合并）——最近项点击把手头
    // 多维筛选一把清掉是破坏用户劳动成果
    if (item.objectType === 'CONNECTION') {
      replaceQuery({ ...query, keyword: item.title } as InfrastructureConnectionQuery);
      return;
    }
    // Plan2-D3：平台链接并入面板可跳转（shim 映射 /infrastructure/platform-links → #/platform-links）。
    // 2026-11-21 波10 R188 入线成环：裸跳改带 env 深链——条目自带的 environment（统一
    // 搜索回传的平台链接登记原值）经 buildPlatformLinksUrl 落成 ?env= 筛选，接收端
    // PlatformLinksPage 懒初始化 + usePageUrlParamSync 已接线；无环境条目降级裸路径。
    if (item.objectType === 'PLATFORM_LINK') {
      navigate(buildPlatformLinksUrl(item.environment));
    }
    // 2026-11-21 板块信息打通·CONFIG 分区：二级动作 open-config-center 经面板 else
    // 分支落到这里——cc-kw 深链跳服务配置页（接收端首挂载读 location.search 初始化
    // 检索词）。已核实 cc-mode 唯一合法值是 xns（跨命名空间档），「按内容检索」是
    // 配置中心页内会话态、刻意不上 URL（其页内注释明言内容模式不写 cc-kw/cc-mode）
    // ——故只带 cc-kw 坐标检索，不带 cc-mode。
    // 2026-11-22 波14 W-A5 收口：此前手拼 `${CONFIG_CENTER_PATH}?cc-kw=…`——路径/
    // 编码口径绕开 buildConfigCenterUrl 单源、无 from 返回条、不走 postMessage 双轨
    // （IAB 嵌入下 iframe shim 跳转 query 会丢）。照行菜单版（connectionColumnRenderers
    // 「查看配置文件」）同构：单源构造器 + from=连接中心（CONNECTION_TO_CONFIG_FROM
    // 常量复用，同页两入口一来源）+ postCrossModuleNavToHost 双轨 + navigate 兜底。
    if (item.objectType === 'CONFIG') {
      const url = buildConfigCenterUrl({ keyword: item.title.trim(), from: CONNECTION_TO_CONFIG_FROM });
      postCrossModuleNavToHost(url);
      navigate(url);
    }
    // 2026-11-21 波9 W-F3 RESOURCE 死键修复：面板 RESOURCE 分组的二级动作
    // 「打开资源定位抽屉」（open-resource-detail）非深链键也不走 onOpenResources
    // （那是 CONNECTION 二级动作 open-resources 的出口，已由 ConnectionCommandPalette
    // 接线），经 CommandPalette 的 else 分支落回本 onOpenItem——此前这里没有
    // RESOURCE 分支，点开是 no-op（面板关了、什么都没发生）。本页没有资源详情
    // 抽屉（openConnectionInResourceLocator 是整页跳转的同族先例），如实走页面
    // 跳转：复用 buildConnectionToResourceUrl 既有构造器（keyword→q 参数，接收端
    // parseLocatorQuery 认），title 即资源名必中；空名降级裸路径（跳全量列表）。
    // 跳转形态与本页另两处「连接→资源页」出口（openConnectionInResourceLocator、
    // ConnectionCommandPalette.onOpenResources）一致：纯 shim navigate。
    if (item.objectType === 'RESOURCE') {
      navigate(buildConnectionToResourceUrl({ keyword: item.title.trim() }));
    }
  }, [navigate, query, replaceQuery]);

  // Plan2-C4：常用视图——加载/应用/保存/删除四段编排搬进 useConnectionSavedViews。
  // 它只从本页拿两样东西：当前 query 与 replaceQuery（筛选单一入口），其余自管；
  // 「原始 urlFragment 缓存」「失败必须回响」「空名不可存」三条语义随之搬走。
  // 2026-11-19 R36：反馈实现收口 notify——模块级常量（notify 引用恒定），hook 的
  // useCallback 依赖它也不会每帧重建；error 落 warning 档（tone 无 error，R23a 先例）。
  const savedViewFeedback = useMemo<SavedViewsFeedback>(() => ({
    success: (text) => notify(text, { tone: 'success' }),
    error: (text) => notify(text, { tone: 'warning' }),
  }), []);
  const {
    savedViews,
    savedViewName,
    setSavedViewName,
    savingView,
    savedViewsLoading,
    savedViewsFailed,
    reloadSavedViews,
    applySavedView,
    removeSavedView,
    confirmSaveView,
  } = useConnectionSavedViews({ query, replaceQuery, feedback: savedViewFeedback });

  const applyKeyword = useCallback((value: string) => {
    const normalized = value.trim();
    replaceQuery({ ...query, keyword: normalized || undefined });
  }, [query, replaceQuery]);

  // 服务端排序：列头 sorter 触发——写 ref（fetcher 读最新值）→ 状态同步 → 回第 1 页重载。
  const applyTableSort = useCallback((
    columnKey: string | undefined,
    order: 'ascend' | 'descend' | undefined,
  ) => {
    const field = columnKey ? CONNECTION_SORT_FIELD_BY_COLUMN_KEY[columnKey] : undefined;
    // 2026-11-26 统一排序语义（tableKit）：首点方向按列类型——文本升序；
    // 时间/数值降序（先看最近验证/最慢），与资源/MCP 审计同一份判据。
    let resolved = order;
    if (field && order && tableSortRef.current?.field !== field) {
      const first = firstSortDirection(TABLE_SORT_KIND[field]);
      resolved = first === 'desc' ? 'descend' : 'ascend';
    }
    tableSortRef.current = field && resolved
      ? { field, order: resolved === 'ascend' ? 'ascend' : 'descend' }
      : null;
    setTableSort(tableSortRef.current);
    // 排序落 URL：与筛选/页码同一持久化纪律（刷新/切页签回来顺序不跳变）
    const sortParams = new URLSearchParams(window.location.search);
    if (tableSortRef.current) {
      sortParams.set('c-sort', tableSortRef.current.field);
      sortParams.set('c-order', tableSortRef.current.order);
    } else {
      sortParams.delete('c-sort');
      sortParams.delete('c-order');
    }
    const sortQs = sortParams.toString();
    window.history.replaceState(null, '', sortQs ? `${window.location.pathname}?${sortQs}` : window.location.pathname);
    goPage(1);
    void loadConnections(queryRef.current, 1, pageSizeRef.current);
  }, [goPage, loadConnections]);

  // W3 规格D6：密度与列可见性偏好——写 state + localStorage（hidden 列名数组 + density
  // + widths 列宽拖拽记忆 2026-09-06）。
  const applyTablePrefs = useCallback((next: TablePrefs) => {
    setTablePrefs(next);
    window.localStorage.setItem(TABLE_PREFS_STORAGE_KEY, JSON.stringify({
      hidden: next.columns.filter((column) => !column.visible).map((column) => column.key),
      density: next.density,
      widths: next.widths,
      // 二百四十四批（E 批）：列序/前 N 列冻结偏好
      order: next.order,
      freezeN: next.freezeN,
    }));
  }, []);

  // 2026-11-19 CMP R6-UI（ES 法则 7 的救急出口）：应用列布局 preset——readPreset 读
  // 快照 → applyPreset 对列注册表 DEFAULT_COLUMNS 做失效列过滤/宽序冻归一（防陈旧
  // 快照把死列写回偏好）→ 结果灌进既有 applyTablePrefs 单口（state + tablePrefs.v2
  // 落盘）。preset 自身不设第二条落盘通道——救急出口出来的东西走同一条正门。
  const applyColumnPreset = useCallback((name: string) => {
    const snapshot = readPreset(name);
    if (!snapshot) {
      return; // 名册里有名但条目已损坏/被清：静默不动（loadPresets 本就不该再渲染它）
    }
    applyTablePrefs(applyPreset(snapshot, DEFAULT_COLUMNS));
    // 2026-11-19 R37：应用布局此前零反馈——菜单不关、表格列突变，用户无从确认
    // 「点的那版真的上去了」。成功后 notify 一声（带名字，可对上点的哪条）；
    // 反馈放在页面注入的回调里（ConnectionListControls 是哑组件，不接 notify 语义）。
    notify(`已应用布局 ${name}`, { tone: 'success' });
  }, [applyTablePrefs]);

  const applyTableDensity = useCallback((density: Density) => {
    applyTablePrefs({ ...tablePrefs, density });
  }, [applyTablePrefs, tablePrefs]);

  // 列宽恢复默认（2026-09-06）：只清 widths 载荷（回注册表默认宽），保留列显隐/密度
  // ——「重置列」是全量回默认，二者语义分开；widths 为空时按钮不渲染（无东西可恢复）。
  const resetColumnWidths = useCallback(() => {
    applyTablePrefs({ ...tablePrefs, widths: undefined });
  }, [applyTablePrefs, tablePrefs]);

  // 列宽拖拽记忆（2026-09-06）：拖拽跟随由表头 mousedown 驱动（右缘热区判定，
  // 防 sorter 列点击误触）。实时跟随走直改 colgroup col 宽（零 React 重渲），
  // 松手才写 state+storage——拖拽过程不落盘。

  const applyColumnWidths = useCallback((widths: Record<string, number>) => {
    const next = { ...tablePrefs.widths };
    Object.entries(widths).forEach(([key, px]) => {
      next[key] = Math.min(1200, Math.max(40, Math.round(px)));
    });
    applyTablePrefs({ ...tablePrefs, widths: next });
  }, [applyTablePrefs, tablePrefs]);

  /** 单列设定（列菜单加宽/恢复）也走右侧让位：从当前表头实测宽快照计算，一次提交。 */
  const applyColumnWidth = useCallback((key: string, px: number) => {
    const scope = document.querySelector('.infrastructure-connections-page');
    const ths = Array.from(
      scope?.querySelectorAll<HTMLTableCellElement>('.ant-table-thead th[data-resizable]') ?? [],
    );
    const columns = ths.map((cell) => ({
      key: cell.getAttribute('data-resizable') ?? '',
      width: Math.round(cell.getBoundingClientRect().width),
      min: 40,
      max: 1200,
    }));
    const index = columns.findIndex((column) => column.key === key);
    if (index < 0) {
      applyColumnWidths({ [key]: px });
      return;
    }
    const next = yieldResizeWidths(columns, index, px);
    const widths: Record<string, number> = {};
    next.forEach((column) => { widths[column.key] = column.width; });
    applyColumnWidths(widths);
  }, [applyColumnWidths]);

  /** 提交一批列宽（右侧让位后的本列+右邻一起并入偏好；40..1200 同旧界）。 */
  /** 键盘/双击复位只在「偏好空间」让位：渲染宽含宽屏填充，写回 DOM 宽会被填充
      二次叠加（实测 ArrowRight +8 变成 +32）。 */
  const applyColumnPreference = useCallback((key: string, px: number) => {
    const scope = document.querySelector('.infrastructure-connections-page');
    const keys: string[] = [];
    scope?.querySelectorAll<HTMLTableCellElement>('.ant-table-thead th[data-resizable]').forEach((cell) => {
      const k = cell.getAttribute('data-resizable');
      if (k && !keys.includes(k)) keys.push(k);
    });
    const defaults = new Map(tablePrefs.columns.map((def) => [def.key, def]));
    const columns = keys.map((k) => {
      const def = defaults.get(k) ?? { key: k, width: 120 };
      return { key: k, width: widthOf(def, tablePrefs.widths), min: 40, max: 1200 };
    });
    const index = keys.indexOf(key);
    const next = index >= 0 ? yieldResizeWidths(columns, index, px) : [{ key, width: px }];
    const merged = { ...tablePrefs.widths };
    next.forEach((column) => {
      merged[column.key] = Math.min(1200, Math.max(40, Math.round(column.width)));
    });
    applyTablePrefs({ ...tablePrefs, widths: merged });
  }, [applyTablePrefs, tablePrefs]);

  const startColumnResize = useCallback((
    event: React.MouseEvent<HTMLElement>,
    key: string,
    baseWidth: number,
  ) => {
    // 2026-11-27 统一「右侧让位」拖拽：用户实报向右拖却压左侧（1fr 数据列被压扁）。
    // 拖拽期按 yieldResizeWidths 同步目标+右邻列宽，松手一次提交宽度 map。
    beginTableColumnResize({ event, key, baseWidth, onCommit: applyColumnWidths });
  }, [applyColumnWidths]);

  const toggleColumnVisibility = useCallback((visibleKeys: string[]) => {
    const visible = new Set(visibleKeys);
    applyTablePrefs({
      density: tablePrefs.density,
      columns: DEFAULT_COLUMNS.map((column) => ({
        ...column,
        // 冻结列（环境/连接名）不可隐藏：sticky 定位依赖列存在，也是行身份的最小集。
        visible: column.fixed === 'left' ? true : visible.has(column.key),
      })),
    });
  }, [applyTablePrefs, tablePrefs.density]);

  const resetTablePrefs = useCallback(() => {
    applyTablePrefs(mergeColumnPrefs(null));
  }, [applyTablePrefs]);

  const visibleColumnKeys = useMemo(
    () => visibleColumns(tablePrefs).map((column) => column.key),
    [tablePrefs],
  );
  /* 二百四十四批（E 批）：列头右键菜单——列管理组（复制列名/隐藏/置首/移位/冻结）。
     列序走 prefs.order（reorderArr 消费），冻结走 freezeN（连接名列恒冻结=行身份）。 */
  const [colMenu, setColMenu] = useState<{ x: number; y: number; colKey: string } | null>(null);
  const moveColumnOrder = useCallback((key: string, mode: 'first' | 'prev' | 'next') => {
    const ordered = applyColumnOrder(tablePrefs.columns, tablePrefs.order).map((c) => c.key);
    const idx = ordered.indexOf(key);
    if (idx < 0) return;
    const target = mode === 'first' ? ordered.find((k) => k !== key)
      : mode === 'prev' ? ordered[idx - 1]
        : ordered[idx + 1];
    if (!target) return; // 已在边界
    const place = mode === 'next' ? 'after' as const : 'before' as const;
    const next = reorderArr(ordered, key, target, place);
    if (next === ordered) return;
    applyTablePrefs({ ...tablePrefs, order: next });
  }, [applyTablePrefs, tablePrefs]);
  const setFreezeN = useCallback((n: number) => {
    applyTablePrefs({ ...tablePrefs, freezeN: n });
  }, [applyTablePrefs, tablePrefs]);

  const resetFilters = useCallback(() => {
    replaceQuery({});
  }, [replaceQuery]);

  const openDetails = useCallback((record: InfrastructureConnectionVO) => {
    clearSecretActionKey();
    secretActions.invalidateForSelectionChange(record.connectionId);
    setSelected(record);
    setDrawerOpen(true);
    void loadVerificationHistory(record.connectionId);
  }, [clearSecretActionKey, loadVerificationHistory, secretActions]);

  // Plan2-D1 tab 退休：行内诊断的下一跳即打开抽屉（诊断内容收进「验证历史」折叠区）。
  const openDiagnostics = useCallback((record: InfrastructureConnectionVO) => {
    openDetails(record);
  }, [openDetails]);

  const closeDetails = useCallback(() => {
    clearSecretActionKey();
    secretActions.invalidateAll();
    clearVerificationHistory();
    setDrawerOpen(false);
    setSelected(null);
  }, [clearSecretActionKey, clearVerificationHistory, secretActions]);


  // D2：断连恢复对齐——重连成功且本地任务非终态时，一次性发 JOB_STATUS 对齐真实状态。
  // 同一 jobId 只对齐一次；终态走既有终态 effect（含重拉列表），JOB_NOT_FOUND 诚实收敛。
// ⚠ 依赖约束（2026-11-18 校正）：`resetProgress` 声明在本 effect **之后**，但它只在
// `.catch` 回调里被调用——那时早已初始化，运行时安全；可一旦写进依赖数组，
// 求值依赖时就会 TDZ（tsc 实测 TS2448/TS2454），所以它**不能**入依赖。
  // 否则 const 的 TDZ 会让整块在首次渲染时抛 "Cannot access before initialization"。
  useEffect(() => {
    if (!socketConnected) {
      // D2：一次性额度按连接周期计——断连即复位，重连后允许对同一 job 再对齐一次。
      jobStatusSyncRef.current = '';
      return;
    }
    if (!progress.jobId
        || !progress.requestId
        || !['QUEUED', 'RUNNING'].includes(progress.status)
        || jobStatusSyncRef.current === progress.jobId) {
      return;
    }
    jobStatusSyncRef.current = progress.jobId;
    const syncedJobId = progress.jobId;
    const syncedRequestId = progress.requestId;
    requestUserEvent<InfrastructureConnectionJobVO>('JOB_STATUS', { jobId: syncedJobId })
      .then((job) => {
        if (['QUEUED', 'RUNNING'].includes(job.status)) {
          return; // 事件流已恢复，后续进度事件继续播
        }
        dispatchProgress({ type: 'PROGRESS', event: jobStatusSyncEvent(job, syncedRequestId) });
      })
      .catch((error) => {
        if (error instanceof Error && error.message === 'JOB_NOT_FOUND') {
          resetProgress();
          void loadConnections();
          notify('任务状态已不可考，列表已按最新数据刷新');
        } else {
          // 瞬时失败（超时/断连）：放弃本次对齐，但不锁死后续重连沿的重试。
          jobStatusSyncRef.current = '';
        }
      });
  // eslint-disable-next-line react-hooks/exhaustive-deps -- resetProgress 声明在本 effect 之后，入依赖会 TDZ（见上方说明）
  }, [socketConnected, progress.jobId, progress.requestId, progress.status, loadConnections]);

  // 第七轮性能：VERIFY/REFRESH 期间每条 WS 进度消息都会 setState——全页（含千行
  // 非虚拟表）随之 reconcile。合帧 300ms：中间进度取最新一条，终态/对齐事件直发不走节流。
  const pendingProgressEventRef = useRef<InfrastructureConnectionProgressEvent | null>(null);
  const progressFlushTimerRef = useRef<number | null>(null);
  const resetProgress = useCallback(() => {
    if (progressFlushTimerRef.current !== null) {
      window.clearTimeout(progressFlushTimerRef.current);
      progressFlushTimerRef.current = null;
    }
    pendingProgressEventRef.current = null;
    dispatchProgress({ type: 'RESET' });
  }, [dispatchProgress]);
  const dispatchProgressThrottled = useCallback((event: InfrastructureConnectionProgressEvent) => {
    // 终态（COMPLETED/FAILED）直发：A2 完成钩子与结果横幅不能等合帧窗口
    if (['COMPLETED', 'FAILED'].includes(event.status || '')) {
      if (progressFlushTimerRef.current !== null) {
        window.clearTimeout(progressFlushTimerRef.current);
        progressFlushTimerRef.current = null;
        pendingProgressEventRef.current = null;
      }
      dispatchProgress({ type: 'PROGRESS', event });
      return;
    }
    pendingProgressEventRef.current = event;
    if (progressFlushTimerRef.current !== null) {
      return;
    }
    progressFlushTimerRef.current = window.setTimeout(() => {
      progressFlushTimerRef.current = null;
      const pending = pendingProgressEventRef.current;
      pendingProgressEventRef.current = null;
      if (pending) {
        dispatchProgress({ type: 'PROGRESS', event: pending });
      }
    }, 300);
  }, [dispatchProgress]);

  useEffect(() => subscribeUserEvent((event) => {
    if (event.type !== 'INFRA_CONNECTION_PROGRESS') {
      return;
    }
    const next = parseConnectionProgressEvent(event.data);
    if (next) {
      dispatchProgressThrottled(next);
    }
  }), [dispatchProgressThrottled]);

  const summary = useMemo(() => summarizeConnections(records), [records]);
  const workbenchSummary = useMemo(() => summarizeConnectionWorkbench(records), [records]);
  const verificationTally = useMemo(() => connectionVerificationTally(records), [records]);
  /* 2026-11-21 波8 B3（任务11，A3 移交）：失败连接所在环境的去重集合——
   * ConnectionHealthBand.failedEnvironments 的数据面（点亮「同环境资源检索」
   * 出线）。口径与 verificationTally.failed 同源：connectivityStatus ∈
   * AUTH_FAILED/UNREACHABLE 的记录取 environment 去重；无环境的失败行跳过
   * （「同环境」没有环境上下文就不该出现在带参跳转里——band 组件对空数组
   * 不渲染动作，宁缺毋滥）。值走连接侧原始值（prd/prod 并存），归一在
   * buildConnectionToResourceUrl 的 resourceQueryFromConnection 内做。 */
  const failedEnvironments = useMemo(() => {
    const environments = new Set<string>();
    for (const record of records) {
      if (VERIFICATION_FAILED_CONNECTIVITY_STATUSES.includes(record.connectivityStatus)
        && record.environment && record.environment.trim()) {
        environments.add(record.environment.trim());
      }
    }
    return [...environments];
  }, [records]);
  const verifyPercent = records.length
    ? Math.round((verificationTally.reachable / records.length) * 100)
    : 0;
  const configuredSources = sourceStatuses.filter((source) => source.configured);
  const availableSourceCount = configuredSources.filter((source) => source.available).length;
  const staleSourceCount = configuredSources.filter((source) => source.stale).length;
  const configuredSourceCount = configuredSources.length || options.instances.length || summary.sources;
  const unavailableSourceCount = Math.max(0, configuredSourceCount - availableSourceCount);
  // 运维需要知道 DEGRADED 状态下「具体是哪几个来源挂了」，而不只是一个汇总数字（finding #9）。
  // 2026-11-19：不再在此截断 8 条——截断下沉到 ConnectionPageChrome 的清单渲染层，
  // 那里同时补「…还有 N 个来源未展示」，页头标题计数保持全量口径（此前只报 8 无出口）。
  const unavailableConfiguredSources = configuredSources.filter((source) => (
    !source.available
  ));
  const longJobActive = Boolean(
    jobStarting
    || (progress.jobId && ['QUEUED', 'RUNNING'].includes(progress.status)),
  );
  const refreshJobRunning = Boolean(
    jobStarting === 'REFRESH'
    || (progress.jobId && progress.action === 'REFRESH'
      && ['QUEUED', 'RUNNING'].includes(progress.status)),
  );
  const activeFilterLabels = useMemo(() => activeConnectionFilterLabels(query), [query]);
  const activeFilterCount = activeFilterLabels.length;
  // 「更多筛选」Popover 内三个低频条件的激活计数；为 0 时按钮只显示「更多筛选」（W3：
  // 与服务端对齐为 providerTypes/parseStatuses/credentialStatuses，计数不硬编码）。
  const overflowFilterCount = [
    query.providerTypes,
    query.parseStatuses,
    query.credentialStatuses,
  ].filter((values) => values?.length).length;
  const hasActiveFilters = Boolean(query.keyword || activeFilterCount);
  // 架构族分段过滤：单选语义，「全部」清空 architectureTypes 条件。族计数来自服务端
  // facets（快照全量口径，不受当前筛选影响——选中某族后「全部 (N)」不再坍缩）；
  // 「待识别」桶由 helper 渲染为 disabled 选项——后端 facet 不支持按待识别筛选。
  const facetFamilyBaseline = useMemo(() => (
    facets
      ? {
        counts: new Map(Object.entries(facets.architectures || {})),
        total: Object.values(facets.architectures || {}).reduce((sum, count) => sum + count, 0),
      }
      : null
  ), [facets]);
  const familySegmentOptions = useMemo(
    () => buildConnectionFamilySegmentOptions(
      facetFamilyBaseline ?? { counts: new Map(), total: 0 },
    ),
    [facetFamilyBaseline],
  );
  const familySegmentValue = query.architectureTypes?.length === 1
    ? query.architectureTypes[0]
    : 'ALL';
  const overviewScope = useMemo(
    () => connectionOverviewScope(query),
    [query],
  );
  const overviewConclusion = useMemo(() => connectionOverviewConclusion({
    total: workbenchSummary.total,
    directlyUsable: workbenchSummary.directlyUsable,
    notVerified: workbenchSummary.notVerified,
    unreachable: workbenchSummary.unreachable,
    parseFailed: workbenchSummary.parseFailed,
    metadataOnly: workbenchSummary.metadataOnly,
    stale: workbenchSummary.stale,
  }), [workbenchSummary.directlyUsable, workbenchSummary.notVerified, workbenchSummary.total, workbenchSummary.unreachable, workbenchSummary.parseFailed, workbenchSummary.metadataOnly, workbenchSummary.stale]);
  const emptyState = useMemo(() => connectionEmptyState({
    snapshotVersion,
    keyword: query.keyword || '',
    activeFilterCount,
    activeFilterLabels,
    listLoadFailed,
  }), [activeFilterCount, activeFilterLabels, query.keyword, listLoadFailed, snapshotVersion]);
  const selectionCount = selectedConnectionCount(selection);
  const selectedConnectionIds = useMemo(() => {
    if (selection.mode === 'EXPLICIT_IDS') return selection.connectionIds;
    const excluded = new Set(selection.excludedIds);
    return records
      .filter((record) => !excluded.has(record.connectionId))
      .map((record) => record.connectionId);
  }, [records, selection]);
  const selectedLoadedRecords = useMemo(() => {
    const selectedIds = new Set(selectedConnectionIds);
    return records.filter((record) => selectedIds.has(record.connectionId));
  }, [records, selectedConnectionIds]);
  const selectedVerificationTarget = useMemo(
    () => currentPageVerificationTarget(selectedLoadedRecords, snapshotVersion),
    [selectedLoadedRecords, snapshotVersion],
  );
  // W2 验证面板 scope 动作：「验证当前筛选」用 FILTER_ALL 快照选择（服务端按冻结条件重解析，
  // 覆盖当前筛选下全部连接，不限于已加载页）；「验证当前页」用 EXPLICIT_IDS。
  // 计数均为当前已加载记录的可验证子集（分页口径近似，与族计数基线同一语义）。
  const filterVerificationTarget = useMemo(
    () => filteredVerificationTarget(records, query, snapshotVersion, 'all'),
    [query, records, snapshotVersion],
  );
  const pageVerificationTarget = useMemo(
    () => currentPageVerificationTarget(records, snapshotVersion),
    [records, snapshotVersion],
  );
  // 面板动作与批量按钮共用同一禁用原因解释（快照过期/通道断开/任务运行中/无可验证目标）。
  const filterVerifyBlockedReason = connectionBatchActionBlockedReason({
    action: 'VERIFY',
    sessionExpired,
    snapshotExpired,
    socketConnected,
    longJobActive,
    hasVerifiableTarget: Boolean(filterVerificationTarget),
    context: 'scope',
  });
  const pageVerifyBlockedReason = connectionBatchActionBlockedReason({
    action: 'VERIFY',
    sessionExpired,
    snapshotExpired,
    socketConnected,
    longJobActive,
    hasVerifiableTarget: Boolean(pageVerificationTarget),
    context: 'scope',
  });
  const batchVerifyBlockedReason = connectionBatchActionBlockedReason({
    action: 'VERIFY',
    sessionExpired,
    snapshotExpired,
    socketConnected,
    longJobActive,
    hasVerifiableTarget: Boolean(selectedVerificationTarget),
  });
  const batchExportBlockedReason = connectionBatchActionBlockedReason({
    action: 'EXPORT',
    sessionExpired,
    snapshotExpired,
    socketConnected,
    longJobActive,
    hasVerifiableTarget: true,
  });
  // 214 批审计#13b：堆叠条结构化数据（环境/产品维度互斥可堆叠）
  const selectedEnvironmentSegments = useMemo(() => distributionSegments(
    selectedLoadedRecords,
    (record) => connectionEnvironmentLabel(record.environment),
  ), [selectedLoadedRecords]);
  const selectedProductSegments = useMemo(() => distributionSegments(
    selectedLoadedRecords,
    (record) => connectionProductLabel(record.productType),
  ), [selectedLoadedRecords]);
  const selectedTemplateTargets = useMemo(
    () => selectedTemplateIds
      .map(connectionTemplateTargetById)
      .filter((target): target is ConnectionTemplateTarget => Boolean(target)),
    [selectedTemplateIds],
  );
  const selectedTemplateKeys = useMemo<InfrastructureTemplateKey[]>(
    () => selectedTemplateTargets.map((target) => target.key),
    [selectedTemplateTargets],
  );
  const frozenFilterChanged = selection.mode === 'FILTER_ALL' && (
    queryFingerprint(selection.filter) !== queryFingerprint(query)
    || selection.snapshotVersion !== snapshotVersion
  );
  const snapshotBanner = connectionSnapshotBanner({
    snapshotVersion,
    lastSuccessfulRefreshAt,
    refreshing: refreshJobRunning,
    staleSourceCount,
    unavailableSourceCount,
    canRefresh: socketConnected && !longJobActive,
  });
  // 快照标识单点呈现在健康带：版本 + 新鲜度语义（已过期/缓存/含旧数据来源），标题行不再重复。
  const snapshotBandLabel = useMemo(() => {
    const base = snapshotVersion ? `快照 ${snapshotVersion.slice(-12)}` : '尚未生成快照';
    const freshness: string[] = [];
    if (snapshotExpired) {
      freshness.push('已过期');
    } else if (fromCache) {
      freshness.push('缓存');
    }
    if (staleSourceCount) {
      freshness.push(`含旧数据来源 ${staleSourceCount}`);
    }
    return freshness.length ? `${base} · ${freshness.join(' · ')}` : base;
  }, [fromCache, snapshotExpired, snapshotVersion, staleSourceCount]);
  const detailedProgressVisible = Boolean(
    progress.jobId && ['QUEUED', 'RUNNING'].includes(progress.status),
  );
  const selectionRequest = useMemo(
    () => buildInfrastructureSelectionRequest(selection, snapshotVersion),
    [selection, snapshotVersion],
  );
  const preflightSummary = useMemo(
    () => infrastructurePreflightSummary(preflight?.counts || {}),
    [preflight],
  );
  const preflightReasons = useMemo(
    () => summarizeInfrastructurePreflightReasons(preflight?.items || []),
    [preflight],
  );
  const preflightProviderBreakdown = useMemo(
    () => localDebugProviderBreakdown(preflight?.items || []),
    [preflight],
  );
  const preflightProviderExclusionGuidance = useMemo(() => (
    preflight
      ? localDebugProviderExclusionGuidance(
        preflight.providerSelectionMode,
        preflight.preferredProvider
          ? connectionProviderLabel(preflight.preferredProvider)
          : undefined,
        preflight.providerExcludedReferenceCount,
      )
      : null
  ), [preflight]);
  const jobOutcome = useMemo(() => connectionJobOutcome(progress), [progress]);
  const retryVerificationTarget = useMemo(
    () => rebaseVerificationTarget(lastVerificationTarget, snapshotVersion),
    [lastVerificationTarget, snapshotVersion],
  );
  const currentStageProgress = progress.currentStage
    ? progress.stages[progress.currentStage]
    : null;

  // 长任务启动编排（REFRESH / VERIFY）搬进 useConnectionLongJob：四道前置门 + 验证现场
  // （失败计数 / 失败扫描 / 快照版本三件冻结点）+ 进度起跑。hook 只通过 sink 的窄接口
  // 触碰页面状态——原有三处 ref 换成三个具名回调，页面不必把 ref 暴露出去。
  const resetLastRunFailedCount = useCallback(() => setLastRunFailedCount(0), []);
  const resetFailureScan = useCallback(() => {
    verifyFailureScanPendingRef.current = false;
  }, []);
  const freezeSnapshotVersion = useCallback(() => {
    verifyStartSnapshotRef.current = snapshotVersionRef.current;
  }, []);
  const resetTerminalHandling = useCallback(() => {
    handledTerminalJobRef.current = null;
  }, []);
  const closeDrawerForJob = useCallback(() => {
    setDrawerOpen(false);
    setSelected(null);
  }, []);
  const clearSecretActionKeyForJob = useCallback(() => clearSecretActionKey(), [clearSecretActionKey]);
  const refreshSecretListForJob = useCallback(() => secretActions.invalidateForReload(), [secretActions]);
  const setPreflightOpenForJob = useCallback((open: boolean) => setPreflightOpen(open), []);
  const longJobSink = useMemo<LongJobSink>(() => ({
    // 2026-11-19 R36：长任务反馈走 notify 单源；error 落 warning 档（tone 无 error）。
    warn: (text) => notify(text, { tone: 'warning' }),
    error: (text) => notify(text, { tone: 'warning' }),
    startProgress: (event) => dispatchProgress(event),
    setJobStarting,
    setLastVerificationTarget,
    closeDrawer: closeDrawerForJob,
    clearSecretActionKey: clearSecretActionKeyForJob,
    refreshSecretList: refreshSecretListForJob,
    setPreflightOpen: setPreflightOpenForJob,
    resetFailureScan,
    freezeSnapshotVersion,
    resetTerminalHandling,
    resetLastRunFailedCount,
  }), [
    clearSecretActionKeyForJob,
    closeDrawerForJob,
    freezeSnapshotVersion,
    refreshSecretListForJob,
    resetFailureScan,
    resetLastRunFailedCount,
    resetTerminalHandling,
    setPreflightOpenForJob,
  ]);
  // ⚠ 这三个入参必须是**稳定引用**（2026-11-14 修白屏）。`useConnectionLongJob` 内部
  // 的 useCallback 把 `query` / `selectionRequest` / `sink` 放进依赖数组；若这里传内联
  // 对象字面量，每次渲染都是新引用 → startLongJob 每帧重建 → verifyOne → columnRenderers
  // → columns → antd Table 无限 setState（React #185，整页白屏）。
  const longJobGuards = useMemo(
    () => ({ sessionExpired, socketConnected, longJobActive, snapshotExpired }),
    [sessionExpired, socketConnected, longJobActive, snapshotExpired],
  );
  const longJobContext = useMemo(
    () => ({ query, selectionRequest, selectionCount }),
    [query, selectionRequest, selectionCount],
  );
  const startLongJob = useConnectionLongJob(longJobGuards, longJobContext, longJobSink);

  // 单连接验证/导出快捷动作：抽屉状态行与底部固定动作区共用。验证沿用长任务通道
  // （EXPLICIT_IDS 单条目标，受快照/通道/并发守卫约束）；导出复用「设为单条导出」的
  // 选择替换语义，预检仍在页面底部导出栏完成。
  const verifyOne = useCallback((record: InfrastructureConnectionVO) => {
    const target = currentPageVerificationTarget([record], snapshotVersion);
    if (!target) {
      notify('该连接当前不支持只读验证', { tone: 'warning' });
      return;
    }
    void startLongJob('VERIFY', target, { keepDrawer: true });
    // 2026-11-19 R36：warning 走 notify（模块级稳定），messageApiRef 镜像随之退役——
    // 依赖里不再有每帧换引用的呈现对象，白屏事故链（React #185）从根上消除。
  }, [snapshotVersion, startLongJob]);

  // W2 验证面板动作：scope target 由 connectionWorkbenchGuidance helper 冻结，通道/并发/快照
  // 守卫在 startLongJob 内，此处只兜底「无可验证目标」。
  const verifyCurrentFilter = useCallback(() => {
    if (!filterVerificationTarget) {
      notify('当前筛选范围内没有可验证的连接', { tone: 'warning' });
      return;
    }
    void startLongJob('VERIFY', filterVerificationTarget);
  }, [filterVerificationTarget, startLongJob]);

  const verifyCurrentPage = useCallback(() => {
    if (!pageVerificationTarget) {
      notify('当前页没有可验证的连接', { tone: 'warning' });
      return;
    }
    void startLongJob('VERIFY', pageVerificationTarget);
  }, [pageVerificationTarget, startLongJob]);

  // 「查看失败」：把状态筛选收敛到验证失败终态（AUTH_FAILED/UNREACHABLE），只读计数不改变它。
  const showVerificationFailures = useCallback(() => {
    updateArrayFilter('connectivityStatuses', [...VERIFICATION_FAILED_CONNECTIVITY_STATUSES]);
  }, [updateArrayFilter]);

  const exportOne = useCallback((record: InfrastructureConnectionVO) => {
    dispatchSelection({ type: 'CLEAR' });
    dispatchSelection({
      type: 'TOGGLE_ONE',
      connectionId: record.connectionId,
      selected: true,
    });
    setDrawerOpen(false);
    // 2.0.53：按钮动词兑现——设完单条范围直接打开导出预检（pendingPreflight
    // 经 effect 等 selection/templateKeys 按新选择重建后再触发，规避闭包陈旧）
    notify('已将当前连接设为单条导出范围，正在打开导出预检', { tone: 'success' });
    setPendingPreflight(true);
  }, []);

  const openConnectionInResourceLocator = useCallback((record: InfrastructureConnectionVO) => {
    // 跳转语义修正（2.0.53 第八轮）：connectionId 不出现在资源命名里，keyword 检索
    // 恒空误导——按环境+产品过滤直达该连接所在资源域
    navigateRef.current(buildConnectionToResourceUrl({
      environments: record.environment ? [record.environment] : null,
      productTypes: record.productType ? [record.productType] : null,
    }));
    // 依赖空数组：navigate 经 ref 读最新值（它每帧换引用，进依赖会引发整页白屏）
  }, []);

  // W2 Redis Key 探活：入口门控（Redis 族 + 非 prod + infra:connection:config）在抽屉
  // 底部动作区；输入完整 Key 发起单 key 只读探活（后端 EXISTS/TYPE/TTL，不枚举 Key、
  // 不读取值内容），耗时为前端端到端计时，结果只展示连通性/命中数量/耗时。
  const openRedisKeyProbe = useCallback((record: InfrastructureConnectionVO) => {
    // 作废上一次探活的在途请求，并清残留 loading（否则新弹窗按钮卡在 confirmLoading）。
    probeRequestRef.current += 1;
    setProbeLoading(false);
    setProbeTarget(record);
    setProbeKey('');
    setProbeResult(null);
    setProbeError(null);
    setProbeElapsedMs(null);
  }, []);

  const closeRedisKeyProbe = useCallback(() => {
    // 作废在途探活：迟到响应不写入已关闭（或下一次打开）的弹窗。
    probeRequestRef.current += 1;
    setProbeLoading(false);
    setProbeTarget(null);
    setProbeKey('');
    setProbeResult(null);
    setProbeError(null);
    setProbeElapsedMs(null);
  }, []);

  const runRedisKeyProbe = useCallback(async () => {
    if (!probeTarget) {
      return;
    }
    const key = probeKey.trim();
    if (!key) {
      return;
    }
    const requestId = ++probeRequestRef.current;
    setProbeLoading(true);
    setProbeError(null);
    const startedAt = performance.now();
    try {
      const result = await probeRedisKey(probeTarget.connectionId, key);
      if (requestId !== probeRequestRef.current) {
        return;
      }
      setProbeElapsedMs(Math.max(1, Math.round(performance.now() - startedAt)));
      setProbeResult(result);
    } catch (error) {
      if (requestId !== probeRequestRef.current) {
        return;
      }
      const text = redisProbeFailureText(error);
      // 错误位与结果区互斥：失败时清掉可能残留的旧结果，避免两者同时展示。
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

  const cancelLongJob = useCallback(async () => {
    if (!progress.jobId || !longJobActive) {
      return;
    }
    secretActions.invalidateForReload();
    try {
      await requestUserEvent<InfrastructureConnectionJobVO>(
        'CANCEL_JOB',
        { jobId: progress.jobId },
      );
      notify('取消请求已提交，将在安全边界停止');
    } catch (error) {
      notify(wsActionErrorPresentation(error instanceof Error ? error.message : ''), { tone: 'warning' });
    }
  }, [longJobActive, progress.jobId, secretActions]);

  const runPreflight = useCallback(async () => {
    if (snapshotExpired) {
      notify('连接快照已过期，请刷新来源后再执行导出预检', { tone: 'warning' });
      return;
    }
    if (!selectionCount) {
      notify('请先选择需要导出的连接', { tone: 'warning' });
      return;
    }
    if (!selectedTemplateKeys.length) {
      notify('请至少选择一个目标工具或开发框架', { tone: 'warning' });
      return;
    }
    if (sessionExpired) {
      notify('门户会话已失效，请回到门户重新进入本控制台', { tone: 'warning' });
      return;
    }
    if (!socketConnected) {
      notify('实时通道正在连接，连接恢复后再执行导出预检', { tone: 'warning' });
      return;
    }
    setPreflightLoading(true);
    setPreflight(null);
    setPreflightError(false);
    // 2.0.53 丝滑：先开预检抽屉（loading 骨架）再等 WS 往返——此前按钮点击后
    // 要等整个往返才开抽屉，中间是黑场空窗（实测最长可感知数秒）。
    setPreflightOpen(true);
    try {
      let result = await requestUserEvent<InfrastructureExportPreflightVO>(
        'EXPORT_PREFLIGHT',
        {
          selection: selectionRequest,
          templateKeys: selectedTemplateKeys,
          includeCredentials,
          deduplicationMode,
        },
        20000,
      );
      // D6：响应携带新 snapshotVersion 时页面采纳——先拉新快照（applyList 统一同步
      // 版本与 selection reducer）；采纳成功后按实时选择判定：选择保留则以最新快照
      // 自动重跑一次，已被清空则关闭预检（applyList 已提示「已冻结的 N 条已清空」）。
      if (result.snapshotVersion && result.snapshotVersion !== snapshotVersionRef.current) {
        await loadConnections();
        if (snapshotVersionRef.current !== result.snapshotVersion) {
          // 采纳失败（列表请求失败或被顶替）——不进入重跑，避免
          // 「预检 READY → 导出 SNAPSHOT_CHANGED」死循环换皮。
          setPreflightOpen(false);
          notify('连接快照同步失败，请刷新来源后重新预检', { tone: 'warning' });
          return;
        }
        // await 之后按实时选择判定与重建——飞行窗口内的勾选变更不再被忽略。
        const currentSelection = selectionRef.current;
        if (frozenSelectionDroppedBySnapshot(currentSelection, result.snapshotVersion)
            || selectedConnectionCount(currentSelection) === 0) {
          // 快照在等待期间轮换 → 冻结的 N 条被清空（applyList 已提示），预检必须收起；
          // 但**必须自己说一句**：否则用户看到抽屉开了又自己关，得不到任何解释。
          // （与「快照同步失败」那句同款——历史 TTL 静默关闭就是漏了这一句。）
          setPreflightOpen(false);
          notify('快照已轮换，原先冻结的连接已被清空；请重新选择后再预检', { tone: 'warning' });
          return;
        }
        result = await requestUserEvent<InfrastructureExportPreflightVO>(
          'EXPORT_PREFLIGHT',
          {
            selection: buildInfrastructureSelectionRequest(currentSelection, result.snapshotVersion),
            templateKeys: selectedTemplateKeys,
            includeCredentials,
            deduplicationMode,
          },
          20000,
        );
        notify('连接快照已更新，已按最新快照重新预检');
      }
      setPreflight(result);
      setPreflightOpen(true);
    } catch (error) {
      // 抽屉已开：失败就地呈现（Alert+重试），不再依赖转瞬即逝的 toast
      setPreflightError(true);
      notify(wsActionErrorPresentation(error instanceof Error ? error.message : ''), { tone: 'warning' });
    } finally {
      setPreflightLoading(false);
    }
  }, [
    /* R55（2026-11-19）：依赖重建——preferredProvider/providerSelectionMode
       是 BatchBar 受控环的状态、预检请求体并不消费（此前是假依赖已删）；
       其余按回调体真实引用补齐（请求体吃 selection/templateKeys/credentials/
       dedup + 门槛态与 loadConnections）。 */
    deduplicationMode,
    includeCredentials,
    loadConnections,
    selectedTemplateKeys,
    selectionCount,
    selectionRequest,
    sessionExpired,
    snapshotExpired,
    socketConnected,
  ]);

  // 2.0.53：「导出此项」直开预检——selection/templateKeys 派生态按新选择重建后触发；
  // 校验 EXPLICIT_IDS 恰一条， FILTER_ALL 模式绝不进入（互斥由 exportOne 的 CLEAR 保证）。
  useEffect(() => {
    if (!pendingPreflight) {
      return;
    }
    setPendingPreflight(false);
    if (selection.mode !== 'EXPLICIT_IDS' || selectedConnectionCount(selection) !== 1) {
      return;
    }
    void runPreflight();
  }, [pendingPreflight, selection, runPreflight]);

  // 导出期间的凭据处置：**一次执行只清一次**，但保证「下载后立刻清」与「任何结局都清」。
  // 原来两处作废（download 回调里的 clearSecrets + finally 里的 invalidateForReload），
  // 两者在同一次导出里都会跑到，第二遍是空的；而只留其中一处又都有缺口：
  //   只留 finally → 文件落地到清理之间有个窗口；只留 clearSecrets → 失败路径不清。
  // 所以合并成幂等清理：先跑的那次生效，finally 兜底保证它一定跑过。
  const exportSecrets = useRef<{ disposed: boolean }>({ disposed: false });
  const disposeExportSecrets = useCallback(() => {
    if (exportSecrets.current.disposed) {
      return;
    }
    exportSecrets.current.disposed = true;
    secretActions.invalidateForReload();
  }, [secretActions]);
  const executeExport = useCallback(async () => {
    // 每次执行重置一次「已清」标记，保证本轮导出会清一次
    exportSecrets.current.disposed = false;
    if (snapshotExpired) {
      setPreflightOpen(false);
      setPreflight(null);
      notify('连接快照已过期，请刷新来源并重新预检', { tone: 'warning' });
      return;
    }
    if (!preflight || preflight.status !== 'READY') {
      return;
    }
    if (preflight.productionConfirmationRequired && !preflight.confirmationToken) {
      notify('生产只读确认已失效，请重新执行导出预检', { tone: 'warning' });
      return;
    }
    const request: InfrastructureExportRequest = {
      requestId: createExportRequestId(),
      selection: selectionRequest,
      templateKeys: selectedTemplateKeys,
      includeCredentials,
      deduplicationMode,
      preferredProvider,
      providerSelectionMode,
      confirmationToken: preflight.confirmationToken || undefined,
    };
    setExporting(true);
    const controller = new AbortController();
    exportAbortRef.current = controller;
    try {
      const result = await downloadInfrastructureExport(request, controller.signal);
      saveInfrastructureExport(result, {
        createObjectURL: (blob) => URL.createObjectURL(blob),
        clickDownload: (url, filename) => {
          const link = document.createElement('a');
          link.href = url;
          link.download = filename;
          document.body.appendChild(link);
          link.click();
          link.remove();
        },
        revokeObjectURL: (url) => URL.revokeObjectURL(url),
        // download 回调在文件落地后立即触发：这里是「下载后立刻清」的那一次
        clearSecrets: () => disposeExportSecrets(),
      });
      setPreflightOpen(false);
      setPreflight(null);
      const exportSummary = infrastructurePreflightSummary(preflight.counts);
      notify(infrastructureExportSuccessText({
        auditReceiptId: result.auditReceiptId,
        skippedByPolicy: exportSummary.skippedByPolicy,
        downloadable: exportSummary.downloadable,
      }), { tone: 'success' });
    } catch (error) {
      const cancelled = (error as { code?: string })?.code === 'ERR_CANCELED';
      if (cancelled) {
        // 用户主动取消 ≠ 失败：给出明确的「已取消」，不制造故障感
        notify('已取消导出（服务端已中断本次生成）', { tone: 'info' });
      } else {
        notify(infrastructureExportFailureText(
          error instanceof InfrastructureExportError ? error.reason : '',
        ), { tone: 'warning' });
      }
    } finally {
      // 兜底：成功路径上 clearSecrets 已清过（幂等直接返回），失败路径上由这里清
      disposeExportSecrets();
      setDrawerOpen(false);
      setSelected(null);
      setExporting(false);
      exportAbortRef.current = null;
    }
  }, [
    disposeExportSecrets,
    includeCredentials,
    deduplicationMode,
    preflight,
    selectionRequest,
    selectedTemplateKeys,
    preferredProvider,
    providerSelectionMode,
    snapshotExpired,
  ]);

  const confirmAndExport = useCallback(() => {
    if (!preflight) {
      return;
    }
    if (!preflight.productionConfirmationRequired) {
      void executeExport();
      return;
    }
    const productionItems = preflight.items.filter(
      (item) => item.category === 'PRODUCTION_READ_ONLY_CONFIRMATION_REQUIRED',
    );
    const environments = [...new Set(productionItems.map((item) => item.environment || '生产'))];
    const products = [...new Set(productionItems.map((item) => item.productType || '未知产品'))];
    // 导出在途锁整个确认框（与身后 ExportDrawer 的 exporting 锁同口径）——此前
    // ESC/遮罩/取消都能关掉它，导出在后台继续而用户失去"导出中"锚点。
    // Modal.confirm 的 props 在调用时快照，必须经 instance.update 翻转。
    const modal = Modal.confirm({
      title: '确认导出生产只读连接',
      content: (
        <Space orientation="vertical" size={4}>
          <Typography.Text>范围：{environments.join('、')}</Typography.Text>
          <Typography.Text>产品：{products.join('、')}</Typography.Text>
          <Typography.Text>数量：{productionItems.length} 条</Typography.Text>
          <Typography.Text type="secondary">
            仅导出后端重新校验通过的只读凭据，不包含写权限账号。
          </Typography.Text>
        </Space>
      ),
      okText: '确认只读并导出',
      cancelText: '取消',
      okButtonProps: { danger: true },
      onOk: () => {
        modal.update({
          cancelButtonProps: { disabled: true },
          maskClosable: false,
          keyboard: false,
        });
        // 返回 Promise：OK 钮自动进 loading 且 resolve 前不自动关
        return executeExport().finally(() => {
          modal.update({
            cancelButtonProps: { disabled: false },
            maskClosable: true,
            keyboard: true,
          });
        });
      },
      onCancel: () => modal.destroy(),
    });
  }, [executeExport, preflight]);

  const copySafeCoordinates = useCallback(async (targetRecords: InfrastructureConnectionVO[]) => {
    const result = buildSafeNacosCoordinates(targetRecords);
    if (!result.copiedCount) {
      notify('所选连接没有可复制的 Nacos 安全坐标', { tone: 'warning' });
      return;
    }
    const outcome = await copyWithManualFallback(result.text, 'Nacos 安全坐标');
    if (outcome !== 'manual') {
      const suffix = outcome === 'copied-unverified' ? `——${UNVERIFIED_COPY_HINT}` : '';
      notify(
        (result.excludedCount
          ? `已复制 ${result.copiedCount} 条安全坐标，排除 ${result.excludedCount} 条无权限或字段不完整的连接`
          : `已复制 ${result.copiedCount} 条 Nacos 安全坐标`) + suffix,
        { tone: 'success' },
      );
    }
  }, []);

  const openFieldCopyDialog = useCallback((targetRecords: InfrastructureConnectionVO[]) => {
    if (!targetRecords.length) {
      notify('请先选择至少一条连接', { tone: 'warning' });
      return;
    }
    setFieldCopyRecords(targetRecords);
    setFieldCopyFields(DEFAULT_CONNECTION_COPY_FIELDS);
    setFieldCopyOpen(true);
  }, []);

  // 复制在途：抽屉主钮 loading + 关闭守卫（大批量写剪贴板可感知，双击会双复制）
  const [copyingFields, setCopyingFields] = useState(false);
  const copySafeFields = useCallback(async (
    targetRecords: InfrastructureConnectionVO[],
    fields: ConnectionCopyField[] = DEFAULT_CONNECTION_COPY_FIELDS,
  ) => {
    const result = buildSafeConnectionFieldCopy(targetRecords, fields);
    if (!result.copiedCount) {
      notify('所选连接没有可复制的安全字段', { tone: 'warning' });
      return;
    }
    setCopyingFields(true);
    const outcome = await copyWithManualFallback(result.text, '安全字段');
    setCopyingFields(false);
    if (outcome !== 'manual') {
      const suffix = outcome === 'copied-unverified' ? `——${UNVERIFIED_COPY_HINT}` : '';
      notify(
        (result.excludedCount
          ? `已复制 ${result.copiedCount} 条安全字段，排除 ${result.excludedCount} 条空记录`
          : `已复制 ${result.copiedCount} 条安全字段`) + suffix,
        { tone: 'success' },
      );
      setFieldCopyOpen(false);
    }
  }, []);

  const copySafeDetailValue = useCallback(async (
    value: string | null | undefined,
    label: string,
  ) => {
    const normalized = value?.trim();
    if (!normalized || normalized === '-' || normalized === MASKED_SECRET) {
      notify(`${label} 暂无可复制的安全值`, { tone: 'warning' });
      return;
    }
    const outcome = await copyWithManualFallback(normalized, label);
    if (outcome !== 'manual') {
      // 213 批审计#12：与资源中心同款——toast 带内容摘要，execCommand 假成功当场可核对；
      // 216 批 copiedToastText 统一出口：unverified 追加「再次点击开手动复制窗」自救指引
      notify(copiedToastText(label, normalized, outcome), { tone: 'success' });
    }
  }, []);

  /* 二百四十四批（E 批）：列头菜单项（列管理组）——置首/移位消费 reorderArr（prefs.order），
     冻结消费 freezeN（连接名列恒冻结），隐藏复用列设置的单列负向 */
  const columnMenuItems = useCallback((colKey: string) => {
    const def = DEFAULT_COLUMNS.find((c) => c.key === colKey);
    const ordered = applyColumnOrder(tablePrefs.columns, tablePrefs.order).map((c) => c.key);
    const idx = ordered.indexOf(colKey);
    const renderedIdx = visibleColumnKeys.indexOf(colKey);
    const freezeCount = Math.max(tablePrefs.freezeN ?? 0, 1);
    const items: { key: string; label: string; disabled?: boolean; onClick: () => void }[] = [
      { key: 'copy-title', label: '复制列名', onClick: () => void copySafeDetailValue(def?.title ?? colKey, '列名') },
    ];
    const isVisible = renderedIdx >= 0;
    if (isVisible && !def?.fixed) {
      items.push({
        key: 'hide',
        label: '隐藏此列',
        onClick: () => toggleColumnVisibility(visibleColumnKeys.filter((k) => k !== colKey)),
      });
    }
    if (isVisible) {
      items.push(
        { key: 'first', label: '此列置首', disabled: idx <= 0, onClick: () => moveColumnOrder(colKey, 'first') },
        { key: 'prev', label: '左移一列', disabled: idx <= 0, onClick: () => moveColumnOrder(colKey, 'prev') },
        { key: 'next', label: '右移一列', disabled: idx >= ordered.length - 1, onClick: () => moveColumnOrder(colKey, 'next') },
      );
    }
    if (isVisible && renderedIdx + 1 > freezeCount) {
      items.push({ key: 'freeze', label: '冻结到此列', onClick: () => setFreezeN(renderedIdx + 1) });
    }
    if ((tablePrefs.freezeN ?? 0) > 0) {
      items.push({ key: 'unfreeze', label: '取消冻结', onClick: () => setFreezeN(0) });
    }
    return items;
  }, [tablePrefs, visibleColumnKeys, moveColumnOrder, setFreezeN, toggleColumnVisibility, copySafeDetailValue]);

  /* 二百四十四批（I3 键盘语义对位，es useRowNav/RT onGridKeydown）：↑↓/Home/End
     行焦点移动+Ctrl+C 复制焦点行+Esc 清勾选——W22 随 renderWindow 一起下沉到
     ConnectionsTable（窗口化滚动跟随/导航锚点/pendingFocus 均为表内自治）。 */
  const copyRowJson = useCallback((record: InfrastructureConnectionVO) => {
    const head = ['connectionId', ...searchCols];
    const payload = Object.fromEntries(head.map((col) => [col, searchGetText(record, col)]));
    void copySafeDetailValue(JSON.stringify(payload, null, 2), '行 JSON');
  }, [searchCols, searchGetText, copySafeDetailValue]);

  const renderSafeDetailValue = (
    value: string | null | undefined,
    label: string,
    fallback = '-',
    // 机器值（坐标/实例名/host:port/账号）传 true 包 <code> 走等宽：它们是可复制、可
    // 逐字符核对的标识而非散文（对标 ES 控制台）；人读标签（配置格式/产品/架构）不传。
    mono = false,
  ) => {
    const normalized = value?.trim();
    const rendered = normalized || fallback;
    const copyable = Boolean(normalized) && normalized !== MASKED_SECRET;
    // 2026-11-22 波14 W-A5 detail 数字档：非 mono（坐标已有 code 等宽档）且值为纯数字
    // 形态（Number.isFinite(Number(v))）时染 var(--infra-type-number) 一档（detail-drawer.css
    // .connection-detail-number）——端口/超时毫秒/TTL 秒这类「量值」与散文值拉开。
    // 纯前端判定、宁可少标不可错标："true"/"false"（NaN）、"-"、掩码串、空串都不染；
    // Number('')===0 已由 Boolean(normalized) 先挡（normalized 已 trim）。
    const numericValue = !mono && Boolean(normalized) && Number.isFinite(Number(normalized));
    return (
      <div className="connection-detail-copy">
        <Typography.Text className={numericValue ? 'connection-detail-number' : undefined}>{mono ? <code>{rendered}</code> : rendered}</Typography.Text>
        {copyable ? (
          <Tooltip title={`复制${label}`}>
            <Button
              aria-label={`复制${label}`}
              icon={<CopyOutlined />}
              size="small"
              type="text"
              onClick={() => void copySafeDetailValue(rendered, label)}
            />
          </Tooltip>
        ) : null}
      </div>
    );
  };

  // 行身份解析已上移到搜索链之前（二百四十四批·校准：连接名列扫描文本需要 identity）

  // W3：列注册表——渲染逻辑（dataIndex/render/sorter）按 key 注册，title/width/fixed
  // 来自 connectionTablePrefs 的列定义（可见性/宽度/冻结列的单一事实源）。Group/安全
  // 端点/账号/权限/权限证明列退役（信息保留在抽屉）；操作列不再 fixed（列序保障可达性）。
  // 窄档响应式列集（≤600）：Provider/产品列会把身份列挤出视口——隐藏两列并把
  // 信息并入名称行第二行；桌面列集与用户列序偏好不变。
  const [compactLayout, setCompactLayout] = useState(
    () => typeof window !== 'undefined' && window.matchMedia('(max-width: 600px)').matches,
  );
  useEffect(() => {
    const media = window.matchMedia('(max-width: 600px)');
    const onChange = () => setCompactLayout(media.matches);
    media.addEventListener('change', onChange);
    return () => media.removeEventListener('change', onChange);
  }, []);

  // 列渲染器集合：整段下沉到 features/connections/connectionColumnRenderers.tsx（407 行 -> 一处调用）。
  // 13 个闭包依赖换成显式参数；三条界面契约（健康即沉默 / 行内动作阻断冒泡 / 不可用要说明原因）
  // 随实现一起搬走，并由 connectionColumnRenderers.test.tsx 的契约测试守住。
  const columnRenderers = useMemo<ConnectionColumnRenderers>(
    () => buildConnectionColumnRenderers({
      compactLayout,
      searchActive,
      searchAppliedKw,
      snapshotExpired,
      resolveRowIdentity,
      keyword: query.keyword,
      copySafeDetailValue,
      copySafeCoordinates,
      copySafeFields,
      copySecret,
      openDetails,
      verifyOne,
      openConnectionInResourceLocator,
      secretActionKeyRef,
      jobStarting,
    }),
    [
      compactLayout,
      copySafeCoordinates,
      copySafeDetailValue,
      copySafeFields,
      copySecret,
      openConnectionInResourceLocator,
      openDetails,
      query.keyword,
      resolveRowIdentity,
      searchActive,
      searchAppliedKw,
      snapshotExpired,
      verifyOne,
      jobStarting,
    ],
  );


  // 列序/宽度/冻结列来自连接偏好注册表（环境与连接名 sticky 左冻结，antd6 原生支持）；
  // 隐藏列不渲染；scroll.x 由 scrollXOf 按可见列宽求和推导，不再硬编码像素常量。
  // 列装配下沉到 features/connections/connectionColumns（纯工厂，便于单测/复用）；
  // 依赖数组与原内联 memo 等价：setColMenu 是稳定 setter（仅闭包捕获，不触发重算）。
  const columns = useMemo<TableProps<InfrastructureConnectionVO>['columns']>(
    () => buildConnectionColumns({
      columnRenderers,
      tablePrefs,
      tableSort,
      startColumnResize,
      applyColumnWidth: applyColumnPreference,
      tableContentWidth,
      setColMenu,
      compact: compactLayout,
    }),
    [columnRenderers, tablePrefs, tableSort, startColumnResize, applyColumnPreference, tableContentWidth, setColMenu, compactLayout],
  );

  /* R7+R9 列头键盘（在装配层 onHeaderCell 之上再包一层，不 hack DOM）：
     ① 排序列 th 默认不可 Tab——tabIndex/role:'button' 让键盘可达，Enter/Space 走
        applyTableSort 受控单口（无序→ascend→descend 循环，sortOrder 由列配置点亮）；
     ② 列宽柄键盘：聚焦后 ←/→ ±32px（Shift ±96，基于 column.width 所见宽起调）、
        非排列表头 Enter=fit（无现成 fit 函数，按当前数据列文本最大宽估算：
        非 ASCII 12px/ASCII 7px + 32px padding，钳 40..1200）。
     裁决：排序列 Enter 被「触发排序」占用（R9 优先），fit 落在非排序列上。 */
  const columnsKeyboard = useMemo<TableProps<InfrastructureConnectionVO>['columns']>(
    () => (columns ?? []).map((column) => {
      if (!column) return column;
      // 连接表无分组列，装配层 onHeaderCell 形参恒为行记录——按 ColumnType 语义收窄调用
      const baseOnHeaderCell = column.onHeaderCell as
        ((record: InfrastructureConnectionVO, rowIndex?: number) => Record<string, unknown>) | undefined;
      const key = String(column.key ?? '');
      const sortable = Boolean(column.sorter);
      const curOrder = tableSort?.field === key ? tableSort.order : undefined;
      return {
        ...column,
        // as：ColumnGroupType 分支的 onHeaderCell 形参是列类型联合（antd6 类型），
        // 连接表无分组列，按 ColumnType 形参实现后收窄断言
        onHeaderCell: ((record: InfrastructureConnectionVO, rowIndex?: number) => ({
          ...(baseOnHeaderCell?.(record, rowIndex) ?? {}),
          tabIndex: 0,
          ...(sortable ? { role: 'button' as const } : {}),
          onKeyDown: (event: React.KeyboardEvent<HTMLTableCellElement>) => {
            if (event.key === 'ArrowLeft' || event.key === 'ArrowRight' || event.key === 'Home') {
              // 与列宽手柄同一语义（8/24、Home 复位）；偏好空间提交，宽屏填充不二次叠加。
              const def = tablePrefs.columns.find((item) => item.key === key);
              handleResizeKeydown(event, {
                currentWidth: widthOf(def ?? { key, width: Number(column.width) || 120 }, tablePrefs.widths),
                defaultWidth: def?.width ?? (Number(column.width) || 120),
                step: 8,
                shiftStep: 24,
                minWidth: 40,
                maxWidth: 1200,
                onChange: (width) => applyColumnPreference(key, width),
              });
              return;
            }
            if (sortable && (event.key === 'Enter' || event.key === ' ')) {
              event.preventDefault();
              applyTableSort(key, curOrder === 'ascend' ? 'descend' : curOrder === 'descend' ? undefined : 'ascend');
              return;
            }
            if (!sortable && event.key === 'Enter') {
              event.preventDefault();
              let max = 0;
              for (const row of visibleSource) {
                const text = String(searchGetText(row, key) ?? '');
                let width = 0;
                for (const ch of text) width += ch.charCodeAt(0) > 255 ? 12 : 7;
                if (width > max) max = width;
              }
              applyColumnWidth(key, Math.min(1200, Math.max(40, max + 32)));
            }
          },
        })) as NonNullable<NonNullable<TableProps<InfrastructureConnectionVO>['columns']>[number]['onHeaderCell']>,
      };
    }),
    [columns, tableSort, tablePrefs, applyColumnWidth, applyColumnPreference, applyTableSort, visibleSource, searchGetText],
  );

  // 二百四十六批的声明列宽签名/测量行重挂（MeasureCell 挂载一次性量宽 → 签名重挂）
  // 已随占位 wrapper 一起下沉 ConnectionsTable（W22）——表内经 columns prop 派生。

  const rowSelection = useMemo<TableProps<InfrastructureConnectionVO>['rowSelection']>(() => ({
    selectedRowKeys: selectedConnectionIds,
    preserveSelectedRowKeys: true,
    columnWidth: 44,
    onSelect: (record, selectedValue) => {
      dispatchSelection({
        type: 'TOGGLE_ONE',
        connectionId: record.connectionId,
        selected: selectedValue,
      });
    },
    onSelectAll: (selectedValue, _selectedRows, changedRows) => {
      if (selectedValue) {
        dispatchSelection({
          type: 'SELECT_PAGE',
          connectionIds: changedRows.map((record) => record.connectionId),
        });
        return;
      }
      changedRows.forEach((record) => {
        dispatchSelection({
          type: 'TOGGLE_ONE',
          connectionId: record.connectionId,
          selected: false,
        });
      });
    },
  }), [selectedConnectionIds]);

  const detailEntries = selected ? Object.entries(selected.detailFields) : [];
  const revealFields = selected ? [...new Set(selected.allowedRevealFields)] : [];
  const copyFormats = selected ? [...new Set(selected.allowedCopyFormats)] : [];
  const selectedCredentialPresentation = selected
    ? connectionCredentialPresentation(selected)
    : null;
  const preferredSelectedCopyFormat = selected
    ? preferredConnectionCopyFormat(selected)
    : null;
  const historyPresentation = verificationHistory
    ? verificationHistoryPresentation(
      verificationHistory.status,
      verificationHistory.reasonCode,
      verificationHistory.records.length,
    )
    : null;
  // 抽屉顶部状态行：原先 client tab 与 diagnostics tab 各展示一条验证状态 alert（未验证时
  // 文案近乎重复），合并为一条「状态结论 + 验证动作」行动行，跨 tab 常驻可见。
  const drawerVerificationSummary = selected ? connectionVerificationSummary(selected) : null;
  const drawerVerificationTarget = useMemo(
    () => (selected ? currentPageVerificationTarget([selected], snapshotVersion) : null),
    [selected, snapshotVersion],
  );
  // 抽屉内两个验证入口（顶部状态行与底部固定动作区）与批量按钮共用同一禁用原因解释：
  // 快照过期 / 通道断开 / 任务运行中 / 该连接不支持验证。注意：注释与 aria 文案均不复述
  // 状态行按钮的文案，其全页唯一性由契约测试锁定。
  const drawerVerifyBlockedReason = connectionBatchActionBlockedReason({
    action: 'VERIFY',
    sessionExpired,
    snapshotExpired,
    socketConnected,
    longJobActive,
    hasVerifiableTarget: Boolean(drawerVerificationTarget),
    context: 'single',
  });
  const drawerStatusText = useMemo(() => {
    if (!selected) return '';
    const presentation = connectionVerificationPresentation(selected);
    if (presentation) {
      return presentation.description
        ? `${presentation.label} · ${presentation.description}`
        : presentation.label;
    }
    const verifiedAt = selected.lastVerifiedAt
      ? `${formatDateTime(selected.lastVerifiedAt)}${selected.latencyMs === null ? '' : ` · ${formatDuration(selected.latencyMs)}`}`
      : '等待只读验证';
    // 可疑点 7 透明化（2026-09-06）：「策略阻断」说的是验证通道（生产环境不做端点
    // 探测），不代表凭据不可交付——文案自解释，双通道细节见标题带 Tooltip。
    if (selected.connectivityStatus === 'POLICY_BLOCKED') {
      return `策略阻断（验证通道未执行：生产环境不做端点探测） · ${verifiedAt}`;
    }
    return `${connectionConnectivityLabel(selected.connectivityStatus)} · ${verifiedAt}`;
  }, [selected]);
  // 可疑点 7 透明化：徽标悬停说明验证与交付是两条独立通道（「策略禁止」徽标与
  // 「显示只读密码」按钮并存不是矛盾——交付以点击时后端判定为准）。
  const drawerStatusTooltip = selected?.connectivityStatus === 'POLICY_BLOCKED'
    ? '该徽标来自只读验证通道：生产环境按策略不做端点探测（VERIFICATION_POLICY_BLOCKED），不代表凭据不可交付。显示/复制/导出凭据走独立的交付通道，可用性以「已授权动作」面板与点击时的原位提示为准。'
    : undefined;
  const drawerStatusTone: 'success' | 'warning' | 'danger' | undefined =
    drawerVerificationSummary?.tone === 'error'
      ? 'danger'
      : drawerVerificationSummary?.tone === 'info'
        ? undefined
        : drawerVerificationSummary?.tone;
  // Plan2-D1 两态判定：畅通=可拿首选客户端配置；受阻沿用既有文案契约。
  const drawerDecision = drawerStateOf({
    hasCopyableConfig: Boolean(preferredSelectedCopyFormat),
    blockedReason: selected ? connectionClientConfigBlockedReason(selected) : '',
  });
  // Plan2-D1 畅通态顶部：连接串预览+复制动作；受阻时同位呈现原因与解锁通道。
  const drawerPrimaryAction = selected ? (
            preferredSelectedCopyFormat ? (
            <div className="connection-detail-primary-action">
              <PermissionButton
                permission="infra:connection:config"
                aria-label="复制首选客户端配置"
                type="primary"
                icon={<CopyOutlined />}
                loading={secretActionKey === `copy:${selected.connectionId}:${preferredSelectedCopyFormat}`}
                disabled={Boolean(secretActionKey) || snapshotExpired}
                onClick={() => void copySecret(selected, preferredSelectedCopyFormat)}
              >
                {copyLabel(preferredSelectedCopyFormat)}
              </PermissionButton>
            </div>
          ) : (
            <Alert
              className="connection-detail-blocked-reason"
              type={selectedCredentialPresentation?.status === 'PENDING_PROOF' ? 'warning' : 'info'}
              showIcon
              title={selectedCredentialPresentation?.status === 'PENDING_PROOF'
                ? '执行只读验证后即可显示/复制'
                : '暂不能复制客户端配置'}
              description={(() => {
                // 2.0.21（用户决策：生产只读凭证可复制）：未证明的生产连接给出
                // 一键通道——单连接只读验证（verifyOne）建立只读证明后解锁；
                // 证实写权限则维持不交付红线。
                if (selectedCredentialPresentation?.status === 'PENDING_PROOF') {
                  return '该生产连接尚未建立只读证明。点击下方「只读验证并解锁」完成一次验证（审计记录），凭据即为可显示/复制状态；若检测到写权限，按红线不交付写凭据。';
                }
                const blockedReason = connectionClientConfigBlockedReason(selected);
                const isProdBlocked = isProductionEnvironment(selected.environment);
                if (isProdBlocked) {
                  return `${blockedReason}。如需获取生产连接配置到本地调试，请展开下方「客户端属性」折叠区选择目标框架，然后执行预检——预检通过并完成生产只读二次确认后，可导出安全调试包`;
                }
                return blockedReason;
              })()}
              action={selectedCredentialPresentation?.status === 'PENDING_PROOF' ? (
                <PermissionButton
                  permission={CONFIG_PERMISSION}
                  size="small"
                  loading={jobStarting === 'VERIFY'}
                  onClick={() => selected && verifyOne(selected)}
                >
                  只读验证并解锁
                </PermissionButton>
              ) : undefined}
            />
          )
  ) : null;

  const drawerTabs = selected ? [
    {
      key: 'nacos',
      label: 'Spring Boot / Nacos',
      children: (
        <div className="infrastructure-tab-content">
          <dl className="infrastructure-detail-list">
            {/* 坐标类机器值传 mono=true 包 <code> 等宽（对标 ES）：地址/实例/Namespace ID/
                Group/Data ID 是要逐字符核对的标识；Namespace 名称（人起名）与配置格式
                （枚举标签）是人读文本，保持正文字体。 */}
            <div><dt>Nacos 地址</dt><dd>{renderSafeDetailValue(safeEndpointSummary(selected.nacosServerAddress), 'Nacos 地址', '-', true)}</dd></div>
            <div><dt>实例</dt><dd>{renderSafeDetailValue(selected.instanceName || selected.instanceId, '实例', '-', true)}</dd></div>
            <div><dt>Namespace ID</dt><dd>{renderSafeDetailValue(selected.namespaceId, 'Namespace ID', '-', true)}</dd></div>
            <div><dt>Namespace 名称</dt><dd>{renderSafeDetailValue(selected.namespaceName || selected.namespace, 'Namespace 名称')}</dd></div>
            <div><dt>Group</dt><dd>{renderSafeDetailValue(selected.group, 'Group', '-', true)}</dd></div>
            <div><dt>Data ID</dt><dd>{renderSafeDetailValue(selected.dataId, 'Data ID', '-', true)}</dd></div>
            <div><dt>配置格式</dt><dd>{renderSafeDetailValue(selected.configFormat, '配置格式')}</dd></div>
          </dl>
          {selected.allowedActions.includes('COPY_NACOS_COORDINATES') ? (
            <Button
              icon={<CopyOutlined />}
              onClick={() => void copySafeCoordinates([selected])}
            >
              复制 Nacos 安全坐标
            </Button>
          ) : null}
        </div>
      ),
    },
    {
      key: 'client',
      label: '数据库与客户端',
      children: (
        <div className="infrastructure-tab-content">
          {/* 验证状态结论已由抽屉顶部的 infra-connection-drawer-status 单点呈现，本 tab 不再重复。 */}
          {/* Plan2-D1：主动作（复制连接串/受阻原因+解锁按钮）提升到抽屉顶部，见 drawerPrimaryAction */}
          <dl className="infrastructure-detail-grid">
            <div><dt>产品</dt><dd>{connectionProductLabel(selected.productType)}</dd></div>
            <div><dt>架构</dt><dd>{connectionArchitectureLabel(selected.architectureType)}</dd></div>
            <div><dt>安全端点</dt><dd>{renderSafeDetailValue(safeEndpointSummary(selected.endpointSummary), '安全端点', '-', true)}</dd></div>
            <div><dt>账号摘要</dt><dd>{renderSafeDetailValue(
              selected.principalSummary,
              '账号摘要',
              connectionPrincipalSummary(selected),
              true,
            )}</dd></div>
            <div><dt>访问模式</dt><dd>{connectionAccessLabel(selected.accessMode)}</dd></div>
            <div><dt>凭据状态</dt><dd>{selectedCredentialPresentation?.label || '-'}</dd></div>
          </dl>

          <section className="infrastructure-detail-section">
            <Typography.Title level={5}>行为边界</Typography.Title>
            <Typography.Paragraph type="secondary" style={{ marginBottom: 4 }}>
              {connectionProfileLines(selected).platformLine}
            </Typography.Paragraph>
            <Typography.Paragraph type="secondary" style={{ marginBottom: 0 }}>
              {connectionProfileLines(selected).handoffLine}
            </Typography.Paragraph>
          </section>

          {revealFields.some((field) => canReveal(selected, field)) ? (
            <section className="infrastructure-detail-section">
              <Typography.Title level={5}>临时显示</Typography.Title>
              <div className="infrastructure-secret-actions">
                {revealFields.map((field) => (
                  canReveal(selected, field) ? (
                    <div className="infrastructure-secret-row" key={field}>
                      <div>
                        <Typography.Text type="secondary">{field}</Typography.Text>
                        {/* 2026-11-21 波9 W-F3 双档语言（与平台链接卡片同款收口）：
                            明文=警示档（infrastructure-secret-plain，warning 对——与下方
                            「允许显示的凭据字段」SemanticTag tone="warning" 同族语义：凭据
                            =琥珀，明文不是错误），掩码=降权档（infrastructure-secret-masked，
                            opacity .55）。档位定义在 detail-drawer.css 的 secret-row 区。 */}
                        <Typography.Text
                          code
                          copyable={false}
                          className={revealed[field] ? 'infrastructure-secret-plain' : 'infrastructure-secret-masked'}
                        >
                          {revealed[field] ? revealed[field].value : MASKED_SECRET}
                        </Typography.Text>
                        {revealed[field] ? (
                          <SecretTtlText
                            expiresAt={revealed[field].expiresAt}
                            onHide={() => secretActions.hide(field)}
                          />
                        ) : null}
                        {secretFailureByField[field] ? (
                          <Typography.Text type="danger" className="infrastructure-secret-failure">
                            {secretFailureByField[field]}
                          </Typography.Text>
                        ) : null}
                      </div>
                      <PermissionButton
                        permission="infra:connection:config"
                        size="small"
                        icon={<EyeOutlined />}
                        loading={secretActionKey === `reveal:${selected.connectionId}:${field}`}
                        disabled={Boolean(secretActionKey) || snapshotExpired || !canReveal(selected, field)}
                        onClick={() => void revealSecret(selected, field)}
                      >
                        {revealLabel(field)}
                      </PermissionButton>
                    </div>
                  ) : null
                ))}
              </div>
            </section>
          ) : null}

          {copyFormats.some((format) => canCopy(selected, format)) ? (
            <section className="infrastructure-detail-section">
              <Typography.Title level={5}>受控复制</Typography.Title>
              <Space size={[8, 8]} wrap>
                {copyFormats.map((format) => (
                  canCopy(selected, format) ? (
                    <PermissionButton
                      permission="infra:connection:config"
                      size="small"
                      icon={<CopyOutlined />}
                      key={format}
                      loading={secretActionKey === `copy:${selected.connectionId}:${format}`}
                      disabled={Boolean(secretActionKey) || snapshotExpired || !canCopy(selected, format)}
                      onClick={() => void copySecret(selected, format)}
                    >
                      {copyLabel(format)}
                    </PermissionButton>
                  ) : null
                ))}
              </Space>
            </section>
          ) : null}
        </div>
      ),
    },
    {
      key: 'framework',
      label: '语言与框架',
      children: (
        <div className="infrastructure-tab-content">
          <section className="infrastructure-detail-section">
            <Typography.Title level={5}>单条导出到</Typography.Title>
            <Segmented
              aria-label="单条导出格式"
              size="small"
              value={exportFamily}
              onChange={(value) => {
                setExportFamily(value as ConnectionTemplateFamily);
                setPreflight(null);
              }}
              options={(Object.keys(CONNECTION_TEMPLATE_FAMILY_LABELS) as ConnectionTemplateFamily[])
                .map((family) => ({
                  label: CONNECTION_TEMPLATE_FAMILY_LABELS[family],
                  value: family,
                }))}
            />
            <Typography.Text type="secondary">
              选择后点击“设为单条导出”，再在底部导出栏执行预检。
            </Typography.Text>
            <Popconfirm
              title="替换导出范围"
              description={selectionCount > 0
                ? `当前已选 ${selectionCount} 条连接，设为单条导出会清空已有选择并仅保留当前连接。确定替换？`
                : undefined}
              disabled={selectionCount === 0}
              onConfirm={() => exportOne(selected)}
              okText="替换"
              cancelText="取消"
            >
              <Button
                icon={<DownloadOutlined />}
              >
                设为单条导出
              </Button>
            </Popconfirm>
          </section>
          <section className="infrastructure-detail-section">
            <Typography.Title level={5}>已授权动作</Typography.Title>
            {/* 可疑点 4 透明化（2026-09-05）：下列三段能力来自快照时点下发，
                reveal/copy 请求按实时策略再判定——对账时须知道口径存在时窗差，
                不能把快照清单当实时承诺（用户实测「按钮在、点击被拒」的根因之一） */}
            <Typography.Text type="secondary" style={{ display: 'block', marginBottom: 6 }}>
              <Tooltip title="能力清单来自最近一次快照的下发结果；reveal/copy/export 请求会按实时策略再判定。配置轮转、权限证明（proof）过期或翻转后，可能出现按钮在而点击被拒（或反之），以点击时的原位错误提示为准。">
                <span>
                  能力口径：快照时点{selected.lastVerifiedAt
                    ? `（${formatDateTime(selected.lastVerifiedAt)}）` : '（时间未知）'}，与实时判定可能存在时窗差（悬停看说明）
                </span>
              </Tooltip>
            </Typography.Text>
            <Typography.Text type="secondary">
              {connectionAllowedActionSummary(selected.allowedActions)}
            </Typography.Text>
            <Space size={[6, 6]} wrap>
              {connectionAllowedActions(selected.allowedActions).map((item) => (
                <Tooltip key={item.action} title={item.action}>
                  <SemanticTag tone={item.carriesCredential ? 'warning' : 'neutral'}>
                    {item.label}
                  </SemanticTag>
                </Tooltip>
              ))}
            </Space>
            {/* 用户要求权限穷举可对账（2026-09-04）：allowedRevealFields/allowedCopyFormats
                是后端策略下推的完整判定集，逐项原始枚举值展示——发现误判可直接拿清单对账 */}
            <Typography.Title level={5} style={{ marginTop: 12 }}>允许显示的凭据字段</Typography.Title>
            {selected.allowedRevealFields.length ? (
              <Space size={[6, 6]} wrap>
                {selected.allowedRevealFields.map((field) => (
                  <Tooltip key={field} title={`后端枚举：${field}`}>
                    <SemanticTag tone="warning">{revealLabel(field)}</SemanticTag>
                  </Tooltip>
                ))}
              </Space>
            ) : (
              <Typography.Text type="secondary">无（该账号不允许显示任何凭据字段）</Typography.Text>
            )}
            <Typography.Title level={5} style={{ marginTop: 12 }}>允许复制的格式</Typography.Title>
            {selected.allowedCopyFormats.length ? (
              <Space size={[6, 6]} wrap>
                {selected.allowedCopyFormats.map((format) => (
                  <Tooltip key={format} title={`后端枚举：${format}`}>
                    <SemanticTag tone="neutral">{copyLabel(format)}</SemanticTag>
                  </Tooltip>
                ))}
              </Space>
            ) : (
              <Typography.Text type="secondary">无（该账号不允许复制任何格式）</Typography.Text>
            )}
          </section>
        </div>
      ),
    },
    {
      key: 'diagnostics',
      label: '来源、诊断与审计',
      children: (
        <div className="infrastructure-tab-content">
          {/* 验证状态由抽屉顶部状态行单点呈现，本 alert 只讲解析结论，避免两处重复。 */}
          <Alert
            className="connection-detail-alert"
            type={statusAlertType(selected.parseStatus)}
            showIcon
            title={connectionRecordStatusLabel(selected)}
            description={connectionResolutionGuidance(selected)}
          />
          <dl className="infrastructure-detail-grid">
            {/* 2026-11-21 波9 W-F3：快照版本是机器值（坐标串），改 renderSafeDetailValue
                三件套（mono code + 复制钮，同抽屉 nacos/client tab 判例）；displayValue
                的空值回退 '-' 与 fallback 参数同值，行为不变。 */}
            <div><dt>快照版本</dt><dd>{renderSafeDetailValue(selected.snapshotVersion || snapshotVersion, '快照版本', '-', true)}</dd></div>
            <div><dt>来源更新</dt><dd>{formatDateTime(selected.sourceUpdatedAt || '')}</dd></div>
            <div><dt>最近验证</dt><dd>{formatDateTime(selected.lastVerifiedAt || '')}</dd></div>
            <div><dt>验证耗时</dt><dd>{formatDuration(selected.latencyMs)}</dd></div>
            <div><dt>解析状态</dt><dd>{connectionRecordStatusLabel(selected)}</dd></div>
            <div><dt>来源状态</dt><dd>{selected.stale ? '最近成功快照' : '当前快照'}</dd></div>
            {/* J2: 后端只在“仅元数据 / 解析失败”路径写 parserType 和 observedFieldNames。
                解析成功的记录曾被渲染成“解析器 -”和“已检测字段 0 个”，紧挨着
                “解析状态 解析完成”和已经列出字段的“安全解析结果”，读起来自相矛盾。 */}
            {selected.parserType ? (
              <div><dt>解析器</dt><dd>{selected.parserType}</dd></div>
            ) : null}
            {selected.observedFieldNames.length ? (
              <div><dt>已检测字段</dt><dd>{selected.observedFieldNames.length} 个</dd></div>
            ) : null}
          </dl>
          {selected.parseStatus === 'ERROR' && selected.observedFieldNames.length ? (
            <section className="infrastructure-detail-section">
              <Typography.Title level={5}>已检测字段名</Typography.Title>
              <Typography.Text type="secondary">
                仅展示配置键名，不读取或显示对应值；用于判断字段别名和配置结构是否已适配。
              </Typography.Text>
              <Space size={[4, 4]} wrap>
                {/* R160 视觉分层示范接入：配置键名是机器串，裸 antd Tag 走默认灰底
                    与周边分层断档——收编跨页原语 .infra-code-chip（mono + bg-code 柔底，
                    与来源 hex/链接地址同读法），不再各说各话。 */}
                {selected.observedFieldNames.map((field) => (
                  <span key={field} className="infra-code-chip">{field}</span>
                ))}
              </Space>
            </section>
          ) : null}
          <section className="infrastructure-detail-section">
            <Typography.Title level={5}>安全解析结果</Typography.Title>
            {detailEntries.length ? (
              <dl className="infrastructure-detail-list">
                {detailEntries.map(([field, value]) => (
                  <div key={field}>
                    <dt>{connectionDetailLabel(field)}</dt>
                    {/* 解析字段值是机器值（端点/账号/参数串），套 renderSafeDetailValue
                        三件套（mono code+复制钮；空值/脱敏无钮走 opacity .55 弱化档，
                        detail-drawer.css :not(:has(.ant-btn))）——同款此前仅 nacos tab 有。 */}
                    <dd>{renderSafeDetailValue(maskedDetailValue(selected, field, value), connectionDetailLabel(field), '-', true)}</dd>
                  </div>
                ))}
              </dl>
            ) : (
              <div className="connection-detail-empty">
                <Typography.Text type="secondary">
                  {selected.parseStatus === 'METADATA_ONLY'
                    ? '该连接只返回安全元数据'
                    : '没有可安全展示的解析字段'}
                </Typography.Text>
              </div>
            )}
          </section>
          <section className="infrastructure-detail-section connection-verification-history">
            <div className="connection-verification-history-heading">
              <div>
                <Typography.Title level={5}>验证记录</Typography.Title>
                <Typography.Text type="secondary">
                  历史结论用于识别近期变化，不替代本轮实时只读验证。
                </Typography.Text>
              </div>
              <Button
                aria-label="刷新验证记录"
                type="text"
                size="small"
                icon={<ReloadOutlined />}
                loading={historyLoading}
                onClick={() => void loadVerificationHistory(selected.connectionId)}
              />
            </div>
            {historyLoading ? (
              <InlineLoading className="connection-verification-history-loading" text="正在加载验证记录" />
            ) : null}
            {!historyLoading && historyLoadFailed ? (
              <Alert
                type="warning"
                showIcon
                title="验证记录加载失败"
                description="实时只读验证不受影响，可稍后重试历史查询。"
                action={(
                  <Button
                    size="small"
                    onClick={() => void loadVerificationHistory(selected.connectionId)}
                  >
                    重试
                  </Button>
                )}
              />
            ) : null}
            {/* 2.0.41 空态瘦身(用户实测"暂无验证历史不知道有什么用"):
                无记录不再渲染大块 Alert——单行次要文字即可,把空间还给真正的内容 */}
            {!historyLoading && !historyLoadFailed && historyPresentation ? (
              historyPresentation.kind === 'empty' ? (
                <Typography.Text type="secondary">
                  尚未执行过只读验证——验证结论会在此沉淀为历史记录
                </Typography.Text>
              ) : (
                <Alert
                  type={historyPresentation.kind === 'ready' ? 'info' : 'warning'}
                  showIcon
                  title={historyPresentation.title}
                  description={historyPresentation.description}
                />
              )
            ) : null}
            {!historyLoading && verificationHistory?.records.length ? (
              <div
                className={`connection-verification-history-list${historyExpanded ? ' is-expanded' : ''}`}
              >
                {(historyExpanded ? verificationHistory.records : verificationHistory.records.slice(0, 10)).map((record, index) => (
                  <article
                    className="connection-verification-history-item"
                    key={`${record.verifiedAt}-${index}`}
                  >
                    <div className="connection-verification-history-item-heading">
                      <SemanticTag tone={connectivityTone(record.connectivityStatus)}>
                        {/* 色盲冗余色标（见 connectivityDotClass 注释）；aria-hidden：读屏走标签文字 */}
                        <i className={connectivityDotClass(record.connectivityStatus)} aria-hidden="true" />
                        {connectionConnectivityLabel(record.connectivityStatus)}
                      </SemanticTag>
                      <Typography.Text type="secondary">
                        {formatDateTime(record.verifiedAt)}
                      </Typography.Text>
                    </div>
                    <dl>
                      <div>
                        <dt>结论</dt>
                        <dd>{connectionHealthReasonText(record) || '验证通过'}</dd>
                      </div>
                      <div>
                        <dt>耗时</dt>
                        <dd>{formatDuration(record.latencyMs)}</dd>
                      </div>
                      <div>
                        <dt>来源</dt>
                        <dd>{displayValue(record.sourceLabel)}</dd>
                      </div>
                    </dl>
                  </article>
                ))}
                {/* 数据已在手（records 全量加载），只列 10 条 + max-height 280 内滚都是
                    排版决定——必须给展开出口，否则读者会以为只有这 10 条/滚动区就是全部
                    （同 MCP callsMini 判例）。≤10 条时计数出口没意义，但 280px 上限仍会
                    裁掉约第 3 条以后的内容——出口保留，只换文案。展开态跨会话记忆
                    （见 state 声明处注释）。
                    波15 W-B4：出口钮换范式 B（ResourceDistributionDrawers 矩阵行基准）——
                    antd Button text/small + 双向 title。mcp-link-button 是 MCP 页主色的
                    跨域借用，退役；「收起（只列前 10 条）」的括注进 title，文案归一
                    「显示全部 N 条 / 收起」「展开（不限高）/ 收起」。 */}
                <Button
                  type="text"
                  size="small"
                  aria-expanded={historyExpanded}
                  title={historyExpanded
                    ? '收起，恢复只列前 10 条（280px 内滚）'
                    : (verificationHistory.records.length > 10
                      ? `展开全部 ${verificationHistory.records.length} 条记录，高度不限`
                      : '展开，解除 280px 高度上限')}
                  onClick={toggleHistoryExpanded}
                >
                  {historyExpanded
                    ? '收起'
                    : (verificationHistory.records.length > 10
                      ? `显示全部 ${verificationHistory.records.length} 条`
                      : '展开（不限高）')}
                </Button>
              </div>
            ) : null}
          </section>
        </div>
      ),
    },
  ] : [];

  // 工具栏 41 个 props 的装配收在一处：页面里只出现一次「工具栏需要什么」。
  // 两个插槽（KPI/健康带、列表控制）留在页面渲染——它们是 UI，不是数据。
  const toolbarProps = useConnectionToolbarProps({
    leadingSlot: null,
    listControlsSlot: null,
    selection,
    selectionCount,
    dispatchSelection,
    query,
    filterChips,
    overflowFilterCount,
    replaceQuery,
    updateArrayFilter,
    removeChip,
    applyKeyword,
    familySegmentOptions,
    familySegmentValue,
    suggestKeyword,
    setSuggestKeyword,
    suggestOptions,
    toggleSuggest,
    setPaletteOpen,
    options,
    optionsLoading: !listLoadedOnce && !listLoadFailed,
    facets,
    facetSelectOptions,
    selectOptions,
    credentialStatusFilterOptions: CREDENTIAL_STATUS_FILTER_OPTIONS,
    credentialStatusLabels: CREDENTIAL_STATUS_LABELS,
    savedViewsState: {
      savedViews,
      savedViewName,
      setSavedViewName,
      savingView,
      savedViewsLoading,
      savedViewsFailed,
      reloadSavedViews,
      applySavedView,
      removeSavedView,
      confirmSaveView,
    },
    labels: {
      environment: connectionEnvironmentLabel,
      product: connectionProductLabel,
      provider: connectionProviderLabel,
      connectivity: connectionConnectivityLabel,
      status: connectionStatusLabel,
    },
  });
  if (!sessionToken) {
    return (
      <div className="page-panel infrastructure-connections-page">
        <ConsoleSessionGate />
      </div>
    );
  }

  return (
    <div className="page-panel infrastructure-connections-page">
      <ConnectionPageChrome
        // 2026-11-19 R36：页面反馈已走 NoticeHost，antd message 容器退役——
        // Chrome 的插槽（ReactNode）传 null 保持其 props 契约不变（锁外组件）。
        contextHolder={null}
        sessionExpired={sessionExpired}
        socketOffline={socketOffline}
        dismissedBanners={dismissedBanners}
        dismissBanner={dismissBanner}
        fromTarget={fromTarget}
        fromBannerDismissed={fromBannerDismissed}
        setFromBannerDismissed={setFromBannerDismissed}
        navigate={navigate}
        loading={loading}
        listLoadFailed={listLoadFailed}
        listLoadErrorReason={listLoadErrorReason}
        listLoadedOnce={listLoadedOnce}
        socketConnected={socketConnected}
        longJobActive={longJobActive}
        canRefreshConnections={canRefreshConnections}
        jobStarting={jobStarting}
        refreshPermission={REFRESH_PERMISSION}
        snapshotBanner={snapshotBanner}
        hideDegradedBanner={!chromeCollapsed}
        unavailableConfiguredSources={unavailableConfiguredSources}
        pendingExpanded={pendingExpanded}
        verifyPercent={verifyPercent}
        verificationTally={verificationTally}
        lastRunFailedCount={lastRunFailedCount}
        filterVerifyBlockedReason={filterVerifyBlockedReason}
        pageVerifyBlockedReason={pageVerifyBlockedReason}
        verifyCurrentFilter={verifyCurrentFilter}
        verifyCurrentPage={verifyCurrentPage}
        showVerificationFailures={showVerificationFailures}
        detailedProgressVisible={detailedProgressVisible}
        progress={progress}
        currentStageProgress={currentStageProgress}
        progressStageLabels={PROGRESS_STAGE_LABELS}
        reasonText={connectionReasonText}
        genericReasonText={connectionGenericReasonText}
        cancelLongJob={() => void cancelLongJob()}
        onReload={() => void loadConnections()}
        onRefreshSources={() => void startLongJob('REFRESH')}
      />
      {jobOutcome && !(jobOutcome.tone === 'success' && snapshotExpired) ? (
        <section
          className="connection-job-outcome"
          data-tone={jobOutcome.tone}
          aria-label="最近基础设施任务结果"
        >
          <div className="connection-job-outcome-copy">
            <div className="connection-job-outcome-heading">
              <SemanticTag tone={jobOutcome.tone === 'success'
                ? 'success'
                : (jobOutcome.tone === 'error' ? 'error' : 'warning')}
              >
                {jobOutcome.title}
              </SemanticTag>
              <Typography.Text type="secondary">{jobOutcome.description}</Typography.Text>
            </div>
            {progress.reasonCode ? (
              <Typography.Text type="secondary">
                {connectionReasonText(progress.reasonCode) || connectionGenericReasonText}
              </Typography.Text>
            ) : null}
          </div>
          {jobOutcome.retryAction ? (
            <Button
              size="small"
              icon={<ReloadOutlined />}
              disabled={!socketConnected || longJobActive
                || (jobOutcome.retryAction === 'VERIFY'
                  && (snapshotExpired || !retryVerificationTarget))}
              onClick={() => {
                if (jobOutcome.retryAction === 'VERIFY' && retryVerificationTarget) {
                  void startLongJob('VERIFY', retryVerificationTarget);
                  return;
                }
                void startLongJob('REFRESH');
              }}
            >
              按原范围重试
            </Button>
          ) : (
            <Button size="small" onClick={resetProgress}>
              关闭
            </Button>
          )}
        </section>
      ) : null}

      {/* 2.0.22 深度重构：文字墙概览 → KPI 卡片行（数字大标签小，一眼分级）。
          2.0.28 口径如实化：五卡统计的是本页 records（服务端未提供筛选范围分类聚合），
          第一卡直接标「本页连接」，页/总范围说明并入其 tooltip——此前第一卡与分段器
          「全部 (289)」两套口径并存互相打架。
          结论句保留为总量卡 hover tooltip（不丢信息，只降噪音）。 */}
      {/* 质感轮：三页统一页头身份——20px 标题 + 12px 副题；口径说明紧贴标题 */}
      <ConnectionPageMasthead
        title="连接中心"
        subtitle="检索、验证并安全复制所有环境的连接配置"
        policyTooltip="连接配置目录：来自已登记来源的快照解析；验证与刷新均为只读操作，生产凭据永不展示、复制或导出"
        chromeCollapsed={chromeCollapsed} onToggleChrome={toggleChrome}
      />
      <ConnectionViewSwitch value={connectionView} onChange={changeConnectionView} />
      {connectionView === 'list' ? (
      <ToolbarFilters
        {...toolbarProps}
        leadingSlot={chromeCollapsed ? null : (
          <>
            <ConnectionKpiRow
              overviewConclusion={overviewConclusion}
              overviewScope={overviewScope}
              records={records}
              scopeSummary={scopeSummary}
              workbenchSummary={workbenchSummary}
              total={total}
              loaded={listLoadedOnce}
            />
            <ConnectionHealthBand
              loaded={listLoadedOnce}
              loadFailed={listLoadFailed}
              sourceOk={availableSourceCount}
              sourceTotal={configuredSourceCount}
              failedEnvironments={failedEnvironments}
              snapshotLabel={snapshotBandLabel}
              snapshotDetail={listLoadedOnce ? connectionSnapshotFreshnessText({
                lastRefreshText: formatDateTime(lastSuccessfulRefreshAt),
                expiresText: formatDateTime(cacheExpiresAt),
                snapshotExpired,
              }) : undefined}
              reachableCount={verificationTally.reachable}
              failedCount={verificationTally.failed}
              totalCount={records.length}
              pendingCount={verificationTally.pending}
              pendingExpanded={pendingExpanded}
              onTogglePending={() => setPendingExpanded((expanded) => !expanded)}
              onRefresh={() => void startLongJob('REFRESH')}
              refreshDisabled={sessionExpired || !socketConnected || longJobActive}
              refreshHidden={!canRefreshConnections}
              refreshHint={connectionRefreshHint({ sessionExpired, socketConnected, longJobActive, snapshotExpired })}
            />
          </>
        )}
        listControlsSlot={(
          <ConnectionListControls
            applyColumnPreset={applyColumnPreset}
            applyTableDensity={applyTableDensity}
            dispatchSelection={dispatchSelection}
            exportTable={exportTable}
            exportDbxConfig={() => void exportDbxConfig()}
            autoRefreshSec={autoRefreshSec}
            setAutoRefreshSec={setAutoRefreshSec}
            frozenFilterChanged={frozenFilterChanged}
            hasActiveFilters={hasActiveFilters}
            resetFilters={resetFilters}
            resetColumnWidths={resetColumnWidths}
            resetTablePrefs={resetTablePrefs}
            selection={selection}
            selectionCount={selectionCount}
            tablePrefs={tablePrefs}
            toggleColumnVisibility={toggleColumnVisibility}
            visibleColumnKeys={visibleColumnKeys}
          />
        )}
      />
      ) : null}
      {/* 2026-11-18 修复生产白屏：批量条的 onInvalidate 原写 `resetPreflight`，但页面里
          根本没有这个标识符——**勾选任意一行**（selectionCount 变真、批量条开始渲染）就会
          求值它 → Uncaught ReferenceError → 整页白屏（生产实测：勾选前 bodyLen 3545、勾选后 0）。
          onInvalidate 的语义是「导出格式/凭据等任一改动都要让预检失效」，对应动作即清空预检结果。 */}
      {selectionCount && connectionView === 'list' ? (
        <ConnectionBatchBar
          selection={selection}
          selectionCount={selectionCount}
          selectionMode={selection.mode === 'FILTER_ALL' ? 'FILTER_ALL' : 'PAGE'}
          records={records}
          total={total}
          snapshotVersion={snapshotVersion}
          snapshotExpired={snapshotExpired}
          preflightLoading={preflightLoading}
          exporting={exporting}
          includeCredentials={includeCredentials}
          deduplicationMode={deduplicationMode}
          preferredProvider={preferredProvider}
          providerSelectionMode={providerSelectionMode}
          exportFamily={exportFamily}
          templateFamilyLabels={CONNECTION_TEMPLATE_FAMILY_LABELS}
          providerOptions={selectOptions(options.providerTypes, connectionProviderLabel)}
          providerLabel={connectionProviderLabel}
          providerStrategyDescription={localDebugProviderStrategyDescription}
          selectedEnvironmentSegments={selectedEnvironmentSegments}
          selectedProductSegments={selectedProductSegments}
          selectedVerificationTarget={selectedVerificationTarget}
          selectedLoadedRecords={selectedLoadedRecords}
          verifyBlockedReason={batchVerifyBlockedReason}
          exportBlockedReason={batchExportBlockedReason}
          jobStarting={jobStarting}
          onSelectionModeChange={(mode) => {
            if (mode === 'FILTER_ALL') {
              dispatchSelection({
                type: 'SELECT_FILTER_ALL',
                filter: query,
                snapshotVersion,
                matchedCount: total,
              });
            } else {
              dispatchSelection({
                type: 'SELECT_PAGE',
                connectionIds: records.map((record) => record.connectionId),
              });
            }
          }}
          onIncludeCredentialsChange={setIncludeCredentials}
          onDeduplicationModeChange={setDeduplicationMode}
          onPreferredProviderChange={(value) => {
            setPreferredProvider(value);
            if (!value) {
              setProviderSelectionMode('PREFER_WITH_FALLBACK');
            }
          }}
          onProviderSelectionModeChange={setProviderSelectionMode}
          onExportFamilyChange={setExportFamily}
          onOpenFieldCopy={openFieldCopyDialog}
          onCopyCoordinates={(targets) => void copySafeCoordinates(targets)}
          onVerifySelected={() => {
            if (!selectedVerificationTarget) return;
            void startLongJob('VERIFY', selectedVerificationTarget);
          }}
          onPreflight={() => void runPreflight()}
          onClear={() => dispatchSelection({ type: 'CLEAR' })}
          onInvalidate={() => setPreflight(null)}
        />
      ) : null}

      {connectionView === 'list' ? (
      <ConnectionTableRegion
        regionRef={tableRegionRef}
        loading={loading}
        listLoadedOnce={listLoadedOnce}
        listLoadFailed={listLoadFailed}
        keepTableVisible={Boolean(snapshotBanner.keepTableVisible)}
        searchOpen={searchOpen}
        searchKw={searchKw}
        searchActive={searchActive}
        searchHitCount={searchHitIds.size}
        searchOnlyMatches={searchOnlyMatches}
        searchCapped={searchCapped}
        hitIndex={hitIdx}
        onSearchKwChange={onSearchKwChange}
        onSearchOnlyMatchesChange={setSearchOnlyMatches}
        onSearchPrev={onHitPrev}
        onSearchNext={onHitNext}
        onSearchClose={() => { resetSearchKw(); setSearchOpen(false); }}
        rowMenu={ctxMenu}
        onRowMenuClose={() => setCtxMenu(null)}
        columnMenu={colMenu}
        onColumnMenuClose={() => setColMenu(null)}
        columnMenuItems={columnMenuItems}
        resolveRowIdentity={resolveRowIdentity}
        copySafeDetailValue={copySafeDetailValue}
        onOpenFromMenu={(record) => setSelected(record)}
        columns={columnsKeyboard}
        dataSource={visibleSource}
        rowSelection={rowSelection}
        density={tablePrefs.density}
        refetching={loading && listLoadedOnce}
        hitCurrentRow={hitCurrentRow}
        sortLabel={tableSort
          ? `当前按「${TABLE_SORT_FIELD_LABELS[tableSort.field]}」${tableSort.order === 'ascend' ? '升序' : '降序'}排列（服务端排序，跨页一致）`
          : null}
        emptyState={emptyState}
        keyword={query.keyword ?? null}
        selectionCount={selectionCount}
        onReload={() => void loadConnections()}
        onResetFilters={resetFilters}
        onSearchInResourceLocator={(kw) => navigate(buildConnectionToResourceUrl({ keyword: kw }))}
        onRefreshSources={canRefreshConnections ? () => void startLongJob('REFRESH') : undefined}
        refreshSourcesDisabled={sessionExpired || !socketConnected || longJobActive}
        refreshSourcesHint={connectionRefreshHint({ sessionExpired, socketConnected, longJobActive, snapshotExpired })}
        onSortChange={applyTableSort}
        onOpenDetails={openDetails}
        onOpenDiagnostics={openDiagnostics}
        onContextMenu={(event, record) => {
          event.preventDefault();
          setCtxMenu({ x: event.clientX, y: event.clientY, record });
        }}
        onCopyRowJson={copyRowJson}
        onClearSelection={() => dispatchSelection({ type: 'CLEAR' })}
        total={total}
        pageNum={pageNum}
        pageSize={pageSize}
        pageSizeOptions={CONNECTION_PAGE_SIZE_OPTIONS}
        pageSizeStorageKey={CONNECTION_PAGE_SIZE_STORAGE_KEY}
        onPageSizeChange={changePageSize}
        onPageChange={(page) => {
          goPage(page);
          void loadConnections(queryRef.current, page, pageSize);
        }}
      />
      ) : (
        <ConnectionInstancesPanel
          options={options}
          onOpenConnection={openDetails}
        />
      )}

      <ConnectionDrawerHost
        detail={{
          refreshPermission: REFRESH_PERMISSION,
          closeDetails,
          copySafeCoordinates,
          copySafeDetailValue,
          drawerDecision,
          drawerOpen,
          drawerPrimaryAction,
          drawerStatusText,
          drawerStatusTooltip,
          drawerStatusTone,
          drawerTabs,
          drawerVerificationTarget,
          drawerVerifyBlockedReason,
          exportFamily,
          exportOne,
          jobStarting,
          longJobActive,
          // 2026-11-19 R36：DetailDrawer（锁外）仍按 messageApi.info 形态消费，
          // 这里换成按 notify 实现的适配对象（见组件顶部 drawerNotifyApi）。
          messageApi: drawerNotifyApi,
          openConnectionInResourceLocator,
          openRedisKeyProbe,
          preflight,
          safeEndpointSummary,
          selected,
          selectionCount,
          snapshotExpired,
          socketConnected,
          startLongJob,
          verifyOne,
        }}
        redisProbe={{
          closeRedisKeyProbe,
          probeElapsedMs,
          probeError,
          probeKey,
          probeLoading,
          probePresentation,
          probeResult,
          probeTarget,
          runRedisKeyProbe,
          safeEndpointSummary,
          setProbeElapsedMs,
          setProbeError,
          setProbeKey,
          setProbeResult,
        }}
        fieldCopy={{
          copyFieldOptions: CONNECTION_COPY_FIELD_OPTIONS,
          copySafeFields,
          fieldCopyFields,
          fieldCopyOpen,
          fieldCopyRecords,
          setFieldCopyFields,
          setFieldCopyOpen,
          setFieldCopyRecords,
          copyingFields,
        }}
        exportPanel={{
          preflightOpen,
          setPreflightOpen,
          preflight,
          setPreflight,
          preflightError,
          runPreflight,
          exporting,
          cancelExport,
          includeCredentials,
          snapshotExpired,
          confirmAndExport,
          preflightSummary,
          preflightReasons,
          preflightProviderBreakdown,
          preflightProviderExclusionGuidance,
          selectedTemplateTargets,
          preflightCategories: PREFLIGHT_CATEGORIES,
          preflightCategoryLabels: PREFLIGHT_CATEGORY_LABELS,
        }}
      />
      <ConnectionCommandPalette
        open={paletteOpen}
        onClose={() => setPaletteOpen(false)}
        currentQuery={query}
        onToggleFilter={(field: FilterField, value: string) => replaceQuery(toggleFilterChip(query, field, value))}
        onRunCommand={runPaletteCommand}
        onOpenItem={openPaletteItem}
        searchFn={(keyword) => searchInfrastructure(keyword)}
        suggestFn={(keyword) => suggestConnectionFacets(keyword)}
        searchOnlyMatches={searchOnlyMatches}
        autoRefreshSec={autoRefreshSec}
        records={records}
        onRecordRecentObject={(objectType, objectKey) => {
          void recordRecentObject(objectType, objectKey).catch(() => undefined);
        }}
        navigate={navigate}
      />
</div>
  );
}
