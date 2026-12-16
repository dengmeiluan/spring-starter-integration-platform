import type {
  InfrastructureConnectionAccessMode,
  InfrastructureConnectionArchitectureType,
  InfrastructureConnectionConnectivityStatus,
  InfrastructureConnectionVO,
} from '../../api/infrastructure';
import { isRawNetworkFailureMessage } from '../../api/apiError.ts';
import { isProductionDomain } from './environmentDomains.ts';

const ACCESS_LABELS: Record<InfrastructureConnectionAccessMode, string> = {
  READ_WRITE: '读写',
  READ_ONLY: '只读',
  QUERY_ONLY: '仅查询',
  METADATA_ONLY: '仅元数据',
  RESTRICTED: '受限',
};

const CONNECTIVITY_LABELS: Record<InfrastructureConnectionConnectivityStatus, string> = {
  NOT_VERIFIED: '尚未验证',
  VERIFYING: '验证中',
  REACHABLE: '可达',
  AUTH_FAILED: '认证失败',
  PERMISSION_LIMITED: '权限受限',
  UNREACHABLE: '不可达',
  POLICY_BLOCKED: '策略阻断',
  UNSUPPORTED: '暂不支持验证',
};

const ARCHITECTURE_LABELS: Record<InfrastructureConnectionArchitectureType, string> = {
  DATABASE: '数据库',
  CACHE: '缓存',
  SEARCH: '搜索',
  MESSAGING: '消息队列',
  VECTOR_DATABASE: '向量数据库',
  OBJECT_STORAGE: '对象存储',
  DATA_PIPELINE: '数据管道',
  INTEGRATION: '外部集成',
};

const ENVIRONMENT_LABELS: Record<string, string> = {
  dev: '开发',
  qa: 'QA',
  uat: 'UAT',
  prd: '生产',
  prod: '生产',
  production: '生产',
};

const PROVIDER_LABELS: Record<string, string> = {
  ALIYUN_MSE: '阿里云 MSE',
  TENCENT_MSE: '腾讯云 MSE',
  ALIYUN: '阿里云',
  TENCENT_CLOUD: '腾讯云',
  TENCENT: '腾讯云',
  SELF_HOSTED: '自建',
};

const EXPORT_FORMAT_LABELS: Record<string, string> = {
  SAFE_METADATA_JSON: '安全元数据 JSON',
  NACOS_COORDINATES: 'Nacos 安全坐标',
  SPRING_BOOT_2_3_PROPERTIES: 'Spring Boot 2.3.12 / Properties',
  SPRING_BOOT_2_4_PROPERTIES: 'Spring Boot 2.4+ / Properties',
  SPRING_BOOT_2_4_YAML: 'Spring Boot 2.4+ / YAML',
  JDBC_PROPERTIES: 'JDBC Properties',
  JDBC_YAML: 'JDBC YAML',
  CLIENT_PROPERTIES: '客户端 Properties',
};

export const WRITABLE_SECRET_UI_FORBIDDEN_CODE = 'WRITABLE_SECRET_UI_FORBIDDEN';
export const WRITABLE_UI_BLOCKED_PROFILE = 'WRITABLE_UI_BLOCKED';
export const PRODUCTION_SECRET_BLOCKED_CODE = 'PRODUCTION_SECRET_BLOCKED';
export const WRITABLE_SECRET_UI_FORBIDDEN_REASON = '生产可写凭据隔离：仅导出安全元数据，不含密码';

export const isWritableSecretUiBlocked = (
  record: Pick<InfrastructureConnectionVO, 'credentialHandoffProfile' | 'reasonCode'> | null | undefined,
): boolean => Boolean(
  record && (
    record.credentialHandoffProfile === WRITABLE_UI_BLOCKED_PROFILE
    || record.reasonCode === WRITABLE_SECRET_UI_FORBIDDEN_CODE
    || (
      record.credentialHandoffProfile === 'BLOCKED'
      && record.reasonCode === PRODUCTION_SECRET_BLOCKED_CODE
    )
  ),
);

