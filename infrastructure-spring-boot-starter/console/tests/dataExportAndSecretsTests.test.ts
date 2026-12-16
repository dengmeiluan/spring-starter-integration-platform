// dataExportAndSecretsTests：域合并测试文件。成员为原测试文件整块收录（裸块作用域隔离，
// 顶层 const/function 互不可见——与单文件时代语义一致）。合并由脚本生成，
// 改动请改到成员块内并保持「原 X」标记可追溯。
import assert from 'node:assert/strict';
import test from 'node:test';
import { buildInfrastructureSelectionRequest, defaultCheckedExportConnectionIds, defaultCheckedExportFormatKeys, infrastructureExportFailureText, infrastructureExportSuccessText, infrastructurePreflightSummary, isDefaultUncheckedExportConnection, isDefaultUncheckedExportFormat, saveInfrastructureExport, summarizeInfrastructurePreflightReasons } from '../src/features/connections/connectionExportWorkflow.ts';
import type { InfrastructureConnectionVO, InfrastructureSecretVO } from '../src/api/infrastructure.ts';
import { createConnectionSecretActions } from '../src/features/connections/connectionSecretActions.ts';
import { canCopy, canReveal } from '../src/features/connections/connectionsView.ts';
import { isSecretExpired, remainingSeconds, MASKED_SECRET } from '../src/pages/secretVisibility.ts';

