import { Space, Typography } from 'antd';
import { widthOf } from './connectionTablePrefs';
import { handleResizeKeydown } from '../../utils/resizeKeydown';
import { firstSortDirection } from '../../components/console/tableKit';
import type { TableProps } from 'antd';
import { useCallback, useEffect, useMemo, useReducer, useRef, useState } from 'react';
// react-router 经 vite alias 指向 shell/reactRouterShim：BrowserRouter 语义的
// navigate('/infrastructure/...') 由 shim 落成壳 hash + 真实 search。
import { useNavigate } from 'react-router';
import { copyInfrastructureSecret, DbxExportDeniedError, downloadDbxConfig, downloadDbxConfigAuthorized, downloadInfrastructureExport, fetchConnectionsPage, fetchDbxExportAuthorization, saveSavedView, suggestConnectionFacets, getInfrastructureVerificationHistory, InfrastructureExportError, probeRedisKey, revealInfrastructureSecret, type InfrastructureConnectionPageQuery, type InfrastructureSuggestVO } from '../../api/infrastructure';
import { queryClient } from '../../api/queryClient';
import { connectionsPageQueryOptions } from './connectionsQueries';
import { formatDbxIpDeniedNotice, isDbxExportDeniedByIp, isDbxScopeBlockedByIp, resolveDbxAuthorizationIpAllowed } from '../../api/dbxExportPolicy';
import { isRequestCancelled } from '../../api/apiError';
import type { ConnectionFacets, InfrastructureConnectionListVO, InfrastructureConnectionJobVO, InfrastructureConnectionOptionsVO, InfrastructureConnectionQuery, InfrastructureConnectionSourceStatusVO, InfrastructureConnectionVO, InfrastructureVerificationHistoryResultVO, InfrastructureExportDeduplicationMode, InfrastructureExportPreflightVO, InfrastructureExportRequest, InfrastructureProviderSelectionMode, InfrastructureTemplateKey, RedisKeyProbeResult } from '../../api/infrastructure';
import { confirmAction } from '../../components/confirmAction';
import { type ConsoleSortState, type ConsoleTableColumn } from '../../components/table/ConsoleTable';
// 2026-11-19 R36：连接页反馈收口 notify 单源（sonner Toaster）。为什么：antd useMessage
// 的 messageApi 每次渲染都是新对象（见下方白屏事故链），而 notify 是模块级函数、
// 引用恒定——依赖数组从此不再需要为它写 ref 镜像或防抖注释。
import { notify } from '../../components/notice';
import { useAutoRefreshX } from '../../hooks/useAutoRefreshX';
import { usePageHotkeys } from '../../hooks/usePageHotkeys';
import { toCsv, toJson, toMarkdown, downloadText, downloadXlsx } from '../table-align/tableExport';
import { useAuthStore } from '../../store/auth';
import { useServerPagination } from '../../hooks/useServerPagination';
import { useSessionDismissedBanners } from '../../hooks/useSessionDismissedBanners';
import { useSavedViews } from '../../hooks/useSavedViews';
import { queryFromSavedView } from './savedViewsView';
import { savedViewNotifier, type SavedViewsFeedback } from '../savedViewsFeedback';
import { useConnectionLongJob, type LongJobSink } from '../../hooks/useConnectionLongJob';
import { useConnectionViewSwitch } from './connectionViewSwitch';
import { useConnectionToolbarProps } from '../../hooks/useConnectionToolbarProps';
import { useConnectionSecretGate } from '../../hooks/useConnectionSecretGate';
import { useConnectionSnapshotExpiry } from '../../hooks/useConnectionSnapshotExpiry';
import { useConnectionSecretActions, type SecretActionsFactoryDependencies } from '../../hooks/useConnectionSecretActions';
import { buildConnectionColumnRenderers, CONNECTION_TO_CONFIG_FROM, type ConnectionColumnRenderers } from './connectionColumnRenderers';
import { isConnectionRefreshSignal, useInfraStatusStream } from '../../utils/infraStatusStream';
import { pageFromParams } from '../../hooks/useServerPagination';
import { useChromeCollapse } from '../../hooks/useChromeCollapse';
import { useMediaQuery } from '../../hooks/useMediaQuery';
import { usePageUrlParamSync } from '../../hooks/usePageUrlParamSync';
import { copyWithManualFallback, copyWithToast, UNVERIFIED_COPY_HINT } from '../../utils/manualCopy';
import { exportDateStamp, formatEpochMillis } from '../../utils/datetime.ts';
import { saveBlob } from '../table-align/tableExport';
import { getUserEventConnectionState, onStatusChange, requestUserEvent, subscribeUserEvent } from '../../socket/infraSocket';
import { requestFailureReason } from '../../utils/requestFailure';
import type { RevealedSecretState } from './connectionSecretActions';
import { connectionArchitectureLabel, connectionBatchActionBlockedReason, connectionConnectivityLabel, connectionEnvironmentLabel, connectionProviderLabel, connectionReasonText, redisKeyProbePresentation, redisProbeFailureText, wsActionErrorPresentation } from './connectionCapabilities';
import { connectionSelectionReducer, emptyConnectionSelection, frozenSelectionDroppedBySnapshot, selectedConnectionCount } from './connectionSelection';
import { buildInfrastructureSelectionRequest, infrastructureExportFailureText, infrastructureExportSuccessText, infrastructurePreflightSummary, saveInfrastructureExport, summarizeInfrastructurePreflightReasons } from './connectionExportWorkflow';
import { connectionJobOutcome, connectionProgressReducer, connectionSnapshotBanner, emptyConnectionProgress, jobStatusSyncEvent, parseConnectionProgressEvent, type InfrastructureConnectionProgressEvent } from './connectionProgress';
import { currentPageVerificationTarget, filteredVerificationTarget, rebaseVerificationTarget } from './connectionWorkbenchGuidance';
import type { ConnectionVerificationTarget } from './connectionWorkbenchGuidance';
import { CONNECTION_TEMPLATE_TARGETS, ConnectionTemplateFamily, templateFamilyOf, connectionTemplateTargetById } from './connectionTemplateView';
import type { ConnectionTemplateTarget } from './connectionTemplateView';
import { localDebugProviderBreakdown, localDebugProviderExclusionGuidance } from './connectionLocalDebugPlan';
import { DEFAULT_CONNECTION_COPY_FIELDS, buildSafeConnectionFieldCopy } from './connectionTableActions';
import type { ConnectionCopyField } from './connectionTableActions';
import { activeConnectionFilterLabels, buildSafeNacosCoordinates, canCopy, canReveal, connectionCredentialPresentation, connectionEmptyState, connectionNamespaceIdentity, connectionOverviewConclusion, connectionOverviewScope, connectionProductLabel, connectionHealthRowPresentation, connectionRowIdentityResolver, connectionStatusLabel, connectionVerificationTally, snapshotRotationNotice, summarizeConnections, summarizeConnectionWorkbench } from './connectionsView';
import { buildConnectionFamilySegmentOptions } from '../../pages/familySegmentOptions';
import { DEFAULT_COLUMNS, applyPreset, mergeColumnPrefs, readPreset, visibleColumns } from './connectionTablePrefs';
import { withPageSizeParam } from './connectionPager';
import type { TablePrefs } from './connectionTablePrefs';
import { readTablePrefs, useConsolePrefsStore } from '../../store/consolePrefs.ts';
import { buildColumnMenuItems } from '../table-align/columnMenu';
import { useColumnPrefs } from '../table-align/useColumnPrefs';
import { applyColumnOrder } from '../tablePrefs';
import { buildConfigCenterUrl, buildConnectionToResourceUrl, buildPlatformLinksUrl, parseConnectionUrlQuery, postCrossModuleNavToHost } from '../../pages/crossModuleNav';
import { filterChipItemsOf, removeFilterChip, suggestMenuItems, toggleFilterChip, type FilterChipItem, type SuggestMenuItem } from './filterChipsView';
import { buildConnectionColumns, CONNECTION_SORT_FIELD_BY_COLUMN_KEY, connectionSortToConsoleSort } from './connectionColumns';
import { type PaletteCommand, type PaletteResultItem } from '../../pages/commandPaletteView';
import { chipsOfQuery, searchOfChips } from '../../search/filterState.ts';
import { isSecretExpired, remainingSeconds } from '../../pages/secretVisibility';
import { safeEndpointSummary } from './connectionColumnRenderers';
import { VERIFICATION_FAILED_CONNECTIVITY_STATUSES, createExportRequestId, displayValue, distributionSegments, facetSelectOptions, queryFingerprint, selectOptions } from './connectionPagePresentation';
import {
  CONNECTION_URL_KEYS,
  CREDENTIAL_STATUS_FILTER_OPTIONS,
  CREDENTIAL_STATUS_LABELS,
  CancelledListLoad,
  ConnectionArrayFilterField,
  EMPTY_OPTIONS,
  REFRESH_PERMISSION,
  TABLE_PREFS_STORAGE_KEY,
  TABLE_SORT_KIND,
  TableSortState,
  readInitialPageSize,
} from './connectionPageModel';

