import { readFileSync } from 'node:fs';
import test from 'node:test';
import { resourceLocatorColumnsSource, resourceLocatorImplementationSource } from './helpers/resourceLocatorSource.ts';
import { connectionsImplementationSource } from './helpers/connectionsSource.ts';
import { mcpAccessImplementationSource } from './helpers/mcpAccessSource.ts';
import assert from 'node:assert/strict';

import { firstSortDirection, nextSortDirection } from '../src/components/console/tableSort.ts';

/**
 * 表格共享原语契约（2026-11-26「同类数据必须同一组件」）：
 * - 首点方向按列语义（文本/状态升序；时间/数值降序）——「操作方向 = 想看的数据方向」；
 * - 三态循环（首点→反向→默认）全表一致；
 * - 分页条只有一份实现（左摘要右翻页 + showLessItems + 快速跳页 + 页长档位）。
 */

test('首点方向：时间/数值降序，文本/状态升序', () => {
  assert.equal(firstSortDirection('time'), 'desc', '时间列首点必须最新在前');
  assert.equal(firstSortDirection('number'), 'desc', '数值列首点必须最大/最慢在前');
  assert.equal(firstSortDirection('text'), 'asc');
  assert.equal(firstSortDirection('status'), 'asc', '状态列首点失败在前（排障优先）');
});

test('三态循环：无 → 首点方向 → 反向 → 无；换列按 kind 重新起步', () => {
  // 2026-11-27 修正：降序起的列也必须走「反向」再回默认（旧实现 desc→null 两态，与另外三表不一致）。
  assert.equal(nextSortDirection(null, 'time'), 'desc');
  assert.equal(nextSortDirection('desc', 'time'), 'asc');
  assert.equal(nextSortDirection('asc', 'time'), null);
  assert.equal(nextSortDirection(null, 'number'), 'desc');
  assert.equal(nextSortDirection('desc', 'number'), 'asc');
  assert.equal(nextSortDirection('asc', 'number'), null);
  assert.equal(nextSortDirection(null, 'text'), 'asc');
  assert.equal(nextSortDirection('asc', 'text'), 'desc');
  assert.equal(nextSortDirection('desc', 'text'), null);
  assert.equal(nextSortDirection(null, 'status'), 'asc');
  assert.equal(nextSortDirection('asc', 'status'), 'desc');
  assert.equal(nextSortDirection('desc', 'status'), null);
});

test('统一分页条：左摘要右翻页、showLessItems、快速跳页与页长档位都在共享实现里', () => {
  const kit = readFileSync(
    new URL('../src/components/console/tableKit.tsx', import.meta.url),
    'utf8',
  );
  assert.ok(kit.includes('console-pager${className') || kit.includes('console-pager '),
    '分页条根类名必须带 console-pager（各页共用同一视觉）');
  assert.match(kit, /console-pager-summary/, '摘要左位没有走共享类');
  assert.match(kit, /showLessItems/, '页数多时压缩页码组（万级总数下跳页不能连点几十次）');
  assert.match(kit, /showQuickJumper/, '快速跳页缺失');
  assert.match(kit, /showSizeChanger/, '页长档位缺失');
});

test('排序符号：双三角与 antd 表头一致（未排序双淡、当前方向单亮）', () => {
  const kit = readFileSync(
    new URL('../src/components/console/tableKit.tsx', import.meta.url),
    'utf8',
  );
  assert.match(kit, /CaretUpFilled/);
  assert.match(kit, /CaretDownFilled/);
  assert.ok(kit.includes("direction === 'asc' ? 'is-active'"));
  assert.ok(kit.includes("direction === 'desc' ? 'is-active'"));
});

test('列表页必须使用共享分页条/排序语义（走 ConsoleTable 单源，不再各自实现）', () => {
  // 2026-12-07 收编：分页条与三态排序都收进 ConsoleTable 单源；页面只需传
  // pagination={{ ... }} 与列级 sortKind，不再各自挂 <ConsolePager> 或手拼排序属性。
  const engine = readFileSync(new URL('../src/components/table/ConsoleTable.tsx', import.meta.url), 'utf8');
  for (const needle of ['ConsolePager', 'consoleSortIcon', 'firstSortDirection', 'sortCycleLabel']) {
    assert.ok(engine.includes(needle), `ConsoleTable 缺失共享原语：${needle}`);
  }
  const files: Array<[string, string[]]> = [
    ['pages/McpAccessPage.tsx', ['<ConsoleTable', 'pagination={{', 'sortKind:']],
    ['features/connections/ConnectionTableRegion.tsx', ['<ConnectionsTable', 'pagination={{']],
    ['pages/ResourceLocatorPage.tsx', ['<ConsoleTable', 'pagination={{', 'sortKind:']],
    ['pages/ConnectionsPage.tsx', ['firstSortDirection', 'sortKind:']],
  ];
  for (const [file, needles] of files) {
    const pageSource = file === 'pages/McpAccessPage.tsx'
      ? mcpAccessImplementationSource()
      : file === 'pages/ResourceLocatorPage.tsx'
        ? resourceLocatorImplementationSource()
      : readFileSync(new URL(`../src/${file}`, import.meta.url), 'utf8');
    const source = file === 'pages/ResourceLocatorPage.tsx'
      ? pageSource + resourceLocatorColumnsSource()
      : file === 'pages/ConnectionsPage.tsx'
        ? connectionsImplementationSource()
        : pageSource;
    for (const needle of needles) {
      assert.ok(source.includes(needle), `${file} 未使用共享原语：${needle}`);
    }
  }
});

test('行悬停统一：全站 ConsoleTable 共享同一 --infra-row-hover-bg 令牌', () => {
  const css = readFileSync(new URL('../src/styles/console-table.css', import.meta.url), 'utf8');
  assert.match(
    css,
    /\.console-table \.ant-table-tbody > tr\.console-table-row:hover\s*\{\s*--row-bg:\s*var\(--infra-row-hover-bg\);/,
    'ConsoleTable 行悬停未绑定 --infra-row-hover-bg',
  );
  assert.match(
    css,
    /background-color:\s*var\(--row-bg,\s*var\(--infra-panel-bg\)\)/,
    'ConsoleTable 单元格底色未消费 --row-bg 级联变量',
  );
});
