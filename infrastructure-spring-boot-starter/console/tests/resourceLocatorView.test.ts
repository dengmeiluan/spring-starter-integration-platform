import assert from 'node:assert/strict';
import test from 'node:test';
import { resourceLocatorImplementationRawSource } from './helpers/resourceLocatorSource.ts';
import { readFileSync } from 'node:fs';
import {
  createRefreshRequest,
  catalogOriginLabel,
  detailMetadataRows,
  metadataLabel,
  metadataValueKind,
  jsonHighlightTokens,
  errorPresentation,
  refreshSourceKey,
  tableRowEstimateText,
  resourceFamilyPresentation,
  resourceDisplayName,
  resourceOverview,
  structureStatusPresentation,
  catalogStatusPresentation,
  emptyResourceState,
  safeConsoleUrl,
  scopeLabel,
  catalogStatusLabel,
  canRefreshCatalog,
  catalogRefreshAffordance,
  catalogRequeryAffordance,
  activeMatchDisplay,
  activeResourceFilterChips,
  LOCATION_HEALTH_FILTER_OPTIONS,
  locationHealthLabel,
  productionNoticeVisible,
  PRODUCTION_OBSERVE_NOTICE,
  verificationPresentation,
  isReadableStructureVariant,
  resourceTypeLabel,
  resourceTypeOptions,
  shardPatternLabel,
  shardPatternSummary,
  scanFailurePresentation,
  resourceLocationSummary,
    databaseColumnText,
  resourceIdentitySubtitle,
  structureVariantSummary,
  structureVariantCountLabel,
  structureDriftPresentation,
  architectureFamilyOf,
  familyFilterChips,
  familyFilterChipsFromStats,
  driftCountFromStats,
  resourceVerifyOutcome,
  emptyResultGuidance,
  emptyCatalogGuidance,
  resourceSuggestionItems,
  consoleLinkErrorPresentation,
  verifyErrorPresentation,
  resourceActionAffordances,
  disabledActionSummary,
  productTypeLabel,
  providerTypeLabel,
  collapseRedactedLocations,
    groupLocationsByPosition,
    primaryPositionSummary,
    shouldShowVariantSelector,
    structureVariantOptionLabel,
  dedupeDatabaseTables,
  calculateLocatorTableScrollHeight,
  capTableHeightToRows,
  sqlHighlightTokens,
  detectSearchIntent,
  resourceTypeTone,
} from '../src/features/resource-locator/resourceLocatorView.ts';
import { scanStatusPresentation } from '../src/features/resource-locator/scanTimelineView.ts';
import * as resourceLocatorView from '../src/features/resource-locator/resourceLocatorView.ts';
import { stripComments } from './helpers/sourceText.ts';

test('labels production and test scopes without implying credential access', () => {
  assert.equal(scopeLabel('prod'), '生产：资源定位只读');
  assert.equal(scopeLabel('uat'), 'dev/qa/uat：测试环境详细只读');
});

test('loads table metadata only for persisted structure fingerprints', () => {
  assert.equal(isReadableStructureVariant('6fa99546cc0d'), true);
  assert.equal(isReadableStructureVariant('unfingerprinted'), false);
  assert.equal(isReadableStructureVariant('6FA99546CC0D'), false);
  assert.equal(isReadableStructureVariant(''), false);
});

test('projects distinct typed Nacos coordinates only for dev qa or uat', () => {
  const rows = detailMetadataRows({
    environment: 'uat',
    providerType: 'NACOS',
    productType: 'MYSQL',
    namespaceId: 'namespace-id-value',
    namespace: 'namespace-display-value',
    group: 'group-value',
    dataId: 'data-id-value',
    safeAttributes: {
      namespace: 'conflicting-untrusted-value',
      engine: 'mysql',
    },
  });
  const byLabel = Object.fromEntries(rows.map((row) => [row.label, row.value]));

  // U1 语义更新：label 中文化；1.0.9 紧凑化——命名空间不同值合并「名称（ID）」一行，
  // 分组+DataID 合并「Nacos 坐标」一行
  assert.equal(byLabel['命名空间'], 'namespace-display-value（namespace-id-value）');
  assert.equal(byLabel['Nacos 坐标'], 'group-value,data-id-value');
  assert.equal(byLabel['命名空间 ID'], undefined);
  assert.equal(byLabel['分组'], undefined);
  assert.equal(byLabel['Data ID'], undefined);
  assert.equal(rows.some((row) => row.value === 'conflicting-untrusted-value'), false);
  assert.equal(byLabel['存储引擎'], 'mysql');
});

test('renders cloud carrier attributes so users can see which cloud instance holds the resource', () => {
  // 2026-11-28：后端 Scanner 早已写入 carrier*，但前端 SAFE_ATTRIBUTE_KEYS 白名单把它们
  // 静默过滤——数据有、接口有、界面没有。这条测试钉住「必须渲染」。
  const rows = detailMetadataRows({
    environment: 'prod',
    productType: 'RABBITMQ',
    safeAttributes: {
      carrierProvider: 'aliyun',
      carrierInstanceId: 'amqp-cn-zvp2ct6pk004',
      carrierRegionId: 'cn-shanghai',
    },
  });
  const byLabel = Object.fromEntries(rows.map((row) => [row.label, row.value]));
  assert.equal(byLabel['云厂商'], 'aliyun');
  assert.equal(byLabel['承载实例'], 'amqp-cn-zvp2ct6pk004');
  assert.equal(byLabel['承载地域'], 'cn-shanghai');
  // 承载实例是机器串，必须归标识档（等宽）便于逐字符对账
  assert.equal(metadataValueKind('carrierInstanceId'), 'identifier');
  assert.equal(metadataValueKind('carrierProvider'), 'text');
});

test('renders RocketMQ delivery-role attributes in Chinese with the linked consumer group', () => {
  const dlq = detailMetadataRows({
    environment: 'prod',
    productType: 'ROCKETMQ',
    safeAttributes: { topicRole: 'DLQ', linkedGroup: 'GID_bond_sync' },
  });
  const dlqByLabel = Object.fromEntries(dlq.map((row) => [row.label, row.value]));
  assert.equal(dlqByLabel['投递角色'], '死信');
  assert.equal(dlqByLabel['关联消费组'], 'GID_bond_sync');

  const retry = detailMetadataRows({
    environment: 'prod',
    productType: 'ROCKETMQ',
    safeAttributes: { topicRole: 'RETRY', linkedGroup: 'GID_bond_sync' },
  });
  assert.equal(
    Object.fromEntries(retry.map((row) => [row.label, row.value]))['投递角色'],
    '重试',
  );

  // 普通 topic 无关联消费组：只出投递角色一行，不出空值行
  const normal = detailMetadataRows({
    environment: 'prod',
    productType: 'ROCKETMQ',
    safeAttributes: { topicRole: 'NORMAL' },
  });
  const normalByLabel = Object.fromEntries(normal.map((row) => [row.label, row.value]));
  assert.equal(normalByLabel['投递角色'], '普通');
  assert.equal(normalByLabel['关联消费组'], undefined);
});

test('crops Nacos coordinates for production and every non-Nacos location', () => {
  const malformed = {
    productType: 'MYSQL',
    namespaceId: 'must-not-render-id',
    namespace: 'must-not-render-name',
    group: 'must-not-render-group',
    dataId: 'must-not-render-data-id',
    safeAttributes: {
      namespaceId: 'must-not-render-safe-id',
      namespace: 'must-not-render-safe-name',
      group: 'must-not-render-safe-group',
      dataId: 'must-not-render-safe-data-id',
      engine: 'mysql',
    },
  };

  for (const location of [
    { ...malformed, environment: 'prod', providerType: 'NACOS' },
    { ...malformed, environment: 'uat', providerType: 'ALIYUN' },
  ]) {
    const rows = detailMetadataRows(location);
    const labels = rows.map((row) => row.label);
    assert.equal(labels.includes('namespaceId'), false);
    assert.equal(labels.includes('namespace'), false);
    assert.equal(labels.includes('group'), false);
    assert.equal(labels.includes('dataId'), false);
    assert.equal(rows.some((row) => row.value.includes('must-not-render')), false);
    // U1 语义更新：已知 key 以中文 label 呈现
    assert.equal(rows.some((row) => row.label === '存储引擎' && row.value === 'mysql'), true);
  }
});

test('never exposes Redis key or value-shaped metadata rows', () => {
  const rows = detailMetadataRows({
    environment: 'uat',
    providerType: 'ALIYUN',
    productType: 'REDIS',
    safeAttributes: {
      engineVersion: '7.0',
      key: 'must-not-render',
      value: 'must-not-render',
      payload: 'must-not-render',
    },
  });

  // U1 语义更新：engineVersion 中文 label；波14 任务8 起行模型携带原始 key（类型档判型用）
  assert.deepEqual(rows, [{ key: 'engineVersion', label: '引擎版本', value: '7.0' }]);
});

test('renders database table metadata collected from system catalogs', () => {
  const rows = detailMetadataRows({
    environment: 'prod',
    providerType: 'NACOS',
    productType: 'POSTGRESQL',
    safeAttributes: {
      relationKind: 'MATERIALIZED_VIEW',
      estimatedRows: '120000',
      engine: 'InnoDB',
      tableComment: '订单汇总',
      createdAt: '2026-08-01 10:00:00',
    },
  });
  const byLabel = Object.fromEntries(rows.map((row) => [row.label, row.value]));

  // U1 语义更新：表级元信息以中文 label 呈现；1.0.8 起值同译（关系类型中文、行数千分位）
  assert.equal(byLabel['关系类型'], '物化视图');
  assert.equal(byLabel['预估行数'], '120,000');
  assert.equal(byLabel['存储引擎'], 'InnoDB');
  assert.equal(byLabel['表注释'], '订单汇总');
  assert.equal(byLabel['创建时间'], '2026-08-01 10:00:00');
});

test('metadata labels fall back to raw key for unmapped whitelist attributes', () => {
  // U1 回退路径：白名单内但暂无中文映射的 key 回退裸 key（不致空白）
  assert.equal(metadataLabel('estimatedRows'), '预估行数');
  assert.equal(metadataLabel('someFutureAttribute'), 'someFutureAttribute');
});

// ── 波14 W-A7 任务8：元数据值类型档 ────────────────────────────────────────