// Plan2-B1 分域：连接健康域文案（ENVIRONMENT_*/SOURCE_METADATA_*/TARGET_*/AUTH_* 等
// 讲「这条连接现在能不能用」的码）已退役——唯一来源是后端 InfrastructureHealthNarrative，
// 经 record.healthReasonText / sourceStatus.reasonText / preflightItem.reasonText 随行下发，
// 前端不再自备文案表（同一码两套说法是本表曾坐大的土壤）。
// 本表只收「任务/流程怎么了」的码（B 族：JOB_*、SNAPSHOT_CHANGED、导出流程、刷新任务），
// 它们不属于连接健康域，后端 narrative 刻意不收。
const FLOW_REASON_TEXT: Record<string, string> = {
  SNAPSHOT_CHANGED: '连接快照已更新，请重新确认选择范围',
  JOB_CANCELLED: '任务已取消，未开始的来源不会继续执行',
  JOB_TIMEOUT: '任务已超时，可缩小范围后重试',
  EXPORT_FORMAT_UNSUPPORTED: '当前连接不支持所选导出格式，请改用安全元数据',
  WRITABLE_SECRET_UI_FORBIDDEN: WRITABLE_SECRET_UI_FORBIDDEN_REASON,
  VERIFICATION_SELECTION_NOT_ELIGIBLE: '所选连接均不可自动验证，请排除旧快照、解析失败或暂不支持的类型',
  SOURCE_REFRESH_FAILED: '本次来源刷新失败，当前保留最近成功快照；请按来源状态排查，不属于配置适配问题',
};

// J1: allowedActions 是后端的闭集机器码。详情页原来直接把 EXPORT_SAFE_METADATA、
// REVEAL_SECRET、EXPORT_CREDENTIALS 这类标识铺成标签，用户既读不懂，也分不出哪几项
// 意味着真实凭据可以离开平台。未知动作保留原始码，避免后端新增动作被静默隐藏。
const CREDENTIAL_BEARING_ACTIONS = new Set([
  'REVEAL_SECRET',
  'COPY_CONNECTION',
  'EXPORT_CREDENTIALS',
]);

const ALLOWED_ACTION_LABELS: Record<string, string> = {
  EXPORT_SAFE_METADATA: '导出安全元数据',
  GENERATE_PLACEHOLDER_TEMPLATE: '生成占位符模板',
  VERIFY_CONNECTION: '只读连通性验证',
  COPY_NACOS_COORDINATES: '复制 Nacos 坐标',
  REVEAL_SECRET: '临时显示凭据',
  COPY_CONNECTION: '复制可连接配置',
  EXPORT_CREDENTIALS: '导出可用凭据',
};

export interface ConnectionAllowedAction {
  action: string;
  label: string;
  carriesCredential: boolean;
  known: boolean;
}

export const connectionAllowedActions = (
  actions: string[] | null | undefined,
): ConnectionAllowedAction[] => (actions || []).map((action) => ({
  action,
  label: ALLOWED_ACTION_LABELS[action] || action,
  carriesCredential: CREDENTIAL_BEARING_ACTIONS.has(action),
  known: Boolean(ALLOWED_ACTION_LABELS[action]),
}));

export const connectionAllowedActionSummary = (
  actions: string[] | null | undefined,
) => {
  const parsed = connectionAllowedActions(actions);
  if (!parsed.length) {
    return '当前来源未授予任何动作';
  }
  const credential = parsed.filter((item) => item.carriesCredential).length;
  return credential
    ? `共 ${parsed.length} 项，其中 ${credential} 项会让真实凭据离开平台`
    : `共 ${parsed.length} 项，都不交付真实凭据`;
};

export const connectionAccessLabel = (
  value: InfrastructureConnectionAccessMode | null | undefined,
) => (value ? ACCESS_LABELS[value] : '待判定');

