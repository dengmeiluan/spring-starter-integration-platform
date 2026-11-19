import { ApiError } from '../api/apiError';
import { describeFailure } from './failureHints';

/**
 * 把任意请求错误压成一句可展示的原因（域码 + HTTP 码优先，其次原始 message）。
 *
 * <h3>为什么需要这个</h3>
 * 2026-11-18 实测：资源中心的「目录统计」接口偶发失败，界面只写
 * 「目录统计加载失败，点击重试」——用户与排障者都分不清是超时、无权限、
 * 功能未启用，还是数据面 5xx，只能反复点。同一天在连接中心/配置中心的列表失败态里
 * 也是同类泛化文案（「请求失败或超时」）。
 *
 * <p>判据顺序：
 * 1. `ApiError.domainCode` —— 后端给的语义（如 `DATA_PLANE_TIMEOUT` / `FORBIDDEN`）；
 * 2. `ApiError.httpStatus` —— 区分网关层（502/504）与业务层（4xx/5xx）；
 * 3. 两者都没有 = **网络层失败**（断网/被拦截/CORS/DNS），此时原始 message 才是有用信息
 *    （实测被 CDP 拦截时是 `Network Error`），不能只回一句「未提供错误码」。
 */
export function requestFailureReason(error: unknown): string {
  if (error instanceof ApiError) {
    // 2026-11-19：组合逻辑下沉到 failureHints.describeFailure（纯函数、可单测）：
    // 提示在前、技术细节在括号里——用户先看到能行动的话，工程师仍能看到码。
    return describeFailure({
      domainCode: error.domainCode,
      httpStatus: error.httpStatus,
      fallback: error.message ? error.message.slice(0, 80) : undefined,
    });
  }
  if (error instanceof Error && error.message) {
    return error.message.slice(0, 80);
  }
  return '未提供错误信息';
}
