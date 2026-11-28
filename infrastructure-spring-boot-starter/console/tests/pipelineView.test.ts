/**
 * 「接入链路」五段判定与聚合的契约测试（2026-11-27）。
 * 判定口径全部在 pipelineView.ts；本文件把每个状态分支钉死。
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
  classify, summarizeStages, applyFilters, matchScan, scanContextOf, toPipelineRow, scanVerdict, lifecycleOf, triageOf,
  matchesUserList, userListCounts,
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

test('用户两张清单：可达但连不上 / 不可达（含已下线），与 includeOffline 默认排除解耦', () => {
  const ok = toPipelineRow(goodConn, null);
  const reachableBroken = toPipelineRow({ ...goodConn, connectionId: 'c2', displayName: 'cfg_only', parseStatus: 'METADATA_ONLY' }, null);
  const offline = toPipelineRow(
    { ...goodConn, connectionId: 'c3', displayName: 'gone', connectivityStatus: 'UNREACHABLE', resourceCount: null },
    { scanStatus: 'FAILED', errorCode: 'SOURCE_UNREACHABLE' },
  );
  const rows = [ok, reachableBroken, offline];

  assert.equal(matchesUserList(reachableBroken, 'reachable-broken'), true);
  assert.equal(matchesUserList(offline, 'reachable-broken'), false, '已下线不属于「可达但连不上」');
  assert.equal(matchesUserList(offline, 'unreachable'), true);
  assert.equal(matchesUserList(ok, 'reachable-broken'), false);

  const counts = userListCounts(rows);
  assert.equal(counts['reachable-broken'], 1);
  assert.equal(counts.unreachable, 1);

  const broken = applyFilters(rows, { userList: 'reachable-broken' });
  assert.deepEqual(broken.map((r) => r.name), ['cfg_only']);
  // 不可达清单必须包含已下线行，即便 includeOffline 默认 false
  const unreachable = applyFilters(rows, { userList: 'unreachable' });
  assert.deepEqual(unreachable.map((r) => r.name), ['gone']);
  // 清空清单后回到默认排除已下线
  assert.equal(applyFilters(rows, { userList: null }).length, 2);
});

test('连通枚举以数据面为准：REACHABLE 是可达、AUTH_FAILED/PERMISSION_LIMITED 进「可达但连不上」', () => {
  // REACHABLE 是后端真实取值（InfrastructureFacetValueRebuilder）；此前只认 AVAILABLE，
  // 169 条可达连接会全部落进「未验证」，可达但连不上清单恒为 0。
  const reachable = toPipelineRow({ ...goodConn, connectionId: 'r', connectivityStatus: 'REACHABLE' }, null);
  assert.equal(reachable.stages.connect.status, 'ok');
  assert.equal(reachable.triage.key, 'ok');

  // AUTH_FAILED：服务端已应答、凭据被拒——验证失败（fail 语义）但主机活着，属「可达但连不上」，
  // 绝不能判成「不可达」或升级 offline（否则会从匹配中误剔除）。
  const authFailed = toPipelineRow(
    { ...goodConn, connectionId: 'a', displayName: 'es_auth', connectivityStatus: 'AUTH_FAILED', resourceCount: null },
    { scanStatus: 'FAILED', errorCode: 'SOURCE_UNREACHABLE' },
  );
  assert.equal(authFailed.stages.connect.status, 'fail');
  assert.equal(authFailed.triage.key, 'denied');
  assert.notEqual(authFailed.lifecycle.state, 'offline', 'AUTH_FAILED 不是环境消失，不得判已下线');
  assert.equal(matchesUserList(authFailed, 'reachable-broken'), true);
  assert.equal(matchesUserList(authFailed, 'unreachable'), false, '认证失败不属于网络不可达');

  // PERMISSION_LIMITED：网络可达但只读权限受限——同属「可达但连不上」。
  const limited = toPipelineRow(
    { ...goodConn, connectionId: 'p', displayName: 'pg_limited', connectivityStatus: 'PERMISSION_LIMITED' },
    null,
  );
  assert.equal(limited.stages.connect.status, 'warn');
  assert.equal(limited.triage.key, 'denied');
  assert.equal(matchesUserList(limited, 'reachable-broken'), true);

  // UNREACHABLE 仍是网络层连不上 → 不可达清单。
  const unreachable = toPipelineRow(
    { ...goodConn, connectionId: 'u', displayName: 'down', connectivityStatus: 'UNREACHABLE', resourceCount: null },
    null,
  );
  assert.equal(unreachable.triage.key, 'unreachable');
  assert.equal(matchesUserList(unreachable, 'unreachable'), true);
  assert.equal(matchesUserList(unreachable, 'reachable-broken'), false);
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

/* ── 2026-11-27 用户判词：不是每类连接都需要每个环节；归因要能区分
      「真匹配不上 / 已下线 / bug 没解析出来」 ─────────────────────────── */

