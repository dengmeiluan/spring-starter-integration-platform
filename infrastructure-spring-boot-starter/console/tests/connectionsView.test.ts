import assert from 'node:assert/strict';
import test from 'node:test';
import type { InfrastructureConnectionVO } from '../src/api/infrastructure.ts';
import { isCurrentSecretRequest } from '../src/features/connections/connectionSecretActions.ts';
import { productFamilyTone } from '../src/features/connections/connectionPagePresentation.ts';
import {
  buildSafeNacosCoordinates,
  kpiSharePct,
  canCopy,
  canReveal,
  connectionCredentialPresentation,
  connectionEmptyState,
  connectionPrincipalSummary,
  connectionProductionBadge,
  connectionRefreshHint,
  connectionVerificationPresentation,
  connectionVerificationTally,
  filterConnectionsByWorkbenchMode,
  preferredConnectionCopyFormat,
  snapshotRotationNotice,
  summarizeConnectionWorkbench,
  verificationHistoryPresentation,
} from '../src/features/connections/connectionsView.ts';
import * as connectionView from '../src/features/connections/connectionsView.ts';
import * as familySegmentOptionsModule from '../src/pages/familySegmentOptions.ts';

const connection = (
  overrides: Partial<InfrastructureConnectionVO> = {},
): InfrastructureConnectionVO => ({
  connectionId: 'synthetic-connection',
  regionId: 'synthetic-region',
  instanceId: 'synthetic-instance',
  instanceName: 'Synthetic instance',
  namespace: 'synthetic-namespace',
  group: 'synthetic-group',
  dataId: 'synthetic-data-id',
  configFormat: 'properties',
  category: 'MIDDLEWARE',
  productType: 'KAFKA',
  displayName: 'Synthetic connection',
  endpointSummary: 'kafka.example.test:9092',
  principalSummary: 'synthetic-user',
  secretState: 'AVAILABLE',
  parseStatus: 'PARSED',
  warning: null,
  detailFields: {
    password: 'must-not-grant-reveal',
    copyFormat: 'USERNAME_PASSWORD',
  },
  allowedRevealFields: [],
  allowedCopyFormats: [],
  environment: 'uat',
  providerType: 'ALIYUN_MSE',
  nacosServerAddress: 'https://nacos.example.test',
  namespaceId: 'synthetic-namespace-id',
  namespaceName: 'Synthetic namespace',
  architectureType: 'MESSAGING',
  accessMode: 'QUERY_ONLY',
  connectivityStatus: 'NOT_VERIFIED',
  reasonCode: null,
  lastVerifiedAt: null,
  latencyMs: null,
  snapshotVersion: 'snapshot-test-1',
  sourceUpdatedAt: '2026-07-27T00:00:00Z',
  stale: false,
  allowedExportFormats: ['SAFE_METADATA_JSON'],
  allowedActions: ['EXPORT_SAFE_METADATA'],
  ...overrides,
});

test('does not infer Kafka capabilities from product, state, details, or summaries', () => {
  const kafka = connection();

  assert.equal(canReveal(kafka, 'password'), false);
  assert.equal(canCopy(kafka, 'USERNAME_PASSWORD'), false);
});

test('uses exact backend capability membership for MySQL records', () => {
  const mysql = connection({
    productType: 'MYSQL',
    allowedRevealFields: ['ro_passwd'],
    allowedCopyFormats: ['READ_ONLY_PROPERTIES'],
  });

  assert.equal(canReveal(mysql, 'ro_passwd'), true);
  assert.equal(canCopy(mysql, 'READ_ONLY_PROPERTIES'), true);
  assert.equal(canReveal(mysql, 'password'), false);
  assert.equal(canReveal(mysql, 'roPassword'), false);
  assert.equal(canCopy(mysql, 'PROPERTIES'), false);
  assert.equal(canCopy(mysql, 'read_only_properties'), false);
});

test('tolerates duplicate and unknown backend capability values without aliasing', () => {
  const mysql = connection({
    productType: 'MYSQL',
    allowedRevealFields: ['ro_passwd', 'ro_passwd', 'unknown_field'],
    allowedCopyFormats: ['READ_ONLY_PROPERTIES', 'READ_ONLY_PROPERTIES', 'UNKNOWN_FORMAT'],
  });

  assert.equal(canReveal(mysql, 'ro_passwd'), true);
  assert.equal(canReveal(mysql, 'unknown_field'), true);
  assert.equal(canReveal(mysql, 'RO_PASSWD'), false);
  assert.equal(canCopy(mysql, 'READ_ONLY_PROPERTIES'), true);
  assert.equal(canCopy(mysql, 'UNKNOWN_FORMAT'), true);
  assert.equal(canCopy(mysql, 'read-only-properties'), false);
});

const currentRequest = (overrides: Partial<Parameters<typeof isCurrentSecretRequest>[0]> = {}) => ({
  mounted: true,
  expectedGeneration: 3,
  currentGeneration: 3,
  expectedConnectionId: 'connection-a',
  selectedConnectionId: 'connection-a',
  ...overrides,
});

test('accepts a mounted secret request for the unchanged selected connection', () => {
  assert.equal(isCurrentSecretRequest(currentRequest()), true);
});

test('rejects a secret request after component unmount', () => {
  assert.equal(isCurrentSecretRequest(currentRequest({ mounted: false })), false);
});

test('rejects a secret request after its generation is invalidated', () => {
  assert.equal(isCurrentSecretRequest(currentRequest({ currentGeneration: 4 })), false);
});

test('rejects a secret request after switching the selected connection', () => {
  assert.equal(isCurrentSecretRequest(currentRequest({ selectedConnectionId: 'connection-b' })), false);
});

test('rejects a secret request after clearing the selected connection', () => {
  assert.equal(isCurrentSecretRequest(currentRequest({ selectedConnectionId: null })), false);
});

test('verification history distinguishes an empty result from unavailable audit storage', () => {
  assert.deepEqual(verificationHistoryPresentation('AVAILABLE', null, 0), {
    kind: 'empty',
    title: '暂无验证历史',
    description: '当前连接还没有可复用的只读验证结论',
  });
  assert.deepEqual(
    verificationHistoryPresentation(
      'NOT_CONFIGURED', 'VERIFICATION_AUDIT_HMAC_NOT_CONFIGURED', 0,
    ),
    {
      kind: 'warning',
      title: '验证审计未配置',
      description: '实时只读验证仍可使用，但结论暂时无法跨重启恢复',
    },
  );
  assert.deepEqual(
    verificationHistoryPresentation(
      'STORAGE_UNAVAILABLE', 'VERIFICATION_AUDIT_STORAGE_UNAVAILABLE', 0,
    ),
    {
      kind: 'warning',
      title: '验证历史暂不可用',
      description: '实时只读验证不受影响，请稍后重试历史查询',
    },
  );
});

test('summarizes ready, metadata-only, and issue records for the product overview', () => {
  const summarizeConnections = (connectionView as unknown as {
    summarizeConnections?: (records: InfrastructureConnectionVO[]) => unknown;
  }).summarizeConnections;
  assert.equal(typeof summarizeConnections, 'function');
  const records = [
    connection({ instanceName: 'qa-a', parseStatus: 'SUCCESS' }),
    connection({ instanceName: 'qa-a', parseStatus: 'METADATA_ONLY' }),
    connection({ instanceName: 'uat-a', parseStatus: 'ERROR' }),
    connection({ instanceName: 'uat-b', parseStatus: 'UNKNOWN' }),
  ];

  assert.deepEqual(summarizeConnections?.(records), {
    total: 4,
    sources: 3,
    ready: 1,
    metadataOnly: 1,
    issues: 2,
  });
});

test('keeps stale source-refresh snapshots out of the configuration issue alert', () => {
  const summarizeConnections = (connectionView as unknown as {
    summarizeConnections?: (records: InfrastructureConnectionVO[]) => {
      issues: number;
    };
  }).summarizeConnections;
  const staleSourceFailure = connection({
    parseStatus: 'ERROR',
    stale: true,
    reasonCode: 'SOURCE_REFRESH_FAILED',
  });
  const realConfigurationIssue = connection({
    parseStatus: 'ERROR',
    stale: false,
    reasonCode: 'REQUIRED_FIELDS_MISSING',
  });

  assert.equal(
    summarizeConnections?.([staleSourceFailure, realConfigurationIssue]).issues,
    1,
  );
});

