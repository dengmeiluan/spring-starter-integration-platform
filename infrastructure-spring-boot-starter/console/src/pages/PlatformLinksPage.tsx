import React, { useCallback, useEffect, useMemo, useState } from 'react';
import {
  Button,
  Card,
  Empty,
  Result,
  Skeleton,
  Space,
  Tag,
  Typography,
} from 'antd';
import EmptyState from '../components/EmptyState';
import SessionExpiredNotice from '../components/SessionExpiredNotice';
// 2026-11-19 R23b：本页 message.useMessage() 迁 notify 单源（ConsoleApp 全局挂载的
// NoticeHost 承载）——useMessage 虽有 contextHolder 不踩静默坑，但两条反馈链路并存
// 本身就是漂移源；文案逐字不变，error 档 notify 无对应落最近警示档 warning（R23a 同口径）。
import { notify } from '../components/NoticeHost';
import { SearchBox } from '../components/SearchBox';
import { DownOutlined, PlusOutlined, ReloadOutlined, UpOutlined } from '@ant-design/icons';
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
// 2026-11-19：读数带可收起——与连接页/服务配置页同一个 hook、各记各的偏好键。
import { useChromeCollapse } from '../hooks/useChromeCollapse';
// 2026-11-22 波14 W-A6·任务6：空态「去连接中心看该环境」指路——复用卡片次级动作
// 同一出口 goConnectionsFromPlatformLinks（URL 构造/from 返回条/postMessage 双轨
// 全在 crossModuleNav 单源，本页不另拼一份裸 URL）。
import { goConnectionsFromPlatformLinks } from './crossModuleNav';
import { useNavigate } from '../shell/reactRouterShim';
// B4：KeepAlive 二次进入的 ?q= 深链重读（另三页 usePageUrlParamSync 同款接线）
import { usePageUrlParamSync } from '../hooks/usePageUrlParamSync';
import PageQuickPalette, { type QuickAction } from '../components/PageQuickPalette';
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
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState('');
  const [links, setLinks] = useState<InfrastructurePlatformLinkVO[]>([]);
  // 关键词落 URL（?q=）——另两页筛选全量持久化，本页此前刷新/分享一律丢词
  const [keyword, setKeyword] = useState(
    () => new URLSearchParams(window.location.search).get('q') || '',
  );
  // 2026-11-21 波10 R188 平台链接入线成环：?env= 深链消费（跳转方带环境上下文——
  // 连接中心面板「打开平台链接页」经 buildPlatformLinksUrl 带 env 原值）。大小写不
  // 敏感全等比对 environment（跳转方带的就是登记原值，全等必命中；词形不匹配时不筛
  // ——诚实降级，好过空筛）。URL 不落盘（无新 localStorage 键），与 ?q= 同一条
  // 挂载懒初始化 + usePageUrlParamSync 接线。
  const [envFilter, setEnvFilter] = useState(
    () => (new URLSearchParams(window.location.search).get('env') || '').trim(),
  );
  const [revealed, setRevealed] = useState<Record<number, RevealedSecret>>({});
  // 按卡片维度的进行中集合：防连点重复打审计写接口（reveal/copy 各写一条审计）；
  // delete 同族——慢网下 Popconfirm 秒关、界面零反馈，连点会打出第二个删除请求
  const [revealingIds, setRevealingIds] = useState<Set<number>>(new Set());
  const [copyingIds, setCopyingIds] = useState<Set<number>>(new Set());
  const [deletingIds, setDeletingIds] = useState<Set<number>>(new Set());
  const [modalOpen, setModalOpen] = useState(false);
  const [editing, setEditing] = useState<InfrastructurePlatformLinkVO | null>(null);

  // ── 2026-11-19：读数带收起 + 分组分批/折叠（质量对齐三件套）──────────────────
  // 宿主实况同款问题：矮 iframe 里「页头 + 读数带」吃掉小半屏，分组列表被挤到两三行。
  // 与另两页同一个开关语义（收起的是概览、不是内容），偏好键各记各的。
  const { collapsed: overviewCollapsed, toggle: toggleOverview } =
    useChromeCollapse('infra.platform-links.overviewCollapsed.v1');
  // 分组条目分批：列表此前全量渲染，分组多、条目多时一屏滚不到底。每组默认 12 条
  // （与接入与规则页目录同一批次口径）；分组超过 4 个时再给每组折叠头（默认展开）。
  const GROUP_BATCH_SIZE = 12;
  const GROUP_FOLD_THRESHOLD = 4;
  const [groupLimits, setGroupLimits] = useState<Record<string, number>>({});
  // 2026-11-22 跨页域布局残余清零：折叠态持久化（infra.platform-links.foldedGroups.v1，
  // JSON 数组载荷）——此前是会话态 useState，刷新即回全展开，「收起长组」的偏好每次
  // 都要重按。默认展开（未设置=空集，不破坏现有直达习惯）；解析失败/隐私模式静默
  // 降级为本次会话态。组名是稳定标识（platformGroup 原值），跨筛选/深链过滤仍有效。
  const FOLDED_GROUPS_KEY = 'infra.platform-links.foldedGroups.v1';
  const [foldedGroups, setFoldedGroups] = useState<Set<string>>(() => {
    try {
      const parsed: unknown = JSON.parse(window.localStorage.getItem(FOLDED_GROUPS_KEY) || 'null');
      return Array.isArray(parsed)
        ? new Set(parsed.filter((name): name is string => typeof name === 'string'))
        : new Set<string>();
    } catch {
      return new Set<string>();
    }
  });
  useEffect(() => {
    try {
      window.localStorage.setItem(FOLDED_GROUPS_KEY, JSON.stringify([...foldedGroups]));
    } catch { /* 隐私模式：忽略 */ }
  }, [foldedGroups]);
  const limitOfGroup = (name: string) => groupLimits[name] ?? GROUP_BATCH_SIZE;
  const showMoreInGroup = (name: string) => {
    setGroupLimits((prev) => ({ ...prev, [name]: (prev[name] ?? GROUP_BATCH_SIZE) + GROUP_BATCH_SIZE }));
  };
  const toggleGroupFold = (name: string) => {
    setFoldedGroups((prev) => {
      const next = new Set(prev);
      if (next.has(name)) {
        next.delete(name);
      } else {
        next.add(name);
      }
      return next;
    });
  };

  /* ── R159-P1：分组标签列宽拖拽 + 记忆（cc 左树 railWidth 同款范式）──────────
     148px 死宽装不下长组名（如「数据同步中间件组」）；宽度走 CSS 变量
     --platform-links-group-col（见 platform-links.css），96..320 钳制防拖丢。 */
  const GROUP_COL_DEFAULT = 148;
  const [groupColWidth, setGroupColWidth] = useState<number>(() => {
    try {
      const raw = Number(window.localStorage.getItem('infra.platform-links.groupColWidth.v1'));
      return Number.isFinite(raw) && raw >= 96 && raw <= 320 ? Math.round(raw) : GROUP_COL_DEFAULT;
    } catch {
      return GROUP_COL_DEFAULT;
    }
  });
  useEffect(() => {
    try {
      window.localStorage.setItem('infra.platform-links.groupColWidth.v1', String(groupColWidth));
    } catch { /* 隐私模式：忽略 */ }
  }, [groupColWidth]);
  const startGroupColResize = useCallback((event: React.MouseEvent<HTMLElement>) => {
    event.preventDefault();
    const startX = event.clientX;
    const startWidth = groupColWidth;
    const onMove = (move: MouseEvent) => {
      setGroupColWidth(Math.min(320, Math.max(96, Math.round(startWidth + (move.clientX - startX)))));
    };
    const onUp = () => {
      document.removeEventListener('mousemove', onMove);
      document.removeEventListener('mouseup', onUp);
    };
    document.addEventListener('mousemove', onMove);
    document.addEventListener('mouseup', onUp);
  }, [groupColWidth]);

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

  /* B4：KeepAlive 二次进入的 ?q=/?env= 深链重读。keyword 此前只在挂载时懒初始化读一次
     URL（上方 useState 初值函数）——壳是 hash 路由 + KeepAlive，切走再切回不重挂载，
     他页跳回携带的 ?q= 全部被静默吞掉。接线与另三页同款（usePageUrlParamSync），
     防自覆盖依赖下方回写 effect 走 replaceState 不派发事件。声明在回写 effect
     之前：其依赖数组要引用 refreshConsumed（先声明才不触发 TDZ）。
     R188：env 同认（跳转方带 env 深链二次进入同样要重读）。 */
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
    // B4 consumed 对齐：回写走 replaceState 不派发事件，hook 感知不到词已变——
    // 末尾显式对齐，否则页内改词后他页跳回携同词深链会被同值守卫静默吞掉。
    refreshConsumed();
  }, [keyword, envFilter, refreshConsumed]);

  const groups = useMemo(() => {
    // R188：env 深链先过一遍（大小写不敏感全等），再走既有 keyword 过滤——两个
    // 筛选叠加而不是互斥（面板跳来带 env、用户在落点再搜词是正常动线）。
    const byEnv = envFilter
      ? links.filter((item) => (item.environment || '').trim().toLowerCase() === envFilter.toLowerCase())
      : links;
    return groupPlatformLinks(filterPlatformLinks(byEnv, keyword));
  }, [links, keyword, envFilter]);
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
      // 剪贴板失败不再混入 API 错误文案：手动复制抽屉已接管（内容全选待 Ctrl+C）；
      // 216 批：copied-unverified 同样算成功（乐观路径，假成功靠 toast 摘要核对）
      const outcome = await copyWithManualFallback(secret.value, '密码');
      if (outcome !== 'manual') {
        notify('密码已复制到剪贴板', { tone: 'success' });
      }
    } catch (error) {
      notify(errorTextOf(error), { tone: 'warning' });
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
      notify(`${label}已复制`, { tone: 'success' });
    }
  };

  const handleDelete = async (link: InfrastructurePlatformLinkVO) => {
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
  };

  // 2026-11-19 R52：包 useCallback——普通函数每 render 新引用，quickActions 的
  // useMemo 依赖随之每 render 漂移（memo 形同虚设）；setState 引用恒定，依赖为空。
  const openCreate = useCallback(() => {
    setEditing(null);
    setModalOpen(true);
  }, []);
  /*
   * 空态指路出口（2026-11-22 波14 W-A6·任务6）：「按环境筛无果」最常见来路是
   * R188 的连接中心 env 深链（该环境面板「打开平台链接页」）——回连接中心看同
   * 环境的连接是对称动线。复用卡片次级动作同一出口 goConnectionsFromPlatformLinks
   * （env 精确筛选 + from 返回条 + postMessage 双轨全在单源 helper 里）。仅
   * envFilter 非空时给（纯关键词筛空时连接中心没有对应上下文，清筛选即是出路，
   * 不给第二个钮凑数）。
   */
  const navigateConsoleRoute = useNavigate();
  const goConnectionsForEnv = useCallback(() => {
    if (!envFilter.trim()) {
      return;
    }
    goConnectionsFromPlatformLinks(envFilter, navigateConsoleRoute);
  }, [envFilter, navigateConsoleRoute]);
  const openEdit = (link: InfrastructurePlatformLinkVO) => {
    setEditing(link);
    setModalOpen(true);
  };

  // 会话失效时 permissionsLoaded 被置回 false——那种情况要立刻说「会话已失效」，
  // 而不是继续转骨架（骨架无限循环是比报错更糟的一种沉默）。
  const quickActions: QuickAction[] = useMemo(() => [
    { id: 'links/create', label: '新增链接', hint: 'create', run: openCreate },
    { id: 'links/toggle-readout', label: '收起/展开读数带', hint: 'collapse', run: toggleOverview },
    { id: 'links/reload', label: '重新读取平台链接', hint: 'reload cd', run: load },
  ], [openCreate, toggleOverview, load]);

  /* R49 终审 P1-1:useMemo 原在四态早退之后=条件调用,前移(纯数据数组,语义不变) */

  if (!token) {
    return (
      <div className="platform-links-page page-panel">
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
        <div className="infra-state-loading" aria-busy="true">
          <Skeleton active title={false} paragraph={{ rows: 6 }} />
        </div>
      </div>
    );
  }

  if (!canView) {
    return (
      <div className="platform-links-page page-panel">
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

  /*
   * CMP R15（2026-11-19）：本页动作 + 六页导航进 ⌘K（新增/收起读数走既有处理器）。
   * R38（2026-11-19）：补「重新读取平台链接」——复用既有 load（加载失败时的重试
   * 按钮同一处理器）。两个核实后**不造**的候选：分组折叠没有总开关（toggleGroupFold
   * 是单分组切换，palette 无具体分组上下文）；「打开管理后台」类页面级链接动作不存在
   *（window.open 只在 PlatformLinkCard 卡片内，属于某条链接而非本页动作）。
   * hint 沿 R28 拼音口径（重读 chóng dú→cd，与接入与规则页同词同码）。
   */

  return (

    <div className="platform-links-page page-panel">
      <div className="platform-links-header page-masthead">
        <div className="page-masthead-main">
          <div className="page-masthead-title-row">
            <Typography.Title level={1} className="page-masthead-title">平台链接</Typography.Title>
            {/* 2026-11-19：读数带收起开关——与连接页/服务配置页同一个 infra-chrome-toggle
                形态（含 aria-expanded 与 localStorage 记忆，偏好键各自独立）。
                视觉走内联 style（与 ConnectionPageMasthead 同款值），样式行数配额为 0。 */}
            <button
              type="button"
              className="infra-chrome-toggle"
              data-infra-chrome-toggle
              aria-expanded={overviewCollapsed ? 'false' : 'true'}
              title={overviewCollapsed ? '展开读数带' : '收起读数带，给分组列表让出高度'}
              onClick={toggleOverview}
              style={{
                marginLeft: 'auto',
                border: 'none',
                background: 'transparent',
                color: 'inherit',
                cursor: 'pointer',
                fontSize: 12,
                padding: '2px 6px',
                borderRadius: 4,
                display: 'inline-flex',
                alignItems: 'center',
                gap: 4,
                opacity: 0.72,
              }}
            >
              {overviewCollapsed ? '展开读数' : '收起读数'}
              {overviewCollapsed ? <DownOutlined /> : <UpOutlined />}
            </button>
          </div>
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
          {/* R188 env 深链的可视 + 可解除形态：胶囊显示当前环境筛选，关闭即清
              （URL env 参数由下方回写 effect 同步抹掉，刷新/分享不复活）。 */}
          {envFilter ? (
            <Tag closable onClose={() => setEnvFilter('')}>
              环境：{envFilter}
            </Tag>
          ) : null}
          <PermissionButton
            permission={CONFIG_PERMISSION} type="primary" icon={<PlusOutlined />} onClick={openCreate}
          >
            新增链接
          </PermissionButton>
        </Space>
      </div>

      {/* 坐标台（2026-11-13）：读数带与另两页同一条横向带、同一套量级——
          链接总数 / 分组 / 含密码凭据，右端是范围说明。
          2026-11-19：可收起（infra.platform-links.overviewCollapsed.v1）——收起时数字格
          不渲染、右端说明保留；搜索/新增在页头 aside，本来就不受影响（参照服务配置页）。 */}
      <section className="infra-readout-band" aria-label="平台链接读数">
        {overviewCollapsed ? null : (
          <>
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
          </>
        )}
        <span className="infra-readout-note">
          {keyword.trim() || envFilter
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

      {!loading && !loadError && links.length > 0 && groups.length === 0 && (keyword.trim() || envFilter) ? (
        <EmptyState description={`没有匹配${[keyword.trim() ? `「${keyword.trim()}」` : '', envFilter ? `环境「${envFilter}」` : ''].filter(Boolean).join(' + ')}的平台链接`}
          hint={envFilter
            ? `该环境还没有登记平台链接——连接中心有同环境的连接与资源上下文`
            : '清掉关键词即可回到全部分组'}
        >
          {/*
            空态行动钮（2026-11-22 波14 W-A6·任务6）：清筛选（词+环境一键清，URL 参数
            由回写 effect 同步抹掉）+ env 深链来路的对称指路（连接中心同环境）。
          */}
          <Button size="small" onClick={() => { setKeyword(''); setEnvFilter(''); }}>清筛选</Button>
          {envFilter ? (
            <Button size="small" onClick={goConnectionsForEnv}>去连接中心看「{envFilter}」环境</Button>
          ) : null}
        </EmptyState>
      ) : null}

      {!loadError && (keyword.trim() || envFilter) && groups.length > 0 ? (
        <Typography.Text type="secondary" className="platform-link-match-count">
          匹配 {groups.reduce((sum, g) => sum + g.items.length, 0)} 条 · {groups.length} 个分组
        </Typography.Text>
      ) : null}

      {!loadError && groups.length > 0 ? (
        /* R159-P1：分组列表统一容器——CSS 变量（标签列宽）与拖拽手柄的落点；
           手柄跨全部组高（top/bottom 拉满），拖一次改所有分组的标签列。 */
        <div
          className="platform-links-groups"
          style={{ '--platform-links-group-col': `${groupColWidth}px` } as React.CSSProperties}
        >
        {/*
          R159-P1 手柄（cc 左树 rail-handle 判例 + 键盘调宽）：←/→ ±8、Shift ±24、
          Home 复位（与双击同语义），钳制与鼠标拖拽同界。
        */}
        <div
          className="platform-links-group-handle"
          role="separator"
          aria-orientation="vertical"
          aria-label="拖拽调整分组标签列宽度，双击恢复默认"
          title="拖拽调整分组标签列宽度；双击恢复 148px"
          tabIndex={0}
          aria-valuemin={96}
          aria-valuemax={320}
          aria-valuenow={groupColWidth}
          onMouseDown={startGroupColResize}
          onDoubleClick={() => setGroupColWidth(GROUP_COL_DEFAULT)}
          onKeyDown={(event) => {
            const step = event.shiftKey ? 24 : 8;
            if (event.key === 'ArrowLeft' || event.key === 'ArrowRight') {
              event.preventDefault();
              const delta = event.key === 'ArrowLeft' ? -step : step;
              setGroupColWidth(Math.min(320, Math.max(96, groupColWidth + delta)));
            } else if (event.key === 'Home') {
              event.preventDefault();
              setGroupColWidth(GROUP_COL_DEFAULT);
            }
          }}
        />
        {groups.map((group) => {
        // 2026-11-19：分组三件套——批次（每组默认 12 条）、折叠头（分组 >4 个时）、
        // 「显示更多」出口。折叠默认展开；收起时条目整块不渲染（不是视觉隐藏）。
        const foldable = groups.length > GROUP_FOLD_THRESHOLD;
        const folded = foldable && foldedGroups.has(group.group);
        const visibleItems = group.items.slice(0, limitOfGroup(group.group));
        const hiddenCount = group.items.length - visibleItems.length;
        return (
          <section key={group.group} className="platform-link-group">
            {/* 2026-11-19：原 level={5}，而页标题已是 h1 → 读屏按标题导航会从 h1 直接跳到 h5。
                分组是 h1 之下的一级区块，用 h2；字号由 CSS 显式声明，视觉不变。
                包一层 group-head 是为了给折叠头按钮一个不占条目列的落点（标题仍在
                148px 标签列，样式选择器已同步改到 .platform-link-group-head 下）。 */}
            <div className="platform-link-group-head">
              {/* R159-P1：组名挂 title——标签列拖到多宽都可能被长组名截断，悬停看全名 */}
              <Typography.Title level={2} title={group.group || '未分组'}>
                {group.group || '未分组'} <Typography.Text type="secondary">×{group.items.length}</Typography.Text>
              </Typography.Title>
              {foldable ? (
                /* 2026-11-19：折叠头按钮视觉在 platform-links.css（.platform-link-group-head
                   下，字号 group 档 = 12px、圆角 md 档 = 4px，与原内联同值）。 */
                <button
                  type="button"
                  className="infra-chrome-toggle"
                  aria-expanded={!folded}
                  title={folded ? '展开该分组' : '收起该分组（条目不渲染，标题与计数保留）'}
                  onClick={() => toggleGroupFold(group.group)}
                >
                  {folded ? '展开' : '收起'}
                </button>
              ) : null}
            </div>
            {!folded ? (
              <div className="platform-links-grid">
                {visibleItems.map((link) => (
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
                {hiddenCount > 0 ? (
                  <Button
                    size="small"
                    type="text"
                    style={{ alignSelf: 'flex-start', margin: '4px 0 0' }}
                    onClick={() => showMoreInGroup(group.group)}
                  >
                    显示更多（还有 {hiddenCount.toLocaleString()} 条）
                  </Button>
                ) : null}
              </div>
            ) : null}
          </section>
        );
      })}
        </div>
      ) : null}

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
    <PageQuickPalette actions={quickActions} />
    </div>
  );
}
