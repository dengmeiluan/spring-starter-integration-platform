import React, { Activity, Suspense, useEffect, useMemo, useState } from 'react';
import { PanelSkeleton } from './components/console/PanelSkeleton';
import { Alert, App as AntdApp, Button, ConfigProvider, Dropdown, Switch, theme as antdTheme } from 'antd';
import { StyleProvider } from '@ant-design/cssinjs';
import { QueryClientProvider } from '@tanstack/react-query';
import { HotkeysProvider, useHotkeys } from 'react-hotkeys-hook';
import { Toaster } from 'sonner';
import zhCN from 'antd/locale/zh_CN';
// 路由级代码分割：含 ConnectionsPage 在内的全部 7 页按需懒加载，显著压缩首屏主块体积。
const ConnectionsPage = React.lazy(() => import('./pages/ConnectionsPage'));
import ManualCopyDrawer from './components/ManualCopyDrawer';
import HotkeyPanel from './components/HotkeyPanel';
import { RouteErrorBoundary } from './components/RouteErrorBoundary';
import { ApiOutlined, BranchesOutlined, ClusterOutlined, DatabaseOutlined, DeploymentUnitOutlined, EllipsisOutlined, FileTextOutlined, LinkOutlined, MenuFoldOutlined, MenuUnfoldOutlined, QuestionOutlined, SearchOutlined } from '@ant-design/icons';
import { CONSOLE_BUILT_AT, CONSOLE_VERSION, CONSOLE_VERSION_SHORT } from './lib/buildInfo';
const ResourceLocatorPage = React.lazy(() => import('./pages/ResourceLocatorPage'));
const PlatformLinksPage = React.lazy(() => import('./pages/PlatformLinksPage'));
const ConfigCenterPage = React.lazy(() => import('./pages/ConfigCenterPage'));
const SourcesPage = React.lazy(() => import('./pages/SourcesPage'));
const McpAccessPage = React.lazy(() => import('./pages/McpAccessPage'));
const PipelinePage = React.lazy(() => import('./pages/PipelinePage'));
import { startUserEventSocket, stopUserEventSocket } from './socket/infraSocket';
import { fetchInfrastructureSession } from './api/infrastructure';
import { useAuthStore } from './store/auth';
import { queryClient } from './api/queryClient';
import { useChromeCollapse } from './hooks/useChromeCollapse';
import { useConsolePrefsStore, type ConsoleTheme } from './store/consolePrefs.ts';
import { ConfirmActionBridge } from './components/confirmAction';
import { requestCommandPaletteOpen } from './components/commandPaletteEvents';
import { displayHotkeyKeys, HOTKEYS } from './features/hotkeys';
// A1：antd token 与 CSS 变量同源。此前这里写死 colorPrimary: '#3574f0'，
// 与 theme.css 的 --qh-primary 是同一个值写了两遍——改一处、另一处不动，
// 就是设计文档说的 2.0.30 那类 bug 的整个类别。
import {
  INFRA_ANTD_COMPONENTS,
  INFRA_ANTD_COMPONENTS_DARK,
  INFRA_ANTD_TOKEN_DARK,
  INFRA_ANTD_TOKEN_TOKEN,
} from './design/tokens';

const PageSkeleton = (
  <div style={{ padding: 24 }}>
    <PanelSkeleton title rows={8} />
  </div>
);

const ROUTE_LABELS: Record<string, string> = {
  '#/connections': '连接中心',
  '#/resource-locator': '资源中心',
  '#/platform-links': '平台链接',
  '#/sources': '接入与规则',
  '#/config-center': '服务配置',
  '#/mcp': 'MCP 接入',
  '#/pipeline': '接入链路',
};

const ROUTE_HASHES = Object.keys(ROUTE_LABELS);
const ROUTE_ALIASES: Record<string, string> = {
  '#/resources': '#/resource-locator',
  '#/configs': '#/config-center',
  '#/links': '#/platform-links',
};

const renderRouteElement = (routeHash: string, active: boolean): React.ReactNode => {
  switch (routeHash) {
    case '#/connections':
      return <ConnectionsPage active={active} />;
    case '#/resource-locator':
      return <ResourceLocatorPage active={active} />;
    case '#/platform-links':
      return <PlatformLinksPage active={active} />;
    case '#/sources':
      return <SourcesPage active={active} />;
    case '#/config-center':
      return <ConfigCenterPage active={active} />;
    case '#/mcp':
      return <McpAccessPage active={active} />;
    case '#/pipeline':
      return <PipelinePage active={active} />;
    default:
      return <ConnectionsPage active={active} />;
  }
};

