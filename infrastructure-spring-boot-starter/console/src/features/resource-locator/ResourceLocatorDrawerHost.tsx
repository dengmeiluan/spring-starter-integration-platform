import { ApiOutlined,ArrowLeftOutlined,DatabaseOutlined } from '@ant-design/icons';
import { Alert,Button,Space,Tabs,Tooltip,Typography } from 'antd';
import type { InfrastructureResourceQuery,InfrastructureResourceType } from '../../api/infrastructure';
import { ConsoleDrawer } from '../../components/ConsoleDrawer';
import SemanticTag from '../../components/SemanticTag';
import { StatusDot } from '../../components/StatusDot';
import { PanelSkeleton } from '../../components/console/PanelSkeleton';
import { notify } from '../../components/notice';
import { buildMcpQueryUrl,buildResourceToConnectionUrl } from '../../pages/crossModuleNav';
import { RedisProbeDrawer } from '../connections/RedisProbeDrawer';
import { safeEndpointSummary } from '../connections/connectionColumnRenderers';
import { RefreshSourceDrawer } from './RefreshSourceDrawer';
import { AdoptionAuditDrawer,InstanceTypeMatrixDrawer } from './ResourceDistributionDrawers';
import { SourceReconcileDrawer } from './SourceReconcileDrawer';
import {
envBadgeText,
envToneOf,
normalizeDrawerEnvKey,
} from './kvPresentation';
import { locatorReturnPath,resourceLocationSummary,resourceTypeLabel,resourceTypeTone } from './resourceLocatorView';
import { envBadges,shardBadge,truncateAroundKeyword } from './resourceNameView';
import { envDisplayName,ResourceDetailTabKey } from './resourcePageModel';
import { alertType } from './resourcePagePresentation';
import type { ResourceLocatorPageModel } from './useResourceLocatorPage';

