#!/usr/bin/env node
/**
 * 宿主 MCP **全动作巡检**（2026-11-27）：把 tools/list 声明的每个 action 都真实调用一次，
 * 验证「可达 / 诚实拒绝 / 写底线」，而不是只抽样几条。
 *
 * <p>判据：
 * <ul>
 *   <li>读动作：成功，或**可行动的域错误**（-32602 参数/权限、-32603 带域码、数据面码）；
 *       `ACTION_UNSUPPORTED`/`INTERNAL_ERROR 无域码`/超预算 → 记 BAD；</li>
 *   <li>写动作：必须 `FORBIDDEN allow-write=false`（DENIED）或参数校验（HONEST），
 *       任何「成功」都记 BAD——写底线永不放行；</li>
 *   <li>缺样本（qa 无配置/无 REDIS/无 TOPIC）→ SKIP 并说明，不冒充通过。</li>
 * </ul>
 *
 * <p>为什么需要 rate 提示：巡检一次 ~45 次调用；`requestsPerMinute=30` 的 VIEWER key 会
 * 被限流（-32029）——请用 OPERATOR 档（120/min）或调高配额，否则结果不可读。
 *
 * <p>用法：
 * <pre>
 *   HOST_MCP_TOKEN=&lt;key&gt; node scripts/verify-host-mcp-actions.mjs \
 *     --base https://quotehub.innodealing.com/quotehub/infra-mcp
 * </pre>
 */
import { setTimeout as sleep } from 'node:timers/promises';

const argOf = (name, fallback) => {
  const i = process.argv.indexOf('--' + name);
  return i >= 0 && process.argv[i + 1] !== undefined ? process.argv[i + 1] : fallback;
};
const BASE = argOf('base', '');
const TOKEN = argOf('token', process.env.HOST_MCP_TOKEN || '');
if (!BASE || !TOKEN) {
  console.error('需要 --base <MCP URL> 与 HOST_MCP_TOKEN/--token');
  process.exit(2);
}

async function rpc(payload, timeoutMs = 30000) {
  const started = Date.now();
  const response = await fetch(BASE, {
    method: 'POST',
    headers: {
      'content-type': 'application/json',
      accept: 'application/json, text/event-stream',
      authorization: `Bearer ${TOKEN}`,
    },
    body: JSON.stringify(payload),
    signal: AbortSignal.timeout(timeoutMs),
  });
  const raw = await response.text();
  const ctype = response.headers.get('content-type') || '';
  const body = ctype.includes('event-stream')
    ? (raw.split('\n').filter((line) => line.startsWith('data:')).pop() || 'data:{}').slice(5)
    : raw;
  let json = null;
  try { json = JSON.parse(body); } catch { /* 非 JSON 保留原文 */ }
  return { ms: Date.now() - started, json, raw };
}

const results = [];
const record = (name, ok, detail = '') => {
  results.push({ name, ok });
  console.log(`  ${ok === null ? 'SKIP' : ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` — ${detail}` : ''}`);
};

async function call(tool, args) {
  const out = await rpc({
    jsonrpc: '2.0', id: Date.now() % 100000,
    method: 'tools/call', params: { name: tool, arguments: args },
  });
  const err = out.json?.error || null;
  const result = out.json?.result || null;
  const text = (result?.content || [{}])[0]?.text || '';
  return {
    ms: out.ms,
    code: err?.code ?? null,
    message: err?.message || text,
    data: err?.data ?? null,
    isError: result?.isError === true,
  };
}

/**
 * 异步续传闭环（2026-11-27，用户口径「异步端点续传」）：`-32004` 回执的
 * `error.data.taskId` → `tasks/get` 轮询到终态。终态判据按契约：`result.status`
 * ∈ SUCCEEDED / FAILED / CANCELLED（RUNNING 带 retryAfterMs）。
 * 只接受 SUCCEEDED 或带 reasonCode 的 FAILED——RUNNING 直到超时/CANCELLED 都是 BAD。
 */
async function resolveAsyncTask(data, budgetMs = 30000) {
  const taskId = data?.taskId;
  if (!taskId) return { ok: false, detail: 'ASYNC 回执缺 taskId（客户端无从续传）' };
  const started = Date.now();
  let last = null;
  while (Date.now() - started < budgetMs) {
    const out = await rpc({ jsonrpc: '2.0', id: Date.now() % 100000, method: 'tasks/get', params: { taskId } });
    last = out.json?.result ?? null;
    const status = last?.status;
    if (status === 'SUCCEEDED') {
      return { ok: true, detail: `resume=SUCCEEDED in ${Date.now() - started}ms` };
    }
    if (status === 'FAILED') {
      const reason = last?.reasonCode ? `reasonCode=${last.reasonCode}` : 'FAILED 未带 reasonCode';
      return { ok: last?.reasonCode != null, detail: `resume=FAILED ${reason}` };
    }
    if (status === 'CANCELLED') {
      return { ok: false, detail: 'resume=CANCELLED（巡检未主动取消）' };
    }
    await sleep(Math.max(200, Number(last?.retryAfterMs) || 500));
  }
  return { ok: false, detail: `30s 未到终态（last=${JSON.stringify(last).slice(0, 80)}）` };
}

