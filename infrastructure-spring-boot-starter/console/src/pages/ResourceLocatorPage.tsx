import { ApiOutlined, AppstoreOutlined, AuditOutlined, DownloadOutlined, CopyOutlined, DatabaseOutlined, FilterOutlined, InfoCircleOutlined, LinkOutlined, ReloadOutlined, SafetyCertificateOutlined, ClockCircleOutlined, SyncOutlined, WarningOutlined, StopOutlined } from '@ant-design/icons';
import { Alert, Button, Checkbox, Collapse, Descriptions, Drawer, Dropdown, Input, Modal, Popconfirm, Popover, Select, Space, Spin, Table, Tabs, Tag, Tooltip, Typography, Segmented } from 'antd';
import type { CSSProperties, ReactNode } from 'react';
import { calculateRenderWindow, calculateWindowSpacers, renderWindowCovers, type WindowedRenderView } from '../features/windowedTable';

import type { TableProps } from 'antd';
import { requestFailureReason } from '../utils/requestFailure';
import { readoutHint } from '../features/resource-locator/readoutHint';
import { SOURCE_REVEAL_STEP, sourcePickerView } from '../features/resource-locator/sourcePicker';
import { useChromeCollapse } from '../hooks/useChromeCollapse';
import { usePageUrlParamSync } from '../hooks/usePageUrlParamSync';
import { useResourceSavedViews, type SavedViewsFeedback } from '../hooks/useResourceSavedViews';
import { Fragment, useCallback, useEffect, useLayoutEffect, useMemo, useReducer, useRef, startTransition, useState } from 'react';
import { mapMeasureRowKey } from '../utils/measureRowChildren';
// react-router 经 vite alias 指向 shell/reactRouterShim：BrowserRouter 语义的
// navigate('/infrastructure/connections?env=...') 由 shim 落成壳 hash + 真实 search。
import { useNavigate } from 'react-router';
import { RefreshSourceDrawer } from '../features/resource-locator/RefreshSourceDrawer';
import { SettingOutlined } from '@ant-design/icons';
import { DrawerFooter } from '../components/DrawerFooter';
import { EmptyState } from '../components/EmptyState';
import { PanelSkeleton } from '../components/console/PanelSkeleton';
import { CopyViewLinkButton } from '../components/CopyViewLinkButton';
import { normalizeStructureView, structurePreviewItems, type StructureViewMode } from './resourceStructurePreview.ts';
import { ApiError } from '../api/request';
import { isRequestCancelled } from '../api/apiError';
import type { InfrastructureConnectionJobVO } from '../api/infrastructure';
import { subscribeUserEvent, subscribeUserEventConnectionState, requestUserEvent } from '../socket/infraSocket';
import { wsActionErrorPresentation } from '../features/connections/connectionCapabilities';
import { connectionJobOutcome, connectionProgressReducer, emptyConnectionProgress, parseConnectionProgressEvent } from '../features/connections/connectionProgress';
import { INFRA_TERMS } from './infraTerms';
import { fetchResourceSuggestions, getAdoptionAudit, getCatalogStats, getInstanceTypeMatrix, getLocatorSources, getInfrastructureConsoleLink, getInfrastructureConsumerGroupDetail, getInfrastructureIndexMapping, getInfrastructureResourceDetail, getInfrastructureResourceOptions, getInfrastructureTableMetadata, getInfrastructureTopicConfig, searchInfrastructureResources, verifyInfrastructureResource } from '../api/infrastructure';
import type { AdoptionAuditVO, CatalogStats, InfrastructureMatchMode, InfrastructureProductType, InfrastructureProviderType, InfrastructureResourceDetailVO, InfrastructureResourceGroupVO, InfrastructureResourceOptionsVO, InfrastructureResourceQuery, InfrastructureResourceType, InfrastructureStructureStatus, InfrastructureTableMetadataVO, InstanceTypeMatrixVO, ResourceSourceDescriptor } from '../api/infrastructure';
import { BackToTop } from '../components/BackToTop';
import { createHeaderResizeCell } from '../components/table/HeaderResizeCell';
import { yieldedRowWidths } from '../utils/panelColumnYield';
import {
  ConsolePager,
  consoleSortIcon,
  firstSortDirection,
  sortCycleLabel,
  type SortDirection,
  type SortKind,
} from '../components/console/tableKit';
import PermissionButton from '../components/PermissionButton';
import { SearchBox } from '../components/SearchBox';
import LoadingTopline from '../components/LoadingTopline';
import { ResourceDetailPanels } from '../components/ResourceDetailPanels';
import { ResourceCloudLiveSection } from '../components/ResourceCloudLiveSection';
import { RESOURCE_DEFAULT_COLUMNS, RESOURCE_TABLE_PREFS_STORAGE_KEY, mergeResourceTablePrefs } from '../features/resource-locator/resourceTablePrefs';
import { buildResourceColumns } from '../features/resource-locator/resourceColumns';
import { DENSITIES, applyColumnOrder, type Density, type TablePrefs } from '../features/tablePrefs';
import { reorderArr } from '../utils/table-core/reorderArr';
import type { SuggestionItem } from '../components/SearchBox';
import SessionExpiredNotice from '../components/SessionExpiredNotice';
/* 二百三十八批 I3/I4：表格底座对齐——结果内查找（Ctrl+F）、右键菜单、表数据导出 */
import { computeMatchedRows, capMatched, isSearching } from '../features/table-align/searchCore';
import { useSearchDebounce } from '../features/table-align/searchDebounce';
import { useAutoRefreshX } from '../hooks/useAutoRefreshX';
import { hitRowDataAttr, useTableFind } from '../hooks/useTableFind';
import { nextCursor, prevCursor } from '../utils/table-core/hitCursor';
import { aggCellText, rowCountText } from '../features/table-align/aggSummary';
import { targetRowIndex, findRowElement, type RowNavKey } from '../features/table-align/rowNav';
import { envBadges, shardBadge, truncateAroundKeyword } from '../features/resource-locator/resourceNameView';
import { TableSearchBar } from '../components/TableSearchBar';
import { TableContextMenu } from '../components/TableContextMenu';
import { toCsv, toJson, toMarkdown, downloadText, downloadXlsx } from '../features/table-align/tableExport';
import { useSessionDismissedBanners } from '../hooks/useSessionDismissedBanners';
import { useResizableDrawer } from '../hooks/useResizableDrawer';
import { widthOf } from '../features/resource-locator/resourceTablePrefs';
import { beginTableColumnResize } from '../utils/tableColumnResize';
import { handleResizeKeydown } from '../utils/resizeKeydown';
import { yieldResizeWidths } from '../utils/columnResizeYield';
import { useColumnWidths } from '../hooks/useColumnWidths';
import { PANEL_COL_MIN_WIDTH, PANEL_COL_MAX_WIDTH } from '../features/resource-locator/panelTableView';
import { useAuthStore } from '../store/auth';
import ConsoleSessionGate from '../components/ConsoleSessionGate';
import { copyWithManualFallback, copiedToastText } from '../utils/manualCopy';
import { formatDateTime, formatDuration } from '../utils/datetime';
import { RelativeTime } from '../utils/RelativeTime';
import EnvTag from '../components/EnvTag';
import { refreshInfrastructureResourceSingle } from '../api/infrastructure';
import { RESOURCE_COLUMN_SEARCH_TEXT, alertType, consolePageType, displayValue } from '../features/resource-locator/resourcePagePresentation';
import { MATCH_MODE_OPTIONS, STRUCTURE_FILTER_OPTIONS, LOCATION_HEALTH_FILTER_OPTIONS, locationHealthLabel, activeMatchDisplay, activeResourceFilterChips, familyFilterChips, familyFilterChipsFromStats, driftCountFromStats, catalogOriginLabel, catalogStatusLabel, catalogRefreshAffordance, catalogRequeryAffordance, detailMetadataRows, disabledActionSummary, groupLocationsByPosition, metadataValueKind, primaryPositionSummary, dedupeDatabaseTables, errorPresentation, openSafeConsoleLink, productTypeLabel, providerTypeLabel, resourceDisplayName, resourceTypeBreakdown, searchPlaceholder, structureDriftPresentation, structureVariantCountLabel, structureVariantSummary, shouldShowVariantSelector, structureVariantOptionLabel, resourceOverview, scopeLabel, productionNoticeVisible, PRODUCTION_OBSERVE_NOTICE, scanFailurePresentation, scanStatusPresentation, shardPatternLabel, shardPatternSummary, resourceTypeOptions, resourceTypeLabel, resourceTypeTone, resourceLocationSummary, parseLocatorQuery, serializeLocatorQuery, persistLocatorPageSize, readPersistedLocatorPageSize, hasExplicitPageSize, DEFAULT_PAGE_SIZE, locatorReturnPath, resourceVerifyOutcome, emptyResultGuidance, emptyCatalogGuidance, resourceSuggestionItems, consoleLinkErrorPresentation, resourceActionAffordances, calculateLocatorTableScrollHeight, verifyErrorPresentation, sqlHighlightTokens, jsonHighlightTokens, detectSearchIntent, keysetCursorFor, advanceKeysetAnchor, scanNextAttemptText, tableRowEstimateText, type KeysetCursorState } from '../features/resource-locator/resourceLocatorView';
import { decorateLocationHealth } from '../features/resource-locator/locationHealthView';
import { credentialFailureRows, scanCoverageBadge } from '../features/resource-locator/scanCoverageView';
import { buildResourceToConnectionUrl, buildConnectionUrlQuery, postCrossModuleNavToHost, CONNECTIONS_PATH, buildMcpQueryUrl, parseResourceLocatorFrom, labelOfFrom, RESOURCE_LOCATOR_PATH } from './crossModuleNav';
/* 2026-11-21 波8 B3 三件移交件的纯逻辑层：
 * ① 变体间结构 diff（structureDiff）：多变体双选对比的字段级差异行；
 * ② 分布/对账观测（resourceDistributionView 扩展）：分片模式分布条 + 扫描计数
 *    对账三元组 + provider 维计数；
 * ③ 类型色卡（typeTone）：字段类型着色的单源档位映射（A2 移交，消费方式见其头注释）。 */
import { diffStructureColumns, structureDiffSummary } from '../features/resource-locator/structureDiff';
import { normalizeShardPatternCounts, normalizeSourceReconcile, providerCountViews } from '../features/resource-locator/resourceDistributionView';
import { typeTagProps } from '../features/shared/typeTone';
// 刀4（2026-11-20 资源→配置打通）：复用连接中心 W3 的 cc-* 深链构造——同一 URL 契约
// 两端共用，不在资源页重拼一份（cc-ns/cc-group/cc-kw 的参数名漂移靠 import 收口）
import { connectionConfigProfileUrl } from '../features/connections/connectionColumnRenderers';
import LocatorHero from './LocatorHero';
import HealthHeatGrid from './HealthHeatGrid';
import { CommandPalette } from '../components/CommandPalette';
import { resourcePaletteGroups } from '../features/resource-locator/resourcePaletteView';
import SemanticTag from '../components/SemanticTag';
// 列漏斗（2026-11-21 W-FACET，ES 控制台 BrowserView QRT 列漏斗法则）：四列列头挂
// 值分布面板，点选即回写主筛选；分布/过滤/回写纯函数在 columnFunnelView.ts
import { attachColumnFunnels } from '../features/resource-locator/ColumnFunnel';
import {
  aggregateArrayFieldDistribution,
  buildFunnelEntries,
  RESOURCE_FUNNEL_LABELERS,
  RESOURCE_FUNNEL_TONES,
  toggleFunnelValue,
} from '../features/resource-locator/columnFunnelView';
import { InlineSearch } from '../components/InlineSearch';
// 波7 K5（2026-11-21 聚合识别三件套）：规模分布横条 + 实例×类型矩阵/跨源审计两抽屉
import { AdoptionAuditDrawer, InstanceTypeMatrixDrawer, MemberHistogramStrip, useListExpandedPreference } from '../features/resource-locator/ResourceDistributionDrawers';
import { normalizeMemberHistogram } from '../features/resource-locator/resourceDistributionView';
// 表结构表格视图的字段分层（主键 strong/类型 muted/数值 numeric——预览视图同款语言）
import { panelCellStyle, panelCellTone } from '../features/resource-locator/panelCellTone';
// 2026-11-19 R49 终审 P2-1 补迁：本页 message.useMessage() 整体迁 notify 单源
// （ConsoleApp 全局挂载的 NoticeHost 承载）——顶部 message 与 NoticeHost 左下角
// 两条反馈链路并存本身就是漂移源；文案逐字不变，error 档 notify 无对应落最近
// 警示档 warning（R23a 同口径）。
import { notify } from '../components/NoticeHost';
import { DrawerResizeHandle } from '../components/DrawerResizeHandle';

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
const EMPTY_OPTIONS: InfrastructureResourceOptionsVO = {
  environments: [],
  productTypes: [],
  resourceTypes: [],
  productionAvailable: false,
  refreshSources: [],
  catalogUpdatedAt: null,
  catalogOrigin: 'REAL',
};

