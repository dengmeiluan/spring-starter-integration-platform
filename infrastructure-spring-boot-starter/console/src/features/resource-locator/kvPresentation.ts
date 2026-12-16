/**
 * 2026-12-08：抽屉元信息 / 云实时属性表统一展示纯函数层。
 *
 * 职责单一、零 DOM/React 依赖，供 ResourceDetailPanels、ResourceCloudLiveSection 与
 * ResourceLocatorPage 共享，避免各处散落复制白名单、哨兵清洗与环境色阶映射：
 * - 哨兵时间值清洗（-1 / 0 / 空串 → '—'）；
 * - 堆积全 0 折线抑制（消除 0 旁无意义蓝线）；
 * - 智能复制白名单（只给真实标识/坐标挂复制钮，禁用纯计数/布尔/时长噪音）；
 * - KPI 关键指标自动提取（最多 5 项，≥2 项时独立为顶部紧凑 KPI 指标带）；
 * - 离散布尔/枚举/状态值语义徽标分档 + 环境色阶归一。
 */

import { EMPTY_VALUE } from '../../utils/emptyValue.ts';

export type KvEnvTone = 'prod' | 'uat' | 'qa' | 'dev' | 'other';
export type KvSemanticTone = 'success' | 'warning' | 'error' | 'info' | 'neutral';

export interface KvPanelEntryLike {
  label: string;
  value: string;
  hint?: string | null;
  state?: 'OK' | 'WARN' | 'ERROR' | 'NEUTRAL';
}

const DURATION_LABEL_PATTERN = /耗时|时长|间隔|ttl|timeout|retention|过期|保留/i;
const TIMESTAMP_LABEL_PATTERN = /时间|时刻|更新|创建|最近|最后|timestamp|time$|at$/i;

const PURE_NUMBER_PATTERN = /^-?\d[\d,]*(?:\.\d+)?$/;
const SHORT_UNIT_VALUE_PATTERN = /^\d+(?:\.\d+)?\s*(?:小时|分钟|秒|天|ms|s|m|h|B|KiB|MiB|GiB|TiB|PiB|个|条|次|%)$/i;
const TRIVIAL_NON_COPY_VALUE_PATTERN = /^(?:是|否|true|false|yes|no|on|off|已开启|已关闭|在线|离线|健康|正常|异常|稳定|空闲|运行中|顺序消息|普通消息|延时消息|事务消息|集群消费|广播消费|固定间隔重试|并发消费|顺序消费|稳定（Stable）|空闲（Empty）|无成员（Dead）|推送（PUSH）|拉取（PULL）|顺序（Orderly）|并发（Concurrent）)$/i;

const NON_COPY_LABEL_SUFFIX = /(?:数|量|率|占比|状态|模式|开启|策略|时长|耗时|间隔|顺序|类型)$/;
const COPY_WORTHY_LABEL_PATTERN = /topic|消费组|group|实例\s*id|实例名|实例|(^|\b)id($|\b)|endpoint|host|addr(ess)?|uri|url|地址|接入点|节点|名称|描述|备注|remark|note|表名|库名|schema|路径|path|data\s*id|namespace|命名空间|key|索引|index|版本|version|vhost|虚拟主机|死信|订阅规则|client|member|region|地域|集群|cluster|broker|队列名|queue\s*name|交换机|exchange/i;

const MACHINE_VALUE_LABEL_PATTERN = /topic|消费组|group|实例\s*id|(^|\b)id($|\b)|endpoint|uri|url|host|addr(ess)?|node|version|版本|地址|节点|接入点|路径|path|namespace|data\s*id|vhost|client|member|region|死信|broker|key|表名|库名|schema|索引|队列名/i;

const KPI_LABEL_PATTERN = /^(?:队列数|读写队列数|分区数|副本数|关联消费组数|订阅\s*Group\s*数|在线消费组数|消费组数|在线消费者数|在线客户端数|消费总堆积|总堆积|最大分区堆积|消费健康|消费状态|TPS|估算行数|行数|表数量|数据大小|索引大小|总大小|数据体量|索引体量|文档数|分片数|主分片数|副本分片数|存储大小|键总数|内存占用)$/i;
const KPI_CONTAINS_PATTERN = /队列数|分区数|副本数|消费组数|消费者数|客户端数|总堆积|消费健康|估算行数|表数量|数据大小|索引大小|数据体量|索引体量|总大小|\bTPS\b/i;

export const MAX_PANEL_KPI_ITEMS = 5;

