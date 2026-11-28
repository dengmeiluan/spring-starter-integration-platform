#!/usr/bin/env node
/**
 * 生产「两张清单」导出器（2026-11-28，用户令「给我输出一个完整的连接可达但无法连接上的列表，
 * 然后还有连接不可达的」）：直接 import 产品 `pipelineView.matchesUserList` 计算，
 * 不是复刻判据。输入为生产导出的 connections.json + sources.json，输出 markdown 清单。
 *
 * 用法：node --experimental-strip-types scripts/two-lists-prod.mjs <connections.json> <sources.json> [out.md]
 * 前置：先导出 `GET /api/infrastructure/connections`（分页合并）与 `resource-locator/sources`。
 */
/**
 * 用产品自身的 pipelineView 对生产数据计算两张清单（不是复刻判据）。
 * 输入：connections.json（/api/infrastructure/connections 分页结果合并）+ sources.json
 */
import { readFileSync, writeFileSync } from 'node:fs';
import {
  toPipelineRow, matchesUserList, userListCounts, USER_LISTS, scanContextOf,
} from '../src/features/pipeline/pipelineView.ts';

/** 与 PipelinePage.tsx 内 sourceKeys 同实现（来源条目 → 匹配键）。 */
const sourceKeys = (label, raw) => {
  const parts = String(label || '').split(' · ');
  return {
    productType: (raw.productType || parts[0] || '').trim(),
    environment: (raw.environment || parts[1] || '').trim(),
    instanceName: (raw.instanceName || parts[2] || '').trim(),
  };
};

const [connPath, srcPath, outPath] = process.argv.slice(2);
if (!connPath || !srcPath) {
  console.error('usage: two-lists-prod.mjs <connections.json> <sources.json> [out.md]');
  process.exit(2);
}

const readJson = (p) => {
  const raw = readFileSync(p);
  try {
    return JSON.parse(raw.toString('utf8'));
  } catch {
    return JSON.parse(raw.toString('latin1'));
  }
};

const connJson = readJson(connPath);
const records = connJson?.data?.records ?? connJson?.records ?? [];
const srcJson = readJson(srcPath);
const sources = srcJson?.data?.sources ?? srcJson?.sources ?? [];

const scanSources = sources.map((s) => ({
  ...sourceKeys(String(s.sourceLabel || ''), {
    productType: s.productType, environment: s.environment, instanceName: s.instanceName,
  }),
  sourceId: s.sourceId,
  scanStatus: s.scanStatus, errorCode: s.errorCode, lastAttemptAt: s.lastAttemptAt,
  consecutiveFailures: s.consecutiveFailures,
  resourceCount: s.resourceCount,
  label: s.sourceLabel,
}));

const rows = records.map((c) => {
  const ctx = scanContextOf(c, scanSources);
  return toPipelineRow(c, ctx.matched, ctx);
});

const counts = userListCounts(rows);
console.log('连接总数', rows.length);
console.log('清单计数', JSON.stringify(counts));

const lines = ['# 生产两张清单（产品 pipelineView 计算）', '',
  `连接总数：${rows.length}　口径来源：\`pipelineView.matchesUserList\``, ''];
for (const list of USER_LISTS) {
  const picked = rows.filter((r) => matchesUserList(r, list.key));
  lines.push(`## ${list.label}（${picked.length}）`, '', `> ${list.hint}`, '');
  lines.push('| # | 连接 | 产品 · 环境 · 实例 | 归因 | 实例 | 命名空间 | 配置 | 连通 | 资源 | 资源数 | 最近验证 |');
  lines.push('|---|---|---|---|---|---|---|---|---|---|---|');
  picked.forEach((r, i) => {
    const s = r.stages;
    lines.push(`| ${i + 1} | ${r.name} | ${r.product} · ${r.env} · ${r.instanceName} | ${r.triage.label} | ${s.instance.label} | ${s.namespace.label} | ${s.config.label} | ${s.connect.label} | ${s.resource.label} | ${r.resourceCount ?? '—'} | ${r.lastVerifiedAt ?? '—'} |`);
  });
  lines.push('');
}
const md = lines.join('\n');
if (outPath) {
  writeFileSync(outPath, md, 'utf8');
  console.log('written', outPath);
} else {
  console.log(md);
}
