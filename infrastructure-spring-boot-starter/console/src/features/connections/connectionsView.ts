import type {
  InfrastructureConnectionQuery,
  InfrastructureConnectionVO,
  InfrastructureVerificationHistoryResultVO,
} from '../../api/infrastructure';
import {
  canBatchExportCredentials,
  canCopySafeCoordinates,
  canVerifyConnection,
  connectionConnectivityLabel,
  connectionHealthReasonText,
  connectionProviderLabel,
  isWritableSecretUiBlocked,
} from './connectionCapabilities.ts';
import { isProductionDomain } from './environmentDomains.ts';
import { formatDateTime } from '../../utils/datetime.ts';

export type ConnectionStatusMode = 'all' | 'ready' | 'attention';
export type ConnectionWorkbenchMode = 'all' | 'usable' | 'metadata' | 'parseFailed'
  | 'unrecognized' | 'policyRestricted' | 'readWrite' | 'prodReadOnly'
  | 'unreachable' | 'notVerified';

const PRODUCT_LABELS: Record<string, string> = {
  MYSQL: 'MySQL',
  POLARDB_MYSQL: 'PolarDB MySQL',
  POSTGRESQL: 'PostgreSQL',
  POLARDB_POSTGRESQL: 'PolarDB PostgreSQL',
  REDIS: 'Redis',
  ELASTICSEARCH: 'Elasticsearch',
  KAFKA: 'Kafka',
  ROCKETMQ: 'RocketMQ',
  RABBITMQ: 'RabbitMQ',
  ORACLE: 'Oracle',
  SQLSERVER: 'SQL Server',
  MILVUS: 'Milvus',
  OSS: 'OSS',
  CANAL: 'Canal',
  KETTLEPACK: 'KettlePack',
  DINGTALK: '钉钉',
  UNKNOWN: '未识别',
};

const CATEGORY_LABELS: Record<string, string> = {
  DATABASE: '数据库',
  CACHE: '缓存',
  SEARCH: '搜索',
  MESSAGE_QUEUE: '消息队列',
  OBJECT_STORAGE: '对象存储',
  DATA_PIPELINE: '数据管道',
  INTEGRATION: '外部集成',
  COORDINATION: '协调服务',
  UNKNOWN: '未识别',
};

const STATUS_LABELS: Record<string, string> = {
  SUCCESS: '解析完成',
  METADATA_ONLY: '仅元数据',
  ERROR: '配置需处理',
  UNKNOWN: '尚未识别',
};

const SECRET_STATE_LABELS: Record<string, string> = {
  AVAILABLE: '凭据可用',
  MISSING: '未找到凭据',
  ENCRYPTED: '密文待解',
  EXTERNAL_REFERENCE: '外部引用',
  UNSUPPORTED: '不开放凭据',
};

const STATUS_DESCRIPTIONS: Record<string, string> = {
  SUCCESS: '配置已安全解析，可查看脱敏连接信息',
  METADATA_ONLY: '产品已识别，仅展示安全元数据',
  ERROR: '配置已发现，但关键连接字段无法安全解析',
  UNKNOWN: '配置已发现，产品类型尚未识别',
};

const REQUIRED_FIELD_SUMMARIES: Record<string, string> = {
  OSS: '缺少 OSS endpoint、Bucket 或访问标识',
  RABBITMQ: '缺少 RabbitMQ host 或 addresses',
};

const DETAIL_LABELS: Record<string, string> = {
  url: '连接地址',
  username: '账号',
  roHost: '只读端点',
  roUser: '只读账号',
  credentialMode: '凭据模式',
  nodes: '节点',
  protocol: '协议',
  namespace: '命名空间',
  accessKey: '访问标识',
  endpointHost: '端点主机',
  port: '端口',
  proxyPort: '代理端口',
  attuPort: 'Attu 端口',
  collectionName: 'Collection',
  partitionName: 'Partition',
  rwUser: '读写账号',
  bucket: 'Bucket',
  integrationType: '集成类型',
};

const isSourceRefreshFailureSnapshot = (record: InfrastructureConnectionVO) => record.stale === true;

const isConnectionParseFailure = (record: InfrastructureConnectionVO) => (
  !isSourceRefreshFailureSnapshot(record)
  && record.parseStatus === 'ERROR'
);

const isConnectionUnrecognized = (record: InfrastructureConnectionVO) => (
  !isSourceRefreshFailureSnapshot(record)
  && !isConnectionParseFailure(record)
  && (
    record.parseStatus === 'UNKNOWN'
    || record.productType === 'UNKNOWN'
    || !record.architectureType
  )
);

const isConnectionPolicyRestricted = (record: InfrastructureConnectionVO) => (
  !isSourceRefreshFailureSnapshot(record)
  && !isConnectionParseFailure(record)
  && !isConnectionUnrecognized(record)
  && record.accessMode === 'RESTRICTED'
);

const BLOCKED_DIRECT_USE_STATUSES = new Set([
  'AUTH_FAILED',
  'PERMISSION_LIMITED',
  'UNREACHABLE',
  'POLICY_BLOCKED',
  'UNSUPPORTED',
]);

// 2026-11-14：原为本地枚举 ['prd','prod','production']，与后端 fail-closed 白名单不同向——
// staging / prod1 会被判非生产，从而跳过「生产连接必须持有未过期仅观察权证明」这个前置条件。
// 统一到唯一实现（见 environmentDomains.ts）。
const isProductionConnection = (record: InfrastructureConnectionVO) => (
  isProductionDomain(record.environment)
);

export interface ConnectionProductionBadge {
  label: string;
  tone: 'warning' | 'error';
  tooltip: string;
}