/** 首点排序方向按列类型（2026-11-26 统一排序语义；模块级常量，排序回调无需列依赖）。 */
const RESOURCE_SORT_KIND: Record<string, SortKind> = {
  displayName: 'text',
  instanceCount: 'number',
  memberCount: 'number',
  lastSeenAt: 'time',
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

export default function ResourceLocatorPage() {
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
    const outcome = await copyWithManualFallback(value, label);
    if (outcome !== 'manual') {
      // 第五十三批：toast 带内容摘要——execCommand 假成功（返回 true 但剪贴板为空）
      // 当场可核对，不再「toast 成功、粘贴为空」两头骗；
      // 216 批 copiedToastText 统一出口：unverified 追加自救指引
      notify(copiedToastText(label, value, outcome), { tone: 'success' });
    }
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
  /* 2026-11-26：对账明细默认只露 6 个条（144px → ~48px，给表格让高），
     其余折叠成一颗「展开其余 N 个」——摘要读数仍在目录观测带里（36 个不一致）。 */
  const [reconcileExpanded, setReconcileExpanded] = useState(false);
  /* 2026-11-27：整条对账明细默认**收起**（48px → 0）——生产实测首行 top 405px，
     其中 48px 是这条明细带；摘要（「N 个不一致 / M 来源」）本就在目录观测带里常驻，
     明细改由点击摘要 chip 展开（aria-expanded 可读，键盘 Enter/Space 同权）。
     信息不丢：不一致的计数与三元组悬停仍在摘要上，明细只是一次点击之遥。 */
  const [reconcileStripOpen, setReconcileStripOpen] = useState(false);
  const RECONCILE_COLLAPSED_ROWS = 6;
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
  const [columnKeyword, setColumnKeyword] = useState<string>('');
  // Plan2-D2：结构预览/表格视图切换（纯视图态，不回读后端）
  const [structureView, setStructureView] = useState<StructureViewMode>('preview');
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
    const nodes: ReactNode[] = [];
    tokens.forEach((token, tokenIndex) => {
      const lowerText = token.text.toLowerCase();
      let from = 0;
      let hit = lowerText.indexOf(needle);
      let seq = 0;
      if (hit < 0) {
        nodes.push(
          <span key={`t${tokenIndex}`} className={`infra-ddl-token-${token.kind}`}>{token.text}</span>,
        );
        return;
      }
      while (hit >= 0) {
        if (hit > from) {
          nodes.push(
            <span key={`t${tokenIndex}p${seq}`} className={`infra-ddl-token-${token.kind}`}>
              {token.text.slice(from, hit)}
            </span>,
          );
        }
        nodes.push(<mark key={`t${tokenIndex}m${seq}`}>{token.text.slice(hit, hit + needle.length)}</mark>);
        count += 1;
        from = hit + needle.length;
        seq += 1;
        hit = lowerText.indexOf(needle, from);
      }
      if (from < token.text.length) {
        nodes.push(
          <span key={`t${tokenIndex}s`} className={`infra-ddl-token-${token.kind}`}>
            {token.text.slice(from)}
          </span>,
        );
      }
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
  // 第六十八轮·第二批（2026-09-08 卡顿根治）：资源主表窗口化渲染——与连接中心同款
  // （原生滚动 + 窗口切片 + 占位行），替换 rc-virtual-list（其每滚轮事件全量重渲
  // Body，6×CPU 实测 p95 180ms）。主题切换（纯 CSS 变量翻转）成本 ∝ DOM 节点数。
  /*
   * 2026-11-24 实测缺陷：首窗曾是 {0,0}，等「滚动/尺寸」同步 effect 回填。但同步 effect
   * 依赖 `records.length` 触发一次 `requestAnimationFrame`；一旦那一次 rAF 被清理、
   * 或 scroller 在那一刻查不到，窗口就**永久停在 0 行**——表现为「页脚 1-15/15 条，
   * 表体却是空态」（实测复现，滚一下也不恢复：没有行就没有滚动事件再触发同步）。
   * 首窗给一个**保守上限**（50 行，半页）而不是 0：先渲染出来，同步逻辑随后照常收敛。
   */
  const [renderWindow, setRenderWindow] = useState<WindowedRenderView>(
    { start: 0, count: 50 });
  const [measuredRowHeight, setMeasuredRowHeight] = useState(0);
  const [tableContentWidth, setTableContentWidth] = useState(0);
  // 表体滚动高度由视口实测驱动（初值仅撑到 useLayoutEffect 首跑前的第一帧）
  const [locatorTableScrollHeight, setLocatorTableScrollHeight] = useState(320);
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

  // 2026-11-24 深链：?resourceKey=<键> 直接打开该资源详情（MCP console-link 与外部
  // 分享共用）。只读坐标，不带凭据；键形白名单只挡路径分隔/尖括号等 URL 噪音
  // （真实键=64 位十六进制，mock/未来键形也放行，服务端自行校验），非法时忽略。
  // 读一次即弃——后续 URL 回写按既有 `from` 先例不认领此键。
  useEffect(() => {
    const key = new URLSearchParams(window.location.search).get('resourceKey');
    if (!key || !/^[A-Za-z0-9._:-]{1,128}$/.test(key)) {
      return;
    }
    setSelectedResourceKey(key);
    setDrawerOpen(true);
    void loadDetail(key);
  }, [loadDetail]);

  useEffect(() => {
    void loadOptions();
  }, [loadOptions]);

  // 第七轮：目录统计失败不再与"无统计"同叙事且不可恢复——独立失败位给重试入口
  const [catalogStatsFailed, setCatalogStatsFailed] = useState(false);
  // 2026-11-18：失败要说清原因。此前只显示「目录统计加载失败，点击重试」——
  // 用户无法区分超时、无权限、还是功能未启用，只能反复点。现在带上域码与 HTTP 码。
  const [catalogStatsErrorDetail, setCatalogStatsErrorDetail] = useState<string | null>(null);
  const loadCatalogStats = useCallback(() => {
    getCatalogStats()
      .then((stats) => {
        setCatalogStats(stats);
        setCatalogStatsFailed(false);
      })
      .catch((error: unknown) => {
        setCatalogStats(null);
        setCatalogStatsFailed(true);
        setCatalogStatsErrorDetail(requestFailureReason(error));
      });
  }, []);
  useEffect(() => {
    loadCatalogStats();
  }, [loadCatalogStats]);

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

  /* 常用视图（SavedView 扩 resource-locator）：四段编排在 useResourceSavedViews
     （与连接页 useConnectionSavedViews 同构，选型理由见该文件头注释）。本页只接两样：
     ① replaceQuery——视图反解产物走本页筛选单一入口（setMatchMode 派生态同步 +
     保留当前页长，applyQualifiedName 先例同款；URL 由 query→replaceState effect
     自动跟进，与深链机制不打架——setQuery 之外没有任何第二条改 URL 的路）；
     ② feedback——收口 notify（error 落 warning 档，tone 无 error，连接页 R36 先例）。 */
  const applySavedViewQuery = useCallback((next: InfrastructureResourceQuery) => {
    setMatchMode(next.matchMode || 'CONTAINS');
    setQuery({ ...next, pageSize: query.pageSize || DEFAULT_PAGE_SIZE });
  }, [query.pageSize]);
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
  } = useResourceSavedViews({ query, replaceQuery: applySavedViewQuery, feedback: savedViewFeedback });

  // Plan2-C3：命令面板。⌘K/Ctrl+K 原生监听（iframe 内门户若抢走快捷键，
  // 工具栏按钮是常备入口）；与连接页同名状态，便于两页对读。
  const [paletteOpen, setPaletteOpen] = useState(false);
  useEffect(() => {
    const onKeyDown = (event: KeyboardEvent) => {
      if ((event.metaKey || event.ctrlKey) && (event.key === 'k' || event.key === 'K')) {
        // 记忆性审计#1：KeepAlive 双页常驻，hidden 页让出 Ctrl+K（同连接页守卫）
        const root = document.querySelector('.infrastructure-resource-locator');
        if (root?.closest('.infra-keepalive-page')?.hasAttribute('hidden')) {
          return;
        }
        event.preventDefault();
        setPaletteOpen((open) => !open);
      }
      /* 二百三十八批 I3：Ctrl+F 唤起结果内查找（hidden 页让出，同 Ctrl+K 守卫） */
      if ((event.metaKey || event.ctrlKey) && (event.key === 'f' || event.key === 'F')) {
        const root = document.querySelector('.infrastructure-resource-locator');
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

  const applyMatchMode = useCallback((mode: InfrastructureMatchMode) => {
    setMatchMode(mode);
    updateFilter('matchMode', mode);
  }, [updateFilter]);

  // 形参收到 resourceKey 一项：本函数只用它定位（setSelectedResourceKey + loadDetail），
  // 收窄后表格行（整条 VO）与命令面板（只有 objectKey）都能直接传，无需伪造整条记录
  const openDetail = useCallback((
    record: Pick<InfrastructureResourceGroupVO, 'resourceKey'>,
    tabKey?: ResourceDetailTabKey,
  ) => {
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
    // A 表结构 tab 搜过字段，切 B 不残留（否则 B 的字段列表被静默过滤"少了"）
    setColumnKeyword('');
    setSelectedResourceKey(record.resourceKey);
    setDrawerOpen(true);
    // 记忆性审计#2：未显式指定 tab 时落回用户上次停留的 tab（「结构/定义」是排障
    // 高频停留位，每次回「位置」迫使重复点击）；显式传入（如「查看结构」跳转）仍优先
    setDetailTabKey(tabKey || lastDetailTabKeyRef.current || 'locations');
    setDetail(null);
    void loadDetail(record.resourceKey);
  }, [loadDetail]);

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
    // 关闭抽屉时在飞请求落地必须被守卫丢弃（并真中止请求——它读的是中间件）
    tableMetadataRequestRef.current += 1;
    tableMetadataAbortRef.current?.abort();
    definitionRequestRef.current += 1;
    definitionAbortRef.current?.abort();
    setTableMetadata(null);
    setTableMetadataLoading(false);
    setTableMetadataErrorCode(undefined);
    setSelectedVariantId(undefined);
    setColumnKeyword('');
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
      if (result.records.length === 1) {
        openDetail(result.records[0]);
        return;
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
  }, [parentDbResolving, openDetail, query.pageSize]);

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

  /* 2026-11-27：结构区环境维（跨环境对比）——资源族跨多环境时给切换，
     空 = 服务端自动 fail-over（原行为）。切环境重拉同一变体的结构。 */
  const [sourceEnvironment, setStructureEnvironment] = useState<string | undefined>();
  const selectVariant = useCallback((resourceKey: string, variantId: string) => {
    setSelectedVariantId(variantId);
    void loadTableMetadata(resourceKey, variantId, sourceEnvironment);
  }, [loadTableMetadata, sourceEnvironment]);

  /* ══ 波14 W-A7 任务3：结构预览展开出口 ══
   * 几十上百列字段挤在 300px 小窗内滚（.infra-structure-preview max-height），
   * 展开解除高度限制随抽屉整体滚——ResourceDistributionDrawers 固定高列表
   * 同款判例（useListExpandedPreference 记忆 + 展开钮挂视图切换行右缘）。 */
  const { expanded: structureExpanded, toggle: toggleStructureExpanded } = useListExpandedPreference('infra.locator.structureExpanded.v1');
  /* ══ 2026-11-21 波8 B3（任务7 变体间结构 diff）：多变体双选对比 ══
   * A 侧=当前变体（selectedVariantId 驱动的 tableMetadata，零额外请求）；
   * B 侧=对比变体（compareMetadata 独立拉取，不与主 metadata 竞态——各自的
   * requestRef）。对比开启时渲染字段级差异行（structureDiff 纯函数），关闭/
   * 换资源时整组状态随 detail 变化重置（下方 openDetail 已有重置链，这里
   * 只在 effect 内同步清 compare 态）。 */
  const [structureDiffOpen, setStructureDiffOpen] = useState(false);
  const [diffVariantB, setDiffVariantB] = useState<string>();
  const [compareMetadata, setCompareMetadata] = useState<InfrastructureTableMetadataVO | null>(null);
  const [compareLoading, setCompareLoading] = useState(false);
  const [compareErrorCode, setCompareErrorCode] = useState<string>();
  const compareRequestRef = useRef(0);
  const loadCompareMetadata = useCallback(async (resourceKey: string, variantId: string) => {
    const requestId = ++compareRequestRef.current;
    setCompareLoading(true);
    setCompareErrorCode(undefined);
    try {
      const result = await getInfrastructureTableMetadata(resourceKey, variantId);
      if (requestId === compareRequestRef.current) {
        setCompareMetadata(result);
      }
    } catch (error) {
      if (requestId === compareRequestRef.current) {
        setCompareMetadata(null);
        setCompareErrorCode(error instanceof ApiError && error.domainCode ? error.domainCode : 'REQUEST_FAILED');
      }
    } finally {
      if (requestId === compareRequestRef.current) {
        setCompareLoading(false);
      }
    }
  }, []);
  // 换资源/关抽屉时清对比态（diff 开关与 B 变体选择不跨资源残留）
  useEffect(() => {
    setStructureDiffOpen(false);
    setDiffVariantB(undefined);
    setCompareMetadata(null);
    setCompareErrorCode(undefined);
  }, [selectedResourceKey]);
  // 对比开启即拉 B 侧元信息（B 变体切换重拉；请求 ref 防晚到错位）
  useEffect(() => {
    if (!structureDiffOpen || !selectedResourceKey || !diffVariantB) {
      return;
    }
    void loadCompareMetadata(selectedResourceKey, diffVariantB);
  }, [structureDiffOpen, selectedResourceKey, diffVariantB, loadCompareMetadata]);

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
      Modal.confirm({
        title: '关闭进度弹窗？',
        content: '关闭不等于取消，任务将在后台继续；完成后本页目录不会自动刷新，重新查询或刷新页面即可看到结果。',
        okText: '关闭弹窗',
        cancelText: '继续等待',
        onOk: () => {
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

  // 表体高度 = 视口底 - 表体顶 - 分页区，替代旧 vh 魔法数字公式（少扣 64px 分页区，契约测试封锁该字面量回魂）。
  // 观察 page + 表格本体：工具栏换行/筛选 chips 出现只改变表格 flex item 高度，page 尺寸不变。
  useLayoutEffect(() => {
    let frame = 0;
    const page = pageRef.current;
    if (!page) return;
    const updateHeight = () => {
      window.cancelAnimationFrame(frame);
      frame = window.requestAnimationFrame(() => {
        // 2.0.44 根因修复:虚拟滚动模式下 .ant-table-body 不存在(滚动容器是
        // .ant-table-tbody-virtual)——旧选择器自 2.0.32 起永远查空,表高卡死在
        // 初始 320px(用户两天'下面空挡很大'的真根因)。双选择器 + records 变化重测。
        // 2026-09-01 第三形态:**0 行时(空态/失败态)virtual body 与 tbody-virtual
        // 都不渲染**——量高直接跳过,scroll.y 卡死 320,表体塌成一条、分页器悬空、
        // 下方大空白(用户截图圈红,与连接中心空态撑满不一致)。兜底:用表头底沿
        // 当 bodyTop,scroll.y 照常撑到视口底——空态与连接中心同款沉到底。
        const body = page.querySelector<HTMLElement>('.infra-resource-table .ant-table-body')
          || page.querySelector<HTMLElement>('.infra-resource-table .ant-table-tbody-virtual');
        const head = page.querySelector<HTMLElement>('.infra-resource-table .ant-table-thead');
        if (!body && !head) return;
        const bodyTop = body
          ? body.getBoundingClientRect().top
          : head!.getBoundingClientRect().bottom;
        // 二百四十五批：244 批聚合条（Table.Summary fixed → 表体之下的
        // div.ant-table-summary，zIndex 2）是 64px 预留之外的新增占层——不扣它，
        // 聚合条压住分页器上沿、pager 底被 page overflow:hidden 裁切（产线截图圈红）。
        // 实测其高度并入预留，空态无聚合条时为 0 不多扣。
        const aggFooter = page.querySelector<HTMLElement>('.infra-resource-table .ant-table-summary');
        const nextHeight = calculateLocatorTableScrollHeight(
          window.innerHeight,
          bodyTop,
          64 + (aggFooter ? aggFooter.offsetHeight : 0),
        );
        // 2.0.106 抖动断环（用户实报「特定窗口大小疯狂抖动」终审根因）：本 effect
        // 观察的 page/tableEl 尺寸受 setLocatorTableScrollHeight 驱动（scroll.y→表体
        // 高→tableEl 高），「量高→setState→被量对象变→RO 再触发」在窗口高度临界带
        // 无限互驱。4px 滞回吸收亚像素/滚动条槽摆动（真实布局变化远超 4px 不受影响）。
        setLocatorTableScrollHeight((current) =>
          current === nextHeight || Math.abs(current - nextHeight) < 4 ? current : nextHeight);
      });
    };
    updateHeight();
    const resizeObserver = new ResizeObserver(updateHeight);
    resizeObserver.observe(page);
    const tableEl = page.querySelector<HTMLElement>('.infra-resource-table');
    if (tableEl) {
      resizeObserver.observe(tableEl);
    }
    window.addEventListener('resize', updateHeight);
    return () => {
      window.cancelAnimationFrame(frame);
      resizeObserver.disconnect();
      window.removeEventListener('resize', updateHeight);
    };
  }, [records.length]);
  // 宽屏列填充（React 状态驱动）：容器宽进状态，末列宽度在列定义里直接算好
  // （computeLastColumnFill）——scroll.y 双表结构的 header/body colgroup 由
  // rc-table 按同一列定义渲染，天然对齐；无 DOM mutation/观察器竞争。
  // 二百四十六批：表格列表首载后才条件挂载（listLoadedOnce 门），本 effect 空依赖
  // 只跑一次会在容器不存在时早退——RO 永远失联、tableContentWidth 恒 0、填充从未
  // 生效（宽视口表头被 Chrome 比例拉伸而表体保持声明宽 → 表头/表体逐列错位）。
  // 修=RO 挂常驻 page 根（表格插入时 page 高度跳变必触发），回调内重查容器；
  // records.length 兜底重测。
  useEffect(() => {
    // 填充基准 = 容器宽（.infra-resource-table 含滚动条槽）——若用 body
    // clientWidth（少一个滚动条宽），header 表按比例压缩产生渐进列错位。
    const page = pageRef.current;
    if (!page) {
      return;
    }
    const update = () => {
      const container = page.querySelector<HTMLElement>('.infra-resource-table');
      const w = container ? container.clientWidth : 0;
      // 2.0.106 抖动断环：与 ConnectionsPage 的 measure 同款「量宽→fill 列宽变→滚动
      // 条进出→RO 再触发」反馈环，16px 滞回断环（判例详见彼处注释）。
      setTableContentWidth((current) =>
        current === w || Math.abs(current - w) < 16 ? current : w);
    };
    update();
    const observer = new ResizeObserver(update);
    observer.observe(page);
    const tableEl = page.querySelector<HTMLElement>('.infra-resource-table');
    if (tableEl) {
      observer.observe(tableEl);
    }
    window.addEventListener('resize', update);
    return () => {
      observer.disconnect();
      window.removeEventListener('resize', update);
    };
  }, [records.length]);
  // 窗口化：滚动→窗口同步（rAF 合帧 + covers 短路）——滚动容器是 .ant-table-body
  //（scroll.y fixHeader 内滚），窗口滑移经 scrollTop 补偿防内容跳动。
  useEffect(() => {
    const page = pageRef.current;
    const scroller = page?.querySelector<HTMLElement>('.infra-resource-table .ant-table-body');
    if (!scroller || records.length === 0) {
      return;
    }
    const rowHeight = measuredRowHeight || 65;
    let frame = 0;
    const sync = () => {
      window.cancelAnimationFrame(frame);
      frame = window.requestAnimationFrame(() => {
        startTransition(() => {
          setRenderWindow((prev) => {
            if (renderWindowCovers(
              prev, scroller.scrollTop, scroller.clientHeight, rowHeight, records.length,
            )) {
              return prev;
            }
            const next = calculateRenderWindow(
              scroller.scrollTop, scroller.clientHeight, rowHeight, records.length);
            return prev.start === next.start && prev.count === next.count ? prev : next;
          });
        });
      });
    };
    sync();
    scroller.addEventListener('scroll', sync, { passive: true });
    return () => {
      window.cancelAnimationFrame(frame);
      scroller.removeEventListener('scroll', sync);
    };
  }, [records.length, measuredRowHeight]);
  // 行高校准：实测首行高（资源行双行内容 ≈65px，产线实测）
  useLayoutEffect(() => {
    if (records.length === 0) {
      setMeasuredRowHeight(0);
      return;
    }
    const row = pageRef.current
      ?.querySelector<HTMLElement>('.infra-resource-table .ant-table-tbody > tr.ant-table-row');
    if (!row) return;
    const h = row.offsetHeight;
    setMeasuredRowHeight((current) => (current === h ? current : h));
  }, [records.length]);
  // 滑移位置稳定交给原生 scroll anchoring（同连接页 69 轮注释）。
  /* ═══ 二百三十八批 I3/I4：结果内查找 + 表数据导出 ═══
     搜索=过滤模式（只看命中行，命中集通常小则全渲染；>300 截断防拖垮窗口化）；
     「所见即所搜」：扫描范围=当前页 records × 可见列。 */
  const [searchOpen, setSearchOpen] = useState(false);
  const [searchOnlyMatches, setSearchOnlyMatches] = useState(true);
  /* 二百四十四批·校准：150ms 防抖（es useGridSearch debounceMs 口径）——
     kw 逐键回显，appliedKw 延迟生效；关闭时挂起作废+立即清（es RT 关闭语义） */
  const { kw: searchKw, appliedKw: searchAppliedKw, onChange: onSearchKwChange, reset: resetSearchKw } = useSearchDebounce();
  // 搜索态门控（须先于 columns memo——列渲染的逐格高亮读它）
  const searchActive = searchOpen && isSearching(searchAppliedKw);
  // 命中游标值态（hitCount/hitCurrentRow/导航回调在命中集算出之后声明）
  const [hitIdx, setHitIdx] = useState(0);


  // 记忆性第二批 #6：表格列显隐/密度偏好（localStorage 持久化；merge 纯函数在
  // resourceTablePrefs，范式与连接中心 infra.conn.tablePrefs 同源泛化）。
  // 纯函数模块禁访问 localStorage（node 测试环境崩），兜底放页面初始态 try/catch。
  // 记忆性 #12（2026-09-06）：抽屉宽度拖拽+记忆（undefined=回默认，43 轮起 1080）
  const { drawerWidth, startDrawerResize, resetDrawerWidth } = useResizableDrawer('infra.locator.drawerWidth.v1');
  // 第四十八轮：定义字段表/索引表列宽拖拽+记忆（与主表/面板子表同范式，独立命名空间）
  // R185 W-F1：解构键盘调宽回调——扫描状态/结构对比两张新拖表照 ExportDrawer（R168）
  // 范式给柄补 ←/→ ±8、Shift ±24、Home 复位（复制既有实现，钳制由 hook 内收敛）。
  const { colWidths: defColWidths, resetColumnWidth: resetDefColWidth, setColumnWidths: setDefColumnWidths } = useColumnWidths('infra.locator.defColWidths.v1');
  /** 定义字段表排序（受控）：caret/三态/文案/aria 与列表同一语言（2026-11-27）。 */
  const [defSort, setDefSort] = useState<{ key: string; order: 'ascend' | 'descend' } | null>(null);
  // 第六十三轮：索引表横向滚动宽随列宽记忆联动（拖宽后滚动范围同步）
  const idxScrollX = (defColWidths['idx|name'] ?? 200)
    + (defColWidths['idx|type'] ?? 80);
  // 2026-11-18：包成 useCallback——它是 tabs memo 的依赖之一，每次渲染新函数会让
  // 该 memo 永不命中；hook 返回的 start/reset 本身已是 useCallback，故此处稳定。
  // R185 W-F1：可选 currentWidth（当前渲染宽）——给了就走 ExportDrawer（R168 键盘
  // 可达性范式）的 separator 语义 + ←/→ 调宽 + Home 复位；不给则保持旧鼠标/双击
  // （idx|columns 等自适应列没有可算的当前宽，键盘路径无从起步，不硬造）。
  // 终审 P2 补刀：不给 currentWidth 时连 tabIndex 一起卸——可聚焦但按键无响应是
  // 死焦点（可达性禁区，SourcesPage R185 同判例）；鼠标/双击路径不受影响。
  /* 2026-11-27 收编：th 只带列序锚（data-resizable），可见手柄/键盘/ARIA 走统一组件；
   * 拖拽与 ←/→ 均按表头行实测列序做「右侧让位」（不再是只改本列）。 */
  const defResizeProps = useCallback((widthKey: string, _currentWidth?: number) => ({
    'data-panel-resizable': widthKey,
    'data-resizable': widthKey,
  } as unknown as React.TdHTMLAttributes<HTMLTableCellElement>), []);
  const defResizeCell = useMemo(() => createHeaderResizeCell({
    min: PANEL_COL_MIN_WIDTH,
    max: PANEL_COL_MAX_WIDTH,
    widthOf: (key) => defColWidths[key] ?? 120,
    onDragStart: (key, event) => beginTableColumnResize({
      event,
      key,
      baseWidth: defColWidths[key] ?? 120,
      minWidth: PANEL_COL_MIN_WIDTH,
      maxWidth: PANEL_COL_MAX_WIDTH,
      onCommit: (widths) => setDefColumnWidths(widths),
    }),
    onReset: (key) => resetDefColWidth(key),
    onKeyDown: (key, event) => {
      const cell = (event.currentTarget as HTMLElement).closest('th');
      if (event.key === 'Home') {
        event.preventDefault();
        resetDefColWidth(key);
        return;
      }
      if (event.key !== 'ArrowLeft' && event.key !== 'ArrowRight') {
        return;
      }
      event.preventDefault();
      const base = cell
        ? Math.round(cell.getBoundingClientRect().width)
        : defColWidths[key] ?? 120;
      const step = event.shiftKey ? 24 : 8;
      const { next, changed } = yieldedRowWidths({
        row: cell?.parentElement ?? null,
        key,
        px: base + (event.key === 'ArrowRight' ? step : -step),
        min: PANEL_COL_MIN_WIDTH,
        max: PANEL_COL_MAX_WIDTH,
      });
      if (changed) {
        setDefColumnWidths(next);
      }
    },
  }), [defColWidths, resetDefColWidth, setDefColumnWidths]);
  /** 定义字段表排序并入全站统一语言（2026-11-27）：与抽屉子表同一套 caret/三态/文案。 */
  const defSortProps = useCallback((key: string, title: string, kind: SortKind) => {
    const current = defSort?.key === key ? defSort.order : null;
    const sortDirections: Array<'ascend' | 'descend' | null> = kind === 'text'
      ? ['ascend', 'descend', null]
      : ['descend', 'ascend', null];
    return {
      sortIcon: consoleSortIcon,
      sortDirections,
      sortOrder: current,
      // 与四张列表同一句法（sortCycleLabel 单源；状态由 sortOrder/aria-sort 表达）。
      showSorterTooltip: { title: sortCycleLabel(title, kind) },
    };
  }, [defSort]);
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
        // 二百四十四批（E 批）：列序/前 N 列冻结偏好
        order: next.order,
        freezeN: next.freezeN,
      }));
    } catch {
      /* 非浏览器环境/隐私模式：仅内存态 */
    }
  }, []);
  // 列宽拖拽记忆（2026-09-06 第三十三轮上量到资源页）：与连接中心同构——右缘 8px
  // 热区判定防 sorter/列头说明误触；实时跟随直改 colgroup col 宽（virtual 滚动下
  // 表头仍是普通 colgroup，实测验证见 7.0-18）；松手才写 state+storage。
  /** 单列设定（键盘/列菜单）也走右侧让位：表头实测宽快照 + yield，一次提交。 */
  const applyColumnWidth = useCallback((key: string, px: number) => {
    const scope = document.querySelector('.infrastructure-resource-locator');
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
    const next = index >= 0
      ? yieldResizeWidths(columns, index, px)
      : [{ key, width: px }];
    const widths = { ...tablePrefs.widths };
    next.forEach((column) => {
      widths[column.key] = Math.min(1200, Math.max(40, Math.round(column.width)));
    });
    applyTablePrefs({ ...tablePrefs, widths });
  }, [applyTablePrefs, tablePrefs]);

  /* R9 排序下推单口（2026-11-19，CMP es 法则 8/19；连接中心 applyTableSort 对位）：
     资源表排序是服务端语义（sortBy/sortOrder 写回 query，跨页排序），此前只活在
     Table onChange 的内联体里——列头键盘（Enter/Space）与点击必须走同一条路径，
     抽成单口后键盘接线不再复制排序规则（两处口径必漂移）。 */
  /* 2026-11-26 统一排序语义（与连接/MCP 审计同一份 tableKit）：首点方向按列类型——
     文本升序；数量/时间降序（先看最多/最新）。antd 首点恒发 ascend，这里在
     「换列/从未排序进入」时改写成首点方向，受控 sortOrder 随即显示反向三角。
     列类型表是模块级常量（RESOURCE_SORT_KIND），useCallback 无需把它列进依赖。 */
  const applyResourceSort = useCallback((field: string, order: 'ascend' | 'descend' | undefined) => {
    // 服务端白名单第二道防线：instanceCount / lastSeenAt / displayName（URL 往返键）。
    // 波8 B3：成员数列 dataIndex=physicalResourceCount 映射服务端排序键 memberCount
    // （投影表 member_count 列——前端 VO 字段名与服务端投影列名不同物，此处对齐）。
    const key = field === 'instanceCount' || field === 'lastSeenAt' || field === 'displayName'
      ? field
      : field === 'physicalResourceCount' ? 'memberCount' : null;
    if (!order || !key) {
      setQuery((current) => ({ ...current, sortBy: undefined, sortOrder: undefined, pageNum: 1 }));
      return;
    }
    setQuery((current) => {
      const firstOnColumn = current.sortBy !== key;
      const direction: SortDirection = firstOnColumn
        ? firstSortDirection(RESOURCE_SORT_KIND[key] ?? 'text')
        : (order === 'descend' ? 'desc' : 'asc');
      return { ...current, sortBy: key, sortOrder: direction, pageNum: 1 };
    });
  }, []);

  /** 键盘/双击复位只在「偏好空间」让位：渲染宽含宽屏填充，写回 DOM 宽会被填充
      二次叠加（实测 ArrowRight +8 变成 +32）。 */
  const applyColumnPreference = useCallback((key: string, px: number) => {
    const scope = document.querySelector('.infrastructure-resource-locator');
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
    event: React.MouseEvent<HTMLTableCellElement>,
    key: string,
    baseWidth: number,
  ) => {
    // 2026-11-27 统一「右侧让位」拖拽（连接表同款）：拖右缘向右只压右侧邻列。
    beginTableColumnResize({
      event,
      key,
      baseWidth,
      onCommit: (widths) => {
        const next = { ...tablePrefs.widths };
        Object.entries(widths).forEach(([target, px]) => {
          next[target] = Math.min(1200, Math.max(40, Math.round(px)));
        });
        applyTablePrefs({ ...tablePrefs, widths: next });
      },
    });
  }, [applyTablePrefs, tablePrefs]);

  /** onHeaderCell 工厂：th 上标记可拖拽列并接 mousedown（右缘热区在 startColumnResize 判定）。
   *  二百四十四批（E 批）：同工厂挂列头右键菜单（列管理组）。 */
  const resourceColumnResize = useCallback((key: string, baseWidth: number) => ({
    'data-resizable': key,
    onMouseDown: (event: React.MouseEvent<HTMLTableCellElement>) => {
      startColumnResize(event, key, baseWidth);
    },
    onContextMenu: (event: React.MouseEvent) => {
      event.preventDefault();
      setColMenu({ x: event.clientX, y: event.clientY, colKey: key });
    },
  }), [startColumnResize]);

  /* 二百四十四批（E 批）：列头右键菜单——列管理组（复制列名/隐藏/置首/移位/冻结）。
     列序走 prefs.order（reorderArr 消费），冻结走 freezeN（名称列恒冻结=行身份）。 */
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


  const applyTableDensity = useCallback((density: Density) => {
    applyTablePrefs({ ...tablePrefs, density });
  }, [applyTablePrefs, tablePrefs]);
  const toggleColumnVisibility = useCallback((visibleKeys: string[]) => {
    const visible = new Set(visibleKeys);
    applyTablePrefs({
      density: tablePrefs.density,
      columns: RESOURCE_DEFAULT_COLUMNS.map((column) => ({
        ...column,
        // 资源名称列不可隐藏：fixed sticky 依赖列存在，也是行身份的最小集。
        visible: column.fixed === 'left' ? true : visible.has(column.key),
      })),
    });
  }, [applyTablePrefs, tablePrefs.density]);
  const resetTablePrefs = useCallback(() => {
    applyTablePrefs(mergeResourceTablePrefs(null));
  }, [applyTablePrefs]);

  // 列宽恢复默认（2026-09-06 第三十三轮同款上量）：只清 widths 保留显隐/密度，
  // widths 为空时按钮不渲染。
  const resetColumnWidths = useCallback(() => {
    applyTablePrefs({ ...tablePrefs, widths: undefined });
  }, [applyTablePrefs, tablePrefs]);

  // 列装配下沉到 features/resource-locator/resourceColumns（纯工厂，便于单测/复用）；
  // 依赖数组与原内联 memo 等价：records 必须入依赖——「库/Schema」按当前结果集条件
  // 出列；startColumnResize 变化即 resourceColumnResize 变化（后者 deps 仅前者）；
  // copySafeIdentifier 稳定（依赖 []）：2026-11-19 R49 终审 P2-1 补迁后内部改用模块级
  // notify（引用恒定），此前的 messageApiRef 镜像防御随 useMessage 一起退役，故可安全入依赖。
  const columns = useMemo<TableProps<InfrastructureResourceGroupVO>['columns']>(
    () => buildResourceColumns({
      tablePrefs,
      records,
      query,
      searchActive,
      searchAppliedKw,
      tableContentWidth,
      resourceColumnResize,
      applyColumnWidth: applyColumnPreference,
      openDetail,
      copySafeIdentifier,
      // 窄档只留身份与状态四列（见 resourceColumns 注释）
      compact: typeof window !== 'undefined' && window.matchMedia('(max-width: 640px)').matches,
    }),
  [copySafeIdentifier, openDetail, query, records, tablePrefs, resourceColumnResize, applyColumnPreference, tableContentWidth, searchActive, searchAppliedKw],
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

  const searchHitRows = useMemo(
    () => computeMatchedRows(records, searchCols, searchGetText, searchAppliedKw),
    [records, searchCols, searchGetText, searchAppliedKw],
  );
  const { rows: searchCappedRows, capped: searchCapped } = useMemo(
    () => capMatched(searchHitRows, 300),
    [searchHitRows],
  );
  const searchHitIds = useMemo(
    () => new Set(searchCappedRows.map(r => (r as unknown as { resourceKey: string }).resourceKey)),
    [searchCappedRows],
  );
  const visibleSource = searchActive && searchOnlyMatches ? searchCappedRows : records;
  /* 二百四十四批（I3 尾巴）：命中游标（es HitNav 对位）——hitIdx 值态已上移；
     收缩钳制：关键词变化使命中集缩小时钳到新 count（保住「还在看的那条」）。 */
  const hitCount = searchActive ? searchCappedRows.length : 0;
  useEffect(() => {
    setHitIdx((current) => (current > hitCount ? hitCount : current));
  }, [hitCount]);
  const hitCurrentRow = searchActive && hitIdx >= 1 ? searchCappedRows[hitIdx - 1] : undefined;
  // 窗口化定位：命中行可能不在当前渲染窗——直接设 scrollTop 让 onScroll 滑窗把
  // 该行渲染出来（顺 windowedTable 路径，不与占位 tr 争夺 DOM）
  const scrollHitRowIntoView = useCallback((idx: number) => {
    const row = searchCappedRows[idx - 1];
    if (!row) return;
    const visibleIdx = searchOnlyMatches ? idx - 1 : visibleSource.indexOf(row);
    if (visibleIdx < 0) return;
    const body = document.querySelector<HTMLElement>('.infra-resource-table .ant-table-body');
    if (!body) return;
    const rowH = measuredRowHeight || 65;
    body.scrollTop = Math.max(0, rowH * visibleIdx - body.clientHeight / 3);
  }, [searchCappedRows, searchOnlyMatches, visibleSource, measuredRowHeight]);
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

  /* ═══ R5 表内查找（2026-11-19，游标模式；CMP es 法则 15/16，连接中心 A1 同款接线）═══
     与上面 238 批「结果内查找」（过滤模式，searchOpen 体系）互补：本条不过滤数据源，
     命中行原地高亮；Ctrl+F 由 hook 在 document 捕获级接管（stopPropagation 阻断
     上面 window 级旧 Ctrl+F 监听，防双条同开——连接中心同款接管语义）。
     cellText 用页面自己的列文本器（searchCols × searchGetText，走
     RESOURCE_COLUMN_SEARCH_TEXT 的中文类型标签）拼列文本而非整行 JSON——
     消除连接区域壳「拿不到列文本器只能 JSON 兜底」的枚举码/翻译文案漏检风险。 */
  const findContainerRef = useRef<HTMLElement | null>(null);
  // 滚动容器是 scroll.y 内滚的 .ant-table-body（渲染后同步；hook 用它做可见性判定与行定位）
  useEffect(() => {
    findContainerRef.current = pageRef.current
      ?.querySelector<HTMLElement>('.infra-resource-table .ant-table-body') ?? null;
  });
  const findCellText = useCallback(
    (row: InfrastructureResourceGroupVO) => searchCols
      .map((col) => String(searchGetText(row, col) ?? ''))
      .join(' '),
    [searchCols, searchGetText],
  );
  const tableFind = useTableFind<InfrastructureResourceGroupVO>({
    // 所见即所搜：筛选/分页后的 visibleSource（非窗口切片——命中计数覆盖整页所见集）
    rows: visibleSource,
    rowKey: (row) => row.resourceKey,
    cellText: findCellText,
    containerRef: findContainerRef,
    enabled: visibleSource.length > 0,
    // R29（2026-11-19）：窗口化兜底下沉——命中行在渲染窗外（DOM 无该行）时 hook 回调，
    // 按行高直推 scrollTop，滚动监听滑窗把该行渲染出来（navRowFocus 同款机制）；
    // 落点按 clientHeight/2 预居中，滑窗渲染完成后行已在视口中央附近。
    // 替代此前页面侧的私有补偿 effect（重复的 rowState 扫描 + renderWindow 判断——
    // hook 只在行不在 DOM 时回调，判断已内化，第三张窗口化表复用时不必再抄一份）。
    onCursorOutOfView: (rowIndex) => {
      const scroller = document.querySelector<HTMLElement>('.infra-resource-table .ant-table-body');
      if (!scroller) return;
      const rowH = measuredRowHeight || 65;
      scroller.scrollTop = Math.max(0, rowH * rowIndex - scroller.clientHeight / 2);
    },
  });
  // 查找条（连接中心同款四件套，全内联样式零 CSS 预算）：input + N/M 计数 + ↑↓ + ✕，
  // Enter/Shift+Enter 游标、Esc 关条；经 title 槽挂表头行右端（marginLeft:auto 右靠）
  const findBar = tableFind.findOpen ? (
    <div
      style={{ display: 'inline-flex', alignItems: 'center', gap: 2 }}
      onKeyDown={(event) => event.stopPropagation()}
    >
      <input
        ref={tableFind.findInputRef}
        value={tableFind.findQuery}
        placeholder="表内查找…"
        aria-label="表内查找"
        onChange={(event) => tableFind.setFindQuery(event.target.value)}
        onKeyDown={(event) => {
          if (event.key === 'Enter') {
            event.preventDefault();
            if (event.shiftKey) tableFind.prev();
            else tableFind.next();
          }
          if (event.key === 'Escape') {
            event.preventDefault();
            tableFind.close();
          }
        }}
        style={{
          width: 140, fontSize: 12, padding: '1px 6px', borderRadius: 4,
          border: '1px solid var(--qh-border)', outline: 'none',
        }}
      />
      <span style={{ fontSize: 11, whiteSpace: 'nowrap', minWidth: 44, textAlign: 'center' }}>
        {tableFind.hitIndex}/{tableFind.hitCount}
      </span>
      {([
        ['上一个命中', '↑', tableFind.prev],
        ['下一个命中', '↓', tableFind.next],
        ['关闭查找', '✕', tableFind.close],
      ] as const).map(([label, glyph, onClick]) => (
        <button
          key={label}
          type="button"
          aria-label={label}
          onClick={onClick}
          style={{
            border: 'none', background: 'transparent', cursor: 'pointer',
            fontSize: 12, lineHeight: '20px', padding: '0 4px', borderRadius: 4,
          }}
        >
          {glyph}
        </button>
      ))}
    </div>
  ) : null;

  /* ═══ R7+R9 列头键盘（2026-11-19，CMP es 法则 8/19；连接中心 columnsKeyboard 同款，
     在 visibleColumns 的 onHeaderCell 之上再包一层，不 hack DOM）═══
     ① R9 排序列 th 默认不可 Tab——tabIndex/role:'button' 让键盘可达，Enter/Space 走
        applyResourceSort 单口；排序周期对齐本表 sortDirections:['descend','ascend']
        的点击循环：无序→descend→ascend→无序（连接表 ascend 起步，各随其既有路径）。
     ② R7 列宽柄键盘：聚焦后 ←/→ ±32px（Shift ±96，基于 column.width 所见宽起调）、
        非排序列 Enter=fit（按当前数据列文本最大宽估算：非 ASCII 12px/ASCII 7px + 32px
        padding，钳 40..1200——文本走 searchGetText，与查找/导出同口径含中文标签）。 */
  const columnsKeyboard = useMemo<TableProps<InfrastructureResourceGroupVO>['columns']>(
    () => (visibleColumns ?? []).map((column) => {
      if (!column) return column;
      // 装配层 onHeaderCell 形参按 ColumnType 语义收窄调用（资源表无分组列）
      const baseOnHeaderCell = column.onHeaderCell as
        ((record: InfrastructureResourceGroupVO, rowIndex?: number) => Record<string, unknown>) | undefined;
      // 列键：dataIndex 优先（widths 注册表以 dataIndex 为键），操作列只有 key
      const key = String((column as { key?: string }).key
        ?? (column as { dataIndex?: string | string[] }).dataIndex ?? '');
      const sortable = Boolean(column.sorter);
      const curOrder = query.sortBy === key
        ? (query.sortOrder === 'desc' ? 'descend' : 'ascend')
        : undefined;
      return {
        ...column,
        onHeaderCell: ((record: InfrastructureResourceGroupVO, rowIndex?: number) => ({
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
              applyResourceSort(key, curOrder === 'descend' ? 'ascend' : curOrder === 'ascend' ? undefined : 'descend');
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
        })) as NonNullable<NonNullable<TableProps<InfrastructureResourceGroupVO>['columns']>[number]['onHeaderCell']>,
      };
    }),
    [visibleColumns, query.sortBy, query.sortOrder, tablePrefs, applyColumnWidth, applyColumnPreference, applyResourceSort, visibleSource, searchGetText],
  );
  /* 二百四十四批（I3 尾巴）：表底聚合条——聚合基座=visibleSource（所析=所见）：
     只看命中行时 Σ 实例数即命中资源的成员总量，与搜索/过滤联动；
     实例数=数值聚合，类型/产品/状态列=distinct 种数（单值不展示）。 */
  const aggCells = useMemo(() => {
    if (!visibleSource.length) return null;
    const cells = new Map<string, string>();
    const numericCols = ['instanceCount'];
    const distinctCols = ['resourceType', 'productType', 'catalogStatus', 'structureStatus'];
    const anyRow = (r: InfrastructureResourceGroupVO) => r as unknown as Record<string, unknown>;
    for (const key of numericCols) {
      const text = aggCellText('numeric', visibleSource.map((r) => anyRow(r)[key]));
      if (text) cells.set(key, text);
    }
    for (const key of distinctCols) {
      const text = aggCellText('distinct', visibleSource.map((r) => anyRow(r)[key]));
      if (text) cells.set(key, text);
    }
    return cells;
  }, [visibleSource]);
  /* 二百五十四批二改（工具栏 2 行定稿）：更多筛选激活计数（弹层内全部维度）；
     二百六十五批：激活值摘要入按钮 title——计数之外悬停即可见具体筛选值
     2026-11-21 波9 W-F6：位置健康并入弹层（第五维度），计数/摘要同链 */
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
  /* 二百六十九批（激活值摘要呈现迭代）：按钮内嵌激活值摘要——计数之外悬停即可见
     具体筛选值；值域超过 3 段时截断加 … 尾标，按钮宽度可控 */
  const moreFilterLabel = useMemo(() => {
    const values = moreFilterSummary ? moreFilterSummary.split(' · ') : [];
    if (!values.length) return '更多筛选';
    return `更多筛选 · ${values.slice(0, 3).join(' · ')}${values.length > 3 ? ' · …' : ''}`;
  }, [moreFilterSummary]);
  /* 二百七十二批（265 深化定稿）：弹层内实时预览的配套动作——一键清空弹层筛选，
     免逐个打开 Select 逐项移除；无激活筛选时摘要条不渲染 */
  const clearMoreFilters = useCallback(() => {
    updateFilter('environments', undefined);
    updateFilter('productTypes', undefined);
    updateFilter('resourceTypes', undefined);
    updateFilter('structureStatuses', undefined);
    updateFilter('locationHealth', undefined);
  }, [updateFilter]);
  /* 二百五十四批（紧凑化）：聚合统计移入分页行左位（用户实报底部统计占行）——
     tfoot（summary={aggSummary}）删除后表体可视高度再 +34px；245 批的预留实测
     无 summary 时自动回落 64。聚合口径不变：100 行 + Σ/均/distinct（基座=visibleSource）。 */
  const aggPagerText = useMemo(() => {
    if (!aggCells) return null;
    return [rowCountText(visibleSource.length), ...aggCells.values()].join(' · ');
  }, [aggCells, visibleSource.length]);
  const [ctxMenu, setCtxMenu] = useState<{ x: number; y: number; record: InfrastructureResourceGroupVO } | null>(null);
  const windowedRecords = useMemo(
    () => (visibleSource.length === 0
      ? visibleSource
      : visibleSource.slice(renderWindow.start, renderWindow.start + renderWindow.count)),
    [visibleSource, renderWindow],
  );
  const windowSpacers = useMemo(
    () => calculateWindowSpacers(
      renderWindow.start, renderWindow.count, measuredRowHeight || 65, visibleSource.length),
    [renderWindow, visibleSource.length, measuredRowHeight],
  );
  // 二百四十六批：antd 6 MeasureCell 仅在挂载时上报一次列宽（useLayoutEffect []),
  // 244 批列填充/列宽拖拽是挂载后变更——表头 colgroup 停在挂载宽（240 vs 填充后 286），
  // 横向滚动后表头/表体逐列错位（用户实报「第一列冻结但表头没跟着走」割裂）。
  // 以声明列宽签名为 key 重挂测量行：宽度一变即重报最新宽度，表头 colgroup 收敛；
  // 测量行 aria-hidden height:0，重挂无视觉/滚动/焦点影响。
  const declaredWidthSignature = useMemo(
    () => (columns ?? []).map((column) => `${(column as { key?: string }).key ?? ''}:${column.width}`).join('|'),
    [columns],
  );
  /*
   * 2026-11-19：spacers 与列宽签名改走 ref 镜像，wrapper 的 useMemo 依赖清空。
   * 与连接页同一根因：依赖含 `windowSpacers` → 每次窗口滑移产生新的 wrapper 函数身份 →
   * antd 判定组件被替换 → 整表 tbody 重挂载 → 聚焦行被卸载、焦点落到 <body>。
   * （连接页已实测修复：135 个采样点全部保持 TR。）
   */
  const windowSpacersRef = useRef(windowSpacers);
  windowSpacersRef.current = windowSpacers;


  const windowTbodyComponents = useMemo<TableProps<InfrastructureResourceGroupVO>['components']>(() => ({
    body: {
      wrapper: function ResourceWindowTbody({ children, className, style }: {
        children?: ReactNode; className?: string; style?: CSSProperties;
      }) {
        return (
          <tbody className={className} style={style}>
            {windowSpacersRef.current.top > 0 ? (
              <tr aria-hidden="true" className="infra-window-spacer">
                <td colSpan={999} style={{ height: windowSpacersRef.current.top, padding: 0, border: 'none' }} />
              </tr>
            ) : null}
            {mapMeasureRowKey(children, declaredWidthSignature)}
            {windowSpacersRef.current.bottom > 0 ? (
              <tr aria-hidden="true" className="infra-window-spacer">
                <td colSpan={999} style={{ height: windowSpacersRef.current.bottom, padding: 0, border: 'none' }} />
              </tr>
            ) : null}
          </tbody>
        );
      },
    },
  }),
  /*
   * 依赖只留 `declaredWidthSignature`（列宽变更时才变，罕见且由用户主动触发）。
   * `windowSpacers` 已走 ref —— 它是**滚动驱动**的高频值，留在依赖里会让每次窗口滑移
   * 都重建 wrapper 身份 → antd 判定组件被替换 → tbody 重挂载 → 键盘焦点丢失
   * （连接页同款缺陷已实测修复：135 个采样点全部保持 TR）。
   */
  [declaredWidthSignature]);
  /* 二百四十四批（I3 键盘语义对位，es useRowNav/RT onGridKeydown）：↑↓/Home/End
     行焦点移动+Ctrl+C 复制焦点行（可见列裁剪，与导出同口径）。窗口化滚动跟随：
     目标行在渲染窗外时先滑窗，pendingFocus effect 在重渲后落焦。 */
  const visibleRowKeys = useMemo(() => visibleSource.map((r) => r.resourceKey), [visibleSource]);
  const pendingFocusKeyRef = useRef<string | null>(null);
  useEffect(() => {
    const key = pendingFocusKeyRef.current;
    if (key === null) return;
    const el = findRowElement(document.querySelector('.infra-resource-table'), key);
    if (el) {
      pendingFocusKeyRef.current = null;
      el.focus({ preventScroll: true });
      el.scrollIntoView({ block: 'nearest' });
    }
  }, [windowedRecords]);
  const copyRowJson = useCallback((record: InfrastructureResourceGroupVO) => {
    const head = ['resourceKey', ...searchCols];
    const payload = Object.fromEntries(head.map((col) => [col, searchGetText(record, col)]));
    void copySafeIdentifier(JSON.stringify(payload, null, 2), '行 JSON');
  }, [searchCols, searchGetText, copySafeIdentifier]);
  const navRowFocus = useCallback((
    record: InfrastructureResourceGroupVO,
    navKey: RowNavKey,
  ) => {
    const current = visibleRowKeys.indexOf(record.resourceKey);
    const target = targetRowIndex(current, visibleRowKeys.length, navKey);
    if (target === null) return;
    const targetKey = visibleRowKeys[target];
    const rowEl = findRowElement(document.querySelector('.infra-resource-table'), targetKey);
    if (rowEl) {
      rowEl.focus({ preventScroll: true });
      rowEl.scrollIntoView({ block: 'nearest' });
      return;
    }
    pendingFocusKeyRef.current = targetKey;
    const scroller = document.querySelector<HTMLElement>('.infra-resource-table .ant-table-body');
    if (!scroller) return;
    const rowH = measuredRowHeight || 65;
    scroller.scrollTop = Math.max(0, rowH * target - scroller.clientHeight / 2);

  }, [visibleRowKeys, measuredRowHeight]);
  /* 二百四十四批（E 批）：列头菜单项（列管理组）——置首/移位消费 reorderArr（prefs.order），
     冻结消费 freezeN（名称列恒冻结），隐藏复用列设置的单列负向 */
  const columnMenuItems = useCallback((colKey: string) => {
    const def = RESOURCE_DEFAULT_COLUMNS.find((c) => c.key === colKey);
    const ordered = applyColumnOrder(tablePrefs.columns, tablePrefs.order).map((c) => c.key);
    const idx = ordered.indexOf(colKey);
    const renderedIdx = visibleColumns.findIndex((c) => String(
      (c as { key?: string }).key ?? (c as { dataIndex?: string }).dataIndex ?? '',
    ) === colKey);
    const freezeCount = Math.max(tablePrefs.freezeN ?? 0, 1);
    const items: { key: string; label: string; disabled?: boolean; onClick: () => void }[] = [
      { key: 'copy-title', label: '复制列名', onClick: () => void copySafeIdentifier(def?.title ?? colKey, '列名') },
    ];
    const isVisible = renderedIdx >= 0;
    if (isVisible && !def?.fixed) {
      items.push({
        key: 'hide',
        label: '隐藏此列',
        onClick: () => toggleColumnVisibility(
          Array.from(visibleColumnKeys).filter((k) => k !== colKey),
        ),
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
  }, [tablePrefs, visibleColumns, visibleColumnKeys, moveColumnOrder, setFreezeN, toggleColumnVisibility, copySafeIdentifier]);

  /* 二百三十八批 I4：表数据导出（所见即所导——可见列 × 当前排序/筛选后的行集；
     二百四十四批·校准：单元格文本与扫描同口径走显示层文案） */
  function exportTable(fmt: 'csv' | 'json' | 'md' | 'xlsx') {
    const head = ['resourceKey', ...searchCols];
    const rows = visibleSource.map(r => head.map((col) => searchGetText(r, col)));
    const stamp = new Date().toISOString().slice(0, 10);
    if (fmt === 'csv') downloadText(`resource-locator-${stamp}.csv`, toCsv(head, rows), 'text/csv', { bom: true });
    else if (fmt === 'json') downloadText(`resource-locator-${stamp}.json`, toJson(head, rows), 'application/json');
    else if (fmt === 'md') downloadText(`resource-locator-${stamp}.md`, toMarkdown(head, rows), 'text/markdown');
    else downloadXlsx(`resource-locator-${stamp}.xlsx`, [
      { name: 'resources', head, rows },
      // 二百四十四批（H 批）：meta 页对位 es ResultTable 双页口径——文件自述来源可审计
      { name: 'meta', head: ['key', 'value'], rows: [
        ['导出时间', new Date().toISOString()],
        ['页面', '资源中心'],
        ['关键词', query.keyword ?? ''],
        ['只看命中行', searchActive && searchOnlyMatches ? '是' : '否'],
        ['行数', String(visibleSource.length)],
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
    const allLocationGroups = groupLocationsByPosition(detail.locations);
    // 1.0.19 权威定位：prod 组代表位置（「这库表在哪里」的生产答案）
    const primaryPosition = primaryPositionSummary(allLocationGroups);
    const locationsCollapsible = allLocationGroups.length > 4;
    const visibleLocationGroups: typeof allLocationGroups = locationsExpanded || !locationsCollapsible
    ? allLocationGroups : allLocationGroups.slice(0, 3);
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
        <Descriptions size="small" column={2} colon={false} className="infra-detail-kv" title="身份">
          {/* 资源名称长值占满一行（单列跨两列），其余短字段双列——与位置卡比例统一。
              值包 <code>：与抽屉头部 .infra-resource-drawer-name 同一 mono/600 口径，
              同一标识不再两套字体（.infra-detail-kv code 已有） */}
          <Descriptions.Item label="资源名称" span={2}><code>{detail.resource.resourceName}</code></Descriptions.Item>
          <Descriptions.Item label="资源类型">{resourceTypeLabel(detail.resource.resourceType)}</Descriptions.Item>
          <Descriptions.Item label="产品">{productTypeLabel(detail.resource.productType)}</Descriptions.Item>
        </Descriptions>
        {/* 2026-11-18：平铺元数据拆成语义分组——「扁平」不等于一坨没有层次的键值白板 */}
        <Descriptions size="small" column={2} colon={false} className="infra-detail-kv" title="环境与分片">
          <Descriptions.Item label="环境">{detail.resource.environments.join(' / ')}</Descriptions.Item>
          <Descriptions.Item label="分片模式">{shardPatternSummary(detail.resource.shardPatterns)}</Descriptions.Item>
        </Descriptions>
        <Descriptions size="small" column={2} colon={false} className="infra-detail-kv" title="状态与定位">
          <Descriptions.Item label="目录状态">{catalogStatusLabel(detail.resource.catalogStatus)}</Descriptions.Item>
          <Descriptions.Item label="最近发现">{formatDateTime(detail.resource.lastSeenAt)}</Descriptions.Item>
          {/* 2026-11-22 波14 W-F11 任务2：首次发现（组聚合 min）与「最近发现」相邻成对——
              两个时间回答不同问题（这资源何时第一次进目录 / 最近一轮何时确认还在）。
              RelativeTime（相对主文案 + title 绝对）；旧后端缺席=undefined、存量组无值=null
              都不渲染整行——RelativeTime 对空值会落 '-' 占位，与「缺席不渲染」契约相反，
              故条件在外层把关（formatDateTime 的 null 同判例见「最近发现」——那边是存量
              契约字段必有列，这边是新可缺省字段）。表格不加「首次发现」列：列已密，且
              排序/紧凑键/列宽偏好面都要跟着动，详情里成对呈现已够用。 */}
          {detail.resource.firstSeenAt ? (
            <Descriptions.Item label="首次发现">
              <RelativeTime value={detail.resource.firstSeenAt} />
            </Descriptions.Item>
          ) : null}
          {/* 1.0.19 权威定位（用户拍板：prd 定位唯一时优先以 prd 判断库表在哪里）；
              无 prod 位置诚实标注，绝不拿测试环境冒充 */}
          <Descriptions.Item label="主定位" span={2}>
            {primaryPosition ? (
              <Space size={6}>
                {/* 213 批审计#2：生产身份=琥珀（红线红只留给 error 语义） */}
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
              <Typography.Text type="secondary">未在生产环境发现，测试环境位置见下方各卡</Typography.Text>
            )}
          </Descriptions.Item>
        </Descriptions>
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
              <Alert
                type="error"
                showIcon
                title="该库的表清单加载失败"
                description="来源服务暂不可达或请求失败——清单缺失不代表该库没有表。"
                action={(
                  <Button
                    size="small"
                    onClick={() => void loadDatabaseTables(detail.resource.resourceName)}
                  >
                    重试
                  </Button>
                )}
              />
            ) : null}
            {!databaseTablesLoading && databaseTables && databaseTables.records.length === 0 ? (
              <EmptyState
                compact
                description="目录中暂无该库的表：来源扫描尚未覆盖到这里，或该库确实没有建表"
                hint="下一步：在来源健康确认扫描完成后回到本页重新查看"
              />
            ) : null}
            {databaseTables && databaseTables.records.length ? (
              <div className="infra-database-tables-list">
                {dedupeDatabaseTables(databaseTables.records).map((link) => (
                  <Tooltip
                    key={link.primary.resourceKey}
                    title={`${link.name}${link.siblingProducts.length
                      ? `：${[link.primary.productType, ...link.siblingProducts].map(productTypeLabel).join(' / ')} 各有一个同名组，点击打开 ${productTypeLabel(link.primary.productType)} 组`
                      : ''}`}
                  >
                    <Button
                      type="link"
                      size="small"
                      className="infra-database-table-link"
                      onClick={() => openDetail(link.primary)}
                    >
                      {link.name}{link.siblingProducts.length ? ` ×${link.siblingProducts.length + 1}` : ''}
                    </Button>
                  </Tooltip>
                ))}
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
            ) : null}
          </div>
        ) : null}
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
              合并为单标题+右对齐计数 */}
          <div className="infra-detail-section-heading">
            <span>物理成员与发现位置</span>
            <Typography.Text type="secondary">
              共 {detail.locations.length.toLocaleString()} 处
            </Typography.Text>
          </div>
          {visibleLocationGroups
            // 同构族只渲染一次（代表那张），其余环境已在头部徽标里给全
            .filter((group, index, list) => list.findIndex((candidate) => (
              locationShape(candidate) === locationShape(group)
            )) === index)
            .map((group) => {
            const location = group.representative;
            // 同构族（>1）：本卡只是该结构在多环境的一份实例——头部给出全部环境，
            // 其余格值（Region/实例/父级路径）这些随环境变化的值让位，避免把「同一张卡」
            // 按环境重复十几遍（跨环境部署时的主要噪音来源）。
            const twins = visibleShapeGroups.get(locationShape(group)) ?? [group];
            const collapsed = twins.length > 1;
            const metadataRows = detailMetadataRows(location);
            // 2026-09-01 连接健康装饰：按 registrationAlias 配对连接健康，
            // 非健康才渲染标记（健康即沉默）
            const healthDecoration = decorateLocationHealth(
              location.registrationAlias, detail.locationHealth);
            return (
              <section
                className="infra-metadata-location"
                key={`${group.environment}-${location.instanceName || location.instanceId}-${location.parentPath || ''}-${location.physicalResourceName || ''}`.replace(/-/g, '·')}
              >
                <Descriptions size="small" column={2} colon={false} className="infra-detail-kv" title="身份">
                  <Descriptions.Item label="环境">
                    <Space size={4}>
                      {/* 同构族：把该结构出现的全部环境在这里一次给全——
                          「这个表在哪些环境里有」是位置卡回答的第一个问题 */}
                      {(collapsed ? twins.map((twin) => twin.environment) : [group.environment])
                        .filter((env, index, list) => list.indexOf(env) === index)
                        .map((env) => <EnvTag key={env} environment={env} />)}
                      {collapsed ? (
                        <span className="infra-location-twin-badge" title={`该结构在 ${twins.length} 个环境里完全一致（除环境与实例坐标）`}>
                          同构 ×{twins.length}
                        </span>
                      ) : null}
                      {healthDecoration.state === 'unhealthy' ? (
                        <Tag bordered={false} className="infra-tag-danger" title={healthDecoration.reasonText ?? undefined}>连接异常</Tag>
                      ) : null}
                      {healthDecoration.state === 'unknown' ? (
                        <Tag title={healthDecoration.reasonText ?? undefined}>未验证</Tag>
                      ) : null}
                      {healthDecoration.state === 'unregistered' ? (
                        <Tag title="该位置声明的连接未在连接中心登记">未登记</Tag>
                      ) : null}
                    </Space>
                  </Descriptions.Item>
                  <Descriptions.Item label="Provider">{providerTypeLabel(location.providerType)}</Descriptions.Item>
                  {/* 同构族里 Region/实例/父级路径都随环境变化——只留代表值，
                      逐环境的那份在展开其它位置时可见 */}
                  <Descriptions.Item label={collapsed ? '代表 Region' : 'Region'}>
                    {/* 波9 B2：Region/实例/父级路径是机器坐标（与下方命名空间/Nacos 坐标同
                        性质，可复制可逐字符核对）——裸 span 升 code 等宽（.infra-detail-kv
                        code 档已在 detail-drawer.css），人类可读值保持裸文本 */}
                    <code>{displayValue(location.regionId)}</code>
                  </Descriptions.Item>
                  <Descriptions.Item label={collapsed ? '代表实例' : '实例'}>
                    <Space size={4}>
                      <code>{displayValue(location.instanceName || location.instanceId)}</code>
                      {/* 第七轮缓行项落地：坐标值一键复制——把"实例+库+表"递给 DBA 不再手选 */}
                      {/* 局部常量接住守卫值：闭包内 TS 不保留属性访问收窄（1245/1257 类） */}
                      {location.instanceName ? (
                        <Button
                          size="small" type="text" icon={<CopyOutlined />}
                          aria-label="复制实例名"
                          onClick={() => void copySafeIdentifier(location.instanceName || '', '实例名')}
                        />
                      ) : null}
                    </Space>
                  </Descriptions.Item>
                  {collapsed ? null : (
                    <Descriptions.Item label="父级路径">
                      <Space size={4}>
                        <code>{displayValue(location.parentPath)}</code>
                        {location.parentPath ? (
                          <Button
                            size="small" type="text" icon={<CopyOutlined />}
                            aria-label="复制父级路径"
                            onClick={() => void copySafeIdentifier(location.parentPath || '', '父级路径')}
                          />
                        ) : null}
                      </Space>
                    </Descriptions.Item>
                  )}
                  {/* 坐标行已由元数据段紧凑呈现（命名空间/Nacos 坐标两行），Descriptions 不再重复 */}
                  <Descriptions.Item label="最近确认"><RelativeTime value={location.lastVerifiedAt} /></Descriptions.Item>
                </Descriptions>
                {metadataRows.length ? (
                  <dl className="infrastructure-detail-list">
                    {metadataRows.map((row) => {
                      // 元数据分层：命名空间/Nacos 坐标是可逐字符核对的机器值——<code> 等宽
                      // （.infrastructure-detail-list code 已有）+ 一键复制（对齐上方实例名/父级
                      // 路径先例）；复制原始坐标值，不带合并行的全角括号注释。
                      // 波14 任务8：其余已知键按 metadataValueKind 分档着色（数字/时间/标识），
                      // 未知键 text 档裸文本——judgement 单源在 resourceLocatorView，渲染零猜测。
                      const machineCopy = row.key === 'namespace'
                        ? location.namespace || location.namespaceId || ''
                        : row.key === 'nacosCoordinate'
                          ? [location.group, location.dataId].filter(Boolean).join(',')
                          : null;
                      return (
                        <div key={row.label}>
                          <dt>{row.label}</dt>
                          <dd>
                            {machineCopy !== null ? (
                              <Space size={4}>
                                <code>{row.value}</code>
                                <Button
                                  size="small" type="text" icon={<CopyOutlined />}
                                  aria-label={`复制${row.label}`}
                                  onClick={() => void copySafeIdentifier(machineCopy, row.label)}
                                />
                              </Space>
                            ) : (
                              <span className="infra-metadata-value" data-kind={metadataValueKind(row.key)}>
                                {row.value}
                              </span>
                            )}
                          </dd>
                        </div>
                      );
                    })}
                  </dl>
                ) : null}
                {/* 1.0.19 来源配置穷举：同一物理位置被 N 个连接配置声明时全量列出（不再合并猜一个），
                    每个配置独立「查找连接」——以生产为准（prod 组排最前+徽标），无 prod 由用户自己选 */}
                {group.sources.length > 1 ? (
                  <div className="infra-location-sources">
                    <Typography.Text type="secondary" className="infra-location-sources-heading">
                      该位置被 {group.sources.length} 个连接配置声明，请选择要查看的配置：
                    </Typography.Text>
                    {group.sources.map((source) => (
                      <div className="infra-location-source-row" key={source.resourceKey || source.dataId}>
                        <Typography.Text code className="infra-location-source-dataid">
                          {source.dataId || '（坐标隐藏）'}
                        </Typography.Text>
                        {/* 213 批审计#12：DBA 转「实例+库+表+dataId」场景 dataId 一键复制 */}
                        <span className="infra-location-source-slot">
                          {source.dataId ? (
                            <Button
                              size="small" type="text" icon={<CopyOutlined />}
                              aria-label={`复制 dataId ${source.dataId}`}
                              onClick={() => void copySafeIdentifier(source.dataId || '', 'dataId')}
                            />
                          ) : null}
                        </span>
                        {/* 刀4（2026-11-20）：坐标齐全才渲染入口（W3 判例：缺字段不降级成灰项）；
                            onClick 内重算一次与 W3 行菜单同形态 */}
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
                ) : (
                  <div className="infra-location-actions">
                    <Button
                      type="link"
                      size="small"
                      onClick={() => goConnections(buildResourceToConnectionUrl(location))}
                    >
                      查找连接
                    </Button>
                  </div>
                )}
              </section>
            );
          })}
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
      <Table
        size="small"
        rowKey="sourceKey"
        components={{ header: { cell: defResizeCell } }}
        pagination={false}
        dataSource={detail.scanStates}
        /* 波9 S5#4：title 区挂「重扫此源」——不加操作列（2.0.53 抽屉 720 宽列预算
           顶格判例：固定列 150/76/90/88/150 已把「最近成功」压到自适应极限，
           再加操作列会重蹈 3px 竖排不可读）；单源时按钮即该行语义。 */
        title={() => refreshableSources.length === 1 ? (
          <span style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'baseline' }}>
            <Typography.Text strong>扫描状态</Typography.Text>
            <Popconfirm
              title="重扫此来源"
              description={`将对「${detail.scanStates[0]?.sourceDisplayName || '该来源'}」重新扫描并按最新结果对账`}
              okText="重扫"
              cancelText="取消"
              onConfirm={() => void startResourceRefresh(refreshableSources[0])}
            >
              <Button size="small" type="link">重扫此源</Button>
            </Popconfirm>
          </span>
        ) : <Typography.Text strong>扫描状态</Typography.Text>}
        columns={[
          {
            title: '配置来源',
            key: 'source',
            // R185 W-F1 刀1：来源列默认宽 150→180（用户实报「名字看不全」——来源显示名
            // 普遍 15+ 字，150 下 Tooltip 成主读取路径）；列宽交用户拖（def/idx 子表同款
            // defResizeProps 键前缀分命名空间，记忆共用 infra.locator.defColWidths.v1）。
            width: defColWidths['scan|source'] ?? 180,
            onHeaderCell: () => defResizeProps('scan|source', defColWidths['scan|source'] ?? 180),
            ellipsis: true,
            render: (_, state) => (
              // 213 批审计#6：两页唯一漏网的长文本截断无 tooltip 点——全文可达+可复制
              // R185 刀1：maxWidth 140（150 死宽时代的内距预算）改 100%——跟随列宽，
              // 拖宽后文字不再被旧预算卡住（ellipsis 交给列级 + Text 双保险不变）。
              <Tooltip title={state.sourceDisplayName || state.sourceKey}>
                <Typography.Text ellipsis style={{ maxWidth: '100%' }}>{state.sourceDisplayName || state.sourceKey}</Typography.Text>
              </Tooltip>
            ),
          },
          {
            title: '状态',
            dataIndex: 'status',
            width: defColWidths['scan|status'] ?? 76,
            onHeaderCell: () => defResizeProps('scan|status', defColWidths['scan|status'] ?? 76),
            render: (value, state) => {
              // 2026-09-01 红色语义收口：SOURCE_BUSY（来源正忙）是调度跳过不是真失败，
              // 后端落库 status=FAILED——渲染层按 errorCode 降为中性「本轮跳过」，
              // 红色只留给真异常（扫描失败/超时），否则满屏红让用户无从归因。
              const busy = state.errorCode === 'SOURCE_BUSY';
              const presentation = scanStatusPresentation(value);
              return busy
                ? <Tag title="该来源正被其他任务占用，本轮扫描跳过；最近成功时间见后列">本轮跳过</Tag>
                : <SemanticTag tone={presentation.tone === 'default' ? 'neutral' : presentation.tone as 'success' | 'warning' | 'error' | 'info'}>{presentation.label}</SemanticTag>;
            },
          },
          { title: '资源数', dataIndex: 'resourceCount', width: defColWidths['scan|count'] ?? 90,
            onHeaderCell: () => defResizeProps('scan|count', defColWidths['scan|count'] ?? 90),
            // 审计#8：同表耗时列已格式化，资源数裸值直出与全站格式脱节；214 批加列内条形
            render: (value: number | null) => scanBarCell(value, scanResourceMax,
              value === null || value === undefined ? '-' : value.toLocaleString()) },
          // 列头不再背单位；耗时值进位格式（213 批审计#11：12,340 ms→12.34 s）
          { title: '耗时', dataIndex: 'durationMillis', width: defColWidths['scan|duration'] ?? 88,
            onHeaderCell: () => defResizeProps('scan|duration', defColWidths['scan|duration'] ?? 88),
            render: (value: number | null) => scanBarCell(value, scanDurationMax, formatDuration(value)) },
          // 「最近成功」不设宽自适应吃满剩余宽度；2.0.53 抽屉 920→720 后固定列
          // 全线收窄（150/76/70/88/150），否则自适应列被压到 3px 竖排不可读（实测）
          { title: '最近成功', dataIndex: 'lastSuccessAt', render: (value: string | null) => <RelativeTime value={value} /> },
          /* 2026-11-21 波8 B3（任务3）：退避到期时间（scan_state.next_attempt_after
             透传）**并入失败原因列**——抽屉 720 宽下固定列预算已顶格（见上注释），
             独立列会把「最近成功」挤到不可读；退避本就是失败后的动作，语义同格。
             无值不显示（正常调度节奏里没有「下次预计」的概念，不造倒计时假象）；
             近端「退避中，预计 N 分钟后」/远端「下次预计 HH:mm」。 */
          {
            title: '失败原因 / 下次尝试',
            key: 'failureReason',
            width: defColWidths['scan|failure'] ?? 150,
            onHeaderCell: () => defResizeProps('scan|failure', defColWidths['scan|failure'] ?? 150),
            render: (_, state) => {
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
    const normalizedColumnKeyword = columnKeyword.trim().toLowerCase();
    const filteredColumns = normalizedColumnKeyword
      ? columns.filter((column) => (
        column.name.toLowerCase().includes(normalizedColumnKeyword)
        || (column.type || '').toLowerCase().includes(normalizedColumnKeyword)
        || (column.comment || '').toLowerCase().includes(normalizedColumnKeyword)
      ))
      : columns;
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
          <Typography.Text strong>结构变体</Typography.Text>
          <Typography.Text type="secondary">
            {structureVariantCountLabel(detail.resource)} 个变体 · {structureVariantSummary(detail.structureVariants.map((variant) => variant.structureVariantId))}
          </Typography.Text>
        </div>
        {sourceEnvironments.length > 1 ? (
          <Space size={8} wrap>
            <Typography.Text type="secondary">来源环境</Typography.Text>
            <Select
              size="small"
              style={{ minWidth: 140 }}
              value={sourceEnvironment ?? ''}
              onChange={(value) => {
                const next = value === '' ? undefined : value;
                setStructureEnvironment(next);
                if (effectiveVariantId) {
                  void loadTableMetadata(detail.resource.resourceKey, effectiveVariantId, next);
                }
              }}
              options={[
                { value: '', label: '自动（首个可达）' },
                ...sourceEnvironments.map((env) => ({ value: env, label: env })),
              ]}
              title="来源环境：该资源在多个环境都有位置时，表结构与元信息都按所选环境取真实数据（跨环境对比）"
            />
          </Space>
        ) : null}
        {variants.length ? (
          shouldShowVariantSelector(variants) ? (
            // 多变体（结构漂移）才给切换：选项语义化（成员数·环境），哈希降 tooltip；
            // 波7 K5 补齐检索与展开：popupMatchSelectWidth=false 让长选项不被
            // 触发器宽度截断，showSearch 支持按 label 检索（变体多时定位）
            // 波8 B3（任务7）：旁挂「对比变体」双选——A=当前变体（零额外请求），
            // B=对比变体（独立拉取），开启后字段结构区渲染 diffStructureColumns 差异行
            <Space size={8} wrap>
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
              <Checkbox
                checked={structureDiffOpen}
                onChange={(event) => {
                  const open = event.target.checked;
                  setStructureDiffOpen(open);
                  if (open && !diffVariantB) {
                    // 默认 B=第一个非当前变体（最常见的对比对象）
                    setDiffVariantB(
                      (variants.find((variant) => variant.structureVariantId !== effectiveVariantId)
                        || variants[0]).structureVariantId);
                  }
                }}
              >
                对比变体
              </Checkbox>
              {structureDiffOpen ? (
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
            </Space>
          ) : (
            // 单变体：选择器无语义且多余（用户批评）——一行可读文本替代
            <Typography.Text type="secondary">
              唯一结构（{variants[0].physicalResourceCount.toLocaleString()} 成员
              {(variants[0].environments || []).filter(Boolean).length
                ? ` · ${variants[0].environments.filter(Boolean).join('/')}` : ''}）
            </Typography.Text>
          )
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
                    ? `（上次统计 ${new Date(tableMetadata.statisticsUpdatedAt).toLocaleString()}）`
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
        {/* ══ 波8 B3（任务7 变体间结构 diff）：双选对比视图（A=当前变体/B=对比变体）═══
            字段级差异行（structureDiff 纯函数）：字段名增删/类型变更/可空与备注变更
            各自标注；类型值走 typeTagProps 色卡（同类型恒同色，差异一眼可辨）。
            对比开启时下方单变体字段表让位（同一屏两套字段表是信息过载）。 */}
        {structureDiffOpen && effectiveVariantId && diffVariantB ? (() => {
          const diffRows = diffStructureColumns(
            tableMetadata?.columns, compareMetadata?.columns);
          const variantIndexOf = (variantId: string) => Math.max(1,
            variants.findIndex((variant) => variant.structureVariantId === variantId) + 1);
          const diffKindPresentation = (kind: 'added' | 'removed' | 'changed' | 'same') => {
            if (kind === 'added') {
              return <SemanticTag tone="info">B 侧新增</SemanticTag>;
            }
            if (kind === 'removed') {
              return <SemanticTag tone="error">A 侧独有</SemanticTag>;
            }
            if (kind === 'changed') {
              return <SemanticTag tone="warning">有变更</SemanticTag>;
            }
            return <SemanticTag tone="neutral">一致</SemanticTag>;
          };
          return (
            <div className="infra-structure-diff">
              <div className="infra-detail-section-heading">
                <Typography.Text strong>变体对比</Typography.Text>
                <Typography.Text type="secondary">
                  A·结构 #{variantIndexOf(effectiveVariantId)} 对比 B·结构 #{variantIndexOf(diffVariantB)} · {structureDiffSummary(diffRows)}
                </Typography.Text>
              </div>
              {compareLoading ? <PanelSkeleton rows={5} ariaLabel="正在加载结构对比" /> : null}
              {compareErrorCode ? (() => {
                const presentation = errorPresentation(compareErrorCode);
                return (
                  <Alert
                    showIcon
                    type={alertType(presentation.kind)}
                    title="对比变体元信息加载失败"
                    description={presentation.message}
                    action={presentation.kind === 'forbidden' ? undefined : (
                      <Button
                        size="small"
                        disabled={sessionExpired}
                        loading={compareLoading}
                        onClick={() => {
                          if (selectedResourceKey && diffVariantB) {
                            void loadCompareMetadata(selectedResourceKey, diffVariantB);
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
                <Table
                  size="small"
                  rowKey="name"
                  components={{ header: { cell: defResizeCell } }}
                  pagination={false}
                  locale={{ emptyText: <EmptyState compact description="暂无数据" /> }}
                  dataSource={diffRows}
                  columns={[
                    {
                      // R185 W-F1 刀2：结构对比 diff 表四列固定宽照同抽屉字段表（def|*）
                      // 挂 defResizeProps 列宽拖拽+记忆（键前缀 diff| 独立命名空间）。
                      title: '字段', dataIndex: 'name',
                      width: defColWidths['diff|field'] ?? 200, ellipsis: true,
                      onHeaderCell: () => defResizeProps('diff|field', defColWidths['diff|field'] ?? 200),
                      render: (value: string) => (
                        <Typography.Text code>{value}</Typography.Text>
                      ),
                    },
                    {
                      title: `A·结构 #${variantIndexOf(effectiveVariantId)}`, dataIndex: 'typeA',
                      width: defColWidths['diff|typeA'] ?? 140, ellipsis: true,
                      onHeaderCell: () => defResizeProps('diff|typeA', defColWidths['diff|typeA'] ?? 140),
                      render: (value: string | null) => (value
                        ? <span {...typeTagProps(value)}>{value}</span>
                        : <Typography.Text type="secondary">（无此字段）</Typography.Text>),
                    },
                    {
                      title: `B·结构 #${variantIndexOf(diffVariantB)}`, dataIndex: 'typeB',
                      width: defColWidths['diff|typeB'] ?? 140, ellipsis: true,
                      onHeaderCell: () => defResizeProps('diff|typeB', defColWidths['diff|typeB'] ?? 140),
                      render: (value: string | null) => (value
                        ? <span {...typeTagProps(value)}>{value}</span>
                        : <Typography.Text type="secondary">（无此字段）</Typography.Text>),
                    },
                    {
                      key: 'kind',
                      width: defColWidths['diff|kind'] ?? 120,
                      onHeaderCell: () => defResizeProps('diff|kind', defColWidths['diff|kind'] ?? 120),
                      render: (_, row) => (
                        <Tooltip title={[
                          row.typeChanged ? '类型变更' : null,
                          row.nullableChanged ? '可空性变更' : null,
                          row.commentChanged ? `备注：${row.commentA ?? '（空）'} → ${row.commentB ?? '（空）'}` : null,
                        ].filter(Boolean).join('；') || '两变体该字段一致'}>
                          {diffKindPresentation(row.kind)}
                        </Tooltip>
                      ),
                    },
                  ]}
                />
              ) : null}
            </div>
          );
        })() : null}
        {!structureDiffOpen && columns.length ? (
          <>
            <Input.Search
              allowClear
              size="small"
              aria-label="搜索字段名/类型/备注"
              placeholder="搜索字段名/类型/备注"
              value={columnKeyword}
              onChange={(event) => setColumnKeyword(event.target.value)}
            />
            <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
              <Segmented
                size="small"
                aria-label="结构视图切换"
                value={structureView}
                onChange={(value: string | number) => setStructureView(normalizeStructureView(String(value)))}
                options={[
                  { label: '结构预览', value: 'preview' },
                  { label: '表格视图', value: 'table' },
                ]}
              />
              {/* 波14 任务3：预览视图才有 300px 内滚上限——展开钮只在该视图出现
                  （表格视图整表随抽屉滚，无展开语义）。形态沿分布抽屉判例。 */}
              {structureView === 'preview' ? (
                <Button
                  type="text"
                  size="small"
                  style={{ marginLeft: 'auto' }}
                  aria-expanded={structureExpanded}
                  title={structureExpanded ? '收起字段清单，恢复 300px 内滚' : '展开全部字段：高度不设限，列表随抽屉整体滚动'}
                  onClick={toggleStructureExpanded}
                >
                  {structureExpanded ? '收起' : '展开全部'}
                </Button>
              ) : null}
            </div>
            {structureView === 'preview' ? (
              <div
                className="infra-structure-preview"
                role="list"
                style={{ maxHeight: structureExpanded ? 'none' : undefined }}
              >
                {structurePreviewItems(filteredColumns, tableMetadata?.indexes).map((item) => (
                  <div className="infra-structure-preview-row" role="listitem" key={item.key}>
                    <div className="infra-structure-preview-line">
                      <Typography.Text code title={item.name}>{item.name}</Typography.Text>
                      {/* 2026-11-24 用户实报「类列表格式不对齐」：徽标/类型/复制钮
                          原为 inline flex + 弹性 spacer——类型起位随每行徽标宽度漂移。
                          改为固定四轨网格（名称/徽标/类型/复制），跨行同列同起位。 */}
                      <span className="infra-structure-preview-badges">
                        {item.badges.map((badge) => (
                          <Tag key={badge} bordered={false} className={badge === '主键' ? 'infra-tag-key' : 'infra-tag-neutral'}>{badge}</Tag>
                        ))}
                        {!item.nullable ? <SemanticTag tone="neutral">非空</SemanticTag> : null}
                      </span>
                      {/* 波8 B3（任务8 类型色卡，A2 移交）：类型本体走 typeTagProps 单源
                          档位（varchar/string 族蓝、数值族绿、时间族紫、布尔族橙——跨页
                          恒同色），词面原样渲染；纯函数映射不动词面。 */}
                      <Typography.Text
                        type="secondary"
                        className="infra-structure-preview-type"
                      >
                        <span {...typeTagProps(item.typeText)}>{item.typeText || '-'}</span>
                      </Typography.Text>
                      <Tooltip title="复制字段名">
                        <Button
                          size="small"
                          type="text"
                          icon={<CopyOutlined />}
                          aria-label={`复制字段名 ${item.name}`}
                          onClick={() => void copySafeIdentifier(item.name, '字段名')}
                        />
                      </Tooltip>
                    </div>
                    {item.comment ? (
                      <Typography.Text type="secondary" className="infra-structure-preview-comment">
                        {item.comment}
                      </Typography.Text>
                    ) : null}
                  </div>
                ))}
              </div>
            ) : (
            <Table
              size="small"
              rowKey="name"
              components={{ header: { cell: defResizeCell } }}
              pagination={false}
              dataSource={filteredColumns}
              onChange={(_pagination, _filters, sorter) => {
                const single = Array.isArray(sorter) ? sorter[0] : sorter;
                const order = single?.order;
                setDefSort(order ? { key: String(single.columnKey ?? ''), order } : null);
              }}
              columns={[
                {
                  title: '字段', dataIndex: 'name',
                  width: defColWidths['def|name'] ?? 200, ellipsis: true,
                  onHeaderCell: () => defResizeProps('def|name', defColWidths['def|name'] ?? 200),
                  ...defSortProps('name', '字段', 'text'),
                  sorter: (a, b) => String(a.name ?? '').localeCompare(String(b.name ?? '')),
                  // 波7 K5 分层：主键字段 strong（主色）对齐预览 infra-tag-key 强调；其余 plain
                  render: (value: string, record) => (
                    <Typography.Text
                      code
                      {...panelCellStyle(structurePrimaryKeyNames.has(record.name) ? 'strong' : 'plain')}
                    >
                      {value}
                    </Typography.Text>
                  ),
                },
                {
                  title: '类型', dataIndex: 'type',
                  width: defColWidths['def|type'] ?? 140, ellipsis: true,
                  onHeaderCell: () => defResizeProps('def|type', defColWidths['def|type'] ?? 140),
                  ...defSortProps('type', '类型', 'text'),
                  sorter: (a, b) => String(a.type ?? '').localeCompare(String(b.type ?? '')),
                  // 波7 K5 分层：类型本体 muted（次级），长度 (n) 是数值读数 numeric（主色等宽）
                  // 波8 B3（任务8 类型色卡，A2 移交）：类型本体套 typeTagProps 单源档位
                  // （类型=身份，同类型跨页恒同色）；带长度时基础类型与 (n) 分开渲染。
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
                    // React 对裸布尔渲染为空——必须显式映射文案（此前可空列恒空白）
                    title: '可空', dataIndex: 'nullable',
                    width: defColWidths['def|nullable'] ?? 60,
                    onHeaderCell: () => defResizeProps('def|nullable', defColWidths['def|nullable'] ?? 60),
                    ...defSortProps('nullable', '可空', 'text'),
                    sorter: (a, b) => Number(b.nullable ?? 0) - Number(a.nullable ?? 0),
                    render: (value: boolean | null) => {
                      // 波7 K5 分层：占位符 '-' 走 muted（panelCellTone 双判据），文案本体 plain
                      const text = value == null ? '-' : value ? '是' : '否';
                      return <Typography.Text {...panelCellStyle(panelCellTone('可空', text))}>{text}</Typography.Text>;
                    },
                },
                {
                  title: '备注', dataIndex: 'comment',
                  width: defColWidths['def|comment'] ?? 220, ellipsis: true,
                  onHeaderCell: () => defResizeProps('def|comment', defColWidths['def|comment'] ?? 220),
                  ...defSortProps('comment', '备注', 'text'),
                  sorter: (a, b) => String(a.comment ?? '').localeCompare(String(b.comment ?? '')),
                  render: (value: string | null) => {
                    const text = displayValue(value);
                    return <Typography.Text {...panelCellStyle(panelCellTone('备注', text))}>{text}</Typography.Text>;
                  },
                },
                {
                  title: '默认值', dataIndex: 'defaultValue',
                  width: defColWidths['def|defaultValue'] ?? 140, ellipsis: true,
                  onHeaderCell: () => defResizeProps('def|defaultValue', defColWidths['def|defaultValue'] ?? 140),
                  ...defSortProps('defaultValue', '默认值', 'text'),
                  // 2026-11-27 修正：此前误比 a.comment（复制粘贴缺陷），「默认值」实际按备注排。
                  sorter: (a, b) => String(a.defaultValue ?? '').localeCompare(String(b.defaultValue ?? '')),
                  render: (value: string | null) => {
                    const text = displayValue(value);
                    return <Typography.Text {...panelCellStyle(panelCellTone('默认值', text))}>{text}</Typography.Text>;
                  },
                },
                {
                  title: '操作', key: 'actions',
                  width: defColWidths['def|actions'] ?? 60,
                  onHeaderCell: () => defResizeProps('def|actions', defColWidths['def|actions'] ?? 60),
                  render: (_, column) => (
                    // 1.0.15：唯一动作直出为一键复制（单菜单项 Dropdown 要多点一次且零选择感）
                    <Tooltip title="复制字段名">
                      <Button
                        size="small"
                        type="text"
                        icon={<CopyOutlined />}
                        aria-label={`复制字段名 ${column.name}`}
                        onClick={() => void copySafeIdentifier(column.name, '字段名')}
                      />
                    </Tooltip>
                  ),
                },
              ]}
              scroll={{ y: 300 }}
            />
            )}
            {/* 字段关键词过滤到 0 条时不再渲染空容器——此前无法区分"没有匹配"与"没加载" */}
            {columns.length && !filteredColumns.length ? (
              <Typography.Text type="secondary" className="infra-structure-no-match">
                没有匹配「{columnKeyword}」的字段——清空搜索框可回到完整字段清单
              </Typography.Text>
            ) : null}
          </>
        ) : null}
        {tableMetadata?.indexes && tableMetadata.indexes.length ? (
          /* 第六十三轮：x 随列宽记忆联动（拖宽后横向滚动范围同步，不再固定 500） */
          <Table
            size="small"
            rowKey="name"
            components={{ header: { cell: defResizeCell } }}
            pagination={false}
            title={() => <Typography.Text strong>索引</Typography.Text>}
            dataSource={tableMetadata.indexes}
            columns={[
              {
                title: '名称', dataIndex: 'name',
                width: defColWidths['idx|name'] ?? 200,
                onHeaderCell: () => defResizeProps('idx|name', defColWidths['idx|name'] ?? 200),
                // 波7 K5 分层：索引名 plain（panelCellTone 兜底占位符/数值形态）
                render: (value: string | null) => (
                  <Typography.Text {...panelCellStyle(panelCellTone('名称', String(value ?? '')))}>
                    {value ?? ''}
                  </Typography.Text>
                ),
              },
              {
                title: '类型', dataIndex: 'type',
                width: defColWidths['idx|type'] ?? 80,
                onHeaderCell: () => defResizeProps('idx|type', defColWidths['idx|type'] ?? 80),
                /* 波7 K5 分层：主键索引 strong（与字段表主键/预览 infra-tag-key 同一强调语言）
                   波9 A2 三档语义收口：唯一索引用 SemanticTag info 档（唯一性是删改前必查的
                   约束事实，与主键同为一眼要抓的身份信息），普通索引 plain 不抢焦点。 */
                render: (_, record) => {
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
                title: '列', dataIndex: 'columns',
                width: defColWidths['idx|columns'] ?? undefined,
                onHeaderCell: () => defResizeProps('idx|columns'),
                /* 波9 A1：索引列名与字段名列同性质（可复制标识符）——逐个 code 等宽
                   （对齐字段表判例），逗号分隔保留；无列时如实 muted 占位。 */
                render: (_, record) => {
                  const indexColumns = record.columns || [];
                  if (!indexColumns.length) {
                    return <Typography.Text {...panelCellStyle('muted')}>-</Typography.Text>;
                  }
                  return (
                    <>
                      {indexColumns.map((column, index) => (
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
            scroll={{ x: idxScrollX }}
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
                    const blob = new Blob([tableMetadata.ddl || ''], {
                      type: 'text/plain;charset=utf-8',
                    });
                    const url = URL.createObjectURL(blob);
                    const anchor = document.createElement('a');
                    anchor.href = url;
                    anchor.download = `${detail.resource.resourceName}.sql`;
                    anchor.click();
                    URL.revokeObjectURL(url);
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
            {definitionText ? (
              <>
              <InlineSearch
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
            ) : null}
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
              onNavigate={navigatePanelTarget}
              resourceKey={detail.resource.resourceKey}
              environment={sourceEnvironment}
              active={detailTabKey === 'panels'}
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
              environment={sourceEnvironment}
              active={detailTabKey === 'panels'}
            />
          </>
        ),
      });
    }
    tabs.push({ key: 'sources', label: '扫描状态', children: scanStates });
    return tabs;
  }, [
    actionLoading, columnKeyword, compareErrorCode, compareLoading, compareMetadata, copySafeIdentifier,
    databaseTables, databaseTablesError, databaseTablesLoading,
    defColWidths, defResizeCell, defResizeProps, defSortProps, definitionErrorCode, definitionLoadedKey, definitionLoading, definitionText,
    definitionNeedle, definitionView,
    detail, detailTabKey, diffVariantB, goConnections, hasConfigPermission, idxScrollX,
    loadCompareMetadata, loadDatabaseTables, loadDetail,
    loadDefinition, loadTableMetadata,
    locationsExpanded, navigate, navigatePanelTarget, openConsole, openDetail,
    refreshAffordance.disabled, refreshAffordance.hint, refreshSingleLoading, refreshStarting,
    cancelVerify, runRefresh, runRefreshSingle, runVerify, selectVariant, selectedResourceKey, selectedVariantId,
    sessionExpired, showAllTablesOfDatabase, startResourceRefresh, structureDiffOpen, sourceEnvironment,
    structureExpanded, structureView, tableMetadata,
    toggleStructureExpanded,
    tableMetadataErrorCode, tableMetadataLoading,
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
      <header className="infra-page-heading page-masthead">
        <div className="page-masthead-main">
          <div className="page-masthead-title-row">
            <Typography.Title level={1} className="page-masthead-title">资源中心</Typography.Title>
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
          </div>
          <Typography.Text type="secondary" className="page-masthead-subtitle">
            跨来源检索库表与索引，查看实时元信息
          </Typography.Text>
          {/* 仅统计失败：给一条就地重试；若列表也失败（整段服务不可用），
              这条不再复述同一根因——横幅已经说了整件事，页头只留身份。 */}
          {catalogStatsFailed && !listError ? (
            <Button
              size="small"
              type="text"
              icon={<ReloadOutlined />}
              onClick={loadCatalogStats}
            >
              目录统计加载失败{catalogStatsErrorDetail ? `（${catalogStatsErrorDetail}）` : ''}，点击重试
            </Button>
          ) : null}
        </div>
        <div className="page-masthead-aside">
          {/* 坐标台（2026-11-13）：统计搬进读数带（.infra-readout-band），masthead 只留
              目录覆盖度微条——「大号数字」全页只有一处，页头不再和它抢量级。
              215 批（#13d）：覆盖度微条——「已扫 X/Y」进度条+五档明细 Tooltip。
              VO→视图形态适配同 emptyCatalogGuidance；不可考/零来源时函数返回
              null 整条不渲染（T8/T9：不编造进度）。键盘 Tab 可达出明细。 */}
          {coverageBadge ? (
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
        </div>
      </header>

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
        <div className="infra-readout-cell" title={readoutHints.logical ?? undefined}>
          <span className="infra-readout-value">{readoutValue(total)}</span>
          <span className="infra-readout-label">逻辑资源</span>
        </div>
        <div className="infra-readout-cell" title={readoutHints.physical ?? undefined}>
          <span className="infra-readout-value">{readoutValue(physicalTotal)}</span>
          <span className="infra-readout-label">本页物理成员</span>
        </div>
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
                <Input
                  allowClear
                  size="small"
                  aria-label="按来源名 / 环境 / 区域搜索"
                  placeholder="按来源名 / 环境 / 区域搜索"
                  value={sourceFilter}
                  onChange={(event) => { setSourceFilter(event.target.value); setSourceReveal(SOURCE_REVEAL_STEP); }}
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
                  <Button
                    type="link"
                    size="small"
                    onClick={() => setSourceReveal((prev) => prev + SOURCE_REVEAL_STEP)}
                  >
                    显示更多（还有 {sourceListForPopover.remaining} 个）
                  </Button>
                ) : null}
                {sourceListForPopover.total === 0 ? (
                  <Typography.Text type="secondary">没有匹配的来源</Typography.Text>
                ) : null}
              </div>
            )}
          >
            <div
              className="infra-readout-cell infra-readout-cell--action"
              role="button"
              tabIndex={0}
              aria-label={`共 ${sourceDescriptors.length} 个来源，点击查看各来源的资源数`}
              title="点击查看各来源的资源数，并可一键按来源筛选"
            >
              <span className="infra-readout-value">{sourceDescriptors.length.toLocaleString()}</span>
              <span className="infra-readout-label">来源</span>
            </div>
          </Popover>
        ) : (
          <div className="infra-readout-cell" title={readoutHints.source ?? '来源不可用'}>
            <span className="infra-readout-value">—</span>
            <span className="infra-readout-label">来源</span>
          </div>
        )}
        {/*
          2026-11-18：「结构漂移 N」此前是纯数字——读得到、动不了（用户想看是哪 N 个必须自己去下方筛选器里选）。
          这里把它变成可点：与摘要行的漂移 chip 同一个动作（toggle STRUCTURE_DRIFT 筛选），
          并有 aria-pressed 与选中态样式，点了再点即取消。
          用 div+role=button 而非 <button>：沿用 .infra-readout-cell 既有样式，不加一条 CSS。
        */}
        <div
          className={`infra-readout-cell infra-readout-cell--action${hasDrift && !readoutUnknown ? ' is-warn' : ''}${driftChipActive ? ' is-active' : ''}`}
          role="button"
          tabIndex={0}
          aria-pressed={driftChipActive}
          aria-label={`只看结构漂移的资源（${driftCount} 个）`}
          title={readoutUnknown ? (readoutHints.drift ?? "结构漂移不可用") : "点击只看结构漂移的资源；再点取消"}
          onClick={() => updateFilter('structureStatuses', driftChipActive ? [] : ['STRUCTURE_DRIFT'])}
          onKeyDown={(event) => {
            if (event.key === 'Enter' || event.key === ' ') {
              event.preventDefault();
              updateFilter('structureStatuses', driftChipActive ? [] : ['STRUCTURE_DRIFT']);
            }
          }}
        >
          <span className="infra-readout-value">{readoutValue(driftCount)}</span>
          <span className="infra-readout-label">结构漂移</span>
        </div>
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
                    <Input
                      allowClear
                      size="small"
                      style={{ marginBottom: 4 }}
                      placeholder="按来源名搜索"
                      value={sourceFilter}
                      onChange={(event) => { setSourceFilter(event.target.value); setSourceReveal(SOURCE_REVEAL_STEP); }}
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
                      <Button
                        type="link"
                        size="small"
                        onClick={() => setSourceReveal((prev) => prev + SOURCE_REVEAL_STEP)}
                      >
                        显示更多（还有 {sourceCountsForPicker.remaining} 个）
                      </Button>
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
      {/* 波7 K5：规模分布横条（memberHistogram）——缺席时整区隐藏而非「后端未提供」
          占位文案：读数带是常驻概览，没有全量口径的数据不占位（与契约⑧
          「没有全量就不装」同一诚实纪律；后端补字段后自动出现，前端零改动） */}
      {memberHistogramBuckets ? <MemberHistogramStrip buckets={memberHistogramBuckets} /> : null}
      {/* ══ 波8 B3（任务4/6）：目录观测读数条——多源组全量计数 / provider 维分布 /
          扫描计数对账摘要（各读数独立缺席即隐藏，契约⑧；与规模分布条同形态同位置，
          全部复用 infra-heading-coverage 轨道类 + 内联 token，零新增 CSS）══ */}
      {adoptedGroupTotal != null || providerCountRows || (sourceReconcileRows && sourceReconcileRows.length) ? (
        /* 波15 W-B4：三带 gap 归一 8px（中间带 infra-reconcile-strip 紧凑档）——同视觉族
           不该三档并存；项界靠「标签词 + 数字」自然断句，项内 gap 6 与族内 reconcile
           胶囊行同层级，16 显散（读数是常驻概览不是稀疏表） */
        <div
          className="infra-member-histogram"
          aria-label="目录观测读数"
          style={{ display: 'flex', flexWrap: 'wrap', gap: '4px 8px', padding: '2px 0 4px', fontSize: 12 }}
        >
          <Typography.Text type="secondary" style={{ alignSelf: 'center' }}>目录观测</Typography.Text>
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
            const inconsistent = sourceReconcileRows.filter((row) => row.inconsistent);
            return (
              <Tooltip
                trigger={['hover', 'focus']}
                title={inconsistent.length
                  ? inconsistent.map((row) => `${row.shortKey}（${providerTypeLabel(row.providerType)}）：扫描 ${row.scannedCount} / 目录 ${row.catalogActiveCount} / 差 ${row.delta > 0 ? `+${row.delta}` : row.delta}`).join('\n')
                  : '扫描计数与目录活跃计数逐来源对账：全部一致（差值均为 0）'}
              >
                <span
                  className="infra-member-histogram-bucket"
                  role={inconsistent.length ? 'button' : undefined}
                  tabIndex={0}
                  aria-label={inconsistent.length
                    ? `扫描对账：${inconsistent.length} 个来源不一致，${reconcileStripOpen ? '收起' : '展开'}明细`
                    : '扫描对账：全部一致'}
                  aria-expanded={inconsistent.length ? reconcileStripOpen : undefined}
                  onClick={inconsistent.length ? () => setReconcileStripOpen((current) => !current) : undefined}
                  onKeyDown={inconsistent.length ? (event) => {
                    if (event.key === 'Enter' || event.key === ' ') {
                      event.preventDefault();
                      setReconcileStripOpen((current) => !current);
                    }
                  } : undefined}
                  style={{
                    display: 'inline-flex', alignItems: 'center', gap: 6,
                    cursor: inconsistent.length ? 'pointer' : 'default',
                    background: 'transparent', border: 0, padding: 0, font: 'inherit', color: 'inherit',
                  }}
                >
                  <span style={{ color: 'var(--qh-text-secondary)' }}>扫描对账</span>
                  {inconsistent.length ? (
                    <>
                      <span style={{ fontVariantNumeric: 'tabular-nums', color: 'var(--qh-error)', fontWeight: 600 }}>
                        {inconsistent.length} 个不一致
                      </span>
                      <span style={{ fontVariantNumeric: 'tabular-nums', color: 'var(--qh-text-tertiary)' }}>
                        /{sourceReconcileRows.length} 来源
                      </span>
                      <span aria-hidden="true" style={{ color: 'var(--qh-text-tertiary)' }}>
                        {reconcileStripOpen ? '▴ 收起明细' : '▾ 展开明细'}
                      </span>
                    </>
                  ) : (
                    <span style={{ fontVariantNumeric: 'tabular-nums', color: 'var(--qh-primary)' }}>
                      {sourceReconcileRows.length} 来源全一致
                    </span>
                  )}
                </span>
              </Tooltip>
            );
          })() : null}
        </div>
      ) : null}
      {/* 对账不一致来源行（差值非零标红——任务4 的主读数；全部一致时不渲染）。
          2026-11-27 起默认收起：摘要 chip 常驻（N 个不一致），点击/Enter 展开本条明细。 */}
      {reconcileStripOpen && sourceReconcileRows && sourceReconcileRows.some((row) => row.inconsistent) ? (
        <div
          className="infra-reconcile-strip"
          aria-label="扫描与目录计数不一致的来源"
          style={{ display: 'flex', flexWrap: 'wrap', gap: '4px 8px', padding: '2px 0 4px', fontSize: 12 }}
        >
          {(reconcileExpanded
            ? sourceReconcileRows.filter((row) => row.inconsistent)
            : sourceReconcileRows.filter((row) => row.inconsistent)
              .slice(0, RECONCILE_COLLAPSED_ROWS)
          ).map((row) => (
            <Tooltip
              key={row.sourceKey}
              trigger={['hover', 'focus']}
              title={`来源 ${row.sourceKey}（${providerTypeLabel(row.providerType)} · ${row.environment}）：扫描计数 ${row.scannedCount} / 目录活跃 ${row.catalogActiveCount}${row.delta > 0 ? '（扫描见过但目录已清——stale 失活滞后）' : '（目录有扫描未上报的行——多源收养或滞后写入）'}`}
            >
              <span
                tabIndex={0}
                aria-label={`来源 ${row.shortKey} 扫描 ${row.scannedCount} 目录 ${row.catalogActiveCount} 差 ${row.delta}`}
                style={{
                  display: 'inline-flex', gap: 6, alignItems: 'center', padding: '0 6px', borderRadius: 4,
                  background: 'var(--qh-error-bg)',
                  color: 'var(--qh-error)',
                  fontVariantNumeric: 'tabular-nums',
                }}
              >
                <span>{row.shortKey}</span>
                <span>扫 {row.scannedCount.toLocaleString()}</span>
                <span>目 {row.catalogActiveCount.toLocaleString()}</span>
                <span style={{ fontWeight: 600 }}>{row.delta > 0 ? `+${row.delta}` : row.delta}</span>
              </span>
            </Tooltip>
          ))}
          {sourceReconcileRows.filter((row) => row.inconsistent).length > RECONCILE_COLLAPSED_ROWS ? (
            <Button
              type="link"
              size="small"
              aria-expanded={reconcileExpanded}
              onClick={() => setReconcileExpanded((current) => !current)}
              style={{ padding: '0 6px', height: 24, minWidth: 24 }}
            >
              {reconcileExpanded
                ? '收起明细'
                : `展开其余 ${sourceReconcileRows.filter((row) => row.inconsistent).length - RECONCILE_COLLAPSED_ROWS} 个`}
            </Button>
          ) : null}
        </div>
      ) : null}
      {/* ══ 波8 B3（任务5）：审计观测——未确认候选 + 分片模式分布条（打开过审计
          抽屉后留驻 state；未打开过=没拉过数据，如实不显示）。分布条复用
          MemberHistogramStrip 的轨道形态（infra-heading-coverage 全局类）。══ */}
      {candidatesUnconfirmed != null || shardPatternBuckets ? (
        /* 波15 W-B4：三带 gap 归一 8px——与目录观测/对账不一致带同视觉族同档（裁决见上带注释） */
        <div
          className="infra-member-histogram"
          aria-label="收养聚合观测"
          style={{ display: 'flex', flexWrap: 'wrap', gap: '4px 8px', padding: '2px 0 4px', fontSize: 12 }}
        >
          <Typography.Text type="secondary" style={{ alignSelf: 'center' }}>收养观测</Typography.Text>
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
          {(shardPatternBuckets || []).map((bucket) => (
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
            <SearchBox
              value={query.keyword || ''}
              placeholder={dynamicSearchPlaceholder}
              disabled={catalogQueryBlocked}
              onDebouncedChange={applyKeyword}
              fetchSuggestions={fetchSuggestions}
              onSelectSuggestion={(item) => applyKeyword(item.label)}
            />
              <CopyViewLinkButton />

          </div>
          {matchMode !== 'CONTAINS' && (query.keyword || '').trim() && matchDisplay ? (
            <Tag className="infra-match-mode-tag">{matchDisplay.label}匹配</Tag>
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
                        <i className={dot ? `infra-dot infra-dot-${dot}` : 'infra-dot'} aria-hidden="true" />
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
                <span className="infra-toolbar-divider" aria-hidden="true" />
        <Space size={8} className="infra-view-controls">
            <Segmented
              aria-label="表格密度"
              size="small"
              value={tablePrefs.density}
              onChange={(value) => applyTableDensity(value as Density)}
              options={DENSITIES.map((density) => ({ label: density.label, value: density.key }))}
            />
            <Popover
              trigger="click"
              placement="bottomRight"
              content={(
                <div className="connection-column-settings">
                  <Checkbox.Group
                    aria-label="表格列"
                    value={tablePrefs.columns.filter((column) => column.visible)
                      .map((column) => column.key)}
                    onChange={(values) => toggleColumnVisibility(values as string[])}
                    options={tablePrefs.columns.map((column) => ({
                      label: column.title,
                      value: column.key,
                      // 资源名称列不可隐藏：fixed sticky 依赖列存在，也是行身份的最小集。
                      disabled: column.fixed === 'left',
                    }))}
                  />
                  <Button size="small" onClick={resetTablePrefs}>
                    重置列
                  </Button>
                  {tablePrefs.widths && Object.keys(tablePrefs.widths).length ? (
                    <Button size="small" onClick={resetColumnWidths}>
                      恢复默认列宽
                    </Button>
                  ) : null}
                </div>
              )}
            >
              <Button size="small" icon={<SettingOutlined />}>列设置</Button>
            </Popover>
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
        <Space size={8}>
          {/* 常用视图（SavedView 扩 resource-locator）：保存/加载/删除当前过滤组合。
              交互范式与连接中心 ToolbarFilters 的 SavedView Dropdown 同构（IA 重排：
              应用在前、删除管理收尾、下拉页脚命名保存；删除前 Modal.confirm 确认），
              样式类 infra-saved-view-* 由 ConsoleApp 全局引入的 connections.css 提供；
              未提取共用组件的选型见 hooks/useResourceSavedViews.ts 头注释。 */}
          <Dropdown
            trigger={['click']}
            onOpenChange={(open: boolean) => {
              if (open) {
                reloadSavedViews();
              }
            }}
            menu={{
              items: [
                ...savedViews.map((view) => ({
                  key: `apply:${view.id}`,
                  label: view.name,
                })),
                ...(savedViews.length ? [{ type: 'divider' as const }] : []),
                ...(savedViews.length ? [{
                  key: 'delete-group-label',
                  type: 'group' as const,
                  label: '管理视图',
                  children: savedViews.map((view) => ({
                    key: `delete:${view.id}`,
                    label: `删除：${view.name}`,
                    // 删除前确认（连接中心同款）：误删高价值排障组合不可恢复
                    onClick: () => {
                      Modal.confirm({
                        title: '删除常用视图',
                        content: `确定删除「${view.name}」？删除后无法从界面恢复。`,
                        okText: '删除',
                        okButtonProps: { danger: true },
                        cancelText: '取消',
                        onOk: () => removeSavedView(view),
                      });
                    },
                  })),
                }] : []),
              ].filter(Boolean),
              onClick: ({ key }: { key: string }) => {
                const view = savedViews.find((item) => `apply:${item.id}` === key);
                if (view) {
                  applySavedView(view);
                }
              },
            }}
            dropdownRender={(menu) => (
              <div className="infra-saved-view-menu">
                {savedViewsLoading ? (
                  <div className="infra-saved-view-menu-loading">
                    <Spin size="small" />
                    <Typography.Text type="secondary">视图列表加载中…</Typography.Text>
                  </div>
                ) : savedViewsFailed ? (
                  <Typography.Text type="secondary" className="infra-saved-view-menu-hint">
                    视图列表加载失败（接口暂不可用）——不是没有保存过，可关闭后重开重试
                  </Typography.Text>
                ) : !savedViews.length ? (
                  <Typography.Text type="secondary" className="infra-saved-view-menu-hint">
                    还没有保存过视图：设置筛选后在下方命名保存，下次一键恢复
                  </Typography.Text>
                ) : null}
                {menu}
                <div className="infra-saved-view-menu-foot">
                  <Input
                    size="small"
                    aria-label="视图名称"
                    placeholder="视图名称"
                    value={savedViewName}
                    maxLength={128}
                    onChange={(event) => setSavedViewName(event.target.value)}
                  />
                  {/* 空名 disabled：静默 return 无回音（连接中心踩过的坑） */}
                  <Button
                    size="small"
                    type="primary"
                    loading={savingView}
                    disabled={!String(savedViewName || '').trim()}
                    onClick={confirmSaveView}
                  >
                    存为视图
                  </Button>
                </div>
              </div>
            )}
          >
            <Button size="small" aria-label="常用视图">常用视图</Button>
          </Dropdown>
          {/* 213 批审计#14：与连接中心同款 kbd 键帽——全局能力同一视觉呈现；
              二百八十三批：文案与连接中心统一为「命令面板」（2.0.53 同一动作
              同一词纪律），kbd 角标两侧同款，aria 快捷键披露不丢 */}
          <Button aria-label="命令面板（Ctrl+K）" onClick={() => setPaletteOpen(true)}>命令面板 <span className="infra-kbd-hint">Ctrl K</span></Button>
          {requeryAffordance.visible ? (
            <Button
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
            <Button icon={<ClockCircleOutlined />} title="自动刷新：按档位静默重拉当前列表">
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
            当前筛选 · {activeChips.length} 项 · {visibleSource.length}/{total} 行
          </Typography.Text>
          <Space size={[4, 4]} wrap>
            {activeChips.map((chip) => (
              // R185 W-F1 刀7：值超长（长资源名/关键词）会把回声行顶成多行瀑布——
              // Tag 挂 title 全文 + CSS 一条截断（.infra-resource-active-filters .ant-tag），
              // 悬停看全量，与全站「截断必有全文出口」同律。
              <Tag key={`${chip.group}:${chip.value}`} title={`${chip.group}：${chip.value}`}>{chip.group}：{chip.value}</Tag>
            ))}
          </Space>
          {/* 全站同一动作同一词（清除全部筛选）——此前「清除/重置筛选/清除全部筛选」三套文案，
              用户无法确认"清除"是否连关键词一起清（实际都清） */}
          <Button size="small" type="text" onClick={resetFilters}>清除全部筛选</Button>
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
        {/* 记忆性 #6：密度/列设置控件行（28px 紧凑档，复用连接中心控件行规格） */}
        {/* 二百三十八批 I3：结果内查找条（Ctrl+F 唤起；过滤模式只看命中行） */}
        {searchOpen ? (
          <TableSearchBar
            value={searchKw}
            onChange={onSearchKwChange}
            count={searchActive ? searchHitIds.size : 0}
            onlyMatches={searchOnlyMatches}
            onOnlyMatchesChange={setSearchOnlyMatches}
            capped={searchCapped}
            current={hitIdx}
            onPrev={onHitPrev}
            onNext={onHitNext}
            onClose={() => { resetSearchKw(); setSearchOpen(false); }}
          />
        ) : null}
        {/* 2.0.31 实时交互：后台刷新在途细条（首载有骨架屏不参与） */}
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
        <Table<InfrastructureResourceGroupVO>
          className={`infrastructure-table infra-resource-table connection-density-${tablePrefs.density}${records.length ? '' : ' infra-resource-table-empty'}${loading && records.length ? ' is-refetching' : ''}`}
          rowKey="resourceKey"
          columns={columnsKeyboard}
          loading={loading && !listLoadedOnce}
          // 2.0.53 第六轮：行密度对齐连接中心 small 基线——同构主列表切页行高突变
          size="small"
          /* 2.0.32 千行页虚拟滚动：1000 行/页时只渲染视口行（DOM 行数 ~30 而非 1000）；
             依赖 scroll.y（fixHeader 内滚架构本就有）。行点击/行进场动画不受影响。
             2026-09-01：0 行（空态/失败态）关闭 virtual——virtual 在 0 行时不渲染
             body 容器，scroll.y 无处生效致表体塌缩、分页器悬空（与连接中心空态
             撑满不一致，用户截图圈红） */
          // 第六十八轮·第二批：窗口化渲染——dataSource 只喂窗口切片（原生滚动
          // + 占位行撑高度），rc-virtual-list 的每滚轮全量重渲移除；scroll.y
          // 原样保留（.ant-table-body 原生内滚），拖拽/排序/行点击全不受影响。
          dataSource={windowedRecords}
          components={windowTbodyComponents}
          // 2.0.53：x 必须等于列宽总和（1580）——旧值 1180 小于列宽和，fixed:right
          // 操作列 sticky 遮住「最近发现」时间戳尾部（实测秒位不可读）
          scroll={{
            // x 必须等于列宽总和（2.0.53 纪律）——「库/Schema」是条件列，写死会在
            // 纯 ES/Kafka 目录下与实际列宽和脱节，fixed 操作列遮住「最近发现」
            x: (columns ?? []).reduce((sum, column) => sum + (Number(column.width) || 0), 0),
            y: locatorTableScrollHeight,
          }}
        /* R5 表内查找条（2026-11-19）：title 槽右端（连接中心 headerExtra 同款落位）；
           条不开时 title 不渲染，表体高度测量 effect 随 ResizeObserver 自动收敛 */
        title={findBar ? () => (
          <div style={{ display: 'flex', alignItems: 'center' }}>
            <div style={{ marginLeft: 'auto' }}>{findBar}</div>
          </div>
        ) : undefined}
        rowClassName={(record, index) => {
          const classes = ['infrastructure-table-row'];
          if (record.resourceKey === selectedResourceKey) {
            classes.push('infra-resource-row-selected');
          }
          if (record.environments && record.environments.includes('prod')) {
            classes.push('infra-resource-row-production');
          }
          // 二百四十四批：命中游标当前行（es .hit-cur 对位，行级描边）
          if (hitCurrentRow && record === hitCurrentRow) {
            classes.push('infra-hit-cur');
          }
          // R5 表内查找（2026-11-19）：命中行原地高亮。index 是窗口切片内序，
          // +renderWindow.start 还原成 visibleSource 序——与 useTableFind 的 rows 同源
          const findState = tableFind.rowState(renderWindow.start + index);
          if (findState) {
            classes.push(findState === 'hit-current' ? 'find-hit-current' : 'find-hit');
          }
          return classes.join(' ');
        }}
        /* R29（2026-11-19）：行挂 data-find-row=visibleSource 序（hitRowDataAttr 协议）——
           useTableFind 由此判定页面接入窗口化兜底（行不在 DOM 时才敢上报游标出窗）。
           ⚠工蚁中途阵亡留下双 onRow（此处 data 属性版 + 下方事件版），antd Table
           不允许同名双属性——Lead 合并为一：data 属性并入事件版开头，事件原样保留。 */
                locale={{
                  // 空态叙事唯一位：引导文案+行动按钮直接渲染在表格空态（原表外引导条与
                  // antd 默认「暂无数据」双重并存的视觉重复消除）；错误态独占文案位
                  emptyText: listError
                    // 坐标台（2026-11-13）：失败不再让表格空着——空白表体等于「这里本来就没有东西」，
                    // 而事实是「没拿到」。横幅说原因，表体说处置（与连接页同款）。
                    ? (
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
                    )
                    : (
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
                          <Button size="small" onClick={resetFilters}>清除全部筛选</Button>
                        </Space>
                      </div>
                    ),
                }}
        pagination={false}
        onChange={(_, _filters, sorter) => {
          // 二百四十四批 F：排序下推——列头排序写回 query（服务端白名单第二道防线），
          // 翻回第 1 页（跨页排序语义）。2026-11-19 R9：规则收进 applyResourceSort
          // 单口，列头键盘（columnsKeyboard 的 Enter/Space）与点击走同一条路径
          const info = Array.isArray(sorter) ? sorter[0] : sorter;
          // ?? undefined：antd SorterResult.order 类型含 null（三态清序），收窄回单口签名
          applyResourceSort(String(info?.field ?? ''), info?.order ?? undefined);
        }}
        onRow={(record, index) => ({
          /* R29：data-find-row=visibleSource 序（窗口切片内序，+start 还原）——
             useTableFind 由此判定行是否在 DOM（窗口化兜底上报的前提） */
          ...hitRowDataAttr(renderWindow.start + (index ?? 0)),
          tabIndex: 0,
          onContextMenu: (event: React.MouseEvent) => {
            // 二百三十八批 I4：行右键菜单（复制资源名/resourceKey/行 JSON/打开详情）
            event.preventDefault();
            setCtxMenu({ x: event.clientX, y: event.clientY, record });
          },
          onClick: (event) => {
            // 2.0.19：行内交互元素（复制资源名/查看定位/链接等）不冒泡开抽屉
            const target = event.target as HTMLElement;
            if (target.closest(
              'button, a, input, .ant-checkbox, .ant-table-row-expand-icon, [role="button"]',
            )) {
              return;
            }
            openDetail(record);
          },
          onKeyDown: (event) => {
            // 与 onClick 同款 target 守卫：行内可聚焦子元素（复制资源名/查看定位/
            // 结构漂移 Tag）的 Enter/Space 冒泡上来不能被劫持成开抽屉——
            // 此前按 Tab 到复制钮回车，复制没执行反而打开了详情抽屉
            if (event.target !== event.currentTarget) {
              return;
            }
            if (event.key === 'Enter' || event.key === ' ') {
              event.preventDefault();
              openDetail(record);
              return;
            }
            // 二百四十四批（键盘语义对位）：↑↓/Home/End 行导航；Ctrl+C 复制行
            if (event.key === 'ArrowDown' || event.key === 'ArrowUp'
              || event.key === 'Home' || event.key === 'End') {
              event.preventDefault();
              navRowFocus(record, event.key);
              return;
            }
            if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'c') {
              event.preventDefault();
              copyRowJson(record);
            }
          },
        })}
        />
        </div>
        {/* 2.0.19 交互：表体深滚超一屏时右下角出现"回到顶部"（antd scroll.y 内滚，锚定表区） */}
        {/* 2.0.53：虚拟模式滚动容器是 .ant-table-tbody-virtual，双选择器兜底 */}
        <BackToTop resolveScrollContainer={() => document.querySelector(
          '.infra-resource-table .ant-table-body',
        ) || document.querySelector('.infra-resource-table .ant-table-tbody-virtual')} />
        {/* Task 14：独立分页器（Task 10 根因的架构级规避，连接中心先例）——不再作为
            Table 内嵌属性，翻页/换页长只改 page 参数不动筛选；页码写回 URL 由
            pageToParams effect 唯一承担（replaceState 不产生历史条目）。 */}
        {/* 2026-11-26：分页条改用共享 ConsolePager（与连接/MCP 审计同一组件）。 */}
        <ConsolePager
          className="infra-resource-table-pager"
          total={total}
          page={query.pageNum || 1}
          pageSize={query.pageSize || DEFAULT_PAGE_SIZE}
          pageSizeOptions={[100, 200, 500, 1000]}
          summary={aggPagerText ? (
            <span className="infra-pager-agg" aria-label="列表聚合统计">{aggPagerText}</span>
          ) : null}
          showTotal={(total, range) => `${range[0]}-${range[1]} / ${total.toLocaleString()} 条${totalReliable ? '' : '（估算，可能还有更多）'}`}
          onChange={(page, nextPageSize) => {
            // 记忆性审计#5：页长改判立即落 localStorage（URL 只承载当前态）
            persistLocatorPageSize(nextPageSize);
            setQuery((current) => ({
              ...current,
              // 换页长回第 1 页（页长变大后原页码大概率越界，回首页是最不意外的选择）
              pageNum: nextPageSize !== current.pageSize ? 1 : page,
              pageSize: nextPageSize,
            }));
          }}
        />
        </>
      )}

      <Drawer
      rootClassName="infra-console-layer"
        className="infra-resource-drawer"
        width={drawerWidth ?? 'min(1080px, 100vw)'}
        title={detail ? (() => {
          const resourceLocation = resourceLocationSummary(detail.resource);
          // 标题区不再直接塞原始长名：单行截断（Tooltip 给全名）+ 副行类型/环境/分片徽章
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
              {/* 2026-11-19：上一条/下一条（同当前列表顺序）；位置与列表所见一致，不跨页 */}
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
                {/* 2026-11-20 刀7：抽屉类型徽标从固定 neutral 改分类档——与主表资源类型列
                    同一 resourceTypeTone 口径（resourceColumns 同款），同类资源跨视图恒同色 */}
                <SemanticTag tone={resourceTypeTone(detail.resource.resourceType)}>{resourceTypeLabel(detail.resource.resourceType)}</SemanticTag>
                {titleEnvBadges.map((env) => (
                  <Tag key={env} className="infra-resource-env-tag">{env}</Tag>
                ))}
                {titleShardBadge ? (
                  <Tag bordered={false} className={titleShardBadge.tone === 'warning' ? 'infra-tag-warn' : 'infra-tag-neutral'}>
                    {titleShardBadge.label}
                  </Tag>
                ) : null}
                {/* label={resourceLocation.label} 定位标签；1.0.10 起所在库可点击直达库详情。
                    键盘同权（role/tabIndex/Enter+Space）——「所在库」是进父库详情的唯一入口，
                    此前只给鼠标用（对照结构漂移 Tag 的既定范式） */}
                {resourceLocation ? (
                  resourceLocation.label === '所在库' && !/[ /]/.test(resourceLocation.value) ? (
                    <Tooltip title={`${resourceLocation.label} ${resourceLocation.value}（点击查看库详情）`}>
                      <Tag
                        className="infra-parent-db-tag infra-parent-db-link"
                        role="button"
                        tabIndex={0}
                        aria-label={`${resourceLocation.label} ${resourceLocation.value}，查看库详情`}
                        onClick={() => void openParentDatabase(resourceLocation.value)}
                        onKeyDown={(event) => {
                          if (event.key === 'Enter' || event.key === ' ') {
                            event.preventDefault();
                            void openParentDatabase(resourceLocation.value);
                          }
                        }}
                      >
                        {resourceLocation.label}
                      </Tag>
                    </Tooltip>
                  ) : (
                    <Tooltip title={`${resourceLocation.label} ${resourceLocation.value}`}>
                      <SemanticTag tone="neutral">{resourceLocation.label}</SemanticTag>
                    </Tooltip>
                  )
                ) : null}
                {/* 1.0.14「同库表」：单库归属的表一步筛出同库全部表（parentPath 精确过滤） */}
                {detail.resource.resourceType === 'TABLE'
                  && (detail.resource.parentPaths || []).length === 1 ? (
                    <Tooltip title={`筛选 ${detail.resource.parentPaths[0]} 下的全部表`}>
                      <Tag
                        className="infra-sibling-tables-tag infra-parent-db-link"
                        role="button"
                        tabIndex={0}
                        aria-label={`筛选 ${detail.resource.parentPaths[0]} 下的全部表`}
                        onClick={() => showAllTablesOfDatabase(detail.resource.parentPaths[0])}
                        onKeyDown={(event) => {
                          if (event.key === 'Enter' || event.key === ' ') {
                            event.preventDefault();
                            showAllTablesOfDatabase(detail.resource.parentPaths[0]);
                          }
                        }}
                      >
                        同库表
                      </Tag>
                    </Tooltip>
                  ) : null}
              </span>
            </div>
          );
        })() : '资源详情'}
        footer={detail ? (
          // 2.0.53 第六轮：主操作沉底 DrawerFooter（连接侧五抽屉同款语言）——
          // 此前「查找连接」挂在头部 extra，同构详情抽屉两种主操作位
          <DrawerFooter>
            <Button
              type="primary"
              icon={<DatabaseOutlined />}
              title="带当前资源的产品与环境上下文跳转连接中心"
              onClick={() => goConnections(buildResourceToConnectionUrl({
                              ...detail.resource,
                              // 携带来源元信息：连接中心渲染来源条，并可一键返回本页。
                              // from.path 带上当前完整筛选查询，返回时由挂载懒初始化原样恢复搜索状态。
                              from: {
                                path: locatorReturnPath(query),
                                label: `${detail.resource.resourceName} 资源详情`,
                              },
                            }))}
            >
              查找连接
            </Button>
            {/* W3 资源→MCP 打通入口：次级钮跳 MCP 接入页并预选 infra_resources 工具。
                波8 B3（任务9，A3 移交）：升级 buildMcpQueryUrl 统一构造器——携带
                keyword=当前资源名作预填参数（接收端落进 02 重放框，「带着结构来」），
                替代此前裸 mcp-tool 深链（跳过去还要手输关键词）。资源名缺失降级裸
                /mcp（构造器内建，无落点的预填会被接收端整段忽略，不如不带）。 */}
            <Button
              icon={<ApiOutlined />}
              title="在 MCP 接入页用 infra_resources 工具查询该资源（预填当前资源名）"
              onClick={() => navigate(buildMcpQueryUrl('infra_resources', {
                keyword: detail.resource.logicalResourceName || detail.resource.resourceName || '',
              }))}
            >
              用 MCP 查询
            </Button>
          </DrawerFooter>
        ) : undefined}
        open={drawerOpen}
        destroyOnHidden
        onClose={closeDetail}
      >
        <DrawerResizeHandle onMouseDown={startDrawerResize} onDoubleClick={resetDrawerWidth} />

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
        {!detailLoading && detail ? (
          <Tabs
            activeKey={detailTabKey}
            onChange={(key) => {
              const next = key as ResourceDetailTabKey;
              lastDetailTabKeyRef.current = next;
              setDetailTabKey(next);
            }}
            items={detailTabs}
          />
        ) : null}
      </Drawer>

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
          if (command.kind === 'rl-toggle-only-matches') {
            setSearchOnlyMatches((v) => !v);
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
          { key: 'rl-toggle-only-matches', label: searchOnlyMatches ? '显示全部行（关闭只看命中行）' : '只看命中行', kind: 'rl-toggle-only-matches' },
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
