import React from 'react';
import { Segmented, Tooltip, Typography } from 'antd';
import { ConsoleDrawer } from '../../components/ConsoleDrawer';
import { ConsoleTable, type ConsoleTableColumn } from '../../components/table/ConsoleTable';
import EmptyState from '../../components/EmptyState';
import SemanticTag, { EnvTag } from '../../components/SemanticTag';
import { providerTypeLabel } from './resourceLocatorView';
import {
  filterSourceReconcileRows,
  reconcileStatusPresentation,
  summarizeSourceReconcile,
  type SourceReconcileFilterTab,
  type SourceReconcileView,
} from './resourceDistributionView';

const RECONCILE_DRAWER_WIDTH_KEY = 'infra.locator.reconcileDrawer.width.v1';

export interface SourceReconcileDrawerProps {
  open: boolean;
  onClose: () => void;
  rows: readonly SourceReconcileView[];
}

function deltaToneStyle(row: SourceReconcileView): React.CSSProperties {
  const base: React.CSSProperties = { fontVariantNumeric: 'tabular-nums' };
  if (row.reconcileStatus === 'DRIFT') {
    return { ...base, color: 'var(--qh-error)', fontWeight: 600 };
  }
  if (row.reconcileStatus === 'PARTIAL_CAPPED') {
    return { ...base, color: 'var(--qh-primary)', fontWeight: 500 };
  }
  if (row.reconcileStatus === 'GRACE_RETAINED') {
    return { ...base, color: 'var(--qh-text-secondary)' };
  }
  return { ...base, color: 'var(--qh-text-tertiary)' };
}

function reconcileDetailTooltip(row: SourceReconcileView): string {
  const pres = reconcileStatusPresentation(row.reconcileStatus);
  const parts = [pres.hint];
  if (row.scanStatus) parts.push(`扫描态：${row.scanStatus}`);
  if (row.errorCode) parts.push(`错误码：${row.errorCode}`);
  return parts.join(' · ');
}

/**
 * 扫描计数对账明细抽屉：替代旧 97 行黑色 Tooltip 与 inline 标签条，
 * 以项目唯一标准 ConsoleTable（横向列头、分段筛选、关键字检索、排序与分页）呈现四态归因。
 */
