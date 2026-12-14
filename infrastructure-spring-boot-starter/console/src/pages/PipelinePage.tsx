/**
 * 接入链路监控页（2026-11-27）。
 *
 * 用户判词：两张「可达但连不上 / 不可达」清单要手工枚举 329 条连接、还要处理快照竞态、
 * 限流与异步轮询才拼得出来——「实例解析 → 命名空间解析 → 配置解析 → 连接解析 → 资源解析」
 * 五段链路的可观测性必须常驻可见、可持续观察与干预。
 *
 * 本页的判定全部来自 pipelineView.ts（可测纯函数），数据只用既有只读接口：
 * - POST /infrastructure/connections（含健康/连通/资源数/解析状态）
 * - GET  /infrastructure/resource-locator/sources（来源扫描状态与错误码）
 * 纪律：null≠0≠失败；SOURCE_DISABLED（未启用）灰色单列；生产连接不主动探测。
 */
import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { PanelSkeleton } from '../components/console/PanelSkeleton';
import { ResetFiltersButton } from '../components/console/ResetFiltersButton';
import { Button, Result, Select, Space, Switch, Tooltip, Typography } from 'antd';
import { ReloadOutlined } from '@ant-design/icons';
import { useNavigate } from 'react-router';
import PageFamilyTabs from '../components/PageFamilyTabs';
import { PageMasthead } from '../components/PageMasthead';
import { QuickCommandPalette, type QuickAction } from '../components/CommandPalette';
import { LiveTelemetryPill } from '../components/LiveTelemetryPill';
import { isCatalogRefreshSignal, isConnectionRefreshSignal, useInfraStatusStream } from '../utils/infraStatusStream';
import { fetchConnectionsPage, getLocatorSourcesWithPolicy } from '../api/infrastructure';
import type { InfrastructureConnectionVO } from '../api/infrastructure';
import { useAuthStore } from '../store/auth';
import ConsoleSessionGate from '../components/ConsoleSessionGate';
import { PermissionStateResult } from '../components/PermissionStateResult';
import { LoadFailureAlert } from '../components/LoadFailureAlert';
import { notify } from '../components/NoticeHost';
import SemanticTag, { type SemanticTagTone } from '../components/SemanticTag';
import EmptyState from '../components/EmptyState';
import { ConsoleTable, type ConsoleTableColumn } from '../components/table/ConsoleTable';
import { buildSourcesUrl } from './crossModuleNav';
import { formatDateTime, formatEpochMillis } from '../utils/datetime.ts';
import { requestFailureReason } from '../utils/requestFailure';
import { SearchInput } from '../components/SearchInput';
import { useMediaQuery } from '../hooks/useMediaQuery';
import { useChromeCollapse } from '../hooks/useChromeCollapse';
import {
  STAGE_ORDER, TRIAGE_ORDER, USER_LISTS, applyFilters, scanContextOf, summarizeStages, toPipelineRow, userListCounts,
  type PipelineRow, type StageKey, type StageStatus, type TriageKey, type UserListKey,
} from '../features/pipeline/pipelineView';

const VIEW_PERMISSION = 'infra:connection:view';
const AUTO_REFRESH_MS = 60_000;
const PAGE_SIZE = 200;

const STATUS_COLOR: Record<StageStatus, string> = {
  ok: 'var(--qh-success)',
  warn: 'var(--qh-warning)',
  fail: 'var(--qh-error)',
  unknown: 'var(--qh-text-tertiary)',
  na: 'var(--qh-text-tertiary)',
};

const STAGE_DOT_GLYPH: Record<StageStatus, string> = {
  ok: '●', warn: '◐', fail: '✕', unknown: '○', na: '—',
};

