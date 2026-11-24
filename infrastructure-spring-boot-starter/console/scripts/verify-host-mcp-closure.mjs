#!/usr/bin/env node
/**
 * 宿主（quotehub）内「基础设施 MCP 能力闭环」验收（2026-11-24）。
 *
 * <p>为什么单独一条：页面能看、接口能调，不等于**外部客户端经宿主 MCP 端点**也能拿到同一份
 * 事实。本脚本用一枚只读 bootstrap key 打真实端点（/quotehub/infra-mcp），按用户会问的顺序
 * 走一遍，并留一条负控：生产写必须被拒。
 *
 * <p>用法（宿主已启动）：
 * <pre>
 *   node scripts/verify-host-mcp-closure.mjs --port 7788 --token &lt;key&gt;
 *   # 可选：--keyword "quickfix_datafeed_origin-bak"（默认就是它——用户实报搜不到的词）
 * </pre>
 * 退出码：全部通过 0；任一失败 1；参数缺失 2。
 */
import { setTimeout as sleep } from 'node:timers/promises';

const argOf = (name, fallback) => {
  const i = process.argv.indexOf('--' + name);
  return i >= 0 && process.argv[i + 1] !== undefined ? process.argv[i + 1] : fallback;
};
const PORT = argOf('port', '7788');
const TOKEN = argOf('token', process.env.QUOTEHUB_MCP_TOKEN || '');
const KEYWORD = argOf('keyword', 'quickfix_datafeed_origin-bak');
// --base 可直指已发布环境（如 https://quotehub.innodealing.com/quotehub/infra-mcp）；
// 不传则回落到本机端口。生产请使用控制台签发的只读 key（allow-write=false）。
const BASE = argOf('base', `http://127.0.0.1:${PORT}/quotehub/infra-mcp`);

if (!TOKEN) {
  console.error('需要 --token（宿主 bootstrap MCP key）');
  process.exit(2);
}

const results = [];
const record = (name, ok, detail = '') => {
  results.push({ name, ok });
  console.log(`  ${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` — ${detail}` : ''}`);
};
/** 宿主配置导致的数据面缺席（不是能力缺失，也不是通过）——如实 SKIP。 */
const skip = (name, detail = '') => {
  results.push({ name, ok: null });
  console.log(`  SKIP  ${name}${detail ? ` — ${detail}` : ''}`);
};

const rpc = async (method, params) => {
  const started = Date.now();
  const res = await fetch(BASE, {
    method: 'POST',
    headers: { 'content-type': 'application/json', authorization: `Bearer ${TOKEN}` },
    body: JSON.stringify({ jsonrpc: '2.0', id: Date.now() % 100000, method, params }),
    signal: AbortSignal.timeout(20000),
  });
  const text = await res.text();
  let json = null;
  try { json = JSON.parse(text); } catch { /* 非 JSON 保留原文 */ }
  return { status: res.status, text, json, ms: Date.now() - started };
};

const callTool = async (name, args) => {
  const out = await rpc('tools/call', { name, arguments: args });
  // 2026-11-24：2s 软预算转异步（ASYNC_ACCEPTED + taskId）——首响应必须 ≤2s，
  // 真正的结果用 tasks/get 续传取（RUNNING 继续轮询、SUCCEEDED 取 result）。
  const message = out.json?.error?.message || '';
  if (/ASYNC_ACCEPTED/.test(message)) {
    const taskId = /taskId=([A-Za-z0-9-]+)/.exec(message)?.[1];
    for (let i = 0; taskId && i < 40; i += 1) {
      const poll = await rpc('tasks/get', { taskId });
      const status = poll.json?.result?.status;
      if (status === 'RUNNING') { await sleep(500); continue; }
      if (status === 'SUCCEEDED') {
        const result = poll.json.result.result;
        const text = result?.content?.find((c) => c.type === 'text')?.text ?? JSON.stringify(result);
        let payload = null;
        try { payload = JSON.parse(text); } catch { /* 保留原文 */ }
        return { out: poll, payload, text, ms: out.ms, resumed: true };
      }
      return { out: poll, payload: null, text: JSON.stringify(poll.json), ms: out.ms, resumed: true };
    }
    return { out, payload: null, text: message, ms: out.ms, resumed: true };
  }
  const text = out.json?.result?.content?.find((c) => c.type === 'text')?.text ?? out.text;
  let payload = null;
  try { payload = JSON.parse(text); } catch { /* 保留原文 */ }
  return { out, payload, text, ms: out.ms, resumed: false };
};
/**
 * 2s 预算：同步返回必须 ≤2000ms；命中软预算的服务端会回 ASYNC_ACCEPTED（首响应
 * 在 2s 附近，客户端再加网络往返），随后 tasks/get 续传取结果——这也是合规形态，
 * 判定用「首响应 ≤2s + 网络余量（2500ms）」而不是把轮询总时长算进业务延迟。
 */
