// connectionSelectionTests：域合并测试文件。成员为原测试文件整块收录（裸块作用域隔离，
// 顶层 const/function 互不可见——与单文件时代语义一致）。合并由脚本生成，
// 改动请改到成员块内并保持「原 X」标记可追溯。
import assert from 'node:assert/strict';
import test from 'node:test';
import { connectionSelectionReducer, emptyConnectionSelection, frozenSelectionDroppedBySnapshot, selectedConnectionCount } from '../src/features/connections/connectionSelection.ts';
import { CONNECTION_TEMPLATE_TARGETS, DEFAULT_CONNECTION_TEMPLATE, canClaimNativeImport, connectionTemplateSelectOptions, connectionTemplateTargetById, connectionTemplateTargetsForConnection, connectionTemplateLabel, templateCompatibilityDescription, templateCompatibilityLabel } from '../src/features/connections/connectionTemplateView.ts';
import type { InfrastructureConnectionVO } from '../src/api/infrastructure.ts';
import { accessColor, connectivityColor, copyLabel, credentialStatusColor, facetSelectOptions, revealLabel, selectOptions, statusColor } from '../src/features/connections/connectionPagePresentation.ts';

// ── 原 connectionSelection.test.ts ────────────────────────────
{
test('select page deduplicates stable connection ids without mutating prior state', () => {
  const initial = emptyConnectionSelection();
  const first = connectionSelectionReducer(initial, {
    type: 'SELECT_PAGE',
    connectionIds: ['connection-a', 'connection-a', 'connection-b', ''],
  });
  const second = connectionSelectionReducer(first, {
    type: 'SELECT_PAGE',
    connectionIds: ['connection-b', 'connection-c'],
  });

  assert.deepEqual(initial, { mode: 'EXPLICIT_IDS', connectionIds: [] });
  assert.deepEqual(first, {
    mode: 'EXPLICIT_IDS',
    connectionIds: ['connection-a', 'connection-b'],
  });
  assert.deepEqual(second, {
    mode: 'EXPLICIT_IDS',
    connectionIds: ['connection-a', 'connection-b', 'connection-c'],
  });
});

test('select all filtered results freezes filter arrays and snapshot identity', () => {
  const filter = {
    environments: ['uat'],
    productTypes: ['MYSQL'],
    keyword: 'orders',
  };
  const selected = connectionSelectionReducer(emptyConnectionSelection(), {
    type: 'SELECT_FILTER_ALL',
    filter,
    snapshotVersion: 'snapshot-1',
    matchedCount: 42,
  });

  filter.environments.push('prod');
  filter.keyword = 'changed';

  assert.deepEqual(selected, {
    mode: 'FILTER_ALL',
    filter: {
      environments: ['uat'],
      productTypes: ['MYSQL'],
      keyword: 'orders',
    },
    excludedIds: [],
    snapshotVersion: 'snapshot-1',
    matchedCount: 42,
  });
  assert.equal(selectedConnectionCount(selected), 42);
});

test('deselect and reselect under filter-all update only the exclusion set', () => {
  const selected = connectionSelectionReducer(emptyConnectionSelection(), {
    type: 'SELECT_FILTER_ALL',
    filter: { environments: ['uat'] },
    snapshotVersion: 'snapshot-1',
    matchedCount: 3,
  });
  const excluded = connectionSelectionReducer(selected, {
    type: 'TOGGLE_ONE', connectionId: 'connection-b', selected: false,
  });
  const duplicateExclusion = connectionSelectionReducer(excluded, {
    type: 'TOGGLE_ONE', connectionId: 'connection-b', selected: false,
  });
  const restored = connectionSelectionReducer(duplicateExclusion, {
    type: 'TOGGLE_ONE', connectionId: 'connection-b', selected: true,
  });

  assert.deepEqual(excluded.mode === 'FILTER_ALL' ? excluded.excludedIds : [], ['connection-b']);
  assert.deepEqual(duplicateExclusion, excluded);
  assert.equal(selectedConnectionCount(excluded), 2);
  assert.deepEqual(restored, selected);
});

test('snapshot change clears filter-all but leaves explicit selection untouched', () => {
  const filterAll = connectionSelectionReducer(emptyConnectionSelection(), {
    type: 'SELECT_FILTER_ALL',
    filter: { providerTypes: ['ALIYUN_MSE'] },
    snapshotVersion: 'snapshot-1',
    matchedCount: 8,
  });
  const sameSnapshot = connectionSelectionReducer(filterAll, {
    type: 'SNAPSHOT_CHANGED', snapshotVersion: 'snapshot-1',
  });
  const changedSnapshot = connectionSelectionReducer(filterAll, {
    type: 'SNAPSHOT_CHANGED', snapshotVersion: 'snapshot-2',
  });
  const explicit = connectionSelectionReducer(emptyConnectionSelection(), {
    type: 'TOGGLE_ONE', connectionId: 'connection-a', selected: true,
  });

  assert.deepEqual(sameSnapshot, filterAll);
  assert.deepEqual(changedSnapshot, emptyConnectionSelection());
  assert.deepEqual(connectionSelectionReducer(explicit, {
    type: 'SNAPSHOT_CHANGED', snapshotVersion: 'snapshot-2',
  }), explicit);
});

test('clear always returns a fresh empty explicit selection', () => {
  const selected = connectionSelectionReducer(emptyConnectionSelection(), {
    type: 'SELECT_FILTER_ALL',
    filter: { accessModes: ['READ_ONLY'] },
    snapshotVersion: 'snapshot-1',
    matchedCount: 6,
  });

  assert.deepEqual(connectionSelectionReducer(selected, { type: 'CLEAR' }), {
    mode: 'EXPLICIT_IDS', connectionIds: [],
  });
});

test('a frozen filter range that a new snapshot drops is reported, not lost in silence', () => {
  // Observed in the browser: 483 rows frozen as “已冻结筛选范围” vanished from the batch bar
  // the moment a refresh landed, while the user was still picking export targets.
  const frozen = connectionSelectionReducer(emptyConnectionSelection(), {
    type: 'SELECT_FILTER_ALL',
    filter: { environments: ['qa'] },
    snapshotVersion: 'snapshot-1',
    matchedCount: 483,
  });

  assert.equal(frozenSelectionDroppedBySnapshot(frozen, 'snapshot-2'), true);
  assert.equal(
    selectedConnectionCount(connectionSelectionReducer(frozen, {
      type: 'SNAPSHOT_CHANGED', snapshotVersion: 'snapshot-2',
    })),
    0,
  );
});

test('an unchanged snapshot or an explicit selection never raises a false loss warning', () => {
  const frozen = connectionSelectionReducer(emptyConnectionSelection(), {
    type: 'SELECT_FILTER_ALL',
    filter: {},
    snapshotVersion: 'snapshot-1',
    matchedCount: 12,
  });
  const explicit = connectionSelectionReducer(emptyConnectionSelection(), {
    type: 'SELECT_PAGE',
    connectionIds: ['connection-a'],
  });

  assert.equal(frozenSelectionDroppedBySnapshot(frozen, 'snapshot-1'), false);
  assert.equal(frozenSelectionDroppedBySnapshot(explicit, 'snapshot-2'), false);
  assert.equal(
    frozenSelectionDroppedBySnapshot(emptyConnectionSelection(), 'snapshot-2'),
    false,
  );
});

test('a frozen range fully excluded by hand is already empty, so it reports no loss', () => {
  let selection = connectionSelectionReducer(emptyConnectionSelection(), {
    type: 'SELECT_FILTER_ALL',
    filter: {},
    snapshotVersion: 'snapshot-1',
    matchedCount: 1,
  });
  selection = connectionSelectionReducer(selection, {
    type: 'TOGGLE_ONE', connectionId: 'connection-a', selected: false,
  });

  assert.equal(selectedConnectionCount(selection), 0);
  assert.equal(frozenSelectionDroppedBySnapshot(selection, 'snapshot-2'), false);
});
}

