import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { stripComments } from './helpers/sourceText.ts';
import test from 'node:test';

/**
 * 实时卡三族表（队列 / 消费组列表 / 全部子表）列宽拖拽接线（2026-11-30 用户实报）。
 *
 * 症状：抽屉「元信息 → 实时（云 OpenAPI）」里的「订阅 Group」等子表拖表头只选中文字，
 * 列宽不变——这三族表由 ResourceCloudLiveSection 内联渲染，2026-11-27 的表格统一战役
 * 未覆盖（新增面晚于收编），既无可见手柄也没有 data-resizable 列序锚。
 * 现与抽屉子表同一套：createHeaderResizeCell + beginTableColumnResize（DOM 实测
 * 右侧让位）+ yieldedRowWidths（键盘）+ useColumnWidths（记忆）。
 */
const source = stripComments(
  readFileSync(new URL('../src/components/ResourceCloudLiveSection.tsx', import.meta.url), 'utf8'),
).replace(/\r\n/g, '\n');

test('实时卡接入统一列宽拖拽（手柄/让位/键盘/记忆）', () => {
  assert.match(source, /createHeaderResizeCell/, '未接共享可见手柄工厂');
  assert.match(source, /beginTableColumnResize\(/, '鼠标拖拽未走统一右侧让位机制');
  assert.match(source, /yieldedRowWidths\(/, '键盘调宽未走按列序让位');
  assert.match(source, /useColumnWidths\(LIVE_COL_WIDTHS_KEY\)/, '列宽未持久化');
  assert.match(source, /'data-resizable': key/, 'th 未挂 data-resizable（拖拽列序锚）');
});

test('三族表都挂组件级表头手柄', () => {
  const headerCells = source.match(/components=\{\{ header: \{ cell: liveResizeCell \} \}\}/g) ?? [];
  assert.equal(headerCells.length, 3, `队列/消费组/子表三处表头手柄，实际 ${headerCells.length}`);
});

test('子表每列有显式宽与 onHeaderCell（无显式宽 rc-table 不渲染 colgroup，拖拽空转）', () => {
  assert.match(source, /width: liveWidthOf\(widthKey, fallbackWidth\)/, '子表列缺显式宽');
  assert.match(source, /onHeaderCell: \(\) => liveResizeProps\(widthKey\)/, '子表列缺列序锚');
  assert.match(source, /const widthKey = `live\|\$\{sectionKey\}\|\$\{c\.key\}`;/, '子表列宽键未按分区命名空间隔离');
});

test('全部 renderChildTable 调用都带分区键', () => {
  assert.match(source, /const renderChildTable = \(/, 'renderChildTable 定义缺失');
  const calls = source.match(/renderChildTable\(/g) ?? [];
  assert.equal(calls.length, 6, `renderChildTable 调用应为 6，实际 ${calls.length}`);
  for (const key of ['subscriptions', 'subscribedTopics', 'partitionLag', 'topicPartitions']) {
    assert.ok(source.includes(`], '${key}')`) || source.includes(`]), '${key}')`), `分区 ${key} 未传分区键`);
  }
  // 2026-11-30：Topic 堆积/在线客户端在组视图里改名并换列，分区键按 isGroup 切换。
  assert.ok(source.includes("isGroup ? 'consumerInstances' : 'members'"), '消费者实例/在线客户端未传分区键');
  assert.ok(source.includes("isGroup ? 'groupTopics' : 'topicLag'"), 'Topic 堆积/订阅 Topic 未传分区键');
});

test('队列/消费组表的列也带列宽与列序锚', () => {
  for (const key of ['live|queues|name', 'live|queues|messages', 'live|queues|consumers', 'live|groups|name']) {
    assert.ok(source.includes(`liveResizeProps('${key}')`), `列 ${key} 未挂列序锚`);
    assert.ok(source.includes(`liveWidthOf('${key}'`), `列 ${key} 未取列宽`);
  }
});
