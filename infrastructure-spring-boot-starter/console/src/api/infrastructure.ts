import axios from 'axios';
import { normalizeCatalogStats, normalizeResourceOptions } from './catalogStats';
import { useAuthStore } from '../store/auth';
import request, {
  currentNavigationSignal,
  resolveApiBaseUrl,
  LONG_TASK_CONFIG,
  LONG_TASK_TIMEOUT_MS,
} from './request';
import { isRequestCancelled } from './apiError';
import {
  dbxRequirementMessage,
  isDbxExportDeniedByIp,
  resolveDbxAuthorizationIpAllowed,
  resolveDbxErrorIpAllowed,
} from './dbxExportPolicy';
import { serializeInfrastructureQuery } from './infrastructureQuery';

/**
 * 命中字段的**严格口径**（与后端 `InfrastructureMatchRuleRegistry` 同步）。
 *
 * 为什么前端要再做一次：契约样例与规则编辑面都必须只列出「真能被检索到」的字段。
 * instanceName 曾经被当成命中字段写了一轮，而它从来不在检索投影的 search_text 里——
 * 页面承诺了一个不存在的能力。现在窄口径在上，宽口径（KNOWN，认识但不保证检索）
 * 只用于校验报错时给出可用清单。
 */
export const SEARCHABLE_KEYWORD_FIELDS = [
  'resourceName',
  'logicalResourceName',
  'parentPath',
] as const;

/** 认识的字段全集：检索口径 + 认识但不可检索的三个（用于报错清单，不用于展示/装配）。 */
export const KNOWN_KEYWORD_FIELDS = [
  ...SEARCHABLE_KEYWORD_FIELDS,
  'displayName',
  'aliasText',
  'instanceName',
  'namespaceId',
  'dataId',
] as const;

export type KeywordMode = 'contains' | 'glob' | 'regex';

export const KEYWORD_MODES = ['contains', 'glob', 'regex'] as const;

/** 模式的一句话说明：接入方第一次见这三个词，必须知道它们实际怎么作用。 */
export const KEYWORD_MODE_HINT: Record<KeywordMode, string> = {
  contains: '检索词作为子串命中，中文友好',
  glob: '检索词里的 * 与 ? 作通配符，其余字符按字面匹配',
  regex: '检索词按正则解释；坏正则会整次检索失败',
};

/** 条件可用操作（与后端 KNOWN_OPS 同步）。 */
export const CONDITION_OPS = ['in', 'eq', 'ne', 'prefix'] as const;

export interface InfrastructureConnectionQuery {
  regions?: string[];
  instances?: string[];
  namespaces?: string[];
  groups?: string[];
  categories?: string[];
  productTypes?: string[];
  environments?: string[];
  providerTypes?: string[];
  architectureTypes?: InfrastructureConnectionArchitectureType[];
  accessModes?: InfrastructureConnectionAccessMode[];
  parseStatuses?: string[];
  connectivityStatuses?: InfrastructureConnectionConnectivityStatus[];
  /** 服务端分页新契约 2.0.0：凭据状态筛选下推投影列 credential_status。 */
  credentialStatuses?: string[];
  /**
   * 健康结论筛选。「只看异常」= ['DEGRADED','BLOCKED']，下推 V8 部分索引，
   * 不再全量拉回前端过滤。未知值后端抛错而非静默丢弃——
   * 静默丢弃会让用户以为已筛选却看到全量列表，是最难排查的一类错觉。
   */
  healthStates?: InfrastructureConnectionHealthState[];
  exportFormats?: string[];
  keyword?: string;
}

export type InfrastructureConnectionArchitectureType =
  | 'DATABASE' | 'CACHE' | 'SEARCH' | 'MESSAGING' | 'VECTOR_DATABASE'
  | 'OBJECT_STORAGE' | 'DATA_PIPELINE' | 'INTEGRATION';
export type InfrastructureConnectionAccessMode =
  | 'READ_WRITE' | 'READ_ONLY' | 'QUERY_ONLY' | 'METADATA_ONLY' | 'RESTRICTED';
export type InfrastructureConnectionConnectivityStatus =
  | 'NOT_VERIFIED' | 'VERIFYING' | 'REACHABLE' | 'AUTH_FAILED'
  | 'PERMISSION_LIMITED' | 'UNREACHABLE' | 'POLICY_BLOCKED' | 'UNSUPPORTED';
/**
 * 健康结论四态，取值域与后端 V8/V5 迁移的 CHECK 约束一致。
 * 由后端 InfrastructureConnectionHealth.evaluate 在快照轮转时派生并落库，
 * 前端不再自行合成——此前 connectionsView.ts 散落 9 处判定的问题由此收口。
 */
export type InfrastructureConnectionHealthState =
  | 'HEALTHY' | 'DEGRADED' | 'BLOCKED' | 'UNKNOWN';

export interface InfrastructureConnectionVO {
  connectionId: string;
  regionId: string;
  instanceId: string;
  instanceName: string;
  namespace: string;
  group: string;
  dataId: string;
  configFormat: string;
  category: string;
  productType: string;
  displayName: string;
  endpointSummary: string | null;
  principalSummary: string | null;
  secretState: 'AVAILABLE' | 'MISSING' | 'ENCRYPTED' | 'EXTERNAL_REFERENCE' | 'UNSUPPORTED' | 'NONE';
  parseStatus: string;
  warning: string | null;
  parserType: string | null;
  observedFieldNames: string[];
  detailFields: Record<string, string>;
  allowedRevealFields: string[];
  allowedCopyFormats: string[];
  environment: string | null;
  providerType: string | null;
  nacosServerAddress: string | null;
  namespaceId: string | null;
  namespaceName: string | null;
  architectureType: InfrastructureConnectionArchitectureType | null;
  accessMode: InfrastructureConnectionAccessMode;
  connectivityStatus: InfrastructureConnectionConnectivityStatus;
  permissionProofStatus: string | null;
  platformActionProfile: string | null;
  credentialHandoffProfile: string | null;
  reasonCode: string | null;
  /** 健康结论。HEALTHY 时前端不得渲染任何状态元素——健康即沉默。 */
  healthState: InfrastructureConnectionHealthState;
  /** 机器可读原因码，健康时为 null。 */
  healthReasonCode: string | null;
  /**
   * 人话说明，直接渲染到行内。
   * null 有两种来源，前端必须区分：(a) 健康——正常态，不渲染任何东西；
   * (b) 后端文案表查不到该码——属于失效，应给出可执行兜底。
   */
  healthReasonText: string | null;
  /** 下一步动作码；'NONE' 表示无可执行动作。 */
  healthNextAction: string | null;
  /** 下一步按钮文案（≤6 字），由后端给出，前端不再自行拼。 */
  healthNextActionLabel: string | null;
  /**
   * 归属资源物化计数（快照装配随行下发）。null 是「不知道」（缺席/超阈值），
   * 0 是「确实没有」——两者渲染必须不同，前端不得把 null 兜成 0。
   */
  resourceCount: number | null;
  lastVerifiedAt: string | null;
  verificationReusableUntil: string | null;
  latencyMs: number | null;
  snapshotVersion: string | null;
  sourceUpdatedAt: string | null;
  stale: boolean;
  allowedExportFormats: string[];
  allowedActions: string[];
}

export interface InfrastructureConnectionOptionsVO {
  regions: string[];
  instances: string[];
  namespaces: string[];
  groups: string[];
  categories: string[];
  productTypes: string[];
  environments: string[];
  providerTypes: string[];
  architectureTypes: InfrastructureConnectionArchitectureType[];
  accessModes: InfrastructureConnectionAccessMode[];
  parseStatuses: string[];
  connectivityStatuses: InfrastructureConnectionConnectivityStatus[];
  exportFormats: string[];
}

export interface InfrastructureConnectionSourceStatusVO {
  sourceKey: string;
  sourceDisplayName: string;
  configured: boolean;
  available: boolean;
  stale: boolean;
  lastAttemptAt: string | null;
  lastSuccessfulAt: string | null;
  recordCount: number;
  reasonCode: string | null;
  /** Plan2-B1：健康域文案随行下发（后端 narrative 单点）；流程域码为 null，前端流程文案兜底。 */
  reasonText: string | null;
}

/**
 * 服务端分页新契约 2.0.0：投影五维 facets（Task 8 后端 GROUP BY 一次产出）。
 * 键为投影列原值（如 MYSQL/uat/SUCCESS），计数为该快照版本下的全量口径（不受当前筛选影响）。
 */
export interface ConnectionFacets {
  environments?: Record<string, number>;
  products?: Record<string, number>;
  parseStatuses?: Record<string, number>;
  credentialStatuses?: Record<string, number>;
  architectures?: Record<string, number>;
}

export interface InfrastructureConnectionListVO {
  records: InfrastructureConnectionVO[];
  /** 翻页请求可不重复下发；前端沿用首次加载的选项值域。 */
  options?: InfrastructureConnectionOptionsVO;
  warnings: string[];
  cacheExpiresAt: string;
  fromCache: boolean;
  snapshotVersion: string | null;
  lastAttemptAt: string | null;
  lastSuccessfulRefreshAt: string | null;
  sourceStatuses: InfrastructureConnectionSourceStatusVO[];
  /** 筛选命中总数（服务端 count，分页前口径）。records 为当前页，非全量。 */
  total: number;
  facets: ConnectionFacets;
  /** 2.0.32 筛选范围 KPI 聚合（分页前口径）；超阈值/降级时缺失，前端回退本页口径。 */
  scopeSummary?: {
    total: number;
    directlyUsable: number;
    notVerified: number;
    metadataOnly: number;
    production: number;
  };
}

export type InfrastructureConnectionSelectionRequest =
  | { selectionMode: 'EXPLICIT_IDS'; connectionIds: string[]; snapshotVersion: string }
  | {
      selectionMode: 'FILTER_ALL';
      filter: InfrastructureConnectionQuery;
      excludedIds: string[];
      snapshotVersion: string;
    };

export interface InfrastructureExportPreflightRequest {
  selection: InfrastructureConnectionSelectionRequest;
  templateKeys: InfrastructureTemplateKey[];
  includeCredentials: boolean;
  deduplicationMode: InfrastructureExportDeduplicationMode;
  preferredProvider?: string;
  providerSelectionMode: InfrastructureProviderSelectionMode;
}

export type InfrastructureExportDeduplicationMode =
  | 'UNIQUE_CONNECTION' | 'SOURCE_REFERENCE';

export type InfrastructureProviderSelectionMode =
  | 'PREFER_WITH_FALLBACK' | 'ONLY_PREFERRED';

export type InfrastructureExportPreflightCategory =
  | 'EXPORTABLE'
  | 'METADATA_ONLY'
  | 'PRODUCTION_READ_ONLY_CONFIRMATION_REQUIRED'
  | 'FORMAT_UNSUPPORTED'
  | 'PARSE_FAILED'
  | 'PERMISSION_DENIED'
  | 'SNAPSHOT_CHANGED';

