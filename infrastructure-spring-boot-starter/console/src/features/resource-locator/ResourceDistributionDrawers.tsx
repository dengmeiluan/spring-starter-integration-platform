/**
 * 资源分布可视化·React 层（统一收编进 ConsoleDrawer + ConsoleTable + SemanticTag + EmptyState）。
 *
 * 三件套的渲染壳（纯逻辑在 resourceDistributionView.ts，node:test 直测那边）：
 * ① MemberHistogramStrip：读数带下的「规模分布」横条；
 * ② InstanceTypeMatrixDrawer：实例×资源类型热力矩阵（ConsoleDrawer + ConsoleTable）；
 * ③ AdoptionAuditDrawer：跨源收养与孤儿审计（ConsoleDrawer + 两张 ConsoleTable）。
 */
import React from 'react';
import { formatEpochMillis } from '../../utils/datetime.ts';
import { Button, Tooltip, Typography } from 'antd';
import { ConsoleDrawer } from '../../components/ConsoleDrawer';
import { ConsoleTable, type ConsoleTableColumn } from '../../components/table/ConsoleTable';
import EmptyState from '../../components/EmptyState';
import { PanelSkeleton } from '../../components/console/PanelSkeleton';
import SemanticTag, { EnvTag, ScanStatusBadge } from '../../components/SemanticTag';
import { StatusDot } from '../../components/StatusDot';
import { ResourceMatrixHeatmap } from '../../components/charts/ResourceMatrixHeatmap';
import { scanStatusPresentation } from './scanTimelineView';
import { providerTypeLabel, resourceTypeLabel } from './resourceLocatorView';
import { buildSourcesUrl, postCrossModuleNavToHost } from '../../pages/crossModuleNav';
// 经 vite alias，'react-router' 即 shell/reactRouterShim——0 参调用工厂取导航闭包
import { useNavigate as navigateConsoleRoute } from '../../shell/reactRouterShim';
import {
  type AdoptionGroupView,
  type MatrixCellTone,
  type MatrixRow,
  type MemberHistogramBucket,
  accumulateAdoptionAudit,
  adoptionGroupViews,
  matrixCellTone,
  pivotInstanceTypeMatrix,
} from './resourceDistributionView';
import {
  getAdoptionAudit,
  type AdoptionAuditVO,
  type InstanceTypeMatrixVO,
} from '../../api/infrastructure';

const navigateInConsole = navigateConsoleRoute();

type OrphanSuspectRow = AdoptionAuditVO['orphanSuspects'][number];

/* ═══ ① 规模分布横条 ═══ */

export function MemberHistogramStrip({ buckets }: { buckets: readonly MemberHistogramBucket[] }) {
  return (
    <div
      className="infra-member-histogram"
      aria-label="逻辑资源规模分布"
      style={{ display: 'flex', flexWrap: 'wrap', gap: '4px 16px', padding: '2px 0 4px', fontSize: 12 }}
    >
      <Typography.Text type="secondary" style={{ alignSelf: 'center' }}>规模分布</Typography.Text>
      {buckets.map((bucket) => (
        <Tooltip
          key={bucket.key}
          trigger={['hover', 'focus']}
          title={`${bucket.label} 成员：${bucket.groupCount.toLocaleString()} 组 · 共 ${bucket.memberSum.toLocaleString()} 个物理成员 · 占组数 ${(bucket.share * 100).toFixed(1)}%`}
        >
          {/* span 模拟可聚焦读数（Tooltip focus 触发的键盘可达口径，readout-cell 先例） */}
          <span
            className="infra-member-histogram-bucket"
            tabIndex={0}
            aria-label={`${bucket.label} 成员：${bucket.groupCount} 组`}
            style={{ display: 'inline-flex', alignItems: 'center', gap: 6, minWidth: 132, flex: '0 1 auto' }}
          >
            <span style={{ color: 'var(--qh-text-secondary)', minWidth: 34 }}>{bucket.label}</span>
            <span className="infra-heading-coverage-track infra-member-histogram-track" aria-hidden="true" style={{ width: 56 }}>
              <span
                className="infra-heading-coverage-fill infra-member-histogram-fill"
                style={{ width: `${bucket.barPercent}%` }}
              />
            </span>
            <span style={{ fontVariantNumeric: 'tabular-nums', color: 'var(--qh-primary)' }}>
              {bucket.groupCount.toLocaleString()} 组
            </span>
            <span style={{ fontVariantNumeric: 'tabular-nums', color: 'var(--qh-text-tertiary)' }}>
              /{bucket.memberSum.toLocaleString()}
            </span>
          </span>
        </Tooltip>
      ))}
    </div>
  );
}

