import type { ReactNode } from 'react';
import { Button, Tag, Tooltip, Typography } from 'antd';
import { CopyOutlined } from '@ant-design/icons';
import EnvTag from '../../components/EnvTag';
import { connectionProductionBadge, connectionProductLabel } from './connectionsView';
import { connectionProviderLabel } from './connectionCapabilities';
import type { InfrastructureConnectionVO } from '../../api/infrastructure';
import SemanticTag from '../../components/SemanticTag';

/**
 * 连接表的属性格渲染器（坐标台 2026-11-13 自 ConnectionsPage 下沉）。
 *
 * 为什么单独成模块：`ConnectionsPage.tsx` 有 4.6k 行，列渲染器与编排混在一处，
 * 改一个单元格要在整页上下文里读。这里只保留「一个单元格怎么画」——
 * 纯展示、无状态、可被测试直接 import。
 *
 * 纪律（与坐标台设计稿一致）：
 * - 分类字段（产品）用文字，徽标只留给有状态的字段（环境/健康/凭据）；
 * - 机器值（连接名/实例/地址）走等宽，长值单行截断 + tooltip 给全；
 * - 第二个 showRect 参数只是「窄档是否把 Provider/产品并入名称行」的开关，
 *   不改变渲染语义。
 */

type Render = (value: unknown, record: InfrastructureConnectionVO) => ReactNode;

export interface ConnectionCellRenderers {
  provider: Render;
  product: Render;
  instance: Render;
  credential: Render;
  health: Render;
  architecture: Render;
}

export interface ConnectionCellDeps {
  /**
   * 结果内查找或页面关键词高亮：两者互斥（搜索态优先），由 host 传一个函数进来，
   * 渲染器不关心「用哪种高亮」——这正是它可以从 4.6k 行页面里搬出来的原因。
   */
  renderText: (text: string) => ReactNode;
  /** 每个连接的健康呈现（页面侧已有 memo，传进来避免重复计算）。 */
  healthRowFor: (record: InfrastructureConnectionVO) => {
    silent: boolean;
    quiet: boolean;
    tone: string;
    text: string | null;
    action: { code: string; label: string } | null;
  };
  /** 凭据呈现（状态 + 说明；说明进 tooltip，行内只留徽标）。 */
  credentialFor: (record: InfrastructureConnectionVO) => { status: string; label: string; description: string };
  credentialStatusColor: (status: string) => string;
  credentialStatusTone: (status: string) => 'success' | 'warning' | 'error' | 'info' | 'neutral';
  connectionArchitectureLabel: (value: string | null) => string;
  displayValue: (value: string | null | undefined) => string;
  safeEndpointSummary: (value: string | null | undefined) => string;
  maskedSecret: string;
  copyAddress: (address: string) => void;
  /** 健康"未验证"行的入口（页面的 PermissionButton 语义，由页面注入）。 */
  renderVerifyAction: (record: InfrastructureConnectionVO, code: string, label: string) => ReactNode;
}


