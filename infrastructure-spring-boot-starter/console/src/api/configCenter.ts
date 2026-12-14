import { ApiError, shouldPresentRequestError, toApiError } from './apiError';
import request, { currentNavigationSignal, LONG_TASK_TIMEOUT_MS } from './request';
import { notify } from '../components/NoticeHost';
import type { ApiResult } from '../types';
// 发布回执归一纯函数（K2F 写路径）：该模块是纯函数层（无 React/antd 依赖），
// 此处反向 import 无环；api 层不复制第二套 null 容忍归一。
import { normalizePublishReceipt, type PublishReceipt } from '../features/config-center/configPublishFlow.ts';

/**
 * 服务配置中心 API 客户端。
 *
 * 与连接中心**刻意分开**：连接中心列的是「解析出来的连接」，这里列的是「配置文件本身」。
 * 前缀 `/config-center` 独立于连接中心，两边的权限点也不同
 * （`infra:config:view` vs `infra:connection:view`）——能看连接不等于能看配置原文。
 *
 * 注意：`request` 的响应拦截器已经把 `{code,data}` 解包成 `data` 本身，
 * 这里**不要再读一层 `.data`**（读了会得到 undefined，页面表现为「永远没有数据」）。
 */

/** 可见命名空间；scope 让调用方知道拿到的是全集还是子集。 */
export interface ConfigNamespace {
  namespaceId: string;
  namespaceName: string;
  environment: string | null;
  /** 可见配置文件条数；-1 表示不可知（不是 0——0 会被读成「没有配置」）。 */
  configCount: number;
  scope: 'REGISTERED' | 'ALL';
}

/** 一条配置文件（Data ID）。 */
export interface ConfigEntry {
  dataId: string;
  group: string;
  format: string;
  publicGroup: boolean;
  /** 未知大小时为 null，不编造 0。 */
  sizeBytes: number | null;
  /**
   * 当前内容 md5（2026-11-21 最近变更列）：数据面 list 回了才有，否则缺省——
   * null/undefined 是「数据面没给」，不显示该 chip（判例同 sizeBytes）。
   */
  md5?: string | null;
  /** 最近变更时间（epoch millis）；缺省 = 数据面没给。 */
  lastModifiedMillis?: number | null;
  /** 列表通道若已知是否含脱敏密钥，直接标记以便锁定只读写入口。 */
  masked?: boolean;
}

/** 单份配置原文。 */
export interface ConfigContent {
  namespaceId: string;
  group: string;
  dataId: string;
  format: string;
  content: string;
  sizeBytes: number;
  /** 为真表示 content 已被截断，界面必须明示。 */
  truncated: boolean;
  publicGroup: boolean;
  /**
   * 为真表示内容已脱敏：生产命名空间下账号/密钥类键的值被服务端打码为 `******`。
   *
   * 界面必须明示——否则读者会把 `******` 当成真实配置内容去比对。
   */
  masked?: boolean;
}

const BASE = '/infrastructure/config-center';

/** 对比结果的一行（并排展示）。left/right 为 null 表示该侧没有这一行。 */
export interface ConfigDiffLine {
  kind: 'SAME' | 'ADDED' | 'REMOVED' | 'CHANGED';
  leftNumber: number;
  rightNumber: number;
  left: string | null;
  right: string | null;
}

/**
 * 跨环境对比结果。
 *
 * `paired=false` 表示**没配上对**——界面必须说「未配对」，
 * 绝不能渲染成「无差异」（那会让用户以为比过了、两边一样）。
 */
export interface ConfigDiff {
  paired: boolean;
  pairingRule: 'EXACT' | 'ENVIRONMENT_NORMALIZED' | 'MANUAL' | 'NONE';
  leftNamespaceId: string;
  leftEnvironment: string | null;
  leftGroup: string;
  leftDataId: string;
  rightNamespaceId: string;
  rightEnvironment: string | null;
  rightGroup: string;
  rightDataId: string | null;
  addedLines: number;
  removedLines: number;
  changedLines: number;
  identical: boolean;
  truncated: boolean;
  masked?: boolean;
  keyDiff?: {
    added?: string[];
    removed?: string[];
    changed?: Array<{ key: string; valueDiffMasked?: boolean }>;
  };
  lines: ConfigDiffLine[];
}

export async function listConfigNamespaces(options?: { signal?: AbortSignal }): Promise<ConfigNamespace[]> {
  // 响应拦截器已把 `{code,data}` 解包成 data 本身，所以这里用 `get<unknown, T>` 直接声明
  // 解包后的类型（与 api/infrastructure.ts 的写法一致）。此前的 `(data ?? []) as T`
  // 是把 AxiosResponse 硬转成数组——tsc 会报 TS2352，只是构建不跑类型检查所以一直没被拦。
  const data = await request.get<unknown, ConfigNamespace[]>(`${BASE}/namespaces`, {
    ...(options?.signal ? { signal: options.signal } : {}),
  });
  return data ?? [];
}

/**
 * 可见命名空间的配置条数（2026-11-23 v3.2）：服务端 4 路并发 + 800ms 预算，
 * 一次返回 namespaceId → count；不可得项为 -1（未知，不是 0）。
 * 旧后端没有该端点时调用方可回退到逐空间 pageSize=1 的补齐链。
 */
export async function listConfigNamespaceCounts(
  options?: { refresh?: boolean; signal?: AbortSignal },
): Promise<Record<string, number>> {
  // refresh=true 穿透服务端 60s 条数缓存（页面「刷新」按钮专用）。
  const data = await request.get<unknown, Record<string, number>>(`${BASE}/namespace-counts`, {
    params: options?.refresh ? { refresh: true } : {},
    ...(options?.signal ? { signal: options.signal } : {}),
  });
  return data ?? {};
}

export async function listConfigEntries(params: {
  namespaceId: string;
  group?: string;
  keyword?: string;
  pageNum: number;
  pageSize: number;
  signal?: AbortSignal;
}): Promise<{ records: ConfigEntry[]; total: number }> {
  const data = await request.get(`${BASE}/configs`, {
    ...(params.signal ? { signal: params.signal } : {}),
    params: {
      namespaceId: params.namespaceId,
      ...(params.group ? { group: params.group } : {}),
      ...(params.keyword ? { keyword: params.keyword } : {}),
      pageNum: params.pageNum,
      pageSize: params.pageSize,
    },
  });
  const body = (data ?? {}) as { records?: ConfigEntry[]; total?: number };
  return {
    records: body.records ?? [],
    total: Number(body.total ?? 0),
  };
}

