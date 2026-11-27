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
  // 2026-11-18：窗口 700 → 2000。加「单元格语义色调」后，条形分支之后多了一个 else 渲染分支，
  // 700 字符窗口够不到 onCell 了。判据本身不变（条形分支之后、同一列对象上仍有 onCell 复制），
  // 只是把"固定字符数"这种脆弱位置换成足够覆盖一个列定义的窗口。
  const branch = src.slice(src.indexOf('...(barMax ? {'), src.indexOf('...(barMax ? {') + 2000);
  assert.ok(branch.includes('onCell: (record: Record<string, unknown>) => copyableSpanProps'));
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
  // 48 轮起 hook 泛化到 hooks/useColumnWidths.ts（storageKey 参数化），面板传专用 key
  assert.ok(src.includes("useColumnWidths(PANEL_COL_WIDTHS_STORAGE_KEY)"));
  assert.ok(src.includes('PANEL_COL_WIDTHS_STORAGE_KEY'));
  // 热区判定在泛化 hook 内（右缘 8px，其余放行 sorter）
  const hookSource = readFileSync(
    new URL('../src/hooks/useColumnWidths.ts', import.meta.url),
    'utf8',
  );
  const normalizedHook = normalized(hookSource);
  assert.ok(normalizedHook.includes('if (event.clientX < rect.right - 8) { return; }'));
  // 拖拽中直改 th 宽（子表无 colgroup，ellipsis→fixed 布局下 th 宽=列宽），松手 setColWidths+storage（受控闭环）
  assert.ok(normalizedHook.includes("th.style.width = `${clampPanelColWidth(startWidth + (move.clientX - startX))}px`;"));
  assert.ok(normalizedHook.includes('setColWidths(next);'));
  // 2026-11-27 收编：双击/Home 复位挂在可见手柄上（旧 th 热区的 onDoubleClick 退场）
  assert.ok(src.includes('onNudge={() => resetPanelColumnWidth?.(widthKey)}'));
  assert.ok(src.includes("event.key === 'Home'"));
  // 两分支（跳转列+普通列）都带 width 受控 + data-resizable 锚（让位机制按列序收集）
  assert.equal(src.split('width: colWidths?.[widthKey],').length - 1, 2);
  assert.equal(src.split("'data-resizable': widthKey,").length - 1, 1);
  assert.equal(src.split('onHeaderCell: () => resizeHeaderProps,').length - 1, 2);
  // 可见手柄 + 让位提交（与列表同一语言）
  assert.ok(src.includes('<HeaderResizeGrip'));
  assert.ok(src.includes('beginTableColumnResize({'));
  assert.ok(src.includes('yieldedPanelWidths({'));
});

test('子表空态走共享 EmptyState（compact）', () => {
  const src = normalized(rendererSource);
  assert.ok(src.includes('<EmptyState compact description="暂无数据" />'), 'ChildTable 空态应走共享 EmptyState（compact）');
});

test('resize handle css sits on panel th without breaking sticky head', () => {
  assert.ok(cssSource.includes('th[data-panel-resizable]::after'));
  assert.ok(cssSource.includes('cursor: col-resize;'));
  assert.ok(cssSource.includes('border-right-color: var(--qh-primary);'));
  // sticky 表头规则仍在前（43 轮质感层不得回退）
  assert.ok(cssSource.indexOf('position: sticky;') > 0);
});

test('round 48: definition/index tables reuse the same resize paradigm', () => {
  const locatorPage = readFileSync(
    new URL('../src/pages/ResourceLocatorPage.tsx', import.meta.url),
    'utf8',
  );
  const normalizedPage = normalized(locatorPage);
  // 泛化 hook 独立命名空间（字段表/索引表与面板子表互不串记忆）
  assert.ok(normalizedPage.includes("useColumnWidths('infra.locator.defColWidths.v1')"));
  // 字段表 6 列 + 索引表 3 列全部挂手柄（终审 P2：能算宽的列带 currentWidth 走键盘
  // 语义；idx|columns 自适应列不带——defResizeProps 无参时连 tabIndex 一起卸，不留死焦点）
  const defKeys = ['def|name', 'def|type', 'def|nullable', 'def|comment', 'def|defaultValue', 'def|actions'];
  defKeys.forEach((key) => {
    assert.ok(normalizedPage.includes(`defResizeProps('${key}', defColWidths['${key}'] ?? `), key);
    assert.ok(normalizedPage.includes(`defColWidths['${key}'] ?? `), key);
  });
  assert.ok(normalizedPage.includes("defResizeProps('idx|name', defColWidths['idx|name'] ?? 200)"), 'idx|name');
  assert.ok(normalizedPage.includes("defResizeProps('idx|type', defColWidths['idx|type'] ?? 80)"), 'idx|type');
  assert.ok(normalizedPage.includes("defResizeProps('idx|columns')"), 'idx|columns（自适应列不带 currentWidth，也不留死焦点）');
  // 记忆值优先，默认宽保留（width 覆盖形态）
  assert.ok(normalizedPage.includes("width: defColWidths['def|name'] ?? 200"));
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
  assert.ok(rendererSource.includes("value === COPYABLE_PLACEHOLDER"));
  assert.ok(rendererSource.includes('infra-panel-copyable'));
  // KV 与 CHILD_TABLE 两型都接线（METRICS 不接——指标卡片点击复制语义弱）。
  // 第二十七轮起 ChildTable 增 panelKind/onNavigate（跳转语义位），归一空白后断言。
  const normalized = rendererSource.replace(/\s+/g, ' ');
  assert.ok(normalized.includes(
    '<KvTable section={section} onCopy={onCopy} sparklineOf={sparklineOf} />'));
  assert.ok(normalized.includes(
    '<ChildTable section={section} panelKind={panelKind} onCopy={onCopy} onNavigate={onNavigate} colWidths={colWidths} setColumnWidths={setColumnWidths} resetPanelColumnWidth={resetPanelColumnWidth} />'));
});

