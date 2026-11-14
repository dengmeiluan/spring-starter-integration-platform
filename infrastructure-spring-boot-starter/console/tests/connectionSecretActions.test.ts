import assert from 'node:assert/strict';
import test from 'node:test';
import type {
  InfrastructureConnectionVO,
  InfrastructureSecretVO,
} from '../src/api/infrastructure.ts';
import { createConnectionSecretActions } from '../src/features/connections/connectionSecretActions.ts';
import { canCopy, canReveal } from '../src/features/connections/connectionsView.ts';
import { isSecretExpired, remainingSeconds } from '../src/pages/secretVisibility.ts';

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
