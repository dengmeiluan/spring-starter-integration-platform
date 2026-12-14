import {
Button,
Segmented
} from 'antd';
import {
type McpCallRow
} from '../../api/mcp';
import { CopyButton } from '../../components/CopyButton';
import { EmptyState } from '../../components/EmptyState';
import { KeyValueList } from '../../components/KeyValueList';
import SemanticTag from '../../components/SemanticTag';
import { ConsoleTable } from '../../components/table/ConsoleTable';
import {
scopeNarrowingSummary
} from '../../features/mcp/scopePolicyView';
import { AUDIT_ACTION_LABEL,CREDENTIAL_SCOPES,KEY_EXPIRY_WARN_MS,PRODUCTION_WRITE_LABEL,asPercent,credentialScopeFlag,formatEpoch,splitAllowedToolEntry } from './mcpAccessModel';
import { McpKeysTab } from './McpKeysTab';
import type { McpWorkbenchModel } from './useMcpWorkbench';

export function McpKeyInspector({ model }: { model: McpWorkbenchModel }) {
  const { activeKey, copyKeySecret, client, setLiveProbeKey, setActiveTab, setSelectedKeyId, setAuditViewMode, canIssue, runRotate, canRevoke, runRevoke, inspectorTab, setInspectorTab, tools, openIssueFormFromTemplate, jumpToAudit, callsLoading, calls } = model;
  const inspector = (
    <aside className="mcp-card mcp-inspector" aria-label="密钥检查器">
      <div className="mcp-card-head">
        <span className="mcp-eyebrow">密钥检查器</span>
        <span className="mcp-card-title">{activeKey?.name || '未选择密钥'}</span>
        {activeKey ? <span className="mcp-card-note">{activeKey.owner} · {activeKey.role} · {activeKey.prefix}</span> : null}
      </div>
      {activeKey ? (
        <>
          <div className="mcp-actions-row">
            <CopyButton
              type="default"
              size="small"
              label={`复制「${activeKey.name}」的完整 key`}
              text="复制 key"
              onCopy={() => void copyKeySecret(activeKey)}
            />
            <McpKeysTab
              activeKey={activeKey}
              selectedClientName={client.name}
              onLiveProbe={(target) => setLiveProbeKey(target)}
              onGoToClientSetup={() => setActiveTab('clients')}
            />
            <Button size="small" onClick={() => setActiveTab('clients')}>接入配置</Button>
            <Button size="small" onClick={() => { setSelectedKeyId(activeKey.id); setActiveTab('audit'); setAuditViewMode('mcp'); }}>审计</Button>
            {canIssue ? <Button size="small" onClick={() => runRotate(activeKey)}>轮换</Button> : null}
            {canRevoke ? <Button size="small" danger onClick={() => runRevoke(activeKey)}>撤销</Button> : null}
          </div>
          <Segmented<'summary' | 'scope' | 'calls' | 'log'>
            size="small"
            aria-label="检查器视图"
            value={inspectorTab}
            onChange={(next) => setInspectorTab(next)}
            options={[
              { value: 'summary', label: '概览' },
              { value: 'scope', label: '范围' },
              { value: 'calls', label: '调用' },
              { value: 'log', label: '记录' },
            ]}
          />

          {inspectorTab === 'summary' ? (() => {
            const todayPercent = asPercent(activeKey.todayCount ?? 0, activeKey.dailyQuota);
            const monthPercent = asPercent(activeKey.monthCount ?? 0, activeKey.monthlyQuota);
            const expiringSoon = activeKey.expiresAt !== null && activeKey.expiresAt - Date.now() <= KEY_EXPIRY_WARN_MS;
            const narrowingLines = scopeNarrowingSummary(
              activeKey.fieldAllowlist,
              activeKey.namespaces,
              (activeKey.scopeOverrides ?? []).length,
              activeKey.environments,
            );
            return (
              <div className="mcp-inspector-body">
                <KeyValueList
                  columns={2}
                  density="compact"
                  bordered
                  ariaLabel="密钥概览"
                  items={[
                    { key: 'requestCount', label: '累计调用', value: activeKey.requestCount, mono: true },
                    { key: 'toolKinds', label: '工具种类', value: Object.keys(activeKey.toolCounts ?? {}).length, mono: true },
                    { key: 'permissions', label: '权限串', value: activeKey.permissions.length, mono: true },
                    { key: 'allowedTools', label: '工具白名单', value: activeKey.allowedTools.length || tools.length, mono: true },
                    {
                      key: 'todayQuota',
                      label: '今日用量',
                      value: (
                        <span className={todayPercent >= 80 ? 'is-warn' : undefined}>
                          {`${activeKey.todayCount ?? 0}/${activeKey.dailyQuota || '∞'} · ${todayPercent}%`}
                        </span>
                      ),
                      mono: true,
                      hint: activeKey.dailyQuota
                        ? `剩 ${Math.max(0, activeKey.dailyQuota - (activeKey.todayCount ?? 0))} 次 · 配额在 UTC 零点重置`
                        : '配额在 UTC 零点重置',
                    },
                    {
                      key: 'monthQuota',
                      label: '本月用量',
                      value: (
                        <span className={monthPercent >= 80 ? 'is-warn' : undefined}>
                          {`${activeKey.monthCount ?? 0}/${activeKey.monthlyQuota || '∞'} · ${monthPercent}%`}
                        </span>
                      ),
                      mono: true,
                      hint: activeKey.monthlyQuota ? `剩 ${Math.max(0, activeKey.monthlyQuota - (activeKey.monthCount ?? 0))} 次` : undefined,
                    },
                    { key: 'rpm', label: '速率限制', value: `${activeKey.requestsPerMinute}/min`, mono: true },
                    {
                      key: 'prefix',
                      label: '前缀',
                      value: activeKey.prefix || '—',
                      mono: true,
                      copyText: activeKey.prefix || null,
                      copyLabel: '复制前缀',
                    },
                    { key: 'createdAt', label: '创建', value: formatEpoch(activeKey.createdAt), mono: true },
                    {
                      key: 'expiresAt',
                      label: '到期',
                      value: (
                        <span className={expiringSoon ? 'is-warn' : undefined}>
                          {activeKey.expiresAt ? formatEpoch(activeKey.expiresAt) : '长期'}
                        </span>
                      ),
                      mono: true,
                    },
                    { key: 'lastTool', label: '最近工具', value: activeKey.lastTool || '—', mono: true },
                    {
                      key: 'errorCount',
                      label: '错误',
                      value: <span className={activeKey.errorCount > 0 ? 'is-warn' : undefined}>{activeKey.errorCount}</span>,
                      mono: true,
                    },
                    {
                      key: 'credentialScope',
                      label: '凭据口径',
                      span: 'full',
                      value: (
                        <span title={CREDENTIAL_SCOPES.find((scope) => scope.value === activeKey.credentialScope)?.note ?? CREDENTIAL_SCOPES[0].note}>
                          {CREDENTIAL_SCOPES.find((scope) => scope.value === activeKey.credentialScope)?.label ?? CREDENTIAL_SCOPES[0].label}
                        </span>
                      ),
                    },
                    {
                      key: 'narrowing',
                      label: '细粒度收窄',
                      span: 'full',
                      hidden: narrowingLines.length === 0,
                      value: (
                        <div className="mcp-lifecycle">
                          {narrowingLines.map((line) => <span key={line}>{line}</span>)}
                        </div>
                      ),
                    },
                  ]}
                />
                {canIssue ? (
                  <Button size="small" onClick={() => openIssueFormFromTemplate(activeKey)}>以此为模板签发</Button>
                ) : null}
              </div>
            );
          })() : null}

          {inspectorTab === 'scope' ? (
  <div className="mcp-inspector-body">
    {/* 两排 chip 必须各自有标题：没有标题时读者只看到一堆名字，
        分不清哪排是工具、哪排是权限串，也不知道「空」代表什么（§11 第 10 条）。 */}
    <div className="mcp-scope-group">
      <div className="mcp-scope-head">
        <span className="mcp-scope-title">
          工具白名单（{(activeKey.allowedTools.length ? activeKey.allowedTools : tools.map((tool) => tool.name)).length}）
        </span>
        <span className="mcp-scope-hint">
          {activeKey.allowedTools.length ? '该 key 只能调用这些工具' : '未单独限制——沿用全部 action 型工具'}
        </span>
        <CopyButton
          type="link"
          size="small"
          label="复制全部工具白名单"
          subject="工具白名单"
          text="复制白名单"
          value={(activeKey.allowedTools.length ? activeKey.allowedTools : tools.map((tool) => tool.name)).join('\n')}
        />
      </div>
      <div className="mcp-scope-list">
        {(activeKey.allowedTools.length ? activeKey.allowedTools : tools.map((tool) => tool.name)).map((name) => {
          const { tool: toolName, action } = splitAllowedToolEntry(name);
          const tool = tools.find((item) => item.name === toolName);
          const writeCount = tool ? tool.actionPolicy.filter((p) => p.write).length : 0;
          return (
            <SemanticTag
              tone="neutral"
              className="mcp-cell-mono"
              key={name}
              title={tool
                ? (action
                  ? `${name}：action 级条目——仅放行 ${action}（其余动作按 -32003 拒绝），${tool.actionPolicy.length} 个动作里的 1 个`
                  : `${name}：${tool.actionPolicy.length} 个动作${writeCount ? `，其中 ${writeCount} 个是写动作` : '，全部只读'}`)
                : `${name}：当前工具面里没有它的定义`}
            >
              {toolName}
              {action
                ? <span className="mcp-muted">{` · 仅${action}`}</span>
                : <span className="mcp-muted">{` · ${tool ? tool.actionPolicy.length : '—'}`}</span>}
              {!action && writeCount ? <span className="mcp-muted">{` · 写${writeCount}`}</span> : null}
            </SemanticTag>
          );
        })}
      </div>
    </div>
    <div className="mcp-scope-group">
      <div className="mcp-scope-head">
        <span className="mcp-scope-title">权限串（{(activeKey.permissions ?? []).length}）</span>
        {activeKey.permissions.length ? (
          <CopyButton
            type="link"
            size="small"
            label="复制全部权限串"
            subject="权限串"
            text="复制权限串"
            value={activeKey.permissions.join('\n')}
          />
        ) : null}
        <span className="mcp-scope-hint">宿主角色里必须同时授出这些串，否则对应动作在执行期被拒</span>
      </div>
      <div className="mcp-scope-list">
        {(activeKey.permissions ?? []).map((permission) => (
          <SemanticTag tone="neutral" className="mcp-cell-mono" key={permission} title={permission}>
            {permission}
          </SemanticTag>
        ))}
        {activeKey.permissions.length === 0 ? <span className="mcp-muted">无权限串（任何动作都会被拒）</span> : null}
      </div>
    </div>
    <p className="mcp-note mcp-note-tight">
      写动作即使全部勾上，也只在非生产生效——<b>{PRODUCTION_WRITE_LABEL}</b>。
    </p>
  </div>
) : null}

          {inspectorTab === 'calls' ? (
            <div className="mcp-inspector-body">
              <div className="mcp-scope-group">
                <div className="mcp-scope-head">
                  <span className="mcp-scope-title">按工具（累计）</span>
                  <span className="mcp-scope-hint">
                    与「概览」页签里的「累计调用」同源；这里是该 key 名下的累计次数，不是本次窗口
                  </span>
                </div>
                <div className="mcp-scope-list">
                  {Object.entries(activeKey.toolCounts ?? {}).map(([toolName, count]) => (
                    <button
                      type="button"
                      className="mcp-link-button"
                      key={toolName}
                      title={`${toolName}：累计 ${count} 次（点击去 05 看这把 key 上该工具的调用）`}
                      onClick={() => jumpToAudit(toolName)}
                    >
                      {toolName} · <b>{count}</b> 次
                    </button>
                  ))}
                  {Object.keys(activeKey.toolCounts ?? {}).length === 0
                    ? <span className="mcp-muted">还没有按工具的累计记录</span>
                    : null}
                </div>
              </div>
              <div className="mcp-scope-group">
                <div className="mcp-scope-head">
                  <span className="mcp-scope-title">最近调用</span>
                  <span className="mcp-scope-hint">
                    {callsLoading ? '读取中…' : `本次已加载 ${calls.length} 条`}
                  </span>
                </div>
                <ConsoleTable<McpCallRow>
                  tableId="mcp|key-recent-calls"
                  density="compact"
                  rowKey={(call, idx) => `${call.at}-${call.requestId ?? idx ?? 0}`}
                  data={calls}
                  loading={callsLoading}
                  search="hotkey"
                  fitToContainer
                  pagination={{ pageSize: 10, visibility: 'overflow' }}
                  emptyDescription="暂无调用留档"
                  findTextOf={(call) => [call.tool ?? '', call.method ?? '', call.ok ? '成功' : '失败', formatEpoch(call.at)].join(' ')}
                  columns={[
                    {
                      key: 'ok',
                      title: '状态',
                      width: 64,
                      sortKind: 'status',
                      sortValue: (call) => (call.ok ? 1 : 0),
                      render: (_, call) => (
                        <SemanticTag tone={call.ok ? 'success' : 'warning'}>{call.ok ? '成功' : '失败'}</SemanticTag>
                      ),
                    },
                    {
                      key: 'tool',
                      title: '工具 · 方法',
                      width: 'auto',
                      ellipsis: true,
                      sortKind: 'text',
                      sortValue: (call) => (call.tool && call.method && call.tool !== call.method
                        ? `${call.tool} · ${call.method}`
                        : (call.tool || call.method || '—')),
                      render: (_, call) => {
                        const toolLabel = call.tool && call.method && call.tool !== call.method
                          ? `${call.tool} · ${call.method}`
                          : (call.tool || call.method || '—');
                        return <span className="mcp-cell-mono" title={toolLabel}>{toolLabel}</span>;
                      },
                    },
                    {
                      key: 'at',
                      title: '时间',
                      width: 136,
                      sortKind: 'time',
                      sortValue: (call) => call.at ?? 0,
                      render: (_, call) => <span className="mcp-muted mcp-cell-mono">{formatEpoch(call.at)}</span>,
                    },
                  ]}
                />
              </div>
            </div>
          ) : null}

          {inspectorTab === 'log' ? (
            <div className="mcp-inspector-body">
              <div className="mcp-scope-head">
                <span className="mcp-scope-title">
                  管理动作（最近 {Math.min(8, (activeKey.auditLog ?? []).length)} 条，倒序）
                </span>
                <span className="mcp-scope-hint">
                  签发 / 轮换 / 撤销 / 改配额这类<b>管理</b>动作；调用的证据在「调用」页签与 05 调用审计
                </span>
              </div>
              <ConsoleTable<Record<string, unknown> & { _rowKey: string }>
                tableId="mcp|key-audit-log"
                density="compact"
                rowKey="_rowKey"
                data={(activeKey.auditLog ?? []).slice(-8).reverse().map((entry, idx) => ({
                  ...entry,
                  _rowKey: `${String(entry.at ?? '')}-${idx}`,
                }))}
                search="hotkey"
                fitToContainer
                emptyDescription="暂无管理动作记录"
                findTextOf={(entry) => [
                  AUDIT_ACTION_LABEL[String(entry.action)] ?? String(entry.action ?? ''),
                  String(entry.actor ?? ''),
                  String(entry.credentialScope ?? ''),
                ].join(' ')}
                columns={[
                  {
                    key: 'action',
                    title: '动作',
                    width: 68,
                    sortKind: 'text',
                    sortValue: (entry) => AUDIT_ACTION_LABEL[String(entry.action)] ?? String(entry.action ?? '—'),
                    render: (_, entry) => (
                      <SemanticTag tone="neutral">
                        {AUDIT_ACTION_LABEL[String(entry.action)] ?? String(entry.action ?? '—')}
                      </SemanticTag>
                    ),
                  },
                  {
                    key: 'actor',
                    title: '操作人',
                    width: 96,
                    ellipsis: true,
                    sortKind: 'text',
                    sortValue: (entry) => String(entry.actor ?? '—'),
                    render: (_, entry) => <span>{String(entry.actor ?? '—')}</span>,
                  },
                  {
                    key: 'scope',
                    title: '口径 / 收窄',
                    width: 'auto',
                    ellipsis: false,
                    render: (_, entry) => {
                      const scopeTag = typeof entry.credentialScope === 'string' && entry.credentialScope
                        ? credentialScopeFlag(entry.credentialScope)
                        : null;
                      const narrowing = scopeNarrowingSummary(entry.fieldAllowlist, entry.namespaces, undefined, entry.environments);
                      if (!scopeTag && !narrowing.length) {
                        return <span className="mcp-muted">—</span>;
                      }
                      return (
                        <span>
                          {scopeTag}
                          {narrowing.length ? (
                            <span className="mcp-muted" title={narrowing.join('\n')}>
                              {[
                                scopeNarrowingSummary(entry.fieldAllowlist, undefined).length ? '字段' : null,
                                scopeNarrowingSummary(undefined, entry.namespaces).length ? 'ns' : null,
                                scopeNarrowingSummary(undefined, undefined, undefined, entry.environments).length ? '环境' : null,
                              ].filter(Boolean).join('+') + ' 收窄'}
                            </span>
                          ) : null}
                        </span>
                      );
                    },
                  },
                  {
                    key: 'at',
                    title: '时间',
                    width: 136,
                    sortKind: 'time',
                    sortValue: (entry) => Number(entry.at) || 0,
                    render: (_, entry) => <span className="mcp-muted mcp-cell-mono">{formatEpoch(Number(entry.at) || null)}</span>,
                  },
                ]}
              />
            </div>
          ) : null}
        </>
      ) : (
        <EmptyState
          compact
          description="选择一把密钥看它的范围与用量"
          hint="签发后面板会把它设成当前选中项。"
        />
      )}
    </aside>
  );
  return inspector;
}