/**
 * 跨命名空间的分组索引（服务端缓存 60s）。
 *
 * <p>这是「服务端 group 索引」的消费端：前端不再把各命名空间配置全量拉到浏览器过滤
 * （qa/uat/prd 合计约 1351 条），换关键字也不必重拉。索引非实时——每条带
 * `staleAfterMillis`，界面需要如实说明"结果有多新"。
 *
 * <p>语义边界：只匹配 **group 名**（不含 dataId）。要连 dataId 一起搜，仍需走配置列表接口。
 */
export async function listConfigGroups(
  keyword?: string,
  options?: { refresh?: boolean; signal?: AbortSignal },
): Promise<ConfigGroupRef[]> {
  const data = await request.get<unknown, ConfigGroupRef[]>(`${BASE}/groups`, {
    timeout: LONG_TASK_TIMEOUT_MS,
    ...(options?.signal ? { signal: options.signal } : {}),
    params: {
      ...(keyword && keyword.trim() ? { keyword: keyword.trim() } : {}),
      // refresh=true 强制服务端重建索引（页面「刷新」按钮专用，穿透 60s 缓存）。
      ...(options?.refresh ? { refresh: true } : {}),
    },
  });
  return data ?? [];
}

export interface ConfigGroupRef {
  namespaceId: string;
  group: string;
  configCount: number;
  staleAfterMillis: number;
}

/**
 * GET /config 的返回（2026-11-21 K2F 写路径改造）：原文 + ETag 响应头。
 *
 * ETag = 当前内容 md5 hex，是发布乐观锁（POST /publish 的 baseMd5）的依据——
 * 服务端比对不一致回 409 PUBLISH_CONFLICT，防「打开编辑器后别人先发了」的静默覆盖。
 * 旧网关没有这个头时 etag=null（发布退化成无锁直发，由后端自行裁决）。
 */
export interface ConfigContentWithEtag {
  content: ConfigContent;
  etag: string | null;
}

export async function getConfigContent(params: {
  namespaceId: string;
  group: string;
  dataId: string;
  /**
   * 2026-11-21 波10 终审 P1·opt-in 抑制全局错误 toast（与 history/listeners 的
   * suppressGlobalError 同一 opt-in 模式，只是这里还要透传给本地信封归一分支）：
   * 整组克隆逐份读目标环境时，404「配置不存在」是每份的**常态路径**，30 份逐条弹
   * 全局 toast 就是风暴；失败语义由调用方（克隆弹层失败清单）承担。
   */
  suppressGlobalError?: boolean;
  signal?: AbortSignal;
}): Promise<ConfigContentWithEtag> {
  // 原文读取可能比普通列表慢：单独放宽超时。axios 全局默认 15s 先断的话，
  // 后端「数据面超时」的错误码永远到不了页面，用户看到的只是「网络异常」。
  // 2026-11-21 K2F：改走 rawResponse 透传（request.ts 的 opt-in）——ETag 在响应头里，
  // 信封被拦截器解包成 data 后头就丢了。信封解包/错误归一在此本地完成
  //（与拦截器同判：JSON 信封 code!==200 → toApiError reject；HTTP 层错误仍走
  // 拦截器 error handler 的 401/notify 链，rawResponse 只让过 success 分支）。
  const response = await request.get(`${BASE}/config`, {
    timeout: LONG_TASK_TIMEOUT_MS,
    rawResponse: true,
    suppressGlobalError: params.suppressGlobalError,
    ...(params.signal ? { signal: params.signal } : {}),
    params: {
      namespaceId: params.namespaceId,
      group: params.group,
      dataId: params.dataId,
    },
  });
  const body = response.data as ApiResult<ConfigContent> | ConfigContent | null;
  if (body && typeof body === 'object' && 'code' in body && body.code !== 200) {
    // 与拦截器 success 分支同款：信封错误 → toApiError + 全局提示（未被 suppress）+ reject
    const apiError = toApiError(body, response.status);
    if (shouldPresentRequestError(response.config)) {
      notify(apiError.message, { tone: 'warning' });
    }
    throw apiError;
  }
  const content = ('data' in (body ?? {}) ? (body as ApiResult<ConfigContent>).data : body) as ConfigContent;
  // axios 响应头名归一小写（content-type 同判例），读 etag 不读 ETag
  return { content, etag: response.headers?.etag ?? null };
}

/*
 * ── 受控发布（2026-11-21 K2F 写路径第四步，后端契约 K1 同波）────────────
 *
 * <p>REST 契约：
 * <ul>
 *   <li>POST /api/infrastructure/config-center/publish，body
 *       {namespaceId, group, dataId, content, baseMd5}；</li>
 *   <li>200 → {namespaceId, group, dataId, md5, publishedAtEpochMs}；</li>
 *   <li>409 → errorCode PUBLISH_CONFLICT（baseMd5 与远端不一致=远端已变更）；</li>
 *   <li>403 → PRODUCTION_PUBLISH_FORBIDDEN（生产命名空间默认禁发）。</li>
 * </ul>
 *
 * <p>suppressGlobalError：409/403 是**业务语义态**（重取再发 / 找宿主开配置），
 * 由编辑抽屉内嵌黄条给人话文案与处置动作——全局 toast 一句「发布失败」反而
 * 掩盖冲突语义，与 history/listeners 的能力探测降级同一裁决。
 */

/** 发布成功回执（契约字段的归一结果，见 configPublishFlow.normalizePublishReceipt）。 */
export type ConfigPublishResult = PublishReceipt;

export async function publishConfig(params: {
  namespaceId: string;
  group: string;
  dataId: string;
  content: string;
  /** GET /config 拿到的 ETag（内容 md5 hex）；null=旧网关无锁直发。 */
  baseMd5: string | null;
  /**
   * 灰度（beta）IP 列表（2026-11-22 betaIps 全链）：逗号分隔 IPv4（已过 verdictBetaIps
   * 裁决）；缺省不携带 = 正式发布。服务端守卫链对灰度同样生效，成功审计行
   * reason_code=PUBLISH_BETA（发布流水按它显示「灰度」徽标）。
   */
  betaIps?: string;
  signal?: AbortSignal;
}): Promise<ConfigPublishResult> {
  const data = await request.post<unknown, unknown>(`${BASE}/publish`, {
    namespaceId: params.namespaceId,
    group: params.group,
    dataId: params.dataId,
    content: params.content,
    ...(params.baseMd5 ? { baseMd5: params.baseMd5 } : {}),
    ...(params.betaIps ? { betaIps: params.betaIps } : {}),
  }, {
    timeout: LONG_TASK_TIMEOUT_MS,
    ...(params.signal ? { signal: params.signal } : {}),
    suppressGlobalError: true,
  });
  // 归一收口在纯函数 configPublishFlow（有单测）——api 层不复制第二套 null 容忍；
  // 该模块是纯函数（无 React/antd 依赖），此处反向 import 无环。
  return normalizePublishReceipt(data, params);
}

