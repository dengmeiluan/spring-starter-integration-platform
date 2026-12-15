import { ReloadOutlined, SafetyCertificateOutlined } from '@ant-design/icons';
import { Button, Space, Typography } from 'antd';
import { recordRecentObject, searchInfrastructure, suggestConnectionFacets } from '../api/infrastructure';
import ConsoleSessionGate from '../components/ConsoleSessionGate';
import { ConnectionViewSwitch } from '../features/connections/connectionViewSwitch';
import { ConnectionCommandPalette } from '../features/connections/ConnectionCommandPalette';
import { ConnectionPageChrome, ConnectionPageMasthead } from '../features/connections/ConnectionPageChrome';
import { LiveTelemetryPill } from '../components/LiveTelemetryPill';
import { connectionGenericReasonText, connectionReasonText } from '../features/connections/connectionCapabilities';
import { MCP_ACCESS_PATH, postCrossModuleNavToHost } from './crossModuleNav';
import { toggleFilterChip, type FilterField } from '../features/connections/filterChipsView';
import { PROGRESS_STAGE_LABELS } from '../features/connections/connectionPagePresentation';
import SemanticTag from '../components/SemanticTag';
import {
  REFRESH_PERMISSION,
} from '../features/connections/connectionPageModel';
import { ConnectionsToolbar } from '../features/connections/ConnectionsToolbar';
import { ConnectionsBatchActions } from '../features/connections/ConnectionsBatchActions';
import { ConnectionsResults } from '../features/connections/ConnectionsResults';
import { ConnectionsDrawerHost } from '../features/connections/ConnectionsDrawerHost';
import { useConnectionsPage } from '../features/connections/useConnectionsPage';