/**
 * 连通状态的**全量**筛选项（2026-11-19）。
 *
 * 为什么不用后端返回的 `options.connectivityStatuses`：那是"当前数据里出现过的值"，
 * 生产实测这一维只有 `NOT_VERIFIED` 一个桶，于是下拉只有一项——用户想筛「可达」或
 * 「认证失败」根本没有选项，看起来像筛选器坏了。值域应由**枚举**决定，计数按实际数据补。
 */
export const CONNECTIVITY_FILTER_OPTIONS: Array<{ label: string; value: string }> = (
  Object.keys(CONNECTIVITY_LABELS) as InfrastructureConnectionConnectivityStatus[]
).map((value) => ({ label: CONNECTIVITY_LABELS[value], value }));

/** 枚举全量 + 实际计数（没有数据的状态也列出，只是不带数字）。 */
export const connectivityFacetOptions = (counts?: Record<string, number> | null) => (
  CONNECTIVITY_FILTER_OPTIONS.map(({ label, value }) => {
    const count = counts ? counts[value] : undefined;
    return { value, label: typeof count === 'number' ? `${label} (${count})` : label };
  })
);

export const connectionConnectivityLabel = (
  // 参数放宽到 string：工具栏契约把标签函数当作 ConnectionLabelOf（string | null | undefined）使用
  value: string | null | undefined,
) => (value
  ? CONNECTIVITY_LABELS[value as InfrastructureConnectionConnectivityStatus]
  : CONNECTIVITY_LABELS.NOT_VERIFIED);

export const connectionEnvironmentLabel = (value: string | null | undefined) => {
  if (!value) return '待识别环境';
  return ENVIRONMENT_LABELS[value.toLowerCase()] || value.toUpperCase();
};

export const connectionProviderLabel = (value: string | null | undefined) => {
  if (!value) return '待识别 Provider';
  return PROVIDER_LABELS[value] || value;
};

export const connectionArchitectureLabel = (
  value: InfrastructureConnectionArchitectureType | null | undefined,
) => (value ? ARCHITECTURE_LABELS[value] : '待识别架构');

export const connectionExportFormatLabel = (value: string) => (
  EXPORT_FORMAT_LABELS[value] || value
);

// 连接健康域的通用兜底：后端 healthReasonText 为 null（文案查不到=失效，必须可见）时
// 的可执行交代。它不是「前端健康码表」——表已退役，这里只有一句通用话。
export const connectionGenericReasonText =
  '该连接当前无法直接使用，请查看详情中的下一步或联系来源维护人排查';

// Plan2-B1/B2：连接健康域文案的唯一读法，落实「两种 null 分别渲染」——
// ① healthReasonText 有值 → 逐字透出；
// ② healthReasonText == null 且 healthState == HEALTHY → 健康即沉默，返回空串、
//    调用方不渲染任何状态元素（245 行绿点等于零信息量）；
// ③ healthReasonText == null 且 healthState != HEALTHY → 这是「文案查不到」的失效，
//    必须可见：落通用可执行兜底，绝不静默、绝不回落前端健康码表（表已退役；变异钉住）。
// healthState 缺失（旧缓存快照）时退回 B1 语义按 reasonCode 分流。
export const connectionHealthReasonText = (record: {
  healthState?: string | null;
  reasonCode: string | null | undefined;
  healthReasonText?: string | null;
}) => {
  if (record.healthReasonText) return record.healthReasonText;
  if (record.healthState) {
    return record.healthState === 'HEALTHY' ? '' : connectionGenericReasonText;
  }
  if (!record.reasonCode) return '';
  return connectionGenericReasonText;
};

export const connectionReasonText = (reasonCode: string | null | undefined) => {
  if (!reasonCode) return '';
  // 流程域码未收录的新条目：不得把机器码原文倾倒给普通用户（UX-10）；
  // 连接健康域的码一律不查本表（已退役），由 connectionHealthReasonText 走后端文本。
  return FLOW_REASON_TEXT[reasonCode] || '';
};

/** 仅当确实需要精确机器码（流程域审计/诊断）时才取用；健康码的原文走 record.healthReasonCode。 */
export const connectionReasonDetail = (reasonCode: string | null | undefined) => (
  reasonCode && !FLOW_REASON_TEXT[reasonCode] ? reasonCode : ''
);

