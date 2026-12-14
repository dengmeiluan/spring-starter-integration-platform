import React from 'react';
import {
type McpCallRow,
type McpKeyRecord
} from '../../api/mcp';
import { ApiError } from '../../api/request';
import SemanticTag from '../../components/SemanticTag';
import { jsonLineTokens } from '../../features/config-center/configLineTokenize';
import {
type ScopeOverrideDraft,
type ScopeOverrideMatchKey
} from '../../features/mcp/scopePolicyView';
import { formatEpochMillis,utcDay } from '../../utils/datetime.ts';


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

export interface InputSchemaPropRow {
  name: string;
  type: string;
  description: string;
  required: boolean;
}


export interface ToolCatalogRow {
  rowId: string;
  toolName: string;
  action: string | null;
  actionCount: number;
  readOnly: boolean;
  write: boolean;
}


export const VIEW_PERMISSION = 'infra:mcp:overview';

export const ISSUE_PERMISSION = 'infra:mcp:key:issue';

export const REVOKE_PERMISSION = 'infra:mcp:key:revoke';

/**
 * 生产导出的超管权限（2026-11-24）：与后端 `ProductionExportProperties.PERMISSION` 同名同义。
 * 页面只负责「有权限才显示入口」；真正的三层判定（权限/网段/签名）在服务端。
 */
export const EXPORT_PROD_PERMISSION = 'infra:connection:export-production';

/** 生产写口径：硬策略，不是配置项。页面上必须能看见（工具目录与接入总览各一处）。 */
export const PRODUCTION_WRITE_LABEL = '生产写禁止';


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
export const withBreakHints = (text: string): React.ReactNode[] => {
  const parts = text.split(/([/_:])/).filter(Boolean);
  return parts.map((part, index) => (
    /^[/_:]$/.test(part)
      ? <React.Fragment key={index}>{part}<wbr /></React.Fragment>
      : <React.Fragment key={index}>{part}</React.Fragment>
  ));
};

