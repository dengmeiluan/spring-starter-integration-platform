// **panelTests 合集**（2026-11-16 合并）
//
// 由 6 个「无文档/脚本引用」的独立测试文件合并：
//   - panelBarContract.test.ts
//   - panelColWidthContract.test.ts
//   - panelCopyContract.test.ts
//   - panelNavContract.test.ts
//   - panelSparklineContract.test.ts
//   - panelTablePolishContract.test.ts
//
// 合并方式：import 按模块求并集后置顶 + 每个原文件正文包进块作用域。
// **断言与原实现一条未改**——只是搬到同一模块里执行。
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { clampPanelColWidth, panelWidthKey, parsePanelColWidths, PANEL_COL_WIDTHS_STORAGE_KEY, compareCellValues, isEmptyCellValue } from '../src/features/resource-locator/panelTableView.ts';
import { SPARKLINE_LAG_KEYWORD, SPARKLINE_MAX_RESOURCES, SPARKLINE_MAX_SAMPLES, formatCountText, parsePanelNumber, recordLagSamples, sampleLagEntries, sparklinePoints, sparklineTitle } from '../src/features/resource-locator/panelSparkline.ts';

// ── 原 panelBarContract.test.ts ──────────────────────────
{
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
  assert.ok(normalized(rendererSource).includes('const numeric = barValueOf(text);'));
  assert.ok(normalized(rendererSource).includes(
    'if (max > 0) { barMaxByColumn.set(columnIndex, max); }'));
  assert.ok(normalized(rendererSource).includes('Math.max(0.02, numeric / barMax)'));
});

test('bar render composes with copy affordance (not replacing it)', () => {
  const src = normalized(rendererSource);
  // 2026-12-07：列装配由 ConsoleTable 承载，条形分支在 render 内同元素组合点击复制语义（不吞掉复制）。
  assert.ok(src.includes('className="infra-panel-bar"'));
  assert.ok(src.includes('className="infra-panel-bar-value"'));
  assert.ok(src.includes("className={canCopy ? 'infra-panel-bar-cell infra-panel-copyable' : 'infra-panel-bar-cell'}"));
  assert.ok(src.includes('onClick={canCopy && onCopy ? () => onCopy(text, title) : undefined}'));
});

test('bar css layers without occluding text', () => {
  assert.ok(cssSource.includes('.infra-panel-bar {'));
  assert.ok(cssSource.includes('background: var(--qh-primary);'));
  assert.ok(cssSource.includes('pointer-events: none;'));
  assert.ok(cssSource.includes('.infra-panel-cell:hover .infra-panel-bar'));
});
}

