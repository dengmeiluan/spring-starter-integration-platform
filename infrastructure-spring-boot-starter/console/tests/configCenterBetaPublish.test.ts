// 2026-11-22 灰度（betaIps）全链·前端 spec：
// ① IP tags 校验纯函数（isValidIPv4 / verdictBetaIps / BETA_IPS_MAX）——判据与服务端
//    normalizeBetaIps 同口径（IPv4 点分、无前导零、去重保序、上限 20）；
// ② 灰度门禁 betaGateBlocked（public/生产红线对灰度同样置灰——同一判据函数）；
// ③ 审计 reason_code 精确等于 PUBLISH_BETA 的灰度行判定（isBetaAuditReason）；
// ④ 源码契约（stripComments 后锁接线，configCenterPublishStreamContract 同款裁决：
//    antd 组件树 node:test 渲染不了，锁的是「透传/文案/徽标/置灰」的接线点）。
import assert from 'node:assert/strict';
import test from 'node:test';
import { readFileSync } from 'node:fs';
import {
  BETA_IPS_MAX,
  betaGateBlocked,
  isBetaAuditReason,
  isValidIPv4,
  verdictBetaIps,
} from '../src/features/config-center/configPublishFlow.ts';
import { stripComments } from './helpers/sourceText.ts';

const read = (rel: string) => stripComments(
  readFileSync(new URL(rel, import.meta.url), 'utf8'),
).replace(/\r\n/g, '\n');
const editDrawer = read('../src/features/config-center/ConfigEditDrawer.tsx');
const streamDrawer = read('../src/features/config-center/ConfigPublishStreamDrawer.tsx');
const apiClient = read('../src/api/configCenter.ts');

/* ── ① IPv4 判据（与服务端同口径）──────────────────────────────────────── */

test('isValidIPv4：点分四段 0-255 认，前导零/IPv6/CIDR/三段一律不认', () => {
  assert.equal(isValidIPv4('10.0.0.1'), true);
  assert.equal(isValidIPv4('0.0.0.0'), true);
  assert.equal(isValidIPv4('255.255.255.255'), true);
  assert.equal(isValidIPv4('192.168.4.23'), true);
  assert.equal(isValidIPv4('10.0.0'), false, '三段不认');
  assert.equal(isValidIPv4('10.0.0.1.2'), false, '五段不认');
  assert.equal(isValidIPv4('10.0.0.256'), false, '段值超 255');
  assert.equal(isValidIPv4('10.0.0.a'), false, '非数字段');
  assert.equal(isValidIPv4('10.0.0.01'), false, '前导零非规范形态（服务端同判拒）');
  assert.equal(isValidIPv4('::1'), false, 'IPv6 不收');
  assert.equal(isValidIPv4('10.0.0.1/24'), false, 'CIDR 不收');
  assert.equal(isValidIPv4(' 10.0.0.1'), false, '带空白不认（tags 层先 trim，这里是裸判据');
});

/* ── ② verdictBetaIps：trim/去重保序/空串剔除/上限裁决 ─────────────────── */

test('verdictBetaIps：trim + 去重保序 + 空串剔除，合法列表 ok=true', () => {
  const verdict = verdictBetaIps([' 10.0.0.2 ', '10.0.0.1', '10.0.0.2', '', '10.0.0.3']);
  assert.equal(verdict.ok, true);
  assert.deepEqual(verdict.valid, ['10.0.0.2', '10.0.0.1', '10.0.0.3'], '去重保序（首见位置）');
  assert.deepEqual(verdict.invalid, []);
  assert.equal(verdict.reason, null);
});

test('verdictBetaIps：非法条目收进 invalid 并给出人话原因（ok=false）', () => {
  const verdict = verdictBetaIps(['10.0.0.1', 'not-an-ip', '10.0.0.999']);
  assert.equal(verdict.ok, false);
  assert.deepEqual(verdict.invalid, ['not-an-ip', '10.0.0.999']);
  assert.match(verdict.reason ?? '', /非法 IP/, '原因要点名非法 IP');
  assert.deepEqual(verdict.valid, ['10.0.0.1'], '合法条目仍归集（不因一条非法全弃）');
});

test('verdictBetaIps：空列表/全空白不可灰度（至少一个目标 IP）', () => {
  assert.equal(verdictBetaIps([]).ok, false);
  assert.match(verdictBetaIps([]).reason ?? '', /目标 IP/);
  assert.equal(verdictBetaIps(['', '  ']).ok, false, '空串剔除后等同空列表');
});

test(`verdictBetaIps：上限 ${BETA_IPS_MAX} 条（超限 ok=false，恰好 20 条 ok=true）`, () => {
  assert.equal(BETA_IPS_MAX, 20, '与服务端 BETA_IPS_MAX 同值钉死（两端契约）');
  const twenty = Array.from({ length: 20 }, (_, i) => `10.0.1.${i + 1}`);
  assert.equal(verdictBetaIps(twenty).ok, true, '20 条恰好在限内');
  const verdict = verdictBetaIps([...twenty, '10.1.0.1']);
  assert.equal(verdict.ok, false);
  assert.match(verdict.reason ?? '', /超上限/);
});

/* ── ③ 灰度门禁：红线对灰度同样置灰（同一判据函数）────────────────────── */