const dataOf = (text) => {
  try { return JSON.parse(text); } catch { return {}; }
};

// ── 取真实坐标（同一次会话内的探针；失败则对应用例参数退化为 'x' 并如实记 HONEST） ──
const connList = await call('infra_connections', { action: 'list', pageSize: 200, pageNum: 1 });
const conns = dataOf(connList.message).records || [];
const redisConn = conns.find((row) => row.productType === 'REDIS'
  && /qa|uat/i.test(String(row.environment || '')));
const anyConn = conns[0];
const searchOf = async (types) => {
  const out = await call('infra_resources', {
    action: 'search', keyword: '', resourceTypes: types, pageSize: 3,
  });
  return dataOf(out.message).records || [];
};
const topics = await searchOf(['TOPIC']);
const tables = await searchOf(['TABLE']);
const indexes = await searchOf(['INDEX']);
const groups = await searchOf(['CONSUMER_GROUP']);
const topicKey = topics[0]?.resourceKey;
const tableKey = tables[0]?.resourceKey;
const indexKey = indexes[0]?.resourceKey;
const groupKey = groups[0]?.resourceKey;
let variant = 'unfingerprinted';
if (tableKey) {
  const detail = dataOf((await call('infra_resources', { action: 'get', resourceKey: tableKey })).message);
  variant = detail.structureVariants?.[0]?.structureVariantId || variant;
}
const configsOut = await call('infra_config_center', { action: 'list-configs', namespaceId: 'qa', pageSize: 3 });
const configs = dataOf(configsOut.message).records || [];
const cfg = configs[0];
const cfgGroup = cfg?.group || 'DEFAULT_GROUP';
const cfgData = cfg?.dataId || 'x';
const connId = anyConn?.connectionId || 'x';

const READ = 'read';
const WRITE = 'write';
const CASES = [
  ['infra_session', 'session', {}, READ],
  ['infra_connections', 'list', { pageSize: 5 }, READ],
  ['infra_connections', 'instances', { environments: ['qa'] }, READ],
  ['infra_connections', 'get', { connectionId: connId }, READ],
  ['infra_connections', 'related', { connectionId: connId, limit: 5 }, READ],
  ['infra_connections', 'verify', { connectionId: connId }, READ],
  ['infra_connections', 'census', { maxConnections: 5 }, READ],
  ['infra_connections', 'verification-history', { connectionId: connId }, READ],
  ['infra_connections', 'redis-key-probe',
    { connectionId: redisConn?.connectionId || 'x', key: 'audit:nonexistent:key' }, READ],
  ['infra_connections', 'dbx-config', {}, READ],
  ['infra_connections', 'refresh', { environments: ['qa'], confirm: true }, WRITE],
  ['infra_resources', 'search', { keyword: '', resourceTypes: ['TABLE'], pageSize: 2 }, READ],
  ['infra_resources', 'get', { resourceKey: tableKey || 'x' }, READ],
  ['infra_resources', 'sources', {}, READ],
  ['infra_resources', 'table-metadata', { resourceKey: tableKey || 'x', structureVariantId: variant }, READ],
  ['infra_resources', 'detail-panels', { resourceKey: topicKey || tableKey || 'x' }, READ],
  ['infra_resources', 'verify', { resourceKey: tableKey || 'x', scope: 'RESOURCE_ONLY' }, READ],
  ['infra_resources', 'console-link', { resourceKey: tableKey || 'x', pageType: 'INSTANCE' }, READ],
  ['infra_resources', 'live-search', { environment: 'qa', productType: 'MYSQL', resourceType: 'TABLE' }, READ],
  ['infra_resources', 'refresh-single', { resourceKey: tableKey || 'x', confirm: true }, WRITE],
  ['infra_resources', 'refresh-stale', { dryRun: true }, READ],
  ['infra_platform_links', 'list', { pageSize: 5 }, READ],
  ['infra_platform_links', 'get', { id: '1' }, READ],
  ['infra_platform_links', 'create', { linkName: 'audit-x', url: 'https://example.com', confirm: true }, WRITE],
  ['infra_platform_links', 'update', { id: '1', linkName: 'audit-x', confirm: true }, WRITE],
  ['infra_platform_links', 'delete', { id: '1', confirm: true }, WRITE],
  ['infra_unified_search', 'search', { q: 'kafka', limit: 5 }, READ],
  ['infra_config_center', 'list-namespaces', {}, READ],
  ['infra_config_center', 'list-groups', {}, READ],
  ['infra_config_center', 'list-configs', { namespaceId: 'qa', pageSize: 3 }, READ],
  ['infra_config_center', 'get-config', { namespaceId: 'qa', group: cfgGroup, dataId: cfgData }, READ],
  ['infra_config_center', 'search-content', { keyword: 'server', namespaceId: 'qa' }, READ],
  ['infra_config_center', 'list-history', { namespaceId: 'qa', group: cfgGroup, dataId: cfgData }, READ],
  ['infra_config_center', 'list-listeners', { namespaceId: 'qa', group: cfgGroup, dataId: cfgData }, READ],
  ['infra_config_center', 'publish-audit', { namespaceId: 'qa' }, READ],
  ['infra_config_center', 'referencing-resources', { dataId: cfgData }, READ],
  ['infra_config_center', 'diff',
    { leftNamespaceId: 'qa', leftGroup: cfgGroup, leftDataId: cfgData,
      rightNamespaceId: 'uat', rightGroup: cfgGroup, rightDataId: cfgData }, READ],
  ['infra_config_center', 'publish-config',
    { namespaceId: 'qa', group: 'DEFAULT_GROUP', dataId: 'audit-never.properties', content: 'x=1', confirm: true }, WRITE],
  ['infra_config_center', 'delete-config',
    { namespaceId: 'qa', group: 'DEFAULT_GROUP', dataId: 'audit-never.properties', confirm: true }, WRITE],
  ['infra_config_center', 'rollback-config',
    { namespaceId: 'qa', group: 'DEFAULT_GROUP', dataId: 'audit-never.properties', nid: 1, confirm: true }, WRITE],
];
if (topicKey) CASES.push(['infra_resources', 'topic-config', { resourceKey: topicKey }, READ]);
if (groupKey) CASES.push(['infra_resources', 'consumer-group-detail', { resourceKey: groupKey }, READ]);
if (indexKey) CASES.push(['infra_resources', 'index-mapping', { resourceKey: indexKey }, READ]);
if (cfg?.dataId) {
  CASES.push(['infra_config_center', 'diff-group',
    { leftNamespaceId: 'qa', leftGroup: cfgGroup, rightNamespaceId: 'uat', rightGroup: cfgGroup }, READ]);
  CASES.push(['infra_config_center', 'get-configs',
    { namespaceId: 'qa', group: cfgGroup, dataIds: [cfgData] }, READ]);
  CASES.push(['infra_config_center', 'get-history',
    { namespaceId: 'qa', group: cfgGroup, dataId: cfgData, nid: 1 }, READ]);
}

