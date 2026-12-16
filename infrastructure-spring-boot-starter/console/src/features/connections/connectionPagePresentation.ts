import type { InfrastructureConnectionQuery } from '../../api/infrastructure';
import type { InfrastructureConnectionVO, InfrastructureExportPreflightCategory } from '../../api/infrastructure';

/**
 * 连接中心页的纯展示助手（无 React / 无跨模块运行时依赖，仅类型）。
 * 从 ConnectionsPage 下沉——Phase C 逐页拆分的连接侧第一步，便于单测与复用。
 */
export const SECRET_FIELD_PATTERN = /(pass(word|wd)?|secret|token|credential|private.?key)/i;
export const MASK_PATTERN = /^(?:\*+|\u2022+)$/;

export const PROGRESS_STAGE_LABELS: Record<string, string> = {
  DISCOVER_SOURCES: '发现来源',
  LOAD_COORDINATES: '加载坐标',
  READ_CONTENT: '读取配置',
  PARSE_AND_CLASSIFY: '解析分类',
  BUILD_SNAPSHOT: '发布快照',
  VERIFY: '只读验证',
};

export const PREFLIGHT_CATEGORIES: InfrastructureExportPreflightCategory[] = [
  'EXPORTABLE',
  'METADATA_ONLY',
  'PRODUCTION_READ_ONLY_CONFIRMATION_REQUIRED',
  'FORMAT_UNSUPPORTED',
  'PARSE_FAILED',
  'PERMISSION_DENIED',
  'SNAPSHOT_CHANGED',
];

export const PREFLIGHT_CATEGORY_LABELS: Record<InfrastructureExportPreflightCategory, string> = {
  EXPORTABLE: '可导出',
  METADATA_ONLY: '仅安全元数据',
  PRODUCTION_READ_ONLY_CONFIRMATION_REQUIRED: '生产只读待确认',
  FORMAT_UNSUPPORTED: '格式不支持',
  PARSE_FAILED: '解析失败',
  PERMISSION_DENIED: '权限不足',
  SNAPSHOT_CHANGED: '快照已变化',
};

// 2026-11-21 视觉小刀：option 补原生 title（=label 全值）——工具栏窄下拉里被截断的
// 长标签（产品名/实例名）悬停可看全；在 helper 内加，调用方零改。
export const selectOptions = <T extends string,>(
  // values 可能为空（首载/筛选未选）：调用方（工具栏契约）按 string[] | undefined 传
  values: T[] | undefined,
  labeler: (value: T) => string = (value) => value,
) => (
  (values ?? []).map((value) => {
    const label = labeler(value);
    return { label, value, title: label };
  })
);

// facets 计数下拉：有服务端计数时显示「label (N)」，无计数（首载/请求失败）回退 options 枚举。
export const facetSelectOptions = (
  counts: Record<string, number> | undefined,
  values: string[] | undefined,
  labeler: (value: string) => string = (value) => value,
) => (counts
  ? Object.keys(counts).map((value) => {
    const label = `${labeler(value)} (${counts[value].toLocaleString()})`;
    return { label, value, title: label };
  })
  : selectOptions(values, labeler));

export { displayValue } from '../../utils/emptyValue.ts';

export function revealLabel(field: string) {
  if (field === 'ro_passwd') return '显示只读密码';
  if (field === 'password') return '显示密码';
  if (field === 'apiKey') return '显示 API Key';
  if (field === 'secretKey') return '显示 Secret Key';
  if (field === 'token') return '显示 Token';
  return `显示 ${field}`;
}

export function copyLabel(format: string) {
  if (format === 'READ_ONLY_PROPERTIES') return '复制只读 Properties';
  if (format === 'READ_WRITE_PROPERTIES') return '复制读写 Properties';
  if (format === 'USERNAME_PASSWORD') return '复制账号密码';
  if (format === 'CONNECTION_URL') return '复制连接地址';
  if (format === 'CONNECTION_PROPERTIES') return '复制连接配置';
  if (format === 'CLIENT_PROPERTIES') return '复制客户端配置';
  if (format === 'PASSWORD' || format === 'SASL_PASSWORD') return '复制密码';
  if (format === 'API_KEY') return '复制 API Key';
  if (format === 'SECRET_KEY') return '复制 Secret Key';
  return `复制 ${format}`;
}

