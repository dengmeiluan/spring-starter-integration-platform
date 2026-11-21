/**
 * 凭据口径的细粒度收窄（2026-11-21 波7 K7）——纯函数视图层。
 *
 * <h3>为什么需要</h3>
 * 四档口径（full / endpoint-account / endpoint / meta）回答「字段露到哪一层」，但用户
 * 原话是「我只希望最多能查到连接串/账号，暂时不提供密码——这类细粒度控制」：同一档
 * 里还想再挑字段（比如 endpoint-account 档下只放 url+username、不放 rwUser）。后端在
 * 口径之上补了两个可空的收窄维度（fieldAllowlist / namespaces，null/空=不限制），本文件
 * 承担它们的**归一、目录、试算视图模型与回显摘要**——全部纯函数，不看 UI 也能单测。
 *
 * <h3>字段目录为什么分三组</h3>
 * 签发表单的勾选组按「坐标类 / 账号类 / 其他」分档：用户做收窄决策时心里的问句是
 * 「连接串露不露」「账号露不露」——按这个问句分组，勾选成本最低。密码/secret
 * **永不在目录里**：任何口径都不透密码，把它列成「可勾选项」本身就是误导。
 *
 * <h3>归一口径（与后端契约对齐）</h3>
 * 后端约定 null/空数组 = 不限制。所以提交侧「归一后为空就**不带字段**」而不是传空数组
 * ——两者语义相同但前者明确；回显侧容错解析（字段缺失/异形降级为空，不抛异常）。
 */

/** 目录分组键：坐标类（连接串/地址/定位）、账号类、其他。 */
export type ScopeFieldGroupKey = 'coordinates' | 'account' | 'misc';

export interface ScopeFieldOption {
  /** wire 名，与后端信封字段逐字一致（错一个字勾了也白勾）。 */
  field: string;
  /** 目录里的人读名（勾选框 label）。 */
  label: string;
}

export interface ScopeFieldGroup {
  key: ScopeFieldGroupKey;
  label: string;
  /** 这一组共同回答的问句（表单里的一句组注）。 */
  hint: string;
  fields: ScopeFieldOption[];
}

/**
 * 字段目录（三组）。字段名是后端信封的 wire 名，不是本文件发明的——新增字段
 * 以后端落了为准，这里只做登记与分档。
 *
 * <p>全集与后端 mcp/key/McpKeyFieldCatalog 的 23 键逐字对齐（2026-11-21 波7
 * Lead 对齐）：proxyPort/roHost/ssl/virtualHost/namesrvaddr/namespace/
 * serviceName/roUser/accesskey/integrationType 十键来自 RabbitMQ/RocketMQ/
 * Oracle parser 的真实 safeFields，前端此前 13 键目录会让这些键「后端可签、
 * 面板勾不到」。注意 accessKey 与 accesskey 是两个不同 wire 键（RocketMQ
 * 小写形态），不是大小写漂移——归一按「精确命中优先」处理（见 SCOPE_FIELD_LOOKUP）。
 * 前端按用户问句分组（database 归坐标类），与后端三族（database 在 other）
 * 分组口径不同但全集一致——族归属只影响后端摘要归零判据，不影响勾选面。
 */
export const SCOPE_FIELD_GROUPS: ScopeFieldGroup[] = [
  {
    key: 'coordinates',
    label: '坐标类（连接串 / 地址 / 定位）',
    hint: '“这条连接在哪”——url、主机、端口、库/桶这类寻址字段',
    fields: [
      { field: 'url', label: 'url（连接串）' },
      { field: 'endpointHost', label: 'endpointHost（端点主机）' },
      { field: 'host', label: 'host（主机）' },
      { field: 'port', label: 'port（端口）' },
      { field: 'scheme', label: 'scheme（协议）' },
      { field: 'addresses', label: 'addresses（地址列表）' },
      { field: 'uris', label: 'uris（URI 列表）' },
      { field: 'database', label: 'database（库）' },
      { field: 'bucket', label: 'bucket（桶）' },
      { field: 'proxyPort', label: 'proxyPort（代理端口）' },
      { field: 'roHost', label: 'roHost（只读主机）' },
      { field: 'ssl', label: 'ssl（SSL）' },
      { field: 'virtualHost', label: 'virtualHost（vHost）' },
      { field: 'namesrvaddr', label: 'namesrvaddr（NameServer 地址）' },
      { field: 'namespace', label: 'namespace（命名空间）' },
      { field: 'serviceName', label: 'serviceName（服务名）' },
    ],
  },
  {
    key: 'account',
    label: '账号类',
    hint: '“用谁的身份连”——用户名/读写账号/AccessKey',
    fields: [
      { field: 'username', label: 'username（用户名）' },
      { field: 'rwUser', label: 'rwUser（读写账号）' },
      { field: 'roUser', label: 'roUser（只读账号）' },
      { field: 'accessKey', label: 'accessKey（AccessKey）' },
      { field: 'accesskey', label: 'accesskey（RocketMQ 小写形态）' },
    ],
  },
  {
    key: 'misc',
    label: '其他',
    hint: '不属坐标也不属账号的凭据元信息',
    fields: [
      { field: 'credentialMode', label: 'credentialMode（凭据模式）' },
      { field: 'integrationType', label: 'integrationType（集成类型）' },
    ],
  },
];

