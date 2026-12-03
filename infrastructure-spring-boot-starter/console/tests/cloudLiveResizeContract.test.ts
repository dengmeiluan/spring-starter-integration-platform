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
    'yieldedPanelWidths(',
  ]) {
    assert.ok(kit.includes(needle), `ConsoleTable 缺 ${needle}`);
  }
  assert.ok(kit.includes("'data-resizable': widthKey"), 'th 未挂 data-resizable（拖拽列序锚）');
  assert.match(source, /useColumnWidths\(LIVE_COL_WIDTHS_KEY\)/, '列宽未持久化');
  assert.match(source, /data=\{visibleRows\}[\s\S]{0,200}widths=\{widths\}/, '受控宽度未注入');
  assert.match(source, /onWidthsChange=\{onWidthsChange\}/, '批量写入未接');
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

test('全部 LiveChildTable 调用都带分区键', () => {
  assert.match(source, /function LiveChildTable\(/, 'LiveChildTable 定义缺失（子表唯一实现）');
  const calls = source.match(/<LiveChildTable\b/g) ?? [];
  assert.equal(calls.length, 6, `实时卡子表应为 6 张，实际 ${calls.length}`);
  for (const key of ['subscriptions', 'subscribedTopics', 'partitionLag', 'topicPartitions']) {
    assert.ok(source.includes(`sectionKey="${key}"`), `分区 ${key} 未传分区键`);
  }
  // 2026-12-01 2.0.423：Topic 点组统一拉 consumer-connections，列名固定「消费者实例（IP）」，
  // 分区键随之统一为 consumerInstances（不再按 isGroup 分支）。
  assert.ok(source.includes('sectionKey="consumerInstances"'), '消费者实例/在线客户端未传分区键');
  assert.ok(source.includes("sectionKey={isGroup ? 'groupTopics' : 'topicLag'}"), 'Topic 堆积/订阅 Topic 未传分区键');
});

test('子表/组列表/队列列表共用同一筛选分页钩子（2026-12-02 单源）', () => {
  // 操作 bug：6 张子表共用父组件一份 childPage——翻「订阅 Group」其余表跟着跳页。
  // 现每张表由 useLocalTableFilter 自持页码/检索词；组列表与队列列表同享（几百行可定位）。
  assert.doesNotMatch(source, /const \[childPage, setChildPage\]/, '父组件仍持有共享 childPage 状态');
  assert.doesNotMatch(source, /setChildPage\(/, '仍有共享页码写入');
  assert.match(source, /import \{ useLocalTableFilter \} from '\.\.\/features\/table-align\/useLocalTableFilter'/, '未引入共享筛选分页钩子');
  const hookUses = source.match(/useLocalTableFilter\(/g) ?? [];
  assert.equal(hookUses.length, 3, `子表/组列表/队列列表三处应共用钩子，实际 ${hookUses.length}`);
  assert.match(source, /function LiveGroupList\(/, '组列表未独立成组件');
  assert.match(source, /function LiveQueueList\(/, '队列表未独立成组件');
  assert.match(source, /data=\{visibleRows\}/, '筛选后行未注入表格');
  assert.match(source, /data=\{filter\.visibleRows\}/, '组/队列列表筛选后行未注入表格');
  for (const label of ['在消费组列表里检索', '在队列列表里检索']) {
    assert.ok(source.includes(label), `缺检索框 ${label}`);
  }
  // 钩子本体：单一实现（过滤 + 回第 1 页 + 钳制页码）
  const hook = stripComments(readFileSync(
    new URL('../src/features/table-align/useLocalTableFilter.ts', import.meta.url), 'utf8',
  )).replace(/\r\n/g, '\n');
  assert.match(hook, /export function useLocalTableFilter</, '钩子定义缺失');
  assert.match(hook, /setRawPage\(1\);/, '筛选后未回第 1 页');
  assert.match(hook, /Math\.min\(rawPage, pageCount\)/, '页码未钳制（数据变少会越界）');
  assert.match(hook, /toLowerCase\(\)\.includes\(lowerNeedle\)/, '过滤语义缺失');
});

test('ConsoleTable 键列取值兜底（2026-12-01 实测：消费组名列整列空白）', () => {
  // 调用方只声明 key（无 dataIndex、无 render）时，rc-table 取不到值 → td 空。
  // 契约：key 即数据键；显式 render 优先，不被兜底覆盖。
  // 2026-12-02：dataIndex 改经 columnDataIndexOf 读取（联合类型 ColumnGroupType
  // 没有该字段，直接访问过不了 tsc）；契约本身不变。
  assert.ok(kit.includes('const resolvedDataIndex = columnDataIndexOf(column) ?? column.key;'), 'ConsoleTable 缺 key→dataIndex 兜底');
  assert.ok(kit.includes('const columnDataIndexOf = (column: unknown): unknown =>'), '缺分组列安全的 dataIndex 读取器');
  assert.ok(kit.includes('column.render === undefined'), '兜底 render 必须先判显式 render（不得覆盖调用方渲染）');
});

test('队列/消费组表的列也带列宽记忆键', () => {
  for (const key of ['live|queues|name', 'live|queues|messages', 'live|queues|consumers', 'live|groups|name']) {
    assert.ok(source.includes(`widthKey: '${key}'`), `列 ${key} 未挂宽度记忆键`);
  }
});
