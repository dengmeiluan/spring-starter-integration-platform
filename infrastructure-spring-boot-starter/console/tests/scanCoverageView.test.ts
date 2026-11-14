import assert from 'node:assert/strict';
import test from 'node:test';
import {
  scanCoverageSummary,
  scanCoverageBadge,
  credentialFailureRows,
} from '../src/features/resource-locator/scanCoverageView.ts';

test('覆盖度摘要按 SUCCESS/PARTIAL/未调度分档且带百分比', () => {
  const rows = scanCoverageSummary({
    totalSources: 270, successCount: 137, partialCount: 133,
    failedCount: 0, unscheduledCount: 0,
  });
  const byLabel = Object.fromEntries(rows.map((r) => [r.label, r.value]));
  assert.equal(byLabel['已登记来源'], '270');
  assert.match(byLabel['扫描成功'], /137/);
  assert.match(byLabel['扫描成功'], /51%/);
  assert.match(byLabel['部分成功'], /133/);
});

test('零来源时不除零', () => {
  const rows = scanCoverageSummary({
    totalSources: 0, successCount: 0, partialCount: 0,
    failedCount: 0, unscheduledCount: 0,
  });
  const byLabel = Object.fromEntries(rows.map((r) => [r.label, r.value]));
  assert.equal(byLabel['已登记来源'], '0');
  assert.doesNotMatch(byLabel['扫描成功'], /NaN|Infinity/);
});

/* ===== 215 批（#13d）：覆盖度微条投影 ===== */

test('微条：常规态出「已扫 X/Y」+取整填充宽+主色 tone', () => {
  const badge = scanCoverageBadge({
    totalSources: 270, successCount: 137, partialCount: 133,
    failedCount: 0, unscheduledCount: 0,
  });
  assert.ok(badge);
  assert.equal(badge.label, '已扫 270/270');
  assert.equal(badge.fillPct, 100);
  assert.equal(badge.tone, 'ok');
  assert.equal(badge.summary.length, 5);
});

test('微条：有失败来源时 tone=warn（红色只留给真异常，amber 提示）', () => {
  const badge = scanCoverageBadge({
    totalSources: 10, successCount: 6, partialCount: 1,
    failedCount: 2, unscheduledCount: 1,
  });
  assert.ok(badge);
  assert.equal(badge.label, '已扫 9/10');
  assert.equal(badge.fillPct, 90);
  assert.equal(badge.tone, 'warn');
});

test('微条：不可考不编造——null/undefined/零登记一律返回 null', () => {
  assert.equal(scanCoverageBadge(null), null);
  assert.equal(scanCoverageBadge(undefined), null);
  assert.equal(scanCoverageBadge({
    totalSources: 0, successCount: 0, partialCount: 0,
    failedCount: 0, unscheduledCount: 0,
  }), null);
});

test('微条：脏数据防御——负计数钳零、超登记钳顶，不出负宽/超 100%', () => {
  const badge = scanCoverageBadge({
    totalSources: 5, successCount: 3, partialCount: -2,
    failedCount: 4, unscheduledCount: 0,
  });
  assert.ok(badge);
  assert.equal(badge.label, '已扫 5/5');
  assert.equal(badge.fillPct, 100);
});

test('单次失败判为瞬时并给出「无需处理」指引', () => {
  const [row] = credentialFailureRows([{
    locatorConnectionId: 'qa_dwd_bond_conn.properties',
    status: 'PARTIAL',
    errorCode: 'READONLY_VERIFICATION_FAILED',
    errorSummary: '只读校验未通过',
    consecutiveFailures: 1,
    nextAttemptAfter: '2026-09-01T10:00:00Z',
  }]);
  assert.equal(row.severity, 'transient');
  assert.match(row.retryHint, /自动重试/);
  assert.equal(row.sourceLabel, 'qa_dwd_bond_conn.properties');
});

test('连续失败达阈值判为持续并指向凭据修复', () => {
  const [row] = credentialFailureRows([{
    locatorConnectionId: 'prod_core_conn.properties',
    status: 'FAILED',
    errorCode: 'READONLY_VERIFICATION_FAILED',
    errorSummary: '只读校验未通过',
    consecutiveFailures: 3,
    nextAttemptAfter: null,
  }]);
  assert.equal(row.severity, 'persistent');
  assert.match(row.retryHint, /凭据/);
});

test('SUCCESS 来源不进失败清单', () => {
  assert.equal(credentialFailureRows([{
    locatorConnectionId: 'ok_conn.properties',
    status: 'SUCCESS',
    errorCode: null,
    errorSummary: null,
    consecutiveFailures: 0,
    nextAttemptAfter: null,
  }]).length, 0);
});

test('缺来源标识时回退占位而非空白行', () => {
  const [row] = credentialFailureRows([{
    locatorConnectionId: null,
    status: 'FAILED',
    errorCode: 'READONLY_VERIFICATION_FAILED',
    errorSummary: null,
    consecutiveFailures: 5,
    nextAttemptAfter: null,
  }]);
  assert.equal(row.sourceLabel, '（来源标识缺失）');
  assert.ok(row.reason.length > 0);
});