const sourcesOf = (list) => list.map((s) => ({
  productType: s.productType || 'MYSQL', environment: s.environment || 'qa',
  instanceName: s.instanceName ?? null, scanStatus: s.scanStatus || null,
  errorCode: s.errorCode ?? null, lastAttemptAt: s.lastAttemptAt || null,
  consecutiveFailures: s.consecutiveFailures ?? null,
  sourceId: s.sourceId ?? null,
}));

test('不适用：产品无连通验证器 → 连通段 na（不参与分母）', () => {
  const s = classify({ ...goodConn, connectivityStatus: 'UNSUPPORTED' }, null);
  assert.equal(s.connect.status, 'na');
  assert.equal(s.connect.label, '不适用');
});

test('不适用：产品从未登记扫描源 → 资源段 na；其它环境有源 → 本环境未扫描 na', () => {
  const none = classify({ ...goodConn, productType: 'DINGTALK', resourceCount: null }, null, scanContextOf({ productType: 'DINGTALK', environment: 'qa' }, sourcesOf([{ productType: 'MYSQL' }])));
  assert.equal(none.resource.status, 'na');
  assert.equal(none.resource.label, '无扫描源');
  const otherEnv = classify(
    { ...goodConn, resourceCount: null }, null,
    scanContextOf({ productType: 'MYSQL', environment: 'qa' }, sourcesOf([{ productType: 'MYSQL', environment: 'uat' }])),
  );
  assert.equal(otherEnv.resource.status, 'na');
  assert.equal(otherEnv.resource.label, '本环境未扫描');
});

test('真匹配不上：产品+环境有扫描源但实例对不上 → 资源段 fail「未匹配来源」，且不升级下线', () => {
  const sources = sourcesOf([{ productType: 'MYSQL', environment: 'qa', instanceName: 'other-inst', scanStatus: 'SUCCESS' }]);
  const ctx = scanContextOf({ productType: 'MYSQL', environment: 'qa', instanceName: 'qa-inst' }, sources);
  assert.equal(ctx.productSources, true);
  assert.equal(ctx.productEnvSources, true);
  assert.equal(ctx.matched, null);
  const s = classify({ ...goodConn, resourceCount: null, connectivityStatus: 'UNREACHABLE', parseStatus: 'SUCCESS' }, null, ctx);
  assert.equal(s.resource.status, 'fail');
  assert.equal(s.resource.label, '未匹配来源');
  const row = toPipelineRow({ ...goodConn, resourceCount: null, parseStatus: 'SUCCESS' }, null, ctx);
  assert.equal(row.triage.key, 'mismatch');
  assert.equal(row.triage.label, '匹配不上');
  // 连通也失败时归因优先连通失败，但「未匹配来源」不构成下线双证据
  const both = toPipelineRow({ ...goodConn, resourceCount: null, connectivityStatus: 'UNREACHABLE', parseStatus: 'SUCCESS' }, null, ctx);
  assert.equal(both.triage.key, 'unreachable');
  assert.notEqual(both.lifecycle.state, 'offline');
});

test('漏斗分母排除不适用；na 单独计数', () => {
  const ctxNoSource = scanContextOf({ productType: 'DINGTALK', environment: 'qa' }, sourcesOf([{ productType: 'MYSQL' }]));
  const rows = [
    toPipelineRow(goodConn, null),
    toPipelineRow({ ...goodConn, displayName: 'dingtalk_a', productType: 'DINGTALK', connectivityStatus: 'UNSUPPORTED', resourceCount: null }, null, ctxNoSource),
  ];
  const by = Object.fromEntries(summarizeStages(rows).map((s) => [s.key, s]));
  assert.equal(by.connect.total, 1, '不适用不计入分母');
  assert.equal(by.connect.na, 1);
  assert.equal(by.resource.total, 1);
  assert.equal(by.resource.na, 1);
  assert.equal(by.instance.total, 2);
});