// ── 原 connectionExportWorkflow.test.ts ────────────────────────────
{
test('default-unticks high-risk admin formats while keeping placeholder formats ticked', () => {
  const risks = [
    {
      formatKey: 'DATABASE|DATAGRIP|VERSION_PENDING|FIELD_MAP|ENV_REFERENCE',
      targetTool: 'DATAGRIP',
      riskLevel: 'HIGH_RISK_ADMIN' as const,
      containsShortLivedSecret: false,
    },
    {
      formatKey: 'NACOS|SPRING_BOOT|2.3.12.RELEASE|PROPERTIES|ENV_REFERENCE',
      targetTool: 'SPRING_BOOT',
      riskLevel: 'SAFE_METADATA' as const,
      containsShortLivedSecret: false,
    },
    {
      formatKey: 'GENERIC|SESSION|V1|TOKEN|ENV_REFERENCE',
      targetTool: 'GENERIC',
      riskLevel: 'SHORT_LIVED_SECRET' as const,
      containsShortLivedSecret: true,
    },
  ];

  assert.equal(isDefaultUncheckedExportFormat(risks[0]), true);
  assert.equal(isDefaultUncheckedExportFormat(risks[1]), false);
  assert.equal(isDefaultUncheckedExportFormat(risks[2]), false);
  assert.deepEqual(defaultCheckedExportFormatKeys(risks), [
    'NACOS|SPRING_BOOT|2.3.12.RELEASE|PROPERTIES|ENV_REFERENCE',
    'GENERIC|SESSION|V1|TOKEN|ENV_REFERENCE',
  ]);
});

test('default-unticks consume/management-capable test connections in the preflight list', () => {
  const records = [
    { connectionId: 'qa-consumer', credentialHandoffProfile: 'TEST_READ_WRITE' },
    { connectionId: 'qa-read-only', credentialHandoffProfile: 'TEST_READ_ONLY' },
    { connectionId: 'prod-observe', credentialHandoffProfile: 'PROD_OBSERVE_PROVEN' },
    { connectionId: 'metadata-only', credentialHandoffProfile: null },
  ];

  assert.equal(isDefaultUncheckedExportConnection(records[0]), true);
  assert.equal(isDefaultUncheckedExportConnection(records[1]), false);
  assert.equal(isDefaultUncheckedExportConnection(records[3]), false);
  assert.deepEqual(defaultCheckedExportConnectionIds(records), [
    'qa-read-only', 'prod-observe', 'metadata-only',
  ]);
});

test('serializes explicit and frozen filter selections to the closed backend contract', () => {
  assert.deepEqual(buildInfrastructureSelectionRequest({
    mode: 'EXPLICIT_IDS',
    connectionIds: ['connection-a', 'connection-b'],
  }, 'snapshot-current'), {
    selectionMode: 'EXPLICIT_IDS',
    connectionIds: ['connection-a', 'connection-b'],
    snapshotVersion: 'snapshot-current',
  });

  assert.deepEqual(buildInfrastructureSelectionRequest({
    mode: 'FILTER_ALL',
    filter: { environments: ['qa'], productTypes: ['MYSQL'] },
    excludedIds: ['connection-c'],
    snapshotVersion: 'snapshot-frozen',
    matchedCount: 12,
  }, 'snapshot-current'), {
    selectionMode: 'FILTER_ALL',
    filter: { environments: ['qa'], productTypes: ['MYSQL'] },
    excludedIds: ['connection-c'],
    snapshotVersion: 'snapshot-frozen',
  });
});

test('summarizes every backend preflight category without hiding blocked records', () => {
  const summary = infrastructurePreflightSummary({
    EXPORTABLE: 3,
    METADATA_ONLY: 2,
    PRODUCTION_READ_ONLY_CONFIRMATION_REQUIRED: 1,
    FORMAT_UNSUPPORTED: 4,
    PARSE_FAILED: 5,
    PERMISSION_DENIED: 6,
    SNAPSHOT_CHANGED: 0,
  });

  assert.deepEqual(summary, {
    downloadable: 6,
    blocked: 15,
    skippedByPolicy: 15,
    total: 21,
    productionConfirmationCount: 1,
    snapshotChanged: false,
  });
});

test('groups actionable preflight reasons without exposing connection payloads', () => {
  const reasons = summarizeInfrastructurePreflightReasons([
    {
      connectionId: 'connection-a',
      category: 'PARSE_FAILED',
      reasonCode: 'REQUIRED_FIELDS_MISSING',
      reasonText: '连接配置缺少必要字段，请检查来源配置结构',
      environment: 'qa',
      productType: 'MYSQL',
    },
    {
      connectionId: 'connection-b',
      category: 'PARSE_FAILED',
      reasonCode: 'REQUIRED_FIELDS_MISSING',
      reasonText: '连接配置缺少必要字段，请检查来源配置结构',
      environment: 'qa',
      productType: 'MYSQL',
    },
    {
      connectionId: 'connection-c',
      category: 'FORMAT_UNSUPPORTED',
      reasonCode: 'EXPORT_FORMAT_UNSUPPORTED',
      // 流程域码：后端 narrative 不发文本，前端流程文案表兜底
      reasonText: null,
      environment: 'uat',
      productType: 'REDIS',
    },
    {
      connectionId: 'connection-d',
      category: 'EXPORTABLE',
      reasonCode: null,
      reasonText: null,
      environment: 'qa',
      productType: 'ROCKETMQ',
    },
  ]);

  assert.deepEqual(reasons, [
    {
      category: 'PARSE_FAILED',
      reasonCode: 'REQUIRED_FIELDS_MISSING',
      reasonText: '连接配置缺少必要字段，请检查来源配置结构',
      count: 2,
      environments: ['qa'],
      productTypes: ['MYSQL'],
    },
    {
      category: 'FORMAT_UNSUPPORTED',
      reasonCode: 'EXPORT_FORMAT_UNSUPPORTED',
      reasonText: null,
      count: 1,
      environments: ['uat'],
      productTypes: ['REDIS'],
    },
  ]);
});

test('always revokes the object URL and clears short-lived secrets after saving', () => {
  const events: string[] = [];
  const result = {
    blob: new Blob(['synthetic-archive']),
    auditReceiptId: 'receipt-safe',
    filename: 'connections.zip',
  };

  saveInfrastructureExport(result, {
    createObjectURL: () => {
      events.push('create');
      return 'blob:synthetic';
    },
    clickDownload: (url, filename) => events.push(`click:${url}:${filename}`),
    revokeObjectURL: (url) => events.push(`revoke:${url}`),
    clearSecrets: () => events.push('clear'),
  });

  assert.deepEqual(events, [
    'create',
    'click:blob:synthetic:connections.zip',
    'revoke:blob:synthetic',
    'clear',
  ]);
});

test('cleans up when the browser download click fails', () => {
  const events: string[] = [];
  assert.throws(() => saveInfrastructureExport({
    blob: new Blob(['synthetic-archive']),
    auditReceiptId: 'receipt-safe',
    filename: 'connections.zip',
  }, {
    createObjectURL: () => 'blob:synthetic',
    clickDownload: () => {
      throw new Error('click failed');
    },
    revokeObjectURL: (url) => events.push(`revoke:${url}`),
    clearSecrets: () => events.push('clear'),
  }), /click failed/);
  assert.deepEqual(events, ['revoke:blob:synthetic', 'clear']);
});

test('separates records skipped inside the archive from a snapshot-level abort', () => {
  const summary = infrastructurePreflightSummary({
    EXPORTABLE: 1,
    FORMAT_UNSUPPORTED: 4,
    PARSE_FAILED: 5,
    PERMISSION_DENIED: 6,
    SNAPSHOT_CHANGED: 2,
  });

  assert.equal(summary.skippedByPolicy, 15);
  assert.equal(summary.blocked, 17);
  assert.equal(summary.snapshotChanged, true);
});

test('the success toast admits how many records never made it into the archive', () => {
  assert.equal(
    infrastructureExportSuccessText({ auditReceiptId: 'receipt-1', skippedByPolicy: 0 }),
    '导出完成，审计回执 receipt-1',
  );

  const partial = infrastructureExportSuccessText({
    auditReceiptId: 'receipt-1',
    skippedByPolicy: 3,
  });
  assert.match(partial, /3 条按预检结论跳过/);
  assert.match(partial, /receipt-1/);
});

test('the success toast tells the tester how many config entries actually entered the archive', () => {
  // 测试角色要一眼确认包里到底有多少条配置，不必打开压缩包清单核对（finding #13）
  assert.match(
    infrastructureExportSuccessText({ skippedByPolicy: 0, downloadable: 5 }),
    /共 5 条配置条目进入压缩包/,
  );
  assert.match(
    infrastructureExportSuccessText({ skippedByPolicy: 2, downloadable: 8, auditReceiptId: 'r-9' }),
    /共 8 条配置条目进入压缩包/,
  );
  // 未给计数时保持原有简洁文案，不倒退
  assert.equal(
    infrastructureExportSuccessText({ skippedByPolicy: 0 }),
    '导出完成，请查看压缩包内的安全清单',
  );
});

test('export failures keep the backend reason instead of advising a retry that cannot work', () => {
  // 实测：用过期快照发起导出，后端返回 HTTP 200 + application/json +
  // {"code":400,"message":"SNAPSHOT_CHANGED"}，机器码必须翻成可执行动作。
  assert.match(infrastructureExportFailureText('SNAPSHOT_CHANGED'), /刷新来源/);

  // 这两类重新预检永远不会成功，不能再把用户送回预检循环。
  assert.match(
    infrastructureExportFailureText('批量导出记录数超过限制'),
    /缩小选择范围/,
  );
  assert.doesNotMatch(
    infrastructureExportFailureText('批量导出大小限制配置无效'),
    /重新预检/,
  );

  // 后端已经写好的中文原因原样透出，不要用一句通用文案盖掉。
  assert.equal(
    infrastructureExportFailureText('生产只读导出确认已失效，请重新预检'),
    '导出失败：生产只读导出确认已失效，请重新预检',
  );
  assert.match(infrastructureExportFailureText(''), /未收到服务端原因/);
});
}