// D3（spec 决策 6）：WS 动作失败文案映射。信封 error 是机器码闭集（README「WS 协议」），
// 直出会把 PERMISSION_DENIED 这类内部枚举甩给用户；socket 层抛出的中文短语
// （「WebSocket 请求超时」等）本身是人话可直接透出；英文原文/堆栈一律不直出，
// 未收录机器码按「未知状态 + 原始码」呈现（与 L1 结构状态列同一兜底纪律）。
// WS action 可达业务码全集 = 15，与后端 BizException（InfrastructureConnectionCoordinator /
// InfrastructureBatchExportService / InfrastructureConnectionWebSocketHandler）一一对应；
// 后端新增用户可达码时必须同步本表，否则用户只能看到机器码兜底。
// （Registry 的 JOB_TOTAL_INVALID / JOB_LIMIT_INVALID / JOB_RETENTION_INVALID 是宿主配置非法时的
// 运行时守卫码：JOB_LIMIT_INVALID / JOB_RETENTION_INVALID 在 create()/prune() 运行时路径抛出，
// 宿主误配（如 max-jobs=0）时会经信封直达用户落机器码兜底；仅 JOB_TOTAL_INVALID 真用户不可达。
// 正常部署用户不可达，不收。）
const WS_ACTION_ERROR_TEXTS: Record<string, string> = {
  PERMISSION_DENIED: '当前账号无此操作权限，请联系管理员授权',
  SESSION_INVALID: '会话已失效，请回门户重新进入',
  JOB_NOT_FOUND: '任务不存在或已过期',
  JOB_CAPACITY_EXCEEDED: '在途任务过多，请稍后重试',
  REQUEST_ID_REQUIRED: '操作未能完成，请重试；持续失败请联系管理员',
  ACTION_REQUIRED: '操作未能完成，请重试；持续失败请联系管理员',
  ACTION_UNSUPPORTED: '操作未能完成，请重试；持续失败请联系管理员',
  INFRA_REQUEST_FAILED: '操作未能完成，请重试；持续失败请联系管理员',
  JOB_ID_REQUIRED: '操作未能完成，请重试；持续失败请联系管理员',
  // 验证限额不写死数字：上限由宿主 maxSelectedRecords 配置（默认 100，可配 1-1000）。
  VERIFICATION_SELECTION_LIMIT_EXCEEDED: '所选连接超出单次验证数量上限，请减少选择后重试',
  VERIFICATION_SELECTION_NOT_ELIGIBLE: '所选连接均不可验证：需解析成功、快照未过期且类型支持只读验证的连接',
  SNAPSHOT_CHANGED: '连接快照已变化，请基于最新快照重新选择',
  VERIFICATION_NOT_CONFIGURED: '当前环境未开放连接验证能力，请联系管理员',
  VERIFICATION_REQUEST_INVALID: '验证请求无效，请刷新页面后重试',
  // 防御性收录：唯一抛出点在异步 runResourceRefresh 的 catch 内、被转换为进度事件 reasonCode，
  // 永不进信封 error 字段；本表条目防御未来重构，当前经进度事件 reasonCode 透出，不进信封。
  RESOURCE_REFRESH_FAILED: '来源刷新失败，请稍后重试',
};

export function wsActionErrorPresentation(code: string): string {
  const raw = (code || '').trim();
  if (raw && Object.prototype.hasOwnProperty.call(WS_ACTION_ERROR_TEXTS, raw)) {
    return WS_ACTION_ERROR_TEXTS[raw];
  }
  if (raw && /[一-龥]/.test(raw) && raw.length <= 40) {
    return raw;
  }
  if (/^[A-Z0-9_]{3,64}$/.test(raw)) {
    return `操作未能完成（未知状态：${raw}）`;
  }
  return raw ? '操作未能完成，请检查网络后重试' : '操作未能完成，请重试';
}

