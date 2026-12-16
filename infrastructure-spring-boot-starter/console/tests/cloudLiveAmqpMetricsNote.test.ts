import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { stripComments } from './helpers/sourceText.ts';
import test from 'node:test';

/**
 * AMQP 队列指标来源限制（2026-11-30 E 项）。
 *
 * 阿里云 AMQP ListQueues 只回元数据（实测 cn-shanghai 实例 amqp-cn-zvp2ct6pk004：
 * name/ownerId/attributes/vhostName/createTime/lastConsumeTime），**不回**消息数/消费者数；
 * 腾讯 TRABBIT DescribeRabbitMQQueues 才回 MessageHeapCount/ConsumersNumber。
 * 因此 AMQP 队列卡必须显式注明来源限制，且不得把缺失渲染成 0。
 */
const source = stripComments(
  readFileSync(new URL('../src/components/ResourceCloudLiveSection.tsx', import.meta.url), 'utf8'),
).replace(/\r\n/g, '\n');

test('AMQP 队列指标缺失时给出来源限制注记（不以 0 冒充）', () => {
  assert.match(source, /data-note="amqp-queue-metrics-limited"/, '缺来源限制注记锚点');
  assert.match(
    source,
    /queueRows\.every\(\(r\) => !r\.messages && !r\.consumers\)/,
    '注记条件必须是「全部行都缺两列指标」，不是只看旗标',
  );
  assert.match(source, /不以 0 冒充/, '注记必须写明不以 0 冒充');
});

test('接入云监控 queue-metrics 并在取到后合并（2026-11-30 E）', () => {
  assert.match(source, /operation: 'queue-metrics'/, '未调用云监控队列指标动作');
  assert.match(source, /metrics\[row\.name\]/, '未按队列名合并指标');
  assert.match(source, /messages: m\.messages != null \? String\(m\.messages\)/, '消息数未从指标合并');
  assert.match(source, /consumers: m\.consumers != null \? String\(m\.consumers\)/, '消费者数未从指标合并');
  assert.match(source, /CloudMonitor 指标本次未取到/, '取数失败必须如实说明');
  assert.match(source, /unwrapMetrics\(body\.result\)/, '必须解包 resource-detail 外层信封（result.result.metrics）');
});

test('队列列仍绑定来源字段（不得硬编码 0）', () => {
  // 2026-12-01 收编 ConsoleTable 后列值为声明式 render（缺省按行取值）：
  // 判据仍是「列绑定 row.messages / row.consumers」，且不得把缺失渲染成 0。
  assert.match(source, /sortValue: \(row\) => row\.messages/, '消息数列必须绑定来源字段');
  assert.match(source, /sortValue: \(row\) => row\.consumers/, '消费者列必须绑定来源字段');
  assert.doesNotMatch(source, /messages[\s\S]{0,120}render:\s*\(\)\s*=>\s*0/, '不得把缺失指标渲染成 0');
});
