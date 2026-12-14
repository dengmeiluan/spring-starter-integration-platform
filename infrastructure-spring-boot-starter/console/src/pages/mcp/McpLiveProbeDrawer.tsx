import React, { useCallback, useEffect, useState } from 'react';
import { Alert, Button, Spin } from 'antd';
import { ReloadOutlined, SafetyCertificateOutlined } from '@ant-design/icons';
import { ConsoleDrawer } from '../../components/ConsoleDrawer';
import { KeyValueList } from '../../components/KeyValueList';
import SemanticTag from '../../components/SemanticTag';
import { EmptyState } from '../../components/EmptyState';
import {
  liveProbeMcpKey,
  type McpKeyRecord,
  type McpLiveProbeResult,
} from '../../api/mcp';
import { formatDuration } from '../../utils/datetime.ts';
import { ApiError } from '../../api/request';

export interface McpLiveProbeDrawerProps {
  open: boolean;
  targetKey: McpKeyRecord | null;
  onClose: () => void;
}

/**
 * 浏览器「一键在线验证 Key / 只读试调」抽屉（Task 11）。
 *
 * <p>明文凭据全程停留在服务端内存，仅在后端进程内执行只读 4 步
 * （initialize → tools/list → infra_session → infra_connections），绝不下发到浏览器。</p>
 */
export const McpLiveProbeDrawer = React.memo(function McpLiveProbeDrawer({
  open,
  targetKey,
  onClose,
}: McpLiveProbeDrawerProps) {
  const [running, setRunning] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [result, setResult] = useState<McpLiveProbeResult | null>(null);

  const runProbe = useCallback(async () => {
    if (!targetKey) {
      return;
    }
    setRunning(true);
    setError(null);
    try {
      const data = await liveProbeMcpKey(targetKey.id);
      setResult(data);
    } catch (err) {
      const msg = err instanceof ApiError
        ? err.message
        : (err instanceof Error ? err.message : '在线试调失败，请确认该 Key 处于有效状态');
      setError(msg);
      setResult(null);
    } finally {
      setRunning(false);
    }
  }, [targetKey]);

  useEffect(() => {
    if (open && targetKey) {
      void runProbe();
    } else if (!open) {
      setError(null);
    }
  }, [open, targetKey, runProbe]);

  return (
    <ConsoleDrawer
      storageKey="infra.mcp.liveProbe.width"
      defaultWidth={620}
      open={open}
      onClose={onClose}
      title={targetKey ? `在线试调 · ${targetKey.name}` : '在线只读试调'}
      footer={(
        <>
          <Button
            size="small"
            icon={<ReloadOutlined />}
            loading={running}
            disabled={!targetKey}
            onClick={() => void runProbe()}
          >
            重新试调
          </Button>
          <Button size="small" type="primary" onClick={onClose}>
            关闭
          </Button>
        </>
      )}
    >
      <div className="mcp-stage-body">
        <Alert
          type="info"
          showIcon
          icon={<SafetyCertificateOutlined />}
          message="服务端进程内只读试调（零明文下发）"
          description="后端使用该 Key 在进程内顺序实测 initialize → tools/list → infra_session → infra_connections(pageSize=3)，响应绝不包含任何密钥明文。"
        />

        {running ? (
          <div className="mcp-card" role="status" aria-live="polite">
            <Spin size="small" /> <span className="mcp-muted">正在执行 4 步只读协议试调…</span>
          </div>
        ) : null}

        {error ? (
          <Alert type="error" showIcon message="在线试调失败" description={error} />
        ) : null}

        {!running && result ? (
          <>
            <section className="mcp-card" aria-label="试调步骤结果">
              <div className="mcp-card-head">
                <span className="mcp-card-title">协议 4 步实测</span>
                <SemanticTag tone={result.ok ? 'success' : 'error'}>
                  {result.ok ? '全部通过' : '存在失败步骤'}
                </SemanticTag>
                <span className="mcp-card-note">总耗时 {formatDuration(result.totalMs)}</span>
              </div>
              <ol className="mcp-steps">
                {result.steps.map((step, idx) => (
                  <li key={step.name} className={`mcp-step${step.ok ? ' is-done' : ''}`}>
                    <span className="mcp-step-no" aria-hidden="true">{idx + 1}</span>
                    <span className="mcp-step-main">
                      <span className="mcp-step-label">
                        <code className="mcp-cell-mono">{step.name}</code>
                        {' '}
                        <SemanticTag tone={step.skipped ? 'neutral' : (step.ok ? 'success' : 'error')}>
                          {step.skipped ? '已跳过' : (step.ok ? '通过' : (step.errorCode || '失败'))}
                        </SemanticTag>
                        {' '}
                        <span className="mcp-muted">{formatDuration(step.ms)}</span>
                      </span>
                      <span className="mcp-step-hint">{step.summary}</span>
                    </span>
                  </li>
                ))}
              </ol>
            </section>

            <section className="mcp-card" aria-label="可见工具面与权限边界">
              <div className="mcp-card-head">
                <span className="mcp-card-title">当前 Key 可见工具</span>
                <span className="mcp-card-note">{result.visibleTools.length} 个</span>
              </div>
              <div className="mcp-actions-row">
                {result.visibleTools.length > 0 ? (
                  result.visibleTools.map((toolName) => (
                    <SemanticTag key={toolName} tone="neutral" className="mcp-cell-mono">
                      {toolName}
                    </SemanticTag>
                  ))
                ) : (
                  <span className="mcp-muted">未返回任何可见工具</span>
                )}
              </div>
              <KeyValueList
                columns={2}
                density="compact"
                bordered
                items={[
                  {
                    key: 'scope',
                    label: '凭据口径',
                    value: String(result.scopeSummary.credentialScope ?? '—'),
                    mono: true,
                  },
                  {
                    key: 'write',
                    label: '写总闸',
                    value: result.scopeSummary.allowWrite === true ? '允许非生产写（生产硬禁）' : '只读',
                  },
                  {
                    key: 'envs',
                    label: '环境白名单',
                    value: Array.isArray(result.scopeSummary.environments) && result.scopeSummary.environments.length
                      ? (result.scopeSummary.environments as string[]).join(', ')
                      : '不限（按权限裁定）',
                    mono: true,
                  },
                  {
                    key: 'perms',
                    label: '授权权限串',
                    value: `${String(result.scopeSummary.permissionsCount ?? 0)} 项`,
                  },
                ]}
              />
            </section>

            <section className="mcp-card" aria-label="脱敏连接样本">
              <div className="mcp-card-head">
                <span className="mcp-card-title">只读连接样本（最多 3 条）</span>
                <span className="mcp-card-note">{result.sampleConnections.length} 条</span>
              </div>
              {result.sampleConnections.length > 0 ? (
                <KeyValueList
                  columns={1}
                  density="compact"
                  bordered
                  items={result.sampleConnections.map((row, idx) => ({
                    key: String(row.connectionId ?? idx),
                    label: `${String(row.displayName ?? row.connectionId ?? '未命名')} · ${String(row.productType ?? '—')}`,
                    value: `[${String(row.environment ?? '—')}] ${String(row.healthState ?? '—')}${row.endpointSummary ? ` · ${String(row.endpointSummary)}` : ''}`,
                    mono: true,
                  }))}
                />
              ) : (
                <EmptyState compact description="未返回连接样本（可能未授权 infra_connections 或当前范围无连接）" />
              )}
            </section>
          </>
        ) : null}
      </div>
    </ConsoleDrawer>
  );
});

export default McpLiveProbeDrawer;
