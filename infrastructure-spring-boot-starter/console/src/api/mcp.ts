import request, { LONG_TASK_CONFIG } from './request';

/**
 * MCP 接入面的数据层（2026-11-17 五工作台重做）。
 *
 * <h3>与旧的「只读工具面」差在哪</h3>
 * 旧版只有一个 `GET /overview`，页面因此只能是「看板」；本轮 MCP 接入控制台要能
 * **签发/轮换/撤销 key 与读调用审计**，所以这里补上 P1 已落库的六个密钥端点。
 * 旧做法（只读面板）在页面注释里保留说明，不在这里复述。
 *
 * <h3>信封与解包</h3>
 * 拦截器已把 `{code,data}` 解成 `data` 本身，这里**只读一层**（再读 `.data` 会得到
 * undefined——服务配置中心那轮踩过，断言已禁止再犯）。
 *
 * <h3>为什么每个读接口都做形状兜底</h3>
 * P2/P3 正在并行落地（审计表、协议面）。字段缺失时必须**降级成空/未读**并让页面
 * 说出「暂无留档」，而不是抛异常白屏——「没拿到」与「没有」是两件事，页面要分得开。
 */

/** yml 横幅 key（overview.keys）——与台账（`GET /keys`）是两套来源，刻意分开。 */
export interface McpKeyRow {
  name: string;
  /** 只给布尔位：端点回显 token 等于把认证面复制一份进浏览器历史。 */
  tokenConfigured: boolean;
  permissions: string[];
  /** 配置值（yml 上写的 allow-write）。 */
  allowWrite: boolean;
  /** 生效值（服务端当下真正放不放行）。两者并列存在，要能区分「配置说要写」与「真能写」。 */
  effectiveAllowWrite: boolean;
}

export interface McpActionPolicy {
  action: string;
  write: boolean;
  /** 写动作恒为 BLOCKED_BY_POLICY；只读动作恒为 NOT_APPLICABLE。 */
  productionWrite: 'BLOCKED_BY_POLICY' | 'NOT_APPLICABLE';
}

export interface McpToolRow {
  name: string;
  readOnly: boolean;
  actions: string[];
  actionPolicy: McpActionPolicy[];
  /**
   * 工具入参定义（tools/list 的 inputSchema 视图，2026-11-20 前端半）。
   * 类型宽松 Record：页面只读 properties/required 两个约定键，其余原样保留。
   * 后端透传未上线时缺省——缺省不是错误，页面据「字段在不在」决定整块不渲染。
   */
  inputSchema?: Record<string, unknown>;
}

/**
 * 资源面条目（P3，`resources/list` 与 overview 同形）。
 *
 * <p>`requiredPermission` 不是 MCP 规范字段，而是本仓的诚实补充：资源面按权限收窄，
 * 客户端看到列表却调不动是噪声。面板把它显示出来，运维才知道「这个 key 缺哪枚权限」。
 */
export interface McpResourceRow {
  uri: string;
  name: string;
  description?: string;
  mimeType?: string;
  requiredPermission?: string;
}

/** 资源模板条目（RFC 6570 变量，`resources/templates/list`）。 */
export interface McpResourceTemplateRow {
  uriTemplate: string;
  name: string;
  description?: string;
  mimeType?: string;
  requiredPermission?: string;
  arguments?: Array<{ name: string; description?: string; required?: boolean }>;
}

/** 提示词条目（`prompts/list`）。 */
export interface McpPromptRow {
  name: string;
  description?: string;
  arguments?: Array<{ name: string; description?: string; required?: boolean }>;
}

export interface McpIpAllowlistStatus {
  enabled: boolean;
  mode: 'ENFORCED' | 'FAIL_CLOSED_EMPTY' | 'DISABLED' | string;
  allowedCount: number;
  failClosed: boolean;
}