/**
 * 409（或信封 errorCode）= 乐观锁冲突：远端内容已变更（isHistoryNotAvailable 同款双通道）。
 *
 * <p>HTTP status 是主判；domainCode 兜底——后端若把它包进 `{code,data:{errorCode}}`
 * 信封，axios 错误路径经 toApiError 只保留 errorCode，httpStatus 可能缺失。
 */
export function isPublishConflict(error: unknown): boolean {
  return error instanceof ApiError
    && (error.httpStatus === 409 || error.domainCode === 'PUBLISH_CONFLICT');
}

/** 403（或信封 errorCode）= 生产命名空间默认禁发（宿主未开 allow-publish-production）。 */
export function isProductionPublishForbidden(error: unknown): boolean {
  return error instanceof ApiError
    && (error.httpStatus === 403 || error.domainCode === 'PRODUCTION_PUBLISH_FORBIDDEN');
}

/**
 * 403 + PUBLIC_WRITE_FORBIDDEN = public 命名空间无条件禁写（2026-11-21 用户红线）。
 *
 * <p>判据**只认 domainCode**，不认裸 403——403 同时承载「生产拒」「public 拒」两种
 * 语义（REST 面同码不同因），按状态码归并会把 public 红线误报成「找宿主开开关」。
 */
export function isPublicWriteForbidden(error: unknown): boolean {
  return error instanceof ApiError && error.domainCode === 'PUBLIC_WRITE_FORBIDDEN';
}

/**
 * 403 + MASKED_CONFIG_WRITE_FORBIDDEN = 含已脱敏密钥配置在控制台全环境锁定只读
 * （防 ****** 覆盖真实凭据或误删生产/非生产密钥文件）。
 */
export function isMaskedConfigWriteForbidden(error: unknown): boolean {
  return error instanceof ApiError && error.domainCode === 'MASKED_CONFIG_WRITE_FORBIDDEN';
}

/*
 * ── 受控删除（2026-11-21 波10 R178 前端面，后端契约 W-J1 同波）──────────────
 *
 * <p>REST 契约：POST /api/infrastructure/config-center/delete，body
 * {namespaceId, group?, dataId, expectedMd5?}；权限 = infra:config:view
 * AND infra:config:write。
 * <ul>
 *   <li>200 → data {namespaceId, group, dataId, deletedMd5, deletedAtEpochMs}；</li>
 *   <li>409 → DELETE_CONFLICT（expectedMd5 与远端不一致 = 远端已被他人变更，
 *       提示「内容已被他人变更，请刷新后重试」）；</li>
 *   <li>403 → PRODUCTION_DELETE_FORBIDDEN（生产默认拒删，独立开关
 *       allow-delete-production——与发布的 allow-publish-production 是两个开关）；
 *       PUBLIC_WRITE_FORBIDDEN（public 无条件拒删，判据复用 isPublicWriteForbidden）；</li>
 *   <li>404 → CONFIG_NOT_FOUND（该配置已不存在）；502 → DELETE_REJECTED
 *       （数据面拒删）。</li>
 * </ul>
 *
 * <p>group 可空 = public 分组（Nacos 空 group 形态）；expectedMd5 可空 = 无锁删除
 * （不带乐观锁直接删——UI 默认携带列表通道已知 md5 防误删，列表没给 md5 时才裸删）。
 *
 * <p>suppressGlobalError：409/403/404 全是业务语义态，由页面 notify 人话呈现
 * （publishConfig 同裁决——全局 toast 一句「删除失败」会掩盖冲突语义）。
 */

/** 删除成功回执（契约字段；deletedMd5 可空容忍 = 服务端没回，不编造）。 */
export interface ConfigDeleteResult {
  namespaceId: string;
  group: string;
  dataId: string;
  deletedMd5: string | null;
  deletedAtEpochMs: number;
}

export async function deleteConfig(params: {
  namespaceId: string;
  /** 空 = public 分组（与后端契约的 group 可空形态对齐）。 */
  group?: string;
  dataId: string;
  /** 列表通道已知的内容 md5；null = 无锁删除。 */
  expectedMd5?: string | null;
  signal?: AbortSignal;
}): Promise<ConfigDeleteResult> {
  const data = await request.post<unknown, unknown>(`${BASE}/delete`, {
    namespaceId: params.namespaceId,
    ...(params.group ? { group: params.group } : {}),
    dataId: params.dataId,
    ...(params.expectedMd5 ? { expectedMd5: params.expectedMd5 } : {}),
  }, {
    timeout: LONG_TASK_TIMEOUT_MS,
    ...(params.signal ? { signal: params.signal } : {}),
    suppressGlobalError: true,
  }) as Partial<ConfigDeleteResult> | null;
  // 逐字段归一（normalizePublishReceipt 同款 null 容忍精神，删除回执字段少直接内联）：
  // 坐标缺省回落请求参数（响应没回显也不至于拿到 undefined），时间缺省 0（展示层按「未知」降级）。
  return {
    namespaceId: data?.namespaceId ?? params.namespaceId,
    group: data?.group ?? params.group ?? '',
    dataId: data?.dataId ?? params.dataId,
    deletedMd5: data?.deletedMd5 ?? null,
    deletedAtEpochMs: Number(data?.deletedAtEpochMs ?? 0),
  };
}

/**
 * 批量写结果（2026-11-23）：HTTP 200 不代表全部成功，必须逐条对账。
 * 后端上限 20 条/次，逐条复用单条 CAS 与守卫链。
 */
export interface ConfigBatchItemResult {
  namespaceId: string | null;
  group: string | null;
  dataId: string | null;
  success: boolean;
  code: string | null;
  message: string | null;
}

export interface ConfigBatchResult {
  total: number;
  succeeded: number;
  failed: number;
  results: ConfigBatchItemResult[];
}

export async function batchDeleteConfigs(
  items: Array<{
    namespaceId: string;
    group?: string;
    dataId: string;
    expectedMd5?: string | null;
  }>,
  options?: { signal?: AbortSignal },
): Promise<ConfigBatchResult> {
  const data = await request.post<unknown, unknown>(`${BASE}/batch-delete`, {
    items: items.map((item) => ({
      namespaceId: item.namespaceId,
      ...(item.group ? { group: item.group } : {}),
      dataId: item.dataId,
      ...(item.expectedMd5 ? { expectedMd5: item.expectedMd5 } : {}),
    })),
  }, {
    timeout: LONG_TASK_TIMEOUT_MS,
    ...(options?.signal ? { signal: options.signal } : {}),
    suppressGlobalError: true,
  }) as Partial<ConfigBatchResult> | null;
  return normalizeConfigBatchResult(data);
}