/* ═══ ② 实例×类型热力矩阵抽屉 ═══ */

/** tone → 格样式（全部 token 派生：低=中性填充、中=主色淡底、高=主色淡底+主色描边加粗）。 */
const MATRIX_TONE_STYLES: Record<Exclude<MatrixCellTone, 'empty'>, React.CSSProperties> = {
  low: { background: 'var(--infra-fill)', color: 'var(--qh-text-secondary)' },
  mid: { background: 'var(--qh-primary-bg)', color: 'var(--qh-primary)' },
  high: {
    background: 'var(--qh-primary-bg)',
    color: 'var(--qh-primary)',
    border: '1px solid var(--qh-primary)',
    fontWeight: 600,
  },
};

export interface InstanceTypeMatrixDrawerProps {
  open: boolean;
  onClose: () => void;
  /** 端点数据；null=请求失败或旧后端缺席（诚实空态）。 */
  matrix: InstanceTypeMatrixVO | null;
  loading?: boolean;
  /** 点格回写主表资源类型筛选（页面层注入 updateFilter('resourceTypes', ...)）。 */
  onPickType: (resourceType: string) => void;
  /** 双维点格（实例名 + 资源类型）。缺席时降级 onPickType 单维。 */
  onPickCell?: (instanceName: string, resourceType: string) => void;
}

