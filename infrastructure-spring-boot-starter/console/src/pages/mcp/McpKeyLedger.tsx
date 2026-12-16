import {
SafetyCertificateOutlined
} from '@ant-design/icons';
import {
Button,
Select,
Space
} from 'antd';
import {
type McpKeyRecord
} from '../../api/mcp';
import { ResetFiltersButton } from '../../components/console/ResetFiltersButton';
import { CopyButton } from '../../components/CopyButton';
import { EmptyState } from '../../components/EmptyState';
import { KeyValueList } from '../../components/KeyValueList';
import { SearchInput } from '../../components/SearchInput';
import SemanticTag from '../../components/SemanticTag';
import { ConsoleTable } from '../../components/table/ConsoleTable';
import { ISSUE_PERMISSION,credentialScopeFlag,formatEpoch,keyStatus } from './mcpAccessModel';
import type { McpWorkbenchModel } from './useMcpWorkbench';

export function McpKeyLedger({ model }: { model: McpWorkbenchModel }) {
  const { filteredKeys, keys, canExportProd, issuingExportToken, issueMcpExportToken, mcpExportToken, nearLimitOnly, kpi, setNearLimitOnly, keyKeyword, setKeyKeyword, keyStatusFilter, setKeyStatusFilter, keySort, setKeySort, keysLoading, keysDenied, keysDisabled, keysFailed, loadKeys, selectedKeyId, setSelectedKeyId, canIssue, openIssueForm, setActiveTab, tools, copyKeySecret, setLiveProbeKey, setAuditViewMode, openEditForm, runRotate, canRevoke, runRevoke } = model;
  const ledger = (
    <section className="mcp-card mcp-ledger" aria-label="密钥台账">
      <div className="mcp-card-head">
        <span className="mcp-card-title">密钥台账</span>
        <span className="mcp-card-note">{filteredKeys.length}/{keys.length}</span>
        {canExportProd ? (
          <Button size="small" loading={issuingExportToken} onClick={() => void issueMcpExportToken()}>
            生产导出令牌
          </Button>
        ) : null}
      </div>
      {canExportProd && mcpExportToken ? (
        <KeyValueList
          columns={1}
          density="compact"
          bordered
          ariaLabel="生产导出令牌"
          items={[
            {
              key: 'exportToken',
              label: 'exportToken（120s 一次性令牌）',
              span: 'full',
              mono: true,
              value: (
                <Space size={6} wrap>
                  <code className="mcp-cell-mono">{mcpExportToken}</code>
                  <CopyButton
                    type="link"
                    size="small"
                    label="复制 MCP 生产导出令牌"
                    subject="MCP 生产导出令牌"
                    text="复制"
                    value={mcpExportToken}
                    preview={false}
                  />
                </Space>
              ),
              hint: (
                <>
                  120 秒内一次性、用掉即失效；只放宽 <code>dbx-config</code> 的生产行（导出仍只含坐标、
                  不含密码，生产行在 DBX 侧只读）。它<b>不是</b> MCP key——别和 key 明文混用。
                </>
              ),
            },
          ]}
        />
      ) : null}
      {nearLimitOnly ? (
        <p className="mcp-note mcp-note-tight">
          正在只看「即将耗尽」的 {kpi.nearLimit} 把。
          <button type="button" className="mcp-link-button" onClick={() => setNearLimitOnly(false)}>
            取消这个筛选
          </button>
        </p>
      ) : null}
      <div className="mcp-filter-row">
        {/* 2026-11-19 实测无障碍树：这一行的 1 个搜索框 + 2 个下拉**都没有可访问名**
            （下拉是 antd 的 `role=combobox` 内层 input，读屏只念「组合框，空白」）。
            这里补 aria-label——它们三个都没有可见 label，只有占位或当前值。 */}
        <SearchInput
          value={keyKeyword}
          onChange={setKeyKeyword}
          ariaLabel="按名称、前缀或归属搜索密钥"
          placeholder="搜索名称 / 前缀 / 归属"
          width="100%"
          marginBottom={0}
          wrapperStyle={{ display: 'contents' }}
        />
        <Select
          size="small"
          aria-label="按状态筛选密钥"
          value={keyStatusFilter}
          onChange={(value) => setKeyStatusFilter(value)}
          options={[
            { value: 'all', label: '全部状态' },
            { value: 'active', label: '启用' },
            { value: 'revoked', label: '已撤销' },
          ]}
        />
        <Select
          size="small"
          aria-label="密钥排序方式"
          value={keySort}
          onChange={(value) => setKeySort(value)}
          options={[
            { value: 'created', label: '按创建时间' },
            { value: 'lastUsed', label: '按最近使用' },
            { value: 'today', label: '按今日请求' },
            { value: 'name', label: '按名称' },
          ]}
        />
        {/* 筛选态常驻出口：有任一筛选就出现，不必先过滤到 0 条才找得到清除入口。 */}
        {keyKeyword.trim() || keyStatusFilter !== 'all' || nearLimitOnly ? (
          <ResetFiltersButton
            variant="quiet"
            onClick={() => { setKeyKeyword(''); setKeyStatusFilter('all'); setNearLimitOnly(false); }}
          />
        ) : null}
      </div>
      {!keysLoading && keysDenied ? (
        <EmptyState
          description="无密钥台账查看权限"
          hint="需要 infra:mcp:overview。授权在宿主的角色模型里做；若宿主权限表里没有这一行，先建权限点再授。"
        />
      ) : !keysLoading && keysDisabled ? (
        <EmptyState
          description="密钥面板未启用"
          hint="接口 404：需在宿主置 infrastructure.mcp.enabled=true。"
        />
      ) : (
        <div className="mcp-key-list">
          <ConsoleTable<McpKeyRecord>
            tableId="mcp|keys"
            density="compact"
            rowKey="id"
            data={filteredKeys}
            loading={keysLoading}
            loadError={!keysLoading && keysFailed && !keysDenied && !keysDisabled
              ? { title: '密钥台账未加载', description: keysFailed, onRetry: () => void loadKeys() }
              : null}
            storageKey="infra.mcp.keyColWidths.v2"
            search="hotkey"
            scroll={{ x: 960 }}
            pagination={{
              pageSize: 20,
              pageSizeOptions: [20, 50, 100],
              showSizeChanger: true,
              visibility: 'overflow',
            }}
            findTextOf={(key) => [
              key.name, key.prefix, key.role, key.owner,
              key.allowWrite ? '可写' : '', ...key.allowedTools,
            ].map((v) => String(v ?? '')).join(' ')}
            activeRowKey={selectedKeyId}
            onRowActivate={(record) => setSelectedKeyId(record.id)}
            rowClassName={(record) => (selectedKeyId === record.id ? 'mcp-key-row-picked' : '')}
            emptyText={keys.length === 0 ? (
              <EmptyState
                description="还没有任何 key"
                hint="任何请求都会 401（fail-closed）。yaml 里声明的 bootstrap key 也会出现在台账里，所以「台账为空」意味着这个端点当前谁都认证不了。"
              >
                {canIssue ? (
                  <>
                    <Button type="primary" size="small" icon={<SafetyCertificateOutlined />} onClick={openIssueForm}>
                      签发第一把 key
                    </Button>
                    <Button size="small" onClick={() => setActiveTab('clients')}>先看客户端怎么接</Button>
                  </>
                ) : (
                  <span className="mcp-note">
                    签发需要 <code>{ISSUE_PERMISSION}</code> 权限：请联系持有该权限的管理员，
                    或让其在 04 密钥页为你签发一把只读 key。
                  </span>
                )}
              </EmptyState>
            ) : (
              <EmptyState
                compact
                description={<>没有符合当前条件的密钥（共 {keys.length} 把）。</>}
              >
                <ResetFiltersButton
                  size="small"
                  onClick={() => { setKeyKeyword(''); setKeyStatusFilter('all'); setNearLimitOnly(false); }}
                />
              </EmptyState>
            )}
            columns={[
              {
                key: 'name',
                widthKey: 'mcp|keys|name',
                title: '名称 · 前缀',
                width: 260,
                ellipsis: true,
                sortKind: 'text',
                sortValue: (key) => key.name || '',
                render: (_, key) => (
                  <span className="mcp-key-cell-name">
                    <button
                      type="button"
                      className="mcp-key-name-button"
                      aria-pressed={selectedKeyId === key.id}
                      title={`${key.name || '（未命名）'}（${key.owner}）`}
                      onClick={(event) => { event.stopPropagation(); setSelectedKeyId(key.id); }}
                    >
                      {key.name || '（未命名）'}
                    </button>
                    <span className="mcp-cell-mono">{key.prefix || '—'}</span>
                    {key.prefix ? (
                      <CopyButton
                        size="small"
                        value={key.prefix}
                        label={`复制前缀 ${key.prefix}`}
                        subject="前缀"
                        stopPropagation
                      />
                    ) : null}
                  </span>
                ),
              },
              {
                key: 'status',
                widthKey: 'mcp|keys|status',
                title: '状态',
                width: 120,
                sortKind: 'status',
                sortValue: (key) => keyStatus(key).label,
                render: (_, key) => {
                  const status = keyStatus(key);
                  return (
                    <span>
                      <SemanticTag tone={status.tone}>{status.label}</SemanticTag>
                      {credentialScopeFlag(key.credentialScope)}
                    </span>
                  );
                },
              },
              {
                key: 'role',
                widthKey: 'mcp|keys|role',
                title: '角色',
                width: 110,
                sortKind: 'text',
                render: (_, key) => (
                  <SemanticTag tone="neutral" title={`签发时指定的宿主角色 ${key.role}：工具执行期的权限裁决按这个角色走`}>
                    {key.role}
                  </SemanticTag>
                ),
              },
              {
                key: 'write',
                widthKey: 'mcp|keys|write',
                title: '可写',
                width: 80,
                sortKind: 'status',
                sortValue: (key) => (key.allowWrite ? 1 : 0),
                render: (_, key) => (key.allowWrite
                  ? <SemanticTag tone="warning">可写</SemanticTag>
                  : <span className="mcp-muted">—</span>),
              },
              {
                key: 'tools',
                widthKey: 'mcp|keys|tools',
                title: '工具',
                width: 76,
                align: 'right',
                sortKind: 'number',
                sortValue: (key) => key.allowedTools.length || tools.length,
                render: (_, key) => key.allowedTools.length || tools.length,
              },
              {
                key: 'lastUsedAt',
                widthKey: 'mcp|keys|lastUsedAt',
                title: '最近使用',
                width: 160,
                sortKind: 'time',
                sortValue: (key) => key.lastUsedAt ?? 0,
                render: (_, key) => <span className="mcp-cell-mono">{formatEpoch(key.lastUsedAt)}</span>,
              },
              {
                key: 'actions',
                widthKey: 'mcp|keys|actions',
                title: '操作',
                width: 260,
                searchable: false,
                resizable: false,
                render: (_, key) => (
                  <span className="mcp-key-row-actions">
                    <CopyButton
                      type="link"
                      size="small"
                      label={`复制「${key.name}」的完整 key`}
                      text="复制 key"
                      stopPropagation
                      onCopy={() => void copyKeySecret(key)}
                    />
                    {key.enabled && !key.revoked && !key.expired ? (
                      <button
                        type="button"
                        className="mcp-link-button"
                        onClick={(event) => { event.stopPropagation(); setLiveProbeKey(key); }}
                      >
                        在线试调
                      </button>
                    ) : null}
                    <button
                      type="button"
                      className="mcp-link-button"
                      onClick={(event) => { event.stopPropagation(); setSelectedKeyId(key.id); setActiveTab('audit'); setAuditViewMode('mcp'); }}
                    >
                      审计
                    </button>
                    {canIssue ? (
                      <button type="button" className="mcp-link-button" onClick={(event) => { event.stopPropagation(); openEditForm(key); }}>
                        编辑
                      </button>
                    ) : null}
                    {canIssue ? (
                      <button type="button" className="mcp-link-button" onClick={(event) => { event.stopPropagation(); runRotate(key); }}>
                        轮换
                      </button>
                    ) : null}
                    {canRevoke ? (
                      <button type="button" className="mcp-link-button is-danger" onClick={(event) => { event.stopPropagation(); runRevoke(key); }}>
                        撤销
                      </button>
                    ) : null}
                  </span>
                ),
              },
            ]}
          />
        </div>
      )}
    </section>
  );
  return ledger;
}