export function buildConnectionCellRenderers(deps: ConnectionCellDeps): ConnectionCellRenderers {
  const highlighted = deps.renderText;

  return {
    provider: (value, record) => (
      <div className="connection-compact-cell connection-compact-cell-stacked">
        <Typography.Text title={connectionProviderLabel(value as string | null)} className="connection-cell-text">
          {highlighted(connectionProviderLabel(value as string | null))}
        </Typography.Text>
        <Typography.Text type="secondary" title={deps.displayValue(record.regionId)} className="connection-cell-text">
          {deps.displayValue(record.regionId)}
        </Typography.Text>
      </div>
    ),

    // 坐标台：产品是「分类」不是「状态」——用文字而不是胶囊。
    product: (value) => (
      <span className="connection-product" title={connectionProductLabel(value as string)}>
        {highlighted(connectionProductLabel(value as string))}
      </span>
    ),

    instance: (value, record) => {
      const addressSummary = deps.safeEndpointSummary(value as string | null);
      const addressCopyable = Boolean(addressSummary)
        && addressSummary !== '-'
        && addressSummary !== deps.maskedSecret;
      return (
        <div className="connection-compact-cell connection-compact-cell-stacked">
          <Typography.Text title={deps.displayValue(record.instanceName || record.instanceId)} className="connection-cell-text">
            {highlighted(deps.displayValue(record.instanceName || record.instanceId))}
          </Typography.Text>
          <div className="connection-address-line">
            <Typography.Text type="secondary" title={addressSummary} className="connection-cell-text">
              {addressSummary}
            </Typography.Text>
            {addressCopyable ? (
              <Tooltip title="复制 Nacos 地址">
                <Button
                  aria-label={`复制 Nacos 地址 ${addressSummary}`}
                  className="connection-address-copy"
                  size="small"
                  type="text"
                  icon={<CopyOutlined />}
                  onClick={(event) => {
                    event.stopPropagation();
                    deps.copyAddress(addressSummary);
                  }}
                />
              </Tooltip>
            ) : null}
          </div>
        </div>
      );
    },

    // 凭据列只留一枚状态徽标——「默认脱敏，点击后…」这类行级说明在每一行重复，
    // 把状态挤成了噪音；说明进 tooltip（可聚焦，键盘可达）。
    credential: (_value, record) => {
      const presentation = deps.credentialFor(record);
      return (
        <Tooltip title={presentation.description} trigger={['hover', 'focus']}>
          <span
            className="connection-credential-chip"
            tabIndex={0}
            aria-label={`凭据：${presentation.label}。${presentation.description}`}
          >
            <SemanticTag tone={deps.credentialStatusTone(presentation.status)}>
              {highlighted(presentation.label)}
            </SemanticTag>
          </span>
        </Tooltip>
      );
    },

    // 健康即沉默：HEALTHY 行渲染 null——主行零状态元素（契约测试钉死）。
    health: (_value, record) => {
      const row = deps.healthRowFor(record);
      if (row.silent) return null;
      if (row.quiet) {
        return (
          <div className="connection-health-cell is-quiet" data-tone="quiet">
            <Tag
              className="connection-health-quiet-tag"
              title={row.text || '尚未执行只读验证'}
            >
              {record.reasonCode === 'VERIFICATION_NOT_APPLICABLE' ? '免验证' : '尚未验证'}
            </Tag>
            {record.healthNextAction && record.healthNextActionLabel
              ? deps.renderVerifyAction(record, record.healthNextAction, record.healthNextActionLabel)
              : null}
          </div>
        );
      }
      return (
        <div className="connection-health-cell" data-tone={row.tone}>
          <Typography.Text type="secondary" title={row.text} className="connection-cell-text">
            {highlighted(row.text || '')}
          </Typography.Text>
          {row.action ? deps.renderVerifyAction(record, row.action.code, row.action.label) : null}
        </div>
      );
    },

    architecture: (value) => (
      <span className="connection-product">
        {deps.connectionArchitectureLabel(value as string | null)}
      </span>
    ),
  };
}

/** 名称格单独导出：它承载身份（等宽名 + 环境/生产/旧快照徽标 + 复制按钮）。 */
export function renderConnectionNameCell(
  record: InfrastructureConnectionVO,
  deps: {
    renderText: (text: string) => ReactNode;
    identity: { primary: string; secondary: string | null };
    compactLayout: boolean;
    copyName: () => void;
    connectionProviderLabel: (value: string | null) => string;
    connectionProductLabel: (value: string | null) => string;
  },
): ReactNode {
  const productionBadge = connectionProductionBadge(record);
  const highlighted = deps.renderText;
  return (
    <div className="connection-compact-cell connection-compact-cell-stacked connection-name-cell">
      <Typography.Text strong title={deps.identity.primary} className="connection-cell-text" className="connection-name-primary">
        {highlighted(deps.identity.primary)}
      </Typography.Text>
      <div className="connection-name-meta">
        <div className="connection-name-tags">
          {/* 环境徽标统一 EnvTag（生产=琥珀、测试=蓝），与资源中心同口径 */}
          <EnvTag environment={record.environment} />
          {productionBadge ? (
            <SemanticTag
              tone={productionBadge.tone === 'error' ? 'error' : 'warning'}
              title={productionBadge.tooltip}
            >
              {productionBadge.label}
            </SemanticTag>
          ) : null}
          {record.stale ? (
            <SemanticTag tone="warning" title="连接来自旧快照，重新解析后恢复实时状态">旧快照</SemanticTag>
          ) : null}
        </div>
        {deps.compactLayout ? (
          <Typography.Text
            type="secondary"
            className="connection-name-region"
            title={`${deps.connectionProviderLabel(record.providerType)} · ${deps.connectionProductLabel(record.productType)}` }}
          >
            {deps.connectionProviderLabel(record.providerType)} · {deps.connectionProductLabel(record.productType)}
          </Typography.Text>} className="connection-cell-text" : null}
        {deps.identity.secondary ? (
          <Typography.Text
            type="secondary"
            title={deps.identity.secondary} className="connection-cell-text"
            className="connection-name-region"
          >
            {highlighted(deps.identity.secondary)}
          </Typography.Text>
        ) : null}
      </div>
      <Button
        className="connection-name-hover-actions"
        size="small"
        type="text"
        aria-label="复制连接名"
        title="复制连接名"
        icon={<CopyOutlined />}
        onClick={(event) => {
          event.stopPropagation();
          deps.copyName();
        }}
      />
    </div>
  );
}
