import React, { useEffect, useRef, useState } from 'react';
import { Button, Space, Typography } from 'antd';
import {
  EyeInvisibleOutlined,
  EyeOutlined,
  LinkOutlined,
} from '@ant-design/icons';
import { CopyButton } from '../../components/CopyButton';
import { ConfirmButton } from '../../components/confirmAction';
import PermissionButton from '../../components/PermissionButton';
import SemanticTag from '../../components/SemanticTag';
import type { InfrastructurePlatformLinkVO } from '../../api/infrastructure';
import { connectionEnvironmentLabel } from '../connections/connectionCapabilities';
import {
  formatPlatformLinkUpdatedAt,
  platformLinkEnvironmentTone,
  relativePlatformLinkUpdatedAt,
} from '../../pages/platformLinksView';
import type { PlatformLinkEnvironmentTone } from '../../pages/platformLinksView';
import { MASKED_SECRET, isSecretExpired, remainingSeconds } from '../../pages/secretVisibility';
import {
  goConnectionsFromPlatformLinks,
  goResourceLocatorFromPlatformLinks,
} from '../../pages/crossModuleNav';
// 经 vite alias，'react-router' 即 shell/reactRouterShim——这里直取 shim 实现
//（useNavigate 非 React hook、无内部状态），别名去 use* 前缀避开 hooks lint；
// 0 参调用工厂取导航闭包（闭包在调用时才触碰 window/history，模块加载无副作用）。
import { useNavigate as navigateConsoleRoute } from '../../shell/reactRouterShim';

const navigateInConsole = navigateConsoleRoute();

/**
 * 环境徽标的色调（v3/W20 收口）：
 * 统一走「语义色名 → 自研 CSS 类」，由 CSS 决定具体色值：
 *   production → 警示（琥珀淡底）
 *   test / uat / neutral → 中性（灰淡底，与连接中心 EnvTag 同径）
 * 具体色值见 styles/platform-links.css 的 `.platform-link-env--*`。
 */
export const ENV_TONE_CLASS: Record<PlatformLinkEnvironmentTone, string> = {
  production: 'platform-link-env--production',
  test: 'platform-link-env--test',
  uat: 'platform-link-env--uat',
  neutral: 'platform-link-env--neutral',
};

export interface RevealedSecret {
  value: string;
  expiresAt: string;
}

/** 揭示密码的倒计时自持 1s 时钟，到期回调宿主摘除。 */
function PlatformSecretCountdown({ expiresAt, onExpire }: {
  expiresAt: string;
  onExpire: () => void;
}) {
  const [now, setNow] = useState(() => Date.now());
  const onExpireRef = useRef(onExpire);
  onExpireRef.current = onExpire;
  useEffect(() => {
    const tick = () => {
      const current = Date.now();
      setNow(current);
      if (isSecretExpired(expiresAt, current)) {
        onExpireRef.current();
      }
    };
    tick();
    const timer = window.setInterval(tick, 1000);
    return () => window.clearInterval(timer);
  }, [expiresAt]);
  return (
    <span className="platform-link-secret-countdown">
      {remainingSeconds(expiresAt, now)} 秒后自动隐藏
    </span>
  );
}

/** 环境列单元格：沿用 ENV_TONE_CLASS 四档类名与 SemanticTag 单源。 */
export function PlatformLinkEnvTag({ environment }: { environment?: string | null }) {
  if (!environment) {
    return <Typography.Text type="secondary">—</Typography.Text>;
  }
  const envTone = platformLinkEnvironmentTone(environment);
  return (
    <SemanticTag
      tone={envTone === 'production' ? 'warning' : 'neutral'}
      className={`platform-link-env ${ENV_TONE_CLASS[envTone]}`}
    >
      {connectionEnvironmentLabel(environment)}
    </SemanticTag>
  );
}

/** 访问地址列单元格：完整等宽 URL（悬停 tooltip 全文）+ 点击新开安全外链 + 悬停复制按钮。 */
export function PlatformLinkUrlCell({ link, onCopyText }: {
  link: InfrastructurePlatformLinkVO;
  onCopyText: (value: string, label: string) => void;
}) {
  return (
    <div className="platform-link-url-cell">
      <button
        type="button"
        className="platform-link-url-link"
        title={`打开 ${link.url}`}
        onClick={() => window.open(link.url, '_blank', 'noopener,noreferrer')}
      >
        <LinkOutlined className="platform-link-url-icon" />
        <Typography.Text className="platform-link-url" ellipsis={{ tooltip: link.url }}>
          {link.url}
        </Typography.Text>
      </button>
      <span className="platform-link-url-copy">
        <CopyButton
          label="复制链接"
          tooltip="复制链接地址"
          onCopy={() => onCopyText(link.url, '链接')}
        />
      </span>
    </div>
  );
}

export interface PlatformLinkCredentialCellProps {
  link: InfrastructurePlatformLinkVO;
  /** 已揭示的密码（未揭示为 undefined）；倒计时到期由 onHide 摘除。 */
  secret?: RevealedSecret;
  revealing: boolean;
  copying: boolean;
  onReveal: () => void;
  onHide: () => void;
  onCopySecret: () => void;
  onCopyText: (value: string, label: string) => void;
}

/**
 * 账号 / 凭据列单元格（横向表内联版）：
 * - 账号：等宽 code + 一键复制
 * - 密码：掩码降权档（MASKED_SECRET）↔ 明文警示档（platform-link-secret-value）+ 1s 倒计时 + 立即隐藏/显示 + 独立复制审计
 */
