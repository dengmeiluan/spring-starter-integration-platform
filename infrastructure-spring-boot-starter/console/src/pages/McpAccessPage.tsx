import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  Alert,
  AutoComplete,
  Button,
  Checkbox,
  Dropdown,
  Input,
  InputNumber,
  Modal,
  Segmented,
  Select,
  Space,
  Switch,
  Tooltip,
  Typography,
} from 'antd';
import {
  BarChartOutlined,
  DownloadOutlined,
  InfoCircleOutlined,
  ReloadOutlined,
  SafetyCertificateOutlined,
} from '@ant-design/icons';
import type { InputRef } from 'antd';
// 2026-11-20 板块打通（05 审计→连接中心）：跳转出口走 react-router shim 的
// useNavigate + crossModuleNav 的 CONNECTIONS 白名单通道（Sources/平台链接同款双轨）。
import { useNavigate } from 'react-router';
import { CodeBlock } from '../components/console/CodeBlock';
import { ConsoleDrawer } from '../components/ConsoleDrawer';
import { FoldSection } from '../components/FoldSection';
import { ShowMoreRow } from '../components/console/ShowMoreRow';
import { ResetFiltersButton } from '../components/console/ResetFiltersButton';
import { SearchInput } from '../components/SearchInput';
import { PanelSkeleton } from '../components/console/PanelSkeleton';
import { ConsoleTable, type ConsoleSortState } from '../components/table/ConsoleTable';
import { ReadoutBand } from '../components/ReadoutBand';
import { KeyValueList } from '../components/KeyValueList';
import { CopyButton } from '../components/CopyButton';
import { UnifiedSecurityAuditPanel } from '../features/audit/UnifiedSecurityAuditPanel';
import {
  MCP_IP_ALLOWLIST_POSTURE_NOTE,
  ipAllowlistPostureMeta,
} from '../features/mcp/ipAllowlistPosture';
import { confirmAction } from '../components/confirmAction';
import { PageMasthead } from '../components/PageMasthead';
import { isFeatureDisabled, isPermissionDenied } from '../features/apiError';
import {
  buildConfigCenterUrl,
  buildConnectionUrlQuery,
  CONNECTIONS_PATH,
  postCrossModuleNavToHost,
  RESOURCE_LOCATOR_PATH,
} from './crossModuleNav';
import {
  DOCTOR_SCHEMA_VERSION,
  parseProbeOutput,
  runMcpDoctor,
  usableKeyCount,
  type DoctorInput,
  type DoctorReport,
  type ProbeEvidence,
} from './mcpDoctor';
import {
  exportMcpCallsCsv,
  getMcpOverview,
  getMcpUsageTrend,
  issueMcpKey,
  listMcpKeyCalls,
  listMcpKeys,
  revealMcpKeySecret,
  revokeMcpKey,
  rotateMcpKey,
  scopePreview,
  updateMcpKey,
  type McpCallKeySummary,
  type McpCallHourSummary,
  type McpCallToolSummary,
  type McpCallRow,
  type McpCaller,
  type McpKeyLimits,
  type McpKeyRecord,
  type McpKeySpecInput,
  type McpOverview,
  type McpRoleCap,
  type McpToolRow,
  type McpScopePreview,
  type McpActionPolicy,
  type McpUsageTrendResponse,
} from '../api/mcp';
import { ApiError, resolveContextPath } from '../api/request';
import {
  downloadSpecForClientConfig,
  generateClientConfig,
  resolveMcpEndpointUrl,
  type McpAuthMode,
} from './mcp/clientConfigGenerator';
import { McpLiveProbeDrawer } from './mcp/McpLiveProbeDrawer';
import { McpKeyIssueDrawer } from './mcp/McpKeyIssueDrawer';
import { McpSetupTab } from './mcp/McpSetupTab';
import { McpKeysTab } from './mcp/McpKeysTab';
import { McpAuditTab } from './mcp/McpAuditTab';
import { authorizeDbxExport, exchangeDbxExportToken } from '../api/infrastructure';
import { EmptyState } from '../components/EmptyState';
// 2026-11-19 R33：本页 toast 反馈迁 notify 单源（ConsoleApp 全局挂载的 sonner Toaster）。
// 为什么迁：message.useMessage() 的 holder 渲染在页面里，与 sonner 并存就是两条
// 反馈链路；且 notify 才有「附动作按钮」能力（R11/R24 的载体）。文案逐字不变；
// messageApi.error 无 error 语气档，统一落最近警示档 warning（R23a 同口径）。
import { notify } from '../components/notice';
import { consolePrefsStorage } from '../store/consolePrefs.ts';
import { QuickCommandPalette, type QuickAction } from '../components/CommandPalette';
import SemanticTag, { DraftBadge } from '../components/SemanticTag';
import SessionExpiredNotice from '../components/SessionExpiredNotice';
import ConsoleSessionGate from '../components/ConsoleSessionGate';
import { PermissionStateResult } from '../components/PermissionStateResult';
import { SplitterHandle } from '../components/SplitterHandle';
import { usePanelSplitWidth } from '../features/usePanelSplitWidth';
import { useAuthStore } from '../store/auth';
// 04 读数区收起：与服务配置页同一个 hook、各自偏好键（606px 宿主内高下读数带占半屏）。
import { useChromeCollapse } from '../hooks/useChromeCollapse';
// 2026-11-19 草稿三件套：审计五项筛选刷新不丢（对标 ES 控制台法则 12/13）。
import { useScopedDraft } from '../hooks/useScopedDraft';
// 2026-11-19 表单弹窗 Enter=提交：IME 组合/校验闸/确认层让路由 hook 把守（CMP R10，ES 法则 20）。
import { useModalEnter } from '../hooks/useModalEnter';
import { copyWithToast } from '../utils/manualCopy';
import { exportDateStamp, formatClock, formatDuration, formatEpochMillis, formatUtcDateTime, utcDay, utcHourMinute } from '../utils/datetime.ts';
import { downloadText } from '../features/table-align/tableExport';
// 2026-11-20：JSON 代码块着色分词（纯函数，带独立单测 configLineTokenize.test.ts）。
// 跨 feature 只读引用——与上方 tableExport 同形态；不动 config-center 任何可变物。
import { jsonLineTokens } from '../features/config-center/configLineTokenize';
// 2026-11-21 K7（凭据细粒度收窄）：字段目录/归一/试算视图模型/回显摘要的纯函数层，
// 独立单测 mcpScopePolicy.test.ts。跨域 import 同 RedisProbeDrawer 先例（合法）。
// 波8 B1 追加：预设档位（SCOPE_PRESETS/matchScopePreset）与按连接覆盖（normalize/
// 提交载荷）——「细维度」诉求的快捷方式与完整答案。
import {
  SCOPE_FIELD_GROUPS,
  SCOPE_OVERRIDE_MATCH_KEYS,
  SCOPE_PRESETS,
  buildScopePreviewModel,
  matchScopePreset,
  normalizeFieldSelection,
  normalizeNamespaces,
  normalizeScopeOverrides,
  scopeNarrowingSummary,
  scopeOverrideMatchSummary,
  scopeOverridesForSubmit,
  scopePayloadForSubmit,
  type ScopeOverrideDraft,
  type ScopeOverrideMatchKey,
} from '../features/mcp/scopePolicyView';
// 2026-11-21 R166（类型色卡单点）：工具详情「参数定义」表的类型列走 typeTagProps——
// 与资源中心结构 diff/列详情同源（「类型=身份，跨页恒同色」，见 typeTone.ts 头注释）。
import { typeTagProps } from '../features/shared/typeTone';

/**
 * MCP 接入控制台（2026-11-17 五工作台重做）。
 *
 * <h3>为什么从「只读工具面」改成「接入控制台」</h3>
 * 上一版只有一个 `GET /overview`：它能让「生产写禁止」这条硬不变量可见（那仍然是对的，
 * 见下方 PRODUCTION_WRITE_LABEL），但**签发、轮换、撤销、看调用留档都只能在 yml 里做**。
 * 参考实现（es-rebuild 的 McpPanel）把这件事做成了产品面：三接入面 + 面板签发 +
 * 配额 + 调用审计 + 客户端矩阵。本轮按 `.recon/mcp-alignment.md` §A 的 IA 复刻五工作台，
 * 并按 `docs/MCP.md` §8.3 保留本仓三条差异：
 * <ol>
 *   <li>**生产写禁令不变**——签发面板只改变「谁拿得到 key」，不改变「写能不能出生产」；</li>
 *   <li>工具面是 **5 组 / 15 动作**，不是参考实现的 130 个 ES 动作；</li>
 *   <li>**没有「浏览器裸凭据直连」这一面**——本仓 console 的写能力一律经服务端，
 *       所以三接入面是「服务端 HTTP / stdio 桥 / 本地 CLI」，而不是「浏览器页面内桥」。</li>
 * </ol>
 *
 * <h3>信号链是全页唯一的「图」</h3>
 * `客户端 → 传输 → 身份 → 范围 → 留档` 五个节点，点击各自跳到负责它的工作台。
 * 它存在的理由只有一个：把「**签发的范围 = 端点实际执行的范围**」变成一条看得见的链路。
 * 再加第二张图（流程/架构）就会把这条链路的信号淹掉——所以整页只有这一处图形化表达。
 *
 * <h3>为什么砍掉「工具试跑」表单</h3>
 * 参考实现的试跑价值建立在 130 个 ES 动作 + 大量 schema 参数上；本仓工具面 5 组、
 * 每组 2–4 个动作、参数少，试跑表单的维护成本高于收益，而且必须发**真实请求**
 * （不能造假响应）才诚实。本期明确砍掉，并在工具目录里写明「试跑请用 CLI / curl」。
 *
 * <h3>状态四态不许合并</h3>
 * 加载中 = 骨架；失败 = 原因 + 重试；403 = 权限串（无重试按钮）；404 = 功能未开
 * （改宿主配置才有用）。把四者混成一句「请求失败」会让人反复重试一个永远不会成功的请求
 * ——这条纪律来自服务配置中心那一轮的事故，这里照搬。
 */

interface InputSchemaPropRow {
  name: string;
  type: string;
  description: string;
  required: boolean;
}

interface ToolCatalogRow {
  rowId: string;
  toolName: string;
  action: string | null;
  actionCount: number;
  readOnly: boolean;
  write: boolean;
}

const VIEW_PERMISSION = 'infra:mcp:overview';
const ISSUE_PERMISSION = 'infra:mcp:key:issue';
const REVOKE_PERMISSION = 'infra:mcp:key:revoke';
/**
 * 生产导出的超管权限（2026-11-24）：与后端 `ProductionExportProperties.PERMISSION` 同名同义。
 * 页面只负责「有权限才显示入口」；真正的三层判定（权限/网段/签名）在服务端。
 */
const EXPORT_PROD_PERMISSION = 'infra:connection:export-production';
/** 生产写口径：硬策略，不是配置项。页面上必须能看见（工具目录与接入总览各一处）。 */
const PRODUCTION_WRITE_LABEL = '生产写禁止';

/**
 * 调用留档的「数据口径」说人话。
 *
 * <p>服务端给的是 token（`persistent` / `key-recent-calls` / 其它未标注值），直接印在页面上
 * 读者只看到个英文单词，而**它决定了能不能翻到更早的留档**——这是要能看懂的。
 */
/**
 * 机器标识的断行点（2026-11-26）：接入面矩阵的入口/身份列只有 ~120px，
 * `overflow-wrap: anywhere` 会把 `INFRA_MCP_TOKEN` 断成 `TOKE/N`、URL 断在随机字符。
 * 在 `/ _ :` 之后补 <wbr>（不含 `.`——IP/域名的点断开会更难读），浏览器优先在这些
 * 语义边界换行；仍放不下才回落到 anywhere。
 */
const withBreakHints = (text: string): React.ReactNode[] => {
  const parts = text.split(/([/_:])/).filter(Boolean);
  return parts.map((part, index) => (
    /^[/_:]$/.test(part)
      ? <React.Fragment key={index}>{part}<wbr /></React.Fragment>
      : <React.Fragment key={index}>{part}</React.Fragment>
  ));
};
const describeCallsSource = (source: string): { label: string; hint: string } => {
  if (source === 'persistent') {
    return {
      label: '持久化留档',
      hint: '来自审计表，能按时间窗 / 关键字翻页查更早的记录。',
    };
  }
  if (source === 'key-recent-calls') {
    return {
      // 摘要卡一行内放得下（完整口径在 hint 里）——旧文案在卡片里被省略号吃掉了尾词。
      label: 'key 上的最近调用预览',
      hint: '取的是 key 上记的最近几条，不是独立审计导出，翻不到更早的。',
    };
  }
  return {
    label: '服务端未标注',
    hint: '这个宿主返回的留档没带口径字段（旧版本或未实现），因此不保证能翻页。',
  };
};

type WorkbenchKey = 'overview' | 'tools' | 'clients' | 'keys' | 'audit';

interface Workbench {
  key: WorkbenchKey;
  no: string;
  label: string;
  /** rail 在窄档用的正式短名（不让浏览器省略成「01 接…」） */
  railLabel: string;
  eyebrow: string;
  title: string;
  desc: string;
}

/**
 * 五个工作台（固定 5 个，不增不减）。
 *
 * 顺序即信息架构：先回答「连得上吗」（01）、再「能调什么」（02）、
 * 再「我怎么接进来」（03）、再「谁拿得到钥匙」（04）、最后「谁调了什么」（05）。
 * 每栏的副标题都写清「它回答什么问题」，因为五个 tab 的名字本身并不自解释。
 */
const WORKBENCHES: Workbench[] = [
  {
    key: 'overview',
    no: '01',
    label: '接入总览',
    // rail 在窄档用正式短名：让浏览器省略会得到「01 接…」——那不是信息，是噪声
    railLabel: '接入',
    // 2026-12-01：eyebrow 与标题同词（接入 / 连接 MCP）是纯重复，标题自承其重；
    // 其余页签保留一句定位（与标题不同词），空值时舞台头不渲染 eyebrow。
    eyebrow: '',
    title: '连接 MCP',
    // 2026-11-24 v3.16：768 实测这句枚举四种形态时折成 2 行（37px）——而下面「4 种接入面」
    // 表格已逐行列出每种形态的入口/身份/边界，描述里再枚举一遍纯属重复占高。
    desc: '确认端点、传输方式与鉴权；四种接入形态共用同一套工具与权限',
  },
  {
    key: 'tools',
    no: '02',
    label: '工具目录',
    railLabel: '工具',
    eyebrow: '工具目录',
    title: '工具目录',
    desc: '按工具组查看动作权限矩阵、入参结构、只读资源与引导提示词；写动作恒为「生产写禁止」',
  },
  {
    key: 'clients',
    no: '03',
    label: '客户端接入',
    railLabel: '客户端',
    eyebrow: '客户端接入',
    title: '客户端接入',
    desc: '选一个 Agent，复制官方配置或检测命令；配置路径与片段类型都是它自己的规矩',
  },
  {
    key: 'keys',
    no: '04',
    label: '密钥',
    railLabel: '密钥',
    eyebrow: '密钥',
    title: '密钥',
    desc: '按登录人、角色、连接与工具白名单签发；明文只在签发/轮换时显示一次',
  },
  {
    key: 'audit',
    no: '05',
    label: '调用审计',
    railLabel: '审计',
    eyebrow: '调用审计',
    title: '调用审计',
    desc: '每次调用留档方法、工具、IP、UA、HTTP 与 requestId——一条调用一条记录',
  },
];

interface SignalNode {
  key: string;
  label: string;
  main: string;
  sub: string;
  tab: WorkbenchKey;
}

/**
 * 客户端矩阵（取自 `.recon/mcp-alignment.md` §D 的 20 项，裁到本仓真实可用的 15 项 + 边界块）。
 *
 * 裁掉的是纯 ES 工作台入口（DBX 边界保留成「不是客户端」的说明块）。每项四个字段：
 * `configPath` 是官方配置文件位置（CLI 类可写入的也标它），`snippet` 是片段类型，
 * `kind` 是它和 MCP 的关系（CLI 可写入 / CLI 手动粘贴 / IDE 配置文件 / 桌面 GUI /
 * stdio 桥 / 非客户端）。「CLI 手动粘贴」= CLI 在场但 install --write 拒写
 * （YAML/Bash 语法配置，与 infra-mcp-cli.mjs 的 refusalReason 同判）——诚实档，
 * 不与「CLI 可写入」混标（R168）。
 */
interface ClientProfile {
  id: string;
  name: string;
  kind: string;
  configPath: string;
  snippet: 'json' | 'toml' | 'command' | 'yaml' | 'ui' | 'none';
  /**
   * UI 添加型专属（snippet: 'ui'）：设置界面路径 + 操作步骤，渲染成步骤小卡而非代码块。
   * 这类客户端没有「可复制的配置文件」，给 JSON 片段只会诱导用户去找不存在的文件。
   */
  uiSteps?: string[];
  note: string;
}

const CLIENTS: ClientProfile[] = [
  /*
   * 2026-11-23 v3.6：本地**单文件 EXE** 接法（与 DBX 的 dbx-mcp.exe 同形态）。
   *
   * <p>为什么单列一条：其余 33 家全是「远程 HTTP」或「node + stdio 桥」，都要求
   * 客户端机器装了 Node 或能连内网端点；EXE 是**双击即用、无运行时依赖**的那条路
   * （用户实拍 DBX 配置页指的就是这种形态）。产物由 `mcp/build-exe.mjs` 用 Node 官方
   * SEA 构建，CI 三平台产出 artifact。
   *
   * <p>凭据纪律不变：EXE 内**不含**任何 token，URL/token 全部由客户端 env 注入——
   * 与「生产可写凭证永不暴露」同一条底线。
   */
  { id: 'generic-http', name: '通用 HTTP', kind: '通用远程 MCP', configPath: '（任意支持 streamable HTTP 的客户端）', snippet: 'json', note: '只有 mcpServers + Authorization: Bearer 两个约定，别的都靠客户端自己' },
  { id: 'claude-code', name: 'Claude Code', kind: 'CLI 可写入', configPath: '项目 .mcp.json 或 ~/.claude.json', snippet: 'command', note: 'claude mcp add --transport http 一条命令写进项目配置' },
  // 与 claude-code 是两个产品：桌面版只认 mcpServers，且改完必须**完全退出**再启动。
  // 这张表与 mcp/infra-mcp-cli.mjs 的 --client 清单必须逐字一致（守卫：mcpAccessPageContract）。
  { id: 'claude-desktop', name: 'Claude Desktop', kind: '桌面 GUI', configPath: '%APPDATA%\\Claude\\claude_desktop_config.json（macOS: ~/Library/Application Support/Claude/）', snippet: 'json', note: '只认 mcpServers；改完要完全退出再启动（关窗口不算）' },
  { id: 'cursor', name: 'Cursor', kind: 'IDE / 配置文件', configPath: '~/.cursor/mcp.json', snippet: 'json', note: '全局配置，改完需重启窗口才会重新握手' },
  { id: 'vscode', name: 'VS Code', kind: 'IDE / 配置文件', configPath: '.vscode/mcp.json', snippet: 'json', note: '用 servers 而不是 mcpServers，且 type 可写 http/sse' },
  { id: 'windsurf', name: 'Windsurf', kind: 'IDE / 配置文件', configPath: '~/.codeium/windsurf/mcp_config.json', snippet: 'json', note: '配置文件叫 mcp_config.json，不是 mcp.json' },
  { id: 'codex', name: 'Codex', kind: 'CLI 可写入', configPath: '~/.codex/config.toml', snippet: 'toml', note: 'TOML 表 [mcp_servers.<name>]，不是 JSON' },
  { id: 'deepseek-runtime', name: 'DeepSeekRuntime', kind: 'CLI 手动粘贴', configPath: 'cordis.yml', snippet: 'yaml', note: '插件条目 dsh-mcp-client，transport 写 streamable-http（YAML 配置，install --write 拒写）' },
  { id: 'opencode', name: 'OpenCode', kind: 'CLI 可写入', configPath: '~/.config/opencode/opencode.json', snippet: 'json', note: 'mcp.servers + type: remote（不是 http）' },
  { id: 'trae', name: 'TRAE', kind: 'CLI 可写入', configPath: '.trae/mcp.json', snippet: 'json', note: '项目级配置，随仓库走' },
  { id: 'codebuddy', name: 'CodeBuddy Code CLI', kind: 'CLI 可写入', configPath: '~/.codebuddy/.mcp.json', snippet: 'json', note: 'mcpServers + type: http' },
  { id: 'qoder', name: 'Qoder', kind: 'CLI 可写入', configPath: '~/.qoder/settings.json', snippet: 'json', note: 'settings.json 里的 mcpServers 段' },
  { id: 'cherry-studio', name: 'Cherry Studio', kind: '桌面 GUI', configPath: '设置 → MCP 服务器（面板）', snippet: 'ui', uiSteps: ['打开 设置 → MCP 服务器 → 添加服务器', '类型选 StreamableHTTP，粘贴端点 URL', 'Token 栏粘贴完整 key（也可切到 JSON 页签粘贴片段）'], note: '没有配置文件可改，一切在设置面板里点出来' },
  { id: 'antigravity', name: 'Antigravity', kind: 'IDE / 配置文件', configPath: '~/.gemini/config/mcp_config.json', snippet: 'json', note: '挂在 gemini 配置目录下，与 Gemini CLI 分住同一层' },
  // 2026-11-20 用户实报「罗列的客户端不够全」补的 7 家：每家 configPath 均按官方文档核实，
  // 宁可少而准——没核实到官方出处的（如部分国产插件的文件路径）不进这张表。
  { id: 'gemini-cli', name: 'Gemini CLI', kind: 'CLI 可写入', configPath: '~/.gemini/settings.json', snippet: 'json', note: 'mcpServers 只是 settings.json 里的一个键，不能整文件替换' },
  { id: 'cline', name: 'Cline', kind: 'VS Code 插件', configPath: '~/.cline/data/settings/cline_mcp_settings.json', snippet: 'json', note: '有专用的 cline_mcp_settings.json，与 VS Code 自己的 mcp.json 是两本账' },
  { id: 'roo-code', name: 'Roo Code', kind: 'VS Code 插件', configPath: '.roo/mcp.json（项目级）', snippet: 'json', note: 'Cline 系分叉，但认项目级 .roo/ 目录而不是全局文件' },
  { id: 'zed', name: 'Zed', kind: '编辑器 / 配置文件', configPath: '~/.config/zed/settings.json', snippet: 'json', note: '键叫 context_servers 而非 mcpServers，HTTP 端点要经 mcp-remote 桥' },
  { id: 'goose', name: 'Goose', kind: 'CLI 手动粘贴', configPath: '~/.config/goose/config.yaml', snippet: 'yaml', note: 'MCP server 在它那里叫 extension，配在顶级 extensions 键下（YAML 配置，install --write 拒写）' },
  { id: 'copilot-agent', name: 'Copilot Coding Agent', kind: '仓库托管', configPath: '.github/mcp.json（仓库根）', snippet: 'json', note: '随仓库走：PR / issue 里的 agent 读它，本地 IDE 不读这份' },
  { id: 'jetbrains', name: 'JetBrains AI Assistant', kind: 'IDE / 设置界面', configPath: 'Settings | AI | MCP（2025.1+）', snippet: 'ui', uiSteps: ['打开 Settings | AI | MCP（2025.1 起内置，无需插件）', 'Add Server 选 Streamable HTTP，填端点 URL 与 Authorization 头', '也可用 Import 从 Claude Desktop 的配置一键带入'], note: '没有独立配置文件，GUI 里加，还能一键导入 Claude Desktop 配置' },
  // 2026-11-21 波8 R162 名册扩展（CLI 侧 mcp/infra-mcp-cli.mjs 先落地，页面这边补齐
  // 对账——守卫「页面与 CLI 的 --client 清单必须一致」）。每家 configPath 按官方文档
  // 核实（铁律同上批：无官方出处不进清单）；片段形态与 CLI 侧 configFor 同判例。
  { id: 'continue', name: 'Continue', kind: 'IDE 插件', configPath: '~/.continue/config.yaml', snippet: 'yaml', note: 'mcpServers 是 YAML 列表（name/command/args/env）；远程 headers 无官方文档，走 stdio 桥' },
  { id: 'kilo-code', name: 'Kilo Code', kind: 'CLI 可写入', configPath: '~/.config/kilo/kilo.json', snippet: 'json', note: '清单嵌在 mcp 键下（OpenCode 系血统），远程条目 type: remote + headers' },
  { id: 'q-cli', name: 'Amazon Q Developer CLI', kind: 'CLI 可写入', configPath: '~/.aws/amazonq/mcp.json', snippet: 'json', note: '远程 http 只支持 OAuth/开放端点（headers 无官方文档），接入走 stdio 桥' },
  { id: 'crush', name: 'Crush', kind: 'CLI 手动粘贴', configPath: '~/.config/crush/crushrc', snippet: 'command', note: '配置是 crushrc（Bash 语法），官方接法就是 mcp add 命令行；旧 JSON 格式已 deprecated（install --write 拒写，片段手动粘贴执行）' },
  { id: 'warp', name: 'Warp', kind: 'CLI 可写入', configPath: '~/.warp/.mcp.json', snippet: 'json', note: '远程条目官方示例就是 url + headers（无 type/command 即远程），Bearer 可直连' },
  // 2026-11-21 波9 名册扩展（29→33，与 mcp/infra-mcp-cli.mjs 同批对账——守卫「页面与 CLI 的
  // --client 清单必须一致」）。四家官方文档全核实（铁律同上批：无官方出处不进清单）；
  // 四家 install --write 均可写（键结构清晰、JSON 深度合并可直达），kind 标「CLI 可写入」。
  // GitHub Copilot CLI：~/.copilot/mcp-config.json 顶层 mcpServers，远程条目 type:http+url+headers
  // （docs.github.com/en/copilot/how-tos/copilot-cli/customize-copilot/add-mcp-servers）。
  // 与 copilot-agent（.github/mcp.json 仓库托管）是两个客户端两条路径，不重复。
  { id: 'copilot-cli', name: 'GitHub Copilot CLI', kind: 'CLI 可写入', configPath: '~/.copilot/mcp-config.json', snippet: 'command', note: 'copilot mcp add --transport http 一条命令写进用户级配置；与 copilot-agent（仓库托管）是两条路径' },
  // Amp（Sourcegraph）：键是字面量 "amp.mcpServers"（点号在键名内、非嵌套），远程条目
  // url+headers 即远程、无 type 键（ampcode.com/docs/customize/mcp）；官方命令
  // amp mcp remote add <name> <url> --auth bearer。
  { id: 'amp', name: 'Amp', kind: 'CLI 可写入', configPath: '~/.config/amp/settings.json', snippet: 'json', note: '键是字面量 amp.mcpServers（点号在键名内，不是嵌套对象）；远程条目 url+headers 即远程，无 type 键' },
  // Droid（Factory）：用户级 ~/.factory/mcp.json 顶层 mcpServers，远程条目 type:http+url+headers
  // （docs.factory.com/harness/mcp）；官方命令 droid mcp add <name> <url> --type http --header …。
  { id: 'droid', name: 'Droid', kind: 'CLI 可写入', configPath: '~/.factory/mcp.json', snippet: 'json', note: 'mcpServers + type: http；官方命令 droid mcp add --type http --header Authorization' },
  // Augment Code / Auggie：Auggie CLI 的 ~/.augment/settings.json 顶层 mcpServers，远程条目
  // type:http+url+headers（docs.augmentcode.com/setup-augment/mcp + /cli/integrations）；
  // VS Code 插件侧走 Settings 面板 / Easy MCP。CLI 命令 auggie（无 mcp add 子命令，运行期 --mcp-config 覆盖）。
  { id: 'augment', name: 'Augment Code / Auggie', kind: 'CLI 可写入', configPath: '~/.augment/settings.json', snippet: 'json', note: 'mcpServers + type: http；VS Code 插件侧在 Settings 面板 / Easy MCP 里加' },
  // 2026-11-20 zcode 接入战役（与 mcp/infra-mcp-cli.mjs 的 --client 清单同批；CLI 侧条目
  // 先落地，页面这边补齐对账）：服务器清单嵌在 mcp.servers 层（不是顶层 mcpServers）；
  // http 直连会被其严格校验拒绝，须走 stdio 桥；Windows 下 command 须写 node 绝对路径。
  { id: 'zcode', name: 'ZCode', kind: 'CLI 可写入', configPath: '~/.zcode/cli/config.json', snippet: 'command', note: '清单在 mcp.servers 层（非顶层 mcpServers）；http 直连被其严格校验拒绝，须走 stdio 桥；Windows 的 command 须 node 绝对路径' },
  // note 环境变量名 2026-11-20 纠错：这里原来写 ESQ_MCP_URL/ESQ_MCP_TOKEN（es-rebuild 拷贝残留），
  // 桥实际读的是 INFRA_MCP_URL/INFRA_MCP_TOKEN（mcp/infra-mcp-stdio.mjs 与下载 .env 同名）。
  { id: 'stdio-bridge', name: 'stdio 桥', kind: 'stdio 桥', configPath: '指向本仓 mcp/infra-mcp-stdio.mjs', snippet: 'command', note: '给只支持 stdio 的客户端用：command: node + INFRA_MCP_URL/INFRA_MCP_TOKEN' },
  { id: 'local-node', name: '本地 Node CLI', kind: '本机直连', configPath: 'mcp/infra-mcp-cli.mjs', snippet: 'command', note: 'probe/install 两条命令，零依赖、可直接排障' },
  {
    id: 'not-a-client',
    name: 'MCP Server 不是客户端',
    kind: '非客户端',
    configPath: '—',
    snippet: 'none',
    note: '本控制台本身就是 MCP Server（/mcp 由它提供）。它不消费自己的工具面，所以这里没有「把它配进来」这回事',
  },
];