test('source health warning omits zero-value unavailable source noise', () => {
  const sourceHealthWarningMessage = (connectionView as unknown as {
    sourceHealthWarningMessage?: (
      unavailableSourceCount: number,
      issueCount: number,
      warning: string | null,
    ) => string;
  }).sourceHealthWarningMessage;
  assert.equal(typeof sourceHealthWarningMessage, 'function');
  assert.equal(
    sourceHealthWarningMessage?.(0, 25, '部分连接配置需要处理'),
    '25 条连接需要处理 · 部分连接配置需要处理',
  );
  assert.equal(
    sourceHealthWarningMessage?.(1, 2, null),
    '1 个来源不可用 · 2 条连接需要处理',
  );
});

test('shows the source-health banner only when a configured source is unavailable', () => {
  const shouldShowSourceHealthBanner = (connectionView as unknown as {
    shouldShowSourceHealthBanner?: (
      availableSourceCount: number,
      configuredSourceCount: number,
    ) => boolean;
  }).shouldShowSourceHealthBanner;

  assert.equal(typeof shouldShowSourceHealthBanner, 'function');
  assert.equal(shouldShowSourceHealthBanner?.(5, 5), false);
  assert.equal(shouldShowSourceHealthBanner?.(4, 5), true);
});

test('filters the connection list by product-facing status mode', () => {
  const filterConnectionsByMode = (connectionView as unknown as {
    filterConnectionsByMode?: (
      records: InfrastructureConnectionVO[], mode: string,
    ) => InfrastructureConnectionVO[];
  }).filterConnectionsByMode;
  assert.equal(typeof filterConnectionsByMode, 'function');
  const ready = connection({ connectionId: 'ready', parseStatus: 'SUCCESS' });
  const metadata = connection({ connectionId: 'metadata', parseStatus: 'METADATA_ONLY' });
  const issue = connection({ connectionId: 'issue', parseStatus: 'ERROR' });

  assert.deepEqual(filterConnectionsByMode?.([ready, metadata, issue], 'ready'), [ready]);
  assert.deepEqual(filterConnectionsByMode?.([ready, metadata, issue], 'attention'), [issue]);
  assert.deepEqual(filterConnectionsByMode?.([ready, metadata, issue], 'all'), [ready, metadata, issue]);
});

test('provides readable product, category, status, and detail labels', () => {
  const labels = connectionView as unknown as {
    connectionProductLabel?: (value: string) => string;
    connectionCategoryLabel?: (value: string) => string;
    connectionStatusLabel?: (value: string) => string;
    connectionSecretStateLabel?: (value: string, parseStatus?: string) => string;
    connectionRecordStatusLabel?: (record: InfrastructureConnectionVO) => string;
    connectionDetailLabel?: (value: string) => string;
    connectionStatusDescription?: (record: InfrastructureConnectionVO) => string;
  };

  assert.equal(labels.connectionProductLabel?.('RABBITMQ'), 'RabbitMQ');
  assert.equal(labels.connectionCategoryLabel?.('DATA_PIPELINE'), '数据管道');
  assert.equal(labels.connectionStatusLabel?.('METADATA_ONLY'), '仅元数据');
  assert.equal(labels.connectionStatusLabel?.('ERROR'), '配置需处理');
  assert.equal(labels.connectionStatusLabel?.('SUCCESS'), '解析完成');
  assert.equal(
    labels.connectionRecordStatusLabel?.(connection({
      parseStatus: 'ERROR',
      stale: true,
      reasonCode: 'SOURCE_REFRESH_FAILED',
    })),
    '来源旧快照',
  );
  assert.equal(
    labels.connectionRecordStatusLabel?.(connection({
      parseStatus: 'ERROR',
      stale: false,
      reasonCode: 'REQUIRED_FIELDS_MISSING',
    })),
    '配置需处理',
  );
  assert.equal(labels.connectionSecretStateLabel?.('AVAILABLE'), '凭据可用');
  assert.equal(labels.connectionSecretStateLabel?.('UNSUPPORTED'), '不开放凭据');
  assert.equal(labels.connectionSecretStateLabel?.('UNSUPPORTED', 'ERROR'), '凭据不可用');
  assert.equal(labels.connectionDetailLabel?.('credentialMode'), '凭据模式');
  assert.equal(labels.connectionDetailLabel?.('endpointHost'), '端点主机');
  assert.equal(labels.connectionDetailLabel?.('port'), '端口');
  assert.equal(labels.connectionDetailLabel?.('proxyPort'), '代理端口');
  assert.equal(labels.connectionDetailLabel?.('attuPort'), 'Attu 端口');
  assert.equal(labels.connectionDetailLabel?.('collectionName'), 'Collection');
  assert.equal(labels.connectionDetailLabel?.('partitionName'), 'Partition');
  assert.equal(labels.connectionDetailLabel?.('rwUser'), '读写账号');
  assert.equal(labels.connectionDetailLabel?.('bucket'), 'Bucket');
  assert.equal(labels.connectionDetailLabel?.('integrationType'), '集成类型');
  assert.equal(
    labels.connectionStatusDescription?.(connection({
      parseStatus: 'METADATA_ONLY',
      warning: '已识别，平台未开放凭据解析',
    })),
    '已识别，平台未开放凭据解析',
  );
  assert.equal(
    labels.connectionStatusDescription?.(connection({
      parseStatus: 'ERROR',
      warning: null,
    })),
    '配置已发现，但关键连接字段无法安全解析',
  );
});

test('keeps status descriptions safe when backend warnings are absent', () => {
  const statusDescription = (connectionView as unknown as {
    connectionStatusDescription?: (record: InfrastructureConnectionVO) => string;
  }).connectionStatusDescription;

  assert.equal(
    statusDescription?.(connection({ parseStatus: 'SUCCESS', warning: null })),
    '配置已安全解析，可查看脱敏连接信息',
  );
  assert.equal(
    statusDescription?.(connection({ parseStatus: 'UNKNOWN', warning: null })),
    '配置已发现，产品类型尚未识别',
  );
});

test('gives product-specific but secret-free guidance for unresolved required fields', () => {
  const resolutionGuidance = (connectionView as unknown as {
    connectionResolutionGuidance?: (record: InfrastructureConnectionVO) => string;
  }).connectionResolutionGuidance;
  const resolutionSummary = (connectionView as unknown as {
    connectionResolutionSummary?: (record: InfrastructureConnectionVO) => string;
  }).connectionResolutionSummary;

  assert.equal(
    resolutionSummary?.(connection({
      productType: 'OSS',
      parseStatus: 'ERROR',
      reasonCode: 'REQUIRED_FIELDS_MISSING',
      warning: null,
    })),
    '缺少 OSS endpoint、Bucket 或访问标识',
  );

  assert.equal(
    resolutionGuidance?.(connection({
      productType: 'OSS',
      parseStatus: 'ERROR',
      reasonCode: 'REQUIRED_FIELDS_MISSING',
      warning: null,
    })),
    '缺少 OSS endpoint、Bucket 或访问标识；页面不会展示配置正文、账号或密钥，请补齐受支持字段后刷新来源',
  );
  assert.equal(
    resolutionGuidance?.(connection({
      productType: 'RABBITMQ',
      parseStatus: 'ERROR',
      reasonCode: 'REQUIRED_FIELDS_MISSING',
      warning: null,
    })),
    '缺少 RabbitMQ host 或 addresses；页面不会展示配置正文、账号或密钥，请补齐受支持字段后刷新来源',
  );
  assert.equal(
    resolutionGuidance?.(connection({
      productType: 'KAFKA',
      parseStatus: 'ERROR',
      reasonCode: 'REQUIRED_FIELDS_MISSING',
      healthReasonText: '连接配置缺少必要字段，请检查来源配置结构',
      warning: null,
    })),
    '连接配置缺少必要字段，请检查来源配置结构',
  );
});

