import { ConnectionBatchBar } from './ConnectionBatchBar';
import { connectionProviderLabel } from './connectionCapabilities';
import { CONNECTION_TEMPLATE_FAMILY_LABELS } from './connectionTemplateView';
import { localDebugProviderStrategyDescription } from './connectionLocalDebugPlan';
import { selectOptions } from './connectionPagePresentation';
import type { ConnectionsPageModel } from './useConnectionsPage';

export function ConnectionsBatchActions({ model }: { model: ConnectionsPageModel }) {
  const {
    batchExportBlockedReason,
    batchVerifyBlockedReason,
    connectionView,
    copySafeCoordinates,
    deduplicationMode,
    dispatchSelection,
    exportFamily,
    exporting,
    includeCredentials,
    jobStarting,
    openFieldCopyDialog,
    options,
    preferredProvider,
    preflightLoading,
    providerSelectionMode,
    query,
    records,
    runPreflight,
    selectedEnvironmentSegments,
    selectedLoadedRecords,
    selectedProductSegments,
    selectedVerificationTarget,
    selection,
    selectionCount,
    setDeduplicationMode,
    setExportFamily,
    setIncludeCredentials,
    setPreferredProvider,
    setPreflight,
    setProviderSelectionMode,
    snapshotExpired,
    snapshotVersion,
    startLongJob,
    total,
  } = model;
  return (
    <>
      {/* 2026-11-18 修复生产白屏：批量条的 onInvalidate 原写 `resetPreflight`，但页面里
          根本没有这个标识符——**勾选任意一行**（selectionCount 变真、批量条开始渲染）就会
          求值它 → Uncaught ReferenceError → 整页白屏（生产实测：勾选前 bodyLen 3545、勾选后 0）。
          onInvalidate 的语义是「导出格式/凭据等任一改动都要让预检失效」，对应动作即清空预检结果。 */}
      {selectionCount && connectionView === 'list' ? (
        <ConnectionBatchBar
          selection={selection}
          selectionCount={selectionCount}
          selectionMode={selection.mode === 'FILTER_ALL' ? 'FILTER_ALL' : 'PAGE'}
          records={records}
          total={total}
          snapshotVersion={snapshotVersion}
          snapshotExpired={snapshotExpired}
          preflightLoading={preflightLoading}
          exporting={exporting}
          includeCredentials={includeCredentials}
          deduplicationMode={deduplicationMode}
          preferredProvider={preferredProvider}
          providerSelectionMode={providerSelectionMode}
          exportFamily={exportFamily}
          templateFamilyLabels={CONNECTION_TEMPLATE_FAMILY_LABELS}
          providerOptions={selectOptions(options.providerTypes, connectionProviderLabel)}
          providerLabel={connectionProviderLabel}
          providerStrategyDescription={localDebugProviderStrategyDescription}
          selectedEnvironmentSegments={selectedEnvironmentSegments}
          selectedProductSegments={selectedProductSegments}
          selectedVerificationTarget={selectedVerificationTarget}
          selectedLoadedRecords={selectedLoadedRecords}
          verifyBlockedReason={batchVerifyBlockedReason}
          exportBlockedReason={batchExportBlockedReason}
          jobStarting={jobStarting}
          onSelectionModeChange={(mode) => {
            if (mode === 'FILTER_ALL') {
              dispatchSelection({
                type: 'SELECT_FILTER_ALL',
                filter: query,
                snapshotVersion,
                matchedCount: total,
              });
            } else {
              dispatchSelection({
                type: 'SELECT_PAGE',
                connectionIds: records.map((record) => record.connectionId),
              });
            }
          }}
          onIncludeCredentialsChange={setIncludeCredentials}
          onDeduplicationModeChange={setDeduplicationMode}
          onPreferredProviderChange={(value) => {
            setPreferredProvider(value);
            if (!value) {
              setProviderSelectionMode('PREFER_WITH_FALLBACK');
            }
          }}
          onProviderSelectionModeChange={setProviderSelectionMode}
          onExportFamilyChange={setExportFamily}
          onOpenFieldCopy={openFieldCopyDialog}
          onCopyCoordinates={(targets) => void copySafeCoordinates(targets)}
          onVerifySelected={() => {
            if (!selectedVerificationTarget) return;
            void startLongJob('VERIFY', selectedVerificationTarget);
          }}
          onPreflight={() => void runPreflight()}
          onClear={() => dispatchSelection({ type: 'CLEAR' })}
          onInvalidate={() => setPreflight(null)}
        />
      ) : null}

    </>
  );
}
