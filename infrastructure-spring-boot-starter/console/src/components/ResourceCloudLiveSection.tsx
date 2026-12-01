/**
 * 资源抽屉「实时」卡（2026-11-27）。
 *
 * 场景：TOPIC / 消费组已入库资源 → 打开抽屉即可看到厂商 OpenAPI 的实时位点与在线状态
 * （RocketMQ 4.0/5.0、RabbitMQ、Kafka，阿里云/腾讯云自动判别）。与 MCP `infra_resources.cloud-detail`
 * 同一条服务链；无云坐标时结构化提示，不伪造空表。
 */
import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Alert, Button, Descriptions, Segmented, Select, Skeleton, Space, Table, Tag, Tooltip } from 'antd';
import { ReloadOutlined, WarningOutlined } from '@ant-design/icons';
import { fetchResourceCloudDetail, getInfrastructureResourcePanels, type ResourceCloudDetailParams } from '../api/infrastructure';
import EmptyState from './EmptyState';
import { ConsolePager } from './console/tableKit';
import { useColumnWidths } from '../hooks/useColumnWidths';
import { createHeaderResizeCell } from './table/HeaderResizeCell';
import { beginTableColumnResize } from '../utils/tableColumnResize';
import { yieldedRowWidths } from '../utils/panelColumnYield';
import { PANEL_COL_MAX_WIDTH, PANEL_COL_MIN_WIDTH } from '../features/resource-locator/panelTableView.ts';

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

/** 中文标签 + 枚举/时间/单位翻译（与服务端 CloudFieldFormatter 同口径的展示层兜底）。 */
const FIELD_LABELS: Record<string, string> = {
  ConsumerGroup: '消费组', ConsumerGroupName: '消费组', GroupName: '消费组',
  IsOnline: '在线', ConsumeType: '消费方式', ConsumeModel: '消费模式', MessageModel: '消费模式',
  SubString: '订阅规则', ExpressionType: '过滤类型', ConsumerLag: '堆积量',
  MaxRetryTimes: '最大重试次数', ConsumeMessageOrderly: '顺序消费', ConsumerNum: '在线消费者数',
  Tps: 'TPS', ConsumeEnable: '消费开启', DeadLetterTargetTopic: '死信 Topic',
  CreatedTime: '创建时间', CreateTime: '创建时间', Remark: '描述',
  Topic: 'Topic', TopicName: 'Topic', TopicType: '消息类型', QueueNum: '队列数',
  PartitionNum: '分区数', ReplicaNum: '副本数', MsgTTL: '消息保留时长',
  SubscriptionCount: '订阅 Group 数', Status: '状态', TopicId: 'Topic ID',
  Partition: '分区', Offset: '提交位点', QueueType: '队列类型',
  MessageHeapCount: '堆积消息数', MessageRateIn: '入队速率', MessageRateOut: '出队速率',
  Durable: '持久化', AutoDelete: '自动删除', Exclusive: '独占', Policy: '策略',
  VirtualHost: 'VHost', RequestId: '',
  state: '消费组状态', protocol: '分配策略', memberCount: '在线客户端数',
  TotalTopic: '订阅 Topic 数', TotalPartition: '分区总数',
  State: '消费组状态', TotalLag: '总堆积量', LastConsumeTimestamp: '最后消费时间',
  TotalReadyCount: '待消费总量', TotalInflightCount: '在途消息总量',
  ReadyCount: '待消费', InflightCount: '在途', DeliveryDuration: '投递耗时（ms）',
  PartitionCount: '分区数', BrokerOffset: '最新位点', ConsumerOffset: '提交位点',
  MinOffset: '最小位点', MaxOffset: '最大位点', MessageCount: '消息数',
  ClientId: 'Client ID', ClientIp: '客户端地址', MemberId: 'Member ID',
  MaxSendTps: '最大发送 TPS', MaxReceiveTps: '最大接收 TPS',
  LiteTopicExpiration: 'Lite Topic 过期', DeliveryOrderType: '投递顺序',
  FixedIntervalRetryTime: '重试间隔（分）', RetryPolicy: '重试策略', RetryInterval: '重试间隔（秒）',
  LastUpdateTime: '最后更新时间', InstanceId: '实例 ID', RegionId: '地域', Note: '备注',
};

const ENUM_TEXT: Record<string, string> = {
  FIFO: '顺序消息', NORMAL: '普通消息', DELAY: '延时消息', TRANSACTION: '事务消息',
  PUSH: '推送（PUSH）', PULL: '拉取（PULL）',
  CLUSTERING: '集群消费', BROADCASTING: '广播消费',
  Stable: '稳定（Stable）', Dead: '无成员（Dead）',
  STABLE: '稳定（Stable）', DEAD: '无成员（Dead）', EMPTY: '空闲（Empty）',
  PREPARING_REBALANCE: '重平衡中（Preparing）', RUNNING: '运行中',
  Orderly: '顺序（Orderly）', Concurrent: '并发（Concurrent）',
  FixedRetryPolicy: '固定间隔重试',
  Empty: '空闲（Empty）', PreparingRebalance: '重平衡中（Preparing）',
  range: '按范围（range）', roundrobin: '轮询（roundrobin）',
  cooperative_sticky: '协作粘性（cooperative-sticky）',
  true: '是', false: '否',
};

function fieldLabel(key: string): string {
  return FIELD_LABELS[key] ?? key;
}

function fieldValue(key: string, raw: unknown): string {
  if (raw === null || raw === undefined) return '';
  const text = String(raw);
  if (ENUM_TEXT[text]) return ENUM_TEXT[text];
  if ((key.endsWith('Time') || key.endsWith('Timestamp') || key === 'CreatedTime')
    && /^[0-9]{12,}$/.test(text)) {
    const n = Number(text);
    return n > 0 ? new Date(n).toLocaleString() : '—';
  }
  if (key === 'MsgTTL' && /^[0-9]+$/.test(text)) return `${text} 小时`;
  return text;
}

