/**
 * 资源抽屉「实时」卡（2026-11-27）。
 *
 * 场景：TOPIC / 消费组已入库资源 → 打开抽屉即可看到厂商 OpenAPI 的实时位点与在线状态
 * （RocketMQ 4.0/5.0、RabbitMQ、Kafka，阿里云/腾讯云自动判别）。与 MCP `infra_resources.cloud-detail`
 * 同一条服务链；无云坐标时结构化提示，不伪造空表。
 */
import React, { useCallback, useEffect, useRef, useState } from 'react';
import { Alert, Button, Descriptions, Segmented, Skeleton, Space, Table, Tag, Tooltip } from 'antd';
import { ReloadOutlined } from '@ant-design/icons';
import { fetchResourceCloudDetail, type ResourceCloudDetailParams } from '../api/infrastructure';
import EmptyState from './EmptyState';

interface ResourceCloudLiveSectionProps {
  resourceKey: string;
  resourceType?: string;
  environment?: string;
  active?: boolean;
}

interface LiveRow {
  key: string;
  name: string;
}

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

/** TDMQ 把消费者数嵌在 ConsumerDetail.ConsumersNumber；顶层没有再取。 */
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

function flatten(node: unknown, prefix = '', out: { k: string; v: string }[] = [], depth = 0) {
  if (node === null || node === undefined) return out;
  if (typeof node !== 'object') {
    out.push({ k: prefix || 'value', v: String(node) });
    return out;
  }
  if (depth > 2 || out.length > 40) {
    out.push({ k: prefix, v: JSON.stringify(node).slice(0, 200) });
    return out;
  }
  for (const [k, v] of Object.entries(node as Record<string, unknown>)) {
    flatten(v, prefix ? `${prefix}.${k}` : k, out, depth + 1);
    if (out.length > 40) break;
  }
  return out;
}

/**
 * 2026-11-28：QUEUE（RabbitMQ 队列）加入支持面。此前只认 TOPIC/CONSUMER_GROUP，
 * 后端已修好 QUEUE→queues 的默认动作与承载实例换算，但前端 `SUPPORTED` 把它挡在
 * 门外——表现为「RabbitMQ 资源打开抽屉没有实时卡」。
 */
const SUPPORTED = new Set(['TOPIC', 'CONSUMER_GROUP', 'QUEUE']);

interface QueueRow {
  key: string;
  name: string;
  messages: string;
  consumers: string;
}

