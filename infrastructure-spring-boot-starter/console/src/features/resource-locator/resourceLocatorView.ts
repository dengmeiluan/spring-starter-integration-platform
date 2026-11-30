import type {
  InfrastructureCatalogOrigin,
  InfrastructureConnectionHealthState,
  InfrastructureMatchMode,
  InfrastructureProductType,
  InfrastructureResourceActionCapabilitiesVO,
  InfrastructureResourceDetailVO,
  InfrastructureResourceQuery,
  InfrastructureResourceRefreshRequest,
  InfrastructureResourceRefreshSourceVO,
  InfrastructureResourceType,
  InfrastructureShardPattern,
  InfrastructureStructureStatus,
  ResourceSuggestItem,
} from '../../api/infrastructure';
import { INFRA_TERMS } from '../../pages/infraTerms.ts';
import { pageFromParams, pageToParams } from '../../hooks/useServerPagination.ts';
import type { SuggestionItem } from '../../pages/searchBoxLogic.ts';

export const MATCH_MODE_OPTIONS: Array<{
  value: InfrastructureMatchMode;
  label: string;
  hint: string;
}> = [
  { value: 'CONTAINS', label: '包含', hint: '名称中任意位置包含关键字' },
  { value: 'EXACT', label: '精确', hint: '名称与关键字完全一致' },
  { value: 'PREFIX', label: '前缀', hint: '名称以关键字开头' },
];

export interface MatchModeDisplay {
  label: string;
  description: string;
}

/**
 * 当前生效的匹配语义说明。默认包含模式通常不必反复强调，因此仅在显式选择了非默认模式
 * （精确/前缀），或虽为包含但用户主动选择了该模式时，才返回可展示的文案。
 */
export const activeMatchDisplay = (
  matchMode: InfrastructureMatchMode | null | undefined,
  hasKeyword: boolean,
): MatchModeDisplay | null => {
  if (!hasKeyword) {
    return null;
  }
  const explicit = MATCH_MODE_OPTIONS.find((option) => option.value === matchMode);
  if (!explicit) {
    return null;
  }
  if (matchMode === 'CONTAINS') {
    return {
      label: explicit.label,
      description: `${explicit.hint}（默认）`,
    };
  }
  return {
    label: explicit.label,
    description: explicit.hint,
  };
};

export interface ResourceFilterChip {
  group: string;
  value: string;
}

const RESOURCE_ENV_LABELS: Record<string, string> = {
  dev: 'dev', qa: 'qa', uat: 'uat', prod: 'prod', prd: 'prod',
};

/**
 * 把当前生效的筛选条件转成可读的 chip 列表，供“当前筛选”摘要展示。
 * 关键词 + 匹配模式合成一条；环境/产品/资源类型/结构状态逐条展开。
 */
export const activeResourceFilterChips = (
  query: InfrastructureResourceQuery,
): ResourceFilterChip[] => {
  const chips: ResourceFilterChip[] = [];
  const keyword = (query.keyword || '').trim();
  if (keyword) {
    const mode = MATCH_MODE_OPTIONS.find((option) => option.value === query.matchMode);
    chips.push({
      group: '关键词',
      value: mode && mode.value !== 'CONTAINS' ? `“${keyword}” (${mode.label})` : `“${keyword}”`,
    });
  }
  // 1.0.14：parentPath 筛选（同库表）入当前筛选区——否则用户看不见自己筛了什么
  const parentPath = (query.parentPath || '').trim();
  if (parentPath) {
    chips.push({ group: '库/Schema', value: parentPath });
  }
  (query.environments || []).forEach((env) => {
    const lower = (env || '').toLowerCase();
    chips.push({ group: '环境', value: RESOURCE_ENV_LABELS[lower] || env });
  });
  (query.productTypes || []).forEach((product) => {
    chips.push({ group: '产品', value: product });
  });
  (query.resourceTypes || []).forEach((type) => {
    chips.push({ group: '资源类型', value: resourceTypeLabel(type) });
  });
  (query.structureStatuses || []).forEach((status) => {
    const option = STRUCTURE_FILTER_OPTIONS.find((s) => s.value === status);
    chips.push({ group: '结构状态', value: option ? option.label : status });
  });
  // 2026-11-21 波9 W-F6（位置健康筛选）：四态入「当前筛选」回声区——筛了什么要看得见
  (query.locationHealth || []).forEach((state) => {
    chips.push({ group: '位置健康', value: locationHealthLabel(state) });
  });
  return chips;
};

export interface LocatorMetadataRow {
  /** 原始属性键（波14 W-A7 任务8）：值类型档（metadataValueKind）按 key 判型，
   *  渲染端此前只拿得到中文化 label，无法分类。 */
  key: string;
  label: string;
  value: string;
}

interface LocatorLocationLike {
  environment?: string | null;
  providerType?: string | null;
  productType?: string | null;
  instanceId?: string | null;
  namespaceId?: string | null;
  namespace?: string | null;
  group?: string | null;
  dataId?: string | null;
  safeAttributes?: Record<string, string> | null;
}

export interface LocatorErrorPresentation {
  kind: 'not-ready' | 'forbidden' | 'rate-limited' | 'unavailable' | 'error';
  message: string;
  description?: string;
}

export interface LocatorVerificationPresentation {
  status: 'CATALOG_ONLY' | 'CONFIRMED';
  label: string;
  message: string;
}

export interface ResourceLocationSummary {
  label: string;
  value: string;
}

export interface ResourceLocationLike {
  parentPaths?: readonly (string | null | undefined)[] | null;
  databaseCount: number;
}

export interface ResourceFamilyPresentation {
  title: string;
  memberLabel: string;
  structureLabel: string;
  structureTone: 'success' | 'warning' | 'default';
}

export interface ResourceFamilyLike {
  resourceType: InfrastructureResourceType;
  resourceName: string;
  logicalResourceName: string;
  physicalResourceCount: number;
  structureVariantCount: number;
  structureStatus: InfrastructureStructureStatus;
  shardPatterns: InfrastructureShardPattern[];
}

interface ResourceOverviewLike {
  resourceType: InfrastructureResourceType;
  physicalResourceCount: number;
  structureStatus: InfrastructureStructureStatus;
  environments: string[];
}

interface ConsolePopup {
  opener: unknown;
  location: { replace: (url: string) => void };
  close: () => void;
}

export type ConsoleLinkOpenResult = 'opened' | 'blocked' | 'unsafe';

const TEST_ENVIRONMENTS = new Set(['dev', 'qa', 'uat']);
const NACOS_COORDINATE_KEYS = new Set(['namespaceId', 'namespace', 'group', 'dataId']);
const SAFE_ATTRIBUTE_KEYS = new Set([
  'displayName', 'status', 'version', 'specification', 'partitionCount', 'replicaCount',
  'queueNum',
  'state', 'memberCount', 'subscriptionCount', 'health', 'primaryShards', 'replicaShards',
  'indexCount', 'generation', 'backingIndexCount', 'capacity', 'securityState', 'engine',
  'engineVersion', 'instanceClass', 'dbType',
  // 数据库表级元信息（系统目录只读采集，后端 SafeResourceAttributeValidator 同名白名单放行）
  'relationKind', 'estimatedRows', 'tableComment', 'createdAt',
  'autoIncrement', 'collation', 'sizeBytes', 'tableCount', 'rowCount', 'dimension',
  'docsCount', 'storeSize', 'uuid',
  'creationDate', 'keyCount', 'dbCount',
  // RocketMQ 投递链路角色（topic 命名约定派生，后端同名白名单放行）
  'topicRole', 'linkedGroup',
  // 云承载坐标（2026-11-28，后端 Scanner 写入；此前写了但被本白名单静默过滤，用户看不到）
  'carrierProvider', 'carrierInstanceId', 'carrierRegionId',
]);
type RefreshSourceLike = Omit<
  InfrastructureResourceRefreshSourceVO,
  'allowedResourceTypes'
> & {
  allowedResourceTypes: readonly InfrastructureResourceType[];
};

export const refreshSourceKey = (source: RefreshSourceLike) => [
  source.environment,
  source.providerType,
  source.productType,
  source.registrationAlias,
].join('|');

export const createRefreshRequest = (
  source: RefreshSourceLike | null | undefined,
  requestedResourceTypes: readonly InfrastructureResourceType[],
): InfrastructureResourceRefreshRequest | null => {
  if (!source || !source.environment || !source.registrationAlias) {
    return null;
  }
  const requested = [...new Set(requestedResourceTypes)];
  const allowed = new Set(source.allowedResourceTypes);
  if (!requested.length || requested.some((value) => !allowed.has(value))) {
    return null;
  }
  return {
    environment: source.environment,
    providerType: source.providerType,
    productType: source.productType,
    registrationAlias: source.registrationAlias,
    requestedResourceTypes: requested,
  };
};

export const scopeLabel = (environment: string) => (
  environment === 'prod'
    ? '生产：资源定位只读'
    : 'dev/qa/uat：测试环境详细只读'
);

/** 生产环境在本模块的唯一定位：只观测，不写入，也不给写入入口。 */
export const PRODUCTION_OBSERVE_NOTICE = '生产环境为只读观测：可检索、筛选并查看表结构；'
  + '新出现的表/Topic/消费组要等下一轮扫描（或点「刷新来源」）才入目录——'
  + '「刚开观测、搜不到」时先刷新来源再判断。不提供单资源刷新、实时搜索或任何写入入口。';

export const productionNoticeVisible = (environments: readonly string[]) => (
  environments.some((environment) => environment === 'prod')
);

export const catalogOriginLabel = (origin: InfrastructureCatalogOrigin) => (
  origin === 'REAL' ? '真实 Provider 目录' : '自动化 E2E 目录'
);

export const catalogStatusLabel = (status: string | null | undefined) => (
  status === 'ACTIVE' ? '目录已发现' : status ? `未知状态：${status}` : '目录状态未知'
);

/**
 * 目录状态的呈现口径（2026-09-09 第 213 批体验审计 #3）：列头 hint 承诺了三个
 * 生命周期态，但此前只有 ACTIVE 有中文映射、其余直出「未知状态：XXX」原始枚举。
 * 正常态保持纯文本静默（全表 43k 行「目录已发现」上色是噪音）；非正常态才升
 * Tag+tone，未知枚举「未知不猜」如实呈现原文并留 tooltip 解释。
 */
export const catalogStatusPresentation = (
  status: string | null | undefined,
): { label: string; tone: ResourceFamilyPresentation['structureTone'] | 'error'; hint?: string } => {
  if (status === 'ACTIVE') {
    return { label: '目录已发现', tone: 'default' };
  }
  if (status === 'PENDING_DISCOVERY' || status === 'PENDING') {
    return { label: '待发现', tone: 'warning' };
  }
  if (status === 'RETIRED') {
    return { label: '已退场', tone: 'default', hint: '超时未再扫描到该资源，已按目录策略退场；重新发现后自动恢复' };
  }
  if (status) {
    return {
      label: `未知状态（${status}）`,
      tone: 'default',
      hint: '后端新增的目录状态枚举，前端尚未收录汉化——请勿猜测语义，反馈给平台侧补映射',
    };
  }
  return { label: '目录状态未知', tone: 'default', hint: '该资源未携带目录状态字段' };
};

const RESOURCE_TYPE_LABELS: Record<string, string> = {
  INSTANCE: '实例',
  DATABASE: '数据库',
  SCHEMA: 'Schema',
  TABLE: '表',
  TOPIC: 'Topic',
  CONSUMER_GROUP: '消费组',
  QUEUE: '队列',
  EXCHANGE: '交换机',
  INDEX: '索引',
  ALIAS: '索引别名',
  DATA_STREAM: '数据流',
  COLLECTION: '集合',
};

export const resourceTypeLabel = (value: string | null | undefined) => (
  value ? RESOURCE_TYPE_LABELS[value] || value : '-'
);

/* 资源类型 → 分类色档（2026-11-19 刀1「克制的多彩」）：与连接中心 productFamilyTone
   同一分工——分类色回答「这是哪类东西」，不回答「状态好不好」（状态走语义五档）。
   映射 = 显式三族分组（同值恒同色）：库表族=cyan、消息族=violet、检索族=purple，
   枚举外类型回 neutral（未知值不占分类色，避免随手给新类型塞颜色）。
   ⚠「生产」相关标签不经过本函数（生产红线由 warning 琥珀独占）。
   取值注意：不写 Record<string,'cyan'> 形态（antd 预设色名守卫会判死），一律下标取。 */
const RESOURCE_TYPE_TONES = ['cyan', 'violet', 'purple'] as const;

/** 资源类型分类色档（cyan / violet / purple / neutral）。 */
export type ResourceTypeTone = (typeof RESOURCE_TYPE_TONES)[number] | 'neutral';

const RESOURCE_TYPE_TONE_INDEX: Record<string, number> = {
  // 库表族（关系型数据的层级对象）
  INSTANCE: 0,
  DATABASE: 0,
  SCHEMA: 0,
  TABLE: 0,
  COLLECTION: 0,
  // 消息族（流与队列的投递对象）
  TOPIC: 1,
  CONSUMER_GROUP: 1,
  QUEUE: 1,
  EXCHANGE: 1,
  DATA_STREAM: 1,
  // 检索族（搜索侧的索引对象）
  INDEX: 2,
  ALIAS: 2,
};

