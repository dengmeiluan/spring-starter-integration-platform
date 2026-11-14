import assert from 'node:assert/strict';
import test from 'node:test';
import {
  connectionJobOutcome,
  connectionProgressReducer,
  connectionSnapshotBanner,
  emptyConnectionProgress,
  jobStatusSyncEvent,
  parseConnectionProgressEvent,
  type InfrastructureConnectionProgressEvent,
} from '../src/features/connections/connectionProgress.ts';
import type { InfrastructureConnectionJobVO } from '../src/api/infrastructure.ts';

const start = {
  type: 'START' as const,
  jobId: 'job-current',
  requestId: 'request-current',
  action: 'REFRESH',
  total: 5,
};

function progress(
  overrides: Partial<InfrastructureConnectionProgressEvent> = {},
): InfrastructureConnectionProgressEvent {
  return {
    requestId: 'request-current',
    jobId: 'job-current',
    stage: 'DISCOVER_SOURCES',
    status: 'COMPLETED',
    completed: 1,
    total: 5,
    sourceKey: null,
    sourceDisplayName: null,
    elapsedMs: 10,
    reasonCode: null,
    message: 'Allowed sources discovered',
    processedResources: null,
    totalResources: null,
    ...overrides,
  };
}

test('deduplicates identical progress without summing completed work twice', () => {
  const active = connectionProgressReducer(emptyConnectionProgress(), start);
  const first = connectionProgressReducer(active, { type: 'PROGRESS', event: progress() });
  const duplicate = connectionProgressReducer(first, { type: 'PROGRESS', event: progress() });

  assert.equal(first.completed, 1);
  assert.equal(first.percent, 20);
  assert.strictEqual(duplicate, first);
  assert.equal(Object.keys(first.stages).length, 1);
});

test('ignores late progress from a previous request or job', () => {
  const active = connectionProgressReducer(emptyConnectionProgress(), start);
  const lateJob = connectionProgressReducer(active, {
    type: 'PROGRESS',
    event: progress({ jobId: 'job-old' }),
  });
  const lateRequest = connectionProgressReducer(active, {
    type: 'PROGRESS',
    event: progress({ requestId: 'request-old' }),
  });

  assert.strictEqual(lateJob, active);
  assert.strictEqual(lateRequest, active);
});

test('tracks the current source and the latest state of each stage', () => {
  let state = connectionProgressReducer(emptyConnectionProgress(), start);
  state = connectionProgressReducer(state, {
    type: 'PROGRESS',
    event: progress({
      stage: 'READ_CONTENT',
      status: 'RUNNING',
      completed: 2,
      sourceKey: 'source-a',
      sourceDisplayName: 'Synthetic source A',
      elapsedMs: 25,
    }),
  });
  state = connectionProgressReducer(state, {
    type: 'PROGRESS',
    event: progress({
      stage: 'READ_CONTENT',
      status: 'COMPLETED',
      completed: 3,
      sourceKey: 'source-a',
      sourceDisplayName: 'Synthetic source A',
      elapsedMs: 40,
    }),
  });

  assert.equal(state.currentSourceDisplayName, 'Synthetic source A');
  assert.equal(state.stages.READ_CONTENT.status, 'COMPLETED');
  assert.equal(state.completed, 0);
  assert.equal(state.percent, 0);
});

test('preserves terminal cancellation reason against later non-terminal messages', () => {
  let state = connectionProgressReducer(emptyConnectionProgress(), start);
  state = connectionProgressReducer(state, {
    type: 'PROGRESS',
    event: progress({
      stage: 'READ_CONTENT',
      status: 'CANCELLED',
      completed: 2,
      reasonCode: 'JOB_CANCELLED',
      message: 'Job cancelled',
    }),
  });
  const late = connectionProgressReducer(state, {
    type: 'PROGRESS',
    event: progress({
      stage: 'PARSE_AND_CLASSIFY',
      status: 'RUNNING',
      completed: 3,
      reasonCode: null,
    }),
  });

  assert.equal(state.status, 'CANCELLED');
  assert.equal(state.reasonCode, 'JOB_CANCELLED');
  assert.strictEqual(late, state);
});

