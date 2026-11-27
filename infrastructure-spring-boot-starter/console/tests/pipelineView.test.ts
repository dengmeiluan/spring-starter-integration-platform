/**
 * 「接入链路」五段判定与聚合的契约测试（2026-11-27）。
 * 判定口径全部在 pipelineView.ts；本文件把每个状态分支钉死。
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
  classify, summarizeStages, applyFilters, matchScan, toPipelineRow, scanVerdict, lifecycleOf,
} from '../src/features/pipeline/pipelineView.ts';

const goodConn = {
  connectionId: 'c1', displayName: 'mysql_a', environment: 'qa', productType: 'MYSQL',
  instanceId: 'ins-1', instanceName: 'qa-inst', namespaceId: 'qa', dataId: 'a.properties',
  parseStatus: 'SUCCESS', connectivityStatus: 'AVAILABLE', healthState: 'HEALTHY',
  resourceCount: 12, lastVerifiedAt: '2026-11-27T06:00:00Z',
};

test('五段全绿：SUCCESS + AVAILABLE + 资源>0', () => {
  const s = classify(goodConn, { scanStatus: 'SUCCESS', errorCode: null });
  assert.deepEqual(Object.fromEntries(Object.entries(s).map(([k, v]) => [k, v.status])), {
    instance: 'ok', namespace: 'ok', config: 'ok', connect: 'ok', resource: 'ok',
  });
});

test('缺实例与缺命名空间是「未知」而不是失败', () => {
  const s = classify({ ...goodConn, instanceId: null, instanceName: '' , namespaceId: null, namespaceName: null }, null);
  assert.equal(s.instance.status, 'unknown');
  assert.equal(s.instance.label, '缺实例');
  assert.equal(s.namespace.status, 'unknown');
});

test('METADATA_ONLY 是配置段告警，不是成功', () => {
  const s = classify({ ...goodConn, parseStatus: 'METADATA_ONLY' }, null);
  assert.equal(s.config.status, 'warn');
  assert.match(s.config.detail, /缺端点\/凭据/);
});

test('UNREACHABLE 是连接段失败且带原因码', () => {
  const s = classify({ ...goodConn, connectivityStatus: 'UNREACHABLE', healthState: 'DEGRADED', reasonCode: 'TARGET_UNREACHABLE' }, null);
  assert.equal(s.connect.status, 'fail');
  assert.match(s.connect.detail, /TARGET_UNREACHABLE/);
});

test('NOT_VERIFIED/缺失是未知（灰），不是失败', () => {
  const s = classify({ ...goodConn, connectivityStatus: 'NOT_VERIFIED' }, null);
  assert.equal(s.connect.status, 'unknown');
  assert.equal(s.connect.label, '未验证');
});

test('资源数 null + 扫描不可达 → 资源段失败；null + 无扫描 → 未知', () => {
  const failed = classify({ ...goodConn, resourceCount: null }, { scanStatus: 'FAILED', errorCode: 'SOURCE_UNREACHABLE' });
  assert.equal(failed.resource.status, 'fail');
  assert.equal(failed.resource.label, '扫描不可达');
  const unknown = classify({ ...goodConn, resourceCount: null }, null);
  assert.equal(unknown.resource.status, 'unknown');
});

test('资源数 0 是告警（确实没有）、扫描 FAILED 时升为失败', () => {
  assert.equal(classify({ ...goodConn, resourceCount: 0 }, { scanStatus: 'SUCCESS' }).resource.status, 'warn');
  assert.equal(classify({ ...goodConn, resourceCount: 0 }, { scanStatus: 'FAILED', errorCode: 'SOURCE_TIMEOUT' }).resource.status, 'fail');
});

test('SOURCE_DISABLED 是「未启用」灰色，不算失败', () => {
  const s = scanVerdict({ scanStatus: 'PARTIAL', errorCode: 'SOURCE_DISABLED' });
  assert.equal(s.status, 'unknown');
  assert.equal(s.label, '未启用');
});

test('阶段漏斗计数正确', () => {
  const rows = [
    toPipelineRow(goodConn, null),
    toPipelineRow({ ...goodConn, displayName: 'mysql_b', connectivityStatus: 'UNREACHABLE', resourceCount: null }, { scanStatus: 'FAILED', errorCode: 'SOURCE_UNREACHABLE' }),
    toPipelineRow({ ...goodConn, displayName: 'mysql_c', parseStatus: 'METADATA_ONLY' }, null),
  ];
  const sum = summarizeStages(rows);
  const by = Object.fromEntries(sum.map((s) => [s.key, s]));
  assert.equal(by.connect.ok, 2);
  assert.equal(by.connect.fail, 1);
  assert.equal(by.connect.unknown, 0);
  assert.equal(by.config.warn, 1);
  assert.equal(by.resource.fail, 1);
});

test('筛选：只看某阶段缺口 / 只看有缺口 / 关键词', () => {
  const rows = [
    toPipelineRow(goodConn, null),
    toPipelineRow({ ...goodConn, connectionId: 'c2', displayName: 'redis_x', productType: 'REDIS', connectivityStatus: 'UNREACHABLE' }, null),
  ];
  assert.equal(applyFilters(rows, { stage: 'connect' }).length, 1);
  assert.equal(applyFilters(rows, { onlyGaps: true }).length, 1);
  assert.equal(applyFilters(rows, { keyword: 'redis' }).length, 1);
  assert.equal(applyFilters(rows, { environments: ['uat'] }).length, 0);
});

test('扫描匹配：产品+环境+实例名，同键取最近一次尝试', () => {
  const sources = [
    { productType: 'MYSQL', environment: 'qa', instanceName: 'qa-inst', lastAttemptAt: '2026-11-27T05:00:00Z', errorCode: 'SOURCE_TIMEOUT' },
    { productType: 'MYSQL', environment: 'qa', instanceName: 'qa-inst', lastAttemptAt: '2026-11-27T06:00:00Z', errorCode: null, scanStatus: 'SUCCESS' },
    { productType: 'MYSQL', environment: 'qa', instanceName: 'other-inst', lastAttemptAt: '2026-11-27T07:00:00Z', errorCode: 'SOURCE_UNREACHABLE' },
  ];
  const hit = matchScan({ productType: 'MYSQL', environment: 'qa', instanceName: 'qa-inst' }, sources);
  assert.equal(hit.scanStatus, 'SUCCESS');
  assert.equal(matchScan({ productType: 'REDIS', environment: 'qa' }, sources), null);
});

test('生命周期：连通不可达+扫描失败=已下线（默认不参与匹配）', () => {
  const offline = toPipelineRow({ ...goodConn, connectivityStatus: 'UNREACHABLE', resourceCount: null }, { scanStatus: 'FAILED', errorCode: 'SOURCE_UNREACHABLE' });
  assert.equal(offline.lifecycle.state, 'offline');
  assert.equal(offline.lifecycle.excludeFromMatching, true);
  const degraded = toPipelineRow({ ...goodConn, connectivityStatus: 'UNREACHABLE' }, null);
  assert.equal(degraded.lifecycle.state, 'degraded');
  assert.equal(degraded.lifecycle.excludeFromMatching, false);
  const scanOnly = toPipelineRow({ ...goodConn, connectivityStatus: 'NOT_VERIFIED', resourceCount: null }, { scanStatus: 'FAILED', errorCode: 'SOURCE_TIMEOUT' });
  assert.equal(scanOnly.lifecycle.state, 'unreachable');
  assert.equal(lifecycleOf({ stages: classify(goodConn, null), scan: null }).state, 'ok');
});

test('默认视图排除已下线行；includeOffline/onlyOffline 可显式查看', () => {
  const rows = [
    toPipelineRow(goodConn, null),
    toPipelineRow({ ...goodConn, connectionId: 'c9', displayName: 'dead_conn', connectivityStatus: 'UNREACHABLE', resourceCount: null }, { scanStatus: 'FAILED', errorCode: 'SOURCE_TIMEOUT' }),
  ];
  assert.equal(applyFilters(rows, {}).length, 1);
  assert.equal(applyFilters(rows, { includeOffline: true }).length, 2);
  assert.equal(applyFilters(rows, { onlyOffline: true }).length, 1);
});

test('toPipelineRow 保留 null 与 0 的区别', () => {
  assert.equal(toPipelineRow({ ...goodConn, resourceCount: null }, null).resourceCount, null);
  assert.equal(toPipelineRow({ ...goodConn, resourceCount: 0 }, null).resourceCount, 0);
});