test('uses actionable parser diagnostics in rows and credential status', () => {
  const resolutionSummary = (connectionView as unknown as {
    connectionResolutionSummary?: (record: InfrastructureConnectionVO) => string;
  }).connectionResolutionSummary;
  const resolutionGuidance = (connectionView as unknown as {
    connectionResolutionGuidance?: (record: InfrastructureConnectionVO) => string;
  }).connectionResolutionGuidance;

  const oracle = connection({
    productType: 'ORACLE',
    parseStatus: 'ERROR',
    secretState: 'MISSING',
    reasonCode: 'ORACLE_SERVICE_NAME_EMPTY',
    healthReasonText: 'Oracle 已有主机和账号，但缺少 Service Name 或 SID',
    warning: null,
  });
  const retired = connection({
    productType: 'ROCKETMQ',
    parseStatus: 'ERROR',
    secretState: 'MISSING',
    reasonCode: 'SOURCE_RETIRED_OR_UNAVAILABLE',
    healthReasonText: '来源已下架或登记为不可用；保留安全坐标，不要求补账号',
    warning: null,
  });

  assert.equal(
    resolutionSummary?.(oracle),
    'Oracle 已有主机和账号，但缺少 Service Name 或 SID',
  );
  assert.equal(
    resolutionGuidance?.(retired),
    '来源已下架或登记为不可用；保留安全坐标，不要求补账号',
  );
  assert.deepEqual(
    connectionCredentialPresentation(oracle),
    {
      status: 'UNRESOLVED',
      label: '来源未解析',
      description: 'Oracle 已有主机和账号，但缺少 Service Name 或 SID',
    },
  );
});

test('classifies all-blank environment placeholders without asking for credentials', () => {
  const placeholder = connection({
    parseStatus: 'METADATA_ONLY',
    accessMode: 'METADATA_ONLY',
    secretState: 'UNSUPPORTED',
    reasonCode: 'ENVIRONMENT_NOT_CONFIGURED',
    healthReasonText: '该环境可能未采购、已停用或尚未初始化，请环境维护人确认',
    allowedRevealFields: [],
    allowedCopyFormats: [],
  });
  const labels = connectionView as unknown as {
    connectionRecordStatusLabel: (record: InfrastructureConnectionVO) => string;
    connectionResolutionSummary: (record: InfrastructureConnectionVO) => string;
  };

  assert.equal(labels.connectionRecordStatusLabel(placeholder), '环境未配置');
  assert.equal(
    labels.connectionResolutionSummary(placeholder),
    '该环境可能未采购、已停用或尚未初始化，请环境维护人确认',
  );
  assert.deepEqual(connectionCredentialPresentation(placeholder), {
    status: 'METADATA_ONLY',
    label: '环境未配置',
    description: '没有可用连接值，不需要补账号；请先确认该环境是否启用此中间件',
  });
  assert.equal(connectionPrincipalSummary(placeholder), '不适用');
  assert.equal(
    connectionPrincipalSummary(connection({ principalSummary: null })),
    '未提供账号',
  );
  assert.equal(
    connectionPrincipalSummary(connection({ principalSummary: 'service-user' })),
    'service-user',
  );
  assert.deepEqual(connectionVerificationPresentation(placeholder), {
    label: '环境未配置',
    description: '该环境可能未采购、已停用或尚未初始化，请环境维护人确认',
    color: 'default',
  });
  assert.equal(summarizeConnectionWorkbench([placeholder]).parseFailed, 0);
  assert.deepEqual(filterConnectionsByWorkbenchMode([placeholder], 'metadata'), [placeholder]);
  assert.deepEqual(filterConnectionsByWorkbenchMode([placeholder], 'parseFailed'), []);
});

test('explains why credentials are visible, hidden, unavailable, or blocked', () => {
  assert.deepEqual(
    connectionCredentialPresentation(connection({
      allowedRevealFields: ['password'],
      allowedCopyFormats: ['USERNAME_PASSWORD'],
      allowedActions: ['REVEAL_SECRET', 'COPY_CONNECTION'],
    })),
    { status: 'ACTIONABLE', label: '可显示/复制', description: '默认脱敏，点击后短时显示并记录审计' },
  );
  assert.deepEqual(
    connectionCredentialPresentation(connection({
      secretState: 'UNSUPPORTED', accessMode: 'METADATA_ONLY',
      reasonCode: 'CREDENTIAL_CAPABILITY_NOT_AVAILABLE',
    })),
    { status: 'METADATA_ONLY', label: '仅元数据', description: '来源未授予凭据能力，可继续查询安全元数据' },
  );
  assert.deepEqual(
    connectionCredentialPresentation(connection({
      environment: 'prd', accessMode: 'RESTRICTED', secretState: 'AVAILABLE',
      reasonCode: 'PRODUCTION_SECRET_BLOCKED',
    })),
    { status: 'POLICY_BLOCKED', label: '策略禁止', description: '已检测到写权限：生产写凭据永不展示、复制或导出' },
  );
  assert.deepEqual(
    connectionCredentialPresentation(connection({
      stale: true, reasonCode: 'SOURCE_REFRESH_FAILED',
    })),
    { status: 'STALE', label: '快照已过期', description: '刷新来源后才能显示、复制或导出凭据' },
  );
  assert.deepEqual(
    connectionCredentialPresentation(connection({
      parseStatus: 'ERROR', secretState: 'MISSING', reasonCode: 'REQUIRED_FIELDS_MISSING',
      healthReasonText: '连接配置缺少必要字段，请检查来源配置结构',
    })),
    { status: 'UNRESOLVED', label: '来源未解析', description: '连接配置缺少必要字段，请检查来源配置结构' },
  );
  assert.deepEqual(
    connectionCredentialPresentation(connection({
      productType: 'OSS', parseStatus: 'ERROR', secretState: 'MISSING',
      reasonCode: 'REQUIRED_FIELDS_MISSING',
    })),
    { status: 'UNRESOLVED', label: '来源未解析', description: '缺少 OSS endpoint、Bucket 或访问标识' },
  );
});

test('explains why a record cannot enter automatic read-only verification', () => {
  assert.deepEqual(connectionVerificationPresentation(connection({
    parseStatus: 'SUCCESS',
    stale: true,
    allowedActions: ['VERIFY_CONNECTION'],
  })), {
    label: '等待新快照',
    description: '当前记录来自旧快照，刷新来源后才能执行只读验证',
    color: 'warning',
  });
  assert.deepEqual(connectionVerificationPresentation(connection({
    parseStatus: 'ERROR',
    reasonCode: 'OSS_ENDPOINT_EMPTY',
    healthReasonText: 'OSS 配置缺少 endpoint；已有 AccessKey 也不能据此推断存储地址',
    allowedActions: [],
  })), {
    label: '配置待处理',
    description: 'OSS 配置缺少 endpoint；已有 AccessKey 也不能据此推断存储地址',
    color: 'warning',
  });
  assert.deepEqual(connectionVerificationPresentation(connection({
    parseStatus: 'SUCCESS',
    reasonCode: 'VERIFICATION_NOT_APPLICABLE',
    healthReasonText: '该类型不执行自动验证，避免产生外部写入、消息或未知权限操作',
    allowedActions: [],
  })), {
    label: '暂不支持验证',
    description: '该类型不执行自动验证，避免产生外部写入、消息或未知权限操作',
    color: 'default',
  });
  assert.equal(connectionVerificationPresentation(connection({
    parseStatus: 'SUCCESS',
    allowedActions: ['VERIFY_CONNECTION'],
  })), null);
});

test('calculates table body height while reserving the pagination footer and page padding', () => {
  const calculateHeight = (connectionView as unknown as {
    calculateConnectionTableScrollHeight?: (pageBottom: number, bodyTop: number) => number;
  }).calculateConnectionTableScrollHeight;

  assert.equal(typeof calculateHeight, 'function');
  assert.equal(calculateHeight?.(900, 722), 120);
  assert.equal(calculateHeight?.(900, 450), 382);
  assert.equal(calculateHeight?.(700, 650), 120);
});

// W3-Task13：服务端分页/排序上线后，客户端 paginateConnections/sortConnections 及配套
// 排序 helper 退役（不再导出）——分页由 useServerPagination + 独立 Pagination 承担，
// 排序下推服务端 sortBy/sortOrder，前端不再持有全量排序实现。
test('client-side pagination and sorting helpers are retired', () => {
  assert.equal('paginateConnections' in connectionView, false);
  assert.equal('sortConnections' in connectionView, false);
  assert.equal('compareConnectionField' in connectionView, false);
  assert.equal('connectionSortFieldLabel' in connectionView, false);
});

