import React, { Suspense, useEffect, useState } from 'react';
import { PanelSkeleton } from './components/console/PanelSkeleton';
import { Alert, Button, ConfigProvider, Dropdown, Switch, theme as antdTheme } from 'antd';
import zhCN from 'antd/locale/zh_CN';
// 路由级代码分割：含 ConnectionsPage 在内的全部 7 页按需懒加载，显著压缩首屏主块体积。
const ConnectionsPage = React.lazy(() => import('./pages/ConnectionsPage'));
import ManualCopyDrawer from './components/ManualCopyDrawer';
import HotkeyPanel from './components/HotkeyPanel';
import NoticeHost from './components/NoticeHost';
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
// A1：antd token 与 CSS 变量同源。此前这里写死 colorPrimary: '#3574f0'，
// 与 theme.css 的 --qh-primary 是同一个值写了两遍——改一处、另一处不动，
// 就是设计文档说的 2.0.30 那类 bug 的整个类别。
import { INFRA_ANTD_COMPONENTS, INFRA_ANTD_TOKEN_TOKEN } from './design/tokens';
// 全局样式单一入口：六个切片按拆分前 infrastructure.css 的出现顺序导入（级联序即行为，
// 不得重排）。main.tsx 里 antd reset→tokens.css→theme.css 在本模块之后求值，顺序与拆分前一致。
import './styles/connections.css';
import './styles/detail-drawer.css';
import './styles/resource-locator.css';
import './styles/shell.css';
import './styles/platform-links.css';
import './styles/sources.css';
import './styles/config-center.css';
import './styles/mcp-tools.css';
import './styles/polish.css';
// 2026-12-07 精密控制面 v4：全站唯一表格样式层 + 全局界面语言层，彻底取代旧 wechat-flat.css。
import './styles/console-table.css';
import './styles/control-plane.css';
// 68 轮：antd 暗色变量静态覆盖表（生成物，勿手改——console/scripts/gen-dark-vars.mjs 再生成）。
// 主题切换 = 翻 data-theme 属性，级联翻转 --qh-*（应用令牌）与 --ant-*（antd 令牌），
// React 全树不重渲。必须在 polish.css 之后导入（覆盖表是最高特异性的终态）。
import './styles/antd-dark-vars.css';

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