export interface McpOverview {
  enabled: boolean;
  transport: string;
  endpoint: string;
  protocolVersion: string;
  serverName?: string | null;
  serverVersion?: string | null;
  /** 生产写口径：恒为 BLOCKED_BY_POLICY（硬不变量，不是配置）。 */
  productionWrite: 'BLOCKED_BY_POLICY';
  /** IP 白名单边界态势（只传状态与计数，绝不下发原始 CIDR/IP 明文）。 */
  ipAllowlist?: McpIpAllowlistStatus;
  keys: McpKeyRow[];
  tools: McpToolRow[];
  /**
   * 资源面/模板面/提示词面（P3）。管理端 overview 与 `GET /mcp` 服务卡同形，
   * 所以这里用真类型而不是 `unknown[]`——`unknown[]` 只能拿到 `.length`，
   * 面板因此没法显示「这个资源要哪枚权限」。
   */
  resources?: McpResourceRow[];
  resourceTemplates?: McpResourceTemplateRow[];
  prompts?: McpPromptRow[];
  /** 调用者的 MCP 能力矩阵；后端不知道调用者权限时缺省（不猜）。 */
  permissionMatrix?: McpPermissionRow[];
  summary: {
    keys: number;
    writeKeys: number;
    tools: number;
    /** 计数与上面三个列表同源（后端同一注册表），不是另设的数字。 */
    resources?: number;
    resourceTemplates?: number;
    prompts?: number;
    permissions: string[];
  };
}

/** 台账里的一把 key（`McpKeyRecord.redacted()`，永不含 keyHash 与明文）。 */
export interface McpKeyRecord {
  id: string;
  /** 明文前缀，可复制用于日志检索——它不是完整 key。 */
  prefix: string;
  name: string;
  owner: string;
  role: string;
  allowedTools: string[];
  permissions: string[];
  requestsPerMinute: number;
  dailyQuota: number;
  monthlyQuota: number;
  enabled: boolean;
  createdAt: number | null;
  expiresAt: number | null;
  lastUsedAt: number | null;
  revokedAt: number | null;
  requestCount: number;
  errorCount: number;
  /** 按工具计数（后端只回 top20）。 */
  toolCounts: Record<string, number>;
  /** 最近 31 天 UTC 每日请求。 */
  dailyCounts: Record<string, number>;
  auditLog: Array<Record<string, unknown>>;
  recentCalls: McpCallRow[];
  lastTool: string | null;
  /** 密文是否可回显（旧版未存密文的 key 为 false，只能轮换）。 */
  secretSaved: boolean;
  todayCount: number;
  monthCount: number;
  expired: boolean;
  revoked: boolean;
  allowWrite: boolean;
  /**
   * 凭据口径（2026-11-20，后端 McpCredentialScope 的 wireName 同名回显）：
   * full / endpoint-account / endpoint / meta。缺省按 full 解释（存量 key 零变化）。
   */
  credentialScope?: string;
  /**
   * 字段级收窄（2026-11-21 K7）：null/空 = 不限制；非空 = 只放行所列字段（只收不放，
   * 与口径四档叠加生效）。字段 wire 名目录见 features/mcp/scopePolicyView.ts。
   */
  fieldAllowlist?: string[] | null;
  /**
   * 命名空间限定（2026-11-21 K7）：null/空 = 不限制；仅约束连接与配置两面的查询，
   * 资源面不适用（资源面按 URI 寻址、无 ns 维度）——表单侧要如实标注。
   */
  namespaces?: string[] | null;
  /**
   * 环境标识（2026-11-24「一键环境标识」）：null/空 = 不限制；非空 = 该 key 只能触达
   * 所列环境（如 qa/uat），连接/配置/导出三面下推；生产环境**另需**超管权限（本字段只收不放）。
   */
  environments?: string[] | null;
  /**
   * 按连接粒度的口径覆盖（2026-11-21 波8）：null/空 = 不启用；每条
   * {match:{productType|environment|connectionId}, fieldAllowlist?, expiresAt?}——
   * 命中行按「基线 ∩ 条目清单」更窄（只收不放）。条目明细编辑在
   * features/mcp/scopePolicyView.ts 的 normalizeScopeOverrides。
   */
  scopeOverrides?: Array<Record<string, unknown>> | null;
}

export interface McpCaller {
  username: string;
  role: string;
  canManageAll: boolean;
  canIssue?: boolean;
  canRevoke?: boolean;
}

export interface McpRoleCap {
  requestsPerMinute: number;
  dailyQuota: number;
  monthlyQuota: number;
  maxExpiresInDays: number;
}

export interface McpKeyLimits {
  maxKeysPerOwner?: number;
  adminMaxKeysPerOwner?: number;
  roleCaps?: Record<string, McpRoleCap>;
}

export interface McpAvailableTool {
  name: string;
  readOnly: boolean;
  actions: string[];
}

