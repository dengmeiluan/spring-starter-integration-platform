import assert from 'node:assert/strict';
import test from 'node:test';
import {
  decorateLocationHealth,
  unhealthyAliasCount,
  type LocationHealthSource,
} from '../src/features/resource-locator/locationHealthView.ts';

const sources: LocationHealthSource[] = [
  { registrationAlias: 'qa_dwd_conn', healthState: 'HEALTHY',
    healthReasonText: null, healthNextActionLabel: null },
  { registrationAlias: 'spider_conn', healthState: 'BLOCKED',
    healthReasonText: '只读校验失败：凭据被拒', healthNextActionLabel: '检查 ro 账号密码' },
  { registrationAlias: 'stale_conn', healthState: 'UNKNOWN',
    healthReasonText: '尚未验证', healthNextActionLabel: null },
];

test('healthy connections stay silent — no reason, no next action', () => {
  const decoration = decorateLocationHealth('qa_dwd_conn', sources);
  assert.equal(decoration.state, 'healthy');
  assert.equal(decoration.reasonText, null);
  assert.equal(decoration.nextActionLabel, null);
});

test('unhealthy connections surface only backend-provided copy', () => {
  const decoration = decorateLocationHealth('spider_conn', sources);
  assert.equal(decoration.state, 'unhealthy');
  assert.equal(decoration.reasonText, '只读校验失败：凭据被拒');
  assert.equal(decoration.nextActionLabel, '检查 ro 账号密码');
});

test('DEGRADED counts as unhealthy — it is a failure, not a shrug', () => {
  const degraded = decorateLocationHealth('d_conn', [
    { registrationAlias: 'd_conn', healthState: 'DEGRADED',
      healthReasonText: '延迟超阈值', healthNextActionLabel: '查看实例负载' },
  ]);
  assert.equal(degraded.state, 'unhealthy');
  assert.equal(degraded.reasonText, '延迟超阈值');
});

test('UNKNOWN is its own state — never folded into healthy', () => {
  const decoration = decorateLocationHealth('stale_conn', sources);
  assert.equal(decoration.state, 'unknown');
  assert.equal(decoration.reasonText, '尚未验证');
});

test('unknown alias reads as 未登记 rather than blank — blank would read as healthy', () => {
  const decoration = decorateLocationHealth('ghost_conn', sources);
  assert.equal(decoration.state, 'unregistered');
  assert.equal(decoration.reasonText, '未登记');
  assert.equal(decoration.nextActionLabel, null);
});

test('missing alias is unregistered too', () => {
  assert.equal(decorateLocationHealth(null, sources).state, 'unregistered');
  assert.equal(decorateLocationHealth('', sources).state, 'unregistered');
  assert.equal(decorateLocationHealth('any', null).state, 'unregistered');
});

test('counts only unhealthy aliases — unknown and unregistered are not failures', () => {
  assert.equal(
    unhealthyAliasCount(['qa_dwd_conn', 'spider_conn', 'stale_conn', 'ghost_conn'], sources),
    1,
  );
  assert.equal(unhealthyAliasCount(['spider_conn', 'spider_conn'], sources), 1);
  assert.equal(unhealthyAliasCount([], sources), 0);
  assert.equal(unhealthyAliasCount(['spider_conn'], null), 0);
});

// 与 connectionsView.ts:795 的 quiet 档同源：实测 298 行里 265 行 UNKNOWN，主导状态
// 若与真异常同级着色，色带就不再携带信息。位置卡侧「不知道」两态一并降噪。
test('quiet flags the two "do not know" states — dominant UNKNOWN must not read as an alarm', () => {
  assert.equal(decorateLocationHealth('stale_conn', sources).quiet, true);
  assert.equal(decorateLocationHealth('ghost_conn', sources).quiet, true);
  assert.equal(decorateLocationHealth('qa_dwd_conn', sources).quiet, false);
  assert.equal(decorateLocationHealth('spider_conn', sources).quiet, false);
});
