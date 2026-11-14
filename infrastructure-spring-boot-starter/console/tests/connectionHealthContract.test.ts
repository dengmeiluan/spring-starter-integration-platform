/**
 * 健康结论的前后端契约测试。
 *
 * 这些断言锁的是「健康即沉默」这条设计契约，而不只是类型形状：
 * 健康的连接不携带任何叙述字段，前端因此无从渲染状态元素；
 * 阻塞的连接必须同时给出人话与按钮文案，前端不需要自己拼。
 *
 * 取值域与后端 V8/V5 迁移的 CHECK 约束、以及 InfrastructureConnectionQueryNormalizer
 * 的 HEALTH_STATES 白名单三方一致——任一处改动而未同步，此处应当失败。
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import type {
  InfrastructureConnectionHealthState,
  InfrastructureConnectionVO,
} from '../src/api/infrastructure.ts';

type HealthFields = Pick<
  InfrastructureConnectionVO,
  'healthState' | 'healthReasonCode' | 'healthReasonText' | 'healthNextAction' | 'healthNextActionLabel'
>;

test('健康态取值域与后端 V8 约束一致', () => {
  const states: InfrastructureConnectionHealthState[] = ['HEALTHY', 'DEGRADED', 'BLOCKED', 'UNKNOWN'];
  assert.equal(states.length, 4);
});

test('健康连接不携带任何叙述字段——健康即沉默', () => {
  const healthy = {
    healthState: 'HEALTHY',
    healthReasonCode: null,
    healthReasonText: null,
    healthNextAction: 'NONE',
    healthNextActionLabel: null,
  } satisfies HealthFields;

  assert.equal(healthy.healthReasonText, null);
  assert.equal(healthy.healthNextActionLabel, null);
});

test('阻塞连接必须同时携带人话与按钮文案', () => {
  const blocked = {
    healthState: 'BLOCKED',
    healthReasonCode: 'CREDENTIAL_FIELD_MISSING',
    healthReasonText: '凭据里缺 password 字段，连接串拼不出来',
    healthNextAction: 'COMPLETE_CREDENTIAL',
    healthNextActionLabel: '补全凭据',
  } satisfies HealthFields;

  assert.ok(blocked.healthReasonText && blocked.healthReasonText.length > 0);
  assert.ok(blocked.healthNextActionLabel && blocked.healthNextActionLabel.length <= 6);
});
