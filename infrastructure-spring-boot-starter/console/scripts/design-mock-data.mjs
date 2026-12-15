/**
 * 设计验收 mock 数据（三中心全量形状）。
 *
 * 用途：让**真实构建产物**在浏览器里渲染出有内容的三页，供设计/像素取证
 * （空页看不出信息密度、字阶、行节奏，设计评审必须有真实形状的数据）。
 *
 * 纪律：一切数据都是**合成**的，不含任何真实地址/账号/凭据；
 * 形状以 console/src/api/infrastructure.ts 的 VO 为准，字段缺失会让整树崩溃，
 * 这正是它作为「契约形状样本」的价值。
 */

/**
 * 基准时间：**每次加载时取当前时刻**，不硬编码日期。
 *
 * 2026-11-15 修复：此前 `NOW` 与各处 `cacheExpiresAt` / `lastVerifiedAt` /
 * `verificationReusableUntil` 全是写死的 `2026-11-12...`。后果是**只要日历走过
 * 2026-11-12 22:15**，`cacheExpiresAt` 就永远在过去 →
 * `snapshotExpired === true` → 复制 / 揭示按钮**全部 disabled**、
 * 页头常驻「快照已过期·沿用数据」。
 *
 * 也就是说：演示站会随时间**持续劣化**，而任何一个时间点打开，
 * 看到的都该是「刚刚验证过、可以复制」的完整能力。
 * 这类「写死日期」的示例数据是演示站最常见的慢性病——到期前一切正常，
 * 到期后没有任何测试会红（页面照样渲染，只是核心按钮变灰）。
 */
const NOW_MS = Date.now();