/** `GET /keys` 的整体形状（台账 + 伴生信息）。 */
export interface McpKeysEnvelope {
  keys: McpKeyRecord[];
  caller: McpCaller | null;
  limits: McpKeyLimits;
  availableTools: McpAvailableTool[];
  auditRetentionDays: number;
}

/** 一条调用留档。字段按 P1 的 `recentCalls` 与 P2 审计表取并集，缺一个不影响渲染。 */
export interface McpCallRow {
  at: number;
  method?: string;
  tool?: string;
  ok: boolean;
  ms: number;
  requestId?: string;
  ip?: string;
  remoteIp?: string;
  ua?: string;
  http?: string;
  origin?: string;
  transport?: string;
  keyId?: string;
  keyName?: string;
  owner?: string;
  billable?: boolean;
  /**
   * 调用参数摘要（2026-11-20 审计 args 前端半，后端并行在加）：JSON 串，
   * ≤512 字符，敏感值服务端已打码 ***。存量留档为 null——可选字段，后端上线前
   * 缺省不是错误，页面按「字段在不在」决定整节不渲染（与 inputSchema 同一降级口径）。
   */
  argsDigest?: string;
  /**
   * 这条调用发生时那把 key 的凭据口径（2026-11-21 K7，后端留档已带）：审计行据此
   * 挂口径徽标。缺省按 full 解释（存量留档无此字段），full 不渲染徽标（同台账口径）。
   */
  credentialScope?: string;
}

/**
 * 能力 → 权限串 → 是否已授（后端 overview.permissionMatrix）。
 *
 * <p>存在理由：权限不足时前端只是默默隐藏按钮，用户看到的是「我没有权限」，
 * 看不出根因可能是「宿主库里根本没有这一行权限点」。矩阵把「缺哪个串」变成可读事实。
 */
export interface McpPermissionRow {
  key: string;
  label: string;
  permission: string;
  granted: boolean;
}

/** 按 key 汇总（窗口内口径：只统计本次取回的行）。 */
export interface McpCallKeySummary {
  keyId?: string;
  keyName?: string;
  count: number;
  failed: number;
  avgMs: number;
  maxMs: number;
}

/** 按小时汇总（UTC 整点，窗口内口径；只含出现过的小时）。 */
export interface McpCallHourSummary {
  hour: number;
  count: number;
  failed: number;
  avgMs: number;
  maxMs: number;
}

/** 按工具汇总（窗口内口径，按最大耗时倒序）。 */
export interface McpCallToolSummary {
  tool?: string;
  method?: string;
  count: number;
  failed: number;
  avgMs: number;
  maxMs: number;
}

export interface McpCallsEnvelope {
  calls: McpCallRow[];
  count: number;
  retentionDays: number;
  /** P1 为 `key-recent-calls`（预览），P2 为独立审计表——页面要如实标出来源。 */
  source: string;
  /** 本次生效的取回上限（后端默认 500、上限 2000）。 */
  limit?: number;
  /**
   * 是否**可能还有更多**（取满 limit 即为 true）。
   *
   * <p>只有 `count` 时，「最近 500 条」会被渲染成「共 500 条」——截断被说成全部。
   */
  truncated?: boolean;
  /** 按 key 聚合（服务端算，与 calls 同源；byKeyScope 说明口径）。 */
  byKey?: McpCallKeySummary[];
  byKeyScope?: string;
  /** 按工具汇总（服务端算，按最大耗时倒序）：回答「哪个工具慢」。 */
  byTool?: McpCallToolSummary[];
  /** 按小时汇总（UTC 整点，只含出现过的小时）：回答「几点开始慢」。 */
  byHour?: McpCallHourSummary[];
  /** 筛前扫描行数：区分「筛选没命中」与「本来没有留档」。 */
  scanned?: number;
  /** 服务端是否应用了筛选。 */
  filtered?: boolean;
}