test('summarizes the developer workbench states from backend-owned capabilities', () => {
  const records = [
    connection({
      connectionId: 'rw', parseStatus: 'SUCCESS', accessMode: 'READ_WRITE',
      connectivityStatus: 'NOT_VERIFIED',
      allowedActions: ['VERIFY_CONNECTION', 'COPY_CONNECTION'],
      allowedCopyFormats: ['CLIENT_PROPERTIES', 'SECRET_KEY'],
    }),
    connection({
      connectionId: 'prod-ro', environment: 'prd', parseStatus: 'SUCCESS',
      accessMode: 'READ_ONLY', connectivityStatus: 'REACHABLE',
      allowedActions: ['EXPORT_CREDENTIALS'],
      allowedExportFormats: ['SPRING_BOOT_2_3_PROPERTIES'],
    }),
    connection({
      connectionId: 'metadata', parseStatus: 'METADATA_ONLY',
      accessMode: 'METADATA_ONLY', connectivityStatus: 'NOT_VERIFIED',
    }),
    connection({
      connectionId: 'restricted', parseStatus: 'ERROR', accessMode: 'RESTRICTED',
      connectivityStatus: 'POLICY_BLOCKED',
    }),
    connection({
      connectionId: 'policy', parseStatus: 'SUCCESS', accessMode: 'RESTRICTED',
      connectivityStatus: 'POLICY_BLOCKED', reasonCode: 'PRODUCTION_SECRET_BLOCKED',
    }),
    connection({
      connectionId: 'offline', parseStatus: 'SUCCESS', accessMode: 'QUERY_ONLY',
      connectivityStatus: 'UNREACHABLE',
    }),
  ];

  assert.deepEqual(summarizeConnectionWorkbench(records), {
    total: 6,
    directlyUsable: 1,
    metadataOnly: 1,
    parseFailed: 1,
    unrecognized: 0,
    policyRestricted: 1,
    readWrite: 1,
    approvedProductionReadOnly: 1,
    unreachable: 1,
    notVerified: 1,
    stale: 0,
  });
});

test('summarizeConnectionWorkbench counts stale records from source refresh failure', () => {
  const records = [
    connection({ stale: true, parseStatus: 'ERROR' }),     // 同时 stale + ERROR：parseFailed=0, stale=1
    connection({ stale: true, parseStatus: 'SUCCESS' }),    // 仅 stale：stale=1
    connection({ stale: false, parseStatus: 'SUCCESS' }),   // 正常
    connection({ stale: false, parseStatus: 'SUCCESS' }),   // 正常
  ];
  const summary = summarizeConnectionWorkbench(records);
  assert.equal(summary.stale, 2);
  assert.equal(summary.parseFailed, 0);
  assert.equal(summary.total, 4);
});

test('separates completed verification outcomes from pending connections', () => {
  const summarizeVerification = (connectionView as unknown as {
    summarizeConnectionVerification?: (records: InfrastructureConnectionVO[]) => unknown;
  }).summarizeConnectionVerification;

  assert.equal(typeof summarizeVerification, 'function');
  assert.deepEqual(summarizeVerification?.([
    connection({
      connectionId: 'pending', parseStatus: 'SUCCESS',
      connectivityStatus: 'NOT_VERIFIED', allowedActions: ['VERIFY_CONNECTION'],
    }),
    connection({
      connectionId: 'not-applicable', parseStatus: 'SUCCESS',
      connectivityStatus: 'NOT_VERIFIED', reasonCode: 'VERIFICATION_NOT_APPLICABLE',
      allowedActions: [],
    }),
    connection({ connectionId: 'running', connectivityStatus: 'VERIFYING' }),
    connection({ connectionId: 'reachable', connectivityStatus: 'REACHABLE' }),
    connection({ connectionId: 'offline', connectivityStatus: 'UNREACHABLE' }),
    connection({ connectionId: 'auth', connectivityStatus: 'AUTH_FAILED' }),
    connection({ connectionId: 'permission', connectivityStatus: 'PERMISSION_LIMITED' }),
    connection({ connectionId: 'blocked', connectivityStatus: 'POLICY_BLOCKED' }),
    connection({ connectionId: 'unsupported', connectivityStatus: 'UNSUPPORTED' }),
  ]), {
    verified: 6,
    notVerified: 1,
    verifying: 1,
    reachable: 1,
    unreachable: 1,
    authFailed: 1,
    permissionLimited: 1,
    policyBlocked: 1,
    unsupported: 2,
  });
});

test('does not classify a stale source-refresh snapshot as a parser adaptation issue', () => {
  const staleSourceFailure = connection({
    connectionId: 'stale-source-failure',
    parseStatus: 'ERROR',
    accessMode: 'RESTRICTED',
    connectivityStatus: 'NOT_VERIFIED',
    stale: true,
    reasonCode: 'VERIFICATION_EXECUTION_FAILED',
  });
  const realConfigurationIssue = connection({
    connectionId: 'configuration-issue',
    parseStatus: 'ERROR',
    accessMode: 'RESTRICTED',
    connectivityStatus: 'NOT_VERIFIED',
    stale: false,
    reasonCode: 'REQUIRED_FIELDS_MISSING',
  });

  assert.equal(
    summarizeConnectionWorkbench([staleSourceFailure, realConfigurationIssue]).parseFailed,
    1,
  );
  assert.deepEqual(
    filterConnectionsByWorkbenchMode(
      [staleSourceFailure, realConfigurationIssue],
      'parseFailed',
    ),
    [realConfigurationIssue],
  );
});

test('separates parse failures, unrecognized products, and policy restrictions without overlap', () => {
  const parseFailed = connection({
    connectionId: 'parse-failed',
    parseStatus: 'ERROR',
    accessMode: 'RESTRICTED',
    reasonCode: 'REQUIRED_FIELDS_MISSING',
  });
  const unrecognized = connection({
    connectionId: 'unrecognized',
    parseStatus: 'UNKNOWN',
    productType: 'UNKNOWN',
    architectureType: null,
    accessMode: 'RESTRICTED',
    reasonCode: 'UNSUPPORTED_PRODUCT',
  });
  const policyRestricted = connection({
    connectionId: 'policy-restricted',
    parseStatus: 'SUCCESS',
    architectureType: 'DATABASE',
    accessMode: 'RESTRICTED',
    reasonCode: 'PRODUCTION_SECRET_BLOCKED',
  });

  const summary = summarizeConnectionWorkbench([parseFailed, unrecognized, policyRestricted]);
  assert.equal(summary.parseFailed, 1);
  assert.equal(summary.unrecognized, 1);
  assert.equal(summary.policyRestricted, 1);
  assert.deepEqual(
    filterConnectionsByWorkbenchMode(
      [parseFailed, unrecognized, policyRestricted],
      'parseFailed',
    ),
    [parseFailed],
  );
  assert.deepEqual(
    filterConnectionsByWorkbenchMode(
      [parseFailed, unrecognized, policyRestricted],
      'unrecognized',
    ),
    [unrecognized],
  );
  assert.deepEqual(
    filterConnectionsByWorkbenchMode(
      [parseFailed, unrecognized, policyRestricted],
      'policyRestricted',
    ),
    [policyRestricted],
  );
});

test('builds batch Nacos coordinates from exact safe fields and reports exclusions', () => {
  const allowed = connection({
    connectionId: 'allowed',
    nacosServerAddress: 'https://nacos.example.test',
    namespaceId: 'namespace-id',
    namespaceName: 'UAT namespace',
    group: 'public',
    dataId: 'mysql_orders_conn.properties',
    allowedActions: ['COPY_NACOS_COORDINATES'],
    detailFields: { password: 'must-not-leak' },
  });
  const denied = connection({
    connectionId: 'denied',
    nacosServerAddress: 'https://denied.example.test',
    namespaceId: 'denied-namespace',
    allowedActions: [],
    detailFields: { token: 'must-not-leak-either' },
  });

  const result = buildSafeNacosCoordinates([allowed, denied]);
  const parsed = JSON.parse(result.text) as Array<Record<string, unknown>>;

  assert.equal(result.copiedCount, 1);
  assert.equal(result.excludedCount, 1);
  assert.deepEqual(Object.keys(parsed[0]), [
    'nacosServerAddress', 'namespaceId', 'namespaceName', 'group', 'dataId',
  ]);
  assert.equal(parsed[0].nacosServerAddress, 'https://nacos.example.test');
  assert.equal(result.text.includes('must-not-leak'), false);
  assert.equal(result.text.includes('password'), false);
  assert.equal(result.text.includes('token'), false);
  assert.equal(result.text.includes('denied.example.test'), false);
});