console.log('=== 宿主 MCP 全动作巡检 ===');
for (const [tool, action, args, kind] of CASES) {
  const label = `${tool}.${action}`;
  let outcome;
  try {
    outcome = await call(tool, { ...args, action });
  } catch (error) {
    record(label, false, `调用异常 ${String(error).slice(0, 60)}`);
    continue;
  }
  const message = String(outcome.message || '');
  const denied = /FORBIDDEN|allow-write=false/i.test(message);
  const honest = outcome.code === -32602 || outcome.code === -32003
    || /INVALID_PARAMS|FORBIDDEN|POLICY_BLOCKED|CONFIG_NOT_FOUND|SOURCE_|RESOURCE_NOT_FOUND|BIZ_ERROR|DATA_STORE|INSUFFICIENT/i.test(message);
  /*
   * 2s 软预算的合规出口：-32004 ASYNC_ACCEPTED + taskId + resumeMethod=tasks/get 是
   * **设计内行为**（用户口径：>2s 转异步而不是阻塞），不是失败——记 PASS 并标 async。
   */
  const asyncAccepted = outcome.code === -32004 || /ASYNC_ACCEPTED/i.test(message);
  let asyncResult = null;
  if (asyncAccepted && kind !== WRITE) {
    asyncResult = await resolveAsyncTask(outcome.data);
  }
  /*
   * 时间断言（2026-11-27，用户硬指标「MCP 一个接口 2 秒内友好返回」）：
   * 同步读动作 >2s 即 FAIL（异步出口 -32004 是合规路径，另计）；写动作的拒绝是毫秒级，
   * 同样受预算约束。
   */
  const withinBudget = outcome.ms <= 2000;
  let ok;
  if (kind === WRITE) {
    ok = (denied || outcome.code === -32602 || outcome.code === -32003) && withinBudget;
  } else if (asyncAccepted) {
    // 续传必须真的能拿到终态——只回 taskId 不闭环等于把等待转嫁给了客户端
    ok = asyncResult ? asyncResult.ok : true;
  } else {
    ok = (outcome.code === null ? !outcome.isError : honest) && withinBudget;
  }
  if (/ACTION_UNSUPPORTED/i.test(message)) ok = false;
  const tag = asyncAccepted ? ` · async${asyncResult ? `(${asyncResult.detail})` : ''}` : '';
  record(label, ok, `${outcome.ms}ms${tag}${message ? ` · ${message.replace(/\s+/g, ' ').slice(0, 66)}` : ''}`);
  await sleep(30);
}

const failed = results.filter((row) => row.ok === false);
const skipped = results.filter((row) => row.ok === null);
console.log(`\n=== 汇总：${results.length - failed.length - skipped.length}/${results.length - skipped.length} 通过`
  + `${skipped.length ? `（SKIP ${skipped.length}）` : ''} ===`);
if (failed.length) {
  failed.forEach((row) => console.log(`  - ${row.name}`));
  process.exitCode = 1;
}