export interface InfrastructureExportPreflightItemVO {
  connectionId: string;
  category: InfrastructureExportPreflightCategory;
  reasonCode: string | null;
  /** Plan2-B1：健康域文案随行下发（后端 narrative 单点）；流程域码为 null，前端流程文案兜底。 */
  reasonText: string | null;
  environment: string | null;
  productType: string | null;
  providerType: string | null;
  displayName: string | null;
  instanceName: string | null;
  namespace: string | null;
  sourceReferenceCount: number;
  compatibleTemplateCount: number;
  skippedTemplateCount: number;
}

export interface InfrastructureExportFormatRiskVO {
  formatKey: string;
  targetTool: string;
  riskLevel: 'SAFE_METADATA' | 'SHORT_LIVED_SECRET' | 'HIGH_RISK_ADMIN';
  containsShortLivedSecret: boolean;
}

export interface InfrastructureExportPreflightVO {
  status: 'READY' | 'SNAPSHOT_CHANGED';
  snapshotVersion: string;
  selectionDigest: string;
  items: InfrastructureExportPreflightItemVO[];
  counts: Record<InfrastructureExportPreflightCategory, number>;
  productionConfirmationRequired: boolean;
  auditReceiptId: string;
  confirmationToken: string | null;
  inputReferenceCount: number;
  candidateReferenceCount: number;
  uniqueConnectionCount: number;
  duplicateReferenceCount: number;
  providerExcludedReferenceCount: number;
  preferredProviderConnectionCount: number;
  fallbackProviderConnectionCount: number;
  preferredProvider: string | null;
  providerSelectionMode: InfrastructureProviderSelectionMode;
  formatRisks: InfrastructureExportFormatRiskVO[];
}

export interface InfrastructureExportRequest extends InfrastructureExportPreflightRequest {
  requestId: string;
  confirmationToken?: string;
}

export interface InfrastructureConnectionJobVO {
  jobId: string;
  requestId: string;
  action: string;
  status: string;
  startedAt: string;
  completedAt: string | null;
  completed: number;
  total: number;
  reasonCode: string | null;
  auditReceiptId: string;
}

export interface InfrastructureExportDownload {
  blob: Blob;
  auditReceiptId: string | null;
  filename: string;
}

export interface InfrastructureConnectionTemplatePreviewRequest {
  connectionId: string;
  snapshotVersion: string;
  templateKey: InfrastructureTemplateKey;
}

export interface InfrastructureExportTemplatePreviewVO {
  renderable: boolean;
  blockReason: string | null;
  filename: string | null;
  content: string | null;
  truncated: boolean;
}

export type InfrastructureTemplateCompatibility =
  | 'NATIVE_TEMPLATE'
  | 'VALIDATED_IMPORT'
  | 'ASSISTED_COPY'
  | 'UNSUPPORTED';

export interface InfrastructureTemplateKey {
  productType: string;
  stack: string;
  stackVersion: string;
  outputFormat: string;
  credentialMode: string;
}

export interface InfrastructureConnectionTemplateVO {
  key: InfrastructureTemplateKey;
  compatibility: InfrastructureTemplateCompatibility;
  requiresCredential: boolean;
  files: string[];
}

export interface InfrastructureSecretVO {
  value: string;
  expiresAt: string;
}

export interface InfrastructureConnectionVerificationHistoryVO {
  connectivityStatus: InfrastructureConnectionConnectivityStatus;
  reasonCode: string | null;
  verifiedAt: string;
  latencyMs: number | null;
  sourceLabel: string;
}

export interface InfrastructureVerificationHistoryResultVO {
  records: InfrastructureConnectionVerificationHistoryVO[];
  status: 'AVAILABLE' | 'NOT_CONFIGURED' | 'STORAGE_UNAVAILABLE' | 'DISABLED';
  reasonCode: string | null;
}

/**
 * Plan2-C2：facet 值域 suggest（后端 InfrastructureSuggestService）。
 * 输入中文值反查「维度 = 值」候选，支撑「+ 加条件」与命令面板「敲值不敲 key」。
 * dimension 是后端的单数维度名（environment/productType/...，14 维）。
 */
export interface InfrastructureSuggestVO {
  dimension: string;
  dimensionLabel: string;
  value: string;
  label: string;
  count: number;
  /** 该值占快照总数的占比；后端刻意不钳制（钳制是渲染层职责，clampFacetShare 接管）。 */
  share: number;
}

export function suggestConnectionFacets(q: string, limit = 8, signal?: AbortSignal) {
  return request.get<unknown, InfrastructureSuggestVO[]>(
    '/infrastructure/connections/suggest-facets',
    { params: { q, limit }, signal, suppressGlobalError: true },
  );
}

/**
 * Plan2-C3：统一搜索分组。2026-11-21 波8 R166 B4 起后端七组（CONNECTION/CONFIG/
 * RESOURCE/PLATFORM_LINK/SOURCE/MCP_TOOL/MCP_KEY）——RESOURCE 随 V19 行级判据放行，
 * SOURCE/MCP 两组走活桥且受 infra:mcp:overview 门裁剪；objectType 值域由后端按
 * 调用者权限裁剪，前端只按 PALETTE_OBJECT_TYPES 闭集渲染。
 */
export interface InfrastructureUnifiedSearchItemVO {
  objectType: string;
  objectKey: string;
  title: string;
  subtitle: string | null;
  environment: string | null;
  productType: string | null;
  healthState: string | null;
}

export interface InfrastructureUnifiedSearchGroupVO {
  objectType: string;
  label: string;
  items: InfrastructureUnifiedSearchItemVO[];
}

export function searchInfrastructure(keyword: string, limit = 8, signal?: AbortSignal) {
  return request.get<unknown, InfrastructureUnifiedSearchGroupVO[]>('/infrastructure/search', {
    params: { q: keyword, limit },
    signal,
    suppressGlobalError: true,
  });
}

/** Plan2-C3：最近使用（infra_user_recent；服务侧已排序截 RECENT_LIMIT）。 */
export interface InfrastructureUserRecentVO {
  objectType: string;
  objectKey: string;
  lastUsedAt: string;
  useCount: number;
}

export function listRecentObjects(signal?: AbortSignal) {
  return request.get<unknown, InfrastructureUserRecentVO[]>('/infrastructure/recents', {
    signal,
    suppressGlobalError: true,
  });
}

/** 火后即忘的副作用埋点：失败返回 false，调用方不处理。 */
export function recordRecentObject(objectType: string, objectKey: string) {
  return request.post<unknown, boolean>(
    `/infrastructure/recents/${encodeURIComponent(objectType)}/${encodeURIComponent(objectKey)}`,
    null,
    { suppressGlobalError: true },
  );
}

/**
 * Plan2-C4：常用视图（saved-views）。连接域不存分页与排序（codec 契约）；
 * 资源域不存分页与游标但<b>存排序</b>（资源页排序是跨页服务端语义，取舍差异见
 * 后端 InfrastructureSavedViewCodec#encodeResource 注释）。
 */
export interface InfrastructureSavedViewVO {
  id: number;
  scope: string;
  name: string;
  filterJson: string;
  /**
   * 可分享片段，按域两种形态：#/connections?environments=...&keyword=...（重复键、
   * 百分号编码）；#/resource-locator?q=...&env=prod,uat（逗号连接多值，参数名与
   * parseLocatorQuery 键约定一致）。坏行（手改库）为 null——列表侧照常渲染其余行。
   */
  urlFragment: string;
}

export function listSavedViews(scope = 'connections', signal?: AbortSignal) {
  return request.get<unknown, InfrastructureSavedViewVO[]>('/infrastructure/saved-views', {
    params: { scope },
    signal,
    suppressGlobalError: true,
  });
}

/**
 * 保存当前视图。🔴 保存端点 consumes=!application/json 且无 @RequestBody——筛选条件
 * 必须走 query string（与列表 GET 同形参数），发 JSON 会静默存下空视图（415 是故意的）。
 */
export function saveSavedView(name: string, query: InfrastructureConnectionQuery) {
  const filterQs = serializeInfrastructureQuery(query as unknown as Record<string, unknown>);
  const search = filterQs
    ? `${filterQs}&name=${encodeURIComponent(name)}`
    : `name=${encodeURIComponent(name)}`;
  return request.post<unknown, InfrastructureSavedViewVO>(
    `/infrastructure/saved-views?${search}`,
    null,
    { suppressGlobalError: true },
  );
}

/**
 * 资源定位页的保存（SavedView 扩 resource-locator）：筛选条件以 JSON body 提交——
 * 与资源列表 POST /resource-locator/search 同形（「保存我现在看的这一屏」= 把刚才
 * 那次列表请求原样再发一遍加一个名字）。🔴 与连接域相反：这里的端点 consumes=
 * application/json 且有 @RequestBody，发 query string / null body 会撞 415。
 * 分页（pageNum/pageSize/cursor）后端 codec 不编，随 body 带上无害。
 */
export function saveResourceSavedView(name: string, query: InfrastructureResourceQuery) {
  return request.post<unknown, InfrastructureSavedViewVO>(
    `/infrastructure/saved-views?name=${encodeURIComponent(name)}&scope=resource-locator`,
    query,
    { suppressGlobalError: true },
  );
}

/** 返回 false = 不存在或不属于你（后端刻意不区分，避免探测口子）。 */
export function deleteSavedView(id: number) {
  return request.delete<unknown, boolean>(`/infrastructure/saved-views/${id}`, {
    suppressGlobalError: true,
  });
}

export function listInfrastructureConnections(params: InfrastructureConnectionQuery, signal?: AbortSignal) {
  // 2026-09-04 URL 过长治理：查询走 POST body（筛选维度×值集合增长不再受 URL 长度限制）
  return request.post<unknown, InfrastructureConnectionListVO>('/infrastructure/connections', params, {
    signal,
    suppressGlobalError: true,
    readOnlyPost: true,
    ...CATALOG_READ_CONFIG,
  });
}

/**
 * 2.0.51 会话权限自省：当前用户 infra: 权限集（按钮级门禁真值源）。
 * suppressGlobalError——失败时由引导方（ConsoleApp）决定降级（fail-closed 置空）。
 */
export interface InfrastructureSessionVO {
  userId: number;
  username: string;
  permissions: string[];
}

export function fetchInfrastructureSession() {
  return request.get<unknown, InfrastructureSessionVO>('/infrastructure/session', {
    suppressGlobalError: true,
  });
}

/** 服务端分页查询：records 为当前页，total 为筛选命中总数，facets 为全量口径计数。 */
export interface InfrastructureConnectionPageQuery extends InfrastructureConnectionQuery {
  pageNum: number;
  pageSize: number;
  /** 后端白名单：name/verifiedAt/latency（未知键回退 name）。 */
  sortBy?: string;
  /** asc/desc（后端归一，非 desc 收敛 asc）。 */
  sortOrder?: 'asc' | 'desc';
  /** 2026-11-23：翻页不重复下发选项值域（服务端 options 回 null，前端沿用旧值）。 */
  includeOptions?: boolean;
}