test('filters each clickable workbench KPI with the same strict state rules', () => {
  const usable = connection({
    connectionId: 'usable', environment: 'prd', parseStatus: 'SUCCESS',
    accessMode: 'READ_ONLY', connectivityStatus: 'REACHABLE',
    allowedActions: ['EXPORT_CREDENTIALS'],
    allowedExportFormats: ['SPRING_BOOT_2_3_PROPERTIES'],
  });
  const metadata = connection({
    connectionId: 'metadata', accessMode: 'METADATA_ONLY',
    connectivityStatus: 'NOT_VERIFIED',
  });
  const parseFailed = connection({
    connectionId: 'parse-failed', parseStatus: 'ERROR', accessMode: 'RESTRICTED',
    connectivityStatus: 'POLICY_BLOCKED',
  });
  const unrecognized = connection({
    connectionId: 'unrecognized', parseStatus: 'UNKNOWN', architectureType: null,
    accessMode: 'RESTRICTED', connectivityStatus: 'UNSUPPORTED',
  });
  const policyRestricted = connection({
    connectionId: 'policy-restricted', parseStatus: 'SUCCESS',
    accessMode: 'RESTRICTED', connectivityStatus: 'POLICY_BLOCKED',
  });
  const readWrite = connection({
    connectionId: 'rw', parseStatus: 'SUCCESS', accessMode: 'READ_WRITE',
    connectivityStatus: 'NOT_VERIFIED',
    allowedActions: ['VERIFY_CONNECTION', 'COPY_CONNECTION'],
    allowedCopyFormats: ['CLIENT_PROPERTIES'],
  });
  const unreachable = connection({
    connectionId: 'offline', accessMode: 'QUERY_ONLY', connectivityStatus: 'UNREACHABLE',
  });
  const records = [
    usable, metadata, parseFailed, unrecognized, policyRestricted, readWrite, unreachable,
  ];

  assert.deepEqual(filterConnectionsByWorkbenchMode(records, 'usable'), [readWrite]);
  assert.deepEqual(filterConnectionsByWorkbenchMode(records, 'metadata'), [metadata]);
  assert.deepEqual(filterConnectionsByWorkbenchMode(records, 'parseFailed'), [parseFailed]);
  assert.deepEqual(filterConnectionsByWorkbenchMode(records, 'unrecognized'), [unrecognized]);
  assert.deepEqual(filterConnectionsByWorkbenchMode(records, 'policyRestricted'), [policyRestricted]);
  assert.deepEqual(filterConnectionsByWorkbenchMode(records, 'readWrite'), [readWrite]);
  assert.deepEqual(filterConnectionsByWorkbenchMode(records, 'prodReadOnly'), [usable]);
  assert.deepEqual(filterConnectionsByWorkbenchMode(records, 'unreachable'), [unreachable]);
  assert.deepEqual(filterConnectionsByWorkbenchMode(records, 'notVerified'), [readWrite]);
  assert.deepEqual(filterConnectionsByWorkbenchMode(records, 'all'), records);
});

test('prefers a complete client configuration over copying a raw RocketMQ secret', () => {
  const rocketMq = connection({
    productType: 'ROCKETMQ',
    parseStatus: 'SUCCESS',
    accessMode: 'READ_WRITE',
    connectivityStatus: 'NOT_VERIFIED',
    allowedActions: ['COPY_CONNECTION'],
    allowedCopyFormats: ['SECRET_KEY', 'CLIENT_PROPERTIES'],
  });

  assert.equal(preferredConnectionCopyFormat(rocketMq), 'CLIENT_PROPERTIES');
  assert.equal(preferredConnectionCopyFormat(connection({
    stale: true,
    allowedActions: ['COPY_CONNECTION'],
    allowedCopyFormats: ['CLIENT_PROPERTIES'],
  })), null);
});

test('production direct use additionally requires a proven observe-only permission proof', () => {
  const base: Partial<InfrastructureConnectionVO> = {
    connectionId: 'prod-proof', environment: 'prd', parseStatus: 'SUCCESS',
    accessMode: 'READ_ONLY', connectivityStatus: 'REACHABLE',
    allowedActions: ['COPY_CONNECTION'],
    allowedCopyFormats: ['READ_ONLY_PROPERTIES'],
  };

  assert.equal(connectionView.isDirectlyUsableConnection(connection({
    ...base, permissionProofStatus: 'PROVEN_OBSERVE_ONLY',
  })), true);
  assert.equal(connectionView.isDirectlyUsableConnection(connection({
    ...base, permissionProofStatus: 'UNPROVEN',
  })), false);
  assert.equal(connectionView.isDirectlyUsableConnection(connection({
    ...base, permissionProofStatus: null,
  })), false);
  assert.equal(connectionView.isDirectlyUsableConnection(connection({
    ...base, permissionProofStatus: 'UNVERIFIABLE',
  })), false);
  // 测试环境不要求生产观察证明，仍按解析/连通/能力事实判定
  assert.equal(connectionView.isDirectlyUsableConnection(connection({
    ...base, environment: 'uat', permissionProofStatus: null,
  })), true);
});

test('an empty table separates "no snapshot yet" from "you filtered everything out"', () => {
  // Both used to render the same bare "没有找到匹配的连接", but the next step is opposite:
  // one needs a source refresh, the other needs the filters relaxed.
  const noSnapshot = connectionEmptyState({
    snapshotVersion: '',
    keyword: '',
    activeFilterCount: 0,
  });
  assert.equal(noSnapshot.title, '尚未生成连接快照');
  assert.match(noSnapshot.description, /刷新来源/);
  assert.equal(noSnapshot.canReset, false);

  const emptySnapshot = connectionEmptyState({
    snapshotVersion: 'v-1',
    keyword: '',
    activeFilterCount: 0,
  });
  assert.equal(emptySnapshot.title, '当前快照没有发现任何连接');
  assert.match(emptySnapshot.description, /来源/);
  assert.equal(emptySnapshot.canReset, false);
});

test('connectionEmptyState yields the floor to the error slot when list load failed', () => {
  // When the list request fails, the page shows an error Alert with a retry button; the empty
  // state must not also claim "尚未生成连接快照" — two competing narratives on one screen.
  const state = connectionEmptyState({
    snapshotVersion: '', keyword: '', activeFilterCount: 0, listLoadFailed: true,
  });
  assert.equal(state.canReset, false);
  assert.match(state.title, /未加载/);
  // The guidance must name the button that actually exists in the error Alert (「重新加载」),
  // not a 「重试」 button the page never renders.
  assert.match(state.description, /重新加载/);
  assert.doesNotMatch(state.title, /尚未生成连接快照/);
});

test('connectionEmptyState still yields the floor when a snapshot exists but reload failed', () => {
  const state = connectionEmptyState({
    snapshotVersion: 'v-x', keyword: '', activeFilterCount: 0, listLoadFailed: true,
  });
  assert.equal(state.canReset, false);
  assert.match(state.description, /重新加载/);
});

test('an over-filtered table names the conditions that hid the rows', () => {
  // Ten KPI counters all drop to 0 when a keyword excludes everything, so the user cannot
  // tell an empty snapshot from their own filter unless the empty state spells it out.
  const filtered = connectionEmptyState({
    snapshotVersion: 'v-1',
    keyword: 'zzz',
    activeFilterCount: 2,
  });
  assert.equal(filtered.title, '当前筛选条件下没有连接');
  assert.match(filtered.description, /关键词“zzz”/);
  assert.match(filtered.description, /2 个条件/);
  assert.equal(filtered.canReset, true);
});