test('归因：未解析（聚合无状态/ERROR）、仅元数据、扫描失败、未验证、正常', () => {
  const noParse = toPipelineRow({ ...goodConn, parseStatus: '' }, null);
  assert.equal(noParse.triage.key, 'unparsed');
  const parseError = toPipelineRow({ ...goodConn, parseStatus: 'ERROR' }, null);
  assert.equal(parseError.triage.key, 'unparsed');
  const metadata = toPipelineRow({ ...goodConn, parseStatus: 'METADATA_ONLY' }, null);
  assert.equal(metadata.triage.key, 'incomplete');
  const scanFail = toPipelineRow({ ...goodConn, resourceCount: null }, { scanStatus: 'FAILED', errorCode: 'SOURCE_UNREACHABLE' });
  assert.equal(scanFail.triage.key, 'unreachable');
  const zero = toPipelineRow({ ...goodConn, resourceCount: 0 }, { scanStatus: 'SUCCESS' });
  assert.equal(zero.triage.key, 'mismatch');
  assert.equal(zero.triage.label, '零资源');
  const unverified = triageOf({
    stages: classify({ ...goodConn, connectivityStatus: 'NOT_VERIFIED', resourceCount: null }, null),
    lifecycle: { state: 'unknown', label: '未验证', detail: '', excludeFromMatching: false },
    parseStatus: 'SUCCESS',
  });
  assert.equal(unverified.key, 'unverified');
  assert.equal(toPipelineRow(goodConn, { scanStatus: 'SUCCESS' }).triage.key, 'ok');
});

test('归因筛选与缺口口径：na 不算缺口，阶段筛选忽略 na', () => {
  const ctxNoSource = scanContextOf({ productType: 'DINGTALK', environment: 'qa' }, sourcesOf([{ productType: 'MYSQL' }]));
  const rows = [
    toPipelineRow(goodConn, { scanStatus: 'SUCCESS' }),
    toPipelineRow({ ...goodConn, connectionId: 'c2', displayName: 'dingtalk_b', productType: 'DINGTALK', connectivityStatus: 'UNSUPPORTED', resourceCount: null }, null, ctxNoSource),
    toPipelineRow({ ...goodConn, connectionId: 'c3', displayName: 'redis_c', connectivityStatus: 'NOT_VERIFIED', resourceCount: null }, null),
  ];
  assert.equal(rows[1].triage.key, 'ok', '适用环节全绿即正常（na 不影响结论）');
  assert.equal(rows[2].triage.key, 'unverified');
  assert.equal(applyFilters(rows, { onlyGaps: true }).length, 1, 'na 行不算缺口，未验证行算');
  assert.equal(applyFilters(rows, { stage: 'connect' }).length, 1, 'na 不命中阶段下钻，未验证命中');
  assert.equal(applyFilters(rows, { attributions: ['ok'] }).length, 2);
  assert.equal(applyFilters(rows, { attributions: ['unverified'] }).length, 1);
});

test('scanContextOf：产品/环境两级存在性与最近一次匹配', () => {
  const sources = sourcesOf([
    { productType: 'MYSQL', environment: 'qa', instanceName: 'qa-inst', scanStatus: 'SUCCESS' },
    { productType: 'MYSQL', environment: 'uat', instanceName: 'uat-inst', scanStatus: 'FAILED', errorCode: 'SOURCE_TIMEOUT' },
  ]);
  const qa = scanContextOf({ productType: 'MYSQL', environment: 'qa', instanceName: 'qa-inst' }, sources);
  assert.deepEqual({ p: qa.productSources, pe: qa.productEnvSources, matched: qa.matched?.scanStatus }, { p: true, pe: true, matched: 'SUCCESS' });
  const dev = scanContextOf({ productType: 'MYSQL', environment: 'dev' }, sources);
  assert.deepEqual({ p: dev.productSources, pe: dev.productEnvSources, matched: dev.matched }, { p: true, pe: false, matched: null });
  const redis = scanContextOf({ productType: 'REDIS', environment: 'qa' }, sources);
  assert.deepEqual({ p: redis.productSources, pe: redis.productEnvSources }, { p: false, pe: false });
});

/* ── 2026-11-28：连续失败次数必须透传到行（生产有连续失败 4288 次的连接，
      只看「扫描失败」看不出是偶发还是长期无人干预） ─────────────────── */
test('连续失败次数透传：扫描行保留 consecutiveFailures，成功来源为 0/null', () => {
  const sources = sourcesOf([
    { productType: 'ROCKETMQ', environment: 'prod', instanceName: 'rmq-prod',
      scanStatus: 'FAILED', errorCode: 'SOURCE_TIMEOUT', consecutiveFailures: 4288 },
    { productType: 'MYSQL', environment: 'qa', instanceName: 'qa-db',
      scanStatus: 'SUCCESS', consecutiveFailures: 0 },
  ]);
  const rmq = scanContextOf({ productType: 'ROCKETMQ', environment: 'prod', instanceName: 'rmq-prod' }, sources);
  assert.equal(rmq.matched?.consecutiveFailures, 4288, '连续失败计数必须能到达行');
  const ok = scanContextOf({ productType: 'MYSQL', environment: 'qa', instanceName: 'qa-db' }, sources);
  assert.equal(ok.matched?.consecutiveFailures, 0, '正常来源为 0，不能把 0 当成缺失');
});

/* ── 2026-11-28：扫描失败的行走「处置」要能拿到 sourceId。
      没有 sourceId 就只能在连接中心手动翻，等于没有干预入口。 ─────────── */