export async function batchPublishConfigs(
  items: Array<{
    namespaceId: string;
    group?: string;
    dataId: string;
    content: string;
    baseMd5: string;
    betaIps?: string;
  }>,
  options?: { signal?: AbortSignal },
): Promise<ConfigBatchResult> {
  const data = await request.post<unknown, unknown>(`${BASE}/batch-publish`, {
    items: items.map((item) => ({
      namespaceId: item.namespaceId,
      ...(item.group ? { group: item.group } : {}),
      dataId: item.dataId,
      content: item.content,
      baseMd5: item.baseMd5,
      ...(item.betaIps ? { betaIps: item.betaIps } : {}),
    })),
  }, {
    timeout: LONG_TASK_TIMEOUT_MS,
    ...(options?.signal ? { signal: options.signal } : {}),
    suppressGlobalError: true,
  }) as Partial<ConfigBatchResult> | null;
  return normalizeConfigBatchResult(data);
}

function normalizeConfigBatchResult(data: Partial<ConfigBatchResult> | null): ConfigBatchResult {
  const results = Array.isArray(data?.results)
    ? data!.results.map((item) => ({
      namespaceId: item?.namespaceId ?? null,
      group: item?.group ?? null,
      dataId: item?.dataId ?? null,
      success: Boolean(item?.success),
      code: item?.code ?? null,
      message: item?.message ?? null,
    }))
    : [];
  const succeeded = Number(data?.succeeded ?? results.filter((item) => item.success).length);
  return {
    total: Number(data?.total ?? results.length),
    succeeded,
    failed: Number(data?.failed ?? Math.max(0, results.length - succeeded)),
    results,
  };
}

/** 409（或信封 errorCode）= 删除乐观锁冲突：远端内容已被他人变更（isPublishConflict 同款双通道）。 */
export function isDeleteConflict(error: unknown): boolean {
  return error instanceof ApiError
    && (error.httpStatus === 409 || error.domainCode === 'DELETE_CONFLICT');
}

/**
 * 403 + PRODUCTION_DELETE_FORBIDDEN = 生产命名空间默认拒删（独立开关，与发布开关分立）。
 * 判据只认 domainCode——403 同时承载「生产拒」「public 拒」两种语义（isPublicWriteForbidden
 * 头注释同裁决），按状态码归并会把 public 红线误报成「找宿主开开关」。
 */
export function isProductionDeleteForbidden(error: unknown): boolean {
  return error instanceof ApiError && error.domainCode === 'PRODUCTION_DELETE_FORBIDDEN';
}

/** 404（或信封 errorCode）= 该配置已不存在（可能已被他人删除）。 */
export function isConfigNotFound(error: unknown): boolean {
  return error instanceof ApiError
    && (error.httpStatus === 404 || error.domainCode === 'CONFIG_NOT_FOUND');
}

/*
 * ── 受控回滚（2026-11-22 一键回滚，后端 POST /rollback 同波）──────────────────
 *
 * <p>REST 契约：POST /api/infrastructure/config-center/rollback，body
 * {namespaceId, group, dataId, nid, expectedMd5}；权限 = infra:config:view
 * AND infra:config:write（与 publish/delete 同权）。
 * <ul>
 *   <li>200 → data {namespaceId, group, dataId, nid, md5, rolledBackAtEpochMs}——
 *       md5 是回滚后内容（历史版本原文）的 md5，可直接当编辑器下一次 baseMd5；</li>
 *   <li>409 → ROLLBACK_CONFLICT（expectedMd5 与远端当前不一致 = 远端已被他人变更，
 *       语义「刷新后重试」）/ HISTORY_NOT_AVAILABLE（该数据面不支持历史查询，
 *       判据复用 isHistoryNotAvailable——与历史面板同语义）；</li>
 *   <li>403 → PRODUCTION_ROLLBACK_FORBIDDEN（生产默认拒回滚，与发布**同门开关**
 *       allow-publish-production，报文文案与发布拒分码区分）/ PUBLIC_WRITE_FORBIDDEN
 *       （public 无条件拒，判据复用 isPublicWriteForbidden）。</li>
 * </ul>
 *
 * <p>与既有「三跳回滚」（拉 history-content → 编辑器草稿 → publish）不同：历史原文在
 * 服务端内部直达数据面，不经手浏览器往返。expectedMd5 **必填**（回滚是覆盖写，
 * 后端不提供 delete 那种「可空=无锁」契约位）。
 *
 * <p>suppressGlobalError：409/403 全是业务语义态，由调用方内嵌呈现——全局 toast
 * 一句「回滚失败」会掩盖冲突语义（publishConfig/deleteConfig 同裁决）。
 */

/**
 * axios 实例别名：rollbackConfig 的形参名按消费契约（页面/抽屉调用面）钉为 `request`，
 * 在函数体内会遮蔽顶部 import 的同名 axios 实例——先在模块层留个别名供其内部使用。
 */
const axiosRequest = request;

export async function rollbackConfig(request: {
  namespaceId: string;
  group: string;
  dataId: string;
  /** 目标历史版本 id（GET /history 记录的 nid；字符串形态，发 wire 前转 number）。 */
  nid: string;
  /** 调用方视角当前内容的 md5（GET /config 的 ETag，带引号形态可原样回传）；与远端不符 → 409。 */
  expectedMd5: string;
}, options?: { signal?: AbortSignal }): Promise<{ md5: string }> {
  const data = await axiosRequest.post<unknown, unknown>(`${BASE}/rollback`, {
    namespaceId: request.namespaceId,
    group: request.group,
    dataId: request.dataId,
    // nid 契约形态是 string（HistoryEntry.nid 同源）；脏值转 NaN 后序列化为 null，
    // 由后端必填守卫 400 兜住（fail-closed，不在前端编造 0）
    nid: Number(request.nid),
    expectedMd5: request.expectedMd5,
  }, {
    timeout: LONG_TASK_TIMEOUT_MS,
    ...(options?.signal ? { signal: options.signal } : {}),
    suppressGlobalError: true,
  }) as Partial<{ md5: string }> | null;
  // md5 缺省容忍 = 服务端没回（不编造）：空串由调用方按「未知」降级
  return { md5: data?.md5 ?? '' };
}

