import axios from 'axios';
import { notify } from '../components/NoticeHost';
import { useAuthStore } from '../store/auth';
import type { ApiResult } from '../types';
import { ApiError, shouldPresentRequestError, toApiError } from './apiError';

export { ApiError, toApiError } from './apiError';

declare module 'axios' {
  interface AxiosRequestConfig {
    optionalAuthProbe?: boolean;
    suppressGlobalError?: boolean;
    /**
     * 2026-11-21 K2F：opt-in 透传完整 AxiosResponse（不解 `{code,data}` 信封）。
     * 只为「响应头里有解包拿不到的信息」的调用面存在——配置中心 GET /config 的
     * ETag 乐观锁头。默认关闭，所有既有调用行为零变化；开启后信封解包/错误归一
     * 由调用方本地完成（见 api/configCenter.getConfigContent）。
     */
    rawResponse?: boolean;
    /**
     * 2026-11-25：POST 形态的**只读**查询（列表/检索因筛选维度超 URL 长度改用 body）。
     * 置 true 表示「按读请求对待」，未显式给 signal 时挂到导航中断——换页即断。
     * 写请求绝不可置此标记（写的结果不确定，不能替用户吞掉）。
     */
    readOnlyPost?: boolean;
  }
}

/**
 * 推导部署上下文路径：console 静态资源挂在 `{ctx}/console/` 下，
 * 从 location.pathname 去掉 `/console` 起后缀即后端上下文（部署为 `/quotehub/infra`）。
 */
export function resolveContextPath(): string {
  if (typeof window === 'undefined') {
    return '/quotehub/infra';
  }
  const match = /\/console(?=\/|$)/.exec(window.location.pathname);
  if (match) {
    return match.index > 0 ? window.location.pathname.slice(0, match.index) : '';
  }
  return '/quotehub/infra';
}

export function resolveApiBaseUrl(): string {
  const origin = typeof window === 'undefined' ? '' : window.location.origin;
  return `${origin}${resolveContextPath()}/api`;
}

/**
 * 请求预算分三层（2026-11-23 v3.3，与 MCP 面同口径）：
 * <ol>
 *   <li><b>交互读 15s</b>：列表/详情等交互面，超过即在 UI 上给明确失败（用户不会等更久）；</li>
 *   <li><b>长任务 180s</b>：导出、批量、全量重扫等显式长任务——用 {@link LONG_TASK_CONFIG}
 *       覆盖。此前导出写死 60s：大批量导出会被**静默掐断**，用户看到「导出失败」却不知
 *       是超时（真实踩点）。</li>
 *   <li><b>全部可取消</b>：长任务调用方传 {@code signal}（AbortController），页面切走/用户
 *       点取消即中断；不传也不会无限挂——到 180s 必断。</li>
 * </ol>
 * 与 MCP 面的 3 分钟硬上限同值，避免「页面还在转圈、MCP 已掐断」两套真相。
 */
export const INTERACTIVE_TIMEOUT_MS = 15_000;
export const LONG_TASK_TIMEOUT_MS = 180_000;

/** 长任务请求配置：180s 预算（配合调用方 signal 使用）。 */
export const LONG_TASK_CONFIG = { timeout: LONG_TASK_TIMEOUT_MS } as const;

/**
 * 全站请求超时硬上限（180s）：任何请求传入 0（axios 无限等待）、NaN/Infinity 或
 * 超出 180s 的超时值都会被钳制到 {@link LONG_TASK_TIMEOUT_MS}；缺省回退交互预算 15s。
 */
export function clampRequestTimeout(timeout?: number): number {
  if (timeout === undefined) {
    return INTERACTIVE_TIMEOUT_MS;
  }
  if (!Number.isFinite(timeout) || timeout <= 0 || timeout > LONG_TASK_TIMEOUT_MS) {
    return LONG_TASK_TIMEOUT_MS;
  }
  return timeout;
}

const request = axios.create({
  baseURL: resolveApiBaseUrl(),
  timeout: INTERACTIVE_TIMEOUT_MS,
});

/*
 * 换页即中断在飞读请求（2026-11-24）：用户要求「页面所有请求都能取消」。
 * 写请求不自动掐（结果不确定，不能替用户吞一次写）；读请求没有调用方 signal 时
 * 挂到本导航周期上，hashchange/popstate 一换页就 abort——旧页面的数据不会回写，
 * 长导出也不会在后台空耗连接。取消错误在拦截器里静默，不弹「已取消」。
 */
let navigationAbort = new AbortController();
/**
 * 只有**真正换页**才轮换。
 *
 * <p>踩过的坑（2026-11-24 宿主会话闸门实测）：首屏加载时壳会把 hash 从空补成
 * `#\/connections` 之类，`hashchange` 照样触发——若无脑轮换，首屏自己的 session/
 * 列表请求立刻被掐掉，页面落到「会话或权限状态不可用」，看起来像鉴权坏了。
 * 判据：记录上一次导航键（pathname + search + hash），键真的变了才轮换。
 */
