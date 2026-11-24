#!/usr/bin/env node
/**
 * 宿主 MCP「可取消 + 异步续传」真机验收（2026-11-24）。
 *
 * 用户令：所有 MCP 请求必须可被客户端 cancel；超过 2s 软预算转异步（taskId），
 * 3 分钟硬顶自动掐断。本脚本用**真实慢探针**（UAT TOPIC 的 detail-panels——
 * 本机到 Kafka 不可达，连接/操作超时必然 >2s）走一遍：
 *
 *   ① 首次响应 ≤2s+网络余量 → ASYNC_ACCEPTED 且带 taskId；
 *   ② tasks/get 立即查 → RUNNING/SUCCEEDED（续传入口存在，不是死胡同）；
 *   ③ notifications/cancelled(requestId) → tasks/get 得到「已取消」（客户端能叫停）；
 *   ④ 未知 taskId → -32602；空请求号的取消通知不报错；
 *   ⑤ 服务卡 GET 声明 notifications/cancelled + hardCeilingMs + resumeMethod。
 *
 * 数据面可达时慢调用不存在 → 如实 SKIP ②③（不是失败）。
 *
 * 用法：node scripts/verify-host-mcp-cancel.mjs --port 7788 --token <key>
 * 退出码：通过 0；失败 1；参数缺失 2。
 */
import { setTimeout as sleep } from 'node:timers/promises';

const argOf = (name, fallback) => {
  const i = process.argv.indexOf('--' + name);
  return i >= 0 && process.argv[i + 1] !== undefined ? process.argv[i + 1] : fallback;
};
const PORT = argOf('port', '7788');
const TOKEN = argOf('token', process.env.QUOTEHUB_MCP_TOKEN || '');
// --base 可直指已发布环境；生产请用控制台签发的只读 key。
const BASE = argOf('base', `http://127.0.0.1:${PORT}/quotehub/infra-mcp`);
if (!TOKEN) { console.error('需要 --token（宿主只读 MCP key）'); process.exit(2); }

const results = [];
const record = (name, ok, detail = '') => {
  results.push({ name, ok });
  console.log(`  ${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` — ${detail}` : ''}`);
};
const skip = (name, detail = '') => {
  results.push({ name, ok: null });
  console.log(`  SKIP  ${name}${detail ? ` — ${detail}` : ''}`);
};

let seq = 1000;
const rpc = async (method, params, id = ++seq) => {
  const started = Date.now();
  const res = await fetch(BASE, {
    method: 'POST',
    headers: { 'content-type': 'application/json', authorization: `Bearer ${TOKEN}` },
    body: JSON.stringify({ jsonrpc: '2.0', id, method, params }),
    signal: AbortSignal.timeout(20000),
  });
  const text = await res.text();
  let json = null;
  try { json = JSON.parse(text); } catch { /* 通知返回空体属正常 */ }
  return { status: res.status, json, text, ms: Date.now() - started, id };
};
const callWithId = async (id, name, args) => {
  const out = await rpc('tools/call', { name, arguments: args }, id);
  const text = out.json?.result?.content?.find((c) => c.type === 'text')?.text ?? out.text;
  let payload = null;
  try { payload = JSON.parse(text); } catch { /* 保留原文 */ }
  return { ...out, payload };
};
const taskGet = async (taskId) => {
  const out = await rpc('tasks/get', { taskId });
  return out;
};

console.log('=== 宿主 MCP 可取消 / 异步续传 ===');

// 服务卡声明（静态广告面）
const cardRes = await fetch(BASE, { headers: { authorization: `Bearer ${TOKEN}` }, signal: AbortSignal.timeout(8000) });
let card = null;
try { card = await cardRes.json(); } catch { /* ignore */ }
const cancellation = card?.capabilities?.cancellation || card?.cancellation || {};
record('服务卡声明取消/硬顶/续传',
  cancellation.notification === 'notifications/cancelled'
  && Number(cancellation.hardCeilingMs) === 180000
  && cancellation.resumeMethod === 'tasks/get',
  JSON.stringify(cancellation).slice(0, 160));

// 慢探针①：配置中心读一个测试命名空间。宿主把该测试实例指向不可达端点时
// （如本机黑洞 / 内网不可达 MSE），Nacos 请求超时 >2s → 必然触发异步面；
// 读动作只读、只碰测试环境实例（qa/uat），符合「验证只用测试环境」底线。
let slow = null;
{
  const probeId = `cancel-probe-cc-${Date.now()}`;
  const probe = await callWithId(probeId, 'infra_config_center', {
    action: 'list-configs', namespaceId: 'qa', pageSize: 5,
  });
  const probeMsg = String(probe.json?.error?.message
    || probe.json?.result?.content?.find((c) => c.type === 'text')?.text || '');
  const taskId = /taskId=([A-Za-z0-9-]+)/.exec(probeMsg)?.[1];
  console.log(`  · 慢探针① 配置中心 qa ${probe.ms}ms ${/ASYNC_ACCEPTED/.test(probeMsg) ? 'ASYNC' : 'sync'}`);
  if (/ASYNC_ACCEPTED/.test(probeMsg) && taskId) slow = { probeId, probe, taskId, msg: probeMsg };
}

