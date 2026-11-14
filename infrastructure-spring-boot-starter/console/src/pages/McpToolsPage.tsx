import React, { useCallback, useEffect, useMemo, useState } from 'react';
import { Button, Result, Skeleton, Tooltip, Typography } from 'antd';
import { ReloadOutlined } from '@ant-design/icons';
import { getMcpOverview, type McpOverview, type McpToolRow } from '../api/mcp';
import { ApiError } from '../api/request';
import { useAuthStore } from '../store/auth';

/**
 * MCP 工具面（只读面板）。
 *
 * <p><b>它存在的唯一理由</b>：本项目最硬的一条不变量是「生产写永不出 MCP」，而在此之前
 * 它只写在文档里——运维想知道「哪个 key 能写、刷新在生产会不会被拦」，只能读文档或自己发请求试。
 * 一条只能靠人相信的不变量等于没有，所以把它搬成一眼可验收的事实。
 *
 * <h3>面板说什么、不说什么</h3>
 * <ul>
 *   <li>**键**：名字 / 配没配 token / 权限串 / 能不能写。**永远不显示 token 值**——
 *       面板本身是 HTTP 端点，回显一次就等于把认证面复制进浏览器历史。</li>
 *   <li>**工具面**：每个工具的动作，以及每个写动作的生效策略（恒为「生产写禁止」）。</li>
 *   <li>**关闭态**：MCP 关着就说关着。这是运维最需要看到的那一条，不能藏。</li>
 * </ul>
 *
 * <p>读与格式上刻意与坐标台其它页面同构：页头 → 读数带 → 两张目录表。不新造卡片语言。
 */
const VIEW_PERMISSION = 'infra:mcp:overview';

const PRODUCTION_WRITE_LABEL = '生产写禁止';