const MOBILE_PRIMARY_HASHES = new Set(['#/connections', '#/resource-locator', '#/config-center', '#/mcp']);

// 2026-11-27 信息架构重整：7 个入口按「连接与资源 / 接入治理 / 配置与集成」三段分组，
// 页面照旧（路由与门禁不变），只统一导航分组与定位文案——接入治理段内含三张页内页签
// （来源与规则 / 平台链接 / 链路监控），由 PageFamilyTabs 提供同款 Segmented 交互。
const NAV_ITEMS = [
  { hash: '#/connections', label: '连接中心', short: '连接', group: '连接与资源', icon: <ApiOutlined /> },
  { hash: '#/resource-locator', label: '资源中心', short: '资源', group: '连接与资源', icon: <DatabaseOutlined /> },
  { hash: '#/sources', label: '接入与规则', short: '规则', group: '接入治理', icon: <DeploymentUnitOutlined /> },
  { hash: '#/platform-links', label: '平台链接', short: '链接', group: '接入治理', icon: <LinkOutlined /> },
  { hash: '#/pipeline', label: '接入链路', short: '链路', group: '接入治理', icon: <BranchesOutlined /> },
  { hash: '#/config-center', label: '服务配置', short: '配置', group: '配置与集成', icon: <FileTextOutlined /> },
  { hash: '#/mcp', label: 'MCP 接入', short: 'MCP', group: '配置与集成', icon: <ClusterOutlined /> },
];

/* 2026-11-24 用户实报「左边栏无法折叠」：接入侧栏两档（208 完整 / 58 图标），
   偏好跨会话记忆（与主题键同族，登记在 prefsKeys）。 */
const SPINE_COLLAPSED_KEY = 'infra.spine.collapsed.v1';