/**
 * 服务端分页新契约（W3 Task 13）：连接中心列表按页拉取。
 * abort 由 useServerPagination 的 AbortController 接管——新请求发出前序即取消。
 */
export function fetchConnectionsPage(
  query: InfrastructureConnectionPageQuery,
  signal: AbortSignal,
) {
  // 2026-09-04 URL 过长治理：查询走 POST body；abort 语义由 axios signal 保留
  return request.post<unknown, InfrastructureConnectionListVO>('/infrastructure/connections', query, {
    signal,
    suppressGlobalError: true,
    readOnlyPost: true,
    ...CATALOG_READ_CONFIG,
  });
}

/** 实例视图一行（2026-11-25）：按产品+实例去重，records 是该实例下的配置条目。 */
export interface InfrastructureConnectionInstanceVO {
  instanceKey: string;
  instanceId?: string | null;
  productType?: string | null;
  instanceName: string;
  endpointSummary?: string | null;
  environments: string[];
  connectionCount: number;
  healthyCount: number;
  /** 来源没给 instanceId 的行单独成组并标记——绝不把互不相干的条目折进假实例。 */
  unassigned: boolean;
  records: InfrastructureConnectionVO[];
}

export interface InfrastructureConnectionInstanceListVO {
  instances: InfrastructureConnectionInstanceVO[];
  /** 分页前的实例组数（与 totalConnections 是两个粒度）。 */
  total: number;
  totalConnections: number;
  snapshotVersion?: string | null;
  fromCache: boolean;
  cacheExpiresAt?: string | null;
  warnings: string[];
  sourceStatuses: InfrastructureConnectionSourceStatusVO[];
}

export interface InfrastructureConnectionInstanceQuery {
  keyword?: string;
  productTypes?: string[];
  environments?: string[];
  pageNum?: number;
  pageSize?: number;
}

export function fetchConnectionInstances(
  query: InfrastructureConnectionInstanceQuery,
  signal: AbortSignal,
) {
  return request.get<unknown, InfrastructureConnectionInstanceListVO>(
    '/infrastructure/connections/instances',
    { params: query, signal, suppressGlobalError: true },
  );
}

export function refreshInfrastructureConnections(
  params: InfrastructureConnectionQuery,
  signal?: AbortSignal,
) {
  return request.post<unknown, InfrastructureConnectionListVO>(
    '/infrastructure/connections/refresh',
    params,
    { ...LONG_TASK_CONFIG, ...(signal ? { signal } : {}), suppressGlobalError: true },
  );
}

export function revealInfrastructureSecret(connectionId: string, field: string) {
  return request.post<unknown, InfrastructureSecretVO>(
    `/infrastructure/connections/${encodeURIComponent(connectionId)}/secret/reveal`,
    { field },
    { suppressGlobalError: true },
  );
}

export function copyInfrastructureSecret(connectionId: string, format: string) {
  return request.post<unknown, InfrastructureSecretVO>(
    `/infrastructure/connections/${encodeURIComponent(connectionId)}/secret/copy`,
    { format },
    { suppressGlobalError: true },
  );
}

export function getInfrastructureVerificationHistory(connectionId: string, signal?: AbortSignal) {
  return request.get<unknown, InfrastructureVerificationHistoryResultVO>(
    `/infrastructure/connections/${encodeURIComponent(connectionId)}/verification-history`,
    { signal, suppressGlobalError: true },
  );
}

/*
 * ══ 2026-11-22 波14 W-F10：连接的同源反查两件（P0-1 资源 / P0-2 配置）══
 *
 * <p>后端契约（InfrastructureConnectionController 同波落地）：
 * <ul>
 *   <li>GET /api/infrastructure/connections/{connectionId}/related-resources
 *       → List&lt;InfrastructureConnectionRelatedResourceVO&gt;；</li>
 *   <li>GET /api/infrastructure/connections/{connectionId}/related-configs
 *       → List&lt;InfrastructureConnectionRelatedConfigVO&gt;；</li>
 *   <li>两侧同款三态：null=反查不可得（无资源域权限/服务端 fail-closed 降级，不是
 *       「没有」）；空集=同源坐标下确实没有；连接不在当前快照 → HTTP 400
 *       「连接不存在或已过期」（按 failed 态 + 重试呈现）。</li>
 * </ul>
 *
 * <p>语义边界（后端 VO 注释同步）：同源坐标反查（source_key=dataId join），非内容级
 * 引用分析——消费端必须随数据展示这句口径，不得让用户把「坐标同源」读成「内容引用」。
 *
 * <p>suppressGlobalError：400/null 全是业务语义态，由详情抽屉内嵌面板呈现，不与全局
 * toast 双报（referencing-resources 同裁决）。
 */

/** 连接的同源资源精简行（后端 VO 对齐；无凭据字段是契约——R184 红线）。 */
export interface InfrastructureConnectionRelatedResource {
  /** 资源唯一键（资源中心检索锚的候补，展示优先 displayName）。 */
  resourceKey: string;
  /** 逻辑资源名（目录行分片归组名；未归组=null，不造默认）。 */
  logicalResourceName: string | null;
  /** 展示名（COALESCE(logical_resource_name, resource_name)；无组行=null）。 */
  displayName: string | null;
  productType: string;
  /** 命中位置的 environment 去重集合（保序）。 */
  environments: string[];
  /** 同 resourceKey 的活跃目录行数。 */
  locationCount: number;
}

/** P0-1 反查回包（2026-12-01 有界化）：total=聚合后总行数，rows≤limit，truncated=被截断。 */
export interface InfrastructureConnectionRelatedResourcesPage {
  total: number;
  truncated: boolean;
  rows: InfrastructureConnectionRelatedResource[];
}

/** P0-1：该连接同源坐标下的活跃资源行（三态语义见上方契约块）。 */
export function fetchConnectionRelatedResources(
  connectionId: string,
  options?: { signal?: AbortSignal; limit?: number },
) {
  const limit = options?.limit ?? 200;
  return request.get<unknown, InfrastructureConnectionRelatedResourcesPage | null>(
    `/infrastructure/connections/${encodeURIComponent(connectionId)}/related-resources?limit=${limit}`,
    { signal: options?.signal ?? currentNavigationSignal(), suppressGlobalError: true },
  );
}

/** 连接的同源配置坐标行（后端 VO 对齐；namespaceName/configFormat/environment 可空=没回填）。 */
export interface InfrastructureConnectionRelatedConfig {
  namespaceId: string;
  namespaceName: string | null;
  group: string;
  /** = 同源坐标 join 的 dataId 侧（连接的定义配置文件）。 */
  dataId: string;
  configFormat: string | null;
  environment: string | null;
}

/** P0-2：该连接的定义/同源配置文件坐标（三态语义见上方契约块）。 */
export function fetchConnectionRelatedConfigs(
  connectionId: string,
  options?: { signal?: AbortSignal },
) {
  return request.get<unknown, InfrastructureConnectionRelatedConfig[] | null>(
    `/infrastructure/connections/${encodeURIComponent(connectionId)}/related-configs`,
    { signal: options?.signal ?? currentNavigationSignal(), suppressGlobalError: true },
  );
}

// 与后端 RedisKeyProbeResultVO 对齐：单 key 精确探活（EXISTS/TYPE/TTL），服务端强制
// dev/qa/uat 范围；响应不携带任何 Key 列表或值内容，前端同样不得展示 Key 内容。
export type RedisKeyProbeOutcome =
  | 'FOUND' | 'NOT_FOUND' | 'AUTH_FAILED' | 'PERMISSION_LIMITED'
  | 'UNREACHABLE' | 'POLICY_BLOCKED' | 'CONNECTION_NOT_FOUND';

export interface RedisKeyProbeResult {
  connectionId: string;
  key: string;
  outcome: RedisKeyProbeOutcome;
  type: string | null;
  ttlSeconds: number | null;
  message: string | null;
  value?: string | null;
  valueTruncated?: boolean;
}

export function previewConnectionTemplate(
  connectionId: string,
  snapshotVersion: string,
  templateKey: InfrastructureTemplateKey,
  signal?: AbortSignal,
) {
  return request.post<unknown, InfrastructureExportTemplatePreviewVO>(
    `/infrastructure/connections/${encodeURIComponent(connectionId)}/template-preview`,
    { connectionId, snapshotVersion, templateKey },
    { signal, readOnlyPost: true, suppressGlobalError: true },
  );
}

export function probeRedisKey(connectionId: string, key: string, signal?: AbortSignal) {
  return request.post<unknown, RedisKeyProbeResult>(
    `/infrastructure/connections/${encodeURIComponent(connectionId)}/redis-key/probe`,
    { key },
    { signal, readOnlyPost: true, suppressGlobalError: true },
  );
}

// 导出失败并不总是以 HTTP 错误回来：GlobalExceptionHandler 把 BizException 写成
// Result.fail(400, ...)，但响应状态码仍然是 200。对着运行中的后端实测：
// 用过期快照发起导出会得到 200 + application/json +
// {"code":400,"message":"SNAPSHOT_CHANGED"}。axios 只看状态码，于是这 53 字节 JSON
// 曾被当成压缩包保存到本地，页面还弹“导出完成”。
// 因此返回给页面之前必须先确认响应体真的是压缩包。
export class InfrastructureExportError extends Error {
  readonly reason: string;

  constructor(reason: string) {
    super(reason || 'INFRASTRUCTURE_EXPORT_FAILED');
    this.name = 'InfrastructureExportError';
    this.reason = reason;
  }
}

async function infrastructureExportFailureReason(payload: unknown) {
  if (!(payload instanceof Blob)) {
    return '';
  }
  try {
    const parsed = JSON.parse(await payload.text()) as { message?: unknown };
    return typeof parsed.message === 'string' ? parsed.message : '';
  } catch {
    return '';
  }
}

