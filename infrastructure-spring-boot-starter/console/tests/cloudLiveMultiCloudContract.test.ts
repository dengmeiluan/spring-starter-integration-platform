import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { stripComments } from './helpers/sourceText.ts';
import test from 'node:test';

/**
 * 同环境多云位置（2026-11-30 用户实报 prod/qa 混用）。
 *
 * 一个消费组/主题可能在同环境挂多个云位置（如 prod 同时有腾讯云与阿里云实例）。
 * 旧实现取第一条并跨环境回退：qa 请求会拿到 prod 的腾讯坐标，等于把另一套数据
 * 当本环境实时面。现后端返回 CLOUD_LOCATION_AMBIGUOUS + locationCandidates，
 * 前端必须显式提供 provider 选择，并用所选云重取。
 */
const source = stripComments(
  readFileSync(new URL('../src/components/ResourceCloudLiveSection.tsx', import.meta.url), 'utf8'),
).replace(/\r\n/g, '\n');

test('多云同环境必须渲染 provider 选择器且不默认猜云', () => {
  assert.match(source, /CLOUD_LOCATION_AMBIGUOUS/, '未识别后端的多云歧义码');
  assert.match(source, /environment: chosenLocation\?\.environment \|\| environment/, '未把所选环境透传到实时请求');
  assert.match(source, /locationOptions\.length > 1/, '未按去重后的云位置选项显示选择器');
  assert.match(source, /data-note="cloud-location-select"/, '云位置选择器缺稳定锚点');
  assert.match(source, /候选按「真实环境 \+ 厂商 \+ 实例」去重|const key = `\$\{trueEnv\}/, '未按真实环境+厂商+实例去重候选');
  assert.match(source, /setChosenLocation\(\{/, '选择云位置后未写入环境+厂商');
  assert.match(source, /if \(!chosenLocation\) return;[\s\S]{0,80}void loadGroups\(\);/, '切换云位置后未在状态提交后重取');
});

test('provider 必须透传到实时请求与队列指标请求', () => {
  assert.match(source, /provider: chosenLocation\.providerType/, '实时请求未带 provider 覆盖');
  assert.match(source, /operation: 'queue-metrics',[\s\S]{0,160}chosenLocation\.providerType/, '队列指标请求未带 provider 覆盖');
});

test('腾讯消费组必须聚合订阅 Topic，并保留原始返回入口（不丢字段）', () => {
  assert.match(source, /operation: 'consumer-client-topics'/, 'TROCKET 组未拉取订阅 Topic 聚合');
  /* 2026-12-02 折叠块单源：裸 details 收进 FoldSection，data-note 走组件 dataNote 属性。 */
  assert.match(source, /dataNote="cloud-raw-result"/, '缺「原始返回」折叠区（未映射字段不能消失）');
  assert.match(source, /title: '堆积量', key: 'ConsumerLag'/, '组订阅 Topic 表缺堆积量列');
});

test('消费组必须展示消费者实例（IP）并在不可得时如实说明', () => {
  assert.match(source, /消费者实例（IP）/, '缺消费者实例表');
  assert.match(source, /operation: membersOp/, '未调用消费者实例接口');
  assert.match(source, /'consumer-connections'/, '未接入 consumer-connections');
  assert.match(source, /product === 'ONS'\) \? 'consumer-connections'/, 'ONS 必须接入 OnsConsumerGetConnection（2026-11-30 实报：不是没有接口）');
  assert.match(source, /data-note="consumer-members-unavailable"/, '接口无明细时缺诚实说明锚点');
  assert.match(source, /ClientAddr/, '成员表缺客户端地址列');
});

test('云上无承载时回落自建 RocketMQ 在线客户端（不把配置声明组当「没实例」）', () => {
  assert.match(source, /body\.code === 'CLOUD_TOPIC_LOCATE_FAILED'[\s\S]{0,300}loadSelfHostedGroup/,
    '云定位失败时未回落自建集群');
  assert.match(source, /getInfrastructureResourcePanels/, '回落未走既有 detail-panels 只读链');
  assert.match(source, /sectionOf\('connections'\)/, '未取「在线消费实例」段');
  assert.match(source, /self-hosted-admin/, '成员来源未如实标注');
});

test('Topic 侧同样回落自建 RocketMQ（云上无承载不等于没元信息）', () => {
  assert.match(source, /body\.code === 'CLOUD_TOPIC_LOCATE_FAILED'[\s\S]{0,200}loadSelfHostedTopic/,
    'Topic 定位失败时未回落自建集群');
  assert.match(source, /sectionOf\('topic'\)/, '未取 Topic 元信息段');
  assert.match(source, /sectionOf\('groups'\)/, '未取关联消费组段');
});

test('回落 hook 必须先声明后引用（TDZ 回归）', () => {
  const at = (needle: string) => source.indexOf(needle);
  assert.ok(at('const loadSelfHostedGroup') >= 0 && at('const loadSelfHostedGroup') < at('const loadGroups = useCallback'),
    'loadSelfHostedGroup 必须在 loadGroups 之前声明');
  assert.ok(at('const loadSelfHostedTopic') >= 0 && at('const loadSelfHostedTopic') < at('const loadTopicDetail'),
    'loadSelfHostedTopic 必须在 loadTopicDetail 之前声明（否则切元信息页签 TDZ 崩溃）');
});

test('TOPIC 默认视图不先报错：定位失败自动切 Topic 详情并回落', () => {
  assert.match(source, /!isGroup && body\.code === 'CLOUD_TOPIC_LOCATE_FAILED'/,
    'TOPIC 默认消费组视图未接回落');
  const block = source.slice(source.indexOf("!isGroup && body.code === 'CLOUD_TOPIC_LOCATE_FAILED'"));
  assert.match(block.slice(0, 700), /setView\('topic'\)/, '回落时未自动切到 Topic 详情');
  assert.match(block.slice(0, 900), /loadSelfHostedTopic\(\)/, '未复用自建集群 Topic 回落');
});

test('多云候选用紧凑下拉且未选时不展示旧数据（2026-12-01 截图实报）', () => {
  assert.match(source, /<Select[\s\S]{0,200}data-note="cloud-location-select"/, '云位置未用紧凑下拉');
  assert.doesNotMatch(source, /<Segmented[\s\S]{0,400}locationOptions/, '云位置仍用 Segmented（长标签会挤成文本带）');
  const ambiguous = source.slice(source.indexOf("body.code === 'CLOUD_LOCATION_AMBIGUOUS'"));
  assert.match(ambiguous.slice(0, 600), /setDetail\(null\)/, '歧义时未清空旧详情');
  assert.match(ambiguous.slice(0, 600), /setLastAt\(null\)/, '歧义时仍显示上一资源的最近刷新');
  assert.match(source, /data-note="cloud-live-not-loaded"/, '未取数时缺「尚未取数」说明');
});

test('Topic 点组（位点）也必须拉消费者实例（2026-12-01 用户实报）', () => {
  assert.match(source, /const enrichGroupView = useCallback\(/, '缺位点+成员合并函数');
  const detail = source.slice(source.indexOf('const loadGroupDetail'));
  assert.match(detail.slice(0, 500), /enrichGroupView\(body\)/, 'Topic 点组后未拉消费者实例');
});

test('消费者实例列统一（Topic 点组不再丢客户端地址）且空态说明覆盖点组', () => {
  assert.match(source, /<LiveChildTable[\s\S]{0,200}title="消费者实例（IP）"[\s\S]{0,300}'ClientAddr'/, '成员列缺 ClientAddr');
  assert.match(source, /\(isGroup \|\| detailName\) && liveView\.membersNote/, '空态说明只对 CONSUMER_GROUP 显示');
});

test('环境标签与实例名不符时必须警示（uat2-rmq-5-tx 被登记 prod 的实报）', () => {
  assert.match(source, /envNameMismatch/, '缺环境/实例名一致性判据');
  assert.match(source, /data-note="location-env-name-mismatch"/, '缺警示锚点');
  assert.match(source, /实例名判定/, '警示必须用实例名推断环境');
  assert.match(source, /请核对来源配置/, '警示必须给出下一步');
  // 2026-12-01 用户实报「这个好奇怪啊」：三个候选逐条平铺重复同一矛盾 + 直接印
  // environment+provider / locationCandidates 这类内部字段名，读者读不出结论。
  // 改为一句结论 + 总数 + 悬停完整名单；断言不得回到平铺 join('；') 与字段名泄漏。
  assert.match(source, /mismatched\.length > 1 \? `（共 \$\{mismatched\.length\} 个位置如此）`/, '多候选应折叠为总数');
  assert.match(source, /title=\{detail\}/, '完整名单应在悬停里');
  assert.doesNotMatch(source, /environment\+provider/, '警示文案不得泄漏内部参数名');
});

test('消费组用 topicLag 展示订阅 Topic（阿里云 RocketMQ5 接口自带按 Topic 堆积）', () => {
  assert.match(source, /isGroup \? '订阅 Topic（按 Topic 堆积）' : 'Topic 堆积'/, '组视图未把 topicLag 标为订阅 Topic');
  assert.match(source, /isGroup \? 'groupTopics' : 'topicLag'/, '组视图未使用独立列记忆命名空间');
});