/** 常见云 OpenAPI / 中间件英文原始属性键 → 统一中文列头映射（消灭直出 createTime/instanceId/regionId）。 */
const RAW_FIELD_LABEL_MAP: Record<string, string> = {
  topic: 'Topic',
  topicname: 'Topic',
  topicid: 'Topic ID',
  topictype: '消息类型',
  messagetype: '消息类型',
  instanceid: '实例 ID',
  instancename: '实例名称',
  regionid: '地域',
  region: '地域',
  status: '状态',
  state: '状态',
  remark: '备注',
  note: '备注',
  description: '描述',
  createtime: '创建时间',
  createdtime: '创建时间',
  createdat: '创建时间',
  updatetime: '更新时间',
  updatedtime: '更新时间',
  updatedat: '更新时间',
  lastupdatetime: '最后更新时间',
  lastconsumetimestamp: '最后消费时间',
  queuenum: '队列数',
  partitionnum: '分区数',
  partitioncount: '分区数',
  replicanum: '副本数',
  msgttl: '消息保留时长',
  retentionhours: '保留时长',
  subscriptioncount: '订阅 Group 数',
  consumergroup: '消费组',
  consumergroupname: '消费组',
  groupname: '消费组',
  consumemodel: '消费模式',
  messagemodel: '消费模式',
  consumetype: '消费方式',
  consumeenable: '消费开启',
  consumemessageorderly: '顺序消费',
  consumernum: '在线消费者数',
  isonline: '在线状态',
  substring: '订阅规则',
  expressiontype: '过滤类型',
  consumerlag: '堆积量',
  totallag: '总堆积量',
  maxretrytimes: '最大重试次数',
  retrypolicy: '重试策略',
  retryinterval: '重试间隔',
  fixedintervalretrytime: '重试间隔（分）',
  deadlettertargettopic: '死信 Topic',
  deliveryordertype: '投递顺序',
  litetopicexpiration: 'Lite Topic 过期',
  maxsendtps: '最大发送 TPS',
  maxreceivetps: '最大接收 TPS',
  tps: 'TPS',
  virtualhost: 'VHost',
  vhost: 'VHost',
  queuetype: '队列类型',
  durable: '持久化',
  autodelete: '自动删除',
  exclusive: '独占',
  policy: '策略',
  brokeroffset: '最新位点',
  consumeroffset: '提交位点',
  minoffset: '最小位点',
  maxoffset: '最大位点',
  messagecount: '消息数',
  clientid: 'Client ID',
  clientip: '客户端地址',
  memberid: 'Member ID',
  endpoint: '接入点',
  protocol: '分配策略',
  engine: '引擎',
  collation: '排序规则',
  tablecomment: '表注释',
  autoincrement: '自增值',
  tablerows: '估算行数',
  datalength: '数据大小',
  indexlength: '索引大小',
};

const RAW_ENUM_VALUE_MAP: Record<string, string> = {
  RUNNING: '运行中',
  ACTIVE: '正常',
  NORMAL: '普通消息',
  FIFO: '顺序消息',
  DELAY: '延时消息',
  TRANSACTION: '事务消息',
  CLUSTERING: '集群消费',
  BROADCASTING: '广播消费',
  PUSH: '推送（PUSH）',
  PULL: '拉取（PULL）',
  EXPONENTIAL: '指数退避',
  FIXED: '固定间隔',
  FixedRetryPolicy: '固定间隔重试',
  Orderly: '顺序（Orderly）',
  Concurrent: '并发（Concurrent）',
  STABLE: '稳定（Stable）',
  Stable: '稳定（Stable）',
  DEAD: '无成员（Dead）',
  Dead: '无成员（Dead）',
  EMPTY: '空闲（Empty）',
  Empty: '空闲（Empty）',
  PREPARING_REBALANCE: '重平衡中（Preparing）',
  PreparingRebalance: '重平衡中（Preparing）',
  true: '是',
  false: '否',
};

/** 英文原始属性名 → 统一中文列头（已为中文则原样返回）。 */
export function localizeKvLabel(rawLabel: string): string {
  const trimmed = (rawLabel || '').trim();
  if (!trimmed) return rawLabel;
  const compactKey = trimmed.replace(/[\s_-]+/g, '').toLowerCase();
  return RAW_FIELD_LABEL_MAP[compactKey] ?? trimmed;
}