// ── 原 panelColWidthContract.test.ts ─────────────────────
{
// 第四十七轮（2026-09-07）：面板子表列宽拖拽+记忆契约——用户问「表格是否可以
// 调节」。主表范式移植：右缘 8px 热区、拖拽直改 colgroup 零重渲、松手写
// state+storage、双击表头清该列记忆；widthKey 同类型面板共享（与资源无关）。

const rendererSource = readFileSync(
  new URL('../src/components/ResourceDetailPanels.tsx', import.meta.url),
  'utf8',
);
const cssSource = readFileSync(
  new URL('../src/styles/detail-drawer.css', import.meta.url),
  'utf8',
);
const normalized = (source: string) => source.replace(/\s+/g, ' ');

test('width key is per panel+section+column with clamped range', () => {
  assert.equal(panelWidthKey('KAFKA_TOPIC', 'groups', 0), 'KAFKA_TOPIC|groups|0');
  assert.equal(clampPanelColWidth(10), 60);
  assert.equal(clampPanelColWidth(99999), 800);
  assert.equal(clampPanelColWidth(210.7), 211);
});

test('stored widths are validated (dirty values silently dropped)', () => {
  const good = parsePanelColWidths(JSON.stringify({
    'KAFKA_TOPIC|groups|0': 210,
    'KAFKA_TOPIC|groups|1': 20,
    'bad|x|2': 'not-a-number',
  }));
  assert.deepEqual(good, { 'KAFKA_TOPIC|groups|0': 210 });
  assert.deepEqual(parsePanelColWidths('not-json'), {});
  assert.deepEqual(parsePanelColWidths(null), {});
  assert.equal(PANEL_COL_WIDTHS_STORAGE_KEY, 'infra.panel.colWidths.v1');
});

test('child table wires resize handles on both branches with controlled width', () => {
  const src = normalized(rendererSource);
  // 2026-12-07 架构收编：ConsoleTable 单源托管 useColumnWidths(storageKey)，面板子表传入共享存储键。
  assert.ok(src.includes('PANEL_COL_WIDTHS_STORAGE_KEY'));
  assert.ok(src.includes('ConsoleTable<PanelChildRow>'));
  assert.ok(src.includes('storageKey={PANEL_COL_WIDTHS_STORAGE_KEY}'));
  assert.ok(src.includes('widthKey,'));
  // 统一组件内：useColumnWidths 持久化 + data-resizable 列序锚 + 右侧让位 + 可见手柄 + 键盘调宽
  const tableKit = normalized(readFileSync(
    new URL('../src/components/table/ConsoleTable.tsx', import.meta.url), 'utf8'));
  for (const needle of [
    'useColumnWidths(storageKey ??',
    "'data-resizable': widthKey",
    'beginTableColumnResize(',
    'beginHeaderDragResize(',
    'event.shiftKey ? 24 : 8',
    'createHeaderResizeCell(',
  ]) {
    assert.ok(tableKit.includes(needle), `ConsoleTable 缺 ${needle}`);
  }
  assert.ok(tableKit.includes('onReset: (key) => resizeContextRef.current.resetWidth(key)'));
});

test('子表空态走共享 EmptyState（compact）', () => {
  const src = normalized(rendererSource);
  assert.ok(src.includes('<EmptyState compact description="暂无数据" />'), 'ChildTable 空态应走共享 EmptyState（compact）');
});

test('resize handle css sits on panel th without breaking sticky head', () => {
  const tableCss = readFileSync(
    new URL('../src/styles/console-table.css', import.meta.url),
    'utf8',
  );
  assert.ok(cssSource.includes('th[data-panel-resizable]::after'));
  assert.ok(cssSource.includes('cursor: col-resize;'));
  assert.ok(cssSource.includes('border-right-color: var(--qh-primary);'));
  // 2026-12-07：全站数据表样式收编到 console-table.css（sticky 表头 + 可见列宽手柄同源）
  const stickyAt = tableCss.indexOf('position: sticky;');
  const gripAt = tableCss.indexOf('.ant-col-resize-grip {');
  assert.ok(stickyAt > 0, 'console-table.css 缺 sticky 表头规则');
  assert.ok(gripAt > stickyAt, '列宽手柄应位于 sticky 表头规则之后');
  assert.ok(tableCss.includes('cursor: col-resize;'));
});

test('round 48: definition/index tables reuse the same resize paradigm', () => {
  const locatorPage = readFileSync(
    new URL('../src/pages/ResourceLocatorPage.tsx', import.meta.url),
    'utf8',
  );
  const normalizedPage = normalized(locatorPage);
  // 2026-12-07 收编 ConsoleTable 单源：抽屉子表共用 infra.locator.defColWidths.v1，
  // 逐列声明 widthKey: 'def|*' / 'idx|*' 保持独立命名空间。
  assert.ok(normalizedPage.includes('storageKey="infra.locator.defColWidths.v1"'));
  for (const [tableId, keyNeedle] of [
    ['resources|columns', "widthKey: 'def|name'"],
    ['resources|indexes', "widthKey: 'idx|name'"],
  ]) {
    assert.ok(normalizedPage.includes(`tableId="${tableId}"`), tableId);
    assert.ok(normalizedPage.includes(keyNeedle), `${keyNeedle} 宽度键`);
  }
});
}

