import { Alert, Button, Collapse, ConfigProvider, Drawer, Popconfirm, Space, Steps, Tooltip, Typography } from 'antd';
import { useResizableDrawer } from '../../hooks/useResizableDrawer';
import { EMPTY_VALUE } from '../../utils/emptyValue.ts';
import { formatDateTime } from '../../utils/datetime.ts';
import React, { useCallback, useEffect, useRef, useState } from 'react';
import { PanelSkeleton } from '../../components/console/PanelSkeleton';
import { LoadFailureAlert } from '../../components/LoadFailureAlert';
import { DrawerFooter } from '../../components/DrawerFooter';
import { DownloadOutlined, FileTextOutlined, ReloadOutlined, SafetyCertificateOutlined, SearchOutlined } from '@ant-design/icons';
import PermissionButton from '../../components/PermissionButton'; /* eslint-disable @typescript-eslint/no-explicit-any */
import { INFRA_TERMS } from '../../pages/infraTerms';
import { connectionAccessLabel, connectionConnectivityLabel, isProductionEnvironment, isRedisFamily, permissionProofBadge } from './connectionCapabilities';
import { connectionPrimaryName, connectionProductLabel, connectionResourceCountLabel } from './connectionsView';
import { connectionConfigProfileUrl, CONNECTION_TO_CONFIG_FROM } from './connectionColumnRenderers';
// 2026-11-22 波14 W-F10（同源反查两节）：crossModuleNav 纯模块的出口/序列化件——
// buildResourceLocatorUrl 未导出，这里按它的形态（serializeResourceQueryForNav +
// from JSON + postMessage 双轨）同构拼装（goResourceLocatorFromConfigCenter 同款先例）。
import {
  buildConfigCenterUrl,
  postCrossModuleNavToHost,
  RESOURCE_LOCATOR_PATH,
  serializeResourceQueryForNav,
} from '../../pages/crossModuleNav';
import { isRequestCancelled } from '../../api/apiError';
import {
  fetchConnectionRelatedConfigs,
  fetchConnectionRelatedResources,
  type InfrastructureConnectionRelatedConfig,
  type InfrastructureConnectionRelatedResource,
  type InfrastructureConnectionRelatedResourcesPage,
} from '../../api/infrastructure';
// useNavigate 非 React hook（shell/reactRouterShim 的纯工厂，0 参调用返回导航闭包）；
// 别名去 use* 前缀避开 hooks lint。
import { useNavigate as navigateConsoleRoute } from '../../shell/reactRouterShim';
import { exportStepsProgress, nowPossibleActions } from './connectionDrawerView';

const navigateInConsole = navigateConsoleRoute();
import SemanticTag from '../../components/SemanticTag'; import { accessTone, connectivityTone, productFamilyTone } from './connectionPagePresentation';
import { DrawerResizeHandle } from '../../components/DrawerResizeHandle';
import { ConsoleTableSurface } from '../../components/table/ConsoleTable';
import { SectionHint } from '../../components/SectionHint';

/**
 * Plan2-E1 壳瘦身：连接详情抽屉（两态呈现 + 四折叠区），自 ConnectionsPage 拆出。
 * 状态、处理器与派生内容经显式 props 传入；多数 props 类型待收紧（any 过渡标注）。
 */
export interface DetailDrawerProps {
  REFRESH_PERMISSION: any;
  closeDetails: any;
  copySafeCoordinates: any;
  copySafeDetailValue: any;
  drawerDecision: any;
  drawerOpen: any;
  drawerPrimaryAction: any;
  drawerStatusText: any;
  drawerStatusTooltip: any;
  drawerStatusTone: any;
  drawerTabs: any;
  drawerVerificationTarget: any;
  drawerVerifyBlockedReason: any;
  exportFamily: any;
  exportOne: any;
  jobStarting: any;
  longJobActive: any;
  messageApi: any;
  openConnectionInResourceLocator: any;
  openRedisKeyProbe: any;
  preflight: any;
  safeEndpointSummary: any;
  selected: any;
  selectionCount: any;
  snapshotExpired: any;
  socketConnected: any;
  startLongJob: any;
  verifyOne: any;
}

