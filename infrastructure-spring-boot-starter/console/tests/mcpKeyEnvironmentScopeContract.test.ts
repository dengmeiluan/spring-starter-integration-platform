import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { stripComments } from './helpers/sourceText.ts';
import { mcpAccessImplementationSource } from './helpers/mcpAccessSource.ts';

/**
 * 一键环境标识（2026-11-24）：签发面板必须能圈环境，且提交侧真的带上它。
 *
 * <p>只验「UI 上有个框」是没用的——漏在提交载荷里，用户勾了等于没勾（静默失效）。
 * 这里同时钉住：字段在（类型/表单/载荷三处）、不会默认限制、以及文案不吹牛。
 */
const page = stripComments(mcpAccessImplementationSource());
const api = stripComments(readFileSync(new URL('../src/api/mcp.ts', import.meta.url), 'utf8'));

test('key 类型与草稿都有 environments（三处齐）', () => {
  assert.match(api, /environments\?: string\[\] \| null;/, '记录类型要有 environments');
  assert.match(api, /environments\?: string\[\];/, '提交类型要有 environments');
  assert.match(page, /environments: string\[\];/, '草稿类型要有 environments');
  assert.match(page, /environments: \[\],/, '默认草稿必须为空（默认不限制）');
});

test('提交载荷真的带上环境限定（勾了不是摆设）', () => {
  const hits = page.match(/\{ environments: draft\.environments \}/g) ?? [];
  assert.ok(hits.length >= 2, `签发与编辑两条提交路径都要带 environments，实际 ${hits.length}`);
});

test('编辑与模板都预填现值（不会一编辑就丢作用域）', () => {
  const prefills = page.match(/environments: normalizeNamespaces\(key\.environments \?\? \[\]\)/g) ?? [];
  assert.ok(prefills.length >= 2, `模板与编辑都要预填，实际 ${prefills.length}`);
});

test('文案如实：只收窄、生产仍需超管', () => {
  assert.match(page, /一键环境标识|环境标识（/);
  assert.match(page, /只收窄可见范围/);
  assert.match(page, /生产环境另需超级管理员权限/);
});
