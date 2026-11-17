import React, { useCallback, useEffect, useMemo, useState } from 'react';
import { Alert, Button, Input, Skeleton, Space, Tag, Typography } from 'antd';
import { ReloadOutlined, SearchOutlined } from '@ant-design/icons';
import {
  diffConfig,
  getConfigContent,
  listConfigEntries,
  listConfigNamespaces,
  type ConfigContent,
  type ConfigDiff,
  type ConfigEntry,
  type ConfigNamespace,
} from '../api/configCenter';
import ConfigContentDrawer from '../features/config-center/ConfigContentDrawer';
import ConfigDiffDrawer from '../features/config-center/ConfigDiffDrawer';
import SemanticTag from '../components/SemanticTag';
// 2026-11-15：补上「会话失效」区分。此前服务配置页在登录过期时只说
// 「请求失败或超时，请重试」——用户会反复重试一个永远不会成功的请求，
// 因为真正的问题是会话失效、需要回门户重新登录。其余四页早已区分，这里补上。
import SessionExpiredNotice from '../components/SessionExpiredNotice';
import { useAuthStore } from '../store/auth';

/**
 * 服务配置中心：按 命名空间 → 分组 → Data ID 浏览 Nacos 配置文件。
 *
 * 与连接中心的区别写在这里免得后人合并它们：连接中心把配置**解析**成连接（解析不了就丢），
 * 本页**直通原文**——任何 Data ID 都必须能看到。所以这里不做任何解析、不做任何过滤式降级。
 *
 * 三种状态必须分开呈现（沿用连接表已固化的纪律）：
 * 加载中给骨架；失败给「未加载 + 重试」；真空给引导。**「没拿到」绝不能显示成「没有」。**
 */
/**
 * 403 = 没有 `infra:config:view`（配置面只读权限）。
 *
 * 必须与「网络/服务异常」区分开：前者的正确处置是**找管理员授权**，
 * 后者才是重试。混在一起会导致「反复重试一个永远不会成功的请求」——生产实况踩过。
 */
const isPermissionDenied = (error: unknown): boolean =>
  (error as { httpStatus?: number } | null)?.httpStatus === 403;

