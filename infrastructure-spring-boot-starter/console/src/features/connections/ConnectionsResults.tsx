import { ConnectionTableRegion } from './ConnectionTableRegion';
import { ConnectionInstancesPanel } from './ConnectionInstancesPanel';
import { connectionRefreshHint } from './connectionsView';
import { buildConnectionToResourceUrl } from '../../pages/crossModuleNav';
import {
  CONNECTION_PAGE_SIZE_OPTIONS,
  CONNECTION_PAGE_SIZE_STORAGE_KEY,
  TABLE_SORT_FIELD_LABELS,
} from './connectionPageModel';
import type { ConnectionsPageModel } from './useConnectionsPage';

export function ConnectionsResults({ model }: { model: ConnectionsPageModel }) {
  const {
    applyColumnWidths,
    canRefreshConnections,
    changePageSize,
    colMenu,
    columnMenuItems,
    columnsKeyboard,
    connectionView,
    consoleSortValue,
    copyRowJson,
    copySafeDetailValue,
    ctxMenu,
    dispatchSelection,
    emptyState,
    findTextOf,
    goPage,
    handleConsoleSortChange,
    listLoadFailed,
    listLoadedOnce,
    loadConnections,
    loading,
    longJobActive,
    navigate,
    openDetails,
    openDiagnostics,
    options,
    pageNum,
    pageSize,
    query,
    queryRef,
    records,
    resetFilters,
    resetSingleColumnWidth,
    resolveRowIdentity,
    rowSelection,
    selected,
    selectionCount,
    sessionExpired,
    setColMenu,
    setCtxMenu,
    snapshotBanner,
    snapshotExpired,
    socketConnected,
    startLongJob,
    tablePrefs,
    tableRegionRef,
    tableSort,
    total,
  } = model;
  return (
    <>
      {connectionView === 'list' ? (
      <ConnectionTableRegion
        columnWidths={tablePrefs.widths}
        onWidthsChange={applyColumnWidths}
        onWidthReset={resetSingleColumnWidth}
        onHeaderContextMenu={setColMenu}
        regionRef={tableRegionRef}
        loading={loading}
        listLoadedOnce={listLoadedOnce}
        listLoadFailed={listLoadFailed}
        keepTableVisible={Boolean(snapshotBanner.keepTableVisible)}
        rowMenu={ctxMenu}
        onRowMenuClose={() => setCtxMenu(null)}
        columnMenu={colMenu}
        onColumnMenuClose={() => setColMenu(null)}
        columnMenuItems={columnMenuItems}
        resolveRowIdentity={resolveRowIdentity}
        copySafeDetailValue={copySafeDetailValue}
        onOpenFromMenu={openDetails}
        columns={columnsKeyboard}
        dataSource={records}
        rowSelection={rowSelection}
        density={tablePrefs.density}
        refetching={loading && listLoadedOnce}
        sortLabel={tableSort
          ? `当前按「${TABLE_SORT_FIELD_LABELS[tableSort.field]}」${tableSort.order === 'ascend' ? '升序' : '降序'}排列（服务端排序，跨页一致）`
          : null}
        sortValue={consoleSortValue}
        onSortChange={handleConsoleSortChange}
        findTextOf={findTextOf}
        activeRowKey={selected?.connectionId ?? null}
        emptyState={emptyState}
        keyword={query.keyword ?? null}
        selectionCount={selectionCount}
        onReload={() => void loadConnections()}
        onResetFilters={resetFilters}
        onSearchInResourceLocator={(kw) => navigate(buildConnectionToResourceUrl({ keyword: kw }))}
        onRefreshSources={canRefreshConnections ? () => void startLongJob('REFRESH') : undefined}
        refreshSourcesDisabled={sessionExpired || !socketConnected || longJobActive}
        refreshSourcesHint={connectionRefreshHint({ sessionExpired, socketConnected, longJobActive, snapshotExpired })}
        onOpenDetails={openDetails}
        onOpenDiagnostics={openDiagnostics}
        onContextMenu={(event, record) => {
          event.preventDefault();
          setCtxMenu({ x: event.clientX, y: event.clientY, record });
        }}
        onCopyRowJson={copyRowJson}
        onClearSelection={() => dispatchSelection({ type: 'CLEAR' })}
        total={total}
        pageNum={pageNum}
        pageSize={pageSize}
        pageSizeOptions={CONNECTION_PAGE_SIZE_OPTIONS}
        pageSizeStorageKey={CONNECTION_PAGE_SIZE_STORAGE_KEY}
        onPageSizeChange={changePageSize}
        onPageChange={(page) => {
          goPage(page);
          void loadConnections(queryRef.current, page, pageSize);
        }}
      />
      ) : (
        <ConnectionInstancesPanel
          options={options}
          onOpenConnection={openDetails}
        />
      )}

    </>
  );
}
