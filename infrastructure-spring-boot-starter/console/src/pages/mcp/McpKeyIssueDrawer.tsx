import React, { useMemo } from 'react';
import { Alert, Button, Switch } from 'antd';
import { SafetyCertificateOutlined } from '@ant-design/icons';
import { ConsoleDrawer } from '../../components/ConsoleDrawer';
import { FoldSection } from '../../components/FoldSection';
import SemanticTag from '../../components/SemanticTag';
import { recommendPermissionsForTools } from './clientConfigGenerator';

export interface McpKeyIssueDrawerProps {
  open: boolean;
  editingId: string | null;
  templateFrom?: string;
  draftName: string;
  draftAllowWrite: boolean;
  selectedTools: string[];
  selectedPermissions: string[];
  submitting: boolean;
  draftMissing: string[];
  onClose: () => void;
  onSubmit: () => void | Promise<void>;
  onToggleAllowWrite: (checked: boolean) => void;
  onApplyRecommendedPermissions: (permissions: string[], enableWriteGate: boolean) => void;
  basicBody: React.ReactNode;
  advancedBody: React.ReactNode;
  advancedSummary: string;
}

/**
 * 两段式 MCP Key 签发/编辑抽屉（Task 11）：
 * 基础段（名称、角色、allowWrite 写总闸、工具组↔权限自动推荐、内联字段校验）常驻可见；
 * 高级段（配额、TTL、环境、字段收窄、命名空间、按连接覆盖、口径试算）默认折叠。
 */
export const McpKeyIssueDrawer = React.memo(function McpKeyIssueDrawer({
  open,
  editingId,
  templateFrom,
  draftName,
  draftAllowWrite,
  selectedTools,
  selectedPermissions,
  submitting,
  draftMissing,
  onClose,
  onSubmit,
  onToggleAllowWrite,
  onApplyRecommendedPermissions,
  basicBody,
  advancedBody,
  advancedSummary,
}: McpKeyIssueDrawerProps) {
  const recommendation = useMemo(
    () => recommendPermissionsForTools(selectedTools),
    [selectedTools],
  );
  const missingRecommended = useMemo(
    () => recommendation.permissions.filter((p) => !selectedPermissions.includes(p)),
    [recommendation.permissions, selectedPermissions],
  );
  const writeGateMismatch = recommendation.requiresWriteGate && !draftAllowWrite;
  const nameBlank = !draftName.trim();

  return (
    <ConsoleDrawer
      storageKey="infra.mcp.keyIssue.width"
      defaultWidth={760}
      open={open}
      onClose={onClose}
      title={editingId
        ? '编辑密钥配置（保留凭据与用量）'
        : (templateFrom ? `以「${templateFrom}」为模板签发新密钥` : '签发新 MCP 密钥')}
      footer={(
        <>
          <span
            id="mcp-key-drawer-hint"
            className="mcp-note mcp-note-tight"
            role="status"
            aria-live="polite"
          >
            {draftMissing.length > 0
              ? `还差：${draftMissing.join('、')}`
              : '参数校验已就绪，生产环境写与删在代码层始终硬禁'}
          </span>
          <Button size="small" onClick={onClose}>
            取消
          </Button>
          <Button
            size="small"
            type="primary"
            icon={<SafetyCertificateOutlined />}
            loading={submitting}
            disabled={draftMissing.length > 0}
            aria-describedby="mcp-key-drawer-hint"
            onClick={onSubmit}
          >
            {editingId ? '保存变更' : '确认签发'}
          </Button>
        </>
      )}
    >
      <div className="mcp-stage-body">
        <div className="mcp-card">
          <div className="mcp-card-head">
            <span className="mcp-card-title">写操作总闸（allowWrite）</span>
            <SemanticTag tone={draftAllowWrite ? 'warning' : 'success'}>
              {draftAllowWrite ? '允许非生产写 · 生产硬禁' : '纯只读（推荐默认）'}
            </SemanticTag>
          </div>
          <div className="mcp-actions-row">
            <Switch
              size="small"
              checked={draftAllowWrite}
              onChange={onToggleAllowWrite}
              aria-label="允许非生产写操作总闸"
            />
            <span className="mcp-muted">
              关闭时工具列表完全隐藏 3 个写工具；开启后也仅允许 dev/qa/uat，生产环境在代码层硬禁。
            </span>
          </div>
          {missingRecommended.length > 0 || writeGateMismatch ? (
            <Alert
              type="warning"
              showIcon
              message="检测到所选工具与权限串/写总闸未对齐"
              description={(
                <div className="mcp-actions-row">
                  <span>
                    {missingRecommended.length > 0
                      ? `建议补充权限：${missingRecommended.join('、')}`
                      : ''}
                    {writeGateMismatch
                      ? `；已选写工具（${recommendation.writeTools.join('、')}）需开启 allowWrite`
                      : ''}
                  </span>
                  <Button
                    size="small"
                    type="link"
                    onClick={() => onApplyRecommendedPermissions(
                      Array.from(new Set([...selectedPermissions, ...recommendation.permissions])),
                      draftAllowWrite || recommendation.requiresWriteGate,
                    )}
                  >
                    一键补齐推荐权限
                  </Button>
                </div>
              )}
            />
          ) : null}
          {nameBlank ? (
            <p className="mcp-note mcp-note-tight" role="alert">
              提示：请填写易辨识的密钥名称（例如 <code className="mcp-cell-mono">cursor-qa-readonly</code>）。
            </p>
          ) : null}
        </div>

        <section className="mcp-card" aria-label="基础配置">
          {basicBody}
        </section>

        <FoldSection
          className="mcp-details"
          summaryClassName="mcp-details-summary"
          bodyClassName="mcp-details-body"
          summary={<span className="infra-fold-text">{advancedSummary}</span>}
        >
          {advancedBody}
        </FoldSection>
      </div>
    </ConsoleDrawer>
  );
});

export default McpKeyIssueDrawer;