// ── 原 panelCopyContract.test.ts ─────────────────────────
{
// 第二十六轮（2026-09-05）面板复制契约：八面元信息面板的值/单元格点击复制——
// 渲染器 onCopy 注入式（message 上下文留页面层）、'—' 占位不复制、
// 页面接线 copySafeIdentifier（manualCopy 兜底+内容摘要 toast 第十九轮防线）。

const rendererSource = readFileSync(
  new URL('../src/components/ResourceDetailPanels.tsx', import.meta.url),
  'utf8',
);
const pageSource = readFileSync(
  new URL('../src/pages/ResourceLocatorPage.tsx', import.meta.url),
  'utf8',
);
const cssSource = readFileSync(
  new URL('../src/styles/detail-drawer.css', import.meta.url),
  'utf8',
);

test('panel renderer exposes onCopy and guards placeholder values', () => {
  assert.ok(rendererSource.includes('onCopy?: (value: string, label: string) => void'));
  assert.ok(rendererSource.includes('value !== COPYABLE_PLACEHOLDER'));
  assert.ok(rendererSource.includes('infra-panel-copyable'));
  // KV 与 CHILD_TABLE 两型都接线（METRICS 不接——指标卡片点击复制语义弱）。
  // 2026-12-07：ChildTable 列宽由 ConsoleTable(storageKey) 单源自管，不再经父层透传 colWidths。
  const normalized = rendererSource.replace(/\s+/g, ' ');
  assert.ok(normalized.includes(
    '<KvTable section={section} onCopy={onCopy} sparklineOf={sparklineOf} />'));
  assert.ok(normalized.includes(
    '<ChildTable section={section} panelKind={panelKind} onCopy={onCopy} onNavigate={onNavigate} />'));
});

test('resource page injects copySafeIdentifier into panels', () => {
  assert.ok(pageSource.includes('onCopy={copySafeIdentifier}'));
  // 2026-12-02：回执统一出口再收敛——copySafeIdentifier 直接委托 copyWithToast
  // （空值守卫 + 内容摘要 + unverified 自救），页面只 import 单源一个名字。
  assert.ok(pageSource.includes("import { copyWithToast } from '../utils/manualCopy'"));
});

test('copyable hover affordance exists in panel css', () => {
  assert.ok(cssSource.includes('.infra-panel-copyable { cursor: copy; }'));
  assert.ok(cssSource.includes('.infra-panel-copyable:hover'));
});

test('第三十七轮：复制整份面板 JSON——注入式回调+空态守卫+页面接线', () => {
  // 渲染器：onCopyJson 可选注入（未注入不渲染按钮），panels 非空守卫
  const normalized = rendererSource.replace(/\s+/g, ' ');
  assert.ok(normalized.includes('onCopyJson?: (json: string, label: string) => void'));
  assert.ok(normalized.includes('{onCopyJson && panels ? ('));
  assert.ok(normalized.includes('JSON.stringify(panels.sections, null, 2)'));
  // 页面接线：复用 copySafeIdentifier 链（19 轮加固的手动兜底+摘要 toast）
  assert.ok(pageSource.includes("onCopyJson={(json, label) => void copySafeIdentifier(json, label)}"));
});
}