/** 相对当前时刻的 ISO 时间串（秒精度、无时区后缀），与 VO 里的时间格式一致。 */
const at = (offsetMinutes) => {
  const d = new Date(NOW_MS + offsetMinutes * 60_000);
  const p = (n) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`
    + `T${p(d.getHours())}:${p(d.getMinutes())}:${p(d.getSeconds())}`;
};
const MIN = 1;
const HOUR = 60;
const DAY = 24 * HOUR;

/**
 * 分钟偏移 → 毫秒时间戳。
 *
 * <p>`MIN / HOUR / DAY` 的单位是**分钟**（配合 `at(offsetMinutes)`）。曾有 mock 直接把
 * 它们当毫秒减（写成「当前时间 − 12 × DAY 毫秒」），于是「12 天前」实际是 17 秒前、
 * `dailyCounts` 的七个日键全部塌成同一天并互相覆盖——演示站的「近 7 天用量」只剩一根柱、
 * 审计里四条调用时间完全相同。这类错误不会让任何测试变红，只会让演示数据安静地撒谎，
 * 所以时间戳一律经 `at()` / `minutesAgo()`，不再自己算毫秒。
 */
const minutesAgo = (offsetMinutes) => NOW_MS - offsetMinutes * 60_000;

/** 分钟偏移 → UTC 日键（`YYYY-MM-DD`），与页面 `lastSevenUtcDays()` 同一口径。 */
const utcDayKey = (offsetMinutes) => new Date(NOW_MS + offsetMinutes * 60_000).toISOString().slice(0, 10);

const NOW = at(0);

/** 环境/产品/架构族：与后端枚举一致（code 均为真值域，中文由前端呈现层映射） */
const PRODUCTS = ['MYSQL', 'POLARDB_POSTGRESQL', 'REDIS', 'KAFKA', 'ELASTICSEARCH', 'ROCKETMQ', 'RABBITMQ', 'MILVUS'];

const CONNECTION_SEEDS = [
  ['qa2-rocketmq-csci', 'ROCKETMQ', 'qa', 'NACOS', 'MESSAGING', 'REACHABLE', 'PROVEN_REACHABLE', 'HEALTHY'],
  ['prd-mysql-trade', 'MYSQL', 'prd', 'NACOS', 'DATABASE', 'REACHABLE', 'PROVEN_READ_ONLY', 'HEALTHY'],
  ['qa-mysql-order', 'MYSQL', 'qa', 'NACOS', 'DATABASE', 'REACHABLE', 'PROVEN_READ_WRITE', 'HEALTHY'],
  ['uat-pg-settlement', 'POLARDB_POSTGRESQL', 'uat', 'ALIYUN', 'DATABASE', 'REACHABLE', 'PROVEN_READ_ONLY', 'HEALTHY'],
  ['prd-redis-session', 'REDIS', 'prd', 'NACOS', 'CACHE', 'POLICY_BLOCKED', 'UNPROVEN', 'BLOCKED'],
  ['qa-redis-cache', 'REDIS', 'qa', 'NACOS', 'CACHE', 'REACHABLE', 'PROVEN_REACHABLE', 'HEALTHY'],
  ['prd-kafka-quote', 'KAFKA', 'prd', 'SELF_HOSTED', 'MESSAGING', 'REACHABLE', 'UNPROVEN', 'DEGRADED'],
  ['qa-kafka-csci', 'KAFKA', 'qa', 'SELF_HOSTED', 'MESSAGING', 'REACHABLE', 'PROVEN_REACHABLE', 'HEALTHY'],
  ['uat-es-quote-log', 'ELASTICSEARCH', 'uat', 'SELF_HOSTED', 'SEARCH', 'REACHABLE', 'PROVEN_REACHABLE', 'HEALTHY'],
  ['prd-es-cluster', 'ELASTICSEARCH', 'prd', 'SELF_HOSTED', 'SEARCH', 'UNREACHABLE', 'UNPROVEN', 'BLOCKED'],
  ['qa-rabbitmq-notify', 'RABBITMQ', 'qa', 'SELF_HOSTED', 'MESSAGING', 'REACHABLE', 'PROVEN_REACHABLE', 'HEALTHY'],
  ['uat-milvus-vector', 'MILVUS', 'uat', 'ALIYUN', 'VECTOR_DATABASE', 'AUTH_FAILED', 'UNPROVEN', 'DEGRADED'],
  ['prd-pg-ledger', 'POLARDB_POSTGRESQL', 'prd', 'ALIYUN', 'DATABASE', 'REACHABLE', 'PROVEN_READ_ONLY', 'HEALTHY'],
  ['qa-pg-report', 'POLARDB_POSTGRESQL', 'qa', 'ALIYUN', 'DATABASE', 'REACHABLE', 'PROVEN_READ_WRITE', 'HEALTHY'],
  ['uat-mysql-bond', 'MYSQL', 'uat', 'NACOS', 'DATABASE', 'PERMISSION_LIMITED', 'UNPROVEN', 'DEGRADED'],
  ['prd-mysql-position', 'MYSQL', 'prd', 'NACOS', 'DATABASE', 'REACHABLE', 'PROVEN_READ_ONLY', 'HEALTHY'],
  ['qa-oracle-datasync', 'MYSQL', 'qa', 'SELF_HOSTED', 'DATA_PIPELINE', 'NOT_VERIFIED', 'UNPROVEN', 'UNKNOWN'],
  ['uat-rocketmq-csci', 'ROCKETMQ', 'uat', 'NACOS', 'MESSAGING', 'REACHABLE', 'PROVEN_REACHABLE', 'HEALTHY'],
  ['prd-kafka-market', 'KAFKA', 'prd', 'SELF_HOSTED', 'MESSAGING', 'POLICY_BLOCKED', 'UNPROVEN', 'BLOCKED'],
  ['qa-es-index-smoke', 'ELASTICSEARCH', 'qa', 'SELF_HOSTED', 'SEARCH', 'REACHABLE', 'PROVEN_READ_WRITE', 'HEALTHY'],
  ['uat-redis-csci', 'REDIS', 'uat', 'NACOS', 'CACHE', 'REACHABLE', 'PROVEN_REACHABLE', 'HEALTHY'],
  ['prd-milvus-vector', 'MILVUS', 'prd', 'ALIYUN', 'VECTOR_DATABASE', 'NOT_VERIFIED', 'UNPROVEN', 'UNKNOWN'],
];

const HEALTH_TEXT = {
  BLOCKED: { reason: 'POLICY_BLOCKED', text: '生产只读预检未通过，需逐条确认后重试', next: 'PRODUCTION_PREFLIGHT', label: '预检' },
  DEGRADED: { reason: 'TARGET_UNREACHABLE', text: '最近一次只读验证不可达（网络层拒绝）', next: 'RETRY_VERIFY', label: '重试验证' },
};

const connectionRow = ([
  name, product, env, provider, architecture, connectivity, proof, health,
], index) => {
  const isProd = env === 'prd';
  const degraded = HEALTH_TEXT[health] || null;
  return {
    connectionId: `conn-${String(index + 1).padStart(3, '0')}-${name}`,
    regionId: provider === 'ALIYUN' ? 'cn-hangzhou' : 'hz-inner',
    instanceId: `${provider.toLowerCase()}-${env}-${index + 1}`,
    instanceName: `${env}-${provider.toLowerCase()}-${product.toLowerCase()}-${(index % 3) + 1}`,
    namespace: `${env}-shared`,
    group: product === 'ROCKETMQ' ? 'DEFAULT_GROUP' : `csci`,
    dataId: `${product.toLowerCase()}_csci_conn.properties`,
    configFormat: 'PROPERTIES',
    category: architecture,
    productType: product,
    displayName: `${name}（${product} · ${env}）`,
    endpointSummary: `${env}-${product.toLowerCase()}-svc.${provider === 'ALIYUN' ? 'aliyuncs' : 'local'}:${3306 + index * 7}`,
    principalSummary: degraded && health === 'BLOCKED' ? null : `${product.toLowerCase()}_app`,
    secretState: degraded && health === 'BLOCKED' ? 'MISSING' : (index % 7 === 3 ? 'NONE' : 'AVAILABLE'),
    parseStatus: index % 11 === 5 ? 'METADATA_ONLY' : (index % 13 === 7 ? 'ERROR' : 'SUCCESS'),
    warning: index % 13 === 7 ? '配置里缺必填字段 database' : null,
    parserType: `${product}_PARSER`,
    observedFieldNames: ['host', 'port', 'user', 'password'],
    detailFields: { host: `${env}-${product.toLowerCase()}-svc`, port: '3306', user: `${product.toLowerCase()}_app` },
    allowedRevealFields: isProd ? [] : ['password'],
    allowedCopyFormats: ['SAFE_METADATA_JSON', 'SPRING_BOOT_2_4_PROPERTIES'],
    environment: env,
    providerType: provider,
    nacosServerAddress: provider === 'NACOS' ? `mse-${env}.example.com:8848` : null,
    namespaceId: provider === 'NACOS' ? `${env}-ns-id` : null,
    namespaceName: `${env}-shared`,
    architectureType: architecture,
    accessMode: isProd ? 'READ_ONLY' : (index % 5 === 0 ? 'READ_WRITE' : 'QUERY_ONLY'),
    connectivityStatus: connectivity,
    permissionProofStatus: proof,
    platformActionProfile: 'DEFAULT',
    credentialHandoffProfile: 'SHORT_LIVED',
    reasonCode: degraded ? degraded.reason : null,
    healthState: health,
    healthReasonCode: degraded ? degraded.reason : null,
    healthReasonText: degraded ? degraded.text : null,
    healthNextAction: degraded ? degraded.next : 'NONE',
    healthNextActionLabel: degraded ? degraded.label : null,
    resourceCount: index % 6 === 4 ? null : (index * 7) % 40,
    // 相对当前时刻生成（见文件头 NOW 的说明）：验证证明 2–6 小时内有效，
    // 复用窗口 7 天，源更新 3–10 小时前——保证任何一天打开演示站都是「新鲜」的。
    lastVerifiedAt: health === 'UNKNOWN' ? null : at(-(2 * HOUR + index * 7)),
    verificationReusableUntil: health === 'UNKNOWN' ? null : at(7 * DAY),
    latencyMs: connectivity === 'REACHABLE' ? 6 + index * 3 : null,
    snapshotVersion: 'snapshot-live-1',
    sourceUpdatedAt: at(-(3 * HOUR + index * 11)),
    stale: index % 9 === 8,
    allowedExportFormats: ['SAFE_METADATA_JSON', 'NACOS_COORDINATES'],
    // 2026-11-15 修复：此前 allowedActions 里**没有 COPY_CONNECTION**，导致
    // `preferredConnectionCopyFormat()` 恒返回 null → 操作列的复制按钮从不渲染
    // → 演示站上所有连接都看不到「复制客户端配置」这个核心能力。
    // 生产环境按真实策略不给 COPY_CONNECTION（生产写永不可经 MCP/一键复制暴露，
    // 只留 COPY_SAFE 安全元数据）；测试环境给，与「可直接复用」口径一致。
    allowedActions: isProd
      ? ['VIEW_DETAIL', 'COPY_SAFE', 'EXPORT_METADATA']
      : ['VIEW_DETAIL', 'COPY_SAFE', 'EXPORT_METADATA', 'COPY_CONNECTION', 'REVEAL_SECRET', 'VERIFY', 'LOCAL_DEBUG'],
    // ⚠ 复制格式已有定义（第 73 行 allowedCopyFormats），此处不再重复声明——
    // 重复键会静默覆盖原值，是本次修复踩到的第一个坑。
    // ⚠ 揭示字段同理：第 72 行 allowedRevealFields 已有条件定义。
  };
};

const countBy = (rows, key) => rows.reduce((acc, row) => {
  const value = row[key] ?? 'UNKNOWN';
  acc[value] = (acc[value] || 0) + 1;
  return acc;
}, {});

const ALL_CONNECTIONS = CONNECTION_SEEDS.map(connectionRow);

export const CONNECTION_MOCK = {
  // 2026-11-19：原来 `slice(0, 12)`，而 facets 是按 22 条算的——于是页面上同时出现
  // 「全部 (22)」和「共 12 条」，两个数互相矛盾（§10.20 那条「同一个数在几处要一致」）。
  // 示例数据就该整体自洽：要短就一起短，不能只短一半。
  records: ALL_CONNECTIONS,
  options: {
    regions: ['cn-hangzhou'],
    instances: ['qa-nacos-1', 'prd-nacos-1'],
    namespaces: ['qa-shared', 'uat-shared', 'prd-shared'],
    groups: ['DEFAULT_GROUP', 'csci'],
    categories: ['DATABASE', 'CACHE', 'SEARCH', 'MESSAGING', 'VECTOR_DATABASE'],
    productTypes: PRODUCTS,
    environments: ['prd', 'uat', 'qa'],
    providerTypes: ['ALIYUN', 'NACOS', 'SELF_HOSTED'],
    architectureTypes: ['DATABASE', 'CACHE', 'SEARCH', 'MESSAGING', 'VECTOR_DATABASE'],
    accessModes: ['READ_WRITE', 'READ_ONLY', 'QUERY_ONLY', 'METADATA_ONLY'],
    parseStatuses: ['SUCCESS', 'METADATA_ONLY', 'ERROR'],
    connectivityStatuses: ['NOT_VERIFIED', 'REACHABLE', 'AUTH_FAILED', 'PERMISSION_LIMITED', 'UNREACHABLE', 'POLICY_BLOCKED'],
    exportFormats: ['SAFE_METADATA_JSON', 'NACOS_COORDINATES', 'SPRING_BOOT_2_4_PROPERTIES'],
  },
  warnings: [],
  cacheExpiresAt: at(30 * MIN),
  fromCache: false,
  snapshotVersion: 'snapshot-live-1',
  lastAttemptAt: at(-5 * MIN),
  lastSuccessfulRefreshAt: at(-6 * MIN),
  sourceStatuses: [
    {
      sourceKey: 'nacos-qa', sourceDisplayName: 'Nacos · qa', configured: true, available: true,
      stale: false, lastAttemptAt: at(-5 * MIN), lastSuccessfulAt: at(-6 * MIN),
      recordCount: 118, reasonCode: null, reasonText: null,
    },
    {
      sourceKey: 'nacos-uat', sourceDisplayName: 'Nacos · uat', configured: true, available: true,
      stale: false, lastAttemptAt: at(-5 * MIN), lastSuccessfulAt: at(-5 * MIN),
      recordCount: 96, reasonCode: null, reasonText: null,
    },
    {
      sourceKey: 'aliyun-prd', sourceDisplayName: '阿里云 · 生产', configured: true, available: true,
      stale: true, lastAttemptAt: at(-40 * MIN), lastSuccessfulAt: at(-41 * MIN),
      recordCount: 87, reasonCode: 'SOURCE_REFRESH_FAILED', reasonText: '上次扫描部分失败，数据可能滞后',
    },
  ],
  total: ALL_CONNECTIONS.length,
  facets: {
    environments: countBy(ALL_CONNECTIONS, 'environment'),
    products: countBy(ALL_CONNECTIONS, 'productType'),
    parseStatuses: countBy(ALL_CONNECTIONS, 'parseStatus'),
    credentialStatuses: countBy(ALL_CONNECTIONS, 'permissionProofStatus'),
    architectures: countBy(ALL_CONNECTIONS, 'architectureType'),
  },
  scopeSummary: {
    total: ALL_CONNECTIONS.length,
    directlyUsable: 9,
    notVerified: 5,
    metadataOnly: 2,
    production: countBy(ALL_CONNECTIONS, 'environment').prd || 0,
  },
};

export const CONNECTION_SUGGEST_FACETS = [
  { dimension: 'environment', dimensionLabel: '环境', value: 'prd', label: '生产', count: 7, share: 0.32 },
  { dimension: 'environment', dimensionLabel: '环境', value: 'uat', label: 'UAT', count: 6, share: 0.27 },
  { dimension: 'environment', dimensionLabel: '环境', value: 'qa', label: 'QA', count: 9, share: 0.41 },
  { dimension: 'productType', dimensionLabel: '产品', value: 'MYSQL', label: 'MySQL', count: 4, share: 0.18 },
  { dimension: 'productType', dimensionLabel: '产品', value: 'POLARDB_POSTGRESQL', label: 'PolarDB PostgreSQL', count: 3, share: 0.14 },
  { dimension: 'productType', dimensionLabel: '产品', value: 'REDIS', label: 'Redis', count: 3, share: 0.14 },
  { dimension: 'architectureType', dimensionLabel: '架构族', value: 'DATABASE', label: '数据库', count: 9, share: 0.41 },
  { dimension: 'architectureType', dimensionLabel: '架构族', value: 'MESSAGING', label: '消息队列', count: 6, share: 0.27 },
];

const RESOURCE_SEEDS = [
  ['quote_trade_order', 'MYSQL', 'DATABASE', 'CONSISTENT', ['prd', 'qa'], 3, 42],
  ['quote_position_summary', 'MYSQL', 'DATABASE', 'CONSISTENT', ['prd'], 2, 18],
  ['quote_settlement_bill', 'POLARDB_POSTGRESQL', 'DATABASE', 'STRUCTURE_DRIFT', ['uat', 'qa'], 2, 27],
  ['quote_risk_alert', 'POLARDB_POSTGRESQL', 'DATABASE', 'CONSISTENT', ['prd', 'uat'], 3, 15],
  ['quote_csci_notify', 'KAFKA', 'TOPIC', 'NOT_APPLICABLE', ['qa', 'uat'], 2, 6],
  ['quote_market_depth', 'KAFKA', 'TOPIC', 'NOT_APPLICABLE', ['prd'], 1, 4],
  ['quote_search_doc', 'ELASTICSEARCH', 'INDEX', 'CONSISTENT', ['uat', 'qa'], 2, 12],
  ['quote_audit_log', 'ELASTICSEARCH', 'INDEX', 'UNFINGERPRINTED', ['prd'], 1, 30],
  ['quote_session', 'REDIS', 'INSTANCE', 'NOT_APPLICABLE', ['prd', 'qa'], 2, 3],
  ['quote_cache_price', 'REDIS', 'INSTANCE', 'NOT_APPLICABLE', ['uat'], 1, 2],
  ['quote_vector_recall', 'MILVUS', 'COLLECTION', 'NOT_APPLICABLE', ['uat'], 1, 5],
  ['quote_mq_retry', 'ROCKETMQ', 'TOPIC', 'NOT_APPLICABLE', ['qa', 'uat'], 2, 8],
  ['quote_notify_fanout', 'RABBITMQ', 'TOPIC', 'NOT_APPLICABLE', ['qa'], 1, 3],
  ['quote_derivative_trade', 'MYSQL', 'TABLE', 'CONSISTENT', ['prd', 'uat', 'qa'], 3, 61],
  ['quote_bond_valuation', 'POLARDB_POSTGRESQL', 'TABLE', 'STRUCTURE_DRIFT', ['prd'], 1, 22],
  // 2026-11-24：消费组行（追加在尾部，保持既有 res-00x 键不漂移）——否则「消费组」
  // 在预览站没有任何一行，其详情/滞后能力不可复现。
  ['quote_notify_group', 'ROCKETMQ', 'CONSUMER_GROUP', 'NOT_APPLICABLE', ['qa'], 1, 2],
  // 2026-12-08：追加跨中间件钻取演示种子（严格追加在尾部，不改变 res-001..res-016 索引）
  ['quote_csci_consumer_group', 'KAFKA', 'CONSUMER_GROUP', 'NOT_APPLICABLE', ['qa', 'uat'], 2, 4],
  ['quote_mq_retry_group', 'ROCKETMQ', 'CONSUMER_GROUP', 'NOT_APPLICABLE', ['qa', 'uat'], 2, 4],
  ['quote_notify_dlq', 'RABBITMQ', 'QUEUE', 'NOT_APPLICABLE', ['qa'], 1, 2],
  ['quote_order_dispatch_queue', 'RABBITMQ', 'QUEUE', 'NOT_APPLICABLE', ['qa', 'uat'], 2, 4],
  ['quote_notify_exchange', 'RABBITMQ', 'EXCHANGE', 'NOT_APPLICABLE', ['qa', 'uat'], 2, 2],
  ['quote_trade_order_detail', 'MYSQL', 'TABLE', 'STRUCTURE_DRIFT', ['prd', 'uat', 'qa'], 3, 36, ['quote_trade_order']],
  ['quote_trade_order_log', 'MYSQL', 'TABLE', 'CONSISTENT', ['prd', 'qa'], 2, 24, ['quote_trade_order']],
  ['quote_trade_order_fee', 'MYSQL', 'TABLE', 'CONSISTENT', ['prd', 'qa'], 2, 12, ['quote_trade_order']],
  ['quote_settlement_ledger', 'POLARDB_POSTGRESQL', 'TABLE', 'STRUCTURE_DRIFT', ['uat', 'qa'], 2, 18, ['quote_settlement_bill']],
];

const resourceRow = ([name, product, type, structure, envs, instances, physical, explicitParents], index) => ({
  resourceKey: `res-${String(index + 1).padStart(3, '0')}`,
  resourceName: name,
  logicalResourceName: name,
  productType: product,
  resourceType: type,
  environments: envs,
  instanceCount: instances,
  physicalResourceCount: physical,
  structureVariantCount: structure === 'STRUCTURE_DRIFT' ? 2 : 1,
  structureStatus: structure,
  shardPatterns: structure === 'STRUCTURE_DRIFT' ? ['PHYSICAL_ONLY', 'NUMERIC_SLOT'] : ['PHYSICAL_ONLY'],
  databaseCount: type === 'DATABASE' ? 1 : 0,
  parentPaths: Array.isArray(explicitParents) ? explicitParents : (type === 'TABLE' ? ['quote_core'] : []),
  catalogStatus: 'ACTIVE',
  lastSeenAt: at(-((index % 3) * HOUR + (10 + (index * 3) % 45) * MIN)),
});

const ALL_RESOURCES = RESOURCE_SEEDS.map(resourceRow);

export const RESOURCE_SEARCH_MOCK = {
  total: ALL_RESOURCES.length,
  records: ALL_RESOURCES,
};

export const RESOURCE_OPTIONS_MOCK = {
  environments: ['prd', 'uat', 'qa'],
  productTypes: PRODUCTS,
  resourceTypes: ['INSTANCE', 'DATABASE', 'TABLE', 'TOPIC', 'CONSUMER_GROUP', 'QUEUE', 'EXCHANGE', 'INDEX', 'COLLECTION'],
  refreshSources: [
    { environment: 'qa', providerType: 'NACOS', productType: 'MYSQL', registrationAlias: 'nacos-qa', allowedResourceTypes: ['DATABASE', 'TABLE'] },
    { environment: 'uat', providerType: 'ALIYUN', productType: 'POLARDB_POSTGRESQL', registrationAlias: 'aliyun-uat', allowedResourceTypes: ['DATABASE', 'TABLE'] },
    { environment: 'prd', providerType: 'SELF_HOSTED', productType: 'KAFKA', registrationAlias: 'kafka-prd', allowedResourceTypes: ['TOPIC'] },
  ],
  productionAvailable: true,
  catalogUpdatedAt: at(-10 * MIN),
  catalogOrigin: 'REAL',
  scanCoverage: {
    registeredSourceCount: 9,
    successCount: 6,
    partialCount: 2,
    failedCount: 1,
    unscheduledCount: 0,
    failureSources: [
      { locatorConnectionId: 'conn-010', status: 'FAILED', errorCode: 'TARGET_UNREACHABLE', errorSummary: 'prd-es-cluster 网络不可达', consecutiveFailures: 3 },
    ],
  },
};

export const RESOURCE_CATALOG_STATS_MOCK = {
  logicalCount: ALL_RESOURCES.length,
  physicalCount: ALL_RESOURCES.reduce((sum, row) => sum + row.physicalResourceCount, 0),
  typeCounts: ['DATABASE', 'TABLE', 'TOPIC', 'CONSUMER_GROUP', 'QUEUE', 'EXCHANGE', 'INDEX', 'INSTANCE', 'COLLECTION'].map((type) => ({
    resourceType: type,
    logicalCount: ALL_RESOURCES.filter((row) => row.resourceType === type).length,
  })),
  structureCounts: ['CONSISTENT', 'STRUCTURE_DRIFT', 'UNFINGERPRINTED', 'NOT_APPLICABLE'].map((status) => ({
    structureStatus: status,
    logicalCount: ALL_RESOURCES.filter((row) => row.structureStatus === status).length,
  })),
  productTypeCounts: PRODUCTS.map((product) => ({
    productType: product,
    logicalCount: ALL_RESOURCES.filter((row) => row.productType === product).length,
  })).filter((entry) => entry.logicalCount > 0),
  productStructureCounts: PRODUCTS.flatMap((product) => ['CONSISTENT', 'STRUCTURE_DRIFT'].map((status) => ({
    productType: product,
    structureStatus: status,
    logicalCount: ALL_RESOURCES.filter((row) => row.productType === product && row.structureStatus === status).length,
  }))).filter((entry) => entry.logicalCount > 0),
  sourceCounts: [
    { sourceId: 'meta-catalog', sourceLabel: 'MYSQL · qa · meta-catalog', logicalCount: 11 },
    { sourceId: 'nacos-qa', sourceLabel: 'ROCKETMQ · qa · nacos-qa', logicalCount: 4 },
  ],
};

/** 多源 SPI 契约：两份不同匹配规则的来源声明（供设计评审多源弹层/规则展示）。 */
export const RESOURCE_SOURCES_MOCK = {
  sources: [
    {
      sourceId: 'meta-catalog',
      sourceLabel: 'MYSQL · qa · qa-nacos-mysql-3',
      scanStatus: 'SUCCESS',
      lastSuccessAt: at(-10 * MIN),
      priority: 10,
      itemCount: 11,
      keywordFields: ['resourceName', 'logicalResourceName', 'parentPaths'],
      keywordMode: 'contains',
      rules: [
        { field: 'environment', op: 'in', value: ['prd', 'uat', 'qa'] },
        { field: 'resourceType', op: 'in', value: ['DATABASE', 'TABLE'] },
      ],
      contract: 'source: meta-catalog\npriority: 10\nmatch:\n  fields: [resourceName, logicalResourceName, parentPaths]\n  mode: contains\nrules:\n  - environment in [prd, uat, qa]\n  - resourceType in [DATABASE, TABLE]',
    },
    {
      sourceId: 'nacos-qa',
      sourceLabel: 'ROCKETMQ · qa · qa-nacos-rocketmq-1',
      scanStatus: 'PARTIAL',
      lastSuccessAt: at(-40 * MIN),
      priority: 20,
      itemCount: 4,
      keywordFields: ['dataId', 'group'],
      keywordMode: 'glob',
      rules: [
        { field: 'environment', op: 'eq', value: 'qa' },
        { field: 'dataId', op: 'glob', value: '*_conn.*' },
      ],
      contract: 'source: nacos-qa\npriority: 20\nmatch:\n  fields: [dataId, group]\n  mode: glob\nrules:\n  - environment eq qa\n  - dataId glob *_conn.*',
    },
    {
      sourceId: 'self-hosted-kafka',
      scanStatus: 'SUCCESS',
      lastSuccessAt: at(-2 * HOUR),
      sourceLabel: 'KAFKA · prd · prd-self_hosted-kafka-1',
      priority: 30,
      itemCount: 6,
      keywordFields: ['resourceName', 'clusterAlias'],
      keywordMode: 'contains',
      rules: [
        { field: 'productType', op: 'in', value: ['KAFKA', 'ROCKETMQ'] },
        { field: 'environment', op: 'in', value: ['prd', 'uat'] },
      ],
      contract: 'source: self-hosted-kafka\npriority: 30\nmatch:\n  fields: [resourceName, clusterAlias]\n  mode: contains\nrules:\n  - productType in [KAFKA, ROCKETMQ]\n  - environment in [prd, uat]',
    },
    {
      sourceId: 'aliyun-catalog',
      scanStatus: 'FAILED',
      errorCode: 'SOURCE_UNREACHABLE',
      consecutiveFailures: 4275,
      lastSuccessAt: null,
      sourceLabel: 'ELASTICSEARCH · prd · prd-self_hosted-elasticsearch-1',
      priority: 40,
      itemCount: 8,
      keywordFields: ['resourceName', 'instanceName', 'schemaName'],
      keywordMode: 'regex',
      rules: [
        { field: 'provider', op: 'eq', value: 'ALIYUN' },
        { field: 'resourceType', op: 'in', value: ['DATABASE', 'SCHEMA', 'TABLE'] },
        { field: 'regionId', op: 'in', value: ['cn-hangzhou', 'cn-shanghai'] },
      ],
      contract: 'source: aliyun-catalog\npriority: 40\nmatch:\n  fields: [resourceName, instanceName, schemaName]\n  mode: regex\nrules:\n  - provider eq ALIYUN\n  - resourceType in [DATABASE, SCHEMA, TABLE]\n  - regionId in [cn-hangzhou, cn-shanghai]',
    },
  ],
};

export const PLATFORM_LINK_MOCK = [
  { id: 1, platformGroup: '配置中心', linkName: 'Hermes 配置平台', environment: 'production', url: 'https://hermes.example.com/config', account: 'ops@example.com', hasSecret: true, remark: '[mock] 生产配置统一入口', sortNo: 1, updatedBy: '演示用户', updatedAt: at(-(1 * 3 * HOUR + 20 * MIN)) },
  { id: 2, platformGroup: '配置中心', linkName: 'Nacos 控制台', environment: 'test', url: 'https://nacos-test.example.com', account: null, hasSecret: false, remark: '[mock] 测试环境注册与配置', sortNo: 2, updatedBy: '演示用户', updatedAt: at(-(2 * 3 * HOUR + 20 * MIN)) },
  { id: 3, platformGroup: '配置中心', linkName: 'Apollo 灰度门户', environment: 'uat', url: 'https://apollo-uat.example.com', account: 'release', hasSecret: true, remark: null, sortNo: 3, updatedBy: '演示用户', updatedAt: at(-(3 * 3 * HOUR + 20 * MIN)) },
  { id: 4, platformGroup: '可观测', linkName: 'Loki 日志', environment: 'production', url: 'https://loki.example.com/explore', account: null, hasSecret: false, remark: null, sortNo: 4, updatedBy: '演示用户', updatedAt: at(-(4 * 3 * HOUR + 20 * MIN)) },
  { id: 5, platformGroup: '可观测', linkName: 'Grafana 大盘', environment: 'production', url: 'https://grafana.example.com', account: 'viewer', hasSecret: true, remark: '[mock] 核心指标看板', sortNo: 5, updatedBy: '演示用户', updatedAt: at(-(5 * 3 * HOUR + 20 * MIN)) },
  { id: 6, platformGroup: '可观测', linkName: 'SkyWalking 链路', environment: 'uat', url: 'https://sw-uat.example.com', account: null, hasSecret: false, remark: null, sortNo: 6, updatedBy: '演示用户', updatedAt: at(-(6 * 3 * HOUR + 20 * MIN)) },
  { id: 7, platformGroup: '安全', linkName: '代码扫描', environment: 'uat', url: 'https://scan.example.com/projects', account: null, hasSecret: false, remark: '[mock] SAST/依赖扫描', sortNo: 7, updatedBy: '演示用户', updatedAt: at(-(7 * 3 * HOUR + 20 * MIN)) },
  { id: 8, platformGroup: '安全', linkName: '凭据轮换平台', environment: 'production', url: 'https://vault.example.com', account: 'admin', hasSecret: true, remark: '[mock] 季度轮换入口', sortNo: 8, updatedBy: '演示用户', updatedAt: at(-(8 * 3 * HOUR + 20 * MIN)) },
  { id: 9, platformGroup: '数据服务', linkName: '元数据中心', environment: 'production', url: 'https://meta.example.com', account: 'reader', hasSecret: true, remark: null, sortNo: 9, updatedBy: '演示用户', updatedAt: at(-(9 * 3 * HOUR + 20 * MIN)) },
];

export const SESSION_MOCK = {
  userId: 20,
  username: '预览用户',
  permissions: [
    'infra:connection:view',
    'infra:connection:refresh',
    // 2026-11-15 修复：缺这一个，演示站上**四类核心操作全部消失**——
    // connectionColumnRenderers 的「复制客户端配置」、DetailDrawer 的凭据揭示、
    // ConnectionsPage 的操作、ConnectionBatchBar 批量栏，四者都是
    // `<PermissionButton permission="infra:connection:config">`，缺权限即 `return null`，
    // 按钮**不是禁用而是整个不存在**。结果：演示站上看不到本平台最核心的
    // 「复制连接凭据」能力，而 mock 数据里 allowedActions 明明带着 COPY_CONNECTION。
    // 与下方 config/mcp 权限注释同一类问题：少一个权限串，对应能力在预览里就完全不可见。
    'infra:connection:config',
    'infra:resource-locator:view',
    'infra:resource-locator:config',
    // 2026-11-13：服务配置中心与服务配置页、MCP 工具面各自的独立只读权限串。
    // 少一个，对应页面在预览里就只剩 403 —— 而 403 截图会被误读成「页面做坏了」。
    'infra:config:view',
    // 2026-11-24（用户要求「全部能力可复现点击」）：此前缺这三串，预览站里
    // 配置行右键「编辑内容/新建/导入/删除」、资源页「刷新来源」、MCP「管理全部 key」
    // 整块不渲染——不是禁用，是根本不存在，截图无法审视这些页面的设计。
    'infra:config:write',
    'infra:resource-locator:refresh',
    'infra:mcp:key:manage-all',
    'infra:mcp:overview',
    // 2026-11-24：生产导出超管权限。缺它，「生产导出令牌」与连接中心「全部连接」导出
    // 在预览站都不可用——那会让演示站看不到本版最重要的安全能力（同上方 config 注释判例）。
    'infra:connection:export-production',
    // 2026-11-17 MCP 接入重做：签发/撤销两枚权限串。少一枚，演示站上对应的
    // 按钮就**整体不渲染**（按权限串裁决可见性，不是点了再 403）——
    // 于是「本页最核心的能力」在截图里根本看不到，而测试不会红。
    'infra:mcp:key:issue',
    'infra:mcp:key:revoke',
  ],
};

export const UNIFIED_SEARCH_MOCK = [
  {
    objectType: 'CONNECTION',
    label: '连接',
    items: ALL_CONNECTIONS.slice(0, 4).map((row) => ({
      objectType: 'CONNECTION',
      objectKey: row.connectionId,
      title: row.displayName,
      subtitle: row.endpointSummary || '',
      environment: row.environment,
      productType: row.productType,
      healthState: row.healthState,
    })),
  },
  {
    objectType: 'RESOURCE',
    label: '资源',
    items: ALL_RESOURCES.slice(0, 4).map((row) => ({
      objectType: 'RESOURCE',
      objectKey: row.resourceKey,
      title: row.resourceName,
      subtitle: `${row.productType} · ${row.resourceType}`,
      environment: row.environments[0],
      productType: row.productType,
      healthState: null,
    })),
  },
];

export const RECENTS_MOCK = ALL_CONNECTIONS.slice(0, 4).map((row, i) => ({
  objectType: 'CONNECTION',
  objectKey: row.connectionId,
  lastUsedAt: at(-(i * HOUR + 15 * MIN)),
  useCount: 12 - i,
}));

export const SAVED_VIEWS_MOCK = [
  { id: 1, scope: 'connections', name: '生产 · 待预检', filterJson: '{"environments":["prd"]}', urlFragment: '' },
  { id: 2, scope: 'connections', name: 'QA 全量', filterJson: '{"environments":["qa"]}', urlFragment: '' },
];

export const NOW_ISO = NOW;

/**
 * 资源详情 mock（`GET /resource-locator/{resourceKey}`）。
 *
 * 存在的理由：详情抽屉此前在预览里是一片空白（接口返回 null），设计评审看不到
 * 位置卡、扫描状态与健康随行这三块。这里按真实 VO 形状合成一份，键跟点击的
 * resourceKey 保持一致，抽屉标题与内容不会打架。
 */
export function resourceDetailMock(resourceKey) {
  const group = ALL_RESOURCES.find((row) => row.resourceKey === resourceKey) || ALL_RESOURCES[0];
  const aliasFor = (env) => (env === 'prd'
    ? `prd-nacos-${String(group.productType).toLowerCase()}-2`
    : env === 'uat' ? `uat-aliyun-${String(group.productType).toLowerCase()}` : `qa-nacos-${String(group.productType).toLowerCase()}-3`);
  const environments = group.environments && group.environments.length ? group.environments : ['qa'];
  const isDrift = group.structureStatus === 'STRUCTURE_DRIFT';
  const milvusSafeAttributes = group.productType === 'MILVUS'
    ? {
      owner: 'infra-team',
      tier: 'P1',
      dimension: '1536',
      metricType: 'COSINE',
      indexType: 'HNSW',
      vectorField: 'embedding',
      rowCount: '1284500',
      shardsNum: '4',
      consistencyLevel: 'Bounded',
      schemaFields: JSON.stringify([
        { name: 'doc_id', dataType: 'INT64', primaryKey: true, autoId: false },
        { name: 'symbol', dataType: 'VARCHAR', maxLength: 64 },
        { name: 'embedding', dataType: 'FLOAT_VECTOR', dimension: 1536, indexType: 'HNSW', metricType: 'COSINE' },
        { name: 'updated_at', dataType: 'INT64' },
      ]),
    }
    : { owner: 'infra-team', tier: 'P1' };
  const locations = environments.map((env, idx) => ({
    resourceKey: `${group.resourceKey}#${env}`,
    physicalResourceName: group.resourceName,
    logicalResourceName: group.logicalResourceName,
    structureVariantId: isDrift && idx > 0 ? 'v2' : 'v1',
    shardPattern: isDrift && idx > 0 ? 'NUMERIC_SLOT' : 'PHYSICAL_ONLY',
    environment: env,
    effectiveEnvironment: env,
    providerType: env === 'uat' ? 'ALIYUN' : (group.productType === 'ROCKETMQ' && env === 'qa' ? 'TENCENT' : 'NACOS'),
    productType: group.productType,
    registrationAlias: aliasFor(env),
    regionId: env === 'uat' ? 'cn-hangzhou' : (group.productType === 'ROCKETMQ' ? 'ap-shanghai' : 'hz-inner'),
    instanceId: `inst-${env}-${String(group.productType).toLowerCase()}-1`,
    instanceName: `${env}-${String(group.productType).toLowerCase()}-1`,
    parentPath: (group.parentPaths && group.parentPaths[0])
      || (String(group.productType).includes('SQL') ? 'quote_core' : null),
    namespaceId: `ns-${env}`,
    namespace: env,
    group: env === 'qa' ? 'DATABASE_GROUP' : null,
    dataId: `${env}-${group.resourceName}.properties`,
    safeAttributes: milvusSafeAttributes,
    lastVerifiedAt: at(-3 * HOUR),
  }));
  const structureVariants = isDrift
    ? [
      {
        structureVariantId: 'v1',
        physicalResourceCount: Math.max(1, Math.ceil(group.physicalResourceCount / 2)),
        environments: [environments[0]],
      },
      {
        structureVariantId: 'v2',
        physicalResourceCount: Math.max(1, Math.floor(group.physicalResourceCount / 2)),
        environments: environments.length > 1 ? environments.slice(1) : ['qa'],
      },
    ]
    : [{
      structureVariantId: 'v1',
      physicalResourceCount: group.physicalResourceCount,
      environments,
    }];
  return {
    resource: group,
    structureVariants,
    locations,
    // 波10 终审守卫锚：relatedConnections 三态都要在预览站可演示——REDIS 组恒 null
    //（模拟旧宿主没回这字段：反查不可得，整节不渲染，不冒充「无连接」）；MILVUS 组
    // 恒 []（连接明明存在却返回空：演示「查过了确实没有」，显示「无关联连接」）；
    // 其余映射同 productType 连接（有值出按钮，点击跳连接中心 keyword 检索）。
    relatedConnections: group.productType === 'REDIS' ? null
      : group.productType === 'MILVUS' ? []
      : ALL_CONNECTIONS.filter((conn) => conn.productType === group.productType).slice(0, 3).map((conn) => ({
        id: conn.connectionId,
        name: conn.displayName,
        provider: conn.providerType,
      })),
    scanStates: [
      {
        sourceKey: 'a'.repeat(64),
        sourceDisplayName: `${group.productType} · prd`,
        status: 'SUCCESS',
        lastAttemptAt: at(-10 * MIN),
        lastSuccessAt: at(-10 * MIN),
        durationMillis: 1420,
        resourceCount: group.physicalResourceCount,
        errorCode: null,
      },
      {
        sourceKey: 'b'.repeat(64),
        sourceDisplayName: `${group.productType} · uat`,
        status: 'PARTIAL',
        lastAttemptAt: at(-40 * MIN),
        lastSuccessAt: at(-2 * HOUR),
        durationMillis: 2600,
        resourceCount: Math.max(1, group.instanceCount - 1),
        errorCode: 'SOURCE_PARTIAL',
      },
    ],
    capabilities: {
      consoleLinkAllowed: true,
      consoleLinkBlockReason: null,
      verifyAllowed: true,
      verifyBlockReason: null,
      // 2026-11-24：此前恒 null/false，导致「定义」「实时面板」两类能力在预览站**整块不存在**，
      // 用户要求「全部板块全部能力可复现点击」——按类型给出可点开的真实形态。
      definitionKind: group.resourceType === 'TOPIC' ? 'TOPIC_CONFIG'
        : group.resourceType === 'INDEX' ? 'INDEX_MAPPING'
        : group.resourceType === 'CONSUMER_GROUP' ? 'CONSUMER_GROUP_DETAIL' : null,
      panelSupported: true,
    },
    locationHealth: locations.map((location) => ({
      registrationAlias: location.registrationAlias,
      healthState: location.environment === 'uat' ? 'DEGRADED' : 'HEALTHY',
      healthReasonText: location.environment === 'uat' ? '只读验证未通过：连接超时' : null,
      healthNextActionLabel: location.environment === 'uat' ? '重新验证' : null,
    })),
  };
}

