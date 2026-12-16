/**
 * 资源抽屉「实时」卡（2026-11-27）。
 *
 * 场景：TOPIC / 消费组已入库资源 → 打开抽屉即可看到厂商 OpenAPI 的实时位点与在线状态
 * （RocketMQ 4.0/5.0、RabbitMQ、Kafka，阿里云/腾讯云自动判别）。与 MCP `infra_resources.cloud-detail`
 * 同一条服务链；无云坐标时结构化提示，不伪造空表。
 */
import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { PanelSkeleton } from './console/PanelSkeleton';
import { Alert, Button, Segmented, Select, Space, Tooltip } from 'antd';
import { ReloadOutlined, WarningOutlined } from '@ant-design/icons';
import { fetchResourceCloudDetail, getInfrastructureResourcePanels, type ResourceCloudDetailParams } from '../api/infrastructure';
import { CopyButton } from './CopyButton';
import EmptyState from './EmptyState';
import SemanticTag from './SemanticTag';
import { ConsoleTable, type ConsoleTableColumn } from './table/ConsoleTable';
import { SoftBreakText } from './SoftBreakText';
import { StatusDot } from './StatusDot';
import { formatClock, formatEpochMillis } from '../utils/datetime.ts';
import { FoldSection } from './FoldSection';
import {
  chunkHorizontalColumns,
  envToneOf,
  isCopyWorthyEntry,
  isMachineValueLabel,
  localizeKvEnumValue,
  localizeKvLabel,
  normalizeDrawerEnvKey,
  normalizeKvDisplayValue,
  semanticTagOfKvValue,
} from '../features/resource-locator/kvPresentation';

export interface CloudLiveNavigateTarget {
  keyword: string;
  resourceType: 'TOPIC' | 'CONSUMER_GROUP' | 'QUEUE' | 'EXCHANGE';
  environment?: string;
}

export interface CloudLiveLocationSelection {
  environment?: string;
  providerType?: string;
}

export interface CloudLiveActiveContext {
  environment?: string;
  providerType?: string;
  providerLabel?: string;
  product?: string;
  region?: string;
  instanceName?: string;
  instanceId?: string;
}

interface ResourceCloudLiveSectionProps {
  resourceKey: string;
  resourceType?: string;
  environment?: string;
  active?: boolean;
  /** 2026-12-08：抽屉顶栏统一环境/实例选择器同步传入的当前云位置。 */
  selectedLocation?: CloudLiveLocationSelection | null;
  /** 2026-12-08：实时卡内切换实例时回传给抽屉顶栏保持 100% 同步。 */
  onSelectLocation?: (location: CloudLiveLocationSelection | undefined) => void;
  /** 2026-12-08：实时解析出的生效环境与实例上下文上报给抽屉粘顶控制条。 */
  onContextChange?: (context: CloudLiveActiveContext | null) => void;
  /** 抽屉内跨资源直钻回调（Topic ↔ 消费组 / Queue ↔ Exchange） */
  onNavigateResource?: (target: CloudLiveNavigateTarget) => void;
  /** 2026-12-08：实时云数据就绪态上报，供宿主抑制冗余的本地直连失败告警条。 */
  onLiveLoaded?: (ready: boolean) => void;
  /** 2026-12-08：实时消费组表就绪态上报，供上方 ResourceDetailPanels 去重静态 groups 子表。 */
  onLiveGroupsReady?: (hasGroups: boolean) => void;
}

function normalizeEnvKey(env?: string | null): string {
  return normalizeDrawerEnvKey(env);
}

function providerLabelOf(provider: string): string {
  return provider === 'ALIYUN' ? '阿里云' : provider === 'TENCENT' ? '腾讯云'
    : provider === 'NACOS' ? 'Nacos' : (provider || '未知');
}

function extractHostIp(raw: unknown): string {
  const s = String(raw ?? '').trim();
  if (!s) return '';
  const cleaned = s.startsWith('/') ? s.slice(1) : s;
  const ipMatch = cleaned.match(/\b(\d{1,3}(?:\.\d{1,3}){3})\b/);
  if (ipMatch) return ipMatch[1];
  const beforeAt = cleaned.split('@')[0];
  return beforeAt.split(':')[0];
}

function clientRowIdentity(row: ViewMap): string {
  const addr = String(row.ClientAddr ?? row.ClientIp ?? '').trim();
  const id = String(row.ClientId ?? '').trim();
  return addr || id;
}

function matchClientRow(row: ViewMap, selectedKey: string): boolean {
  if (!selectedKey) return true;
  const target = selectedKey.trim().toLowerCase();
  const targetIp = extractHostIp(selectedKey).toLowerCase();
  const candidates = [row.ClientId, row.ClientAddr, row.ClientIp]
    .map((v) => String(v ?? '').trim())
    .filter(Boolean);
  for (const val of candidates) {
    const low = val.toLowerCase();
    if (low === target || low.includes(target) || target.includes(low)) {
      return true;
    }
    const ip = extractHostIp(val).toLowerCase();
    if (targetIp && ip && ip === targetIp) {
      return true;
    }
  }
  return false;
}

function toFiniteNumber(raw: unknown): number | null {
  if (raw === null || raw === undefined || raw === '') return null;
  const n = Number(raw);
  return Number.isFinite(n) ? n : null;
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
  return FIELD_LABELS[key] ?? localizeKvLabel(key);
}

function fieldValue(key: string, raw: unknown): string {
  if (raw === null || raw === undefined) return '';
  const text = String(raw).trim();
  if (ENUM_TEXT[text]) return ENUM_TEXT[text];
  if ((key.endsWith('Time') || key.endsWith('Timestamp') || key === 'CreatedTime')
    && /^-?[0-9]+$/.test(text)) {
    const n = Number(text);
    if (n <= 0) return '—';
    if (text.length >= 12) return formatEpochMillis(n);
  }
  if (key === 'MsgTTL' && /^[0-9]+$/.test(text)) return `${text} 小时`;
  return normalizeKvDisplayValue(fieldLabel(key), text);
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

/** 子表分页大小（由 ConsoleTable 自持页码与检索）。 */
const CHILD_PAGE_SIZE = 10;

/** 实时卡三族表共享列宽持久化键（由 ConsoleTable 内置托管）。 */
const LIVE_COL_WIDTHS_KEY = 'infra.cloudLive.colWidths.v1';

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
  raw?: Record<string, unknown>;
}

/**
 * 实时卡子表（2026-12-02 单源化）：此前 6 张子表共用父组件的一份 childPage——
 * 在「订阅 Group」上翻页，其余表跟着跳到同一页码（操作 bug），且大表没有筛选。
 * 现每张表自持页码与检索词：
 *  - ≥ TABLE_SEARCH_MIN_ROWS 行给检索框（与资源字段表同一阈值/同一控件）；
 *  - 首列标识（消费组 / Topic 名）按 [._-] 软断行 + 换行兜底，长名不再被省略号
 *    裁成同一前缀（截图实报：5 行都显示 onshore-broker-quotat…，无法区分）。
 */
