import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { stripComments } from './helpers/sourceText.ts';
import { resourceLocatorImplementationSource } from './helpers/resourceLocatorSource.ts';
import {
  chunkHorizontalColumns,
  envBadgeText,
  envToneOf,
  isCopyWorthyEntry,
  isMachineValueLabel,
  localizeKvEnumValue,
  localizeKvLabel,
  normalizeDrawerEnvKey,
  normalizeKvDisplayValue,
  partitionPanelKvEntries,
  semanticTagOfKvValue,
  shouldRenderSparkline,
} from '../src/features/resource-locator/kvPresentation.ts';
import { mcpAccessImplementationSource } from './helpers/mcpAccessSource.ts';

/**
 * 2026-12-08 抽屉常驻环境/实例上下文 + 全局表格化 KV + 双表去重契约测试。
 *
 * 覆盖用户实拍痛点重构的 6 条不变量：
 * 1. 时间戳哨兵值（-1 / 0 / 空串）统一清洗为 '—'；
 * 2. 全 0 采样序列彻底抑制 Sparkline 渲染（消灭消费总堆积 0 旁空蓝线）；
 * 3. 智能复制白名单：纯计数/布尔/时长短值不可复制，标识/坐标/描述按需可复制；
 * 4. KeyValueList 全站升级为水平规格表（120px 弱底标签格 + 值格 + 暗色语义令牌 + 零硬编码色）；
 * 5. 抽屉顶栏真正 position: sticky; top: 0; z-index: 6 常驻可见 + 标题栏环境标签点击联动 + 生效实例标识；
 * 6. 消费组双表去重（cloudLiveHasGroups）+ 彻底清除「疑似登记环境写错」噪音条 + 单指标孤立卡片降噪。
 */

const readCode = (rel: string) => stripComments(
  readFileSync(new URL(`../src/${rel}`, import.meta.url), 'utf8'),
).replace(/\r\n/g, '\n');

const kvListSrc = readCode('components/KeyValueList.tsx');
const panelsSrc = readCode('components/ResourceDetailPanels.tsx');
const cloudLiveSrc = readCode('components/ResourceCloudLiveSection.tsx');
const locatorPageSrc = resourceLocatorImplementationSource();
const consoleTableSrc = readCode('components/table/ConsoleTable.tsx');
const tableCss = readCode('styles/console-table.css');
const drawerCss = readCode('styles/detail-drawer.css');

test('1. 哨兵值 -1 / 0 / 空值清洗：时间戳永不再直出 -1', () => {
  assert.equal(normalizeKvDisplayValue('最后更新时间', '-1'), '—');
  assert.equal(normalizeKvDisplayValue('最后更新时间', -1), '—');
  assert.equal(normalizeKvDisplayValue('最后更新时间', '0'), '—');
  assert.equal(normalizeKvDisplayValue('LastUpdateTime', '-1'), '—');
  assert.equal(normalizeKvDisplayValue('最后消费时间', '-1'), '—');
  assert.equal(normalizeKvDisplayValue('创建时间', ''), '—');
  assert.equal(normalizeKvDisplayValue('创建时间', null), '—');
  assert.equal(normalizeKvDisplayValue('最后更新时间', '1970-01-01 00:00:00'), '—');
  // 正常计数/时长/时间值保持原样
  assert.equal(normalizeKvDisplayValue('消费总堆积', '0'), '0');
  assert.equal(normalizeKvDisplayValue('队列数', '16'), '16');
  assert.equal(normalizeKvDisplayValue('消息保留时长', '72 小时'), '72 小时');
  assert.equal(normalizeKvDisplayValue('最后更新时间', '2026-12-08 10:00:00'), '2026-12-08 10:00:00');
  // 两处渲染器均消费 normalizeKvDisplayValue
  assert.match(panelsSrc, /normalizeKvDisplayValue/);
  assert.match(cloudLiveSrc, /normalizeKvDisplayValue/);
});

test('2. 全 0 sparkline 抑制：消费总堆积为 0 时绝不渲染水平蓝线', () => {
  assert.equal(shouldRenderSparkline([]), false);
  assert.equal(shouldRenderSparkline([0]), false);
  assert.equal(shouldRenderSparkline([0, 0]), false);
  assert.equal(shouldRenderSparkline([0, 0, 0, 0]), false);
  assert.equal(shouldRenderSparkline([5]), false);
  assert.equal(shouldRenderSparkline([0, 1]), true);
  assert.equal(shouldRenderSparkline([12, 8, 0]), true);
  assert.match(panelsSrc, /function TrendSparkline[\s\S]{0,160}if \(!shouldRenderSparkline\(values\)\) \{\s*return null;\s*\}/);
});

