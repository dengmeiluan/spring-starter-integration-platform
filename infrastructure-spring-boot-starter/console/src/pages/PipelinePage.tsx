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
import { Alert, Button, Input, Result, Select, Skeleton, Space, Switch, Table, Tag, Tooltip, Typography } from 'antd';
import { ReloadOutlined } from '@ant-design/icons';
import { useNavigate } from 'react-router';
import PageFamilyTabs from '../components/PageFamilyTabs';
import { fetchConnectionsPage, getLocatorSourcesWithPolicy } from '../api/infrastructure';
import type { InfrastructureConnectionVO } from '../api/infrastructure';
import { useAuthStore } from '../store/auth';
import ConsoleSessionGate from '../components/ConsoleSessionGate';
import { notify } from '../components/NoticeHost';
import SemanticTag, { type SemanticTagTone } from '../components/SemanticTag';
import EmptyState from '../components/EmptyState';
import { ConsolePager, consoleSortIcon, sortCycleLabel, type SortKind } from '../components/console/tableKit';
import { createHeaderResizeCell } from '../components/table/HeaderResizeCell';
import { useColumnWidths } from '../hooks/useColumnWidths';
import { PANEL_COL_MAX_WIDTH, PANEL_COL_MIN_WIDTH } from '../features/resource-locator/panelTableView.ts';
import { beginTableColumnResize } from '../utils/tableColumnResize';
import { yieldedRowWidths } from '../utils/panelColumnYield';
import { buildSourcesUrl } from './crossModuleNav';
import { formatDateTime } from '../utils/datetime';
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
  /* 2026-12-01：1440 内容宽实测 1184，旧默认合计 1366 → 末两列被推出视口（截图实报
     「最近验证」整列不可见）。按内容密度重排到 1116：连接名 200（双行身份仍在），
     五段链路 160（5×24 圆点 + 4×6 间距），其余列按 84–132 收敛。 */
  name: 180, stages: 140, lifecycle: 84, triage: 96, parse: 84, connectivity: 120, scan: 96, resource: 72, verifiedAt: 132, actions: 112,
};
const PIPELINE_SORT_KIND: Record<string, SortKind> = {
  name: 'text', lifecycle: 'text', triage: 'text', parse: 'text', resource: 'number', verifiedAt: 'time',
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

const PipelinePage: React.FC = () => {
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
  /* 列表语言统一（2026-11-27）：受控三态排序 + 列宽记忆（可见手柄/右侧让位/键盘）+ 统一分页/空态。 */
  const [sortState, setSortState] = useState<{ key: string; order: 'ascend' | 'descend' } | null>(null);
  const [page, setPage] = useState(1);
  const [pageSize, setPageSize] = useState(30);
  const { colWidths, resetColumnWidth, setColumnWidths } = useColumnWidths('infra.pipeline.colWidths.v1');
  const colWidthOf = useCallback(
    (key: string) => colWidths[key] ?? PIPELINE_COL_DEFAULT_WIDTHS[key] ?? 120,
    [colWidths],
  );
  const resizeCell = useMemo(() => createHeaderResizeCell({
    min: PANEL_COL_MIN_WIDTH,
    max: PANEL_COL_MAX_WIDTH,
    widthOf: colWidthOf,
    onDragStart: (key, event) => beginTableColumnResize({
      event,
      key,
      baseWidth: colWidthOf(key),
      minWidth: PANEL_COL_MIN_WIDTH,
      maxWidth: PANEL_COL_MAX_WIDTH,
      onCommit: (widths) => setColumnWidths(widths),
    }),
    onCommitWidths: (widths) => setColumnWidths(widths),
    onReset: (key) => resetColumnWidth(key),
    onKeyDown: (key, event) => {
      const cell = (event.currentTarget as HTMLElement).closest('th');
      if (event.key === 'Home') {
        event.preventDefault();
        resetColumnWidth(key);
        return;
      }
      if (event.key !== 'ArrowLeft' && event.key !== 'ArrowRight') {
        return;
      }
      event.preventDefault();
      const base = cell ? Math.round(cell.getBoundingClientRect().width) : colWidthOf(key);
      const step = event.shiftKey ? 24 : 8;
      const { next, changed } = yieldedRowWidths({
        row: cell?.parentElement ?? null,
        key,
        px: base + (event.key === 'ArrowRight' ? step : -step),
        min: PANEL_COL_MIN_WIDTH,
        max: PANEL_COL_MAX_WIDTH,
      });
      if (changed) {
        setColumnWidths(next);
      }
    },
  }), [colWidthOf, resetColumnWidth, setColumnWidths]);
  const sortPropsOf = (key: string, label: string) => {
    const kind = PIPELINE_SORT_KIND[key] ?? 'text';
    const current = sortState?.key === key ? sortState.order : null;
    const sortDirections: Array<'ascend' | 'descend' | null> = kind === 'text'
      ? ['ascend', 'descend', null]
      : ['descend', 'ascend', null];
    return {
      sortIcon: consoleSortIcon,
      sortDirections,
      sortOrder: current,
      showSorterTooltip: { title: sortCycleLabel(label, kind) },
    };
  };
  const resizeHeaderOf = (key: string) => ({
    'data-panel-resizable': key,
    'data-resizable': key,
  } as unknown as React.TdHTMLAttributes<HTMLTableCellElement>);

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
        setLoadError(error instanceof Error ? error.message : '加载失败');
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
    if (!autoRefresh || !canView) return undefined;
    const timer = window.setInterval(() => { void load(); }, AUTO_REFRESH_MS);
    return () => window.clearInterval(timer);
  }, [autoRefresh, canView, load]);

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
  const paged = useMemo(
    () => filtered.slice((page - 1) * pageSize, page * pageSize),
    [filtered, page, pageSize],
  );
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
    return <div className="pipeline-page page-panel"><Skeleton active title paragraph={{ rows: 8 }} /></div>;
  }
  if (permissionsFailed) {
    return <div className="pipeline-page page-panel"><Result status="warning" title="会话或权限状态不可用" subTitle="请重新加载页面；若持续出现，请联系管理员确认控制台会话。" /></div>;
  }
  if (!canView) {
    return <div className="pipeline-page page-panel"><Result status="403" title="无查看权限" subTitle={`需要权限 ${VIEW_PERMISSION} 才能查看接入链路监控。`} /></div>;
  }

  const resetFilters = () => {
    setKeyword(''); setEnvFilter([]); setProductFilter([]); setOnlyGaps(false); setStageFilter(null); setIncludeOffline(false); setAttributions([]); setUserList(null);
  };
  const activeFilterCount = envFilter.length + productFilter.length + (keyword.trim() ? 1 : 0) + (onlyGaps ? 1 : 0) + (stageFilter ? 1 : 0) + (attributions.length ? 1 : 0) + (userList ? 1 : 0);

  const columns = [
    {
      title: '连接',
      dataIndex: 'name',
      key: 'name',
      width: colWidthOf('name'),
      onHeaderCell: () => resizeHeaderOf('name'),
      ...sortPropsOf('name', '连接'),
      sorter: (a: PipelineRow, b: PipelineRow) => String(a.name).localeCompare(String(b.name)),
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
      width: colWidthOf('stages'),
      onHeaderCell: () => resizeHeaderOf('stages'),
      render: (_: unknown, row: PipelineRow) => (
        <span style={{ display: 'inline-flex', gap: 6, alignItems: 'center' }} aria-label="五段链路状态">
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
      width: colWidthOf('lifecycle'),
      onHeaderCell: () => resizeHeaderOf('lifecycle'),
      ...sortPropsOf('lifecycle', '链路状态'),
      sorter: (a: PipelineRow, b: PipelineRow) => String(a.lifecycle.label).localeCompare(String(b.lifecycle.label)),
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
      width: colWidthOf('triage'),
      onHeaderCell: () => resizeHeaderOf('triage'),
      ...sortPropsOf('triage', '归因'),
      sorter: (a: PipelineRow, b: PipelineRow) => a.triage.label.localeCompare(b.triage.label),
      render: (_: unknown, row: PipelineRow) => (
        <Tooltip title={row.triage.detail}>
          <SemanticTag tone={triageTone(row.triage.key)}>{row.triage.label}</SemanticTag>
        </Tooltip>
      ),
    },
    {
      title: '聚合解析',
      key: 'parse',
      width: colWidthOf('parse'),
      onHeaderCell: () => resizeHeaderOf('parse'),
      ...sortPropsOf('parse', '聚合解析'),
      sorter: (a: PipelineRow, b: PipelineRow) => String(a.parseStatus || '').localeCompare(String(b.parseStatus || '')),
      render: (_: unknown, row: PipelineRow) => (
        <Tooltip title={row.stages.config.detail}>
          <SemanticTag tone={stageTone(row.stages.config.status)}>
            {row.parseStatus || '未产出'}
          </SemanticTag>
        </Tooltip>
      ),
    },
    {
      title: '连通',
      dataIndex: 'connectivityStatus',
      key: 'connectivity',
      width: colWidthOf('connectivity'),
      onHeaderCell: () => resizeHeaderOf('connectivity'),
      ...sortPropsOf('connectivity', '连通'),
      sorter: (a: PipelineRow, b: PipelineRow) => String(a.stages.connect.label).localeCompare(String(b.stages.connect.label)),
      render: (value: string, row: PipelineRow) => (
        <Tooltip title={row.stages.connect.detail}>
          <span style={{ color: STATUS_COLOR[row.stages.connect.status], fontSize: 12 }}>
            {row.stages.connect.label}{row.reasonCode ? ` · ${row.reasonCode}` : ''}
          </span>
        </Tooltip>
      ),
    },
    {
      title: '扫描',
      key: 'scan',
      width: colWidthOf('scan'),
      onHeaderCell: () => resizeHeaderOf('scan'),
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
      width: colWidthOf('resource'),
      onHeaderCell: () => resizeHeaderOf('resource'),
      ...sortPropsOf('resource', '归属资源'),
      sorter: (a: PipelineRow, b: PipelineRow) => (a.resourceCount ?? -1) - (b.resourceCount ?? -1),
      align: 'right' as const,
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
      width: colWidthOf('verifiedAt'),
      onHeaderCell: () => resizeHeaderOf('verifiedAt'),
      ...sortPropsOf('verifiedAt', '最近验证'),
      sorter: (a: PipelineRow, b: PipelineRow) => (
        (a.lastVerifiedAt ? Date.parse(a.lastVerifiedAt) : 0) - (b.lastVerifiedAt ? Date.parse(b.lastVerifiedAt) : 0)
      ),
      render: (_: unknown, row: PipelineRow) => (
        <span style={{ fontSize: 12, color: row.lastVerifiedAt ? 'var(--qh-text)' : 'var(--qh-text-tertiary)' }}>
          {row.lastVerifiedAt ? formatDateTime(row.lastVerifiedAt) : '未验证'}
        </span>
      ),
    },
    {
      title: '动作',
      key: 'actions',
      width: 120,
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
      <header className="page-masthead">
        <div className="page-masthead-main">
          <Typography.Title level={1} className="page-masthead-title">接入链路</Typography.Title>
          <Typography.Text type="secondary" className="page-masthead-subtitle">
            实例 → 命名空间 → 连接（聚合）→ 连通 → 资源；每 60 秒自动刷新
          </Typography.Text>
        </div>
        <div className="page-masthead-aside" style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            {updatedAt ? `更新于 ${formatDateTime(new Date(updatedAt).toISOString())}` : '尚未加载'}
          </Typography.Text>
          <Switch size="small" checked={autoRefresh} onChange={setAutoRefresh} /> <span style={{ fontSize: 12 }}>自动刷新</span>
          <Button size="small" icon={<ReloadOutlined />} loading={loading} onClick={() => { void load().then(() => notify('接入链路已刷新', { tone: 'success' })); }}>
            刷新
          </Button>
        </div>
      </header>
      <PageFamilyTabs active="pipeline" />

      {loadError ? <Alert type="error" showIcon style={{ marginTop: 8 }} message="加载失败" description={loadError} /> : null}

      {/* 五段漏斗：每格显示 已解析/告警/失败/未知 计数，点击下钻 */}
      <section className="pipeline-funnel" aria-label="五段链路漏斗" style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(180px, 1fr))', gap: 8, marginTop: 8, flex: '0 0 auto' }}>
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
                textAlign: 'left', cursor: 'pointer', padding: '8px 10px',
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
              <div aria-hidden="true" style={{ height: 4, borderRadius: 2, background: 'var(--qh-border)', margin: '6px 0', overflow: 'hidden', display: 'flex' }}>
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

      <div className="pipeline-toolbar" style={{ display: 'flex', flexWrap: 'wrap', gap: 8, alignItems: 'center', marginTop: 10, flex: '0 0 auto' }}>
        <Input.Search allowClear placeholder="连接名 / 实例 / 命名空间" style={{ width: 260 }} value={keyword} onChange={(e) => setKeyword(e.target.value)} />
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
          <Tag closable onClose={() => setStageFilter(null)}>
            下钻：{STAGE_ORDER.find((s) => s.key === stageFilter)?.label}
          </Tag>
        ) : null}
        {activeFilterCount > 0 ? <Button type="link" size="small" onClick={resetFilters}>清除筛选</Button> : null}
        <span style={{ marginLeft: 'auto', fontSize: 12, color: 'var(--qh-text-tertiary)' }}>
          显示 {filtered.length} / {rows.length}
        </span>
      </div>

      <div className="infra-list-region" style={{ marginTop: 8 }}>
        <Table<PipelineRow>
          className="infrastructure-table"
          size="small"
          rowKey="id"
          loading={loading}
          components={{ header: { cell: resizeCell } }}
          columns={columns}
          dataSource={paged}
          pagination={false}
          onChange={(_pagination, _filters, sorter) => {
            const single = Array.isArray(sorter) ? sorter[0] : sorter;
            const order = single?.order;
            setSortState(order ? { key: String(single.columnKey ?? ''), order } : null);
          }}
          /* 2026-12-01：max-content 会让「链路状态/聚合解析/连通」按内容最小宽反推，
             十列合计 1260 > 容器 1184，末两列被推出视口（截图实报）。改固定布局：
             列宽按注册表 1:1 渲染，总宽不足处由容器补齐，内容单行省略。 */
          tableLayout="fixed"
          scroll={{ x: 1116 }}
          locale={{
            emptyText: (
              <EmptyState description="没有匹配当前筛选的接入链路">
                <Button size="small" onClick={resetFilters}>清除全部筛选</Button>
              </EmptyState>
            ),
          }}
        />
      </div>
      <div className="infra-list-pager">
        <ConsolePager
          total={filtered.length}
          page={page}
          pageSize={pageSize}
          onChange={(nextPage, nextSize) => {
            setPage(nextPage);
            setPageSize(nextSize);
          }}
        />
      </div>

      <Typography.Paragraph type="secondary" className="infra-list-footnote">
        口径：<strong>连接解析</strong>=连接聚合解析结果（parseStatus）；<strong>连通验证</strong>=只读探测，生产不主动探测；
        <strong>不适用</strong>（产品无验证器 / 无扫描源 / 本环境未接入扫描）不计入分母，也不算缺口；
        <strong>—（未知）≠ 0（确实没有）</strong>；SOURCE_DISABLED（未启用）单列灰色、不算失败。
        归因：已下线（连通+扫描双证据失败，默认不参与本页链路匹配）、未解析（聚合无状态/ERROR）、匹配不上（有扫描源但实例未对上或零资源）、
        连通失败（网络层连不上）、认证/权限受限（可达但拿不到数据）、仅元数据。五段圆点：●正常 ◐告警 ✕失败 ○未知 —不适用。
      </Typography.Paragraph>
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
