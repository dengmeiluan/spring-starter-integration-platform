import type { ReactNode } from 'react';
import { Alert, Button, Popover, Progress, Space, Tooltip, Typography } from 'antd';
import { InfoCircleOutlined, ReloadOutlined, StopOutlined } from '@ant-design/icons';
import SessionExpiredNotice from '../../components/SessionExpiredNotice';
import PermissionButton from '../../components/PermissionButton';
import type { InfrastructureConnectionProgressState } from './connectionProgress';
import SemanticTag from '../../components/SemanticTag';

/**
 * 连接页的**页头 + 横幅条 + 任务面板**（2026-11-13 自 4k 行页面下沉）。
 *
 * <h3>这一块为什么值得先抽</h3>
 * 它只**读**状态、只发 3 个回调（重新加载 / 刷新来源 / 取消任务），没有任何写回路径——
 * 是整页里唯一「抽走不需要改数据流」的一大块。抽走之后，页面主体剩下工具栏、表格、
 * 抽屉挂载三块，读起来像一张结构图而不是一段长文。
 *
 * <h3>五条随实现搬走的展示纪律（每一条都来自一次实测事故）</h3>
 * <ol>
 *   <li>**横幅进常驻插槽**（`infra-notice-strip`，min-height 固定）：横幅出现/消失不推动下方内容——
 *       刷新点击后两次全页 reflow 的终修，与资源页同款。</li>
 *   <li>**多行面板不进插槽**：验证面板与任务进度走正常文档流。插槽是 30px 单行纪律，
 *       多行内容塞进去会被 flex 压至 min-height 后**叠压 KPI 行**（窄视口实测截图）。</li>
 *   <li>**禁用可解释**：验证按钮禁用时，原因走 Tooltip + `span` 包装（disabled 按钮不派发鼠标事件），
 *       且 `tabIndex` 在禁用时置 0——键盘用户也要能看到原因。</li>
 *   <li>**无权限不装作坏了**：快照横幅在没有刷新权限时给一句话交代归因，
 *       而不是留空动作区让人以为前端坏了。</li>
 *   <li>**会话过期时横幅唯一**：已过期就抑制衍生错误条，避免三条同根因提示堆叠。</li>
 * </ol>
 */
export interface ConnectionPageChromeProps {
  /** antd message 的 contextHolder（页面级消息容器，必须挂在页面根）。 */
  contextHolder: ReactNode;
  sessionExpired: boolean;
  /** 实时通道离线（socket.io 层）。 */
  socketOffline: boolean;
  dismissedBanners: Set<string>;
  dismissBanner: (key: string) => void;
  /** 跨页跳转来源（资源页「查找连接」带来的一条来路信息）。 */
  // 页面取自 initialUrlQuery.from，可能是 undefined（没有来源参数时）
  fromTarget: { label: string; path: string } | null | undefined;
  fromBannerDismissed: boolean;
  setFromBannerDismissed: (dismissed: boolean) => void;
  navigate: (path: string) => void;

  loading: boolean;
  listLoadFailed: boolean;
  /** 2026-11-18：失败原因（域码 / HTTP 码 / 网络错误）。横幅里显式说出，替代只给一句泛化提示。 */
  listLoadErrorReason?: string | null;
  listLoadedOnce: boolean;
  socketConnected: boolean;
  longJobActive: boolean;
  canRefreshConnections: boolean;
  jobStarting: string | null;
  refreshPermission: string;

  /** 快照横幅（已由页面从快照状态算出）。 */
  snapshotBanner: {
    kind: string;
    tone: 'success' | 'info' | 'warning' | 'error';
    text: string;
    showRefreshEntry?: boolean;
  };
  /**
   * 2026-11-23 v3.2：概览展开时健康带就在下方，同样的失败事实 + 同样的「刷新来源」
   * 按钮会在一屏内出现两次。此时由页面传 true 抑制 DEGRADED 横幅；概览收起
   * （手机/606 宿主）时传 false，横幅就是唯一的失败说明与动作入口。
   */
  hideDegradedBanner?: boolean;
  unavailableConfiguredSources: Array<{
    sourceKey: string;
    sourceDisplayName?: string | null;
    stale?: boolean;
    reasonCode?: string | null;
    reasonText?: string | null;
  }>;

