import type { ReactNode } from 'react';
import { useCallback,useEffect,useLayoutEffect,useMemo,useReducer,useRef,useState } from 'react';
import { useNavigate } from 'react-router';
import { isRequestCancelled } from '../../api/apiError';
import type { AdoptionAuditVO,CatalogStats,InfrastructureConnectionJobVO,InfrastructureMatchMode,InfrastructureProductType,InfrastructureResourceDetailVO,InfrastructureResourceGroupVO,InfrastructureResourceOptionsVO,InfrastructureResourceQuery,InfrastructureResourceType,InfrastructureTableMetadataVO,InstanceTypeMatrixVO,ResourceSourceDescriptor } from '../../api/infrastructure';
import { RedisKeyProbeResult,fetchResourceSuggestions,fetchTableSchemaDiff,getAdoptionAudit,getCatalogStats,getInfrastructureConsoleLink,getInfrastructureConsumerGroupDetail,getInfrastructureIndexMapping,getInfrastructureResourceDetail,getInfrastructureTableMetadata,getInfrastructureTopicConfig,getInstanceTypeMatrix,probeRedisKey,refreshInfrastructureResourceSingle,saveResourceSavedView,searchInfrastructureResources,verifyInfrastructureResource } from '../../api/infrastructure';
import { ApiError } from '../../api/request';
import { HighlightText } from '../../components/HighlightText';
import { CloudLiveActiveContext,CloudLiveLocationSelection,CloudLiveNavigateTarget } from '../../components/ResourceCloudLiveSection';
import { type SuggestionItem } from '../../components/SearchInput';
import { confirmAction } from '../../components/confirmAction';
import { notify } from '../../components/notice';
import { type ConsoleSortState,type ConsoleTableColumn } from '../../components/table/ConsoleTable';
import { useAutoRefreshX } from '../../hooks/useAutoRefreshX';
import { useChromeCollapse } from '../../hooks/useChromeCollapse';
import { useMediaQuery } from '../../hooks/useMediaQuery';
import { usePageHotkeys } from '../../hooks/usePageHotkeys';
import { usePageUrlParamSync } from '../../hooks/usePageUrlParamSync';
import { useSavedViews } from '../../hooks/useSavedViews';
import { useSessionDismissedBanners } from '../../hooks/useSessionDismissedBanners';
import { parseResourceLocatorFrom,postCrossModuleNavToHost } from '../../pages/crossModuleNav';
import { INFRA_TERMS } from '../../pages/infraTerms';
import { requestUserEvent,subscribeUserEvent,subscribeUserEventConnectionState } from '../../socket/infraSocket';
import { useAuthStore } from '../../store/auth';
import { readTablePrefs,useConsolePrefsStore } from '../../store/consolePrefs.ts';
import { exportDateStamp,formatDateTime,formatEpochMillis } from '../../utils/datetime.ts';
import { splitLiteralHits } from '../../utils/highlightText';
import { isCatalogRefreshSignal,useInfraStatusStream } from '../../utils/infraStatusStream';
import { copyWithToast } from '../../utils/manualCopy';
import { requestFailureReason } from '../../utils/requestFailure';
import { redisKeyProbePresentation,redisProbeFailureText,wsActionErrorPresentation } from '../connections/connectionCapabilities';
import { connectionJobOutcome,connectionProgressReducer,emptyConnectionProgress,parseConnectionProgressEvent } from '../connections/connectionProgress';
import { savedViewNotifier,type SavedViewsFeedback } from '../savedViewsFeedback';
import { useSourcesCatalog } from '../sources/sourcesQueries';
import { aggCellText,rowCountText } from '../table-align/aggSummary';
import { buildColumnMenuItems } from '../table-align/columnMenu';
import { downloadText,downloadXlsx,toCsv,toJson,toMarkdown } from '../table-align/tableExport';
import { useColumnPrefs } from '../table-align/useColumnPrefs';
import { applyColumnOrder,type TablePrefs } from '../tablePrefs';
import { attachColumnFunnels } from './ColumnFunnel';
import { REFRESH_PERMISSION,buildResourceDetailTabs } from './ResourceDetailTabs';
import {
RESOURCE_FUNNEL_LABELERS,
RESOURCE_FUNNEL_TONES,
aggregateArrayFieldDistribution,
buildFunnelEntries,
toggleFunnelValue,
} from './columnFunnelView';
import {
normalizeDrawerEnvKey
} from './kvPresentation';
import { readoutHint } from './readoutHint';
import { buildResourceColumns } from './resourceColumns';
import { normalizeMemberHistogram,normalizeShardPatternCounts,normalizeSourceReconcile,providerCountViews,summarizeSourceReconcile } from './resourceDistributionView';
import { DEFAULT_PAGE_SIZE,KeysetCursorState,activeMatchDisplay,activeResourceFilterChips,advanceKeysetAnchor,calculateLocatorTableScrollHeight,catalogRefreshAffordance,catalogRequeryAffordance,consoleLinkErrorPresentation,detectSearchIntent,driftCountFromStats,emptyCatalogGuidance,errorPresentation,familyFilterChips,familyFilterChipsFromStats,hasExplicitPageSize,jsonHighlightTokens,keysetCursorFor,locationHealthLabel,openSafeConsoleLink,parseLocatorQuery,providerTypeLabel,readPersistedLocatorPageSize,resourceDisplayName,resourceOverview,resourceSuggestionItems,resourceTypeBreakdown,resourceTypeOptions,resourceVerifyOutcome,searchPlaceholder,serializeLocatorQuery,structureDriftPresentation,verifyErrorPresentation } from './resourceLocatorView';
import { CONFIG_PERMISSION,DrawerNavEntry,EMPTY_OPTIONS,InlineRedisProbeTarget,LOCATOR_URL_KEYS,RefreshSourceCoordinate,ResourceDetailTabKey,envPriority,isResultStale } from './resourcePageModel';
import { RESOURCE_COLUMN_SEARCH_TEXT,consolePageType } from './resourcePagePresentation';
import { shouldRetryResourceSearch, useResourceOptions } from './resourceQueries';
import { RESOURCE_DEFAULT_COLUMNS,RESOURCE_TABLE_PREFS_STORAGE_KEY,mergeResourceTablePrefs } from './resourceTablePrefs';
import { queryFromResourceSavedView } from './savedViewsResourceView';
import { credentialFailureRows,scanCoverageBadge } from './scanCoverageView';
import { SOURCE_REVEAL_STEP,sourcePickerView } from './sourcePicker';

