// connectionWorkbenchTests：域合并测试文件。成员为原测试文件整块收录（裸块作用域隔离，
// 顶层 const/function 互不可见——与单文件时代语义一致）。合并由脚本生成，
// 改动请改到成员块内并保持「原 X」标记可追溯。
import assert from 'node:assert/strict';
import test from 'node:test';
import type { InfrastructureConnectionVO } from '../src/api/infrastructure.ts';
import { connectionWorkbenchGuidance, currentPageVerificationTarget, filteredVerificationTarget, rebaseVerificationTarget } from '../src/features/connections/connectionWorkbenchGuidance.ts';
import { localDebugProviderBreakdown, localDebugProviderExclusionGuidance, localDebugProviderStrategyDescription } from '../src/features/connections/connectionLocalDebugPlan.ts';

// ── 原 connectionWorkbenchGuidance.test.ts ────────────────────────────
{
const record = (connectionId: string): InfrastructureConnectionVO => ({
  connectionId,
  regionId: 'region-test',
  instanceId: 'instance-test',
  instanceName: 'instance-test',
  namespace: 'namespace-test',
  group: 'group-test',
  dataId: 'connection.properties',
  configFormat: 'properties',
  category: 'DATABASE',
  productType: 'MYSQL',
  displayName: connectionId,
  endpointSummary: null,
  principalSummary: null,
  secretState: 'UNSUPPORTED',
  parseStatus: 'SUCCESS',
  warning: null,
  detailFields: {},
  allowedRevealFields: [],
  allowedCopyFormats: [],
  environment: 'qa',
  providerType: 'ALIYUN_MSE',
  nacosServerAddress: null,
  namespaceId: null,
  namespaceName: null,
  architectureType: 'DATABASE',
  accessMode: 'READ_ONLY',
  connectivityStatus: 'NOT_VERIFIED',
  reasonCode: null,
  lastVerifiedAt: null,
  latencyMs: null,
  snapshotVersion: 'snapshot-1',
  sourceUpdatedAt: null,
  stale: false,
  allowedExportFormats: [],
  allowedActions: ['VERIFY_CONNECTION'],
});

test('explains unverified records without implying that production is unavailable', () => {
  assert.deepEqual(connectionWorkbenchGuidance({
    total: 478,
    notVerified: 478,
    directlyUsable: 0,
    approvedProductionReadOnly: 0,
    unavailableSourceCount: 0,
    snapshotExpired: false,
    socketConnected: true,
  }), {
    tone: 'info',
    title: '478 条连接等待只读验证',
    description: '目录发现已完成，连通性和只读权限尚未确认。验证只执行只读探测，不写入基础设施。',
    productionNote: '生产只读为 0 表示当前没有记录通过生产只读分类，不代表生产来源不可用。',
  });
});

test('puts snapshot refresh ahead of verification guidance', () => {
  assert.deepEqual(connectionWorkbenchGuidance({
    total: 10,
    notVerified: 10,
    directlyUsable: 0,
    approvedProductionReadOnly: 0,
    unavailableSourceCount: 0,
    snapshotExpired: true,
    socketConnected: true,
  }), {
    tone: 'warning',
    title: '连接快照已过期',
    description: '先刷新来源生成新快照，再执行只读验证或导出。当前安全元数据仍可查看。',
    productionNote: null,
  });
});

test('stops asking for a refresh that is already running', () => {
  assert.deepEqual(connectionWorkbenchGuidance({
    total: 483,
    notVerified: 440,
    directlyUsable: 286,
    approvedProductionReadOnly: 0,
    unavailableSourceCount: 0,
    snapshotExpired: true,
    socketConnected: true,
    refreshInFlight: true,
  }), {
    tone: 'warning',
    title: '连接快照已过期',
    description: '刷新来源进行中，完成后可继续只读验证或导出。当前安全元数据仍可查看。',
    productionNote: null,
  });
});

test('explains why verification is unavailable while the shared socket reconnects', () => {
  assert.deepEqual(connectionWorkbenchGuidance({
    total: 10,
    notVerified: 7,
    directlyUsable: 3,
    approvedProductionReadOnly: 1,
    unavailableSourceCount: 0,
    snapshotExpired: false,
    socketConnected: false,
  }), {
    tone: 'warning',
    title: '实时通道正在重连',
    description: '连接列表仍可浏览；通道恢复后才能启动只读验证、刷新来源或导出预检。',
    productionNote: null,
  });
});

test('omits guidance when every discovered connection already has a verification result', () => {
  assert.equal(connectionWorkbenchGuidance({
    total: 10,
    notVerified: 0,
    directlyUsable: 8,
    approvedProductionReadOnly: 2,
    unavailableSourceCount: 0,
    snapshotExpired: false,
    socketConnected: true,
  }), null);
});

test('builds a deduplicated explicit verification target for the current page', () => {
  assert.deepEqual(currentPageVerificationTarget([
    record('connection-a'),
    record('connection-a'),
    record('connection-b'),
  ], 'snapshot-1'), {
    count: 2,
    selection: {
      selectionMode: 'EXPLICIT_IDS',
      connectionIds: ['connection-a', 'connection-b'],
      snapshotVersion: 'snapshot-1',
    },
  });
});

test('excludes stale, unresolved, and unsupported records from verification targets', () => {
  const stale = { ...record('stale'), stale: true };
  const unresolved = { ...record('unresolved'), parseStatus: 'ERROR' };
  const unsupported = { ...record('unsupported'), allowedActions: [] };

  assert.deepEqual(currentPageVerificationTarget([
    record('eligible'),
    stale,
    unresolved,
    unsupported,
  ], 'snapshot-1'), {
    count: 1,
    selection: {
      selectionMode: 'EXPLICIT_IDS',
      connectionIds: ['eligible'],
      snapshotVersion: 'snapshot-1',
    },
  });
  assert.equal(currentPageVerificationTarget([
    stale,
    unresolved,
    unsupported,
  ], 'snapshot-1'), null);
});

test('freezes the backend query when verifying all filtered results', () => {
  const query = { environments: ['qa'], productTypes: ['MYSQL'] };
  const target = filteredVerificationTarget([
    record('connection-a'),
    record('connection-b'),
  ], query, 'snapshot-1', 'all');

  query.environments.push('uat');

  assert.deepEqual(target, {
    count: 2,
    selection: {
      selectionMode: 'FILTER_ALL',
      filter: { environments: ['qa'], productTypes: ['MYSQL'] },
      excludedIds: [],
      snapshotVersion: 'snapshot-1',
    },
  });
});

test('reports only eligible records in a filtered verification scope', () => {
  assert.deepEqual(filteredVerificationTarget([
    record('eligible'),
    { ...record('stale'), stale: true },
    { ...record('unsupported'), allowedActions: [] },
  ], { environments: ['qa'] }, 'snapshot-1', 'all'), {
    count: 1,
    selection: {
      selectionMode: 'FILTER_ALL',
      filter: { environments: ['qa'] },
      excludedIds: [],
      snapshotVersion: 'snapshot-1',
    },
  });
});

test('uses only visible ids when a client-side workbench mode is active', () => {
  assert.deepEqual(filteredVerificationTarget([
    record('connection-a'),
    record('connection-b'),
  ], { environments: ['qa'] }, 'snapshot-1', 'notVerified'), {
    count: 2,
    selection: {
      selectionMode: 'EXPLICIT_IDS',
      connectionIds: ['connection-a', 'connection-b'],
      snapshotVersion: 'snapshot-1',
    },
  });
});

test('returns no verification target for an empty scope or missing snapshot', () => {
  assert.equal(currentPageVerificationTarget([], 'snapshot-1'), null);
  assert.equal(filteredVerificationTarget([record('connection-a')], {}, '', 'all'), null);
});

test('rebases a retry to the current snapshot without changing its frozen scope', () => {
  const target = filteredVerificationTarget([
    record('connection-a'),
    record('connection-b'),
  ], { environments: ['qa'] }, 'snapshot-1', 'all');

  assert.deepEqual(rebaseVerificationTarget(target, 'snapshot-2'), {
    count: 2,
    selection: {
      selectionMode: 'FILTER_ALL',
      filter: { environments: ['qa'] },
      excludedIds: [],
      snapshotVersion: 'snapshot-2',
    },
  });
  assert.equal(rebaseVerificationTarget(target, ''), null);
});
}

