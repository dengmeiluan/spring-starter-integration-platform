import {
Alert,
Button,
Input
} from 'antd';
import React from 'react';
import { CopyButton } from '../../components/CopyButton';
import { FoldSection } from '../../components/FoldSection';
import { ReadoutBand } from '../../components/ReadoutBand';
import SemanticTag from '../../components/SemanticTag';
import { SplitterHandle } from '../../components/SplitterHandle';
import { ConsoleTable } from '../../components/table/ConsoleTable';
import {
MCP_IP_ALLOWLIST_POSTURE_NOTE,
ipAllowlistPostureMeta,
} from '../../features/mcp/ipAllowlistPosture';
import { copyWithToast } from '../../utils/manualCopy';
import {
DOCTOR_SCHEMA_VERSION,
usableKeyCount
} from '../mcpDoctor';
import { PRODUCTION_WRITE_LABEL,withBreakHints } from './mcpAccessModel';
import { CLIENT_COUNT } from './mcpClients';
import type { McpWorkbenchModel } from './useMcpWorkbench';

export function McpOverviewTab({ model }: { model: McpWorkbenchModel }) {
  const { endpointUrl, auditRetentionDays, overview, tools, actionCount, writeActionCount, overviewDoctorCollapsed, overviewSplitWidth, filteredActionCount, OVERVIEW_SPLIT_MIN_WIDTH, OVERVIEW_SPLIT_MAX_WIDTH, startOverviewSplitResize, setOverviewSplitWidth, OVERVIEW_SPLIT_DEFAULT_WIDTH, onOverviewSplitKeyDown, setOverviewDoctorCollapsed, readyCount, healthSteps, setActiveTab, doctorRunning, runDoctor, doctorReport, keys, doctorInput, callsRetentionDays, doctorRef, setProbePasteOpen, setProbePasteError, probePasteOpen, probeDraft, setProbeDraft, confirmProbePaste, probePasteError, verifyCommands } = model;
  const renderOverview = () => {
    const surfaces = [
      {
        name: '服务端 HTTP',
        entry: `POST ${endpointUrl}（streamable-http）`,
        identity: 'Authorization: Bearer <key>（SHA-256 命中即认证）',
        ledger: `IP · UA · HTTP · requestId；保留 ${auditRetentionDays} 天`,
        fit: '通用客户端与远程 Agent 的正路',
      },
      {
        name: 'stdio 桥',
        entry: 'node mcp/infra-mcp-stdio.mjs',
        // ESQ_* 是 es-rebuild 拷贝残留：本仓桥读 INFRA_MCP_*（与 L262 note 同批纠错）
        identity: 'INFRA_MCP_URL + INFRA_MCP_TOKEN（stdio→HTTP 桥）',
        ledger: '桥自身不落账，服务端按 HTTP 调用记',
        fit: '只支持 stdio 的客户端（桌面版多数）',
      },
      {
        name: '本地 Node CLI',
        entry: 'node mcp/infra-mcp-cli.mjs probe|install',
        identity: '命令行 --token / 环境变量',
        ledger: '按本机调用记账；无浏览器 origin',
        fit: '排障与非交互脚本',
      },
      {
        // 2026-11-23 v3.6：第四种接入形态——**免运行时的单文件 EXE**（与 DBX 的
        // dbx-mcp.exe 同形态）。单列它的理由：其余三种都要求机器上有 Node 或能连
        // 内网端点；EXE 是唯一「双击即用、无依赖」的路径，而用户实拍给的就是这种。
        // 它是**形态**不是客户端，所以进这张表而不是 33 家客户端矩阵（矩阵上限守的是
        // 「每家都核实过 configPath 的真客户端」，混进来就是凑数）。
        name: '本地单文件 EXE',
        entry: 'infra-mcp.exe（构建产物，stdio）',
        identity: 'INFRA_MCP_URL + INFRA_MCP_TOKEN（env 注入）',
        ledger: '同 stdio 桥：桥不落账，服务端按 HTTP 调用记',
        fit: '机器上没有 Node、也不方便装：双击即用的本地 stdio 服务',
      },
    ];
    const ipPostureMeta = ipAllowlistPostureMeta(overview?.ipAllowlist);
    return (
      <div className="mcp-stage-body">
        {ipPostureMeta ? (
          <div
            data-testid="mcp-ip-allowlist-posture"
            style={{
              display: 'flex',
              alignItems: 'center',
              justifyContent: 'space-between',
              gap: 8,
              flexWrap: 'wrap',
              padding: '6px 12px',
              borderRadius: 'var(--infra-radius-md)',
              background: 'var(--qh-muted-bg)',
              border: '1px solid var(--qh-border)',
            }}
          >
            <div style={{ display: 'flex', alignItems: 'center', gap: 8, flexWrap: 'wrap', minWidth: 0 }}>
              <span className="mcp-card-title">IP 访问边界</span>
              <SemanticTag tone={ipPostureMeta.tone}>{ipPostureMeta.tag}</SemanticTag>
              <span className="mcp-card-note" style={{ marginLeft: 0 }}>{ipPostureMeta.summary}</span>
            </div>
            <span className="mcp-card-note">{MCP_IP_ALLOWLIST_POSTURE_NOTE}</span>
          </div>
        ) : null}
        {/* W20 总览 tab 读数带（斥候G 双证审计 TOP5-7）：复用 .mcp-kpi-row 形态，
            把「N 组 · M 动作 · N 家」从 rail 角落提为台面读数（rail 计数属已达标面，
            不动）。工具组为 0（未启用/未加载）时不铺零——与密钥台 firstRun 不铺零同纪律。 */}
        {tools.length > 0 ? (
          <ReadoutBand
            ariaLabel="接入面读数"
            items={[
              { key: 'tools', value: tools.length, label: '工具组' },
              { key: 'actions', value: actionCount, label: '动作' },
              { key: 'clients', value: CLIENT_COUNT, label: '客户端' },
            ]}
            scope={writeActionCount > 0 ? `${writeActionCount} 个写动作恒 ${PRODUCTION_WRITE_LABEL}` : undefined}
          />
        ) : null}
        {/*
          W6 批1：01 总览分栏（矩阵/体检）右栏宽经 CSS 变量下发（原 1.65fr/1fr 锁死），
          两栏间 6px 手柄列（复用 .mcp-inspector-handle 几何），变量纪律同 --mcp-tools-w。
        */}
        <div
          className={`mcp-split${overviewDoctorCollapsed ? ' is-doctor-collapsed' : ''}`}
          style={{ '--mcp-overview-w': `${overviewSplitWidth}px` } as React.CSSProperties}
        >
          <section className="mcp-card" aria-label="三接入面矩阵">
            <div className="mcp-card-head">
              <span className="mcp-card-title">{surfaces.length} 种接入面</span>
              <span className="mcp-card-note">同一套工具与权限</span>
              <span className="mcp-card-note">
                协议基线 {overview?.protocolVersion ?? '—'}
              </span>
            </div>
            {/*
              2026-12-02：4 种接入面 = 4 行 × 4 字段的同构记录，此前用手写 <dl> 拼成，
              与全站表格语言（列宽拖拽/表头手势/表内查找/密度）分家。改走 ConsoleTableSurface：
              行 = 接入面，列 = 入口/身份/调用留档/适用与边界。机型串走 <wbr> 断行
              （与原 .mcp-cell-mono + withBreakHints 同口径，断点落在 / _ : 后）。
            */}
            <ConsoleTable<{
              name: string; entry: string; identity: string; ledger: string; fit: string;
            }>
              tableId="mcp|surfaces"
              density="compact"
              rowKey="name"
              storageKey="infra.mcp.surfacesColWidths.v2"
              data={surfaces}
              findTextOf={(surface) => [
                surface.name, surface.entry, surface.identity, surface.ledger, surface.fit,
              ].join(' ')}
              tableLayout="fixed"
              fitToContainer
              scroll={{ x: 520 }}
              columns={[
                {
                  key: 'surface', widthKey: 'mcp-surfaces|surface', title: '接入面 · 入口', width: 196, ellipsis: false,
                  onCell: () => ({ 'data-label': '接入面 · 入口' } as React.TdHTMLAttributes<HTMLTableCellElement>),
                  render: (_: unknown, surface) => (
                    <span className="cell-wrap mcp-surface-name-cell">
                      <span className="mcp-surface-name-strong">{surface.name}</span>
                      <span className="mcp-surface-entry mcp-cell-mono">{withBreakHints(surface.entry)}</span>
                    </span>
                  ),
                },
                {
                  key: 'identity', widthKey: 'mcp-surfaces|identity', title: '身份', width: 156, ellipsis: false,
                  onCell: () => ({ 'data-label': '身份' } as React.TdHTMLAttributes<HTMLTableCellElement>),
                  render: (_: unknown, surface) => (
                    <span className="cell-wrap">{withBreakHints(surface.identity)}</span>
                  ),
                },
                {
                  key: 'fit', widthKey: 'mcp-surfaces|fit', title: '适用与边界', width: 168, ellipsis: false,
                  onCell: () => ({ 'data-label': '适用与边界' } as React.TdHTMLAttributes<HTMLTableCellElement>),
                  render: (_: unknown, surface) => (
                    <span className="cell-wrap mcp-surface-fit">
                      {surface.fit}
                      <span className="mcp-surface-ledger">{surface.ledger}</span>
                    </span>
                  ),
                },
              ]}
            />
            {/*
              2026-11-24：首屏必须能看见**工具名**（用户要的是「能力列表」，
              而原来名字只在「工具目录」第二页——总览读完仍不知道能调什么）。
              这里用一行紧凑串补齐，复用 .mcp-note 样式，不新增 CSS 类。
            */}
            {tools.length > 0 ? (
              <p className="mcp-note">
                <span className="mcp-eyebrow">工具</span>
                {' '}
                {tools.map((tool) => tool.name).join(' · ')}
                {' '}（共 {tools.length} 组 / {filteredActionCount || tools.reduce((sum, tool) => sum + tool.actionPolicy.length, 0)} 动作）
              </p>
            ) : null}
            {/* 生产写禁令在总览里必须可见：读者先知道边界，再去签发 */}
            <p className="mcp-note">
              <SemanticTag tone="error">{PRODUCTION_WRITE_LABEL}</SemanticTag>
              {' '}是硬策略，不是配置项：所有接入面共用同一条拦截链，
              任何 <code>prod</code> / <code>prd</code> / <code>intl-prd</code> 别名一律拦下，
              连接刷新的 <code>environments</code> 留空（＝全环境）同样拒绝。
            </p>
            {overview && !overview.enabled ? (
              <Alert
                type="warning"
                showIcon
                className="mcp-inline-alert"
                title="MCP 端点未启用"
                description={(
                  <span>
                    当前部署没有开启 MCP（<code>infrastructure.mcp.enabled=false</code>）。
                    下面是配置面现状，不是可调用的工具：没有任何客户端能连进来。
                  </span>
                )}
              />
            ) : null}
          </section>

          {/* R185 W-F1 刀8：收起态手柄与体检栏一起下岗（单列没有右栏左缘可拖），
              展开按钮顶替 aside 的 grid 位——按钮位置恒定（矩阵卡正下方）。 */}
          {overviewDoctorCollapsed ? null : (
                    <SplitterHandle
            className="mcp-inspector-handle"
            label="拖拽调整体检栏宽度，双击恢复默认"
            title="拖拽调整宽度；双击恢复 400px"
            value={overviewSplitWidth}
            min={OVERVIEW_SPLIT_MIN_WIDTH}
            max={OVERVIEW_SPLIT_MAX_WIDTH}
            onMouseDown={startOverviewSplitResize}
            onDoubleClick={() => setOverviewSplitWidth(OVERVIEW_SPLIT_DEFAULT_WIDTH)}
            onKeyDown={onOverviewSplitKeyDown}
          />
          )}

          {overviewDoctorCollapsed ? (
            <Button
              type="text"
              size="small"
              style={{ justifySelf: 'start' }}
              onClick={() => setOverviewDoctorCollapsed(false)}
              aria-label="展开检查器"
            >
              展开检查器 ›
            </Button>
          ) : (
          <aside className="mcp-card" aria-label="连接体检">
            <div className="mcp-card-head">
              <span className="mcp-card-title">连接体检</span>
              {/* 「3/4」单独摆着没人知道是谁的 3/4——补单位与口径。 */}
              <span
                className="mcp-card-note"
                title="四项就绪判据：端点可发现 / 凭证已签发 / 客户端配置已复制 / 发生过一次真实调用"
              >
                {readyCount}/4 项就绪
              </span>
              {/* R185 刀8：收起入口（rail 收起按钮同款文案/档位），只藏体检栏不动数据。 */}
              <Button
                type="text"
                size="small"
                onClick={() => setOverviewDoctorCollapsed(true)}
                aria-label="收起检查器"
              >
                收起 ‹
              </Button>
            </div>
            <ReadoutBand
              compact
              ariaLabel="连接体检读数"
              items={[
                { key: 'protocol', value: overview?.protocolVersion ?? '—', label: '协议', title: overview?.protocolVersion ?? '—', textual: true },
                { key: 'tools', value: tools.length, label: '工具', title: String(tools.length) },
                { key: 'resources', value: overview?.resources?.length ?? '—', label: '资源', title: String(overview?.resources?.length ?? '—') },
                { key: 'prompts', value: overview?.prompts?.length ?? '—', label: '提示词', title: String(overview?.prompts?.length ?? '—') },
              ]}
            />
            <p className="mcp-note mcp-note-tight">
              资源与提示词来自管理端 overview（与 <code>GET {endpointUrl}</code> 服务卡同形）。
              计数与列表同源：显示 <code>0</code> 就是真的一个都没有，显示 <code>—</code>
              才代表这次没读到（功能未开或权限不足）。
            </p>
            <ol className="mcp-steps">
              {healthSteps.map((step) => (
                <li key={step.no} className={`mcp-step${step.done ? ' is-done' : ''}`}>
                  <span className="mcp-step-main">
                    <span className="mcp-step-label">{step.label}</span>
                    <span className="mcp-step-hint">{step.hint}</span>
                  </span>
                  <button
                    type="button"
                    className="mcp-link-button"
                    onClick={() => setActiveTab(step.tab)}
                  >
                    {step.action}
                  </button>
                </li>
              ))}
            </ol>
            <div className="mcp-actions-row">
              <Button size="small" loading={doctorRunning} onClick={() => void runDoctor()}>
                运行体检
              </Button>
              <CopyButton
                size="small"
                type="default"
                disabled={!doctorReport}
                label="复制体检报告"
                subject="体检报告"
                text="复制报告"
                value={doctorReport
                  ? [
                    `体检结论：${doctorReport.summary}`,
                    ...doctorReport.checks.map((check) => `${check.level === 'ok' ? '✓' : check.level === 'warn' ? '!' : '✗'} ${check.label}：${check.detail}${check.action ? ` → ${check.action}` : ''}`),
                  ].join('\n')
                  : null}
              />
              {/* 机器消费者（巡检脚本 / CI）需要结构化结果：Markdown 是给人看的，
                  JSON 是给程序看的。两者都从同一份 doctorReport 生成，不会各说一套。 */}
              <CopyButton
                size="small"
                type="default"
                disabled={!doctorReport}
                label="复制体检 JSON"
                text="复制 JSON"
                onCopy={() => doctorReport && void copyWithToast(
                  JSON.stringify({
                    schemaVersion: DOCTOR_SCHEMA_VERSION,
                    verdict: doctorReport.verdict,
                    summary: doctorReport.summary,
                    checkedAt: new Date().toISOString(),
                    // 上下文快照：巡检脚本拿到「哪项不合格」时，还要知道这是哪个端点、
                    // 几个工具、几把可用 key——否则结论脱离现场，半年后没法复现。
                    snapshot: {
                      endpoint: overview?.endpoint ?? null,
                      transport: overview?.transport ?? null,
                      protocolVersion: overview?.protocolVersion ?? null,
                      serverName: overview?.serverName ?? null,
                      serverVersion: overview?.serverVersion ?? null,
                      toolGroups: overview?.tools.length ?? null,
                      actions: overview?.tools.reduce((sum, tool) => sum + tool.actionPolicy.length, 0) ?? null,
                      resources: overview?.resources?.length ?? null,
                      prompts: overview?.prompts?.length ?? null,
                      keys: keys.length,
                      usableKeys: doctorInput ? usableKeyCount(doctorInput) : null,
                      productionWrite: overview?.productionWrite ?? null,
                      auditRetentionDays: callsRetentionDays,
                    },
                    checks: doctorReport.checks.map((check) => ({
                      key: check.key,
                      label: check.label,
                      level: check.level,
                      detail: check.detail,
                      ...(check.action ? { action: check.action } : {}),
                    })),
                  }, null, 2),
                  '体检 JSON',
                )}
              />
            </div>
            {/* 体检结果必须显示出来，而不是只弹一条 toast：
                用户要能逐条看到「哪一项不合格、下一步做什么」。 */}
            {doctorReport ? (
              <div className={`mcp-verdict is-${doctorReport.verdict}`} role="status" ref={doctorRef}>
                <p className="mcp-verdict-summary">{doctorReport.summary}</p>
                <ul className="mcp-verdict-list">
                  {doctorReport.checks.map((check) => (
                    <li key={check.key} className={`mcp-verdict-item is-${check.level}`}>
                      <span className="mcp-verdict-label">{check.label}</span>
                      <span className="mcp-verdict-detail">{check.detail}</span>
                      {check.action ? <span className="mcp-verdict-action">→ {check.action}</span> : null}
                      {/* 「真实调用验证」这一条光说「去跑 probe」不够：把带真实端点的命令
                          直接给出来，用户复制即可执行。面板不持有明文，所以 token 留占位符。 */}
                      {check.key === 'liveCall' ? (
                        <>
                          <CopyButton
                            type="link"
                            size="small"
                            label="复制 probe 命令"
                            subject="probe 命令"
                            text="复制 probe 命令"
                            value={`node mcp/infra-mcp-cli.mjs probe --url ${endpointUrl} --token <key> --json`}
                          />
                          {/* 2026-11-19 R40：probe 输出粘回面板的入口。为什么在 liveCall 行：
                              这是 7 项体检里唯一面板自己无法验证的一项，输出粘回来这项才能
                              闭环。安全边界：入口只吃 probe 的结果，不收密钥。 */}
                          <button
                            type="button"
                            className="mcp-link-button"
                            onClick={() => {
                              setProbePasteOpen((open) => !open);
                              setProbePasteError(null);
                            }}
                          >
                            粘贴 probe 结果
                          </button>
                        </>
                      ) : null}
                      {check.key === 'liveCall' && probePasteOpen ? (
                        <div className="mcp-probe-paste" style={{ flexBasis: '100%' }}>
                          <Input.TextArea
                            rows={3}
                            value={probeDraft}
                            onChange={(event) => setProbeDraft(event.target.value)}
                            aria-label="粘贴 probe --json 的输出"
                            placeholder="粘贴 probe --json 打出的完整 JSON 输出"
                          />
                          <div className="mcp-actions-row">
                            <Button size="small" disabled={!probeDraft.trim()} onClick={confirmProbePaste}>
                              确认
                            </Button>
                            <Button
                              size="small"
                              onClick={() => {
                                setProbePasteOpen(false);
                                setProbePasteError(null);
                              }}
                            >
                              收起
                            </Button>
                          </div>
                          {probePasteError ? (
                            <Alert type="error" showIcon title={probePasteError} className="mcp-inline-alert" />
                          ) : null}
                        </div>
                      ) : null}
                    </li>
                  ))}
                </ul>
              </div>
            ) : null}
          </aside>
          )}
        </div>

        <section className="mcp-card" aria-label="协议基线">
          <FoldSection
            className="mcp-details"
            summaryClassName="mcp-details-summary"
            bodyClassName="mcp-details-body"
            summary={(<span className="infra-fold-text">协议基线：{overview?.protocolVersion ?? '—'}（兼容 2025-06-18 / 2025-03-26 / 2024-11-05）</span>)}
          >
              <p>
                <strong>版本协商</strong>：客户端 <code>initialize</code> 声明的版本若在支持列表内，
                服务端<b>原样回显</b>；未知版本一律回落到实现基线
                <code> 2024-11-05 </code>——回落到自己真的实现的那版，是唯一能确定行为的选择。
              </p>
              <p>
                <strong>传输</strong>：Streamable HTTP（<code>POST {endpointUrl}</code>）；旧式 SSE 订阅端点没有实现。
                <code>?surface=compact</code> 只影响发现面（收窄到 action 组），不影响权限裁决。
              </p>
              <p>
                <strong>本仓边界</strong>：不提供 MCP Apps（<code>ui://</code>）HTML 资源；
                不提供浏览器内裸凭据直连——写能力一律经服务端，页面里没有可被拿走的连接密码。
              </p>
            
          </FoldSection>
        </section>

        <section className="mcp-card" aria-label="30 秒验证命令">
          <div className="mcp-card-head">
            <span className="mcp-eyebrow">30 秒</span>
            <span className="mcp-card-title">四条命令验证端点</span>
          </div>
          <ConsoleTable<{ label: string; code: string }>
            tableId="mcp|commands"
            density="compact"
            rowKey="label"
            data={verifyCommands}
            search="hotkey"
            fitToContainer
            findTextOf={(command) => `${command.label} ${command.code}`}
            columns={[
              {
                key: 'label',
                title: '方式',
                width: 76,
                resizable: false,
                render: (_, command) => <SemanticTag tone="neutral">{command.label}</SemanticTag>,
              },
              {
                key: 'code',
                title: '命令',
                width: 'auto',
                ellipsis: false,
                render: (_, command) => <code className="mcp-command-code">{command.code}</code>,
              },
              {
                key: 'action',
                title: '操作',
                width: 76,
                align: 'right',
                searchable: false,
                resizable: false,
                render: (_, command) => (
                  <CopyButton
                    type="link"
                    size="small"
                    value={command.code}
                    label={`复制 ${command.label} 命令`}
                    subject={command.label}
                    text="复制"
                  />
                ),
              },
            ]}
          />
        </section>
      </div>
    );
  };
  return renderOverview();
}