/**
 * 生产连接的安全可见性徽标。红线：生产连接永不暴露写凭据、永不写入——这条规则
 * 必须在行内一眼可见，而不是藏在权限证明列（tone=default 时不渲染）或抽屉标题里。
 * 分两档：只读/仅查询的生产连接给温和的「只读观测」警示；含写权限或未知权限
 * （READ_WRITE / RESTRICTED / PRODUCTION_SECRET_BLOCKED）给最强的「禁止写入」红灯。
 * 非生产一律 null，不渲染（避免全表噪声）。
 */
export const connectionProductionBadge = (
  record: InfrastructureConnectionVO,
): ConnectionProductionBadge | null => {
  if (!isProductionConnection(record)) {
    return null;
  }
  const writeCapable = record.accessMode === 'READ_WRITE'
    || record.accessMode === 'RESTRICTED'
    || record.reasonCode === 'PRODUCTION_SECRET_BLOCKED';
  if (writeCapable) {
    return {
      label: '禁止写入',
      tone: 'error',
      tooltip: '生产连接含写权限凭据：凭据永不展示、复制或导出，平台亦不执行任何写入',
    };
  }
  return {
    label: '只读观测',
    tone: 'warning',
    tooltip: '生产环境：平台仅只读观测，不执行写入，也不展示写凭据',
  };
};

// CONN-14：生产连接的“可直接使用”还必须持有未过期的仅观察权限证明，
// 证明过期后后端会回退为 UNPROVEN，前端不自行推断证明有效性。
const hasUsablePermissionProof = (record: InfrastructureConnectionVO) => (
  !isProductionConnection(record)
  || record.permissionProofStatus === 'PROVEN_OBSERVE_ONLY'
);

export const isDirectlyUsableConnection = (record: InfrastructureConnectionVO) => (
  !record.stale
  && record.parseStatus === 'SUCCESS'
  && ['READ_WRITE', 'READ_ONLY', 'QUERY_ONLY'].includes(record.accessMode)
  && !BLOCKED_DIRECT_USE_STATUSES.has(record.connectivityStatus)
  && hasUsablePermissionProof(record)
  && (
    (
      record.allowedActions.includes('COPY_CONNECTION')
      && record.allowedCopyFormats.length > 0
    )
    || (
      record.allowedActions.includes('REVEAL_SECRET')
      && record.allowedRevealFields.length > 0
    )
  )
);

export const preferredConnectionCopyFormat = (record: InfrastructureConnectionVO) => {
  if (
    !isDirectlyUsableConnection(record)
    || !record.allowedActions.includes('COPY_CONNECTION')
  ) {
    return null;
  }
  const accessProperties = record.accessMode === 'READ_ONLY'
    ? 'READ_ONLY_PROPERTIES'
    : 'READ_WRITE_PROPERTIES';
  const priority = [
    accessProperties,
    'CLIENT_PROPERTIES',
    'CONNECTION_PROPERTIES',
    'USERNAME_PASSWORD',
    'CONNECTION_URL',
    'SASL_PASSWORD',
    'PASSWORD',
    'API_KEY',
    'SECRET_KEY',
  ];
  return priority.find((format) => record.allowedCopyFormats.includes(format))
    || record.allowedCopyFormats[0]
    || null;
};

export const canReveal = (record: InfrastructureConnectionVO, field: string) =>
  record.allowedRevealFields.includes(field);

export const canCopy = (record: InfrastructureConnectionVO, format: string) =>
  record.allowedCopyFormats.includes(format);

export const summarizeConnections = (records: InfrastructureConnectionVO[]) => ({
  total: records.length,
  sources: new Set(records.map((record) => record.instanceName || record.instanceId)).size,
  ready: records.filter((record) => record.parseStatus === 'SUCCESS').length,
  metadataOnly: records.filter((record) => record.parseStatus === 'METADATA_ONLY').length,
  issues: records.filter((record) => (
    !isSourceRefreshFailureSnapshot(record)
    &&
    record.parseStatus !== 'SUCCESS' && record.parseStatus !== 'METADATA_ONLY'
  )).length,
});

export const sourceHealthWarningMessage = (
  unavailableSourceCount: number,
  issueCount: number,
  warning: string | null,
) => {
  const parts: string[] = [];
  if (unavailableSourceCount > 0) {
    parts.push(`${unavailableSourceCount} 个来源不可用`);
  }
  if (issueCount > 0) {
    parts.push(`${issueCount} 条连接需要处理`);
  }
  if (warning?.trim()) {
    parts.push(warning.trim());
  }
  return parts.join(' · ');
};

export const shouldShowSourceHealthBanner = (
  availableSourceCount: number,
  configuredSourceCount: number,
) => configuredSourceCount > 0 && availableSourceCount < configuredSourceCount;

export const summarizeConnectionWorkbench = (records: InfrastructureConnectionVO[]) => ({
  total: records.length,
  directlyUsable: records.filter(isDirectlyUsableConnection).length,
  metadataOnly: records.filter((record) => record.accessMode === 'METADATA_ONLY').length,
  parseFailed: records.filter(isConnectionParseFailure).length,
  stale: records.filter(isSourceRefreshFailureSnapshot).length,
  unrecognized: records.filter(isConnectionUnrecognized).length,
  policyRestricted: records.filter(isConnectionPolicyRestricted).length,
  readWrite: records.filter((record) => record.accessMode === 'READ_WRITE').length,
  approvedProductionReadOnly: records.filter((record) => (
    ['prd', 'prod', 'production'].includes((record.environment || '').toLowerCase())
    && record.accessMode === 'READ_ONLY'
    && canBatchExportCredentials(record)
  )).length,
  unreachable: records.filter((record) => record.connectivityStatus === 'UNREACHABLE').length,
  notVerified: records.filter((record) => (
    record.connectivityStatus === 'NOT_VERIFIED' && canVerifyConnection(record)
  )).length,
});