/** 列表语言统一（2026-11-27）：列宽注册表 + 排序 kind + 语义色调映射。 */
const PIPELINE_COL_DEFAULT_WIDTHS: Record<string, number> = {
  /* 2026-12-08：1280 档关闭等比挤压，按每列完整展示徽标/时间/五段圆点定宽（合计 1314）；
     1280 档表内平滑横滚零截字，1440+ 档启用 fitToContainer 贴合容器。 */
  name: 210, stages: 152, lifecycle: 86, triage: 98, parse: 126, connectivity: 184, scan: 96, resource: 94, verifiedAt: 152, actions: 116,
};
const lifecycleTone = (state: string): SemanticTagTone => (
  state === 'offline' ? 'error' : state === 'degraded' ? 'warning' : state === 'unreachable' ? 'warning' : state === 'ok' ? 'success' : 'neutral'
);
const stageTone = (status: StageStatus): SemanticTagTone => (
  status === 'ok' ? 'success' : status === 'warn' ? 'warning' : status === 'fail' ? 'error' : 'neutral'
);
const triageTone = (key: TriageKey): SemanticTagTone => (
  key === 'ok' ? 'success'
    : key === 'offline' || key === 'unparsed' ? 'error'
      : key === 'incomplete' || key === 'unreachable' || key === 'denied' || key === 'mismatch' ? 'warning'
        : 'neutral'
);

interface ScanSource { sourceId?: string | null; scanStatus?: string | null; errorCode?: string | null; lastAttemptAt?: string | null; consecutiveFailures?: number | null; productType?: string | null; environment?: string | null; instanceName?: string | null; }

/** 来源条目 → 匹配键（显式字段优先；缺省时拆 sourceLabel「产品 · 环境 · 实例」）。 */
const sourceKeys = (label: string, raw: { productType?: string | null; environment?: string | null; instanceName?: string | null }): ScanSource & { productType: string; environment: string; instanceName: string } => {
  const parts = String(label || '').split(' · ');
  return {
    productType: (raw.productType || parts[0] || '').trim(),
    environment: (raw.environment || parts[1] || '').trim(),
    instanceName: (raw.instanceName || parts[2] || '').trim(),
  };
};