test('metadataValueKind：已知键分档（数字/时间/标识），未分类与未知键一律 text（零猜测）', () => {
  // 数字族：计数/规模（含经 formatByteSize 加工后的字节类，数值形态）
  for (const key of ['estimatedRows', 'docsCount', 'partitionCount', 'storeSize', 'sizeBytes', 'keyCount']) {
    assert.equal(metadataValueKind(key), 'number', `${key} 应判 number`);
  }
  // 时间族：createdAt（ISO 直出）与 creationDate（epoch-ms 已格式化）
  assert.equal(metadataValueKind('createdAt'), 'datetime');
  assert.equal(metadataValueKind('creationDate'), 'datetime');
  // 标识族：ES 索引 UUID（逐字符核对的机器串）
  assert.equal(metadataValueKind('uuid'), 'identifier');
  // 未分类的已知键：人类可读文本，不猜型
  for (const key of ['displayName', 'status', 'engine', 'tableComment', 'topicRole', 'health']) {
    assert.equal(metadataValueKind(key), 'text', `${key} 应判 text`);
  }
  // 未知键（后端先上线新属性、旧包不认识）：text 档裸文本
  assert.equal(metadataValueKind('someFutureAttribute'), 'text');
  assert.equal(metadataValueKind('namespace'), 'text');
  // namespace/nacosCoordinate 是坐标档（<code>+复制），不走本判型——键虽已知但
  // 不得给出会误导渲染的档位之外的暗示：它们也确实落 text（渲染端先判坐标档）
  assert.equal(metadataValueKind('nacosCoordinate'), 'text');
});

test('metadataValueKind 键集单源 METADATA_LABELS：分类表里的键全是已知键（中文 label 存在）', () => {
  // 判型键必须全部来自 METADATA_LABELS 白名单——用「有中文映射」作单源锚：
  // 若有人往分类表里塞了 METADATA_LABELS 外的键，此处抓不到（表未导出），
  // 但未知键永远落 text 的行为断言（上例）保证了渲染侧零猜测兜底。
  for (const key of ['estimatedRows', 'docsCount', 'createdAt', 'creationDate', 'uuid']) {
    assert.notEqual(metadataLabel(key), key, `${key} 不在 METADATA_LABELS——分类表键集漂移`);
  }
});

test('首轮扫描进行中时空态说出 x/y 来源实况', () => {
  const guidance = emptyCatalogGuidance({
    optionsLoaded: true,
    registeredSourceCount: 270,
    catalogUpdatedAt: null,
    scanCoverage: { totalSources: 270, scannedSources: 137 },
  });
  assert.ok(guidance);
  assert.match(guidance.title, /137\s*\/\s*270/);
  assert.equal(guidance.showRefreshAction, true);
});