export const connectionVerificationPresentation = (record: InfrastructureConnectionVO) => {
  if (record.stale) {
    return {
      label: '等待新快照',
      description: '当前记录来自旧快照，刷新来源后才能执行只读验证',
      color: 'warning' as const,
    };
  }
  if (record.reasonCode === 'ENVIRONMENT_NOT_CONFIGURED') {
    return {
      label: '环境未配置',
      description: connectionHealthReasonText(record),
      color: 'default' as const,
    };
  }
  if (record.parseStatus !== 'SUCCESS') {
    return {
      label: '配置待处理',
      description: connectionHealthReasonText(record) || '先完成连接解析，再执行只读验证',
      color: 'warning' as const,
    };
  }
  if (!canVerifyConnection(record)) {
    return {
      label: '暂不支持验证',
      description: connectionHealthReasonText(record) || '该类型暂未接入安全只读验证',
      color: 'default' as const,
    };
  }
  return null;
};

export const verificationHistoryPresentation = (
  status: InfrastructureVerificationHistoryResultVO['status'],
  _reasonCode: string | null,
  recordCount: number,
) => {
  if (status === 'NOT_CONFIGURED') {
    return {
      kind: 'warning' as const,
      title: '验证审计未配置',
      description: '实时只读验证仍可使用，但结论暂时无法跨重启恢复',
    };
  }
  if (status === 'STORAGE_UNAVAILABLE' || status === 'DISABLED') {
    return {
      kind: 'warning' as const,
      title: '验证历史暂不可用',
      description: '实时只读验证不受影响，请稍后重试历史查询',
    };
  }
  if (recordCount === 0) {
    return {
      kind: 'empty' as const,
      title: '暂无验证历史',
      description: '当前连接还没有可复用的只读验证结论',
    };
  }
  return {
    kind: 'ready' as const,
    title: `${recordCount} 条近期验证记录`,
    description: '历史结论仅表示记录时间点的只读探测结果',
  };
};

export const summarizeConnectionVerification = (records: InfrastructureConnectionVO[]) => ({
  verified: records.filter((record) => !['NOT_VERIFIED', 'VERIFYING'].includes(
    record.connectivityStatus,
  )).length,
  notVerified: records.filter((record) => (
    record.connectivityStatus === 'NOT_VERIFIED' && canVerifyConnection(record)
  )).length,
  verifying: records.filter((record) => record.connectivityStatus === 'VERIFYING').length,
  reachable: records.filter((record) => record.connectivityStatus === 'REACHABLE').length,
  unreachable: records.filter((record) => record.connectivityStatus === 'UNREACHABLE').length,
  authFailed: records.filter((record) => record.connectivityStatus === 'AUTH_FAILED').length,
  permissionLimited: records.filter(
    (record) => record.connectivityStatus === 'PERMISSION_LIMITED',
  ).length,
  policyBlocked: records.filter((record) => record.connectivityStatus === 'POLICY_BLOCKED').length,
  unsupported: records.filter((record) => (
    record.connectivityStatus === 'UNSUPPORTED'
    || (
      record.connectivityStatus === 'NOT_VERIFIED'
      && !record.stale
      && record.parseStatus === 'SUCCESS'
      && !canVerifyConnection(record)
    )
  )).length,
});

export interface ConnectionVerificationTally {
  reachable: number;
  failed: number;
  pending: number;
}

/**
 * 验证覆盖的三分口径：可达 / 失败 / 待验证。失败结论（UNREACHABLE/AUTH_FAILED）
 * 不计入「可达」分子——那是失败不是覆盖；权限受限/策略阻止/不支持/验证中等
 * 尚未得出可达结论的一律归「待验证」。
 */
export const connectionVerificationTally = (
  records: InfrastructureConnectionVO[],
): ConnectionVerificationTally => {
  const summary = summarizeConnectionVerification(records);
  const failed = summary.unreachable + summary.authFailed;
  return {
    reachable: summary.reachable,
    failed,
    pending: Math.max(0, records.length - summary.reachable - failed),
  };
};

export interface ConnectionRefreshHintInput {
  sessionExpired: boolean;
  socketConnected: boolean;
  longJobActive: boolean;
  snapshotExpired: boolean;
}

/**
 * 健康带「刷新来源」按钮的禁用归因。按钮始终可见，hint 必须说出当前真实的
 * 禁用原因——会话失效 / 通道未连接 / 任务执行中 / 快照已过期 / 正常五档。
 * 会话失效最高优先级：token 已清，重连等一切恢复路径均必败，必须指向回门户
 * 重进，不承诺永不发生的恢复（与 connectionBatchActionBlockedReason 同纪律）。
 */
export const connectionRefreshHint = (input: ConnectionRefreshHintInput): string => {
  if (input.sessionExpired) {
    return '门户会话已失效，请回到门户重新进入本控制台';
  }
  if (!input.socketConnected) {
    return '实时通道正在连接，恢复后才能刷新来源';
  }
  if (input.longJobActive) {
    return '已有基础设施任务正在执行，完成后才能刷新来源';
  }
  if (input.snapshotExpired) {
    return '快照已过期，刷新来源生成新快照';
  }
  return '重新读取来源并发布新快照';
};

export const filterConnectionsByWorkbenchMode = (
  records: InfrastructureConnectionVO[],
  mode: ConnectionWorkbenchMode,
) => {
  if (mode === 'usable') {
    return records.filter(isDirectlyUsableConnection);
  }
  if (mode === 'metadata') {
    return records.filter((record) => record.accessMode === 'METADATA_ONLY');
  }
  if (mode === 'parseFailed') {
    return records.filter(isConnectionParseFailure);
  }
  if (mode === 'unrecognized') {
    return records.filter(isConnectionUnrecognized);
  }
  if (mode === 'policyRestricted') {
    return records.filter(isConnectionPolicyRestricted);
  }
  if (mode === 'readWrite') {
    return records.filter((record) => record.accessMode === 'READ_WRITE');
  }
  if (mode === 'prodReadOnly') {
    return records.filter((record) => (
      ['prd', 'prod', 'production'].includes((record.environment || '').toLowerCase())
      && record.accessMode === 'READ_ONLY'
      && canBatchExportCredentials(record)
    ));
  }
  if (mode === 'unreachable') {
    return records.filter((record) => record.connectivityStatus === 'UNREACHABLE');
  }
  if (mode === 'notVerified') {
    return records.filter((record) => (
      record.connectivityStatus === 'NOT_VERIFIED' && canVerifyConnection(record)
    ));
  }
  return records;
};