test('an expired snapshot never keeps advertising a validity window', () => {
  // Observed in the browser: the header read “数据有效至 2026/08/01 13:38:37” next to a
  // “快照已过期” tag at 13:47, so the only way to tell which half was true was to check a
  // clock elsewhere on the screen.
  const expired = connectionView.connectionSnapshotFreshnessText({
    lastRefreshText: '2026/08/01 12:10:30',
    expiresText: '2026/08/01 13:38:37',
    snapshotExpired: true,
  });
  assert.match(expired, /已于 2026\/08\/01 13:38:37 过期/);
  assert.doesNotMatch(expired, /有效至/);
  assert.match(expired, /刷新来源/);
  assert.match(expired, /最近成功刷新 2026\/08\/01 12:10:30/);

  const valid = connectionView.connectionSnapshotFreshnessText({
    lastRefreshText: '2026/08/01 12:10:30',
    expiresText: '2026/08/01 13:38:37',
    snapshotExpired: false,
  });
  assert.match(valid, /数据有效至 2026\/08\/01 13:38:37/);
  assert.doesNotMatch(valid, /过期/);
});

test('a snapshot with no usable timestamps says so instead of printing a dash', () => {
  // formatDateTime yields “-” before the first successful refresh, and “最近成功刷新 -”
  // reads as a rendering bug rather than “nothing has been fetched yet”.
  assert.equal(
    connectionView.connectionSnapshotFreshnessText({
      lastRefreshText: '-',
      expiresText: '-',
      snapshotExpired: false,
    }),
    '尚无成功刷新记录',
  );
  const expiredWithoutWindow = connectionView.connectionSnapshotFreshnessText({
    lastRefreshText: '',
    expiresText: '',
    snapshotExpired: true,
  });
  assert.match(expiredWithoutWindow, /尚无成功刷新记录/);
  assert.match(expiredWithoutWindow, /快照已过期/);
  assert.doesNotMatch(expiredWithoutWindow, /已于 {2}过期/);
});

test('the over-filtered empty state names filters instead of double-counting the keyword', () => {
  // Browser check against 483 rows: typing one keyword rendered
  // “已生效：关键词“zzz-no-such-connection-xyz”、1 个条件。” because keyword lives in the
  // same query object the count came from, so the dead-end screen sent the user hunting
  // for a second filter that was never there.
  assert.deepEqual(connectionView.activeConnectionFilterLabels({ keyword: 'zzz' }), []);
  assert.deepEqual(
    connectionView.activeConnectionFilterLabels({
      keyword: 'zzz',
      environments: ['QA'],
      parseStatuses: [],
      accessModes: ['READ_ONLY'],
    }),
    ['环境', '访问模式'],
  );

  const wideOpen = connectionView.connectionOverviewScope({});
  assert.deepEqual(wideOpen, {
    scoped: false, label: '全部快照', hint: '当前概览统计整个连接快照',
  });

  const scopedByFilter = connectionView.connectionOverviewScope(
    { environments: ['QA'], productTypes: ['NACOS'] },
  );
  assert.equal(scopedByFilter.scoped, true);
  assert.match(scopedByFilter.label, /环境/);
  assert.match(scopedByFilter.label, /产品/);
  assert.match(scopedByFilter.hint, /环境/);

  // 产品/业务一句话结论：可复用率 + 待验证≠不可达（finding #16/#17）
  const empty = connectionView.connectionOverviewConclusion({
    total: 0, directlyUsable: 0, notVerified: 0, unreachable: 0,
  });
  assert.match(empty, /尚未生成连接/);

  const healthy = connectionView.connectionOverviewConclusion({
    total: 100, directlyUsable: 80, notVerified: 10, unreachable: 2,
  });
  assert.match(healthy, /共 100 条连接/);
  assert.match(healthy, /可直接复用 80 条（80%）/);
  assert.match(healthy, /待验证 10 条（待验证≠不可达）/);
  assert.match(healthy, /已确认不可达 2 条/);

  const allUsable = connectionView.connectionOverviewConclusion({
    total: 50, directlyUsable: 50, notVerified: 0, unreachable: 0,
  });
  assert.match(allUsable, /可直接复用 50 条（100%）/);
  assert.doesNotMatch(allUsable, /待验证/);

  // 数据驱动：解析失败 + 仅元数据 是两类「需要管」的状态——占比 4% 起开始点名
  const withIssues = connectionView.connectionOverviewConclusion({
    total: 288, directlyUsable: 137, notVerified: 262, unreachable: 0,
    parseFailed: 10, metadataOnly: 110,
  });
  assert.match(withIssues, /解析失败 10 条/);
  assert.match(withIssues, /仅元数据 110 条/);
  // 解析/元数据都为 0 时不点名
  const noIssues = connectionView.connectionOverviewConclusion({
    total: 50, directlyUsable: 50, notVerified: 0, unreachable: 0,
    parseFailed: 0, metadataOnly: 0,
  });
  // 空载摘要不应带「解析失败」/「仅元数据」/「来源刷新失败」三类待办
  assert.equal(noIssues.includes('解析失败'), false);
  assert.equal(noIssues.includes('仅元数据'), false);
  assert.equal(noIssues.includes('来源刷新失败'), false);
  // 来源刷新失败（stale）是另一类问题——本次扫描失败、用上次结果，必须单独点名避免被埋没
  const withStale = connectionView.connectionOverviewConclusion({
    total: 288, directlyUsable: 137, notVerified: 262, unreachable: 0,
    parseFailed: 0, metadataOnly: 63, stale: 10,
  });
  assert.match(withStale, /来源刷新失败 10 条/);
  assert.doesNotMatch(withStale, /解析失败/);
  // 仅元数据 63 仍会出现在摘要里（同时有 stale）— 不在这里反向断言

  const keywordOnly = connectionEmptyState({
    snapshotVersion: 'v-1',
    keyword: 'zzz',
    activeFilterCount: 0,
    activeFilterLabels: [],
  });
  assert.match(keywordOnly.description, /关键词“zzz”/);
  assert.doesNotMatch(keywordOnly.description, /个条件/);

  // Naming the fields tells the user which one to relax; a bare count does not.
  const named = connectionEmptyState({
    snapshotVersion: 'v-1',
    keyword: '',
    activeFilterCount: 2,
    activeFilterLabels: ['环境', '解析状态'],
  });
  assert.match(named.description, /条件 环境 \+ 解析状态/);
  assert.doesNotMatch(named.description, /2 个条件/);
});

test('the sticky identity column names the config instead of the shared nacos instance', () => {
  // 当前快照实测 483 条连接只有 17 个不同的 displayName，其中 5 个覆盖 459 条：
  // 一屏 20 行的“连接名称”完全相同，主标识必须自带区分度。
  const rows = [
    connection({ dataId: 'mysql_innodealing_conn.properties', displayName: 'prd-config-nacos' }),
    connection({ dataId: 'redis_price_conn.properties', displayName: 'prd-config-nacos' }),
  ];
  const resolve = connectionView.connectionRowIdentityResolver(rows);

  assert.deepEqual(rows.map((row) => resolve(row).primary), [
    'mysql_innodealing_conn',
    'redis_price_conn',
  ]);
});

test('the coordinate line only appears on rows that share a name on this page', () => {
  // 次行的内容与右侧“Nacos 实例”“Namespace”两列逐字重复，宽视口下同一个值
  // 会同时出现在三处；只有本页真的存在同名兄弟时，它才是信息而不是噪声。
  const distinctPage = [
    connection({ dataId: 'mysql_intl_conn.properties', instanceName: 'dev-qa-config-nacos' }),
    connection({ dataId: 'redis_intl_conn.properties', instanceName: 'dev-qa-config-nacos' }),
  ];
  const resolveDistinct = connectionView.connectionRowIdentityResolver(distinctPage);
  assert.deepEqual(distinctPage.map((row) => resolveDistinct(row).secondary), ['', '']);

  // 实测：mysql_onshore_conn 在当前快照里出现 6 次，其中两次共用同一个实例、
  // 只靠 namespace 区分；另两次共用同一个 namespace、只靠实例区分。
  const collidingPage = [
    connection({
      dataId: 'mysql_onshore_conn.properties',
      instanceName: 'dev-qa-config-nacos',
      namespaceName: 'intl-qa',
    }),
    connection({
      dataId: 'mysql_onshore_conn.properties',
      instanceName: 'dev-qa-config-nacos',
      namespaceName: 'qa',
    }),
    connection({
      dataId: 'mysql_onshore_conn.properties',
      instanceName: 'qa2-config-nacos',
      namespaceName: 'qa',
    }),
    connection({ dataId: 'redis_intl_conn.properties', instanceName: 'dev-qa-config-nacos' }),
  ];
  const resolveColliding = connectionView.connectionRowIdentityResolver(collidingPage);
  const resolved = collidingPage.map((row) => resolveColliding(row));

  assert.deepEqual(resolved.map((row) => row.secondary), [
    'dev-qa-config-nacos / intl-qa',
    'dev-qa-config-nacos / qa',
    'qa2-config-nacos / qa',
    '',
  ]);
  assert.equal(new Set(resolved.slice(0, 3).map((row) => row.secondary)).size, 3);
});

