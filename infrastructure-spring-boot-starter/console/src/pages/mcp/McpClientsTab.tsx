import {
Button,
Segmented,
Select,
Space
} from 'antd';
import React from 'react';
import { CodeBlock } from '../../components/console/CodeBlock';
import { ResetFiltersButton } from '../../components/console/ResetFiltersButton';
import { CopyButton } from '../../components/CopyButton';
import { EmptyState } from '../../components/EmptyState';
import { KeyValueList } from '../../components/KeyValueList';
import { SearchInput } from '../../components/SearchInput';
import SemanticTag from '../../components/SemanticTag';
import { SplitterHandle } from '../../components/SplitterHandle';
import { downloadText } from '../../features/table-align/tableExport';
import { copyWithToast } from '../../utils/manualCopy';
import {
downloadSpecForClientConfig
} from './clientConfigGenerator';
import { TROUBLESHOOTING } from './mcpAccessModel';
import { CLIENT_COUNT,ClientKindCategory } from './mcpClients';
import { McpSetupTab } from './McpSetupTab';
import type { McpWorkbenchModel } from './useMcpWorkbench';

export function McpClientsTab({ model }: { model: McpWorkbenchModel }) {
  const { overview, authMode, setAuthMode, endpointUrl, onboardingSecret, activeKey, setLiveProbeKey, setActiveTab, client, copiedClientConfig, copiedClientName, calls, clientsSplitWidth, filteredClients, clientKeyword, setClientKeyword, clientKindFilter, setClientKindFilter, selectedClient, setSelectedClient, CLIENTS_SPLIT_MIN_WIDTH, CLIENTS_SPLIT_MAX_WIDTH, startClientsSplitResize, setClientsSplitWidth, CLIENTS_SPLIT_DEFAULT_WIDTH, onClientsSplitKeyDown, clientConfig, setCopiedClientConfig, setCopiedClientName, generatedClient, detectCommand, canIssue, clientSurface, setClientSurface, tools } = model;
  const renderClients = () => (
    <div className="mcp-stage-body">
      <McpSetupTab
        ipAllowlist={overview?.ipAllowlist}
        authMode={authMode}
        onAuthModeChange={setAuthMode}
        endpointUrl={endpointUrl}
        token={onboardingSecret}
        canLiveProbe={Boolean(activeKey && activeKey.enabled && !activeKey.revoked && !activeKey.expired)}
        onOpenLiveProbe={activeKey ? () => setLiveProbeKey(activeKey) : undefined}
        onJumpToKeys={() => setActiveTab('keys')}
      />
      <ol className="mcp-steps mcp-steps-horizontal">
        {[
          { no: '1', label: '选择客户端', hint: client.name, done: true },
          { no: '2', label: '带入密钥', hint: onboardingSecret ? '已带入完整明文' : '使用台账 key', done: Boolean(onboardingSecret) },
          {
            no: '3',
            label: '复制配置',
            hint: copiedClientConfig ? `已复制 ${copiedClientName ?? '配置'}，粘入后重启` : '尚未复制',
            done: copiedClientConfig,
          },
          {
            no: '4',
            label: '验证一次调用',
            hint: calls.length
              ? `已有留档：最近 ${calls.length} 条`
              : '复制不等于验证：发起一次真实请求出现留档即通',
            done: calls.length > 0,
          },
        ].map((step) => (
          <li key={step.no} className={`mcp-step${step.done ? ' is-done' : ''}`}>
            <span className="mcp-step-no" aria-hidden="true">{step.no}</span>
            <span className="mcp-step-main">
              <span className="mcp-step-label">{step.label}</span>
              <span className="mcp-step-hint" title={step.hint}>{step.hint}</span>
            </span>
          </li>
        ))}
      </ol>

      <div
        className="mcp-split mcp-split-clients"
        style={{ '--mcp-clients-w': `${clientsSplitWidth}px` } as React.CSSProperties}
      >
        <aside className="mcp-card mcp-clients-nav" aria-label="客户端矩阵">
          <div className="mcp-card-head">
            <span className="mcp-card-title">客户端矩阵</span>
            <span className="mcp-card-note">{filteredClients.length}/{CLIENT_COUNT}</span>
          </div>
          <SearchInput
            value={clientKeyword}
            onChange={setClientKeyword}
            ariaLabel="搜索客户端"
            placeholder="搜索客户端"
            width="100%"
            marginBottom={0}
            wrapperStyle={{ display: 'contents' }}
          />
          <Select<ClientKindCategory>
            size="small"
            aria-label="按接入类型筛选客户端"
            value={clientKindFilter}
            onChange={(value) => setClientKindFilter(value)}
            options={[
              { value: 'all', label: `全部接入方式 (${CLIENT_COUNT})` },
              { value: 'cli', label: 'CLI 命令行' },
              { value: 'ide', label: 'IDE / 编辑器' },
              { value: 'gui', label: '桌面 / 设置界面' },
              { value: 'bridge', label: '通用 / 桥接' },
            ]}
          />
          <div className="mcp-client-grid">
            {filteredClients.map((item) => (
              <button
                key={item.id}
                type="button"
                className={`mcp-client-chip${item.id === selectedClient ? ' is-active' : ''}`}
                aria-pressed={item.id === selectedClient}
                title={`${item.name}（${item.kind}）`}
                onClick={() => setSelectedClient(item.id)}
              >
                <span className="mcp-client-initial">{item.name.slice(0, 1)}</span>
                <span className="mcp-client-chip-text">
                  <span className="mcp-client-name">{item.name}</span>
                  <span className="mcp-client-kind">{item.kind}</span>
                </span>
              </button>
            ))}
          </div>
          {filteredClients.length === 0 ? (
            <EmptyState
              compact
              description={clientKeyword.trim()
                ? <>没有匹配「{clientKeyword.trim()}」的客户端。</>
                : clientKindFilter !== 'all'
                  ? '当前分类下没有客户端。'
                  : '还没有可选的客户端——客户端清单来自管理端配置。'}
            >
              {clientKeyword.trim() || clientKindFilter !== 'all' ? (
                <ResetFiltersButton size="small" onClick={() => { setClientKeyword(''); setClientKindFilter('all'); }} />
              ) : null}
            </EmptyState>
          ) : null}
        </aside>

        <SplitterHandle
          className="mcp-inspector-handle"
          label="拖拽调整客户端列表宽度，双击恢复默认"
          title="拖拽调整宽度；双击恢复 268px"
          value={clientsSplitWidth}
          min={CLIENTS_SPLIT_MIN_WIDTH}
          max={CLIENTS_SPLIT_MAX_WIDTH}
          onMouseDown={startClientsSplitResize}
          onDoubleClick={() => setClientsSplitWidth(CLIENTS_SPLIT_DEFAULT_WIDTH)}
          onKeyDown={onClientsSplitKeyDown}
        />

        <section className="mcp-card" aria-label="客户端详情">
          <div className="mcp-card-head">
            <span className="mcp-eyebrow">当前客户端</span>
            <span className="mcp-card-title">{client.name}</span>
            <SemanticTag tone="neutral">{client.kind}</SemanticTag>
          </div>
          <p className="mcp-note mcp-note-tight">{client.note}</p>
          <div className="mcp-actions-row">
            <CopyButton
              size="small"
              type="primary"
              label={`复制 ${client.name} 配置`}
              text="复制配置"
              onCopy={async () => {
                const res = await copyWithToast(
                  clientConfig,
                  `${client.name} 配置`,
                  onboardingSecret ? { preview: false } : undefined,
                );
                if (res.ok) {
                  setCopiedClientConfig(true);
                  setCopiedClientName(client.name);
                }
              }}
            />
            {client.snippet !== 'ui' ? (
              <Button
                size="small"
                onClick={() => {
                  const dl = downloadSpecForClientConfig(generatedClient);
                  downloadText(dl.filename, clientConfig, dl.mimeType);
                }}
              >
                下载配置
              </Button>
            ) : null}
            <CopyButton
              size="small"
              type="default"
              label="复制检测命令"
              subject="检测命令"
              text="复制检测命令"
              value={detectCommand}
            />
            {canIssue ? (
              <Button size="small" onClick={() => setActiveTab('keys')}>
                去签发密钥
              </Button>
            ) : null}
          </div>
          {client.snippet === 'ui' ? (
            <div className="mcp-ui-steps" aria-label={`${client.name} 设置步骤`}>
              <p className="mcp-ui-steps-path">
                设置界面：<code className="mcp-cell-mono">{client.configPath}</code>
              </p>
              <ol className="mcp-ui-steps-list">
                {(client.uiSteps ?? []).map((step, index) => (
                  <li key={index}>{index === 1 ? (
                    <>
                      {step}
                      <br />
                      <code className="mcp-cell-mono">URL：{endpointUrl}</code>
                      <br />
                      <code className="mcp-cell-mono">Authorization: Bearer {onboardingSecret || '<YOUR_MCP_TOKEN>'}</code>
                    </>
                  ) : step}</li>
                ))}
              </ol>
            </div>
          ) : (
            <CodeBlock lang="json" text={clientConfig} />
          )}
          {onboardingSecret ? (
            <p className="mcp-note mcp-note-tight">
              ⚠ 这一段（以及「下载配置」写出的文件）里是<b>刚生成的完整明文</b>，不要贴进共享文档、工单或群聊；
              贴进客户端后建议关掉页面——明文只在签发 / 轮换时给一次，怀疑泄露就轮换。
            </p>
          ) : null}
          <KeyValueList
            className="mcp-client-spec-kv"
            columns={4}
            density="compact"
            bordered
            ariaLabel="客户端接入规格"
            items={[
              {
                key: 'surface',
                label: '工具面',
                value: (
                  <Segmented<'compact' | 'full'>
                    size="small"
                    aria-label="工具面"
                    value={clientSurface}
                    onChange={(next) => setClientSurface(next)}
                    options={[
                      { value: 'compact', label: '精简' },
                      { value: 'full', label: '完整' },
                    ]}
                  />
                ),
                hint: clientSurface === 'compact'
                  ? `${tools.length} 组工具（仅影响发现面）`
                  : `${tools.length} 工具 + ${overview?.summary.resources ?? 0} 资源 + ${overview?.summary.prompts ?? 0} 提示词`,
              },
              {
                key: 'configPath',
                label: '配置路径',
                mono: true,
                value: (
                  <Space size={4} wrap>
                    <code className="mcp-cell-mono">{client.configPath || '—'}</code>
                    {client.configPath ? (
                      <CopyButton
                        type="link"
                        size="small"
                        label={`复制配置路径 ${client.configPath}`}
                        subject="配置路径"
                        text="复制"
                        value={client.configPath}
                      />
                    ) : null}
                  </Space>
                ),
              },
              {
                key: 'snippetType',
                label: '片段类型',
                value: client.snippet === 'none'
                  ? '不产出片段'
                  : client.snippet === 'ui'
                    ? '设置面板（无配置文件）'
                    : client.snippet.toUpperCase(),
              },
              {
                key: 'transport',
                label: '传输',
                value: <SemanticTag tone="info">Streamable HTTP</SemanticTag>,
                hint: '无状态 HTTP，无旧式 SSE。',
              },
            ]}
          />

          <div className="mcp-card-head mcp-card-head-sub">
            <span className="mcp-eyebrow">排查</span>
            <span className="mcp-card-title">客户端连不上？先核对这四件事</span>
            <CopyButton
              type="link"
              size="small"
              label="复制完整端点"
              subject="完整端点"
              text="复制完整端点"
              value={endpointUrl}
            />
          </div>
          <div className="mcp-trouble-list">
            {TROUBLESHOOTING.map((item) => (
              <div className="mcp-trouble" key={item.title}>
                <span className="mcp-trouble-title">{item.title}</span>
                <span className="mcp-trouble-body">{item.body(endpointUrl)}</span>
              </div>
            ))}
          </div>

          <div className="mcp-boundary">
            <span className="mcp-eyebrow">边界</span>
            <p>
              <strong>MCP Server 不是客户端。</strong>
              本控制台提供 <code>/mcp</code>，它不消费自己的工具面——所以这里没有「把控制台配进控制台」
              这回事。同理，任何「DBX 直连」形态在本仓不存在：写能力一律经服务端，
              页面里没有可被拿走的连接密码（这也是本仓与参考实现的一处刻意差异）。
            </p>
          </div>
        </section>
      </div>
    </div>
  );
  return renderClients();
}
