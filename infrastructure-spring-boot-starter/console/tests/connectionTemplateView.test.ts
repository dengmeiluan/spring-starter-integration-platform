import assert from 'node:assert/strict';
import test from 'node:test';

import {
  CONNECTION_TEMPLATE_TARGETS,
  DEFAULT_CONNECTION_TEMPLATE,
  canClaimNativeImport,
  connectionTemplateSelectOptions,
  connectionTemplateTargetById,
  connectionTemplateTargetsForConnection,
  connectionTemplateLabel,
  templateCompatibilityDescription,
  templateCompatibilityLabel,
} from '../src/features/connections/connectionTemplateView.ts';
import type { InfrastructureConnectionVO } from '../src/api/infrastructure.ts';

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