/** 409（或信封 errorCode）= 回滚乐观锁冲突：想覆盖的基线已被他人变更（isDeleteConflict 同款双通道）。 */
export function isRollbackConflict(error: unknown): boolean {
  return error instanceof ApiError
    && (error.httpStatus === 409 || error.domainCode === 'ROLLBACK_CONFLICT');
}

/**
 * 403 + PRODUCTION_ROLLBACK_FORBIDDEN = 生产命名空间默认拒回滚（与发布同门开关）。
 * 判据只认 domainCode——403 同时承载「生产拒」「public 拒」两种语义
 * （isPublicWriteForbidden 头注释同裁决）。
 */
export function isProductionRollbackForbidden(error: unknown): boolean {
  return error instanceof ApiError && error.domainCode === 'PRODUCTION_ROLLBACK_FORBIDDEN';
}

export async function diffConfig(params: {
  leftNamespaceId: string;
  leftGroup: string;
  leftDataId: string;
  rightNamespaceId: string;
  rightGroup?: string;
  /** 为空则让后端自动配对（严格同名 → 去环境前后缀） */
  rightDataId?: string;
  signal?: AbortSignal;
}): Promise<ConfigDiff> {
  return await request.get(`${BASE}/diff`, {
    timeout: LONG_TASK_TIMEOUT_MS,
    ...(params.signal ? { signal: params.signal } : {}),
    params: {
      leftNamespaceId: params.leftNamespaceId,
      leftGroup: params.leftGroup,
      leftDataId: params.leftDataId,
      rightNamespaceId: params.rightNamespaceId,
      ...(params.rightGroup ? { rightGroup: params.rightGroup } : {}),
      ...(params.rightDataId ? { rightDataId: params.rightDataId } : {}),
    },
  }) as ConfigDiff;
}

/*
 * ── 发布记录（2026-11-21 写侧闭环，后端 starter 内置审计表）────────────────
 *
 * <p>REST 契约：GET /api/infrastructure/config-center/publish-audit
 * ?namespaceId&group&dataId&pageNum&pageSize → {records:[...], available}。
 * <ul>
 *   <li>records 每条 = 时间/坐标/操作人/结果/内容 md5 摘要——**只有 digest 绝无原文**
 *      （审计表里就没有原文这一列，接口不可能回出来）；</li>
 *   <li>available=false 表示该宿主没配 DataSource（只有 SPI 账、无内置表）——与
 *      「没有发布过」（records 空列表）必须可区分，面板不得把前者画成空列表；</li>
 *   <li>数据面 /history 的 srcUser 回填的是服务账号；这里的 operator 才是 console
 *      操作人（服务端从安全上下文取）。</li>
 * </ul>
 */

/**
 * 一条发布审计记录（契约字段；operator/reasonCode 可空 = 没记录到，不伪造）。
 * opType（2026-11-21 波10 R180）：动作类型 PUBLISH|DELETE——删除入审计后流水要能
 * 区分「这行是发布还是删除」。旧行没这个字段（缺省/null）按 PUBLISH 兜底展示，
 * 展示层归一函数 {@link auditOpType}。
 */
export interface ConfigPublishAuditRecord {
  atEpochMs: number;
  namespaceId: string | null;
  group: string | null;
  dataId: string | null;
  contentMd5: string | null;
  operator: string | null;
  success: boolean;
  reasonCode: string | null;
  opType?: string | null;
}

/**
 * 审计行动作归一：'DELETE' → DELETE，'ROLLBACK' → ROLLBACK（2026-11-22 一键回滚扩值），
 * 其余（缺省/null/未知值/旧行）→ PUBLISH。
 *
 * <p>ROLLBACK 是安全扩枚举：后端 op_type 列与读取面全透传、无枚举拒绝链。返回类型
 * 同步放宽为三值——消费方（发布流水抽屉）当前只分 DELETE 档，ROLLBACK 行暂按
 * 非 DELETE 分支渲染；类型先放宽让消费方补档时无需再动 api 层。
 */
export function auditOpType(record: Pick<ConfigPublishAuditRecord, 'opType'>): 'PUBLISH' | 'DELETE' | 'ROLLBACK' {
  const normalized = (record.opType ?? '').trim().toUpperCase();
  return normalized === 'DELETE' ? 'DELETE' : normalized === 'ROLLBACK' ? 'ROLLBACK' : 'PUBLISH';
}

export interface ConfigPublishAuditPage {
  records: ConfigPublishAuditRecord[];
  available: boolean;
}

export async function fetchPublishAudit(params: {
  namespaceId?: string;
  group?: string;
  dataId?: string;
  pageNum: number;
  pageSize: number;
  signal?: AbortSignal;
}): Promise<ConfigPublishAuditPage> {
  // suppressGlobalError：失败由面板内嵌呈现（failed 态 + 重试），不与全局 toast 双报
  // （历史/监听者端点同一裁决）。
  const data = await request.get(`${BASE}/publish-audit`, {
    timeout: LONG_TASK_TIMEOUT_MS,
    ...(params.signal ? { signal: params.signal } : {}),
    suppressGlobalError: true,
    params: {
      ...(params.namespaceId ? { namespaceId: params.namespaceId } : {}),
      ...(params.group ? { group: params.group } : {}),
      ...(params.dataId ? { dataId: params.dataId } : {}),
      pageNum: params.pageNum,
      pageSize: params.pageSize,
    },
  }) as Partial<ConfigPublishAuditPage> | null;
  return {
    records: Array.isArray(data?.records) ? data.records : [],
    available: data?.available !== false,
  };
}

/*
 * ── 配置历史（2026-11-20 W19，后端契约已钉）──────────────────────────
 *
 * <p>REST 契约：
 * <ul>
 *   <li>GET /api/infrastructure/config-center/history?namespaceId&group&dataId&pageNum&pageSize
 *       → {records:[{nid,lastModifiedAt,md5}], totalPages, available:true}；</li>
 *   <li>数据面不支持历史 → HTTP 409，体含 code:'HISTORY_NOT_AVAILABLE'；</li>
 *   <li>GET /config-center/history-content?nid&namespaceId&group&dataId → 原文
 *       （已脱敏，形同 getConfig 的 ConfigContent）。</li>
 * </ul>
 *
 * <p>两个端点都带 `suppressGlobalError`：409 是**能力探测**（该数据面没这功能），
 * 不是故障——抽屉里由内嵌文案降级呈现，不该再弹一条全局 warning 双报；
 * 其它失败（超时/5xx）同样由调用方按 failed 态 + 重试按钮呈现（与 getConfigContent
 * 的页面级 failed 范式一致）。
 */