export const buildSafeNacosCoordinates = (records: InfrastructureConnectionVO[]) => {
  const coordinates = records
    .filter((record) => (
      canCopySafeCoordinates(record)
      && Boolean(record.nacosServerAddress)
      && Boolean(record.namespaceId)
      && Boolean(record.group)
      && Boolean(record.dataId)
    ))
    .map((record) => ({
      nacosServerAddress: record.nacosServerAddress,
      namespaceId: record.namespaceId,
      namespaceName: record.namespaceName,
      group: record.group,
      dataId: record.dataId,
    }));
  return {
    text: JSON.stringify(coordinates, null, 2),
    copiedCount: coordinates.length,
    excludedCount: records.length - coordinates.length,
  };
};

export const filterConnectionsByMode = (
  records: InfrastructureConnectionVO[],
  mode: ConnectionStatusMode,
) => {
  if (mode === 'ready') {
    return records.filter((record) => record.parseStatus === 'SUCCESS');
  }
  if (mode === 'attention') {
    return records.filter((record) => (
      record.parseStatus !== 'SUCCESS' && record.parseStatus !== 'METADATA_ONLY'
    ));
  }
  return records;
};

// 参数接受 nullish：工具栏契约以 ConnectionLabelOf 形状使用它（原声明过窄导致接不上）
export const connectionProductLabel = (value: string | null | undefined) =>
  PRODUCT_LABELS[value as string] || value || '-';

// 后端的 displayName 一度优先取 Nacos 实例名，而一个实例下挂着上百条配置：当前快照实测
// 483 条连接只有 17 个不同的 displayName，其中 5 个值覆盖 459 条，于是 sticky 主标识列
// 一屏 20 行长得一模一样，用户只能横向滚动到第 9 列的 Data ID 才知道自己在看哪条连接。
// 后端已改为按配置命名，前端不能只依赖那一侧：标识列自己也从 dataId 推导主标识，
// 并把所属实例放到次行当上下文；两行相同时不重复输出。
const CONFIG_NAME_SUFFIXES = ['.properties', '.yaml', '.yml', '.json', '.xml', '.txt'];

const stripConfigSuffix = (value: string) => {
  const lowered = value.toLowerCase();
  const suffix = CONFIG_NAME_SUFFIXES.find(
    (item) => lowered.length > item.length && lowered.endsWith(item),
  );
  return suffix ? value.slice(0, value.length - suffix.length) : value;
};

// 实测当前快照的 483 条连接：只用配置名只能分出 104 组，476 条仍与同名兄弟撞车；
// 加上实例名降到 10 条；再加 namespace 才是 483 条全唯一。两个维度都不能省：同一个
// 实例下挂着多个 namespace，同一个 namespace 也被多个实例复用。再加 group 则没有
// 额外区分度，所以坐标到 namespace 为止。
export interface ConnectionSourceCoordinateInput {
  instanceName?: string | null;
  instanceId?: string | null;
  namespaceName?: string | null;
  namespace?: string | null;
}

export const connectionSourceCoordinate = (source: ConnectionSourceCoordinateInput) => {
  const instance = (source.instanceName || source.instanceId || '').trim();
  const namespace = (source.namespaceName || source.namespace || '').trim();
  if (!instance) {
    return namespace;
  }
  if (!namespace || namespace === instance) {
    return instance;
  }
  return `${instance} / ${namespace}`;
};

export const connectionPrimaryName = (record: InfrastructureConnectionVO) => (
  stripConfigSuffix((record.dataId || '').trim())
  || (record.displayName || '').trim()
  || '未命名连接'
);

// 坐标行并不花额外行高（实测带不带它都是 65px，Provider / Nacos 实例 / Data ID
// 本来就是双行单元格），但它的内容与右侧“Nacos 实例”“Namespace”两列逐字重复：
// 宽视口下同一个值同时出现在三处。所以只给“本页真的有同名兄弟”的行输出坐标，
// 次行出现本身就成为“这行需要看坐标才能分清”的信号；窄视口下右侧两列被横向
// 滚出时，sticky 标识列的次行也是唯一的区分线索。
export const connectionRowIdentityResolver = (
  records: readonly InfrastructureConnectionVO[],
) => {
  const nameCounts = new Map<string, number>();
  records.forEach((record) => {
    const name = connectionPrimaryName(record);
    nameCounts.set(name, (nameCounts.get(name) || 0) + 1);
  });
  return (record: InfrastructureConnectionVO) => {
    const primary = connectionPrimaryName(record);
    const coordinate = connectionSourceCoordinate(record);
    const hasSameNamedSibling = (nameCounts.get(primary) || 0) > 1;
    // 副行只在同名兄弟时渲染（消歧信息）；恒渲染会让它与右侧实例/Namespace 列
    // 三处逐字重复。代价是缺副行的行矮 24px（2.0.49 行高统一纪律的例外，
    // 有意保留——信息纪律优先于个别行参差）。
    return {
      primary,
      secondary: hasSameNamedSibling && coordinate && coordinate !== primary
        ? coordinate
        : '',
    };
  };
};

// 名称和 ID 相同时再输出一行“ID: xxx”，只是把同一个值念两遍，占掉一行却不增加信息。
export const connectionNamespaceIdentity = (record: InfrastructureConnectionVO) => {
  const name = (record.namespaceName || record.namespace || '').trim();
  const id = (record.namespaceId || '').trim();
  return {
    primary: name || id || '-',
    secondary: id && id !== name ? `ID: ${id}` : '',
  };
};

