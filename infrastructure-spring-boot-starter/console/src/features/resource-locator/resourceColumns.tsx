/**
 * 资源目录表格列装配（深拆自 ResourceLocatorPage 的内联 useMemo）：纯工厂，
 * 只读入参 deps（列偏好/结果集/查询排序/搜索态/页面回调），无 hook、无副作用。
 * 页面用 useMemo 包裹以保持原记忆语义——列定义与文案逐字沿用原内联实现。
 */
import { Button, Space, Tooltip, Typography } from 'antd';
import type { TdHTMLAttributes } from 'react';
import { CopyButton } from '../../components/CopyButton';
import SemanticTag, { EnvTag } from '../../components/SemanticTag';
import type { ConsoleTableColumn } from '../../components/table/ConsoleTable';
import type {
  InfrastructureResourceGroupVO,
  InfrastructureResourceQuery,
  InfrastructureStructureStatus,
} from '../../api/infrastructure';
import ColumnTitle from '../../components/ColumnTitle';
import { HighlightText } from '../../components/HighlightText';
import { RelativeTime } from '../../utils/RelativeTime';
import { computeLastColumnFill } from '../table/lastColumnFill';
import type { TablePrefs } from '../tablePrefs';
import { displayValue } from './resourcePagePresentation';
import { EMPTY_VALUE } from '../../utils/emptyValue.ts';
import {
  catalogStatusPresentation,
  databaseColumnText,
  productTypeLabel,
  resourceDisplayName,
  resourceIdentitySubtitle,
  resourceTypeLabel,
  resourceTypeTone,
  structureStatusPresentation,
} from './resourceLocatorView.ts';
// 2026-11-19 刀1：产品列色与连接中心同 hash 口径——productFamilyTone 是连接侧
// connectionPagePresentation 的导出纯函数（无 React/运行时依赖，仅类型 import），
// 资源侧直接消费它，保证「同产品跨页同色」不需要两处各写一份映射。
import { productFamilyTone } from '../connections/connectionPagePresentation';
import { shardBadge, truncateAroundKeyword } from './resourceNameView';
import { widthOf } from './resourceTablePrefs';

export interface ResourceColumnDeps {
  /** 列宽记忆/显隐偏好（widths 是列宽的单一事实源）。 */
  tablePrefs: TablePrefs;
  /** 当前页结果集：「库/Schema」列按它是否含 parentPaths 条件出列。 */
  records: InfrastructureResourceGroupVO[];
  /** 列渲染只读 keyword（主检索高亮）。 */
  query: Pick<InfrastructureResourceQuery, 'keyword'>;
  /** 表内容实测宽——宽屏列填充（资源名列吃差值）。 */
  tableContentWidth: number;
  /** 打开详情抽屉（结构漂移 Tag 直达 structure tab）。 */
  openDetail: (
    record: Pick<InfrastructureResourceGroupVO, 'resourceKey'>,
    tabKey?: 'structure',
  ) => void;
  /** 资源名内联复制（共享兜底 toast）。 */
  copySafeIdentifier: (value: string, label: string) => Promise<void>;
  /**
   * 窄档（≤640）：只留「身份 + 状态」的列集。
   */
  compact?: boolean;
}