type ViewMap = Record<string, unknown>;

function asView(body: Record<string, unknown> | null): ViewMap | null {
  if (!body || typeof body.view !== 'object' || body.view === null) return null;
  return body.view as ViewMap;
}

function objectRows(value: unknown): ViewMap[] {
  return Array.isArray(value) ? (value.filter((r) => r && typeof r === 'object') as ViewMap[]) : [];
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

/** 子表分页（复用 ConsolePager；一抽屉两表共用一个页码，切表时重置）。 */
const CHILD_PAGE_SIZE = 10;

/** 云侧队列名含未解析模板变量（${...} / $VAR）：真实存在于 broker 的脏名，警示而非隐藏。 */
const TEMPLATE_NAME = /\$\{[^}]*\}|\$[A-Za-z_][A-Za-z0-9_]*/;

function looksLikeTemplate(name: string): boolean {
  return TEMPLATE_NAME.test(name);
}

interface QueueRow {
  key: string;
  name: string;
  messages: string;
  consumers: string;
  placeholder?: boolean;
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
  const [childPage, setChildPage] = useState(1);
  /** AMQP 队列指标（CloudMonitor）取数状态：idle/loading/ok/miss（2026-11-30 E 项）。 */
  const [queueMetricState, setQueueMetricState] = useState<'idle' | 'loading' | 'ok' | 'miss'>('idle');
  /** 同环境多云位置（2026-11-30 用户实报 prod/qa 混用）：不做默认猜测，交给用户选 provider。 */
  const [locationCandidates, setLocationCandidates] = useState<Array<Record<string, unknown>>>([]);
  /** 选中的云位置（环境+厂商）：抽屉未选环境时也能精确取数，不再默认取第一条。 */
  const [chosenLocation, setChosenLocation] = useState<{ environment?: string; providerType?: string } | undefined>(undefined);
  useEffect(() => {
    setChosenLocation(undefined);
    setLocationCandidates([]);
  }, [resourceKey, environment]);

  /* 2026-11-30 用户实报「表格无法拖动」（表头拖拽变成选字）：实时卡三族表（队列/消费组/
     子表）从未接列宽拖拽——无手柄、无 data-resizable。统一收编与扫描状态子表同一套
     （DOM 实测右侧让位；列必须有显式宽，否则 rc-table 不渲染 colgroup，拖拽空转）。 */
  const LIVE_COL_WIDTHS_KEY = 'infra.cloudLive.colWidths.v1';
  const {
    colWidths: liveColWidths,
    resetColumnWidth: resetLiveColWidth,
    setColumnWidths: setLiveColWidths,
  } = useColumnWidths(LIVE_COL_WIDTHS_KEY);
  const liveWidthOf = (key: string, fallback: number) => liveColWidths[key] ?? fallback;
  const liveResizeProps = (key: string) => ({
    'data-resizable': key,
  } as unknown as React.TdHTMLAttributes<HTMLTableCellElement>);
  const liveResizeCell = useMemo(() => createHeaderResizeCell({
    min: PANEL_COL_MIN_WIDTH,
    max: PANEL_COL_MAX_WIDTH,
    widthOf: (key) => liveColWidths[key] ?? 120,
    onDragStart: (key, event) => beginTableColumnResize({
      event,
      key,
      baseWidth: liveColWidths[key] ?? 120,
      minWidth: PANEL_COL_MIN_WIDTH,
      maxWidth: PANEL_COL_MAX_WIDTH,
      onCommit: (widths) => setLiveColWidths(widths),
    }),
    onReset: (key) => resetLiveColWidth(key),
    onKeyDown: (key, event) => {
      const cell = (event.currentTarget as HTMLElement).closest('th');
      if (event.key === 'Home') {
        event.preventDefault();
        resetLiveColWidth(key);
        return;
      }
      if (event.key !== 'ArrowLeft' && event.key !== 'ArrowRight') {
        return;
      }
      event.preventDefault();
      const base = cell
        ? Math.round(cell.getBoundingClientRect().width)
        : liveColWidths[key] ?? 120;
      const step = event.shiftKey ? 24 : 8;
      const { next, changed } = yieldedRowWidths({
        row: cell?.parentElement ?? null,
        key,
        px: base + (event.key === 'ArrowRight' ? step : -step),
        min: PANEL_COL_MIN_WIDTH,
        max: PANEL_COL_MAX_WIDTH,
      });
      if (changed) setLiveColWidths(next);
    },
  }), [liveColWidths, resetLiveColWidth, setLiveColWidths]);