export default function ConnectionsPage({ active = true }: { active?: boolean } = {}) {
  const model = useConnectionsPage(active);
  const {
    autoRefreshSec,
    canRefreshConnections,
    cancelLongJob,
    changeConnectionView,
    chromeCollapsed,
    connectionView,
    currentStageProgress,
    detailedProgressVisible,
    dismissBanner,
    dismissedBanners,
    fromBannerDismissed,
    fromTarget,
    jobOutcome,
    jobStarting,
    listLoadErrorReason,
    listLoadFailed,
    listLoadedOnce,
    loadConnections,
    loading,
    longJobActive,
    navigate,
    openPaletteItem,
    paletteOpen,
    progress,
    query,
    records,
    replaceQuery,
    resetProgress,
    retryVerificationTarget,
    runPaletteCommand,
    sessionExpired,
    sessionToken,
    setFromBannerDismissed,
    setPaletteOpen,
    snapshotBanner,
    snapshotExpired,
    socketConnected,
    socketOffline,
    sseStream,
    startLongJob,
    toggleChrome,
    unavailableConfiguredSources,
  } = model;
  if (!sessionToken) {
    return (
      <div className="page-panel infrastructure-connections-page">
        <ConsoleSessionGate />
      </div>
    );
  }

  return (
    <div className={`page-panel infrastructure-connections-page${connectionView === 'instances' ? ' is-instances-view' : ''}`}>
      <ConnectionPageChrome
        // 2026-11-19 R36：页面反馈已走 sonner，antd message 容器退役——
        // Chrome 的插槽（ReactNode）传 null 保持其 props 契约不变（锁外组件）。
        contextHolder={null}
        sessionExpired={sessionExpired}
        socketOffline={socketOffline}
        dismissedBanners={dismissedBanners}
        dismissBanner={dismissBanner}
        fromTarget={fromTarget}
        fromBannerDismissed={fromBannerDismissed}
        setFromBannerDismissed={setFromBannerDismissed}
        navigate={navigate}
        loading={loading}
        listLoadFailed={listLoadFailed}
        listLoadErrorReason={listLoadErrorReason}
        listLoadedOnce={listLoadedOnce}
        socketConnected={socketConnected}
        longJobActive={longJobActive}
        canRefreshConnections={canRefreshConnections}
        jobStarting={jobStarting}
        refreshPermission={REFRESH_PERMISSION}
        snapshotBanner={snapshotBanner}
        hideDegradedBanner={!chromeCollapsed}
        unavailableConfiguredSources={unavailableConfiguredSources}
        detailedProgressVisible={detailedProgressVisible}
        progress={progress}
        currentStageProgress={currentStageProgress}
        progressStageLabels={PROGRESS_STAGE_LABELS}
        reasonText={connectionReasonText}
        genericReasonText={connectionGenericReasonText}
        cancelLongJob={() => void cancelLongJob()}
        onReload={() => void loadConnections()}
        onRefreshSources={() => void startLongJob('REFRESH')}
      />
      {jobOutcome && !(jobOutcome.tone === 'success' && snapshotExpired) ? (
        <section
          className="connection-job-outcome"
          data-tone={jobOutcome.tone}
          aria-label="最近基础设施任务结果"
        >
          <div className="connection-job-outcome-copy">
            <div className="connection-job-outcome-heading">
              <SemanticTag tone={jobOutcome.tone === 'success'
                ? 'success'
                : (jobOutcome.tone === 'error' ? 'error' : 'warning')}
              >
                {jobOutcome.title}
              </SemanticTag>
              <Typography.Text type="secondary">{jobOutcome.description}</Typography.Text>
            </div>
            {progress.reasonCode ? (
              <Typography.Text type="secondary">
                {connectionReasonText(progress.reasonCode) || connectionGenericReasonText}
              </Typography.Text>
            ) : null}
          </div>
          {jobOutcome.retryAction ? (
            <Button
              size="small"
              icon={<ReloadOutlined />}
              disabled={!socketConnected || longJobActive
                || (jobOutcome.retryAction === 'VERIFY'
                  && (snapshotExpired || !retryVerificationTarget))}
              onClick={() => {
                if (jobOutcome.retryAction === 'VERIFY' && retryVerificationTarget) {
                  void startLongJob('VERIFY', retryVerificationTarget);
                  return;
                }
                void startLongJob('REFRESH');
              }}
            >
              按原范围重试
            </Button>
          ) : (
            <Button size="small" onClick={resetProgress}>
              关闭
            </Button>
          )}
        </section>
      ) : null}

      {/* 2.0.22 深度重构：文字墙概览 → KPI 卡片行（数字大标签小，一眼分级）。
          2.0.28 口径如实化：五卡统计的是本页 records（服务端未提供筛选范围分类聚合），
          第一卡直接标「本页连接」，页/总范围说明并入其 tooltip——此前第一卡与分段器
          「全部 (289)」两套口径并存互相打架。
          结论句保留为总量卡 hover tooltip（不丢信息，只降噪音）。 */}
      {/* 质感轮：三页统一页头身份——20px 标题 + 12px 副题；口径说明紧贴标题 */}
      <ConnectionPageMasthead
        title="连接中心"
        subtitle="检索、验证并安全复制所有环境的连接配置"
        policyTooltip="连接配置目录：来自已登记来源的快照解析；验证与刷新均为只读操作，生产凭据永不展示、复制或导出"
        chromeCollapsed={chromeCollapsed} onToggleChrome={toggleChrome}
        liveTelemetry={<LiveTelemetryPill stream={sseStream} />}
        aside={(
          <Space size={8} align="center">
            <Button
              type="link"
              size="small"
              icon={<SafetyCertificateOutlined />}
              onClick={() => {
                const url = `${MCP_ACCESS_PATH}?mcp-tab=audit`;
                postCrossModuleNavToHost(url);
                navigate(url);
              }}
            >
              安全审计
            </Button>
            <ConnectionViewSwitch value={connectionView} onChange={changeConnectionView} />
          </Space>
        )}
      />
      <ConnectionsToolbar model={model} />
      <ConnectionsBatchActions model={model} />
      <ConnectionsResults model={model} />
      <ConnectionsDrawerHost model={model} />
      <ConnectionCommandPalette
        open={paletteOpen}
        onClose={() => setPaletteOpen(false)}
        onOpen={() => setPaletteOpen(true)}
        active={active}
        currentQuery={query}
        onToggleFilter={(field: FilterField, value: string) => replaceQuery(toggleFilterChip(query, field, value))}
        onRunCommand={runPaletteCommand}
        onOpenItem={openPaletteItem}
        searchFn={(keyword) => searchInfrastructure(keyword)}
        suggestFn={(keyword) => suggestConnectionFacets(keyword)}
        autoRefreshSec={autoRefreshSec}
        records={records}
        onRecordRecentObject={(objectType, objectKey) => {
          void recordRecentObject(objectType, objectKey).catch(() => undefined);
        }}
        navigate={navigate}
      />
</div>
  );
}
