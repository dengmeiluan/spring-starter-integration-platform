import {
BarChartOutlined,
DownloadOutlined,
InfoCircleOutlined,
ReloadOutlined
} from '@ant-design/icons';
import {
Button,
Dropdown,
Segmented,
Select,
Switch,
Tooltip
} from 'antd';
import React from 'react';
import {
type McpCallHourSummary,
type McpCallKeySummary,
type McpCallRow,
type McpCallToolSummary
} from '../../api/mcp';
import { CodeBlock } from '../../components/console/CodeBlock';
import { ResetFiltersButton } from '../../components/console/ResetFiltersButton';
import { ConsoleDrawer } from '../../components/ConsoleDrawer';
import { CopyButton } from '../../components/CopyButton';
import { EmptyState } from '../../components/EmptyState';
import { KeyValueList } from '../../components/KeyValueList';
import { ReadoutBand } from '../../components/ReadoutBand';
import { SearchInput } from '../../components/SearchInput';
import SemanticTag,{ DraftBadge } from '../../components/SemanticTag';
import { ConsoleTable,type ConsoleSortState } from '../../components/table/ConsoleTable';
import { UnifiedSecurityAuditPanel } from '../../features/audit/UnifiedSecurityAuditPanel';
import { formatDuration,utcHourMinute } from '../../utils/datetime.ts';
import { copyWithToast } from '../../utils/manualCopy';
import { AUDIT_SORT_KEYS,AuditSortBy,CALLS_PAGE_SIZE,argLinksFor,callSource,credentialScopeFlag,describeCallsSource,formatEpoch,renderArgsDigest } from './mcpAccessModel';
import { McpAuditTab } from './McpAuditTab';
import type { McpWorkbenchModel } from './useMcpWorkbench';