  const run = useCallback(async (params: ResourceCloudDetailParams) => {
    const seq = ++requestSeq.current;
    setLoading(true);
    setError(null);
    setHint(null);
    try {
      const mergedParams: ResourceCloudDetailParams = {
        environment: chosenLocation?.environment || environment,
        ...params,
        ...(chosenLocation?.providerType && !(params as { provider?: string }).provider
          ? { provider: chosenLocation.providerType } : {}),
      };
      const payload = await fetchResourceCloudDetail(resourceKey, mergedParams);
      if (seq !== requestSeq.current) return null;
      const body = payload as Record<string, unknown>;
      if (Array.isArray(body.locationCandidates)) {
        // 候选必须来自当前资源：换资源时先清空，避免旧资源的候选串到新资源的选择器。
        setLocationCandidates(body.locationCandidates as Array<Record<string, unknown>>);
      }
      if (body.code === 'CLOUD_LOCATION_AMBIGUOUS') {
        setHint(String(body.hint || '同一环境存在多个云位置，请先选择 provider'));
        setRows([]);
        // 未取数前不得保留上一资源的旧详情（否则会显示「该实例未返回消费组」的假空态），
        // 也不能沿用上一资源的「最近刷新」——此时并没有任何实时数据。
        setDetail(null);
        setLastAt(null);
        setResolvedBy(null);
        return null;
      }
      if (body.available === false) {
        setHint(String(body.hint || body.code || '暂无云坐标'));
        setRows([]);
        setDetail(null);
        return null;
      }
      if (body.code) {
        setError(`${String(body.code)}${body.hint ? '：' + String(body.hint) : ''}`);
      }
      if (body.provider) {
        const loc = (body.location && typeof body.location === 'object')
          ? body.location as Record<string, unknown> : {};
        setResolvedBy([
          `${String(body.provider)} / ${String(body.product || '')}`,
          body.region ? String(body.region) : '',
          loc.instanceId ? String(loc.instanceId) : '',
          loc.resolvedBy === 'namespace-inferred'
            ? `按命名空间 ${String(loc.namespace || '')} 推断 ${String(loc.inferredEnvironment || '')}`
            : '',
        ].filter(Boolean).join(' · '));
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
  }, [environment, resourceKey, chosenLocation]);

  /** 位置环境标签与实例名疑似不符（2026-11-30 实报：uat2-rmq-5-tx 被来源登记为 prod）。 */
  const envNameMismatch = (candidate: Record<string, unknown>): boolean => {
    const env = String(candidate.environment || '').toLowerCase();
    const name = `${String(candidate.instanceName || '')} ${String(candidate.physicalResourceName || '')}`.toLowerCase();
    if (!env || !name.trim()) {
      return false;
    }
    // 2026-11-30：只看实例名。physicalResourceName 是组/主题名，业务词里的 qa/test
    // 会误报冲突（生产实测：onshore..._group 被判冲突）；且已按请求环境选中候选时
    // 不再重复警示——后端已按实例名采用位置并在 location 标 environmentConflict。
    const quoted = String(candidate.instanceName || '').toLowerCase();
    if (!quoted.trim()) {
      return false;
    }
    if (env === 'prod' || env === 'prd' || env === 'production') {
      return /(uat|(?<![a-z])qa(?![a-z])|test|(?<![a-z])dev(?![a-z])|sit)/.test(quoted);
    }
    return /(prd|prod)/.test(quoted);
  };
  const providerLabelOf = (provider: string): string => (
    provider === 'ALIYUN' ? '阿里云' : provider === 'TENCENT' ? '腾讯云'
      : provider === 'NACOS' ? 'Nacos' : (provider || '未知')
  );
  // 云位置选项（2026-12-01）：按「真实环境 + 厂商 + 实例」去重；真实环境取实例名判定，
  // 无判定才回登记环境。同环境同 provider 的重复 Nacos 行合并，选项标签保持紧凑
  //（详细冲突解释在下方警示段，不再塞进选项文本撑爆控件）。
  const locationOptions = useMemo(() => {
    // 选择态只承载 (environment, provider)（后端按这两维定位）；同一组合下的多个实例
    // 合并为一个选项并标出数量，避免选项互不可区分却给出不同结果。
    const grouped = new Map<string, { env: string; provider: string; names: string[]; conflict: boolean }>();
    for (const candidate of locationCandidates) {
      const declared = String(candidate.environment || '');
      const hint = String(candidate.environmentHint || '');
      const trueEnv = hint || declared;
      const provider = String(candidate.providerType || '');
      const instance = String(candidate.instanceName || candidate.instanceId || candidate.regionId || '');
      const key = `${trueEnv}|${provider}`;
      const existing = grouped.get(key);
      if (existing) {
        existing.names.push(instance);
        existing.conflict = existing.conflict || candidate.environmentConflict === true;
      } else {
        grouped.set(key, {
          env: trueEnv,
          provider,
          names: [instance],
          conflict: candidate.environmentConflict === true || Boolean(hint && declared && hint !== declared),
        });
      }
    }
    return [...grouped.entries()].map(([value, group]) => ({
      value,
      label: `${providerLabelOf(group.provider)} · ${group.names[0]}${group.names.length > 1 ? ` 等 ${group.names.length} 个` : ''}${group.env ? ` · ${group.env}` : ''}${group.conflict ? ' ⚠' : ''}`,
      environment: group.env,
      providerType: group.provider,
    }));
  }, [locationCandidates]);
  const selectedLocationKey = locationOptions.find((option) => (
    option.environment === (chosenLocation?.environment || '')
    && option.providerType === (chosenLocation?.providerType || '')
  ))?.value;

  /** AMQP 队列的消息数/消费者数：ListQueues 不返回，改走云监控 queue-metrics（静默失败不改红卡）。 */
  const loadQueueMetrics = useCallback(async (product: string) => {
    if (product !== 'AMQP') {
      return;
    }
    setQueueMetricState('loading');
    try {
      const payload = await fetchResourceCloudDetail(resourceKey, {
        environment: chosenLocation?.environment || environment,
        operation: 'queue-metrics',
        ...(chosenLocation?.providerType ? { provider: chosenLocation.providerType } : {}),
      });
      const body = payload as Record<string, unknown>;
      // 与 2.0.399 同款信封：resource-detail 的 result 是 cloud.query 的外层
      // （{provider,...,result:{metrics}}），腾讯/阿里内部还有 Response/data 包裹。
      const unwrapMetrics = (value: unknown, depth = 0): Record<string, Record<string, unknown>> | null => {
        if (!value || typeof value !== 'object' || depth > 4) {
          return null;
        }
        const obj = value as Record<string, unknown>;
        if (obj.metrics && typeof obj.metrics === 'object') {
          return obj.metrics as Record<string, Record<string, unknown>>;
        }
        return unwrapMetrics(obj.result, depth + 1);
      };
      const metrics = unwrapMetrics(body.result);
      if (body.code || !metrics) {
        setQueueMetricState('miss');
        return;
      }
      setQueueRows((prev) => prev.map((row) => {
        const m = metrics[row.name];
        if (!m) {
          return row;
        }
        return {
          ...row,
          messages: m.messages != null ? String(m.messages) : row.messages,
          consumers: m.consumers != null ? String(m.consumers) : row.consumers,
        };
      }));
      setQueueMetricState('ok');
    } catch {
      setQueueMetricState('miss');
    }
  }, [environment, resourceKey, chosenLocation]);

  /**
   * 云上无承载时的自建 RocketMQ 回落（2026-11-30）：位置只记 Nacos（mse-*）的组，
   * 云 MQ 实例上查不到（生产 50 样本 0 命中），但自建集群的只读 admin 面板有在线客户端。
   * 与元信息面板同一条服务链（detail-panels → DefaultMQAdminExt，只读、TTL 缓存）。
   */
  const loadSelfHostedGroup = useCallback(async (
    groupId: string,
  ): Promise<Record<string, unknown> | null> => {
    if (!groupId) return null;
    try {
      const panels = await getInfrastructureResourcePanels(resourceKey, environment);
      const sections = (panels?.sections || []).filter(Boolean);
      const sectionOf = (key: string) => sections.find((s) => s.key === key);
      const connections = sectionOf('connections');
      const members = (connections?.rows || []).map((row) => ({
        ClientAddr: row?.[0] || '', ClientId: row?.[1] || '',
        Version: row?.[2] || '', Language: row?.[3] || '',
      })).filter((row) => row.ClientAddr);
      const topics = sectionOf('topics');
      const columns = (topics?.columns || []) as string[];
      const columnIndex = (name: string) => columns.findIndex((c) => String(c).includes(name));
      const topicLag = (topics?.rows || []).map((row) => ({
        TopicName: row?.[columnIndex('Topic')] || row?.[0] || '',
        QueueNum: row?.[columnIndex('队列')] ?? row?.[1] ?? '',
        ConsumerLag: row?.[columnIndex('堆积')] ?? row?.[2] ?? '',
        LastUpdateTime: row?.[columnIndex('时间')] ?? row?.[2] ?? '',
      })).filter((row) => row.TopicName);
      const group = sectionOf('group');
      const groupInfo: Record<string, unknown> = {};
      (group?.entries || []).forEach((entry) => {
        if (entry?.label) groupInfo[entry.label] = entry.value;
      });
      if (!members.length && !topicLag.length && !Object.keys(groupInfo).length) return null;
      return {
        available: true,
        product: 'SELF_HOSTED',
        groupId,
        location: { providerType: 'NACOS', resolvedBy: 'self-hosted-admin' },
        view: {
          ...(Object.keys(groupInfo).length ? { groupInfo } : {}),
          ...(topicLag.length ? { topicLag } : {}),
          members,
          membersSource: 'self-hosted-admin',
          membersNote: '云实例上无此组的承载位置：已按 Nacos 命名空间从自建 RocketMQ 集群读取在线客户端',
        },
      };
    } catch {
      return null;
    }
  }, [resourceKey, environment]);

  /** 位点 + 在线客户端（IP）+ 腾讯订阅 Topic 的合并视图：Topic 点组与 CONSUMER_GROUP 卡片共用。 */
  const enrichGroupView = useCallback(async (body: Record<string, unknown>): Promise<Record<string, unknown>> => {
      // 位点（consumer-lag）与在线客户端（consumer-members）是两个官方接口，
      // 并行取并在前端合并 view，避免为「客户端连接」再造第二个卡片。
      // 只有 CKafka 有 DescribeGroupInfo；其余产品的消费者列表已在位点载荷里，
      // 无条件并取会让卡片多出一条 INVALID_ARGUMENTS 红条（ALIKAFKA/TROCKET 均无此动作）。
      const product = String(body.product || '').toUpperCase();
      // 消费者实例（IP）次要动作按产品门控：失败不叠红条，但必须如实标注「未返回明细」。
      // ONS 的 OnsConsumerGetConnection 同样返回客户端连接（ClientAddr/ClientId/Language/Version）。
      const membersOp = product === 'CKAFKA' ? 'consumer-members'
        : (product === 'ROCKETMQ5' || product === 'TROCKET' || product === 'ONS') ? 'consumer-connections'
          : null;
      let memberView: ViewMap = {};
      let membersNote: string | null = null;
      if (membersOp) {
        try {
          const payload = await fetchResourceCloudDetail(resourceKey, {
            environment: chosenLocation?.environment || environment,
            operation: membersOp,
            groupId: String(body.groupId || ''),
            ...(chosenLocation?.providerType ? { provider: chosenLocation.providerType } : {}),
          });
          const mBody = payload as Record<string, unknown>;
          memberView = (mBody.view && typeof mBody.view === 'object') ? mBody.view as ViewMap : {};
          if (mBody.code || objectRows(memberView.members).length === 0) {
            membersNote = `${product} 的消费者实例接口未返回明细（${membersOp}：${String(mBody.code || 'EMPTY')}）；`
              + '在线客户端数仍以位点接口为准';
          }
        } catch {
          membersNote = `${product} 的消费者实例接口调用失败（${membersOp}）；在线客户端数仍以位点接口为准`;
        }
      }
      // TROCKET DescribeConsumerGroup 不带订阅 Topic：后端逐个客户端聚合（consumer-client-topics）。
      let topicAggView: ViewMap = {};
      if (product === 'TROCKET') {
        try {
          const payload = await fetchResourceCloudDetail(resourceKey, {
            environment: chosenLocation?.environment || environment,
            operation: 'consumer-client-topics',
            groupId: String(body.groupId || ''),
            ...(chosenLocation?.providerType ? { provider: chosenLocation.providerType } : {}),
          });
          const tBody = payload as Record<string, unknown>;
          const tv = (tBody.view && typeof tBody.view === 'object') ? tBody.view as ViewMap : {};
          if (objectRows(tv.topicLag).length) {
            topicAggView = tv;
          }
        } catch {
          // 订阅 Topic 为次要不阻断：位点与成员仍展示
        }
      }
      const merged = { ...body };
      const baseView = (body.view && typeof body.view === 'object') ? body.view as ViewMap : {};
      const memberRows = objectRows(memberView.members);
      const baseTopicRows = objectRows(baseView.topicLag);
      const aggTopicRows = objectRows(topicAggView.topicLag);
      if (baseView || memberRows.length) {
        merged.view = {
          ...baseView,
          ...(memberRows.length ? { members: memberRows } : {}),
          ...(membersNote ? { membersNote } : {}),
          ...(!baseTopicRows.length && aggTopicRows.length
            ? { topicLag: aggTopicRows, topicLagSource: topicAggView.topicLagSource } : {}),
        };
      }
      if (memberView.groupInfo && baseView.groupInfo) {
        (merged.view as ViewMap).groupInfo = { ...(memberView.groupInfo as ViewMap), ...(baseView.groupInfo as ViewMap) };
      }
      return merged;
  }, [chosenLocation, environment, resourceKey]);

  const loadGroups = useCallback(async () => {
    setDetail(null);
    setDetailName(null);
    setQueueMetricState('idle');
    if (isQueue) {
      const body = await run({ operation: 'queues' });
      if (!body) return;
      const list = pluckArray(body.result ?? body);
      setQueueRows(list.map((it, i) => {
        const raw = pick(it, ['name', 'queueName', 'QueueName']);
        const name = raw || '(未命名)';
        return {
          key: raw || `queue-${i}`,
          name,
          messages: pick(it, ['messages', 'messageCount', 'Messages', 'msgCount', 'MessageHeapCount', 'MessagesCount']),
          consumers: pickConsumerCount(it),
          placeholder: raw ? looksLikeTemplate(raw) : false,
        };
      }).filter((r) => r.name !== '(未命名)'));
      void loadQueueMetrics(String(body.product || '').toUpperCase());
      return;
    }
    const body = await run({ operation: isGroup ? 'consumer-lag' : 'consumer-groups' });
    if (!body) return;
    if (isGroup && body.code === 'CLOUD_TOPIC_LOCATE_FAILED') {
      // 2026-11-30 用户实报「怎么会没实例呢」：这类组的位置只记 Nacos（mse-*），
      // 云 MQ 实例上确实没有承载（生产 50 样本 0 命中）——但自建 RocketMQ 集群里有，
      // 元信息面板（DefaultMQAdminExt 只读）能列出在线客户端。按同一 Nacos 命名空间
      // 回落自建集群，接到实时卡，不再只给一句「未定位到」。
      const fallback = await loadSelfHostedGroup(String(body.groupId || ''));
      if (fallback) {
        setError(null);
        setHint(null);
        setResolvedBy('自建 RocketMQ · 按 Nacos 命名空间读取');
        setLastAt(new Date().toLocaleTimeString());
        setDetail(fallback);
        setDetailName(String(fallback.groupId || '') || null);
        return;
      }
    }
    if (!isGroup && body.code === 'CLOUD_TOPIC_LOCATE_FAILED') {
      // 2026-12-01 交互缺陷：TOPIC 打开时默认停「消费组」视图，自建集群的 Topic
      // 在云上无承载 → 首屏是一条红色「未定位到」，而同一卡片的「Topic 详情」
      // 本可正常回落。这里自动切到 Topic 视图并回落，首屏不再报错。
      const fallback = await loadSelfHostedTopic();
      if (fallback) {
        setError(null);
        setHint(null);
        setView('topic');
        setResolvedBy('自建 RocketMQ · 按 Nacos 命名空间读取');
        setLastAt(new Date().toLocaleTimeString());
        setDetail(fallback);
        setDetailName(resourceType === 'TOPIC' ? (body.topic as string) || null : null);
        return;
      }
    }
    if (isGroup) {
      setDetail(await enrichGroupView(body));
      setDetailName(String(body.groupId || body.topic || '') || null);
      return;
    }
    const list = pluckArray(body.result ?? body);
    setRows(list.map((it, i) => ({
      key: pick(it, ['consumerGroupId', 'groupId', 'ConsumerGroup', 'GroupId', 'consumerId']) || `group-${i}`,
      name: pick(it, ['consumerGroupId', 'groupId', 'ConsumerGroup', 'GroupId', 'consumerId']) || '(未命名)',
    })).filter((r) => r.name !== '(未命名)'));
  }, [isGroup, isQueue, run, loadQueueMetrics, loadSelfHostedGroup, chosenLocation, environment, resourceKey]);

  /**
   * Topic 的自建集群回落（2026-11-30）：云实例上无承载时，用同一 Nacos 命名空间的
   * 只读 admin 面板（topic 元信息 + 路由 + 关联消费组）填卡片，不再只报「未定位到」。
   */
  const loadSelfHostedTopic = useCallback(async (): Promise<Record<string, unknown> | null> => {
    try {
      const panels = await getInfrastructureResourcePanels(resourceKey, environment);
      const sections = (panels?.sections || []).filter(Boolean);
      const sectionOf = (key: string) => sections.find((s) => s.key === key);
      const topicInfo: Record<string, unknown> = {};
      (sectionOf('topic')?.entries || []).forEach((entry) => {
        if (entry?.label) topicInfo[entry.label] = entry.value;
      });
      const groups = sectionOf('groups');
      const columns = (groups?.columns || []) as string[];
      const columnIndex = (name: string) => columns.findIndex((c) => String(c).includes(name));
      const subscriptions = (groups?.rows || []).map((row) => ({
        ConsumerGroup: row?.[columnIndex('消费组')] ?? row?.[0] ?? '',
        ConsumerLag: row?.[columnIndex('堆积')] ?? row?.[3] ?? '',
        LastUpdateTime: row?.[columnIndex('时间')] ?? row?.[4] ?? '',
        Tps: row?.[columnIndex('TPS')] ?? row?.[5] ?? '',
      })).filter((row) => row.ConsumerGroup);
      if (!Object.keys(topicInfo).length && !subscriptions.length) return null;
      return {
        available: true,
        product: 'SELF_HOSTED',
        location: { providerType: 'NACOS', resolvedBy: 'self-hosted-admin' },
        view: {
          ...(Object.keys(topicInfo).length ? { topicInfo } : {}),
          subscriptions,
          subscriptionsNote: '云实例上无此 Topic 的承载位置：已按 Nacos 命名空间从自建 RocketMQ 集群读取元信息与订阅组',
          membersSource: 'self-hosted-admin',
        },
      };
    } catch {
      return null;
    }
  }, [resourceKey, environment]);

  const loadTopicDetail = useCallback(async () => {
    setDetailLoading(true);
    setChildPage(1);
    try {
      const body = await run({ operation: 'topic-detail' });
      if (body) {
        if (body.code === 'CLOUD_TOPIC_LOCATE_FAILED') {
          // 2026-11-30 同款回落：Topic 位置只记 Nacos（mse-*）时，云实例上查不到，
          // 但自建 RocketMQ 集群有路由/配置/订阅组——按同一命名空间回落元信息面板。
          const fallback = await loadSelfHostedTopic();
          if (fallback) {
            setError(null);
            setHint(null);
            setResolvedBy('自建 RocketMQ · 按 Nacos 命名空间读取');
            setLastAt(new Date().toLocaleTimeString());
            setDetail(fallback);
            return;
          }
        }
        setDetail(body);
      }
    } finally {
      setDetailLoading(false);
    }
  }, [run, loadSelfHostedTopic]);

  const loadGroupDetail = useCallback(async (group: string) => {
    setDetailLoading(true);
    setChildPage(1);
    setDetailName(group);
    try {
      const body = await run({ operation: 'consumer-lag', groupId: group });
      if (body) setDetail(await enrichGroupView(body));
    } finally {
      setDetailLoading(false);
    }
  }, [run]);

  // 选中云位置后按「环境+厂商」重取：必须在状态提交后的渲染里调用 loadGroups——
  // 在 onChange 里 setState 后立刻调 loadGroups 会闭包到旧 chosenLocation（实测仍不带参数）。
  useEffect(() => {
    if (!chosenLocation) return;
    void loadGroups();
  }, [chosenLocation, loadGroups]);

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

  const liveView = asView(detail);
  const detailRows = detail && !liveView ? flatten((detail as Record<string, unknown>).result ?? detail) : [];

  const renderInfoTable = (title: string, info: ViewMap | null | undefined) => {
    if (!info) return null;
    const rows = Object.entries(info)
      .filter(([k, v]) => v !== null && v !== undefined && String(v) !== '' && fieldLabel(k) !== '')
      .map(([k, v]) => ({ key: k, label: fieldLabel(k), value: fieldValue(k, v) }));
    if (rows.length === 0) return null;
    return (
      <div style={{ marginTop: 12 }}>
        <div className="infra-muted" style={{ marginBottom: 6 }}>{title}</div>
        <Descriptions
          bordered
          size="small"
          column={2}
          items={rows.map((r) => ({ key: r.key, label: r.label, children: r.value }))}
        />
      </div>
    );
  };

  // 同一张「Topic 堆积」表要同时承载两类产品：Kafka 回分区数/堆积量，RocketMQ5 回
  // 待消费/在途/投递耗时——列按本批行实际有的键裁剪，避免整列空白。
  const presentColumns = (rows: ViewMap[], cols: { title: string; key: string; align?: 'right' }[]) =>
    cols.filter((c) => rows.some((r) => r[c.key] !== undefined && r[c.key] !== null && String(r[c.key]) !== ''));

  const renderChildTable = (
    title: string,
    rows: ViewMap[],
    columns: { title: string; key: string; align?: 'right' }[],
    sectionKey: string,
  ) => {
    if (rows.length === 0) return null;
    return (
      <div style={{ marginTop: 12 }}>
        <div className="infra-muted" style={{ marginBottom: 6 }}>{title}（{rows.length}）</div>
        <Table
          size="small"
          rowKey={(row, i) => `${String(row.TopicName ?? row.ConsumerGroup ?? row.QueueName ?? '')}-${i ?? 0}`}
          pagination={false}
          dataSource={rows.slice((childPage - 1) * CHILD_PAGE_SIZE, childPage * CHILD_PAGE_SIZE)}
          scroll={{ y: 240 }}
          components={{ header: { cell: liveResizeCell } }}
          columns={columns.map((c, index) => {
            const widthKey = `live|${sectionKey}|${c.key}`;
            const fallbackWidth = index === 0 ? 200 : c.align === 'right' ? 100 : 120;
            return {
              title: c.title,
              key: c.key,
              align: c.align,
              ellipsis: true,
              width: liveWidthOf(widthKey, fallbackWidth),
              onHeaderCell: () => liveResizeProps(widthKey),
              render: (_: unknown, row: ViewMap) => {
              const raw = row[c.key];
              if (c.key === 'IsOnline') {
                const online = String(raw) === 'true';
                return (
                  <span>
                    <i className={`infra-dot infra-dot-${online ? 'ok' : 'warn'}`} aria-hidden="true" />
                    {online ? '在线' : '离线'}
                  </span>
                );
              }
              if (c.key === 'ConsumeEnable') {
                const enabled = String(raw) === 'true';
                return (
                  <span>
                    <i className={`infra-dot infra-dot-${enabled ? 'ok' : 'err'}`} aria-hidden="true" />
                    {enabled ? '已开启' : '已关闭'}
                  </span>
                );
              }
              return fieldValue(c.key, raw);
              },
            };
          })}
        />
        {rows.length > CHILD_PAGE_SIZE ? (
          <ConsolePager
            size="small"
            total={rows.length}
            page={childPage}
            pageSize={CHILD_PAGE_SIZE}
            showSizeChanger={false}
            showQuickJumper={false}
            summary={`共 ${rows.length} 条`}
            onChange={(next) => setChildPage(next)}
          />
        ) : null}
      </div>
    );
  };

  return (
    <div className="infra-card" data-panel="cloud-live" style={{ marginTop: 12 }}>
      <div className="infra-card-head">
        <Space size={8} wrap>
          <span className="infra-card-title">实时（云 OpenAPI）</span>
          {resolvedBy ? <Tag>{resolvedBy}</Tag> : null}
          <span className="infra-muted">{lastAt ? `最近刷新 ${lastAt}` : (hint ? '待选择云位置' : '正在解析云坐标…')}</span>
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

      {locationOptions.length > 1 ? (
        <Space size={8} wrap style={{ marginBottom: 8 }}>
          <span className="infra-muted">云位置（选择后取该实例数据）：</span>
          <Select
            size="small"
            data-note="cloud-location-select"
            style={{ minWidth: 260, maxWidth: 460, width: '100%' }}
            placeholder="选择云实例"
            value={selectedLocationKey}
            options={locationOptions}
            onChange={(value: string) => {
              const option = locationOptions.find((item) => item.value === value);
              if (!option) return;
              setChosenLocation({
                environment: option.environment || undefined,
                providerType: option.providerType || undefined,
              });
            }}
          />
        </Space>
      ) : null}

      {locationCandidates.some(envNameMismatch) ? (
        <div className="infra-muted" data-note="location-env-name-mismatch" style={{ marginBottom: 8 }}>
          位置环境标签与实例名疑似不符，请核对来源配置：
          {locationCandidates.filter(envNameMismatch).map((candidate) => (
            `${String(candidate.environment || '?')} · ${providerLabelOf(String(candidate.providerType || ''))} ·`
            + ` ${String(candidate.instanceName || candidate.instanceId || '?')}`
            + (candidate.environmentHint ? `（实例名判定 ${String(candidate.environmentHint)}）` : '')
          )).join('；')}
        </div>
      ) : null}

      {hint ? <Alert type="info" showIcon message={hint} /> : null}
      {!lastAt && hint ? (
        <div className="infra-muted" data-note="cloud-live-not-loaded" style={{ marginTop: 6 }}>
          尚未取数：选择云位置后显示该实例的实时数据
        </div>
      ) : null}
      {error ? <Alert type="error" showIcon message={error} /> : null}

      {isQueue ? (
        loading && queueRows.length === 0 ? <Skeleton active paragraph={{ rows: 3 }} /> : (
          <Table
            size="small"
            rowKey="key"
            pagination={false}
            dataSource={queueRows}
            scroll={{ y: 220 }}
            components={{ header: { cell: liveResizeCell } }}
            columns={[
              {
                title: '队列', dataIndex: 'name', key: 'name', ellipsis: true,
                width: liveWidthOf('live|queues|name', 220),
                onHeaderCell: () => liveResizeProps('live|queues|name'),
                render: (_: unknown, row: QueueRow) => (
                  <span>
                    {row.name}
                    {row.placeholder ? (
                      <Tooltip title="名称含未解析模板变量（broker 上真实存在；请到来源端修正建队列配置）">
                        <WarningOutlined
                          aria-label="疑似未解析模板变量"
                          style={{ color: 'var(--qh-warning)', marginLeft: 6 }}
                        />
                      </Tooltip>
                    ) : null}
                  </span>
                ),
              },
              { title: '消息数', dataIndex: 'messages', key: 'messages', width: liveWidthOf('live|queues|messages', 96), align: 'right' as const,
                onHeaderCell: () => liveResizeProps('live|queues|messages') },
              { title: '消费者', dataIndex: 'consumers', key: 'consumers', width: liveWidthOf('live|queues|consumers', 88), align: 'right' as const,
                onHeaderCell: () => liveResizeProps('live|queues|consumers') },
            ]}
            locale={{ emptyText: <EmptyState compact hint="该实例未返回队列（不是加载失败）">暂无队列</EmptyState> }}
          />
        )
      ) : null}
      {/* 2026-11-30 E 项：AMQP（阿里云 RabbitMQ）ListQueues 只回元数据，不回消息数/消费者数
          （腾讯 TRABBIT 的 DescribeRabbitMQQueues 会回 MessageHeapCount/ConsumersNumber）。
          来源限制要写明，**不以 0 冒充**；CloudMonitor 指标接入见审计文档 E 项评估。 */}
      {isQueue && queueRows.length > 0 && queueRows.every((r) => !r.messages && !r.consumers)
        && queueMetricState !== 'ok' ? (
        <div className="infra-muted" data-note="amqp-queue-metrics-limited" style={{ marginTop: 6 }}>
          {queueMetricState === 'loading'
            ? '消息数/消费者数：正在读取 CloudMonitor 指标…'
            : queueMetricState === 'miss'
              ? '消息数/消费者数：CloudMonitor 指标本次未取到（不以 0 冒充）；可稍后刷新重试。'
              : '消息数/消费者数：AMQP ListQueues 不返回该指标（来源限制）；CloudMonitor 指标未接入，不以 0 冒充。'}
        </div>
      ) : null}

      {!isGroup && !isQueue && view === 'groups' ? (
        loading && rows.length === 0 ? <Skeleton active paragraph={{ rows: 3 }} /> : (
          <Table
            size="small"
            rowKey="key"
            pagination={false}
            dataSource={rows}
            scroll={{ y: 220 }}
            components={{ header: { cell: liveResizeCell } }}
            columns={[
              { title: '消费组', dataIndex: 'name', key: 'name', ellipsis: true,
                width: liveWidthOf('live|groups|name', 220),
                onHeaderCell: () => liveResizeProps('live|groups|name') },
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
      {!detailLoading && liveView ? (
        <div>
          <div className="infra-muted" style={{ marginTop: 8, fontWeight: 600 }}>
            {detailName ? `详情 · ${detailName}` : '详情'}
          </div>
          {renderInfoTable('基础信息', liveView.topicInfo as ViewMap | undefined)}
          {renderInfoTable('消费进度', liveView.groupInfo as ViewMap | undefined)}
          {renderInfoTable('队列信息', liveView.queueInfo as ViewMap | undefined)}
          {renderChildTable('订阅 Group', objectRows(liveView.subscriptions), [
            { title: '消费组', key: 'ConsumerGroup' },
            { title: '状态', key: 'IsOnline' },
            { title: '消费方式', key: 'ConsumeType' },
            { title: '订阅规则', key: 'SubString' },
            { title: '过滤类型', key: 'ExpressionType' },
            { title: '堆积量', key: 'ConsumerLag', align: 'right' as const },
          ], 'subscriptions')}
          {renderChildTable(isGroup ? '消费者实例（IP）' : '在线客户端', objectRows(liveView.members),
            presentColumns(objectRows(liveView.members), isGroup ? [
              { title: 'Client ID', key: 'ClientId' },
              { title: '客户端地址', key: 'ClientAddr' },
              { title: '语言', key: 'Language' },
              { title: '版本', key: 'Version' },
              { title: '消费模式', key: 'MessageModel' },
            ] : [
              { title: 'Client ID', key: 'ClientId' },
              { title: '客户端地址', key: 'ClientHost' },
              { title: 'Member ID', key: 'MemberId' },
            ]), isGroup ? 'consumerInstances' : 'members')}
          {isGroup && liveView.membersNote && objectRows(liveView.members).length === 0 ? (
            <div className="infra-muted" data-note="consumer-members-unavailable" style={{ marginTop: 6 }}>
              {String(liveView.membersNote)}
            </div>
          ) : null}
          {renderChildTable('订阅 Topic', objectRows(liveView.subscribedTopics), [
            { title: 'Topic', key: 'TopicName' },
            { title: 'Topic ID', key: 'TopicId' },
            { title: '分区', key: 'Partition' },
            { title: '提交位点', key: 'Offset', align: 'right' as const },
          ], 'subscribedTopics')}
          {renderChildTable(isGroup ? '订阅 Topic（按 Topic 堆积）' : 'Topic 堆积', objectRows(liveView.topicLag), presentColumns(objectRows(liveView.topicLag), isGroup ? [
            { title: 'Topic', key: 'TopicName' },
            { title: '待消费', key: 'ReadyCount', align: 'right' as const },
            { title: '在途', key: 'InflightCount', align: 'right' as const },
            { title: '投递耗时（ms）', key: 'DeliveryDuration', align: 'right' as const },
            { title: '堆积量', key: 'ConsumerLag', align: 'right' as const },
            { title: '队列数', key: 'QueueNum', align: 'right' as const },
            { title: '订阅规则', key: 'SubString' },
            { title: '最后更新', key: 'LastUpdateTime' },
          ] : [
            { title: 'Topic', key: 'TopicName' },
            { title: '分区数', key: 'PartitionCount', align: 'right' as const },
            { title: '待消费', key: 'ReadyCount', align: 'right' as const },
            { title: '在途', key: 'InflightCount', align: 'right' as const },
            { title: '投递耗时（ms）', key: 'DeliveryDuration', align: 'right' as const },
            { title: '堆积量', key: 'ConsumerLag', align: 'right' as const },
            { title: '最后消费时间', key: 'LastConsumeTimestamp' },
          ]), isGroup ? 'groupTopics' : 'topicLag')}
          {renderChildTable('分区堆积', objectRows(liveView.partitionLag), [
            { title: 'Topic', key: 'TopicName' },
            { title: '分区', key: 'Partition', align: 'right' as const },
            { title: '最新位点', key: 'BrokerOffset', align: 'right' as const },
            { title: '提交位点', key: 'ConsumerOffset', align: 'right' as const },
            { title: '堆积量', key: 'ConsumerLag', align: 'right' as const },
            { title: '客户端', key: 'ClientId' },
            { title: '客户端地址', key: 'ClientIp' },
          ], 'partitionLag')}
          {renderChildTable('分区位点', objectRows(liveView.topicPartitions), [
            { title: 'Topic', key: 'TopicName' },
            { title: '分区', key: 'Partition', align: 'right' as const },
            { title: '最小位点', key: 'MinOffset', align: 'right' as const },
            { title: '最大位点', key: 'MaxOffset', align: 'right' as const },
            { title: '消息数', key: 'MessageCount', align: 'right' as const },
            { title: '最后更新', key: 'LastUpdateTimestamp' },
          ], 'topicPartitions')}
          {liveView.subscriptionsNote
            ? <Alert style={{ marginTop: 8 }} type="info" showIcon message={String(liveView.subscriptionsNote)} />
            : null}
        </div>
      ) : null}
      {!detailLoading && !liveView && detailRows.length > 0 ? (
        <Descriptions
          bordered
          size="small"
          column={2}
          title={detailName ? `详情 · ${detailName}` : undefined}
          items={detailRows.slice(0, 32).map((kv, i) => ({ key: i, label: kv.k, children: kv.v }))}
        />
      ) : null}
      {!detailLoading && !error && detail && detailRows.length === 0 && !liveView ? (
        <EmptyState compact hint="云侧返回了空结构（不是加载失败）">暂无位点数据</EmptyState>
      ) : null}
      {detail && detail.result ? (
        <details data-note="cloud-raw-result" style={{ marginTop: 10 }}>
          <summary className="infra-muted" style={{ cursor: 'pointer' }}>
            原始返回（未映射字段也在这里，排障用）
          </summary>
          <pre style={{ maxHeight: 220, overflow: 'auto', fontSize: 12, marginTop: 6 }}>
            {JSON.stringify(detail.result, null, 2)}
          </pre>
        </details>
      ) : null}
    </div>
  );
};

export { ResourceCloudLiveSection };
export default ResourceCloudLiveSection;