// Single source of truth for the workbench mode wording. It is both the KPI label and the
// name the empty state has to quote, and the readWrite wording carries SAFE-01/02/03
// meaning, so it must not exist in two places that can drift apart.
const WORKBENCH_MODE_LABELS: Record<ConnectionWorkbenchMode, string> = {
  all: '连接总数',
  usable: '可直接获取',
  metadata: '仅元数据',
  parseFailed: '解析失败',
  unrecognized: '未识别类型',
  policyRestricted: '策略受限',
  readWrite: '凭据含写权限',
  prodReadOnly: '生产只读',
  unreachable: '已确认不可达',
  notVerified: '待验证',
};

export const connectionWorkbenchModeLabel = (
  mode: ConnectionWorkbenchMode,
) => WORKBENCH_MODE_LABELS[mode];

// An empty table used to say only “没有找到匹配的连接”. That collapsed three situations with
// opposite next steps: no snapshot exists yet, the snapshot really is empty, or the user
// filtered every row out -- and because the ten overview counters also drop to 0, nothing
// on screen told them which one they were looking at.
const QUERY_FIELD_LABELS: Record<string, string> = {
  regions: '地域',
  instances: 'Nacos 实例',
  namespaces: 'Namespace',
  groups: 'Group',
  categories: '分类',
  productTypes: '产品',
  environments: '环境',
  providerTypes: 'Provider',
  architectureTypes: '架构',
  accessModes: '访问模式',
  parseStatuses: '解析状态',
  connectivityStatuses: '连通状态',
  credentialStatuses: '凭据状态',
  exportFormats: '导出格式',
};

/**
 * keyword 住在同一个 query 对象里，但空状态文案已经单独点名了它，
 * 所以这里必须排除，否则只搜一个关键词也会报“1 个筛选项”。
 */
export const activeConnectionFilterLabels = (
  query: InfrastructureConnectionQuery,
): string[] => Object.entries(query as Record<string, unknown>)
  .filter(([field, value]) => field !== 'keyword' && (
    Array.isArray(value) ? value.length > 0 : Boolean(value)
  ))
  .map(([field]) => QUERY_FIELD_LABELS[field] || field);

export interface ConnectionOverviewScope {
  scoped: boolean;
  label: string;
  hint: string;
}

/**
 * 概览 KPI 描述的是「当前筛选范围内」的连接，还是整个快照？联动体验需要把这个 scoping
 * 讲清楚，否则用户改了环境/产品筛选后，看到“可用”数量变化却不知道为什么。
 */
export const connectionOverviewScope = (
  query: InfrastructureConnectionQuery,
): ConnectionOverviewScope => {
  const filters = activeConnectionFilterLabels(query);
  if (!filters.length) {
    return { scoped: false, label: '全部快照', hint: '当前概览统计整个连接快照' };
  }
  return {
    scoped: true,
    label: filters.join('、'),
    hint: `当前概览统计「${filters.join('、')}」范围内的连接`,
  };
};

export interface ConnectionOverviewConclusionInput {
  total: number;
  directlyUsable: number;
  notVerified: number;
  unreachable: number;
  parseFailed?: number;
  metadataOnly?: number;
  stale?: number;
}

/**
 * 给产品/业务角色一句话自然语言结论：无需从多列数字里自行聚合即可得到「可用率、待验证、不可达」。
 * 不可达与待验证并列时，明确说明「待验证≠不可达」，避免产品误把待验证读成故障（finding #17）。
 * 数据驱动补充：解析失败与仅元数据是两类「需要人工管」的状态——占比 4% 起开始点名，避免用户扫完 288 条才发现。
 */
export const connectionOverviewConclusion = (
  input: ConnectionOverviewConclusionInput,
): string => {
  if (!input.total) {
    return '当前快照尚未生成连接，刷新来源后即可看到。';
  }
  const rate = Math.round((input.directlyUsable / input.total) * 100);
  const parts = [
    `当前快照共 ${input.total} 条连接`,
    `可直接复用 ${input.directlyUsable} 条（${rate}%）`,
  ];
  if (input.notVerified) {
    parts.push(`待验证 ${input.notVerified} 条（待验证≠不可达）`);
  }
  if (input.parseFailed) {
    parts.push(`解析失败 ${input.parseFailed} 条，需处理来源配置`);
  }
  if (input.metadataOnly) {
    parts.push(`仅元数据 ${input.metadataOnly} 条（来源未授予凭据能力）`);
  }
  if (input.stale) {
    parts.push(`来源刷新失败 ${input.stale} 条，使用上次成功结果`);
  }
  if (input.unreachable) {
    parts.push(`已确认不可达 ${input.unreachable} 条`);
  }
  return parts.join('，') + '。';
};

/*
 * 空态动作清单（2026-11-22 波14 W-A5 空态指路）：纯数据枚举，按钮渲染在
 * ConnectionsTable 空态槽（跳转/任务回调由页面注入或组件自持导航）。
 * - 'refresh-sources'：no-snapshot 空态——本页「刷新来源」动线（读码确认：资源页
 *   RefreshSourceDrawer 由页内 state 开合、无 URL 深链入口，连接页自有
 *   startLongJob('REFRESH') 才是可达动线，不跨页跳）。
 * - 'open-sources'：快照在但零连接——「确认来源是否已配置」的落点是接入与规则页
 *   （buildSourcesUrl 既有构造器）。
 */
export type ConnectionEmptyAction = 'refresh-sources' | 'open-sources';

export interface ConnectionEmptyState {
  title: string;
  description: string;
  canReset: boolean;
  /** 空态补充动作（无动作/加载失败/筛选空态不带——筛选空态已有「清除全部筛选」主出口）。 */
  actions?: ConnectionEmptyAction[];
}