/** 折叠头摘要用的时间格式（zh-CN 日期+时分秒）。2026-12-02 收编：与页面同一份
 *  formatDateTime，此前这里自持一份 Intl.DateTimeFormat。 */
const drawerFoldTime = (value: string) => formatDateTime(value);

export function DetailDrawer(props: DetailDrawerProps) {
  const {
    REFRESH_PERMISSION,
    closeDetails,
    copySafeCoordinates,
    copySafeDetailValue,
    drawerDecision,
    drawerOpen,
    drawerPrimaryAction,
    drawerStatusText,
    drawerStatusTooltip,
    drawerStatusTone,
    drawerTabs,
    drawerVerificationTarget,
    drawerVerifyBlockedReason,
    exportFamily,
    exportOne,
    jobStarting,
    longJobActive,
    messageApi,
    openConnectionInResourceLocator,
    openRedisKeyProbe,
    preflight,
    safeEndpointSummary,
    selected,
    selectionCount,
    snapshotExpired,
    socketConnected,
    startLongJob,
    verifyOne,
  } = props;
  // 记忆性审计#2：折叠区展开态跨抽屉开合保留（组件不随 destroyOnHidden 卸载）
  const [drawerFoldKeys, setDrawerFoldKeys] = useState<string[]>([]);
  // 波15 W-B4：同源反查两节的折叠头摘要计数——由 ConnectionRelatedSection 懒加载后
  // 上报（antd Collapse 懒渲染：未展开过显示 '-'，不为摘要预取，「展开才拉」纪律不破）。
  // 换连接整节重挂时子组件先上报 null 复位（key=connectionId）。
  const [relatedCounts, setRelatedCounts] = useState<{ resources: number | null; configs: number | null }>({ resources: null, configs: null });
  const reportRelatedCount = useCallback((kind: 'resources' | 'configs', count: number | null) => {
    setRelatedCounts((current) => (current[kind] === count ? current : { ...current, [kind]: count }));
  }, []);
  // 记忆性 #12（2026-09-06）：抽屉宽度拖拽+记忆（undefined=回默认，43 轮起 1080）
  const { drawerWidth, startDrawerResize, resetDrawerWidth } = useResizableDrawer('infra.connections.drawerWidth.v1');
  return (
        <Drawer
      rootClassName="infra-console-layer"
          className="infrastructure-drawer"
          width={drawerWidth ?? 'min(1080px, 100vw)'}
          title={selected ? (
            <div className="connection-drawer-title">
              {/* 审计#5：长连接名单行截断后全名无处可看——Tooltip 兜底（资源侧抽屉同位已做） */}
              <Typography.Text strong ellipsis={{ tooltip: true }}>
                {connectionPrimaryName(selected)}
              </Typography.Text>
              <Space size={4} wrap>
                {/* 2026-11-19 刀1：产品标签从固定 neutral 改分类档——与表格产品列同一
                    productFamilyTone 口径，同产品在表格与抽屉恒同色（跨视图身份一致） */}
                <SemanticTag tone={productFamilyTone(selected.productType)}>{connectionProductLabel(selected.productType)}</SemanticTag>
                <SemanticTag tone={accessTone(selected.accessMode)}>
                  {connectionAccessLabel(selected.accessMode)}
                </SemanticTag>
                {(() => {
                  const proof = permissionProofBadge(
                    selected.permissionProofStatus,
                    selected.verificationReusableUntil,
                    new Date().toISOString(),
                  );
                  if (proof.tone === 'default' && (proof.label === '未验证' || proof.label === '无法验证')) {
                    return null;
                  }
                  return (
                    <SemanticTag tone={proof.tone === 'default' ? 'neutral' : proof.tone as 'success' | 'warning' | 'error' | 'info'} title={proof.tooltip}>{proof.label}</SemanticTag>
                  );
                })()}
                <SemanticTag tone={connectivityTone(selected.connectivityStatus)}>
                  {connectionConnectivityLabel(selected.connectivityStatus)}
                </SemanticTag>
                {(() => {
                  if (!isProductionEnvironment(selected.environment)) return null;
                  return (
                    <SemanticTag tone="error" title="生产环境：只读观测，禁止任何写入操作">
                      生产·禁止写入
                    </SemanticTag>
                  );
                })()}
              </Space>
            </div>
          ) : null}
          open={drawerOpen}
          destroyOnHidden
          onClose={closeDetails}
          footer={selected ? (
            <DrawerFooter className="infra-connection-drawer-nextstep">
              <Tooltip title={drawerVerifyBlockedReason} trigger={['hover', 'focus']}>
                <span
                  className="connection-quick-action-guard"
                  tabIndex={drawerVerifyBlockedReason ? 0 : -1}
                  aria-label={drawerVerifyBlockedReason
                    ? `只读验证不可用：${drawerVerifyBlockedReason}`
                    : undefined}
                >
                  <Button
                    icon={<SafetyCertificateOutlined />}
                    loading={jobStarting === 'VERIFY'}
                    disabled={Boolean(drawerVerifyBlockedReason)}
                    onClick={() => verifyOne(selected)}
                  >
                    {INFRA_TERMS.verifyReadonly}
                  </Button>
                </span>
              </Tooltip>
              <Button
                icon={<SearchOutlined />}
                onClick={() => openConnectionInResourceLocator(selected)}
              >
                {connectionResourceCountLabel(selected.resourceCount) ?? '查看资源'}
              </Button>
              {/* W3 连接→配置文件：坐标齐全才渲染（缺 namespaceId/group/dataId 不给假出口），
                  与行菜单「查看配置文件」同一助手/同一 URL 形态。2026-11-22 波14 W-A5：
                  from 补齐——行菜单版早已带 CONNECTION_TO_CONFIG_FROM，同页两入口一有一无，
                  统一带 from（常量复用，配置页返回条两入口同闭）。 */}
              {connectionConfigProfileUrl(selected, CONNECTION_TO_CONFIG_FROM) ? (
                <Button
                  icon={<FileTextOutlined />}
                  title="在服务配置中打开该连接的配置原文"
                  onClick={() => {
                    const target = connectionConfigProfileUrl(selected, CONNECTION_TO_CONFIG_FROM);
                    if (target) {
                      navigateInConsole(target);
                    }
                  }}
                >
                  查看配置文件
                </Button>
              ) : null}
              {selectionCount > 0 ? (
                <Popconfirm
                  title="替换导出范围"
                  description={`当前已选 ${selectionCount} 条连接，导出此项会清空已有选择并仅保留当前连接。确定替换？`}
                  onConfirm={() => exportOne(selected)}
                  okText="替换"
                  cancelText="取消"
                >
                  <Button type="primary" icon={<DownloadOutlined />}>导出此项</Button>
                </Popconfirm>
              ) : (
                <Button
                  // 审计落选备注对齐：资源/导出/手动复制抽屉 footer 均有 primary，
                  // 本抽屉四动作曾全 default 无主次——导出此项（详情→产出）即主动作
                  type="primary"
                  icon={<DownloadOutlined />}
                  onClick={() => exportOne(selected)}
                >
                  导出此项
                </Button>
              )}
              {isRedisFamily(selected.productType) && !isProductionEnvironment(selected.environment) ? (
                <PermissionButton
                  permission="infra:connection:config"
                  onClick={() => openRedisKeyProbe(selected)}
                >
                  Key 探活
                </PermissionButton>
              ) : null}
            </DrawerFooter>
          ) : null}
        >
        <DrawerResizeHandle onMouseDown={startDrawerResize} onDoubleClick={resetDrawerWidth} />

          {/* 2.0.53：抽屉 body small 域——footer prop 在 children 之外，不受联动。 */}
          <ConfigProvider componentSize="small">
          {selected ? (
            <div className="infrastructure-drawer-content">
              {snapshotExpired ? (
                <Alert
                  className="connection-drawer-snapshot-alert"
                  type="warning"
                  showIcon
                  title="连接快照已过期"
                  description="安全元数据仍可查看；显示或复制凭据、只读验证和导出需要先刷新来源。"
                  action={(
                    <Tooltip
                      title={!socketConnected
                        ? '实时连接已断开，无法发起刷新；恢复后可重试'
                        : longJobActive ? '已有任务在执行，请等待完成' : undefined}
                      trigger={['hover', 'focus']}
                    >
                      {/* 禁用钮不派发鼠标事件，Tooltip+span 包裹才能触达（同验证钮范式） */}
                      <span
                        tabIndex={!socketConnected || longJobActive ? 0 : -1}
                        aria-label={!socketConnected || longJobActive
                          ? '刷新来源不可用：实时连接已断开或任务执行中'
                          : undefined}
                      >
                        <PermissionButton
                          permission={REFRESH_PERMISSION}
                          className="infra-refresh-btn"
                          icon={<ReloadOutlined />}
                          loading={jobStarting === 'REFRESH'}
                          disabled={!socketConnected || longJobActive}
                          onClick={() => void startLongJob('REFRESH')}
                        >
                          刷新来源
                        </PermissionButton>
                      </span>
                    </Tooltip>
                  )}
                />
              ) : null}
              <div className="infra-connection-drawer-status">
                <Tooltip title={drawerStatusTooltip}
                  trigger={['hover', 'focus']}>
                  <Typography.Text type={drawerStatusTone}>{drawerStatusText}</Typography.Text>
                </Tooltip>
                {drawerVerificationTarget ? (
                  <Tooltip title={drawerVerifyBlockedReason} trigger={['hover', 'focus']}>
                    <span
                      className="connection-quick-action-guard"
                      tabIndex={drawerVerifyBlockedReason ? 0 : -1}
                      aria-label={drawerVerifyBlockedReason
                        ? `只读验证不可用：${drawerVerifyBlockedReason}`
                        : undefined}
                    >
                      <Button
                        loading={jobStarting === 'VERIFY'}
                        disabled={Boolean(drawerVerifyBlockedReason)}
                        onClick={() => verifyOne(selected)}
                      >
                        {INFRA_TERMS.verifyReadonly}
                      </Button>
                    </span>
                  </Tooltip>
                ) : null}
              </div>
              {/* Plan2-D1：畅通态顶部=连接串预览+复制动作；受阻态=三步进度+「现在就能做的」。
                  字段收进四个默认折叠区（全部默认收起）。 */}
              {drawerPrimaryAction}
              {selected && drawerDecision.state === 'blocked' ? (
                <section className="connection-drawer-blocked" aria-label="拿取进度与现在就能做的">
                  <Steps
                    size="small"
                    items={exportStepsProgress({
                      frameChosen: Boolean(exportFamily),
                      preflightDone: Boolean(preflight),
                      productionConfirmed: Boolean(preflight && !preflight.productionConfirmationRequired),
                    }).map((step) => ({
                      title: step.label,
                      status: step.done ? 'finish' as const : step.current ? 'process' as const : 'wait' as const,
                    }))}
                  />
                  {nowPossibleActions(selected).length ? (
                  <div className="connection-drawer-now-possible">
                    <Typography.Text type="secondary">现在就能做的</Typography.Text>
                    {nowPossibleActions(selected).map((action: any) => (
                      <Button
                        key={action.key}
                        onClick={() => {
                          if (action.key === 'copy-endpoint') {
                            void copySafeDetailValue(safeEndpointSummary(selected.endpointSummary), '安全端点');
                          } else if (action.key === 'copy-coordinates') {
                            void copySafeCoordinates([selected]);
                          } else {
                            messageApi.info('账号摘要在下方「客户端属性」折叠区内');
                          }
                        }}
                      >
                        {action.label}
                      </Button>
                    ))}
                  </div>
                  ) : null}
                </section>
              ) : null}
              {(() => {
                const byKey = new Map(drawerTabs.map((tab: any) => [tab.key, tab.children]));
                // 2.0.53 折叠头摘要：折叠区全收起时不该是四条光秃秃的横条——头部即给出
                // 该区最关键的一行值（坐标/最近验证/资源数），用户不必逐个展开扫值。
                const lastVerified = selected?.lastVerifiedAt
                  ? `最近验证 ${drawerFoldTime(selected.lastVerifiedAt)}`
                  // 从未验证时给状态词而非占位符「—」——占位符读起来像"有个值被截断了"
                  : '尚未验证';
                const foldHint = (text: string | null | undefined) => (text ? (
                  // R159-C1：折叠头摘要被 CSS（max-width 380 + ellipsis）截断时，
                  // 原生 title 是看全坐标/摘要的最低成本出口
                  <span className="connection-drawer-fold-hint" title={text}>{text}</span>
                ) : null);
                const folds = [
                  // 2.0.53 补：safeEndpointSummary 是函数——此前漏调用把函数本体当 child
                  // 传给 foldHint，摘要恒为空且每次开抽屉 console 报 React child 错误
                  { key: 'coords', label: (<span className="connection-drawer-fold-head">连接坐标{foldHint(safeEndpointSummary(selected.endpointSummary))}</span>), children: byKey.get('nacos') },
                  { key: 'client', label: (<span className="connection-drawer-fold-head">客户端属性</span>), children: (<>{byKey.get('client')}{byKey.get('framework')}</>) },
                  { key: 'history', label: (<span className="connection-drawer-fold-head">验证历史{foldHint(lastVerified)}</span>), children: byKey.get('diagnostics') },
                  { key: 'resources', label: (<span className="connection-drawer-fold-head">关联资源{foldHint(connectionResourceCountLabel(selected?.resourceCount))}</span>), children: (
                    <div className="infrastructure-tab-content">
                      <Typography.Text type="secondary">归属资源与物理位置在资源中心：</Typography.Text>
                      <Button
                        icon={<SearchOutlined />}
                        onClick={() => selected && openConnectionInResourceLocator(selected)}
                      >
                        查看资源
                      </Button>
                    </div>
                  ) },
                  // 2026-11-22 波14 W-F10（S6 P0-1/P0-2）：同源反查两节——「这条连接的
                  // 坐标在资源目录/快照里还连着谁」。key=connectionId：换连接整节重挂，
                  // 拉取态/行集不串台；antd Collapse 懒渲染保证「展开才拉，开抽屉不预取」。
                  // 波15 W-B4：两个新 fold 补 foldHint（照上方四 fold 的摘要范式）——
                  // 同源资源=「N 处」/同源配置=「N 份」（量词随行语义），未展开过为 '-'
                  //（懒加载没跑，'-' 是诚实占位不是 0；KPI F1 同判例）。
                  { key: 'related-resources', label: (<span className="connection-drawer-fold-head">同源资源{foldHint(relatedCounts.resources == null ? EMPTY_VALUE : `${relatedCounts.resources.toLocaleString()} 处`)}</span>), children: (
                    <ConnectionRelatedSection key={selected.connectionId} kind="resources" connectionId={selected.connectionId} onCount={reportRelatedCount}
                      onOpenAll={selected ? () => openConnectionInResourceLocator(selected) : undefined} />
                  ) },
                  { key: 'related-configs', label: (<span className="connection-drawer-fold-head">同源配置{foldHint(relatedCounts.configs == null ? EMPTY_VALUE : `${relatedCounts.configs.toLocaleString()} 份`)}</span>), children: (
                    <ConnectionRelatedSection key={selected.connectionId} kind="configs" connectionId={selected.connectionId} onCount={reportRelatedCount} />
                  ) },
                ];
                // 记忆性审计#2：折叠区受控+跨开关保留（destroyOnHidden 卸载的是 body，
                // 本 state 挂在组件顶层不受影响）——「客户端属性」等高频折叠区每次重开
                // 都要重新展开的记忆负担消除
                return <Collapse
                  className="connection-drawer-folds"
                  activeKey={drawerFoldKeys}
                  onChange={(keys) => setDrawerFoldKeys(Array.isArray(keys) ? keys as string[] : [keys as string])}
                  items={folds as any}
                />;
              })()}
            </div>
          ) : null}
          </ConfigProvider>
        </Drawer>
  );
}