const ResourceCloudLiveSection: React.FC<ResourceCloudLiveSectionProps> = ({
  resourceKey, resourceType, environment, active = true,
}) => {
  const supported = resourceType ? SUPPORTED.has(resourceType) : false;
  const isGroup = resourceType === 'CONSUMER_GROUP';
  const isQueue = resourceType === 'QUEUE';
  const [view, setView] = useState<'groups' | 'topic'>(isGroup ? 'groups' : 'groups');
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [hint, setHint] = useState<string | null>(null);
  const [resolvedBy, setResolvedBy] = useState<string | null>(null);
  const [rows, setRows] = useState<LiveRow[]>([]);
  const [queueRows, setQueueRows] = useState<QueueRow[]>([]);
  const [detail, setDetail] = useState<Record<string, unknown> | null>(null);
  const [detailName, setDetailName] = useState<string | null>(null);
  const [detailLoading, setDetailLoading] = useState(false);
  const [lastAt, setLastAt] = useState<string | null>(null);
  const requestSeq = useRef(0);

  const run = useCallback(async (params: ResourceCloudDetailParams) => {
    const seq = ++requestSeq.current;
    setLoading(true);
    setError(null);
    setHint(null);
    try {
      const payload = await fetchResourceCloudDetail(resourceKey, { environment, ...params });
      if (seq !== requestSeq.current) return null;
      const body = payload as Record<string, unknown>;
      if (body.available === false) {
        setHint(String(body.hint || body.code || '暂无云坐标'));
        setRows([]);
        return null;
      }
      if (body.code) {
        setError(`${String(body.code)}${body.hint ? '：' + String(body.hint) : ''}`);
      }
      if (body.provider) {
        setResolvedBy(`${String(body.provider)} / ${String(body.product || '')}`);
      }
      setLastAt(new Date().toLocaleTimeString());
      return body;
    } catch (e) {
      if (seq === requestSeq.current) {
        setError(e instanceof Error ? e.message : '实时数据加载失败');
      }
      return null;
    } finally {
      if (seq === requestSeq.current) setLoading(false);
    }
  }, [environment, resourceKey]);

  const loadGroups = useCallback(async () => {
    setDetail(null);
    setDetailName(null);
    if (isQueue) {
      const body = await run({ operation: 'queues' });
      if (!body) return;
      const list = pluckArray(body.result ?? body);
      setQueueRows(list.map((it, i) => ({
        key: pick(it, ['name', 'queueName', 'QueueName']) || `queue-${i}`,
        name: pick(it, ['name', 'queueName', 'QueueName']) || '(未命名)',
        messages: pick(it, ['messages', 'messageCount', 'Messages', 'msgCount', 'MessageHeapCount', 'MessagesCount']),
        consumers: pickConsumerCount(it),
      })).filter((r) => r.name !== '(未命名)'));
      return;
    }
    const body = await run({ operation: isGroup ? 'consumer-lag' : 'consumer-groups' });
    if (!body) return;
    if (isGroup) {
      setDetail(body);
      setDetailName(String(body.groupId || body.topic || '') || null);
      return;
    }
    const list = pluckArray(body.result ?? body);
    setRows(list.map((it, i) => ({
      key: pick(it, ['consumerGroupId', 'groupId', 'ConsumerGroup', 'GroupId', 'consumerId']) || `group-${i}`,
      name: pick(it, ['consumerGroupId', 'groupId', 'ConsumerGroup', 'GroupId', 'consumerId']) || '(未命名)',
    })).filter((r) => r.name !== '(未命名)'));
  }, [isGroup, isQueue, run]);

  const loadTopicDetail = useCallback(async () => {
    setDetailLoading(true);
    try {
      const body = await run({ operation: 'topic-detail' });
      if (body) setDetail(body);
    } finally {
      setDetailLoading(false);
    }
  }, [run]);

  const loadGroupDetail = useCallback(async (group: string) => {
    setDetailLoading(true);
    setDetailName(group);
    try {
      const body = await run({ operation: 'consumer-lag', groupId: group });
      if (body) setDetail(body);
    } finally {
      setDetailLoading(false);
    }
  }, [run]);

  useEffect(() => {
    if (!supported || !active) return;
    void loadGroups();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [resourceKey, supported, active]);

  useEffect(() => {
    if (!supported || !active || view !== 'topic' || detail) return;
    void loadTopicDetail();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [view]);

  if (!supported) return null;

  const detailRows = detail ? flatten((detail as Record<string, unknown>).result ?? detail) : [];

  return (
    <div className="infra-card" data-panel="cloud-live" style={{ marginTop: 12 }}>
      <div className="infra-card-head">
        <Space size={8} wrap>
          <span className="infra-card-title">实时（云 OpenAPI）</span>
          {resolvedBy ? <Tag>{resolvedBy}</Tag> : null}
          <span className="infra-muted">{lastAt ? `最近刷新 ${lastAt}` : '正在解析云坐标…'}</span>
        </Space>
        <Space size={8}>
          {!isGroup && !isQueue ? (
            <Segmented
              size="small"
              value={view}
              onChange={(v) => setView(v as 'groups' | 'topic')}
              options={[{ value: 'groups', label: '消费组' }, { value: 'topic', label: 'Topic 详情' }]}
            />
          ) : null}
          <Tooltip title="重新拉取实时数据（只读）">
            <Button
              size="small"
              icon={<ReloadOutlined />}
              loading={loading}
              onClick={() => { setDetail(null); void loadGroups(); }}
            >
              {loading ? '刷新中…' : '刷新'}
            </Button>
          </Tooltip>
        </Space>
      </div>

      {hint ? <Alert type="info" showIcon message={hint} /> : null}
      {error ? <Alert type="error" showIcon message={error} /> : null}

      {isQueue ? (
        loading && queueRows.length === 0 ? <Skeleton active paragraph={{ rows: 3 }} /> : (
          <Table
            size="small"
            rowKey="key"
            pagination={false}
            dataSource={queueRows}
            scroll={{ y: 220 }}
            columns={[
              { title: '队列', dataIndex: 'name', key: 'name', ellipsis: true },
              { title: '消息数', dataIndex: 'messages', key: 'messages', width: 96, align: 'right' as const },
              { title: '消费者', dataIndex: 'consumers', key: 'consumers', width: 88, align: 'right' as const },
            ]}
            locale={{ emptyText: <EmptyState compact hint="该实例未返回队列（不是加载失败）">暂无队列</EmptyState> }}
          />
        )
      ) : null}

      {!isGroup && !isQueue && view === 'groups' ? (
        loading && rows.length === 0 ? <Skeleton active paragraph={{ rows: 3 }} /> : (
          <Table
            size="small"
            rowKey="key"
            pagination={false}
            dataSource={rows}
            scroll={{ y: 220 }}
            columns={[
              { title: '消费组', dataIndex: 'name', key: 'name', ellipsis: true },
              {
                title: '', key: 'action', width: 72, align: 'right' as const,
                render: (_: unknown, row: LiveRow) => (
                  <Button type="link" size="small" onClick={() => void loadGroupDetail(row.name)}>位点</Button>
                ),
              },
            ]}
            locale={{ emptyText: <EmptyState compact hint="该实例未返回消费组（不是加载失败）">暂无消费组</EmptyState> }}
          />
        )
      ) : null}

      {detailLoading ? <Skeleton active paragraph={{ rows: 4 }} /> : null}
      {!detailLoading && detailRows.length > 0 ? (
        <Descriptions
          bordered
          size="small"
          column={2}
          title={detailName ? `详情 · ${detailName}` : undefined}
          items={detailRows.slice(0, 32).map((kv, i) => ({ key: i, label: kv.k, children: kv.v }))}
        />
      ) : null}
      {!detailLoading && !error && detail && detailRows.length === 0 ? (
        <EmptyState compact hint="云侧返回了空结构（不是加载失败）">暂无位点数据</EmptyState>
      ) : null}
    </div>
  );
};

export { ResourceCloudLiveSection };
export default ResourceCloudLiveSection;
