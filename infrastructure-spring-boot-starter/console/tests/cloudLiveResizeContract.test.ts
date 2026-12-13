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
    'event.shiftKey ? 24 : 8',
  ]) {
    assert.ok(kit.includes(needle), `ConsoleTable 缺 ${needle}`);
  }
  assert.ok(kit.includes("'data-resizable': widthKey"), 'th 未挂 data-resizable（拖拽列序锚）');
  assert.ok(kit.includes('useColumnWidths(storageKey ??'), 'ConsoleTable 缺内置列宽持久化');
  // 2026-12-08：LiveInfoTable 升级为按均衡列带排布的横向列头表（单行无检索/共享列宽污染），
  // 队列 / 消费组 / 6 张子表三族多行表均传 LIVE_COL_WIDTHS_KEY 持久化列宽。
  const storageUses = source.match(/storageKey=\{LIVE_COL_WIDTHS_KEY\}/g) ?? [];
  assert.equal(storageUses.length, 3, `实时卡三族多行表（队列/消费组/子表）均应传 LIVE_COL_WIDTHS_KEY 持久化列宽，实际 ${storageUses.length}`);
});

test('四族表都用统一表格组件（队列/消费组/子表/属性表）', () => {
  const uses = source.match(/<ConsoleTable</g) ?? [];
  assert.equal(uses.length, 4, `队列/消费组/子表/属性表四处表格，实际 ${uses.length}`);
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

test('子表/组列表/队列列表共用同一筛选分页钩子（2026-12-07 ConsoleTable 单源）', () => {
  // 操作 bug：6 张子表共用父组件一份 childPage——翻「订阅 Group」其余表跟着跳页。
  // 2026-12-07 表格统一：三族表均由 ConsoleTable 内置 useTableSearch + 自持 ownPage 承载独立筛选与分页。
  assert.doesNotMatch(source, /const \[childPage, setChildPage\]/, '父组件仍持有共享 childPage 状态');
  assert.doesNotMatch(source, /setChildPage\(/, '仍有共享页码写入');
  assert.match(source, /function LiveGroupList\(/, '组列表未独立成组件');
  assert.match(source, /function LiveQueueList\(/, '队列表未独立成组件');
  const searchAutoUses = source.match(/search="auto"/g) ?? [];
  assert.equal(searchAutoUses.length, 3, `子表/组列表/队列列表三族多行表均应启用 search="auto"，实际 ${searchAutoUses.length}`);
  const paginationUses = source.match(/pagination=\{\{\s*pageSize:\s*CHILD_PAGE_SIZE\s*\}\}/g) ?? [];
  assert.equal(paginationUses.length, 3, `子表/组列表/队列列表三处均应独立分页，实际 ${paginationUses.length}`);
  const findTextUses = source.match(/findTextOf=\{\(row\)/g) ?? [];
  assert.equal(findTextUses.length, 3, `三族多行表均应提供 findTextOf 检索取值器，实际 ${findTextUses.length}`);
  // 单源实现在 ConsoleTable + useTableSearch：过滤 + 检索词变化回第 1 页 + 钳制页码
  assert.ok(kit.includes('useTableSearch<Row>('), 'ConsoleTable 未接入 useTableSearch');
  assert.ok(kit.includes('setOwnPage(1);'), '筛选后未回第 1 页');
  assert.ok(kit.includes('Math.min(pageNum, pageCount)'), '页码未钳制（数据变少会越界）');
  const searchHook = stripComments(readFileSync(
    new URL('../src/components/table/useTableSearch.ts', import.meta.url), 'utf8',
  )).replace(/\r\n/g, '\n');
  assert.match(searchHook, /export function normalizeTableMatch\(/, '单源匹配函数缺失');
  assert.match(searchHook, /base\.includes\(q\)/, '过滤语义缺失');
});

test('ConsoleTable 键列取值兜底（2026-12-01 实测：消费组名列整列空白）', () => {
  // 调用方只声明 key（无 dataIndex、无 render）时，rc-table 取不到值 → td 空。
  // 契约：key 即数据键；显式 render 优先，不被兜底覆盖。
  assert.ok(kit.includes('dataIndex: column.dataIndex ?? column.key,'), 'ConsoleTable 缺 key→dataIndex 兜底');
  assert.ok(kit.includes('const dataKeyOf = <Row,>(column: ConsoleTableColumn<Row>): string =>'), '缺安全的 dataIndex 读取器');
  assert.ok(kit.includes('column.render === undefined'), '兜底 render 必须先判显式 render（不得覆盖调用方渲染）');
});

test('队列/消费组表的列也带列宽记忆键', () => {
  for (const key of ['live|queues|name', 'live|queues|messages', 'live|queues|consumers', 'live|groups|name']) {
    assert.ok(source.includes(`widthKey: '${key}'`), `列 ${key} 未挂宽度记忆键`);
  }
});
