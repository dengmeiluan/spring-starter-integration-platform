import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

// 第四十一轮（2026-09-07 可视化轴第一批）：面板堆积列内联条形编码契约。
// 关键词驱动（列名含「堆积」）——provider 改列名会静默失条（可接受降级：数据仍在），
// 关键词集合在此锁定，扩列（消息总量/存储等）须随评审演进本清单。
const rendererSource = readFileSync(
  new URL('../src/components/ResourceDetailPanels.tsx', import.meta.url),
  'utf8',
);
const cssSource = readFileSync(
  new URL('../src/styles/detail-drawer.css', import.meta.url),
  'utf8',
);
// 42 轮起千分位解析器迁往 panelSparkline 模块（列条形与 KV sparkline 共用同一解码口径）
const sparklineModuleSource = readFileSync(
  new URL('../src/features/resource-locator/panelSparkline.ts', import.meta.url),
  'utf8',
);
const normalized = (source: string) => source.replace(/\s+/g, ' ');

test('bar encoding is keyword-driven and column-relative', () => {
  // 第四十六轮：关键词扩为集合（堆积/量/大小/体量）——DATABASE 库表体量子表受益
  assert.ok(rendererSource.includes("const BAR_COLUMN_KEYWORDS = ['堆积', '量', '大小', '体量'];"));
  // 千分位数值解析（服务端格式化的值客户端只做相对编码）——解析器本体在 panelSparkline 模块
  assert.ok(rendererSource.includes("from '../features/resource-locator/panelSparkline'"));
  assert.ok(normalized(sparklineModuleSource).includes(
    "const text = raw.replace(/,/g, '').trim();"));
  // 条形值解析=千分位 ∪ 字节文本（barValueOf），列内最大值归一化；max<=0 不画条
  assert.ok(normalized(rendererSource).includes('const value = barValueOf(row[columnIndex]);'));
  assert.ok(normalized(rendererSource).includes('const numeric = barValueOf(value);'));
  assert.ok(normalized(rendererSource).includes(
    'if (max > 0) { barMaxByColumn.set(columnIndex, max); }'));
  assert.ok(normalized(rendererSource).includes('Math.max(0.02, numeric / barMax)'));
});

test('bar render composes with copy affordance (not replacing it)', () => {
  const src = normalized(rendererSource);
  // 有条列仍保留 onCell 复制（条是视觉层，复制语义不动）
  assert.ok(src.includes('...(barMax ? {'));
  assert.ok(src.includes('className="infra-panel-bar"'));
  assert.ok(src.includes('className="infra-panel-bar-value"'));
  // 展开分支后 onCell 仍在同一列对象上（顺序锚定）
  const branch = src.slice(src.indexOf('...(barMax ? {'), src.indexOf('...(barMax ? {') + 700);
  assert.ok(branch.includes('onCell: (record: Record<string, unknown>) => copyableSpanProps'));
});

test('bar css layers without occluding text', () => {
  assert.ok(cssSource.includes('.infra-panel-bar {'));
  assert.ok(cssSource.includes('background: var(--qh-primary);'));
  assert.ok(cssSource.includes('pointer-events: none;'));
  assert.ok(cssSource.includes('.infra-panel-cell:hover .infra-panel-bar'));
});
