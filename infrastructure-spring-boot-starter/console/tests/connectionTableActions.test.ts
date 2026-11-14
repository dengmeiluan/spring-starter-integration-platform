import assert from 'node:assert/strict';
import test from 'node:test';
import type { InfrastructureConnectionVO } from '../src/api/infrastructure.ts';
import {
  DEFAULT_CONNECTION_COPY_FIELDS,
  connectionCopyFieldOptions,
  buildSafeConnectionFieldCopy,
} from '../src/features/connections/connectionTableActions.ts';

const connection = (
  overrides: Partial<InfrastructureConnectionVO> = {},
): InfrastructureConnectionVO => ({
  connectionId: 'connection-a',
  regionId: 'cn-shanghai',
  instanceId: 'instance-a',
  instanceName: '实例 A',
  namespace: 'namespace-a',
  group: 'DEFAULT_GROUP',
  dataId: 'orders.properties',
  configFormat: 'properties',
  category: 'MIDDLEWARE',
  productType: 'MYSQL',
  displayName: '订单库',
  endpointSummary: 'db.example.test:3306',
  principalSummary: 'readonly',
  secretState: 'AVAILABLE',
  parseStatus: 'SUCCESS',
  warning: null,
  detailFields: {},
  allowedRevealFields: [],
  allowedCopyFormats: [],
  environment: 'uat',
  providerType: 'ALIYUN_MSE',
  nacosServerAddress: 'https://nacos.example.test',
  namespaceId: 'namespace-id',
  namespaceName: '测试命名空间',
  architectureType: 'DATABASE',
  accessMode: 'READ_WRITE',
  connectivityStatus: 'REACHABLE',
  reasonCode: null,
  lastVerifiedAt: null,
  latencyMs: null,
  snapshotVersion: 'snapshot-1',
  sourceUpdatedAt: '2026-07-28T00:00:00Z',
  stale: false,
  allowedExportFormats: [],
  allowedActions: [],
  ...overrides,
});

test('offers one safe field list for row and batch copy', () => {
  const options = connectionCopyFieldOptions();
  assert.deepEqual(options.map((item) => item.value), DEFAULT_CONNECTION_COPY_FIELDS);
  assert.ok(options.some((item) => item.value === 'dataId' && item.label === 'Data ID'));
  assert.ok(options.every((item) => !item.value.toLowerCase().includes('password')));
});

test('copies one selected field as a clean column without secrets', () => {
  const result = buildSafeConnectionFieldCopy([
    connection(),
    connection({ connectionId: 'connection-b', dataId: 'payments.properties' }),
  ], ['dataId']);

  assert.equal(result.copiedCount, 2);
  assert.equal(result.excludedCount, 0);
  assert.equal(result.text, 'orders.properties\npayments.properties');
  assert.equal(result.text.includes('password'), false);
});

test('copies multiple selected fields as tab-separated rows and excludes empty rows', () => {
  const result = buildSafeConnectionFieldCopy([
    connection(),
    connection({
      connectionId: 'connection-b',
      displayName: null,
      dataId: null,
      endpointSummary: null,
      principalSummary: null,
      group: null,
    }),
  ], ['displayName', 'endpointSummary', 'dataId']);

  assert.equal(result.copiedCount, 1);
  assert.equal(result.excludedCount, 1);
  assert.equal(result.text, '连接名称\t安全端点\tData ID\n订单库\tdb.example.test:3306\torders.properties');
});

test('row copy never includes masked or secret detail fields', () => {
  const result = buildSafeConnectionFieldCopy([
    connection({
      detailFields: { password: 'top-secret', token: 'token-value' },
      principalSummary: 'readonly',
    }),
  ], DEFAULT_CONNECTION_COPY_FIELDS);

  assert.equal(result.text.includes('top-secret'), false);
  assert.equal(result.text.includes('token-value'), false);
  assert.equal(result.text.includes('password'), false);
  assert.equal(result.text.includes('readonly'), true);
});