// ── 原 connectionLocalDebugPlan.test.ts ────────────────────────────
{
test('groups unique connections and their original source references by provider', () => {
  const result = localDebugProviderBreakdown([
    { providerType: 'TENCENT_MSE', sourceReferenceCount: 3 },
    { providerType: 'ALIYUN_MSE', sourceReferenceCount: 2 },
    { providerType: 'TENCENT_MSE', sourceReferenceCount: 1 },
  ]);

  assert.deepEqual(result, [
    { providerType: 'TENCENT_MSE', uniqueConnections: 2, sourceReferences: 4 },
    { providerType: 'ALIYUN_MSE', uniqueConnections: 1, sourceReferences: 2 },
  ]);
});

test('explains fallback and strict provider modes without claiming cross-cloud equivalence', () => {
  assert.match(
    localDebugProviderStrategyDescription('PREFER_WITH_FALLBACK', 'TENCENT_MSE'),
    /优先.*缺失.*保留/,
  );
  assert.match(
    localDebugProviderStrategyDescription('ONLY_PREFERRED', 'TENCENT_MSE'),
    /只保留.*不会猜测.*等价/,
  );
});

test('turns strict provider exclusions into an actionable recovery instruction', () => {
  assert.equal(
    localDebugProviderExclusionGuidance('ONLY_PREFERRED', '腾讯云 MSE', 0),
    null,
  );
  assert.match(
    localDebugProviderExclusionGuidance('ONLY_PREFERRED', '腾讯云 MSE', 20) || '',
    /20.*腾讯云 MSE.*优先目标，缺失时回退/,
  );
});
}
