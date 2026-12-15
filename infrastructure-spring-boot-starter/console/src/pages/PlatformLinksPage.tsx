import React, { useCallback, useEffect, useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import {
  Button,
  Result,
  Space,
  Typography,
} from 'antd';
import EmptyState from '../components/EmptyState';
import { ReadoutBand } from '../components/ReadoutBand';
import { PageMasthead } from '../components/PageMasthead';
import ConsoleSessionGate from '../components/ConsoleSessionGate';
import { PermissionStateResult } from '../components/PermissionStateResult';
import { LoadFailureAlert } from '../components/LoadFailureAlert';
import SemanticTag from '../components/SemanticTag';
import { PanelSkeleton } from '../components/console/PanelSkeleton';
import { ResetFiltersButton } from '../components/console/ResetFiltersButton';
import SessionExpiredNotice from '../components/SessionExpiredNotice';
import { notify } from '../components/notice';
import PageFamilyTabs from '../components/PageFamilyTabs';
import { SearchInput } from '../components/SearchInput';
import { ConsoleTable, type ConsoleTableColumn } from '../components/table/ConsoleTable';
import { DownloadOutlined, PlusOutlined, UploadOutlined } from '@ant-design/icons';
import {
  copyPlatformLinkSecret,
  deletePlatformLink,
  exportPlatformLinks,
  importPlatformLinks,
  revealPlatformLinkSecret,
} from '../api/infrastructure';
import { downloadText } from '../features/table-align/tableExport';
import type { InfrastructurePlatformLinkVO } from '../api/infrastructure';
import { ApiError } from '../api/request';
import PermissionButton from '../components/PermissionButton';
import { useAuthStore } from '../store/auth';
import { copyWithToast } from '../utils/manualCopy';
import { useChromeCollapse } from '../hooks/useChromeCollapse';
import { goConnectionsFromPlatformLinks } from './crossModuleNav';
import { useNavigate } from '../shell/reactRouterShim';
import { usePageUrlParamSync } from '../hooks/usePageUrlParamSync';
import { exportDateStamp } from '../utils/datetime';
import { QuickCommandPalette, type QuickAction } from '../components/CommandPalette';
import { connectionEnvironmentLabel } from '../features/connections/connectionCapabilities';
import { parsePlatformLinksImport } from '../features/platform-links/platformLinksImport';
import { queryClient } from '../api/queryClient';
import { platformLinksQueryOptions } from '../features/platform-links/platformLinksQueries';
import PlatformLinkEditModal from './PlatformLinkEditModal';
import {
  filterPlatformLinks,
  formatPlatformLinkUpdatedAt,
  groupPlatformLinks,
  platformLinkErrorText,
} from './platformLinksView';
import {
  PlatformLinkActionsCell,
  PlatformLinkCredentialCell,
  PlatformLinkEnvTag,
  PlatformLinkUpdatedCell,
  PlatformLinkUrlCell,
  type RevealedSecret,
} from '../features/platform-links/PlatformLinkCard';

const VIEW_PERMISSION = 'infra:resource-locator:view';
const CONFIG_PERMISSION = 'infra:resource-locator:config';
const TABLE_SCROLL = { x: 996 };

function errorTextOf(error: unknown): string {
  const apiError = error instanceof ApiError ? error : null;
  return platformLinkErrorText(apiError?.domainCode ?? '', apiError?.message);
}

/**
 * 平台链接页：全宽横向列头 ConsoleTable + 顶部分组胶囊筛选条；
 * 单元格（环境 / 地址 / 账号凭据与倒计时 / 更新信息 / 操作）下沉在 features/platform-links/PlatformLinkCard。
 */
export default function PlatformLinksPage({ active = true }: { active?: boolean } = {}) {
  const canView = useAuthStore((state) => state.hasPermission(VIEW_PERMISSION));
  const canConfig = useAuthStore((state) => state.hasPermission(CONFIG_PERMISSION));
  const sessionExpired = useAuthStore((state) => state.sessionExpired);
  const permissionsLoaded = useAuthStore((state) => state.permissionsLoaded);
  const permissionsFailed = useAuthStore((state) => state.permissionsFailed);
  const token = useAuthStore((state) => state.token);

  const authReady = active && Boolean(token.trim()) && !sessionExpired && permissionsLoaded && !permissionsFailed;
  const linksQuery = useQuery({ ...platformLinksQueryOptions(), enabled: authReady });
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState('');
  const [links, setLinks] = useState<InfrastructurePlatformLinkVO[]>([]);
  // 关键词落 URL（?q=），刷新/分享不丢
  const [keyword, setKeyword] = useState(
    () => new URLSearchParams(window.location.search).get('q') || '',
  );
  // R188 ?env= 深链消费（大小写不敏感全等比对 environment）
  const [envFilter, setEnvFilter] = useState(
    () => (new URLSearchParams(window.location.search).get('env') || '').trim(),
  );
  // 顶部分组胶囊筛选态：null = 全部，其余为 platformGroup 原值（含 '' 表示未分组）
  const [selectedGroup, setSelectedGroup] = useState<string | null>(null);
  const [revealed, setRevealed] = useState<Record<number, RevealedSecret>>({});
  const [revealingIds, setRevealingIds] = useState<Set<number>>(new Set());
  const [copyingIds, setCopyingIds] = useState<Set<number>>(new Set());
  const [deletingIds, setDeletingIds] = useState<Set<number>>(new Set());
  const [modalOpen, setModalOpen] = useState(false);
  const [editing, setEditing] = useState<InfrastructurePlatformLinkVO | null>(null);

  const { collapsed: overviewCollapsed, toggle: toggleOverview } =
    useChromeCollapse('infra.platform-links.overviewCollapsed.v1');

  const load = useCallback(async () => {
    setLoading(true);
    setLoadError('');
    try {
      const queryOptions = platformLinksQueryOptions();
      await queryClient.invalidateQueries({ queryKey: queryOptions.queryKey, exact: true });
      const data = await queryClient.fetchQuery({ ...queryOptions, staleTime: 0 });
      setLinks(Array.isArray(data) ? data : []);
    } catch (error) {
      const apiError = error instanceof ApiError ? error : null;
      setLoadError(platformLinkErrorText(apiError?.domainCode ?? '', apiError?.message));
      setLinks([]);
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    if (linksQuery.data) setLinks(linksQuery.data);
    setLoading(linksQuery.isFetching);
    if (linksQuery.isError) {
      const apiError = linksQuery.error instanceof ApiError ? linksQuery.error : null;
      setLoadError(platformLinkErrorText(apiError?.domainCode ?? '', apiError?.message));
    }
  }, [linksQuery.data, linksQuery.error, linksQuery.isError, linksQuery.isFetching]);

  // KeepAlive 二次进入重读 ?q= / ?env= 深链
  const refreshConsumed = usePageUrlParamSync({
    keys: ['q', 'env'],
    routeHash: '#/platform-links',
    apply: (params) => {
      setKeyword(params.get('q') || '');
      setEnvFilter((params.get('env') || '').trim());
    },
  });

  // 关键词/环境回写 URL（replaceState 无历史条目；shim 包装保 hash），刷新/分享不丢
  useEffect(() => {
    const params = new URLSearchParams(window.location.search);
    const trimmed = keyword.trim();
    if (trimmed) {
      params.set('q', trimmed);
    } else {
      params.delete('q');
    }
    const envTrimmed = envFilter.trim();
    if (envTrimmed) {
      params.set('env', envTrimmed);
    } else {
      params.delete('env');
    }
    const qs = params.toString();
    window.history.replaceState(null, '', qs ? `${window.location.pathname}?${qs}` : window.location.pathname);
    refreshConsumed();
  }, [keyword, envFilter, refreshConsumed]);

  const allGrouped = useMemo(() => groupPlatformLinks(links), [links]);
  const existingGroups = useMemo(
    () => allGrouped.map((entry) => entry.group),
    [allGrouped],
  );

  // 环境 + 关键词过滤后的全量匹配集（供顶部分组胶囊计数与表格消费）
  const baseFilteredLinks = useMemo(() => {
    const byEnv = envFilter
      ? links.filter((item) => (item.environment || '').trim().toLowerCase() === envFilter.toLowerCase())
      : links;
    return filterPlatformLinks(byEnv, keyword);
  }, [links, keyword, envFilter]);

  const filteredGroups = useMemo(
    () => groupPlatformLinks(baseFilteredLinks),
    [baseFilteredLinks],
  );

  const groupPills = useMemo(() => {
    const countMap = new Map<string, number>();
    for (const group of filteredGroups) {
      countMap.set(group.group, group.items.length);
    }
    return allGrouped.map((entry) => ({
      group: entry.group,
      label: entry.group || '未分组',
      count: countMap.get(entry.group) ?? 0,
    }));
  }, [allGrouped, filteredGroups]);

  const effectiveGroup = selectedGroup !== null && existingGroups.includes(selectedGroup)
    ? selectedGroup
    : null;

  const tableLinks = useMemo(() => {
    const ordered = filteredGroups.flatMap((group) => group.items);
    if (effectiveGroup === null) {
      return ordered;
    }
    return ordered.filter((item) => (item.platformGroup || '') === effectiveGroup);
  }, [filteredGroups, effectiveGroup]);

  const handleReveal = useCallback(async (link: InfrastructurePlatformLinkVO) => {
    if (sessionExpired) {
      notify('门户会话已失效，请回到门户重新进入本控制台', { tone: 'warning' });
      return;
    }
    if (revealingIds.has(link.id)) {
      return;
    }
    setRevealingIds((prev) => new Set(prev).add(link.id));
    try {
      const secret = await revealPlatformLinkSecret(link.id);
      setRevealed((prev) => ({
        ...prev,
        [link.id]: { value: secret.value, expiresAt: secret.expiresAt },
      }));
    } catch (error) {
      notify(errorTextOf(error), { tone: 'warning' });
    } finally {
      setRevealingIds((prev) => {
        const next = new Set(prev);
        next.delete(link.id);
        return next;
      });
    }
  }, [sessionExpired, revealingIds]);

  const hideSecret = useCallback((id: number) => {
    setRevealed((prev) => {
      const next = { ...prev };
      delete next[id];
      return next;
    });
  }, []);

  const handleCopySecret = useCallback(async (link: InfrastructurePlatformLinkVO) => {
    if (sessionExpired) {
      notify('门户会话已失效，请回到门户重新进入本控制台', { tone: 'warning' });
      return;
    }
    if (copyingIds.has(link.id)) {
      return;
    }
    setCopyingIds((prev) => new Set(prev).add(link.id));
    try {
      // 复制一律走 copy 端点（不复用 reveal 结果）：显示与复制各写一条审计
      const secret = await copyPlatformLinkSecret(link.id);
      // 口令类复制不回显内容（preview: false，密文不入 toast）
      await copyWithToast(secret.value, '密码', { preview: false });
    } catch (error) {
      notify(errorTextOf(error), { tone: 'warning' });
    } finally {
      setCopyingIds((prev) => {
        const next = new Set(prev);
        next.delete(link.id);
        return next;
      });
    }
  }, [sessionExpired, copyingIds]);

  const copyText = useCallback(async (value: string, label: string) => {
    await copyWithToast(value, label);
  }, []);

  const handleDelete = useCallback(async (link: InfrastructurePlatformLinkVO) => {
    if (sessionExpired) {
      notify('门户会话已失效，请回到门户重新进入本控制台', { tone: 'warning' });
      return;
    }
    if (deletingIds.has(link.id)) {
      return;
    }
    setDeletingIds((prev) => new Set(prev).add(link.id));
    try {
      await deletePlatformLink(link.id);
      notify(`已删除「${link.linkName}」`, { tone: 'success' });
      hideSecret(link.id);
      await load();
    } catch (error) {
      notify(errorTextOf(error), { tone: 'warning' });
    } finally {
      setDeletingIds((prev) => {
        const next = new Set(prev);
        next.delete(link.id);
        return next;
      });
    }
  }, [sessionExpired, deletingIds, hideSecret, load]);

  const openCreate = useCallback(() => {
    setEditing(null);
    setModalOpen(true);
  }, []);

  const openEdit = useCallback((link: InfrastructurePlatformLinkVO) => {
    setEditing(link);
    setModalOpen(true);
  }, []);

  const navigateConsoleRoute = useNavigate();
  const goConnectionsForEnv = useCallback(() => {
    if (!envFilter.trim()) {
      return;
    }
    goConnectionsFromPlatformLinks(envFilter, navigateConsoleRoute);
  }, [envFilter, navigateConsoleRoute]);

  const quickActions: QuickAction[] = useMemo(() => [
    { id: 'links/create', label: '新增链接', hint: 'create', run: openCreate },
    { id: 'links/toggle-readout', label: '收起/展开概览', hint: 'collapse', run: toggleOverview },
    { id: 'links/reload', label: '重新读取平台链接', hint: 'reload cd', run: load },
  ], [openCreate, toggleOverview, load]);

  const columns = useMemo<ConsoleTableColumn<InfrastructurePlatformLinkVO>[]>(() => [
    {
      key: 'linkName',
      title: '名称',
      width: 128,
      sortKind: 'text',
      sortValue: (link) => link.linkName,
      searchText: (link) => link.linkName,
      render: (_: unknown, link) => (
        <Typography.Text strong className="platform-link-title-text" ellipsis={{ tooltip: link.linkName }}>
          {link.linkName}
        </Typography.Text>
      ),
    },
    {
      key: 'platformGroup',
      title: '分组',
      width: 82,
      sortKind: 'text',
      sortValue: (link) => link.platformGroup || '未分组',
      searchText: (link) => link.platformGroup || '未分组',
      render: (_: unknown, link) => (
        <SemanticTag tone="neutral" title={link.platformGroup || '未分组'}>
          {link.platformGroup || '未分组'}
        </SemanticTag>
      ),
    },
    {
      key: 'environment',
      title: '环境',
      width: 64,
      sortKind: 'text',
      sortValue: (link) => (link.environment ? connectionEnvironmentLabel(link.environment) : ''),
      searchText: (link) => (link.environment ? `${link.environment} ${connectionEnvironmentLabel(link.environment)}` : ''),
      render: (_: unknown, link) => <PlatformLinkEnvTag environment={link.environment} />,
    },
    {
      key: 'url',
      title: '访问地址',
      width: 'auto',
      sortKind: 'text',
      sortValue: (link) => link.url,
      searchText: (link) => link.url,
      render: (_: unknown, link) => (
        <PlatformLinkUrlCell link={link} onCopyText={copyText} />
      ),
    },
    {
      key: 'credentials',
      title: '账号 / 凭据',
      width: 206,
      searchText: (link) => link.account || '',
      render: (_: unknown, link) => (
        <PlatformLinkCredentialCell
          link={link}
          secret={revealed[link.id]}
          revealing={revealingIds.has(link.id)}
          copying={copyingIds.has(link.id)}
          onReveal={() => { void handleReveal(link); }}
          onHide={() => hideSecret(link.id)}
          onCopySecret={() => { void handleCopySecret(link); }}
          onCopyText={copyText}
        />
      ),
    },
    {
      key: 'remark',
      title: '备注',
      width: 108,
      sortKind: 'text',
      sortValue: (link) => link.remark || '',
      searchText: (link) => link.remark || '',
      render: (_: unknown, link) => (link.remark ? (
        <Typography.Text
          type="secondary"
          className="platform-link-remark-text"
          ellipsis={{ tooltip: link.remark }}
        >
          {link.remark}
        </Typography.Text>
      ) : (
        <Typography.Text type="secondary">—</Typography.Text>
      )),
    },
    {
      key: 'updatedAt',
      title: '更新信息',
      width: 94,
      sortKind: 'time',
      sortValue: (link) => {
        if (!link.updatedAt) {
          return '';
        }
        const ts = new Date(link.updatedAt).getTime();
        return Number.isFinite(ts) ? ts : '';
      },
      searchText: (link) => `${link.updatedBy || ''} ${formatPlatformLinkUpdatedAt(link.updatedAt)}`,
      render: (_: unknown, link) => <PlatformLinkUpdatedCell link={link} />,
    },
    {
      key: 'actions',
      title: '操作',
      width: 118,
      align: 'right',
      resizable: false,
      searchable: false,
      render: (_: unknown, link) => (
        <PlatformLinkActionsCell
          link={link}
          deleting={deletingIds.has(link.id)}
          configPermission={CONFIG_PERMISSION}
          onEdit={() => openEdit(link)}
          onDelete={() => { void handleDelete(link); }}
        />
      ),
    },
  ], [
    revealed,
    revealingIds,
    copyingIds,
    deletingIds,
    handleReveal,
    hideSecret,
    handleCopySecret,
    copyText,
    openEdit,
    handleDelete,
  ]);

  const importFileRef = React.useRef<HTMLInputElement | null>(null);
  const [transferBusy, setTransferBusy] = useState(false);

  const handleExportJson = useCallback(async () => {
    setTransferBusy(true);
    try {
      const payload = await exportPlatformLinks();
      downloadText(
        `platform-links-${exportDateStamp()}.json`,
        JSON.stringify(payload, null, 2),
        'application/json;charset=utf-8',
      );
      notify('已导出平台链接 JSON（不含明文密码）', { tone: 'success' });
    } catch (error) {
      notify(errorTextOf(error), { tone: 'warning' });
    } finally {
      setTransferBusy(false);
    }
  }, []);

  const handleImportFile = useCallback(async (event: React.ChangeEvent<HTMLInputElement>) => {
    const file = event.target.files?.[0];
    event.target.value = '';
    if (!file) {
      return;
    }
    setTransferBusy(true);
    try {
      const raw = await file.text();
      const parsed = JSON.parse(raw) as unknown;
      const body = parsePlatformLinksImport(parsed);
      await importPlatformLinks(body);
      notify('平台链接 JSON 导入成功，已刷新列表', { tone: 'success' });
      await load();
    } catch (error) {
      notify(error instanceof SyntaxError
        ? '导入文件不是合法的 JSON 格式'
        : error instanceof Error ? error.message : errorTextOf(error), { tone: 'warning' });
    } finally {
      setTransferBusy(false);
    }
  }, [load]);

  if (!token) {
    return (
      <div className="platform-links-page page-panel">
        <ConsoleSessionGate />
      </div>
    );
  }

  if (!permissionsLoaded && !sessionExpired) {
    return (
      <div className="platform-links-page page-panel">
        <PanelSkeleton rows={6} ariaLabel="正在加载平台链接" />
      </div>
    );
  }

  if (!canView) {
    return (
      <div className="platform-links-page page-panel">
        {permissionsFailed || sessionExpired ? (
          <PermissionStateResult sessionExpired={sessionExpired} />
        ) : (
          <Result
            status="403"
            title="无平台链接查看权限"
            subTitle="当前账号缺少 infra:resource-locator:view 权限，请联系管理员授权后刷新"
          />
        )}
      </div>
    );
  }

  const hasActiveFilter = effectiveGroup !== null || Boolean(keyword.trim() || envFilter);

  return (
    <div className="platform-links-page page-panel">
      <PageMasthead
        className="platform-links-header"
        title="平台链接"
        subtitle="内部平台跳转地址与凭据；显示与复制均留审计"
        titleExtras={(
          <Button
            type="text"
            size="small"
            className="infra-chrome-toggle"
            data-infra-chrome-toggle
            aria-expanded={!overviewCollapsed}
            title={overviewCollapsed ? '展开概览（平台链接读数带）' : '收起概览，给平台链接表让出高度'}
            onClick={toggleOverview}
            style={{ marginLeft: 'auto' }}
          >
            {overviewCollapsed ? '展开概览' : '收起概览'}
          </Button>
        )}
        aside={(
          <Space>
            <div className="platform-links-search">
              <SearchInput
                value={keyword}
                ariaLabel="搜索平台链接"
                placeholder="搜索平台 / 名称 / 环境 / 地址 / 账号"
                onDebouncedChange={setKeyword}
                fetchSuggestions={async () => []}
              />
            </div>
            {envFilter ? (
              <SemanticTag tone="info" closable onClose={() => setEnvFilter('')}>
                环境：{envFilter}
              </SemanticTag>
            ) : null}
            {effectiveGroup !== null || keyword.trim() || envFilter ? (
              <span className="platform-links-reset-quiet">
                <ResetFiltersButton
                  variant="quiet"
                  onClick={() => { setKeyword(''); setEnvFilter(''); setSelectedGroup(null); }}
                />
              </span>
            ) : null}
            <Button
              size="small"
              icon={<DownloadOutlined />}
              loading={transferBusy}
              onClick={() => void handleExportJson()}
            >
              导出
            </Button>
            {canConfig ? (
              <>
                <input
                  ref={importFileRef}
                  type="file"
                  accept=".json,application/json"
                  style={{ display: 'none' }}
                  aria-label="选择要导入的平台链接 JSON 文件"
                  onChange={(event) => void handleImportFile(event)}
                />
                <Button
                  size="small"
                  icon={<UploadOutlined />}
                  loading={transferBusy}
                  onClick={() => importFileRef.current?.click()}
                >
                  导入
                </Button>
              </>
            ) : null}
            <PermissionButton
              permission={CONFIG_PERMISSION}
              type="primary"
              icon={<PlusOutlined />}
              className="platform-links-add"
              aria-label="新增链接"
              title="新增链接"
              onClick={openCreate}
            >
              <span className="platform-links-add-label">新增链接</span>
            </PermissionButton>
          </Space>
        )}
      />
      <PageFamilyTabs active="platform-links" />

      {overviewCollapsed ? null : (
        <ReadoutBand
          ariaLabel="平台链接读数"
          items={[
            { key: 'total', value: links.length.toLocaleString(), label: '平台链接' },
            { key: 'groups', value: existingGroups.length.toLocaleString(), label: '分组' },
            {
              key: 'secrets',
              value: links.filter((link) => link.hasSecret).length.toLocaleString(),
              label: '含密码凭据',
            },
          ]}
          scope={
            hasActiveFilter
              ? `匹配 ${tableLinks.length.toLocaleString()} 条`
              : '横向列头台账'
          }
        />
      )}

      <div className="infra-notice-strip">
        <SessionExpiredNotice />
      </div>

      {loading && links.length === 0 && (
        <PanelSkeleton rows={6} ariaLabel="正在加载平台链接" />
      )}

      {!loading && loadError && (
        sessionExpired ? (
          <PermissionStateResult sessionExpired />
        ) : (
          <LoadFailureAlert
            title="平台链接加载失败"
            description={loadError}
            onRetry={() => { void load(); }}
          />
        )
      )}

      {!loading && !loadError && links.length === 0 && (
        <EmptyState
          description={canConfig
            ? '还没有平台链接：登记公司内部平台（如 hermes、loki、代码扫描）的地址与凭据后，团队即可在此一站跳转'
            : '还没有平台链接；如需登记，请联系有配置权限的管理员'}
          hint="下一步：新增第一条后，团队可在此一站跳转"
        >
          {canConfig && (
            <Button type="primary" icon={<PlusOutlined />} onClick={openCreate}>
              新增第一条
            </Button>
          )}
        </EmptyState>
      )}

      {!loadError && links.length > 0 && existingGroups.length > 1 ? (
        <div className="platform-links-group-bar" role="tablist" aria-label="按分组筛选平台链接">
          <button
            type="button"
            role="tab"
            aria-selected={effectiveGroup === null}
            className={`platform-links-group-pill${effectiveGroup === null ? ' is-active' : ''}`}
            onClick={() => setSelectedGroup(null)}
          >
            <span>全部</span>
            <span className="platform-links-group-pill-count">({baseFilteredLinks.length})</span>
          </button>
          {groupPills.map((pill) => (
            <button
              key={pill.group || '__ungrouped__'}
              type="button"
              role="tab"
              aria-selected={effectiveGroup === pill.group}
              className={`platform-links-group-pill${effectiveGroup === pill.group ? ' is-active' : ''}`}
              title={pill.label}
              onClick={() => setSelectedGroup(pill.group)}
            >
              <span className="platform-links-group-pill-label">{pill.label}</span>
              <span className="platform-links-group-pill-count">({pill.count})</span>
            </button>
          ))}
        </div>
      ) : null}

      {!loading && !loadError && links.length > 0 && tableLinks.length === 0 && hasActiveFilter ? (
        <EmptyState description={`没有匹配${[
          keyword.trim() ? `「${keyword.trim()}」` : '',
          envFilter ? `环境「${envFilter}」` : '',
          effectiveGroup !== null ? `分组「${effectiveGroup || '未分组'}」` : '',
        ].filter(Boolean).join(' + ')}的平台链接`}
          hint={envFilter
            ? '该环境还没有登记平台链接——连接中心有同环境的连接与资源上下文'
            : '清掉筛选条件即可回到全部平台链接'}
        >
          <ResetFiltersButton
            size="small"
            onClick={() => { setKeyword(''); setEnvFilter(''); setSelectedGroup(null); }}
          />
          {envFilter ? (
            <Button size="small" onClick={goConnectionsForEnv}>去连接中心看「{envFilter}」环境</Button>
          ) : null}
        </EmptyState>
      ) : null}

      {!loadError && hasActiveFilter && tableLinks.length > 0 ? (
        <Typography.Text type="secondary" className="platform-link-match-count">
          匹配 {tableLinks.length.toLocaleString()} 条
          {effectiveGroup !== null
            ? ` · 分组「${effectiveGroup || '未分组'}」`
            : ` · ${filteredGroups.length} 个分组`}
        </Typography.Text>
      ) : null}

      {!loadError && tableLinks.length > 0 ? (
        <div className="platform-links-table-wrap">
          <ConsoleTable<InfrastructurePlatformLinkVO>
            tableId="platform-links"
            storageKey="infra.platformLinks.colWidths.v1"
            density="list"
            fitToContainer
            search="auto"
            searchPlaceholder="在当前平台链接表中查找…"
            rowKey={(row) => String(row.id)}
            rowClassName={() => 'platform-link-row'}
            data={tableLinks}
            columns={columns}
            scroll={TABLE_SCROLL}
            minWidthOf={(key) => (key === 'actions' ? 118 : key === 'environment' ? 64 : undefined)}
            pagination={{ pageSize: 20, showSizeChanger: true, visibility: 'overflow' }}
          />
        </div>
      ) : null}

      <PlatformLinkEditModal
        open={modalOpen}
        editing={editing}
        existingGroups={existingGroups}
        onCancel={() => setModalOpen(false)}
        onSaved={() => {
          setModalOpen(false);
          void load();
        }}
      />
      <QuickCommandPalette actions={quickActions} />
    </div>
  );
}