/** 表元信息 mock（`/{resourceKey}/table-metadata`）：支持多变体/多环境差异（v1 prd 基线 vs v2 qa/uat 漂移）。 */
export function tableMetadataMock(resourceKey, structureVariantId, environment) {
  const resource = ALL_RESOURCES.find((row) => row.resourceKey === resourceKey);
  const tableName = resource?.resourceName || String(resourceKey || 'quote_trade_order');
  const parentPath = (resource?.parentPaths && resource.parentPaths[0]) || 'quote_core';
  const envNorm = String(environment || '').trim().toLowerCase();
  const isV2 = structureVariantId === 'v2'
    || (envNorm && envNorm !== 'prd' && envNorm !== 'prod' && (resource?.structureStatus === 'STRUCTURE_DRIFT' || structureVariantId !== 'v1'));
  const resolvedEnv = envNorm || (isV2 ? 'qa' : 'prd');
  const columnsV1 = [
    ['id', 'bigint', null, null, null, false, 1, false, true, '主键'],
    ['symbol', 'varchar', 32, null, null, false, null, false, false, '标的代码'],
    ['trade_time', 'timestamp', null, 3, null, false, null, false, false, '成交时间'],
    ['side', 'varchar', 8, null, null, false, null, false, false, '买卖方向'],
    ['price', 'decimal', null, 18, 6, false, null, false, false, '成交价'],
    ['quantity', 'decimal', null, 18, 4, false, null, false, false, '成交量'],
    ['account_id', 'varchar', 64, null, null, true, null, false, false, '账户'],
    ['created_at', 'timestamp', null, 0, null, false, null, false, false, '写入时间'],
  ];
  const columnsV2 = [
    ['id', 'bigint', null, null, null, false, 1, false, true, '主键'],
    ['symbol', 'varchar(64)', 64, null, null, false, null, false, false, '标的代码（扩展至 64 位）'],
    ['trade_time', 'timestamp', null, 3, null, false, null, false, false, '成交时间'],
    ['price', 'decimal', null, 18, 6, false, null, false, false, '成交价'],
    ['quantity', 'decimal', null, 18, 4, false, null, false, false, '成交量'],
    ['account_id', 'varchar', 64, null, null, false, null, false, false, '账户（非空约束）'],
    ['venue_code', 'varchar(16)', 16, null, null, false, null, false, false, '交易场所编码'],
    ['settlement_flag', 'tinyint', null, null, null, false, null, false, false, '清算标志'],
    ['created_at', 'timestamp', null, 0, null, false, null, false, false, '写入时间'],
  ];
  const columns = (isV2 ? columnsV2 : columnsV1).map(
    ([name, type, length, precision, scale, nullable, pk, generated, autoIncrement, comment]) => ({
      name, type, length, precision, scale, nullable, primaryKeyPosition: pk, generated, autoIncrement, comment,
    }),
  );
  const indexes = isV2
    ? [
      { name: 'PRIMARY', primary: true, unique: true, columns: ['id'], prefixLengths: [null] },
      { name: 'idx_symbol_time', primary: false, unique: true, columns: ['symbol', 'trade_time', 'venue_code'], prefixLengths: [null, null, null] },
      { name: 'idx_account_created', primary: false, unique: false, columns: ['account_id', 'created_at'], prefixLengths: [null, null] },
    ]
    : [
      { name: 'PRIMARY', primary: true, unique: true, columns: ['id'], prefixLengths: [null] },
      { name: 'idx_symbol_time', primary: false, unique: false, columns: ['symbol', 'trade_time'], prefixLengths: [null, null] },
    ];
  const ddl = isV2
    ? [
      `CREATE TABLE \`${tableName}\` (`,
      '  `id` bigint NOT NULL AUTO_INCREMENT,',
      '  `symbol` varchar(64) NOT NULL COMMENT \'标的代码（扩展至 64 位）\',',
      '  `trade_time` timestamp(3) NOT NULL,',
      '  `price` decimal(18,6) NOT NULL,',
      '  `quantity` decimal(18,4) NOT NULL,',
      '  `account_id` varchar(64) NOT NULL,',
      '  `venue_code` varchar(16) NOT NULL COMMENT \'交易场所编码\',',
      '  `settlement_flag` tinyint NOT NULL DEFAULT 0,',
      '  `created_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,',
      '  PRIMARY KEY (`id`),',
      '  UNIQUE KEY `idx_symbol_time` (`symbol`,`trade_time`,`venue_code`),',
      '  KEY `idx_account_created` (`account_id`,`created_at`)',
      ') ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;',
    ].join('\n')
    : [
      `CREATE TABLE \`${tableName}\` (`,
      '  `id` bigint NOT NULL AUTO_INCREMENT,',
      '  `symbol` varchar(32) NOT NULL,',
      '  `trade_time` timestamp(3) NOT NULL,',
      '  `side` varchar(8) NOT NULL,',
      '  `price` decimal(18,6) NOT NULL,',
      '  `quantity` decimal(18,4) NOT NULL,',
      '  `account_id` varchar(64) DEFAULT NULL,',
      '  `created_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,',
      '  PRIMARY KEY (`id`),',
      '  KEY `idx_symbol_time` (`symbol`,`trade_time`)',
      ') ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;',
    ].join('\n');
  return {
    physicalResourceName: tableName,
    environment: resolvedEnv,
    providerType: resolvedEnv === 'uat' ? 'ALIYUN' : 'NACOS',
    instanceId: `inst-${resolvedEnv}-1`,
    instanceName: `${resolvedEnv}-mysql-1`,
    parentPath,
    inspectedAt: at(-2 * HOUR),
    tableComment: isV2 ? '成交流水 · 测试新结构（合成数据）' : '成交流水（合成数据）',
    columns,
    indexes,
    // v3.3：数据量估算样例（合成数据；真实后端来自 statistics 目录而非 COUNT(*)）
    estimatedRows: isV2 ? 12480 : 482130,
    estimatedRowsSource: 'information_schema.tables.TABLE_ROWS',
    dataSizeBytes: isV2 ? 2_516_582 : 44_669_337,
    indexSizeBytes: isV2 ? 983_040 : 19_084_083,
    ddl,
    ddlSections: null,
    ddlTruncated: false,
  };
}

/** 多环境表结构对比 mock（`/{resourceKey}/table-schema-diff`）：复用 tableMetadataMock 输出双侧真实差异。 */
export function tableSchemaDiffMock(resourceKey, search) {
  const get = (key) => (search && typeof search.get === 'function' ? search.get(key) : (search ? search[key] : null));
  const leftEnvironment = get('leftEnvironment') || 'prd';
  const rightEnvironment = get('rightEnvironment') || 'qa';
  const leftVariantId = get('leftVariantId') || 'v1';
  const rightVariantId = get('rightVariantId') || (rightEnvironment !== leftEnvironment ? 'v2' : 'v1');
  return {
    resourceKey,
    endpoint: 'table-schema-diff',
    leftEnvironment,
    rightEnvironment,
    leftVariantId,
    rightVariantId,
    left: tableMetadataMock(resourceKey, leftVariantId, leftEnvironment),
    right: tableMetadataMock(resourceKey, rightVariantId, rightEnvironment),
  };
}

// ── 服务配置中心（多命名空间 Nacos 配置文件浏览）────────────────────────────
// 三个命名空间覆盖三种情形：登记过的 qa/prd（配置齐全）、uat（只有 public 分组）。
// 2026-11-20 组聚拢批：qa 从 9 条 5 组扩到 23 条 12 组（单条组/多条组/长名组/
// DEFAULT_GROUP 大组 5+ 条全覆盖），且**按组聚集排列**——mock 数组序就是预览里
// 主列表的「服务端返回序（默认序）」，散排会让组聚拢的组头在预览里退化成
// 一组一头之外的交错态，聚拢/下拉滚动/组头折叠类病就没法在预览复现。
export const CONFIG_NAMESPACES_MOCK = [
  { namespaceId: 'ns-qa-0001', namespaceName: 'qa', environment: 'qa', configCount: 23, scope: 'REGISTERED' },
  { namespaceId: 'ns-prd-0002', namespaceName: 'prd', environment: 'prd', configCount: 7, scope: 'REGISTERED' },
  { namespaceId: 'ns-uat-0003', namespaceName: 'uat', environment: 'uat', configCount: 3, scope: 'REGISTERED' },
];

