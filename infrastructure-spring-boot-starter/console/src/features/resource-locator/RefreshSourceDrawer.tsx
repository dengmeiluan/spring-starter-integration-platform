import { Alert, Button, Drawer, Progress, Tooltip, Typography } from 'antd';
import SemanticTag from '../../components/SemanticTag';
import { DrawerFooter } from '../../components/DrawerFooter';
import { ReloadOutlined, StopOutlined } from '@ant-design/icons';
import { useResizableDrawer } from '../../hooks/useResizableDrawer';
import { INFRA_TERMS } from '../../pages/infraTerms.ts';
import { RESOURCE_SCAN_STAGES, resourceScanStageLabel, scanFailurePresentation, sourceOutcomeStatusText } from './resourceLocatorView.ts';
import { useListExpandedPreference } from './ResourceDistributionDrawers.tsx';
import { DrawerResizeHandle } from '../../components/DrawerResizeHandle';
import { InlineLoading } from '../../components/console/InlineLoading';

/**
 * Plan2-壳瘦身：刷新来源进度抽屉（2.0.36 起自弹窗降级），自 ResourceLocatorPage
 * 拆出的自包含区块。进度状态与 WS 取消处理器由宿主页传入。
 */
export interface RefreshSourceDrawerProps {
  refreshModalOpen: boolean;
  closeRefreshModal: () => void;
  progress: any;
  refreshOutcome: any;
  socketConnected: boolean;
  startResourceRefresh: () => void;
  cancelResourceRefresh: () => void;
  /** 同一动作在工具栏入口已有 loading 反馈——抽屉内重试钮对齐同一来源，防连点重发 */
  refreshStarting?: string;
  /** 取消请求在途：按钮 loading+禁用，防连发多条 CANCEL_JOB/重复 toast */
  cancellingRefresh?: boolean;
}