export default function McpToolsPage() {
  const canView = useAuthStore((state) => state.hasPermission(VIEW_PERMISSION));
  const sessionExpired = useAuthStore((state) => state.sessionExpired);
  const permissionsLoaded = useAuthStore((state) => state.permissionsLoaded);
  const permissionsFailed = useAuthStore((state) => state.permissionsFailed);
  const token = useAuthStore((state) => state.token);

  const [loading, setLoading] = useState(true);
  const [loadFailed, setLoadFailed] = useState<string | null>(null);
  const [overview, setOverview] = useState<McpOverview | null>(null);

  const load = useCallback(async () => {
    setLoading(true);
    setLoadFailed(null);
    try {
      setOverview(await getMcpOverview());
    } catch (error) {
      const apiError = error instanceof ApiError ? error : null;
      // 「拿到失败原因」比「拿到一个空面板」重要：空面板会被读成「没有 key」。
      setOverview(null);
      setLoadFailed(apiError?.message ?? '接口未返回可解析的 MCP 配置');
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    if (canView) {
      void load();
    }
  }, [canView, load]);

  const writeActionCount = useMemo(
    () => (overview?.tools ?? []).reduce(
      (sum, tool) => sum + tool.actionPolicy.filter((policy) => policy.write).length,
      0,
    ),
    [overview],
  );
  const writeKeys = useMemo(
    () => (overview?.keys ?? []).filter((key) => key.effectiveAllowWrite),
    [overview],
  );

  if (!token) {
    return (
      <div className="mcp-tools-page page-panel">
        <Result
          status="warning"
          title="未建立控制台会话"
          subTitle="请从门户「基础设施控制台」入口进入；直接打开本页不带会话凭据。"
          extra={<Button icon={<ReloadOutlined />} onClick={() => window.location.reload()}>重新加载</Button>}
        />
      </div>
    );
  }

  if (!permissionsLoaded && !sessionExpired) {
    return (
      <div className="mcp-tools-page page-panel">
        <div className="infra-state-loading" aria-busy="true">
          <Skeleton active title={false} paragraph={{ rows: 6 }} />
        </div>
      </div>
    );
  }

  if (!canView) {
    return (
      <div className="mcp-tools-page page-panel">
        {permissionsFailed || sessionExpired ? (
          <Result
            status="warning"
            title="会话或权限状态不可用"
            subTitle={sessionExpired
              ? '门户会话已失效，请回到门户重新进入本控制台'
              : '权限集未成功加载（网络或服务异常）。这不代表缺少授权——刷新重试即可。'}
            extra={<Button icon={<ReloadOutlined />} onClick={() => window.location.reload()}>重新加载</Button>}
          />
        ) : (
          <Result
            status="403"
            title="无 MCP 配置查看权限"
            subTitle="MCP 工具面属于接入配置面，需要 infra:mcp:overview 权限"
          />
        )}
      </div>
    );
  }

  return (
    <div className="mcp-tools-page page-panel">
      <header className="page-masthead">
        <div className="page-masthead-main">
          <div className="page-masthead-title-row">
            <Typography.Title level={4} className="page-masthead-title">MCP 工具面</Typography.Title>
            <Tooltip
              trigger={['hover', 'focus']}
              title={(
                <div className="infra-policy-tooltip">
                  <div>只读：这里不写入任何 MCP 配置，key 由宿主 yml 声明</div>
                  <div>面板永不回显 token 值，只给「配没配」</div>
                </div>
              )}
            >
              <Typography.Text type="secondary" className="infra-heading-info" tabIndex={0}>
                只读 · 不含凭据
              </Typography.Text>
            </Tooltip>
          </div>
          <Typography.Text type="secondary" className="page-masthead-subtitle">
            外部 AI 客户端能调用什么、每个 key 能做什么；生产写在任何配置下都不会经 MCP 放行
          </Typography.Text>
        </div>
        <div className="page-masthead-aside">
          <Button size="small" icon={<ReloadOutlined />} loading={loading} onClick={() => void load()}>
            重新读取
          </Button>
        </div>
      </header>

      {overview ? (
        <section className="infra-readout-band" aria-label="MCP 读数">
          <div className="infra-readout-cell">
            <span className="infra-readout-value">{overview.summary.tools}</span>
            <span className="infra-readout-label">工具</span>
          </div>
          <div className="infra-readout-cell">
            <span className="infra-readout-value">{overview.summary.keys}</span>
            <span className="infra-readout-label">API key</span>
          </div>
          <div className="infra-readout-cell">
            <span className="infra-readout-value">{writeActionCount}</span>
            <span className="infra-readout-label">写动作</span>
          </div>
          <div className="infra-readout-cell">
            <span className="infra-readout-value">{overview.enabled ? '已开启' : '未开启'}</span>
            <span className="infra-readout-label">MCP 服务</span>
          </div>
          <span className="infra-readout-note">
            MCP 服务：{overview.enabled ? '已开启' : '未开启'} · {overview.transport} · 协议 {overview.protocolVersion}
          </span>
        </section>
      ) : null}

      {loading && !overview ? (
        <div className="mcp-tools-skeleton">
          <Skeleton active title={false} paragraph={{ rows: 6 }} />
        </div>
      ) : null}

      {loadFailed ? (
        <Result
          status="warning"
          title="MCP 配置读取失败"
          subTitle={loadFailed}
          extra={<Button icon={<ReloadOutlined />} onClick={() => void load()}>重试</Button>}
        />
      ) : null}

      {overview && !overview.enabled ? (
        <section className="mcp-tools-notice" aria-label="MCP 未启用">
          <Typography.Text strong>MCP 服务未启用</Typography.Text>
          <Typography.Paragraph type="secondary">
            当前部署没有开启 MCP 端点（<code>infrastructure.mcp.enabled=false</code>）。
            下面展示的是**配置面现状**，不是可调用的工具：没有任何外部客户端能连进来。
            要启用请在宿主 yml 置 <code>infrastructure.mcp.enabled=true</code> 并至少配置一把 API key。
          </Typography.Paragraph>
        </section>
      ) : null}

      {overview ? (
        <div className="mcp-tools-body">
          <section className="mcp-tools-keys" aria-label="API key 清单">
            <div className="mcp-tools-section-head">
              <span className="mcp-tools-section-title">API key</span>
              <span className="mcp-tools-section-note">
                {overview.keys.length
                  ? `${overview.keys.length} 把 · 其中 ${overview.summary.writeKeys} 把可写（仍受生产写禁令约束）`
                  : '未配置任何 key：任何请求都会 401（fail-closed）'}
              </span>
            </div>
            {/* 窄档把单元改成「标签: 值」两段制：390 下只剩一列，
                没有标签时「已配置」孤零零一行会被读成一个状态，而不是「这个 key 的令牌状态」。 */}
            {overview.keys.length ? (
              <div className="mcp-tools-table" role="table" aria-label="API key 清单">
                <div className="mcp-tools-row is-head" role="row">
                  <span role="columnheader">名称</span>
                  <span role="columnheader">令牌</span>
                  <span role="columnheader">权限串</span>
                  <span role="columnheader">可写</span>
                </div>
                {overview.keys.map((key) => (
                  <div className="mcp-tools-row" role="row" key={key.name}>
                    <span className="mcp-tools-key-name" role="cell">
                      <em className="mcp-tools-cell-label">名称</em>
                      {key.name ?? '（未命名）'}
                    </span>
                    <span role="cell">
                      <em className="mcp-tools-cell-label">令牌</em>
                      {key.tokenConfigured
                        ? <span className="mcp-tools-flag is-ok">已配置</span>
                        : (
                          <Tooltip title="空 token 的 key 永远认证不了：请求会一律 401">
                            <span className="mcp-tools-flag is-warn" tabIndex={0}>未配置</span>
                          </Tooltip>
                        )}
                    </span>
                    <span className="mcp-tools-key-perms" role="cell">
                      <em className="mcp-tools-cell-label">权限串</em>
                      {key.permissions.length
                        ? key.permissions.join(' · ')
                        : <em className="mcp-tools-muted">无权限串（任何动作都会被拒）</em>}
                    </span>
                    <span role="cell">
                      <em className="mcp-tools-cell-label">可写</em>
                      {key.effectiveAllowWrite
                        ? <span className="mcp-tools-flag is-warn">是（生产写仍被禁止）</span>
                        : <span className="mcp-tools-flag">否</span>}
                    </span>
                  </div>
                ))}
              </div>
            ) : null}
            {writeKeys.length ? (
              <p className="mcp-tools-note">
                可写的 key（{writeKeys.map((key) => key.name ?? '未命名').join('、')}）只能写非生产：
                连接刷新必须显式限定非生产环境；资源单刷按资源**实际所在位置**判定；
                平台链接的既有行或目标环境落在生产即拒绝。
              </p>
            ) : null}
          </section>

          <section className="mcp-tools-surface" aria-label="工具面">
            <div className="mcp-tools-section-head">
              <span className="mcp-tools-section-title">工具面</span>
              <span className="mcp-tools-section-note">
                {PRODUCTION_WRITE_LABEL}是硬策略，不是配置项
              </span>
            </div>
            <div className="mcp-tools-table" role="table" aria-label="工具面">
              <div className="mcp-tools-row is-head" role="row">
                <span role="columnheader">工具</span>
                <span role="columnheader">动作</span>
                <span role="columnheader">生产写</span>
              </div>
              {overview.tools.map((tool: McpToolRow) => (
                <div className="mcp-tools-row" role="row" key={tool.name}>
                  <span className="mcp-tools-tool-name" role="cell">
                    {tool.name}
                    <em className="mcp-tools-muted">{tool.readOnly ? '只读工具' : '含写动作'}</em>
                  </span>
                  <span className="mcp-tools-actions" role="cell">
                    <em className="mcp-tools-cell-label">动作</em>
                    {tool.actionPolicy.map((policy) => (
                      <span
                        key={policy.action}
                        className={`mcp-tools-action${policy.write ? ' is-write' : ''}`}
                        title={policy.write ? '写动作' : '只读动作'}
                      >
                        {policy.action}
                      </span>
                    ))}
                  </span>
                  <span role="cell">
                    <em className="mcp-tools-cell-label">生产写</em>
                    {tool.actionPolicy.some((policy) => policy.write)
                      ? <span className="mcp-tools-flag is-blocked">{PRODUCTION_WRITE_LABEL}</span>
                      : <span className="mcp-tools-muted">—</span>}
                  </span>
                </div>
              ))}
            </div>
            <p className="mcp-tools-note">
              生产环境连读也要满足「只读观测」开关；写则没有开关——<code>prod</code> /
              <code>prd</code> / <code>intl-prd</code> 等别名一律拦截，连接刷新留空
              <code>environments</code>（＝全环境）同样拒绝。
            </p>
          </section>
        </div>
      ) : null}
    </div>
  );
}