test('source progress keeps the five-stage total and does not fail the whole job', () => {
  let state = connectionProgressReducer(emptyConnectionProgress(), start);
  state = connectionProgressReducer(state, {
    type: 'PROGRESS',
    event: progress({
      stage: 'READ_CONTENT',
      status: 'FAILED',
      completed: 2,
      total: 7,
      sourceKey: 'safe-source-key',
      sourceDisplayName: 'Synthetic source',
      reasonCode: 'SOURCE_REFRESH_FAILED',
      message: '2/7 sources processed',
    }),
  });

  assert.equal(state.status, 'RUNNING');
  assert.equal(state.total, 5);
  assert.equal(state.completed, 0);
  assert.equal(state.currentSourceDisplayName, 'Synthetic source');
  assert.equal(state.stages.READ_CONTENT.completed, 2);
  assert.equal(state.stages.READ_CONTENT.total, 7);
  assert.equal(state.stages.READ_CONTENT.status, 'FAILED');
});

test('verification item progress advances the selected-record percentage', () => {
  let state = connectionProgressReducer(emptyConnectionProgress(), {
    type: 'START',
    jobId: 'job-current',
    requestId: 'request-current',
    action: 'VERIFY',
    total: 4,
  });
  state = connectionProgressReducer(state, {
    type: 'PROGRESS',
    event: progress({
      stage: 'VERIFY',
      status: 'REACHABLE',
      completed: 1,
      total: 4,
      sourceKey: 'connection-a',
      sourceDisplayName: 'Database A',
      message: 'Read-only verification succeeded',
    }),
  });

  assert.equal(state.status, 'RUNNING');
  assert.equal(state.completed, 1);
  assert.equal(state.percent, 25);
  assert.equal(state.currentSourceDisplayName, 'Database A');
});

test('resource refresh adopts the discovered total and reports partial source counts', () => {
  let state = connectionProgressReducer(emptyConnectionProgress(), {
    type: 'START',
    jobId: 'job-current',
    requestId: 'request-current',
    action: 'RESOURCE_REFRESH',
    total: 0,
  });
  state = connectionProgressReducer(state, {
    type: 'PROGRESS',
    event: progress({ completed: 0, total: 2 }),
  });
  state = connectionProgressReducer(state, {
    type: 'PROGRESS',
    event: progress({
      stage: 'SCAN_SOURCE',
      status: 'COMPLETED',
      completed: 1,
      total: 2,
      sourceKey: 'safe-source-a',
      sourceDisplayName: 'MYSQL source 1/2',
    }),
  });
  state = connectionProgressReducer(state, {
    type: 'PROGRESS',
    event: progress({
      stage: 'SCAN_SOURCE',
      status: 'FAILED',
      completed: 2,
      total: 2,
      sourceKey: 'safe-source-b',
      sourceDisplayName: 'MYSQL source 2/2',
      reasonCode: 'READONLY_CREDENTIAL_REQUIRED',
    }),
  });
  state = connectionProgressReducer(state, {
    type: 'PROGRESS',
    event: progress({
      stage: 'RESOURCE_REFRESH',
      status: 'PARTIAL',
      completed: 2,
      total: 2,
      sourceKey: null,
      sourceDisplayName: null,
      reasonCode: 'SOURCE_PARTIAL',
    }),
  });

  assert.equal(state.status, 'PARTIAL');
  assert.equal(state.total, 2);
  assert.equal(state.completed, 2);
  assert.equal(state.percent, 100);
  assert.equal(state.successCount, 1);
  assert.equal(state.failedCount, 1);
  assert.equal(state.reasonCode, 'SOURCE_PARTIAL');
  assert.deepEqual(state.sourceOutcomes, {
    'safe-source-a': {
      sourceKey: 'safe-source-a',
      sourceDisplayName: 'MYSQL source 1/2',
      status: 'COMPLETED',
      reasonCode: null,
    },
    'safe-source-b': {
      sourceKey: 'safe-source-b',
      sourceDisplayName: 'MYSQL source 2/2',
      status: 'FAILED',
      reasonCode: 'READONLY_CREDENTIAL_REQUIRED',
    },
  });
});