export const statusColor = (value: string) => {
  if (value === 'SUCCESS') return 'success';
  if (value === 'METADATA_ONLY') return 'processing';
  if (value === 'ERROR') return 'warning';
  return 'default';
};

export const secretStateColor = (value: string) => {
  if (value === 'AVAILABLE') return 'success';
  if (value === 'MISSING' || value === 'ENCRYPTED') return 'warning';
  return 'default';
};

export const statusAlertType = (value: string): 'success' | 'info' | 'warning' => {
  if (value === 'SUCCESS') return 'success';
  if (value === 'METADATA_ONLY') return 'info';
  return 'warning';
};

export const connectivityColor = (value: string) => {
  if (value === 'REACHABLE') return 'success';
  if (value === 'VERIFYING') return 'processing';
  if (['AUTH_FAILED', 'UNREACHABLE'].includes(value)) return 'error';
  if (['PERMISSION_LIMITED', 'POLICY_BLOCKED'].includes(value)) return 'warning';
  return 'default';
};

/**
 * 连通性状态的**语义色调**（2026-11-14 v3）。
 *
 * `connectivityColor` 返回的是 **antd 预设色名**，用它渲染 `<Tag color=...>` 会走
 * antd 调色板：背景是主色 10% 透明、文字是主色深 6 档，两者叠出的真实对比度
 * 实测只有 2.68:1（success）/ 3.45:1（warning），低于 WCAG AA 的 4.5:1。
 *
 * 本函数返回 `SemanticTag` 认识的色调名，色值由自研 CSS 决定（不透明淡底，
 * 实测 success 4.90:1 / warning 5.43:1 / error 6.15:1 / info 5.59:1）。
 *
 * 保留 `connectivityColor` 是因为另有消费点（非 Tag 场景）仍需 antd 色名。
 */
export const connectivityTone = (value: string): 'success' | 'warning' | 'error' | 'info' | 'neutral' => {
  if (value === 'REACHABLE') return 'success';
  if (value === 'VERIFYING') return 'info';
  if (['AUTH_FAILED', 'UNREACHABLE'].includes(value)) return 'error';
  if (['PERMISSION_LIMITED', 'POLICY_BLOCKED'].includes(value)) return 'warning';
  return 'neutral';
};

export const accessColor = (value: string) => {
  if (value === 'READ_WRITE') return 'processing';
  if (value === 'READ_ONLY') return 'success';
  if (value === 'QUERY_ONLY') return 'cyan';
  if (value === 'RESTRICTED') return 'warning';
  return 'default';
};

export const credentialStatusColor = (value: string) => {
  if (value === 'ACTIONABLE') return 'success';
  if (value === 'ANONYMOUS') return 'success';
  if (value === 'PENDING_PROOF') return 'processing';
  if (value === 'POLICY_BLOCKED' || value === 'UNRESOLVED') return 'warning';
  if (value === 'STALE') return 'warning';
  if (value === 'EXTERNAL') return 'default';
  return 'default';
};

// ── 语义色调版本（2026-11-15）────────────────────────────────────────────
//
// 上面那几个函数返回 **antd 预设色名**，用于 `<Tag color=...>` 时会走 antd 调色板：
// 背景是 `-filled` 变体叠出的浑浊灰（实测 `rgb(175,186,179)`），配深色文字后
// 对比度只有 **2.68:1 / 3.45:1**——低于 WCAG AA 的 4.5:1。
//
// 下面三个函数返回 `SemanticTag` 认识的色调名，色值由自研不透明淡底决定。
// **新代码一律用这三个；上面那组只保留给非 Tag 场景（如 Alert type 映射）。**

/** 凭据状态 → 语义色调（凭据列徽标用）。 */
export const credentialStatusTone = (
  value: string,
): 'success' | 'warning' | 'error' | 'info' | 'neutral' => {
  if (value === 'ACTIONABLE' || value === 'ANONYMOUS') return 'success';
  if (value === 'PENDING_PROOF') return 'info';
  if (value === 'POLICY_BLOCKED' || value === 'UNRESOLVED' || value === 'STALE') return 'warning';
  return 'neutral';
};

/** 许可模式 → 语义色调（读写/只读/只查询/受限）。 */
export const accessTone = (value: string): 'success' | 'warning' | 'error' | 'info' | 'neutral' => {
  if (value === 'READ_ONLY') return 'success';
  if (value === 'QUERY_ONLY') return 'info';
  if (value === 'READ_WRITE') return 'warning'; // 读写值得注意：基础设施连接默认应只读
  if (value === 'RESTRICTED') return 'warning';
  return 'neutral';
};