// ── 原 connectionTemplateView.test.ts ────────────────────────────
{
test('uses Spring Boot 2.3.12 Properties as the default connection template', () => {
  assert.deepEqual(DEFAULT_CONNECTION_TEMPLATE, {
    productType: 'NACOS',
    stack: 'SPRING_BOOT',
    stackVersion: '2.3.12.RELEASE',
    outputFormat: 'PROPERTIES',
    credentialMode: 'ENV_REFERENCE',
  });
  assert.equal(
    connectionTemplateLabel(DEFAULT_CONNECTION_TEMPLATE),
    'Spring Boot 2.3.12 / Properties',
  );
});

test('labels database and Nacos properties templates without conflating their products', () => {
  assert.equal(connectionTemplateLabel({
    productType: 'NACOS',
    stack: 'SPRING_BOOT',
    stackVersion: '2.3.12.RELEASE',
    outputFormat: 'PROPERTIES',
    credentialMode: 'ENV_REFERENCE',
  }), 'Spring Boot 2.3.12 / Properties');
  assert.equal(connectionTemplateLabel({
    productType: 'DATABASE',
    stack: 'SPRING_BOOT',
    stackVersion: '2.3.12.RELEASE',
    outputFormat: 'PROPERTIES',
    credentialMode: 'ENV_REFERENCE',
  }), 'JDBC / Properties');
  assert.equal(connectionTemplateLabel({
    productType: 'DATABASE',
    stack: 'SPRING_BOOT',
    stackVersion: 'ANY',
    outputFormat: 'YAML',
    credentialMode: 'ENV_REFERENCE',
  }), 'JDBC / YAML');
});

test('maps backend compatibility levels without overstating import support', () => {
  assert.equal(templateCompatibilityLabel('NATIVE_TEMPLATE'), '原生模板');
  assert.equal(templateCompatibilityLabel('VALIDATED_IMPORT'), '已验证导入');
  assert.equal(templateCompatibilityLabel('ASSISTED_COPY'), '辅助复制');
  assert.equal(templateCompatibilityLabel('UNSUPPORTED'), '暂不支持');

  assert.equal(canClaimNativeImport('NATIVE_TEMPLATE'), true);
  assert.equal(canClaimNativeImport('VALIDATED_IMPORT'), true);
  assert.equal(canClaimNativeImport('ASSISTED_COPY'), false);
  assert.equal(canClaimNativeImport('UNSUPPORTED'), false);
  assert.doesNotMatch(
    templateCompatibilityDescription('ASSISTED_COPY'),
    /一键|原生导入/,
  );
});

const connection = (
  overrides: Partial<InfrastructureConnectionVO> = {},
): InfrastructureConnectionVO => ({
  connectionId: 'connection-a', regionId: 'region-a', instanceId: 'instance-a',
  instanceName: 'Instance A', namespace: 'qa', group: 'DEFAULT_GROUP',
  dataId: 'mysql_conn.properties', configFormat: 'properties', category: 'DATABASE',
  productType: 'MYSQL', displayName: 'MySQL A', endpointSummary: 'db.example.test:3306',
  principalSummary: 'readonly', secretState: 'AVAILABLE', parseStatus: 'SUCCESS',
  warning: null, detailFields: {}, allowedRevealFields: [], allowedCopyFormats: [],
  environment: 'qa', providerType: 'ALIYUN_MSE',
  nacosServerAddress: 'https://nacos.example.test', namespaceId: 'qa', namespaceName: 'QA',
  architectureType: 'DATABASE', accessMode: 'READ_ONLY', connectivityStatus: 'REACHABLE',
  reasonCode: null, lastVerifiedAt: null, latencyMs: null, snapshotVersion: 'snapshot-a',
  sourceUpdatedAt: null, stale: false, allowedExportFormats: ['SAFE_METADATA_JSON'],
  allowedActions: ['EXPORT_SAFE_METADATA'], ...overrides,
});

test('offers explicit framework, language, and desktop-tool targets', () => {
  const labels = CONNECTION_TEMPLATE_TARGETS.map((target) => target.label);
  for (const label of [
    'Spring Boot 2.3.12 / Properties', 'Python / SQLAlchemy', 'DataGrip',
    'DBeaver', 'Navicat', 'Redis Desktop', 'Elasticsearch Desktop',
    'Kafka Client / Properties', 'RocketMQ Client / Properties',
  ]) {
    assert.ok(labels.includes(label), `missing template target ${label}`);
  }
  assert.ok(connectionTemplateSelectOptions().length >= 5);
});

test('filters single-record target tools by product while keeping Nacos source templates', () => {
  const mysqlTargets = connectionTemplateTargetsForConnection(connection());
  assert.ok(mysqlTargets.some((target) => target.id === 'datagrip-assisted'));
  assert.ok(mysqlTargets.some((target) => target.id === 'spring-boot-2.3-properties'));
  assert.ok(!mysqlTargets.some((target) => target.id === 'redis-desktop-assisted'));

  const redisTargets = connectionTemplateTargetsForConnection(connection({
    productType: 'REDIS', architectureType: 'CACHE', dataId: 'redis_conn.properties',
  }));
  assert.ok(redisTargets.some((target) => target.id === 'redis-desktop-assisted'));
  assert.ok(!redisTargets.some((target) => target.id === 'datagrip-assisted'));
});

test('resolves the selected option back to the exact backend template key', () => {
  assert.deepEqual(
    connectionTemplateTargetById('datagrip-assisted')?.key,
    {
      productType: 'DATABASE', stack: 'DATAGRIP', stackVersion: 'VERSION_PENDING',
      outputFormat: 'FIELD_MAP', credentialMode: 'ENV_REFERENCE',
    },
  );
  assert.equal(connectionTemplateTargetById('missing-target'), undefined);
});
}