/** 一条历史版本（数据面 nid = 一次发布）。 */
export interface ConfigHistoryEntry {
  nid: string;
  /**
   * 契约只钉了字段名、没钉序列化类型：Nacos 侧历史时间既可能给 epoch millis（number），
   * 也可能给已格式化字符串——两种都不编造，展示层用 formatHistoryTimestamp 归一。
   */
  lastModifiedAt: number | string;
  /** 该版本内容的 md5（服务端口径，用于人眼比对「这两个版本改没改」）。 */
  md5: string;
  /**
   * 操作来源三件（2026-11-20 C3，后端契约可选下发）：数据面给不了时缺省/null——
   * 展示层**全空不显示该段**，绝不编造「系统/未知」充当操作人。
   */
  srcUser?: string | null;
  srcIp?: string | null;
  opType?: string | null;
}

/** 历史分页结果。available=false 只在服务端 200 但声明不支持时出现（防御位，正常路径走 409）。 */
export interface ConfigHistoryPage {
  records: ConfigHistoryEntry[];
  totalPages: number;
  available: boolean;
}

export async function listConfigHistory(params: {
  namespaceId: string;
  group: string;
  dataId: string;
  pageNum: number;
  pageSize: number;
  signal?: AbortSignal;
}): Promise<ConfigHistoryPage> {
  const data = await request.get(`${BASE}/history`, {
    timeout: LONG_TASK_TIMEOUT_MS,
    ...(params.signal ? { signal: params.signal } : {}),
    suppressGlobalError: true,
    params: {
      namespaceId: params.namespaceId,
      group: params.group,
      dataId: params.dataId,
      pageNum: params.pageNum,
      pageSize: params.pageSize,
    },
  }) as ConfigHistoryPage | null;
  return {
    records: data?.records ?? [],
    totalPages: Math.max(1, Number(data?.totalPages ?? 1)),
    // available 缺省按 true：契约里 200 成功体就带 available:true，缺字段说明是旧网关透传
    available: data?.available !== false,
  };
}

export async function getConfigHistoryContent(params: {
  nid: string;
  namespaceId: string;
  group: string;
  dataId: string;
  signal?: AbortSignal;
}): Promise<ConfigContent> {
  return await request.get(`${BASE}/history-content`, {
    timeout: LONG_TASK_TIMEOUT_MS,
    ...(params.signal ? { signal: params.signal } : {}),
    suppressGlobalError: true,
    params: {
      nid: params.nid,
      namespaceId: params.namespaceId,
      group: params.group,
      dataId: params.dataId,
    },
  }) as ConfigContent;
}

/*
 * ── 历史版本互 diff（2026-11-22 波14 W-F10 S3 P0，后端 GET /diff-history 同波）──
 *
 * <p>REST 契约：GET /api/infrastructure/config-center/diff-history
 * ?namespaceId&group&dataId&fromNid&toNid → InfrastructureConfigHistoryDiffVO。
 * <ul>
 *   <li>fromNid/toNid 各为 /history 记录的 nid 或 "current"（当前版哨兵）——
 *       diff(current, 目标 nid) = 回滚会改掉的内容；</li>
 *   <li>行级形态与 /diff 的 ConfigDiffLine 同构（kind/leftNumber/rightNumber/
 *       left/right；from 侧=left，to 侧=right）；</li>
 *   <li>两侧取数走 getHistoryContent / getConfig 同一条读链（生产脱敏/超长截断）：
 *       masked=true 时 honestNote 非空**必须展示**——密钥行两侧都可能是 ******，
 *       真实差异可能被掩盖，identical/md5 仅对打码后内容成立；truncated=true 时
 *       对比只覆盖已取到的部分。</li>
 * </ul>
 *
 * <p>suppressGlobalError：失败由抽屉内嵌呈现（failed 态 + 重试），与历史端点同裁决。
 */

/** 历史互 diff 的一行（与 /diff 的 ConfigDiffLine 同构；from 侧=left，to 侧=right）。 */
export interface ConfigHistoryDiffLine {
  kind: 'SAME' | 'ADDED' | 'REMOVED' | 'CHANGED';
  leftNumber: number;
  rightNumber: number;
  left: string | null;
  right: string | null;
}

/** 两个历史版本（任一侧可为 "current"）的对比结果（契约字段全量；归一防御见实现）。 */
export interface ConfigHistoryDiff {
  /** 比对 from 侧版本：数字串或 "current"（后端归一回显；缺省回落请求参数）。 */
  fromNid: string;
  toNid: string;
  /** from/to 侧参与比对的出参内容（脱敏/截断后）的 md5；缺省 null 不编造。 */
  fromMd5: string | null;
  toMd5: string | null;
  fromSizeBytes: number;
  toSizeBytes: number;
  addedLines: number;
  removedLines: number;
  changedLines: number;
  /** 两版（比对口径的）内容完全一致；masked=true 时仅对打码后内容成立。 */
  identical: boolean;
  truncated: boolean;
  masked: boolean;
  /** 脱敏影响说明（masked=true 时非空，否则 null）——展示层必须原样呈现。 */
  honestNote: string | null;
  lines: ConfigHistoryDiffLine[];
}

export async function fetchConfigHistoryDiff(params: {
  namespaceId: string;
  group: string;
  dataId: string;
  /** /history 记录的 nid 或 "current" 哨兵。 */
  fromNid: string;
  toNid: string;
  /** 2026-11-25：两侧各拉一份原文再比，慢数据面可达数十秒。调用方换版本/关抽屉时
   *  abort 才能真正断开连接（此前只有 cancelled 标志，请求仍在后台空耗）。 */
  signal?: AbortSignal;
}): Promise<ConfigHistoryDiff> {
  const data = await request.get(`${BASE}/diff-history`, {
    timeout: LONG_TASK_TIMEOUT_MS,
    suppressGlobalError: true,
    ...(params.signal ? { signal: params.signal } : {}),
    params: {
      namespaceId: params.namespaceId,
      group: params.group,
      dataId: params.dataId,
      fromNid: params.fromNid,
      toNid: params.toNid,
    },
  }) as Partial<ConfigHistoryDiff> | null;
  // 逐字段归一（searchContent/fetchPublishAudit 同款 null 容忍）：lines 判 Array.isArray
  // 防旧网关塌 null 渲染崩；布尔缺省 false；计数缺省 0；md5/honestNote 缺省 null 不编造。
  return {
    fromNid: data?.fromNid ?? params.fromNid,
    toNid: data?.toNid ?? params.toNid,
    fromMd5: data?.fromMd5 ?? null,
    toMd5: data?.toMd5 ?? null,
    fromSizeBytes: Number(data?.fromSizeBytes ?? 0),
    toSizeBytes: Number(data?.toSizeBytes ?? 0),
    addedLines: Number(data?.addedLines ?? 0),
    removedLines: Number(data?.removedLines ?? 0),
    changedLines: Number(data?.changedLines ?? 0),
    identical: data?.identical === true,
    truncated: data?.truncated === true,
    masked: data?.masked === true,
    honestNote: data?.honestNote ?? null,
    lines: Array.isArray(data?.lines) ? data.lines : [],
  };
}