export const connectionEmptyState = (input: {
  snapshotVersion: string;
  keyword: string;
  activeFilterCount: number;
  activeFilterLabels?: string[];
  listLoadFailed?: boolean;
}): ConnectionEmptyState => {
  // E2: 加载失败时空态让位给错误位——不再同时讲「加载失败」与「尚未生成快照」两种叙事。
  if (input.listLoadFailed) {
    return {
      title: '连接数据未加载',
      description: '列表加载失败，请使用上方错误提示中的「重新加载」。',
      canReset: false,
    };
  }
  if (!input.snapshotVersion) {
    return {
      title: '尚未生成连接快照',
      description: '刷新来源后即可看到已发现的连接；刷新期间可以留在本页等待。',
      canReset: false,
      actions: ['refresh-sources'],
    };
  }
  const conditions: string[] = [];
  if (input.keyword) conditions.push(`关键词“${input.keyword}”`);
  const filterLabels = (input.activeFilterLabels || []).filter(Boolean);
  if (filterLabels.length) {
    // “2 个条件”让用户自己去翻是哪两个；点名才能直接告诉他放宽哪一个。
    conditions.push(`条件 ${filterLabels.join(' + ')}`);
  } else if (input.activeFilterCount > 0) {
    conditions.push(`${input.activeFilterCount} 个条件`);
  }
  if (!conditions.length) {
    return {
      title: '当前快照没有发现任何连接',
      description: '请确认来源是否已配置且可用，或刷新来源重新发现。',
      canReset: false,
      actions: ['open-sources'],
    };
  }
  return {
    title: '当前筛选条件下没有连接',
    description: `已生效：${conditions.join('、')}。上方概览计数也会随筛选一起归零，重置筛选即可回到完整快照。`,
    canReset: true,
  };
};

export const connectionCategoryLabel = (value: string) => CATEGORY_LABELS[value] || value || '-';

export const connectionStatusLabel = (value: string | null | undefined) =>
  STATUS_LABELS[value as string] || value || '-';

export const connectionRecordStatusLabel = (record: InfrastructureConnectionVO) => (
  isSourceRefreshFailureSnapshot(record)
    ? '来源旧快照'
    : record.reasonCode === 'ENVIRONMENT_NOT_CONFIGURED'
      ? '环境未配置'
      : connectionStatusLabel(record.parseStatus)
);

export const connectionPrincipalSummary = (record: InfrastructureConnectionVO) => {
  if (record.reasonCode === 'ENVIRONMENT_NOT_CONFIGURED') {
    return '不适用';
  }
  return record.principalSummary?.trim() || '未提供账号';
};

export const connectionSecretStateLabel = (value: string, parseStatus?: string) => {
  if (parseStatus === 'ERROR' || parseStatus === 'UNKNOWN') {
    return '凭据不可用';
  }
  return SECRET_STATE_LABELS[value] || value || '-';
};

export const connectionResolutionSummary = (record: InfrastructureConnectionVO) => {
  if (record.reasonCode === 'REQUIRED_FIELDS_MISSING') {
    return REQUIRED_FIELD_SUMMARIES[record.productType]
      || connectionHealthReasonText(record);
  }
  return connectionHealthReasonText(record) || connectionStatusDescription(record);
};

// Plan2-B3 主行四槽位之三：健康槽。HEALTHY 行 silent=true——主行不渲染任何状态元素
// （健康即沉默的机械守卫：connectionsView 测试与页面契约两侧钉死，谁给健康行加状态谁红）。
// 异常行：一句人话（B2 两种 null 契约）+ healthNextAction 单个修复按钮（不是藏进 ⋯）。
// quiet 档（2.0.53 降噪）：UNKNOWN（未验证/不适用）是量大时的**主导状态**（实测 298 行
// 里 265 行 UNKNOWN）——主导状态若与真异常同级着色，色带就不再携带信息，整表退化成
// 警告墙。quiet 行不染色，健康格缩为一枚弱化徽标（人话进 tooltip），注意力让给
// DEGRADED/BLOCKED。非 quiet 路径不带 quiet 键（deepEqual 契约按完整形状断言）。
export interface ConnectionHealthRowPresentation {
  silent: boolean;
  tone: 'warning' | 'error';
  text: string;
  action: { code: string; label: string } | null;
  quiet?: boolean;
}

export const connectionHealthRowPresentation = (
  record: Pick<InfrastructureConnectionVO,
    'healthState' | 'reasonCode' | 'healthReasonText' | 'healthNextAction' | 'healthNextActionLabel'>,
): ConnectionHealthRowPresentation => {
  const healthy = record.healthState
    ? record.healthState === 'HEALTHY'
    : !record.reasonCode;
  if (healthy) {
    return { silent: true, tone: 'warning', text: '', action: null };
  }
  if (record.healthState === 'UNKNOWN') {
    return {
      silent: false,
      tone: 'warning',
      text: connectionHealthReasonText(record),
      action: null,
      quiet: true,
    };
  }
  const code = record.healthNextAction || null;
  const label = record.healthNextActionLabel || null;
  return {
    silent: false,
    tone: record.healthState === 'BLOCKED' ? 'error' : 'warning',
    text: connectionHealthReasonText(record),
    action: code && label ? { code, label } : null,
  };
};

// Plan2-B4：facet 占比横条的渲染层钳制。后端刻意不钳制 share（把不一致藏起来
// 而非暴露出来是后端的红线），钳制是渲染层职责：record_count 与 facet 重算是
// 同一事务内两处独立写入，瞬时不一致会让 share>1，横条越界捅穿容器。
export const clampFacetShare = (share: number | null | undefined): number => {
  if (share === null || share === undefined || !Number.isFinite(share)) return 0;
  return Math.min(Math.max(share, 0), 1);
};