let navigationKey = typeof window === 'undefined' ? '' : window.location.pathname + window.location.search + window.location.hash;
const rotateNavigationAbort = () => {
  const nextKey = window.location.pathname + window.location.search + window.location.hash;
  if (nextKey === navigationKey) {
    return;
  }
  navigationKey = nextKey;
  navigationAbort.abort();
  navigationAbort = new AbortController();
};
if (typeof window !== 'undefined') {
  window.addEventListener('hashchange', rotateNavigationAbort);
  window.addEventListener('popstate', rotateNavigationAbort);
}

/** 裸 axios 调用（附件下载等绕开 request 实例的）也要吃到「换页即断」。 */
export function currentNavigationSignal(): AbortSignal {
  return navigationAbort.signal;
}

request.interceptors.request.use((config) => {
  const token = useAuthStore.getState().token;
  if (token) {
    config.headers.Authorization = `Bearer ${token}`;
  }
  config.timeout = clampRequestTimeout(config.timeout);
  // 读查询有 GET 与 POST 双轨：`/connections` 与 `/resource-locator/search` 因筛选
  // 维度×值集合会超 URL 长度而改用 POST body，语义仍是**纯读**。只给 GET 挂导航
  // 中断会让这两条最重的列表查询在换页后继续跑（用户要求「页面所有请求都能取消」）。
  // 用显式 `readOnlyPost: true` opt-in，避免把写请求也挂上「换页即断」——写的结果
  // 不确定，不能替用户吞掉。
  const method = (config.method ?? 'get').toLowerCase();
  const cancelableRead = method === 'get' || (config as { readOnlyPost?: boolean }).readOnlyPost === true;
  if (!config.signal && cancelableRead) {
    config.signal = navigationAbort.signal;
  }
  return config;
});

request.interceptors.response.use(
  (response): any => {
    // K2F rawResponse：透传完整响应（调用方需要响应头，如 GET /config 的 ETag）。
    // 放在最前——信封判定/解包都只服务解包型调用，对 raw 型没有意义。
    if (response.config?.rawResponse) {
      return response;
    }
    // 拦截器只对 **JSON 信封**（{code, data}）负责。CSV / 附件 / 纯文本必须原样返回：
    // 否则 `result.code` 是 undefined，会被当成失败响应 reject 掉——
    // 2026-11-18 实测：留档导出接口 200 + text/csv，前端却报「导出失败」，
    // 因为信封判定把它当成了 `code !== 200`。
    const contentType = String(response.headers?.['content-type'] ?? '');
    if (contentType.includes('text/html') && response.config?.responseType !== 'blob') {
      return Promise.reject(toApiError({ message: '接口返回了非预期的 HTML 响应' }, response.status));
    }
    const isJsonEnvelope = contentType.includes('application/json') || contentType.includes('+json');
    if (!isJsonEnvelope) {
      return response.data;
    }
    const result = response.data as ApiResult<unknown>;
    if (result.code !== 200) {
      const apiError = toApiError(result, response.status);
      if (shouldPresentRequestError(response.config)) {
        // 2026-11-19 R23a：全局兜底错误迁 notify 单源（antd 静态 message 无 App
        // 上下文时静默不显示，是既知坑）；tone 无 error 档，落最近警示档 warning。
        notify(apiError.message, { tone: 'warning' });
      }
      return Promise.reject(apiError);
    }
    return result.data;
  },
  (error) => {
    // 超时必须与「网络异常」区分：ECONNABORTED 是 axios 的超时码。用户看到「操作超时」
    // 才知道该缩范围/稍后重试，而不是去查网络。
    const timedOut = error?.code === 'ECONNABORTED';
    const cancelled = error?.code === 'ERR_CANCELED' || error?.name === 'CanceledError';
    const apiError = error instanceof ApiError
      ? error
      : toApiError(
        error.response?.data || {
          message: cancelled ? '已取消'
            : timedOut ? '操作超时（服务端仍在处理，可稍后重试或缩小范围）'
              : (error.message || '网络异常'),
        },
        error.response?.status,
      );
    if (cancelled) {
      apiError.cancelled = true;
    }
    if (error.response?.status === 401 && !error.config?.optionalAuthProbe) {
      // console 无独立登录页：置失效位；跳转门户登录由 markSessionExpired 统一触发
      // （quotehub /login?redirect=，60s 防抖；不可识别宿主只留横幅）。
      useAuthStore.getState().markSessionExpired();
    } else if (!cancelled && shouldPresentRequestError(error.config)) {
      // 2026-11-19 R23a：同上，网络层/HTTP 错误的全局兜底也迁 notify 单源。
      // 取消是用户/导航的选择，不是错误——静默（2026-11-24：换页中断读请求后
      // 每页都会弹一条「已取消」，比不取消更吵）。
      notify(apiError.message, { tone: 'warning' });
    }
    return Promise.reject(apiError);
  },
);

export default request;