test('3. 智能复制白名单：禁止给纯计数/布尔/短时长挂复制钮，只给真实标识/坐标挂复制钮', () => {
  // 禁止复制的噪音值
  assert.equal(isCopyWorthyEntry('消费总堆积', '0'), false);
  assert.equal(isCopyWorthyEntry('队列数', '16'), false);
  assert.equal(isCopyWorthyEntry('关联消费组数', '17'), false);
  assert.equal(isCopyWorthyEntry('在线消费组数', '1'), false);
  assert.equal(isCopyWorthyEntry('消费开启', '否'), false);
  assert.equal(isCopyWorthyEntry('顺序消费', '是'), false);
  assert.equal(isCopyWorthyEntry('最后更新时间', '—'), false);
  assert.equal(isCopyWorthyEntry('消息类型', '顺序消息'), false);
  assert.equal(isCopyWorthyEntry('消息保留时长', '72 小时'), false);
  assert.equal(isCopyWorthyEntry('消费模式', '集群消费'), false);
  assert.equal(isCopyWorthyEntry('重试策略', '固定间隔重试'), false);
  // 真正有复制价值的标识/坐标/描述
  assert.equal(isCopyWorthyEntry('实例 ID', 'rmq-482gqe327'), true);
  assert.equal(isCopyWorthyEntry('Topic', 'broker_best_price_v2_cloud'), true);
  assert.equal(isCopyWorthyEntry('消费组', 'GID_price_consumer'), true);
  assert.equal(isCopyWorthyEntry('Endpoint', 'rmq-482gqe327.tdmq.ap-shanghai.tencenttdmq.com:8080'), true);
  assert.equal(isCopyWorthyEntry('接入点', '10.0.1.5:9876'), true);
  assert.equal(isCopyWorthyEntry('死信 Topic', '%DLQ%GID_price_consumer'), true);
  assert.equal(isCopyWorthyEntry('描述', '行情最优价广播 Topic'), true);
  // 语义标签与机器标识识别
  assert.deepEqual(semanticTagOfKvValue('消费开启', '是'), { text: '是', tone: 'success' });
  assert.deepEqual(semanticTagOfKvValue('消费开启', '否'), { text: '否', tone: 'warning' });
  assert.deepEqual(semanticTagOfKvValue('顺序消费', '否'), { text: '否', tone: 'neutral' });
  assert.deepEqual(semanticTagOfKvValue('消费模式', '集群消费'), { text: '集群消费', tone: 'neutral' });
  assert.equal(isMachineValueLabel('实例 ID'), true);
  assert.equal(isMachineValueLabel('Endpoint'), true);
  assert.equal(isMachineValueLabel('队列数'), false);
});