function LiveChildTable({
  title,
  rows,
  columns,
  sectionKey,
  activeRowKey,
  rowKeyOf,
  onRowActivate,
  toolbarExtra,
  maxLagValue,
  onCellAction,
  rowAction,
}: {
  title: string;
  rows: ViewMap[];
  columns: { title: string; key: string; align?: 'right' }[];
  sectionKey: string;
  activeRowKey?: string | null;
  rowKeyOf?: (row: ViewMap, index: number) => string;
  onRowActivate?: (row: ViewMap) => void;
  toolbarExtra?: React.ReactNode;
  maxLagValue?: number;
  onCellAction?: (colKey: string, row: ViewMap) => void;
  rowAction?: { label: string; onClick: (row: ViewMap) => void };
}) {
  if (rows.length === 0) return null;
  const tableColumns: ConsoleTableColumn<ViewMap>[] = columns.map((c, index) => ({
    key: c.key,
    widthKey: `live|${sectionKey}|${c.key}`,
    title: c.title,
    align: c.align,
    ellipsis: index !== 0,
    width: index === 0 ? 200 : c.align === 'right' ? 100 : 120,
    // 2026-12-01：实时卡三族表此前没有排序；与全站同语言，数值列首点降序、其余升序。
    sortKind: c.align === 'right' ? 'number' : 'text',
    sortValue: (row) => String(row[c.key] ?? ''),
    render: (_: unknown, row: ViewMap) => {
      const raw = row[c.key];
      if (c.key === 'IsOnline') {
        const online = String(raw) === 'true';
        return (
          <span>
            <StatusDot tone={online ? 'ok' : 'warn'} />
            {online ? '在线' : '离线'}
          </span>
        );
      }
      if (c.key === 'ConsumeEnable') {
        const enabled = String(raw) === 'true';
        return (
          <span>
            <StatusDot tone={enabled ? 'ok' : 'err'} />
            {enabled ? '已开启' : '已关闭'}
          </span>
        );
      }
      if (c.key === 'ConsumerLag' || c.key === 'ReadyCount') {
        const num = toFiniteNumber(raw);
        if (num !== null) {
          if (num === 0) {
            return (
              <span className="infra-lag-zero">
                <StatusDot tone="ok" spacing={false} />
                {c.key === 'ConsumerLag' ? '0 · 无堆积' : '0'}
              </span>
            );
          }
          const severity = num >= 1000 ? 'is-err' : 'is-warn';
          const pct = Math.min(100, Math.max(8, Math.round((num / Math.max(maxLagValue ?? num, 1)) * 100)));
          return (
            <span className={`infra-lag-meter ${severity}`} title={`堆积量：${num.toLocaleString('zh-CN')}`}>
              <span className="infra-lag-num">{num.toLocaleString('zh-CN')}</span>
              <span className="infra-lag-bar" aria-hidden="true">
                <span className="infra-lag-fill" style={{ width: `${pct}%` }} />
              </span>
            </span>
          );
        }
      }
      const text = fieldValue(c.key, raw);
      if (onCellAction && (c.key === 'ClientIp' || c.key === 'ClientId') && text) {
        return (
          <button
            type="button"
            className="infra-live-link-btn"
            title={`按 ${text} 联动高亮消费者实例`}
            onClick={(e) => {
              e.stopPropagation();
              onCellAction(c.key, row);
            }}
          >
            {text}
          </button>
        );
      }
      if (index === 0) {
        return (
          <span className="cell-wrap">
            <SoftBreakText text={text} />
          </span>
        );
      }
      return text;
    },
    onCell: (row) => ({ title: String(fieldValue(c.key, row[c.key]) ?? '') } as React.TdHTMLAttributes<HTMLTableCellElement>),
  }));
  if (rowAction) {
    tableColumns.push({
      key: '__action',
      title: '',
      width: 96,
      align: 'right',
      resizable: false,
      searchable: false,
      render: (_: unknown, row: ViewMap) => (
        <Button
          type="link"
          size="small"
          onClick={(e) => {
            e.stopPropagation();
            rowAction.onClick(row);
          }}
        >
          {rowAction.label}
        </Button>
      ),
    });
  }
  return (
    <div style={{ marginTop: 12 }} data-live-child={sectionKey}>
      <ConsoleTable<ViewMap>
        tableId={`live|${sectionKey}`}
        storageKey={LIVE_COL_WIDTHS_KEY}
        density="compact"
        fitToContainer
        search="auto"
        toolbar={<span className="infra-muted">{title}（{rows.length}）</span>}
        toolbarExtra={toolbarExtra}
        rowKey={(row, i) => (rowKeyOf ? rowKeyOf(row, i ?? 0) : `${String(row.TopicName ?? row.ConsumerGroup ?? row.QueueName ?? '')}-${i ?? 0}`)}
        activeRowKey={activeRowKey}
        onRowActivate={onRowActivate}
        data={rows}
        findTextOf={(row) => columns.map((c) => String(fieldValue(c.key, row[c.key]) ?? row[c.key] ?? '')).join(' ')}
        pagination={{ pageSize: CHILD_PAGE_SIZE }}
        columns={tableColumns}
      />
    </div>
  );
}

/** 消费组列表（实时卡 groups 视图）：ConsoleTable 统一承载检索、排序、分页与列宽记忆。 */
function LiveGroupList({
  rows,
  activeName,
  onOpenDetail,
  onNavigateGroup,
}: {
  rows: LiveRow[];
  activeName?: string | null;
  onOpenDetail: (name: string) => void;
  onNavigateGroup?: (name: string) => void;
}) {
  return (
    <ConsoleTable<LiveRow>
      tableId="live|groups"
      storageKey={LIVE_COL_WIDTHS_KEY}
      density="compact"
      search="auto"
      rowKey="key"
      activeRowKey={activeName}
      data={rows}
      findTextOf={(row) => row.name}
      pagination={{ pageSize: CHILD_PAGE_SIZE }}
      onRowActivate={(row) => onOpenDetail(row.name)}
      columns={[
        {
          key: 'name',
          widthKey: 'live|groups|name',
          title: '消费组',
          width: 'auto',
          ellipsis: false,
          sortKind: 'text',
          sortValue: (row) => row.name,
          // 与订阅 Group 子表同一标识列语言：软断行 + 换行兜底（长组名不裁成同前缀）。
          render: (_: unknown, row: LiveRow) => (
            <span className="cell-wrap" title={row.name}>
              <SoftBreakText text={row.name} />
            </span>
          ),
        },
        {
          key: 'action',
          title: '',
          width: onNavigateGroup ? 156 : 72,
          align: 'right',
          resizable: false,
          searchable: false,
          render: (_: unknown, row: LiveRow) => (
            <Space size={4}>
              <Button type="link" size="small" onClick={() => onOpenDetail(row.name)}>位点</Button>
              {onNavigateGroup ? (
                <Button type="link" size="small" onClick={() => onNavigateGroup(row.name)}>进入消费组 →</Button>
              ) : null}
            </Space>
          ),
        },
      ]}
      emptyDescription="暂无消费组"
      emptyHint="该实例未返回消费组（不是加载失败）"
    />
  );
}

