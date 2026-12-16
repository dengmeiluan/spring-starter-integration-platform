import request, { LONG_TASK_CONFIG } from './request';

/**
 * 统一基础设施安全审计 API（UI 页面操作 + WS + AI-Agent MCP 全通道同一底座）。
 *
 * <p>拦截器已解包 `{ code, data }` 信封，本模块只读一层；读接口统一 `suppressGlobalError`，
 * 由面板自有失败态呈现，避免全局 toast 与页内告警双弹。CSV 导出走 `responseType: 'text'`
 * 与 `LONG_TASK_CONFIG`（180s 预算 + 可取消 signal）。</p>
 */

export type SecurityAuditChannel = 'UI' | 'MCP' | 'WS' | 'SYSTEM';
export type SecurityAuditActorType = 'HUMAN' | 'AI_AGENT' | 'MACHINE';
export type SecurityAuditDomain =
  | 'CONNECTIONS'
  | 'RESOURCES'
  | 'CONFIG_CENTER'
  | 'DBX_EXPORT'
  | 'MCP_ACCESS'
  | 'PLATFORM_LINKS'
  | 'SECURITY';
export type SecurityAuditOutcome = 'SUCCESS' | 'DENIED' | 'FAILED' | 'CANCELLED';
export type SecurityAuditRiskLevel = 'LOW' | 'MEDIUM' | 'HIGH' | 'CRITICAL';

export interface SecurityAuditRecord {
  id: string;
  occurredAt: number;
  channel: SecurityAuditChannel | string;
  actorType: SecurityAuditActorType | string;
  actorId?: string | null;
  actorName?: string | null;
  actorOwner?: string | null;
  keyId?: string | null;
  domain: SecurityAuditDomain | string;
  module?: string | null;
  action: string;
  resource?: string | null;
  environment?: string | null;
  method?: string | null;
  path?: string | null;
  outcome: SecurityAuditOutcome | string;
  riskLevel: SecurityAuditRiskLevel | string;
  guardTriggered?: string | null;
  clientIp?: string | null;
  remoteIp?: string | null;
  /** 服务端基于 XFF 与直连 remoteIp 比对认定的疑似伪造转发头标记。 */
  xffSpoofSuspected?: boolean;
  requestId?: string | null;
  durationMs: number;
  credentialScope?: string | null;
  argsDigest?: string | null;
  errorCode?: string | null;
  errorSummary?: string | null;
  integrityHash?: string | null;
}

export interface SecurityAuditTopActor {
  actorName: string;
  actorOwner?: string | null;
  actorType: SecurityAuditActorType | string;
  channel?: SecurityAuditChannel | string | null;
  count: number;
  deniedCount?: number;
  highRiskCount?: number;
  lastOccurredAt?: number | null;
}

export interface SecurityAuditPage {
  records: SecurityAuditRecord[];
  total: number;
  pageNum: number;
  pageSize: number;
  source: string;
  durable: boolean;
  retentionDays: number;
  hmacEnabled: boolean;
}

export interface SecurityAuditSummary {
  total: number;
  uiCount: number;
  mcpCount: number;
  wsCount: number;
  systemCount: number;
  humanCount: number;
  aiCount: number;
  machineCount: number;
  distinctHumanCount: number;
  topActors: SecurityAuditTopActor[];
  deniedCount: number;
  failedCount: number;
  highRiskCount: number;
  prodGuardCount: number;
  hmacEnabled: boolean;
  durable: boolean;
  source: string;
  retentionDays: number;
  byDomain: Record<string, number>;
  byChannel: Record<string, number>;
}

const BASE = '/infrastructure/audit';
const quiet = { suppressGlobalError: true } as const;

const asRecords = (value: unknown): SecurityAuditRecord[] =>
  (Array.isArray(value) ? (value as SecurityAuditRecord[]) : []);

const asFiniteNumberOr = (value: unknown, fallback: number): number => {
  if (typeof value === 'number' && Number.isFinite(value)) {
    return value;
  }
  if (typeof value === 'string' && value.trim() !== '') {
    const parsed = Number(value);
    if (Number.isFinite(parsed)) {
      return parsed;
    }
  }
  return fallback;
};