  // ── 验证面板 ────────────────────────────────────────────────────────────
  pendingExpanded: boolean;
  verifyPercent: number;
  verificationTally: { reachable: number; failed: number; pending: number };
  lastRunFailedCount: number;
  filterVerifyBlockedReason: string | null;
  pageVerifyBlockedReason: string | null;
  verifyCurrentFilter: () => void;
  verifyCurrentPage: () => void;
  showVerificationFailures: () => void;

  // ── 任务进度面板 ────────────────────────────────────────────────────────
  detailedProgressVisible: boolean;
  progress: InfrastructureConnectionProgressState;
  currentStageProgress: { completed: number; total: number } | null;
  progressStageLabels: Record<string, string>;
  reasonText: (code: string) => string | null;
  genericReasonText: string;
  cancelLongJob: () => void;

  /** 三个回调：这一块只读，写操作全在页面。 */
  onReload: () => void;
  onRefreshSources: () => void;
}

export function ConnectionPageChrome(props: ConnectionPageChromeProps): ReactNode {
  const {
    contextHolder,
    sessionExpired,
    socketOffline,
    dismissedBanners,
    dismissBanner,
    fromTarget,
    fromBannerDismissed,
    setFromBannerDismissed,
    navigate,
    loading,
    listLoadFailed,
    listLoadErrorReason,
    listLoadedOnce,
    socketConnected,
    longJobActive,
    canRefreshConnections,
    jobStarting,
    refreshPermission,
    snapshotBanner,
    hideDegradedBanner,
    unavailableConfiguredSources,
    pendingExpanded,
    verifyPercent,
    verificationTally,
    lastRunFailedCount,
    filterVerifyBlockedReason,
    pageVerifyBlockedReason,
    verifyCurrentFilter,
    verifyCurrentPage,
    showVerificationFailures,
    detailedProgressVisible,
    progress,
    currentStageProgress,
    progressStageLabels,
    reasonText,
    genericReasonText,
    cancelLongJob,
    onReload,
    onRefreshSources,
  } = props;

  return (
    <>
      {contextHolder}

      {/* 2.0.51 预留横幅插槽：常驻 min-height，横幅出现/消失（快照轮转提示、来源
          健康等）不再推动下方内容——刷新点击后两次全页 reflow 的终修，与资源页同款。 */}
      <div className="infra-notice-strip">
        <SessionExpiredNotice />
        {socketOffline && !sessionExpired && !dismissedBanners.has('offline') ? (
          <Alert
            className="infra-connection-offline-bar infra-slim-alert"
            type="warning"
            showIcon
            closable
            onClose={() => dismissBanner('offline')}
            /* 横幅标题纯 CSS 截断（polish.css nowrap+ellipsis、无原生提示）——主文本包
               span 挂原生 title，被截断后悬停可看全文（R159-P1「纯 CSS 截断点配对
               title」纪律，本文件五条横幅同一口径） */
            title={<span title="实时推送已断开，列表浏览不受影响，正在重连…">实时推送已断开，列表浏览不受影响，正在重连…</span>}
          />
        ) : null}
        {/* 跨页跳转来源条：来自资源定位页「查找连接」时标识来路，可一键返回。 */}
        {fromTarget && !fromBannerDismissed ? (
          <Alert
            className="infra-connection-from-banner infra-slim-alert"
            type="info"
            showIcon
            closable
            onClose={() => setFromBannerDismissed(true)}
            title={<span title={`来自资源：${fromTarget.label}`}>{`来自资源：${fromTarget.label}`}</span>}
            action={(
              <Button size="small" onClick={() => navigate(fromTarget.path)}>
                返回资源
              </Button>
            )}
          />
        ) : null}
        {/* 2.0.25：会话过期根因时抑制衍生错误，横幅唯一；
            2.0.27：单行细条——说明文字收进 Tooltip，动作内联 */}
        {!sessionExpired && listLoadFailed && !dismissedBanners.has('list-error') ? (
          <Alert
            className="connection-list-load-error infra-slim-alert"
            type="error"
            showIcon
            closable
            onClose={() => dismissBanner('list-error')}
            title={(
              <Tooltip title="最新连接数据加载失败，当前统计不能代表实际资源数量。请先重新加载；若来源本身不可达，可直接刷新来源重新生成快照。">
                <span
                  title={`连接数据未加载${listLoadErrorReason ? `（${listLoadErrorReason}）` : ''}——统计不代表实际资源数量（悬停看处置建议）`}
                >
                  连接数据未加载
                  {listLoadErrorReason ? `（${listLoadErrorReason}）` : ''}
                  ——统计不代表实际资源数量（悬停看处置建议）
                </span>
              </Tooltip>
            )}
            action={(
              <Space size={6}>
                <Button
                  size="small"
                  type="primary"
                  loading={loading}
                  disabled={sessionExpired}
                  onClick={onReload}
                >
                  重新加载
                </Button>
                <PermissionButton
                  permission={refreshPermission}
                  size="small"
                  className="infra-refresh-btn"
                  icon={<ReloadOutlined />}
                  loading={jobStarting === 'REFRESH'}
                  disabled={sessionExpired || !socketConnected || longJobActive}
                  onClick={onRefreshSources}
                >
                  刷新来源
                </PermissionButton>
              </Space>
            )}
          />
        ) : null}

        {listLoadedOnce && snapshotBanner.kind !== 'PUBLISHED'
          && !(hideDegradedBanner && snapshotBanner.kind === 'DEGRADED')
          && !dismissedBanners.has('snapshot') ? (
          <Alert
            className="connection-snapshot-banner infra-slim-alert"
            type={snapshotBanner.tone}
            showIcon
            closable
            onClose={() => dismissBanner('snapshot')}
            title={<span title={snapshotBanner.text}>{snapshotBanner.text}</span>}
            action={snapshotBanner.showRefreshEntry ? (
              /* W20 主操作 primary 补位（斥候G 双证审计 TOP5-2）：对齐 links
                 「+新增链接」/mcp「签发密钥」的每页一实心钮纪律。斥候锚点给的
                 201-211 那颗「刷新来源」与已实心的「重新加载」同住一个 Space，
                 再加实心会双钮并排——本横幅的刷新来源是独立动作位，落这里；
                 错误横幅维持「重新加载」单实心不变。 */
              <PermissionButton
                permission={refreshPermission}
                size="small"
                type="primary"
                className="infra-refresh-btn"
                onClick={onRefreshSources}
              >
                刷新来源
              </PermissionButton>
            ) : !canRefreshConnections ? (
              // 无刷新权限时动作区为 null 会让人以为前端坏了——一句话交代归因
              <Typography.Text type="secondary">您没有刷新权限，如需手动刷新请联系管理员授权</Typography.Text>
            ) : null}
          />
        ) : null}

        {listLoadedOnce && snapshotBanner.kind === 'DEGRADED'
          && unavailableConfiguredSources.length && !dismissedBanners.has('source-detail') ? (
          <Alert
            className="connection-source-health-detail infra-slim-alert"
            type="warning"
            showIcon
            closable
            onClose={() => dismissBanner('source-detail')}
            title={(
              <Popover
                trigger="click"
                title="需关注的来源"
                content={(
                  <ul className="connection-source-health-list">
                    {unavailableConfiguredSources.slice(0, 8).map((source) => (
                      <li key={source.sourceKey}>
                        <Typography.Text strong>{source.sourceDisplayName || source.sourceKey}</Typography.Text>
                        <Typography.Text type="secondary">
                          {source.stale ? ' · 含旧数据' : ' · 不可用'}
                          {source.reasonCode
                            ? ` · ${source.reasonText || reasonText(source.reasonCode) || genericReasonText}`
                            : ''}
                        </Typography.Text>
                      </li>
                    ))}
                    {/* 2026-11-19：清单截断的出口——只报还有几个，不做展开（页面属主的域） */}
                    {unavailableConfiguredSources.length > 8 ? (
                      <li><Typography.Text type="secondary">…还有 {(unavailableConfiguredSources.length - 8).toLocaleString()} 个来源未展示</Typography.Text></li>
                    ) : null}
                  </ul>
                )}
              >
                <span title={`需关注的来源 ${unavailableConfiguredSources.length.toLocaleString()} 个——点击查看清单与原因`}>需关注的来源 {unavailableConfiguredSources.length.toLocaleString()} 个——点击查看清单与原因</span>
              </Popover>
            )}
          />
        ) : null}
      </div>

      {/* 2.0.53 第八轮：常驻健康带移出 notice-strip（与验证面板同款教训）——插槽是
          30px 单行纪律，空间不足被 flex 压至 min-height 时多行内容溢出叠压 KPI 行
          （窄视口实测截图）。健康带是常驻信息带非瞬态横幅，走正常文档流。 */}

      {/* 2.0.53：验证面板移出 notice-strip——插槽是 30px 单行纪律，多行高面板
          塞进来与 KPI 行同位叠压（h4 实测整行重叠、按钮被「全部快照」遮死）。
          面板走正常文档流，出现时把表格自然下推。 */}
      {pendingExpanded ? (
        <div className="infra-connection-verify-panel">
          <Progress percent={verifyPercent} size="small" aria-label={`验证进度 ${verifyPercent}%`} />
          <Typography.Text type="secondary">
            可达 {verificationTally.reachable.toLocaleString()}
            {' · '}失败 {verificationTally.failed.toLocaleString()}
            {' · '}待验证 {verificationTally.pending.toLocaleString()}
          </Typography.Text>
          {/* W2 回归动作：禁用原因与批量按钮同模式（Tooltip + span 包装），禁用时可解释。 */}
          <Tooltip title={filterVerifyBlockedReason} trigger={['hover', 'focus']}>
            <span
              className="connection-quick-action-guard"
              tabIndex={filterVerifyBlockedReason ? 0 : -1}
              aria-label={filterVerifyBlockedReason
                ? `只读验证不可用：${filterVerifyBlockedReason}`
                : undefined}
            >
              <Button
                loading={jobStarting === 'VERIFY'}
                disabled={Boolean(filterVerifyBlockedReason)}
                onClick={verifyCurrentFilter}
              >
                验证当前筛选
              </Button>
            </span>
          </Tooltip>
          <Tooltip title={pageVerifyBlockedReason} trigger={['hover', 'focus']}>
            <span
              className="connection-quick-action-guard"
              tabIndex={pageVerifyBlockedReason ? 0 : -1}
              aria-label={pageVerifyBlockedReason
                ? `只读验证不可用：${pageVerifyBlockedReason}`
                : undefined}
            >
              <Button
                loading={jobStarting === 'VERIFY'}
                disabled={Boolean(pageVerifyBlockedReason)}
                onClick={verifyCurrentPage}
              >
                验证当前页
              </Button>
            </span>
          </Tooltip>
          {lastRunFailedCount > 0 ? (
            <Button danger onClick={showVerificationFailures}>
              查看失败 ({lastRunFailedCount.toLocaleString()})
            </Button>
          ) : null}
        </div>
      ) : null}

      {detailedProgressVisible ? (
        <section className="connection-job-progress" aria-label="基础设施任务进度">
          <div className="connection-job-progress-heading">
            <div>
              <Typography.Text strong>
                {progress.action === 'VERIFY' ? '只读验证' : '刷新来源'}
              </Typography.Text>
              <Typography.Text type="secondary">
                {progress.currentSourceDisplayName
                  ? `正在处理 ${progress.currentSourceDisplayName}${currentStageProgress
                    ? ` · ${currentStageProgress.completed}/${currentStageProgress.total}`
                    : ''}`
                  : (progress.message || '任务已进入安全队列')}
              </Typography.Text>
            </div>
            {longJobActive ? (
              <Button
                size="small"
                danger
                icon={<StopOutlined />}
                onClick={cancelLongJob}
              >
                取消任务
              </Button>
            ) : (
              <SemanticTag tone={progress.status === 'COMPLETED' ? 'success' : (progress.status === 'FAILED' ? 'error' : 'warning')}>
                {progress.status === 'COMPLETED'
                  ? '已完成'
                  : (progress.status === 'CANCELLED'
                    ? '已取消'
                    : (progress.status === 'PARTIAL' ? '部分完成' : '失败'))}
              </SemanticTag>
            )}
          </div>
          <Progress
            percent={progress.percent}
            size="small"
            aria-label={`任务进度 ${progress.percent}%`}
            status={progress.status === 'FAILED'
              ? 'exception'
              : (progress.status === 'COMPLETED' ? 'success' : 'active')}
          />
          <div className="connection-job-stages">
            {Object.entries(progressStageLabels)
              .filter(([stage]) => (progress.action === 'VERIFY' ? stage === 'VERIFY' : stage !== 'VERIFY'))
              .map(([stage, label]) => (
                <span
                  className={progress.stages[stage] ? 'is-reached' : ''}
                  key={stage}
                  // R159-C4：阶段签窄列里 ellipsis 截断时悬停可看全文
                  title={label}
                >
                  {label}
                </span>
              ))}
          </div>
          {progress.reasonCode ? (
            <Typography.Text type="secondary">
              {reasonText(progress.reasonCode) || genericReasonText}
            </Typography.Text>
          ) : null}
        </section>
      ) : null}
    </>
  );
}

