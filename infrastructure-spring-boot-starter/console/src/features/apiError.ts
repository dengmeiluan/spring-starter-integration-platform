/**
 * API 错误语义识别（2026-12-02 合并重复实现）。
 *
 * <p>配置中心与接入治理（MCP）此前各写一份逐行同构的 403/404 识别：
 * 宿主可能把 Spring Security 的 AccessDenied 包成 **HTTP 200 + {"code":500,
 * "message":"Access is denied"}**（2026-11-17 生产实测 quotehub），只按状态码
 * 分流会把「没权限」显示成网络异常；404 则代表宿主开关未开（重试/授权都无用）。
 * 用户令「多套相同职责组件必须合并单一组件」，故收成唯一实现。</p>
 */
export function isPermissionDenied(error: unknown): boolean {
  const e = error as { httpStatus?: number; message?: string } | null;
  if (e?.httpStatus === 403) {
    return true;
  }
  return /access is denied|无权限|没有权限|禁止访问|forbidden/i.test(String(e?.message ?? ''));
}

/** 404 = 宿主配置未启用该能力（Controller 根本没注册）——重试与授权都无用。 */
export function isFeatureDisabled(error: unknown): boolean {
  return (error as { httpStatus?: number } | null)?.httpStatus === 404;
}