test('resource page injects copySafeIdentifier into panels', () => {
  assert.ok(pageSource.includes('onCopy={copySafeIdentifier}'));
  // 216 批：copiedPreview 直用改为 copiedToastText 统一出口（unverified 自救指引）
  assert.ok(pageSource.includes("import { copyWithManualFallback, copiedToastText } from '../utils/manualCopy'"));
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
  // 2026-11-21 波8 R166 B4：RabbitMQ 绑定子表刻意不登记导航（QUEUE 不在 URL 白名单，
  // 登记即死链——判例见 ResourceDetailPanels 映射注释），锁「不登记」本身防后人误加
  assert.ok(!src.includes('RABBITMQ_EXCHANGE: { bindings: {'));
});

test('navigable target types are searchable in locator URL whitelist', () => {
  // 跳转落 type=... query，白名单不含的目标类型会被资源页静默丢弃（死链）。
  // 直接锁白名单数组全文（TOPIC/CONSUMER_GROUP/ALIAS 三目标齐备）。
  // 第五十四轮：白名单扩 SERVICE（Nacos 服务面板 schema 扩展第一批）。
  assert.ok(normalized(locatorViewSource).includes(
    "const URL_RESOURCE_TYPE_VALUES: string[] = [ 'INSTANCE', 'DATABASE', 'SCHEMA',"
    + " 'TABLE', 'TOPIC', 'CONSUMER_GROUP', 'INDEX', 'ALIAS', 'DATA_STREAM', 'COLLECTION',"
    + " 'SERVICE', ];"));
});

test('navigable column renders link-like span and yields the copy slot', () => {
  const src = normalized(rendererSource);
  // 跳转分支：可导航 span + 语义提示，回调走收窄后的非可选局部量
  assert.ok(src.includes('className="infra-panel-navigable"'));
  assert.ok(src.includes('title={`点击查看该${target.label}`}') || src.includes('点击查看该'));
  assert.ok(src.includes('onClick={() => go(value, target.resourceType)}'));
  // 复制分支保持不变（其余列仍有复制热区）
  assert.ok(src.includes('copyableSpanProps('));
});

test('resource page wires panel navigation to contextual search', () => {
  assert.ok(pageSource.includes('onNavigate={navigatePanelTarget}'));
  // KeepAlive 同页不重挂载：跳转必须 setQuery 驱动（navigate() 只改 URL 是产线实证过的
  // 「跳转表象失效」），随手收抽屉+matchMode 复位，页长沿用用户当前选择。
  assert.ok(normalized(pageSource).includes(
    "const navigatePanelTarget = useCallback((resourceName: string, resourceType: string) => {"
    + " setDrawerOpen(false); setMatchMode('CONTAINS'); setQuery({"));
  assert.ok(normalized(pageSource).includes(
    "resourceTypes: [resourceType as InfrastructureResourceType]"));
  // 只带 keyword+type 不筛产品——同名跨产品也全列出（设计口径，勿加 product 维度）；
  // 不得走 navigate()（产线实证同页导航 state 不跟动）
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
  // 渲染条件：历史 >=2 点才画；不足时无占位
  assert.ok(src.includes('series.length >= 2 ? <TrendSparkline values={series} label={entry.label} /> : null'));
  // 纯展示层：sparkline 不挂复制（copyable 仍在值 span 上）
  assert.ok(src.includes('{...copyableSpanProps(entry.value, entry.label, onCopy)}'));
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
  // 两个列装配分支（跳转列+普通列）都挂 sorter
  assert.equal(src.split('sorter: (a, b) => compareCellValues(').length - 1, 2);
  // 共享比较器来自 panelTableView（与条形/sparkline/存储占比的解析口径同源）
  assert.ok(src.includes("from '../features/resource-locator/panelTableView'"));
  assert.ok(src.includes('(a as Record<string, string>)[`c${columnIndex}`]'));
  // 不设 defaultSortOrder——未排序时保持服务端展示序（堆积降序等语义）
  assert.ok(!src.includes('defaultSortOrder'));
  // 41 轮条形渲染与复制 onCell 仍在（排序不得挤掉既有交互）
  assert.ok(src.includes('...(barMax ? {'));
  assert.ok(src.includes('onCell: (record: Record<string, unknown>) => copyableSpanProps'));
});