export function McpCallAuditWorkbench({ model }: { model: McpWorkbenchModel }) {
  const { openResourcesFromAudit, openConfigCenterFromAudit, openConnectionsFromAudit, callKeyOf, replayCallFromAudit, locateKeyFromLedger, filteredCalls, selectedKeyId, keys, callsSource, callsByKey, callsByTool, callsByHour, auditViewMode, setAuditViewMode, activeTab, usageTrend, usageTrendLoading, loadUsageTrend, callsLoading, callsLoaded, callsScanned, callFilterActive, callsTruncated, calls, callsRetentionDays, callsFailed, callsLimit, callsLoadingMore, loadMoreCalls, setAuditAnalyticsOpen, callFiltersDraft, setCallKeyword, setCallWindow, setCallStatus, setCallMinMs, setCallSort, setCallPage, setSelectedKeyId, loadCalls, callKeyword, callWindow, callStatus, callMinMs, liveEnabled, setLiveEnabled, exportCalls, exportingCalls, copyAuditDigest, callsDenied, callsDisabled, sortedCalls, callSort, expandedCall, callPage, callPageSize, setCallPageSize, scrollAuditTableToTop, setExpandedCall, pendingStageFocus, setSelectedTool, setSelectedAction, setActiveTab, setToolCatalogTab, auditAnalyticsOpen, auditAnalyticsTab, setAuditAnalyticsTab, stageRef, jumpToAudit } = model;
  const renderCallDetail = (call: McpCallRow, index: number) => {
    const argLinks = argLinksFor(call.tool, call.argsDigest ?? '');
    const openArgLink = argLinks?.target === 'resources'
      ? openResourcesFromAudit
      : argLinks?.target === 'config'
        ? (dataId: string) => openConfigCenterFromAudit(dataId, argLinks?.configNs, argLinks?.configGroup)
        : openConnectionsFromAudit;
    const argLinkLabel = argLinks?.target === 'resources'
      ? '在资源中心检索'
      : argLinks?.target === 'config'
        ? '在配置中心检索'
        : '在连接中心检索';
    return (
      <div className="mcp-audit-detail" id={`mcp-call-detail-${callKeyOf(call, index)}`}>
        <KeyValueList
          columns={2}
          density="compact"
          ariaLabel="调用留档详情"
          items={[
            { key: 'requestId', label: 'requestId', value: call.requestId || '—', mono: true, copyText: call.requestId || null, copyLabel: '复制 requestId' },
            { key: 'source', label: '来源', value: callSource(call) },
            { key: 'transport', label: 'transport', value: call.transport || '—', mono: true },
            { key: 'origin', label: 'origin', value: call.origin || '—', mono: true },
            { key: 'http', label: 'HTTP', value: call.http || '—', mono: true },
            { key: 'host', label: '主机', value: call.remoteIp || call.ip || '—', mono: true },
            { key: 'ua', label: 'UA', value: call.ua || '—', mono: true, span: 'full' },
          ]}
        />
        {call.argsDigest ? (
          <>
            <div className="mcp-actions-row">
              <span className="mcp-field-label">调用参数（服务端已打码，敏感值为 ***）</span>
              <CopyButton
                type="default"
                size="small"
                label="复制调用参数"
                subject="调用参数"
                text="复制参数"
                value={call.argsDigest || ''}
              />
              {call.method === 'tools/call' && call.tool ? (
                <Button
                  size="small"
                  title="带留档参数去 02 工具目录：打码值（***）需在那边补真值，再复制重放命令"
                  onClick={(event) => { event.stopPropagation(); replayCallFromAudit(call); }}
                >
                  带参重试
                </Button>
              ) : null}
            </div>
            <CodeBlock>{renderArgsDigest(call.argsDigest, argLinks?.values ?? [], openArgLink, argLinkLabel)}</CodeBlock>
          </>
        ) : null}
        <div className="mcp-actions-row">
          <CopyButton
            type="default"
            size="small"
            label="复制排障包"
            subject="排障包"
            text="复制排障包"
            value={[
              `requestId: ${call.requestId || '—'}`,
              `time: ${formatEpoch(call.at)}`,
              `key: ${call.keyName || '—'} (${call.keyId || '—'})`,
              `method: ${call.method || '—'}`,
              `tool: ${call.tool || '—'}`,
              `ok: ${call.ok}`,
              `ms: ${call.ms}`,
              `transport: ${call.transport || '—'}`,
              `ip: ${call.ip || '—'}`,
              `remoteIp: ${call.remoteIp || '—'}`,
              `ua: ${call.ua || '—'}`,
            ].join('\n')}
          />
          <CopyButton
            type="default"
            size="small"
            label="复制整条 JSON"
            text="复制整条 JSON"
            onCopy={() => void copyWithToast(JSON.stringify(call, null, 2), '整条 JSON')}
          />
          <Button
            size="small"
            disabled={!call.keyId}
            title={call.keyId ? undefined : '这条留档没有 keyId（早期记录或未认证调用），无法定位'}
            onClick={() => locateKeyFromLedger(call.keyId || '', call.keyName)}
          >
            定位密钥
          </Button>
        </div>
      </div>
    );
  };

  /**
   * 在展开按钮之间用 ↑/↓ 跳行。
   *
   * <p>50 行表格里，键盘用户要展开第 40 行只能 Tab 40 次——展开按钮本身可达（有 aria-expanded），
   * 但「可达」不等于「可用」。↑/↓ 是表格类控件的既有习惯（与 §grid 惯例同源），
   * Home/End 直达首末行。行本身仍不可聚焦：role="table" 的行不该是 Tab 停靠点。
   */
  const onAuditExpanderKeyDown = (event: React.KeyboardEvent<HTMLButtonElement>) => {
    const keys = ['ArrowDown', 'ArrowUp', 'Home', 'End'];
    if (!keys.includes(event.key)) {
      return;
    }
    const table = event.currentTarget.closest('[data-console-table="mcp|audit"]');
    const expanders = table ? Array.from(table.querySelectorAll<HTMLButtonElement>('.mcp-audit-expander')) : [];
    const current = expanders.indexOf(event.currentTarget);
    if (current < 0) {
      return;
    }
    const next = event.key === 'ArrowDown' ? Math.min(current + 1, expanders.length - 1)
      : event.key === 'ArrowUp' ? Math.max(current - 1, 0)
        : event.key === 'Home' ? 0
          : expanders.length - 1;
    if (next === current) {
      return;
    }
    event.preventDefault();
    expanders[next]?.focus();
  };

  const renderAudit = () => {
    const failed = filteredCalls.filter((call) => !call.ok).length;
    const successRate = filteredCalls.length ? Math.round(((filteredCalls.length - failed) / filteredCalls.length) * 100) : null;
    const ips = new Set(filteredCalls.map((call) => call.ip || call.remoteIp).filter(Boolean)).size;
    const last = filteredCalls.reduce((max, call) => Math.max(max, call.at ?? 0), 0);
    // R55（2026-11-19 用户实报「下拉和列表的名字看不全」）：选中 key 在收窄的 Select 里
    // 会被截断，Tooltip 需要完整 `name（prefix）`；未选中（全部 key）给空串——antd 对空
    // title 不弹 tooltip，不给空串会把「全部 key」也裹出个无意义的悬浮框。
    const selectedKeyRow = selectedKeyId ? keys.find((key) => key.id === selectedKeyId) : undefined;
    const selectedKeyFullLabel = selectedKeyRow ? `${selectedKeyRow.name}（${selectedKeyRow.prefix}）` : '';
    const sourceMeta = describeCallsSource(callsSource);
    const hasAnalytics = callsByKey.length > 0 || callsByTool.length > 0 || callsByHour.length > 0;
    return (
      <div className="mcp-stage-body">
        <div className="mcp-subtab-bar">
          <Segmented<'unified' | 'mcp'>
            size="small"
            aria-label="切换安全审计视图"
            value={auditViewMode}
            onChange={(next) => setAuditViewMode(next)}
            options={[
              { value: 'unified', label: '统一安全审计（页面 + MCP）' },
              { value: 'mcp', label: 'MCP 协议明细' },
            ]}
          />
        </div>
        {auditViewMode === 'unified' ? (
          <UnifiedSecurityAuditPanel active={activeTab === 'audit' && auditViewMode === 'unified'} />
        ) : (
          <>
        <McpAuditTab
          trend={usageTrend}
          loading={usageTrendLoading}
          selectedKeyName={selectedKeyRow?.name ?? null}
          onRefresh={() => void loadUsageTrend(selectedKeyId)}
        />
        {/* 筛选一改，视觉上 KPI 数字会跳，但读屏用户听不到——用礼貌级播报补上。
            播报里带上「扫描了多少条」：只说「命中 0 条」会被听成「没有调用过」。 */}
        <span className="mcp-sr-only" aria-live="polite" aria-atomic="true">
          {callsLoading
            ? '正在读取调用留档'
            // 2026-11-19：失败态原来掉进「筛选结果 0 条」——那是把「没读到」画成「没有」。
            : !callsLoaded
              ? '调用留档未加载，读不到条数'
              : `筛选结果 ${filteredCalls.length} 条，扫描 ${callsScanned} 条`}
        </span>
        <ReadoutBand
          compact
          ariaLabel="调用审计读数"
          items={[
            {
              key: 'count',
              value: callsLoaded ? filteredCalls.length : '—',
              label: callFilterActive
                ? (callsTruncated && calls.length > 0 ? `命中 · 已加载 ${calls.length} 条内` : `命中 · 共 ${calls.length} 条`)
                : (callsTruncated && calls.length > 0 ? `最近 ${calls.length} 条 · 可能还有更多` : `调用 · 保留 ${callsRetentionDays} 天`),
            },
            { key: 'failed', value: callsLoaded ? failed : '—', label: '失败', tone: failed > 0 ? 'warn' : 'default' },
            { key: 'rate', value: successRate === null ? '—' : `${successRate}%`, label: '成功率' },
            { key: 'ips', value: callsLoaded ? ips : '—', label: '来源 IP' },
            { key: 'last', value: last ? formatEpoch(last) : '—', label: '最近调用', textual: true },
          ]}
          scope={(
            <div className="mcp-audit-kpi-actions">
              {!callsLoading && !callsFailed && callsTruncated && calls.length > 0 ? (
                <Tooltip
                  title={`仅显示最近 ${calls.length} 条（本次取回上限 ${callsLimit ?? CALLS_PAGE_SIZE}）：更早的留档可能没取回来`}
                >
                  <Button
                    size="small"
                    loading={callsLoadingMore}
                    onClick={() => void loadMoreCalls()}
                  >
                    加载更早的 {CALLS_PAGE_SIZE} 条
                  </Button>
                </Tooltip>
              ) : null}
              <Button
                size="small"
                icon={<BarChartOutlined />}
                disabled={!hasAnalytics}
                onClick={() => setAuditAnalyticsOpen(true)}
              >
                聚合分析（按 Key / 工具 / 小时）
              </Button>
              <Tooltip title={`数据口径：${sourceMeta.label}——${sourceMeta.hint}`}>
                <span className="infra-heading-info" tabIndex={0} role="note" aria-label="MCP 调用留档口径说明">
                  <InfoCircleOutlined /> {sourceMeta.label}
                </span>
              </Tooltip>
            </div>
          )}
        />
        {/* 刀2（2026-11-19 用户实报「布局调整」）：这一行 10+ 控件平铺 flex-wrap，
            窄档折三四行时筛选项与操作项交错（「时间窗 | 刷新」混在一行），语义分组被打散。
            分两簇各自内聚换行：簇A「筛选」（收窄看什么）与簇B「操作」（对这一屏做什么），
            簇间竖分隔线 + 加大 gap（见 mcp-filter-cluster）；role="group" 让读屏按组感知。 */}
        <div className="mcp-filter-row mcp-filter-row-wide">
          <div className="mcp-filter-cluster" role="group" aria-label="筛选">
            {/* 草稿徽标（2026-11-19）：确实恢复了非默认草稿才出现；✕ 丢弃恢复的现场、
                回到默认（清稿动作归页面——徽标纯展示，不持有状态）。keyId 变了要重拉，
                与 key 下拉 onChange 同一条链路。 */}
            <DraftBadge
              restored={callFiltersDraft.restored}
              onClear={() => {
                callFiltersDraft.clearRestored();
                setCallKeyword('');
                setCallWindow('all');
                setCallStatus('all');
                setCallMinMs(0);
                // 排序并入草稿后，「丢弃恢复的现场」也包含回到默认序（数据面返回序）
                setCallSort(null);
                setCallPage(1);
                if (selectedKeyId) {
                  setSelectedKeyId(null);
                  void loadCalls(undefined);
                }
              }}
            />
            <SearchInput
              value={callKeyword}
              onChange={(next) => { setCallKeyword(next); setCallPage(1); }}
              ariaLabel="按工具、方法、IP 或 requestId 过滤调用留档"
              placeholder="工具/方法/IP/请求ID"
              width={180}
              marginBottom={0}
              wrapperStyle={{ display: 'contents' }}
            />
            {/* R55（2026-11-19 用户实报）：key 多时这个下拉翻页找 key 很费——加 showSearch
                可检索；optionFilterProp="label" 让检索同时命中 name 与 prefix（label 本就
                是两者拼接，antd 默认过滤忽略大小写）。选中态在收窄宽度里被截断，外层
                Tooltip 给完整名；未选中时 title 为空串不弹（见 renderAudit 顶部的派生）。 */}
            <Tooltip title={selectedKeyFullLabel}>
              <Select
                size="small"
                aria-label="按密钥筛选调用留档"
                showSearch
                optionFilterProp="label"
                value={selectedKeyId ?? ''}
                onChange={(value) => { setSelectedKeyId(value || null); void loadCalls(value || undefined); }}
                options={[
                  { value: '', label: '全部 key' },
                  // 2026-11-20 用户实报「下拉信息看不全」收尾：下拉默认与触发器同宽，长 key 名
                  // 在 option 里被 antd textEllipsis 截断且悬停无全文——option 挂 title 给全文，
                  // 弹层宽度放开（popupMatchSelectWidth=false，选中态的全文已由外层 Tooltip 承担）。
                  ...keys.map((key) => {
                    const label = `${key.name}（${key.prefix}）`;
                    return { value: key.id, label, title: label };
                  }),
                ]}
                popupMatchSelectWidth={false}
              />
            </Tooltip>
            <Select<'all' | '1h' | '24h' | '7d'>
              size="small"
              aria-label="按时间窗筛选调用留档"
              value={callWindow}
              onChange={(value) => { setCallWindow(value); setCallPage(1); }}
              options={[
                { value: 'all', label: '全部时间' },
                { value: '1h', label: '近 1 小时' },
                { value: '24h', label: '近 24 小时' },
                { value: '7d', label: '近 7 天' },
              ]}
            />
            <Select<'all' | 'ok' | 'fail'>
              size="small"
              aria-label="按结果状态筛选调用留档"
              value={callStatus}
              onChange={(value) => { setCallStatus(value); setCallPage(1); }}
              options={[
                { value: 'all', label: '全部状态' },
                { value: 'ok', label: '成功' },
                { value: 'fail', label: '失败' },
              ]}
            />
            <Select<number>
              size="small"
              aria-label="按耗时筛选调用留档"
              value={callMinMs}
              onChange={(value) => { setCallMinMs(value); setCallPage(1); }}
              options={[
                { value: 0, label: '全部耗时' },
                { value: 200, label: '≥200ms' },
                { value: 500, label: '≥500ms' },
                { value: 1000, label: '≥1000ms' },
              ]}
            />
            {callFilterActive ? (
              <ResetFiltersButton
                variant="quiet"
                onClick={() => {
                  setCallKeyword(''); setCallWindow('all'); setCallStatus('all'); setCallMinMs(0); setCallPage(1);
                  setCallSort(null);
                  // 按 key 收窄也是筛选：此前只复位四格下拉，key 过滤残留且按钮因
                  // selectedKeyId 计入 active 而持续可见，用户以为清空了其实还在看一把 key。
                  if (selectedKeyId) { setSelectedKeyId(null); void loadCalls(undefined); }
                }}
              />
            ) : null}
          </div>
          <div className="mcp-filter-cluster" role="group" aria-label="操作">
            <span className="mcp-live-toggle">
              实时
              {/* 「实时」是旁边的文字，不是这个开关的名字——实测无障碍树里它是「开关，空白」。
                  关掉的作用与打开不一样（停止自动刷新），名字里要说清频率。 */}
              <Switch
                size="small"
                aria-label="每 10 秒自动刷新调用留档"
                checked={liveEnabled}
                onChange={setLiveEnabled}
              />
              <span className="mcp-muted">10s</span>
            </span>
            {/* 导出走后端渲染：面板只加载窗口内留档，前端拼 CSV 只能导出「已加载的部分」，
                而导出的典型用途恰恰是「把一段时间的账交给别人」。 */}
            {/* 两种导出：明细（一行一条调用）与汇总（按 key + 按工具）。
                汇总绝不塞进明细文件开头——CSV 没有注释行，前言会被当成数据让列全部错位。 */}
            <Dropdown
              trigger={['click']}
              menu={{
                items: [
                  { key: 'detail', label: '导出明细 CSV' },
                  { key: 'summary', label: '导出汇总 CSV（按 key / 工具 / 小时）' },
                ],
                onClick: ({ key }) => void exportCalls(key === 'summary' ? 'summary' : 'detail'),
              }}
            >
              <Button size="small" icon={<DownloadOutlined />} loading={exportingCalls}>
                导出 CSV
              </Button>
            </Dropdown>
            <CopyButton
              type="default"
              size="small"
              label="复制调用摘要"
              text="复制摘要"
              onCopy={() => void copyAuditDigest()}
            />
            <Button size="small" icon={<ReloadOutlined />} onClick={() => void loadCalls(selectedKeyId ?? undefined)}>刷新</Button>
          </div>
        </div>

        {!callsLoading && callsDenied ? (
          <EmptyState
            description="无调用留档查看权限"
            hint="需要 infra:mcp:overview。授权在宿主的角色模型里做；若宿主权限表里没有这一行，先建权限点再授。"
          />
        ) : !callsLoading && callsDisabled ? (
          <EmptyState
            description="调用留档不可用"
            hint="接口 404：需在宿主置 infrastructure.mcp.enabled=true。"
          />
        ) : (
          <ConsoleTable<McpCallRow>
            tableId="mcp|audit"
            density="compact"
            scroll={{ x: 980 }}
            rowKey={(call, index) => callKeyOf(call, index)}
            storageKey="infra.mcp.auditColWidths.v2"
            data={sortedCalls}
            loading={callsLoading}
            loadError={!callsLoading && callsFailed && !callsDenied && !callsDisabled
              ? { title: '调用留档未加载', description: callsFailed, onRetry: () => void loadCalls(selectedKeyId ?? undefined) }
              : null}
            search="hotkey"
            findTextOf={(call) => [
              formatEpoch(call.at), call.keyName, call.keyId, call.method, call.tool,
              call.ok ? '成功' : '失败', callSource(call), call.ip, call.remoteIp,
              call.ua, call.http, call.requestId,
            ].map((value) => String(value ?? '')).join(' ')}
            sort={{
              value: callSort ? { key: callSort.by, direction: callSort.dir } : null,
              onChange: (next: ConsoleSortState | null) => {
                if (next && (AUDIT_SORT_KEYS as readonly string[]).includes(next.key)) {
                  setCallSort({ by: next.key as AuditSortBy, dir: next.direction });
                } else {
                  setCallSort(null);
                }
                setCallPage(1);
              },
            }}
            expandable={{
              expandedRowKeys: expandedCall ? [expandedCall] : [],
              expandedRowRender: (call: McpCallRow, index: number) => renderCallDetail(call, index),
              expandIcon: () => null,
              expandRowByClick: false,
            }}
            rowClassName={(call, index) => (expandedCall === callKeyOf(call, index) ? 'is-expanded' : '')}
            pagination={{
              page: callPage,
              pageSize: callPageSize,
              pageSizeOptions: [20, 50, 100],
              showSizeChanger: true,
              visibility: 'overflow',
              className: 'mcp-actions-row mcp-pager',
              summary: (() => {
                const totalPages = Math.max(1, Math.ceil(sortedCalls.length / callPageSize));
                return `共 ${sortedCalls.length} 条 · 第 ${Math.min(callPage, totalPages)}/${totalPages} 页 · 每页 ${callPageSize} 条`;
              })(),
              onChange: (page, nextPageSize) => {
                if (nextPageSize !== callPageSize) {
                  setCallPageSize(nextPageSize);
                  setCallPage(1);
                } else {
                  setCallPage(page);
                }
                scrollAuditTableToTop();
              },
            }}
            emptyText={callsScanned > 0 ? (
              <EmptyState
                description="当前筛选没有命中"
                hint={(
                  <>
                    扫描了 {callsScanned} 条留档，没有符合条件的一条
                    {callsTruncated
                      ? '（只扫到已加载的这一页，更早的还没取回来——可先「加载更早」再筛）'
                      : ''}。
                  </>
                )}
              >
                <ResetFiltersButton
                  size="small"
                  onClick={() => {
                    setCallKeyword(''); setCallWindow('all'); setCallStatus('all'); setCallMinMs(0); setCallPage(1);
                    setCallSort(null);
                    if (selectedKeyId) { setSelectedKeyId(null); void loadCalls(undefined); }
                  }}
                />
              </EmptyState>
            ) : (
              <EmptyState
                description="还没有调用留档"
                hint="任何客户端都还没调过这个端点。留档按调用一条一条记，「空」不等于「端点坏了」——先去 01 跑一次体检，或按 03 配一个客户端发一次请求。"
              />
            )}
            columns={[
              {
                key: 'at',
                widthKey: 'mcp|audit|at',
                title: '时间',
                width: 120,
                sortKind: 'time',
                render: (_: unknown, call: McpCallRow, index: number) => {
                  const rowKey = callKeyOf(call, index);
                  const expanded = expandedCall === rowKey;
                  return (
                    <span className="mcp-cell-mono" title={formatEpoch(call.at)}>
                      <button
                        type="button"
                        className={`mcp-audit-expander${expanded ? ' is-open' : ''}`}
                        aria-expanded={expanded}
                        aria-controls={`mcp-call-detail-${rowKey}`}
                        title={expanded ? '收起排障包（↑/↓ 换行）' : '展开排障包（↑/↓ 换行）'}
                        onClick={(event) => { event.stopPropagation(); setExpandedCall(expanded ? null : rowKey); }}
                        onKeyDown={onAuditExpanderKeyDown}
                      >
                        {formatEpoch(call.at)}
                      </button>
                    </span>
                  );
                },
              },
              {
                key: 'key',
                widthKey: 'mcp|audit|key',
                title: 'KEY',
                width: 110,
                ellipsis: true,
                sortKind: 'text',
                render: (_: unknown, call: McpCallRow) => (
                  <span>
                    {call.keyName ? <span title={call.keyName}>{call.keyName}</span> : '—'}
                    {credentialScopeFlag(call.credentialScope)}
                    {call.keyId ? (
                      <button
                        type="button"
                        className="mcp-link-button"
                        title={`${call.keyId}（点击去 04 密钥选中这把 key）`}
                        onClick={(event) => { event.stopPropagation(); locateKeyFromLedger(call.keyId || '', call.keyName); }}
                      >
                        {call.keyId}
                      </button>
                    ) : null}
                  </span>
                ),
              },
              {
                key: 'tool',
                widthKey: 'mcp|audit|tool',
                title: '方法·工具',
                width: 140,
                ellipsis: true,
                sortKind: 'text',
                render: (_: unknown, call: McpCallRow) => (
                  <span title={[call.method, call.tool].filter(Boolean).join(' ')}>
                    {call.method || '—'}
                    {call.tool && call.tool !== call.method ? (
                      <button
                        type="button"
                        className="mcp-link-button"
                        title={`${call.tool}（点击去 02 工具目录看这个工具）`}
                        onClick={(event) => {
                          event.stopPropagation();
                          pendingStageFocus.current = true;
                          setSelectedTool(call.tool || '');
                          setSelectedAction(null);
                          setActiveTab('tools');
                          setToolCatalogTab('tools');
                        }}
                      >
                        {call.tool}
                      </button>
                    ) : null}
                  </span>
                ),
              },
              {
                key: 'ok',
                widthKey: 'mcp|audit|ok',
                title: '状态',
                width: 64,
                sortKind: 'status',
                render: (_: unknown, call: McpCallRow) => (
                  <SemanticTag tone={call.ok ? 'success' : 'warning'}>{call.ok ? '成功' : '失败'}</SemanticTag>
                ),
              },
              {
                key: 'source',
                widthKey: 'mcp|audit|source',
                title: '来源',
                width: 64,
                ellipsis: true,
                render: (_: unknown, call: McpCallRow) => (
                  <span title="按 transport 判断；缺失时按 origin 回退推断">{callSource(call)}</span>
                ),
              },
              {
                key: 'ip',
                widthKey: 'mcp|audit|ip',
                title: 'IP·主机',
                width: 110,
                ellipsis: true,
                render: (_: unknown, call: McpCallRow) => (
                  <span title={[call.ip, call.remoteIp && call.remoteIp !== call.ip ? `remoteIp ${call.remoteIp}` : ''].filter(Boolean).join(' · ')}>
                    {call.ip || call.remoteIp || '—'}
                    {call.remoteIp && call.remoteIp !== call.ip
                      ? <em className="mcp-muted">remoteIp {call.remoteIp}</em>
                      : null}
                  </span>
                ),
              },
              {
                key: 'ua',
                widthKey: 'mcp|audit|ua',
                title: 'UA·HTTP',
                width: 120,
                ellipsis: true,
                render: (_: unknown, call: McpCallRow) => (
                  <span title={[call.ua, call.http].filter(Boolean).join(' · ')}>
                    {call.ua || '—'}{call.http ? <em className="mcp-muted">{call.http}</em> : null}
                  </span>
                ),
              },
              {
                key: 'ms',
                widthKey: 'mcp|audit|ms',
                title: '耗时',
                width: 64,
                sortKind: 'number',
                render: (_: unknown, call: McpCallRow) => <span className="mcp-cell-mono">{formatDuration(call.ms)}</span>,
              },
              {
                key: 'requestId',
                widthKey: 'mcp|audit|requestId',
                title: 'requestId',
                width: 110,
                ellipsis: true,
                render: (_: unknown, call: McpCallRow) => (
                  call.requestId ? (
                    <span className="mcp-key-cell-name">
                      <span className="mcp-cell-mono" title={call.requestId}>{call.requestId}</span>
                      <CopyButton
                        size="small"
                        value={call.requestId}
                        label={`复制 requestId ${call.requestId}`}
                        subject="requestId"
                        stopPropagation
                      />
                    </span>
                  ) : <span className="mcp-muted">—</span>
                ),
              },
            ]}
          />
        )}

        <ConsoleDrawer
          open={auditAnalyticsOpen}
          onClose={() => setAuditAnalyticsOpen(false)}
          storageKey="infra.mcp.auditAnalyticsDrawer.width.v1"
          defaultWidth="min(860px, 100vw)"
          title="MCP 调用聚合分析"
        >
          <div className="mcp-analytics-body">
            <div className="mcp-analytics-head">
              <Segmented<'key' | 'tool' | 'hour'>
                size="small"
                aria-label="切换聚合分析维度"
                value={auditAnalyticsTab}
                onChange={(next) => setAuditAnalyticsTab(next)}
                options={[
                  { value: 'key', label: `按 Key 排行 (${callsByKey.length})` },
                  { value: 'tool', label: `按工具耗时 (${callsByTool.length})` },
                  { value: 'hour', label: `按小时分布 (${callsByHour.length})` },
                ]}
              />
              <span className="mcp-muted">
                窗口内统计（已加载 {calls.length} 条）
              </span>
            </div>

            {auditAnalyticsTab === 'key' ? (
              <div aria-label="按 Key 聚合分析">
                <ConsoleTable<McpCallKeySummary>
                  tableId="mcp|audit-by-key"
                  density="compact"
                  rowKey={(row, idx) => row.keyId ?? row.keyName ?? String(idx)}
                  data={callsByKey}
                  pagination={{ pageSize: 10, visibility: 'overflow' }}
                  emptyText={<EmptyState compact description="暂无按 Key 聚合数据" />}
                  findTextOf={(row) => `${row.keyName ?? ''} ${row.keyId ?? ''}`}
                  columns={[
                    {
                      key: 'keyName',
                      title: 'Key 名称',
                      width: 'auto',
                      ellipsis: true,
                      sortKind: 'text',
                      sortValue: (row) => row.keyName || row.keyId || '',
                      render: (_, row) => (
                        <span className="mcp-cell-mono" title={row.keyName || row.keyId || '未知 key'}>
                          {row.keyName || row.keyId || '未知 key'}
                        </span>
                      ),
                    },
                    {
                      key: 'count',
                      title: '调用次数',
                      width: 92,
                      align: 'right',
                      sortKind: 'number',
                      sortValue: (row) => row.count,
                      render: (_, row) => <span className="mcp-cell-mono">{row.count}</span>,
                    },
                    {
                      key: 'failed',
                      title: '失败数',
                      width: 80,
                      align: 'right',
                      sortKind: 'number',
                      sortValue: (row) => row.failed,
                      render: (_, row) => (row.failed > 0
                        ? <SemanticTag tone="warning">{row.failed}</SemanticTag>
                        : <span className="mcp-muted">0</span>),
                    },
                    {
                      key: 'failRate',
                      title: '失败率',
                      width: 84,
                      align: 'right',
                      sortKind: 'number',
                      sortValue: (row) => (row.count > 0 ? row.failed / row.count : 0),
                      render: (_, row) => {
                        const rate = row.count > 0 ? Math.round((row.failed / row.count) * 100) : 0;
                        return <span className={rate > 0 ? 'mcp-cell-mono' : 'mcp-muted'}>{rate}%</span>;
                      },
                    },
                    {
                      key: 'avgMs',
                      title: '平均耗时',
                      width: 96,
                      align: 'right',
                      sortKind: 'number',
                      sortValue: (row) => row.avgMs,
                      render: (_, row) => <span className="mcp-cell-mono">{formatDuration(row.avgMs)}</span>,
                    },
                    {
                      key: 'maxMs',
                      title: '峰值耗时',
                      width: 96,
                      align: 'right',
                      sortKind: 'number',
                      sortValue: (row) => row.maxMs,
                      render: (_, row) => <span className="mcp-cell-mono">{formatDuration(row.maxMs)}</span>,
                    },
                    {
                      key: 'action',
                      title: '操作',
                      width: 72,
                      align: 'right',
                      render: (_, row) => (row.keyId ? (
                        <Button
                          size="small"
                          type="link"
                          onClick={() => {
                            setSelectedKeyId(row.keyId ?? null);
                            setCallPage(1);
                            setAuditAnalyticsOpen(false);
                            void loadCalls(row.keyId ?? undefined);
                            window.setTimeout(() => stageRef.current?.focus(), 0);
                          }}
                        >
                          筛选
                        </Button>
                      ) : <span className="mcp-muted">—</span>),
                    },
                  ]}
                />
              </div>
            ) : auditAnalyticsTab === 'tool' ? (
              <div aria-label="按工具汇总">
                <p className="mcp-note">按峰值耗时倒序（慢的在前），点击「筛选」立即下钻到主明细表。</p>
                <ConsoleTable<McpCallToolSummary>
                  tableId="mcp|audit-by-tool"
                  density="compact"
                  rowKey={(row, idx) => row.tool ?? String(idx)}
                  data={callsByTool}
                  pagination={{ pageSize: 10, visibility: 'overflow' }}
                  emptyText={<EmptyState compact description="暂无按工具耗时聚合数据" />}
                  findTextOf={(row) => row.tool ?? ''}
                  columns={[
                    {
                      key: 'tool',
                      title: '工具组',
                      width: 'auto',
                      ellipsis: true,
                      sortKind: 'text',
                      sortValue: (row) => row.tool ?? '',
                      render: (_, row) => <span className="mcp-cell-mono" title={row.tool || '未知工具'}>{row.tool || '未知工具'}</span>,
                    },
                    {
                      key: 'count',
                      title: '调用次数',
                      width: 96,
                      align: 'right',
                      sortKind: 'number',
                      sortValue: (row) => row.count,
                      render: (_, row) => <span className="mcp-cell-mono">{row.count}</span>,
                    },
                    {
                      key: 'failed',
                      title: '失败数',
                      width: 84,
                      align: 'right',
                      sortKind: 'number',
                      sortValue: (row) => row.failed,
                      render: (_, row) => (row.failed > 0
                        ? <SemanticTag tone="warning">{row.failed}</SemanticTag>
                        : <span className="mcp-muted">0</span>),
                    },
                    {
                      key: 'avgMs',
                      title: '平均耗时',
                      width: 100,
                      align: 'right',
                      sortKind: 'number',
                      sortValue: (row) => row.avgMs,
                      render: (_, row) => <span className="mcp-cell-mono">{formatDuration(row.avgMs)}</span>,
                    },
                    {
                      key: 'maxMs',
                      title: '峰值耗时',
                      width: 100,
                      align: 'right',
                      sortKind: 'number',
                      sortValue: (row) => row.maxMs,
                      render: (_, row) => <span className="mcp-cell-mono">{formatDuration(row.maxMs)}</span>,
                    },
                    {
                      key: 'action',
                      title: '操作',
                      width: 72,
                      align: 'right',
                      render: (_, row) => (row.tool ? (
                        <Button
                          size="small"
                          type="link"
                          onClick={() => {
                            setAuditAnalyticsOpen(false);
                            jumpToAudit(row.tool ?? '');
                          }}
                        >
                          筛选
                        </Button>
                      ) : <span className="mcp-muted">—</span>),
                    },
                  ]}
                />
              </div>
            ) : (
              <div aria-label="按小时分布">
                <p className="mcp-note">按小时（UTC，只列出现过的小时，不补空档）。</p>
                <ConsoleTable<McpCallHourSummary>
                  tableId="mcp|audit-by-hour"
                  density="compact"
                  rowKey="hour"
                  data={callsByHour}
                  pagination={{ pageSize: 10, visibility: 'overflow' }}
                  emptyText={<EmptyState compact description="暂无按小时分布数据" />}
                  findTextOf={(row) => utcHourMinute(row.hour)}
                  columns={[
                    {
                      key: 'hour',
                      title: '时段 (UTC)',
                      width: 'auto',
                      sortKind: 'text',
                      sortValue: (row) => row.hour,
                      render: (_, row) => <span className="mcp-cell-mono">{utcHourMinute(row.hour)}</span>,
                    },
                    {
                      key: 'count',
                      title: '调用次数',
                      width: 108,
                      align: 'right',
                      sortKind: 'number',
                      sortValue: (row) => row.count,
                      render: (_, row) => <span className="mcp-cell-mono">{row.count}</span>,
                    },
                    {
                      key: 'failed',
                      title: '失败数',
                      width: 96,
                      align: 'right',
                      sortKind: 'number',
                      sortValue: (row) => row.failed,
                      render: (_, row) => (row.failed > 0
                        ? <SemanticTag tone="warning">{row.failed}</SemanticTag>
                        : <span className="mcp-muted">0</span>),
                    },
                    {
                      key: 'failRate',
                      title: '失败率',
                      width: 96,
                      align: 'right',
                      sortKind: 'number',
                      sortValue: (row) => (row.count > 0 ? row.failed / row.count : 0),
                      render: (_, row) => {
                        const rate = row.count > 0 ? Math.round((row.failed / row.count) * 100) : 0;
                        return <span className={rate > 0 ? 'mcp-cell-mono' : 'mcp-muted'}>{rate}%</span>;
                      },
                    },
                    {
                      key: 'maxMs',
                      title: '峰值耗时',
                      width: 112,
                      align: 'right',
                      sortKind: 'number',
                      sortValue: (row) => row.maxMs,
                      render: (_, row) => <span className="mcp-cell-mono">{formatDuration(row.maxMs)}</span>,
                    },
                  ]}
                />
              </div>
            )}
          </div>
        </ConsoleDrawer>

        <p className="mcp-note">
          留档口径：一条调用一条记录，写入失败<b>不影响</b>工具执行结果；来源列按 <code>transport</code> 判断，缺失时按 <code>origin</code> 回退推断。
        </p>
          </>
        )}
      </div>
    );
  };
  return renderAudit();
}