/** 签发/编辑请求体（字段名与后端 McpKeySpec 逐字一致）。 */
export interface McpKeySpecInput {
  name: string;
  owner?: string;
  role?: string;
  allowedTools: string[];
  permissions: string[];
  requestsPerMinute: number;
  dailyQuota: number;
  monthlyQuota: number;
  expiresInDays: number;
  /** 写操作总闸（v2 读写分离后，非生产写工具须显式开启 allowWrite）。 */
  allowWrite?: boolean;
  /**
   * 凭据口径（2026-11-20）：full（默认）/ endpoint-account / endpoint / meta。
   * 非法值后端 400 并回四档全集；更新时缺省 = 不改（null 语义），签发缺省 = full。
   */
  credentialScope?: string;
  /**
   * 字段级收窄（2026-11-21 K7）：wire 名同后端；null/空/缺省 = 不限制（提交侧
   * 归一为空就**不带**该字段，与后端缺省语义对齐——见 scopePayloadForSubmit）。
   */
  fieldAllowlist?: string[];
  /** 命名空间限定（2026-11-21 K7）：null/空/缺省 = 不限制；仅约束连接与配置查询。 */
  namespaces?: string[];
  /** 环境标识（2026-11-24）：缺省 = 不改；空数组 = 清空（回到不限制）。 */
  environments?: string[];
  /**
   * 按连接覆盖（2026-11-21 波8）：缺省 = 不改（后端 null 语义）；**空数组 = 清空**
   * （编辑表单的清空路径，页面按 editingId 显式传——归一函数不带空数组）。
   * 条目形状与后端 McpKeySpec.scopeOverrides 逐字一致。
   */
  scopeOverrides?: Array<{ match: Record<string, string>; fieldAllowlist?: string[]; expiresAt?: string }>;
}

/** scope-preview 的一条字段裁决：这个字段在该口径+收窄下露不露、为什么。 */
export interface McpScopeVerdict {
  field: string;
  visible: boolean;
  reason: string;
}

/** `POST /keys/scope-preview` 的响应（2026-11-21 K7，K3 子波2 契约）。 */
export interface McpScopePreview {
  /** 覆盖条目计数（2026-11-21 波8）：试算面板「本组合带几条覆盖」的读数；0 = 无覆盖。 */
  scopeOverrideCount?: number;
  /** 收窄前的连接行合成样例字段（detailFields 形态，非真实连接）。 */
  connectionBefore: Array<{ field: string; value: string }>;
  /** 收窄后的同上——与 before 按 field 名对齐由视图模型做（scopePolicyView）。 */
  connectionAfter: Array<{ field: string; value: string }>;
  /** 配置片段（合成样例）收窄前/后文本，打码对照。 */
  configBefore: string;
  configAfter: string;
  fieldVerdicts: McpScopeVerdict[];
  /** 服务端边注（合成样例口径、ns 不适用资源面等）。 */
  notes: string[];
}

/** 签发/轮换响应：`secret` 是**唯一一次**的完整明文。 */
export interface McpIssuedKey {
  secret: string;
  key: McpKeyRecord;
}

const BASE = '/infrastructure/mcp';

/**
 * 页面自己拥有失败呈现，所以读接口一律 `suppressGlobalError`：
 * 否则一次 500 会同时弹出全局 toast 与页面失败态，两处说法还可能不一致。
 */
const quiet = { suppressGlobalError: true } as const;

const asArray = <T,>(value: unknown): T[] => (Array.isArray(value) ? (value as T[]) : []);

export async function getMcpOverview(signal?: AbortSignal): Promise<McpOverview> {
  return request.get<unknown, McpOverview>(`${BASE}/overview`, { ...quiet, ...(signal ? { signal } : {}) });
}

export async function listMcpKeys(signal?: AbortSignal): Promise<McpKeysEnvelope> {
  const data = await request.get<unknown, Partial<McpKeysEnvelope> | null>(`${BASE}/keys`, {
    ...quiet,
    ...(signal ? { signal } : {}),
  });
  const body = data ?? {};
  return {
    keys: asArray<McpKeyRecord>(body.keys),
    caller: (body.caller ?? null) as McpCaller | null,
    limits: (body.limits ?? {}) as McpKeyLimits,
    // 后端 P1 的 availableTools 只有 name/readOnly/actions；P3 之后可能带更多，不影响这里。
    availableTools: asArray<McpAvailableTool>(body.availableTools),
    auditRetentionDays: Number(body.auditRetentionDays ?? 30),
  };
}

/**
 * 导出调用留档（CSV 文本，已含 UTF-8 BOM）。
 *
 * <p>走后端渲染而不是前端拼：面板一次只加载窗口内留档，前端拼只能导出「已加载的部分」；
 * 导出的典型用途恰恰是「把一段时间的账交给别人」。后端复用同一套权限与夹取，
 * 并在响应头标注实际条数（本函数不需要读那个头，条数已在文本行数里）。
 */
