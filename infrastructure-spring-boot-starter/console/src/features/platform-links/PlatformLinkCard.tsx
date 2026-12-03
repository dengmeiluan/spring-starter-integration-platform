import React, { useEffect, useState } from 'react';
import { Button, Popconfirm, Space, Tag, Typography } from 'antd';
import {
  ApiOutlined,
  DatabaseOutlined,
  EyeInvisibleOutlined,
  EyeOutlined,
  LinkOutlined,
} from '@ant-design/icons';
import { InfoCard } from '../../components/InfoCard';
import { CopyButton } from '../../components/CopyButton';
import PermissionButton from '../../components/PermissionButton';
import type { InfrastructurePlatformLinkVO } from '../../api/infrastructure';
import { connectionEnvironmentLabel } from '../connections/connectionCapabilities';
import { formatPlatformLinkUpdatedAt, platformLinkEnvironmentTone, relativePlatformLinkUpdatedAt } from '../../pages/platformLinksView';
import type { PlatformLinkEnvironmentTone } from '../../pages/platformLinksView';
import { MASKED_SECRET, isSecretExpired, remainingSeconds } from '../../pages/secretVisibility';
import { goConnectionsFromPlatformLinks, goResourceLocatorFromPlatformLinks } from '../../pages/crossModuleNav';
// 经 vite alias，'react-router' 即 shell/reactRouterShim——这里直取 shim 实现
//（useNavigate 非 React hook、无内部状态），别名去 use* 前缀避开 hooks lint；
// 0 参调用工厂取导航闭包（闭包在调用时才触碰 window/history，模块加载无副作用）。
import { useNavigate as navigateConsoleRoute } from '../../shell/reactRouterShim';

const navigateInConsole = navigateConsoleRoute();

/**
 * 环境徽标的色调（**2026-11-14 v3 收口**）。
 *
 * 旧值是 antd 预设色名 `volcano` / `geekblue` / `gold`——它们走 antd 调色板，
 * 与本仓墨绿体系无关。实测全站扫描发现 UAT 标签的底色是 antd 默认 `rgb(255,251,230)`，
 * 在一屏克制的墨绿里跳出一块暖黄。
 *
 * 新值统一走「语义色名 → 自研 CSS 类」，由 CSS 决定具体色值：
 *   production → 警示（琥珀描边，不用大红——红是错误色，生产不等于错误）
 *   test       → 中性（灰，测试环境不该喧宾夺主）
 *   uat        → 信息（墨绿淡底，与主色同族）
 *   neutral    → 中性
 * 具体色值见 styles/platform-links.css 的 `.platform-link-env--*`。
 */
const ENV_TONE_CLASS: Record<PlatformLinkEnvironmentTone, string> = {
  production: 'platform-link-env--production',
  test: 'platform-link-env--test',
  uat: 'platform-link-env--uat',
  neutral: 'platform-link-env--neutral',
};

export interface RevealedSecret {
  value: string;
  expiresAt: string;
}

/** 揭示密码的倒计时自持 1s 时钟，到期回调宿主摘除——页面级 1Hz tick 早已下沉于此。 */
function PlatformSecretCountdown({ expiresAt, onExpire }: {
  expiresAt: string;
  onExpire: () => void;
}) {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const tick = () => {
      const current = Date.now();
      setNow(current);
      if (isSecretExpired(expiresAt, current)) {
        onExpire();
      }
    };
    tick();
    const timer = window.setInterval(tick, 1000);
    return () => window.clearInterval(timer);
  }, [expiresAt, onExpire]);
  return (
    <span className="platform-link-secret-countdown">
      {remainingSeconds(expiresAt, now)} 秒后自动隐藏
    </span>
  );
}

export interface PlatformLinkCardProps {
  link: InfrastructurePlatformLinkVO;
  /** 已揭示的密码（未揭示为 undefined）；倒计时到期由 onHide 摘除。 */
  secret?: RevealedSecret;
  revealing: boolean;
  copying: boolean;
  deleting: boolean;
  /** 编辑/删除所需的 config 权限串（由页面下发，保持权限单一口径）。 */
  configPermission: string;
  onReveal: () => void;
  onHide: () => void;
  onCopySecret: () => void;
  onCopyText: (value: string, label: string) => void;
  onEdit: () => void;
  onDelete: () => void;
}