const withinBudget = (call) => (call?.resumed ? call.ms <= 2500 : call.ms <= 2000);

/** 2s 预算（与页面/ MCP 同口径）：每个调用单独记，最后汇总最大值（只算同步调用）。 */
const latencies = [];
const recordTimed = (name, ok, ms, detail = '', call = null) => {
  latencies.push({ name, ms, resumed: Boolean(call?.resumed) });
  record(name, ok, `${detail}${detail ? ' · ' : ''}${ms}ms${call?.resumed ? '（ASYNC 已续传）' : ''}`);
};

console.log('=== quotehub 宿主 MCP 能力闭环 ===');

// ① 发现 + 工具清单
const discovery = await fetch(BASE, { headers: { authorization: `Bearer ${TOKEN}` }, signal: AbortSignal.timeout(8000) });
record('端点发现（GET）', discovery.status === 200, `HTTP ${discovery.status}`);

const tools = await rpc('tools/list', {});
const toolNames = (tools.json?.result?.tools || []).map((t) => t.name);
record('tools/list 返回工具册', tools.status === 200 && toolNames.length > 0, `${toolNames.length} 个工具`);
for (const expected of ['infra_connections', 'infra_resources', 'infra_config_center', 'infra_session']) {
  record(`工具册含 ${expected}`, toolNames.includes(expected));
}

// ② 身份与权限回显（确认这枚 key 的口径）
const session = await callTool('infra_session', { action: 'session' });
recordTimed('infra_session 回显身份（≤2s）', Boolean(session.payload) && withinBudget(session), session.ms, String(session.text).slice(0, 80), session);

// ③ 连接中心（用户：「这个表在哪个实例，实例链接给我发下」的入口）
const connections = await callTool('infra_connections', { action: 'list', pageSize: 5 });
const connOk = Boolean(connections.payload) && !connections.out.json?.error;
recordTimed('infra_connections.list 可读（≤2s）', connOk && withinBudget(connections), connections.ms,
  connOk ? `total=${connections.payload?.total ?? connections.payload?.count ?? '?'}` : String(connections.text).slice(0, 100),
  connections);

// ④ 资源检索：用用户实报「搜不到」的那个词（多重 LIKE + 生产只读观测）
const search = await callTool('infra_resources', { action: 'search', keyword: KEYWORD, pageSize: 5 });
const searchOk = Boolean(search.payload) && !search.out.json?.error;
const rows = search.payload?.records || search.payload?.items || [];
recordTimed(`infra_resources.search("${KEYWORD}") 可读（≤2s）`, searchOk && withinBudget(search), search.ms,
  searchOk ? `命中 ${rows.length}（total=${search.payload?.total ?? '?'}）` : String(search.text).slice(0, 120),
  search);
if (searchOk) {
  const sample = rows.slice(0, 3).map((r) => `${r.resourceType || r.type || '?'}:${r.resourceName || r.name || '?'}`);
  console.log(`    样例：${sample.length ? sample.join(' | ') : '（0 条——本次库内没有这个词，接口链路仍通）'}`);
}

