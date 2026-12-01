import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { stripComments } from './helpers/sourceText.ts';
import test from 'node:test';

/**
 * 实时卡三族表（队列 / 消费组列表 / 全部子表）统一表格组件接线（2026-11-30 用户实报，2026-12-01 收编）。
 *
 * 症状：抽屉「元信息 → 实时（云 Open API）」里的「订阅 Group」等子表拖表头只选中文字，
 * 列宽不变——这三族表由 ResourceCloudLiveSection 内联渲染，2026-11-27 的表格统一战役
 * 未覆盖（新增面晚于收编），既无可见手柄也没有 data-resizable 列序锚。
 * 2026-12-01：不再各自拼 resize 接线，统一交给 ConsoleTable（列宽/让位/键盘/记忆一处提供）。
 */
const source = stripComments(
  readFileSync(new URL('../src/components/ResourceCloudLiveSection.tsx', import.meta.url), 'utf8'),
).replace(/\r\n/g, '\n');

const kit = stripComments(
  readFileSync(new URL('../src/components/table/ConsoleTable.tsx', import.meta.url), 'utf8'),
).replace(/\r\n/g, '\n');

test('实时卡接入统一表格组件（列宽/让位/键盘/记忆一处提供）', () => {
  for (const needle of [
    'createHeaderResizeCell(',
    'beginTableColumnResize(',
    'beginHeaderDragResize(',
    'yieldedRowWidths(',
  ]) {
    assert.ok(kit.includes(needle), `ConsoleTable 缺 ${needle}`);
  }
  assert.ok(kit.includes("'data-resizable': widthKey"), 'th 未挂 data-resizable（拖拽列序锚）');
  assert.match(source, /useColumnWidths\(LIVE_COL_WIDTHS_KEY\)/, '列宽未持久化');
  assert.match(source, /widths=\{liveColWidths\}/, '受控宽度未注入');
  assert.match(source, /onWidthsChange=\{setLiveColWidths\}/, '批量写入未接');
});

test('三族表都用统一表格组件（队列/消费组/子表）', () => {
  const uses = source.match(/<ConsoleTable</g) ?? [];
  assert.equal(uses.length, 3, `队列/消费组/子表三处表格，实际 ${uses.length}`);
  assert.doesNotMatch(source, /<Table\b/, '仍有裸 antd Table（未收编）');
});

test('子表列显式宽 + 宽度记忆键按分区隔离', () => {
  assert.match(source, /widthKey: `live\|\$\{sectionKey\}\|\$\{c\.key\}`/, '子表列宽键未按分区命名空间隔离');
  assert.match(source, /width: index === 0 \? 200 : c\.align === 'right' \? 100 : 120/, '子表列缺显式宽');
});

test('全部 renderChildTable 调用都带分区键', () => {
  assert.match(source, /const renderChildTable = \(/, 'renderChildTable 定义缺失');
  const calls = source.match(/renderChildTable\(/g) ?? [];
  assert.equal(calls.length, 6, `renderChildTable 调用应为 6，实际 ${calls.length}`);
  for (const key of ['subscriptions', 'subscribedTopics', 'partitionLag', 'topicPartitions']) {
    assert.ok(source.includes(`], '${key}')`) || source.includes(`]), '${key}')`), `分区 ${key} 未传分区键`);
  }
  // 2026-12-01 2.0.423：Topic 点组统一拉 consumer-connections，列名固定「消费者实例（IP）」，
  // 分区键随之统一为 consumerInstances（不再按 isGroup 分支）。
  assert.ok(source.includes("'consumerInstances'"), '消费者实例/在线客户端未传分区键');
  assert.ok(source.includes("isGroup ? 'groupTopics' : 'topicLag'"), 'Topic 堆积/订阅 Topic 未传分区键');
});

test('ConsoleTable 键列取值兜底（2026-12-01 实测：消费组名列整列空白）', () => {
  // 调用方只声明 key（无 dataIndex、无 render）时，rc-table 取不到值 → td 空。
  // 契约：key 即数据键；显式 render 优先，不被兜底覆盖。
  assert.ok(kit.includes('const resolvedDataIndex = column.dataIndex ?? column.key;'), 'ConsoleTable 缺 key→dataIndex 兜底');
  assert.ok(kit.includes('column.render === undefined'), '兜底 render 必须先判显式 render（不得覆盖调用方渲染）');
});

test('队列/消费组表的列也带列宽记忆键', () => {
  for (const key of ['live|queues|name', 'live|queues|messages', 'live|queues|consumers', 'live|groups|name']) {
    assert.ok(source.includes(`widthKey: '${key}'`), `列 ${key} 未挂宽度记忆键`);
  }
});