// 2026-11-26：列表端点恒返回 sizeBytes=null（DefaultInfrastructureConfigCenterService:421，
// 只有读单份原文才填长度）。mock 此前给列表塞字节数 → 演示里「2480 字符」常驻，
// 把格式胶囊挤成「PRO…」，而生产根本不会有这段。置 null，与接口形状一致。
const CONFIG_ENTRIES = {
  'ns-qa-0001': [
    // DEFAULT_GROUP 大组（5 条）：组头折叠最需要在预览里能试——大组收起一行、
    // 展开五行，行为差异一眼可辨。
    { dataId: 'quote-trade-service.properties', group: 'DEFAULT_GROUP', format: 'PROPERTIES', publicGroup: true, sizeBytes: null },
    { dataId: 'quote-trade-service.yml', group: 'DEFAULT_GROUP', format: 'YML', publicGroup: true, sizeBytes: null },
    { dataId: 'logback-spring.xml', group: 'DEFAULT_GROUP', format: 'XML', publicGroup: true, sizeBytes: null },
    // 这一条在 uat 里没有对应文件——用来给「未配对」状态取证
    { dataId: 'unpaired-service.properties', group: 'DEFAULT_GROUP', format: 'PROPERTIES', publicGroup: true, sizeBytes: null },
    { dataId: 'quote-market-data.json', group: 'DEFAULT_GROUP', format: 'JSON', publicGroup: true, sizeBytes: null },
    { dataId: 'quote-gateway.properties', group: 'ORDER_GROUP', format: 'PROPERTIES', publicGroup: false, sizeBytes: null },
    { dataId: 'risk-engine.properties', group: 'ORDER_GROUP', format: 'PROPERTIES', publicGroup: false, sizeBytes: null },
    { dataId: 'clearing-settlement.properties', group: 'CLEARING_GROUP', format: 'PROPERTIES', publicGroup: false, sizeBytes: null },
    { dataId: 'clearing-margin-rules.yml', group: 'CLEARING_GROUP', format: 'YML', publicGroup: false, sizeBytes: null },
    // 单条组（DB/MONITOR/SMS）：组头「N 条」徽标与折叠钮在 1 条组上的形态
    { dataId: 'datasource-mysql.properties', group: 'DB_GROUP', format: 'PROPERTIES', publicGroup: false, sizeBytes: null },
    { dataId: 'prometheus-metrics.properties', group: 'MONITOR_GROUP', format: 'PROPERTIES', publicGroup: false, sizeBytes: null },
    { dataId: 'sms-notify-template.properties', group: 'SMS_CHANNEL_GROUP', format: 'PROPERTIES', publicGroup: false, sizeBytes: null },
    { dataId: 'kafka-consumer-quote.properties', group: 'KAFKA_GROUP', format: 'PROPERTIES', publicGroup: false, sizeBytes: null },
    { dataId: 'kafka-producer-alert.properties', group: 'KAFKA_GROUP', format: 'PROPERTIES', publicGroup: false, sizeBytes: null },
    { dataId: 'redis-quote-cache.properties', group: 'REDIS_GROUP', format: 'PROPERTIES', publicGroup: false, sizeBytes: null },
    { dataId: 'redis-session-store.yml', group: 'REDIS_GROUP', format: 'YML', publicGroup: false, sizeBytes: null },
    { dataId: 'dws-market-indicator-daily.yaml', group: 'dws-market-indicator', format: 'YAML', publicGroup: false, sizeBytes: null },
    { dataId: 'dws-market-indicator-minute.yaml', group: 'dws-market-indicator', format: 'YAML', publicGroup: false, sizeBytes: null },
    { dataId: 'dws-market-indicator-meta.properties', group: 'dws-market-indicator', format: 'PROPERTIES', publicGroup: false, sizeBytes: null },
    // 长组名（R104 用户实报的病类）：真实环境 227 组里 20-30 字符组名常态存在，
    // mock 只有短组名时分组列的断行/对齐病**永远不会在预览里暴露**
    // （2026-11-19 用户截图热修的教训）。从此每轮 design-review/probe/audit
    // 都带着长组名跑——2026-11-20 起长名组有两族（各 1-2 条），组头上的
    // 软断行（SoftBreakText）也有了取证对象。
    { dataId: 'hermes-data-coordinator.properties', group: 'ta-hermes-data-coordinator-svc', format: 'PROPERTIES', publicGroup: false, sizeBytes: null },
    { dataId: 'risk-control-rules.properties', group: 'ta-quote-risk-control-service', format: 'PROPERTIES', publicGroup: false, sizeBytes: null },
    { dataId: 'risk-control-thresholds.yml', group: 'ta-quote-risk-control-service', format: 'YML', publicGroup: false, sizeBytes: null },
    { dataId: 'onshore-commodity-futures-gateway.yml', group: 'onshore-commodity-futures', format: 'YML', publicGroup: false, sizeBytes: null },
  ],
  'ns-prd-0002': [
    { dataId: 'quote-trade-service.properties', group: 'DEFAULT_GROUP', format: 'PROPERTIES', publicGroup: true, sizeBytes: null },
    { dataId: 'logback-spring.xml', group: 'DEFAULT_GROUP', format: 'XML', publicGroup: true, sizeBytes: null },
    { dataId: 'quote-gateway.properties', group: 'ORDER_GROUP', format: 'PROPERTIES', publicGroup: false, sizeBytes: null },
    { dataId: 'risk-engine.properties', group: 'ORDER_GROUP', format: 'PROPERTIES', publicGroup: false, sizeBytes: null },
    { dataId: 'datasource-mysql.properties', group: 'DB_GROUP', format: 'PROPERTIES', publicGroup: false, sizeBytes: null },
    { dataId: 'redis-quote-cache.properties', group: 'REDIS_GROUP', format: 'PROPERTIES', publicGroup: false, sizeBytes: null },
    { dataId: 'hermes-data-coordinator.properties', group: 'ta-hermes-data-coordinator-svc', format: 'PROPERTIES', publicGroup: false, sizeBytes: null },
  ],
  'ns-uat-0003': [
    // uat 保持「只有 public 分组」（DEFAULT_GROUP）：这是它作为命名空间形态样本的设定
    { dataId: 'quote-trade-service.properties', group: 'DEFAULT_GROUP', format: 'PROPERTIES', publicGroup: true, sizeBytes: null },
    { dataId: 'feature-flags.json', group: 'DEFAULT_GROUP', format: 'JSON', publicGroup: true, sizeBytes: null },
    { dataId: 'monitoring-agent.properties', group: 'DEFAULT_GROUP', format: 'PROPERTIES', publicGroup: true, sizeBytes: null },
  ],
};

export function configEntriesMock(namespaceId) {
  return CONFIG_ENTRIES[namespaceId] || [];
}

/**
 * 新建配置的预览面（与 POST /config-center/publish 的 CREATE 哨兵同语义）：
 * 真把条目加进内存列表，否则预览里「新建成功」后列表永远没有这份文件——
 * 点了成功却查无此物，比按钮不可用更误导。
 */
export function addConfigEntryMock(namespaceId, row) {
  const rows = CONFIG_ENTRIES[namespaceId];
  if (!Array.isArray(rows) || !row?.dataId) return null;
  if (rows.some((item) => item.dataId === row.dataId && item.group === (row.group ?? ''))) return null;
  rows.push(row);
  return row;
}

/**
 * 受控删除（2026-11-21 波10 W-F3，flat-preview 的 POST /config-center/delete 消费）：
 * 真删内存态并回后端契约回执（namespaceId/group/dataId/deletedMd5/deletedAtEpochMs）。
 * 删不到返回 null（调用方按 CONFIG_NOT_FOUND / 404 回）——与后端「该配置已不存在」
 * 分支同语义，预览站可演示「已被他人删除」路径。deletedMd5 是 dataId 确定性伪指纹
 * （mock 内容不真算 md5，形态对即可——configContentMock 合成内容同精神）。
 */
export function deleteConfigEntryMock(namespaceId, group, dataId) {
  const rows = CONFIG_ENTRIES[namespaceId];
  if (!Array.isArray(rows) || !dataId) return null;
  // 2026-11-21 终审 P2：group 精确匹配——此前 `!group ||` 把「不传组」当跨组通配，
  // 同名 dataId 会删错组（真实后端按坐标三元组定位，public 分组是空串形态，绝不是通配）。
  const index = rows.findIndex((item) => item.dataId === dataId && item.group === (group ?? ''));
  if (index < 0) return null;
  const [removed] = rows.splice(index, 1);
  let hash = 0;
  for (const ch of `${namespaceId}/${removed.group}/${dataId}`) {
    hash = (hash * 31 + ch.charCodeAt(0)) >>> 0;
  }
  return {
    namespaceId,
    group: removed.group,
    dataId,
    deletedMd5: hash.toString(16).padStart(8, '0').repeat(4),
    deletedAtEpochMs: Date.now(),
  };
}

/**
 * 分组索引 mock（`GET /config-center/groups`）：从三个命名空间的 entries 聚合出
 * GroupIndex VO 形态（对齐 src/api/configCenter.ts 的 ConfigGroupRef：
 * namespaceId / group / configCount / staleAfterMillis）。
 *
 * 存在的理由（2026-11-20）：demo 路由表此前没有 /groups——在线演示站上
 * xns 跨命名空间面板与 ⌘K 跳转面板必落「索引读取失败」，两个检索入口
 * 在演示里等于不存在。聚合放这里（而不是 demo-backend 内联），测试可以
 * 直接 import 断言「索引计数 = entries 聚合」不漂移。
 */
export function configGroupsMock() {
  const rows = [];
  for (const ns of CONFIG_NAMESPACES_MOCK) {
    const counts = new Map();
    for (const entry of configEntriesMock(ns.namespaceId)) {
      counts.set(entry.group, (counts.get(entry.group) || 0) + 1);
    }
    for (const [group, configCount] of counts) {
      rows.push({ namespaceId: ns.namespaceId, group, configCount, staleAfterMillis: 60_000 });
    }
  }
  return rows;
}

export function configContentMock(namespaceId, group, dataId) {
  const entry = configEntriesMock(namespaceId)
    .find((item) => item.dataId === dataId && item.group === group);
  const body = [
    `# ${dataId}  @ ${namespaceId} / ${group}`,
    '# 这是设计评审用的合成内容，不含真实凭据。',
    '',
    'server.port=8080',
    'server.tomcat.max-threads=200',
    'spring.datasource.url=jdbc:mysql://mse-qa.example.com:3306/quote',
    'spring.datasource.username=quote_reader',
    'spring.datasource.password=******',
    'quote.cache.ttl-seconds=300',
    'quote.risk.enabled=true',
  ].join('\n');
  return {
    namespaceId,
    group,
    dataId,
    format: entry ? entry.format : 'PROPERTIES',
    content: body,
    sizeBytes: body.length,
    truncated: false,
    publicGroup: group === 'DEFAULT_GROUP',
  };
}

// 配置对比（跨环境）：两侧内容略有差异，用来给「并排 + 行级高亮」取证。
export function configDiffMock(leftNamespaceId, leftDataId, rightNamespaceId, rightDataId) {
  // 缺 rightDataId 且 Data ID 含 'unpaired' 时返回「未配对」——用来给这条状态取证
  if (!rightDataId && String(leftDataId).includes('unpaired')) {
    return {
      paired: false, pairingRule: 'NONE',
      leftNamespaceId, leftEnvironment: 'qa', leftGroup: 'DEFAULT_GROUP', leftDataId,
      rightNamespaceId, rightEnvironment: 'uat', rightGroup: 'DEFAULT_GROUP', rightDataId: null,
      addedLines: 0, removedLines: 0, changedLines: 0, identical: false, truncated: false, lines: [],
    };
  }
  const leftBody = [
    '# quote-trade-service.properties',
    'server.port=8080',
    'quote.cache.ttl-seconds=300',
    'quote.risk.enabled=true',
    'quote.risk.threshold=0.85',
  ].join('\n');
  const rightBody = [
    '# quote-trade-service.properties',
    'server.port=8081',
    'quote.cache.ttl-seconds=300',
    'quote.risk.enabled=true',
    'quote.risk.threshold=0.9',
    'quote.risk.alert-channel=dingtalk',
  ].join('\n');
  const leftLines = leftBody.split('\n');
  const rightLines = rightBody.split('\n');
  const lines = [];
  for (let i = 0; i < Math.max(leftLines.length, rightLines.length); i += 1) {
    const l = leftLines[i];
    const r = rightLines[i];
    if (l === r) {
      lines.push({ kind: 'SAME', leftNumber: i + 1, rightNumber: i + 1, left: l, right: r });
    } else if (l !== undefined && r !== undefined) {
      lines.push({ kind: 'CHANGED', leftNumber: i + 1, rightNumber: i + 1, left: l, right: r });
    } else if (l !== undefined) {
      lines.push({ kind: 'REMOVED', leftNumber: i + 1, rightNumber: 0, left: l, right: null });
    } else {
      lines.push({ kind: 'ADDED', leftNumber: 0, rightNumber: i + 1, left: null, right: r });
    }
  }
  const changed = lines.filter((x) => x.kind === 'CHANGED').length;
  const added = lines.filter((x) => x.kind === 'ADDED').length;
  return {
    paired: true,
    pairingRule: 'EXACT',
    leftNamespaceId,
    leftEnvironment: 'qa',
    leftGroup: 'DEFAULT_GROUP',
    leftDataId,
    rightNamespaceId,
    rightEnvironment: 'uat',
    rightGroup: 'DEFAULT_GROUP',
    rightDataId: rightDataId || leftDataId,
    addedLines: added,
    removedLines: 0,
    changedLines: changed,
    identical: changed === 0 && added === 0,
    truncated: false,
    lines,
  };
}

/**
 * MCP 接入（2026-11-17 五工作台）。
 *
 * 刻意把四种「值得被看见」的形态都放进来：
 * ① 一把只读 key（正常）、② 一把 allow-write 的 key（写仍受生产禁令）、
 * ③ 一把没有 token 的 bootstrap key（永远 401——面板要说出来，而不是留白）、
 * ④ 一把已撤销的 key（撤销态的视觉与「启用」必须能区分）。
 * 工具面照真实注册表结构（5 组），写动作带 BLOCKED_BY_POLICY。
 */
export const MCP_OVERVIEW_MOCK = {
  enabled: true,
  transport: 'streamable-http',
  // 刻意用 /infra-mcp 而不是 /mcp：quotehub 同时接入 esquerystudio starter 时就是这个路径，
  // 演示站必须能证明页面读的是 endpoint 字段，而不是写死 /mcp。
  endpoint: '/infra-mcp',
  protocolVersion: '2024-11-05',
  serverName: 'infrastructure-console',
  serverVersion: '2.0.100.RELEASE',
  productionWrite: 'BLOCKED_BY_POLICY',
  keys: [
    {
      name: 'cursor-readonly',
      tokenConfigured: true,
      permissions: ['infra:connection:view', 'infra:resource-locator:view'],
      allowWrite: false,
      effectiveAllowWrite: false,
    },
    {
      name: 'ops-bot',
      tokenConfigured: true,
      permissions: ['infra:connection:view', 'infra:connection:refresh', 'infra:resource-locator:config'],
      allowWrite: true,
      effectiveAllowWrite: true,
    },
    {
      name: 'forgotten-key',
      tokenConfigured: false,
      permissions: [],
      allowWrite: false,
      effectiveAllowWrite: false,
    },
  ],
  tools: [
    {
      name: 'infra_connections',
      // 2026-11-24：tools/list 的 inputSchema（真实 MCP 端点必下发）——演示站此前缺它，
      // 「参数定义」小表整块不渲染，用户无法在预览里审视这张表的排版。
      inputSchema: {
        type: 'object',
        required: ['action'],
        properties: {
          action: { type: 'string', description: '动作：list（列表）/ refresh（重扫来源）' },
          keyword: { type: 'string', description: '连接名 / Data ID / 实例 / Namespace 的关键词' },
          environments: { type: 'array', description: '环境过滤：prd / uat / qa' },
          page: { type: 'integer', description: '页码，从 1 开始' },
          size: { type: 'integer', description: '每页行数（上限 200）' },
        },
      },
      readOnly: false,
      actions: ['list', 'refresh'],
      actionPolicy: [
        { action: 'list', write: false, productionWrite: 'NOT_APPLICABLE' },
        { action: 'refresh', write: true, productionWrite: 'BLOCKED_BY_POLICY' },
      ],
    },
    {
      name: 'infra_resources',
      inputSchema: {
        type: 'object',
        required: ['action', 'keyword'],
        properties: {
          action: { type: 'string', description: '动作：search / refresh-single' },
          keyword: { type: 'string', description: '资源名关键词（BM25；包含匹配多重 LIKE）' },
          resourceType: { type: 'string', description: '资源类型：TABLE / TOPIC / INDEX …' },
          resourceKey: { type: 'string', description: '单资源重扫时的资源键' },
        },
      },
      readOnly: false,
      actions: ['search', 'refresh-single'],
      actionPolicy: [
        { action: 'search', write: false, productionWrite: 'NOT_APPLICABLE' },
        { action: 'refresh-single', write: true, productionWrite: 'BLOCKED_BY_POLICY' },
      ],
    },
    {
      name: 'infra_platform_links',
      inputSchema: {
        type: 'object',
        required: ['action'],
        properties: {
          action: { type: 'string', description: '动作：list / create / update / delete' },
          id: { type: 'integer', description: '链接 id（update/delete 必填）' },
          linkName: { type: 'string', description: '条目名' },
          environment: { type: 'string', description: '环境：production / uat / test' },
        },
      },
      readOnly: false,
      actions: ['list', 'create', 'update', 'delete'],
      actionPolicy: [
        { action: 'list', write: false, productionWrite: 'NOT_APPLICABLE' },
        { action: 'create', write: true, productionWrite: 'BLOCKED_BY_POLICY' },
        { action: 'update', write: true, productionWrite: 'BLOCKED_BY_POLICY' },
        { action: 'delete', write: true, productionWrite: 'BLOCKED_BY_POLICY' },
      ],
    },
    {
      name: 'infra_configs',
      inputSchema: {
        type: 'object',
        required: ['action', 'dataId'],
        properties: {
          action: { type: 'string', description: '动作：list-namespaces / list-configs / get-config / diff' },
          dataId: { type: 'string', description: '配置 Data ID' },
          namespaceId: { type: 'string', description: '命名空间 id' },
          group: { type: 'string', description: '分组' },
        },
      },
      readOnly: true,
      actions: ['list-namespaces', 'list-configs', 'get-config', 'diff'],
      actionPolicy: [
        { action: 'list-namespaces', write: false, productionWrite: 'NOT_APPLICABLE' },
        { action: 'list-configs', write: false, productionWrite: 'NOT_APPLICABLE' },
        { action: 'get-config', write: false, productionWrite: 'NOT_APPLICABLE' },
        { action: 'diff', write: false, productionWrite: 'NOT_APPLICABLE' },
      ],
    },
    {
      name: 'infra_diagnose',
      inputSchema: {
        type: 'object',
        required: ['action'],
        properties: {
          action: { type: 'string', description: '排障目标：service / resource / connection' },
          serviceId: { type: 'string', description: '服务或应用标识（action=service）' },
          resourceKey: { type: 'string', description: '逻辑资源键（action=resource）' },
          connectionId: { type: 'string', description: '连接 ID（action=connection）' },
          environment: { type: 'string', description: '环境白名单内的环境' },
          depth: { type: 'string', description: '结果深度：summary / standard / deep' },
        },
      },
      readOnly: true,
      actions: ['service', 'resource', 'connection'],
      actionPolicy: [
        { action: 'service', write: false, productionWrite: 'NOT_APPLICABLE' },
        { action: 'resource', write: false, productionWrite: 'NOT_APPLICABLE' },
        { action: 'connection', write: false, productionWrite: 'NOT_APPLICABLE' },
      ],
    },
    {
      name: 'infra_session',
      inputSchema: {
        type: 'object',
        required: [],
        properties: {
          action: { type: 'string', description: '固定为 session' },
        },
      },
      readOnly: true,
      actions: ['session'],
      actionPolicy: [
        { action: 'session', write: false, productionWrite: 'NOT_APPLICABLE' },
      ],
    },
  ],
  // 资源面 / 模板面 / 提示词面（P3）。形状与 McpResourceRegistry / McpPromptRegistry 一致：
  // 少了这三项，演示站上 02 工具目录的资源与提示词区块会只剩空态，
  // 而那正是本轮新加的两块内容。
  resources: [
    {
      uri: 'infra://connections',
      name: 'infra-connections',
      description: '连接目录：本 starter 发现到的全部基础设施连接（分页）。只读；秘钥永不出现在资源里。',
      mimeType: 'application/json',
      requiredPermission: 'infra:connection:view',
    },
    {
      uri: 'infra://resources',
      name: 'infra-resource-catalog',
      description: '资源目录：库/表/Topic/索引等资源分组（BM25 检索分页）。只读。',
      mimeType: 'application/json',
      requiredPermission: 'infra:resource-locator:view',
    },
    {
      uri: 'infra://platform-links',
      name: 'infra-platform-links',
      description: '平台链接：公司内部平台的跳转地址与账号（结构性防泄漏，不含任何秘钥字段）。只读。',
      mimeType: 'application/json',
      requiredPermission: 'infra:resource-locator:view',
    },
  ],
  resourceTemplates: [
    {
      uriTemplate: 'infra://connections/{connectionId}',
      name: 'infra-connection',
      description: '单条连接详情（按 connectionId 精确取）。',
      mimeType: 'application/json',
      requiredPermission: 'infra:connection:view',
      arguments: [{ name: 'connectionId', description: '连接 ID，形如 infra-<digest>', required: true }],
    },
    {
      uriTemplate: 'infra://resources/{resourceKey}',
      name: 'infra-resource',
      description: '单个资源分组的详情（含所在位置与结构变体）。',
      mimeType: 'application/json',
      requiredPermission: 'infra:resource-locator:view',
      arguments: [{ name: 'resourceKey', description: '资源键（resourceKey）', required: true }],
    },
  ],
  prompts: [
    {
      name: 'infra_where_service_available',
      description: '定位某个服务/资源在哪些环境可用：先用连接目录与资源目录交叉检索，再按环境汇总可用性。只读，不含生产写。',
      arguments: [
        { name: 'service', description: '服务名 / 资源名 / 关键词', required: true },
        { name: 'productType', description: '产品类型枚举名（如 MYSQL / KAFKA），可缺省', required: false },
      ],
    },
    {
      name: 'infra_compare_config_environments',
      description: '按 Data ID 对比两套环境的配置差异：用服务配置中心的 diff 动作，并明确区分「没配上对」与「两边一样」。只读。',
      arguments: [
        { name: 'dataId', description: '要对比的 Data ID', required: true },
        { name: 'leftNamespaceId', description: '左侧（通常是基线环境）命名空间 ID', required: true },
        { name: 'rightNamespaceId', description: '右侧（通常是变更环境）命名空间 ID', required: true },
        { name: 'group', description: '分组名，可缺省表示不限', required: false },
      ],
    },
    {
      name: 'infra_production_change_risk',
      description: '判断一次变更会不会碰生产：先用工具查目标环境与既有行，再给出结论。生产写在代码层硬禁。',
      arguments: [
        { name: 'tool', description: '拟调用的工具名（如 infra_platform_links）', required: true },
        { name: 'action', description: '拟调用的动作（如 update / refresh）', required: true },
        { name: 'target', description: '目标对象描述（连接名 / 资源键 / 链接 id 或环境）', required: true },
      ],
    },
  ],
  // 能力矩阵：后端按调用者的 authorities 生成。演示档与 SESSION_MOCK 保持一致（三授一缺）——
  // 缺的那项用来演示「未授能力按钮不显示」，同时矩阵本身不撒谎。
  permissionMatrix: [
    { key: 'overview', label: '查看 MCP 配置面', permission: 'infra:mcp:overview', granted: true },
    { key: 'issue', label: '签发 / 轮换密钥', permission: 'infra:mcp:key:issue', granted: true },
    { key: 'revoke', label: '撤销密钥', permission: 'infra:mcp:key:revoke', granted: true },
    { key: 'manageAll', label: '查看/管理他人密钥', permission: 'infra:mcp:key:manage-all', granted: false },
  ],
  summary: {
    keys: 3, writeKeys: 1, tools: 6, resources: 3, resourceTemplates: 2, prompts: 3, permissions: [],
  },
};