export const describeCallsSource = (source: string): { label: string; hint: string } => {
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


export type WorkbenchKey = 'overview' | 'tools' | 'clients' | 'keys' | 'audit';


export interface Workbench {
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
export const WORKBENCHES: Workbench[] = [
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


export interface SignalNode {
  key: string;
  label: string;
  main: string;
  sub: string;
  tab: WorkbenchKey;
}


/**
 * 凭据口径四档（2026-11-20，wireName 与后端 McpCredentialScope 逐字一致）。
 *
 * <p>它回答的问题是「这把 key 调工具时，信封里的凭据字段露到哪一层」。full 是存量
 * 默认档（无该字段的旧 key 一律按它解释，行为零变化），所以**full 不显示徽标**——
 * 全量台账里绝大多数是 full，逐卡挂「全量」徽标只会把真正受限的那几把淹没。
 */
export const CREDENTIAL_SCOPES: Array<{ value: string; label: string; note: string }> = [
  { value: 'full', label: '完整（默认）', note: '全量凭据字段：连接串、账号、配置细节与揭示能力都按 key 本身的权限走——存量 key 的零变化档。' },
  { value: 'endpoint-account', label: '连接串+账号', note: '连接串与账号可见，配置细节与揭示能力不透。' },
  { value: 'endpoint', label: '仅连接串', note: '只露连接串摘要，账号、配置细节与揭示能力全部不透。' },
  { value: 'meta', label: '仅元数据', note: '零凭据：只剩名称、环境、健康态这类目录元信息。' },
];


/** 台账徽标文案（任务口径：只标非 full 档，full 不渲染）。 */
export const CREDENTIAL_SCOPE_BADGES: Record<string, string> = {
  'endpoint-account': '连接串+账号',
  endpoint: '仅连接串',
  meta: '仅元数据',
};


/**
 * 覆盖条件值的输入提示（按 matchKey 分档）：三键自由输入走 Input；tool 的值是
 * 工具名（编辑器里改走工具清单 Select，此表只兜 placeholder 口径）、action 的值
 * 是动作名（AutoComplete 自由输入，全集前端没有——提示给示例而非枚举）。
 */
export const OVERRIDE_VALUE_PLACEHOLDERS: Record<ScopeOverrideMatchKey, string> = {
  productType: '如 MYSQL',
  environment: '如 prod',
  connectionId: '连接 ID',
  tool: '工具名（如 infra_connections）',
  action: '动作名（如 get / search）',
};


/** 密钥台账/检查器/审计共用的口径徽标：full（或缺省）不渲染——克制，别把默认档做成噪声。 */
export const credentialScopeFlag = (scope?: string) => (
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
export const EXPORT_MAX_LIMIT = 2000;


/**
 * 留档一次取多少条（= 服务端默认 limit）。列表首屏、「加载更多」、提示里的
 * 兜底数字都引用它——写成字面量就会出现「提示说 500、分页取 200」这种漂移。
 */
export const CALLS_PAGE_SIZE = 500;


/** 排障三段：这三条占了「客户端连不上」的绝大多数，且都有确定的判据。 */
export const TROUBLESHOOTING: Array<{ title: string; body: (endpoint: string) => string }> = [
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


export interface KeyDraft {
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


export const EMPTY_DRAFT: KeyDraft = {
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
export interface CallFiltersDraft {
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
export const CALL_FILTERS_DRAFT_DEFAULT: CallFiltersDraft = {
  keyword: '',
  window: 'all',
  status: 'all',
  minMs: 0,
  keyId: '',
  sort: null,
};


export const asPercent = (used: number, quota: number): number => {
  if (!quota || quota <= 0) {
    return 0;
  }
  return Math.min(100, Math.round((used / quota) * 100));
};


/** 时间戳（毫秒）→ 本地完整时间。密钥台账/审计都用毫秒，不套 ISO 解析。
 *  2026-12-02 收编：格式化走 utils/datetime.formatEpochMillis（此前自持 Intl 版本，
 *  两者输出的分隔符还不一致），这里只保留本页的空值话术。 */
export const formatEpoch = (value: number | null | undefined): string => {
  const text = formatEpochMillis(value);
  return text === '-' ? '—' : text;
};


/** 最近 7 天（UTC 日键），与后端 dailyCounts 的日键口径一致。 */
export const lastSevenUtcDays = (): string[] => {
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
export const KEY_EXPIRY_WARN_MS = 7 * 24 * 60 * 60 * 1000;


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
export const prettyArgsDigest = (raw: string): string => {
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
export const CONNECTION_ARG_LINK_KEYS = ['connectionId', 'keyword'] as const;

export const RESOURCE_ARG_LINK_KEYS = ['resourceKey', 'keyword'] as const;

/** 配置中心侧待链接参数（2026-11-21 波8 M3）：dataId 是配置的唯一定位键。 */
export const CONFIG_ARG_LINK_KEYS = ['dataId'] as const;


/**
 * 按工具的链接规则：keys=可点参数名（wire 名），target=值点击后的落点页。
 * 2026-11-21 波8 M3：新增 infra_config_center → 配置中心（dataId 可点，cc-kw 深链；
 * 坐标齐时拼 cc-ns/cc-group——见 openConfigCenterFromAudit）。
 */
export const ARG_LINK_RULES: Record<string, { keys: readonly string[]; target: 'connections' | 'resources' | 'config' }> = {
  infra_connections: { keys: CONNECTION_ARG_LINK_KEYS, target: 'connections' },
  infra_resources: { keys: RESOURCE_ARG_LINK_KEYS, target: 'resources' },
  infra_configs: { keys: CONFIG_ARG_LINK_KEYS, target: 'config' },
  infra_config_write: { keys: CONFIG_ARG_LINK_KEYS, target: 'config' },
  infra_config_center: { keys: CONFIG_ARG_LINK_KEYS, target: 'config' },
};


/** 留档参数的可点值集合 + 落点（无规则的工具返回空集，渲染原样整块）。 */
export const argLinksFor = (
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
export const renderArgsDigest = (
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


export const errorText = (error: unknown, fallback: string): string =>
  (error instanceof ApiError ? error.message : null) ?? fallback;


/** 审计行的「来源」：transport 优先，缺了按 origin 回退推断（如实标注推断结果）。 */
export const callSource = (call: McpCallRow): string => {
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
export type AuditSortBy = 'at' | 'key' | 'tool' | 'ok' | 'ms';

export const AUDIT_SORT_KEYS: readonly AuditSortBy[] = ['at', 'key', 'tool', 'ok', 'ms'];


/**
 * 草稿恢复的排序态消毒：sessionStorage 里的旧载荷（本刀之前存的五项草稿没有 sort 字段）
 * 或手改过的脏值（by 不在五列内、dir 不是升/降）都回落 null（默认序），不让坏值进排序比较器。
 */
export const normalizeAuditSort = (value: unknown): { by: AuditSortBy; dir: 'asc' | 'desc' } | null => {
  const sort = value as { by?: unknown; dir?: unknown } | null;
  if (!sort || typeof sort !== 'object'
    || !AUDIT_SORT_KEYS.includes(sort.by as AuditSortBy)
    || (sort.dir !== 'asc' && sort.dir !== 'desc')) {
    return null;
  }
  return { by: sort.by as AuditSortBy, dir: sort.dir };
};


export const keyStatus = (key: McpKeyRecord): { label: string; tone: 'success' | 'warning' | 'neutral' } => {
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
export const splitAllowedToolEntry = (entry: string): { tool: string; action: string | null } => {
  const separator = entry.indexOf(':');
  if (separator < 0) {
    return { tool: entry, action: null };
  }
  return { tool: entry.slice(0, separator), action: entry.slice(separator + 1) };
};


export const AUDIT_ACTION_LABEL: Record<string, string> = {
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
export const TEMP_SCOPE_DAYS = 7;



/*
 * 2026-11-21 W6 批2（审计→带参重放）：深链 mcp-args 的 URL 长度上限。
 * argsDigest 本身 ≤512 字符（服务端打码口径），encodeURIComponent 后最坏 ~1.5k，
 * 正常不会触线；上限是给「手改留档/未来放宽口径」的诚实降级防线：超线截断 +
 * 黄条提示手动粘贴，绝不静默丢尾（截断的 JSON 一定不是发请求的人想要的参数）。
 * 常量在模块层的原因同 AUDIT_COL_*（useCallback 依赖数组不吃每次重建的字面量）。
 */
export const REPLAY_ARGS_URL_LIMIT = 2000;


/*
 * 2026-11-21 W6 批2：资源模板串折叠阈值——≥3 个模板的 join(' · ') 单行不可收起，
 * 折叠为「N 个模板」details/summary（SourcesPage 规则折叠 ≥5 同范式，本页模板更稀疏
 * 取 3）。1~2 个仍单行直出：折叠一颗模板的收益抵不过一次点击。
 */
export const RESOURCE_TEMPLATE_COLLAPSE_THRESHOLD = 3;