// ── 原 panelNavContract.test.ts ──────────────────────────
{
// 第二十七轮（2026-09-05）面板跳转契约：面板子表资源名点击→资源中心带上下文搜索。
// PANEL_NAV_TARGETS 只登记「该列的值是目录内另一资源名」的语义位（锁定映射集合，
// 防止 provider 列序调整后映射漂移成死链）；跳转只带 q+type 不筛产品（同名跨产品
// 全列出，用户在结果里辨认同源行）；跳转语义位优先于复制（该列不挂复制热区）。
// 目标类型必须是资源中心 URL 白名单 + 扫描器真实产出的资源（死链防线）。

const rendererSource = readFileSync(
  new URL('../src/components/ResourceDetailPanels.tsx', import.meta.url),
  'utf8',
);
const pageSource = readFileSync(
  new URL('../src/pages/ResourceLocatorPage.tsx', import.meta.url),
  'utf8',
);
const cssSource = readFileSync(
  new URL('../src/styles/detail-drawer.css', import.meta.url),
  'utf8',
);
const locatorViewSource = readFileSync(
  new URL('../src/features/resource-locator/resourceLocatorView.ts', import.meta.url),
  'utf8',
);

const normalized = (source: string) => source.replace(/\s+/g, ' ');

test('PANEL_NAV_TARGETS locks the navigable semantic positions', () => {
  const src = normalized(rendererSource);
  // Kafka topic 消费组子表（第 0 列=消费组名，KafkaResourceScanner 产出 CONSUMER_GROUP）
  assert.ok(src.includes(
    "KAFKA_TOPIC: { groups: { columnIndex: 0, resourceType: 'CONSUMER_GROUP'"));
  // Kafka 消费组面板分区明细（第 0 列=Topic 名）
  assert.ok(src.includes(
    "KAFKA_CONSUMER_GROUP: { partitions: { columnIndex: 0, resourceType: 'TOPIC'"));
  // RocketMQ 自建来源消费组子表（云端变体 groups 恒空行，不注册——映射对象无其 key）
  assert.ok(src.includes(
    "ROCKETMQ_TOPIC: { groups: { columnIndex: 0, resourceType: 'CONSUMER_GROUP'"));
  assert.ok(!src.includes('ROCKETMQ_TOPIC_CLOUD: {'));
  // RocketMQ 消费组面板队列明细（第 0 列=Topic 名，第二十九轮）
  assert.ok(src.includes(
    "ROCKETMQ_CONSUMER_GROUP: { queues: { columnIndex: 0, resourceType: 'TOPIC'"));
  // ES 索引别名子表（第 0 列=别名，ElasticsearchResourceScanner 产出 ALIAS）
  assert.ok(src.includes(
    "ELASTICSEARCH_INDEX: { aliases: { columnIndex: 0, resourceType: 'ALIAS'"));
  // 2026-11-21 波8 R166 B4：ES 别名面板目标索引子表（第 0 列=索引名 → INDEX）
  assert.ok(src.includes(
    "ELASTICSEARCH_ALIAS: { targets: { columnIndex: 0, resourceType: 'INDEX'"));
  // 2026-11-21 波8 R166 B4：ES 数据流面板后备索引子表（第 0 列=索引名 → INDEX）
  assert.ok(src.includes(
    "ELASTICSEARCH_DATA_STREAM: { targets: { columnIndex: 0, resourceType: 'INDEX'"));
  // 2026-12-08：QUEUE / EXCHANGE 已纳入资源类型枚举与 URL 白名单，点亮 RabbitMQ 双向钻取
  assert.ok(src.includes("RABBITMQ_EXCHANGE: { bindings: { columnIndex: 0, resourceType: 'QUEUE'"));
  assert.ok(src.includes("RABBITMQ_QUEUE: { bindings: { columnIndex: 0, resourceType: 'EXCHANGE'"));
});

test('navigable target types are searchable in locator URL whitelist', () => {
  // 跳转落 type=... query，白名单不含的目标类型会被资源页静默丢弃（死链）。
  // 直接锁白名单数组全文（含 QUEUE / EXCHANGE / TOPIC / CONSUMER_GROUP / ALIAS / SERVICE）。
  assert.ok(normalized(locatorViewSource).includes(
    "const URL_RESOURCE_TYPE_VALUES: string[] = [ 'INSTANCE', 'DATABASE', 'SCHEMA',"
    + " 'TABLE', 'TOPIC', 'CONSUMER_GROUP', 'QUEUE', 'EXCHANGE', 'INDEX', 'ALIAS', 'DATA_STREAM', 'COLLECTION',"
    + " 'SERVICE', ];"));
});

test('navigable column renders link-like span and yields the copy slot', () => {
  const src = normalized(rendererSource);
  // 跳转分支：可导航 span + 语义提示，回调走收窄后的非可选局部量，附带 stopPropagation 的 CopyButton
  assert.ok(src.includes('className="infra-panel-navigable"'));
  assert.ok(src.includes('title={`点击查看该${target.label}`}') || src.includes('点击查看该'));
  assert.ok(src.includes('onClick={() => go(text, target.resourceType)}'));
  assert.ok(src.includes('stopPropagation onCopy={() => onCopy(text, title)}'));
  // 其余列复制分支仍在
  assert.ok(src.includes('onClick={canCopy && onCopy ? () => onCopy(text, title) : undefined}'));
});

test('resource page wires panel navigation to in-drawer drill with contextual fallback', () => {
  // 2026-12-08：面板子表点击优先抽屉内栈式直钻（drillDrawerResource），未命中目录时平滑降级到 navigatePanelTarget
  assert.ok(normalized(pageSource).includes(
    'onNavigate={(resourceName, resourceType) => void drillDrawerResource({ keyword: resourceName, resourceType, environment: sourceEnvironment, })}'));
  assert.ok(normalized(pageSource).includes('navigatePanelTarget(keyword, target.resourceType);'));
  // KeepAlive 同页不重挂载：降级跳转仍由 setQuery 驱动，随手收抽屉+matchMode 复位，页长沿用用户当前选择。
  assert.ok(normalized(pageSource).includes(
    "const navigatePanelTarget = useCallback((resourceName: string, resourceType: string) => {"
    + " setDrawerOpen(false); setMatchMode('CONTAINS'); setQuery({"));
  assert.ok(normalized(pageSource).includes(
    "resourceTypes: [resourceType as InfrastructureResourceType]"));
  const fnBody = pageSource.slice(
    pageSource.indexOf('navigatePanelTarget = useCallback'),
    pageSource.indexOf('}, [query.pageSize]);') + 20,
  );
  assert.ok(!fnBody.includes('navigate('), '跳转函数不得调用 navigate()');
  assert.ok(!fnBody.includes('productTypes'));
});

test('navigable affordance exists in panel css', () => {
  assert.ok(cssSource.includes('.infra-panel-navigable { cursor: pointer;'));
  assert.ok(cssSource.includes('.infra-panel-navigable:hover'));
});
}