// ── 原 connectionPagePresentation.test.ts ────────────────────────────
{
// @ts-expect-error Node's native TypeScript test runner requires the explicit extension.

test('selectOptions maps values with optional labeler', () => {
  // 2026-11-21 视觉小刀随迁：option 补原生 title（=label 全值），窄下拉截断可悬停看全
  assert.deepEqual(selectOptions(['a', 'b']), [
    { label: 'a', value: 'a', title: 'a' },
    { label: 'b', value: 'b', title: 'b' },
  ]);
  assert.deepEqual(selectOptions(['a'], (v) => v.toUpperCase()), [{ label: 'A', value: 'a', title: 'A' }]);
});

test('facetSelectOptions shows server counts when present, falls back to enum', () => {
  assert.deepEqual(facetSelectOptions({ x: 2 }, ['y']), [{ label: 'x (2)', value: 'x', title: 'x (2)' }]);
  assert.deepEqual(facetSelectOptions(undefined, ['y']), [{ label: 'y', value: 'y', title: 'y' }]);
});

test('color helpers map statuses to antd tones', () => {
  assert.equal(statusColor('SUCCESS'), 'success');
  assert.equal(statusColor('ERROR'), 'warning');
  assert.equal(connectivityColor('REACHABLE'), 'success');
  assert.equal(connectivityColor('UNREACHABLE'), 'error');
  assert.equal(accessColor('QUERY_ONLY'), 'cyan');
  assert.equal(credentialStatusColor('ACTIONABLE'), 'success');
  assert.equal(credentialStatusColor('PENDING_PROOF'), 'processing');
});

test('reveal/copy labels map known fields and fall back verbatim', () => {
  assert.equal(revealLabel('password'), '显示密码');
  assert.equal(revealLabel('custom'), '显示 custom');
  assert.equal(copyLabel('CONNECTION_URL'), '复制连接地址');
  assert.equal(copyLabel('X'), '复制 X');
});
}