function resourceSessionReady(): boolean {
  const { token, sessionExpired, permissionsLoaded, permissionsFailed } = useAuthStore.getState();
  return Boolean(token.trim()) && !sessionExpired && permissionsLoaded && !permissionsFailed;
}

export function useResourceLocatorPage(active: boolean) {
  const navigate = useNavigate();
  // 220 批：跨模块跳连接中心统一出口——postMessage 请门户切 tab 并透传筛选
  // （IAB 内「跳过去但没过滤」修复），iframe 内部 shim 跳转兜底（独立打开不变）
  const goConnections = useCallback((shimUrl: string) => {
    postCrossModuleNavToHost(shimUrl);
    navigate(shimUrl);
  }, [navigate]);
  /* 2026-11-19 R49 终审 P2-1 补迁：本页反馈已全部收口 notify 单源（sonner 承载），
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
  const permissionsLoaded = useAuthStore((state) => state.permissionsLoaded);
  const permissionsFailed = useAuthStore((state) => state.permissionsFailed);
  const authReady = active && Boolean(sessionToken.trim()) && !sessionExpired
    && permissionsLoaded && !permissionsFailed;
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
    if (!resourceSessionReady()) return [];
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
  const listAbortRef = useRef<AbortController | null>(null);
  const catalogStatsAbortRef = useRef<AbortController | null>(null);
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

  const resourceOptionsQuery = useResourceOptions(authReady);
  const { refetch: refetchResourceOptions } = resourceOptionsQuery;
  const loadOptions = useCallback(async () => {
    if (!resourceSessionReady()) return;
    await refetchResourceOptions();
  }, [refetchResourceOptions]);

  useEffect(() => {
    if (!resourceOptionsQuery.data) return;
    setOptions(resourceOptionsQuery.data);
    setOptionsLoaded(true);
    setOptionsLoadFailed(false);
    setOptionsErrorCode(undefined);
  }, [resourceOptionsQuery.data]);

  useEffect(() => {
    if (!resourceOptionsQuery.isError || resourceOptionsQuery.data !== undefined) return;
    setOptionsLoaded(false);
    setOptionsLoadFailed(true);
    setOptionsErrorCode(resourceOptionsQuery.error instanceof ApiError
      ? resourceOptionsQuery.error.domainCode : undefined);
  }, [resourceOptionsQuery.data, resourceOptionsQuery.error, resourceOptionsQuery.isError]);

  const loadResources = useCallback(async (nextQuery: InfrastructureResourceQuery) => {
    if (!resourceSessionReady()) return;
    listAbortRef.current?.abort();
    const controller = new AbortController();
    listAbortRef.current = controller;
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
        result = await searchInfrastructureResources(requestQuery, controller.signal);
      } catch (firstError) {
        if (!shouldRetryResourceSearch(firstError, requestId, listRequestRef.current, active, controller.signal)) {
          throw firstError;
        }
        await new Promise((resolve) => window.setTimeout(resolve, 400));
        if (!shouldRetryResourceSearch(firstError, requestId, listRequestRef.current, active, controller.signal)
          || !resourceSessionReady()) {
          return;
        }
        result = await searchInfrastructureResources(requestQuery, controller.signal);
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
      if (isRequestCancelled(error) || requestId !== listRequestRef.current || !active) {
        return;
      }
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
  }, [active]);

  useEffect(() => () => {
    listRequestRef.current += 1;
    listAbortRef.current?.abort();
    listAbortRef.current = null;
    catalogStatsAbortRef.current?.abort();
    catalogStatsAbortRef.current = null;
  }, [active]);

  const loadDetail = useCallback(async (resourceKey: string) => {
    if (!resourceSessionReady()) return;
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
    if (!authReady) return;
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
  }, [authReady, loadDetail]);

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

  // 第七轮：目录统计失败不再与"无统计"同叙事且不可恢复——独立失败位给重试入口；
  // 2026-12-07 韧性加固：已加载统计永不在刷新抖动时清空，首屏瞬时失败自动静默重试 1 次（1.5s）后再显紧凑降级提示
  const [catalogStatsFailed, setCatalogStatsFailed] = useState(false);
  const [catalogStatsErrorDetail, setCatalogStatsErrorDetail] = useState<string | null>(null);
  const catalogStatsRef = useRef<CatalogStats | null>(null);
  catalogStatsRef.current = catalogStats;
  const statsRetryTimerRef = useRef<number | null>(null);
  const statsRetryAttemptedRef = useRef(false);
  const loadCatalogStats = useCallback((opts?: { isRetry?: boolean; silent?: boolean }) => {
    if (!resourceSessionReady()) return;
    catalogStatsAbortRef.current?.abort();
    const controller = new AbortController();
    catalogStatsAbortRef.current = controller;
    getCatalogStats(controller.signal)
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
        if (isRequestCancelled(error) || controller.signal.aborted || !active) {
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
            if (active) loadCatalogStats({ isRetry: true });
          }, 1500);
          return;
        }
        setCatalogStatsFailed(true);
        setCatalogStatsErrorDetail(requestFailureReason(error));
      });
  }, [active]);
  useEffect(() => {
    if (!authReady) return;
    loadCatalogStats();
    return () => {
      if (statsRetryTimerRef.current !== null) {
        window.clearTimeout(statsRetryTimerRef.current);
        statsRetryTimerRef.current = null;
      }
    };
  }, [authReady, loadCatalogStats]);

  const sseCatalogRefreshRef = useRef<number | null>(null);
  useEffect(() => () => {
    if (sseCatalogRefreshRef.current !== null) {
      window.clearTimeout(sseCatalogRefreshRef.current);
      sseCatalogRefreshRef.current = null;
    }
  }, []);
  const sseStream = useInfraStatusStream({
    enabled: authReady,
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
    if (!authReady) return;
    let cancelled = false;
    setMatrixLoading(true);
    getInstanceTypeMatrix()
      .then((data) => { if (!cancelled) setMatrix(data); })
      .catch(() => { if (!cancelled) setMatrix(null); })
      .finally(() => { if (!cancelled) setMatrixLoading(false); });
    return () => { cancelled = true; };
  }, [authReady, matrixOpen]);

  const [auditOpen, setAuditOpen] = useState(false);
  const [adoptionAudit, setAdoptionAudit] = useState<AdoptionAuditVO | null>(null);
  const [adoptionAuditLoading, setAdoptionAuditLoading] = useState(false);
  useEffect(() => {
    if (!auditOpen) return;
    if (!authReady) return;
    let cancelled = false;
    setAdoptionAuditLoading(true);
    getAdoptionAudit()
      .then((data) => { if (!cancelled) setAdoptionAudit(data); })
      .catch(() => { if (!cancelled) setAdoptionAudit(null); })
      .finally(() => { if (!cancelled) setAdoptionAuditLoading(false); });
    return () => { cancelled = true; };
  }, [authReady, auditOpen]);

  // 来源目录与来源页/接入链路共用查询缓存。
  const sourcesCatalogQuery = useSourcesCatalog(authReady);
  useEffect(() => {
    if (sourcesCatalogQuery.data) setSourceDescriptors(sourcesCatalogQuery.data.sources);
  }, [sourcesCatalogQuery.data]);

  useEffect(() => {
    if (!authReady) return;
    void loadResources(query);
  }, [authReady, loadResources, query]);

  /* 二百四十四批（G 批）：自动刷新——tick 保当前 query 静默重拉（保页码）；
     在途/loading 时 guard 跳过本轮（core tick 再验） */
  const [autoRefreshSec, setAutoRefreshSec] = useState(0);
  useAutoRefreshX({
    intervalSec: autoRefreshSec,
    tick: () => void loadResources(query),
    guard: () => authReady && !loading,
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
    { id: 'palette', onTrigger: () => setPaletteOpen((open) => !open) },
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
    if (!resourceSessionReady()) return;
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
    if (!resourceSessionReady()) return;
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
    if (!resourceSessionReady()) return;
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
  const refreshAffordance = useMemo(() => (optionsLoaded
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
    }), [hasConfigPermission, listError?.kind, options.refreshSources.length, optionsErrorCode, optionsLoaded, selectedEnvironments]);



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
    return readTablePrefs(RESOURCE_TABLE_PREFS_STORAGE_KEY, mergeResourceTablePrefs)
      ?? mergeResourceTablePrefs(null);
  });

  const applyTablePrefs = useCallback((next: TablePrefs) => {
    setTablePrefs(next);
    useConsolePrefsStore.getState().setTablePrefs(RESOURCE_TABLE_PREFS_STORAGE_KEY, next);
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
  const detailTabContext = useMemo(() => ({ compareMetadata, definitionView, refreshAffordance, detail, sourceEnvironment, locationsExpanded, query, actionLoading, openConsole, cancelVerify, runVerify, refreshStarting, runRefresh, refreshSingleLoading, runRefreshSingle, databaseTables, databaseTablesLoading, databaseTablesError, loadDatabaseTables, openDetail, showAllTablesOfDatabase, copySafeIdentifier, goConnections, navigate, openInlineRedisProbe, setLocationsExpanded, startResourceRefresh, selectedVariantId, selectVariant, structureDiffOpen, setStructureDiffOpen, diffEnvA, diffEnvB, setDiffEnvA, setDiffEnvB, diffVariantB, setDiffVariantB, diffOnlyChanged, setDiffOnlyChanged, tableMetadataLoading, tableMetadataErrorCode, sessionExpired, selectedResourceKey, loadTableMetadata, compareLeftMetadata, tableMetadata, compareLoading, compareErrorCode, loadCompareMetadata, definitionErrorCode, definitionLoading, loadDefinition, definitionText, mappingViewMode, setMappingViewMode, definitionNeedle, setDefinitionNeedle, definitionLoadedKey, drillDrawerResource, effectiveDrawerEnv, detailTabKey, cloudLiveReady, cloudLiveHasGroups, hasConfigPermission, loadDetail, selectedCloudLocation, selectDrawerInstance, setCloudLiveContext, setCloudLiveReady, setCloudLiveHasGroups }), [
    actionLoading, cloudLiveHasGroups, cloudLiveReady, compareErrorCode, compareLeftMetadata, compareLoading, compareMetadata, copySafeIdentifier,
    databaseTables, databaseTablesError, databaseTablesLoading,
    definitionErrorCode, definitionLoadedKey, definitionLoading, definitionText,
    definitionNeedle, definitionView,
    detail, detailTabKey, diffEnvA, diffEnvB, diffOnlyChanged, diffVariantB, drillDrawerResource, effectiveDrawerEnv, goConnections, hasConfigPermission,
    loadCompareMetadata, loadDatabaseTables, loadDetail,
    loadDefinition, loadTableMetadata,
    locationsExpanded, mappingViewMode, navigate, openConsole, openDetail, openInlineRedisProbe, query,
    refreshAffordance, refreshSingleLoading, refreshStarting,
    cancelVerify, runRefresh, runRefreshSingle, runVerify, selectDrawerInstance, selectVariant, selectedCloudLocation, selectedResourceKey, selectedVariantId,
    sessionExpired, showAllTablesOfDatabase, startResourceRefresh, structureDiffOpen, sourceEnvironment,
    tableMetadata, tableMetadataErrorCode, tableMetadataLoading,
  ]);
  const detailTabs = useMemo(() => buildResourceDetailTabs(detailTabContext), [detailTabContext]);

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

  return { activeChips, adoptedGroupTotal, adoptionAudit, adoptionAuditLoading, aggPagerText, applyKeyword, applyMatchMode, applyQualifiedName, applyTableDensity, applyTablePrefs, auditOpen, autoRefreshSec, browseType, cancelResourceRefresh, cancellingRefresh, candidatesUnconfirmed, catalogGuidance, catalogQueryBlocked, catalogStats, catalogStatsErrorDetail, catalogStatsFailed, catalogUpdatedAtShort, clearMoreFilters, closeDetail, closeInlineRedisProbe, closeRefreshModal, cloudLiveContext, colMenu, columnMenuItems, copyRowJson, copySafeIdentifier, coverageBadge, credentialFailures, ctxMenu, detail, detailAdjacentHint, detailError, detailLoading, detailTabKey, detailTabs, dismissBanner, dismissedBanners, drawerDrilling, drawerEnvOptions, drawerInstanceOptions, drawerNavStack, drawerOpen, driftChipActive, driftCount, dynamicSearchPlaceholder, effectiveDrawerEnv, exactFallbackKeyword, exportTable, familyChipActive, familyChips, fetchSuggestions, findCellText, freshnessText, fromBannerDismissed, goConnections, guidanceBreakdown, handleResourceSortChange, hasDrift, hasRefreshPermission, heroTypeCounts, lastDetailTabKeyRef, listError, listErrorBanner, listLoadedOnce, loadCatalogStats, loadDetail, loadOptions, loadResources, loading, locatorTableScrollHeight, matchDisplay, matchMode, matrix, matrixLoading, matrixOpen, memberHistogramBuckets, moreFilterCount, moreFilterLabel, moreFilterSummary, navFrom, navigate, navigateDetailAdjacent, openDetail, openParentDatabase, options, optionsErrorPresentation, optionsLoadFailed, optionsLoaded, pageRef, paletteOpen, physicalTotal, popDrawerNav, probeElapsedMs, probeError, probeKey, probeLoading, probePresentation, probeResult, probeTarget, progress, providerCountRows, query, readoutCollapsed, readoutHints, readoutUnknown, readoutValue, reconcileDrawerOpen, records, refreshAffordance, refreshModalOpen, refreshOutcome, refreshStarting, requeryAffordance, resetColumnWidths, resetFilters, resetSingleColumnWidth, resetTablePrefs, resourceSortState, resultStale, runInlineRedisProbe, savedViewsState, searchIntent, selectDrawerEnvironment, selectDrawerInstance, selectedCloudLocation, selectedEnvironments, selectedProducts, selectedResourceKey, selectedTypes, sessionExpired, sessionToken, setAuditOpen, setAutoRefreshSec, setColMenu, setCtxMenu, setDetailTabKey, setExactFallbackKeyword, setFromBannerDismissed, setMatrixOpen, setPaletteOpen, setProbeElapsedMs, setProbeError, setProbeKey, setProbeResult, setQuery, setReconcileDrawerOpen, setSourceFilter, setSourceReveal, shardPatternBuckets, showAllTablesOfDatabase, showLocatorHero, socketConnected, sourceCountsForPicker, sourceDescriptorById, sourceDescriptors, sourceEnvironment, sourceFilter, sourceListForPopover, sourceReconcileRows, sourceReconcileSummary, sseStream, startResourceRefresh, statsRetryAttemptedRef, tablePrefs, toggleColumnVisibility, toggleReadout, toggleSource, total, totalReliable, updateFilter, visibleColumns };
}

export type ResourceLocatorPageModel = ReturnType<typeof useResourceLocatorPage>;