/** 通用状态 → 语义色调（来源解析状态、快照状态）。 */
export const statusTone = (value: string): 'success' | 'warning' | 'error' | 'info' | 'neutral' => {
  if (value === 'SUCCESS') return 'success';
  if (value === 'METADATA_ONLY') return 'info';
  if (value === 'ERROR') return 'warning';
  return 'neutral';
};

// ── 分类色（2026-11-19 刀1「克制的多彩」）────────────────────────────────
//
// 与上面语义色调的分工：语义五档回答「状态好不好」，分类色三档回答「这是哪家产品」
// ——产品族标签用它扫一眼分清（对标 ES pill 分类色档，裁到本仓克制三族）。
// 映射规则 = **族名 hash 到三族之一**（同值恒同色，纯函数无随机、跨会话稳定）；
// 枚举外的新产品值不需要登记就自动落进某一族。⚠ 分类色不参与状态语义：
// 「生产」相关标签（EnvTag/生产徽标）不经过本函数——生产红线仍由 warning 琥珀独占。
// 取值注意：这里不能写 `Record<string, 'cyan'>` 形态的字面量映射（antd 预设色名
// 守卫会判死），一律经 PRODUCT_FAMILY_TONES 数组下标取值。
const PRODUCT_FAMILY_TONES = ['cyan', 'violet', 'purple'] as const;

/** 产品族分类色档（cyan / violet / purple / neutral）。 */
export type ProductFamilyTone = (typeof PRODUCT_FAMILY_TONES)[number] | 'neutral';

const stableHash = (value: string): number => {
  let hash = 0;
  for (let index = 0; index < value.length; index += 1) {
    hash = (hash * 31 + value.charCodeAt(index)) >>> 0;
  }
  return hash;
};

/** 产品类型 → 分类色档：同值恒同色；空值/UNKNOWN 回 neutral（未识别不占分类色）。 */
export const productFamilyTone = (productType: string | null | undefined): ProductFamilyTone => {
  const key = (productType ?? '').trim().toUpperCase();
  if (!key || key === 'UNKNOWN') return 'neutral';
  return PRODUCT_FAMILY_TONES[stableHash(key) % PRODUCT_FAMILY_TONES.length];
};

// 只读验证的失败终态（行内诊断展开、「查看失败」筛选与失败计数共用同一口径）。
export const VERIFICATION_FAILED_CONNECTIVITY_STATUSES = ['AUTH_FAILED', 'UNREACHABLE'];

// 213 批：antd 表格注入列宽（rowSelection columnWidth=44 + expandable 展开图标列 antd6 默认 48）。
/* 2026-12-01：实测 rowSelection=44+8 内衬 =52、expand=44 → 96；旧值 92 少算 4px，
   填充列（连接名）多吃 4px 导致整表恒溢出、操作列右缘被裁 4px（截图实报）。 */
export const ANT_TABLE_INJECTED_COLUMN_WIDTH = 52 + 44;

export const queryFingerprint = (query: InfrastructureConnectionQuery) => JSON.stringify(query);

// 214 批审计#13b：结构化分布（前 3 + 其余合并）——供堆叠条编码占比。
export const distributionSegments = (
  records: InfrastructureConnectionVO[],
  valueOf: (record: InfrastructureConnectionVO) => string,
): Array<{ label: string; count: number }> => {
  const counts = new Map<string, number>();
  records.forEach((record) => {
    const value = valueOf(record);
    counts.set(value, (counts.get(value) || 0) + 1);
  });
  const entries = Array.from(counts.entries()).sort((left, right) => right[1] - left[1]);
  if (entries.length <= 3) {
    return entries.map(([label, count]) => ({ label, count }));
  }
  const top = entries.slice(0, 3).map(([label, count]) => ({ label, count }));
  const restCount = entries.slice(3).reduce((sum, [, count]) => sum + count, 0);
  return [...top, { label: '其他', count: restCount }];
};

export function createExportRequestId() {
  return typeof crypto.randomUUID === 'function'
    ? crypto.randomUUID()
    : `infra-export-${Date.now()}-${Math.random().toString(16).slice(2)}`;
}