test('drawer default width is 1080 (bigger canvas, memory still wins)', () => {
  assert.ok(drawerHookSource.includes('export const DRAWER_DEFAULT_WIDTH = 1080;'));
  // 记忆值优先级与视口钳制不变（39 轮防护不得回退）
  assert.ok(drawerHookSource.includes('value > window.innerWidth'));
  const locatorDrawer = readFileSync(
    new URL('../src/pages/ResourceLocatorPage.tsx', import.meta.url),
    'utf8',
  );
  const connectionDrawer = readFileSync(
    new URL('../src/features/connections/DetailDrawer.tsx', import.meta.url),
    'utf8',
  );
  assert.ok(locatorDrawer.includes("width={drawerWidth ?? 'min(1080px, 100vw)'}"));
  assert.ok(connectionDrawer.includes("width={drawerWidth ?? 'min(1080px, 100vw)'}"));
});

test('drawer tables share a polish css layer: sticky head, zebra, hover override', () => {
  // 表头吸附：sticky+实底（透行即破功）+两抽屉 className 前缀（portal 安全）
  assert.ok(cssSource.includes('.infrastructure-drawer .ant-drawer-body .ant-table-thead > tr > th'));
  assert.ok(cssSource.includes('.infra-resource-drawer .ant-drawer-body .ant-table-thead > tr > th'));
  assert.ok(cssSource.includes('position: sticky;'));
  assert.ok(cssSource.includes('background: var(--qh-table-fixed-bg);'));
  // 坐标台（2026-11-13）：斑马退役——偶行显式声明 transparent（不加色带），
  // 行分隔交给主表同款刻度线；这条断言锁的是「偶行不得再铺底色」。
  const zebraBlock = cssSource.match(/\.ant-table-tbody > tr:nth-child\(even\) > td[^{]*\{[^}]*\}/);
  assert.ok(zebraBlock, '偶行规则缺失——单一来源架构被拆');
  assert.ok(
    zebraBlock[0].includes('background: transparent;'),
    '偶行仍在铺底色（斑马回潮）——抽屉内两列表也会被切成色带',
  );
  // 扁平语言 v2（2026-11-17）：抽屉内表格也不再画行线——上一版是 td 上的
  // `inset 0 -1px 0 var(--qh-fill)` 刻度线（审计维度 1 点名），现改为零线 + 留白；
  // 抽屉里连斑马也不铺（两列数据被切成色带是最难看的形态）。
  assert.ok(
    cssSource.includes('box-shadow: none;'),
    '抽屉内表格仍在线/阴影上做行分隔（扁平语言 v2 要求行线归零）',
  );
  assert.ok(
    !cssSource.includes('var(--qh-row-stripe-bg)'),
    '抽屉表格又铺斑马——两列数据会被切成色带',
  );
  // hover 压回：必须有且晚于偶行声明（同特异性后序胜）
  const hoverAt = cssSource.indexOf('.ant-table-tbody > tr:hover > td');
  assert.ok(hoverAt > 0);
  assert.ok(cssSource.includes('background: var(--qh-row-hover-bg);'));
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
  // 微动效随迁（2026-11-20 W21 清存量）：width 是布局属性，布局属性过渡是抖动
  // 放大器（「禁 animate 布局属性」立法）——条形/占比段宽度改为即跳变，只保留
  // 出现时 180ms 淡入（opacity 合成属性）+reduced-motion 禁用（AA 纪律）。
  assert.doesNotMatch(cssSource, /transition:s*width/, '布局属性 width 不得进过渡列表（抖动放大器，W21 清存量）');
  assert.ok(cssSource.includes('@keyframes infra-fade-in'));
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
  // 类名动态拼接（四色族：基础=灰，ok/warn/err 修饰类——后续批其他页消费同族）
  assert.ok(src.includes('`infra-dot infra-dot-${tone}`'));
  // OK/NEUTRAL 不画（与 stateType 同口径：全绿一屏反而没有层级）
  assert.ok(src.includes("const tone = state ? STATE_DOT_TONE[state] : undefined;"));
  assert.ok(src.includes('if (!tone) {'));
  // CSS：通用状态圆点住共享切片 polish.css（266 架构裁决：跨页件不住单页切片），
  // 四色映射 ok=success / warn=warning / err=error / 基础=grey(tertiary)
  const polish = readFileSync(new URL('../src/styles/polish.css', import.meta.url), 'utf8');
  assert.ok(polish.includes(
    '.infra-dot { display: inline-block; width: 7px; height: 7px; border-radius: var(--infra-radius-circle); margin-right: 4px; vertical-align: middle; background: var(--qh-text-tertiary); }'));
  assert.ok(polish.includes('.infra-dot-ok { background: var(--qh-success); }'));
  assert.ok(polish.includes('.infra-dot-warn { background: var(--qh-warning); }'));
  assert.ok(polish.includes('.infra-dot-err { background: var(--qh-error); }'));
});
}
