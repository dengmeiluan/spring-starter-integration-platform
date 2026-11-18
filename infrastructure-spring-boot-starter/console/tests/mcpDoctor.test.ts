import assert from 'node:assert/strict';
import test from 'node:test';

import { runMcpDoctor, usableKeyCount, type DoctorInput } from '../src/pages/mcpDoctor.ts';

/**
 * 体检判定：每一条都必须能改变结论。
 *
 * <p>为什么这些断言值得写：原来的「运行体检」只是把两个响应 JSON 打印出来，
 * 然后**无条件**报「体检通过」——零可用 key 也照样通过。守卫在这里的作用是
 * 钉住「不合格必须体现在结论上」，而不是钉住文案。
 */

function healthy(overrides: Partial<DoctorInput> = {}): DoctorInput {
  return {
    enabled: true,
    endpoint: '/infra-mcp',
    toolCount: 5,
    actionCount: 13,
    keys: [{ name: 'ops-bot', enabled: true, revoked: false, expired: false }],
    canIssue: true,
    productionWrite: 'BLOCKED_BY_POLICY',
    auditRetentionDays: 30,
    auditDurable: true,
    ...overrides,
  };
}

test('配置全正常时没有任何 fail，但结论仍是 warn（真实调用无法在面板内验证）', () => {
  // 这里刻意不写「全绿 = ok」：面板不持有明文 key，永远无法代替客户端发一次真实请求。
  // 把它报成 ok 就是给了「已验证」的错觉——这正是原来那条无条件「体检通过」的错。
  const report = runMcpDoctor(healthy());
  assert.equal(report.checks.filter((item) => item.level === 'fail').length, 0, '配置本身没有问题');
  assert.equal(report.verdict, 'warn');
  assert.match(report.summary, /体检通过（1 项需人工确认）/);
});

test('零可用 key 时必须不合格（原来会报「体检通过」）', () => {
  const report = runMcpDoctor(healthy({ keys: [] }));
  assert.equal(report.verdict, 'fail', '没有 key 意味着所有请求 401，不能算通过');
  const check = report.checks.find((item) => item.key === 'credentials');
  assert.equal(check?.level, 'fail');
  assert.match(check?.detail ?? '', /401/);
  assert.ok(check?.action, '不合格必须给出可执行的下一步');
});

test('撤销与过期的 key 不算可用', () => {
  assert.equal(usableKeyCount(healthy({
    keys: [
      { enabled: true, revoked: true },
      { enabled: true, revoked: false, expired: true },
      { enabled: false, revoked: false, expired: false },
    ],
  })), 0);
  assert.equal(runMcpDoctor(healthy({
    keys: [{ enabled: true, revoked: true }, { enabled: true, revoked: false }],
  })).checks.find((item) => item.key === 'credentials')?.level, 'ok', '两把里有一把可用就够');
});

test('端点未启用 / 工具面为空 / 禁令口径异常都是不合格', () => {
  assert.equal(runMcpDoctor(healthy({ enabled: false })).verdict, 'fail');
  assert.equal(runMcpDoctor(healthy({ toolCount: 0, actionCount: 0 })).verdict, 'fail');
  assert.equal(runMcpDoctor(healthy({ productionWrite: 'ALLOWED' })).verdict, 'fail',
    '生产写禁令是代码层硬约束，被配置改掉就是事故');
});

test('缺签发权限只是警告，不影响「能用」的结论', () => {
  const report = runMcpDoctor(healthy({ canIssue: false }));
  assert.equal(report.verdict, 'warn');
  assert.match(report.summary, /需人工确认/);
  assert.ok(report.checks.find((item) => item.key === 'issuePermission')?.action);
});

test('权限未知时不冤枉任何人：只记 warn 并说明无法判定', () => {
  const report = runMcpDoctor(healthy({ canIssue: undefined }));
  const check = report.checks.find((item) => item.key === 'issuePermission');
  assert.equal(check?.level, 'warn');
  assert.match(check?.detail ?? '', /无法判定/);
  assert.equal(check?.action, undefined, '未知时不该给出「去授权」这种武断建议');
});

test('真实调用验证恒为 warn——面板不持有明文，不能声称已验证', () => {
  const report = runMcpDoctor(healthy());
  const check = report.checks.find((item) => item.key === 'liveCall');
  assert.equal(check?.level, 'warn', '写成就绪会让人误以为已经发过真实请求');
  assert.match(check?.action ?? '', /probe/);
  assert.equal(report.verdict, 'warn');
});

test('审计保留期过短与仅内存档只在文案里体现', () => {
  const report = runMcpDoctor(healthy({ auditRetentionDays: 3, auditDurable: false }));
  const check = report.checks.find((item) => item.key === 'audit');
  assert.equal(check?.level, 'warn');
  assert.match(check?.detail ?? '', /仅内存档/);
});