// v3.5 discovery surface mirrors McpToolRegistry: 13 tools / 76 actions.  The
// preview keeps the rows deliberately compact so the workbench exercises the
// same low-token list that production clients receive.
const MCP_V35_ACTIONS = {
  infra_session: ['session', 'security-audit'],
  infra_search: ['search'],
  infra_diagnose: ['service', 'resource', 'connection', 'triage', 'env-diff', 'blast-radius'],
  infra_connections: ['list', 'instances', 'get', 'related', 'verify', 'census', 'verification-history', 'redis-key-probe', 'cloud-api', 'dbx-config'],
  infra_resources: ['search', 'get', 'hosting', 'sources', 'refresh-policy', 'table-metadata', 'table-inspect', 'database-inspect', 'database-schema-diff', 'table-schema-diff', 'topic-health', 'topic-config', 'consumer-group-inspect', 'consumer-group-detail', 'index-inspect', 'index-mapping', 'detail-panels', 'cloud-detail', 'verify', 'live-search', 'console-link'],
  infra_configs: ['list-namespaces', 'list-groups', 'list-configs', 'get-config', 'get-configs', 'diff', 'diff-group', 'search-content', 'namespace-drift', 'list-history', 'get-history', 'list-listeners', 'publish-audit', 'referencing-resources'],
  infra_topology: ['app-dependencies', 'connection-impact'],
  infra_platform_links: ['list', 'get'],
  infra_tasks: ['get', 'list', 'cancel'],
  infra_config_write: ['publish-config', 'delete-config', 'rollback-config'],
  infra_ops_write: ['connection-refresh', 'resource-refresh-single', 'resource-refresh-stale', 'platform-link-create', 'platform-link-update', 'platform-link-delete'],
  infra_admin_read: ['calls', 'call-stats', 'keys-list', 'keys-get'],
  infra_admin_write: ['keys-rotate', 'keys-revoke'],
};

const MCP_V35_READ_ONLY = new Set([
  'infra_session', 'infra_search', 'infra_diagnose', 'infra_connections', 'infra_resources',
  'infra_configs', 'infra_topology', 'infra_platform_links', 'infra_admin_read',
]);

MCP_OVERVIEW_MOCK.tools = Object.entries(MCP_V35_ACTIONS).map(([name, actions]) => ({
  name,
  inputSchema: {
    type: 'object',
    required: ['action'],
    properties: {
      action: { type: 'string', description: `动作：${actions.join(' / ')}` },
      compact: { type: 'boolean', description: '精简投影，减少 Token' },
      fields: { type: 'array', description: '字段投影白名单' },
      detail: { type: 'string', description: 'census 明细：summary / full' },
      onlyStale: { type: 'boolean', description: '只看陈旧连接' },
      limit: { type: 'integer', description: '结果上限' },
    },
  },
  readOnly: MCP_V35_READ_ONLY.has(name),
  actions,
  actionPolicy: actions.map((action) => ({
    action,
    write: !MCP_V35_READ_ONLY.has(name),
    productionWrite: MCP_V35_READ_ONLY.has(name) ? 'NOT_APPLICABLE' : 'BLOCKED_BY_POLICY',
  })),
}));

MCP_OVERVIEW_MOCK.prompts = [
  { name: 'infra_app_dependencies', description: '查询业务应用依赖的配置、连接和资源摘要。只读。', arguments: [{ name: 'appName', required: true }] },
  { name: 'sre-incident-triage', description: '用 infra_diagnose.triage 将告警线索归因并生成下一跳只读调用。', arguments: [{ name: 'clue', required: true }] },
  { name: 'env-drift-audit', description: '用 infra_diagnose.env-diff 审计两个授权环境的配置与资源漂移。', arguments: [{ name: 'target', required: true }] },
  { name: 'change-blast-radius', description: '用 infra_diagnose.blast-radius 评估连接、资源和应用影响面。', arguments: [{ name: 'target', required: true }] },
  { name: 'connection-health-check', description: '用 infra_connections.census summary 汇总连接健康态与陈旧探活。', arguments: [{ name: 'environment', required: false }] },
  { name: 'infra_where_service_available', description: '定位服务或资源在哪些环境可用。只读。', arguments: [{ name: 'service', required: true }] },
  { name: 'infra_compare_config_environments', description: '按 Data ID 对比两套环境配置差异。只读。', arguments: [{ name: 'dataId', required: true }] },
  { name: 'infra_production_change_risk', description: '判断一次变更是否触及生产，生产写在代码层硬禁。', arguments: [{ name: 'target', required: true }] },
  { name: 'infra_troubleshoot_connection', description: '按健康态和探活时间排查连接故障。只读。', arguments: [{ name: 'connection', required: true }] },
  { name: 'infra_locate_resource', description: '跨环境定位资源并交叉确认纳管状态。只读。', arguments: [{ name: 'resource', required: true }] },
  { name: 'infra_inspect_data_metadata', description: '查看表、Topic、Redis 的数据面元信息，不返回值内容。', arguments: [{ name: 'target', required: true }] },
  { name: 'infra_connection_inventory', description: '生成连接与资源纳管清册。只读。', arguments: [] },
  { name: 'infra_export_dbx_config', description: '生成脱敏 DBX 导出配置。只读。', arguments: [{ name: 'connectionId', required: true }] },
  { name: 'infra_metadata_freshness', description: '诊断元数据新鲜度并仅刷新非生产陈旧源。只读计划。', arguments: [{ name: 'environment', required: false }] },
];
MCP_OVERVIEW_MOCK.summary = {
  ...MCP_OVERVIEW_MOCK.summary,
  tools: 13,
  prompts: 14,
};

/**
 * MCP 密钥台账（`GET /infrastructure/mcp/keys` 的合成形状）。
 *
 * 形状严格对齐 `McpKeyRecord.redacted()`：**绝不含 keyHash 与明文**，只给 prefix。
 * 演示站上这一份让「台账 + Inspector + 一次性明文弹窗」三条链路都能被真实点击，
 * 而不是只有一张空态截图。
 */
const MCP_KEY_MOCK = [
  {
    id: 'kb-readonly01',
    prefix: 'infra_mcp_ro01',
    name: 'cursor-readonly',
    owner: 'zhangsan',
    role: 'OPERATOR',
    allowedTools: ['infra_connections', 'infra_resources', 'infra_configs'],
    permissions: ['infra:connection:view', 'infra:resource-locator:view', 'infra:config:view'],
    requestsPerMinute: 60,
    dailyQuota: 5000,
    monthlyQuota: 100000,
    enabled: true,
    createdAt: minutesAgo(12 * DAY),
    expiresAt: minutesAgo(-78 * DAY),
    lastUsedAt: minutesAgo(42 * MIN),
    revokedAt: null,
    requestCount: 1843,
    errorCount: 27,
    toolCounts: { infra_connections: 1204, infra_resources: 512, infra_configs: 127 },
    dailyCounts: {
      [utcDayKey(0)]: 128,
      [utcDayKey(-DAY)]: 96,
      [utcDayKey(-2 * DAY)]: 143,
    },
    auditLog: [
      { action: 'create', actor: 'zhangsan', role: 'OPERATOR', at: minutesAgo(12 * DAY) },
    ],
    recentCalls: [
      {
        at: minutesAgo(42 * MIN), method: 'tools/call', tool: 'infra_connections', ok: true, ms: 38,
        requestId: 'req-9f2c1a', ip: '10.20.31.7', remoteIp: '10.20.31.7', ua: 'cursor/0.47', http: 'POST /quotehub/mcp',
        transport: 'http', keyId: 'kb-readonly01', keyName: 'cursor-readonly', billable: true,
      },
    ],
    lastTool: 'infra_connections',
    secretSaved: true,
    todayCount: 128,
    monthCount: 902,
    expired: false,
    revoked: false,
    allowWrite: false,
    // 凭据口径（2026-11-20）：外部只读客户端只给连接串——ops-bot 不带该字段（= full，
    // 验证「full 不渲染徽标」），legacy-dashboard 给 meta（验证最紧档），三态在演示站同屏可见。
    credentialScope: 'endpoint',
  },
  {
    id: 'kb-opswrite1',
    prefix: 'infra_mcp_rw02',
    name: 'ops-bot',
    owner: 'lisi',
    role: 'ADMIN',
    allowedTools: ['infra_connections', 'infra_resources', 'infra_platform_links'],
    permissions: ['infra:connection:view', 'infra:connection:refresh', 'infra:resource-locator:config'],
    requestsPerMinute: 120,
    // 刻意让它接近日配额（402/450 ≈ 89%）：否则演示站上「即将耗尽」永远是 0，
    // 那个可点读数与它的下钻在截图里根本看不见。
    dailyQuota: 450,
    monthlyQuota: 500000,
    enabled: true,
    createdAt: minutesAgo(5 * DAY),
    expiresAt: null,
    lastUsedAt: minutesAgo(3 * MIN),
    revokedAt: null,
    requestCount: 4210,
    errorCount: 118,
    toolCounts: { infra_connections: 2900, infra_resources: 1180, infra_platform_links: 130 },
    dailyCounts: {
      [utcDayKey(0)]: 402,
      [utcDayKey(-DAY)]: 511,
      [utcDayKey(-3 * DAY)]: 288,
      [utcDayKey(-5 * DAY)]: 176,
    },
    auditLog: [
      { action: 'rotate', actor: 'lisi', role: 'ADMIN', at: minutesAgo(2 * DAY) },
      { action: 'create', actor: 'lisi', role: 'ADMIN', at: minutesAgo(5 * DAY) },
    ],
    recentCalls: [
      {
        at: minutesAgo(3 * MIN), method: 'tools/call', tool: 'infra_resources', ok: true, ms: 214,
        requestId: 'req-7d10bb', ip: '10.20.31.90', remoteIp: '10.20.9.4', ua: 'python-httpx/0.27', http: 'POST /quotehub/mcp',
        transport: 'http', keyId: 'kb-opswrite1', keyName: 'ops-bot', billable: true,
      },
      {
        at: minutesAgo(21 * MIN), method: 'tools/call', tool: 'infra_connections', ok: false, ms: 1400,
        requestId: 'req-4aa901', ip: '10.20.31.90', remoteIp: '10.20.31.90', ua: 'python-httpx/0.27', http: 'POST /quotehub/mcp',
        transport: 'http', keyId: 'kb-opswrite1', keyName: 'ops-bot', billable: true,
      },
    ],
    lastTool: 'infra_resources',
    secretSaved: true,
    todayCount: 402,
    monthCount: 1377,
    expired: false,
    revoked: false,
    allowWrite: true,
  },
  {
    id: 'kb-revoked01',
    prefix: 'infra_mcp_old03',
    name: 'legacy-dashboard',
    owner: 'zhangsan',
    role: 'VIEWER',
    allowedTools: ['infra_connections'],
    permissions: ['infra:connection:view'],
    requestsPerMinute: 30,
    dailyQuota: 2000,
    monthlyQuota: 50000,
    enabled: false,
    createdAt: minutesAgo(40 * DAY),
    expiresAt: minutesAgo(8 * DAY),
    lastUsedAt: minutesAgo(9 * DAY),
    revokedAt: minutesAgo(8 * DAY),
    requestCount: 311,
    errorCount: 4,
    toolCounts: { infra_connections: 311 },
    dailyCounts: {},
    auditLog: [
      { action: 'revoke', actor: 'zhangsan', role: 'OPERATOR', at: minutesAgo(8 * DAY) },
    ],
    recentCalls: [],
    lastTool: 'infra_connections',
    secretSaved: false,
    todayCount: 0,
    monthCount: 0,
    expired: true,
    revoked: true,
    allowWrite: false,
    credentialScope: 'meta',
  },
];

/** `GET /infrastructure/mcp/keys` 的整体包（台账 + 伴生信息）。 */
export const MCP_KEYS_MOCK = {
  keys: MCP_KEY_MOCK,
  caller: { username: 'zhangsan', role: 'OPERATOR', canManageAll: false, canIssue: true, canRevoke: true },
  canManageAll: false,
  limits: {
    maxKeysPerOwner: 10,
    adminMaxKeysPerOwner: 100,
    roleCaps: {
      VIEWER: { requestsPerMinute: 30, dailyQuota: 2000, monthlyQuota: 50000, maxExpiresInDays: 7 },
      OPERATOR: { requestsPerMinute: 120, dailyQuota: 20000, monthlyQuota: 500000, maxExpiresInDays: 90 },
      ADMIN: { requestsPerMinute: 600, dailyQuota: 200000, monthlyQuota: 5000000, maxExpiresInDays: 3650 },
    },
  },
  availableTools: [
    { name: 'infra_connections', readOnly: false, actions: ['list', 'refresh'] },
    { name: 'infra_resources', readOnly: false, actions: ['search', 'refresh-single'] },
    { name: 'infra_platform_links', readOnly: false, actions: ['list', 'create', 'update', 'delete'] },
    { name: 'infra_configs', readOnly: true, actions: ['list-namespaces', 'list-configs', 'get-config', 'diff'] },
    { name: 'infra_session', readOnly: true, actions: ['session'] },
  ],
  auditRetentionDays: 30,
};

/** `GET /infrastructure/mcp/keys/calls` 的合成包（source 如实标 P1 的预览口径）。 */
export const MCP_CALLS_MOCK = {
  calls: [
    {
      at: minutesAgo(3 * MIN), method: 'tools/call', tool: 'infra_resources', ok: true, ms: 214,
      requestId: 'req-7d10bb', ip: '10.20.31.90', remoteIp: '10.20.9.4', ua: 'python-httpx/0.27',
      http: 'POST /quotehub/mcp', transport: 'http', keyId: 'kb-opswrite1', keyName: 'ops-bot',
      owner: 'lisi', billable: true,
    },
    {
      at: minutesAgo(21 * MIN), method: 'tools/call', tool: 'infra_connections', ok: false, ms: 1400,
      requestId: 'req-4aa901', ip: '10.20.31.90', remoteIp: '10.20.31.90', ua: 'python-httpx/0.27',
      http: 'POST /quotehub/mcp', transport: 'http', keyId: 'kb-opswrite1', keyName: 'ops-bot',
      owner: 'lisi', billable: true,
    },
    {
      at: minutesAgo(42 * MIN), method: 'tools/call', tool: 'infra_connections', ok: true, ms: 38,
      requestId: 'req-9f2c1a', ip: '10.20.31.7', remoteIp: '10.20.31.7', ua: 'cursor/0.47',
      http: 'POST /quotehub/mcp', transport: 'http', keyId: 'kb-readonly01', keyName: 'cursor-readonly',
      owner: 'zhangsan', billable: true,
    },
    {
      at: minutesAgo(90 * MIN), method: 'tools/list', tool: 'tools/list', ok: true, ms: 6,
      requestId: 'req-1c33de', ip: '10.20.31.7', remoteIp: '10.20.31.7', ua: 'cursor/0.47',
      http: 'POST /quotehub/mcp', transport: 'http', keyId: 'kb-readonly01', keyName: 'cursor-readonly',
      owner: 'zhangsan', billable: false,
    },
  ],
  count: 4,
  // 后端真实响应带 limit 与 truncated：只有 count 时界面会把「最近 500 条」说成「共 500 条」
  limit: 500,
  truncated: false,
  retentionDays: 30,
  source: 'key-recent-calls',
};