test('resource scan stages keep source progress separate from processed tables', () => {
  let state = connectionProgressReducer(emptyConnectionProgress(), {
    type: 'START',
    jobId: 'job-current',
    requestId: 'request-current',
    action: 'RESOURCE_REFRESH',
    total: 0,
  });
  state = connectionProgressReducer(state, {
    type: 'PROGRESS',
    event: progress({ completed: 0, total: 2 }),
  });
  state = connectionProgressReducer(state, {
    type: 'PROGRESS',
    event: progress({
      stage: 'READ_COLUMNS',
      status: 'COMPLETED',
      completed: 250,
      total: 1042,
      sourceKey: 'safe-source-a',
      sourceDisplayName: 'MYSQL source 1/2',
      processedResources: 250,
      totalResources: 1042,
      message: null,
    }),
  });

  assert.equal(state.completed, 0);
  assert.equal(state.total, 2);
  assert.equal(state.percent, 0);
  assert.equal(state.processedResources, 250);
  assert.equal(state.totalResources, 1042);
  assert.equal(state.stages.READ_COLUMNS.completed, 250);
  assert.equal(state.stages.READ_COLUMNS.total, 1042);
  assert.deepEqual(state.sourceOutcomes, {});

  state = connectionProgressReducer(state, {
    type: 'PROGRESS',
    event: progress({
      stage: 'SCAN_SOURCE',
      status: 'COMPLETED',
      completed: 1,
      total: 2,
      sourceKey: 'safe-source-a',
      sourceDisplayName: 'MYSQL source 1/2',
      processedResources: null,
      totalResources: null,
      message: null,
    }),
  });

  assert.equal(state.completed, 1);
  assert.equal(state.total, 2);
  assert.equal(state.successCount, 1);
  assert.equal(state.processedResources, null);
  assert.equal(state.totalResources, null);
});

test('parses only the safe progress event contract', () => {
  assert.deepEqual(parseConnectionProgressEvent({
    requestId: 'request-current',
    jobId: 'job-current',
    stage: 'SCAN_SOURCE',
    status: 'RUNNING',
    completed: 0,
    total: 2,
    sourceKey: 'safe-source-a',
    sourceDisplayName: 'MYSQL source 1/2',
    elapsedMs: 25,
    reasonCode: null,
    message: 'Starting source scan',
    processedResources: 250,
    totalResources: 1042,
  }), progress({
    stage: 'SCAN_SOURCE',
    status: 'RUNNING',
    completed: 0,
    total: 2,
    sourceKey: 'safe-source-a',
    sourceDisplayName: 'MYSQL source 1/2',
    elapsedMs: 25,
    reasonCode: null,
    message: 'Starting source scan',
    processedResources: 250,
    totalResources: 1042,
  }));
  assert.equal(parseConnectionProgressEvent({
    requestId: 'request-current',
    jobId: 'job-current',
    stage: 'SCAN_SOURCE',
    status: 'RUNNING',
    completed: 0,
    total: 2,
    elapsedMs: '25',
  }), null);
  assert.equal(parseConnectionProgressEvent({
    requestId: 'request-current',
    jobId: 'job-current',
    stage: 'READ_COLUMNS',
    status: 'RUNNING',
    completed: 0,
    total: 2,
    elapsedMs: 25,
    processedResources: '250',
    totalResources: 1042,
  }), null);
});

test('does not create a fixed outcome while a job is still active', () => {
  const active = connectionProgressReducer(emptyConnectionProgress(), {
    type: 'START',
    jobId: 'job-current',
    requestId: 'request-current',
    action: 'VERIFY',
    total: 4,
  });

  assert.equal(connectionJobOutcome(active), null);
});

test('summarizes a completed verification without offering a redundant retry', () => {
  let state = connectionProgressReducer(emptyConnectionProgress(), {
    type: 'START',
    jobId: 'job-current',
    requestId: 'request-current',
    action: 'VERIFY',
    total: 4,
  });
  state = connectionProgressReducer(state, {
    type: 'PROGRESS',
    event: progress({
      stage: 'VERIFY',
      status: 'COMPLETED',
      completed: 4,
      total: 4,
      message: null,
    }),
  });

  assert.deepEqual(connectionJobOutcome(state), {
    tone: 'success',
    title: '只读验证已完成',
    description: '已处理 4/4 条连接，列表已按最新验证结果更新。',
    retryAction: null,
  });
});

test('keeps a failed verification visible and retryable from the original scope', () => {
  let state = connectionProgressReducer(emptyConnectionProgress(), {
    type: 'START',
    jobId: 'job-current',
    requestId: 'request-current',
    action: 'VERIFY',
    total: 4,
  });
  state = connectionProgressReducer(state, {
    type: 'PROGRESS',
    event: progress({
      stage: 'VERIFY',
      status: 'FAILED',
      completed: 2,
      total: 4,
      reasonCode: 'READONLY_VERIFICATION_FAILED',
      message: null,
    }),
  });

  assert.deepEqual(connectionJobOutcome(state), {
    tone: 'error',
    title: '只读验证未完成',
    description: '已处理 2/4 条连接，可按原范围重试。',
    retryAction: 'VERIFY',
  });
});