export function PlatformLinkCredentialCell(props: PlatformLinkCredentialCellProps) {
  const { link } = props;
  if (!link.account && !link.hasSecret) {
    return <Typography.Text type="secondary">—</Typography.Text>;
  }
  return (
    <div className="platform-link-field platform-link-credential-cell">
      {link.account ? (
        <div className="platform-link-account">
          <span className="platform-link-cred-label">账号</span>
          <Typography.Text
            code
            className="platform-link-account-code"
            ellipsis={{ tooltip: link.account }}
          >
            {link.account}
          </Typography.Text>
          <CopyButton
            label="复制账号"
            tooltip="复制账号"
            onCopy={() => props.onCopyText(link.account || '', '账号')}
          />
        </div>
      ) : null}
      {link.hasSecret ? (
        <div className="platform-link-secret">
          <span className="platform-link-cred-label">密码</span>
          {props.secret ? (
            <Space size={4} wrap className="platform-link-secret-row">
              <Typography.Text code className="platform-link-secret-value">{props.secret.value}</Typography.Text>
              <PlatformSecretCountdown expiresAt={props.secret.expiresAt} onExpire={props.onHide} />
              <Button size="small" type="text" icon={<EyeInvisibleOutlined />} onClick={props.onHide}>
                立即隐藏
              </Button>
              <CopyButton
                label="复制密钥"
                size="small"
                loading={props.copying}
                onCopy={props.onCopySecret}
                text="复制"
              />
            </Space>
          ) : (
            <Space size={4} className="platform-link-secret-row">
              <Typography.Text code className="platform-link-secret-masked">{MASKED_SECRET}</Typography.Text>
              <Button
                size="small"
                type="text"
                icon={<EyeOutlined />}
                loading={props.revealing}
                onClick={props.onReveal}
              >
                显示
              </Button>
              <CopyButton
                label="复制密钥"
                size="small"
                loading={props.copying}
                onCopy={props.onCopySecret}
                text="复制"
              />
            </Space>
          )}
        </div>
      ) : null}
    </div>
  );
}

/** 更新信息列单元格：主显相对时间 + 更新人，悬停 title 保留完整「最近由 … 更新 · 绝对时间：…」。 */
export function PlatformLinkUpdatedCell({ link }: { link: InfrastructurePlatformLinkVO }) {
  const updatedAtText = relativePlatformLinkUpdatedAt(link.updatedAt);
  const updatedAtTitle = formatPlatformLinkUpdatedAt(link.updatedAt);
  const tooltip = link.updatedBy
    ? `最近由 ${link.updatedBy} 更新${updatedAtTitle ? ` · 绝对时间：${updatedAtTitle}` : ''}`
    : (updatedAtTitle ? `绝对时间：${updatedAtTitle}` : undefined);

  if (!link.updatedBy && !updatedAtText) {
    return <Typography.Text type="secondary">尚未记录更新人</Typography.Text>;
  }

  return (
    <div className="platform-link-updated" title={tooltip}>
      <span className="platform-link-updated-time">{updatedAtText || updatedAtTitle || '—'}</span>
      {link.updatedBy ? (
        <Typography.Text type="secondary" className="platform-link-updated-by" ellipsis>
          {link.updatedBy}
        </Typography.Text>
      ) : null}
    </div>
  );
}

export interface PlatformLinkActionsCellProps {
  link: InfrastructurePlatformLinkVO;
  deleting: boolean;
  /** 编辑/删除所需的 config 权限串（由页面下发，保持权限单一口径）。 */
  configPermission: string;
  onEdit: () => void;
  onDelete: () => void;
}

/** 操作列单元格：打开 / 编辑 / 删除 + 环境跨模块（连接 / 资源）与 MCP 对称查询入口。 */
export function PlatformLinkActionsCell({
  link,
  deleting,
  configPermission,
  onEdit,
  onDelete,
}: PlatformLinkActionsCellProps) {
  return (
    <div className="platform-link-actions">
      <div className="platform-link-actions-primary">
        <Button
          size="small"
          type="link"
          className="platform-link-action-btn"
          onClick={() => window.open(link.url, '_blank', 'noopener,noreferrer')}
        >
          打开
        </Button>
        <PermissionButton
          permission={configPermission}
          size="small"
          type="text"
          className="platform-link-action-btn"
          onClick={onEdit}
        >
          编辑
        </PermissionButton>
        <ConfirmButton
          permission={configPermission}
          size="small"
          type="text"
          danger
          className="platform-link-action-btn"
          loading={deleting}
          confirmTitle="删除平台链接"
          confirmDescription={`删除后「${link.linkName}」将从列表移除（逻辑删除，后台留痕可追）`}
          okText="删除"
          confirmDanger
          onConfirm={onDelete}
        >
          删除
        </ConfirmButton>
      </div>
      <div className="platform-link-actions-nav">
        {link.environment ? (
          <Button
            size="small"
            type="text"
            className="platform-link-nav-btn"
            title={`在连接中心筛选 ${connectionEnvironmentLabel(link.environment)} 环境的连接`}
            aria-label="连接，看该环境的连接"
            onClick={() => goConnectionsFromPlatformLinks(link.environment, navigateInConsole)}
          >
            连接
          </Button>
        ) : null}
        {link.environment ? (
          <Button
            size="small"
            type="text"
            className="platform-link-nav-btn"
            title={`在资源中心筛选 ${connectionEnvironmentLabel(link.environment)} 环境的资源`}
            aria-label="资源，看该环境的资源"
            onClick={() => goResourceLocatorFromPlatformLinks(link.environment, navigateInConsole)}
          >
            资源
          </Button>
        ) : null}
        <Button
          size="small"
          type="text"
          className="platform-link-nav-btn"
          title="在 MCP 接入页用 infra_platform_links 工具查询平台链接"
          onClick={() => navigateInConsole('/mcp?mcp-tool=infra_platform_links')}
        >
          MCP
        </Button>
      </div>
    </div>
  );
}