/**
 * 把留档 mock 扩到 n 条（同一批样本循环 + 改写时间与 requestId）。
 *
 * <p>为什么需要：真实后端一次最多返回 2000 条留档，而演示数据只有 4 条——
 * 「2000 条时页面还转得动吗、筛选还准吗」从来没被测过。用 `FLAT_PREVIEW_CALLS=2000`
 * 打开这一档可以直接量渲染耗时与 DOM 规模。
 *
 * <p>时间按每轮 7 分钟往回铺，保证「近 1 小时 / 近 24 小时」这类时间窗筛选
 * 在扩量后仍然有真实的分布，而不是所有行挤在同一秒。
 */
export function scaleCalls(base, n) {
  const total = Number(n);
  if (!Number.isFinite(total) || total <= base.calls.length) {
    return base;
  }
  const calls = Array.from({ length: total }, (_, i) => {
    const src = base.calls[i % base.calls.length];
    const round = Math.floor(i / base.calls.length);
    return {
      ...src,
      // MIN 是「分钟数」，换算成毫秒要乘 60_000（2026-11-18 修过同类单位错）
      at: src.at - round * 7 * 60_000,
      requestId: `req-${(0x100000 + i).toString(16)}`,
    };
  });
  // 扩量后必然取满上限：truncated 为 true，界面据此说「可能还有更多」
  return { ...base, calls, count: total, limit: total, truncated: true };
}

/*
 * ── 2026-11-24：能力可复现补全（每个可点开的抽屉/面板都要有真数据）──────
 *
 * 预览站此前对这些端点回 null，页面表现为「点了没反应 / 面板空白 / 文案带 undefined」：
 * 关联资源、关联配置、只读验证历史、导出模板预览、Redis key 探针、索引/分区/消费组
 * 定义、实时面板、实例×类型矩阵、收养审计、单条验证、控制台跳转、资源备注。
 * 数据一律合成且标注，不含任何真实凭据。
 */

export function connectionVerificationHistoryMock() {
  const base = Date.now();
  return {
    status: 'AVAILABLE',
    reasonCode: null,
    records: [0, 1, 2].map((i) => ({
      connectivityStatus: 'REACHABLE',
      reasonCode: null,
      verifiedAt: new Date(base - i * 6 * 3600000).toISOString(),
      latencyMs: 18 + i * 7,
      sourceLabel: i === 0 ? 'QUICK_VERIFY' : 'SCHEDULED_VERIFY',
    })),
  };
}

export function connectionTemplatePreviewMock(connectionId, templateKey) {
  const filename = `${connectionId}.${templateKey?.outputFormat === 'YAML' ? 'yaml' : 'properties'}`;
  return {
    renderable: true,
    blockReason: null,
    filename,
    truncated: false,
    content: `# ${filename}\n# 合成预览：占位值已脱敏，不含真实凭据\nspring.datasource.url=jdbc:mysql://mse-qa.example.com:3306/quote\nspring.datasource.username=quote_reader\nspring.datasource.password=******\n`
      + `quote.cache.ttl-seconds=300\n`,
  };
}

export function connectionRelatedResourcesMock(connectionId, limit = 200) {
  const conn = ALL_CONNECTIONS.find((row) => row.connectionId === connectionId);
  if (!conn) return { total: 0, truncated: false, rows: [] };
  const sameProduct = ALL_RESOURCES.filter(
    (row) => row.productType === conn.productType && row.environments.includes(conn.environment),
  );
  const matched = sameProduct.length ? sameProduct : ALL_RESOURCES.filter(
    (row) => row.environments.includes(conn.environment),
  );
  const cap = Math.max(1, Number(limit) || 200);
  const picked = matched.slice(0, Math.min(cap, 8));
  return {
    total: matched.length,
    truncated: matched.length > picked.length,
    rows: picked.map((row) => ({
      resourceKey: row.resourceKey,
      logicalResourceName: row.logicalResourceName,
      displayName: row.resourceName,
      productType: row.productType,
      environments: row.environments,
      locationCount: row.instanceCount,
    })),
  };
}

/** 连接实例聚合视图 mock（`GET /infrastructure/connections/instances`）：按 (productType, instanceId) 聚合。 */
export function connectionInstancesMock(search) {
  const get = (key) => (search && typeof search.get === 'function' ? search.get(key) : null);
  const getAll = (key) => {
    if (!search || typeof search.getAll !== 'function') return [];
    return search.getAll(key).flatMap((v) => String(v).split(',')).map((s) => s.trim()).filter(Boolean);
  };
  const keyword = (get('keyword') || '').trim().toLowerCase();
  const productTypes = new Set(getAll('productTypes').map((v) => v.toUpperCase()));
  const environments = new Set(getAll('environments').map((v) => v.toLowerCase()));
  const pageNum = Math.max(1, Number(get('pageNum') || 1));
  const pageSize = Math.max(1, Math.min(200, Number(get('pageSize') || 20)));

  const filtered = ALL_CONNECTIONS.filter((row) => {
    if (productTypes.size && !productTypes.has(String(row.productType || '').toUpperCase())) return false;
    if (environments.size) {
      const env = String(row.environment || '').toLowerCase();
      const envMatch = environments.has(env) || (env === 'prd' && environments.has('prod')) || (env === 'prod' && environments.has('prd'));
      if (!envMatch) return false;
    }
    if (keyword) {
      const hay = [row.displayName, row.instanceName, row.instanceId, row.endpointSummary, row.dataId, row.productType]
        .filter(Boolean).join(' ').toLowerCase();
      if (!hay.includes(keyword)) return false;
    }
    return true;
  });

  const groups = new Map();
  for (const row of filtered) {
    const key = `${row.productType || 'UNKNOWN'}|${row.instanceId || row.connectionId}`;
    let group = groups.get(key);
    if (!group) {
      group = {
        instanceKey: key,
        instanceId: row.instanceId || null,
        productType: row.productType || null,
        instanceName: row.instanceName || row.displayName,
        endpointSummary: row.endpointSummary || null,
        environments: [],
        connectionCount: 0,
        healthyCount: 0,
        unassigned: !row.instanceId,
        records: [],
      };
      groups.set(key, group);
    }
    group.records.push(row);
    group.connectionCount += 1;
    if (row.healthState === 'HEALTHY') group.healthyCount += 1;
    if (row.environment && !group.environments.includes(row.environment)) {
      group.environments.push(row.environment);
    }
  }
  const allInstances = [...groups.values()];
  const start = (pageNum - 1) * pageSize;
  return {
    instances: allInstances.slice(start, start + pageSize),
    total: allInstances.length,
    totalConnections: filtered.length,
    snapshotVersion: CONNECTION_MOCK.snapshotVersion,
    fromCache: false,
    cacheExpiresAt: CONNECTION_MOCK.cacheExpiresAt,
    warnings: [],
    sourceStatuses: CONNECTION_MOCK.sourceStatuses,
  };
}

/** 资源目录条件检索 mock（`POST /infrastructure/resource-locator/search`）：真实过滤 keyword/types/envs/products/parentPath。 */
export function searchResourcesMock(payload = {}) {
  const req = payload && typeof payload === 'object' ? payload : {};
  const keyword = String(req.keyword || '').trim().toLowerCase();
  const matchMode = String(req.matchMode || 'CONTAINS').toUpperCase();
  const resourceTypes = Array.isArray(req.resourceTypes) && req.resourceTypes.length
    ? new Set(req.resourceTypes.map((v) => String(v).toUpperCase())) : null;
  const productTypes = Array.isArray(req.productTypes) && req.productTypes.length
    ? new Set(req.productTypes.map((v) => String(v).toUpperCase())) : null;
  const structureStatuses = Array.isArray(req.structureStatuses) && req.structureStatuses.length
    ? new Set(req.structureStatuses.map((v) => String(v).toUpperCase())) : null;
  const normEnv = (env) => {
    const s = String(env || '').trim().toLowerCase();
    return s === 'prd' || s === 'production' ? 'prod' : s;
  };
  const environments = Array.isArray(req.environments) && req.environments.length
    ? new Set(req.environments.map(normEnv)) : null;
  const parentPath = String(req.parentPath || '').trim().toLowerCase();
  const pageNum = Math.max(1, Number(req.pageNum || 1));
  const pageSize = Math.max(1, Math.min(200, Number(req.pageSize || 50)));

  const matched = ALL_RESOURCES.filter((row) => {
    if (resourceTypes && !resourceTypes.has(String(row.resourceType || '').toUpperCase())) return false;
    if (productTypes && !productTypes.has(String(row.productType || '').toUpperCase())) return false;
    if (structureStatuses && !structureStatuses.has(String(row.structureStatus || '').toUpperCase())) return false;
    if (environments && !(row.environments || []).some((e) => environments.has(normEnv(e)))) return false;
    if (parentPath) {
      const parents = (row.parentPaths || []).map((p) => String(p).toLowerCase());
      if (!parents.includes(parentPath)) return false;
    }
    if (keyword) {
      const names = [row.resourceName, row.logicalResourceName, row.resourceKey].map((v) => String(v || '').toLowerCase());
      if (matchMode === 'EXACT') {
        if (!names.some((n) => n === keyword)) return false;
      } else if (matchMode === 'PREFIX') {
        if (!names.some((n) => n.startsWith(keyword))) return false;
      } else {
        const hay = [...names, String(row.productType || '').toLowerCase(), ...(row.parentPaths || []).map((p) => String(p).toLowerCase())];
        if (!hay.some((h) => h.includes(keyword))) return false;
      }
    }
    return true;
  });

  const start = (pageNum - 1) * pageSize;
  return {
    total: matched.length,
    totalReliable: true,
    records: matched.slice(start, start + pageSize),
  };
}

/** 安全只读 Redis Key 探活 mock（`POST /infrastructure/connections/{id}/redis-key/probe`）。 */
export function redisKeyProbeMock(connectionId, rawKey) {
  const key = String(rawKey || '').trim();
  const notFound = !key || /missing|notfound|none|empty/i.test(key);
  if (notFound) {
    return {
      connectionId,
      key,
      outcome: 'NOT_FOUND',
      type: null,
      ttlSeconds: null,
      message: '连接可达，Key 不存在（演示合成数据）',
    };
  }
  return {
    connectionId,
    key,
    outcome: 'FOUND',
    type: 'string',
    ttlSeconds: 1800,
    value: JSON.stringify({ demo: true, key, status: 'ACTIVE', ttl: 1800, note: '合成演示值（测试环境只读脱敏）' }, null, 2),
    valueTruncated: false,
    message: '连接可达，Key 存在（演示合成数据）',
  };
}

/** 云 OpenAPI 实时卡 mock（`GET /infrastructure/cloud/resource-detail`）：支持 RocketMQ 5 / Kafka / RabbitMQ 全视图与 IP 联动。 */
export function cloudResourceDetailMock(search) {
  const get = (key) => (search && typeof search.get === 'function' ? search.get(key) : null);
  const resourceKey = get('resourceKey') || 'res-005';
  const operation = get('operation') || 'consumer-groups';
  const envParam = get('environment') || '';
  const groupIdParam = get('groupId') || '';
  const resource = ALL_RESOURCES.find((r) => r.resourceKey === resourceKey) || ALL_RESOURCES[4];
  const envs = resource.environments?.length ? resource.environments : ['qa'];
  const activeEnv = envParam || envs[0];
  const isRocket = resource.productType === 'ROCKETMQ';
  const isRabbit = resource.productType === 'RABBITMQ';
  const provider = isRocket ? 'TENCENT' : (isRabbit ? 'TENCENT' : 'ALIYUN');
  const product = isRocket ? 'ROCKETMQ5' : (isRabbit ? 'TRABBIT' : 'CKAFKA');
  const locationCandidates = envs.map((env) => ({
    environment: env,
    effectiveEnvironment: env,
    providerType: provider,
    instanceId: `${env}-${product.toLowerCase()}-01`,
    instanceName: `${env}-${product.toLowerCase()}-01`,
    regionId: provider === 'TENCENT' ? 'ap-shanghai' : 'cn-hangzhou',
  }));
  const base = {
    available: true,
    provider,
    product,
    region: provider === 'TENCENT' ? 'ap-shanghai' : 'cn-hangzhou',
    topic: resource.resourceName,
    groupId: groupIdParam || (resource.resourceType === 'CONSUMER_GROUP' ? resource.resourceName : (isRocket ? 'quote_mq_retry_group' : 'quote_csci_consumer_group')),
    location: locationCandidates.find((c) => c.environment === activeEnv) || locationCandidates[0],
    locationCandidates,
  };

  if (operation === 'queues' || resource.resourceType === 'QUEUE') {
    if (operation === 'queue-metrics') {
      return {
        ...base,
        result: {
          metrics: {
            quote_order_dispatch_queue: { messages: 14, consumers: 3 },
            quote_notify_dlq: { messages: 3, consumers: 1 },
          },
        },
      };
    }
    return {
      ...base,
      product: 'TRABBIT',
      result: {
        Response: {
          TotalCount: 2,
          QueueInfoList: [
            {
              QueueName: 'quote_order_dispatch_queue',
              MessageHeapCount: 14,
              ConsumerDetail: { ConsumersNumber: 3 },
              VirtualHost: '/quote',
              QueueType: 'quorum',
              Durable: true,
              AutoDelete: false,
              Exclusive: false,
              MessageRateIn: '42/s',
              MessageRateOut: '41/s',
              Remark: '订单派发主队列（合成数据）',
            },
            {
              QueueName: 'quote_notify_dlq',
              MessageHeapCount: 3,
              ConsumerDetail: { ConsumersNumber: 1 },
              VirtualHost: '/quote',
              QueueType: 'classic',
              Durable: true,
              AutoDelete: false,
              Exclusive: false,
              MessageRateIn: '1/s',
              MessageRateOut: '1/s',
              Remark: '通知死信队列（合成数据）',
            },
          ],
        },
      },
    };
  }

  if (operation === 'consumer-groups') {
    const groups = isRocket
      ? [
        { consumerGroupId: 'quote_mq_retry_group' },
        { consumerGroupId: 'quote_notify_group' },
      ]
      : [
        { consumerGroupId: 'quote_csci_consumer_group' },
        { consumerGroupId: 'quote_market_sink_group' },
      ];
    return { ...base, result: { GroupList: groups } };
  }

  if (operation === 'topic-detail') {
    const subGroup = isRocket ? 'quote_mq_retry_group' : 'quote_csci_consumer_group';
    return {
      ...base,
      view: {
        topicInfo: {
          TopicName: resource.resourceName,
          TopicType: isRocket ? 'NORMAL' : 'TOPIC',
          PartitionNum: 6,
          QueueNum: 6,
          ReplicaNum: 2,
          MsgTTL: 72,
          SubscriptionCount: 2,
          Status: 'RUNNING',
          Remark: `${resource.productType} 演示 Topic 实时详情`,
        },
        subscriptions: [
          { ConsumerGroup: subGroup, IsOnline: true, ConsumeType: 'PUSH', SubString: '*', ExpressionType: 'TAG', ConsumerLag: mockLagSample('consumer') },
          { ConsumerGroup: isRocket ? 'quote_notify_group' : 'quote_market_sink_group', IsOnline: true, ConsumeType: 'PUSH', SubString: 'TRADE||ALERT', ExpressionType: 'TAG', ConsumerLag: 12 },
        ],
        topicPartitions: [0, 1, 2, 3, 4, 5].map((p) => ({
          TopicName: resource.resourceName,
          Partition: p,
          MinOffset: 10000 + p * 500,
          MaxOffset: 24500 + p * 820,
          MessageCount: 14500 + p * 320,
          LastUpdateTimestamp: Date.now() - p * 12000,
        })),
      },
      result: { topic: resource.resourceName, partitions: 6 },
    };
  }

  if (operation === 'consumer-connections' || operation === 'consumer-members') {
    return {
      ...base,
      view: {
        members: [
          { ClientId: `${base.groupId}@10.20.31.101#18421`, ClientAddr: '10.20.31.101:51234', Language: 'JAVA', Version: '5.1.4', MessageModel: 'CLUSTERING' },
          { ClientId: `${base.groupId}@10.20.31.102#19012`, ClientAddr: '10.20.31.102:51890', Language: 'JAVA', Version: '5.1.4', MessageModel: 'CLUSTERING' },
          { ClientId: `${base.groupId}@10.20.31.103#17605`, ClientAddr: '10.20.31.103:52011', Language: 'JAVA', Version: '5.1.4', MessageModel: 'CLUSTERING' },
        ],
      },
    };
  }

  if (operation === 'consumer-client-topics') {
    const mainTopic = isRocket ? 'quote_mq_retry' : 'quote_csci_notify';
    return {
      ...base,
      view: {
        topicLag: [
          { TopicName: mainTopic, PartitionCount: 6, ReadyCount: 42, InflightCount: 8, DeliveryDuration: 18, ConsumerLag: 50, QueueNum: 6, SubString: '*', LastUpdateTime: Date.now() - 8000 },
        ],
        topicLagSource: 'demo-cloud-openapi',
      },
    };
  }

  // 默认 consumer-lag：带完整 groupInfo + topicLag + partitionLag（含 ClientId/ClientIp，支持点击实例 IP 联动筛选！）
  const targetTopic = resource.resourceType === 'TOPIC'
    ? resource.resourceName
    : (isRocket ? 'quote_mq_retry' : 'quote_csci_notify');
  const hosts = ['10.20.31.101', '10.20.31.102', '10.20.31.103'];
  const partitionLag = [0, 1, 2, 3, 4, 5].map((p) => {
    const ip = hosts[p % hosts.length];
    const lag = p === 1 ? 86 : (p === 4 ? 24 : 0);
    const brokerOffset = 24500 + p * 820;
    return {
      TopicName: targetTopic,
      Partition: p,
      BrokerOffset: brokerOffset,
      ConsumerOffset: brokerOffset - lag,
      ConsumerLag: lag,
      ClientId: `${base.groupId}@${ip}#${18421 + (p % 3) * 100}`,
      ClientIp: `${ip}:51${234 + (p % 3) * 300}`,
    };
  });
  const totalLag = partitionLag.reduce((sum, r) => sum + r.ConsumerLag, 0);
  return {
    ...base,
    view: {
      groupInfo: {
        ConsumerGroup: base.groupId,
        State: 'Stable',
        ConsumeType: 'PUSH',
        MessageModel: 'CLUSTERING',
        TotalLag: totalLag,
        TotalTopic: 1,
        TotalPartition: partitionLag.length,
        memberCount: hosts.length,
        MaxRetryTimes: 16,
      },
      topicLag: [
        {
          TopicName: targetTopic,
          PartitionCount: partitionLag.length,
          ReadyCount: totalLag,
          InflightCount: 6,
          DeliveryDuration: 14,
          ConsumerLag: totalLag,
          QueueNum: partitionLag.length,
          SubString: '*',
          LastConsumeTimestamp: Date.now() - 5000,
        },
      ],
      partitionLag,
    },
    result: { groupId: base.groupId, totalLag },
  };
}