/** 原始英文枚举码 → 中文可读展示文案（普通值原样返回）。 */
export function localizeKvEnumValue(rawValue: string): string {
  const trimmed = (rawValue || '').trim();
  if (!trimmed || trimmed === EMPTY_VALUE) return trimmed || EMPTY_VALUE;
  return RAW_ENUM_VALUE_MAP[trimmed] ?? trimmed;
}

/**
 * 将 N 个属性按横向列头表格均衡分组：每行最多 maxPerBand 列（默认 4 列），
 * 避免 10+ 列挤成细条或出现孤立 1 列尾行（如 8 列 → 4+4，7 列 → 4+3，6 列 → 3+3）。
 */
export function chunkHorizontalColumns<T>(items: readonly T[], maxPerBand = 4): T[][] {
  const n = items.length;
  if (n === 0) return [];
  const cap = Math.max(1, maxPerBand);
  if (n <= cap) return [[...items]];
  const bandCount = Math.ceil(n / cap);
  const base = Math.floor(n / bandCount);
  const rem = n % bandCount;
  const result: T[][] = [];
  let cursor = 0;
  for (let i = 0; i < bandCount; i += 1) {
    const size = base + (i < rem ? 1 : 0);
    result.push(items.slice(cursor, cursor + size));
    cursor += size;
  }
  return result;
}

/** 归一化环境键：prd/production → prod，便于跨接口统一环境判断。 */
export function normalizeDrawerEnvKey(env?: string | null): string {
  const s = (env || '').trim().toLowerCase();
  if (!s) return '';
  if (s === 'prd' || s === 'production' || s === 'prod') return 'prod';
  return s;
}

/** 环境语义色阶：生产红（强警示只读）、UAT 琥珀、QA 钴蓝、DEV 中性。 */
export function envToneOf(env?: string | null): KvEnvTone {
  const norm = normalizeDrawerEnvKey(env);
  if (norm === 'prod') return 'prod';
  if (norm === 'uat' || norm === 'staging' || norm === 'pre') return 'uat';
  if (norm === 'qa' || norm === 'test' || norm === 'sit') return 'qa';
  if (norm === 'dev' || norm === 'local') return 'dev';
  return 'other';
}

/** 标题栏/控制条环境文案。 */
export function envBadgeText(env?: string | null): string {
  const raw = (env || '').trim();
  const norm = normalizeDrawerEnvKey(raw);
  if (!norm) return '全部';
  if (norm === 'prod') return '生产 PROD';
  if (norm === 'uat') return 'UAT';
  if (norm === 'qa') return 'QA';
  if (norm === 'dev') return 'DEV';
  return raw.toUpperCase();
}

/** 清洗 KV 展示值：时间戳哨兵（-1 / 0 / 1970 起点）与空值统一转为 '—'。 */
export function normalizeKvDisplayValue(label: string, raw: unknown): string {
  if (raw === null || raw === undefined) {
    return EMPTY_VALUE;
  }
  const text = String(raw).trim();
  if (!text || text === '-' || text === EMPTY_VALUE) {
    return EMPTY_VALUE;
  }
  const isTimeLabel = TIMESTAMP_LABEL_PATTERN.test(label || '') && !DURATION_LABEL_PATTERN.test(label || '');
  if (isTimeLabel) {
    if (text === '-1' || text === '0' || text === '-1ms' || text.startsWith('1970-01-01 00:00:00')) {
      return EMPTY_VALUE;
    }
  }
  // 云 OpenAPI 常见「无记录/未配置」哨兵 -1（例如 LastUpdateTime / LiteTopicExpiration）
  if (text === '-1' && /时间|更新|创建|消费|过期|time|timestamp|expiration|offset/i.test(label || '')) {
    return EMPTY_VALUE;
  }
  return text;
}

/** 堆积趋势图渲染门禁：至少 2 点且存在正值（全 0 静默不画，消灭无意义水平蓝线）。 */
export function shouldRenderSparkline(values: readonly number[]): boolean {
  if (!Array.isArray(values) || values.length < 2) {
    return false;
  }
  return Math.max(...values) > 0;
}