/**
 * 客户端家数的**唯一口径**。
 *
 * <p>`CLIENTS` 里混着最后那张「MCP Server 不是客户端」的边界说明卡（`snippet: 'none'`），
 * 它不是客户端。此前三处各自算：信号链用过滤后的 16，左轨角标与矩阵表头用
 * `CLIENTS.length` 得 17 —— 同一屏出现两个家数，读者只能猜哪个对。
 * 现在统一读这里。
 */
const CLIENT_COUNT = CLIENTS.filter((client) => client.snippet !== 'none').length;
const REAL_CLIENTS = CLIENTS.filter((client) => client.snippet !== 'none');

type ClientKindCategory = 'all' | 'cli' | 'ide' | 'gui' | 'bridge';
const clientCategoryOf = (profile: ClientProfile): Exclude<ClientKindCategory, 'all'> => {
  if (profile.kind.includes('CLI')) return 'cli';
  if (profile.snippet === 'ui' || profile.kind.includes('GUI')) return 'gui';
  if (
    profile.kind.includes('IDE')
    || profile.kind.includes('插件')
    || profile.kind.includes('编辑器')
    || profile.kind.includes('仓库')
  ) {
    return 'ide';
  }
  return 'bridge';
};

/**
 * 凭据口径四档（2026-11-20，wireName 与后端 McpCredentialScope 逐字一致）。
 *
 * <p>它回答的问题是「这把 key 调工具时，信封里的凭据字段露到哪一层」。full 是存量
 * 默认档（无该字段的旧 key 一律按它解释，行为零变化），所以**full 不显示徽标**——
 * 全量台账里绝大多数是 full，逐卡挂「全量」徽标只会把真正受限的那几把淹没。
 */
const CREDENTIAL_SCOPES: Array<{ value: string; label: string; note: string }> = [
  { value: 'full', label: '完整（默认）', note: '全量凭据字段：连接串、账号、配置细节与揭示能力都按 key 本身的权限走——存量 key 的零变化档。' },
  { value: 'endpoint-account', label: '连接串+账号', note: '连接串与账号可见，配置细节与揭示能力不透。' },
  { value: 'endpoint', label: '仅连接串', note: '只露连接串摘要，账号、配置细节与揭示能力全部不透。' },
  { value: 'meta', label: '仅元数据', note: '零凭据：只剩名称、环境、健康态这类目录元信息。' },
];

/** 台账徽标文案（任务口径：只标非 full 档，full 不渲染）。 */
const CREDENTIAL_SCOPE_BADGES: Record<string, string> = {
  'endpoint-account': '连接串+账号',
  endpoint: '仅连接串',
  meta: '仅元数据',
};

/**
 * 覆盖条件值的输入提示（按 matchKey 分档）：三键自由输入走 Input；tool 的值是
 * 工具名（编辑器里改走工具清单 Select，此表只兜 placeholder 口径）、action 的值
 * 是动作名（AutoComplete 自由输入，全集前端没有——提示给示例而非枚举）。
 */
const OVERRIDE_VALUE_PLACEHOLDERS: Record<ScopeOverrideMatchKey, string> = {
  productType: '如 MYSQL',
  environment: '如 prod',
  connectionId: '连接 ID',
  tool: '工具名（如 infra_connections）',
  action: '动作名（如 get / search）',
};

/** 密钥台账/检查器/审计共用的口径徽标：full（或缺省）不渲染——克制，别把默认档做成噪声。 */
const credentialScopeFlag = (scope?: string) => (
  scope && scope !== 'full' && CREDENTIAL_SCOPE_BADGES[scope]
    ? <SemanticTag tone="info" title={`凭据口径 ${scope}：${CREDENTIAL_SCOPES.find((item) => item.value === scope)?.note ?? ''}`}>{CREDENTIAL_SCOPE_BADGES[scope]}</SemanticTag>
    : null
);

/**
 * 留档一次最多取多少条（服务端 `McpKeyService.calls` 的夹取上限）。
 *
 * <p>面板分页、导出 limit、以及「已达上限」的提示都引用它——
 * 三处写死同一个 2000 会漂（第 73 轮的 2px 溢出就是这么来的）。
 */
const EXPORT_MAX_LIMIT = 2000;

/**
 * 留档一次取多少条（= 服务端默认 limit）。列表首屏、「加载更多」、提示里的
 * 兜底数字都引用它——写成字面量就会出现「提示说 500、分页取 200」这种漂移。
 */
const CALLS_PAGE_SIZE = 500;

/** 排障三段：这三条占了「客户端连不上」的绝大多数，且都有确定的判据。 */
const TROUBLESHOOTING: Array<{ title: string; body: (endpoint: string) => string }> = [
  {
    title: '① 地址少了一段',
    // 端点是「宿主 context-path」+「infrastructure.mcp.path」拼出来的，两个都可能被改：
    // 曾经这里写死「/quotehub 时完整地址是 /quotehub/mcp」，而 quotehub 同时接入另一个
    // MCP starter 时本服务实际是 /quotehub/infra-mcp —— 排障段写错地址是代价最大的错，
    // 所以这里直接用本页算出来的真实端点，不再举例。
    // 文案一律字符串拼接而不是多行模板：模板里的换行与缩进会原样进 DOM，排障段读起来会散。
    body: (endpoint) => `本服务的完整地址是 ${endpoint}。它由「宿主 context-path」+「infrastructure.mcp.path」两段拼成：`
      + '后者默认 /mcp，宿主同时接入多个 MCP starter 时会被改成独立路径（例如 /infra-mcp）。'
      + '粘错一段就是 404，而 404 在客户端里常被显示成「连不上」。',
  },
  {
    title: "② 拿到 HTML 而不是 JSON（Unexpected token '<'）",
    body: (endpoint) => '典型是打到了 console 静态目录或登录页：响应体以 <!doctype 开头。'
      + `核对地址是否是 ${endpoint}，以及是否被网关重写到了前端路由。`,
  },
  {
    title: '③ MCP_KEY_REVOKED / 401',
    body: () => 'key 被撤销、过期，或粘贴时漏了前缀。认证只认完整明文（SHA-256 命中），'
      + '前缀只能用于日志检索——不能当凭据用。',
  },
  {
    title: '④ 403 / MCP_IP_DENIED',
    body: () => '从未授权的外部公网、未登记网段或伪造代理来源访问会收到 HTTP 403 (MCP_IP_DENIED) —— '
      + '这是服务端分层 IP 白名单隔离的预期安全策略，并非服务故障；请在办公网段或已登记生产服务器调用（生产导出与内部同步仍仅限双生产机）。',
  },
];

interface KeyDraft {
  name: string;
  owner: string;
  role: string;
  allowedTools: string[];
  permissions: string[];
  requestsPerMinute: number;
  dailyQuota: number;
  monthlyQuota: number;
  expiresInDays: number;
  allowWrite: boolean;
  /** 凭据口径（四档见 CREDENTIAL_SCOPES）；签发预填后端默认档（defaultCredentialScope，回落 full），编辑/模板预填 key 现值。 */
  credentialScope: string;
  /**
   * 字段级收窄（2026-11-21 K7）：勾选目录（SCOPE_FIELD_GROUPS）的 wire 名子集。
   * 空数组 = 不限制（后端 null 语义）；提交侧走 scopePayloadForSubmit（空不带字段）。
   */
  fieldAllowlist: string[];
  /**
   * 命名空间限定（2026-11-21 K7）：留空 = 不限制；仅约束连接与配置查询（资源面
   * 不适用）。归一（去空/大小写不敏感去重）见 scopePolicyView.normalizeNamespaces。
   */
  namespaces: string[];
  /**
   * 环境标识（2026-11-24「一键环境标识」）：留空 = 不限制；非空 = 该 key 只能触达所列环境。
   * 连接/配置/导出三面下推；生产环境另需超管权限（本字段只收不放）。
   */
  environments: string[];
  /**
   * 按连接覆盖（2026-11-21 波8；2026-11-22 match 键扩五选一）：编辑器形状的条目列表。
   * 空数组 = 不启用；提交侧 scopeOverridesForSubmit（有效条目才进 wire 形状，
   * 编辑保存的清空由 submitDraft 按 editingId 显式传空数组）。
   */
  scopeOverrides: ScopeOverrideDraft[];
}

const EMPTY_DRAFT: KeyDraft = {
  name: '',
  owner: '',
  role: '',
  // 只读分析的默认值：最小权限起步，比「全选」更像一个安全默认
  allowedTools: [],
  permissions: ['infra:connection:view'],
  requestsPerMinute: 60,
  dailyQuota: 5000,
  monthlyQuota: 100000,
  credentialScope: 'full',
  // 细粒度收窄默认不勾/不填 = 不限制（与后端 null 语义一致；「最小权限起步」不等于
  // 默认收字段——字段目录是全量坐标+账号，默认勾上反而是默认放开）
  fieldAllowlist: [],
  namespaces: [],
  environments: [],
  scopeOverrides: [],
  expiresInDays: 0,
  allowWrite: false,
};

/**
 * 审计工作台五项筛选的草稿形状（2026-11-19 草稿化）。
 *
 * <p>此前五项（时间窗/状态/耗时下限/关键字/keyId）全是裸 useState，刷新或宿主
 * iframe 重载即全灭——排障时「反复重摆同一组筛选」是每次刷新都付一遍的实损
 * （对标 ES 控制台法则 12 的同款结论）。五项打包进**同一个 scope** 的对象草稿，
 * 恢复/清除要么五项一起、要么都不，不会出现「窗口回来了但关键字丢了」的半场。
 */
interface CallFiltersDraft {
  keyword: string;
  window: 'all' | '1h' | '24h' | '7d';
  status: 'all' | 'ok' | 'fail';
  minMs: number;
  /** 作用域 key；空串 = 全部 key（与 selectedKeyId 的 null 语义对齐）。 */
  keyId: string;
  /**
   * 列头排序（三态循环）。null = 默认序（数据面返回序）。
   *
   * <p>排序并入筛选同一 scope 而不是另开草稿键：「五项筛选 + 排序」合起来才是
   * 「我在怎么读这张表」的完整现场，刷新后要回就一起回（半场恢复比不恢复更迷惑）。
   */
  sort: { by: AuditSortBy; dir: 'asc' | 'desc' } | null;
}

/** 草稿默认值 = 「清空筛选」后的现场；回写到与它深比较相等时 hook 等价清除，不留陈稿。 */
const CALL_FILTERS_DRAFT_DEFAULT: CallFiltersDraft = {
  keyword: '',
  window: 'all',
  status: 'all',
  minMs: 0,
  keyId: '',
  sort: null,
};

const asPercent = (used: number, quota: number): number => {
  if (!quota || quota <= 0) {
    return 0;
  }
  return Math.min(100, Math.round((used / quota) * 100));
};

/** 时间戳（毫秒）→ 本地完整时间。密钥台账/审计都用毫秒，不套 ISO 解析。
 *  2026-12-02 收编：格式化走 utils/datetime.formatEpochMillis（此前自持 Intl 版本，
 *  两者输出的分隔符还不一致），这里只保留本页的空值话术。 */
const formatEpoch = (value: number | null | undefined): string => {
  const text = formatEpochMillis(value);
  return text === '-' ? '—' : text;
};

/** 最近 7 天（UTC 日键），与后端 dailyCounts 的日键口径一致。 */
const lastSevenUtcDays = (): string[] => {
  const days: string[] = [];
  const now = Date.now();
  for (let offset = 6; offset >= 0; offset -= 1) {
    days.push(utcDay(now - offset * 86_400_000));
  }
  return days;
};

/*
 * 2026-11-20：密钥「即将到期」告警档阈值（≤7 天，含已过期——负差值更该警示）。
 * 与 mcp-meter 的 80% 配额线同一性质：元数据行本身安静，只有越过阈值才上 warning 色。
 */
const KEY_EXPIRY_WARN_MS = 7 * 24 * 60 * 60 * 1000;

/*
 * 2026-11-20：JSON 代码块逐 token 着色（02 示例调用 / 03 客户端配置 / 明文弹窗两段
 * 可粘贴客户端 JSON，共四处 mcp-code-block）。原先整块单色 secondary——「要粘走的
 * 机器串」与「读给人看的键」没有分色。分词复用 config-center 的 jsonLineTokens
 * （纯函数、独立单测），着色复用 platform-links.css 的 .infra-ddl-token-* 既有类
 * （ConfigContentDrawer 同款映射），零新样式；键 identifier / 字符串 string /
 * 数字 number / true|false|null keyword 四态。03 的客户端配置有 toml/yaml/command
 * 三种非 JSON 形态——分词器对非 JSON 文本无害降级为 plain（yaml 的 `key:` 串还能
 * 蹭到 identifier 档），不做第二套分词器。
 */
/*
 * 2026-11-20 审计 args（前端半）：argsDigest 是后端打码后的调用参数 JSON 串
 * （≤512 字符，压缩单行）。排障场景要逐行读，先 parse 再 2 空格展开；parse 不动
 * （截断/异形串）时原样返回——着色器对非 JSON 文本无害降级为 plain（与 03 客户端
 * 配置的 toml/yaml 同一降级口径），不做第二套分词器。
 */
const prettyArgsDigest = (raw: string): string => {
  try {
    return JSON.stringify(JSON.parse(raw), null, 2);
  } catch {
    return raw;
  }
};

/*
 * 2026-11-20 板块打通·05 → 连接中心：infra_connections 调用参数里的 connectionId（单查）
 * 与 keyword（连接名/Data ID 检索词）值，在留档详情里从纯文本变成可点链接。
 * 2026-11-21 K7 泛化：从「单工具单白名单」改成**按工具的链接规则表**——新增
 * infra_resources（resourceKey/keyword → 资源中心 q 检索词），infra_connections 行为
 * 逐字不变（键集与落点都原样）。仍然只对表内工具做——其它工具的参数值点了没有
 * 落点，全变链接是噪声（任务口径：别把所有参数变链接）。
 * 取值三道防御：工具不在规则表 / parse 失败 / 字段非字符串——一律返回空集，
 * 渲染原样整块。
 */
const CONNECTION_ARG_LINK_KEYS = ['connectionId', 'keyword'] as const;
const RESOURCE_ARG_LINK_KEYS = ['resourceKey', 'keyword'] as const;
/** 配置中心侧待链接参数（2026-11-21 波8 M3）：dataId 是配置的唯一定位键。 */
const CONFIG_ARG_LINK_KEYS = ['dataId'] as const;

/**
 * 按工具的链接规则：keys=可点参数名（wire 名），target=值点击后的落点页。
 * 2026-11-21 波8 M3：新增 infra_config_center → 配置中心（dataId 可点，cc-kw 深链；
 * 坐标齐时拼 cc-ns/cc-group——见 openConfigCenterFromAudit）。
 */
const ARG_LINK_RULES: Record<string, { keys: readonly string[]; target: 'connections' | 'resources' | 'config' }> = {
  infra_connections: { keys: CONNECTION_ARG_LINK_KEYS, target: 'connections' },
  infra_resources: { keys: RESOURCE_ARG_LINK_KEYS, target: 'resources' },
  infra_configs: { keys: CONFIG_ARG_LINK_KEYS, target: 'config' },
  infra_config_write: { keys: CONFIG_ARG_LINK_KEYS, target: 'config' },
  infra_config_center: { keys: CONFIG_ARG_LINK_KEYS, target: 'config' },
};

/** 留档参数的可点值集合 + 落点（无规则的工具返回空集，渲染原样整块）。 */
const argLinksFor = (
  tool: string | undefined,
  raw: string,
): {
  target: 'connections' | 'resources' | 'config';
  values: string[];
  /** config 落点的伴生坐标（namespaceId/group）：坐标齐时深链拼 cc-ns/cc-group，直接定位到组。 */
  configNs?: string;
  configGroup?: string;
} => {
  const rule = tool ? ARG_LINK_RULES[tool] : undefined;
  if (!rule) {
    return { target: 'connections', values: [] };
  }
  try {
    const args = JSON.parse(raw) as Record<string, unknown>;
    return {
      target: rule.target,
      values: rule.keys
        .map((key) => (typeof args[key] === 'string' ? args[key] as string : ''))
        .filter(Boolean),
      ...(rule.target === 'config'
        ? {
          configNs: typeof args.namespaceId === 'string' ? args.namespaceId : undefined,
          configGroup: typeof args.group === 'string' ? args.group : undefined,
        }
        : {}),
    };
  } catch {
    return { target: rule.target, values: [] };
  }
};

/*
 * 带链接的 argsDigest 渲染：沿用 renderJsonTokens 的着色分词（不做第二套分词器），
 * 只把「string token 且值命中待链接集合」的那一枚换成 mcp-link-button——该类自带
 * font:inherit，等宽块里不破相（零新 CSS）。token.text 是 JSON 原文字面量（含引号），
 * 用 JSON.parse 反解比 slice(1,-1) 稳（含转义字符时两者不同）。
 */
const renderArgsDigest = (
  raw: string,
  links: string[],
  onOpen: (keyword: string) => void,
  openLabel: string,
): React.ReactNode =>
  jsonLineTokens(prettyArgsDigest(raw)).map((token, index) => {
    if (token.kind !== 'string') {
      return token.kind === 'plain'
        ? <React.Fragment key={index}>{token.text}</React.Fragment>
        : <span key={index} className={`infra-ddl-token-${token.kind}`}>{token.text}</span>;
    }
    let value: string | null = null;
    try {
      value = JSON.parse(token.text) as string;
    } catch {
      value = null;
    }
    if (value === null || !links.includes(value)) {
      return <span key={index} className="infra-ddl-token-string">{token.text}</span>;
    }
    return (
      <button
        key={index}
        type="button"
        className="mcp-link-button"
        title={`${openLabel} ${value}`}
        onClick={() => onOpen(value)}
      >
        {token.text}
      </button>
    );
  });

const errorText = (error: unknown, fallback: string): string =>
  (error instanceof ApiError ? error.message : null) ?? fallback;

/** 审计行的「来源」：transport 优先，缺了按 origin 回退推断（如实标注推断结果）。 */
const callSource = (call: McpCallRow): string => {
  if (call.transport) {
    return call.transport;
  }
  if (call.origin) {
    return 'browser';
  }
  return 'http';
};

/*
 * 2026-11-19 列头排序刀：05 审计表可排序列（此前只有 时间/耗时 两列，状态/工具/key
 * 只能看不能排——「最近发生了什么」「哪个工具的调用聚在一起」要靠肉眼扫）。
 * 九列里挑渲染形态可比较的五列：时间(at)/KEY(keyName)/方法·工具(tool)/状态(ok)/耗时(ms)；
 * 来源/IP/UA/requestId 四列是自由文本长串，排了序也没人读得出次序含义，不设排序。
 */
type AuditSortBy = 'at' | 'key' | 'tool' | 'ok' | 'ms';
const AUDIT_SORT_KEYS: readonly AuditSortBy[] = ['at', 'key', 'tool', 'ok', 'ms'];

/**
 * 草稿恢复的排序态消毒：sessionStorage 里的旧载荷（本刀之前存的五项草稿没有 sort 字段）
 * 或手改过的脏值（by 不在五列内、dir 不是升/降）都回落 null（默认序），不让坏值进排序比较器。
 */
const normalizeAuditSort = (value: unknown): { by: AuditSortBy; dir: 'asc' | 'desc' } | null => {
  const sort = value as { by?: unknown; dir?: unknown } | null;
  if (!sort || typeof sort !== 'object'
    || !AUDIT_SORT_KEYS.includes(sort.by as AuditSortBy)
    || (sort.dir !== 'asc' && sort.dir !== 'desc')) {
    return null;
  }
  return { by: sort.by as AuditSortBy, dir: sort.dir };
};

const keyStatus = (key: McpKeyRecord): { label: string; tone: 'success' | 'warning' | 'neutral' } => {
  if (key.revoked || key.enabled === false) {
    return { label: '已撤销', tone: 'neutral' };
  }
  if (key.expired) {
    return { label: '已过期', tone: 'warning' };
  }
  return { label: '启用', tone: 'success' };
};

/*
 * 2026-11-22 action 级白名单条目的展示拆分：后端 allowedTools 条目支持
 * 「infra_connections:get」形态（API 直签；面板勾选仍是工具级，不会产出这种条目）。
 * 展示层把 wire 原值拆成「工具 · 动作」胶囊（title 仍挂 wire 原值——它是要粘回
 * API 的值，不能只显示友好形态）。与后端 McpPrincipal.parseAllowedToolEntry
 * 同一判据：取首个冒号切分。
 */
const splitAllowedToolEntry = (entry: string): { tool: string; action: string | null } => {
  const separator = entry.indexOf(':');
  if (separator < 0) {
    return { tool: entry, action: null };
  }
  return { tool: entry.slice(0, separator), action: entry.slice(separator + 1) };
};

const AUDIT_ACTION_LABEL: Record<string, string> = {
  create: '签发',
  update: '修改',
  rotate: '轮换',
  revoke: '撤销',
};

/*
 * 2026-11-21 波8 任务3：临时口径快捷签发的默认短有效期（天）。用**现有 key 级
 * expiresInDays 机制表达**（不动 schema、不另开第二套到期判定）——临时口径本质是
 * 「窄口径 + 短命」的组合，短命由 key 本身的到期承担，到期即整把 key 失效。
 */
const TEMP_SCOPE_DAYS = 7;


/*
 * 2026-11-21 W6 批2（审计→带参重放）：深链 mcp-args 的 URL 长度上限。
 * argsDigest 本身 ≤512 字符（服务端打码口径），encodeURIComponent 后最坏 ~1.5k，
 * 正常不会触线；上限是给「手改留档/未来放宽口径」的诚实降级防线：超线截断 +
 * 黄条提示手动粘贴，绝不静默丢尾（截断的 JSON 一定不是发请求的人想要的参数）。
 * 常量在模块层的原因同 AUDIT_COL_*（useCallback 依赖数组不吃每次重建的字面量）。
 */
const REPLAY_ARGS_URL_LIMIT = 2000;

/*
 * 2026-11-21 W6 批2：资源模板串折叠阈值——≥3 个模板的 join(' · ') 单行不可收起，
 * 折叠为「N 个模板」details/summary（SourcesPage 规则折叠 ≥5 同范式，本页模板更稀疏
 * 取 3）。1~2 个仍单行直出：折叠一颗模板的收益抵不过一次点击。
 */
const RESOURCE_TEMPLATE_COLLAPSE_THRESHOLD = 3;

