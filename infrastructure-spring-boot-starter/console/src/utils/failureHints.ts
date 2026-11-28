/**
 * 失败原因 → 可操作提示（2026-11-19）。
 *
 * <h3>为什么需要</h3>
 * 后端返回的是**结构化域码**（`DATA_STORE_UNAVAILABLE`、`SOURCE_TIMEOUT`…），
 * 而 `requestFailureReason` 原来把码直接拼给用户：
 * `连接列表加载失败（DATA_STORE_UNAVAILABLE · HTTP 503）`。
 * 码对排查有用，但对用户是噪音——**它说明发生了什么，不说明该做什么**。
 *
 * <h3>设计取舍</h3>
 * - 提示在前、技术细节在括号里：用户先看到能行动的话，工程师仍能看到码与 HTTP 状态；
 * - 映射表只收**已确认存在**的域码（对着 `InfrastructureCatalogErrorCode` 抄的，
 *   不凭印象编）；
 * - 没有域码时按 HTTP 状态给兜底提示（401/403/404/5xx 各有不同处置）；
 * - 完全识别不出来时返回 `undefined`，由调用方保留原始文案——**不编造原因**。
 */

/** 域码 → 用户能行动的一句话。键必须与后端枚举逐字一致。 */
export const DOMAIN_CODE_HINTS: Readonly<Record<string, string>> = {
  CATALOG_NOT_READY: '资源目录还没准备好，稍后重试',
  SOURCE_DISABLED: '该来源已停用，需要在来源管理里启用',
  SOURCE_PARTIAL: '来源只返回了部分结果，稍后重试',
  SOURCE_TIMEOUT: '来源响应超时，稍后重试',
  SOURCE_BUSY: '来源正忙，稍后重试',
  SOURCE_UNREACHABLE: '连不上来源，请检查网络或来源地址',
  SOURCE_DISCOVERY_FAILED: '来源扫描失败，可在来源管理里重新扫描',
  SOURCE_DISCOVERY_EMPTY: '枚举到 0 个实例：请核对登记的区域(region)与资源实际所在区是否一致',
  SOURCE_REGISTRATION_INVALID: '来源登记配置不合法，请检查来源定义',
  READONLY_CREDENTIAL_REQUIRED: '需要先提供已验证的只读凭据',
  READONLY_VERIFICATION_FAILED: '只读凭据校验未通过，请更新凭据后重试',
  RESOURCE_NOT_FOUND: '目标资源不存在或已被移除',
  CONSOLE_LINK_UNAVAILABLE: '该来源没有可跳转的控制台',
  SCOPE_FORBIDDEN: '当前账号无权执行此操作，请联系管理员授权',
  RATE_LIMITED: '请求太频繁，请稍后重试',
  UNSUPPORTED_RESOURCE_TYPE: '该资源类型暂不支持这个操作',
  INVALID_REQUEST: '请求参数不合法，请检查筛选条件',
  DATA_STORE_UNAVAILABLE: '数据存储暂时不可用，稍后重试；持续失败请联系管理员',
  PLATFORM_LINK_SECRET_NOT_CONFIGURED: '未配置平台链接密钥，需要在配置里补上',
  PLATFORM_LINK_NOT_FOUND: '平台链接不存在，可能已被删除',
  PLATFORM_LINK_NO_SECRET: '该平台链接缺少密钥',
  PLATFORM_LINK_INVALID_URL: '平台链接地址不合法',
  INTERNAL_ERROR: '服务内部出错，稍后重试；持续失败请联系管理员',
};

/** HTTP 状态 → 兜底提示（没有域码时使用）。 */
export function httpStatusHint(status: number | undefined): string | undefined {
  if (!status) return undefined;
  if (status === 401) return '登录状态已失效，请重新登录';
  if (status === 403) return '当前账号无权访问，请联系管理员授权';
  if (status === 404) return '接口不存在，可能是服务未启用或地址有误';
  if (status === 408 || status === 504) return '请求超时，请稍后重试';
  if (status === 429) return '请求太频繁，请稍后重试';
  if (status >= 500) return '服务暂时不可用，稍后重试；持续失败请联系管理员';
  return undefined;
}

/** 从一段失败原因里取出门面提示；识别不出返回 undefined（调用方保留原文，不编造）。 */
export function failureHint(domainCode: string | undefined, httpStatus: number | undefined): string | undefined {
  if (domainCode && DOMAIN_CODE_HINTS[domainCode]) {
    return DOMAIN_CODE_HINTS[domainCode];
  }
  return httpStatusHint(httpStatus);
}

/**
 * 组合出最终展示文案：**提示在前、技术细节在括号里**。
 *
 * <p>放在这里而不是 `requestFailure.ts`：那个文件用无扩展名的相对导入（Vite 可解析），
 * 而 `node --test` 的 ESM 解析必须带 `.ts`——测试若直接引它会整文件加载失败。
 * 把纯逻辑留在这个无导入的模块里，测试才测得动。
 */
export function describeFailure(input: {
  domainCode?: string;
  httpStatus?: number;
  /** 识别不出时的兜底文案（例如网络层原文）。 */
  fallback?: string;
}): string {
  const technical = [input.domainCode, input.httpStatus ? `HTTP ${input.httpStatus}` : undefined]
    .filter((part): part is string => Boolean(part))
    .join(' · ');
  if (!technical) {
    return input.fallback ?? '未提供错误信息';
  }
  const hint = failureHint(input.domainCode, input.httpStatus);
  return hint ? `${hint}（${technical}）` : technical;
}