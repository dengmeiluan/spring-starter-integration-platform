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
import { Alert, Button, Input, Result, Select, Skeleton, Switch, Table, Tag, Tooltip, Typography } from 'antd';
import { ReloadOutlined } from '@ant-design/icons';
import { useNavigate } from 'react-router';
import { fetchConnectionsPage, getLocatorSources } from '../api/infrastructure';
import type { InfrastructureConnectionVO } from '../api/infrastructure';
import { useAuthStore } from '../store/auth';
import ConsoleSessionGate from '../components/ConsoleSessionGate';
import { notify } from '../components/NoticeHost';
import { formatDateTime } from '../utils/datetime';
import {
  STAGE_ORDER, applyFilters, matchScan, summarizeStages, toPipelineRow,
  type PipelineRow, type StageKey, type StageStatus,
} from '../features/pipeline/pipelineView';

const VIEW_PERMISSION = 'infra:connection:view';
const AUTO_REFRESH_MS = 60_000;
const PAGE_SIZE = 200;

const STATUS_COLOR: Record<StageStatus, string> = {
  ok: 'var(--qh-success)',
  warn: 'var(--qh-warning)',
  fail: 'var(--qh-error)',
  unknown: 'var(--qh-text-tertiary)',
};

const STAGE_DOT_GLYPH: Record<StageStatus, string> = {
  ok: '●', warn: '◐', fail: '✕', unknown: '○',
};

