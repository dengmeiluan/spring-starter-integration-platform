import type { InputRef } from 'antd';
import React,{ useCallback,useEffect,useMemo,useRef,useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useNavigate } from 'react-router';
import { authorizeDbxExport,exchangeDbxExportToken } from '../../api/infrastructure';
import {
exportMcpCallsCsv,
getMcpOverview,
issueMcpKey,
listMcpKeyCalls,
listMcpKeys,
revealMcpKeySecret,
revokeMcpKey,
rotateMcpKey,
scopePreview,
updateMcpKey,
type McpCallHourSummary,
type McpCallKeySummary,
type McpCallRow,
type McpCallToolSummary,
type McpCaller,
type McpKeyLimits,
type McpKeyRecord,
type McpKeySpecInput,
type McpOverview,
type McpRoleCap,
type McpScopePreview,
type McpToolRow,
type McpUsageTrendResponse
} from '../../api/mcp';
import { resolveContextPath } from '../../api/request';
import { type QuickAction } from '../../components/CommandPalette';
import { confirmAction } from '../../components/confirmAction';
import { notify } from '../../components/notice';
import { isFeatureDisabled,isPermissionDenied } from '../../features/apiError';
import { mcpCallsQueryOptions, mcpKeysQueryOptions, mcpOverviewQueryOptions, mcpUsageQueryOptions } from '../../features/mcp/mcpQueries';
import {
SCOPE_PRESETS,
buildScopePreviewModel,
normalizeFieldSelection,
normalizeNamespaces,
normalizeScopeOverrides,
scopeOverridesForSubmit,
scopePayloadForSubmit
} from '../../features/mcp/scopePolicyView';
import { downloadText } from '../../features/table-align/tableExport';
import { usePanelSplitWidth } from '../../features/usePanelSplitWidth';
import { useChromeCollapse } from '../../hooks/useChromeCollapse';
import { useModalEnter } from '../../hooks/useModalEnter';
import { useScopedDraft } from '../../hooks/useScopedDraft';
import { useAuthStore } from '../../store/auth';
import { consolePrefsStorage } from '../../store/consolePrefs.ts';
import { exportDateStamp,formatClock,formatDuration,formatUtcDateTime,utcHourMinute } from '../../utils/datetime.ts';
import { copyWithToast } from '../../utils/manualCopy';
import {
CONNECTIONS_PATH,
RESOURCE_LOCATOR_PATH,
buildConfigCenterUrl,
buildConnectionUrlQuery,
postCrossModuleNavToHost,
} from '../crossModuleNav';
import {
parseProbeOutput,
runMcpDoctor,
type DoctorInput,
type DoctorReport,
type ProbeEvidence
} from '../mcpDoctor';
import {
generateClientConfig,
resolveMcpEndpointUrl,
type McpAuthMode
} from './clientConfigGenerator';
import { AuditSortBy,CALLS_PAGE_SIZE,CALL_FILTERS_DRAFT_DEFAULT,CREDENTIAL_SCOPES,CallFiltersDraft,EMPTY_DRAFT,EXPORT_MAX_LIMIT,EXPORT_PROD_PERMISSION,ISSUE_PERMISSION,InputSchemaPropRow,KeyDraft,REPLAY_ARGS_URL_LIMIT,REVOKE_PERMISSION,SignalNode,TEMP_SCOPE_DAYS,VIEW_PERMISSION,WORKBENCHES,WorkbenchKey,asPercent,describeCallsSource,errorText,lastSevenUtcDays,normalizeAuditSort } from './mcpAccessModel';
import { CLIENTS,CLIENT_COUNT,ClientKindCategory,REAL_CLIENTS,clientCategoryOf } from './mcpClients';
export function useMcpWorkbench(active: boolean) {
  const queryClient = useQueryClient();
  const canView = useAuthStore((state) => state.permissions.includes(VIEW_PERMISSION));
  // 权限串裁决按钮可见性：没权限就不渲染，而不是让人点了再吃 403。
  // 三枚分开（overview / issue / revoke / audit）：能看台账 ≠ 能签发 ≠ 能撤销。
  const canIssue = useAuthStore((state) => state.permissions.includes(ISSUE_PERMISSION));
  const canRevoke = useAuthStore((state) => state.permissions.includes(REVOKE_PERMISSION));
  const canExportProd = useAuthStore((state) => state.permissions.includes(EXPORT_PROD_PERMISSION));
  const sessionExpired = useAuthStore((state) => state.sessionExpired);
  const permissionsLoaded = useAuthStore((state) => state.permissionsLoaded);
  const permissionsFailed = useAuthStore((state) => state.permissionsFailed);
  const token = useAuthStore((state) => state.token);

  // 2026-11-19 R33：message.useMessage() 已拆——反馈走模块级 notify（见文件头 import 注释），
  // 页面不再渲染 messageHolder，toast 通道只剩 sonner 一条。

  const [activeTab, setActiveTab] = useState<WorkbenchKey>('overview');
  const tabRefs = useRef<Array<HTMLButtonElement | null>>([]);
  // 04 密钥工作台的读数带收起：与连接页/服务配置页同一实现，本页记自己的偏好键。
  const { collapsed: overviewCollapsed, toggle: toggleOverview } =
    useChromeCollapse('infra.mcp.overviewCollapsed.v1');
  /*
   * 2026-11-22 W-A1：信号链（页头下常驻五节点卡带）收起——同页 KPI 读数带的
   * useChromeCollapse 范式（用户点名布局族：链带 ~72px 在 606px 宿主内高里挤占工作台
   * 首屏，签发/台账是高频动线，链是「读一次就懂」的说明件）。收起后原位留「展开」
   * 文字钮（同 railCollapsed 的展开钮形态），五节点与跳转能力零丢失；本页记自己的键。
   */
  const { collapsed: signalCollapsed, toggle: toggleSignal } =
    useChromeCollapse('infra.mcp.signalCollapsed.v1');

  /*
   * 2026-11-19 刀1：04 密钥检查器可拖宽。用户实报「无法展开收起、拉伸等布局调整」——
   * rail 已可拖（见上），检查器仍写死 minmax(280px,360px)，长权限串/最近调用在窄检查器里
   * 只能吃省略号。与 rail 同范式：拖手柄调宽（260~560，双击恢复 320），宽度记忆 localStorage；
   * 手柄是台账/检查器之间的 grid 独立列（6px，同 --mcp-rail-cols 中间列的做法），
   * ≤1024 单列降级时由 CSS 藏（对齐 .mcp-rail-handle）。
   */
  const INSPECTOR_DEFAULT_WIDTH = 320;
  const INSPECTOR_MIN_WIDTH = 260;
  const INSPECTOR_MAX_WIDTH = 560;

  const { width: inspectorWidth, setWidth: setInspectorWidth, startResize: startInspectorResize, onHandleKeyDown: onInspectorHandleKeyDown } = usePanelSplitWidth({
    storageKey: 'infra.mcp.inspectorWidth.v1', defaultWidth: INSPECTOR_DEFAULT_WIDTH, minWidth: INSPECTOR_MIN_WIDTH, maxWidth: INSPECTOR_MAX_WIDTH, direction: -1, step: 8, shiftStep: 24, leftDelta: 1,
  });

  /*
   * 2026-11-21 W6 批1：01 总览（三接入面矩阵 / 连接体检）与 03 客户端接入（左紧凑目录 / 右宽工作区）
   * 分栏拖宽手柄；02 工具目录与资源/提示词面已于 2026-12-08 升级为全宽单列与子页签，不再维持左右挤压分栏。
   */
  const OVERVIEW_SPLIT_DEFAULT_WIDTH = 400;
  const OVERVIEW_SPLIT_MIN_WIDTH = 280;
  const OVERVIEW_SPLIT_MAX_WIDTH = 720;

  const { width: overviewSplitWidth, setWidth: setOverviewSplitWidth, startResize: startOverviewSplitResize, onHandleKeyDown: onOverviewSplitKeyDown } = usePanelSplitWidth({
    storageKey: 'infra.mcp.overviewSplitWidth.v1', defaultWidth: OVERVIEW_SPLIT_DEFAULT_WIDTH, minWidth: OVERVIEW_SPLIT_MIN_WIDTH, maxWidth: OVERVIEW_SPLIT_MAX_WIDTH, direction: -1, step: 16, shiftStep: 48, leftDelta: 1,
  });
  /*
   * 2026-11-21 R185 W-F1 刀8：01 总览体检栏（第三硬分栏的右栏）可收起——矩阵卡
   * 宽度吃紧时用户只想看矩阵，体检栏整栏让位。照 railCollapsed 键模式（'1'/'0'
   * 记忆）；收起只动 grid 轨道与渲染分支，体检数据是 overview 派生无选中态可重置
   * （铁律：状态不重置、展开按钮位置恒定——收起后按钮固定渲染在矩阵卡正下方）。
   */
  const [overviewDoctorCollapsed, setOverviewDoctorCollapsed] = useState<boolean>(() => {
    try {
      return consolePrefsStorage.getItem('infra.mcp.overviewDoctorCollapsed.v1') === '1';
    } catch {
      return false;
    }
  });
  useEffect(() => {
    try {
      consolePrefsStorage.setItem('infra.mcp.overviewDoctorCollapsed.v1', overviewDoctorCollapsed ? '1' : '0');
    } catch { /* 隐私模式：忽略 */ }
  }, [overviewDoctorCollapsed]);

  /*
   * 2026-12-08 03 客户端接入重构：左栏改为紧凑固定/可调宽导航目录（默认 268px，钳制 220–380），
   * 右侧工作区独占 minmax(0, 1fr)（~75% 视口宽度），彻底消灭左侧空白空洞与右侧 4 列规格表挤压折行。
   */
  const CLIENTS_SPLIT_DEFAULT_WIDTH = 268;
  const CLIENTS_SPLIT_MIN_WIDTH = 220;
  const CLIENTS_SPLIT_MAX_WIDTH = 380;

  const { width: clientsSplitWidth, setWidth: setClientsSplitWidth, startResize: startClientsSplitResize, onHandleKeyDown: onClientsSplitKeyDown } = usePanelSplitWidth({
    storageKey: 'infra.mcp.clientsSplitWidth.v1', defaultWidth: CLIENTS_SPLIT_DEFAULT_WIDTH, minWidth: CLIENTS_SPLIT_MIN_WIDTH, maxWidth: CLIENTS_SPLIT_MAX_WIDTH, direction: 1, step: 16, shiftStep: 48, leftDelta: -1,
  });



  /*
   * 2026-11-21 波8 任务3：临时口径快捷签发的「已应用」标记——控制到期提醒文案的
   * 显隐（点按钮即挂、表单重开/换签发入口即摘）。不用 draft 承载（它是提交载荷，
   * 提醒是纯 UI 态）；不用「expiresInDays===7 推断」（用户手填 7 天不该被误标）。
   */
  const [tempScopeApplied, setTempScopeApplied] = useState(false);

  /**
   * 部署上下文路径：console 静态资源挂在 `/quotehub/infra/console/` 下。
   * MCP 路径则读 overview 的真实配置值；quotehub 同时接入多个 MCP starter 时，路径是
   * `/quotehub/infra/mcp`，不能从 context path 猜成 `/mcp`。
   */
  const contextPath = useMemo(() => resolveContextPath(), []);

  // ── 总览（overview）：四态分离 ────────────────────────────────────────────
  const [overview, setOverview] = useState<McpOverview | null>(null);
  const [overviewLoading, setOverviewLoading] = useState(true);
  const [overviewFailed, setOverviewFailed] = useState<string | null>(null);
  const [overviewDenied, setOverviewDenied] = useState(false);
  const [overviewDisabled, setOverviewDisabled] = useState(false);

  const endpointUrl = useMemo(() => {
    const origin = typeof window === 'undefined' ? '' : window.location.origin;
    const configuredPath = overview?.endpoint || '/mcp';
    return resolveMcpEndpointUrl(origin, contextPath, configuredPath);
  }, [contextPath, overview?.endpoint]);

  // ── 密钥台账：自己的四态（overview 成功、keys 失败是可能的：两枚权限串不同） ──
  const [keys, setKeys] = useState<McpKeyRecord[]>([]);
  const [caller, setCaller] = useState<McpCaller | null>(null);
  const [limits, setLimits] = useState<McpKeyLimits>({});
  // 2026-11-19 R51b：availableTools 值从未被读（展示侧用的是 overview.tools），
  // 仅 setAvailableTools 两处仍写回保持触发时机不变——hole 跳过首个元素，行为等价。
  const [, setAvailableTools] = useState<Array<{ name: string; readOnly: boolean; actions: string[] }>>([]);
  const [auditRetentionDays, setAuditRetentionDays] = useState(30);
  const [keysLoading, setKeysLoading] = useState(true);
  const [keysFailed, setKeysFailed] = useState<string | null>(null);
  const [keysDenied, setKeysDenied] = useState(false);
  const [keysDisabled, setKeysDisabled] = useState(false);

  // ── 调用审计 ────────────────────────────────────────────────────────────
  const [auditViewMode, setAuditViewMode] = useState<'unified' | 'mcp'>('unified');
  const [auditAnalyticsOpen, setAuditAnalyticsOpen] = useState(false);
  const [auditAnalyticsTab, setAuditAnalyticsTab] = useState<'key' | 'tool' | 'hour'>('key');
  const [calls, setCalls] = useState<McpCallRow[]>([]);
  const [callsLoading, setCallsLoading] = useState(false);
  const [callsFailed, setCallsFailed] = useState<string | null>(null);
  /**
   * 留档失败的两种**可判定**类别，必须与「真失败」分开：
   * 403（没权限）和 404（功能没开）都不会因为「再点一次重新加载」而好起来——
   * 给它们一个重试按钮，等于让用户在一个永远点不通的按钮上循环。
   */
  const [callsDenied, setCallsDenied] = useState(false);
  const [callsDisabled, setCallsDisabled] = useState(false);
  const [callsSource, setCallsSource] = useState<string>('unlabeled');
  const [callsRetentionDays, setCallsRetentionDays] = useState(30);
  /** 后端是否因 limit 截断了留档（true = 还可能更早的记录没取回来）。 */
  const [callsTruncated, setCallsTruncated] = useState(false);
  /** 按 key 汇总（服务端算，窗口内口径）；空表示还没加载或只有一个 key。 */
  const [callsByKey, setCallsByKey] = useState<McpCallKeySummary[]>([]);
  /** 筛前扫描行数：区分「筛选没命中」与「本来就没有留档」。 */
  const [callsScanned, setCallsScanned] = useState(0);
  /** 按工具汇总（服务端算，按最大耗时倒序）：回答「哪个工具慢」。 */
  const [callsByTool, setCallsByTool] = useState<McpCallToolSummary[]>([]);
  /** 按小时汇总（UTC 整点）：回答「几点开始慢」。 */
  const [callsByHour, setCallsByHour] = useState<McpCallHourSummary[]>([]);
  /** 后端本次生效的取回上限（默认 500、上限 2000）——提示里要报真实数字。 */
  const [callsLimit, setCallsLimit] = useState<number | null>(null);
  /** 「加载更早」进行中：避免连点造成重复追加。 */
  const [callsLoadingMore, setCallsLoadingMore] = useState(false);
  const [liveEnabled, setLiveEnabled] = useState(false);
  const [expandedCall, setExpandedCall] = useState<string | null>(null);
  /**
   * 审计工具条的三维筛选（2026-11-18 补齐）。
   *
   * <p>此前关键字框是 `disabled`、时间窗与状态两个下拉写死 `value="all"` 且没有 onChange——
   * 三个控件**看着能筛、实际全死**。死控件比没有控件更糟：用户会以为「没有匹配」
   * 或「筛选坏了」，而真相是它从来没接过任何东西。
   *
   * <p>三个都在前端对已拉取的留档做过滤（一次最多 2000 条，够用且不额外打接口）；
   * KPI 也跟着筛——否则「筛了 24 小时」但读数还是全量，两个数字会对不上。
   */
  /* 2026-11-19 草稿化接线：五项初值从同一份对象草稿播种（含下方 callMinMs 与
     selectedKeyId），刷新后现场回来；变更回写见同步 effect，徽标挂审计工具条头部。 */
  const callFiltersDraft = useScopedDraft<CallFiltersDraft>('mcp.calls.filters', CALL_FILTERS_DRAFT_DEFAULT);
  const [callKeyword, setCallKeyword] = useState(callFiltersDraft.value.keyword);
  const [callWindow, setCallWindow] = useState<'all' | '1h' | '24h' | '7d'>(callFiltersDraft.value.window);
  const [callStatus, setCallStatus] = useState<'all' | 'ok' | 'fail'>(callFiltersDraft.value.status);
  /**
   * 耗时下限（毫秒，0 = 不筛）。
   *
   * <p>「哪条慢得离谱」是面板上的常见问句；按耗时排序只把慢的排到最前面，
   * 阈值才能把正常的那几百条去掉。阈值随请求下发（与别的筛选项同一条链路），
   * 客户端不再筛第二遍。
   */
  const [callMinMs, setCallMinMs] = useState(callFiltersDraft.value.minMs);
  /**
   * 留档是否已经读过一次。
   *
   * <p>信号链的「留档」节点在审计数据没加载时曾经显示 `0 条`——那是把「还没读」
   * 显示成「一条都没有」，而调用留档恰恰是运维用来确认「客户端到底连过没有」的证据。
   * 现在加载前显示「读取中…」，并且页面挂载时就预取一次（不等用户点开 05）。
   */
  const [callsLoaded, setCallsLoaded] = useState(false);

  // ── 工具目录 ────────────────────────────────────────────────────────────
  const [toolCatalogTab, setToolCatalogTab] = useState<'tools' | 'resources' | 'prompts'>('tools');
  const [toolView, setToolView] = useState<'group' | 'detail'>('group');
  const [toolKeyword, setToolKeyword] = useState('');
  const [toolFilter, setToolFilter] = useState<'all' | 'readonly' | 'write'>('all');
  const [selectedTool, setSelectedTool] = useState<string | null>(null);
  /**
   * 细粒度视图里选中的**动作**（2026-11-18 补）。
   *
   * <p>此前细粒度行只记工具名，于是点「search」时该工具的**所有**动作行都变选中态
   * （refresh-single 也亮）——选中态没有反映点击，等于骗人。现在动作单独记，
   * 只有被点的那一行亮；右侧策略表同步高亮同一动作。
   */
  const [selectedAction, setSelectedAction] = useState<string | null>(null);
  /*
   * 2026-11-21 W6 批2：带参重放（05 审计「带参重试」的深链落点状态）。
   * replayArgs = 02 重放框里的参数 JSON 文本（null = 不在重放态，整块不渲染）；
   * truncated 标记发送端因 URL 上限截断过，黄条据此提示手动补齐。
   * 本页不做发请求的试跑（文件头「为什么砍掉工具试跑」的既定裁决不推翻），
   * 重放 = 可编辑参数 + 生成可复制的 curl 命令，请求由用户在终端自己发。
   */
  const [replayArgs, setReplayArgs] = useState<string | null>(null);
  const [replayArgsTruncated, setReplayArgsTruncated] = useState(false);

  // ── 客户端接入 ──────────────────────────────────────────────────────────
  const [clientKeyword, setClientKeyword] = useState('');
  const [clientKindFilter, setClientKindFilter] = useState<ClientKindCategory>('all');
  const [selectedClient, setSelectedClient] = useState<string>('cursor');
  const [clientSurface, setClientSurface] = useState<'compact' | 'full'>('compact');
  const [copiedClientConfig, setCopiedClientConfig] = useState(false);
  /**
   * 复制过的是哪个客户端的配置。只记 boolean 的话，用户切到别的客户端后
   * 「已复制」这行就不再指向任何具体对象——步骤说的是事实，但读者对不上号。
   */
  const [copiedClientName, setCopiedClientName] = useState<string | null>(null);
  const [authMode, setAuthMode] = useState<McpAuthMode>('bearer');
  const [liveProbeKey, setLiveProbeKey] = useState<McpKeyRecord | null>(null);
  const [usageTrend, setUsageTrend] = useState<McpUsageTrendResponse | null>(null);
  const [usageTrendLoading, setUsageTrendLoading] = useState(false);
  const [onboardingSecret, setOnboardingSecret] = useState<string>('');
  /**
   * MCP 生产导出令牌（2026-11-24）：控制台签发给 AI/机器的一次性 `exportToken`
   * （audience=mcp，120s）。它不是 MCP key——只放宽 `dbx-config` 一个动作的生产行，
   * 且用掉即失效；页面只显示这一次，别和 key 明文混为一谈。
   */
  const [mcpExportToken, setMcpExportToken] = useState<string>('');
  const [issuingExportToken, setIssuingExportToken] = useState(false);

  // ── 密钥：筛选 + 表单 + Inspector ────────────────────────────────────────
  const [keyKeyword, setKeyKeyword] = useState('');
  const [keyStatusFilter, setKeyStatusFilter] = useState<'all' | 'active' | 'revoked'>('all');
  /**
   * 只看「即将耗尽」的 key（已用 ≥80% 日/月配额）。
   *
   * <p>为什么做成可点：KPI 上那个数字是**判断词**（「3 把即将耗尽」），
   * 读到它的人下一个动作必然是「哪 3 把」——让它可以点，就不必自己在下拉里拼条件。
   * 与汇总带的下钻是同一套语言（点读数 → 收窄列表）。
   */
  const [nearLimitOnly, setNearLimitOnly] = useState(false);
  const [keySort, setKeySort] = useState<'created' | 'lastUsed' | 'today' | 'name'>('created');
  const [formOpen, setFormOpen] = useState(false);
  const [issueDrawerOpen, setIssueDrawerOpen] = useState(false);
  /*
   * 签发表单的工具白名单（.mcp-check-grid，clamp 420/52vh/720 内滚）的「显示全部 /
   * 收起」出口（2026-11-22 W-A1，同 resourcesExpanded/clientExpanded 两态范式）：
   * 白名单几十项时「有没有漏勾某工具」答不上来——出口给全量视野，clamp 不动
   * （client-grid 裁决：展开后内滚条自然变短）。会话态不落盘；表单开关（formOpen）
   * 变化时回默认收起——下次签发不残留上次的展开量。
   */
  const ALLOWED_TOOLS_REVEAL_STEP = 12;
  const [allowedToolsExpanded, setAllowedToolsExpanded] = useState(false);
  useEffect(() => {
    setAllowedToolsExpanded(false);
  }, [formOpen]);
  const [editingId, setEditingId] = useState<string | null>(null);
  /** 以哪把 key 为模板打开的签发表单（空 = 不是模板签发）。 */
  const [templateFrom, setTemplateFrom] = useState('');
  const [draft, setDraft] = useState<KeyDraft>(EMPTY_DRAFT);
  const [submitting, setSubmitting] = useState(false);
  /**
   * 口径试算（2026-11-21 K7）：签发表单「字段级收窄」区里的对照面板数据。
   *
   * <p>试算是**按需拉取**（点「试算」按钮才发请求）：收窄配置是低频高级面，
   * 挂在表单每次 draft 变化上自动重拉，只会让「填个名字都打一次接口」。
   * preview=null 表示从未试算（面板不渲染）；error 用文案（页面自己拥有失败呈现）。
   */
  const [scopePreviewData, setScopePreviewData] = useState<McpScopePreview | null>(null);
  const [scopePreviewLoading, setScopePreviewLoading] = useState(false);
  const [scopePreviewError, setScopePreviewError] = useState('');
  // keyId 是五项草稿之一：初值从草稿播种（空串 = 全部 key），刷新后 key 作用域也回来
  const [selectedKeyId, setSelectedKeyId] = useState<string | null>(callFiltersDraft.value.keyId || null);
  const [inspectorTab, setInspectorTab] = useState<'summary' | 'scope' | 'calls' | 'log'>('summary');
  /**
   * 05 审计表排序态：三态循环 升 → 降 → 默认序（数据面返回序，即时间倒序的存储顺序）。
   *
   * <p>「再点回默认」而不是停在降序——默认序是数据面返回序，「找回去」不能靠再点两下
   * （对齐 R60 配置中心 nextListSort 的既有循环语言）。
   *
   * <p>初值从 mcp.calls.filters 草稿播种并经 normalizeAuditSort 消毒——旧载荷没有
   * sort 字段，直接当 null 默认序。声明放在这里（而不是 05 渲染段）是因为草稿回写
   * effect 要读它：块级作用域下「先用后声明」是 TS 错误。
   */
  const [callSort, setCallSort] = useState<{ by: AuditSortBy; dir: 'asc' | 'desc' } | null>(
    () => normalizeAuditSort(callFiltersDraft.value.sort),
  );
  /* 草稿回写（2026-11-19）：五项任何一变就打包写回同一个 scope。挂载首帧的回声
     （播种值原样写回）由 hook 的回声守卫吸收——否则 StrictMode 双跑 effect 会把
     「已恢复」徽标当场抹掉。五项复位成默认时深比较相等 → hook 等价清除，不留陈稿。 */
  // 2026-11-19 R52：setValue 在 useScopedDraft 内是 useCallback（依赖恒定）的稳定
  // 引用，而 callFiltersDraft 对象每渲染新建——提为局部 const 后 exhaustive-deps
  // 只要求该 const，不再要求整个对象，effect 触发条件不变。
  const saveCallFiltersDraft = callFiltersDraft.setValue;
  useEffect(() => {
    saveCallFiltersDraft({
      keyword: callKeyword,
      window: callWindow,
      status: callStatus,
      minMs: callMinMs,
      keyId: selectedKeyId ?? '',
      // 排序是同一份现场的一部分（2026-11-19 列头排序刀并入本 scope，不新开草稿键）
      sort: callSort,
    });
  }, [callKeyword, callWindow, callStatus, callMinMs, selectedKeyId, callSort, saveCallFiltersDraft]);

  // ── 一次性明文弹窗（三铁律见 JSX） ────────────────────────────────────────
  const [secretModal, setSecretModal] = useState<{ key: McpKeyRecord; secret: string; rotated: boolean } | null>(null);
  const [secretConfigOpen, setSecretConfigOpen] = useState(false);
  const secretRef = useRef<HTMLElement | null>(null);
  /** 签发/编辑表单的容器与名称输入：打开时滚入视口并聚焦（606px 宿主内高下需要）。 */
  const formRef = useRef<HTMLElement | null>(null);
  const formNameRef = useRef<InputRef | null>(null);

  // ── 体检 ────────────────────────────────────────────────────────────────
  const [doctorRunning, setDoctorRunning] = useState(false);
  const [doctorReport, setDoctorReport] = useState<DoctorReport | null>(null);
  /** 本次体检的输入：JSON 里要带上下文快照，「哪项不合格」离开「哪个端点」就读不懂。 */
  const [doctorInput, setDoctorInput] = useState<DoctorInput | null>(null);
  /** 体检结果区块：出结果后滚到可见（606 宿主高度下它落在按钮下方，不滚就看不见）。 */
  const doctorRef = useRef<HTMLDivElement | null>(null);
  /*
   * 2026-11-19 R40：liveCall 粘贴回填。为什么需要：面板 7 项体检里 liveCall 是唯一
   * 恒 warn 的一项——面板不持明文 key 发不出真实请求，而 CLI probe 的输出原来也
   * 回不到面板，这项永远停在「待人工验证」，5/7 项就绪的最后一环闭不上。
   * 安全红线：这里只有**输出**粘贴框，没有任何密钥输入——面板永不持明文的既定设计不破，
   * 边界 = 只吃结果不吃密钥（解析认不出的文本一律拒绝，见 confirmProbePaste）。
   */
  const [probePasteOpen, setProbePasteOpen] = useState(false);
  const [probeDraft, setProbeDraft] = useState('');
  const [probePasteError, setProbePasteError] = useState<string | null>(null);
  /** 已确认的 probe 证据：注进 DoctorInput.liveCallEvidence；重跑体检也会带上，直到粘贴新结果。 */
  const [probeEvidence, setProbeEvidence] = useState<ProbeEvidence | null>(null);

  // ─────────────────────────── 数据加载 ───────────────────────────────────

  /*
   * 陈旧响应守卫（2026-11-24）：**页面所有请求都要能被后来的请求顶替**。
   *
   * <p>为什么必须有：审计页在两个 key 之间快速切换时，先发的那次更慢——
   * 晚到的旧响应会把**新 key 的调用记录**覆盖成**旧 key 的**。数据会「串号」，
   * 而且看起来完全正常（有行、有数据、不报错），是比白屏更难发现的一类缺陷。
   * 做法：每次请求领一个单调序号，落地前比对；不等于当前序号就整段丢弃（含 loading 位）。
   */
  const overviewSeqRef = useRef(0);
  const keysSeqRef = useRef(0);
  const callsSeqRef = useRef(0);

  const loadOverview = useCallback(async () => {
    const seq = ++overviewSeqRef.current;
    setOverviewLoading(true);
    setOverviewFailed(null);
    setOverviewDenied(false);
    setOverviewDisabled(false);
    try {
      const next = await queryClient.fetchQuery({ ...mcpOverviewQueryOptions(), staleTime: 0 });
      if (seq !== overviewSeqRef.current) return;
      setOverview(next);
    } catch (error) {
      if (seq !== overviewSeqRef.current) return;
      // 失败绝不落成空面板：空面板会被读成「没有工具 / 没有 key」
      setOverview(null);
      setOverviewFailed(errorText(error, '接口未返回可解析的 MCP 配置'));
      setOverviewDenied(isPermissionDenied(error));
      setOverviewDisabled(isFeatureDisabled(error));
    } finally {
      if (seq === overviewSeqRef.current) {
        setOverviewLoading(false);
      }
    }
  }, [queryClient]);

  const loadKeys = useCallback(async () => {
    const seq = ++keysSeqRef.current;
    setKeysLoading(true);
    setKeysFailed(null);
    setKeysDenied(false);
    setKeysDisabled(false);
    try {
      const envelope = await queryClient.fetchQuery({ ...mcpKeysQueryOptions(), staleTime: 0 });
      if (seq !== keysSeqRef.current) return;
      setKeys(envelope.keys);
      setCaller(envelope.caller);
      setLimits(envelope.limits);
      setAvailableTools(envelope.availableTools);
      setAuditRetentionDays(envelope.auditRetentionDays);
      // 只在**选中的 key 已不在台账**时复位；无选中（全部 key）必须保持——若在这里
      // 回落到 keys[0]，每次台账刷新都会把审计页的「全部 key」静默收窄成第一把 key，
      // 清空筛选后 100ms 内又被拉回去（2026-11-25 实测，草稿也被改写）。
      setSelectedKeyId((current) => (current && envelope.keys.some((k) => k.id === current)
        ? current
        : null));
    } catch (error) {
      if (seq !== keysSeqRef.current) return;
      setKeys([]);
      setKeysFailed(errorText(error, '密钥台账未加载'));
      setKeysDenied(isPermissionDenied(error));
      setKeysDisabled(isFeatureDisabled(error));
    } finally {
      if (seq === keysSeqRef.current) {
        setKeysLoading(false);
      }
    }
  }, [queryClient]);

  // 2026-11-19 R52：自「渲染：05 调用审计」段上移——exportCalls 的依赖数组同步
  // 读它，定义在后段会 TDZ（tsc TS2448 拦截）；纯派生表达式，上移无副作用。
  // 按 key 收窄也是「筛选」：漏了它，只按 key 过滤时连「清空筛选」入口都没有，
  // 用户被卡在一把 key 的留档里还以为看的是全量。
  const callFilterActive = callKeyword.trim() !== '' || callWindow !== 'all' || callStatus !== 'all'
    || callMinMs > 0 || Boolean(selectedKeyId);

  const pollCallsQuery = useQuery({
    ...mcpCallsQueryOptions({
      ...(selectedKeyId ? { keyId: selectedKeyId } : {}),
      limit: CALLS_PAGE_SIZE,
      ...(callKeyword.trim() ? { keyword: callKeyword } : {}),
      ...(callWindow !== 'all' ? { window: callWindow } : {}),
      ...(callStatus !== 'all' ? { status: callStatus } : {}),
      ...(callMinMs > 0 ? { minMs: callMinMs } : {}),
    }),
    enabled: active && liveEnabled && activeTab === 'audit' && canView,
    refetchInterval: active && liveEnabled && activeTab === 'audit' && canView ? 10_000 : false,
    refetchIntervalInBackground: false,
    staleTime: 0,
  });

  useEffect(() => {
    if (!pollCallsQuery.data) {
      return;
    }
    const envelope = pollCallsQuery.data;
    setCalls(envelope.calls);
    setCallsScanned(envelope.scanned ?? envelope.calls.length);
    setCallsSource(envelope.source);
    setCallsRetentionDays(envelope.retentionDays);
    setCallsTruncated(Boolean(envelope.truncated));
    setCallsLimit(envelope.limit ?? null);
    setCallsByKey(envelope.byKey ?? []);
    setCallsByTool(envelope.byTool ?? []);
    setCallsByHour(envelope.byHour ?? []);
    setCallsLoaded(true);
    setCallsFailed(null);
    setCallsDenied(false);
    setCallsDisabled(false);
  }, [pollCallsQuery.data, pollCallsQuery.dataUpdatedAt]);

  useEffect(() => {
    if (!pollCallsQuery.errorUpdatedAt || !pollCallsQuery.error) {
      return;
    }
    setCallsFailed(errorText(pollCallsQuery.error, '调用留档未加载'));
    setCallsDenied(isPermissionDenied(pollCallsQuery.error));
    setCallsDisabled(isFeatureDisabled(pollCallsQuery.error));
  }, [pollCallsQuery.error, pollCallsQuery.errorUpdatedAt]);

  const loadCalls = useCallback(async (keyId?: string) => {
    const seq = ++callsSeqRef.current;
    setCallsLoading(true);
    setCallsFailed(null);
    setCallsDenied(false);
    setCallsDisabled(false);
    try {
      // 筛选随请求下发：一页 500 行带 UA/IP 接近 800KB，被筛掉的行不该占带宽
      const params = {
        ...(keyId ? { keyId } : {}),
        limit: CALLS_PAGE_SIZE,
        ...(callKeyword.trim() ? { keyword: callKeyword } : {}),
        ...(callWindow !== 'all' ? { window: callWindow } : {}),
        ...(callStatus !== 'all' ? { status: callStatus } : {}),
        ...(callMinMs > 0 ? { minMs: callMinMs } : {}),
      };
      const envelope = await listMcpKeyCalls(params);
      if (seq !== callsSeqRef.current) return;
      queryClient.setQueryData(mcpCallsQueryOptions(params).queryKey, envelope);
      setCalls(envelope.calls);
      setCallsScanned(envelope.scanned ?? envelope.calls.length);
      setCallsSource(envelope.source);
      setCallsRetentionDays(envelope.retentionDays);
      // 后端默认 limit 500、上限 2000，且会用 truncated 如实标注是否被截断。
      // 过去面板拿 count 直接渲染成「共 N 条」——5000 条的账本会被说成「共 500 条」。
      setCallsTruncated(Boolean(envelope.truncated));
      setCallsLimit(envelope.limit ?? null);
      setCallsByKey(envelope.byKey ?? []);
      setCallsByTool(envelope.byTool ?? []);
      setCallsByHour(envelope.byHour ?? []);
      // 2026-11-19：setCallsLoaded(true) 原来写在 finally 里——**失败也算「加载过」**，
      // 于是页面上同时出现「0 调用」和「调用留档未加载」，读的人先看到 0 就下结论了。
      // 「已加载」只表示**真的取到了**；失败由 callsFailed / callsLoading 表达。
      setCallsLoaded(true);
    } catch (error) {
      if (seq !== callsSeqRef.current) return;
      setCalls([]);
      setCallsFailed(errorText(error, '调用留档未加载'));
      setCallsDenied(isPermissionDenied(error));
      setCallsDisabled(isFeatureDisabled(error));
    } finally {
      if (seq === callsSeqRef.current) {
        setCallsLoading(false);
      }
    }
  }, [callKeyword, callWindow, callStatus, callMinMs, queryClient]);

  /**
   * 筛选变化即重拉。
   *
   * <p>筛选下推到服务端之后，「改了下拉框却不重新请求」会留下上一份筛选的数据——
   * 界面与筛选条件不一致，比慢一点糟得多。关键字按 300ms 防抖：逐字敲不该逐字打请求。
   */
  // 2026-11-19 R52：callsLoaded 是「预取完成」门槛而非重拉触发源——若列入依赖，
  // 预取成功（false→true）的那一拍会立刻多拉一次（刚拉完就重拉）。改经 ref 读取，
  // 门槛语义不变也不触发本 effect；loadCalls 引用恰由四项筛选取代（其 identity
  // 只随 callKeyword/callWindow/callStatus/callMinMs 变化），行为与原四项等价。
  const callsLoadedRef = useRef(callsLoaded);
  callsLoadedRef.current = callsLoaded;
  useEffect(() => {
    if (!callsLoadedRef.current) {
      return undefined;
    }
    const timer = window.setTimeout(() => {
      void loadCalls(selectedKeyId ?? undefined);
    }, 300);
    return () => window.clearTimeout(timer);
    // 2026-11-18 实测：**必须**把 selectedKeyId 算进来。之前只跟筛选三件套，
    // 首次挂载时 selectedKeyId 还是 null（keys 尚未回到），这次重拉就用「全部 key」
    // 覆盖了随后按选中 key 取回的数据——下拉显示 cursor-readonly、表格却是全部 key 的行，
    // 而两者都「看起来正常」。是「复制摘要」把筛选写成 key=cursor-readonly、
    // 表格却列出两个 key 才暴露出来。
  }, [loadCalls, selectedKeyId]);

  /**
   * 加载更早的留档（服务端 offset）。
   *
   * <p>没有这个动作时，截断提示只能建议「收窄筛选」——用户想看的恰恰是被截掉的那部分。
   * 追加而不是替换：筛选与分页都基于已加载的窗口，替换会让上一屏凭空消失。
   */
  const loadMoreCalls = useCallback(async () => {
    setCallsLoadingMore(true);
    try {
      const envelope = await listMcpKeyCalls({
        limit: CALLS_PAGE_SIZE,
        offset: calls.length,
        ...(selectedKeyId ? { keyId: selectedKeyId } : {}),
        ...(callKeyword.trim() ? { keyword: callKeyword } : {}),
        ...(callWindow !== 'all' ? { window: callWindow } : {}),
        ...(callStatus !== 'all' ? { status: callStatus } : {}),
        ...(callMinMs > 0 ? { minMs: callMinMs } : {}),
      });
      if (envelope.calls.length > 0) {
        // 按 at + requestId 去重：offset 分页在并发写入时可能返回与上一页重叠的行
        setCalls((previous) => {
          const seen = new Set(previous.map((call) => `${call.at}-${call.requestId ?? ''}`));
          const merged = [...previous];
          for (const call of envelope.calls) {
            const key = `${call.at}-${call.requestId ?? ''}`;
            if (!seen.has(key)) {
              seen.add(key);
              merged.push(call);
            }
          }
          return merged;
        });
      }
      setCallsTruncated(Boolean(envelope.truncated));
      setCallsLimit(envelope.limit ?? null);
      setCallsByKey(envelope.byKey ?? []);
    } catch (error) {
      // 2026-11-19 R33：迁 notify；error 档落 warning（单源无 error 语气档，R23a 同口径）
      notify(errorText(error, '更早的留档未加载'), { tone: 'error' });
    } finally {
      setCallsLoadingMore(false);
    }
    // 2026-11-19 R52：补全四项筛选依赖——offset 追加请求与 loadCalls 同口径下发
    // 筛选，此前闭包捕获旧值会按过期条件拉取；该回调只进 onClick，无下游 hook 连带。
  }, [calls.length, selectedKeyId, callKeyword, callWindow, callStatus, callMinMs]);

  /** 导出进行中（防连点：导出的响应体是全量留档，重复点会白拉几次）。 */
  const [exportingCalls, setExportingCalls] = useState(false);

  /**
   * 导出当前 key 范围的调用留档（CSV）。
   *
   * <p>走后端渲染而不是前端拼：面板只加载窗口内留档，前端拼只能导出「已加载的部分」。
   * 文件名带 UTC 时间戳，便于归档时区分批次。
   */
  const exportCalls = useCallback(async (format: 'detail' | 'summary' = 'detail') => {
    setExportingCalls(true);
    try {
      // 把面板当前筛选一并传过去：导出的就是「你眼前这一屏」的规则，
      // 而不是「整段账自己回 Excel 再筛一遍」。
      const csv = await exportMcpCallsCsv({
        ...(selectedKeyId ? { keyId: selectedKeyId } : {}),
        // 面板支持「加载更多」（每页 500，服务端上限 2000）：不传 limit 的话
        // 服务端按默认 500 导——眼前 1500 行、导出 500 行，且不报错。
        // 传「已加载条数」才能保证导出覆盖你看到的那一批。
        ...(calls.length > 0 ? { limit: Math.min(EXPORT_MAX_LIMIT, calls.length) } : {}),
        ...(callKeyword.trim() ? { keyword: callKeyword } : {}),
        ...(callWindow !== 'all' ? { window: callWindow } : {}),
        ...(callStatus !== 'all' ? { status: callStatus } : {}),
        ...(callMinMs > 0 ? { minMs: callMinMs } : {}),
        ...(format === 'summary' ? { format } : {}),
      });
      if (!csv) {
        // 2026-11-19 R33：迁 notify（文案不变）——此处无行内承载，toast 是唯一反馈
        notify('没有可导出的留档', { tone: 'warning' });
        return;
      }
      const stamp = exportDateStamp().replace(/-/g, '') + '-' + formatClock(Date.now()).replace(/:/g, '');
      const prefix = format === 'summary' ? 'mcp-summary' : 'mcp-calls';
      // 文件名带上筛选条件：归档时不必靠记忆去认「这是哪一批」。
      // 关键字只留标记不留原值——它可能含路径/引号等不适合进文件名的字符，
      // 而文件名里的非法字符在部分系统上会让保存直接失败。
      const filterTag = [
        callStatus !== 'all' ? callStatus : '',
        callMinMs > 0 ? `ge${callMinMs}ms` : '',
        callWindow !== 'all' ? callWindow : '',
        callKeyword.trim() ? 'kw' : '',
      ].filter(Boolean).join('-');
      const suffix = filterTag ? `-${filterTag}` : '';
      downloadText(`${prefix}-${stamp}${suffix}.csv`, csv, 'text/csv;charset=utf-8');
      // 条数从 CSV 里数（表头之外的非空行），不猜后端夹取结果：
      // 说「已导出 N 条」就必须真的是 N 条。
      const rows = csv.split('\r\n').filter((line, index) => index > 0 && line.trim() !== '').length;
      if (format === 'summary') {
        notify(`已导出汇总 ${rows} 行（按 key / 工具 / 小时）`, { tone: 'success' });
        return;
      }
      // 导出上限与面板加载上限同为 2000：顶到上限时必须说明「还有更多」，
      // 否则这句话会被读成「全部就这些」（§11 第 3 条：截断要说可能还有更多）。
      const capped = calls.length >= EXPORT_MAX_LIMIT;
      const capNote = capped ? `；已达 ${EXPORT_MAX_LIMIT} 条上限，更早的留档未包含` : '';
      notify(
        callFilterActive
          ? `已导出当前筛选结果 ${rows} 条（与面板同口径）${capNote}`
          : `已导出最近 ${rows} 条（与面板同口径）${capNote}`,
        { tone: 'success' },
      );
    } catch (error) {
      notify(errorText(error, '导出失败'), { tone: 'error' });
    } finally {
      setExportingCalls(false);
    }
    // 2026-11-19 R52：补全 calls.length（导出 limit 按已加载条数封顶）与
    // callFilterActive（成功文案分「当前筛选/最近」口径）——此前闭包捕获旧值，
    // 加载更多后导出会按旧条数截断；该回调只进菜单 action，无下游 hook 连带。
  }, [selectedKeyId, callKeyword, callWindow, callStatus, callMinMs, callFilterActive, calls.length]);

  useEffect(() => {
    if (!canView) {
      return;
    }
    void loadOverview();
    void loadKeys();
    // 留档预取一次：信号链的「留档」节点是页面抬头的事实之一，等用户点开 05
    // 才去读会让它长期停在「读取中」，也让「首次调用有留档」这一步永远算不出来。
    void loadCalls(selectedKeyId ?? undefined);
    // 2026-11-19：**这里原来依赖 loadCalls**——它是 useCallback，identity 随 callKeyword 变，
    // 于是每敲一个字符就重拉一次 overview + keys + calls（实测 6 次击键 = 25 个请求），
    // 下面那条 300ms 防抖被彻底架空。预取只应在「进页面」和「换 key」时发生。
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [canView, selectedKeyId]);

  // 审计面按需拉：进入 05 或 Inspector 的「调用」时才发一次请求。
  useEffect(() => {
    if (!canView) {
      return;
    }
    if (activeTab === 'audit' || (activeTab === 'keys' && inspectorTab === 'calls')) {
      // 必须带作用域：裸调用会拉「全部 key」，而下拉框显示的是某一把——
      // 「下拉 cursor-readonly、表格却是全部 key」两者都看起来正常，不会报错。
      void loadCalls(selectedKeyId ?? undefined);
    }
    // 同上：进入 05 / 切到「调用」页签才该拉一次；筛选变化由上面那条 300ms 防抖负责。
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [canView, activeTab, inspectorTab, selectedKeyId]);

  // ─────────────────────────── 复制 / 下载 ─────────────────────────────────

  /** 明文全选：复制失败时的确定性逃生——用户直接 Ctrl+C。 */
  const selectSecretText = useCallback(() => {
    const node = secretRef.current;
    if (!node) {
      return;
    }
    const selection = window.getSelection();
    if (!selection) {
      return;
    }
    const range = document.createRange();
    range.selectNodeContents(node);
    selection.removeAllRanges();
    selection.addRange(range);
  }, []);

  const copySecret = useCallback(async (secret: string) => {
    const result = await copyWithToast(secret, '完整 key', { preview: false });
    if (!result.ok) {
      selectSecretText();
    }
  }, [selectSecretText]);

  const downloadEnv = useCallback((key: McpKeyRecord, secret: string) => {
    const env = [
      `# ${key.name} · 角色 ${key.role} · 前缀 ${key.prefix}`,
      `INFRA_MCP_URL=${endpointUrl}`,
      `INFRA_MCP_TOKEN=${secret}`,
      '',
    ].join('\n');
    downloadText(`mcp-${key.name || key.id}.env`, env, 'text/plain;charset=utf-8');
  }, [endpointUrl]);

  // ─────────────────────────── 派生数据 ───────────────────────────────────

  const tools: McpToolRow[] = useMemo(() => overview?.tools ?? [], [overview]);

  /*
   * 2026-11-20 签发默认档读后端：宿主 infrastructure.mcp.default-credential-scope 可把
   * 签发表单的默认档从 full 收紧（overview 端点随总览回 defaultCredentialScope，wire 名
   * 如 'endpoint-account'）。三道回落：字段缺失（旧后端不回）/ 请求失败（overview=null）/
   * 值不在四档——一律 'full'，与后端对缺省 key 的解释同口径，坏值绝不拦签发表单。
   * 字段是新加的可选项（类型在 McpOverview 之外），这里窄化读取，不改 api/mcp.ts。
   */
  const defaultCredentialScope = useMemo(() => {
    const raw = (overview as { defaultCredentialScope?: unknown } | null)?.defaultCredentialScope;
    const matched = typeof raw === 'string'
      ? CREDENTIAL_SCOPES.find((scope) => scope.value === raw)
      : undefined;
    return matched ? matched.value : 'full';
  }, [overview]);

  /**
   * 资源面 / 模板面 / 提示词面（P3）。
   *
   * <p>三者的空数组与 `undefined` 必须分开：`undefined` = 这次没读到（功能未开或没权限），
   * 空数组 = 真的一个都没有。页面据此显示「—」还是「0」，不能把两者混成一句话。
   */
  const resources = useMemo(() => overview?.resources ?? [], [overview]);
  const resourceTemplates = useMemo(() => overview?.resourceTemplates ?? [], [overview]);
  const prompts = useMemo(() => overview?.prompts ?? [], [overview]);

  const writeActionCount = useMemo(
    () => tools.reduce((sum, tool) => sum + tool.actionPolicy.filter((p) => p.write).length, 0),
    [tools],
  );
  const actionCount = useMemo(
    () => tools.reduce((sum, tool) => sum + tool.actionPolicy.length, 0),
    [tools],
  );

  const filteredTools = useMemo(() => {
    const kw = toolKeyword.trim().toLowerCase();
    return tools
      .filter((tool) => {
        if (toolFilter === 'readonly') {
          return tool.readOnly;
        }
        if (toolFilter === 'write') {
          return tool.actionPolicy.some((p) => p.write);
        }
        return true;
      })
      .filter((tool) => {
        if (!kw) {
          return true;
        }
        return tool.name.toLowerCase().includes(kw)
          || tool.actionPolicy.some((p) => p.action.toLowerCase().includes(kw));
      });
  }, [tools, toolKeyword, toolFilter]);

  /** 标题里的数字要跟着筛选走：否则「5 组 · 13 动作」下面只列 1 行，读者不知道谁对。 */
  const toolFilterActive = toolKeyword.trim().length > 0 || toolFilter !== 'all';
  /** 细粒度视图的行集（一动作一行）：分批切的是它，revealed 数才有正确的「还有 N 个」。 */
  const toolActionRows = useMemo(
    () => filteredTools.flatMap((tool) => tool.actionPolicy.map((policy) => ({ tool, policy }))),
    [filteredTools],
  );
  const filteredActionCount = useMemo(
    () => filteredTools.reduce((sum, tool) => sum + tool.actionPolicy.length, 0),
    [filteredTools],
  );

  const activeTool = useMemo(
    () => tools.find((tool) => tool.name === selectedTool) ?? filteredTools[0] ?? null,
    [tools, selectedTool, filteredTools],
  );

  /** 示例调用的动作：优先当前选中动作（细粒度视图点过就是它），否则该工具第一个动作。 */
  const sampleCall = useMemo(() => {
    const fallback = activeTool?.actionPolicy[0]?.action ?? 'list';
    const picked = selectedAction && activeTool?.actionPolicy.some((p) => p.action === selectedAction)
      ? selectedAction
      : fallback;
    return {
      jsonrpc: '2.0',
      id: 1,
      method: 'tools/call',
      params: { name: activeTool?.name ?? 'infra_connections', arguments: { action: picked } },
    };
  }, [activeTool, selectedAction]);

  /*
   * 2026-11-21 W6 批2：重放命令（带参重放的出口）。参数框内容是合法 JSON 对象时，
   * 生成「可复制的 curl」——本页不发请求（文件头「为什么砍掉工具试跑」的既定裁决），
   * 命令复制后在终端执行，试错留档由审计如实记录。非法 JSON / 非对象（数组、裸值）
   * 返回 null：表单落行内错误而不是替用户猜一个形状。
   * 参数重序列化为压缩单行：TextArea 里的换行缩进进 -d 参数会把命令折成多段。
   */
  const replayCommand = useMemo(() => {
    if (replayArgs === null || !activeTool) {
      return null;
    }
    try {
      const parsed: unknown = JSON.parse(replayArgs);
      if (typeof parsed !== 'object' || parsed === null || Array.isArray(parsed)) {
        return null;
      }
      // -d '...' 是 shell 单引号串：值里的 '（O'Brien 这类）会提前闭合引号串，
      // 轻则命令折断、重则拼接注入。先按 POSIX 惯例转成 '\''（闭引号+转义引号+重开）
      // 再拼。endpointUrl 在引号串外且由 origin+path 拼成，无单引号，不在此列。
      const argumentsJson = JSON.stringify(parsed).replaceAll("'", "'\\''");
      return 'curl -s -X POST -H "Authorization: Bearer $INFRA_MCP_TOKEN" -H "Content-Type: application/json" '
        + `-H "Accept: application/json, text/event-stream" -d '{"jsonrpc":"2.0","id":1,"method":"tools/call",`
        + `"params":{"name":"${activeTool.name}","arguments":${argumentsJson}}}' ${endpointUrl}`;
    } catch {
      return null;
    }
  }, [replayArgs, activeTool, endpointUrl]);

  /*
   * 2026-11-20 inputSchema 消费（前端半）：字段未到时返回空数组、整块不渲染
   * （后端透传另批上线，缺省不是错误）。形状宽松：schema 只承诺是对象，
   * 这里只读 properties / required 两个约定键，逐项消毒（type/description
   * 不是 string 就落「—」/空串——手改数据造出的怪形状不该撑破表格）。
   */
  const inputSchemaProps = useMemo<InputSchemaPropRow[]>(() => {
    const schema = activeTool?.inputSchema;
    if (!schema || typeof schema !== 'object') {
      return [];
    }
    const properties = (schema as { properties?: unknown }).properties;
    if (!properties || typeof properties !== 'object' || Array.isArray(properties)) {
      return [];
    }
    const required = Array.isArray((schema as { required?: unknown }).required)
      ? (schema as { required: unknown[] }).required
      : [];
    return Object.entries(properties as Record<string, { type?: unknown; description?: unknown }>).map(([name, def]) => ({
      name,
      type: typeof def?.type === 'string' ? def.type : '—',
      description: typeof def?.description === 'string' ? def.description : '',
      required: required.includes(name),
    }));
  }, [activeTool]);

  const loadUsageTrend = useCallback(async (targetKeyId?: string | null) => {
    setUsageTrendLoading(true);
    try {
      const data = await queryClient.fetchQuery({
        ...mcpUsageQueryOptions(targetKeyId),
        staleTime: 0,
      });
      setUsageTrend(data);
    } catch {
      // PG 趋势接口失败时静默回退到本地 dailyCounts 兜底，不阻断页面
    } finally {
      setUsageTrendLoading(false);
    }
  }, [queryClient]);

  useEffect(() => {
    if (!canView) {
      return;
    }
    void loadUsageTrend(selectedKeyId);
  }, [canView, selectedKeyId, loadUsageTrend]);

  const usageSeries = useMemo(() => {
    if (usageTrend && usageTrend.daily.length > 0) {
      return usageTrend.daily.map((item) => ({ day: item.date, count: item.count }));
    }
    const acc: Record<string, number> = {};
    const targetKeys = selectedKeyId ? keys.filter((k) => k.id === selectedKeyId) : keys;
    targetKeys.forEach((key) => {
      Object.entries(key.dailyCounts ?? {}).forEach(([day, count]) => {
        acc[day] = (acc[day] ?? 0) + Number(count ?? 0);
      });
    });
    return lastSevenUtcDays().map((day) => ({ day, count: acc[day] ?? 0 }));
  }, [usageTrend, keys, selectedKeyId]);
  const usageTotal = usageSeries.reduce((sum, item) => sum + item.count, 0);
  const usagePeak = usageSeries.reduce((max, item) => Math.max(max, item.count), 0);

  const filteredKeys = useMemo(() => {
    const kw = keyKeyword.trim().toLowerCase();
    const rows = keys.filter((key) => {
      if (keyStatusFilter === 'active') {
        return key.enabled && !key.revoked && !key.expired;
      }
      if (keyStatusFilter === 'revoked') {
        return key.revoked || !key.enabled;
      }
      return true;
    }).filter((key) => !nearLimitOnly
      || asPercent(key.todayCount ?? 0, key.dailyQuota) >= 80
      || asPercent(key.monthCount ?? 0, key.monthlyQuota) >= 80)
      .filter((key) => !kw
      || key.name.toLowerCase().includes(kw)
      || key.prefix.toLowerCase().includes(kw)
      || key.owner.toLowerCase().includes(kw));
    const sorted = [...rows];
    sorted.sort((left, right) => {
      if (keySort === 'name') {
        return left.name.localeCompare(right.name);
      }
      if (keySort === 'today') {
        return (right.todayCount ?? 0) - (left.todayCount ?? 0);
      }
      if (keySort === 'lastUsed') {
        return (right.lastUsedAt ?? 0) - (left.lastUsedAt ?? 0);
      }
      return (right.createdAt ?? 0) - (left.createdAt ?? 0);
    });
    return sorted;
  }, [keys, keyKeyword, keyStatusFilter, keySort, nearLimitOnly]);

  const activeKey = useMemo(
    () => keys.find((key) => key.id === selectedKeyId) ?? null,
    [keys, selectedKeyId],
  );

  const activeCap: McpRoleCap | null = useMemo(() => {
    const role = draft.role || caller?.role || 'OPERATOR';
    return limits.roleCaps?.[role] ?? null;
  }, [draft.role, caller, limits]);

  const kpi = useMemo(() => {
    const active = keys.filter((k) => k.enabled && !k.revoked && !k.expired);
    const today = keys.reduce((sum, key) => sum + (key.todayCount ?? 0), 0);
    const month = keys.reduce((sum, key) => sum + (key.monthCount ?? 0), 0);
    const nearLimit = keys.filter((key) => asPercent(key.todayCount ?? 0, key.dailyQuota) >= 80
      || asPercent(key.monthCount ?? 0, key.monthlyQuota) >= 80).length;
    return { total: keys.length, active: active.length, today, month, nearLimit };
  }, [keys]);

  const healthSteps = useMemo(() => ([
    {
      no: '01',
      label: '端点可发现',
      done: Boolean(overview?.enabled),
      hint: overview?.enabled ? `${overview?.transport ?? 'streamable-http'} · ${overview?.protocolVersion ?? '—'}` : '宿主未开启 MCP 端点',
      action: '看总览',
      tab: 'overview' as WorkbenchKey,
    },
    {
      no: '02',
      label: '凭证已签发',
      done: keys.length > 0,
      hint: keys.length ? `台账 ${keys.length} 把` : '台账为空：任何请求都会 401（fail-closed）',
      action: canIssue ? '签发密钥' : '看密钥',
      tab: 'keys' as WorkbenchKey,
    },
    {
      no: '03',
      label: '客户端配置已复制',
      done: copiedClientConfig,
      hint: copiedClientConfig ? `已复制 ${copiedClientName ?? '配置'}，粘到它里面后重启` : '去 03 选一个客户端复制配置',
      action: '客户端接入',
      tab: 'clients' as WorkbenchKey,
    },
    {
      no: '04',
      label: '首次调用有留档',
      done: calls.length > 0,
      hint: !callsLoaded
        ? '正在读取留档…'
        : calls.length
          ? `最近 ${calls.length} 条`
          : '还没有调用留档：任一客户端调一次就会出现（保留 30 天）',
      action: '调用审计',
      tab: 'audit' as WorkbenchKey,
    },
  ]), [overview, keys.length, copiedClientConfig, copiedClientName, calls.length, callsLoaded, canIssue]);

  const readyCount = healthSteps.filter((step) => step.done).length;

  const signalNodes: SignalNode[] = useMemo(() => ([
    {
      key: 'client',
      label: '客户端',
      main: `${CLIENT_COUNT} 家可选`,
      sub: CLIENTS.find((c) => c.id === selectedClient)?.name ?? '未选择',
      tab: 'clients',
    },
    {
      key: 'transport',
      label: '传输',
      main: 'Streamable HTTP',
      sub: `surface=${clientSurface}`,
      tab: 'overview',
    },
    {
      key: 'auth',
      label: '身份',
      main: keys[0]?.prefix ?? '未签发',
      sub: keys.length ? `${keys.length} 把 key · 当前 ${caller?.username ?? '—'}` : '还没有任何 key',
      tab: 'keys',
    },
    {
      key: 'scope',
      label: '范围',
      main: activeKey ? `${activeKey.allowedTools.length || tools.length} 工具 · ${activeKey.permissions.length} 权限` : `${tools.length} 工具 · ${actionCount} 动作`,
      sub: activeKey ? `该 key 的实际范围（${activeKey.role}）` : '全局工具面（未选 key）',
      tab: 'tools',
    },
    {
      key: 'audit',
      label: '留档',
      // 没读过之前显示「读取中…」：把「还没读」画成 `0 条` 会让运维以为客户端从没连上过
      // 三态：读取中 / 读不到 / 有数。原来只有前两态，「读不到」会被说成「读取中…」一直挂着。
    main: callsLoaded ? `${calls.length} 条` : (callsLoading ? '读取中…' : '读不到'),
      sub: `保留 ${callsRetentionDays} 天 · ${describeCallsSource(callsSource).label}`,
      tab: 'audit',
    },
  // 2026-11-19 R52：补 callsLoading——「留档」节点三态（读取中/读不到/有数）里的
  // 读取中态由它驱动，漏列时该态永不刷新（信号链一直显示旧口径）。
  ]), [selectedClient, clientSurface, keys, caller, activeKey, tools.length, actionCount, calls.length, callsLoaded, callsLoading, callsRetentionDays, callsSource]);

  const filteredClients = useMemo(() => {
    const kw = clientKeyword.trim().toLowerCase();
    return REAL_CLIENTS.filter((item) => {
      if (clientKindFilter !== 'all' && clientCategoryOf(item) !== clientKindFilter) {
        return false;
      }
      if (!kw) {
        return true;
      }
      return item.name.toLowerCase().includes(kw)
        || item.kind.toLowerCase().includes(kw)
        || item.id.toLowerCase().includes(kw);
    });
  }, [clientKeyword, clientKindFilter]);

  const client = REAL_CLIENTS.find((item) => item.id === selectedClient) ?? REAL_CLIENTS[0];

  /** 单源 33 家客户端配置（直接复用 mcp/clientTemplates.mjs，消除双源漂移与 JSON 注释 Bug）。 */
  const generatedClient = useMemo(() => {
    const secret = onboardingSecret || '<YOUR_MCP_TOKEN>';
    return generateClientConfig({
      clientId: client.id,
      endpointUrl,
      token: secret,
      authMode,
      surface: clientSurface,
    });
  }, [client.id, clientSurface, endpointUrl, onboardingSecret, authMode]);

  const clientConfig = useMemo(() => {
    if (client.snippet === 'none') {
      return '（这一项不产出接入片段——它是边界说明块，不是客户端）';
    }
    return generatedClient.content;
  }, [client.snippet, generatedClient.content]);

  const detectCommand = useMemo(
    () => `node mcp/infra-mcp-cli.mjs probe --url ${endpointUrl} --token <YOUR_MCP_TOKEN> --json`,
    [endpointUrl],
  );

  const verifyCommands = useMemo(() => ([
    {
      label: 'curl',
      code: `curl -s -H "Authorization: Bearer $INFRA_MCP_TOKEN" -H "Accept: application/json, text/event-stream" ${endpointUrl}`,
    },
    {
      label: 'probe',
      code: `node mcp/infra-mcp-cli.mjs probe --url ${endpointUrl} --token $INFRA_MCP_TOKEN --json`,
    },
    {
      label: 'stdio',
      code: `INFRA_MCP_URL=${endpointUrl} INFRA_MCP_TOKEN=$INFRA_MCP_TOKEN node mcp/infra-mcp-stdio.mjs`,
    },
    // 2026-11-22 W-A1：曝光端到端自检（mcp/verify-local-mcp.mjs，最强验证件原先只活在
    // 脚本目录里）——一条命令覆盖 probe + 临时 HOME 隔离的 install 落盘读回 + stdio 桥
    // 全链，比上面三条逐项拼装更接近「本机接入链路真的通」。--url/--token 形态与
    // probe 同构（端点实值 + 环境变量 token），用户无需学第二套参数。
    {
      label: 'e2e',
      code: `node mcp/verify-local-mcp.mjs --url ${endpointUrl} --token $INFRA_MCP_TOKEN`,
    },
  ]), [endpointUrl]);

  // ─────────────────────────── 动作 ───────────────────────────────────────

  /**
   * 表单打开后的「滚入视口 + 聚焦名称框」（三处开表单共用：空白签发 / 模板签发 / 为工具签发）。
   *
   * <p>宿主内高 606px 下，表单打开时落在折叠线以下（实测 formTop=465、表单高 306）——
   * 用户会以为「点了没反应」，所以必须滚。⚠ 不能用 scrollIntoView：stage 顶部有
   * **粘性表头**，直接滚会把名称/角色/配额压在表头下面（实测第一版就是这样，
   * 顶部 90px 被遮），按表头高度手动算偏移。
   */
  const revealIssueForm = useCallback(() => {
    window.requestAnimationFrame(() => {
      const form = formRef.current;
      const stage = form?.closest('.mcp-stage') as HTMLElement | null;
      if (form && stage) {
        const head = stage.querySelector('.mcp-stage-head');
        const headHeight = head instanceof HTMLElement ? head.offsetHeight : 0;
        const offset = form.getBoundingClientRect().top
          - stage.getBoundingClientRect().top
          + stage.scrollTop
          - headHeight
          - 8;
        stage.scrollTop = Math.max(0, offset);
      }
      formNameRef.current?.focus({ preventScroll: true });
    });
  }, []);

  const openIssueForm = useCallback(() => {
    setEditingId(null);
    setTemplateFrom('');
    setDraft({
      ...EMPTY_DRAFT,
      // 默认把全部工具勾上：白名单为空在后端等于「全部工具」，但面板显式勾选更能被读懂
      allowedTools: tools.map((tool) => tool.name),
      role: caller?.role ?? '',
      // 默认档读后端（宿主 default-credential-scope；缺失/失败回落 full——见派生注释）
      credentialScope: defaultCredentialScope,
    });
    setTempScopeApplied(false);
    setFormOpen(true);
    revealIssueForm();
  }, [tools, caller, defaultCredentialScope, revealIssueForm]);

  /**
 * 以某把 key 为模板**签发新的一把**。
 *
 * <p>2026-11-19 实测发现：这个按钮原来直接调 `openEditForm(activeKey)`——
 * 打开的是「编辑 [cursor-readonly]」，点保存会**改掉原来那把**，与按钮上写的「签发」相反。
 * 名称留空（模板继承的是配置，不是身份），其余配额/白名单/权限/期限全部继承。
 */
const openIssueFormFromTemplate = useCallback((key: McpKeyRecord) => {
  const remainingDays = key.expiresAt
    ? Math.max(1, Math.ceil((key.expiresAt - Date.now()) / 86_400_000))
    : 0;
  setEditingId(null);
  setTemplateFrom(key.name);
  setDraft({
    ...EMPTY_DRAFT,
    name: '',
    owner: key.owner,
    role: key.role,
    allowedTools: key.allowedTools ?? [],
    permissions: key.permissions ?? [],
    requestsPerMinute: key.requestsPerMinute,
    dailyQuota: key.dailyQuota,
    monthlyQuota: key.monthlyQuota,
    expiresInDays: remainingDays || EMPTY_DRAFT.expiresInDays,
    allowWrite: key.allowWrite === true,
    // 模板继承的是配置，凭据口径属于配置的一部分——受限口径的 key 签出的副本默认同样受限
    credentialScope: key.credentialScope ?? 'full',
    // 收窄配置同属「口径的一部分」：模板副本默认继承同等收窄（走归一收编大小写漂值）
    fieldAllowlist: normalizeFieldSelection(key.fieldAllowlist ?? []),
    namespaces: normalizeNamespaces(key.namespaces ?? []),
    environments: normalizeNamespaces(key.environments ?? []),
    // 按连接覆盖同判例（2026-11-21 波8）：模板副本继承同等覆盖（容错归一，脏条目丢弃）
    scopeOverrides: normalizeScopeOverrides(key.scopeOverrides ?? []),
  });
  setTempScopeApplied(false);
  setFormOpen(true);
  revealIssueForm();
}, [revealIssueForm]);

const openEditForm = useCallback((key: McpKeyRecord) => {
    // 台账只有绝对到期时间，没有「剩余天数」；编辑表单要的是天数，所以这里换算。
    // 不换算成 0（0 在语义上是「永不过期」）：那会让一把 30 天后到期的 key
    // 在编辑保存后变成永不过期，是一次静默的权限放大。
    const remainingDays = key.expiresAt
      ? Math.max(1, Math.ceil((key.expiresAt - Date.now()) / 86_400_000))
      : 0;
    setEditingId(key.id);
    setTemplateFrom('');
    setDraft({
      name: key.name,
      owner: key.owner,
      role: key.role,
      allowedTools: key.allowedTools ?? [],
      permissions: key.permissions ?? [],
    requestsPerMinute: key.requestsPerMinute,
    dailyQuota: key.dailyQuota,
    monthlyQuota: key.monthlyQuota,
    expiresInDays: remainingDays,
    allowWrite: key.allowWrite === true,
    // 编辑预填现口径：缺省（旧版 key 没这个字段）按 full 解释——与后端的解析口径一致
    credentialScope: key.credentialScope ?? 'full',
    // 收窄两维同理预填现值（归一防脏值进 checkbox；空=不限制，勾选组全不勾）
    fieldAllowlist: normalizeFieldSelection(key.fieldAllowlist ?? []),
    namespaces: normalizeNamespaces(key.namespaces ?? []),
    environments: normalizeNamespaces(key.environments ?? []),
    // 按连接覆盖（2026-11-21 波8）同理预填现值：wire 形容错归一为编辑器形状
    scopeOverrides: normalizeScopeOverrides(key.scopeOverrides ?? []),
  });
    setTempScopeApplied(false);
    setFormOpen(true);
  }, []);

  /*
   * 口径试算（2026-11-21 K7）：把表单当前的「口径四档 + 字段收窄 + ns 限定」组合
   * 发给 scope-preview，拿回**合成样例**的 before/after 对照。三个刻意决定：
   * ① 按需拉取（点按钮才发请求）——收窄是低频高级面，挂在 draft 变化上自动重拉
   *    会变成「填个名字都打一次接口」；
   * ② 失败留在面板内说原因（scopePreviewError），不弹全局 toast——与读接口同口径；
   * ③ 表单重开即作废旧试算（下方 formOpen effect）：换一把 key 编辑还显示上一把的
   *    对照，比没有对照更糟——那是张冠李戴的证据。
   * 2026-11-21 波8：覆盖条目一并进试算——样例连接带确定坐标（productType=MYSQL），
   * match 命中它时 connectionAfter 即收窄后口径（所见即所得）。
   */
  const runScopePreview = useCallback(async () => {
    setScopePreviewLoading(true);
    setScopePreviewError('');
    try {
      const data = await scopePreview({
        credentialScope: draft.credentialScope,
        ...scopePayloadForSubmit(draft.fieldAllowlist, draft.namespaces),
        ...(draft.environments.length ? { environments: draft.environments } : {}),
        ...scopeOverridesForSubmit(draft.scopeOverrides),
      });
      setScopePreviewData(data);
    } catch (error) {
      // 保留上一次成功结果吗？不——收窄配置已变而对照没跟上同样是误导，直接清。
      setScopePreviewData(null);
      setScopePreviewError(errorText(error, '试算未完成（scope-preview 不可用）'));
    } finally {
      setScopePreviewLoading(false);
    }
  }, [draft.credentialScope, draft.fieldAllowlist, draft.namespaces, draft.environments, draft.scopeOverrides]);

  /*
   * 2026-11-21 波8 任务3：临时口径快捷签发——一次点击同时落「窄口径 + 短命」：
   * ① 有效期预填 7 天（用现有 key 级 expiresInDays 机制表达，不动 schema——到期
   *    即整把 key 失效，不是第二套「口径到期」判定）；
   * ② 口径预填窄集：当前已勾的收窄集原样保留（预设选中的收窄集优先），未勾任何
   *    字段则套「仅连接串」预设；meta 档保持 meta（比连接串更窄，只收不放）；
   * ③ 挂 tempScopeApplied 让表单显示「N 天后自动失效，到期请重新签发」——把
   *    「短命」的后果在提交前说清楚，而不是签完才发现要重签。
   */
  const applyTempScope = useCallback(() => {
    const connOnly = SCOPE_PRESETS.find((preset) => preset.key === 'conn-only');
    setDraft((current) => ({
      ...current,
      expiresInDays: TEMP_SCOPE_DAYS,
      fieldAllowlist: current.credentialScope === 'meta'
        ? current.fieldAllowlist
        : (current.fieldAllowlist.length ? current.fieldAllowlist : (connOnly?.fieldAllowlist ?? [])),
    }));
    setTempScopeApplied(true);
  }, []);

  // 表单每次打开都从零开始试算（四个签发入口共用：空白/定向/模板/编辑）。
  useEffect(() => {
    if (formOpen) {
      setScopePreviewData(null);
      setScopePreviewError('');
    }
  }, [formOpen]);

  /** 试算结果的视图模型（before/after 按 field 对齐 + 裁决/notes 容错解析），纯函数见 scopePolicyView。 */
  const scopePreviewModel = useMemo(
    () => (scopePreviewData ? buildScopePreviewModel(scopePreviewData) : null),
    [scopePreviewData],
  );

  /*
   * 覆盖条件值的两份候选清单（2026-11-22 match 键扩 tool/action）：
   * ① tool 的值 = 工具目录全集（与工具白名单勾选同一数据源 overview.tools，单选等值
   *    匹配——后端 wire 是单值，不提供多选形态）；
   * ② action 的值 = 各工具 actions 的去重并集，只做 AutoComplete 的提示性候选——
   *    动作全集前端没有权威清单（每台工具自定义），候选 ≠ 全集，输入始终自由。
   */
  const overrideToolOptions = useMemo(
    () => tools.map((tool) => ({ value: tool.name, label: tool.name, title: tool.name })),
    [tools],
  );
  const overrideActionOptions = useMemo(() => {
    const names = new Set<string>();
    for (const tool of tools) {
      for (const action of tool.actions) {
        if (action.trim()) {
          names.add(action.trim());
        }
      }
    }
    return [...names].sort().map((name) => ({ value: name, label: name, title: name }));
  }, [tools]);

  const submitDraft = useCallback(async (): Promise<boolean> => {
    if (!draft.name.trim() || draft.allowedTools.length === 0) {
      return false;
    }
    setSubmitting(true);
    const spec: McpKeySpecInput = {
      name: draft.name.trim(),
      ...(draft.owner.trim() && caller?.canManageAll ? { owner: draft.owner.trim() } : {}),
      ...(draft.role ? { role: draft.role } : {}),
      allowedTools: draft.allowedTools,
      permissions: draft.permissions,
      requestsPerMinute: draft.requestsPerMinute,
      dailyQuota: draft.dailyQuota,
      monthlyQuota: draft.monthlyQuota,
      expiresInDays: draft.expiresInDays,
      allowWrite: draft.allowWrite,
      // 凭据口径随请求透传：签发缺省=full，更新传当前选择（后端 null/缺省=不改语义，
      // 这里显式传值——用户在表单里改了口径而请求不带字段，是「看着改了、实际没改」）
      credentialScope: draft.credentialScope,
      // 细粒度收窄两维（2026-11-21 K7）：归一后为空不带字段（=不限制，与后端 null
      // 语义对齐）；清除全部勾选后保存，请求不带 fieldAllowlist 即回到不限制
      ...scopePayloadForSubmit(draft.fieldAllowlist, draft.namespaces),
      // 环境标识（2026-11-24「一键环境标识」）：留空不带（= 不限制）
      ...(draft.environments.length ? { environments: draft.environments } : {}),
      // 按连接覆盖（2026-11-21 波8）：有效条目才带（空不带）。与上面两维的「空=不带」
      // 不同——后端对 scopeOverrides 是「不带=不改、空数组=清空」，**编辑保存**时
      // 条目被删光要显式传空数组，否则「删光再保存」变成「没改」（口径留在旧值）。
      ...scopeOverridesForSubmit(draft.scopeOverrides),
      ...(editingId && draft.scopeOverrides.every((item) => !item.matchValue.trim())
        ? { scopeOverrides: [] as Array<{ match: Record<string, string> }> }
        : {}),
    };
    try {
      if (editingId) {
        await updateMcpKey(editingId, spec);
        notify('已保存修改（id、哈希与用量都保留）', { tone: 'success' });
        setFormOpen(false);
        await loadKeys();
      } else {
        const issued = await issueMcpKey(spec);
        // 一次性明文：只在这里给一次，之后只能「复制 key」取回（走密文回显）
        setSecretModal({ key: issued.key, secret: issued.secret, rotated: false });
        setFormOpen(false);
        await loadKeys();
      }
      return true;
    } catch (error) {
      notify(errorText(error, '签发/保存失败'), { tone: 'error' });
      return false;
    } finally {
      setSubmitting(false);
    }
  }, [draft, caller, editingId, loadKeys]);

  const runRotate = useCallback((key: McpKeyRecord) => {
    void confirmAction({
      title: `轮换「${key.name}」？`,
      content: '旧明文立即失效。所有已配置这个 key 的客户端都要换成新明文——这通常意味着要改一圈配置。',
      okText: '轮换',
      danger: true,
      focusCancel: true,
      onConfirm: async () => {
        try {
          const issued = await rotateMcpKey(key.id);
          // 2026-11-19 R33：成功路径**不**加 notify——新明文已由一次性弹窗（secretModal）
          // 承载，再叠一条 toast 是叠床架屋；toast 只在失败（无载体）时出现。
          setSecretModal({ key: issued.key, secret: issued.secret, rotated: true });
          await loadKeys();
        } catch (error) {
          notify(errorText(error, '轮换失败'), { tone: 'error' });
          // 失败后重新同步：最常见的失败是「这把 key 已被别人改过/撤销」（按 409 返回），
          // 此时页面上的还是旧数据——不刷新的话用户会以为是偶发错误，反复点。
          await loadKeys();
        }
      },
    });
  }, [loadKeys]);

  const runRevoke = useCallback((key: McpKeyRecord) => {
    void confirmAction({
      title: `撤销「${key.name}」？`,
      content: '撤销不可逆：这把 key 立即失效且无法恢复，只能重新签发一把。',
      okText: '撤销',
      danger: true,
      focusCancel: true,
      onConfirm: async () => {
        try {
          await revokeMcpKey(key.id);
          notify('已撤销', { tone: 'success' });
          await loadKeys();
        } catch (error) {
          notify(errorText(error, '撤销失败'), { tone: 'error' });
          // 同「轮换」：失败往往是「已经被别处撤销了」（409 MCP_KEY_REVOKED），
          // 页面必须重新同步，否则看到的还是「启用」，用户会一直点。
          await loadKeys();
        }
      },
    });
  }, [loadKeys]);

  /**
   * 复制 key：先走 `GET /{id}/secret`（密文回显，owner/ADMIN 才有），失败时给可照做的原因。
   *
   * <p>为什么不直接用签发时的明文：那块内存早已释放，而「复制 key」是高频动作，
   * 只能靠轮换取回的话，用户每复制一次就要改一圈客户端。
   */
  const copyKeySecret = useCallback(async (key: McpKeyRecord) => {
    try {
      const secret = await revealMcpKeySecret(key.id);
      setOnboardingSecret(secret);
      await copyWithToast(secret, `「${key.name}」的完整 key`, { preview: false });
    } catch (error) {
      // 2026-11-19 R33：迁 notify 并升级为附动作闭环（对齐 R24「提示即出口」先例）——
      // 错误文案本来就以「请轮换一次」收尾，但用户得自己回密钥卡找轮换按钮；把「轮换」
      // 做成 toast 上的动作按钮，点它直接进 runRotate 的确认框（focusCancel 仍在「取消」，
      // 误触不会轮换）。这是本页真有动作价值的一处：提示说的下一步，按钮直接兑现。
      notify(errorText(error, '无法取回明文：该 key 没有可回显的密文，请轮换一次'), {
        tone: 'error',
        action: { label: '轮换', onAction: () => runRotate(key) },
      });
    }
  }, [runRotate]);

  /**
   * 签发 MCP 生产导出令牌（2026-11-24）：OAuth 授权码两步换一次性 token。
   *
   * <p>为什么放在 MCP 面板：用户诉求「某台机器拿生产配置导入自己的 DBX」——AI 侧的
   * 入口就在这把令牌上（`dbx-config` 的 `exportToken` 参数）。三层限制（超管权限 /
   * 允许网段 / 可选 RSA 签名）由服务端判定；这里只把结果如实显示**一次**。
   */
  const issueMcpExportToken = useCallback(async () => {
    setIssuingExportToken(true);
    try {
      const { code } = await authorizeDbxExport();
      const { token, expiresInSeconds } = await exchangeDbxExportToken(code, 'mcp');
      setMcpExportToken(token);
      notify(`已签发 MCP 生产导出令牌（${expiresInSeconds}s 内一次性）；`
        + '把它作为 dbx-config 的 exportToken 传入，用掉即失效', { tone: 'success' });
    } catch (error) {
      notify(errorText(error, '签发生产导出令牌失败（需要超管权限 + 允许网段）'), { tone: 'error' });
    } finally {
      setIssuingExportToken(false);
    }
  }, []);

  const runDoctor = useCallback(async () => {
    setDoctorRunning(true);
    try {
      const [nextOverview, envelope] = await Promise.all([getMcpOverview(), listMcpKeys()]);
      setOverview(nextOverview);
      setKeys(envelope.keys);
      setCaller(envelope.caller);
      setLimits(envelope.limits);
      setAvailableTools(envelope.availableTools);
      setAuditRetentionDays(envelope.auditRetentionDays);
      // 体检要做判定，不是把两个响应打印出来。判定规则的唯一出处：pages/mcpDoctor.ts
      const issueRow = nextOverview.permissionMatrix?.find((row) => row.key === 'issue');
      const input: DoctorInput = {
        enabled: Boolean(nextOverview.enabled),
        endpoint: nextOverview.endpoint,
        toolCount: nextOverview.tools.length,
        actionCount: nextOverview.tools.reduce((sum, tool) => sum + tool.actionPolicy.length, 0),
        keys: envelope.keys,
        canIssue: issueRow ? issueRow.granted : undefined,
        productionWrite: nextOverview.productionWrite,
        auditRetentionDays: envelope.auditRetentionDays,
        // 2026-11-19 R40：重跑体检带上已确认的 probe 证据——否则「粘贴完再点运行体检」
        // 会把 liveCall 又打回 warn，用户以为粘贴丢了。证据只被新一次粘贴覆盖。
        ...(probeEvidence ? { liveCallEvidence: probeEvidence } : {}),
      };
      const report = runMcpDoctor(input);
      setDoctorReport(report);
      setDoctorInput(input);
      // 2026-11-19 R33：迁 notify（文案不变）。逐条明细仍由行内 verdict 块承载并滚入视口；
      // toast 只承担「结论分流提示」一击（fail 落 warning / 过落 success），二者信息不重复。
      if (report.verdict === 'fail') {
        notify(report.summary, { tone: 'warning' });
      } else {
        notify(report.summary, { tone: 'success' });
      }
    } catch (error) {
      // 接口本身失败也是一种体检结论：环境连不上，谈不上「通过」
      const message = errorText(error, '体检失败');
      setDoctorReport({
        verdict: 'fail',
        summary: message,
        checks: [{ key: 'request', label: '体检请求', level: 'fail', detail: message }],
      });
      notify(message, { tone: 'warning' });
    } finally {
      setDoctorRunning(false);
    }
  }, [probeEvidence]);

  /**
   * 确认粘贴的 probe 输出（2026-11-19 R40）。
   *
   * <p>认不出时**不动体检结论**、只给行内错误——把一段无关文本（或误粘的 key 明文）
   * 硬解成 pass/fail 会污染 7 项判定。认得出时用当前体检输入**就地重算**（两个接口
   * 的数据已在手，不必重发请求），liveCall 项从「待人工验证」变成引用证据的 ok/fail。
   */
  const confirmProbePaste = useCallback(() => {
    const evidence = parseProbeOutput(probeDraft);
    if (!evidence) {
      setProbePasteError('这不是 probe 输出：要 probe --json 打出的完整 JSON（密钥也不是 probe 输出，别粘在这里）');
      return;
    }
    setProbePasteError(null);
    setProbeEvidence(evidence);
    setProbeDraft('');
    setProbePasteOpen(false);
    if (doctorInput) {
      const nextInput: DoctorInput = { ...doctorInput, liveCallEvidence: evidence };
      setDoctorInput(nextInput);
      setDoctorReport(runMcpDoctor(nextInput));
    }
  }, [probeDraft, doctorInput]);

  /**
   * 体检结果滚到可见。
   *
   * <p>必须用 effect 而不是 setState 之后立刻 rAF：那一帧 DOM 还没提交，
   * `doctorRef.current` 仍是 null（实测 top=649 > 视口 606，等于没滚）。
   */
  useEffect(() => {
    if (doctorReport) {
      doctorRef.current?.scrollIntoView({ block: 'center' });
    }
  }, [doctorReport]);

  // ─────────────────────────── 键盘切换 ───────────────────────────────────

  /**
   * 下钻/跳转会切换工作台，但**焦点仍留在原来的按钮上**——那个按钮此刻已被卸载或移出视口，
   * 键盘与读屏用户会「掉在原地」。用一次性标记把焦点交给新面板：
   * 只在「因跳转而换台」时接管，用户自己点 rail 换台时不动焦点（那是他自己选的）。
   */
  const stageRef = useRef<HTMLElement | null>(null);
  const pendingStageFocus = useRef(false);
  const jumpToAudit = useCallback((keyword: string) => {
    pendingStageFocus.current = true;
    setActiveTab('audit');
    setAuditViewMode('mcp');
    setCallKeyword(keyword);
    setCallPage(1);
  }, []);

  useEffect(() => {
    // 换台从顶部开始：.mcp-stage 是滚动容器、不随 keyed 子树重建；不清会让新台
    // 停在旧台的位置（明细滚到底再切「工具目录」，新台直接半截起头）。
    if (stageRef.current) {
      stageRef.current.scrollTop = 0;
    }
    if (!pendingStageFocus.current) {
      return;
    }
    pendingStageFocus.current = false;
    // 等新面板提交后再聚焦：同一帧里 ref 还指向旧面板
    const timer = window.setTimeout(() => stageRef.current?.focus(), 0);
    return () => window.clearTimeout(timer);
  }, [activeTab]);

  /*
   * 2026-11-19 R19 五台打通·05 → 04 的公共跳转器（留档行 keyId 与排障包「定位密钥」共用）。
   * 动线：从 05 调用审计来（一条可疑调用），到 04 密钥去（这把 key 的配额/白名单/轮换），
   * 带走的上下文只有 keyId。台账守卫与警告从排障包按钮原样抽出——列表行 keyId 变可点后，
   * 两条入口必须走同一道守卫，否则「行内点了静默白跳、展开包点了有警告」两套行为。
   */
  const locateKeyFromLedger = useCallback((keyId: string, keyName?: string) => {
    // 只在台账里**真有**这把 key 时才跳转：否则用户会落到密钥页却什么都没选中，
    // 只能猜「是我点错了，还是这把 key 没了」。撤销后分页出界就是这么丢的。
    if (!keys.some((key) => key.id === keyId)) {
      // 2026-11-19 R33：迁 notify（文案不变）。审过上下文：这条 warning **没有**行内承载
      // ——早退 return 后页面停在 05，唯一反馈就是这条 toast，所以必须迁而不是删。
      notify(
        `这把 key 不在当前台账（${keyName || keyId}）：可能已撤销，或不在你的可见范围`,
        { tone: 'warning' },
      );
      return;
    }
    pendingStageFocus.current = true;
    setSelectedKeyId(keyId);
    setActiveTab('keys');
  }, [keys]);

  /*
   * 2026-11-20 板块打通·05 → 连接中心（与 locateKeyFromLedger 同族的跨台跳转器）。
   * 动线：留档详情里 infra_connections 的 connectionId/keyword 参数值是「这次调用碰了
   * 哪条连接」的唯一线索，原来只能手抄去连接中心重搜。出口与 Sources/平台链接同一条
   * 双轨：先 postMessage 请门户切 tab 并透传 query（IAB 内「跳过去但没过滤」的教训），
   * 再 shim navigate 兜底；检索词作 c-q 子串原样透传（连接中心按名称/Data ID 包含检索）。
   * from 带 /mcp，连接中心来源条可一键回本页。
   */
  const navigate = useNavigate();
  const openConnectionsFromAudit = useCallback((keyword: string) => {
    const search = buildConnectionUrlQuery({ keyword, from: { path: '/mcp', label: 'MCP 接入' } });
    const url = `${CONNECTIONS_PATH}?${search}`;
    // CONNECTIONS_PATH 在 postCrossModuleNavToHost 的 path 白名单内，放行由它统一裁决
    postCrossModuleNavToHost(url);
    navigate(url);
  }, [navigate]);

  /*
   * 2026-11-21 K7 板块打通·05 → 资源中心（与 openConnectionsFromAudit 同族的跳转器）：
   * 动线是留档详情里 infra_resources 的 resourceKey/keyword 参数值——「这次调用碰了
   * 哪个资源」的线索，原来只能手抄去资源中心重搜。检索词作 q 裸参透传（接收端
   * parseLocatorQuery 认 q，ResourceLocatorPage 挂载即消费）；出口与连接中心同一条
   * 双轨（RESOURCE_LOCATOR_PATH 也在 postCrossModuleNavToHost 白名单内）。
   * 2026-11-22 W-A1 补 from=/mcp（连接侧早已带、这里漏了）：资源页来源条
   * （parseResourceLocatorFrom 消费）可一键回本页。from 是裸参 JSON，与
   * buildResourceLocatorUrl 同名同形——该构造器未导出，这里同构手拼；
   * from 刻意不进资源页认领集（认领后首轮回写即抹掉，见 crossModuleNav 裁决）。
   */
  const openResourcesFromAudit = useCallback((keyword: string) => {
    const params = new URLSearchParams({ q: keyword });
    params.set('from', JSON.stringify({ path: '/mcp', label: 'MCP 接入' }));
    const url = `${RESOURCE_LOCATOR_PATH}?${params.toString()}`;
    postCrossModuleNavToHost(url);
    navigate(url);
  }, [navigate]);

  /*
   * 2026-11-21 波8 M3 板块打通·05 → 配置中心（与上面两个跳转器同族）：留档详情里
   * infra_config_center 的 dataId 参数值——「这次调用碰了哪条配置」的线索。深链走
   * 配置中心的 cc-kw=dataId（与它自己的可分享链接同一条通道，ConfigCenterPage
   * CONFIG_CENTER_URL_KEYS 认这组参）；**坐标齐时拼 cc-ns/cc-group**（argsDigest 里
   * 的 namespaceId/group 是字符串时），命中组直接定位，否则只按关键词检索。
   * CONFIG_CENTER_PATH 也在 postCrossModuleNavToHost 白名单内（双轨出口同上）。
   */
  const openConfigCenterFromAudit = useCallback((dataId: string, ns?: string, group?: string) => {
    // 2026-11-22 W-A1 补 from=/mcp 并经 buildConfigCenterUrl 收口（该构造器是带 from 的
    // 配置中心深链唯一出口，此前本处手拼 cc-* 三键漏 from——配置页无返回条）；
    // 空坐标降级不带键、空 dataId 不带 cc-kw，与收口前「空串也硬带」相比只是
    // URL 更干净，接收端 readConfigCenterUrlState 对缺省键保持现状，行为等价。
    const url = buildConfigCenterUrl({
      namespaceId: ns ?? null,
      group: group ?? null,
      keyword: dataId,
      from: { path: '/mcp', label: 'MCP 接入' },
    });
    postCrossModuleNavToHost(url);
    navigate(url);
  }, [navigate]);

  /*
   * 2026-11-21 W6 批2：05 审计「带参重试」（斥候E P0 断链的接回）。
   * argsDigest 是打码的参数留档，原来只能整块复制再自己拼 curl；现在把原文塞进
   * /mcp 深链（mcp-tool + mcp-args），落点是 02 的重放框（可编辑补真值 + 生成命令）。
   * URL 里 JSON 必须 encodeURIComponent；超 2000 字符截断到合法百分号边界（结尾半个
   * 转义序列会让解码吃进字面 %），带 mcp-args-trunc=1 让黄条如实说明「被截过」。
   * 同页（KeepAlive 不重挂）也走得通：shim navigate 派发 hashchange，深链消费体
   * 在 hashchange 里补吃（见 consumeMcpDeepLink 注释）。
   */
  const replayCallFromAudit = useCallback((call: McpCallRow) => {
    const raw = call.argsDigest ?? '';
    let encoded = encodeURIComponent(raw);
    let truncated = false;
    if (encoded.length > REPLAY_ARGS_URL_LIMIT) {
      encoded = encoded.slice(0, REPLAY_ARGS_URL_LIMIT).replace(/%[0-9A-Fa-f]?$/, '');
      truncated = true;
      notify(`参数超过 URL ${REPLAY_ARGS_URL_LIMIT} 字符上限，链接只带前一部分：请在 02 重放框手动补齐（本行「复制参数」可取完整 JSON）`, { tone: 'warning' });
    }
    navigate(`/mcp?mcp-tool=${encodeURIComponent(call.tool || '')}&mcp-args=${encoded}${truncated ? '&mcp-args-trunc=1' : ''}`);
  }, [navigate]);

  /*
   * 2026-11-20 板块打通的 URL 深链**接收端**：外部（文档 / 工单 / 其它控制台页）用
   * `navigate('/mcp?mcp-tab=tools&mcp-tool=infra_resources')` 直达某台 / 某工具 / 某密钥。
   *
   * 设计对齐 ConfigCenterPage 的 cc-* 深链（读一次、消费后清），四处刻意决定：
   * <ul>
   *   <li>读 **location.search** 而不是 hash——合法入口全部经 reactRouterShim 的
   *       useNavigate（`url = pathname + search + hash`：query 落真实 search、hash 只写
   *       纯路径，shim 铁律）。把 query 写进 hash 的形态（`#/mcp?...`）不是合法路由键，
   *       壳层 currentHash 失配直接回退连接页——那形态下本页根本不挂载，读 hash 是
   *       死路（2026-11-20 Lead CDP 实测抓到的错位，本 effect 第一版就犯了这个）；</li>
   *   <li>挂载时消费一次（ref 守卫，StrictMode 双跑也只吃一次）；消费后把 mcp-* 三键
   *       从 search 清掉——不清的话刷新会**重放跳转**，覆盖用户随后自己点的台。
   *       **只删 mcp-\***：壳层导航「hash 点击不动 search」，其它页的深链参数（cc-* 等）
   *       会残留在 search 里跨页存活，全清会误删别人的参数——对齐 configCenterUrlState
   *       「只增删 cc-*、保留其它参数」的同一纪律；</li>
   *   <li>replaceState 显式写全 pathname + search + hash（含 `#` 时 shim 的保-hash 包装
   *       原样透传），hash 一字不动；不产生历史条目、不触发 hashchange（ConsoleApp 的
   *       hash 纠正不会跟着跑）；</li>
   *   <li>mcp-key 不在这条 effect 里定位：locateKeyFromLedger 的守卫要读真台账，
   *       台账是挂载后异步回来的（空数组会把合法 key 误报「不在台账」）——先记 ref，
   *       下面那条 effect 等 keys 读完再走同一道守卫。</li>
   * </ul>
   * mcp-tab 非法值整段忽略（宁可落地默认台，也不切进不存在的台）。
   * 自覆盖排查（2026-11-20）：本页除这里外零 history 写点（grep replaceState/pushState
   * 仅此一处）；KeepAlive 挂着的其它页只回写自家键且仅在自身状态变化时触发，不与本清理竞争。
   */
  const deepLinkConsumedRef = useRef(false);
  const pendingDeepKeyRef = useRef<string | null>(null);
  /*
   * 2026-11-21 W6 批2：消费体抽成 useCallback——同页深链重放（05「带参重试」navigate
   * 到 /mcp?mcp-tool=…&mcp-args=…）时本页因 KeepAlive 不重挂载，挂载 effect 不会再跑；
   * shim navigate 固定派发 hashchange，在 hashchange 里补一次消费即可。消费体吃完即清
   * mcp-*（清理走 replaceState，不触发 hashchange），不会循环触发。
   */
  const consumeMcpDeepLink = useCallback(() => {
    const search = window.location.search;
    if (!search) {
      return;
    }
    const params = new URLSearchParams(search);
    const tabParam = params.get('mcp-tab');
    const toolParam = params.get('mcp-tool');
    const keyParam = params.get('mcp-key');
    const guardParam = params.get('guardTriggered');
    if (guardParam && tabParam === null) {
      setActiveTab('audit');
      setAuditViewMode('unified');
    }
    if (tabParam === null && toolParam === null && keyParam === null) {
      // search 是别人的（cc-* 等跨页残留）：既不消费，也不改写。
      return;
    }
    const argsParam = params.get('mcp-args');
    const argsTruncated = params.get('mcp-args-trunc') === '1';
    // 无论参数认不认，mcp-* 各键都要清掉（保留 guardTriggered 供统一安全审计组件消费）。
    params.delete('mcp-tab');
    params.delete('mcp-tool');
    params.delete('mcp-key');
    params.delete('mcp-args');
    params.delete('mcp-args-trunc');
    const nextSearch = params.toString();
    window.history.replaceState(
      null,
      '',
      `${window.location.pathname}${nextSearch ? `?${nextSearch}` : ''}${window.location.hash}`,
    );
    const matchedTab = WORKBENCHES.find((workbench) => workbench.key === tabParam);
    if (matchedTab) {
      setActiveTab(matchedTab.key);
    } else if (guardParam) {
      setActiveTab('audit');
    }
    if (matchedTab?.key === 'audit' || guardParam) {
      setAuditViewMode('unified');
    }
    if (toolParam) {
      // 与 05 排障包「工具名 → 02」同一条链路：选中态走 setSelectedTool，焦点交给新面板。
      pendingStageFocus.current = true;
      setSelectedTool(toolParam);
      setSelectedAction(null);
      setToolCatalogTab('tools');
      setActiveTab('tools');
    }
    if (keyParam) {
      pendingDeepKeyRef.current = keyParam;
    }
    // 带参重放（W6 批2）：mcp-args 只与 mcp-tool 同行——没有工具名的重放没有落点，
    // 整段忽略（与 mcp-tab 非法值整段忽略同一裁决；键仍已被上面清掉，刷新不会重放）。
    if (argsParam !== null && toolParam) {
      setReplayArgs(argsParam);
      setReplayArgsTruncated(argsTruncated);
    }
  }, []);
  useEffect(() => {
    if (deepLinkConsumedRef.current) {
      return;
    }
    deepLinkConsumedRef.current = true;
    consumeMcpDeepLink();
    // consumeMcpDeepLink 是 useCallback([]) 的稳定引用，挂载语义与原一次性 effect 等价。
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);
  useEffect(() => {
    const onDeepLinkHashChange = () => consumeMcpDeepLink();
    window.addEventListener('hashchange', onDeepLinkHashChange);
    return () => window.removeEventListener('hashchange', onDeepLinkHashChange);
  }, [consumeMcpDeepLink]);
  useEffect(() => {
    const keyId = pendingDeepKeyRef.current;
    // 台账没回来（或明确失败）前不消费：keys.some 需要真台账；失败时留 ref 等手动
    // 重载成功后再定位，不把「台账加载失败」误报成「这把 key 不在台账」。
    if (!keyId || keysLoading || keysFailed) {
      return;
    }
    pendingDeepKeyRef.current = null;
    locateKeyFromLedger(keyId);
  }, [keysLoading, keysFailed, locateKeyFromLedger]);

  /*
   * 2026-11-19 板块打通·02 → 04 的定向签发入口（与 locateKeyFromLedger 同族的跨台跳转器）。
   * 动线：用户在 02 看完一个工具的详情与生产写策略，下一个问题就是「给客户端开一把
   * 能调它的 key」——原来这里没有出口，得自己记住工具名、切到 04、点签发、再在
   * 白名单里翻一遍勾选。预填走 openIssueForm 同一条受控 draft 链路（EMPTY_DRAFT +
   * setDraft + setFormOpen），只把白名单收窄到这一个工具：按钮说的是「为此工具签发」，
   * 默认全勾与语义相反，最小面起步也与 EMPTY_DRAFT 的「最小权限起步」同一立场。
   */
  const openIssueFormForTool = useCallback((toolName: string) => {
    // 先退出编辑再预填：表单是同一个受控 draft，不清 editingId 的话预填会悄悄改掉
    // 正在编辑的那把 key 的草稿，用户接着点「保存修改」就把预填值写进旧 key——
    // 一次静默的权限面改写，比丢掉草稿严重得多。
    setEditingId(null);
    setTemplateFrom('');
    setDraft({
      ...EMPTY_DRAFT,
      allowedTools: [toolName],
      role: caller?.role ?? '',
      // 与空白签发同口径：默认档读后端（定向签发不改变凭据口径的默认值语义）
      credentialScope: defaultCredentialScope,
    });
    setTempScopeApplied(false);
    setFormOpen(true);
    // 焦点交接对齐 jumpToAudit / locateKeyFromLedger：切台后焦点若留在 02 已卸载的
    // 按钮上，键盘/读屏用户会「掉在原地」。stage 容器先接管，revealIssueForm 晚一拍
    // 再把焦点落进表单名称框——最终焦点即表单锚点。
    pendingStageFocus.current = true;
    setActiveTab('keys');
    revealIssueForm();
  }, [caller, defaultCredentialScope, revealIssueForm]);

  const onTabKeyDown = (event: React.KeyboardEvent<HTMLDivElement>) => {
    const index = WORKBENCHES.findIndex((item) => item.key === activeTab);
    if (index < 0) {
      return;
    }
    let next = index;
    if (event.key === 'ArrowRight') {
      next = (index + 1) % WORKBENCHES.length;
    } else if (event.key === 'ArrowLeft') {
      next = (index - 1 + WORKBENCHES.length) % WORKBENCHES.length;
    } else if (event.key === 'Home') {
      next = 0;
    } else if (event.key === 'End') {
      next = WORKBENCHES.length - 1;
    } else {
      return;
    }
    event.preventDefault();
    setActiveTab(WORKBENCHES[next].key);
    tabRefs.current[next]?.focus();
  };

  /**
   * 提交前置条件（前端先拦，后端复核）。
   *
   * <p>三条都满足按钮才可用——但「为什么是灰的」必须说出来：一个灰按钮配一句
   * 静态说明，用户得自己逐条比对。这里把**差哪一条**列出来，动态跟着草稿变。
   */
  const draftMissing: string[] = [];
  if (!draft.name.trim()) {
    draftMissing.push('名称');
  }
  if (draft.allowedTools.length === 0) {
    draftMissing.push('至少 1 个工具');
  }
  if (draft.permissions.length === 0) {
    draftMissing.push('至少 1 个权限串');
  }
  // 覆盖条件值（2026-11-22 tool/action 扩键）：这两键的值是「调用面坐标」，空值条目
  // 会被提交侧静默过滤（scopeOverridesForSubmit 只带有效条目）——用户以为收窄生效了
  // 实际没有。三键沿波8 判例（空=编辑中，静默过滤）；新键从第一天就钉「非空才可保存」。
  if (draft.scopeOverrides.some((item) => (item.matchKey === 'tool' || item.matchKey === 'action') && !item.matchValue.trim())) {
    draftMissing.push('覆盖条件值（按工具/按动作）');
  }

  // 2026-11-19：签发/编辑表单 Enter=提交（CMP R10，对标 ES 控制台法则 20）。中文输入法
  // 组合期回车是选词不是提交——误提交会把缺一截名字的 key 签出去。can 复用提交按钮同一道
  // 闸（draftMissing + 在途锁）；确认层（轮换/撤销 Modal.confirm）在场时 Enter 让路，不越权。
  const keyFormKeyDown = useModalEnter({
    active: formOpen,
    can: () => draftMissing.length === 0 && !submitting,
    onSubmit: () => void submitDraft(),
  });

  /*
   * CMP R15（2026-11-19）：本页动作 + 六页导航进 ⌘K（与接入与规则/平台链接同款面板）。
   * 五条切台复用 setActiveTab（rail 与信号链同一个 setter）；签发/刷新引用既有处理器，
   * 不造第二套状态。签发要先切 04——表单挂在 04 的渲染里，人在 02/05 按 ⌘K 签发时
   * 不切台等于「开了个看不见的表单」（与页头签发按钮同一条链）。
   */
  const quickActions: QuickAction[] = useMemo(() => [
    { id: 'mcp/tab/overview', label: '切到 01 接入总览', run: () => setActiveTab('overview') },
    { id: 'mcp/tab/tools', label: '切到 02 工具目录', run: () => setActiveTab('tools') },
    { id: 'mcp/tab/clients', label: '切到 03 客户端接入', run: () => setActiveTab('clients') },
    { id: 'mcp/tab/keys', label: '切到 04 密钥', run: () => setActiveTab('keys') },
    { id: 'mcp/tab/audit', label: '切到 05 调用审计', run: () => setActiveTab('audit') },
    ...(canIssue ? [{
      id: 'mcp/key/issue',
      label: '签发密钥',
      hint: 'issue key',
      run: () => { setActiveTab('keys'); openIssueForm(); },
    }] : []),
    { id: 'mcp/audit/refresh', label: '刷新调用留档', hint: 'reload', run: () => { void loadCalls(selectedKeyId ?? undefined); } },
  ], [canIssue, openIssueForm, loadCalls, selectedKeyId]);

  /** 被筛过的留档集合：表格与 KPI 共用，避免「筛了表、读数没变」。 */
  // 服务端已按同一套规则筛过（keyword/window/status 随请求下发），这里**不再筛第二遍**：
  // 两套实现一旦漂移，就会出现「表格 3 条、提示说命中 47」这种互相矛盾又不会报错的数字。
  // 变量名保留，只为少改十处调用点。
  const filteredCalls = calls;

  /**
   * 翻页后把视图退回表格顶部。
   *
   * <p>分页条在表格**下方**：点「下一页」时视图停在页底，而新一页的内容在屏幕外——
   * 用户看到的是第 2 页的尾部，或者以为「点了没反应」（实测：不改的话 scrollTop 不动）。
   * 滚到表格首行，并按粘性表头高度让开（粘性表头下不能用 scrollIntoView）。
   */
  const scrollAuditTableToTop = useCallback(() => {
    window.requestAnimationFrame(() => {
      const stage = document.querySelector('.mcp-stage');
      // 审计表已收编为统一引擎（data-console-table="mcp|audit"）：旧类 .mcp-table-audit
      // 在 JSX 里已不存在，继续查询会让「翻页后滚回表头」静默失效（2026-12-02 实测）。
      const table = stage?.querySelector('[data-console-table="mcp|audit"]');
      if (!(stage instanceof HTMLElement) || !(table instanceof HTMLElement)) {
        return;
      }
      const head = stage.querySelector('.mcp-stage-head');
      const headHeight = head instanceof HTMLElement ? head.offsetHeight : 0;
      const offset = table.getBoundingClientRect().top
        - stage.getBoundingClientRect().top
        + stage.scrollTop
        - headHeight
        - 8;
      stage.scrollTop = Math.max(0, offset);
    });
  }, []);

  /**
   * 客户端分页（2026-11-18 实测驱动）。
   *
   * <p>后端一次最多返回 2000 条留档。实测把 2000 条一次性铺进表格：
   * **34,277 个 DOM 节点、stage 滚动高度 82,891px**、点击「调用审计」后首屏 812ms——
   * 用户要滚 8 万像素才能看到旧记录，滚动本身也会掉帧。
   *
   * <p>所以：**筛选仍在前端全量做**（KPI 读的是命中数，语义不变），
   * 只有渲染分页。50 条/页在 606px 宿主高度下正好约 4 屏，翻页成本可接受。
   */
  const CALL_PAGE_SIZE = 50;
  const [callPage, setCallPage] = useState(1);
  /* 2026-11-26：页长与其余列表同一能力面（20/50/100，默认 50）；换页长回第一页。 */
  const [callPageSize, setCallPageSize] = useState(CALL_PAGE_SIZE);
  /**
   * 排序的应用面（状态声明与三态语义见上方 selectedKeyId 段的 callSort）。
   *
   * <p>排序必须在**分页之前**：只在当前这 50 条里排，得到的是「这一页里最慢的那条」，
   * 而用户问的是「整个窗口里哪条最慢」——两者差得很远，而且不会报错。
   *
   * <p>客户端排序（不是服务端）：数据已经在手里，瞬时切换；口径也如实写在表头提示里
   * ——排的是已加载的窗口，不是全量账本。
   */
  const sortedCalls = useMemo(() => {
    if (!callSort) {
      // 默认序 = 数据面返回序：不复制不排序，「没开排序」不该重建数组引用
      return filteredCalls;
    }
    const by = callSort.by;
    const factor = callSort.dir === 'asc' ? 1 : -1;
    return [...filteredCalls].sort((left, right) => {
      const delta = by === 'key' || by === 'tool'
        ? (by === 'key'
          // KEY 列按 key 名排：名字是人的叫法，keyId 只是机器标识（名同名不同 key 极少，兜住即可）
          ? (left.keyName ?? '').localeCompare(right.keyName ?? '')
          // 方法·工具列按工具排（排障问的是「这工具的调用都聚在一起」）；缺 tool 的行
          // （REST 直连等）回落 method——它们本来也只有方法可排。
          : (left.tool ?? left.method ?? '').localeCompare(right.tool ?? right.method ?? ''))
        : (() => {
          // 数字列：耗时(ms) / 状态(ok，失败=0 成功=1——升序时失败在前，正是排障想先看的)
          const pick = (call: McpCallRow) => (by === 'ms' ? (call.ms ?? 0) : by === 'ok' ? (call.ok ? 1 : 0) : (call.at ?? 0));
          return pick(left) - pick(right);
        })();
      // 同值时按时间倒序兜底：耗时相同的行不该在每次重排时跳来跳去
      return delta === 0 ? ((right.at ?? 0) - (left.at ?? 0)) : delta * factor;
    });
  }, [filteredCalls, callSort]);

  /**
   * 把当前筛选的读数与汇总压成一段 Markdown，直接贴进 IM/工单。
   *
   * <p>为什么值得做：运维排查完要把结论发给别人，「截图 + 口述」是最常见的做法，
   * 而截图里的数字脱离了筛选条件就没法复核。摘要把**筛选条件与口径**一起带走——
   * 别人看到「命中 3 条」时也知道这是哪个范围下的 3 条。
   */
  const copyAuditDigest = useCallback(async () => {
    const failedCount = filteredCalls.filter((call) => !call.ok).length;
    const rate = filteredCalls.length
      ? Math.round(((filteredCalls.length - failedCount) / filteredCalls.length) * 100)
      : null;
    const slowest = filteredCalls.reduce((max, call) => Math.max(max, call.ms ?? 0), 0);
    const avg = filteredCalls.length
      ? Math.round(filteredCalls.reduce((sum, call) => sum + (call.ms ?? 0), 0) / filteredCalls.length)
      : 0;
    const conditions = [
      selectedKeyId ? `key=${keys.find((key) => key.id === selectedKeyId)?.name ?? selectedKeyId}` : '全部 key',
      callWindow === 'all' ? '全部时间' : `近 ${callWindow}`,
      callStatus === 'all' ? '全部状态' : (callStatus === 'ok' ? '成功' : '失败'),
      callMinMs > 0 ? `≥${callMinMs} ms` : '全部耗时',
      callKeyword.trim() ? `关键字「${callKeyword.trim()}」` : '',
    ].filter(Boolean).join(' · ');

    const table = (title: string, rows: Array<{ name: string; count: number; failed: number; avgMs: number; maxMs: number }>) => [
      `**${title}**`,
      '| 名称 | 次数 | 失败 | 均 (ms) | 峰 (ms) |',
      '| --- | --- | --- | --- | --- |',
      ...rows.map((row) => `| ${row.name} | ${row.count} | ${row.failed} | ${row.avgMs} | ${row.maxMs} |`),
    ].join('\n');

    const parts = [
      '### MCP 调用留档摘要',
      '',
      `- 筛选：${conditions}`,
      `- 读数：命中 ${filteredCalls.length} 条 · 失败 ${failedCount} 条 · 成功率 ${rate === null ? '—' : `${rate}%`} · 均 ${formatDuration(avg)} · 峰 ${formatDuration(slowest)}`,
      `- 口径：扫描 ${callsScanned} 条（${callsSource}）${callsTruncated ? '，窗口已截断——更早的留档未取回' : ''}`,
    ];
    if (callsByKey.length) {
      parts.push('', table('按 key', callsByKey.map((row) => ({
        name: row.keyName || row.keyId || '未知',
        count: row.count,
        failed: row.failed,
        avgMs: row.avgMs,
        maxMs: row.maxMs,
      }))));
    }
    if (callsByTool.length) {
      parts.push('', table('按工具（慢的在前）', callsByTool.slice(0, 5).map((row) => ({
        name: row.tool || '未知工具',
        count: row.count,
        failed: row.failed,
        avgMs: row.avgMs,
        maxMs: row.maxMs,
      }))));
    }
    if (callsByHour.length) {
      // 小时段：名字用 HH:00 UTC（与面板一致），不发 epoch 数字——摘要要能直接贴进工单。
      parts.push('', table('按小时（UTC）', callsByHour.slice(0, 8).map((row) => ({
        name: `${utcHourMinute(row.hour)} UTC`,
        count: row.count,
        failed: row.failed,
        avgMs: row.avgMs,
        maxMs: row.maxMs,
      }))));
    }
    parts.push('', `> 生成时间 ${formatUtcDateTime(Date.now())}（UTC）；数字为本次取回的窗口内统计，非全量账本。`);
    await copyWithToast(parts.join('\n'), '调用摘要');
  }, [filteredCalls, selectedKeyId, keys, callWindow, callStatus, callMinMs, callKeyword, callsScanned, callsSource, callsTruncated, callsByKey, callsByTool, callsByHour]);

  const callKeyOf = useMemo(() => {
    const map = new Map<McpCallRow, string>();
    sortedCalls.forEach((call, idx) => {
      map.set(call, `${call.at}-${call.requestId ?? idx}`);
    });
    return (call: McpCallRow, fallbackIdx?: number) =>
      map.get(call) ?? `${call.at}-${call.requestId ?? fallbackIdx ?? 0}`;
  }, [sortedCalls]);

  // ─────────────────────────── 四态早退 ───────────────────────────────────
  return { token, permissionsLoaded, sessionExpired, canView, permissionsFailed, endpointUrl, auditRetentionDays, overview, tools, actionCount, writeActionCount, overviewDoctorCollapsed, overviewSplitWidth, filteredActionCount, OVERVIEW_SPLIT_MIN_WIDTH, OVERVIEW_SPLIT_MAX_WIDTH, startOverviewSplitResize, setOverviewSplitWidth, OVERVIEW_SPLIT_DEFAULT_WIDTH, onOverviewSplitKeyDown, setOverviewDoctorCollapsed, readyCount, healthSteps, setActiveTab, doctorRunning, runDoctor, doctorReport, keys, doctorInput, callsRetentionDays, doctorRef, setProbePasteOpen, setProbePasteError, probePasteOpen, probeDraft, setProbeDraft, confirmProbePaste, probePasteError, verifyCommands, resourceTemplates, toolView, filteredTools, toolActionRows, activeTool, selectedAction, toolCatalogTab, setToolCatalogTab, resources, prompts, toolFilterActive, setToolView, toolKeyword, setToolKeyword, toolFilter, setToolFilter, setSelectedTool, setSelectedAction, setSelectedKeyId, jumpToAudit, canIssue, openIssueFormForTool, replayArgs, replayArgsTruncated, setReplayArgs, replayCommand, setReplayArgsTruncated, inputSchemaProps, sampleCall, authMode, setAuthMode, onboardingSecret, activeKey, setLiveProbeKey, client, copiedClientConfig, copiedClientName, calls, clientsSplitWidth, filteredClients, clientKeyword, setClientKeyword, clientKindFilter, setClientKindFilter, selectedClient, setSelectedClient, CLIENTS_SPLIT_MIN_WIDTH, CLIENTS_SPLIT_MAX_WIDTH, startClientsSplitResize, setClientsSplitWidth, CLIENTS_SPLIT_DEFAULT_WIDTH, onClientsSplitKeyDown, clientConfig, setCopiedClientConfig, setCopiedClientName, generatedClient, detectCommand, clientSurface, setClientSurface, usageTotal, filteredKeys, usageSeries, usagePeak, formOpen, formRef, keyFormKeyDown, editingId, draft, templateFrom, setIssueDrawerOpen, setFormOpen, formNameRef, setDraft, caller, limits, activeCap, applyTempScope, tempScopeApplied, defaultCredentialScope, overrideToolOptions, overrideActionOptions, scopePreviewLoading, runScopePreview, scopePreviewError, scopePreviewModel, allowedToolsExpanded, ALLOWED_TOOLS_REVEAL_STEP, setAllowedToolsExpanded, submitting, draftMissing, submitDraft, canExportProd, issuingExportToken, issueMcpExportToken, mcpExportToken, nearLimitOnly, kpi, setNearLimitOnly, keyKeyword, setKeyKeyword, keyStatusFilter, setKeyStatusFilter, keySort, setKeySort, keysLoading, keysDenied, keysDisabled, keysFailed, loadKeys, selectedKeyId, openIssueForm, copyKeySecret, setAuditViewMode, openEditForm, runRotate, canRevoke, runRevoke, inspectorTab, setInspectorTab, openIssueFormFromTemplate, callsLoading, overviewCollapsed, toggleOverview, loadCalls, inspectorWidth, INSPECTOR_MIN_WIDTH, INSPECTOR_MAX_WIDTH, startInspectorResize, setInspectorWidth, INSPECTOR_DEFAULT_WIDTH, onInspectorHandleKeyDown, openResourcesFromAudit, openConfigCenterFromAudit, openConnectionsFromAudit, callKeyOf, replayCallFromAudit, locateKeyFromLedger, filteredCalls, callsSource, callsByKey, callsByTool, callsByHour, auditViewMode, activeTab, usageTrend, usageTrendLoading, loadUsageTrend, callsLoaded, callsScanned, callFilterActive, callsTruncated, callsFailed, callsLimit, callsLoadingMore, loadMoreCalls, setAuditAnalyticsOpen, callFiltersDraft, setCallKeyword, setCallWindow, setCallStatus, setCallMinMs, setCallSort, setCallPage, callKeyword, callWindow, callStatus, callMinMs, liveEnabled, setLiveEnabled, exportCalls, exportingCalls, copyAuditDigest, callsDenied, callsDisabled, sortedCalls, callSort, expandedCall, callPage, callPageSize, setCallPageSize, scrollAuditTableToTop, setExpandedCall, pendingStageFocus, auditAnalyticsOpen, auditAnalyticsTab, setAuditAnalyticsTab, stageRef, overviewLoading, overviewDenied, overviewDisabled, overviewFailed, loadOverview, toggleSignal, signalCollapsed, signalNodes, onTabKeyDown, tabRefs, secretModal, setSecretModal, secretRef, selectSecretText, copySecret, setOnboardingSecret, downloadEnv, secretConfigOpen, setSecretConfigOpen, liveProbeKey, issueDrawerOpen, quickActions };
}

export type McpWorkbenchModel = ReturnType<typeof useMcpWorkbench>;