export async function downloadInfrastructureExport(
  exportRequest: InfrastructureExportRequest,
  // 2026-11-23 v3.4：导出是唯一可能跑几十秒的页面请求，必须可取消。
  // 调用方传 AbortController.signal：用户点「取消」或切走页面即中断。
  signal?: AbortSignal,
): Promise<InfrastructureExportDownload> {
  const token = useAuthStore.getState().token;
  const response = await axios.post<Blob>(
    `${resolveApiBaseUrl()}/infrastructure/connections/export`,
    exportRequest,
    {
      responseType: 'blob',
      // 2026-11-23 v3.3：导出是显式长任务，60s 会静默掐断大批量导出（实测踩点）。
      // 用与 MCP 面同口径的 180s 预算；调用方信号优先，否则跟随换页中断
      // （裸 axios 不走 request 实例的拦截器，2026-11-24 实测漏挂）。
      timeout: LONG_TASK_TIMEOUT_MS,
      signal: signal ?? currentNavigationSignal(),
      headers: token ? { Authorization: `Bearer ${token}` } : undefined,
    },
  ).catch(async (error: unknown) => {
    // 取消（换页/用户）不是导出失败：原样抛，调用方按取消静默处理
    if (isRequestCancelled(error)) {
      throw error;
    }
    const payload = (error as { response?: { data?: unknown } }).response?.data;
    throw new InfrastructureExportError(
      await infrastructureExportFailureReason(payload),
    );
  });
  const contentType = String(response.headers['content-type'] || '').toLowerCase();
  if (!contentType.includes('zip')) {
    throw new InfrastructureExportError(
      await infrastructureExportFailureReason(response.data),
    );
  }
  return {
    blob: response.data,
    auditReceiptId: safeHeader(response.headers['x-infrastructure-audit-receipt']),
    filename: safeExportFilename(response.headers['content-disposition']),
  };
}

export interface DbxConfigDownload {
  blob: Blob;
  filename: string;
  exported: number;
  skipped: number;
  /** all = 含生产行（须授权）；non-production = 只含测试域（省略行数如实回传）。 */
  scope: 'all' | 'non-production';
  omittedProduction: number;
}

/** 生产导出授权状态（GET /dbx-config/authorization 的载荷）。 */
export interface DbxExportRequirements {
  enabled: boolean;
  permission: string;
  permissionGranted: boolean;
  ipAllowed: boolean;
  allowedCidrCount: number;
  requireSignature: boolean;
  trustedKeyCount: number;
  ticketTtlSeconds: number;
  allowMcpProductionExport: boolean;
}

export interface DbxExportAuthorizationStatus {
  allowed: boolean;
  ipAllowed?: boolean;
  reason?: string;
  productionExport?: DbxExportRequirements;
}

/** 生产导出被拒（403）：带原因码与逐条要求，UI 据此给出可行动下一步。 */
export class DbxExportDeniedError extends Error {
  readonly code: string;
  readonly requirements?: DbxExportRequirements;
  readonly ipAllowed?: boolean;

  constructor(message: string, code: string, requirements?: DbxExportRequirements, ipAllowed?: boolean) {
    super(message);
    this.name = 'DbxExportDeniedError';
    this.code = code;
    this.requirements = requirements;
    this.ipAllowed = ipAllowed;
  }
}

async function dbxErrorFrom(error: unknown): Promise<DbxExportDeniedError | null> {
  const response = (error as { response?: { data?: unknown } })?.response;
  if (!response) return null;
  let data: unknown = response.data;
  if (data instanceof Blob) {
    try {
      data = JSON.parse(await data.text());
    } catch {
      return null;
    }
  }
  const envelope = data as { data?: unknown; message?: unknown } | null;
  const inner = (envelope?.data ?? envelope) as
    { code?: unknown; errorCode?: unknown; message?: unknown; requirements?: unknown; ipAllowed?: unknown } | null;
  const rawCode = inner?.errorCode ?? inner?.code;
  const code = rawCode === undefined ? '' : String(rawCode);
  if (!code) return null;
  const message = typeof inner?.message === 'string' ? inner.message
    : typeof envelope?.message === 'string' ? envelope.message : 'DBX 导出被拒绝';
  const requirements = inner?.requirements as DbxExportRequirements | undefined;
  const ipAllowed = resolveDbxErrorIpAllowed(code, inner?.ipAllowed);
  return new DbxExportDeniedError(message, code, requirements, ipAllowed);
}

/** 生产导出授权状态：缺什么一眼看清（超管权限 / 网段 / 签名）。 */
export function fetchDbxExportAuthorization(
  options?: { suppressGlobalError?: boolean; signal?: AbortSignal },
): Promise<DbxExportAuthorizationStatus> {
  return request.get('/infrastructure/connections/dbx-config/authorization', {
    ...(options?.suppressGlobalError ? { suppressGlobalError: true } : {}),
    ...(options?.signal ? { signal: options.signal } : {}),
  });
}

/** OAuth 授权码（超管 + 允许网段才签发；60s 一次性）。 */
export function authorizeDbxExport(): Promise<{ code: string; expiresInSeconds: number }> {
  return request.post('/infrastructure/connections/dbx-config/authorize', {});
}

/** 授权码换导出令牌（120s 一次性，绑定用户 + IP）。 */
export function exchangeDbxExportToken(
  code: string,
  audience: 'rest' | 'mcp' = 'rest',
): Promise<{ token: string; expiresInSeconds: number; audience: string }> {
  return request.post('/infrastructure/connections/dbx-config/token', { code, audience });
}

/**
 * DBX 一键导入配置导出（2026-11-24）。
 *
 * <p>产物是 DBX 原生 {@code {format:"dbx-config", connections:[…]}} 载荷：连接中心**全量去重后**
 * 的连接，环境标签在名称里，生产连接带 read_only/is_production，文件**不含密码**。
 * 权限沿用连接列表的 view；导出的是全部连接，不是当前筛选页。
 *
 * <p>2026-11-24 起生产行需授权：带 {@code exportToken} 才导出全部；{@code scope=non-production}
 * 始终可用（只导出测试域行，省略条数在 {@code omittedProduction}）。被拒时抛
 * {@link DbxExportDeniedError}（含原因码与逐条要求）。
 */
export async function downloadDbxConfig(
  signal?: AbortSignal,
  options: { exportToken?: string; scope?: 'all' | 'non-production' } = {},
): Promise<DbxConfigDownload> {
  const token = useAuthStore.getState().token;
  const headers: Record<string, string> = {};
  if (token) headers.Authorization = `Bearer ${token}`;
  if (options.exportToken) headers['X-Infra-Export-Token'] = options.exportToken;
  try {
    const response = await axios.get<Blob>(
      `${resolveApiBaseUrl()}/infrastructure/connections/dbx-config`,
      {
        responseType: 'blob',
        timeout: LONG_TASK_TIMEOUT_MS,
        // 裸 axios：调用方信号优先，否则跟随换页中断（同 request 实例口径）
        signal: signal ?? currentNavigationSignal(),
        headers,
        params: options.scope && options.scope !== 'all' ? { scope: options.scope } : undefined,
      },
    );
    const text = await response.data.text();
    let parsed: {
      format?: unknown; connections?: unknown; skipped?: unknown;
      scope?: unknown; omittedProduction?: unknown;
    };
    try {
      parsed = JSON.parse(text) as typeof parsed;
    } catch {
      // 网关 HTML/错误页伪装 200：如实失败，不生成一个「看起来能导」的假文件
      throw new Error('DBX 配置不是合法 JSON（可能被网关拦截）');
    }
    if (parsed.format !== 'dbx-config' || !Array.isArray(parsed.connections)) {
      throw new Error('端点没有返回 dbx-config 载荷');
    }
    return {
      blob: new Blob([text], { type: 'application/json' }),
      filename: safeExportFilename(response.headers['content-disposition']) || 'dbx-connections.json',
      exported: parsed.connections.length,
      skipped: Array.isArray(parsed.skipped) ? parsed.skipped.length : 0,
      scope: parsed.scope === 'non-production' ? 'non-production' : 'all',
      omittedProduction: typeof parsed.omittedProduction === 'number' ? parsed.omittedProduction : 0,
    };
  } catch (error) {
    const denied = await dbxErrorFrom(error);
    throw denied ?? error;
  }
}

/**
 * 带 OAuth 授权的完整导出：先试全量；被要求票据时自动走 authorize → token → 重试。
 *
 * <p>为什么把三步收进一个函数：OAuth 的意义是把「授权、时效、绑定、一次性」做实，
 * 不是让用户多点两次。用户视角仍是一次点击；服务端每一步都留痕（code 60s、
 * token 120s、绑用户 + IP、单次消费）。
 *
 * <p>签名要求（SIGNATURE_REQUIRED）不自动处理——签名私钥不在浏览器里，
 * 这种情况如实抛给调用方，提示由指定服务器签署或改用「仅测试环境」导出。
 */
export async function downloadDbxConfigAuthorized(signal?: AbortSignal): Promise<DbxConfigDownload> {
  try {
    return await downloadDbxConfig(signal);
  } catch (error) {
    if (!(error instanceof DbxExportDeniedError)) throw error;
    if (error.code !== 'EXPORT_TICKET_REQUIRED' && error.code !== 'EXPORT_CODE_INVALID') {
      throw error;
    }
    // 先查「缺哪一层」：缺权限/网段外时直接给具体原因，不去空跑一次 authorize。
    const status = await fetchDbxExportAuthorization({ suppressGlobalError: true }).catch(() => null);
    if (status && !status.allowed) {
      throw new DbxExportDeniedError(
        dbxRequirementMessage(status),
        status.reason || 'DBX_EXPORT_DENIED',
        status.productionExport,
        resolveDbxAuthorizationIpAllowed(status),
      );
    }
    const { code } = await authorizeDbxExport();
    const { token } = await exchangeDbxExportToken(code);
    return downloadDbxConfig(signal, { exportToken: token });
  }
}

export { dbxRequirementMessage, isDbxExportDeniedByIp, resolveDbxAuthorizationIpAllowed };

function safeHeader(value: unknown) {
  return typeof value === 'string' && /^[A-Za-z0-9_-]{1,128}$/.test(value)
    ? value : null;
}

function safeExportFilename(contentDisposition: unknown) {
  if (typeof contentDisposition === 'string') {
    const match = /filename="?([^";]+)"?/i.exec(contentDisposition);
    const filename = match?.[1]?.trim();
    if (filename && /^[A-Za-z0-9_.-]{1,128}$/.test(filename)) {
      return filename;
    }
  }
  return 'infrastructure-connections.zip';
}

export type InfrastructureProviderType = 'ALIYUN' | 'TENCENT' | 'NACOS' | 'SELF_HOSTED';
export type InfrastructureProductType = 'MYSQL' | 'POSTGRESQL' | 'POLARDB_MYSQL'
  | 'POLARDB_POSTGRESQL' | 'RDS' | 'POLARDB' | 'KAFKA' | 'ROCKETMQ'
  | 'RABBITMQ' | 'ELASTICSEARCH' | 'REDIS' | 'MILVUS';
export type InfrastructureResourceType = 'INSTANCE' | 'DATABASE' | 'SCHEMA' | 'TABLE'
  | 'TOPIC' | 'CONSUMER_GROUP' | 'QUEUE' | 'EXCHANGE'
  | 'INDEX' | 'ALIAS' | 'DATA_STREAM' | 'COLLECTION';
export type InfrastructureShardPattern =
  | 'PHYSICAL_ONLY' | 'NUMERIC_SLOT' | 'MONTH' | 'DAY' | 'PARTITION';