export function InstanceTypeMatrixDrawer({ open, onClose, matrix, loading, onPickType, onPickCell }: InstanceTypeMatrixDrawerProps) {
  const view = React.useMemo(() => pivotInstanceTypeMatrix(matrix?.cells), [matrix]);
  const maxCell = React.useMemo(
    () => view.rows.reduce((peak, row) => Math.max(peak, ...Object.values(row.cells)), 0),
    [view],
  );
  const matrixColumns = React.useMemo<ConsoleTableColumn<MatrixRow>[]>(() => [
    {
      key: 'instanceName',
      dataIndex: 'instanceName',
      title: '实例',
      width: 180,
      fixed: 'left',
      ellipsis: true,
      sortKind: 'text',
      sortValue: (row) => row.instanceName,
      render: (_value: unknown, row) => (
        <Typography.Text ellipsis={{ tooltip: row.instanceName }}>{row.instanceName}</Typography.Text>
      ),
    },
    ...view.types.map((type): ConsoleTableColumn<MatrixRow> => ({
      key: type.resourceType,
      title: (
        <Tooltip title={`${resourceTypeLabel(type.resourceType)} · 列合计 ${type.total.toLocaleString()}`}>
          <span>{resourceTypeLabel(type.resourceType)}</span>
        </Tooltip>
      ),
      width: 82,
      align: 'right',
      sortKind: 'number',
      sortValue: (row) => row.cells[type.resourceType] ?? 0,
      searchText: (row) => String(row.cells[type.resourceType] ?? 0),
      render: (_value: unknown, row) => {
        const count = row.cells[type.resourceType] ?? 0;
        const tone = matrixCellTone(count, maxCell);
        const label = `${row.instanceName} · ${resourceTypeLabel(type.resourceType)} ${count.toLocaleString()}`;
        return (
          <Tooltip title={label}>
            <button
              type="button"
              className={`infra-health-grid-cell${tone === 'empty' ? ' is-empty' : ''}`}
              style={tone === 'empty' ? undefined : MATRIX_TONE_STYLES[tone]}
              aria-label={label}
              onClick={() => {
                if (count <= 0) return;
                if (onPickCell) onPickCell(row.instanceName, type.resourceType);
                else onPickType(type.resourceType);
              }}
            >
              {count === 0 ? '·' : count.toLocaleString()}
            </button>
          </Tooltip>
        );
      },
    })),
    {
      key: 'total',
      dataIndex: 'total',
      title: '合计',
      width: 80,
      align: 'right',
      sortKind: 'number',
      sortValue: (row) => row.total,
      render: (_value: unknown, row) => (
        <span
          style={{ fontVariantNumeric: 'tabular-nums', color: 'var(--qh-text-tertiary)' }}
          title={`${row.instanceName} 行合计 ${row.total.toLocaleString()}`}
        >
          {row.total.toLocaleString()}
        </span>
      ),
    },
  ], [view.types, maxCell, onPickCell, onPickType]);

  return (
    <ConsoleDrawer
      rootClassName="infra-console-layer"
      storageKey="infra.locator.matrixDrawer.width.v1"
      defaultWidth="min(760px, 100vw)"
      title="实例 × 资源类型分布"
      open={open}
      onClose={onClose}
      destroyOnHidden
    >
      {loading ? <PanelSkeleton rows={4} ariaLabel="正在加载实例类型矩阵" /> : null}
      {!loading && !view.rows.length ? (
        /* 旧后端无该端点 / 聚合为空：诚实空态，不拿当前页冒充（契约⑧口径） */
        <EmptyState
          compact
          description={matrix ? '当前目录没有实例×类型的聚合数据' : '后端未提供实例×类型聚合（需要 catalog-stats 扩展端点）'}
          hint={matrix ? '刷新来源重新扫描后，实例维度的资源分布会在这里出现' : '旧版本后端没有该端点；升级后此抽屉自动可用'}
        />
      ) : null}
      {!loading && view.rows.length ? (
        <div className="infra-detail-stack" aria-label="实例与资源类型热力矩阵">
          <ResourceMatrixHeatmap rows={view.rows} types={view.types.map((type) => type.resourceType)} maxValue={maxCell} />
          <ConsoleTable<MatrixRow>
            tableId="resources|dist-matrix"
            density="compact"
            rowKey="instanceId"
            data={view.rows}
            columns={matrixColumns}
            search="auto"
            pagination={{ pageSize: 20, pageSizeOptions: [20, 50, 100], showSizeChanger: true, visibility: 'overflow' }}
            scroll={{ x: 'max-content' }}
            toolbar={(
              <span className="infra-health-grid-title">
                {view.rows.length.toLocaleString()} 实例 × {view.types.length.toLocaleString()} 类型
              </span>
            )}
            toolbarExtra={(
              <span className="infra-health-grid-legend">
                <span className="infra-health-grid-legend-item"><StatusDot />低</span>
                <span className="infra-health-grid-legend-item">
                  <i className="infra-health-grid-dot" aria-hidden="true" style={{ background: 'var(--qh-primary-bg)', border: '1px solid var(--qh-primary)' }} />
                  中/高（按计数分档）
                </span>
                <span className="infra-health-grid-legend-item">合计 {view.grandTotal.toLocaleString()}</span>
              </span>
            )}
          />
          {matrix?.generatedAtEpochMs ? (
            <Typography.Text type="secondary" style={{ fontSize: 12 }}>
              聚合生成于 {formatEpochMillis(matrix.generatedAtEpochMs)} · 点格即按该资源类型筛选主表
            </Typography.Text>
          ) : null}
        </div>
      ) : null}
    </ConsoleDrawer>
  );
}

/* ═══ ③ 跨源收养与孤儿审计抽屉 ═══ */

export interface AdoptionAuditDrawerProps {
  open: boolean;
  onClose: () => void;
  /** 端点数据；null=请求失败或旧后端缺席（诚实空态）。 */
  audit: AdoptionAuditVO | null;
  loading?: boolean;
  /** 点跨源组 → 主表按 displayName 检索（页面层注入 applyKeyword）。 */
  onPickGroup: (displayName: string) => void;
}

