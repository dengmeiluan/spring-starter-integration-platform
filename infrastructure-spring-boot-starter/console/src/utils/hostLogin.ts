/**
 * 会话失效 → 门户登录跳转（2026-12-03）。
 *
 * <p>分工：`index.html` 的内联引导脚本负责**进入页面时**的两件事——消费 quotehub
 * 登录交接（`window.name = quotehub-auth:<token>`）与无 token 的顶层跳登录；
 * 本模块补的是它覆盖不到的另一半：**已在页面内时 token 过期**（HTTP 401 / WS 1008）
 * 原先只显示「会话已失效」横幅，用户必须回 quotehub 重新进入。
 *
 * <p>两条纪律：
 * <ol>
 *   <li><b>60s 防抖</b>：跳出去登录再回来时同一个标签页的 sessionStorage 还在——
 *       若新 token 仍被拒，识别出「刚跳过」而不是立刻再跳，避免跨站死循环；
 *       会话恢复（session 拉取成功）由 store 清防抖位。</li>
 *   <li><b>未识别宿主不跳</b>：本地 dev / 预览 / 非 innodealing 域的通用接入方
 *       没有 quotehub 登录页——返回 null，保留横幅与手动入口。</li>
 * </ol>
 */
const LOGIN_REDIRECT_GUARD_KEY = 'infra-login-redirect-at';
const LOGIN_REDIRECT_GUARD_MS = 60_000;
const QUOTEHUB_LOGIN_ORIGIN = 'https://quotehub.innodealing.com';

/**
 * 纯函数：按宿主域名解析登录地址。infra 独立域名去门户登录；其他 innodealing
 * 子域（quotehub 本体/嵌入路径）用同源 /login；其余返回 null（不跳转）。
 */
export function resolveLoginUrlFor(
  hostname: string,
  origin: string,
  returnUrl: string,
): string | null {
  const host = (hostname || '').toLowerCase();
  if (!host) {
    return null;
  }
  if (host === 'infra.innodealing.com') {
    return `${QUOTEHUB_LOGIN_ORIGIN}/login?redirect=${encodeURIComponent(returnUrl)}`;
  }
  if (host === 'innodealing.com' || host.endsWith('.innodealing.com')) {
    return `${origin}/login?redirect=${encodeURIComponent(returnUrl)}`;
  }
  return null;
}

/** 当前页面的登录地址（不可识别宿主时为 null）。 */
export function resolveLoginUrl(returnUrl: string): string | null {
  if (typeof window === 'undefined') {
    return null;
  }
  return resolveLoginUrlFor(window.location.hostname, window.location.origin, returnUrl);
}

/**
 * 会话失效时跳登录（60s 防抖）。HTTP 401 与 WS 1008 共用 `markSessionExpired`
 * 这一个落点，所以两条路径都从这里走。
 *
 * @return 本次是否真的发起了跳转
 */
export function attemptSessionLoginRedirect(now: number = Date.now()): boolean {
  if (typeof window === 'undefined') {
    return false;
  }
  try {
    const last = Number(window.sessionStorage.getItem(LOGIN_REDIRECT_GUARD_KEY) || 0);
    if (last > 0 && now - last < LOGIN_REDIRECT_GUARD_MS) {
      return false;
    }
  } catch {
    /* sessionStorage 不可用则不设防抖 */
  }
  const url = resolveLoginUrl(window.location.href);
  if (!url) {
    return false;
  }
  try {
    window.sessionStorage.setItem(LOGIN_REDIRECT_GUARD_KEY, String(now));
  } catch {
    /* ignore */
  }
  try {
    (window.top ?? window).location.replace(url);
  } catch {
    window.location.replace(url);
  }
  return true;
}

/** 会话恢复后清防抖位（下次真失效还能立即跳）。 */
export function clearLoginRedirectGuard(): void {
  if (typeof window === 'undefined') {
    return;
  }
  try {
    window.sessionStorage.removeItem(LOGIN_REDIRECT_GUARD_KEY);
  } catch {
    /* ignore */
  }
}