function ConsoleShell({ theme }: { theme: ConsoleTheme }) {
  // 手改未知 hash（如 #/connecton）：渲染连接页但导航高亮为空，URL 与视图长期脱钩——
  // 归一到合法路由。
  // 2026-11-27：部分外部/AI 深链把筛选写在 hash 里（`#/resource-locator?source=x`）。
  // 路由键不含 query，旧实现整串不命中 → 回落连接中心且筛选全丢。这里把 hash 内
  // query 迁到 location.search（页面只读 search），hash 只留路由键；幂等 replaceState。
  const currentHash = () => {
    const raw = window.location.hash || '#/connections';
    const split = raw.indexOf('?');
    const base = split >= 0 ? raw.slice(0, split) : raw;
    const inline = split >= 0 ? raw.slice(split + 1) : '';
    const canonical = ROUTE_ALIASES[base] ?? base;
    const route = Object.prototype.hasOwnProperty.call(ROUTE_LABELS, canonical) ? canonical : '#/connections';
    if (inline || ROUTE_ALIASES[base]) {
      const merged = new URLSearchParams(window.location.search);
      new URLSearchParams(inline).forEach((value, key) => {
        if (!merged.has(key)) {
          merged.set(key, value);
        }
      });
      const search = merged.toString();
      window.history.replaceState(
        null,
        '',
        `${window.location.pathname}${search ? `?${search}` : ''}${route}`,
      );
    }
    return route;
  };
  const [hash, setHash] = useState(currentHash);
  const { collapsed: spineCollapsed, toggle: toggleSpine } = useChromeCollapse(SPINE_COLLAPSED_KEY);
  // KeepAlive 已访问集合：首访加入并保持挂载（切 tab 不再卸载重挂）
  const [visitedHashes, setVisitedHashes] = useState(
    () => new Set([currentHash()]),
  );
  useEffect(() => {
    const onHash = () => {
      const normalized = currentHash();
      if (normalized !== window.location.hash) {
        // 未知 hash 纠正写回（replaceState 不产生历史条目；shim 包装会保 search）
        window.history.replaceState(null, '', `${window.location.pathname}${window.location.search}${normalized}`);
      }
      setHash(normalized);
      // KeepAlive：登记已访问页（Set 不可变更新保证重渲染）
      setVisitedHashes((prev) => (prev.has(normalized)
        ? prev
        : new Set(prev).add(normalized)));
    };
    window.addEventListener('hashchange', onHash);
    return () => window.removeEventListener('hashchange', onHash);
  }, []);
  // 壳内等价物：quotehub 中基础设施 WS 由 AdminLayout 挂载启动、卸载关闭。
  useEffect(() => {
    startUserEventSocket();
    return () => stopUserEventSocket();
  }, []);
  // 二百四十四批（质感工作流 #1）：? 键唤起键盘速查（壳层全局一处——页面各自
  // 挂会随 KeepAlive 重复绑定）。输入态/组合键让出；登记表=features/hotkeys.ts。
  const [hotkeysOpen, setHotkeysOpen] = useState(false);
  const helpHotkey = HOTKEYS.find((entry) => entry.id === 'hotkeys')?.binding ?? 'shift+/';
  useHotkeys(helpHotkey, (event) => {
    if (event.key !== '?' || event.ctrlKey || event.metaKey || event.altKey) {
      return;
    }
    event.preventDefault();
    setHotkeysOpen(true);
  }, { preventDefault: false, ignoreModifiers: false });
  // 2.0.51 会话权限引导：token 就绪即拉取当前用户 infra 权限集（按钮级门禁真值）。
  // 失败重试一次仍败 → 置空（fail-closed：刷新类重动作宁可隐藏不可误放）；401 由
  // 请求层统一标记会话失效，这里不再重复处理。token 变化（门户重进）自动重拉。
  const token = useAuthStore((state) => state.token);
  // 第七轮：非 401 的引导失败（网络/5xx）此前零解释——按钮全隐藏且与"权限被回收"
  // 不可区分，也没有重试入口。独立失败位 + 显式重试钮。
  const [permissionLoadFailed, setPermissionLoadFailed] = useState(false);
  const [permissionReload, setPermissionReload] = useState(0);
  useEffect(() => {
    if (!token) {
      return;
    }
    let cancelled = false;
    const load = async (attempt: number) => {
      try {
        const session = await fetchInfrastructureSession();
        if (!cancelled) {
          useAuthStore.getState().applySessionPermissions(session.permissions);
          setPermissionLoadFailed(false);
        }
      } catch {
        if (attempt === 0 && !cancelled) {
          window.setTimeout(() => void load(1), 2000);
          return;
        }
        if (!cancelled) {
          // 失败兜底专用落点：不触碰 sessionExpired（401 置上的失效位被这里清掉
          // 会造成「无横幅无按钮无解释」死屏——第七轮链路推演）
          useAuthStore.getState().applyPermissionLoadFailure();
          // 401 已有失效横幅；非 401 失败在此给出解释与重试
          if (!useAuthStore.getState().sessionExpired) {
            setPermissionLoadFailed(true);
          }
        }
      }
    };
    void load(0);
    return () => {
      cancelled = true;
    };
  }, [token, permissionReload]);
  return (
      <div className="infra-console-shell">
        {/* 坐标台壳层（2026-11-13 第三轮）：横向顶栏退役，改为 76px 左轨（spine）——
            身份与导航离开数据面的上方，把整条视口高度让给读数带与目录。
            左轨三段：品牌刻度标 │ 导航（图标 + 标签）│ 底部主题与键盘速查。 */}
        <aside className={`infra-spine${spineCollapsed ? ' is-collapsed' : ''}`} aria-label="主导航">
          <span className="infra-spine-brand" title="基础设施控制面">
            <span className="infra-spine-mark" aria-hidden="true">
              <svg width="16" height="16" viewBox="0 0 16 16" fill="none">
                <rect x="2" y="2" width="5" height="5" rx="1.2" fill="currentColor" />
                <rect x="9" y="2" width="5" height="5" rx="1.2" fill="currentColor" opacity="0.55" />
                <rect x="2" y="9" width="5" height="5" rx="1.2" fill="currentColor" opacity="0.55" />
                <rect x="9" y="9" width="5" height="5" rx="1.2" fill="currentColor" />
              </svg>
            </span>
            <span className="infra-spine-brand-text">
              <span className="infra-spine-wordmark" aria-hidden="true">Infra</span>
              <span className="infra-spine-subtitle" aria-hidden="true">基础设施控制面</span>
            </span>
          </span>
          <button
            type="button"
            className="infra-spine-cmd"
            title="全局命令面板（Ctrl/⌘+K）"
            onClick={() => {
              requestCommandPaletteOpen();
            }}
          >
            <SearchOutlined className="infra-spine-cmd-icon" aria-hidden="true" />
            <span className="infra-spine-cmd-label">快速跳转 / 搜索</span>
            <kbd className="infra-spine-cmd-kbd" aria-hidden="true">
              {displayHotkeyKeys(HOTKEYS.find((entry) => entry.id === 'palette')?.keys ?? 'mod+k')}
            </kbd>
          </button>
          <nav className="infra-spine-nav">
            {NAV_ITEMS.map((item, index) => (
              <React.Fragment key={item.hash}>
              {index === 0 || NAV_ITEMS[index - 1].group !== item.group ? (
                <div className="infra-spine-group" aria-hidden="true">
                  {spineCollapsed ? '·' : item.group}
                </div>
              ) : null}
              <a
                href={item.hash}
                aria-label={item.label}
                aria-current={hash === item.hash ? 'page' : undefined}
                onClick={(event) => {
                  // 跨页导航清掉 search：env/product/page 等参数名三页共享，裸 <a href="#/...">
                  // 只改 hash，会把上一页的筛选/页码渗进下一页的解析器（连接页 ?env=prod
                  // 切资源中心，资源页直接吃进筛选）。本页 hash 点击不动 search。
                  // 用 pushState+手动派发 hashchange 而非 location.href——后者 query 变更
                  // 是文档级导航（整页 reload：WS 重握手/全量重挂/滚动丢失）。
                  if (item.hash !== window.location.hash && window.location.search) {
                    event.preventDefault();
                    window.history.pushState(null, '', `${window.location.pathname}${item.hash}`);
                    window.dispatchEvent(new HashChangeEvent('hashchange'));
                  }
                }}
                className={hash === item.hash
                  ? 'infra-spine-item active'
                  : 'infra-spine-item'}
                title={spineCollapsed ? item.label : undefined}
              >
                <span className="infra-spine-icon" aria-hidden="true">{item.icon}</span>
                <span className="infra-spine-label">{item.label}</span>
              </a>
              </React.Fragment>
            ))}
          </nav>
          <div className="infra-spine-foot">
            {/* 2026-11-24：左轨折叠开关（用户实报「左边栏无法折叠」）。展开态收在
                底簇；收起后仅图标+title，内容区收回 150px。偏好跨会话记忆。 */}
            <Button
              size="small"
              type="text"
              className="infra-spine-collapse"
              aria-label={spineCollapsed ? '展开左侧导航' : '收起左侧导航'}
              title={spineCollapsed ? '展开左侧导航' : '收起左侧导航'}
              icon={spineCollapsed ? <MenuUnfoldOutlined /> : <MenuFoldOutlined />}
              onClick={toggleSpine}
            />
            {/* 二百四十四批：? 速查入口可视化（纯键盘快捷键不可发现的补救面） */}
            <Button
              size="small"
              type="text"
              className="infra-spine-help"
              aria-label="键盘速查（快捷键 ?）"
              title="键盘速查（快捷键 ?）"
              icon={<QuestionOutlined />}
              onClick={() => setHotkeysOpen(true)}
            />
            <span className="infra-spine-theme" title="切换深色主题">
              <Switch
                size="small"
                checked={theme === 'dark'}
                onChange={(checked: boolean) => {
                  const root = document.documentElement;
                  root.classList.add('infra-theme-flipping');
                  const nextTheme = checked ? 'dark' : 'light';
                  root.dataset.theme = nextTheme;
                  useConsolePrefsStore.getState().setTheme(nextTheme);
                  requestAnimationFrame(() => {
                    requestAnimationFrame(() => root.classList.remove('infra-theme-flipping'));
                  });
                }}
                aria-label="切换深色主题"
              />
            </span>
            {/* 版本徽标（2026-11-24 用户令）：短版本一眼可见，完整版本 + 构建时刻进 title */}
            <span
              className="infra-spine-version"
              title={`基础设施控制台 v${CONSOLE_VERSION}${CONSOLE_BUILT_AT ? ` · 构建于 ${CONSOLE_BUILT_AT}` : ''}`}
            >
              v{CONSOLE_VERSION_SHORT}
            </span>
          </div>
        </aside>
        <div className="infra-console-main">
          {permissionLoadFailed ? (
            <div className="infra-console-body" style={{ paddingBottom: 0 }}>
              {/* 原来写「…（不影响浏览）」——用 FLAT_PREVIEW_FAIL=1 实测：权限集与数据接口
                  一起失败时，页面正中就是「会话或权限状态不可用」的闸门，**根本没法浏览**。
                  这句话在「用户最可能看到它」的场景里是假的，所以去掉；能不能浏览由页面自己说。 */}
              <Alert
                className="infra-slim-alert"
                type="warning"
                showIcon
                /* 2026-11-22：infra-slim-alert 的标题是纯 CSS 截断（polish.css nowrap+
                   ellipsis、无原生提示）——主文本包 span 挂原生 title，被截断后悬停可看
                   全文（R159-P1 组名 title 同款「纯 CSS 截断点配对 title」纪律）。 */
                title={<span title="操作权限加载失败，操作按钮已隐藏">操作权限加载失败，操作按钮已隐藏</span>}
                action={(
                  <Button size="small" onClick={() => setPermissionReload((n) => n + 1)}>
                    重试
                  </Button>
                )}
              />
            </div>
          ) : null}
          <main className="infra-console-body">
            {/* KeepAlive + 路由级错误边界 + active 透传（隐藏态暂停 SSE 与轮询） */}
            {ROUTE_HASHES.map((routeHash) => {
              if (!visitedHashes.has(routeHash)) {
                return null;
              }
              const isActive = routeHash === hash;
              return (
                <Activity key={routeHash} mode={isActive ? 'visible' : 'hidden'}>
                  <div hidden={!isActive} className="infra-keepalive-page">
                    <RouteErrorBoundary routeLabel={ROUTE_LABELS[routeHash]}>
                      <Suspense fallback={PageSkeleton}>
                        {renderRouteElement(routeHash, isActive)}
                      </Suspense>
                    </RouteErrorBoundary>
                  </div>
                </Activity>
              );
            })}
          </main>
        </div>
        {/* 移动端底栏（≤640 显示）：收口为 4 主入口 + 1「更多」菜单（≤5 项），跨页切 tab 同步清 location.search。 */}
        <nav className="infra-tabbar" aria-label="移动端主导航">
          {NAV_ITEMS.filter((item) => MOBILE_PRIMARY_HASHES.has(item.hash)).map((item) => (
            <a
              key={item.hash}
              href={item.hash}
              aria-current={hash === item.hash ? 'page' : undefined}
              className={hash === item.hash ? 'infra-tabbar-item active' : 'infra-tabbar-item'}
              onClick={(event) => {
                if (item.hash !== window.location.hash && window.location.search) {
                  event.preventDefault();
                  window.history.pushState(null, '', `${window.location.pathname}${item.hash}`);
                  window.dispatchEvent(new HashChangeEvent('hashchange'));
                }
              }}
            >
              <span className="infra-tabbar-icon" aria-hidden="true">{item.icon}</span>
              <span className="infra-tabbar-label">{item.short}</span>
            </a>
          ))}
          <Dropdown
            trigger={['click']}
            placement="topRight"
            menu={{
              items: NAV_ITEMS.filter((item) => !MOBILE_PRIMARY_HASHES.has(item.hash)).map((item) => ({
                key: item.hash,
                icon: item.icon,
                label: item.label,
                onClick: () => {
                  window.history.pushState(null, '', `${window.location.pathname}${item.hash}`);
                  window.dispatchEvent(new HashChangeEvent('hashchange'));
                },
              })),
            }}
          >
            <button
              type="button"
              className={!MOBILE_PRIMARY_HASHES.has(hash) ? 'infra-tabbar-item active' : 'infra-tabbar-item'}
              aria-label="更多页面导航"
            >
              <span className="infra-tabbar-icon" aria-hidden="true"><EllipsisOutlined /></span>
              <span className="infra-tabbar-label">更多</span>
            </button>
          </Dropdown>
        </nav>
        {/* 手动复制兜底（全站唯一实例）：自动复制被浏览器拒绝时的统一补救面 */}
        <ManualCopyDrawer />
        {/* 键盘速查（全站唯一实例，? 键/头部 ? 钮唤起） */}
        <HotkeyPanel open={hotkeysOpen} onClose={() => setHotkeysOpen(false)} />
        <Toaster position="bottom-left" richColors closeButton theme={theme} />
      </div>
  );
}

export default function ConsoleApp() {
  const theme = useConsolePrefsStore((state) => state.theme);
  const themeConfig = useMemo(() => ({
    algorithm: theme === 'dark' ? antdTheme.darkAlgorithm : antdTheme.defaultAlgorithm,
    cssVar: { key: 'infra' },
    token: theme === 'dark' ? INFRA_ANTD_TOKEN_DARK : INFRA_ANTD_TOKEN_TOKEN,
    components: theme === 'dark' ? INFRA_ANTD_COMPONENTS_DARK : INFRA_ANTD_COMPONENTS,
  }), [theme]);

  return (
    <QueryClientProvider client={queryClient}>
      <HotkeysProvider>
        <StyleProvider layer>
          <ConfigProvider
            theme={themeConfig}
            wave={{ disabled: true }}
            button={{ autoInsertSpace: false }}
            locale={zhCN}
          >
            <AntdApp>
              <ConfirmActionBridge />
              <ConsoleShell theme={theme} />
            </AntdApp>
          </ConfigProvider>
        </StyleProvider>
      </HotkeysProvider>
    </QueryClientProvider>
  );
}
