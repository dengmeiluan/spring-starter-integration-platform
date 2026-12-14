import {
InfoCircleOutlined,
ReloadOutlined,
SafetyCertificateOutlined
} from '@ant-design/icons';
import {
Alert,
Button,
Input,
InputNumber,
Modal,
Select,
Tooltip,
Typography
} from 'antd';
import React from 'react';
import { QuickCommandPalette } from '../components/CommandPalette';
import { CodeBlock } from '../components/console/CodeBlock';
import { PanelSkeleton } from '../components/console/PanelSkeleton';
import ConsoleSessionGate from '../components/ConsoleSessionGate';
import { CopyButton } from '../components/CopyButton';
import { EmptyState } from '../components/EmptyState';
import { FoldSection } from '../components/FoldSection';
import { PageMasthead } from '../components/PageMasthead';
import { PermissionStateResult } from '../components/PermissionStateResult';
import SessionExpiredNotice from '../components/SessionExpiredNotice';
import { CREDENTIAL_SCOPES,WORKBENCHES } from './mcp/mcpAccessModel';
import { CLIENT_COUNT } from './mcp/mcpClients';
import { PRODUCTION_WRITE_LABEL } from './mcp/mcpAccessModel';
import { McpCallAuditWorkbench } from './mcp/McpCallAuditWorkbench';
import { McpClientsTab } from './mcp/McpClientsTab';
import { McpKeyIssueDrawer } from './mcp/McpKeyIssueDrawer';
import { McpKeysWorkbench } from './mcp/McpKeysWorkbench';
import { McpLiveProbeDrawer } from './mcp/McpLiveProbeDrawer';
import { McpOverviewTab } from './mcp/McpOverviewTab';
import { McpToolsSecurityTab } from './mcp/McpToolsSecurityTab';
import { useMcpWorkbench } from './mcp/useMcpWorkbench';
export default function McpAccessPage({ active = true }: { active?: boolean } = {}) {
  const model = useMcpWorkbench(active);
  const { overviewLoading, overview, overviewDenied, overviewDisabled, overviewFailed, loadOverview, activeTab, toggleSignal, signalCollapsed, canIssue, setActiveTab, openIssueForm, endpointUrl, doctorRunning, runDoctor, signalNodes, onTabKeyDown, tabRefs, tools, keys, callsLoaded, calls, actionCount, writeActionCount, stageRef, secretModal, setSecretModal, secretRef, selectSecretText, copySecret, setOnboardingSecret, downloadEnv, secretConfigOpen, setSecretConfigOpen, liveProbeKey, setLiveProbeKey, issueDrawerOpen, editingId, templateFrom, draft, submitting, draftMissing, setIssueDrawerOpen, submitDraft, setDraft, activeCap, quickActions, token, permissionsLoaded, sessionExpired, canView, permissionsFailed } = model;
  if (!token) {
    return (
      <div className="mcp-tools-page page-panel">
        <ConsoleSessionGate />
      </div>
    );
  }

  if (!permissionsLoaded && !sessionExpired) {
    return (
      <div className="mcp-tools-page page-panel">
        <PanelSkeleton rows={8} ariaLabel="正在加载 MCP 接入" />
      </div>
    );
  }

  if (!canView) {
    return (
      <div className="mcp-tools-page page-panel">
        {permissionsFailed || sessionExpired ? (
          <PermissionStateResult sessionExpired={sessionExpired} />
        ) : (
          <EmptyState
            description="无 MCP 接入查看权限"
            hint="MCP 接入属于接入配置面，需要 infra:mcp:overview 权限；签发/撤销另有独立权限串"
          />
        )}
      </div>
    );
  }
  const stage = (() => {
    if (overviewLoading && !overview) {
      return <PanelSkeleton rows={8} />;
    }
    if (overviewDenied) {
      return (
        <EmptyState
          description="无 MCP 配置查看权限"
          hint="MCP 接入属于接入配置面，需要 infra:mcp:overview 权限。授权后刷新本页即可，无需重新部署。"
        />
      );
    }
    if (overviewDisabled) {
      return (
        <EmptyState
          description="MCP 功能未启用"
          hint="宿主未开启 MCP（接口 404）：需置 infrastructure.mcp.enabled=true 后重启。与权限无关，授权与重试都不会生效。"
        />
      );
    }
    if (overviewFailed && !overview) {
      return (
        <EmptyState
          description="MCP 配置读取失败"
          hint={overviewFailed}
        >
          <Button icon={<ReloadOutlined />} onClick={() => void loadOverview()}>重试</Button>
        </EmptyState>
      );
    }
    if (activeTab === 'tools') {
      return <McpToolsSecurityTab model={model} />;
    }
    if (activeTab === 'clients') {
      return <McpClientsTab model={model} />;
    }
    if (activeTab === 'keys') {
      return <McpKeysWorkbench model={model} />;
    }
    if (activeTab === 'audit') {
      return <McpCallAuditWorkbench model={model} />;
    }
    return <McpOverviewTab model={model} />;
  })();

  const current = WORKBENCHES.find((item) => item.key === activeTab) ?? WORKBENCHES[0];
  const compactWorkbenchTabs = typeof window !== 'undefined' && window.innerWidth <= 900;

  return (
    <div className="mcp-tools-page page-panel">
      <PageMasthead
        title="MCP 接入"
        subtitle="签发的范围，就是端点实际执行的范围"
        titleExtras={(
          <>
            <span className="infra-heading-info" tabIndex={0} role="note">
              {overview?.enabled ? '端点在线' : '端点未启用'}
            </span>
            <Button
              type="text"
              size="small"
              className="infra-chrome-toggle"
              onClick={toggleSignal}
              aria-expanded={!signalCollapsed}
              title={signalCollapsed ? '展开概览（接入信号链）' : '收起概览，给工作台让出高度'}
            >
              {signalCollapsed ? '展开概览' : '收起概览'}
            </Button>
          </>
        )}
        aside={(
          <>
            {canIssue ? (
              <Button type="primary" size="small" icon={<SafetyCertificateOutlined />} onClick={() => { setActiveTab('keys'); openIssueForm(); }}>
                签发密钥
              </Button>
            ) : null}
            {/*
              2026-11-19 视觉审计（1440 实拍）：右上四件（签发密钥 / 客户端接入 / HTTP 端点框 /
              协议自检）视觉权重几乎相同，权重不分 → 第一眼分不出主操作，主操作被平权淹没。
              收敛为「1 主 + 次」：签发密钥独占 primary；下面两个次级动作降 type="text"
              （轻量化，悬停仍有反馈）；端点复制框不动——它是信息件不是动作。
              降档不影响可达性：客户端接入只是切到本页 03 工作台，协议自检在本页跑体检。
            */}
            <Button type="text" size="small" onClick={() => setActiveTab('clients')}>客户端接入</Button>
            <span className="mcp-endpoint-chip" title={endpointUrl}>
              <span className="mcp-endpoint-method">HTTP</span>
              <code>{endpointUrl}</code>
              <CopyButton
                size="small"
                value={endpointUrl}
                label={`复制完整端点：${endpointUrl}`}
                subject="端点"
              />
            </span>
            <Button type="text" size="small" loading={doctorRunning} onClick={() => void runDoctor()}>协议自检</Button>
          </>
        )}
      />

      <div className="infra-notice-strip">
        <SessionExpiredNotice />
      </div>

      {/*
        信号链：全页唯一的「图」。五个节点各自跳到负责它的工作台。
        2026-12-07 紧凑收口：开合开关移至 PageMasthead（对齐连接/资源/接入规则/流水线），
        收起态彻底渲染 null（0px 零空带）。
      */}
      {signalCollapsed ? null : (
        <div className="mcp-signal-row">
          <nav className="mcp-signal-chain" aria-label="接入信号链">
            {signalNodes.map((node, index) => (
              <button
                key={node.key}
                type="button"
                className={`mcp-signal${activeTab === node.tab ? ' is-active' : ''}`}
                onClick={() => setActiveTab(node.tab)}
              >
                {/* 箭头收进卡内右上角（W-B2 裁决）：不做链的独立子项、末节点不画；
                    aria-hidden 保持——装饰不进无障碍树。 */}
                {index < signalNodes.length - 1 ? <span className="mcp-signal-arrow" aria-hidden="true">→</span> : null}
                <span className="mcp-eyebrow">{node.label}</span>
                {/* R56（2026-11-19 用户实报「名字看不全」）：main/sub 都被 CSS 省略号截断
                    （窄档 sub 甚至整行隐藏），悬停必须能看到全文——数据已在手，补 title 即可。 */}
                <span className="mcp-signal-main" title={node.main}>{node.main}</span>
                <span className="mcp-signal-sub" title={node.sub}>{node.sub}</span>
              </button>
            ))}
          </nav>
        </div>
      )}

      {/*
        2026-12-08 彻底重构工作台布局：拆除原左侧垂直 `.mcp-rail` 与收起态 150px 空白「展开工作台 ›」死列，
        改为「一级主左侧菜单 + 二级顶部单行扁平水平导航栏（.mcp-workbench-bar）」标准信息架构，
        让工作台与审计表格完整获得 100% 全宽视口。
      */}
      <div className="mcp-workbench">
        <div className="mcp-workbench-bar">
          <div className="mcp-workbench-tabs" role="tablist" aria-label="MCP 工作台" onKeyDown={onTabKeyDown} tabIndex={-1}>
            {WORKBENCHES.map((item, index) => {
              const badge = item.key === 'overview' ? (overview?.enabled ? '在线' : '未启用')
                : item.key === 'tools' ? `${tools.length} 组`
                  : item.key === 'clients' ? `${CLIENT_COUNT} 家`
                    : item.key === 'keys' ? `${keys.length} 把`
                      : callsLoaded ? `${calls.length} 条` : '读取中';
              return (
              <button
                key={item.key}
                ref={(node) => { tabRefs.current[index] = node; }}
                type="button"
                role="tab"
                id={`mcp-tab-${item.key}`}
                aria-selected={activeTab === item.key}
                aria-controls={`mcp-panel-${item.key}`}
                tabIndex={activeTab === item.key ? 0 : -1}
                className={`mcp-workbench-tab${activeTab === item.key ? ' is-active' : ''}`}
                aria-label={`${compactWorkbenchTabs ? item.railLabel : item.label} ${badge}`}
                title={item.label}
                onClick={() => setActiveTab(item.key)}
              >
                <span id={`mcp-tab-label-${item.key}`} className="mcp-workbench-tab-label">{item.label}</span>
                <span id={`mcp-tab-short-${item.key}`} className="mcp-workbench-tab-label-short">{item.railLabel}</span>
                <span id={`mcp-tab-badge-${item.key}`} className={`mcp-workbench-tab-badge${item.key === 'overview' && overview?.enabled ? ' is-on' : ''}`}>
                  {badge}
                </span>
              </button>
              );
            })}
          </div>
          <div className="mcp-workbench-meta">
            <span>{tools.length} 组 · {actionCount} 动作</span>
            <span>{writeActionCount} 个写动作恒 {PRODUCTION_WRITE_LABEL}</span>
          </div>
        </div>

        <section
          className="mcp-stage"
          role="tabpanel"
          id={`mcp-panel-${activeTab}`}
          aria-labelledby={`mcp-tab-${activeTab}`}
          // 可程序化聚焦：下钻换台后把焦点交给面板，否则焦点停在已消失的按钮上
          tabIndex={-1}
          ref={stageRef}
        >
          <div className="mcp-stage-head">
            <Typography.Title level={2} className="mcp-stage-title">{current.title}</Typography.Title>
            <Tooltip trigger={['hover', 'focus']} title={current.desc}>
              <span className="mcp-stage-desc" tabIndex={0} role="note" aria-label={current.desc}>
                <InfoCircleOutlined style={{ marginRight: 4, color: 'var(--qh-text-tertiary)' }} />
                {current.desc}
              </span>
            </Tooltip>
          </div>
          {/* key=activeTab：换台必须**重建**舞台子树。不 key 时 React 按位置复用
              顶层 div（实测 kid0 mcp-kpi-row→mcp-split、kid1 mcp-split→mcp-surface-split），
              被复用的节点换了坐标，浏览器按 layout-shift 记账（CLS 0.142）——用户看到的
              虽是一次瞬换，但这就是「点页签页面抖一下」的来源，且复用会把上一台的
              滚动/焦点残留带进新台。keyed Fragment 让每次换台都是全新节点。 */}
          <React.Fragment key={activeTab}>{stage}</React.Fragment>
        </section>
      </div>

      {/*
        一次性明文弹窗（§A.3 三条铁律）：
        ① maskClosable={false}——点遮罩不能关；
        ② keyboard={false}——Esc 不能关；
        ③ closable={false}——没有右上角 ×。
        理由：明文只在这里出现一次，误关就是一次「永远拿不回来」的损失（只能轮换，
        而轮换要改一圈客户端）。三个 props 缺一条，这条铁律就只是文案。
      */}
      <Modal
        open={Boolean(secretModal)}
        title={null}
        footer={null}
        // 2026-11-20 窄宿主（iframe 嵌入门户）溢出：写死 660px 在窄视口里横向溢出且
        // 弹窗不可拖宽——min(660px, 100vw) 让宽视口维持 660、窄视口收进屏内。
        width="min(660px, 100vw)"
        maskClosable={false}
        keyboard={false}
        closable={false}
        destroyOnHidden
        onCancel={() => setSecretModal(null)}
      >
        {secretModal ? (
          <div className="mcp-secret-modal">
            <div className="mcp-card-head">
              <span className="mcp-eyebrow">一次性密钥 · {secretModal.key.role}</span>
              <span className="mcp-card-title">{secretModal.rotated ? '密钥已轮换' : '密钥已生成'}</span>
            </div>
            <p className="mcp-secret-lead">
              {secretModal.key.name} · 完整 key 只显示这一次
            </p>
            <Alert
              type="warning"
              showIcon
              className="mcp-inline-alert"
              title={secretModal.rotated
                ? '旧明文已立即失效：所有用到旧 key 的客户端都要换成下面这一串，否则它们会开始 401。'
                : '关闭本窗口后不会再显示完整明文。之后可以用「复制 key」取回（走密文回显），但请现在存进密码管理器。'}
            />
            <code
              ref={(node) => { secretRef.current = node; }}
              className="mcp-secret-plain"
              tabIndex={0}
              onClick={selectSecretText}
              onFocus={selectSecretText}
              onKeyDown={(e) => {
                if (e.key === 'Enter' || e.key === ' ') {
                  e.preventDefault();
                  selectSecretText();
                }
              }}
            >
              {secretModal.secret}
            </code>
            <div className="mcp-actions-row">
              <CopyButton
                type="primary"
                size="small"
                label="复制完整 key"
                text="复制 key"
                onCopy={() => void copySecret(secretModal.secret)}
              />
              <Button size="small" onClick={() => { setOnboardingSecret(secretModal.secret); setSecretModal(null); setActiveTab('clients'); }}>
                去客户端接入
              </Button>
              <Button size="small" onClick={() => downloadEnv(secretModal.key, secretModal.secret)}>下载 .env</Button>
              <Button size="small" onClick={selectSecretText}>全选 key</Button>
            </div>
            <p className="mcp-note mcp-note-tight">
              HTTP 形态放进 <code>Authorization: Bearer</code>；stdio 桥放进 <code>INFRA_MCP_TOKEN</code>。
              前缀 <code>{secretModal.key.prefix}</code> 只用于日志检索，不能当凭据用。
            </p>
            <FoldSection
              className="mcp-details"
              summaryClassName="mcp-details-summary"
              bodyClassName="mcp-details-body"
              open={secretConfigOpen}
              onToggle={setSecretConfigOpen}
              summary={(<span className="infra-fold-text">{secretConfigOpen ? '收起可直接粘贴的客户端配置' : '查看可直接粘贴的客户端配置'}</span>)}
            >
                <span className="mcp-field-label">HTTP（Cursor / VS Code / TRAE 等）</span>
                <CodeBlock lang="json" text={JSON.stringify({
                  mcpServers: {
                    infrastructure: {
                      type: 'http',
                      url: endpointUrl,
                      headers: { Authorization: `Bearer ${secretModal.secret}` },
                    },
                  },
                }, null, 2)} />
                <span className="mcp-field-label">stdio 桥（只支持 stdio 的客户端）</span>
                <CodeBlock lang="json" text={JSON.stringify({
                  mcpServers: {
                    infrastructure: {
                      command: 'node',
                      args: ['mcp/infra-mcp-stdio.mjs'],
                      env: {
                        INFRA_MCP_URL: endpointUrl,
                        INFRA_MCP_TOKEN: secretModal.secret,
                      },
                    },
                  },
                }, null, 2)} />
              
            </FoldSection>
            <div className="mcp-actions-row mcp-actions-end">
              <Button type="primary" onClick={() => { setSecretModal(null); setSecretConfigOpen(false); }}>
                我已保存，关闭
              </Button>
            </div>
          </div>
        ) : null}
      </Modal>

      {/* Task 11：浏览器一键在线只读试调抽屉（零明文下发） + 两段式签发抽屉 */}
      <McpLiveProbeDrawer
        open={Boolean(liveProbeKey)}
        targetKey={liveProbeKey}
        onClose={() => setLiveProbeKey(null)}
      />
      <McpKeyIssueDrawer
        open={issueDrawerOpen}
        editingId={editingId}
        templateFrom={templateFrom}
        draftName={draft.name}
        draftAllowWrite={draft.allowWrite}
        selectedTools={draft.allowedTools}
        selectedPermissions={draft.permissions}
        submitting={submitting}
        draftMissing={draftMissing}
        onClose={() => setIssueDrawerOpen(false)}
        onSubmit={async () => {
          if (await submitDraft()) {
            setIssueDrawerOpen(false);
          }
        }}
        onToggleAllowWrite={(checked) => setDraft({ ...draft, allowWrite: checked })}
        onApplyRecommendedPermissions={(permissions, enableWriteGate) => setDraft({
          ...draft,
          permissions,
          allowWrite: enableWriteGate,
        })}
        basicBody={(
          <div className="mcp-form-grid">
            <label className="mcp-field">
              <span className="mcp-field-label">名称（≤80）</span>
              <Input
                size="small"
                maxLength={80}
                value={draft.name}
                placeholder={templateFrom ? `可填 ${templateFrom}-copy` : '请输入名称（必填）'}
                onChange={(event) => setDraft({ ...draft, name: event.target.value })}
              />
            </label>
            <label className="mcp-field">
              <span className="mcp-field-label">凭据口径</span>
              <Select
                size="small"
                aria-label="抽屉密钥凭据口径"
                value={draft.credentialScope}
                onChange={(value) => setDraft({ ...draft, credentialScope: value })}
                options={CREDENTIAL_SCOPES.map((scope) => ({ value: scope.value, label: scope.label }))}
              />
            </label>
          </div>
        )}
        advancedBody={(
          <div className="mcp-form-grid">
            <label className="mcp-field">
              <span className="mcp-field-label">每分钟请求</span>
              <InputNumber
                size="small"
                min={1}
                max={activeCap?.requestsPerMinute}
                value={draft.requestsPerMinute}
                onChange={(value) => setDraft({ ...draft, requestsPerMinute: Number(value ?? 60) })}
              />
            </label>
            <label className="mcp-field">
              <span className="mcp-field-label">每日配额</span>
              <InputNumber
                size="small"
                min={1}
                max={activeCap?.dailyQuota}
                value={draft.dailyQuota}
                onChange={(value) => setDraft({ ...draft, dailyQuota: Number(value ?? 5000) })}
              />
            </label>
            <label className="mcp-field">
              <span className="mcp-field-label">每月配额</span>
              <InputNumber
                size="small"
                min={1}
                max={activeCap?.monthlyQuota}
                value={draft.monthlyQuota}
                onChange={(value) => setDraft({ ...draft, monthlyQuota: Number(value ?? 100000) })}
              />
            </label>
            <label className="mcp-field">
              <span className="mcp-field-label">有效期（天，0=不过期）</span>
              <InputNumber
                size="small"
                min={0}
                max={activeCap?.maxExpiresInDays ?? 3650}
                value={draft.expiresInDays}
                onChange={(value) => setDraft({ ...draft, expiresInDays: Number(value ?? 0) })}
              />
            </label>
          </div>
        )}
        advancedSummary={`高级配置（配额 ${draft.requestsPerMinute}/min · 有效期 ${draft.expiresInDays || '永不'} 天 · 字段收窄 ${draft.fieldAllowlist.length} 项）`}
      />

      {/* CMP R15（2026-11-19）：⌘K 快速动作面板（五台切换/签发/刷新留档 + 附赠六页导航）。 */}
      <QuickCommandPalette actions={quickActions} />
    </div>
  );
}