const asTopActors = (value: unknown): SecurityAuditTopActor[] => {
  if (!Array.isArray(value)) {
    return [];
  }
  const result: SecurityAuditTopActor[] = [];
  for (const item of value) {
    if (!item || typeof item !== 'object') {
      continue;
    }
    const raw = item as Record<string, unknown>;
    const actorName = String(raw.actorName ?? raw.actor ?? raw.name ?? '').trim();
    if (!actorName) {
      continue;
    }
    const ownerRaw = raw.actorOwner ?? raw.owner;
    const actorOwner = typeof ownerRaw === 'string' && ownerRaw.trim() ? ownerRaw.trim() : null;
    const actorType = String(raw.actorType ?? raw.type ?? 'HUMAN').trim() || 'HUMAN';
    const channelRaw = raw.channel;
    const channel = typeof channelRaw === 'string' && channelRaw.trim() ? channelRaw.trim() : null;
    const count = asFiniteNumberOr(raw.totalCount ?? raw.count ?? raw.events ?? raw.total, 0);
    const deniedCount = raw.deniedCount !== undefined ? asFiniteNumberOr(raw.deniedCount, 0) : undefined;
    const highRiskCount = raw.highRiskCount !== undefined ? asFiniteNumberOr(raw.highRiskCount, 0) : undefined;
    const lastRaw = raw.lastOccurredAt ?? raw.lastAt;
    const lastOccurredAt = lastRaw !== undefined && lastRaw !== null ? asFiniteNumberOr(lastRaw, 0) : null;
    result.push({
      actorName,
      actorOwner,
      actorType,
      channel,
      count,
      deniedCount,
      highRiskCount,
      lastOccurredAt,
    });
  }
  return result;
};

const asCountMap = (value: unknown): Record<string, number> => {
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    return {};
  }
  const result: Record<string, number> = {};
  for (const [key, raw] of Object.entries(value as Record<string, unknown>)) {
    result[key] = Number(raw ?? 0);
  }
  return result;
};

export async function listSecurityAuditEvents(params: {
  pageNum?: number;
  pageSize?: number;
  channel?: string;
  actorType?: string;
  domain?: string;
  outcome?: string;
  riskLevel?: string;
  environment?: string;
  actor?: string;
  keyword?: string;
  guardOnly?: boolean;
  guardTriggered?: string;
  xffSpoofOnly?: boolean;
  from?: number;
  to?: number;
  signal?: AbortSignal;
} = {}): Promise<SecurityAuditPage> {
  const data = await request.get<unknown, Partial<SecurityAuditPage> | null>(`${BASE}/events`, {
    ...quiet,
    ...(params.signal ? { signal: params.signal } : {}),
    params: {
      ...(params.pageNum && params.pageNum > 0 ? { pageNum: params.pageNum } : {}),
      ...(params.pageSize && params.pageSize > 0 ? { pageSize: params.pageSize } : {}),
      ...(params.channel && params.channel !== 'ALL' ? { channel: params.channel } : {}),
      ...(params.actorType && params.actorType !== 'ALL' ? { actorType: params.actorType } : {}),
      ...(params.domain && params.domain !== 'ALL' ? { domain: params.domain } : {}),
      ...(params.outcome && params.outcome !== 'ALL' ? { outcome: params.outcome } : {}),
      ...(params.riskLevel && params.riskLevel !== 'ALL' ? { riskLevel: params.riskLevel } : {}),
      ...(params.environment && params.environment !== 'ALL' ? { environment: params.environment } : {}),
      ...(params.actor && params.actor.trim() ? { actor: params.actor.trim() } : {}),
      ...(params.keyword && params.keyword.trim() ? { keyword: params.keyword.trim() } : {}),
      ...(params.guardOnly ? { guardOnly: true } : {}),
      ...(params.guardTriggered && params.guardTriggered !== 'ALL' ? { guardTriggered: params.guardTriggered } : {}),
      ...(params.xffSpoofOnly ? { xffSpoofOnly: true } : {}),
      ...(typeof params.from === 'number' && Number.isFinite(params.from) ? { from: params.from } : {}),
      ...(typeof params.to === 'number' && Number.isFinite(params.to) ? { to: params.to } : {}),
    },
  });
  const body = data ?? {};
  return {
    records: asRecords(body.records),
    total: Number(body.total ?? 0),
    pageNum: Number(body.pageNum ?? params.pageNum ?? 1),
    pageSize: Number(body.pageSize ?? params.pageSize ?? 50),
    source: typeof body.source === 'string' ? body.source : 'memory',
    durable: Boolean(body.durable),
    retentionDays: Number(body.retentionDays ?? 30),
    hmacEnabled: Boolean(body.hmacEnabled),
  };
}