export async function exportMcpCallsCsv(
  params: {
    keyId?: string;
    /**
     * 导出条数上限（服务端默认 500、夹到 2000）。
     *
     * <p>面板必须传「当前已加载的行数」：它支持连续「加载更多」（每页 500），
     * 不传的话服务端按默认 500 导——用户眼前有 1500 行、导出只有 500 行，
     * 而且不会报错（§11「导出的必须就是看到的」）。
     */
    limit?: number;
    keyword?: string;
    window?: string;
    status?: string;
    minMs?: number;
    /** detail（默认）= 明细；summary = 按 key + 按工具的聚合。 */
    format?: 'detail' | 'summary';
    signal?: AbortSignal;
  } = {},
): Promise<string> {
  const data = await request.get<unknown, string>(`${BASE}/keys/calls/export`, {
    ...quiet,
    ...LONG_TASK_CONFIG,
    ...(params.signal ? { signal: params.signal } : {}),
    // 把面板当前筛选原样传过去：两边必须用同一套规则，否则会出现
    // 「面板显示 3 条、导出 47 条」——不会报错，只会让人开始不信任这两个数字。
    params: {
      ...(params.keyId ? { keyId: params.keyId } : {}),
      // 逐字段映射，容易漏：2026-11-18 我在类型里加了 limit 却忘了这里，
      // 于是「导出带上已加载行数」静默失效（面板 1500 行、导出 500 行）。
      // apiParamMappingContracts 现在守着这条。
      ...(params.limit && params.limit > 0 ? { limit: params.limit } : {}),
      ...(params.keyword && params.keyword.trim() ? { keyword: params.keyword.trim() } : {}),
      ...(params.window && params.window !== 'all' ? { window: params.window } : {}),
      ...(params.status && params.status !== 'all' ? { status: params.status } : {}),
      ...(params.minMs && params.minMs > 0 ? { minMs: params.minMs } : {}),
      ...(params.format === 'summary' ? { format: 'summary' } : {}),
    },
    responseType: 'text',
    // 不做 JSON 解析：CSV 原文直接交给下载端，避免多一次「解析再序列化」
    transformResponse: [(raw: string) => raw],
  });
  return typeof data === 'string' ? data : '';
}

export async function listMcpKeyCalls(params: {
  keyId?: string;
  limit?: number;
  offset?: number;
  keyword?: string;
  window?: string;
  status?: string;
  /** 耗时下限（毫秒）：只看慢调用。 */
  minMs?: number;
  signal?: AbortSignal;
} = {}): Promise<McpCallsEnvelope> {
  const data = await request.get<unknown, Partial<McpCallsEnvelope> | null>(`${BASE}/keys/calls`, {
    ...quiet,
    ...(params.signal ? { signal: params.signal } : {}),
    params: {
      ...(params.keyId ? { keyId: params.keyId } : {}),
      limit: params.limit ?? 500,
      // offset 是「跳过最近多少条」：没有它，更早的留档翻不到（只能建议收窄筛选）
      ...(params.offset ? { offset: params.offset } : {}),
      // 服务端筛选：一页 500 行带 UA/IP 接近 800KB，被筛掉的行不该占带宽与解析成本
      ...(params.keyword && params.keyword.trim() ? { keyword: params.keyword.trim() } : {}),
      ...(params.window && params.window !== 'all' ? { window: params.window } : {}),
      ...(params.status && params.status !== 'all' ? { status: params.status } : {}),
      ...(params.minMs && params.minMs > 0 ? { minMs: params.minMs } : {}),
    },
  });
  const body = data ?? {};
  return {
    calls: asArray<McpCallRow>(body.calls),
    count: Number(body.count ?? 0),
    retentionDays: Number(body.retentionDays ?? 30),
    // 缺 source 时说「未标注」，不假装是全量账本
    source: typeof body.source === 'string' ? body.source : 'unlabeled',
    limit: body.limit == null ? undefined : Number(body.limit),
    // 后端没给 truncated 时按「可能被截断」处理：老版本后端只有 count，
    // 把「只有 count」当成「这就是全部」正是这次要修的那个谎。
    truncated: body.truncated == null ? true : Boolean(body.truncated),
    // 逐字段重建时**必须显式透传**：漏一个字段，页面就永远拿不到它，
    // 而类型检查不会报错（可选字段）。本轮 byKey 就是这么被吞掉的。
    byKey: asArray<McpCallKeySummary>(body.byKey),
    byKeyScope: typeof body.byKeyScope === "string" ? body.byKeyScope : undefined,
    byTool: asArray<McpCallToolSummary>(body.byTool),
    byHour: asArray<McpCallHourSummary>(body.byHour),
    // scanned = 筛前扫描了多少行。它是「筛选没命中」与「本来就没有留档」的唯一区分依据。
    scanned: typeof body.scanned === "number" ? body.scanned : asArray<McpCallRow>(body.calls).length,
    filtered: body.filtered === true,
  };
}