interface ScanSource { scanStatus?: string | null; errorCode?: string | null; lastAttemptAt?: string | null; productType?: string | null; environment?: string | null; instanceName?: string | null; }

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
  const permissionsLoaded = useAuthStore((state) => state.permissionsLoaded);
  const permissionsFailed = useAuthStore((state) => state.permissionsFailed);

  const [loading, setLoading] = useState(false);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [rows, setRows] = useState<PipelineRow[]>([]);
  const [updatedAt, setUpdatedAt] = useState<number | null>(null);
  const [autoRefresh, setAutoRefresh] = useState(true);
  const [keyword, setKeyword] = useState('');
  const [envFilter, setEnvFilter] = useState<string[]>([]);
  const [productFilter, setProductFilter] = useState<string[]>([]);
  const [onlyGaps, setOnlyGaps] = useState(false);
  const [includeOffline, setIncludeOffline] = useState(false);
  const [stageFilter, setStageFilter] = useState<StageKey | null>(null);
  const abortRef = useRef<AbortController | null>(null);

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
      const sources = await getLocatorSources();
      const scanSources = (sources || []).map((s) => ({
        ...sourceKeys(String(s.sourceLabel || ''), {
          productType: s.productType, environment: s.environment, instanceName: s.instanceName,
        }),
        scanStatus: s.scanStatus, errorCode: s.errorCode, lastAttemptAt: s.lastAttemptAt,
      }));
      const built = records.map((c) => toPipelineRow(c, matchScan(c, scanSources)));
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
    () => applyFilters(rows, { environments: envFilter, productTypes: productFilter, keyword, onlyGaps, stage: stageFilter, includeOffline }),
    [rows, envFilter, productFilter, keyword, onlyGaps, stageFilter, includeOffline],
  );
  const gapTotal = useMemo(
    () => rows.filter((r) => STAGE_ORDER.some(({ key }) => r.stages[key].status !== 'ok')).length,
    [rows],
  );
  const offlineTotal = useMemo(() => rows.filter((r) => r.lifecycle.state === 'offline').length, [rows]);

  if (sessionExpired) return <div className="pipeline-page page-panel"><ConsoleSessionGate /></div>;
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
    setKeyword(''); setEnvFilter([]); setProductFilter([]); setOnlyGaps(false); setStageFilter(null); setIncludeOffline(false);
  };
  const activeFilterCount = envFilter.length + productFilter.length + (keyword.trim() ? 1 : 0) + (onlyGaps ? 1 : 0) + (stageFilter ? 1 : 0);

  const columns = [
    {
      title: '连接',
      dataIndex: 'name',
      key: 'name',
      width: 240,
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
      width: 200,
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
                  style={{ background: 'transparent', border: 0, padding: 0, cursor: 'pointer', color: STATUS_COLOR[v.status], fontSize: 13, lineHeight: 1 }}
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
      width: 96,
      render: (_: unknown, row: PipelineRow) => {
        const lc = row.lifecycle;
        const color = lc.state === 'offline' ? 'red' : lc.state === 'degraded' ? 'volcano' : lc.state === 'unreachable' ? 'gold' : lc.state === 'ok' ? 'green' : 'default';
        return (
          <Tooltip title={lc.detail}>
            <Tag color={color} style={{ marginInlineEnd: 0 }}>{lc.label}</Tag>
          </Tooltip>
        );
      },
    },
    {
      title: '解析状态',
      key: 'parse',
      width: 110,
      render: (_: unknown, row: PipelineRow) => (
        <Tag color={row.stages.config.status === 'ok' ? 'green' : row.stages.config.status === 'warn' ? 'gold' : row.stages.config.status === 'fail' ? 'red' : 'default'}>
          {row.parseStatus || '未知'}
        </Tag>
      ),
    },
    {
      title: '连通',
      dataIndex: 'connectivityStatus',
      key: 'connectivity',
      width: 120,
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
      width: 130,
      render: (_: unknown, row: PipelineRow) => (
        <span style={{ fontSize: 12, color: row.scan ? 'var(--qh-text)' : 'var(--qh-text-tertiary)' }}>
          {row.stages.resource.label}
          {row.scan?.errorCode ? <Typography.Text type="secondary" style={{ fontSize: 11, display: 'block' }}>{row.scan.errorCode}</Typography.Text> : null}
        </span>
      ),
    },
    {
      title: '归属资源',
      key: 'resource',
      width: 90,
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
      width: 150,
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
      render: (_: unknown, row: PipelineRow) => (
        <Button type="link" size="small" onClick={() => navigate('#/connections')} title={`到连接中心查看 ${row.name}`}>
          连接中心
        </Button>
      ),
    },
  ];

  return (
    <div className="pipeline-page page-panel">
      <header className="page-masthead">
        <div className="page-masthead-main">
          <Typography.Title level={4} className="page-masthead-title">接入链路</Typography.Title>
          <Typography.Text type="secondary">
            实例 → 命名空间 → 配置 → 连接 → 资源 五段解析健康；点漏斗或圆点可下钻，每 60 秒自动刷新
          </Typography.Text>
        </div>
        <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            {updatedAt ? `更新于 ${formatDateTime(new Date(updatedAt).toISOString())}` : '尚未加载'}
          </Typography.Text>
          <Switch size="small" checked={autoRefresh} onChange={setAutoRefresh} /> <span style={{ fontSize: 12 }}>自动刷新</span>
          <Button size="small" icon={<ReloadOutlined />} loading={loading} onClick={() => { void load().then(() => notify('接入链路已刷新', { tone: 'success' })); }}>
            刷新
          </Button>
        </div>
      </header>

      {loadError ? <Alert type="error" showIcon style={{ marginTop: 8 }} message="加载失败" description={loadError} /> : null}

      {/* 五段漏斗：每格显示 已解析/告警/失败/未知 计数，点击下钻 */}
      <section aria-label="五段链路漏斗" style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(180px, 1fr))', gap: 8, marginTop: 8 }}>
        {summary.map((stage) => {
          const active = stageFilter === stage.key;
          const fixed = stage.ok + stage.warn + stage.fail;
          return (
            <button
              key={stage.key}
              type="button"
              onClick={() => setStageFilter(active ? null : stage.key)}
              aria-pressed={active}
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
                {!fixed && !stage.unknown ? <span>无数据</span> : null}
              </div>
            </button>
          );
        })}
      </section>

      <div style={{ display: 'flex', flexWrap: 'wrap', gap: 8, alignItems: 'center', marginTop: 10 }}>
        <Input.Search allowClear placeholder="连接名 / 实例 / 命名空间" style={{ width: 260 }} value={keyword} onChange={(e) => setKeyword(e.target.value)} />
        <Select mode="multiple" allowClear placeholder="环境" style={{ minWidth: 140 }} value={envFilter} onChange={setEnvFilter} options={envOptions.map((v) => ({ value: v, label: v }))} maxTagCount={2} />
        <Select mode="multiple" allowClear placeholder="产品" style={{ minWidth: 180 }} value={productFilter} onChange={setProductFilter} options={productOptions.map((v) => ({ value: v, label: v }))} maxTagCount={2} />
        <label style={{ display: 'inline-flex', alignItems: 'center', gap: 6, fontSize: 12 }}>
          <Switch size="small" checked={onlyGaps} onChange={setOnlyGaps} /> 只看有缺口（{gapTotal}）
        </label>
        <label style={{ display: 'inline-flex', alignItems: 'center', gap: 6, fontSize: 12 }} title="已下线=连通与扫描两条独立证据均失败；默认不参与匹配，也不出现在本视图">
          <Switch size="small" checked={includeOffline} onChange={setIncludeOffline} /> 显示已下线（{offlineTotal}）
        </label>
        {stageFilter ? (
          <Tag closable onClose={() => setStageFilter(null)} color="processing">
            下钻：{STAGE_ORDER.find((s) => s.key === stageFilter)?.label}
          </Tag>
        ) : null}
        {activeFilterCount > 0 ? <Button type="link" size="small" onClick={resetFilters}>清除筛选</Button> : null}
        <span style={{ marginLeft: 'auto', fontSize: 12, color: 'var(--qh-text-tertiary)' }}>
          显示 {filtered.length} / {rows.length}
        </span>
      </div>

      <Table<PipelineRow>
        size="small"
        rowKey="id"
        loading={loading}
        columns={columns}
        dataSource={filtered}
        pagination={{ pageSize: 30, showSizeChanger: false, showTotal: (n) => `共 ${n} 行` }}
        scroll={{ x: 1120 }}
        style={{ marginTop: 8 }}
      />

      <Typography.Paragraph type="secondary" style={{ fontSize: 11, marginTop: 8 }}>
        口径：<strong>—（未知）≠ 0（确实没有）</strong>；SOURCE_DISABLED（未启用）单列灰色、不算失败；生产连接不主动探测，
        其连通结论来自平台只读扫描证据。五段圆点：●正常 ◐告警 ✕失败 ○未知。
        <strong>已下线</strong>（连通与扫描双证据失败）默认不参与匹配、不在本视图显示。
      </Typography.Paragraph>
    </div>
  );
};

export default PipelinePage;