test('keeps a cancelled refresh visible and retryable', () => {
  let state = connectionProgressReducer(emptyConnectionProgress(), start);
  state = connectionProgressReducer(state, {
    type: 'PROGRESS',
    event: progress({
      stage: 'READ_CONTENT',
      status: 'CANCELLED',
      completed: 2,
      total: 5,
      reasonCode: 'JOB_CANCELLED',
      message: null,
    }),
  });

  assert.deepEqual(connectionJobOutcome(state), {
    tone: 'warning',
    title: '来源刷新已取消',
    description: '任务停在 2/5，可重新执行。当前继续展示最近成功快照。',
    retryAction: 'REFRESH',
  });
});

test('explains that a partial refresh preserves usable and last-successful source data', () => {
  let state = connectionProgressReducer(emptyConnectionProgress(), start);
  state = connectionProgressReducer(state, {
    type: 'PROGRESS',
    event: progress({
      stage: 'BUILD_SNAPSHOT',
      status: 'PARTIAL',
      completed: 5,
      total: 5,
      reasonCode: 'SOURCE_PARTIAL',
      message: null,
    }),
  });

  assert.deepEqual(connectionJobOutcome(state), {
    tone: 'warning',
    title: '来源刷新部分完成',
    description: '任务完成 5/5；部分来源未更新，继续展示可用来源和最近成功快照。',
    retryAction: 'REFRESH',
  });
});

function resourceRefreshOutcome(
  status: string,
  overrides: Partial<InfrastructureConnectionProgressEvent> = {},
) {
  let state = connectionProgressReducer(emptyConnectionProgress(), {
    type: 'START',
    jobId: 'job-current',
    requestId: 'request-current',
    action: 'RESOURCE_REFRESH',
    total: 0,
  });
  state = connectionProgressReducer(state, {
    type: 'PROGRESS',
    event: progress({
      stage: 'RESOURCE_REFRESH',
      status,
      sourceKey: null,
      sourceDisplayName: null,
      message: null,
      ...overrides,
    }),
  });
  return connectionJobOutcome(state);
}

test('resource refresh terminal outcomes count sources and stay honest', () => {
  assert.deepEqual(resourceRefreshOutcome('COMPLETED', {
    completed: 2,
    total: 2,
  }), {
    tone: 'success',
    title: '来源刷新已完成',
    description: '已完成 2/2 个来源，最新目录已发布。',
    retryAction: null,
  });
  assert.deepEqual(resourceRefreshOutcome('PARTIAL', {
    completed: 1,
    total: 2,
    reasonCode: 'SOURCE_PARTIAL',
  }), {
    tone: 'warning',
    title: '来源刷新部分完成',
    description: '已处理 1/2 个来源，失败来源保留最近成功数据，可重试。',
    retryAction: 'REFRESH',
  });
  assert.deepEqual(resourceRefreshOutcome('CANCELLED', {
    completed: 1,
    total: 2,
    reasonCode: 'JOB_CANCELLED',
  }), {
    tone: 'warning',
    title: '来源刷新已取消',
    description: '已处理 1/2 个来源，可重新执行。',
    retryAction: 'REFRESH',
  });
  assert.deepEqual(resourceRefreshOutcome('FAILED', {
    completed: 1,
    total: 2,
    reasonCode: 'SOURCE_DISCOVERY_FAILED',
  }), {
    tone: 'error',
    title: '来源刷新未完成',
    description: '已处理 1/2 个来源，可按原范围重试。',
    retryAction: 'REFRESH',
  });
});

function banner(overrides: Partial<Parameters<typeof connectionSnapshotBanner>[0]> = {}) {
  return connectionSnapshotBanner({
    snapshotVersion: 'snapshot-20260731',
    lastSuccessfulRefreshAt: '2026-07-31T08:00:00Z',
    refreshing: false,
    staleSourceCount: 0,
    unavailableSourceCount: 0,
    canRefresh: true,
    ...overrides,
  });
}

test('published snapshot banner presents the fact source with its last success time', () => {
  const state = banner();
  assert.equal(state.kind, 'PUBLISHED');
  assert.equal(state.tone, 'success');
  assert.match(state.text, /已发布快照/);
  assert.match(state.text, /2026-07-31T08:00:00Z/);
  assert.equal(state.keepTableVisible, true);
});

test('degraded sources keep serving the last successful result instead of hiding data', () => {
  const state = banner({ staleSourceCount: 1 });
  assert.equal(state.kind, 'DEGRADED');
  assert.equal(state.tone, 'warning');
  assert.match(state.text, /本次刷新失败/);
  assert.match(state.text, /继续使用上次成功结果/);
  assert.equal(state.keepTableVisible, true);

  const unavailable = banner({ unavailableSourceCount: 2 });
  assert.equal(unavailable.kind, 'DEGRADED');
  assert.equal(unavailable.keepTableVisible, true);
});