const PROBE_TIMEOUT_MESSAGE_PATTERN = /^timeout of \d+ms exceeded$/i;

/**
 * 探活失败归因：后端清洗后的 message 直接透出；axios 网络层英文原文（超时/断网）
 * 不是面向用户的文案——超时与断网分档映射为可重试的中文。机器码形状（BizException
 * 的 PERMISSION_DENIED 等 data=null 无 errorCode 场景）走同文件码表映射成中文。
 */
export const redisProbeFailureText = (error: unknown): string => {
  const message = error instanceof Error ? error.message.trim() : '';
  if (PROBE_TIMEOUT_MESSAGE_PATTERN.test(message)) {
    return '探活请求超时，可重试';
  }
  if (!message || isRawNetworkFailureMessage(message)) {
    return '网络异常，探活未完成，可重试';
  }
  if (/^[A-Z0-9_]{3,64}$/.test(message)) {
    return wsActionErrorPresentation(message);
  }
  return message;
};

// 41% of a live snapshot carries no client config, and each of those records ships a
// reasonCode. Hiding the action turns five different next steps -- wait for a source
// grant, run the export preflight, chase an environment owner, ask a config owner for a
// specific field, or accept that the type is not verifiable -- into one silent gap.
// This keeps the record's own reason reachable wherever the action cannot be offered.
export const connectionClientConfigBlockedReason = (record: InfrastructureConnectionVO) => {
  if (record.healthReasonText) return record.healthReasonText;
  if (isWritableSecretUiBlocked(record)) {
    return '生产环境可写连接凭据受安全隔离保护：控制台（含超级管理员）永不展示、复制或导出明文密码，仅允许已登记生产服务器通过受控通道使用';
  }
  const backendReason = connectionHealthReasonText(record);
  if (backendReason) return backendReason;
  if (record.stale) return '快照已过期，刷新来源后才能复制客户端配置';
  if (record.accessMode === 'METADATA_ONLY') {
    return '当前来源仅提供安全元数据，可复制 Nacos 坐标或安全字段辅助排查';
  }
  return '当前连接暂无可复制的客户端配置，可复制安全字段或 Nacos 坐标';
};

// A disabled button dispatches no mouse events, so its tooltip never opens; a copy icon
// that is greyed out by an expired snapshot must therefore carry the reason in the same
// tooltip the enabled action uses, not the plain "复制 xxx" promise.
export const connectionCopyActionHint = (input: {
  formatLabel: string;
  snapshotExpired: boolean;
  otherActionRunning: boolean;
}) => {
  if (input.snapshotExpired) return '连接快照已过期，刷新来源后可复制客户端配置';
  if (input.otherActionRunning) return '另一个凭据操作正在进行，完成后可继续复制';
  return input.formatLabel;
};

// Same problem one level up: the batch bar greys out 只读验证 / 预检并生成 for five very
// different reasons, and a bare disabled primary button reads as “this feature is broken”.
// The reason has to be reachable — and an expired portal session must name the portal
// re-entry, never promise a reconnect that will not happen (the token is already gone).
export const connectionBatchActionBlockedReason = (input: {
  action: 'VERIFY' | 'EXPORT';
  // D1：门户会话失效是最高优先级的阻断事实——token 已清，刷新/重连等一切恢复路径
  // 均必败，禁用理由必须指向回门户重进，而非承诺永不发生的重连。
  sessionExpired: boolean;
  snapshotExpired: boolean;
  socketConnected: boolean;
  longJobActive: boolean;
  hasVerifiableTarget: boolean;
  // 无可验证目标文案的语境：selection=按勾选选择（默认，保持既有调用不变），
  // scope=面板「验证当前筛选/当前页」，single=抽屉单连接。
  // 选择语境的恢复提示（筛选后重新选择）在后两个语境里是误导。
  context?: 'selection' | 'scope' | 'single';
}) => {
  if (input.sessionExpired) return '门户会话已失效，请回到门户重新进入本控制台';
  if (input.snapshotExpired) {
    return input.action === 'VERIFY'
      ? '连接快照已过期，先刷新来源再对所选连接执行只读验证'
      : '连接快照已过期，先刷新来源再预检并生成调试包';
  }
  // 会话有效时的普通断连：socket 按 3s 间隔自动重连，如实说明「中断 + 自动重连」；
  // 会话失效场景已在上面先行拦截，不会到达此承诺。
  if (!input.socketConnected) return '实时通道连接中断，正在自动重连，恢复后可继续该操作';
  if (input.longJobActive) return '已有刷新或验证任务在执行，完成后可继续';
  if (input.action === 'VERIFY' && !input.hasVerifiableTarget) {
    if (input.context === 'single') return '该连接当前不支持只读验证';
    if (input.context === 'scope') return '当前范围内没有可验证的连接';
    return '所选连接都不支持只读验证，可先按“尚未验证”筛选后重新选择';
  }
  return '';
};