export type InfrastructureStructureStatus =
  | 'CONSISTENT' | 'STRUCTURE_DRIFT' | 'UNFINGERPRINTED' | 'NOT_APPLICABLE';
export type InfrastructureConsolePageType = 'INSTANCE' | 'TOPIC' | 'CONSUMER_GROUP'
  | 'INDEX' | 'ALIAS' | 'DATA_STREAM';
export type InfrastructureCatalogOrigin = 'REAL' | 'E2E';

export interface InfrastructureResourceRefreshSourceVO {
  environment: string;
  providerType: InfrastructureProviderType;
  productType: InfrastructureProductType;
  registrationAlias: string;
  allowedResourceTypes: InfrastructureResourceType[];
}

/** 2026-09-02 来源粒度扫描覆盖度（授权筛选后的可见来源集；null=不可考不编造）。 */
export interface InfrastructureResourceScanFailureSourceVO {
  locatorConnectionId: string | null;
  status: string | null;
  errorCode: string | null;
  errorSummary: string | null;
  consecutiveFailures: number | null;
}

export interface InfrastructureResourceScanCoverageVO {
  registeredSourceCount: number;
  successCount: number;
  partialCount: number;
  failedCount: number;
  unscheduledCount: number;
  failureSources: InfrastructureResourceScanFailureSourceVO[];
}

export interface InfrastructureResourceOptionsVO {
  environments: string[];
  productTypes: InfrastructureProductType[];
  resourceTypes: InfrastructureResourceType[];
  refreshSources: InfrastructureResourceRefreshSourceVO[];
  productionAvailable: boolean;
  catalogUpdatedAt: string | null;
  catalogOrigin: InfrastructureCatalogOrigin;
  scanCoverage?: InfrastructureResourceScanCoverageVO | null;
}

export type InfrastructureMatchMode = 'CONTAINS' | 'EXACT' | 'PREFIX';

export interface InfrastructureResourceQuery {
  keyword?: string;
  matchMode?: InfrastructureMatchMode;
  /** 1.0.10：父级路径精确过滤（「库包含表」——搜某库下的全部表） */
  parentPath?: string;
  environments?: string[];
  productTypes?: InfrastructureProductType[];
  resourceTypes?: InfrastructureResourceType[];
  structureStatuses?: InfrastructureStructureStatus[];
  /**
   * 2026-11-21 波9 W-J3（列表级位置健康过滤）：按位置的连接健康态过滤资源组
   * （组内任一位置的任一 published 记录命中即入选）。值域=InfrastructureConnectionHealthState
   * 四态（后端 CHECK 同源大写；未知值服务层 400），不是资源自身的结构状态。
   * 旧后端忽略该字段时不改变结果。
   */
  locationHealth?: InfrastructureConnectionHealthState[];
  /** 多源接入：按来源过滤（SPI 契约扩展；旧后端忽略时不改变结果）。 */
  sourceIds?: string[];
  pageNum?: number;
  pageSize?: number;
  /** 二百四十四批 F：显式排序键（服务端白名单 instanceCount/lastSeenAt/displayName/memberCount；未知键忽略） */
  sortBy?: string;
  sortOrder?: 'asc' | 'desc';
  /**
   * 2.0.13 keyset 分页游标：上一页末条 display_name（仅字典序默认模式下有效——
   * 服务端 cursor 与显式排序互斥，sortBy 存在时 cursor 被忽略走 offset）。
   * 前端语义：连续向下翻页时携带（内存态），跳页/改排序/改筛选回 offset。
   */
  cursor?: string;
}

export interface InfrastructureResourceGroupVO {
  resourceKey: string;
  resourceName: string;
  logicalResourceName: string;
  productType: InfrastructureProductType;
  resourceType: InfrastructureResourceType;
  environments: string[];
  instanceCount: number;
  physicalResourceCount: number;
  structureVariantCount: number;
  structureStatus: InfrastructureStructureStatus;
  shardPatterns: InfrastructureShardPattern[];
  databaseCount: number;
  parentPaths: string[];
  catalogStatus: string;
  lastSeenAt: string | null;
  /**
   * 2026-11-22 波14 W-J4：组聚合 min 的首次发现时间（Instant 序列化 ISO 串）。
   * 旧后端缺席 = undefined；新后端存量组无值 = null——两者都如实降级（不渲染），
   * 不造默认。search 行与 detail 的 resource 组都带。
   */
  firstSeenAt?: string | null;
  /** 2026-11-22 V21 用户标注的负责人（search 列装配批量回填）；缺席 = null（未标注），展示层给 '—' 弱化占位。 */
  ownerName?: string | null;
}

export interface InfrastructureResourceLocationVO {
  resourceKey: string;
  physicalResourceName: string;
  logicalResourceName: string;
  structureVariantId: string;
  shardPattern: InfrastructureShardPattern;
  environment: string;
  /** 2026-12-08：后端按实例名/来源规则修正后的有效环境（空=沿用 environment）。 */
  effectiveEnvironment?: string | null;
  providerType: InfrastructureProviderType;
  productType: InfrastructureProductType;
  registrationAlias: string;
  regionId: string | null;
  instanceId: string | null;
  instanceName: string | null;
  parentPath: string | null;
  namespaceId: string | null;
  namespace: string | null;
  group: string | null;
  dataId: string | null;
  safeAttributes: Record<string, string>;
  lastVerifiedAt: string | null;
}

export interface InfrastructureResourceStructureVariantVO {
  structureVariantId: string;
  physicalResourceCount: number;
  environments: string[];
}

export interface InfrastructureResourceScanStateVO {
  sourceKey: string;
  sourceDisplayName: string | null;
  status: 'SUCCESS' | 'PARTIAL' | 'FAILED';
  lastAttemptAt: string | null;
  lastSuccessAt: string | null;
  durationMillis: number;
  resourceCount: number;
  errorCode: string | null;
  /** 2026-11-21 波8 B3：退避到期时间（scan_state.next_attempt_after 透传）。null=不在退避期。 */
  nextAttemptAt?: string | null;
}

export interface InfrastructureResourceActionCapabilitiesVO {
  consoleLinkAllowed: boolean;
  consoleLinkBlockReason: string | null;
  verifyAllowed: boolean;
  verifyBlockReason: string | null;
  /** 1.0.6 定义区能力位：TOPIC_CONFIG / INDEX_MAPPING / null（1.0.6 以下版本不下发，可选） */
  definitionKind?: string | null;
  /** 2026-09-04 元信息面板能力位：ResourceDetailPanelProvider 注册表静态判定（旧版本不下发，可选） */
  panelSupported?: boolean;
}

/** 2026-09-04 资源元信息面板（每产品 provider 结构化 sections，前端通用渲染器消费）。 */
export interface InfrastructureResourcePanelVO {
  panelKind: string;
  generatedAtEpochMs: number;
  ttlSeconds: number;
  sections: InfrastructureResourcePanelSectionVO[];
}

export type InfrastructureResourcePanelSectionType = 'KV_TABLE' | 'CHILD_TABLE' | 'METRICS';
export type InfrastructureResourcePanelEntryState = 'OK' | 'WARN' | 'ERROR' | 'NEUTRAL';

export interface InfrastructureResourcePanelSectionVO {
  key: string;
  title: string;
  type: InfrastructureResourcePanelSectionType;
  entries?: { label: string; value: string; hint: string | null; state: InfrastructureResourcePanelEntryState }[] | null;
  metrics?: { label: string; value: string; unit: string | null; hint: string | null; state: InfrastructureResourcePanelEntryState }[] | null;
  columns?: string[] | null;
  rows?: string[][] | null;
  note?: string | null;
}

/** 2026-09-01 位置级连接健康（服务端 join 下发，前端无 join 键）。 */
export interface InfrastructureResourceLocationHealthVO {
  registrationAlias: string;
  healthState: 'HEALTHY' | 'DEGRADED' | 'BLOCKED' | 'UNKNOWN';
  healthReasonText: string | null;
  healthNextActionLabel: string | null;
}

/**
 * 波10 R184：资源→连接反查行（后端 join PUBLISHED 快照 source_key，零新表）。
 * 无凭据字段（MCP 面序列化安全）；id=连接中心主键（前端跳转键）。
 */
export interface InfrastructureRelatedConnectionVO {
  id: string;
  name: string;
  provider: string;
}

export interface InfrastructureResourceDetailVO {
  resource: InfrastructureResourceGroupVO;
  structureVariants: InfrastructureResourceStructureVariantVO[];
  locations: InfrastructureResourceLocationVO[];
  scanStates: InfrastructureResourceScanStateVO[];
  capabilities?: InfrastructureResourceActionCapabilitiesVO | null;
  locationHealth?: InfrastructureResourceLocationHealthVO[] | null;
  /** 两态语义（V14 resourceCount 同款契约）：null=反查不可得（不渲染连接区）；空数组=查过了、确实没有连接引用该资源。 */
  relatedConnections?: InfrastructureRelatedConnectionVO[] | null;
  /** 2026-11-22 V21 用户标注：资源负责人（缺席 = null 未标注，不造默认）。 */
  ownerName?: string | null;
  /** 2026-11-22 V21 用户标注：备注（缺席 = null，语义同 ownerName）。 */
  note?: string | null;
}

export interface InfrastructureTableColumnVO {
  name: string;
  type: string;
  length: number | null;
  precision: number | null;
  scale: number | null;
  nullable: boolean;
  defaultValue: string | null;
  primaryKeyPosition: number | null;
  generated: boolean;
  autoIncrement: boolean;
  comment: string | null;
}

export interface InfrastructureTableIndexVO {
  name: string;
  primary: boolean;
  unique: boolean;
  columns: string[];
  prefixLengths: Array<number | null>;
}

export interface InfrastructureTableMetadataVO {
  physicalResourceName: string;
  environment: string;
  providerType: InfrastructureProviderType;
  instanceId: string | null;
  instanceName: string | null;
  parentPath: string;
  inspectedAt: string;
  tableComment: string | null;
  columns: InfrastructureTableColumnVO[];
  indexes: InfrastructureTableIndexVO[];
  /** 1.0.5：完整 DDL（在线拉取；失败为 null——前端显示诚实留白而非隐藏区块） */
  ddl?: string | null;
  /** 1.0.5：PG 附加定义段（触发器/规则/RLS） */
  ddlSections?: { name: string; text: string }[] | null;
  /** 1.0.5：DDL 超 512KB 被截断 */
  ddlTruncated?: boolean;
  /**
   * 2026-11-23 v3.3：数据量**估算**（不是 COUNT(*)）。
   * MySQL = information_schema.TABLE_ROWS；PG = pg_class.reltuples。
   * null/undefined = 统计不可得（权限不足/视图/未 ANALYZE），**不是 0**。
   */
  estimatedRows?: number | null;
  /** 估算口径（如 information_schema.tables.TABLE_ROWS）；null 时无估算。 */
  estimatedRowsSource?: string | null;
  /** PG：上次 ANALYZE/VACUUM 时间。 */
  statisticsUpdatedAt?: string | null;
  /** 可选存储容量估算（字节，部分数据库元信息提供）。 */
  dataSizeBytes?: number | null;
  indexSizeBytes?: number | null;
}