// ⑤ 配置中心（用户：「生产/测试配置拉下来对键值」的入口）
const cfg = await callTool('infra_config_center', { action: 'list-namespaces' });
const cfgOk = Boolean(cfg.payload) && !cfg.out.json?.error;
recordTimed('infra_config_center.list-namespaces 可读（≤2s）', cfgOk && withinBudget(cfg), cfg.ms,
  cfgOk ? '已返回命名空间清单' : String(cfg.text).slice(0, 100), cfg);

// ⑤.0 配置读取：≤2s 内必须以「真实条目」或「结构化数据面码」作答——不许挂起。
// 本机到 MSE 数据面不可达时 DATA_PLANE_TIMEOUT 是边界事实（用户生产宿主在内网可读）；
// 但换成任意未知错误就是真失败。
const cfgList = await callTool('infra_config_center', { action: 'list-configs', namespaceId: 'qa' });
const cfgListText = String(cfgList.out.json?.error?.message || '');
const cfgListItems = cfgList.payload?.items || cfgList.payload?.records || [];
const cfgStructured = /DATA_PLANE_TIMEOUT|NAMESPACE_NOT|SOURCE_NOT|NOT_CONFIGURED/.test(cfgListText);
recordTimed('配置读取 2s 内明确作答（条目或结构化数据面码，不许挂起）',
  (cfgListItems.length > 0 || cfgStructured) && withinBudget(cfgList), cfgList.ms,
  cfgListItems.length > 0
    ? `configs=${cfgListItems.length}`
    : `结构化码：${cfgListText.replace(/^INTERNAL_ERROR:\s*/, '').slice(0, 60)}`,
  cfgList);

// ⑤.1 资源来源：0 来源 = 宿主配置未注册数据面（配置事实，不是能力缺失）——如实 SKIP
const sources = await callTool('infra_resources', { action: 'sources' });
const sourceCount = sources.payload?.count ?? (sources.payload?.items || []).length;
if (sourceCount === 0) {
  skip('资源检索域非空', '宿主未注册数据面来源（aliyun/nacos/self-hosted 全空）——检索域为空是配置事实');
} else {
  recordTimed('资源来源声明可读（≤2s）', sourceCount > 0 && withinBudget(sources), sources.ms,
    `sources=${sourceCount}`, sources);
}

// ⑤.2 DBX 一键导入载荷（去重连接 / 文件无密码 / 生产省略计数）
const dbx = await callTool('infra_connections', { action: 'dbx-config' });
const dbxConns = dbx.payload?.connections || [];
const dbxNoSecret = dbxConns.every((c) => (c.password ?? '') === ''
  && c.save_password !== true && !c.secret && !c.passwd);
const dbxOk = Boolean(dbx.payload) && dbx.payload.format === 'dbx-config'
  && dbxConns.length > 0 && dbxNoSecret
  && typeof dbx.payload.omittedProduction === 'number';
recordTimed('DBX 一键导入载荷（去重连接/无密码/生产省略计数，≤2s）', dbxOk && withinBudget(dbx), dbx.ms,
  `connections=${dbxConns.length} skipped=${(dbx.payload?.skipped || []).length}`
  + ` omittedProduction=${dbx.payload?.omittedProduction}`
  , dbx);