export async function issueMcpKey(spec: McpKeySpecInput): Promise<McpIssuedKey> {
  return request.post<unknown, McpIssuedKey>(`${BASE}/keys`, spec, quiet);
}

/**
 * 口径试算（2026-11-21 K7）：把「四档口径 + 字段收窄 + ns 限定」的组合喂给后端，
 * 拿回**合成样例**的 before/after 对照——回答「勾成这样，工具面看到什么」。
 *
 * <p>样例由后端合成（不读真实连接）：试算的意义是让签发人**在提交前**看见收窄效果，
 * 拿真实数据回答这个问题反而是泄密。响应字段逐项兜底（缺/异形降空），视图化在
 * `features/mcp/scopePolicyView.ts` 的 buildScopePreviewModel——这里只做传输与形状兜底。
 */
export async function scopePreview(body: {
  credentialScope: string;
  fieldAllowlist?: string[];
  namespaces?: string[];
  scopeOverrides?: Array<{ match: Record<string, string>; fieldAllowlist?: string[]; expiresAt?: string }>;
}, options?: { signal?: AbortSignal }): Promise<McpScopePreview> {
  const data = await request.post<unknown, Partial<McpScopePreview> | null>(`${BASE}/keys/scope-preview`, body, {
    ...quiet,
    readOnlyPost: true,
    ...(options?.signal ? { signal: options.signal } : {}),
  });
  const raw = data ?? {};
  const asFields = (value: unknown): Array<{ field: string; value: string }> => {
    if (Array.isArray(value)) {
      return value
        .map((item) => {
          const row = item as { field?: unknown; value?: unknown } | null;
          return typeof row?.field === 'string' && typeof row?.value === 'string'
            ? { field: row.field, value: row.value }
            : null;
        })
        .filter((item): item is { field: string; value: string } => item !== null);
    }
    // 2026-11-21 波8 实测纠偏：后端 connectionBefore/After 是 view(row) 的**对象形**
    // （detailFields 键值 Map），不是 [{field,value}] 数组——原数组-only 分支让连接行
    // 对照恒空（试算面板一直只显示配置片段与裁决表）。对象形展开成行，对照恢复。
    if (value && typeof value === 'object') {
      const details = (value as { detailFields?: unknown }).detailFields;
      if (details && typeof details === 'object' && !Array.isArray(details)) {
        return Object.entries(details).map(([field, item]) => ({ field, value: String(item) }));
      }
    }
    return [];
  };
  return {
    scopeOverrideCount: typeof raw.scopeOverrideCount === 'number' ? raw.scopeOverrideCount : 0,
    connectionBefore: asFields(raw.connectionBefore),
    connectionAfter: asFields(raw.connectionAfter),
    configBefore: typeof raw.configBefore === 'string' ? raw.configBefore : '',
    configAfter: typeof raw.configAfter === 'string' ? raw.configAfter : '',
    fieldVerdicts: Array.isArray(raw.fieldVerdicts)
      ? raw.fieldVerdicts
        .map((item) => {
          const row = item as { field?: unknown; visible?: unknown; reason?: unknown } | null;
          return typeof row?.field === 'string'
            ? { field: row.field, visible: row.visible === true, reason: typeof row.reason === 'string' ? row.reason : '' }
            : null;
        })
        .filter((item): item is McpScopeVerdict => item !== null)
      : [],
    notes: Array.isArray(raw.notes)
      ? raw.notes.filter((item): item is string => typeof item === 'string')
      : [],
  };
}

export async function updateMcpKey(id: string, spec: Partial<McpKeySpecInput>): Promise<McpKeyRecord> {
  const data = await request.put<unknown, { key?: McpKeyRecord } | null>(`${BASE}/keys/${id}`, spec, quiet);
  return (data?.key ?? ({} as McpKeyRecord));
}

export async function rotateMcpKey(id: string): Promise<McpIssuedKey> {
  return request.post<unknown, McpIssuedKey>(`${BASE}/keys/${id}/rotate`, undefined, quiet);
}