test('4. KPI 自动提炼与标准 ConsoleTable 属性表分工清晰', () => {
  const { kpiEntries, tableEntries } = partitionPanelKvEntries([
    { label: 'Topic', value: 'broker_best_price_v2_cloud' },
    { label: '实例 ID', value: 'rmq-482gqe327' },
    { label: '队列数', value: '16' },
    { label: '关联消费组数', value: '17' },
    { label: '消费总堆积', value: '0' },
    { label: '最后更新时间', value: '-1' },
  ]);
  assert.deepEqual(kpiEntries.map((e) => e.label), ['队列数', '关联消费组数', '消费总堆积']);
  assert.deepEqual(tableEntries.map((e) => [e.label, e.displayValue]), [
    ['Topic', 'broker_best_price_v2_cloud'],
    ['实例 ID', 'rmq-482gqe327'],
    ['最后更新时间', '—'],
  ]);
  // 仅命中 1 项 KPI 时不单独画孤立 KPI 格，全部归入属性表
  const single = partitionPanelKvEntries([
    { label: 'Topic', value: 't1' },
    { label: '队列数', value: '8' },
  ]);
  assert.equal(single.kpiEntries.length, 0);
  assert.equal(single.tableEntries.length, 2);
  // 英文属性名与枚举值自动中文化 + 均衡横向列带分组（8 项 → 4+4，7 项 → 4+3，6 项 → 3+3）
  assert.equal(localizeKvLabel('createTime'), '创建时间');
  assert.equal(localizeKvLabel('instanceId'), '实例 ID');
  assert.equal(localizeKvLabel('messageType'), '消息类型');
  assert.equal(localizeKvLabel('regionId'), '地域');
  assert.equal(localizeKvLabel('remark'), '备注');
  assert.equal(localizeKvLabel('status'), '状态');
  assert.equal(localizeKvLabel('updateTime'), '更新时间');
  assert.equal(localizeKvEnumValue('RUNNING'), '运行中');
  assert.equal(localizeKvEnumValue('FIFO'), '顺序消息');
  assert.deepEqual(chunkHorizontalColumns([1, 2, 3, 4, 5, 6, 7, 8], 4).map((b) => b.length), [4, 4]);
  assert.deepEqual(chunkHorizontalColumns([1, 2, 3, 4, 5, 6, 7], 4).map((b) => b.length), [4, 3]);
  assert.deepEqual(chunkHorizontalColumns([1, 2, 3, 4, 5, 6], 4).map((b) => b.length), [3, 3]);
  // KvTable 与 LiveInfoTable 全面采用横向列头 ConsoleTable（严禁回退竖向「属性项 | 当前值」）
  assert.match(panelsSrc, /chunkHorizontalColumns\(tableEntries/);
  assert.match(panelsSrc, /tableLayout="auto"/);
  assert.doesNotMatch(panelsSrc, /title: '属性项'/);
  assert.doesNotMatch(panelsSrc, /title: '当前值'/);
  assert.match(panelsSrc, /className="infra-panel-kpi-strip"/);
  assert.match(cloudLiveSrc, /chunkHorizontalColumns\(localizedRows/);
  assert.match(cloudLiveSrc, /tableLayout="auto"/);
  assert.doesNotMatch(cloudLiveSrc, /title: '属性项'/);
  assert.doesNotMatch(cloudLiveSrc, /title: '当前值'/);
  assert.doesNotMatch(cloudLiveSrc, /<KeyValueList/);
  // ConsoleTable 根治共享 storageKey 串表污染与 width:'auto' 120px 挤压
  assert.match(consoleTableSrc, /columns\.some\(\(column\) => effectiveWidths\[widthKeyOf\(column\.key\)\] !== undefined\)/);
  assert.match(consoleTableSrc, /Math\.max\(containerWidth, fixedTotal \+ autoCount \* 180\)/);
});

test('5. KeyValueList 全站升级为横向列头表格（role=table/columnheader/cell）+ 暗色语义令牌 + 悬停显影复制钮', () => {
  assert.match(kvListSrc, /className="infra-kv-table"\s+role="table"/);
  assert.match(kvListSrc, /role="columnheader" className="infra-kv-label"/);
  assert.match(kvListSrc, /role="cell" className=\{`infra-kv-item/);
  assert.doesNotMatch(kvListSrc, /<table[\s>]/, '严禁引入引擎外裸 <table> 标签');
  assert.match(kvListSrc, /className="infra-kv-copy"/);
  const kvIdx = tableCss.indexOf('.infra-kv-list {');
  assert.ok(kvIdx >= 0, 'console-table.css 缺 .infra-kv-list');
  const kvBlock = tableCss.slice(kvIdx, tableCss.indexOf('.infra-readout-band--compact'));
  assert.match(kvBlock, /\.infra-kv-table\s*\{[^}]*display:\s*grid;[^}]*width:\s*100%;/);
  assert.match(kvBlock, /\.infra-kv-label\s*\{[^}]*background:\s*var\(--infra-muted-bg\);/);
  assert.match(kvBlock, /\.infra-kv-value\s*\{[^}]*background:\s*var\(--infra-panel-bg\);/);
  assert.match(kvBlock, /\.infra-kv-item:hover \.infra-kv-value\s*\{\s*background:\s*var\(--infra-row-hover-bg\);/);
  assert.match(kvBlock, /\.infra-kv-item:hover \.infra-kv-copy,\s*\.infra-kv-item:focus-within \.infra-kv-copy\s*\{\s*opacity:\s*1;/);
  assert.doesNotMatch(kvBlock, /#[0-9a-fA-F]{3,8}\b/, 'KeyValueList 样式禁止硬编码 hex');
});

test('6. 抽屉常驻 sticky 环境上下文条 + 标题环境徽标点击联动 + 生效实例标识 + 工具栏 EnvTag', () => {
  // 环境色阶纯函数映射
  assert.equal(normalizeDrawerEnvKey('prd'), 'prod');
  assert.equal(envToneOf('prod'), 'prod');
  assert.equal(envToneOf('uat'), 'uat');
  assert.equal(envToneOf('qa'), 'qa');
  assert.equal(envToneOf('dev'), 'dev');
  assert.equal(envBadgeText('prod'), '生产 PROD');
  // 真正 position: sticky; top: -16px（与抽屉 body padding-top 16px 齐平防滚出缝隙）; z-index: 6 + 生产红色强调
  assert.match(drawerCss, /\.infra-drawer-sticky-ctx\s*\{[^}]*position:\s*sticky;[^}]*top:\s*-16px;[^}]*z-index:\s*6;/);
  assert.match(drawerCss, /\.infra-drawer-sticky-ctx\.is-env-prod\s*\{[^}]*border-left-color:\s*var\(--infra-error\);/);
  assert.match(drawerCss, /\.infra-drawer-env-pill\.is-prod\.is-active,\s*\.infra-drawer-env-pill\.is-env-prod\.is-active\s*\{[^}]*color:\s*var\(--infra-error\);/);
  assert.match(drawerCss, /\.infra-drawer-env-pill\.is-env-uat\.is-active\s*\{[^}]*color:\s*var\(--infra-warning\);/);
  assert.match(drawerCss, /\.infra-drawer-env-pill\.is-env-qa\.is-active\s*\{[^}]*color:\s*var\(--infra-primary\);/);
  // 单环境不再隐藏上下文条 + 标题栏环境标签可点击切换 + 当前元信息生效实例显示 + 实例切换联动
  assert.match(locatorPageSrc, /showStickyCtx = drawerNavStack\.length > 0 \|\| drawerEnvOptions\.length > 0 \|\| Boolean\(sourceEnvironment\)/);
  assert.match(locatorPageSrc, /infra-resource-env-tag--clickable/);
  assert.match(locatorPageSrc, /onClick=\{\(\) => selectDrawerEnvironment\(isActiveEnv \? null : env\)\}/);
  assert.match(locatorPageSrc, /data-testid="drawer-active-scope"/);
  assert.match(locatorPageSrc, /当前元信息：/);
  assert.match(locatorPageSrc, /className="infra-drawer-instance-ribbon"/);
  assert.match(locatorPageSrc, /selectedLocation=\{selectedCloudLocation\}/);
  assert.match(locatorPageSrc, /onSelectLocation=\{selectDrawerInstance\}/);
  assert.match(locatorPageSrc, /onContextChange=\{setCloudLiveContext\}/);
  // ResourceDetailPanels 工具栏透出 EnvTag
  assert.match(panelsSrc, /\{resolvedEnv \? <EnvTag environment=\{resolvedEnv\} \/> : null\}/);
});

test('7. 消费组双表去重 + 无「疑似登记环境写错」噪音条 + 单指标孤立卡片降噪为标题旁计数徽标', () => {
  // ResourceDetailPanels 消费 cloudLiveHasGroups 抑制重复静态 groups 子表
  assert.match(panelsSrc, /cloudLiveHasGroups\?: boolean/);
  assert.match(panelsSrc, /cloudLiveReady\s*&&\s*cloudLiveHasGroups\s*&&\s*section\.type === 'CHILD_TABLE'\s*&&\s*section\.key === 'groups'/);
  assert.match(locatorPageSrc, /cloudLiveHasGroups=\{cloudLiveHasGroups\}/);
  assert.match(locatorPageSrc, /onLiveGroupsReady=\{setCloudLiveHasGroups\}/);
  // 彻底清除「疑似登记环境写错」噪音条
  assert.doesNotMatch(cloudLiveSrc, /疑似登记环境写错/);
  assert.doesNotMatch(cloudLiveSrc, /location-env-name-mismatch/);
  // 单 KPI 格改为标题旁紧凑计数徽标（≥2 项才渲染横向 KPI 条）
  assert.match(cloudLiveSrc, /const showKpiStrip = kpiItems\.length >= 2;/);
  assert.match(cloudLiveSrc, /const singleKpiBadge = kpiItems\.length === 1 \? kpiItems\[0\] : null;/);
  assert.match(cloudLiveSrc, /className="infra-cloud-head-count"/);
});

test('8. 全站彻底清零左侧 K-V 布局（detail-drawer / sources / mcp / polish 零旧式左键右值栅格）', () => {
  const stripCssComments = (css: string) => css.replace(/\/\*[\s\S]*?\*\//g, '');
  const sourcesCss = stripCssComments(readFileSync(new URL('../src/styles/sources.css', import.meta.url), 'utf8'));
  const mcpCss = stripCssComments(readFileSync(new URL('../src/styles/mcp-tools.css', import.meta.url), 'utf8'));
  const polishCss = stripCssComments(readFileSync(new URL('../src/styles/polish.css', import.meta.url), 'utf8'));
  const sourcesPageSrc = readFileSync(new URL('../src/pages/SourcesPage.tsx', import.meta.url), 'utf8');
  const mcpPageSrc = mcpAccessImplementationSource();
  assert.doesNotMatch(stripCssComments(drawerCss), /grid-template-columns:\s*(?:88|120|160)px\s+minmax\(0,\s*1fr\)/);
  assert.doesNotMatch(sourcesCss, /\.sources-rule-kv|\.sources-conventions\s+li/);
  assert.doesNotMatch(mcpCss, /\.mcp-detail-line|\.mcp-detail-label/);
  assert.doesNotMatch(polishCss, /\.infrastructure-detail-list:not\(/);
  assert.doesNotMatch(mcpPageSrc, /className="mcp-detail-line"|className="mcp-detail-label"/);
  assert.match(sourcesPageSrc, /ariaLabel="接入约定"/);
  assert.match(locatorPageSrc, /ariaLabel="资源概览"/);
  assert.match(locatorPageSrc, /ariaLabel="承载连接坐标"/);
});