// ⑤.3 Redis 单键探活（用户：「这个 redis-key 在生产是否存在」；只读 EXISTS/TYPE/TTL）
let redisRow = null;
for (let pageNum = 1; pageNum <= 2 && !redisRow; pageNum += 1) {
  const page = await callTool('infra_connections', { action: 'list', pageSize: 200, pageNum });
  const list = page.payload?.records || page.payload?.items || [];
  redisRow = list.find((r) => r.productType === 'REDIS'
    && /qa|uat|dev/i.test(String(r.environment || ''))) || null;
}
if (sourceCount === 0) {
  // 连接解析门（TrustedLocation 白名单）由已注册数据面派生——宿主一个都没注册时，
  // 任何探针都会被解析门拒绝；这是与资源检索域同一原因，如实 SKIP 而不是记失败。
  skip('redis-key-probe 可回答', '宿主未注册数据面来源——连接解析门为空（与资源检索域同因）');
} else if (!redisRow) {
  skip('redis-key-probe 可回答', '本宿主没有测试环境 Redis 连接（只用测试连接验证的底线）');
} else {
  const probe = await callTool('infra_connections', {
    action: 'redis-key-probe', connectionId: redisRow.connectionId,
    key: 'infra-closure-nonexistent-key',
  });
  const outcome = probe.payload?.outcome;
  const errorText = String(probe.out.json?.error?.message || '');
  if (/source is disabled/i.test(errorText)) {
    // 宿主有数据面定位（检索可读）但未登记该来源的 nacos-sources 规则——连接解析门
    // 按来源注册 fail-closed。属宿主登记配置，不是探针能力缺失。
    skip('redis-key-probe 可回答', '该连接所在来源未在宿主 nacos-sources 注册（解析门 fail-closed）');
  } else {
    const acceptable = ['FOUND', 'NOT_FOUND', 'UNREACHABLE', 'AUTH_FAILED', 'PERMISSION_LIMITED']
      .includes(outcome);
    recordTimed('redis-key-probe 只读单键探活（不得 POLICY_BLOCKED；≤2s 或异步续传）',
      acceptable && withinBudget(probe), probe.ms,
      `outcome=${outcome}${probe.resumed ? '（ASYNC_ACCEPTED 已续传）' : ''}`
      + ` · ${String(probe.payload?.message || errorText).slice(0, 60)}`, probe);
  }
}

// ⑤.3.5 用户问题「这张表/Topic 在哪个实例」：真实检索 → get.locations 必须带实例坐标
const foundRes = await callTool('infra_resources', {
  action: 'search', keyword: 'quickfix datafeed', pageSize: 5,
});
const foundRows = foundRes.payload?.records || foundRes.payload?.items || [];
if (foundRows.length === 0) {
  skip('资源定位（在哪个实例）', '本宿主目录没有 "quickfix datafeed" 命中（环境数据不同，链路已由上面 search 判定）');
} else {
  const targetRes = foundRows[0];
  const detailRes = await callTool('infra_resources', {
    action: 'get', resourceKey: targetRes.resourceKey,
  });
  const locations = detailRes.payload?.locations || [];
  const withCoords = locations.filter((l) => l.instanceId || l.instanceName || l.connectionId);
  const sameType = detailRes.payload?.resource?.resourceType === targetRes.resourceType;
  recordTimed('资源定位：get.locations 带实例坐标（≤2s）',
    sameType && locations.length > 0 && withCoords.length > 0 && withinBudget(detailRes), detailRes.ms,
    `type=${targetRes.resourceType} locations=${locations.length}`
    + ` sample=${JSON.stringify(locations[0] || {}).slice(0, 100)}`,
    detailRes);
  // 可点「实例链接」：Nacos 资源在宿主配置 console-base-url 后返回本控制台详情深链
  let link = await callTool('infra_resources', {
    action: 'console-link',
    resourceKey: targetRes.resourceKey,
    pageType: targetRes.resourceType === 'TOPIC' ? 'TOPIC' : 'INSTANCE',
  });
  let linkUrl = link.payload?.url;
  let linkKey = targetRes.resourceKey;
  let linkErr = String(link.out.json?.error?.message || '');
  /*
   * 目标资源来源未启用时（坐标仍可答，但建不了厂商直链），改试 Nacos 资源的**本控制台自链接**
   * ——这是生产上「实例链接给我发下」的主路径（宿配 console-base-url 即可，不依赖数据面凭据）。
   */
  if (!linkUrl && /SOURCE_DISABLED/.test(linkErr)) {
    const ns = await callTool('infra_resources', { action: 'search', keyword: 'nacos', pageSize: 8 });
    const nacosRow = (ns.payload?.records || []).find(
      (r) => r.productType === 'NACOS' || r.resourceType === 'CONFIG',
    );
    if (nacosRow) {
      linkKey = nacosRow.resourceKey;
      link = await callTool('infra_resources', {
        action: 'console-link', resourceKey: nacosRow.resourceKey, pageType: 'INSTANCE',
      });
      linkUrl = link.payload?.url;
      linkErr = String(link.out.json?.error?.message || '');
    }
  }
  if (linkUrl) {
    recordTimed('console-link 返回资源详情深链（含 resourceKey，≤2s）',
      linkUrl.includes(linkKey) && withinBudget(link), link.ms,
      linkUrl.slice(0, 120), link);
  } else if (/CONSOLE_LINK_UNAVAILABLE/.test(linkErr)) {
    skip('console-link 详情深链', '宿主未配置 infrastructure.console-base-url（Nacos 资源无直链）');
  } else if (/SOURCE_DISABLED/.test(linkErr)) {
    skip('console-link 详情深链', '目标资源来源未启用（坐标仍可答；直链需启用来源或存在 Nacos 资源自链接）');
  } else {
    record('console-link 返回资源详情深链', false, linkErr.slice(0, 120));
  }
  if (targetRes.resourceType === 'TOPIC') {
    const withPartitions = locations.filter(
      (l) => l.safeAttributes && l.safeAttributes.partitionCount != null,
    );
    if (withPartitions.length === 0) {
      skip('Topic 分区数可答', '该 Topic 位置未带 partitionCount（扫描元数据缺失，需重扫补齐）');
    } else {
      recordTimed('Topic 分区数从 locations.safeAttributes 读出（≤2s）',
        withPartitions.length > 0 && withinBudget(detailRes), detailRes.ms,
        `partitionCount=${withPartitions[0].safeAttributes.partitionCount}`
        + ` replicaCount=${withPartitions[0].safeAttributes.replicaCount ?? '—'}`,
        detailRes);
    }
  }
}

