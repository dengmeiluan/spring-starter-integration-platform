import React, { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { Alert, Button, Dropdown, Input, Select, Skeleton, Space, Tooltip, Typography, Modal, type MenuProps } from 'antd';
import { ClearOutlined, DownloadOutlined, ReloadOutlined, SearchOutlined } from '@ant-design/icons';
import { deleteConfig, diffConfig, getConfigContent, isConfigNotFound, isDeleteConflict, isHistoryNotAvailable, isProductionDeleteForbidden, isProductionRollbackForbidden, isPublicWriteForbidden, isPublishConflict, isRollbackConflict, listConfigEntries, listConfigGroups, listConfigNamespaces, listConfigNamespaceCounts, publishConfig, rollbackConfig, searchContent, type ConfigContent, type ConfigContentMatch, type ConfigContentSearchResult, type ConfigDiff, type ConfigEntry, type ConfigGroupRef, type ConfigHistoryEntry, type ConfigNamespace } from '../api/configCenter';
// 2026-11-21 写侧闭环：最近变更列的相对时间与 md5 短码（history.ts 纯函数，有单测）。
import { formatRelativeTime, shortMd5 } from '../features/config-center/history';
import ConfigContentDrawer from '../features/config-center/ConfigContentDrawer';
import ConfigDiffDrawer from '../features/config-center/ConfigDiffDrawer';
// 2026-11-21 K2F：写路径编辑抽屉（草稿→对比→校验门→受控发布）。读路径查看器
//（ConfigContentDrawer）保持不动——两者复用同一校验纯函数但消费语义相反
//（那边只读不阻断、这边 error 拦发布），见 ConfigEditDrawer 头注释。
import ConfigEditDrawer, { type ConfigEditTarget } from '../features/config-center/ConfigEditDrawer';
// 2026-11-22 整组导入闭环：本地文件批量导入弹窗（克隆 Modal 同款受控形态）——判据在
// 纯函数 configImport.ts，本页只接线入口与刷新回调。
import ConfigImportModal from '../features/config-center/ConfigImportModal';
// 内容检索结果面板（2026-11-20 C1）：「按内容」模式开启时替代主列表（与 xns 面板
// 同一裁决——两个结果列表并排会让人分不清在看哪一份）。
import ContentSearchPanel from '../features/config-center/ContentSearchPanel';
// 整组对比抽屉（2026-11-19，斥候B缺口「无批量/整组对比」）：发版前后比对某分组在
// qa/prd 的整组差异——逐文件调既有 diff API 汇总成表，行内「查看」跳回单文件对比抽屉。
import GroupDiffDrawer from '../features/config-center/GroupDiffDrawer';
// 单条多环境总览抽屉（2026-11-21 写侧闭环）：行右键「全环境查此 Data ID」——逐环境
// get 汇总「各环境有无/是否一致/md5」表（GroupDiffDrawer 同款独立抽屉裁决）。
import ConfigEnvOverviewDrawer from '../features/config-center/ConfigEnvOverviewDrawer';
// 2026-11-21 波9 W-F2b：页面级「发布流水」抽屉（跨配置全库按时间倒序）与组×环境
// 矩阵抽屉（整组 × N 环境的有无/md5 一致性矩阵）——组件由 W-F2a 落盘，本页只接线。
import ConfigPublishStreamDrawer from '../features/config-center/ConfigPublishStreamDrawer';
import GroupEnvMatrixDrawer from '../features/config-center/GroupEnvMatrixDrawer';
// 浏览位置记忆（命名空间 + 分组）：刷新后不再被拉回列表首项。
import { persistConfigView, readPersistedConfigView } from '../features/config-center/configCenterView';
// 页头复用连接页组件：收起开关只有一处实现（含 aria/tooltip/持久化），
// 两个页面各记各的偏好键，视觉与行为天然一致。
import { ConnectionPageMasthead } from '../features/connections/ConnectionPageChrome';
// 2026-11-22 xns/⌘K 行 ns 环境语义色：判据与 EnvTag 同源（白名单之外一律生产）
import { isProductionEnvironment } from '../features/connections/connectionCapabilities';
import { useChromeCollapse } from '../hooks/useChromeCollapse';
import { usePageUrlParamSync } from '../hooks/usePageUrlParamSync';
import { nextTreeIndex } from '../features/config-center/treeKeyboard';
import { groupRowsByNamespace } from '../features/config-center/xnsGrouping';
import { clusterByPrefix, groupPrefix, railGroupsFor } from '../features/config-center/groupPrefix';
import { readConfigCenterUrlState, writeConfigCenterUrlSearch } from '../features/config-center/configCenterUrlState';
// 行右键「复制坐标」的三段拼装（ns/group/dataId）：与内容抽屉「复制路径」同一语言
//（configHitPath 已处理空值边界，有单测）——两处各写一份迟早漂移。
import { configHitPath } from '../features/config-center/hitPath';
// 2026-11-20 W16：行右键跨页跳转。走 shim（壳 hash 路由包装）——与连接/资源页
// useNavigate 同一实现。2026-11-21 板块信息打通收口：跳连接中心改走 crossModuleNav
// 统一出口（CONNECTIONS_PATH 约定 + from 返回条 + postMessage 双轨），并补
// 「在资源中心检索此 Data ID」反向动线（资源位置行→配置中心深链的对称刀）。
import { useNavigate } from '../shell/reactRouterShim';
import { buildMcpQueryUrl, goConnectionsFromConfigCenter, goResourceLocatorFromConfigCenter, labelOfFrom, parseConfigCenterFrom, postCrossModuleNavToHost } from './crossModuleNav';
// 主列表排序（2026-11-19）：循环/比较/aria-sort 都在纯函数里（有单测），页面只接线。
import {
  applyListSort,
  ariaSortOf,
  nextListSort,
  type ConfigCenterListSort,
  type ConfigCenterSortField,
} from '../features/config-center/listSort';
// 主列表组聚簇（2026-11-20）：默认序（=服务端返回序=分组聚集态）时按 group 聚簇
// 渲染组头行——检索六入口都在，但纯平铺让「检索得到、读不按组」。聚簇边界在
// 纯函数里（有单测），页面只接线（聚簇仅在默认序生效，裁决理由见 groupClusters memo）。
import { clusterEntriesByGroup, isGroupCollapsed, revealListRows } from '../features/config-center/groupCluster';
import { CopyViewLinkButton } from '../components/CopyViewLinkButton';
import { requestFailureReason } from '../utils/requestFailure';
import SemanticTag from '../components/SemanticTag';
// 2026-11-15：补上「会话失效」区分。此前服务配置页在登录过期时只说
// 「请求失败或超时，请重试」——用户会反复重试一个永远不会成功的请求，
// 因为真正的问题是会话失效、需要回门户重新登录。其余四页早已区分，这里补上。
import SessionExpiredNotice from '../components/SessionExpiredNotice';
import { paletteScore } from '../utils/paletteScore';
// 长标识软断行（2026-11-19 对标 ES DotKey #12）：dataId 按 [._-] 分段插 <wbr>，
// 断点落在自然分隔符后——不再 anywhere 词中撕裂（onsho/re-user，用户实报）。
import { softBreakPoints } from '../features/config-center/softBreak';
// 列表导出 CSV（2026-11-19，斥候B缺口「导出缺位」第一刀）：CSV 文本组装在纯函数里（有单测），
// 下载与 BOM 复用 tableExport.downloadText，通知走 NoticeHost 的 notify（单源 toast）。
import { entriesToCsv, xnsGroupsToCsv } from '../features/config-center/listExport';
import { downloadText } from '../features/table-align/tableExport';
import { notify } from '../components/NoticeHost';
// 2026-11-21 K2F：行右键「编辑内容」的权限门（infra:config:write）。菜单项不是
// Button，没法挂 PermissionButton——用同一判据（permissions.includes）直接判，
// 无权限不渲染该菜单项（PermissionButton 同款「无权限返回 null」语义）。
import { useAuthStore } from '../store/auth';
// 2026-11-21 写侧闭环：public 命名空间判据纯函数（与服务端三形态同源，有单测）。
import { isPublicNamespaceShape } from '../features/config-center/configPublishFlow';
// 2026-11-21 波9 W-F2b：单文件对比的右侧环境默认值统一走 suggestRightNamespace
//（相邻环境推断，纯函数有单测）——此前本页自写一份「第一个其它命名空间」，
// 与 GroupDiffDrawer 两套推断各猜各的（openDiff 早期版本就是这么错的，见该函数注释）。
import { GROUP_DIFF_MAX_FILES, suggestRightNamespace } from '../features/config-center/groupDiff';
// 2026-11-21 波10 W-F3：整组克隆的清单截断（GROUP_DIFF_MAX_FILES=30，整组 diff 同纪律）
// 与并发池（≤3，groupExport 共用落点，有单测）。纯函数层 import，页面只接线。
import {
  buildGroupExportPlan,
  runConcurrencyPool,
  GROUP_EXPORT_POOL_CONCURRENCY,
} from '../features/config-center/groupExport';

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
 * 失败原因三分：403=没权限、404=宿主没开这个功能、其余=网络/服务异常。
 *
 * 三者处置完全不同，混成一句「请求失败（网络或服务异常）」就会把人带偏：
 * - 403：找管理员授权 `infra:config:view`；
 * - 404：宿主配置没开 `infrastructure.config-center.enabled=true`（该键缺省 false，
 *   控制器根本不会注册）——重试与授权都无用，得改宿主配置；
 * - 其余：真网络/服务问题，重试有意义。
 */
const isPermissionDenied = (error: unknown): boolean => {
  const e = error as { httpStatus?: number; message?: string; domainCode?: unknown } | null;
  if (e?.httpStatus === 403) {
    return true;
  }
  // 宿主包装差异（2026-11-17 生产实测 quotehub）：Spring Security 的 AccessDenied
  // 被全局异常处理包成 **HTTP 200 + {"code":500,"message":"Access is denied"}**，
  // 于是 httpStatus 是 200、拿不到 403。只按状态码分流会把「没权限」又显示成网络异常，
  // 所以再认一层报文：Access is denied / 无权限 / 禁止 / forbidden。
  return /access is denied|无权限|没有权限|禁止访问|forbidden/i.test(String(e?.message ?? ''));
};

const isFeatureDisabled = (error: unknown): boolean =>
  (error as { httpStatus?: number } | null)?.httpStatus === 404;

/**
 * 分组下拉的「全部分组」哨兵值：真实 Nacos group 名不含空格与括号，
 * 用带空格的中文串做值天然不撞名（选它 = setActiveGroup(null)，清空分组过滤）。
 */
const GROUP_ALL_VALUE = '全部分组';

/* KeepAlive 二次进入 URL 重读（usePageUrlParamSync）：本页认领键集 = readConfigCenterUrlState
   认的 cc-* 六键（ns/group/kw/mode/sort/order），键集漂移由 usePageUrlParamSync.test.ts 契约钉住。 */
const CONFIG_CENTER_URL_KEYS = ['cc-ns', 'cc-group', 'cc-kw', 'cc-mode', 'cc-sort', 'cc-order'];

/**
 * 排序列头按钮的基样式：列头的排版写在 .config-center-list-head 容器上（span 直接继承），
 * button 自带 UA 底色/边框/字体，必须归零才能融进列头（样式文件不在本次改动范围，
 * 对齐本页 chips 用内联样式的既有先例）。
 */
const SORT_HEAD_BUTTON_STYLE: React.CSSProperties = {
  display: 'inline-flex',
  alignItems: 'baseline',
  gap: 4,
  background: 'transparent',
  border: 0,
  padding: 0,
  color: 'inherit',
  font: 'inherit',
  letterSpacing: 'inherit',
  textTransform: 'inherit',
  whiteSpace: 'nowrap',
  cursor: 'pointer',
};

/*
 * 2026-11-21 K12（用户令「列表无法拉伸布局调整」主列表收尾）：右侧主列表列宽拖拽。
 * 三条定轨经 CSS 变量 --cc-col-w-2/3/4 下发（默认值 = CSS 轨道声明里的 var() 回退，
 * 两处必须同步改）。范式照 McpAccessPage 审计表九列（mcp-audit-col-handle）：
 * 拖拽 ±1px、键盘 ←/→ ±8 / Shift ±24（与 cc-rail-handle 同档，任务口径）、
 * Home/双击复位默认、逐列钳制。轨 1（Data ID）是 minmax(0,1fr) 弹性轨——
 * 三条定轨变宽时它吸收余量，不设柄。常量在模块层的原因同 AUDIT_COL_*
 * （useCallback 依赖数组不吃每次渲染重建的字面量）。
 */
const CC_COL_COUNT = 4;
const CC_COL_DEFAULT_WIDTHS = [160, 176, 150, 84];
const CC_COL_MIN_WIDTH = 96;
const CC_COL_MAX_WIDTH = 480;
const clampCcColWidth = (width: number) =>
  Math.min(CC_COL_MAX_WIDTH, Math.max(CC_COL_MIN_WIDTH, Math.round(width)));

/*
 * 2026-11-26 用户实报「表格往右拉、内容往左压」：持久化的拖拽列宽只按 96–480 钳制，
 * 不看容器实宽——三条定轨一旦超过列表容器，首轨（数据文件，minmax(0,1fr)）被压到
 * 0px、列表出现横向滚动条，右缘「与环境对比」被拖出视野。修法：定轨总宽按容器
 * 实测预算再钳一次（首轨保底 CC_FIRST_TRACK_MIN），拖拽/键盘也只能拖到预算内。
 */
const CC_FIRST_TRACK_MIN = 200;
const CC_ROW_GAPS = 12 * 4;
const CC_ROW_PADDING_X = 10 * 2;
const ccTracksBudget = (listWidth: number) =>
  Math.max(
    CC_COL_MIN_WIDTH * CC_COL_COUNT,
    Math.floor(listWidth) - CC_ROW_GAPS - CC_ROW_PADDING_X - CC_FIRST_TRACK_MIN,
  );
/** 按相对余量等比削到预算内（保留各轨相对宽窄，最低 96）。 */
const fitCcColWidths = (widths: number[], budget: number): number[] => {
  const total = widths.reduce((sum, width) => sum + width, 0);
  if (total <= budget) {
    return widths;
  }
  const capacity = widths.reduce((sum, width) => sum + (width - CC_COL_MIN_WIDTH), 0);
  if (capacity <= 0) {
    return widths.map(() => CC_COL_MIN_WIDTH);
  }
  const shrink = Math.min(1, (total - budget) / capacity);
  return widths.map((width) => Math.max(
    CC_COL_MIN_WIDTH,
    Math.round(width - (width - CC_COL_MIN_WIDTH) * shrink),
  ));
};

/**
 * 列头格包裹层（K12）：轨 2/3/4 格包一层 relative 锚，手柄（.cc-col-handle）
 * 绝对定位在格右缘（mcp-audit-col-handle 同款几何，CSS 只占一行预算）。
 * 手柄不能进排序 button（交互元素嵌套是无效 ARIA），必须与 button 平级放格内
 * ——与 McpAccessPage 审计表 columnheader>button+handle 同构。布局走内联：
 * 本页列头既有先例（SORT_HEAD_BUTTON_STYLE 头注释「样式预算，内联成形」）。
 */
const CC_COL_CELL_STYLE: React.CSSProperties = {
  position: 'relative',
  display: 'flex',
  alignItems: 'center',
};

/**
 * 主列表组头行容器（2026-11-20 组聚拢）：与 .config-center-row-wrap 同构
 * （flex + 12px gap + 右 10px 内边距），让组头右缘的「整组对比」钮与行内
 * 「与环境对比」钮、列头第四列（84px 尾轨）三线对齐。组头是列表的直接子元素
 * （不把组包成容器）：包容器会让 `.config-center-list > .config-center-row-wrap`
 * 的斑马纹直接子选择器全部失配——平铺插入时同组相邻行之间无其它元素，奇偶
 * 天然交替，跨组首尾即使同纹也被组头隔开，斑马语言不破。
 */
const GROUP_HEAD_ROW_STYLE: React.CSSProperties = {
  display: 'flex',
  alignItems: 'stretch',
  gap: 12,
  marginTop: 8,
  paddingRight: 10,
};

/**
 * 组头折叠钮：内联样式对齐 xns 面板组头范式（config-center-xns-head，同文件
 * xnsGroups.map 内）——▸/▾ 箭头 + 组名（SoftBreakText 软断行）+ 次级条数，
 * button 归零融入行流（SORT_HEAD_BUTTON_STYLE 同理：UA 底色/边框/字体必须归零）。
 * 样式文件不在本次范围（样式预算），内联是 xns 组头既有先例。
 */
const GROUP_HEAD_TOGGLE_STYLE: React.CSSProperties = {
  display: 'flex',
  alignItems: 'center',
  gap: 8,
  flex: '1 1 auto',
  minWidth: 0,
  padding: '8px 8px',
  background: 'transparent',
  border: 0,
  color: 'inherit',
  font: 'inherit',
  fontWeight: 600,
  textAlign: 'left',
  cursor: 'pointer',
};

/**
 * 软断行文本（2026-11-19 用户热修）：分组名/命名空间值与 dataId **同一断行语言**——
 * softBreakPoints 按 [._-] 分段插 <wbr>，断点只落在自然分隔符后。
 *
 * 为什么现在补：真实环境 uat 406 文件/227 组，长组名（ta-hermes-data-coordinator-svc
 * 这类 20-30 字符）在 160px 分组轨内被浏览器按任意字符点撕裂折行，行高参差不齐
 * （用户截图红框「连对齐都没做到」）。mock 只有 3 组从未暴露。
 * 主列表 dataId 那处保持既有内联写法不动（契约测试钉住 softBreakPoints(entry.dataId) 字样）。
 */
const SoftBreakText = ({ text }: { text: string }) => (
  <>
    {softBreakPoints(text).map((part, partIndex) => (
      <React.Fragment key={`${part}-${partIndex}`}>{part}<wbr /></React.Fragment>
    ))}
  </>
);

export default function ConfigCenterPage() {
  // 读数带收起状态：与连接页同一个 hook、不同偏好键（各页独立记忆）。
  const { collapsed: overviewCollapsed, toggle: toggleOverview } =
    useChromeCollapse('infra.config.overviewCollapsed.v1');
  // 跨页跳转闭包（shim 工厂，0 参调用；闭包调用时才触碰 window/history）：
  // 行右键「在连接中心查此 Data ID」用（2026-11-20 W16）。
  const navigateConsoleRoute = useNavigate();
  /*
   * 2026-11-22 from 往返环消费端（配置页此前只作出站、不收入站返回条）：
   * 挂载懒初始化读一次（ResourceLocatorPage navFrom 同款判例——from 是 UI 元信息，
   * 只在渲染返回条与「返回来源页」时用，绝不进筛选状态）。from 刻意不进
   * usePageUrlParamSync 认领集（CONFIG_CENTER_URL_KEYS 只认 cc-* 六键）：认领后
   * 首轮回写即把 from 抹掉、回不去来源页（资源页头注释同一裁决）；cc-* 深链参数
   * 与 from 同 URL 共存（writeConfigCenterUrlSearch 保留其它参数，from 不丢）。
   */
  const [navFrom] = useState(() => parseConfigCenterFrom(window.location.search));
  const [fromBannerDismissed, setFromBannerDismissed] = useState(false);
  // 2026-11-21 K2F：写路径入口权限（行右键「编辑内容」的菜单项门）。
  const canWriteConfig = useAuthStore((state) => state.permissions.includes('infra:config:write'));
  /*
   * 2026-11-21 K2F：编辑抽屉态。target 每次打开都是新对象（编辑抽屉的 open effect
   * 以引用变化触发重置+拉原文/ETag，见 ConfigEditDrawer 头注释）；发布成功由
   * onPublished 回调刷新列表（含配置计数概览）。
   */
  const [editOpen, setEditOpen] = useState(false);
  const [editTarget, setEditTarget] = useState<ConfigEditTarget | null>(null);
  /*
   * 2026-11-21 写侧闭环：单条多环境总览（行右键「全环境查此 Data ID」）与
   * 历史回滚（查看抽屉 onRollbackDraft——以历史原文为草稿打开编辑抽屉）。
   */
  const [envOverviewOpen, setEnvOverviewOpen] = useState(false);
  const [envOverviewTarget, setEnvOverviewTarget] = useState<{ group: string; dataId: string } | null>(null);
  // 2026-11-18：分组栏（命名空间 + 分组树）此前固定 240px（≤1024 时 180px）、且不可收起——
  // 左侧占了近半屏高度，右侧列表反而看不了几行。这里补两件事：
  //   · 拖右缘调宽（双击恢复 240），宽度记忆进 localStorage
  //   · 一键收起/展开，状态同样记忆（与「收起概览」同一套偏好键纪律）
  const RAIL_DEFAULT_WIDTH = 240;
  const [railWidth, setRailWidth] = useState<number>(() => {
    try {
      const raw = Number(window.localStorage.getItem('infra.config.railWidth.v1'));
      return Number.isFinite(raw) && raw >= 160 && raw <= 520 ? Math.round(raw) : RAIL_DEFAULT_WIDTH;
    } catch {
      return RAIL_DEFAULT_WIDTH;
    }
  });
  const [railCollapsed, setRailCollapsed] = useState<boolean>(() => {
    try {
      return window.localStorage.getItem('infra.config.railCollapsed.v1') === '1';
    } catch {
      return false;
    }
  });
  useEffect(() => {
    try {
      window.localStorage.setItem('infra.config.railWidth.v1', String(railWidth));
    } catch { /* 隐私模式：忽略 */ }
  }, [railWidth]);
  useEffect(() => {
    try {
      window.localStorage.setItem('infra.config.railCollapsed.v1', railCollapsed ? '1' : '0');
    } catch { /* 隐私模式：忽略 */ }
  }, [railCollapsed]);
  const startRailResize = useCallback((event: React.MouseEvent<HTMLElement>) => {
    event.preventDefault();
    const startX = event.clientX;
    const startWidth = railWidth;
    const onMove = (move: MouseEvent) => {
      const next = Math.min(520, Math.max(160, Math.round(startWidth + (move.clientX - startX))));
      setRailWidth(next);
    };
    const onUp = () => {
      document.removeEventListener('mousemove', onMove);
      document.removeEventListener('mouseup', onUp);
    };
    document.addEventListener('mousemove', onMove);
    document.addEventListener('mouseup', onUp);
  }, [railWidth]);
  /*
   * K12 主列表列宽（轨 2/3/4）：整组存 infra.config.colWidths.v1（数组 [分组轨, 格式轨, 对比钮]）。
   * 读回逐项过钳制——老载荷越界（钳制范围改过）就地拉回界内而不是丢弃整组
   * （与 infra.mcp.auditColWidths.v1 同裁决）；缺列 / 非有限数 / 解析失败回落默认整组。
   */
  const [ccColWidths, setCcColWidths] = useState<number[]>(() => {
    try {
      const raw: unknown = JSON.parse(window.localStorage.getItem('infra.config.colWidths.v1') ?? 'null');
      if (Array.isArray(raw) && raw.length === CC_COL_COUNT && raw.every((item) => Number.isFinite(item))) {
        return (raw as number[]).map(clampCcColWidth);
      }
    } catch { /* 脏载荷 / 隐私模式：回默认整组 */ }
    return [...CC_COL_DEFAULT_WIDTHS];
  });
  useEffect(() => {
    try {
      window.localStorage.setItem('infra.config.colWidths.v1', JSON.stringify(ccColWidths));
    } catch { /* 隐私模式：忽略 */ }
  }, [ccColWidths]);
  const setCcColWidth = useCallback((index: number, width: number) => {
    // 函数式更新：拖拽 mousemove 闭包的是起始宽度，setState 不得再依赖旧 state（mcp 同款）。
    setCcColWidths((current) => current.map((value, i) => (i === index ? clampCcColWidth(width) : value)));
  }, []);
  /*
   * 列表容器实测宽度 → 定轨预算（显示期钳制，不改写用户偏好）。
   * 首帧 layout 前量一次；之后随容器 resize（左树收展/窗口缩放/iframe 宽度变化）
   * 重新计算：渲染宽度 = fit(偏好, 预算)，保证定轨总宽 + 首轨保底 + gap/padding
   * 永不超过列表面宽 → 无横向滚动，首轨不被压成 0。放宽窗口后偏好原样恢复。
   */
  const ccListRef = useRef<HTMLElement | null>(null);
  const [ccBudget, setCcBudget] = useState<number>(Number.POSITIVE_INFINITY);
  useLayoutEffect(() => {
    const el = ccListRef.current;
    if (!el) {
      return undefined;
    }
    const applyBudget = () => setCcBudget(ccTracksBudget(el.clientWidth));
    applyBudget();
    if (typeof ResizeObserver === 'undefined') {
      return undefined;
    }
    const observer = new ResizeObserver(applyBudget);
    observer.observe(el);
    return () => observer.disconnect();
  }, []);
  const ccRenderedWidths = useMemo(
    () => fitCcColWidths(ccColWidths, ccBudget), [ccColWidths, ccBudget]);
  /** 单轨动态上限：预算减去其余定轨（且不越过 480 的全局上限）。 */
  const ccColMaxFor = useCallback((index: number) => {
    const others = ccRenderedWidths.reduce(
      (sum, width, i) => (i === index ? sum : sum + width), 0);
    const budget = Number.isFinite(ccBudget) ? ccBudget : Number.POSITIVE_INFINITY;
    return Math.max(CC_COL_MIN_WIDTH, Math.min(
      CC_COL_MAX_WIDTH, Math.floor(budget - others)));
  }, [ccRenderedWidths, ccBudget]);
  const startCcColResize = useCallback((event: React.MouseEvent<HTMLElement>, index: number) => {
    event.preventDefault();
    const startX = event.clientX;
    const startWidth = ccRenderedWidths[index];
    const maxWidth = ccColMaxFor(index);
    const onMove = (move: MouseEvent) => {
      // 列右缘柄：向右拖 = 该列加宽（手柄方向与宽度变化同向，与 rail/审计列同一惯例）。
      setCcColWidth(index, Math.min(maxWidth, startWidth + (move.clientX - startX)));
    };
    const onUp = () => {
      document.removeEventListener('mousemove', onMove);
      document.removeEventListener('mouseup', onUp);
    };
    document.addEventListener('mousemove', onMove);
    document.addEventListener('mouseup', onUp);
  }, [ccRenderedWidths, ccColMaxFor, setCcColWidth]);
  const onCcColHandleKeyDown = useCallback((event: React.KeyboardEvent<HTMLElement>, index: number) => {
    // 键盘调宽（cc-rail-handle 同档）：←/→ ±8、Shift ±24；Home 复位该列默认（与双击同语义，按列独立）。
    if (event.key === 'Home') {
      event.preventDefault();
      setCcColWidth(index, CC_COL_DEFAULT_WIDTHS[index]);
      return;
    }
    if (event.key !== 'ArrowLeft' && event.key !== 'ArrowRight') {
      return;
    }
    event.preventDefault();
    const step = event.shiftKey ? 24 : 8;
    const delta = event.key === 'ArrowLeft' ? -step : step;
    setCcColWidth(index, Math.min(
      ccColMaxFor(index), ccRenderedWidths[index] + delta));
  }, [ccRenderedWidths, ccColMaxFor, setCcColWidth]);
  const [namespaces, setNamespaces] = useState<ConfigNamespace[]>([]);
  const [namespacesLoading, setNamespacesLoading] = useState(true);
  const [namespacesFailed, setNamespacesFailed] = useState(false);
  /* 2026-11-17：「没权限」与「网络/服务异常」必须分开。
     生产实况：账号缺 infra:config:view 时接口返 403，页面却显示
     「请求失败（网络或服务异常），可重新加载」——用户会反复点重试一个永远不会成功的请求，
     而真正要做的是找管理员授权。403 单独建态，文案直接给权限串、且不给重试按钮。 */
  const [namespacesDenied, setNamespacesDenied] = useState(false);
  const [namespacesDisabled, setNamespacesDisabled] = useState(false);

  // 惰性读一次偏好：用 useState 的初值函数而不是每次渲染都读 localStorage。
    /*
   * 2026-11-19：URL 深链优先于本地记忆。本地记忆只解决"我自己刷新不丢"，
   * 解决不了"把这一屏发给同事"——而 741 个分组靠口头描述找不到。
   */
  const [initialView] = useState(() => {
    const persisted = readPersistedConfigView();
    const fromUrl = readConfigCenterUrlState(window.location.search);
    return {
      ...persisted,
      namespaceId: fromUrl.namespaceId ?? persisted.namespaceId ?? null,
      group: fromUrl.group ?? persisted.group ?? null,
    };
  });
  const [activeNamespaceId, setActiveNamespaceId] = useState<string | null>(initialView.namespaceId);
  const [activeGroup, setActiveGroup] = useState<string | null>(initialView.group);

  /*
   * 2026-11-21 写侧闭环：public 命名空间判据（isPublicNamespaceShape 纯函数，与服务端
   * 三形态同源——namespaceId 字面 'public' 或显示名 'public'）。写侧入口（编辑/新建）
   * 在 public ns 一律置灰。声明在 openEditConfig 之前（依赖数组渲染期立即求值，
   * 先用后声明会 TDZ）。
   */
  const activeNamespace = useMemo(
    () => namespaces.find((item) => item.namespaceId === activeNamespaceId) ?? null,
    [namespaces, activeNamespaceId],
  );
  /*
   * 2026-11-22 xns/⌘K 行信息分层：ns 名的环境语义色小工具——生产=琥珀 + 600
   * （EnvTag production 同源 var(--qh-warning)，对照 components/EnvTag.tsx 口径：
   * 环境身份色是「能不能动」的第一判断依据）。刻意不加 EnvTag 徽标：Tag 是 20px 高
   * 的胶囊，塞进 28px 密度行会撑行高——这里只要纯字重/颜色微分层（行高与密度不动）。
   * 判据复用 isProductionEnvironment（EnvTag 同一函数，白名单之外一律生产），
   * environment 未登记的 ns 返回空样式（保持次级灰，不猜）。
   */
  const nsEnvTone = useCallback((namespaceId: string): React.CSSProperties => {
    const environment = namespaces.find((item) => item.namespaceId === namespaceId)?.environment;
    return isProductionEnvironment(environment) ? { color: 'var(--qh-warning)', fontWeight: 600 } : {};
  }, [namespaces]);
  const activeNamespaceIsPublic = useMemo(
    () => activeNamespace !== null
      && isPublicNamespaceShape(activeNamespace.namespaceId, activeNamespace.namespaceName),
    [activeNamespace],
  );
  const activeNamespaceIsProduction = useMemo(
    () => (activeNamespace?.environment ?? '').trim().toLowerCase() === 'prod',
    [activeNamespace],
  );

  /*
   * 2026-11-21 K2F：行右键「编辑内容」的打开动线（声明在 activeNamespaceId 之后——
   * useCallback 依赖数组渲染期立即求值，先用后声明会 TDZ）。target 每次打开都是新对象
   * （编辑抽屉的 open effect 以引用变化触发重置+拉原文/ETag，见 ConfigEditDrawer 头注释）。
   * 同日写侧闭环：可选 seed（历史回滚场景以历史原文作草稿初值，diff 基准仍拉远端）；
   * 命名空间 public/生产属性一并下发（编辑抽屉的写侧预判文案用）。
   */
  const openEditConfig = useCallback((entry: ConfigEntry, seed?: {
    draft: string;
    masked: boolean;
  }) => {
    if (!activeNamespaceId) {
      return;
    }
    setEditTarget({
      namespaceId: activeNamespaceId,
      group: entry.group,
      dataId: entry.dataId,
      format: entry.format,
      namespaceIsPublic: activeNamespaceIsPublic,
      namespaceIsProduction: activeNamespaceIsProduction,
      ...(seed ? { seedDraft: seed.draft, seedMasked: seed.masked } : {}),
    });
    setEditOpen(true);
  }, [activeNamespaceId, activeNamespaceIsPublic, activeNamespaceIsProduction]);

  /*
   * 2026-11-21 写侧闭环·新建配置：页头入口（public 与生产命名空间按红线置灰），
   * create 模式编辑抽屉内填 dataId/group/format，发布带 CREATE 哨兵。
   */
  const openCreateConfig = useCallback(() => {
    if (!activeNamespaceId) {
      return;
    }
    setEditTarget({
      namespaceId: activeNamespaceId,
      group: '',
      dataId: '',
      format: '',
      mode: 'create',
      namespaceIsPublic: activeNamespaceIsPublic,
      namespaceIsProduction: activeNamespaceIsProduction,
    });
    setEditOpen(true);
  }, [activeNamespaceId, activeNamespaceIsPublic, activeNamespaceIsProduction]);

  /*
   * 2026-11-21 波9 W-F2b·蓝本新建：行右键「以此为蓝本 → 其它环境」的打开动线
   * （openCreateConfig 的形态扩展）——以当前配置原文为草稿初值，在**目标环境**
   * 走既有「新建配置」通道（mode:'create'，发布 CREATE 哨兵；seed 只影响草稿
   * 初值不影响哨兵，R164 既有裁决）。
   *
   * 红线：seed 必须现场**重新 fetch**（getConfigContent 带 ETag 通道），绝不
   * 用显示层 content state 里的内容 seed——查看抽屉里的原文在脱敏环境下可能
   * 是 ****** 掩码，抄走掩码发布出去就是把坏配置写进目标环境（写路径最危险的
   * 事故形态，与 ConfigEditDrawer「脱敏禁发」判例同源）。fetch 回来的若仍
   * masked（该账号在源环境本就只见掩码），seedMasked=true 如实传递——编辑
   * 抽屉对脱敏草稿有既有禁发兜底。
   *
   * 抽屉侧（ConfigEditDrawer）的 create 分支已消费 seedDraft+按 target 预填表单
   * （波9 Lead 落地）——本链全通。fetch 失败不打开抽屉：蓝本都不完整，打开只会
   * 让人白填一稿。
   */
  const openBlueprintCreate = useCallback(async (entry: ConfigEntry, targetNamespaceId: string) => {
    if (!activeNamespaceId) {
      return;
    }
    const targetNamespace = namespaces.find((item) => item.namespaceId === targetNamespaceId) ?? null;
    let fetched: ConfigContent | null = null;
    try {
      const result = await getConfigContent({
        namespaceId: activeNamespaceId,
        group: entry.group,
        dataId: entry.dataId,
      });
      fetched = result.content;
    } catch {
      notify('蓝本原文读取失败，未打开新建（源配置可能已被删除或网络异常）');
      return;
    }
    setEditTarget({
      namespaceId: targetNamespaceId,
      group: entry.group,
      dataId: entry.dataId,
      format: entry.format,
      mode: 'create',
      namespaceIsPublic: targetNamespace !== null
        && isPublicNamespaceShape(targetNamespace.namespaceId, targetNamespace.namespaceName),
      namespaceIsProduction: (targetNamespace?.environment ?? '').trim().toLowerCase() === 'prod',
      seedDraft: fetched.content,
      seedMasked: fetched.masked === true,
    });
    setEditOpen(true);
  }, [activeNamespaceId, namespaces]);

  /*
   * 2026-11-22 一键回滚：查看抽屉「回滚到此版」的落点已迁至 POST /rollback 单端点
   * （rollbackToHistory，声明在 openConfig 之后——依赖其刷新链）。旧「拉 history-content
   * → seedDraft 编辑器 → publish」三跳路径删除：历史原文在服务端内部直达数据面，
   * 不经手浏览器往返，也天然绕开「脱敏历史版原文经草稿写回」的整条风险面。
   */

  // 记住「在哪个命名空间、看哪个分组」：刷新/会话过期重进后不再被拉回列表首项。
  useEffect(() => {
    persistConfigView({ namespaceId: activeNamespaceId, group: activeGroup });
  }, [activeNamespaceId, activeGroup]);

  /**
   * 命名空间条数（惰性补齐）。
   *
   * 后端 `/namespaces` 只回登记信息、不回条数（`configCount=-1`，逐个计数要打 5 次数据面），
   * 于是页面此前每个命名空间都显示「未知条数」——读者无法判断哪个空间有内容、该先点哪个。
   * 这里在列表出来之后**并行**补一次 `pageSize=1` 的轻请求读 `total`（每页 1 条，不搬数据），
   * 拿到就填、失败就保持未知（计数是增强信息，不该让它把页面搞成错误态）。
   */
  const [namespaceCounts, setNamespaceCounts] = useState<Record<string, number>>({});

  const [entries, setEntries] = useState<ConfigEntry[]>([]);
  const [entriesLoading, setEntriesLoading] = useState(false);
  const [entriesFailed, setEntriesFailed] = useState(false);
  // 2026-11-18：失败原因（域码/HTTP 码/网络错误），替代「请求失败或超时」这句空话
  const [entriesErrorReason, setEntriesErrorReason] = useState<string | null>(null);
  const [entriesDenied, setEntriesDenied] = useState(false);
  const [entriesDisabled, setEntriesDisabled] = useState(false);
  const [keyword, setKeyword] = useState(() => readConfigCenterUrlState(window.location.search).keyword ?? '');
  /**
   * 分组目录的本地筛选。
   *
   * 生产 prd 一个命名空间就有 239 个分组，左侧目录是一次性平铺的按钮列表——
   * 找某一个分组只能靠滚动翻找。分组数超过阈值时给一个本地筛选框（纯前端过滤，
   * 不再打接口：分组列表本来就是当前命名空间的全量）。
   */
  const [groupFilter, setGroupFilter] = useState('');
  /**
   * 主列表排序（2026-11-19）：null = 默认序（服务端返回序，分组聚集态）。
   * 深链对齐本页 cc-* 风格（cc-sort/cc-order），刷新/分享不丢。
   */
  const [listSort, setListSort] = useState<ConfigCenterListSort | null>(
    () => readConfigCenterUrlState(window.location.search).sort ?? null,
  );
  /*
   * 每个命名空间的**全量**分组清单（2026-11-19，分组下拉的数据源）。
   *
   * 为什么不直接用 `groups`（entries 聚合）：entries 是**已下推过滤**的结果——
   * 选中分组后请求带 group 精确匹配，聚合塌缩成一项；有关键字时聚合只剩命中行。
   * 下拉若吃这个聚合，"选中一个组后就没法换组"是必然结局。
   * 所以在**无分组、无关键字**的加载（即全量视图）时按命名空间快照一份，
   * 过滤视图沿用该命名空间上一次的全量快照。
   */
  const [namespaceGroups, setNamespaceGroups] = useState<Record<string, Array<[string, number]>>>({});

  /*
   * 2026-11-21 波9 W-F2b：切命名空间的单一事实源——读数带 ns Select 与左栏 ns
   * 按钮接**同一函数**（两处入口行为永不漂移；此前 rail 收起后切环境必须先展开
   * 分组栏，读数带只有分组下拉没有 ns 下拉）。
   * 同名组裁决：新 ns 存在同名组（namespaceGroups 全量快照可判）则保留 activeGroup
   * ——DEFAULT_GROUP 这类跨环境同名组是常态，「切环境核对同一组」是发版高频动线，
   * 一刀清空等于让用户每次重选。新 ns 没有同名组、或尚无该 ns 的全量快照
   * （没浏览过就没有快照，无法证明存在）则清空——宁可保守清掉，也不残留一个
   * 「新环境里没有的组」让列表看起来「配置全没了」（快照未就绪的场景下次切换
   * 自然补上，不算永久损失）。groupFilter 无条件清：旧筛选字串过滤新空间的
   * 分组目录是「看起来是空的」事故源（既有行为原样保留）。
   */
  const switchNamespace = useCallback((namespaceId: string) => {
    setActiveNamespaceId(namespaceId);
    const keepGroup = activeGroup != null
      && (namespaceGroups[namespaceId] ?? []).some(([group]) => group === activeGroup);
    setActiveGroup(keepGroup ? activeGroup : null);
    setGroupFilter('');
  }, [activeGroup, namespaceGroups]);

  const [drawerOpen, setDrawerOpen] = useState(false);
  const [content, setContent] = useState<ConfigContent | null>(null);
  const [contentLoading, setContentLoading] = useState(false);
  const [contentFailed, setContentFailed] = useState(false);
  /*
   * 2026-11-22 一键回滚：当前内容的 md5（GET /config 的 ETag，写路径乐观锁同源）。
   * 回滚契约 expectedMd5 **必填**（回滚是覆盖写，无「无锁」档位）——查看器读路径此前
   * 把 etag 解包丢弃，这里补存一份；null = 网关没给（回滚按钮会如实降级，不盲发）。
   */
  const [contentEtag, setContentEtag] = useState<string | null>(null);
  const [wrapLines, setWrapLines] = useState(true);
  // 抽屉当前正在看的那一条（失败后重试要重发同一个请求，不能靠 content——失败时它是 null）
  const [pendingEntry, setPendingEntry] = useState<ConfigEntry | null>(null);
  /*
   * 2026-11-22 配置→资源反查：行右键「查引用资源」要求「打开抽屉并直接激活引用面板」。
   * openConfig（普通打开链）一律先清空请求；右键入口在 openConfig 之后再置位——
   * 同一事件批处理里后写覆盖先写，抽屉 open 轮渲染即携带 activatePanel。
   */
  const [drawerPanelRequest, setDrawerPanelRequest] = useState<'referencing-resources' | null>(null);

  // ── 与环境对比 ──────────────────────────────────────────────────────────
  const [diffOpen, setDiffOpen] = useState(false);
  const [diff, setDiff] = useState<ConfigDiff | null>(null);
  const [diffLoading, setDiffLoading] = useState(false);
  const [diffFailed, setDiffFailed] = useState(false);
  const [diffLeft, setDiffLeft] = useState<{ group: string; dataId: string } | null>(null);
  const [diffRightNamespaceId, setDiffRightNamespaceId] = useState<string | null>(null);

  /** 打开对比：默认拿「另一个命名空间」作为右侧，右侧 Data ID 交给后端自动配对。
   * 2026-11-19：加可选 rightNamespaceId——整组对比的行内「查看」跳过来时
   * 沿用该次对比选定的目标环境，而不是又随机拿「第一个其它命名空间」。
   * 2026-11-21 波9 W-F2b：默认值推断统一收编 suggestRightNamespace（相邻环境：
   * qa→uat→prd 正向相邻是发版高频方向，末位回看上一位）——此前这里自写一份
   * 「列表里第一个其它命名空间」，与 GroupDiffDrawer 的推断两套规则各猜各的。
   * 推断返回 null（当前 ns 不在列表/只有一个命名空间）时直接不开：没有可信
   * 推断就让用户在抽屉里手选，瞎猜对端是 openDiff 早期版本的错。 */
  const openDiff = useCallback((entry: ConfigEntry, rightNamespaceId?: string) => {
    if (!activeNamespaceId) {
      return;
    }
    const explicit = rightNamespaceId
      && namespaces.some((item) => item.namespaceId === rightNamespaceId)
      ? rightNamespaceId
      : null;
    const other = explicit
      ?? suggestRightNamespace(namespaces.map((item) => item.namespaceId), activeNamespaceId);
    if (!other) {
      return;
    }
    setDiffLeft({ group: entry.group, dataId: entry.dataId });
    setDiffRightNamespaceId(other);
    setDiffOpen(true);
    setDiffLoading(true);
    setDiffFailed(false);
    setDiff(null);
    diffConfig({
      leftNamespaceId: activeNamespaceId,
      leftGroup: entry.group,
      leftDataId: entry.dataId,
      rightNamespaceId: other,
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

  /** 切换对比目标环境：qa→prd 这类常用路径此前做不到（旧实现固定取「第一个其它命名空间」）。 */
  const switchDiffRightNamespace = useCallback((namespaceId: string) => {
    if (!activeNamespaceId || !diffLeft) {
      return;
    }
    setDiffRightNamespaceId(namespaceId);
    setDiffLoading(true);
    setDiffFailed(false);
    setDiff(null);
    diffConfig({
      leftNamespaceId: activeNamespaceId,
      leftGroup: diffLeft.group,
      leftDataId: diffLeft.dataId,
      rightNamespaceId: namespaceId,
    })
      .then((result) => setDiff(result))
      .catch(() => {
        setDiff(null);
        setDiffFailed(true);
      })
      .finally(() => setDiffLoading(false));
  }, [activeNamespaceId, diffLeft]);

  /**
   * 右侧候选 Data ID 必须来自**目标命名空间**。
   * 旧实现传的是当前命名空间的 entries——选出来的 ID 在目标环境根本不存在，点了必然失败。
   */
  const [diffCandidates, setDiffCandidates] = useState<string[]>([]);
  const [diffCandidatesLoading, setDiffCandidatesLoading] = useState(false);
  useEffect(() => {
    if (!diffOpen || !diffRightNamespaceId) {
      return;
    }
    let cancelled = false;
    setDiffCandidatesLoading(true);
    /*
     * 2026-11-20 C8：手动配对下拉的候选此前只取首页 200 条——目标命名空间超 200 时
     * 下半段 Data ID 直接缺位（用户「想选的那份不在列表里」又是一个无解释的谜）。
     * 改成与 loadEntries 同款取法：首页拿 total、余页并行；上限 30 页同款防 total 异常。
     * pageSize 保持字面量 200（styleBudgetAndGuardrailContracts 守卫正则抓首个数字）。
     */
    const MAX_DIFF_CANDIDATE_PAGES = 30;
    const fetchCandidatePage = (pageNum: number) => listConfigEntries({
      namespaceId: diffRightNamespaceId,
      pageNum,
      pageSize: 200,
    }).then((page) => ({
      records: page.records ?? [],
      total: typeof page.total === 'number' ? page.total : (page.records ?? []).length,
    }));
    fetchCandidatePage(1)
      .then((first) => {
        const pageCount = Math.min(
          MAX_DIFF_CANDIDATE_PAGES,
          Math.max(1, Math.ceil(first.total / 200)),
        );
        if (pageCount <= 1 || first.records.length < 200) {
          return first.records;
        }
        const rest = Array.from({ length: pageCount - 1 }, (_, index) => fetchCandidatePage(index + 2));
        return Promise.all(rest).then((pages) => first.records.concat(...pages.map((page) => page.records)));
      })
      .then((all) => {
        if (!cancelled) {
          setDiffCandidates(all.map((entry) => entry.dataId));
        }
      })
      .catch(() => {
        if (!cancelled) {
          setDiffCandidates([]);
        }
      })
      .finally(() => {
        if (!cancelled) {
          setDiffCandidatesLoading(false);
        }
      });
    return () => {
      cancelled = true;
    };
  }, [diffOpen, diffRightNamespaceId]);

  // ── 整组对比（2026-11-19，斥候B缺口「无批量/整组对比」） ─────────────────
  // 弹层态属会话性（选完即走），不进 URL 深链——取舍见 GroupDiffDrawer 头注释。
  const [groupDiffOpen, setGroupDiffOpen] = useState(false);
  const [groupDiffGroup, setGroupDiffGroup] = useState<string | null>(null);
  /*
   * 2026-11-21 波9 W-F2b：页面级发布流水（读数带「发布流水」钮）与组×环境矩阵
   * （组头行「环境矩阵」钮）两个抽屉的会话态——弹层动作不进 URL/持久化
   * （GroupDiffDrawer 弹层态同裁决）；组件由 W-F2a 落盘，本页只接线。
   */
  const [publishStreamOpen, setPublishStreamOpen] = useState(false);
  const [envMatrixOpen, setEnvMatrixOpen] = useState(false);
  const [envMatrixGroup, setEnvMatrixGroup] = useState<string | null>(null);
  /*
   * 2026-11-21 波10 W-F3·受控删除（行右键「删除配置」）：会话态弹层（对照整组对比
   * 弹层态同裁决，不进 URL/持久化）。expectedMd5 用打开那一刻的 entry.md5（列表通道
   * 已知值）——弹层期间列表可能刷新，执行时以 deleteTarget 快照为准（不追新），
   * 409 冲突正是这套乐观锁要抓的「你看到的内容已经不是当前内容」。
   */
  const [deleteOpen, setDeleteOpen] = useState(false);
  const [deleteTarget, setDeleteTarget] = useState<ConfigEntry | null>(null);
  const [deleting, setDeleting] = useState(false);
  /*
   * 2026-11-21 波10 W-F3·整组克隆到目标环境（组头/左栏分组右键「整组克隆到…」）：
   * 弹层选目标 ns + 清单预览 → 逐份现场 fetch 源原文 → 既有单文件 publish 链。
   * clonePlan 是**打开时现场拉的组内全量清单**（不吃 entries——那可能正被关键字
   * 过滤收窄，克隆的宾语是整组不是当前过滤视图）；拉取失败/进行中不提供开始钮。
   */
  const [cloneOpen, setCloneOpen] = useState(false);
  const [cloneGroup, setCloneGroup] = useState<string | null>(null);
  const [cloneTargetNs, setCloneTargetNs] = useState<string | null>(null);
  const [clonePlan, setClonePlan] = useState<Array<Pick<ConfigEntry, 'dataId' | 'format'>> | null>(null);
  /*
   * 续克隆清单（2026-11-22 波14 W-A6·任务4，照 GroupDiffDrawer「继续对比」R150 范式）：
   * 打开时拉到的组内全量清单**排序后整份存会话态**（与 buildGroupExportPlan 同一
   * dataId 字典序）——clonePlan 只装当前窗口（前 30 或续窗后更多），「继续克隆」在
   * 同一份清单上滑 offset 窗口追加，不重拉（序才不会错位，R150 同判例）。弹窗重开
   * 即随 openCloneGroup 重拉重建。
   */
  const [cloneInventory, setCloneInventory] = useState<Array<Pick<ConfigEntry, 'dataId' | 'format'>> | null>(null);
  const [cloneListLoading, setCloneListLoading] = useState(false);
  const [cloneListFailed, setCloneListFailed] = useState(false);
  const [cloneRunning, setCloneRunning] = useState(false);
  /*
   * 2026-11-22 固定 maxHeight 补「展开」出口：清单预览 maxHeight 160（≈8 行）此前只能
   * 滚动——30 份的组想核对「目标里有没有某文件」得一直拖滚动条。收起 160 / 展开 480
   * （×3，弹窗场景防溢出）。会话态不持久化（弹窗即开即走）；关弹窗重开自然回收起。
   * 阈值 8：≤8 行 160px 装得下，开关是噪点。
   */
  const [clonePlanExpanded, setClonePlanExpanded] = useState(false);
  const CLONE_PLAN_MAX_COLLAPSED = 160;
  const CLONE_PLAN_MAX_EXPANDED = 480;
  const CLONE_PLAN_EXPAND_THRESHOLD = 8;
  /** 克隆进度：N/M 成功 + 失败清单（dataId+原因）；null=未开始。 */
  const [cloneProgress, setCloneProgress] = useState<{ done: number; ok: number; failures: Array<{ dataId: string; reason: string }> } | null>(null);
  /*
   * 2026-11-22 整组导入闭环·批量导入弹窗开关。清单/探测/执行状态全在组件内
   * （ConfigImportModal 自持会话态——弹窗即开即走），本页只持开关与刷新回调。
   */
  const [importOpen, setImportOpen] = useState(false);
  /**
   * 整组对比行内「查看」：合成最小 ConfigEntry 走**同一条 openDiff 链**——
   * 单文件明细复用既有 ConfigDiffDrawer（复用不重写），右侧命名空间沿用
   * 该次整组对比选定的目标环境（openDiff 的可选参），不另起一套对比状态。
   */
  const openGroupDiffDetail = useCallback((dataId: string, rightNamespaceId: string) => {
    openDiff(
      { dataId, group: groupDiffGroup ?? '', format: '', publicGroup: false, sizeBytes: null },
      rightNamespaceId,
    );
  }, [openDiff, groupDiffGroup]);

  const loadNamespaces = useCallback(() => {
    setNamespacesLoading(true);
    setNamespacesFailed(false);
    setNamespacesDenied(false);
    setNamespacesDisabled(false);
    listConfigNamespaces()
      .then((list) => {
        setNamespaces(list);
        setActiveNamespaceId((current) => (
          // 记住的位置优先，但必须**仍在可见列表里**（权限被回收/登记被移除时旧值失效，
          // 硬认会让页面停在一个读不到任何东西的命名空间上，看起来像「配置全没了」）。
          current && list.some((item) => item.namespaceId === current)
            ? current
            : (list[0]?.namespaceId ?? null)
        ));
      })
      .catch((error: unknown) => {
        setNamespaces([]);
        setNamespacesFailed(true);
        setNamespacesDenied(isPermissionDenied(error));
        setNamespacesDisabled(isFeatureDisabled(error));
      })
      .finally(() => setNamespacesLoading(false));
  }, []);

  useEffect(() => {
    loadNamespaces();
  }, [loadNamespaces]);

  // 条数补齐：只针对后端没给条数的（configCount < 0）。
  // 2026-11-23 v3.2：先打批量端点 `/namespace-counts`（服务端 4 路并发 + 800ms 预算，
  // 一次 HTTP 取代 N 次 `/configs?pageSize=1`）；旧后端 404 或批量项仍为 -1 时，
  // 才逐空间回退到原补齐链——升级先后顺序不阻断页面。
  //
  // 2026-11-18 修正一处**自己引入的重复请求**：初版把 `namespaceCounts` 也放进依赖，
  // 而「缺失」只排除「已返回」的，**进行中的仍算缺失**——于是 5 个命名空间会发出
  // 5+4+3+2+1 = 15 次请求（生产实测确实是 15 次 configs 调用）。
  // 现在用 ref 记「已发起过」的 id：一个命名空间只发一次，依赖里也去掉 counts。
  const requestedCountsRef = useRef<Set<string>>(new Set());
  const batchCountsRequestedRef = useRef(false);
  useEffect(() => {
    let missing = namespaces
      .filter((item) => item.configCount < 0)
      .map((item) => item.namespaceId)
      .filter((id) => !requestedCountsRef.current.has(id));
    if (!missing.length) {
      return;
    }
    let cancelled = false;
    const fillOne = (namespaceId: string) => {
      requestedCountsRef.current.add(namespaceId);
      listConfigEntries({ namespaceId, pageNum: 1, pageSize: 1 })
        .then((page) => {
          if (cancelled) {
            return;
          }
          setNamespaceCounts((prev) => (
            prev[namespaceId] === undefined ? { ...prev, [namespaceId]: page.total } : prev
          ));
        })
        .catch(() => {
          // 读不到就保持「未知」：这里的失败不该把整页拖进错误态，
          // 也不该伪造成 0 条（0 会被读成「该空间没有配置」）。
          // 失败也**不重试**（id 已在 ref 里）：计数是增强信息，不值得为它反复打接口。
        });
    };
    const fill = async () => {
      if (!batchCountsRequestedRef.current) {
        batchCountsRequestedRef.current = true;
        const batch = await listConfigNamespaceCounts().catch(() => null);
        if (cancelled) {
          return;
        }
        if (batch) {
          const known = missing.filter((id) => typeof batch[id] === 'number' && batch[id] >= 0);
          if (known.length) {
            setNamespaceCounts((prev) => {
              const next = { ...prev };
              known.forEach((id) => {
                if (next[id] === undefined) {
                  next[id] = batch[id];
                }
              });
              return next;
            });
          }
          missing = missing.filter((id) => !(id in batch) || batch[id] < 0);
        }
      }
      missing.forEach(fillOne);
    };
    void fill();
    return () => {
      cancelled = true;
    };
  }, [namespaces]);

  const loadEntries = useCallback((namespaceId: string, group: string | null, kw: string) => {
    setEntriesLoading(true);
    setEntriesFailed(false);
    setEntriesDenied(false);
    setEntriesDisabled(false);
    // 逐页拉全量，不能只取第一页。
    // 2026-11-17 生产实测：prd 有 443 条配置，只取第一页（200 条）时左侧目录只能看到
    // 120 个分组，而实际有 239 个——**一半分组的配置在界面上根本进不去**，且看不出异常
    // （页面只显示「200 配置文件」，像是全量）。连接中心那侧早就是逐页拉取的契约，
    // 这里对齐。
    //
    // 取法：首页拿 total，余下页**并行**发。
    // 第一版是串行递归（第 N+1 页要等第 N 页回来），qa 的 486 条 = 3 次串行往返，
    // 每次 ~200ms 全压在用户等待上；首页之后各页之间没有依赖，没有理由排队。
    // 上限 30 页（×200）≈ 6000 条，远超当前任何命名空间，只为防后端 total 异常时失控。
    // 注：pageSize 必须写成**字面量 200**——styleBudgetAndGuardrailContracts 那条
    // 「配置中心请求不超过两道上限」的守卫用正则抓首个 `pageSize:` 数字，抽成常量会让它读空。
    const MAX_PAGES = 30;
    const fetchPage = (pageNum: number): Promise<{ records: ConfigEntry[]; total: number }> =>
      listConfigEntries({
        namespaceId,
        ...(group ? { group } : {}),
        ...(kw ? { keyword: kw } : {}),
        pageNum,
        pageSize: 200,
      }).then((page) => ({
        records: page.records ?? [],
        total: typeof page.total === 'number' ? page.total : (page.records ?? []).length,
      }));

    fetchPage(1)
      .then((first) => {
        const pageCount = Math.min(
          MAX_PAGES,
          Math.max(1, Math.ceil(first.total / 200)),
        );
        // 首页已经拿到（或首页就不满一页），无需再发请求
        if (pageCount <= 1 || first.records.length < 200) {
          return first.records;
        }
        const rest = Array.from({ length: pageCount - 1 }, (_, index) => fetchPage(index + 2));
        return Promise.all(rest).then((pages) => (
          first.records.concat(...pages.map((page) => page.records))
        ));
      })
      .then((all) => {
        setEntries(all);
        // 全量视图（无分组、无关键字）时快照本命名空间的分组清单：分组下拉的数据源。
        // 带过滤的加载不清不覆盖——快照必须始终是"该命名空间一共有哪些组"。
        if (!group && !kw) {
          const seen = new Map<string, number>();
          all.forEach((entry) => seen.set(entry.group, (seen.get(entry.group) ?? 0) + 1));
          setNamespaceGroups((prev) => ({
            ...prev,
            [namespaceId]: Array.from(seen.entries()).sort((left, right) => left[0].localeCompare(right[0])),
          }));
        }
      })
      .catch((error: unknown) => {
        // 失败绝不落成空列表：空列表会被读成「该命名空间没有配置」
        setEntries([]);
        setEntriesFailed(true);
        setEntriesErrorReason(requestFailureReason(error));
        setEntriesDenied(isPermissionDenied(error));
        setEntriesDisabled(isFeatureDisabled(error));
      })
      .finally(() => setEntriesLoading(false));
  }, []);

  /*
   * 2026-11-21 波10 W-F3·受控删除执行（后端契约 W-J1：POST /delete 带 expectedMd5
   * 乐观锁）。失败分类走 api 判别，每类给人话 + 对应处置：
   * - 409 DELETE_CONFLICT：内容已被他人变更——刷新列表让人重看再决定；
   * - 403 public（PUBLIC_WRITE_FORBIDDEN）：无条件拒删（入口本应置灰，这是兜底）；
   * - 403 生产（PRODUCTION_DELETE_FORBIDDEN）：独立开关 allow-delete-production；
   * - 404 CONFIG_NOT_FOUND：可能已被他人删除——刷新列表对账即结束；
   * - 其余：如实报「删除未完成」，不冒充任何一种语义态。
   * 成功：notify 带 md5 短码 + 刷新列表与命名空间计数（条数变了）。
   */
  const doDeleteEntry = useCallback(async (entry: ConfigEntry) => {
    if (!activeNamespaceId) {
      return;
    }
    setDeleting(true);
    try {
      const receipt = await deleteConfig({
        namespaceId: activeNamespaceId,
        group: entry.group,
        dataId: entry.dataId,
        expectedMd5: entry.md5 ?? null,
      });
      notify(`已删除 ${receipt.dataId}${receipt.deletedMd5 ? `（删除前内容 md5 ${shortMd5(receipt.deletedMd5)}）` : ''}`);
      setDeleteOpen(false);
      setDeleteTarget(null);
      loadNamespaces();
      loadEntries(activeNamespaceId, activeGroup, keyword);
    } catch (error) {
      if (isDeleteConflict(error)) {
        notify('内容已被他人变更，请刷新后重试（删除未执行）', { tone: 'warning' });
        loadEntries(activeNamespaceId, activeGroup, keyword);
      } else if (isPublicWriteForbidden(error)) {
        notify('public 命名空间严格禁止删除（服务端无条件拒绝，无任何开关可放行）', { tone: 'warning' });
      } else if (isProductionDeleteForbidden(error)) {
        notify('生产命名空间默认禁止删除，如需删除请联系管理员开启 allow-delete-production 开关（开关状态前端不可见，以实际为准）', { tone: 'warning' });
      } else if (isConfigNotFound(error)) {
        notify('该配置已不存在（可能已被他人删除），列表已刷新', { tone: 'info' });
        setDeleteOpen(false);
        setDeleteTarget(null);
        loadEntries(activeNamespaceId, activeGroup, keyword);
      } else {
        notify('删除未完成（数据面拒绝或网络异常），请重试', { tone: 'warning' });
      }
    } finally {
      setDeleting(false);
    }
  }, [activeNamespaceId, activeGroup, keyword, loadEntries, loadNamespaces]);

  /*
   * 2026-11-21 波10 W-F3·打开克隆弹层：现场拉组内全量清单（GroupDiffDrawer 同款
   * listConfigEntries({group, pageSize:200})——不吃 entries，当前关键字过滤不该收窄
   * 「整组」的宾语），拉到后经 buildGroupExportPlan 按 dataId 序截前 30 份
   * （GROUP_DIFF_MAX_FILES，整组 diff 同纪律；截断如实进预览文案）。
   */
  const openCloneGroup = useCallback(async (group: string) => {
    if (!activeNamespaceId) {
      return;
    }
    setCloneGroup(group);
    setCloneOpen(true);
    setCloneTargetNs(null);
    // 展开态随弹窗重开复位（会话态纪律，见 clonePlanExpanded 注释）
    setClonePlanExpanded(false);
    setCloneProgress(null);
    setClonePlan(null);
    setCloneInventory(null);
    setCloneListFailed(false);
    setCloneListLoading(true);
    try {
      const page = await listConfigEntries({ namespaceId: activeNamespaceId, group, pageNum: 1, pageSize: 200 });
      /*
       * 2026-11-22 波14 W-A6·任务4：plan 之外整份排序清单也存下来（totalFiles 从 plan
       * 拿真总数——截断文案/「继续克隆」按钮的剩余数都以真数计，不默默砍 30）。
       * 排序与 buildGroupExportPlan 内部同一字典序，续窗 slice(offset) 才与首窗同序。
       */
      const plan = buildGroupExportPlan(page.records);
      setCloneInventory([...page.records]
        .sort((left, right) => left.dataId.localeCompare(right.dataId))
        .map(({ dataId, format }) => ({ dataId, format })));
      setClonePlan(plan.items.map(({ dataId, format }) => ({ dataId, format })));
    } catch {
      setCloneListFailed(true);
    } finally {
      setCloneListLoading(false);
    }
  }, [activeNamespaceId]);

  /*
   * 继续克隆（2026-11-22 波14 W-A6·任务4）：对清单尾部再开一个窗口追加进 clonePlan
   * ——GroupDiffDrawer「继续对比剩余 N 份」同构（同一份清单滑 offset + 按 dataId
   * 防御性去重：清单若在两次窗口间被并发发布改变，也不许同一文件出现两行）。
   * offset 取 clonePlan.length：快照清单序稳定，正常路径下 plan 恰为清单前缀，
   * slice 从未入计划的下一份开始；去重只兜底异常路径（最坏少追加几份，不重复发布）。
   */
  const continueCloneWindow = useCallback(() => {
    if (!cloneInventory || !clonePlan || cloneRunning) {
      return;
    }
    const seen = new Set(clonePlan.map((item) => item.dataId));
    const windowItems = cloneInventory
      .slice(clonePlan.length, clonePlan.length + GROUP_DIFF_MAX_FILES)
      .filter((item) => !seen.has(item.dataId))
      .map(({ dataId, format }) => ({ dataId, format }));
    if (windowItems.length) {
      setClonePlan([...clonePlan, ...windowItems]);
    }
  }, [cloneInventory, clonePlan, cloneRunning]);

  /*
   * 2026-11-21 波10 W-F3·整组克隆执行。每份文件三步（全部现场拉，绝不缓存）：
   * ① fetch 源环境原文（getConfigContent 带 ETag 通道——R173 判例：绝不用显示层
   *   可能 masked 的内容 seed；fetch 回来仍 masked（该账号在源环境只见掩码）→
   *   该份记失败「源内容脱敏」，绝不把 ****** 写进目标环境）；
   * ② fetch 目标环境同坐标配置拿 ETag：拿到 → baseMd5=ETag（走既有 publish CAS 链，
   *   目标被人改过则 409 该份失败）；404/CONFIG_NOT_FOUND（目标还没有）→
   *   baseMd5=CREATE 哨兵新建；其余 fetch 失败或 200 无 ETag → 基准不明，该份记
   *   失败绝不盲发（终审 P1：catch 吞一切错误把「读取失败」当「目标不存在」，
   *   CREATE 哨兵会跳过 CAS 无锁覆盖目标既有内容）；
   * ③ publishConfig 到目标 ns（group/dataId 原坐标不变，环境是克隆唯一变量）。
   * 并发 ≤3（runConcurrencyPool，groupExport 共用落点）；失败不中断（记 dataId+
   * 原因继续下一份）；30 份上限在 openCloneGroup 的清单截断已生效。
   * 终审 P1 toast 风暴：两次 getConfigContent 都带 suppressGlobalError——全新目标
   * 环境克隆主用例每份目标 404 都弹全局「配置不存在」最多 30 条；失败语义由弹层
   * 失败清单承担。终审 P2：汇总 notify 在池 await 完成后用局部计数发出（StrictMode
   * 下 setState updater 会被双调用，notify 这种副作用放进 updater 就是双 toast）。
   */
  const runCloneGroup = useCallback(async () => {
    if (!activeNamespaceId || !cloneGroup || !cloneTargetNs || !clonePlan) {
      return;
    }
    setCloneRunning(true);
    setCloneProgress({ done: 0, ok: 0, failures: [] });
    let done = 0;
    let ok = 0;
    const failures: Array<{ dataId: string; reason: string }> = [];
    await runConcurrencyPool(clonePlan, async (item) => {
      let reason: string | null = null;
      try {
        const source = await getConfigContent({
          namespaceId: activeNamespaceId,
          group: cloneGroup,
          dataId: item.dataId,
          suppressGlobalError: true,
        });
        if (source.content.masked === true || source.content.truncated === true) {
          reason = '源内容被脱敏/截断，禁止克隆（会把掩码/残文写进目标环境）';
        } else {
          let baseMd5 = 'CREATE';
          try {
            const target = await getConfigContent({
              namespaceId: cloneTargetNs,
              group: cloneGroup,
              dataId: item.dataId,
              suppressGlobalError: true,
            });
            if (target.etag) {
              baseMd5 = target.etag;
            } else {
              reason = '目标基准缺失（无 ETag），无法带乐观锁克隆';
            }
          } catch (error) {
            if (isConfigNotFound(error)) {
              /* 目标尚无该配置 → CREATE 哨兵新建（404 是常态不是错误） */
            } else {
              reason = '目标基准读取失败（网络/权限/数据面拒绝）';
            }
          }
          if (!reason) {
            await publishConfig({
              namespaceId: cloneTargetNs,
              group: cloneGroup,
              dataId: item.dataId,
              content: source.content.content,
              baseMd5,
            });
          }
        }
      } catch (error) {
        reason = isPublishConflict(error)
          ? '目标环境内容已变更（CAS 冲突），请单独核对后重试'
          : '源读取或发布失败（网络/权限/数据面拒绝）';
      }
      done += 1;
      if (reason) {
        failures.push({ dataId: item.dataId, reason });
      } else {
        ok += 1;
      }
      setCloneProgress((prev) => ({
        done: (prev?.done ?? 0) + 1,
        ok: (prev?.ok ?? 0) + (reason ? 0 : 1),
        failures: reason ? [...(prev?.failures ?? []), { dataId: item.dataId, reason }] : (prev?.failures ?? []),
      }));
    }, { concurrency: GROUP_EXPORT_POOL_CONCURRENCY });
    setCloneRunning(false);
    notify(failures.length
      ? `整组克隆完成：成功 ${ok}/${done}，失败 ${failures.length} 份（见弹层清单）`
      : `整组克隆完成：${ok}/${done} 份已发布到 ${cloneTargetNs}`,
      failures.length ? { tone: 'warning' } : undefined);
    loadNamespaces();
  }, [activeNamespaceId, cloneGroup, cloneTargetNs, clonePlan, loadNamespaces]);

  /**
   * 2026-11-19 实测：下面那个 effect 直接吃 `keyword`，于是**每敲一个字符就发一个请求**
   * （每 60ms 一击连敲 6 次 → 6 个 `GET /config-center/configs?keyword=…`）。
   * 配置中心一次还要翻多页（见上面 fetchPage 的并行取法），逐字打代价更大。
   * 这里加 300ms 防抖：停手才拉一次。与 MCP 05 那条同类（那边是依赖数组把防抖架空）。
   */
  const [debouncedKeyword, setDebouncedKeyword] = useState(keyword);
  useEffect(() => {
    const timer = window.setTimeout(() => setDebouncedKeyword(keyword), 300);
    return () => window.clearTimeout(timer);
  }, [keyword]);

  /*
   * ── 内容检索（2026-11-20 C1，用户实报「想按配置内容找」无入口）────────────
   *
   * 主搜框关键字只匹配 dataId（Nacos 检索不下推内容），这里给工具栏加「按坐标 /
   * 按内容」模式切换：坐标模式 = 既有行为一字不动（keyword/深链/防抖全链不变）；
   * 内容模式 = 独立 contentKeyword（不写 cc-kw——那是坐标检索的深链语义，
   * 内容检索是会话性动作）+ 防抖后走 searchContent（服务端逐份扫描，60s 档超时）。
   * 空关键词不发起；失败由面板内嵌重试，不弹全局 toast（suppressGlobalError）。
   */
  const [searchMode, setSearchMode] = useState<'coord' | 'content'>('coord');
  const [contentKeyword, setContentKeyword] = useState('');
  const [debouncedContentKeyword, setDebouncedContentKeyword] = useState('');
  /*
   * 内容检索的分组过滤（2026-11-22 波14 W-A6·任务3）：REST 已支持（api 层 group 已
   * 透传），ns 级分组列表太大逐份扫描慢——限定单分组是「在 redis 组里找密码字段」
   * 的主用例。null=全部分组。分组是 ns 级坐标：切 ns 时旧分组多半不存在，下方 effect
   * 跟随 ns 清空（不留在新 ns 发一个必然空集的 group）。
   */
  const [contentSearchGroup, setContentSearchGroup] = useState<string | null>(null);
  useEffect(() => {
    setContentSearchGroup(null);
  }, [activeNamespaceId]);
  const [contentResult, setContentResult] = useState<ConfigContentSearchResult | null>(null);
  const [contentSearching, setContentSearching] = useState(false);
  const [contentSearchFailed, setContentSearchFailed] = useState(false);
  /** 用户主动掐断（≠失败）：面板据此给「已取消 + 重新检索」，不误报成扫描失败。 */
  const [contentSearchCancelled, setContentSearchCancelled] = useState(false);
  /** 在飞扫描的控制器：面板「取消检索」按它断连（120s 硬顶之外的即时出口）。 */
  const contentSearchAbortRef = useRef<AbortController | null>(null);
  /** 重试信号（自增触发检索 effect 重跑——debounced 词没变时也要能重发）。 */
  const [contentSearchSeq, setContentSearchSeq] = useState(0);
  useEffect(() => {
    const timer = window.setTimeout(() => setDebouncedContentKeyword(contentKeyword), 300);
    return () => window.clearTimeout(timer);
  }, [contentKeyword]);
  useEffect(() => {
    const kw = debouncedContentKeyword.trim();
    // 空关键词不发起（全量扫描是重请求，不该被空词误触发）；退出内容模式即清面板。
    if (searchMode !== 'content' || !kw) {
      setContentResult(null);
      setContentSearchFailed(false);
      setContentSearchCancelled(false);
      return;
    }
    let cancelled = false;
    // R151 in-flight 抑制：300ms 防抖只管「停手才发」，继续输入/切命名空间仍会叠加
    // 多次 60s 档全量重扫。cancelled 只丢响应（渲染层），服务端扫描照跑；abort 传到
    // axios 层断开连接（服务端压力层）——双保险，两层各自保留。group 变更同入依赖
    //（换分组=换扫描范围，旧分组在途回包作废）。
    const controller = new AbortController();
    contentSearchAbortRef.current = controller;
    setContentSearching(true);
    setContentSearchFailed(false);
    setContentSearchCancelled(false);
    searchContent({
      keyword: kw,
      namespaceId: activeNamespaceId ?? undefined,
      group: contentSearchGroup ?? undefined,
      signal: controller.signal,
    })
      .then((result) => {
        if (!cancelled) {
          setContentResult(result);
        }
      })
      .catch(() => {
        if (!cancelled) {
          // 失败绝不落成「0 命中」——那是把「没搜成」画成「没有」；
          // 但用户点「取消检索」断连不是失败，单独落「已取消」可重开。
          setContentResult(null);
          if (controller.signal.aborted) {
            setContentSearchCancelled(true);
          } else {
            setContentSearchFailed(true);
          }
        }
      })
      .finally(() => {
        if (contentSearchAbortRef.current === controller) {
          contentSearchAbortRef.current = null;
        }
        if (!cancelled) {
          setContentSearching(false);
        }
      });
    return () => {
      cancelled = true;
      controller.abort();
    };
  }, [searchMode, debouncedContentKeyword, activeNamespaceId, contentSearchGroup, contentSearchSeq]);

  /** 用户主动取消内容检索：断连即有收益（渲染层不再等 60s），失败态由 abort 分支单独呈现。 */
  const cancelContentSearch = useCallback(() => {
    contentSearchAbortRef.current?.abort();
  }, []);

  useEffect(() => {
    if (!activeNamespaceId) {
      return;
    }
    loadEntries(activeNamespaceId, activeGroup, debouncedKeyword);
  }, [activeNamespaceId, activeGroup, debouncedKeyword, loadEntries]);

  /*
   * 跨命名空间按 group 检索（2026-11-18）。
   *
   * <p>为什么在前端聚合：后端 `group` 参数是**精确匹配**（实测 `group=redis` → 0 条），
   * 模糊通配 `group=*redis*` 在 MSE 上直接 **504 网关超时**。而本页对单个命名空间已经是
   * 「分页全量拉取」，把同样的取法套到全部命名空间后，客户端做子串匹配既可靠又即时。
   *
   * <p>成本控制：只有用户**显式开启**该模式才拉全部命名空间（qa/uat/prd 等合计约 7 次分页请求），
   * 拉完缓存；关掉或切换命名空间不会重复拉。
   */
  /*
   * 树的键盘导航（2026-11-18）：资源中心的表格行早有 ↑↓/Home/End，配置中心的两棵树却只能用
   * Tab 一个个过——在几百个分组的目录里等于不可用。这里按 ARIA 惯例补齐：↑↓ 逐项、Home/End 直达，
   * 越界不环绕（环绕会让人"按错一下飞到另一端"）。
   *
   * <p>挂在**容器**上而不是每个按钮上：两棵树共用一个处理器，新增树项不必记得接线；
   * 索引计算在纯函数 `nextTreeIndex` 里，边界（单项/空表/无关按键/越界）都有单测。
   */
  const handleRovingKeyDown = useCallback((event: React.KeyboardEvent<HTMLElement>) => {
    /*
     * 泛化为「容器 + 选择器」：树与列表共用一个处理器。
     * 选择器写在容器的 data-roving-selector 上，新增可导航容器只要加属性，不必再写一份逻辑。
     */
    const selector = (event.currentTarget as HTMLElement).dataset.rovingSelector;
    if (!selector) {
      return;
    }
    const buttons = Array.from(
      event.currentTarget.querySelectorAll<HTMLButtonElement>(selector),
    );
    const currentIndex = buttons.indexOf(document.activeElement as HTMLButtonElement);
    if (currentIndex < 0) {
      return;
    }
    const target = nextTreeIndex(currentIndex, buttons.length, event.key);
    if (target === null) {
      return;
    }
    event.preventDefault();
    buttons[target]?.focus();
  }, []);

  const [xnsMode, setXnsMode] = useState(() => readConfigCenterUrlState(window.location.search).mode === 'xns');
  /** 右键菜单操作的结果提示（1.6s 后自动消失；不依赖 antd 静态 message）。 */
  const [ctxStatus, setCtxStatus] = useState<string | null>(null);
  const showCtxStatus = useCallback((text: string) => {
    setCtxStatus(text);
    window.setTimeout(() => setCtxStatus(null), 1800);
  }, []);
  const copyToClipboard = useCallback((text: string, okMessage: string) => {
    if (navigator.clipboard?.writeText) {
      navigator.clipboard.writeText(text)
        .then(() => showCtxStatus(okMessage))
        .catch(() => showCtxStatus('复制失败，请手动选中文本复制'));
    } else {
      showCtxStatus('复制失败，请手动选中文本复制');
    }
  }, [showCtxStatus]);
  /** 某个分组的可分享链接（复用 cc-* 深链参数）。 */
  const groupShareLink = useCallback((group: string) => {
    const search = writeConfigCenterUrlSearch(window.location.search, {
      namespaceId: activeNamespaceId ?? undefined,
      group,
    });
    return `${window.location.origin}${window.location.pathname}${search}#/config-center`;
  }, [activeNamespaceId]);
  /**
   * 某条配置的可分享链接（2026-11-20 W16）：cc-ns/cc-group + cc-kw=dataId 深链——
   * 与连接中心「查看配置」跳入本页同一契约（connectionConfigProfileUrl），
   * 打开即定位到该 ns/分组、主搜框预填该 dataId。
   */
  const entryShareLink = useCallback((entry: Pick<ConfigEntry, 'group' | 'dataId'>) => {
    const search = writeConfigCenterUrlSearch(window.location.search, {
      namespaceId: activeNamespaceId ?? undefined,
      group: entry.group,
      keyword: entry.dataId,
    });
    return `${window.location.origin}${window.location.pathname}${search}#/config-center`;
  }, [activeNamespaceId]);
  /**
   * 分组右键菜单（2026-11-20 W16 抽成共享工厂）：左栏分组项与主列表组头行接**同一份**
   * 菜单——复制组名/复制组链接/只看该组/整组对比。首版（2026-11-19）只挂左栏；组聚拢
   * （2026-11-20）后组头就在主列表行集里，组头无右键＝在主列表看到组名想复制/想整组
   * 对比，还得回左栏找同一个项。两处接同一处理函数（零新逻辑），改菜单只改这一处。
   */
  const groupContextMenu = useCallback((group: string): MenuProps => ({
    items: [
      { key: 'copy-name', label: '复制分组名' },
      { key: 'copy-link', label: '复制该分组链接' },
      { key: 'only', label: '只看该分组' },
      /*
       * 整组对比入口（2026-11-19）：动作的宾语是「这个分组」，入口贴在分组项上才不需要
       * 先选中再找按钮；读数带 actions 已有 5 个控件，再放第 6 个会挤压 300px 主搜框
       * （窄 iframe 里已实测过一次）。命名空间不足 2 个时禁用（没有可对比的对端）。
       */
      { key: 'group-diff', label: '整组对比…', disabled: namespaces.length < 2 },
      /*
       * 2026-11-21 波10 W-F3·整组克隆入口（组头/左栏分组右键同一份工厂——「整组对比」
       * 同款共享裁决）。无写权限不渲染（行菜单 edit-content/delete-config 同语义）；
       * 命名空间不足 2 无目标环境可去。弹层内选目标 ns（public/生产目标在 Select
       * 选项里置灰，蓝本子菜单同判据）+ 清单预览 + 逐份 publish 的进度与失败清单。
       */
      ...(canWriteConfig && namespaces.length > 1 ? [{
        key: 'clone-group',
        label: '整组克隆到…',
      }] : []),
    ],
    onClick: ({ key, domEvent }) => {
      domEvent.stopPropagation();
      if (key === 'copy-name') {
        copyToClipboard(group, `已复制分组名：${group}`);
      } else if (key === 'copy-link') {
        copyToClipboard(groupShareLink(group), '已复制该分组的链接');
      } else if (key === 'only') {
        setActiveGroup(group);
      } else if (key === 'group-diff') {
        setGroupDiffGroup(group);
        setGroupDiffOpen(true);
      } else if (key === 'clone-group') {
        void openCloneGroup(group);
      }
    },
  }), [copyToClipboard, groupShareLink, namespaces.length, canWriteConfig, openCloneGroup]);
  /* KeepAlive 二次进入 URL 重读（2026-11-20）：上方挂载懒初始化（initialView/keyword/
     listSort/xnsMode 四处 useState 初值里的 readConfigCenterUrlState）只消费首挂载那一次，
     切 tab 后页面常驻不重挂——连接中心行内「查看配置」跳 cc-* 三键进来时定位全丢。这里
     监听 hashchange 重读：ns/group/sort 仅在 URL 提供时覆盖（浏览位置语义，缺省保持现状），
     keyword/mode 一律以 URL 为准（换位置清旧检索 + 深链必退 xns，否则 ns 设置不生效——
     jumpToGroup「设 ns+设 group+清 keyword」同款范式）。各 setter 即挂载链路同款，
     条目加载/URL 回写两个 effect 自动跟进。防自覆盖依赖「本页回写走 replaceState 不派发
     事件」（reactRouterShim 包装同样不派发），机制注记见 usePageUrlParamSync.ts。
     声明在下方回写 effect 之前：该 effect 的依赖数组要引用 refreshConsumed（渲染期
     立即求值，先声明才不触发 TDZ）。 */
  const refreshConsumed = usePageUrlParamSync({
    keys: CONFIG_CENTER_URL_KEYS,
    routeHash: '#/config-center',
    apply: (params) => {
      const state = readConfigCenterUrlState(params.toString());
      if (state.namespaceId) {
        setActiveNamespaceId(state.namespaceId);
      }
      if (state.group) {
        setActiveGroup(state.group);
      }
      setKeyword(state.keyword ?? '');
      setXnsMode(state.mode === 'xns');
      if (state.sort) {
        setListSort(state.sort);
      }
    },
  });

  useEffect(() => {
    const next = writeConfigCenterUrlSearch(window.location.search, {
      namespaceId: activeNamespaceId ?? undefined,
      group: activeGroup ?? undefined,
      keyword,
      mode: xnsMode ? 'xns' : undefined,
      sort: listSort ?? undefined,
    });
    if (next !== window.location.search) {
      window.history.replaceState(null, '', `${window.location.pathname}${next}${window.location.hash}`);
    }
    // consumed 对齐（P1）：本回写走 replaceState 不派发事件，usePageUrlParamSync 感知
    // 不到页面状态已变——末尾显式对齐，否则用户页内切命名空间后，他页跳回携带与挂载时
    // 相同的参数会被同值守卫静默吞掉。幂等：URL 未变时快照相同无副作用。
    refreshConsumed();
  }, [activeNamespaceId, activeGroup, keyword, xnsMode, listSort, refreshConsumed]);
  const [xnsLoading, setXnsLoading] = useState(false);
  const [xnsFailed, setXnsFailed] = useState(false);
  /**
   * 2026-11-18：改吃**服务端 group 索引**（`GET /config-center/groups`，60s TTL）。
   * 之前是前端逐命名空间分页拉配置再在浏览器里过滤（qa/uat/prd 合计约 1351 条），
   * 换关键字就重拉一遍。现在一次请求拿到索引，关键字过滤在内存完成。
   */
  const [xnsIndex, setXnsIndex] = useState<ConfigGroupRef[]>([]);
  /** 索引生成至今的毫秒数：索引非实时，界面必须如实说明「有多新」。 */
  const [xnsStaleMs, setXnsStaleMs] = useState(0);
  /** 「刷新」按钮触发的索引重载令牌：变化即重拉索引（2026-11-24）。 */
  const [xnsReloadToken, setXnsReloadToken] = useState(0);
  /** 下一次索引请求是否穿透服务端 60s 缓存（由刷新按钮置位，一次性消费）。 */
  const groupsForceOnceRef = useRef(false);

  useEffect(() => {
    if (!xnsMode) {
      return;
    }
    let cancelled = false;
    setXnsLoading(true);
    setXnsFailed(false);
    const forceRefresh = groupsForceOnceRef.current;
    groupsForceOnceRef.current = false;
    listConfigGroups(undefined, forceRefresh ? { refresh: true } : undefined)
      .then((rows) => {
        if (cancelled) {
          return;
        }
        setXnsIndex(rows);
        setXnsStaleMs(rows.length ? rows[0].staleAfterMillis : 0);
      })
      .catch(() => {
        if (!cancelled) {
          setXnsFailed(true);
        }
      })
      .finally(() => {
        if (!cancelled) {
          setXnsLoading(false);
        }
      });
    return () => {
      cancelled = true;
    };
  }, [xnsMode, xnsReloadToken]);

  /**
   * 2026-11-18：不再硬截断 300 条——服务端索引一次给 741 个分组，截断会让第 301 名之后
   * 永远不可达（用户最初的抱怨正是"列表看不全/不能收起"）。改为**按命名空间分组 + 可折叠**：
   * 屏上首屏只展开看得到的部分，其余按需展开，总量不再被砍。
   */
  const xnsMatches = useMemo(() => {
    if (!xnsMode) {
      return [] as ConfigGroupRef[];
    }
    const needle = groupFilter.trim().toLowerCase();
    return needle
      ? xnsIndex.filter((row) => row.group.toLowerCase().includes(needle))
      : xnsIndex;
  }, [xnsMode, xnsIndex, groupFilter]);

  /** 按命名空间分组（分组数降序、桶内按配置数降序）；排序规则在纯函数里，有单测。 */
  const xnsBaseMatches = useMemo(() => xnsMatches, [xnsMatches]);
  /**
   * 命名空间快捷筛选（2026-11-18）：命中 741 个分组时，光靠折叠还是要滚很久才能到目标命名空间。
   * 顶部给一排 chips（全部 + 每个命名空间及其分组数），点一下只看那一个——数据全部来自服务端索引，
   * 不需要新接口（服务端索引没有 publicGroup，所以不能做"仅非 public"这类过滤，别硬凑）。
   */
  const [xnsNamespaceFilter, setXnsNamespaceFilter] = useState<string[]>([]);
  /** 每个命名空间内选中的 group 前缀族（按 namespaceId 分别记，互不干扰）。 */
  const [xnsPrefixFilter, setXnsPrefixFilter] = useState<Record<string, string>>({});
  /*
   * 2026-11-19：xns 前缀族 chips 的展开出口——此前「…另有 N 族」是死文案，
   * 第 9 族之后只能靠检索框绕，点不到就是没有。
   */
  const [xnsPrefixExpanded, setXnsPrefixExpanded] = useState(false);
  const xnsNamespaceStats = useMemo(() => {
    const counters = new Map<string, number>();
    for (const row of xnsBaseMatches) {
      counters.set(row.namespaceId, (counters.get(row.namespaceId) || 0) + 1);
    }
    return Array.from(counters.entries())
      .sort((a, b) => (b[1] - a[1]) || a[0].localeCompare(b[0]))
      .map(([namespaceId, count]) => ({ namespaceId, count }));
  }, [xnsBaseMatches]);
  const xnsGroups = useMemo(
    () => groupRowsByNamespace(
      xnsNamespaceFilter.length
        ? xnsBaseMatches.filter((row) => xnsNamespaceFilter.includes(row.namespaceId))
        : xnsBaseMatches,
    ),
    [xnsBaseMatches, xnsNamespaceFilter],
  );
  /*
   * 2026-11-19：xns 导出行集——命名空间 chips 与前缀族过滤之后的索引行（与屏幕所见同源），
   * 但**不含**「每组分批显示 30 行」的截断与折叠态：那两样是屏幕分页不是数据筛选，
   * 导出若跟着截断，文件里只有 30 条会让人以为该命名空间就 30 个分组（诚实导出）。
   */
  const xnsExportRows = useMemo(() => xnsGroups.flatMap((nsGroup) => {
    const activePrefix = xnsPrefixFilter[nsGroup.namespaceId] ?? null;
    return activePrefix
      ? nsGroup.rows.filter((row) => groupPrefix(row.group) === activePrefix)
      : nsGroup.rows;
  }), [xnsGroups, xnsPrefixFilter]);
  /** 折叠的命名空间集合（默认全展开）。 */
  const [collapsedNamespaces, setCollapsedNamespaces] = useState<string[]>([]);
  /*
   * 2026-11-19：Ctrl/⌘+K 快速跳转到分组。连接中心与资源中心都有命令面板，配置中心没有——
   * 而这里恰恰最容易"在 741 个分组里找不到"。这里用轻量实现：打开时拉一次服务端 group 索引
   * （已有 60s TTL 缓存），本地过滤，回车直达该命名空间+分组。
   */
  const [paletteOpen, setPaletteOpen] = useState(false);
  const [paletteQuery, setPaletteQuery] = useState('');
  const [paletteRows, setPaletteRows] = useState<ConfigGroupRef[]>([]);
  const [paletteLoading, setPaletteLoading] = useState(false);
  useEffect(() => {
    const onKeyDown = (event: KeyboardEvent) => {
      if ((event.metaKey || event.ctrlKey) && (event.key === 'k' || event.key === 'K')) {
        /*
         * R49 终审 P1-2:KeepAlive 双开守卫(连接/资源页四态判例同款)——
         * 本页隐藏时 ⌘K 让给当前可见页(它可能挂着 PageQuickPalette)。
         */
        const root = document.querySelector('.infrastructure-config-center-page');
        if (root?.closest('.infra-keepalive-page')?.hasAttribute('hidden')) {
          return;
        }
        event.preventDefault();
        setPaletteOpen((prev) => !prev);
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, []);
  useEffect(() => {
    if (!paletteOpen || paletteRows.length > 0) {
      return;
    }
    let cancelled = false;
    setPaletteLoading(true);
    listConfigGroups()
      .then((rows) => { if (!cancelled) setPaletteRows(rows); })
      .catch(() => { if (!cancelled) setPaletteRows([]); })
      .finally(() => { if (!cancelled) setPaletteLoading(false); });
    return () => { cancelled = true; };
  }, [paletteOpen, paletteRows.length]);
  const paletteMatches = useMemo(() => {
    const needle = paletteQuery.trim().toLowerCase();
    if (!needle) {
      return paletteRows.slice(0, 20);
    }
    return paletteRows
      .map((row) => ({
        row,
        score: paletteScore([row.group, row.namespaceId], needle),
      }))
      .filter((item) => item.score >= 0)
      .sort((left, right) => right.score - left.score
        || left.row.group.localeCompare(right.row.group))
      .map((item) => item.row)
      .slice(0, 20);
  }, [paletteRows, paletteQuery]);
  /*
   * 2026-11-19(CMP R4,对标 ES 控制台法则 4):最近使用置顶。741 个分组里,
   * 用户反复跳的往往是同一小撮——空查询时"最近使用"成组置顶(8 条),
   * 执行即记账(键 infra.config.paletteRecent.v1,已入 prefsKeys 注册表)。
   * 注:ES 侧的拼音别名表在这里刻意不搬——本面板词条全是英文分组名,
   * 拼音别名没有作用对象(台账 DEEP-COMPARE-50 R4 记档)。
   * 2026-11-21 波9 W-F2b:记账扩到 dataId 级——打开内容抽屉即记
   * {ns,group,dataId}(ResourceLocatorPage 行点击不记账的教训:看到=用到,
   * 打开抽屉这个动作本身就是"最近查看"),palette 命中直达重开该配置;
   * 载荷向后兼容(旧条目无 dataId 字段=分组项,照旧走 jumpToGroup),
   * 同键扩展形态、prefsKeys 零新键。
   */
  const [paletteRecent, setPaletteRecent] = useState<Array<{ namespaceId: string; group: string; dataId?: string }>>(() => {
    try {
      const raw = window.localStorage.getItem('infra.config.paletteRecent.v1');
      const parsed = raw ? JSON.parse(raw) : [];
      return Array.isArray(parsed) ? parsed.slice(0, 8) : [];
    } catch {
      return [];
    }
  });
  /*
   * 2026-11-22 固定 maxHeight 补「展开」出口：palette 结果区 maxHeight 320（≈9 行）
   * 此前没有出口——741 组的索引里命中 20 条 + 最近使用 8 条时，尾部只能靠滚动条猜。
   * 收起 320 / 展开 960（×3，弹窗场景防溢出——不再无限解除，Modal 本身不是滚动容器）。
   * 展开态是**会话态**（useState 不落 localStorage）：弹窗即开即走的浏览辅助，不是偏好；
   * 选择任意条目（jumpToGroup / openConfig）后自动收回复原，防下次打开残留满屏列表。
   * 阈值取 9：≤9 行时 320px 装得下，开关是噪点；行数含最近使用段（空查询才渲染）。
   * 去重规则与渲染严格同源（paletteMatchRows 即主列表数据源，行数不会与所见漂移）。
   */
  const [paletteExpanded, setPaletteExpanded] = useState(false);
  const paletteMatchRows = useMemo(() => (paletteQuery.trim()
    ? paletteMatches
    : paletteMatches.filter((row) => !paletteRecent.some(
      (item) => item.namespaceId === row.namespaceId && item.group === row.group && !item.dataId,
    ))), [paletteMatches, paletteQuery, paletteRecent]);
  /* paletteRowCount 与动作段（paletteActions）一起声明在 exportListCsv 之后——
     动作依赖页面动作函数（新建/导入/导出），在那之前声明会踩 TDZ（本文件
     useCallback 渲染期立即求值的既有纪律，openContentMatch 同注记）。 */
  const PALETTE_LIST_MAX_COLLAPSED = 320;
  const PALETTE_LIST_MAX_EXPANDED = 960;
  const PALETTE_EXPAND_THRESHOLD = 9;
  const jumpToGroup = useCallback((row: ConfigGroupRef) => {
    setActiveNamespaceId(row.namespaceId);
    setActiveGroup(row.group);
    setKeyword('');
    setPaletteOpen(false);
    // 选择即收回复原（2026-11-22 展开出口纪律，见 paletteExpanded 注释）
    setPaletteExpanded(false);
    setPaletteQuery('');
    setPaletteRecent((prev) => {
      const next = [
        { namespaceId: row.namespaceId, group: row.group },
        // 去重只压同坐标的**分组项**（!item.dataId）——配置项（最近查看的某份
        // 文件）与本动作宾语不同，跳分组不得把它挤掉。
        ...prev.filter((item) => !(item.namespaceId === row.namespaceId && item.group === row.group && !item.dataId)),
      ].slice(0, 8);
      try {
        window.localStorage.setItem('infra.config.paletteRecent.v1', JSON.stringify(next));
      } catch { /* 隐私模式:记忆是增强,不因它报错 */ }
      return next;
    });
  }, []);
  const toggleNamespace = useCallback((namespaceId: string) => {
    setCollapsedNamespaces((prev) => (
      prev.includes(namespaceId) ? prev.filter((id) => id !== namespaceId) : prev.concat(namespaceId)
    ));
  }, []);
  /**
   * 每个命名空间**分批显示**（2026-11-18）：qa 一展开就是 268 行，整屏都是同名家族，
   * 找东西反而更难。默认每组先给 30 行，按需「显示更多」——折叠解决"总量"，分批解决"单组太长"。
   * 归零由 setXnsRev[key] 记录；关闭跨命名空间模式或换关键字时重置（见下方 effect）。
   */
  const XNS_REVEAL_STEP = 30;
  const [xnsReveal, setXnsReveal] = useState<Record<string, number>>({});
  const revealMore = useCallback((namespaceId: string, current: number) => {
    setXnsReveal((prev) => ({ ...prev, [namespaceId]: current + XNS_REVEAL_STEP }));
  }, []);
  /*
   * 2026-11-20 A2：左栏分组目录分批渲染（复用 xns 面板 XNS_REVEAL_STEP=30 范式）。
   * 生产单命名空间 239 组此前全量平铺——首屏 DOM 与滚动都是浪费，「找一组先翻过
   * 200 个」比滚动条本身更碍事。reveal 是屏幕分页不是数据筛选：「没有匹配的分组」
   * 判定、右键菜单、activeGroup 高亮都仍吃全量 railGroups。视图定义参数
   * （命名空间 / 分组筛选 / 前缀族）任一变化即回初始 30（对齐 xns「换关键字重置」
   * 防残留语义——换了一屏数据还停在旧展开量，看起来像「筛了没反应」）。
   */
  const [railReveal, setRailReveal] = useState(XNS_REVEAL_STEP);
  useEffect(() => {
    // 关键字变了就回到"每组 30 行"的初始视图，避免残留旧的展开量让人以为筛漏了。
    // 2026-11-19：前缀族 chips 的展开态一并复位（兵蚁审查：展开态跨场景残留，
    // 换过滤条件后仍全量铺开，看起来像"筛了没反应"）。
    setXnsReveal({});
    setXnsNamespaceFilter([]);
    setXnsPrefixFilter({});
    setXnsPrefixExpanded(false);
    setRailPrefixExpanded(false);
  }, [groupFilter, xnsMode]);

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

  /** 分组下拉的选项源：本命名空间的全量快照优先，没有快照（首次加载前）回落 entries 聚合。 */
  const groupSelectSource = (activeNamespaceId && namespaceGroups[activeNamespaceId]) || groups;
  /*
   * A1（2026-11-20 用户实报「筛选名字看不全」）：分组下拉选中值在 min(200px,34vw)
   * 的框内被截断且无 title——长组名（ta-hermes-data-coordinator-svc）选中后只剩
   * 「ta-hermes-…」，没法核对选没选对。外层 Tooltip 给完整「组名 (条数)」（MCP key
   * Select R55 范式同款）；未选中（全部分组）给空串——antd 对空 title 不弹，
   * 不给空串会把「全部分组」也裹出个无意义悬浮框。
   */
  const selectedGroupCount = activeGroup
    ? groupSelectSource.find(([group]) => group === activeGroup)?.[1]
    : undefined;
  const selectedGroupFullLabel = activeGroup
    ? `${activeGroup}${selectedGroupCount !== undefined ? ` (${selectedGroupCount})` : ''}`
    : '';

  const visibleGroups = useMemo(() => {
    const needle = groupFilter.trim().toLowerCase();
    if (!needle) {
      return groups;
    }
    return groups.filter(([group]) => group.toLowerCase().includes(needle));
  }, [groups, groupFilter]);

  /*
   * 2026-11-19：主搜框的「分组命中」（用户实报：配置中心"没有按照 group 检索"）。
   *
   * 顶部关键字是**下推给 Nacos 的 dataId 检索**，不匹配 group；而分组检索框藏在左栏目录里，
   * 用户自然会在主框里打分组名（如 "redis"），得到 0 条就以为检索坏了。
   * 这里把主框关键字同时拿去子串匹配分组目录，命中就在列表顶上给一排 chips——
   * 点 chip = "我其实想找这个分组"：选中该组并清掉关键字（不清的话 dataId 检索
   * 与分组过滤求交，几乎必然空集，等于让用户再撞一次墙）。
   */
  const keywordGroupHits = useMemo(() => {
    const needle = debouncedKeyword.trim().toLowerCase();
    if (!needle || xnsMode) {
      return [] as Array<[string, number]>;
    }
    return groups
      .filter(([group]) => group.toLowerCase().includes(needle))
      .slice(0, 12);
  }, [groups, debouncedKeyword, xnsMode]);

  /*
   * 2026-11-19：左栏此前是 274 个分组的**平铺列表**，只能靠输入框盲搜；而跨命名空间面板
   * 早就有「前缀族」chips（clusterByPrefix，带单测）。这里把同一能力补到左栏——
   * 扫读"onshore 那一族有哪些"不再需要一边打字一边猜。
   */
  const [railPrefix, setRailPrefix] = useState<string | null>(null);
  /*
   * 2026-11-19：前缀族 chips 的展开出口。此前只显前 6 族、多出来的无声消失——
   * 生产 prd 有十几族，第 7 族开始的分组等于"点不到"。「另有 N 族」做成按钮而不是死文案。
   */
  const [railPrefixExpanded, setRailPrefixExpanded] = useState(false);
  const railPrefixClusters = useMemo(
    () => clusterByPrefix(visibleGroups.map(([group, count]) => ({ group, configCount: count }))),
    [visibleGroups],
  );
  const railGroups = useMemo(
    () => railGroupsFor(visibleGroups, railPrefix),
    [visibleGroups, railPrefix],
  );
  // railReveal 重置 effect：声明在 railPrefix 之后（依赖数组渲染期立即求值，
  // 先用后声明会触发 TDZ——refreshConsumed 同款裁决）。
  useEffect(() => {
    setRailReveal(XNS_REVEAL_STEP);
  }, [activeNamespaceId, groupFilter, railPrefix]);

  /** 主列表按排序态排序后的视图（null = 默认序原样返回，不重建引用）。 */
  const sortedEntries = useMemo(() => applyListSort(entries, listSort), [entries, listSort]);
  /*
   * 2026-11-19：主列表「所见行集」= 排序视图再过分组筛选（选中分组精确匹配 / 左栏分组
   * 检索子串）。提取成独立 memo 是因为现在有两个消费方：行渲染与导出 CSV——
   * 导出必须与屏幕所见同一份行集（所见即所导），两处各写一份 filter 迟早漂移
   * （改一处忘另一处，导出文件与列表对不上）。
   */
  const visibleEntries = useMemo(() => sortedEntries.filter((entry) => {
    if (activeGroup) {
      return entry.group === activeGroup;
    }
    const needle = groupFilter.trim().toLowerCase();
    if (!needle) {
      return true;
    }
    return entry.group.toLowerCase().includes(needle);
  }), [sortedEntries, activeGroup, groupFilter]);
  /*
   * 2026-11-20：主列表组聚拢（用户实报「配置中心都没按 group 检索」的最后一公里）。
   *
   * 默认序（listSort=null，即服务端返回序——分组聚集态）且未选组时，把可见行
   * 按 group 聚簇渲染**组头行**（组名 + 条数 + 整组对比钮 + 折叠开关）；此前主列表
   * 纯平铺、每行重复组名，读不按组。两条**自动退化为平铺**的裁决：
   *   · 用户按 dataId/group/format 排序时（listSort 非空）——**排序语义优先**：
   *     用户已显式选择按字段排序，聚簇会把排序结果重新按组打散，等于无声撤销排序；
   *   · 选中分组时（activeGroup 非空）——聚拢自然单组，组头是重复信息（双重标注）。
   * 聚簇在纯函数 clusterEntriesByGroup 里（有单测），这里只接线。
   */
  const groupClusters = useMemo(() => (
    !listSort && !activeGroup ? clusterEntriesByGroup(visibleEntries) : null
  ), [visibleEntries, listSort, activeGroup]);
  /** 组折叠态（默认全展开；对齐 xns 面板 collapsedNamespaces：会话性状态，不进 URL/持久化）。 */
  const [collapsedGroups, setCollapsedGroups] = useState<string[]>([]);
  const toggleGroupCollapse = useCallback((group: string) => {
    setCollapsedGroups((prev) => (
      prev.includes(group) ? prev.filter((item) => item !== group) : prev.concat(group)
    ));
  }, []);
  // 组折叠是「当前命名空间里这组太长」的操作记忆——切命名空间后同名组（DEFAULT_GROUP
  // 各环境都有）沿用上一 ns 的折叠态是残留（终审 P2-2）：换 ns 一律回全展开。
  useEffect(() => {
    setCollapsedGroups([]);
  }, [activeNamespaceId]);
  /*
   * 主列表 reveal 分批（2026-11-20 W16，对齐 xns 面板 XNS_REVEAL_STEP=30 范式）：
   * 生产 uat 406 条 / prd 443 条全量铺开，首屏 DOM 与滚动都是浪费——初始 50 行 +
   * 「显示更多」按钮（每批 +50）。reveal 是**屏幕分页不是数据筛选**：导出 CSV 与
   * 抽屉上/下一条继续吃未截断的 visibleEntries（xnsExportRows 诚实导出先例）。
   * 视图定义参数（命名空间/分组/关键字/左栏分组筛选/排序）任一变化 = 换了一屏数据，
   * reveal 回初始值（对齐 xns「换关键字重置」防残留语义）；折叠/展开不重置——
   * 那是渲染态不是数据态，展开后不足额度的行自然回来。
   */
  const LIST_REVEAL_STEP = 50;
  const [listReveal, setListReveal] = useState(LIST_REVEAL_STEP);
  useEffect(() => {
    setListReveal(LIST_REVEAL_STEP);
  }, [activeNamespaceId, activeGroup, debouncedKeyword, groupFilter, listSort]);
  /*
   * 渲染行集 = visibleEntries 经 reveal 截断 + 组折叠过滤（纯函数，有单测）：
   * 额度只数数据行（组头不占额）、折叠组零额度、额度耗尽后整组不出（防孤头）。
   * headOfRow 取代此前从 groupClusters 直接派生的组首行索引——折叠组首行作为
   * 组头携带者也在 rows 里，渲染循环既有三分支原样复用。
   */
  const revealPlan = useMemo(
    () => revealListRows(visibleEntries, groupClusters, listReveal, collapsedGroups),
    [visibleEntries, groupClusters, listReveal, collapsedGroups],
  );
  /*
   * 无限滚动哨兵（2026-11-20 W21，用户令）：「显示更多」按钮保留（键盘/触摸与
   * 无 IntersectionObserver 环境的唯一出口），列表尾再挂哨兵自动放行下一批。
   * 滚动容器是 .config-center-list（overflow-y:auto，列头 sticky 的同一容器），
   * 哨兵用隐式根（viewport，嵌套滚动容器的裁剪自动生效）+ rootMargin 600px
   * 提前量——距底约一屏就开始补批，用户不必等刹停。防抖=上膛位：一次命中只
   * 放行一批，新批落地（行数/余量变化重跑本 effect）才重新上膛——滚动中
   * intersection 抖动、同帧多次回调都合并成一次 +50。每批重建 observer 还有个
   * 必要性：IO 对「稳定居间」不重复派发回调，补批后哨兵若仍在提前量内不重建
   * 就假死。到底（hiddenCount=0）哨兵随条件渲染卸载，清理函数 disconnect，
   * 零常驻监听。
   */
  const listSentinelRef = useRef<HTMLDivElement | null>(null);
  const listSentinelArmedRef = useRef(true);
  useEffect(() => {
    listSentinelArmedRef.current = true;
    const sentinel = listSentinelRef.current;
    if (!sentinel || revealPlan.hiddenCount <= 0 || typeof IntersectionObserver === 'undefined') {
      return;
    }
    const observer = new IntersectionObserver((entries) => {
      if (entries.some((entry) => entry.isIntersecting) && listSentinelArmedRef.current) {
        listSentinelArmedRef.current = false;
        setListReveal((current) => current + LIST_REVEAL_STEP);
      }
    }, { rootMargin: '600px 0px' });
    observer.observe(sentinel);
    return () => observer.disconnect();
  }, [revealPlan.hiddenCount, revealPlan.rows.length]);
  /*
   * 2026-11-19：列表导出 CSV。口径=**当下所见**：普通模式导 visibleEntries
   * （当前排序 + 分组筛选后的行集），xns 模式导 xnsExportRows（分组索引形态）。
   * 2026-11-20 W16：reveal 截断与组折叠**不进导出**（xnsExportRows 诚实导出先例）——
   * 那两样是屏幕分页/屏幕折叠，导出跟着截断会让人以为该命名空间就 50 条。
   * 空列表不禁用按钮：导出只有表头行并 toast「已导出 0 条」——筛没命中这件事
   * 让文件与 toast 自己说，比灰按钮让人猜更诚实。
   * 下载复用 tableExport.downloadText（bom: true——Excel 靠 BOM 认 UTF-8，
   * 没有它中文表头全乱码）；文件名带命名空间与日期，对齐资源中心
   * resource-locator-<date>.csv 先例。权限：本页只有查看态（infra:config:view），
   * 列表能看就能导，无单独门。
   */
  const exportListCsv = useCallback(() => {
    const stamp = new Date().toISOString().slice(0, 10);
    if (xnsMode) {
      downloadText(`config-center-xns-${stamp}.csv`, xnsGroupsToCsv(xnsExportRows), 'text/csv', { bom: true });
      notify(`已导出 ${xnsExportRows.length} 条`);
      return;
    }
    downloadText(
      `config-center-${activeNamespaceId ?? 'list'}-${stamp}.csv`,
      entriesToCsv(visibleEntries),
      'text/csv',
      { bom: true },
    );
    notify(`已导出 ${visibleEntries.length} 条`);
  }, [xnsMode, xnsExportRows, activeNamespaceId, visibleEntries]);

  /*
   * ⌘K 面板页面动作化（2026-11-22 波14 W-A6·任务5，照 PageQuickPalette 的 QuickAction
   * 动作项范式——label+拼音 hint+run）：本页面板此前只有分组/最近配置，页面级动作
   * （新建/导入/导出/切检索模式/切 xns）键盘用户要逐个找按钮。挂入动作五件，函数名
   * 全部读码确认（openCreateConfig:463 / setImportOpen / exportListCsv /
   * setSearchMode+setXnsMode 互斥对）；写路径两件与页头按钮同判据同门（canWriteConfig
   * 无权限不渲染、public/生产红线不给——palette 无置灰概念，缺席即置灰，红线不容
   * 两种入口强度）。切模式动作与页头 Select/左栏开关同语义：内容↔坐标与 xns 互斥
   * 的接线原样复刻（2196/2396 两处 onChange 逻辑）。
   */
  const paletteActions = useMemo<Array<{ id: string; label: string; hint: string; run: () => void }>>(() => {
    const closePalette = () => {
      setPaletteOpen(false);
      setPaletteExpanded(false);
      setPaletteQuery('');
    };
    return [
      ...(canWriteConfig && !activeNamespaceIsPublic && !activeNamespaceIsProduction ? [
        { id: 'cc/create-config', label: '新建配置', hint: 'xj pz', run: () => { closePalette(); openCreateConfig(); } },
        { id: 'cc/import', label: '批量导入配置文件', hint: 'pl dr', run: () => { closePalette(); setImportOpen(true); } },
      ] : []),
      { id: 'cc/export-csv', label: '导出当前列表 CSV', hint: 'dc csv', run: () => { closePalette(); exportListCsv(); } },
      {
        id: 'cc/toggle-content-search',
        label: searchMode === 'content' ? '切回按坐标检索（Data ID）' : '切换为按内容检索配置',
        hint: 'nr',
        run: () => {
          closePalette();
          if (searchMode !== 'content') {
            setSearchMode('content');
            setXnsMode(false);
          } else {
            setSearchMode('coord');
          }
        },
      },
      {
        id: 'cc/toggle-xns',
        label: xnsMode ? '关闭全命名空间检索' : '开启全命名空间检索',
        hint: 'xns',
        run: () => {
          closePalette();
          if (!xnsMode) {
            setXnsMode(true);
            setSearchMode('coord');
          } else {
            setXnsMode(false);
          }
        },
      },
    ];
  }, [canWriteConfig, activeNamespaceIsPublic, activeNamespaceIsProduction, searchMode, xnsMode, openCreateConfig, exportListCsv]);
  /** 动作段匹配（paletteScore 与分组行同一打分函数）：空查询全量，有词按分过滤。 */
  const paletteActionMatches = useMemo(() => {
    const needle = paletteQuery.trim().toLowerCase();
    if (!needle) {
      return paletteActions;
    }
    return paletteActions
      .map((action) => ({ action, score: paletteScore([action.label, action.hint], needle) }))
      .filter((item) => item.score >= 0)
      .sort((left, right) => right.score - left.score || left.action.label.localeCompare(right.action.label))
      .map((item) => item.action);
  }, [paletteActions, paletteQuery]);
  /** 结果区总行数（展开阈值判据）：含动作段（空查询才渲染标签，行恒计入）。 */
  const paletteRowCount = (paletteQuery.trim() ? 0 : paletteRecent.length) + paletteActionMatches.length + paletteMatchRows.length;
  /** 列头点击：无序→升→降→回默认序（循环逻辑在纯函数 nextListSort，有单测）。 */
  const toggleListSort = useCallback((field: ConfigCenterSortField) => {
    setListSort((current) => nextListSort(current, field));
  }, []);
  /** 方向箭头：当前排序列实心方向，其余列淡显 ⇅（无 CSS 预算时的可点性暗示）。 */
  const sortArrow = (field: ConfigCenterSortField) => (
    <span aria-hidden="true" style={{ opacity: listSort?.field === field ? 1 : 0.45 }}>
      {listSort?.field === field ? (listSort.order === 'asc' ? '↑' : '↓') : '↕'}
    </span>
  );
  /*
   * K12：三轨宽度 → CSS 变量挂主列表滚动容器（列头/行/组头/对比钮全在其内，
   * 行四轨与 wrap 尾轨的 flex-basis 都从这里取值）。inline 优先级高于轨道声明里
   * var() 的回退默认，拖拽值才能盖过默认（mcp auditColStyle 同款）；挂主列表而
   * 不挂更外层，是让 xns/⌘K 面板的行保持 CSS 回退默认，不吃主列表的拖拽值。
   */
  const ccColStyle = {
    /* 下发渲染宽度（偏好按容器预算 fit 后的值），偏好本身仍在 ccColWidths 里持久化。 */
    '--cc-col-w-2': `${ccRenderedWidths[0]}px`,
    '--cc-col-w-3': `${ccRenderedWidths[1]}px`,
    '--cc-col-w-5': `${ccRenderedWidths[2]}px`,
    '--cc-col-w-4': `${ccRenderedWidths[3]}px`,
  } as React.CSSProperties;
  /** 列头右缘调宽柄（真 span 不是伪元素——键盘/读屏要它能聚焦、能播报 aria 值域）。 */
  const ccColHandle = (index: number, label: string) => (
    <span
      className="cc-col-handle"
      role="separator"
      aria-orientation="vertical"
      aria-label={`拖拽调整${label}列宽，双击恢复默认`}
      title={`拖拽调整宽度；双击恢复 ${CC_COL_DEFAULT_WIDTHS[index]}px`}
      // ARIA window-splitter：可调值的 separator 必须可聚焦 + 播报值域（cc-rail-handle 同款）。
      tabIndex={0}
      aria-valuemin={CC_COL_MIN_WIDTH}
      aria-valuemax={CC_COL_MAX_WIDTH}
      aria-valuenow={ccColWidths[index]}
      onMouseDown={(event) => startCcColResize(event, index)}
      onDoubleClick={() => setCcColWidth(index, CC_COL_DEFAULT_WIDTHS[index])}
      onKeyDown={(event) => onCcColHandleKeyDown(event, index)}
    />
  );

    /*
   * 2026-11-19：抽屉内上一条/下一条。位置按「当前列表顺序」计算，
   * 只在本页 entries 内移动（不跨页、不跨命名空间），与列表所见一致。
   */
  const adjacentHint = useMemo(() => {
    if (!pendingEntry) {
      return null;
    }
    // 按「当前列表顺序」计算：排序打开后 entries 的原始序与所见序不同，
    // 上一条/下一条必须跟着所见序走，否则会跳行。
    const index = sortedEntries.findIndex((entry) => (
      entry.dataId === pendingEntry.dataId && entry.group === pendingEntry.group
    ));
    if (index < 0) {
      return null;
    }
    return {
      hasPrev: index > 0,
      hasNext: index < sortedEntries.length - 1,
      position: `${index + 1}/${sortedEntries.length}`,
    };
  }, [sortedEntries, pendingEntry]);

const openConfig = useCallback((entry: ConfigEntry, namespaceId?: string) => {
    /*
     * 2026-11-20 C1：可选 namespaceId——内容检索命中可能落在非当前命名空间，
     * 打开坐标以命中行为准（不切浏览位置：抽屉是弹层动作，activeNamespaceId 不动）。
     * 缺省回落 activeNamespaceId（列表行点击、上/下一条等既有调用零变化）。
     * 跨 ns 命中不在当前列表里 → adjacentHint findIndex 落空 → 抽屉不渲染上/下一条导航
     * （诚实降级：位置提示只在「真的在列表里」时才有意义）。
     */
    const targetNamespaceId = namespaceId ?? activeNamespaceId;
    if (!targetNamespaceId) {
      return;
    }
    // 记住「当前正在看哪一条」：失败后重试必须能重发同一个请求，
    // 而失败时 content 是 null——只靠 content 会让重试按钮变成死键。
    setPendingEntry(entry);
    // 普通打开链清空面板直达请求（行点击/上下条/重试不激活引用面板——
    // 右键入口在 openConfig 之后再置位，后写覆盖先写）。
    setDrawerPanelRequest(null);
    /*
     * 2026-11-21 波9 W-F2b：⌘K 面板最近查看记账（dataId 级）——打开内容抽屉这个
     * 动作本身就是「最近查看」，打开即记（ResourceLocatorPage 行点击不记账、
     * 面板里永远空着的教训）。同键扩展（infra.config.paletteRecent.v1 载荷加可选
     * dataId 字段），坐标三元组去重、上限 8 条同既有；记账不等 fetch 结果——
     * 「点开过」与「加载成功」是两件事，失败重试的第二次点击也不会翻倍。
     */
    setPaletteRecent((prev) => {
      const next = [
        { namespaceId: targetNamespaceId, group: entry.group, dataId: entry.dataId },
        ...prev.filter((item) => !(item.namespaceId === targetNamespaceId
          && item.group === entry.group && item.dataId === entry.dataId)),
      ].slice(0, 8);
      try {
        window.localStorage.setItem('infra.config.paletteRecent.v1', JSON.stringify(next));
      } catch { /* 隐私模式:记忆是增强,不因它报错 */ }
      return next;
    });
    setDrawerOpen(true);
    setContentLoading(true);
    setContentFailed(false);
    setContent(null);
    setContentEtag(null);
    getConfigContent({ namespaceId: targetNamespaceId, group: entry.group, dataId: entry.dataId })
      // 2026-11-21 K2F：getConfigContent 改返回 {content, etag}（写路径需要 ETag 乐观锁）。
      // 读路径查看器只要原文——解包 result.content，行为零变化。
      // 2026-11-22 一键回滚：etag 一并留存（expectedMd5 乐观锁基准）。
      .then((result) => {
        setContent(result.content);
        setContentEtag(result.etag ?? null);
      })
      .catch(() => {
        setContent(null);
        setContentEtag(null);
        setContentFailed(true);
      })
      .finally(() => setContentLoading(false));
  }, [activeNamespaceId]);

  /*
   * 点击内容命中（2026-11-20 C1）：合成最小 ConfigEntry 走**同一条 openConfig 链**
   * （openGroupDiffDetail 同款合成范式），坐标 ns 以命中行为准（openConfig 可选参）。
   * 声明在 openConfig 之后——useCallback 依赖数组渲染期立即求值，先用后声明触发 TDZ。
   */
  const openContentMatch = useCallback((match: ConfigContentMatch) => {
    openConfig(
      { dataId: match.dataId, group: match.group, format: '', publicGroup: false, sizeBytes: null },
      match.namespaceId,
    );
  }, [openConfig]);

  /*
   * 2026-11-22 一键回滚（POST /rollback 同波）：查看抽屉「回滚到此版」直调单端点，
   * 替代旧「拉 history-content → seedDraft 编辑器 → publish」三跳——历史原文服务端内部
   * 直达数据面，不经手浏览器；expectedMd5 = 查看路径留存的当前内容 ETag（乐观锁：
   * 被他人变更回 409 刷新后重试，绝不覆盖别人的发布）。成功后刷新当前内容+ETag、
   * 历史面板（抽屉重开即重拉）与列表 md5 链；失败分类走既有 notify 横幅（删除链同语言）。
   * 声明在 openConfig/loadEntries 之后——useCallback 依赖渲染期立即求值，先用后声明 TDZ。
   */
  const rollbackToHistory = useCallback(async (history: ConfigHistoryEntry) => {
    if (!content || !pendingEntry) {
      return;
    }
    const currentMd5 = contentEtag ?? pendingEntry.md5 ?? null;
    if (!currentMd5) {
      // 契约 expectedMd5 必填：网关与列表都没给当前 md5 时如实降级，不盲发覆盖写
      notify('当前网关未返回内容 md5，无法安全回滚——刷新重开此配置后重试', { tone: 'warning' });
      return;
    }
    try {
      const receipt = await rollbackConfig({
        namespaceId: content.namespaceId,
        group: content.group,
        dataId: content.dataId,
        nid: history.nid,
        expectedMd5: currentMd5,
      });
      notify(`已回滚到 nid ${history.nid} 版${receipt.md5 ? `（回滚后内容 md5 ${shortMd5(receipt.md5)}）` : ''}`);
      // 刷新当前内容+ETag（下一轮回滚的乐观锁基准）；列表 md5 链只在回滚坐标=当前浏览 ns 时重拉
      openConfig(pendingEntry, content.namespaceId);
      if (content.namespaceId === activeNamespaceId) {
        loadEntries(activeNamespaceId, activeGroup, keyword);
      }
    } catch (error) {
      if (isRollbackConflict(error)) {
        notify('内容已被他人变更，请刷新后重试（回滚未执行）', { tone: 'warning' });
        openConfig(pendingEntry, content.namespaceId);
      } else if (isProductionRollbackForbidden(error)) {
        notify('生产命名空间默认禁止回滚，如需回滚请联系管理员开启 allow-publish-production 开关（开关状态前端不可见，以实际为准）', { tone: 'warning' });
      } else if (isPublicWriteForbidden(error)) {
        notify('public 命名空间严格禁止写入（服务端无条件拒绝，无任何开关可放行）', { tone: 'warning' });
      } else if (isHistoryNotAvailable(error)) {
        notify('该宿主数据面不支持历史查询，无法回滚（历史面板同语义）', { tone: 'warning' });
      } else {
        notify('回滚未完成（数据面拒绝或网络异常），请重试', { tone: 'warning' });
      }
    }
  }, [content, pendingEntry, contentEtag, activeNamespaceId, activeGroup, keyword, openConfig, loadEntries]);

  /* 2026-11-19：抽屉内上一条/下一条——按当前列表顺序（含排序）移动，不跨页、不跨命名空间。 */
  const navigateAdjacent = useCallback((step: number) => {
    if (!pendingEntry) {
      return;
    }
    const index = sortedEntries.findIndex((entry) => (
      entry.dataId === pendingEntry.dataId && entry.group === pendingEntry.group
    ));
    const target = index >= 0 ? sortedEntries[index + step] : undefined;
    if (target) {
      openConfig(target);
    }
  }, [sortedEntries, pendingEntry, openConfig]);

  const refreshAll = () => {
    // 2026-11-24 实报修复：条数与分组索引都有服务端 60s 缓存，刷新按钮此前
    // 没有任何穿透手段——按了等于没按。这里让计数与索引都走 refresh=true，
    // 同时重置补齐链的「已发起」记录，让缺失项按新数据重新取。
    requestedCountsRef.current = new Set();
    setNamespaceCounts({});
    loadNamespaces();
    if (activeNamespaceId) {
      loadEntries(activeNamespaceId, activeGroup, keyword);
    }
    listConfigNamespaceCounts({ refresh: true })
      .then((batch) => {
        const fresh: Record<string, number> = {};
        Object.keys(batch).forEach((id) => {
          const value = batch[id];
          if (typeof value === 'number' && value >= 0) {
            fresh[id] = value;
          }
        });
        setNamespaceCounts(fresh);
      })
      .catch(() => {
        // 计数是增强信息：刷新失败就保持「未知」，不打扰主列表。
      });
    if (xnsMode) {
      groupsForceOnceRef.current = true;
      setXnsReloadToken((token) => token + 1);
    }
  };

  return (
    <div className="infrastructure-config-center-page page-panel">
      {/* 页头与连接页同一个组件：此前这里手写 header，没有「收起概览」开关——
          宿主实况同样是「上半部分篇幅过大，却无法收起」（606px 的 iframe 里
          页头 + 横幅 + 读数带占掉一半以上视口）。复用组件而不是再抄一份按钮，
          收起状态写自己的偏好键（infra.config.overviewCollapsed.v1）。 */}
      <ConnectionPageMasthead
        title="服务配置"
        subtitle="按命名空间浏览 Nacos 配置原文，不解析不过滤"
        policyTooltip="配置原文视图：只读、不解析、不过滤；生产命名空间的账号/密钥类值按凭据纪律打码"
        policyLabel="配置原文 · 只读"
        policyAriaLabel="服务配置中心口径说明"
        chromeCollapsed={overviewCollapsed}
        onToggleChrome={toggleOverview}
      />

      {/* 会话失效横幅（三页同款，2026-11-15 补齐）：登录过期时明确告诉用户
          「回门户重新进入」，而不是让它和普通网络失败混在一起反复重试。 */}
      <div className="infra-notice-strip">
        <SessionExpiredNotice />
      </div>

      {/* ══ 2026-11-22 from 往返环消费端：跨模块跳入的返回条（资源页 infra-resource-from-banner
          同款范式）。仅当 URL from 参数存在时渲染（挂载懒读一次）；标题走 labelOfFrom
          单源映射（「来自连接中心」「来自资源中心」等已注册标题，未注册 path 回
          「来自${label}」拼装）；可关闭（仅组件态，与连接/资源页 fromBannerDismissed
          同款纪律）。cc-* 深链参数与 from 同 URL 共存——from 不进认领键集，页内回写
          不抹它，深链进入即显示、点「返回来源页」navigate 回 from.path。 */}
      {navFrom && !fromBannerDismissed ? (
        <Alert
          className="infra-slim-alert"
          type="info"
          showIcon
          closable
          onClose={() => setFromBannerDismissed(true)}
          message={<span title={`← 返回 ${labelOfFrom(navFrom)}`}>{`← 返回 ${labelOfFrom(navFrom)}`}</span>}
          action={(
            <Button size="small" onClick={() => navigateConsoleRoute(navFrom.path)}>
              返回来源页
            </Button>
          )}
        />
      ) : null}

      <div className="infra-readout-band config-center-readout">
        {/* 收起时只藏数字格，**保留右侧筛选/刷新**——把搜索框一起藏掉等于让人没法检索。 */}
        {overviewCollapsed ? null : (
          <>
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
          </>
        )}
        <div className="config-center-readout-actions">
          {/*
            2026-11-21 波9 W-F2b：读数带 ns 切换器。分组栏（rail）收起后，切环境
            此前必须先展开分组栏找 ns 按钮——读数带只有分组下拉没有 ns 下拉。
            选中态从 activeNamespaceId 派生（单一事实源，不另立状态），切换走
            switchNamespace——与左栏 ns 按钮**同一函数**：同名组保留 / 清 groupFilter
            的裁决只有一份，两个入口永不漂移。范式对齐分组 Select：showSearch
            子串检索 + min() 窄屏收缩避让 + 选项 = namespaces 全量（title 挂显示名）。
          */}
          <Select
            showSearch
            aria-label="按命名空间切换"
            value={activeNamespaceId ?? undefined}
            onChange={(value) => switchNamespace(value)}
            filterOption={(input, option) =>
              String(option?.value ?? '').toLowerCase().includes(input.trim().toLowerCase())}
            popupMatchSelectWidth={false}
            /*
             * 2026-11-24 用户实报「弹出位置不跟原始框位置」：原实现把弹层钉在
             * trigger.parentElement，但父容器不是定位元素——offsetParent 落到页面根，
             * 弹层跑到页头左上角盖住读数带（实测弹层 x=22 vs 触发器 x=440）。
             * 改回 antd 默认（document.body + 视口坐标）：弹层恒贴触发器下方。
             */
            style={{ width: 'min(200px, 34vw)' }}
            options={namespaces.map((item) => ({
              value: item.namespaceId,
              label: item.namespaceId,
              title: item.namespaceName || item.namespaceId,
            }))}
          />
          {/*
            2026-11-19：显眼的「分组」下拉（用户实报"配置中心都没有按照 group 检索的"）。
            此前 group 检索已有四层（左栏子串过滤 / xns 跨 ns 索引 / ⌘K / 主搜分组命中 chips），
            但全是"要先知道在哪"的入口——形态上没有一个显眼的下拉选择。
            · 选项来自 namespaceGroups（全量加载时的分组聚合快照，含条数后缀），
              而不是 groups（entries 聚合）——后者在选中分组后被下推过滤塌缩成一项。
            · 选中态**从 activeGroup 派生**（不是新状态源），与左栏点分组、⌘K 跳转
              完全同一条 setActiveGroup 链路——URL 深链 cc-group、持久化记忆白拿。
            · 左栏收起后这里成为唯一的分组直达入口，两者不会打架（单一事实源）。
          */}
          {/* A1：外层 Tooltip 给被截断的选中值完整名（R55 范式；空 title 不弹） */}
          <Tooltip title={selectedGroupFullLabel}>
            <Select
              showSearch
              aria-label="按分组筛选配置"
              value={activeGroup ?? GROUP_ALL_VALUE}
              onChange={(value) => setActiveGroup(value === GROUP_ALL_VALUE ? null : value)}
              // 大小写不敏感子串匹配（对齐左栏 groupFilter 语义）；「全部分组」恒可见——
              // 过滤中也要留清空出口，否则"选了组想换"又得先清搜索词。
              filterOption={(input, option) =>
                option?.value === GROUP_ALL_VALUE
                || String(option?.value ?? '').toLowerCase().includes(input.trim().toLowerCase())}
              // 长分组名（onshore-user-service 这类）在下拉里要能看全，弹层不吃选择框宽度；
              // 宽度 min()：读数带 actions 无换行预算（样式文件不在本次范围），窄 iframe 里
              // 与 300px 主搜框并排时收缩避让，桌面仍是稳定 200px
              popupMatchSelectWidth={false}
              // 2026-11-24：同命名空间选择器——去掉 trigger.parentElement 钉父级，
              // 否则弹层相对错误的 offsetParent 定位（用户实报「弹层不跟框」）。
              style={{ width: 'min(200px, 34vw)' }}
              options={[
                { value: GROUP_ALL_VALUE, label: `全部分组（${groupSelectSource.length}）` },
                ...groupSelectSource.map(([group, count]) => ({
                  value: group,
                  label: `${group} (${count})`,
                })),
              ]}
            />
          </Tooltip>
          {/*
            2026-11-20 C1：主检索模式切换「按坐标 / 按内容」。坐标模式 = 既有 dataId
            检索（下方 Input 原样）；内容模式 = 换接 contentKeyword → searchContent。
            与 xns 互斥（两者都「替代主列表」，同屏只许一个结果视图）。
            宽度 min()：与分组下拉同款窄屏收缩避让。
          */}
          <Select<'coord' | 'content'>
            aria-label="主检索模式（按坐标或按内容）"
            value={searchMode}
            onChange={(value) => {
              setSearchMode(value);
              if (value === 'content') {
                setXnsMode(false);
              }
            }}
            style={{ width: 'min(104px, 22vw)' }}
            options={[
              { value: 'coord', label: '按坐标' },
              { value: 'content', label: '按内容' },
            ]}
          />
          {searchMode === 'content' ? (
            <>
            <Input
              allowClear
              prefix={<SearchOutlined />}
              aria-label="按内容检索配置（当前命名空间，逐份扫描）"
              placeholder="输入关键词，检索配置内容原文"
              value={contentKeyword}
              onChange={(event) => setContentKeyword(event.target.value)}
              /* 防抖 300ms（与坐标模式同节奏）——逐份扫描是重请求，不许逐键发起。
                 宽度弹性（波9 W-F2b）：actions 容器已有 flex-wrap（W-F1），220 保底 /
                 420 封顶——窄视口自动收缩换行，不再挤死并排的复制/刷新钮 */
              style={{ flex: '1 1 220px', minWidth: 220, maxWidth: 420 }}
            />
            {/*
              内容检索分组下拉（2026-11-22 波14 W-A6·任务3）：REST 已收 group（精确
              匹配），逐份扫描限定单组是主用例。选项复用分组下拉同源 groupSelectSource
              （本 ns 全量快照优先、回落 entries 聚合——两处下拉同一份事实源）；不写
              cc-group（那是坐标检索的深链语义，内容检索仍是会话性动作，与
              contentKeyword 同裁决）。判例三件套同克隆目标 ns Select。
            */}
            <Select
              showSearch
              optionFilterProp="label"
              popupMatchSelectWidth={false}
              style={{ width: 'min(176px, 32vw)' }}
              aria-label="按分组缩小内容检索范围"
              placeholder="全部分组"
              value={contentSearchGroup ?? undefined}
              onChange={(value: string | undefined) => setContentSearchGroup(value ?? null)}
              allowClear
              options={groupSelectSource.map(([group, count]) => ({
                value: group,
                label: `${group} (${count})`,
                title: group,
              }))}
            />
            </>
          ) : (
          <Input
            allowClear
            prefix={<SearchOutlined />}
            aria-label="搜索 Data ID（跨页检索，不含配置内容）"
            /*
             * 2026-11-19：文案改准。实测这个框是**服务端跨页检索**（不是"过滤已加载的"），
             * 且只匹配 dataId、**不匹配配置内容**：
             *   「csi-market-time」→ 命中 3 条（dataId 片段）
             *   「businessTimeRules」/「KLINE_TIME」（只存在于内容里）→ 命中 0 条
             * 原文案"按 Data ID 过滤"会让用户以为能在内容里搜，找不到时就以为功能坏了。
             */
            placeholder="搜索 Data ID（跨页检索，不含内容）"
            value={keyword}
            onChange={(event) => setKeyword(event.target.value)}
            /*
             * 2026-11-19 实拍：240px 放不下整句 placeholder，「搜索 Data ID（跨页检索，…」
             * 被截成省略号——提示语本身就是这页最容易用错的能力（不含内容检索），截断等于没说。
             * 2026-11-21 波9 W-F2b：300px 死宽改弹性（220 保底 / 420 封顶）——当初
             * 「不用弹性」是因为 actions 容器无换行、右侧复制/刷新两钮要保底；W-F1 已给
             * 容器补 flex-wrap，弹性后窄视口自动换行收缩（placeholder 退回省略号是
             * Input 常态，宽视口 420 比原 300 更宽），桌面端仍稳定舒展。
             */
            style={{ flex: '1 1 220px', minWidth: 220, maxWidth: 420 }}
          />
          )}
          {/* 2026-11-19：改用共用组件 CopyViewLinkButton——三个中心同一实现，避免各写一份。 */}
          <CopyViewLinkButton />
          {/*
            2026-11-21 写侧闭环·新建配置（权限门 infra:config:write；无权限不渲染）。
            红线置灰：public 命名空间无条件禁建（服务端 PUBLIC_WRITE_FORBIDDEN，无开关）；
            生产命名空间默认禁建（allow-publish-production 宿主侧决策，前端取不到开关
            状态——置灰+tooltip 说明，以实际为准）。
            2026-11-21 R168：行右键「编辑内容」菜单项（本页 ~2630 行）已扩同款生产档，
            两处入口同一判据互指——同一条红线不允许两种入口强度。
          */}
          {canWriteConfig ? (
            <Tooltip title={activeNamespaceIsPublic
              ? 'public 命名空间严格禁止写入——新建配置同样被服务端无条件拒绝'
              : activeNamespaceIsProduction
                ? '生产命名空间默认禁写（allow-publish-production 由宿主运维决策），新建入口默认关闭'
                : '在当前命名空间新建一份配置（Data ID / 分组 / 格式在抽屉内填写）'}>
              <Button disabled={activeNamespaceIsPublic || activeNamespaceIsProduction} onClick={openCreateConfig}>
                新建配置
              </Button>
            </Tooltip>
          ) : null}
          {/*
            2026-11-22 整组导入闭环·批量导入入口。红线置灰与「新建配置」同款判据同款
            档位（public 无条件拒写 / 生产默认禁写——红线不容两种入口强度）；权限门也
            同款（infra:config:write，无权限不渲染）。弹窗内目标 ns 可改选，但 public/
            生产目标同样置灰（组件内 Select，克隆 Modal 同款）。
          */}
          {canWriteConfig ? (
            <Tooltip title={activeNamespaceIsPublic
              ? 'public 命名空间严格禁止写入——批量导入同样被服务端无条件拒绝'
              : activeNamespaceIsProduction
                ? '生产命名空间默认禁写（allow-publish-production 由宿主运维决策），导入入口默认关闭'
                : '批量导入本地配置文件（清单预览 + 逐份受控发布，并发 ≤3）'}>
              <Button disabled={activeNamespaceIsPublic || activeNamespaceIsProduction} onClick={() => setImportOpen(true)}>
                批量导入
              </Button>
            </Tooltip>
          ) : null}
          {/* 2026-11-21 波9 W-F2b：页面级「发布流水」入口（跨配置全库按时间倒序的
              最近发布，与单配置抽屉内嵌的发布审计互补）——次级按钮对齐「导出 CSV」
              档位；抽屉复用 W-F2a 组件（全库参数面/md5 只摘要/分页范式见其头注释）。 */}
          <Button onClick={() => setPublishStreamOpen(true)}>发布流水</Button>
          {/* 2026-11-19：导出当前列表视图为 CSV（所见即所导，xns 模式导 xns 索引形态）；
              图标 + 文案对齐资源中心导出按钮（DownloadOutlined + 导出 CSV）。 */}
          <Button icon={<DownloadOutlined />} onClick={exportListCsv}>导出 CSV</Button>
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

      <div
        className="config-center-body"
        style={{ gridTemplateColumns: railCollapsed ? 'minmax(0, 1fr)' : `${railWidth}px 6px minmax(0, 1fr)` }}
      >
        {railCollapsed ? null : (
        <aside className="config-center-tree" data-roving-selector="button.config-center-tree-item" onKeyDown={handleRovingKeyDown}>
          <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: 8 }}>
            {ctxStatus ? (
              <Typography.Text type="secondary" style={{ fontSize: 12 }} title={ctxStatus}>
                {ctxStatus}
              </Typography.Text>
            ) : <span />}
            <Button type="text" size="small" onClick={() => setRailCollapsed(true)} aria-label="收起分组栏">
              收起 ‹
            </Button>
          </div>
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
          {!namespacesLoading && namespacesDisabled ? (
            <div className="connection-empty-state">
              <Typography.Text strong>服务配置中心未启用</Typography.Text>
              <Typography.Text type="secondary">
                宿主未开启该功能：接口未注册（404）。需在宿主置
                infrastructure.config-center.enabled=true 后重启——该键缺省 false。
                与权限无关，授权与重试都不会生效。
              </Typography.Text>
            </div>
          ) : null}
          {!namespacesLoading && namespacesFailed && !namespacesDenied && !namespacesDisabled ? (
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
          {namespaces.map((namespace) => {
            const known = namespace.configCount >= 0
              ? namespace.configCount
              : namespaceCounts[namespace.namespaceId];
            return (
              <button
                key={namespace.namespaceId}
                type="button"
                className={`config-center-tree-item${namespace.namespaceId === activeNamespaceId ? ' is-active' : ''}`}
                onClick={() => {
                  /*
                   * 切 ns 单一事实源（2026-11-21 波9 W-F2b）：与读数带 ns Select 接
                   * 同一 switchNamespace——同名组保留 / 清 groupFilter 的裁决只有一份。
                   * 此前这里一刀 setActiveGroup(null)：DEFAULT_GROUP 等跨环境同名组
                   * 每次切环境都要重选；现在新 ns 存在同名组（全量快照可判）则保留。
                   */
                  switchNamespace(namespace.namespaceId);
                }}
              >
                <span className="config-center-tree-name" title={namespace.namespaceName || namespace.namespaceId}>{namespace.namespaceName || namespace.namespaceId}</span>
                <span className="config-center-tree-meta">
                  {namespace.environment || '—'}
                  {' · '}
                  {known === undefined ? '条数统计中' : `${known} 条`}
                </span>
              </button>
            );
          })}
          {groups.length ? (
            <div className="config-center-groups">
              <Typography.Text type="secondary" className="config-center-groups-title">分组</Typography.Text>
              {/*
                2026-11-18：跨命名空间检索开关。后端 group 是精确匹配、模糊通配会 504，
                所以只能在客户端聚合；首次开启时才汇总各命名空间（有缓存）。
              */}
              <Button
                type={xnsMode ? 'primary' : 'default'}
                size="small"
                aria-pressed={xnsMode}
                onClick={() => {
                  /* 2026-11-20 C1：与内容检索互斥——两个面板都「替代主列表」，同屏只许一个。 */
                  if (!xnsMode) {
                    setXnsMode(true);
                    setSearchMode('coord');
                  } else {
                    setXnsMode(false);
                  }
                }}
                title="跨全部命名空间按 group / dataId 检索（首次开启会汇总各命名空间配置）"
              >
                全命名空间
              </Button>
              {groups.length > 1 ? (
                <Input
                  allowClear
                  size="small"
                  value={groupFilter}
                  onChange={(event) => setGroupFilter(event.target.value)}
                  placeholder={`按 group 检索（${visibleGroups.length}/${groups.length}）`}
                  aria-label="按 group 检索分组"
                  // 2026-11-18：此前分组筛选框只在 groups.length > 12 时出现，
                  // 12 个以内的命名空间**根本没有按 group 检索的入口**——用户只能一格格翻。
                  // 后端 keyword 是下推给 Nacos 的数据面检索（按 dataId/content），不匹配 group，
                  // 所以分组检索只能在前端做；而本页本来就分页全量拉取，groups 是完整的，前端过滤可靠。
                />
              ) : null}
              {/*
                2026-11-21 R164 收尾移交件：筛选 chips 选中态淡底统一收编
                var(--qh-primary-bg)（tokens.css 桥到 --infra-primary-bg，暗色随主题翻转）。
                此前 6 处内联硬编码 rgba(11,107,95,0.12)——那是亮色调色板下的主色淡底，
                暗色主题下不会翻转，选中 chips 一片刺眼亮绿。token 化后本页左栏前缀族
                chips、xns 命名空间 chips、组内前缀族 chips 三族选中态同源同翻。
              */}
              {railPrefixClusters.length > 1 ? (
                <div style={{ display: 'flex', flexWrap: 'wrap', gap: 4, margin: '2px 0 4px' }}>
                  <button
                    type="button"
                    className="config-center-rail-prefix"
                    aria-pressed={railPrefix === null}
                    onClick={() => setRailPrefix(null)}
                    style={{ fontSize: 12, padding: '1px 8px', borderRadius: 999, border: '1px solid transparent', cursor: 'pointer', fontWeight: railPrefix === null ? 600 : 400, background: railPrefix === null ? 'var(--qh-primary-bg)' : 'transparent' }}
                  >
                    全部 {visibleGroups.length}
                  </button>
                  {railPrefixClusters.slice(0, railPrefixExpanded ? railPrefixClusters.length : 6).map((cluster) => (
                    <button
                      key={cluster.prefix}
                      type="button"
                      className="config-center-rail-prefix"
                      aria-pressed={railPrefix === cluster.prefix}
                      title={`${cluster.prefix}：${cluster.rows.length} 个分组 / ${cluster.totalConfigs} 条配置`}
                      onClick={() => setRailPrefix(railPrefix === cluster.prefix ? null : cluster.prefix)}
                      style={{ fontSize: 12, padding: '1px 8px', borderRadius: 999, border: '1px solid transparent', cursor: 'pointer', fontWeight: railPrefix === cluster.prefix ? 600 : 400, background: railPrefix === cluster.prefix ? 'var(--qh-primary-bg)' : 'transparent' }}
                    >
                      {cluster.prefix} {cluster.rows.length}
                    </button>
                  ))}
                  {!railPrefixExpanded && railPrefixClusters.length > 6 ? (
                    <button
                      type="button"
                      className="config-center-rail-prefix"
                      onClick={() => setRailPrefixExpanded(true)}
                      title={`展开其余 ${railPrefixClusters.length - 6} 个前缀族`}
                      style={{ fontSize: 12, padding: '0 8px', borderRadius: 999, border: '1px solid transparent', cursor: 'pointer', color: 'var(--qh-text-secondary)' }}
                    >
                      …另有 {railPrefixClusters.length - 6} 族
                    </button>
                  ) : null}
                  {railPrefixExpanded && railPrefixClusters.length > 6 ? (
                    <button
                      type="button"
                      className="config-center-rail-prefix"
                      onClick={() => setRailPrefixExpanded(false)}
                      title="收起前缀族，回到前 6 族"
                      style={{ fontSize: 12, padding: '0 8px', borderRadius: 999, border: '1px solid transparent', cursor: 'pointer', color: 'var(--qh-text-secondary)' }}
                    >
                      收起 ‹
                    </button>
                  ) : null}
                </div>
              ) : null}
              <button
                type="button"
                className={`config-center-tree-item${activeGroup === null ? ' is-active' : ''}`}
                onClick={() => setActiveGroup(null)}
              >
                <span className="config-center-tree-name">全部分组</span>
              </button>
              {/*
                A2（2026-11-20）：渲染集 = railGroups 经 railReveal 截断（首批 30，同
                XNS_REVEAL_STEP）——数据判定（右键菜单/选中态/「没有匹配的分组」）仍吃
                全量 railGroups，reveal 只是屏幕分页。手柄 roving 键盘导航随之只见已渲染
                项，与视觉一致。
              */}
              {railGroups.slice(0, railReveal).map(([group, count]) => (
                /*
                 * 2026-11-19：分组项加右键菜单（此前只能"点一下选中"，想复制组名得手动选中
                 * 文字，想把"这个分组的链接"发给同事更是没法做）。反馈用页头一行状态文字，
                 * 不用 antd 静态 message（无 App 上下文时静默不显示）。
                 * 2026-11-20 W16：菜单抽成共享工厂 groupContextMenu——主列表组头行接同一份。
                 */
                <Dropdown
                  key={group}
                  trigger={['contextMenu']}
                  menu={groupContextMenu(group)}
                >
                  <button
                    type="button"
                    className={`config-center-tree-item${activeGroup === group ? ' is-active' : ''}`}
                    onClick={() => setActiveGroup(group)}
                    title={`${group}（右键：复制分组名 / 复制链接）`}
                  >
                    <span className="config-center-tree-name" title={group}>{group}</span>
                    <span className="config-center-tree-meta">{count} 条</span>
                  </button>
                </Dropdown>
              ))}
              {railGroups.length > railReveal ? (
                /* 样式沿用 xns 面板「显示更多」同款按钮（config-center-xns-more，内联成形） */
                <button
                  type="button"
                  className="config-center-xns-more"
                  onClick={() => setRailReveal((current) => current + XNS_REVEAL_STEP)}
                  style={{ display: 'block', width: '100%', padding: '8px 8px', background: 'transparent', border: 0, cursor: 'pointer', textAlign: 'left', opacity: 0.75 }}
                >
                  显示更多分组（还有 {railGroups.length - railReveal} 个）
                </button>
              ) : null}
              {groups.length > 0 && railGroups.length === 0 ? (
                <Typography.Text type="secondary" className="config-center-tree-meta">
                  没有匹配的分组
                </Typography.Text>
              ) : null}
            </div>
          ) : null}
        </aside>
        )}
        {/*
          2026-11-18：拖宽手柄做成 grid 独立一列（6px），而不是 aside 内的 absolute——
          aside 是滚动容器，`right:-3px` 的绝对定位子元素会被裁掉，实测根本点不到（Δ=0px）。
          2026-11-19：补键盘调宽（兵蚁审查遗留）——ARIA window-splitter 规范：
          ←/→ ±8、Shift+←/→ ±24、Home 复位默认（与双击同语义），钳制与鼠标拖拽同界。
        */}
        {railCollapsed ? null : (
          <div
            className="cc-rail-handle"
            role="separator"
            aria-orientation="vertical"
            aria-label="拖拽调整分组栏宽度，双击恢复默认"
            title="拖拽调整宽度；双击恢复 240px"
            tabIndex={0}
            aria-valuemin={160}
            aria-valuemax={520}
            aria-valuenow={railWidth}
            onMouseDown={startRailResize}
            onDoubleClick={() => setRailWidth(RAIL_DEFAULT_WIDTH)}
            onKeyDown={(event) => {
              const step = event.shiftKey ? 24 : 8;
              if (event.key === 'ArrowLeft' || event.key === 'ArrowRight') {
                event.preventDefault();
                const delta = event.key === 'ArrowLeft' ? -step : step;
                setRailWidth(Math.min(520, Math.max(160, railWidth + delta)));
              } else if (event.key === 'Home') {
                event.preventDefault();
                setRailWidth(RAIL_DEFAULT_WIDTH);
              }
            }}
          />
        )}
        {railCollapsed ? (
          <Button type="text" size="small" onClick={() => setRailCollapsed(false)} aria-label="展开分组栏">
            展开分组栏 ›
          </Button>
        ) : null}
        {/*
          跨命名空间结果面板：开启时替代原列表（否则两个列表并排会让人分不清在看哪一份）。
          行内展示「命名空间 · 分组」+ dataId，点击直接打开该配置（命名空间由行决定）。
        */}
        {xnsMode ? (
          <section className="config-center-list" aria-label="跨命名空间检索结果" data-roving-selector="button.config-center-row" onKeyDown={handleRovingKeyDown}>
            <Typography.Text type="secondary">
              {xnsLoading
                ? '正在读取服务端分组索引…'
                : xnsFailed
                  ? '索引读取失败：请关闭后重试（需要 infra:config:view 权限）'
                  : `命中 ${xnsGroups.reduce((sum, g) => sum + g.rows.length, 0)} 个分组${xnsNamespaceFilter.length ? `（已筛选命名空间 ${xnsNamespaceFilter.join(' + ')}）` : ''}，分布在 ${xnsGroups.length} 个命名空间（索引共 ${xnsIndex.length} 个，${Math.round(xnsStaleMs / 1000)}s 前生成；用上方 group 检索框过滤）`}
            </Typography.Text>
            {/* 2026-11-18：命名空间快捷筛选 chips（全部 + 每个命名空间的分组数），点击即只看该命名空间 */}
            {xnsNamespaceStats.length > 1 ? (
              <div style={{ display: 'flex', flexWrap: 'wrap', gap: 4, margin: '6px 0' }}>
                <button
                  type="button"
                  className="config-center-xns-filter"
                  aria-pressed={xnsNamespaceFilter.length === 0}
                  onClick={() => setXnsNamespaceFilter([])}
                  style={{
                    fontSize: 12,
                    padding: '1px 8px',
                    borderRadius: 999,
                    border: '1px solid transparent',
                    cursor: 'pointer',
                    fontWeight: xnsNamespaceFilter.length === 0 ? 600 : 400,
                    background: xnsNamespaceFilter.length === 0 ? 'var(--qh-primary-bg)' : 'transparent',
                  }}
                >
                  全部 {xnsBaseMatches.length}
                </button>
                {xnsNamespaceStats.map((stat) => (
                  <button
                    key={stat.namespaceId}
                    type="button"
                    className="config-center-xns-filter"
                    aria-pressed={xnsNamespaceFilter.includes(stat.namespaceId)}
                    onClick={() => setXnsNamespaceFilter((prev) => (
                      prev.includes(stat.namespaceId)
                        ? prev.filter((id) => id !== stat.namespaceId)
                        : prev.concat(stat.namespaceId)
                    ))}
                    title={`点击${xnsNamespaceFilter.includes(stat.namespaceId) ? '取消' : '加入'}筛选（可多选）`}
                    style={{
                      fontSize: 12,
                      padding: '1px 8px',
                      borderRadius: 999,
                      border: '1px solid transparent',
                      cursor: 'pointer',
                      fontWeight: xnsNamespaceFilter.includes(stat.namespaceId) ? 600 : 400,
                      background: xnsNamespaceFilter.includes(stat.namespaceId) ? 'var(--qh-primary-bg)' : 'transparent',
                    }}
                  >
                    {stat.namespaceId} {stat.count}
                  </button>
                ))}
              </div>
            ) : null}
            {/* 2026-11-18：按命名空间分组 + 可折叠；表头用内联样式（样式预算已贴上限），类名与行区分避免被 roving 选中 */}
            {xnsGroups.map((nsGroup) => {
              const collapsed = collapsedNamespaces.includes(nsGroup.namespaceId);
              /*
               * 2026-11-18：命名空间内再按 group 前缀聚族（onshore-* / kafka_* / dws-* …）。
               * 268 个分组按配置数排开仍是一堵墙：同族名字散在各处，人眼无法按业务族扫读。
               * 前缀规则在纯函数 groupPrefix 里（有单测），这里只负责把簇渲染成 chips。
               */
              const prefixClusters = clusterByPrefix(nsGroup.rows);
              const activePrefix = xnsPrefixFilter[nsGroup.namespaceId] ?? null;
              const rowsOfNamespace = activePrefix
                ? nsGroup.rows.filter((row) => groupPrefix(row.group) === activePrefix)
                : nsGroup.rows;
              return (
                <div key={nsGroup.namespaceId}>
                  <button
                    type="button"
                    className="config-center-xns-head"
                    aria-expanded={!collapsed}
                    onClick={() => toggleNamespace(nsGroup.namespaceId)}
                    title={`${nsGroup.namespaceId}：${nsGroup.rows.length} 个分组 / ${nsGroup.totalConfigs} 条配置，点击${collapsed ? '展开' : '收起'}`}
                    style={{ display: 'flex', alignItems: 'center', gap: 8, width: '100%', marginTop: 8, padding: '8px 8px', background: 'transparent', border: 0, cursor: 'pointer', fontWeight: 600, textAlign: 'left' }}
                  >
                    <span aria-hidden="true">{collapsed ? '▸' : '▾'}</span>
                    {/* 2026-11-22 信息分层：组头 ns 名套环境语义色（生产=琥珀+600，EnvTag
                        production 同源；行内 palette/xns 行同款 nsEnvTone，字重色微分层不控行高） */}
                    <span style={nsEnvTone(nsGroup.namespaceId)}>{nsGroup.namespaceId}</span>
                    <span style={{ fontWeight: 400, opacity: 0.7 }}>
                      {nsGroup.rows.length} 个分组 / {nsGroup.totalConfigs} 条
                    </span>
                  </button>
                  {collapsed || prefixClusters.length < 2 ? null : (
                    <div style={{ display: 'flex', flexWrap: 'wrap', gap: 4, margin: '2px 0 6px' }}>
                      <button
                        type="button"
                        className="config-center-xns-prefix"
                        aria-pressed={activePrefix === null}
                        onClick={() => setXnsPrefixFilter((prev) => {
                          const next = { ...prev };
                          delete next[nsGroup.namespaceId];
                          return next;
                        })}
                        style={{ padding: '1px 8px', borderRadius: 999, border: '1px solid transparent', cursor: 'pointer', fontSize: 12, fontWeight: activePrefix === null ? 600 : 400, background: activePrefix === null ? 'var(--qh-primary-bg)' : 'transparent' }}
                      >
                        全部 {nsGroup.rows.length}
                      </button>
                      {prefixClusters.slice(0, xnsPrefixExpanded ? prefixClusters.length : 8).map((cluster) => (
                        <button
                          key={cluster.prefix}
                          type="button"
                          className="config-center-xns-prefix"
                          aria-pressed={activePrefix === cluster.prefix}
                          onClick={() => setXnsPrefixFilter((prev) => {
                            const next = { ...prev };
                            if (prev[nsGroup.namespaceId] === cluster.prefix) {
                              delete next[nsGroup.namespaceId];
                            } else {
                              next[nsGroup.namespaceId] = cluster.prefix;
                            }
                            return next;
                          })}
                          title={`${cluster.prefix}：${cluster.rows.length} 个分组 / ${cluster.totalConfigs} 条配置`}
                          style={{ padding: '1px 8px', borderRadius: 999, border: '1px solid transparent', cursor: 'pointer', fontSize: 12, fontWeight: activePrefix === cluster.prefix ? 600 : 400, background: activePrefix === cluster.prefix ? 'var(--qh-primary-bg)' : 'transparent' }}
                        >
                          {cluster.prefix} {cluster.rows.length}
                        </button>
                      ))}
                      {!xnsPrefixExpanded && prefixClusters.length > 8 ? (
                        <button
                          type="button"
                          onClick={() => setXnsPrefixExpanded(true)}
                          title={`展开其余 ${prefixClusters.length - 8} 个前缀族`}
                          style={{ padding: '1px 8px', borderRadius: 999, border: 0, cursor: 'pointer', fontSize: 12, background: 'transparent', color: 'var(--qh-text-secondary)' }}
                        >
                          …另有 {prefixClusters.length - 8} 族
                        </button>
                      ) : null}
                      {xnsPrefixExpanded && prefixClusters.length > 8 ? (
                        <button
                          type="button"
                          onClick={() => setXnsPrefixExpanded(false)}
                          title="收起前缀族，回到前 8 族"
                          style={{ padding: '1px 8px', borderRadius: 999, border: 0, cursor: 'pointer', fontSize: 12, background: 'transparent', color: 'var(--qh-text-secondary)' }}
                        >
                          收起 ‹
                        </button>
                      ) : null}
                    </div>
                  )}
                  {collapsed ? null : rowsOfNamespace.slice(0, xnsReveal[nsGroup.namespaceId] ?? XNS_REVEAL_STEP).map((row) => (
                    /*
                     * 2026-11-20 W8：组行对比直达。xns 面板本来就是「同一 group 撒在几个
                     * 命名空间」的视图，看到一行想「这组在隔壁环境长什么样」却要先退出
                     * xns、切 ns、再找右键菜单。行尾补「对比」小钮：把该行 ns 预填为左栏
                     * （setActiveNamespaceId——GroupDiffDrawer 的 leftNamespaceId 吃的就是
                     * 它，右侧相邻环境由 drawer 内 suggestRightNamespace 推断，不在此重复
                     * 推断逻辑），走既有 setGroupDiffGroup/setGroupDiffOpen 链。结构照主列
                     * 表 config-center-row-wrap + row-diff 先例（行按钮嵌套按钮是无效 ARIA，
                     * 必须平铺）。namespaces<2 不渲染（没有可对比的对端，渲染即死钮）。
                     */
                    <div className="config-center-row-wrap" key={`${row.namespaceId}/${row.group}`}>
                      <button
                        type="button"
                        className="config-center-row"
                        onClick={() => {
                          setActiveNamespaceId(row.namespaceId);
                          setActiveGroup(row.group);
                          setKeyword('');
                          // 2026-11-20 W16：必须退出 xns 模式。病根：行点击只改了 ns/group/keyword，
                          // 而主列表 hidden={xnsMode}——三个状态都设了，屏幕却纹丝不动，
                          // 「点了像没反应」。setXnsMode 此前只有 632/678/1347 三处（开关钮/
                          // 深链/URL 重读），行点击链漏了。「对比」钮不动 xns 态（弹层动作
                          // 不改浏览位置，W8 已定语义）——只有「跳去看列表」才退出。
                          setXnsMode(false);
                        }}
                      >
                        <span className="config-center-row-dataid" title={`${row.namespaceId} / ${row.group}`}><SoftBreakText text={row.group} /></span>
                        {/* 命名空间已在组表头显示，行内不再重复——把宽度留给 group 名（"名字看不全"的直接来源）。
                            2026-11-22 信息分层：条数走 tabular-nums（机器读数档，与 palette 行/主列表 md5 chip 同语言）。 */}
                        <span className="config-center-row-group" title={`${row.configCount} 条配置`} style={{ fontVariantNumeric: 'tabular-nums' }}>
                          {row.configCount} 条
                        </span>
                      </button>
                      {namespaces.length > 1 ? (
                        <button
                          type="button"
                          className="config-center-row-diff"
                          title={`整组对比 ${row.group}：${row.namespaceId} 为左栏，右侧按相邻环境预填`}
                          onClick={() => {
                            // 左栏预填 = 该行所在 ns（drawer 的 leftNamespaceId 接 activeNamespaceId）；
                            // 不动 activeGroup/xnsMode——对比是弹层动作，浏览位置不该被它改写。
                            setActiveNamespaceId(row.namespaceId);
                            setGroupDiffGroup(row.group);
                            setGroupDiffOpen(true);
                          }}
                        >
                          对比
                        </button>
                      ) : null}
                    </div>
                  ))}
                  {(() => {
                    const revealed = xnsReveal[nsGroup.namespaceId] ?? XNS_REVEAL_STEP;
                    const rest = nsGroup.rows.length - revealed;
                    if (collapsed || rest <= 0) {
                      return null;
                    }
                    return (
                      <button
                        type="button"
                        className="config-center-xns-more"
                        onClick={() => revealMore(nsGroup.namespaceId, revealed)}
                        style={{ display: 'block', width: '100%', padding: '8px 8px', background: 'transparent', border: 0, cursor: 'pointer', textAlign: 'left', opacity: 0.75 }}
                      >
                        显示更多（还有 {rest} 个）
                      </button>
                    );
                  })()}
                </div>
              );
            })}
          </section>
        ) : null}

        {/*
          2026-11-20 C1：内容检索结果面板——「按内容」模式开启时替代主列表（与 xns
          面板同一裁决）。数据链在页面层（防抖/空词守卫/失败态），呈现三态在组件内。
          与 xns 互斥（模式切换/全命名空间开关两处已接线）。
        */}
        {searchMode === 'content' ? (
          <ContentSearchPanel
            keyword={debouncedContentKeyword.trim()}
            loading={contentSearching}
            failed={contentSearchFailed}
            cancelled={contentSearchCancelled}
            result={contentResult}
            onOpenMatch={openContentMatch}
            onRetry={() => setContentSearchSeq((seq) => seq + 1)}
            onCancel={cancelContentSearch}
          />
        ) : null}

        {/* 2026-11-19：Ctrl/⌘+K 快速跳转（轻量版命令面板）——741 个分组里靠滚动找太慢 */}
        <Modal
          open={paletteOpen}
          onCancel={() => { setPaletteOpen(false); setPaletteExpanded(false); }}
          footer={null}
          title="跳转到分组（Ctrl/⌘+K）"
          /* A3（2026-11-20）：固定 520px 在 <520px 视口横向溢出被裁——min() 随视口收缩 */
          width="min(520px, 100vw)"
          destroyOnHidden
        >
          <Input
            autoFocus
            allowClear
            placeholder="输入分组名或命名空间，回车打开第一个结果"
            value={paletteQuery}
            onChange={(event) => setPaletteQuery(event.target.value)}
            /* 回车执行第一个结果：动作段在渲染序最前（PageQuickPalette 同构）——
               有词时动作也被词筛过，未命中的分组查询回车仍跳分组。 */
            onPressEnter={() => {
              if (paletteActionMatches[0]) {
                paletteActionMatches[0].run();
              } else if (paletteMatches[0]) {
                jumpToGroup(paletteMatches[0]);
              }
            }}
          />
          <div
            style={{ marginTop: 8, maxHeight: paletteExpanded ? PALETTE_LIST_MAX_EXPANDED : PALETTE_LIST_MAX_COLLAPSED, overflowY: 'auto' }}
            data-testid="cc-palette-results"
          >
            {paletteLoading ? <Skeleton active title={false} paragraph={{ rows: 4 }} /> : null}
            {!paletteLoading && paletteMatches.length === 0 && paletteRecent.length === 0 && paletteActionMatches.length === 0 ? (
              /* CMP R4:空态必带下一步 hint(ES 法则 23),不是一句干巴巴的"没有" */
              <Typography.Text type="secondary">没有匹配的分组——换个更短的关键词试试</Typography.Text>
            ) : null}
            {/*
              页面动作段（2026-11-22 波14 W-A6·任务5）：行形状与分组行同构
              （config-center-row 两栏——PageQuickPalette 动作行同款），段标签只在
              空查询时渲染（对照「最近使用」标签同款小字，有词时结果即结果不分段）。
            */}
            {!paletteLoading && paletteActionMatches.length > 0 ? (
              <>
                {!paletteQuery.trim() ? (
                  <Typography.Text type="secondary" style={{ fontSize: 11, display: 'block', padding: '2px 0' }}>
                    页面动作
                  </Typography.Text>
                ) : null}
                {paletteActionMatches.map((action) => (
                  <button
                    key={action.id}
                    type="button"
                    className="config-center-row"
                    data-testid="cc-palette-action"
                    title={action.label}
                    onClick={() => action.run()}
                  >
                    <span className="config-center-row-dataid">{action.label}</span>
                    <span className="config-center-row-group">{action.hint}</span>
                  </button>
                ))}
              </>
            ) : null}
            {!paletteLoading && !paletteQuery.trim() && paletteRecent.length ? (
              <Typography.Text type="secondary" style={{ fontSize: 11, display: 'block', padding: '2px 0' }}>
                最近使用
              </Typography.Text>
            ) : null}
            {!paletteLoading && !paletteQuery.trim() && paletteRecent.map((item) => (
              /*
               * 2026-11-21 波9 W-F2b：最近条目分两族——**配置项**（有 dataId，打开
               * 内容抽屉时记的账）点击直达重开该配置：合成最小 ConfigEntry 走同一条
               * openConfig 链（openContentMatch/openGroupDiffDetail 同款合成范式），
               * 坐标 ns 以条目为准（跨 ns 查看过的配置也能直达，不切浏览位置）；
               * **分组项**（旧载荷 / jumpToGroup 记的账）照旧跳分组。两族同构渲染，
               * 宾语不同动作不同。
               */
              item.dataId ? (
                <button
                  key={`recent/${item.namespaceId}/${item.group}/${item.dataId}`}
                  type="button"
                  className="config-center-row"
                  title={`查看 ${item.dataId}（${item.namespaceId} / ${item.group}）`}
                  onClick={() => {
                    setPaletteOpen(false);
                    // 展开态随选择收回复原（弹窗场景防溢出，见 paletteExpanded 注释）
                    setPaletteExpanded(false);
                    openConfig(
                      { dataId: item.dataId ?? '', group: item.group, format: '', publicGroup: false, sizeBytes: null },
                      item.namespaceId,
                    );
                  }}
                >
                  <span className="config-center-row-dataid" title={item.dataId}><SoftBreakText text={item.dataId} /></span>
                  {/* 2026-11-22 信息分层：ns 段套环境语义色（生产=琥珀+600，EnvTag production
                      同源 var；不加徽标不控行高），group 名保持次级灰——两段从「同一种灰」
                      变成「坐标里谁是环境、谁是分组」一眼可辨。 */}
                  <span className="config-center-row-group" title={`${item.namespaceId} / ${item.group}`}>
                    <span style={nsEnvTone(item.namespaceId)}><SoftBreakText text={item.namespaceId} /></span>
                    {' / '}
                    <SoftBreakText text={item.group} />
                  </span>
                </button>
              ) : (
                <button
                  key={`recent/${item.namespaceId}/${item.group}`}
                  type="button"
                  className="config-center-row"
                  onClick={() => jumpToGroup({ namespaceId: item.namespaceId, group: item.group } as ConfigGroupRef)}
                >
                  <span className="config-center-row-dataid" title={item.group}><SoftBreakText text={item.group} /></span>
                  <span className="config-center-row-group" title={item.namespaceId}>
                    <span style={nsEnvTone(item.namespaceId)}><SoftBreakText text={item.namespaceId} /></span>
                  </span>
                </button>
              )
            ))}
            {!paletteLoading && paletteMatchRows
              /* 空查询且最近使用在场时,主列表让出重复项(最近已置顶,不重出现)。
                 波9 W-F2b:去重只认**分组项**(!item.dataId)——配置项与分组索引行
                 宾语不同,最近看过某组的某文件不该把该组的分组行也吞掉。
                 2026-11-22:去重结果上移为 paletteMatchRows(展开开关的行数也吃它)。 */
              .map((row) => (
              <button
                key={`${row.namespaceId}/${row.group}`}
                type="button"
                className="config-center-row"
                onClick={() => jumpToGroup(row)}
              >
                <span className="config-center-row-dataid" title={row.group}><SoftBreakText text={row.group} /></span>
                {/* 信息分层同上:ns 环境语义色 + 条数 tabular-nums(机器读数档,竖读对齐) */}
                <span className="config-center-row-group" title={row.namespaceId}>
                  <span style={nsEnvTone(row.namespaceId)}><SoftBreakText text={row.namespaceId} /></span>
                  {' · '}
                  <span style={{ fontVariantNumeric: 'tabular-nums' }}>{row.configCount} 条</span>
                </span>
              </button>
            ))}
          </div>
          {/* 展开/收起出口(2026-11-22;2026-11-22 波15 W-B3 移位):出口放滚动区
              (上方 maxHeight+overflowY 容器)**外**、列表之下,常驻视野——放进滚动区得先
              滚到底才看得见(McpAccessPage 资源清单同判例)。padding 两档(4px 6px vs
              4px 0)归一 4px 0。 */}
          {!paletteLoading && paletteRowCount > PALETTE_EXPAND_THRESHOLD ? (
            <button
              type="button"
              data-testid="cc-palette-expand"
              aria-expanded={paletteExpanded}
              onClick={() => setPaletteExpanded((prev) => !prev)}
              title={paletteExpanded ? '收起结果区，回到前几条' : `展开全部 ${paletteRowCount} 条（当前区高度受限于弹窗内滚动）`}
              style={{ display: 'block', width: '100%', marginTop: 8, padding: '4px 0', background: 'transparent', border: 0, cursor: 'pointer', textAlign: 'left', fontSize: 12, color: 'var(--qh-text-secondary)' }}
            >
              {paletteExpanded ? '收起 ‹' : `展开全部 ${paletteRowCount} 条 ›`}
            </button>
          ) : null}
        </Modal>

        {/*
          2026-11-19：右侧主区包一层 config-center-main——「分组命中 chips」与列头必须放在
          滚动容器**外面**（列表一滚表头就消失），也不能直接塞进 body grid（会多出一列）。
          包裹层只在非 xns 模式显示，与原来 section 上的 hidden={xnsMode} 语义一致。
          2026-11-20 C1：内容检索模式同判（结果面板替代主列表）。
        */}
        <div className="config-center-main" hidden={xnsMode || searchMode === 'content'}>
        {/* 主搜框的分组命中（2026-11-19）：用户在顶部搜分组名是本能动作，
            0 条命中 + 无出口 = "检索坏了"。chips 点击=选中该分组并清关键字（见 keywordGroupHits 注释）。 */}
        {!entriesLoading && keywordGroupHits.length ? (
          <div className="config-center-kw-group-hits">
            <span className="config-center-kw-group-label">分组命中 {keywordGroupHits.length}</span>
            {keywordGroupHits.map(([group, count]) => (
              <button
                key={group}
                type="button"
                className="config-center-kw-group-chip"
                title={`选中分组 ${group}（${count} 条配置），并清除 Data ID 关键字`}
                /* 圆角内联同本页既有 chips 先例（CSS 层不写 999px 裸字面量，F4 纪律） */
                style={{ borderRadius: 999 }}
                onClick={() => {
                  setActiveGroup(group);
                  setKeyword('');
                }}
              >
                {group} · {count}
              </button>
            ))}
          </div>
        ) : null}
        <section
          className="config-center-list"
          data-roving-selector="button.config-center-row"
          onKeyDown={handleRovingKeyDown}
          ref={ccListRef}
          /* K12：列宽三轨变量在此下发（列头四轨/行三轨/对比钮尾轨全吃这份值，见 ccColStyle 注释） */
          style={ccColStyle}
        >
          {/*
            列头（2026-11-19 实拍修复）：此前右侧五行信息（文件名/分组/public/格式/—）全裸排、
            无表头，读者只能靠猜「—那一列是什么」。列宽与行网格共用同一套轨道（见 CSS），
            「对比」列对齐行尾常显的环境对比钮。
            兵蚁审查修正：列头必须在滚动容器**内**且 sticky——放外面时 Windows 经典滚动条
            （约 15px）只占行区不占列头，四轨整体比行右偏一个滚动条宽，对齐落空；
            sticky + 不透明底让表头钉顶且天然同宽同偏移（mcp-stage-head 同款判例）。
          */}
          {!entriesLoading && !entriesFailed && entries.length ? (
            /*
              2026-11-19：dataId/group/format 三列可点排序——页面本就分页全量拉取，
              客户端排序即时；点击循环 升→降→默认序（默认序=服务端返回序，分组聚集态），
              排序态写 cc-sort/cc-order 深链（刷新/分享不丢）。
              列头容器不再 aria-hidden：排序列是 button（键盘可达、aria-sort 报方向），
              对齐连接表 R9 模式；「对比」列非数据列，保持纯标签。
              K12 列宽拖拽：轨 2/3/4 格包 cell（relative 锚，CC_COL_CELL_STYLE），
              每格右缘一枚手柄（ccColHandle，mcp-audit-col-handle 同款绝对定位）。
              轨 1（数据文件）是 1fr 弹性轨吸收余量，不设柄；柄只做调宽，不碰排序
              button 的语义与键盘路径（列头格内按钮先读、柄后读，Tab 序不抢先）。
            */
            <div className="config-center-list-head">
              <button
                type="button"
                style={SORT_HEAD_BUTTON_STYLE}
                aria-sort={ariaSortOf(listSort, 'dataId')}
                title="按数据文件排序（升序 → 降序 → 默认序）"
                onClick={() => toggleListSort('dataId')}
              >
                <span>数据文件</span>
                {sortArrow('dataId')}
              </button>
              <span style={CC_COL_CELL_STYLE}>
                <button
                  type="button"
                  style={SORT_HEAD_BUTTON_STYLE}
                  aria-sort={ariaSortOf(listSort, 'group')}
                  title="按分组排序（升序 → 降序 → 默认序）"
                  onClick={() => toggleListSort('group')}
                >
                  <span>分组</span>
                  {sortArrow('group')}
                </button>
                {ccColHandle(0, '分组')}
              </span>
              <span style={CC_COL_CELL_STYLE}>
                <button
                  type="button"
                  style={SORT_HEAD_BUTTON_STYLE}
                  aria-sort={ariaSortOf(listSort, 'format')}
                  title="按格式排序（升序 → 降序 → 默认序）"
                  onClick={() => toggleListSort('format')}
                >
                  <span>格式</span>
                  {sortArrow('format')}
                </button>
                {ccColHandle(1, '格式')}
              </span>
              <span style={CC_COL_CELL_STYLE}>
                {/*
                  2026-11-21 写侧闭环·最近变更列（数据面 list 回 mtime/md5 才有值；
                  null 不显示、恒排最后——「不知道什么时候改的」不冒充新/旧）。
                */}
                <button
                  type="button"
                  style={SORT_HEAD_BUTTON_STYLE}
                  aria-sort={ariaSortOf(listSort, 'lastModified')}
                  title="按最近变更时间排序（升序 → 降序 → 默认序；数据面没给时间的行恒排最后）"
                  onClick={() => toggleListSort('lastModified')}
                >
                  <span>最近变更</span>
                  {sortArrow('lastModified')}
                </button>
                {ccColHandle(2, '最近变更')}
              </span>
              <span style={CC_COL_CELL_STYLE}>
                <span aria-hidden="true">对比</span>
                {ccColHandle(3, '对比')}
              </span>
            </div>
          ) : null}
          {entriesLoading ? <Skeleton active title={false} paragraph={{ rows: 8 }} /> : null}
          {!entriesLoading && entriesDenied ? (
            <div className="connection-empty-state">
              <Typography.Text strong>无服务配置查看权限</Typography.Text>
              <Typography.Text type="secondary">
                服务配置属于接入配置面，需要 infra:config:view 权限。请联系管理员授权。
              </Typography.Text>
            </div>
          ) : null}
          {!entriesLoading && entriesDisabled ? (
            <div className="connection-empty-state">
              <Typography.Text strong>服务配置中心未启用</Typography.Text>
              <Typography.Text type="secondary">
                宿主未开启该功能（接口 404）：需置 infrastructure.config-center.enabled=true 后重启。
              </Typography.Text>
            </div>
          ) : null}
          {!entriesLoading && entriesFailed && !entriesDenied && !entriesDisabled ? (
            <div className="connection-empty-state">
              <Typography.Text strong>配置文件未加载</Typography.Text>
              <Typography.Text type="secondary">
                数据面请求失败{entriesErrorReason ? `（${entriesErrorReason}）` : ''}——这不代表该命名空间没有配置，请重试。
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
            /*
             * 2026-11-19：空状态此前只有一句话，没有任何出口——而这一页有 4 层筛选
             * （命名空间 / 分组 / Data ID 关键字 / 前缀族），手动逐个清很烦。
             * 连接中心的空状态早就有「清除全部筛选」，这里对齐。
             */
            <div className="connection-empty-state">
              <Typography.Text strong>没有匹配的配置文件</Typography.Text>
              <Typography.Text type="secondary">
                当前命名空间/分组下没有 Data ID，或关键字未命中。
              </Typography.Text>
              <Space size={8} wrap>
                <Button
                  icon={<ClearOutlined />}
                  onClick={() => {
                    setKeyword('');
                    setGroupFilter('');
                    setXnsNamespaceFilter([]);
                    setXnsPrefixFilter({});
                  }}
                >
                  清除筛选
                </Button>
                <Button type="text" onClick={() => setPaletteOpen(true)}>
                  按 ⌘K 跳转到其它分组
                </Button>
              </Space>
            </div>
          ) : null}
          {revealPlan.rows
            // 2026-11-19：吃「排序 + 分组筛选」后的视图（visibleEntries，与导出 CSV 同一份
            // 行集；排序是"所见序"，与抽屉上/下一条同源）。
            // 2026-11-20 W16：渲染再叠 reveal 截断 + 组折叠过滤（revealPlan，纯函数有单测）——
            // 屏幕分页不改变数据集：导出 CSV 仍吃未截断的 visibleEntries（诚实导出）。
            // 组聚拢（2026-11-20）不另立行集：组头行插在**组首行前**（headOfRow 索引），
            // 折叠组只渲染组头携带行（组头行不进导出）。
            // 2026-11-18：输入 group 关键字时列表一并收窄——否则只有左侧树在动，
            // 用户以为「检索没生效」（右侧仍是全部 Data ID）。
            .map((entry) => {
              /*
               * 组头行（2026-11-20 组聚拢）：只在默认序且未选组时出现（groupClusters 为 null
               * 即平铺，见其 memo 注释的裁决）。样式对齐 xns 面板组头范式（▸/▾ + 组名 +
               * 次级条数）；右缘「整组对比」钮复用 .config-center-row-diff（84px 尾列对齐），
               * 入口逻辑与左栏分组右键菜单（group-diff 项）同一条 setGroupDiffGroup 链。
               */
              const head = revealPlan.headOfRow.get(entry) ?? null;
              /*
               * 折叠=**整组行不渲染，组头仍在**。判定必须按**行自己的 group**查
               * （isGroupCollapsed(entry.group, …)）——首版挂在组首行才有的 head 上
               * （head ? includes(head.group) : false），非首行 collapsed 恒 false，
               * 折叠 5 条的组只藏了组首行、其余 4 条照常渲染（2026-11-20 Lead CDP 实测）。
               * 判定在纯函数里，行为级单测钉死：折叠组每一条都藏，与是否首行无关。
               */
              const collapsed = isGroupCollapsed(entry.group, collapsedGroups);
              const groupHead = head ? (
                /*
                 * 2026-11-20 W16：组头右键接左栏**同一份**分组菜单（groupContextMenu 共享工厂）——
                 * 复制组名/复制组链接/只看该组/整组对比零新逻辑；组聚拢后组头就在主列表里，
                 * 在这边看到组名不必再回左栏找右键。
                 */
                <Dropdown key={`group-head/${head.group}`} trigger={['contextMenu']} menu={groupContextMenu(head.group)}>
                <div className="config-center-group-head" style={GROUP_HEAD_ROW_STYLE}>
                  <button
                    type="button"
                    className="config-center-group-head-toggle"
                    aria-expanded={!collapsed}
                    onClick={() => toggleGroupCollapse(head.group)}
                    title={`${head.group}：${head.count} 条配置，点击${collapsed ? '展开' : '收起'}该组`}
                    style={GROUP_HEAD_TOGGLE_STYLE}
                  >
                    <span aria-hidden="true">{collapsed ? '▸' : '▾'}</span>
                    {/* 长组名与行内分组列同一断行语言（SoftBreakText 软断行，wbr 契约） */}
                    <span title={head.group}><SoftBreakText text={head.group} /></span>
                    <span style={{ fontWeight: 400, opacity: 0.7 }}>{head.count} 条</span>
                  </button>
                  <button
                    type="button"
                    className="config-center-row-diff"
                    disabled={namespaces.length < 2}
                    onClick={() => {
                      setGroupDiffGroup(head.group);
                      setGroupDiffOpen(true);
                    }}
                    title={namespaces.length < 2
                      ? '命名空间不足 2 个，没有可对比的对端'
                      : `整组对比 ${head.group} 与另一命名空间`}
                  >
                    整组对比…
                  </button>
                  {/*
                    2026-11-21 波9 W-F2b：组×环境矩阵入口（W-F2a 组件接线）——整组
                    对比回答「这组与**某一个**环境差多少」，矩阵回答「这组在**每个**
                    环境各有没有 / md5 一不一致」（行=组内文件，列=全部命名空间）。
                    样式复用 .config-center-row-diff（零新 CSS）；禁用判据对齐整组
                    对比（命名空间不足 2 个无对端可矩阵化）；基准 ns = 打开时的
                    activeNamespaceId（浏览位置即比对锚）。
                  */}
                  <button
                    type="button"
                    className="config-center-row-diff"
                    disabled={namespaces.length < 2}
                    onClick={() => {
                      setEnvMatrixGroup(head.group);
                      setEnvMatrixOpen(true);
                    }}
                    title={namespaces.length < 2
                      ? '命名空间不足 2 个，没有可矩阵化的对端'
                      : `组 × 环境矩阵 ${head.group}（当前命名空间为基准列）`}
                  >
                    环境矩阵…
                  </button>
                </div>
                </Dropdown>
              ) : null;
              // 折叠组的组首行：只渲染组头（条数仍在组头上可读）
              if (head && collapsed) {
                return groupHead;
              }
              // 折叠组的**非首行**：同样不渲染——折叠语义是整组行消失，
              // 组头由该组首行携带（上一分支），这里只剩把行本身藏掉
              if (collapsed) {
                return null;
              }
              return (
                <React.Fragment key={`${entry.group}/${entry.dataId}`}>
                  {groupHead}
                  <div className="config-center-row-wrap">
                    {/*
                      2026-11-20 W16：配置行右键菜单（复用左栏分组右键的 Dropdown contextMenu 范式）。
                      行内按钮只有「打开」——想在群里报一条配置（dataId / 三段坐标 / 深链）或
                      顺藤去连接中心查谁在用它，此前只能手抄。五项都是「带走/追查」类动作，
                      不占行内空间（84px 尾轨已有「与环境对比」）；坐标拼装走 configHitPath
                      （与内容抽屉「复制路径」同一语言）。2026-11-21 板块信息打通：两个跳转项
                      收口到 crossModuleNav 统一出口——「查此 Data ID」此前拼裸
                      /connections?c-q=（不经 CONNECTIONS_PATH 约定、无 from 返回条、无
                      postMessage 双轨），并新增反向动线「在资源中心检索」（资源位置行→
                      配置中心深链的对称刀，q=dataId 子串 + from）。
                    */}
                    <Dropdown
                      trigger={['contextMenu']}
                      menu={{
                        items: [
                          /*
                           * 2026-11-21 K2F 五→八项：「编辑内容」（写路径入口，权限门
                           * infra:config:write——无权限不渲染该项，与 PermissionButton
                           * 「无权限返回 null」同语义）+「用 MCP 查询」（连接中心右键
                           * open-mcp 项同款跳转形态）+「全环境查此 Data ID」（写侧闭环：
                           * 单条多环境总览——逐环境 get 汇总「有无/是否一致/md5」）。
                           * 红线（2026-11-21 用户令）：当前命名空间是 public 时
                           * 「编辑内容」置灰 + tooltip 说明——服务端无条件拒写
                           * （PUBLIC_WRITE_FORBIDDEN），入口先亮后拒只会让人白改一稿。
                           * 2026-11-21 R168：生产档同判——与页头「新建配置」按钮（本页
                           * ~1750 行）同一判据两处互指，红线不该一个入口置灰、另一个
                           * 入口亮着靠抽屉内 precheck+403 兜底。开关真值前端取不到，
                           * 文案走「默认禁止 + 联系管理员开启」诚实口径（writePrecheckNotice
                           * 同口径），置灰只是预判，非终审。
                           */
                          ...(canWriteConfig ? [{
                            key: 'edit-content',
                            label: <span title={activeNamespaceIsPublic
                              ? 'public 命名空间严格禁止写入（服务端无条件拒绝发布，无任何开关可放行）'
                              : activeNamespaceIsProduction
                                ? '生产命名空间默认禁止写入，如需发布请联系管理员开启 allow-publish-production 开关（开关状态前端不可见，以实际为准）'
                                : '编辑配置内容（草稿 → 对比 → 校验门 → 受控发布）'}>编辑内容</span>,
                            disabled: activeNamespaceIsPublic || activeNamespaceIsProduction,
                          }] : []),
                          /*
                           * 2026-11-21 波10 W-F3·受控删除入口（后端 POST /delete，契约 W-J1）。
                           * 红线置灰判据与「编辑内容」同款两处互指（R168 同裁决：同一条红线
                           * 不允许两种入口强度）——差异只在人话里的动作与开关名：删除的独立
                           * 开关是 allow-delete-production（与 allow-publish-production 分立，
                           * 后端两道独立配置）。danger 红档（不可逆动作的既有档位语言）。
                           * 点开先过确认弹窗（坐标+md5 短码+可恢复提示+expectedMd5 防误删），
                           * 不是点了就删。
                           */
                          ...(canWriteConfig ? [{
                            key: 'delete-config',
                            danger: true,
                            label: <span title={activeNamespaceIsPublic
                              ? 'public 命名空间严格禁止写入——删除同样被服务端无条件拒绝，无任何开关可放行'
                              : activeNamespaceIsProduction
                                ? '生产命名空间默认禁止删除，如需删除请联系管理员开启 allow-delete-production 开关（开关状态前端不可见，以实际为准）'
                                : '删除该配置（先过确认弹窗；携带当前 md5 乐观锁，被他人变更会拒绝）'}>删除配置</span>,
                            disabled: activeNamespaceIsPublic || activeNamespaceIsProduction,
                          }] : []),
                          /*
                           * 2026-11-21 波9 W-F2b·蓝本新建（P1）：以当前配置原文为草稿，
                           * 在**目标环境**走既有「新建配置」通道（CREATE 哨兵）。目标在
                           * 子菜单里选（其它 ns 列表，排除当前）；红线两档置灰与页头
                           * 「新建配置」同一判据（红线不容两种入口强度）：public 目标
                           * 无条件拒写、生产目标默认禁（开关真值前端取不到，以实际为准）。
                           * 没有可选目标（命名空间不足 2）时整项不渲染——灰壳子菜单
                           * 只会误导。seed 的重新 fetch 红线见 openBlueprintCreate
                           * 头注释——菜单只发坐标，绝不经手显示层内容。
                           */
                          ...(canWriteConfig && namespaces.length > 1 ? [{
                            key: 'blueprint',
                            label: '以此为蓝本 → 其它环境新建',
                            children: namespaces
                              .filter((item) => item.namespaceId !== activeNamespaceId)
                              .map((item) => ({
                                key: `blueprint:${item.namespaceId}`,
                                label: <span title={isPublicNamespaceShape(item.namespaceId, item.namespaceName)
                                  ? 'public 环境禁止写入（服务端无条件拒绝）'
                                  : (item.environment ?? '').trim().toLowerCase() === 'prod'
                                    ? '生产环境默认禁写（allow-publish-production 宿主决策，以实际为准）'
                                    : `以当前原文为草稿在 ${item.namespaceId} 新建同坐标配置`}>
                                  {item.namespaceId}{item.environment ? `（${item.environment}）` : ''}
                                </span>,
                                disabled: isPublicNamespaceShape(item.namespaceId, item.namespaceName)
                                  || (item.environment ?? '').trim().toLowerCase() === 'prod',
                              })),
                          }] : []),
                          { key: 'copy-dataid', label: '复制 Data ID' },
                          { key: 'copy-coord', label: '复制坐标（命名空间/分组/Data ID）' },
                          { key: 'copy-link', label: '复制该配置链接' },
                          { key: 'find-connections', label: '在连接中心查此 Data ID' },
                          { key: 'find-resources', label: '在资源中心检索此 Data ID' },
                          // 2026-11-22 配置→资源反查（结构化）：与「在资源中心检索」
                          // （q=dataId 子串的近似路）不同，本项打开查看抽屉并直接激活
                          // 「引用资源」面板——服务端按 dataId 精确匹配反查资源目录
                          // 位置行（GET /referencing-resources），命中即真实引用事实。
                          { key: 'find-referencing-resources', label: '查引用资源（哪些资源位置在用）' },
                          { key: 'env-overview', label: '全环境查此 Data ID', disabled: namespaces.length < 2 },
                          { key: 'query-mcp', label: '用 MCP 查询' },
                        ],
                        onClick: ({ key, domEvent }) => {
                          domEvent.stopPropagation();
                          if (key.startsWith('blueprint:')) {
                            // 蓝本新建：子菜单 key 携带目标 ns（blueprint:<nsId>）——
                            // 原文重新 fetch 的红线与失败不打开的裁决在 openBlueprintCreate。
                            void openBlueprintCreate(entry, key.slice('blueprint:'.length));
                          } else if (key === 'edit-content') {
                            openEditConfig(entry);
                          } else if (key === 'delete-config') {
                            // 删除确认弹窗：entry 快照进 deleteTarget（expectedMd5 取
                            // 打开那一刻的列表 md5），执行与文案在 doDeleteEntry。
                            setDeleteTarget(entry);
                            setDeleteOpen(true);
                          } else if (key === 'env-overview') {
                            setEnvOverviewTarget({ group: entry.group, dataId: entry.dataId });
                            setEnvOverviewOpen(true);
                          } else if (key === 'copy-dataid') {
                            copyToClipboard(entry.dataId, `已复制 Data ID：${entry.dataId}`);
                          } else if (key === 'copy-coord') {
                            copyToClipboard(
                              configHitPath({
                                namespaceId: activeNamespaceId ?? '',
                                group: entry.group,
                                dataId: entry.dataId,
                              }),
                              '已复制三段坐标（命名空间/分组/Data ID）',
                            );
                          } else if (key === 'copy-link') {
                            copyToClipboard(entryShareLink(entry), '已复制该配置的链接');
                          } else if (key === 'find-connections') {
                            goConnectionsFromConfigCenter(entry.dataId, navigateConsoleRoute);
                          } else if (key === 'find-resources') {
                            goResourceLocatorFromConfigCenter(entry.dataId, navigateConsoleRoute);
                          } else if (key === 'find-referencing-resources') {
                            // 查引用资源：打开查看抽屉并直达「引用资源」面板（openConfig
                            // 内部清空请求后这里再置位——同一批处理里后写覆盖先写）。
                            openConfig(entry);
                            setDrawerPanelRequest('referencing-resources');
                          } else if (key === 'query-mcp') {
                            /*
                             * 2026-11-21 R161 收口·R164 移交件：此前裸拼
                             * '/mcp?mcp-tool=infra_config_center' 只选工具不带参——用户
                             * 到落点还得手抄 dataId。升级 buildMcpQueryUrl 预填
                             * {dataId}（接收端 consumeMcpDeepLink 落进 02 重放框，
                             * get 动作按 dataId 单查，参数名与工具 schema 一致）；
                             * 跳转走 postMessage 双轨 + navigate 兜底（IAB 嵌入下
                             * iframe shim 跳转 query 会丢，只走 navigate 预填就白带）。
                             */
                            const mcpUrl = buildMcpQueryUrl('infra_config_center', { dataId: entry.dataId });
                            postCrossModuleNavToHost(mcpUrl);
                            navigateConsoleRoute(mcpUrl);
                          }
                        },
                      }}
                    >
                    <button
                      type="button"
                      className="config-center-row"
                      onClick={() => openConfig(entry)}
                    >
                      <span className="config-center-row-dataid" title={entry.dataId}>
                        {softBreakPoints(entry.dataId).map((part, partIndex) => (
                          <React.Fragment key={`${part}-${partIndex}`}>{part}<wbr /></React.Fragment>
                        ))}
                      </span>
                      <span className="config-center-row-group" title={entry.group}><SoftBreakText text={entry.group} /></span>
                      {/*
                        2026-11-21 K2F 徽标分层小刀（用户令「扁平化不是没有高亮区分」）：
                        此前 format 与 publicGroup 徽标同为 SemanticTag neutral 同灰，扫读无差。
                        现在两档差：format = 等宽小码胶囊（.infra-code-chip 跨页原语，零新 CSS，
                        「格式是机器读法」的既有语言）；publicGroup = 保持中性灰签但整组右对齐
                        + 轻降透明（它是背景属性不是重点）。两态布尔语义不动——刀4 契约
                        （configCenterTests.test.ts）锁 public/非 public 逐字同款，这里只调
                        位置与权重，css 里 .config-center-row 几何（列轨）一行未动。
                      */}
                      <span className="config-center-row-format">
                        {/* 2026-11-21 R164 移交件：format 胶囊补 title——行徽标区
                            .config-center-row .ant-space 是 overflow:hidden + nowrap
                            （config-center.css），窄列下胶囊可被截断；且与右侧 md5
                            短码 chip 的 title 同范式（悬停给完整值）。 */}
                        <span className="infra-code-chip" title={entry.format}>{entry.format}</span>
                        <span style={{ opacity: 0.75 }}>
                          {entry.publicGroup ? <SemanticTag tone="neutral">public</SemanticTag> : <SemanticTag tone="info">非 public</SemanticTag>}
                        </span>
                        {/* 2026-11-19：size 列只在真有值时渲染。列表端点恒返 null
                            （DefaultInfrastructureConfigCenterService 组装列表时就不填 sizeBytes，
                            只有读单份原文才有长度），实拍整列「—」是死列白占宽度；
                            原文长度在内容抽屉里已有展示，这里不伪造数据。 */}
                        {entry.sizeBytes != null ? (
                          <Typography.Text type="secondary" className="config-center-row-size">
                            {entry.sizeBytes} 字符
                          </Typography.Text>
                        ) : null}
                      </span>
                      {/*
                        2026-11-21 写侧闭环·最近变更列（第四轨）：相对时间 + md5 短码 chip。
                        数据面没回 mtime/md5 时显示「—」并说明（null 是「没给」，不是 0）。
                      */}
                      {entry.lastModifiedMillis != null ? (
                        <span style={{ display: 'inline-flex', alignItems: 'baseline', gap: 6, minWidth: 0, whiteSpace: 'nowrap' }}>
                          <Typography.Text type="secondary" style={{ fontSize: 12 }} title={new Date(entry.lastModifiedMillis).toLocaleString()}>
                            {formatRelativeTime(entry.lastModifiedMillis)}
                          </Typography.Text>
                          {entry.md5 ? (
                            <span className="infra-code-chip" title={`内容 md5 ${entry.md5}`}>{shortMd5(entry.md5)}</span>
                          ) : null}
                        </span>
                      ) : (
                        <Typography.Text type="secondary" style={{ fontSize: 12 }} title="数据面列表接口未返回该配置的变更时间">—</Typography.Text>
                      )}
                    </button>
                    </Dropdown>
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
                </React.Fragment>
              );
            })}
          {/*
            显示更多（2026-11-20 W16，对齐 xns 面板「显示更多」按钮范式）：剩余计数只数
            被 reveal 截断的数据行（不含折叠组的行——那些的出口是组头展开，不是这里，
            混了数字会骗人）。样式沿用 xns 同款按钮（config-center-xns-more，内联成形）。
          */}
          {revealPlan.hiddenCount > 0 ? (
            <button
              type="button"
              className="config-center-xns-more"
              onClick={() => setListReveal((current) => current + LIST_REVEAL_STEP)}
              style={{ display: 'block', width: '100%', padding: '8px 8px', background: 'transparent', border: 0, cursor: 'pointer', textAlign: 'left', opacity: 0.75 }}
            >
              显示更多（还有 {revealPlan.hiddenCount} 条）
            </button>
          ) : null}
          {/*
            无限滚动哨兵（观察逻辑见上方 effect）：挂列表尾=滚动容器（.config-center-list）
            最底；aria-hidden 不进无障碍树（纯观察点，无内容无交互）；零高度零样式，
            样式预算零增量。与按钮同一卸载条件——到底即摘。
          */}
          {revealPlan.hiddenCount > 0 ? <div ref={listSentinelRef} aria-hidden="true" /> : null}
        </section>
        </div>
      </div>

      <ConfigContentDrawer
        open={drawerOpen}
        onClose={() => setDrawerOpen(false)}
        content={content}
        loading={contentLoading}
        failed={contentFailed}
        wrapLines={wrapLines}
        onToggleWrap={() => setWrapLines((current) => !current)}
        // 2026-11-18：对比入口。openDiff 内部会自动选「另一个命名空间」并由后端配对同名配置。
        onCompare={pendingEntry ? () => openDiff(pendingEntry) : undefined}
        onNavigateAdjacent={navigateAdjacent}
        adjacentHint={adjacentHint}
        onRetry={() => {
          // 失败态下 content 为 null，必须用记住的那一条重发；否则重试是死键
          if (pendingEntry) {
            openConfig(pendingEntry);
          }
        }}
        // 2026-11-22 一键回滚：历史面板「回滚到此版」直调 POST /rollback（三跳路径已删，
        // 见 rollbackToHistory 注释）；loading 态由抽屉 rollbackLoadingNid 承接（await 全程）
        onRollbackDraft={(history) => void rollbackToHistory(history)}
        canRollback={canWriteConfig}
        // 2026-11-22 行右键「查引用资源」的直达请求（openConfig 已清空，仅右键链置位）
        activatePanel={drawerPanelRequest}
      />

      {/* 2026-11-21 K2F：写路径编辑抽屉。打开时抽屉内部先拉原文+ETag（见其 open effect）；
          发布成功回调刷新列表与概览（配置内容已变，缓存里的 size/计数都要重新对账）。 */}
      <ConfigEditDrawer
        open={editOpen}
        onClose={() => setEditOpen(false)}
        target={editTarget}
        onPublished={() => {
          loadNamespaces();
          if (activeNamespaceId) {
            loadEntries(activeNamespaceId, activeGroup, keyword);
          }
        }}
      />

      {/*
        2026-11-21 波9 W-F2b：组×环境矩阵抽屉（组头行「环境矩阵…」入口）。基准 ns =
        activeNamespaceId（浏览位置即比对锚，列序基准最前）。onCompare(dataId, ns)
        （组件已扩参）平移到单文件 openDiff：当前列表能对上 entry 就直接比；对不上
        （矩阵行在当前过滤外/翻页外）退整组对比兜底（setGroupDiffGroup 既有链）。
        挂载在 GroupDiffDrawer **之前**（矩阵点格打开的整组对比要叠在矩阵之上，
        antd 弹层按挂载序递增 z-index——下方 GroupDiffDrawer/ConfigDiffDrawer
        注释同裁决）。
      */}
      <GroupEnvMatrixDrawer
        open={envMatrixOpen}
        onClose={() => setEnvMatrixOpen(false)}
        group={envMatrixGroup}
        baseNamespaceId={activeNamespaceId}
        namespaces={namespaces}
        onCompare={(targetDataId, targetNamespaceId) => {
          if (!envMatrixGroup) {
            return;
          }
          const entry = entries.find((item) => item.dataId === targetDataId
            && item.group === envMatrixGroup);
          if (entry) {
            openDiff(entry, targetNamespaceId);
          } else {
            setGroupDiffGroup(envMatrixGroup);
            setGroupDiffOpen(true);
          }
        }}
      />

      {/* 整组对比抽屉挂在单文件对比抽屉**之前**：行内「查看」打开的 ConfigDiffDrawer
          要叠在整组汇总之上（antd 弹层按挂载序递增 z-index），反之会被汇总表盖住。 */}
      <GroupDiffDrawer
        open={groupDiffOpen}
        onClose={() => setGroupDiffOpen(false)}
        group={groupDiffGroup}
        leftNamespaceId={activeNamespaceId}
        namespaces={namespaces}
        onOpenDetail={openGroupDiffDetail}
      />

      <ConfigDiffDrawer
        open={diffOpen}
        onClose={() => setDiffOpen(false)}
        diff={diff}
        loading={diffLoading}
        failed={diffFailed}
        candidateDataIds={diffCandidates}
        candidatesLoading={diffCandidatesLoading}
        rightNamespaceId={diffRightNamespaceId}
        namespaceOptions={namespaces.filter((item) => item.namespaceId !== activeNamespaceId).map((item) => ({ label: item.namespaceId, value: item.namespaceId }))}
        onPickRightNamespace={switchDiffRightNamespace}
        onPickRightDataId={(dataId) => rerunDiff(dataId)}
        onRetry={() => rerunDiff()}
      />

      {/* 2026-11-21 写侧闭环：单条多环境总览（行右键「全环境查此 Data ID」）。 */}
      <ConfigEnvOverviewDrawer
        open={envOverviewOpen}
        onClose={() => setEnvOverviewOpen(false)}
        namespaceId={activeNamespaceId}
        group={envOverviewTarget?.group ?? null}
        dataId={envOverviewTarget?.dataId ?? null}
        namespaces={namespaces}
      />

      {/* 2026-11-21 波9 W-F2b：页面级发布流水（读数带「发布流水」入口，W-F2a 组件）。
          全库参数面 / 操作人本地过滤口径 / md5 只摘要纪律 / 分页 append 范式见其
          头注释，契约测试 configCenterPublishStreamContract.test.ts 已锁。 */}
      <ConfigPublishStreamDrawer
        open={publishStreamOpen}
        onClose={() => setPublishStreamOpen(false)}
        namespaces={namespaces}
      />

      {/*
        2026-11-21 波10 W-F3·删除确认弹窗（受控 Modal——deleting 态要参与按钮 loading，
        与 ConfigEditDrawer 的发布确认弹层同裁决）。四要素：坐标 / md5 短码（乐观锁
        语义：被他人变更会 409 拒删）/ 恢复路径提示（历史回滚=新建式发布，链路已有）/
        danger 主行动。expectedMd5 在 doDeleteEntry 里取 deleteTarget.md5（打开那一刻
        的列表已知值）——弹层常驻展示短码让人意识到「删的就是这个版本」。
      */}
      <Modal
        open={deleteOpen}
        title={`删除 ${deleteTarget?.dataId ?? ''} ？`}
        okText="确认删除"
        cancelText="取消"
        okButtonProps={{ danger: true }}
        closable
        width="min(520px, 100vw)"
        confirmLoading={deleting}
        onCancel={() => {
          if (!deleting) {
            setDeleteOpen(false);
            setDeleteTarget(null);
          }
        }}
        onOk={() => deleteTarget && void doDeleteEntry(deleteTarget)}
      >
        <Space direction="vertical" size={6}>
          <Typography.Text>
            命名空间 <Typography.Text code>{activeNamespaceId ?? ''}</Typography.Text>
            {' · '}分组 <Typography.Text code>{deleteTarget?.group || '（public 分组）'}</Typography.Text>
            {' · '}Data ID <Typography.Text code>{deleteTarget?.dataId ?? ''}</Typography.Text>
          </Typography.Text>
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            {deleteTarget?.md5
              ? <>将携带当前内容 md5 乐观锁（<span className="infra-code-chip" title={deleteTarget.md5}>{shortMd5(deleteTarget.md5)}</span>）删除——若这段时间内容已被他人变更，服务端会拒绝（409），不会删错版本。</>
              : '列表未返回该配置的内容 md5，删除将不带乐观锁（无法校验是否删到了最新版本）。'}
          </Typography.Text>
          <Typography.Text type="warning" style={{ fontSize: 12 }}>
            删除立即生效（全部监听客户端收到空配置）；删错可从历史版恢复——历史面板「回滚到此版」以新建式发布还原。
          </Typography.Text>
        </Space>
      </Modal>

      {/*
        2026-11-21 波10 W-F3·整组克隆弹窗（对照 ConfigEditDrawer 受控 Modal 模式）。
        三段：目标 ns 选择（public/生产目标置灰，蓝本子菜单同判据——红线不容两种
        入口强度）→ 清单预览（打开时现场拉的全量清单，截断如实；对照整组导出
        Popconfirm 的份数+上限文案）→ 执行/进度/失败清单（部分失败对照仓内批量
        操作模式：N/M + 失败行 dataId+原因，失败不中断）。克隆中禁关（请求在飞）。
      */}
      <Modal
        open={cloneOpen}
        title={cloneGroup ? `整组克隆 ${cloneGroup} 到目标环境` : '整组克隆'}
        okText={cloneRunning ? `克隆中（${cloneProgress?.done ?? 0}/${clonePlan?.length ?? 0}）` : cloneProgress ? '重新克隆' : '开始克隆'}
        cancelText="关闭"
        closable={!cloneRunning}
        width="min(560px, 100vw)"
        okButtonProps={{ disabled: !cloneTargetNs || !clonePlan?.length || cloneListLoading || cloneListFailed || cloneRunning }}
        confirmLoading={cloneRunning}
        maskClosable={!cloneRunning}
        onCancel={() => {
          if (!cloneRunning) {
            setCloneOpen(false);
          }
        }}
        onOk={() => void runCloneGroup()}
      >
        <Space direction="vertical" size={8} style={{ width: '100%' }}>
          <Typography.Text>
            源环境 <Typography.Text code>{activeNamespaceId ?? ''}</Typography.Text>
            {' · '}分组 <Typography.Text code>{cloneGroup ?? ''}</Typography.Text>
          </Typography.Text>
          <Select
            // 2026-11-22 判例对齐三件套（读数带 ns 切换 Select 同款，见同文件 ns 切换处注释）：
            // ① showSearch——真实环境命名空间一多（qa/uat/prd/灰度…），滚动找没有输入快；
            // ② popupMatchSelectWidth={false}——弹层放宽到选项实际宽，长 ns ID 不被窄输入框截成
            //    无信息量前缀；③ option 原生 title——悬停看全登记名。
            showSearch
            filterOption={(input, option) =>
              String(option?.value ?? '').toLowerCase().includes(input.trim().toLowerCase())}
            popupMatchSelectWidth={false}
            style={{ width: 'min(360px, 80vw)' }}
            aria-label="选择整组克隆的目标命名空间"
            placeholder="选择目标环境"
            value={cloneTargetNs ?? undefined}
            onChange={(value: string | undefined) => setCloneTargetNs(value ?? null)}
            disabled={cloneRunning}
            options={namespaces
              .filter((item) => item.namespaceId !== activeNamespaceId)
              .map((item) => ({
                value: item.namespaceId,
                label: item.namespaceId + (item.environment ? `（${item.environment}）` : ''),
                title: item.namespaceName || item.namespaceId,
                // 目标红线置灰与蓝本子菜单同判据：public 目标无条件拒写、生产目标默认禁
                disabled: isPublicNamespaceShape(item.namespaceId, item.namespaceName)
                  || (item.environment ?? '').trim().toLowerCase() === 'prod',
              }))}
          />
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            {cloneListLoading
              ? '正在读取组内文件清单…'
              : cloneListFailed
                ? '组内清单读取失败——关闭后重开重试（这不是「该组没有文件」）。'
                : clonePlan
                  ? `将逐份克隆 ${clonePlan.length}/${cloneInventory?.length ?? clonePlan.length} 个文件（按 Data ID 序，并发 ${GROUP_EXPORT_POOL_CONCURRENCY}）`
                    + (cloneInventory && cloneInventory.length > clonePlan.length
                      ? `；清单共 ${cloneInventory.length} 份，已选前 ${clonePlan.length} 份，剩余 ${cloneInventory.length - clonePlan.length} 份可点「继续克隆」`
                      : clonePlan.length >= GROUP_DIFF_MAX_FILES ? `；单轮上限 ${GROUP_DIFF_MAX_FILES} 份（整组对比同纪律）` : '')
                    + '。每份以目标环境当前内容为乐观锁基准（目标没有则新建）；源内容被脱敏的文件会跳过并记入失败清单，绝不把掩码写进目标环境。'
                  : ''}
          </Typography.Text>
          {clonePlan && clonePlan.length > 0 && !cloneListLoading ? (
            <div
              style={{
                maxHeight: clonePlanExpanded ? CLONE_PLAN_MAX_EXPANDED : CLONE_PLAN_MAX_COLLAPSED,
                overflowY: 'auto',
                borderTop: '1px solid var(--qh-border-secondary)',
                paddingTop: 8,
              }}
              data-testid="cc-clone-plan"
            >
              {clonePlan.map((item) => (
                <Typography.Text key={item.dataId} style={{ display: 'block', fontSize: 12, padding: '1px 0' }} title={`${item.dataId}（${item.format}）`}>
                  {item.dataId}
                </Typography.Text>
              ))}
            </div>
          ) : null}
          {/*
            展开/收起出口（2026-11-22；2026-11-22 波15 W-B3 移位）：出口放滚动区
            （上方 maxHeight+overflowY 容器）**外**、清单之下，常驻视野——放进滚动区得
            先滚到底才看得见（McpAccessPage 资源清单同判例）。「继续克隆」出口同判随迁
            （同为出口、同受裁切之苦；两钮保持「展开在前、继续在后」的原阅读顺序，避免
            被滚动边界切成倒序）。
          */}
          {clonePlan && clonePlan.length > CLONE_PLAN_EXPAND_THRESHOLD && !cloneListLoading ? (
            <button
              type="button"
              data-testid="cc-clone-plan-expand"
              aria-expanded={clonePlanExpanded}
              disabled={cloneRunning}
              onClick={() => setClonePlanExpanded((prev) => !prev)}
              title={clonePlanExpanded ? '收起清单，回到前几条' : `展开全部 ${clonePlan.length} 个文件`}
              style={{ display: 'block', width: '100%', marginTop: 8, padding: '4px 0', background: 'transparent', border: 0, cursor: 'pointer', textAlign: 'left', fontSize: 12, color: 'var(--qh-text-secondary)' }}
            >
              {clonePlanExpanded ? '收起 ‹' : `展开全部 ${clonePlan.length} 条 ›`}
            </button>
          ) : null}
          {/*
            继续克隆出口（2026-11-22 波14 W-A6·任务4）：截断不再是终点——30 之后
            还有文件时给续窗入口（GroupDiffDrawer「继续对比剩余 N 份」同构：同一份
            清单按 Data ID 序滑 offset 追加 + 去重）。剩余 0 份时按钮消失；克隆进行
            中禁用（清单是本轮执行的宾语，跑动中改宾语会让进度 N/M 失义）。
          */}
          {cloneInventory && clonePlan && cloneInventory.length > clonePlan.length && !cloneListLoading ? (
            <button
              type="button"
              data-testid="cc-clone-continue"
              disabled={cloneRunning}
              onClick={continueCloneWindow}
              title={`把剩余 ${cloneInventory.length - clonePlan.length} 份中的下一批（≤${GROUP_DIFF_MAX_FILES} 份）加入克隆清单——同一清单按 Data ID 序续窗，不重拉、不与已选重复`}
              style={{ display: 'block', width: '100%', padding: '4px 0', background: 'transparent', border: 0, cursor: cloneRunning ? 'default' : 'pointer', textAlign: 'left', fontSize: 12, color: 'var(--qh-text-secondary)', opacity: cloneRunning ? 0.5 : 1 }}
            >
              继续克隆剩余 {cloneInventory.length - clonePlan.length} 份（再追加 {Math.min(GROUP_DIFF_MAX_FILES, cloneInventory.length - clonePlan.length)} 份）›
            </button>
          ) : null}
          {cloneProgress ? (
            <div data-testid="cc-clone-progress" style={{ borderTop: '1px solid var(--qh-border-secondary)', paddingTop: 8 }}>
              <Typography.Text style={{ fontSize: 12, fontVariantNumeric: 'tabular-nums' }}>
                进度：{cloneProgress.done}/{clonePlan?.length ?? 0}，成功 {cloneProgress.ok}
                {cloneProgress.failures.length ? `，失败 ${cloneProgress.failures.length}` : ''}
                {cloneRunning ? '（进行中，失败不中断）' : '（已完成）'}
              </Typography.Text>
              {cloneProgress.failures.length ? (
                <div style={{ marginTop: 4 }}>
                  {cloneProgress.failures.map((failure) => (
                    <Typography.Text key={failure.dataId} type="danger" style={{ display: 'block', fontSize: 12, padding: '1px 0' }} title={failure.reason}>
                      {failure.dataId}：{failure.reason}
                    </Typography.Text>
                  ))}
                </div>
              ) : null}
            </div>
          ) : null}
        </Space>
      </Modal>

      {/*
        2026-11-22 整组导入闭环·批量导入弹窗（克隆 Modal 同款受控形态）。目标 ns 预选
        当前环境、group 预填当前分组（「导入到正在看的地方」是主用例，弹窗内均可改）；
        发布成功后刷新列表与命名空间计数（条数变了）。
      */}
      <ConfigImportModal
        open={importOpen}
        onClose={() => setImportOpen(false)}
        namespaces={namespaces}
        defaultNamespaceId={activeNamespaceId}
        defaultGroup={activeGroup}
        onPublished={() => {
          loadNamespaces();
          if (activeNamespaceId) {
            loadEntries(activeNamespaceId, activeGroup, keyword);
          }
        }}
      />
    </div>
  );
}
