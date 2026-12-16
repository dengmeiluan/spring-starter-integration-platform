import type { ReactNode } from 'react';
import { Button, Space, Tooltip, Typography } from 'antd';
import type { TableProps } from 'antd';
import { PanelSkeleton } from '../../components/console/PanelSkeleton';
import { ResetFiltersButton } from '../../components/console/ResetFiltersButton';
import { ApiOutlined, ReloadOutlined, SearchOutlined } from '@ant-design/icons';
import type { InfrastructureConnectionVO } from '../../api/infrastructure';
import {
  connectionConnectivityLabel,
  connectionHealthReasonText,
} from './connectionCapabilities';
import { connectionProductLabel, type ConnectionEmptyState } from './connectionsView';
import { EmptyState } from '../../components/EmptyState';
import { connectionHealthRowPresentation } from './connectionsView';
import SemanticTag from '../../components/SemanticTag';
import {
  ANT_TABLE_INJECTED_COLUMN_WIDTH,
  VERIFICATION_FAILED_CONNECTIVITY_STATUSES,
  productFamilyTone,
} from './connectionPagePresentation';
import { formatDateTime } from '../../utils/datetime.ts';
import { ConsoleTable } from '../../components/table/ConsoleTable';
import type {
  ConsoleSortState,
  ConsoleTableColumn,
  ConsoleTablePagination,
} from '../../components/table/ConsoleTable';
// 2026-11-22 波14 W-A5 空态指路：'open-sources' 动作是纯跳转，不注入回调——组件自持
// 导航（connectionColumnRenderers 的模块级 navigateInConsole 同款先例：shim 的
// useNavigate 非 React hook、0 参调用取导航闭包）+ postMessage 双轨（IAB 嵌入下
// iframe shim 跳转 query 会丢，SOURCES_PATH 在 postCrossModuleNavToHost 白名单内）。
import { useNavigate as navigateConsoleRoute } from '../../shell/reactRouterShim';
import { buildSourcesUrl, postCrossModuleNavToHost } from '../../pages/crossModuleNav';

const navigateInConsole = navigateConsoleRoute();
const EMPTY_WIDTHS: Record<string, number> = {};

/** 空态「去接入与规则确认来源」：空态手里没有具体 sourceId，buildSourcesUrl('') 降级
 *  裸 SOURCES_PATH（跳来源目录自选），与 buildSourcesUrl 既有空值语义一致。 */
function openSourcesPageFromEmptyState(): void {
  const url = buildSourcesUrl('');
  postCrossModuleNavToHost(url);
  navigateInConsole(url);
}

/**
 * 连接表本体：只声明列、数据、空态引导、行内诊断展开与行为回调；
 * 窗口化滚动、行键盘导航、表内查找（Ctrl/⌘+F）、列宽拖拽与分页均由
 * 唯一表格组件 {@link ConsoleTable} 统一提供。
 */
export interface ConnectionsTableProps {
  columns: ConsoleTableColumn<InfrastructureConnectionVO>[];
  dataSource: InfrastructureConnectionVO[];
  rowSelection: TableProps<InfrastructureConnectionVO>['rowSelection'];
  density: string;
  refetching: boolean;
  sortLabel: string | null;
  sortValue: ConsoleSortState | null;
  onSortChange: (next: ConsoleSortState | null) => void;
  findTextOf: (row: InfrastructureConnectionVO) => string;
  activeRowKey?: string | null;
  /** 三态：首次加载中 / 加载失败 / 已加载。 */
  listLoadedOnce: boolean;
  listLoadFailed: boolean;
  loading: boolean;
  /** 空态引导（仅已加载且无失败时使用）。 */
  emptyState: ConnectionEmptyState;
  keyword: string | null;
  onReload: () => void;
  onResetFilters: () => void;
  onSearchInResourceLocator: (keyword: string) => void;
  onOpenDetails: (record: InfrastructureConnectionVO) => void;
  onOpenDiagnostics: (record: InfrastructureConnectionVO) => void;
  onContextMenu: (event: React.MouseEvent, record: InfrastructureConnectionVO) => void;
  onCopyRowJson: (record: InfrastructureConnectionVO) => void;
  onClearSelection: () => void;
  selectionCount: number;
  onRefreshSources?: () => void;
  refreshSourcesDisabled?: boolean;
  refreshSourcesHint?: string | null;
  columnWidths?: Record<string, number>;
  onWidthsChange: (widths: Record<string, number>) => void;
  onWidthReset: (key: string) => void;
  onHeaderContextMenu: (target: { x: number; y: number; colKey: string }) => void;
  pagination?: false | ConsoleTablePagination;
}

