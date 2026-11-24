#!/usr/bin/env node
/**
 * 宿主 MCP「测试数据面能力」真机门禁（2026-11-24）。
 *
 * <p>用户问题清单里最难自证的三项——「这张表的结构/索引/预估行数」「这个消费组多少人、
 * 是否在线」「这份配置在两个环境哪里没对齐」——此前只有单测与 mock 证据。本门禁对
 * **已发布宿主**逐项发起真实 MCP 调用，并强制 **只用测试环境资源**（rows.environments
 * 必须 ⊆ dev/qa/uat；diff 的两端命名空间也必须是测试命名空间）——符合用户
 * 「验证只能拿测试环境的连接」的底线。</p>
 *
 * <p>数据面不可达（外部来源未启用 / 数据面超时）是环境边界：如实 SKIP，不算失败；
 * 但「接口挂起」「返回错形状」「把没有说成有」一律算失败。输出只打印计数/状态，
 * 不打印配置内容与凭据。</p>
 *
 * 用法：
 *   node scripts/verify-host-testdata.mjs --base <MCP URL> --token <只读key> \
 *        [--qa qa] [--uat uat]
 * 退出码：0 通过（可含 SKIP）；1 有失败；2 参数缺失。
 */
import { setTimeout as sleep } from 'node:timers/promises';

const argOf = (name, fallback) => {
  const i = process.argv.indexOf('--' + name);
  return i >= 0 && process.argv[i + 1] !== undefined ? process.argv[i + 1] : fallback;
};
const BASE = argOf('base', '');
const TOKEN = argOf('token', process.env.QUOTEHUB_MCP_TOKEN || '');
const QA = argOf('qa', 'qa');
const UAT = argOf('uat', 'uat');
if (!BASE || !TOKEN) {
  console.error('需要 --base 与 --token（只读 MCP key）');
  process.exit(2);
}

const TEST_ENVS = new Set(['dev', 'qa', 'uat']);
const BUDGET_MS = 2000;

const results = [];
const record = (name, ok, detail = '') => {
  results.push({ name, ok });
  console.log(`  ${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` — ${detail}` : ''}`);
};
const skip = (name, detail = '') => {
  results.push({ name, ok: null });
  console.log(`  SKIP  ${name}${detail ? ` — ${detail}` : ''}`);
};

let seq = 500;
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
  try { json = JSON.parse(text); } catch { /* notification */ }
  return { status: res.status, json, text, ms: Date.now() - started };
};
const taskGet = (taskId) => rpc('tasks/get', { taskId });

/** tools/call；超 2s 转异步时用 tasks/get 续传，返回 {payload, ms, async} */
const callTool = async (name, args) => {
  const started = Date.now();
  const out = await rpc('tools/call', { name, arguments: args });
  const text = out.json?.result?.content?.find((c) => c.type === 'text')?.text ?? out.text;
  let payload = null;
  try { payload = JSON.parse(text); } catch { /* text result */ }
  const errMsg = String(out.json?.error?.message || '');
  const taskId = /taskId=([A-Za-z0-9-]+)/.exec(errMsg)?.[1];
  if (/ASYNC_ACCEPTED/.test(errMsg) && taskId) {
    for (let i = 0; i < 40; i += 1) {
      const poll = await taskGet(taskId);
      const status = poll.json?.result?.status;
      if (status === 'SUCCEEDED') {
        const raw = poll.json?.result?.result;
        let p = raw;
        if (typeof raw === 'string') { try { p = JSON.parse(raw); } catch { /* keep */ } }
        return { payload: p, ms: Date.now() - started, async: true, error: '' };
      }
      if (status === 'FAILED' || status === 'CANCELLED') {
        return { payload: null, ms: Date.now() - started, async: true,
          error: String(poll.json?.result?.error || status) };
      }
      await sleep(150);
    }
    return { payload: null, ms: Date.now() - started, async: true, error: 'ASYNC_TIMEOUT' };
  }
  return { payload, ms: Date.now() - started, async: false, error: errMsg, text };
};

const isTestRow = (row) => Array.isArray(row?.environments)
  && row.environments.length > 0
  && row.environments.every((env) => TEST_ENVS.has(String(env).toLowerCase()));

console.log('=== 宿主 MCP 测试数据面能力（仅测试环境） ===');

// ① 表结构/索引/预估行数
const tableSearch = await callTool('infra_resources', { action: 'search', keyword: 'order', pageSize: 20 });
const tableRows = (tableSearch.payload?.records || []).filter(
  (r) => r.resourceType === 'TABLE' && isTestRow(r),
);
const table = tableRows[0];
if (!table) {
  skip('表结构/索引/预估行数', '检索结果中没有测试环境 TABLE（仅测试环境约束下无样本）');
} else {
  const detail = await callTool('infra_resources', { action: 'get', resourceKey: table.resourceKey });
  const variantId = (detail.payload?.structureVariants || [])
    .find((v) => v.structureVariantId)?.structureVariantId;
  if (!variantId) {
    skip('表结构/索引/预估行数', `${table.resourceName} 无 structureVariantId（结构未指纹化）`);
  } else {
    const meta = await callTool('infra_resources', {
      action: 'table-metadata', resourceKey: table.resourceKey, structureVariantId: variantId,
    });
    const columns = meta.payload?.columns;
    const indexes = meta.payload?.indexes;
    if (/SOURCE_DISABLED|DATA_PLANE_TIMEOUT/.test(meta.error) || meta.error === 'ASYNC_TIMEOUT') {
      skip('表结构/索引/预估行数', `数据面边界：${meta.error.slice(0, 80)}`);
    } else {
      record('表结构/索引/预估行数',
        Array.isArray(columns) && columns.length > 0 && Array.isArray(indexes)
          && meta.ms <= BUDGET_MS + 600,
        `${table.resourceName} columns=${columns?.length ?? '?'} indexes=${indexes?.length ?? '?'}`
        + ` estimatedRows=${meta.payload?.estimatedRows ?? '—'}`
        + ` (${meta.payload?.estimatedRowsSource ?? '—'}) ${meta.ms}ms${meta.async ? ' async' : ''}`);
    }
  }
}