/*
 * ══ 2026-11-22 波14 W-F10：同源反查节（P0-1 资源 / P0-2 配置共用件）══════════
 *
 * <h3>三态诚实（照 ConfigReferencingResourcesPanel 范式）</h3>
 * <ul>
 *   <li>loading → Skeleton；</li>
 *   <li>null → 「反查不可得」（无资源域权限/服务端 fail-closed 降级）——绝不渲染成
 *       空列表（「看不了」被读成「没有」是误判源）；</li>
 *   <li>failed（网络/5xx/400 连接不在快照）→ 错误态 + 重试；</li>
 *   <li>空集 → 「同源坐标下确实没有」（真没有，与 null 分开呈现）。</li>
 * </ul>
 *
 * <h3>懒加载与防串台</h3> antd Collapse 懒渲染——折叠区首次展开本节才挂载，挂载即拉
 * （开抽屉不预取）；DetailDrawer 侧以 key=connectionId 挂载，换连接整节重挂不串台。
 *
 * <h3>行可点（深链出口）</h3>
 * 资源行 → 资源中心 q=展示名近似检索（资源页无 resourceKey 深链参数，
 * parseLocatorQuery 只认 q/env/product/type/source——buildResourceLocatorUrl 形态
 * 同构拼装 + from=连接中心 + postMessage 双轨）；配置行 → buildConfigCenterUrl
 * cc-ns/cc-group/cc-kw=dataId + from=连接中心（CONNECTION_TO_CONFIG_FROM 单源常量）。
 */
