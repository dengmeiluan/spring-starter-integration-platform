import { readFileSync } from 'node:fs';
import test from 'node:test';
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

test('列表页必须使用共享分页条/排序语义（不再各自实现）', () => {
  // 2026-12-02 收编：分页条只在统一引擎外壳渲染；页面经 pagination 通路表达分页，
  // 不再各自挂 <ConsolePager>。排序语义仍由 tableKit 单口提供。
  const files = [
    ['pages/McpAccessPage.tsx', ['pagination={{', 'nextSortDirection', 'AUDIT_SORT_KIND']],
    ['features/connections/ConnectionTableRegion.tsx', ['pagination={{']],
    ['pages/ResourceLocatorPage.tsx', ['pagination={{', 'firstSortDirection']],
    ['pages/ConnectionsPage.tsx', ['firstSortDirection']],
  ];
  for (const [file, needles] of files) {
    const source = readFileSync(new URL(`../src/${file}`, import.meta.url), 'utf8');
    for (const needle of needles) {
      assert.ok(source.includes(needle), `${file} 未使用共享原语：${needle}`);
    }
  }
});

test('行悬停统一：antd 表格与自定义行同一令牌（亮色不再无反馈）', () => {
  const css = readFileSync(new URL('../src/styles/wechat-flat.css', import.meta.url), 'utf8');
  assert.ok(
    /html:not\(\[data-theme='dark'\]\) body \.infra-console-shell \[class\*='css-var-'\] \{ --ant-table-row-hover-bg: var\(--qh-row-hover-bg\)/.test(css),
    'antd 表格亮色悬停未对齐 --qh-row-hover-bg（同类数据两种反馈）',
  );
  assert.match(css, /\.mcp-table-row:not\(\.is-head\):not\(\.is-picked\):hover \{ background: var\(--qh-row-hover-bg\); \}/,
    '审计网格行缺悬停反馈');
});