/** 2026-12-08：多环境表结构差异对比 VO（GET /resource-locator/{key}/table-schema-diff）。 */
export interface InfrastructureTableSchemaDiffVO {
  resourceKey?: string;
  leftEnvironment?: string | null;
  rightEnvironment?: string | null;
  leftVariantId?: string | null;
  rightVariantId?: string | null;
  left?: InfrastructureTableMetadataVO | null;
  right?: InfrastructureTableMetadataVO | null;
  leftMetadata?: InfrastructureTableMetadataVO | null;
  rightMetadata?: InfrastructureTableMetadataVO | null;
}

/** 1.0.5：资源定义文本（KAFKA TOPIC 配置 / ES INDEX mapping）。 */
export interface InfrastructureResourceDefinitionVO {
  definitionText: string;
}

export interface InfrastructureResourceVerifyRequest {
  resourceKey: string;
  scope: 'RESOURCE_ONLY' | 'ALL_LOCATIONS';
}

export interface InfrastructureResourceVerifyVO {
  resourceKey: string;
  status: string;
  successCount: number;
  failedCount: number;
  timeoutCount: number;
  errorCode: string | null;
  verifiedAt: string | null;
}

export interface InfrastructureResourceRefreshRequest {
  environment: string;
  providerType: InfrastructureProviderType;
  productType: InfrastructureProductType;
  registrationAlias: string;
  requestedResourceTypes: InfrastructureResourceType[];
}

/*
 * 波9 删除僵尸 refreshInfrastructureResources/refreshAllInfrastructureResources 两函数
 * 与 InfrastructureResourceRefreshVO（全仓零调用方；R53 立法「单源/全局刷新同走 WS 异步
 * 单通道，同步助手连 import 都不许回来」——留下无人 import 的封装=再开第二条刷新语义
 * 的后门）。InfrastructureResourceRefreshRequest 保留：WS 单源重扫载荷（波9 S5#4）
 * 仍以它的定位四元组为契约。
 */

export interface InfrastructureConsoleLinkRequest {
  resourceKey: string;
  pageType: InfrastructureConsolePageType;
}

export interface InfrastructureConsoleLinkVO {
  url: string;
}

/**
 * 交互首屏读预算（2026-11-26）：健康态实测 133–300ms（最坏单次 2.13s，见审计 §6）。
 * 共享 PG 被挤住时服务端要等满 5s statement_timeout 才失败、控制台 4 个读并发
 * 7.3s 才出错误条——用户看到的是「转圈 7 秒」。2.6s 上限把这段时间换成
 * 「可点重试的诚实失败」；写请求/显式长任务仍走 15s/180s 两档，不受影响。
 */
export const CATALOG_READ_TIMEOUT_MS = 2600;
const CATALOG_READ_CONFIG = { timeout: CATALOG_READ_TIMEOUT_MS } as const;

export async function getInfrastructureResourceOptions(signal?: AbortSignal): Promise<InfrastructureResourceOptionsVO> {
  return normalizeResourceOptions(await request.get<unknown, Partial<InfrastructureResourceOptionsVO> | null | undefined>(
    '/infrastructure/resource-locator/options',
    { signal, suppressGlobalError: true, ...CATALOG_READ_CONFIG },
  ));
}

export function searchInfrastructureResources(params: InfrastructureResourceQuery, signal?: AbortSignal) {
  // 2026-09-04 URL 过长治理：查询走 POST body（POST 双轨端点，语义与 GET 一致）
  return request.post<unknown, { total: number; totalReliable?: boolean; records: InfrastructureResourceGroupVO[] }>(
    '/infrastructure/resource-locator/search',
    params,
    { signal, suppressGlobalError: true, readOnlyPost: true, ...CATALOG_READ_CONFIG },
  );
}

// 与后端 InfrastructureResourceSuggestVO 对齐：搜索框建议项，
// memberCount 是该逻辑资源下的物理成员数，下拉选项中以 ×N 展示
export interface ResourceSuggestItem {
  resourceName: string;
  resourceType: string;
  memberCount: number;
}

/** 扫描对账归因四态（与后端 InfrastructureCatalogStatsVO.SourceReconcile 同源）。 */
export type SourceReconcileStatus = 'MATCHED' | 'PARTIAL_CAPPED' | 'GRACE_RETAINED' | 'DRIFT';

// 与后端 InfrastructureCatalogStatsVO 对齐：目录全局统计，驱动 Hero 空态的实时数字
export interface CatalogStats {
  logicalCount: number;
  physicalCount: number;
  typeCounts: Array<{ resourceType: string; logicalCount: number; physicalCount?: number }>;
  structureCounts: Array<{ structureStatus: string; logicalCount: number }>;
  productTypeCounts: Array<{ productType: string; logicalCount: number }>;
  /** 第四十九轮健康热力格：产品×结构状态交叉计数（旧后端兼容：可能缺省）。 */
  productStructureCounts?: Array<{ productType: string; structureStatus: string; logicalCount: number }>;
  /** 多源接入：已合并来源与各源逻辑计数（旧后端/单源可缺省，不渲染多源入口）。 */
  sourceCounts?: Array<{ sourceId: string; sourceLabel: string; logicalCount: number }>;
  /* 2026-11-21 波7 K5（资源聚合识别）：下面两维由后端 catalog-stats 扩展下发，
     **旧后端缺席 = undefined**（前端按契约⑧先例诚实降级，绝不拿当前页冒充全量）；
     environmentCounts 的 null 是后端显式声明「该维聚合失败」——与缺省同走降级，
     但语义不同（拿到过响应 vs 从未提供），类型上分开表达。 */
  /** 环境维全量计数（驱动环境列漏斗的全量口径；null=该维聚合失败）。 */
  environmentCounts?: Array<{ value: string; count: number }> | null;
  /** 逻辑资源成员规模直方图（桶序 1 / 2-4 / 5-16 / 17-64 / 65-256 / 257+）。 */
  memberHistogram?: Array<{ label: string; groupCount: number; memberSum: number }>;
  /* 2026-11-21 波8 B3（三读扩维）：provider 维计数 / 多源组全量计数 / 扫描计数
     对账。缺席(undefined)与聚合失败(null)同 environmentCounts 语义分开；
     2026-12-08 增量补齐 scanStatus/errorCode/graceRetainedCount/reconcileStatus/sourceLabel
     （全部可缺省兼容旧后端），仅 DRIFT 标红，PARTIAL_CAPPED 与 GRACE_RETAINED 属预期行为。 */
  /** 来源 provider 维全量计数（null=该维聚合失败）。 */
  providerCounts?: Array<{ providerType: string; count: number }> | null;
  /** 多源组全量计数（HAVING 计数不取明细；null=聚合失败）。 */
  adoptedGroupTotal?: number | null;
  /** 扫描计数一致性对账（per-source 对账行；null=对账失败）。 */
  sourceReconcile?: Array<{
    sourceKey: string;
    sourceLabel?: string | null;
    providerType: string | null;
    environment: string | null;
    scannedCount: number;
    catalogActiveCount: number;
    delta: number;
    scanStatus?: string | null;
    errorCode?: string | null;
    graceRetainedCount?: number;
    reconcileStatus?: SourceReconcileStatus | string | null;
  }> | null;
}

// 建议与统计都只是页面增强：调用方自行 catch 降级，不打全局错误提示。
// signal 透传给 axios：SearchBox 的建议请求（buildSuggestionFetcher）连续输入时取消前序。
// 2026-11-22 suggest 结构化收窄：可选 filters 把当前列表过滤态（environments/productTypes）
// 带给建议请求——建议与所见列表同构；两维全空时不追加参数（与旧请求逐字一致，向后兼容）。
export function suggestResources(
  keyword: string,
  limit = 8,
  signal?: AbortSignal,
  filters?: { environments?: string[]; productTypes?: string[] },
) {
  const params: Record<string, unknown> = { keyword, limit };
  if (filters?.environments?.length) params.environments = filters.environments;
  if (filters?.productTypes?.length) params.productTypes = filters.productTypes;
  return request.get<unknown, ResourceSuggestItem[]>(
    '/infrastructure/resource-locator/suggest',
    { params, signal, suppressGlobalError: true },
  );
}

/**
 * 共享 SearchBox 的建议适配层（Task 14）：limit 钉 8（后端 MAX_SUGGEST_LIMIT=20 内的
 * 安全载荷），abort signal 由组件内的 buildSuggestionFetcher 接管。
 * filters 由资源页调用点注入（当前过滤态）；其它消费方不传 = 行为与旧版零差异。
 */
export function fetchResourceSuggestions(
  keyword: string,
  signal: AbortSignal,
  filters?: { environments?: string[]; productTypes?: string[] },
) {
  return suggestResources(keyword, 8, signal, filters);
}

/* ══ 2026-11-22 V21：资源 owner/备注标注（GET/PUT note）══ */

export interface InfrastructureResourceNoteVO {
  resourceKey: string;
  ownerName: string | null;
  note: string | null;
  updatedBy: string | null;
  updatedAt: string | null;
}

/** 读单条标注（view 权；未标注资源返回全 null 字段——「没标注」是合法态，不是 404）。 */
export function getInfrastructureResourceNote(resourceKey: string) {
  return request.get<unknown, InfrastructureResourceNoteVO>(
    `/infrastructure/resource-locator/note`,
    { params: { resourceKey }, suppressGlobalError: true },
  );
}

/**
 * 保存标注（PUT upsert 整行覆盖；owner/note 传 null = 清空）。
 * 写权在后端（view + config 双权）；resourceKey 由 URL 指定，操作人由服务端从
 * 安全上下文取——请求体只有内容两个字段。
 */
export function saveInfrastructureResourceNote(
  resourceKey: string,
  ownerName: string | null,
  note: string | null,
) {
  return request.put<unknown, InfrastructureResourceNoteVO>(
    `/infrastructure/resource-locator/note`,
    { ownerName, note },
    { params: { resourceKey }, suppressGlobalError: true },
  );
}

export { normalizeCatalogStats } from './catalogStats';

export async function getCatalogStats(signal?: AbortSignal): Promise<CatalogStats> {
  return normalizeCatalogStats(await request.get<unknown, Partial<CatalogStats> | null | undefined>(
    '/infrastructure/resource-locator/catalog-stats',
    { signal, suppressGlobalError: true, ...CATALOG_READ_CONFIG },
  ));
}