const PipelinePage: React.FC<{ active?: boolean }> = ({ active = true }) => {
  const navigate = useNavigate();
  const canView = useAuthStore((state) => state.hasPermission(VIEW_PERMISSION));
  const sessionExpired = useAuthStore((state) => state.sessionExpired);
  const hasToken = useAuthStore((state) => Boolean(state.token));
  const permissionsLoaded = useAuthStore((state) => state.permissionsLoaded);
  const permissionsFailed = useAuthStore((state) => state.permissionsFailed);

  const [loading, setLoading] = useState(false);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [rows, setRows] = useState<PipelineRow[]>([]);
  const [updatedAt, setUpdatedAt] = useState<number | null>(null);
  const [refreshPolicy, setRefreshPolicy] = useState<import('../api/infrastructure').LocatorRefreshPolicy | null>(null);
  const [autoRefresh, setAutoRefresh] = useState(true);
  const [keyword, setKeyword] = useState('');
  const [envFilter, setEnvFilter] = useState<string[]>([]);
  const [productFilter, setProductFilter] = useState<string[]>([]);
  const [onlyGaps, setOnlyGaps] = useState(false);
  const [includeOffline, setIncludeOffline] = useState(false);
  const [stageFilter, setStageFilter] = useState<StageKey | null>(null);
  const [attributions, setAttributions] = useState<TriageKey[]>([]);
  const [userList, setUserList] = useState<UserListKey | null>(null);
  const abortRef = useRef<AbortController | null>(null);
  /* 列表语言统一（2026-12-07）：三态本地排序、本地分页、列宽记忆与表内查找全由 ConsoleTable 托管。 */
  const [page, setPage] = useState(1);
  const [pageSize, setPageSize] = useState(30);
  const { collapsed: overviewCollapsed, toggle: toggleOverview } =
    useChromeCollapse('infra.pipeline.overviewCollapsed.v1');
  /* 2026-12-08：仅 ≥1440 宽视口启用容器等比收口；1280 档十列强行等比收缩会把徽标/日期/表头
     压成「未.../METADA.../2026/12/08 0...」不可读——1280 及以下保留完整列宽 + 表内平滑横滚。 */
  const fitColumnWidths = useMediaQuery('(min-width: 1440px)');

  const load = useCallback(async () => {
    abortRef.current?.abort();
    const controller = new AbortController();
    abortRef.current = controller;
    setLoading(true);
    setLoadError(null);
    try {
      const first = await fetchConnectionsPage({ pageNum: 1, pageSize: PAGE_SIZE }, controller.signal);
      let records: InfrastructureConnectionVO[] = first.records || [];
      const total = Number(first.total || records.length);
      for (let pageNum = 2; records.length < total && pageNum <= 6 && !controller.signal.aborted; pageNum += 1) {
        const next = await fetchConnectionsPage({ pageNum, pageSize: PAGE_SIZE }, controller.signal);
        const part = next.records || [];
        if (!part.length) break;
        records = records.concat(part);
      }
      const { sources, refreshPolicy } = await getLocatorSourcesWithPolicy();
      if (!controller.signal.aborted) setRefreshPolicy(refreshPolicy);
      const scanSources = (sources || []).map((s) => ({
        ...sourceKeys(String(s.sourceLabel || ''), {
          productType: s.productType, environment: s.environment, instanceName: s.instanceName,
        }),
        sourceId: s.sourceId,
        scanStatus: s.scanStatus, errorCode: s.errorCode, lastAttemptAt: s.lastAttemptAt,
        consecutiveFailures: s.consecutiveFailures,
        // 2026-11-28：服务端下发的真实实例名集合（sourceLabel 第三段是注册别名，不能用来匹配）
        instanceNames: s.instanceNames ?? null,
      }));
      const built = records.map((c) => {
        const ctx = scanContextOf(c, scanSources);
        return toPipelineRow(c, ctx.matched, ctx);
      });
      if (!controller.signal.aborted) {
        setRows(built);
        setUpdatedAt(Date.now());
      }
    } catch (error) {
      if (!controller.signal.aborted) {
        setLoadError(requestFailureReason(error));
      }
    } finally {
      if (!controller.signal.aborted) setLoading(false);
    }
  }, []);

  useEffect(() => {
    if (!canView) return undefined;
    void load();
    return () => abortRef.current?.abort();
  }, [canView, load]);

  useEffect(() => {
    if (!active || !autoRefresh || !canView) return undefined;
    const timer = window.setInterval(() => { void load(); }, AUTO_REFRESH_MS);
    return () => window.clearInterval(timer);
  }, [active, autoRefresh, canView, load]);

  const sseRefreshTimerRef = useRef<number | null>(null);
  useEffect(() => () => {
    if (sseRefreshTimerRef.current !== null) {
      window.clearTimeout(sseRefreshTimerRef.current);
      sseRefreshTimerRef.current = null;
    }
  }, []);
  const sseStream = useInfraStatusStream({
    enabled: active && hasToken && !sessionExpired && canView,
    onEvent: (event) => {
      if (!isConnectionRefreshSignal(event) && !isCatalogRefreshSignal(event)) {
        return;
      }
      if (sseRefreshTimerRef.current !== null) {
        window.clearTimeout(sseRefreshTimerRef.current);
      }
      sseRefreshTimerRef.current = window.setTimeout(() => {
        sseRefreshTimerRef.current = null;
        void load();
      }, 600);
    },
  });

  const summary = useMemo(() => summarizeStages(rows), [rows]);
  const envOptions = useMemo(() => [...new Set(rows.map((r) => r.env).filter(Boolean))].sort(), [rows]);
  const productOptions = useMemo(() => [...new Set(rows.map((r) => r.product).filter(Boolean))].sort(), [rows]);
  const filtered = useMemo(
    () => applyFilters(rows, { environments: envFilter, productTypes: productFilter, keyword, onlyGaps, stage: stageFilter, attributions, includeOffline, userList }),
    [rows, envFilter, productFilter, keyword, onlyGaps, stageFilter, attributions, includeOffline, userList],
  );
  useEffect(() => {
    setPage(1);
  }, [keyword, envFilter, productFilter, onlyGaps, stageFilter, attributions, includeOffline, userList]);
  const gapTotal = useMemo(
    () => rows.filter((r) => STAGE_ORDER.some(({ key }) => {
      const s = r.stages[key].status;
      return s === 'warn' || s === 'fail' || s === 'unknown';
    })).length,
    [rows],
  );
  const offlineTotal = useMemo(() => rows.filter((r) => r.lifecycle.state === 'offline').length, [rows]);
  const triageCounts = useMemo(() => {
    const counts = new Map<TriageKey, number>();
    for (const r of rows) counts.set(r.triage.key, (counts.get(r.triage.key) || 0) + 1);
    return counts;
  }, [rows]);
  const listCounts = useMemo(() => userListCounts(rows), [rows]);

  if (sessionExpired || !hasToken) return <div className="pipeline-page page-panel"><ConsoleSessionGate /></div>;
  if (!permissionsLoaded && !permissionsFailed) {
    return <div className="pipeline-page page-panel"><PanelSkeleton title rows={8} /></div>;
  }
  if (permissionsFailed) {
    /* 会话过期已在上一道闸门让给 ConsoleSessionGate；此处只剩权限集加载失败
       （网络/服务异常）——与其余三页同一份 PermissionStateResult。 */
    return <div className="pipeline-page page-panel"><PermissionStateResult sessionExpired={false} /></div>;
  }
  if (!canView) {
    return <div className="pipeline-page page-panel"><Result status="403" title="无查看权限" subTitle={`需要权限 ${VIEW_PERMISSION} 才能查看接入链路监控。`} /></div>;
  }

  const resetFilters = () => {
    setKeyword(''); setEnvFilter([]); setProductFilter([]); setOnlyGaps(false); setStageFilter(null); setIncludeOffline(false); setAttributions([]); setUserList(null);
  };
  const activeFilterCount = envFilter.length + productFilter.length + (keyword.trim() ? 1 : 0) + (onlyGaps ? 1 : 0) + (stageFilter ? 1 : 0) + (attributions.length ? 1 : 0) + (userList ? 1 : 0);

  const columns: ConsoleTableColumn<PipelineRow>[] = [
    {
      title: '连接',
      dataIndex: 'name',
      key: 'name',
      width: PIPELINE_COL_DEFAULT_WIDTHS.name,
      sortKind: 'text',
      sortValue: (row) => row.name,
      render: (_: unknown, row: PipelineRow) => (
        <div style={{ display: 'flex', flexDirection: 'column', gap: 2 }}>
          <span style={{ fontFamily: 'var(--qh-mono, monospace)', fontSize: 12 }}>{row.name}</span>
          <Typography.Text type="secondary" style={{ fontSize: 11 }}>{row.product} · {row.env} · {row.instanceName || '实例未标注'}</Typography.Text>
        </div>
      ),
    },
    {
      title: '五段链路',
      key: 'stages',
      width: PIPELINE_COL_DEFAULT_WIDTHS.stages,
      render: (_: unknown, row: PipelineRow) => (
        <span style={{ display: 'inline-flex', gap: 2, alignItems: 'center' }} aria-label="五段链路状态">
          {STAGE_ORDER.map(({ key, label }) => {
            const v = row.stages[key];
            return (
              <Tooltip key={key} title={`${label}：${v.label}${v.detail ? ` — ${v.detail}` : ''}`}>
                <button
                  type="button"
                  aria-label={`${label} ${v.label}`}
                  onClick={() => setStageFilter(key)}
                  style={{
                    background: 'transparent',
                    border: 0,
                    width: 24,
                    height: 24,
                    padding: 0,
                    display: 'inline-flex',
                    alignItems: 'center',
                    justifyContent: 'center',
                    cursor: 'pointer',
                    color: STATUS_COLOR[v.status],
                    fontSize: 13,
                    lineHeight: 1,
                  }}
                >
                  {STAGE_DOT_GLYPH[v.status]}
                </button>
              </Tooltip>
            );
          })}
        </span>
      ),
    },
    {
      title: '链路状态',
      key: 'lifecycle',
      width: PIPELINE_COL_DEFAULT_WIDTHS.lifecycle,
      sortKind: 'status',
      sortValue: (row) => row.lifecycle.label,
      render: (_: unknown, row: PipelineRow) => {
        const lc = row.lifecycle;
        return (
          <Tooltip title={lc.detail}>
            <SemanticTag tone={lifecycleTone(lc.state)}>{lc.label}</SemanticTag>
          </Tooltip>
        );
      },
    },
    {
      title: '归因',
      key: 'triage',
      width: PIPELINE_COL_DEFAULT_WIDTHS.triage,
      sortKind: 'status',
      sortValue: (row) => row.triage.label,
      render: (_: unknown, row: PipelineRow) => (
        <Tooltip title={row.triage.detail}>
          <SemanticTag tone={triageTone(row.triage.key)}>{row.triage.label}</SemanticTag>
        </Tooltip>
      ),
    },
    {
      title: '聚合解析',
      key: 'parse',
      width: PIPELINE_COL_DEFAULT_WIDTHS.parse,
      sortKind: 'status',
      sortValue: (row) => row.parseStatus || '',
      render: (_: unknown, row: PipelineRow) => (
        <Tooltip title={row.stages.config.detail}>
          <SemanticTag tone={stageTone(row.stages.config.status)} className="pipeline-parse-tag">
            {row.parseStatus || '未产出'}
          </SemanticTag>
        </Tooltip>
      ),
    },
    {
      title: '连通',
      dataIndex: 'connectivityStatus',
      key: 'connectivity',
      width: PIPELINE_COL_DEFAULT_WIDTHS.connectivity,
      sortKind: 'status',
      sortValue: (row) => row.stages.connect.label,
      render: (_: unknown, row: PipelineRow) => (
        <Tooltip title={row.stages.connect.detail}>
          <span className="pipeline-connectivity-cell" style={{ color: STATUS_COLOR[row.stages.connect.status], fontSize: 12 }}>
            {row.stages.connect.label}{row.reasonCode ? ` · ${row.reasonCode}` : ''}
          </span>
        </Tooltip>
      ),
    },
    {
      title: '扫描',
      key: 'scan',
      width: PIPELINE_COL_DEFAULT_WIDTHS.scan,
      render: (_: unknown, row: PipelineRow) => (
        <span style={{ fontSize: 12, color: row.scan ? 'var(--qh-text)' : 'var(--qh-text-tertiary)' }}>
          {row.stages.resource.label}
          {row.scan?.errorCode ? <Typography.Text type="secondary" style={{ fontSize: 11, display: 'block' }}>{row.scan.errorCode}</Typography.Text> : null}
          {(row.scan?.consecutiveFailures ?? 0) > 1 ? (
            <Typography.Text type="danger" style={{ fontSize: 11, display: 'block' }}>连续失败 {row.scan!.consecutiveFailures} 次</Typography.Text>
          ) : null}
        </span>
      ),
    },
    {
      title: '归属资源',
      key: 'resource',
      width: PIPELINE_COL_DEFAULT_WIDTHS.resource,
      sortKind: 'number',
      sortValue: (row) => row.resourceCount ?? -1,
      align: 'right',
      render: (_: unknown, row: PipelineRow) => (
        <Tooltip title={row.stages.resource.detail}>
          <span style={{ fontVariantNumeric: 'tabular-nums', color: STATUS_COLOR[row.stages.resource.status] }}>
            {row.resourceCount == null ? '—' : row.resourceCount.toLocaleString()}
          </span>
        </Tooltip>
      ),
    },
    {
      title: '最近验证',
      key: 'verifiedAt',
      width: PIPELINE_COL_DEFAULT_WIDTHS.verifiedAt,
      sortKind: 'time',
      sortValue: (row) => (row.lastVerifiedAt ? (Date.parse(row.lastVerifiedAt) || 0) : 0),
      render: (_: unknown, row: PipelineRow) => (
        <span style={{ fontSize: 12, color: row.lastVerifiedAt ? 'var(--qh-text)' : 'var(--qh-text-tertiary)' }}>
          {row.lastVerifiedAt ? formatDateTime(row.lastVerifiedAt) : '未验证'}
        </span>
      ),
    },
    {
      title: '动作',
      key: 'actions',
      width: PIPELINE_COL_DEFAULT_WIDTHS.actions,
      resizable: false,
      searchable: false,
      render: (_: unknown, row: PipelineRow) => {
        // 2026-11-28：扫描失败/持续失败的行，处置入口应直达**该来源**，而不是把用户
        // 丢回连接中心自己找。sourceId 来自来源目录（scan 上下文已有）。
        const sourceId = row.scan?.sourceId;
        // 扫描侧有任何非成功迹象就给处置入口（fail/warn 都算）；判据取扫描段，
        // 不取归属资源段——「零资源」是归属问题，去来源页看不出来。
        const scanStatus = String(row.scan?.scanStatus || '').toUpperCase();
        const failed = row.stages.resource.status === 'fail'
          || row.stages.resource.status === 'warn'
          || (!!row.scan?.errorCode)
          || scanStatus === 'FAILED' || scanStatus === 'PARTIAL';
        return (
          <Space size={0}>
            <Button type="link" size="small" onClick={() => navigate('#/connections')} title={`到连接中心查看 ${row.name}`}>
              连接中心
            </Button>
            {failed && sourceId ? (
              <Button type="link" size="small" onClick={() => navigate(buildSourcesUrl(sourceId))}
                title="到「接入与规则」定位这条扫描来源">
                处置
              </Button>
            ) : null}
          </Space>
        );
      },
    },
  ];

  return (
    <div className="pipeline-page page-panel infra-list-page">
      <PageMasthead
        title="接入链路"
        subtitle="实例 → 命名空间 → 连接（聚合）→ 连通 → 资源；每 60 秒自动刷新"
        titleExtras={(
          <>
            <LiveTelemetryPill stream={sseStream} />
            <Button
              type="text"
              size="small"
              className="infra-chrome-toggle"
              onClick={toggleOverview}
              aria-expanded={!overviewCollapsed}
              title={overviewCollapsed ? '展开概览（五段链路漏斗）' : '收起概览，给接入链路表让出高度'}
            >
              {overviewCollapsed ? '展开概览' : '收起概览'}
            </Button>
          </>
        )}
        aside={(
          <>
            <Typography.Text type="secondary" style={{ fontSize: 12 }}>
              {updatedAt ? `更新于 ${formatEpochMillis(updatedAt)}` : '尚未加载'}
            </Typography.Text>
            <Switch size="small" checked={autoRefresh} onChange={setAutoRefresh} /> <span style={{ fontSize: 12 }}>自动刷新</span>
            <Button size="small" icon={<ReloadOutlined />} loading={loading} onClick={() => { void load().then(() => notify('接入链路已刷新', { tone: 'success' })); }}>
              刷新
            </Button>
          </>
        )}
      />
      <PageFamilyTabs active="pipeline" />

      {loadError ? (
        <LoadFailureAlert
          style={{ marginTop: 8 }}
          title="加载失败"
          description={loadError}
          onRetry={() => { void load(); }}
        />
      ) : null}

      {/* 五段漏斗：每格显示 已解析/告警/失败/未知 计数，点击下钻；支持随概览一键收起 */}
      {overviewCollapsed ? null : (
        <section className="pipeline-funnel" aria-label="五段链路漏斗" style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(170px, 1fr))', gap: 6, marginTop: 6, flex: '0 0 auto' }}>
          {summary.map((stage) => {
            const active = stageFilter === stage.key;
            const fixed = stage.ok + stage.warn + stage.fail;
            return (
              <button
                key={stage.key}
                type="button"
                onClick={() => setStageFilter(active ? null : stage.key)}
                aria-pressed={active}
                title={stage.total
                  ? `${stage.label}：${stage.ok}/${stage.total} 适用连接正常${stage.na ? `；${stage.na} 条不适用（不计入分母）` : ''}`
                  : `${stage.label}：当前连接类型均不适用（不计入分母）`}
                style={{
                  textAlign: 'left', cursor: 'pointer', padding: '6px 10px',
                  border: `1px solid ${active ? 'var(--qh-primary)' : 'var(--qh-border)'}`,
                  borderRadius: 8, background: active ? 'var(--qh-primary-bg, rgba(53,116,240,0.08))' : 'var(--qh-panel-bg)',
                }}
              >
                <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'baseline' }}>
                  <span style={{ fontSize: 12, color: 'var(--qh-text-secondary)' }}>{stage.label}</span>
                  <span style={{ fontSize: 12, fontVariantNumeric: 'tabular-nums' }}>
                    <strong>{stage.ok}</strong><span style={{ color: 'var(--qh-text-tertiary)' }}>/{stage.total}</span>
                  </span>
                </div>
                <div aria-hidden="true" style={{ height: 4, borderRadius: 2, background: 'var(--qh-border)', margin: '4px 0', overflow: 'hidden', display: 'flex' }}>
                  <i style={{ width: `${stage.total ? (stage.ok / stage.total) * 100 : 0}%`, background: 'var(--qh-success)' }} />
                  <i style={{ width: `${stage.total ? (stage.warn / stage.total) * 100 : 0}%`, background: 'var(--qh-warning)' }} />
                  <i style={{ width: `${stage.total ? (stage.fail / stage.total) * 100 : 0}%`, background: 'var(--qh-error)' }} />
                </div>
                <div style={{ display: 'flex', gap: 8, fontSize: 11, color: 'var(--qh-text-tertiary)', fontVariantNumeric: 'tabular-nums' }}>
                  {stage.warn ? <span style={{ color: 'var(--qh-warning)' }}>告警 {stage.warn}</span> : null}
                  {stage.fail ? <span style={{ color: 'var(--qh-error)' }}>失败 {stage.fail}</span> : null}
                  {stage.unknown ? <span>未知 {stage.unknown}</span> : null}
                  {stage.na ? <span title="产品/环境对该环节不适用，不计入分母">不适用 {stage.na}</span> : null}
                  {!fixed && !stage.unknown && !stage.na ? <span>无数据</span> : null}
                </div>
              </button>
            );
          })}
        </section>
      )}

      <div className="pipeline-toolbar" style={{ display: 'flex', flexWrap: 'wrap', gap: 6, alignItems: 'center', marginTop: 6, flex: '0 0 auto' }}>
        <SearchInput width={260} marginBottom={0} ariaLabel="按连接名 / 实例 / 命名空间筛选接入链路" placeholder="连接名 / 实例 / 命名空间" value={keyword} onChange={setKeyword} />
        <Select mode="multiple" allowClear placeholder="环境" style={{ minWidth: 140 }} value={envFilter} onChange={setEnvFilter} options={envOptions.map((v) => ({ value: v, label: v }))} maxTagCount={2} />
        <Select mode="multiple" allowClear placeholder="产品" style={{ minWidth: 180 }} value={productFilter} onChange={setProductFilter} options={productOptions.map((v) => ({ value: v, label: v }))} maxTagCount={2} />
        <Select
          mode="multiple"
          allowClear
          placeholder="归因"
          style={{ minWidth: 150 }}
          value={attributions}
          onChange={setAttributions}
          maxTagCount={1}
          options={TRIAGE_ORDER.filter((t) => triageCounts.has(t.key)).map((t) => ({
            value: t.key,
            label: `${t.label}（${triageCounts.get(t.key)}）`,
          }))}
        />
        <label style={{ display: 'inline-flex', alignItems: 'center', gap: 6, fontSize: 12 }}>
          <Switch size="small" checked={onlyGaps} onChange={setOnlyGaps} /> 只看有缺口（{gapTotal}）
        </label>
        {USER_LISTS.map((item) => (
          <Button
            key={item.key}
            size="small"
            type={userList === item.key ? 'primary' : 'default'}
            title={item.hint}
            onClick={() => setUserList((current) => (current === item.key ? null : item.key))}
          >
            {item.label}（{listCounts[item.key]}）
          </Button>
        ))}
        <label style={{ display: 'inline-flex', alignItems: 'center', gap: 6, fontSize: 12 }} title="已下线=连通与扫描两条独立证据均失败；默认不参与本页的链路匹配与视图（扫描/来源匹配规则不受影响）">
          <Switch size="small" checked={includeOffline} onChange={setIncludeOffline} /> 显示已下线（{offlineTotal}）
        </label>
        {stageFilter ? (
          <SemanticTag tone="info" closable onClose={() => setStageFilter(null)}>
            下钻：{STAGE_ORDER.find((s) => s.key === stageFilter)?.label}
          </SemanticTag>
        ) : null}
        {activeFilterCount > 0 ? <ResetFiltersButton variant="quiet" onClick={resetFilters} /> : null}
        <span style={{ marginLeft: 'auto', fontSize: 12, color: 'var(--qh-text-tertiary)' }}>
          显示 {filtered.length} / {rows.length}
        </span>
      </div>

      <div className="infra-list-region" style={{ marginTop: 8 }}>
        <ConsoleTable<PipelineRow>
          tableId="pipeline"
          className="infrastructure-table"
          rowKey="id"
          loading={loading}
          storageKey="infra.pipeline.colWidths.v1"
          search="hotkey"
          /* 2026-12-02：「五段链路」列只有 render、没有 dataIndex，列取值器取不到它的状态；
             表内查找若只靠列值，就只能匹配连接名（快速定位在排障场景恰好最需要看段状态）。
             显式给出全行文本口径：连接 + 环境/产品/实例/命名空间 + 各段状态与原因。 */
          findTextOf={(row) => [
            row.name, row.env, row.product, row.instanceName, row.namespaceId,
            ...STAGE_ORDER.map(({ key }) => row.stages[key]?.status ?? ''),
            row.reasonCode ?? '',
          ].join(' ')}
          columns={columns}
          data={filtered}
          /* 2026-12-07：全量排序 + 本地分页由 ConsoleTable 统一托管；visibility=always 维持「始终给出总数与翻页」。 */
          pagination={{
            page,
            pageSize,
            visibility: 'always',
            showSizeChanger: true,
            className: 'infra-list-pager',
            onChange: (nextPage, nextSize) => {
              setPage(nextPage);
              setPageSize(nextSize);
            },
          }}
          /* 2026-12-01：max-content 会让「链路状态/聚合解析/连通」按内容最小宽反推，
             十列合计 1260 > 容器 1184，末两列被推出视口（截图实报）。改固定布局：
             列宽按注册表 1:1 渲染，总宽不足处由容器补齐，内容单行省略。
             2026-12-02：scroll.x=1116 与注册表和（1196）不一致 → 1440 下常驻一条
             17px 的横向滚动条（截图实拍）。交回引擎 fitToContainer：按容器等比收缩
             （注册表仍是比例基数），用户手动调过列宽则让位偏好、允许横滚。 */
          tableLayout="fixed"
          scroll={{ x: 'max-content' }}
          fitToContainer={fitColumnWidths}
          minWidthOf={(key) => (
            key === 'connectivity' ? 164
              : key === 'stages' ? 146
                : key === 'verifiedAt' ? 142
                  : key === 'parse' ? 116
                    : key === 'actions' ? 110
                      : key === 'resource' ? 86
                        : key === 'lifecycle' ? 80
                          : key === 'triage' ? 90
                            : undefined
          )}
          emptyText={(
            <EmptyState description="没有匹配当前筛选的接入链路">
              <ResetFiltersButton size="small" onClick={resetFilters} />
            </EmptyState>
          )}
        />
      </div>

      <Typography.Paragraph type="secondary" className="infra-list-footnote">
        口径：<strong>连接解析</strong>=连接聚合解析结果（parseStatus）；<strong>连通验证</strong>=只读探测，生产不主动探测；
        <strong>不适用</strong>（产品无验证器 / 无扫描源 / 本环境未接入扫描）不计入分母，也不算缺口；
        <strong>—（未知）≠ 0（确实没有）</strong>；SOURCE_DISABLED（未启用）单列灰色、不算失败。
        归因：已下线（连通+扫描双证据失败，默认不参与本页链路匹配）、未解析（聚合无状态/ERROR）、匹配不上（有扫描源但实例未对上或零资源）、
        连通失败（网络层连不上）、认证/权限受限（可达但拿不到数据）、仅元数据。五段圆点：●正常 ◐告警 ✕失败 ○未知 —不适用。
      </Typography.Paragraph>
      <QuickCommandPalette
        actions={[
          {
            id: 'pipeline-refresh',
            label: '刷新接入链路状态',
            hint: '本页操作',
            keywords: ['refresh', 'reload', '刷新', '链路'],
            run: () => { void load(); },
          },
          {
            id: 'pipeline-reset-filters',
            label: '清除当前筛选条件',
            hint: '本页操作',
            keywords: ['reset', 'clear', '重置', '筛选'],
            run: () => resetFilters(),
          },
          {
            id: 'pipeline-toggle-auto-refresh',
            label: autoRefresh ? '关闭 30 秒自动刷新' : '开启 30 秒自动刷新',
            hint: '本页操作',
            keywords: ['auto', 'refresh', '自动刷新', '轮询'],
            run: () => setAutoRefresh((prev) => !prev),
          },
        ] satisfies QuickAction[]}
      />
      {refreshPolicy?.known && !refreshPolicy.staleRefreshEnabled ? (
        <Typography.Paragraph type="warning" className="infra-list-footnote">
          自动重扫已关闭：本页数据只反映「最近一次扫描」的结果，来源不会自动更新。
          {refreshPolicy.hint ? ` ${refreshPolicy.hint}` : ''}
        </Typography.Paragraph>
      ) : null}
    </div>
  );
};

export default PipelinePage;
