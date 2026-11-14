interface ApiErrorResultLike {
  message?: unknown;
  data?: unknown;
}

interface RequestErrorPresentationConfig {
  optionalAuthProbe?: boolean;
  suppressGlobalError?: boolean;
}

const DOMAIN_CODE_PATTERN = /^[A-Z][A-Z0-9_]{1,63}$/;
const UNSAFE_MESSAGE_PATTERN = /(?:pass(?:word|wd)?|secret|token|credential|access.?key)\s*[:=]|https?:\/\//i;

export class ApiError extends Error {
  readonly domainCode?: string;
  readonly httpStatus?: number;

  constructor(message: string, domainCode?: string, httpStatus?: number) {
    super(message);
    this.name = 'ApiError';
    this.domainCode = domainCode;
    this.httpStatus = httpStatus;
  }

  toJSON() {
    return {
      name: this.name,
      message: this.message,
      domainCode: this.domainCode,
      httpStatus: this.httpStatus,
    };
  }
}

export function shouldPresentRequestError(config?: RequestErrorPresentationConfig) {
  return !config?.optionalAuthProbe && !config?.suppressGlobalError;
}

export function toApiError(result: ApiErrorResultLike | null | undefined, httpStatus?: number) {
  const message = safeMessage(result?.message);
  const domainCode = safeDomainCode(result?.data);
  const status = Number.isInteger(httpStatus) && (httpStatus as number) >= 100
    && (httpStatus as number) <= 599 ? httpStatus : undefined;
  return new ApiError(message, domainCode, status);
}

function safeMessage(value: unknown) {
  if (typeof value !== 'string') {
    return '请求失败';
  }
  const normalized = value.trim();
  if (!normalized || normalized.length > 300 || /[\r\n]/.test(normalized)
      || UNSAFE_MESSAGE_PATTERN.test(normalized)) {
    return '请求失败';
  }
  return normalized;
}

function safeDomainCode(data: unknown) {
  if (!data || typeof data !== 'object') {
    return undefined;
  }
  const errorCode = (data as { errorCode?: unknown }).errorCode;
  return typeof errorCode === 'string' && DOMAIN_CODE_PATTERN.test(errorCode)
    ? errorCode : undefined;
}

const RAW_NETWORK_MESSAGE_PATTERN = /^(timeout of \d+ms exceeded|Network Error|Failed to fetch|Load failed|Request failed with status code \d+)$/i;

/**
 * axios 网络层英文原文（超时/断网）未经后端清洗却能通过 safeMessage（不含敏感词），
 * 不是面向用户的归因文案；命中时调用方必须替换为场景化中文文案。
 */
export const isRawNetworkFailureMessage = (message: string): boolean => (
  RAW_NETWORK_MESSAGE_PATTERN.test(message.trim())
);
