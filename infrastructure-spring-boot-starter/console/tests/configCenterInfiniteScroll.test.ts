import assert from 'node:assert/strict';
import fs from 'node:fs';
import test from 'node:test';
import { stripComments } from './helpers/sourceText.ts';

/*
 * 配置中心统一真分页契约（2026-12-07 升级，取代旧 IntersectionObserver 无限滚动 + ShowMoreRow 追加）：
 *
 * ① 主列表（config|list）与跨命名空间列表（config|xns）均走 ConsoleTable 真分页（ConsolePager）；
 * ② 不再残留 LIST_REVEAL_STEP / XNS_REVEAL_STEP / IntersectionObserver 哨兵；
 * ③ 筛选条件变更时自动回到第 1 页，全量数据交给引擎以保证表内搜索与排序覆盖全集。
 */

const page = stripComments(
  fs.readFileSync(new URL('../src/pages/ConfigCenterPage.tsx', import.meta.url), 'utf8'),
);

test('主列表（config|list）已迁移到 ConsoleTable 真分页（默认 50/页，支持 20/50/100/200 切页长）', () => {
  assert.match(
    page,
    /tableId="config\|list"[\s\S]{0,1800}?pagination=\{\{[\s\S]{0,200}?page: listPage,[\s\S]{0,80}?pageSize: listPageSize,[\s\S]{0,80}?pageSizeOptions: \[20, 50, 100, 200\],[\s\S]{0,80}?showSizeChanger: true,[\s\S]{0,80}?visibility: 'always',/,
    'config|list 未接入统一 ConsoleTable 真分页',
  );
  assert.doesNotMatch(page, /IntersectionObserver/, '主列表不应残留 IntersectionObserver 无限滚动');
  assert.doesNotMatch(page, /listSentinelRef/, '主列表不应残留哨兵 ref');
  assert.doesNotMatch(page, /LIST_REVEAL_STEP/, '主列表不应残留旧增量步长 LIST_REVEAL_STEP');
});

test('跨命名空间列表（config|xns）已迁移到 ConsoleTable 真分页（默认 30/页，支持 20/30/50/100 切页长）', () => {
  assert.match(
    page,
    /tableId="config\|xns"[\s\S]{0,2000}?pagination=\{\{[\s\S]{0,200}?page: xnsPage,[\s\S]{0,80}?pageSize: xnsPageSize,[\s\S]{0,80}?pageSizeOptions: \[20, 30, 50, 100\],[\s\S]{0,80}?showSizeChanger: true,[\s\S]{0,80}?visibility: 'always',/,
    'config|xns 未接入统一 ConsoleTable 真分页',
  );
  assert.doesNotMatch(page, /XNS_REVEAL_STEP/, 'xns 列表不应残留旧增量步长 XNS_REVEAL_STEP');
  assert.match(page, /setXnsPage\(1\);/, 'xns 筛选变更后未重置回第 1 页');
});

test('旧左侧分组栏已彻底拆除，ConfigCenterPage 不再残留 ShowMoreRow', () => {
  const showMoreCount = (page.match(/<ShowMoreRow\b/g) ?? []).length;
  assert.equal(showMoreCount, 0, `ConfigCenterPage 拆除左栏后不应再残留 ShowMoreRow，实际 ${showMoreCount}`);
});
