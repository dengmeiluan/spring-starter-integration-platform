import React, { useCallback, useEffect, useMemo, useState } from 'react';
import {
  Button,
  Card,
  Empty,
  Result,
  Skeleton,
  Space,
  Typography,
  message,
} from 'antd';
import EmptyState from '../components/EmptyState';
import SessionExpiredNotice from '../components/SessionExpiredNotice';
import { SearchBox } from '../components/SearchBox';
import { PlusOutlined, ReloadOutlined } from '@ant-design/icons';
import {
  copyPlatformLinkSecret,
  deletePlatformLink,
  listPlatformLinks,
  revealPlatformLinkSecret,
} from '../api/infrastructure';
import type { InfrastructurePlatformLinkVO } from '../api/infrastructure';
import { ApiError } from '../api/request';
import PermissionButton from '../components/PermissionButton';
import { useAuthStore } from '../store/auth';
import { copyWithManualFallback } from '../utils/manualCopy';
import PlatformLinkEditModal from './PlatformLinkEditModal';
import { filterPlatformLinks, groupPlatformLinks, platformLinkErrorText } from './platformLinksView';
import { PlatformLinkCard } from '../features/platform-links/PlatformLinkCard';
import type { RevealedSecret } from '../features/platform-links/PlatformLinkCard';

const VIEW_PERMISSION = 'infra:resource-locator:view';
const CONFIG_PERMISSION = 'infra:resource-locator:config';

/**
 * 平台链接页（薄壳）：只保留状态与动作编排——卡片/凭据/倒计时渲染已下沉到
 * features/platform-links/PlatformLinkCard（Phase C 拆分模式的试点页）。
 */