export function ConnectionsTable(props: ConnectionsTableProps): ReactNode {
  const {
    columns, dataSource, rowSelection, density, refetching,
    sortLabel, sortValue, onSortChange, findTextOf, activeRowKey = null,
    listLoadedOnce, listLoadFailed, loading,
    emptyState, keyword, selectionCount,
    columnWidths, onWidthsChange, onWidthReset, onHeaderContextMenu,
  } = props;

  const emptyNode = (() => {
    if (!listLoadedOnce) {
      if (listLoadFailed) {
        return (
          <EmptyState
            description="连接数据未加载"
            hint="列表请求失败（网络或服务异常）；筛选与操作不受影响，可重新加载。"
          >
            <Button icon={<ReloadOutlined />} loading={loading} onClick={props.onReload}>
              重新加载
            </Button>
          </EmptyState>
        );
      }
      return (
        <PanelSkeleton rows={8} className="connection-table-loading" ariaLabel="正在加载连接列表" />
      );
    }
    if (emptyState.canReset && !listLoadFailed) {
      return (
        <EmptyState description="没有匹配当前筛选的连接">
          <Space size={8} wrap>
            <ResetFiltersButton onClick={props.onResetFilters} />
            {keyword ? (
              <Button type="primary" icon={<SearchOutlined />} onClick={() => props.onSearchInResourceLocator(keyword)}>
                去资源中心搜索“{keyword}”
              </Button>
            ) : null}
          </Space>
        </EmptyState>
      );
    }
    return (
      <EmptyState
        description={<Typography.Text strong>{emptyState.title}</Typography.Text>}
        hint={<Typography.Text type="secondary">{emptyState.description}</Typography.Text>}
      >
        {emptyState.canReset ? (
          <ResetFiltersButton onClick={props.onResetFilters} />
        ) : emptyState.actions?.length ? (
          <Space size={8} wrap>
            {emptyState.actions.includes('refresh-sources') && props.onRefreshSources ? (
              <Tooltip title={props.refreshSourcesHint || undefined} trigger={['hover', 'focus']}>
                <span
                  className="connection-quick-action-guard"
                  tabIndex={props.refreshSourcesDisabled ? 0 : -1}
                  aria-label={props.refreshSourcesDisabled
                    ? `刷新来源不可用：${props.refreshSourcesHint ?? ''}`
                    : undefined}
                >
                  <Button
                    icon={<ReloadOutlined />}
                    disabled={props.refreshSourcesDisabled}
                    onClick={props.onRefreshSources}
                  >
                    刷新来源
                  </Button>
                </span>
              </Tooltip>
            ) : null}
            {emptyState.actions.includes('open-sources') ? (
              <Button icon={<ApiOutlined />} onClick={openSourcesPageFromEmptyState}>
                去接入与规则确认来源
              </Button>
            ) : null}
          </Space>
        ) : null}
      </EmptyState>
    );
  })();

  return (
    <ConsoleTable<InfrastructureConnectionVO>
      tableId="connections"
      density="list"
      columns={columns}
      data={dataSource}
      rowKey="connectionId"
      virtual={{ estimatedRowHeight: 87 }}
      search="hotkey"
      findTextOf={findTextOf}
      sort={{ value: sortValue, onChange: onSortChange }}
      widthsFromColumns
      minColumnWidth={40}
      maxColumnWidth={1200}
      widths={columnWidths ?? EMPTY_WIDTHS}
      onWidthsChange={onWidthsChange}
      onWidthReset={onWidthReset}
      onHeaderContextMenu={(key, event) => {
        event.preventDefault();
        onHeaderContextMenu({ x: event.clientX, y: event.clientY, colKey: key });
      }}
      className={`infrastructure-table connection-density-${density}${refetching ? ' is-refetching' : ''}`}
      rowClassName={(record) => {
        const presentation = connectionHealthRowPresentation(record);
        const classes: string[] = ['infrastructure-table-row'];
        // quiet（UNKNOWN 未验证/不适用，主导状态）不参与染色——色带只属于真异常
        if (!(presentation.silent || presentation.quiet)) {
          classes.push('connection-row-unhealthy');
        }
        return classes.join(' ');
      }}
      activeRowKey={activeRowKey}
      onRowActivate={props.onOpenDetails}
      onRowContextMenu={props.onContextMenu}
      onRowCopy={props.onCopyRowJson}
      onRowEscape={selectionCount > 0 ? props.onClearSelection : undefined}
      rowSelection={rowSelection}
      expandable={{
        rowExpandable: (record) => VERIFICATION_FAILED_CONNECTIVITY_STATUSES.includes(
          record.connectivityStatus,
        ),
        expandedRowRender: (record) => (
          <div className="infra-connection-row-diagnosis">
            <Space size={6} wrap>
              <SemanticTag tone={productFamilyTone(record.productType)}>{connectionProductLabel(record.productType)}</SemanticTag>
              <Typography.Text type="secondary">
                {connectionConnectivityLabel(record.connectivityStatus)}
              </Typography.Text>
            </Space>
            <Typography.Text type="secondary" className="infra-connection-row-diagnosis-reason">
              {connectionHealthReasonText(record) || '验证未通过，来源未返回具体原因'}
              {record.lastVerifiedAt ? ` · 最近验证 ${formatDateTime(record.lastVerifiedAt)}` : ''}
            </Typography.Text>
            <Button
              size="small"
              onClick={(event) => {
                event.stopPropagation();
                props.onOpenDiagnostics(record);
              }}
            >
              打开来源诊断
            </Button>
          </div>
        ),
      }}
      loading={refetching}
      emptyText={emptyNode}
      toolbar={sortLabel ? (
        <Typography.Text type="secondary" style={{ fontSize: 12 }}>
          {sortLabel}
        </Typography.Text>
      ) : undefined}
      scroll={{
        x: columns.reduce((sum, column) => sum + (typeof column.width === 'number' ? column.width : 0), 0)
          + ANT_TABLE_INJECTED_COLUMN_WIDTH,
      }}
      pagination={props.pagination ?? false}
    />
  );
}
