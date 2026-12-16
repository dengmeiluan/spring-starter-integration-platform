import {
Alert,
Button,
Input,
Segmented,
Select
} from 'antd';
import { useState } from 'react';
import {
type McpActionPolicy
} from '../../api/mcp';
import { CodeBlock } from '../../components/console/CodeBlock';
import { ResetFiltersButton } from '../../components/console/ResetFiltersButton';
import { CopyButton } from '../../components/CopyButton';
import { EmptyState } from '../../components/EmptyState';
import { FoldSection } from '../../components/FoldSection';
import { SearchInput } from '../../components/SearchInput';
import SemanticTag from '../../components/SemanticTag';
import { ConsoleTable } from '../../components/table/ConsoleTable';
import { typeTagProps } from '../../features/shared/typeTone';
import { InputSchemaPropRow,PRODUCTION_WRITE_LABEL,REPLAY_ARGS_URL_LIMIT,RESOURCE_TEMPLATE_COLLAPSE_THRESHOLD,ToolCatalogRow } from './mcpAccessModel';
import type { McpWorkbenchModel } from './useMcpWorkbench';

const V35_DIAGNOSE_ACTIONS = [
  { action: 'triage', label: '故障分诊', token: '< 6 KB' },
  { action: 'env-diff', label: '环境漂移', token: '< 8 KB' },
  { action: 'blast-radius', label: '爆炸半径', token: '< 5 KB' },
] as const;

const V35_PROMPT_NAMES = [
  'sre-incident-triage',
  'env-drift-audit',
  'change-blast-radius',
  'connection-health-check',
] as const;

const V35_COMMAND_PRESETS = [
  { action: 'triage', label: 'triage', hint: '告警线索', token: '< 6 KB' },
  { action: 'env-diff', label: 'env-diff', hint: '跨环境', token: '< 8 KB' },
  { action: 'blast-radius', label: 'blast-radius', hint: '影响面', token: '< 5 KB' },
  { action: 'census', label: 'census · summary', hint: '连接清册', token: '< 15 KB' },
] as const;

function V35WorkbenchSection() {
  const [selectedAction, setSelectedAction] = useState<(typeof V35_COMMAND_PRESETS)[number]['action']>('triage');
  const selected = V35_COMMAND_PRESETS.find((preset) => preset.action === selectedAction) ?? V35_COMMAND_PRESETS[0];
  const presetArgs = selectedAction === 'census'
    ? { action: 'census', detail: 'summary' }
    : selectedAction === 'triage'
      ? { action: 'triage', query: '<clue>' }
      : { action: selectedAction, target: '<name>' };
  const rpc = JSON.stringify({
    name: selectedAction === 'census' ? 'infra_connections' : 'infra_diagnose',
    arguments: presetArgs,
  }, null, 2);
  const cli = selectedAction === 'census'
    ? 'node mcp/infra-mcp-cli.mjs call <url> infra_connections census --arg detail=summary'
    : selectedAction === 'triage'
      ? 'node mcp/infra-mcp-cli.mjs call <url> infra_diagnose triage --arg query=<clue>'
      : `node mcp/infra-mcp-cli.mjs call <url> infra_diagnose ${selectedAction} --arg target=<name>`;

  return (
    <section className="mcp-card mcp-v35-section" aria-label="AI 一跳快捷诊断">
      <div className="mcp-card-head">
        <span className="mcp-card-title">AI 一跳快捷诊断</span>
        <span className="mcp-card-note">13 工具 · 76 动作 · 预估 {selected.token}</span>
      </div>
      <p className="mcp-note mcp-v35-notice">
        服务端升级工具面后，请在 Claude Code / Cursor / Codex 等严格 MCP 客户端点击「重新探测 / 刷新工具列表」并新开对话，以同步最新无 <code>oneOf</code> Draft 2020-12 契约。
        支持 <code>query</code> 别名与 <code>X-MCP-Compact-Text</code> 请求头。
      </p>
      <div className="mcp-v35-grid">
        <div>
          <div className="mcp-v35-label">AI 一跳排障中枢 · infra_diagnose</div>
          <div className="mcp-v35-actions" role="list" aria-label="infra_diagnose 六个动作">
            {['service', 'resource', 'connection', ...V35_DIAGNOSE_ACTIONS.map((item) => item.action)].map((action) => (
              <span className="mcp-v35-action" key={action} role="listitem">
                <code>infra_diagnose.{action}</code>
                {V35_DIAGNOSE_ACTIONS.some((item) => item.action === action) ? <span className="mcp-muted">一跳</span> : null}
              </span>
            ))}
          </div>
        </div>
        <div>
          <div className="mcp-v35-label">SRE 提示词 · 一键复制</div>
          <div className="mcp-v35-prompts">
            {V35_PROMPT_NAMES.map((name) => (
              <CopyButton
                key={name}
                type="link"
                size="small"
                label={`复制 ${name}`}
                subject={name}
                text={name}
                value={name}
              />
            ))}
          </div>
        </div>
      </div>
      <div className="mcp-v35-presets" role="group" aria-label="诊断命令预设">
        {V35_COMMAND_PRESETS.map((preset) => (
          <button
            className={`mcp-v35-preset${selectedAction === preset.action ? ' is-active' : ''}`}
            key={preset.action}
            type="button"
            aria-pressed={selectedAction === preset.action}
            onClick={() => setSelectedAction(preset.action)}
          >
            <code>{preset.label}</code>
            <span>{preset.hint}</span>
            <strong>{preset.token}</strong>
          </button>
        ))}
      </div>
      <div className="mcp-v35-command-row">
        <div className="mcp-v35-code-row">
          <div className="mcp-v35-label">JSON-RPC</div>
          <pre className="mcp-v35-code-pre" data-testid="mcp-v35-rpc">{rpc}</pre>
          <CopyButton type="link" size="small" label="复制 JSON-RPC" subject="JSON-RPC 诊断命令" text="复制 JSON-RPC" value={rpc} />
        </div>
        <div className="mcp-v35-code-row">
          <div className="mcp-v35-label">CLI</div>
          <code className="mcp-v35-code-cli" data-testid="mcp-v35-cli" title={cli}>{cli}</code>
          <CopyButton type="link" size="small" label="复制 CLI" subject="CLI 诊断命令" text="复制 CLI" value={cli} />
        </div>
      </div>
    </section>
  );
}