// ── 原 connectionSecretActions.test.ts ────────────────────────────
{
const NOW = Date.parse('2026-07-21T10:00:00Z');

const connection: InfrastructureConnectionVO = {
  connectionId: 'connection-a',
  regionId: 'region-a',
  instanceId: 'instance-a',
  instanceName: 'Instance A',
  namespace: 'namespace-a',
  group: 'group-a',
  dataId: 'data-a',
  configFormat: 'properties',
  category: 'DATABASE',
  productType: 'MYSQL',
  displayName: 'Connection A',
  endpointSummary: 'database.example.test:3306',
  principalSummary: 'readonly-user',
  secretState: 'AVAILABLE',
  parseStatus: 'PARSED',
  warning: null,
  detailFields: { ro_passwd: '********' },
  allowedRevealFields: ['ro_passwd'],
  allowedCopyFormats: ['READ_ONLY_PROPERTIES'],
};

function deferred<T>() {
  let resolve!: (value: T | PromiseLike<T>) => void;
  let reject!: (reason?: unknown) => void;
  const promise = new Promise<T>((resolvePromise, rejectPromise) => {
    resolve = resolvePromise;
    reject = rejectPromise;
  });
  return { promise, resolve, reject };
}

function secret(value: string): InfrastructureSecretVO {
  return { value, expiresAt: '2026-07-21T10:01:00Z' };
}

function createScheduler() {
  let nextId = 1;
  const timers = new Map<number, { callback: () => void; cancelled: boolean }>();
  return {
    schedule(callback: () => void) {
      const id = nextId++;
      timers.set(id, { callback, cancelled: false });
      return id;
    },
    cancel(handle: unknown) {
      const timer = timers.get(handle as number);
      if (timer) {
        timer.cancelled = true;
      }
    },
    activeCount() {
      return [...timers.values()].filter((timer) => !timer.cancelled).length;
    },
    fireNext() {
      const entry = [...timers.entries()].find(([, timer]) => !timer.cancelled);
      assert.ok(entry, 'expected an active timer');
      const [id, timer] = entry;
      timers.delete(id);
      timer.callback();
    },
  };
}

function createFixture({ snapshotExpired = false, selectConnection = true } = {}) {
  let revealed: Record<string, InfrastructureSecretVO> = {};
  const revealRequests: Array<ReturnType<typeof deferred<InfrastructureSecretVO>>> = [];
  const copyRequests: Array<ReturnType<typeof deferred<InfrastructureSecretVO>>> = [];
  const clipboardRequests: Array<{
    value: string;
    deferred: ReturnType<typeof deferred<void>>;
  }> = [];
  const errors: string[] = [];
  const successes: string[] = [];
  const warnings: string[] = [];
  const scheduler = createScheduler();

  const actions = createConnectionSecretActions({
    revealSecret: () => {
      const request = deferred<InfrastructureSecretVO>();
      revealRequests.push(request);
      return request.promise;
    },
    copySecret: () => {
      const request = deferred<InfrastructureSecretVO>();
      copyRequests.push(request);
      return request.promise;
    },
    // 2026-08-31 兜底契约：writeClipboard 返回 copied（false=浏览器拒绝，走 warning 分支）
    writeClipboard: (value) => {
      const request = deferred<boolean>();
      clipboardRequests.push({ value, deferred: request });
      return request.promise.then(() => true);
    },
    updateRevealed: (update) => {
      revealed = update(revealed);
    },
    showError: (value) => errors.push(value),
    showSuccess: (value) => successes.push(value),
    showWarning: (value) => warnings.push(value),
    now: () => NOW,
    scheduleTimer: (callback) => scheduler.schedule(callback),
    cancelTimer: (handle) => scheduler.cancel(handle),
    canReveal,
    canCopy,
    isSnapshotExpired: () => snapshotExpired,
    isSecretExpired,
    remainingSeconds,
  });
  actions.mount();
  if (selectConnection) {
    actions.selectConnection(connection.connectionId);
  }

  return {
    actions,
    revealRequests,
    copyRequests,
    clipboardRequests,
    errors,
    successes,
    warnings,
    scheduler,
    getRevealed: () => revealed,
  };
}

test('does not request a reveal when the connection snapshot has expired', async () => {
  const fixture = createFixture({ snapshotExpired: true });

  const pending = fixture.actions.reveal(connection, 'ro_passwd');
  const requestCount = fixture.revealRequests.length;
  fixture.revealRequests[0]?.resolve(secret('cleanup-only'));
  await pending;

  assert.equal(requestCount, 0);
  assert.deepEqual(fixture.errors, ['连接信息已过期，请刷新列表后重试']);
});

test('does not request a copy when the connection snapshot has expired', async () => {
  const fixture = createFixture({ snapshotExpired: true });

  const pending = fixture.actions.copy(connection, 'READ_ONLY_PROPERTIES');
  const requestCount = fixture.copyRequests.length;
  if (fixture.copyRequests[0]) {
    fixture.copyRequests[0].resolve(secret('cleanup-only'));
    await waitFor(() => fixture.clipboardRequests.length === 1);
    fixture.clipboardRequests[0].deferred.resolve();
  }
  await pending;

  assert.equal(requestCount, 0);
  assert.equal(fixture.clipboardRequests.length, 0);
  assert.deepEqual(fixture.errors, ['连接信息已过期，请刷新列表后重试']);
});

async function waitFor(condition: () => boolean) {
  for (let attempt = 0; attempt < 10 && !condition(); attempt += 1) {
    await Promise.resolve();
  }
  assert.equal(condition(), true, 'asynchronous boundary was not reached');
}

const pendingRevealInvalidations = [
  {
    name: 'switching rows',
    invalidate: (fixture: ReturnType<typeof createFixture>) => {
      fixture.actions.selectConnection('connection-b');
    },
  },
  {
    name: 'closing the Drawer',
    invalidate: (fixture: ReturnType<typeof createFixture>) => {
      fixture.actions.closeDrawer();
    },
  },
  {
    name: 'unmounting',
    invalidate: (fixture: ReturnType<typeof createFixture>) => {
      fixture.actions.unmount();
    },
  },
];

for (const scenario of pendingRevealInvalidations) {
  test(`does not reveal or notify when a pending reveal resolves after ${scenario.name}`, async () => {
    const fixture = createFixture();
    const pending = fixture.actions.reveal(connection, 'ro_passwd');

    scenario.invalidate(fixture);
    fixture.revealRequests[0].resolve(secret('must-not-appear'));
    await pending;

    assert.deepEqual(fixture.getRevealed(), {});
    assert.deepEqual(fixture.errors, []);
  });

  test(`does not notify when a pending reveal rejects after ${scenario.name}`, async () => {
    const fixture = createFixture();
    const pending = fixture.actions.reveal(connection, 'ro_passwd');

    scenario.invalidate(fixture);
    fixture.revealRequests[0].reject(new Error('synthetic failure'));
    await pending;

    assert.deepEqual(fixture.getRevealed(), {});
    assert.deepEqual(fixture.errors, []);
  });
}

test('does not write the clipboard when a pending copy resolves after invalidation', async () => {
  const fixture = createFixture();
  const pending = fixture.actions.copy(connection, 'READ_ONLY_PROPERTIES');

  fixture.actions.changeFilter();
  fixture.copyRequests[0].resolve(secret('must-not-copy'));
  await Promise.resolve();
  await Promise.resolve();
  fixture.clipboardRequests[0]?.deferred.resolve();
  await pending;

  assert.equal(fixture.clipboardRequests.length, 0);
  assert.deepEqual(fixture.successes, []);
  assert.deepEqual(fixture.errors, []);
});

test('does not report success when clipboard writing resolves after invalidation', async () => {
  const fixture = createFixture();
  const pending = fixture.actions.copy(connection, 'READ_ONLY_PROPERTIES');
  fixture.copyRequests[0].resolve(secret('copy-once'));
  await waitFor(() => fixture.clipboardRequests.length === 1);

  fixture.actions.closeDrawer();
  fixture.clipboardRequests[0].deferred.resolve();
  await pending;

  assert.deepEqual(fixture.successes, []);
  assert.deepEqual(fixture.errors, []);
});

test('does not report failure when clipboard writing rejects after invalidation', async () => {
  const fixture = createFixture();
  const pending = fixture.actions.copy(connection, 'READ_ONLY_PROPERTIES');
  fixture.copyRequests[0].resolve(secret('copy-once'));
  await waitFor(() => fixture.clipboardRequests.length === 1);

  fixture.actions.unmount();
  fixture.clipboardRequests[0].deferred.reject(new Error('synthetic clipboard failure'));
  await pending;

  assert.deepEqual(fixture.successes, []);
  assert.deepEqual(fixture.errors, []);
});

test('restores the mask and removes the timer when a revealed secret expires', async () => {
  const fixture = createFixture();
  const pending = fixture.actions.reveal(connection, 'ro_passwd');
  fixture.revealRequests[0].resolve(secret('visible-until-expiry'));
  await pending;

  assert.equal(fixture.getRevealed().ro_passwd?.value, 'visible-until-expiry');
  assert.equal(fixture.scheduler.activeCount(), 1);
  fixture.scheduler.fireNext();

  assert.deepEqual(fixture.getRevealed(), {});
  assert.equal(fixture.scheduler.activeCount(), 0);
});

const revealedSecretInvalidations = [
  {
    name: 'refreshing the list',
    invalidate: (fixture: ReturnType<typeof createFixture>) => fixture.actions.refreshList(),
  },
  {
    name: 'changing a filter',
    invalidate: (fixture: ReturnType<typeof createFixture>) => fixture.actions.changeFilter(),
  },
  {
    name: 'closing the Drawer',
    invalidate: (fixture: ReturnType<typeof createFixture>) => fixture.actions.closeDrawer(),
  },
];

for (const scenario of revealedSecretInvalidations) {
  test(`restores the mask and cancels the timer when ${scenario.name}`, async () => {
    const fixture = createFixture();
    const pending = fixture.actions.reveal(connection, 'ro_passwd');
    fixture.revealRequests[0].resolve(secret('visible-briefly'));
    await pending;
    assert.equal(fixture.scheduler.activeCount(), 1);

    scenario.invalidate(fixture);

    assert.deepEqual(fixture.getRevealed(), {});
    assert.equal(fixture.scheduler.activeCount(), 0);
  });
}

test('requests a fresh backend value for every copy command', async () => {
  const fixture = createFixture();

  const first = fixture.actions.copy(connection, 'READ_ONLY_PROPERTIES');
  fixture.copyRequests[0].resolve(secret('first-copy'));
  await waitFor(() => fixture.clipboardRequests.length === 1);
  fixture.clipboardRequests[0].deferred.resolve();
  await first;

  const second = fixture.actions.copy(connection, 'READ_ONLY_PROPERTIES');
  fixture.copyRequests[1].resolve(secret('second-copy'));
  await waitFor(() => fixture.clipboardRequests.length === 2);
  fixture.clipboardRequests[1].deferred.resolve();
  await second;

  assert.equal(fixture.copyRequests.length, 2);
  assert.deepEqual(
    fixture.clipboardRequests.map((request) => request.value),
    ['first-copy', 'second-copy'],
  );
});

test('copies directly from a table row without opening the detail drawer first', async () => {
  const fixture = createFixture({ selectConnection: false });

  const pending = fixture.actions.copy(connection, 'READ_ONLY_PROPERTIES');
  fixture.copyRequests[0].resolve(secret('table-row-copy'));
  await waitFor(() => fixture.clipboardRequests.length === 1);
  fixture.clipboardRequests[0].deferred.resolve();
  await pending;

  assert.deepEqual(
    fixture.clipboardRequests.map((request) => request.value),
    ['table-row-copy'],
  );
  assert.equal(fixture.successes.length, 1);
  assert.deepEqual(fixture.errors, []);
});

test('separates copy success from clipboard hygiene warning', async () => {
  const fixture = createFixture({ selectConnection: false });

  const pending = fixture.actions.copy(connection, 'READ_ONLY_PROPERTIES');
  fixture.copyRequests[0].resolve(secret('split-notice'));
  await waitFor(() => fixture.clipboardRequests.length === 1);
  fixture.clipboardRequests[0].deferred.resolve();
  await pending;

  assert.equal(fixture.successes.length, 1);
  assert.ok(fixture.successes[0].includes('已复制'));
  assert.ok(!fixture.successes[0].includes('剪贴板'));
  assert.equal(fixture.warnings.length, 1);
  assert.ok(fixture.warnings[0].includes('剪贴板'));
});

test('reveal failure surfaces the sanitized backend message', async () => {
  const fixture = createFixture();
  const pending = fixture.actions.reveal(connection, 'ro_passwd');
  fixture.revealRequests[0]?.reject(
    Object.assign(new Error('只读凭据已过期，请重新验证'), { name: 'ApiError' }),
  );
  await pending;
  assert.deepEqual(fixture.errors, ['只读凭据已过期，请重新验证']);
});

test('reveal failure falls back for raw axios network wording', async () => {
  const fixture = createFixture();
  const pending = fixture.actions.reveal(connection, 'ro_passwd');
  fixture.revealRequests[0]?.reject(
    Object.assign(new Error('timeout of 15000ms exceeded'), { name: 'ApiError' }),
  );
  await pending;
  assert.deepEqual(fixture.errors, ['敏感信息显示失败']);
});

test('copy failure surfaces the sanitized backend message', async () => {
  const fixture = createFixture();
  const pending = fixture.actions.copy(connection, 'READ_ONLY_PROPERTIES');
  fixture.copyRequests[0]?.reject(
    Object.assign(new Error('当前账号无复制权限'), { name: 'ApiError' }),
  );
  await pending;
  assert.deepEqual(fixture.errors, ['当前账号无复制权限']);
});

test('hide discards the revealed value and cancels its TTL timer immediately', async () => {
  const fixture = createFixture();
  const pending = fixture.actions.reveal(connection, 'ro_passwd');
  fixture.revealRequests[0]?.resolve(secret('to-be-hidden'));
  await pending;
  assert.equal(fixture.getRevealed().ro_passwd?.value, 'to-be-hidden');
  fixture.actions.hide('ro_passwd');
  assert.equal(fixture.getRevealed().ro_passwd, undefined);
  assert.equal(fixture.scheduler.activeCount(), 0);
});
}

