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
  }
}

/**
 * 推导部署上下文路径：console 静态资源挂在 `<contextPath>/infrastructure-console/` 下，
 * 从 location.pathname 去掉 `/infrastructure-console` 起后缀即后端 contextPath；
 * vite dev（资源挂在根路径）回退 `/quotehub`，与 vite.config 的 dev proxy 约定一致。
 */
export function resolveContextPath(): string {
  if (typeof window === 'undefined') {
    return '/quotehub';
  }
  // 路径段边界匹配（marker 后必须紧跟 `/` 或路径结尾），防止
  // `/foo/infrastructure-consoleBar` 这类同前缀路径被误切。
  const match = /\/infrastructure-console(?=\/|$)/.exec(window.location.pathname);
  if (match) {
    return match.index > 0 ? window.location.pathname.slice(0, match.index) : '';
  }
  return '/quotehub';
}

export function resolveApiBaseUrl(): string {
  const origin = typeof window === 'undefined' ? '' : window.location.origin;
  return `${origin}${resolveContextPath()}/api`;
}

const request = axios.create({
  baseURL: resolveApiBaseUrl(),
  timeout: 15000,
});

request.interceptors.request.use((config) => {
  const token = useAuthStore.getState().token;
  if (token) {
    config.headers.Authorization = `Bearer ${token}`;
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
    const apiError = error instanceof ApiError
      ? error
      : toApiError(
        error.response?.data || { message: error.message || '网络异常' },
        error.response?.status,
      );
    if (error.response?.status === 401 && !error.config?.optionalAuthProbe) {
      // console 无独立登录页（嵌入门户或匿名直达）：置会话失效显式位，
      // 错误由各页面自行呈现，不做 quotehub 的 /login 跳转。
      useAuthStore.getState().markSessionExpired();
    } else if (shouldPresentRequestError(error.config)) {
      // 2026-11-19 R23a：同上，网络层/HTTP 错误的全局兜底也迁 notify 单源。
      notify(apiError.message, { tone: 'warning' });
    }
    return Promise.reject(apiError);
  },
);

export default request;
