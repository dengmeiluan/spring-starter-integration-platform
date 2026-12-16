import type { ReactNode, RefObject } from 'react';
import { withPageSizeParam } from './connectionPager';
import { ConfigProvider } from 'antd';
import type { TableProps } from 'antd';
import { useNavigate } from 'react-router';
import type { InfrastructureConnectionVO } from '../../api/infrastructure';
import type { ConsoleSortState, ConsoleTableColumn } from '../../components/table/ConsoleTable';
import { ConnectionsTable } from './ConnectionsTable';
import { BackToTop } from '../../components/BackToTop';
import LoadingTopline from '../../components/LoadingTopline';
import { TableContextMenu } from '../../components/TableContextMenu';
import { pageToParams } from '../../hooks/useServerPagination';
import type { ConnectionEmptyState } from './connectionsView';
import { buildMcpQueryUrl, postCrossModuleNavToHost } from '../../pages/crossModuleNav';
import { consolePrefsStorage } from '../../store/consolePrefs.ts';

/**
 * 连接表的**区域壳**：后台刷新细条 / 行右键菜单 / 列头右键菜单 / 表格本体 + 回到顶部。
 * 表内查找（Ctrl/⌘+F）与窗口化/分页统一由 {@link ConsoleTable} 承载。
 */
export interface ConnectionTableRegionProps {
  /** 表区容器的 ref（页面用它做锚定滚动与列填充基准测量）。 */
  regionRef: RefObject<HTMLDivElement | null>;
  loading: boolean;
  listLoadedOnce: boolean;
  listLoadFailed: boolean;
  keepTableVisible: boolean;

  // ── 右键菜单 ────────────────────────────────────────────────────────────
  rowMenu: { x: number; y: number; record: InfrastructureConnectionVO } | null;
  onRowMenuClose: () => void;
  columnMenu: { x: number; y: number; colKey: string } | null;
  onColumnMenuClose: () => void;
  columnMenuItems: (colKey: string) => Array<{ key: string; label: ReactNode; onClick?: () => void }>;
  resolveRowIdentity: (record: InfrastructureConnectionVO) => { primary: string; secondary: string };
  copySafeDetailValue: (value: string, label: string) => Promise<void>;
  onOpenFromMenu: (record: InfrastructureConnectionVO) => void;

  // ── 表格本体 ────────────────────────────────────────────────────────────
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
  emptyState: ConnectionEmptyState;
  keyword: string | null;
  selectionCount: number;
  onReload: () => void;
  onResetFilters: () => void;
  onSearchInResourceLocator: (keyword: string) => void;
  onRefreshSources?: () => void;
  refreshSourcesDisabled?: boolean;
  refreshSourcesHint?: string | null;
  onOpenDetails: (record: InfrastructureConnectionVO) => void;
  onOpenDiagnostics: (record: InfrastructureConnectionVO) => void;
  onContextMenu: (event: React.MouseEvent, record: InfrastructureConnectionVO) => void;
  onCopyRowJson: (record: InfrastructureConnectionVO) => void;
  onClearSelection: () => void;
  columnWidths?: Record<string, number>;
  onWidthsChange: (widths: Record<string, number>) => void;
  onWidthReset: (key: string) => void;
  onHeaderContextMenu: (target: { x: number; y: number; colKey: string }) => void;

  // ── 分页器 ──────────────────────────────────────────────────────────────
  total: number;
  pageNum: number;
  pageSize: number;
  pageSizeOptions: readonly number[];
  pageSizeStorageKey: string;
  onPageSizeChange: (pageSize: number) => void;
  onPageChange: (page: number) => void;
}