export function AdoptionAuditDrawer({ open, onClose, audit, loading, onPickGroup }: AdoptionAuditDrawerProps) {
  const [extraPages, setExtraPages] = React.useState<AdoptionAuditVO[]>([]);
  const [loadingMore, setLoadingMore] = React.useState(false);
  const [loadMoreError, setLoadMoreError] = React.useState(false);
  const [groupPage, setGroupPage] = React.useState(1);
  const [groupPageSize, setGroupPageSize] = React.useState(15);
  const auditSeqRef = React.useRef(0);

  React.useEffect(() => {
    auditSeqRef.current += 1;
    setExtraPages([]);
    setLoadMoreError(false);
    setGroupPage(1);
  }, [audit]);

  const accumulated = React.useMemo(
    () => accumulateAdoptionAudit(audit, extraPages),
    [audit, extraPages],
  );
  const nextOffset = accumulated.nextOffset;
  const loadMore = React.useCallback(() => {
    if (loadingMore || typeof nextOffset !== 'number') return;
    const seq = auditSeqRef.current;
    setLoadingMore(true);
    setLoadMoreError(false);
    getAdoptionAudit(nextOffset)
      .then((page) => {
        if (auditSeqRef.current !== seq) return;
        setExtraPages((pages) => [...pages, page]);
      })
      .catch(() => { if (auditSeqRef.current === seq) setLoadMoreError(true); })
      .finally(() => { setLoadingMore(false); });
  }, [loadingMore, nextOffset]);

  const groups = React.useMemo(
    () => adoptionGroupViews(accumulated.groups),
    [accumulated],
  );
  const hasMoreGroups = typeof nextOffset === 'number';
  const groupPageCount = Math.max(1, Math.ceil(groups.length / groupPageSize));
  const safeGroupPage = hasMoreGroups ? groupPage : Math.min(groupPage, groupPageCount);
  const visibleGroupRows = React.useMemo(
    () => (hasMoreGroups
      ? groups.slice((safeGroupPage - 1) * groupPageSize, safeGroupPage * groupPageSize)
      : groups),
    [groups, groupPageSize, hasMoreGroups, safeGroupPage],
  );
  const orphans = audit?.orphanSuspects ?? [];

  const logicalGroupColumns = React.useMemo<ConsoleTableColumn<AdoptionGroupView>[]>(() => [
    {
      key: 'displayName',
      dataIndex: 'displayName',
      title: '逻辑资源',
      width: 200,
      ellipsis: true,
      sortKind: 'text',
      sortValue: (row) => row.displayName,
      render: (_value: unknown, group) => (
        <Typography.Text strong ellipsis={{ tooltip: group.displayName }}>
          {group.displayName}
        </Typography.Text>
      ),
    },
    {
      key: 'sourceCount',
      dataIndex: 'sourceCount',
      title: '来源数',
      width: 80,
      align: 'right',
      sortKind: 'number',
      sortValue: (row) => row.sourceCount,
      render: (_value: unknown, group) => (
        <SemanticTag tone="neutral">{group.sourceCount} 源</SemanticTag>
      ),
    },
    {
      key: 'memberTotal',
      dataIndex: 'memberTotal',
      title: '成员数',
      width: 84,
      align: 'right',
      sortKind: 'number',
      sortValue: (row) => row.memberTotal,
      render: (_value: unknown, group) => (
        <span style={{ fontVariantNumeric: 'tabular-nums', color: 'var(--qh-text-tertiary)' }}>
          {group.memberTotal.toLocaleString()}
        </span>
      ),
    },
    {
      key: 'sources',
      title: '声明来源',
      width: 'auto',
      searchText: (group) => group.sources
        .map((s) => `${providerTypeLabel(s.providerType)} ${s.environment} ${s.sourceKey}`)
        .join(' '),
      render: (_value: unknown, group) => (
        <span style={{ display: 'flex', flexWrap: 'wrap', gap: 4 }}>
          {group.sources.map((source) => (
            <span key={source.sourceKey} style={{ display: 'inline-flex', alignItems: 'center', gap: 4 }} title={`来源 ${source.sourceKey}`}>
              <SemanticTag tone={source.tone}>{providerTypeLabel(source.providerType)}</SemanticTag>
              <EnvTag environment={source.environment} />
              <span style={{ fontVariantNumeric: 'tabular-nums', color: 'var(--qh-text-secondary)' }}>
                {source.memberCount.toLocaleString()}
              </span>
            </span>
          ))}
        </span>
      ),
    },
  ], []);

  const orphanColumns = React.useMemo<ConsoleTableColumn<OrphanSuspectRow>[]>(() => [
    {
      key: 'sourceKey',
      dataIndex: 'sourceKey',
      title: '来源',
      width: 190,
      ellipsis: true,
      sortKind: 'text',
      sortValue: (row) => row.sourceKey,
      render: (_value: unknown, orphan) => (
        <Typography.Text ellipsis={{ tooltip: orphan.sourceKey }}>
          {orphan.sourceKey}
        </Typography.Text>
      ),
    },
    {
      key: 'providerType',
      dataIndex: 'providerType',
      title: 'Provider',
      width: 96,
      sortKind: 'text',
      sortValue: (row) => providerTypeLabel(row.providerType),
      searchText: (row) => providerTypeLabel(row.providerType),
      render: (_value: unknown, orphan) => (
        <Typography.Text type="secondary">{providerTypeLabel(orphan.providerType)}</Typography.Text>
      ),
    },
    {
      key: 'scanStatus',
      dataIndex: 'scanStatus',
      title: '扫描状态',
      width: 100,
      sortKind: 'status',
      sortValue: (row) => scanStatusPresentation(row.scanStatus).label,
      searchText: (row) => scanStatusPresentation(row.scanStatus).label,
      render: (_value: unknown, orphan) => (
        <ScanStatusBadge status={orphan.scanStatus} />
      ),
    },
    {
      key: 'activeResources',
      dataIndex: 'activeResources',
      title: '活跃资源',
      width: 104,
      align: 'right',
      sortKind: 'number',
      sortValue: (row) => row.activeResources,
      render: (_value: unknown, orphan) => (
        <Tooltip title={orphan.activeResources > 0 ? '源失联但资源仍活跃' : undefined}>
          <span style={{ fontVariantNumeric: 'tabular-nums', color: orphan.activeResources > 0 ? 'var(--qh-error)' : 'var(--qh-primary)' }}>
            {orphan.activeResources.toLocaleString()} 活跃
          </span>
        </Tooltip>
      ),
    },
    {
      key: 'lastScanAtEpochMs',
      dataIndex: 'lastScanAtEpochMs',
      title: '最近扫描',
      width: 140,
      sortKind: 'time',
      sortValue: (row) => row.lastScanAtEpochMs ?? 0,
      render: (_value: unknown, orphan) => (
        orphan.lastScanAtEpochMs
          ? <Typography.Text type="secondary" style={{ fontSize: 12 }}>{formatEpochMillis(orphan.lastScanAtEpochMs)}</Typography.Text>
          : <Typography.Text type="secondary">—</Typography.Text>
      ),
    },
    {
      key: 'actions',
      title: '操作',
      width: 80,
      align: 'right',
      resizable: false,
      searchable: false,
      render: (_value: unknown, orphan) => (
        <Button
          type="link"
          size="small"
          style={{ padding: 0 }}
          title={`在接入与规则页打开来源 ${orphan.sourceKey}`}
          onClick={() => {
            const url = buildSourcesUrl(orphan.sourceKey);
            postCrossModuleNavToHost(url);
            navigateInConsole(url);
          }}
        >
          去来源页
        </Button>
      ),
    },
  ], []);

  return (
    <ConsoleDrawer
      rootClassName="infra-console-layer"
      storageKey="infra.locator.auditDrawer.width.v1"
      defaultWidth="min(760px, 100vw)"
      title="跨源与孤儿"
      open={open}
      onClose={onClose}
      destroyOnHidden
    >
      {loading ? <PanelSkeleton rows={4} ariaLabel="正在加载跨源审计" /> : null}
      {!loading && !audit ? (
        <EmptyState
          compact
          description="后端未提供跨源审计（需要 adoption-audit 端点）"
          hint="旧版本后端没有该端点；升级后此抽屉自动可用"
        />
      ) : null}
      {!loading && audit ? (
        <div className="infra-detail-stack">
          {/* ── 节① 跨源同源组 ── */}
          <div className="infra-detail-section-heading">
            <Typography.Text strong>跨源同源组</Typography.Text>
            <Typography.Text type="secondary">
              {groups.length.toLocaleString()} 组 · 同一逻辑资源被多个来源声明
            </Typography.Text>
          </div>
          {groups.length ? (
            <ConsoleTable<AdoptionGroupView>
              tableId="resources|logical-groups"
              density="compact"
              loading={loadingMore}
              loadError={loadMoreError ? {
                title: '加载下一页跨源同源组失败',
                description: '已加载的跨源同源组不受影响，可点击重试继续翻页。',
                onRetry: loadMore,
              } : null}
              rowKey="logicalKey"
              data={visibleGroupRows}
              columns={logicalGroupColumns}
              search="auto"
              pagination={{
                manual: hasMoreGroups,
                page: safeGroupPage,
                pageSize: groupPageSize,
                total: hasMoreGroups ? groups.length + groupPageSize : groups.length,
                pageSizeOptions: [15, 30, 50],
                showSizeChanger: true,
                visibility: hasMoreGroups ? 'always' : 'overflow',
                summary: hasMoreGroups
                  ? `已加载 ${groups.length.toLocaleString()} 组（翻页自动拉取更多） · 第 ${safeGroupPage} 页 · 每页 ${groupPageSize} 条`
                  : `共 ${groups.length.toLocaleString()} 组 · 第 ${safeGroupPage}/${groupPageCount} 页 · 每页 ${groupPageSize} 条`,
                onChange: (nextPage, nextSize) => {
                  const targetPage = nextSize === groupPageSize ? nextPage : 1;
                  setGroupPage(targetPage);
                  setGroupPageSize(nextSize);
                  if (hasMoreGroups && targetPage * nextSize > groups.length) {
                    loadMore();
                  }
                },
              }}
              onRowActivate={(group) => onPickGroup(group.displayName)}
              scroll={{ x: 'max-content' }}
            />
          ) : (
            <EmptyState
              compact
              description="没有跨源同源组"
              hint="当前目录没有同一逻辑资源被多个来源声明"
            />
          )}
          {/* ── 节② 孤儿嫌疑 ── */}
          <div className="infra-detail-section-heading">
            <Typography.Text strong>孤儿嫌疑</Typography.Text>
            <Typography.Text type="secondary">
              {orphans.length.toLocaleString()} 个 · 源失联但资源仍活跃
            </Typography.Text>
          </div>
          {orphans.length ? (
            <ConsoleTable<OrphanSuspectRow>
              tableId="resources|orphan-sources"
              density="compact"
              rowKey="sourceKey"
              data={orphans}
              columns={orphanColumns}
              search="auto"
              pagination={{ pageSize: 15, pageSizeOptions: [15, 30, 50], showSizeChanger: true, visibility: 'overflow' }}
              scroll={{ x: 'max-content' }}
            />
          ) : (
            <EmptyState
              compact
              description="没有孤儿嫌疑"
              hint="失联来源下没有仍活跃的资源"
            />
          )}
          {accumulated.truncatedWithoutPaging ? (
            <Typography.Text type="warning" style={{ fontSize: 12 }}>
              结果已截断：以上仅展示后端载荷上限内的条目，完整清单以来源侧为准
            </Typography.Text>
          ) : null}
          {audit.generatedAtEpochMs ? (
            <Typography.Text type="secondary" style={{ fontSize: 12 }}>
              审计生成于 {formatEpochMillis(audit.generatedAtEpochMs)}
            </Typography.Text>
          ) : null}
        </div>
      ) : null}
    </ConsoleDrawer>
  );
}
