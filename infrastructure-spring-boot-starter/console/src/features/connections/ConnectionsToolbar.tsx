import { Button, Progress, Tooltip, Typography } from 'antd';
import ConnectionHealthBand from '../../pages/ConnectionHealthBand';
import { formatDateTime } from '../../utils/datetime.ts';
import { connectionRefreshHint, connectionSnapshotFreshnessText } from './connectionsView';
import { ConnectionKpiRow } from './ConnectionKpiRow';
import { ToolbarFilters } from './ToolbarFilters';
import { ConnectionListControls } from './ConnectionListControls';
import type { ConnectionsPageModel } from './useConnectionsPage';

export function ConnectionsToolbar({ model }: { model: ConnectionsPageModel }) {
  const {
    applyColumnPreset,
    applyTableDensity,
    autoRefreshSec,
    availableSourceCount,
    cacheExpiresAt,
    canRefreshConnections,
    chromeCollapsed,
    configuredSourceCount,
    connectionView,
    dbxExportIpAllowed,
    dispatchSelection,
    exportDbxConfig,
    exportTable,
    failedEnvironments,
    filterVerifyBlockedReason,
    frozenFilterChanged,
    hasActiveFilters,
    jobStarting,
    lastRunFailedCount,
    lastSuccessfulRefreshAt,
    listLoadFailed,
    listLoadedOnce,
    longJobActive,
    overviewConclusion,
    overviewScope,
    pageVerifyBlockedReason,
    pendingExpanded,
    records,
    resetColumnWidths,
    resetFilters,
    resetTablePrefs,
    scopeSummary,
    selection,
    selectionCount,
    sessionExpired,
    setAutoRefreshSec,
    setPendingExpanded,
    showVerificationFailures,
    snapshotBandLabel,
    snapshotExpired,
    socketConnected,
    startLongJob,
    tablePrefs,
    toggleColumnVisibility,
    toolbarProps,
    total,
    verificationTally,
    verifyCurrentFilter,
    verifyCurrentPage,
    verifyPercent,
    visibleColumnKeys,
    workbenchSummary,
  } = model;
  return (
    <>
      {connectionView === 'list' ? (
      <ToolbarFilters
        {...toolbarProps}
        leadingSlot={chromeCollapsed ? null : (
          <>
            <ConnectionKpiRow
              overviewConclusion={overviewConclusion}
              overviewScope={overviewScope}
              records={records}
              scopeSummary={scopeSummary}
              workbenchSummary={workbenchSummary}
              total={total}
              loaded={listLoadedOnce}
            />
            <ConnectionHealthBand
              loaded={listLoadedOnce}
              loadFailed={listLoadFailed}
              sourceOk={availableSourceCount}
              sourceTotal={configuredSourceCount}
              failedEnvironments={failedEnvironments}
              snapshotLabel={snapshotBandLabel}
              snapshotDetail={listLoadedOnce ? connectionSnapshotFreshnessText({
                lastRefreshText: formatDateTime(lastSuccessfulRefreshAt),
                expiresText: formatDateTime(cacheExpiresAt),
                snapshotExpired,
              }) : undefined}
              reachableCount={verificationTally.reachable}
              failedCount={verificationTally.failed}
              totalCount={records.length}
              pendingCount={verificationTally.pending}
              scopeTotalCount={total}
              scopePendingCount={scopeSummary?.notVerified}
              pendingExpanded={pendingExpanded}
              onTogglePending={() => setPendingExpanded((expanded) => !expanded)}
              onRefresh={() => void startLongJob('REFRESH')}
              refreshDisabled={sessionExpired || !socketConnected || longJobActive}
              refreshHidden={!canRefreshConnections}
              refreshHint={connectionRefreshHint({ sessionExpired, socketConnected, longJobActive, snapshotExpired })}
            />
            {pendingExpanded ? (
              <div className="infra-connection-verify-panel">
                <Progress
                  percent={verifyPercent}
                  size="small"
                  showInfo={false}
                  style={{ width: 160 }}
                  aria-label={`本页验证进度 ${verifyPercent}%`}
                />
                <Typography.Text type="secondary">
                  {total > records.length ? `本页进度 ${verifyPercent}%` : `验证进度 ${verifyPercent}%`}
                  {' · '}可达 {verificationTally.reachable.toLocaleString()}
                  {' · '}失败 {verificationTally.failed.toLocaleString()}
                  {' · '}待验证 {verificationTally.pending.toLocaleString()}
                  {scopeSummary && total > records.length
                    ? `（当前范围待验证 ${scopeSummary.notVerified.toLocaleString()}/${total.toLocaleString()}）`
                    : null}
                </Typography.Text>
                <div className="infra-connection-verify-panel-actions">
                  <Tooltip title={filterVerifyBlockedReason} placement="bottom" trigger={['hover', 'focus']}>
                    <span
                      className="connection-quick-action-guard"
                      tabIndex={filterVerifyBlockedReason ? 0 : -1}
                      aria-label={filterVerifyBlockedReason
                        ? `只读验证不可用：${filterVerifyBlockedReason}`
                        : undefined}
                    >
                      <Button
                        size="small"
                        loading={jobStarting === 'VERIFY'}
                        disabled={Boolean(filterVerifyBlockedReason)}
                        onClick={verifyCurrentFilter}
                      >
                        验证当前筛选
                      </Button>
                    </span>
                  </Tooltip>
                  <Tooltip title={pageVerifyBlockedReason} placement="bottom" trigger={['hover', 'focus']}>
                    <span
                      className="connection-quick-action-guard"
                      tabIndex={pageVerifyBlockedReason ? 0 : -1}
                      aria-label={pageVerifyBlockedReason
                        ? `只读验证不可用：${pageVerifyBlockedReason}`
                        : undefined}
                    >
                      <Button
                        size="small"
                        loading={jobStarting === 'VERIFY'}
                        disabled={Boolean(pageVerifyBlockedReason)}
                        onClick={verifyCurrentPage}
                      >
                        验证当前页
                      </Button>
                    </span>
                  </Tooltip>
                  {lastRunFailedCount > 0 ? (
                    <Button size="small" danger onClick={showVerificationFailures}>
                      查看失败 ({lastRunFailedCount.toLocaleString()})
                    </Button>
                  ) : null}
                </div>
              </div>
            ) : null}
          </>
        )}
        listControlsSlot={(
          <ConnectionListControls
            applyColumnPreset={applyColumnPreset}
            applyTableDensity={applyTableDensity}
            dispatchSelection={dispatchSelection}
            exportTable={exportTable}
            exportDbxConfig={(scope) => void exportDbxConfig(scope)}
            dbxExportIpAllowed={dbxExportIpAllowed}
            autoRefreshSec={autoRefreshSec}
            setAutoRefreshSec={setAutoRefreshSec}
            frozenFilterChanged={frozenFilterChanged}
            hasActiveFilters={hasActiveFilters}
            resetFilters={resetFilters}
            resetColumnWidths={resetColumnWidths}
            resetTablePrefs={resetTablePrefs}
            selection={selection}
            selectionCount={selectionCount}
            tablePrefs={tablePrefs}
            toggleColumnVisibility={toggleColumnVisibility}
            visibleColumnKeys={visibleColumnKeys}
          />
        )}
      />
      ) : null}
    </>
  );
}