// ── 原 secretVisibility.test.ts ────────────────────────────
{
const NOW = Date.parse('2026-07-21T10:00:00Z');

const nullableConnection: InfrastructureConnectionVO = {
  connectionId: 'synthetic-connection',
  regionId: 'synthetic-region',
  instanceId: 'synthetic-instance',
  instanceName: 'Synthetic instance',
  namespace: 'synthetic-namespace',
  group: 'synthetic-group',
  dataId: 'synthetic-data-id',
  configFormat: 'properties',
  category: 'synthetic-category',
  productType: 'synthetic-product',
  displayName: 'Synthetic connection',
  endpointSummary: null,
  principalSummary: null,
  secretState: 'MISSING',
  parseStatus: 'PARSED',
  warning: null,
  detailFields: {},
  allowedRevealFields: [],
  allowedCopyFormats: [],
};

test('accepts nullable backend summary fields in the connection contract', () => {
  assert.deepEqual(
    [nullableConnection.endpointSummary, nullableConnection.principalSummary, nullableConnection.warning],
    [null, null, null],
  );
});

test('uses exactly eight bullet characters for every masked secret', () => {
  assert.equal(MASKED_SECRET, '••••••••');
  assert.equal(Array.from(MASKED_SECRET).length, 8);
});

test('calculates remaining seconds from an injected current time', () => {
  assert.equal(remainingSeconds('2026-07-21T10:00:30Z', NOW), 30);
});

test('treats a secret expiring at the current time as expired', () => {
  assert.equal(isSecretExpired('2026-07-21T10:00:00Z', NOW), true);
});

test('fails closed for an invalid backend expiry timestamp', () => {
  assert.deepEqual(
    {
      expired: isSecretExpired('invalid-timestamp', NOW),
      remaining: remainingSeconds('invalid-timestamp', NOW),
    },
    { expired: true, remaining: 0 },
  );
});

test('fails closed for a non-finite injected current time', () => {
  assert.deepEqual(
    {
      expired: isSecretExpired('2026-07-21T10:00:30Z', Number.NaN),
      remaining: remainingSeconds('2026-07-21T10:00:30Z', Number.NaN),
    },
    { expired: true, remaining: 0 },
  );
});

test('clamps negative remaining time to zero', () => {
  assert.equal(remainingSeconds('2026-07-21T09:59:59Z', NOW), 0);
});

test('rounds a positive sub-second remainder up to one second', () => {
  assert.equal(remainingSeconds('2026-07-21T10:00:00.001Z', NOW), 1);
});
}