const renderRouteElement = (routeHash: string, active: boolean): React.ReactNode => {
  switch (routeHash) {
    case '#/connections':
      return <ConnectionsPage active={active} />;
    case '#/resource-locator':
      return <ResourceLocatorPage active={active} />;
    case '#/platform-links':
      return <PlatformLinksPage />;
    case '#/sources':
      return <SourcesPage active={active} />;
    case '#/config-center':
      return <ConfigCenterPage />;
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

const THEME_KEY = 'infra-console-theme';
/* 2026-11-24 用户实报「左边栏无法折叠」：接入侧栏两档（208 完整 / 58 图标），
   偏好跨会话记忆（与主题键同族，登记在 prefsKeys）。 */
const SPINE_COLLAPSED_KEY = 'infra.spine.collapsed.v1';

// 第六十八轮（2026-09-08 卡顿根治）：主题切换架构改为「纯 CSS 级联翻转」——
// ConfigProvider 主题恒定（亮色，模块级常量保证 context 值稳定 → antd 组件
// 在切换时零重渲），暗色由 styles/antd-dark-vars.css 的 [data-theme='dark']
// 变量覆盖表在级联层表达。切换成本 = 浏览器一次样式重算+重绘，无 React 参与
// （此前算法切换全树重渲在 6×CPU 节流下冻结 3.2s，用户要求 ≤500ms）。
const ANT_THEME = {
  algorithm: antdTheme.defaultAlgorithm,
  // ⚠ components 必须与 token **平级**，不是 token 的子字段（2026-11-14 实测踩到）：
  // antd 的 ThemeConfig 形如 { algorithm, token: {...}, components: {...} }。
  // 第一版把组件令牌塞进 token 里，浏览器实测控件仍是 32px 高、按钮仍带投影——
  // **写进去了但 antd 根本不读**。这类「配置放错层级」不报错，只会静默失效。
  token: INFRA_ANTD_TOKEN_TOKEN,
  components: INFRA_ANTD_COMPONENTS,
} as const;

export default function ConsoleApp() {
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
    const route = Object.prototype.hasOwnProperty.call(ROUTE_LABELS, base) ? base : '#/connections';
    if (inline) {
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
  const [spineCollapsed, setSpineCollapsed] = useState<boolean>(() => {
    try {
      return window.localStorage.getItem(SPINE_COLLAPSED_KEY) === '1';
    } catch {
      return false;
    }
  });
  const toggleSpine = () => {
    setSpineCollapsed((collapsed) => {
      const next = !collapsed;
      try {
        window.localStorage.setItem(SPINE_COLLAPSED_KEY, next ? '1' : '0');
      } catch {
        /* 隐私模式：仅会话态 */
      }
      return next;
    });
  };
  // KeepAlive 已访问集合：首访加入并保持挂载（切 tab 不再卸载重挂）
  const [visitedHashes, setVisitedHashes] = useState(
    () => new Set([currentHash()]),
  );
  useEffect(() => {
    const onHash = () => {
      const normalized = currentHash();
      if (normalized !== window.location.hash) {
        // 未知 hash 纠正写回（replaceState 不产生历史条目；shim 包装会保 search）
        window.history.replaceState(null, '', `${window.location.pathname}${window.location.search}#/connections`);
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
  // 第六十八轮（2026-09-08 卡顿根治）：主题状态即 DOM/CSS——data-theme 属性 +
  // localStorage + 静态暗色变量覆盖表（antd-dark-vars.css），React 不参与主题
  // 切换（Switch 非受控，onChange 只做属性写）。首屏预设见 main.tsx。
  // 壳内等价物：quotehub 中基础设施 WS 由 AdminLayout 挂载启动、卸载关闭。
  useEffect(() => {
    startUserEventSocket();
    return () => stopUserEventSocket();
  }, []);
  // 二百四十四批（质感工作流 #1）：? 键唤起键盘速查（壳层全局一处——页面各自
  // 挂会随 KeepAlive 重复绑定）。输入态/组合键让出；登记表=features/hotkeys.ts。
  const [hotkeysOpen, setHotkeysOpen] = useState(false);
  useEffect(() => {
    const onKey = (event: KeyboardEvent) => {
      if (event.key !== '?' || event.ctrlKey || event.metaKey || event.altKey) {
        return;
      }
      const target = event.target as HTMLElement | null;
      if (target && (target.tagName === 'INPUT' || target.tagName === 'TEXTAREA' || target.isContentEditable)) {
        return;
      }
      event.preventDefault();
      setHotkeysOpen(true);
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, []);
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
    <ConfigProvider
      theme={ANT_THEME}
      // 68 轮：wave 点击波纹的 rAF+getComputedStyle 循环在主题切换路径上多 ~600ms
      //（6×CPU 实测），装饰性动画承受不起——全局禁用。
      wave={{ disabled: true }}
      // 精密控制面 v4：关闭 antd 对中文两字按钮自动插空格（「预 检」「审 计」「撤 销」→「预检」「审计」「撤销」）
      button={{ autoInsertSpace: false }}
      // 大厂化基线：全站组件文案中文（分页「条/页」、空态、弹窗确认等此前英文直出）
      locale={zhCN}
    >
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
            aria-label="打开全局命令面板（Ctrl+K）"
            title="全局命令面板（Ctrl/⌘+K）"
            onClick={() => {
              window.dispatchEvent(new KeyboardEvent('keydown', { key: 'k', ctrlKey: true, bubbles: true, cancelable: true }));
            }}
          >
            <SearchOutlined className="infra-spine-cmd-icon" aria-hidden="true" />
            <span className="infra-spine-cmd-label">快速跳转 / 搜索</span>
            <kbd className="infra-spine-cmd-kbd">⌘K</kbd>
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
                defaultChecked={localStorage.getItem(THEME_KEY) === 'dark'}
                onChange={(checked: boolean) => {
                  // 属性写入必须在事件处理器内同步完成（同一帧翻转）；受控 Switch
                  // 会引入一次 React 渲染往返（6×CPU 实测多 ~600ms），故非受控。
                  // 翻转帧内禁用全部过渡：antd 残留的组件级 transition（switch/btn
                  // 等）会让各子系统变色节奏不一（用户实证「不同框存在色差和闪烁」）
                  // ——原子化=同一帧全量换色，两帧后恢复日常交互过渡。
                  const root = document.documentElement;
                  root.classList.add('infra-theme-flipping');
                  root.dataset.theme = checked ? 'dark' : 'light';
                  localStorage.setItem(THEME_KEY, checked ? 'dark' : 'light');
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
                <div key={routeHash} hidden={!isActive} className="infra-keepalive-page">
                  <RouteErrorBoundary routeLabel={ROUTE_LABELS[routeHash]}>
                    <Suspense fallback={PageSkeleton}>
                      {renderRouteElement(routeHash, isActive)}
                    </Suspense>
                  </RouteErrorBoundary>
                </div>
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
        {/* 单源通知（2026-11-19，R18）：左下角 toast，任意模块 notify() 在此渲染——
            antd 静态 message 无 App 上下文会静默，反馈不再各页自造 */}
        <NoticeHost />
      </div>
    </ConfigProvider>
  );
}