/** 目录全集的稳定顺序（归一输出按它排序，勾选结果不随输入顺序漂）。 */
export const SCOPE_FIELD_ORDER: string[] = SCOPE_FIELD_GROUPS.flatMap((group) => group.fields.map((item) => item.field));

/**
 * wire 名 → 目录标准名（大小写不敏感回退索引；后端回显带大小写漂时收编回标准名）。
 * ⚠小写键会撞车：accessKey/accesskey 是两个不同 wire 键，toLowerCase 后同键——
 * Map 只能留一个。所以归一走「精确命中优先，大小写只作回退」（见
 * normalizeFieldSelection），本表只承接真正的拼写漂移（如 URL/Host）。
 */
const SCOPE_FIELD_LOOKUP: Map<string, string> = new Map();
for (const field of SCOPE_FIELD_ORDER) {
  const folded = field.toLowerCase();
  if (!SCOPE_FIELD_LOOKUP.has(folded)) {
    // 首见优先：撞车时保留目录序在前的标准形态（accessKey 先于 accesskey）
    SCOPE_FIELD_LOOKUP.set(folded, field);
  }
}

/**
 * 字段勾选归一：trim、丢空/非字符串、按目录白名单收编（大小写不敏感）、去重、
 * 按目录序输出。**只收不放**：不在目录里的值一律丢弃——目录是「后端认识的字段」
 * 的全集，目录外的值传给后端只会 400 或被静默忽略。入参顶层 unknown（auditLog 条目
 * 是宽松 Record，值拿出来就是 unknown——归一自己负责形状判定，调用处不做双重防御）。
 */
export function normalizeFieldSelection(input: unknown): string[] {
  const seen = new Set<string>();
  const picked: string[] = [];
  for (const raw of Array.isArray(input) ? input : []) {
    if (typeof raw !== 'string') {
      continue;
    }
    const trimmed = raw.trim();
    // 精确命中优先（accessKey≠accesskey 是两个 wire 键），大小写只兜真正的拼写漂移。
    const canonical = SCOPE_FIELD_ORDER.includes(trimmed)
      ? trimmed
      : SCOPE_FIELD_LOOKUP.get(trimmed.toLowerCase());
    if (!canonical || seen.has(canonical)) {
      continue;
    }
    seen.add(canonical);
    picked.push(canonical);
  }
  // picked 已按「首次出现」去重；按目录序重排，让输出与勾选顺序无关（diff/测试都稳定）。
  return SCOPE_FIELD_ORDER.filter((field) => seen.has(field));
}

/**
 * 命名空间 tags 归一：trim、丢空、大小写不敏感去重（保留首见原样——ns 的大小写
 * 在不同注册中心语义不同，不强行统一成小写，只拿来做重复判定）。入参顶层 unknown
 * 同 normalizeFieldSelection（auditLog 条目值/antd tags onChange 都直接喂进来）。
 */
export function normalizeNamespaces(input: unknown): string[] {
  const seenLower = new Set<string>();
  const picked: string[] = [];
  for (const raw of Array.isArray(input) ? input : []) {
    if (typeof raw !== 'string') {
      continue;
    }
    const trimmed = raw.trim();
    if (!trimmed || seenLower.has(trimmed.toLowerCase())) {
      continue;
    }
    seenLower.add(trimmed.toLowerCase());
    picked.push(trimmed);
  }
  return picked;
}

/**
 * 提交侧载荷：归一后为空 = 不限制 = **不带该字段**（后端 null/缺省语义一致）。
 * 带空数组虽然后端也按不限制解释，但请求体会让人误读成「显式清空」。
 */
export function scopePayloadForSubmit(
  fields: unknown,
  namespaces: unknown,
): { fieldAllowlist?: string[]; namespaces?: string[] } {
  const fieldAllowlist = normalizeFieldSelection(fields);
  const normalizedNamespaces = normalizeNamespaces(namespaces);
  return {
    ...(fieldAllowlist.length ? { fieldAllowlist } : {}),
    ...(normalizedNamespaces.length ? { namespaces: normalizedNamespaces } : {}),
  };
}

/* ─────────────────────────── 试算结果视图模型 ─────────────────────────── */

/** 连接行合成样例的一个字段（scope-preview 端点回的合成数据，非真实连接）。 */
export interface ScopeSampleField {
  field: string;
  value: string;
}

