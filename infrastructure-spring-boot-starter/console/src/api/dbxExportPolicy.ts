/**
 * DBX 导出授权与 IP 白名单拦截的纯策略判断（零 DOM / 运行时依赖，供 UI 与测试共源执行）。
 *
 * <p>后端 {@code GET /api/infrastructure/connections/dbx-config/authorization} 的口径区分两层：
 * <ul>
 *   <li>顶层 {@code status.ipAllowed}：权威 IP 门禁结果（{@code !guard.isIpAllowlistEnforced() || guard.isIpAllowed(ip)}）；</li>
 *   <li>{@code status.productionExport.ipAllowed}：生产导出开关下的原始 CIDR 匹配结果（当 {@code enabled=false} 且
 *       {@code allowedCidrs=[]} 时恒为 {@code false}，绝不能据此反推「仅测试环境」DBX 导出被 IP 拒绝）。</li>
 * </ul>
 */

export const DBX_EXPORT_IP_DENIED_MESSAGE = '含生产连接的 DBX 导出仅限已登记生产服务器 IP 调用';
export const DBX_EXPORT_IP_DENIED_FALLBACK_SUFFIX = '，可改用「仅测试环境」导出';

export const DBX_IP_DENIED_CODES: ReadonlySet<string> = new Set([
  'DBX_EXPORT_IP_DENIED',
  'PRODUCTION_EXPORT_FORBIDDEN_IP',
  'IP_NOT_ALLOWED',
]);

export interface DbxExportPolicyRequirements {
  enabled: boolean;
  permission: string;
  permissionGranted: boolean;
  ipAllowed: boolean;
  allowedCidrCount: number;
  requireSignature: boolean;
}

export interface DbxExportPolicyStatus {
  allowed: boolean;
  ipAllowed?: boolean;
  reason?: string;
  productionExport?: DbxExportPolicyRequirements;
}

function formatDbxIpDeniedMessage(req?: DbxExportPolicyRequirements | null): string {
  return req && req.enabled && typeof req.allowedCidrCount === 'number'
    ? `${DBX_EXPORT_IP_DENIED_MESSAGE}（已配置 ${req.allowedCidrCount} 个允许网段）`
    : DBX_EXPORT_IP_DENIED_MESSAGE;
}

/**
 * 权威判定当前调用方是否通过 DBX 导出的 IP 白名单门禁。
 *
 * <p>显式 IP 拒绝原因码优先；其次读取顶层 {@code status.ipAllowed}；仅当顶层字段缺失且
 * {@code productionExport.enabled === true} 时回退参考 {@code productionExport.ipAllowed}。
 */
export function resolveDbxAuthorizationIpAllowed(status?: DbxExportPolicyStatus | null): boolean {
  if (!status) {
    return true;
  }
  if (status.reason && DBX_IP_DENIED_CODES.has(status.reason)) {
    return false;
  }
  if (typeof status.ipAllowed === 'boolean') {
    return status.ipAllowed;
  }
  return status.productionExport?.enabled ? status.productionExport.ipAllowed !== false : true;
}

/**
 * 解析 403 错误载荷中的顶层 {@code ipAllowed}：仅采信显式 IP 原因码或响应顶层 {@code inner.ipAllowed}，
 * 绝不把 {@code PRODUCTION_EXPORT_DISABLED} 下 {@code requirements.ipAllowed=false} 误标为 IP 被拒。
 */
export function resolveDbxErrorIpAllowed(code: string, innerIpAllowed: unknown): boolean | undefined {
  if (DBX_IP_DENIED_CODES.has(code)) {
    return false;
  }
  return typeof innerIpAllowed === 'boolean' ? innerIpAllowed : undefined;
}

/** 判断 {@code DbxExportDeniedError} 是否由 IP 白名单门禁触发。 */
export function isDbxExportDeniedByIp(error: {
  code?: string;
  ipAllowed?: boolean;
}): boolean {
  return Boolean(error.code && DBX_IP_DENIED_CODES.has(error.code)) || error.ipAllowed === false;
}

/**
 * 口径 1：仅含生产连接的 {@code scope='all'} 受生产服务器 IP 白名单限制；
 * {@code scope='non-production'} 始终对办公网有权限研发放行，绝不因 {@code !ipAllowed} 拦截。
 */
export function isDbxScopeBlockedByIp(
  scope: 'all' | 'non-production',
  ipAllowed: boolean,
): boolean {
  return scope === 'all' && !ipAllowed;
}

/** 生成 DBX 导出被 IP 白名单拦截时的可执行提示文案（scope='all' 时指引改用「仅测试环境」）。 */
export function formatDbxIpDeniedNotice(
  scope: 'all' | 'non-production',
  errorMessage?: string | null,
): string {
  const base = errorMessage && errorMessage.includes('IP')
    ? errorMessage.trim()
    : DBX_EXPORT_IP_DENIED_MESSAGE;
  if (scope === 'all' && !base.includes('仅测试环境')) {
    return `${base}${DBX_EXPORT_IP_DENIED_FALLBACK_SUFFIX}`;
  }
  return base;
}

/** 把「缺哪一层」翻成人话（优先识别顶层 IP 拒绝，再判 enabled → permissionGranted → 生产 IP → 签名）。 */
export function dbxRequirementMessage(status: DbxExportPolicyStatus): string {
  const req = status.productionExport;
  if (
    status.ipAllowed === false
    || status.reason === 'DBX_EXPORT_IP_DENIED'
    || status.reason === 'IP_NOT_ALLOWED'
  ) {
    return formatDbxIpDeniedMessage(req);
  }
  if (!req) {
    return status.reason === 'PRODUCTION_EXPORT_FORBIDDEN_IP'
      ? DBX_EXPORT_IP_DENIED_MESSAGE
      : (status.reason || 'DBX 导出被拒绝');
  }
  if (!req.enabled) {
    return '宿主未开启生产导出（infrastructure.connection-export.enabled=false）';
  }
  if (!req.permissionGranted) {
    return `缺少超级管理员权限 ${req.permission}`;
  }
  if (!req.ipAllowed || status.reason === 'PRODUCTION_EXPORT_FORBIDDEN_IP') {
    return formatDbxIpDeniedMessage(req);
  }
  if (req.requireSignature) {
    return '该环境要求机器签名：请用登记的私钥签名，或让超管在允许网段导出';
  }
  return `生产导出被拒绝（原因码 ${status.reason || 'UNKNOWN'}）`;
}