/**
 * 平台链接卡片（features/platform-links）：把原 PlatformLinksPage 内的
 * 卡片/凭据/倒计时渲染整体下沉——页面只保留状态与动作编排（薄壳）。
 */
export function PlatformLinkCard(props: PlatformLinkCardProps) {
  const { link } = props;
  /*
   * R44：主显相对时间（「3 小时前」，新鲜度扫读），悬停 title 给绝对全值
   * （对账/复制时间戳场景仍可达）。绝对格式化器保留供跨年/超 30 天回退。
   */
  const updatedAtText = relativePlatformLinkUpdatedAt(link.updatedAt);
  const updatedAtTitle = formatPlatformLinkUpdatedAt(link.updatedAt);

  const credentialNode = (() => {
    // 2026-11-23 密度收口：无凭据不再单独占一行说明（目录里每張卡都多一行「无独立
    // 凭据」= 把缺省当信息）；账号与密码合并成同一行，凭据卡从 4 行降到 3 行。
    if (!link.account && !link.hasSecret) {
      return null;
    }
    return (
      <div className="platform-link-field platform-link-credential-row">
        {link.account && (
          <span className="platform-link-account">
            账号：<Typography.Text code>{link.account}</Typography.Text>
            <CopyButton
              label="复制账号"
              bare
              onCopy={() => props.onCopyText(link.account || '', '账号')}
            />
          </span>
        )}
        {link.hasSecret && (
          <span className="platform-link-secret">
            密码：
            {props.secret ? (
              <Space size={8} wrap className="platform-link-secret-row">
                {/* 2026-11-21 波9 W-F3 双档语言：凭据明文=警示档（platform-link-secret-value，
                    CSS 挂 warning 对——明文不是错误不用 error，对齐 SemanticTag 凭据字段
                    tone="warning" 同族语义）；掩码=降权档（platform-link-secret-masked，
                    opacity .55）。 */}
                <Typography.Text code className="platform-link-secret-value">{props.secret.value}</Typography.Text>
                <PlatformSecretCountdown expiresAt={props.secret.expiresAt} onExpire={props.onHide} />
                <Button size="small" icon={<EyeInvisibleOutlined />} onClick={props.onHide}>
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
              <Space size={8}>
                <Typography.Text code className="platform-link-secret-masked">{MASKED_SECRET}</Typography.Text>
                <Button
                  size="small" icon={<EyeOutlined />}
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
          </span>
        )}
      </div>
    );
  })();

  const footerNode = (
    <div className="platform-link-footer">
      <Typography.Text type="secondary" title={link.updatedBy ? `绝对时间：${updatedAtTitle || '—'}` : undefined}>
        {link.updatedBy
          ? `最近由 ${link.updatedBy} 更新${updatedAtText ? ` · ${updatedAtText}` : ''}`
          : '尚未记录更新人'}
      </Typography.Text>
      <Space size={4}>
        {/* 2026-11-21 板块信息打通·平台链接→MCP 对称入口：与连接中心右键 open-mcp、
            资源详情 footer 同款跳转形态（navigate('/mcp?mcp-tool=…')，接收端 McpAccessPage
            解析 mcp-tool 预选工具）；postMessage 白名单已含 /mcp，零扩列。 */}
        <Button
          size="small"
          icon={<ApiOutlined />}
          title="在 MCP 接入页用 infra_platform_links 工具查询平台链接"
          onClick={() => navigateInConsole('/mcp?mcp-tool=infra_platform_links')}
        >
          用 MCP 查询
        </Button>
        <PermissionButton permission={props.configPermission} size="small" onClick={props.onEdit}>
          编辑
        </PermissionButton>
        <Popconfirm
          title="删除平台链接"
          description={`删除后「${link.linkName}」将从列表移除（逻辑删除，后台留痕可追）`}
          okText="删除"
          cancelText="取消"
          okButtonProps={{ loading: props.deleting }}
          onConfirm={props.onDelete}
        >
          <PermissionButton permission={props.configPermission} size="small" danger>
            删除
          </PermissionButton>
        </Popconfirm>
      </Space>
    </div>
  );

  return (
    <InfoCard
      className="platform-link-card"
      ariaLabel={`平台链接 ${link.linkName}`}
      footer={footerNode}
      title={(
        <Space size={8} wrap>
          <Typography.Text strong className="platform-link-title-text" ellipsis={{ tooltip: link.linkName }}>
            {link.linkName}
          </Typography.Text>
          {link.environment && (
            <Tag
              bordered={false}
              className={`platform-link-env ${ENV_TONE_CLASS[platformLinkEnvironmentTone(link.environment)]}`}
            >
              {connectionEnvironmentLabel(link.environment)}
            </Tag>
          )}
        </Space>
      )}
    >
      {/* 坐标台（2026-11-13）：卡片体收敛为「身份列（头）+ 目标列（体）+ 动作列（脚）」
          三列一行——平台链接是目录条目，不是浮起的卡片。三段各自成列，行高由
          两行内容决定（地址 + 凭据），列高不再被邻居撑开。 */}
      <div className="platform-link-main">
        <div className="platform-link-field">
          <LinkOutlined />
          <Typography.Text className="platform-link-url" ellipsis={{ tooltip: link.url }}>{link.url}</Typography.Text>
          <Button
            size="small" type="link"
            onClick={() => window.open(link.url, '_blank', 'noopener,noreferrer')}
          >
            打开
          </Button>
          {/* 2026-11-23 v3.3：三个次级动作收进悬停动作组（.platform-link-secondary-actions）。
              实测 373px 主列里「地址 + 打开 + 连接 + 资源 + 复制」把 .platform-link-field
              折成 3 行（字段 66px、整卡 170px）；地址是坐标必须单行。这些动作与
              footer 的编辑/删除同属「管理动作」，同一条悬停纪律（hover / focus-within /
              触屏常显），能力未减、只是不常驻抢行宽。 */}
          <span className="platform-link-secondary-actions">
            {/* 2026-11-20 平台链接→连接中心：次级动作用卡片自带的 environment 上下文
                （env 档类同款取值）带 env 裸参跳连接中心，双轨（postMessage + shim
                navigate）出口在 crossModuleNav.goConnectionsFromPlatformLinks。
                无环境的链接不渲染入口——「看该环境的连接」没有环境就没有谓词。 */}
            {link.environment ? (
              <Button
                size="small" type="text"
                icon={<ApiOutlined />}
                title={`在连接中心筛选 ${connectionEnvironmentLabel(link.environment)} 环境的连接`}
                aria-label="看该环境的连接"
                onClick={() => goConnectionsFromPlatformLinks(link.environment, navigateInConsole)}
              />
            ) : null}
            {/* 2026-11-21 波10 R188 板块打通·平台链接→资源中心（跨板块第三口）：env 归一
                （prd/production→prod）与筛选推导复用 resourceQueryFromConnection 既有口径，
                双轨出口在 crossModuleNav.goResourceLocatorFromPlatformLinks（from 返回条
                成环——资源中心来源条 B3 已接线）。无环境的链接不渲染（同「看该环境的连接」判据）。 */}
            {link.environment ? (
              <Button
                size="small" type="text"
                icon={<DatabaseOutlined />}
                title={`在资源中心筛选 ${connectionEnvironmentLabel(link.environment)} 环境的资源`}
                aria-label="看该环境的资源"
                onClick={() => goResourceLocatorFromPlatformLinks(link.environment, navigateInConsole)}
              />
            ) : null}
            <CopyButton
              label="复制链接"
              tooltip="复制链接地址"
              bare
              onCopy={() => props.onCopyText(link.url, '链接')}
            />
          </span>
        </div>
        {credentialNode}
        {/* 2026-11-23 v3.3 密度收口（实拍同页五档卡高 82/122/148/156/188）：
            备注原为 rows:2 —— 每条备注长度不同就把行卡拉成两种高度，同页卡片
            参差不齐，扫描节奏被打断。目录行卡的备注是「提示」不是正文：收到单行
            ellipsis，全文走 tooltip（悬停即得）。这样每张卡的高度只由「身份/地址/
            凭据」三条固定轨决定，同页等高。 */}
        {link.remark && (
          <div className="platform-link-field platform-link-remark">
            <Typography.Text
              type="secondary"
              className="platform-link-remark-text"
              ellipsis={{ tooltip: link.remark }}
            >
              备注：{link.remark}
            </Typography.Text>
          </div>
        )}
      </div>
    </InfoCard>
  );
}