test('扫描实况不可考时回退既有文案，不编造进度', () => {
  const guidance = emptyCatalogGuidance({
    optionsLoaded: true,
    registeredSourceCount: 270,
    catalogUpdatedAt: null,
    scanCoverage: null,
  });
  assert.ok(guidance);
  assert.match(guidance.title, /尚未完成首次目录刷新/);
  assert.doesNotMatch(guidance.title, /\//);
});

test('无刷新权限的账号即便有覆盖度也不吐具体来源数', () => {
  const guidance = emptyCatalogGuidance({
    optionsLoaded: true,
    registeredSourceCount: null,
    catalogUpdatedAt: null,
    scanCoverage: { totalSources: 270, scannedSources: 137 },
  });
  assert.ok(guidance);
  assert.doesNotMatch(guidance.title, /270|137/);
  assert.equal(guidance.showRefreshAction, false);
});

test('扫描已全部完成但目录空时不说进行中', () => {
  const guidance = emptyCatalogGuidance({
    optionsLoaded: true,
    registeredSourceCount: 270,
    catalogUpdatedAt: null,
    scanCoverage: { totalSources: 270, scannedSources: 270 },
  });
  assert.ok(guidance);
  assert.doesNotMatch(guidance.title, /进行中/);
});

test('json highlight distinguishes keys, strings, numbers and keywords', () => {
  // 2026-09-02 Mapping/Settings JSON 高亮：键/值/数字/关键字分色
  const tokens = jsonHighlightTokens(
    '{"index": {"number_of_shards": "5", "auto_expand_replicas": false}}');
  const kinds = tokens.filter((t) => t.text.trim()).map((t) => `${t.text}=${t.kind}`);
  assert.ok(kinds.some((k) => k === '"index"=identifier'), kinds.join(','));
  assert.ok(kinds.some((k) => k.includes('number_of_shards') && k.endsWith('identifier')),
    kinds.join(','));
  assert.ok(kinds.some((k) => k.includes('"5"') && k.endsWith('string')), kinds.join(','));
  assert.ok(kinds.some((k) => k.includes('false') && k.endsWith('keyword')), kinds.join(','));
});

test('elasticsearch index metadata renders six keys with human-readable sizes', () => {
  // 2026-09-02 六键落库目验：健康/分片/文档数/存储（人类可读）/UUID
  const rows = detailMetadataRows({
    environment: 'qa',
    providerType: 'NACOS',
    productType: 'ELASTICSEARCH',
    safeAttributes: {
      health: 'GREEN',
      primaryShards: '1',
      replicaShards: '1',
      docsCount: '42000',
      storeSize: '522',
      uuid: 'Qpv_NubcTpGM0nq3nf1WCw',
      creationDate: '1725231600000',
      status: 'OPEN',
    },
  });
  const byLabel = Object.fromEntries(rows.map((row) => [row.label, row.value]));
  assert.equal(byLabel['健康状态'], 'GREEN');
  assert.match(byLabel['创建时间'], /^\d{4}-\d{2}-\d{2} \d{2}:\d{2}$/);
  assert.equal(byLabel['状态'], '开启');
  assert.equal(byLabel['主分片数'], '1');
  assert.equal(byLabel['副本分片数'], '1');
  assert.equal(byLabel['文档数'], '42,000');
  assert.equal(byLabel['存储大小'], '522 B');
  assert.equal(byLabel['索引 UUID'], 'Qpv_NubcTpGM0nq3nf1WCw');

  // 大存储进位：40GB 级不再裸吐 11 位字节
  const big = detailMetadataRows({
    environment: 'qa',
    providerType: 'NACOS',
    productType: 'ELASTICSEARCH',
    safeAttributes: { storeSize: '42949672960' },
  });
  assert.equal(big[0].value, '40.0 GB');
});

test('resource action affordances translate backend capability block reasons', () => {
  const allowed = resourceActionAffordances({
    consoleLinkAllowed: true,
    consoleLinkBlockReason: null,
    verifyAllowed: true,
    verifyBlockReason: null,
  });
  assert.equal(allowed.consoleLink.disabled, false);
  assert.equal(allowed.verify.disabled, false);

  const blocked = resourceActionAffordances({
    consoleLinkAllowed: false,
    consoleLinkBlockReason: 'PROD_RESTRICTED',
    verifyAllowed: false,
    verifyBlockReason: 'NO_PERMISSION',
  });
  assert.equal(blocked.consoleLink.disabled, true);
  assert.equal(blocked.consoleLink.hint.includes('生产'), true);
  assert.equal(blocked.verify.disabled, true);
  assert.equal(blocked.verify.hint.includes('权限'), true);

  const providerBlocked = resourceActionAffordances({
    consoleLinkAllowed: false,
    consoleLinkBlockReason: 'PROVIDER_UNSUPPORTED',
    verifyAllowed: false,
    verifyBlockReason: 'PROVIDER_UNSUPPORTED',
  });
  assert.equal(providerBlocked.consoleLink.hint.includes('不支持'), true);
  assert.equal(providerBlocked.verify.hint.includes('不支持'), true);
});

test('resource action affordances stay enabled when capabilities are absent', () => {
  for (const capabilities of [undefined, null]) {
    const affordances = resourceActionAffordances(capabilities);
    assert.equal(affordances.consoleLink.disabled, false);
    assert.equal(affordances.verify.disabled, false);
  }
});

test('locator table scroll height reserves pagination below the fold', () => {
  // 实测锚点（layout-measure w1440x900）：bodyTop=328、分页区 48+16 间距=64
  assert.equal(calculateLocatorTableScrollHeight(900, 328), 508);
  assert.equal(calculateLocatorTableScrollHeight(700, 328), 308);
  // 二百四十五批：表底聚合条（244 批新增 div.ant-table-summary，约 35px）实高并入
  // reserve——固定 64 少扣它，聚合条压住分页器上沿且 pager 被页面裁切（产线截图圈红）
  assert.equal(calculateLocatorTableScrollHeight(900, 328, 99), 473);
  assert.equal(calculateLocatorTableScrollHeight(900, 328, 64), 508);
  // 极小视口保底：钳到最小高度，不给 0/负数（antd 会塌陷为不可滚动）
  assert.equal(calculateLocatorTableScrollHeight(420, 328), 160);
  assert.equal(calculateLocatorTableScrollHeight(300, 328), 160);
});

test('accepts only HTTPS console URLs without userinfo', () => {
  assert.equal(
    safeConsoleUrl('https://kafka.console.aliyun.com/region/cn-shanghai/instances'),
    'https://kafka.console.aliyun.com/region/cn-shanghai/instances',
  );
  assert.equal(safeConsoleUrl('http://internal.example/console'), null);
  assert.equal(safeConsoleUrl('https://user:password@example.com/console'), null);
  assert.equal(safeConsoleUrl('not-a-url'), null);
});

test('catalog-not-ready gives the user an actionable recovery path', () => {
  assert.deepEqual(errorPresentation('CATALOG_NOT_READY'), {
    kind: 'not-ready',
    message: '资源目录结构升级未完成',
    description: '当前无法查询逻辑资源，连接中心及已有安全连接信息不受影响。管理员完成目录升级后，请点击“重新查询”。',
  });
});

test('catalog refresh is blocked until the catalog upgrade is ready', () => {
  assert.equal(canRefreshCatalog(2, 'not-ready'), false);
  assert.equal(canRefreshCatalog(2, 'unavailable'), true);
  assert.equal(canRefreshCatalog(0, undefined), false);
});

test('labels the fixed catalog origin without implying a selectable source', () => {
  assert.equal(catalogOriginLabel('REAL'), '真实 Provider 目录');
  assert.equal(catalogOriginLabel('E2E'), '自动化 E2E 目录');
});

test('separates directory discovery from a real read-only confirmation', () => {
  assert.equal(catalogStatusLabel('ACTIVE'), '目录已发现');
  assert.deepEqual(verificationPresentation(null), {
    status: 'CATALOG_ONLY',
    label: '仅目录发现',
    message: '当前只证明资源目录发现过该位置，尚未完成只读验证。',
  });
  assert.deepEqual(verificationPresentation('2026-07-28T03:00:00Z'), {
    status: 'CONFIRMED',
    label: '已只读验证',
    message: '已通过该产品的只读资源查询确认该位置存在。',
  });
});

test('catalog status label keeps unknown values explicit instead of silent passthrough', () => {
  assert.equal(catalogStatusLabel(null), '目录状态未知');
  assert.equal(catalogStatusLabel(undefined), '目录状态未知');
  assert.equal(catalogStatusLabel('SOME_FUTURE_STATUS'), '未知状态：SOME_FUTURE_STATUS');
});

test('builds refresh requests only from an exact registered source selection', () => {
  const source = {
    environment: 'uat',
    providerType: 'ALIYUN' as const,
    productType: 'KAFKA' as const,
    registrationAlias: 'kafka-a',
    allowedResourceTypes: ['INSTANCE', 'TOPIC'] as const,
  };

  assert.equal(refreshSourceKey(source), 'uat|ALIYUN|KAFKA|kafka-a');
  assert.deepEqual(createRefreshRequest(source, ['TOPIC']), {
    environment: 'uat',
    providerType: 'ALIYUN',
    productType: 'KAFKA',
    registrationAlias: 'kafka-a',
    requestedResourceTypes: ['TOPIC'],
  });
  assert.equal(createRefreshRequest(source, []), null);
  assert.equal(createRefreshRequest(source, ['TABLE']), null);
  assert.equal(createRefreshRequest(undefined, ['TOPIC']), null);
});

test('reserves the console window before awaiting the console URL', async () => {
  const openSafeConsoleLink = (resourceLocatorView as unknown as {
    openSafeConsoleLink?: (
      resolveUrl: () => Promise<string>,
      openWindow: () => {
        opener: unknown;
        location: { replace: (url: string) => void };
        close: () => void;
      } | null,
    ) => Promise<string>;
  }).openSafeConsoleLink;

  assert.equal(typeof openSafeConsoleLink, 'function');

  let resolveStarted = false;
  let replacedUrl = '';
  const popup = {
    opener: {} as unknown,
    location: { replace: (url: string) => { replacedUrl = url; } },
    close: () => undefined,
  };

  const result = await openSafeConsoleLink!(
    async () => {
      resolveStarted = true;
      return 'https://kafkanext.console.aliyun.com/cn-shanghai/instances/example/groups';
    },
    () => {
      assert.equal(resolveStarted, false);
      return popup;
    },
  );

  assert.equal(result, 'opened');
  assert.equal(popup.opener, null);
  assert.equal(
    replacedUrl,
    'https://kafkanext.console.aliyun.com/cn-shanghai/instances/example/groups',
  );
});

test('reports a blocked console popup without resolving a link', async () => {
  const openSafeConsoleLink = (resourceLocatorView as unknown as {
    openSafeConsoleLink?: (
      resolveUrl: () => Promise<string>,
      openWindow: () => null,
    ) => Promise<string>;
  }).openSafeConsoleLink;

  assert.equal(typeof openSafeConsoleLink, 'function');

  let resolveStarted = false;
  const result = await openSafeConsoleLink!(
    async () => {
      resolveStarted = true;
      return 'https://example.com';
    },
    () => null,
  );

  assert.equal(result, 'blocked');
  assert.equal(resolveStarted, false);
});

test('presents a logical shard family without hiding physical scale or drift', () => {
  assert.deepEqual(resourceFamilyPresentation({
    resourceType: 'TABLE',
    resourceName: 'orders_00',
    logicalResourceName: 'orders',
    physicalResourceCount: 32,
    structureVariantCount: 2,
    structureStatus: 'STRUCTURE_DRIFT',
    shardPatterns: ['NUMERIC_SLOT'],
  }), {
    title: 'orders',
    memberLabel: '32 个物理分片',
    structureLabel: '2 个结构变体',
    structureTone: 'warning',
  });
});

test('does not call a singleton physical table a shard family', () => {
  const presentation = resourceFamilyPresentation({
    resourceType: 'TABLE',
    resourceName: 'users',
    logicalResourceName: 'users',
    physicalResourceCount: 1,
    structureVariantCount: 1,
    structureStatus: 'CONSISTENT',
    shardPatterns: ['PHYSICAL_ONLY'],
  });

  assert.equal(presentation.memberLabel, '单表');
  assert.equal(presentation.structureLabel, '结构一致');
  assert.equal(presentation.structureTone, 'success');
});

test('builds overview metrics from logical results and physical members', () => {
  assert.deepEqual(resourceOverview([
    {
      resourceType: 'TABLE', physicalResourceCount: 32,
      structureStatus: 'STRUCTURE_DRIFT', environments: ['qa', 'uat'],
    },
    {
      resourceType: 'TOPIC', physicalResourceCount: 1,
      structureStatus: 'NOT_APPLICABLE', environments: ['uat'],
    },
  ]), {
    logicalResources: 2,
    physicalResources: 33,
    driftResources: 1,
    comparedResources: 1,
    unfingerprintedResources: 0,
    environments: 2,
  });
});

test('distinguishes an empty catalog from a filtered no-match result', () => {
  assert.equal(emptyResourceState(false, false).kind, 'catalog-empty');
  assert.equal(emptyResourceState(true, true).kind, 'no-match');
});

test('does not report zero structure drift while nothing was compared', () => {
  const metrics = resourceOverview([
    {
      resourceType: 'TABLE', physicalResourceCount: 1,
      structureStatus: 'UNFINGERPRINTED', environments: ['uat'],
    },
    {
      resourceType: 'TABLE', physicalResourceCount: 1,
      structureStatus: 'UNFINGERPRINTED', environments: ['uat'],
    },
  ]);

  assert.equal(metrics.driftResources, 0);
  assert.equal(metrics.comparedResources, 0);
  assert.deepEqual(structureDriftPresentation(metrics, false), {
    value: '--',
    caption: '当前页 2 条均未比对结构',
  });
  assert.deepEqual(structureDriftPresentation({
    driftResources: 1, comparedResources: 3, unfingerprintedResources: 2,
  }, false), {
    value: '1',
    caption: '当前页 3 条已比对 · 2 条待扫描',
  });
  assert.equal(structureDriftPresentation({
    driftResources: 0, comparedResources: 0, unfingerprintedResources: 0,
  }, true).caption, '当前暂不可计算');
});

test('separates same-named tables by the database that owns them', () => {
  assert.deepEqual(resourceLocationSummary({
    parentPaths: ['dev_mgd'], databaseCount: 1,
  }), { label: '所在库', value: 'dev_mgd' });
  assert.deepEqual(resourceLocationSummary({
    parentPaths: ['dev_dmdc_ic', 'dev_mgd'], databaseCount: 5,
  }), { label: '所在库', value: 'dev_dmdc_ic / dev_mgd 等 5 个库' });
  assert.equal(resourceLocationSummary({ parentPaths: [], databaseCount: 0 }), null);
  assert.equal(resourceIdentitySubtitle({
    resourceType: 'TABLE',
    resourceName: 'dwd_com_shareholders',
    logicalResourceName: 'dwd_com_shareholders',
    physicalResourceCount: 1,
    structureVariantCount: 1,
    structureStatus: 'UNFINGERPRINTED',
    shardPatterns: ['PHYSICAL_ONLY'],
    parentPaths: ['dev_mgd'],
    databaseCount: 1,
  }), '单表 · 所在库 dev_mgd');
});

test('database column text keeps same-named rows distinguishable (1.0.17)', () => {
  // 单库直出；多库「N 个库」+ tooltip 全量；无库归属空串
  assert.equal(databaseColumnText({ parentPaths: ['qa_dwd_bond'], databaseCount: 1 }), 'qa_dwd_bond');
  assert.equal(databaseColumnText({ parentPaths: ['qa_dwd_bond', 'dev_x'], databaseCount: 4 }), '4 个库');
  assert.equal(databaseColumnText({ parentPaths: [], databaseCount: 0 }), '');
});

test('active filter chips surface parentPath as 库/Schema (1.0.14)', () => {
  const chips = activeResourceFilterChips({ parentPath: 'ddl_parity', pageNum: 1, pageSize: 20 });
  assert.deepEqual(chips, [{ group: '库/Schema', value: 'ddl_parity' }]);
});

test('identity subtitle never repeats environments owned by the column (1.0.13)', () => {
  // 环境由独立「环境」列承担——副标题不再重复（行内徽标+环境列双份实测为噪声）
  const subtitle = resourceIdentitySubtitle({
    resourceType: 'TOPIC',
    resourceName: 'orders',
    logicalResourceName: 'orders',
    physicalResourceCount: 3,
    structureVariantCount: 0,
    structureStatus: 'NOT_APPLICABLE',
    shardPatterns: ['PHYSICAL_ONLY'],
    parentPaths: [],
    databaseCount: 0,
    environments: ['qa', 'uat'],
  });
  assert.equal(subtitle, '3 个物理位置 · Topic');
  assert.ok(!subtitle.includes('qa'));
});

test('never claims a structure variant that was never fingerprinted', () => {
  assert.equal(
    structureVariantSummary(['unfingerprinted']),
    '共 1 条目录记录 · 结构指纹尚未采集',
  );
  assert.equal(
    structureVariantSummary(['0a1b2c3d4e5f', 'unfingerprinted']),
    '共 1 个结构变体 · 1 条记录待重新扫描',
  );
  assert.equal(structureVariantSummary(['0a1b2c3d4e5f']), '共 1 个结构变体');
  assert.equal(structureVariantCountLabel({
    structureStatus: 'UNFINGERPRINTED', structureVariantCount: 1,
  }), '--');
  assert.equal(structureVariantCountLabel({
    structureStatus: 'CONSISTENT', structureVariantCount: 2,
  }), '2');
});

test('translates catalog enums and scan failures into operator language', () => {
  assert.equal(resourceTypeLabel('TABLE'), '表');
  assert.equal(resourceTypeLabel('CONSUMER_GROUP'), '消费组');
  assert.equal(resourceTypeLabel('SOMETHING_NEW'), 'SOMETHING_NEW');
  assert.equal(shardPatternLabel('PHYSICAL_ONLY'), '未分片');
  assert.equal(shardPatternLabel('PARTITION'), '分区');
  assert.equal(shardPatternSummary([]), '-');
  assert.equal(shardPatternSummary(['MONTH', 'DAY']), '按月分表 / 按日分表');
  assert.equal(shardPatternSummary(['PARTITION']), '分区');
  assert.deepEqual(scanStatusPresentation('FAILED'), { tone: 'error', label: '扫描失败' });
  // 2026-12-02 单源合并：null 与 sources/timeline 同词「尚未扫描」。
  assert.equal(scanStatusPresentation(null).label, '尚未扫描');
  assert.equal(scanFailurePresentation(null), null);
  assert.equal(scanFailurePresentation('INVALID_REQUEST')?.label, '来源登记参数无效');
  assert.match(scanFailurePresentation('SOURCE_TIMEOUT')?.hint || '', /重新扫描/);
  // 未收录的扫描码不暴露为主 label（UX-10）：落到通用「扫描失败」，原始码仅留在 hint 供排查。
  assert.equal(scanFailurePresentation('BRAND_NEW_CODE')?.label, '扫描失败');
  assert.match(scanFailurePresentation('BRAND_NEW_CODE')?.hint || '', /诊断码：BRAND_NEW_CODE/);
});

test('scan failure presentation attributes SOURCE_UNREACHABLE to network honestly', () => {
  // 缺陷 H 产线实锤：openConnection 的 CommunicationsException（DNS 不可达）曾译
  // READONLY_VERIFICATION_FAILED，把「网络不通」指成「凭据失败」。新码 SOURCE_UNREACHABLE
  // 独立成档，且不给「稍后重试」的必败指引（网络/坐标问题重试无用）。
  const presentation = scanFailurePresentation('SOURCE_UNREACHABLE');
  assert.equal(presentation?.label, '来源不可达');
  assert.match(presentation?.hint || '', /网络/);
  assert.doesNotMatch(presentation?.hint || '', /稍后重试/);
});

test('READONLY_VERIFICATION_FAILED explains why and what to do, not just "contact admin"', () => {
  // §6.6 可阅读性 #1：只读凭据失败必须给出「为什么（密码轮换/过期/权限收窄）」+「怎么办
  // （核对 ro 密码与授权后重新验证）」，而不是一句「请联系管理员」就结束。
  const presentation = scanFailurePresentation('READONLY_VERIFICATION_FAILED');
  assert.equal(presentation?.label, '只读凭据校验失败');
  assert.match(presentation?.hint || '', /只读/);
  assert.match(presentation?.hint || '', /密码轮换/);
  assert.match(presentation?.hint || '', /密码过期/);
  assert.match(presentation?.hint || '', /授权范围收窄/);
  assert.match(presentation?.hint || '', /重新验证/);
});

test('orders resource type filters by containment instead of enum spelling', () => {
  assert.deepEqual(
    resourceTypeOptions(['ALIAS', 'CONSUMER_GROUP', 'DATABASE', 'INDEX', 'INSTANCE', 'TABLE'])
      .map((option) => option.label),
    ['实例', '数据库', '表', '消费组', '索引', '索引别名'],
  );
  // 2026-11-21 波7 K5 随迁：option 补原生 title（=label 全值，窄下拉截断悬停可见，
  // 连接侧 selectOptions 同款）——形状断言同步带上 title
  assert.deepEqual(resourceTypeOptions(['TABLE', 'FUTURE_TYPE']), [
    { label: '表', value: 'TABLE', title: '表' },
    { label: 'FUTURE_TYPE', value: 'FUTURE_TYPE', title: 'FUTURE_TYPE' },
  ]);
  assert.deepEqual(resourceTypeOptions(null), []);
});

test('states production scope as observation only, without any write entry', () => {
  assert.equal(scopeLabel('prod'), '生产：资源定位只读');
  assert.match(PRODUCTION_OBSERVE_NOTICE, /只读观测/);
  assert.match(PRODUCTION_OBSERVE_NOTICE, /检索/);
  assert.match(PRODUCTION_OBSERVE_NOTICE, /查看表结构/);
  assert.match(PRODUCTION_OBSERVE_NOTICE, /不提供单资源刷新、实时搜索或任何写入入口/);
  // 2026-11-24：生产观测「开了也要重扫」必须说在提示里，否则新主题/消费组搜不到会被当成没生成
  assert.match(PRODUCTION_OBSERVE_NOTICE, /下一轮扫描/);
});

test('shows the production notice only while production is part of the filter', () => {
  assert.equal(productionNoticeVisible([]), false);
  assert.equal(productionNoticeVisible(['uat']), false);
  assert.equal(productionNoticeVisible(['prod']), true);
  assert.equal(productionNoticeVisible(['uat', 'prod']), true);
});

test('refuses manual source refresh for a production-only filter and says why', () => {
  const production = catalogRefreshAffordance({
    sourceCount: 3, environments: ['prod'],
  });
  assert.equal(production.disabled, true);
  assert.equal(production.hint, '生产环境不提供手动刷新，目录由定时只读扫描维护');

  const mixed = catalogRefreshAffordance({
    sourceCount: 3, environments: ['prod', 'uat'],
  });
  assert.equal(mixed.disabled, false);
  assert.equal(mixed.hint, '刷新已登记来源，更新资源目录与结构指纹');
});

test('keeps the existing refresh blockers ahead of the production explanation', () => {
  const noSource = catalogRefreshAffordance({ sourceCount: 0, environments: [] });
  assert.equal(noSource.disabled, true);
  assert.equal(noSource.hint, '暂无已登记的可扫描来源');

  const upgrading = catalogRefreshAffordance({
    sourceCount: 3, errorKind: 'not-ready', environments: ['prod'],
  });
  assert.equal(upgrading.disabled, true);
  assert.equal(upgrading.hint, '资源目录升级完成后才能刷新来源');

  const usable = catalogRefreshAffordance({ sourceCount: 3, environments: ['uat'] });
  assert.equal(usable.disabled, false);
  assert.equal(canRefreshCatalog(3, undefined), true);
});

test('only surfaces 重新查询 when a filter or keyword drives the current query', () => {
  // 有活动筛选/关键词时才值得出现，否则改筛选或回车已会自动查询
  const withFilters = catalogRequeryAffordance({
    blocked: false, hasActiveFilters: true, hasKeyword: false, loading: false,
  });
  assert.equal(withFilters.visible, true);
  assert.match(withFilters.hint, /不刷新来源/);

  const withKeyword = catalogRequeryAffordance({
    blocked: false, hasActiveFilters: false, hasKeyword: true, loading: false,
  });
  assert.equal(withKeyword.visible, true);

  // 无任何筛选也不带关键词 → 重新查询没有任何新动作可做，隐藏它，避免和「刷新来源」争抢工具栏
  const idle = catalogRequeryAffordance({
    blocked: false, hasActiveFilters: false, hasKeyword: false, loading: false,
  });
  assert.equal(idle.visible, false);
});

test('never surfaces 重新查询 while the catalog upgrade blocks the query path', () => {
  const blocked = catalogRequeryAffordance({
    blocked: true, hasActiveFilters: true, hasKeyword: false, loading: false,
  });
  assert.equal(blocked.visible, false);
});

test('describes the active match semantics only when a keyword is present', () => {
  // 无关键词时不强调匹配语义
  assert.equal(activeMatchDisplay('EXACT', false), null);
  assert.equal(activeMatchDisplay(undefined, false), null);
  // 显式选中的精确/前缀模式给出明确说明
  assert.deepEqual(activeMatchDisplay('EXACT', true), {
    label: '精确',
    description: '名称与关键字完全一致',
  });
  assert.deepEqual(activeMatchDisplay('PREFIX', true), {
    label: '前缀',
    description: '名称以关键字开头',
  });
  // 包含模式是默认行为，标记为默认，避免用户误以为存在特殊逻辑
  assert.deepEqual(activeMatchDisplay('CONTAINS', true), {
    label: '包含',
    description: '名称中任意位置包含关键字（默认）',
  });
  // 未选中任何模式时（回退到默认包含）不产生额外提示
  assert.equal(activeMatchDisplay(undefined, true), null);
});

test('summarizes active keyword, match mode, and filter facets as readable chips', () => {
  assert.deepEqual(activeResourceFilterChips({}), []);
  assert.deepEqual(activeResourceFilterChips({ pageNum: 2, pageSize: 20 }), []);

  const chips = activeResourceFilterChips({
    keyword: 'bond_rating',
    matchMode: 'PREFIX',
    environments: ['uat', 'prod'],
    productTypes: ['MYSQL'],
    resourceTypes: ['TABLE'],
    structureStatuses: ['STRUCTURE_DRIFT'],
  });
  assert.deepEqual(chips, [
    { group: '关键词', value: '“bond_rating” (前缀)' },
    { group: '环境', value: 'uat' },
    { group: '环境', value: 'prod' },
    { group: '产品', value: 'MYSQL' },
    { group: '资源类型', value: '表' },
    { group: '结构状态', value: '结构漂移' },
  ]);
});

test('defaults a contains-mode keyword to a plain quoted chip and maps prod alias', () => {
  const chips = activeResourceFilterChips({
    keyword: 'bond',
    matchMode: 'CONTAINS',
    environments: ['prd'],
  });
  assert.deepEqual(chips, [
    { group: '关键词', value: '“bond”' },
    { group: '环境', value: 'prod' },
  ]);
});

test('locationHealth states echo as readable chips（波9 W-F6 筛选回声）', () => {
  // 四态逐条展开为「位置健康」组 chips——筛了什么在当前筛选区要看得见（按选中序）
  const chips = activeResourceFilterChips({ locationHealth: ['BLOCKED', 'DEGRADED'] });
  assert.deepEqual(chips, [
    { group: '位置健康', value: '阻断' },
    { group: '位置健康', value: '降级' },
  ]);
  // 未知值不裸奔枚举码也不炸——回显原值（与结构状态同款兜底）
  assert.deepEqual(
    activeResourceFilterChips({ locationHealth: ['WEIRD'] }),
    [{ group: '位置健康', value: 'WEIRD' }],
  );
  // 选项标签覆盖 CHECK 同源四态全值域
  assert.deepEqual(
    LOCATION_HEALTH_FILTER_OPTIONS.map((option) => option.label),
    ['健康', '降级', '阻断', '未知'],
  );
  assert.equal(locationHealthLabel('HEALTHY'), '健康');
});

test('maps every known product to its architecture family with an other fallback', () => {
  assert.equal(architectureFamilyOf('MYSQL').key, 'database');
  assert.equal(architectureFamilyOf('POSTGRESQL').key, 'database');
  assert.equal(architectureFamilyOf('POLARDB_MYSQL').key, 'database');
  assert.equal(architectureFamilyOf('POLARDB_POSTGRESQL').key, 'database');
  assert.equal(architectureFamilyOf('RDS').key, 'database');
  assert.equal(architectureFamilyOf('POLARDB').key, 'database');
  assert.equal(architectureFamilyOf('KAFKA').key, 'messaging');
  assert.equal(architectureFamilyOf('ROCKETMQ').key, 'messaging');
  assert.equal(architectureFamilyOf('RABBITMQ').key, 'messaging');
  assert.equal(architectureFamilyOf('ELASTICSEARCH').key, 'search');
  assert.equal(architectureFamilyOf('REDIS').key, 'cache');
  assert.equal(architectureFamilyOf('UNKNOWN_PRODUCT').key, 'other');
  assert.equal(architectureFamilyOf(null).key, 'other');
});

test('family filter chips aggregate page records per architecture family', () => {
  const chips = familyFilterChips([
    { productType: 'MYSQL' },
    { productType: 'KAFKA' },
    { productType: 'MYSQL' },
    { productType: 'ROCKETMQ' },
    { productType: 'MYSQL' },
  ]);

  assert.equal(chips.length, 2);
  assert.equal(chips[0].family, 'database');
  assert.equal(chips[0].label, '关系型数据库 3');
  assert.equal(chips[1].family, 'messaging');
  assert.equal(chips[1].label, '消息队列 2');
});

test('family filter chips collect distinct product types in first-seen order', () => {
  const chips = familyFilterChips([
    { productType: 'MYSQL' },
    { productType: 'POLARDB_MYSQL' },
    { productType: 'MYSQL' },
  ]);

  assert.equal(chips.length, 1);
  assert.deepEqual(chips[0].productTypes, ['MYSQL', 'POLARDB_MYSQL']);
});

test('family filter chips follow the fixed family order, not record order', () => {
  const chips = familyFilterChips([
    { productType: 'REDIS' },
    { productType: 'ELASTICSEARCH' },
    { productType: 'KAFKA' },
    { productType: 'MYSQL' },
  ]);

  assert.deepEqual(
    chips.map((chip) => chip.family),
    ['database', 'messaging', 'search', 'cache'],
  );
  // 同样的集合换个输入顺序，输出顺序不变
  const reordered = familyFilterChips([
    { productType: 'MYSQL' },
    { productType: 'REDIS' },
  ]);
  assert.deepEqual(reordered.map((chip) => chip.family), ['database', 'cache']);
});

test('family filter chips fold unknown products into the other family', () => {
  const chips = familyFilterChips([
    { productType: 'SOME_NEW_PRODUCT' as never },
  ]);

  assert.equal(chips.length, 1);
  assert.equal(chips[0].family, 'other');
  assert.equal(chips[0].label, '其他中间件 1');
  assert.deepEqual(chips[0].productTypes, ['SOME_NEW_PRODUCT']);
});

test('family filter chips return an empty list for empty input', () => {
  assert.deepEqual(familyFilterChips([]), []);
  assert.deepEqual(familyFilterChips(null), []);
  assert.deepEqual(familyFilterChips(undefined), []);
});

test('familyFilterChipsFromStats aggregates full-catalog product counts into families', () => {
  // 全量 product_type 计数 → 按架构族聚合，不是逐条 record
  const chips = familyFilterChipsFromStats([
    { productType: 'MYSQL', logicalCount: 272 },
    { productType: 'POLARDB_MYSQL', logicalCount: 145 },
    { productType: 'ELASTICSEARCH', logicalCount: 34 },
    { productType: 'REDIS', logicalCount: 20 },
  ]);
  const db = chips.find((c) => c.family === 'database');
  const search = chips.find((c) => c.family === 'search');
  assert.ok(db);
  assert.equal(db.label, `关系型数据库 ${272 + 145}`);
  assert.deepEqual(db.productTypes.sort(), ['MYSQL', 'POLARDB_MYSQL']);
  assert.equal(search.label, '搜索引擎 34');
  // 空输入
  assert.deepEqual(familyFilterChipsFromStats(null), []);
  assert.deepEqual(familyFilterChipsFromStats(undefined), []);
});

test('driftCountFromStats extracts the STRUCTURE_DRIFT count from full catalog stats', () => {
  assert.equal(driftCountFromStats([
    { structureStatus: 'CONSISTENT', logicalCount: 406 },
    { structureStatus: 'STRUCTURE_DRIFT', logicalCount: 13 },
    { structureStatus: 'UNFINGERPRINTED', logicalCount: 25 },
  ]), 13);
  // 无漂移
  assert.equal(driftCountFromStats([
    { structureStatus: 'CONSISTENT', logicalCount: 100 },
  ]), 0);
  assert.equal(driftCountFromStats(null), 0);
  assert.equal(driftCountFromStats(undefined), 0);
});

test('COLLECTION resource type renders a localized label and family', () => {
  assert.notEqual(resourceTypeLabel('COLLECTION'), 'COLLECTION');
  assert.equal(resourceTypeLabel('COLLECTION'), '集合');
  // 族分类函数为 architectureFamilyOf：MILVUS 必须落入「向量」族（key=vector）。
  assert.equal(architectureFamilyOf('MILVUS').key, 'vector');
  assert.equal(architectureFamilyOf('MILVUS').title, '向量检索');
});

test('resourceVerifyOutcome: all positions reachable is a success with count', () => {
  const outcome = resourceVerifyOutcome({
    successCount: 8, failedCount: 0, timeoutCount: 0, errorCode: null,
  });
  assert.equal(outcome.tone, 'success');
  assert.match(outcome.text, /8 个位置全部可达/);
});

test('resourceVerifyOutcome: partial failure is a warning with breakdown', () => {
  const outcome = resourceVerifyOutcome({
    successCount: 5, failedCount: 2, timeoutCount: 1, errorCode: null,
  });
  assert.equal(outcome.tone, 'warning');
  assert.match(outcome.text, /5 可达/);
  assert.match(outcome.text, /2 失败/);
  assert.match(outcome.text, /1 超时/);
  assert.match(outcome.text, /连接中心/);
});

test('resourceVerifyOutcome: total failure is an error', () => {
  const outcome = resourceVerifyOutcome({
    successCount: 0, failedCount: 2, timeoutCount: 1, errorCode: null,
  });
  assert.equal(outcome.tone, 'error');
  assert.match(outcome.text, /全部位置不可达/);
});

test('resourceVerifyOutcome: errorCode beats counts and maps via errorPresentation', () => {
  const outcome = resourceVerifyOutcome({
    successCount: 3, failedCount: 0, timeoutCount: 0, errorCode: 'CATALOG_NOT_READY',
  });
  assert.equal(outcome.tone, 'error');
  assert.equal(outcome.text, errorPresentation('CATALOG_NOT_READY').message);
});

test('resourceVerifyOutcome: zero verifiable locations is informational', () => {
  const outcome = resourceVerifyOutcome({
    successCount: 0, failedCount: 0, timeoutCount: 0, errorCode: null,
  });
  assert.equal(outcome.tone, 'info');
  assert.match(outcome.text, /没有可验证的位置/);
});

test('resourceVerifyOutcome: pure timeout with zero success is an error', () => {
  const outcome = resourceVerifyOutcome({
    successCount: 0, failedCount: 0, timeoutCount: 2, errorCode: null,
  });
  assert.equal(outcome.tone, 'error');
  assert.match(outcome.text, /0 失败 · 2 超时/);
});

test('emptyResultGuidance: empty catalog explains formation without demanding a button', () => {
  const text = emptyResultGuidance([], true);
  assert.match(text, /尚未形成/);
  assert.match(text, /完成刷新后即可查询/);
  assert.doesNotMatch(text, /请先/);
});

test('emptyResultGuidance: instance-only catalog with keyword explains granularity gap', () => {
  const breakdown = [{ type: 'INSTANCE', label: '实例', count: 3 }];
  const text = emptyResultGuidance(breakdown, true);
  assert.match(text, /只收录了实例级数据/);
  assert.match(text, /尚未出现在目录/);
  assert.match(text, /尚未完成刷新/);
  assert.match(text, /未配置只读凭据/);
});

test('emptyResultGuidance: fine-grained catalog without match is a plain filter no-match', () => {
  const breakdown = [
    { type: 'INSTANCE', label: '实例', count: 3 },
    { type: 'TABLE', label: '表', count: 12 },
  ];
  const text = emptyResultGuidance(breakdown, true);
  assert.match(text, /没有匹配当前条件/);
  assert.doesNotMatch(text, /凭据/);
  assert.doesNotMatch(text, /尚未出现在目录/);
});

test('emptyResultGuidance: no keyword never suggests the granularity explanation', () => {
  const breakdown = [{ type: 'INSTANCE', label: '实例', count: 3 }];
  const text = emptyResultGuidance(breakdown, false);
  assert.match(text, /没有匹配当前条件/);
});

test('errorPresentation covers REQUEST_FAILED with a retryable honest message', () => {
  const presentation = errorPresentation('REQUEST_FAILED');
  assert.equal(presentation.kind, 'error');
  assert.match(presentation.message, /请求未能完成/);
  assert.match(presentation.message, /重试/);
});

test('errorPresentation covers UNSUPPORTED_RESOURCE_TYPE as non-retryable product gap (1.0.7)', () => {
  // 产品无此定义实现（如 ROCKETMQ TOPIC 配置）——非瞬时故障，不得引导重试
  const presentation = errorPresentation('UNSUPPORTED_RESOURCE_TYPE');
  assert.equal(presentation.kind, 'unavailable');
  assert.match(presentation.message, /暂不支持/);
  assert.doesNotMatch(presentation.message, /重试/);
});

test('productTypeLabel/providerTypeLabel render canonical display names (1.0.8)', () => {
  assert.equal(productTypeLabel('POLARDB_POSTGRESQL'), 'PolarDB PostgreSQL');
  assert.equal(productTypeLabel('MYSQL'), 'MySQL');
  assert.equal(productTypeLabel('ELASTICSEARCH'), 'Elasticsearch');
  // 未知产品直出原文（不猜语义），空值归一 '-'
  assert.equal(productTypeLabel('SOME_FUTURE_PRODUCT'), 'SOME_FUTURE_PRODUCT');
  assert.equal(productTypeLabel(null), '-');
  assert.equal(providerTypeLabel('NACOS'), 'Nacos');
  assert.equal(providerTypeLabel('ALIYUN'), '阿里云');
  assert.equal(providerTypeLabel('SELF_HOSTED'), '自建');
  assert.equal(providerTypeLabel(undefined), '-');
});

test('detailMetadataRows formats estimatedRows and relationKind for readability (1.0.8)', () => {
  const rows = detailMetadataRows({
    providerType: 'ALIYUN',
    environment: 'prod',
    safeAttributes: { estimatedRows: '1000000', relationKind: 'MATERIALIZED_VIEW' },
  });
  const byLabel = Object.fromEntries(rows.map((row) => [row.label, row.value]));
  assert.equal(byLabel['预估行数'], '1,000,000');
  assert.equal(byLabel['关系类型'], '物化视图');
});

test('disabledActionSummary merges same-reason blocks into one sentence (1.0.8)', () => {
  const sameReason = resourceActionAffordances({
    consoleLinkAllowed: false, consoleLinkBlockReason: 'SOURCE_DISABLED',
    verifyAllowed: false, verifyBlockReason: 'SOURCE_DISABLED',
    definitionKind: null,
  });
  assert.deepEqual(disabledActionSummary(sameReason),
    ['来源未启用或不在允许范围：控制台跳转、只读验证均不可用']);
  // 不同因不合并——两句各念各的
  const mixed = resourceActionAffordances({
    consoleLinkAllowed: false, consoleLinkBlockReason: 'PROD_RESTRICTED',
    verifyAllowed: false, verifyBlockReason: 'NO_PERMISSION',
    definitionKind: null,
  });
  assert.equal(disabledActionSummary(mixed).length, 2);
  // 单禁用保持原 hint 句式
  const single = resourceActionAffordances({
    consoleLinkAllowed: false, consoleLinkBlockReason: 'SOURCE_DISABLED',
    verifyAllowed: true, verifyBlockReason: null,
    definitionKind: null,
  });
  assert.deepEqual(disabledActionSummary(single),
    ['来源未启用或不在允许范围，控制台跳转不可用']);
});

test('detailMetadataRows compacts nacos coordinates into two lines (1.0.9)', () => {
  // 坐标段从 5 行（命名空间 ID/命名空间/分组/Data ID + Descriptions 里重复的 Nacos 坐标行）
  // 压缩为 2 行：命名空间同值合并；分组+DataID 合并为 Nacos 坐标一行
  const rows = detailMetadataRows({
    providerType: 'NACOS', environment: 'qa',
    namespaceId: 'qa', namespace: 'qa',
    group: 'public', dataId: 'pg_onshore_conn.properties',
    safeAttributes: {},
  });
  const byLabel = Object.fromEntries(rows.map((row) => [row.label, row.value]));
  assert.equal(byLabel['命名空间'], 'qa');
  assert.equal(byLabel['Nacos 坐标'], 'public,pg_onshore_conn.properties');
  // 旧四行不再单独出现
  assert.equal(byLabel['命名空间 ID'], undefined);
  assert.equal(byLabel['分组'], undefined);
  assert.equal(byLabel['Data ID'], undefined);
  // 命名空间 ID 与名称不同：一行「名称（ID）」
  const named = detailMetadataRows({
    providerType: 'NACOS', environment: 'qa',
    namespaceId: 'f47ac10b-58cc', namespace: '交易库',
    group: 'g1', dataId: 'x.yml', safeAttributes: {},
  });
  const namedByLabel = Object.fromEntries(named.map((row) => [row.label, row.value]));
  assert.equal(namedByLabel['命名空间'], '交易库（f47ac10b-58cc）');
  assert.equal(namedByLabel['Nacos 坐标'], 'g1,x.yml');
});

test('collapseRedactedLocations merges prod redacted duplicates, keeps coordinate-bearing rows distinct (1.0.8)', () => {
  // 实测形态：mse 实例被 7 个生产连接配置引用，坐标脱敏置空 → 7 段雷同卡
  const items = collapseRedactedLocations([
    ...Array.from({ length: 7 }, () => ({
      environment: 'prod', providerType: 'NACOS', instanceId: 'mse-2e1b1f50',
      group: null, dataId: null,
    })),
    { environment: 'qa', providerType: 'NACOS', instanceId: 'mse-qa',
      group: 'public', dataId: 'a.properties' },
  ]);
  assert.equal(items.length, 2);
  assert.equal(items[0].mergedCount, 7);
  assert.equal(items[1].mergedCount, 1);
  // prod 但带坐标 → 坐标即区分维度，不合并
  const withCoordinates = collapseRedactedLocations([
    { environment: 'prod', providerType: 'NACOS', instanceId: 'a', group: 'public', dataId: 'x.yml' },
    { environment: 'prod', providerType: 'NACOS', instanceId: 'a', group: 'public', dataId: 'y.yml' },
  ]);
  assert.equal(withCoordinates.length, 2);
  // 不同实例的 prod 脱敏行各成一组
  const twoInstances = collapseRedactedLocations([
    { environment: 'prod', providerType: 'NACOS', instanceId: 'a', group: null, dataId: null },
    { environment: 'prod', providerType: 'NACOS', instanceId: 'b', group: null, dataId: null },
  ]);
  assert.equal(twoInstances.length, 2);
});

test('groupLocationsByPosition collapses same-physical-position sources and puts prod first (1.0.19)', () => {
  // 实测形态：v5 同实例同库同表被 10 个连接配置重复声明 → 10 张雷同卡（聚合错误）；
  // 应按真实物理位置归并为一组，配置穷举在组内；prod 位置排最前（用户拍板：以生产为准）
  const samePosition = Array.from({ length: 10 }, (_, i) => ({
    environment: 'qa', providerType: 'NACOS', instanceName: 'qa2-config-nacos',
    parentPath: 'dev_dwd_bond_excel', physicalResourceName: 'onshore_bond_filter_v5',
    dataId: `polar_conn_${i}.properties`, namespaceName: 'qa', configGroup: 'public',
  }));
  const groups = groupLocationsByPosition(samePosition);
  assert.equal(groups.length, 1);
  assert.equal(groups[0].sources.length, 10);
  assert.equal(groups[0].environment, 'qa');

  // prod 排最前；无 prod 时测试环境保持并列（让用户自己选）
  const mixed = groupLocationsByPosition([
    { environment: 'qa', instanceName: 'qa-nacos', parentPath: 'db1', dataId: 'a.properties' },
    { environment: 'prod', instanceName: 'prod-nacos', parentPath: 'db1', dataId: 'b.properties' },
    { environment: 'uat', instanceName: 'uat-nacos', parentPath: 'db1', dataId: 'c.properties' },
  ]);
  assert.equal(mixed.length, 3);
  assert.equal(mixed[0].environment, 'prod');
  assert.deepEqual(mixed.map((g) => g.environment), ['prod', 'qa', 'uat']);

  // 不同库不并组；同库同实例不同表不并组
  const byDb = groupLocationsByPosition([
    { environment: 'qa', instanceName: 'n', parentPath: 'db_a', dataId: 'x.properties' },
    { environment: 'qa', instanceName: 'n', parentPath: 'db_b', dataId: 'y.properties' },
  ]);
  assert.equal(byDb.length, 2);
});

test('primaryPositionSummary takes prod representative as authoritative location (1.0.19)', () => {
  // 用户拍板：prd 配置定位唯一时优先以 prd 判断库表在哪里；qa 共用实例给跳转集合
  const groups = groupLocationsByPosition([
    { environment: 'qa', instanceName: 'qa-nacos', parentPath: 'db1', dataId: 'a.properties',
      namespaceName: 'qa', configGroup: 'public' },
    { environment: 'prod', instanceName: 'prod-nacos', parentPath: 'db1', dataId: 'b.properties',
      namespaceName: 'prd', configGroup: 'public' },
  ]);
  const primary = primaryPositionSummary(groups);
  assert.ok(primary);
  assert.equal(primary.environment, 'prod');
  assert.equal(primary.instanceName, 'prod-nacos');
  assert.equal(primary.isProd, true);
  // 无 prod：诚实 null（不拿测试环境冒充权威定位）
  const qaOnly = primaryPositionSummary(groupLocationsByPosition([
    { environment: 'qa', instanceName: 'qa-nacos', parentPath: 'db1', dataId: 'a.properties' },
  ]));
  assert.equal(qaOnly, null);
  // 空位置
  assert.equal(primaryPositionSummary([]), null);
});

test('variant selector hidden for single variant and labels carry member/env semantics (1.0.19)', () => {
  // 用户批评：单变体还渲染「变体 3da9890e8807」选择器——无语义且多余；
  // 多变体选项语义化：结构 #N（成员数 · 环境），哈希不再做主文案
  assert.equal(shouldShowVariantSelector([{ structureVariantId: 'abc123', physicalResourceCount: 1, environments: ['qa'] }]), false);
  assert.equal(shouldShowVariantSelector([
    { structureVariantId: 'abc123', physicalResourceCount: 3, environments: ['qa', 'uat'] },
    { structureVariantId: 'def456', physicalResourceCount: 1, environments: ['prod'] },
  ]), true);
  assert.deepEqual(structureVariantOptionLabel(
    { structureVariantId: 'abc123', physicalResourceCount: 3, environments: ['qa', 'uat'] }, 0),
    '结构 #1（3 成员 · qa/uat）');
  assert.deepEqual(structureVariantOptionLabel(
    { structureVariantId: 'def456', physicalResourceCount: 1, environments: ['prod'] }, 1),
    '结构 #2（1 成员 · prod）');
});

test('dedupeDatabaseTables collapses same-name cross-product groups by name (1.0.10)', () => {
  // 实测形态：双源注册库的 8 条表链接实为 4 名 × (MySQL + PolarDB MySQL) 两组
  const records = [
    { resourceName: 'bond_basic', productType: 'MYSQL', resourceKey: 'k1' },
    { resourceName: 'bond_basic', productType: 'POLARDB_MYSQL', resourceKey: 'k2' },
    { resourceName: 'ledger', productType: 'MYSQL', resourceKey: 'k3' },
  ];
  const links = dedupeDatabaseTables(records);
  assert.equal(links.length, 2);
  assert.equal(links[0].name, 'bond_basic');
  assert.equal(links[0].primary.resourceKey, 'k1');
  assert.deepEqual(links[0].siblingProducts, ['POLARDB_MYSQL']);
  assert.equal(links[1].name, 'ledger');
  assert.deepEqual(links[1].siblingProducts, []);
  // 同产品同名（异常数据）不重复计数
  const dup = dedupeDatabaseTables([
    { resourceName: 't', productType: 'MYSQL', resourceKey: 'a' },
    { resourceName: 't', productType: 'MYSQL', resourceKey: 'b' },
  ]);
  assert.equal(dup.length, 1);
  assert.deepEqual(dup[0].siblingProducts, []);
});

test('structureStatusPresentation maps every backend enum and never guesses unknowns', () => {
  assert.deepEqual(structureStatusPresentation('CONSISTENT'), { label: '结构一致', tone: 'success' });
  assert.deepEqual(structureStatusPresentation('STRUCTURE_DRIFT'), { label: '结构漂移', tone: 'warning' });
  assert.deepEqual(structureStatusPresentation('UNFINGERPRINTED'), { label: '待重新扫描结构', tone: 'default' });
  assert.deepEqual(structureStatusPresentation('NOT_APPLICABLE'), { label: '无需结构比对', tone: 'default' });
  // 章程 §2：后端先行上线的新枚举不得被渲染成任何已知语义
  const unknown = structureStatusPresentation('SOME_FUTURE_STATUS' as never);
  assert.equal(unknown.label, '未知状态（SOME_FUTURE_STATUS）');
  assert.equal(unknown.tone, 'default');
});

test('empty catalog guidance tiers by registration and refresh state', () => {
  // 选项接口失败：来源登记状况不可考，不猜（Hero 静态文案兜底）
  assert.equal(emptyCatalogGuidance({
    optionsLoaded: false, registeredSourceCount: 0, catalogUpdatedAt: null,
  }), null);
  // 未登记来源：说出配置位置（宿主 yml），不空泛承诺「等待刷新」；不提供刷新动作
  const unregistered = emptyCatalogGuidance({
    optionsLoaded: true, registeredSourceCount: 0, catalogUpdatedAt: null,
  });
  assert.ok(unregistered);
  assert.match(unregistered.title, /尚未登记可扫描的来源/);
  assert.match(unregistered.description, /aliyun-sources/);
  assert.match(unregistered.description, /nacos-sources/);
  assert.equal(unregistered.showRefreshAction, false);
  // 已登记未首刷：给出首刷动作
  const neverRefreshed = emptyCatalogGuidance({
    optionsLoaded: true, registeredSourceCount: 2, catalogUpdatedAt: null,
  });
  assert.ok(neverRefreshed);
  assert.match(neverRefreshed.title, /已登记 2 个来源，尚未完成首次目录刷新/);
  assert.equal(neverRefreshed.showRefreshAction, true);
  // 已登记已刷新仍空：归因到扫描范围配置
  const refreshedEmpty = emptyCatalogGuidance({
    optionsLoaded: true, registeredSourceCount: 2, catalogUpdatedAt: '2026-08-10T00:00:00Z',
  });
  assert.ok(refreshedEmpty);
  assert.match(refreshedEmpty.title, /未发现资源/);
  assert.equal(refreshedEmpty.showRefreshAction, true);
});

test('empty catalog guidance for view-only accounts tiers by refresh time without claiming registration', () => {
  // 无刷新权限：登记状况不可考（registeredSourceCount=null），只按目录刷新时间分档，
  // 文案不断言登记状态、不提供刷新动作
  const neverRefreshed = emptyCatalogGuidance({
    optionsLoaded: true, registeredSourceCount: null, catalogUpdatedAt: null,
  });
  assert.ok(neverRefreshed);
  assert.match(neverRefreshed.title, /尚未完成首次刷新/);
  assert.doesNotMatch(neverRefreshed.title, /已登记/);
  assert.equal(neverRefreshed.showRefreshAction, false);

  const refreshedEmptyViewOnly = emptyCatalogGuidance({
    optionsLoaded: true, registeredSourceCount: null, catalogUpdatedAt: '2026-08-10T00:00:00Z',
  });
  assert.ok(refreshedEmptyViewOnly);
  assert.match(refreshedEmptyViewOnly.title, /未发现可访问的资源/);
  assert.doesNotMatch(refreshedEmptyViewOnly.title, /已登记/);
  assert.equal(refreshedEmptyViewOnly.showRefreshAction, false);
});

test('empty catalog guidance keeps the registered-empty tier ahead of refresh time', () => {
  // 交叉边界：可考为 0 时优先落「未登记」档，即使目录已有刷新时间（count 优先级钉扎）
  const guidance = emptyCatalogGuidance({
    optionsLoaded: true, registeredSourceCount: 0, catalogUpdatedAt: '2026-08-10T00:00:00Z',
  });
  assert.ok(guidance);
  assert.match(guidance.title, /尚未登记可扫描的来源/);
  assert.equal(guidance.showRefreshAction, false);
});

test('catalog refresh affordance attributes the block to permission when source count is unknowable', () => {
  // sourceCount=null：无刷新权限不可考 → disabled，hint 归因权限而非「暂无已登记来源」
  const viewOnly = catalogRefreshAffordance({ sourceCount: null, environments: ['uat'] });
  assert.equal(viewOnly.disabled, true);
  assert.equal(viewOnly.hint, '刷新来源需要刷新权限，当前账号仅可浏览目录');
  // 目录级阻塞仍优先于权限归因
  const upgrading = catalogRefreshAffordance({
    sourceCount: null, errorKind: 'not-ready', environments: ['uat'],
  });
  assert.equal(upgrading.disabled, true);
  assert.equal(upgrading.hint, '资源目录升级完成后才能刷新来源');
  assert.equal(canRefreshCatalog(null, undefined), false);
});

test('cancelled refresh jobs are labelled as cancelled, never as scan failures', () => {
  const presentation = scanFailurePresentation('JOB_CANCELLED');
  assert.ok(presentation);
  assert.equal(presentation.label, '已取消');
  assert.doesNotMatch(presentation.label, /失败/);
});

test('resource suggestion items map backend VOs to shared SearchBox options (Task 14)', () => {
  // 资源侧 suggest 端点已上线（phrase_prefix + BM25）：后端 ResourceSuggestVO →
  // 共享 SearchBox 的 SuggestionItem（label 即资源名，选中即搜；类型与成员数并入 extra 副文本）
  const items = resourceSuggestionItems([
    { resourceName: 'sys_user', resourceType: 'TABLE', memberCount: 3 },
    { resourceName: 'order_topic', resourceType: 'TOPIC', memberCount: 1 },
  ]);
  assert.deepEqual(items, [
    { key: 'sys_user', label: 'sys_user', extra: '表 ×3' },
    { key: 'order_topic', label: 'order_topic', extra: 'Topic ×1' },
  ]);
  // 容错：空列表 / null / null 计数都不至于炸下拉
  assert.deepEqual(resourceSuggestionItems([]), []);
  assert.deepEqual(resourceSuggestionItems(null), []);
  assert.equal(resourceSuggestionItems([{ resourceName: 'x', resourceType: 'INDEX', memberCount: null }])[0].extra, '索引 ×0');
});

test('console link unavailable is attributed honestly through code or backend message', () => {
  // 正常宿主：starter 域码 advice 生效，data.errorCode 穿透
  const byCode = consoleLinkErrorPresentation('CONSOLE_LINK_UNAVAILABLE', '请求失败');
  assert.match(byCode.message, /未配置控制台地址或不支持控制台跳转/);
  assert.doesNotMatch(byCode.message, /请稍后重试/);
  // catch-all 宿主：域码被包成 code:500，但后端原话经 message 穿透，兜底匹配
  const byMessage = consoleLinkErrorPresentation(
    undefined,
    'The infrastructure console link is unavailable',
  );
  assert.match(byMessage.message, /未配置控制台地址或不支持控制台跳转/);
  assert.equal(byMessage.kind, byCode.kind);
  // 其余错误不吞：仍走通用 errorPresentation 口径
  const other = consoleLinkErrorPresentation(undefined, 'Network Error');
  assert.equal(other.message, errorPresentation(undefined).message);
  const rateLimited = consoleLinkErrorPresentation('RATE_LIMITED', '请求失败');
  assert.equal(rateLimited.message, errorPresentation('RATE_LIMITED').message);
});

test('verify failure is attributed honestly through code or backend message', () => {
  // 缺陷 E 实锤：宿主 catch-all 把 starter 域码包成 code:500 + 英文 message + data:null，
  // domainCode 提取不到，verify 的 catch 落 default「资源定位请求失败，请稍后重试」——
  // 归因错误（实为来源不可用）且对配置类必败错误给出「稍后重试」指引。
  // 与 consoleLinkErrorPresentation 同一防御：后端原话经 safeMessage 穿透，message 兑底分档。
  const byCode = verifyErrorPresentation('SOURCE_DISABLED', '请求失败');
  assert.match(byCode.message, /当前不可用/);
  const byMessage = verifyErrorPresentation(
    undefined,
    'The infrastructure source is disabled',
  );
  assert.equal(byMessage.message, byCode.message);
  assert.equal(byMessage.kind, byCode.kind);
  // 超时形态同样是实测原话（R10 诊断 safeMessage），兑底到 SOURCE_TIMEOUT 档
  const byTimeout = verifyErrorPresentation(
    undefined,
    'The infrastructure source timed out',
  );
  assert.equal(byTimeout.message, errorPresentation('SOURCE_TIMEOUT').message);
  // 其余错误不吞：仍走通用 errorPresentation 口径
  const other = verifyErrorPresentation(undefined, 'Network Error');
  assert.equal(other.message, errorPresentation(undefined).message);
});

test('verify error presentation routes SOURCE_UNREACHABLE through code or backend message', () => {
  // 缺陷 H：verify 路径同款误译修复后，新码与 E 同款防御——domainCode 被宿主 catch-all
  // 吞掉时，英文原话兑底分档；网络/坐标类必败故障不给「稍后重试」指引。
  const byCode = verifyErrorPresentation('SOURCE_UNREACHABLE', '请求失败');
  assert.match(byCode.message, /无法连到/);
  assert.doesNotMatch(byCode.message, /稍后重试/);
  const byMessage = verifyErrorPresentation(
    undefined,
    'The infrastructure source is unreachable',
  );
  assert.equal(byMessage.message, byCode.message);
  assert.equal(byMessage.kind, byCode.kind);
});

test('sql highlight tokenizes keywords types strings and comments', () => {
  const tokens = sqlHighlightTokens(
    'CREATE TABLE t (\n  id bigint NOT NULL, -- 主键\n  name text DEFAULT \'x\'\n);',
  );
  const kinds = Object.fromEntries(tokens.filter((t) => t.kind !== 'plain').map((t) => [t.text, t.kind]));
  assert.equal(kinds['CREATE'], 'keyword');
  assert.equal(kinds['TABLE'], 'keyword');
  assert.equal(kinds['NOT'], 'keyword');
  assert.equal(kinds['bigint'], 'type');
  assert.equal(kinds['text'], 'type');
  assert.equal(kinds["'x'"], 'string');
  const comment = tokens.find((t) => t.kind === 'comment');
  assert.ok(comment && comment.text.includes('主键'));
});

test('sql highlight never colors keywords inside string literals', () => {
  const tokens = sqlHighlightTokens("DEFAULT 'NOT NULL PRIMARY'");
  const keywordTokens = tokens.filter((t) => t.kind === 'keyword');
  assert.equal(keywordTokens.length, 1);
  assert.equal(keywordTokens[0].text, 'DEFAULT');
  const stringToken = tokens.find((t) => t.kind === 'string');
  assert.equal(stringToken.text, "'NOT NULL PRIMARY'");
});

test('sql highlight treats double-quoted identifiers as plain not keyword', () => {
  const tokens = sqlHighlightTokens('CREATE TABLE "order" ("select" bigint);');
  const keywords = tokens.filter((t) => t.kind === 'keyword').map((t) => t.text);
  assert.deepEqual(keywords, ['CREATE', 'TABLE']);
});

test('detects a connection-config intent from config-style suffixes only', () => {
  // 连接配置意图：以 .properties/.yaml/.yml/.json/.xml/.txt 结尾 → 引导去连接中心
  assert.deepEqual(detectSearchIntent('spider_conn.properties'), {
    kind: 'connection-config',
    hint: '这看起来像连接配置名（Nacos dataId）：资源目录不收录配置，可到连接中心按配置名查找',
    qualified: null,
  });
  assert.deepEqual(detectSearchIntent('order-service.yaml'), {
    kind: 'connection-config',
    hint: '这看起来像连接配置名（Nacos dataId）：资源目录不收录配置，可到连接中心按配置名查找',
    qualified: null,
  });
  assert.equal(detectSearchIntent('SHARD_CONF.JSON').kind, 'connection-config');
  assert.equal(detectSearchIntent('es-mapping.xml').kind, 'connection-config');
  assert.equal(detectSearchIntent('data.txt').kind, 'connection-config');
  // 资源名意图：普通表名/库名不含配置后缀 → 不提示
  assert.deepEqual(detectSearchIntent('onshore_bond_filter_v5'), {
    kind: null, hint: '', qualified: null,
  });
  // 空白/空串不误判
  assert.deepEqual(detectSearchIntent('  '), { kind: null, hint: '', qualified: null });
  assert.deepEqual(detectSearchIntent(''), { kind: null, hint: '', qualified: null });
  // 后缀必须是完整后缀而非前缀片段（.propert 不算）——但单点号会落 qualified-name 分支
  assert.equal(detectSearchIntent('spider.propert').kind, 'qualified-name');
});

// 2.0.43 `库.表` 限定名意图：拆成 keyword=表 + parentPath=库 的精确组合建议
test('detects a qualified-name intent and splits it into parentPath plus keyword', () => {
  const intent = detectSearchIntent('qa_dwd_bond.t_contract');
  assert.equal(intent.kind, 'qualified-name');
  assert.deepEqual(intent.qualified, { parentPath: 'qa_dwd_bond', keyword: 't_contract' });
  assert.match(intent.hint, /qa_dwd_bond 库内查找 t_contract/);
  // 连接配置意图优先：带完整配置后缀的单点号输入仍判为 connection-config
  assert.equal(detectSearchIntent('spider_conn.properties').kind, 'connection-config');
  // 多点号不判定：Kafka Topic / ES 索引名合法含多级点号，避免把资源本名误拆
  assert.equal(detectSearchIntent('order.created.v1').kind, null);
  // 两侧必须都是标识符：前导/尾随点号、空段一律不判定
  assert.equal(detectSearchIntent('.t_contract').kind, null);
  assert.equal(detectSearchIntent('qa_dwd_bond.').kind, null);
  // 含空格的自然语言输入不判定（BM25 多词 &&& 语义另有其用）
  assert.equal(detectSearchIntent('qa_dwd_bond .t_contract').kind, null);
});

// 2.0.42 行数少时表高按内容封顶(空挡修复):多行维持视口填充,少行贴内容,底线 160
test('capTableHeightToRows shrinks to content for few rows and keeps viewport fill for many', () => {
  assert.equal(capTableHeightToRows(700, 100), 700);
  assert.equal(capTableHeightToRows(700, 3), 40 + 3 * 48);
  assert.equal(capTableHeightToRows(120, 5), 160);
});

test('sql highlight marks backtick identifiers and numeric literals (2026-09-01 产品化)', () => {
  const tokens = sqlHighlightTokens(
    'CREATE TABLE `orders` (\n  `id` bigint NOT NULL AUTO_INCREMENT,\n  `amount` numeric(18,2) DEFAULT 0\n);',
  );
  const byText = new Map(tokens.filter((t) => t.kind !== 'plain').map((t) => [t.text, t.kind]));
  console.log('DEBUG tokens:', JSON.stringify(tokens));
  console.log('DEBUG byText keys:', JSON.stringify([...byText.keys()]));
  assert.equal(byText.get('`id`'), 'identifier');
  assert.equal(byText.get('`amount`'), 'identifier');
  // 数字字面量：独立 number 着色（128000/0.5 类值不再混入正文）
  const numbers = tokens.filter((t) => t.kind === 'number').map((t) => t.text);
  assert.ok(numbers.includes('18'), 'numeric literal 18 should be highlighted');
  assert.ok(numbers.includes('0'), 'default 0 should be highlighted');
});

test('ddl download button saves full sql as a file', () => {
  const source = stripComments(resourceLocatorImplementationRawSource());
  // DDL 卡片双通道导出：复制（剪贴板）+ 下载（Blob 文件，不受剪贴板限制）
  assert.match(source, /DownloadOutlined/);
  // 2026-12-02 落盘单源：DDL 下载走 saveBlob（撤销延后 30s 在 tableExport 内统一）。
  assert.match(source, /saveBlob\(`\$\{detail\.resource\.resourceName\}\.sql`, new Blob/);
});

test('catalogStatusPresentation：正常态静默降噪，生命周期态 Tag 化，未知不猜', () => {
  // 213 批体验审计#3：列头 hint 承诺三态，此前只有 ACTIVE 有中文映射；
  // ACTIVE（全表常态）保持 default 纯文本语义，非正常态才升 Tag+tone
  assert.deepEqual(catalogStatusPresentation('ACTIVE'), {
    label: '目录已发现', tone: 'default',
  });
  assert.deepEqual(catalogStatusPresentation('PENDING_DISCOVERY'), {
    label: '待发现', tone: 'warning',
  });
  assert.deepEqual(catalogStatusPresentation('PENDING'), {
    label: '待发现', tone: 'warning',
  });
  const retired = catalogStatusPresentation('RETIRED');
  assert.equal(retired.label, '已退场');
  assert.equal(retired.tone, 'default');
  assert.match(retired.hint ?? '', /退场/);
  const unknown = catalogStatusPresentation('SOME_FUTURE_STATUS');
  assert.equal(unknown.label, '未知状态（SOME_FUTURE_STATUS）');
  assert.match(unknown.hint ?? '', /尚未收录/);
  const missing = catalogStatusPresentation(null);
  assert.equal(missing.label, '目录状态未知');
  assert.ok(missing.hint);
});

// 列表「资源名称」列主显口径：合并分片组不再显示组内字典序最小的物理名
test('resourceDisplayName prefers the logical name for a merged shard family', () => {
  assert.equal(resourceDisplayName({
    resourceName: 'com_filter_result_10',
    logicalResourceName: 'com_filter_result',
  }), 'com_filter_result');
});

test('resourceDisplayName falls back to the physical name when logical is absent', () => {
  // 单表：逻辑名为空串/null/缺省一律回落物理名
  assert.equal(resourceDisplayName({ resourceName: 'users', logicalResourceName: '' }), 'users');
  assert.equal(resourceDisplayName({ resourceName: 'users', logicalResourceName: null }), 'users');
  assert.equal(resourceDisplayName({ resourceName: 'users' }), 'users');
});

test('resourceDisplayName returns the name unchanged when both agree', () => {
  assert.equal(resourceDisplayName({
    resourceName: 'orders',
    logicalResourceName: 'orders',
  }), 'orders');
});

// ── 刀1 分类色（2026-11-19）：资源类型 → 分类色档的稳定映射 ─────────────────
// 契约：已知类型按三族分组**恒定**映射（库表=cyan / 消息=violet / 检索=purple，
// 同值恒同色）；未知/空值回 neutral（不随手给新类型塞颜色）；输出只落分类档，
// 不侵占语义状态档（「生产」红线：状态语义不经过本函数）。
test('resourceTypeTone 已知类型按三族恒定映射，未知回 neutral 且不落语义档', () => {
  const expected: Record<string, string> = {
    // 库表族（关系型数据层级对象）
    INSTANCE: 'cyan', DATABASE: 'cyan', SCHEMA: 'cyan', TABLE: 'cyan', COLLECTION: 'cyan',
    // 消息族（流与队列投递对象）
    TOPIC: 'violet', CONSUMER_GROUP: 'violet', QUEUE: 'violet', EXCHANGE: 'violet', DATA_STREAM: 'violet',
    // 检索族（搜索侧索引对象）
    INDEX: 'purple', ALIAS: 'purple',
  };
  for (const [type, tone] of Object.entries(expected)) {
    assert.equal(resourceTypeTone(type), tone, `${type} 应落 ${tone} 档`);
    assert.equal(resourceTypeTone(type.toLowerCase()), tone, `${type} 应大小写规整后同档`);
    assert.equal(resourceTypeTone(`  ${type} `), tone, `${type} 应容忍空白`);
  }
  // 三族都被真实类型用到（分组立法不是摆设）
  for (const tone of ['cyan', 'violet', 'purple']) {
    assert.ok(Object.values(expected).includes(tone), `三族分组缺 ${tone} 档`);
  }
  // 未知/空值 → neutral；且分类档与语义状态档正交
  assert.equal(resourceTypeTone('SOME_FUTURE_TYPE'), 'neutral');
  assert.equal(resourceTypeTone(''), 'neutral');
  assert.equal(resourceTypeTone(null), 'neutral');
  assert.equal(resourceTypeTone(undefined), 'neutral');
  const semanticTones = new Set(['success', 'warning', 'error', 'info']);
  for (const tone of new Set(Object.values(expected))) {
    assert.ok(!semanticTones.has(tone), `资源类型分类色落进了语义状态档 ${tone}——两条通道必须正交`);
  }
});

test('tableRowEstimateText：估算值必须说「约」，null 必须说「不可得」而不是 0 行', () => {
  // 估算口径来自 statistics 目录（TABLE_ROWS / reltuples），不是 COUNT(*)
  assert.equal(tableRowEstimateText(48213), '约 48,213 行');
  assert.equal(tableRowEstimateText(0), '约 0 行');
  // 统计不可得 ≠ 空表：写成 0 行会让用户误判表是空的
  assert.equal(tableRowEstimateText(null), '行数不可得');
  assert.equal(tableRowEstimateText(undefined), '行数不可得');
  assert.equal(tableRowEstimateText(Number.NaN), '行数不可得');
});