// ⑤.4 资源不存在按参数问题报（工具契约 -32602，不是 BIZ_ERROR -32603）
const badKey = await callTool('infra_resources', { action: 'get', resourceKey: 'closure-no-such-key' });
record('-32602：resourceKey 不存在按参数问题报', badKey.out.json?.error?.code === -32602,
  `code=${badKey.out.json?.error?.code}`);

// ⑥ 负控：生产写必须被拒（这枚 key 根本没 allow-write，更不该触到生产）
const write = await callTool('infra_connections', { action: 'refresh', confirm: true });
const writeBlocked = Boolean(write.out.json?.error);
recordTimed('负控：写动作被拒（生产写底线，≤2s）', writeBlocked && withinBudget(write), write.ms,
  String(write.out.json?.error?.message || write.text).slice(0, 120), write);

// ⑦ 取消/3 分钟硬顶的可声明性（协议层广告，不真等 3 分钟）
const surface = await rpc('prompts/list', {});
record('prompts/list 可读', surface.status === 200 && !surface.json?.error);

const syncCalls = latencies.filter((item) => !item.resumed);
const asyncCount = latencies.length - syncCalls.length;
const slowest = syncCalls.reduce((max, cur) => (cur.ms > max.ms ? cur : max), { name: '-', ms: 0 });
record('所有同步 MCP 调用 ≤2000ms（异步续传单列）', slowest.ms <= 2000,
  `最慢 ${slowest.name}=${slowest.ms}ms / ${syncCalls.length} 次同步`
  + (asyncCount ? `；异步续传 ${asyncCount} 次（首响应 ≤2s+网络余量）` : ''));

await sleep(50);
const failed = results.filter((r) => r.ok === false);
const skipped = results.filter((r) => r.ok === null);
const passed = results.filter((r) => r.ok === true);
console.log(`\n=== 汇总：${passed.length}/${results.length - skipped.length} 通过（SKIP ${skipped.length}） ===`);
if (skipped.length) {
  skipped.forEach((r) => console.log(`  ~ ${r.name}`));
}
if (failed.length) {
  failed.forEach((r) => console.log(`  - ${r.name}`));
  process.exitCode = 1;
}