/*
 * ── 配置监听者（2026-11-20 C2，后端契约已钉）──────────────────────────
 *
 * <p>REST 契约（W-CFG-BE 已落地，mvn 3916 绿）：
 * <ul>
 *   <li>GET /api/infrastructure/config-center/listeners?namespaceId&group&dataId
 *       → 成功 200 体 {available:true, namespaceId, group, dataId,
 *       listeners:[{ip, appName, agent, md5, status}]}；</li>
 *   <li>五字段是**数据面命名漂移归一后的结果**，全可空——null 是「没回填」，
 *       展示层按 — / 不渲染降级，不得伪造成空串或编造值；</li>
 *   <li>数据面不支持 → HTTP 409 错误码 LISTENER_NOT_AVAILABLE（照 history 的
 *       能力探测降级判例：抽屉内嵌文案呈现，不藏钮、不弹全局 toast）。</li>
 * </ul>
 */

/** 一位监听者（订阅该配置的客户端实例；字段 null=数据面没回填，不是空串）。 */
export interface ConfigListener {
  ip?: string | null;
  appName?: string | null;
  agent?: string | null;
  /** 该实例本地内容的 md5——与服务端不一致 = 该实例还没收到最新配置。 */
  md5?: string | null;
  status?: string | null;
}

/** 监听者查询结果；available=false 只在服务端 200 但声明不支持时出现（防御位，正常路径走 409）。 */
export interface ConfigListenersResult {
  available: boolean;
  namespaceId: string;
  group: string;
  dataId: string;
  listeners: ConfigListener[];
}

export async function fetchConfigListeners(params: {
  namespaceId: string;
  group: string;
  dataId: string;
  /** 2026-11-27：可选中止信号（关抽屉/换配置即断）——放 params 内是为了让
   *  `apiParamMappingContracts` 的「可选字段必须被读到」守卫也能覆盖它。 */
  signal?: AbortSignal;
}): Promise<ConfigListenersResult> {
  // suppressGlobalError：409 是能力探测不是故障，与历史端点同一裁决——
  // 由抽屉内嵌面板降级呈现，不与全局 toast 双报。
  const data = await request.get(`${BASE}/listeners`, {
    timeout: LONG_TASK_TIMEOUT_MS,
    signal: params.signal ?? currentNavigationSignal(),
    suppressGlobalError: true,
    params: {
      namespaceId: params.namespaceId,
      group: params.group,
      dataId: params.dataId,
    },
  }) as Partial<ConfigListenersResult> | null;
  // 逐字段归一（null 容忍、数组判 Array.isArray）：坐标缺省回落请求参数（响应没回显
  // 也不至于拿到 undefined 坐标），listeners 塌成 null 时按空列表渲染由空态如实说明。
  return {
    available: data?.available !== false,
    namespaceId: data?.namespaceId ?? params.namespaceId,
    group: data?.group ?? params.group,
    dataId: data?.dataId ?? params.dataId,
    listeners: Array.isArray(data?.listeners) ? data.listeners : [],
  };
}

/**
 * 409（或信封 errorCode）= 数据面不支持监听者查询（isHistoryNotAvailable 同款双通道）。
 *
 * <p>HTTP status 是主判（该端点只在监听者不可用时回 409）；domainCode 是兜底——
 * 后端若把它包进信封，axios 错误路径经 toApiError 只保留 errorCode，httpStatus 可能缺失。
 */
export function isListenerNotAvailable(error: unknown): boolean {
  return error instanceof ApiError
    && (error.httpStatus === 409 || error.domainCode === 'LISTENER_NOT_AVAILABLE');
}

/**
 * 409（或信封 errorCode）= 数据面不支持历史查询。
 *
 * <p>判据双通道：HTTP status 是主判（该端点只在历史不可用时回 409）；
 * domainCode 是兜底——后端若把它放进 `{code:409, data:{errorCode:...}}` 信封，
 * axios 错误路径经 toApiError 只会保留 errorCode（domainCode），httpStatus 反而可能缺失。
 */
export function isHistoryNotAvailable(error: unknown): boolean {
  return error instanceof ApiError
    && (error.httpStatus === 409 || error.domainCode === 'HISTORY_NOT_AVAILABLE');
}

/*
 * ── 配置内容检索（2026-11-20 C1，后端契约已钉）────────────────────────
 *
 * <p>主列表关键字只匹配 dataId（Nacos 数据面检索不下推内容），「哪个配置里有这个
 * 连接串/键名」此前无入口。后端补 `/search-content`：服务端逐份拉原文做子串扫描，
 * 前端只消费结果。
 *
 * <p>REST 契约：GET /api/infrastructure/config-center/search-content?keyword&namespaceId
 * → {keyword, scannedConfigs, matches[], truncated, errors[], durationMs}。
 * <ul>
 *   <li>matches 每条 = 坐标三元组 + lineNumber + preview；</li>
 *   <li>密钥行 secretLine=true 且 preview 为空——**只回坐标不回内容**（凭据纪律：
 *      检索入口不能成为「顺手把密钥抄走」的旁路），展示层必须照办不显内容；</li>
 *   <li>truncated=true 表示命中数超服务端上限被截——头部必须如实标注；</li>
 *   <li>errors 是单份失败不连坐（某份超时/无权限只记 dataId+error，整体仍 200）。</li>
 * </ul>
 */

/** 内容检索的一条命中：坐标 + 行号 + 预览。 */
export interface ConfigContentMatch {
  namespaceId: string;
  group: string;
  dataId: string;
  lineNumber: number;
  /** 密钥行恒为空串（服务端只回坐标）——前端不得另行请求/拼凑内容。 */
  preview: string;
  secretLine: boolean;
}

/** 内容检索结果（契约字段全量；归一防御见 searchContent 实现）。 */
export interface ConfigContentSearchResult {
  keyword: string;
  scannedConfigs: number;
  matches: ConfigContentMatch[];
  truncated: boolean;
  errors: Array<{ dataId: string; error: string }>;
  durationMs: number;
}