// SAFE-07: the platform-side line never varies with the record shape.
const PLATFORM_OBSERVE_ONLY_LINE = '本平台仅观察，不会对该基础设施执行任何写入';

const HANDOFF_PROFILE_LINES: Record<string, string> = {
  TEST_READ_WRITE: '该外部工具凭据具备读写能力（仅测试环境交付）',
  TEST_READ_ONLY: '该外部工具凭据为只读（仅测试环境交付）',
  PROD_OBSERVE_PROVEN: '已验证为只读观察账号',
  PROD_READ_ONLY_ANNOTATED: '该外部工具凭据标注为只读（生产环境交付）',
  WRITABLE_UI_BLOCKED: '生产环境可写连接受安全隔离保护（控制台含超级管理员永不展示明文，仅允许已登记生产服务器通过受控通道使用）',
  NONE: '暂无可交付凭据',
};

export const connectionProfileLines = (record: InfrastructureConnectionVO) => {
  const profile = record.credentialHandoffProfile;
  let handoffLine: string;
  if (profile === 'BLOCKED') {
    handoffLine = `生产凭据已阻断：${connectionHealthReasonText(record)}`;
  } else {
    // Fail closed: unknown or missing profile never invents a handoff promise.
    handoffLine = (profile && HANDOFF_PROFILE_LINES[profile]) || HANDOFF_PROFILE_LINES.NONE;
  }
  return { platformLine: PLATFORM_OBSERVE_ONLY_LINE, handoffLine };
};

export const canBatchExportCredentials = (record: InfrastructureConnectionVO) => (
  record.allowedActions.includes('EXPORT_CREDENTIALS')
  && record.allowedExportFormats.some((format) => format !== 'SAFE_METADATA_JSON')
);

export const canVerifyConnection = (record: InfrastructureConnectionVO) => (
  record.stale !== true
  && record.parseStatus === 'SUCCESS'
  && record.allowedActions.includes('VERIFY_CONNECTION')
);

// 2026-11-14：原为本地枚举（只认 prd/prod/production），与后端 fail-closed 白名单不同向。
// 统一到唯一实现（见 environmentDomains.ts），方向是「白名单之外一律生产」。
export const isProductionEnvironment = (environment: string | null | undefined): boolean => (
  isProductionDomain(environment)
);

// Redis Key 探活入口的产品族门控。当前真实枚举里 Redis 族只有 'REDIS'；
// 前缀匹配让未来的 REDIS_CLUSTER / REDIS_SENTINEL 等族类型无需改入口代码。
export const isRedisFamily = (productType: string | null | undefined) => (
  typeof productType === 'string' && productType.trim().toUpperCase().startsWith('REDIS')
);

export interface RedisKeyProbePresentation {
  conclusion: string;
  reachableText: string;
  /** 单 key 精确探活的命中数：FOUND 为 1，其余恒为 0。 */
  matchedKeys: number;
  /** 直接对齐 antd Alert type（success/info/warning/error）。 */
  tone: 'success' | 'info' | 'warning' | 'error';
}

