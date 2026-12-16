import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { CONNECTIVITY_FILTER_OPTIONS } from '../src/features/connections/connectionCapabilities.ts';

/**
 * 连通状态筛选「值域来自枚举」的守卫（2026-11-19）。
 *
 * <h3>为什么要有这条</h3>
 * 生产实测下拉只有 1 个选项「尚未验证」：选项来源是后端返回的"数据里出现过的值"，
 * 而这一维当时只有一个桶。用户想筛「可达」「认证失败」根本没有选项，看起来像筛选器坏了。
 * 修法是把值域改成**枚举全量**（8 种），计数按数据补。
 *
 * 这个错误很容易被"顺手优化"改回去（用后端 options 看起来更"数据驱动"、更省一次映射），
 * 所以用契约钉住：**枚举全量必须在**，且工具栏必须引用它。
 */
const TOOLBAR = new URL(
  '../src/features/connections/ToolbarFilters.tsx',
  import.meta.url,
).pathname.replace(/^\/([A-Za-z]:)/, '$1');

test('连通状态筛选项覆盖全部 8 种枚举值（不是"数据里出现过的值"）', () => {
  const values = CONNECTIVITY_FILTER_OPTIONS.map((option) => option.value);
  assert.deepEqual(values.sort(), [
    'AUTH_FAILED',
    'NOT_VERIFIED',
    'PERMISSION_LIMITED',
    'POLICY_BLOCKED',
    'REACHABLE',
    'UNREACHABLE',
    'UNSUPPORTED',
    'VERIFYING',
  ].sort());
});

test('每个选项都有中文标签（不允许裸英文枚举泄到界面）', () => {
  for (const option of CONNECTIVITY_FILTER_OPTIONS) {
    assert.ok(option.label && option.label !== option.value, `${option.value} 缺少中文标签`);
    assert.doesNotMatch(option.label, /^[A-Z_]+$/, `${option.value} 的标签仍是裸枚举`);
  }
});

test('工具栏的连通状态 Select 引用枚举全量，而不是后端 options', () => {
  const source = readFileSync(TOOLBAR, 'utf8');
  assert.match(
    source,
    /options=\{CONNECTIVITY_FILTER_OPTIONS\}/,
    '连通状态下拉必须用 CONNECTIVITY_FILTER_OPTIONS（枚举全量）',
  );
  assert.doesNotMatch(
    source,
    /options=\{selectOptions\(options\.connectivityStatuses/,
    '不得退回用 options.connectivityStatuses——那是"数据里出现过的值"，会只剩一项',
  );
});