export default function ConfigCenterPage() {
  const [namespaces, setNamespaces] = useState<ConfigNamespace[]>([]);
  const [namespacesLoading, setNamespacesLoading] = useState(true);
  const [namespacesFailed, setNamespacesFailed] = useState(false);
  /* 2026-11-17：「没权限」与「网络/服务异常」必须分开。
     生产实况：账号缺 infra:config:view 时接口返 403，页面却显示
     「请求失败（网络或服务异常），可重新加载」——用户会反复点重试一个永远不会成功的请求，
     而真正要做的是找管理员授权。403 单独建态，文案直接给权限串、且不给重试按钮。 */
  const [namespacesDenied, setNamespacesDenied] = useState(false);

  const [activeNamespaceId, setActiveNamespaceId] = useState<string | null>(null);
  const [activeGroup, setActiveGroup] = useState<string | null>(null);

  const [entries, setEntries] = useState<ConfigEntry[]>([]);
  const [entriesLoading, setEntriesLoading] = useState(false);
  const [entriesFailed, setEntriesFailed] = useState(false);
  const [entriesDenied, setEntriesDenied] = useState(false);
  const [keyword, setKeyword] = useState('');

  const [drawerOpen, setDrawerOpen] = useState(false);
  const [content, setContent] = useState<ConfigContent | null>(null);
  const [contentLoading, setContentLoading] = useState(false);
  const [contentFailed, setContentFailed] = useState(false);
  const [wrapLines, setWrapLines] = useState(true);
  // 抽屉当前正在看的那一条（失败后重试要重发同一个请求，不能靠 content——失败时它是 null）
  const [pendingEntry, setPendingEntry] = useState<ConfigEntry | null>(null);

  // ── 与环境对比 ──────────────────────────────────────────────────────────
  const [diffOpen, setDiffOpen] = useState(false);
  const [diff, setDiff] = useState<ConfigDiff | null>(null);
  const [diffLoading, setDiffLoading] = useState(false);
  const [diffFailed, setDiffFailed] = useState(false);
  const [diffLeft, setDiffLeft] = useState<{ group: string; dataId: string } | null>(null);
  const [diffRightNamespaceId, setDiffRightNamespaceId] = useState<string | null>(null);

  /** 打开对比：默认拿「另一个命名空间」作为右侧，右侧 Data ID 交给后端自动配对。 */
  const openDiff = useCallback((entry: ConfigEntry) => {
    if (!activeNamespaceId) {
      return;
    }
    const other = namespaces.find((item) => item.namespaceId !== activeNamespaceId);
    if (!other) {
      return;
    }
    setDiffLeft({ group: entry.group, dataId: entry.dataId });
    setDiffRightNamespaceId(other.namespaceId);
    setDiffOpen(true);
    setDiffLoading(true);
    setDiffFailed(false);
    setDiff(null);
    diffConfig({
      leftNamespaceId: activeNamespaceId,
      leftGroup: entry.group,
      leftDataId: entry.dataId,
      rightNamespaceId: other.namespaceId,
    })
      .then((result) => setDiff(result))
      .catch(() => {
        // 失败 ≠ 两边一样：置失败态，绝不落成「无差异」
        setDiff(null);
        setDiffFailed(true);
      })
      .finally(() => setDiffLoading(false));
  }, [activeNamespaceId, namespaces]);

  const rerunDiff = useCallback((rightDataId?: string) => {
    if (!activeNamespaceId || !diffLeft || !diffRightNamespaceId) {
      return;
    }
    setDiffLoading(true);
    setDiffFailed(false);
    diffConfig({
      leftNamespaceId: activeNamespaceId,
      leftGroup: diffLeft.group,
      leftDataId: diffLeft.dataId,
      rightNamespaceId: diffRightNamespaceId,
      ...(rightDataId ? { rightDataId } : {}),
    })
      .then((result) => setDiff(result))
      .catch(() => {
        setDiff(null);
        setDiffFailed(true);
      })
      .finally(() => setDiffLoading(false));
  }, [activeNamespaceId, diffLeft, diffRightNamespaceId]);

  const loadNamespaces = useCallback(() => {
    setNamespacesLoading(true);
    setNamespacesFailed(false);
    setNamespacesDenied(false);
    listConfigNamespaces()
      .then((list) => {
        setNamespaces(list);
        setActiveNamespaceId((current) => current ?? list[0]?.namespaceId ?? null);
      })
      .catch((error: unknown) => {
        setNamespaces([]);
        setNamespacesFailed(true);
        setNamespacesDenied(isPermissionDenied(error));
      })
      .finally(() => setNamespacesLoading(false));
  }, []);

  useEffect(() => {
    loadNamespaces();
  }, [loadNamespaces]);

  const loadEntries = useCallback((namespaceId: string, group: string | null, kw: string) => {
    setEntriesLoading(true);
    setEntriesFailed(false);
    setEntriesDenied(false);
    listConfigEntries({
      namespaceId,
      ...(group ? { group } : {}),
      ...(kw ? { keyword: kw } : {}),
      pageNum: 1,
      pageSize: 200,
    })
      .then((page) => setEntries(page.records))
      .catch((error: unknown) => {
        // 失败绝不落成空列表：空列表会被读成「该命名空间没有配置」
        setEntries([]);
        setEntriesFailed(true);
        setEntriesDenied(isPermissionDenied(error));
      })
      .finally(() => setEntriesLoading(false));
  }, []);

  useEffect(() => {
    if (!activeNamespaceId) {
      return;
    }
    loadEntries(activeNamespaceId, activeGroup, keyword);
  }, [activeNamespaceId, activeGroup, keyword, loadEntries]);

  const activeNamespace = namespaces.find((item) => item.namespaceId === activeNamespaceId) ?? null;
  // 范围必须独立于「列表是否为空」：用 any() 判断时，发现失败/无命名空间的情况下
  // 一条条目都没有，横幅就消失了——读者分不清「ALL 但控制面没返回」与「REGISTERED 没登记」。
  // 后端在每条上都带 scope；空列表时回落到「上次成功拿到的 scope」。
  const [lastKnownScope, setLastKnownScope] = useState<'REGISTERED' | 'ALL' | null>(null);
  useEffect(() => {
    if (namespaces.length > 0) {
      setLastKnownScope(namespaces[0].scope);
    }
  }, [namespaces]);
  const scopeIsAll = lastKnownScope === 'ALL';

  const groups = useMemo(() => {
    const seen = new Map<string, number>();
    entries.forEach((entry) => {
      seen.set(entry.group, (seen.get(entry.group) ?? 0) + 1);
    });
    return Array.from(seen.entries()).sort((left, right) => left[0].localeCompare(right[0]));
  }, [entries]);

  const openConfig = useCallback((entry: ConfigEntry) => {
    if (!activeNamespaceId) {
      return;
    }
    // 记住「当前正在看哪一条」：失败后重试必须能重发同一个请求，
    // 而失败时 content 是 null——只靠 content 会让重试按钮变成死键。
    setPendingEntry(entry);
    setDrawerOpen(true);
    setContentLoading(true);
    setContentFailed(false);
    setContent(null);
    getConfigContent({ namespaceId: activeNamespaceId, group: entry.group, dataId: entry.dataId })
      .then((result) => setContent(result))
      .catch(() => {
        setContent(null);
        setContentFailed(true);
      })
      .finally(() => setContentLoading(false));
  }, [activeNamespaceId]);

  const refreshAll = () => {
    loadNamespaces();
    if (activeNamespaceId) {
      loadEntries(activeNamespaceId, activeGroup, keyword);
    }
  };

  return (
    <div className="infrastructure-config-center-page page-panel">
      <header className="page-masthead">
        <div className="page-masthead-main">
          <div className="page-masthead-title-row">
            <Typography.Title level={4} className="page-masthead-title">服务配置</Typography.Title>
            <span className="infra-heading-info" tabIndex={0} role="note" aria-label="服务配置中心口径说明">
              配置原文 · 只读
            </span>
          </div>
          <Typography.Text type="secondary" className="page-masthead-subtitle">
            按命名空间浏览 Nacos 配置文件本身——不解析、不过滤，服务端有什么就看什么
          </Typography.Text>
        </div>
      </header>

      {/* 会话失效横幅（三页同款，2026-11-15 补齐）：登录过期时明确告诉用户
          「回门户重新进入」，而不是让它和普通网络失败混在一起反复重试。 */}
      <div className="infra-notice-strip">
        <SessionExpiredNotice />
      </div>

      <div className="infra-readout-band config-center-readout">
        <div className="config-center-readout-cell">
          <span className="config-center-readout-value">{namespaces.length}</span>
          <span className="config-center-readout-label">命名空间</span>
        </div>
        <div className="config-center-readout-cell">
          <span className="config-center-readout-value">{entries.length}</span>
          <span className="config-center-readout-label">配置文件</span>
        </div>
        <div className="config-center-readout-cell">
          <span className="config-center-readout-value">{groups.length}</span>
          <span className="config-center-readout-label">分组</span>
        </div>
        <div className="config-center-readout-cell config-center-readout-scope">
          <span className="config-center-readout-value">{scopeIsAll ? '全部' : '登记'}</span>
          <span className="config-center-readout-label">当前范围</span>
        </div>
        <div className="config-center-readout-actions">
          <Input
            allowClear
            prefix={<SearchOutlined />}
            placeholder="按 Data ID 过滤"
            value={keyword}
            onChange={(event) => setKeyword(event.target.value)}
            style={{ width: 240 }}
          />
          <Button icon={<ReloadOutlined />} onClick={refreshAll}>刷新</Button>
        </div>
      </div>

      {scopeIsAll ? (
        <Alert
          type="warning"
          showIcon
          className="config-center-scope-banner"
          message="范围=全部命名空间（含未登记）"
          description="当前 scope 为 ALL：MSE 上所有命名空间都会出现在这里，包括新创建、尚未登记的。"
        />
      ) : null}

      <div className="config-center-body">
        <aside className="config-center-tree">
          {namespacesLoading ? <Skeleton active title={false} paragraph={{ rows: 6 }} /> : null}
          {!namespacesLoading && namespacesDenied ? (
            <div className="connection-empty-state">
              <Typography.Text strong>无服务配置查看权限</Typography.Text>
              <Typography.Text type="secondary">
                服务配置属于接入配置面，需要 infra:config:view 权限。
                请联系管理员授权；授权后刷新本页即可，无需重新部署。
              </Typography.Text>
            </div>
          ) : null}
          {!namespacesLoading && namespacesFailed && !namespacesDenied ? (
            <div className="connection-empty-state">
              <Typography.Text strong>命名空间未加载</Typography.Text>
              <Typography.Text type="secondary">请求失败（网络或服务异常），可重新加载。</Typography.Text>
              <Button icon={<ReloadOutlined />} onClick={loadNamespaces}>重新加载</Button>
            </div>
          ) : null}
          {!namespacesLoading && !namespacesFailed && namespaces.length === 0 ? (
            <div className="connection-empty-state">
              <Typography.Text strong>没有可见命名空间</Typography.Text>
              <Typography.Text type="secondary">
                配置中心未登记任何命名空间；请管理员在 infrastructure.config-center.namespaces 登记，
                或将 scope 置为 ALL。
              </Typography.Text>
            </div>
          ) : null}
          {namespaces.map((namespace) => (
            <button
              key={namespace.namespaceId}
              type="button"
              className={`config-center-tree-item${namespace.namespaceId === activeNamespaceId ? ' is-active' : ''}`}
              onClick={() => {
                setActiveNamespaceId(namespace.namespaceId);
                setActiveGroup(null);
              }}
            >
              <span className="config-center-tree-name">{namespace.namespaceName || namespace.namespaceId}</span>
              <span className="config-center-tree-meta">
                {namespace.environment || '—'}
                {' · '}
                {namespace.configCount < 0 ? '未知条数' : `${namespace.configCount} 条`}
              </span>
            </button>
          ))}
          {groups.length ? (
            <div className="config-center-groups">
              <Typography.Text type="secondary" className="config-center-groups-title">分组</Typography.Text>
              <button
                type="button"
                className={`config-center-tree-item${activeGroup === null ? ' is-active' : ''}`}
                onClick={() => setActiveGroup(null)}
              >
                <span className="config-center-tree-name">全部分组</span>
              </button>
              {groups.map(([group, count]) => (
                <button
                  key={group}
                  type="button"
                  className={`config-center-tree-item${activeGroup === group ? ' is-active' : ''}`}
                  onClick={() => setActiveGroup(group)}
                >
                  <span className="config-center-tree-name">{group}</span>
                  <span className="config-center-tree-meta">{count} 条</span>
                </button>
              ))}
            </div>
          ) : null}
        </aside>

        <section className="config-center-list">
          {entriesLoading ? <Skeleton active title={false} paragraph={{ rows: 8 }} /> : null}
          {!entriesLoading && entriesDenied ? (
            <div className="connection-empty-state">
              <Typography.Text strong>无服务配置查看权限</Typography.Text>
              <Typography.Text type="secondary">
                服务配置属于接入配置面，需要 infra:config:view 权限。请联系管理员授权。
              </Typography.Text>
            </div>
          ) : null}
          {!entriesLoading && entriesFailed && !entriesDenied ? (
            <div className="connection-empty-state">
              <Typography.Text strong>配置文件未加载</Typography.Text>
              <Typography.Text type="secondary">
                数据面请求失败或超时——这不代表该命名空间没有配置，请重试。
              </Typography.Text>
              <Button
                icon={<ReloadOutlined />}
                onClick={() => activeNamespaceId && loadEntries(activeNamespaceId, activeGroup, keyword)}
              >
                重新加载
              </Button>
            </div>
          ) : null}
          {!entriesLoading && !entriesFailed && entries.length === 0 ? (
            <div className="connection-empty-state">
              <Typography.Text strong>没有匹配的配置文件</Typography.Text>
              <Typography.Text type="secondary">
                当前命名空间/分组下没有 Data ID，或关键字未命中。
              </Typography.Text>
            </div>
          ) : null}
          {entries
            .filter((entry) => (activeGroup ? entry.group === activeGroup : true))
            .map((entry) => (
              <div key={`${entry.group}/${entry.dataId}`} className="config-center-row-wrap">
                <button
                  type="button"
                  className="config-center-row"
                  onClick={() => openConfig(entry)}
                >
                  <span className="config-center-row-dataid">{entry.dataId}</span>
                  <span className="config-center-row-group">{entry.group}</span>
                  <Space size={6}>
                    {entry.publicGroup ? <SemanticTag tone="neutral">public</SemanticTag> : <SemanticTag tone="info">非 public</SemanticTag>}
                    <Tag>{entry.format}</Tag>
                    <Typography.Text type="secondary" className="config-center-row-size">
                      {entry.sizeBytes === null ? '—' : `${entry.sizeBytes} 字符`}
                    </Typography.Text>
                  </Space>
                </button>
                {namespaces.length > 1 ? (
                  <button
                    type="button"
                    className="config-center-row-diff"
                    onClick={() => openDiff(entry)}
                  >
                    与环境对比
                  </button>
                ) : null}
              </div>
            ))}
        </section>
      </div>

      <ConfigContentDrawer
        open={drawerOpen}
        onClose={() => setDrawerOpen(false)}
        content={content}
        loading={contentLoading}
        failed={contentFailed}
        wrapLines={wrapLines}
        onToggleWrap={() => setWrapLines((current) => !current)}
        onRetry={() => {
          // 失败态下 content 为 null，必须用记住的那一条重发；否则重试是死键
          if (pendingEntry) {
            openConfig(pendingEntry);
          }
        }}
      />

      <ConfigDiffDrawer
        open={diffOpen}
        onClose={() => setDiffOpen(false)}
        diff={diff}
        loading={diffLoading}
        failed={diffFailed}
        candidateDataIds={entries.map((entry) => entry.dataId)}
        onPickRightDataId={(dataId) => rerunDiff(dataId)}
        onRetry={() => rerunDiff()}
      />
    </div>
  );
}