function ConnectionRelatedSection({ kind, connectionId, onCount, onOpenAll }: {
  kind: 'resources' | 'configs';
  connectionId: string;
  /** 波15 W-B4：加载成功后向折叠头上报计数（null=复位）；父层只存数字不发请求。 */
  onCount?: (kind: 'resources' | 'configs', count: number | null) => void;
  /** 截断时的「查看全部」出口（资源中心按连接上下文检索）——只传 kind=resources。 */
  onOpenAll?: () => void;
}): React.JSX.Element {
  const [resources, setResources] = useState<InfrastructureConnectionRelatedResourcesPage | null>(null);
  const [configs, setConfigs] = useState<InfrastructureConnectionRelatedConfig[] | null>(null);
  const [loading, setLoading] = useState(true);
  const [unavailable, setUnavailable] = useState(false);
  const [failed, setFailed] = useState(false);

  /** 2026-11-27：关抽屉即中止（与资源详情同纪律——取消不是失败，不上失败态）。 */
  const abortRef = useRef<AbortController | null>(null);
  const load = useCallback(async () => {
    abortRef.current?.abort();
    const controller = new AbortController();
    abortRef.current = controller;
    setLoading(true);
    setFailed(false);
    setUnavailable(false);
    let result: InfrastructureConnectionRelatedResourcesPage | InfrastructureConnectionRelatedConfig[] | null;
    try {
      result = kind === 'resources'
        ? await fetchConnectionRelatedResources(connectionId, { signal: controller.signal })
        : await fetchConnectionRelatedConfigs(connectionId, { signal: controller.signal });
    } catch (error) {
      // 网络/5xx/400（连接不在当前快照——轮转后旧 id 失效）都按 failed 态 + 重试；
      // null 降级在 200 体内，走下面分支。取消（关抽屉/换页）不落失败。
      if (isRequestCancelled(error)) {
        return;
      }
      setFailed(true);
      return;
    } finally {
      setLoading(false);
    }
    if (result === null) {
      setUnavailable(true);
      return;
    }
    if (kind === 'resources') {
      const page = result as InfrastructureConnectionRelatedResourcesPage;
      setResources(page);
      // 折叠头计数用聚合总数（不是本页行数）——截断后仍显示「N 处」真值
      onCount?.(kind, page.total);
    } else {
      const list = result as InfrastructureConnectionRelatedConfig[];
      setConfigs(list);
      onCount?.(kind, list.length);
    }
  }, [kind, connectionId, onCount]);

  useEffect(() => {
    void load();
    return () => abortRef.current?.abort();
  }, [load]);

  // 换连接整节重挂（key=connectionId）：先复位父层折叠头计数，加载完成再报真数
  useEffect(() => {
    onCount?.(kind, null);
  }, [kind, onCount]);

  /** 资源中心 q 近似深链（buildResourceLocatorUrl 形态：q 裸参 + from JSON + 双轨）。 */
  const goResourceLocator = useCallback((row: InfrastructureConnectionRelatedResource) => {
    const anchor = (row.displayName || row.logicalResourceName || row.resourceKey || '').trim();
    const params = new URLSearchParams(serializeResourceQueryForNav(anchor ? { keyword: anchor } : {}));
    params.set('from', JSON.stringify(CONNECTION_TO_CONFIG_FROM));
    const url = `${RESOURCE_LOCATOR_PATH}?${params.toString()}`;
    postCrossModuleNavToHost(url);
    navigateInConsole(url);
  }, []);

  /** 配置中心深链（buildConfigCenterUrl 唯一构造器：cc-* 三键 + from + 双轨）。 */
  const goConfigCenter = useCallback((row: InfrastructureConnectionRelatedConfig) => {
    const url = buildConfigCenterUrl({
      namespaceId: row.namespaceId,
      group: row.group,
      keyword: row.dataId,
      from: CONNECTION_TO_CONFIG_FROM,
    });
    postCrossModuleNavToHost(url);
    navigateInConsole(url);
  }, []);

  if (loading) {
    return <PanelSkeleton rows={4} />;
  }
  if (unavailable) {
    return (
      <Alert
        type="info"
        showIcon
        title={kind === 'resources' ? '同源资源反查不可得' : '同源配置反查不可得'}
        description="服务端无法完成这次反查（无资源域权限，或查询被服务端降级）——这不是「没有」，连接详情其余部分不受影响。"
      />
    );
  }
  if (failed) {
    return (
      <LoadFailureAlert
        title={kind === 'resources' ? '同源资源未加载' : '同源配置未加载'}
        description="请求失败，或该连接已不在当前快照（快照轮转后旧 id 失效——刷新来源后重试）。这不代表没有同源记录。"
        onRetry={() => void load()}
      />
    );
  }
  /*
   * 2026-12-02 收编引擎：同源资源 / 同源配置两处此前各是自绘 flex 行 + 固定列宽 grid
   * 标签簇（第二套表格形态）。现统一 ConsoleTableSurface：列宽可拖拽/记忆，200 行上限
   * 下仍可用表内查找（Ctrl+F）定位；行首资源名/配置名仍是可点链接。
   */
  const anchorStyle: React.CSSProperties = {
    border: 0,
    background: 'transparent',
    padding: 0,
    cursor: 'pointer',
    textAlign: 'left',
    minWidth: 0,
    overflowWrap: 'break-word',
    color: 'inherit',
    font: 'inherit',
    textDecoration: 'underline',
    textDecorationColor: 'var(--qh-border-secondary)',
    textUnderlineOffset: 2,
  };
  if (kind === 'resources') {
    const page = resources;
    const rows = page?.rows ?? [];
    if (!rows.length) {
      return (
        <Alert
          type="info"
          showIcon
          title="同源坐标下没有资源行"
          description="资源目录的活跃位置行中没有以该连接 Data ID 为坐标的记录（同源坐标 join）。非连接类配置命不中属预期。"
        />
      );
    }
    const total = page ? page.total : rows.length;
    return (
      <div aria-label="同源资源列表">
        {/* 2026-12-01 用户实报「点关联资源加载太多非常卡顿」：接口按 limit=200 截断，
            这里如实给聚合总数并说明只显示前 N 条，其余走资源中心（不再全量渲染）。 */}
        <SectionHint>
          同源坐标反查（source_key=dataId join 目录活跃行），非内容级引用分析——共 {total.toLocaleString()} 条
          {page?.truncated ? `，此处只显示前 ${rows.length} 条（避免一次性渲染卡顿）` : ''}。行可点，跳资源中心按名称检索。
        </SectionHint>
        {page?.truncated ? (
          <div style={{ padding: '0 8px 6px' }}>
            <Button size="small" onClick={onOpenAll}>在资源中心查看全部</Button>
          </div>
        ) : null}
        <ConsoleTableSurface<InfrastructureConnectionRelatedResource>
          tableId="conn|related-resources"
          density="compact"
          rowKey={(row) => row.resourceKey}
          storageKey="infra.connections.relatedResourcesColWidths.v1"
          widthKeyOf={(key) => `conn|related-resources|${key}`}
          defaultWidthOf={(key) => (key === 'name' ? 220 : key === 'product' ? 110 : key === 'envs' ? 130 : 100)}
          fitToContainer
          findTextOf={(row) => `${row.displayName || row.logicalResourceName || row.resourceKey} ${row.productType} ${row.environments.join(' ')} ${row.locationCount}`}
          data={rows}
          columns={[
            {
              key: 'name',
              title: '资源',
              width: 220,
              render: (_value: unknown, row) => (
                <button
                  type="button"
                  onClick={() => goResourceLocator(row)}
                  title={`在资源中心检索 ${row.displayName || row.logicalResourceName || row.resourceKey}（resourceKey ${row.resourceKey}）`}
                  style={anchorStyle}
                >
                  {row.displayName || row.logicalResourceName || row.resourceKey}
                </button>
              ),
            },
            {
              key: 'product',
              title: '产品',
              width: 110,
              render: (_value: unknown, row) => <SemanticTag tone="neutral" title={`productType ${row.productType}`}>{row.productType}</SemanticTag>,
            },
            {
              key: 'envs',
              title: '环境',
              width: 130,
              render: (_value: unknown, row) => (row.environments.length ? (
                <SemanticTag tone="info" title={`environments ${row.environments.join(' / ')}`}>{row.environments.join(' / ')}</SemanticTag>
              ) : null),
            },
            {
              key: 'locations',
              title: '位置数',
              width: 100,
              align: 'right',
              render: (_value: unknown, row) => (
                <Typography.Text type="secondary" style={{ fontSize: 12, whiteSpace: 'nowrap', fontVariantNumeric: 'tabular-nums' }} title="同 resourceKey 的活跃目录行数">
                  {row.locationCount} 处位置
                </Typography.Text>
              ),
            },
          ]}
        />
      </div>
    );
  }
  const rows = configs ?? [];
  if (!rows.length) {
    return (
      <Alert
        type="info"
        showIcon
        title="没有同源配置坐标"
        description="快照里没有该连接的定义配置文件行（dataId 为空的非配置发现连接属预期）。"
      />
    );
  }
  return (
    <div aria-label="同源配置列表">
      <SectionHint>
        同源坐标反查——只回答「这条连接由哪份配置文件定义」，非内容级引用分析；共 {rows.length} 条。行可点，跳服务配置定位该文件。
      </SectionHint>
      <ConsoleTableSurface<InfrastructureConnectionRelatedConfig>
        tableId="conn|related-configs"
        density="compact"
        rowKey={(row) => `${row.namespaceId}|${row.group}|${row.dataId}|${row.environment ?? ''}`}
        storageKey="infra.connections.relatedConfigsColWidths.v1"
        widthKeyOf={(key) => `conn|related-configs|${key}`}
        defaultWidthOf={(key) => (key === 'dataId' ? 220 : key === 'ns' ? 130 : key === 'group' ? 160 : key === 'env' ? 100 : 100)}
        fitToContainer
        findTextOf={(row) => `${row.dataId} ${row.namespaceName || row.namespaceId} ${row.group} ${row.environment ?? ''} ${row.configFormat ?? ''}`}
        data={rows}
        columns={[
          {
            key: 'dataId',
            title: 'Data ID',
            width: 220,
            render: (_value: unknown, row) => (
              <button
                type="button"
                onClick={() => goConfigCenter(row)}
                title={`在服务配置中打开 ${row.dataId}（${row.namespaceId} / ${row.group}）`}
                style={anchorStyle}
              >
                {row.dataId}
              </button>
            ),
          },
          {
            key: 'ns',
            title: '命名空间',
            width: 130,
            render: (_value: unknown, row) => <SemanticTag tone="neutral" title={`namespaceId ${row.namespaceId}`}>{row.namespaceName || row.namespaceId}</SemanticTag>,
          },
          {
            key: 'group',
            title: '分组',
            width: 160,
            render: (_value: unknown, row) => <SemanticTag tone="neutral" title={`group ${row.group}`}>{row.group}</SemanticTag>,
          },
          {
            key: 'env',
            title: '环境',
            width: 100,
            render: (_value: unknown, row) => (row.environment
              ? <SemanticTag tone="info" title={`environment ${row.environment}`}>{row.environment}</SemanticTag>
              : null),
          },
          {
            key: 'format',
            title: '格式',
            width: 100,
            render: (_value: unknown, row) => (row.configFormat
              ? <SemanticTag tone="neutral" title={`configFormat ${row.configFormat}`}>{row.configFormat}</SemanticTag>
              : null),
          },
        ]}
      />
    </div>
  );
}