/** 队列列表（QUEUE 资源）：ConsoleTable 统一承载检索、排序、分页与列宽记忆，首列软断行 + 未解析模板变量警示 + 行点击查看详情/钻取。 */
function LiveQueueList({
  rows,
  activeName,
  onSelectQueue,
  onNavigateQueue,
}: {
  rows: QueueRow[];
  activeName?: string | null;
  onSelectQueue?: (row: QueueRow) => void;
  onNavigateQueue?: (name: string) => void;
}) {
  return (
    <ConsoleTable<QueueRow>
      tableId="live|queues"
      storageKey={LIVE_COL_WIDTHS_KEY}
      density="compact"
      fitToContainer
      search="auto"
      rowKey="key"
      activeRowKey={activeName}
      onRowActivate={onSelectQueue}
      data={rows}
      findTextOf={(row) => `${row.name} ${row.messages} ${row.consumers}`}
      pagination={{ pageSize: CHILD_PAGE_SIZE }}
      columns={[
        {
          key: 'name',
          widthKey: 'live|queues|name',
          title: '队列',
          width: 'auto',
          ellipsis: false,
          sortKind: 'text',
          sortValue: (row) => row.name,
          render: (_: unknown, row: QueueRow) => (
            <span className="cell-wrap" title={row.name}>
              <SoftBreakText text={row.name} />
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
        {
          key: 'messages',
          widthKey: 'live|queues|messages',
          title: '消息数',
          align: 'right',
          width: 96,
          sortKind: 'number',
          sortValue: (row) => row.messages,
        },
        {
          key: 'consumers',
          widthKey: 'live|queues|consumers',
          title: '消费者',
          align: 'right',
          width: 88,
          sortKind: 'number',
          sortValue: (row) => row.consumers,
        },
        ...(onSelectQueue || onNavigateQueue ? [{
          key: 'action',
          title: '',
          width: onNavigateQueue ? 148 : 72,
          align: 'right' as const,
          resizable: false,
          searchable: false,
          render: (_: unknown, row: QueueRow) => (
            <Space size={4}>
              {onSelectQueue ? (
                <Button
                  type="link"
                  size="small"
                  onClick={(e) => {
                    e.stopPropagation();
                    onSelectQueue(row);
                  }}
                >
                  详情
                </Button>
              ) : null}
              {onNavigateQueue ? (
                <Button
                  type="link"
                  size="small"
                  onClick={(e) => {
                    e.stopPropagation();
                    onNavigateQueue(row.name);
                  }}
                >
                  进入队列 →
                </Button>
              ) : null}
            </Space>
          ),
        }] : []),
      ]}
      emptyDescription="暂无队列"
      emptyHint="该实例未返回队列（不是加载失败）"
    />
  );
}

interface LiveInfoRow {
  key: string;
  label: string;
  value: string;
}

/** 实时卡属性表（2026-12-08 横向列头表格重构）：消灭竖向「属性项|当前值」堆叠与右侧大白边，按均衡列带展示完整横向列头表。 */
function LiveInfoTable({
  title,
  sectionKey,
  rows,
}: {
  title?: string;
  sectionKey: string;
  rows: LiveInfoRow[];
}) {
  if (rows.length === 0) return null;
  const localizedRows = rows.map((row) => {
    const label = localizeKvLabel(row.label);
    const value = localizeKvEnumValue(normalizeKvDisplayValue(label, row.value));
    return { ...row, label, value };
  });
  const bands = chunkHorizontalColumns(localizedRows, 4);
  return (
    <div style={{ marginTop: 12 }} data-live-info={sectionKey} className="infra-hkv-bands">
      {bands.map((band, bandIdx) => {
        const singleRow: Record<string, LiveInfoRow> = {};
        const cols: ConsoleTableColumn<Record<string, LiveInfoRow>>[] = band.map((item, colIdx) => {
          const colKey = `lf_${bandIdx}_${colIdx}`;
          singleRow[colKey] = item;
          return {
            key: colKey,
            title: <span className="infra-panel-kv-attr-label">{item.label}</span>,
            width: 'auto',
            resizable: false,
            ellipsis: false,
            render: () => {
              const tag = semanticTagOfKvValue(item.label, item.value);
              const mono = isMachineValueLabel(item.label);
              const canCopy = isCopyWorthyEntry(item.label, item.value);
              return (
                <span className="cell-wrap infra-panel-kv-value-row">
                  {tag ? (
                    <SemanticTag tone={tag.tone}>{tag.text}</SemanticTag>
                  ) : mono ? (
                    <code>{item.value}</code>
                  ) : (
                    <span>{item.value}</span>
                  )}
                  {canCopy ? (
                    <CopyButton
                      className="infra-panel-kv-copy"
                      label={`复制${item.label}`}
                      value={item.value}
                      subject={item.label}
                      size="small"
                      stopPropagation
                    />
                  ) : null}
                </span>
              );
            },
          };
        });
        return (
          <ConsoleTable<Record<string, LiveInfoRow>>
            key={`${sectionKey}-band-${bandIdx}`}
            tableId={`live|info|${sectionKey}|b${bandIdx}`}
            density="compact"
            tableLayout="auto"
            search={false}
            pagination={false}
            toolbar={bandIdx === 0 && title ? <span className="infra-muted">{title}</span> : undefined}
            rowKey={() => `${sectionKey}-row-${bandIdx}`}
            data={[singleRow]}
            columns={cols}
          />
        );
      })}
    </div>
  );
}

const ResourceCloudLiveSection: React.FC<ResourceCloudLiveSectionProps> = ({
  resourceKey,
  resourceType,
  environment,
  active = true,
  selectedLocation,
  onSelectLocation,
  onContextChange,
  onNavigateResource,
  onLiveLoaded,
  onLiveGroupsReady,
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
  const [topicDetail, setTopicDetail] = useState<Record<string, unknown> | null>(null);
  const [detailName, setDetailName] = useState<string | null>(null);
  const [detailLoading, setDetailLoading] = useState(false);
  const [lastAt, setLastAt] = useState<string | null>(null);
  /** 客户端 IP / ClientId 与分区堆积表的交互式联动筛选态 */
  const [selectedClientKey, setSelectedClientKey] = useState<string | null>(null);
  /** 订阅 Topic 与分区堆积表的联动筛选态 */
  const [selectedTopicFilter, setSelectedTopicFilter] = useState<string | null>(null);
  const requestSeq = useRef(0);
  const autoPickScopeRef = useRef<string | null>(null);
  const topicDetailScopeRef = useRef<string | null>(null);
  /** AMQP 队列指标（CloudMonitor）取数状态：idle/loading/ok/miss（2026-11-30 E 项）。 */
  const [queueMetricState, setQueueMetricState] = useState<'idle' | 'loading' | 'ok' | 'miss'>('idle');
  /** 同环境多云位置（2026-11-30 用户实报 prod/qa 混用）：支持即时切换实例，按当前环境优先自动落位。 */
  const [locationCandidates, setLocationCandidates] = useState<Array<Record<string, unknown>>>([]);
  /** 选中的云位置（环境+厂商）：抽屉未选环境时也能精确取数。 */
  const [chosenLocation, setChosenLocation] = useState<CloudLiveLocationSelection | undefined>(
    () => (selectedLocation ? { environment: selectedLocation.environment, providerType: selectedLocation.providerType } : undefined),
  );
  const [resolvedContext, setResolvedContext] = useState<CloudLiveActiveContext | null>(null);
  const selectedLocEnv = selectedLocation?.environment;
  const selectedLocProvider = selectedLocation?.providerType;
  const selectedLocationRef = useRef<CloudLiveLocationSelection | undefined>(undefined);
  selectedLocationRef.current = (selectedLocEnv || selectedLocProvider)
    ? { environment: selectedLocEnv, providerType: selectedLocProvider }
    : undefined;

  useEffect(() => {
    const ext = selectedLocationRef.current;
    const normEnv = normalizeEnvKey(environment);
    const keepExt = Boolean(ext && (!normEnv || normalizeEnvKey(ext.environment) === normEnv));
    setChosenLocation(keepExt ? ext : undefined);
    setLocationCandidates([]);
    setResolvedContext(null);
    setSelectedClientKey(null);
    setSelectedTopicFilter(null);
    setDetail(null);
    setTopicDetail(null);
    setDetailName(null);
    setRows([]);
    setQueueRows([]);
    setView('groups');
    autoPickScopeRef.current = null;
    topicDetailScopeRef.current = null;
  }, [resourceKey, environment]);

  // 外部抽屉粘顶条切换实例时同步 chosenLocation（不重置 locationCandidates，做到 100% 即时联动）
  useEffect(() => {
    if (!selectedLocEnv && !selectedLocProvider) return;
    setChosenLocation((prev) => {
      if (prev?.environment === selectedLocEnv && prev?.providerType === selectedLocProvider) {
        return prev;
      }
      return { environment: selectedLocEnv, providerType: selectedLocProvider };
    });
  }, [selectedLocEnv, selectedLocProvider]);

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
        setTopicDetail(null);
        setLastAt(null);
        setResolvedBy(null);
        return null;
      }
      if (body.available === false) {
        setHint(String(body.hint || body.code || '暂无云坐标'));
        setRows([]);
        setDetail(null);
        setTopicDetail(null);
        return null;
      }
      if (body.code) {
        setError(`${String(body.code)}${body.hint ? '：' + String(body.hint) : ''}`);
      }
      if (body.provider) {
        const loc = (body.location && typeof body.location === 'object')
          ? body.location as Record<string, unknown> : {};
        const providerStr = String(body.provider);
        const locEnv = String(
          loc.effectiveEnvironment || loc.inferredEnvironment || loc.environment || mergedParams.environment || '',
        ).trim() || undefined;
        setResolvedBy([
          `${providerStr} / ${String(body.product || '')}`,
          body.region ? String(body.region) : '',
          loc.instanceId ? String(loc.instanceId) : '',
          loc.resolvedBy === 'namespace-inferred'
            ? `按命名空间 ${String(loc.namespace || '')} 推断 ${String(loc.inferredEnvironment || '')}`
            : '',
        ].filter(Boolean).join(' · '));
        setResolvedContext({
          environment: locEnv,
          providerType: providerStr,
          providerLabel: providerLabelOf(providerStr),
          product: body.product ? String(body.product) : undefined,
          region: body.region ? String(body.region) : undefined,
          instanceName: loc.instanceName ? String(loc.instanceName) : undefined,
          instanceId: loc.instanceId ? String(loc.instanceId) : undefined,
        });
      }
      setLastAt(formatClock(Date.now()));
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

  // 云位置选项（2026-12-08）：按 effectiveEnvironment 静默归类到真实环境，按「真实环境 + 厂商」去重；
  // 彻底告别旧版「疑似登记环境写错」噪音条，直接以清晰的 [ENV] 实例名 · 厂商 胶囊呈现。
  const locationOptions = useMemo(() => {
    const grouped = new Map<string, { env: string; provider: string; names: string[]; instanceIds: string[] }>();
    for (const candidate of locationCandidates) {
      const declared = String(candidate.environment || '');
      const effective = String(candidate.effectiveEnvironment || '');
      const hint = String(candidate.environmentHint || '');
      const trueEnv = effective || hint || declared;
      const provider = String(candidate.providerType || '');
      const instance = String(candidate.instanceName || candidate.instanceId || candidate.regionId || '');
      const instanceId = String(candidate.instanceId || '');
      const key = `${trueEnv}|${provider}`;
      const existing = grouped.get(key);
      if (existing) {
        if (instance && !existing.names.includes(instance)) existing.names.push(instance);
        if (instanceId && !existing.instanceIds.includes(instanceId)) existing.instanceIds.push(instanceId);
      } else {
        grouped.set(key, {
          env: trueEnv,
          provider,
          names: instance ? [instance] : [],
          instanceIds: instanceId ? [instanceId] : [],
        });
      }
    }
    return [...grouped.entries()].map(([value, group]) => {
      const primaryName = group.names[0] || group.instanceIds[0] || providerLabelOf(group.provider);
      const displayName = `${primaryName}${group.names.length > 1 ? ` 等 ${group.names.length} 个` : ''}`;
      return {
        value,
        label: `${group.env ? `[${group.env.toUpperCase()}] ` : ''}${displayName} · ${providerLabelOf(group.provider)}`,
        instanceName: displayName,
        instanceId: group.instanceIds[0] || '',
        providerLabel: providerLabelOf(group.provider),
        environment: group.env,
        providerType: group.provider,
      };
    });
  }, [locationCandidates]);
  const visibleLocationOptions = useMemo(() => {
    const normEnv = normalizeEnvKey(environment);
    if (!normEnv) return locationOptions;
    const matched = locationOptions.filter((opt) => normalizeEnvKey(opt.environment) === normEnv);
    return matched.length > 0 ? matched : locationOptions;
  }, [locationOptions, environment]);
  const selectedLocationKey = visibleLocationOptions.find((option) => (
    normalizeEnvKey(option.environment) === normalizeEnvKey(chosenLocation?.environment || '')
    && option.providerType === (chosenLocation?.providerType || '')
  ))?.value ?? locationOptions.find((option) => (
    normalizeEnvKey(option.environment) === normalizeEnvKey(chosenLocation?.environment || '')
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

  const loadGroups = useCallback(async () => {
    setDetail(null);
    setTopicDetail(null);
    topicDetailScopeRef.current = null;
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
          raw: it,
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
        setLastAt(formatClock(Date.now()));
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
        setLastAt(formatClock(Date.now()));
        setTopicDetail(fallback);
        setDetail(fallback);
        topicDetailScopeRef.current = `${resourceKey}|${chosenLocation?.environment || environment || ''}|${chosenLocation?.providerType || ''}`;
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
  }, [isGroup, isQueue, run, loadQueueMetrics, loadSelfHostedGroup, loadSelfHostedTopic, enrichGroupView, resourceType, resourceKey, chosenLocation, environment]);

  const loadTopicDetail = useCallback(async () => {
    setDetailLoading(true);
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
            setLastAt(formatClock(Date.now()));
            setTopicDetail(fallback);
            return;
          }
        }
        setTopicDetail(body);
      }
    } finally {
      setDetailLoading(false);
    }
  }, [run, loadSelfHostedTopic]);

  const loadGroupDetail = useCallback(async (group: string) => {
    setDetailLoading(true);
    setDetailName(group);
    setSelectedClientKey(null);
    setSelectedTopicFilter(null);
    try {
      const body = await run({ operation: 'consumer-lag', groupId: group });
      if (body) setDetail(await enrichGroupView(body));
    } finally {
      setDetailLoading(false);
    }
  }, [run, enrichGroupView]);

  const inspectQueueRow = useCallback((row: QueueRow) => {
    setDetailName(row.name);
    const raw = row.raw && typeof row.raw === 'object' ? row.raw : {};
    const queueInfo: ViewMap = {
      QueueName: row.name,
      ...(row.messages ? { MessageHeapCount: row.messages } : {}),
      ...(row.consumers ? { ConsumerNum: row.consumers } : {}),
    };
    for (const key of ['VirtualHost', 'QueueType', 'Durable', 'AutoDelete', 'Exclusive', 'Policy', 'MessageRateIn', 'MessageRateOut', 'Remark']) {
      if (raw[key] !== undefined && raw[key] !== null && String(raw[key]) !== '') {
        queueInfo[key] = raw[key];
      }
    }
    const bindings = Array.isArray(raw.bindings) ? raw.bindings
      : Array.isArray(raw.Bindings) ? raw.Bindings : undefined;
    setDetail({
      available: true,
      view: {
        queueInfo,
        ...(bindings ? { bindings } : {}),
      },
      result: row.raw ?? { name: row.name, messages: row.messages, consumers: row.consumers },
    });
  }, []);

  // 选中云位置后按「环境+厂商」重取：必须在状态提交后的渲染里调用 loadGroups——
  // 在 onChange 里 setState 后立刻调 loadGroups 会闭包到旧 chosenLocation（实测仍不带参数）。
  useEffect(() => {
    if (!chosenLocation) return;
    void loadGroups();
  }, [chosenLocation, loadGroups]);

  // 多云/多环境候选到达且尚未选中时，按抽屉当前环境优先自动选中最佳实例，消灭「尚未取数」死空态。
  useEffect(() => {
    if (visibleLocationOptions.length <= 1 || chosenLocation) {
      return;
    }
    const scope = `${resourceKey}|${environment || ''}`;
    if (autoPickScopeRef.current === scope) {
      return;
    }
    autoPickScopeRef.current = scope;
    const normEnv = normalizeEnvKey(environment);
    const preferred = (normEnv
      ? visibleLocationOptions.find((opt) => normalizeEnvKey(opt.environment) === normEnv)
      : undefined) ?? visibleLocationOptions[0];
    if (preferred) {
      setChosenLocation({
        environment: preferred.environment || undefined,
        providerType: preferred.providerType || undefined,
      });
    }
  }, [visibleLocationOptions, chosenLocation, resourceKey, environment]);

  useEffect(() => {
    if (!supported || !active) return;
    void loadGroups();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [resourceKey, environment, supported, active]);

  const currentLocationScope = `${resourceKey}|${chosenLocation?.environment || environment || ''}|${chosenLocation?.providerType || ''}`;

  useEffect(() => {
    if (!supported || !active || isGroup || isQueue || view !== 'topic') return;
    if (topicDetail || topicDetailScopeRef.current === currentLocationScope) return;
    topicDetailScopeRef.current = currentLocationScope;
    void loadTopicDetail();
  }, [view, supported, active, isGroup, isQueue, topicDetail, currentLocationScope, loadTopicDetail]);

  const isTopicView = !isGroup && !isQueue && view === 'topic';
  const activeDetail = isTopicView ? topicDetail : detail;
  const activeDetailName = isTopicView ? null : detailName;
  const liveView = asView(activeDetail);
  const detailRows = activeDetail && !liveView ? flatten((activeDetail as Record<string, unknown>).result ?? activeDetail) : [];
  const activeEnvironment = chosenLocation?.environment || environment;

  const hasLiveData = Boolean(
    supported
    && !error
    && (liveView || topicDetail || detail || rows.length > 0 || queueRows.length > 0),
  );
  const subscriptionsRows = useMemo(() => objectRows(liveView?.subscriptions), [liveView]);
  const hasLiveGroupTable = Boolean(
    supported
    && !error
    && !isGroup
    && !isQueue
    && (rows.length > 0 || subscriptionsRows.length > 0),
  );
  useEffect(() => {
    onLiveLoaded?.(hasLiveData);
  }, [hasLiveData, onLiveLoaded]);
  useEffect(() => {
    onLiveGroupsReady?.(hasLiveGroupTable);
  }, [hasLiveGroupTable, onLiveGroupsReady]);
  useEffect(() => {
    if (!supported) {
      onContextChange?.(null);
      return;
    }
    const matchedOpt = locationOptions.find((opt) => (
      normalizeEnvKey(opt.environment) === normalizeEnvKey(resolvedContext?.environment || chosenLocation?.environment || environment || '')
      && (!resolvedContext?.providerType || opt.providerType === resolvedContext.providerType)
    ));
    if (resolvedContext) {
      onContextChange?.({
        ...resolvedContext,
        instanceName: resolvedContext.instanceName || matchedOpt?.instanceName,
        instanceId: resolvedContext.instanceId || matchedOpt?.instanceId || undefined,
      });
    } else if (matchedOpt) {
      onContextChange?.({
        environment: matchedOpt.environment || undefined,
        providerType: matchedOpt.providerType || undefined,
        providerLabel: matchedOpt.providerLabel,
        instanceName: matchedOpt.instanceName,
        instanceId: matchedOpt.instanceId || undefined,
      });
    } else {
      onContextChange?.(null);
    }
  }, [supported, resolvedContext, locationOptions, chosenLocation, environment, onContextChange]);
  useEffect(() => () => {
    onLiveLoaded?.(false);
    onLiveGroupsReady?.(false);
    onContextChange?.(null);
  }, [onLiveLoaded, onLiveGroupsReady, onContextChange]);

  const memberRows = useMemo(() => objectRows(liveView?.members), [liveView]);
  const subscribedTopicRows = useMemo(() => objectRows(liveView?.subscribedTopics), [liveView]);
  const topicLagRows = useMemo(() => objectRows(liveView?.topicLag), [liveView]);
  const partitionLagRows = useMemo(() => objectRows(liveView?.partitionLag), [liveView]);
  const topicPartitionRows = useMemo(() => objectRows(liveView?.topicPartitions), [liveView]);

  const filteredPartitionLagRows = useMemo(() => {
    return partitionLagRows.filter((row) => {
      if (selectedTopicFilter && String(row.TopicName ?? '') !== selectedTopicFilter) {
        return false;
      }
      if (selectedClientKey && !matchClientRow(row, selectedClientKey)) {
        return false;
      }
      return true;
    });
  }, [partitionLagRows, selectedClientKey, selectedTopicFilter]);

  const maxSubscriptionLag = useMemo(
    () => subscriptionsRows.reduce((m, r) => Math.max(m, toFiniteNumber(r.ConsumerLag) ?? 0), 0),
    [subscriptionsRows],
  );
  const maxTopicLag = useMemo(
    () => topicLagRows.reduce((m, r) => Math.max(m, toFiniteNumber(r.ConsumerLag) ?? toFiniteNumber(r.ReadyCount) ?? 0), 0),
    [topicLagRows],
  );
  const maxPartitionLag = useMemo(
    () => partitionLagRows.reduce((m, r) => Math.max(m, toFiniteNumber(r.ConsumerLag) ?? 0), 0),
    [partitionLagRows],
  );

  const activeClientRowKey = useMemo(() => {
    if (!selectedClientKey) return null;
    const matched = memberRows.find((r) => matchClientRow(r, selectedClientKey));
    return matched ? clientRowIdentity(matched) : null;
  }, [memberRows, selectedClientKey]);

  const kpiItems = useMemo(() => {
    const items: Array<{ key: string; label: string; value: string; tone?: 'ok' | 'warn' | 'err' }> = [];
    const topicInfo = (liveView?.topicInfo && typeof liveView.topicInfo === 'object')
      ? liveView.topicInfo as ViewMap : null;
    const groupInfo = (liveView?.groupInfo && typeof liveView.groupInfo === 'object')
      ? liveView.groupInfo as ViewMap : null;

    if (isQueue) {
      if (queueRows.length > 0) {
        items.push({ key: 'queues', label: '队列数', value: String(queueRows.length) });
        const totalMsg = queueRows.reduce((sum, r) => sum + (toFiniteNumber(r.messages) ?? 0), 0);
        const hasMsg = queueRows.some((r) => toFiniteNumber(r.messages) !== null);
        if (hasMsg) {
          items.push({
            key: 'messages',
            label: '队列消息',
            value: totalMsg.toLocaleString('zh-CN'),
            tone: totalMsg === 0 ? 'ok' : (totalMsg >= 1000 ? 'err' : 'warn'),
          });
        }
        const totalConsumers = queueRows.reduce((sum, r) => sum + (toFiniteNumber(r.consumers) ?? 0), 0);
        const hasConsumers = queueRows.some((r) => toFiniteNumber(r.consumers) !== null);
        if (hasConsumers) {
          items.push({
            key: 'consumers',
            label: '在线消费者',
            value: String(totalConsumers),
            tone: totalConsumers > 0 ? 'ok' : 'warn',
          });
        }
      }
      return items;
    }

    const partCount = topicPartitionRows.length
      || partitionLagRows.length
      || toFiniteNumber(topicInfo?.PartitionNum ?? topicInfo?.QueueNum ?? groupInfo?.TotalPartition);
    if (partCount !== null && partCount > 0) {
      items.push({ key: 'partitions', label: '分区/队列数', value: String(partCount) });
    }

    if (isGroup || activeDetailName) {
      const topicCount = topicLagRows.length
        || subscribedTopicRows.length
        || toFiniteNumber(groupInfo?.TotalTopic);
      if (topicCount !== null && topicCount > 0) {
        items.push({ key: 'topics', label: '订阅 Topic', value: String(topicCount) });
      }
    } else {
      const groupCount = subscriptionsRows.length
        || rows.length
        || toFiniteNumber(topicInfo?.SubscriptionCount);
      if (groupCount !== null) {
        items.push({ key: 'groups', label: '消费组数', value: String(groupCount) });
      }
    }

    const onlineCount = memberRows.length
      || toFiniteNumber(groupInfo?.memberCount ?? groupInfo?.ConsumerNum);
    if (onlineCount !== null && (isGroup || activeDetailName || onlineCount > 0)) {
      items.push({
        key: 'online',
        label: '在线实例 IP',
        value: String(onlineCount),
        tone: onlineCount > 0 ? 'ok' : 'warn',
      });
    }

    const explicitLag = toFiniteNumber(
      groupInfo?.TotalLag ?? groupInfo?.ConsumerLag ?? groupInfo?.TotalReadyCount,
    );
    const derivedLag = (() => {
      if (explicitLag !== null) return explicitLag;
      if (topicLagRows.length > 0) {
        return topicLagRows.reduce((s, r) => s + (toFiniteNumber(r.ConsumerLag ?? r.ReadyCount) ?? 0), 0);
      }
      if (partitionLagRows.length > 0) {
        return partitionLagRows.reduce((s, r) => s + (toFiniteNumber(r.ConsumerLag) ?? 0), 0);
      }
      if (subscriptionsRows.length > 0) {
        return subscriptionsRows.reduce((s, r) => s + (toFiniteNumber(r.ConsumerLag) ?? 0), 0);
      }
      return null;
    })();
    if (derivedLag !== null) {
      items.push({
        key: 'lag',
        label: '总堆积量',
        value: derivedLag.toLocaleString('zh-CN'),
        tone: derivedLag === 0 ? 'ok' : (derivedLag >= 1000 ? 'err' : 'warn'),
      });
    }

    const rawState = String(groupInfo?.State ?? groupInfo?.state ?? '').trim();
    if (rawState) {
      const low = rawState.toLowerCase();
      const stateTone: 'ok' | 'warn' | 'err' = (low === 'stable' || low === 'running')
        ? 'ok'
        : (low === 'dead' ? 'err' : 'warn');
      items.push({
        key: 'state',
        label: '消费状态',
        value: fieldValue('State', rawState),
        tone: stateTone,
      });
    }
    return items;
  }, [
    isQueue, isGroup, activeDetailName, liveView, queueRows, rows,
    topicPartitionRows, partitionLagRows, topicLagRows, subscribedTopicRows,
    subscriptionsRows, memberRows,
  ]);

  if (!supported) return null;

  const showKpiStrip = kpiItems.length >= 2;
  const singleKpiBadge = kpiItems.length === 1 ? kpiItems[0] : null;
  const kpiCoveredKeys = (() => {
    if (!showKpiStrip) return new Set<string>();
    const covered = new Set<string>();
    const kpiIds = new Set(kpiItems.map((i) => i.key));
    if (kpiIds.has('online')) {
      covered.add('ConsumerNum');
      covered.add('memberCount');
    }
    if (kpiIds.has('lag')) {
      covered.add('ConsumerLag');
      covered.add('TotalLag');
      covered.add('TotalReadyCount');
    }
    if (kpiIds.has('state')) {
      covered.add('State');
      covered.add('state');
    }
    if (kpiIds.has('partitions')) {
      covered.add('PartitionNum');
      covered.add('QueueNum');
      covered.add('TotalPartition');
    }
    if (kpiIds.has('topics')) {
      covered.add('TotalTopic');
    }
    if (kpiIds.has('groups')) {
      covered.add('SubscriptionCount');
    }
    return covered;
  })();

  const renderInfoTable = (
    title: string,
    sectionKey: string,
    info: ViewMap | null | undefined,
    dedupWithKpi = false,
  ) => {
    if (!info) return null;
    const infoRows: LiveInfoRow[] = Object.entries(info)
      .filter(([k, v]) => (
        v !== null
        && v !== undefined
        && String(v) !== ''
        && fieldLabel(k) !== ''
        && !(dedupWithKpi && kpiCoveredKeys.has(k))
      ))
      .map(([k, v]) => ({
        key: k,
        label: fieldLabel(k),
        value: normalizeKvDisplayValue(fieldLabel(k), fieldValue(k, v)),
      }));
    if (infoRows.length === 0) return null;
    return <LiveInfoTable title={title} sectionKey={sectionKey} rows={infoRows} />;
  };

  // 同一张「Topic 堆积」表要同时承载两类产品：Kafka 回分区数/堆积量，RocketMQ5 回
  // 待消费/在途/投递耗时——列按本批行实际有的键裁剪，避免整列空白。
  const presentColumns = (rows: ViewMap[], cols: { title: string; key: string; align?: 'right' }[]) =>
    cols.filter((c) => rows.some((r) => r[c.key] !== undefined && r[c.key] !== null && String(r[c.key]) !== ''));

  const handleSelectCloudLocation = (next: CloudLiveLocationSelection) => {
    setChosenLocation(next);
    onSelectLocation?.(next);
  };

  // 子表渲染收敛到模块级 LiveChildTable（单一实现）：每表自持页码/检索词，
  // 不再共用父组件的一份 childPage（翻一张表会连带其它表跳页的操作 bug）。

  return (
    <div className="infra-card" data-panel="cloud-live" style={{ marginTop: 12 }}>
      <div className="infra-card-head">
        <Space size={8} wrap>
          <span className="infra-card-title">实时（云 OpenAPI）</span>
          {singleKpiBadge ? (
            <span className="infra-cloud-head-count" data-note="cloud-live-head-count">
              {singleKpiBadge.label}
              <strong>{singleKpiBadge.value}</strong>
            </span>
          ) : null}
          {resolvedBy ? <SemanticTag tone="neutral">{resolvedBy}</SemanticTag> : null}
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
              onClick={() => {
                if (isTopicView) {
                  setTopicDetail(null);
                  topicDetailScopeRef.current = null;
                  void loadTopicDetail();
                } else {
                  setDetail(null);
                  setTopicDetail(null);
                  topicDetailScopeRef.current = null;
                  void loadGroups();
                }
              }}
            >
              {loading ? '刷新中…' : '刷新'}
            </Button>
          </Tooltip>
        </Space>
      </div>

      {locationOptions.length > 1 && visibleLocationOptions.length > 1 ? (
        visibleLocationOptions.length <= 4 ? (
          <div className="infra-cloud-instance-bar" role="radiogroup" aria-label="选择云实例">
            <span className="infra-muted">实例切换：</span>
            <div className="infra-cloud-instance-pills">
              {visibleLocationOptions.map((opt) => {
                const isSelected = opt.value === selectedLocationKey;
                const envTone = envToneOf(opt.environment);
                return (
                  <button
                    key={opt.value}
                    type="button"
                    role="radio"
                    aria-checked={isSelected}
                    className={`infra-cloud-instance-pill${isSelected ? ' is-active' : ''}`}
                    title={opt.label}
                    onClick={() => handleSelectCloudLocation({
                      environment: opt.environment || undefined,
                      providerType: opt.providerType || undefined,
                    })}
                  >
                    {opt.environment ? (
                      <span className={`infra-env-mini is-${envTone}`}>
                        {opt.environment.toUpperCase()}
                      </span>
                    ) : null}
                    <span className="infra-cloud-instance-name">{opt.instanceName}</span>
                    <span className="infra-cloud-instance-provider">{opt.providerLabel}</span>
                  </button>
                );
              })}
            </div>
          </div>
        ) : (
          <Space size={8} wrap style={{ marginBottom: 8 }}>
            <span className="infra-muted">云位置（选择后取该实例数据）：</span>
            <Select
              size="small"
              data-note="cloud-location-select"
              style={{ minWidth: 260, maxWidth: 460, width: '100%' }}
              placeholder="选择云实例"
              value={selectedLocationKey}
              options={visibleLocationOptions}
              onChange={(value: string) => {
                const option = visibleLocationOptions.find((item) => item.value === value);
                if (!option) return;
                handleSelectCloudLocation({
                  environment: option.environment || undefined,
                  providerType: option.providerType || undefined,
                });
              }}
            />
          </Space>
        )
      ) : null}

      {hint && !chosenLocation ? <Alert type="info" showIcon message={hint} /> : null}
      {!lastAt && hint && !loading && !chosenLocation ? (
        <div className="infra-muted" data-note="cloud-live-not-loaded" style={{ marginTop: 6 }}>
          尚未取数：选择云位置后显示该实例的实时数据
        </div>
      ) : null}
      {error ? <Alert type="error" showIcon message={error} /> : null}

      {showKpiStrip ? (
        <div className="infra-cloud-kpi-bar" role="region" aria-label="实时关键指标">
          {kpiItems.map((item) => (
            <div key={item.key} className={`infra-cloud-kpi-item${item.tone ? ` is-${item.tone}` : ''}`}>
              <span className="infra-cloud-kpi-label">{item.label}</span>
              <span className="infra-cloud-kpi-value">
                {item.tone ? <StatusDot tone={item.tone} spacing={false} /> : null}
                <span>{item.value}</span>
              </span>
            </div>
          ))}
        </div>
      ) : null}

      {isQueue ? (
        loading && queueRows.length === 0 ? <PanelSkeleton rows={3} /> : (
          <LiveQueueList
            rows={queueRows}
            activeName={activeDetailName}
            onSelectQueue={inspectQueueRow}
            onNavigateQueue={onNavigateResource
              ? (name) => onNavigateResource({ keyword: name, resourceType: 'QUEUE', environment: activeEnvironment })
              : undefined}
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
        loading && rows.length === 0 ? <PanelSkeleton rows={3} /> : (
          <LiveGroupList
            rows={rows}
            activeName={detailName}
            onOpenDetail={(name) => void loadGroupDetail(name)}
            onNavigateGroup={onNavigateResource
              ? (name) => onNavigateResource({ keyword: name, resourceType: 'CONSUMER_GROUP', environment: activeEnvironment })
              : undefined}
          />
        )
      ) : null}

      {detailLoading ? <PanelSkeleton rows={4} /> : null}
      {!detailLoading && liveView ? (
        <div>
          <div className="infra-cloud-detail-bar">
            <span className="infra-muted" style={{ fontWeight: 600 }}>
              {activeDetailName ? `详情 · ${activeDetailName}` : (isTopicView ? 'Topic 详情' : '详情')}
            </span>
            {!isGroup && !isQueue && activeDetailName && onNavigateResource ? (
              <Button
                type="link"
                size="small"
                onClick={() => onNavigateResource({
                  keyword: activeDetailName,
                  resourceType: 'CONSUMER_GROUP',
                  environment: activeEnvironment,
                })}
              >
                进入消费组详情 →
              </Button>
            ) : null}
            {isQueue && activeDetailName && onNavigateResource ? (
              <Button
                type="link"
                size="small"
                onClick={() => onNavigateResource({
                  keyword: activeDetailName,
                  resourceType: 'QUEUE',
                  environment: activeEnvironment,
                })}
              >
                进入队列详情 →
              </Button>
            ) : null}
          </div>
          {renderInfoTable('基础信息', 'topicInfo', liveView.topicInfo as ViewMap | undefined, true)}
          {renderInfoTable('消费进度', 'groupInfo', liveView.groupInfo as ViewMap | undefined, true)}
          {renderInfoTable('队列信息', 'queueInfo', liveView.queueInfo as ViewMap | undefined, false)}
          <LiveChildTable
            title="订阅 Group"
            rows={subscriptionsRows}
            maxLagValue={maxSubscriptionLag}
            activeRowKey={detailName}
            rowKeyOf={(row, i) => String(row.ConsumerGroup ?? `sub-${i}`)}
            onRowActivate={(row) => {
              const g = String(row.ConsumerGroup ?? '').trim();
              if (g) {
                if (isTopicView) {
                  setView('groups');
                }
                void loadGroupDetail(g);
              }
            }}
            rowAction={onNavigateResource ? {
              label: '进入消费组 →',
              onClick: (row) => {
                const g = String(row.ConsumerGroup ?? '').trim();
                if (g) {
                  onNavigateResource({
                    keyword: g,
                    resourceType: 'CONSUMER_GROUP',
                    environment: activeEnvironment,
                  });
                }
              },
            } : undefined}
            columns={[
              { title: '消费组', key: 'ConsumerGroup' },
              { title: '状态', key: 'IsOnline' },
              { title: '消费方式', key: 'ConsumeType' },
              { title: '订阅规则', key: 'SubString' },
              { title: '过滤类型', key: 'ExpressionType' },
              { title: '堆积量', key: 'ConsumerLag', align: 'right' as const },
            ]}
            sectionKey="subscriptions"
          />
          <LiveChildTable
            title="消费者实例（IP）"
            rows={memberRows}
            columns={presentColumns(memberRows, [
              { title: 'Client ID', key: 'ClientId' },
              { title: '客户端地址', key: 'ClientAddr' },
              { title: '语言', key: 'Language' },
              { title: '版本', key: 'Version' },
              { title: '消费模式', key: 'MessageModel' },
            ])}
            rowKeyOf={(row, i) => clientRowIdentity(row) || `member-${i}`}
            activeRowKey={activeClientRowKey}
            toolbarExtra={partitionLagRows.length > 0 ? (
              <span className="infra-muted">点击实例可按 IP 联动筛选下方分区堆积</span>
            ) : undefined}
            onRowActivate={(row) => {
              const id = clientRowIdentity(row);
              if (!id) return;
              setSelectedClientKey((prev) => (prev === id ? null : id));
            }}
            sectionKey="consumerInstances"
          />
          {(isGroup || detailName) && liveView.membersNote && memberRows.length === 0 ? (
            <div className="infra-muted" data-note="consumer-members-unavailable" style={{ marginTop: 6 }}>
              {String(liveView.membersNote)}
            </div>
          ) : null}
          <LiveChildTable
            title="订阅 Topic"
            rows={subscribedTopicRows}
            activeRowKey={selectedTopicFilter}
            rowKeyOf={(row, i) => String(row.TopicName ?? `sub-topic-${i}`)}
            onRowActivate={(row) => {
              const t = String(row.TopicName ?? '').trim();
              if (!t) return;
              if (partitionLagRows.length > 0) {
                setSelectedTopicFilter((prev) => (prev === t ? null : t));
              } else if (onNavigateResource) {
                onNavigateResource({ keyword: t, resourceType: 'TOPIC', environment: activeEnvironment });
              }
            }}
            rowAction={onNavigateResource ? {
              label: '进入 Topic →',
              onClick: (row) => {
                const t = String(row.TopicName ?? '').trim();
                if (t) onNavigateResource({ keyword: t, resourceType: 'TOPIC', environment: activeEnvironment });
              },
            } : undefined}
            columns={[
              { title: 'Topic', key: 'TopicName' },
              { title: 'Topic ID', key: 'TopicId' },
              { title: '分区', key: 'Partition' },
              { title: '提交位点', key: 'Offset', align: 'right' as const },
            ]}
            sectionKey="subscribedTopics"
          />
          <LiveChildTable
            title={isGroup ? '订阅 Topic（按 Topic 堆积）' : 'Topic 堆积'}
            rows={topicLagRows}
            maxLagValue={maxTopicLag}
            activeRowKey={selectedTopicFilter}
            rowKeyOf={(row, i) => String(row.TopicName ?? `topic-lag-${i}`)}
            onRowActivate={(row) => {
              const t = String(row.TopicName ?? '').trim();
              if (!t) return;
              if (partitionLagRows.length > 0) {
                setSelectedTopicFilter((prev) => (prev === t ? null : t));
              } else if (onNavigateResource) {
                onNavigateResource({ keyword: t, resourceType: 'TOPIC', environment: activeEnvironment });
              }
            }}
            rowAction={onNavigateResource ? {
              label: '进入 Topic →',
              onClick: (row) => {
                const t = String(row.TopicName ?? '').trim();
                if (t) onNavigateResource({ keyword: t, resourceType: 'TOPIC', environment: activeEnvironment });
              },
            } : undefined}
            columns={presentColumns(topicLagRows, isGroup ? [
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
            ])}
            sectionKey={isGroup ? 'groupTopics' : 'topicLag'}
          />
          {partitionLagRows.length > 0 && (selectedClientKey || selectedTopicFilter) ? (
            <div className="infra-live-filter-bar" role="status">
              <span>
                {selectedClientKey
                  ? `已按实例 IP ${extractHostIp(selectedClientKey) || selectedClientKey} 联动筛选`
                  : ''}
                {selectedClientKey && selectedTopicFilter ? ' · ' : ''}
                {selectedTopicFilter ? `Topic：${selectedTopicFilter}` : ''}
                {`（命中 ${filteredPartitionLagRows.length}/${partitionLagRows.length} 个分区）`}
              </span>
              <Button
                type="link"
                size="small"
                onClick={() => {
                  setSelectedClientKey(null);
                  setSelectedTopicFilter(null);
                }}
              >
                显示全部
              </Button>
            </div>
          ) : null}
          <LiveChildTable
            title="分区堆积"
            rows={filteredPartitionLagRows}
            maxLagValue={maxPartitionLag}
            onCellAction={(_colKey, row) => {
              const target = String(row.ClientIp ?? row.ClientId ?? '').trim();
              if (!target) return;
              setSelectedClientKey((prev) => (prev === target ? null : target));
            }}
            columns={[
              { title: 'Topic', key: 'TopicName' },
              { title: '分区', key: 'Partition', align: 'right' as const },
              { title: '最新位点', key: 'BrokerOffset', align: 'right' as const },
              { title: '提交位点', key: 'ConsumerOffset', align: 'right' as const },
              { title: '堆积量', key: 'ConsumerLag', align: 'right' as const },
              { title: '客户端', key: 'ClientId' },
              { title: '客户端地址', key: 'ClientIp' },
            ]}
            sectionKey="partitionLag"
          />
          <LiveChildTable
            title="分区位点"
            rows={topicPartitionRows}
            columns={[
              { title: 'Topic', key: 'TopicName' },
              { title: '分区', key: 'Partition', align: 'right' as const },
              { title: '最小位点', key: 'MinOffset', align: 'right' as const },
              { title: '最大位点', key: 'MaxOffset', align: 'right' as const },
              { title: '消息数', key: 'MessageCount', align: 'right' as const },
              { title: '最后更新', key: 'LastUpdateTimestamp' },
            ]}
            sectionKey="topicPartitions"
          />
          {liveView.subscriptionsNote
            ? <Alert style={{ marginTop: 8 }} type="info" showIcon message={String(liveView.subscriptionsNote)} />
            : null}
        </div>
      ) : null}
      {!detailLoading && !liveView && detailRows.length > 0 ? (
        <LiveInfoTable
          title={activeDetailName ? `详情 · ${activeDetailName}` : '实时详情'}
          sectionKey="rawDetail"
          rows={detailRows.slice(0, 32).map((kv, i) => ({
            key: `${kv.k}-${i}`,
            label: fieldLabel(kv.k) || kv.k,
            value: normalizeKvDisplayValue(fieldLabel(kv.k) || kv.k, fieldValue(kv.k, kv.v)),
          }))}
        />
      ) : null}
      {!detailLoading && !error && activeDetail && detailRows.length === 0 && !liveView ? (
        <EmptyState compact hint="云侧返回了空结构（不是加载失败）">暂无位点数据</EmptyState>
      ) : null}
      {activeDetail && activeDetail.result ? (
        /* 2026-12-02 折叠块单源：裸 details（内联样式版）收进 FoldSection。 */
        <FoldSection
          dataNote="cloud-raw-result"
          style={{ marginTop: 10 }}
          summary="原始返回（未映射字段也在这里，排障用）"
        >
          <pre style={{ maxHeight: 220, overflow: 'auto', fontSize: 12, marginTop: 6 }}>
            {JSON.stringify(activeDetail.result, null, 2)}
          </pre>
        </FoldSection>
      ) : null}
    </div>
  );
};

export { ResourceCloudLiveSection };
export default ResourceCloudLiveSection;