/** 资源类型 → 分类色档：已知类型按三族分组恒定映射，未知/空值回 neutral。 */
export const resourceTypeTone = (value: string | null | undefined): ResourceTypeTone => {
  const index = RESOURCE_TYPE_TONE_INDEX[(value ?? '').trim().toUpperCase()];
  return index === undefined ? 'neutral' : RESOURCE_TYPE_TONES[index];
};

const RESOURCE_TYPE_ORDER = Object.keys(RESOURCE_TYPE_LABELS);

const resourceTypeRank = (value: string) => {
  const rank = RESOURCE_TYPE_ORDER.indexOf(value);
  return rank < 0 ? RESOURCE_TYPE_ORDER.length : rank;
};

export const resourceTypeOptions = <T extends string>(
  values: readonly T[] | null | undefined,
) => (values || [])
  // 波7 K5 顺手补齐：option 带原生 title（=label 全值）——窄下拉里被截断的长标签
  // 悬停可看全（连接侧 selectOptions 2026-11-21 同款），调用方零改
  .map((value) => {
    const label = resourceTypeLabel(value);
    return { label, value, title: label };
  })
  .sort((left, right) => (
    resourceTypeRank(left.value) - resourceTypeRank(right.value)
    || left.value.localeCompare(right.value)
  ));

const SHARD_PATTERN_LABELS: Record<string, string> = {
  PHYSICAL_ONLY: '未分片',
  NUMERIC_SLOT: '数字分片',
  PARTITION: '分区',
  MONTH: '按月分表',
  DAY: '按日分表',
};

export const shardPatternLabel = (value: string | null | undefined) => (
  value ? SHARD_PATTERN_LABELS[value] || value : '-'
);

export const shardPatternSummary = (values: readonly string[] | null | undefined) => (
  values && values.length ? values.map(shardPatternLabel).join(' / ') : '-'
);

// 1.0.8 可读性：产品/Provider 枚举的规范写法（详情概览与位置卡不再直出全大写枚举）
const PRODUCT_TYPE_LABELS: Record<string, string> = {
  MYSQL: 'MySQL',
  POLARDB_MYSQL: 'PolarDB MySQL',
  POSTGRESQL: 'PostgreSQL',
  POLARDB_POSTGRESQL: 'PolarDB PostgreSQL',
  REDIS: 'Redis',
  ELASTICSEARCH: 'Elasticsearch',
  KAFKA: 'Kafka',
  ROCKETMQ: 'RocketMQ',
  RABBITMQ: 'RabbitMQ',
  MILVUS: 'Milvus',
  RDS: 'RDS',
};

export const productTypeLabel = (value: string | null | undefined) => (
  value ? PRODUCT_TYPE_LABELS[value] || value : '-'
);

const PROVIDER_TYPE_LABELS: Record<string, string> = {
  NACOS: 'Nacos',
  ALIYUN: '阿里云',
  TENCENT: '腾讯云',
  SELF_HOSTED: '自建',
};

export const providerTypeLabel = (value: string | null | undefined) => (
  value ? PROVIDER_TYPE_LABELS[value] || value : '-'
);

export interface ScanStatusPresentation {
  label: string;
  tone: 'success' | 'warning' | 'error' | 'default';
}

const SCAN_STATUS_LABELS: Record<string, ScanStatusPresentation> = {
  SUCCESS: { label: '扫描成功', tone: 'success' },
  PARTIAL: { label: '部分成功', tone: 'warning' },
  FAILED: { label: '扫描失败', tone: 'error' },
};

export const scanStatusPresentation = (
  status: string | null | undefined,
): ScanStatusPresentation => (
  (status ? SCAN_STATUS_LABELS[status] : undefined)
  || { label: status || '状态未知', tone: 'default' }
);

/* ══ 2026-11-21 波8 B3：keyset 分页前端接入（cursor 翻页态判定）═══
 * 后端 2.0.13 selectPageKeyset 已就绪（cursor 与显式排序互斥）；此前前端纯 offset。
 * 判定抽成纯函数（node:test 直测）：只有「上一页成功载入 + 本次页码恰为上一页+1 +
 * 无显式排序（keyset 仅支持字典序）」三个条件同时成立才携带 cursor——跳页/改排序/
 * 改筛选/换页长自然回 offset，cursor 不进 URL（翻页态内存持有）。 */
export interface KeysetCursorState {
  /** 上一次成功载入的页码（cursor 的锚定页）。 */
  pageNum: number;
  /** 该页末条的 displayName（下一页的 keyset 游标）。 */
  cursor: string;
}

/**
 * 本次查询是否可携带 keyset 游标。三条件缺一回 undefined：
 * 无锚定页 / 页码不连续（跳页）/ 显式排序存在（服务端 cursor-sortBy 互斥，
 * 排序意图优先于深页优化——后端语义同款，前端在请求前就对齐，省一次无效下推）。
 */
export function keysetCursorFor(
  anchor: KeysetCursorState | null,
  nextQuery: { pageNum?: number; sortBy?: string },
): string | undefined {
  if (!anchor || !anchor.cursor || !anchor.cursor.trim()) {
    return undefined;
  }
  if (nextQuery.sortBy && nextQuery.sortBy.trim()) {
    return undefined;
  }
  if ((nextQuery.pageNum || 1) !== anchor.pageNum + 1) {
    return undefined;
  }
  return anchor.cursor;
}

/**
 * 成功载入一页后推进 keyset 锚定：末条显示名非空才成为新锚（空页/末条无名
 * 不给下一页立游标——keyset 需要可比的排序值）。显示名由调用侧用
 * resourceDisplayName 取（与投影 display_name 口径一致）。
 */
export function advanceKeysetAnchor(
  pageNum: number,
  lastDisplayName: string | null | undefined,
): KeysetCursorState | null {
  const displayName = (lastDisplayName ?? '').trim();
  return displayName ? { pageNum, cursor: displayName } : null;
}

/**
 * 2026-11-21 波8 B3（扫描 nextAttemptAt 下发）：退避到期时间的人话文案。
 * 无值（null/undefined/非法串）返回 null——正常调度节奏里没有「下次预计」的
 * 概念，如实不显示，不造倒计时假象。到期时间已过（时钟边界）也返回 null：
 * 下一轮调度随时会捡起它，「预计」已失效。
 * 近端（≤60 分钟）：退避中，预计 N 分钟后；远端：下次预计 HH:mm（本地时区）。
 */
export function scanNextAttemptText(
  nextAttemptAt: string | null | undefined,
  now: Date = new Date(),
): string | null {
  if (!nextAttemptAt) {
    return null;
  }
  const timestamp = Date.parse(nextAttemptAt);
  if (Number.isNaN(timestamp)) {
    return null;
  }
  const diffMinutes = Math.ceil((timestamp - now.getTime()) / 60000);
  if (diffMinutes <= 0) {
    return null;
  }
  if (diffMinutes <= 60) {
    return `退避中，预计 ${diffMinutes} 分钟后`;
  }
  const due = new Date(timestamp);
  const pad = (value: number) => String(value).padStart(2, '0');
  return `下次预计 ${pad(due.getHours())}:${pad(due.getMinutes())}`;
}

/** 刷新抽屉「来源结果」行的逐来源状态词——COMPLETED/FAILED 是 WS 进度事件的
 *  sourceOutcome 取值（不落在 SCAN_STATUS_LABELS 里），直出枚举违反「枚举不出裸码」纪律 */
export const sourceOutcomeStatusText = (status: string): string => {
  if (status === 'COMPLETED') {
    return '成功';
  }
  if (status === 'FAILED') {
    return '失败';
  }
  return status;
};

export interface ScanFailurePresentation {
  label: string;
  hint: string;
}

const SCAN_FAILURE_LABELS: Record<string, ScanFailurePresentation> = {
  JOB_CANCELLED: {
    label: '已取消',
    hint: '任务已被取消，未完成的来源保留最近一次成功数据。',
  },
  INVALID_REQUEST: {
    label: '来源登记参数无效',
    hint: `该来源的登记信息无法构成合法扫描请求，请联系管理员核对${INFRA_TERMS.source}登记。`,
  },
  SOURCE_REGISTRATION_INVALID: {
    label: '来源登记已失效',
    hint: `${INFRA_TERMS.source}登记已不可用，请联系管理员重新登记后再扫描。`,
  },
  SOURCE_DISABLED: {
    label: `${INFRA_TERMS.source}已停用`,
    hint: '管理员重新启用该来源后，重新扫描即可恢复。',
  },
  SOURCE_TIMEOUT: {
    label: '来源响应超时',
    hint: '稍后重新扫描该来源；持续超时请联系管理员检查网络与实例负载。',
  },
  SOURCE_BUSY: {
    label: '来源正忙',
    hint: '该来源正被其他任务占用，请稍后重新扫描。',
  },
  SOURCE_PARTIAL: {
    label: '来源仅返回部分结果',
    hint: '部分资源本次未能读取，重新扫描后可能补齐。',
  },
  SOURCE_DISCOVERY_FAILED: {
    label: '来源发现失败',
    hint: '先重新扫描该来源；持续失败请联系管理员检查凭据与网络可达性。',
  },
  SOURCE_DISCOVERY_EMPTY: {
    label: '枚举为空',
    hint: '调用成功但一个实例都没枚举到——常见原因是登记的区域(region)与资源实际所在区不一致，'
      + '或该账号在此区确无资源。请核对 region 与实例清单后再重扫。',
  },
  SOURCE_UNREACHABLE: {
    label: '来源不可达',
    hint: '无法连到该来源（网络不通或登记地址已失效），请联系管理员核对来源坐标与网络可达性。',
  },
  READONLY_CREDENTIAL_REQUIRED: {
    label: '缺少已验证的只读凭据',
    hint: '需管理员为该来源登记并验证只读凭据后才能扫描。',
  },
  READONLY_VERIFICATION_FAILED: {
    label: '只读凭据校验失败',
    hint: '该来源登记的只读（ro）账号无法通过连通性校验，常见于密码轮换窗口、密码过期或授权范围收窄。请管理员核对只读账号密码与授权后重新验证；本轮其他来源不受影响。',
  },
  RATE_LIMITED: {
    label: '请求过于频繁',
    hint: '稍后重新扫描该来源即可。',
  },
  UNSUPPORTED_RESOURCE_TYPE: {
    label: '包含不支持的资源类型',
    hint: '该来源存在当前不支持扫描的资源类型，已发现的其他位置仍然有效。',
  },
  SCOPE_FORBIDDEN: {
    label: '当前账号无此来源权限',
    hint: '该环境或资源类型超出当前授权范围，请联系管理员。',
  },
  RESOURCE_NOT_FOUND: {
    label: '来源资源已不存在',
    hint: '该位置可能已下线，重新扫描后会从目录中清理。',
  },
  CATALOG_NOT_READY: {
    label: '资源目录未就绪',
    hint: '等目录结构升级完成后再重新扫描该来源。',
  },
  CONSOLE_LINK_UNAVAILABLE: {
    label: '控制台链接不可用',
    hint: '该来源未提供可用的控制台入口，不影响已发现的定位信息。',
  },
  INTERNAL_ERROR: {
    label: '扫描内部错误',
    hint: '请稍后重试；持续失败请联系管理员查看后端日志。',
  },
};

export const scanFailurePresentation = (
  errorCode: string | null | undefined,
): ScanFailurePresentation | null => {
  if (!errorCode) {
    return null;
  }
  // 未收录的新 errorCode 不得直接作为面向运维的 label（UX-10）：落到通用友好文案，
  // 原始码保留在 hint 末尾，便于按码排查但不在主视图暴露。
  return SCAN_FAILURE_LABELS[errorCode] || {
    label: '扫描失败',
    hint: `请联系管理员根据后端诊断排查本次来源扫描失败${errorCode ? `（诊断码：${errorCode}）` : ''}。`,
  };
};

export const verificationPresentation = (
  lastVerifiedAt: string | null | undefined,
): LocatorVerificationPresentation => (lastVerifiedAt ? {
  status: 'CONFIRMED',
  label: INFRA_TERMS.verifiedReadonly,
  message: '已通过该产品的只读资源查询确认该位置存在。',
} : {
  status: 'CATALOG_ONLY',
  label: '仅目录发现',
    message: '当前只证明资源目录发现过该位置，尚未完成只读验证。',
});

export const isReadableStructureVariant = (value: string | null | undefined) => (
  typeof value === 'string' && /^[0-9a-f]{12}$/.test(value)
);