export function SourceReconcileDrawer({ open, onClose, rows }: SourceReconcileDrawerProps) {
  const summary = React.useMemo(() => summarizeSourceReconcile(rows), [rows]);
  const defaultTab: SourceReconcileFilterTab = summary.diffCount > 0 ? 'ALL_DIFF' : 'ALL';
  const [statusTab, setStatusTab] = React.useState<SourceReconcileFilterTab>(defaultTab);

  React.useEffect(() => {
    if (open) {
      setStatusTab(summary.diffCount > 0 ? 'ALL_DIFF' : 'ALL');
    }
  }, [open, summary.diffCount]);

  const filteredRows = React.useMemo(
    () => filterSourceReconcileRows(rows, statusTab),
    [rows, statusTab],
  );

  const columns = React.useMemo<ConsoleTableColumn<SourceReconcileView>[]>(() => [
    {
      key: 'sourceLabel',
      dataIndex: 'sourceLabel',
      title: '来源名称',
      width: 240,
      fixed: 'left',
      ellipsis: true,
      sortKind: 'text',
      sortValue: (row) => row.sourceLabel,
      searchText: (row) => `${row.sourceLabel} ${row.sourceKey} ${row.errorCode ?? ''}`,
      render: (_value: unknown, row) => (
        <Tooltip
          title={row.errorCode
            ? `${row.sourceLabel} · 键 ${row.sourceKey} · ${row.errorCode}`
            : `${row.sourceLabel} · 键 ${row.sourceKey}`}
        >
          <Typography.Text strong={row.reconcileStatus === 'DRIFT'} ellipsis>
            {row.sourceLabel}
          </Typography.Text>
        </Tooltip>
      ),
    },
    {
      key: 'providerType',
      dataIndex: 'providerType',
      title: '提供方',
      width: 112,
      ellipsis: true,
      sortKind: 'text',
      sortValue: (row) => providerTypeLabel(row.providerType),
      searchText: (row) => `${providerTypeLabel(row.providerType)} ${row.providerType}`,
      render: (_value: unknown, row) => (
        <span style={{ color: 'var(--qh-text-secondary)' }}>
          {row.providerType === '-' ? '-' : providerTypeLabel(row.providerType)}
        </span>
      ),
    },
    {
      key: 'environment',
      dataIndex: 'environment',
      title: '环境',
      width: 96,
      sortKind: 'text',
      sortValue: (row) => row.environment,
      searchText: (row) => row.environment,
      render: (_value: unknown, row) => (
        row.environment && row.environment !== '-'
          ? <EnvTag environment={row.environment} />
          : <span style={{ color: 'var(--qh-text-tertiary)' }}>-</span>
      ),
    },
    {
      key: 'reconcileStatus',
      dataIndex: 'reconcileStatus',
      title: '对账归因',
      width: 118,
      sortKind: 'status',
      sortValue: (row) => reconcileStatusPresentation(row.reconcileStatus).label,
      searchText: (row) => {
        const pres = reconcileStatusPresentation(row.reconcileStatus);
        return `${pres.label} ${row.reconcileStatus} ${row.scanStatus ?? ''} ${row.errorCode ?? ''}`;
      },
      render: (_value: unknown, row) => {
        const pres = reconcileStatusPresentation(row.reconcileStatus);
        return (
          <Tooltip title={reconcileDetailTooltip(row)}>
            <span>
              <SemanticTag tone={pres.tone}>{pres.label}</SemanticTag>
            </span>
          </Tooltip>
        );
      },
    },
    {
      key: 'scannedCount',
      dataIndex: 'scannedCount',
      title: '扫描数',
      width: 96,
      align: 'right',
      sortKind: 'number',
      sortValue: (row) => row.scannedCount,
      render: (_value: unknown, row) => (
        <span style={{ fontVariantNumeric: 'tabular-nums' }}>
          {row.scannedCount.toLocaleString()}
        </span>
      ),
    },
    {
      key: 'catalogActiveCount',
      dataIndex: 'catalogActiveCount',
      title: '目录活跃',
      width: 96,
      align: 'right',
      sortKind: 'number',
      sortValue: (row) => row.catalogActiveCount,
      render: (_value: unknown, row) => (
        <span style={{ fontVariantNumeric: 'tabular-nums' }}>
          {row.catalogActiveCount.toLocaleString()}
        </span>
      ),
    },
    {
      key: 'graceRetainedCount',
      dataIndex: 'graceRetainedCount',
      title: '宽限保留',
      width: 96,
      align: 'right',
      sortKind: 'number',
      sortValue: (row) => row.graceRetainedCount,
      render: (_value: unknown, row) => (
        <span
          style={{
            fontVariantNumeric: 'tabular-nums',
            color: row.graceRetainedCount > 0 ? 'var(--qh-text-secondary)' : 'var(--qh-text-tertiary)',
          }}
        >
          {row.graceRetainedCount.toLocaleString()}
        </span>
      ),
    },
    {
      key: 'delta',
      dataIndex: 'delta',
      title: '差值',
      width: 96,
      align: 'right',
      sortKind: 'number',
      sortValue: (row) => row.delta,
      render: (_value: unknown, row) => (
        <span style={deltaToneStyle(row)}>
          {row.delta > 0 ? `+${row.delta.toLocaleString()}` : row.delta.toLocaleString()}
        </span>
      ),
    },
  ], []);

  const segmentedOptions = React.useMemo(() => [
    { label: `全部差异 (${summary.diffCount})`, value: 'ALL_DIFF' as const },
    { label: `异常差异 (${summary.driftCount})`, value: 'DRIFT' as const },
    { label: `限流保留 (${summary.partialCount})`, value: 'PARTIAL_CAPPED' as const },
    { label: `宽限观察 (${summary.graceCount})`, value: 'GRACE_RETAINED' as const },
    { label: `全部来源 (${summary.total})`, value: 'ALL' as const },
  ], [summary]);

  return (
    <ConsoleDrawer
      rootClassName="infra-console-layer"
      storageKey={RECONCILE_DRAWER_WIDTH_KEY}
      defaultWidth="min(1040px, 100vw)"
      title="扫描计数对账明细"
      open={open}
      onClose={onClose}
      destroyOnHidden
    >
      {!rows.length ? (
        <EmptyState
          compact
          description="当前目录暂无来源扫描对账数据"
          hint="完成至少一轮来源扫描后，此处会展示各来源扫描计数与目录活跃计数的归因明细"
        />
      ) : (
        <div className="infra-detail-stack" aria-label="扫描计数对账明细">
          <div className="infra-reconcile-drawer-bar">
            <Segmented<SourceReconcileFilterTab>
              size="small"
              aria-label="对账归因筛选"
              value={statusTab}
              options={segmentedOptions}
              onChange={(value) => setStatusTab(value)}
            />
            <Typography.Text type="secondary" className="infra-reconcile-drawer-meta">
              {summary.driftCount > 0
                ? `异常差异 ${summary.driftCount} · 限流保留 ${summary.partialCount} · 宽限观察 ${summary.graceCount}`
                : `无异常差异 · 限流保留 ${summary.partialCount} · 宽限观察 ${summary.graceCount} · 一致 ${summary.matchedCount}`}
            </Typography.Text>
          </div>
          <ConsoleTable<SourceReconcileView>
            tableId="resources|source-reconcile"
            density="compact"
            rowKey="sourceKey"
            data={filteredRows}
            columns={columns}
            search="pinned"
            searchPlaceholder="按来源名称、提供方、环境、归因或来源键检索"
            pagination={{
              pageSize: 20,
              pageSizeOptions: [20, 50, 100],
              showSizeChanger: true,
              visibility: 'overflow',
            }}
            scroll={{ x: 'max-content' }}
            emptyDescription="当前归因分段下无匹配来源"
            emptyHint="切换上方归因分段或清空检索词查看其他来源"
          />
        </div>
      )}
    </ConsoleDrawer>
  );
}

export default SourceReconcileDrawer;