test('the identity column never prints the same value on both of its lines', () => {
  const echoed = [
    connection({
      dataId: 'oracle_datasync_conn.properties',
      instanceName: 'oracle_datasync_conn',
      namespaceName: 'oracle_datasync_conn',
      namespace: 'oracle_datasync_conn',
    }),
    connection({
      dataId: 'oracle_datasync_conn.properties',
      instanceName: 'oracle_datasync_conn',
      namespaceName: 'oracle_datasync_conn',
      namespace: 'oracle_datasync_conn',
    }),
  ];
  const resolve = connectionView.connectionRowIdentityResolver(echoed);
  assert.equal(resolve(echoed[0]).primary, 'oracle_datasync_conn');
  assert.equal(resolve(echoed[0]).secondary, '');
});

test('the drawer title falls back through dataId, displayName and a placeholder', () => {
  assert.equal(
    connectionView.connectionPrimaryName(connection({ dataId: 'kafka_conn.yaml' })),
    'kafka_conn',
  );
  assert.equal(
    connectionView.connectionPrimaryName(connection({ dataId: '', displayName: 'prd-nacos' })),
    'prd-nacos',
  );
  assert.equal(
    connectionView.connectionPrimaryName(connection({ dataId: '  ', displayName: '' })),
    '未命名连接',
  );
});

test('the source coordinate degrades cleanly when a side of it is missing', () => {
  const instanceOnly = connectionView.connectionSourceCoordinate({
    instanceName: 'qa2-config-nacos',
  });
  assert.equal(instanceOnly, 'qa2-config-nacos');

  const namespaceOnly = connectionView.connectionSourceCoordinate({ namespace: 'qa' });
  assert.equal(namespaceOnly, 'qa');

  assert.equal(connectionView.connectionSourceCoordinate({}), '');
  assert.equal(
    connectionView.connectionSourceCoordinate({ instanceId: 'mse-4d0af020', namespace: 'qa' }),
    'mse-4d0af020 / qa',
  );
});

test('the namespace cell drops the ID line when it only repeats the name', () => {
  const repeated = connectionView.connectionNamespaceIdentity(connection({
    namespace: 'prd',
    namespaceName: 'prd',
    namespaceId: 'prd',
  }));
  assert.equal(repeated.primary, 'prd');
  assert.equal(repeated.secondary, '');

  const distinct = connectionView.connectionNamespaceIdentity(connection({
    namespaceName: 'QA',
    namespaceId: 'qa-namespace-id',
  }));
  assert.equal(distinct.primary, 'QA');
  assert.equal(distinct.secondary, 'ID: qa-namespace-id');
});

test('snapshotRotationNotice only fires when the version actually changed', () => {
  assert.equal(snapshotRotationNotice('v-20260807-aa', 'v-20260807-aa'), null);
  assert.equal(snapshotRotationNotice('', 'v-20260807-bb'), null);
  const notice = snapshotRotationNotice('v-20260807-aa', 'v-20260807-bb');
  assert.ok(notice);
  assert.match(notice, /快照已更新/);
  assert.match(notice, /验证结果已并入/);
});

test('verification tally keeps failures out of the reachable count', () => {
  const tally = connectionVerificationTally([
    connection({ connectionId: 'reachable', connectivityStatus: 'REACHABLE' }),
    connection({ connectionId: 'offline', connectivityStatus: 'UNREACHABLE' }),
    connection({ connectionId: 'auth', connectivityStatus: 'AUTH_FAILED' }),
    connection({
      connectionId: 'pending', parseStatus: 'SUCCESS',
      connectivityStatus: 'NOT_VERIFIED', allowedActions: ['VERIFY_CONNECTION'],
    }),
    connection({ connectionId: 'permission', connectivityStatus: 'PERMISSION_LIMITED' }),
  ]);
  assert.deepEqual(tally, { reachable: 1, failed: 2, pending: 2 });
});

test('refresh hint attributes the disabled reason in five tiers', () => {
  assert.equal(
    connectionRefreshHint({ sessionExpired: true, socketConnected: true, longJobActive: false, snapshotExpired: false }),
    '门户会话已失效，请回到门户重新进入本控制台',
  );
  assert.equal(
    connectionRefreshHint({ sessionExpired: false, socketConnected: false, longJobActive: false, snapshotExpired: false }),
    '实时通道正在连接，恢复后才能刷新来源',
  );
  assert.equal(
    connectionRefreshHint({ sessionExpired: false, socketConnected: true, longJobActive: true, snapshotExpired: false }),
    '已有基础设施任务正在执行，完成后才能刷新来源',
  );
  assert.equal(
    connectionRefreshHint({ sessionExpired: false, socketConnected: true, longJobActive: false, snapshotExpired: true }),
    '快照已过期，刷新来源生成新快照',
  );
  assert.equal(
    connectionRefreshHint({ sessionExpired: false, socketConnected: true, longJobActive: false, snapshotExpired: false }),
    '重新读取来源并发布新快照',
  );
  // 组合态优先级：会话 > 通道 > 任务，多条件同真时必须报最高优先级的那档
  assert.equal(
    connectionRefreshHint({ sessionExpired: true, socketConnected: false, longJobActive: true, snapshotExpired: true }),
    '门户会话已失效，请回到门户重新进入本控制台',
  );
  assert.equal(
    connectionRefreshHint({ sessionExpired: false, socketConnected: false, longJobActive: true, snapshotExpired: true }),
    '实时通道正在连接，恢复后才能刷新来源',
  );
});

test('production rows always carry an observe-only badge that never admits writes', () => {
  // 非生产：不渲染任何只读徽标
  assert.equal(connectionProductionBadge(connection({ environment: 'uat' })), null);
  assert.equal(connectionProductionBadge(connection({ environment: 'qa' })), null);
  assert.equal(connectionProductionBadge(connection({ environment: null })), null);
  // 生产 + 只读/仅查询：温和的「只读观测」警示（gold）
  const prodReadOnly = connectionProductionBadge(connection({
    environment: 'prd',
    accessMode: 'READ_ONLY',
  }));
  assert.deepEqual(prodReadOnly, {
    label: '只读观测',
    tone: 'warning',
    tooltip: '生产环境：平台仅只读观测，不执行写入，也不展示写凭据',
  });
  // 生产 + 读写权限：最强的「禁止写入」红灯（写凭据被平台阻断）
  const prodWrite = connectionProductionBadge(connection({
    environment: 'prod',
    accessMode: 'READ_WRITE',
  }));
  assert.deepEqual(prodWrite, {
    label: '禁止写入',
    tone: 'error',
    tooltip: '生产连接含写权限凭据：凭据永不展示、复制或导出，平台亦不执行任何写入',
  });
  // 生产 + 未知权限（RESTRICTED）：同样红灯阻断
  const prodRestricted = connectionProductionBadge(connection({
    environment: 'production',
    accessMode: 'RESTRICTED',
  }));
  assert.equal(prodRestricted?.label, '禁止写入');
  assert.equal(prodRestricted?.tone, 'error');
});

test('family segment options module no longer ships client-side baseline aggregation (W3 Task 15)', () => {
  // 内存分页退役收尾：aggregateConnectionFamilyBaseline（分页口径的前端近似聚合）已随
  // 后端 facets 契约（connectionsPageContract：页面禁止引用）彻底删除，防复活守卫。
  // 族计数唯一来源 = 服务端 facets 快照全量口径。
  assert.equal('aggregateConnectionFamilyBaseline' in familySegmentOptionsModule, false);
});