test('betaGateBlocked：public 无条件禁（文案说清无开关）、生产默认禁（同一门开关）', () => {
  const publicBan = betaGateBlocked({ namespaceIsPublic: true });
  assert.ok(publicBan, 'public 命名空间必须置灰灰度入口');
  assert.match(publicBan ?? '', /无条件拒绝/, '要说清无开关可放行');
  const production = betaGateBlocked({ namespaceIsProduction: true });
  assert.ok(production);
  assert.match(production ?? '', /allow-publish-production/, '与正式发布同一门开关');
  assert.equal(betaGateBlocked({ namespaceIsPublic: false, namespaceIsProduction: false }), null,
    '普通命名空间可灰度');
});

/* ── ④ isBetaAuditReason：reason_code 精确等于 PUBLISH_BETA 判灰度行 ────── */

test('isBetaAuditReason：精确匹配 PUBLISH_BETA；失败短码/空/未来含 BETA 字样的新码不误亮', () => {
  assert.equal(isBetaAuditReason('PUBLISH_BETA'), true);
  assert.equal(isBetaAuditReason('PUBLISH_CONFLICT'), false, '失败短码不含 BETA（服务端设计：失败语义优先）');
  // 2026-11-22 终审 P3：含式匹配（includes('BETA')）会让未来含 BETA 字样的其它语义码
  // （失败/撤销类短码）误亮灰度徽标——判据改为精确等于后端标记字面量
  assert.equal(isBetaAuditReason('publish_beta'), false, '大小写变体不认（后端只落 PUBLISH_BETA 一种字面量）');
  assert.equal(isBetaAuditReason('BETA_DISABLED'), false, '未来含 BETA 字样的新码不得误亮');
  assert.equal(isBetaAuditReason('PUBLISH_BETA_V2'), false, '超集字符串不认（精确匹配）');
  assert.equal(isBetaAuditReason(''), false);
  assert.equal(isBetaAuditReason(null), false);
  assert.equal(isBetaAuditReason(undefined), false);
});

/* ── ⑤ 源码契约：ConfigEditDrawer 的灰度接线 ───────────────────────────── */

test('契约①：编辑抽屉发布体按 betaActive 携带 betaIps（verdict 后的合法列表 join 逗号）', () => {
  assert.match(editDrawer, /\.\.\.\(betaActive \? \{ betaIps: betaVerdict\.valid\.join\(','\) \} : \{\}\),/,
    '灰度发布必须把裁决后的 IP 列表以 betaIps 透传 api（正式发布不带该字段）');
  assert.match(editDrawer, /const betaVerdict = useMemo\(\(\) => verdictBetaIps\(betaTags\), \[betaTags\]\);/,
    'IP 列表裁决必须单源走 verdictBetaIps 纯函数');
});

test('契约②：发布按钮文案区分「灰度发布（仅指定实例）…」/「正式发布…」', () => {
  assert.match(editDrawer, /betaActive \? '灰度发布（仅指定实例）…' : '正式发布…'/,
    '按钮文案必须两态区分（灰度是「只影响部分实例」的动作，文案先说清）');
  assert.match(editDrawer, /confirmAction\(\{[\s\S]{0,200}?okText: betaActive \? '确认灰度发布' : '确认发布'/,
    '确认弹层（confirmAction）主行动同步区分');
});

test('契约③：红线对灰度同样置灰——betaGateBlocked 判据函数驱动 Checkbox disabled', () => {
  assert.match(editDrawer, /const betaBlockedReason = betaGateBlocked\(\{/,
    '置灰判据必须走 betaGateBlocked（与服务端守卫同判据的单源）');
  assert.match(editDrawer, /disabled=\{betaBlockedReason !== null\}/,
    '红线命中时灰度勾选必须置灰');
  assert.match(editDrawer, /\|\| betaIncomplete;/, 'IP 列表未就绪时发布按钮必须置灰（不许亮着按钮点了才失败）');
});

test('契约④：灰度区随打开/换目标重置（上一轮 IP 不带进下一份配置）', () => {
  assert.match(editDrawer, /setBetaEnabled\(false\);/, '勾选态重置');
  assert.match(editDrawer, /setBetaTags\(\[\]\);/, 'IP 列表重置');
});

/* ── ⑥ 源码契约：发布流水抽屉的灰度徽标 ───────────────────────────────── */

test('契约⑤：发布流水成功行 reason_code 含 BETA 时显示「灰度」徽标（琥珀语义档）', () => {
  assert.match(streamDrawer, /isBetaAuditReason\(record\.reasonCode\)/,
    '徽标判定必须走 isBetaAuditReason 纯函数（与服务端 PUBLISH_BETA 标记字面量约定）');
  assert.match(streamDrawer, /data-testid="cc-beta-badge"/, '徽标缺测试锚');
  assert.match(streamDrawer, /灰度\s*<\/span>/, '徽标文案必须是「灰度」');
  assert.match(streamDrawer, /border: '1px solid var\(--qh-warning\)'/,
    '徽标必须琥珀档 var(--qh-warning)（DELETE 警示档同款语义色判例——灰度不是失败红）');
});

/* ── ⑦ 源码契约：api 层 betaIps 透传 ───────────────────────────────────── */

test('契约⑥：api publishConfig 按可选 betaIps 透传 body（缺省不带字段）', () => {
  assert.match(apiClient, /\.\.\.\(params\.betaIps \? \{ betaIps: params\.betaIps \} : \{\}\),/,
    'betaIps 缺省时字段必须整个消失（后端按「无 betaIps=正式发布」裁决，带空串会被 400）');
  assert.match(apiClient, /betaIps\?: string;/, '参数类型必须是可选 string');
});
