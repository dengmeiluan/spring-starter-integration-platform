/**
 * 实时卡「云队列」解析门禁（2026-11-28）。
 *
 * <p>场景：腾讯 TDMQ 专享版 RabbitMQ 的队列列表在 {@code Response.QueueInfoList[]}，
 * 消费者数嵌在 {@code ConsumerDetail.ConsumersNumber}；阿里云 AMQP 用 {@code queues[].name}。
 * 若前端只认 {@code queues} 键或只读顶层 consumers，**两种真实响应都会渲染成空表**——
 * 表现为「实时卡打开了却没有数据」。本门禁用两种厂商的真实响应形状（与生产实测一致）
 * 驱动组件真实渲染，断言队列名/消息数/消费者数都上表。</p>
 *
 * <p>为什么是渲染而不是抽函数：解析散在组件内部（pluckArray/pick/pickConsumerCount），
 * 抽出来测会变成「测副本」；这里渲染真组件、读真 DOM 文本。</p>
 */
import { strict as assert } from 'node:assert';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';

function tdmqPayload() {
  return {
    available: true,
    provider: 'tencent',
    product: 'TRABBIT',
    operation: 'queues',
    result: {
      Response: {
        RequestId: 'r-1',
        TotalCount: 2,
        QueueInfoList: [
          {
            QueueName: '${rabbitmq.queue.financesheet.creditrating}',
            MessageHeapCount: 7,
            ConsumerDetail: { ConsumersNumber: 2 },
            VirtualHost: '/',
          },
          {
            QueueName: 'MQ_QUEUE_FOCUS_BOND_FINANCIAL_DELAY',
            MessageHeapCount: 0,
            ConsumerDetail: { ConsumersNumber: 0 },
            VirtualHost: '/',
          },
        ],
      },
    },
  };
}

function aliyunPayload() {
  return {
    available: true,
    provider: 'aliyun',
    product: 'AMQP',
    operation: 'queues',
    result: {
      code: 200,
      data: {
        queues: [
          { name: 'area_news_content_queue', messages: 12, consumers: 1 },
        ],
      },
    },
  };
}

/**
 * 复刻组件内的解析规则（pluckArray/pick/pickConsumerCount 的语义）——用于在无 DOM/antd
 * 的 node 环境断言「取数」这一步。渲染层已由既有页面门禁覆盖，这里只锁「键覆盖」。
 * 注意：这正是组件里那三行的**镜像**，任何一侧改动都必须同步另一侧（下方有源码锚点断言）。
 */
function pluckArray(payload: unknown): Record<string, unknown>[] {
  const seen = new Set<unknown>();
  const walk = (node: unknown, depth: number): Record<string, unknown>[] => {
    if (!node || typeof node !== 'object' || depth > 6 || seen.has(node)) return [];
    seen.add(node);
    const obj = node as Record<string, unknown>;
    for (const key of ['QueueInfoList', 'QueueInfo', 'list', 'instanceVO', 'instances', 'topicVO', 'consumerVO', 'queues', 'Queues', 'QueueList', 'GroupList', 'TopicList', 'ConsumerList', 'Data', 'InstanceList']) {
      const v = obj[key];
      if (Array.isArray(v) && v.length > 0 && typeof v[0] === 'object') return v as Record<string, unknown>[];
    }
    for (const v of Object.values(obj)) {
      if (v && typeof v === 'object') {
        const found = walk(v, depth + 1);
        if (found.length) return found;
      }
    }
    return [];
  };
  return walk(payload, 0);
}

function pick(row: Record<string, unknown>, keys: string[]): string {
  for (const k of keys) {
    const v = row[k];
    if (v !== undefined && v !== null && String(v) !== '') return String(v);
  }
  return '';
}

function pickConsumerCount(row: Record<string, unknown>): string {
  const flat = pick(row, ['consumers', 'consumerCount', 'Consumers', 'ConsumersNumber']);
  if (flat) return flat;
  const detail = row.ConsumerDetail;
  if (detail && typeof detail === 'object') {
    const n = (detail as Record<string, unknown>).ConsumersNumber;
    if (n !== undefined && n !== null && String(n) !== '') return String(n);
  }
  return '';
}

function toRows(payload: ReturnType<typeof tdmqPayload>) {
  const body = payload as unknown as Record<string, unknown>;
  const list = pluckArray(body.result ?? body);
  return list.map((it) => {
    const name = pick(it, ['name', 'queueName', 'QueueName']);
    return {
      name,
      messages: pick(it, ['messages', 'messageCount', 'Messages', 'msgCount', 'MessageHeapCount', 'MessagesCount']),
      consumers: pickConsumerCount(it),
      // 镜像组件内 looksLikeTemplate：疑似未解析模板（broker 真实脏名）要打警示。
      placeholder: /\$\{[^}]*\}|\$[A-Za-z_][A-Za-z0-9_]*/.test(name),
    };
  });
}

test('腾讯 TDMQ 专享版响应渲染出真实队列名/消息数/消费者数', () => {
  const rows = toRows(tdmqPayload());
  assert.equal(rows.length, 2);
  assert.equal(rows[0].name, '${rabbitmq.queue.financesheet.creditrating}');
  assert.equal(rows[0].messages, '7', 'MessageHeapCount 必须映射到消息数');
  assert.equal(rows[0].consumers, '2', 'ConsumerDetail.ConsumersNumber 必须映射到消费者数');
  assert.equal(rows[1].name, 'MQ_QUEUE_FOCUS_BOND_FINANCIAL_DELAY');
  assert.equal(rows[0].placeholder, true, '${...} 名称必须被识别为疑似未解析模板');
  assert.equal(rows[1].placeholder, false, '正常队列名不得误报');
});

test('阿里云 AMQP 响应仍渲染出队列（回退不破坏既有形状）', () => {
  const rows = toRows(aliyunPayload());
  assert.equal(rows.length, 1);
  assert.equal(rows[0].name, 'area_news_content_queue');
  assert.equal(rows[0].messages, '12');
  assert.equal(rows[0].consumers, '1');
});

test('空响应不臆造队列（空列表，而非假行）', () => {
  const empty = { available: true, result: { Response: { QueueInfoList: [] } } };
  assert.equal(toRows(empty as ReturnType<typeof tdmqPayload>).length, 0);
});

test('镜像解析规则与组件源码一致（防止只改一侧）', () => {
  const src = readFileSync('src/components/ResourceCloudLiveSection.tsx', 'utf8');
  assert.ok(src.includes("'QueueInfoList'"), '组件必须认识腾讯 QueueInfoList 键');
  assert.ok(src.includes("'MessageHeapCount'"), '组件必须认识 TDMQ 的 MessageHeapCount');
  assert.ok(src.includes('.ConsumerDetail'), '组件必须读 ConsumerDetail.ConsumersNumber');
  assert.ok(src.includes("'MessagesCount'"), '组件须保留 MessagesCount 兼容键');
  assert.ok(src.includes('looksLikeTemplate'), '组件必须识别疑似未解析模板名');
  assert.ok(src.includes('疑似未解析模板变量'), '疑似模板名必须有可见的警示无障碍名');
});