export const structureStatusPresentation = (
  status: InfrastructureStructureStatus,
): { label: string; tone: ResourceFamilyPresentation['structureTone'] } => {
  if (status === 'STRUCTURE_DRIFT') {
    return { label: '结构漂移', tone: 'warning' };
  }
  if (status === 'CONSISTENT') {
    return { label: '结构一致', tone: 'success' };
  }
  if (status === 'UNFINGERPRINTED') {
    return { label: '待重新扫描结构', tone: 'default' };
  }
  if (status === 'NOT_APPLICABLE') {
    return { label: '无需结构比对', tone: 'default' };
  }
  // 未知不猜：后端新增枚举前端未收录时，如实呈现原始码而非借已知语义兜底
  return { label: `未知状态（${status}）`, tone: 'default' };
};

export const resourceFamilyPresentation = (
  resource: ResourceFamilyLike,
): ResourceFamilyPresentation => {
  const status = structureStatusPresentation(resource.structureStatus);
  const isTable = resource.resourceType === 'TABLE';
  const isShardFamily = isTable
    && resource.physicalResourceCount > 1
    && resource.shardPatterns.some((pattern) => pattern !== 'PHYSICAL_ONLY');
  const structureLabel = resource.structureStatus === 'STRUCTURE_DRIFT'
    ? `${resource.structureVariantCount} 个结构变体`
    : status.label;
  return {
    title: isTable ? resource.logicalResourceName : resource.resourceName,
    memberLabel: isTable
      ? (isShardFamily ? `${resource.physicalResourceCount} 个物理分片` : '单表')
      : `${resource.physicalResourceCount} 个物理位置`,
    structureLabel,
    structureTone: status.tone,
  };
};

/** 列表「资源名称」列主显：合并分片组主显剥后缀逻辑名（与投影表 display_name 口径一致），单表回落物理名。 */
export const resourceDisplayName = (
  resource: { resourceName: string; logicalResourceName?: string | null },
): string => resource.logicalResourceName || resource.resourceName;


export const resourceLocationSummary = (
  resource: ResourceLocationLike,
): ResourceLocationSummary | null => {
  const paths = (resource.parentPaths || [])
    .map((value) => (typeof value === 'string' ? value.trim() : ''))
    .filter(Boolean);
  if (!paths.length) {
    return null;
  }
  const total = Math.max(resource.databaseCount, paths.length);
  return {
    label: '所在库',
    value: total > paths.length
      ? `${paths.join(' / ')} 等 ${total} 个库`
      : paths.join(' / '),
  };
};

/**
 * 1.0.17「库/Schema」列文本：同名表跨库多行必须可区分（v5 三行同名实测痛点）——
 * 单库直出全名；多库「N 个库」（tooltip 展示全量，由调用侧取 parentPaths 拼接）；无库归属空串。
 */
export const databaseColumnText = (resource: ResourceLocationLike): string => {
  const paths = (resource.parentPaths || [])
    .map((value) => (typeof value === 'string' ? value.trim() : ''))
    .filter(Boolean);
  if (!paths.length) {
    return '';
  }
  const total = Math.max(resource.databaseCount || 0, paths.length);
  return total > 1 ? `${total} 个库` : paths[0];
};

export const resourceIdentitySubtitle = (
  resource: ResourceFamilyLike & ResourceLocationLike & { environments?: string[] },
): string => {
  const presentation = resourceFamilyPresentation(resource);
  const location = resourceLocationSummary(resource);
  const typeLabel = resourceTypeLabel(resource.resourceType);
  const parts = [presentation.memberLabel];
  if (resource.resourceType !== 'TABLE') {
    parts.push(typeLabel);
  }
  // 1.0.13：环境不再进副标题——行内徽标与独立「环境」列重复表达（视觉噪声实测）
  const baseSubtitle = parts.filter(Boolean).join(' · ');
  return location
    ? `${baseSubtitle} · ${location.label} ${location.value}`
    : baseSubtitle;
};

export const structureVariantSummary = (
  variantIds: readonly (string | null | undefined)[],
): string => {
  const total = variantIds.length;
  const readable = variantIds.filter(isReadableStructureVariant).length;
  if (!readable) {
    return `共 ${total} 条目录记录 · 结构指纹尚未采集`;
  }
  if (readable === total) {
    return `共 ${total} 个结构变体`;
  }
  return `共 ${readable} 个结构变体 · ${total - readable} 条记录待重新扫描`;
};

export const structureVariantCountLabel = (resource: {
  structureStatus: InfrastructureStructureStatus;
  structureVariantCount: number;
}) => (resource.structureStatus === 'UNFINGERPRINTED'
  ? '--'
  : resource.structureVariantCount.toLocaleString());

/** 结构变体项（详情 VO 形态） */
export interface StructureVariantLike {
  structureVariantId: string;
  physicalResourceCount: number;
  environments: string[];
}

/**
 * 1.0.19：单变体不渲染选择器（用户批评「变体 3da9890e8807」无语义且多余）。
 * 仅多变体（结构漂移真实存在）才需要切换。
 */
export const shouldShowVariantSelector = (
  variants: readonly StructureVariantLike[] | null | undefined,
): boolean => (variants || []).length > 1;

/**
 * 多变体选项语义化：结构 #N（成员数 · 环境）——成员规模与环境是用户区分变体的真实维度，
 * 结构指纹哈希降为 tooltip 辅助（由调用侧挂在 option title）。
 */
export const structureVariantOptionLabel = (
  variant: StructureVariantLike,
  index: number,
): string => {
  const envs = (variant.environments || []).filter(Boolean).join('/');
  const envPart = envs ? ` · ${envs}` : '';
  return `结构 #${index + 1}（${variant.physicalResourceCount} 成员${envPart}）`;
};

export const structureDriftPresentation = (
  metrics: {
    driftResources: number;
    comparedResources: number;
    unfingerprintedResources: number;
  },
  hasLoadError: boolean,
): { value: string; caption: string } => {
  if (hasLoadError) {
    return { value: '--', caption: '当前暂不可计算' };
  }
  if (!metrics.comparedResources) {
    return {
      value: '--',
      caption: metrics.unfingerprintedResources
        ? `当前页 ${metrics.unfingerprintedResources} 条均未比对结构`
        : '当前页无需结构比对',
    };
  }
  return {
    value: String(metrics.driftResources),
    caption: metrics.unfingerprintedResources
      ? `当前页 ${metrics.comparedResources} 条已比对 · ${metrics.unfingerprintedResources} 条待扫描`
      : `当前页 ${metrics.comparedResources} 条已比对`,
  };
};

export const resourceOverview = (resources: ResourceOverviewLike[]) => {
  const environments = new Set<string>();
  let physicalResources = 0;
  let driftResources = 0;
  let comparedResources = 0;
  let unfingerprintedResources = 0;
  resources.forEach((resource) => {
    physicalResources += Math.max(0, resource.physicalResourceCount);
    if (resource.structureStatus === 'STRUCTURE_DRIFT') {
      driftResources += 1;
    }
    if (resource.structureStatus === 'STRUCTURE_DRIFT'
      || resource.structureStatus === 'CONSISTENT') {
      comparedResources += 1;
    }
    if (resource.structureStatus === 'UNFINGERPRINTED') {
      unfingerprintedResources += 1;
    }
    resource.environments.forEach((environment) => environments.add(environment));
  });
  return {
    logicalResources: resources.length,
    physicalResources,
    driftResources,
    comparedResources,
    unfingerprintedResources,
    environments: environments.size,
  };
};

export const resourceTypeBreakdown = (
  resources: ResourceOverviewLike[],
): Array<{ type: string; label: string; count: number }> => {
  const counts = new Map<string, number>();
  resources.forEach((resource) => {
    const type = resource.resourceType || 'UNKNOWN';
    counts.set(type, (counts.get(type) || 0) + 1);
  });
  return Array.from(counts.entries())
    .sort((a, b) => b[1] - a[1])
    .map(([type, count]) => ({
      type,
      label: resourceTypeLabel(type),
      count,
    }));
};

export const catalogGranularityHint = (
  breakdown: Array<{ type: string; label: string; count: number }>,
): string => {
  if (!breakdown.length) return '';
  const top = breakdown[0];
  if (top.type === 'INSTANCE' && breakdown.length === 1) {
    return '当前目录收录实例级数据（数据库/缓存/消息队列等实例），表/Topic 等细粒度资源需扫描器深度扫描后自动写入';
  }
  const parts = breakdown.slice(0, 3).map((item) => `${item.label} ${item.count}`);
  return `当前目录粒度：${parts.join(' / ')}${breakdown.length > 3 ? ' 等' : ''}`;
};

export type ArchitectureFamilyKey =
  | 'database' | 'messaging' | 'search' | 'cache' | 'vector' | 'other';

export interface ArchitectureFamilyDefinition {
  key: ArchitectureFamilyKey;
  title: string;
  description: string;
}

/** 架构族展示顺序即数组顺序：数据库、消息队列、搜索引擎、缓存、向量、其他。 */
export const ARCHITECTURE_FAMILIES: readonly ArchitectureFamilyDefinition[] = [
  { key: 'database', title: '关系型数据库', description: '表 · 库 · Schema · 分片' },
  { key: 'messaging', title: '消息队列', description: 'Topic · 队列 · 消费组 · 交换机' },
  { key: 'search', title: '搜索引擎', description: '索引 · 别名 · 数据流' },
  { key: 'cache', title: '缓存', description: 'Redis 实例' },
  { key: 'vector', title: '向量检索', description: '向量库 Collection' },
  { key: 'other', title: '其他中间件', description: '未归类产品' },
];

const PRODUCT_FAMILY_MAP: Record<string, ArchitectureFamilyKey> = {
  MYSQL: 'database',
  POSTGRESQL: 'database',
  POLARDB_MYSQL: 'database',
  POLARDB_POSTGRESQL: 'database',
  RDS: 'database',
  POLARDB: 'database',
  KAFKA: 'messaging',
  ROCKETMQ: 'messaging',
  RABBITMQ: 'messaging',
  ELASTICSEARCH: 'search',
  REDIS: 'cache',
  MILVUS: 'vector',
};

const OTHER_FAMILY: ArchitectureFamilyDefinition =
  ARCHITECTURE_FAMILIES[ARCHITECTURE_FAMILIES.length - 1];

/** 产品 → 架构族。未收录产品一律归入「其他中间件」，保证分桶永不遗漏。 */
export const architectureFamilyOf = (
  productType: string | null | undefined,
): ArchitectureFamilyDefinition => {
  const key = PRODUCT_FAMILY_MAP[(productType || '').toUpperCase()];
  if (!key) {
    return OTHER_FAMILY;
  }
  return ARCHITECTURE_FAMILIES.find((family) => family.key === key) || OTHER_FAMILY;
};

export interface FamilyFilterChip {
  family: ArchitectureFamilyKey;
  label: string;
  productTypes: InfrastructureProductType[];
}

/**
 * 摘要行族筛选 chip：按架构族聚合当前页记录，点击即按该族的产品集合筛选。
 * 输出顺序固定为 ARCHITECTURE_FAMILIES 数组序，
 * 不随当前页 records 的首现位置跳动；族内 productTypes 保持首现顺序且不重复。
 */
export const familyFilterChips = (
  records: readonly { productType: InfrastructureProductType }[] | null | undefined,
): FamilyFilterChip[] => {
  const byFamily = new Map<ArchitectureFamilyKey, {
    count: number;
    productTypes: InfrastructureProductType[];
  }>();
  (records || []).forEach((record) => {
    const family = architectureFamilyOf(record.productType);
    const chip = byFamily.get(family.key) || { count: 0, productTypes: [] };
    chip.count += 1;
    if (!chip.productTypes.includes(record.productType)) {
      chip.productTypes.push(record.productType);
    }
    byFamily.set(family.key, chip);
  });
  return ARCHITECTURE_FAMILIES
    .filter((family) => byFamily.has(family.key))
    .map((family) => {
      const chip = byFamily.get(family.key) as {
        count: number;
        productTypes: InfrastructureProductType[];
      };
      return {
        family: family.key,
        label: `${family.title} ${chip.count.toLocaleString()}`,
        productTypes: chip.productTypes,
      };
    });
};

/**
 * 数据驱动修正：资源目录有后端分页（57931 逻辑 / 84 万物理），familyChips 若从当前页
 * records 统计会严重低估全量分布（当前页 20 条 vs 全量 57931）。改用 catalog-stats 的
 * productTypeCounts（后端全量 group by product_type）聚合产品族，与连接中心语义对齐。
 */
export const familyFilterChipsFromStats = (
  productTypeCounts: readonly { productType: string; logicalCount: number }[] | null | undefined,
): FamilyFilterChip[] => {
  const byFamily = new Map<ArchitectureFamilyKey, {
    count: number;
    productTypes: string[];
  }>();
  (productTypeCounts || []).forEach(({ productType, logicalCount }) => {
    const family = architectureFamilyOf(productType);
    const chip = byFamily.get(family.key) || { count: 0, productTypes: [] };
    chip.count += logicalCount;
    if (!chip.productTypes.includes(productType)) {
      chip.productTypes.push(productType);
    }
    byFamily.set(family.key, chip);
  });
  return ARCHITECTURE_FAMILIES
    .filter((family) => byFamily.has(family.key))
    .map((family) => {
      const chip = byFamily.get(family.key) as {
        count: number;
        productTypes: string[];
      };
      return {
        family: family.key,
        label: `${family.title} ${chip.count.toLocaleString()}`,
        productTypes: chip.productTypes as InfrastructureProductType[],
      };
    });
};