export function ConnectionTableRegion(props: ConnectionTableRegionProps): ReactNode {
  const {
    regionRef,
    loading,
    listLoadedOnce,
    listLoadFailed,
    keepTableVisible,
    rowMenu,
    onRowMenuClose,
    columnMenu,
    onColumnMenuClose,
    columnMenuItems,
    resolveRowIdentity,
    copySafeDetailValue,
    onOpenFromMenu,
    ...table
  } = props;
  const pagedTotal = Number(table.total) || 0;
  const pagedSize = Number(table.pageSize) || 20;
  const pagedPage = Number(table.pageNum) || 1;
  const pagedPageCount = Math.max(1, Math.ceil(pagedTotal / pagedSize));
  const navigate = useNavigate();

  return (
    <div
      className={`connection-table-region${!loading && table.dataSource.length === 0 && !listLoadFailed ? ' is-empty' : ''}`}
      ref={regionRef}
    >
      <LoadingTopline active={loading && listLoadedOnce && !keepTableVisible} />
      {rowMenu ? (
        <TableContextMenu
          x={rowMenu.x}
          y={rowMenu.y}
          onClose={onRowMenuClose}
          items={[
            {
              key: 'copy-name',
              label: '复制连接名',
              onClick: () => {
                const identity = resolveRowIdentity(rowMenu.record);
                void copySafeDetailValue(String(identity.primary ?? ''), '连接名');
              },
            },
            {
              key: 'copy-json',
              label: '复制行 JSON',
              onClick: () => void copySafeDetailValue(JSON.stringify(rowMenu.record, null, 2), '行 JSON'),
            },
            { key: 'open-detail', label: '打开详情', onClick: () => onOpenFromMenu(rowMenu.record) },
            {
              key: 'open-mcp',
              label: <span title="在 MCP 接入页打开 infra_connections 工具，并预填该连接的 connectionId">用 MCP 查询</span>,
              onClick: () => {
                const url = buildMcpQueryUrl('infra_connections', {
                  connectionId: rowMenu.record.connectionId,
                });
                postCrossModuleNavToHost(url);
                navigate(url);
              },
            },
          ]}
        />
      ) : null}
      {columnMenu ? (
        <TableContextMenu
          x={columnMenu.x}
          y={columnMenu.y}
          onClose={onColumnMenuClose}
          items={columnMenuItems(columnMenu.colKey)}
        />
      ) : null}
      <ConfigProvider componentSize="small">
        <ConnectionsTable
          columns={table.columns}
          dataSource={table.dataSource}
          rowSelection={table.rowSelection}
          density={table.density}
          refetching={table.refetching}
          sortLabel={table.sortLabel}
          sortValue={table.sortValue}
          onSortChange={table.onSortChange}
          findTextOf={table.findTextOf}
          activeRowKey={table.activeRowKey}
          listLoadedOnce={listLoadedOnce}
          listLoadFailed={listLoadFailed}
          loading={loading}
          emptyState={table.emptyState}
          keyword={table.keyword}
          onReload={table.onReload}
          onResetFilters={table.onResetFilters}
          onSearchInResourceLocator={table.onSearchInResourceLocator}
          onRefreshSources={table.onRefreshSources}
          refreshSourcesDisabled={table.refreshSourcesDisabled}
          refreshSourcesHint={table.refreshSourcesHint}
          onOpenDetails={table.onOpenDetails}
          onOpenDiagnostics={table.onOpenDiagnostics}
          onContextMenu={table.onContextMenu}
          onCopyRowJson={table.onCopyRowJson}
          onClearSelection={table.onClearSelection}
          selectionCount={table.selectionCount}
          columnWidths={props.columnWidths}
          onWidthsChange={props.onWidthsChange}
          onWidthReset={props.onWidthReset}
          onHeaderContextMenu={props.onHeaderContextMenu}
          pagination={{
            manual: true,
            total: pagedTotal,
            page: pagedPage,
            pageSize: pagedSize,
            pageSizeOptions: table.pageSizeOptions as unknown as number[],
            showSizeChanger: true,
            showQuickJumper: true,
            size: 'middle',
            visibility: 'always',
            className: 'connection-table-pager',
            summary: (
              <>
                共 {pagedTotal.toLocaleString()} 条
                {pagedTotal > 0
                  ? ` · 第 ${pagedPage}/${pagedPageCount} 页 · 每页 ${pagedSize.toLocaleString()} 条`
                  : ''}
              </>
            ),
            onChange: (page, nextPageSize) => {
              if (nextPageSize !== table.pageSize) {
                table.onPageSizeChange(nextPageSize);
                consolePrefsStorage.setItem(table.pageSizeStorageKey, String(nextPageSize));
                const params = new URLSearchParams(window.location.search);
                pageToParams(params, 1);
                const search = withPageSizeParam(params.toString(), nextPageSize);
                window.history.replaceState(
                  null,
                  '',
                  search ? `${window.location.pathname}?${search}` : window.location.pathname,
                );
                return;
              }
              table.onPageChange(page);
            },
          }}
        />
      </ConfigProvider>
      <BackToTop resolveScrollContainer={() => document.querySelector(
        '.connection-table-region .ant-table-content',
      )} />
    </div>
  );
}

/** 分页跳转（页面注入）：把「换页长之后重载」留在页面，区域壳只管交互。 */
export type ConnectionTablePagerHandlers = Pick<
  ConnectionTableRegionProps,
  'onPageChange' | 'onPageSizeChange' | 'pageSizeStorageKey'
>;