// ── 原 panelSparklineContract.test.ts ────────────────────
{
// 第四十二轮（2026-09-07 可视化轴第二批）：面板堆积趋势 sparkline 契约。
// 采样=KV_TABLE 中 label 含「堆积」的条目（与 41 轮列条形同关键词，关键词集合
// 在此锁定）；渲染=值旁内联 SVG 折线（历史 >=2 点才画，纯展示层不碰复制/跳转）。

const rendererSource = readFileSync(
  new URL('../src/components/ResourceDetailPanels.tsx', import.meta.url),
  'utf8',
);
const cssSource = readFileSync(
  new URL('../src/styles/detail-drawer.css', import.meta.url),
  'utf8',
);
const normalized = (source: string) => source.replace(/\s+/g, ' ');

const kvSection = (entries: { label: string; value: string }[]) => ({
  key: 'overview', title: '概览', type: 'KV_TABLE' as const, entries,
});

test('sampling extracts lag entries from KV tables only', () => {
  assert.equal(SPARKLINE_LAG_KEYWORD, '堆积');
  const sections = [
    kvSection([
      { label: '总堆积', value: '1,234' },
      { label: '最大分区堆积', value: '567' },
      { label: '成员数', value: '16' },
      { label: '提交分区数', value: '12（已截断）' },
    ]),
    {
      key: 'partitions', title: '分区堆积明细', type: 'CHILD_TABLE' as const,
      columns: ['Topic', '堆积'], rows: [['t1', '9,999']],
    },
    {
      key: 'metrics', title: '指标', type: 'METRICS' as const,
      metrics: [{ label: '总堆积', value: '1', unit: null, hint: null, state: 'NEUTRAL' as const }],
    },
  ];
  const samples = sampleLagEntries(sections);
  // 只采 KV_TABLE 的堆积条目（子表行是即时明细不进趋势；千分位解析、非数值丢弃）
  assert.deepEqual(samples, [
    { label: '总堆积', value: 1234 },
    { label: '最大分区堆积', value: 567 },
  ]);
});

test('parse/format round-trip on thousand-separated counts', () => {
  assert.equal(parsePanelNumber('1,234'), 1234);
  assert.equal(parsePanelNumber('0'), 0);
  assert.equal(parsePanelNumber('12（已截断）'), null);
  assert.equal(parsePanelNumber('—'), null);
  assert.equal(parsePanelNumber(undefined), null);
  assert.equal(formatCountText(1234567), '1,234,567');
  assert.equal(formatCountText(0), '0');
});

test('history recording caps buckets and series (no unbounded growth)', () => {
  const history = new Map();
  const panels = { sections: [kvSection([{ label: '总堆积', value: '10' }])] };
  recordLagSamples(history, 'r1', panels);
  recordLagSamples(history, 'r1', { sections: [kvSection([{ label: '总堆积', value: '20' }])] });
  assert.deepEqual(history.get('r1')?.get('总堆积'), [10, 20]);
  // 无堆积条目的面板不产生空桶
  recordLagSamples(history, 'r2', { sections: [kvSection([{ label: '成员数', value: '3' }])] });
  assert.ok(!history.has('r2'));
  // 桶 FIFO 上限
  for (let i = 0; i < SPARKLINE_MAX_RESOURCES + 5; i += 1) {
    recordLagSamples(history, `k${i}`, panels);
  }
  assert.equal(history.size, SPARKLINE_MAX_RESOURCES);
  // 序列样本上限截断（保留最近的）
  for (let i = 0; i < SPARKLINE_MAX_SAMPLES + 5; i += 1) {
    recordLagSamples(history, 'k0', { sections: [kvSection([{ label: '总堆积', value: String(i) }])] });
  }
  const series = history.get('k0')?.get('总堆积');
  assert.equal(series?.length, SPARKLINE_MAX_SAMPLES);
  assert.equal(series?.[series.length - 1], SPARKLINE_MAX_SAMPLES + 4);
});

test('sparkline points normalize and keep flat line for equal values', () => {
  assert.deepEqual(sparklinePoints([5], 72, 18), []);
  assert.deepEqual(sparklinePoints([], 72, 18), []);
  const rising = sparklinePoints([0, 10], 72, 18, 2);
  assert.equal(rising.length, 2);
  assert.deepEqual(rising[0], [2, 16]);
  assert.deepEqual(rising[1], [72 - 2, 2]);
  // 全等值 → 水平中线（「无变化」的正确编码，产线稳态堆积=0 的主形态）
  const flat = sparklinePoints([0, 0, 0], 72, 18, 2);
  assert.ok(flat.every(([, y]) => y === 9));
});

test('sparkline title reports count, current and range', () => {
  assert.equal(
    sparklineTitle([1000, 2000, 1500]),
    '最近 3 次采样 · 当前 1,500 · 区间 1,000 ~ 2,000',
  );
});

test('renderer wires sampling on load success and renders inline trend', () => {
  const src = normalized(rendererSource);
  // 采样点在 load 成功回调内（TTL 与手动刷新统一走此路径，先采样后 setPanels 驱动重渲）
  assert.ok(src.includes('recordLagSamples(historyRef.current, key, result);'));
  assert.ok(src.includes('setPanels(result);'));
  const order = src.indexOf('recordLagSamples(historyRef.current, key, result);')
    < src.indexOf('setPanels(result);');
  assert.ok(order);
  // 渲染条件：历史 >=2 点触发（TrendSparkline 内部再经 shouldRenderSparkline 抑制全 0 水平线）
  assert.ok(src.includes('series.length >= 2 ? <TrendSparkline values={series} label={entry.label} /> : null'));
  // 纯展示层：sparkline 不挂复制（复制经智能白名单 isCopyWorthyEntry + CopyButton 挂载，互不干扰）
  assert.ok(src.includes('<KeyValueList'));
  assert.ok(src.includes('isCopyWorthyEntry(entry.label, entry.displayValue)'));
  assert.ok(src.includes('onCopy={() => onCopy(entry.displayValue, entry.label)}'));
  // 折线+面积+末端点三件套与 hover 态
  assert.ok(src.includes('className="infra-panel-sparkline-line"'));
  assert.ok(src.includes('className="infra-panel-sparkline-area"'));
  assert.ok(src.includes('className="infra-panel-sparkline-dot"'));
});

test('sparkline css layers use brand color without stealing click', () => {
  assert.ok(cssSource.includes('.infra-panel-sparkline-line {'));
  assert.ok(cssSource.includes('stroke: var(--qh-primary);'));
  assert.ok(cssSource.includes('.infra-panel-sparkline-area {'));
  assert.ok(cssSource.includes('.infra-panel-sparkline:hover .infra-panel-sparkline-area'));
  // KV 值行内联布局（趋势与值同行，空间不挤占 Descriptions 两列）
  assert.ok(cssSource.includes('.infra-panel-kv-value-row {'));
});
}