export function McpToolsSecurityTab({ model }: { model: McpWorkbenchModel }) {
  const { resourceTemplates, endpointUrl, toolView, filteredTools, toolActionRows, activeTool, selectedAction, toolCatalogTab, setToolCatalogTab, tools, resources, prompts, toolFilterActive, filteredActionCount, actionCount, setToolView, toolKeyword, setToolKeyword, toolFilter, setToolFilter, setSelectedTool, setSelectedAction, setSelectedKeyId, jumpToAudit, canIssue, openIssueFormForTool, replayArgs, replayArgsTruncated, setReplayArgs, replayCommand, setReplayArgsTruncated, inputSchemaProps, sampleCall, overview } = model;
  const renderTools = () => {
    /*
     * W6 批2：模板说明段抽成局部件——<3 个模板单行直出；≥3 个折叠进 details（SourcesPage
     * 规则折叠同范式），展开态复用同一段内容（折叠只改壳，串与复制钮只有一份）。
     */
    const templateNote = (
      <p className="mcp-note">
        模板：{resourceTemplates.map((template) => template.uriTemplate).join(' · ')}
        {' '}——带变量的地址只能走 <code>resources/templates/list</code>，不能当具体资源读。
        {' '}
        <CopyButton
          type="link"
          size="small"
          label="复制全部资源模板地址"
          subject="资源模板地址"
          text="复制模板"
          value={resourceTemplates.map((template) => template.uriTemplate).join('\n')}
        />
      </p>
    );
    const probeCommand = `node mcp/infra-mcp-cli.mjs probe --url ${endpointUrl} --token <key> --json`;
    const toolCatalogRows: ToolCatalogRow[] = toolView === 'group'
      ? filteredTools.map((tool) => ({
        rowId: tool.name,
        toolName: tool.name,
        action: null,
        actionCount: tool.actionPolicy.length,
        readOnly: tool.readOnly,
        write: !tool.readOnly,
      }))
      : toolActionRows.map(({ tool, policy }) => ({
        rowId: `${tool.name}.${policy.action}`,
        toolName: tool.name,
        action: policy.action,
        actionCount: 1,
        readOnly: !policy.write,
        write: policy.write,
      }));
    const activeToolCatalogKey = toolView === 'group'
      ? (activeTool?.name ?? null)
      : (activeTool && selectedAction ? `${activeTool.name}.${selectedAction}` : null);
    return (
      <div className="mcp-stage-body">
        <div className="mcp-subtab-bar">
          <Segmented<'tools' | 'resources' | 'prompts'>
            size="small"
            aria-label="工具目录子视图"
            value={toolCatalogTab}
            onChange={(next) => setToolCatalogTab(next)}
            options={[
              { value: 'tools', label: `工具组 (${tools.length})` },
              { value: 'resources', label: `资源 (${resources.length})` },
              { value: 'prompts', label: `提示词 (${prompts.length})` },
            ]}
          />
          {toolCatalogTab === 'tools' ? (
            <span className="mcp-muted">
              {toolFilterActive
                ? `筛选后 ${filteredTools.length} 组 · ${filteredActionCount} 动作，共 ${tools.length} 组`
                : `共 ${tools.length} 组 · ${actionCount} 动作`}
            </span>
          ) : toolCatalogTab === 'resources' ? (
            <span className="mcp-muted">{resources.length} 个可读资源 · {resourceTemplates.length} 个模板</span>
          ) : (
            <span className="mcp-muted">{prompts.length} 个引导提示词</span>
          )}
        </div>

        {toolCatalogTab === 'tools' ? (
          <>
            <V35WorkbenchSection />
            <section className="mcp-card" aria-label="工具清单">
              <div className="mcp-filter-row mcp-filter-row-wide">
                <div className="mcp-filter-cluster" role="group" aria-label="工具视图与筛选">
                  <Segmented<'group' | 'detail'>
                    size="small"
                    aria-label="工具视图"
                    value={toolView}
                    onChange={(next) => setToolView(next)}
                    options={[
                      { value: 'group', label: `分组视图（${tools.length}）` },
                      { value: 'detail', label: `细粒度兼容（${actionCount}）` },
                    ]}
                  />
                  <SearchInput
                    value={toolKeyword}
                    onChange={setToolKeyword}
                    ariaLabel="按工具名或动作名过滤工具"
                    placeholder="按工具/动作过滤"
                    width={220}
                    marginBottom={0}
                    wrapperStyle={{ display: 'contents' }}
                  />
                  <Select
                    size="small"
                    aria-label="按读写性质筛选工具"
                    value={toolFilter}
                    onChange={(value) => setToolFilter(value)}
                    options={[
                      { value: 'all', label: '全部性质' },
                      { value: 'readonly', label: '仅只读' },
                      { value: 'write', label: '含写动作' },
                    ]}
                  />
                  {toolFilterActive ? (
                    <ResetFiltersButton
                      variant="quiet"
                      onClick={() => { setToolKeyword(''); setToolFilter('all'); }}
                    />
                  ) : null}
                </div>
                <span className="mcp-card-note">
                  {toolFilterActive
                    ? `工具清单（筛选后 ${filteredTools.length} 组 · ${filteredActionCount} 动作，共 ${tools.length} 组）`
                    : `工具清单（${tools.length} 组 · ${actionCount} 动作）`}
                </span>
              </div>

              {toolView === 'group' ? (
                filteredTools.length > 0 ? (
                  <div className="mcp-tool-selector" role="group" aria-label="工具组快速切换">
                    {filteredTools.map((tool) => {
                      const isPicked = activeTool?.name === tool.name;
                      return (
                        <button
                          key={tool.name}
                          type="button"
                          className={`mcp-tool-row mcp-tool-chip${isPicked ? ' is-active' : ''}`}
                          aria-pressed={isPicked}
                          title={`${tool.name} · ${tool.actionPolicy.length} 动作 · ${tool.readOnly ? '只读' : '含写'}`}
                          onClick={() => {
                            setSelectedTool(tool.name);
                            setSelectedAction(null);
                          }}
                        >
                          <span className="mcp-tool-chip-name">{tool.name}</span>
                          <span className="mcp-tool-chip-foot">
                            <span className="mcp-muted">{tool.actionPolicy.length} 动作</span>
                            {tool.readOnly
                              ? <SemanticTag tone="neutral">只读</SemanticTag>
                              : <SemanticTag tone="warning">含写</SemanticTag>}
                          </span>
                        </button>
                      );
                    })}
                  </div>
                ) : (
                  <EmptyState
                    compact
                    description={tools.length === 0
                      ? '没有可见工具'
                      : toolKeyword.trim()
                        ? <>没有匹配「{toolKeyword.trim()}」的工具（共 {tools.length} 组）。</>
                        : <>没有符合「{toolFilter === 'readonly' ? '只读' : '含写动作'}」筛选的工具（共 {tools.length} 组）。</>}
                    hint={tools.length === 0 ? '端点未启用，或当前身份没有可签发的工具面。' : undefined}
                  >
                    {toolFilterActive ? (
                      <ResetFiltersButton size="small" onClick={() => { setToolKeyword(''); setToolFilter('all'); }} />
                    ) : null}
                  </EmptyState>
                )
              ) : (
                <ConsoleTable<ToolCatalogRow>
                  tableId="mcp|tools"
                  density="compact"
                  rowKey="rowId"
                  data={toolCatalogRows}
                  search="hotkey"
                  pagination={{ pageSize: 20, visibility: 'overflow' }}
                  activeRowKey={activeToolCatalogKey}
                  onRowActivate={(row) => {
                    setSelectedTool(row.toolName);
                    setSelectedAction(row.action);
                  }}
                  findTextOf={(row) => [
                    row.toolName,
                    row.action ?? '',
                    row.readOnly ? '只读' : '含写',
                    row.write ? PRODUCTION_WRITE_LABEL : '',
                  ].join(' ')}
                  emptyText={tools.length === 0 ? (
                    <EmptyState compact description="没有可见工具" hint="端点未启用，或当前身份没有可签发的工具面。" />
                  ) : (
                    <EmptyState
                      compact
                      description={toolKeyword.trim()
                        ? <>没有匹配「{toolKeyword.trim()}」的工具（共 {tools.length} 组）。</>
                        : <>没有符合「{toolFilter === 'readonly' ? '只读' : '含写动作'}」筛选的工具（共 {tools.length} 组）。</>}
                    >
                      <ResetFiltersButton size="small" onClick={() => { setToolKeyword(''); setToolFilter('all'); }} />
                    </EmptyState>
                  )}
                  columns={[
                    {
                      key: 'name',
                      title: '工具组',
                      width: 220,
                      ellipsis: false,
                      sortKind: 'text',
                      sortValue: (row) => row.toolName,
                      render: (_, row) => <span className="mcp-tool-name">{row.toolName}</span>,
                    },
                    {
                      key: 'action',
                      title: '动作',
                      width: 220,
                      ellipsis: false,
                      sortKind: 'text',
                      sortValue: (row) => row.action ?? '',
                      render: (_, row) => <span className="mcp-cell-mono">{row.action ?? '—'}</span>,
                    },
                    {
                      key: 'policy',
                      title: '生产写策略',
                      width: 'auto',
                      sortKind: 'status',
                      sortValue: (row) => (row.write ? 1 : 0),
                      render: (_, row) => (row.write
                        ? <SemanticTag tone="error">{PRODUCTION_WRITE_LABEL}</SemanticTag>
                        : <SemanticTag tone="neutral">只读</SemanticTag>),
                    },
                  ]}
                />
              )}
            </section>

            <section className="mcp-card" aria-label="工具详情">
              {activeTool ? (
                <>
                  <div className="mcp-card-head">
                    <span className="mcp-eyebrow">当前工具</span>
                    <span className="mcp-card-title">{activeTool.name}</span>
                    {activeTool.readOnly
                      ? <SemanticTag tone="neutral">只读工具</SemanticTag>
                      : <SemanticTag tone="warning">含写动作</SemanticTag>}
                    <button
                      type="button"
                      className="mcp-link-button mcp-tool-ledger-link"
                      onClick={() => {
                        setSelectedKeyId(null);
                        jumpToAudit(activeTool.name);
                      }}
                    >
                      查这个工具的留档
                    </button>
                    {canIssue ? (
                      <Button size="small" onClick={() => openIssueFormForTool(activeTool.name)}>
                        为此工具签发密钥
                      </Button>
                    ) : null}
                  </div>
                  {replayArgs !== null && activeTool ? (
                    <>
                      <Alert
                        type="warning"
                        showIcon
                        className="mcp-inline-alert"
                        aria-label="带参重放"
                        title="参数来自审计留档：敏感值已打码为 ***（需手动补齐真值后再复制命令；本页不发请求，命令由你在终端执行）"
                      />
                      {replayArgsTruncated ? (
                        <Alert
                          type="warning"
                          showIcon
                          className="mcp-inline-alert"
                          title={`参数超过 URL ${REPLAY_ARGS_URL_LIMIT} 字符上限，此处只带回前一部分——请回 05 审计行「复制参数」取完整 JSON 粘贴补齐`}
                        />
                      ) : null}
                      <Input.TextArea
                        aria-label="重放调用参数(JSON 对象,可编辑)"
                        value={replayArgs}
                        onChange={(event) => setReplayArgs(event.target.value)}
                        rows={4}
                      />
                      {replayCommand ? (
                        <code className="mcp-command-code">{replayCommand}</code>
                      ) : (
                        <p className="mcp-field-error">当前参数不是合法的 JSON 对象，修正后自动生成重放命令。</p>
                      )}
                      <div className="mcp-actions-row">
                        <CopyButton
                          type="default" size="small" disabled={!replayCommand}
                          label="复制重放命令" subject="重放命令" text="复制重放命令" value={replayCommand}
                        />
                        <Button
                          size="small"
                          onClick={() => { setReplayArgs(null); setReplayArgsTruncated(false); }}
                        >
                          收起重放
                        </Button>
                      </div>
                    </>
                  ) : null}
                  <ConsoleTable<McpActionPolicy>
                    tableId="mcp|actions"
                    density="compact"
                    rowKey="action"
                    storageKey="infra.mcp.actionsColWidths.v2"
                    findTextOf={(policy) => [policy.action, policy.write ? '写' : '只读'].join(' ')}
                    activeRowKey={selectedAction}
                    onRowActivate={(policy) => setSelectedAction(selectedAction === policy.action ? null : policy.action)}
                    rowClassName={(policy) => (selectedAction === policy.action ? 'is-picked mcp-key-row-picked' : '')}
                    data={activeTool.actionPolicy}
                    columns={[
                      {
                        key: 'action',
                        widthKey: 'mcp|actions|action',
                        title: '动作',
                        width: 220,
                        ellipsis: false,
                        sortKind: 'text',
                        render: (_, policy) => <span className="mcp-cell-mono">{policy.action}</span>,
                      },
                      {
                        key: 'kind',
                        widthKey: 'mcp|actions|kind',
                        title: '类型',
                        width: 100,
                        sortKind: 'status',
                        sortValue: (policy) => (policy.write ? 1 : 0),
                        render: (_, policy) => (policy.write
                          ? <SemanticTag tone="warning">写</SemanticTag>
                          : <SemanticTag tone="neutral">只读</SemanticTag>),
                      },
                      {
                        key: 'policy',
                        widthKey: 'mcp|actions|policy',
                        title: '生产写策略',
                        width: 'auto',
                        onHeaderCell: () => ({
                          title: '这一列回答「这个动作在生产环境能不能跑」——不是「能不能用这个工具」',
                        }),
                        render: (_, policy) => (policy.write
                          ? <SemanticTag tone="error" title="仅 dev / qa / uat / test / sit 可执行（还需该 key 允许写）；白名单之外一律按生产拦下，拒绝理由会说明是生产原因">{PRODUCTION_WRITE_LABEL}</SemanticTag>
                          : <span className="mcp-muted" title="读动作没有写策略：它不会被生产护栏拦，也不受 allow-write 影响">不适用</span>),
                      },
                    ]}
                  />
                  {inputSchemaProps.length > 0 ? (
                    <>
                      <div className="mcp-card-head mcp-card-head-sub">
                        <span className="mcp-eyebrow">入参结构</span>
                        <span className="mcp-card-title">参数定义（{inputSchemaProps.length}）</span>
                        <span className="mcp-card-note">来自 tools/list 的 inputSchema</span>
                      </div>
                      <ConsoleTable<InputSchemaPropRow>
                        tableId="mcp|params"
                        density="compact"
                        rowKey="name"
                        storageKey="infra.mcp.paramsColWidths.v2"
                        findTextOf={(prop) => [prop.name, prop.type, prop.description ?? ''].join(' ')}
                        data={inputSchemaProps}
                        columns={[
                          {
                            key: 'name',
                            widthKey: 'mcp|params|name',
                            title: '参数',
                            width: 240,
                            ellipsis: false,
                            sortKind: 'text',
                            render: (_, prop) => (
                              <span className="mcp-param-cell">
                                <span className="mcp-cell-mono" title={prop.name}>{prop.name}</span>
                                <SemanticTag
                                  tone={prop.required ? 'warning' : 'neutral'}
                                  title={prop.required
                                    ? `必填参数 ${prop.name}：tools/call 不带它会直接报错`
                                    : `可选参数 ${prop.name}：不传时按 schema 缺省处理`}
                                >
                                  {prop.required ? '必填' : '可选'}
                                </SemanticTag>
                              </span>
                            ),
                          },
                          {
                            key: 'kind',
                            widthKey: 'mcp|params|kind',
                            title: '类型',
                            width: 110,
                            sortKind: 'text',
                            sortValue: (prop) => prop.type,
                            render: (_, prop) => (
                              <span {...typeTagProps(prop.type)}>{prop.type}</span>
                            ),
                          },
                          {
                            key: 'description',
                            widthKey: 'mcp|params|description',
                            title: '说明',
                            width: 'auto',
                            ellipsis: false,
                            render: (_, prop) => <span className="mcp-param-desc">{prop.description || '—'}</span>,
                          },
                        ]}
                      />
                    </>
                  ) : null}
                  <div className="mcp-card-head mcp-card-head-sub">
                    <span className="mcp-eyebrow">调用示例</span>
                    <span className="mcp-card-title">一次真实调用的形状</span>
                    <CopyButton
                      type="link"
                      size="small"
                      label="复制示例 JSON"
                      subject="示例 JSON"
                      text="复制示例 JSON"
                      value={JSON.stringify(sampleCall, null, 2)}
                    />
                  </div>
                  <CodeBlock lang="json" text={JSON.stringify(sampleCall, null, 2)} />
                  <div className="mcp-probe-strip" role="region" aria-label="CLI 探活命令">
                    <span className="mcp-probe-label">CLI 探活</span>
                    <code className="mcp-command-code">{probeCommand}</code>
                    <CopyButton
                      type="default"
                      size="small"
                      label="复制 CLI 探活命令"
                      subject="CLI 探活命令"
                      text="复制命令"
                      value={probeCommand}
                    />
                  </div>
                </>
              ) : (
                <EmptyState
                  compact
                  description={toolKeyword.trim()
                    ? <>没有匹配「{toolKeyword.trim()}」的工具（共 {tools.length} 组）。</>
                    : toolFilter !== 'all'
                      ? <>没有符合「{toolFilter === 'readonly' ? '只读' : '含写动作'}」筛选的工具（共 {tools.length} 组）。</>
                      : '没有可展示的工具'}
                  hint={toolFilterActive ? undefined : '清单来自服务端的发现结果。'}
                >
                  {toolFilterActive ? (
                    <ResetFiltersButton size="small" onClick={() => { setToolKeyword(''); setToolFilter('all'); }} />
                  ) : null}
                </EmptyState>
              )}
            </section>
          </>
        ) : toolCatalogTab === 'resources' ? (
          <section className="mcp-card" aria-label="资源与提示词">
            <div className="mcp-card-head">
              <span className="mcp-card-title">资源（{resources.length}）</span>
              <span className="mcp-card-note">{resourceTemplates.length} 个模板</span>
            </div>
            <ConsoleTable
              tableId="mcp|resources"
              density="compact"
              rowKey="uri"
              data={resources}
              pagination={{ pageSize: 10, visibility: 'overflow' }}
              emptyDescription={overview?.resources === undefined ? '这次没读到资源面' : '资源面为空'}
              emptyHint={overview?.resources === undefined
                ? '功能未启用或权限不足。资源面只读、只覆盖三中心，秘钥永不出现。'
                : '本部署没有登记任何可读资源。'}
              findTextOf={(resource) => [resource.uri, resource.requiredPermission ?? '', resource.description ?? ''].join(' ')}
              columns={[
                {
                  key: 'uri',
                  title: '资源地址',
                  width: 280,
                  ellipsis: false,
                  sortKind: 'text',
                  render: (_, resource) => (
                    <span className="mcp-key-cell-name">
                      <code className="mcp-cell-mono" title={resource.uri}>{resource.uri}</code>
                      <CopyButton
                        size="small"
                        value={resource.uri}
                        label={`复制资源地址 ${resource.uri}`}
                        subject="资源地址"
                        stopPropagation
                      />
                    </span>
                  ),
                },
                {
                  key: 'requiredPermission',
                  title: '所需权限',
                  width: 220,
                  ellipsis: false,
                  sortKind: 'text',
                  sortValue: (resource) => resource.requiredPermission ?? '',
                  render: (_, resource) => (resource.requiredPermission
                    ? <span className="infra-code-chip mcp-resource-perm" title={`读取该资源需要的权限串 ${resource.requiredPermission}：宿主角色授出它，这把 key 才读得到`}>{resource.requiredPermission}</span>
                    : <span className="mcp-muted">—</span>),
                },
                {
                  key: 'description',
                  title: '说明',
                  width: 'auto',
                  ellipsis: false,
                  render: (_, resource) => <span className="mcp-param-desc">{resource.description ?? '—'}</span>,
                },
              ]}
            />
            {resourceTemplates.length > 0 ? (
              resourceTemplates.length >= RESOURCE_TEMPLATE_COLLAPSE_THRESHOLD ? (
                <FoldSection
                  className="mcp-details"
                  summaryClassName="mcp-details-summary"
                  bodyClassName="mcp-details-body"
                  summary={(<span className="infra-fold-text">模板：{resourceTemplates.length} 个（默认收起，展开查看全部）</span>)}
                >
                  {templateNote}
                </FoldSection>
              ) : (
                templateNote
              )
            ) : null}
          </section>
        ) : (
          <section className="mcp-card" aria-label="提示词面">
            <div className="mcp-card-head">
              <span className="mcp-card-title">提示词（{prompts.length}）</span>
              {prompts.length > 0 ? (
                <CopyButton
                  type="link"
                  size="small"
                  className="mcp-card-note"
                  label="复制 prompts/list 请求"
                  subject="提示词列表请求"
                  text="复制 prompts/list"
                  value={JSON.stringify({ jsonrpc: '2.0', id: 1, method: 'prompts/list' }, null, 2)}
                />
              ) : null}
            </div>
            <ConsoleTable
              tableId="mcp|prompts"
              density="compact"
              rowKey="name"
              data={prompts}
              pagination={{ pageSize: 10, visibility: 'overflow' }}
              emptyDescription={overview?.prompts === undefined ? '这次没读到提示词面' : '提示词面为空'}
              emptyHint={overview?.prompts === undefined
                ? '功能未启用或权限不足。'
                : '本部署没有登记任何引导提示词。'}
              findTextOf={(prompt) => [
                prompt.name,
                prompt.description ?? '',
                ...(prompt.arguments ?? []).map((arg) => arg.name),
              ].join(' ')}
              columns={[
                {
                  key: 'name',
                  title: '提示词',
                  width: 280,
                  ellipsis: false,
                  sortKind: 'text',
                  render: (_, prompt) => <span className="mcp-tool-name" title={prompt.name}>{prompt.name}</span>,
                },
                {
                  key: 'arguments',
                  title: '参数',
                  width: 280,
                  ellipsis: false,
                  searchText: (prompt) => (prompt.arguments ?? []).map((arg) => arg.name).join(' '),
                  render: (_, prompt) => (
                    <span className="mcp-prompt-args">
                      {(prompt.arguments ?? []).length ? (
                        (prompt.arguments ?? []).map((arg) => (
                          <SemanticTag
                            key={arg.name}
                            tone={arg.required ? 'warning' : 'neutral'}
                            title={arg.required
                              ? `必填参数 ${arg.name}：缺了它提示词只会渲染出 {{${arg.name}}} 占位符——不会报错，但结果不具体`
                              : `可选参数 ${arg.name}：不填时保留 {{${arg.name}}} 占位符`}
                          >
                            {arg.name}
                          </SemanticTag>
                        ))
                      ) : <span className="mcp-muted">无参数</span>}
                    </span>
                  ),
                },
                {
                  key: 'description',
                  title: '说明',
                  width: 'auto',
                  ellipsis: false,
                  render: (_, prompt) => <span className="mcp-param-desc">{prompt.description ?? '—'}</span>,
                },
              ]}
            />
            <p className="mcp-note">
              提示词缺参数不会失败，仅保留 <code>{'{{arg}}'}</code> 占位符。
            </p>
          </section>
        )}
      </div>
    );
  };
  return renderTools();
}
