import React, { useMemo } from 'react';
import { Alert, Button, Segmented } from 'antd';
import { SafetyCertificateOutlined } from '@ant-design/icons';
import { CodeBlock } from '../../components/console/CodeBlock';
import { CopyButton } from '../../components/CopyButton';
import SemanticTag from '../../components/SemanticTag';
import {
  MCP_IP_ALLOWLIST_POSTURE_NOTE,
  ipAllowlistPostureMeta,
} from '../../features/mcp/ipAllowlistPosture';
import type { McpIpAllowlistStatus } from '../../api/mcp';
import {
  buildCurlProbeCommand,
  type McpAuthMode,
} from './clientConfigGenerator';

export interface McpSetupTabToolbarProps {
  ipAllowlist?: McpIpAllowlistStatus;
  authMode: McpAuthMode;
  onAuthModeChange: (next: McpAuthMode) => void;
  endpointUrl: string;
  token: string;
  onJumpToKeys: () => void;
  onOpenLiveProbe?: () => void;
  canLiveProbe?: boolean;
}

/**
 * 03 客户端接入顶部态势条 + 鉴权方式切换（Authorization Bearer / X-Mcp-Token）
 * + 零 Clone 一行 curl 连通性验证命令（Task 11）。
 */
export const McpSetupTab = React.memo(function McpSetupTab({
  ipAllowlist,
  authMode,
  onAuthModeChange,
  endpointUrl,
  token,
  onJumpToKeys,
  onOpenLiveProbe,
  canLiveProbe,
}: McpSetupTabToolbarProps) {
  const posture = useMemo(() => ipAllowlistPostureMeta(ipAllowlist), [ipAllowlist]);
  const curlCommand = useMemo(
    () => buildCurlProbeCommand({ endpointUrl, token: token || '<YOUR_MCP_TOKEN>', authMode }),
    [endpointUrl, token, authMode],
  );

  return (
    <div className="mcp-stage-body">
      {posture ? (
        <Alert
          type={posture.tone === 'error' ? 'error' : (posture.tone === 'warning' ? 'warning' : 'info')}
          showIcon
          icon={<SafetyCertificateOutlined />}
          message={(
            <span className="mcp-actions-row">
              <span>来源 IP 白名单态势：</span>
              <SemanticTag tone={posture.tone}>{posture.tag}</SemanticTag>
              <span className="mcp-muted">{posture.summary}</span>
            </span>
          )}
          description={MCP_IP_ALLOWLIST_POSTURE_NOTE}
        />
      ) : null}

      <section className="mcp-card" aria-label="鉴权方式与零 Clone curl 快速验证">
        <div className="mcp-card-head">
          <span className="mcp-card-title">鉴权请求头 &amp; 零 Clone 快速探活</span>
          <Segmented<McpAuthMode>
            className="mcp-auth-segmented"
            size="small"
            aria-label="切换 MCP 鉴权请求头"
            value={authMode}
            onChange={(next) => onAuthModeChange(next)}
            options={[
              { value: 'bearer', label: 'Authorization: Bearer（标准）' },
              { value: 'x-mcp-token', label: 'X-Mcp-Token（防网关 Bearer 冲突）' },
            ]}
          />
          <div className="mcp-actions-row">
            <CopyButton
              size="small"
              type="default"
              label="复制零 Clone curl 探活命令"
              subject="curl 探活命令"
              text="复制 curl 探活"
              value={curlCommand}
            />
            {canLiveProbe && onOpenLiveProbe ? (
              <Button size="small" type="primary" onClick={onOpenLiveProbe}>
                浏览器一键试调
              </Button>
            ) : (
              <Button size="small" onClick={onJumpToKeys}>
                去台账选择 Key
              </Button>
            )}
          </div>
        </div>
        <CodeBlock lang="plain" text={curlCommand} />
      </section>
    </div>
  );
});

export default McpSetupTab;