// ── 原 panelTablePolishContract.test.ts ──────────────────
{
// 第四十三轮（2026-09-07）：弹窗（抽屉）内表格极致化——用户反馈「表格太简陋、
// 不能因为弹窗而降低质量」。三件事：①抽屉默认宽 720→1080；②面板子表全列
// 客户端排序（数值序/'—'沉尾/中文 locale；纯视图层不破坏服务端展示序语义）；
// ③抽屉内表格质感统一 CSS 层（表头 sticky 吸附+斑马纹+hover 压回）。

const rendererSource = readFileSync(
  new URL('../src/components/ResourceDetailPanels.tsx', import.meta.url),
  'utf8',
);
const cssSource = readFileSync(
  new URL('../src/styles/detail-drawer.css', import.meta.url),
  'utf8',
);
const drawerHookSource = readFileSync(
  new URL('../src/hooks/useResizableDrawer.ts', import.meta.url),
  'utf8',
);
const normalized = (source: string) => source.replace(/\s+/g, ' ');

test('cell comparator: numeric order, placeholder sinks, zh locale for text', () => {
  // 千分位数值列按数值序（不是字典序：'9' > '10' 是错的）
  assert.ok(compareCellValues('1,234', '10') > 0);
  assert.ok(compareCellValues('10', '9') > 0);
  assert.equal(compareCellValues('0', '0'), 0);
  // '—'/空恒沉尾（无论对方是什么）
  assert.ok(compareCellValues('—', '1') > 0);
  assert.ok(compareCellValues('', '1') > 0);
  assert.ok(compareCellValues('1', '—') < 0);
  assert.equal(compareCellValues('—', ''), 0);
  // 文本中文 locale
  assert.ok(compareCellValues('消费组a', '消费组b') < 0);
  // 混合列数值在前
  assert.ok(compareCellValues('10', '文本') < 0);
});

test('empty check covers placeholder and whitespace forms', () => {
  assert.equal(isEmptyCellValue('—'), true);
  assert.equal(isEmptyCellValue(' '), true);
  assert.equal(isEmptyCellValue(''), true);
  assert.equal(isEmptyCellValue(undefined), true);
  assert.equal(isEmptyCellValue('0'), false);
});

test('child table wires full-column sorter without touching copy/bar/nav branches', () => {
  const src = normalized(rendererSource);
  // 2026-12-01：全列排序由 ConsoleTable 统一承载——面板只声明 sortKind/sortValue。
  assert.ok(src.includes('sortKind: columnSortKind(columnIndex)'));
  assert.ok(src.includes("sortValue: (row) => String(row[`c${columnIndex}`] ?? '')"));
  // 共享比较器来自 panelTableView（与条形/sparkline/存储占比的解析口径同源）
  assert.ok(src.includes("from '../features/resource-locator/panelTableView'"));
  // 不设 defaultSortOrder——未排序时保持服务端展示序（堆积降序等语义）
  assert.ok(!src.includes('defaultSortOrder'));
  const tableKit = normalized(readFileSync(
    new URL('../src/components/table/ConsoleTable.tsx', import.meta.url), 'utf8'));
  assert.ok(tableKit.includes('compareCellValues(valueOf(a), valueOf(b))'));
  assert.ok(tableKit.includes('sorter: true as const'));
  assert.ok(tableKit.includes('sortIcon: consoleSortIcon'));
  assert.ok(tableKit.includes('sortDirections'));
  // 41 轮条形渲染与复制语义仍在（排序不得挤掉既有交互）
  assert.ok(src.includes("className={canCopy ? 'infra-panel-bar-cell infra-panel-copyable' : 'infra-panel-bar-cell'}"));
});

test('drawer default width is 1080 (bigger canvas, memory still wins)', () => {
  assert.ok(drawerHookSource.includes('export const DRAWER_DEFAULT_WIDTH = 1080;'));
  // 记忆值优先级与视口钳制不变（39 轮防护不得回退）
  assert.ok(drawerHookSource.includes('value > window.innerWidth'));
  const consoleDrawer = readFileSync(
    new URL('../src/components/ConsoleDrawer.tsx', import.meta.url),
    'utf8',
  );
  assert.ok(consoleDrawer.includes('const DEFAULT_FALLBACK_WIDTH = `min(${DRAWER_DEFAULT_WIDTH}px, 100vw)`;'));
  assert.ok(consoleDrawer.includes('const resolvedWidth = canResize && drawerWidth !== undefined ? drawerWidth : defaultWidth;'));
  const locatorDrawer = readFileSync(
    new URL('../src/pages/ResourceLocatorPage.tsx', import.meta.url),
    'utf8',
  );
  const connectionDrawer = readFileSync(
    new URL('../src/features/connections/DetailDrawer.tsx', import.meta.url),
    'utf8',
  );
  assert.ok(locatorDrawer.includes('defaultWidth="min(1080px, 100vw)"'));
  assert.ok(connectionDrawer.includes('defaultWidth="min(1080px, 100vw)"'));
});

test('drawer tables share a polish css layer: sticky head, zebra, hover override', () => {
  // 2026-12-07：全站表格（含抽屉内表格）统一走 ConsoleTable + src/styles/console-table.css 单一皮肤层
  const tableCss = readFileSync(
    new URL('../src/styles/console-table.css', import.meta.url),
    'utf8',
  );
  // 表头吸附：sticky + 不透明实底（透行即破功）
  assert.ok(tableCss.includes('.console-table .ant-table-thead > tr > th'));
  assert.ok(tableCss.includes('position: sticky;'));
  assert.ok(tableCss.includes('background-color: var(--infra-muted-bg) !important;'));
  // 斑马退役：行底统一走 --row-bg，不再铺偶行色带
  assert.ok(!tableCss.includes(':nth-child(even)'), '偶行仍在铺底色（斑马回潮）');
  assert.ok(!tableCss.includes('row-stripe-bg'), '表格又铺斑马——两列数据会被切成色带');
  assert.ok(tableCss.includes('box-shadow: none;'), '表格单元格不得以阴影画行分隔');
  // hover 压回：存在且晚于基础行声明
  const baseRowAt = tableCss.indexOf('.console-table .ant-table-tbody > tr.console-table-row {');
  const hoverAt = tableCss.indexOf('.console-table .ant-table-tbody > tr.console-table-row:hover');
  assert.ok(baseRowAt > 0 && hoverAt > baseRowAt, 'hover 行底规则应晚于基础行声明');
  assert.ok(tableCss.includes('--row-bg: var(--infra-row-hover-bg);'));
});

test('round 46: byte-text columns sort numerically and bars move smoothly', () => {
  // 排序比较器对 formatBytes 文本也走数值序（否则 44 轮体量列是字典序错序）
  const viewSource = readFileSync(
    new URL('../src/features/resource-locator/panelTableView.ts', import.meta.url),
    'utf8',
  );
  const normalizedView = viewSource.replace(/\s+/g, ' ');
  assert.ok(normalizedView.includes('parsePanelNumber(a) ?? parseByteSizeText(a)'));
  assert.ok(normalizedView.includes('export function barValueOf('));
  // 2026-12-07：移除可视化元素 opacity:0 淡入闪屏（避免轮询与抽屉切换闪烁），仍禁 width 布局过渡并保留 reduced-motion。
  assert.doesNotMatch(cssSource, /transition:s*width/, '布局属性 width 不得进过渡列表（抖动放大器，W21 清存量）');
  assert.ok(!cssSource.includes('@keyframes infra-fade-in'), '已移除可视化元素淡入闪屏动画');
  assert.ok(cssSource.includes('@media (prefers-reduced-motion: reduce)'));
});

test('2026-11-19 metrics 三档层次（对标 ES MetaStrip）：值等宽可竖读、单位/标签退到三级灰', () => {
  // 值档：15px/600（JSX strong）+ tabular-nums——数字是面板里最该扫读的，
  // 此前值/单位/标签全按默认灰平铺（用户实报「扁平化不代表没有区分」）
  assert.ok(cssSource.includes(
    '.infra-panel-metric-value { font-size: var(--infra-font-size-strong); line-height: 22px; font-variant-numeric: tabular-nums; }'));
  // 单位档与标签档：三级灰（值的一部分不抢值 / 只作定位的最暗层）
  assert.ok(cssSource.includes(
    '.infra-panel-metric-unit { margin-left: 2px; font-size: var(--infra-font-size-group); color: var(--qh-text-tertiary); }'));
  assert.ok(cssSource.includes(
    '.infra-panel-metric-label { font-size: var(--infra-font-size-group); color: var(--qh-text-tertiary); }'));
});

test('2026-11-19 WARN/ERROR 状态圆点（色盲冗余）：两消费点值前挂同色圆点，不只靠文字色', () => {
  const src = normalized(rendererSource);
  // 源码：KV 值与 metric 值两处 stateType 消费点都插 StateDot
  assert.ok(src.includes('function StateDot('));
  assert.equal(src.split('<StateDot state={entry.state} />').length - 1, 1, 'KV 值缺状态圆点');
  assert.equal(src.split('<StateDot state={metric.state} />').length - 1, 1, 'metric 值缺状态圆点');
  // 类名拼装/渲染统一在共享件（components/infraDot + components/StatusDot），
  // StateDot 只保留 state→tone 映射（2026-12-02 单源）。
  assert.ok(src.includes('<StatusDot tone={tone} />'));
  const dotModule = readFileSync(new URL('../src/components/infraDot.ts', import.meta.url), 'utf8');
  assert.ok(dotModule.includes('return modifier ? `infra-dot infra-dot-${modifier}` : \'infra-dot\';'));
  // OK/NEUTRAL 不画（与 stateType 同口径：全绿一屏反而没有层级）
  assert.ok(src.includes("const tone = state ? STATE_DOT_TONE[state] : undefined;"));
  assert.ok(src.includes('if (!tone) {'));
  // CSS：通用状态圆点住共享切片 polish.css（266 架构裁决：跨页件不住单页切片），
  // 四色映射 ok=success / warn=warning / err=error / 基础=grey(tertiary)
  const polish = readFileSync(new URL('../src/styles/polish.css', import.meta.url), 'utf8');
  // 2026-12-03 边界并入共享块（原 .infra-dot,.mcp-dot 合并规则随 mcp-dot 退役）。
  assert.ok(polish.includes(
    '.infra-dot { display: inline-block; width: 7px; height: 7px; border-radius: var(--infra-radius-circle); margin-right: 4px; vertical-align: middle; background: var(--qh-text-tertiary); border: 1px solid var(--qh-border-secondary); }'));
  assert.ok(polish.includes('.infra-dot-ok { background: var(--qh-success); }'));
  assert.ok(polish.includes('.infra-dot-warn { background: var(--qh-warning); }'));
  assert.ok(polish.includes('.infra-dot-err { background: var(--qh-error); }'));
});
}