export default function PlatformLinksPage() {
  const canView = useAuthStore((state) => state.hasPermission(VIEW_PERMISSION));
  const canConfig = useAuthStore((state) => state.hasPermission(CONFIG_PERMISSION));
  const sessionExpired = useAuthStore((state) => state.sessionExpired);
  // 2026-11-13：权限三态——未加载 / 加载失败 / 明确无权限。
  // 此前只有「无权限」一条路径：首屏渲染瞬间（权限还没回来）与网络故障时，
  // 都会先亮一张「无平台链接查看权限」——把加载中与故障说成授权问题。
  const permissionsLoaded = useAuthStore((state) => state.permissionsLoaded);
  const permissionsFailed = useAuthStore((state) => state.permissionsFailed);
  // 没有 token = 根本没建立会话（直接开页面/门户未注入）：不能转骨架，也不能说无权限
  const token = useAuthStore((state) => state.token);
  const [messageApi, contextHolder] = message.useMessage();
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState('');
  const [links, setLinks] = useState<InfrastructurePlatformLinkVO[]>([]);
  // 关键词落 URL（?q=）——另两页筛选全量持久化，本页此前刷新/分享一律丢词
  const [keyword, setKeyword] = useState(
    () => new URLSearchParams(window.location.search).get('q') || '',
  );
  const [revealed, setRevealed] = useState<Record<number, RevealedSecret>>({});
  // 按卡片维度的进行中集合：防连点重复打审计写接口（reveal/copy 各写一条审计）；
  // delete 同族——慢网下 Popconfirm 秒关、界面零反馈，连点会打出第二个删除请求
  const [revealingIds, setRevealingIds] = useState<Set<number>>(new Set());
  const [copyingIds, setCopyingIds] = useState<Set<number>>(new Set());
  const [deletingIds, setDeletingIds] = useState<Set<number>>(new Set());
  const [modalOpen, setModalOpen] = useState(false);
  const [editing, setEditing] = useState<InfrastructurePlatformLinkVO | null>(null);

  const load = useCallback(async () => {
    setLoading(true);
    setLoadError('');
    try {
      const data = await listPlatformLinks();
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
    load();
  }, [load]);

  // 关键词回写 URL（replaceState 无历史条目；shim 包装保 hash），刷新/分享不丢
  useEffect(() => {
    const params = new URLSearchParams(window.location.search);
    const trimmed = keyword.trim();
    if (trimmed) {
      params.set('q', trimmed);
    } else {
      params.delete('q');
    }
    const qs = params.toString();
    window.history.replaceState(null, '', qs ? `${window.location.pathname}?${qs}` : window.location.pathname);
  }, [keyword]);

  const groups = useMemo(
    () => groupPlatformLinks(filterPlatformLinks(links, keyword)),
    [links, keyword],
  );
  const existingGroups = useMemo(
    () => [...new Set(links.map((item) => item.platformGroup))],
    [links],
  );

  const errorTextOf = (error: unknown) => {
    const apiError = error instanceof ApiError ? error : null;
    return platformLinkErrorText(apiError?.domainCode ?? '', apiError?.message);
  };

  const handleReveal = async (link: InfrastructurePlatformLinkVO) => {
    if (sessionExpired) {
      messageApi.warning('门户会话已失效，请回到门户重新进入本控制台');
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
      messageApi.error(errorTextOf(error));
    } finally {
      setRevealingIds((prev) => {
        const next = new Set(prev);
        next.delete(link.id);
        return next;
      });
    }
  };

  const hideSecret = (id: number) => {
    setRevealed((prev) => {
      const next = { ...prev };
      delete next[id];
      return next;
    });
  };

  const handleCopySecret = async (link: InfrastructurePlatformLinkVO) => {
    if (sessionExpired) {
      messageApi.warning('门户会话已失效，请回到门户重新进入本控制台');
      return;
    }
    if (copyingIds.has(link.id)) {
      return;
    }
    setCopyingIds((prev) => new Set(prev).add(link.id));
    try {
      // 复制一律走 copy 端点（不复用 reveal 结果）：显示与复制各写一条审计
      const secret = await copyPlatformLinkSecret(link.id);
      // 剪贴板失败不再混入 API 错误文案：手动复制抽屉已接管（内容全选待 Ctrl+C）；
      // 216 批：copied-unverified 同样算成功（乐观路径，假成功靠 toast 摘要核对）
      const outcome = await copyWithManualFallback(secret.value, '密码');
      if (outcome !== 'manual') {
        messageApi.success('密码已复制到剪贴板');
      }
    } catch (error) {
      messageApi.error(errorTextOf(error));
    } finally {
      setCopyingIds((prev) => {
        const next = new Set(prev);
        next.delete(link.id);
        return next;
      });
    }
  };

  const copyText = async (value: string, label: string) => {
    const outcome = await copyWithManualFallback(value, label);
    if (outcome !== 'manual') {
      messageApi.success(`${label}已复制`);
    }
  };

  const handleDelete = async (link: InfrastructurePlatformLinkVO) => {
    if (sessionExpired) {
      messageApi.warning('门户会话已失效，请回到门户重新进入本控制台');
      return;
    }
    if (deletingIds.has(link.id)) {
      return;
    }
    setDeletingIds((prev) => new Set(prev).add(link.id));
    try {
      await deletePlatformLink(link.id);
      messageApi.success(`已删除「${link.linkName}」`);
      hideSecret(link.id);
      await load();
    } catch (error) {
      messageApi.error(errorTextOf(error));
    } finally {
      setDeletingIds((prev) => {
        const next = new Set(prev);
        next.delete(link.id);
        return next;
      });
    }
  };

  const openCreate = () => {
    setEditing(null);
    setModalOpen(true);
  };
  const openEdit = (link: InfrastructurePlatformLinkVO) => {
    setEditing(link);
    setModalOpen(true);
  };

  // 会话失效时 permissionsLoaded 被置回 false——那种情况要立刻说「会话已失效」，
  // 而不是继续转骨架（骨架无限循环是比报错更糟的一种沉默）。
  if (!token) {
    return (
      <div className="platform-links-page page-panel">
        {contextHolder}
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
      <div className="platform-links-page page-panel">
        {contextHolder}
        <div className="infra-state-loading" aria-busy="true">
          <Skeleton active title={false} paragraph={{ rows: 6 }} />
        </div>
      </div>
    );
  }

  if (!canView) {
    return (
      <div className="platform-links-page page-panel">
        {contextHolder}
        {permissionsFailed || sessionExpired ? (
          <Result
            status="warning"
            title="会话或权限状态不可用"
            subTitle={sessionExpired
              ? '门户会话已失效，请回到门户重新进入本控制台'
              : '权限集未成功加载（网络或服务异常）。这不代表缺少授权——刷新重试即可。'}
                        extra={sessionExpired ? (
              // 会话过期时重载没用：按钮只承诺「再检测一次」，并说明怎么真正恢复
              <Button
                icon={<ReloadOutlined />}
                onClick={() => window.location.reload()}
                title="重新检测不会恢复过期会话；若仍不可用，请回门户重新登录后再进入本控制台"
              >
                重新检测
              </Button>
            ) : (
              // 网络/服务异常时重载是真办法
              <Button icon={<ReloadOutlined />} onClick={() => window.location.reload()}>
                重新加载
              </Button>
            )}
          />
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

  return (
    <div className="platform-links-page page-panel">
      {contextHolder}
      <div className="platform-links-header page-masthead">
        <div className="page-masthead-main">
          <Typography.Title level={1} className="page-masthead-title">平台链接</Typography.Title>
          <Typography.Paragraph type="secondary" className="platform-links-subtitle page-masthead-subtitle">
            集中维护公司内部平台（hermes / loki / 代码扫描等）的跳转地址与凭据；凭据加密存储，显示与复制均留审计
          </Typography.Paragraph>
        </div>
        <Space wrap className="page-masthead-aside">
          <div className="platform-links-search">
            <SearchBox
              value={keyword}
              placeholder="搜索平台 / 名称 / 环境 / 地址 / 账号"
              onDebouncedChange={setKeyword}
              fetchSuggestions={async () => []}
            />
          </div>
          <PermissionButton
            permission={CONFIG_PERMISSION} type="primary" icon={<PlusOutlined />} onClick={openCreate}
          >
            新增链接
          </PermissionButton>
        </Space>
      </div>

      {/* 坐标台（2026-11-13）：读数带与另两页同一条横向带、同一套量级——
          链接总数 / 分组 / 含密码凭据，右端是范围说明。 */}
      <section className="infra-readout-band" aria-label="平台链接读数">
        <div className="infra-readout-cell">
          <span className="infra-readout-value">{links.length.toLocaleString()}</span>
          <span className="infra-readout-label">平台链接</span>
        </div>
        <div className="infra-readout-cell">
          <span className="infra-readout-value">{existingGroups.length.toLocaleString()}</span>
          <span className="infra-readout-label">分组</span>
        </div>
        <div className="infra-readout-cell">
          <span className="infra-readout-value">
            {links.filter((link) => link.hasSecret).length.toLocaleString()}
          </span>
          <span className="infra-readout-label">含密码凭据</span>
        </div>
        <span className="infra-readout-note">
          {keyword.trim()
            ? `匹配 ${groups.reduce((sum, group) => sum + group.items.length, 0).toLocaleString()} 条`
            : '按分组索引'}
        </span>
      </section>

      {/* 标题下 notice-strip 预留位（三页同款）：横幅出现/消失不再推动下方内容 */}
      <div className="infra-notice-strip">
        <SessionExpiredNotice />
      </div>

      {/* 骨架只在首载（无旧数据可看）出现：保存/删除后的重载是"旧数据仍在手"的后台
          刷新，整页闪骨架+分组重排的跳变比短暂无反馈更伤丝滑感 */}
      {loading && links.length === 0 && (
        <div className="platform-links-grid">
          {[0, 1, 2].map((index) => (
            <Card key={index} size="small"><Skeleton active paragraph={{ rows: 3 }} /></Card>
          ))}
        </div>
      )}

      {!loading && loadError && (
        <Result
          status="warning"
          title="平台链接加载失败"
          subTitle={loadError}
          extra={sessionExpired
            ? '门户会话已失效，请回到门户重新进入本控制台'
            : <Button icon={<ReloadOutlined />} onClick={load}>重试</Button>}
        />
      )}

      {!loading && !loadError && links.length === 0 && (
        <Empty
          image={Empty.PRESENTED_IMAGE_SIMPLE}
          description={canConfig
            ? '还没有平台链接：登记公司内部平台（如 hermes、loki、代码扫描）的地址与凭据后，团队即可在此一站跳转'
            : '还没有平台链接；如需登记，请联系有配置权限的管理员'}
        >
          {canConfig && (
            <Button type="primary" icon={<PlusOutlined />} onClick={openCreate}>
              新增第一条
            </Button>
          )}
        </Empty>
      )}

      {!loading && !loadError && links.length > 0 && groups.length === 0 && (
        <EmptyState description={`没有匹配「${keyword.trim()}」的平台链接，换个关键词试试`} />
      )}

      {!loadError && keyword.trim() && groups.length > 0 ? (
        <Typography.Text type="secondary" className="platform-link-match-count">
          匹配 {groups.reduce((sum, g) => sum + g.items.length, 0)} 条 · {groups.length} 个分组
        </Typography.Text>
      ) : null}

      {!loadError && groups.map((group) => (
        <section key={group.group} className="platform-link-group">
          {/* 2026-11-19：原 level={5}，而页标题已是 h1 → 读屏按标题导航会从 h1 直接跳到 h5。
              分组是 h1 之下的一级区块，用 h2；字号由 CSS 显式声明，视觉不变。 */}
          <Typography.Title level={2}>
            {group.group || '未分组'} <Typography.Text type="secondary">×{group.items.length}</Typography.Text>
          </Typography.Title>
          <div className="platform-links-grid">
            {group.items.map((link) => (
              <PlatformLinkCard
                key={link.id}
                link={link}
                secret={revealed[link.id]}
                revealing={revealingIds.has(link.id)}
                copying={copyingIds.has(link.id)}
                deleting={deletingIds.has(link.id)}
                configPermission={CONFIG_PERMISSION}
                onReveal={() => handleReveal(link)}
                onHide={() => hideSecret(link.id)}
                onCopySecret={() => handleCopySecret(link)}
                onCopyText={copyText}
                onEdit={() => openEdit(link)}
                onDelete={() => handleDelete(link)}
              />
            ))}
          </div>
        </section>
      ))}

      <PlatformLinkEditModal
        open={modalOpen}
        editing={editing}
        existingGroups={existingGroups}
        onCancel={() => setModalOpen(false)}
        onSaved={() => {
          setModalOpen(false);
          load();
        }}
      />
    </div>
  );
}