/** 配置引用资源反查 mock（`GET /infrastructure/config-center/referencing-resources`）。 */
export function configReferencingResourcesMock(dataId) {
  const needle = String(dataId || '').toLowerCase();
  const picked = ALL_RESOURCES.filter((r) => {
    if (needle.includes('mysql') || needle.includes('trade')) return r.productType === 'MYSQL';
    if (needle.includes('kafka')) return r.productType === 'KAFKA';
    if (needle.includes('redis')) return r.productType === 'REDIS';
    return r.productType === 'MYSQL' || r.productType === 'KAFKA';
  }).slice(0, 5);
  return {
    accessible: true,
    truncated: false,
    errorCode: null,
    resources: picked.map((r) => ({
      resourceKey: r.resourceKey,
      resourceName: r.resourceName,
      resourceType: r.resourceType,
      productType: r.productType,
      environment: r.environments[0] || 'qa',
      logicalFamilyKey: r.structureStatus === 'STRUCTURE_DRIFT' ? 'f4a91c82b0e1' : null,
      locationHealth: r.environments[0] === 'uat' ? 'DEGRADED' : 'HEALTHY',
    })),
  };
}

export function connectionRelatedConfigsMock(connectionId) {
  const conn = ALL_CONNECTIONS.find((row) => row.connectionId === connectionId);
  if (!conn) return null;
  const ns = CONFIG_NAMESPACES_MOCK.find((row) => row.environment === conn.environment);
  if (!ns) return [];
  return configEntriesMock(ns.namespaceId).slice(0, 3).map((entry) => ({
    namespaceId: ns.namespaceId,
    namespaceName: ns.namespaceName,
    group: entry.group,
    dataId: entry.dataId,
    configFormat: entry.format,
    environment: ns.environment,
  }));
}

/** 实时面板（`/{resourceKey}/detail-panels`）：三类 section 各一份，形状与 VO 一致。 */
/* 堆积量的确定性波动（2026-11-25）：按 3 秒一格的请求时刻取正弦偏移，使连续刷新
   得到**不同**样本（sparkline 才画得出趋势）；同一时刻重复请求结果一致，便于断言。 */
function mockLagSample(kind) {
  const bucket = Math.floor(Date.now() / 3000);
  const base = kind === 'consumer' ? 120 : 48;
  const swing = kind === 'consumer' ? 60 : 24;
  return base + Math.round(swing * Math.abs(Math.sin(bucket / 3)));
}

export function resourcePanelsMock(resourceKey, environment) {
  const resource = ALL_RESOURCES.find((row) => row.resourceKey === resourceKey);
  const name = resource?.resourceName ?? resourceKey;
  const env = environment || resource?.environments?.[0] || 'qa';
  const product = resource?.productType || 'MYSQL';
  const type = resource?.resourceType || 'TABLE';
  const lagConsumer = String(mockLagSample('consumer'));
  const lagIndex = String(mockLagSample('index'));

  if (product === 'KAFKA' && type === 'TOPIC') {
    return {
      panelKind: 'KAFKA_TOPIC',
      generatedAtEpochMs: Date.now(),
      ttlSeconds: 60,
      sections: [
        {
          key: 'overview',
          title: 'Kafka Topic 概览',
          type: 'METRICS',
          metrics: [
            { label: '分区数', value: '6', unit: '个', hint: '在线 ISR 完整', state: 'OK' },
            { label: '副本因子', value: '2', unit: '份', hint: null, state: 'OK' },
            { label: '活跃消费组', value: '2', unit: '组', hint: null, state: 'OK' },
          ],
          note: `合成数据 · ${env.toUpperCase()}`,
        },
        {
          key: 'topic',
          title: 'Topic 关键属性',
          type: 'KV_TABLE',
          entries: [
            { label: 'Topic 名称', value: name, hint: null, state: 'OK' },
            { label: '保留时长', value: '72 小时', hint: 'retention.ms=259200000', state: 'OK' },
            { label: '消费堆积', value: lagConsumer, hint: '近 5 分钟累计未确认消息', state: 'OK' },
          ],
        },
        {
          key: 'groups',
          title: '关联消费组',
          type: 'CHILD_TABLE',
          columns: ['消费组', '状态', '成员数', '总堆积'],
          rows: [
            ['quote_csci_consumer_group', 'STABLE', '3', lagConsumer],
            ['quote_market_sink_group', 'STABLE', '2', '12'],
          ],
          note: '点击消费组名可在抽屉内直钻详情',
        },
      ],
    };
  }

  if (product === 'KAFKA' && type === 'CONSUMER_GROUP') {
    return {
      panelKind: 'KAFKA_CONSUMER_GROUP',
      generatedAtEpochMs: Date.now(),
      ttlSeconds: 60,
      sections: [
        {
          key: 'overview',
          title: 'Kafka 消费组概览',
          type: 'METRICS',
          metrics: [
            { label: '状态', value: 'STABLE', unit: null, hint: '消费稳定', state: 'OK' },
            { label: '在线成员', value: '3', unit: '个', hint: null, state: 'OK' },
            { label: '总堆积', value: lagConsumer, unit: '条', hint: null, state: 'OK' },
          ],
          note: `合成数据 · ${env.toUpperCase()}`,
        },
        {
          key: 'group',
          title: '消费组元信息',
          type: 'KV_TABLE',
          entries: [
            { label: '消费组', value: name, hint: null, state: 'OK' },
            { label: '分区分配策略', value: 'cooperative-sticky', hint: null, state: 'OK' },
            { label: '消费堆积', value: lagConsumer, hint: '实时位点差', state: 'OK' },
          ],
        },
        {
          key: 'partitions',
          title: '订阅 Topic 与分区位点',
          type: 'CHILD_TABLE',
          columns: ['Topic', '分区', '提交位点', '堆积量'],
          rows: [
            ['quote_csci_notify', '0', '24,500', '0'],
            ['quote_csci_notify', '1', '25,234', '86'],
            ['quote_market_depth', '0', '18,920', '24'],
          ],
          note: '点击 Topic 名可在抽屉内直钻详情',
        },
      ],
    };
  }

  if (product === 'ROCKETMQ' && type === 'TOPIC') {
    return {
      panelKind: 'ROCKETMQ_TOPIC',
      generatedAtEpochMs: Date.now(),
      ttlSeconds: 60,
      sections: [
        {
          key: 'overview',
          title: 'RocketMQ Topic 概览',
          type: 'METRICS',
          metrics: [
            { label: '队列数', value: '8', unit: '个', hint: '写 8 / 读 8', state: 'OK' },
            { label: '消息类型', value: '普通消息', unit: null, hint: null, state: 'OK' },
            { label: '订阅组', value: '2', unit: '组', hint: null, state: 'OK' },
          ],
          note: `合成数据 · ${env.toUpperCase()}`,
        },
        {
          key: 'topic',
          title: '路由与属性',
          type: 'KV_TABLE',
          entries: [
            { label: 'Topic', value: name, hint: null, state: 'OK' },
            { label: '权限', value: '6 (读写)', hint: null, state: 'OK' },
            { label: '消费堆积', value: lagConsumer, hint: '各订阅组堆积汇总', state: 'OK' },
          ],
        },
        {
          key: 'groups',
          title: '订阅消费组',
          type: 'CHILD_TABLE',
          columns: ['消费组', '消费模式', '在线实例', '堆积量'],
          rows: [
            ['quote_mq_retry_group', 'CLUSTERING', '3', lagConsumer],
            ['quote_notify_group', 'CLUSTERING', '2', '8'],
          ],
          note: '点击消费组名可在抽屉内直钻详情',
        },
      ],
    };
  }

  if (product === 'ROCKETMQ' && type === 'CONSUMER_GROUP') {
    return {
      panelKind: 'ROCKETMQ_CONSUMER_GROUP',
      generatedAtEpochMs: Date.now(),
      ttlSeconds: 60,
      sections: [
        {
          key: 'overview',
          title: 'RocketMQ 消费组概览',
          type: 'METRICS',
          metrics: [
            { label: '在线客户端', value: '3', unit: '台', hint: null, state: 'OK' },
            { label: '消费 TPS', value: '264', unit: '/s', hint: null, state: 'OK' },
            { label: '总堆积', value: lagConsumer, unit: '条', hint: null, state: 'OK' },
          ],
          note: `合成数据 · ${env.toUpperCase()}`,
        },
        {
          key: 'group',
          title: '消费组配置',
          type: 'KV_TABLE',
          entries: [
            { label: '消费组', value: name, hint: null, state: 'OK' },
            { label: '消费模式', value: 'CLUSTERING', hint: null, state: 'OK' },
            { label: '消费堆积', value: lagConsumer, hint: '所有队列未确认消息总计', state: 'OK' },
          ],
        },
        {
          key: 'queues',
          title: '队列位点明细',
          type: 'CHILD_TABLE',
          columns: ['Topic', '队列数', '堆积量', '消费 TPS'],
          rows: [
            ['quote_mq_retry', '8', lagConsumer, '264'],
          ],
          note: '点击 Topic 名可在抽屉内直钻详情',
        },
      ],
    };
  }

  if (product === 'RABBITMQ' && type === 'EXCHANGE') {
    return {
      panelKind: 'RABBITMQ_EXCHANGE',
      generatedAtEpochMs: Date.now(),
      ttlSeconds: 60,
      sections: [
        {
          key: 'overview',
          title: 'RabbitMQ 交换机概览',
          type: 'METRICS',
          metrics: [
            { label: '类型', value: 'topic', unit: null, hint: '持久化', state: 'OK' },
            { label: '绑定队列', value: '2', unit: '个', hint: null, state: 'OK' },
            { label: '入站速率', value: '43', unit: '/s', hint: null, state: 'OK' },
          ],
          note: `合成数据 · ${env.toUpperCase()}`,
        },
        {
          key: 'detail',
          title: '交换机属性',
          type: 'KV_TABLE',
          entries: [
            { label: 'VHost', value: '/quote', hint: null, state: 'OK' },
            { label: '持久化', value: '是', hint: null, state: 'OK' },
            { label: '消息堆积', value: lagConsumer, hint: '下游绑定队列堆积总和', state: 'OK' },
          ],
        },
        {
          key: 'bindings',
          title: '下游绑定队列',
          type: 'CHILD_TABLE',
          columns: ['目标队列', 'Routing Key', '队列类型', '消息堆积'],
          rows: [
            ['quote_order_dispatch_queue', 'order.dispatch.*', 'quorum', '14'],
            ['quote_notify_dlq', 'order.dlq.#', 'classic', '3'],
          ],
          note: '点击队列名可在抽屉内直钻队列详情',
        },
      ],
    };
  }

  if (product === 'RABBITMQ' && type === 'QUEUE') {
    return {
      panelKind: 'RABBITMQ_QUEUE',
      generatedAtEpochMs: Date.now(),
      ttlSeconds: 60,
      sections: [
        {
          key: 'overview',
          title: 'RabbitMQ 队列概览',
          type: 'METRICS',
          metrics: [
            { label: '队列消息', value: '14', unit: '条', hint: null, state: 'OK' },
            { label: '在线消费者', value: '3', unit: '个', hint: null, state: 'OK' },
            { label: '出队速率', value: '41', unit: '/s', hint: null, state: 'OK' },
          ],
          note: `合成数据 · ${env.toUpperCase()}`,
        },
        {
          key: 'detail',
          title: '队列属性',
          type: 'KV_TABLE',
          entries: [
            { label: 'VHost', value: '/quote', hint: null, state: 'OK' },
            { label: '队列类型', value: 'quorum', hint: '高可用仲裁队列', state: 'OK' },
            { label: '消费堆积', value: lagConsumer, hint: '未确认与待投递消息', state: 'OK' },
          ],
        },
        {
          key: 'bindings',
          title: '上游绑定交换机',
          type: 'CHILD_TABLE',
          columns: ['上游交换机', 'Routing Key', '类型'],
          rows: [
            ['quote_notify_exchange', 'order.dispatch.*', 'topic'],
          ],
          note: '点击交换机名可在抽屉内直钻交换机详情',
        },
      ],
    };
  }

  if (product === 'REDIS') {
    return {
      panelKind: 'REDIS_INSTANCE',
      generatedAtEpochMs: Date.now(),
      ttlSeconds: 60,
      sections: [
        {
          key: 'overview',
          title: 'Redis 实例概览',
          type: 'METRICS',
          metrics: [
            { label: '已用内存', value: '1.42', unit: 'GB', hint: '上限 4.0 GB', state: 'OK' },
            { label: '命中率', value: '98.6', unit: '%', hint: null, state: 'OK' },
            { label: 'QPS', value: '3,840', unit: '/s', hint: null, state: 'OK' },
          ],
          note: `合成数据 · ${env.toUpperCase()}`,
        },
        {
          key: 'detail',
          title: '运行参数',
          type: 'KV_TABLE',
          entries: [
            { label: 'Redis 版本', value: '7.0.12', hint: null, state: 'OK' },
            { label: '淘汰策略', value: 'allkeys-lru', hint: null, state: 'OK' },
            { label: '连接客户端', value: '64', hint: null, state: 'OK' },
            { label: '复制堆积', value: lagIndex, hint: '主从复制偏移差（字节）', state: 'OK' },
          ],
        },
        {
          key: 'keyspace',
          title: 'DB Keyspace 分布',
          type: 'CHILD_TABLE',
          columns: ['DB', 'Key 数量', '带过期 Key', '平均 TTL'],
          rows: [
            ['db0', '184,220', '162,100', '3,600s'],
            ['db1', '12,040', '12,040', '600s'],
          ],
          note: null,
        },
      ],
    };
  }

  if (product === 'ELASTICSEARCH') {
    return {
      panelKind: 'ELASTICSEARCH_INDEX',
      generatedAtEpochMs: Date.now(),
      ttlSeconds: 60,
      sections: [
        {
          key: 'overview',
          title: 'Elasticsearch 索引概览',
          type: 'METRICS',
          metrics: [
            { label: '健康状态', value: 'GREEN', unit: null, hint: '所有分片已分配', state: 'OK' },
            { label: '文档数', value: '4.82M', unit: '条', hint: null, state: 'OK' },
            { label: '存储大小', value: '6.4', unit: 'GB', hint: '主+副本总计', state: 'OK' },
          ],
          note: `合成数据 · ${env.toUpperCase()}`,
        },
        {
          key: 'detail',
          title: '分片与刷新',
          type: 'KV_TABLE',
          entries: [
            { label: '主分片 / 副本', value: '3 / 1', hint: null, state: 'OK' },
            { label: '刷新间隔', value: '1s', hint: null, state: 'OK' },
            { label: '索引堆积', value: lagIndex, hint: '待刷新文档数', state: 'OK' },
          ],
        },
        {
          key: 'aliases',
          title: '关联别名',
          type: 'CHILD_TABLE',
          columns: ['别名', '写索引', '路由'],
          rows: [
            [`${name}_read`, '否', '-'],
            [`${name}_write`, '是', '-'],
          ],
          note: null,
        },
      ],
    };
  }

  if (product === 'MILVUS') {
    return {
      panelKind: 'MILVUS_COLLECTION',
      generatedAtEpochMs: Date.now(),
      ttlSeconds: 60,
      sections: [
        {
          key: 'overview',
          title: 'Milvus 向量集合概览',
          type: 'METRICS',
          metrics: [
            { label: '向量维度', value: '1536', unit: 'dim', hint: 'FLOAT_VECTOR', state: 'OK' },
            { label: '实体总数', value: '1.28M', unit: '条', hint: null, state: 'OK' },
            { label: '加载状态', value: 'Loaded', unit: null, hint: '100% 驻留内存', state: 'OK' },
          ],
          note: `合成数据 · ${env.toUpperCase()}`,
        },
        {
          key: 'detail',
          title: '向量索引配置',
          type: 'KV_TABLE',
          entries: [
            { label: '索引类型', value: 'HNSW', hint: 'M=16, efConstruction=200', state: 'OK' },
            { label: '距离度量', value: 'COSINE', hint: null, state: 'OK' },
            { label: '索引堆积', value: lagIndex, hint: '待构索引段数', state: 'OK' },
          ],
        },
        {
          key: 'partitions',
          title: '集合分区',
          type: 'CHILD_TABLE',
          columns: ['分区名', '行数', '状态'],
          rows: [
            ['_default', '984,500', '已加载'],
            ['p_2026_q4', '300,000', '已加载'],
          ],
          note: null,
        },
      ],
    };
  }

  if (type === 'DATABASE' || type === 'SCHEMA') {
    return {
      panelKind: 'DATABASE',
      generatedAtEpochMs: Date.now(),
      ttlSeconds: 60,
      sections: [
        {
          key: 'overview',
          title: '数据库概览',
          type: 'METRICS',
          metrics: [
            { label: '活跃连接', value: '24', unit: '个', hint: '最大连接 500', state: 'OK' },
            { label: 'QPS', value: '612', unit: '/s', hint: '近 1 分钟均值', state: 'OK' },
            { label: '复制延迟', value: '0', unit: 'ms', hint: null, state: 'OK' },
          ],
          note: `合成数据 · ${env.toUpperCase()}`,
        },
        {
          key: 'detail',
          title: '库级属性',
          type: 'KV_TABLE',
          entries: [
            { label: '引擎版本', value: product === 'POLARDB_POSTGRESQL' ? 'PostgreSQL 14.9' : 'MySQL 8.0.32', hint: null, state: 'OK' },
            { label: '字符集', value: 'utf8mb4', hint: null, state: 'OK' },
            { label: '消费堆积', value: lagConsumer, hint: 'Binlog 同步待应用事件', state: 'OK' },
            { label: '索引堆积', value: lagIndex, hint: '待分析统计表数', state: 'OK' },
          ],
        },
        {
          key: 'tables',
          title: '高体量表 Top',
          type: 'CHILD_TABLE',
          columns: ['表名', '估算行数', '数据大小', '索引大小'],
          rows: [
            ['quote_trade_order_detail', '482,130', '42.6 MB', '18.2 MB'],
            ['quote_trade_order_log', '196,420', '21.4 MB', '8.6 MB'],
            ['quote_trade_order_fee', '84,110', '9.2 MB', '3.1 MB'],
          ],
          note: null,
        },
      ],
    };
  }

  return {
    panelKind: 'DATABASE_TABLE',
    generatedAtEpochMs: Date.now(),
    ttlSeconds: 60,
    sections: [
      {
        key: 'overview',
        title: '表实时概览',
        type: 'METRICS',
        metrics: [
          { label: '估算行数', value: '482,130', unit: '行', hint: '统计目录采样', state: 'OK' },
          { label: '数据大小', value: '42.6', unit: 'MB', hint: null, state: 'OK' },
          { label: '索引大小', value: '18.2', unit: 'MB', hint: null, state: 'OK' },
        ],
        note: `合成数据 · ${env.toUpperCase()}`,
      },
      {
        key: 'detail',
        title: '表级指标',
        type: 'KV_TABLE',
        entries: [
          { label: '存储引擎', value: product === 'POLARDB_POSTGRESQL' ? 'PostgreSQL Heap' : 'InnoDB', hint: null, state: 'OK' },
          { label: '字符集', value: 'utf8mb4', hint: null, state: 'OK' },
          { label: '消费堆积', value: lagConsumer, hint: 'CDC 同步待确认事件', state: 'OK' },
          { label: '索引堆积', value: lagIndex, hint: '待刷新缓冲页', state: 'OK' },
        ],
      },
      {
        key: 'members',
        title: '分片 / 副本',
        type: 'CHILD_TABLE',
        columns: ['分片', '环境', '状态', '复制延迟'],
        rows: [
          [`${name}_0`, env, '在线', '0ms'],
          [`${name}_1`, 'uat', '在线', '2ms'],
        ],
        note: null,
      },
    ],
  };
}