/** 字段裁决行：这个字段在该口径+收窄下露不露、为什么。 */
export interface ScopeFieldVerdict {
  field: string;
  visible: boolean;
  reason: string;
}

/** scope-preview 的原始响应形状（api 层透传，这里只做视图化）。 */
export interface ScopePreviewInput {
  connectionBefore?: ScopeSampleField[] | null;
  connectionAfter?: ScopeSampleField[] | null;
  configBefore?: string | null;
  configAfter?: string | null;
  fieldVerdicts?: ScopeFieldVerdict[] | null;
  notes?: string[] | null;
}

export interface ScopePreviewConnectionRow {
  field: string;
  before: string;
  after: string;
  /** 收窄前后值不同（= 该字段被打码/隐藏）——渲染时才值得画对照。 */
  changed: boolean;
}

export interface ScopePreviewModel {
  connectionRows: ScopePreviewConnectionRow[];
  configBefore: string;
  configAfter: string;
  fieldVerdicts: ScopeFieldVerdict[];
  /** 服务端给的补充说明（合成样例口径、ns 不适用资源面之类的边注），逐条一档渲染。 */
  notes: string[];
}

const asSampleFields = (value: unknown): ScopeSampleField[] =>
  Array.isArray(value)
    ? value
      .map((item) => {
        const row = item as { field?: unknown; value?: unknown } | null;
        return typeof row?.field === 'string' && typeof row?.value === 'string'
          ? { field: row.field, value: row.value }
          : null;
      })
      .filter((item): item is ScopeSampleField => item !== null)
    : [];

const asVerdicts = (value: unknown): ScopeFieldVerdict[] =>
  Array.isArray(value)
    ? value
      .map((item) => {
        const row = item as { field?: unknown; visible?: unknown; reason?: unknown } | null;
        return typeof row?.field === 'string'
          ? { field: row.field, visible: row.visible === true, reason: typeof row.reason === 'string' ? row.reason : '' }
          : null;
      })
      .filter((item): item is ScopeFieldVerdict => item !== null)
    : [];

/**
 * 试算结果视图模型：把 before/after 两组样例字段按 field 名对齐成对照行。
 *
 * <p>对齐规则：before 有而 after 没有 = 该字段被整段隐藏（after 记 '—'，changed=true）；
 * after 有而 before 没有（理论不该出现，合成器不产这种形态）也如实成行，不静默丢。
 */
export function buildScopePreviewModel(raw: ScopePreviewInput | null | undefined): ScopePreviewModel {
  const before = asSampleFields(raw?.connectionBefore);
  const after = asSampleFields(raw?.connectionAfter);
  const beforeByField = new Map(before.map((item) => [item.field, item.value]));
  const afterByField = new Map(after.map((item) => [item.field, item.value]));
  const fields: string[] = [];
  for (const item of before) {
    if (!fields.includes(item.field)) {
      fields.push(item.field);
    }
  }
  for (const item of after) {
    if (!fields.includes(item.field)) {
      fields.push(item.field);
    }
  }
  const connectionRows = fields.map((field) => {
    const has = beforeByField.has(field);
    const afterValue = afterByField.get(field);
    const beforeValue = beforeByField.get(field);
    return {
      field,
      before: has ? (beforeValue ?? '') : '—',
      after: afterByField.has(field) ? (afterValue ?? '') : '—',
      // 隐藏（after 缺席）与打码（值变化）都算 changed——对照表只关心「有没有被收窄动过」。
      changed: !afterByField.has(field) || afterValue !== beforeValue,
    };
  });
  return {
    connectionRows,
    configBefore: typeof raw?.configBefore === 'string' ? raw.configBefore : '',
    configAfter: typeof raw?.configAfter === 'string' ? raw.configAfter : '',
    fieldVerdicts: asVerdicts(raw?.fieldVerdicts),
    notes: Array.isArray(raw?.notes)
      ? (raw?.notes ?? []).filter((item): item is string => typeof item === 'string')
      : [],
  };
}

/* ─────────────────────────── 回显摘要 ─────────────────────────── */

/**
 * 回显摘要（检查器「管理动作」记录页签用）：把 key 的收窄配置压成人读行。
 *
 * <p>返回空数组 = 无收窄（不渲染任何行——克制同口径徽标：默认态不挂牌）。
 * 输入容错走归一（后端回显 null / 旧 key 缺字段都落空数组）。
 */
export function scopeNarrowingSummary(
  fieldAllowlist: unknown,
  namespaces: unknown,
): string[] {
  const fields = normalizeFieldSelection(fieldAllowlist);
  const ns = normalizeNamespaces(namespaces);
  const lines: string[] = [];
  if (fields.length) {
    lines.push(`字段级收窄 ${fields.length} 项（${fields.join('、')}）`);
  }
  if (ns.length) {
    lines.push(`命名空间限定 ${ns.length} 个（${ns.join('、')}）——仅约束连接与配置查询`);
  }
  return lines;
}