export function useConnectionsPage(active: boolean) {
  /* 2026-11-19 R36：本页反馈已全部收口 notify 单源（sonner Toaster 承载），antd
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
  const permissionsLoaded = useAuthStore((state) => state.permissionsLoaded);
  const permissionsFailed = useAuthStore((state) => state.permissionsFailed);
  const authReady = active && Boolean(sessionToken.trim()) && !sessionExpired && permissionsLoaded && !permissionsFailed;
  const [dbxExportIpAllowed, setDbxExportIpAllowed] = useState(true);
  useEffect(() => {
    if (!sessionToken || sessionExpired) {
      return;
    }
    let cancelled = false;
    const controller = new AbortController();
    fetchDbxExportAuthorization({ suppressGlobalError: true, signal: controller.signal })
      .then((status) => {
        if (cancelled || !status) {
          return;
        }
        setDbxExportIpAllowed(resolveDbxAuthorizationIpAllowed(status));
      })
      .catch(() => undefined);
    return () => {
      cancelled = true;
      controller.abort();
    };
  }, [sessionToken, sessionExpired]);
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
  const [tablePrefs, setTablePrefs] = useState<TablePrefs>(() => (
    readTablePrefs(TABLE_PREFS_STORAGE_KEY, mergeColumnPrefs) ?? mergeColumnPrefs(null)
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
  const [ctxMenu, setCtxMenu] = useState<{ x: number; y: number; record: InfrastructureConnectionVO } | null>(null);
  // 行身份解析提前到搜索/导出链之前：连接名列的扫描与导出文本需要 identity
  const resolveRowIdentity = useMemo(
    () => connectionRowIdentityResolver(records),
    [records],
  );
  const searchCols = useMemo(
    () => tablePrefs.columns.filter(c => c.visible).map(c => c.key),
    [tablePrefs],
  );
  /* 「所见即所搜/所导」：格式化列的扫描/导出文本与其 render 展示文案同源，供 ConsoleTable
     内置查找（findTextOf）与表数据导出共用，避免按原始枚举码或连接 ID 哈希漏检。 */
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
  const findTextOf = useCallback(
    (row: InfrastructureConnectionVO) => [
      ...searchCols.map((col) => String(searchGetText(row, col) ?? '')),
      row.healthReasonText ?? '',
    ].join(' '),
    [searchCols, searchGetText],
  );
  const [autoRefreshSec, setAutoRefreshSec] = useState(0);
  useAutoRefreshX({
    intervalSec: autoRefreshSec,
    tick: () => void loadConnections(queryRef.current, pageNumRef.current, pageSizeRef.current),
    guard: () => !loading,
    active,
  });
  /*
   * DBX 一键导入配置（2026-11-24）：全部去重后的连接导出成 DBX 原生可直导的 JSON。
   * 文件不含密码、生产连接只读；跳过项由后端给理由，这里只报「导出 N / 跳过 M」。
   */
  const exportDbxConfig = useCallback(async (scope: 'all' | 'non-production' = 'all') => {
    if (isDbxScopeBlockedByIp(scope, dbxExportIpAllowed)) {
      notify(formatDbxIpDeniedNotice(scope), { tone: 'warning' });
      return;
    }
    notify(scope === 'all'
      ? '正在生成 DBX 连接配置（生产行需超管授权，OAuth 自动完成）…'
      : '正在生成 DBX 连接配置（仅测试环境）…');
    try {
      // 全量优先：被要求生产授权时自动走 OAuth（authorize → token → 重试），
      // 用户视角仍是一次点击；仅测试域是显式降级入口，不混淆两种产物。
      const result = scope === 'all'
        ? await downloadDbxConfigAuthorized()
        : await downloadDbxConfig(undefined, { scope: 'non-production' });
      // 2026-12-02 落盘单源：撤销延后 30s 的纪律已收进 saveBlob（慢内核不取消下载）。
      saveBlob(result.filename, result.blob);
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
        if (isDbxExportDeniedByIp(error)) {
          setDbxExportIpAllowed(false);
          notify(formatDbxIpDeniedNotice(scope, error.message), { tone: 'warning' });
          return;
        }
        // 生产导出被拒（非 IP 原因，例如缺超管/需签名）：给出可行动路径。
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
  }, [dbxExportIpAllowed]);

  const exportTable = useCallback((fmt: 'csv' | 'json' | 'md' | 'xlsx') => {
    const head = ['connectionId', ...searchCols];
    const rows = records.map(r => head.map((col) => searchGetText(r, col)));
    const stamp = exportDateStamp();
    if (fmt === 'csv') downloadText(`connections-${stamp}.csv`, toCsv(head, rows), 'text/csv', { bom: true });
    else if (fmt === 'json') downloadText(`connections-${stamp}.json`, toJson(head, rows), 'application/json');
    else if (fmt === 'md') downloadText(`connections-${stamp}.md`, toMarkdown(head, rows), 'text/markdown');
    else downloadXlsx(`connections-${stamp}.xlsx`, [
      { name: 'connections', head, rows },
      // 二百四十四批（H 批）：meta 页对位 es ResultTable 双页口径——文件自述来源可审计
      { name: 'meta', head: ['key', 'value'], rows: [
        ['导出时间', formatEpochMillis(Date.now())],
        ['页面', '连接中心'],
        ['关键词', query.keyword ?? ''],
        ['行数', String(records.length)],
        ['可见列', head.join(',')],
      ] },
    ]);
  }, [query, records, searchCols, searchGetText]);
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
      const params: InfrastructureConnectionPageQuery = {
        ...nextQuery,
        pageNum: page,
        pageSize: size,
        sortBy: sort?.field,
        sortOrder: sort?.order === 'ascend' ? 'asc' : 'desc',
        // 2026-11-23：翻页不重复携带全量选项值域；首屏/筛选变更（page=1）才要。
        includeOptions: page === 1,
      };
      const query = connectionsPageQueryOptions(params);
      return await queryClient.fetchQuery({
        ...query,
        staleTime: 30_000,
        queryFn: ({ signal: querySignal }) => fetchConnectionsPage(params, AbortSignal.any([signal, querySignal])),
      });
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
    // 2.0.426 容错：宿主/中间层偶发返回不完整负载（records 缺键）时页面不应整片白屏——
    // 前端按空页呈现并在 warnings 里保留服务端原话，比 Suspense 崩到根更诚实。
    setRecords(Array.isArray(result.records) ? result.records : []);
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
    if (!authReady) {
      return;
    }
    // 2.0.39 的 300ms 防抖税已由 SearchBox 内建防抖接管（组件合并连续击键后才回调
    // onDebouncedChange）——effect 再叠 300ms 变成 600ms 双税（资源页只吃一层），删除
    void loadConnections();
  }, [authReady, loadConnections, query]);

  const sseRefreshTimerRef = useRef<number | null>(null);
  useEffect(() => () => {
    if (sseRefreshTimerRef.current !== null) {
      window.clearTimeout(sseRefreshTimerRef.current);
      sseRefreshTimerRef.current = null;
    }
  }, []);
  const sseStream = useInfraStatusStream({
    enabled: active && !sessionExpired,
    onEvent: (event) => {
      if (!isConnectionRefreshSignal(event)) {
        return;
      }
      if (sseRefreshTimerRef.current !== null) {
        window.clearTimeout(sseRefreshTimerRef.current);
      }
      sseRefreshTimerRef.current = window.setTimeout(() => {
        sseRefreshTimerRef.current = null;
        void loadConnections(queryRef.current, pageNumRef.current, pageSizeRef.current);
      }, 600);
    },
  });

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
  // ⌘K 命令面板快捷键走 usePageHotkeys；表内查找 Ctrl/⌘+F 由 ConsoleTable 内置 useTableSearch 接管。
  usePageHotkeys('.infrastructure-connections-page', [
    { id: 'palette', onTrigger: () => setPaletteOpen((open) => !open) },
  ]);
  useEffect(() => {
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.defaultPrevented || event.key.toLowerCase() !== 'k'
        || !event.ctrlKey || event.metaKey || event.altKey || event.shiftKey) {
        return;
      }
      const page = document.querySelector('.infrastructure-connections-page');
      if (!page || page.closest('.infra-keepalive-page[hidden]')) {
        return;
      }
      event.preventDefault();
      setPaletteOpen((open) => !open);
    };
    document.addEventListener('keydown', onKeyDown);
    return () => document.removeEventListener('keydown', onKeyDown);
  }, []);
  const runPaletteCommand = useCallback((command: PaletteCommand) => {
    if (command.kind === 'navigate-mcp') {
      navigate('/mcp');
      return;
    }
    if (command.kind === 'filter-health') {
      replaceQuery({ ...query, healthStates: ['DEGRADED', 'BLOCKED'] } as InfrastructureConnectionQuery);
      return;
    }
    if (command.kind === 'clear-filters') {
      replaceQuery({} as InfrastructureConnectionQuery);
      return;
    }
    // 二百四十四批（质感 #2）：表格域命令——导出族/自动刷新
    if (command.kind.startsWith('cp-export-')) {
      exportTable(command.kind.slice('cp-export-'.length) as 'csv' | 'json' | 'md' | 'xlsx');
      return;
    }
    if (command.kind === 'cp-auto-refresh-30') {
      setAutoRefreshSec((v) => (v === 30 ? 0 : 30));
      return;
    }
    if (command.kind === 'cp-auto-refresh-off') {
      setAutoRefreshSec(0);
    }
  }, [exportTable, navigate, query, replaceQuery]);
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

  // 常用视图单源 hook（useSavedViews）：统一管理加载 / 应用 / 保存 / 删除与原始 urlFragment 缓存。
  const savedViewFeedback = useMemo<SavedViewsFeedback>(
    () => savedViewNotifier(notify), [],
  );
  const savedViewsState = useSavedViews<InfrastructureConnectionQuery>({
    scope: 'connections',
    query,
    save: saveSavedView,
    parseFragment: queryFromSavedView,
    replaceQuery,
    feedback: savedViewFeedback,
  });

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

  const consoleSortValue = useMemo<ConsoleSortState | null>(
    () => connectionSortToConsoleSort(tableSort),
    [tableSort],
  );
  const handleConsoleSortChange = useCallback((next: ConsoleSortState | null) => {
    if (!next) {
      applyTableSort(undefined, undefined);
      return;
    }
    applyTableSort(next.key, next.direction === 'asc' ? 'ascend' : 'descend');
  }, [applyTableSort]);

  // W3 规格D6：密度与列可见性偏好——写 state + localStorage（hidden 列名数组 + density
  // + widths 列宽拖拽记忆 2026-09-06）。
  const applyTablePrefs = useCallback((next: TablePrefs) => {
    setTablePrefs(next);
    useConsolePrefsStore.getState().setTablePrefs(TABLE_PREFS_STORAGE_KEY, next);
  }, []);
  /* 2026-12-02 合并重复实现：三个列偏好动作收进 features/table-align/useColumnPrefs。 */
  const { moveColumnOrder, toggleColumnVisibility, setFreezeN, resetColumnWidths, applyDensity: applyTableDensity, resetAll: resetTablePrefs } = useColumnPrefs(
    DEFAULT_COLUMNS, tablePrefs, applyTablePrefs, () => mergeColumnPrefs(null),
  );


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

  /** 单列独立设定（键盘/自动适宽）：只调整目标列，不挤压相邻列。 */
  const applyColumnWidth = useCallback((key: string, px: number) => {
    applyColumnWidths({ [key]: px });
  }, [applyColumnWidths]);

  /** 单列偏好设定（与独立列宽拖拽同源，不挤压右邻）。 */
  const applyColumnPreference = useCallback((key: string, px: number) => {
    applyColumnWidths({ [key]: px });
  }, [applyColumnWidths]);

  /** 单列双击/Home 复位：清除该列覆盖；若其余列均与默认值一致则整表恢复自适应宽。 */
  const resetSingleColumnWidth = useCallback((key: string) => {
    const next = { ...tablePrefs.widths };
    delete next[key];
    const hasCustomOther = Object.entries(next).some(([k, w]) => {
      const def = DEFAULT_COLUMNS.find((c) => c.key === k);
      return def ? Math.abs(w - def.width) > 1 : true;
    });
    applyTablePrefs({ ...tablePrefs, widths: hasCustomOther ? next : undefined });
  }, [applyTablePrefs, tablePrefs]);

  const visibleColumnKeys = useMemo(
    () => visibleColumns(tablePrefs).map((column) => column.key),
    [tablePrefs],
  );
  /* 二百四十四批（E 批）：列头右键菜单——列管理组（复制列名/隐藏/置首/移位/冻结）。
     列序走 prefs.order（useColumnPrefs 消费），冻结走 freezeN（连接名列恒冻结=行身份）。 */
  const [colMenu, setColMenu] = useState<{ x: number; y: number; colKey: string } | null>(null);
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
    // confirmAction 的 onConfirm 即「框内执行 + 在途锁」形态。
    void confirmAction({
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
      danger: true,
      // 确认框内执行：确认钮 loading，导出 resolve 前不自动关
      onConfirm: () => executeExport(),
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
    // 2026-12-02 复制回执单源：空值/掩码守卫、内容摘要、unverified 自救全在 copyWithToast，
    // 这里不再手写（MASKED_SECRET='••••••••' 已被单源拦截）。
    await copyWithToast(value, label);
  }, []);

  /* 二百四十四批（E 批）：列头菜单项（列管理组）——置首/移位消费 reorderArr（prefs.order），
     冻结消费 freezeN（连接名列恒冻结），隐藏复用列设置的单列负向 */
  /* 2026-12-02 合并重复实现：菜单项构造收进 features/table-align/columnMenu（与资源中心同一份）。 */
  const columnMenuItems = useCallback((colKey: string) => buildColumnMenuItems(
    colKey,
    {
      def: DEFAULT_COLUMNS.find((c) => c.key === colKey),
      orderedKeys: applyColumnOrder(tablePrefs.columns, tablePrefs.order).map((c) => c.key),
      renderedIndex: visibleColumnKeys.indexOf(colKey),
      freezeN: tablePrefs.freezeN ?? 0,
    },
    {
      copyTitle: () => void copySafeDetailValue(
        DEFAULT_COLUMNS.find((c) => c.key === colKey)?.title ?? colKey, '列名',
      ),
      hide: () => toggleColumnVisibility(visibleColumnKeys.filter((k) => k !== colKey)),
      move: (dir) => moveColumnOrder(colKey, dir),
      freeze: (n) => setFreezeN(n),
      unfreeze: () => setFreezeN(0),
    },
  ), [tablePrefs, visibleColumnKeys, moveColumnOrder, setFreezeN, toggleColumnVisibility, copySafeDetailValue]);

  /* 二百四十四批（I3 键盘语义对位，es useRowNav/RT onGridKeydown）：↑↓/Home/End
     行焦点移动+Ctrl+C 复制焦点行+Esc 清勾选——W22 随 renderWindow 一起下沉到
     ConnectionsTable（窗口化滚动跟随/导航锚点/pendingFocus 均为表内自治）。 */
  const copyRowJson = useCallback((record: InfrastructureConnectionVO) => {
    const head = ['connectionId', ...searchCols];
    const payload = Object.fromEntries(head.map((col) => [col, searchGetText(record, col)]));
    void copySafeDetailValue(JSON.stringify(payload, null, 2), '行 JSON');
  }, [searchCols, searchGetText, copySafeDetailValue]);

  // 行身份解析已上移到搜索链之前（二百四十四批·校准：连接名列扫描文本需要 identity）

  // W3：列注册表——渲染逻辑（dataIndex/render/sortKind）按 key 注册，title/width/fixed
  // 来自 connectionTablePrefs 的列定义（可见性/宽度/冻结列的单一事实源）。
  const compactLayout = useMediaQuery('(max-width: 600px)');

  const columnRenderers = useMemo<ConnectionColumnRenderers>(
    () => buildConnectionColumnRenderers({
      compactLayout,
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
      snapshotExpired,
      verifyOne,
      jobStarting,
    ],
  );

  const columns = useMemo<ConsoleTableColumn<InfrastructureConnectionVO>[]>(
    () => buildConnectionColumns({
      columnRenderers,
      tablePrefs,
      tableContentWidth,
      compact: compactLayout,
    }),
    [columnRenderers, tablePrefs, tableContentWidth, compactLayout],
  );

  const columnsKeyboard = useMemo<ConsoleTableColumn<InfrastructureConnectionVO>[]>(
    () => columns.map((column) => {
      const baseOnHeaderCell = column.onHeaderCell as
        ((record: InfrastructureConnectionVO, rowIndex?: number) => Record<string, unknown>) | undefined;
      const key = column.key;
      const sortable = Boolean(column.sortKind);
      const curOrder = tableSort && CONNECTION_SORT_FIELD_BY_COLUMN_KEY[key] === tableSort.field
        ? tableSort.order
        : undefined;
      return {
        ...column,
        onHeaderCell: ((record: InfrastructureConnectionVO, rowIndex?: number) => ({
          ...(baseOnHeaderCell?.(record, rowIndex) ?? {}),
          tabIndex: 0,
          ...(sortable ? { role: 'button' as const } : {}),
          onKeyDown: (event: React.KeyboardEvent<HTMLTableCellElement>) => {
            if (event.key === 'ArrowLeft' || event.key === 'ArrowRight' || event.key === 'Home') {
              const def = tablePrefs.columns.find((item) => item.key === key);
              handleResizeKeydown(event, {
                currentWidth: widthOf(def ?? { key, width: typeof column.width === 'number' ? column.width : 120 }, tablePrefs.widths),
                defaultWidth: def?.width ?? (typeof column.width === 'number' ? column.width : 120),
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
              for (const row of records) {
                const text = String(searchGetText(row, key) ?? '');
                let width = 0;
                for (const ch of text) width += ch.charCodeAt(0) > 255 ? 12 : 7;
                if (width > max) max = width;
              }
              applyColumnWidth(key, Math.min(1200, Math.max(40, max + 32)));
            }
          },
        })) as NonNullable<ConsoleTableColumn<InfrastructureConnectionVO>['onHeaderCell']>,
      };
    }),
    [columns, tableSort, tablePrefs, applyColumnWidth, applyColumnPreference, applyTableSort, records, searchGetText],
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
    savedViewsState,
    labels: {
      environment: connectionEnvironmentLabel,
      product: connectionProductLabel,
      provider: connectionProviderLabel,
      connectivity: connectionConnectivityLabel,
      status: connectionStatusLabel,
    },
  });

  return {
    applyColumnPreset,
    applyColumnWidths,
    applyTableDensity,
    autoRefreshSec,
    availableSourceCount,
    batchExportBlockedReason,
    batchVerifyBlockedReason,
    cacheExpiresAt,
    canRefreshConnections,
    cancelExport,
    cancelLongJob,
    changeConnectionView,
    changePageSize,
    chromeCollapsed,
    closeDetails,
    closeRedisKeyProbe,
    colMenu,
    columnMenuItems,
    columnsKeyboard,
    configuredSourceCount,
    confirmAndExport,
    connectionView,
    consoleSortValue,
    copyRowJson,
    copySafeCoordinates,
    copySafeDetailValue,
    copySafeFields,
    copySecret,
    copyingFields,
    ctxMenu,
    currentStageProgress,
    dbxExportIpAllowed,
    deduplicationMode,
    detailedProgressVisible,
    dismissBanner,
    dismissedBanners,
    dispatchSelection,
    drawerNotifyApi,
    drawerOpen,
    emptyState,
    exportDbxConfig,
    exportFamily,
    exportOne,
    exportTable,
    exporting,
    failedEnvironments,
    fieldCopyFields,
    fieldCopyOpen,
    fieldCopyRecords,
    filterVerifyBlockedReason,
    findTextOf,
    fromBannerDismissed,
    fromTarget,
    frozenFilterChanged,
    goPage,
    handleConsoleSortChange,
    hasActiveFilters,
    historyLoadFailed,
    historyLoading,
    includeCredentials,
    jobOutcome,
    jobStarting,
    lastRunFailedCount,
    lastSuccessfulRefreshAt,
    listLoadErrorReason,
    listLoadFailed,
    listLoadedOnce,
    loadConnections,
    loadVerificationHistory,
    loading,
    longJobActive,
    navigate,
    navigateRef,
    openConnectionInResourceLocator,
    openDetails,
    openDiagnostics,
    openFieldCopyDialog,
    openPaletteItem,
    openRedisKeyProbe,
    options,
    overviewConclusion,
    overviewScope,
    pageNum,
    pageSize,
    pageVerifyBlockedReason,
    paletteOpen,
    pendingExpanded,
    preferredProvider,
    preflight,
    preflightError,
    preflightLoading,
    preflightOpen,
    preflightProviderBreakdown,
    preflightProviderExclusionGuidance,
    preflightReasons,
    preflightSummary,
    probeElapsedMs,
    probeError,
    probeKey,
    probeLoading,
    probePresentation,
    probeResult,
    probeTarget,
    progress,
    providerSelectionMode,
    query,
    queryRef,
    records,
    replaceQuery,
    resetColumnWidths,
    resetFilters,
    resetProgress,
    resetSingleColumnWidth,
    resetTablePrefs,
    resolveRowIdentity,
    retryVerificationTarget,
    revealSecret,
    revealed,
    rowSelection,
    runPaletteCommand,
    runPreflight,
    runRedisKeyProbe,
    scopeSummary,
    secretActionKey,
    secretActions,
    secretFailureByField,
    selected,
    selectedEnvironmentSegments,
    selectedLoadedRecords,
    selectedProductSegments,
    selectedTemplateTargets,
    selectedVerificationTarget,
    selection,
    selectionCount,
    sessionExpired,
    sessionToken,
    setAutoRefreshSec,
    setColMenu,
    setCtxMenu,
    setDeduplicationMode,
    setExportFamily,
    setFieldCopyFields,
    setFieldCopyOpen,
    setFieldCopyRecords,
    setFromBannerDismissed,
    setIncludeCredentials,
    setPaletteOpen,
    setPendingExpanded,
    setPreferredProvider,
    setPreflight,
    setPreflightOpen,
    setProbeElapsedMs,
    setProbeError,
    setProbeKey,
    setProbeResult,
    setProviderSelectionMode,
    showVerificationFailures,
    snapshotBandLabel,
    snapshotBanner,
    snapshotExpired,
    snapshotVersion,
    socketConnected,
    socketOffline,
    sseStream,
    startLongJob,
    tablePrefs,
    tableRegionRef,
    tableSort,
    toggleChrome,
    toggleColumnVisibility,
    toolbarProps,
    total,
    unavailableConfiguredSources,
    verificationHistory,
    verificationTally,
    verifyCurrentFilter,
    verifyCurrentPage,
    verifyOne,
    verifyPercent,
    visibleColumnKeys,
    workbenchSummary,
  };
}

export type ConnectionsPageModel = ReturnType<typeof useConnectionsPage>;