/* ══ 2026-11-21 波7 K5：资源聚合识别三件套的两个独立端点 ══
   后端由 K4 子波3 实现；前端按「缺席诚实降级」先行消费（沿列漏斗契约⑧判例：
   旧后端 404/字段缺省 → 调用方 catch 后渲染空态文案，不冒充数据）。
   suppressGlobalError: 页面增强数据，失败不打全局横幅。 */

// 实例×资源类型交叉计数（热力矩阵）：cells 是稀疏三元组，前端 pivot 成行/列矩阵
export interface InstanceTypeMatrixVO {
  cells: Array<{ instanceId: string; instanceName: string; resourceType: string; count: number }>;
  instanceCount: number;
  typeCount: number;
  generatedAtEpochMs: number;
}

export function getInstanceTypeMatrix(signal?: AbortSignal) {
  return request.get<unknown, InstanceTypeMatrixVO>(
    '/infrastructure/resource-locator/instance-type-matrix',
    { signal, suppressGlobalError: true },
  );
}

// 跨源收养审计：同逻辑键被多来源声明的组（跨源）+ 源已失联但资源仍活跃的嫌疑（孤儿）
export interface AdoptionAuditVO {
  adoptedGroups: Array<{
    logicalKey: string;
    displayName: string;
    sources: Array<{
      sourceKey: string;
      providerType: string;
      environment: string;
      memberCount: number;
      lastSeenAtEpochMs: number;
    }>;
  }>;
  orphanSuspects: Array<{
    sourceKey: string;
    providerType: string;
    /** 扫描状态（SUCCESS/PARTIAL/FAILED）；从未扫描为 null。 */
    scanStatus: string | null;
    activeResources: number;
    lastScanAtEpochMs: number | null;
  }>;
  /** 后端为保护载荷设的上限截断（true 时尾部必须标注「已截断」，不得装全量）。 */
  truncated: boolean;
  /**
   * 2026-11-22 翻页补缺：还有下一页时的下一页起点（=本页 offset+200）——
   * 「加载更多」把它原样回传 offset 参数取下一页（keyset nextCursor 判例的
   * offset 同构）。null/缺省=翻完或旧后端无翻页（truncated 静态标注兜底）。
   */
  nextOffset?: number | null;
  generatedAtEpochMs: number;
  /* 2026-11-21 波8 B3（聚合准确度观测）：未确认候选数 + 分片模式分布。
     null=该观测聚合失败（诚实降级不显示）；0=确实没有。 */
  candidatesUnconfirmed?: number | null;
  shardPatternCounts?: Array<{ shardPattern: string; groupCount: number }> | null;
}

/** 首屏不传 offset（后端默认 0）；续页传上一响应的 nextOffset 原值。 */
export function getAdoptionAudit(offset?: number, signal?: AbortSignal) {
  return request.get<unknown, AdoptionAuditVO>(
    '/infrastructure/resource-locator/adoption-audit',
    { params: offset === undefined ? undefined : { offset }, signal, suppressGlobalError: true },
  );
}

/**
 * 多源 SPI：来源声明（匹配关键字字段/模式、查询规则、优先级、字段映射）。
 * `contract` 是去掉数据的声明原文，供接入方复制为适配器起点。
 * 单源后端没有该端点，调用方静默降级为仅计数的来源筛选。
 */
export interface ResourceSourceDescriptor {
  sourceId: string;
  sourceLabel: string;
  priority: number;
  itemCount: number;
  keywordFields: string[];
  keywordMode: 'contains' | 'glob' | 'regex';
  rules: Array<{ field: string; op: string; value?: string | number | string[] }>;
  contract: string;
  /** 扫描状态（SUCCESS / PARTIAL / FAILED）；来源从未扫描时为 null/缺省。 */
  scanStatus?: string | null;
  /** 最近一次成功扫描时间（ISO 本地时间串，展示用）。 */
  lastSuccessAt?: string | null;
  /**
   * 2026-11-21 波9 W-J2：退避到期时间（ISO-8601，scan_state.next_attempt_after）。
   * null=不在退避期（正常调度节奏没有「下次预计」，不造倒计时假象）。
   */
  nextAttemptAt?: string | null;
  /**
   * 2026-11-22 波14 W-J4：最近一次扫描**尝试**时间（ISO-8601）——失败轮也有
   * 尝试时间，与 lastSuccessAt 分工。null=未扫描（不造默认）。
   */
  lastAttemptAt?: string | null;
  /** 2026-11-22 波14 W-J4：最近一轮扫描耗时毫秒。null=未记录（未扫描/存量行无值）。 */
  durationMillis?: number | null;
  /**
   * 2026-11-22 波14 W-J4：最近一轮扫描上报的资源数。与 itemCount 当前同源但
   * 语义各自声明（后者是「目录条目数」展示口径）。null=未记录，不造 0 假象。
   */
  resourceCount?: number | null;
  /**
   * 2026-11-28：连续失败次数（来源扫描侧真实计数）。生产实测有连续失败 4288 次的
   * 连接仍在被反复调度——只看「失败」二字分不出偶发与长期无人干预。
   */
  consecutiveFailures?: number | null;
  /**
   * 该来源是否**自定义了**匹配规则（yml `source-match-rules` 里有这一项）。
   * false = 展示的是内置默认值，页面上不得把它标成「已配置」。
   */
  ruleDeclared?: boolean;
  /** 该来源是否参与检索（yml `enabled`）。false = 规则声明了但不生效。 */
  matchEnabled?: boolean;
  /** 可复制的 yml 键（不含取值），例：`infrastructure.resource-catalog.source-match-rules.<key>`。 */
  matchRuleKey?: string | null;
  /** 匹配规则的 yml 片段——生效值的转录，可直接粘贴。 */
  matchRuleYaml?: string | null;
  /*
   * 2026-11-27：「接入链路」监控页需要按 产品+环境(+实例) 把连接行与来源扫描状态对上。
   * 扫描错误码与三段坐标此前只在响应体里、类型未声明（页面拿不到）。补成可选字段，
   * 缺省一律按「未知」处理，不编造。
   */
  errorCode?: string | null;
  environment?: string | null;
  productType?: string | null;
  instanceName?: string | null;
  /**
   * 2026-11-28：本来源登记的实例名集合（source registry 行的 instanceName）。
   * sourceLabel 第三段是**注册别名**（tencent-qa），与连接 instanceName
   * （qa2-config-nacos）不同源——「接入链路」页必须用它做匹配，否则可达连接被误报
   * 「未匹配来源」（生产实测 171 条全部误报）。
   */
  instanceNames?: string[] | null;
}

export async function getLocatorSources(): Promise<ResourceSourceDescriptor[]> {
  return (await getLocatorSourcesWithPolicy()).sources;
}

/** 一次请求同时取来源列表与刷新策略（监控页要解释「数据为何没自动更新」）。 */
export async function getLocatorSourcesWithPolicy(signal?: AbortSignal): Promise<{
  sources: ResourceSourceDescriptor[]; refreshPolicy: LocatorRefreshPolicy;
}> {
  const payload = await request.get<unknown, {
    sources?: ResourceSourceDescriptor[]; refreshPolicy?: LocatorRefreshPolicy;
  }>(
    '/infrastructure/resource-locator/sources',
    { signal, suppressGlobalError: true, ...CATALOG_READ_CONFIG },
  );
  return {
    sources: Array.isArray(payload?.sources) ? payload.sources : [],
    refreshPolicy: payload?.refreshPolicy ?? { known: false },
  };
}

/** 刷新策略快照（2026-11-28）：解释「数据为什么没有自动更新」——自动重扫是否开启、
 *  生产深扫白名单等。unknown（单源部署/旧 starter）时 known=false，不臆测。 */
export interface LocatorRefreshPolicy {
  known: boolean;
  staleRefreshEnabled?: boolean;
  staleRefreshOlderThanSeconds?: number;
  staleRefreshFixedDelayMillis?: number;
  productionObservationEnabled?: boolean;
  productionObservationProducts?: string[];
  catalogEnabled?: boolean;
  hint?: string;
}

export function getInfrastructureResourceDetail(resourceKey: string, signal?: AbortSignal) {
  return request.get<unknown, InfrastructureResourceDetailVO>(
    `/infrastructure/resource-locator/${encodeURIComponent(resourceKey)}`,
    { signal, suppressGlobalError: true },
  );
}

/** 2026-11-27：可选 environment——族内多环境时按环境取（跨环境对比用）；
 *  空 = 服务端自动 fail-over（原行为）。
 *  2026-11-27：可选 signal——关抽屉/换资源即中止（该端点真实读中间件，白跑一次就是
 *  对源的压力；默认挂当前导航信号，换页也会断）。 */
export function getInfrastructureTableMetadata(
  resourceKey: string,
  structureVariantId: string,
  environment?: string,
  options?: { signal?: AbortSignal },
) {
  return request.get<unknown, InfrastructureTableMetadataVO>(
    `/infrastructure/resource-locator/${encodeURIComponent(resourceKey)}/table-metadata`,
    {
      params: environment
        ? { structureVariantId, environment }
        : { structureVariantId },
      signal: options?.signal ?? currentNavigationSignal(),
      suppressGlobalError: true,
    },
  );
}

/**
 * 2026-12-08：跨环境/跨变体表结构对比端点（GET /infrastructure/resource-locator/{key}/table-schema-diff）。
 * 逐字段显式映射可选查询参数（对齐 apiParamMappingContracts 守卫），默认挂 currentNavigationSignal。
 */
export function fetchTableSchemaDiff(
  resourceKey: string,
  params: {
    leftEnvironment?: string;
    rightEnvironment?: string;
    leftVariantId?: string;
    rightVariantId?: string;
    signal?: AbortSignal;
  } = {},
) {
  const query: Record<string, string> = {};
  if (params.leftEnvironment) query.leftEnvironment = params.leftEnvironment;
  if (params.rightEnvironment) query.rightEnvironment = params.rightEnvironment;
  if (params.leftVariantId) query.leftVariantId = params.leftVariantId;
  if (params.rightVariantId) query.rightVariantId = params.rightVariantId;
  return request.get<unknown, InfrastructureTableSchemaDiffVO>(
    `/infrastructure/resource-locator/${encodeURIComponent(resourceKey)}/table-schema-diff`,
    {
      params: query,
      signal: params.signal ?? currentNavigationSignal(),
      suppressGlobalError: true,
    },
  );
}

/** 2026-11-25：收可选 signal——verify 会对资源所在全部授权位置逐个发起只读探针，
 *  ALL_LOCATIONS 下慢位置可达数十秒；用户要求「页面请求都能取消」，调用方拿它断连。 */
export function verifyInfrastructureResource(
  params: InfrastructureResourceVerifyRequest,
  options?: { signal?: AbortSignal },
) {
  return request.post<unknown, InfrastructureResourceVerifyVO>(
    '/infrastructure/resource-locator/verify', params,
    { ...LONG_TASK_CONFIG, readOnlyPost: true, suppressGlobalError: true, ...(options?.signal ? { signal: options.signal } : {}) },
  );
}

