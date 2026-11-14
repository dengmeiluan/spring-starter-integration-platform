import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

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