/** 从 catalog-stats 的结构状态全量计数里取漂移数（当前页 records 统计会漏报漂移）。 */
export const driftCountFromStats = (
  structureCounts: readonly { structureStatus: string; logicalCount: number }[] | null | undefined,
): number => {
  const drift = (structureCounts || [])
    .find((item) => item.structureStatus === 'STRUCTURE_DRIFT');
  return drift ? drift.logicalCount : 0;
};

export const searchPlaceholder = (
  breakdown: Array<{ type: string; label: string; count: number }>,
): string => {
  if (!breakdown.length) {
    return '搜索资源名称（多词空格分隔，全部命中 · 按 / 聚焦）';
  }
  const searchable = breakdown
    .filter((item) => item.type !== 'INSTANCE')
    .slice(0, 3)
    .map((item) => item.label);
  if (searchable.length === 0) {
    return '搜索实例名称（多词空格分隔，全部命中 · 按 / 聚焦）';
  }
  return `搜索${searchable.join('、')}名称（多词空格分隔，全部命中 · 按 / 聚焦）`;
};

export interface SearchIntent {
  kind: 'connection-config' | 'qualified-name' | null;
  hint: string;
  /**
   * qualified-name 意图下的拆解结果：把 `库.表` 拆成 keyword=表 + parentPath=库。
   * 供调用侧做「按库精确筛」的一键建议，其余意图为 null。
   */
  qualified?: { parentPath: string; keyword: string } | null;
}

/**
 * 搜索意图识别（§6.3 用户体验 #1 的一部分）：资源目录只收录资源（库/表/Topic/索引），
 * 不收录 Nacos 连接配置（xxx.properties / yaml / json 等）。用户把连接配置名打进资源搜索框
 * 时，与其让他撞出 0 行空态，不如在输入时就点破意图、给出去连接中心的直达路径。
 * 判定只看「完整配置后缀」——.propert 这类前缀片段不算，避免把普通资源名误判成配置。
 */
const CONNECTION_CONFIG_SUFFIXES = ['.properties', '.yaml', '.yml', '.json', '.xml', '.txt'];

/**
 * `库.表` 限定名判定。默认检索走 BM25 `search_text |||`，而 search_text 拼接口径含
 * parent_path_sample（库名），故 `库.表` 会 OR 召回「含库名或含表名」的一切——能出结果
 * 但噪声大。识别出该写法后建议改为 keyword=表 + parentPath=库 的精确组合。
 * <p>只认「恰好一个点号、两侧均为标识符字符」：Kafka Topic 与 ES 索引名合法含多级点号
 * （order.created.v1），多点号一律不判定，避免把资源本名误拆。判定结果只作可选建议，
 * 不自动改写用户输入。</p>
 */
const QUALIFIED_NAME_PATTERN = /^([A-Za-z0-9_-]+)\.([A-Za-z0-9_-]+)$/;

export const detectSearchIntent = (keyword: string | null | undefined): SearchIntent => {
  const kw = (keyword || '').trim();
  if (!kw) {
    return { kind: null, hint: '', qualified: null };
  }
  const lowered = kw.toLowerCase();
  const isConfig = CONNECTION_CONFIG_SUFFIXES.some(
    (suffix) => lowered.length > suffix.length && lowered.endsWith(suffix),
  );
  if (isConfig) {
    return {
      kind: 'connection-config',
      hint: '这看起来像连接配置名（Nacos dataId）：资源目录不收录配置，可到连接中心按配置名查找',
      qualified: null,
    };
  }
  const qualified = QUALIFIED_NAME_PATTERN.exec(kw);
  if (qualified) {
    const [, parentPath, name] = qualified;
    return {
      kind: 'qualified-name',
      hint: `这看起来像「库.表」写法：默认按相关性检索会同时召回库名命中项，可改为在 ${parentPath} 库内查找 ${name}`,
      qualified: { parentPath, keyword: name },
    };
  }
  return { kind: null, hint: '', qualified: null };
};

export const emptyResultGuidance = (
  breakdown: Array<{ type: string; label: string; count: number }>,
  hasKeyword: boolean,
): string => {
  if (!breakdown.length) {
    return `资源目录尚未形成，待已登记的${INFRA_TERMS.source}完成刷新后即可查询`;
  }
  const hasTableOrTopic = breakdown.some(
    (item) => item.type === 'TABLE' || item.type === 'TOPIC' || item.type === 'INDEX',
  );
  if (!hasTableOrTopic && hasKeyword) {
    return `目录中没有匹配的逻辑资源。当前目录只收录了${breakdown.map((item) => item.label).join('、')}级数据，表/Topic 等细粒度资源尚未出现在目录，可能是来源尚未完成刷新或未配置只读凭据`;
  }
  return '目录中没有匹配当前条件的逻辑资源。目录只收录已扫描来源的结果';
};

export interface EmptyCatalogGuidance {
  title: string;
  description: string;
  showRefreshAction: boolean;
}

export interface EmptyCatalogGuidanceInput {
  optionsLoaded: boolean;
  /** null = 当前账号无刷新权限，登记状况不可考 */
  registeredSourceCount: number | null;
  catalogUpdatedAt: string | null;
  /** null = 覆盖度不可考（聚合查询失败/未授权）——此时不得编造进度 */
  scanCoverage?: { totalSources: number; scannedSources: number } | null;
}

/**
 * 空目录（Hero 分支）的下一步引导分档。登记动作只能发生在宿主应用配置里，
 * 因此「未登记来源」必须说出配置位置，而不是空泛承诺「等待已登记来源刷新」；
 * 引导对全部用户可见（含只读），刷新动作由页面侧按权限渲染。
 * 无刷新权限的账号登记状况不可考（registeredSourceCount=null），按目录刷新时间分档，不断言登记状态。
 * options 接口失败时来源登记状况不可考，返回 null 不猜（Hero 静态文案兜底）。
 */
export const emptyCatalogGuidance = (
  input: EmptyCatalogGuidanceInput,
): EmptyCatalogGuidance | null => {
  if (!input.optionsLoaded) {
    return null;
  }
  if (input.registeredSourceCount === 0) {
    // 可考且为空（仅有刷新权限的账号可达此档）：登记发生在宿主配置，说出位置
    return {
      title: `尚未登记可扫描的${INFRA_TERMS.source}`,
      description: `${INFRA_TERMS.source}登记在宿主应用配置中完成`
        + '（infrastructure.resource-catalog.aliyun-sources / nacos-sources 等），'
        + `请联系管理员完成登记后执行首次${INFRA_TERMS.refreshSources}。`,
      showRefreshAction: false,
    };
  }
  const sourceCountKnown = input.registeredSourceCount !== null;
  if (!input.catalogUpdatedAt) {
    // 只在「登记状况可考 + 覆盖度可考 + 确实还没扫完」三者同时成立时说进度；
    // 任一不成立都回退既有文案，绝不编造。
    const coverage = input.scanCoverage;
    const inProgress = sourceCountKnown && coverage
      && coverage.totalSources > 0
      && coverage.scannedSources < coverage.totalSources;
    if (inProgress) {
      return {
        title: `首轮扫描进行中 ${coverage.scannedSources}/${coverage.totalSources} 个${INFRA_TERMS.source}`,
        description: `已完成的${INFRA_TERMS.source}结果会陆续进入目录，无需等待全部扫完即可开始检索；`
          + '当前条件下暂无匹配资源。',
        showRefreshAction: true,
      };
    }
    return {
      title: sourceCountKnown
        ? `已登记 ${input.registeredSourceCount} 个${INFRA_TERMS.source}，尚未完成首次目录刷新`
        : '资源目录尚未完成首次刷新',
      description: sourceCountKnown
        ? `执行一次${INFRA_TERMS.refreshSources}后，来源中的表、Topic、索引等资源会进入本目录。`
        : `首次${INFRA_TERMS.refreshSources}由管理员在宿主侧触发；完成后表、Topic、索引等资源会进入本目录。`,
      showRefreshAction: sourceCountKnown,
    };
  }
  return {
    title: sourceCountKnown
      ? `已登记 ${input.registeredSourceCount} 个${INFRA_TERMS.source}且目录已刷新，但未发现资源`
      : '目录已刷新，但未发现可访问的资源',
    description: sourceCountKnown
      ? `请确认${INFRA_TERMS.source}的扫描范围配置（库名、命名空间等）是否正确，`
        + `修正后重新${INFRA_TERMS.refreshSources}。`
      : `可能是${INFRA_TERMS.source}扫描范围未覆盖，或当前账号的可见范围为空；请联系管理员确认。`,
    showRefreshAction: sourceCountKnown,
  };
};

export const emptyResourceState = (
  hasCatalogEntries: boolean,
  hasActiveFilters: boolean,
) => ({
  kind: hasCatalogEntries && hasActiveFilters ? 'no-match' as const : 'catalog-empty' as const,
});

export function detailMetadataRows(location: LocatorLocationLike): LocatorMetadataRow[] {
  const rows: LocatorMetadataRow[] = [];
  const canShowNacosCoordinates = location.providerType === 'NACOS'
    && TEST_ENVIRONMENTS.has(location.environment || '');
  if (canShowNacosCoordinates) {
    // 1.0.9 坐标段紧凑化：命名空间 ID 与名称同值时合并一行（不同则「名称（ID）」）；
    // 分组+DataID 合并为「Nacos 坐标」一行——原四行与 Descriptions 的坐标行互相重复
    const namespaceId = location.namespaceId;
    const namespace = location.namespace;
    if (namespaceId && namespace && namespaceId !== namespace) {
      addTyped(rows, 'namespace', `${namespace}（${namespaceId}）`);
    } else {
      addTyped(rows, 'namespace', namespace || namespaceId);
    }
    addTyped(rows, 'nacosCoordinate',
      [location.group, location.dataId].filter(Boolean).join(','));
  }

  const safeAttributes = location.safeAttributes || {};
  Object.keys(safeAttributes).sort().forEach((key) => {
    const value = safeAttributes[key];
    if (NACOS_COORDINATE_KEYS.has(key) || !SAFE_ATTRIBUTE_KEYS.has(key)) {
      return;
    }
    if (typeof value === 'string' && value) {
      rows.push({ key, label: metadataLabel(key), value: metadataValueDisplay(key, value) });
    }
  });
  return rows;
}

// 1.0.8 可读性：元数据值加工——预估行数千分位、关系类型中文；未知键/值原文直出
const RELATION_KIND_LABELS: Record<string, string> = {
  TABLE: '表',
  VIEW: '视图',
  MATERIALIZED_VIEW: '物化视图',
  PARTITIONED_TABLE: '分区表',
  SYSTEM_VIEW: '系统视图',
};

const TOPIC_ROLE_LABELS: Record<string, string> = {
  NORMAL: '普通',
  RETRY: '重试',
  DLQ: '死信',
};

// 字节类元数据人类可读（storeSize/sizeBytes 后端存纯字节）：≥1KB 二进制进位、
// 1 位小数；非数值/负值原文直出
const BYTE_UNITS: readonly string[] = ['B', 'KB', 'MB', 'GB', 'TB', 'PB'];
const formatByteSize = (value: string): string => {
  const numeric = Number(value);
  if (!Number.isFinite(numeric) || numeric < 0) {
    return value;
  }
  let size = numeric;
  let unit = 0;
  while (size >= 1024 && unit < BYTE_UNITS.length - 1) {
    size /= 1024;
    unit += 1;
  }
  return `${unit === 0 ? String(numeric) : size.toFixed(1)} ${BYTE_UNITS[unit]}`;
};