export function getInfrastructureTopicConfig(resourceKey: string, options?: { signal?: AbortSignal }) {
  return request.get<unknown, InfrastructureResourceDefinitionVO>(
    `/infrastructure/resource-locator/${encodeURIComponent(resourceKey)}/topic-config`,
    { signal: options?.signal ?? currentNavigationSignal(), suppressGlobalError: true },
  );
}

export function getInfrastructureIndexMapping(resourceKey: string, options?: { signal?: AbortSignal }) {
  return request.get<unknown, InfrastructureResourceDefinitionVO>(
    `/infrastructure/resource-locator/${encodeURIComponent(resourceKey)}/index-mapping`,
    { signal: options?.signal ?? currentNavigationSignal(), suppressGlobalError: true },
  );
}

/** 2026-09-01：KAFKA 消费组详情（state/成员/lag 只读快照 KV 文本）。 */
/** 2026-09-01 单资源刷新：定向重扫该资源所属来源，只 reconcile 该资源一行。
 *  同步返回终态 status（SUCCESS/PARTIAL）。 */
export function refreshInfrastructureResourceSingle(
  resourceKey: string,
  options?: { signal?: AbortSignal },
) {
  return request.post<unknown, string>(
    `/infrastructure/resource-locator/${encodeURIComponent(resourceKey)}/refresh-single`,
    null,
    { ...LONG_TASK_CONFIG, suppressGlobalError: true, ...(options?.signal ? { signal: options.signal } : {}) },
  );
}

/**
 * 2026-11-25（2.0.161）：陈旧来源定向刷新。
 *
 * <p>只重扫**元数据过窗口 / 从未成功**的测试域来源，最旧优先限量——不是全量重扫，
 * 也不是逐条盲刷；退避中的失败源由服务端跳过。生产来源永不被触发
 * （MCP/REST 两层都只接受 dev/qa/uat）。</p>
 */
export interface InfrastructureStaleRefreshResult {
  windowSeconds: number;
  environments: string[];
  dryRun: boolean;
  candidates: number;
  selected: number;
  truncated: boolean;
  refreshed: number;
  partial: number;
  failed: number;
  skippedFresh: number;
  skippedBackoff: number;
  rows: Array<{
    sourceKey: string;
    environment: string | null;
    productType: string | null;
    ageSeconds: number | null;
    neverScanned: boolean;
    outcome: string;
  }>;
}

export function refreshStaleSources(
  params: { olderThanSeconds?: number; maxSources?: number; signal?: AbortSignal } = {},
) {
  return request.post<unknown, InfrastructureStaleRefreshResult>(
    '/infrastructure/resource-locator/refresh-stale',
    {
      olderThanSeconds: params.olderThanSeconds ?? 1800,
      maxSources: params.maxSources ?? 5,
    },
    { ...LONG_TASK_CONFIG, suppressGlobalError: true, ...(params.signal ? { signal: params.signal } : {}) },
  );
}

/**
 * 运行期「下线打标」（2026-11-28）：enabled=false → 该来源立即退出检索；
 * 只改当前进程内存，重启回 yml（响应 persisted=false + hint 说明）。
 */
export function setSourceMatchEnabled(sourceId: string, enabled: boolean) {
  return request.post<unknown, {
    sourceKey: string;
    matchEnabled?: boolean;
    supported?: boolean;
    declaredInYaml?: boolean;
    persisted?: boolean;
    hint?: string;
  }>(
    `/infrastructure/resource-locator/sources/${encodeURIComponent(sourceId)}/match-enabled`,
    { enabled },
    { suppressGlobalError: true },
  );
}

export function getInfrastructureConsumerGroupDetail(resourceKey: string, options?: { signal?: AbortSignal }) {
  return request.get<unknown, InfrastructureResourceDefinitionVO>(
    `/infrastructure/resource-locator/${encodeURIComponent(resourceKey)}/consumer-group-detail`,
    { signal: options?.signal ?? currentNavigationSignal(), suppressGlobalError: true },
  );
}

/** 2026-09-04：资源元信息实时面板（服务端实时取数，TTL 由 provider 下发）。
 *  2026-11-27：可选 environment——抽屉级「来源环境」切换时按环境取（跨环境对比）。
 *  2026-11-27：可选 signal——关抽屉/换资源/换环境即中止（真实读中间件，白跑就是源压力）。 */
export function getInfrastructureResourcePanels(
  resourceKey: string,
  environment?: string,
  options?: { signal?: AbortSignal },
) {
  return request.get<unknown, InfrastructureResourcePanelVO>(
    `/infrastructure/resource-locator/${encodeURIComponent(resourceKey)}/detail-panels`,
    {
      params: environment ? { environment } : undefined,
      signal: options?.signal ?? currentNavigationSignal(),
      suppressGlobalError: true,
    },
  );
}

export function getInfrastructureConsoleLink(
  params: InfrastructureConsoleLinkRequest,
  signal?: AbortSignal,
) {
  return request.post<unknown, InfrastructureConsoleLinkVO>(
    '/infrastructure/resource-locator/console-link', params,
    { signal, readOnlyPost: true, suppressGlobalError: true },
  );
}

// ---------- 平台链接（Platform Links） ----------
// 与后端 InfrastructurePlatformLinkVO 对齐：结构性防泄漏——没有 secret 字段，
// 凭据只有 hasSecret 布尔位；明文只可能来自 reveal/copy 端点的 InfrastructureSecretVO。
export interface InfrastructurePlatformLinkVO {
  id: number;
  platformGroup: string;
  linkName: string;
  environment: string;
  url: string;
  account: string | null;
  hasSecret: boolean;
  remark: string | null;
  sortNo: number;
  updatedBy: string | null;
  updatedAt: string | null;
}

export interface InfrastructurePlatformLinkSavePayload {
  // 与后端 InfrastructurePlatformLinkSaveRequest 对齐，password 三态：
  // undefined/null=不改动（create=不设凭据）、''=清除、非空=重设。
  platformGroup: string;
  linkName: string;
  environment: string;
  url: string;
  account: string | null;
  password?: string | null;
  remark: string | null;
  sortNo: number;
}

export function listPlatformLinks(signal?: AbortSignal) {
  return request.get<unknown, InfrastructurePlatformLinkVO[]>(
    '/infrastructure/platform-links',
    { signal, suppressGlobalError: true },
  );
}

export function createPlatformLink(payload: InfrastructurePlatformLinkSavePayload) {
  return request.post<unknown, InfrastructurePlatformLinkVO>(
    '/infrastructure/platform-links', payload,
    { suppressGlobalError: true },
  );
}

export function updatePlatformLink(
  id: number,
  payload: InfrastructurePlatformLinkSavePayload,
) {
  return request.put<unknown, InfrastructurePlatformLinkVO>(
    `/infrastructure/platform-links/${encodeURIComponent(id)}`, payload,
    { suppressGlobalError: true },
  );
}

export function deletePlatformLink(id: number) {
  return request.delete<unknown, null>(
    `/infrastructure/platform-links/${encodeURIComponent(id)}`,
    { suppressGlobalError: true },
  );
}

/** 平台链接批量删除结果（2026-11-23）：逐条对账，HTTP 200 不代表全部成功。 */
export interface PlatformLinkBatchDeleteResult {
  total: number;
  succeeded: number;
  failed: number;
  results: Array<{ id: number | null; success: boolean; code: string | null }>;
}

export async function batchDeletePlatformLinks(ids: number[]): Promise<PlatformLinkBatchDeleteResult> {
  const data = await request.post<unknown, Partial<PlatformLinkBatchDeleteResult>>(
    '/infrastructure/platform-links/batch-delete',
    { ids },
    { suppressGlobalError: true },
  );
  const results = Array.isArray(data?.results) ? data!.results : [];
  const succeeded = Number(data?.succeeded ?? results.filter((item) => item.success).length);
  return {
    total: Number(data?.total ?? results.length),
    succeeded,
    failed: Number(data?.failed ?? Math.max(0, results.length - succeeded)),
    results,
  };
}

export function revealPlatformLinkSecret(id: number) {
  return request.post<unknown, InfrastructureSecretVO>(
    `/infrastructure/platform-links/${encodeURIComponent(id)}/secret/reveal`, {},
    { suppressGlobalError: true },
  );
}

export function copyPlatformLinkSecret(id: number) {
  return request.post<unknown, InfrastructureSecretVO>(
    `/infrastructure/platform-links/${encodeURIComponent(id)}/secret/copy`, {},
    { suppressGlobalError: true },
  );
}

export async function exportPlatformLinks(): Promise<Record<string, unknown>> {
  const data = await request.get<unknown, Record<string, unknown> | null>(
    '/infrastructure/platform-links/export',
    { suppressGlobalError: true },
  );
  return data && typeof data === 'object' ? data : { items: [] };
}

export async function importPlatformLinks(payload: Record<string, unknown>): Promise<Record<string, unknown>> {
  const data = await request.post<unknown, Record<string, unknown> | null>(
    '/infrastructure/platform-links/import',
    payload,
    { suppressGlobalError: true },
  );
  return data && typeof data === 'object' ? data : {};
}

/** 云元数据实时面板（2026-11-27）：与 MCP cloud-api 同一条服务链（只读）。 */
export interface CloudDomainState {
  testConfigured: boolean;
  prodConfigured: boolean;
}

export interface CloudAvailability {
  aliyun: CloudDomainState;
  tencent: CloudDomainState;
  products: Record<string, string[]>;
}

export interface CloudQueryParams {
  operation: string;
  provider?: string;
  product?: string;
  region?: string;
  instanceId?: string;
  virtualHost?: string;
  topic?: string;
  groupId?: string;
  limit?: number;
  offset?: number;
  environment?: string;
}

export function fetchCloudAvailability() {
  return request.get<unknown, CloudAvailability>('/infrastructure/cloud/availability', {
    suppressGlobalError: true,
  });
}

export function queryCloudMetadata(params: CloudQueryParams, signal?: AbortSignal) {
  return request.get<unknown, Record<string, unknown>>('/infrastructure/cloud/query', {
    params,
    signal,
    suppressGlobalError: true,
  });
}

/** 资源级实时数据（资源抽屉「实时」卡）：resourceKey → 云坐标 → 厂商 OpenAPI 实时位点。 */
export interface ResourceCloudDetailParams {
  operation?: string;
  topic?: string;
  groupId?: string;
  provider?: string;
  product?: string;
  environment?: string;
}

export function fetchResourceCloudDetail(
  resourceKey: string,
  params: ResourceCloudDetailParams = {},
  signal?: AbortSignal,
) {
  return request.get<unknown, Record<string, unknown>>('/infrastructure/cloud/resource-detail', {
    params: { resourceKey, ...params },
    signal,
    suppressGlobalError: true,
  });
}