/** 页头：标题 + 口径说明 + 副题。独立导出，因为它几乎不依赖任何状态。 */
export function ConnectionPageMasthead({
  title,
  subtitle,
  policyTooltip,
  policyLabel = '目录口径',
  policyAriaLabel = '连接中心口径说明',
  chromeCollapsed = false,
  onToggleChrome,
}: {
  title: string;
  subtitle: string;
  policyTooltip: string;
  /** 口径标识的可见文字。默认是连接页的「目录口径」；服务配置页用「配置原文 · 只读」。 */
  policyLabel?: string;
  /** 口径标识的读屏文案。默认连接页口径。 */
  policyAriaLabel?: string;
  /** 概览区（KPI 读数带 + 来源健康条）是否已收起。 */
  chromeCollapsed?: boolean;
  /** 提供时才渲染收起/展开按钮——不给就保持原样（宿主可自行决定是否暴露）。 */
  onToggleChrome?: () => void;
}): ReactNode {
  return (
    <header className="page-masthead">
      <div className="page-masthead-main">
        <div className="page-masthead-title-row">
          {/* 2026-11-19：原来 level={4} → 渲染成 h4，于是整站**没有 h1**，
              读屏按标题导航时第一级就是「四级标题」。字号由 CSS 显式声明
              （`.page-masthead-title` 带 !important），改级别不动视觉。 */}
          <Typography.Title level={1} className="page-masthead-title">{title}</Typography.Title>
          <Tooltip trigger={['hover', 'focus']} title={policyTooltip}>
            <span className="infra-heading-info" tabIndex={0} role="note" aria-label={policyAriaLabel}>
              <InfoCircleOutlined /> {policyLabel}
            </span>
          </Tooltip>
          {onToggleChrome ? (
            /* 2026-11-16：宿主实况反馈「上半部分篇幅过大，却无法收起」——606px 的 iframe 里
               页头 54 + 横幅 30 + 读数带 98 + 分段/筛选 154 ≈ 336px，占掉一半以上视口，
               表格只剩 244px（约 3 行）。这里给一个显式开关：收起后让出约 98px 给表格，
               状态持久化在 localStorage，默认展开（保持原视觉不变）。
               波15 W-B4：收起钮统一裸 antd text Button（Sources/资源页读数带收起钮
               目标形态）——原生 button + 15 行内联视觉退役；箭头图标一并去掉
               （资源页 2026-11-18 判例：带箭头会被读成「翻页」）。 */
            <Button
              type="text"
              size="small"
              className="infra-chrome-toggle"
              data-infra-chrome-toggle
              aria-expanded={!chromeCollapsed}
              title={chromeCollapsed ? '展开概览（读数带 + 来源健康条）' : '收起概览，给表格让出高度'}
              onClick={onToggleChrome}
              style={{ marginLeft: 'auto' }}
            >
              {chromeCollapsed ? '展开概览' : '收起概览'}
            </Button>
          ) : null}
        </div>
        <Typography.Text type="secondary" className="page-masthead-subtitle">
          {subtitle}
        </Typography.Text>
      </div>
    </header>
  );
}