export async function searchContent(params: {
  keyword: string;
  namespaceId?: string;
  /**
   * 分组过滤（2026-11-22 波14 W-A6·任务3）：REST 本就支持（Controller searchContent
   * 的 @RequestParam group 可选，精确匹配——与列表通道同口径），前端此前没发。
   * 空值不发（空串会变成「限定空分组」的假筛选，与 namespaceId 同纪律）。
   */
  group?: string;
  /**
   * R151 in-flight 抑制：调用方（内容检索 effect）在词变/切命名空间时 abort 上一次
   * 未完成的扫描——cancelled 只丢响应，服务端 500 份重扫照跑；signal 传到 axios 层
   * 才能真正断开连接。与 60s timeout 共存（axios 原生两者互不吞，先到者先断）。
   */
  signal?: AbortSignal;
}): Promise<ConfigContentSearchResult> {
  // 逐份扫描比列表慢：放宽超时（与 getConfigContent 同档）。
  // suppressGlobalError：失败由结果面板内嵌呈现（failed 态 + 重试），
  // 不与全局 toast 双报——与历史端点同一裁决。
  const data = await request.get(`${BASE}/search-content`, {
    timeout: LONG_TASK_TIMEOUT_MS,
    suppressGlobalError: true,
    signal: params.signal,
    params: {
      keyword: params.keyword,
      ...(params.namespaceId ? { namespaceId: params.namespaceId } : {}),
      ...(params.group ? { group: params.group } : {}),
    },
  }) as Partial<ConfigContentSearchResult> | null;
  // 逐字段归一（null/缺字段/类型漂移不炸不伪造）：数组的 Array.isArray 检查防
  // 旧网关把 matches 塌成 null 时页面渲染崩；计数兜底 0（0 的语义由 scannedConfigs 表达）。
  return {
    keyword: data?.keyword ?? params.keyword,
    scannedConfigs: Number(data?.scannedConfigs ?? 0),
    matches: Array.isArray(data?.matches) ? data.matches : [],
    truncated: data?.truncated === true,
    errors: Array.isArray(data?.errors) ? data.errors : [],
    durationMs: Number(data?.durationMs ?? 0),
  };
}

/*
 * ── 引用资源反查（2026-11-22，后端 GET /referencing-resources 同波）──────────
 *
 * <p>REST 契约：GET /api/infrastructure/config-center/referencing-resources
 * ?namespaceId&group&dataId&limit → {accessible, truncated, errorCode, resources}。
 * <ul>
 *   <li>dataId 必填（精确匹配）；namespaceId/group 可空=任意；limit 默认 20 上限 50
 *      （服务端钳制）；</li>
 *   <li>resources 每条 = {resourceKey, resourceName, resourceType, environment,
 *      productType, logicalFamilyKey, locationHealth}——后两字段可空（null=该行没有，
 *      不编造）；resourceName 是「在资源中心检索」的跳转锚；</li>
 *   <li>accessible=false = 无资源读权限（infra:resource-locator:view 缺失）或宿主
 *      未装配资源目录——与「没有引用」（accessible=true 空列表）必须可区分，面板
 *      不得把前者渲染成空列表；</li>
 *   <li>errorCode 非空 = 查询异常 fail-closed 降级（服务端不 500）——按错误态呈现，
 *      不是「没有引用」的结论；</li>
 *   <li>权限点 infra:config:view（端点层）+ 资源读权限双判（服务层 AccessScope）。
 * </ul>
 *
 * <p>suppressGlobalError：失败/降级由面板内嵌呈现（历史/监听者端点同一裁决）。
 */

/** 一条被引用的资源位置行（契约字段；logicalFamilyKey/locationHealth 可空 = 没有该事实）。 */
export interface ConfigReferencingResource {
  resourceKey: string;
  resourceName: string;
  resourceType: string;
  environment: string;
  productType: string;
  /** 可空：该资源不在任何分片/重组族（独立物理资源）。 */
  logicalFamilyKey?: string | null;
  /** 可空：该位置 dataId 上没有 PUBLISHED 快照记录（未做过连接验证）。 */
  locationHealth?: string | null;
}

/** 反查结果（契约字段全量；三态语义——accessible / errorCode / 空 resources——见上方契约块）。 */
export interface ConfigReferencingResourcesResult {
  accessible: boolean;
  truncated: boolean;
  errorCode?: string | null;
  resources: ConfigReferencingResource[];
}

export async function fetchConfigReferencingResources(params: {
  namespaceId?: string;
  group?: string;
  dataId: string;
  limit?: number;
  signal?: AbortSignal;
}): Promise<ConfigReferencingResourcesResult> {
  const data = await request.get(`${BASE}/referencing-resources`, {
    timeout: LONG_TASK_TIMEOUT_MS,
    ...(params.signal ? { signal: params.signal } : {}),
    suppressGlobalError: true,
    params: {
      ...(params.namespaceId ? { namespaceId: params.namespaceId } : {}),
      ...(params.group ? { group: params.group } : {}),
      dataId: params.dataId,
      ...(params.limit ? { limit: params.limit } : {}),
    },
  }) as Partial<ConfigReferencingResourcesResult> | null;
  // 逐字段归一（fetchPublishAudit 同款 null 容忍）：resources 判 Array.isArray 防
  // 旧网关塌 null 渲染崩；accessible 缺省按 true（200 成功体本就带该字段，缺字段说明
  // 是透传旧网关——错误态由 errorCode 单独表达，不误伤「没有引用」的空列表结论）。
  return {
    accessible: data?.accessible !== false,
    truncated: data?.truncated === true,
    errorCode: data?.errorCode ?? null,
    resources: Array.isArray(data?.resources) ? data.resources : [],
  };
}

export interface ConfigSnapshotStatus {
  enabled: boolean;
  totalSnapshots: number;
  lastSyncedAt?: string | null;
  namespaces?: number;
}

export async function getConfigSnapshotStatus(options?: { signal?: AbortSignal }): Promise<ConfigSnapshotStatus> {
  const data = await request.get<unknown, Partial<ConfigSnapshotStatus> | null>(`${BASE}/snapshot/status`, {
    suppressGlobalError: true,
    ...(options?.signal ? { signal: options.signal } : {}),
  });
  return {
    enabled: data?.enabled !== false,
    totalSnapshots: Number(data?.totalSnapshots ?? 0),
    lastSyncedAt: typeof data?.lastSyncedAt === 'string' ? data.lastSyncedAt : null,
    namespaces: data?.namespaces == null ? undefined : Number(data.namespaces),
  };
}

export async function triggerConfigSnapshotSync(): Promise<Record<string, unknown>> {
  const data = await request.post<unknown, Record<string, unknown> | null>(
    `${BASE}/snapshot/sync`,
    {},
    { suppressGlobalError: true, timeout: LONG_TASK_TIMEOUT_MS },
  );
  return data && typeof data === 'object' ? data : {};
}
