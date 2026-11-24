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
const BASE = `http://127.0.0.1:${PORT}/quotehub/infra-mcp`;

if (!TOKEN) {
  console.error('需要 --token（宿主 bootstrap MCP key）');
  process.exit(2);
}

const results = [];
const record = (name, ok, detail = '') => {
  results.push({ name, ok });
  console.log(`  ${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` — ${detail}` : ''}`);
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
  const text = out.json?.result?.content?.find((c) => c.type === 'text')?.text ?? out.text;
  let payload = null;
  try { payload = JSON.parse(text); } catch { /* 保留原文 */ }
  return { out, payload, text, ms: out.ms };
};
/** 2s 预算（与页面/ MCP 同口径）：每个调用单独记，最后汇总最大值。 */
const latencies = [];
const recordTimed = (name, ok, ms, detail = '') => {
  latencies.push({ name, ms });
  record(name, ok, `${detail}${detail ? ' · ' : ''}${ms}ms`);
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
recordTimed('infra_session 回显身份（≤2s）', Boolean(session.payload) && session.ms <= 2000, session.ms, String(session.text).slice(0, 80));

// ③ 连接中心（用户：「这个表在哪个实例，实例链接给我发下」的入口）
const connections = await callTool('infra_connections', { action: 'list', pageSize: 5 });
const connOk = Boolean(connections.payload) && !connections.out.json?.error;
recordTimed('infra_connections.list 可读（≤2s）', connOk && connections.ms <= 2000, connections.ms,
  connOk ? `total=${connections.payload?.total ?? connections.payload?.count ?? '?'}` : String(connections.text).slice(0, 100));

// ④ 资源检索：用用户实报「搜不到」的那个词（多重 LIKE + 生产只读观测）
const search = await callTool('infra_resources', { action: 'search', keyword: KEYWORD, pageSize: 5 });
const searchOk = Boolean(search.payload) && !search.out.json?.error;
const rows = search.payload?.records || search.payload?.items || [];
recordTimed(`infra_resources.search("${KEYWORD}") 可读（≤2s）`, searchOk && search.ms <= 2000, search.ms,
  searchOk ? `命中 ${rows.length}（total=${search.payload?.total ?? '?'}）` : String(search.text).slice(0, 120));
if (searchOk) {
  const sample = rows.slice(0, 3).map((r) => `${r.resourceType || r.type || '?'}:${r.resourceName || r.name || '?'}`);
  console.log(`    样例：${sample.length ? sample.join(' | ') : '（0 条——本次库内没有这个词，接口链路仍通）'}`);
}

// ⑤ 配置中心（用户：「生产/测试配置拉下来对键值」的入口）
const cfg = await callTool('infra_config_center', { action: 'list-namespaces' });
const cfgOk = Boolean(cfg.payload) && !cfg.out.json?.error;
recordTimed('infra_config_center.list-namespaces 可读（≤2s）', cfgOk && cfg.ms <= 2000, cfg.ms,
  cfgOk ? '已返回命名空间清单' : String(cfg.text).slice(0, 100));

// ⑥ 负控：生产写必须被拒（这枚 key 根本没 allow-write，更不该触到生产）
const write = await callTool('infra_connections', { action: 'refresh', confirm: true });
const writeBlocked = Boolean(write.out.json?.error);
recordTimed('负控：写动作被拒（生产写底线，≤2s）', writeBlocked && write.ms <= 2000, write.ms,
  String(write.out.json?.error?.message || write.text).slice(0, 120));

// ⑦ 取消/3 分钟硬顶的可声明性（协议层广告，不真等 3 分钟）
const surface = await rpc('prompts/list', {});
record('prompts/list 可读', surface.status === 200 && !surface.json?.error);

const slowest = latencies.reduce((max, cur) => (cur.ms > max.ms ? cur : max), { name: '-', ms: 0 });
record('所有 MCP 调用 ≤2000ms（2s 预算）', slowest.ms <= 2000,
  `最慢 ${slowest.name}=${slowest.ms}ms / ${latencies.length} 次`);

await sleep(50);
const failed = results.filter((r) => !r.ok);
console.log(`\n=== 汇总：${results.length - failed.length}/${results.length} 通过 ===`);
if (failed.length) {
  failed.forEach((r) => console.log(`  - ${r.name}`));
  process.exitCode = 1;
}