export default function McpAccessPage({ active = true }: { active?: boolean } = {}) {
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
      const next = await getMcpOverview();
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
  }, []);

  const loadKeys = useCallback(async () => {
    const seq = ++keysSeqRef.current;
    setKeysLoading(true);
    setKeysFailed(null);
    setKeysDenied(false);
    setKeysDisabled(false);
    try {
      const envelope = await listMcpKeys();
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
  }, []);

  // 2026-11-19 R52：自「渲染：05 调用审计」段上移——exportCalls 的依赖数组同步
  // 读它，定义在后段会 TDZ（tsc TS2448 拦截）；纯派生表达式，上移无副作用。
  // 按 key 收窄也是「筛选」：漏了它，只按 key 过滤时连「清空筛选」入口都没有，
  // 用户被卡在一把 key 的留档里还以为看的是全量。
  const callFilterActive = callKeyword.trim() !== '' || callWindow !== 'all' || callStatus !== 'all'
    || callMinMs > 0 || Boolean(selectedKeyId);

  const loadCalls = useCallback(async (keyId?: string) => {
    const seq = ++callsSeqRef.current;
    setCallsLoading(true);
    setCallsFailed(null);
    setCallsDenied(false);
    setCallsDisabled(false);
    try {
      // 筛选随请求下发：一页 500 行带 UA/IP 接近 800KB，被筛掉的行不该占带宽
      const envelope = await listMcpKeyCalls({
        ...(keyId ? { keyId } : {}),
        limit: CALLS_PAGE_SIZE,
        ...(callKeyword.trim() ? { keyword: callKeyword } : {}),
        ...(callWindow !== 'all' ? { window: callWindow } : {}),
        ...(callStatus !== 'all' ? { status: callStatus } : {}),
        ...(callMinMs > 0 ? { minMs: callMinMs } : {}),
      });
      if (seq !== callsSeqRef.current) return;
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
  }, [callKeyword, callWindow, callStatus, callMinMs]);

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

  // 实时开关：10s 轮询。放在 effect 里而不是组件体，避免每次渲染重建定时器；KeepAlive 隐藏态暂停。
  useEffect(() => {
    if (!active || !liveEnabled || activeTab !== 'audit' || !canView) {
      return;
    }
    const timer = window.setInterval(() => void loadCalls(selectedKeyId ?? undefined), 10_000);
    return () => window.clearInterval(timer);
  }, [active, liveEnabled, activeTab, canView, loadCalls, selectedKeyId]);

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
      const data = await getMcpUsageTrend({
        keyId: targetKeyId || undefined,
        days: 7,
      });
      setUsageTrend(data);
    } catch {
      // PG 趋势接口失败时静默回退到本地 dailyCounts 兜底，不阻断页面
    } finally {
      setUsageTrendLoading(false);
    }
  }, []);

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

  if (!token) {
    return (
      <div className="mcp-tools-page page-panel">
        <ConsoleSessionGate />
      </div>
    );
  }

  if (!permissionsLoaded && !sessionExpired) {
    return (
      <div className="mcp-tools-page page-panel">
        <PanelSkeleton rows={8} ariaLabel="正在加载 MCP 接入" />
      </div>
    );
  }

  if (!canView) {
    return (
      <div className="mcp-tools-page page-panel">
        {permissionsFailed || sessionExpired ? (
          <PermissionStateResult sessionExpired={sessionExpired} />
        ) : (
          <EmptyState
            description="无 MCP 接入查看权限"
            hint="MCP 接入属于接入配置面，需要 infra:mcp:overview 权限；签发/撤销另有独立权限串"
          />
        )}
      </div>
    );
  }

  // ─────────────────────────── 渲染：01 接入总览 ────────────────────────────

  const renderOverview = () => {
    const surfaces = [
      {
        name: '服务端 HTTP',
        entry: `POST ${endpointUrl}（streamable-http）`,
        identity: 'Authorization: Bearer <key>（SHA-256 命中即认证）',
        ledger: `IP · UA · HTTP · requestId；保留 ${auditRetentionDays} 天`,
        fit: '通用客户端与远程 Agent 的正路',
      },
      {
        name: 'stdio 桥',
        entry: 'node mcp/infra-mcp-stdio.mjs',
        // ESQ_* 是 es-rebuild 拷贝残留：本仓桥读 INFRA_MCP_*（与 L262 note 同批纠错）
        identity: 'INFRA_MCP_URL + INFRA_MCP_TOKEN（stdio→HTTP 桥）',
        ledger: '桥自身不落账，服务端按 HTTP 调用记',
        fit: '只支持 stdio 的客户端（桌面版多数）',
      },
      {
        name: '本地 Node CLI',
        entry: 'node mcp/infra-mcp-cli.mjs probe|install',
        identity: '命令行 --token / 环境变量',
        ledger: '按本机调用记账；无浏览器 origin',
        fit: '排障与非交互脚本',
      },
      {
        // 2026-11-23 v3.6：第四种接入形态——**免运行时的单文件 EXE**（与 DBX 的
        // dbx-mcp.exe 同形态）。单列它的理由：其余三种都要求机器上有 Node 或能连
        // 内网端点；EXE 是唯一「双击即用、无依赖」的路径，而用户实拍给的就是这种。
        // 它是**形态**不是客户端，所以进这张表而不是 33 家客户端矩阵（矩阵上限守的是
        // 「每家都核实过 configPath 的真客户端」，混进来就是凑数）。
        name: '本地单文件 EXE',
        entry: 'infra-mcp.exe（构建产物，stdio）',
        identity: 'INFRA_MCP_URL + INFRA_MCP_TOKEN（env 注入）',
        ledger: '同 stdio 桥：桥不落账，服务端按 HTTP 调用记',
        fit: '机器上没有 Node、也不方便装：双击即用的本地 stdio 服务',
      },
    ];
    const ipPostureMeta = ipAllowlistPostureMeta(overview?.ipAllowlist);
    return (
      <div className="mcp-stage-body">
        {ipPostureMeta ? (
          <div
            data-testid="mcp-ip-allowlist-posture"
            style={{
              display: 'flex',
              alignItems: 'center',
              justifyContent: 'space-between',
              gap: 8,
              flexWrap: 'wrap',
              padding: '6px 12px',
              borderRadius: 'var(--infra-radius-md)',
              background: 'var(--qh-muted-bg)',
              border: '1px solid var(--qh-border)',
            }}
          >
            <div style={{ display: 'flex', alignItems: 'center', gap: 8, flexWrap: 'wrap', minWidth: 0 }}>
              <span className="mcp-card-title">IP 访问边界</span>
              <SemanticTag tone={ipPostureMeta.tone}>{ipPostureMeta.tag}</SemanticTag>
              <span className="mcp-card-note" style={{ marginLeft: 0 }}>{ipPostureMeta.summary}</span>
            </div>
            <span className="mcp-card-note">{MCP_IP_ALLOWLIST_POSTURE_NOTE}</span>
          </div>
        ) : null}
        {/* W20 总览 tab 读数带（斥候G 双证审计 TOP5-7）：复用 .mcp-kpi-row 形态，
            把「N 组 · M 动作 · N 家」从 rail 角落提为台面读数（rail 计数属已达标面，
            不动）。工具组为 0（未启用/未加载）时不铺零——与密钥台 firstRun 不铺零同纪律。 */}
        {tools.length > 0 ? (
          <ReadoutBand
            ariaLabel="接入面读数"
            items={[
              { key: 'tools', value: tools.length, label: '工具组' },
              { key: 'actions', value: actionCount, label: '动作' },
              { key: 'clients', value: CLIENT_COUNT, label: '客户端' },
            ]}
            scope={writeActionCount > 0 ? `${writeActionCount} 个写动作恒 ${PRODUCTION_WRITE_LABEL}` : undefined}
          />
        ) : null}
        {/*
          W6 批1：01 总览分栏（矩阵/体检）右栏宽经 CSS 变量下发（原 1.65fr/1fr 锁死），
          两栏间 6px 手柄列（复用 .mcp-inspector-handle 几何），变量纪律同 --mcp-tools-w。
        */}
        <div
          className={`mcp-split${overviewDoctorCollapsed ? ' is-doctor-collapsed' : ''}`}
          style={{ '--mcp-overview-w': `${overviewSplitWidth}px` } as React.CSSProperties}
        >
          <section className="mcp-card" aria-label="三接入面矩阵">
            <div className="mcp-card-head">
              <span className="mcp-card-title">{surfaces.length} 种接入面</span>
              <span className="mcp-card-note">同一套工具与权限</span>
              <span className="mcp-card-note">
                协议基线 {overview?.protocolVersion ?? '—'}
              </span>
            </div>
            {/*
              2026-12-02：4 种接入面 = 4 行 × 4 字段的同构记录，此前用手写 <dl> 拼成，
              与全站表格语言（列宽拖拽/表头手势/表内查找/密度）分家。改走 ConsoleTableSurface：
              行 = 接入面，列 = 入口/身份/调用留档/适用与边界。机型串走 <wbr> 断行
              （与原 .mcp-cell-mono + withBreakHints 同口径，断点落在 / _ : 后）。
            */}
            <ConsoleTable<{
              name: string; entry: string; identity: string; ledger: string; fit: string;
            }>
              tableId="mcp|surfaces"
              density="compact"
              rowKey="name"
              storageKey="infra.mcp.surfacesColWidths.v2"
              data={surfaces}
              findTextOf={(surface) => [
                surface.name, surface.entry, surface.identity, surface.ledger, surface.fit,
              ].join(' ')}
              tableLayout="fixed"
              fitToContainer
              scroll={{ x: 520 }}
              columns={[
                {
                  key: 'surface', widthKey: 'mcp-surfaces|surface', title: '接入面 · 入口', width: 196, ellipsis: false,
                  onCell: () => ({ 'data-label': '接入面 · 入口' } as React.TdHTMLAttributes<HTMLTableCellElement>),
                  render: (_: unknown, surface) => (
                    <span className="cell-wrap mcp-surface-name-cell">
                      <span className="mcp-surface-name-strong">{surface.name}</span>
                      <span className="mcp-surface-entry mcp-cell-mono">{withBreakHints(surface.entry)}</span>
                    </span>
                  ),
                },
                {
                  key: 'identity', widthKey: 'mcp-surfaces|identity', title: '身份', width: 156, ellipsis: false,
                  onCell: () => ({ 'data-label': '身份' } as React.TdHTMLAttributes<HTMLTableCellElement>),
                  render: (_: unknown, surface) => (
                    <span className="cell-wrap">{withBreakHints(surface.identity)}</span>
                  ),
                },
                {
                  key: 'fit', widthKey: 'mcp-surfaces|fit', title: '适用与边界', width: 168, ellipsis: false,
                  onCell: () => ({ 'data-label': '适用与边界' } as React.TdHTMLAttributes<HTMLTableCellElement>),
                  render: (_: unknown, surface) => (
                    <span className="cell-wrap mcp-surface-fit">
                      {surface.fit}
                      <span className="mcp-surface-ledger">{surface.ledger}</span>
                    </span>
                  ),
                },
              ]}
            />
            {/*
              2026-11-24：首屏必须能看见**工具名**（用户要的是「能力列表」，
              而原来名字只在「工具目录」第二页——总览读完仍不知道能调什么）。
              这里用一行紧凑串补齐，复用 .mcp-note 样式，不新增 CSS 类。
            */}
            {tools.length > 0 ? (
              <p className="mcp-note">
                <span className="mcp-eyebrow">工具</span>
                {' '}
                {tools.map((tool) => tool.name).join(' · ')}
                {' '}（共 {tools.length} 组 / {filteredActionCount || tools.reduce((sum, tool) => sum + tool.actionPolicy.length, 0)} 动作）
              </p>
            ) : null}
            {/* 生产写禁令在总览里必须可见：读者先知道边界，再去签发 */}
            <p className="mcp-note">
              <SemanticTag tone="error">{PRODUCTION_WRITE_LABEL}</SemanticTag>
              {' '}是硬策略，不是配置项：所有接入面共用同一条拦截链，
              任何 <code>prod</code> / <code>prd</code> / <code>intl-prd</code> 别名一律拦下，
              连接刷新的 <code>environments</code> 留空（＝全环境）同样拒绝。
            </p>
            {overview && !overview.enabled ? (
              <Alert
                type="warning"
                showIcon
                className="mcp-inline-alert"
                title="MCP 端点未启用"
                description={(
                  <span>
                    当前部署没有开启 MCP（<code>infrastructure.mcp.enabled=false</code>）。
                    下面是配置面现状，不是可调用的工具：没有任何客户端能连进来。
                  </span>
                )}
              />
            ) : null}
          </section>

          {/* R185 W-F1 刀8：收起态手柄与体检栏一起下岗（单列没有右栏左缘可拖），
              展开按钮顶替 aside 的 grid 位——按钮位置恒定（矩阵卡正下方）。 */}
          {overviewDoctorCollapsed ? null : (
                    <SplitterHandle
            className="mcp-inspector-handle"
            label="拖拽调整体检栏宽度，双击恢复默认"
            title="拖拽调整宽度；双击恢复 400px"
            value={overviewSplitWidth}
            min={OVERVIEW_SPLIT_MIN_WIDTH}
            max={OVERVIEW_SPLIT_MAX_WIDTH}
            onMouseDown={startOverviewSplitResize}
            onDoubleClick={() => setOverviewSplitWidth(OVERVIEW_SPLIT_DEFAULT_WIDTH)}
            onKeyDown={onOverviewSplitKeyDown}
          />
          )}

          {overviewDoctorCollapsed ? (
            <Button
              type="text"
              size="small"
              style={{ justifySelf: 'start' }}
              onClick={() => setOverviewDoctorCollapsed(false)}
              aria-label="展开检查器"
            >
              展开检查器 ›
            </Button>
          ) : (
          <aside className="mcp-card" aria-label="连接体检">
            <div className="mcp-card-head">
              <span className="mcp-card-title">连接体检</span>
              {/* 「3/4」单独摆着没人知道是谁的 3/4——补单位与口径。 */}
              <span
                className="mcp-card-note"
                title="四项就绪判据：端点可发现 / 凭证已签发 / 客户端配置已复制 / 发生过一次真实调用"
              >
                {readyCount}/4 项就绪
              </span>
              {/* R185 刀8：收起入口（rail 收起按钮同款文案/档位），只藏体检栏不动数据。 */}
              <Button
                type="text"
                size="small"
                onClick={() => setOverviewDoctorCollapsed(true)}
                aria-label="收起检查器"
              >
                收起 ‹
              </Button>
            </div>
            <ReadoutBand
              compact
              ariaLabel="连接体检读数"
              items={[
                { key: 'protocol', value: overview?.protocolVersion ?? '—', label: '协议', title: overview?.protocolVersion ?? '—', textual: true },
                { key: 'tools', value: tools.length, label: '工具', title: String(tools.length) },
                { key: 'resources', value: overview?.resources?.length ?? '—', label: '资源', title: String(overview?.resources?.length ?? '—') },
                { key: 'prompts', value: overview?.prompts?.length ?? '—', label: '提示词', title: String(overview?.prompts?.length ?? '—') },
              ]}
            />
            <p className="mcp-note mcp-note-tight">
              资源与提示词来自管理端 overview（与 <code>GET {endpointUrl}</code> 服务卡同形）。
              计数与列表同源：显示 <code>0</code> 就是真的一个都没有，显示 <code>—</code>
              才代表这次没读到（功能未开或权限不足）。
            </p>
            <ol className="mcp-steps">
              {healthSteps.map((step) => (
                <li key={step.no} className={`mcp-step${step.done ? ' is-done' : ''}`}>
                  <span className="mcp-step-main">
                    <span className="mcp-step-label">{step.label}</span>
                    <span className="mcp-step-hint">{step.hint}</span>
                  </span>
                  <button
                    type="button"
                    className="mcp-link-button"
                    onClick={() => setActiveTab(step.tab)}
                  >
                    {step.action}
                  </button>
                </li>
              ))}
            </ol>
            <div className="mcp-actions-row">
              <Button size="small" loading={doctorRunning} onClick={() => void runDoctor()}>
                运行体检
              </Button>
              <CopyButton
                size="small"
                type="default"
                disabled={!doctorReport}
                label="复制体检报告"
                subject="体检报告"
                text="复制报告"
                value={doctorReport
                  ? [
                    `体检结论：${doctorReport.summary}`,
                    ...doctorReport.checks.map((check) => `${check.level === 'ok' ? '✓' : check.level === 'warn' ? '!' : '✗'} ${check.label}：${check.detail}${check.action ? ` → ${check.action}` : ''}`),
                  ].join('\n')
                  : null}
              />
              {/* 机器消费者（巡检脚本 / CI）需要结构化结果：Markdown 是给人看的，
                  JSON 是给程序看的。两者都从同一份 doctorReport 生成，不会各说一套。 */}
              <CopyButton
                size="small"
                type="default"
                disabled={!doctorReport}
                label="复制体检 JSON"
                text="复制 JSON"
                onCopy={() => doctorReport && void copyWithToast(
                  JSON.stringify({
                    schemaVersion: DOCTOR_SCHEMA_VERSION,
                    verdict: doctorReport.verdict,
                    summary: doctorReport.summary,
                    checkedAt: new Date().toISOString(),
                    // 上下文快照：巡检脚本拿到「哪项不合格」时，还要知道这是哪个端点、
                    // 几个工具、几把可用 key——否则结论脱离现场，半年后没法复现。
                    snapshot: {
                      endpoint: overview?.endpoint ?? null,
                      transport: overview?.transport ?? null,
                      protocolVersion: overview?.protocolVersion ?? null,
                      serverName: overview?.serverName ?? null,
                      serverVersion: overview?.serverVersion ?? null,
                      toolGroups: overview?.tools.length ?? null,
                      actions: overview?.tools.reduce((sum, tool) => sum + tool.actionPolicy.length, 0) ?? null,
                      resources: overview?.resources?.length ?? null,
                      prompts: overview?.prompts?.length ?? null,
                      keys: keys.length,
                      usableKeys: doctorInput ? usableKeyCount(doctorInput) : null,
                      productionWrite: overview?.productionWrite ?? null,
                      auditRetentionDays: callsRetentionDays,
                    },
                    checks: doctorReport.checks.map((check) => ({
                      key: check.key,
                      label: check.label,
                      level: check.level,
                      detail: check.detail,
                      ...(check.action ? { action: check.action } : {}),
                    })),
                  }, null, 2),
                  '体检 JSON',
                )}
              />
            </div>
            {/* 体检结果必须显示出来，而不是只弹一条 toast：
                用户要能逐条看到「哪一项不合格、下一步做什么」。 */}
            {doctorReport ? (
              <div className={`mcp-verdict is-${doctorReport.verdict}`} role="status" ref={doctorRef}>
                <p className="mcp-verdict-summary">{doctorReport.summary}</p>
                <ul className="mcp-verdict-list">
                  {doctorReport.checks.map((check) => (
                    <li key={check.key} className={`mcp-verdict-item is-${check.level}`}>
                      <span className="mcp-verdict-label">{check.label}</span>
                      <span className="mcp-verdict-detail">{check.detail}</span>
                      {check.action ? <span className="mcp-verdict-action">→ {check.action}</span> : null}
                      {/* 「真实调用验证」这一条光说「去跑 probe」不够：把带真实端点的命令
                          直接给出来，用户复制即可执行。面板不持有明文，所以 token 留占位符。 */}
                      {check.key === 'liveCall' ? (
                        <>
                          <CopyButton
                            type="link"
                            size="small"
                            label="复制 probe 命令"
                            subject="probe 命令"
                            text="复制 probe 命令"
                            value={`node mcp/infra-mcp-cli.mjs probe --url ${endpointUrl} --token <key> --json`}
                          />
                          {/* 2026-11-19 R40：probe 输出粘回面板的入口。为什么在 liveCall 行：
                              这是 7 项体检里唯一面板自己无法验证的一项，输出粘回来这项才能
                              闭环。安全边界：入口只吃 probe 的结果，不收密钥。 */}
                          <button
                            type="button"
                            className="mcp-link-button"
                            onClick={() => {
                              setProbePasteOpen((open) => !open);
                              setProbePasteError(null);
                            }}
                          >
                            粘贴 probe 结果
                          </button>
                        </>
                      ) : null}
                      {check.key === 'liveCall' && probePasteOpen ? (
                        <div className="mcp-probe-paste" style={{ flexBasis: '100%' }}>
                          <Input.TextArea
                            rows={3}
                            value={probeDraft}
                            onChange={(event) => setProbeDraft(event.target.value)}
                            aria-label="粘贴 probe --json 的输出"
                            placeholder="粘贴 probe --json 打出的完整 JSON 输出"
                          />
                          <div className="mcp-actions-row">
                            <Button size="small" disabled={!probeDraft.trim()} onClick={confirmProbePaste}>
                              确认
                            </Button>
                            <Button
                              size="small"
                              onClick={() => {
                                setProbePasteOpen(false);
                                setProbePasteError(null);
                              }}
                            >
                              收起
                            </Button>
                          </div>
                          {probePasteError ? (
                            <Alert type="error" showIcon title={probePasteError} className="mcp-inline-alert" />
                          ) : null}
                        </div>
                      ) : null}
                    </li>
                  ))}
                </ul>
              </div>
            ) : null}
          </aside>
          )}
        </div>

        <section className="mcp-card" aria-label="协议基线">
          <FoldSection
            className="mcp-details"
            summaryClassName="mcp-details-summary"
            bodyClassName="mcp-details-body"
            summary={(<span className="infra-fold-text">协议基线：{overview?.protocolVersion ?? '—'}（兼容 2025-06-18 / 2025-03-26 / 2024-11-05）</span>)}
          >
              <p>
                <strong>版本协商</strong>：客户端 <code>initialize</code> 声明的版本若在支持列表内，
                服务端<b>原样回显</b>；未知版本一律回落到实现基线
                <code> 2024-11-05 </code>——回落到自己真的实现的那版，是唯一能确定行为的选择。
              </p>
              <p>
                <strong>传输</strong>：Streamable HTTP（<code>POST {endpointUrl}</code>）；旧式 SSE 订阅端点没有实现。
                <code>?surface=compact</code> 只影响发现面（收窄到 action 组），不影响权限裁决。
              </p>
              <p>
                <strong>本仓边界</strong>：不提供 MCP Apps（<code>ui://</code>）HTML 资源；
                不提供浏览器内裸凭据直连——写能力一律经服务端，页面里没有可被拿走的连接密码。
              </p>
            
          </FoldSection>
        </section>

        <section className="mcp-card" aria-label="30 秒验证命令">
          <div className="mcp-card-head">
            <span className="mcp-eyebrow">30 秒</span>
            <span className="mcp-card-title">四条命令验证端点</span>
          </div>
          <ConsoleTable<{ label: string; code: string }>
            tableId="mcp|commands"
            density="compact"
            rowKey="label"
            data={verifyCommands}
            search="hotkey"
            fitToContainer
            findTextOf={(command) => `${command.label} ${command.code}`}
            columns={[
              {
                key: 'label',
                title: '方式',
                width: 76,
                resizable: false,
                render: (_, command) => <SemanticTag tone="neutral">{command.label}</SemanticTag>,
              },
              {
                key: 'code',
                title: '命令',
                width: 'auto',
                ellipsis: false,
                render: (_, command) => <code className="mcp-command-code">{command.code}</code>,
              },
              {
                key: 'action',
                title: '操作',
                width: 76,
                align: 'right',
                searchable: false,
                resizable: false,
                render: (_, command) => (
                  <CopyButton
                    type="link"
                    size="small"
                    value={command.code}
                    label={`复制 ${command.label} 命令`}
                    subject={command.label}
                    text="复制"
                  />
                ),
              },
            ]}
          />
        </section>
      </div>
    );
  };

  // ─────────────────────────── 渲染：02 工具目录 ────────────────────────────

  const renderTools = () => {
    /*
     * W6 批2：模板说明段抽成局部件——<3 个模板单行直出；≥3 个折叠进 details（SourcesPage
     * 规则折叠同范式），展开态复用同一段内容（折叠只改壳，串与复制钮只有一份）。
     */
    const templateNote = (
      <p className="mcp-note">
        模板：{resourceTemplates.map((template) => template.uriTemplate).join(' · ')}
        {' '}——带变量的地址只能走 <code>resources/templates/list</code>，不能当具体资源读。
        {' '}
        <CopyButton
          type="link"
          size="small"
          label="复制全部资源模板地址"
          subject="资源模板地址"
          text="复制模板"
          value={resourceTemplates.map((template) => template.uriTemplate).join('\n')}
        />
      </p>
    );
    const probeCommand = `node mcp/infra-mcp-cli.mjs probe --url ${endpointUrl} --token <key> --json`;
    const toolCatalogRows: ToolCatalogRow[] = toolView === 'group'
      ? filteredTools.map((tool) => ({
        rowId: tool.name,
        toolName: tool.name,
        action: null,
        actionCount: tool.actionPolicy.length,
        readOnly: tool.readOnly,
        write: !tool.readOnly,
      }))
      : toolActionRows.map(({ tool, policy }) => ({
        rowId: `${tool.name}.${policy.action}`,
        toolName: tool.name,
        action: policy.action,
        actionCount: 1,
        readOnly: !policy.write,
        write: policy.write,
      }));
    const activeToolCatalogKey = toolView === 'group'
      ? (activeTool?.name ?? null)
      : (activeTool && selectedAction ? `${activeTool.name}.${selectedAction}` : null);
    return (
      <div className="mcp-stage-body">
        <div className="mcp-subtab-bar">
          <Segmented<'tools' | 'resources' | 'prompts'>
            size="small"
            aria-label="工具目录子视图"
            value={toolCatalogTab}
            onChange={(next) => setToolCatalogTab(next)}
            options={[
              { value: 'tools', label: `工具组 (${tools.length})` },
              { value: 'resources', label: `资源 (${resources.length})` },
              { value: 'prompts', label: `提示词 (${prompts.length})` },
            ]}
          />
          {toolCatalogTab === 'tools' ? (
            <span className="mcp-muted">
              {toolFilterActive
                ? `筛选后 ${filteredTools.length} 组 · ${filteredActionCount} 动作，共 ${tools.length} 组`
                : `共 ${tools.length} 组 · ${actionCount} 动作`}
            </span>
          ) : toolCatalogTab === 'resources' ? (
            <span className="mcp-muted">{resources.length} 个可读资源 · {resourceTemplates.length} 个模板</span>
          ) : (
            <span className="mcp-muted">{prompts.length} 个引导提示词</span>
          )}
        </div>

        {toolCatalogTab === 'tools' ? (
          <>
            <section className="mcp-card" aria-label="工具清单">
              <div className="mcp-filter-row mcp-filter-row-wide">
                <div className="mcp-filter-cluster" role="group" aria-label="工具视图与筛选">
                  <Segmented<'group' | 'detail'>
                    size="small"
                    aria-label="工具视图"
                    value={toolView}
                    onChange={(next) => setToolView(next)}
                    options={[
                      { value: 'group', label: `分组视图（${tools.length}）` },
                      { value: 'detail', label: `细粒度兼容（${actionCount}）` },
                    ]}
                  />
                  <SearchInput
                    value={toolKeyword}
                    onChange={setToolKeyword}
                    ariaLabel="按工具名或动作名过滤工具"
                    placeholder="按工具/动作过滤"
                    width={220}
                    marginBottom={0}
                    wrapperStyle={{ display: 'contents' }}
                  />
                  <Select
                    size="small"
                    aria-label="按读写性质筛选工具"
                    value={toolFilter}
                    onChange={(value) => setToolFilter(value)}
                    options={[
                      { value: 'all', label: '全部性质' },
                      { value: 'readonly', label: '仅只读' },
                      { value: 'write', label: '含写动作' },
                    ]}
                  />
                  {toolFilterActive ? (
                    <ResetFiltersButton
                      variant="quiet"
                      onClick={() => { setToolKeyword(''); setToolFilter('all'); }}
                    />
                  ) : null}
                </div>
                <span className="mcp-card-note">
                  {toolFilterActive
                    ? `工具清单（筛选后 ${filteredTools.length} 组 · ${filteredActionCount} 动作，共 ${tools.length} 组）`
                    : `工具清单（${tools.length} 组 · ${actionCount} 动作）`}
                </span>
              </div>

              {toolView === 'group' ? (
                filteredTools.length > 0 ? (
                  <div className="mcp-tool-selector" role="group" aria-label="工具组快速切换">
                    {filteredTools.map((tool) => {
                      const isPicked = activeTool?.name === tool.name;
                      return (
                        <button
                          key={tool.name}
                          type="button"
                          className={`mcp-tool-row mcp-tool-chip${isPicked ? ' is-active' : ''}`}
                          aria-pressed={isPicked}
                          title={`${tool.name} · ${tool.actionPolicy.length} 动作 · ${tool.readOnly ? '只读' : '含写'}`}
                          onClick={() => {
                            setSelectedTool(tool.name);
                            setSelectedAction(null);
                          }}
                        >
                          <span className="mcp-tool-chip-name">{tool.name}</span>
                          <span className="mcp-tool-chip-foot">
                            <span className="mcp-muted">{tool.actionPolicy.length} 动作</span>
                            {tool.readOnly
                              ? <SemanticTag tone="neutral">只读</SemanticTag>
                              : <SemanticTag tone="warning">含写</SemanticTag>}
                          </span>
                        </button>
                      );
                    })}
                  </div>
                ) : (
                  <EmptyState
                    compact
                    description={tools.length === 0
                      ? '没有可见工具'
                      : toolKeyword.trim()
                        ? <>没有匹配「{toolKeyword.trim()}」的工具（共 {tools.length} 组）。</>
                        : <>没有符合「{toolFilter === 'readonly' ? '只读' : '含写动作'}」筛选的工具（共 {tools.length} 组）。</>}
                    hint={tools.length === 0 ? '端点未启用，或当前身份没有可签发的工具面。' : undefined}
                  >
                    {toolFilterActive ? (
                      <ResetFiltersButton size="small" onClick={() => { setToolKeyword(''); setToolFilter('all'); }} />
                    ) : null}
                  </EmptyState>
                )
              ) : (
                <ConsoleTable<ToolCatalogRow>
                  tableId="mcp|tools"
                  density="compact"
                  rowKey="rowId"
                  data={toolCatalogRows}
                  search="hotkey"
                  pagination={{ pageSize: 20, visibility: 'overflow' }}
                  activeRowKey={activeToolCatalogKey}
                  onRowActivate={(row) => {
                    setSelectedTool(row.toolName);
                    setSelectedAction(row.action);
                  }}
                  findTextOf={(row) => [
                    row.toolName,
                    row.action ?? '',
                    row.readOnly ? '只读' : '含写',
                    row.write ? PRODUCTION_WRITE_LABEL : '',
                  ].join(' ')}
                  emptyText={tools.length === 0 ? (
                    <EmptyState compact description="没有可见工具" hint="端点未启用，或当前身份没有可签发的工具面。" />
                  ) : (
                    <EmptyState
                      compact
                      description={toolKeyword.trim()
                        ? <>没有匹配「{toolKeyword.trim()}」的工具（共 {tools.length} 组）。</>
                        : <>没有符合「{toolFilter === 'readonly' ? '只读' : '含写动作'}」筛选的工具（共 {tools.length} 组）。</>}
                    >
                      <ResetFiltersButton size="small" onClick={() => { setToolKeyword(''); setToolFilter('all'); }} />
                    </EmptyState>
                  )}
                  columns={[
                    {
                      key: 'name',
                      title: '工具组',
                      width: 220,
                      ellipsis: false,
                      sortKind: 'text',
                      sortValue: (row) => row.toolName,
                      render: (_, row) => <span className="mcp-tool-name">{row.toolName}</span>,
                    },
                    {
                      key: 'action',
                      title: '动作',
                      width: 220,
                      ellipsis: false,
                      sortKind: 'text',
                      sortValue: (row) => row.action ?? '',
                      render: (_, row) => <span className="mcp-cell-mono">{row.action ?? '—'}</span>,
                    },
                    {
                      key: 'policy',
                      title: '生产写策略',
                      width: 'auto',
                      sortKind: 'status',
                      sortValue: (row) => (row.write ? 1 : 0),
                      render: (_, row) => (row.write
                        ? <SemanticTag tone="error">{PRODUCTION_WRITE_LABEL}</SemanticTag>
                        : <SemanticTag tone="neutral">只读</SemanticTag>),
                    },
                  ]}
                />
              )}
            </section>

            <section className="mcp-card" aria-label="工具详情">
              {activeTool ? (
                <>
                  <div className="mcp-card-head">
                    <span className="mcp-eyebrow">当前工具</span>
                    <span className="mcp-card-title">{activeTool.name}</span>
                    {activeTool.readOnly
                      ? <SemanticTag tone="neutral">只读工具</SemanticTag>
                      : <SemanticTag tone="warning">含写动作</SemanticTag>}
                    <button
                      type="button"
                      className="mcp-link-button mcp-tool-ledger-link"
                      onClick={() => {
                        setSelectedKeyId(null);
                        jumpToAudit(activeTool.name);
                      }}
                    >
                      查这个工具的留档
                    </button>
                    {canIssue ? (
                      <Button size="small" onClick={() => openIssueFormForTool(activeTool.name)}>
                        为此工具签发密钥
                      </Button>
                    ) : null}
                  </div>
                  {replayArgs !== null && activeTool ? (
                    <>
                      <Alert
                        type="warning"
                        showIcon
                        className="mcp-inline-alert"
                        aria-label="带参重放"
                        title="参数来自审计留档：敏感值已打码为 ***（需手动补齐真值后再复制命令；本页不发请求，命令由你在终端执行）"
                      />
                      {replayArgsTruncated ? (
                        <Alert
                          type="warning"
                          showIcon
                          className="mcp-inline-alert"
                          title={`参数超过 URL ${REPLAY_ARGS_URL_LIMIT} 字符上限，此处只带回前一部分——请回 05 审计行「复制参数」取完整 JSON 粘贴补齐`}
                        />
                      ) : null}
                      <Input.TextArea
                        aria-label="重放调用参数(JSON 对象,可编辑)"
                        value={replayArgs}
                        onChange={(event) => setReplayArgs(event.target.value)}
                        rows={4}
                      />
                      {replayCommand ? (
                        <code className="mcp-command-code">{replayCommand}</code>
                      ) : (
                        <p className="mcp-field-error">当前参数不是合法的 JSON 对象，修正后自动生成重放命令。</p>
                      )}
                      <div className="mcp-actions-row">
                        <CopyButton
                          type="default" size="small" disabled={!replayCommand}
                          label="复制重放命令" subject="重放命令" text="复制重放命令" value={replayCommand}
                        />
                        <Button
                          size="small"
                          onClick={() => { setReplayArgs(null); setReplayArgsTruncated(false); }}
                        >
                          收起重放
                        </Button>
                      </div>
                    </>
                  ) : null}
                  <ConsoleTable<McpActionPolicy>
                    tableId="mcp|actions"
                    density="compact"
                    rowKey="action"
                    storageKey="infra.mcp.actionsColWidths.v2"
                    findTextOf={(policy) => [policy.action, policy.write ? '写' : '只读'].join(' ')}
                    activeRowKey={selectedAction}
                    onRowActivate={(policy) => setSelectedAction(selectedAction === policy.action ? null : policy.action)}
                    rowClassName={(policy) => (selectedAction === policy.action ? 'is-picked mcp-key-row-picked' : '')}
                    data={activeTool.actionPolicy}
                    columns={[
                      {
                        key: 'action',
                        widthKey: 'mcp|actions|action',
                        title: '动作',
                        width: 220,
                        ellipsis: false,
                        sortKind: 'text',
                        render: (_, policy) => <span className="mcp-cell-mono">{policy.action}</span>,
                      },
                      {
                        key: 'kind',
                        widthKey: 'mcp|actions|kind',
                        title: '类型',
                        width: 100,
                        sortKind: 'status',
                        sortValue: (policy) => (policy.write ? 1 : 0),
                        render: (_, policy) => (policy.write
                          ? <SemanticTag tone="warning">写</SemanticTag>
                          : <SemanticTag tone="neutral">只读</SemanticTag>),
                      },
                      {
                        key: 'policy',
                        widthKey: 'mcp|actions|policy',
                        title: '生产写策略',
                        width: 'auto',
                        onHeaderCell: () => ({
                          title: '这一列回答「这个动作在生产环境能不能跑」——不是「能不能用这个工具」',
                        }),
                        render: (_, policy) => (policy.write
                          ? <SemanticTag tone="error" title="仅 dev / qa / uat / test / sit 可执行（还需该 key 允许写）；白名单之外一律按生产拦下，拒绝理由会说明是生产原因">{PRODUCTION_WRITE_LABEL}</SemanticTag>
                          : <span className="mcp-muted" title="读动作没有写策略：它不会被生产护栏拦，也不受 allow-write 影响">不适用</span>),
                      },
                    ]}
                  />
                  {inputSchemaProps.length > 0 ? (
                    <>
                      <div className="mcp-card-head mcp-card-head-sub">
                        <span className="mcp-eyebrow">入参结构</span>
                        <span className="mcp-card-title">参数定义（{inputSchemaProps.length}）</span>
                        <span className="mcp-card-note">来自 tools/list 的 inputSchema</span>
                      </div>
                      <ConsoleTable<InputSchemaPropRow>
                        tableId="mcp|params"
                        density="compact"
                        rowKey="name"
                        storageKey="infra.mcp.paramsColWidths.v2"
                        findTextOf={(prop) => [prop.name, prop.type, prop.description ?? ''].join(' ')}
                        data={inputSchemaProps}
                        columns={[
                          {
                            key: 'name',
                            widthKey: 'mcp|params|name',
                            title: '参数',
                            width: 240,
                            ellipsis: false,
                            sortKind: 'text',
                            render: (_, prop) => (
                              <span className="mcp-param-cell">
                                <span className="mcp-cell-mono" title={prop.name}>{prop.name}</span>
                                <SemanticTag
                                  tone={prop.required ? 'warning' : 'neutral'}
                                  title={prop.required
                                    ? `必填参数 ${prop.name}：tools/call 不带它会直接报错`
                                    : `可选参数 ${prop.name}：不传时按 schema 缺省处理`}
                                >
                                  {prop.required ? '必填' : '可选'}
                                </SemanticTag>
                              </span>
                            ),
                          },
                          {
                            key: 'kind',
                            widthKey: 'mcp|params|kind',
                            title: '类型',
                            width: 110,
                            sortKind: 'text',
                            sortValue: (prop) => prop.type,
                            render: (_, prop) => (
                              <span {...typeTagProps(prop.type)}>{prop.type}</span>
                            ),
                          },
                          {
                            key: 'description',
                            widthKey: 'mcp|params|description',
                            title: '说明',
                            width: 'auto',
                            ellipsis: false,
                            render: (_, prop) => <span className="mcp-param-desc">{prop.description || '—'}</span>,
                          },
                        ]}
                      />
                    </>
                  ) : null}
                  <div className="mcp-card-head mcp-card-head-sub">
                    <span className="mcp-eyebrow">调用示例</span>
                    <span className="mcp-card-title">一次真实调用的形状</span>
                    <CopyButton
                      type="link"
                      size="small"
                      label="复制示例 JSON"
                      subject="示例 JSON"
                      text="复制示例 JSON"
                      value={JSON.stringify(sampleCall, null, 2)}
                    />
                  </div>
                  <CodeBlock lang="json" text={JSON.stringify(sampleCall, null, 2)} />
                  <div className="mcp-probe-strip" role="region" aria-label="CLI 探活命令">
                    <span className="mcp-probe-label">CLI 探活</span>
                    <code className="mcp-command-code">{probeCommand}</code>
                    <CopyButton
                      type="default"
                      size="small"
                      label="复制 CLI 探活命令"
                      subject="CLI 探活命令"
                      text="复制命令"
                      value={probeCommand}
                    />
                  </div>
                </>
              ) : (
                <EmptyState
                  compact
                  description={toolKeyword.trim()
                    ? <>没有匹配「{toolKeyword.trim()}」的工具（共 {tools.length} 组）。</>
                    : toolFilter !== 'all'
                      ? <>没有符合「{toolFilter === 'readonly' ? '只读' : '含写动作'}」筛选的工具（共 {tools.length} 组）。</>
                      : '没有可展示的工具'}
                  hint={toolFilterActive ? undefined : '清单来自服务端的发现结果。'}
                >
                  {toolFilterActive ? (
                    <ResetFiltersButton size="small" onClick={() => { setToolKeyword(''); setToolFilter('all'); }} />
                  ) : null}
                </EmptyState>
              )}
            </section>
          </>
        ) : toolCatalogTab === 'resources' ? (
          <section className="mcp-card" aria-label="资源与提示词">
            <div className="mcp-card-head">
              <span className="mcp-card-title">资源（{resources.length}）</span>
              <span className="mcp-card-note">{resourceTemplates.length} 个模板</span>
            </div>
            <ConsoleTable
              tableId="mcp|resources"
              density="compact"
              rowKey="uri"
              data={resources}
              pagination={{ pageSize: 10, visibility: 'overflow' }}
              emptyDescription={overview?.resources === undefined ? '这次没读到资源面' : '资源面为空'}
              emptyHint={overview?.resources === undefined
                ? '功能未启用或权限不足。资源面只读、只覆盖三中心，秘钥永不出现。'
                : '本部署没有登记任何可读资源。'}
              findTextOf={(resource) => [resource.uri, resource.requiredPermission ?? '', resource.description ?? ''].join(' ')}
              columns={[
                {
                  key: 'uri',
                  title: '资源地址',
                  width: 280,
                  ellipsis: false,
                  sortKind: 'text',
                  render: (_, resource) => (
                    <span className="mcp-key-cell-name">
                      <code className="mcp-cell-mono" title={resource.uri}>{resource.uri}</code>
                      <CopyButton
                        size="small"
                        value={resource.uri}
                        label={`复制资源地址 ${resource.uri}`}
                        subject="资源地址"
                        stopPropagation
                      />
                    </span>
                  ),
                },
                {
                  key: 'requiredPermission',
                  title: '所需权限',
                  width: 220,
                  ellipsis: false,
                  sortKind: 'text',
                  sortValue: (resource) => resource.requiredPermission ?? '',
                  render: (_, resource) => (resource.requiredPermission
                    ? <span className="infra-code-chip mcp-resource-perm" title={`读取该资源需要的权限串 ${resource.requiredPermission}：宿主角色授出它，这把 key 才读得到`}>{resource.requiredPermission}</span>
                    : <span className="mcp-muted">—</span>),
                },
                {
                  key: 'description',
                  title: '说明',
                  width: 'auto',
                  ellipsis: false,
                  render: (_, resource) => <span className="mcp-param-desc">{resource.description ?? '—'}</span>,
                },
              ]}
            />
            {resourceTemplates.length > 0 ? (
              resourceTemplates.length >= RESOURCE_TEMPLATE_COLLAPSE_THRESHOLD ? (
                <FoldSection
                  className="mcp-details"
                  summaryClassName="mcp-details-summary"
                  bodyClassName="mcp-details-body"
                  summary={(<span className="infra-fold-text">模板：{resourceTemplates.length} 个（默认收起，展开查看全部）</span>)}
                >
                  {templateNote}
                </FoldSection>
              ) : (
                templateNote
              )
            ) : null}
          </section>
        ) : (
          <section className="mcp-card" aria-label="提示词面">
            <div className="mcp-card-head">
              <span className="mcp-card-title">提示词（{prompts.length}）</span>
              {prompts.length > 0 ? (
                <CopyButton
                  type="link"
                  size="small"
                  className="mcp-card-note"
                  label="复制 prompts/list 请求"
                  subject="提示词列表请求"
                  text="复制 prompts/list"
                  value={JSON.stringify({ jsonrpc: '2.0', id: 1, method: 'prompts/list' }, null, 2)}
                />
              ) : null}
            </div>
            <ConsoleTable
              tableId="mcp|prompts"
              density="compact"
              rowKey="name"
              data={prompts}
              pagination={{ pageSize: 10, visibility: 'overflow' }}
              emptyDescription={overview?.prompts === undefined ? '这次没读到提示词面' : '提示词面为空'}
              emptyHint={overview?.prompts === undefined
                ? '功能未启用或权限不足。'
                : '本部署没有登记任何引导提示词。'}
              findTextOf={(prompt) => [
                prompt.name,
                prompt.description ?? '',
                ...(prompt.arguments ?? []).map((arg) => arg.name),
              ].join(' ')}
              columns={[
                {
                  key: 'name',
                  title: '提示词',
                  width: 280,
                  ellipsis: false,
                  sortKind: 'text',
                  render: (_, prompt) => <span className="mcp-tool-name" title={prompt.name}>{prompt.name}</span>,
                },
                {
                  key: 'arguments',
                  title: '参数',
                  width: 280,
                  ellipsis: false,
                  searchText: (prompt) => (prompt.arguments ?? []).map((arg) => arg.name).join(' '),
                  render: (_, prompt) => (
                    <span className="mcp-prompt-args">
                      {(prompt.arguments ?? []).length ? (
                        (prompt.arguments ?? []).map((arg) => (
                          <SemanticTag
                            key={arg.name}
                            tone={arg.required ? 'warning' : 'neutral'}
                            title={arg.required
                              ? `必填参数 ${arg.name}：缺了它提示词只会渲染出 {{${arg.name}}} 占位符——不会报错，但结果不具体`
                              : `可选参数 ${arg.name}：不填时保留 {{${arg.name}}} 占位符`}
                          >
                            {arg.name}
                          </SemanticTag>
                        ))
                      ) : <span className="mcp-muted">无参数</span>}
                    </span>
                  ),
                },
                {
                  key: 'description',
                  title: '说明',
                  width: 'auto',
                  ellipsis: false,
                  render: (_, prompt) => <span className="mcp-param-desc">{prompt.description ?? '—'}</span>,
                },
              ]}
            />
            <p className="mcp-note">
              提示词缺参数不会失败，仅保留 <code>{'{{arg}}'}</code> 占位符。
            </p>
          </section>
        )}
      </div>
    );
  };

  // ─────────────────────────── 渲染：03 客户端接入 ──────────────────────────

  const renderClients = () => (
    <div className="mcp-stage-body">
      <McpSetupTab
        ipAllowlist={overview?.ipAllowlist}
        authMode={authMode}
        onAuthModeChange={setAuthMode}
        endpointUrl={endpointUrl}
        token={onboardingSecret}
        canLiveProbe={Boolean(activeKey && activeKey.enabled && !activeKey.revoked && !activeKey.expired)}
        onOpenLiveProbe={activeKey ? () => setLiveProbeKey(activeKey) : undefined}
        onJumpToKeys={() => setActiveTab('keys')}
      />
      <ol className="mcp-steps mcp-steps-horizontal">
        {[
          { no: '1', label: '选择客户端', hint: client.name, done: true },
          { no: '2', label: '带入密钥', hint: onboardingSecret ? '已带入完整明文' : '使用台账 key', done: Boolean(onboardingSecret) },
          {
            no: '3',
            label: '复制配置',
            hint: copiedClientConfig ? `已复制 ${copiedClientName ?? '配置'}，粘入后重启` : '尚未复制',
            done: copiedClientConfig,
          },
          {
            no: '4',
            label: '验证一次调用',
            hint: calls.length
              ? `已有留档：最近 ${calls.length} 条`
              : '复制不等于验证：发起一次真实请求出现留档即通',
            done: calls.length > 0,
          },
        ].map((step) => (
          <li key={step.no} className={`mcp-step${step.done ? ' is-done' : ''}`}>
            <span className="mcp-step-no" aria-hidden="true">{step.no}</span>
            <span className="mcp-step-main">
              <span className="mcp-step-label">{step.label}</span>
              <span className="mcp-step-hint" title={step.hint}>{step.hint}</span>
            </span>
          </li>
        ))}
      </ol>

      <div
        className="mcp-split mcp-split-clients"
        style={{ '--mcp-clients-w': `${clientsSplitWidth}px` } as React.CSSProperties}
      >
        <aside className="mcp-card mcp-clients-nav" aria-label="客户端矩阵">
          <div className="mcp-card-head">
            <span className="mcp-card-title">客户端矩阵</span>
            <span className="mcp-card-note">{filteredClients.length}/{CLIENT_COUNT}</span>
          </div>
          <SearchInput
            value={clientKeyword}
            onChange={setClientKeyword}
            ariaLabel="搜索客户端"
            placeholder="搜索客户端"
            width="100%"
            marginBottom={0}
            wrapperStyle={{ display: 'contents' }}
          />
          <Select<ClientKindCategory>
            size="small"
            aria-label="按接入类型筛选客户端"
            value={clientKindFilter}
            onChange={(value) => setClientKindFilter(value)}
            options={[
              { value: 'all', label: `全部接入方式 (${CLIENT_COUNT})` },
              { value: 'cli', label: 'CLI 命令行' },
              { value: 'ide', label: 'IDE / 编辑器' },
              { value: 'gui', label: '桌面 / 设置界面' },
              { value: 'bridge', label: '通用 / 桥接' },
            ]}
          />
          <div className="mcp-client-grid">
            {filteredClients.map((item) => (
              <button
                key={item.id}
                type="button"
                className={`mcp-client-chip${item.id === selectedClient ? ' is-active' : ''}`}
                aria-pressed={item.id === selectedClient}
                title={`${item.name}（${item.kind}）`}
                onClick={() => setSelectedClient(item.id)}
              >
                <span className="mcp-client-initial">{item.name.slice(0, 1)}</span>
                <span className="mcp-client-chip-text">
                  <span className="mcp-client-name">{item.name}</span>
                  <span className="mcp-client-kind">{item.kind}</span>
                </span>
              </button>
            ))}
          </div>
          {filteredClients.length === 0 ? (
            <EmptyState
              compact
              description={clientKeyword.trim()
                ? <>没有匹配「{clientKeyword.trim()}」的客户端。</>
                : clientKindFilter !== 'all'
                  ? '当前分类下没有客户端。'
                  : '还没有可选的客户端——客户端清单来自管理端配置。'}
            >
              {clientKeyword.trim() || clientKindFilter !== 'all' ? (
                <ResetFiltersButton size="small" onClick={() => { setClientKeyword(''); setClientKindFilter('all'); }} />
              ) : null}
            </EmptyState>
          ) : null}
        </aside>

        <SplitterHandle
          className="mcp-inspector-handle"
          label="拖拽调整客户端列表宽度，双击恢复默认"
          title="拖拽调整宽度；双击恢复 268px"
          value={clientsSplitWidth}
          min={CLIENTS_SPLIT_MIN_WIDTH}
          max={CLIENTS_SPLIT_MAX_WIDTH}
          onMouseDown={startClientsSplitResize}
          onDoubleClick={() => setClientsSplitWidth(CLIENTS_SPLIT_DEFAULT_WIDTH)}
          onKeyDown={onClientsSplitKeyDown}
        />

        <section className="mcp-card" aria-label="客户端详情">
          <div className="mcp-card-head">
            <span className="mcp-eyebrow">当前客户端</span>
            <span className="mcp-card-title">{client.name}</span>
            <SemanticTag tone="neutral">{client.kind}</SemanticTag>
          </div>
          <p className="mcp-note mcp-note-tight">{client.note}</p>
          <div className="mcp-actions-row">
            <CopyButton
              size="small"
              type="primary"
              label={`复制 ${client.name} 配置`}
              text="复制配置"
              onCopy={async () => {
                const res = await copyWithToast(
                  clientConfig,
                  `${client.name} 配置`,
                  onboardingSecret ? { preview: false } : undefined,
                );
                if (res.ok) {
                  setCopiedClientConfig(true);
                  setCopiedClientName(client.name);
                }
              }}
            />
            {client.snippet !== 'ui' ? (
              <Button
                size="small"
                onClick={() => {
                  const dl = downloadSpecForClientConfig(generatedClient);
                  downloadText(dl.filename, clientConfig, dl.mimeType);
                }}
              >
                下载配置
              </Button>
            ) : null}
            <CopyButton
              size="small"
              type="default"
              label="复制检测命令"
              subject="检测命令"
              text="复制检测命令"
              value={detectCommand}
            />
            {canIssue ? (
              <Button size="small" onClick={() => setActiveTab('keys')}>
                去签发密钥
              </Button>
            ) : null}
          </div>
          {client.snippet === 'ui' ? (
            <div className="mcp-ui-steps" aria-label={`${client.name} 设置步骤`}>
              <p className="mcp-ui-steps-path">
                设置界面：<code className="mcp-cell-mono">{client.configPath}</code>
              </p>
              <ol className="mcp-ui-steps-list">
                {(client.uiSteps ?? []).map((step, index) => (
                  <li key={index}>{index === 1 ? (
                    <>
                      {step}
                      <br />
                      <code className="mcp-cell-mono">URL：{endpointUrl}</code>
                      <br />
                      <code className="mcp-cell-mono">Authorization: Bearer {onboardingSecret || '<YOUR_MCP_TOKEN>'}</code>
                    </>
                  ) : step}</li>
                ))}
              </ol>
            </div>
          ) : (
            <CodeBlock lang="json" text={clientConfig} />
          )}
          {onboardingSecret ? (
            <p className="mcp-note mcp-note-tight">
              ⚠ 这一段（以及「下载配置」写出的文件）里是<b>刚生成的完整明文</b>，不要贴进共享文档、工单或群聊；
              贴进客户端后建议关掉页面——明文只在签发 / 轮换时给一次，怀疑泄露就轮换。
            </p>
          ) : null}
          <KeyValueList
            className="mcp-client-spec-kv"
            columns={4}
            density="compact"
            bordered
            ariaLabel="客户端接入规格"
            items={[
              {
                key: 'surface',
                label: '工具面',
                value: (
                  <Segmented<'compact' | 'full'>
                    size="small"
                    aria-label="工具面"
                    value={clientSurface}
                    onChange={(next) => setClientSurface(next)}
                    options={[
                      { value: 'compact', label: '精简' },
                      { value: 'full', label: '完整' },
                    ]}
                  />
                ),
                hint: clientSurface === 'compact'
                  ? `${tools.length} 组工具（仅影响发现面）`
                  : `${tools.length} 工具 + ${overview?.summary.resources ?? 0} 资源 + ${overview?.summary.prompts ?? 0} 提示词`,
              },
              {
                key: 'configPath',
                label: '配置路径',
                mono: true,
                value: (
                  <Space size={4} wrap>
                    <code className="mcp-cell-mono">{client.configPath || '—'}</code>
                    {client.configPath ? (
                      <CopyButton
                        type="link"
                        size="small"
                        label={`复制配置路径 ${client.configPath}`}
                        subject="配置路径"
                        text="复制"
                        value={client.configPath}
                      />
                    ) : null}
                  </Space>
                ),
              },
              {
                key: 'snippetType',
                label: '片段类型',
                value: client.snippet === 'none'
                  ? '不产出片段'
                  : client.snippet === 'ui'
                    ? '设置面板（无配置文件）'
                    : client.snippet.toUpperCase(),
              },
              {
                key: 'transport',
                label: '传输',
                value: <SemanticTag tone="info">Streamable HTTP</SemanticTag>,
                hint: '无状态 HTTP，无旧式 SSE。',
              },
            ]}
          />

          <div className="mcp-card-head mcp-card-head-sub">
            <span className="mcp-eyebrow">排查</span>
            <span className="mcp-card-title">客户端连不上？先核对这四件事</span>
            <CopyButton
              type="link"
              size="small"
              label="复制完整端点"
              subject="完整端点"
              text="复制完整端点"
              value={endpointUrl}
            />
          </div>
          <div className="mcp-trouble-list">
            {TROUBLESHOOTING.map((item) => (
              <div className="mcp-trouble" key={item.title}>
                <span className="mcp-trouble-title">{item.title}</span>
                <span className="mcp-trouble-body">{item.body(endpointUrl)}</span>
              </div>
            ))}
          </div>

          <div className="mcp-boundary">
            <span className="mcp-eyebrow">边界</span>
            <p>
              <strong>MCP Server 不是客户端。</strong>
              本控制台提供 <code>/mcp</code>，它不消费自己的工具面——所以这里没有「把控制台配进控制台」
              这回事。同理，任何「DBX 直连」形态在本仓不存在：写能力一律经服务端，
              页面里没有可被拿走的连接密码（这也是本仓与参考实现的一处刻意差异）。
            </p>
          </div>
        </section>
      </div>
    </div>
  );

  // ─────────────────────────── 渲染：04 密钥 ───────────────────────────────

  const usageBars = (
    <div className="mcp-usage" aria-label="近 7 天用量">
      <div className="mcp-card-head">
        <span className="mcp-card-title">近 7 天用量</span>
        <span className="mcp-card-note">
          {usageTotal > 0 ? `合计 ${usageTotal} 次 · UTC 日 · 当前筛选 ${filteredKeys.length} 把 key` : '暂无留档'}
        </span>
      </div>
      {usageTotal > 0 ? (
        <div className="mcp-usage-bars">
          {usageSeries.map((item) => (
            <div className="mcp-usage-bar" key={item.day} title={`${item.day} · ${item.count} 次`}>
              <span
                className={`mcp-usage-fill${item.count === 0 ? ' is-zero' : ''}`}
                style={{ height: `${usagePeak ? Math.max(4, Math.round((item.count / usagePeak) * 100)) : 4}%` }}
              />
              <span className="mcp-usage-day">{item.day.slice(5)}</span>
            </div>
          ))}
        </div>
      ) : (
        <EmptyState
          compact
          description="暂无留档"
          hint="没有任何 key 在这 7 天里被调用过（或 P2 的日账单还没落库）。这里不画空柱——空柱会被读成「有 7 天数据且都是 0」。"
        />
      )}
    </div>
  );

  const keyForm = formOpen ? (
    <section
      className="mcp-card mcp-form"
      aria-label="签发或编辑密钥"
      ref={formRef}
      onKeyDown={keyFormKeyDown}
    >
      <div className="mcp-card-head">
        <span className="mcp-card-title">{editingId ? `编辑「${draft.name}」` : '签发新 key'}</span>
        {!editingId && templateFrom ? (
          // 打开就是填好的，得说清「按哪把填的」——否则用户会以为面板记错了
          <span className="mcp-card-note">模板 · {templateFrom}</span>
        ) : null}
        <button type="button" className="mcp-link-button" onClick={() => setIssueDrawerOpen(true)}>抽屉向导</button>
        <button type="button" className="mcp-link-button" onClick={() => setFormOpen(false)}>收起</button>
      </div>
      <div className="mcp-form-grid">
        <label className="mcp-field">
          <span className="mcp-field-label">名称（≤80）</span>
          {/* placeholder 原来写死成 `cursor-readonly`——那是一个真实 key 的样子，用户会以为
              已经填好了（紧接着「还差: 名称」又提示必填，两头打架）。改纯提示语；模板签发时给建议名。 */}
          <Input
            ref={formNameRef}
            size="small"
            maxLength={80}
            value={draft.name}
            placeholder={templateFrom ? `可填 ${templateFrom}-copy` : '请输入名称（必填）'}
            onChange={(event) => setDraft({ ...draft, name: event.target.value })}
          />
        </label>
        {!editingId && caller?.canManageAll ? (
          <label className="mcp-field">
            <span className="mcp-field-label">归属用户（代签）</span>
            <Input
              size="small"
              value={draft.owner}
              placeholder={caller?.username ?? '留空 = 自己'}
              onChange={(event) => setDraft({ ...draft, owner: event.target.value })}
            />
          </label>
        ) : null}
        <label className="mcp-field">
          <span className="mcp-field-label">写总闸（allowWrite）</span>
          <span className="mcp-actions-row">
            <Switch
              size="small"
              checked={draft.allowWrite}
              onChange={(checked) => setDraft({ ...draft, allowWrite: checked })}
              aria-label="允许非生产写操作总闸"
            />
            <span className="mcp-muted">{draft.allowWrite ? '允许非生产写' : '纯只读'}</span>
          </span>
        </label>
        <label className="mcp-field">
          <span className="mcp-field-label">角色</span>
          {/* 包在 <label> 里也不够：antd Select 的内层 input 是 `role=combobox`，
              读屏从包裹 label 拿不到名字（实测无障碍树里它是「组合框，空白」）。显式给 aria-label。 */}
          {/* R55（2026-11-19 用户实报「下拉名字看不全」）：宿主角色档位多时翻页找角色
              很费——加 showSearch 可检索（按 label，即角色名本身；antd 默认忽略大小写）。
              其余短枚举下拉（时间窗/状态/耗时这类四五项）不加检索，保持克制。 */}
          <Select
            size="small"
            aria-label="新密钥的角色"
            showSearch
            optionFilterProp="label"
            value={draft.role}
            disabled={Boolean(editingId)}
            onChange={(value) => setDraft({ ...draft, role: value })}
            options={[
              { value: '', label: '跟随签发人档位' },
              // 2026-11-20 用户实报「下拉看不全」收尾（R55 同族）：下拉默认与触发器同宽，
              // 角色名长于控件时 option 被 textEllipsis 截断且悬停无全文——弹层宽度放开
              // （popupMatchSelectWidth=false）+ option 挂 title 兜底（弹层更宽仍可能不够）。
              ...Object.keys(limits.roleCaps ?? {}).map((role) => ({ value: role, label: role, title: role })),
            ]}
            popupMatchSelectWidth={false}
          />
        </label>
        <label className="mcp-field">
          <span className="mcp-field-label">每分钟请求</span>
          <InputNumber
            size="small"
            min={1}
            max={activeCap?.requestsPerMinute}
            value={draft.requestsPerMinute}
            onChange={(value) => setDraft({ ...draft, requestsPerMinute: Number(value ?? 60) })}
          />
        </label>
        <label className="mcp-field">
          <span className="mcp-field-label">每日配额</span>
          <InputNumber
            size="small"
            min={1}
            max={activeCap?.dailyQuota}
            value={draft.dailyQuota}
            onChange={(value) => setDraft({ ...draft, dailyQuota: Number(value ?? 5000) })}
          />
        </label>
        <label className="mcp-field">
          <span className="mcp-field-label">每月配额</span>
          <InputNumber
            size="small"
            min={1}
            max={activeCap?.monthlyQuota}
            value={draft.monthlyQuota}
            onChange={(value) => setDraft({ ...draft, monthlyQuota: Number(value ?? 100000) })}
          />
        </label>
        <label className="mcp-field">
          <span className="mcp-field-label">有效期（天，0=不过期）</span>
          <InputNumber
            size="small"
            min={0}
            max={activeCap?.maxExpiresInDays ?? 3650}
            value={draft.expiresInDays}
            onChange={(value) => setDraft({ ...draft, expiresInDays: Number(value ?? 0) })}
          />
        </label>
        {/* 2026-11-21 波8 任务3：临时口径快捷入口——一次点击同时落「窄口径 + 短命」。
            有效期用现有 key 级 expiresInDays 机制表达（不动 schema），到期即整把 key
            失效；窄口径 = 预设选中的收窄集（未勾任何则套「仅连接串」），见 applyTempScope。
            放在有效期输入框旁：用户心智里「临时」是对有效期的修饰，不是独立开关。 */}
        <div className="mcp-actions-row">
          <button type="button" className="mcp-link-button" onClick={applyTempScope}>
            临时口径（{TEMP_SCOPE_DAYS} 天）
          </button>
          {tempScopeApplied ? (
            <span className="mcp-note mcp-note-tight" role="status">
              {draft.expiresInDays} 天后自动失效，到期请重新签发
            </span>
          ) : null}
        </div>
        <label className="mcp-field">
          <span className="mcp-field-label">凭据口径</span>
          {/* 2026-11-20 凭据口径四档（后端 McpCredentialScope）：决定这把 key 调工具时
              信封里的凭据字段露到哪层。短枚举下拉不加 showSearch（与角色下拉的取舍注释同口径）；
              每档一句说明放在下方的动态 note——塞进 option 里长说明会被下拉框截断。 */}
          <Select
            size="small"
            aria-label="新密钥的凭据口径"
            value={draft.credentialScope}
            onChange={(value) => setDraft({ ...draft, credentialScope: value })}
            options={CREDENTIAL_SCOPES.map((scope) => ({ value: scope.value, label: scope.label }))}
          />
        </label>
      </div>
      {/* 当前档的一句话说明：口径是「字段露到哪层」的承诺，选了却不解释等于让用户盲选 */}
      <p className="mcp-note mcp-note-tight">
        凭据口径 · {CREDENTIAL_SCOPES.find((scope) => scope.value === draft.credentialScope)?.label}：
        {CREDENTIAL_SCOPES.find((scope) => scope.value === draft.credentialScope)?.note}
        {/* 默认档非 full 时说清「默认是谁定的」：否则「完整（默认）」这类字样会被读成
            本页硬编码，而它实际由宿主 infrastructure.mcp.default-credential-scope 决定。 */}
        {defaultCredentialScope !== 'full'
          ? '（本表单的默认档由宿主 infrastructure.mcp.default-credential-scope 决定）'
          : ''}
      </p>
      {/*
        字段级收窄（2026-11-21 K7）：口径四档回答「露到哪一层」，用户原话要的是
        「最多能查到连接串/账号，暂时不提供密码——这类细粒度控制」——同一档里还想
        再挑字段。三个刻意决定：
        ① 默认收起（details/summary，零 JS 状态零新 CSS）：不收窄的签发（绝大多数）
           不该被 15 个勾选框顶下去；
        ② 勾了才收窄：**未勾任何 = 不限制**（与后端 null 语义一致），勾选只收不放——
           这句话必须写在面板里，否则「勾了 username 没勾 url」会被读成「只露 username」
           之外还能顺带看到别的；
        ③ 密码/secret 永不在可选列表：任何口径都不透密码，列成可勾选项本身就是误导。
      */}
      <FoldSection
        className="mcp-details"
        summaryClassName="mcp-details-summary"
        bodyClassName="mcp-details-body"
            summary={(<span className="infra-fold-text">字段级收窄（{draft.fieldAllowlist.length
            ? `已勾 ${draft.fieldAllowlist.length} 项 · 只放行所列字段`
            : '未启用 · 默认不限制'}）
          {draft.namespaces.length ? ` · ns ${draft.namespaces.length} 个` : ''}
          {draft.environments.length ? ` · 环境 ${draft.environments.join('/')}` : ''}</span>)}
          >
          <p className="mcp-note mcp-note-tight">
            勾选即只放行所列字段，只收不放；未勾任何 = 不限制（随口径四档走）。
            密码/secret 永不在可选列表——任何口径都不透。
          </p>
          {/*
            预设档位（2026-11-21 波8 任务2）：一排 mcp-link-button 快捷钮，点击同时落
            credentialScope 与 fieldAllowlist（等价于手动选档+逐组勾选的快捷方式）。
            激活态命中判定走 matchScopePreset（集合相等——用户手工勾到同集合也该亮，
            预设不是「只能从预设来」）；语义口径随 R189 迁移（后端 McpCredentialPolicy）：
            字段可见 = 档允许族 ∩ 有效 allowlist（非 full 档在族内收窄，不再无条件清空）
            ——预设仍只有「full+收窄清单」与「meta+无清单」两种形态（meta 档允许族为空，
            「meta+挑字段」不存在），非 full 档的族内收窄交给字段级收窄面板、不设预设。
          */}
          <div className="mcp-actions-row" role="group" aria-label="凭据口径预设">
            <span className="mcp-field-label">预设：</span>
            {SCOPE_PRESETS.map((preset) => {
              const active = matchScopePreset(draft.credentialScope, draft.fieldAllowlist) === preset.key;
              return (
                <button
                  key={preset.key}
                  type="button"
                  className={`mcp-link-button${active ? ' is-active' : ''}`}
                  aria-pressed={active}
                  title={preset.hint}
                  onClick={() => setDraft({
                    ...draft,
                    credentialScope: preset.credentialScope,
                    // null = 不限制 → 空勾选集（后端 null 语义）；数组 → 直接替换勾选集
                    fieldAllowlist: preset.fieldAllowlist ? [...preset.fieldAllowlist] : [],
                  })}
                >
                  {preset.label}
                </button>
              );
            })}
          </div>
          {SCOPE_FIELD_GROUPS.map((group) => {
            const picked = group.fields.filter((item) => draft.fieldAllowlist.includes(item.field)).length;
            return (
              <div className="mcp-field-group" key={group.key}>
                <span className="mcp-field-label">
                  {group.label}（{picked}/{group.fields.length}）——{group.hint}
                </span>
                <div className="mcp-check-grid">
                  {group.fields.map((item) => (
                    <Checkbox
                      key={item.field}
                      checked={draft.fieldAllowlist.includes(item.field)}
                      onChange={(event) => setDraft({
                        ...draft,
                        fieldAllowlist: normalizeFieldSelection(event.target.checked
                          ? [...draft.fieldAllowlist, item.field]
                          : draft.fieldAllowlist.filter((field) => field !== item.field)),
                      })}
                    >
                      {/* 与工具白名单同款：label 挂 title 悬停看 wire 名（勾的值就是它） */}
                      <span title={item.field}>{item.label}</span>
                    </Checkbox>
                  ))}
                </div>
                <div className="mcp-actions-row">
                  {/* 组内全选/清空：mcp-link-button 同「显示全部」形态，零新样式 */}
                  <button
                    type="button"
                    className="mcp-link-button"
                    onClick={() => setDraft({
                      ...draft,
                      fieldAllowlist: normalizeFieldSelection([
                        ...draft.fieldAllowlist,
                        ...group.fields.map((item) => item.field),
                      ]),
                    })}
                  >
                    全选本组
                  </button>
                  <button
                    type="button"
                    className="mcp-link-button"
                    onClick={() => setDraft({
                      ...draft,
                      fieldAllowlist: draft.fieldAllowlist.filter(
                        (field) => !group.fields.some((item) => item.field === field),
                      ),
                    })}
                  >
                    清空本组
                  </button>
                </div>
              </div>
            );
          })}
          <div className="mcp-field-group">
            <span className="mcp-field-label">环境标识（{draft.environments.length} 个）</span>
            {/* 一键环境标识（2026-11-24）：tags 开放词表（宿主自定义环境名），留空 = 不限制。
                生产环境即使列入也仍需超管权限——这里只收窄可见面，绝不放大权限。 */}
            <Select
              mode="tags"
              size="small"
              aria-label="新密钥的环境标识限定"
              value={draft.environments}
              onChange={(value) => setDraft({ ...draft, environments: normalizeNamespaces(value) })}
              placeholder="qa / uat"
              popupMatchSelectWidth={false}
            />
            <p className="mcp-note mcp-note-tight">
              留空 = 不限制；填 qa/uat 后该 key 的连接、配置与导出都只看得见这些环境。
              生产环境另需超级管理员权限（本项只收窄可见范围，放不开任何写能力）。
            </p>
          </div>
          <div className="mcp-field-group">
            <span className="mcp-field-label">命名空间（{draft.namespaces.length} 个）</span>
            {/* mode=tags：ns 是开放词表（宿主自定义），不能给死 options；aria-label
                同权限串下拉的裁决——读屏从包裹 label 拿不到组合框名字。 */}
            <Select
              mode="tags"
              size="small"
              aria-label="新密钥的命名空间限定"
              value={draft.namespaces}
              onChange={(value) => setDraft({ ...draft, namespaces: normalizeNamespaces(value) })}
              placeholder="prod"
              popupMatchSelectWidth={false}
            />
            <p className="mcp-note mcp-note-tight">
              留空 = 不限制；仅约束连接与配置查询（infra_connections / infra_configs），
              资源面按 URI 寻址、不适用命名空间维度——如实标注，别让人以为它护住了一切。
            </p>
          </div>
          {/*
            按连接覆盖（2026-11-21 波8 任务4；2026-11-22 match 键扩五选一）——用户
            「细维度」诉求的完整答案：基线（上面的勾选）之上，按命中维度（productType/
            environment/connectionId 三键看连接行坐标，tool/action 两键看调用面——调了
            哪个工具/哪个动作）再收窄。后端语义：命中行的有效口径 = 基线 ∩ 条目清单，
            **只收不放**（override 不能比基线宽）；expiresAt 到期条目自动失效回基线；
            密码类字段进不了条目清单（签发链 400，红线任何口径/覆盖不可见）。
            简版形态：每条 = match 五选一下拉 + match 值 + 可选 ISO 到期 + 复用 23 键勾选组；
            tool 值走工具目录 Select（单选等值匹配），action 值走 AutoComplete 自由输入
            （动作全集前端没有权威清单，候选只是各工具 actions 的已知并集）。
          */}
          <div className="mcp-field-group">
            <div className="mcp-actions-row">
              <span className="mcp-field-label">
                按连接覆盖（{draft.scopeOverrides.length} 条{draft.scopeOverrides.length ? ' · 命中行再收窄' : ''}）
              </span>
              <button
                type="button"
                className="mcp-link-button"
                onClick={() => setDraft({
                  ...draft,
                  scopeOverrides: [
                    ...draft.scopeOverrides,
                    { matchKey: 'productType', matchValue: '', fieldAllowlist: [], expiresAt: '' },
                  ],
                })}
              >
                添加覆盖
              </button>
            </div>
            <p className="mcp-note mcp-note-tight">
              对命中的连接行在基线之上再收窄（基线 ∩ 覆盖清单，只收不放——覆盖不能比基线宽）；
              expiresAt 到期自动回基线；密码任何口径/覆盖都不可见。留空 = 不启用。
            </p>
            {draft.scopeOverrides.map((item, index) => (
              <div className="mcp-field-group" key={`scope-override-${index}`}>
                <div className="mcp-actions-row">
                  <Select
                    size="small"
                    aria-label={`覆盖条件维度 ${index + 1}`}
                    value={item.matchKey}
                    onChange={(value) => setDraft({
                      ...draft,
                      scopeOverrides: draft.scopeOverrides.map((entry, i) => (
                        i === index ? { ...entry, matchKey: value as ScopeOverrideMatchKey } : entry
                      )),
                    })}
                    options={SCOPE_OVERRIDE_MATCH_KEYS.map((meta) => ({
                      value: meta.key,
                      label: meta.label,
                      // 每键一句说明挂 option title（判例同权限串下拉：悬停看全量口径）
                      title: meta.hint,
                    }))}
                  />
                  {item.matchKey === 'tool' ? (
                    /* 工具名单选等值匹配（后端 wire 是单值）：选项=工具目录全集（与白名单
                       勾选同源），长工具名判例同权限串下拉——option title + 弹层宽度放开。 */
                    <Select
                      size="small"
                      aria-label={`覆盖条件值 ${index + 1}`}
                      value={item.matchValue || undefined}
                      allowClear
                      showSearch
                      optionFilterProp="label"
                      onChange={(value) => setDraft({
                        ...draft,
                        scopeOverrides: draft.scopeOverrides.map((entry, i) => (
                          i === index ? { ...entry, matchValue: value ?? '' } : entry
                        )),
                      })}
                      options={overrideToolOptions}
                      placeholder={OVERRIDE_VALUE_PLACEHOLDERS.tool}
                      popupMatchSelectWidth={false}
                    />
                  ) : item.matchKey === 'action' ? (
                    /* 动作名自由输入（全集前端没有）：AutoComplete 只给已知动作并集做
                       提示性候选，形态判例同 ToolbarFilters 的「加条件」框。 */
                    <AutoComplete
                      size="small"
                      aria-label={`覆盖条件值 ${index + 1}`}
                      value={item.matchValue}
                      allowClear
                      onChange={(value) => setDraft({
                        ...draft,
                        scopeOverrides: draft.scopeOverrides.map((entry, i) => (
                          i === index ? { ...entry, matchValue: value } : entry
                        )),
                      })}
                      options={overrideActionOptions}
                      placeholder={OVERRIDE_VALUE_PLACEHOLDERS.action}
                    />
                  ) : (
                    <Input
                      size="small"
                      aria-label={`覆盖条件值 ${index + 1}`}
                      value={item.matchValue}
                      placeholder={OVERRIDE_VALUE_PLACEHOLDERS[item.matchKey]}
                      onChange={(event) => setDraft({
                        ...draft,
                        scopeOverrides: draft.scopeOverrides.map((entry, i) => (
                          i === index ? { ...entry, matchValue: event.target.value } : entry
                        )),
                      })}
                    />
                  )}
                  <Input
                    size="small"
                    aria-label={`覆盖到期时间 ${index + 1}（可选）`}
                    value={item.expiresAt}
                    placeholder="到期（可选，ISO-8601 如 2026-12-01T00:00:00Z）"
                    onChange={(event) => setDraft({
                      ...draft,
                      scopeOverrides: draft.scopeOverrides.map((entry, i) => (
                        i === index ? { ...entry, expiresAt: event.target.value } : entry
                      )),
                    })}
                  />
                  <button
                    type="button"
                    className="mcp-link-button"
                    onClick={() => setDraft({
                      ...draft,
                      scopeOverrides: draft.scopeOverrides.filter((_, i) => i !== index),
                    })}
                  >
                    删除
                  </button>
                </div>
                {/* 每条一行的 match 摘要（列表态人读文本）：「工具=infra_connections」
                    「动作=get」这类短名形态，键说明跟随当前选择（判例同口径四档的动态 note）。 */}
                <p className="mcp-note mcp-note-tight">
                  命中:{scopeOverrideMatchSummary(item.matchKey, item.matchValue)}
                  ——{SCOPE_OVERRIDE_MATCH_KEYS.find((meta) => meta.key === item.matchKey)?.hint ?? ''}
                </p>
                {/* tool/action 空值行内提示：这两键空条目会被提交侧静默过滤（以为生效
                    实际没有），与保存闸（draftMissing）同判据,在这里先说清楚。 */}
                {(item.matchKey === 'tool' || item.matchKey === 'action') && !item.matchValue.trim() ? (
                  <p className="mcp-field-error">
                    按{SCOPE_OVERRIDE_MATCH_KEYS.find((meta) => meta.key === item.matchKey)?.shortLabel}的值未填,该条目不会生效——填写后才能保存
                  </p>
                ) : null}
                {SCOPE_FIELD_GROUPS.map((group) => {
                  const picked = group.fields.filter((fieldItem) => item.fieldAllowlist.includes(fieldItem.field)).length;
                  return (
                    <div className="mcp-field-group" key={`scope-override-${index}-${group.key}`}>
                      <span className="mcp-field-label">
                        覆盖放行 · {group.label}（{picked}/{group.fields.length}）
                      </span>
                      <div className="mcp-check-grid">
                        {group.fields.map((fieldItem) => (
                          <Checkbox
                            key={fieldItem.field}
                            checked={item.fieldAllowlist.includes(fieldItem.field)}
                            onChange={(event) => setDraft({
                              ...draft,
                              scopeOverrides: draft.scopeOverrides.map((entry, i) => (
                                i === index
                                  ? {
                                    ...entry,
                                    fieldAllowlist: normalizeFieldSelection(event.target.checked
                                      ? [...entry.fieldAllowlist, fieldItem.field]
                                      : entry.fieldAllowlist.filter((field) => field !== fieldItem.field)),
                                  }
                                  : entry
                              )),
                            })}
                          >
                            <span title={fieldItem.field}>{fieldItem.label}</span>
                          </Checkbox>
                        ))}
                      </div>
                    </div>
                  );
                })}
              </div>
            ))}
          </div>
          {/*
            口径试算（scope-preview）：合成样例的 before/after 对照——回答「勾成这样，
            工具面看到什么」。样例由后端合成（不读真实连接），试算本身不构成泄密面。
          */}
          <div className="mcp-field-group">
            <div className="mcp-actions-row">
              <span className="mcp-field-label">口径试算（合成样例，非真实数据）</span>
              <Button size="small" loading={scopePreviewLoading} onClick={() => void runScopePreview()}>
                试算当前组合
              </Button>
            </div>
            {scopePreviewError
              ? <p className="mcp-note mcp-note-tight">{scopePreviewError}</p>
              : null}
            {scopePreviewModel ? (
              <div className="mcp-inspector-body">
                {/* notes 渲染档：服务端边注（合成样例口径/ns 边界），逐条一档 */}
                {scopePreviewModel.notes.map((note) => (
                  <p className="mcp-note mcp-note-tight" key={note}>{note}</p>
                ))}
                <div className="mcp-actions-row">
                  <span className="mcp-field-label">连接行对照（字段 · 收窄前 → 收窄后）</span>
                </div>
                <KeyValueList
                  columns={1}
                  density="compact"
                  ariaLabel="连接行对照"
                  items={scopePreviewModel.connectionRows.map((row) => ({
                    key: row.field,
                    label: row.field,
                    value: row.changed ? `${row.before} → ${row.after}` : row.before,
                    mono: true,
                  }))}
                />
                <div className="mcp-actions-row">
                  <span className="mcp-field-label">配置片段打码对照</span>
                </div>
                <KeyValueList
                  columns={2}
                  density="compact"
                  bordered
                  ariaLabel="配置片段打码对照"
                  items={[
                    { key: 'before', label: '收窄前', value: <CodeBlock lang="properties" text={scopePreviewModel.configBefore || '—'} /> },
                    { key: 'after', label: '收窄后', value: <CodeBlock lang="properties" text={scopePreviewModel.configAfter || '—'} /> },
                  ]}
                />
                <div className="mcp-actions-row">
                  <span className="mcp-field-label">字段裁决（这个组合下露不露、为什么）</span>
                </div>
                <KeyValueList
                  columns={1}
                  density="compact"
                  ariaLabel="字段裁决"
                  items={scopePreviewModel.fieldVerdicts.map((verdict) => ({
                    key: verdict.field,
                    label: verdict.field,
                    value: (
                      <span className={verdict.visible ? undefined : 'mcp-muted'}>
                        {verdict.visible ? '可见' : '不透'}{verdict.reason ? `——${verdict.reason}` : ''}
                      </span>
                    ),
                  }))}
                />
              </div>
            ) : (!scopePreviewError && !scopePreviewLoading ? (
              <p className="mcp-note mcp-note-tight">
                先试算再提交：对照表显示「勾成这样，工具面看到什么」（连接行字段与配置片段）。
              </p>
            ) : null)}
          </div>
        
          </FoldSection>
      {activeCap ? (
        <p className="mcp-note mcp-note-tight">
          角色上限：{activeCap.requestsPerMinute}/min · 日 {activeCap.dailyQuota} · 月 {activeCap.monthlyQuota} ·
          有效期 {activeCap.maxExpiresInDays} 天。超过上限的提交会被 400 拒绝——这里先把上限显示出来，
          而不是让人提交后才知道。
        </p>
      ) : null}

      <div className="mcp-field-group">
        <span className="mcp-field-label">工具白名单（{draft.allowedTools.length}/{tools.length}）</span>
        <div className="mcp-check-grid">
          {(allowedToolsExpanded ? tools : tools.slice(0, ALLOWED_TOOLS_REVEAL_STEP)).map((tool) => (
            <Checkbox
              key={tool.name}
              checked={draft.allowedTools.includes(tool.name)}
              onChange={(event) => setDraft({
                ...draft,
                allowedTools: event.target.checked
                  ? [...draft.allowedTools, tool.name]
                  : draft.allowedTools.filter((name) => name !== tool.name),
              })}
            >
              {/* 2026-11-20 用户实报「看不全」：网格列 180px 起，长工具名换行前先被挤窄——
                  label 内容包一层 span 挂 title（与 R62 工具 chip 同款悬停全文），零新 CSS。 */}
              <span title={tool.name}>{tool.name}</span>
            </Checkbox>
          ))}
        </div>
        {/* clamp 封顶内滚的渐进出口（2026-11-22 W-A1，同资源/提示词列表刀）：出口在
            滚动区外常驻视野（放进 grid 会变成一枚 180px 的窄格，client-grid 同款裁决）；
            clamp 保留不动——展开后内滚条自然变短，不承诺全屏铺开。 */}
        {tools.length > ALLOWED_TOOLS_REVEAL_STEP ? (
          <ShowMoreRow
            inline
            ariaExpanded={allowedToolsExpanded}
            label={allowedToolsExpanded ? `收起（只列前 ${ALLOWED_TOOLS_REVEAL_STEP} 项）` : `显示全部 ${tools.length} 项`}
            onClick={() => setAllowedToolsExpanded((current) => !current)}
          />
        ) : null}
      </div>

      <div className="mcp-field-group">
        <span className="mcp-field-label">
          权限串（{draft.permissions.length}）—— 与工具白名单是两级授权，缺一个都会被 403
        </span>
        {/* 它的 label 是旁边的 span（不是包裹它的 <label>），所以读屏拿不到名字——
            实测无障碍树里这个 `mode=tags` 的下拉是「组合框，空白」。显式给 aria-label。 */}
        <Select
          mode="tags"
          size="small"
          aria-label="新密钥的权限串"
          value={draft.permissions}
          showSearch
          optionFilterProp="label"
          onChange={(value) => setDraft({ ...draft, permissions: value })}
          // 2026-11-20 用户实报「下拉看不全」收尾：权限串长（infra:connection:view 这类），
          // 下拉默认与触发器同宽必截断——option 挂 title 给全文，弹层宽度放开。
          // 2026-11-22 W-A1 补 showSearch + optionFilterProp="label"：权限串几十条且
          // 同前缀（infra: 前的噪声占大半），键入即滤比肉眼扫快——与覆盖条件工具下拉同刀。
          options={(overview?.summary.permissions ?? []).map((permission) => ({ value: permission, label: permission, title: permission }))}
          placeholder="infra:connection:view"
          popupMatchSelectWidth={false}
        />
      </div>

      <p className="mcp-note mcp-note-tight">
        <SemanticTag tone="error">{PRODUCTION_WRITE_LABEL}</SemanticTag>
        {' '}与这里的选择无关：勾了写工具也只放行<b>非生产</b>写，生产写在代码层硬禁。
      </p>

      <div className="mcp-actions-row">
        <Button
          size="small"
          type="primary"
          loading={submitting}
          disabled={draftMissing.length > 0}
          aria-describedby="mcp-key-form-hint"
          onClick={() => void submitDraft()}
        >
          {editingId ? '保存修改' : '创建 key'}
        </Button>
        <Button size="small" onClick={() => setFormOpen(false)}>取消</Button>
        {/* 动态说出**还差哪一条**：原来只有一句静态说明，按钮为什么是灰的得自己去猜。
            role=status 让读屏在条件变化时播报（不是每次渲染都打断）。 */}
        <span
          id="mcp-key-form-hint"
          role="status"
          className={draftMissing.length ? 'mcp-field-error' : 'mcp-muted'}
        >
          {draftMissing.length
            ? `还差：${draftMissing.join(' · ')}`
            : '三条都满足，可以提交（后端仍会复核）'}
        </span>
      </div>
    </section>
  ) : null;

  const ledger = (
    <section className="mcp-card mcp-ledger" aria-label="密钥台账">
      <div className="mcp-card-head">
        <span className="mcp-card-title">密钥台账</span>
        <span className="mcp-card-note">{filteredKeys.length}/{keys.length}</span>
        {canExportProd ? (
          <Button size="small" loading={issuingExportToken} onClick={() => void issueMcpExportToken()}>
            生产导出令牌
          </Button>
        ) : null}
      </div>
      {canExportProd && mcpExportToken ? (
        <KeyValueList
          columns={1}
          density="compact"
          bordered
          ariaLabel="生产导出令牌"
          items={[
            {
              key: 'exportToken',
              label: 'exportToken（120s 一次性令牌）',
              span: 'full',
              mono: true,
              value: (
                <Space size={6} wrap>
                  <code className="mcp-cell-mono">{mcpExportToken}</code>
                  <CopyButton
                    type="link"
                    size="small"
                    label="复制 MCP 生产导出令牌"
                    subject="MCP 生产导出令牌"
                    text="复制"
                    value={mcpExportToken}
                    preview={false}
                  />
                </Space>
              ),
              hint: (
                <>
                  120 秒内一次性、用掉即失效；只放宽 <code>dbx-config</code> 的生产行（导出仍只含坐标、
                  不含密码，生产行在 DBX 侧只读）。它<b>不是</b> MCP key——别和 key 明文混用。
                </>
              ),
            },
          ]}
        />
      ) : null}
      {nearLimitOnly ? (
        <p className="mcp-note mcp-note-tight">
          正在只看「即将耗尽」的 {kpi.nearLimit} 把。
          <button type="button" className="mcp-link-button" onClick={() => setNearLimitOnly(false)}>
            取消这个筛选
          </button>
        </p>
      ) : null}
      <div className="mcp-filter-row">
        {/* 2026-11-19 实测无障碍树：这一行的 1 个搜索框 + 2 个下拉**都没有可访问名**
            （下拉是 antd 的 `role=combobox` 内层 input，读屏只念「组合框，空白」）。
            这里补 aria-label——它们三个都没有可见 label，只有占位或当前值。 */}
        <SearchInput
          value={keyKeyword}
          onChange={setKeyKeyword}
          ariaLabel="按名称、前缀或归属搜索密钥"
          placeholder="搜索名称 / 前缀 / 归属"
          width="100%"
          marginBottom={0}
          wrapperStyle={{ display: 'contents' }}
        />
        <Select
          size="small"
          aria-label="按状态筛选密钥"
          value={keyStatusFilter}
          onChange={(value) => setKeyStatusFilter(value)}
          options={[
            { value: 'all', label: '全部状态' },
            { value: 'active', label: '启用' },
            { value: 'revoked', label: '已撤销' },
          ]}
        />
        <Select
          size="small"
          aria-label="密钥排序方式"
          value={keySort}
          onChange={(value) => setKeySort(value)}
          options={[
            { value: 'created', label: '按创建时间' },
            { value: 'lastUsed', label: '按最近使用' },
            { value: 'today', label: '按今日请求' },
            { value: 'name', label: '按名称' },
          ]}
        />
        {/* 筛选态常驻出口：有任一筛选就出现，不必先过滤到 0 条才找得到清除入口。 */}
        {keyKeyword.trim() || keyStatusFilter !== 'all' || nearLimitOnly ? (
          <ResetFiltersButton
            variant="quiet"
            onClick={() => { setKeyKeyword(''); setKeyStatusFilter('all'); setNearLimitOnly(false); }}
          />
        ) : null}
      </div>
      {!keysLoading && keysDenied ? (
        <EmptyState
          description="无密钥台账查看权限"
          hint="需要 infra:mcp:overview。授权在宿主的角色模型里做；若宿主权限表里没有这一行，先建权限点再授。"
        />
      ) : !keysLoading && keysDisabled ? (
        <EmptyState
          description="密钥面板未启用"
          hint="接口 404：需在宿主置 infrastructure.mcp.enabled=true。"
        />
      ) : (
        <div className="mcp-key-list">
          <ConsoleTable<McpKeyRecord>
            tableId="mcp|keys"
            density="compact"
            rowKey="id"
            data={filteredKeys}
            loading={keysLoading}
            loadError={!keysLoading && keysFailed && !keysDenied && !keysDisabled
              ? { title: '密钥台账未加载', description: keysFailed, onRetry: () => void loadKeys() }
              : null}
            storageKey="infra.mcp.keyColWidths.v2"
            search="hotkey"
            scroll={{ x: 960 }}
            pagination={{
              pageSize: 20,
              pageSizeOptions: [20, 50, 100],
              showSizeChanger: true,
              visibility: 'overflow',
            }}
            findTextOf={(key) => [
              key.name, key.prefix, key.role, key.owner,
              key.allowWrite ? '可写' : '', ...key.allowedTools,
            ].map((v) => String(v ?? '')).join(' ')}
            activeRowKey={selectedKeyId}
            onRowActivate={(record) => setSelectedKeyId(record.id)}
            rowClassName={(record) => (selectedKeyId === record.id ? 'mcp-key-row-picked' : '')}
            emptyText={keys.length === 0 ? (
              <EmptyState
                description="还没有任何 key"
                hint="任何请求都会 401（fail-closed）。yaml 里声明的 bootstrap key 也会出现在台账里，所以「台账为空」意味着这个端点当前谁都认证不了。"
              >
                {canIssue ? (
                  <>
                    <Button type="primary" size="small" icon={<SafetyCertificateOutlined />} onClick={openIssueForm}>
                      签发第一把 key
                    </Button>
                    <Button size="small" onClick={() => setActiveTab('clients')}>先看客户端怎么接</Button>
                  </>
                ) : (
                  <span className="mcp-note">
                    签发需要 <code>{ISSUE_PERMISSION}</code> 权限：请联系持有该权限的管理员，
                    或让其在 04 密钥页为你签发一把只读 key。
                  </span>
                )}
              </EmptyState>
            ) : (
              <EmptyState
                compact
                description={<>没有符合当前条件的密钥（共 {keys.length} 把）。</>}
              >
                <ResetFiltersButton
                  size="small"
                  onClick={() => { setKeyKeyword(''); setKeyStatusFilter('all'); setNearLimitOnly(false); }}
                />
              </EmptyState>
            )}
            columns={[
              {
                key: 'name',
                widthKey: 'mcp|keys|name',
                title: '名称 · 前缀',
                width: 260,
                ellipsis: true,
                sortKind: 'text',
                sortValue: (key) => key.name || '',
                render: (_, key) => (
                  <span className="mcp-key-cell-name">
                    <button
                      type="button"
                      className="mcp-key-name-button"
                      aria-pressed={selectedKeyId === key.id}
                      title={`${key.name || '（未命名）'}（${key.owner}）`}
                      onClick={(event) => { event.stopPropagation(); setSelectedKeyId(key.id); }}
                    >
                      {key.name || '（未命名）'}
                    </button>
                    <span className="mcp-cell-mono">{key.prefix || '—'}</span>
                    {key.prefix ? (
                      <CopyButton
                        size="small"
                        value={key.prefix}
                        label={`复制前缀 ${key.prefix}`}
                        subject="前缀"
                        stopPropagation
                      />
                    ) : null}
                  </span>
                ),
              },
              {
                key: 'status',
                widthKey: 'mcp|keys|status',
                title: '状态',
                width: 120,
                sortKind: 'status',
                sortValue: (key) => keyStatus(key).label,
                render: (_, key) => {
                  const status = keyStatus(key);
                  return (
                    <span>
                      <SemanticTag tone={status.tone}>{status.label}</SemanticTag>
                      {credentialScopeFlag(key.credentialScope)}
                    </span>
                  );
                },
              },
              {
                key: 'role',
                widthKey: 'mcp|keys|role',
                title: '角色',
                width: 110,
                sortKind: 'text',
                render: (_, key) => (
                  <SemanticTag tone="neutral" title={`签发时指定的宿主角色 ${key.role}：工具执行期的权限裁决按这个角色走`}>
                    {key.role}
                  </SemanticTag>
                ),
              },
              {
                key: 'write',
                widthKey: 'mcp|keys|write',
                title: '可写',
                width: 80,
                sortKind: 'status',
                sortValue: (key) => (key.allowWrite ? 1 : 0),
                render: (_, key) => (key.allowWrite
                  ? <SemanticTag tone="warning">可写</SemanticTag>
                  : <span className="mcp-muted">—</span>),
              },
              {
                key: 'tools',
                widthKey: 'mcp|keys|tools',
                title: '工具',
                width: 76,
                align: 'right',
                sortKind: 'number',
                sortValue: (key) => key.allowedTools.length || tools.length,
                render: (_, key) => key.allowedTools.length || tools.length,
              },
              {
                key: 'lastUsedAt',
                widthKey: 'mcp|keys|lastUsedAt',
                title: '最近使用',
                width: 160,
                sortKind: 'time',
                sortValue: (key) => key.lastUsedAt ?? 0,
                render: (_, key) => <span className="mcp-cell-mono">{formatEpoch(key.lastUsedAt)}</span>,
              },
              {
                key: 'actions',
                widthKey: 'mcp|keys|actions',
                title: '操作',
                width: 260,
                searchable: false,
                resizable: false,
                render: (_, key) => (
                  <span className="mcp-key-row-actions">
                    <CopyButton
                      type="link"
                      size="small"
                      label={`复制「${key.name}」的完整 key`}
                      text="复制 key"
                      stopPropagation
                      onCopy={() => void copyKeySecret(key)}
                    />
                    {key.enabled && !key.revoked && !key.expired ? (
                      <button
                        type="button"
                        className="mcp-link-button"
                        onClick={(event) => { event.stopPropagation(); setLiveProbeKey(key); }}
                      >
                        在线试调
                      </button>
                    ) : null}
                    <button
                      type="button"
                      className="mcp-link-button"
                      onClick={(event) => { event.stopPropagation(); setSelectedKeyId(key.id); setActiveTab('audit'); setAuditViewMode('mcp'); }}
                    >
                      审计
                    </button>
                    {canIssue ? (
                      <button type="button" className="mcp-link-button" onClick={(event) => { event.stopPropagation(); openEditForm(key); }}>
                        编辑
                      </button>
                    ) : null}
                    {canIssue ? (
                      <button type="button" className="mcp-link-button" onClick={(event) => { event.stopPropagation(); runRotate(key); }}>
                        轮换
                      </button>
                    ) : null}
                    {canRevoke ? (
                      <button type="button" className="mcp-link-button is-danger" onClick={(event) => { event.stopPropagation(); runRevoke(key); }}>
                        撤销
                      </button>
                    ) : null}
                  </span>
                ),
              },
            ]}
          />
        </div>
      )}
    </section>
  );

  const inspector = (
    <aside className="mcp-card mcp-inspector" aria-label="密钥检查器">
      <div className="mcp-card-head">
        <span className="mcp-eyebrow">密钥检查器</span>
        <span className="mcp-card-title">{activeKey?.name || '未选择密钥'}</span>
        {activeKey ? <span className="mcp-card-note">{activeKey.owner} · {activeKey.role} · {activeKey.prefix}</span> : null}
      </div>
      {activeKey ? (
        <>
          <div className="mcp-actions-row">
            <CopyButton
              type="default"
              size="small"
              label={`复制「${activeKey.name}」的完整 key`}
              text="复制 key"
              onCopy={() => void copyKeySecret(activeKey)}
            />
            <McpKeysTab
              activeKey={activeKey}
              selectedClientName={client.name}
              onLiveProbe={(target) => setLiveProbeKey(target)}
              onGoToClientSetup={() => setActiveTab('clients')}
            />
            <Button size="small" onClick={() => setActiveTab('clients')}>接入配置</Button>
            <Button size="small" onClick={() => { setSelectedKeyId(activeKey.id); setActiveTab('audit'); setAuditViewMode('mcp'); }}>审计</Button>
            {canIssue ? <Button size="small" onClick={() => runRotate(activeKey)}>轮换</Button> : null}
            {canRevoke ? <Button size="small" danger onClick={() => runRevoke(activeKey)}>撤销</Button> : null}
          </div>
          <Segmented<'summary' | 'scope' | 'calls' | 'log'>
            size="small"
            aria-label="检查器视图"
            value={inspectorTab}
            onChange={(next) => setInspectorTab(next)}
            options={[
              { value: 'summary', label: '概览' },
              { value: 'scope', label: '范围' },
              { value: 'calls', label: '调用' },
              { value: 'log', label: '记录' },
            ]}
          />

          {inspectorTab === 'summary' ? (() => {
            const todayPercent = asPercent(activeKey.todayCount ?? 0, activeKey.dailyQuota);
            const monthPercent = asPercent(activeKey.monthCount ?? 0, activeKey.monthlyQuota);
            const expiringSoon = activeKey.expiresAt !== null && activeKey.expiresAt - Date.now() <= KEY_EXPIRY_WARN_MS;
            const narrowingLines = scopeNarrowingSummary(
              activeKey.fieldAllowlist,
              activeKey.namespaces,
              (activeKey.scopeOverrides ?? []).length,
              activeKey.environments,
            );
            return (
              <div className="mcp-inspector-body">
                <KeyValueList
                  columns={2}
                  density="compact"
                  bordered
                  ariaLabel="密钥概览"
                  items={[
                    { key: 'requestCount', label: '累计调用', value: activeKey.requestCount, mono: true },
                    { key: 'toolKinds', label: '工具种类', value: Object.keys(activeKey.toolCounts ?? {}).length, mono: true },
                    { key: 'permissions', label: '权限串', value: activeKey.permissions.length, mono: true },
                    { key: 'allowedTools', label: '工具白名单', value: activeKey.allowedTools.length || tools.length, mono: true },
                    {
                      key: 'todayQuota',
                      label: '今日用量',
                      value: (
                        <span className={todayPercent >= 80 ? 'is-warn' : undefined}>
                          {`${activeKey.todayCount ?? 0}/${activeKey.dailyQuota || '∞'} · ${todayPercent}%`}
                        </span>
                      ),
                      mono: true,
                      hint: activeKey.dailyQuota
                        ? `剩 ${Math.max(0, activeKey.dailyQuota - (activeKey.todayCount ?? 0))} 次 · 配额在 UTC 零点重置`
                        : '配额在 UTC 零点重置',
                    },
                    {
                      key: 'monthQuota',
                      label: '本月用量',
                      value: (
                        <span className={monthPercent >= 80 ? 'is-warn' : undefined}>
                          {`${activeKey.monthCount ?? 0}/${activeKey.monthlyQuota || '∞'} · ${monthPercent}%`}
                        </span>
                      ),
                      mono: true,
                      hint: activeKey.monthlyQuota ? `剩 ${Math.max(0, activeKey.monthlyQuota - (activeKey.monthCount ?? 0))} 次` : undefined,
                    },
                    { key: 'rpm', label: '速率限制', value: `${activeKey.requestsPerMinute}/min`, mono: true },
                    {
                      key: 'prefix',
                      label: '前缀',
                      value: activeKey.prefix || '—',
                      mono: true,
                      copyText: activeKey.prefix || null,
                      copyLabel: '复制前缀',
                    },
                    { key: 'createdAt', label: '创建', value: formatEpoch(activeKey.createdAt), mono: true },
                    {
                      key: 'expiresAt',
                      label: '到期',
                      value: (
                        <span className={expiringSoon ? 'is-warn' : undefined}>
                          {activeKey.expiresAt ? formatEpoch(activeKey.expiresAt) : '长期'}
                        </span>
                      ),
                      mono: true,
                    },
                    { key: 'lastTool', label: '最近工具', value: activeKey.lastTool || '—', mono: true },
                    {
                      key: 'errorCount',
                      label: '错误',
                      value: <span className={activeKey.errorCount > 0 ? 'is-warn' : undefined}>{activeKey.errorCount}</span>,
                      mono: true,
                    },
                    {
                      key: 'credentialScope',
                      label: '凭据口径',
                      span: 'full',
                      value: (
                        <span title={CREDENTIAL_SCOPES.find((scope) => scope.value === activeKey.credentialScope)?.note ?? CREDENTIAL_SCOPES[0].note}>
                          {CREDENTIAL_SCOPES.find((scope) => scope.value === activeKey.credentialScope)?.label ?? CREDENTIAL_SCOPES[0].label}
                        </span>
                      ),
                    },
                    {
                      key: 'narrowing',
                      label: '细粒度收窄',
                      span: 'full',
                      hidden: narrowingLines.length === 0,
                      value: (
                        <div className="mcp-lifecycle">
                          {narrowingLines.map((line) => <span key={line}>{line}</span>)}
                        </div>
                      ),
                    },
                  ]}
                />
                {canIssue ? (
                  <Button size="small" onClick={() => openIssueFormFromTemplate(activeKey)}>以此为模板签发</Button>
                ) : null}
              </div>
            );
          })() : null}

          {inspectorTab === 'scope' ? (
  <div className="mcp-inspector-body">
    {/* 两排 chip 必须各自有标题：没有标题时读者只看到一堆名字，
        分不清哪排是工具、哪排是权限串，也不知道「空」代表什么（§11 第 10 条）。 */}
    <div className="mcp-scope-group">
      <div className="mcp-scope-head">
        <span className="mcp-scope-title">
          工具白名单（{(activeKey.allowedTools.length ? activeKey.allowedTools : tools.map((tool) => tool.name)).length}）
        </span>
        <span className="mcp-scope-hint">
          {activeKey.allowedTools.length ? '该 key 只能调用这些工具' : '未单独限制——沿用全部 action 型工具'}
        </span>
        <CopyButton
          type="link"
          size="small"
          label="复制全部工具白名单"
          subject="工具白名单"
          text="复制白名单"
          value={(activeKey.allowedTools.length ? activeKey.allowedTools : tools.map((tool) => tool.name)).join('\n')}
        />
      </div>
      <div className="mcp-scope-list">
        {(activeKey.allowedTools.length ? activeKey.allowedTools : tools.map((tool) => tool.name)).map((name) => {
          const { tool: toolName, action } = splitAllowedToolEntry(name);
          const tool = tools.find((item) => item.name === toolName);
          const writeCount = tool ? tool.actionPolicy.filter((p) => p.write).length : 0;
          return (
            <SemanticTag
              tone="neutral"
              className="mcp-cell-mono"
              key={name}
              title={tool
                ? (action
                  ? `${name}：action 级条目——仅放行 ${action}（其余动作按 -32003 拒绝），${tool.actionPolicy.length} 个动作里的 1 个`
                  : `${name}：${tool.actionPolicy.length} 个动作${writeCount ? `，其中 ${writeCount} 个是写动作` : '，全部只读'}`)
                : `${name}：当前工具面里没有它的定义`}
            >
              {toolName}
              {action
                ? <span className="mcp-muted">{` · 仅${action}`}</span>
                : <span className="mcp-muted">{` · ${tool ? tool.actionPolicy.length : '—'}`}</span>}
              {!action && writeCount ? <span className="mcp-muted">{` · 写${writeCount}`}</span> : null}
            </SemanticTag>
          );
        })}
      </div>
    </div>
    <div className="mcp-scope-group">
      <div className="mcp-scope-head">
        <span className="mcp-scope-title">权限串（{(activeKey.permissions ?? []).length}）</span>
        {activeKey.permissions.length ? (
          <CopyButton
            type="link"
            size="small"
            label="复制全部权限串"
            subject="权限串"
            text="复制权限串"
            value={activeKey.permissions.join('\n')}
          />
        ) : null}
        <span className="mcp-scope-hint">宿主角色里必须同时授出这些串，否则对应动作在执行期被拒</span>
      </div>
      <div className="mcp-scope-list">
        {(activeKey.permissions ?? []).map((permission) => (
          <SemanticTag tone="neutral" className="mcp-cell-mono" key={permission} title={permission}>
            {permission}
          </SemanticTag>
        ))}
        {activeKey.permissions.length === 0 ? <span className="mcp-muted">无权限串（任何动作都会被拒）</span> : null}
      </div>
    </div>
    <p className="mcp-note mcp-note-tight">
      写动作即使全部勾上，也只在非生产生效——<b>{PRODUCTION_WRITE_LABEL}</b>。
    </p>
  </div>
) : null}

          {inspectorTab === 'calls' ? (
            <div className="mcp-inspector-body">
              <div className="mcp-scope-group">
                <div className="mcp-scope-head">
                  <span className="mcp-scope-title">按工具（累计）</span>
                  <span className="mcp-scope-hint">
                    与「概览」页签里的「累计调用」同源；这里是该 key 名下的累计次数，不是本次窗口
                  </span>
                </div>
                <div className="mcp-scope-list">
                  {Object.entries(activeKey.toolCounts ?? {}).map(([toolName, count]) => (
                    <button
                      type="button"
                      className="mcp-link-button"
                      key={toolName}
                      title={`${toolName}：累计 ${count} 次（点击去 05 看这把 key 上该工具的调用）`}
                      onClick={() => jumpToAudit(toolName)}
                    >
                      {toolName} · <b>{count}</b> 次
                    </button>
                  ))}
                  {Object.keys(activeKey.toolCounts ?? {}).length === 0
                    ? <span className="mcp-muted">还没有按工具的累计记录</span>
                    : null}
                </div>
              </div>
              <div className="mcp-scope-group">
                <div className="mcp-scope-head">
                  <span className="mcp-scope-title">最近调用</span>
                  <span className="mcp-scope-hint">
                    {callsLoading ? '读取中…' : `本次已加载 ${calls.length} 条`}
                  </span>
                </div>
                <ConsoleTable<McpCallRow>
                  tableId="mcp|key-recent-calls"
                  density="compact"
                  rowKey={(call, idx) => `${call.at}-${call.requestId ?? idx ?? 0}`}
                  data={calls}
                  loading={callsLoading}
                  search="hotkey"
                  fitToContainer
                  pagination={{ pageSize: 10, visibility: 'overflow' }}
                  emptyDescription="暂无调用留档"
                  findTextOf={(call) => [call.tool ?? '', call.method ?? '', call.ok ? '成功' : '失败', formatEpoch(call.at)].join(' ')}
                  columns={[
                    {
                      key: 'ok',
                      title: '状态',
                      width: 64,
                      sortKind: 'status',
                      sortValue: (call) => (call.ok ? 1 : 0),
                      render: (_, call) => (
                        <SemanticTag tone={call.ok ? 'success' : 'warning'}>{call.ok ? '成功' : '失败'}</SemanticTag>
                      ),
                    },
                    {
                      key: 'tool',
                      title: '工具 · 方法',
                      width: 'auto',
                      ellipsis: true,
                      sortKind: 'text',
                      sortValue: (call) => (call.tool && call.method && call.tool !== call.method
                        ? `${call.tool} · ${call.method}`
                        : (call.tool || call.method || '—')),
                      render: (_, call) => {
                        const toolLabel = call.tool && call.method && call.tool !== call.method
                          ? `${call.tool} · ${call.method}`
                          : (call.tool || call.method || '—');
                        return <span className="mcp-cell-mono" title={toolLabel}>{toolLabel}</span>;
                      },
                    },
                    {
                      key: 'at',
                      title: '时间',
                      width: 136,
                      sortKind: 'time',
                      sortValue: (call) => call.at ?? 0,
                      render: (_, call) => <span className="mcp-muted mcp-cell-mono">{formatEpoch(call.at)}</span>,
                    },
                  ]}
                />
              </div>
            </div>
          ) : null}

          {inspectorTab === 'log' ? (
            <div className="mcp-inspector-body">
              <div className="mcp-scope-head">
                <span className="mcp-scope-title">
                  管理动作（最近 {Math.min(8, (activeKey.auditLog ?? []).length)} 条，倒序）
                </span>
                <span className="mcp-scope-hint">
                  签发 / 轮换 / 撤销 / 改配额这类<b>管理</b>动作；调用的证据在「调用」页签与 05 调用审计
                </span>
              </div>
              <ConsoleTable<Record<string, unknown> & { _rowKey: string }>
                tableId="mcp|key-audit-log"
                density="compact"
                rowKey="_rowKey"
                data={(activeKey.auditLog ?? []).slice(-8).reverse().map((entry, idx) => ({
                  ...entry,
                  _rowKey: `${String(entry.at ?? '')}-${idx}`,
                }))}
                search="hotkey"
                fitToContainer
                emptyDescription="暂无管理动作记录"
                findTextOf={(entry) => [
                  AUDIT_ACTION_LABEL[String(entry.action)] ?? String(entry.action ?? ''),
                  String(entry.actor ?? ''),
                  String(entry.credentialScope ?? ''),
                ].join(' ')}
                columns={[
                  {
                    key: 'action',
                    title: '动作',
                    width: 68,
                    sortKind: 'text',
                    sortValue: (entry) => AUDIT_ACTION_LABEL[String(entry.action)] ?? String(entry.action ?? '—'),
                    render: (_, entry) => (
                      <SemanticTag tone="neutral">
                        {AUDIT_ACTION_LABEL[String(entry.action)] ?? String(entry.action ?? '—')}
                      </SemanticTag>
                    ),
                  },
                  {
                    key: 'actor',
                    title: '操作人',
                    width: 96,
                    ellipsis: true,
                    sortKind: 'text',
                    sortValue: (entry) => String(entry.actor ?? '—'),
                    render: (_, entry) => <span>{String(entry.actor ?? '—')}</span>,
                  },
                  {
                    key: 'scope',
                    title: '口径 / 收窄',
                    width: 'auto',
                    ellipsis: false,
                    render: (_, entry) => {
                      const scopeTag = typeof entry.credentialScope === 'string' && entry.credentialScope
                        ? credentialScopeFlag(entry.credentialScope)
                        : null;
                      const narrowing = scopeNarrowingSummary(entry.fieldAllowlist, entry.namespaces, undefined, entry.environments);
                      if (!scopeTag && !narrowing.length) {
                        return <span className="mcp-muted">—</span>;
                      }
                      return (
                        <span>
                          {scopeTag}
                          {narrowing.length ? (
                            <span className="mcp-muted" title={narrowing.join('\n')}>
                              {[
                                scopeNarrowingSummary(entry.fieldAllowlist, undefined).length ? '字段' : null,
                                scopeNarrowingSummary(undefined, entry.namespaces).length ? 'ns' : null,
                                scopeNarrowingSummary(undefined, undefined, undefined, entry.environments).length ? '环境' : null,
                              ].filter(Boolean).join('+') + ' 收窄'}
                            </span>
                          ) : null}
                        </span>
                      );
                    },
                  },
                  {
                    key: 'at',
                    title: '时间',
                    width: 136,
                    sortKind: 'time',
                    sortValue: (entry) => Number(entry.at) || 0,
                    render: (_, entry) => <span className="mcp-muted mcp-cell-mono">{formatEpoch(Number(entry.at) || null)}</span>,
                  },
                ]}
              />
            </div>
          ) : null}
        </>
      ) : (
        <EmptyState
          compact
          description="选择一把密钥看它的范围与用量"
          hint="签发后面板会把它设成当前选中项。"
        />
      )}
    </aside>
  );

  /**
   * 首次使用（台账为空且不是加载中/失败）：**不要先铺一排 0**。
   *
   * <p>实测（1440×606 宿主内高）：KPI 五个 0 + 「近 7 天用量」占掉首屏，真正的
   * 「签发第一把 key」被顶到折叠线以下——新用户第一眼看到的是「全是零」，而不是
   * 「我该点哪」。零不是信息；空台账时唯一有用的是入口，所以把动作提到最前，
   * KPI 与用量让位（有 key 之后它们才承载判断）。
   */
  const firstRun = !keysLoading && !keysFailed && keys.length === 0;

  const renderKeys = () => (
    <div className="mcp-stage-body">
      {/* 能力矩阵：把「你为什么看不到某个按钮」变成可读事实。
          权限不足时按钮只是消失，用户只会以为「我没有权限」——根因可能是宿主库里
          根本没有那一行权限点（2026-11-18 一位超管就因此找不到「签发密钥」）。 */}
      {overview?.permissionMatrix?.length ? (
        <section className="mcp-card" aria-label="能力与权限">
          <div className="mcp-card-head">
            <span className="mcp-card-title">能力与权限</span>
            <span className="mcp-card-note">
              {overview.permissionMatrix.filter((row) => row.granted).length}/{overview.permissionMatrix.length} 已授
            </span>
          </div>
          <div className="mcp-perm-grid">
            {overview.permissionMatrix.map((row) => (
              <div className={`mcp-perm${row.granted ? ' is-granted' : ''}`} key={row.key}>
                <span className="mcp-perm-label">{row.label}</span>
                <code className="mcp-perm-code" title={row.permission}>{row.permission}</code>
                <CopyButton
                  size="small"
                  value={row.permission}
                  label={`复制权限串 ${row.permission}`}
                  subject="权限串"
                />
                <SemanticTag tone={row.granted ? 'success' : 'neutral'}>
                  {row.granted ? '已授' : '未授'}
                </SemanticTag>
              </div>
            ))}
          </div>
          {overview.permissionMatrix.some((row) => !row.granted) ? (
            <p className="mcp-note mcp-note-tight">
              未授的能力按钮不显示。授权在宿主的角色模型里做（本仓口径：权限串进角色）；
              若宿主权限表里根本没有这一行，怎么授都不会生效——先把权限点建出来。
            </p>
          ) : null}
        </section>
      ) : null}
      {firstRun ? null : (
        <>
          <ReadoutBand
            ariaLabel="密钥台账读数"
            items={overviewCollapsed ? undefined : [
              { key: 'total', value: kpi.total, label: '密钥总数' },
              { key: 'active', value: kpi.active, label: '启用' },
              { key: 'today', value: kpi.today, label: '今日请求' },
              { key: 'month', value: kpi.month, label: '本月请求' },
              {
                key: 'nearLimit',
                value: kpi.nearLimit,
                label: '即将耗尽',
                tone: kpi.nearLimit > 0 ? 'warn' : 'default',
                tooltip: `已用 ≥80% 日配额或月配额的 key 数量——点击${nearLimitOnly ? '取消' : ''}只看这几把`,
                onClick: kpi.nearLimit > 0 ? () => setNearLimitOnly((current) => !current) : undefined,
                pressed: nearLimitOnly,
              },
            ]}
            scope={(
              <div className="mcp-actions-row">
                <span className="mcp-muted">
                  当前身份 {caller?.username ?? '—'} · {caller?.role ?? '—'}
                  {caller?.canManageAll ? '（可见全部）' : '（仅本人）'}
                </span>
                <Button size="small" onClick={toggleOverview} aria-expanded={!overviewCollapsed}>
                  {overviewCollapsed ? '展开读数 ›' : '收起读数 ‹'}
                </Button>
                <Button size="small" icon={<ReloadOutlined />} onClick={() => { void loadKeys(); void loadCalls(selectedKeyId ?? undefined); }}>刷新</Button>
                {canIssue ? (
                  formOpen
                    ? <Button size="small" onClick={() => setFormOpen(false)}>收起表单</Button>
                    : <Button size="small" type="primary" icon={<SafetyCertificateOutlined />} onClick={openIssueForm}>签发密钥</Button>
                ) : null}
              </div>
            )}
          />

          {overviewCollapsed ? null : usageBars}
        </>
      )}
      {keyForm}

      {/* 筛选播报放在卡片**外面**：`.mcp-card` 是 `flex + gap:10px` 的列容器，
          把 .mcp-sr-only 当子元素塞进去实测会多吃一个 gap（1440×606 下正好多 10px，
          页面级滚动守卫直接红）。和 05 一样挂在 stage body 更稳。 */}
      <span className="mcp-sr-only" aria-live="polite" aria-atomic="true">
        {`密钥台账：筛选后 ${filteredKeys.length} 把，共 ${keys.length} 把`}
      </span>

      {/*
        2026-11-19 刀1：检查器宽度经 CSS 变量下发（--mcp-inspector-w），纪律同页面顶部的
        --mcp-rail-cols 注释：不能直接内联 gridTemplateColumns——内联声明会压过 ≤1024
        媒体查询的单列降级，窄档会被拖出的宽度顶爆；变量只提供取值，降级照常覆盖声明。
      */}
      <div
        className="mcp-split mcp-split-ledger"
        style={{ '--mcp-inspector-w': `${inspectorWidth}px` } as React.CSSProperties}
      >
        {ledger}
        {/*
          拖宽手柄：台账/检查器之间的 grid 独立一列（6px，见 .mcp-split-ledger 模板中间列），
          不是检查器内 absolute——sticky/滚动语境会裁掉越界子元素。role=separator +
          双击复位 320px，键盘路径见 onInspectorHandleKeyDown，全套与 rail 手柄同语言。
        */}
                <SplitterHandle
          className="mcp-inspector-handle"
          label="拖拽调整检查器宽度，双击恢复默认"
          title="拖拽调整宽度；双击恢复 320px"
          value={inspectorWidth}
          min={INSPECTOR_MIN_WIDTH}
          max={INSPECTOR_MAX_WIDTH}
          onMouseDown={startInspectorResize}
          onDoubleClick={() => setInspectorWidth(INSPECTOR_DEFAULT_WIDTH)}
          onKeyDown={onInspectorHandleKeyDown}
        />
        {inspector}
      </div>
    </div>
  );

  // ─────────────────────────── 渲染：05 调用审计 ────────────────────────────

  /** 排障包（展开行）：原 grid 内层内容整体搬过来，只把外层容器交给引擎。 */
  const renderCallDetail = (call: McpCallRow, index: number) => {
    const argLinks = argLinksFor(call.tool, call.argsDigest ?? '');
    const openArgLink = argLinks?.target === 'resources'
      ? openResourcesFromAudit
      : argLinks?.target === 'config'
        ? (dataId: string) => openConfigCenterFromAudit(dataId, argLinks?.configNs, argLinks?.configGroup)
        : openConnectionsFromAudit;
    const argLinkLabel = argLinks?.target === 'resources'
      ? '在资源中心检索'
      : argLinks?.target === 'config'
        ? '在配置中心检索'
        : '在连接中心检索';
    return (
      <div className="mcp-audit-detail" id={`mcp-call-detail-${callKeyOf(call, index)}`}>
        <KeyValueList
          columns={2}
          density="compact"
          ariaLabel="调用留档详情"
          items={[
            { key: 'requestId', label: 'requestId', value: call.requestId || '—', mono: true, copyText: call.requestId || null, copyLabel: '复制 requestId' },
            { key: 'source', label: '来源', value: callSource(call) },
            { key: 'transport', label: 'transport', value: call.transport || '—', mono: true },
            { key: 'origin', label: 'origin', value: call.origin || '—', mono: true },
            { key: 'http', label: 'HTTP', value: call.http || '—', mono: true },
            { key: 'host', label: '主机', value: call.remoteIp || call.ip || '—', mono: true },
            { key: 'ua', label: 'UA', value: call.ua || '—', mono: true, span: 'full' },
          ]}
        />
        {call.argsDigest ? (
          <>
            <div className="mcp-actions-row">
              <span className="mcp-field-label">调用参数（服务端已打码，敏感值为 ***）</span>
              <CopyButton
                type="default"
                size="small"
                label="复制调用参数"
                subject="调用参数"
                text="复制参数"
                value={call.argsDigest || ''}
              />
              {call.method === 'tools/call' && call.tool ? (
                <Button
                  size="small"
                  title="带留档参数去 02 工具目录：打码值（***）需在那边补真值，再复制重放命令"
                  onClick={(event) => { event.stopPropagation(); replayCallFromAudit(call); }}
                >
                  带参重试
                </Button>
              ) : null}
            </div>
            <CodeBlock>{renderArgsDigest(call.argsDigest, argLinks?.values ?? [], openArgLink, argLinkLabel)}</CodeBlock>
          </>
        ) : null}
        <div className="mcp-actions-row">
          <CopyButton
            type="default"
            size="small"
            label="复制排障包"
            subject="排障包"
            text="复制排障包"
            value={[
              `requestId: ${call.requestId || '—'}`,
              `time: ${formatEpoch(call.at)}`,
              `key: ${call.keyName || '—'} (${call.keyId || '—'})`,
              `method: ${call.method || '—'}`,
              `tool: ${call.tool || '—'}`,
              `ok: ${call.ok}`,
              `ms: ${call.ms}`,
              `transport: ${call.transport || '—'}`,
              `ip: ${call.ip || '—'}`,
              `remoteIp: ${call.remoteIp || '—'}`,
              `ua: ${call.ua || '—'}`,
            ].join('\n')}
          />
          <CopyButton
            type="default"
            size="small"
            label="复制整条 JSON"
            text="复制整条 JSON"
            onCopy={() => void copyWithToast(JSON.stringify(call, null, 2), '整条 JSON')}
          />
          <Button
            size="small"
            disabled={!call.keyId}
            title={call.keyId ? undefined : '这条留档没有 keyId（早期记录或未认证调用），无法定位'}
            onClick={() => locateKeyFromLedger(call.keyId || '', call.keyName)}
          >
            定位密钥
          </Button>
        </div>
      </div>
    );
  };

  /**
   * 在展开按钮之间用 ↑/↓ 跳行。
   *
   * <p>50 行表格里，键盘用户要展开第 40 行只能 Tab 40 次——展开按钮本身可达（有 aria-expanded），
   * 但「可达」不等于「可用」。↑/↓ 是表格类控件的既有习惯（与 §grid 惯例同源），
   * Home/End 直达首末行。行本身仍不可聚焦：role="table" 的行不该是 Tab 停靠点。
   */
  const onAuditExpanderKeyDown = (event: React.KeyboardEvent<HTMLButtonElement>) => {
    const keys = ['ArrowDown', 'ArrowUp', 'Home', 'End'];
    if (!keys.includes(event.key)) {
      return;
    }
    const table = event.currentTarget.closest('[data-console-table="mcp|audit"]');
    const expanders = table ? Array.from(table.querySelectorAll<HTMLButtonElement>('.mcp-audit-expander')) : [];
    const current = expanders.indexOf(event.currentTarget);
    if (current < 0) {
      return;
    }
    const next = event.key === 'ArrowDown' ? Math.min(current + 1, expanders.length - 1)
      : event.key === 'ArrowUp' ? Math.max(current - 1, 0)
        : event.key === 'Home' ? 0
          : expanders.length - 1;
    if (next === current) {
      return;
    }
    event.preventDefault();
    expanders[next]?.focus();
  };

  const renderAudit = () => {
    const failed = filteredCalls.filter((call) => !call.ok).length;
    const successRate = filteredCalls.length ? Math.round(((filteredCalls.length - failed) / filteredCalls.length) * 100) : null;
    const ips = new Set(filteredCalls.map((call) => call.ip || call.remoteIp).filter(Boolean)).size;
    const last = filteredCalls.reduce((max, call) => Math.max(max, call.at ?? 0), 0);
    // R55（2026-11-19 用户实报「下拉和列表的名字看不全」）：选中 key 在收窄的 Select 里
    // 会被截断，Tooltip 需要完整 `name（prefix）`；未选中（全部 key）给空串——antd 对空
    // title 不弹 tooltip，不给空串会把「全部 key」也裹出个无意义的悬浮框。
    const selectedKeyRow = selectedKeyId ? keys.find((key) => key.id === selectedKeyId) : undefined;
    const selectedKeyFullLabel = selectedKeyRow ? `${selectedKeyRow.name}（${selectedKeyRow.prefix}）` : '';
    const sourceMeta = describeCallsSource(callsSource);
    const hasAnalytics = callsByKey.length > 0 || callsByTool.length > 0 || callsByHour.length > 0;
    return (
      <div className="mcp-stage-body">
        <div className="mcp-subtab-bar">
          <Segmented<'unified' | 'mcp'>
            size="small"
            aria-label="切换安全审计视图"
            value={auditViewMode}
            onChange={(next) => setAuditViewMode(next)}
            options={[
              { value: 'unified', label: '统一安全审计（页面 + MCP）' },
              { value: 'mcp', label: 'MCP 协议明细' },
            ]}
          />
        </div>
        {auditViewMode === 'unified' ? (
          <UnifiedSecurityAuditPanel active={activeTab === 'audit' && auditViewMode === 'unified'} />
        ) : (
          <>
        <McpAuditTab
          trend={usageTrend}
          loading={usageTrendLoading}
          selectedKeyName={selectedKeyRow?.name ?? null}
          onRefresh={() => void loadUsageTrend(selectedKeyId)}
        />
        {/* 筛选一改，视觉上 KPI 数字会跳，但读屏用户听不到——用礼貌级播报补上。
            播报里带上「扫描了多少条」：只说「命中 0 条」会被听成「没有调用过」。 */}
        <span className="mcp-sr-only" aria-live="polite" aria-atomic="true">
          {callsLoading
            ? '正在读取调用留档'
            // 2026-11-19：失败态原来掉进「筛选结果 0 条」——那是把「没读到」画成「没有」。
            : !callsLoaded
              ? '调用留档未加载，读不到条数'
              : `筛选结果 ${filteredCalls.length} 条，扫描 ${callsScanned} 条`}
        </span>
        <ReadoutBand
          compact
          ariaLabel="调用审计读数"
          items={[
            {
              key: 'count',
              value: callsLoaded ? filteredCalls.length : '—',
              label: callFilterActive
                ? (callsTruncated && calls.length > 0 ? `命中 · 已加载 ${calls.length} 条内` : `命中 · 共 ${calls.length} 条`)
                : (callsTruncated && calls.length > 0 ? `最近 ${calls.length} 条 · 可能还有更多` : `调用 · 保留 ${callsRetentionDays} 天`),
            },
            { key: 'failed', value: callsLoaded ? failed : '—', label: '失败', tone: failed > 0 ? 'warn' : 'default' },
            { key: 'rate', value: successRate === null ? '—' : `${successRate}%`, label: '成功率' },
            { key: 'ips', value: callsLoaded ? ips : '—', label: '来源 IP' },
            { key: 'last', value: last ? formatEpoch(last) : '—', label: '最近调用', textual: true },
          ]}
          scope={(
            <div className="mcp-audit-kpi-actions">
              {!callsLoading && !callsFailed && callsTruncated && calls.length > 0 ? (
                <Tooltip
                  title={`仅显示最近 ${calls.length} 条（本次取回上限 ${callsLimit ?? CALLS_PAGE_SIZE}）：更早的留档可能没取回来`}
                >
                  <Button
                    size="small"
                    loading={callsLoadingMore}
                    onClick={() => void loadMoreCalls()}
                  >
                    加载更早的 {CALLS_PAGE_SIZE} 条
                  </Button>
                </Tooltip>
              ) : null}
              <Button
                size="small"
                icon={<BarChartOutlined />}
                disabled={!hasAnalytics}
                onClick={() => setAuditAnalyticsOpen(true)}
              >
                聚合分析（按 Key / 工具 / 小时）
              </Button>
              <Tooltip title={`数据口径：${sourceMeta.label}——${sourceMeta.hint}`}>
                <span className="infra-heading-info" tabIndex={0} role="note" aria-label="MCP 调用留档口径说明">
                  <InfoCircleOutlined /> {sourceMeta.label}
                </span>
              </Tooltip>
            </div>
          )}
        />
        {/* 刀2（2026-11-19 用户实报「布局调整」）：这一行 10+ 控件平铺 flex-wrap，
            窄档折三四行时筛选项与操作项交错（「时间窗 | 刷新」混在一行），语义分组被打散。
            分两簇各自内聚换行：簇A「筛选」（收窄看什么）与簇B「操作」（对这一屏做什么），
            簇间竖分隔线 + 加大 gap（见 mcp-filter-cluster）；role="group" 让读屏按组感知。 */}
        <div className="mcp-filter-row mcp-filter-row-wide">
          <div className="mcp-filter-cluster" role="group" aria-label="筛选">
            {/* 草稿徽标（2026-11-19）：确实恢复了非默认草稿才出现；✕ 丢弃恢复的现场、
                回到默认（清稿动作归页面——徽标纯展示，不持有状态）。keyId 变了要重拉，
                与 key 下拉 onChange 同一条链路。 */}
            <DraftBadge
              restored={callFiltersDraft.restored}
              onClear={() => {
                callFiltersDraft.clearRestored();
                setCallKeyword('');
                setCallWindow('all');
                setCallStatus('all');
                setCallMinMs(0);
                // 排序并入草稿后，「丢弃恢复的现场」也包含回到默认序（数据面返回序）
                setCallSort(null);
                setCallPage(1);
                if (selectedKeyId) {
                  setSelectedKeyId(null);
                  void loadCalls(undefined);
                }
              }}
            />
            <SearchInput
              value={callKeyword}
              onChange={(next) => { setCallKeyword(next); setCallPage(1); }}
              ariaLabel="按工具、方法、IP 或 requestId 过滤调用留档"
              placeholder="工具/方法/IP/请求ID"
              width={180}
              marginBottom={0}
              wrapperStyle={{ display: 'contents' }}
            />
            {/* R55（2026-11-19 用户实报）：key 多时这个下拉翻页找 key 很费——加 showSearch
                可检索；optionFilterProp="label" 让检索同时命中 name 与 prefix（label 本就
                是两者拼接，antd 默认过滤忽略大小写）。选中态在收窄宽度里被截断，外层
                Tooltip 给完整名；未选中时 title 为空串不弹（见 renderAudit 顶部的派生）。 */}
            <Tooltip title={selectedKeyFullLabel}>
              <Select
                size="small"
                aria-label="按密钥筛选调用留档"
                showSearch
                optionFilterProp="label"
                value={selectedKeyId ?? ''}
                onChange={(value) => { setSelectedKeyId(value || null); void loadCalls(value || undefined); }}
                options={[
                  { value: '', label: '全部 key' },
                  // 2026-11-20 用户实报「下拉信息看不全」收尾：下拉默认与触发器同宽，长 key 名
                  // 在 option 里被 antd textEllipsis 截断且悬停无全文——option 挂 title 给全文，
                  // 弹层宽度放开（popupMatchSelectWidth=false，选中态的全文已由外层 Tooltip 承担）。
                  ...keys.map((key) => {
                    const label = `${key.name}（${key.prefix}）`;
                    return { value: key.id, label, title: label };
                  }),
                ]}
                popupMatchSelectWidth={false}
              />
            </Tooltip>
            <Select<'all' | '1h' | '24h' | '7d'>
              size="small"
              aria-label="按时间窗筛选调用留档"
              value={callWindow}
              onChange={(value) => { setCallWindow(value); setCallPage(1); }}
              options={[
                { value: 'all', label: '全部时间' },
                { value: '1h', label: '近 1 小时' },
                { value: '24h', label: '近 24 小时' },
                { value: '7d', label: '近 7 天' },
              ]}
            />
            <Select<'all' | 'ok' | 'fail'>
              size="small"
              aria-label="按结果状态筛选调用留档"
              value={callStatus}
              onChange={(value) => { setCallStatus(value); setCallPage(1); }}
              options={[
                { value: 'all', label: '全部状态' },
                { value: 'ok', label: '成功' },
                { value: 'fail', label: '失败' },
              ]}
            />
            <Select<number>
              size="small"
              aria-label="按耗时筛选调用留档"
              value={callMinMs}
              onChange={(value) => { setCallMinMs(value); setCallPage(1); }}
              options={[
                { value: 0, label: '全部耗时' },
                { value: 200, label: '≥200ms' },
                { value: 500, label: '≥500ms' },
                { value: 1000, label: '≥1000ms' },
              ]}
            />
            {callFilterActive ? (
              <ResetFiltersButton
                variant="quiet"
                onClick={() => {
                  setCallKeyword(''); setCallWindow('all'); setCallStatus('all'); setCallMinMs(0); setCallPage(1);
                  setCallSort(null);
                  // 按 key 收窄也是筛选：此前只复位四格下拉，key 过滤残留且按钮因
                  // selectedKeyId 计入 active 而持续可见，用户以为清空了其实还在看一把 key。
                  if (selectedKeyId) { setSelectedKeyId(null); void loadCalls(undefined); }
                }}
              />
            ) : null}
          </div>
          <div className="mcp-filter-cluster" role="group" aria-label="操作">
            <span className="mcp-live-toggle">
              实时
              {/* 「实时」是旁边的文字，不是这个开关的名字——实测无障碍树里它是「开关，空白」。
                  关掉的作用与打开不一样（停止自动刷新），名字里要说清频率。 */}
              <Switch
                size="small"
                aria-label="每 10 秒自动刷新调用留档"
                checked={liveEnabled}
                onChange={setLiveEnabled}
              />
              <span className="mcp-muted">10s</span>
            </span>
            {/* 导出走后端渲染：面板只加载窗口内留档，前端拼 CSV 只能导出「已加载的部分」，
                而导出的典型用途恰恰是「把一段时间的账交给别人」。 */}
            {/* 两种导出：明细（一行一条调用）与汇总（按 key + 按工具）。
                汇总绝不塞进明细文件开头——CSV 没有注释行，前言会被当成数据让列全部错位。 */}
            <Dropdown
              trigger={['click']}
              menu={{
                items: [
                  { key: 'detail', label: '导出明细 CSV' },
                  { key: 'summary', label: '导出汇总 CSV（按 key / 工具 / 小时）' },
                ],
                onClick: ({ key }) => void exportCalls(key === 'summary' ? 'summary' : 'detail'),
              }}
            >
              <Button size="small" icon={<DownloadOutlined />} loading={exportingCalls}>
                导出 CSV
              </Button>
            </Dropdown>
            <CopyButton
              type="default"
              size="small"
              label="复制调用摘要"
              text="复制摘要"
              onCopy={() => void copyAuditDigest()}
            />
            <Button size="small" icon={<ReloadOutlined />} onClick={() => void loadCalls(selectedKeyId ?? undefined)}>刷新</Button>
          </div>
        </div>

        {!callsLoading && callsDenied ? (
          <EmptyState
            description="无调用留档查看权限"
            hint="需要 infra:mcp:overview。授权在宿主的角色模型里做；若宿主权限表里没有这一行，先建权限点再授。"
          />
        ) : !callsLoading && callsDisabled ? (
          <EmptyState
            description="调用留档不可用"
            hint="接口 404：需在宿主置 infrastructure.mcp.enabled=true。"
          />
        ) : (
          <ConsoleTable<McpCallRow>
            tableId="mcp|audit"
            density="compact"
            scroll={{ x: 980 }}
            rowKey={(call, index) => callKeyOf(call, index)}
            storageKey="infra.mcp.auditColWidths.v2"
            data={sortedCalls}
            loading={callsLoading}
            loadError={!callsLoading && callsFailed && !callsDenied && !callsDisabled
              ? { title: '调用留档未加载', description: callsFailed, onRetry: () => void loadCalls(selectedKeyId ?? undefined) }
              : null}
            search="hotkey"
            findTextOf={(call) => [
              formatEpoch(call.at), call.keyName, call.keyId, call.method, call.tool,
              call.ok ? '成功' : '失败', callSource(call), call.ip, call.remoteIp,
              call.ua, call.http, call.requestId,
            ].map((value) => String(value ?? '')).join(' ')}
            sort={{
              value: callSort ? { key: callSort.by, direction: callSort.dir } : null,
              onChange: (next: ConsoleSortState | null) => {
                if (next && (AUDIT_SORT_KEYS as readonly string[]).includes(next.key)) {
                  setCallSort({ by: next.key as AuditSortBy, dir: next.direction });
                } else {
                  setCallSort(null);
                }
                setCallPage(1);
              },
            }}
            expandable={{
              expandedRowKeys: expandedCall ? [expandedCall] : [],
              expandedRowRender: (call: McpCallRow, index: number) => renderCallDetail(call, index),
              expandIcon: () => null,
              expandRowByClick: false,
            }}
            rowClassName={(call, index) => (expandedCall === callKeyOf(call, index) ? 'is-expanded' : '')}
            pagination={{
              page: callPage,
              pageSize: callPageSize,
              pageSizeOptions: [20, 50, 100],
              showSizeChanger: true,
              visibility: 'overflow',
              className: 'mcp-actions-row mcp-pager',
              summary: (() => {
                const totalPages = Math.max(1, Math.ceil(sortedCalls.length / callPageSize));
                return `共 ${sortedCalls.length} 条 · 第 ${Math.min(callPage, totalPages)}/${totalPages} 页 · 每页 ${callPageSize} 条`;
              })(),
              onChange: (page, nextPageSize) => {
                if (nextPageSize !== callPageSize) {
                  setCallPageSize(nextPageSize);
                  setCallPage(1);
                } else {
                  setCallPage(page);
                }
                scrollAuditTableToTop();
              },
            }}
            emptyText={callsScanned > 0 ? (
              <EmptyState
                description="当前筛选没有命中"
                hint={(
                  <>
                    扫描了 {callsScanned} 条留档，没有符合条件的一条
                    {callsTruncated
                      ? '（只扫到已加载的这一页，更早的还没取回来——可先「加载更早」再筛）'
                      : ''}。
                  </>
                )}
              >
                <ResetFiltersButton
                  size="small"
                  onClick={() => {
                    setCallKeyword(''); setCallWindow('all'); setCallStatus('all'); setCallMinMs(0); setCallPage(1);
                    setCallSort(null);
                    if (selectedKeyId) { setSelectedKeyId(null); void loadCalls(undefined); }
                  }}
                />
              </EmptyState>
            ) : (
              <EmptyState
                description="还没有调用留档"
                hint="任何客户端都还没调过这个端点。留档按调用一条一条记，「空」不等于「端点坏了」——先去 01 跑一次体检，或按 03 配一个客户端发一次请求。"
              />
            )}
            columns={[
              {
                key: 'at',
                widthKey: 'mcp|audit|at',
                title: '时间',
                width: 120,
                sortKind: 'time',
                render: (_: unknown, call: McpCallRow, index: number) => {
                  const rowKey = callKeyOf(call, index);
                  const expanded = expandedCall === rowKey;
                  return (
                    <span className="mcp-cell-mono" title={formatEpoch(call.at)}>
                      <button
                        type="button"
                        className={`mcp-audit-expander${expanded ? ' is-open' : ''}`}
                        aria-expanded={expanded}
                        aria-controls={`mcp-call-detail-${rowKey}`}
                        title={expanded ? '收起排障包（↑/↓ 换行）' : '展开排障包（↑/↓ 换行）'}
                        onClick={(event) => { event.stopPropagation(); setExpandedCall(expanded ? null : rowKey); }}
                        onKeyDown={onAuditExpanderKeyDown}
                      >
                        {formatEpoch(call.at)}
                      </button>
                    </span>
                  );
                },
              },
              {
                key: 'key',
                widthKey: 'mcp|audit|key',
                title: 'KEY',
                width: 110,
                ellipsis: true,
                sortKind: 'text',
                render: (_: unknown, call: McpCallRow) => (
                  <span>
                    {call.keyName ? <span title={call.keyName}>{call.keyName}</span> : '—'}
                    {credentialScopeFlag(call.credentialScope)}
                    {call.keyId ? (
                      <button
                        type="button"
                        className="mcp-link-button"
                        title={`${call.keyId}（点击去 04 密钥选中这把 key）`}
                        onClick={(event) => { event.stopPropagation(); locateKeyFromLedger(call.keyId || '', call.keyName); }}
                      >
                        {call.keyId}
                      </button>
                    ) : null}
                  </span>
                ),
              },
              {
                key: 'tool',
                widthKey: 'mcp|audit|tool',
                title: '方法·工具',
                width: 140,
                ellipsis: true,
                sortKind: 'text',
                render: (_: unknown, call: McpCallRow) => (
                  <span title={[call.method, call.tool].filter(Boolean).join(' ')}>
                    {call.method || '—'}
                    {call.tool && call.tool !== call.method ? (
                      <button
                        type="button"
                        className="mcp-link-button"
                        title={`${call.tool}（点击去 02 工具目录看这个工具）`}
                        onClick={(event) => {
                          event.stopPropagation();
                          pendingStageFocus.current = true;
                          setSelectedTool(call.tool || '');
                          setSelectedAction(null);
                          setActiveTab('tools');
                          setToolCatalogTab('tools');
                        }}
                      >
                        {call.tool}
                      </button>
                    ) : null}
                  </span>
                ),
              },
              {
                key: 'ok',
                widthKey: 'mcp|audit|ok',
                title: '状态',
                width: 64,
                sortKind: 'status',
                render: (_: unknown, call: McpCallRow) => (
                  <SemanticTag tone={call.ok ? 'success' : 'warning'}>{call.ok ? '成功' : '失败'}</SemanticTag>
                ),
              },
              {
                key: 'source',
                widthKey: 'mcp|audit|source',
                title: '来源',
                width: 64,
                ellipsis: true,
                render: (_: unknown, call: McpCallRow) => (
                  <span title="按 transport 判断；缺失时按 origin 回退推断">{callSource(call)}</span>
                ),
              },
              {
                key: 'ip',
                widthKey: 'mcp|audit|ip',
                title: 'IP·主机',
                width: 110,
                ellipsis: true,
                render: (_: unknown, call: McpCallRow) => (
                  <span title={[call.ip, call.remoteIp && call.remoteIp !== call.ip ? `remoteIp ${call.remoteIp}` : ''].filter(Boolean).join(' · ')}>
                    {call.ip || call.remoteIp || '—'}
                    {call.remoteIp && call.remoteIp !== call.ip
                      ? <em className="mcp-muted">remoteIp {call.remoteIp}</em>
                      : null}
                  </span>
                ),
              },
              {
                key: 'ua',
                widthKey: 'mcp|audit|ua',
                title: 'UA·HTTP',
                width: 120,
                ellipsis: true,
                render: (_: unknown, call: McpCallRow) => (
                  <span title={[call.ua, call.http].filter(Boolean).join(' · ')}>
                    {call.ua || '—'}{call.http ? <em className="mcp-muted">{call.http}</em> : null}
                  </span>
                ),
              },
              {
                key: 'ms',
                widthKey: 'mcp|audit|ms',
                title: '耗时',
                width: 64,
                sortKind: 'number',
                render: (_: unknown, call: McpCallRow) => <span className="mcp-cell-mono">{formatDuration(call.ms)}</span>,
              },
              {
                key: 'requestId',
                widthKey: 'mcp|audit|requestId',
                title: 'requestId',
                width: 110,
                ellipsis: true,
                render: (_: unknown, call: McpCallRow) => (
                  call.requestId ? (
                    <span className="mcp-key-cell-name">
                      <span className="mcp-cell-mono" title={call.requestId}>{call.requestId}</span>
                      <CopyButton
                        size="small"
                        value={call.requestId}
                        label={`复制 requestId ${call.requestId}`}
                        subject="requestId"
                        stopPropagation
                      />
                    </span>
                  ) : <span className="mcp-muted">—</span>
                ),
              },
            ]}
          />
        )}

        <ConsoleDrawer
          open={auditAnalyticsOpen}
          onClose={() => setAuditAnalyticsOpen(false)}
          storageKey="infra.mcp.auditAnalyticsDrawer.width.v1"
          defaultWidth="min(860px, 100vw)"
          title="MCP 调用聚合分析"
        >
          <div className="mcp-analytics-body">
            <div className="mcp-analytics-head">
              <Segmented<'key' | 'tool' | 'hour'>
                size="small"
                aria-label="切换聚合分析维度"
                value={auditAnalyticsTab}
                onChange={(next) => setAuditAnalyticsTab(next)}
                options={[
                  { value: 'key', label: `按 Key 排行 (${callsByKey.length})` },
                  { value: 'tool', label: `按工具耗时 (${callsByTool.length})` },
                  { value: 'hour', label: `按小时分布 (${callsByHour.length})` },
                ]}
              />
              <span className="mcp-muted">
                窗口内统计（已加载 {calls.length} 条）
              </span>
            </div>

            {auditAnalyticsTab === 'key' ? (
              <div aria-label="按 Key 聚合分析">
                <ConsoleTable<McpCallKeySummary>
                  tableId="mcp|audit-by-key"
                  density="compact"
                  rowKey={(row, idx) => row.keyId ?? row.keyName ?? String(idx)}
                  data={callsByKey}
                  pagination={{ pageSize: 10, visibility: 'overflow' }}
                  emptyText={<EmptyState compact description="暂无按 Key 聚合数据" />}
                  findTextOf={(row) => `${row.keyName ?? ''} ${row.keyId ?? ''}`}
                  columns={[
                    {
                      key: 'keyName',
                      title: 'Key 名称',
                      width: 'auto',
                      ellipsis: true,
                      sortKind: 'text',
                      sortValue: (row) => row.keyName || row.keyId || '',
                      render: (_, row) => (
                        <span className="mcp-cell-mono" title={row.keyName || row.keyId || '未知 key'}>
                          {row.keyName || row.keyId || '未知 key'}
                        </span>
                      ),
                    },
                    {
                      key: 'count',
                      title: '调用次数',
                      width: 92,
                      align: 'right',
                      sortKind: 'number',
                      sortValue: (row) => row.count,
                      render: (_, row) => <span className="mcp-cell-mono">{row.count}</span>,
                    },
                    {
                      key: 'failed',
                      title: '失败数',
                      width: 80,
                      align: 'right',
                      sortKind: 'number',
                      sortValue: (row) => row.failed,
                      render: (_, row) => (row.failed > 0
                        ? <SemanticTag tone="warning">{row.failed}</SemanticTag>
                        : <span className="mcp-muted">0</span>),
                    },
                    {
                      key: 'failRate',
                      title: '失败率',
                      width: 84,
                      align: 'right',
                      sortKind: 'number',
                      sortValue: (row) => (row.count > 0 ? row.failed / row.count : 0),
                      render: (_, row) => {
                        const rate = row.count > 0 ? Math.round((row.failed / row.count) * 100) : 0;
                        return <span className={rate > 0 ? 'mcp-cell-mono' : 'mcp-muted'}>{rate}%</span>;
                      },
                    },
                    {
                      key: 'avgMs',
                      title: '平均耗时',
                      width: 96,
                      align: 'right',
                      sortKind: 'number',
                      sortValue: (row) => row.avgMs,
                      render: (_, row) => <span className="mcp-cell-mono">{formatDuration(row.avgMs)}</span>,
                    },
                    {
                      key: 'maxMs',
                      title: '峰值耗时',
                      width: 96,
                      align: 'right',
                      sortKind: 'number',
                      sortValue: (row) => row.maxMs,
                      render: (_, row) => <span className="mcp-cell-mono">{formatDuration(row.maxMs)}</span>,
                    },
                    {
                      key: 'action',
                      title: '操作',
                      width: 72,
                      align: 'right',
                      render: (_, row) => (row.keyId ? (
                        <Button
                          size="small"
                          type="link"
                          onClick={() => {
                            setSelectedKeyId(row.keyId ?? null);
                            setCallPage(1);
                            setAuditAnalyticsOpen(false);
                            void loadCalls(row.keyId ?? undefined);
                            window.setTimeout(() => stageRef.current?.focus(), 0);
                          }}
                        >
                          筛选
                        </Button>
                      ) : <span className="mcp-muted">—</span>),
                    },
                  ]}
                />
              </div>
            ) : auditAnalyticsTab === 'tool' ? (
              <div aria-label="按工具汇总">
                <p className="mcp-note">按峰值耗时倒序（慢的在前），点击「筛选」立即下钻到主明细表。</p>
                <ConsoleTable<McpCallToolSummary>
                  tableId="mcp|audit-by-tool"
                  density="compact"
                  rowKey={(row, idx) => row.tool ?? String(idx)}
                  data={callsByTool}
                  pagination={{ pageSize: 10, visibility: 'overflow' }}
                  emptyText={<EmptyState compact description="暂无按工具耗时聚合数据" />}
                  findTextOf={(row) => row.tool ?? ''}
                  columns={[
                    {
                      key: 'tool',
                      title: '工具组',
                      width: 'auto',
                      ellipsis: true,
                      sortKind: 'text',
                      sortValue: (row) => row.tool ?? '',
                      render: (_, row) => <span className="mcp-cell-mono" title={row.tool || '未知工具'}>{row.tool || '未知工具'}</span>,
                    },
                    {
                      key: 'count',
                      title: '调用次数',
                      width: 96,
                      align: 'right',
                      sortKind: 'number',
                      sortValue: (row) => row.count,
                      render: (_, row) => <span className="mcp-cell-mono">{row.count}</span>,
                    },
                    {
                      key: 'failed',
                      title: '失败数',
                      width: 84,
                      align: 'right',
                      sortKind: 'number',
                      sortValue: (row) => row.failed,
                      render: (_, row) => (row.failed > 0
                        ? <SemanticTag tone="warning">{row.failed}</SemanticTag>
                        : <span className="mcp-muted">0</span>),
                    },
                    {
                      key: 'avgMs',
                      title: '平均耗时',
                      width: 100,
                      align: 'right',
                      sortKind: 'number',
                      sortValue: (row) => row.avgMs,
                      render: (_, row) => <span className="mcp-cell-mono">{formatDuration(row.avgMs)}</span>,
                    },
                    {
                      key: 'maxMs',
                      title: '峰值耗时',
                      width: 100,
                      align: 'right',
                      sortKind: 'number',
                      sortValue: (row) => row.maxMs,
                      render: (_, row) => <span className="mcp-cell-mono">{formatDuration(row.maxMs)}</span>,
                    },
                    {
                      key: 'action',
                      title: '操作',
                      width: 72,
                      align: 'right',
                      render: (_, row) => (row.tool ? (
                        <Button
                          size="small"
                          type="link"
                          onClick={() => {
                            setAuditAnalyticsOpen(false);
                            jumpToAudit(row.tool ?? '');
                          }}
                        >
                          筛选
                        </Button>
                      ) : <span className="mcp-muted">—</span>),
                    },
                  ]}
                />
              </div>
            ) : (
              <div aria-label="按小时分布">
                <p className="mcp-note">按小时（UTC，只列出现过的小时，不补空档）。</p>
                <ConsoleTable<McpCallHourSummary>
                  tableId="mcp|audit-by-hour"
                  density="compact"
                  rowKey="hour"
                  data={callsByHour}
                  pagination={{ pageSize: 10, visibility: 'overflow' }}
                  emptyText={<EmptyState compact description="暂无按小时分布数据" />}
                  findTextOf={(row) => utcHourMinute(row.hour)}
                  columns={[
                    {
                      key: 'hour',
                      title: '时段 (UTC)',
                      width: 'auto',
                      sortKind: 'text',
                      sortValue: (row) => row.hour,
                      render: (_, row) => <span className="mcp-cell-mono">{utcHourMinute(row.hour)}</span>,
                    },
                    {
                      key: 'count',
                      title: '调用次数',
                      width: 108,
                      align: 'right',
                      sortKind: 'number',
                      sortValue: (row) => row.count,
                      render: (_, row) => <span className="mcp-cell-mono">{row.count}</span>,
                    },
                    {
                      key: 'failed',
                      title: '失败数',
                      width: 96,
                      align: 'right',
                      sortKind: 'number',
                      sortValue: (row) => row.failed,
                      render: (_, row) => (row.failed > 0
                        ? <SemanticTag tone="warning">{row.failed}</SemanticTag>
                        : <span className="mcp-muted">0</span>),
                    },
                    {
                      key: 'failRate',
                      title: '失败率',
                      width: 96,
                      align: 'right',
                      sortKind: 'number',
                      sortValue: (row) => (row.count > 0 ? row.failed / row.count : 0),
                      render: (_, row) => {
                        const rate = row.count > 0 ? Math.round((row.failed / row.count) * 100) : 0;
                        return <span className={rate > 0 ? 'mcp-cell-mono' : 'mcp-muted'}>{rate}%</span>;
                      },
                    },
                    {
                      key: 'maxMs',
                      title: '峰值耗时',
                      width: 112,
                      align: 'right',
                      sortKind: 'number',
                      sortValue: (row) => row.maxMs,
                      render: (_, row) => <span className="mcp-cell-mono">{formatDuration(row.maxMs)}</span>,
                    },
                  ]}
                />
              </div>
            )}
          </div>
        </ConsoleDrawer>

        <p className="mcp-note">
          留档口径：一条调用一条记录，写入失败<b>不影响</b>工具执行结果；来源列按 <code>transport</code> 判断，缺失时按 <code>origin</code> 回退推断。
        </p>
          </>
        )}
      </div>
    );
  };

  const stage = (() => {
    if (overviewLoading && !overview) {
      return <PanelSkeleton rows={8} />;
    }
    if (overviewDenied) {
      return (
        <EmptyState
          description="无 MCP 配置查看权限"
          hint="MCP 接入属于接入配置面，需要 infra:mcp:overview 权限。授权后刷新本页即可，无需重新部署。"
        />
      );
    }
    if (overviewDisabled) {
      return (
        <EmptyState
          description="MCP 功能未启用"
          hint="宿主未开启 MCP（接口 404）：需置 infrastructure.mcp.enabled=true 后重启。与权限无关，授权与重试都不会生效。"
        />
      );
    }
    if (overviewFailed && !overview) {
      return (
        <EmptyState
          description="MCP 配置读取失败"
          hint={overviewFailed}
        >
          <Button icon={<ReloadOutlined />} onClick={() => void loadOverview()}>重试</Button>
        </EmptyState>
      );
    }
    if (activeTab === 'tools') {
      return renderTools();
    }
    if (activeTab === 'clients') {
      return renderClients();
    }
    if (activeTab === 'keys') {
      return renderKeys();
    }
    if (activeTab === 'audit') {
      return renderAudit();
    }
    return renderOverview();
  })();

  const current = WORKBENCHES.find((item) => item.key === activeTab) ?? WORKBENCHES[0];

  return (
    <div className="mcp-tools-page page-panel">
      <PageMasthead
        title="MCP 接入"
        subtitle="签发的范围，就是端点实际执行的范围"
        titleExtras={(
          <>
            <span className="infra-heading-info" tabIndex={0} role="note">
              {overview?.enabled ? '端点在线' : '端点未启用'}
            </span>
            <Button
              type="text"
              size="small"
              className="infra-chrome-toggle"
              onClick={toggleSignal}
              aria-expanded={!signalCollapsed}
              title={signalCollapsed ? '展开概览（接入信号链）' : '收起概览，给工作台让出高度'}
            >
              {signalCollapsed ? '展开概览' : '收起概览'}
            </Button>
          </>
        )}
        aside={(
          <>
            {canIssue ? (
              <Button type="primary" size="small" icon={<SafetyCertificateOutlined />} onClick={() => { setActiveTab('keys'); openIssueForm(); }}>
                签发密钥
              </Button>
            ) : null}
            {/*
              2026-11-19 视觉审计（1440 实拍）：右上四件（签发密钥 / 客户端接入 / HTTP 端点框 /
              协议自检）视觉权重几乎相同，权重不分 → 第一眼分不出主操作，主操作被平权淹没。
              收敛为「1 主 + 次」：签发密钥独占 primary；下面两个次级动作降 type="text"
              （轻量化，悬停仍有反馈）；端点复制框不动——它是信息件不是动作。
              降档不影响可达性：客户端接入只是切到本页 03 工作台，协议自检在本页跑体检。
            */}
            <Button type="text" size="small" onClick={() => setActiveTab('clients')}>客户端接入</Button>
            <span className="mcp-endpoint-chip" title={endpointUrl}>
              <span className="mcp-endpoint-method">HTTP</span>
              <code>{endpointUrl}</code>
              <CopyButton
                size="small"
                value={endpointUrl}
                label={`复制完整端点：${endpointUrl}`}
                subject="端点"
              />
            </span>
            <Button type="text" size="small" loading={doctorRunning} onClick={() => void runDoctor()}>协议自检</Button>
          </>
        )}
      />

      <div className="infra-notice-strip">
        <SessionExpiredNotice />
      </div>

      {/*
        信号链：全页唯一的「图」。五个节点各自跳到负责它的工作台。
        2026-12-07 紧凑收口：开合开关移至 PageMasthead（对齐连接/资源/接入规则/流水线），
        收起态彻底渲染 null（0px 零空带）。
      */}
      {signalCollapsed ? null : (
        <div className="mcp-signal-row">
          <nav className="mcp-signal-chain" aria-label="接入信号链">
            {signalNodes.map((node, index) => (
              <button
                key={node.key}
                type="button"
                className={`mcp-signal${activeTab === node.tab ? ' is-active' : ''}`}
                onClick={() => setActiveTab(node.tab)}
              >
                {/* 箭头收进卡内右上角（W-B2 裁决）：不做链的独立子项、末节点不画；
                    aria-hidden 保持——装饰不进无障碍树。 */}
                {index < signalNodes.length - 1 ? <span className="mcp-signal-arrow" aria-hidden="true">→</span> : null}
                <span className="mcp-eyebrow">{node.label}</span>
                {/* R56（2026-11-19 用户实报「名字看不全」）：main/sub 都被 CSS 省略号截断
                    （窄档 sub 甚至整行隐藏），悬停必须能看到全文——数据已在手，补 title 即可。 */}
                <span className="mcp-signal-main" title={node.main}>{node.main}</span>
                <span className="mcp-signal-sub" title={node.sub}>{node.sub}</span>
              </button>
            ))}
          </nav>
        </div>
      )}

      {/*
        2026-12-08 彻底重构工作台布局：拆除原左侧垂直 `.mcp-rail` 与收起态 150px 空白「展开工作台 ›」死列，
        改为「一级主左侧菜单 + 二级顶部单行扁平水平导航栏（.mcp-workbench-bar）」标准信息架构，
        让工作台与审计表格完整获得 100% 全宽视口。
      */}
      <div className="mcp-workbench">
        <div className="mcp-workbench-bar">
          <div className="mcp-workbench-tabs" role="tablist" aria-label="MCP 工作台" onKeyDown={onTabKeyDown} tabIndex={-1}>
            {WORKBENCHES.map((item, index) => (
              <button
                key={item.key}
                ref={(node) => { tabRefs.current[index] = node; }}
                type="button"
                role="tab"
                id={`mcp-tab-${item.key}`}
                aria-selected={activeTab === item.key}
                aria-controls={`mcp-panel-${item.key}`}
                tabIndex={activeTab === item.key ? 0 : -1}
                className={`mcp-workbench-tab${activeTab === item.key ? ' is-active' : ''}`}
                aria-label={item.label}
                title={item.label}
                onClick={() => setActiveTab(item.key)}
              >
                <span className="mcp-workbench-tab-label">{item.label}</span>
                <span className="mcp-workbench-tab-label-short">{item.railLabel}</span>
                <span className={`mcp-workbench-tab-badge${item.key === 'overview' && overview?.enabled ? ' is-on' : ''}`}>
                  {item.key === 'overview' ? (overview?.enabled ? '在线' : '未启用')
                    : item.key === 'tools' ? `${tools.length} 组`
                      : item.key === 'clients' ? `${CLIENT_COUNT} 家`
                        : item.key === 'keys' ? `${keys.length} 把`
                          : callsLoaded ? `${calls.length} 条` : '读取中'}
                </span>
              </button>
            ))}
          </div>
          <div className="mcp-workbench-meta">
            <span>{tools.length} 组 · {actionCount} 动作</span>
            <span>{writeActionCount} 个写动作恒 {PRODUCTION_WRITE_LABEL}</span>
          </div>
        </div>

        <section
          className="mcp-stage"
          role="tabpanel"
          id={`mcp-panel-${activeTab}`}
          aria-labelledby={`mcp-tab-${activeTab}`}
          // 可程序化聚焦：下钻换台后把焦点交给面板，否则焦点停在已消失的按钮上
          tabIndex={-1}
          ref={stageRef}
        >
          <div className="mcp-stage-head">
            <Typography.Title level={2} className="mcp-stage-title">{current.title}</Typography.Title>
            <Tooltip trigger={['hover', 'focus']} title={current.desc}>
              <span className="mcp-stage-desc" tabIndex={0} role="note" aria-label={current.desc}>
                <InfoCircleOutlined style={{ marginRight: 4, color: 'var(--qh-text-tertiary)' }} />
                {current.desc}
              </span>
            </Tooltip>
          </div>
          {/* key=activeTab：换台必须**重建**舞台子树。不 key 时 React 按位置复用
              顶层 div（实测 kid0 mcp-kpi-row→mcp-split、kid1 mcp-split→mcp-surface-split），
              被复用的节点换了坐标，浏览器按 layout-shift 记账（CLS 0.142）——用户看到的
              虽是一次瞬换，但这就是「点页签页面抖一下」的来源，且复用会把上一台的
              滚动/焦点残留带进新台。keyed Fragment 让每次换台都是全新节点。 */}
          <React.Fragment key={activeTab}>{stage}</React.Fragment>
        </section>
      </div>

      {/*
        一次性明文弹窗（§A.3 三条铁律）：
        ① maskClosable={false}——点遮罩不能关；
        ② keyboard={false}——Esc 不能关；
        ③ closable={false}——没有右上角 ×。
        理由：明文只在这里出现一次，误关就是一次「永远拿不回来」的损失（只能轮换，
        而轮换要改一圈客户端）。三个 props 缺一条，这条铁律就只是文案。
      */}
      <Modal
        open={Boolean(secretModal)}
        title={null}
        footer={null}
        // 2026-11-20 窄宿主（iframe 嵌入门户）溢出：写死 660px 在窄视口里横向溢出且
        // 弹窗不可拖宽——min(660px, 100vw) 让宽视口维持 660、窄视口收进屏内。
        width="min(660px, 100vw)"
        maskClosable={false}
        keyboard={false}
        closable={false}
        destroyOnHidden
        onCancel={() => setSecretModal(null)}
      >
        {secretModal ? (
          <div className="mcp-secret-modal">
            <div className="mcp-card-head">
              <span className="mcp-eyebrow">一次性密钥 · {secretModal.key.role}</span>
              <span className="mcp-card-title">{secretModal.rotated ? '密钥已轮换' : '密钥已生成'}</span>
            </div>
            <p className="mcp-secret-lead">
              {secretModal.key.name} · 完整 key 只显示这一次
            </p>
            <Alert
              type="warning"
              showIcon
              className="mcp-inline-alert"
              title={secretModal.rotated
                ? '旧明文已立即失效：所有用到旧 key 的客户端都要换成下面这一串，否则它们会开始 401。'
                : '关闭本窗口后不会再显示完整明文。之后可以用「复制 key」取回（走密文回显），但请现在存进密码管理器。'}
            />
            <code
              ref={(node) => { secretRef.current = node; }}
              className="mcp-secret-plain"
              tabIndex={0}
              onClick={selectSecretText}
              onFocus={selectSecretText}
              onKeyDown={(e) => {
                if (e.key === 'Enter' || e.key === ' ') {
                  e.preventDefault();
                  selectSecretText();
                }
              }}
            >
              {secretModal.secret}
            </code>
            <div className="mcp-actions-row">
              <CopyButton
                type="primary"
                size="small"
                label="复制完整 key"
                text="复制 key"
                onCopy={() => void copySecret(secretModal.secret)}
              />
              <Button size="small" onClick={() => { setOnboardingSecret(secretModal.secret); setSecretModal(null); setActiveTab('clients'); }}>
                去客户端接入
              </Button>
              <Button size="small" onClick={() => downloadEnv(secretModal.key, secretModal.secret)}>下载 .env</Button>
              <Button size="small" onClick={selectSecretText}>全选 key</Button>
            </div>
            <p className="mcp-note mcp-note-tight">
              HTTP 形态放进 <code>Authorization: Bearer</code>；stdio 桥放进 <code>INFRA_MCP_TOKEN</code>。
              前缀 <code>{secretModal.key.prefix}</code> 只用于日志检索，不能当凭据用。
            </p>
            <FoldSection
              className="mcp-details"
              summaryClassName="mcp-details-summary"
              bodyClassName="mcp-details-body"
              open={secretConfigOpen}
              onToggle={setSecretConfigOpen}
              summary={(<span className="infra-fold-text">{secretConfigOpen ? '收起可直接粘贴的客户端配置' : '查看可直接粘贴的客户端配置'}</span>)}
            >
                <span className="mcp-field-label">HTTP（Cursor / VS Code / TRAE 等）</span>
                <CodeBlock lang="json" text={JSON.stringify({
                  mcpServers: {
                    infrastructure: {
                      type: 'http',
                      url: endpointUrl,
                      headers: { Authorization: `Bearer ${secretModal.secret}` },
                    },
                  },
                }, null, 2)} />
                <span className="mcp-field-label">stdio 桥（只支持 stdio 的客户端）</span>
                <CodeBlock lang="json" text={JSON.stringify({
                  mcpServers: {
                    infrastructure: {
                      command: 'node',
                      args: ['mcp/infra-mcp-stdio.mjs'],
                      env: {
                        INFRA_MCP_URL: endpointUrl,
                        INFRA_MCP_TOKEN: secretModal.secret,
                      },
                    },
                  },
                }, null, 2)} />
              
            </FoldSection>
            <div className="mcp-actions-row mcp-actions-end">
              <Button type="primary" onClick={() => { setSecretModal(null); setSecretConfigOpen(false); }}>
                我已保存，关闭
              </Button>
            </div>
          </div>
        ) : null}
      </Modal>

      {/* Task 11：浏览器一键在线只读试调抽屉（零明文下发） + 两段式签发抽屉 */}
      <McpLiveProbeDrawer
        open={Boolean(liveProbeKey)}
        targetKey={liveProbeKey}
        onClose={() => setLiveProbeKey(null)}
      />
      <McpKeyIssueDrawer
        open={issueDrawerOpen}
        editingId={editingId}
        templateFrom={templateFrom}
        draftName={draft.name}
        draftAllowWrite={draft.allowWrite}
        selectedTools={draft.allowedTools}
        selectedPermissions={draft.permissions}
        submitting={submitting}
        draftMissing={draftMissing}
        onClose={() => setIssueDrawerOpen(false)}
        onSubmit={async () => {
          if (await submitDraft()) {
            setIssueDrawerOpen(false);
          }
        }}
        onToggleAllowWrite={(checked) => setDraft({ ...draft, allowWrite: checked })}
        onApplyRecommendedPermissions={(permissions, enableWriteGate) => setDraft({
          ...draft,
          permissions,
          allowWrite: enableWriteGate,
        })}
        basicBody={(
          <div className="mcp-form-grid">
            <label className="mcp-field">
              <span className="mcp-field-label">名称（≤80）</span>
              <Input
                size="small"
                maxLength={80}
                value={draft.name}
                placeholder={templateFrom ? `可填 ${templateFrom}-copy` : '请输入名称（必填）'}
                onChange={(event) => setDraft({ ...draft, name: event.target.value })}
              />
            </label>
            <label className="mcp-field">
              <span className="mcp-field-label">凭据口径</span>
              <Select
                size="small"
                aria-label="抽屉密钥凭据口径"
                value={draft.credentialScope}
                onChange={(value) => setDraft({ ...draft, credentialScope: value })}
                options={CREDENTIAL_SCOPES.map((scope) => ({ value: scope.value, label: scope.label }))}
              />
            </label>
          </div>
        )}
        advancedBody={(
          <div className="mcp-form-grid">
            <label className="mcp-field">
              <span className="mcp-field-label">每分钟请求</span>
              <InputNumber
                size="small"
                min={1}
                max={activeCap?.requestsPerMinute}
                value={draft.requestsPerMinute}
                onChange={(value) => setDraft({ ...draft, requestsPerMinute: Number(value ?? 60) })}
              />
            </label>
            <label className="mcp-field">
              <span className="mcp-field-label">每日配额</span>
              <InputNumber
                size="small"
                min={1}
                max={activeCap?.dailyQuota}
                value={draft.dailyQuota}
                onChange={(value) => setDraft({ ...draft, dailyQuota: Number(value ?? 5000) })}
              />
            </label>
            <label className="mcp-field">
              <span className="mcp-field-label">每月配额</span>
              <InputNumber
                size="small"
                min={1}
                max={activeCap?.monthlyQuota}
                value={draft.monthlyQuota}
                onChange={(value) => setDraft({ ...draft, monthlyQuota: Number(value ?? 100000) })}
              />
            </label>
            <label className="mcp-field">
              <span className="mcp-field-label">有效期（天，0=不过期）</span>
              <InputNumber
                size="small"
                min={0}
                max={activeCap?.maxExpiresInDays ?? 3650}
                value={draft.expiresInDays}
                onChange={(value) => setDraft({ ...draft, expiresInDays: Number(value ?? 0) })}
              />
            </label>
          </div>
        )}
        advancedSummary={`高级配置（配额 ${draft.requestsPerMinute}/min · 有效期 ${draft.expiresInDays || '永不'} 天 · 字段收窄 ${draft.fieldAllowlist.length} 项）`}
      />

      {/* CMP R15（2026-11-19）：⌘K 快速动作面板（五台切换/签发/刷新留档 + 附赠六页导航）。 */}
      <QuickCommandPalette actions={quickActions} />
    </div>
  );
}