// Plan2-B4：resourceCount 三态——null 是「不知道」（计数缺席，不渲染任何数字），
// 0 是「确实没有」（如实说「暂无归属资源」，绝不渲染「0 项」冒充信息），
// N>0 给计数。一视同仁渲染就是把「没查到」伪装成「没有」。
export const connectionResourceCountLabel = (
  resourceCount: number | null | undefined,
): string | null => {
  if (resourceCount === null || resourceCount === undefined) return null;
  if (resourceCount <= 0) return '暂无归属资源';
  // 审计#8：四位数以上裸值与全站千分位口径脱节
  return `关联资源 ${resourceCount.toLocaleString()} 项`;
};

// Plan2-B3：「凭据来源」不是状态而是溯源（设计文档 7.1），降为连接名下方浅色后缀。
export const connectionCredentialSourceSuffix = (record: InfrastructureConnectionVO): string => {
  if (!record.providerType) return '';
  return `凭据来源 ${connectionProviderLabel(record.providerType)}`;
};

export const connectionResolutionGuidance = (record: InfrastructureConnectionVO) => {
  const summary = connectionResolutionSummary(record);
  if (
    record.reasonCode === 'REQUIRED_FIELDS_MISSING'
    && REQUIRED_FIELD_SUMMARIES[record.productType]
  ) {
    return `${summary}；页面不会展示配置正文、账号或密钥，请补齐受支持字段后刷新来源`;
  }
  return summary;
};

export type ConnectionCredentialPresentationStatus =
  | 'ACTIONABLE' | 'PENDING_PROOF' | 'METADATA_ONLY' | 'POLICY_BLOCKED' | 'STALE'
  | 'UNRESOLVED' | 'MISSING' | 'EXTERNAL' | 'UNAVAILABLE' | 'ANONYMOUS';

export const connectionCredentialPresentation = (record: InfrastructureConnectionVO): {
  status: ConnectionCredentialPresentationStatus;
  label: string;
  description: string;
} => {
  if (record.stale) {
    return {
      status: 'STALE',
      label: '快照已过期',
      description: '刷新来源后才能显示、复制或导出凭据',
    };
  }
  if (record.reasonCode === 'ENVIRONMENT_NOT_CONFIGURED') {
    return {
      status: 'METADATA_ONLY',
      label: '环境未配置',
      description: '没有可用连接值，不需要补账号；请先确认该环境是否启用此中间件',
    };
  }
  if (record.parseStatus === 'ERROR' || record.parseStatus === 'UNKNOWN') {
    return {
      status: 'UNRESOLVED',
      label: '来源未解析',
      description: connectionResolutionSummary(record),
    };
  }
  if (record.reasonCode === 'PRODUCTION_SECRET_BLOCKED') {
    return {
      status: 'POLICY_BLOCKED',
      label: '策略禁止',
      description: '已检测到写权限：生产写凭据永不展示、复制或导出',
    };
  }
  if (isWritableSecretUiBlocked(record)) {
    return {
      status: 'POLICY_BLOCKED',
      label: '生产可写隔离',
      description: '生产环境可写连接受安全隔离保护：控制台（含超级管理员）永不展示明文密码，仅允许已登记生产服务器通过受控通道使用',
    };
  }
  if (
    record.allowedRevealFields.length > 0
    || record.allowedCopyFormats.length > 0
  ) {
    return {
      status: 'ACTIONABLE',
      label: '可显示/复制',
      description: '默认脱敏，点击后短时显示并记录审计',
    };
  }
  // 2.0.21（用户决策：生产只读凭证可复制）：未证明的生产连接给出一键通道——
  // 抽屉内执行只读验证建立只读证明后即解锁显示/复制；证实写权限则不交付。
  if (record.reasonCode === 'PRODUCTION_READ_ONLY_APPROVAL_REQUIRED') {
    return {
      status: 'PENDING_PROOF',
      label: '可验证后显示',
      description: '生产只读凭据：在详情中执行一次只读验证即可显示/复制（审计记录）；检测到写权限则不交付',
    };
  }
  // 二百九十七批产线目验修正：NONE 分支必须在 METADATA_ONLY 之前——免密连接
  // 的凭据能力分类结果恰是 CREDENTIAL_CAPABILITY_NOT_AVAILABLE，若放在其后
  // 会被「仅元数据」短路，免密语义永远不可见（2.0.78 产线目验实证）
  if (record.secretState === 'NONE') {
    return {
      status: 'ANONYMOUS',
      label: '免密连接',
      description: '该中间件无需凭据即可连接，无凭据可显示或复制',
    };
  }
  if (
    record.accessMode === 'METADATA_ONLY'
    || record.reasonCode === 'CREDENTIAL_CAPABILITY_NOT_AVAILABLE'
  ) {
    return {
      status: 'METADATA_ONLY',
      label: '仅元数据',
      description: '来源未授予凭据能力，可继续查询安全元数据',
    };
  }
  if (record.secretState === 'MISSING') {
    return {
      status: 'MISSING',
      label: '未找到凭据',
      description: '配置中未发现可识别的账号或密码字段',
    };
  }
  if (record.secretState === 'ENCRYPTED' || record.secretState === 'EXTERNAL_REFERENCE') {
    return {
      status: 'EXTERNAL',
      label: record.secretState === 'ENCRYPTED' ? '密文待解' : '外部引用',
      description: '凭据由外部系统管理，当前页面不能直接返回明文',
    };
  }
  return {
    status: 'UNAVAILABLE',
    label: '暂不可用',
    description: connectionHealthReasonText(record) || '后端未授予显示或复制能力',
  };
};

