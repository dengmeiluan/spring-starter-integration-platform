import assert from 'node:assert/strict';
import test from 'node:test';

import { parseProbeOutput, runMcpDoctor, usableKeyCount, type DoctorInput } from '../src/pages/mcpDoctor.ts';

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

test('真实调用验证在无证据时恒为 warn——面板不持有明文，不能声称已验证', () => {
  // 2026-11-19 R40 起该项可接受粘贴的 probe 证据；这条守卫钉住**无证据**的默认态：
  // 没有证据就把 liveCall 写成 ok，等于回到「无条件体检通过」的老错。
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

/*
 * ═════════ 2026-11-19 R40：liveCall 粘贴回填（parseProbeOutput + 证据注入） ═════════
 *
 * <p>为什么这组断言值得写：liveCall 是 7 项体检里唯一面板无法自证的一项（不持明文），
 * CLI probe 的输出原来也回不到面板——「端点真能应答」永远停在待人工验证。
 * parseProbeOutput 是回填通道的解析层，**认不出必须返回 null 而不是猜**；
 * 证据注入后 liveCall 才真正参与 pass/fail 判定。安全边界 = 只吃结果不吃密钥。
 */

test('R40 parseProbeOutput：JSON-RPC result 形态判成功', () => {
  const evidence = parseProbeOutput('{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":"2024-11-05"}}');
  assert.equal(evidence?.ok, true);
  assert.match(evidence?.detail ?? '', /result/);
});

test('R40 parseProbeOutput：JSON-RPC error 形态判失败，detail 带出 code 与 message', () => {
  const evidence = parseProbeOutput('{"jsonrpc":"2.0","id":1,"error":{"code":-32003,"message":"写动作被策略拒绝"}}');
  assert.equal(evidence?.ok, false);
  assert.match(evidence?.detail ?? '', /-32003/);
  assert.match(evidence?.detail ?? '', /写动作被策略拒绝/);
});

test('R40 parseProbeOutput：CLI probe 成功信封（ok:true + toolCount）也认得', () => {
  // probe --json 实际打的就是这封信封（见 mcp/infra-mcp-cli.mjs 的 print(result)），
  // 只认裸 JSON-RPC 会把最常用的成功输出拒之门外——通道等于没打通。
  const evidence = parseProbeOutput('{"ok":true,"url":"https://h/mcp","protocolVersion":"2024-11-05","toolCount":5,"surface":"full"}');
  assert.equal(evidence?.ok, true);
  assert.match(evidence?.detail ?? '', /工具面 5 个/);
});

test('R40 parseProbeOutput：CLI 失败信封的 error 是字符串（不是 JSON-RPC 对象）也要带出原文', () => {
  const evidence = parseProbeOutput('{"ok":false,"error":"initialize 失败：HTTP 401"}');
  assert.equal(evidence?.ok, false);
  assert.match(evidence?.detail ?? '', /initialize 失败：HTTP 401/);
});

test('R40 parseProbeOutput：坏 JSON 认不出（返回 null，不猜）', () => {
  assert.equal(parseProbeOutput('{"result":'), null, '截断的 JSON 不是可判定的证据');
  assert.equal(parseProbeOutput('probe: 连接被拒绝'), null, '纯文本报错行不是 JSON');
});

test('R40 parseProbeOutput：空输入认不出', () => {
  assert.equal(parseProbeOutput(''), null);
  assert.equal(parseProbeOutput('   \n\t '), null, '全空白与空串同罪——没有证据就是不判');
});

test('R40 parseProbeOutput：合法 JSON 但既无 result 也无 error（也无 ok 信封）认不出', () => {
  assert.equal(parseProbeOutput('{"hello":"world"}'), null);
  assert.equal(parseProbeOutput('[1,2,3]'), null, '数组不是 probe 输出');
});

test('R40 parseProbeOutput：把 key 明文粘进来同样认不出（密钥不是 probe 输出）', () => {
  // 安全边界的解析层落点：误把明文 key 粘进粘贴框，不能被硬解成 pass/fail——
  // 那既污染判定，也会让「粘贴框收密钥」显得合法。必须原样拒绝。
  assert.equal(parseProbeOutput('infra_mcp_rw02abcdefghij0123456789'), null);
});

test('R40 证据注入：证据为真时 liveCall 过，全绿体检可以到 ok（7 项闭环）', () => {
  const report = runMcpDoctor(healthy({ liveCallEvidence: { ok: true, detail: 'probe ok=true，工具面 5 个（协议 2024-11-05）' } }));
  const check = report.checks.find((item) => item.key === 'liveCall');
  assert.equal(check?.level, 'ok');
  assert.match(check?.detail ?? '', /probe ok=true/, 'detail 必须引用证据——读者要能核对判定来源');
  assert.equal(check?.action, undefined, '过了就不该再催人去跑 probe');
  assert.equal(report.verdict, 'ok', '最后一环闭环后，健康配置的结论不再是永远的 warn');
});

test('R40 证据注入：证据为假时 liveCall 判 fail，verdict 跟着变 fail', () => {
  const report = runMcpDoctor(healthy({ liveCallEvidence: { ok: false, detail: 'code -32003：写动作被策略拒绝' } }));
  const check = report.checks.find((item) => item.key === 'liveCall');
  assert.equal(check?.level, 'fail');
  assert.match(check?.detail ?? '', /-32003/);
  assert.ok(check?.action, '证据判假必须给出下一步（重跑并回填新结果）');
  assert.equal(report.verdict, 'fail');
});