test('a background refresh never replaces the published table with a blocking state', () => {
  const state = banner({ refreshing: true, staleSourceCount: 1 });
  assert.equal(state.kind, 'REFRESHING');
  assert.equal(state.tone, 'info');
  assert.match(state.text, /后台刷新中/);
  assert.match(state.text, /继续展示已发布快照/);
  assert.equal(state.keepTableVisible, true);
});

test('missing snapshot explains the empty state and offers refresh only to authorized users', () => {
  const state = banner({ snapshotVersion: '', lastSuccessfulRefreshAt: '' });
  assert.equal(state.kind, 'NONE_PUBLISHED');
  assert.equal(state.tone, 'warning');
  assert.match(state.text, /尚无已发布快照/);
  assert.equal(state.showRefreshEntry, true);
  assert.equal(state.keepTableVisible, false);

  const unauthorized = banner({
    snapshotVersion: '', lastSuccessfulRefreshAt: '', canRefresh: false,
  });
  assert.equal(unauthorized.showRefreshEntry, false);
});

test('a refresh entry is never advertised while another refresh is already running', () => {
  const state = banner({ snapshotVersion: '', lastSuccessfulRefreshAt: '', refreshing: true });
  assert.equal(state.kind, 'NONE_PUBLISHED');
  assert.equal(state.showRefreshEntry, false);
});

test('jobStatusSyncEvent: COMPLETED 合成事件满足 reducer 终态判定（completed>=total）', () => {
  const started = connectionProgressReducer(
    emptyConnectionProgress(),
    { type: 'START', jobId: 'job-1', requestId: 'request-1', action: 'REFRESH', total: 5 },
  );
  const job: InfrastructureConnectionJobVO = {
    jobId: 'job-1', requestId: 'request-1', action: 'REFRESH', status: 'COMPLETED',
    startedAt: '2026-08-10T00:00:00Z', completedAt: '2026-08-10T00:01:00Z',
    completed: 5, total: 5, reasonCode: null, auditReceiptId: 'receipt-1',
  };
  const next = connectionProgressReducer(started, {
    type: 'PROGRESS',
    event: jobStatusSyncEvent(job, 'request-1'),
  });
  assert.equal(next.status, 'COMPLETED');
});

test('jobStatusSyncEvent: FAILED/CANCELLED 直通终态；requestId 不匹配被 reducer 拒绝', () => {
  const started = connectionProgressReducer(
    emptyConnectionProgress(),
    { type: 'START', jobId: 'job-1', requestId: 'request-1', action: 'VERIFY', total: 3 },
  );
  const failed: InfrastructureConnectionJobVO = {
    jobId: 'job-1', requestId: 'request-1', action: 'VERIFY', status: 'FAILED',
    startedAt: '2026-08-10T00:00:00Z', completedAt: '2026-08-10T00:01:00Z',
    completed: 1, total: 3, reasonCode: 'SOURCE_UNAVAILABLE', auditReceiptId: 'receipt-2',
  };
  const next = connectionProgressReducer(started, {
    type: 'PROGRESS',
    event: jobStatusSyncEvent(failed, 'request-1'),
  });
  assert.equal(next.status, 'FAILED');
  assert.equal(next.reasonCode, 'SOURCE_UNAVAILABLE');
  // CANCELLED 同样直通终态
  const cancelled: InfrastructureConnectionJobVO = {
    ...failed,
    status: 'CANCELLED',
    reasonCode: 'JOB_CANCELLED',
  };
  const cancelledNext = connectionProgressReducer(started, {
    type: 'PROGRESS',
    event: jobStatusSyncEvent(cancelled, 'request-1'),
  });
  assert.equal(cancelledNext.status, 'CANCELLED');
  assert.equal(cancelledNext.reasonCode, 'JOB_CANCELLED');
  // PARTIAL 也属直通终态（TERMINAL_STATUSES 成员）
  const partial: InfrastructureConnectionJobVO = {
    ...failed,
    status: 'PARTIAL',
    reasonCode: 'SOURCE_PARTIAL',
  };
  const partialNext = connectionProgressReducer(started, {
    type: 'PROGRESS',
    event: jobStatusSyncEvent(partial, 'request-1'),
  });
  assert.equal(partialNext.status, 'PARTIAL');
  // requestId 不匹配（陈旧对齐响应）不改变状态
  const stale = connectionProgressReducer(started, {
    type: 'PROGRESS',
    event: jobStatusSyncEvent(failed, 'request-other'),
  });
  assert.equal(stale.status, 'QUEUED');
});
