/**
 * 会话失效 → 宿主门户登录跳转（可配置、默认关闭）。
 *
 * <p>分工：`index.html` 的内联引导脚本负责**进入页面时**的两件事——消费宿主
 * 登录交接（`window.name = infra-auth:<token>`）与配置了宿主登录入口时的顶层跳登录；
 * 本模块补的是它覆盖不到的另一半：**已在页面内时 token 过期**（HTTP 401 / WS 1008）
 * 时按宿主显式注入的登录入口跳转（`window.__INFRA_HOST_LOGIN_URL__` 或
 * `<meta name="infra-host-login-url" content="...">`）。
 *
 * <p>两条纪律：
 * <ol>
 *   <li><b>60s 防抖</b>：跳出去登录再回来时同一个标签页的 sessionStorage 还在——
 *       若新 token 仍被拒，识别出「刚跳过」而不是立刻再跳，避免跨站死循环；
 *       会话恢复（session 拉取成功）由 store 清防抖位。</li>
 *   <li><b>未配置宿主不跳</b>：本地 dev / 演示站 / 未声明登录地址的通用接入方
 *       返回 null，保留会话失效横幅与手动入口，绝不劫持外部域名。</li>
 * </ol>
 */
const LOGIN_REDIRECT_GUARD_KEY = 'infra-login-redirect-at';
const LOGIN_REDIRECT_GUARD_MS = 60_000;

declare global {
  interface Window {
    __INFRA_HOST_LOGIN_URL__?: string;
  }
}

/** 从宿主注入全局变量或 meta 标签读取登录入口地址（仅接受 http/https）。 */
export function readConfiguredLoginUrl(): string | null {
  if (typeof window === 'undefined') {
    return null;
  }
  const fromGlobal = typeof window.__INFRA_HOST_LOGIN_URL__ === 'string'
    ? window.__INFRA_HOST_LOGIN_URL__.trim()
    : '';
  if (/^https?:\/\//i.test(fromGlobal)) {
    return fromGlobal;
  }
  if (typeof document !== 'undefined') {
    const meta = document.querySelector<HTMLMetaElement>('meta[name="infra-host-login-url"]');
    const fromMeta = meta?.content?.trim() || '';
    if (/^https?:\/\//i.test(fromMeta)) {
      return fromMeta;
    }
  }
  return null;
}

/**
 * 纯函数：按宿主配置的登录地址拼装回跳 URL；未配置或协议非法时返回 null（不跳转）。
 *
 * @param hostname 当前页面 hostname
 * @param _origin 当前页面 origin（保留签名用于扩展）
 * @param returnUrl 登录后回跳地址
 * @param configuredLoginUrl 宿主显式配置的登录入口（如 https://portal.example.com/login）
 */
export function resolveLoginUrlFor(
  hostname: string,
  _origin: string,
  returnUrl: string,
  configuredLoginUrl?: string | null,
): string | null {
  const host = (hostname || '').trim().toLowerCase();
  const base = (configuredLoginUrl || '').trim();
  if (!host || !/^https?:\/\//i.test(base)) {
    return null;
  }
  const sep = base.includes('?') ? '&' : '?';
  return `${base}${sep}redirect=${encodeURIComponent(returnUrl)}`;
}

/** 当前页面的登录地址（宿主未配置登录入口时为 null）。 */
export function resolveLoginUrl(returnUrl: string): string | null {
  if (typeof window === 'undefined') {
    return null;
  }
  return resolveLoginUrlFor(
    window.location.hostname,
    window.location.origin,
    returnUrl,
    readConfiguredLoginUrl(),
  );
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