test('来源行保留 sourceId，供「处置」深链到接入与规则', () => {
  const src = sourcesOf([
    { productType: 'ROCKETMQ', environment: 'prod', instanceName: 'rmq-prod',
      scanStatus: 'FAILED', errorCode: 'SOURCE_TIMEOUT', sourceId: 'abc123' },
  ]);
  const ctx = scanContextOf({ productType: 'ROCKETMQ', environment: 'prod', instanceName: 'rmq-prod' }, src);
  assert.equal(ctx.matched?.sourceId, 'abc123', 'sourceId 必须透传到行（处置入口依赖它）');
});

/**
 * 2026-11-28：来源匹配必须用**真实实例名集合**，不能用 sourceLabel 第三段（注册别名）。
 *
 * <p>生产实测：171 条可达连接全部被显示成「未匹配来源」——源实例名是
 * {@code qa2-config-nacos}，而 sourceLabel 第三段是 {@code tencent-qa}，两者永远不等。
 * 用户看到的是「可达却解析不出资源」，实际资源一直在（抽屉能列出 1153/40660 条）。</p>
 */
test('来源下发 instanceNames 时按真实实例名匹配（别名不算）', () => {
  const conn = { productType: 'KAFKA', environment: 'qa', instanceName: 'qa2-config-nacos' };
  const withNames = {
    productType: 'KAFKA', environment: 'qa', instanceName: 'tencent-qa',
    instanceNames: ['qa2-config-nacos'], scanStatus: 'SUCCESS', lastAttemptAt: '2026-11-28T13:00:00',
  };
  assert.ok(matchScan(conn, [withNames]), '实例名在声明集合内必须命中（即使别名不同）');

  const other = { ...withNames, instanceNames: ['uat2-config-nacos'] };
  assert.equal(matchScan(conn, [other]), null, '实例名不在集合内必须不命中（负控）');
});

test('来源没有 instanceNames 时保持旧行为（按 instanceName 或通配）', () => {
  const conn = { productType: 'KAFKA', environment: 'qa', instanceName: 'qa2-config-nacos' };
  const wildcard = { productType: 'KAFKA', environment: 'qa', scanStatus: 'SUCCESS' };
  assert.ok(matchScan(conn, [wildcard]), '没有实例名声明时按产品+环境通配（旧语义保留）');
  const mismatched = { productType: 'KAFKA', environment: 'qa', instanceName: 'other-inst' };
  assert.equal(matchScan(conn, [mismatched]), null, '显式声明了不同实例名仍要排除');
});

test('空 instanceNames 数组回退旧字段，不被当成「声明了空集合」', () => {
  const conn = { productType: 'KAFKA', environment: 'qa', instanceName: 'qa2-config-nacos' };
  const empty = { productType: 'KAFKA', environment: 'qa', instanceNames: [], scanStatus: 'SUCCESS' };
  assert.ok(matchScan(conn, [empty]), '空集合应回退旧字段，而不是把全部来源排除');
});

/**
 * 2026-11-28 生产事故：sourceLabel 用全角「·」拼接，宿主响应头
 * `Content-Type: application/json` 不带 charset → 浏览器按 UTF-8 解码得到
 * 「MYSQL 替换字符 uat」，前端 split(' · ') 永远失败，产品/环境成空串，
 * 171 条可达连接全被判「未匹配来源」。
 *
 * 结论：解析不能依赖展示串。后端结构化下发 productType/environment，
 * sourceKeys 必须优先用它们；label 拆分只是历史兜底。
 */
test('来源结构化产品/环境优先，label 乱码不影响匹配', () => {
  const conn = { productType: 'KAFKA', environment: 'qa', instanceName: 'qa2-config-nacos' };
  // label 故意乱码（模拟 GBK→UTF-8 误解码），但结构化字段正确
  const source = {
    sourceLabel: 'KAFKA \uFFFD\uFFFD qa \uFFFD\uFFFD tencent-qa',
    productType: 'KAFKA', environment: 'qa',
    instanceNames: ['qa2-config-nacos'],
    scanStatus: 'SUCCESS', lastAttemptAt: '2026-11-28T22:00:00',
  };
  assert.ok(matchScan(conn, [source]), '结构化字段正确时，label 乱码不得影响匹配');

  // 负控：若丢掉结构化字段只靠乱码 label，就匹配不上
  const labelOnly = { sourceLabel: 'KAFKA \uFFFD\uFFFD qa \uFFFD\uFFFD tencent-qa', scanStatus: 'SUCCESS' };
  const parts = String(labelOnly.sourceLabel).split(' · ');
  assert.equal(parts[0], labelOnly.sourceLabel,
    '乱码 label 里根本没有「 · 」，拆分只会得到原串——这就是事故根因');
});