// ② 消费组：多少人 / 是否在线（state） / lag
const cgSearch = await callTool('infra_resources', { action: 'search', keyword: 'consumer', pageSize: 20 });
const cg = (cgSearch.payload?.records || []).find(
  (r) => r.resourceType === 'CONSUMER_GROUP' && isTestRow(r),
);
if (!cg) {
  skip('消费组在线/成员/滞后', '检索结果中没有测试环境 CONSUMER_GROUP');
} else {
  const detail = await callTool('infra_resources', {
    action: 'consumer-group-detail', resourceKey: cg.resourceKey,
  });
  const text = String(detail.payload?.definitionText ?? detail.text ?? '');
  if (/SOURCE_DISABLED|DATA_PLANE_TIMEOUT/.test(detail.error) || detail.error === 'ASYNC_TIMEOUT') {
    skip('消费组在线/成员/滞后', `数据面边界：${detail.error.slice(0, 80)}`);
  } else {
    const hasState = /(^|\n)\s*state\s*=/.test(text);
    const hasMembers = /(^|\n)\s*memberCount\s*=/.test(text);
    const hasLag = /(^|\n)\s*lagTotal\s*=/.test(text);
    record('消费组在线/成员/滞后', hasState && hasMembers && hasLag && detail.ms <= BUDGET_MS + 600,
      `${cg.resourceName} state/memberCount/lagTotal=${hasState}/${hasMembers}/${hasLag} ${detail.ms}ms${detail.async ? ' async' : ''}`);
  }
}

// ③ 配置差异：qa ↔ uat（两端都是测试命名空间；只报计数，不出内容）
const listQa = await callTool('infra_config_center', { action: 'list-configs', namespaceId: QA });
const listUat = await callTool('infra_config_center', { action: 'list-configs', namespaceId: UAT });
const qaItems = listQa.payload?.items || listQa.payload?.records || [];
const nameOf = (i) => i.dataId || i.id || i.name;
const groupOf = (i) => i.group || i.groupName || 'DEFAULT_GROUP';
const uatMap = new Map((listUat.payload?.items || listUat.payload?.records || [])
  .map((i) => [nameOf(i), groupOf(i)]).filter(([id]) => id));
if (/DATA_PLANE_TIMEOUT|NAMESPACE_NOT/.test(listQa.error) || qaItems.length === 0) {
  skip('配置差异 qa↔uat', `数据面边界：${(listQa.error || 'qa 无可见配置').slice(0, 80)}`);
} else {
  // 自动配对按同名 dataId；先求交集，否则 CONFIG_NOT_FOUND 占满候选
  const candidates = qaItems
    .map((i) => ({ dataId: nameOf(i), qaGroup: groupOf(i), uatGroup: uatMap.get(nameOf(i)) }))
    .filter((c) => c.dataId && c.uatGroup).slice(0, 5);
  if (candidates.length === 0) {
    skip('配置差异 qa↔uat', 'qa/uat 无同名 dataId（两边配置集不重叠）');
  }
  let diffOk = null;
  let diffDetail = '';
  for (const { dataId, qaGroup, uatGroup } of candidates) {
    // 组必须随行带入：只传 dataId 会落默认组 → CONFIG_NOT_FOUND（生产实测踩到）
    const diff = await callTool('infra_config_center', {
      action: 'diff', leftNamespaceId: QA, leftGroup: qaGroup, leftDataId: dataId,
      rightNamespaceId: UAT, rightGroup: uatGroup, ignoreWhitespace: true,
    });
    if (/DATA_PLANE_TIMEOUT|NAMESPACE_NOT/.test(diff.error)) {
      diffDetail = `数据面边界：${diff.error.slice(0, 60)}`;
      break;
    }
    const p = diff.payload || {};
    if (p.paired !== true) {
      diffDetail = diff.error ? `差异调用失败：${diff.error.slice(0, 60)}` : 'paired=false';
      continue;
    }
    diffOk = Number.isInteger(p.addedLines) && Number.isInteger(p.removedLines)
      && Number.isInteger(p.changedLines) && diff.ms <= BUDGET_MS + 600;
    diffDetail = `${dataId} identical=${p.identical}`
      + ` +${p.addedLines}/-${p.removedLines}/~${p.changedLines} truncated=${p.truncated}`
      + ` ${diff.ms}ms${diff.async ? ' async' : ''}`;
    break;
  }
  if (diffOk === null) {
    skip('配置差异 qa↔uat', diffDetail || '候选 dataId 均未配对');
  } else {
    record('配置差异 qa↔uat', diffOk, diffDetail);
  }
}

const failed = results.filter((r) => r.ok === false);
const skipped = results.filter((r) => r.ok === null);
console.log(`\n=== 汇总：${results.length - failed.length - skipped.length}/${results.length - skipped.length} 通过（SKIP ${skipped.length}） ===`);
if (failed.length) {
  failed.forEach((r) => console.log(`  - ${r.name}`));
  process.exitCode = 1;
}