export async function getSecurityAuditSummary(params: {
  from?: number;
  to?: number;
  signal?: AbortSignal;
} = {}): Promise<SecurityAuditSummary> {
  const data = await request.get<unknown, Partial<SecurityAuditSummary> | null>(`${BASE}/summary`, {
    ...quiet,
    ...(params.signal ? { signal: params.signal } : {}),
    params: {
      ...(typeof params.from === 'number' && Number.isFinite(params.from) ? { from: params.from } : {}),
      ...(typeof params.to === 'number' && Number.isFinite(params.to) ? { to: params.to } : {}),
    },
  });
  const body = data ?? {};
  const uiCount = asFiniteNumberOr(body.uiCount, 0);
  const mcpCount = asFiniteNumberOr(body.mcpCount, 0);
  const wsCount = asFiniteNumberOr(body.wsCount, 0);
  const systemCount = asFiniteNumberOr(body.systemCount, 0);
  const topActors = asTopActors(body.topActors);
  return {
    total: asFiniteNumberOr(body.total, 0),
    uiCount,
    mcpCount,
    wsCount,
    systemCount,
    humanCount: asFiniteNumberOr(body.humanCount, uiCount + wsCount),
    aiCount: asFiniteNumberOr(body.aiCount, mcpCount),
    machineCount: asFiniteNumberOr(body.machineCount, systemCount),
    distinctHumanCount: asFiniteNumberOr(body.distinctHumanCount, 0),
    topActors,
    deniedCount: asFiniteNumberOr(body.deniedCount, 0),
    failedCount: asFiniteNumberOr(body.failedCount, 0),
    highRiskCount: asFiniteNumberOr(body.highRiskCount, 0),
    prodGuardCount: asFiniteNumberOr(body.prodGuardCount, 0),
    hmacEnabled: Boolean(body.hmacEnabled),
    durable: Boolean(body.durable),
    source: typeof body.source === 'string' ? body.source : 'memory',
    retentionDays: asFiniteNumberOr(body.retentionDays, 30),
    byDomain: asCountMap(body.byDomain),
    byChannel: asCountMap(body.byChannel),
  };
}

export async function exportSecurityAuditCsv(params: {
  channel?: string;
  actorType?: string;
  domain?: string;
  outcome?: string;
  riskLevel?: string;
  environment?: string;
  actor?: string;
  keyword?: string;
  guardOnly?: boolean;
  guardTriggered?: string;
  xffSpoofOnly?: boolean;
  from?: number;
  to?: number;
  limit?: number;
  signal?: AbortSignal;
} = {}): Promise<string> {
  const data = await request.get<unknown, string>(`${BASE}/export.csv`, {
    ...quiet,
    ...LONG_TASK_CONFIG,
    ...(params.signal ? { signal: params.signal } : {}),
    params: {
      ...(params.channel && params.channel !== 'ALL' ? { channel: params.channel } : {}),
      ...(params.actorType && params.actorType !== 'ALL' ? { actorType: params.actorType } : {}),
      ...(params.domain && params.domain !== 'ALL' ? { domain: params.domain } : {}),
      ...(params.outcome && params.outcome !== 'ALL' ? { outcome: params.outcome } : {}),
      ...(params.riskLevel && params.riskLevel !== 'ALL' ? { riskLevel: params.riskLevel } : {}),
      ...(params.environment && params.environment !== 'ALL' ? { environment: params.environment } : {}),
      ...(params.actor && params.actor.trim() ? { actor: params.actor.trim() } : {}),
      ...(params.keyword && params.keyword.trim() ? { keyword: params.keyword.trim() } : {}),
      ...(params.guardOnly ? { guardOnly: true } : {}),
      ...(params.guardTriggered && params.guardTriggered !== 'ALL' ? { guardTriggered: params.guardTriggered } : {}),
      ...(params.xffSpoofOnly ? { xffSpoofOnly: true } : {}),
      ...(typeof params.from === 'number' && Number.isFinite(params.from) ? { from: params.from } : {}),
      ...(typeof params.to === 'number' && Number.isFinite(params.to) ? { to: params.to } : {}),
      ...(params.limit && params.limit > 0 ? { limit: params.limit } : {}),
    },
    responseType: 'text',
    transformResponse: [(raw: string) => raw],
  });
  return typeof data === 'string' ? data : '';
}