/** 智能复制白名单：仅对真实标识/坐标/描述提供复制按钮，屏蔽纯计数、布尔与短时长噪音。 */
export function isCopyWorthyEntry(label: string, value: string | null | undefined): boolean {
  const trimmed = (value ?? '').trim();
  if (!trimmed || trimmed === EMPTY_VALUE || trimmed === '-') {
    return false;
  }
  if (PURE_NUMBER_PATTERN.test(trimmed)) {
    return false;
  }
  if (TRIVIAL_NON_COPY_VALUE_PATTERN.test(trimmed)) {
    return false;
  }
  if (SHORT_UNIT_VALUE_PATTERN.test(trimmed)) {
    return false;
  }
  const cleanLabel = (label || '').trim();
  if (NON_COPY_LABEL_SUFFIX.test(cleanLabel)) {
    return false;
  }
  if (COPY_WORTHY_LABEL_PATTERN.test(cleanLabel)) {
    return true;
  }
  // 兜底识别典型机器坐标/长标识（URI、host:port、云实例 ID 等）
  if (/^[a-z]+:\/\//i.test(trimmed) || /^[\w.-]+:\d{2,5}$/.test(trimmed)) {
    return true;
  }
  return false;
}

/** 是否机器标识字段（等宽 code 展示）。 */
export function isMachineValueLabel(label: string): boolean {
  const clean = (label || '').trim();
  if (!clean || NON_COPY_LABEL_SUFFIX.test(clean)) {
    return false;
  }
  return MACHINE_VALUE_LABEL_PATTERN.test(clean);
}

/** 离散布尔/枚举/健康态值的语义徽标映射，普通文本与标识返回 null。 */
export function semanticTagOfKvValue(
  label: string,
  value: string,
): { text: string; tone: KvSemanticTone } | null {
  const text = (value || '').trim();
  if (!text || text === EMPTY_VALUE) {
    return null;
  }
  if (text === '是' || text === '已开启' || text === '在线') {
    return { text, tone: 'success' };
  }
  if (text === '否' || text === '已关闭' || text === '离线') {
    const warnWhenOff = /消费开启|在线|启用|健康|同步/.test(label || '');
    return { text, tone: warnWhenOff ? 'warning' : 'neutral' };
  }
  if (/^(?:健康|正常|运行中|RUNNING|ACTIVE|稳定（Stable）|Stable)$/i.test(text)) {
    return { text: localizeKvEnumValue(text), tone: 'success' };
  }
  if (/^(?:无成员（Dead）|Dead|异常|失败|阻塞)$/i.test(text)) {
    return { text, tone: 'error' };
  }
  if (/^(?:空闲（Empty）|Empty|重平衡中（Preparing）|降级|告警|部分离线)$/i.test(text)) {
    return { text, tone: 'warning' };
  }
  if (/^(?:集群消费|广播消费|顺序消息|普通消息|延时消息|事务消息|FIFO|NORMAL|DELAY|TRANSACTION|固定间隔重试|指数退避|EXPONENTIAL|固定间隔|推送（PUSH）|拉取（PULL）|顺序（Orderly）|并发（Concurrent）|按范围（range）|轮询（roundrobin）|协作粘性（cooperative-sticky）)$/.test(text)) {
    return { text: localizeKvEnumValue(text), tone: 'neutral' };
  }
  return null;
}

/** 判断 KV 条目是否适合提炼为顶部紧凑 KPI 指标项。 */
function isKpiCandidate(label: string, displayValue: string): boolean {
  if (!label || displayValue.length > 24) {
    return false;
  }
  if (KPI_LABEL_PATTERN.test(label.trim())) {
    return true;
  }
  return KPI_CONTAINS_PATTERN.test(label) && !isMachineValueLabel(label);
}

/**
 * 将 KV 条目拆分为「顶部紧凑 KPI 指标带（2–5 项）」与「下方标准属性表」。
 * 若命中 KPI 不足 2 项，为避免孤立单格半空卡片，全部归入标准属性表展示。
 */
export function partitionPanelKvEntries<T extends KvPanelEntryLike>(
  entries: readonly T[],
): {
  kpiEntries: Array<T & { displayValue: string }>;
  tableEntries: Array<T & { displayValue: string }>;
} {
  const normalized = entries.map((entry) => {
    const localizedLabel = localizeKvLabel(entry.label);
    const cleaned = normalizeKvDisplayValue(localizedLabel, entry.value);
    return {
      ...entry,
      label: localizedLabel,
      displayValue: localizeKvEnumValue(cleaned),
    };
  });
  const candidates: Array<T & { displayValue: string }> = [];
  const rest: Array<T & { displayValue: string }> = [];
  for (const item of normalized) {
    if (candidates.length < MAX_PANEL_KPI_ITEMS && isKpiCandidate(item.label, item.displayValue)) {
      candidates.push(item);
    } else {
      rest.push(item);
    }
  }
  if (candidates.length < 2) {
    return { kpiEntries: [], tableEntries: normalized };
  }
  return { kpiEntries: candidates, tableEntries: rest };
}