// An expired snapshot used to keep advertising “数据有效至 13:38:37” right next to the
// “快照已过期” tag, so the same line both promised and denied validity. Telling them
// apart required comparing a wall clock against a formatted timestamp, which nobody does.
export const connectionSnapshotFreshnessText = (input: {
  lastRefreshText: string;
  expiresText: string;
  snapshotExpired: boolean;
}) => {
  const hasRefresh = Boolean(input.lastRefreshText) && input.lastRefreshText !== '-';
  const hasExpiry = Boolean(input.expiresText) && input.expiresText !== '-';
  const refreshPart = hasRefresh
    ? `最近成功刷新 ${input.lastRefreshText}`
    : '尚无成功刷新记录';
  if (input.snapshotExpired) {
    return hasExpiry
      ? `${refreshPart} · 已于 ${input.expiresText} 过期，刷新来源后可继续验证与导出`
      : `${refreshPart} · 快照已过期，刷新来源后可继续验证与导出`;
  }
  return hasExpiry ? `${refreshPart} · 数据有效至 ${input.expiresText}` : refreshPart;
};

export const connectionStatusDescription = (record: InfrastructureConnectionVO) => (
  record.warning || STATUS_DESCRIPTIONS[record.parseStatus] || '状态信息暂不可用'
);

export const connectionDetailLabel = (value: string) => DETAIL_LABELS[value] || value;

/**
 * 连接中心表体滚动高度：视口底 - 表体顶 - 预留区，下限 120。
 * 1.0.17：锚点从 page 底改为视口底（与资源中心对齐）；预留区第三参可传动态值
 * （分页器实测高度+间距——固定 68 在小视口下把分页器挤出视口，产线实测踩坑）。
 */
export const calculateConnectionTableScrollHeight = (viewportBottom: number, bodyTop: number, reserve = 68) => (
  Math.max(120, Math.floor(viewportBottom - bodyTop - reserve))
);

// W3 Task 13：客户端分页（paginateConnections）与全量排序（sortConnections/
// compareConnectionField/connectionSortFieldLabel）已随服务端分页新契约退役，实现删除。
// 分页由 useServerPagination + 表区独立 <Pagination> 承担；排序下推服务端
// sortBy/sortOrder（白名单 name/verifiedAt/latency，空值沉底由服务端统一保证）。

// D组 Task #17: 排障信息前置——把验证结论摘要提到 client tab 顶部，减少切 tab。
// 一行精简文案：连通状态 · 最近验证时间 · 延迟（仅可达时），配合 reasonCode 的简短说明。
// 与 diagnostics tab 的完整 Alert 互补：这里只给结论，细节仍在 diagnostics tab。
export type ConnectionVerificationSummaryTone = 'success' | 'info' | 'warning' | 'error';

export interface ConnectionVerificationSummary {
  title: string;
  description: string;
  tone: ConnectionVerificationSummaryTone;
}

const VERIFICATION_TONE_BY_CONNECTIVITY: Record<string, ConnectionVerificationSummaryTone> = {
  REACHABLE: 'success',
  VERIFYING: 'info',
  AUTH_FAILED: 'error',
  UNREACHABLE: 'error',
  PERMISSION_LIMITED: 'warning',
  POLICY_BLOCKED: 'warning',
  NOT_VERIFIED: 'info',
  UNSUPPORTED: 'info',
};

const formatVerificationTimestamp = (value: string | null): string => {
  if (!value) return '尚未验证';
  // 2026-12-02 收编：格式与 utils/datetime.formatDateTime 完全同口径（秒级本地时间），
  // 这里只保留本页特有的空值话术。
  const text = formatDateTime(value);
  return text === '-' ? '尚未验证' : text;
};

export const connectionVerificationSummary = (
  record: InfrastructureConnectionVO,
): ConnectionVerificationSummary => {
  const presentation = connectionVerificationPresentation(record);
  // 连接处于非正常可验证状态（旧快照/环境未配置/配置待处理/暂不支持），展示对应结论
  if (presentation) {
    const tone = presentation.color === 'warning' ? 'warning' : 'info';
    return {
      title: presentation.label,
      description: presentation.description,
      tone,
    };
  }

  // 正常可验证路径：按 connectivityStatus 展示一行精简摘要
  const connectivityLabel = connectionConnectivityLabel(record.connectivityStatus);
  const tone = VERIFICATION_TONE_BY_CONNECTIVITY[record.connectivityStatus] || 'info';
  const timePart = formatVerificationTimestamp(record.lastVerifiedAt);
  const latencyPart = record.connectivityStatus === 'REACHABLE' && record.latencyMs !== null
    ? ` · ${record.latencyMs} ms`
    : '';
  const reasonText = connectionHealthReasonText(record);

  return {
    title: `${connectivityLabel} · ${timePart}${latencyPart}`,
    description: reasonText
      ? `${reasonText}；详情见「来源、诊断与审计」标签`
      : '连接验证状态正常；如需查看快照版本、解析器等完整诊断信息，请切换到「来源、诊断与审计」标签',
    tone,
  };
};

// B2: VERIFY 完成刷新列表后，若快照在验证期间已轮换，给用户一句交代——
// 验证结果由后端 publish 继承机制带入新快照，此处只做知情提示。
export const snapshotRotationNotice = (
  startVersion: string,
  nextVersion: string,
): string | null => {
  if (!startVersion || !nextVersion || startVersion === nextVersion) {
    return null;
  }
  return '目录快照已更新，验证结果已并入最新目录';
};

/* 第四十五轮（2026-09-07 可视化轴第四批）：KPI 卡迷你占比条——与五卡同源
   （同一 summary 对象，loaded/paused 门槛由渲染层沿用）。⚠ 状态计数维度
   相互重叠（一条连接可同时「可直接复用」且「待验证」，产线 156+271>301
   实锤），堆叠占比条会视觉撒谎——故每卡独立编码「占总量百分比」，互不叠加。 */

export const kpiSharePct = (value: number, total: number): number | null => {
  if (!total || total <= 0 || value < 0) {
    return null;
  }
  return Math.round((Math.min(value, total) / total) * 100);
};