export function RefreshSourceDrawer(props: RefreshSourceDrawerProps) {
  const {
    refreshModalOpen, closeRefreshModal, progress, refreshOutcome,
    socketConnected, startResourceRefresh, cancelResourceRefresh, refreshStarting,
    cancellingRefresh,
  } = props;
  // 2026-11-20 W3：抽屉宽度拖拽+记忆（连接/资源详情抽屉同款接线；键为 Lead 预登记）
  const { drawerWidth, startDrawerResize, resetDrawerWidth } = useResizableDrawer('infra.locator.refreshDrawer.width.v1');
  // 波14 W-A7 任务4：来源结果清单展开出口——几十个来源逐行时 240px 小窗滚不完，
  // 展开解除高度限制随抽屉整体滚（ResourceDistributionDrawers 三处固定高列表同款
  // 判例：useListExpandedPreference 记忆 + Button type="text" size="small"）。
  const { expanded: outcomesExpanded, toggle: toggleOutcomesExpanded } = useListExpandedPreference('infra.locator.refreshOutcomesExpanded.v1');
  return (
    <>
        {/* 2.0.36 交互产品化：从弹窗改右侧抽屉——点遮罩/ESC 即关，不再遮挡全表。
            2026-11-20 W3：宽度可拖（左缘手柄，双击复位）。 */}
        <Drawer
      rootClassName="infra-console-layer"
          width={drawerWidth ?? 'min(720px, 100vw)'}
          title={INFRA_TERMS.refreshSources}
          open={refreshModalOpen}
          onClose={closeRefreshModal}
          footer={(
            /* 2.0.53：三态统一套 .infra-drawer-footer（右对齐+gap8）；兜底态主操作
               （重试）右置，与全站 footer 语言一致。 */
            <DrawerFooter>
              {progress.status === 'RUNNING' || progress.status === 'STARTING'
                || progress.status === 'QUEUED' ? (
                <Tooltip title={socketConnected ? undefined : '连接已断开，无法发送取消请求'} trigger={['hover', 'focus']}>
                  <span
                    className="infra-refresh-guard"
                    tabIndex={!socketConnected ? 0 : -1}
                    aria-label={!socketConnected ? '取消任务不可用：连接已断开，无法发送取消请求' : undefined}
                  >
                    <Button
                      icon={<StopOutlined />}
                      danger
                      disabled={!socketConnected || cancellingRefresh}
                      loading={cancellingRefresh}
                      onClick={() => void cancelResourceRefresh()}
                    >
                      取消任务
                    </Button>
                  </span>
                </Tooltip>
              ) : progress.status === 'COMPLETED' ? (
                <Button type="primary" onClick={closeRefreshModal}>查看更新后的目录</Button>
              ) : (
                <>
                  <Button onClick={closeRefreshModal}>关闭</Button>
                  <Button
                    type="primary"
                    icon={<ReloadOutlined />}
                    loading={refreshStarting === 'refresh'}
                    onClick={() => void startResourceRefresh()}
                  >
                    {/* 该动作是 59k 目录全量重扫（服务级重动作）——叫「重试」会让用户
                        以为只补失败来源 */}
                    重新扫描全部来源
                  </Button>
                </>
              )}
            </DrawerFooter>
          )}
          destroyOnHidden
        >
          <DrawerResizeHandle onMouseDown={startDrawerResize} onDoubleClick={resetDrawerWidth} />
          {!socketConnected && ['RUNNING', 'STARTING', 'QUEUED'].includes(progress.status) ? (
            <Alert
              type="warning"
              showIcon
              style={{ marginBottom: 12 }}
              title="连接已断开，进度暂停更新"
              description="任务仍在后台执行；连接恢复后进度自动继续，完成结果以目录刷新为准。"
            />
          ) : null}
          {progress.status === 'RUNNING' || progress.status === 'STARTING' ? (
            <div className="infra-refresh-progress">
              <Progress
                percent={progress.totalResources
                  ? Math.round(((progress.processedResources || 0) / progress.totalResources) * 100)
                  : 0}
                size="small"
                status="active"
                aria-label={`扫描进度 ${progress.totalResources ? Math.round(((progress.processedResources || 0) / progress.totalResources) * 100) : 0}%`}
              />
              <Typography.Text type="secondary">
                {resourceScanStageLabel(progress.currentStage)} · 已处理 {progress.processedResources || 0}
                {progress.totalResources !== null ? ` / ${progress.totalResources.toLocaleString()} 张表` : ' 张表'}
              </Typography.Text>
              <div className="infra-refresh-stages">
                {RESOURCE_SCAN_STAGES.map((stage: any) => (
                  <SemanticTag
                    key={stage.key}
                    tone={progress.currentStage === stage.key ? 'info' : 'neutral'}
                  >
                    {/* 2.0.53：只出中文 label（旧版直出机器 key，与全站「枚举不出裸码」
                        纪律相悖）；恒真 active 变量一并删除，激活态单条件判定 */}
                    {stage.label}
                  </SemanticTag>
                ))}
              </div>
              {progress.currentSourceDisplayName ? (
                <Typography.Text type="secondary">
                  当前来源：{progress.currentSourceDisplayName}
                </Typography.Text>
              ) : null}
            </div>
          ) : progress.status === 'QUEUED' ? (
            <InlineLoading className="infra-refresh-progress" text="任务已受理，正在发现来源…" />
          ) : (
            <div className="infra-refresh-progress">
              {refreshOutcome ? (
                <>
                  <div>
                    <SemanticTag
                      tone={refreshOutcome.tone === 'success'
                        ? 'success'
                        : refreshOutcome.tone === 'error' ? 'error' : 'warning'}
                    >
                      {refreshOutcome.title}
                    </SemanticTag>
                    {progress.reasonCode
                      && scanFailurePresentation(progress.reasonCode)?.label ? (
                      <SemanticTag tone="warning">{scanFailurePresentation(progress.reasonCode)?.label}</SemanticTag>
                    ) : null}
                  </div>
                  <Typography.Text type="secondary">
                    {refreshOutcome.description}
                  </Typography.Text>
                </>
              ) : null}
              <Typography.Text type="secondary">
                成功 {progress.successCount.toLocaleString()} · 失败 {progress.failedCount.toLocaleString()} ·
                耗时 {Math.round(progress.elapsedMs / 1000)}s
              </Typography.Text>
              {Object.values(progress.sourceOutcomes).length ? (
                <>
                  {/* 标题在滚动容器外（收起态固定可见）；展开钮与 ResourceDistribution
                      Drawers 判例同形态（text/small/aria-expanded/title）。 */}
                  <div className="infra-detail-section-heading">
                    <Typography.Text strong>来源结果</Typography.Text>
                    <Button
                      type="text"
                      size="small"
                      aria-expanded={outcomesExpanded}
                      title={outcomesExpanded ? '收起来源结果清单，恢复 240px 内滚' : '展开全部来源结果：高度不设限，列表随抽屉整体滚动'}
                      onClick={toggleOutcomesExpanded}
                    >
                      {outcomesExpanded ? '收起' : '展开全部'}
                    </Button>
                  </div>
                  <div
                    className="infra-refresh-outcomes"
                    style={{ maxHeight: outcomesExpanded ? 'none' : undefined }}
                  >
                    {Object.values(progress.sourceOutcomes).map((sourceOutcome: any) => (
                      <div key={sourceOutcome.sourceKey}>
                        <span>{sourceOutcome.sourceDisplayName || sourceOutcome.sourceKey}</span>
                        <span> · {sourceOutcomeStatusText(sourceOutcome.status)}</span>
                        {sourceOutcome.reasonCode ? (
                          <span> · {scanFailurePresentation(sourceOutcome.reasonCode)?.label}</span>
                        ) : null}
                      </div>
                    ))}
                  </div>
                </>
              ) : null}
            </div>
          )}
        </Drawer>
    </>
  );
}