const metadataValueDisplay = (key: string, value: string): string => {
  if (key === 'estimatedRows' || key === 'docsCount') {
    const numeric = Number(value);
    return Number.isFinite(numeric) ? numeric.toLocaleString() : value;
  }
  if (key === 'storeSize' || key === 'sizeBytes') {
    return formatByteSize(value);
  }
  if (key === 'creationDate') {
    const epoch = Number(value);
    if (!Number.isFinite(epoch) || epoch <= 0) {
      return value;
    }
    const date = new Date(epoch);
    const pad = (n: number) => String(n).padStart(2, '0');
    return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`
      + ` ${pad(date.getHours())}:${pad(date.getMinutes())}`;
  }
  if (key === 'status' && (value === 'OPEN' || value === 'CLOSE')) {
    return value === 'OPEN' ? '开启' : '关闭';
  }
  if (key === 'state') {
    return value === 'ONLINE' ? '在线' : value === 'OFFLINE' ? '离线' : value;
  }
  if (key === 'relationKind') {
    return RELATION_KIND_LABELS[value] || value;
  }
  if (key === 'topicRole') {
    return TOPIC_ROLE_LABELS[value] || value;
  }
  return value;
};

export function safeConsoleUrl(value: string | null | undefined) {
  if (!value) {
    return null;
  }
  try {
    const parsed = new URL(value);
    if (parsed.protocol !== 'https:' || parsed.username || parsed.password) {
      return null;
    }
    return parsed.toString();
  } catch {
    return null;
  }
}

export async function openSafeConsoleLink(
  resolveUrl: () => Promise<string | null | undefined>,
  openWindow: () => ConsolePopup | null,
): Promise<ConsoleLinkOpenResult> {
  const popup = openWindow();
  if (!popup) {
    return 'blocked';
  }
  popup.opener = null;
  try {
    const url = safeConsoleUrl(await resolveUrl());
    if (!url) {
      popup.close();
      return 'unsafe';
    }
    popup.location.replace(url);
    return 'opened';
  } catch (error) {
    popup.close();
    throw error;
  }
}

export function errorPresentation(domainCode?: string): LocatorErrorPresentation {
  switch (domainCode) {
    case 'CATALOG_NOT_READY':
      return {
        kind: 'not-ready',
        message: '资源目录结构升级未完成',
        description: '当前无法查询逻辑资源，连接中心及已有安全连接信息不受影响。管理员完成目录升级后，请点击“重新查询”。',
      };
    case 'SCOPE_FORBIDDEN':
      return {
        kind: 'forbidden',
        message: '当前账号没有该环境或资源类型的查看权限。',
      };
    case 'RATE_LIMITED':
      return {
        kind: 'rate-limited',
        message: '查询过于频繁，请稍后再试。',
      };
    case 'SOURCE_DISABLED':
    case 'SOURCE_TIMEOUT':
    case 'SOURCE_BUSY':
      return {
        kind: 'unavailable',
        message: `${INFRA_TERMS.source}当前不可用，请稍后重试。`,
      };
    case 'CONSOLE_LINK_UNAVAILABLE':
      // 配置缺失（来源未登记控制台地址 / 该 provider 不支持控制台跳转），不是瞬时故障，
      // 不给「稍后重试」的必败指引；与来源不可用的语义分开，便于用户向管理员归因
      return {
        kind: 'unavailable',
        message: '未能生成控制台链接：该资源所属来源未配置控制台地址或不支持控制台跳转。',
      };
    case 'SOURCE_UNREACHABLE':
      // 网络/坐标类必败故障（产线实锤 DNS 不可达），不是瞬时抖动——不给「稍后重试」指引
      return {
        kind: 'unavailable',
        message: `无法连到${INFRA_TERMS.source}：网络不通或地址已失效，请联系管理员核对来源坐标与网络可达性。`,
      };
    case 'UNSUPPORTED_RESOURCE_TYPE':
      // 该产品无此定义实现（如 ROCKETMQ 的 TOPIC 配置）——能力位已拦在 Tab 显隐层，
      // 此 case 是残留直达路径的防御纵深；非瞬时故障，不给「稍后重试」指引
      return {
        kind: 'unavailable',
        message: '该产品类型暂不支持查看此定义。',
      };
    case 'REQUEST_FAILED':
      return {
        kind: 'error',
        message: '请求未能完成（网络或服务异常），可重试。',
      };
    case 'INVALID_REQUEST':
      // 筛选值不合法（多来自旧书签/手改链接的 URL 直达）——归因到请求本身，
      // 不许伪装成「服务异常」误导用户反复重试必败请求
      return {
        kind: 'error',
        message: '查询条件不合法（可能来自旧链接），请清除筛选后重试。',
      };
    default:
      return {
        kind: 'error',
        message: '资源中心请求失败，请稍后重试。',
      };
  }
}

const CONSOLE_LINK_UNAVAILABLE_MESSAGE_PATTERN = /console link is unavailable/i;

/**
 * 「打开控制台」失败的归因呈现。宿主可能用裸 catch-all 异常处理把 starter 域码响应包成
 * code:500 + 英文 message（data.errorCode 丢失，domainCode 提取不到）；此时后端原话仍经
 * safeMessage 穿透，用 message 兜底匹配——「未配置控制台链接」与「网络异常」对用户必须可区分。
 */
export function consoleLinkErrorPresentation(
  domainCode: string | undefined,
  rawMessage: string,
): LocatorErrorPresentation {
  if (domainCode === 'CONSOLE_LINK_UNAVAILABLE'
      || CONSOLE_LINK_UNAVAILABLE_MESSAGE_PATTERN.test(rawMessage)) {
    return errorPresentation('CONSOLE_LINK_UNAVAILABLE');
  }
  return errorPresentation(domainCode);
}

const SOURCE_DISABLED_MESSAGE_PATTERN = /infrastructure source is disabled/i;
const SOURCE_TIMEOUT_MESSAGE_PATTERN = /infrastructure source timed out/i;
const SOURCE_UNREACHABLE_MESSAGE_PATTERN = /infrastructure source is unreachable/i;

/**
 * 只读验证失败的归因呈现（缺陷 E）。与 consoleLinkErrorPresentation 同一防御：宿主
 * catch-all 把 starter 域码包成 code:500 + 英文 message + data:null 时（domainCode 提取不到），
 * 后端原话仍经 safeMessage 穿透，用 message 兑底分档——否则「来源不可用」会被误译为 default 的
 * 「资源定位请求失败，请稍后重试」，归因错误且对配置类必败错误给出重试指引。
 */
export function verifyErrorPresentation(
  domainCode: string | undefined,
  rawMessage: string,
): LocatorErrorPresentation {
  if (domainCode === 'SOURCE_DISABLED' || SOURCE_DISABLED_MESSAGE_PATTERN.test(rawMessage)) {
    return errorPresentation('SOURCE_DISABLED');
  }
  if (domainCode === 'SOURCE_TIMEOUT' || SOURCE_TIMEOUT_MESSAGE_PATTERN.test(rawMessage)) {
    return errorPresentation('SOURCE_TIMEOUT');
  }
  if (domainCode === 'SOURCE_UNREACHABLE' || SOURCE_UNREACHABLE_MESSAGE_PATTERN.test(rawMessage)) {
    return errorPresentation('SOURCE_UNREACHABLE');
  }
  return errorPresentation(domainCode);
}

/**
 * 后端建议 VO → 共享 SearchBox 建议项（Task 14）。label 即完整资源名（选中即搜），
 * 类型与成员数并入 extra 副文本由下拉右对齐展示；null/undefined 容错为空数组。
 * （suggest 张开时的 Enter/导航语义由共享 SearchBox 的 rc-select 原生承担，
 * 原页面级 shouldSubmitKeywordOnEnter 守卫随自持 AutoComplete 退役。）
 */
export function resourceSuggestionItems(
  items: ResourceSuggestItem[] | null | undefined,
): SuggestionItem[] {
  return (items || []).map((item) => ({
    key: item.resourceName,
    label: item.resourceName,
    extra: `${resourceTypeLabel(item.resourceType)} ×${item.memberCount ?? 0}`,
  }));
}

export function canRefreshCatalog(
  sourceCount: number | null,
  errorKind?: LocatorErrorPresentation['kind'],
): boolean {
  return (sourceCount ?? 0) > 0 && errorKind !== 'not-ready';
}

export interface CatalogRefreshAffordance {
  disabled: boolean;
  hint: string;
}

export interface CatalogRefreshAffordanceInput {
  /** null = 当前账号无刷新权限，登记状况不可考（视为不可刷新，hint 归因权限） */
  sourceCount: number | null;
  errorKind?: LocatorErrorPresentation['kind'];
  environments: readonly string[];
}

/**
 * 手动重扫来源的可用性与文案。目录级阻塞优先说明，其次才解释生产为何不能手动刷新，
 * 按钮始终可见，避免用户以为功能消失。
 */
/**
 * 2026-09-01 指定刷新（用户拍板「不要只有全局」）：按当前筛选（环境/产品）匹配
 * 已登记来源——命中空集合时返回空数组，调用方据此给出「没有匹配来源」反馈。
 */
export function refreshSourceTargets(
  sources: readonly { environment: string; providerType: string; productType: string; registrationAlias: string; allowedResourceTypes: readonly string[] }[],
  environments: readonly string[],
  products: readonly string[],
): { environment: string; providerType: string; productType: string; registrationAlias: string; allowedResourceTypes: readonly string[] }[] {
  return sources.filter((source) =>
    (environments.length === 0 || environments.includes(source.environment))
    && (products.length === 0 || products.includes(source.productType)));
}

export const catalogRefreshAffordance = (
  input: CatalogRefreshAffordanceInput,
): CatalogRefreshAffordance => {
  if (!canRefreshCatalog(input.sourceCount, input.errorKind)) {
    return {
      disabled: true,
      hint: input.errorKind === 'not-ready'
        ? `资源目录升级完成后才能${INFRA_TERMS.refreshSources}`
        : input.sourceCount === null
          ? `${INFRA_TERMS.refreshSources}需要刷新权限，当前账号仅可浏览目录`
          : '暂无已登记的可扫描来源',
    };
  }
  const productionOnly = input.environments.length > 0
    && input.environments.every((environment) => environment === 'prod');
  if (productionOnly) {
    return {
      disabled: true,
      hint: '生产环境不提供手动刷新，目录由定时只读扫描维护',
    };
  }
  return {
    disabled: false,
    hint: '刷新已登记来源，更新资源目录与结构指纹',
  };
};

export interface ResourceActionAffordance {
  disabled: boolean;
  hint: string;
  /** 后端 blockReason 机器码原样透出（供同因合并）；放行/缺失时为 null */
  reason?: string | null;
}

export interface ResourceActionAffordances {
  consoleLink: ResourceActionAffordance;
  verify: ResourceActionAffordance;
}

/**
 * 详情抽屉动作能力位（缺陷 F）的文案翻译。blockReason 机器码由后端与动作执行路径
 * 同源判定，前端只翻译不归因；capabilities 缺失（老后端）时保持放行，维持既有
 * 「点了才报错」行为不回归。
 */
export const resourceActionAffordances = (
  capabilities: InfrastructureResourceActionCapabilitiesVO | null | undefined,
): ResourceActionAffordances => ({
  consoleLink: actionAffordance(
    capabilities?.consoleLinkAllowed,
    capabilities?.consoleLinkBlockReason,
    '在新窗口打开该资源所在实例的只读控制台',
    '控制台跳转',
  ),
  verify: actionAffordance(
    capabilities?.verifyAllowed,
    capabilities?.verifyBlockReason,
    '发起一次只读查询，确认这些位置当前仍然存在',
    '只读验证',
  ),
});

/**
 * 资源中心表体滚动高度：视口底 - 表体顶 - 底部预留，下限 160。
 * 与连接中心 calculateConnectionTableScrollHeight 同款思路，但锚点是视口底而非 page 底——
 * 本页面 overflow:hidden 且内容可撑过 page 底，page.getBoundingClientRect().bottom 不可信。
 * reserve 默认 64 = 实测锚点（layout-measure w1440x900）：分页器自身 48px + 与表体间距 16px。
 * 二百四十五批：244 批的表底聚合条（Table.Summary fixed）渲染在 .ant-table-body 之下的
 * 独立 div.ant-table-summary 容器里（zIndex 2），旧固定 64 不含它——聚合条压住分页器上沿、
 * pager 底被 page overflow:hidden 裁切（用户产线截图圈红）。页面实测其高度（约 35px）后
 * 并入 reserve；空态无聚合条时并入 0 不多扣。
 */
export const calculateLocatorTableScrollHeight = (viewportBottom: number, bodyTop: number, reserve = 64) => (
  Math.max(160, Math.floor(viewportBottom - bodyTop - reserve))
);

/**
 * 2.0.42 空挡修复(用户实证:资源中心列表下方大片空白):scroll.y 固定按视口
 * 余量计算,行数少时(如筛选/搜索后只剩几行)表体仍占满 → 行下方全是死区。
 * 行数少时按自然内容高度封顶(表头 40 + 行高约 48),多行时维持原视口填充。
 */
export const capTableHeightToRows = (baseHeight: number, rowCount: number) => {
  const headerHeight = 40;
  const rowHeight = 48;
  return Math.max(160, Math.min(baseHeight, headerHeight + rowCount * rowHeight));
};

const actionAffordance = (
  allowed: boolean | undefined,
  blockReason: string | null | undefined,
  enabledHint: string,
  actionLabel: string,
): ResourceActionAffordance => {
  if (allowed !== false) {
    return { disabled: false, hint: enabledHint, reason: null };
  }
  return { disabled: true, hint: actionBlockHint(blockReason, actionLabel), reason: blockReason || null };
};

// 同因禁用合并（1.0.8）：两个动作被同一原因禁用时，原因只念一遍
const ACTION_BLOCK_REASON_LEAD: Record<string, string> = {
  NO_PERMISSION: '需要配置权限，当前账号仅可浏览目录',
  PROD_RESTRICTED: '生产环境受策略保护，仅支持只读观测',
  PROVIDER_UNSUPPORTED: '该来源类型不支持此操作',
  SOURCE_DISABLED: '来源未启用或不在允许范围',
};

export const disabledActionSummary = (
  affordances: ResourceActionAffordances,
): string[] => {
  const entries: Array<{ label: string; affordance: ResourceActionAffordance }> = [
    { label: '控制台跳转', affordance: affordances.consoleLink },
    { label: '只读验证', affordance: affordances.verify },
  ];
  const disabled = entries.filter((entry) => entry.affordance.disabled);
  if (disabled.length < 2) {
    return disabled.map((entry) => entry.affordance.hint);
  }
  const [first, second] = disabled;
  if (first.affordance.reason && first.affordance.reason === second.affordance.reason) {
    const lead = ACTION_BLOCK_REASON_LEAD[first.affordance.reason]
      || first.affordance.reason;
    return [`${lead}：${first.label}、${second.label}均不可用`];
  }
  return disabled.map((entry) => entry.affordance.hint);
};

/** 位置卡展示项：mergedCount>1 表示该卡是同实例多处脱敏引用的合并呈现 */
export interface LocationDisplayItem<T extends LocatorLocationLike = LocatorLocationLike> {
  location: T;
  mergedCount: number;
}

/**
 * 1.0.8：prod 脱敏位置合并。生产实例常被多个业务连接配置同时引用（坐标按生产策略
 * 置空），逐位置渲染会得到 N 张内容完全雷同的卡片（实测 mse 实例 7 段无区分度）。
 * 合并规则仅作用于「prod + group/dataId 均空」的脱敏形态；测试环境/有坐标的位置
 * 原样保留（坐标本身就是区分维度）。
 */
export const collapseRedactedLocations = <T extends LocatorLocationLike>(
  locations: readonly T[] | null | undefined,
): LocationDisplayItem<T>[] => {
  const items: LocationDisplayItem<T>[] = [];
  const redactedGroups = new Map<string, LocationDisplayItem<T>>();
  for (const location of locations || []) {
    const redacted = location.environment === 'prod'
      && !location.group && !location.dataId;
    if (!redacted) {
      items.push({ location, mergedCount: 1 });
      continue;
    }
    const key = `${location.environment}|${location.providerType}|${location.instanceId || ''}`;
    const existing = redactedGroups.get(key);
    if (existing) {
      existing.mergedCount += 1;
    } else {
      const item: LocationDisplayItem<T> = { location, mergedCount: 1 };
      redactedGroups.set(key, item);
      items.push(item);
    }
  }
  return items;
};

/** 物理位置归并组：同一真实位置被多个连接配置重复声明时，配置穷举收进组内 */
export interface LocationPositionGroupLike {
  environment?: string | null;
  instanceName?: string | null;
  instanceId?: string | null;
  parentPath?: string | null;
  physicalResourceName?: string | null;
  dataId?: string | null;
  namespaceName?: string | null;
  configGroup?: string | null;
}

export interface LocationPositionGroup<T extends LocationPositionGroupLike = LocationPositionGroupLike> {
  environment: string;
  /** 代表位置（组内首个，用于卡头位置信息展示） */
  representative: T;
  /** 组内全部来源配置（穷举——每配置可独立跳转查找连接，由用户自己选） */
  sources: T[];
  mergedCount: number;
}

/**
 * 1.0.19：位置按真实物理位置归并（用户拍板：穷举 + 以生产为准 + 无 prod 让用户选）。
 * 实测聚合错误：v5 同实例同库同表被 10 个连接配置重复声明 → 10 张雷同卡，「×9 实例」失真。
 * 归并键 = environment + instanceName + parentPath + physicalResourceName；
 * 组序 = prod 环境最前，其余按 environment 字典序（无 prod 时测试环境并列展示由用户选）。
 */
export const groupLocationsByPosition = <T extends LocationPositionGroupLike>(
  locations: readonly T[] | null | undefined,
): LocationPositionGroup<T>[] => {
  const groups = new Map<string, LocationPositionGroup<T>>();
  for (const location of locations || []) {
    const key = [
      location.environment || '',
      location.instanceName || location.instanceId || '',
      location.parentPath || '',
      location.physicalResourceName || '',
    ].join('|');
    const existing = groups.get(key);
    if (existing) {
      existing.sources.push(location);
      existing.mergedCount += 1;
    } else {
      groups.set(key, {
        environment: location.environment || '',
        representative: location,
        sources: [location],
        mergedCount: 1,
      });
    }
  }
  return [...groups.values()].sort((a, b) => {
    if (a.environment === 'prod' && b.environment !== 'prod') return -1;
    if (a.environment !== 'prod' && b.environment === 'prod') return 1;
    return a.environment.localeCompare(b.environment);
  });
};

/** 权威定位摘要：prod 组的代表位置（「这库表在哪里」的生产权威答案） */
export interface PrimaryPositionSummary {
  environment: string;
  isProd: boolean;
  instanceName: string;
  instanceId: string | null;
  parentPath: string | null;
  dataId: string | null;
  namespaceName: string | null;
  configGroup: string | null;
}

/**
 * 1.0.19 用户拍板：prd 配置定位唯一时优先以 prd 判断库表在哪里。
 * 取 prod 组代表位置为权威定位；无 prod 位置返回 null——诚实标注「未在生产发现」，
 * 绝不拿测试环境位置冒充权威（测试环境的跳转集合由组内穷举另行呈现）。
 */
export const primaryPositionSummary = (
  groups: readonly LocationPositionGroup<LocationPositionGroupLike & {
    dataId?: string | null;
    namespaceName?: string | null;
    configGroup?: string | null;
  }>[] | null | undefined,
): PrimaryPositionSummary | null => {
  const prod = (groups || []).find((group) => group.environment === 'prod');
  if (!prod) {
    return null;
  }
  const rep = prod.representative;
  return {
    environment: 'prod',
    isProd: true,
    instanceName: rep.instanceName || rep.instanceId || '',
    instanceId: rep.instanceId || null,
    parentPath: rep.parentPath || null,
    dataId: rep.dataId || null,
    namespaceName: rep.namespaceName || null,
    configGroup: rep.configGroup || null,
  };
};

/** 「包含表」链接项：同名表跨产品（MySQL / PolarDB MySQL）是多逻辑组，名字去重后首个为跳转目标 */
export interface DatabaseTableLink<T = unknown> {
  name: string;
  primary: T;
  /** 同名其余组的产品类型（重名时以 ×N 徽标 + tooltip 呈现） */
  siblingProducts: string[];
}

/**
 * 1.0.10：库包含表链接按表名去重。双源注册（MySQL + PolarDB MySQL 同名表各成逻辑组）
 * 下逐组渲染会把同一表名念两遍（实测 8 链接 4 名×2）；名字保序去重，首个组为点击目标，
 * 同名组的产品集合透出供标注。
 */
export const dedupeDatabaseTables = <T extends { resourceName: string; productType: string }>(
  records: readonly T[] | null | undefined,
): DatabaseTableLink<T>[] => {
  const byName = new Map<string, DatabaseTableLink<T>>();
  for (const record of records || []) {
    const existing = byName.get(record.resourceName);
    if (existing) {
      // 仅跨产品的同名组需要标注；同产品同名（异常重复数据）不重复计数
      if (record.productType !== existing.primary.productType
          && !existing.siblingProducts.includes(record.productType)) {
        existing.siblingProducts.push(record.productType);
      }
      continue;
    }
    byName.set(record.resourceName, {
      name: record.resourceName, primary: record, siblingProducts: [],
    });
  }
  return [...byName.values()];
};

const actionBlockHint = (
  blockReason: string | null | undefined,
  actionLabel: string,
): string => {
  switch (blockReason) {
    case 'NO_PERMISSION':
      return `${actionLabel}需要配置权限，当前账号仅可浏览目录`;
    case 'PROD_RESTRICTED':
      return `生产环境受策略保护，不开放${actionLabel}，仅支持只读观测`;
    case 'PROVIDER_UNSUPPORTED':
      return `该来源类型不支持${actionLabel}`;
    case 'SOURCE_DISABLED':
      return `来源未启用或不在允许范围，${actionLabel}不可用`;
    default:
      return `${actionLabel}当前不可用`;
  }
};

export interface CatalogRequeryAffordance {
  visible: boolean;
  hint: string;
}

export interface CatalogRequeryAffordanceInput {
  blocked?: boolean;
  hasActiveFilters: boolean;
  hasKeyword: boolean;
  loading: boolean;
}

/**
 * 「重新查询」与「刷新来源」是两个语义完全不同的入口，却曾经共用同一个 ReloadOutlined
 * 图标，用户很难分清。重新查询只针对「当前筛选条件」向资源目录再发一次查询，既不会触发
 * 来源扫描，改筛选或敲回车也已自动查询，因此它只在「当前查询并非刚由筛选驱动」时才值得
 * 出现，避免它和自动查询、以及重活入口「刷新来源」互相争抢工具栏注意力。
 */
export const catalogRequeryAffordance = (
  input: CatalogRequeryAffordanceInput,
): CatalogRequeryAffordance => {
  if (input.blocked) {
    return { visible: false, hint: '' };
  }
  return {
    visible: input.hasActiveFilters || input.hasKeyword,
    hint: `仅按当前筛选条件向资源目录重新查询一次，不${INFRA_TERMS.refreshSources}；`
      + '改筛选条件或敲回车也会自动触发同样的查询',
  };
};

function addTyped(rows: LocatorMetadataRow[], key: string, value?: string | null) {
  if (value) {
    rows.push({ key, label: metadataLabel(key), value });
  }
}

/**
 * U1 属性区 label 中文化：白名单内的已知 key 以中文呈现；未收录的新 key 回退裸 key
 * （不致空白——后端先上线新属性时前端旧包也能展示，只是英文 key）。
 */
const METADATA_LABELS: Record<string, string> = {
  // Nacos 坐标（仅 dev/qa/uat 可见）；1.0.9 紧凑化：命名空间合并一行 + 坐标合并一行
  namespaceId: '命名空间 ID', namespace: '命名空间', group: '分组', dataId: 'Data ID',
  nacosCoordinate: 'Nacos 坐标',
  // 实例通用
  displayName: '显示名', status: '状态', state: '状态', version: '版本',
  specification: '规格', instanceClass: '实例规格', capacity: '容量',
  securityState: '安全状态', dbType: '数据库类型',
  memberCount: '成员数', subscriptionCount: '订阅数',
  // 数据库表级（系统目录只读采集）
  relationKind: '关系类型', estimatedRows: '预估行数', engine: '存储引擎',
  tableComment: '表注释', createdAt: '创建时间', engineVersion: '引擎版本',
  // Kafka
  partitionCount: '分区数', replicaCount: '副本数',
  queueNum: '队列数',
  // Elasticsearch
  health: '健康状态', primaryShards: '主分片数', replicaShards: '副本分片数',
  indexCount: '索引数', generation: '代际', backingIndexCount: '后备索引数',
  // 2026-09-01 元信息补采：MySQL 表自增/排序规则/数据大小 + 库表计数 + Milvus 预留
  autoIncrement: '自增起始值', collation: '排序规则', sizeBytes: '数据大小',
  docsCount: '文档数', storeSize: '存储大小', uuid: '索引 UUID',
  creationDate: '创建时间',
  tableCount: '表数量', rowCount: '实体数量', dimension: '向量维度',
  keyCount: '键总数', dbCount: '库数量',
  // RocketMQ 投递链路角色（topic 命名约定派生）
  topicRole: '投递角色', linkedGroup: '关联消费组',
  // 云承载坐标（2026-11-28）：登记侧在配置中心，真正承载该资源的是这个云实例
  carrierProvider: '云厂商', carrierInstanceId: '承载实例', carrierRegionId: '承载地域',
};

export const metadataLabel = (key: string) => METADATA_LABELS[key] || key;

// ── 元数据值类型档（波14 W-A7 任务8）────────────────────────────────────────
// 渲染端按值语义分档着色：数字=--infra-type-number+tabular-nums（列内对齐）、
// 时间=--infra-type-datetime、标识=mono。键集**单源 METADATA_LABELS**：只有已知键
// 才入分类表（后端先上线新属性时旧包落 text 档不猜型）；未知键/未分类键一律 text。
// namespace/nacosCoordinate 两行是坐标档（<code>+复制），不走本判型。
export type MetadataValueKind = 'number' | 'datetime' | 'identifier' | 'text';

const METADATA_VALUE_KINDS: Record<string, MetadataValueKind> = {
  // 数字（计数/规模族；storeSize/sizeBytes 经 formatByteSize 后仍是数值形态）
  memberCount: 'number', subscriptionCount: 'number',
  partitionCount: 'number', replicaCount: 'number', queueNum: 'number',
  primaryShards: 'number', replicaShards: 'number', indexCount: 'number',
  generation: 'number', backingIndexCount: 'number',
  estimatedRows: 'number', autoIncrement: 'number',
  tableCount: 'number', rowCount: 'number', dimension: 'number',
  docsCount: 'number', storeSize: 'number', sizeBytes: 'number',
  keyCount: 'number', dbCount: 'number',
  // 时间（createdAt ISO 直出；creationDate 后端 epoch-ms，metadataValueDisplay 已格式化）
  createdAt: 'datetime', creationDate: 'datetime',
  // 标识（ES 索引 UUID——逐字符核对的机器串；承载实例 id 同属机器串，需等宽便于对账）
  uuid: 'identifier', carrierInstanceId: 'identifier',
};

export function metadataValueKind(key: string): MetadataValueKind {
  return METADATA_LABELS[key] ? METADATA_VALUE_KINDS[key] ?? 'text' : 'text';
}


// 2.0.18 产品化：默认 100 条/页。旧档位保留在 URL 白名单里（历史链接 size=20/50 不失效），
// 分页器档位只暴露 100/200/500/1000；后端 MAX_PAGE_SIZE 已同步放宽到 1000。
export const DEFAULT_PAGE_SIZE = 100;

// 记忆性审计#8（2026-09-05 收口）：与 filterState.MAX_FILTER_VALUES、后端
// @Size(max=25) 三方同口径（资源类型 12/产品类型 11 全选需越 10）。
const MAX_LIST_VALUES = 25;
const MAX_PAGE_NUM = 10000;
const PAGE_SIZE_VALUES = [10, 20, 50, 100, 200, 500, 1000];

export const STRUCTURE_FILTER_OPTIONS: Array<{
  label: string;
  value: InfrastructureStructureStatus;
}> = [
  { label: '结构一致', value: 'CONSISTENT' },
  { label: '结构漂移', value: 'STRUCTURE_DRIFT' },
  { label: '待重新扫描结构', value: 'UNFINGERPRINTED' },
  { label: '无需结构比对', value: 'NOT_APPLICABLE' },
];

/*
 * 2026-11-21 波9 W-F6（位置健康筛选）：四态选项与后端 CHECK 同源大写
 * （InfrastructureConnectionHealthState，detail.locationHealth 的 healthState 值域）。
 * 语义=组内任一位置的连接健康命中即入选（组聚合上近似）；与结构状态
 * （资源自身结构漂移）正交——筛「位置健康」不是筛「结构」。
 * dot 字段：渲染层圆点语气（infra-dot-ok/warn/err/灰），与 scanTone 同族色档
 * （HEALTHY 绿/DEGRADED 琥珀/BLOCKED 红/UNKNOWN 灰），不新造色。
 */
export const LOCATION_HEALTH_FILTER_OPTIONS: Array<{
  label: string;
  value: InfrastructureConnectionHealthState;
  dot: 'ok' | 'warn' | 'err' | '';
}> = [
  { label: '健康', value: 'HEALTHY', dot: 'ok' },
  { label: '降级', value: 'DEGRADED', dot: 'warn' },
  { label: '阻断', value: 'BLOCKED', dot: 'err' },
  { label: '未知', value: 'UNKNOWN', dot: '' },
];

export const locationHealthLabel = (state: string): string =>
  LOCATION_HEALTH_FILTER_OPTIONS.find((option) => option.value === state)?.label || state;

const MATCH_MODE_VALUES: string[] = MATCH_MODE_OPTIONS.map((option) => option.value);
const STRUCTURE_STATUS_VALUES: string[] = STRUCTURE_FILTER_OPTIONS
  .map((option) => option.value);
const LOCATION_HEALTH_VALUES: string[] = LOCATION_HEALTH_FILTER_OPTIONS
  .map((option) => option.value);

// URL 直达白名单：env/product/type 与 structure 同款过滤——非法值（旧书签 env=prd、
// 手改链接）不再直发后端吃 400 泛化错误，而是静默剥除落到无筛选状态。
// 契约：dev|qa|uat|prod 对齐后端 requireEnvironments；产品/类型对齐 TS 联合类型全集。
const URL_ENVIRONMENT_VALUES: string[] = ['dev', 'qa', 'uat', 'prod'];
const URL_PRODUCT_TYPE_VALUES: string[] = [
  'MYSQL', 'POLARDB_MYSQL', 'POSTGRESQL', 'POLARDB_POSTGRESQL', 'RDS', 'POLARDB',
  'KAFKA', 'ROCKETMQ', 'RABBITMQ', 'ELASTICSEARCH', 'REDIS', 'MILVUS',
];
const URL_RESOURCE_TYPE_VALUES: string[] = [
  'INSTANCE', 'DATABASE', 'SCHEMA', 'TABLE', 'TOPIC', 'CONSUMER_GROUP',
  'INDEX', 'ALIAS', 'DATA_STREAM', 'COLLECTION',
  'SERVICE',
];

function parseListParam(raw: string | null): string[] | undefined {
  if (!raw) {
    return undefined;
  }
  const values: string[] = [];
  raw.split(',').forEach((item) => {
    const value = item.trim();
    if (!value || values.length >= MAX_LIST_VALUES || values.includes(value)) {
      return;
    }
    values.push(value);
  });
  return values.length ? values : undefined;
}

// 记忆性审计#5：页长落 localStorage（此前只走 URL——不带参数重新进入静默回 100，
// 万级目录翻页成本翻倍）。兜底判断在页面初始态做（本模块保持纯函数、可测试）：
// URL 显式 size > persistLocatorPageSize 写入的 localStorage > 默认
const LOCATOR_PAGE_SIZE_STORAGE_KEY = 'infra.locator.pageSize.v1';

export const readPersistedLocatorPageSize = (): number => {
  const value = Number(window.localStorage.getItem(LOCATOR_PAGE_SIZE_STORAGE_KEY));
  return PAGE_SIZE_VALUES.includes(value) ? value : DEFAULT_PAGE_SIZE;
};

export const persistLocatorPageSize = (value: number) => {
  if (PAGE_SIZE_VALUES.includes(value)) {
    window.localStorage.setItem(LOCATOR_PAGE_SIZE_STORAGE_KEY, String(value));
  }
};

export const hasExplicitPageSize = (params: URLSearchParams): boolean =>
  PAGE_SIZE_VALUES.includes(Number(params.get('size')));

function parsePageSize(raw: string | null): number {
  const value = Number(raw);
  if (!raw || !PAGE_SIZE_VALUES.includes(value)) {
    return DEFAULT_PAGE_SIZE;
  }
  return value;
}

function appendListParam(params: URLSearchParams, key: string, values?: string[]) {
  if (values && values.length) {
    params.set(key, values.slice(0, MAX_LIST_VALUES).join(','));
  }
}

/** 二百四十四批 F：URL 可表达的排序键白名单（与服务端 resourceOrderByOf 对齐） */
const RL_SORT_KEYS = ['instanceCount', 'lastSeenAt'];

export function parseLocatorQuery(params: URLSearchParams): InfrastructureResourceQuery {
  // Task 14 收敛：页码解析唯一入口 pageFromParams（与连接中心同源，防双轨语义漂移）；
  // maxPage 传入 MAX_PAGE_NUM，URL 手改越界页码回第 1 页的既有防线保留。
  const query: InfrastructureResourceQuery = {
    pageNum: pageFromParams(params, MAX_PAGE_NUM),
    pageSize: parsePageSize(params.get('size')),
  };
  const keyword = (params.get('q') || '').trim();
  if (keyword) {
    const mode = params.get('mode');
    query.keyword = keyword;
    query.matchMode = mode && MATCH_MODE_VALUES.includes(mode)
      ? (mode as InfrastructureMatchMode)
      : 'CONTAINS';
  }
  const environments = (parseListParam(params.get('env')) || [])
    .filter((value) => URL_ENVIRONMENT_VALUES.includes(value));
  if (environments.length) {
    query.environments = environments;
  }
  const productTypes = (parseListParam(params.get('product')) || [])
    .filter((value) => URL_PRODUCT_TYPE_VALUES.includes(value));
  if (productTypes.length) {
    query.productTypes = productTypes as InfrastructureProductType[];
  }
  const resourceTypes = (parseListParam(params.get('type')) || [])
    .filter((value) => URL_RESOURCE_TYPE_VALUES.includes(value));
  if (resourceTypes.length) {
    query.resourceTypes = resourceTypes as InfrastructureResourceType[];
  }
  const structureStatuses = (parseListParam(params.get('structure')) || [])
    .filter((value) => STRUCTURE_STATUS_VALUES.includes(value));
  if (structureStatuses.length) {
    query.structureStatuses = structureStatuses as InfrastructureStructureStatus[];
  }
  // 2026-11-21 波9 W-F6：位置健康四态经 health 参数往返（白名单剥除与 structure 同款）
  const locationHealth = (parseListParam(params.get('health')) || [])
    .filter((value) => LOCATION_HEALTH_VALUES.includes(value));
  if (locationHealth.length) {
    query.locationHealth = locationHealth as InfrastructureConnectionHealthState[];
  }
  // 多源接入：来源 ID 是动态白名单（插件式来源），只做形状校验
  const sourceIds = (parseListParam(params.get('source')) || [])
    .filter((value) => /^[A-Za-z0-9._-]{1,64}$/.test(value));
  if (sourceIds.length) {
    query.sourceIds = sourceIds;
  }
  // 二百四十四批 F：跨页排序 URL 往返（白名单与 refresh 同源；服务端还有第二道白名单）
  const sortBy = params.get('sort');
  if (sortBy && RL_SORT_KEYS.includes(sortBy)) {
    query.sortBy = sortBy;
    query.sortOrder = params.get('dir') === 'desc' ? 'desc' : 'asc';
  }
  // 1.0.14：parentPath（「同库全部表」筛选）经 URL 参数 parent 往返
  const parentPath = (params.get('parent') || '').trim();
  if (parentPath) {
    query.parentPath = parentPath;
  }
  return query;
}

export function serializeLocatorQuery(
  query: InfrastructureResourceQuery,
): URLSearchParams {
  const params = new URLSearchParams();
  const keyword = (query.keyword || '').trim();
  if (keyword) {
    params.set('q', keyword);
    if (query.matchMode && query.matchMode !== 'CONTAINS') {
      params.set('mode', query.matchMode);
    }
  }
  appendListParam(params, 'env', query.environments);
  appendListParam(params, 'product', query.productTypes);
  appendListParam(params, 'type', query.resourceTypes);
  appendListParam(params, 'structure', query.structureStatuses);
  appendListParam(params, 'health', query.locationHealth);
  appendListParam(params, 'source', query.sourceIds);
  if (query.parentPath) {
    params.set('parent', query.parentPath);
  }
  // Task 14 收敛：页码写回唯一入口 pageToParams（>1 落参 / <=1 删参，
  // 与 parseLocatorQuery 的 pageFromParams 解析互为对偶）。
  pageToParams(params, query.pageNum || 1);
  if (query.pageSize && query.pageSize !== DEFAULT_PAGE_SIZE) {
    params.set('size', String(query.pageSize));
  }
  // 二百四十四批 F：排序 URL 往返（非默认排序才落参，保持 URL 干净）
  if (query.sortBy && RL_SORT_KEYS.includes(query.sortBy)) {
    params.set('sort', query.sortBy);
    params.set('dir', query.sortOrder === 'desc' ? 'desc' : 'asc');
  }
  return params;
}

// B1: 跨页跳转的来源 path 带上当前完整筛选（q/mode/env/product/type/structure/health），
// 连接中心「返回资源」导航回本路径时，挂载懒初始化（parseLocatorQuery）即可原样恢复。
// 字面量路径与 crossModuleNav.RESOURCE_LOCATOR_PATH 同值：刻意保持 view 不反向依赖 nav 模块，
// 一致性由 crossModuleNav.test.ts 契约钉住。
export const locatorReturnPath = (query: InfrastructureResourceQuery): string => {
  const search = serializeLocatorQuery(query).toString();
  return search ? `/infrastructure/resource-locator?${search}` : '/infrastructure/resource-locator';
};

// D组 Task #17: 排障信息前置——把来源健康+验证摘要提到 overview tab，减少切 tab。
// 从 detail.scanStates 派生来源健康一行，从 detail.locations 的 lastVerifiedAt 派生验证结论。
// 与 sources tab 的完整表格互补：这里只给结论，细节仍在 sources tab。
export type ResourceHealthSummaryTone = 'success' | 'info' | 'warning' | 'error';

export interface ResourceHealthSummary {
  title: string;
  description: string;
  tone: ResourceHealthSummaryTone;
}

const formatScanTimestamp = (value: string | null | undefined): string => {
  if (!value) return '暂无记录';
  const parsed = Date.parse(value);
  if (!Number.isFinite(parsed)) return '暂无记录';
  return new Intl.DateTimeFormat('zh-CN', {
    year: 'numeric', month: '2-digit', day: '2-digit',
    hour: '2-digit', minute: '2-digit', hour12: false,
  }).format(parsed);
};

export const resourceSourceHealthSummary = (
  detail: InfrastructureResourceDetailVO,
): ResourceHealthSummary => {
  const scanStates = detail.scanStates;
  const locations = detail.locations;

  // 来源健康摘要
  if (scanStates.length === 0) {
    return {
      title: '暂无来源扫描记录',
      description: `该资源尚无来源扫描状态数据，请尝试${INFRA_TERMS.refreshSources}`,
      tone: 'info',
    };
  }

  const failed = scanStates.filter((s) => s.status === 'FAILED');
  const partial = scanStates.filter((s) => s.status === 'PARTIAL');
  const latestAttempt = scanStates
    .map((s) => s.lastAttemptAt)
    .filter((v): v is string => Boolean(v))
    .sort()
    .pop();

  let sourceHealthTitle: string;
  let sourceHealthTone: ResourceHealthSummaryTone;
  if (failed.length === scanStates.length) {
    // 全部深度扫描失败，但实例级资源已发现——用 warning 而非 error
    sourceHealthTitle = `${scanStates.length} 个来源的深度扫描未完成（实例已发现）`;
    sourceHealthTone = 'warning';
  } else if (failed.length > 0) {
    // 部分失败但有成功：降为 warning，不吓人
    sourceHealthTitle = `${scanStates.length - failed.length}/${scanStates.length} 个来源正常，${failed.length} 个失败`;
    sourceHealthTone = 'warning';
  } else if (partial.length > 0) {
    sourceHealthTitle = `${partial.length}/${scanStates.length} 个来源部分成功`;
    sourceHealthTone = 'warning';
  } else {
    sourceHealthTitle = `${scanStates.length} 个来源全部正常`;
    sourceHealthTone = 'success';
  }
  const timePart = latestAttempt ? ` · 最近扫描 ${formatScanTimestamp(latestAttempt)}` : '';

  // 验证摘要：从 locations 的 lastVerifiedAt 派生
  const verifiedLocations = locations.filter((l) => l.lastVerifiedAt);
  const totalLocations = locations.length;
  let verificationPart: string;
  if (totalLocations === 0) {
    verificationPart = '暂无物理位置';
  } else if (verifiedLocations.length === totalLocations) {
    verificationPart = `${totalLocations} 个位置均${INFRA_TERMS.verifiedReadonly}`;
  } else if (verifiedLocations.length === 0) {
    verificationPart = `${totalLocations} 个位置仅目录发现`;
  } else {
    verificationPart = `${verifiedLocations.length}/${totalLocations} 个位置${INFRA_TERMS.verifiedReadonly}`;
  }

  return {
    title: `${sourceHealthTitle}${timePart}`,
    description: `${verificationPart}；详情见「来源与审计」标签`,
    tone: sourceHealthTone,
  };
};

export const RESOURCE_SCAN_STAGES: ReadonlyArray<{ key: string; label: string }> = Object.freeze([
  { key: 'READ_TABLES', label: '读取表清单' },
  { key: 'READ_COLUMNS', label: '读取字段' },
  { key: 'READ_INDEXES', label: '读取索引' },
  { key: 'BUILD_FINGERPRINTS', label: '构建结构指纹' },
  { key: 'RECONCILE_CATALOG', label: '归并目录' },
]);

export const resourceScanStageLabel = (stage: string | null | undefined): string => {
  if (!stage) {
    return '准备中';
  }
  const found = RESOURCE_SCAN_STAGES.find((item) => stage.includes(item.key));
  return found ? found.label : stage;
};

// A1: 验证结论分档——返回计数决定 tone，杜绝「全部失败也弹成功」的假阳性。
// VO 无逐位置明细，warning/error 文案引导到连接中心定位失败位置（下一步可达）。
export type ResourceVerifyTone = 'success' | 'warning' | 'error' | 'info';

export interface ResourceVerifyOutcome {
  tone: ResourceVerifyTone;
  text: string;
}

export const resourceVerifyOutcome = (vo: {
  successCount: number;
  failedCount: number;
  timeoutCount: number;
  errorCode: string | null;
}): ResourceVerifyOutcome => {
  if (vo.errorCode) {
    return { tone: 'error', text: errorPresentation(vo.errorCode).message };
  }
  const total = vo.successCount + vo.failedCount + vo.timeoutCount;
  if (total === 0) {
    return { tone: 'info', text: '该资源没有可验证的位置' };
  }
  if (vo.failedCount === 0 && vo.timeoutCount === 0) {
    return {
      tone: 'success',
      text: `${INFRA_TERMS.verifyReadonly}通过，${vo.successCount} 个位置全部可达`,
    };
  }
  if (vo.successCount === 0) {
    return {
      tone: 'error',
      text: `全部位置不可达（${vo.failedCount} 失败 · ${vo.timeoutCount} 超时），建议到连接中心排查`,
    };
  }
  return {
    tone: 'warning',
    text: `部分位置不可达：${vo.successCount} 可达 · ${vo.failedCount} 失败 · ${vo.timeoutCount} 超时。可在连接中心定位失败位置`,
  };
};

// ---------- 1.0.5 DDL 卡片：SQL 高亮 tokenizer（自研轻量，零依赖） ----------

export interface SqlHighlightToken {
  text: string;
  kind: 'keyword' | 'type' | 'string' | 'comment' | 'number' | 'identifier' | 'plain';
}

const SQL_KEYWORDS = new Set([
  'CREATE', 'TABLE', 'CONSTRAINT', 'PRIMARY', 'KEY', 'FOREIGN', 'REFERENCES', 'UNIQUE',
  'CHECK', 'DEFAULT', 'NOT', 'NULL', 'INDEX', 'PARTITION', 'BY', 'RANGE', 'LIST', 'HASH',
  'INHERITS', 'WITH', 'TABLESPACE', 'COMMENT', 'ON', 'IS', 'GENERATED', 'ALWAYS',
  'IDENTITY', 'AS', 'EXISTS', 'TRIGGER', 'RULE', 'ENABLE', 'DISABLE', 'ACTION', 'DELETE',
  'UPDATE', 'CASCADE', 'SET', 'ENGINE', 'AUTO_INCREMENT', 'CHARACTER', 'CHARSET',
  'COLLATE', 'USING', 'BTREE', 'FULLTEXT', 'SPATIAL', 'VIEW', 'SELECT', 'FROM', 'WHERE',
  'AND', 'OR', 'IF', 'REPLACE', 'TEMPORARY', 'DO', 'INSTEAD', 'NOTHING', 'AFTER',
  'BEFORE', 'EACH', 'ROW', 'EXECUTE', 'FUNCTION', 'RETURNS', 'LANGUAGE', 'TRUE', 'FALSE',
]);

const SQL_TYPES = new Set([
  'bigint', 'int8', 'bigserial', 'serial8', 'serial', 'serial4', 'smallserial', 'int',
  'integer', 'int4', 'smallint', 'int2', 'text', 'varchar', 'char', 'character',
  'varying', 'numeric', 'decimal', 'real', 'float4', 'float8', 'timestamp', 'timestamptz',
  'date', 'time', 'timetz', 'boolean', 'bool', 'json', 'jsonb', 'uuid', 'bytea', 'money',
  'inet', 'cidr', 'interval', 'oid', 'regclass', 'name', 'xml', 'datetime', 'tinyint',
  'mediumint', 'longtext', 'mediumtext', 'tinytext', 'blob', 'longblob', 'binary',
  'varbinary', 'enum', 'year', 'unsigned', 'zerofill', 'double',
]);

function classifySqlWords(segment: string): SqlHighlightToken[] {
  const out: SqlHighlightToken[] = [];
  const re = /[A-Za-z_][A-Za-z0-9_$]*(?:\[\])?|\d+(?:\.\d+)?/g;
  let last = 0;
  let match: RegExpExecArray | null;
  while ((match = re.exec(segment)) !== null) {
    if (match.index > last) {
      out.push({ text: segment.slice(last, match.index), kind: 'plain' });
    }
    const word = match[0];
    const base = word.endsWith('[]') ? word.slice(0, -2) : word;
    let kind: SqlHighlightToken['kind'] = 'plain';
    if (/^\d+(\.\d+)?$/.test(base)) {
      kind = 'number';
    } else if (SQL_TYPES.has(base.toLowerCase())) {
      kind = 'type';
    } else if (SQL_KEYWORDS.has(base.toUpperCase())) {
      kind = 'keyword';
    }
    out.push({ text: word, kind });
    last = match.index + word.length;
  }
  if (last < segment.length) {
    out.push({ text: segment.slice(last), kind: 'plain' });
  }
  return out;
}

/**
 * DDL/SQL 高亮分词：注释（-- 与 块注释）与字符串（'' 转义）先切出；双引号标识符整段
 * plain（保留字作表名时不误标 keyword）；其余按词边界匹配关键字/类型表（大小写不敏感，
 * 输出保留原文大小写）。
 */
/**
 * JSON 高亮 tokenizer（Mapping/Settings 等定义文本，2026-09-02）。
 * 区分：键名（identifier）/字符串值（string）/数字（number）/true|false|null
 * （keyword）/结构符（plain）——复用 DDL token CSS，零新样式。
 * 自研轻量状态机：支持转义字符；非 JSON 尽量无害降级为 plain。
 */
export function jsonHighlightTokens(json: string): SqlHighlightToken[] {
  const tokens: SqlHighlightToken[] = [];
  let buffer = '';
  const flush = () => {
    if (buffer) {
      tokens.push({ text: buffer, kind: 'plain' });
      buffer = '';
    }
  };
  let i = 0;
  while (i < json.length) {
    const ch = json[i];
    if (ch === '"') {
      flush();
      let j = i + 1;
      while (j < json.length) {
        if (json[j] === '\\') {
          j += 2;
          continue;
        }
        if (json[j] === '"') {
          j += 1;
          break;
        }
        j += 1;
      }
      const raw = json.slice(i, j);
      let k = j;
      while (k < json.length && (json[k] === ' ' || json[k] === '\n' || json[k] === '\r' || json[k] === '\t')) {
        k += 1;
      }
      tokens.push({ text: raw, kind: json[k] === ':' ? 'identifier' : 'string' });
      i = j;
      continue;
    }
    if (/[0-9-]/.test(ch) && /[0-9]/.test(json[i + 1] ?? '')) {
      flush();
      let j = i + 1;
      while (j < json.length && /[0-9.eE+-]/.test(json[j])) {
        j += 1;
      }
      tokens.push({ text: json.slice(i, j), kind: 'number' });
      i = j;
      continue;
    }
    if (/[a-z]/.test(ch)) {
      flush();
      let j = i;
      while (j < json.length && /[a-z_]/.test(json[j])) {
        j += 1;
      }
      const word = json.slice(i, j);
      tokens.push({ text: word, kind: word === 'true' || word === 'false' || word === 'null' ? 'keyword' : 'plain' });
      i = j;
      continue;
    }
    buffer += ch;
    i += 1;
  }
  flush();
  return tokens;
}

export function sqlHighlightTokens(sql: string): SqlHighlightToken[] {
  const tokens: SqlHighlightToken[] = [];
  let buffer = '';
  const flush = () => {
    if (buffer) {
      tokens.push(...classifySqlWords(buffer));
      buffer = '';
    }
  };
  let i = 0;
  while (i < sql.length) {
    const ch = sql[i];
    if (ch === '-' && sql[i + 1] === '-') {
      flush();
      let end = sql.indexOf('\n', i);
      if (end < 0) end = sql.length;
      tokens.push({ text: sql.slice(i, end), kind: 'comment' });
      i = end;
      continue;
    }
    if (ch === '/' && sql[i + 1] === '*') {
      flush();
      const close = sql.indexOf('*/', i + 2);
      const end = close < 0 ? sql.length : close + 2;
      tokens.push({ text: sql.slice(i, end), kind: 'comment' });
      i = end;
      continue;
    }
    if (ch === '`') {
      // MySQL 反引号标识符（字段/表名）独立着色——字段名是 DDL 的高频视觉锚点
      flush();
      const close = sql.indexOf('`', i + 1);
      const end = close < 0 ? sql.length : close + 1;
      tokens.push({ text: sql.slice(i, end), kind: 'identifier' });
      i = end;
      continue;
    }
    if (ch === "'" || ch === '"') {
      flush();
      const quote = ch;
      let j = i + 1;
      while (j < sql.length) {
        if (sql[j] === quote) {
          if (sql[j + 1] === quote) { j += 2; continue; }
          j += 1;
          break;
        }
        j += 1;
      }
      tokens.push({ text: sql.slice(i, j), kind: quote === "'" ? 'string' : 'plain' });
      i = j;
      continue;
    }
    buffer += ch;
    i += 1;
  }
  flush();
  return tokens;
}

/**
 * 表数据量估算的**展示文案**（2026-11-24）。
 *
 * <p>为什么单独抽出来：这段文案的每一个字都是口径的一部分——
 * <ul>
 *   <li>必须带「约」：`estimatedRows` 来自 statistics 目录（MySQL TABLE_ROWS /
 *       PG reltuples）的采样估算，**不是 COUNT(*) 精确值**；</li>
 *   <li>null 必须显示「行数不可得」：把「统计不可得」写成 0 行，用户会以为表是空的。</li>
 * </ul>
 * 内联在 JSX 里时这两条只能靠肉眼守，抽成纯函数后可被单测钉住。
 */
export const tableRowEstimateText = (estimatedRows: number | null | undefined): string => (
  typeof estimatedRows === 'number' && Number.isFinite(estimatedRows)
    ? `约 ${estimatedRows.toLocaleString()} 行`
    : '行数不可得'
);
