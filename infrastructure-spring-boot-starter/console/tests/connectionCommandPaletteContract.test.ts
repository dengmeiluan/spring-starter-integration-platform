import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { stripComments } from './helpers/sourceText.ts';

/**
 * 命令面板接线块（`ConnectionCommandPalette`）的语义守卫（2026-11-13 下沉时随实现搬走）。
 *
 * 两条都不是风格问题，看错一条用户就会「点出一个自己没预期的结果」：
 *
 * 1. **命令文案反映「点下去会发生什么」**，不是当前状态：
 *    `只看命中行` ⇄ `显示全部行（关闭只看命中行）`、`自动刷新：每 30 秒` ⇄ `关闭自动刷新`。
 * 2. **跳转优先用搜索 VO 自带的环境/产品**：命中连接常不在当前页 `records` 里，
 *    先查 records 会静默降级成「无条件跳转」——看起来跳了，其实筛选丢了。
 */
const source = stripComments(readFileSync(
  new URL('../src/features/connections/ConnectionCommandPalette.tsx', import.meta.url),
  'utf8',
)).replace(/\r\n/g, '\n');

test('开关类命令的文案反映「点下去会怎样」，不是当前状态', () => {
  assert.match(
    source,
    /label: searchOnlyMatches \? '显示全部行（关闭只看命中行）' : '只看命中行'/,
    '只看命中行的文案写反了——用户会点出预期外的结果',
  );
  assert.match(
    source,
    /label: autoRefreshSec === 30 \? '关闭自动刷新（当前每 30 秒）' : '自动刷新：每 30 秒'/,
    '自动刷新的文案写反了',
  );
});

test('跳转优先用搜索 VO 自带环境，records.find 只作兜底', () => {
  const envAssign = /const environment = item\.environment\s*\n?\s*\?\? records\.find\(/.exec(source);
  assert.ok(envAssign, '环境值必须先用 item.environment，再回查 records——顺序反了会静默丢筛选');
});

test('空态命令面完整：四种导出 + 两个开关', () => {
  for (const key of [
    'cp-export-csv',
    'cp-export-xlsx',
    'cp-export-json',
    'cp-export-md',
    'cp-toggle-only-matches',
    'cp-auto-refresh-30',
  ]) {
    assert.match(source, new RegExp(`key: '${key}'`), `空态命令面缺少 ${key}`);
  }
});

test('「最近使用」记录失败不阻塞跳转', () => {
  assert.match(source, /onRecordRecentObject\(item\.objectType, item\.objectKey\)/);
  // 页面侧接的是 catch 兜底（记不上也要去）
  const page = stripComments(readFileSync(
    new URL('../src/pages/ConnectionsPage.tsx', import.meta.url),
    'utf8',
  )).replace(/\r\n/g, '\n');
  assert.match(page, /void recordRecentObject\(objectType, objectKey\)\.catch\(\(\) => undefined\)/);
});

test('模块只接线，不持有状态', () => {
  assert.doesNotMatch(source, /\buseState\(/);
  assert.doesNotMatch(source, /\bfetch\(/);
});