export function ResourceLocatorDrawerHost({ model }: { model: ResourceLocatorPageModel }) {
  const { detail, detailAdjacentHint, navigateDetailAdjacent, sourceEnvironment, selectDrawerEnvironment, openParentDatabase, showAllTablesOfDatabase, goConnections, query, navigate, drawerOpen, closeDetail, detailError, sessionExpired, detailLoading, selectedResourceKey, loadDetail, drawerInstanceOptions, selectedCloudLocation, cloudLiveContext, effectiveDrawerEnv, drawerNavStack, drawerEnvOptions, drawerDrilling, popDrawerNav, selectDrawerInstance, detailTabKey, lastDetailTabKeyRef, setDetailTabKey, detailTabs, closeInlineRedisProbe, probeElapsedMs, probeError, probeKey, probeLoading, probePresentation, probeResult, probeTarget, runInlineRedisProbe, setProbeElapsedMs, setProbeError, setProbeKey, setProbeResult, refreshModalOpen, closeRefreshModal, progress, refreshOutcome, socketConnected, startResourceRefresh, cancelResourceRefresh, refreshStarting, cancellingRefresh, matrixOpen, setMatrixOpen, matrix, matrixLoading, updateFilter, auditOpen, setAuditOpen, adoptionAudit, adoptionAuditLoading, applyKeyword, reconcileDrawerOpen, setReconcileDrawerOpen, sourceReconcileRows } = model;
  return (
<><ConsoleDrawer
        className="infra-resource-drawer"
        storageKey="infra.locator.drawerWidth.v1"
        defaultWidth="min(1080px, 100vw)"
        title={detail ? (() => {
          const resourceLocation = resourceLocationSummary(detail.resource);
          const nameText = truncateAroundKeyword(detail.resource.logicalResourceName, null, 48)
            .map((segment) => segment.text)
            .join('');
          const titleEnvBadges = envBadges(detail.resource.environments ?? []);
          const titleShardBadge = shardBadge(detail.resource.shardPatterns ?? [], detail.resource.physicalResourceCount);
          return (
            <div className="infra-resource-drawer-heading">
              <Tooltip title={detail.resource.logicalResourceName}>
                <Typography.Text strong className="infra-resource-drawer-name">
                  {nameText}
                </Typography.Text>
              </Tooltip>
              {detailAdjacentHint ? (
                <Space size={2} className="infra-resource-drawer-nav">
                  <Button
                    size="small"
                    type="text"
                    disabled={!detailAdjacentHint.hasPrev}
                    onClick={() => navigateDetailAdjacent(-1)}
                    title="上一条资源（同当前列表顺序）"
                    aria-label="上一条资源"
                  >
                    ‹
                  </Button>
                  <Typography.Text type="secondary" style={{ fontSize: 12, fontVariantNumeric: 'tabular-nums' }}>
                    {detailAdjacentHint.position}
                  </Typography.Text>
                  <Button
                    size="small"
                    type="text"
                    disabled={!detailAdjacentHint.hasNext}
                    onClick={() => navigateDetailAdjacent(1)}
                    title="下一条资源（同当前列表顺序）"
                    aria-label="下一条资源"
                  >
                    ›
                  </Button>
                </Space>
              ) : null}
              <span className="infra-resource-drawer-badges">
                <SemanticTag tone={resourceTypeTone(detail.resource.resourceType)}>{resourceTypeLabel(detail.resource.resourceType)}</SemanticTag>
                {titleEnvBadges.map((env) => {
                  const envTone = envToneOf(env);
                  const tagTone = envTone === 'prod' ? 'error' : envTone === 'uat' ? 'warning' : envTone === 'qa' ? 'info' : 'neutral';
                  const isActiveEnv = Boolean(sourceEnvironment && normalizeDrawerEnvKey(sourceEnvironment) === normalizeDrawerEnvKey(env));
                  return (
                    <Tooltip
                      key={env}
                      title={isActiveEnv ? `当前已筛选 ${envBadgeText(env)}（点击恢复全部环境）` : `点击切换到 ${envBadgeText(env)} 环境`}
                    >
                      <SemanticTag
                        tone={tagTone}
                        role="button"
                        tabIndex={0}
                        ariaLabel={`切换到 ${envBadgeText(env)} 环境`}
                        className={`infra-resource-env-tag infra-resource-env-tag--clickable${isActiveEnv ? ' is-active' : ''}`}
                        onClick={() => selectDrawerEnvironment(isActiveEnv ? null : env)}
                        onKeyDown={(event) => {
                          if (event.key === 'Enter' || event.key === ' ') {
                            event.preventDefault();
                            selectDrawerEnvironment(isActiveEnv ? null : env);
                          }
                        }}
                      >
                        {env}
                      </SemanticTag>
                    </Tooltip>
                  );
                })}
                {titleShardBadge ? (
                  <SemanticTag tone={titleShardBadge.tone === 'warning' ? 'warning' : 'neutral'} className={titleShardBadge.tone === 'warning' ? 'infra-tag-warn' : 'infra-tag-neutral'}>
                    {titleShardBadge.label}
                  </SemanticTag>
                ) : null}
                {resourceLocation ? (
                  resourceLocation.label === '所在库' && !/[ /]/.test(resourceLocation.value) ? (
                    <Tooltip title={`${resourceLocation.label} ${resourceLocation.value}（点击查看库详情）`}>
                      <SemanticTag
                        tone="info"
                        className="infra-parent-db-tag infra-parent-db-link"
                        role="button"
                        tabIndex={0}
                        ariaLabel={`${resourceLocation.label} ${resourceLocation.value}，查看库详情`}
                        onClick={() => void openParentDatabase(resourceLocation.value)}
                        onKeyDown={(event) => {
                          if (event.key === 'Enter' || event.key === ' ') {
                            event.preventDefault();
                            void openParentDatabase(resourceLocation.value);
                          }
                        }}
                      >
                        {resourceLocation.label}
                      </SemanticTag>
                    </Tooltip>
                  ) : (
                    <Tooltip title={`${resourceLocation.label} ${resourceLocation.value}`}>
                      <SemanticTag tone="neutral">{resourceLocation.label}</SemanticTag>
                    </Tooltip>
                  )
                ) : null}
                {detail.resource.resourceType === 'TABLE'
                  && (detail.resource.parentPaths || []).length === 1 ? (
                    <Tooltip title={`筛选 ${detail.resource.parentPaths[0]} 下的全部表`}>
                      <SemanticTag
                        tone="info"
                        className="infra-sibling-tables-tag infra-parent-db-link"
                        role="button"
                        tabIndex={0}
                        ariaLabel={`筛选 ${detail.resource.parentPaths[0]} 下的全部表`}
                        onClick={() => showAllTablesOfDatabase(detail.resource.parentPaths[0])}
                        onKeyDown={(event) => {
                          if (event.key === 'Enter' || event.key === ' ') {
                            event.preventDefault();
                            showAllTablesOfDatabase(detail.resource.parentPaths[0]);
                          }
                        }}
                      >
                        同库表
                      </SemanticTag>
                    </Tooltip>
                  ) : null}
              </span>
            </div>
          );
        })() : '资源详情'}
        footer={detail ? (
          <>
            <Button
              type="primary"
              icon={<DatabaseOutlined />}
              title="带当前资源的产品与环境上下文跳转连接中心"
              onClick={() => goConnections(buildResourceToConnectionUrl({
                ...detail.resource,
                from: {
                  path: locatorReturnPath(query),
                  label: `${detail.resource.resourceName} 资源详情`,
                },
              }))}
            >
              查找连接
            </Button>
            <Button
              icon={<ApiOutlined />}
              title="在 MCP 接入页用 infra_resources 工具查询该资源（预填当前资源名）"
              onClick={() => navigate(buildMcpQueryUrl('infra_resources', {
                keyword: detail.resource.logicalResourceName || detail.resource.resourceName || '',
              }))}
            >
              用 MCP 查询
            </Button>
          </>
        ) : undefined}
        open={drawerOpen}
        destroyOnHidden
        onClose={closeDetail}
      >

        {detailError ? (
          <Alert
            showIcon
            type={alertType(detailError.kind)}
            title={detailError.message}
            action={(
              <Button
                size="small"
                disabled={sessionExpired}
                loading={detailLoading}
                onClick={() => {
                  if (selectedResourceKey) {
                    void loadDetail(selectedResourceKey);
                  }
                }}
              >
                重试
              </Button>
            )}
          />
        ) : null}
        {detailLoading ? (
          <PanelSkeleton rows={6} ariaLabel="正在加载资源详情" />
        ) : null}
        {!detailLoading && detail ? (() => {
          const matchedInst = drawerInstanceOptions.find((opt) => (
            selectedCloudLocation
            && (!selectedCloudLocation.environment || normalizeDrawerEnvKey(opt.env) === normalizeDrawerEnvKey(selectedCloudLocation.environment))
            && (!selectedCloudLocation.providerType || opt.providerType === selectedCloudLocation.providerType)
          )) ?? drawerInstanceOptions[0];
          const liveMatchesEnv = Boolean(
            cloudLiveContext
            && (!sourceEnvironment || !cloudLiveContext.environment
              || normalizeDrawerEnvKey(cloudLiveContext.environment) === normalizeDrawerEnvKey(sourceEnvironment)),
          );
          const activeScopeEnv = (liveMatchesEnv ? cloudLiveContext?.environment : undefined)
            || effectiveDrawerEnv
            || matchedInst?.env;
          const activeScopeTone = envToneOf(activeScopeEnv);
          const activeScopeProd = activeScopeTone === 'prod';
          const activeProvider = (liveMatchesEnv ? cloudLiveContext?.providerLabel : undefined) || matchedInst?.providerLabel || '';
          const activeInstName = (liveMatchesEnv ? cloudLiveContext?.instanceName : undefined) || matchedInst?.instanceName || '';
          const activeInstId = (liveMatchesEnv ? cloudLiveContext?.instanceId : undefined) || matchedInst?.instanceId || '';
          const activeInstLabel = [
            activeProvider,
            activeInstName && activeInstId && activeInstName !== activeInstId
              ? `${activeInstName} (${activeInstId})`
              : (activeInstName || activeInstId),
          ].filter(Boolean).join(' · ');
          const showStickyCtx = drawerNavStack.length > 0 || drawerEnvOptions.length > 0 || Boolean(sourceEnvironment);
          return (
          <>
            {showStickyCtx ? (
              <div
                className={`infra-drawer-sticky-ctx is-env-${activeScopeTone}`}
                role="region"
                aria-label="抽屉导航与环境上下文"
              >
                {drawerNavStack.length > 0 ? (
                  <nav className="infra-drawer-breadcrumb" aria-label="抽屉内钻取路径">
                    <Button
                      size="small"
                      type="text"
                      icon={<ArrowLeftOutlined />}
                      loading={drawerDrilling}
                      onClick={() => popDrawerNav()}
                    >
                      返回
                    </Button>
                    <ol className="infra-drawer-crumb-list">
                      {drawerNavStack.map((entry, idx) => (
                        <li key={`${entry.resourceKey}-${idx}`} className="infra-drawer-crumb-item">
                          <button
                            type="button"
                            className="infra-drawer-crumb-btn"
                            title={`${resourceTypeLabel(entry.resourceType as InfrastructureResourceType)}：${entry.resourceName}`}
                            onClick={() => popDrawerNav(idx)}
                          >
                            {entry.resourceName}
                          </button>
                          <span className="infra-drawer-crumb-sep" aria-hidden="true">›</span>
                        </li>
                      ))}
                      <li className="infra-drawer-crumb-item is-current" aria-current="page" title={detail.resource.logicalResourceName || detail.resource.resourceName}>
                        {detail.resource.logicalResourceName || detail.resource.resourceName}
                      </li>
                    </ol>
                  </nav>
                ) : null}
                <div className="infra-drawer-env-ribbon">
                  <div className="infra-drawer-env-controls" role={drawerEnvOptions.length > 1 ? 'tablist' : undefined} aria-label="统一环境上下文切换">
                    <span className="infra-drawer-env-caption">环境：</span>
                    {drawerEnvOptions.length > 1 ? (
                      <>
                        <button
                          type="button"
                          role="tab"
                          aria-selected={!sourceEnvironment}
                          className={`infra-drawer-env-pill${!sourceEnvironment ? ' is-active' : ''}`}
                          onClick={() => selectDrawerEnvironment(null)}
                        >
                          全部 ({detail.locations.length})
                        </button>
                        {drawerEnvOptions.map(({ env, count }) => {
                          const active = Boolean(sourceEnvironment && normalizeDrawerEnvKey(sourceEnvironment) === normalizeDrawerEnvKey(env));
                          const tone = envToneOf(env);
                          const prod = tone === 'prod';
                          const dotTone = prod ? 'err' : tone === 'uat' ? 'warn' : tone === 'qa' ? 'ok' : undefined;
                          return (
                            <button
                              key={env}
                              type="button"
                              role="tab"
                              aria-selected={active}
                              className={`infra-drawer-env-pill is-env-${tone}${active ? ' is-active' : ''}${prod ? ' is-prod' : ''}`}
                              title={prod ? `生产环境（${count} 处位置，严格只读）` : `${envDisplayName(env)} 环境（${count} 处位置）`}
                              onClick={() => selectDrawerEnvironment(env)}
                            >
                              <StatusDot tone={dotTone} spacing={false} />
                              <span>{envBadgeText(env)}</span>
                              <span className="infra-drawer-env-count">{count}</span>
                              {prod ? <span className="infra-drawer-env-shield" aria-label="只读">只读</span> : null}
                            </button>
                          );
                        })}
                      </>
                    ) : drawerEnvOptions.length === 1 ? (() => {
                      const only = drawerEnvOptions[0];
                      const tone = envToneOf(only.env);
                      const prod = tone === 'prod';
                      const dotTone = prod ? 'err' : tone === 'uat' ? 'warn' : tone === 'qa' ? 'ok' : undefined;
                      return (
                        <span className={`infra-drawer-env-pill is-active is-static is-env-${tone}${prod ? ' is-prod' : ''}`}>
                          <StatusDot tone={dotTone} spacing={false} />
                          <span>{envBadgeText(only.env)}</span>
                          {prod ? <span className="infra-drawer-env-shield" aria-label="只读">只读</span> : null}
                        </span>
                      );
                    })() : null}
                  </div>
                  {activeScopeEnv || activeInstLabel ? (
                    <div
                      className={`infra-drawer-active-scope is-env-${activeScopeTone}`}
                      data-testid="drawer-active-scope"
                      title={activeInstLabel ? `当前元信息与实时数据生效实例：${activeInstLabel}` : undefined}
                    >
                      <span className="infra-drawer-scope-caption">当前元信息：</span>
                      {activeScopeEnv ? (
                        <span className={`infra-drawer-scope-badge is-env-${activeScopeTone}`}>
                          {activeScopeProd ? '生产 PROD · 只读' : envBadgeText(activeScopeEnv)}
                        </span>
                      ) : null}
                      {activeInstLabel ? (
                        <span className="infra-drawer-scope-instance">{activeInstLabel}</span>
                      ) : null}
                    </div>
                  ) : null}
                </div>
                {drawerInstanceOptions.length > 1 && sourceEnvironment ? (
                  <div className="infra-drawer-instance-ribbon" role="radiogroup" aria-label="当前环境物理实例切换">
                    <span className="infra-drawer-env-caption">实例：</span>
                    {drawerInstanceOptions.map((inst) => {
                      const isActiveInst = Boolean(
                        selectedCloudLocation
                          ? (selectedCloudLocation.providerType === inst.providerType
                            && (!selectedCloudLocation.environment || normalizeDrawerEnvKey(selectedCloudLocation.environment) === normalizeDrawerEnvKey(inst.env)))
                          : matchedInst?.key === inst.key,
                      );
                      return (
                        <button
                          key={inst.key}
                          type="button"
                          role="radio"
                          aria-checked={isActiveInst}
                          className={`infra-cloud-instance-pill${isActiveInst ? ' is-active' : ''}`}
                          onClick={() => selectDrawerInstance({
                            environment: inst.env || undefined,
                            providerType: inst.providerType || undefined,
                          })}
                        >
                          <span className="infra-cloud-instance-name">{inst.instanceName}</span>
                          <span className="infra-cloud-instance-provider">{inst.providerLabel}</span>
                        </button>
                      );
                    })}
                  </div>
                ) : null}
              </div>
            ) : null}
            <Tabs
              activeKey={detailTabKey}
              onChange={(key) => {
                const next = key as ResourceDetailTabKey;
                lastDetailTabKeyRef.current = next;
                setDetailTabKey(next);
              }}
              items={detailTabs}
            />
          </>
          );
        })() : null}
      </ConsoleDrawer>

      <RedisProbeDrawer
        closeRedisKeyProbe={closeInlineRedisProbe}
        probeElapsedMs={probeElapsedMs}
        probeError={probeError}
        probeKey={probeKey}
        probeLoading={probeLoading}
        probePresentation={probePresentation}
        probeResult={probeResult}
        probeTarget={probeTarget}
        runRedisKeyProbe={runInlineRedisProbe}
        safeEndpointSummary={safeEndpointSummary}
        setProbeElapsedMs={setProbeElapsedMs}
        setProbeError={setProbeError}
        setProbeKey={setProbeKey}
        setProbeResult={setProbeResult}
      />

      <RefreshSourceDrawer
        refreshModalOpen={refreshModalOpen}
        closeRefreshModal={closeRefreshModal}
        progress={progress}
        refreshOutcome={refreshOutcome}
        socketConnected={socketConnected}
        startResourceRefresh={startResourceRefresh}
        cancelResourceRefresh={cancelResourceRefresh}
        refreshStarting={refreshStarting}
        cancellingRefresh={cancellingRefresh}
      />

      {/* 波7 K5：实例×类型矩阵抽屉——点格回写主表筛选（updateFilter 单口，
          与列漏斗/更多筛选同状态源）+ hint 反馈；关抽屉让筛选结果立即可见。
          波10 R187：onPickCell 双维下推（实例名+类型），缺席时 Drawer 内部
          降级 onPickType 单维（旧挂载行为不变），两 prop 均走 updateFilter 单口 */}
      <InstanceTypeMatrixDrawer
        open={matrixOpen}
        onClose={() => setMatrixOpen(false)}
        matrix={matrix}
        loading={matrixLoading}
        onPickCell={(instanceName: string, resourceType: string) => {
          setMatrixOpen(false);
          // 资源查询暂无实例维筛选键（instances 属于连接查询）——用 keyword 检索
          // 实例名近似「该实例上的这类资源」，BM25 会命中 displayName/物理名。
          updateFilter('keyword', instanceName);
          updateFilter('resourceTypes', [resourceType] as InfrastructureResourceQuery['resourceTypes']);
          // 措辞诚实化（终审 P2）：keyword 是实例名的近似检索（BM25 命中 displayName/
          // 物理名），不是实例维精确筛选——上面注释一直这么写，notify 却说「×筛选」。
          notify(`已按实例名近似检索 + 类型筛选：${instanceName} · ${resourceTypeLabel(resourceType)}`);
        }}
        onPickType={(resourceType: string) => {
          setMatrixOpen(false);
          updateFilter('resourceTypes', [resourceType] as InfrastructureResourceQuery['resourceTypes']);
          notify(`已按类型筛选：${resourceTypeLabel(resourceType)}`);
        }}
      />

      {/* 波7 K5：跨源审计抽屉——点跨源组按 displayName 检索（applyKeyword 单口，
          关键词变化必重置页码的既有语义自动生效） */}
      <AdoptionAuditDrawer
        open={auditOpen}
        onClose={() => setAuditOpen(false)}
        audit={adoptionAudit}
        loading={adoptionAuditLoading}
        onPickGroup={(displayName: string) => {
          setAuditOpen(false);
          applyKeyword(displayName);
        }}
      />

      <SourceReconcileDrawer
        open={reconcileDrawerOpen}
        onClose={() => setReconcileDrawerOpen(false)}
        rows={sourceReconcileRows ?? []}
      /></>
  );
}