// 找慢探针样本：verify ALL_LOCATIONS 逐个位置真实连接（连接超时 3s），
// 不可达位置 ≥2 个即可稳定越过 2s 软预算。优先物理位置多的资源，其次任意资源。
// 不同宿主注册的数据面不同（并行会话重启会换配置），按候选词逐个收集，别因单样本缺失中止。
const candidates = [];
for (const keyword of ['order', 'kite', 'quickfix datafeed', 'topic']) {
  const search = await callWithId(++seq, 'infra_resources', {
    action: 'search', keyword, pageSize: 10,
  });
  const searchText = search.json?.result?.content?.find((c) => c.type === 'text')?.text ?? search.text;
  let rows = [];
  try { rows = JSON.parse(searchText)?.records || []; } catch { /* ignore */ }
  for (const row of rows) {
    if (row?.resourceKey && !candidates.some((c) => c.resourceKey === row.resourceKey)) candidates.push(row);
  }
  if (candidates.some((r) => (r.physicalResourceCount || 0) >= 2)) break;
}
candidates.sort((a, b) => (b.physicalResourceCount || 0) - (a.physicalResourceCount || 0));

for (const row of candidates.slice(0, 3)) {
  if (slow) break;
  const probeId = `cancel-probe-${Date.now()}-${candidates.indexOf(row)}`;
  const probe = await callWithId(probeId, 'infra_resources', {
    action: 'verify', resourceKey: row.resourceKey, scope: 'ALL_LOCATIONS',
  });
  const probeMsg = String(probe.json?.error?.message
    || probe.json?.result?.content?.find((c) => c.type === 'text')?.text || '');
  const taskId = /taskId=([A-Za-z0-9-]+)/.exec(probeMsg)?.[1];
  console.log(`  · 慢探针② ${row.resourceType}/${String(row.resourceName).slice(0, 28)} ${probe.ms}ms ${/ASYNC_ACCEPTED/.test(probeMsg) ? 'ASYNC' : 'sync'}`);
  if (/ASYNC_ACCEPTED/.test(probeMsg) && taskId) {
    slow = { probeId, probe, taskId, msg: probeMsg };
  }
}

if (!slow) {
  skip('慢调用 2s → ASYNC_ACCEPTED + taskId', `候选 ${candidates.length} 个资源 verify 均未越过软预算（数据面可达或快速失败）`);
  skip('tasks/get 续传入口', '无异步任务可查');
  skip('客户端 cancel 兑现', '无异步任务可取消');
} else {
  const { probeId, probe, taskId } = slow;
  record('慢调用 2s → ASYNC_ACCEPTED + taskId',
    Boolean(taskId) && probe.ms <= 2600,
    `${probe.ms}ms taskId=${taskId}`);
  const first = await taskGet(taskId);
  const status = first.json?.result?.status;
  record('tasks/get 续传入口（RUNNING/SUCCEEDED）',
    status === 'RUNNING' || status === 'SUCCEEDED',
    `status=${status || first.json?.error?.message}`);

  // 客户端取消：requestId 指回原 tools/call 的 JSON-RPC id
  const cancel = await rpc('notifications/cancelled', { requestId: probeId, reason: '用户切走页面' });
  record('notifications/cancelled 被接收（202/空体）',
    cancel.status >= 200 && cancel.status < 300,
    `HTTP ${cancel.status}`);

  let cancelled = false;
  let cancelDetail = '';
  for (let i = 0; i < 20; i += 1) {
    const poll = await taskGet(taskId);
    const pollStatus = poll.json?.result?.status;
    const pollErr = String(poll.json?.error?.message || '');
    if (pollStatus === 'CANCELLED' || /取消|cancel/i.test(pollErr)) {
      cancelled = true;
      cancelDetail = pollStatus || pollErr;
      break;
    }
    if (pollStatus === 'SUCCEEDED') {
      cancelDetail = '任务在取消前已成功（竞态，非失败）';
      break;
    }
    await sleep(200);
  }
  if (/竞态/.test(cancelDetail)) {
    record('客户端 cancel 兑现', false, cancelDetail);
  } else {
    record('客户端 cancel 兑现（tasks/get 见已取消）', cancelled, cancelDetail);
  }
}

// 未知 taskId 按参数问题报（-32602）
const unknown = await taskGet(`no-such-task-${Date.now()}`);
record('未知 taskId → -32602', unknown.json?.error?.code === -32602,
  String(unknown.json?.error?.message || '').slice(0, 80));

// 空请求号取消：通知不应报错
const noop = await rpc('notifications/cancelled', {});
record('空请求号取消不报错', noop.status >= 200 && noop.status < 300, `HTTP ${noop.status}`);

const failed = results.filter((r) => r.ok === false);
const skipped = results.filter((r) => r.ok === null);
console.log(`\n=== 汇总：${results.length - failed.length - skipped.length}/${results.length - skipped.length} 通过（SKIP ${skipped.length}） ===`);
if (failed.length) {
  failed.forEach((r) => console.log(`  - ${r.name}`));
  process.exitCode = 1;
}