// 探活结果只输出结论性文案与计数，不包含、也不回显任何 Key 内容（红线 #1）。
// 未知 outcome fail closed：后端先行上线新结论时，通用文案代替机器码倾倒（同 UX-10）。
const REDIS_PROBE_PRESENTATIONS: Record<string, RedisKeyProbePresentation> = {
  FOUND: { conclusion: '连接可达，Key 存在', reachableText: '可达', matchedKeys: 1, tone: 'success' },
  NOT_FOUND: { conclusion: '连接可达，Key 不存在', reachableText: '可达', matchedKeys: 0, tone: 'warning' },
  AUTH_FAILED: { conclusion: '目标认证失败，请核对只读账号状态', reachableText: '认证失败', matchedKeys: 0, tone: 'error' },
  PERMISSION_LIMITED: { conclusion: '目标可连接但凭据缺少探活权限', reachableText: '权限受限', matchedKeys: 0, tone: 'warning' },
  UNREACHABLE: { conclusion: '目标连接不可达，请检查网络与安全组', reachableText: '不可达', matchedKeys: 0, tone: 'error' },
  POLICY_BLOCKED: { conclusion: '该连接不在可探活范围内（仅测试环境支持 Key 探活）', reachableText: '策略阻断', matchedKeys: 0, tone: 'warning' },
  CONNECTION_NOT_FOUND: { conclusion: '连接未解析到可用来源，请先刷新来源', reachableText: '未解析', matchedKeys: 0, tone: 'error' },
};

const REDIS_PROBE_FALLBACK: RedisKeyProbePresentation = {
  conclusion: '探活结果未识别，请稍后重试或联系管理员',
  reachableText: '未知',
  matchedKeys: 0,
  tone: 'info',
};

export const redisKeyProbePresentation = (result: {
  outcome: string | null | undefined;
}): RedisKeyProbePresentation => (
  (result.outcome && REDIS_PROBE_PRESENTATIONS[result.outcome]) || REDIS_PROBE_FALLBACK
);

export const canCopySafeCoordinates = (record: InfrastructureConnectionVO) => (
  record.allowedActions.includes('COPY_NACOS_COORDINATES')
);

export interface PermissionProofBadge {
  label: string;
  tone: 'success' | 'error' | 'warning' | 'default';
  tooltip: string;
}

const PROOF_REUSE_WARNING_THRESHOLD_MS = 2 * 60 * 60 * 1000;

export const permissionProofBadge = (
  proofStatus: string | null | undefined,
  reusableUntil: string | null | undefined,
  nowIso: string,
): PermissionProofBadge => {
  if (proofStatus === 'PROVEN_OBSERVE_ONLY') {
    const untilMs = reusableUntil ? Date.parse(reusableUntil) : Number.NaN;
    const nowMs = Date.parse(nowIso);
    const remainingMs = Number.isFinite(untilMs) && Number.isFinite(nowMs)
      ? untilMs - nowMs : Number.POSITIVE_INFINITY;
    if (Number.isFinite(remainingMs) && remainingMs <= PROOF_REUSE_WARNING_THRESHOLD_MS) {
      const minutes = Math.max(0, Math.round(remainingMs / 60000));
      return {
        label: '只读·即将过期',
        tone: 'warning',
        tooltip: '已验证为只读账号，证明即将过期（剩余 ' + minutes + ' 分钟）',
      };
    }
    return {
      label: '已验证只读',
      tone: 'success',
      tooltip: '已验证为只读账号，凭据交付受保护且安全',
    };
  }
  if (proofStatus === 'PROVEN_READ_WRITE') {
    return {
      label: '检测到写权限',
      tone: 'error',
      tooltip: '该账号被证明具备写权限，生产环境凭据交付被阻断',
    };
  }
  return {
    label: proofStatus === 'UNVERIFIABLE' ? '无法验证' : '尚未验证',
    tone: 'default',
    tooltip: proofStatus === 'UNVERIFIABLE'
      ? '该产品类型暂不支持自动权限验证'
      : '尚未执行权限验证，凭据交付需先验证',
  };
};