/** 定义区（topic-config / index-mapping / consumer-group-detail）：只回 definitionText。 */
export function resourceDefinitionMock(resourceKey, kind) {
  const resource = ALL_RESOURCES.find((row) => row.resourceKey === resourceKey);
  const name = resource?.resourceName ?? resourceKey;
  const texts = {
    TOPIC_CONFIG: [
      `topic: ${name}`,
      'partitions: 6',
      'replication-factor: 2',
      'retention.ms: 259200000',
      'cleanup.policy: delete',
      'min.insync.replicas: 1',
    ].join('\n'),
    INDEX_MAPPING: JSON.stringify({
      mappings: {
        properties: {
          symbol: { type: 'keyword' },
          trade_time: { type: 'date' },
          price: { type: 'scaled_float', scaling_factor: 100 },
          quantity: { type: 'long' },
        },
      },
      settings: { number_of_shards: 3, number_of_replicas: 1, refresh_interval: '1s' },
    }, null, 2),
    CONSUMER_GROUP_DETAIL: [
      `group: ${name}`,
      'state: STABLE',
      'members: 4',
      'partitions: 6',
      'total-lag: 128',
      '',
      'partition  current-offset  log-end-offset  lag  owner',
      '0          10240           10241           1    consumer-1',
      '1          8920            9010            90   consumer-2',
      '2          7710            7710            0    consumer-3',
    ].join('\n'),
  };
  return { definitionText: texts[kind] ?? '' };
}

/** 统一安全审计演示数据集（合成数据：覆盖 UI / MCP / WS 全通道与守卫拦截，绝不含真实凭据）。 */
export const SECURITY_AUDIT_EVENTS_MOCK = [
  {
    id: 'sec-audit-001',
    occurredAt: minutesAgo(2 * MIN),
    channel: 'MCP',
    actorType: 'AI_AGENT',
    actorId: 'kb-opswrite1',
    actorName: 'ops-bot',
    actorOwner: 'admin',
    keyId: 'kb-opswrite1',
    domain: 'CONFIG_CENTER',
    module: 'infrastructure-mcp',
    action: 'infra_configs.publish-config',
    resource: 'method=tools/call;tool=infra_configs;action=publish-config;scope=endpoint-account',
    environment: 'prod',
    method: 'MCP',
    path: '/quotehub/infra/mcp',
    outcome: 'DENIED',
    riskLevel: 'CRITICAL',
    guardTriggered: 'PROD_WRITE_BAN',
    clientIp: '10.20.31.90',
    remoteIp: '10.20.9.4',
    requestId: 'req-sec-901',
    durationMs: 12,
    credentialScope: 'endpoint-account',
    argsDigest: '{"action":"publish-config","namespaceId":"prod","dataId":"quote-trade.properties","content":"***"}',
    errorCode: 'PROD_WRITE_BAN',
    errorSummary: 'MCP 生产写红线硬拦截',
    integrityHash: 'a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90',
  },
  {
    id: 'sec-audit-002',
    occurredAt: minutesAgo(8 * MIN),
    channel: 'UI',
    actorType: 'HUMAN',
    actorId: '1001',
    actorName: 'admin',
    keyId: null,
    domain: 'DBX_EXPORT',
    module: 'infrastructure',
    action: 'DBX_PRODUCTION_EXPORT',
    resource: 'scope=all,connections=28,encrypted=true,keyId=ops-mac-01,ip=10.20.31.12',
    environment: 'prod',
    method: 'GET',
    path: '/api/infrastructure/connections/dbx-config',
    outcome: 'SUCCESS',
    riskLevel: 'CRITICAL',
    guardTriggered: null,
    clientIp: '10.20.31.12',
    remoteIp: '10.20.31.12',
    requestId: 'req-ui-772',
    durationMs: 145,
    credentialScope: null,
    argsDigest: null,
    errorCode: null,
    errorSummary: null,
    integrityHash: 'b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90a1',
  },
  {
    id: 'sec-audit-003',
    occurredAt: minutesAgo(14 * MIN),
    channel: 'UI',
    actorType: 'HUMAN',
    actorId: '1002',
    actorName: 'lisi',
    keyId: null,
    domain: 'CONFIG_CENTER',
    module: '基础设施',
    action: 'CONFIG_PUBLISH',
    resource: 'config-publish ns=qa group=DEFAULT_GROUP dataId=9f2c1a0b3e4d',
    environment: 'qa',
    method: 'INTERNAL',
    path: '/api/infrastructure/config-center/publish',
    outcome: 'SUCCESS',
    riskLevel: 'HIGH',
    guardTriggered: null,
    clientIp: '10.20.31.45',
    remoteIp: '10.20.31.45',
    requestId: 'req-ui-651',
    durationMs: 88,
    credentialScope: null,
    argsDigest: null,
    errorCode: null,
    errorSummary: null,
    integrityHash: 'c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2',
  },
  {
    id: 'sec-audit-004',
    occurredAt: minutesAgo(26 * MIN),
    channel: 'UI',
    actorType: 'HUMAN',
    actorId: '1009',
    actorName: 'guest-dev',
    keyId: null,
    domain: 'MCP_ACCESS',
    module: '基础设施安全门禁',
    action: 'HTTP_403_POST',
    resource: 'httpStatus=403;path=/api/infrastructure/mcp/keys',
    environment: null,
    method: 'POST',
    path: '/api/infrastructure/mcp/keys',
    outcome: 'DENIED',
    riskLevel: 'HIGH',
    guardTriggered: 'PERMISSION_DENIED',
    clientIp: '10.20.31.88',
    remoteIp: '10.20.31.88',
    requestId: 'req-ui-510',
    durationMs: 5,
    credentialScope: null,
    argsDigest: null,
    errorCode: 'HTTP_403',
    errorSummary: '无权访问目标接口',
    integrityHash: 'd4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3',
  },
  {
    id: 'sec-audit-005',
    occurredAt: minutesAgo(40 * MIN),
    channel: 'WS',
    actorType: 'HUMAN',
    actorId: '1001',
    actorName: 'admin',
    keyId: null,
    domain: 'CONNECTIONS',
    module: '基础设施',
    action: 'VERIFY',
    resource: 'receipt=infra-ws-102;request=a1c2e3f4b5d6;job=job-verify-12',
    environment: 'qa',
    method: 'WS',
    path: '/ws/infrastructure#VERIFY',
    outcome: 'SUCCESS',
    riskLevel: 'MEDIUM',
    guardTriggered: null,
    clientIp: '10.20.31.12',
    remoteIp: '10.20.31.12',
    requestId: 'req-ws-320',
    durationMs: 312,
    credentialScope: null,
    argsDigest: null,
    errorCode: null,
    errorSummary: null,
    integrityHash: 'e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4',
  },
  {
    id: 'sec-audit-006',
    occurredAt: minutesAgo(58 * MIN),
    channel: 'MCP',
    actorType: 'AI_AGENT',
    actorId: 'kb-readonly01',
    actorName: 'cursor-readonly',
    actorOwner: 'lisi',
    keyId: 'kb-readonly01',
    domain: 'CONNECTIONS',
    module: 'infrastructure-mcp',
    action: 'infra_connections.list',
    resource: 'method=tools/call;tool=infra_connections;action=list;scope=endpoint',
    environment: 'prod',
    method: 'MCP',
    path: '/quotehub/infra/mcp',
    outcome: 'SUCCESS',
    riskLevel: 'LOW',
    guardTriggered: null,
    clientIp: '10.20.31.7',
    remoteIp: '10.20.31.7',
    requestId: 'req-9f2c1a',
    durationMs: 38,
    credentialScope: 'endpoint',
    argsDigest: '{"action":"list","environments":["prod"]}',
    errorCode: null,
    errorSummary: null,
    integrityHash: 'f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5',
  },
  {
    id: 'sec-audit-007',
    occurredAt: minutesAgo(75 * MIN),
    channel: 'SYSTEM',
    actorType: 'MACHINE',
    actorId: null,
    actorName: 'internal-sync',
    actorOwner: null,
    keyId: null,
    domain: 'CONNECTIONS',
    module: '基础设施',
    action: 'INTERNAL_SYNC_ES_CONNECTIONS',
    resource: 'synced=12;skipped=0',
    environment: null,
    method: 'INTERNAL',
    path: '/internal/sync/es-connections',
    outcome: 'SUCCESS',
    riskLevel: 'LOW',
    guardTriggered: null,
    clientIp: '127.0.0.1',
    remoteIp: '127.0.0.1',
    requestId: 'req-sys-001',
    durationMs: 22,
    credentialScope: null,
    argsDigest: null,
    errorCode: null,
    errorSummary: null,
    integrityHash: '0718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f6',
  },
];

export function filterSecurityAuditMock(params) {
  const get = (key) => (params && typeof params.get === 'function' ? params.get(key) : null);
  const channel = (get('channel') || '').trim().toUpperCase();
  const actorType = (get('actorType') || '').trim().toUpperCase();
  const domain = (get('domain') || '').trim().toUpperCase();
  const outcome = (get('outcome') || '').trim().toUpperCase();
  const riskLevel = (get('riskLevel') || '').trim().toUpperCase();
  const environment = (get('environment') || '').trim().toLowerCase();
  const actor = (get('actor') || '').trim().toLowerCase();
  const keyword = (get('keyword') || '').trim().toLowerCase();
  const guardOnly = get('guardOnly') === 'true';

  return SECURITY_AUDIT_EVENTS_MOCK.filter((row) => {
    if (channel && channel !== 'ALL' && row.channel !== channel) return false;
    if (actorType && actorType !== 'ALL' && row.actorType !== actorType) return false;
    if (domain && domain !== 'ALL' && row.domain !== domain) return false;
    if (outcome && outcome !== 'ALL' && row.outcome !== outcome) return false;
    if (riskLevel && riskLevel !== 'ALL') {
      const allowed = riskLevel === 'HIGH_CRITICAL' ? ['HIGH', 'CRITICAL'] : riskLevel.split(',');
      if (!allowed.includes(row.riskLevel)) return false;
    }
    if (environment && environment !== 'all' && (row.environment || '').toLowerCase() !== environment) return false;
    if (guardOnly && !row.guardTriggered) return false;
    if (actor && ![row.actorName, row.actorId, row.actorOwner, row.keyId].some((v) => String(v || '').toLowerCase().includes(actor))) {
      return false;
    }
    if (keyword) {
      const hay = [
        row.action, row.resource, row.path, row.actorName, row.actorOwner, row.requestId,
        row.clientIp, row.guardTriggered, row.errorCode, row.errorSummary, row.argsDigest,
      ];
      if (!hay.some((v) => String(v || '').toLowerCase().includes(keyword))) return false;
    }
    return true;
  });
}

export function securityAuditPageMock(params) {
  const matched = filterSecurityAuditMock(params);
  const get = (key) => (params && typeof params.get === 'function' ? params.get(key) : null);
  const pageNum = Math.max(1, Number(get('pageNum') || 1));
  const pageSize = Math.max(1, Math.min(200, Number(get('pageSize') || 50)));
  const start = (pageNum - 1) * pageSize;
  return {
    records: matched.slice(start, start + pageSize),
    total: matched.length,
    pageNum,
    pageSize,
    source: 'persistent',
    durable: true,
    retentionDays: 30,
    hmacEnabled: true,
  };
}

export function securityAuditSummaryMock() {
  const byDomain = {};
  const byChannel = {};
  const actorBuckets = new Map();
  const humanSet = new Set();
  let uiCount = 0;
  let mcpCount = 0;
  let wsCount = 0;
  let systemCount = 0;
  let humanCount = 0;
  let aiCount = 0;
  let machineCount = 0;
  let deniedCount = 0;
  let failedCount = 0;
  let highRiskCount = 0;
  let prodGuardCount = 0;
  for (const row of SECURITY_AUDIT_EVENTS_MOCK) {
    byDomain[row.domain] = (byDomain[row.domain] || 0) + 1;
    byChannel[row.channel] = (byChannel[row.channel] || 0) + 1;
    if (row.channel === 'UI') uiCount += 1;
    else if (row.channel === 'MCP') mcpCount += 1;
    else if (row.channel === 'WS') wsCount += 1;
    else systemCount += 1;
    if (row.actorType === 'HUMAN') {
      humanCount += 1;
      if (row.actorName) humanSet.add(row.actorName);
    } else if (row.actorType === 'AI_AGENT') {
      aiCount += 1;
      if (row.actorOwner) humanSet.add(row.actorOwner);
    } else {
      machineCount += 1;
    }
    if (row.outcome === 'DENIED') deniedCount += 1;
    if (row.outcome === 'FAILED') failedCount += 1;
    if (row.riskLevel === 'HIGH' || row.riskLevel === 'CRITICAL') highRiskCount += 1;
    if (['PROD_WRITE_BAN', 'EXPORT_GUARD', 'IP_NOT_ALLOWED'].includes(row.guardTriggered || '')) prodGuardCount += 1;
    const key = `${row.actorType}|${row.actorName || ''}`;
    const existing = actorBuckets.get(key) || {
      actorName: row.actorName || 'anonymous',
      actorType: row.actorType,
      actorOwner: row.actorOwner || null,
      totalCount: 0,
      deniedCount: 0,
      highRiskCount: 0,
      lastOccurredAt: 0,
    };
    existing.totalCount += 1;
    if (row.outcome === 'DENIED') existing.deniedCount += 1;
    if (row.riskLevel === 'HIGH' || row.riskLevel === 'CRITICAL') existing.highRiskCount += 1;
    if (row.occurredAt > existing.lastOccurredAt) existing.lastOccurredAt = row.occurredAt;
    if (!existing.actorOwner && row.actorOwner) existing.actorOwner = row.actorOwner;
    actorBuckets.set(key, existing);
  }
  const topActors = [...actorBuckets.values()].sort((a, b) => b.totalCount - a.totalCount);
  return {
    total: SECURITY_AUDIT_EVENTS_MOCK.length,
    uiCount,
    mcpCount,
    wsCount,
    systemCount,
    humanCount,
    aiCount,
    machineCount,
    distinctHumanCount: humanSet.size,
    deniedCount,
    failedCount,
    highRiskCount,
    prodGuardCount,
    hmacEnabled: true,
    durable: true,
    source: 'persistent',
    retentionDays: 30,
    byDomain,
    byChannel,
    topActors,
  };
}

export function securityAuditCsvMock(params) {
  const rows = filterSecurityAuditMock(params);
  const escapeCell = (raw) => {
    const text = raw == null ? '' : String(raw);
    const safe = /^[=+\-@\t\r]/.test(text) ? `'${text}` : text;
    return /[",\n\r]/.test(safe) ? `"${safe.replace(/"/g, '""')}"` : safe;
  };
  const header = 'occurredAt,id,channel,actorType,actorId,actorName,keyId,domain,module,action,resource,environment,method,path,outcome,riskLevel,guardTriggered,clientIp,remoteIp,requestId,durationMs,credentialScope,argsDigest,errorCode,errorSummary,integrityHash';
  const lines = rows.map((r) => [
    new Date(r.occurredAt).toISOString(), r.id, r.channel, r.actorType, r.actorId, r.actorName, r.keyId,
    r.domain, r.module, r.action, r.resource, r.environment, r.method, r.path, r.outcome, r.riskLevel,
    r.guardTriggered, r.clientIp, r.remoteIp, r.requestId, r.durationMs, r.credentialScope, r.argsDigest,
    r.errorCode, r.errorSummary, r.integrityHash,
  ].map(escapeCell).join(','));
  return {
    __csv: `\uFEFF${header}\r\n${lines.join('\r\n')}${lines.length ? '\r\n' : ''}`,
    __rows: rows.length,
    __scanned: SECURITY_AUDIT_EVENTS_MOCK.length,
  };
}
