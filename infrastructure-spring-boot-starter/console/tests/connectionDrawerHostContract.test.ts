import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

/**
 * 抽屉挂载点（`ConnectionDrawerHost`）的约束守卫（2026-11-13 自 4k 行页面下沉）。
 *
 * 两条都不是风格问题：
 *
 * 1. **同一份安全摘要只算一次**：`safeEndpointSummary` 被详情与探活两个抽屉共用，
 *    由页面传入而不是各自实现——两份实现迟早漂移成两种口径（一份脱敏、一份漏脱敏）。
 * 2. **四个抽屉必须始终挂载**：`open` 为假只是内部不渲染内容（`destroyOnHidden`），
 *    组件本身不在树上时，「打开」那一步会丢掉入场动效与焦点。
 * 3. **挂载点不持有状态**：它只做 props 转发，任何 `useState` 都意味着有状态悄悄搬到了这里。
 */
const source = readFileSync(
  new URL('../src/features/connections/ConnectionDrawerHost.tsx', import.meta.url),
  'utf8',
).replace(/\r\n/g, '\n');

test('四个抽屉都在挂载点上（不是按需条件渲染）', () => {
  for (const drawer of ['DetailDrawer', 'RedisProbeDrawer', 'FieldCopyDrawer', 'ExportDrawer']) {
    assert.match(source, new RegExp(`<${drawer}\\b`), `挂载点缺少 ${drawer}`);
  }
  // 不允许把抽屉包进条件表达式：打开那一步会丢入场动效与焦点
  assert.doesNotMatch(source, /\{\s*\w+(Open|Visible)\s*\?\s*\(\s*<DetailDrawer/);
});

test('安全摘要共用同一份实现（两份就会漂移成两种口径）', () => {
  // 详情与探活都从入参拿 same 个函数，而不是各自在本地定义
  assert.doesNotMatch(source, /function safeEndpointSummary/, '挂载点内又定义了一份安全摘要');
  assert.match(source, /safeEndpointSummary={detail\.safeEndpointSummary}/);
  assert.match(source, /safeEndpointSummary={redisProbe\.safeEndpointSummary}/);
});

test('挂载点只转发，不持有状态', () => {
  assert.doesNotMatch(source, /\buseState\(/);
  assert.doesNotMatch(source, /\buseEffect\(/);
  assert.doesNotMatch(source, /\bfetch\(/);
});

test('分组入参按抽屉划分：detail / redisProbe / fieldCopy / exportPanel', () => {
  where: {
    for (const group of ['detail', 'redisProbe', 'fieldCopy', 'exportPanel']) {
      assert.match(source, new RegExp(`\\b${group}: \\{`), `缺少分组 ${group}`);
    }
  }
});
