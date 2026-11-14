import assert from 'node:assert/strict';
import test from 'node:test';

import {
  buildInfrastructureSelectionRequest,
  defaultCheckedExportConnectionIds,
  defaultCheckedExportFormatKeys,
  infrastructureExportFailureText,
  infrastructureExportSuccessText,
  infrastructurePreflightSummary,
  isDefaultUncheckedExportConnection,
  isDefaultUncheckedExportFormat,
  saveInfrastructureExport,
  summarizeInfrastructurePreflightReasons,
} from '../src/features/connections/connectionExportWorkflow.ts';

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
