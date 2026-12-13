import { useCallback, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { Button, Segmented, Select, Switch, Tooltip } from 'antd';
import {
  DownloadOutlined,
  InfoCircleOutlined,
  ReloadOutlined,
  RobotOutlined,
  SafetyCertificateOutlined,
  SettingOutlined,
  UserOutlined,
} from '@ant-design/icons';
import {
  exportSecurityAuditCsv,
  getSecurityAuditSummary,
  listSecurityAuditEvents,
  type SecurityAuditRecord,
  type SecurityAuditSummary,
  type SecurityAuditTopActor,
} from '../../api/securityAudit';
import { isRequestCancelled } from '../../api/apiError';
import { isPermissionDenied } from '../apiError';
import CopyButton from '../../components/CopyButton';
import EmptyState from '../../components/EmptyState';
import { notify } from '../../components/NoticeHost';
import ReadoutBand from '../../components/ReadoutBand';
import SearchInput from '../../components/SearchInput';
import SemanticTag, { EnvTag, type SemanticTagTone } from '../../components/SemanticTag';
import { ResetFiltersButton } from '../../components/console/ResetFiltersButton';
import { ConsoleTable, type ConsoleTableColumn } from '../../components/table/ConsoleTable';
import { downloadText } from '../table-align/tableExport';
import { exportDateStamp, formatEpochMillis } from '../../utils/datetime';

type ChannelFilter = 'ALL' | 'UI' | 'MCP' | 'WS' | 'SYSTEM';
type ActorTypeFilter = 'ALL' | 'HUMAN' | 'AI_AGENT' | 'MACHINE';
type DomainFilter =
  | 'ALL'
  | 'CONNECTIONS'
  | 'RESOURCES'
  | 'CONFIG_CENTER'
  | 'DBX_EXPORT'
  | 'MCP_ACCESS'
  | 'PLATFORM_LINKS'
  | 'SECURITY';
type OutcomeFilter = 'ALL' | 'SUCCESS' | 'DENIED' | 'FAILED';
type RiskFilter = 'ALL' | 'HIGH_CRITICAL' | 'CRITICAL' | 'HIGH' | 'MEDIUM' | 'LOW';

const CHANNEL_LABEL: Record<string, string> = {
  UI: '页面 UI',
  MCP: 'AI · MCP',
  WS: 'WS',
  SYSTEM: '后台系统',
};

const CHANNEL_BADGE_LABEL: Record<string, string> = {
  UI: 'UI',
  MCP: 'MCP',
  WS: 'WS',
  SYSTEM: '系统',
};

const CHANNEL_TONE: Record<string, SemanticTagTone> = {
  UI: 'info',
  MCP: 'violet',
  WS: 'info',
  SYSTEM: 'neutral',
};

const ACTOR_TYPE_LABEL: Record<string, string> = {
  HUMAN: '人工操作',
  AI_AGENT: 'AI · MCP',
  MACHINE: '后台系统',
};

const DOMAIN_LABEL: Record<string, string> = {
  CONNECTIONS: '连接中心',
  RESOURCES: '资源中心',
  CONFIG_CENTER: '配置中心',
  DBX_EXPORT: 'DBX 导出',
  MCP_ACCESS: 'MCP 接入',
  PLATFORM_LINKS: '平台链接',
  SECURITY: '安全门禁',
};

const OUTCOME_LABEL: Record<string, string> = {
  SUCCESS: '成功',
  DENIED: '拦截拒绝',
  FAILED: '失败',
  CANCELLED: '已取消',
};

const OUTCOME_BADGE_LABEL: Record<string, string> = {
  SUCCESS: '成功',
  DENIED: '拒绝',
  FAILED: '失败',
  CANCELLED: '取消',
};

const OUTCOME_TONE: Record<string, SemanticTagTone> = {
  SUCCESS: 'success',
  DENIED: 'error',
  FAILED: 'warning',
  CANCELLED: 'neutral',
};

const RISK_LABEL: Record<string, string> = {
  CRITICAL: '严重',
  HIGH: '高危',
  MEDIUM: '中危',
  LOW: '低危',
};

const RISK_TONE: Record<string, SemanticTagTone> = {
  CRITICAL: 'error',
  HIGH: 'warning',
  MEDIUM: 'info',
  LOW: 'neutral',
};

const GUARD_LABEL: Record<string, string> = {
  WRITABLE_SECRET_UI_FORBIDDEN: '生产可写凭据拦截',
  PROD_PLATFORM_LINK_SECRET_FORBIDDEN: '生产平台链接拦截',
  MASKED_CONFIG_WRITE_FORBIDDEN: '脱敏配置禁写',
  MCP_IP_DENIED: 'MCP 非法 IP',
  INTERNAL_SYNC_IP_DENIED: '内部同步非法 IP',
  DBX_EXPORT_IP_DENIED: 'DBX 导出非法 IP',
  PROD_WRITE_BAN: '生产写拦截',
  IP_NOT_ALLOWED: 'IP 白名单拦截',
  PERMISSION_DENIED: '权限拒绝',
  EXPORT_GUARD: '生产导出守卫',
  AUTH_FAILED: '认证失败',
  RATE_LIMITED: '配额限流',
  INVALID_REQUEST: '非法参数拦截',
  MCP_GUARD: 'MCP 守卫',
};

const GUARD_FILTER_OPTIONS: Array<{ value: string; label: string }> = [
  { value: 'ALL', label: '全部守卫' },
  { value: 'WRITABLE_SECRET_UI_FORBIDDEN', label: '生产可写凭据拦截 (WRITABLE_SECRET_UI_FORBIDDEN)' },
  { value: 'PROD_PLATFORM_LINK_SECRET_FORBIDDEN', label: '生产平台链接拦截 (PROD_PLATFORM_LINK_SECRET_FORBIDDEN)' },
  { value: 'MASKED_CONFIG_WRITE_FORBIDDEN', label: '脱敏配置禁写 (MASKED_CONFIG_WRITE_FORBIDDEN)' },
  { value: 'MCP_IP_DENIED', label: 'MCP 非法 IP (MCP_IP_DENIED)' },
  { value: 'INTERNAL_SYNC_IP_DENIED', label: '内部同步非法 IP (INTERNAL_SYNC_IP_DENIED)' },
  { value: 'DBX_EXPORT_IP_DENIED', label: 'DBX 导出非法 IP (DBX_EXPORT_IP_DENIED)' },
  { value: 'PROD_WRITE_BAN', label: '生产写拦截 (PROD_WRITE_BAN)' },
];

function readGuardFilterFromLocation(): string {
  if (typeof window === 'undefined') {
    return 'ALL';
  }
  const raw = (new URLSearchParams(window.location.search).get('guardTriggered') ?? '').trim();
  return raw || 'ALL';
}

function clearGuardFilterFromLocation(): void {
  if (typeof window === 'undefined') {
    return;
  }
  const params = new URLSearchParams(window.location.search);
  if (!params.has('guardTriggered')) {
    return;
  }
  params.delete('guardTriggered');
  const next = params.toString();
  window.history.replaceState(
    null,
    '',
    `${window.location.pathname}${next ? `?${next}` : ''}${window.location.hash}`,
  );
}

const ACTION_LABEL: Record<string, string> = {
  SECURITY_AUDIT_EXPORT: '导出安全审计 CSV',
  DBX_PRODUCTION_EXPORT: 'DBX 生产连接导出',
  DBX_NON_PRODUCTION_EXPORT: 'DBX 非生产连接导出',
  DBX_EXPORT_AUTHORIZE: '签发 DBX 导出票据',
  DBX_EXPORT_EXCHANGE: '兑换 DBX 导出令牌',
  CONFIG_PUBLISH: '发布配置',
  CONFIG_DELETE: '删除配置',
  CONFIG_ROLLBACK: '回滚配置',
  CONFIG_CLONE: '克隆配置',
  CONFIG_IMPORT: '批量导入配置',
  REVEAL_CREDENTIAL: '揭示连接凭据',
  CREDENTIAL_REVEAL: '揭示连接凭据',
  CONNECTION_REVEAL: '揭示连接凭据',
  CONNECTION_HANDOFF: '签发连接移交票据',
  CONNECTION_VERIFY: '连接探活验证',
  CONNECTION_CREATE: '新建连接配置',
  CONNECTION_UPDATE: '更新连接配置',
  CONNECTION_DELETE: '删除连接配置',
  REDIS_KEY_PROBE: 'Redis 键空间探活',
  RESOURCE_REFRESH: '刷新资源目录扫描',
  PLATFORM_LINK_CREATE: '新建平台链接',
  PLATFORM_LINK_UPDATE: '更新平台链接',
  PLATFORM_LINK_DELETE: '删除平台链接',
  MCP_KEY_ISSUE: '签发 MCP 密钥',
  MCP_KEY_UPDATE: '更新 MCP 密钥',
  MCP_KEY_ROTATE: '轮换 MCP 密钥',
  MCP_KEY_REVOKE: '撤销 MCP 密钥',
  MCP_KEY_REVEAL: '揭示 MCP 密钥明文',
  MCP_DENIED: 'MCP 鉴权/门禁拒绝',
  HTTP_ACCESS_DENIED: '越权访问被拒绝 (403)',
  HTTP_UNAUTHORIZED: '未认证访问拦截 (401)',
  ACCESS_DENIED: '越权访问被拒绝',
};

const DEFAULT_PAGE_SIZE = 20;
const LEGACY_UNDERSCORE_ACTION = /^_+$/;
const NON_HUMAN_NAMES = new Set(['', 'system', 'internal-sync', 'anonymous', 'unknown', 'internal']);
const LEGACY_SYSTEM_ACTOR_NAMES = new Set(['system', 'internal-sync']);

export interface FormattedAuditAction {
  label: string;
  raw: string;
  isLegacyRedacted: boolean;
  isTechnical: boolean;
}

/**
 * 操作动作人性化展示 + 历史脏动作（纯下划线 `_______`）兜底治理。
 *
 * <p>历史库中旧脱敏规则曾把中文动作逐字替换为 `_`，此处结合安全域与请求路径
 * 给出人类可读语义，tooltip 仍附原路径/资源供溯源，避免满屏刺眼的 `_______`。</p>
 */
export function formatAuditAction(
  record: Pick<SecurityAuditRecord, 'action' | 'domain' | 'path' | 'method' | 'resource'>,
): FormattedAuditAction {
  const raw = (record.action ?? '').trim();
  if (!raw || LEGACY_UNDERSCORE_ACTION.test(raw)) {
    const pathLower = (record.path ?? '').toLowerCase();
    const domain = (record.domain ?? '').toUpperCase();
    let label = '连接凭据操作（历史脱敏记录）';
    if (domain === 'CONFIG_CENTER' || pathLower.includes('config-center')) {
      label = '配置中心变更（历史脱敏记录）';
    } else if (domain === 'DBX_EXPORT' || pathLower.includes('export') || pathLower.includes('dbx')) {
      label = 'DBX 导出操作（历史脱敏记录）';
    } else if (domain === 'RESOURCES' || pathLower.includes('resource-locator')) {
      label = '资源目录操作（历史脱敏记录）';
    } else if (domain === 'MCP_ACCESS' || pathLower.includes('/mcp')) {
      label = 'MCP 接入操作（历史脱敏记录）';
    } else if (domain === 'PLATFORM_LINKS' || pathLower.includes('platform-link')) {
      label = '平台链接变更（历史脱敏记录）';
    } else if (domain === 'SECURITY') {
      label = '安全策略操作（历史脱敏记录）';
    }
    return { label, raw: raw || '—', isLegacyRedacted: true, isTechnical: false };
  }

  const upper = raw.toUpperCase();
  if (ACTION_LABEL[upper]) {
    return { label: ACTION_LABEL[upper], raw, isLegacyRedacted: false, isTechnical: false };
  }
  const isTechnical = raw.startsWith('infra_') || raw.includes('.') || /^[a-z0-9_.-]+$/i.test(raw);
  return { label: raw, raw, isLegacyRedacted: false, isTechnical };
}

function isLegacySystemRecord(
  record: Pick<SecurityAuditRecord, 'actorType' | 'actorId' | 'actorName'>,
): boolean {
  const rawType = (record.actorType ?? '').toUpperCase();
  if (rawType !== 'HUMAN') {
    return false;
  }
  if ((record.actorId ?? '').trim().length > 0) {
    return false;
  }
  return LEGACY_SYSTEM_ACTOR_NAMES.has((record.actorName ?? '').trim().toLowerCase());
}

function normalizeActorType(
  record: Pick<SecurityAuditRecord, 'actorType' | 'channel'> & Partial<Pick<SecurityAuditRecord, 'actorId' | 'actorName'>>,
): 'HUMAN' | 'AI_AGENT' | 'MACHINE' {
  if (isLegacySystemRecord({ actorType: record.actorType, actorId: record.actorId ?? null, actorName: record.actorName ?? null })) {
    return 'MACHINE';
  }
  const raw = (record.actorType ?? '').toUpperCase();
  if (raw === 'HUMAN' || raw === 'AI_AGENT' || raw === 'MACHINE') {
    return raw;
  }
  if (record.channel === 'MCP') {
    return 'AI_AGENT';
  }
  if (record.channel === 'SYSTEM') {
    return 'MACHINE';
  }
  return 'HUMAN';
}

function normalizeChannel(
  record: Pick<SecurityAuditRecord, 'channel' | 'actorType' | 'actorId' | 'actorName'>,
): SecurityAuditRecord['channel'] {
  if (record.channel === 'UI' && isLegacySystemRecord(record)) {
    return 'SYSTEM';
  }
  return record.channel;
}

function ActorTypeIcon({ actorType }: { actorType: string }) {
  const normalized = actorType.toUpperCase();
  if (normalized === 'AI_AGENT') {
    return <RobotOutlined className="mcp-audit-actor-icon is-ai" aria-hidden="true" />;
  }
  if (normalized === 'MACHINE') {
    return <SettingOutlined className="mcp-audit-actor-icon is-machine" aria-hidden="true" />;
  }
  return <UserOutlined className="mcp-audit-actor-icon is-human" aria-hidden="true" />;
}

/**
 * 兼容旧后端：若 summary 未返回 topActors / distinctHumanCount，基于当前页记录
 * 回退计算高频主体与去重操作人数，保证界面始终具备「人」的维度且绝不报错。
 */
function deriveFallbackTopActors(records: SecurityAuditRecord[]): SecurityAuditTopActor[] {
  const buckets = new Map<string, SecurityAuditTopActor>();
  for (const row of records) {
    const actorName = (row.actorName ?? '').trim() || 'anonymous';
    const actorOwner = (row.actorOwner ?? '').trim() || null;
    const actorType = normalizeActorType(row);
    const key = `${actorType}|${actorName}|${actorOwner ?? ''}`;
    const existing = buckets.get(key);
    if (existing) {
      existing.count += 1;
    } else {
      buckets.set(key, {
        actorName,
        actorOwner,
        actorType,
        channel: row.channel,
        count: 1,
      });
    }
  }
  return [...buckets.values()]
    .sort((a, b) => b.count - a.count || a.actorName.localeCompare(b.actorName))
    .slice(0, 8);
}

function deriveFallbackDistinctHumans(records: SecurityAuditRecord[]): number {
  const humans = new Set<string>();
  for (const row of records) {
    const type = normalizeActorType(row);
    if (type === 'HUMAN') {
      const name = (row.actorName ?? '').trim().toLowerCase();
      if (!NON_HUMAN_NAMES.has(name)) {
        humans.add(name);
      }
    }
    const owner = (row.actorOwner ?? '').trim().toLowerCase();
    if (owner && !NON_HUMAN_NAMES.has(owner)) {
      humans.add(owner);
    }
  }
  return humans.size;
}

const errorMessageOf = (error: unknown, fallback: string): string => {
  if (error instanceof Error && error.message.trim()) {
    return error.message;
  }
  return fallback;
};

/**
 * 统一基础设施安全审计面板（人维度 + 页面 UI / WS + AI-Agent MCP + 后台系统共用同一事实账本）。
 *
 * <p>严格复用全站唯一组件单源：`ReadoutBand` + `ConsoleTable`（服务端真分页 `manual: true`，
 * `scroll={{ x: 'max-content' }}` 9 列清晰左对齐）+ `SemanticTag` + `EnvTag` + `SearchInput`
 * + `ResetFiltersButton` + `CopyButton` + `downloadText`。</p>
 */
export function UnifiedSecurityAuditPanel({ active = true }: { active?: boolean }) {
  const [channel, setChannel] = useState<ChannelFilter>('ALL');
  const [actorType, setActorType] = useState<ActorTypeFilter>('ALL');
  const [selectedActor, setSelectedActor] = useState('');
  const [domain, setDomain] = useState<DomainFilter>('ALL');
  const [outcome, setOutcome] = useState<OutcomeFilter>('ALL');
  const [riskLevel, setRiskLevel] = useState<RiskFilter>('ALL');
  const [guardTriggered, setGuardTriggered] = useState<string>(readGuardFilterFromLocation);
  const [guardOnly, setGuardOnly] = useState(false);
  const [xffSpoofOnly, setXffSpoofOnly] = useState(false);
  const [keyword, setKeyword] = useState('');
  const [debouncedKeyword, setDebouncedKeyword] = useState('');
  const [pageNum, setPageNum] = useState(1);
  const [pageSize, setPageSize] = useState(DEFAULT_PAGE_SIZE);

  const [records, setRecords] = useState<SecurityAuditRecord[]>([]);
  const [total, setTotal] = useState(0);
  const [summary, setSummary] = useState<SecurityAuditSummary | null>(null);
  const [loading, setLoading] = useState(false);
  const [loaded, setLoaded] = useState(false);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [denied, setDenied] = useState(false);
  const [expandedId, setExpandedId] = useState<string | null>(null);
  const [exporting, setExporting] = useState(false);

  const requestSeqRef = useRef(0);
  const fetchAbortRef = useRef<AbortController | null>(null);
  const exportAbortRef = useRef<AbortController | null>(null);

  useEffect(() => {
    const timer = window.setTimeout(() => {
      setDebouncedKeyword(keyword.trim());
    }, 280);
    return () => window.clearTimeout(timer);
  }, [keyword]);

  useEffect(() => {
    if (typeof window === 'undefined') {
      return undefined;
    }
    const syncGuardFromLocation = () => {
      const nextGuard = readGuardFilterFromLocation();
      if (nextGuard !== 'ALL') {
        setGuardTriggered(nextGuard);
        setPageNum(1);
      }
    };
    window.addEventListener('hashchange', syncGuardFromLocation);
    return () => window.removeEventListener('hashchange', syncGuardFromLocation);
  }, []);

  const filterActive = channel !== 'ALL'
    || actorType !== 'ALL'
    || selectedActor.trim().length > 0
    || domain !== 'ALL'
    || outcome !== 'ALL'
    || riskLevel !== 'ALL'
    || guardTriggered !== 'ALL'
    || guardOnly
    || xffSpoofOnly
    || keyword.trim().length > 0;

  const toggleActorFilter = useCallback((actorName: string) => {
    const trimmed = actorName.trim();
    if (!trimmed) {
      return;
    }
    setSelectedActor((prev) => (prev === trimmed ? '' : trimmed));
    setPageNum(1);
  }, []);

  const toggleActorTypeQuick = useCallback((target: Exclude<ActorTypeFilter, 'ALL'>) => {
    setActorType((prev) => (prev === target ? 'ALL' : target));
    setPageNum(1);
  }, []);

  const loadData = useCallback(async () => {
    if (!active) {
      return;
    }
    fetchAbortRef.current?.abort();
    const controller = new AbortController();
    fetchAbortRef.current = controller;
    const seq = ++requestSeqRef.current;

    setLoading(true);
    setLoadError(null);
    setDenied(false);
    try {
      const [pageData, summaryData] = await Promise.all([
        listSecurityAuditEvents({
          pageNum,
          pageSize,
          ...(channel !== 'ALL' ? { channel } : {}),
          ...(actorType !== 'ALL' ? { actorType } : {}),
          ...(selectedActor.trim() ? { actor: selectedActor.trim() } : {}),
          ...(domain !== 'ALL' ? { domain } : {}),
          ...(outcome !== 'ALL' ? { outcome } : {}),
          ...(riskLevel !== 'ALL' ? { riskLevel } : {}),
          ...(debouncedKeyword ? { keyword: debouncedKeyword } : {}),
          ...(guardTriggered !== 'ALL' ? { guardTriggered } : {}),
          ...(guardOnly ? { guardOnly: true } : {}),
          ...(xffSpoofOnly ? { xffSpoofOnly: true } : {}),
          signal: controller.signal,
        }),
        getSecurityAuditSummary({ signal: controller.signal }),
      ]);
      if (seq !== requestSeqRef.current) {
        return;
      }
      setRecords(pageData.records);
      setTotal(pageData.total);
      setSummary(summaryData);
      setLoaded(true);
    } catch (error) {
      if (seq !== requestSeqRef.current || isRequestCancelled(error)) {
        return;
      }
      if (isPermissionDenied(error)) {
        setDenied(true);
      } else {
        setLoadError(errorMessageOf(error, '统一安全审计加载失败'));
      }
    } finally {
      if (seq === requestSeqRef.current) {
        setLoading(false);
      }
    }
  }, [active, actorType, channel, debouncedKeyword, domain, guardOnly, guardTriggered, outcome, pageNum, pageSize, riskLevel, selectedActor, xffSpoofOnly]);

  useEffect(() => {
    void loadData();
    return () => {
      fetchAbortRef.current?.abort();
    };
  }, [loadData]);

  useEffect(() => () => {
    exportAbortRef.current?.abort();
  }, []);

  const resetFilters = useCallback(() => {
    setChannel('ALL');
    setActorType('ALL');
    setSelectedActor('');
    setDomain('ALL');
    setOutcome('ALL');
    setRiskLevel('ALL');
    setGuardTriggered('ALL');
    setGuardOnly(false);
    setXffSpoofOnly(false);
    setKeyword('');
    setDebouncedKeyword('');
    setPageNum(1);
    clearGuardFilterFromLocation();
  }, []);

  const handleExport = useCallback(async () => {
    exportAbortRef.current?.abort();
    const controller = new AbortController();
    exportAbortRef.current = controller;
    setExporting(true);
    try {
      const csv = await exportSecurityAuditCsv({
        ...(channel !== 'ALL' ? { channel } : {}),
        ...(actorType !== 'ALL' ? { actorType } : {}),
        ...(selectedActor.trim() ? { actor: selectedActor.trim() } : {}),
        ...(domain !== 'ALL' ? { domain } : {}),
        ...(outcome !== 'ALL' ? { outcome } : {}),
        ...(riskLevel !== 'ALL' ? { riskLevel } : {}),
        ...(debouncedKeyword ? { keyword: debouncedKeyword } : {}),
        ...(guardTriggered !== 'ALL' ? { guardTriggered } : {}),
        ...(guardOnly ? { guardOnly: true } : {}),
        ...(xffSpoofOnly ? { xffSpoofOnly: true } : {}),
        limit: 2000,
        signal: controller.signal,
      });
      const rows = Math.max(0, csv.split('\r\n').filter((line) => line.trim().length > 0).length - 1);
      const filename = `infra-security-audit-${exportDateStamp()}.csv`;
      downloadText(filename, csv, 'text/csv;charset=utf-8');
      notify(`已导出统一安全审计 ${rows} 条（已防公式注入，与当前筛选同口径）`, { tone: 'success' });
    } catch (error) {
      if (isRequestCancelled(error)) {
        notify('已取消导出', { tone: 'info' });
        return;
      }
      notify(errorMessageOf(error, '导出安全审计失败'), { tone: 'warning' });
    } finally {
      setExporting(false);
    }
  }, [actorType, channel, debouncedKeyword, domain, guardOnly, guardTriggered, outcome, riskLevel, selectedActor, xffSpoofOnly]);

  const effectiveTopActors = useMemo(() => {
    if (summary?.topActors && summary.topActors.length > 0) {
      return summary.topActors;
    }
    return deriveFallbackTopActors(records);
  }, [records, summary]);

  const distinctHumanCount = useMemo(() => {
    if (summary && summary.distinctHumanCount > 0) {
      return summary.distinctHumanCount;
    }
    if (summary?.topActors && summary.topActors.length > 0) {
      const names = new Set<string>();
      for (const actor of summary.topActors) {
        if (actor.actorType === 'HUMAN' && !NON_HUMAN_NAMES.has(actor.actorName.toLowerCase())) {
          names.add(actor.actorName.toLowerCase());
        }
        if (actor.actorOwner && !NON_HUMAN_NAMES.has(actor.actorOwner.toLowerCase())) {
          names.add(actor.actorOwner.toLowerCase());
        }
      }
      if (names.size > 0) {
        return names.size;
      }
    }
    return deriveFallbackDistinctHumans(records);
  }, [records, summary]);

  const actorSelectOptions = useMemo(() => {
    // 按操作人名合并去重（保留最高优先级主体类型与密钥归属人），再按 自然人 → 后台系统 → AI/MCP 分组降序
    const byName = new Map<string, SecurityAuditTopActor>();
    const priority = (type: string) => (type === 'HUMAN' ? 0 : type === 'MACHINE' ? 1 : 2);
    for (const item of effectiveTopActors) {
      const name = (item.actorName ?? '').trim();
      if (!name) continue;
      const isSystemName = NON_HUMAN_NAMES.has(name.toLowerCase());
      const normType: 'HUMAN' | 'AI_AGENT' | 'MACHINE' = isSystemName
        ? 'MACHINE'
        : (item.actorType === 'HUMAN' || item.actorType === 'AI_AGENT' || item.actorType === 'MACHINE'
          ? item.actorType
          : 'HUMAN');
      const existing = byName.get(name);
      if (existing) {
        existing.count += item.count;
        if (priority(normType) < priority(existing.actorType)) {
          existing.actorType = normType;
        }
        if (!existing.actorOwner && item.actorOwner) {
          existing.actorOwner = item.actorOwner;
        }
      } else {
        byName.set(name, { ...item, actorName: name, actorType: normType });
      }
    }

    const humans: SecurityAuditTopActor[] = [];
    const machines: SecurityAuditTopActor[] = [];
    const agents: SecurityAuditTopActor[] = [];
    for (const item of byName.values()) {
      if (item.actorType === 'HUMAN') humans.push(item);
      else if (item.actorType === 'MACHINE') machines.push(item);
      else agents.push(item);
    }
    const sortBucket = (list: SecurityAuditTopActor[]) =>
      list.sort((a, b) => b.count - a.count || a.actorName.localeCompare(b.actorName));
    sortBucket(humans);
    sortBucket(machines);
    sortBucket(agents);

    const toOption = (item: SecurityAuditTopActor) => {
      const showOwner = Boolean(item.actorOwner && item.actorOwner !== item.actorName);
      const text = showOwner
        ? `${item.actorName}（归属: ${item.actorOwner} · ${item.count}）`
        : `${item.actorName} (${item.count})`;
      return {
        value: item.actorName,
        title: text,
        searchText: `${item.actorName} ${item.actorOwner ?? ''}`.toLowerCase(),
        label: (
          <span className="mcp-actor-opt">
            <ActorTypeIcon actorType={item.actorType} />
            <span className="mcp-actor-opt-name">{item.actorName}</span>
            {showOwner ? <span className="mcp-actor-opt-meta">归属: {item.actorOwner}</span> : null}
            <span className="mcp-actor-opt-count">({item.count})</span>
          </span>
        ),
      };
    };

    const groups: Array<{
      label: string;
      options: Array<{ value: string; title: string; searchText: string; label: ReactNode }>;
    }> = [];
    if (humans.length > 0) {
      groups.push({ label: `自然人 (${humans.length})`, options: humans.map(toOption) });
    }
    if (machines.length > 0) {
      groups.push({ label: `系统账户 (${machines.length})`, options: machines.map(toOption) });
    }
    if (agents.length > 0) {
      groups.push({ label: `AI / MCP 密钥 (${agents.length})`, options: agents.map(toOption) });
    }
    if (selectedActor && !byName.has(selectedActor)) {
      groups.unshift({
        label: '当前筛选',
        options: [{
          value: selectedActor,
          title: selectedActor,
          searchText: selectedActor.toLowerCase(),
          label: (
            <span className="mcp-actor-opt">
              <UserOutlined className="mcp-audit-actor-icon is-human" aria-hidden="true" />
              <span className="mcp-actor-opt-name">{selectedActor}</span>
            </span>
          ),
        }],
      });
    }
    return groups;
  }, [effectiveTopActors, selectedActor]);

  const columns: ConsoleTableColumn<SecurityAuditRecord>[] = useMemo(() => [
    {
      key: 'occurredAt',
      title: '时间',
      width: 146,
      align: 'left',
      sortKind: 'number',
      sortValue: (row) => row.occurredAt,
      searchText: (row) => formatEpochMillis(row.occurredAt),
      render: (_value, row) => {
        const expanded = expandedId === row.id;
        const timestamp = formatEpochMillis(row.occurredAt);
        return (
          <button
            type="button"
            className={`mcp-audit-expander${expanded ? ' is-open' : ''}`}
            aria-expanded={expanded}
            aria-controls={`security-audit-detail-${row.id}`}
            aria-label={`${expanded ? '收起' : '展开'}安全审计详情 ${timestamp}`}
            title={expanded ? `${timestamp}（点击收起详情）` : `${timestamp}（点击展开详情）`}
            onClick={(event) => {
              event.stopPropagation();
              setExpandedId((prev) => (prev === row.id ? null : row.id));
            }}
          >
            {timestamp}
          </button>
        );
      },
    },
    {
      key: 'actor',
      title: '操作人 / 归属',
      width: 176,
      align: 'left',
      searchText: (row) => `${row.actorName ?? ''} ${row.actorOwner ?? ''} ${row.actorId ?? ''} ${row.keyId ?? ''}`,
      render: (_value, row) => {
        const actorName = (row.actorName ?? '').trim() || 'anonymous';
        const actorOwner = (row.actorOwner ?? '').trim();
        const actorKind = normalizeActorType(row);
        const showOwner = Boolean(actorOwner && actorOwner !== actorName);
        const actorTip = [
          `${ACTOR_TYPE_LABEL[actorKind] ?? actorKind}：${actorName}`,
          row.actorId ? `ID=${row.actorId}` : '',
          showOwner ? `归属人：${actorOwner}` : '',
          '点击按该操作人筛选',
        ].filter(Boolean).join(' · ');

        return (
          <div className="mcp-audit-actor-cell">
            <ActorTypeIcon actorType={actorKind} />
            <div className="mcp-audit-actor-text">
              <button
                type="button"
                className={`mcp-audit-actor-btn${selectedActor === actorName ? ' is-active' : ''}`}
                title={actorTip}
                aria-label={`按操作人 ${actorName} 筛选`}
                onClick={(event) => {
                  event.stopPropagation();
                  toggleActorFilter(actorName);
                }}
              >
                {actorName}
              </button>
              {showOwner ? (
                <button
                  type="button"
                  className={`mcp-audit-owner-btn${selectedActor === actorOwner ? ' is-active' : ''}`}
                  title={`密钥归属人：${actorOwner}（点击按归属人筛选）`}
                  aria-label={`按归属人 ${actorOwner} 筛选`}
                  onClick={(event) => {
                    event.stopPropagation();
                    toggleActorFilter(actorOwner);
                  }}
                >
                  归属: {actorOwner}
                </button>
              ) : null}
            </div>
          </div>
        );
      },
    },
    {
      key: 'channel',
      title: '通道',
      width: 70,
      align: 'left',
      searchText: (row) => `${CHANNEL_LABEL[row.channel] ?? row.channel} ${row.channel}`,
      render: (_value, row) => {
        const effChannel = normalizeChannel(row);
        const full = CHANNEL_LABEL[effChannel] ?? effChannel;
        const short = CHANNEL_BADGE_LABEL[effChannel] ?? effChannel;
        return (
          <SemanticTag tone={CHANNEL_TONE[effChannel] ?? 'neutral'} title={full}>
            {short}
          </SemanticTag>
        );
      },
    },
    {
      key: 'domain',
      title: '安全域',
      width: 90,
      align: 'left',
      searchText: (row) => `${DOMAIN_LABEL[row.domain] ?? row.domain} ${row.domain}`,
      render: (_value, row) => {
        const label = DOMAIN_LABEL[row.domain] ?? row.domain;
        return (
          <SemanticTag tone="neutral" title={`${label} (${row.domain})`}>
            {label}
          </SemanticTag>
        );
      },
    },
    {
      key: 'action',
      title: '操作动作',
      width: 214,
      align: 'left',
      searchText: (row) => {
        const formatted = formatAuditAction(row);
        return `${formatted.label} ${row.action} ${row.path ?? ''} ${row.resource ?? ''}`;
      },
      render: (_value, row) => {
        const formatted = formatAuditAction(row);
        const tip = [
          formatted.label,
          formatted.isLegacyRedacted ? '历史脱敏前原值不可逆' : (formatted.raw !== formatted.label ? `原始动作：${formatted.raw}` : ''),
          [row.method, row.path].filter(Boolean).join(' '),
          row.resource ? `摘要：${row.resource}` : '',
        ].filter(Boolean).join(' · ');
        return (
          <span
            className={`mcp-audit-action-text${formatted.isLegacyRedacted ? ' is-legacy' : ''}${formatted.isTechnical ? ' is-mono' : ''}`}
            title={tip}
          >
            {formatted.label}
          </span>
        );
      },
    },
    {
      key: 'environment',
      title: '环境',
      width: 68,
      align: 'left',
      searchText: (row) => row.environment ?? '',
      render: (_value, row) => (row.environment ? <EnvTag environment={row.environment} /> : <span className="mcp-muted">—</span>),
    },
    {
      key: 'outcomeRisk',
      title: '结果 / 风险',
      width: 112,
      align: 'left',
      searchText: (row) => `${OUTCOME_LABEL[row.outcome] ?? row.outcome} ${RISK_LABEL[row.riskLevel] ?? row.riskLevel}`,
      render: (_value, row) => {
        const outcomeFull = OUTCOME_LABEL[row.outcome] ?? row.outcome;
        const outcomeShort = OUTCOME_BADGE_LABEL[row.outcome] ?? outcomeFull;
        const riskLabel = RISK_LABEL[row.riskLevel] ?? row.riskLevel;
        return (
          <span className="mcp-audit-tag-pair" title={`${outcomeFull} · 风险：${riskLabel}`}>
            <SemanticTag tone={OUTCOME_TONE[row.outcome] ?? 'neutral'}>{outcomeShort}</SemanticTag>
            <SemanticTag tone={RISK_TONE[row.riskLevel] ?? 'neutral'}>{riskLabel}</SemanticTag>
          </span>
        );
      },
    },
    {
      key: 'guardTriggered',
      title: '安全守卫',
      width: 108,
      align: 'left',
      searchText: (row) => (row.guardTriggered ? (GUARD_LABEL[row.guardTriggered] ?? row.guardTriggered) : ''),
      render: (_value, row) => (row.guardTriggered ? (
        <SemanticTag tone="error" title={`${GUARD_LABEL[row.guardTriggered] ?? row.guardTriggered} (${row.guardTriggered})`}>
          {GUARD_LABEL[row.guardTriggered] ?? row.guardTriggered}
        </SemanticTag>
      ) : (
        <span className="mcp-muted">—</span>
      )),
    },
    {
      key: 'clientIp',
      title: '来源 IP',
      width: 164,
      align: 'left',
      searchText: (row) => `${row.clientIp ?? ''} ${row.remoteIp ?? ''} ${row.xffSpoofSuspected ? '疑似伪造 XFF' : ''}`,
      render: (_value, row) => {
        const ipText = row.remoteIp && row.remoteIp !== row.clientIp
          ? `${row.clientIp || '—'} / ${row.remoteIp}`
          : (row.clientIp || row.remoteIp || '—');
        const tip = row.xffSpoofSuspected
          ? `${ipText} · 疑似伪造 XFF（X-Forwarded-For 与直连 remoteIp 不一致或来源不在可信代理）`
          : ipText;
        return (
          <div style={{ display: 'flex', flexDirection: 'column', alignItems: 'flex-start', gap: 2, width: '100%', minWidth: 0 }}>
            <span
              className="mcp-audit-ip-text"
              title={tip}
              style={{ maxWidth: '100%', overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}
            >
              {ipText}
            </span>
            {row.xffSpoofSuspected ? (
              <SemanticTag tone="error" title="疑似伪造 X-Forwarded-For 头">疑似伪造 XFF</SemanticTag>
            ) : null}
          </div>
        );
      },
    },
  ], [expandedId, selectedActor, toggleActorFilter]);

  const renderDetailRow = useCallback((row: SecurityAuditRecord) => {
    const actorName = (row.actorName ?? '').trim() || 'anonymous';
    const actorOwner = (row.actorOwner ?? '').trim();
    const actorKind = normalizeActorType(row);
    const effChannel = normalizeChannel(row);
    const formattedAction = formatAuditAction(row);
    const ipLine = row.remoteIp && row.remoteIp !== row.clientIp
      ? `${row.clientIp || '—'}（直连 ${row.remoteIp}）`
      : (row.clientIp || row.remoteIp || '—');
    const outcomeFull = OUTCOME_LABEL[row.outcome] ?? row.outcome;
    const riskLabel = RISK_LABEL[row.riskLevel] ?? row.riskLevel;
    return (
      <div className="mcp-audit-detail" id={`security-audit-detail-${row.id}`}>
        <div className="mcp-audit-detail-grid">
          <div className="mcp-audit-detail-cell">
            <span>操作人</span>
            <div className="mcp-audit-detail-val">
              <span className="mcp-audit-detail-inline">
                <ActorTypeIcon actorType={actorKind} />
                <strong>{actorName}</strong>
                {row.actorId ? <code>id={row.actorId}</code> : null}
                <button
                  type="button"
                  className="mcp-link-button"
                  onClick={() => toggleActorFilter(actorName)}
                >
                  {selectedActor === actorName ? '取消筛选' : '只看此操作人'}
                </button>
              </span>
            </div>
          </div>
          <div className="mcp-audit-detail-cell">
            <span>归属人（密钥签发人）</span>
            <div className="mcp-audit-detail-val">
              {actorOwner ? (
                <span className="mcp-audit-detail-inline">
                  <strong>{actorOwner}</strong>
                  <button
                    type="button"
                    className="mcp-link-button"
                    onClick={() => toggleActorFilter(actorOwner)}
                  >
                    {selectedActor === actorOwner ? '取消筛选' : '只看此归属人'}
                  </button>
                </span>
              ) : (
                actorKind === 'HUMAN' ? '本人直接操作' : '—'
              )}
            </div>
          </div>
          <div className="mcp-audit-detail-cell">
            <span>主体类型</span>
            <div className="mcp-audit-detail-val">
              {ACTOR_TYPE_LABEL[actorKind] ?? actorKind} ({row.actorType || actorKind})
              {row.keyId ? ` · keyId=${row.keyId}` : ''}
              {row.credentialScope ? ` · scope=${row.credentialScope}` : ''}
            </div>
          </div>
          <div className="mcp-audit-detail-cell">
            <span>来源 IP</span>
            <div className="mcp-audit-detail-val">
              <span className="mcp-audit-detail-inline">
                <code>{ipLine}</code>
                {row.xffSpoofSuspected ? (
                  <SemanticTag tone="error" title="疑似伪造 X-Forwarded-For 头（与直连 remoteIp 冲突或来自非可信代理）">
                    疑似伪造 XFF
                  </SemanticTag>
                ) : null}
              </span>
            </div>
          </div>

          <div className="mcp-audit-detail-cell">
            <span>操作动作</span>
            <div className="mcp-audit-detail-val">
              {formattedAction.label}
              {!formattedAction.isLegacyRedacted && formattedAction.raw !== formattedAction.label ? (
                <>
                  {' · '}
                  <code>{formattedAction.raw}</code>
                </>
              ) : null}
            </div>
          </div>
          <div className="mcp-audit-detail-cell">
            <span>安全域 / 通道</span>
            <div className="mcp-audit-detail-val">
              <span className="mcp-audit-detail-inline">
                <SemanticTag tone="neutral">{DOMAIN_LABEL[row.domain] ?? row.domain}</SemanticTag>
                <SemanticTag tone={CHANNEL_TONE[effChannel] ?? 'neutral'}>
                  {CHANNEL_LABEL[effChannel] ?? effChannel}
                </SemanticTag>
                {row.environment ? <EnvTag environment={row.environment} /> : null}
              </span>
            </div>
          </div>
          <div className="mcp-audit-detail-cell">
            <span>方法 / 路径</span>
            <div className="mcp-audit-detail-val">
              <code>{[row.method, row.path].filter(Boolean).join(' ') || '—'}</code>
            </div>
          </div>
          <div className="mcp-audit-detail-cell">
            <span>耗时 / 结果</span>
            <div className="mcp-audit-detail-val">
              <span className="mcp-audit-detail-inline">
                <SemanticTag tone={OUTCOME_TONE[row.outcome] ?? 'neutral'}>{outcomeFull}</SemanticTag>
                <SemanticTag tone={RISK_TONE[row.riskLevel] ?? 'neutral'}>{riskLabel}</SemanticTag>
                <code>{row.durationMs}ms</code>
              </span>
            </div>
          </div>

          <div className="mcp-audit-detail-cell is-half">
            <span>链路 ID</span>
            <div className="mcp-audit-detail-val">
              {row.requestId ? (
                <span className="mcp-audit-detail-inline">
                  <code>{row.requestId}</code>
                  <CopyButton
                    type="text"
                    size="small"
                    label={`复制链路 ID ${row.requestId}`}
                    subject="链路 ID"
                    value={row.requestId}
                  />
                </span>
              ) : '—'}
            </div>
          </div>
          <div className="mcp-audit-detail-cell is-half">
            <span>HMAC 封签</span>
            <div className="mcp-audit-detail-val">
              {row.integrityHash ? (
                <span className="mcp-audit-detail-inline">
                  <SemanticTag tone="success">
                    <SafetyCertificateOutlined /> HMAC-SHA256 已封签
                  </SemanticTag>
                  <code title={row.integrityHash}>{row.integrityHash.slice(0, 16)}…</code>
                </span>
              ) : (
                <SemanticTag tone="neutral">未配置 HMAC 密钥</SemanticTag>
              )}
            </div>
          </div>

          <div className="mcp-audit-detail-cell is-full">
            <span>脱敏摘要</span>
            <div className="mcp-audit-detail-val">{row.resource || '—'}</div>
          </div>
          {row.argsDigest ? (
            <div className="mcp-audit-detail-cell is-full">
              <span>参数摘要（脱敏）</span>
              <div className="mcp-audit-detail-val"><code>{row.argsDigest}</code></div>
            </div>
          ) : null}
          {row.guardTriggered || row.errorCode || row.errorSummary ? (
            <div className="mcp-audit-detail-cell is-full">
              <span>守卫 / 原因</span>
              <div className="mcp-audit-detail-val">
                {row.guardTriggered ? (
                  <SemanticTag tone="error">{GUARD_LABEL[row.guardTriggered] ?? row.guardTriggered}</SemanticTag>
                ) : null}
                {' '}
                {[row.errorCode, row.errorSummary].filter(Boolean).join(' · ') || '—'}
              </div>
            </div>
          ) : null}
        </div>
      </div>
    );
  }, [selectedActor, toggleActorFilter]);

  const humanCount = summary ? summary.humanCount : 0;
  const aiCount = summary ? summary.aiCount : 0;
  const machineCount = summary ? summary.machineCount : 0;
  const blockedAndHighRisk = summary ? (summary.deniedCount + summary.highRiskCount) : 0;
  const totalPages = Math.max(1, Math.ceil(total / pageSize));

  return (
    <>
      <ReadoutBand
        ariaLabel="统一安全审计人维度读数"
        items={[
          {
            key: 'total',
            value: loaded ? (summary?.total ?? total) : '—',
            label: summary ? `总事件 · 保留 ${summary.retentionDays} 天` : '总事件',
          },
          {
            key: 'distinct-humans',
            value: loaded ? `${distinctHumanCount} 人` : '—',
            label: '活跃操作人',
            tooltip: '统计周期内去重的真实操作人（含页面 UI/WS 操作人与 AI/MCP 密钥归属责任人）',
          },
          {
            key: 'human',
            value: loaded ? humanCount : '—',
            label: '人工操作 (UI)',
            pressed: actorType === 'HUMAN',
            onClick: () => toggleActorTypeQuick('HUMAN'),
            title: '点击仅看人工操作，再次点击恢复全部',
          },
          {
            key: 'ai',
            value: loaded ? aiCount : '—',
            label: 'AI / MCP',
            pressed: actorType === 'AI_AGENT',
            onClick: () => toggleActorTypeQuick('AI_AGENT'),
            title: '点击仅看 AI / MCP 调用，再次点击恢复全部',
          },
          {
            key: 'machine',
            value: loaded ? machineCount : '—',
            label: '后台系统',
            pressed: actorType === 'MACHINE',
            onClick: () => toggleActorTypeQuick('MACHINE'),
            title: '点击仅看后台系统任务，再次点击恢复全部',
          },
          {
            key: 'alert',
            value: loaded ? `${summary?.deniedCount ?? 0} / ${summary?.highRiskCount ?? 0}` : '—',
            label: '拦截 / 高危',
            tone: blockedAndHighRisk > 0 ? 'warn' : 'default',
          },
          {
            key: 'hmac',
            value: loaded ? (summary?.hmacEnabled ? 'HMAC 已启用' : '未配置密钥') : '—',
            label: summary?.durable ? 'HMAC 防篡改 · 主库' : 'HMAC 防篡改 · 缓冲',
            textual: true,
          },
        ]}
        scope={(
          <Tooltip
            trigger={['hover', 'focus']}
            title="统一安全底座以「人 / AI 密钥归属人 / 后台系统」三主体视角记录全通道安全操作（凭据揭示、DBX 导出、配置发布/删除/回滚、密钥管理、401/403 越权拦截与 AI-Agent MCP 调用）；所有参数与摘要均已脱敏并支持 HMAC-SHA256 防篡改封签。"
          >
            <span className="infra-heading-info" tabIndex={0} role="note" aria-label="统一安全审计口径说明">
              <InfoCircleOutlined /> 审计口径
            </span>
          </Tooltip>
        )}
      />

      <div className="mcp-filter-row mcp-filter-row-wide">
        <div className="mcp-filter-cluster" role="group" aria-label="安全审计筛选">
          <Segmented<ActorTypeFilter>
            size="small"
            aria-label="按主体类型筛选统一安全审计"
            value={actorType}
            onChange={(next) => { setActorType(next); setPageNum(1); }}
            options={[
              { value: 'ALL', label: '全部' },
              { value: 'HUMAN', label: '自然人' },
              { value: 'AI_AGENT', label: 'AI / MCP' },
              { value: 'MACHINE', label: '系统' },
            ]}
          />
          <Select<string>
            size="small"
            className="mcp-actor-select"
            showSearch
            allowClear
            aria-label="按操作人筛选统一安全审计"
            placeholder="按操作人筛选"
            value={selectedActor || undefined}
            onChange={(next) => { setSelectedActor(next ?? ''); setPageNum(1); }}
            popupMatchSelectWidth={false}
            filterOption={(input, option) => {
              const query = input.trim().toLowerCase();
              if (!query) return true;
              const raw = option as { searchText?: string; value?: string } | undefined;
              return Boolean(raw?.searchText?.includes(query) || raw?.value?.toLowerCase().includes(query));
            }}
            options={actorSelectOptions}
          />
          <Select<ChannelFilter>
            size="small"
            aria-label="按通道筛选统一安全审计"
            value={channel}
            onChange={(next) => { setChannel(next); setPageNum(1); }}
            options={[
              { value: 'ALL', label: '全部通道' },
              { value: 'UI', label: '页面 UI' },
              { value: 'MCP', label: 'AI · MCP' },
              { value: 'WS', label: 'WS' },
              { value: 'SYSTEM', label: '后台系统' },
            ]}
          />
          <Select<DomainFilter>
            size="small"
            aria-label="按安全域筛选统一安全审计"
            value={domain}
            onChange={(next) => { setDomain(next); setPageNum(1); }}
            options={[
              { value: 'ALL', label: '全部领域' },
              { value: 'CONNECTIONS', label: '连接中心' },
              { value: 'RESOURCES', label: '资源中心' },
              { value: 'CONFIG_CENTER', label: '配置中心' },
              { value: 'DBX_EXPORT', label: 'DBX 导出' },
              { value: 'MCP_ACCESS', label: 'MCP 接入' },
              { value: 'PLATFORM_LINKS', label: '平台链接' },
              { value: 'SECURITY', label: '安全门禁' },
            ]}
          />
          <Select<OutcomeFilter>
            size="small"
            aria-label="按结果筛选统一安全审计"
            value={outcome}
            onChange={(next) => { setOutcome(next); setPageNum(1); }}
            options={[
              { value: 'ALL', label: '全部结果' },
              { value: 'SUCCESS', label: '成功' },
              { value: 'DENIED', label: '拦截拒绝' },
              { value: 'FAILED', label: '失败' },
            ]}
          />
          <Select<RiskFilter>
            size="small"
            aria-label="按风险等级筛选统一安全审计"
            value={riskLevel}
            onChange={(next) => { setRiskLevel(next); setPageNum(1); }}
            options={[
              { value: 'ALL', label: '全部风险' },
              { value: 'HIGH_CRITICAL', label: '高危/严重' },
              { value: 'CRITICAL', label: '仅严重' },
              { value: 'HIGH', label: '仅高危' },
              { value: 'MEDIUM', label: '中危' },
              { value: 'LOW', label: '低危' },
            ]}
          />
          <Select<string>
            size="small"
            aria-label="按守卫拦截类型筛选统一安全审计"
            value={guardTriggered}
            popupMatchSelectWidth={false}
            onChange={(next) => {
              setGuardTriggered(next);
              setPageNum(1);
              if (next === 'ALL') {
                clearGuardFilterFromLocation();
              }
            }}
            options={GUARD_FILTER_OPTIONS.some((item) => item.value === guardTriggered)
              ? GUARD_FILTER_OPTIONS
              : [...GUARD_FILTER_OPTIONS, { value: guardTriggered, label: guardTriggered }]}
          />
          <span className="mcp-live-toggle">
            仅看守卫拦截
            <Switch
              size="small"
              aria-label="仅看触发安全守卫的事件"
              checked={guardOnly}
              onChange={(checked) => { setGuardOnly(checked); setPageNum(1); }}
            />
          </span>
          <span className="mcp-live-toggle">
            仅疑似伪造 XFF
            <Switch
              size="small"
              aria-label="仅看疑似伪造 XFF 的事件"
              checked={xffSpoofOnly}
              onChange={(checked) => { setXffSpoofOnly(checked); setPageNum(1); }}
            />
          </span>
          <SearchInput
            value={keyword}
            onChange={(next) => { setKeyword(next); setPageNum(1); }}
            ariaLabel="按操作人、归属人、动作、路径、IP 或 requestId 检索安全审计"
            placeholder="操作人/归属/动作/IP/请求ID"
            width={156}
            marginBottom={0}
            wrapperStyle={{ display: 'contents' }}
          />
          {filterActive ? (
            <ResetFiltersButton variant="quiet" onClick={resetFilters} />
          ) : null}
        </div>
        <div className="mcp-filter-cluster" role="group" aria-label="安全审计操作">
          <Button
            size="small"
            icon={<DownloadOutlined />}
            loading={exporting}
            onClick={() => void handleExport()}
          >
            导出 CSV
          </Button>
          <Button
            size="small"
            icon={<ReloadOutlined />}
            loading={loading}
            onClick={() => void loadData()}
          >
            刷新
          </Button>
        </div>
      </div>

      {!loading && denied ? (
        <EmptyState
          description="无统一安全审计查看权限"
          hint="需要 infra:mcp:overview 或 infra:connection:view 权限。"
        />
      ) : (
        <ConsoleTable<SecurityAuditRecord>
          tableId="audit|unified"
          density="compact"
          tableLayout="fixed"
          scroll={{ x: 'max-content' }}
          minColumnWidth={64}
          rowKey="id"
          data={records}
          columns={columns}
          loading={loading}
          loadError={!loading && loadError && !denied
            ? { title: '统一安全审计未加载', description: loadError, onRetry: () => void loadData() }
            : null}
          search="hotkey"
          findTextOf={(row) => {
            const formatted = formatAuditAction(row);
            return [
              formatEpochMillis(row.occurredAt), row.channel, row.actorType, row.actorName, row.actorOwner,
              row.domain, formatted.label, row.action, row.environment, row.outcome, row.riskLevel,
              row.guardTriggered, row.clientIp, row.remoteIp, row.xffSpoofSuspected ? '疑似伪造 XFF' : '',
              row.requestId, row.resource,
            ].map((v) => String(v ?? '')).join(' ');
          }}
          expandable={{
            expandedRowKeys: expandedId ? [expandedId] : [],
            expandedRowRender: (row) => renderDetailRow(row),
            showExpandColumn: false,
            expandRowByClick: false,
          }}
          rowClassName={(row) => (expandedId === row.id ? 'is-expanded' : '')}
          pagination={{
            manual: true,
            total,
            page: pageNum,
            pageSize,
            pageSizeOptions: [20, 50, 100],
            showSizeChanger: true,
            visibility: 'always',
            className: 'mcp-actions-row mcp-pager',
            summary: `共 ${total} 条 · 第 ${Math.min(pageNum, totalPages)}/${totalPages} 页 · 每页 ${pageSize} 条`,
            onChange: (nextPage, nextPageSize) => {
              if (nextPageSize !== pageSize) {
                setPageSize(nextPageSize);
                setPageNum(1);
              } else {
                setPageNum(nextPage);
              }
            },
          }}
          emptyText={filterActive ? (
            <EmptyState
              description="当前筛选没有命中安全审计记录"
              hint="尝试放宽操作人、主体类型、通道、安全域或关键词条件。"
            >
              <ResetFiltersButton size="small" onClick={resetFilters} />
            </EmptyState>
          ) : (
            <EmptyState
              description="暂无安全审计记录"
              hint="页面凭据揭示、配置发布/回滚、DBX 导出或 AI/MCP 调用后将自动汇入此统一账本。"
            />
          )}
        />
      )}
    </>
  );
}

export default UnifiedSecurityAuditPanel;