export function buildResourceColumns(
  deps: ResourceColumnDeps,
): ConsoleTableColumn<InfrastructureResourceGroupVO>[] {
  const {
    openDetail,
    query,
    records,
    tablePrefs,
    tableContentWidth,
    copySafeIdentifier,
    compact = false,
  } = deps;

  /** 默认宽单源：偏好注册表（RESOURCE_DEFAULT_COLUMNS）为真值，字面量只作兜底。 */
  const widthFor = (key: string, fallback: number): number =>
    widthOf(tablePrefs.columns.find((def) => def.key === key) ?? { key, width: fallback }, tablePrefs.widths);

  const databaseColumnRowCount = records.filter((r) => Boolean(databaseColumnText(r))).length;
  const base: ConsoleTableColumn<InfrastructureResourceGroupVO>[] = [
    {
      key: 'resourceName',
      title: '资源名称', dataIndex: 'resourceName', width: widthFor('resourceName', 220), fixed: 'left', ellipsis: true,
      render: (_value: string, record) => {
        const name = displayValue(resourceDisplayName(record));
        const truncatedName = truncateAroundKeyword(name, query.keyword, 32)
          .map((segment) => segment.text)
          .join('');
        const shard = shardBadge(record.shardPatterns ?? [], record.physicalResourceCount);
        const copyable = Boolean(name) && name !== EMPTY_VALUE && name.length > 0;
        const nameText = <HighlightText text={truncatedName} keyword={query.keyword} />;
        return (
          <div className="infra-resource-name-cell">
            <div className="infra-resource-name-line">
              <Tooltip title={name}>
                <Typography.Text strong>
                  {nameText}
                </Typography.Text>
              </Tooltip>
              {copyable ? (
                <CopyButton
                  label={`复制资源名 ${name}`}
                  tooltip="复制资源名"
                  className="infra-resource-name-copy"
                  stopPropagation
                  onCopy={() => void copySafeIdentifier(name, '资源名')}
                />
              ) : null}
            </div>
            <span className="infra-resource-name-meta">
              <Typography.Text type="secondary" ellipsis={{ tooltip: true }}>
                {resourceIdentitySubtitle(record)}
              </Typography.Text>
              <span className="infra-resource-name-badges">
                {shard ? (
                  <SemanticTag tone={shard.tone === 'warning' ? 'warning' : 'neutral'}>{shard.label}</SemanticTag>
                ) : null}
              </span>
            </span>
          </div>
        );
      },
    },
    {
      key: 'resourceType',
      title: '资源类型', dataIndex: 'resourceType', width: widthFor('resourceType', 110),
      render: (_, record) => (
        <span className="infra-resource-kind">
          <SemanticTag tone={resourceTypeTone(record.resourceType)} title={resourceTypeLabel(record.resourceType)}>
            {resourceTypeLabel(record.resourceType)}
          </SemanticTag>
        </span>
      ),
    },
    {
      key: 'productType',
      title: '产品', dataIndex: 'productType', width: widthFor('productType', 120),
      render: (value) => (
        <span className="infra-resource-kind">
          <SemanticTag tone={productFamilyTone(value)} title={productTypeLabel(value)}>
            {productTypeLabel(value)}
          </SemanticTag>
        </span>
      ),
    },
    {
      key: 'environments',
      title: '环境', dataIndex: 'environments', width: widthFor('environments', 150),
      render: (values: string[]) => <Space size={[4, 4]} wrap>{values.map((value) => <EnvTag key={value} environment={value} />)}</Space>,
    },
    ...((databaseColumnRowCount >= 3) ? [{
      key: 'parentPaths',
      title: '库/Schema', dataIndex: 'parentPaths', width: widthFor('parentPaths', 150),
      render: (_: unknown, record: InfrastructureResourceGroupVO) => {
        const text = databaseColumnText(record);
        if (!text) {
          return <Typography.Text type="secondary">-</Typography.Text>;
        }
        const paths = (record.parentPaths || []).filter(Boolean);
        const pathText = <HighlightText text={text} keyword={query.keyword} />;
        return paths.length > 1 ? (
          <Tooltip title={paths.join(' / ')}>
            <Typography.Text>{pathText}</Typography.Text>
          </Tooltip>
        ) : (
          <Typography.Text>{pathText}</Typography.Text>
        );
      },
    } satisfies ConsoleTableColumn<InfrastructureResourceGroupVO>] : []),
    {
      key: 'instanceCount',
      title: <ColumnTitle title="实例数" hint="该逻辑资源跨环境/实例的物理成员总数；同名分片表并入合并组后按逻辑口径计数" />,
      dataIndex: 'instanceCount',
      width: widthFor('instanceCount', 90),
      align: 'right',
      sortKind: 'number',
      render: (value: number) => value.toLocaleString(),
    },
    {
      key: 'physicalResourceCount',
      title: <ColumnTitle title="成员数" hint="该逻辑资源名下的活跃物理成员行数（分片表合并组的成员规模）；服务端跨页排序" />,
      dataIndex: 'physicalResourceCount',
      width: widthFor('physicalResourceCount', 90),
      align: 'right',
      sortKind: 'number',
      render: (value: number) => value.toLocaleString(),
    },
    ...((records.some((r) => ['ACTIVE', 'PENDING_DISCOVERY', 'PENDING', 'RETIRED']
      .includes(String(r.catalogStatus)))) ? [{
      key: 'catalogStatus',
      title: <ColumnTitle title="目录状态" hint="资源在目录中的生命周期：目录已发现（扫描入册）/待发现/已退场" />,
      dataIndex: 'catalogStatus',
      width: widthFor('catalogStatus', 110),
      render: (value: string | null) => {
        const presentation = catalogStatusPresentation(value);
        const tag = (
          <SemanticTag
            tone={presentation.tone === 'default' ? 'neutral' : presentation.tone as 'success' | 'warning' | 'error' | 'info'}
            title={presentation.hint}
          >
            {presentation.label}
          </SemanticTag>
        );
        return presentation.hint ? <Tooltip title={presentation.hint}>{tag}</Tooltip> : tag;
      },
    } satisfies ConsoleTableColumn<InfrastructureResourceGroupVO>] : []),
    {
      key: 'structureStatus',
      title: <ColumnTitle title="结构状态" hint="物理表结构与已采集指纹的比对结果：无需比对（非表类）/一致/结构漂移（字段或索引发生变化）/未指纹" />,
      dataIndex: 'structureStatus',
      width: widthFor('structureStatus', 110),
      render: (value: string | null, record) => {
        if (value === 'STRUCTURE_DRIFT') {
          return (
            <SemanticTag
              tone="warning"
              className="infra-structure-tag-action"
              ariaLabel="查看结构变体"
              role="button"
              tabIndex={0}
              onClick={() => openDetail(record, 'structure')}
              onKeyDown={(event) => {
                event.stopPropagation();
                if (event.key === 'Enter' || event.key === ' ') {
                  event.preventDefault();
                  openDetail(record, 'structure');
                }
              }}
            >
              结构漂移
            </SemanticTag>
          );
        }
        if (!value) {
          return <SemanticTag tone="warning">状态未上报</SemanticTag>;
        }
        const presentation = structureStatusPresentation(value as InfrastructureStructureStatus);
        return (
          <SemanticTag tone={presentation.tone === 'default' ? 'neutral' : presentation.tone as 'success' | 'warning' | 'error' | 'info'}>
            {presentation.label}
          </SemanticTag>
        );
      },
    },
    {
      key: 'lastSeenAt',
      title: <ColumnTitle title="最近发现" hint="最近一轮扫描确认到该资源的时间；超时未再见会按目录策略退场" />,
      dataIndex: 'lastSeenAt',
      width: widthFor('lastSeenAt', 160),
      sortKind: 'time',
      render: (value: string | null) => <RelativeTime value={value} />,
    },
    {
      key: 'actions',
      title: '操作',
      width: 96,
      resizable: false,
      searchable: false,
      render: (_, record) => (
        <Button size="small" className="infra-resource-row-action" onClick={() => openDetail(record)}>查看定位</Button>
      ),
    },
  ];

  // 窄档折叠：只留身份与状态四列，其余进抽屉
  const COMPACT_KEYS = new Set(['resourceName', 'environments', 'catalogStatus', 'lastSeenAt']);
  let columns = compact
    ? base.filter((column) => COMPACT_KEYS.has(column.key))
    : base;
  const hasUserWidths = Boolean(tablePrefs.widths && Object.keys(tablePrefs.widths).length > 0);
  if (!hasUserWidths && columns.length >= 2 && tableContentWidth > 0) {
    const available = Math.max(0, tableContentWidth - 16);
    const widths = columns.map((column) => (typeof column.width === 'number' ? column.width : 0));
    const sum = widths.reduce((total, width) => total + width, 0);
    if (sum > available && sum > 0 && tableContentWidth >= 1280) {
      const scale = available / sum;
      columns = columns.map((column) => {
        const width = typeof column.width === 'number' ? column.width : 0;
        return width > 0
          ? { ...column, width: Math.max(72, Math.floor(width * scale)) }
          : column;
      });
    } else {
      const fill = computeLastColumnFill(available, widths);
      const fillTargetIndex = columns.findIndex((column) => column.key === 'resourceName');
      if (fill > 0 && fillTargetIndex >= 0) {
        const target = columns[fillTargetIndex];
        const baseWidth = typeof target.width === 'number' ? target.width : 220;
        columns[fillTargetIndex] = { ...target, width: baseWidth + fill };
      }
    }
  }
  const MOBILE_LABELS: Record<string, string> = {
    resourceName: '资源名称',
    resourceType: '资源类型',
    productType: '产品',
    environments: '环境',
    parentPaths: '库/Schema',
    instanceCount: '实例数',
    physicalResourceCount: '成员数',
    catalogStatus: '目录状态',
    structureStatus: '结构状态',
    lastSeenAt: '最近发现',
    actions: '操作',
  };
  return columns.map((column) => ({
    ...column,
    onCell: () => ({ 'data-label': MOBILE_LABELS[column.key] ?? column.key } as unknown as TdHTMLAttributes<HTMLTableCellElement>),
  }));
}