export async function revokeMcpKey(id: string): Promise<McpKeyRecord> {
  const data = await request.post<unknown, { key?: McpKeyRecord } | null>(`${BASE}/keys/${id}/revoke`, undefined, quiet);
  return (data?.key ?? ({} as McpKeyRecord));
}

/**
 * 取回完整明文（owner 或 ADMIN）。
 *
 * <p>这不是冗余接口：面板上「复制 key」是高频动作，明文只在签发时出现一次的话，
 * 用户丢了就必须轮换——而轮换意味着要改所有已配置的客户端。认证只认哈希，
 * 所以「随时可取回」并不削弱认证面。
 */
export interface McpLiveProbeStep {
  name: string;
  ok: boolean;
  ms: number;
  summary: string;
  errorCode?: string;
  skipped?: boolean;
}

export interface McpLiveProbeResult {
  ok: boolean;
  totalMs: number;
  keyId: string;
  keyName: string;
  steps: McpLiveProbeStep[];
  visibleTools: string[];
  scopeSummary: Record<string, unknown>;
  sampleConnections: Array<Record<string, unknown>>;
}

export interface McpUsageTrendDay {
  date: string;
  count: number;
}

export interface McpUsageTrendResponse {
  days: number;
  keyId: string | null;
  scope: 'key' | 'global' | 'own' | string;
  totalCalls: number;
  failedCalls: number;
  daily: McpUsageTrendDay[];
  dailyCounts: Record<string, number>;
  toolCounts: Record<string, number>;
  recentCalls: Array<Record<string, unknown>>;
  source: string;
  durable: boolean;
}

export async function liveProbeMcpKey(id: string): Promise<McpLiveProbeResult> {
  const data = await request.post<unknown, Partial<McpLiveProbeResult> | null>(
    `${BASE}/keys/${encodeURIComponent(id)}/live-probe`,
    undefined,
    quiet,
  );
  const body = data ?? {};
  return {
    ok: body.ok === true,
    totalMs: Number(body.totalMs ?? 0),
    keyId: typeof body.keyId === 'string' ? body.keyId : id,
    keyName: typeof body.keyName === 'string' ? body.keyName : '',
    steps: asArray<McpLiveProbeStep>(body.steps),
    visibleTools: asArray<string>(body.visibleTools),
    scopeSummary: (body.scopeSummary && typeof body.scopeSummary === 'object'
      ? body.scopeSummary
      : {}) as Record<string, unknown>,
    sampleConnections: asArray<Record<string, unknown>>(body.sampleConnections),
  };
}

export async function getMcpUsageTrend(params: {
  keyId?: string;
  days?: number;
  signal?: AbortSignal;
} = {}): Promise<McpUsageTrendResponse> {
  const data = await request.get<unknown, Partial<McpUsageTrendResponse> | null>(
    `${BASE}/keys/usage-trend`,
    {
      ...quiet,
      ...(params.signal ? { signal: params.signal } : {}),
      params: {
        ...(params.keyId ? { keyId: params.keyId } : {}),
        days: params.days ?? 7,
      },
    },
  );
  const body = data ?? {};
  return {
    days: Number(body.days ?? (params.days ?? 7)),
    keyId: typeof body.keyId === 'string' ? body.keyId : null,
    scope: typeof body.scope === 'string' ? body.scope : (params.keyId ? 'key' : 'global'),
    totalCalls: Number(body.totalCalls ?? 0),
    failedCalls: Number(body.failedCalls ?? 0),
    daily: asArray<McpUsageTrendDay>(body.daily),
    dailyCounts: (body.dailyCounts && typeof body.dailyCounts === 'object'
      ? body.dailyCounts
      : {}) as Record<string, number>,
    toolCounts: (body.toolCounts && typeof body.toolCounts === 'object'
      ? body.toolCounts
      : {}) as Record<string, number>,
    recentCalls: asArray<Record<string, unknown>>(body.recentCalls),
    source: typeof body.source === 'string' ? body.source : 'none',
    durable: body.durable === true,
  };
}

export async function revealMcpKeySecret(id: string): Promise<string> {
  const data = await request.get<unknown, { secret?: string } | null>(`${BASE}/keys/${id}/secret`, quiet);
  const secret = data?.secret;
  if (typeof secret !== 'string' || !secret) {
    throw new Error('该密钥没有可回显的密文（旧版未存密文），请轮换一次取回新明文');
  }
  return secret;
}