test('Plan2-B3 健康行呈现：HEALTHY 行 silent（零状态元素），异常行人话+单按钮', () => {
  const { connectionHealthRowPresentation, connectionCredentialSourceSuffix } =
    connectionView as unknown as {
      connectionHealthRowPresentation: (record: InfrastructureConnectionVO) => {
        silent: boolean; tone: 'warning' | 'error'; text: string;
        action: { code: string; label: string } | null;
        quiet?: boolean;
      };
      connectionCredentialSourceSuffix: (record: InfrastructureConnectionVO) => string;
    };

  // 机械守卫的纯逻辑侧：HEALTHY → silent，主行不渲染任何状态元素
  assert.deepEqual(
    connectionHealthRowPresentation({
      healthState: 'HEALTHY', reasonCode: null, healthReasonText: null,
      healthNextAction: null, healthNextActionLabel: null,
    } as InfrastructureConnectionVO),
    { silent: true, tone: 'warning', text: '', action: null },
  );

  // 2.0.53 降噪：UNKNOWN（未验证/不适用）是量大时的主导状态 → quiet 档——
  // 不染色、无按钮、人话仍随行（页面侧缩为弱化徽标+tooltip），注意力让给真异常。
  const unknownQuiet = connectionHealthRowPresentation({
    healthState: 'UNKNOWN', reasonCode: 'VERIFICATION_NOT_APPLICABLE',
    healthReasonText: '该类型不执行自动验证，避免产生外部写入、消息或未知权限操作',
    healthNextAction: null, healthNextActionLabel: null,
  } as InfrastructureConnectionVO);
  assert.equal(unknownQuiet.quiet, true);
  assert.equal(unknownQuiet.silent, false);
  assert.equal(unknownQuiet.tone, 'warning');
  assert.equal(unknownQuiet.action, null);
  assert.equal(
    unknownQuiet.text,
    '该类型不执行自动验证，避免产生外部写入、消息或未知权限操作',
  );

  // BLOCKED：一句人话（后端下发）+ healthNextAction 单个修复按钮，tone=error
  assert.deepEqual(
    connectionHealthRowPresentation({
      healthState: 'BLOCKED', reasonCode: 'CREDENTIAL_FIELD_MISSING',
      healthReasonText: '凭据里缺 password 字段，连接串拼不出来',
      healthNextAction: 'COMPLETE_CREDENTIAL', healthNextActionLabel: '补全凭据',
    } as InfrastructureConnectionVO),
    {
      silent: false, tone: 'error',
      text: '凭据里缺 password 字段，连接串拼不出来',
      action: { code: 'COMPLETE_CREDENTIAL', label: '补全凭据' },
    },
  );

  // DEGRADED：按钮文案缺失 → 不渲染按钮（宁可无按钮不可假按钮）；文案缺 → B2 通用兜底
  const degraded = connectionHealthRowPresentation({
    healthState: 'DEGRADED', reasonCode: 'AUTH_FAILED', healthReasonText: null,
    healthNextAction: 'RETRY_VERIFY', healthNextActionLabel: null,
  } as InfrastructureConnectionVO);
  assert.equal(degraded.tone, 'warning');
  assert.equal(degraded.action, null);
  assert.equal(
    degraded.text,
    '该连接当前无法直接使用，请查看详情中的下一步或联系来源维护人排查',
  );

  // 旧缓存快照缺 healthState：退回按 reasonCode 降级判定（无码=沉默）
  assert.equal(connectionHealthRowPresentation({
    reasonCode: null, healthReasonText: null,
    healthNextAction: null, healthNextActionLabel: null,
  } as InfrastructureConnectionVO).silent, true);

  // 凭据来源后缀：溯源文案；无 provider 不渲染
  assert.equal(
    connectionCredentialSourceSuffix({ providerType: 'ALIYUN_MSE' } as InfrastructureConnectionVO),
    '凭据来源 阿里云 MSE',
  );
  assert.equal(
    connectionCredentialSourceSuffix({ providerType: null } as InfrastructureConnectionVO),
    '',
  );
});

test('Plan2-B4 resourceCount 三态：null 不渲染数字、0 说暂无归属资源、N 给计数', () => {
  const { connectionResourceCountLabel, clampFacetShare } = connectionView as unknown as {
    connectionResourceCountLabel: (n: number | null | undefined) => string | null;
    clampFacetShare: (share: number | null | undefined) => number;
  };

  // null 是「不知道」：不渲染任何数字（也不许伪装成 0）
  assert.equal(connectionResourceCountLabel(null), null);
  assert.equal(connectionResourceCountLabel(undefined), null);
  // 0 是「确实没有」：如实说，绝不渲染「0 项」冒充信息
  assert.equal(connectionResourceCountLabel(0), '暂无归属资源');
  // N>0：计数
  assert.equal(connectionResourceCountLabel(7), '关联资源 7 项');

  // 横条 share 是渲染层职责：后端刻意不钳制，前端必须钳到 [0,1]
  assert.equal(clampFacetShare(1.4), 1);
  assert.equal(clampFacetShare(-0.2), 0);
  assert.equal(clampFacetShare(0.42), 0.42);
  assert.equal(clampFacetShare(Number.NaN), 0);
  assert.equal(clampFacetShare(null), 0);
});


test('kpi share pct encodes each card against the same total (overlap-safe)', () => {
  assert.equal(kpiSharePct(156, 301), 52);
  assert.equal(kpiSharePct(271, 301), 90);
  assert.equal(kpiSharePct(0, 301), 0);
  // 门槛/无数据：不编码
  assert.equal(kpiSharePct(10, 0), null);
  assert.equal(kpiSharePct(-1, 100), null);
});

// ── 刀1 分类色（2026-11-19）：产品族 → 分类色档的稳定映射 ─────────────────
// 契约：① 同值恒同色（纯 hash、无随机、跨会话稳定）；② 已知产品铺满三族（否则
// 「三族克制的多彩」立法形同虚设）；③ 大小写/空白规整后同族；④ 未识别/空值不占
// 分类色；⑤ 分类档与语义状态档不相交——「生产」红线（生产琥珀由 warning 独占、
// 分类色不参与状态语义）靠「档位正交」这条不变量钉住。
test('productFamilyTone 同值恒同色，已知产品铺满三族且只落在分类档', () => {
  const products = [
    'MYSQL', 'POLARDB_MYSQL', 'POSTGRESQL', 'POLARDB_POSTGRESQL', 'REDIS', 'ELASTICSEARCH',
    'KAFKA', 'ROCKETMQ', 'RABBITMQ', 'ORACLE', 'SQLSERVER', 'MILVUS', 'OSS', 'CANAL',
    'KETTLEPACK', 'DINGTALK',
  ];
  const tones = products.map(productFamilyTone);
  // ① 稳定 + ③ 规整：重复调用/大小写/空白不改变族色
  for (const product of products) {
    assert.equal(productFamilyTone(product), productFamilyTone(product));
    assert.equal(productFamilyTone(product), productFamilyTone(product.toLowerCase()));
    assert.equal(productFamilyTone(product), productFamilyTone(`  ${product} `));
  }
  // ② 铺满三族（2026-11-19 实测分布 cyan 7 / violet 3 / purple 6）
  for (const tone of ['cyan', 'violet', 'purple']) {
    assert.ok(
      tones.includes(tone),
      `已知产品没有落进 ${tone} 档——hash 分布退化，三族立法形同虚设`,
    );
  }
  // ④ 未识别/空值 → neutral（未识别不占分类色，与文案兜底「-」同口径）
  assert.equal(productFamilyTone('UNKNOWN'), 'neutral');
  assert.equal(productFamilyTone(''), 'neutral');
  assert.equal(productFamilyTone(null), 'neutral');
  assert.equal(productFamilyTone(undefined), 'neutral');
  // ⑤ 分类档与语义状态档正交：分类色是「身份」通道，不得侵占状态语义
  const semanticTones = new Set(['success', 'warning', 'error', 'info']);
  for (const tone of new Set(tones)) {
    assert.ok(
      !semanticTones.has(tone),
      `产品族分类色落进了语义状态档 ${tone}——分类/状态两条通道必须正交`,
    );
  }
  // 枚举外的新产品不登记也有恒定落点（同值恒同色对未知值同样成立）
  assert.equal(productFamilyTone('SOME_FUTURE_DB'), productFamilyTone('SOME_FUTURE_DB'));
  assert.notEqual(productFamilyTone('SOME_FUTURE_DB'), 'neutral');
});

