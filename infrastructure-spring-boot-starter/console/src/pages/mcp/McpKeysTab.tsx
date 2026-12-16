import React from 'react';
import { Button } from 'antd';
import { ExperimentOutlined } from '@ant-design/icons';
import type { McpKeyRecord } from '../../api/mcp';

export interface McpKeysQuickActionsProps {
  activeKey: McpKeyRecord | null;
  selectedClientName: string;
  onLiveProbe: (key: McpKeyRecord) => void;
  onGoToClientSetup: () => void;
}

/**
 * 04 密钥台账增强动作条（Task 11）：
 * 1. 「在线试调」一键拉起服务端 4 步只读探针抽屉；
 * 2. 「去配置当前客户端」保留已选客户端与当前 Key 上下文（不再重置回 cursor）。
 */
export const McpKeysTab = React.memo(function McpKeysTab({
  activeKey,
  selectedClientName,
  onLiveProbe,
  onGoToClientSetup,
}: McpKeysQuickActionsProps) {
  if (!activeKey) {
    return null;
  }
  const usable = activeKey.enabled && !activeKey.revoked && !activeKey.expired;
  return (
    <div className="mcp-actions-row" role="group" aria-label="密钥在线验证与接入快捷动作">
      <Button
        size="small"
        type="primary"
        icon={<ExperimentOutlined />}
        disabled={!usable}
        title={usable ? '在服务端进程内执行只读 4 步协议验证（不下发明文）' : '仅启用且未过期的 Key 支持在线试调'}
        onClick={() => onLiveProbe(activeKey)}
      >
        在线试调
      </Button>
      <Button
        size="small"
        onClick={onGoToClientSetup}
        title={`保留当前所选客户端（${selectedClientName}）与当前 Key 上下文`}
      >
        配置 {selectedClientName}
      </Button>
    </div>
  );
});

export default McpKeysTab;
